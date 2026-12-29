package com.buildgen.preview;

import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.LocalPos;
import com.buildgen.plan.Orientation;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;

/** Visual boxes in sixteenths, local right / height / forward. Never used for collisions. */
final class PreviewGeometry {
    record Box(int x, int y, int z, int endX, int endY, int endZ) {}
    private static final Box FULL = new Box(0, 0, 0, 16, 16, 16);
    private static final List<Direction> SIDES = List.of(
            Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST);

    private PreviewGeometry() {}

    static List<Box> boxes(LocalPos pos, Map<LocalPos, BlockSpec> scene, Orientation orientation) {
        BlockSpec state = scene.get(pos);
        String id = state.id();
        if (id.equals("minecraft:tripwire")) return List.of(new Box(0,0,0,16,1,16));
        if (id.equals("minecraft:candle")) return List.of(new Box(7,0,7,9,7,9));
        if (id.equals("minecraft:poppy") || id.equals("minecraft:allium") || id.equals("minecraft:oxeye_daisy")) {
            return List.of(new Box(7, 0, 7, 9, 8, 9), new Box(4, 7, 4, 12, 11, 12));
        }
        if (id.equals("minecraft:bell") && state.property("attachment").orElse("").equals("floor")) {
            boolean alongX = localSide(facing(state), orientation).getAxis() == Direction.Axis.Z;
            return List.of(new Box(5, 4, 5, 11, 13, 11), new Box(4, 3, 4, 12, 6, 12),
                    alongX ? new Box(0, 13, 6, 16, 16, 10) : new Box(6, 13, 0, 10, 16, 16),
                    alongX ? new Box(0, 0, 6, 3, 13, 10) : new Box(6, 0, 0, 10, 13, 3),
                    alongX ? new Box(13, 0, 6, 16, 13, 10) : new Box(6, 0, 13, 10, 13, 16));
        }
        if (id.endsWith("_slab")) {
            return switch (state.property("type").orElse("bottom")) {
                case "bottom" -> List.of(new Box(0, 0, 0, 16, 8, 16));
                case "top" -> List.of(new Box(0, 8, 0, 16, 16, 16));
                default -> List.of(FULL);
            };
        }
        if (id.endsWith("_stairs")) return stairs(state, orientation);
        if (id.endsWith("_wall")) return wall(pos, state, scene, orientation);
        if (id.endsWith("_door") || id.endsWith("_trapdoor") || id.endsWith(":ladder")) {
            return List.of(panel(state, orientation));
        }
        if (id.endsWith("_fence") || pane(id)) return rails(pos, state, scene, orientation);
        if (id.endsWith("_bed")) {
            var bed = new ArrayList<Box>();
            bed.add(new Box(0, 3, 0, 16, 9, 16));
            Direction end = facing(state);
            if (!state.property("part").orElse("foot").equals("head")) end = end.getOpposite();
            Direction local = localSide(end, orientation);
            for (int u : new int[]{0, 13}) {
                int x = local.getStepX() == 0 ? u : local == Direction.WEST ? 0 : 13;
                int z = local.getStepZ() == 0 ? u : local == Direction.NORTH ? 0 : 13;
                bed.add(new Box(x, 0, z, x + 3, 3, z + 3));
            }
            return bed;
        }
        if (id.endsWith(":chest") || id.endsWith("_chest")) return List.of(new Box(1, 0, 1, 15, 14, 15));
        if (id.endsWith(":lectern")) return List.of(new Box(0, 0, 0, 16, 2, 16),
                new Box(4, 2, 4, 12, 13, 12), new Box(0, 13, 0, 16, 16, 16));
        if (id.endsWith(":scaffolding")) {
            var legs = new ArrayList<Box>();
            legs.add(new Box(0, 14, 0, 16, 16, 16));
            for (int x : new int[]{0, 14}) for (int z : new int[]{0, 14}) {
                legs.add(new Box(x, 0, z, x + 2, 14, z + 2));
            }
            return legs;
        }
        if (id.endsWith(":lantern") || id.endsWith("_lantern") && !id.contains("sea_lantern")) {
            int y = state.property("hanging").orElse("false").equals("true") ? 6 : 0;
            return List.of(new Box(5, y, 5, 11, y + 10, 11));
        }
        return List.of(FULL);
    }

    private static Direction facing(BlockSpec state) {
        String name = state.property("facing").orElse("north");
        return SIDES.stream().filter(d -> d.getSerializedName().equals(name)).findFirst().orElseThrow();
    }

    private static Direction localSide(Direction world, Orientation orientation) {
        return SIDES.stream().filter(d -> orientation.toWorldDirection(d) == world).findFirst().orElseThrow();
    }

    private static Box panel(BlockSpec state, Orientation orientation) {
        boolean open = state.property("open").orElse("false").equals("true");
        boolean hatch = state.id().endsWith("_trapdoor");
        if (hatch && !open) {
            int y = state.property("half").orElse("bottom").equals("top") ? 13 : 0;
            return new Box(0, y, 0, 16, y + 3, 16);
        }
        Direction normal = facing(state);
        if (open && !hatch && state.id().endsWith("_door")) {
            normal = state.property("hinge").orElse("left").equals("right")
                    ? normal.getCounterClockWise() : normal.getClockWise();
        }
        return switch (localSide(normal.getOpposite(), orientation)) {
            case NORTH -> new Box(0, 0, 0, 16, 16, 3);
            case SOUTH -> new Box(0, 0, 13, 16, 16, 16);
            case EAST -> new Box(13, 0, 0, 16, 16, 16);
            case WEST -> new Box(0, 0, 0, 3, 16, 16);
            default -> throw new IllegalArgumentException("vertical panel");
        };
    }

    private static boolean pane(String id) {
        return id.endsWith("glass_pane") || id.endsWith(":iron_bars");
    }

    private static List<Box> rails(LocalPos p, BlockSpec block, Map<LocalPos, BlockSpec> scene,
            Orientation orientation) {
        boolean thin = pane(block.id());
        int edge = thin ? 7 : 6;
        var boxes = new ArrayList<Box>();
        boxes.add(new Box(edge, 0, edge, 16 - edge, 16, 16 - edge));
        for (Direction d : SIDES) {
            BlockSpec neighbor = scene.get(new LocalPos(p.right() + d.getStepX(), p.y(),
                    p.forward() + d.getStepZ()));
            boolean inferred = solidApproximation(neighbor) || neighbor != null && (thin
                    ? pane(neighbor.id()) || neighbor.id().endsWith("_wall")
                    : neighbor.id().endsWith("_fence") || neighbor.id().endsWith("_fence_gate"));
            String key = orientation.toWorldDirection(d).getSerializedName();
            if (!block.property(key).map(Boolean::parseBoolean).orElse(inferred)) continue;
            for (int y : thin ? new int[]{0} : new int[]{6, 12}) {
                int high = thin ? 16 : y + 3;
                boxes.add(switch (d) {
                    case NORTH -> new Box(7, y, 0, 9, high, edge);
                    case SOUTH -> new Box(7, y, 16 - edge, 9, high, 16);
                    case WEST -> new Box(0, y, 7, edge, high, 9);
                    case EAST -> new Box(16 - edge, y, 7, 16, high, 9);
                    default -> throw new IllegalArgumentException("vertical rail");
                });
            }
        }
        return boxes;
    }

    private static List<Box> stairs(BlockSpec state, Orientation orientation) {
        boolean top = state.property("half").orElse("bottom").equals("top");
        String shape = state.property("shape").orElse("straight");
        Direction facing = localSide(facing(state), orientation);
        var boxes = new ArrayList<Box>();
        boxes.add(new Box(0, top ? 8 : 0, 0, 16, top ? 16 : 8, 16));
        // Test left/right in world space. The local frame reflects the forward axis.
        for (int x : new int[]{0, 8}) {
            for (int z : new int[]{0, 8}) {
                boolean rises = facing.getStepX() == (x == 0 ? -1 : 1)
                        || facing.getStepZ() == (z == 0 ? -1 : 1);
                Direction leftSide = facing.getCounterClockWise();
                boolean left = leftSide.getStepX() == (x == 0 ? -1 : 1)
                        || leftSide.getStepZ() == (z == 0 ? -1 : 1);
                boolean side = shape.endsWith("_left") == left;
                if (shape.startsWith("outer_") ? rises && side : rises || shape.startsWith("inner_") && side) {
                    boxes.add(new Box(x, top ? 0 : 8, z, x + 8, top ? 8 : 16, z + 8));
                }
            }
        }
        return boxes;
    }

    private static List<Box> wall(LocalPos p, BlockSpec state, Map<LocalPos, BlockSpec> scene,
            Orientation orientation) {
        var boxes = new ArrayList<Box>();
        var arms = new java.util.EnumMap<Direction, Integer>(Direction.class);
        BlockSpec above = scene.get(new LocalPos(p.right(), p.y() + 1, p.forward()));
        boolean covered = solidApproximation(above);
        for (Direction d : SIDES) {
            BlockSpec adjacent = scene.get(new LocalPos(p.right() + d.getStepX(), p.y(),
                    p.forward() + d.getStepZ()));
            boolean connect = solidApproximation(adjacent) || adjacent != null
                    && (adjacent.id().endsWith("_wall") || adjacent.id().contains("glass_pane")
                    || adjacent.id().endsWith("iron_bars"));
            String key = orientation.toWorldDirection(d).getSerializedName();
            String arm = state.property(key).orElse(connect ? (covered ? "tall" : "low") : "none");
            if ("low".equals(arm) || "tall".equals(arm)) arms.put(d, arm.equals("low") ? 14 : 16);
        }
        boolean line = arms.size() == 2 && arms.containsKey(arms.keySet().iterator().next().getOpposite());
        boolean post = state.property("up").map(Boolean::parseBoolean)
                .orElse(!line || above != null && above.id().endsWith("_wall")
                        && above.property("up").orElse("true").equals("true"));
        int inner = post ? 4 : 8;
        if (post) boxes.add(new Box(4, 0, 4, 12, 16, 12));
        arms.forEach((d, h) -> boxes.add(switch (d) {
            case NORTH -> new Box(5, 0, 0, 11, h, inner);
            case EAST -> new Box(16 - inner, 0, 5, 16, h, 11);
            case SOUTH -> new Box(5, 0, 16 - inner, 11, h, 16);
            case WEST -> new Box(0, 0, 5, inner, h, 11);
            default -> throw new IllegalArgumentException("vertical wall arm");
        }));
        return boxes;
    }

    private static boolean solidApproximation(BlockSpec block) {
        if (block == null) return false;
        String id = block.id();
        if (id.endsWith("_slab")) return block.property("type").orElse("").equals("double");
        return !id.endsWith("_wall") && !id.endsWith("_stairs") && !id.contains("pane")
                && !id.contains("fence") && !id.contains("door") && !id.contains("lantern")
                && !id.contains("torch") && !id.contains("candle") && !id.contains("ladder")
                && !id.endsWith("_bed") && !id.endsWith("chest") && !id.endsWith(":lectern")
                && !id.endsWith(":scaffolding") && !id.contains("chain") && !id.contains("bars") && !id.endsWith(":air");
    }
}
