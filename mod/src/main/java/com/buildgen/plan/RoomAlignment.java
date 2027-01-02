package com.buildgen.plan;

import com.buildgen.config.LayoutConfig;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;

/** Immutable targets for one placement. All four corners see the same original rectangle. */
final class RoomAlignment {
    private final FloorPlan originalFloor;
    private final CellSet posts;
    private final CellSet vertical;
    private final CellSet horizontal;
    private final int postRange;
    private final int wallRange;

    RoomAlignment(FloorPlan floor, LayoutConfig.CornerAlignment rules) {
        this(floor, rules, null);
    }

    static RoomAlignment forCorridor(FloorPlan floor, RoomPlan target,
            LayoutConfig.CornerAlignment rules) {
        return new RoomAlignment(floor, rules, target);
    }

    private RoomAlignment(FloorPlan floor, LayoutConfig.CornerAlignment rules, RoomPlan target) {
        originalFloor = floor;
        postRange = rules.range();
        wallRange = postRange == 0 ? 0 : rules.wallRange();
        CellSet clear = floor.floorCells();
        // Every room's declared posts are targets, including a stair frame and
        // the convex corners of a living room that grew a corridor.
        posts = (target == null ? HouseBlockPlanner.plannedCornerPosts(floor)
                : target.cornerPostCells()).difference(clear);
        var v = CellSet.builder();
        var h = CellSet.builder();
        // Store individual wall cells, not infinite lines. A shared open edge is not a wall.
        for (var edge : clear.boundaryEdges()) {
            if (target != null && !target.cells().contains(edge.x(), edge.z())) continue;
            int x = edge.x() + edge.side().dx();
            int z = edge.z() + edge.side().dz();
            (edge.side().dx() == 0 ? h : v).add(new RectInt(x, x + 1, z, z + 1));
        }
        vertical = v.build();
        horizontal = h.build();
    }

    private record Hit(int delta, int rank, int x, int z, boolean post, int sampleX, int sampleZ) {}

    private static Hit choose(Hit a, Hit b) {
        return b.rank() < a.rank() ? b : a;
    }

    RectInt snap(RectInt rect, RoomSpec spec) {
        if (postRange == 0 || spec.type().isCirculation()) return rect;
        RectInt result = rect;
        for (var entry : hits(rect).entrySet()) {
            int amount = outward(entry.getKey(), entry.getValue());
            if (amount > 0) result = GroundFloorPlanner.expand(result, entry.getKey(), amount);
        }
        return result;
    }

    RectInt snapCorridorEnd(RectInt rect, Side farEnd) {
        if (postRange == 0) return rect;
        Hit hit = hits(rect).get(farEnd);
        if (hit == null) return rect;
        int amount = outward(farEnd, hit);
        int length = farEnd.dx() != 0 ? rect.width() : rect.height();
        return amount == 0 || length + amount <= 0 ? rect
                : GroundFloorPlanner.expand(rect, farEnd, amount);
    }

    private Map<Side, Hit> hits(RectInt rect) {
        Map<Side, Hit> best = new EnumMap<>(Side.class);
        for (int x : new int[]{rect.x0() - 1, rect.x1()}) {
            for (int z : new int[]{rect.z0() - 1, rect.z1()}) {
                CellSet.Cell nearest = null;
                int rank = Integer.MAX_VALUE;
                for (var post : posts) {
                    int dx = Math.abs(post.x() - x), dz = Math.abs(post.z() - z);
                    int distance = Math.max(dx, dz);
                    if (distance > postRange) continue;
                    int score = distance * (2 * postRange + 1) + dx + dz;
                    if (score < rank) {
                        nearest = post;
                        rank = score;
                    }
                }
                Hit hx, hz;
                if (nearest != null) {
                    hx = new Hit(nearest.x() - x, rank, nearest.x(), nearest.z(), true, x, z);
                    hz = new Hit(nearest.z() - z, rank, nearest.x(), nearest.z(), true, x, z);
                } else {
                    hx = wall(x, z, true);
                    hz = wall(x, z, false);
                }
                if (hx != null) best.merge(x == rect.x1() ? Side.EAST : Side.WEST, hx,
                        RoomAlignment::choose);
                if (hz != null) best.merge(z == rect.z1() ? Side.SOUTH : Side.NORTH, hz,
                        RoomAlignment::choose);
            }
        }
        return best;
    }

    private Hit wall(int x, int z, boolean alongX) {
        CellSet targets = alongX ? vertical : horizontal;
        for (int d = 0; d <= wallRange && wallRange > 0; d++) {
            int rank = (2 * postRange + 1) * (postRange + 1) + d;
            int dx = alongX ? d : 0, dz = alongX ? 0 : d;
            if (targets.contains(x - dx, z - dz)) return new Hit(-d, rank, x - dx, z - dz, false, x, z);
            if (targets.contains(x + dx, z + dz)) return new Hit(d, rank, x + dx, z + dz, false, x, z);
        }
        return null;
    }

    private static int outward(Side side, Hit hit) {
        return (side.dx() + side.dz()) * hit.delta();
    }

    FloorPlan expandExisting(FloorPlan committed, RectInt original, String incomingId,
            Set<String> fixedRoomIds, CellSet fixedCells) {
        if (postRange == 0 || fixedRoomIds.contains(incomingId)) return committed;
        var incoming = committed.roomById(incomingId).orElseThrow();
        if (incoming.spec().type().isCirculation()) return committed;

        FloorPlan result = committed;
        for (var entry : hits(original).entrySet()) {
            Side side = entry.getKey();
            Hit hit = entry.getValue();
            int amount = -outward(side, hit);
            if (amount <= 0 || !hasSample(committed, incoming, original, side, hit)) continue;
            for (RoomPlan target : originalFloor.rooms()) {
                if (fixedRoomIds.contains(target.id()) || !target.spec().type().isProgramRoom()
                        || !target.openAirCells().isEmpty()) continue;
                CellSet.Cell seed = targetFace(target, side, hit);
                if (seed == null) continue;
                var room = result.roomById(target.id()).orElseThrow();
                CellSet added = strip(result, room, side, seed, amount);
                if (canAdd(committed, result, room, target, added, fixedCells)) {
                    result = result.replaceRoom(room.withCells(room.cells().union(added)));
                    break;
                }
            }
        }
        return result;
    }

    private static boolean hasSample(FloorPlan floor, RoomPlan incoming, RectInt original,
            Side side, Hit hit) {
        int x = hit.sampleX() == original.x1() ? original.x1() - 1 : original.x0();
        int z = hit.sampleZ() == original.z1() ? original.z1() - 1 : original.z0();
        return incoming.cells().contains(x, z)
                && owner(floor, x + side.dx(), z + side.dz()) == null;
    }

    private static CellSet.Cell targetFace(RoomPlan target, Side side, Hit hit) {
        int x = hit.x() - side.dx(), z = hit.z() - side.dz();
        if (!hit.post()) {
            return target.cells().contains(x, z) ? new CellSet.Cell(x, z) : null;
        }
        if (!target.cornerPostCells().contains(hit.x(), hit.z())) return null;
        for (int tangent : new int[]{-1, 1}) {
            int dx = side.dx() == 0 ? tangent : 0;
            int dz = side.dz() == 0 ? tangent : 0;
            if (target.cells().contains(x + dx, z + dz)
                    && !target.cells().contains(x, z)
                    && !target.cells().contains(hit.x() + dx, hit.z() + dz)) {
                return new CellSet.Cell(x + dx, z + dz);
            }
        }
        return null;
    }

    private static CellSet strip(FloorPlan floor, RoomPlan room, Side side, CellSet.Cell seed,
            int amount) {
        RectInt bounds = room.bounds().orElseThrow();
        // Interior step faces are not pushable: extending one can refill a notch or bite mouth.
        boolean extreme = switch (side) {
            case NORTH -> seed.z() == bounds.z0();
            case SOUTH -> seed.z() == bounds.z1() - 1;
            case WEST -> seed.x() == bounds.x0();
            case EAST -> seed.x() == bounds.x1() - 1;
        };
        if (!extreme || !room.cells().contains(seed.x(), seed.z())) return CellSet.of();
        int tx = side.dx() == 0 ? 1 : 0, tz = side.dz() == 0 ? 1 : 0;
        int start = 0, end = 0;
        while (room.cells().contains(seed.x() + (start - 1) * tx, seed.z() + (start - 1) * tz)) start--;
        while (room.cells().contains(seed.x() + (end + 1) * tx, seed.z() + (end + 1) * tz)) end++;
        for (int i = start; i <= end; i++) {
            if (owner(floor, seed.x() + i * tx + side.dx(),
                    seed.z() + i * tz + side.dz()) != null) return CellSet.of();
        }
        RectInt face = new RectInt(seed.x() + start * tx, seed.x() + end * tx + 1,
                seed.z() + start * tz, seed.z() + end * tz + 1);
        return CellSet.of(GroundFloorPlanner.expand(face, side, amount)).difference(CellSet.of(face));
    }

    private static boolean canAdd(FloorPlan committed, FloorPlan floor, RoomPlan room,
            RoomPlan original, CellSet added, CellSet fixedCells) {
        if (added.isEmpty() || !added.difference(floor.allowedFootprint()).isEmpty()) return false;
        CellSet band = added.dilate4();
        CellSet near = added.dilate8();
        CellSet bitten = original.cells().difference(committed.roomById(room.id()).orElseThrow().cells());
        if (!band.intersection(floor.protectedCells()).isEmpty()
                || !band.intersection(fixedCells).isEmpty()
                || !near.intersection(bitten).isEmpty()
                || room.wholeShapeCorners() && !near.intersection(room.reservedCells()).isEmpty()) {
            return false;
        }
        for (RoomPlan annex : floor.annexes()) {
            if (!band.intersection(annex.envelopeCells()).isEmpty()) return false;
        }
        CellSet grown = room.cells().union(added);
        for (RoomPlan other : floor.rooms()) {
            if (other.id().equals(room.id())) continue;
            if (!band.intersection(other.cells()).isEmpty()) return false;
            if (room.openRoomIds().contains(other.id())) {
                for (CellSet.Cell cell : added) {
                    for (Side side : Side.values()) {
                        if (other.cells().contains(cell.x() + 2 * side.dx(), cell.z() + 2 * side.dz())) {
                            return false;
                        }
                    }
                }
            }
            if (near.intersection(other.cells()).isEmpty()) continue;
            if (!RoomCommitter.biteLoss(grown, other.cells())
                            .difference(RoomCommitter.biteLoss(room.cells(), other.cells())).isEmpty()
                    || !RoomCommitter.biteLoss(other.cells(), grown).intersection(added).isEmpty()) return false;
        }
        return preservesDoorWalls(floor, room, added);
    }

    static boolean preservesDoorWalls(FloorPlan floor, RoomPlan expanding, CellSet added) {
        for (var wall : added.dilate4()) {
            if (floor.protectedCells().contains(wall.x(), wall.z())
                    || owner(floor, wall.x(), wall.z()) != null) continue;
            for (Side side : new Side[]{Side.EAST, Side.SOUTH}) {
                RoomPlan a = owner(floor, wall.x() - side.dx(), wall.z() - side.dz());
                RoomPlan b = owner(floor, wall.x() + side.dx(), wall.z() + side.dz());
                if (a == null || b == null || a.id().equals(b.id())) continue;
                Side tangent = side == Side.EAST ? Side.SOUTH : Side.EAST;
                RoomPlan c = owner(floor, wall.x() - tangent.dx(), wall.z() - tangent.dz());
                RoomPlan d = owner(floor, wall.x() + tangent.dx(), wall.z() + tangent.dz());
                if (thirdOwner(c, a, b) || thirdOwner(d, a, b)) continue;
                if (added.contains(wall.x(), wall.z())
                        || thirdOwner(expanding, a, b)
                        || added.contains(wall.x() - tangent.dx(), wall.z() - tangent.dz())
                        || added.contains(wall.x() + tangent.dx(), wall.z() + tangent.dz())) return false;
            }
        }
        return true;
    }

    private static boolean thirdOwner(RoomPlan room, RoomPlan a, RoomPlan b) {
        return room != null && !room.id().equals(a.id()) && !room.id().equals(b.id());
    }

    private static RoomPlan owner(FloorPlan floor, int x, int z) {
        for (RoomPlan room : floor.rooms()) {
            if (room.cells().contains(x, z)) return room;
        }
        return null;
    }

}
