package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import net.minecraft.core.Direction;

/** 世界坐标。地坪 Y 是行走首格，地板在其下一格；外伸投影用于避让，不自动扩张地基。 */
public record BuildingSite(HousePlan plan, List<WorldIntent> blocks, CellSet foundation, CellSet projection,
                           int groundY, Direction outward, CellSet opening, CellSet landing, CellSet approach,
                           List<WorldIntent> obstructions) {
    public BuildingSite {
        blocks = List.copyOf(blocks);
        obstructions = List.copyOf(obstructions);
        if (foundation.isEmpty() || opening.isEmpty()) throw new IllegalArgumentException("Missing footprint or entry");
    }

    /** 同朝向平移已编译的地块，不重新选择门型或旋转世界方块状态。 */
    public BuildingSite translate(int dx, int dy, int dz) {
        java.util.function.Function<WorldIntent,WorldIntent> move = b -> new WorldIntent(
                b.pos().offset(dx,dy,dz),b.state(),b.owner(),b.priority(),b.onlyIfReplaceable());
        return new BuildingSite(plan,blocks.stream().map(move).toList(),shift(foundation,dx,dz),shift(projection,dx,dz),
                groundY+dy,outward,shift(opening,dx,dz),shift(landing,dx,dz),shift(approach,dx,dz),
                obstructions.stream().map(move).toList());
    }

    private static CellSet shift(CellSet cells, int dx, int dz) {
        var out = CellSet.builder();
        for (var rect : cells.rectangles()) out.add(rect.translate(dx,dz));
        return out.build();
    }

    public static BuildingSite generate(GenerationContext context, LightEmissionResolver lights, GenerationRuntime runtime) {
        var assembly = HouseGenerator.assemble(context, lights, runtime);
        var compiled = BlockIntentCompiler.compile(assembly.plan(), context);
        var ground = assembly.ground();
        var doors = assembly.doors();
        var hall = doors.hallOpenings().stream().filter(HallOpening::entry).findFirst();
        var side = hall.map(HallOpening::normal).orElseGet(() -> doors.doors().stream()
                .filter(d -> d.kind() == DoorKind.ENTRY).findFirst().orElseThrow().axis());
        Direction outward = context.orientation().toWorldDirection(Orientation.directionOf(side));
        int y = context.origin().y() + 1;
        var foundation = CellSet.builder();
        var projection = CellSet.builder();
        var opening = CellSet.builder();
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
            var layout = assembly.doorVariants().at(doors.entryWallCell()).orElseThrow();
            for (var leaf : layout.leaves()) {
                var pos = leaf.cell();
                var base = world(context, new CellSet.Cell(pos.x(),pos.z()));
                opening.add(column(base));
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
        var approach = CellSet.builder();
        var conflicts = new ArrayList<WorldIntent>();
        for (var c : entry) {
            var p = new GridPos(c.x(),y,c.z());
            if (hall.isPresent()) check(p, occupied, conflicts);
            do {
                p = p.offset(outward.getStepX(),0,outward.getStepZ());
                approach.add(column(p));
                check(p,occupied,conflicts);
            } while (porch.contains(p.x(),p.z()));
        }
        return new BuildingSite(assembly.plan(),compiled,foundation.build(),projection.build(),y,outward,
                entry,porch,approach.build(),conflicts);
    }

    private static void check(GridPos p, HashMap<GridPos,WorldIntent> occupied, List<WorldIntent> conflicts) {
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
