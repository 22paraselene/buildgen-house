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
 * 4-neighbour dilation} are separated on purpose. When two rooms overlap, the
 * one with fewer current clear cells is the biter and keeps its full outline;
 * the larger victim gives up the overlap and the one-cell band (including the
 * allowed diagonal corners) around the biter. The incoming room may be either
 * the biter or the victim; equal areas let the incoming room be the biter.
 * Every candidate source uses this same rule. Lost cells become the biter's
 * floor or the wall complement; no cell is inserted into a clear set to fake
 * a wall.</p>
 *
 * <p>Corridors, stair rooms and other non-program public spaces never bite
 * and are never bitten: any overlap or wall-band encroachment against them
 * rejects the candidate. A living room whose corridor was merged into it
 * still participates with its host body, but its reserved corridor cells
 * neither drive a bite nor may be lost. Except for declared open public
 * rooms, two rooms' clear cells stay
 * separated, so every commit re-derives the wall band from the candidate
 * envelope. A wall cell is usable for a door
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
     * share of its own current cells any victim (older room or incoming room
     * bitten by a smaller existing room) may lose; 0 forbids any such loss. {@code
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
        return tryCommit(floor, candidate, entranceAnchorOrNull, limits, CellSet.of());
    }

    static CommitResult tryCommit(FloorPlan floor, RoomPlan candidate,
            BoundaryEdge entranceAnchorOrNull, Limits limits, CellSet fixedStructure) {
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

        CellSet proposed = candidate.cells();
        Set<String> openIds = new java.util.LinkedHashSet<>(candidate.openRoomIds());
        if (candidate.spec().publicSpace()) {
            for (RoomPlan existing : floor.rooms()) {
                if (existing.spec().publicSpace()
                        && FloorPlan.sharesEdge(proposed, existing.cells())) {
                    openIds.add(existing.id());
                }
            }
        }
        // Size decides direction, not age or candidate source: a strictly smaller
        // existing room keeps its shape and bites the incoming larger proposal,
        // so the candidate is trimmed around those smaller rooms. Equal areas
        // keep the incoming room as biter.
        CellSet candidateLoss = empty();
        boolean candidateParticipates = candidate.spec().type().isProgramRoom();
        for (RoomPlan room : floor.rooms()) {
            if (!candidateParticipates
                    || !room.spec().type().isProgramRoom()
                    || openIds.contains(room.id()) || proposed.size() <= room.cells().size()) {
                continue;
            }
            CellSet biterCells = room.wholeShapeCorners()
                    ? room.cells().difference(room.reservedCells()) : room.cells();
            CellSet roomBand = biterCells.ring4();
            CellSet roomCornerBand = cornerRing(biterCells, roomBand);
            candidateLoss = candidateLoss.union(
                    biteLoss(biterCells, roomBand, roomCornerBand, proposed));
        }
        if (!candidateLoss.isEmpty()) {
            if ((long) candidateLoss.size() * 100L
                    > (long) proposed.size() * limits.maxVictimLossPercent()) {
                return reject(floor, CommitFailure.CANDIDATE_TRIM_LIMIT,
                        "candidate would lose " + candidateLoss.size()
                                + " of " + proposed.size() + " cells to smaller rooms",
                        candidateLoss);
            }
            CellSet remainingCandidate = proposed.difference(candidateLoss);
            if (remainingCandidate.isEmpty()) {
                return reject(floor, CommitFailure.CANDIDATE_EMPTY,
                        "candidate is removed by smaller-room bites", candidateLoss);
            }
            RectInt remainingBounds = remainingCandidate.bounds().orElseThrow();
            if (remainingCandidate.size() < limits.minArea()
                    || remainingBounds.width() < limits.minSide()
                    || remainingBounds.height() < limits.minSide()) {
                return reject(floor, CommitFailure.TOO_SMALL,
                        "candidate falls below min area " + limits.minArea()
                                + " or min side " + limits.minSide()
                                + " after smaller-room bites",
                        candidateLoss);
            }
            if (!remainingCandidate.isConnected()) {
                return reject(floor, CommitFailure.CANDIDATE_DISCONNECTED,
                        "candidate becomes disconnected after smaller-room bites",
                        candidateLoss);
            }
            CellSet thinCandidate = thinCells(remainingCandidate);
            if (!thinCandidate.isEmpty()) {
                return reject(floor, CommitFailure.THIN_APPENDAGE,
                        "candidate keeps a one-cell appendage after smaller-room bites",
                        thinCandidate);
            }
            candidate = candidate.withCells(remainingCandidate);
        }
        CellSet band = candidate.cells().ring4();
        CellSet cornerBand = cornerRing(candidate.cells(), band);
        CellSet envelopeAfterBites = candidate.envelopeCells();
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
            boolean roomParticipates = room.spec().type().isProgramRoom();
            if (roomParticipates && room.wholeShapeCorners() && !room.reservedCells().isEmpty()) {
                CellSet reservedBite = biteLoss(candidate.cells(), band, cornerBand,
                        room.reservedCells());
                if (!reservedBite.isEmpty()) {
                    return reject(floor, CommitFailure.PUBLIC_SPACE_BITE,
                            "merged corridor and other reserved cells do not participate in bites: "
                                    + candidate.id() + " / " + room.id(),
                            reservedBite);
                }
            }
            if ((!candidateParticipates || !roomParticipates)
                    && !biteLoss(candidate.cells(), band, cornerBand, room.cells()).isEmpty()) {
                return reject(floor, CommitFailure.PUBLIC_SPACE_BITE,
                        "corridor, stair and other non-program public spaces do not bite: "
                                + candidate.id() + " / " + room.id(),
                        empty());
            }
            if (!roomParticipates) {
                continue;
            }
            if (proposed.size() > room.cells().size()) {
                continue;
            }
            CellSet lost = biteLoss(candidate.cells(), band, cornerBand, room.cells());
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
            if (remaining.size() < (long) roomSpec.minWidth() * roomSpec.minHeight()
                    || remainingBounds.width() < roomSpec.minWidth()
                    || remainingBounds.height() < roomSpec.minHeight()) {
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

        // A bite may remove the last connecting edge without disconnecting either room.
        for (RoomPlan changed : trimmed.values()) {
            for (String id : changed.openRoomIds()) {
                RoomPlan neighbor = trimmed.get(id);
                if (neighbor == null) neighbor = floor.roomById(id).orElseThrow();
                if (!FloorPlan.sharesEdge(changed.cells(), neighbor.cells())) {
                    return reject(floor, CommitFailure.NO_SHARED_WALL,
                            "bite severs open edge " + changed.id() + " -> " + id, empty());
                }
            }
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
        int sharedWalls = countDoorWalls(candidate, envelopeAfterBites, otherRooms, floor.protectedCells());
        int neededWalls = openIds.isEmpty() ? limits.minSharedWalls() : 0;
        if (!floor.rooms().isEmpty() && sharedWalls < neededWalls) {
            return reject(floor, CommitFailure.NO_SHARED_WALL,
                    "candidate shares " + sharedWalls + " door-capable wall cells, needs "
                            + limits.minSharedWalls(),
                    empty());
        }

        // Shaft walls are part of the final shell, but not of any private room.
        CellSet postStructural = unionEnvelopes(nextRooms);
        if (!fixedStructure.isEmpty()) postStructural = postStructural.union(fixedStructure);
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
        CellSet openWalls = openPairWalls(next);
        if (!openWalls.isEmpty()) {
            return reject(floor, CommitFailure.OPEN_EDGE_WALL,
                    "open public rooms would share a wall cell", openWalls);
        }
        return CommitResult.accepted(next,
                "accepted room " + candidate.id() + " (floor " + totalFloorBefore + " -> "
                        + next.floorCells().size() + " cells)");
    }

    /** Cells a larger victim gives up around a smaller biter's clear outline. */
    private static CellSet biteLoss(CellSet biterCells, CellSet biterBand,
            CellSet biterCornerBand, CellSet victimCells) {
        CellSet lost = biterCells.intersection(victimCells)
                .union(biterBand.intersection(victimCells));
        CellSet cornerLost = biterCornerBand.intersection(victimCells).difference(lost);
        if (!cornerLost.isEmpty() && victimCells.size() >= 4
                && (long) (lost.size() + cornerLost.size()) * 100L
                        <= (long) victimCells.size() * 75L) {
            lost = lost.union(cornerLost);
        }
        return lost;
    }

    /** A declared open pair may touch along clear edges, but no wall cell may sit between them. */
    private static CellSet openPairWalls(FloorPlan floor) {
        CellSet walls = floor.wallCells();
        if (walls.isEmpty()) {
            return walls;
        }
        CellSet offending = empty();
        for (int i = 0; i < floor.rooms().size(); i++) {
            RoomPlan a = floor.rooms().get(i);
            for (int j = i + 1; j < floor.rooms().size(); j++) {
                RoomPlan b = floor.rooms().get(j);
                if (!a.openRoomIds().contains(b.id()) || !b.openRoomIds().contains(a.id())) {
                    continue;
                }
                for (CellSet.Cell wall : walls) {
                    for (Side side : Side.values()) {
                        if (a.cells().contains(wall.x() + side.dx(), wall.z() + side.dz())
                                && b.cells().contains(wall.x() - side.dx(), wall.z() - side.dz())) {
                            offending = offending.union(CellSet.of(new RectInt(
                                    wall.x(), wall.x() + 1, wall.z(), wall.z() + 1)));
                            break;
                        }
                    }
                }
            }
        }
        return offending;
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

    private static CellSet unionEnvelopes(List<RoomPlan> rooms) {
        CellSet result = CellSet.builder().build();
        for (RoomPlan room : rooms) {
            result = result.union(room.envelopeCells());
        }
        return result;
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
