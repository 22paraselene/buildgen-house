package com.buildgen.worldgen;

import com.buildgen.geom.CellSet.Cell;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.GridPos;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.PlainsStyleProfile;
import com.buildgen.world.MinecraftBlockCatalog;
import com.buildgen.worldgen.InterRoadPlanner.Published;
import com.buildgen.worldgen.RuntimeRoads.Endpoint;
import com.buildgen.worldgen.VillageRoadIndex.Edge;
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
    private record Key(long a,long b) {
        static Key of(Edge edge){long a=edge.a().anchor().toLong(),b=edge.b().anchor().toLong();return new Key(Math.min(a,b),Math.max(a,b));}
    }
    private record Proposal(Edge edge,Published route,List<RectInt> protect) {}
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
    private final Deque<Edge> queue=new ArrayDeque<>();
    private final Map<ChunkPos,Endpoint> nodes=new LinkedHashMap<>();
    private final Set<Key> attempted=new HashSet<>();
    private final List<Published> accepted=new ArrayList<>();
    private final ListTag savedEdges=new ListTag();
    private final Set<Key> connected=ConcurrentHashMap.newKeySet();
    private final Set<ChunkPos> failed=new HashSet<>();
    private record Batch(RoadNotices.Target target,Deque<ChunkPos> remaining,Set<Key> required,Set<ChunkPos> unknown,long start){}
    private final Map<RoadNotices.Target,Batch> batches=new LinkedHashMap<>();
    private final RoadNotices notices;
    private final BiFunction<Integer,Integer,TerrainSurvey.Sample> predict;
    private final RoadProfile.Materials materials;
    private final Function<BridgeWorks.Span,BridgeWorks.Design> bridges;
    private volatile RoadPublication snapshot;
    private CompletableFuture<Boolean> job;
    private CompletableFuture<Optional<Endpoint>> warming;
    private volatile RoadGate gate;
    private volatile boolean closed;
    // The server freezes the located street and known neighbors; only the independent planner runs off-thread.
    private void prepareNeighbor(Endpoint street,List<ChunkPos> ranked){
        var anchor=street.anchor();
        var hints=discovery.independentHints(anchor,ranked).stream().filter(p->!nodes.containsKey(p)).toList();
        if(hints.isEmpty())return;
        var nearby=nodes.values().stream().filter(n->RuntimeRoads.withinRange(anchor,n.anchor())).toList();
        var current=new RoadGate(anchor,anchor);
        submit(current,()->{
            for(var pos:hints){
                if(closed || current.finished())return false;
                var other=discovery.independent(pos).orElse(null);
                if(other==null)continue;
                var local=new ArrayList<>(nearby);local.add(street);local.add(other);
                var key=Key.of(new Edge(street,other));
                for(var edge:VillageRoadIndex.edges(local))if(Key.of(edge).equals(key)){
                    if(closed || current.finished() || !attempted.add(key))return false;
                    current.include(pos);
                    LOG.info("Road from located street {} to {}",anchor,pos);
                    return commit(solve(edge,discovery.protect(edge.a(),edge.b())),false);
                }
                return false;
            }
            return false;
        });
    }
    private void submit(RoadGate current,Supplier<Boolean> work){
        gate=current;
        long startedAt=System.nanoTime();
        try{job=CompletableFuture.supplyAsync(work,executor).whenComplete((published,error)->{
            current.release();
            LOG.info("Road planning published={} elapsedMs={}",published,(System.nanoTime()-startedAt)/1000000);
        });}
        catch(RuntimeException failure){current.release();throw failure;}
    }
    CompletableFuture<Void> dependency(ChunkPos pos,int radius){
        var current=gate;
        return current==null || closed?null:current.dependency(pos,radius);
    }
    private int ticks;
    void prioritize(ChunkPos target,net.minecraft.core.Holder<net.minecraft.world.level.levelgen.structure.Structure> type,UUID player){
        if(closed || !inside.test(target) || !discovery.supports(type) || type.unwrapKey().isEmpty()){
            if(player!=null)notices.forget(player);return;
        }
        var destination=new RoadNotices.Target(target,type.unwrapKey().orElseThrow().location().toString());
        if(player!=null)notices.locate(player,destination,job!=null || !batches.isEmpty());
        if(batches.containsKey(destination))return;
        var hints=discovery.neighborhood(target);
        if(!hints.contains(target)){notices.finish(destination,0,0,1);return;}
        batches.put(destination,new Batch(destination,new ArrayDeque<>(hints),new HashSet<>(),new HashSet<>(),System.nanoTime()));
        if(job!=null || warming!=null || batches.size()>1 || type.is(TrialRegistry.KEY) || nodes.containsKey(target))return;
        try{
            var id=type.unwrapKey().orElseThrow().location().toString();
            var street=discovery.locatedStreet(target,id);
            if(street!=null){
                pending.remove(target);seen.add(target.toLong());register(street);
                prepareNeighbor(street,VillageRoadIndex.rank(target,hints));
            }
        }catch(RuntimeException failure){LOG.error("Optional located road preparation failed at {}",target,failure);}
    }

    RegionRoads(ServerLevel level,VillageRoadIndex discovery,Predicate<ChunkPos> inside,String revision,Consumer<CompoundTag> save,Runnable markDirty){
        notices=new RoadNotices((uuid,text)->{
            var player=level.getServer().getPlayerList().getPlayer(uuid);
            if(player!=null && player.serverLevel()==level)player.sendSystemMessage(net.minecraft.network.chat.Component.literal("[BuildGen] "+text));
        },System::nanoTime);
        this.markDirty=markDirty;
        this.level=level;this.discovery=discovery;this.inside=inside;this.revision=revision+"/3";this.save=save;
        worldKey=level.dimension().location()+":"+level.getSeed();
        var style=new PlainsStyleProfile();var palette=MaterialResolver.resolve(style,MinecraftBlockCatalog.INSTANCE,level.getSeed());
        materials=RoadPalette.resolve(style,MinecraftBlockCatalog.INSTANCE,level.getSeed(),palette);
        bridges=RuntimeRoads.bridgeDesign(palette,level.getSeed());
        var gen=(NoiseBasedChunkGenerator)level.getChunkSource().getGenerator();
        RandomState random=level.getChunkSource().randomState();
        var heights=LevelHeightAccessor.create(level.getMinBuildHeight(),level.getHeight());
        var cache=new LinkedHashMap<Long,TerrainSurvey.Sample>(256,.75f,true){
            protected boolean removeEldestEntry(Map.Entry<Long,TerrainSurvey.Sample> entry){return size()>InterRoadPlanner.MAX_SEARCH_COLUMNS;}
        };
        predict=(x,z)->{
            if(Thread.currentThread().isInterrupted())throw new CancellationException();
            return cache.computeIfAbsent(ChunkPos.asLong(x,z),ignored->TerrainSurvey.predict(gen,random,heights,x,z));
        };
    }
    RoadPublication snapshot(){return snapshot;}
    private volatile boolean dirty;
    synchronized RoadPublication bind(ChunkPos pos){if(started.add(pos.toLong()))dirty=true;return snapshot;}
    synchronized long[] boundChunks(){return started.stream().mapToLong(Long::longValue).toArray();}
    private void enqueue(ChunkPos center){
        long key=ChunkPos.asLong(Math.floorDiv(center.x,48),Math.floorDiv(center.z,48));
        if(!windows.add(key))return;
        for(var pos:discovery.scan(center))if(seen.add(pos.toLong()))pending.addLast(pos);
    }
    private void resolveNext(){
        var pos=pending.removeFirst();
        try{discovery.resolve(pos).ifPresent(this::register);}
        catch(RuntimeException ex){failed.add(pos);throw ex;}
    }
    private void register(Endpoint v){
        var pos=v.anchor();nodes.put(pos,v);
        var local=nodes.values().stream().filter(n->pos.equals(n.anchor()) || RuntimeRoads.withinRange(pos,n.anchor())).toList();
        for(var e:VillageRoadIndex.edges(local))if(e.a()==v || e.b()==v){
            queue.addLast(e);
        }
    }
    private List<Edge> edges(){
        return VillageRoadIndex.edges(List.copyOf(nodes.values())).stream().filter(e->!attempted.contains(Key.of(e)))
                .sorted(Comparator.comparingDouble(e->Math.hypot(e.a().anchor().x-e.b().anchor().x,e.a().anchor().z-e.b().anchor().z))).toList();
    }
    private Proposal solve(Edge e,List<RectInt> exclusions){
        // A committed corridor cannot change height when a later edge approaches the same village.
        var keep=new ArrayList<>(exclusions);
        for(var existing:accepted){
            var mask=com.buildgen.geom.CellSet.builder();
            for(var cell:existing.tiles().keySet())mask.add(new RectInt(cell.x(),cell.x()+1,cell.z(),cell.z()+1));
            keep.addAll(mask.build().rectangles());
        }
        long routeStart=System.nanoTime();
        var route=RuntimeRoads.route(e.a(),e.b(),predict,keep);
        LOG.info("Road route {} -> {} solved={} elapsedMs={}",e.a().anchor(),e.b().anchor(),route.isPresent(),(System.nanoTime()-routeStart)/1000000);
        if(route.isEmpty())return null;
        var protect=new ArrayList<>(exclusions);e.a().reserve(protect);e.b().reserve(protect);
        return new Proposal(e,route.get(),List.copyOf(protect));
    }
    private boolean commit(Proposal p,boolean restoring){
        if(p==null)return false;
        var routes=new ArrayList<>(accepted);routes.add(p.route);
        var extra=new RoadPublication(worldKey,revision);
        RoadPublication next;
        try{
            RoadPublication.validate(routes,List.of());
            extra.publish(List.of(p.route),p.protect,materials,bridges);
            next=snapshot==null?extra:snapshot.append(extra);
        }catch(IllegalArgumentException conflict){LOG.info("Road edge declined: {}",conflict.getMessage());return false;}
        var touched=extra.chunks();if(!touched.stream().allMatch(inside))return false;
        var encoded=encode(p);
        synchronized(this){
            if(closed)return false;
            if(!restoring && touched.stream().anyMatch(c->started.contains(c.toLong()))){
                LOG.info("Road edge missed pre-noise window {}",Key.of(p.edge));return false;
            }
            accepted.add(p.route);savedEdges.add(encoded);
            snapshot=next;dirty=true;
            connected.add(Key.of(p.edge));
        }
        var mid=p.route.waypoints().get(p.route.waypoints().size()/2);
        LOG.info("BuildGen road {} {} -> {} {} midpoint={} restored={}",p.edge.a().id(),p.edge.a().anchor(),p.edge.b().id(),p.edge.b().anchor(),mid,restoring);
        return true;
    }
    void start(CompoundTag old){
        var spawn=new ChunkPos(level.getChunkSource().randomState().sampler().findSpawnPosition());
        if(old!=null){
            for(long k:old.getLongArray("started"))started.add(k);
            for(var item:old.getList("edges",Tag.TAG_COMPOUND)){
                var tag=(CompoundTag)item;
                var a=discovery.restore(new ChunkPos(tag.getLong("a")),tag.getString("aid"));
                var b=discovery.restore(new ChunkPos(tag.getLong("b")),tag.getString("bid"));
                if(a==null||b==null||!RuntimeRoads.withinRange(a.anchor(),b.anchor()))throw new IllegalStateException("Saved road endpoint unavailable");
                var edge=new Edge(a,b);attempted.add(Key.of(edge));
                if(!commit(decode(edge,tag),true))throw new IllegalStateException("Saved road conflict");
                nodes.put(a.anchor(),a);nodes.put(b.anchor(),b);seen.add(a.anchor().toLong());seen.add(b.anchor().toLong());
            }
        }
        enqueue(spawn);
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++)if(dx!=0 || dz!=0)
            frontier.addLast(new ChunkPos(spawn.x+dx*48,spawn.z+dz*48));
        if(old==null){
            while(!pending.isEmpty() && nodes.size()<4)resolveNext();
            queue.clear();
            for(var edge:edges()){
                attempted.add(Key.of(edge));
                commit(solve(edge,discovery.protect(edge.a(),edge.b())),false);
            }
            checkpoint();
        }
        LOG.info("BuildGen initial road network nodes={} edges={} restored={}",nodes.size(),accepted.size(),old!=null);
    }
    void tick(){
        if(closed)return;
        notices.tick(id->{var p=level.getServer().getPlayerList().getPlayer(id);return p!=null && p.serverLevel()==level;});
        if(++ticks%(batches.isEmpty()?20:2)!=0)return;
        try{
            if(dirty){dirty=false;markDirty.run();}
            if(job!=null){
                if(!job.isDone())return;
                var ready=job;job=null;
                if(ready.getNow(false))checkpoint();
            }
            if(!batches.isEmpty()){advance(batches.values().iterator().next());return;}
            if(pending.isEmpty()){
                for(var player:level.players())enqueue(player.chunkPosition());
                if(pending.isEmpty() && !frontier.isEmpty())enqueue(frontier.removeFirst());
            }
            if(!pending.isEmpty() && queue.isEmpty())resolveNext();
            while(!queue.isEmpty() && attempted.contains(Key.of(queue.getFirst())))queue.removeFirst();
            if(queue.isEmpty())return;
            startNext();
        }catch(RuntimeException failure){LOG.error("Optional road task failed",failure);}
    }
    // Only called after the worker has settled. An attempted key alone never proves publication.
    private void advance(Batch batch){
        var center=batch.target.anchor();
        if(!batch.remaining.isEmpty()){
            var pos=batch.remaining.getFirst();
            if(warming!=null){
                if(!warming.isDone())return;
                var ready=warming;warming=null;
                try{ready.join().ifPresent(this::register);}
                catch(RuntimeException failure){failed.add(pos);throw failure;}
            }else if(pending.remove(pos) || seen.add(pos.toLong())){
                if(!discovery.independentHints(center,List.of(pos)).isEmpty()){
                    warming=CompletableFuture.supplyAsync(()->discovery.independent(pos),executor);
                    return;
                }
                pending.addFirst(pos);resolveNext();
            }
            batch.remaining.removeFirst();
            var root=nodes.get(center);var other=nodes.get(pos);
            if(root==null || !root.id().equals(batch.target.id())){
                batch.unknown.add(center);batch.remaining.clear();
            }else if(other==null){
                if(failed.contains(pos)||discovery.uncertain(pos))batch.unknown.add(pos);
            }else if(!pos.equals(center)){
                var edge=VillageRoadIndex.edges(List.of(root,other)).getFirst();
                var key=Key.of(edge);batch.required.add(key);
                if(!attempted.contains(key)){queue.addFirst(edge);startNext();}
            }
            return;
        }
        int linked=(int)batch.required.stream().filter(connected::contains).count();
        batches.remove(batch.target);
        LOG.info("Road neighborhood {} linked={} total={} unknown={} elapsedMs={}",center,linked,batch.required.size(),batch.unknown.size(),(System.nanoTime()-batch.start)/1000000);
        notices.finish(batch.target,linked,batch.required.size(),batch.unknown.size());
    }
    private void startNext(){
        var edge=queue.removeFirst();if(!attempted.add(Key.of(edge)))return;
        var protection=List.copyOf(discovery.protect(edge.a(),edge.b()));
        submit(new RoadGate(edge.a().anchor(),edge.b().anchor()),()->commit(solve(edge,protection),false));
    }
    synchronized CompoundTag savedSnapshot(){
        var tag=new CompoundTag();tag.put("edges",savedEdges.copy());
        tag.putLongArray("started",boundChunks());
        return tag;
    }
    private void checkpoint(){save.accept(savedSnapshot());}
    public void close(){
        RoadGate current;
        synchronized(this){if(closed)return;closed=true;current=gate;}
        if(current!=null)current.release();executor.shutdownNow();checkpoint();
    }

    private static CompoundTag encode(Proposal p){
        var tag=new CompoundTag();var a=p.edge.a();var b=p.edge.b();
        tag.putLong("a",a.anchor().toLong());tag.putString("aid",a.id());tag.putLong("b",b.anchor().toLong());tag.putString("bid",b.id());
        var path=new int[p.route.waypoints().size()*3];int i=0;
        for(var pos:p.route.waypoints()){path[i++]=pos.x();path[i++]=pos.y();path[i++]=pos.z();}tag.putIntArray("path",path);
        var tiles=new int[p.route.tiles().size()*6];i=0;
        for(var entry:p.route.tiles().entrySet()){
            var c=entry.getKey();var t=entry.getValue();tiles[i++]=c.x();tiles[i++]=c.z();tiles[i++]=t.blockY();
            tiles[i++]=t.surface().ordinal();tiles[i++]=t.rise()==null?-1:t.rise().ordinal();tiles[i++]=p.route.bridge().contains(c)?1:0;
        }
        tag.putIntArray("tiles",tiles);
        var boxes=new int[p.protect.size()*4];i=0;
        for(var r:p.protect){boxes[i++]=r.x0();boxes[i++]=r.x1();boxes[i++]=r.z0();boxes[i++]=r.z1();}tag.putIntArray("boxes",boxes);
        return tag;
    }
    private static Proposal decode(Edge edge,CompoundTag tag){
        int[] p=tag.getIntArray("path"),t=tag.getIntArray("tiles"),r=tag.getIntArray("boxes");
        if(p.length%3!=0 || t.length%6!=0 || r.length%4!=0)throw new IllegalArgumentException("Malformed road data");
        var path=new ArrayList<GridPos>();var tiles=new HashMap<Cell,RoadProfile.Tile>();var bridge=new HashSet<Cell>();var boxes=new ArrayList<RectInt>();
        for(int i=0;i<p.length;i+=3)path.add(new GridPos(p[i],p[i+1],p[i+2]));
        for(int i=0;i<t.length;i+=6){var c=new Cell(t[i],t[i+1]);tiles.put(c,new RoadProfile.Tile(t[i+2],RoadProfile.Surface.values()[t[i+3]],t[i+4]<0?null:Direction.values()[t[i+4]]));if(t[i+5]!=0)bridge.add(c);}
        for(int i=0;i<r.length;i+=4)boxes.add(new RectInt(r[i],r[i+1],r[i+2],r[i+3]));
        return new Proposal(edge,new Published(path,tiles,bridge,Map.of()),boxes);
    }
}
