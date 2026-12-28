package com.buildgen.plan;

import com.buildgen.config.LayoutConfig;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;

/** Immutable targets for one placement. All four corners see the same original rectangle. */
final class RoomAlignment {
    private final CellSet posts;
    private final CellSet vertical;
    private final CellSet horizontal;
    private final int postRange;
    private final int wallRange;

    RoomAlignment(FloorPlan floor, LayoutConfig.CornerAlignment rules) {
        postRange = rules.range();
        wallRange = postRange == 0 ? 0 : rules.wallRange();
        CellSet clear = floor.floorCells();
        // Every room's declared posts are targets, including a stair frame and
        // the convex corners of a living room that grew a corridor.
        posts = HouseBlockPlanner.plannedCornerPosts(floor).difference(clear);
        var v = CellSet.builder();
        var h = CellSet.builder();
        // Store individual wall cells, not infinite lines. A shared open edge is not a wall.
        for (var edge : clear.boundaryEdges()) {
            int x = edge.x() + edge.side().dx();
            int z = edge.z() + edge.side().dz();
            (edge.side().dx() == 0 ? h : v).add(new RectInt(x, x + 1, z, z + 1));
        }
        vertical = v.build();
        horizontal = h.build();
    }

    private record Hit(int delta, int rank) {}

    private static Hit choose(Hit a, Hit b) {
        return a == null || b != null && b.rank() < a.rank() ? b : a;
    }

    RectInt snap(RectInt rect, RoomSpec spec) {
        if (postRange == 0 || spec.type().isCirculation()) return rect;
        Hit west = null, east = null, north = null, south = null;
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
                    hx = new Hit(nearest.x() - x, rank);
                    hz = new Hit(nearest.z() - z, rank);
                } else {
                    hx = wall(x, z, true);
                    hz = wall(x, z, false);
                }
                if (x == rect.x1()) east = choose(east, hx);
                else west = choose(west, hx);
                if (z == rect.z1()) south = choose(south, hz);
                else north = choose(north, hz);
            }
        }
        int w = west == null ? 0 : west.delta(), e = east == null ? 0 : east.delta();
        int n = north == null ? 0 : north.delta(), s = south == null ? 0 : south.delta();
        if (rect.width() + e - w < spec.minWidth()) w = e = 0;
        if (rect.height() + s - n < spec.minHeight()) n = s = 0;
        // Expand before shrinking so a valid pair cannot invert the intermediate rectangle.
        RectInt result = move(rect, Side.WEST, -w, Side.EAST, e);
        return move(result, Side.NORTH, -n, Side.SOUTH, s);
    }

    private static RectInt move(RectInt r, Side a, int da, Side b, int db) {
        if (da < 0 && db > 0) return move(r, b, db, a, da);
        if (da != 0) r = GroundFloorPlanner.expand(r, a, da);
        return db == 0 ? r : GroundFloorPlanner.expand(r, b, db);
    }

    private Hit wall(int x, int z, boolean alongX) {
        CellSet targets = alongX ? vertical : horizontal;
        for (int d = 0; d <= wallRange && wallRange > 0; d++) {
            int rank = (2 * postRange + 1) * (postRange + 1) + d;
            int dx = alongX ? d : 0, dz = alongX ? 0 : d;
            if (targets.contains(x - dx, z - dz)) return new Hit(-d, rank);
            if (targets.contains(x + dx, z + dz)) return new Hit(d, rank);
        }
        return null;
    }
}
