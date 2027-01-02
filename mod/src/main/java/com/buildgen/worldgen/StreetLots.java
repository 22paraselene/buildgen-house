package com.buildgen.worldgen;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.BuildingSite;
import com.buildgen.plan.GridPos;
import java.awt.geom.Line2D;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Finds street-facing translations without querying the terrain or claiming space. */
final class StreetLots {
    private static final int MIN_RUN = 4, MAX_RUN = 16;
    private static final int BUCKET = 16, STATION_SPACING = 4;
    private static final int ENTRY_HALF = RoadRaster.STANDARD.entry() / 2;
    private static final double STREET_RADIUS = RoadRaster.STANDARD.street() / 2.0;

    private StreetLots() {}

    /** Foot is a public centerline cell; exit is the translated private approach cell, outside the landing. */
    record Site(int dx, int dz, GridPos foot, CellSet.Cell exit, int interference) {}

    static List<Site> sites(List<VillageSkeleton.Edge> streets, RectInt area, BuildingSite shape) {
        return index(streets, area).sites(shape);
    }

    static Index index(List<VillageSkeleton.Edge> streets, RectInt area) {
        return new Index(streets, area);
    }

    private record Segment(GridPos a, GridPos b, Line2D.Double line) {
        Segment(GridPos a, GridPos b) {
            this(a, b, new Line2D.Double(a.x(), a.z(), b.x(), b.z()));
        }
    }

    private record Position(int dx, int dz, GridPos foot) {}
    private record Ranked(Site site, double score) {}

    static final class Index {
        private final RectInt area;
        private final List<Segment> segments = new ArrayList<>();
        private final Map<Long, List<Integer>> buckets = new HashMap<>();

        private Index(List<VillageSkeleton.Edge> streets, RectInt area) {
            this.area = area;
            for (var edge : streets) {
                var path = edge.path();
                for (int i = 1; i < path.size(); i++) {
                    var a = path.get(i - 1);
                    var b = path.get(i);
                    if (a.x() == b.x() && a.z() == b.z()) continue;
                    if (a.x() > b.x() || a.x() == b.x() && a.z() > b.z()) {
                        var tmp = a;
                        a = b;
                        b = tmp;
                    }
                    int id = segments.size();
                    var segment = new Segment(a, b);
                    segments.add(segment);
                    addBuckets(segment, id);
                }
            }
        }

        private void addBuckets(Segment segment, int id) {
            var a = segment.a();
            var b = segment.b();
            int dx = b.x() - a.x(), dz = b.z() - a.z();
            int count = Math.ceilDiv(Math.max(Math.abs(dx), Math.abs(dz)), BUCKET);
            int x = a.x(), z = a.z();
            int pad = (int) Math.ceil(STREET_RADIUS);
            for (int i = 1; i <= count; i++) {
                int nx = a.x() + (int) Math.round(dx * (i / (double) count));
                int nz = a.z() + (int) Math.round(dz * (i / (double) count));
                for (int bz = bucket(Math.min(z, nz) - pad); bz <= bucket(Math.max(z, nz) + pad); bz++) {
                    for (int bx = bucket(Math.min(x, nx) - pad); bx <= bucket(Math.max(x, nx) + pad); bx++) {
                        var ids = buckets.computeIfAbsent(CellSet.columnKey(bx, bz), key -> new ArrayList<>());
                        if (ids.isEmpty() || ids.getLast() != id) ids.add(id);
                    }
                }
                x = nx;
                z = nz;
            }
        }

        List<Site> sites(BuildingSite shape) {
            return sites(shape,null);
        }

        List<Site> sites(BuildingSite shape,CellSet publicExits) {
            if (segments.isEmpty() || !shape.obstructions().isEmpty()) return List.of();
            var front = Front.of(shape,publicExits);
            if (front == null) return List.of();
            var ranked = new HashMap<Position, Ranked>();
            var nearby = new BitSet(segments.size());
            for (int id = 0; id < segments.size(); id++) {
                var segment = segments.get(id);
                var a = segment.a();
                var b = segment.b();
                int u0 = front.along(a.x(), a.z()), u1 = front.along(b.x(), b.z());
                int v0 = front.out(a.x(), a.z()), v1 = front.out(b.x(), b.z());
                int span = Math.abs(u1 - u0);
                // Near head-on roads do not provide a side frontage in this door direction.
                if (span < 2 || 2 * span < Math.abs(v1 - v0)) continue;
                double slope = (v1 - v0) / (double) (u1 - u0);
                double setback = front.clearance(slope) + STREET_RADIUS * Math.hypot(1, slope);
                int trim = Math.min(ENTRY_HALF + 1, span / 2);
                int first = Math.min(u0, u1) + trim, last = Math.max(u0, u1) - trim;
                int intervals = Math.ceilDiv(last - first, STATION_SPACING);
                for (int i = 0; i <= intervals; i++) {
                    int u = intervals == 0 ? first : first + (int) Math.round((last - first) * (i / (double) intervals));
                    double t = (u - u0) / (double) (u1 - u0);
                    double vx = v0 + (v1 - v0) * t;
                    int x = (int) Math.round(a.x() + (b.x() - a.x()) * t);
                    int z = (int) Math.round(a.z() + (b.z() - a.z()) * t);
                    var foot = new GridPos(x, (int) Math.round(a.y() + (b.y() - a.y()) * t), z);
                    int run = Math.max(MIN_RUN, (int) Math.ceil(setback - (vx - front.out(x, z))));
                    if (run > MAX_RUN || !strokeFits(x, z)) continue;
                    add(ranked, nearby, front, foot, id, run, slope);
                    // An inset second row position leaves room for an approach on rising ground.
                    if (run < MAX_RUN)
                        add(ranked, nearby, front, foot, id, Math.min(MAX_RUN, run + ENTRY_HALF + 2), slope);
                }
            }
            return ranked.values().stream().sorted(Comparator.comparingDouble(Ranked::score)
                    .thenComparingInt(r -> r.site().foot().x()).thenComparingInt(r -> r.site().foot().z())
                    .thenComparingInt(r -> r.site().foot().y()).thenComparingInt(r -> r.site().dx())
                    .thenComparingInt(r -> r.site().dz())).map(Ranked::site).toList();
        }

        private boolean strokeFits(int x, int z) {
            return area.contains(x - ENTRY_HALF, z - ENTRY_HALF) && area.contains(x + ENTRY_HALF, z + ENTRY_HALF);
        }

        private void add(Map<Position, Ranked> ranked, BitSet nearby, Front front, GridPos foot,
                         int id, int run, double slope) {
            int x = foot.x() - run * front.nx(), z = foot.z() - run * front.nz();
            int dx = x - front.exit().x(), dz = z - front.exit().z();
            var box = front.bounds().translate(dx, dz);
            if (!strokeFits(x, z) || !area.contains(box.x0(), box.z0()) || !area.contains(box.x1() - 1, box.z1() - 1)) return;
            var entry = new RectInt(Math.min(x, foot.x()), Math.max(x, foot.x()) + 1,
                    Math.min(z, foot.z()), Math.max(z, foot.z()) + 1).expand(ENTRY_HALF);
            nearby.clear();
            collect(box, nearby);
            collect(entry, nearby);
            nearby.clear(id);
            int interference = 0;
            for (int i = nearby.nextSetBit(0); i >= 0; i = nearby.nextSetBit(i + 1)) {
                var line = segments.get(i).line();
                if (hits(line, box) || hits(line, entry)) interference++;
            }
            var site = new Site(dx, dz, foot, new CellSet.Cell(x, z), interference);
            var candidate = new Ranked(site, run + 4 * Math.abs(slope) + 12 * interference);
            ranked.merge(new Position(dx, dz, foot), candidate, (prior, next) -> prior.score() <= next.score() ? prior : next);
        }

        private void collect(RectInt box, BitSet result) {
            for (int z = bucket(box.z0()); z <= bucket(box.z1() - 1); z++) {
                for (int x = bucket(box.x0()); x <= bucket(box.x1() - 1); x++) {
                    var ids = buckets.get(CellSet.columnKey(x, z));
                    if (ids != null) for (int id : ids) result.set(id);
                }
            }
        }
    }

    private record Front(RectInt bounds, int nx, int nz, CellSet.Cell exit, int first, int[] depth) {
        static Front of(BuildingSite shape,CellSet publicExits) {
            int nx = shape.outward().getStepX(), nz = shape.outward().getStepZ();
            if (nx == 0 && nz == 0) return null;
            var sets = List.of(shape.projection(), shape.foundation(), shape.landing(), shape.opening(), shape.approach());
            int x0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE;
            int x1 = Integer.MIN_VALUE, z1 = Integer.MIN_VALUE;
            for (var cells : sets) {
                var extents = cells.bounds();
                if (extents.isEmpty()) continue;
                var b = extents.get();
                x0 = Math.min(x0, b.x0()); z0 = Math.min(z0, b.z0());
                x1 = Math.max(x1, b.x1()); z1 = Math.max(z1, b.z1());
            }
            var bounds = new RectInt(x0, x1, z0, z1);
            int first = nx == 0 ? x0 : z0;
            int[] depth = new int[nx == 0 ? bounds.width() : bounds.height()];
            Arrays.fill(depth, Integer.MIN_VALUE);
            // Only the frontmost occupied column in each lane can limit street setback.
            for (int i = 0; i < sets.size() - 1; i++) {
                for (var c : sets.get(i)) {
                    int lane = (nx == 0 ? c.x() : c.z()) - first;
                    depth[lane] = Math.max(depth[lane], c.x() * nx + c.z() * nz);
                }
            }
            var opening = shape.opening().bounds().orElseThrow();
            double mid = nx == 0 ? (opening.x0() + opening.x1() - 1) * .5 : (opening.z0() + opening.z1() - 1) * .5;
            CellSet.Cell exit = null;
            double best = Double.POSITIVE_INFINITY;
            int bestDepth = Integer.MIN_VALUE;
            for (var c : publicExits==null?shape.roadApproaches():publicExits) {
                if (publicExits==null && shape.landing().contains(c.x(), c.z())) continue;
                int lane = (nx == 0 ? c.x() : c.z()) - first;
                int v = c.x() * nx + c.z() * nz;
                boolean blocked = false;
                for (int i = Math.max(0, lane - ENTRY_HALF); i <= Math.min(depth.length - 1, lane + ENTRY_HALF); i++) {
                    if (depth[i] >= v) { blocked = true; break; }
                }
                if (blocked && publicExits==null) continue;
                if(publicExits!=null && (lane<0 || lane>=depth.length || v<opening.x0()*nx+opening.z0()*nz))continue;
                double gap = Math.abs(first + lane - mid);
                if (gap < best || gap == best && v > bestDepth) {
                    best = gap;
                    bestDepth = v;
                    exit = c;
                }
            }
            return exit == null ? null : new Front(bounds, nx, nz, exit, first, depth);
        }

        int along(int x, int z) { return nx == 0 ? x : z; }
        int out(int x, int z) { return x * nx + z * nz; }

        double clearance(double slope) {
            int u = along(exit.x(), exit.z()), v = out(exit.x(), exit.z());
            double max = 0;
            for (int i = 0; i < depth.length; i++) {
                if (depth[i] != Integer.MIN_VALUE) max = Math.max(max, depth[i] - v - slope * (first + i - u));
            }
            return max;
        }
    }

    private static int bucket(int coordinate) { return Math.floorDiv(coordinate, BUCKET); }

    private static boolean hits(Line2D line, RectInt box) {
        return line.intersects(box.x0() - STREET_RADIUS, box.z0() - STREET_RADIUS,
                box.width() - 1 + 2 * STREET_RADIUS, box.height() - 1 + 2 * STREET_RADIUS);
    }
}
