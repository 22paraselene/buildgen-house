package com.buildgen.plan;

import com.buildgen.config.ConfigException;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.MaterialSlot;
import java.util.List;

/** Recheck the top ceiling after hatches, dormers and atria have been written. */
final class AtticInterior {
    private static final MaterialSlot TORCH = MaterialSlot.of("ATTIC_TORCH");

    private AtticInterior() {}

    static void apply(ComponentContext context, ComponentWorld world, List<BlockIntent> out) {
        if (context.topRoof().authored() != null) return;
        int floor = context.roofY();
        CellSet.Builder openings = CellSet.builder();
        CellSet.Builder steps = CellSet.builder();
        CellSet.Builder trim = CellSet.builder();
        for (var position : context.topRoof().cells().keySet()) {
            int x = position.x(), z = position.z();
            BlockIntent block = world.get(context.toLocal(x, floor, z));
            BlockIntent above = world.get(context.toLocal(x, floor + 1, z));
            if (above != null && above.owner().equals("component.attic_ladder")
                    && isStep(above.state())) {
                steps.add(new RectInt(x, x + 1, z, z + 1));
            }
            if (block == null || !block.owner().equals("component.attic_ladder")) {
                continue;
            }
            if (block.state().equals(BlockSpec.AIR)) continue;
            boolean ladder = block.state().id().equals(context.materials().ladder().id());
            (ladder ? openings : trim).add(new RectInt(x, x + 1, z, z + 1));
        }
        AtticSpace space = AtticSpace.of(context.topRoof(), world.owners(), floor, trim.build(), steps.build());
        if (context.topRoof().cells().isEmpty()) return;
        CellSet exits = openings.build().ring4();
        if (!space.regions().isEmpty() && !exits.isEmpty() && !context.config().roof().atticRooms().isEmpty()) {
            int limit = floor + 1 + space.columns().values().stream()
                    .mapToInt(AtticSpace.Column::clearance).max().orElseThrow();
            for (CellSet region : space.regions()) {
                CellSet landings = region.intersection(exits);
                if (!landings.isEmpty()) {
                    RoomTemplatePlanner.furnishAttic(context, world, out, space, region, landings, limit);
                }
            }
        }
        AtticLantern.place(context, space, world, out, exits);
        illuminate(context, space, world, out, exits);
    }

    static boolean isStep(BlockSpec state) {
        return (state.id().endsWith("_slab") && state.property("type").orElse("").equals("bottom"))
                || (state.id().endsWith("_stairs") && state.property("half").orElse("").equals("bottom"));
    }

    private static void illuminate(ComponentContext context, AtticSpace space, ComponentWorld world,
            List<BlockIntent> out, CellSet exits) {
        BlockSpec torch = context.materials().require(TORCH);
        if (!torch.id().equals("minecraft:torch")) {
            throw new ConfigException("ATTIC_TORCH requires a standing minecraft:torch");
        }
        int resolved = context.lightEmission().emission(torch);
        int emission = resolved > 0 ? resolved : 14; // Registry-free vanilla torch.
        LightField field = LightField.of(context, world);
        int floor = context.roofY();
        // A seam between overlapping eaves can cover a ceiling strip outside either
        // piece's interior. Include those floors for lighting only, never for furniture.
        for (int pass = 0; pass < 3; pass++) {
            for (var pos : context.topRoof().cells().keySet()) {
                var column = space.columns().get(pos);
                int x = pos.x(), z = pos.z();
                if (exits.contains(x, z) || (column != null && column.step())) continue;
                int height;
                if (column != null) {
                    height = column.clearance();
                } else {
                    var base = world.get(context.toLocal(x, floor, z));
                    if (base == null || !base.owner().startsWith("ceiling.")
                            || context.topRoof().cells().get(pos).y() <= floor + 1) continue;
                    height = 1;
                }
                // Low edges first, then walking areas, then supported surfaces above furniture.
                if (pass < 2 && (pass == 0) != (height == 1)) continue;
                int first = pass == 2 ? floor + 2 : floor + 1;
                int last = pass == 2 ? floor + height : floor + 1;
                for (int y = first; y <= last; y++) {
                    LocalPos local = context.toLocal(x, y, z);
                    if (world.get(local) != null || world.reserved(x, y, z)
                            || (!field.isEmpty() && field.brightnessAt(x, y, z) != 0)) continue;
                    var support = world.get(context.toLocal(x, y - 1, z));
                    if (support == null || !context.runtime().blocks().supportsFloorTorch(support.state())) {
                        continue;
                    }
                    BlockIntent light = new BlockIntent(local, torch, "component.attic_torch",
                            HouseBlockPlanner.COMPONENT_PRIORITY);
                    out.add(light);
                    world.put(light);
                    field.addSource(x, y, z, emission);
                }
            }
        }
    }
}
