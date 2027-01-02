package com.buildgen.worldgen;

import com.buildgen.plan.WorldEntityIntent;
import com.buildgen.world.ContainerLoot;
import com.buildgen.world.EntitySpawner;
import com.buildgen.world.HousePlacer;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.neoforged.neoforge.event.level.BlockEvent;
import org.slf4j.LoggerFactory;

/** Per-level owner. Workers see only the index and immutable plans, never live chunks. */
final class VillageConstruction implements AutoCloseable {
    private static final org.slf4j.Logger LOG=LoggerFactory.getLogger(VillageConstruction.class);
    private static final TicketType<ChunkPos> TICKET=TicketType.create("buildgen_construction",Comparator.comparingLong(ChunkPos::toLong));
    static final int MAX_WRITES=64;
    static final long SLICE_NS=2_000_000L;
    private final ServerLevel level;
    private final DistrictIndex index;
    private final TrialStructure structure;
    private final Runnable dirty;
    private final Queue<ChunkPos> arrivals=new ConcurrentLinkedQueue<>();
    private final Set<ChunkPos> held=new LinkedHashSet<>();
    private final ExecutorService planner=Executors.newSingleThreadExecutor(Thread.ofPlatform().name("BuildGen-construction").daemon().factory());
    private final Map<ChunkPos,Progress> jobs=new LinkedHashMap<>();
    private final Set<ChunkPos> finished=new HashSet<>();
    private final Set<ChunkPos> stopped=new HashSet<>();
    private final Set<Long> edits=new HashSet<>();
    private ChunkPos anchor;
    private CompletableFuture<Plan> planning;
    private boolean closed;
    private int checked,requested,footIndex,shapeIndex;
    private record Obstacle(String kind,ChunkPos owner,BoundingBox box) {}
    private List<Obstacle> obstacles;
    private long peak;

    static final class Progress {
        int plot,offset;
        String identity="";
        final Set<Integer> protectedPlots=new TreeSet<>();
        Progress(){}
        Progress(CompoundTag tag){
            if(!tag.contains("plot",Tag.TAG_INT)||!tag.contains("offset",Tag.TAG_INT)||!tag.contains("identity",Tag.TAG_STRING)
                    ||!tag.contains("protected",Tag.TAG_INT_ARRAY))throw new IllegalArgumentException("Incomplete construction progress");
            plot=tag.getInt("plot");offset=tag.getInt("offset");identity=tag.getString("identity");
            if(plot<0||offset<0||((plot!=0||offset!=0)&&identity.isEmpty()))throw new IllegalArgumentException("Invalid construction cursor");
            for(int n:tag.getIntArray("protected")){
                if(n<0||n>=plot)throw new IllegalArgumentException("Invalid protected plot");
                protectedPlots.add(n);
            }
        }
        CompoundTag save(ChunkPos pos){
            var tag=new CompoundTag();tag.putLong("anchor",pos.toLong());tag.putInt("plot",plot);tag.putInt("offset",offset);
            tag.putString("identity",identity);tag.putIntArray("protected",protectedPlots.stream().mapToInt(Integer::intValue).toArray());return tag;
        }
        void next(boolean protect){if(protect)protectedPlots.add(plot);plot++;offset=0;}
    }
    record House(String id,List<VillageBlocks.Write> blocks,List<ChunkPos> chunks,
                 List<VillageBlocks.Write> feet,Set<BlockPos> fixed,List<WorldEntityIntent> entities) {}
    record Plan(VillageTrial.Published shell,List<House> houses,List<ChunkPos> terrain,String identity,String styleId) {}

    VillageConstruction(ServerLevel level,DistrictIndex index,TrialStructure structure,Runnable dirty,CompoundTag saved){
        this.level=level;this.index=index;this.structure=structure;this.dirty=dirty;
        if(saved==null)return;
        if(saved.getInt("version")!=1||!saved.contains("finished",Tag.TAG_LONG_ARRAY)||!saved.contains("jobs",Tag.TAG_LIST)
                ||!saved.contains("edits",Tag.TAG_LONG_ARRAY))throw new IllegalArgumentException("Invalid construction ledger");
        for(long p:saved.getLongArray("finished"))finished.add(new ChunkPos(p));
        for(long p:saved.getLongArray("edits"))edits.add(p);
        for(var entry:saved.getList("jobs",Tag.TAG_COMPOUND)){
            var tag=(CompoundTag)entry;var pos=new ChunkPos(tag.getLong("anchor"));
            if(!tag.contains("anchor",Tag.TAG_LONG)||finished.contains(pos)||jobs.put(pos,new Progress(tag))!=null)
                throw new IllegalArgumentException("Invalid construction anchor");
        }
    }
    CompoundTag snapshot(){
        for(ChunkPos p;(p=arrivals.poll())!=null;)enqueue(p);
        var tag=new CompoundTag();tag.putInt("version",1);var list=new ListTag();
        jobs.forEach((p,c)->list.add(c.save(p)));tag.put("jobs",list);
        tag.putLongArray("finished",finished.stream().mapToLong(ChunkPos::toLong).toArray());
        tag.putLongArray("edits",edits.stream().mapToLong(Long::longValue).toArray());return tag;
    }
    static void placed(BlockEvent.EntityPlaceEvent e){
        if(!(e.getEntity() instanceof Player))return;
        if(e instanceof BlockEvent.EntityMultiPlaceEvent many){
            for(var s:many.getReplacedBlockSnapshots())edit(e,s.getPos());
        }else edit(e,e.getPos());
    }
    static void broken(BlockEvent.BreakEvent e){edit(e,e.getPos());}
    private static void edit(BlockEvent e,BlockPos p){
        if(e.getLevel() instanceof ServerLevel level){
            var work=PlainsVillages.construction(level);
            if(work!=null && level.getServer().isSameThread())work.changed(p);
        }
    }
    void changed(BlockPos p){
        if(edits.add(ChunkPos.asLong(p.getX(),p.getZ())))dirty.run();
    }
    void discovered(ChunkPos p){arrivals.add(p);}
    private void enqueue(ChunkPos p){
        if(!finished.contains(p)&&!jobs.containsKey(p)){jobs.put(p,new Progress());dirty.run();}
    }
    static Plan compile(VillageTrial.Published shell,VillageTrial.Published full){
        var houses=new ArrayList<House>();var identity=new StringBuilder();
        var fullEntities=full.outdoors().works().entities();
        var remainingEntities=new LinkedHashSet<>(fullEntities.all());
        remainingEntities.removeAll(shell.outdoors().works().entities().all());
        for(var plot:full.outdoors().works().plan().plots()){
            if(RoadRaster.publicPlot(plot.request().role()))continue;
            var site=VillageWorks.withoutDecorativeJobs(plot.site());
            var list=new ArrayList<VillageBlocks.Write>();var chunks=new LinkedHashSet<ChunkPos>();
            for(var w:site.blocks()){
                var g=w.pos();var p=new BlockPos(g.x(),g.y(),g.z());
                var b=new VillageBlocks.Write(p,HousePlacer.toBlockState(w.state()),w.onlyIfReplaceable(),w.lootTable(),w.lootSeed());
                list.add(b);chunks.add(new ChunkPos(p));
            }
            if(list.isEmpty())throw new IllegalStateException("Empty plot "+plot.request());
            list.sort(Comparator.comparing(VillageBlocks.Write::pos).thenComparing(w->!w.state().isAir()));
            identity.append(plot.request().id()).append(':').append(site.plan().resolvedSeed()).append(':').append(plot.bounds()).append(':').append(list.size()).append(';');
            var feet=ColumnSupport.feet(site.blocks()).entrySet().stream().sorted(Map.Entry.comparingByKey())
                    .map(e->new VillageBlocks.Write(e.getKey(),HousePlacer.toBlockState(e.getValue()),false)).toList();
            var supports=new HashSet<BlockPos>();
            for(var foot:feet)supports.add(foot.pos());
            list.removeIf(w->w.onlyIfReplaceable()&&supports.contains(w.pos()));
            var fixed=new HashSet<BlockPos>();
            for(var block:list)if(!block.onlyIfReplaceable())fixed.add(block.pos());
            var entities=new ArrayList<WorldEntityIntent>();
            for(var entity:site.entities()){
                if(remainingEntities.remove(entity)){
                    entities.add(entity);
                    chunks.add(new ChunkPos(entity.pos().x()>>4,entity.pos().z()>>4));
                }
            }
            EntitySpawner.validateAll(entities);
            houses.add(new House(plot.request().id(),List.copyOf(list),List.copyOf(chunks),feet,Set.copyOf(fixed),List.copyOf(entities)));
        }
        var terrain=shell.workChunks().stream().sorted(Comparator.comparingInt((ChunkPos p)->p.getChessboardDistance(shell.centerChunk())).thenComparingLong(ChunkPos::toLong)).toList();
        return new Plan(shell,List.copyOf(houses),terrain,identity.toString(),fullEntities.styleId());
    }
    private void ticket(ChunkPos pos){
        if(held.add(pos))level.getChunkSource().addRegionTicket(TICKET,pos,0,anchor);
    }
    private boolean loaded(ChunkPos pos){return level.getChunkSource().getChunkNow(pos.x,pos.z)!=null;}
    private void release(){
        for(var pos:held)level.getChunkSource().removeRegionTicket(TICKET,pos,0,anchor);
        held.clear();checked=0;footIndex=0;shapeIndex=0;obstacles=null;
    }
    private void reset(){release();anchor=null;planning=null;requested=0;peak=0;}
    void tick(RegionRoads roads){
        if(closed)return;
        if(!level.getServer().isSameThread())throw new IllegalStateException("Construction outside server thread");
        for(ChunkPos p;(p=arrivals.poll())!=null;)enqueue(p);
        if(roads!=null && level.getGameTime()%20==0)roads.constructionReady(this::enqueue);
        try{
            if(anchor==null){
                anchor=jobs.keySet().stream().filter(p->!stopped.contains(p)).findFirst().orElse(null);
                if(anchor==null)return;
                var key=anchor;
                planning=CompletableFuture.supplyAsync(()->index.plan(key).orElseThrow(),planner)
                        .thenCompose(p->Objects.requireNonNull(p.detail()).thenApplyAsync(full->compile(p,full),planner));
                ticket(anchor);return;
            }
            if(!planning.isDone()||!loaded(anchor))return;
            var plan=planning.join();var cursor=jobs.get(anchor);
            if(requested==0){
                var start=level.getChunkSource().getChunkNow(anchor.x,anchor.z).getStartForStructure(structure);
                if(!PlainsVillages.isIndependentStart(start,anchor)||!PlainsVillages.matches(start,plan.shell(),TrialRegistry.PIECE.get()))
                    throw new IllegalStateException("Start differs from registered village");
                if(cursor.identity.isEmpty()){cursor.identity=plan.identity();dirty.run();}
                if(!cursor.identity.equals(plan.identity())||cursor.plot>plan.houses().size())throw new IllegalStateException("Construction identity mismatch");
                if(cursor.plot==plan.houses().size()){
                    LOG.info("Village construction {} plots={} protected={} peakUs={}",anchor,cursor.plot,cursor.protectedPlots,peak/1000);
                    if(cursor.protectedPlots.isEmpty()){finished.add(anchor);jobs.remove(anchor);}else stopped.add(anchor);
                    dirty.run();reset();return;
                }
            }
            // Generate outdoor slices in small windows; never pin the entire village at once.
            if(requested<plan.terrain().size()){
                if(!held.stream().allMatch(this::loaded))return;
                release();ticket(anchor);
                int end=Math.min(requested+4,plan.terrain().size());
                while(requested<end)ticket(plan.terrain().get(requested++));
                return;
            }
            if(!held.stream().allMatch(this::loaded))return;
            if(cursor.plot==plan.houses().size()){
                LOG.info("Village construction {} plots={} protected={} peakUs={}",anchor,cursor.plot,cursor.protectedPlots,peak/1000);
                if(cursor.protectedPlots.isEmpty()){finished.add(anchor);jobs.remove(anchor);}else stopped.add(anchor);
                dirty.run();reset();return;
            }
            var house=plan.houses().get(cursor.plot);
            for(var pos:house.chunks())ticket(pos);
            if(!held.stream().allMatch(this::loaded))return;
            if(obstacles==null){
                var boxes=new LinkedHashSet<Obstacle>();
                for(var cp:house.chunks())for(var ref:level.getChunkSource().getChunkNow(cp.x,cp.z).getAllReferences().entrySet()){
                    for(long key:ref.getValue()){
                        var owner=new ChunkPos(key);if(ref.getKey()==structure&&owner.equals(anchor))continue;
                        if(owner.getChessboardDistance(cp)>8)throw new IllegalStateException("Invalid structure reference");
                        ticket(owner);if(!loaded(owner))return;
                        var start=level.getChunkSource().getChunkNow(owner.x,owner.z).getStartForStructure(ref.getKey());
                        if(start==null||!start.isValid())throw new IllegalStateException("Unknown occupied reference");
                        // Whole-start envelopes include the empty gaps between distant pieces.
                        var kind=String.valueOf(level.registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.STRUCTURE).getKey(ref.getKey()));
                        for(var piece:start.getPieces())boxes.add(new Obstacle(kind,owner,piece.getBoundingBox()));
                    }
                }
                obstacles=List.copyOf(boxes);checked=cursor.offset;
            }
            long begin=System.nanoTime();
            step(house,cursor,begin,plan.styleId());
            peak=Math.max(peak,System.nanoTime()-begin);
        }catch(RuntimeException failure){
            LOG.error("Paused village construction at {}",anchor,failure);
            if(anchor!=null)stopped.add(anchor);reset();
        }
    }
    private boolean protectedAt(House house,BlockPos p){
        return protectedAt(house,p,null);
    }
    private boolean protectedAt(House house,BlockPos p,BlockState expected){
        String reason=null;
        if(level.isOutsideBuildHeight(p))reason="height";
        else if(edits.contains(ChunkPos.asLong(p.getX(),p.getZ())))reason="edited";
        else if(level.getBlockEntity(p)!=null
                && (expected==null || !expected.hasBlockEntity() || level.getBlockState(p)!=expected))
            reason="block entity "+level.getBlockState(p);
        else if(PlainsVillages.roads(level.getChunkSource().randomState()).flatMap(r->r.slice(new ChunkPos(p))).filter(s->s.surface().occupies(p.getX(),p.getZ())).isPresent())reason="external road";
        else for(var obstacle:obstacles)if(obstacle.box().isInside(p)){reason=obstacle.toString();break;}
        if(reason==null)return false;
        LOG.warn("Village {} protecting {} at {} reason={}",anchor,house.id(),p,reason);
        return true;
    }
    private void next(Progress c,boolean protectedSite){
        next(c,protectedSite,0);
    }
    private void next(Progress c,boolean protectedSite,int spawned){
        LOG.info("Village {} plot={} protected={} writes={} entities={}",anchor,c.plot,protectedSite,c.offset,spawned);
        c.next(protectedSite);dirty.run();release();ticket(anchor);
    }
    private void step(House house,Progress c,long begin,String styleId){
        var blocks=house.blocks();
        if(c.offset>blocks.size())throw new IllegalStateException("Cursor past plot");
        for(int i=0;checked<blocks.size()&&i<256;i++){
            var check=blocks.get(checked++);
            if(protectedAt(house,check.pos(),check.state())){next(c,true);return;}
            if(System.nanoTime()-begin>=SLICE_NS)return;
        }
        if(checked<blocks.size())return;
        int first=c.offset;
        for(int n=0;n<MAX_WRITES && c.offset<blocks.size();n++){
            var write=blocks.get(c.offset);var pos=write.pos();
            if(protectedAt(house,pos,write.state())){next(c,true);return;}
            var old=level.getBlockState(pos);
            if(old!=write.state()&&(!write.onlyIfReplaceable()||old.canBeReplaced())){
                if(!level.setBlock(pos,write.state(),Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE))
                    throw new IllegalStateException("Cannot place "+house.id()+" at "+pos);
                if(!write.lootTable().isEmpty())ContainerLoot.apply(level.getBlockEntity(pos),write.lootTable(),write.lootSeed());
                var fluid=write.state().getFluidState();
                if(!fluid.isEmpty())level.scheduleTick(pos,fluid.getType(),fluid.getType().getTickDelay(level));
            }
            c.offset++;dirty.run();
            if(System.nanoTime()-begin>=SLICE_NS)break;
        }
        if(c.offset!=blocks.size())return;
        // Extensions are reconstructed from remaining air below each original foot, never from player position.
        int remaining=MAX_WRITES-(c.offset-first);
        for(;footIndex<house.feet().size();footIndex++){
            if(System.nanoTime()-begin>=SLICE_NS)return;
            var foot=house.feet().get(footIndex);
            var extensions=new ArrayList<ColumnSupport.Extension>();
            ColumnSupport.down(foot.pos(),foot.state(),level::isOutsideBuildHeight,level::getBlockState,
                    p->house.fixed().contains(p)||protectedAt(house,p),extensions);
            for(int i=extensions.size()-1;i>=0;i--){
                if(remaining--<=0||System.nanoTime()-begin>=SLICE_NS)return;
                var e=extensions.get(i);
                if(!level.setBlock(e.pos(),e.state(),Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE))
                    throw new IllegalStateException("Cannot place support at "+e.pos());
            }
        }
        // Refresh connected shapes (fences, panes, walls, corner stairs, connected furniture) once all blocks exist.
        for(;shapeIndex<blocks.size();shapeIndex++){
            if(remaining<=0||System.nanoTime()-begin>=SLICE_NS)return;
            var write=blocks.get(shapeIndex);
            if(!VillageBlocks.needsConnections(write.state()))continue;
            var pos=write.pos();
            var current=level.getBlockState(pos);
            if(current.isAir()||!VillageBlocks.needsConnections(current))continue;
            var refreshed=current;
            for(var direction:Direction.values()){
                var neighbour=pos.relative(direction);
                if(!level.isLoaded(neighbour))continue;
                refreshed=refreshed.updateShape(direction,level.getBlockState(neighbour),level,pos,neighbour);
            }
            if(!refreshed.equals(current)){
                remaining--;
                level.setBlock(pos,refreshed,Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE);
            }
        }
        int spawned=EntitySpawner.spawnVillage(level,house.entities(),styleId);
        if(spawned!=house.entities().size())LOG.info("Village {} plot={} planned={} spawned={} (occupied, replayed or rejected)",
                anchor,c.plot,house.entities().size(),spawned);
        next(c,false,spawned);
    }
    public void close(){
        if(closed)return;closed=true;
        for(ChunkPos p;(p=arrivals.poll())!=null;)enqueue(p);
        release();planner.shutdownNow();
    }
}
