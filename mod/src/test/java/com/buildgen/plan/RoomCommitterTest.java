package com.buildgen.plan;

import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Transaction contract of the room committer: a new room may take clear cells
 * from an older room, the older room keeps its own (possibly L- or T-shaped)
 * outline, the band between the two rooms becomes a one-cell wall, and the wall
 * complement {@code structural - floor} always holds.
 */
class RoomCommitterTest {
    private static final CellSet EMPTY = CellSet.builder().build();

    @Test
    void committedRoomWritesItsOuterCorners() {
        FloorPlan base = emptyFloor(new RectInt(-3, 13, -3, 13));
        RoomPlan living = room("living", RoomType.LIVING, 5, 4, new RectInt(0, 5, 0, 4));

        CommitResult result = RoomCommitter.tryCommit(
                base, living, new BoundaryEdge(2, 0, Side.NORTH),
                new RoomCommitter.Limits(1, 1000, 1, 100, 0));

        assertTrue(result.accepted(), result.detail());
        RoomPlan committed = result.plan().roomById("living").orElseThrow();
        assertEquals(Set.of("-1,-1", "5,-1", "-1,4", "5,4"), coords(committed.cornerPostCells()));
        assertTrue(java.util.Collections.disjoint(coords(committed.cornerPostCells()),
                coords(committed.cells())), "corner posts must not occupy indoor floor");
    }

    private static Set<String> coords(CellSet cells) {
        Set<String> keys = new java.util.HashSet<>();
        for (CellSet.Cell cell : cells) {
            keys.add(cell.x() + "," + cell.z());
        }
        return keys;
    }

    @Test
    void firstRoomWithEntranceAnchorIsAccepted() {
        FloorPlan base = emptyFloor(new RectInt(0, 10, 0, 10));
        RoomPlan entry = room("entry", RoomType.ENTRY_HALL, 3, 3, new RectInt(2, 5, 2, 5));

        CommitResult result = RoomCommitter.tryCommit(
                base, entry, new BoundaryEdge(3, 4, Side.SOUTH));

        assertTrue(result.accepted());
        assertEquals(CommitFailure.NONE, result.failure());
        assertEquals(1, result.plan().rooms().size());
        assertSame(entry, result.plan().roomById("entry").orElseThrow());
        assertEquals(0, base.rooms().size());
        assertEquals(9, result.plan().floorCells().size());
        assertEquals(21, result.plan().structuralCells().size());
        assertEquals(12, result.plan().wallCells().size());
        assertTrue(result.blockingCells().isEmpty());
    }

    @Test
    void firstRoomWithoutAValidEntranceAnchorIsRejected() {
        FloorPlan base = emptyFloor(new RectInt(0, 10, 0, 10));
        RoomPlan entry = room("entry", RoomType.ENTRY_HALL, 3, 3, new RectInt(2, 5, 2, 5));

        CommitResult noAnchor = RoomCommitter.tryCommit(base, entry, null);
        assertFalse(noAnchor.accepted());
        assertEquals(CommitFailure.ENTRANCE_ANCHOR_INVALID, noAnchor.failure());
        assertSame(base, noAnchor.plan());

        CommitResult insideAnchor = RoomCommitter.tryCommit(
                base, entry, new BoundaryEdge(3, 4, Side.NORTH));
        assertFalse(insideAnchor.accepted());
        assertEquals(CommitFailure.ENTRANCE_ANCHOR_INVALID, insideAnchor.failure());
        assertSame(base, insideAnchor.plan());
    }

    @Test
    void candidateBitingAnOlderRoomIsAcceptedWithComplement() {
        RoomPlan living = room("living", RoomType.LIVING, 3, 3, new RectInt(2, 7, 2, 7));
        FloorPlan base = floorWith(new RectInt(0, 12, 0, 12), living);
        RoomPlan storage = room("storage", RoomType.STORAGE, 3, 3, new RectInt(5, 8, 5, 8));

        CommitResult result = RoomCommitter.tryCommit(
                base, storage, null, new RoomCommitter.Limits(9, 24, 3, 100, 1));

        assertTrue(result.accepted());
        RoomPlan livingAfter = result.plan().roomById("living").orElseThrow();
        RoomPlan storageAfter = result.plan().roomById("storage").orElseThrow();
        assertEquals(25, living.area());
        assertEquals(16, livingAfter.area());
        assertEquals(9, storageAfter.area());
        assertTrue(livingAfter.cells().isConnected());
        assertFalse(isRectangular(livingAfter.cells()),
                "the old room must keep its real L outline, not a bounding box");
        assertEquals(result.plan().structuralCells().difference(result.plan().floorCells()),
                result.plan().wallCells());
        // Every lost living cell is either the new floor or a wall cell.
        CellSet lost = living.cells().difference(livingAfter.cells());
        assertEquals(lost.size(), 9);
        assertTrue(lost.difference(result.plan().floorCells().union(result.plan().wallCells()))
                .isEmpty());
        // The two rooms' clear cells never touch; a one-cell wall is between them.
        assertTrue(ring(storageAfter.cells()).intersection(livingAfter.cells()).isEmpty());
        assertFalse(doorWalls(result.plan(), storageAfter, livingAfter).isEmpty());
    }

    @Test
    void biteThatWouldFallBelowTheVictimMinimumIsRejected() {
        RoomPlan living = room("living", RoomType.LIVING, 3, 3, new RectInt(1, 4, 1, 4));
        FloorPlan base = floorWith(new RectInt(0, 12, 0, 12), living);
        RoomPlan bedroom = room("bed", RoomType.BEDROOM, 4, 4, new RectInt(3, 7, 1, 5));

        CommitResult result = RoomCommitter.tryCommit(
                base, bedroom, null, new RoomCommitter.Limits(16, 36, 4, 100, 1));

        assertFalse(result.accepted());
        assertEquals(CommitFailure.VICTIM_BELOW_MIN, result.failure());
        assertSame(base, result.plan());
        assertFalse(result.blockingCells().isEmpty());
        assertEquals(9, base.roomById("living").orElseThrow().area());
    }

    @Test
    void biteThatWouldDisconnectTheVictimIsRejected() {
        CellSet oldCells = CellSet.of(
                new RectInt(2, 5, 2, 5),
                new RectInt(5, 9, 3, 4),
                new RectInt(9, 12, 2, 5));
        RoomPlan old = roomCells("living", RoomType.LIVING, 2, 2, oldCells);
        FloorPlan base = floorWith(new RectInt(0, 16, 0, 12), old);
        RoomPlan bedroom = room("bed", RoomType.BEDROOM, 4, 2, new RectInt(5, 9, 4, 6));

        CommitResult result = RoomCommitter.tryCommit(
                base, bedroom, null, new RoomCommitter.Limits(8, 36, 2, 100, 1));

        assertFalse(result.accepted());
        assertEquals(CommitFailure.VICTIM_DISCONNECTED, result.failure());
        assertSame(base, result.plan());
        assertFalse(result.blockingCells().isEmpty());
    }

    @Test
    void biteThatExceedsTheVictimLossBudgetIsRejected() {
        RoomPlan living = room("living", RoomType.LIVING, 3, 3, new RectInt(2, 7, 2, 7));
        FloorPlan base = floorWith(new RectInt(0, 12, 0, 12), living);
        RoomPlan storage = room("storage", RoomType.STORAGE, 3, 3, new RectInt(5, 8, 5, 8));

        CommitResult result = RoomCommitter.tryCommit(
                base, storage, null, new RoomCommitter.Limits(9, 24, 3, 25, 1));

        assertFalse(result.accepted());
        assertEquals(CommitFailure.VICTIM_TRIM_LIMIT, result.failure());
        assertSame(base, result.plan());
        assertEquals(25, base.roomById("living").orElseThrow().area());
    }

    @Test
    void candidateWithoutEnvelopeAdjacencyIsRejected() {
        RoomPlan entry = room("entry", RoomType.ENTRY_HALL, 3, 3, new RectInt(1, 4, 1, 4));
        FloorPlan base = floorWith(new RectInt(0, 12, 0, 12), entry);
        RoomPlan candidate = room("living", RoomType.LIVING, 3, 3, new RectInt(8, 11, 8, 11));

        CommitResult result = RoomCommitter.tryCommit(base, candidate, null);

        assertFalse(result.accepted());
        assertEquals(CommitFailure.NO_ENVELOPE_ADJACENCY, result.failure());
        assertSame(base, result.plan());
        assertTrue(result.blockingCells().isEmpty());
    }

    @Test
    void candidateWhoseEnvelopeOnlyTouchesAtCornerHasNoSharedWall() {
        // Leave room for the diagonal corner cut so the test reaches the shared-wall check.
        RoomPlan living = room("living", RoomType.LIVING, 3, 3, new RectInt(1, 5, 1, 5));
        FloorPlan base = floorWith(new RectInt(0, 16, 0, 16), living);
        RoomPlan bedroom = room("bed", RoomType.BEDROOM, 3, 3, new RectInt(5, 8, 5, 8));

        CommitResult result = RoomCommitter.tryCommit(
                base, bedroom, null, new RoomCommitter.Limits(9, 36, 3, 100, 1));

        assertFalse(result.accepted());
        assertEquals(CommitFailure.NO_SHARED_WALL, result.failure());
        assertSame(base, result.plan());
    }

    @Test
    void biteCannotSeparatePreviouslyOpenRooms() {
        var a = room("living", RoomType.LIVING, 2, 2, new RectInt(0, 6, 0, 6));
        var b = new RoomPlan("kitchen", new RoomSpec(RoomType.KITCHEN, 2, 2, true), true,
                CellSet.of(new RectInt(6, 12, 0, 6)), EMPTY, Set.of());
        var floor = new FloorPlan(0, 64, CellSet.of(new RectInt(-3, 15, -3, 10)),
                List.of(a.withOpenRoom(b.id()), b.withOpenRoom(a.id())), EMPTY);
        var cut = room("bed", RoomType.BEDROOM, 2, 2, new RectInt(5, 7, 0, 6));
        var result = RoomCommitter.tryCommit(floor, cut, null);
        assertEquals(CommitFailure.NO_SHARED_WALL, result.failure());
        assertTrue(result.detail().contains("open edge"), result.detail());
        assertSame(floor, result.plan());
    }

    @Test
    void protectedWallCellIsNotCountedAsASharedWall() {
        RoomPlan living = room("living", RoomType.LIVING, 3, 3, new RectInt(1, 4, 1, 4));
        // The only wall between the two rooms is protected.
        FloorPlan base = new FloorPlan(0, 64, CellSet.of(new RectInt(0, 12, 0, 12)),
                List.of(living), CellSet.of(new RectInt(4, 5, 1, 4)));
        RoomPlan bedroom = room("bed", RoomType.BEDROOM, 3, 3, new RectInt(5, 8, 1, 4));

        CommitResult result = RoomCommitter.tryCommit(
                base, bedroom, null, new RoomCommitter.Limits(9, 36, 3, 100, 1));

        assertFalse(result.accepted());
        assertEquals(CommitFailure.NO_SHARED_WALL, result.failure());
        assertSame(base, result.plan());
    }

    @Test
    void candidateWallBandOutsideSiteIsAllowed() {
        FloorPlan base = emptyFloor(new RectInt(0, 5, 0, 5));
        RoomPlan entry = room("entry", RoomType.ENTRY_HALL, 3, 3, new RectInt(0, 3, 0, 3));

        CommitResult result = RoomCommitter.tryCommit(
                base, entry, new BoundaryEdge(2, 1, Side.EAST));

        assertTrue(result.accepted(), () -> result.failure() + ": " + result.detail());
        assertTrue(result.plan().structuralCells().contains(-1, 0));
        assertTrue(result.plan().floorCells().contains(0, 0));
    }

    @Test
    void candidateWithAOneCellAppendageIsRejected() {
        FloorPlan base = emptyFloor(new RectInt(0, 12, 0, 12));
        CellSet cells = CellSet.of(new RectInt(2, 5, 2, 5), new RectInt(5, 6, 3, 4));
        RoomPlan living = roomCells("living", RoomType.LIVING, 2, 2, cells);

        CommitResult result = RoomCommitter.tryCommit(
                base, living, new BoundaryEdge(2, 2, Side.WEST));

        assertFalse(result.accepted());
        assertEquals(CommitFailure.THIN_APPENDAGE, result.failure());
        assertTrue(result.blockingCells().contains(5, 3));
    }

    @Test
    void candidateAreaOutOfRangeIsRejected() {
        FloorPlan base = emptyFloor(new RectInt(0, 14, 0, 14));
        RoomPlan storage = room("storage", RoomType.STORAGE, 3, 3, new RectInt(2, 6, 2, 6));

        CommitResult result = RoomCommitter.tryCommit(
                base, storage, new BoundaryEdge(2, 2, Side.WEST),
                new RoomCommitter.Limits(9, 12, 3, 100, 0));

        assertFalse(result.accepted());
        assertEquals(CommitFailure.CANDIDATE_AREA_OUT_OF_RANGE, result.failure());
    }

    @Test
    void candidateBelowMinSideIsRejected() {
        FloorPlan base = emptyFloor(new RectInt(0, 14, 0, 14));
        RoomPlan storage = room("storage", RoomType.STORAGE, 3, 3, new RectInt(2, 4, 2, 6));

        CommitResult result = RoomCommitter.tryCommit(
                base, storage, new BoundaryEdge(2, 2, Side.WEST),
                new RoomCommitter.Limits(9, 24, 3, 100, 0));

        assertFalse(result.accepted());
        assertEquals(CommitFailure.TOO_SMALL, result.failure());
    }

    @Test
    void duplicateRoomIdIsRejected() {
        RoomPlan living = room("living", RoomType.LIVING, 3, 3, new RectInt(1, 4, 1, 4));
        FloorPlan base = floorWith(new RectInt(0, 12, 0, 12), living);

        CommitResult result = RoomCommitter.tryCommit(
                base, room("living", RoomType.LIVING, 3, 3, new RectInt(5, 8, 1, 4)), null);

        assertFalse(result.accepted());
        assertEquals(CommitFailure.DUPLICATE_ROOM_ID, result.failure());
    }

    @Test
    void emptyCandidateIsRejected() {
        FloorPlan base = emptyFloor(new RectInt(0, 10, 0, 10));
        // RoomPlan refuses empty cells at construction; the committer keeps the
        // guard as defence in depth, but there is no way to build that input.
        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class,
                () -> new RoomPlan(
                        "living", new RoomSpec(RoomType.LIVING, 3, 3), true,
                        EMPTY, EMPTY, Set.of()));
        assertTrue(base.rooms().isEmpty());
    }

    @Test
    void preexistingEnclosedVoidRejectsTheCommit() {
        RoomPlan a = room("a", RoomType.STORAGE, 1, 1, new RectInt(3, 4, 3, 4));
        RoomPlan b = room("b", RoomType.STORAGE, 1, 1, new RectInt(5, 6, 3, 4));
        RoomPlan c = room("c", RoomType.STORAGE, 1, 1, new RectInt(3, 4, 5, 6));
        FloorPlan base = floorWith(new RectInt(0, 10, 0, 10), a, b, c);
        RoomPlan infill = room("infill", RoomType.STORAGE, 2, 2, new RectInt(1, 3, 1, 3));

        CommitResult result = RoomCommitter.tryCommit(
                base, infill, null, new RoomCommitter.Limits(4, 18, 2, 0, 0));

        assertFalse(result.accepted());
        assertEquals(CommitFailure.ENCLOSED_VOID, result.failure());
        assertTrue(result.blockingCells().contains(4, 4));
    }

    @Test
    void openConcavityIsNotReportedAsEnclosedVoid() {
        RoomPlan a = room("a", RoomType.STORAGE, 1, 1, new RectInt(3, 4, 3, 4));
        RoomPlan b = room("b", RoomType.STORAGE, 1, 1, new RectInt(5, 6, 3, 4));
        FloorPlan base = floorWith(new RectInt(0, 10, 0, 10), a, b);
        RoomPlan infill = room("infill", RoomType.STORAGE, 2, 2, new RectInt(1, 3, 1, 3));

        CommitResult result = RoomCommitter.tryCommit(
                base, infill, null, new RoomCommitter.Limits(4, 18, 2, 0, 0));

        assertTrue(result.accepted());
        assertEquals(3, result.plan().rooms().size());
        assertTrue(result.plan().roomById("infill").isPresent());
    }

    private static boolean isRectangular(CellSet cells) {
        RectInt bounds = cells.bounds().orElseThrow();
        return cells.size() == bounds.width() * bounds.height();
    }

    private static CellSet ring(CellSet cells) {
        CellSet.Builder builder = CellSet.builder();
        for (CellSet.Cell cell : cells) {
            for (Side side : Side.values()) {
                builder.add(new RectInt(cell.x() + side.dx(), cell.x() + side.dx() + 1,
                        cell.z() + side.dz(), cell.z() + side.dz() + 1));
            }
        }
        return builder.build().difference(cells);
    }

    private static List<CellSet.Cell> doorWalls(FloorPlan floor, RoomPlan a, RoomPlan b) {
        List<CellSet.Cell> result = new java.util.ArrayList<>();
        for (CellSet.Cell cell : a.cells()) {
            for (Side side : Side.values()) {
                int x = cell.x() + side.dx();
                int z = cell.z() + side.dz();
                if (!floor.wallCells().contains(x, z) || floor.protectedCells().contains(x, z)) {
                    continue;
                }
                if (!b.cells().contains(x + side.dx(), z + side.dz())) {
                    continue;
                }
                int owners = 0;
                for (Side otherSide : Side.values()) {
                    if (floor.floorCells().contains(
                            x + otherSide.dx(), z + otherSide.dz())) {
                        owners++;
                    }
                }
                if (owners == 2) {
                    result.add(new CellSet.Cell(x, z));
                }
            }
        }
        return result;
    }

    private static FloorPlan emptyFloor(RectInt site) {
        return new FloorPlan(0, 64, CellSet.of(site), List.of(), EMPTY);
    }

    private static FloorPlan floorWith(RectInt site, RoomPlan... rooms) {
        return new FloorPlan(0, 64, CellSet.of(site), List.of(rooms), EMPTY);
    }

    private static RoomPlan room(
            String id, RoomType type, int minWidth, int minHeight, RectInt cells) {
        return roomCells(id, type, minWidth, minHeight, CellSet.of(cells));
    }

    private static RoomPlan roomCells(
            String id, RoomType type, int minWidth, int minHeight, CellSet cells) {
        return new RoomPlan(id, new RoomSpec(type, minWidth, minHeight), true,
                cells, EMPTY, Set.of());
    }
}
