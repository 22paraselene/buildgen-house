package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;

import com.buildgen.plan.BlockSpec;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.MaterialRules;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.SlotRule;
import com.buildgen.style.StyleProfile;
import com.buildgen.style.StyleRegistry;
import com.buildgen.world.HousePlacer;
import com.buildgen.world.MinecraftBlockCatalog;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.block.state.properties.StairsShape;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class RoadPaletteTest {
    private static final MinecraftBlockCatalog TAGS = MinecraftBlockCatalog.INSTANCE;
    private static final MaterialSlot ROAD = MaterialSlot.of("ROAD");
    private static final MaterialSlot SLAB = MaterialSlot.of("ROAD_SLAB");
    private static final MaterialSlot STAIRS = MaterialSlot.of("ROAD_STAIRS");

    @BeforeAll static void bootstrap() {
        assertNotNull(OverworldFixture.VANILLA);
    }

    @Test void bundledRoadConfigProvidesUsablePaving() {
        var plains = StyleRegistry.find("plains").orElseThrow();
        var slots = plains.materials().explicitSlots();
        assertTrue(slots.keySet().containsAll(List.of(ROAD, SLAB, STAIRS)));
        long seed = 19;
        var selected = RoadPalette.resolve(plains, TAGS, seed);
        var configured = MaterialResolver.resolve(plains, TAGS, seed);
        assertTrue(configured.tiers(ROAD).stream().flatMap(List::stream)
                .anyMatch(spec -> spec.id().equals(selected.full())), "The configured road must be used");
        assertUsable(selected);
        var variants = plains.materials().catalog().families().values().stream()
                .flatMap(family -> family.variants().values().stream())
                .filter(variant -> selected.full().equals(variant.getOrDefault("BLOCK", variant.get("PLANKS"))))
                .toList();
        assertUsesAvailableFamilyShape(variants, "SLAB", SlabBlock.class, selected.slab());
        assertUsesAvailableFamilyShape(variants, "STAIRS", StairBlock.class, selected.stair());
    }

    @Test void exactFamilyTakesPriorityOverConfiguredFallbacks() {
        var style = fixture(Map.of(ROAD, fixed("mud_bricks"), SLAB, fixed("stone_slab"),
                STAIRS, fixed("stone_stairs")));
        var selected = RoadPalette.resolve(style, TAGS, 5);
        assertEquals(new RoadProfile.Materials(mc("mud_bricks"), mc("mud_brick_slab"),
                mc("mud_brick_stairs")), selected);
        assertUsable(selected);
    }

    @Test void oneMissingShapeLeavesTheOtherFamilyShapeInPlace() {
        var style = fixture(Map.of(ROAD, fixed("smooth_stone"), SLAB, fixed("stone_slab"),
                STAIRS, fixed("polished_diorite_stairs")));
        var selected = RoadPalette.resolve(style, TAGS, -5);
        assertEquals(new RoadProfile.Materials(mc("smooth_stone"), mc("smooth_stone_slab"),
                mc("polished_diorite_stairs")), selected);
        assertUsable(selected);
    }

    @Test void incompleteFamilyUsesBothConfiguredFallbacksInsteadOfACompleteVariant() {
        var style = fixture(Map.of(ROAD, fixed("chiseled_stone_bricks"), SLAB, fixed("stone_slab"),
                STAIRS, fixed("polished_diorite_stairs")));
        assertEquals(new RoadProfile.Materials(mc("chiseled_stone_bricks"), mc("stone_slab"),
                mc("polished_diorite_stairs")), RoadPalette.resolve(style, TAGS, 9));
    }

    @Test void unavailableAndWrongTypesAreSkippedBeforeSelectingATier() {
        var style = fixture(Map.of(
                ROAD, tiers(List.of("stone_slab", "air", "not_a_registered_block"), List.of("white_concrete")),
                SLAB, tiers(List.of("brick_stairs", "stone"), List.of("polished_diorite_slab")),
                STAIRS, tiers(List.of("brick_slab", "stone"), List.of("polished_diorite_stairs"))));
        var selected = RoadPalette.resolve(style, TAGS, 8);
        assertEquals(new RoadProfile.Materials(mc("white_concrete"), mc("polished_diorite_slab"),
                mc("polished_diorite_stairs")), selected);
        assertUsable(selected);
    }

    @Test void missingAndInvalidRoadSlotsFallBackToVanilla() {
        var vanilla = RoadPalette.resolve(fixture(Map.of()), TAGS, 0);
        assertUsable(vanilla);
        var invalid = fixture(Map.of(ROAD, fixed("stone_stairs"), SLAB, fixed("stone"),
                STAIRS, fixed("stone_slab")));
        assertEquals(vanilla, RoadPalette.resolve(invalid, TAGS, 0));

        var configuredShapes = fixture(Map.of(ROAD, fixed("not_a_registered_block"), SLAB, fixed("stone_slab"),
                STAIRS, fixed("polished_diorite_stairs")));
        assertEquals(new RoadProfile.Materials(vanilla.full(), mc("stone_slab"),
                mc("polished_diorite_stairs")), RoadPalette.resolve(configuredShapes, TAGS, 0));
    }

    @Test void sameVillageSeedIsStableAcrossCandidateOrder() {
        var first = fixture(Map.of(ROAD, tiers(List.of("stone", "polished_granite"))));
        var reverse = fixture(Map.of(ROAD, tiers(List.of("polished_granite", "stone"))));
        for (long seed : new long[]{0, -37, Long.MAX_VALUE}) {
            var selected = RoadPalette.resolve(first, TAGS, seed);
            assertEquals(selected, RoadPalette.resolve(first, TAGS, seed));
            assertEquals(selected, RoadPalette.resolve(reverse, TAGS, seed));
            assertTrue(List.of(mc("stone"), mc("polished_granite")).contains(selected.full()));
            assertUsable(selected);
        }
    }

    private static void assertUsable(RoadProfile.Materials materials) {
        var full = HousePlacer.toBlockState(new RoadProfile.Tile(0, RoadProfile.Surface.FULL, null).spec(materials));
        assertTrue(full.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO));
        var slab = HousePlacer.toBlockState(new RoadProfile.Tile(0, RoadProfile.Surface.SLAB, null).spec(materials));
        assertInstanceOf(SlabBlock.class, slab.getBlock());
        assertEquals(SlabType.BOTTOM, slab.getValue(SlabBlock.TYPE));
        var stair = HousePlacer.toBlockState(new RoadProfile.Tile(0, RoadProfile.Surface.STAIR, Direction.EAST).spec(materials));
        assertInstanceOf(StairBlock.class, stair.getBlock());
        assertEquals(Direction.EAST, stair.getValue(StairBlock.FACING));
        assertEquals(Half.BOTTOM, stair.getValue(StairBlock.HALF));
        assertEquals(StairsShape.STRAIGHT, stair.getValue(StairBlock.SHAPE));
    }

    private static void assertUsesAvailableFamilyShape(List<Map<String, String>> variants,
            String shape, Class<?> blockType, String actual) {
        var registered = variants.stream().map(variant -> variant.get(shape))
                .filter(id -> id != null && TAGS.available(id))
                .filter(id -> blockType.isInstance(HousePlacer.toBlockState(BlockSpec.of(id)).getBlock()))
                .toList();
        assertTrue(registered.isEmpty() || registered.contains(actual), "An available family " + shape + " must win");
    }

    private static StyleProfile fixture(Map<MaterialSlot, SlotRule> road) {
        var base = StyleRegistry.find("plains").orElseThrow().materials();
        var slots = new LinkedHashMap<>(base.explicitSlots());
        List.of(ROAD, SLAB, STAIRS).forEach(slots::remove);
        slots.putAll(road);
        var rules = MaterialRules.merged(slots, base.catalog(), base.roleBindings(), base.allowedWoods(),
                base.allowedWoods().getFirst(), base.allowedColors(), base.allowedStones(), base.maxColors(),
                base.maxWoods(), base.maxStones());
        return new StyleProfile() {
            @Override public String id() { return "road_test"; }
            @Override public MaterialRules materials() { return rules; }
        };
    }

    private static SlotRule fixed(String path) {
        return SlotRule.pinned(BlockSpec.of(mc(path)));
    }

    @SafeVarargs
    private static SlotRule tiers(List<String>... paths) {
        return SlotRule.tiers(java.util.Arrays.stream(paths)
                .map(tier -> new SlotRule.ListRuleTier(tier.stream().map(RoadPaletteTest::mc).toList(), List.of()))
                .toList());
    }

    private static String mc(String path) { return "minecraft:" + path; }
}
