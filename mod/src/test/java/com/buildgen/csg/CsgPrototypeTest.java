package com.buildgen.csg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.BlockIntent;
import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.BuildingShell;
import com.buildgen.plan.FloorPlan;
import com.buildgen.plan.GroundFloorPlan;
import com.buildgen.plan.GroundFloorPlanner;
import com.buildgen.plan.GroundFloorSizing;
import com.buildgen.plan.HouseSize;
import com.buildgen.plan.LocalPos;
import com.buildgen.plan.RoomDimensions;
import com.buildgen.plan.RoomPlan;
import com.buildgen.plan.RoomProgram;
import com.buildgen.plan.RoomRequest;
import com.buildgen.plan.RoomSpec;
import com.buildgen.plan.RoomType;
import com.buildgen.plan.ShellBuilder;
import com.buildgen.plan.StairKind;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Prototype checks for the solid-box-first CSG room model. Nothing here touches
 * the production plan path: the tests build {@link FloorPlan}s directly or read
 * one fixed B1 plan, then compare the CSG result with the existing shell.
 */
class CsgPrototypeTest {
    private static final int FLOOR_Y = 64;

    @Test
    void singleRoomGivesOneExpandedBoxWithFloorCeilingAndFourCorners() {
        RectInt clear = new RectInt(0, 4, 0, 3);
        RectInt expanded = new RectInt(-1, 5, -1, 4);
        FloorPlan plan = floor(
                CellSet.of(new RectInt(-5, 9, -5, 8)),
                room("living", clear));

        CsgBuilding building = CsgBuilding.of(plan);
        assertEquals(1, building.rooms().size());
        CsgRoomSolid roomSolid = building.rooms().get(0);
        assertTrue(roomSolid.rectangular(), "a rectangular room is one solid box");
        assertEquals(1, roomSolid.solidBoxes().size());

        assertEquals(CellSet.of(expanded), building.solidXZ(), "projection is a rectangle");
        assertEquals(CellSet.of(clear), building.airXZ());

        // One floor row, four clear rows, one ceiling row.
        assertEquals(CellSet.of(expanded), building.solidAtY(FLOOR_Y), "floor row");
        for (int y = 1; y <= CsgRoomSolid.CLEAR_HEIGHT; y++) {
            assertEquals(CellSet.of(clear), building.airAtY(FLOOR_Y + y), "clear row " + y);
        }
        assertEquals(CellSet.of(expanded), building.solidAtY(FLOOR_Y + CsgRoomSolid.FLOOR_RISE),
                "ceiling row");

        // The wall band is exactly one cell: every clear-adjacent cell is solid on
        // the four clear rows, and the cell one further out is open.
        CellSet wallRing = CellSet.of(expanded).difference(CellSet.of(clear));
        for (int y = 1; y <= CsgRoomSolid.CLEAR_HEIGHT; y++) {
            assertEquals(wallRing, building.solidAtY(FLOOR_Y + y));
        }
        assertEquals(wallRing, building.wallColumns());
        assertFalse(building.solid().contains(-2, FLOOR_Y + 1, 0), "no second wall cell");
        assertFalse(building.solid().contains(0, FLOOR_Y + 1, 0), "net space stays air");

        // Four rectangle corners are solid from floor to ceiling, and no separate
        // post volume exists: the solid size is exactly the expanded box.
        for (int[] corner : new int[][] {
                {-1, -1}, {4, -1}, {-1, 3}, {4, 3}}) {
            for (int y = 0; y <= CsgRoomSolid.FLOOR_RISE; y++) {
                assertTrue(building.solid().contains(corner[0], FLOOR_Y + y, corner[1]),
                        "corner " + corner[0] + "," + corner[1] + " row " + y);
            }
        }
        assertEquals(
                expanded.area() + wallRing.size() * CsgRoomSolid.CLEAR_HEIGHT + expanded.area(),
                building.solid().size(),
                "floor row + four wall rows + ceiling row");
        assertEquals(clear.area() * CsgRoomSolid.CLEAR_HEIGHT, building.air().size());
    }

    @Test
    void adjacentRoomsShareOneWallColumnAndAcceptTwoDoorHoles() {
        RectInt left = new RectInt(0, 4, 0, 4);
        RectInt right = new RectInt(5, 9, 0, 4);
        FloorPlan plan = floor(
                CellSet.of(new RectInt(-5, 14, -5, 8)),
                room("left", left),
                room("right", right));
        CsgBuilding base = CsgBuilding.of(plan);

        assertEquals(66, base.solidXZ().size(),
                "6x6 + 6x6 with a one-column overlap");

        CellSet sharedColumn = CellSet.of(new RectInt(4, 5, 0, 4));
        assertEquals(sharedColumn,
                base.wallColumns().intersection(CellSet.of(new RectInt(3, 6, 0, 4))),
                "exactly one shared wall column");
        for (int z = 0; z < 4; z++) {
            assertTrue(base.solid().contains(4, FLOOR_Y + 1, z));
            assertFalse(base.solid().contains(3, FLOOR_Y + 1, z), "left clear cell");
            assertFalse(base.solid().contains(5, FLOOR_Y + 1, z), "right clear cell");
        }

        CsgBuilding withDoors = base
                .withOpening(CsgOpening.door(4, 1, FLOOR_Y))
                .withOpening(CsgOpening.door(4, 2, FLOOR_Y));
        assertEquals(base.solid().size() - 4, withDoors.solid().size(),
                "two door holes remove two cells each");
        for (int z : new int[] {1, 2}) {
            for (int y = 1; y <= 2; y++) {
                assertFalse(withDoors.solid().contains(4, FLOOR_Y + y, z),
                        "door hole at shared wall " + z + "/" + y);
                assertTrue(withDoors.air().contains(4, FLOOR_Y + y, z));
            }
            assertTrue(withDoors.solid().contains(4, FLOOR_Y, z), "door sill stays solid");
            assertTrue(withDoors.solid().contains(4, FLOOR_Y + 5, z), "lintel stays solid");
        }

        // Corner continuity: the union is one connected footprint and all four
        // outer corners are part of the solid.
        assertTrue(withDoors.solidXZ().isConnected());
        for (int[] corner : new int[][] {
                {-1, -1}, {9, -1}, {-1, 3}, {9, 3}}) {
            assertTrue(withDoors.solid().contains(corner[0], FLOOR_Y + 1, corner[1]));
        }
    }

    @Test
    void lAndTUnionsKeepTheirNotchesAndCornersComeFromSolid() {
        CellSet lSite = CellSet.of(new RectInt(-5, 14, -5, 14));
        FloorPlan lPlan = floor(
                lSite,
                room("a", new RectInt(0, 4, 0, 4)),
                room("b", new RectInt(5, 9, 0, 4)),
                room("c", new RectInt(0, 4, 5, 9)));
        CsgBuilding l = CsgBuilding.of(lPlan);
        CellSet expectedL = CellSet.of(
                new RectInt(-1, 5, -1, 5),
                new RectInt(4, 10, -1, 5),
                new RectInt(-1, 5, 4, 10));
        assertEquals(expectedL, l.solidXZ(), "union projection, not its bounding rectangle");
        assertNotEquals(CellSet.of(new RectInt(-1, 10, -1, 10)), l.solidXZ());
        assertFalse(l.solid().contains(7, FLOOR_Y + 1, 7), "L notch is not filled");
        assertTrue(l.solid().contains(-1, FLOOR_Y + 1, -1), "corner comes from the solid");
        assertTrue(l.solid().contains(9, FLOOR_Y + 1, -1));
        assertTrue(l.solid().contains(-1, FLOOR_Y + 1, 9));

        FloorPlan tPlan = floor(
                lSite,
                room("bar", new RectInt(0, 9, 0, 4)),
                room("stem", new RectInt(3, 7, 5, 9)));
        CsgBuilding t = CsgBuilding.of(tPlan);
        CellSet expectedT = CellSet.of(
                new RectInt(-1, 10, -1, 5),
                new RectInt(2, 8, 4, 10));
        assertEquals(expectedT, t.solidXZ(), "T union projection");
        assertNotEquals(CellSet.of(new RectInt(-1, 10, -1, 10)), t.solidXZ());
        assertFalse(t.solid().contains(0, FLOOR_Y + 1, 7), "T side notch is not filled");
        assertTrue(t.solid().contains(2, FLOOR_Y + 1, 7), "stem wall band stays solid");
        assertFalse(t.solid().contains(5, FLOOR_Y + 1, 7), "stem net space stays air");
    }

    @Test
    void cliffTerrainStaysOutsideTheVolumeAndInteriorTerrainIsCoveredByAir() {
        RectInt clear = new RectInt(0, 4, 0, 4);
        FloorPlan plan = floor(
                CellSet.of(new RectInt(-5, 14, -5, 14)),
                room("cliff_room", clear));
        CsgBuilding building = CsgBuilding.of(plan);

        // Terrain that reaches into the net space must end up as air, not be
        // overwritten by a wall or floor block.
        List<CsgCell> interiorTerrain = List.of(
                new CsgCell(1, FLOOR_Y + 1, 1),
                new CsgCell(2, FLOOR_Y + 3, 2));
        for (CsgCell cell : interiorTerrain) {
            assertTrue(building.air().contains(cell.x(), cell.y(), cell.z()),
                    "net-space air covers terrain at " + cell);
            assertFalse(building.solid().contains(cell.x(), cell.y(), cell.z()));
        }

        // Outside the building union the CSG volume is empty: terrain there is
        // not written by this model at all.
        List<CsgCell> exteriorTerrain = List.of(
                new CsgCell(8, FLOOR_Y - 2, 8),
                new CsgCell(8, FLOOR_Y, 8),
                new CsgCell(9, FLOOR_Y + 1, 9));
        for (CsgCell cell : exteriorTerrain) {
            assertFalse(building.solid().contains(cell.x(), cell.y(), cell.z()));
            assertFalse(building.air().contains(cell.x(), cell.y(), cell.z()));
        }
        assertFalse(building.solidXZ().contains(8, 8));
    }

    @Test
    void blockIntentsWriteEveryCellOnceAndAirHasLowerPriority() {
        RectInt clear = new RectInt(0, 4, 0, 3);
        RectInt expanded = new RectInt(-1, 5, -1, 4);
        CsgBuilding building = CsgBuilding.of(floor(
                CellSet.of(new RectInt(-5, 9, -5, 8)),
                room("living", clear)));
        BlockSpec wall = BlockSpec.of("minecraft:stone_bricks");
        BlockSpec floor = BlockSpec.of("minecraft:oak_planks");
        BlockSpec ceiling = BlockSpec.of("minecraft:spruce_planks");

        List<BlockIntent> intents = CsgBlockIntents.write(building, wall, floor, ceiling);
        assertEquals(building.solid().size() + building.air().size(), intents.size(),
                "solid plus air, one intent per final cell");

        Set<LocalPos> positions = new HashSet<>();
        int floorCount = 0;
        int ceilingCount = 0;
        int wallCount = 0;
        int airCount = 0;
        for (BlockIntent intent : intents) {
            assertTrue(positions.add(intent.pos()), "duplicate intent at " + intent.pos());
            LocalPos pos = intent.pos();
            CsgCell cell = new CsgCell(pos.right(), pos.y() + FLOOR_Y, pos.forward());
            if (intent.state() == BlockSpec.AIR) {
                airCount++;
                assertEquals(CsgBlockIntents.AIR_PRIORITY, intent.priority());
                assertTrue(building.air().contains(cell.x(), cell.y(), cell.z()));
                assertFalse(building.solid().contains(cell.x(), cell.y(), cell.z()));
            } else {
                assertTrue(building.solid().contains(cell.x(), cell.y(), cell.z()));
                assertFalse(building.air().contains(cell.x(), cell.y(), cell.z()));
                if (cell.y() == FLOOR_Y) {
                    floorCount++;
                    assertEquals("csg.floor", intent.owner());
                    assertEquals(floor, intent.state());
                } else if (cell.y() == FLOOR_Y + CsgRoomSolid.FLOOR_RISE) {
                    ceilingCount++;
                    assertEquals("csg.ceiling", intent.owner());
                    assertEquals(ceiling, intent.state());
                } else {
                    wallCount++;
                    assertEquals("csg.wall", intent.owner());
                    assertEquals(wall, intent.state());
                }
                assertTrue(intent.priority() > CsgBlockIntents.AIR_PRIORITY);
            }
        }
        int ringSize = expanded.area() - clear.area();
        assertEquals(expanded.area(), floorCount);
        assertEquals(expanded.area(), ceilingCount);
        assertEquals(ringSize * CsgRoomSolid.CLEAR_HEIGHT, wallCount);
        assertEquals(clear.area() * CsgRoomSolid.CLEAR_HEIGHT, airCount);
    }

    @Test
    void realGroundFloorPlanWallsAlignWithShellApartFromCornerPosts() {
        GroundFloorPlan plan = realPlan(12L);
        BuildingShell shell = ShellBuilder.build(plan);
        CsgBuilding csg = CsgBuilding.of(plan);

        CellSet cornerPosts = CellSet.of();
        for (RoomPlan room : plan.floor().rooms()) {
            cornerPosts = cornerPosts.union(room.cornerPostCells());
        }
        CellSet extraPosts = cornerPosts.difference(shell.floorCells());

        assertEquals(shell.structuralCells().union(cornerPosts), csg.solidXZ(),
                "solid projection is the shell structure plus the plan's corner posts");
        assertEquals(shell.wallCells().union(extraPosts), csg.wallColumns(),
                "wall columns are the shell walls plus posts that are not clear cells");
        assertTrue(shell.wallCells().difference(csg.wallColumns()).isEmpty(),
                "every existing shell wall cell is reproduced");
        assertEquals(extraPosts.difference(shell.wallCells()),
                csg.wallColumns().difference(shell.wallCells()),
                "the only new wall columns are corner posts");
        assertFalse(extraPosts.isEmpty(),
                "the fixed seed must exercise the corner-post difference");

        for (CsgRoomSolid room : csg.rooms()) {
            assertFalse(room.solid().isEmpty(), room.roomId() + " has no solid");
            assertFalse(room.air().isEmpty(), room.roomId() + " has no net air");
        }
    }

    private static GroundFloorPlan realPlan(long seed) {
        List<RoomRequest> required = new ArrayList<>();
        for (RoomType type : List.of(
                RoomType.LIVING, RoomType.KITCHEN, RoomType.BATHROOM, RoomType.BEDROOM)) {
            required.add(request(type));
        }
        RoomProgram program = new RoomProgram(2, HouseSize.SMALL, required, List.of());
        return GroundFloorPlanner.plan(
                seed,
                program,
                CellSet.of(new RectInt(-18, 26, -8, 30)),
                StairKind.STRAIGHT,
                5);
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

    private static RoomPlan room(String id, RectInt clear) {
        return new RoomPlan(
                id,
                new RoomSpec(RoomType.LIVING, 1, 1),
                true,
                CellSet.of(clear),
                CellSet.of(),
                Set.of());
    }

    private static FloorPlan floor(CellSet site, RoomPlan... rooms) {
        return new FloorPlan(0, FLOOR_Y, site, List.of(rooms), CellSet.of());
    }
}