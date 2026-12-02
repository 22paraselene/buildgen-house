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
import com.buildgen.plan.CommitResult;
import com.buildgen.plan.DoorPlan;
import com.buildgen.plan.DoorPlanner;
import com.buildgen.plan.FloorPlan;
import com.buildgen.plan.GroundFloorPlan;
import com.buildgen.plan.GroundFloorPlanner;
import com.buildgen.plan.GroundFloorSizing;
import com.buildgen.plan.HouseSize;
import com.buildgen.plan.LocalPos;
import com.buildgen.plan.RoomCommitter;
import com.buildgen.plan.RoomDimensions;
import com.buildgen.plan.RoomPlan;
import com.buildgen.plan.RoomProgram;
import com.buildgen.plan.RoomRequest;
import com.buildgen.plan.RoomSpec;
import com.buildgen.plan.RoomType;
import com.buildgen.plan.ShellBuilder;
import com.buildgen.plan.StairFlight;
import com.buildgen.plan.StairFlightPlanner;
import com.buildgen.plan.StairKind;
import com.buildgen.plan.UpperFloorPlan;
import com.buildgen.plan.UpperFloorPlanner;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * CSG checks against real B1/B2/C1 data: a room carved by {@link RoomCommitter},
 * and a fixed two-storey seed whose stair opening is read from the flight.
 * Nothing here changes the production plan; the synthetic atrium is labelled
 * because the current upper plan has no atrium field.
 */
class CsgUpperPrototypeTest {
    private static final int FLOOR_Y = 64;
    private static final long SEED = 12L;

    @Test
    void realCommitterCarvedRoomKeepsEnvelopeAndOpenNotch() {
        CellSet site = CellSet.of(new RectInt(-3, 15, -3, 15));
        RoomPlan living = new RoomPlan("living", new RoomSpec(RoomType.LIVING, 1, 1), true,
                CellSet.of(new RectInt(0, 10, 0, 8)), CellSet.of(), Set.of());
        FloorPlan base = new FloorPlan(0, FLOOR_Y, site, List.of(living), CellSet.of());
        RoomPlan kitchen = new RoomPlan("kitchen", new RoomSpec(RoomType.KITCHEN, 1, 1), true,
                CellSet.of(new RectInt(7, 11, 4, 8)), CellSet.of(), Set.of());
        CommitResult result = RoomCommitter.tryCommit(base, kitchen, null);
        assertTrue(result.accepted(), "the committer fixture must be accepted: " + result.detail());

        FloorPlan carved = result.plan();
        RoomPlan carvedLiving = room(carved, "living");
        RectInt bounds = carvedLiving.cells().bounds().orElseThrow();
        assertFalse(carvedLiving.cells().size() == bounds.area(),
                "the real committer result must be concave, not a rectangle");
        assertTrue(carvedLiving.cells().size() < bounds.area(),
                "the L room lost cells to the kitchen band");

        CsgBuilding csg = CsgBuilding.of(carved);
        CsgRoomSolid livingSolid = csgRoom(csg, "living");
        assertFalse(livingSolid.rectangular(), "a carved room is not one box");
        assertTrue(livingSolid.solidBoxes().size() > 1,
                "the envelope is written as row runs, not a bounding box");

        CellSet expectedSolid = CellSet.of();
        for (RoomPlan room : carved.rooms()) {
            expectedSolid = expectedSolid.union(room.envelopeCells());
            for (CellSet.Cell corner : room.cornerPostCells()) {
                expectedSolid = expectedSolid.union(CellSet.of(
                        new RectInt(corner.x(), corner.x() + 1,
                                corner.z(), corner.z() + 1)));
            }
        }
        assertEquals(expectedSolid, csg.solidXZ(),
                "solid projection is the union of room envelopes plus corner posts");
        RectInt projectionBounds = csg.solidXZ().bounds().orElseThrow();
        CellSet projectionBox = CellSet.of(projectionBounds);
        assertNotEquals(projectionBox, csg.solidXZ(),
                "the projection must be a union, not its bounding rectangle");
        CellSet gap = projectionBox.difference(csg.solidXZ());
        assertFalse(gap.isEmpty(), "the union leaves a concave gap in its bounding rectangle");
        CellSet.Cell gapCell = gap.iterator().next();
        assertFalse(csg.solid().contains(gapCell.x(), FLOOR_Y + 1, gapCell.z()),
                "the concave gap is not filled solid");
        assertFalse(csg.air().contains(gapCell.x(), FLOOR_Y + 1, gapCell.z()),
                "the gap is outside the building union, not net air");
        assertTrue(livingSolid.solid().size() > 0);
        CellSet livingProjection = livingSolid.solid().xzProjection();
        CellSet roomBox = CellSet.of(new RectInt(bounds.x0() - 1, bounds.x1() + 1,
                bounds.z0() - 1, bounds.z1() + 1));
        assertNotEquals(roomBox, livingProjection,
                "the carved room solid is its envelope union, not the room bounding box");
        assertFalse(roomBox.difference(livingProjection).isEmpty(),
                "cells removed from the room are not back-filled by that room");

        for (CellSet.Cell corner : carvedLiving.cornerPostCells()) {
            for (int y = FLOOR_Y + 1; y < csg.ceilingY(); y++) {
                assertTrue(csg.solid().contains(corner.x(), y, corner.z()),
                        "corner post is part of the solid at " + corner + " y=" + y);
            }
        }

        CellSet shellWall = carved.structuralCells().difference(carved.floorCells());
        CellSet csgWall = csg.wallColumns();
        assertTrue(shellWall.difference(csgWall).isEmpty(),
                "no shell wall column is lost by the envelope union");
        CellSet extra = csgWall.difference(shellWall);
        CellSet allPosts = CellSet.of();
        for (RoomPlan room : carved.rooms()) {
            allPosts = allPosts.union(room.cornerPostCells());
        }
        assertTrue(extra.difference(allPosts).isEmpty(),
                "the only extra wall columns are plan corner posts");
        System.out.println("T682 L/T: living cells=" + carvedLiving.cells().size()
                + " bounds=" + bounds + " rects=" + carvedLiving.cells().rectangles().size()
                + " solidXZ=" + csg.solidXZ().size() + " bbox=" + projectionBox.size()
                + " gap=" + gap.size() + " wall=" + csgWall.size()
                + " shellWall=" + shellWall.size() + " extra=" + extra.size()
                + " livingVolume=" + livingSolid.solid().size());
    }

    @Test
    void realStairOpeningCutsOneCeilingAndUpperFloorAndKeepsShaftAirContinuous() {
        GroundFloorPlan ground = realPlan();
        StairFlight flight = StairFlightPlanner.plan(ground);
        UpperFloorPlan upper = UpperFloorPlanner.plan(ground);
        assertEquals(ground.floor().floorY() + 5, upper.floorY());

        CsgBuilding one = CsgBuilding.of(ground);
        CsgBuilding two = CsgBuilding.ofUpper(upper);
        for (RectInt run : flight.openingCells().rectangles()) {
            one = one.withSlabOpening(CsgOpening.stairwell(new CsgBox(
                    run.x0(), run.x1(), ground.floor().floorY() + 1,
                    ground.floor().floorY() + 6, run.z0(), run.z1())));
            two = two.withSlabOpening(CsgOpening.stairwell(new CsgBox(
                    run.x0(), run.x1(), upper.floorY(), upper.floorY() + 5,
                    run.z0(), run.z1())));
        }

        int groundCeiling = ground.floor().floorY() + 5;
        CellSet opening = flight.openingCells();
        assertFalse(opening.isEmpty(), "the fixed seed must have a stair opening");
        for (CellSet.Cell cell : opening) {
            assertTrue(one.air().contains(cell.x(), groundCeiling, cell.z()),
                    "1F ceiling is open over the stair at " + cell);
            assertFalse(one.solid().contains(cell.x(), groundCeiling, cell.z()),
                    "no slab remains on the 1F ceiling at " + cell);
            assertTrue(two.air().contains(cell.x(), upper.floorY(), cell.z()),
                    "2F floor is open over the stair at " + cell);
            assertFalse(two.solid().contains(cell.x(), upper.floorY(), cell.z()),
                    "no slab remains on the 2F floor at " + cell);
        }
        assertFalse(one.solidAtY(groundCeiling).isEmpty(),
                "the 1F ceiling keeps its slab outside the opening");

        CellSet.Cell sample = opening.iterator().next();
        for (CellSet.Cell cell : opening) {
            for (int y = ground.floor().floorY() + 1; y <= groundCeiling; y++) {
                assertTrue(one.air().contains(cell.x(), y, cell.z()),
                        "1F shaft air is continuous at " + cell + " y=" + y);
            }
            for (int y = upper.floorY(); y <= upper.floorY() + 4; y++) {
                assertTrue(two.air().contains(cell.x(), y, cell.z()),
                        "2F shaft air is continuous at " + cell + " y=" + y);
            }
        }
        CellSet.Cell centerCell = flight.centerColumn().isEmpty()
                ? null : flight.centerColumn().iterator().next();
        if (centerCell != null) {
            assertTrue(two.solid().contains(centerCell.x(), upper.floorY() + 1, centerCell.z()),
                    "the spiral center column stays solid through the shaft");
        }

        CellSet groundWall = ShellBuilder.build(ground).wallCells();
        assertTrue(groundWall.difference(one.wallColumns()).isEmpty(),
                "the ground wall columns survive the ceiling cut");
        CellSet upperWall = ShellBuilder.buildUpper(upper).wallCells();
        assertTrue(upperWall.difference(two.wallColumns()).isEmpty(),
                "the upper wall columns survive the floor cut");
        System.out.println("T682 stair: opening=" + opening.size()
                + " center=" + flight.centerColumn().size()
                + " 1F air=" + one.air().size() + " 2F air=" + two.air().size());
    }

    @Test
    void syntheticAtriumCutsBothSlabsWithNoBoundingFill() {
        GroundFloorPlan ground = realPlan();
        UpperFloorPlan upper = UpperFloorPlanner.plan(ground);
        CellSet shared = ground.floor().floorCells().intersection(upper.rooms().floorCells())
                .difference(upper.stairCoreCells());
        RectInt atrium = firstTwoByTwo(shared);
        assertTrue(atrium != null, "the fixed seed must have a 2x2 shared clear patch");

        CsgBuilding one = CsgBuilding.of(ground).withSlabOpening(
                CsgOpening.voidOpening(new CsgBox(
                        atrium.x0(), atrium.x1(), ground.floor().floorY() + 1,
                        ground.floor().floorY() + 6, atrium.z0(), atrium.z1())));
        CsgBuilding two = CsgBuilding.ofUpper(upper).withSlabOpening(
                CsgOpening.voidOpening(new CsgBox(
                        atrium.x0(), atrium.x1(), upper.floorY(), upper.floorY() + 5,
                        atrium.z0(), atrium.z1())));

        for (int x = atrium.x0(); x < atrium.x1(); x++) {
            for (int z = atrium.z0(); z < atrium.z1(); z++) {
                assertTrue(one.air().contains(x, ground.floor().floorY() + 5, z),
                        "1F ceiling is open in the synthetic atrium");
                assertTrue(two.air().contains(x, upper.floorY(), z),
                        "2F floor is open in the synthetic atrium");
                assertFalse(one.solid().contains(x, ground.floor().floorY() + 5, z));
                assertFalse(two.solid().contains(x, upper.floorY(), z));
            }
        }
        assertTrue(one.air().contains(atrium.x0(), ground.floor().floorY() + 1, atrium.z0()),
                "1F clear air is continuous through the atrium");
        assertTrue(two.air().contains(atrium.x0(), upper.floorY() + 1, atrium.z0()),
                "2F clear air is continuous through the atrium");
        System.out.println("T682 synthetic atrium=" + atrium
                + " (current UpperFloorPlan has no atrium field)");
    }

    @Test
    void perFloorWallColumnsMatchShellPlusUsableCornerPosts() {
        GroundFloorPlan ground = realPlan();
        StairFlight flight = StairFlightPlanner.plan(ground);
        UpperFloorPlan upper = UpperFloorPlanner.plan(ground);

        CsgBuilding one = CsgBuilding.of(ground);
        CsgBuilding two = CsgBuilding.ofUpper(upper);
        for (RectInt run : flight.openingCells().rectangles()) {
            one = one.withSlabOpening(CsgOpening.stairwell(new CsgBox(
                    run.x0(), run.x1(), ground.floor().floorY() + 1,
                    ground.floor().floorY() + 6, run.z0(), run.z1())));
            two = two.withSlabOpening(CsgOpening.stairwell(new CsgBox(
                    run.x0(), run.x1(), upper.floorY(), upper.floorY() + 5,
                    run.z0(), run.z1())));
        }

        DoorPlan doors = DoorPlanner.plan(ground);
        CellSet groundBlocked = doors.doorWallCells().union(doors.doorHeadCells());
        CellSet groundPosts = plannedPosts(ground.floor())
                .difference(ground.floor().floorCells())
                .difference(groundBlocked);
        CellSet expectedGround = ShellBuilder.build(ground).wallCells().union(groundPosts);

        CellSet stairOpen = flight.openingCells()
                .union(flight.centerColumn())
                .union(flight.entryLanding())
                .union(flight.exitLanding());
        CellSet upperPosts = plannedPosts(upper.rooms())
                .difference(upper.rooms().floorCells())
                .difference(stairOpen);
        CellSet stairPosts = ground.floor().rooms().stream()
                .filter(room -> room.id().equals("stair_room"))
                .findFirst()
                .map(RoomPlan::cornerPostCells)
                .orElse(CellSet.of())
                .difference(ShellBuilder.buildUpper(upper).floorCells())
                .difference(stairOpen);
        CellSet expectedUpper = ShellBuilder.buildUpper(upper).wallCells()
                .union(upperPosts)
                .union(stairPosts);

        CellSet missingGround = expectedGround.difference(one.wallColumns());
        CellSet extraGround = one.wallColumns().difference(expectedGround);
        CellSet missingUpper = expectedUpper.difference(two.wallColumns());
        CellSet extraUpper = two.wallColumns().difference(expectedUpper);

        assertTrue(missingGround.isEmpty(),
                "no ground wall/corner column may be lost: " + dump(missingGround));
        CellSet productionOnly = missingUpper.intersection(stairPosts);
        assertTrue(missingUpper.difference(stairPosts).isEmpty(),
                "no upper wall/corner column may be lost except lower stair posts: "
                        + dump(missingUpper.difference(stairPosts)));
        assertFalse(one.wallColumns().isEmpty());
        assertFalse(two.wallColumns().isEmpty());

        int openEdges = 0;
        for (RoomPlan room : ground.floor().rooms()) {
            openEdges += room.openRoomIds().size();
        }
        openEdges /= 2;
        for (RoomPlan room : upper.rooms().rooms()) {
            openEdges += room.openRoomIds().size();
        }
        openEdges /= 2;

        System.out.println("T682 walls: ground csg=" + one.wallColumns().size()
                + " expected=" + expectedGround.size() + " missing=" + missingGround.size()
                + " extra=" + extraGround.size()
                + " posts=" + groundPosts.size()
                + " | upper csg=" + two.wallColumns().size()
                + " expected=" + expectedUpper.size() + " missing=" + missingUpper.size()
                + " productionOnly=" + productionOnly.size()
                + " extra=" + extraUpper.size()
                + " posts=" + upperPosts.size() + "/" + stairPosts.size()
                + " | openEdges=" + openEdges);
    }

    @Test
    void singlePassIntentsForBothFloorsAndCliffAir() {
        GroundFloorPlan ground = realPlan();
        StairFlight flight = StairFlightPlanner.plan(ground);
        UpperFloorPlan upper = UpperFloorPlanner.plan(ground);
        CellSet.Cell firstOpening = flight.openingCells().iterator().next();
        CsgBuilding one = CsgBuilding.of(ground).withSlabOpening(
                CsgOpening.stairwell(new CsgBox(
                        firstOpening.x(), firstOpening.x() + 1,
                        ground.floor().floorY() + 1, ground.floor().floorY() + 6,
                        firstOpening.z(), firstOpening.z() + 1)));
        CsgBuilding two = CsgBuilding.ofUpper(upper);

        for (CsgBuilding building : List.of(one, two)) {
            List<BlockIntent> intents = CsgBlockIntents.write(
                    building, BlockSpec.of("minecraft:stone_bricks"),
                    BlockSpec.of("minecraft:oak_planks"),
                    BlockSpec.of("minecraft:oak_planks"));
            Set<LocalPos> seen = new HashSet<>();
            for (BlockIntent intent : intents) {
                assertTrue(seen.add(intent.pos()), "position appears once: " + intent.pos());
                if (intent.state() == BlockSpec.AIR) {
                    assertFalse(building.solid().contains(
                            intent.pos().right(), intent.pos().y() + building.floorY(),
                            intent.pos().forward()), "air never overlaps solid");
                } else {
                    assertTrue(building.solid().contains(
                            intent.pos().right(), intent.pos().y() + building.floorY(),
                            intent.pos().forward()), "solid intent belongs to solid");
                }
            }
            assertEquals(building.solid().size() + building.air().size(), intents.size(),
                    "every final cell is written exactly once");
            System.out.println("T682 intents: floorY=" + building.floorY()
                    + " intents=" + intents.size() + " solid=" + building.solid().size()
                    + " air=" + building.air().size());
        }

        CellSet terrain = CellSet.of(new RectInt(0, 5, 0, 5), new RectInt(6, 9, 6, 9));
        RectInt room = new RectInt(1, 4, 1, 4);
        FloorPlan floor = new FloorPlan(0, FLOOR_Y,
                CellSet.of(new RectInt(-4, 8, -4, 8)),
                List.of(new RoomPlan("living", new RoomSpec(RoomType.LIVING, 1, 1), true,
                        CellSet.of(room), CellSet.of(), Set.of())),
                CellSet.of());
        CsgBuilding building = CsgBuilding.of(floor);
        int covered = 0;
        int untouched = 0;
        for (CellSet.Cell cell : terrain) {
            if (room.contains(cell.x(), cell.z())) {
                covered++;
                assertTrue(building.air().contains(cell.x(), FLOOR_Y + 1, cell.z()),
                        "interior terrain becomes net air at " + cell);
                assertFalse(building.solid().contains(cell.x(), FLOOR_Y + 1, cell.z()));
            } else if (!building.solidXZ().contains(cell.x(), cell.z())) {
                untouched++;
                assertFalse(building.solid().contains(cell.x(), FLOOR_Y, cell.z()),
                        "terrain outside the building union is not written at " + cell);
                assertFalse(building.air().contains(cell.x(), FLOOR_Y + 1, cell.z()),
                        "terrain air outside the building union is not written at " + cell);
            }
        }
        assertTrue(covered > 0, "the terrain sample must include net air");
        assertTrue(untouched > 0, "the terrain sample must include cells outside the house");
        assertFalse(building.solid().contains(7, FLOOR_Y, 7),
                "terrain outside the building union is not written");
        assertFalse(building.air().contains(7, FLOOR_Y + 1, 7));
        assertFalse(building.solidXZ().contains(7, 7), "outside terrain stays outside");
        System.out.println("T682 cliff: interior terrain covered=" + covered
                + " outside untouched=" + untouched
                + " solidXZ=" + building.solidXZ().size());
    }

    private static RoomPlan room(FloorPlan plan, String id) {
        return plan.rooms().stream().filter(room -> room.id().equals(id)).findFirst().orElseThrow();
    }

    private static CsgRoomSolid csgRoom(CsgBuilding building, String id) {
        return building.rooms().stream()
                .filter(room -> room.roomId().equals(id))
                .findFirst()
                .orElseThrow();
    }

    private static CellSet plannedPosts(FloorPlan floor) {
        CellSet posts = CellSet.of();
        for (RoomPlan room : floor.rooms()) {
            posts = posts.union(room.cornerPostCells());
        }
        return posts;
    }

    private static RectInt firstTwoByTwo(CellSet cells) {
        for (CellSet.Cell cell : cells) {
            RectInt candidate = new RectInt(cell.x(), cell.x() + 2, cell.z(), cell.z() + 2);
            if (cells.contains(cell.x() + 1, cell.z())
                    && cells.contains(cell.x(), cell.z() + 1)
                    && cells.contains(cell.x() + 1, cell.z() + 1)) {
                return candidate;
            }
        }
        return null;
    }

    private static String dump(CellSet cells) {
        StringBuilder out = new StringBuilder();
        for (CellSet.Cell cell : cells) {
            out.append('(').append(cell.x()).append(',').append(cell.z()).append(')');
        }
        return out.toString();
    }

    private static GroundFloorPlan realPlan() {
        List<RoomRequest> required = new ArrayList<>();
        for (RoomType type : List.of(
                RoomType.LIVING, RoomType.KITCHEN, RoomType.BATHROOM, RoomType.BEDROOM)) {
            required.add(request(type));
        }
        RoomProgram program = new RoomProgram(2, HouseSize.SMALL, required, List.of());
        return GroundFloorPlanner.plan(
                SEED,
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
}