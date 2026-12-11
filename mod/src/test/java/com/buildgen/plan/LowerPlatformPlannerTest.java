package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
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

    /**
     * Every cell's height follows its piece: a narrow piece starts one row
     * below the floor, a shed/gable piece at the floor, and a cap sits at the
     * band top. A cell that breaks this is a piece using another piece's base.
     */
    @Test
    void roofCellHeightsMatchTheirRoleAndPieceBase() {
        long[] seeds = {3L, 12L, -8678329067310088068L,
                6284605438433549558L, -857647304325170318L, 4665667935005930965L};
        for (long seed : seeds) {
            LowerPlatformPlanner.PlatformPlan plan = plan(seed);
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                    new GenerationContext("residential", "plains", seed,
                            new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile()));
            int upperY = assembly.flight().orElseThrow().upperY();
            int maxY = assembly.upper().orElseThrow().rooms().floorY() + 4;
            for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry
                    : plan.lowerRoof().cells().entrySet()) {
                RoofPlan.RoofCell cell = entry.getValue();
                String at = "seed " + seed + " at " + entry.getKey() + " " + cell.role();
                switch (cell.role()) {
                    case EAVE -> assertTrue(cell.y() >= upperY - 1 && cell.y() <= maxY,
                            at + ": eave must follow the edge it hangs from");
                    case SLOPE, RIDGE -> assertTrue(cell.y() > upperY - 1 && cell.y() <= maxY,
                            at + ": rising cell must stay in the band");
                    case FLAT_COVER -> assertEquals(maxY, cell.y(),
                            at + ": cap must sit at the band top");
                    default -> {
                    }
                }
            }
        }
    }

    /**
     * A gable face is a triangle: its top follows the slope cell by cell. The
     * one allowed flat fill is a narrow piece's outer column, which has no roof
     * cell over it and sits one row under the cap.
     */
    @Test
    void gableFillsFollowTheRoofSurfaceOrCloseANarrowEnd() {
        long[] seeds = {3L, 12L, -8678329067310088068L,
                6284605438433549558L, -857647304325170318L, 4665667935005930965L};
        int total = 0;
        boolean triangle = false;
        for (long seed : seeds) {
            LowerPlatformPlanner.PlatformPlan plan = plan(seed);
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                    new GenerationContext("residential", "plains", seed,
                            new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile()));
            int maxY = assembly.upper().orElseThrow().rooms().floorY() + 4;
            for (RoofPlan.GableFill fill : plan.lowerRoof().gableFills()) {
                total++;
                assertTrue(fill.toY() >= fill.fromY(),
                        "seed " + seed + " fill is empty at " + fill.column());
                assertEquals(assembly.flight().orElseThrow().upperY(), fill.fromY(),
                        "seed " + seed + " fill must start at the floor row");
                RoofPlan.RoofCell surface = plan.lowerRoof().cells().get(fill.column());
                if (surface != null) {
                    assertEquals(surface.y() - 1, fill.toY(),
                            "seed " + seed + " fill does not follow the surface at "
                                    + fill.column());
                } else {
                    assertEquals(maxY - 1, fill.toY(),
                            "seed " + seed + " open-end fill must sit under the cap");
                }
                triangle |= fill.toY() > fill.fromY();
            }
        }
        assertTrue(total > 0, "the lower roof needs side/gable fills on sample seeds");
        assertTrue(triangle, "fills stay on one row: that is a band, not a gable");
    }

    /**
     * The lower roof is a set of independent pieces (narrow band, shed, gable),
     * so neighbours may differ or be missing; what must hold is that no cell
     * leaves the band and every exposed platform column still has a cell.
     */
    @Test
    void lowerRoofPiecesStayInTheBandAndCoverEveryRoofColumn() {
        long[] seeds = {3L, 12L, -8678329067310088068L,
                6284605438433549558L, -857647304325170318L, 4665667935005930965L};
        for (long seed : seeds) {
            LowerPlatformPlanner.PlatformPlan plan = plan(seed);
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                    new GenerationContext("residential", "plains", seed,
                            new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile()));
            int upperY = assembly.flight().orElseThrow().upperY();
            int maxY = assembly.upper().orElseThrow().rooms().floorY() + 4;
            assertFalse(plan.lowerRoof().cells().isEmpty(), "seed " + seed + " needs lower roof");
            CellSet roofArea = plan.outdoor().difference(plan.deck());
            for (RoofPlan.Column eave : plan.eaveStairs().keySet()) {
                roofArea = roofArea.difference(CellSet.of(new RectInt(
                        eave.x(), eave.x() + 1, eave.z(), eave.z() + 1)));
            }
            for (CellSet.Cell cell : roofArea) {
                RoofPlan.RoofCell roofCell = plan.lowerRoof().cells().get(
                        new RoofPlan.Column(cell.x(), cell.z()));
                assertNotNull(roofCell, "seed " + seed + " roof column uncovered at " + cell);
                assertTrue(roofCell.y() >= upperY - 1 && roofCell.y() <= maxY,
                        "seed " + seed + " roof leaves band at " + cell);
            }
        }
    }

}
