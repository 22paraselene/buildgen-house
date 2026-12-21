package com.buildgen.plan;

import com.buildgen.style.MaterialPalette;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Dedicated mono-pitch shed roof for the blacksmith shack. It never participates
 * in {@link RoofCatalog}: the main house keeps its gabled roof, while the open
 * annex gets its own lower canopy.
 *
 * <p>The pattern is the user's shack structure generalised to any width and
 * depth: the front row drops to an upper-half slab eave one block below the main
 * canopy; the main canopy is lower-half slabs at {@code floorY + 5} spanning the
 * interior depth and overhanging one column on each side. The reference NBT's
 * tripwire row is an eave-line marker only and is not written.</p>
 */
public final class ShackRoofPlanner {
    public static final String OWNER = "component.shack.roof";
    /** Posts occupy floorY through floorY + 4; the canopy starts at floorY + 5. */
    public static final int POST_BLOCKS = 5;
    public static final int EAVE_ABOVE_FLOOR = 4;
    public static final int MAIN_ABOVE_FLOOR = 5;

    private ShackRoofPlanner() {
    }

    /** Roof slab intents only; posts, floor and walls belong to the shack structure pass. */
    public static List<BlockIntent> plan(ComponentContext context, ShackPlan shack,
            MaterialPalette palette) {
        BlockSpec material = palette.roofSlab();
        BlockSpec bottom = slab(material, "bottom");
        BlockSpec top = slab(material, "top");
        List<BlockIntent> out = new ArrayList<>();
        for (int col = -1; col <= shack.width(); col++) {
            for (int depth = 0; depth < shack.depth(); depth++) {
                out.add(intent(context, shack, depth, col, shack.floorY() + MAIN_ABOVE_FLOOR,
                        bottom));
            }
            // One further overhang row beyond the open front carries the lower eave lip.
            out.add(intent(context, shack, shack.depth(), col, shack.floorY() + EAVE_ABOVE_FLOOR,
                    top));
        }
        return out;
    }

    private static BlockIntent intent(ComponentContext context, ShackPlan shack, int depth, int col,
            int y, BlockSpec state) {
        return new BlockIntent(
                context.toLocal(shack.x(depth, col), y, shack.z(depth, col)),
                state, OWNER, ShackComponent.PRIORITY);
    }

    private static BlockSpec slab(BlockSpec material, String type) {
        Map<String, String> properties = new LinkedHashMap<>(material.properties());
        properties.put("type", type);
        properties.putIfAbsent("waterlogged", "false");
        return BlockSpec.with(material.id(), properties);
    }
}
