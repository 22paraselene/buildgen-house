package com.buildgen.plan;

import com.buildgen.config.BuildingConfig;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.seed.SeedResolver;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.RandomAccess;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import net.minecraft.core.Direction;

/** 世界坐标。地坪 Y 是行走首格，地板在其下一格；外伸投影用于避让，不自动扩张地基。 */
public record BuildingSite(HousePlan plan, List<WorldIntent> blocks, CellSet foundation, CellSet projection,
                            int groundY, Direction outward, CellSet opening, CellSet landing, CellSet approach,
                            List<WorldIntent> obstructions, List<WorldEntityIntent> entities) {
    /** 村庄接户起点的固定净宽；道路栅格与临街候选都使用这个契约。 */
    public static final int ROAD_ENTRY_WIDTH = 3;
    public BuildingSite {
        if (!(blocks instanceof RotatedBlocks)) blocks = List.copyOf(blocks);
        obstructions = List.copyOf(obstructions);
        entities = List.copyOf(entities == null ? List.of() : entities);
        if (foundation.isEmpty() || opening.isEmpty()) throw new IllegalArgumentException("Missing footprint or entry");
    }

    /** Compatibility constructor for sites without planned entities. */
    public BuildingSite(HousePlan plan, List<WorldIntent> blocks, CellSet foundation, CellSet projection,
                         int groundY, Direction outward, CellSet opening, CellSet landing, CellSet approach,
                         List<WorldIntent> obstructions) {
        this(plan, blocks, foundation, projection, groundY, outward, opening, landing, approach, obstructions, List.of());
    }

    /** 村庄道路只从同一门外步行带的最外端起铺，不把延伸中的格当成路口。 */
    public CellSet roadApproaches() {
        var ends=CellSet.builder();
        var walking=approach.difference(landing);
        boolean extended=false;
        for (var c:walking) {
            int dx=outward.getStepX(),dz=outward.getStepZ();
            if (walking.contains(c.x()+dx,c.z()+dz)) extended=true;
        }
        if (!extended) return walking;
        for (var c:walking) {
            int dx=outward.getStepX(),dz=outward.getStepZ();
            if (!walking.contains(c.x()+dx,c.z()+dz) && canStartRoad(c,outward,projection,foundation,opening,landing))
                ends.add(new RectInt(c.x(),c.x()+1,c.z(),c.z()+1));
        }
        return ends.build();
    }

    /** 同朝向平移已编译的地块，不重新选择门型或旋转世界方块状态。 */
    public BuildingSite translate(int dx, int dy, int dz) {
        UnaryOperator<WorldIntent> move = b -> at(plan.resolvedSeed(),b,b.pos().offset(dx,dy,dz));
        var moved = blocks instanceof RotatedBlocks rotated ? rotated.translate(dx,dy,dz) : blocks.stream().map(move).toList();
        var movedEntities = entities.isEmpty() ? List.<WorldEntityIntent>of()
                : entities.stream().map(e -> entityAt(plan.resolvedSeed(), e, e.pos().offset(dx, dy, dz), e.facing())).toList();
        return new BuildingSite(plan,moved,shift(foundation,dx,dz),shift(projection,dx,dz),
                groundY+dy,outward,shift(opening,dx,dz),shift(landing,dx,dz),shift(approach,dx,dz),
                obstructions.stream().map(move).toList(),movedEntities);
    }

    private static CellSet shift(CellSet cells, int dx, int dz) {
        var out = CellSet.builder();
        for (var rect : cells.rectangles()) out.add(rect.translate(dx,dz));
        return out.build();
    }

    public static BuildingSite generate(GenerationContext context, LightEmissionResolver lights, GenerationRuntime runtime) {
        var assembly = HouseGenerator.assemble(context, lights, runtime);
        return project(context,assembly);
    }

    /** 一个规划批次内共享同一建筑输入，不共享方向相关的后段。 */
    public static Prepared prepare(GenerationContext context, LightEmissionResolver lights, GenerationRuntime runtime) {
        return prepare(context,lights,runtime,null);
    }

    /** 北向实际装配的成品；开放入口也检查门洞平面的净空。 */
    public record North(BuildingSite site, boolean openHall) {
        public North {
            Objects.requireNonNull(site,"site");
            Objects.requireNonNull(site.plan(),"plan");
        }
    }

    /** 调用方须保证北向成品来自同一蓝图、原点和材料运行环境。 */
    public static Prepared prepare(GenerationContext context, LightEmissionResolver lights, GenerationRuntime runtime,
                                   North north) {
        return prepare(context,lights,runtime,north,null);
    }

    public static Prepared prepare(GenerationContext context, LightEmissionResolver lights, GenerationRuntime runtime,
                                    North north, BuildingConfig config) {
        if (config!=null && north!=null) {
            throw new IllegalArgumentException("Explicit site config cannot reuse an unverified north site");
        }
        if (config!=null && (!config.id().equals(context.blueprintId())
                 || !config.category().equals(context.categoryId()) || !config.styleId().equals(context.styleId())))
            throw new IllegalArgumentException("Explicit site config must match the generation context");
        if (north!=null && (north.site().plan().resolvedSeed()!=context.resolvedSeed()
                || north.site().plan().generatorVersion()!=HouseGenerator.GENERATOR_VERSION
                || !north.site().plan().categoryId().equals(context.categoryId())
                || !north.site().plan().styleId().equals(context.styleId())
                || north.site().groundY()!=context.origin().y()+1))
            throw new IllegalArgumentException("North site does not match the generation context");
        return new Prepared(context,lights,runtime,north,config);
    }

    public static final class Prepared {
        private final GenerationContext context;
        private final LightEmissionResolver lights;
        private final GenerationRuntime runtime;
        private final HouseGenerator.PreparedLayouts layouts;
        private North north;

        private Prepared(GenerationContext context, LightEmissionResolver lights, GenerationRuntime runtime, North north,
                         BuildingConfig config) {
            this.context=context;
            this.lights=lights;
            this.runtime=runtime;
            this.north=north;
            layouts=HouseGenerator.prepareLayouts(context,config);
        }

        public BuildingSite actual(Direction facing) {
            if (facing!=Direction.NORTH) return build(facing);
            return north().site();
        }

        public synchronized North north() {
            if (north==null) {
                var target=withFacing(context,Direction.NORTH);
                var assembly=HouseGenerator.assemble(layouts,target,lights,runtime);
                north=new North(project(target,assembly),assembly.doors().hallOpenings().stream().anyMatch(HallOpening::entry));
            }
            return north;
        }

        /** 候选保留北向状态，只能用于选址；施工使用 actual。 */
        public BuildingSite projection(Direction facing) {
            var target=Orientation.of(facing);
            var source=north();
            return facing==Direction.NORTH ? source.site() : source.site().rotateFromNorth(context.origin(),target,source.openHall());
        }

        private BuildingSite build(Direction facing) {
            var target=withFacing(context,facing);
            return project(target,HouseGenerator.assemble(layouts,target,lights,runtime));
        }
    }

    /** 只复用局部占地；方块状态仍属于源朝向，不能从候选投影施工。 */
    public static Function<Direction,BuildingSite> projections(GenerationContext context,
            LightEmissionResolver lights,GenerationRuntime runtime) {
        var assembly=HouseGenerator.assemble(context,lights,runtime);
        return facing->project(withFacing(context,facing),assembly);
    }

    static GenerationContext withFacing(GenerationContext context, Direction facing) {
        return new GenerationContext(context.blueprintId(),context.categoryId(),context.styleId(),
                context.resolvedSeed(),context.origin(),facing,context.style());
    }

    private BuildingSite rotateFromNorth(GridPos origin, Orientation target, boolean openHall) {
        UnaryOperator<GridPos> rotate=p -> target.toWorld(origin,
                new LocalPos(p.x()-origin.x(),p.y()-origin.y(),origin.z()-p.z()));
        var exit=target.toWorldDirection(outward.getAxis()==Direction.Axis.Z ? outward.getOpposite() : outward);
        var entry=rotate(opening,rotate);
        var porch=rotate(landing,rotate);
        var occupied=new HashMap<GridPos,WorldIntent>();
        for (var obstruction : obstructions) {
            var pos=rotate.apply(obstruction.pos());
            occupied.put(pos,at(plan.resolvedSeed(),obstruction,pos));
        }
        // 位置双射不改变门叶校验结果；净空冲突必须按旋转后的入口次序重放。
        var clearance=entryClearance(entry,porch,groundY,exit,openHall,occupied);
        var rotatedBlocks=new RotatedBlocks(new Rotation(blocks,rotate,plan.resolvedSeed()),0,0,0);
        var rotatedEntities=entities.isEmpty() ? List.<WorldEntityIntent>of()
                : entities.stream().map(e -> entityAt(plan.resolvedSeed(), e, rotate.apply(e.pos()),
                        target.toWorldDirection(e.facing().getAxis() == Direction.Axis.Z ? e.facing().getOpposite() : e.facing())))
                        .sorted(BlockIntentCompiler.ENTITY_ORDER).toList();
        return new BuildingSite(plan,rotatedBlocks,rotate(foundation,rotate),rotate(projection,rotate),
                groundY,exit,entry,porch,rotate(approach,rotate),clearance.obstructions(),rotatedEntities);
    }

    private static CellSet rotate(CellSet cells, UnaryOperator<GridPos> rotate) {
        var result=CellSet.builder();
        for (var cell : cells) result.add(column(rotate.apply(new GridPos(cell.x(),0,cell.z()))));
        return result.build();
    }

    private static WorldIntent at(long buildingSeed, WorldIntent block, GridPos pos) {
        String lootTable=block.lootTable();
        long lootSeed=lootTable.isEmpty()?0L:SeedResolver.lootSeed(buildingSeed,pos.x(),pos.y(),pos.z());
        return new WorldIntent(pos,block.state(),block.owner(),block.priority(),block.onlyIfReplaceable(),
                lootTable,lootSeed,block.extendDown());
    }

    private static WorldEntityIntent entityAt(long buildingSeed, WorldEntityIntent entity, GridPos pos, Direction facing) {
        long entitySeed = SeedResolver.entitySeed(buildingSeed, pos.x(), pos.y(), pos.z(), entity.entityId());
        return new WorldEntityIntent(pos, entity.entityId(), facing, entity.owner(),
                entity.persistent(), entity.baby(), entity.variant(), entitySeed);
    }

    private static final class Rotation {
        private final List<WorldIntent> source;
        private final UnaryOperator<GridPos> rotate;
        private final long buildingSeed;
        private volatile List<WorldIntent> sorted;

        private Rotation(List<WorldIntent> source, UnaryOperator<GridPos> rotate,long buildingSeed) {
            this.source=source;
            this.rotate=rotate;
            this.buildingSeed=buildingSeed;
        }

        private List<WorldIntent> sorted() {
            var result=sorted;
            return result==null ? materialize() : result;
        }

        private synchronized List<WorldIntent> materialize() {
            if (sorted==null) sorted=source.stream().map(b -> at(buildingSeed,b,rotate.apply(b.pos())))
                    .sorted(Comparator.comparingInt((WorldIntent b) -> b.pos().y())
                            .thenComparingInt(b -> b.pos().x()).thenComparingInt(b -> b.pos().z())).toList();
            return sorted;
        }
    }

    /** 旧规划可读候选方块；各平移视图共用同一按需旋转结果。 */
    private static final class RotatedBlocks extends AbstractList<WorldIntent> implements RandomAccess {
        private final Rotation rotation;
        private final int dx,dy,dz;

        private RotatedBlocks(Rotation rotation, int dx, int dy, int dz) {
            this.rotation=rotation;
            this.dx=dx;
            this.dy=dy;
            this.dz=dz;
        }

        private RotatedBlocks translate(int dx, int dy, int dz) {
            return new RotatedBlocks(rotation,this.dx+dx,this.dy+dy,this.dz+dz);
        }

        @Override public int size() {
            return rotation.source.size();
        }

        @Override public WorldIntent get(int index) {
            var block=rotation.sorted().get(index);
            return dx==0 && dy==0 && dz==0 ? block : at(rotation.buildingSeed,block,block.pos().offset(dx,dy,dz));
        }
    }

    static BuildingSite planned(GenerationContext context,GroundFloorPlan ground,DoorPlan doors,
            DoorVariantPlanner.Plan variants,CellSet footings,CellSet silhouette,CellSet upper){
        var header=new HousePlan(context.categoryId(),context.styleId(),context.resolvedSeed(),HouseGenerator.GENERATOR_VERSION,
                Direction.NORTH,ground.effectiveFloors(),List.of(),List.of());
        return project(context,ground,doors,variants,header,List.of(),List.of(),footings,silhouette,upper);
    }

    static BuildingSite project(GenerationContext context,HouseGenerator.HouseAssembly assembly) {
        return project(context,assembly.ground(),assembly.doors(),assembly.doorVariants(),assembly.plan(),
                BlockIntentCompiler.compile(assembly.plan(),context),
                BlockIntentCompiler.compileEntities(assembly.plan(),context),null,null,null);
    }

    private static BuildingSite project(GenerationContext context,GroundFloorPlan ground,DoorPlan doors,
            DoorVariantPlanner.Plan variants,HousePlan plan,List<WorldIntent> compiled,
            List<WorldEntityIntent> entities,CellSet land,CellSet outline,CellSet upper){
        var hall = doors.hallOpenings().stream().filter(HallOpening::entry).findFirst();
        var side = hall.map(HallOpening::normal).orElseGet(() -> doors.doors().stream()
                .filter(d -> d.kind() == DoorKind.ENTRY).findFirst().orElseThrow().axis());
        Direction outward = context.orientation().toWorldDirection(Orientation.directionOf(side));
        int y = context.origin().y() + 1;
        var foundation = CellSet.builder();
        var projection = CellSet.builder();
        var opening = CellSet.builder();
        if(land!=null){
            for(var c:land)foundation.add(column(world(context,c)));
            for(var c:outline)projection.add(column(world(context,c)));
        }
        var occupied = new HashMap<GridPos, WorldIntent>();
        for (var block : compiled) {
            if (block.state().equals(BlockSpec.AIR)) continue;
            var p = block.pos();
            projection.add(column(p));
            // 附房地板、柱脚和门槛也会直接接地，并非全部来自主楼 foundation 层。
            if (p.y() < y) foundation.add(column(p));
            if (p.y() == y || p.y() == y+1) occupied.put(p, block);
        }
        if (hall.isPresent()) {
            for (var c : hall.get().columns()) opening.add(column(world(context,c)));
        } else {
            var layout = variants.at(doors.entryWallCell()).orElseThrow();
            for (var leaf : layout.leaves()) {
                var pos = leaf.cell();
                var base = world(context, new CellSet.Cell(pos.x(),pos.z()));
                opening.add(column(base));
                if(land!=null)continue;
                for (int dy = 1; dy <= 2; dy++) {
                    var block = occupied.get(base.offset(0,dy,0));
                    if (block == null || !block.owner().equals("door.entry")
                            || !(dy == 1 ? "lower" : "upper").equals(block.state().properties().get("half")))
                        throw new PlanValidationException("village_entry", "Missing planned door leaf at " + base);
                }
            }
        }
        var entry = opening.build();
        var landing = CellSet.builder();
        for (var c : ground.entryLanding()) landing.add(column(world(context,c)));
        var porch = landing.build();
        var clearance=entryClearance(entry,porch,y,outward,hall.isPresent(),occupied);
        var footings=foundation.build();
        var silhouette=projection.build();
        var approach=clearance.approach();
        if (hall.isEmpty() && clearance.obstructions().isEmpty()) {
            var obstacles=footings;
            if(upper!=null && !upper.isEmpty()){
                // Prefer a path clear of exposed upper corners without choosing posts or enlarging the foundation.
                var corners=CellSet.builder();
                for(var c:upper)if((!upper.contains(c.x()-1,c.z()) || !upper.contains(c.x()+1,c.z()))
                        && (!upper.contains(c.x(),c.z()-1) || !upper.contains(c.x(),c.z()+1)))corners.add(column(world(context,c)));
                obstacles=obstacles.union(corners.build());
            }
            approach=extendApproach(approach,obstacles,silhouette,entry,porch,y,outward,occupied);
        }
        return new BuildingSite(plan,compiled,footings,silhouette,y,outward,
                entry,porch,approach,clearance.obstructions(),entities);
    }

    /** 门前平步可从净空足够的上层外挑下经过；三格接户路本身仍须完全位于建筑投影之外。 */
    static CellSet extendApproach(CellSet approach, CellSet foundation, CellSet projection, CellSet opening,
                                          CellSet porch, int y, Direction outward, Map<GridPos,WorldIntent> occupied) {
        var exits=approach.difference(porch);
        for (var exit:exits) if (canStartRoad(exit,outward,projection,foundation,opening,porch)) return approach;
        var extra=CellSet.builder();
        var front=projection.union(foundation).union(opening).union(porch);
        for (var exit:exits) {
            if (foundation.contains(exit.x(),exit.z())) continue;
            var straight=walkToRoad(exit,y,outward,front,foundation,occupied);
            for (var rect:straight.rectangles()) extra.add(rect);
        }
        var straight=extra.build();
        if (!straight.isEmpty()) return approach.union(straight);

        // 从已有出口横移一格再沿原门向前行，仍只铺不压地基且脚头净空的连续门前平步。
        var best=CellSet.of();
        var right=outward.getClockWise();
        var ordered=new ArrayList<CellSet.Cell>();
        for (var exit:exits) ordered.add(exit);
        ordered.sort(Comparator.comparingInt((CellSet.Cell c)->depth(c.x(),c.z(),right))
                .thenComparingInt(c->depth(c.x(),c.z(),outward)));
        for (var exit:ordered) {
            if (foundation.contains(exit.x(),exit.z())) continue;
            for (var side:List.of(right,outward.getCounterClockWise())) {
                var first=new GridPos(exit.x()+side.getStepX(),y,exit.z()+side.getStepZ());
                if (porch.contains(first.x(),first.z()) || !clearWalk(first,foundation,occupied)) continue;
                var strip=walkToRoad(new CellSet.Cell(first.x(),first.z()),y,outward,front,foundation,occupied);
                if (strip.isEmpty()) continue;
                var path=strip.union(CellSet.of(column(first)));
                if (best.isEmpty() || path.size()<best.size()) best=path;
            }
        }
        return approach.union(best);
    }

    private static CellSet walkToRoad(CellSet.Cell start,int y,Direction outward,CellSet front,CellSet foundation,
                                     Map<GridPos,WorldIntent> occupied) {
        var p=new GridPos(start.x(),y,start.z());
        int end=frontDepth(start,outward,front)+1;
        var strip=CellSet.builder();
        while (depth(p.x(),p.z(),outward)<end) {
            p=p.offset(outward.getStepX(),0,outward.getStepZ());
            if (!clearWalk(p,foundation,occupied)) return CellSet.of();
            strip.add(column(p));
        }
        return strip.build();
    }

    private static boolean clearWalk(GridPos p,CellSet foundation,Map<GridPos,WorldIntent> occupied) {
        return !foundation.contains(p.x(),p.z()) && !occupied.containsKey(p) && !occupied.containsKey(p.offset(0,1,0));
    }

    private static boolean canStartRoad(CellSet.Cell exit, Direction outward, CellSet projection, CellSet foundation,
                                        CellSet opening, CellSet porch) {
        return depth(exit.x(),exit.z(),outward)>frontDepth(exit,outward,projection.union(foundation).union(opening).union(porch));
    }

    private static int frontDepth(CellSet.Cell exit, Direction outward, CellSet footprint) {
        int lane=outward.getAxis()==Direction.Axis.X ? exit.z() : exit.x();
        int end=Integer.MIN_VALUE;
        for (var rect:footprint.rectangles()) {
            int low=outward.getAxis()==Direction.Axis.X ? rect.z0() : rect.x0();
            int high=outward.getAxis()==Direction.Axis.X ? rect.z1() : rect.x1();
            int half=ROAD_ENTRY_WIDTH/2;
            if (low>lane+half || high<=lane-half) continue;
            int x=outward==Direction.EAST ? rect.x1()-1 : rect.x0();
            int z=outward==Direction.SOUTH ? rect.z1()-1 : rect.z0();
            end=Math.max(end,depth(x,z,outward));
        }
        return end;
    }

    private static int depth(int x,int z,Direction outward) {
        return x*outward.getStepX()+z*outward.getStepZ();
    }

    private record EntryClearance(CellSet approach, List<WorldIntent> obstructions) {}

    private static EntryClearance entryClearance(CellSet entry, CellSet porch, int y, Direction outward,
                                                  boolean checkOpening, Map<GridPos,WorldIntent> occupied) {
        var approach = CellSet.builder();
        var conflicts = new ArrayList<WorldIntent>();
        for (var c : entry) {
            var p = new GridPos(c.x(),y,c.z());
            if (checkOpening) check(p, occupied, conflicts);
            do {
                p = p.offset(outward.getStepX(),0,outward.getStepZ());
                approach.add(column(p));
                check(p,occupied,conflicts);
            } while (porch.contains(p.x(),p.z()));
        }
        return new EntryClearance(approach.build(),conflicts);
    }

    private static void check(GridPos p, Map<GridPos,WorldIntent> occupied, List<WorldIntent> conflicts) {
        for (int i = 0; i < 2; i++) {
            var block = occupied.get(p.offset(0,i,0));
            if (block != null) conflicts.add(block);
        }
    }

    private static GridPos world(GenerationContext context, CellSet.Cell cell) {
        return context.orientation().toWorld(context.origin(), ComponentContext.toLocal(cell.x(),0,cell.z(),0));
    }

    private static RectInt column(GridPos pos) {
        return new RectInt(pos.x(),pos.x()+1,pos.z(),pos.z()+1);
    }
}
