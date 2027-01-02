package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.BuildingConfig;
import com.buildgen.style.PlainsStyleProfile;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Assertions;

/** Acceptance checks for official building generation without shape heuristics. */
class RoomRulesTest {
    private static final List<Long> SEEDS = List.of(0L, 3L, 12L);
    private static final List<Direction> FACINGS = List.of(
            Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST);

    /** Called by the planner suite so the acceptance cannot be omitted. */
    static void assertOfficialBuildingsGenerate() {
        var bedRejections = new ArrayList<String>();
        try (RoomPlanningMetrics.Scope metrics = RoomPlanningMetrics.open()) {
            for (String buildingId : BuildingBlueprintRegistry.blueprintIds()) {
                BuildingConfig config = BuildingBlueprintRegistry.configFor(buildingId);
                for (long seed : SEEDS) {
                    GenerationContext northContext = context(buildingId, config, seed, Direction.NORTH);
                    HouseGenerator.HouseAssembly northAssembly = assemble(northContext, metrics, bedRejections, "");
                    HousePlan north = northAssembly.plan();
                    HouseGenerator.HouseAssembly northReplay = assemble(
                            northContext, metrics, bedRejections, " replay");
                    assertEqualsPlan(north, northReplay.plan(),
                            buildingId + " seed=" + seed + " same-seed replay");
                    for (Direction facing : FACINGS) {
                        GenerationContext facingContext = context(buildingId, config, seed, facing);
                        HouseGenerator.HouseAssembly assembly = facing == Direction.NORTH
                                ? northAssembly : assemble(facingContext, metrics, bedRejections, "");
                        HousePlan plan = assembly.plan();
                        assertNotNull(plan, buildingId + " seed=" + seed + " facing=" + facing);
                        assertFalse(plan.localIntents().isEmpty(),
                                buildingId + " seed=" + seed + " facing=" + facing + " has no finished intents");
                        assertTrue(plan.floors() >= 1,
                                buildingId + " seed=" + seed + " facing=" + facing + " has no floor");
                        if (buildingId.equals("residence") && seed == 3L) {
                            assertEquals(2, plan.floors(),
                                    buildingId + " seed=" + seed + " facing=" + facing
                                            + " must retain the two-storey layout with usable room access");
                        }
                        if (plan.floors() >= 2) {
                            assertTrue(assembly.flight().isPresent(),
                                    buildingId + " seed=" + seed + " facing=" + facing
                                            + " has floors but no planned stair flight");
                        }
                        BuildingSite site = BuildingSite.project(facingContext, assembly);
                        assertFalse(site.opening().isEmpty(),
                                buildingId + " seed=" + seed + " facing=" + facing
                                        + " has no planned entry opening");
                        if (plan.floors() >= 2 && !assembly.ground().corridorCells().isEmpty()
                                && RoomType.CORRIDOR.copyToUpper()) {
                            var groundCorridor = assembly.ground().corridorCells();
                            var upperCorridor = assembly.upperFloors().getFirst().rooms().rooms().stream()
                                    .filter(room -> room.spec().type() == RoomType.CORRIDOR).findFirst().orElseThrow();
                            assertEquals(groundCorridor, upperCorridor.cells(),
                                    buildingId + " seed=" + seed + " facing=" + facing + " corridor copy");
                        }
                    }
                }
            }
            RoomPlanningMetrics.Snapshot snapshot = metrics.snapshot();
            assertTrue(snapshot.attempts() > 0, snapshot.report());
            assertTrue(snapshot.successes() > 0, snapshot.report());
            assertTrue(snapshot.groundAttempts() > 0, snapshot.report());
            assertTrue(snapshot.commits() > 0, snapshot.report());
            System.out.println("RoomPlanningMetrics " + snapshot.report());
            System.out.println("RoomPlanningMetrics bed rejection cases=" + bedRejections);
        }
    }

    private static HouseGenerator.HouseAssembly assemble(GenerationContext context, RoomPlanningMetrics.Scope metrics,
            List<String> bedRejections, String suffix) {
        long before = metrics.snapshot().bedPrecheckRejections();
        String label = context.blueprintId() + " seed=" + context.resolvedSeed() + " facing=" + context.facing() + suffix;
        try {
            return HouseGenerator.assemble(context);
        } catch (RuntimeException failure) {
            Assertions.fail(label + " generation exception: " + failure.getClass().getSimpleName()
                    + ": " + failure.getMessage(), failure);
            throw new AssertionError("unreachable");
        } finally {
            long rejections = metrics.snapshot().bedPrecheckRejections() - before;
            if (rejections > 0) bedRejections.add(label + " rejected=" + rejections);
        }
    }

    private static GenerationContext context(String buildingId, BuildingConfig config, long seed, Direction facing) {
        return new GenerationContext(buildingId, config.category(), config.styleId(), seed,
                new GridPos(0, 64, 0), facing, new PlainsStyleProfile());
    }

    private static void assertEqualsPlan(HousePlan first, HousePlan second, String label) {
        assertEquals(first.categoryId(), second.categoryId(), label + " category");
        assertEquals(first.resolvedSeed(), second.resolvedSeed(), label + " seed");
        assertEquals(first.floors(), second.floors(), label + " floors");
        assertEquals(first.localIntents(), second.localIntents(), label + " intents");
    }
}
