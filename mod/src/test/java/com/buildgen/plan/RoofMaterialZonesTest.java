package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.MaterialRules;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.SlotRule;
import com.buildgen.style.VanillaMaterialTags;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/**
 * The roof region slots are placed by role: one column per role must pick the
 * block of its own region slot, not the body roof slot. This is the mapping the
 * geometry-to-block writer owns; the resolver only fills the slots.
 */
class RoofMaterialZonesTest {

    private static final RoofPlan.Piece ONE_WIDE = new RoofPlan.Piece(
            new RectInt(0, 9, 0, 1), RoofPlan.RidgeAxis.X, 0, 1, 0, 1,
            RoofPlan.PieceRole.MAIN, CellSet.of(new RectInt(0, 9, 0, 1)));
    private static final RoofPlan.Piece TWO_WIDE = new RoofPlan.Piece(
            new RectInt(4, 6, 0, 2), RoofPlan.RidgeAxis.X, 0, 1, 0, 1,
            RoofPlan.PieceRole.MAIN, CellSet.of(new RectInt(4, 6, 0, 2)));

    @Test
    void eachRoofRoleUsesItsRegionMaterial() {
        MaterialPalette palette = regionPalette();
        List<BlockIntent> out = new java.util.ArrayList<>();
        HouseBlockPlanner.addRoofPlan(out, plan(), palette,
                Orientation.of(Direction.NORTH), "roof.zone", 0);

        Map<LocalPos, BlockIntent> placed = new java.util.HashMap<>();
        for (BlockIntent intent : out) {
            placed.putIfAbsent(intent.pos(), intent);
        }
        assertZone(placed, 0, 2, "minecraft:oak_stairs", "slope");
        assertZone(placed, 1, 1, "minecraft:birch_stairs", "eave");
        assertZone(placed, 2, 2, "minecraft:oak_stairs", "valley");
        assertZone(placed, 3, 3, "minecraft:jungle_slab", "one-wide ridge");
        assertZone(placed, 4, 3, "minecraft:jungle_stairs", "two-wide ridge");
        assertZone(placed, 5, 3, "minecraft:jungle_slab", "ridge end overhang");
        assertZone(placed, 6, 1, "minecraft:acacia_slab", "flat cover");
        assertZone(placed, 7, 2, "minecraft:stone_bricks", "seam");
    }

    private static void assertZone(
            Map<LocalPos, BlockIntent> placed, int columnX, int y, String expected, String label) {
        LocalPos position = new LocalPos(columnX, y, HouseBlockPlanner.FORWARD_OFFSET);
        BlockIntent intent = placed.get(position);
        assertNotNull(intent, label + " intent missing at " + position);
        assertEquals(expected, intent.state().id(), label);
    }

    private static RoofPlan plan() {
        TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells = new TreeMap<>();
        cells.put(new RoofPlan.Column(0, 0), new RoofPlan.RoofCell(
                2, RoofPlan.Role.SLOPE, ONE_WIDE, Direction.NORTH));
        cells.put(new RoofPlan.Column(1, 0), new RoofPlan.RoofCell(
                1, RoofPlan.Role.EAVE, ONE_WIDE, Direction.NORTH));
        cells.put(new RoofPlan.Column(2, 0), new RoofPlan.RoofCell(
                2, RoofPlan.Role.VALLEY, ONE_WIDE, Direction.EAST));
        cells.put(new RoofPlan.Column(3, 0), new RoofPlan.RoofCell(
                3, RoofPlan.Role.RIDGE, ONE_WIDE, null));
        cells.put(new RoofPlan.Column(4, 0), new RoofPlan.RoofCell(
                3, RoofPlan.Role.RIDGE, TWO_WIDE, Direction.NORTH));
        cells.put(new RoofPlan.Column(5, 0), new RoofPlan.RoofCell(
                3, RoofPlan.Role.RIDGE_OVERHANG, ONE_WIDE, null));
        cells.put(new RoofPlan.Column(6, 0), new RoofPlan.RoofCell(
                1, RoofPlan.Role.FLAT_COVER, ONE_WIDE, null));
        cells.put(new RoofPlan.Column(7, 0), new RoofPlan.RoofCell(
                2, RoofPlan.Role.SOLID, ONE_WIDE, null));
        return new RoofPlan(
                CellSet.of(), 0, List.of(), cells, new TreeMap<>(),
                CellSet.of(), CellSet.of(), List.of(), List.of(), CellSet.of());
    }

    private static MaterialPalette regionPalette() {
        Map<MaterialSlot, SlotRule> rules = new LinkedHashMap<>();
        for (MaterialSlot slot : MaterialSlot.values()) {
            if (slot.optional()) {
                continue;
            }
            rules.put(slot, SlotRule.pinned(BlockSpec.of("minecraft:stone")));
        }
        rules.put(MaterialSlot.ROOF_SURFACE,
                SlotRule.pinned(BlockSpec.of("minecraft:oak_planks")));
        rules.put(MaterialSlot.ROOF_STAIRS,
                SlotRule.pinned(BlockSpec.of("minecraft:oak_stairs")));
        rules.put(MaterialSlot.ROOF_SLAB,
                SlotRule.pinned(BlockSpec.of("minecraft:oak_slab")));
        rules.put(MaterialSlot.ROOF_EAVE_STAIRS,
                SlotRule.pinned(BlockSpec.of("minecraft:birch_stairs")));
        rules.put(MaterialSlot.ROOF_RIDGE_STAIRS,
                SlotRule.pinned(BlockSpec.of("minecraft:jungle_stairs")));
        rules.put(MaterialSlot.ROOF_RIDGE_SLAB,
                SlotRule.pinned(BlockSpec.of("minecraft:jungle_slab")));
        rules.put(MaterialSlot.ROOF_FLAT_SLAB,
                SlotRule.pinned(BlockSpec.of("minecraft:acacia_slab")));
        rules.put(MaterialSlot.ROOF_SEAM_BLOCK,
                SlotRule.pinned(BlockSpec.of("minecraft:stone_bricks")));
        return MaterialResolver.resolve(
                MaterialRules.of(rules), VanillaMaterialTags.DEFAULT, 0L);
    }
}
