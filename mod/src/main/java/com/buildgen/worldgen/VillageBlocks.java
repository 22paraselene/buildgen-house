package com.buildgen.worldgen;

import com.buildgen.geom.CellSet;
import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.BuildingSite;
import com.buildgen.plan.GridPos;
import com.buildgen.plan.WorldIntent;
import com.buildgen.world.ContainerLoot;
import com.buildgen.world.HousePlacer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CrossCollisionBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.PipeBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/** 实验村庄的分块方块计划。只操作传入的生成中区块，不索取相邻区块。 */
public final class VillageBlocks {
    public record Paving(BlockSpec surface, String stairId, BlockSpec support) {}
    public record Write(BlockPos pos, BlockState state, boolean onlyIfReplaceable,
            String lootTable, long lootSeed) {
        public Write(BlockPos pos, BlockState state, boolean onlyIfReplaceable) {
            this(pos, state, onlyIfReplaceable, "", 0L);
        }

        public Write {
            lootTable = lootTable == null ? "" : lootTable;
            if (lootTable.isEmpty()) {
                lootSeed = 0L;
            }
        }
    }
    private final Map<ChunkPos,List<Write>> slices = new HashMap<>();
    private final Map<BlockPos,BlockState> afterClear;
    private final Map<ChunkPos,List<Write>> postBases=new HashMap<>();

    public VillageBlocks(VillageGradePlan plan, List<BuildingSite> sites, List<List<GridPos>> lanes, Paving paving) {
        this(legacyWrites(plan,sites,lanes,paving));
    }

    /** 整网试铺包含广场接驳列，但不使用广场建筑的模板。 */
    public static VillageBlocks roads(RoadNetwork.Result network, RoadProfile.Materials materials, BlockSpec support) {
        VillageGradePlan.requireCompleteRoads(network);
        return works(null,List.of(),network,materials,support,new PublicSpaces.Layout(Map.of(),List.of()));
    }

    static VillageBlocks works(VillageGradePlan grade, List<BuildingSite> sites, RoadNetwork.Result network,
                               RoadProfile.Materials materials, BlockSpec support, PublicSpaces.Layout spaces) {
        var writes = new LinkedHashMap<BlockPos,Write>();
        var clears = new LinkedHashMap<BlockPos,Write>();
        var supportState = HousePlacer.toBlockState(support);
        var air = HousePlacer.toBlockState(BlockSpec.AIR);
        addBuildings(writes,sites);
        network.tiles().forEach((cell,tile) -> {
            var pos = new BlockPos(cell.x(),tile.blockY(),cell.z());
            pave(writes,clears,pos,HousePlacer.toBlockState(tile.spec(materials)),air,supportState);
        });
        if (!sites.isEmpty()) {
            var porch = HousePlacer.toBlockState(BlockSpec.of(materials.full()));
            for (var site : sites) for (var c : site.landing().union(site.approach())) {
                if (network.tiles().containsKey(c)) continue;
                var pos = new BlockPos(c.x(),site.groundY()-1,c.z());
                fill(writes,clears,pos,porch,false);
                if (site.approach().contains(c.x(),c.z())) {
                    put(writes,pos.above(),air,false);
                    put(writes,pos.above(2),air,false);
                }
            }
        }
        for (var feature:spaces.features()) put(writes,feature);
        if (!spaces.paving().isEmpty()) {
            var surface=HousePlacer.toBlockState(BlockSpec.of(materials.full()));
            spaces.paving().forEach((c,y)->{
                var p=new BlockPos(c.x(),y-1,c.z());
                fill(writes,clears,p,surface,false);
                for (int i=1;i<=2;i++) writes.putIfAbsent(p.above(i),new Write(p.above(i),air,false));
            });
        }
        if (grade!=null) addSupports(writes,clears,grade,supportState);
        var result=new VillageBlocks(writes,clears);
        for(var site:sites)result.registerFeet(site.blocks());
        result.registerFeet(spaces.features());
        return result;
    }

    private void registerFeet(List<WorldIntent> intents){
        ColumnSupport.feet(intents).forEach((p,s)->postBases.computeIfAbsent(new ChunkPos(p),k->new ArrayList<>())
                .add(new Write(p,HousePlacer.toBlockState(s),false)));
    }

    static VillageBlocks furniture(List<WorldIntent> features) {
        var writes=new LinkedHashMap<BlockPos,Write>();
        for (var b:features) put(writes,b);
        return new VillageBlocks(writes);
    }

    static VillageBlocks planting(List<FarmPlots.Field> fields,BlockSpec rail,long seed) {
        var writes=new LinkedHashMap<BlockPos,Write>();
        var fence=HousePlacer.toBlockState(rail);
        if (!(fence.getBlock() instanceof FenceBlock)) fence=Blocks.OAK_FENCE.defaultBlockState();
        var crops=List.of(Blocks.WHEAT,Blocks.CARROTS,Blocks.POTATOES,Blocks.BEETROOTS);
        int i=Math.floorMod(com.buildgen.seed.SeedResolver.derive(seed,"farm.crop"),crops.size());
        for (var field:fields) {
            var crop=(CropBlock)crops.get(i++%crops.size());
            addField(writes,field,fence,crop.getStateForAge(crop.getMaxAge()));
        }
        return new VillageBlocks(writes);
    }

    private static void addField(Map<BlockPos,Write> writes,FarmPlots.Field field,BlockState fence,BlockState crop) {
        var soil=Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE,7);
        for (var c:VillageWorks.columns(field)) {
            var p=new BlockPos(c.x(),field.heights().get(c)-1,c.z());
            BlockState ground=null,above=null;
            if (field.water().contains(c)) ground=Blocks.WATER.defaultBlockState();
            else if (field.crops().contains(c)) { ground=soil; above=crop; }
            else if (field.path().contains(c)) ground=Blocks.DIRT_PATH.defaultBlockState();
            else if (field.composters().contains(c)) above=Blocks.COMPOSTER.defaultBlockState();
            else {
                above=fence;
                for (var d:Direction.Plane.HORIZONTAL) {
                    var next=new CellSet.Cell(c.x()+d.getStepX(),c.z()+d.getStepZ());
                    above=above.setValue(PipeBlock.PROPERTY_BY_DIRECTION.get(d),field.fence().contains(next)
                            && field.heights().get(c).equals(field.heights().get(next)));
                }
            }
            if (ground!=null) put(writes,p,ground,false);
            if (above!=null) put(writes,p.above(),above,false);
        }
    }

    private static void pave(Map<BlockPos,Write> writes, Map<BlockPos,Write> clears,
                             BlockPos pos, BlockState surface, BlockState air, BlockState support) {
        put(writes,pos,surface,false);
        put(writes,pos.above(),air,false);
        put(writes,pos.above(2),air,false);
        fill(writes,clears,pos.below(),support,true);
    }

    private static void addBuildings(Map<BlockPos,Write> writes, List<BuildingSite> sites) {
        for (var site : sites) for (WorldIntent block : site.blocks()) {
            put(writes,block);
        }
    }

    private record Staged(Map<BlockPos,Write> writes,Map<BlockPos,Write> clears) {}

    private static Staged legacyWrites(VillageGradePlan plan, List<BuildingSite> sites,
                                       List<List<GridPos>> lanes, Paving paving) {
        var writes = new LinkedHashMap<BlockPos,Write>();
        var clears = new LinkedHashMap<BlockPos,Write>();
        addBuildings(writes,sites);
        // 门廊内已有的地板与门槛优先，只把未铺装的接出格接到独立小路。
        for (var site : sites) for (var c : site.approach()) {
            var p = new GridPos(c.x(),site.groundY()-1,c.z());
            fill(writes,clears,new BlockPos(p.x(),p.y(),p.z()),HousePlacer.toBlockState(paving.surface()),false);
            for (int dy = 1; dy <= 2; dy++) put(writes,p.offset(0,dy,0),BlockSpec.AIR,false);
        }
        var rises = new HashMap<GridPos,Direction>();
        for (var lane : lanes) {
            for (int i = 1; i < lane.size(); i++) {
                var a = lane.get(i-1); var b = lane.get(i);
                if (a.y() == b.y()) continue;
                var low = a.y() < b.y() ? a : b;
                var high = low == a ? b : a;
                var facing = Direction.fromDelta(high.x()-low.x(),0,high.z()-low.z());
                if (facing == null || high.y()-low.y() != 1) throw new IllegalArgumentException("Invalid stair run");
                var old = rises.putIfAbsent(low,facing);
                if (old != null && old != facing) throw new IllegalArgumentException("Two rises at " + low);
            }
        }
        for (var lane : lanes) for (var p : lane) {
            if (!Integer.valueOf(p.y()).equals(plan.target(p.x(),p.z()))) throw new IllegalArgumentException("Road off grade: " + p);
            var rise = rises.get(p);
            put(writes,p.offset(0,-1,0),paving.surface(),false);
            put(writes,p,rise == null ? BlockSpec.AIR : BlockSpec.stair(paving.stairId(),rise,false),false);
            put(writes,p.offset(0,1,0),BlockSpec.AIR,false);
            if (rise != null) put(writes,p.offset(0,2,0),BlockSpec.AIR,false);
        }
        addSupports(writes,clears,plan,HousePlacer.toBlockState(paving.support()));
        return new Staged(writes,clears);
    }

    private static void addSupports(Map<BlockPos,Write> writes, Map<BlockPos,Write> clears,
                                    VillageGradePlan plan, BlockState support) {
        for (var w : List.copyOf(writes.values())) {
            BlockPos p = w.pos();
            Integer target = plan.target(p.getX(),p.getZ());
            if (target == null || p.getY() != target-1 || w.state().isAir()) continue;
            fill(writes,clears,p.below(),support,true);
        }
    }

    // An authored clear precedes the fill so replaceable support can occupy the cleared cell.
    private static void fill(Map<BlockPos,Write> writes, Map<BlockPos,Write> clears,
                             BlockPos pos, BlockState state, boolean replaceable) {
        var prior=writes.get(pos);
        if (prior!=null && !prior.state().isAir()) return;
        if (prior!=null) clears.put(pos,prior);
        writes.put(pos,new Write(pos,state,replaceable));
    }

    private VillageBlocks(Staged staged) {
        this(staged.writes(),staged.clears());
    }

    private VillageBlocks(Map<BlockPos,Write> writes) {
        this(writes,Map.of());
    }

    private VillageBlocks(Map<BlockPos,Write> writes, Map<BlockPos,Write> clears) {
        var filled=new HashMap<BlockPos,BlockState>();
        clears.forEach((pos,w)->{
            slices.computeIfAbsent(new ChunkPos(pos),k->new ArrayList<>()).add(w);
            filled.put(pos,writes.get(pos).state());
        });
        afterClear=Map.copyOf(filled);
        for (var w : writes.values()) slices.computeIfAbsent(new ChunkPos(w.pos()),k -> new ArrayList<>()).add(w);
        slices.replaceAll((key,value) -> List.copyOf(value));
    }

    private static void put(Map<BlockPos,Write> writes, GridPos p, BlockSpec spec, boolean replaceable) {
        put(writes,new BlockPos(p.x(),p.y(),p.z()),HousePlacer.toBlockState(spec),replaceable,"",0L);
    }

    private static void put(Map<BlockPos,Write> writes, WorldIntent intent) {
        put(writes,new BlockPos(intent.pos().x(),intent.pos().y(),intent.pos().z()),
                HousePlacer.toBlockState(intent.state()),intent.onlyIfReplaceable(),
                intent.lootTable(),intent.lootSeed());
    }

    private static void put(Map<BlockPos,Write> writes, BlockPos pos, BlockState state, boolean replaceable) {
        put(writes,pos,state,replaceable,"",0L);
    }

    private static void put(Map<BlockPos,Write> writes, BlockPos pos, BlockState state, boolean replaceable,
                            String lootTable, long lootSeed) {
        var write = new Write(pos,state,replaceable,lootTable,lootSeed);
        var prior = writes.putIfAbsent(pos,write);
        if (prior != null && !prior.equals(write)) throw new IllegalArgumentException("Overlapping works: " + prior + " vs " + write);
    }

    public List<Write> slice(ChunkPos pos) { return slices.getOrDefault(pos,List.of()); }
    Set<ChunkPos> chunks() { return Set.copyOf(slices.keySet()); }

    static VillageBlocks combine(ChunkPos pos,VillageBlocks... sources) {
        var writes=new LinkedHashMap<BlockPos,Write>();
        var clears=new LinkedHashMap<BlockPos,Write>();
        for (var source:sources) for (var w:source.slice(pos)) {
            var phase=w.state().isAir() && source.afterClear.containsKey(w.pos()) ? clears : writes;
            put(phase,w.pos(),w.state(),w.onlyIfReplaceable(),w.lootTable(),w.lootSeed());
        }
        return new VillageBlocks(writes,clears);
    }

    public int apply(ProtoChunk chunk) {
        return write(chunk,ChunkStatus.CARVERS);
    }

    // ChunkStep 只在任务返回后发布 CARVERS；此处仍由当前区块独占写入。
    int afterCarvers(ProtoChunk chunk) {
        return write(chunk,ChunkStatus.SURFACE);
    }

    /** The optional one-block fills are already in the protected write range. Never cap a deeper hole. */
    record SupportPlan(Set<BlockPos> excluded,List<ColumnSupport.Extension> extensions) {}

    SupportPlan planSupports(ProtoChunk chunk,VillageWorks works) {
        var excluded=new HashSet<BlockPos>();
        var extensions=new ArrayList<ColumnSupport.Extension>();
        var fixed=new HashSet<BlockPos>();
        for(var w:slice(chunk.getPos()))if(!w.onlyIfReplaceable())fixed.add(w.pos());
        for(var foot:works.blocks().postBases.getOrDefault(chunk.getPos(),List.of())){
            if(fixed.contains(foot.pos()))continue;
            excluded.add(foot.pos());
            ColumnSupport.down(foot.pos(),foot.state(),chunk::isOutsideBuildHeight,chunk::getBlockState,
                    p->fixed.contains(p)||chunk.getBlockEntityNbt(p)!=null,extensions);
        }
        var roads=works.farmSite().roads().tiles();
        int dry=0,waterOrBlocked=0;
        for(var write:slice(chunk.getPos())) {
            if(!write.onlyIfReplaceable() || write.state().isAir())continue;
            var p=write.pos();int x=p.getX(),z=p.getZ();
            var target=works.grade().target(x,z);
            if(target==null || target-2!=p.getY())continue;
            var cell=new CellSet.Cell(x,z);
            if(!roads.containsKey(cell) && works.plan().plots().stream().noneMatch(plot -> {
                var site=plot.site();
                return site!=null && (site.foundation().contains(x,z) || site.landing().contains(x,z) || site.approach().contains(x,z));
            }))continue;
            if(excluded.contains(p))continue;
            if(afterClear.containsKey(p)){excluded.add(p);continue;}
            var probe=ColumnSupport.probe(chunk,p,12,false);
            if(probe.grounded() && probe.depth()==1)continue;
            excluded.add(p);
            if(!probe.grounded())waterOrBlocked++;
            else if(probe.depth()>1)dry++;
        }
        if(dry+waterOrBlocked>0)org.slf4j.LoggerFactory.getLogger(VillageBlocks.class).warn(
                "Deferred support at {}: deep={} wetOrBlocked={}",chunk.getPos(),dry,waterOrBlocked);
        return new SupportPlan(Set.copyOf(excluded),List.copyOf(extensions));
    }

    int afterCarvers(ProtoChunk chunk,SupportPlan plan) {
        if(chunk.isUpgrading() || chunk.getPersistedStatus()!=ChunkStatus.SURFACE)throw new IllegalStateException("Not after carving");
        for(var e:plan.extensions())chunk.setBlockState(e.pos(),e.state(),false);
        return plan.extensions().size()+write(chunk,ChunkStatus.SURFACE,plan.excluded());
    }

    static boolean needsConnections(BlockState state) {
        var block=state.getBlock();
        if (!state.getFluidState().isEmpty() || block instanceof net.minecraft.world.level.block.StairBlock) return true;
        if (block instanceof CrossCollisionBlock || block instanceof WallBlock) return true;
        if (state.isAir() || state.getProperties().isEmpty()) return false;
        var id=BuiltInRegistries.BLOCK.getKey(block);
        return connectedFurniture(id) || roofConnection(id);
    }

    static boolean roofConnection(ResourceLocation id) {
        return id.getNamespace().equals("mcwroofs") && id.getPath().endsWith("_roof");
    }

    static boolean connectedFurniture(ResourceLocation id) {
        var path=id.getPath();
        return switch (id.getNamespace()) {
            case "another_furniture" -> path.endsWith("_bench") || path.endsWith("_table");
            case "mcwfurnitures" -> path.endsWith("_table");
            default -> false;
        };
    }

    private int write(ProtoChunk chunk,ChunkStatus expected) {
        return write(chunk,expected,Set.of());
    }

    private int write(ProtoChunk chunk,ChunkStatus expected,Set<BlockPos> excludedFills) {
        if (chunk.getPersistedStatus() != expected || chunk.isUpgrading())
            throw new IllegalStateException("Expected a new pre-decoration chunk");
        var slice = slice(chunk.getPos());
        for (var write : slice) if (chunk.isOutsideBuildHeight(write.pos()))
            throw new IllegalArgumentException("Outside build height: " + write.pos());
        int count = 0;
        Map<BlockPos, BlockState> claims = expected==ChunkStatus.SURFACE && chunk instanceof VillageOreGuard.Claims
                && !slice.isEmpty() ? new HashMap<>() : null;
        for (var write : slice) {
            if(write.onlyIfReplaceable() && excludedFills.contains(write.pos()))continue;
            var current = chunk.getBlockState(write.pos());
            // Reapplying a completed slice must not clear the fill from the previous pass.
            if (write.state().isAir() && current==afterClear.get(write.pos())) continue;
            boolean claim = claims!=null && VillageOreGuard.claimable(write);
            if (current == write.state()) {
                if (claim) claims.put(write.pos(),current);
                continue;
            }
            if (write.onlyIfReplaceable() && !current.canBeReplaced()) continue;
            chunk.setBlockState(write.pos(),write.state(),false);
            if (claim && chunk.getBlockState(write.pos())==write.state()) claims.put(write.pos(),write.state());
            // LevelChunk.postProcessGeneration runs the fluid tick and resolves neighbor shapes once neighboring chunks exist.
            if (expected==ChunkStatus.SURFACE && needsConnections(write.state()))
                chunk.markPosForPostprocessing(write.pos());
            if (expected==ChunkStatus.SURFACE && write.state().hasBlockEntity()) {
                if (!write.lootTable().isEmpty()) {
                    // DUMMY promotion only recreates an empty entity; a real type id
                    // makes LevelChunk load the tag (and its loot table) instead.
                    chunk.setBlockEntityNbt(ContainerLoot.pendingLootTag(
                            write.state(),write.pos(),write.lootTable(),write.lootSeed()));
                } else {
                    var tag=new net.minecraft.nbt.CompoundTag();
                    tag.putInt("x",write.pos().getX()); tag.putInt("y",write.pos().getY()); tag.putInt("z",write.pos().getZ());
                    tag.putString("id","DUMMY");
                    chunk.setBlockEntityNbt(tag);
                }
            }
            count++;
        }
        if (claims!=null) VillageOreGuard.publish(chunk,claims);
        return count;
    }
}
