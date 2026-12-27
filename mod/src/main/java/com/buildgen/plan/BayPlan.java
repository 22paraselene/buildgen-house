package com.buildgen.plan;

import com.buildgen.config.BayLayout;
import com.buildgen.config.RoofConfig.RidgeAxis;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** The committed axes and open spans of a one-storey longitudinal arcade. */
record BayPlan(BayLayout layout, String host, int front, int back, List<Wall> walls, RidgeAxis axis,
        List<String> outer, boolean onlyShared, boolean paired, boolean structural, boolean axialLight,
        boolean compositionArcade) {
    record Span(int start, int width) {
        boolean contains(int u) { return start <= u && u < start + width; }
    }

    record Wall(String sideRoom, Side side, int x, int start, int end, int outerCross, List<Span> spans) {
        Wall { spans = List.copyOf(spans); }
        Wall(String sideRoom, Side side, int x, int start, int end, int outerCross) {
            this(sideRoom, side, x, start, end, outerCross, List.of());
        }
        Wall(String sideRoom, Side side, int x, int start, int end) { this(sideRoom, side, x, start, end, x); }
        int inward() { return -side.dx() - side.dz(); }
        Span spanAt(int u) { return spans.stream().filter(span -> span.contains(u)).findFirst().orElse(null); }
    }

    static List<Span> symmetricSpans(int first, int available, int maxWidth) {
        List<Integer> best = List.of(1);
        int used = 1;
        for (int count : List.of(1, 3, 5)) {
            for (int middle = 1; middle <= maxWidth; middle += 2) {
                for (int edge = 1; edge <= middle; edge += 2) {
                    int total = middle + (count - 1) * (edge + 1);
                    if (total > available || total < used) continue;
                    if (total == used && (middle < best.get(best.size() / 2)
                            || middle == best.get(best.size() / 2) && count > best.size())) continue;
                    var widths = new ArrayList<Integer>();
                    for (int i = 0; i < count; i++) widths.add(i == count / 2 ? middle : edge);
                    best = widths;
                    used = total;
                }
            }
        }
        var spans = new ArrayList<Span>();
        int at = first + (available - used) / 2;
        for (int width : best) {
            spans.add(new Span(at, width));
            at += width + 1;
        }
        return List.copyOf(spans);
    }

    BayPlan(BayLayout layout, String host, int front, int back, List<Wall> walls) {
        this(layout, host, front, back, walls, RidgeAxis.Z, List.of(), false, false, false, false, false);
    }

    BayPlan { walls = List.copyOf(walls); outer = List.copyOf(outer); }

    int cross(int x, int z) { return axis == RidgeAxis.Z ? x : z; }
    int along(int x, int z) { return axis == RidgeAxis.Z ? z : x; }
    int x(int cross, int along) { return axis == RidgeAxis.Z ? cross : along; }
    int z(int cross, int along) { return axis == RidgeAxis.Z ? along : cross; }

    static BayPlan of(FloorPlan floor, BayLayout layout, int storeyHeight) {
        if (layout == null) return null;
        RoomPlan host = required(floor, layout.host());
        RectInt frame = host.projectionCube();
        if (layout.wall().size() >= storeyHeight || !layout.light().isEmpty()
                && (long) layout.lightY() + layout.light().size() > storeyHeight) {
            throw fail("wall or light grid reaches the roof baseline");
        }
        String gap = layout.lengthGap(frame.height());
        if (gap != null) throw fail("host '" + layout.host() + "': " + gap);
        var result = new ArrayList<Wall>();
        for (String name : layout.sides()) {
            RoomPlan room = required(floor, name);
            RectInt side = room.projectionCube();
            Side direction = side.x1() - 1 == frame.x0() ? Side.WEST
                    : side.x0() == frame.x1() - 1 ? Side.EAST : null;
            int start = side.z0(), end = side.z1() - 1;
            if (direction == null || result.stream().anyMatch(w -> w.side() == direction)
                    || start < frame.z0() || end >= frame.z1()
                    || Math.floorMod(start - frame.z0(), layout.step()) != 0
                    || layout.lengthGap(side.height()) != null) {
                throw fail("side '" + name + "' wall at z=" + start + ".." + end + " must follow the host's "
                        + layout.step() + "-cell axes on a distinct east/west edge");
            }
            int x = direction == Side.WEST ? frame.x0() : frame.x1() - 1;
            for (int z = start + 1; z < end; z++) {
                if (!host.cells().contains(x - direction.dx(), z) || !room.cells().contains(x + direction.dx(), z)
                        || !floor.wallCells().contains(x, z)) {
                    throw fail("side '" + name + "' lacks a real shared wall at (" + x + ", " + z + ")");
                }
            }
            result.add(new Wall(room.id(), direction, x, start, end));
        }
        return new BayPlan(layout, host.id(), frame.z0(), frame.z1() - 1, result);
    }

    private static RoomPlan required(FloorPlan floor, String id) {
        var matches = floor.rooms().stream().filter(room -> room.configRoomId().equals(id)).toList();
        if (matches.size() != 1) throw fail("needs one room '" + id + "'");
        RoomPlan room = matches.getFirst();
        if (!room.spec().publicSpace() || room.cells().size() != room.bounds().orElseThrow().area()) {
            throw fail("room '" + id + "' must be rectangular public space");
        }
        return room;
    }

    Map<String, String> openRooms() {
        Map<String, String> relations = new TreeMap<>();
        for (Wall wall : walls) relations.put(wall.sideRoom(), host);
        return relations;
    }

    CellSet crossings(Wall wall) {
        var columns = CellSet.builder();
        for (int u = wall.start() + 1; u < wall.end(); u++) if (passage(wall, u)) {
            int x = x(wall.x(), u), z = z(wall.x(), u);
            columns.add(new RectInt(x, x + 1, z, z + 1));
        }
        return columns.build();
    }

    boolean passage(Wall wall, int z) {
        if (!wall.spans().isEmpty()) return wall.spanAt(z) != null;
        return z > wall.start() && z < lastAxis(wall) && cycle(z) != 0;
    }

    int lastAxis(Wall wall) { return wall.end() - cycle(wall.end()); }

    int cycle(int z) { return Math.floorMod(z - front, layout.step()); }

    boolean replaces(int x, int relativeY, int z) {
        if (structural) return false;
        if (relativeY >= 1 && relativeY <= outer.size()) {
            for (Wall wall : walls) if (cross(x, z) == wall.outerCross()
                    && along(x, z) > wall.start() && along(x, z) < wall.end()
                    && outer.get(outer.size() - relativeY).charAt(cycle(along(x, z))) != '.') return true;
        }
        int u = along(x, z), v = cross(x, z);
        if (relativeY < 1 || relativeY > layout.wall().size() || u <= front || u >= back) return false;
        return walls.stream().anyMatch(wall -> wall.x() == v && draws(wall, u, relativeY));
    }

    boolean draws(Wall wall, int z, int relativeY) {
        if (onlyShared && (z < wall.start() || z > wall.end())) return false;
        if (!passage(wall, z) && relativeY <= layout.openHeight() + 1 && cycle(z) != 0) return false;
        char glyph = layout.wall().get(layout.wall().size() - relativeY).charAt(cycle(z));
        return passage(wall, z) || glyph != '.';
    }

    CellSet terminals(RoomPlan room) {
        var cells = CellSet.builder();
        for (Wall wall : walls) {
            int x = room.id().equals(host) ? wall.x() + wall.inward() : room.id().equals(wall.sideRoom())
                    ? wall.x() - wall.inward() : Integer.MIN_VALUE;
            if (x == Integer.MIN_VALUE) continue;
            for (int z = wall.start() + 1; z < wall.end(); z++) if (passage(wall, z)) {
                int px = x(x, z), pz = z(x, z);
                cells.add(new RectInt(px, px + 1, pz, pz + 1));
            }
        }
        return cells.build();
    }

    static PlanValidationException fail(String message) {
        return new PlanValidationException("bays", "layout.bays " + message);
    }
}
