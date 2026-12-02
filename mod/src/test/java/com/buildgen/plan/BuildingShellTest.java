package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

class BuildingShellTest {
    private static final CellSet SITE = CellSet.of(new RectInt(-10, 20, -4, 26));

    @Test
    void wallClassificationMatchesTheWallMap() {
        assertClassification(ShellBuilder.build(plan(42L)));
        assertClassification(ShellBuilder.build(planWithStair()));
    }

    private static void assertClassification(BuildingShell shell) {
        assertEquals(shell.wallCells().size(), shell.walls().size(),
                "every wall cell needs exactly one WallInfo");
        for (WallInfo info : shell.walls().values()) {
            GridPos pos = info.pos();
            assertTrue(shell.wallCells().contains(pos.x(), pos.z()));
            assertEquals(info.exterior(),
                    shell.exteriorWallCells().contains(pos.x(), pos.z()));
            assertEquals(!info.exterior(),
                    shell.interiorWallCells().contains(pos.x(), pos.z()));
            assertEquals(info.shared(),
                    shell.sharedWallCells().contains(pos.x(), pos.z()));
            assertEquals(info.shaftAdjacent(),
                    shell.shaftWallCells().contains(pos.x(), pos.z()));
            assertEquals(pos.equals(shell.entryWallCell()), info.entryDoorWall());
            assertEquals(info.roomIds().size() >= 2, info.shared());
            assertEquals(List.copyOf(new TreeSet<>(info.roomIds())),
                    List.copyOf(info.roomIds()),
                    "roomIds must be sorted");

            assertEquals(Optional.of(info), shell.wallAt(pos));
            assertEquals(info.roomIds(), shell.roomIdsAt(pos));
            assertEquals(new ArrayList<>(info.roomIds()), new ArrayList<>(shell.roomIdsAt(pos)));
        }

        assertEquals(shell.wallCells(),
                shell.exteriorWallCells().union(shell.interiorWallCells()));
        assertTrue(shell.exteriorWallCells().intersection(shell.interiorWallCells()).isEmpty());
        assertTrue(shell.sharedWallCells().difference(shell.wallCells()).isEmpty());
        assertTrue(shell.shaftWallCells().difference(shell.wallCells()).isEmpty());
    }

    @Test
    void queriesAreReadOnlySnapshots() {
        BuildingShell shell = ShellBuilder.build(plan(42L));
        GridPos wall = shell.walls().keySet().iterator().next();
        WallInfo info = shell.wallAt(wall).orElseThrow();
        GridPos outside = new GridPos(999, wall.y(), 999);

        assertThrows(UnsupportedOperationException.class,
                () -> shell.walls().put(wall, info));
        assertThrows(UnsupportedOperationException.class,
                () -> shell.roomIdsAt(wall).add("mutation"));
        assertTrue(shell.wallAt(outside).isEmpty());
        assertTrue(shell.roomIdsAt(outside).isEmpty());
    }

    private static GroundFloorPlan plan(long seed) {
        return GroundFloorPlanner.plan(
                seed, program(1, List.of()), SITE);
    }

    private static GroundFloorPlan planWithStair() {
        for (long seed = 0; seed < 200; seed++) {
            try {
                GroundFloorPlan plan = GroundFloorPlanner.plan(
                        seed, program(2, List.of()), SITE, StairKind.STRAIGHT);
                if (plan.stair().isPresent()) {
                    return plan;
                }
            } catch (PlanValidationException | IllegalArgumentException ignored) {
                // Keep scanning; one failed candidate does not prove the site cannot host it.
            }
        }
        throw new AssertionError("no deterministic seed placed the stair core");
    }

    private static RoomProgram program(int targetFloors, List<RoomRequest> optional) {
        return new RoomProgram(
                targetFloors, HouseSize.SMALL, requiredRequests(), optional);
    }

    private static List<RoomRequest> requiredRequests() {
        return List.of(
                request(RoomType.LIVING),
                request(RoomType.KITCHEN),
                request(RoomType.BATHROOM),
                request(RoomType.BEDROOM));
    }

    private static RoomRequest request(RoomType type) {
        RoomDimensions target = GroundFloorSizing.target(type, HouseSize.SMALL);
        return new RoomRequest(
                type,
                GroundFloorSizing.spec(type, HouseSize.SMALL),
                target.width(),
                target.height(),
                true);
    }
}