package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;

/** Writes the shared faces already reserved by the shell and keeps their crossings usable. */
final class BayRenderer {
    private BayRenderer() {}

    static void render(ComponentContext context, BayPlan bays, List<BlockIntent> out) {
        if (bays == null || bays.structural() && bays.layout().light().isEmpty()) return;
        var world = ComponentWorld.of(out, context.floorY());
        var resolver = new TokenStateResolver(context, bays.layout());
        RoomPlan host = context.ground().floor().roomById(bays.host()).orElseThrow();
        for (BayPlan.Wall wall : bays.walls()) {
            Direction inward = Orientation.directionOf(wall.side()).getOpposite();
            Direction tangent = bays.axis() == com.buildgen.config.RoofConfig.RidgeAxis.Z ? Direction.SOUTH : Direction.EAST;
            var frame = new ComponentPlacement(host, bays.x(wall.x(), bays.front()), bays.z(wall.x(), bays.front()), inward, tangent,
                    inward.getOpposite(), bays.layout().step(), List.of(new ComponentPlacement.StoreySpan(
                            ComponentProfile.Anchor.STOREY_1, context.floorY(), context.roofY())), true,
                    "", "arcade.wall");
            var grid = bays.layout().wall();
            for (int z = bays.onlyShared() ? Math.max(bays.front() + 1, wall.start()) : bays.front() + 1;
                    z <= (bays.onlyShared() ? Math.min(bays.back() - 1, wall.end()) : bays.back() - 1); z++) {
                for (int row = 0; row < grid.size(); row++) {
                    char glyph = grid.get(row).charAt(bays.cycle(z));
                    if (glyph == '.' || !bays.draws(wall, z, grid.size() - row)) continue;
                    place(context, world, resolver, frame, out, bays.x(wall.x(), z), context.floorY() + grid.size() - row,
                            bays.z(wall.x(), z), glyph, "arcade.wall", HouseBlockPlanner.WALL_PRIORITY);
                }
                if (z > wall.start() && z < wall.end()) for (int row = 0; row < bays.outer().size(); row++) {
                    char glyph = bays.outer().get(row).charAt(bays.cycle(z));
                    if (glyph != '.') place(context, world, resolver, frame, out, bays.x(wall.outerCross(), z),
                            context.floorY() + bays.outer().size() - row, bays.z(wall.outerCross(), z),
                            glyph, "arcade.outer", HouseBlockPlanner.WALL_PRIORITY);
                }
                var light = bays.layout().light();
                if (bays.axialLight() || bays.cycle(z) != 0 || z <= wall.start() || z >= bays.lastAxis(wall)) continue;
                for (int row = 0; row < light.size(); row++) {
                    int y = context.floorY() + bays.layout().lightY() + light.size() - 1 - row;
                    for (int col = 0; col < light.get(row).length(); col++) {
                        char glyph = light.get(row).charAt(col);
                        if (glyph == '.') continue;
                        int normal = wall.x() + wall.inward() * (col + 1);
                        int x = bays.x(normal, z), pz = bays.z(normal, z);
                        if (!host.cells().contains(x, pz)) throw BayPlan.fail("light exceeds room at " + new GridPos(x, y, pz));
                        place(context, world, resolver, frame, out, x, y, pz, glyph, "arcade.light",
                                HouseBlockPlanner.COMPONENT_PRIORITY);
                        BlockIntent written = world.get(context.toLocal(x, y, pz));
                        if (written != null && "true".equals(written.state().properties().get("hanging"))) {
                            BlockIntent support = world.get(context.toLocal(x, y + 1, pz));
                            if (support == null || support.state().equals(BlockSpec.AIR)) {
                                throw BayPlan.fail("hanging light has no bracket above " + new GridPos(x, y, pz));
                            }
                        }
                    }
                }
            }
        }
        if (bays.axialLight()) renderAxialLights(context, bays, world, resolver, host, out);
    }

    private record LightCell(int x, int y, int z, char glyph) {}

    private static void renderAxialLights(ComponentContext context, BayPlan bays, ComponentWorld world,
            TokenStateResolver resolver, RoomPlan host, List<BlockIntent> out) {
        var roof = context.topRoof().authoredPieces().stream().filter(piece -> piece.rooms().contains(host)).findFirst().orElseThrow();
        var grid = bays.layout().light();
        int bottom = context.floorY() + bays.layout().lightY(), top = bottom + grid.size() - 1;
        var houseFrame = host.projectionCube();
        boolean zAxis = bays.axis() == com.buildgen.config.RoofConfig.RidgeAxis.Z;
        int min = zAxis ? houseFrame.x0() : houseFrame.z0(), max = zAxis ? houseFrame.x1() - 1 : houseFrame.z1() - 1;
        var approaches = com.buildgen.geom.CellSet.of();
        for (HallOpening opening : context.doors().hallOpenings()) approaches = approaches.union(opening.approaches(host));
        for (int u = bays.front() + bays.layout().step(); u < bays.back(); u += bays.layout().step()) {
            for (int side : new int[]{-1, 1}) {
                int normal = side < 0 ? min : max, front = normal - side;
                int x = bays.x(front, u), z = bays.z(front, u);
                if (approaches.contains(x, z)) continue;
                var column = new RoofPlan.Column(x, z);
                int arch = roof.columns().getOrDefault(column, List.of()).stream().filter(c -> c.y() < roof.baseY())
                        .mapToInt(RoofPlan.AuthoredCell::y).min().orElse(Integer.MIN_VALUE);
                if (arch <= top || !host.cells().contains(x,z)) continue;
                Direction inward = zAxis ? (side < 0 ? Direction.EAST : Direction.WEST)
                        : side < 0 ? Direction.SOUTH : Direction.NORTH;
                Direction tangent = zAxis ? Direction.SOUTH : Direction.EAST;
                var frame = new ComponentPlacement(host, x, z, inward, tangent, inward.getOpposite(), bays.layout().step(),
                        List.of(new ComponentPlacement.StoreySpan(ComponentProfile.Anchor.STOREY_1, context.floorY(), context.roofY())),
                        true, "", "arcade.light");
                var cells = new ArrayList<LightCell>();
                for (int y = arch - 1; y > top; y--) cells.add(new LightCell(x, y, z, grid.getFirst().charAt(0)));
                for (int row = 0; row < grid.size(); row++) for (int col = 0; col < grid.get(row).length(); col++) {
                    char glyph = grid.get(row).charAt(col);
                    if (glyph != '.') {
                        int v = front - side * col;
                        cells.add(new LightCell(bays.x(v,u), top - row, bays.z(v,u), glyph));
                    }
                }
                boolean free = cells.stream().allMatch(c -> host.cells().contains(c.x(), c.z()) && !blocked(world,
                        context.toLocal(c.x(), c.y(), c.z())));
                if (!free) continue;
                for (var cell : cells) {
                    place(context, world, resolver, frame, out, cell.x(), cell.y(), cell.z(), cell.glyph(),
                            "arcade.light", HouseBlockPlanner.COMPONENT_PRIORITY);
                    var placed = world.get(context.toLocal(cell.x(), cell.y(), cell.z()));
                    if ("true".equals(placed.state().properties().get("hanging"))
                            && !blocked(world, context.toLocal(cell.x(), cell.y() + 1, cell.z()))) {
                        throw BayPlan.fail("axial hanging light has no bracket above " + new GridPos(cell.x(), cell.y(), cell.z()));
                    }
                }
            }
        }
    }

    private static boolean blocked(ComponentWorld world, LocalPos pos) {
        var block = world.get(pos);
        return block != null && !block.state().equals(BlockSpec.AIR);
    }

    private static void place(ComponentContext context, ComponentWorld world, TokenStateResolver resolver,
            ComponentPlacement frame, List<BlockIntent> out, int x, int y, int z, char glyph, String owner, int priority) {
        LocalPos pos = context.toLocal(x, y, z);
        BlockSpec state = resolver.state(glyph, frame, Map.of(), pos);
        BlockIntent previous = world.get(pos);
        if (state == null || state.equals(BlockSpec.AIR)) throw BayPlan.fail("glyph '" + glyph + "' has no solid material at "
                + new GridPos(x, y, z));
        if (previous != null && !previous.state().equals(BlockSpec.AIR) && !previous.state().equals(state)) {
            throw BayPlan.fail(owner + " conflicts with " + previous.owner() + " at " + new GridPos(x, y, z));
        }
        BlockIntent added = new BlockIntent(pos, state, owner, priority);
        out.add(added);
        world.put(added);
    }

    static void validateAccess(ComponentContext context, BayPlan bays, List<BlockIntent> out) {
        if (bays == null) return;
        var world = ComponentWorld.of(out, context.floorY());
        for (BayPlan.Wall wall : bays.walls()) {
            for (int z = wall.start() + 1; z < wall.end(); z++) {
                if (!bays.passage(wall, z)) continue;
                for (int x = wall.x() - 1; x <= wall.x() + 1; x++) {
                    int px = bays.x(x, z), pz = bays.z(x, z);
                    BlockIntent floor = world.get(context.toLocal(px, context.floorY(), pz));
                    if (floor == null || floor.state().equals(BlockSpec.AIR)) {
                        throw BayPlan.fail("crossing has no floor at " + new GridPos(px, context.floorY(), pz));
                    }
                    for (int y = 1; y <= 2; y++) {
                        BlockIntent block = world.get(context.toLocal(px, context.floorY() + y, pz));
                        if (block != null && !block.state().equals(BlockSpec.AIR)) {
                            throw BayPlan.fail("crossing blocked by " + block.owner() + " at "
                                    + new GridPos(px, context.floorY() + y, pz));
                        }
                    }
                }
            }
        }
    }
}
