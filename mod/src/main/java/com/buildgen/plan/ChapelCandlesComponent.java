package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;

/** Paired low-level lights in the front of a hall, after furniture has reserved access. */
final class ChapelCandlesComponent extends ProfiledHouseComponent {
    static final String ID = "chapel_candles";

    @Override public String id() { return ID; }
    @Override public Phase phase() { return Phase.AFTER_FURNITURE; }
    @Override protected ComponentProfile profile(ComponentContext context) { return context.style().component(ID); }

    @Override protected List<ComponentPlacement> planPlacements(
            ComponentContext context, ComponentSetting setting, ComponentWorld world) {
        var view = RoomInteriorSupport.storeyView(context, world, 1);
        var profile = profile(context);
        var storey = new ComponentPlacement.StoreySpan(view.storeyAnchor(), view.storeyFloor(), view.ceiling());
        var rows = ComponentProfileRenderer.storeyRows(profile.widthVariant(3), storey);
        int lightY = rows.entrySet().stream().filter(e -> e.getValue().stream()
                .anyMatch(s -> s.grid().stream().anyMatch(line -> line.indexOf('C') >= 0))).mapToInt(java.util.Map.Entry::getKey)
                .findFirst().orElseThrow();
        var field = LightField.of(context, world);
        var result = new ArrayList<ComponentPlacement>();
        for (RoomPlan room : view.rooms()) {
            if (RoomInteriorSupport.maxCopiesIfTriggered(context, room, ID, 1) < 2) continue;
            var r = room.bounds().orElseThrow();
            int mid = r.x0() + r.width() / 2;
            int standing = view.storeyFloor() + RoomInteriorSupport.STANDING_OFFSET;
            var terminals = view.terminals().get(room);
            var usable = CellSet.builder();
            for (var c : room.cells()) if (clear(world, context, c.x(), standing, c.z())
                    && clear(world, context, c.x(), standing + 1, c.z())) {
                usable.add(unit(c.x(), c.z()));
            }
            var walkable = usable.build();
            List<ComponentPlacement> best = List.of();
            int bestBrightness = Integer.MAX_VALUE;
            for (int z = r.z1() - 2; z >= r.z1() - 5; z--) {
                for (int distance = 2; distance < r.width() / 2; distance++) {
                    int left = mid - distance, right = mid + distance;
                    if (!valid(context, world, walkable, terminals, standing, lightY, left, z)
                            || !valid(context, world, walkable, terminals, standing, lightY, right, z)) continue;
                    var feet = CellSet.of(unit(left, z)).union(CellSet.of(unit(right, z)));
                    if (!RoomTemplatePlanner.terminalsReachable(room, walkable.difference(feet), terminals)) continue;
                    int leftLight = field.brightnessAt(left, lightY, z);
                    int rightLight = field.brightnessAt(right, lightY, z);
                    if (leftLight < 0 || rightLight < 0) continue;
                    int light = leftLight + rightLight;
                    if (light >= bestBrightness) continue;
                    bestBrightness = light;
                    best = List.of(new ComponentPlacement(room, left, z, Direction.NORTH, Direction.SOUTH, 3, List.of(storey), true),
                            new ComponentPlacement(room, right, z, Direction.NORTH, Direction.SOUTH, 3, List.of(storey), true));
                }
            }
            result.addAll(best);
        }
        return result;
    }

    private static boolean valid(ComponentContext context, ComponentWorld world, CellSet walkable,
            CellSet terminals, int standing, int lightY, int x, int z) {
        return walkable.contains(x, z) && !terminals.contains(x, z)
                && clear(world, context, x, lightY, z)
                && !world.reserved(x, standing, z) && !world.reserved(x, lightY, z)
                && !clear(world, context, x, standing - 1, z);
    }

    private static boolean clear(ComponentWorld world, ComponentContext context, int x, int y, int z) {
        var intent = world.get(context.toLocal(x, y, z));
        return intent == null || intent.state().equals(BlockSpec.AIR);
    }

    private static RectInt unit(int x, int z) { return new RectInt(x, x + 1, z, z + 1); }
}
