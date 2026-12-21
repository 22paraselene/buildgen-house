package com.buildgen.plan;

import com.buildgen.style.MaterialPalette;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Dedicated low canopy for the L-shaped blacksmith shack; it never participates
 * in {@link RoofCatalog} or the house's gabled roof.
 *
 * <p>The roof follows the actual outline column by column instead of a fixed
 * rectangle: the main lower-half slabs at {@code floorY + 5} cover exactly the
 * floor cells, while the entrance boundary's outer lip carries the upper-half
 * eave one level lower at {@code floorY + 4}. No lateral or whole-block
 * overhang is added.</p>
 */
public final class ShackRoofPlanner {
    public static final String OWNER = "component.shack.roof";
    /** Posts occupy floorY through floorY + 4; the main canopy starts at floorY + 5. */
    public static final int POST_BLOCKS = 5;
    public static final int EAVE_ABOVE_FLOOR = 4;
    public static final int MAIN_ABOVE_FLOOR = 5;
    /** Above ordinary roof/components, below real shack furniture. */
    public static final int PRIORITY = HouseBlockPlanner.COMPONENT_PRIORITY + 20;

    private ShackRoofPlanner() {
    }

    /** Roof slab intents only; posts, floor and furniture belong to the shack passes. */
    public static List<BlockIntent> plan(ComponentContext context, ShackPlan shack,
            MaterialPalette palette) {
        BlockSpec material = palette.roofSlab();
        BlockSpec bottom = slab(material, "bottom");
        BlockSpec top = slab(material, "top");
        List<BlockIntent> out = new ArrayList<>();
        for (int[] cell : cells(shack.roofMain())) {
            out.add(new BlockIntent(context.toLocal(cell[0],
                    shack.floorY() + MAIN_ABOVE_FLOOR, cell[1]), bottom, OWNER, PRIORITY));
        }
        for (int[] cell : cells(shack.eaveLip())) {
            out.add(new BlockIntent(context.toLocal(cell[0],
                    shack.floorY() + EAVE_ABOVE_FLOOR, cell[1]), top, OWNER, PRIORITY));
        }
        return out;
    }

    private static List<int[]> cells(com.buildgen.geom.CellSet set) {
        List<int[]> out = new ArrayList<>();
        for (var cell : set) {
            out.add(new int[]{cell.x(), cell.z()});
        }
        return out;
    }

    private static BlockSpec slab(BlockSpec material, String type) {
        Map<String, String> properties = new LinkedHashMap<>(material.properties());
        properties.put("type", type);
        properties.putIfAbsent("waterlogged", "false");
        return BlockSpec.with(material.id(), properties);
    }
}