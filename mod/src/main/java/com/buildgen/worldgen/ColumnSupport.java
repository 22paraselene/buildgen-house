package com.buildgen.worldgen;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.material.Fluids;

/** 本区块内的只读承托检查；调用者决定是否、何时施工。 */
public final class ColumnSupport {
    private ColumnSupport() {}

    /** Only surviving, explicitly marked template cells contribute. An authored foundation owns its own layer. */
    public static java.util.Map<BlockPos,com.buildgen.plan.BlockSpec> feet(List<com.buildgen.plan.WorldIntent> blocks){
        var bases=new java.util.HashMap<BlockPos,com.buildgen.plan.BlockSpec>();
        var lowest=new java.util.LinkedHashMap<Long,com.buildgen.plan.WorldIntent>();
        for(var w:blocks){
            if(w.onlyIfReplaceable() || w.state().equals(com.buildgen.plan.BlockSpec.AIR))continue;
            var p=w.pos();
            if("foundation".equals(w.owner()))bases.put(new BlockPos(p.x(),p.y(),p.z()),w.state());
            if(w.extendDown())lowest.merge(com.buildgen.geom.CellSet.columnKey(p.x(),p.z()),w,(a,b)->a.pos().y()<b.pos().y()?a:b);
        }
        var result=new java.util.LinkedHashMap<BlockPos,com.buildgen.plan.BlockSpec>();
        for(var w:lowest.values()){
            var p=w.pos();var first=new BlockPos(p.x(),p.y()-1,p.z());
            var base=bases.get(first);
            result.put(base==null?first:first.below(),base==null?w.state():base);
        }
        return result;
    }

    public enum Kind {
        GROUNDED_DRY, GROUNDED_WATER, WATER_BLOCKED, OTHER_FLUID,
        PROTECTED, UNRELIABLE, TOO_DEEP, OUTSIDE_CHUNK, OUTSIDE_HEIGHT
    }

    public record Probe(int depth,int reads,Kind kind) {
        public boolean grounded() { return kind==Kind.GROUNDED_DRY || kind==Kind.GROUNDED_WATER; }
    }

    public record Extension(BlockPos pos,BlockState state) {
        public Extension { pos=pos.immutable(); }
    }

    public record Plan(List<Probe> probes,List<Extension> writes) {
        public Plan { probes=List.copyOf(probes); writes=List.copyOf(writes); }
        public boolean grounded() { return !probes.isEmpty() && probes.stream().allMatch(Probe::grounded); }
    }

    /** StructurePiece.fillColumnDown: liquid blocks, not merely waterlogged states. */
    public static boolean replaceableByStructure(BlockState s){
        return s.isAir() || s.liquid() || s.is(Blocks.GLOW_LICHEN) || s.is(Blocks.SEAGRASS) || s.is(Blocks.TALL_SEAGRASS);
    }

    public static Probe down(BlockPos first,BlockState material,java.util.function.IntPredicate outside,
            java.util.function.Function<BlockPos,BlockState> read,Predicate<BlockPos> protectedAt,List<Extension> writes){
        if(material.hasBlockEntity() || replaceableByStructure(material))throw new IllegalArgumentException("Invalid pillar material");
        int depth=0,reads=0;boolean wet=false;
        for(var p=first;p.getY()>=Integer.MIN_VALUE+2 && !outside.test(p.getY()) && !outside.test(p.getY()-2);p=p.below()){
            if(protectedAt.test(p))return new Probe(depth,reads,Kind.PROTECTED);
            var state=read.apply(p);reads++;
            if(!replaceableByStructure(state))return new Probe(depth,reads,wet?Kind.GROUNDED_WATER:Kind.GROUNDED_DRY);
            wet|=!state.getFluidState().isEmpty();
            writes.add(new Extension(p,material));depth++;
        }
        return new Probe(depth,reads,Kind.OUTSIDE_HEIGHT);
    }

    public static Plan bridge(ProtoChunk chunk,List<BlockPos> firsts,BlockState material){
        var writes=new ArrayList<Extension>();var probes=new ArrayList<Probe>();
        var columns=new HashSet<Long>();
        for(var pos:firsts){
            if(!chunk.getPos().equals(new net.minecraft.world.level.ChunkPos(pos)) || !columns.add(com.buildgen.geom.CellSet.columnKey(pos.getX(),pos.getZ())))
                throw new IllegalArgumentException("Duplicate or foreign pillar");
            probes.add(down(pos,material,chunk::isOutsideBuildHeight,chunk::getBlockState,
                    p->chunk.getBlockEntityNbt(p)!=null || chunk instanceof VillageOreGuard.Claims c && c.buildgen$getOreClaims().containsKey(p),writes));
        }
        return new Plan(probes,writes);
    }

    /** limit 包含终止格；深度只计可填格，终止格不计深度。 */
    public static Probe probe(ProtoChunk chunk,BlockPos first,int limit,boolean allowWater) {
        return probe(chunk,first,limit,allowWater,ignored->false);
    }

    /** protectedAt 只查询调用方已有保护掩码，不得查询或加载区块。 */
    public static Probe probe(ProtoChunk chunk,BlockPos first,int limit,boolean allowWater,Predicate<BlockPos> protectedAt) {
        Objects.requireNonNull(chunk); Objects.requireNonNull(first); Objects.requireNonNull(protectedAt);
        if (limit<0) throw new IllegalArgumentException("Negative column read limit");
        var home=chunk.getPos();
        if ((first.getX()>>4)!=home.x || (first.getZ()>>4)!=home.z) return new Probe(0,0,Kind.OUTSIDE_CHUNK);
        if (chunk.isOutsideBuildHeight(first)) return new Probe(0,0,Kind.OUTSIDE_HEIGHT);
        var claims=chunk instanceof VillageOreGuard.Claims c?c.buildgen$getOreClaims():null;
        int depth=0,reads=0;
        boolean wet=false;
        while (reads<limit) {
            var pos=first.below(depth);
            if (chunk.isOutsideBuildHeight(pos)) return new Probe(depth,reads,Kind.OUTSIDE_HEIGHT);
            if (protectedAt.test(pos) || claims!=null && claims.containsKey(pos)) return new Probe(depth,reads,Kind.PROTECTED);
            var block=chunk.getBlockState(pos);reads++;
            if (block.hasBlockEntity() || chunk.getBlockEntityNbt(pos)!=null
                    || block.is(Blocks.BEDROCK) || block.is(BlockTags.FEATURES_CANNOT_REPLACE)) return new Probe(depth,reads,Kind.PROTECTED);
            var fluid=block.getFluidState();
            if (!fluid.isEmpty()) {
                var type=fluid.getType();
                if (type!=Fluids.WATER && type!=Fluids.FLOWING_WATER) return new Probe(depth,reads,Kind.OTHER_FLUID);
                if (!allowWater || !block.is(Blocks.WATER)) return new Probe(depth,reads,Kind.WATER_BLOCKED);
                wet=true;
            } else if (!block.isAir()) {
                return new Probe(depth,reads,reliable(block)?(wet?Kind.GROUNDED_WATER:Kind.GROUNDED_DRY):Kind.UNRELIABLE);
            }
            depth++;
        }
        return new Probe(depth,reads,Kind.TOO_DEEP);
    }

    private static boolean reliable(BlockState state) {
        // 空视图只接受本状态自身能提供的完整支撑，不能为动态形状读取邻块。
        String id=net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        // 离线注册表可能未绑定日志标签，仍须识别原版树干。
        boolean trunk=id.endsWith("_log") || id.endsWith("_wood") || id.equals("crimson_stem")
                || id.equals("warped_stem") || id.equals("stripped_crimson_stem") || id.equals("stripped_warped_stem")
                || id.endsWith("_hyphae") || id.equals("mushroom_stem") || id.equals("bamboo_block") || id.equals("stripped_bamboo_block");
        return !trunk && !(state.getBlock() instanceof LeavesBlock) && !state.is(BlockTags.LOGS) && !state.is(BlockTags.LEAVES)
                && solidMaterial(state);
    }

    private static boolean solidMaterial(BlockState state) {
        return !state.hasBlockEntity() && !(state.getBlock() instanceof FallingBlock) && !state.canBeReplaced()
                && state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE,BlockPos.ZERO)
                && state.isFaceSturdy(EmptyBlockGetter.INSTANCE,BlockPos.ZERO,Direction.UP);
    }

    public static Plan plan(ProtoChunk chunk,List<BlockPos> firsts,int limit,boolean allowWater,BlockState material) {
        return plan(chunk,firsts,limit,allowWater,material,ignored->false);
    }

    /** 一个截面只含本区块内各自不同的列；任何失败均不交付写意图。 */
    public static Plan plan(ProtoChunk chunk,List<BlockPos> firsts,int limit,boolean allowWater,BlockState material,
                            Predicate<BlockPos> protectedAt) {
        if (!solidMaterial(Objects.requireNonNull(material)) || !material.getFluidState().isEmpty())
            throw new IllegalArgumentException("Column material must be an unwaterlogged self-supporting full block");
        var probes=new ArrayList<Probe>(firsts.size());
        var columns=new HashSet<Long>();
        for (var first:firsts) {
            if (!columns.add(com.buildgen.geom.CellSet.columnKey(first.getX(),first.getZ())))
                throw new IllegalArgumentException("Duplicate column in support section");
            var result=probe(chunk,first,limit,allowWater,protectedAt);
            probes.add(result);
            if (!result.grounded()) return new Plan(probes,List.of());
        }
        var writes=new ArrayList<Extension>();
        for (int i=0;i<firsts.size();i++) for (int depth=probes.get(i).depth()-1;depth>=0;depth--)
            writes.add(new Extension(firsts.get(i).below(depth),material));
        return new Plan(probes,writes);
    }
}
