package com.buildgen.worldgen;

import com.buildgen.geom.CellSet;
import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.BuildingSite;
import com.buildgen.plan.GridPos;
import com.buildgen.plan.WorldIntent;
import com.buildgen.world.HousePlacer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
    public record Write(BlockPos pos, BlockState state, boolean onlyIfReplaceable) {}
    private final Map<ChunkPos,List<Write>> slices = new HashMap<>();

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
        var supportState = HousePlacer.toBlockState(support);
        var air = HousePlacer.toBlockState(BlockSpec.AIR);
        addBuildings(writes,sites);
        network.tiles().forEach((cell,tile) -> {
            var pos = new BlockPos(cell.x(),tile.blockY(),cell.z());
            pave(writes,pos,HousePlacer.toBlockState(tile.spec(materials)),air,supportState);
        });
        if (!sites.isEmpty()) {
            var porch = HousePlacer.toBlockState(BlockSpec.of(materials.full()));
            for (var site : sites) for (var c : site.landing().union(site.approach())) {
                if (network.tiles().containsKey(c)) continue;
                var pos = new BlockPos(c.x(),site.groundY()-1,c.z());
                var floor = writes.get(pos);
                if (floor==null) put(writes,pos,porch,false);
                else if (floor.state().isAir()) throw new IllegalArgumentException("Empty entrance floor at " + pos);
                if (site.approach().contains(c.x(),c.z())) {
                    put(writes,pos.above(),air,false);
                    put(writes,pos.above(2),air,false);
                }
            }
            addSupports(writes,grade,supportState);
        }
        if (!spaces.paving().isEmpty()) {
            var surface=HousePlacer.toBlockState(BlockSpec.of(materials.full()));
            var features=new LinkedHashMap<BlockPos,Write>();
            for (var feature:spaces.features()) {
                var p=feature.pos();
                var cell=new CellSet.Cell(p.x(),p.z());
                if (!spaces.paving().containsKey(cell) || network.tiles().containsKey(cell))
                    throw new IllegalArgumentException("Public feature outside reserved space: "+p);
                put(features,p,feature.state(),feature.onlyIfReplaceable());
            }
            spaces.paving().forEach((c,y)->{
                var p=new BlockPos(c.x(),y-1,c.z());
                if (!features.containsKey(p)) put(writes,p,surface,false);
                if (!features.containsKey(p.below())) put(writes,p.below(),supportState,true);
                for (int i=1;i<=2;i++) if (!features.containsKey(p.above(i))) put(writes,p.above(i),air,false);
            });
            features.forEach((pos,w)->put(writes,pos,w.state(),w.onlyIfReplaceable()));
        }
        return new VillageBlocks(writes);
    }

    static VillageBlocks furniture(List<WorldIntent> features) {
        var writes=new LinkedHashMap<BlockPos,Write>();
        for (var b:features) put(writes,b.pos(),b.state(),false);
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

    private static void pave(Map<BlockPos,Write> writes, BlockPos pos, BlockState surface, BlockState air, BlockState support) {
        put(writes,pos,surface,false);
        put(writes,pos.above(),air,false);
        put(writes,pos.above(2),air,false);
        var below = writes.get(pos.below());
        if (below==null) put(writes,pos.below(),support,true);
        else if (below.state().isAir()) throw new IllegalArgumentException("Empty paving support at " + pos.below());
    }

    private static void addBuildings(Map<BlockPos,Write> writes, List<BuildingSite> sites) {
        for (var site : sites) for (WorldIntent block : site.blocks()) {
            put(writes,block.pos(),block.state(),block.onlyIfReplaceable());
        }
    }

    private static Map<BlockPos,Write> legacyWrites(VillageGradePlan plan, List<BuildingSite> sites,
                                                    List<List<GridPos>> lanes, Paving paving) {
        var writes = new LinkedHashMap<BlockPos,Write>();
        addBuildings(writes,sites);
        // 门廊内已有的地板与门槛优先，只把未铺装的接出格接到独立小路。
        for (var site : sites) for (var c : site.approach()) {
            var p = new GridPos(c.x(),site.groundY()-1,c.z());
            if (!writes.containsKey(new BlockPos(p.x(),p.y(),p.z()))) put(writes,p,paving.surface(),false);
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
        addSupports(writes,plan,HousePlacer.toBlockState(paving.support()));
        return writes;
    }

    private static void addSupports(Map<BlockPos,Write> writes, VillageGradePlan plan, BlockState support) {
        for (var w : List.copyOf(writes.values())) {
            BlockPos p = w.pos();
            Integer target = plan.target(p.getX(),p.getZ());
            if (target == null || p.getY() != target-1 || w.state().isAir()) continue;
            var below = p.below();
            writes.putIfAbsent(below,new Write(below,support,true));
        }
    }

    private VillageBlocks(Map<BlockPos,Write> writes) {
        for (var w : writes.values()) slices.computeIfAbsent(new ChunkPos(w.pos()),k -> new ArrayList<>()).add(w);
        slices.replaceAll((key,value) -> List.copyOf(value));
    }

    private static void put(Map<BlockPos,Write> writes, GridPos p, BlockSpec spec, boolean replaceable) {
        put(writes,new BlockPos(p.x(),p.y(),p.z()),HousePlacer.toBlockState(spec),replaceable);
    }

    private static void put(Map<BlockPos,Write> writes, BlockPos pos, BlockState state, boolean replaceable) {
        var write = new Write(pos,state,replaceable);
        var prior = writes.putIfAbsent(pos,write);
        if (prior != null && !prior.equals(write)) throw new IllegalArgumentException("Overlapping works: " + prior + " vs " + write);
    }

    public List<Write> slice(ChunkPos pos) { return slices.getOrDefault(pos,List.of()); }

    static VillageBlocks combine(ChunkPos pos,VillageBlocks... sources) {
        var writes=new LinkedHashMap<BlockPos,Write>();
        for (var source:sources) for (var w:source.slice(pos)) put(writes,w.pos(),w.state(),w.onlyIfReplaceable());
        return new VillageBlocks(writes);
    }

    public int apply(ProtoChunk chunk) {
        return write(chunk,ChunkStatus.CARVERS);
    }

    // ChunkStep 只在任务返回后发布 CARVERS；此处仍由当前区块独占写入。
    int afterCarvers(ProtoChunk chunk) {
        return write(chunk,ChunkStatus.SURFACE);
    }

    static boolean needsConnections(BlockState state) {
        var block=state.getBlock();
        if (block instanceof CrossCollisionBlock || block instanceof WallBlock) return true;
        if (state.isAir() || state.getProperties().isEmpty()) return false;
        return connectedFurniture(BuiltInRegistries.BLOCK.getKey(block));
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
        if (chunk.getPersistedStatus() != expected || chunk.isUpgrading())
            throw new IllegalStateException("Expected a new pre-decoration chunk");
        var slice = slice(chunk.getPos());
        for (var write : slice) if (chunk.isOutsideBuildHeight(write.pos()))
            throw new IllegalArgumentException("Outside build height: " + write.pos());
        int count = 0;
        for (var write : slice) {
            var current = chunk.getBlockState(write.pos());
            if (current == write.state() || write.onlyIfReplaceable() && !current.canBeReplaced()) continue;
            chunk.setBlockState(write.pos(),write.state(),false);
            // ProtoChunk 直接写入不触发 updateShape；同块也可能后放相邻桌面、椅背或窗框。
            if (expected==ChunkStatus.SURFACE && needsConnections(write.state()))
                chunk.markPosForPostprocessing(write.pos());
            if (expected==ChunkStatus.SURFACE && write.state().hasBlockEntity()) {
                var tag=new net.minecraft.nbt.CompoundTag();
                tag.putInt("x",write.pos().getX()); tag.putInt("y",write.pos().getY()); tag.putInt("z",write.pos().getZ());
                tag.putString("id","DUMMY");
                chunk.setBlockEntityNbt(tag);
            }
            count++;
        }
        return count;
    }
}
