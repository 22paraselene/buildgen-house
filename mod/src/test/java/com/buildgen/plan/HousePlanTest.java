package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.command.BuildCategory;
import com.buildgen.command.BuildCategoryRegistry;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.MaterialRules;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.PlainsStyleProfile;
import com.buildgen.style.SlotRule;
import com.buildgen.style.StyleProfile;
import com.buildgen.style.VanillaMaterialTags;
import com.buildgen.style.StyleRegistry;
import java.util.List;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class HousePlanTest {
    private static final GridPos ORIGIN = new GridPos(10, 64, 10);

    private static GenerationContext context(long seed) {
        return context(seed, new PlainsStyleProfile());
    }

    private static GenerationContext context(long seed, StyleProfile style) {
        return new GenerationContext("residential", style.id(), seed, ORIGIN, Direction.NORTH, style);
    }

    private static HousePlan plan(long seed) {
        return plan(seed, new PlainsStyleProfile());
    }

    private static HousePlan plan(long seed, StyleProfile style) {
        BuildCategory category = BuildCategoryRegistry.find("residential").orElseThrow();
        return category.plan(context(seed, style));
    }

    @Test
    void sameSeedProducesIdenticalIntentList() {
        HousePlan first = plan(42L);
        HousePlan second = plan(42L);

        assertEquals(first.localIntents(), second.localIntents());
        assertEquals(42L, first.resolvedSeed());
        assertEquals(HouseGenerator.GENERATOR_VERSION, first.generatorVersion());
        assertEquals("residential", first.categoryId());
        assertEquals("plains", first.styleId());
        assertEquals(Direction.NORTH, first.entranceFacing());
        assertTrue(first.floors() >= 1 && first.floors() <= 3);
    }

    @Test
    void differentSeedsProduceDifferentIntentList() {
        HousePlan first = plan(42L);
        HousePlan second = plan(43L);

        assertNotEquals(first.localIntents(), second.localIntents());
    }

    @Test
    void planUsesMaterialsFromTheStyleProfile() {
        MaterialRules rules = MaterialRules.of(java.util.Map.ofEntries(
                java.util.Map.entry(MaterialSlot.FOUNDATION,
                        SlotRule.pinned(BlockSpec.of("minecraft:stone_bricks"))),
                java.util.Map.entry(MaterialSlot.FLOOR,
                        SlotRule.pinned(BlockSpec.of("minecraft:birch_planks"))),
                java.util.Map.entry(MaterialSlot.WALL,
                        SlotRule.pinned(BlockSpec.of("minecraft:deepslate_bricks"))),
                java.util.Map.entry(MaterialSlot.CORNER_POST,
                        SlotRule.pinned(BlockSpec.of("minecraft:birch_log"))),
                java.util.Map.entry(MaterialSlot.ROOF_SURFACE,
                        SlotRule.pinned(BlockSpec.of("minecraft:copper_block"))),
                java.util.Map.entry(MaterialSlot.ROOF_STAIRS,
                        SlotRule.pinned(BlockSpec.of("minecraft:stone_stairs"))),
                java.util.Map.entry(MaterialSlot.ROOF_SLAB,
                        SlotRule.pinned(BlockSpec.of("minecraft:stone_slab"))),
                java.util.Map.entry(MaterialSlot.GLASS,
                        SlotRule.pinned(BlockSpec.of("minecraft:tinted_glass"))),
                java.util.Map.entry(MaterialSlot.DOOR,
                        SlotRule.pinned(BlockSpec.of("minecraft:oak_door"))),
                java.util.Map.entry(MaterialSlot.STAIRS,
                        SlotRule.pinned(BlockSpec.of("minecraft:birch_stairs"))),
                java.util.Map.entry(MaterialSlot.SLAB,
                        SlotRule.pinned(BlockSpec.of("minecraft:birch_slab"))),
                java.util.Map.entry(MaterialSlot.LADDER,
                        SlotRule.pinned(BlockSpec.of("minecraft:ladder"))),
                java.util.Map.entry(MaterialSlot.ATTIC_TRIM,
                        SlotRule.pinned(BlockSpec.of("minecraft:stripped_oak_log"))),
                java.util.Map.entry(MaterialSlot.FENCE,
                        SlotRule.pinned(BlockSpec.of("minecraft:birch_fence"))),
                java.util.Map.entry(MaterialSlot.GLASS_PANE,
                        SlotRule.pinned(BlockSpec.of("minecraft:glass_pane"))),
                java.util.Map.entry(MaterialSlot.VALLEY_MARKER,
                        SlotRule.pinned(BlockSpec.of("minecraft:tripwire"))),
                java.util.Map.entry(MaterialSlot.CHIMNEY_BRICK,
                        SlotRule.pinned(BlockSpec.of("minecraft:bricks"))),
                java.util.Map.entry(MaterialSlot.CHIMNEY_FLOOR,
                        SlotRule.pinned(BlockSpec.of("minecraft:stone"))),
                java.util.Map.entry(MaterialSlot.CAMPFIRE,
                        SlotRule.pinned(BlockSpec.of("minecraft:campfire"))),
                java.util.Map.entry(MaterialSlot.HAY,
                        SlotRule.pinned(BlockSpec.of("minecraft:hay_block"))),
                java.util.Map.entry(MaterialSlot.CHIMNEY_STAIRS,
                        SlotRule.pinned(BlockSpec.of("minecraft:stone_brick_stairs"))),
                java.util.Map.entry(MaterialSlot.CHIMNEY_SLAB,
                        SlotRule.pinned(BlockSpec.of("minecraft:cobblestone_slab")))));
        MaterialPalette palette = MaterialResolver.resolve(
                rules, VanillaMaterialTags.DEFAULT, 7L);
        StyleProfile style = new TestStyle("test_style", rules);

        HousePlan plan = plan(7L, style);

        assertTrue(plan.localIntents().stream()
                .filter(intent -> intent.owner().startsWith("foundation"))
                .allMatch(intent -> intent.state().id().equals(palette.foundation().id())));
        assertTrue(plan.localIntents().stream()
                .filter(intent -> intent.owner().equals("wall"))
                .allMatch(intent -> intent.state().equals(palette.wall())));
        assertTrue(plan.localIntents().stream()
                .filter(intent -> intent.owner().startsWith("roof"))
                .allMatch(intent -> intent.state().id().equals(palette.roof().id())
                        || intent.state().id().equals(palette.roofStairs().id())
                        || intent.state().id().equals(palette.roofSlab().id())
                        || intent.state().id().equals(palette.wall().id())
                        || intent.state().id().equals(palette.cornerPost().id())
                        || intent.state().id().equals(palette.valleyMarker().id())
                        || intent.state().id().equals(palette.glassPane().id())));
        assertTrue(plan.localIntents().stream()
                .filter(intent -> intent.owner().equals("stair.tread"))
                .allMatch(intent -> intent.state().id().equals(palette.stairs().id())
                        || intent.state().id().equals(palette.slab().id())));
    }

    @Test
    void registriesRejectUnknownIds() {
        assertTrue(BuildCategoryRegistry.find("residential").isPresent());
        assertTrue(BuildCategoryRegistry.find("shop").isEmpty());
        assertTrue(StyleRegistry.find("plains").isPresent());
        assertTrue(StyleRegistry.find("desert").isEmpty());
    }

    @Test
    void equalPriorityConflictIsRejected() {
        HousePlan conflicting = new HousePlan(
                "residential",
                "plains",
                1L,
                1,
                Direction.NORTH,
                1,
                List.of(),
                List.of(
                        new BlockIntent(new LocalPos(0, 0, 0), BlockSpec.of("minecraft:stone"), "first", 0),
                        new BlockIntent(new LocalPos(0, 0, 0), BlockSpec.of("minecraft:dirt"), "second", 0)));

        assertThrows(PlanValidationException.class,
                () -> BlockIntentCompiler.compile(conflicting, context(1L)));
    }

    @Test
    void higherPriorityWinsDeterministically() {
        HousePlan conflicting = new HousePlan(
                "residential",
                "plains",
                1L,
                1,
                Direction.NORTH,
                1,
                List.of(),
                List.of(
                        new BlockIntent(new LocalPos(0, 0, 0), BlockSpec.of("minecraft:stone"), "low", 0),
                        new BlockIntent(new LocalPos(0, 0, 0), BlockSpec.of("minecraft:dirt"), "high", 1)));

        List<WorldIntent> compiled = BlockIntentCompiler.compile(conflicting, context(1L));

        assertEquals(1, compiled.size());
        assertEquals(BlockSpec.of("minecraft:dirt"), compiled.get(0).state());
        assertEquals("high", compiled.get(0).owner());
    }

    @Test
    void replaceableIntentsNeverDisplacePlannedBlocksAndFirstConditionalWins() {
        HousePlan plan = new HousePlan(
                "residential",
                "plains",
                1L,
                1,
                Direction.NORTH,
                1,
                List.of(),
                List.of(
                        new BlockIntent(new LocalPos(0, 0, 0),
                                BlockSpec.of("minecraft:stone"), "wall", 0),
                        new BlockIntent(new LocalPos(0, 0, 0),
                                BlockSpec.of("minecraft:dirt"), "conditional", 99, true),
                        new BlockIntent(new LocalPos(1, 0, 0),
                                BlockSpec.of("minecraft:stone"), "first", 5, true),
                        new BlockIntent(new LocalPos(1, 0, 0),
                                BlockSpec.of("minecraft:dirt"), "second", 99, true)));

        List<WorldIntent> compiled = BlockIntentCompiler.compile(plan, context(1L));

        assertEquals(2, compiled.size());
        WorldIntent planned = compiled.stream()
                .filter(intent -> intent.pos().x() == ORIGIN.x()
                        && intent.pos().z() == ORIGIN.z())
                .findFirst().orElseThrow();
        assertEquals("wall", planned.owner());
        assertTrue(!planned.onlyIfReplaceable());
        WorldIntent conditional = compiled.stream()
                .filter(intent -> intent.pos().x() == ORIGIN.x() + 1
                        && intent.pos().z() == ORIGIN.z())
                .findFirst().orElseThrow();
        assertEquals("first", conditional.owner());
        assertTrue(conditional.onlyIfReplaceable());
    }

    private record TestStyle(String id, MaterialRules materials) implements StyleProfile {
    }
}
