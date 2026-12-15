package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.CellSet;
import com.buildgen.seed.SeedResolver;
import com.buildgen.style.PlainsStyleProfile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/**
 * End-to-end plan assertions for the F1 pipeline: one storey and two storeys
 * from fixed seeds, door/window openings that always sit in a wall, roof
 * coverage above every indoor column, no stair opening covered by floor, and
 * byte-identical local intents for the same seed.
 */
class HouseGeneratorTest {
    private static GenerationContext context(long seed) {
        return new GenerationContext(
                "residential", "plains", seed, new GridPos(0, 64, 0), Direction.NORTH,
                new PlainsStyleProfile());
    }

    /** Keeps the winning intent per position the same way the compiler does. */
    private static Map<LocalPos, BlockIntent> byPosition(HousePlan plan) {
        Map<LocalPos, BlockIntent> byPosition = new HashMap<>();
        for (BlockIntent intent : plan.localIntents()) {
            BlockIntent previous = byPosition.get(intent.pos());
            if (previous == null || previous.priority() <= intent.priority()) {
                byPosition.put(intent.pos(), intent);
            }
        }
        return byPosition;
    }

    private static boolean hasRoofAbove(Map<LocalPos, BlockIntent> byPosition, LocalPos pos) {
        for (Map.Entry<LocalPos, BlockIntent> entry : byPosition.entrySet()) {
            LocalPos other = entry.getKey();
            if (other.right() == pos.right() && other.forward() == pos.forward()
                    && other.y() >= pos.y()
                    && (entry.getValue().owner().startsWith("roof")
                            || entry.getValue().owner().startsWith("component.dormer"))) {
                return true;
            }
        }
        return false;
    }

    @Test
    void singleStoreySeedHasRoofCoverageAndNoStairs() {
        HousePlan plan = HouseGenerator.generate(context(0L));
        assertEquals(1, plan.floors());
        assertTrue(plan.notes().isEmpty(), "a one-storey target needs no downgrade note");
        assertFalse(plan.localIntents().stream().anyMatch(intent -> intent.owner().equals("stair.tread")));

        Map<LocalPos, BlockIntent> byPosition = byPosition(plan);
        int storey = RoomProgramPolicy.choose(0L).storeyHeight();
        int wallTop = storey - 1;
        assertTrue(plan.localIntents().stream()
                        .filter(intent -> intent.owner().startsWith("roof"))
                        .allMatch(intent -> intent.pos().y() >= wallTop),
                "the eave sits on the wall top and the roof only climbs above it");
        assertTrue(plan.localIntents().stream()
                        .filter(intent -> intent.owner().startsWith("roof"))
                        .anyMatch(intent -> intent.pos().y() == wallTop),
                "the outer eave must sit exactly on the wall top");
        assertTrue(plan.localIntents().stream()
                        .filter(intent -> intent.owner().startsWith("roof"))
                        .anyMatch(intent -> intent.state().property("facing").isPresent()),
                "the pitched roof is carried by stairs with an explicit facing");
        for (BlockIntent intent : plan.localIntents()) {
            if (intent.owner().equals("floor.ground") || intent.owner().equals("wall")) {
                assertTrue(hasRoofAbove(byPosition, intent.pos()),
                        "no roof above indoor column at " + intent.pos());
            }
        }
        assertTrue(plan.localIntents().stream().anyMatch(intent -> intent.owner().startsWith("door.entry")));
        assertTrue(plan.localIntents().stream()
                .anyMatch(intent -> intent.owner().equals("component.windows")));
    }

    @Test
    void singleStoreySeed0HasNoUpperFloorOrStairBlocks() {
        HousePlan plan = HouseGenerator.generate(context(0L));
        assertEquals(1, plan.floors(), "seed0 is the fixed single-storey acceptance seed");
        assertTrue(plan.notes().isEmpty(), "a one-storey target needs no downgrade note");
        assertFalse(plan.localIntents().stream().anyMatch(intent -> intent.owner().startsWith("stair")),
                "a single-storey plan must not contain stair blocks");
        assertFalse(plan.localIntents().stream().anyMatch(intent -> intent.owner().equals("floor.upper")),
                "a single-storey plan must not contain an upper slab");
        assertFalse(plan.localIntents().stream().anyMatch(intent -> intent.owner().startsWith("roof.upper")),
                "the single-storey roof is the top roof, not an upper roof layer");
        assertTrue(plan.localIntents().stream().anyMatch(intent -> intent.owner().startsWith("roof")),
                "the single-storey plan must have top roof coverage");
    }

    /**
     * The fixed seed must be checked through the production floor selector, not
     * through a hand-built HousePlan. Seed 0 derives floorsRoll=31, so the
     * production policy asks for one storey and the generated plan must be a
     * genuinely single-storey command seed.
     */
    @Test
    void singleStoreySeed0FloorsRoll31ThroughProduction() {
        long seed = 0L;
        long floorsSeed = SeedResolver.derive(seed, "program.floors");
        assertEquals(31L, Math.floorMod(floorsSeed, 100L),
                "seed0 floorsRoll must be 31");

        RoomProgram program = RoomProgramPolicy.choose(seed);
        assertEquals(1, program.targetFloors(),
                "floorsRoll 31 < 50 must select a single storey");

        HousePlan plan = HouseGenerator.generate(context(seed));
        assertEquals(1, plan.floors(), "seed0 must be a single-storey command seed");
        assertFalse(plan.localIntents().stream().anyMatch(intent -> intent.owner().startsWith("stair")),
                "a single-storey plan must not contain stair blocks");
        assertFalse(plan.localIntents().stream().anyMatch(intent -> intent.owner().equals("floor.upper")),
                "a single-storey plan must not contain an upper floor slab");
        assertTrue(plan.localIntents().stream().anyMatch(intent -> intent.owner().startsWith("roof")),
                "the single-storey plan must have non-empty roof coverage");
    }

    @Test
    void twoStoreySeedHasStairOpenRoofAndUpperAccess() {
        long seed = 4L;
        HousePlan plan = HouseGenerator.generate(context(seed));
        assertEquals(2, plan.floors());

        RoomProgram program = RoomProgramPolicy.choose(seed);
        HouseGenerator.HouseAssembly planAssembly = HouseGenerator.assemble(context(seed));
        GroundFloorPlan ground = planAssembly.ground();
        StairFlight flight = planAssembly.flight().orElseThrow();
        int upperY = flight.upperY() - 64;
        int storey = program.storeyHeight();

        Set<LocalPos> floorUpper = new HashSet<>();
        for (BlockIntent intent : plan.localIntents()) {
            if (intent.owner().equals("floor.upper")) {
                floorUpper.add(new LocalPos(intent.pos().right(), 0, intent.pos().forward()));
            }
        }
        for (StairTread tread : flight.treads()) {
            assertFalse(floorUpper.contains(new LocalPos(
                    tread.footprint().x0(), 0, tread.footprint().z0() + HouseBlockPlanner.FORWARD_OFFSET)));
        }
        for (CellSet.Cell cell : flight.openingCells()) {
            assertFalse(floorUpper.contains(new LocalPos(cell.x(), 0, cell.z() + HouseBlockPlanner.FORWARD_OFFSET)),
                    "stair opening must stay open at " + cell.x() + "," + cell.z());
        }

        int stairEdgeX = flight.upperDoorEdge().x();
        int stairEdgeZ = flight.upperDoorEdge().z();
        int stairEdgeDx = flight.upperDoorEdge().side().dx();
        int stairEdgeDz = flight.upperDoorEdge().side().dz();
        int openX = stairEdgeX + stairEdgeDx;
        int openZ = stairEdgeZ + stairEdgeDz;
        assertTrue(plan.localIntents().stream()
                        .noneMatch(intent -> intent.owner().equals("door.stair_upper")),
                "the stair exit is an open edge, not a door");
        assertFalse(plan.localIntents().stream().anyMatch(intent ->
                        intent.owner().equals("wall")
                                && intent.pos().right() == openX
                                && intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET == openZ
                                && intent.pos().y() == upperY - 64),
                "no wall block stands on the first cell beyond the stair exit");
        assertTrue(plan.localIntents().stream().anyMatch(intent ->
                        intent.owner().equals("floor.upper")
                                && intent.pos().right() == openX
                                && intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET == openZ),
                "the corridor floor starts on the first cell beyond the stair exit");
        assertTrue(plan.localIntents().stream().anyMatch(intent -> intent.owner().startsWith("door.upper_bedroom")));

        HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(context(seed));
        Set<Long> groundOnlyPosts = new HashSet<>();
        for (CellSet.Cell cell : HouseBlockPlanner.plannedCornerPosts(ground.floor())) {
            groundOnlyPosts.add((((long) cell.x()) << 32) ^ (cell.z() & 0xFFFFFFFFL));
        }
        for (CellSet.Cell cell : HouseBlockPlanner.plannedCornerPosts(
                assembly.upper().orElseThrow().rooms())) {
            groundOnlyPosts.remove((((long) cell.x()) << 32) ^ (cell.z() & 0xFFFFFFFFL));
        }

        Map<LocalPos, BlockIntent> byPosition = byPosition(plan);
        for (BlockIntent intent : plan.localIntents()) {
            if (intent.pos().y() < upperY) {
                continue;
            }
            if (intent.owner().equals("wall") || intent.owner().equals("floor.ground")
                    || intent.owner().equals("floor.upper")) {
                // A 1F-only corner post column runs up the open 1F wall top; it no longer
                // receives a floating roof cap, so it may stand outdoors above the wall.
                long columnKey = (((long) intent.pos().right()) << 32)
                        ^ ((intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET) & 0xFFFFFFFFL);
                if (groundOnlyPosts.contains(columnKey)) {
                    continue;
                }
                assertTrue(hasRoofAbove(byPosition, intent.pos()),
                        "no roof above indoor column at " + intent.pos());
            }
        }
        for (BlockIntent intent : plan.localIntents()) {
            if (intent.owner().startsWith("roof.upper")) {
                assertTrue(intent.pos().y() >= upperY + storey - 1,
                        "the 2F eave sits on the wall top at " + intent.pos());
            }
        }
        assertTrue(plan.localIntents().stream()
                        .filter(intent -> intent.owner().startsWith("roof.upper"))
                        .anyMatch(intent -> intent.pos().y() == upperY + storey - 1),
                "the 2F outer eave must sit exactly on the wall top");
    }

    @Test
    void openingsNeverLeaveHollowFrames() {
        HousePlan plan = HouseGenerator.generate(context(4L));
        Map<LocalPos, BlockIntent> byPosition = byPosition(plan);
        for (BlockIntent intent : plan.localIntents()) {
            if (intent.owner().startsWith("door.")
                    && "lower".equals(intent.state().property("half").orElseThrow())) {
                LocalPos below = new LocalPos(intent.pos().right(), intent.pos().y() - 1, intent.pos().forward());
                LocalPos above = new LocalPos(intent.pos().right(), intent.pos().y() + 2, intent.pos().forward());
                assertTrue(isFrameSupport(byPosition.get(below)),
                        "door needs a solid sill at " + below);
                assertTrue(isFrameSupport(byPosition.get(above)),
                        "door needs a solid lintel at " + above);
            }
            if (intent.owner().equals("component.windows")) {
                BlockIntent wall = byPosition.get(intent.pos());
                assertTrue(wall != null, "window must overwrite a wall block");
            }
        }
    }

    /**
     * The cell under/over a door must be built structure, not air. A ground-floor
     * door sits in a wall row; an upper-floor door stands on the shared 1F
     * ceiling / 2F slab row, whose winning intent is a ceiling beam or slab
     * rather than a wall. The terrace door stands on the deck floor for the same
     * reason. Only the absence of a frame block is a defect.
     */
    private static boolean isFrameSupport(BlockIntent intent) {
        if (intent == null) {
            return false;
        }
        String owner = intent.owner();
          return owner.equals("wall")
                  || owner.equals("component.stair_rooms")
                  || owner.startsWith("corner.post")
                || owner.equals("floor.upper")
                || owner.startsWith("ceiling.")
                || owner.startsWith("roof.terrace");
    }

    @Test
    void sameSeedRepeatsLocalLayoutAndDifferentSeedsDiffer() {
        HousePlan first = HouseGenerator.generate(context(4L));
        HousePlan second = HouseGenerator.generate(context(4L));
        assertEquals(first, second, "same seed must reproduce the same plan");
        assertEquals(4L, first.resolvedSeed());
        assertEquals(HouseGenerator.GENERATOR_VERSION, first.generatorVersion());

        HousePlan other = HouseGenerator.generate(context(6L));
        assertNotEquals(first.localIntents(), other.localIntents());

        long randomA = SeedResolver.resolve(OptionalLong.empty());
        long randomB = SeedResolver.resolve(OptionalLong.empty());
        assertNotEquals(randomA, randomB, "two random builds must not share the seed");
    }

    @Test
    void threeStoreyTargetIsReportedAsDowngraded() {
        HousePlan plan = HouseGenerator.generate(context(11L));
        assertEquals(2, plan.floors());
        assertTrue(plan.notes().contains("三层尚未实现，已生成两层"), "notes: " + plan.notes());

        HousePlan single = HouseGenerator.generate(context(29L));
        assertTrue(single.floors() <= 2, "three-floor targets are never built, got " + single.floors());
        String downgrade = single.floors() == 1 ? "三层尚未实现，已生成一层" : "三层尚未实现，已生成两层";
        assertTrue(single.notes().contains(downgrade), "notes: " + single.notes());
    }

    private static Set<LocalPos> groundWindowColumns(HousePlan plan) {
        Set<LocalPos> columns = new HashSet<>();
        for (BlockIntent intent : plan.localIntents()) {
            // Ground windows sit at local y 2..4 (sill is surface+2, height at most
            // 3); an upper storey starts at local y = storey >= 5.
            if (intent.owner().equals("component.windows")
                    && intent.state().id().equals("minecraft:glass_pane") && intent.pos().y() < 5) {
                columns.add(new LocalPos(intent.pos().right(), 0, intent.pos().forward()));
            }
        }
        return columns;
    }

    @Test
    void windowDensityIsSeededAndCapped() {
        long seed = 4L;
        HousePlan first = HouseGenerator.generate(context(seed));
        HousePlan again = HouseGenerator.generate(context(seed));
        Set<LocalPos> ground = groundWindowColumns(first);
        assertFalse(ground.isEmpty(), "a ground floor normally gets windows");
        assertEquals(ground, groundWindowColumns(again), "the same seed must keep the same windows");
        assertNotEquals(ground, groundWindowColumns(HouseGenerator.generate(context(12L))),
                "different seeds must open different windows");

        RoomProgram program = RoomProgramPolicy.choose(seed);
        GroundFloorPlan groundPlan =
                GroundFloorPlanner.plan(seed, program, HouseGenerator.SITE, StairKind.STRAIGHT);
        BuildingShell shell = ShellBuilder.build(groundPlan);
        assertTrue(windowRuns(ground) <= groundPlan.floor().rooms().size() + 1,
                "windows per floor stay within rooms + 1: " + windowRuns(ground)
                        + " windows over " + ground.size() + " cells");
        assertTrue(ground.size() * 2 < shell.wallCells().size(),
                "windows must not cover every exterior wall cell");
    }

    /**
     * The command hands the placer the terrain surface block (the block under
     * the player's feet) as {@code origin.y}. A local y of 0 must therefore land
     * on that surface: the floor replaces it, the foundation stays below, and
     * the first window row is two blocks above it.
     */
    @Test
    void floorReplacesTheSurfaceAndWindowsClearTheStandingRow() {
        GridPos surface = new GridPos(0, 70, 0);
        Orientation orientation = Orientation.of(Direction.NORTH);
        HousePlan plan = HouseGenerator.generate(context(4L));
        int storey = RoomProgramPolicy.choose(4L).storeyHeight();

        Set<Integer> groundFloorRows = new HashSet<>();
        Set<Integer> upperFloorRows = new HashSet<>();
        Map<Long, Integer> groundWindowBottoms = new HashMap<>();
        Map<Long, Integer> upperWindowBottoms = new HashMap<>();
        for (BlockIntent intent : plan.localIntents()) {
            GridPos world = orientation.toWorld(surface, intent.pos());
            boolean ground = intent.pos().y() < storey;
            switch (intent.owner()) {
                case "floor.ground", "porch" -> groundFloorRows.add(world.y());
                case "floor.upper" -> upperFloorRows.add(world.y());
                case "foundation", "foundation.porch" ->
                        assertEquals(surface.y() - 1, world.y(), "foundation stays under the floor");
                default -> {
                }
            }
            if (intent.owner().equals("component.windows")
                    && intent.state().id().equals("minecraft:glass_pane")) {
                long column = ((long) world.x() << 32) ^ (world.z() & 0xFFFFFFFFL);
                (ground ? groundWindowBottoms : upperWindowBottoms)
                        .merge(column, world.y(), Math::min);
            }
            if (intent.owner().startsWith("door") && "lower".equals(intent.state().property("half"))) {
                assertEquals(ground ? surface.y() + 1 : surface.y() + storey + 1, world.y(),
                        "door bottom stands on its floor block");
            }
        }

        assertEquals(Set.of(surface.y()), groundFloorRows,
                "the floor block must replace the surface block, without a lifted slab");
        assertFalse(groundWindowBottoms.isEmpty(), "the ground floor needs windows");
        for (int bottom : groundWindowBottoms.values()) {
            assertEquals(surface.y() + 2, bottom,
                    "a ground window starts two blocks above the surface, clearing the standing row");
        }
        if (plan.floors() >= 2) {
            assertEquals(Set.of(surface.y() + storey), upperFloorRows,
                    "the upper slab sits exactly one storey above the surface floor");
            for (int bottom : upperWindowBottoms.values()) {
                assertEquals(surface.y() + storey + 2, bottom,
                        "an upper window clears the upper standing row");
            }
        }
    }

    /**
     * Counts contiguous window runs: a two- or three-cell opening is one window,
     * separate windows on the same facade stay apart because the planner keeps a
     * gap of at least three cells between them.
     */
    private static int windowRuns(Set<LocalPos> columns) {
        Set<String> runs = new HashSet<>();
        for (LocalPos pos : columns) {
            boolean runStart = !columns.contains(new LocalPos(pos.right() - 1, 0, pos.forward()))
                    && !columns.contains(new LocalPos(pos.right(), 0, pos.forward() - 1));
            if (!runStart) {
                continue;
            }
            int rightRun = 1;
            while (columns.contains(new LocalPos(pos.right() + rightRun, 0, pos.forward()))) {
                rightRun++;
            }
            int forwardRun = 1;
            while (columns.contains(new LocalPos(pos.right(), 0, pos.forward() + forwardRun))) {
                forwardRun++;
            }
            if (rightRun > 1) {
                runs.add("x:" + pos.forward() + ":" + pos.right());
            } else if (forwardRun > 1) {
                runs.add("z:" + pos.right() + ":" + pos.forward());
            } else {
                runs.add("s:" + pos.right() + ":" + pos.forward());
            }
        }
        return runs.size();
    }

    @Test
    void compilerAcceptsPlanWithoutPositionConflicts() {
        GenerationContext context = context(4L);
        HousePlan plan = HouseGenerator.generate(context);
        List<WorldIntent> compiled = BlockIntentCompiler.compile(plan, context);
        Set<LocalPos> distinct = new HashSet<>();
        for (BlockIntent intent : plan.localIntents()) {
            distinct.add(intent.pos());
        }
        assertEquals(distinct.size(), compiled.size(), "one compiled block per distinct local position");
    }

    @Test
    void invalidPlanIsRejectedBeforeCompilation() {
        GenerationContext context = context(4L);
        HousePlan conflicting = new HousePlan(
                "residential", "plains", 1L, 1, Direction.NORTH, 1, List.of(),
                List.of(
                        new BlockIntent(new LocalPos(0, 0, 0), BlockSpec.of("minecraft:stone"), "a", 10),
                        new BlockIntent(new LocalPos(0, 0, 0), BlockSpec.of("minecraft:dirt"), "b", 10)));
        PlanValidationException failure = assertThrows(
                PlanValidationException.class, () -> BlockIntentCompiler.compile(conflicting, context));
        assertEquals("conflict", failure.stage());
    }


}
