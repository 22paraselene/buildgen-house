package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.ConfigLoader;
import com.buildgen.config.StateMappings;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.MaterialRules;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.MaterialTags;
import com.buildgen.style.PlainsStyleProfile;
import com.buildgen.style.SlotRule;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** Semantic roof roles, explicit mod candidates and state-only fallback behavior. */
class RoofMaterialCompatibilityTest {

    private static final StateMappings MAPPINGS = ConfigLoader.loadBundledStateMappings();
    private static final List<MaterialSlot> TILES = List.of(
            MaterialSlot.ROOF_SLOPE, MaterialSlot.ROOF_TOP,
            MaterialSlot.ROOF_SHALLOW_LOWER, MaterialSlot.ROOF_SHALLOW_UPPER,
            MaterialSlot.ROOF_STEEP_LOWER, MaterialSlot.ROOF_STEEP_UPPER,
            MaterialSlot.ROOF_ATTIC);

    @Test
    void macawInstalledSelectsExplicitSemanticCandidatesAndAbsentFallsBackToVanilla() {
        PlainsStyleProfile plains = new PlainsStyleProfile();
        MaterialPalette installed = MaterialResolver.resolve(plains.materials(),
                available(id -> id.startsWith("mcwroofs:") || id.startsWith("minecraft:")), 11L);
        Map<MaterialSlot, List<String>> expected = new LinkedHashMap<>();
        expected.put(MaterialSlot.ROOF_SLOPE, List.of(
                "mcwroofs:dark_oak_roof", "mcwroofs:dark_oak_planks_roof"));
        expected.put(MaterialSlot.ROOF_TOP, List.of(
                "mcwroofs:dark_oak_top_roof", "mcwroofs:dark_oak_planks_top_roof"));
        expected.put(MaterialSlot.ROOF_SHALLOW_LOWER, List.of(
                "mcwroofs:dark_oak_upper_lower_roof",
                "mcwroofs:dark_oak_planks_upper_lower_roof"));
        expected.put(MaterialSlot.ROOF_SHALLOW_UPPER, List.of(
                "mcwroofs:dark_oak_lower_roof", "mcwroofs:dark_oak_planks_lower_roof"));
        expected.put(MaterialSlot.ROOF_STEEP_LOWER, List.of(
                "mcwroofs:dark_oak_steep_roof", "mcwroofs:dark_oak_planks_steep_roof"));
        expected.put(MaterialSlot.ROOF_STEEP_UPPER, List.of(
                "mcwroofs:dark_oak_upper_steep_roof",
                "mcwroofs:dark_oak_planks_upper_steep_roof"));
        expected.put(MaterialSlot.ROOF_ATTIC, List.of(
                "mcwroofs:dark_oak_attic_roof", "mcwroofs:dark_oak_planks_attic_roof"));
        for (MaterialSlot slot : TILES) {
            BlockSpec chosen = installed.require(slot);
            assertTrue(expected.get(slot).contains(chosen.id()), slot + " chose " + chosen.id());
            assertEquals("list", installed.source(slot), slot.name());
            assertEquals(BlockSpec.of(chosen.id()), chosen, "edge candidates are naked block ids");
        }

        MaterialPalette vanillaOnly = MaterialResolver.resolve(plains.materials(),
                available(id -> id.startsWith("minecraft:")), 11L);
        assertEquals("minecraft:dark_oak_stairs", vanillaOnly.require(MaterialSlot.ROOF_SLOPE).id());
        assertEquals("minecraft:dark_oak_slab", vanillaOnly.require(MaterialSlot.ROOF_TOP).id());
        assertEquals("minecraft:dark_oak_slab",
                vanillaOnly.require(MaterialSlot.ROOF_SHALLOW_LOWER).id());
        assertEquals("minecraft:dark_oak_planks",
                vanillaOnly.require(MaterialSlot.ROOF_SHALLOW_UPPER).id());
        assertEquals("minecraft:dark_oak_planks",
                vanillaOnly.require(MaterialSlot.ROOF_STEEP_LOWER).id());
        assertEquals("minecraft:dark_oak_stairs",
                vanillaOnly.require(MaterialSlot.ROOF_STEEP_UPPER).id());
        assertEquals("minecraft:dark_oak_stairs", vanillaOnly.require(MaterialSlot.ROOF_ATTIC).id());
    }

    @Test
    void macawStateMappingsUseOnlyPropertiesDeclaredByEachTargetFamily() {
        Map<String, String> stairs = Map.of("facing", "north", "half", "bottom", "shape", "straight");
        Map<MaterialSlot, List<String>> families = new LinkedHashMap<>();
        families.put(MaterialSlot.ROOF_SLOPE, List.of("mcwroofs:dark_oak_roof",
                "mcwroofs:dark_oak_planks_roof"));
        families.put(MaterialSlot.ROOF_SHALLOW_LOWER, List.of(
                "mcwroofs:dark_oak_upper_lower_roof", "mcwroofs:dark_oak_planks_upper_lower_roof"));
        families.put(MaterialSlot.ROOF_SHALLOW_UPPER, List.of(
                "mcwroofs:dark_oak_lower_roof", "mcwroofs:dark_oak_planks_lower_roof"));
        families.put(MaterialSlot.ROOF_STEEP_LOWER, List.of(
                "mcwroofs:dark_oak_steep_roof", "mcwroofs:dark_oak_planks_steep_roof"));
        families.put(MaterialSlot.ROOF_STEEP_UPPER, List.of(
                "mcwroofs:dark_oak_upper_steep_roof", "mcwroofs:dark_oak_planks_upper_steep_roof"));
        for (Map.Entry<MaterialSlot, List<String>> family : families.entrySet()) {
            for (String id : family.getValue()) {
                BlockSpec state = HouseBlockPlanner.roofTileState(family.getKey(),
                    BlockSpec.of(id), Direction.NORTH, false, MAPPINGS);
                assertEquals(stairs, state.properties(), id);
            }
        }
        BlockSpec top = HouseBlockPlanner.roofTileState(MaterialSlot.ROOF_TOP,
                BlockSpec.of("mcwroofs:dark_oak_top_roof"), null, false, MAPPINGS);
        assertEquals(Map.of(), top.properties(), "top_roof has part, not stair or slab properties");
        BlockSpec attic = HouseBlockPlanner.roofTileState(MaterialSlot.ROOF_ATTIC,
                BlockSpec.of("mcwroofs:dark_oak_attic_roof"), Direction.WEST, false, MAPPINGS);
        assertEquals(Map.of("facing", "west"), attic.properties(),
                "attic_roof accepts facing but has neither half nor shape");
    }

    @Test
    void vanillaFallbacksRepeatBlocksButKeepTheirOwnStateShape() {
        Map<String, String> stairs = Map.of("facing", "west", "half", "bottom", "shape", "straight");
        assertEquals(stairs, fallback(MaterialSlot.ROOF_SLOPE, "minecraft:dark_oak_stairs"));
        assertEquals(Map.of("type", "bottom"),
                fallback(MaterialSlot.ROOF_TOP, "minecraft:dark_oak_slab"));
        assertEquals(Map.of("type", "bottom"),
                fallback(MaterialSlot.ROOF_SHALLOW_LOWER, "minecraft:dark_oak_slab"));
        assertEquals(Map.of(),
                fallback(MaterialSlot.ROOF_SHALLOW_UPPER, "minecraft:dark_oak_planks"));
        assertEquals(Map.of(),
                fallback(MaterialSlot.ROOF_STEEP_LOWER, "minecraft:dark_oak_planks"));
        assertEquals(stairs, fallback(MaterialSlot.ROOF_STEEP_UPPER, "minecraft:dark_oak_stairs"));
        assertEquals(stairs, fallback(MaterialSlot.ROOF_ATTIC, "minecraft:dark_oak_stairs"));
    }

    @Test
    void roofWriterUsesMacawForSlopesAndTopCapsWhileFlatCoverKeepsVanillaFallback() {
        Map<MaterialSlot, SlotRule> rules = requiredFallbackRules();
        rules.put(MaterialSlot.ROOF_SLOPE, SlotRule.pinned(BlockSpec.of("mcwroofs:dark_oak_roof")));
        rules.put(MaterialSlot.ROOF_TOP, SlotRule.pinned(BlockSpec.of("mcwroofs:dark_oak_top_roof")));
        MaterialPalette palette = MaterialResolver.resolve(MaterialRules.of(rules),
                com.buildgen.style.VanillaMaterialTags.DEFAULT, 0L);
        Map<LocalPos, BlockIntent> placed = writeRoof(palette, MAPPINGS);

        BlockIntent slope = placed.get(new LocalPos(0, 2, HouseBlockPlanner.FORWARD_OFFSET));
        assertNotNull(slope);
        assertEquals("mcwroofs:dark_oak_roof", slope.state().id());
        assertEquals(Map.of("facing", "south", "half", "bottom", "shape", "straight"),
                slope.state().properties());
        BlockIntent eave = placed.get(new LocalPos(1, 1, HouseBlockPlanner.FORWARD_OFFSET));
        assertEquals("mcwroofs:dark_oak_roof", eave.state().id());
        assertEquals(Map.of("facing", "south", "half", "bottom", "shape", "straight"),
                eave.state().properties());
        BlockIntent valley = placed.get(new LocalPos(2, 2, HouseBlockPlanner.FORWARD_OFFSET));
        assertEquals("mcwroofs:dark_oak_roof", valley.state().id());
        assertEquals("east", valley.state().property("facing").orElseThrow());

        for (int column : List.of(3, 5)) {
            BlockIntent cap = placed.get(new LocalPos(column, 3, HouseBlockPlanner.FORWARD_OFFSET));
            assertNotNull(cap, "top cap intent at " + column);
            assertEquals("mcwroofs:dark_oak_top_roof", cap.state().id());
            assertEquals(Map.of(), cap.state().properties(),
                    "part is not guessed from an unrelated vanilla slab state");
        }
        BlockIntent twoWide = placed.get(new LocalPos(4, 3, HouseBlockPlanner.FORWARD_OFFSET));
        assertEquals("mcwroofs:dark_oak_roof", twoWide.state().id());
        assertEquals(Map.of("facing", "south", "half", "bottom", "shape", "straight"),
                twoWide.state().properties());
        BlockIntent flat = placed.get(new LocalPos(6, 1, HouseBlockPlanner.FORWARD_OFFSET));
        assertEquals("minecraft:dark_oak_slab", flat.state().id());
        assertEquals(Map.of("type", "bottom"), flat.state().properties());
        BlockIntent seam = placed.get(new LocalPos(7, 2, HouseBlockPlanner.FORWARD_OFFSET));
        assertEquals("minecraft:stone_bricks", seam.state().id());
    }

    @Test
    void sameRoofWriterWithOnlyVanillaKeepsOriginalBlocksAndStates() {
        MaterialPalette palette = MaterialResolver.resolve(new PlainsStyleProfile().materials(),
                available(id -> id.startsWith("minecraft:")), 0L);
        Map<LocalPos, BlockIntent> placed = writeRoof(palette, MAPPINGS);
        BlockIntent slope = placed.get(new LocalPos(0, 2, HouseBlockPlanner.FORWARD_OFFSET));
        assertEquals("minecraft:dark_oak_stairs", slope.state().id());
        assertEquals(Map.of("facing", "south", "half", "bottom", "shape", "straight"),
                slope.state().properties());
        BlockIntent cap = placed.get(new LocalPos(3, 3, HouseBlockPlanner.FORWARD_OFFSET));
        assertEquals("minecraft:dark_oak_slab", cap.state().id());
        assertEquals(Map.of("type", "bottom"), cap.state().properties());
        BlockIntent twoWide = placed.get(new LocalPos(4, 3, HouseBlockPlanner.FORWARD_OFFSET));
        assertEquals("minecraft:dark_oak_stairs", twoWide.state().id());
    }

    private static Map<String, String> fallback(MaterialSlot slot, String id) {
        return HouseBlockPlanner.roofTileState(slot, BlockSpec.of(id), Direction.WEST, false,
                MAPPINGS).properties();
    }

    private static MaterialTags available(Predicate<String> usable) {
        return new MaterialTags() {
            @Override
            public List<BlockSpec> candidates(String tag) {
                return List.of();
            }

            @Override
            public List<BlockSpec> blockCandidates(String blockId) {
                return usable.test(blockId) ? List.of(BlockSpec.of(blockId)) : List.of();
            }
        };
    }

    private static Map<MaterialSlot, SlotRule> requiredFallbackRules() {
        Map<MaterialSlot, SlotRule> rules = new LinkedHashMap<>();
        for (MaterialSlot slot : MaterialSlot.values()) {
            if (!slot.optional()) {
                rules.put(slot, SlotRule.pinned(BlockSpec.of("minecraft:stone")));
            }
        }
        rules.put(MaterialSlot.ROOF_SURFACE, SlotRule.pinned(BlockSpec.of("minecraft:oak_planks")));
        rules.put(MaterialSlot.ROOF_STAIRS, SlotRule.pinned(BlockSpec.of("minecraft:dark_oak_stairs")));
        rules.put(MaterialSlot.ROOF_SLAB, SlotRule.pinned(BlockSpec.of("minecraft:dark_oak_slab")));
        rules.put(MaterialSlot.ROOF_SEAM_BLOCK, SlotRule.pinned(BlockSpec.of("minecraft:stone_bricks")));
        return rules;
    }

    private static Map<LocalPos, BlockIntent> writeRoof(
            MaterialPalette palette, StateMappings mappings) {
        List<BlockIntent> out = new ArrayList<>();
        HouseBlockPlanner.addRoofPlan(out, plan(), palette,
                Orientation.of(Direction.NORTH), "roof.compat", 0, mappings);
        Map<LocalPos, BlockIntent> placed = new LinkedHashMap<>();
        for (BlockIntent intent : out) {
            placed.putIfAbsent(intent.pos(), intent);
        }
        return placed;
    }

    private static RoofPlan plan() {
        RoofPlan.Piece oneWide = new RoofPlan.Piece(
                new RectInt(0, 9, 0, 1), RoofPlan.RidgeAxis.X, 0, 1, 0, 1,
                RoofPlan.PieceRole.MAIN, CellSet.of(new RectInt(0, 9, 0, 1)));
        RoofPlan.Piece twoWide = new RoofPlan.Piece(
                new RectInt(4, 6, 0, 2), RoofPlan.RidgeAxis.X, 0, 1, 0, 1,
                RoofPlan.PieceRole.MAIN, CellSet.of(new RectInt(4, 6, 0, 2)));
        TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells = new TreeMap<>();
        cells.put(new RoofPlan.Column(0, 0), new RoofPlan.RoofCell(
                2, RoofPlan.Role.SLOPE, oneWide, Direction.NORTH));
        cells.put(new RoofPlan.Column(1, 0), new RoofPlan.RoofCell(
                1, RoofPlan.Role.EAVE, oneWide, Direction.NORTH));
        cells.put(new RoofPlan.Column(2, 0), new RoofPlan.RoofCell(
                2, RoofPlan.Role.VALLEY, oneWide, Direction.EAST));
        cells.put(new RoofPlan.Column(3, 0), new RoofPlan.RoofCell(
                3, RoofPlan.Role.RIDGE, oneWide, null));
        cells.put(new RoofPlan.Column(4, 0), new RoofPlan.RoofCell(
                3, RoofPlan.Role.RIDGE, twoWide, Direction.NORTH));
        cells.put(new RoofPlan.Column(5, 0), new RoofPlan.RoofCell(
                3, RoofPlan.Role.RIDGE_OVERHANG, oneWide, null));
        cells.put(new RoofPlan.Column(6, 0), new RoofPlan.RoofCell(
                1, RoofPlan.Role.FLAT_COVER, oneWide, null));
        cells.put(new RoofPlan.Column(7, 0), new RoofPlan.RoofCell(
                2, RoofPlan.Role.SOLID, oneWide, null));
        return new RoofPlan(
                CellSet.of(), 0, List.of(), cells, new TreeMap<>(),
                CellSet.of(), CellSet.of(), List.of(), List.of(), CellSet.of());
    }
}
