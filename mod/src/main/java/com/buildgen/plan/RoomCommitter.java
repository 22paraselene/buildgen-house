package com.buildgen.plan;

import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.OutlineExtractor;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Transactional room commit for one floor under the clear-space-plus-wall-band
 * model.
 *
 * <p>A room's clear cells {@code R} and its envelope {@code E = R + 1-cell
 * 4-neighbour dilation} are separated on purpose. A candidate room may take
 * clear cells from an older room: those cells move to the candidate and the
 * one-cell band around the candidate is taken from the victim as well, so the
 * victim keeps its own outline (it may become L- or T-shaped) and the cells it
 * loses become either the candidate's floor or the wall complement. No cell is
 * ever inserted into a room's clear set to fake a wall.</p>
 *
 * <p>Because two rooms' clear cells must never touch, every commit re-derives
 * the wall band from the candidate envelope. A wall cell is usable for a door
 * only when the candidate sits on one side and a single remaining room owns
 * the opposite cell; several cells of that same room around the wall are fine,
 * because the door stage keys walls by the set of room ids.</p>
 *
 * <p>The method never mutates its input. A rejected candidate returns the
 * original floor reference and a deterministic failure reason.</p>
 */
public final class RoomCommitter {
    private RoomCommitter() {
    }

    /**
     * Hard bounds for one commit. {@code maxVictimLossPercent} is the largest
     * share of its own cells an older room may lose to the candidate; 0 means
     * the candidate may not touch any older clear cell at all. {@code
     * minSharedWalls} is the number of door-capable wall cells the candidate
     * must share with the remaining rooms.
     */
    public record Limits(
            int minArea,
            int maxArea,
            int minSide,
            int maxVictimLossPercent,
            int minSharedWalls) {

        public Limits {
            if (minArea < 1) {
                throw new IllegalArgumentException("minArea must be >= 1: " + minArea);
            }
            if (maxArea < minArea) {
                throw new IllegalArgumentException(
                        "maxArea must be >= minArea: " + maxArea + " < " + minArea);
            }
            if (minSide < 1) {
                throw new IllegalArgumentException("minSide must be >= 1: " + minSide);
            }
            if (maxVictimLossPercent < 0 || maxVictimLossPercent > 100) {
                throw new IllegalArgumentException(
                        "maxVictimLossPercent must be 0..100: " + maxVictimLossPercent);
            }
            if (minSharedWalls < 0) {
                throw new IllegalArgumentException(
                        "minSharedWalls must be >= 0: " + minSharedWalls);
            }
        }

        /** Default bounds for a room that only has to satisfy its own spec. */
        public static Limits of(RoomSpec spec) {
            Objects.requireNonNull(spec, "spec");
            return new Limits(
                    spec.minWidth() * spec.minHeight(),
                    Integer.MAX_VALUE,
                    Math.min(spec.minWidth(), spec.minHeight()),
                    100,
                    1);
        }
    }

    public static CommitResult tryCommit(
            FloorPlan floor,
            RoomPlan candidate,
            BoundaryEdge entranceAnchorOrNull) {
        Objects.requireNonNull(candidate, "candidate");
        return tryCommit(floor, candidate, entranceAnchorOrNull, Limits.of(candidate.spec()));
    }

    public static CommitResult tryCommit(
            FloorPlan floor,
            RoomPlan candidate,
            BoundaryEdge entranceAnchorOrNull,
            Limits limits) {
        Objects.requireNonNull(floor, "floor");
        Objects.requireNonNull(limits, "limits");
        if (candidate == null || candidate.cells().isEmpty()) {
            return reject(floor, CommitFailure.CANDIDATE_EMPTY, "candidate is empty", empty());
        }
        for (RoomPlan room : floor.rooms()) {
            if (room.id().equals(candidate.id())) {
                return reject(floor, CommitFailure.DUPLICATE_ROOM_ID,
                        "room id already exists: " + candidate.id(), empty());
            }
        }
        if (!candidate.cells().isConnected()) {
            return reject(floor, CommitFailure.CANDIDATE_DISCONNECTED,
                    "candidate cells are not 4-neighbour connected", candidate.cells());
        }

        CellSet outside = candidate.cells().difference(floor.allowedFootprint());
        if (!outside.isEmpty()) {
            return reject(floor, CommitFailure.OUTSIDE_FOOTPRINT,
                    "candidate clear cells leave allowedFootprint", outside);
        }

        CellSet envelope = candidate.envelopeCells();
        if (!floor.rooms().isEmpty()
                && envelope.intersection(unionEnvelopes(floor.rooms())).isEmpty()) {
            return reject(floor, CommitFailure.NO_ENVELOPE_ADJACENCY,
                    "candidate wall envelope does not touch any other room's envelope", empty());
        }
        CellSet protectedHit = candidate.cells().intersection(floor.protectedCells());
        if (!protectedHit.isEmpty()) {
            return reject(floor, CommitFailure.PROTECTED_OVERLAP,
                    "candidate clear cells hit protected cells", protectedHit);
        }

        RectInt candidateBounds = candidate.cells().bounds().orElseThrow();
        if (candidate.cells().size() < limits.minArea()
                || candidateBounds.width() < limits.minSide()
                || candidateBounds.height() < limits.minSide()) {
            return reject(floor, CommitFailure.TOO_SMALL,
                    "candidate is below min area " + limits.minArea()
                            + " or min side " + limits.minSide(),
                    candidate.cells());
        }
        if (candidate.cells().size() > limits.maxArea()) {
            return reject(floor, CommitFailure.CANDIDATE_AREA_OUT_OF_RANGE,
                    "candidate area " + candidate.cells().size()
                            + " exceeds max " + limits.maxArea(),
                    candidate.cells());
        }

        CellSet thin = thinCells(candidate.cells());
        if (!thin.isEmpty()) {
            return reject(floor, CommitFailure.THIN_APPENDAGE,
                    "candidate has cells with fewer than two room neighbours", thin);
        }

        if (floor.rooms().isEmpty()) {
            if (!isValidEntranceAnchor(candidate.cells(), entranceAnchorOrNull,
                    floor.allowedFootprint())) {
                return reject(floor, CommitFailure.ENTRANCE_ANCHOR_INVALID,
                        "first room needs a boundary entrance edge with an outside neighbour "
                                + "inside the site",
                        empty());
            }
        }

        CellSet band = ring(candidate.cells());
        CellSet cornerBand = cornerRing(candidate.cells(), band);
        Set<String> openIds = new java.util.LinkedHashSet<>(candidate.openRoomIds());
        if (candidate.spec().type().publicSpace()) {
            for (RoomPlan existing : floor.rooms()) {
                if (existing.spec().type().publicSpace()
                        && FloorPlan.sharesEdge(candidate.cells(), existing.cells())) {
                    openIds.add(existing.id());
                }
            }
        }
        Map<String, RoomPlan> trimmed = new LinkedHashMap<>();
        long totalFloorBefore = floor.floorCells().size();
        for (RoomPlan room : floor.rooms()) {
            CellSet taken = candidate.cells().intersection(room.cells());
            if (openIds.contains(room.id())) {
                // An open neighbour shares an edge with no wall band, so the
                // candidate's own ring may touch it. It must not take cells.
                if (!taken.isEmpty()) {
                    return reject(floor, CommitFailure.VICTIM_RESERVED_LOST,
                            "open neighbour " + room.id() + " loses clear cells", taken);
                }
                continue;
            }
            CellSet bandLost = band.intersection(room.cells());
            CellSet lost = taken.union(bandLost);
            CellSet cornerLost = cornerBand.intersection(room.cells()).difference(lost);
            if (!cornerLost.isEmpty() && room.cells().size() >= 4
                    && (long) (lost.size() + cornerLost.size()) * 100L
                            <= (long) room.cells().size() * 75L) {
                lost = lost.union(cornerLost);
            }
            if (lost.isEmpty()) {
                continue;
            }
            CellSet reservedLost = lost.intersection(room.reservedCells());
            if (!reservedLost.isEmpty()) {
                return reject(floor, CommitFailure.VICTIM_RESERVED_LOST,
                        "room " + room.id() + " loses reserved cells", reservedLost);
            }
            if ((long) lost.size() * 100L
                    > (long) room.cells().size() * limits.maxVictimLossPercent()) {
                return reject(floor, CommitFailure.VICTIM_TRIM_LIMIT,
                        "room " + room.id() + " would lose " + lost.size()
                                + " of " + room.cells().size() + " cells",
                        lost);
            }
            CellSet remaining = room.cells().difference(lost);
            if (remaining.isEmpty()) {
                return reject(floor, CommitFailure.VICTIM_BELOW_MIN,
                        "room " + room.id() + " is removed by the candidate envelope", lost);
            }
            RoomSpec roomSpec = room.spec();
            RectInt remainingBounds = remaining.bounds().orElseThrow();
            // The planned living rectangle is also its specification minimum;
            // a real edge bite would always fail that bound. The existing plan
            // contract allows a bite to remove at most one quarter, so the
            // anchor room uses the same floor while other rooms keep their spec.
            // The upper storey copies the ground living room into "upper_living";
            // it is the same open anchor room and needs the same one-quarter bite
            // allowance, otherwise no bedroom can share its outline.
            boolean anchorLiving = "living".equals(room.id()) || "upper_living".equals(room.id());
            long roomMinimumArea = anchorLiving
                    ? (long) roomSpec.minWidth() * roomSpec.minHeight() * 3L / 4L
                    : (long) roomSpec.minWidth() * roomSpec.minHeight();
            int minimumWidth = anchorLiving
                    ? Math.max(2, roomSpec.minWidth() * 3 / 4)
                    : roomSpec.minWidth();
            int minimumHeight = anchorLiving
                    ? Math.max(2, roomSpec.minHeight() * 3 / 4)
                    : roomSpec.minHeight();
            if (remaining.size() < roomMinimumArea
                    || remainingBounds.width() < minimumWidth
                    || remainingBounds.height() < minimumHeight) {
                return reject(floor, CommitFailure.VICTIM_BELOW_MIN,
                        "room " + room.id() + " falls below min "
                                + roomSpec.minWidth() + 'x' + roomSpec.minHeight(),
                        lost);
            }
            if (!remaining.isConnected()) {
                return reject(floor, CommitFailure.VICTIM_DISCONNECTED,
                        "room " + room.id() + " becomes disconnected", lost);
            }
            CellSet victimThin = thinCells(remaining);
            if (!victimThin.isEmpty()) {
                return reject(floor, CommitFailure.VICTIM_THIN,
                        "room " + room.id() + " keeps a one-cell appendage", victimThin);
            }
            trimmed.put(room.id(), room.withCells(remaining));
        }

        List<RoomPlan> nextRooms = new ArrayList<>(floor.rooms().size() + 1);
        for (RoomPlan room : floor.rooms()) {
            RoomPlan next = trimmed.getOrDefault(room.id(), room);
            if (openIds.contains(room.id())) {
                // Both sides must declare the open edge; the floor rejects a
                // one-sided declaration.
                next = next.withOpenRoom(candidate.id());
            }
            nextRooms.add(next);
        }
        // The four corner posts of the room rectangle are written at commit time.
        // They stay put when a later commit carves the room; no post is relocated.
        nextRooms.add(candidate.withCornerPostsWritten());

        List<RoomPlan> otherRooms = nextRooms.subList(0, nextRooms.size() - 1);
        if (!openIds.isEmpty()) {
            for (String openId : openIds) {
                RoomPlan openRoom = floor.roomById(openId).orElse(null);
                if (openRoom == null) {
                    return reject(floor, CommitFailure.NO_ENVELOPE_ADJACENCY,
                            "open neighbour " + openId + " does not exist", empty());
                }
                if (band.intersection(openRoom.cells()).isEmpty()) {
                    return reject(floor, CommitFailure.NO_ENVELOPE_ADJACENCY,
                            "open neighbour " + openId + " shares no clear-cell edge", empty());
                }
            }
        }
        int sharedWalls = countDoorWalls(candidate, envelope, otherRooms, floor.protectedCells());
        int neededWalls = openIds.isEmpty() ? limits.minSharedWalls() : 0;
        if (!floor.rooms().isEmpty() && sharedWalls < neededWalls) {
            return reject(floor, CommitFailure.NO_SHARED_WALL,
                    "candidate shares " + sharedWalls + " door-capable wall cells, needs "
                            + limits.minSharedWalls(),
                    empty());
        }

        CellSet postStructural = unionEnvelopes(nextRooms);
        // Wall bands may extend one cell outside the site, so the void scan must
        // use the actual structural extent with a strict one-cell margin.
        RectInt searchBounds = postStructural.bounds().orElseThrow().expand(1);
        CellSet voids = OutlineExtractor.enclosedVoids(postStructural, searchBounds);
        if (!voids.isEmpty()) {
            return reject(floor, CommitFailure.ENCLOSED_VOID,
                    "candidate closes an unreachable void", voids);
        }

        FloorPlan next = new FloorPlan(
                floor.level(), floor.floorY(), floor.allowedFootprint(),
                nextRooms, floor.protectedCells());
        return CommitResult.accepted(next,
                "accepted room " + candidate.id() + " (floor " + totalFloorBefore + " -> "
                        + next.floorCells().size() + " cells)");
    }

    /**
     * Counts wall cells in the candidate envelope that have the candidate on
     * one side and a remaining room on the opposite side. The wall may touch
     * several cells of that room (a room bitten into another room leaves the
     * older room on three sides of the wall); the door stage only needs the two
     * room ids, so the requirement is one distinct owner on the other side.
     */
    private static int countDoorWalls(
            RoomPlan candidate,
            CellSet envelope,
            List<RoomPlan> otherRooms,
            CellSet protectedCells) {
        int count = 0;
        for (CellSet.Cell wall : envelope) {
            if (candidate.cells().contains(wall.x(), wall.z())) {
                continue;
            }
            if (ownerAt(otherRooms, wall.x(), wall.z()) != null) {
                continue;
            }
            if (protectedCells.contains(wall.x(), wall.z())) {
                continue;
            }
            Side candidateSide = null;
            int candidateSides = 0;
            for (Side side : Side.values()) {
                int x = wall.x() + side.dx();
                int z = wall.z() + side.dz();
                if (candidate.cells().contains(x, z)) {
                    candidateSides++;
                    candidateSide = side;
                }
            }
            if (candidateSides != 1 || candidateSide == null) {
                continue;
            }
            int oppositeX = wall.x() - candidateSide.dx();
            int oppositeZ = wall.z() - candidateSide.dz();
            String oppositeOwner = ownerAt(otherRooms, oppositeX, oppositeZ);
            if (oppositeOwner == null) {
                continue;
            }
            Set<String> sideOwners = new HashSet<>();
            for (Side side : Side.values()) {
                String owner = ownerAt(otherRooms, wall.x() + side.dx(), wall.z() + side.dz());
                if (owner != null) {
                    sideOwners.add(owner);
                }
            }
            if (sideOwners.size() == 1 && sideOwners.contains(oppositeOwner)) {
                count++;
            }
        }
        return count;
    }

    private static String ownerAt(List<RoomPlan> rooms, int x, int z) {
        for (RoomPlan room : rooms) {
            if (room.cells().contains(x, z)) {
                return room.id();
            }
        }
        return null;
    }

    private static CellSet unionCells(List<RoomPlan> rooms) {
        CellSet result = CellSet.builder().build();
        for (RoomPlan room : rooms) {
            result = result.union(room.cells());
        }
        return result;
    }

    private static CellSet unionEnvelopes(List<RoomPlan> rooms) {
        CellSet result = CellSet.builder().build();
        for (RoomPlan room : rooms) {
            result = result.union(room.envelopeCells());
        }
        return result;
    }

    private static CellSet ring(CellSet cells) {
        CellSet.Builder builder = CellSet.builder();
        for (CellSet.Cell cell : cells) {
            for (Side side : Side.values()) {
                int x = cell.x() + side.dx();
                int z = cell.z() + side.dz();
                builder.add(new RectInt(x, x + 1, z, z + 1));
            }
        }
        return builder.build().difference(cells);
    }

    /**
     * Diagonal wall corner cells. A rectangular room's wall band must own the
     * corner where both side bands meet; without it the two wall runs touch only
     * diagonally and leave a pinhole between two rooms. These cells are trimmed
     * only when the victim can afford them.
     */
    private static CellSet cornerRing(CellSet cells, CellSet ring) {
        CellSet.Builder corners = CellSet.builder();
        for (CellSet.Cell cell : cells) {
            for (int dx : new int[] {-1, 1}) {
                for (int dz : new int[] {-1, 1}) {
                    if (ring.contains(cell.x() + dx, cell.z())
                            && ring.contains(cell.x(), cell.z() + dz)) {
                        corners.add(new RectInt(cell.x() + dx, cell.x() + dx + 1,
                                cell.z() + dz, cell.z() + dz + 1));
                    }
                }
            }
        }
        return corners.build().difference(cells);
    }

    private static boolean isValidEntranceAnchor(
            CellSet cells, BoundaryEdge anchor, CellSet allowedFootprint) {
        if (anchor == null) {
            return false;
        }
        if (!cells.contains(anchor.x(), anchor.z())) {
            return false;
        }
        if (!cells.boundaryEdges().contains(anchor)) {
            return false;
        }
        int outsideX = anchor.x() + anchor.side().dx();
        int outsideZ = anchor.z() + anchor.side().dz();
        return !cells.contains(outsideX, outsideZ)
                && allowedFootprint.contains(outsideX, outsideZ);
    }

    private static CellSet thinCells(CellSet cells) {
        CellSet.Builder thin = CellSet.builder();
        boolean any = false;
        for (CellSet.Cell cell : cells) {
            int neighbours = 0;
            for (Side side : Side.values()) {
                if (cells.contains(cell.x() + side.dx(), cell.z() + side.dz())) {
                    neighbours++;
                }
            }
            if (neighbours < 2) {
                thin.add(new RectInt(cell.x(), cell.x() + 1, cell.z(), cell.z() + 1));
                any = true;
            }
        }
        return any ? thin.build() : empty();
    }

    private static CommitResult reject(
            FloorPlan original,
            CommitFailure failure,
            String detail,
            CellSet blockingCells) {
        return CommitResult.rejected(original, failure, detail, blockingCells);
    }

    private static CellSet empty() {
        return CellSet.builder().build();
    }
}
