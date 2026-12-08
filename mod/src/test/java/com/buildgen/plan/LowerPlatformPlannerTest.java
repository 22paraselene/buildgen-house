package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.PlainsStyleProfile;
import java.util.Map;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** The 2F platform planner is the only producer of the 1F exposed deck/roof. */
class LowerPlatformPlannerTest {
    private static final long[] SEEDS = {3L, 12L, -8678329067310088068L};

    private static LowerPlatformPlanner.PlatformPlan plan(long seed) {
        HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                new GenerationContext("residential", "plains", seed,
                        new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile()));
        UpperFloorPlan upper = assembly.upper().orElseThrow();
        BuildingShell upperShell = assembly.upperShell().orElseThrow();
        int upperY = assembly.flight().orElseThrow().upperY();
        int roofY = upper.rooms().floorY() + 5;
        return LowerPlatformPlanner.plan(
                assembly.ground(), upper, upperShell, upperY, roofY, seed);
    }

    private static CellSet wallRings(java.util.List<RoomPlan> rooms) {
        CellSet out = CellSet.of();
        for (RoomPlan room : rooms) {
            if (room.bounds().isPresent()) {
                out = out.union(CellSet.of(room.bounds().orElseThrow().expand(1)));
            }
        }
        return out;
    }

    private static CellSet expand(CellSet cells) {
        CellSet out = cells;
        for (CellSet.Cell cell : cells) {
            out = out.union(CellSet.of(new RectInt(
                    cell.x() - 1, cell.x() + 2, cell.z() - 1, cell.z() + 2)));
        }
        return out;
    }

    @Test
    void outdoorIsTheWallRingDifference() {
        for (long seed : SEEDS) {
            LowerPlatformPlanner.PlatformPlan plan = plan(seed);
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                    new GenerationContext("residential", "plains", seed,
                            new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile()));
            FloorPlan ground = assembly.ground().floor();
            UpperFloorPlan upper = assembly.upper().orElseThrow();
            CellSet stair = ground.roomById("stair_room")
                    .flatMap(room -> room.bounds().map(rect -> CellSet.of(rect.expand(1))))
                    .orElse(CellSet.of());
            CellSet w1 = wallRings(ground.rooms()).union(stair);
            CellSet w2 = wallRings(upper.rooms().rooms()).union(stair);
            assertEquals(w1.difference(w2), plan.outdoor(), "seed " + seed);
        }
    }

    @Test
    void everyExposedPlatformColumnGetsALowerRoofCell() {
        long seed = -857647304325170318L;
        LowerPlatformPlanner.PlatformPlan plan = plan(seed);
        CellSet roofArea = plan.outdoor().difference(plan.deck());
        for (RoofPlan.Column eave : plan.eaveStairs().keySet()) {
            roofArea = roofArea.difference(CellSet.of(new RectInt(
                    eave.x(), eave.x() + 1, eave.z(), eave.z() + 1)));
        }
        for (CellSet.Cell cell : roofArea) {
            assertTrue(plan.lowerRoof().cells().containsKey(
                            new RoofPlan.Column(cell.x(), cell.z())),
                    "seed " + seed + " leaves exposed platform column without roof at " + cell);
        }
    }

    @Test
    void deckIsOutsideUpperWallsAndHasOneDoor() {
        for (long seed : SEEDS) {
            LowerPlatformPlanner.PlatformPlan plan = plan(seed);
            assertFalse(plan.deck().isEmpty(), "seed " + seed + " needs a deck");
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                    new GenerationContext("residential", "plains", seed,
                            new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile()));
            BuildingShell upperShell = assembly.upperShell().orElseThrow();
            for (CellSet.Cell cell : plan.deck()) {
                assertFalse(upperShell.structuralCells().contains(cell.x(), cell.z()),
                        "seed " + seed + " deck enters upper body at " + cell);
            }
            assertFalse(plan.doors().isEmpty(), "seed " + seed + " deck needs a door");
            for (Map.Entry<RoofPlan.Column, Direction> door : plan.doors().entrySet()) {
                RoofPlan.Column wall = door.getKey();
                assertTrue(upperShell.wallCells().contains(wall.x(), wall.z()),
                        "seed " + seed + " door is not on an upper wall");
                int deckX = wall.x() + door.getValue().getStepX();
                int deckZ = wall.z() + door.getValue().getStepZ();
                assertTrue(plan.deck().contains(deckX, deckZ),
                        "seed " + seed + " door does not open onto the deck");
            }
        }
    }

    @Test
    void eaveRingRunsOutsideTheDeckAndFacesInward() {
        for (long seed : SEEDS) {
            LowerPlatformPlanner.PlatformPlan plan = plan(seed);
            assertFalse(plan.eaveStairs().isEmpty(), "seed " + seed + " needs eave stairs");
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                    new GenerationContext("residential", "plains", seed,
                            new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile()));
            BuildingShell upperShell = assembly.upperShell().orElseThrow();
            for (Map.Entry<RoofPlan.Column, Direction> stair : plan.eaveStairs().entrySet()) {
                RoofPlan.Column column = stair.getKey();
                assertFalse(plan.deck().contains(column.x(), column.z()),
                        "seed " + seed + " eave stair is inside deck at " + column);
                assertFalse(upperShell.structuralCells().contains(column.x(), column.z()),
                        "seed " + seed + " stair enters upper body at " + column);
            }
        }
    }

    @Test
    void floorIsTheWholeProjection() {
        for (long seed : SEEDS) {
            LowerPlatformPlanner.PlatformPlan plan = plan(seed);
            assertTrue(plan.deck().difference(plan.floor()).isEmpty(),
                    "seed " + seed + " deck must keep its floor");
            assertTrue(plan.floor().difference(plan.outdoor()).isEmpty(),
                    "seed " + seed + " floor must not leave the projection");
            assertTrue(plan.outdoor().difference(plan.floor()).isEmpty(),
                    "seed " + seed + " projection must be fully floored");
        }
    }

    @Test
    void terraceDoorIsNeverAtADeckCorner() {
        for (long seed : SEEDS) {
            LowerPlatformPlanner.PlatformPlan plan = plan(seed);
            for (Map.Entry<RoofPlan.Column, Direction> door : plan.doors().entrySet()) {
                int x = door.getKey().x() + door.getValue().getStepX();
                int z = door.getKey().z() + door.getValue().getStepZ();
                RectInt deckBounds = plan.deck().bounds().orElseThrow();
                boolean corner = (x == deckBounds.x0() || x == deckBounds.x1() - 1)
                        && (z == deckBounds.z0() || z == deckBounds.z1() - 1);
                assertFalse(corner, "seed " + seed + " door at deck corner");
            }
        }
    }

    @Test
    void lowerRoofStaysInItsBandAndDoesNotCoverUpperFloor() {
        for (long seed : SEEDS) {
            LowerPlatformPlanner.PlatformPlan plan = plan(seed);
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                    new GenerationContext("residential", "plains", seed,
                            new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile()));
            UpperFloorPlan upper = assembly.upper().orElseThrow();
            int upperY = assembly.flight().orElseThrow().upperY();
            assertFalse(plan.lowerRoof().cells().isEmpty(), "seed " + seed + " needs lower roof");
            for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> cell
                    : plan.lowerRoof().cells().entrySet()) {
                assertTrue(cell.getValue().y() >= upperY - 1,
                        "seed " + seed + " lower roof below floor at " + cell.getKey());
                assertTrue(cell.getValue().y() <= upper.rooms().floorY() + 4,
                        "seed " + seed + " lower roof leaves roof band at " + cell.getKey());
            }
        }
    }

    @Test
    void shedWallsAreInsetFromTheEave() {
        LowerPlatformPlanner.PlatformPlan plan = plan(12L);
        assertNotNull(plan.lowerRoof().gableFills());
        assertFalse(plan.lowerRoof().gableFills().isEmpty(),
                "the lower roof needs side/gable wall fills");
    }
}
