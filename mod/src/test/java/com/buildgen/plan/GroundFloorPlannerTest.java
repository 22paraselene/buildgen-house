package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.LayoutConfig;
import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class GroundFloorPlannerTest {
    private static final Set<RoomType> PUBLIC = EnumSet.of(
            RoomType.LIVING, RoomType.KITCHEN, RoomType.DINING);

    @Test
    void officialRoomRulesAcceptanceRunsFromPlannerSuite() {
        RoomRulesTest.assertOfficialBuildingsGenerate();
    }

    @Test
    void entryExtensionDoesNotCrossOccupiedCenterOrClosedSides() {
        var approach=entryCells(0,1,0,1);
        var foundation=entryCells(4,5,1,2);
        var projection=entryCells(1,5,1,2);
        var opening=entryCells(-2,-1,0,1);
        var landing=entryCells(-1,0,0,1);
        assertEquals(entryCells(0,6,0,1),BuildingSite.extendApproach(approach,foundation,projection,opening,
                landing,65,Direction.EAST,Map.of()));
        var left=new GridPos(0,65,-1);
        var right=new GridPos(0,65,1);
        var closed=Map.of(left,entryObstruction(left),right,entryObstruction(right));
        for (int y=65;y<=66;y++) {
            var pos=new GridPos(2,y,0);
            var occupied=new java.util.HashMap<>(closed);
            occupied.put(pos,entryObstruction(pos));
            assertEquals(approach,BuildingSite.extendApproach(approach,foundation,projection,opening,
                    landing,65,Direction.EAST,occupied));
        }
        assertEquals(approach,BuildingSite.extendApproach(approach,foundation.union(entryCells(2,3,0,1)),
                projection,opening,landing,65,Direction.EAST,closed));
    }

    @Test
    void entryExtensionCanWalkBesideButNotThroughAColumn() {
        var approach=entryCells(0,1,0,1);
        var post=new GridPos(1,65,0);
        var footings=entryCells(1,2,0,1).union(entryCells(4,5,1,2));
        var projection=footings.union(entryCells(1,5,-1,2));
        var route=BuildingSite.extendApproach(approach,footings,projection,entryCells(-2,-1,0,1),
                entryCells(-1,0,0,1),65,Direction.EAST,Map.of(post,entryObstruction(post)));
        assertEquals(approach.union(entryCells(0,6,-1,0)),route);
        assertTrue(route.intersection(footings).isEmpty());
        assertTrue(route.isConnected());
    }

    @Test
    void entryExtensionKeepsAnAlreadyUsableExit() {
        var approach=entryCells(0,1,0,1);
        assertEquals(approach,BuildingSite.extendApproach(approach,CellSet.of(),entryCells(-4,-1,-1,2),
                entryCells(-2,-1,0,1),entryCells(-1,0,0,1),65,Direction.EAST,Map.of()));
    }

    private static WorldIntent entryObstruction(GridPos p) {
        return new WorldIntent(p,BlockSpec.of("minecraft:stone"),"test-obstruction",1);
    }

    private static CellSet entryCells(int x0,int x1,int z0,int z1) {
        return CellSet.of(new RectInt(x0,x1,z0,z1));
    }

    @Test
    void floorGeometryIsIndependentOfAccessOrderAndRoomReplacement() {
        CellSet empty = CellSet.of();
        RoomPlan living = new RoomPlan("living", new RoomSpec(RoomType.LIVING, 2, 2), true,
                CellSet.of(new RectInt(-2, 1, -1, 2)), empty, Set.of());
        RoomPlan bedroom = new RoomPlan("bedroom", new RoomSpec(RoomType.BEDROOM, 2, 2), true,
                CellSet.of(new RectInt(2, 5, -1, 2)), empty, Set.of());
        FloorPlan original = new FloorPlan(0, 64, CellSet.of(new RectInt(-4, 7, -4, 5)),
                List.of(living, bedroom), empty);

        CellSet originalClear = living.cells().union(bedroom.cells());
        CellSet originalStructure = living.envelopeCells().union(bedroom.envelopeCells());
        assertEquals(originalStructure.difference(originalClear), original.wallCells());
        assertEquals(originalStructure, original.structuralCells());
        assertEquals(originalClear, original.floorCells());

        RoomPlan grown = living.withCells(living.cells().union(CellSet.of(new RectInt(-2, 0, 2, 3))));
        FloorPlan replaced = original.replaceRoom(grown);
        CellSet replacedClear = grown.cells().union(bedroom.cells());
        CellSet replacedStructure = grown.envelopeCells().union(bedroom.envelopeCells());
        assertEquals(replacedClear, replaced.floorCells());
        assertEquals(replacedStructure, replaced.structuralCells());
        assertEquals(replacedStructure.difference(replacedClear), replaced.wallCells());

        assertEquals(originalClear, original.floorCells());
        assertEquals(originalStructure, original.structuralCells());
        assertEquals(originalStructure.difference(originalClear), original.wallCells());
    }

    @Test
    void stairRoomIsSeparateAndOpenToTheLivingRoom() {
        GroundFloorPlan plan = TestPlans.straight(12L, 5);
        assertEquals(2, plan.effectiveFloors());
        StairReservation stair = plan.stair().orElseThrow();
        RoomPlan living = plan.floor().roomById(stair.hostRoomId()).orElseThrow();
        RoomPlan stairRoom = plan.floor().roomById("stair_room").orElseThrow();
        assertEquals("living", living.id());
        assertTrue(stair.cells().difference(stairRoom.cells()).isEmpty(),
                "the stair sub-region lies inside the stair room clear cells");
        assertTrue(stairRoom.cells().intersection(living.cells()).isEmpty(),
                "the stair room keeps its own clear cells beside living");
        assertTrue(living.openRoomIds().contains(stairRoom.id())
                        && stairRoom.openRoomIds().contains(living.id()),
                "the two rooms declare the wall-free open edge on both sides");
        int shared = 0;
        for (CellSet.Cell cell : stairRoom.cells()) {
            for (Side side : Side.values()) {
                int x = cell.x() + side.dx();
                int z = cell.z() + side.dz();
                if (living.cells().contains(x, z)) {
                    shared++;
                    assertTrue(plan.floor().floorCells().contains(x, z),
                            "the open edge carries no wall between the rooms");
                }
            }
        }
        assertTrue(shared > 0, "the stair room must touch the living room");

        // No interior wall or door between the stair and its host: the entry
        // edge and the cell behind it are both living floor.
        BoundaryEdge entry = stair.entryDoorEdge();
        assertTrue(plan.floor().floorCells().contains(entry.x(), entry.z()));
        assertTrue(plan.floor().floorCells().contains(
                entry.x() + entry.side().dx(), entry.z() + entry.side().dz()));
        BoundaryEdge upper = stair.upperDoorEdge();
        assertTrue(plan.floor().floorCells().contains(upper.x(), upper.z()));
        assertTrue(plan.floor().structuralCells().contains(
                        upper.x() + upper.side().dx(), upper.z() + upper.side().dz()),
                "the upper stair edge opens onto a ground structural cell");

        assertEquals(stair.entryDoorEdge().side(), stair.upperDoorEdge().side(),
                "both stair edges sit on the same long side");
    }

    @Test
    void entranceDoorSitsOnALivingFrontWallWithAtLeastThreeCells() {
        for (long seed : new long[] {0L, 3L, 4L, 12L}) {
            GroundFloorPlan plan = TestPlans.straight(seed, 5);
            BoundaryEdge anchor = plan.entranceAnchor();
            assertEquals(Side.NORTH, anchor.side());
            CellSet walls = plan.floor().wallCells();
            RoomPlan living = plan.floor().roomById("living").orElseThrow();
            assertTrue(living.cells().contains(anchor.x(), 0),
                    "seed " + seed + ": the door must open into the living room");
            assertTrue(walls.contains(anchor.x(), -1),
                    "seed " + seed + ": the door must sit on a living front wall cell");
            int runStart = anchor.x();
            while (walls.contains(runStart - 1, -1)
                    && living.cells().contains(runStart - 1, 0)) {
                runStart--;
            }
            int runEnd = anchor.x();
            while (walls.contains(runEnd + 1, -1)
                    && living.cells().contains(runEnd + 1, 0)) {
                runEnd++;
            }
            assertTrue(runEnd - runStart + 1 >= 3,
                    "seed " + seed + ": the entrance front wall keeps at least three cells");

            RectInt landing = plan.entryLanding().bounds().orElseThrow();
            assertEquals(-3, landing.z0());
            assertEquals(-1, landing.z1());
            assertTrue(plan.floor().structuralCells().intersection(plan.entryLanding()).isEmpty(),
                    "seed " + seed + ": the porch must stay outside the building");
            assertTrue(plan.entryLanding().difference(plan.floor().allowedFootprint()).isEmpty(),
                    "seed " + seed + ": the porch must stay inside the site");
        }
    }

    @Test
    void entryDoorIsFixedBeforeTheOtherRoomsGrow() {
        for (long seed : new long[] {2L, 12L, 24L}) {
            GroundFloorPlan plan = TestPlans.straight(seed, 5);
            BoundaryEdge anchor = plan.entranceAnchor();
            RoomPlan living = plan.floor().roomById("living").orElseThrow();
            assertTrue(living.cells().contains(anchor.x(), anchor.z()),
                    "seed " + seed + ": the door opens into the living room");
            int wallZ = anchor.z() + anchor.side().dz();
            for (int dx = -1; dx <= 1; dx++) {
                int wx = anchor.x() + dx;
                assertTrue(plan.floor().wallCells().contains(wx, wallZ),
                        "seed " + seed + ": wall cell " + wx + "," + wallZ + " must stay a wall");
                assertFalse(plan.floor().floorCells().contains(wx, wallZ),
                        "seed " + seed + ": wall cell " + wx + "," + wallZ + " must stay out of the floor");
                for (RoomPlan room : plan.floor().rooms()) {
                    assertFalse(room.cells().contains(wx, wallZ),
                            "seed " + seed + ": room " + room.id() + " covers wall cell " + wx + "," + wallZ);
                }
            }
            assertTrue(plan.floor().protectedCells().contains(anchor.x(), wallZ),
                    "seed " + seed + ": the door wall is reserved");
            assertTrue(plan.floor().structuralCells().intersection(plan.entryLanding()).isEmpty(),
                    "seed " + seed + ": the porch stays outside the building");
            assertFalse(plan.entryLanding().contains(anchor.x(), wallZ),
                    "seed " + seed + ": the porch never covers the door wall cell");
            assertTrue(plan.entryLanding().contains(
                            anchor.x(), anchor.z() + 2 * anchor.side().dz()),
                    "seed " + seed + ": the porch reaches two cells out from the door");

            DoorPlan doors = DoorPlanner.plan(plan);
            assertEquals(new GridPos(anchor.x(), plan.floor().floorY(), wallZ), doors.entryWallCell(),
                    "seed " + seed + ": the door graph reuses the reserved wall cell");
            long entries = doors.doors().stream()
                    .filter(door -> door.kind() == DoorKind.ENTRY)
                    .count();
            assertEquals(1, entries, "seed " + seed + ": exactly one entry door");
            assertTrue(doors.reachableRoomIds().contains("living"),
                    "seed " + seed + ": the entry door is passable");
        }
    }

    @Test
    void treadCountDrivesRoomLengthAndRise() {
        for (int treads : List.of(5)) {
            GroundFloorPlan plan = TestPlans.straight(12L, treads);
            StairReservation stair = plan.stair().orElseThrow();
            assertEquals(treads, stair.treadCount());
            assertEquals(treads, StairFlightPlanner.floorRise(stair));

            RectInt bounds = stair.cells().bounds().orElseThrow();
            boolean horizontal = bounds.width() > bounds.height();
            assertEquals(treads + 4, horizontal ? bounds.width() : bounds.height(),
                    "a straight stair room carries two standing cells at each end");
            assertEquals(2, horizontal ? bounds.height() : bounds.width());

            StairFlight flight = StairFlightPlanner.plan(plan);
            assertEquals(4, flight.clearHeight(),
                    "a five-row storey leaves four clear rows for the straight flight");
            assertEquals(4, flight.entryLanding().size(),
                    "the entry landing is two cells deep across the full width");
            assertEquals(4, flight.exitLanding().size(),
                    "the exit landing is two cells deep across the full width");
            assertEquals(2 * treads, flight.openingCells().size());
        }
    }

    @Test
    void splicedCorridorLivingKeepsConnectedInteriorAndOpenNotches() {
        GroundFloorPlan plan = GroundFloorPlanner.plan(
                7331883452792878147L, TestPlans.program(1), TestPlans.SITE,
                null, null, layout(LayoutConfig.Mode.ORGANIC));
        RoomPlan living = plan.floor().roomById("living").orElseThrow();
        RectInt bounds = living.cells().bounds().orElseThrow();
        assertTrue(living.cells().size() < bounds.width() * bounds.height(),
                "living room must not be its bounding rectangle");
        CellSet notch = CellSet.of(bounds).difference(living.cells());
        assertFalse(notch.isEmpty(), "the bbox corner belongs to another room, not living");
        assertTrue(living.cells().isConnected(), "carving must not split the living room");

        assertTrue(notch.size() > 1,
                "a real L bite removes a connected corner area, not an isolated cell");
        for (CellSet part : notch.components4()) {
            RectInt cut = part.bounds().orElseThrow();
            assertTrue(cut.x0() == bounds.x0() || cut.x1() == bounds.x1()
                    || cut.z0() == bounds.z0() || cut.z1() == bounds.z1(),
                    "each bite must open onto the perimeter: " + cut);
        }
    }

    @Test
    void multipleSeedsGetARealLShapedLivingRoom() {
        for (long seed : new long[] {8L, 27L}) {
            GroundFloorPlan plan = GroundFloorPlanner.plan(
                    seed, RoomProgramPolicy.choose(seed), TestPlans.SITE);
            RoomPlan living = plan.floor().roomById("living").orElseThrow();
            RectInt bounds = living.cells().bounds().orElseThrow();
            CellSet notch = CellSet.of(bounds).difference(living.cells());
            assertFalse(notch.isEmpty(), "seed " + seed + " must have an L notch");
            boolean touchesBoundary = false;
            for (CellSet.Cell cell : notch) {
                touchesBoundary |= cell.x() == bounds.x0() || cell.x() == bounds.x1() - 1
                        || cell.z() == bounds.z0() || cell.z() == bounds.z1() - 1;
            }
            assertTrue(touchesBoundary, "seed " + seed + " notch is open to the boundary");
            assertTrue(living.cells().isConnected(), "seed " + seed + " living stays connected");
            assertTrue(plan.floor().rooms().stream()
                            .filter(room -> !room.id().equals(living.id()))
                            .anyMatch(room -> !room.cells().intersection(notch).isEmpty()),
                    "seed " + seed + " notch must include cells transferred to another room");
        }
    }

    @Test
    void oneFloorProgramHasNoStairRoom() {
        GroundFloorPlan plan = GroundFloorPlanner.plan(
                12L, TestPlans.program(1), TestPlans.SITE);
        assertEquals(1, plan.effectiveFloors());
        assertTrue(plan.stair().isEmpty());
        assertTrue(plan.floor().rooms().stream()
                .noneMatch(room -> room.id().equals("stair_room")));
    }

    @Test
    void alignedLayoutPreservesRectanglesAndDoorAccess() {
        RoomProgram program = TestPlans.program(1);
        GroundFloorPlan plan = GroundFloorPlanner.plan(12L, program, TestPlans.SITE,
                null, null, layout(LayoutConfig.Mode.ALIGNED));

        assertEquals(new RectInt(0, 10, 0, 10), plan.floor().roomById("living").orElseThrow().bounds().orElseThrow());
        assertTrue(plan.corridorCells().isEmpty());
        for (RoomPlan room : plan.floor().rooms()) {
            assertEquals(CellSet.of(room.bounds().orElseThrow()), room.cells(), room.id());
        }
        assertEquals(plan.floor().rooms().size(), DoorPlanner.plan(plan).reachableRoomIds().size());

        GroundFloorPlan implicit = GroundFloorPlanner.plan(12L, program, TestPlans.SITE);
        GroundFloorPlan explicit = GroundFloorPlanner.plan(12L, program, TestPlans.SITE,
                null, null, new LayoutConfig(LayoutConfig.Mode.ORGANIC, null, null, null, null, null, null, null));
        assertEquals(implicit.floor().rooms(), explicit.floor().rooms());
        assertEquals(implicit.entranceAnchor(), explicit.entranceAnchor());
        assertEquals(implicit.corridorCells(), explicit.corridorCells());
    }

    @Test
    void axialLayoutMirrorsThePairAndCentersTheRemainingRoomAndEntry() {
        RoomProgram program = new RoomProgram(1, List.of(
                TestPlans.request(RoomType.LIVING, 11, 14),
                wing(1, 7, 6), wing(0, 5, 5), wing(2, 6, 4)), List.of());
        GroundFloorPlan plan = GroundFloorPlanner.plan(12L, program, TestPlans.SITE,
                null, null, layout(LayoutConfig.Mode.AXIAL));
        RectInt living = plan.floor().roomById("living").orElseThrow().bounds().orElseThrow();
        int axis = living.x0() + living.x1();
        assertEquals(new RectInt(0, 11, 0, 14), living);
        assertEquals(axis - 1, 2 * plan.entranceAnchor().x());

        List<RoomPlan> wings = plan.floor().rooms().stream()
                .filter(room -> room.configRoomId().equals("wing"))
                .sorted(java.util.Comparator.comparingInt(RoomPlan::copyIndex))
                .toList();
        assertEquals(3, wings.size());
        RectInt left = wings.get(0).bounds().orElseThrow();
        RectInt right = wings.get(1).bounds().orElseThrow();
        RectInt middle = wings.get(2).bounds().orElseThrow();
        assertEquals(5, left.width());
        assertEquals(5, left.height());
        assertEquals(new RectInt(axis - left.x1(), axis - left.x0(), left.z0(), left.z1()), right);
        assertTrue(left.x1() <= right.x0());
        assertEquals(6, middle.width());
        assertEquals(1, Math.abs(middle.x0() + middle.x1() - axis));
        for (RoomPlan wing : wings) {
            assertEquals(CellSet.of(wing.bounds().orElseThrow()), wing.cells());
        }
        assertEquals(plan.floor().rooms().size(), DoorPlanner.plan(plan).reachableRoomIds().size());
    }

    @Test
    void axialLayoutReportsAnImpossibleRequiredPair() {
        RoomProgram program = new RoomProgram(1, List.of(TestPlans.request(RoomType.LIVING, 11, 14),
                wing(0, 5, 5), wing(1, 5, 5)), List.of());
        CellSet oneSidedSite = CellSet.of(new RectInt(-1, 22, -5, 15));
        PlanValidationException failure = assertThrows(PlanValidationException.class,
                () -> GroundFloorPlanner.plan(12L, program, oneSidedSite,
                        null, null, layout(LayoutConfig.Mode.AXIAL)));
        assertTrue(failure.getMessage().contains("wing copy 0 and copy 1"));
    }

    @Test
    void axialOptionalCopiesShareThePlacementBudget() {
        RoomSpec spec = new RoomSpec(RoomType.BEDROOM, 2, 2);
        List<RoomRequest> optional = List.of(
                new RoomRequest(RoomType.BEDROOM, spec, 4, 4, false, "guest_wing", 0),
                new RoomRequest(RoomType.BEDROOM, spec, 4, 4, false, "guest_wing", 1));
        RoomRequest living = TestPlans.request(RoomType.LIVING, 11, 18);
        RoomProgram withSpace = new RoomProgram(1, List.of(living), optional);
        GroundFloorPlan included = GroundFloorPlanner.plan(12L, withSpace, TestPlans.BIG_SITE,
                null, null, layout(LayoutConfig.Mode.AXIAL));
        assertEquals(2L, included.floor().rooms().stream().filter(room -> !room.required()).count());

        RoomProgram atCapacity = new RoomProgram(1, List.of(living,
                wing(0, 5, 5), wing(1, 5, 5), wing(2, 5, 5), wing(3, 5, 5)), optional);
        GroundFloorPlan excluded = GroundFloorPlanner.plan(12L, atCapacity, TestPlans.BIG_SITE,
                null, null, layout(LayoutConfig.Mode.AXIAL));
        assertEquals(5, excluded.floor().rooms().size());
        assertTrue(excluded.floor().rooms().stream().allMatch(RoomPlan::required));
    }

    private static LayoutConfig layout(LayoutConfig.Mode mode) {
        return new LayoutConfig(mode, null, List.of(new LayoutConfig.PassRule("corridor", 100)),
                null, null, null, null, null);
    }

    private static RoomRequest wing(int copy, int width, int depth) {
        return new RoomRequest(RoomType.STORAGE, new RoomSpec(RoomType.STORAGE, 2, 2),
                width, depth, true, "wing", copy);
    }

    @Test
    void fixedSeedsProduceStraightAndSpiralStairSubRegions() {
        GroundFloorPlan straight = TestPlans.straight(12L, 5);
        assertEquals(StairKind.STRAIGHT, straight.stair().orElseThrow().kind());

        GroundFloorPlan spiral = TestPlans.spiral(2L);
        StairReservation stair = spiral.stair().orElseThrow();
        assertEquals(StairKind.SPIRAL, stair.kind());
        assertEquals(14, stair.cells().size(),
                "spiral stair room is the eight-cell well ring plus the six-cell landing strip");
        assertEquals(10, stair.treadCount(),
                "ten half treads: eight wind the well and two close the upper slab row");
    }

    @Test
    void entranceCanAnchorAHouseWithALargerRequiredRoom() {
        var program = new RoomProgram(1, List.of(TestPlans.request(RoomType.LIVING, 6, 6),
                TestPlans.request(RoomType.BEDROOM, 9, 8)), List.of());
        var floor = GroundFloorPlanner.plan(1L, program, TestPlans.BIG_SITE);
        RoomPlan living = floor.floor().roomById("living").orElseThrow();
        var bedroom = floor.floor().roomById("bedroom_1").orElseThrow();
        assertTrue(bedroom.area() > living.area());
        assertTrue(living.cells().isConnected());
        assertTrue(DoorPlanner.plan(floor).reachableRoomIds().contains(bedroom.id()));
    }

    @Test
    void sameSeedTwiceGivesTheSameStairRoom() {
        GroundFloorPlan first = TestPlans.straight(12L, 5);
        GroundFloorPlan again = TestPlans.straight(12L, 5);
        assertEquals(first.stair(), again.stair());
        assertEquals(first.floor().structuralCells(), again.floor().structuralCells());
        assertEquals(roomCells(first.floor()), roomCells(again.floor()));
    }

    @Test
    void twoFloorsWithoutAStairRoomAreRejected() {
        GroundFloorPlan oneFloor = GroundFloorPlanner.plan(
                12L, TestPlans.program(1), TestPlans.SITE);
        assertThrows(IllegalArgumentException.class, () -> new GroundFloorPlan(
                oneFloor.floor(),
                TestPlans.program(2),
                2,
                Optional.empty(),
                oneFloor.entryLanding(),
                oneFloor.entranceAnchor(),
                oneFloor.rootSeed(),
                oneFloor.skewSide(),
                oneFloor.corridorCells()));
    }

    @Test
    void requiredRoomsAreAllPresent() {
        GroundFloorPlan plan = TestPlans.straight(12L, 5);
        EnumSet<RoomType> present = EnumSet.noneOf(RoomType.class);
        plan.floor().rooms().forEach(room -> present.add(room.spec().type()));
        for (RoomType type : ListHolder.REQUIRED) {
            assertTrue(present.contains(type), "missing required room type " + type);
        }
    }

    @Test
    void threeFloorProgramKeepsItsRequestedFloors() {
        GroundFloorPlan plan = GroundFloorPlanner.plan(
                12L, TestPlans.program(3), TestPlans.SITE,
                StairKind.STRAIGHT, 5);
        assertEquals(3, plan.effectiveFloors());
    }

    @Test
    void referenceComplementKeepsTrueCellSetsAndARealWallBetweenRooms() {
        GroundFloorPlan plan = TestPlans.straight(12L, 5);
        GroundFloorPlan again = TestPlans.straight(12L, 5);
        assertEquals(roomCells(plan.floor()), roomCells(again.floor()),
                "the same seed must reproduce the same room cell sets");

        assertEquals(
                List.of("living", "stair_room", "kitchen", "bedroom_1", "bathroom"),
                plan.floor().rooms().stream().map(RoomPlan::id).toList(),
                "the stair room is placed at the living edge before the other rooms");

        RoomPlan living = plan.floor().roomById("living").orElseThrow();
        RectInt livingBounds = living.bounds().orElseThrow();

        // A 1-cell wall band must separate every pair of rooms: clear cells of
        // two rooms may never touch.
        List<RoomPlan> rooms = plan.floor().rooms();
        for (int i = 0; i < rooms.size(); i++) {
            for (int j = i + 1; j < rooms.size(); j++) {
                RoomPlan a = rooms.get(i);
                RoomPlan b = rooms.get(j);
                if (a.openRoomIds().contains(b.id()) || b.openRoomIds().contains(a.id())) {
                    continue;
                }
                assertTrue(a.cells().intersection(ring(b.cells())).isEmpty(),
                        a.id() + " touches " + b.id() + " without a wall");
            }
        }

        var shell = ShellBuilder.build(plan);
        for (RoomPlan room : rooms) {
            if (!room.openRoomIds().isEmpty()) {
                // An open room is entered through its wall-free shared edge, so it
                // has no door-capable wall of its own; only the host must exist.
                for (String host : room.openRoomIds()) {
                    assertTrue(rooms.stream().anyMatch(other -> other.id().equals(host)),
                            room.id() + " is open to missing room " + host);
                }
                continue;
            }
            boolean doorWall = shell.walls().values().stream().anyMatch(info ->
                    info.roomIds().size() == 2 && info.roomIds().contains(room.id())
                            && !info.exterior() && !info.entryDoorWall());
            assertTrue(doorWall, room.id() + " has no door-capable wall");
        }

        // The stair shares the living floor: nothing may be marked as a stair
        // door wall, and no wall sits between the stair and another room.
        StairReservation stair = plan.stair().orElseThrow();
        BoundaryEdge entry = stair.entryDoorEdge();
        assertTrue(shell.walls().values().stream()
                        .noneMatch(info -> info.roomIds().size() > 2),
                "the union never produces a three-owner wall");
        assertFalse(shell.wallCells().contains(
                        entry.x() + entry.side().dx(), entry.z() + entry.side().dz()),
                "no wall cell sits right behind the stair entry edge");
        for (RoomPlan other : rooms) {
            if (other.id().equals(stair.hostRoomId()) || other.id().equals("stair_room")) {
                continue;
            }
            assertTrue(other.cells().intersection(stair.cells()).isEmpty(),
                    "another room may not take the stair sub-region");
        }
    }

    @Test
    void entranceOpensIntoTheLivingRoom() {
        GroundFloorPlan plan = TestPlans.straight(12L, 5);
        BuildingShell shell = ShellBuilder.build(plan);

        RoomPlan living = plan.floor().roomById("living").orElseThrow();
        assertEquals(0L, plan.floor().rooms().stream()
                .filter(room -> room.spec().type() == RoomType.ENTRY_HALL)
                .count(), "no separate entry hall room");

        BoundaryEdge anchor = plan.entranceAnchor();
        GridPos entryWall = new GridPos(
                anchor.x() + anchor.side().dx(),
                plan.floor().floorY(),
                anchor.z() + anchor.side().dz());
        WallInfo info = shell.walls().get(entryWall);
        assertNotNull(info);
        assertTrue(info.entryDoorWall());
        assertTrue(info.exterior());
        assertTrue(info.roomIds().contains(living.id()),
                "the entrance wall must touch the living room");

        long sharedRooms = shell.walls().values().stream()
                .filter(wall -> wall.roomIds().size() == 2
                        && wall.roomIds().contains(living.id()))
                .map(wall -> wall.roomIds().stream()
                        .filter(id -> !id.equals(living.id()))
                        .findFirst()
                        .orElse(""))
                .distinct()
                .count();
        RectInt livingBounds = living.bounds().orElseThrow();
        boolean irregular = living.cells().size() < livingBounds.width() * livingBounds.height();
        assertTrue(irregular || sharedRooms >= 2,
                "living must be L-shaped or share a real wall with at least two rooms");
    }

    @Test
    void scannedSeedsKeepTheEntranceInTheLivingRoom() {
        for (int seed = 0; seed < 50; seed++) {
            assertLivingEntry(seed, TestPlans.straight(seed, 5), "straight");
            assertLivingEntry(seed, TestPlans.spiral(seed), "spiral");
        }
    }

    private static void assertLivingEntry(long seed, GroundFloorPlan plan, String label) {
        BuildingShell shell = ShellBuilder.build(plan);
        String context = label + " seed " + seed;
        RoomPlan living = plan.floor().roomById("living")
                .orElseThrow(() -> new AssertionError(context + ": no living room"));
        assertEquals(0L, plan.floor().rooms().stream()
                .filter(room -> room.spec().type() == RoomType.ENTRY_HALL)
                .count(), context + ": no separate entry hall");

        BoundaryEdge anchor = plan.entranceAnchor();
        GridPos entryWall = new GridPos(
                anchor.x() + anchor.side().dx(),
                plan.floor().floorY(),
                anchor.z() + anchor.side().dz());
        WallInfo info = shell.walls().get(entryWall);
        assertNotNull(info, context + ": entry wall is not a wall cell");
        assertTrue(info.entryDoorWall(), context + ": entry wall is not the door wall");
        assertTrue(info.roomIds().contains(living.id()),
                context + ": the entrance wall must touch the living room");
    }

    private static CellSet ring(CellSet cells) {
        CellSet.Builder builder = CellSet.builder();
        for (CellSet.Cell cell : cells) {
            builder.add(new RectInt(cell.x() - 1, cell.x(), cell.z(), cell.z() + 1));
            builder.add(new RectInt(cell.x() + 1, cell.x() + 2, cell.z(), cell.z() + 1));
            builder.add(new RectInt(cell.x(), cell.x() + 1, cell.z() - 1, cell.z()));
            builder.add(new RectInt(cell.x(), cell.x() + 1, cell.z() + 1, cell.z() + 2));
        }
        return builder.build().difference(cells);
    }

    private static void assertDoorWall(FloorPlan floor, BoundaryEdge edge) {
        int x = edge.x() + edge.side().dx();
        int z = edge.z() + edge.side().dz();
        assertTrue(floor.wallCells().contains(x, z), "door wall must be a wall cell");
        assertFalse(floor.floorCells().contains(x, z), "door wall must not be floor");
    }

    private static void assertPublicBehind(FloorPlan floor, String hostRoomId, BoundaryEdge edge) {
        int x = edge.x() + 2 * edge.side().dx();
        int z = edge.z() + 2 * edge.side().dz();
        RoomPlan behind = null;
        for (RoomPlan room : floor.rooms()) {
            if (room.cells().contains(x, z)) {
                behind = room;
                break;
            }
        }
        assertNotNull(behind, "no room clear cell behind the stair door wall");
        assertTrue(PUBLIC.contains(behind.spec().type()),
                "stair door must open from a public room, got " + behind.spec().type());
        assertFalse(behind.id().equals(hostRoomId));
    }

    private static Set<String> roomCells(FloorPlan floor) {
        Set<String> cells = new java.util.TreeSet<>();
        for (RoomPlan room : floor.rooms()) {
            cells.add(room.id() + ":" + room.cells());
        }
        return cells;
    }

    private static boolean frontsLiving(RoomPlan living, CellSet floorCells, int x) {
        return floorCells.contains(x, 0) || living.reservedCells().contains(x, 0);
    }

    private static final class ListHolder {
        private static final java.util.List<RoomType> REQUIRED = java.util.List.of(
                RoomType.LIVING,
                RoomType.KITCHEN, RoomType.BATHROOM, RoomType.BEDROOM);
    }
}
