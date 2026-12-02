package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.csg.CsgShellPlan;
import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.OutlineExtractor;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ShellBuilderTest {
    @Test
    void singleFloorShellIsWatertightAndKeepsTheEntryWall() {
        GroundFloorPlan plan = GroundFloorPlanner.plan(
                42L, TestPlans.program(1, HouseSize.SMALL), TestPlans.SITE);
        BuildingShell shell = ShellBuilder.build(plan);
        FloorPlan floor = plan.floor();

        assertEquals(floor.allowedFootprint(), shell.site());
        assertEquals(floor.structuralCells(), shell.structuralCells());
        assertEquals(floor.floorCells(), shell.floorCells());
        assertTrue(shell.shaftCells().isEmpty());
        assertEquals(shell.structuralCells(), shell.floorCells().union(shell.wallCells()));
        assertEquals(shell.site().difference(shell.structuralCells()), shell.openOutdoorCells());
        assertTrue(shell.floorCells().intersection(shell.wallCells()).isEmpty());
        CellSet csgWall = CsgShellPlan.wallColumns(floor);
        assertTrue(shell.wallCells().difference(csgWall).isEmpty(),
                "every production wall cell must come from the CSG body");
        assertTrue(csgWall.difference(shell.wallCells())
                        .intersection(shell.structuralCells()).isEmpty(),
                "no structural wall cell may be dropped by the shell filter");

        for (CellSet.Cell cell : shell.floorCells()) {
            for (Side side : Side.values()) {
                assertTrue(shell.structuralCells().contains(
                                cell.x() + side.dx(), cell.z() + side.dz()),
                        "floor cell " + cell + " is exposed to open outdoor space");
            }
        }
        assertTrue(shell.structuralCells().isConnected());
        assertTrue(OutlineExtractor.enclosedVoids(
                shell.structuralCells(),
                shell.site().bounds().orElseThrow().expand(1)).isEmpty());

        GridPos entry = shell.entryWallCell();
        assertTrue(shell.wallCells().contains(entry.x(), entry.z()));
        WallInfo entryInfo = shell.wallAt(entry).orElseThrow();
        assertTrue(entryInfo.exterior());
        assertTrue(entryInfo.entryDoorWall());
        assertTrue(entryInfo.roomIds().contains("living"));
        assertTrue(floor.floorCells().contains(
                plan.entranceAnchor().x(), plan.entranceAnchor().z()),
                "the entry opens into living floor");
        assertEquals(6, plan.entryLanding().size());
    }

    @Test
    void stairSubRegionAddsNoWallToTheGroundShell() {
        GroundFloorPlan plan = TestPlans.straight(12L, 5);
        BuildingShell shell = ShellBuilder.build(plan);
        StairReservation stair = plan.stair().orElseThrow();
        FloorPlan floor = plan.floor();

        assertEquals(floor.structuralCells(), shell.structuralCells(),
                "a stair sub-region adds no extra structural envelope");
        assertTrue(shell.shaftCells().isEmpty(),
                "the stair sub-region is walkable floor, not an open shaft");
        assertTrue(floor.floorCells().contains(
                        stair.entryDoorEdge().x(), stair.entryDoorEdge().z()),
                "the stair entry edge is open living floor");
        assertTrue(floor.floorCells().contains(
                        stair.entryDoorEdge().x() + stair.entryDoorEdge().side().dx(),
                        stair.entryDoorEdge().z() + stair.entryDoorEdge().side().dz()),
                "the cell behind the stair entry edge is open living floor too");
    }

    @Test
    void repeatedBuildIsEqualAndAnotherSeedDiffers() {
        GroundFloorPlan plan = GroundFloorPlanner.plan(
                42L, TestPlans.program(1, HouseSize.SMALL), TestPlans.SITE);
        assertEquals(ShellBuilder.build(plan), ShellBuilder.build(plan));

        GroundFloorPlan other = GroundFloorPlanner.plan(
                7L, TestPlans.program(1, HouseSize.SMALL), TestPlans.SITE);
        assertNotEquals(ShellBuilder.build(plan), ShellBuilder.build(other));
    }

    @Test
    void upperShellWallComesFromCsgAndLeavesStairPostsOutside() {
        GroundFloorPlan ground = TestPlans.straight(12L, 5);
        BuildingShell groundShell = ShellBuilder.build(ground);
        StairFlight flight = StairFlightPlanner.plan(ground);
        UpperFloorPlan upper = UpperFloorPlanner.plan(
                ground, groundShell, ground.stair().orElseThrow(), flight);
        BuildingShell shell = ShellBuilder.buildUpper(upper);
        CellSet csgWall = CsgShellPlan.wallColumns(upper);

        assertEquals(shell.structuralCells().difference(shell.floorCells())
                        .difference(shell.shaftCells()),
                shell.wallCells());
        assertTrue(shell.wallCells().difference(csgWall).isEmpty(),
                "every upper wall cell must come from the CSG body");
        assertTrue(csgWall.difference(shell.wallCells())
                        .intersection(shell.structuralCells()).isEmpty(),
                "CSG cells the shell leaves out must be corner posts outside the envelope");
    }

    @Test
    void enclosedOutdoorVoidIsRejected() {
        CellSet site = CellSet.of(new RectInt(-1, 11, -1, 11));
        List<RoomPlan> rooms = List.of(
                shellRoom("north", new RectInt(0, 10, 1, 2)),
                shellRoom("south", new RectInt(0, 10, 9, 10)),
                shellRoom("west", new RectInt(0, 1, 2, 9)),
                shellRoom("east", new RectInt(9, 10, 2, 9)));
        FloorPlan floor = new FloorPlan(0, 64, site, rooms, CellSet.of());
        CellSet landing = CellSet.of(new RectInt(3, 6, -1, 0));
        BoundaryEdge anchor = new BoundaryEdge(4, 1, Side.NORTH);

        PlanValidationException failure = assertThrows(PlanValidationException.class,
                () -> ShellBuilder.build(floor, landing, anchor));
        assertTrue(failure.getMessage().contains("ENCLOSED_OUTDOOR_VOID"),
                "unexpected failure: " + failure.getMessage());
    }

    private static RoomPlan shellRoom(String id, RectInt rect) {
        return new RoomPlan(
                id, new RoomSpec(RoomType.LIVING, 1, 1), true, CellSet.of(rect), CellSet.of(), Set.of());
    }
}