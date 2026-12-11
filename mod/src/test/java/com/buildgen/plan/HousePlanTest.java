package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.command.BuildCategory;
import com.buildgen.command.BuildCategoryRegistry;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.PlainsStyleProfile;
import com.buildgen.style.StyleProfile;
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
        MaterialPalette palette = new MaterialPalette(
                BlockSpec.of("minecraft:stone_bricks"),
                BlockSpec.of("minecraft:birch_planks"),
                BlockSpec.of("minecraft:deepslate_bricks"),
                BlockSpec.of("minecraft:birch_log"),
                BlockSpec.of("minecraft:copper_block"),
                BlockSpec.of("minecraft:stone_stairs"),
                BlockSpec.of("minecraft:stone_slab"),
                BlockSpec.of("minecraft:tinted_glass"),
                BlockSpec.of("minecraft:oak_door"),
                BlockSpec.of("minecraft:birch_stairs"),
                BlockSpec.of("minecraft:birch_slab"),
                BlockSpec.of("minecraft:birch_fence"));
        StyleProfile style = new TestStyle("test_style", palette);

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
                        || intent.state().id().equals("minecraft:tripwire")
                        || intent.state().id().equals("minecraft:glass_pane")));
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

    private record TestStyle(String id, MaterialPalette palette) implements StyleProfile {
    }
}