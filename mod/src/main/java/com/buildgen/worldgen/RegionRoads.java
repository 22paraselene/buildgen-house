package com.buildgen.worldgen;

import com.buildgen.config.ConfigLoader;
import com.buildgen.geom.CellSet.Cell;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.GenerationRuntime;
import com.buildgen.plan.GridPos;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.PlainsStyleProfile;
import com.buildgen.style.StylePack;
import com.buildgen.world.MinecraftBlockCatalog;
import com.buildgen.worldgen.InterRoadPlanner.Published;
import com.buildgen.worldgen.RuntimeRoads.Endpoint;
import com.buildgen.worldgen.TrunkGraph.Edge;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import net.minecraft.core.Direction;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import org.slf4j.LoggerFactory;

/** Server owns expansion and saved-data notifications. One worker builds and publishes immutable slices. */
final class RegionRoads implements AutoCloseable {
    private static final org.slf4j.Logger LOG=LoggerFactory.getLogger(RegionRoads.class);
    private final ServerLevel level;
    private final VillageRoadIndex discovery;
    private final Predicate<ChunkPos> inside;
    private final String revision,worldKey;
    private final Consumer<CompoundTag> save;
    private final Runnable markDirty;
    private final ExecutorService executor=Executors.newSingleThreadExecutor(Thread.ofPlatform().name("BuildGen-road-planner").daemon().factory());
    private final Set<Long> started=new HashSet<>();
    private final Set<Long> windows=new HashSet<>(),seen=new HashSet<>();
    private final Deque<ChunkPos> pending=new ArrayDeque<>();
    private final Deque<ChunkPos> frontier=new ArrayDeque<>();
    private final Set<ChunkPos> ownAnchors=new LinkedHashSet<>();
    private final Map<Edge,CompletableFuture<Void>> requested=new HashMap<>();
    private final List<Published> accepted=new ArrayList<>(), mains=new ArrayList<>();
    private final ListTag savedEdges=new ListTag();
    private final Set<ChunkPos> linked=new HashSet<>(),settled=new HashSet<>();
    private final Map<ChunkPos,RoadNotices.Target> located=new LinkedHashMap<>();
    private boolean legacy;
    private static final int EXACT=0, FULL_SCAN=1, LOCAL_WINDOW=2;
    private int samplerVersion;
    private final RoadNotices notices;
    private final BiFunction<Integer,Integer,TerrainSurvey.Sample> predict;
    private final NoiseBasedChunkGenerator generator;
    private final RandomState randomState;
    private final LevelHeightAccessor heights;
    private final DensityHeightSampler localSampler,fullSampler;
    private final boolean standard;
    private final String generatorSettingsKey;
    private volatile TerrainSampleCache terrainCache;
    private final RoadProfile.Materials materials;
    private final Function<BridgeWorks.Span,BridgeWorks.Design> bridges;
    private final StylePack outpostStyle;
    private final MaterialPalette outpostPalette;
    private final GenerationRuntime outpostRuntime;
    private final Set<ChunkPos> restoredOutposts=new HashSet<>();
    private volatile RoadPublication snapshot;
    private CompletableFuture<Optional<Endpoint>> scouting;
    private CompletableFuture<Boolean> branch;
    private volatile RoadGate branchGate;
    private ChunkPos active;
    private volatile boolean stopping;
    private volatile boolean closed;
    private int ticks;

    void prioritize(ChunkPos target,net.minecraft.core.Holder<net.minecraft.world.level.levelgen.structure.Structure> type,UUID player){
        if(closed||stopping||legacy||!inside.test(target)||!discovery.supports(type)||type.unwrapKey().isEmpty()){
            if(player!=null)notices.forget(player);return;
        }
        var destination=new RoadNotices.Target(target,type.unwrapKey().orElseThrow().location().toString());
        if(settled.contains(target)){
            if(player!=null){
                notices.forget(player);
                var online=level.getServer().getPlayerList().getPlayer(player);
                if(online!=null && online.serverLevel()==level)
                    online.sendSystemMessage(net.minecraft.network.chat.Component.literal("[BuildGen] "
                            +(linked.contains(target)?"附近道路设计已完成，现在可以传送。":"附近道路规划已收敛（该处未接通主路）。")));
            }
            return;
        }
        if(player!=null)notices.locate(player,destination,active!=null);
        located.put(target,destination);
        if(!target.equals(active)){seen.add(target.toLong());pending.remove(target);pending.addFirst(target);}
    }

    RegionRoads(ServerLevel level,VillageRoadIndex discovery,Predicate<ChunkPos> inside,String revision,Consumer<CompoundTag> save,Runnable markDirty){
        notices=new RoadNotices((uuid,text)->{
            var player=level.getServer().getPlayerList().getPlayer(uuid);
            if(player!=null && player.serverLevel()==level)player.sendSystemMessage(net.minecraft.network.chat.Component.literal("[BuildGen] "+text));
        },System::nanoTime);
        this.markDirty=markDirty;this.seed=level.getSeed();
        this.level=level;this.discovery=discovery;this.inside=inside;this.revision=revision+"/3";this.save=save;
        worldKey=level.dimension().location()+":"+level.getSeed();
        var style=new PlainsStyleProfile();var palette=MaterialResolver.resolve(style,MinecraftBlockCatalog.INSTANCE,level.getSeed());
        this.outpostStyle=style;this.outpostPalette=palette;
        this.outpostRuntime=new GenerationRuntime(MinecraftBlockCatalog.INSTANCE,
                ConfigLoader.loadBundledStateMappings(),ConfigLoader.loadBundledColors());
        materials=RoadPalette.resolve(style,MinecraftBlockCatalog.INSTANCE,level.getSeed(),palette);
        bridges=RuntimeRoads.bridgeDesign(palette,level.getSeed());
        var gen=(NoiseBasedChunkGenerator)level.getChunkSource().getGenerator();
        RandomState random=level.getChunkSource().randomState();
        var heightView=LevelHeightAccessor.create(level.getMinBuildHeight(),level.getHeight());
        generator=gen;randomState=random;heights=heightView;
        localSampler=new DensityHeightSampler(gen,random,heightView);
        fullSampler=new DensityHeightSampler(gen,random,heightView,false);
        standard=gen.generatorSettings().is(net.minecraft.world.level.levelgen.NoiseGeneratorSettings.OVERWORLD);
        generatorSettingsKey=gen.generatorSettings().unwrapKey().map(k->k.location().toString()).orElse(gen.getClass().getName());
        predict=this::roadSample;
    }
    private TerrainSurvey.Sample roadSample(int x,int z){
        if(Thread.currentThread().isInterrupted())throw new CancellationException();
        var cache=terrainCache;
        if(cache!=null)return cache.road(x,z);
        return rawRoadSample(x,z);
    }
    private TerrainSurvey.Sample rawRoadSample(int x,int z){
        return samplerVersion!=EXACT&&standard
                ?TerrainSurvey.roadPrediction(generator,randomState,heights,samplerVersion==LOCAL_WINDOW?localSampler:fullSampler,x,z)
                :TerrainSurvey.predict(generator,randomState,heights,x,z);
    }
    TerrainSampleCache terrainCache(){return terrainCache;}
    RoadPublication snapshot(){return snapshot;}
    void constructionReady(Consumer<ChunkPos> start){
        if(!closed)for(var anchor:ownAnchors)if(settled.contains(anchor))start.accept(anchor);
    }
    private volatile boolean dirty;
    synchronized RoadPublication bind(ChunkPos pos){if(started.add(pos.toLong()))dirty=true;return snapshot;}
    synchronized long[] boundChunks(){return started.stream().mapToLong(Long::longValue).toArray();}
    private void enqueue(ChunkPos center){
        long key=ChunkPos.asLong(Math.floorDiv(center.x,48),Math.floorDiv(center.z,48));
        if(!windows.add(key))return;
        for(var pos:discovery.scan(center))if(seen.add(pos.toLong()))pending.addLast(pos);
    }
    private final long seed;
    private final Set<ChunkPos> restoredBranches=new HashSet<>();
    private final Map<Edge,List<Published>> byEdge=new ConcurrentHashMap<>();
    private final ExecutorService trunkWorker=Executors.newSingleThreadExecutor(Thread.ofPlatform().name("BuildGen-trunk").daemon().factory());
    private final ConcurrentMap<Long,List<Edge>> graph=new ConcurrentHashMap<>();
    private static final int CELL=512, MARGIN=240;

    private List<Edge> nearby(ChunkPos pos,int blocks){
        int x=pos.getMiddleBlockX(),z=pos.getMiddleBlockZ();
        int i=Math.floorDiv(x,CELL),j=Math.floorDiv(z,CELL);
        var edges=graph.computeIfAbsent(ChunkPos.asLong(i,j),key->TrunkGraph.near(seed,i*CELL+CELL/2,j*CELL+CELL/2,CELL/2+1024));
        return edges.stream().filter(e->Math.min(e.a().x(),e.b().x())<=x+blocks && Math.max(e.a().x(),e.b().x())>=x-blocks
                && Math.min(e.a().z(),e.b().z())<=z+blocks && Math.max(e.a().z(),e.b().z())>=z-blocks).toList();
    }
    private synchronized CompletableFuture<Void> request(Edge edge){
        if(closed||legacy)return CompletableFuture.completedFuture(null);
        var existing=requested.get(edge);if(existing!=null)return existing;
        var future=new CompletableFuture<Void>();requested.put(edge,future);
        trunkWorker.execute(()->{
            try{
                if(closed)return;
                var barriers=discovery.trunkProtection(edge);
                var pieces=TrunkPlanner.solve(edge,predict,barriers);
                synchronized(this){
                    if(closed||pieces.isEmpty()){LOG.debug("No complete trunk {}",edge);return;}
                    var tag=new CompoundTag();tag.putIntArray("edge",new int[]{edge.a().x(),edge.a().z(),edge.b().x(),edge.b().z()});
                    if(publish(pieces,barriers,tag,false)){
                        mains.addAll(pieces);byEdge.put(edge,pieces);
                        LOG.info("BuildGen trunk {} pieces={}",edge,pieces.size());
                    }
                }
            }catch(RuntimeException error){LOG.error("Trunk planning failed {}",edge,error);}
            finally{future.complete(null);}
        });
        return future;
    }
    List<RectInt> reserve(ChunkPos pos){
        if(legacy)return List.of();
        if(closed)throw new CancellationException("Road network closed during shutdown");
        var edges=nearby(pos,MARGIN+16*PlainsPlanner.WORK_RADIUS);
        var waits=edges.stream().map(this::request).toList();
        waits.forEach(CompletableFuture::join);
        if(closed)throw new CancellationException("Road network closed while planning trunks");
        var occupied=com.buildgen.geom.CellSet.builder();
        for(var edge:edges)for(var segment:byEdge.getOrDefault(edge,List.of()))for(var c:segment.tiles().keySet()){
            if(new ChunkPos(c.x()>>4,c.z()>>4).getChessboardDistance(pos)<=PlainsPlanner.WORK_RADIUS+1)
                occupied.addCell(c.x(),c.z());
        }
        return occupied.build().rectangles().stream().toList();
    }
    CompletableFuture<Void> dependency(ChunkPos pos,int radius){
        if(closed||legacy||!inside.test(pos))return null;
        var pending=new ArrayList<CompletableFuture<?>>();
        var gate=branchGate;
        if(gate!=null){var waiting=gate.dependency(pos,radius);if(waiting!=null)pending.add(waiting);}
        for(var edge:nearby(pos,MARGIN+16*radius)){
            var f=request(edge);if(!f.isDone())pending.add(f);
        }
        return pending.isEmpty()?null:CompletableFuture.allOf(pending.toArray(CompletableFuture[]::new));
    }
    private boolean publish(List<Published> routes,List<RectInt> protect,CompoundTag record,boolean restoring){
        var extra=new RoadPublication(worldKey,revision);
        RoadPublication merged;
        try{
            var all=new ArrayList<>(accepted);all.addAll(routes);
            RoadPublication.validate(all,List.of(),bridges);
            extra.publish(routes,protect,materials,bridges);
            merged=snapshot==null?extra:snapshot.append(extra);
        }catch(IllegalArgumentException ex){LOG.info("Road declined: {}",ex.getMessage());return false;}
        if(!extra.chunks().stream().allMatch(inside))return false;
        if(!restoring && extra.chunks().stream().anyMatch(c->started.contains(c.toLong()))){LOG.info("Road declined: already bound {}",record.contains("edge")?"trunk":"branch");return false;}
        if(!restoring){
            var parts=new ListTag();for(var route:routes)parts.add(encode(route,protect));record.put("parts",parts);
        }
        accepted.addAll(routes);savedEdges.add(record);snapshot=merged;dirty=true;return true;
    }
    private boolean publishOutpost(Published route,RoadEndPlanner.Outpost outpost,List<RectInt> protect,CompoundTag record,boolean restoring){
        var extra=new RoadPublication(worldKey,revision);
        RoadPublication merged;
        try{
            var all=new ArrayList<>(accepted);all.add(route);
            RoadPublication.validate(all,List.of(),bridges);
            extra.publishOutpost(route,outpost,protect,materials,bridges);
            merged=snapshot==null?extra:snapshot.append(extra);
        }catch(IllegalArgumentException ex){LOG.info("Road-end outpost declined: {}",ex.getMessage());return false;}
        if(!extra.chunks().stream().allMatch(inside))return false;
        if(!restoring && extra.chunks().stream().anyMatch(c->started.contains(c.toLong()))){LOG.info("Road-end outpost declined: already bound");return false;}
        if(!restoring){
            var parts=new ListTag();parts.add(encode(route,protect));record.put("parts",parts);
            record.put("outpost",outpost.spec().encode());
        }
        accepted.add(route);savedEdges.add(record);snapshot=merged;dirty=true;return true;
    }
    void start(CompoundTag old){
        samplerVersion=roadSamplerVersion(old);
        var previousCache=terrainCache;
        if(previousCache!=null)previousCache.close();
        terrainCache=new TerrainSampleCache(
                new TerrainSampleCache.Scope(worldKey,generatorSettingsKey,revision,samplerVersion),
                TerrainSampleCache.DEFAULT_CAPACITY,
                (x,z)->rawRoadSample(x,z),
                (x,z)->TerrainSurvey.predict(generator,randomState,heights,x,z),
                (x,y,z)->TerrainSurvey.biomeAt(generator,randomState,heights,x,y,z));
        if(old!=null){
            legacy=!old.contains("trunkVersion");
            if(!legacy&&old.getInt("trunkVersion")!=1)throw new IllegalArgumentException("Unsupported trunk data");
            for(long k:old.getLongArray("started"))started.add(k);
            for(var item:old.getList("edges",Tag.TAG_COMPOUND)){
                var tag=(CompoundTag)item;var boxes=new ArrayList<RectInt>();var parts=new ArrayList<Published>();
                if(legacy)parts.add(decode(tag,boxes));
                else for(var part:tag.getList("parts",Tag.TAG_COMPOUND))parts.add(decode((CompoundTag)part,parts.isEmpty()?boxes:new ArrayList<>()));
                if(parts.isEmpty())throw new IllegalStateException("Saved road conflict");
                if(!legacy && tag.contains("outpost",Tag.TAG_COMPOUND)){
                    var spec=RoadEndPlanner.OutpostSpec.decode(tag.getCompound("outpost"));
                    var outpost=RoadEndPlanner.materialize(spec,outpostRuntime,outpostStyle,outpostPalette,materials);
                    if(!publishOutpost(parts.getFirst(),outpost,boxes,tag,true))throw new IllegalStateException("Saved outpost conflict");
                    if(tag.contains("roadEnd",Tag.TAG_LONG))restoredOutposts.add(new ChunkPos(tag.getLong("roadEnd")));
                    continue;
                }
                if(!publish(parts,boxes,tag,true))throw new IllegalStateException("Saved road conflict");
                if(legacy)continue;
                if(tag.contains("edge",Tag.TAG_INT_ARRAY)){
                    var a=tag.getIntArray("edge");if(a.length!=4)throw new IllegalArgumentException("Invalid trunk endpoints");
                    var e=new Edge(new TrunkGraph.Point(a[0],a[1]),new TrunkGraph.Point(a[2],a[3]));
                    requested.put(e,CompletableFuture.completedFuture(null));byEdge.put(e,List.copyOf(parts));mains.addAll(parts);
                }else if(tag.contains("branch",Tag.TAG_LONG)){
                    var p=new ChunkPos(tag.getLong("branch"));linked.add(p);restoredBranches.add(p);
                }else throw new IllegalArgumentException("Unknown road record");
            }
        }
        if(!legacy){
            var spawn=new ChunkPos(level.getChunkSource().randomState().sampler().findSpawnPosition());
            enqueue(spawn);
            for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++)if(dx!=0||dz!=0)frontier.addLast(new ChunkPos(spawn.x+dx*48,spawn.z+dz*48));
        }
        checkpoint();LOG.info("BuildGen roads restored={} legacy={} trunkPieces={} branches={}",old!=null,legacy,mains.size(),linked.size());
    }
    private void finish(boolean success,boolean unknown){
        if(success)linked.add(active);
        settled.add(active);var target=located.remove(active);
        if(target!=null)notices.finish(target,success?1:0,unknown?0:1,unknown?1:0);
        active=null;scouting=null;branch=null;
    }
    void tick(){
        if(closed||stopping)return;
        if(dirty){dirty=false;markDirty.run();}
        if(legacy)return;
        notices.tick(id->{var p=level.getServer().getPlayerList().getPlayer(id);return p!=null && p.serverLevel()==level;});
        if(++ticks%(located.isEmpty()?20:2)!=0)return;
        try{
            if(branch!=null){if(!branch.isDone())return;finish(branch.join(),false);}
            if(scouting!=null){
                if(!scouting.isDone())return;
                var found=scouting.join();scouting=null;
                if(found.isEmpty()){finish(false,true);return;}
                var endpoint=found.get();
                if(endpoint.own()!=null)ownAnchors.add(endpoint.anchor());
                if(restoredBranches.contains(active)){finish(true,false);return;}
                var targetAnchor=active;
                var edges=nearby(active,500+MARGIN+16*PlainsPlanner.WORK_RADIUS);
                var ready=CompletableFuture.allOf(edges.stream().map(this::request).toArray(CompletableFuture[]::new));
                int reach=Math.ceilDiv(500,16);
                var gate=new RoadGate(new ChunkPos(active.x-reach,active.z-reach),new ChunkPos(active.x+reach,active.z+reach));branchGate=gate;
                branch=ready.thenApplyAsync(ignored->{
                    if(closed||stopping)return false;
                    var obstacles=List.copyOf(discovery.protect(targetAnchor,Set.of(targetAnchor)));
                    var local=edges.stream().flatMap(e->byEdge.getOrDefault(e,List.of()).stream()).toList();
                    var knownRoads=new ArrayList<>(local);
                    boolean linkedTrunk=false;
                    if(local.isEmpty()){
                        LOG.info("No trunk near {}",endpoint.anchor());
                    }else{
                        var route=VillageBranch.solve(endpoint,local,predict,obstacles);
                        if(route.isEmpty()){
                            LOG.info("No branch from {} to {} main segments",endpoint.anchor(),local.size());
                        }else{
                            var protect=new ArrayList<>(obstacles);endpoint.reserve(protect);
                            var tag=new CompoundTag();tag.putLong("branch",endpoint.anchor().toLong());
                            synchronized(this){
                                if(!closed && !stopping && publish(List.of(route.get()),protect,tag,false)){
                                    linkedTrunk=true;knownRoads.add(route.get());
                                    LOG.info("BuildGen branch {} -> trunk {}",endpoint.anchor(),route.get().waypoints().getLast());
                                }
                            }
                        }
                    }
                    // Optional outposts may miss the pre-noise window; never extend the branch wait for them.
                    gate.release();
                    if(!closed && !stopping && RoadEndPlanner.ENABLED && endpoint.own()!=null && !restoredOutposts.contains(endpoint.anchor())){
                        try{
                            var outposts=RoadEndPlanner.planForVillage(endpoint,knownRoads,predict,obstacles,
                                    seed,outpostRuntime,outpostStyle,outpostPalette,materials);
                            var protect=new ArrayList<>(obstacles);endpoint.reserve(protect);
                            for(var item:outposts){
                                var tag=new CompoundTag();tag.putLong("roadEnd",endpoint.anchor().toLong());
                                synchronized(this){
                                    if(!closed && !stopping && publishOutpost(item.road(),item.outpost(),protect,tag,false)){
                                        LOG.info("BuildGen road-end {} ({}) from {} -> {}",
                                                item.outpost().spec().buildingId(),item.outpost().spec().kind(),
                                                endpoint.anchor(),item.outpost().spec().terminal());
                                    }
                                }
                            }
                        }catch(RuntimeException ex){
                            LOG.error("Road-end outpost planning failed at {}",endpoint.anchor(),ex);
                        }
                    }
                    return linkedTrunk;
                },executor).whenComplete((result,error)->gate.release());return;
            }
            if(pending.isEmpty()){
                for(var player:level.players())enqueue(player.chunkPosition());
                if(pending.isEmpty()&&!frontier.isEmpty())enqueue(frontier.removeFirst());
            }
            if(pending.isEmpty())return;
            var pos=pending.removeFirst();active=pos;
            scouting=discovery.independentOnly(List.of(pos)).isEmpty()?CompletableFuture.completedFuture(discovery.resolve(pos)):
                    CompletableFuture.supplyAsync(()->discovery.independent(pos),executor);
        }catch(RuntimeException failure){LOG.error("Road discovery failed at {}",active,failure);if(active!=null)finish(false,true);}
    }
    static int roadSamplerVersion(CompoundTag saved){
        if(saved==null)return LOCAL_WINDOW;
        if(!saved.contains("roadSampler"))return EXACT;
        int version=saved.getInt("roadSampler");
        if(!saved.contains("roadSampler",Tag.TAG_INT)||(version!=FULL_SCAN&&version!=LOCAL_WINDOW)||!saved.contains("trunkVersion",Tag.TAG_INT))
            throw new IllegalArgumentException("Unsupported road sampler");
        return version;
    }
    synchronized CompoundTag savedSnapshot(){
        var tag=new CompoundTag();tag.put("edges",savedEdges.copy());
        if(!legacy)tag.putInt("trunkVersion",1);
        if(samplerVersion!=EXACT)tag.putInt("roadSampler",samplerVersion);
        tag.putLongArray("started",boundChunks());
        return tag;
    }
    private void checkpoint(){save.accept(savedSnapshot());}
    /** Stops new scouting/branching on ServerStoppingEvent while letting in-flight chunk tasks finish safely. */
    void stopScheduling(){
        stopping=true;
        var gate=branchGate;if(gate!=null)gate.release();
        checkpoint();
    }
    public void close(){
        synchronized(this){if(closed)return;stopping=true;closed=true;for(var future:requested.values())future.complete(null);}
        var gate=branchGate;if(gate!=null)gate.release();executor.shutdownNow();trunkWorker.shutdownNow();checkpoint();
        var cache=terrainCache;if(cache!=null)cache.close();
    }

    private static CompoundTag encode(Published route,List<RectInt> protect){
        var tag=new CompoundTag();
        var path=new int[route.waypoints().size()*3];int i=0;
        for(var pos:route.waypoints()){path[i++]=pos.x();path[i++]=pos.y();path[i++]=pos.z();}tag.putIntArray("path",path);
        var tiles=new int[route.tiles().size()*6];i=0;
        for(var entry:route.tiles().entrySet()){
            var c=entry.getKey();var t=entry.getValue();tiles[i++]=c.x();tiles[i++]=c.z();tiles[i++]=t.blockY();
            tiles[i++]=t.surface().ordinal();tiles[i++]=t.rise()==null?-1:t.rise().ordinal();tiles[i++]=route.bridge().contains(c)?1:0;
        }
        tag.putIntArray("tiles",tiles);
        var boxes=new int[protect.size()*4];i=0;
        for(var r:protect){boxes[i++]=r.x0();boxes[i++]=r.x1();boxes[i++]=r.z0();boxes[i++]=r.z1();}tag.putIntArray("boxes",boxes);
        return tag;
    }
    private static Published decode(CompoundTag tag,List<RectInt> boxes){
        int[] p=tag.getIntArray("path"),t=tag.getIntArray("tiles"),r=tag.getIntArray("boxes");
        if(p.length%3!=0 || t.length%6!=0 || r.length%4!=0)throw new IllegalArgumentException("Malformed road data");
        var path=new ArrayList<GridPos>();var tiles=new HashMap<Cell,RoadProfile.Tile>();var bridge=new HashSet<Cell>();
        for(int i=0;i<p.length;i+=3)path.add(new GridPos(p[i],p[i+1],p[i+2]));
        for(int i=0;i<t.length;i+=6){var c=new Cell(t[i],t[i+1]);tiles.put(c,new RoadProfile.Tile(t[i+2],RoadProfile.Surface.values()[t[i+3]],t[i+4]<0?null:Direction.values()[t[i+4]]));if(t[i+5]!=0)bridge.add(c);}
        for(int i=0;i<r.length;i+=4)boxes.add(new RectInt(r[i],r[i+1],r[i+2],r[i+3]));
        return new Published(path,tiles,bridge,Map.of());
    }
}
