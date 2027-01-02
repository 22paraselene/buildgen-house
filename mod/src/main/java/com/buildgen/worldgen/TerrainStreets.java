package com.buildgen.worldgen;

import com.buildgen.geom.RectInt;
import com.buildgen.geom.CellSet;
import com.buildgen.plan.GridPos;
import java.awt.geom.Line2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Orders local street suggestions from the existing interpolated terrain; does not compile roads. */
final class TerrainStreets {
    private static final int CELL = PredictionGrid.STEP / 2;
    private static final int SPACING = 16;
    private static final int MAX_LINK = PredictionGrid.STEP + 8;
    private static final int EDGE_CLEARANCE = 5;
    private static final int ROAD_RADIUS = RoadRaster.STANDARD.street() / 2;
    private static final int[] SIDES = {-1, 1};

    record Link(GridPos a, GridPos b) {}
    private record Site(GridPos point, double penalty) {}
    private record Segment(int a, int b, double length, double score) {}

    private TerrainStreets() {}

    /** A must be an existing node or a previous B. A repeated B closes an optional block. */
    static List<Link> propose(PredictionGrid grid, RectInt area, VillageSkeleton.Plan base, int demand) {
        if (demand <= 0 || base.nodes().isEmpty()) return List.of();
        var center = base.roadPoint(base.nodes().getFirst());
        var buildings = new ArrayList<Rectangle2D>();
        var authored = CellSet.of();
        for (var plot : base.plots()) {
            if (RoadRaster.publicPlot(plot.request().role())) {
                authored = authored.union(RoadRaster.authoredColumns(plot.site()));
                continue;
            }
            var r = plot.bounds().expand(ROAD_RADIUS);
            var box = new Rectangle2D.Double(r.x0() - .5, r.z0() - .5, r.width(), r.height());
            buildings.add(box);
        }
        var sites = new ArrayList<Site>();
        for (var node : base.nodes()) sites.add(new Site(base.roadPoint(node), 0));
        int fixed = sites.size();
        var roads = new ArrayList<Link>();
        var graph = new ArrayList<Segment>();
        for (var edge : base.streets()) {
            graph.add(new Segment(edge.a(), edge.b(), edge.length(), 0));
            for (int i = 1; i < edge.path().size(); i++) roads.add(new Link(edge.path().get(i - 1), edge.path().get(i)));
        }
        if (area.width() <= 2 * EDGE_CLEARANCE || area.height() <= 2 * EDGE_CLEARANCE) return List.of();
        var interior = area.expand(-EDGE_CLEARANCE);
        // One offset site per half-step tile on flat terrain; alternate offsets are only for local relief/clearance.
        for (int z = Math.floorDiv(interior.z0(), CELL); z <= Math.floorDiv(interior.z1() - 1, CELL); z++) {
            for (int x = Math.floorDiv(interior.x0(), CELL); x <= Math.floorDiv(interior.x1() - 1, CELL); x++) {
                int h = (x * 0x1f123bb5) ^ (z * 0x5f356495);
                h = (h ^ (h >>> 16)) * 0x45d9f3b;
                int px = x * CELL + 7 + Math.floorMod(h, 11);
                int pz = z * CELL + 7 + Math.floorMod(h >>> 12, 11);
                Site best = null;
                for (int i = 0; i < 5; i++) {
                    int cx = px + (i == 1 ? -5 : i == 2 ? 5 : 0);
                    int cz = pz + (i == 3 ? -5 : i == 4 ? 5 : 0);
                    var point = ground(grid, interior, cx, cz);
                    if (point == null || blocked(buildings, point, point)
                            || !RoadRaster.publicCrossing(authored,point,point,RoadRaster.STANDARD.street(),null).isEmpty()
                            || sites.stream().anyMatch(s -> distance(s.point, point) < SPACING)
                            || roads.stream().anyMatch(r -> distanceTo(r, point) < SPACING / 2.0)) continue;
                    int dry = 0, relief = 0;
                    for (int dz : SIDES) for (int dx : SIDES) {
                        var flank = ground(grid, area, cx + 6 * dx, cz + 6 * dz);
                        if (flank == null || blocked(buildings, flank, flank)) continue;
                        dry++;
                        relief = Math.max(relief, Math.abs(flank.y() - point.y()));
                    }
                    double penalty = (4 - dry) * 4 + relief * 2 + (i == 0 ? 0 : 1)
                            + (grid.at(cx, cz).mixed() ? 3 : 0);
                    if (best == null || penalty < best.penalty) best = new Site(point, penalty);
                }
                if (best != null) sites.add(best);
            }
        }

        int size = sites.size();
        var options = new ArrayList<Segment>();
        double[][] lengths = new double[size][size];
        for (int i = 0; i < size; i++) for (int j = Math.max(i + 1, fixed); j < size; j++) {
            var a = sites.get(i).point;
            var b = sites.get(j).point;
            double len = distance(a, b);
            if (len > MAX_LINK || !inside(area, a, ROAD_RADIUS) || blocked(buildings, a, b)
                    || !RoadRaster.publicCrossing(authored,a,b,RoadRaster.STANDARD.street(),center).isEmpty()) continue;
            double cost = corridor(grid, area, a, b, len, buildings);
            var link = new Link(a, b);
            if (!Double.isFinite(cost) || !compatible(link, roads)) continue;
            lengths[i][j] = lengths[j][i] = len;
            options.add(new Segment(i, j, len, cost));
        }
        var local = options.stream().filter(s -> adjacent(s, lengths)).toList();
        boolean[] reached = new boolean[size];
        Arrays.fill(reached, 0, fixed, true);
        int[] degree = new int[size];
        for (var e : graph) { degree[e.a]++; degree[e.b]++; }
        var result = new ArrayList<Link>();
        int budget = Math.min(demand, 6) + 2;
        while (result.size() < budget) {
            var edge = next(local, sites, roads, reached, degree);
            if (edge == null) edge = next(options, sites, roads, reached, degree);
            if (edge == null) break;
            var link = link(edge, sites);
            result.add(link);
            roads.add(link);
            graph.add(edge);
            reached[edge.b] = true;
            degree[edge.a]++;
            degree[edge.b]++;
        }
        if (!result.isEmpty() && demand >= 4) {
            Segment best = null;
            double benefit = 0;
            for (var e : local) {
                if (e.a == 0 || !reached[e.a] || !reached[e.b] || degree[e.a] >= 3 || degree[e.b] >= 3
                        || !compatible(link(e, sites), roads)) continue;
                double detour = detour(e, graph, size);
                if (!Double.isFinite(detour)) continue;
                double saved = detour - e.length;
                double value = saved - e.score;
                if (saved >= Math.max(12, e.length * .5) && value > benefit) { best = e; benefit = value; }
            }
            if (best != null) result.add(link(best, sites));
        }
        return List.copyOf(result);
    }

    private static Segment next(List<Segment> options, List<Site> sites, List<Link> roads,
                                boolean[] reached, int[] degree) {
        Segment best = null;
        double score = Double.POSITIVE_INFINITY;
        double[] coverage = new double[sites.size()];
        for (int i = 0; i < sites.size(); i++) {
            if (reached[i]) continue;
            var p = sites.get(i).point;
            double nearest = 34;
            for (var road : roads) nearest = Math.min(nearest, distanceTo(road, p));
            for (int j = 0; j < sites.size(); j++)
                if (reached[j]) nearest = Math.min(nearest, distance(sites.get(j).point, p));
            coverage[i] = nearest;
        }
        for (var edge : options) {
            if (reached[edge.a] == reached[edge.b]) continue;
            int a = reached[edge.a] ? edge.a : edge.b;
            int b = a == edge.a ? edge.b : edge.a;
            if (degree[a] >= 3) continue;
            double value = edge.score + sites.get(b).penalty + degree[a] * 3 + (a == 0 ? degree[a] * 6 : 0)
                    - coverage[b] * .3;
            if (value >= score) continue;
            var directed = new Segment(a, b, edge.length, edge.score);
            if (!compatible(link(directed, sites), roads)) continue;
            best = directed;
            score = value;
        }
        return best;
    }

    private static boolean adjacent(Segment edge, double[][] lengths) {
        for (int k = 0; k < lengths.length; k++) {
            double a = lengths[edge.a][k], b = lengths[edge.b][k];
            if (a > 0 && b > 0 && Math.max(a, b) < edge.length * .96) return false;
        }
        return true;
    }

    private static double detour(Segment edge, List<Segment> graph, int count) {
        double[] distances = new double[count];
        Arrays.fill(distances, Double.POSITIVE_INFINITY);
        distances[edge.a] = 0;
        for (int i = 1; i < count; i++) {
            boolean changed = false;
            for (var e : graph) {
                if (distances[e.a] + e.length < distances[e.b]) { distances[e.b] = distances[e.a] + e.length; changed = true; }
                if (distances[e.b] + e.length < distances[e.a]) { distances[e.a] = distances[e.b] + e.length; changed = true; }
            }
            if (!changed) break;
        }
        return distances[edge.b];
    }

    private static double corridor(PredictionGrid grid, RectInt area, GridPos a, GridPos b,
                                   double len, List<Rectangle2D> buildings) {
        int run = Math.max(Math.abs(a.x() - b.x()), Math.abs(a.z() - b.z()));
        int rise = Math.abs(a.y() - b.y());
        if (rise > run - 2 * ROAD_RADIUS - 1) return Double.POSITIVE_INFINITY;
        int samples = (int) Math.ceil(len / 8);
        double earthwork = 0;
        int frontage = 0;
        for (int i = 1; i < samples; i++) {
            double t = (double) i / samples;
            int x = a.x() + (int) Math.round((b.x() - a.x()) * t);
            int z = a.z() + (int) Math.round((b.z() - a.z()) * t);
            var ground = ground(grid, area, x, z);
            if (ground == null) return Double.POSITIVE_INFINITY;
            earthwork += Math.abs(ground.y() - (a.y() + (b.y() - a.y()) * t));
            if (t < .2 || t > .8) continue;
            for (int side : SIDES) {
                int nx = x - (int) Math.round(side * 12 * (b.z() - a.z()) / len);
                int nz = z + (int) Math.round(side * 12 * (b.x() - a.x()) / len);
                var land = ground(grid, area, nx, nz);
                if (land != null && Math.abs(land.y() - ground.y()) <= 4 && !blocked(buildings, land, land)) frontage++;
            }
        }
        return 18 + Math.abs(len - 32) * .45 + rise * 2 + earthwork * 1.5 - 1.25 * frontage;
    }

    private static GridPos ground(PredictionGrid grid, RectInt area, int x, int z) {
        if (!area.contains(x, z) || !grid.supports(x, z)) return null;
        var h = grid.at(x, z);
        return grid.land(x, z, h) ? new GridPos(x, h.groundY(), z) : null;
    }

    private static boolean compatible(Link next, List<Link> roads) {
        for (var road : roads) {
            var joint = next.a.equals(road.a) || next.a.equals(road.b) ? next.a
                    : next.b.equals(road.a) || next.b.equals(road.b) ? next.b : null;
            if (joint != null) {
                var a = joint.equals(next.a) ? next.b : next.a;
                var b = joint.equals(road.a) ? road.b : road.a;
                double dot = (double) (a.x() - joint.x()) * (b.x() - joint.x())
                        + (double) (a.z() - joint.z()) * (b.z() - joint.z());
                if (dot > .65 * distance(joint, a) * distance(joint, b)) return false;
            } else if (Line2D.linesIntersect(next.a.x(), next.a.z(), next.b.x(), next.b.z(),
                    road.a.x(), road.a.z(), road.b.x(), road.b.z())
                    || Math.min(Math.min(distanceTo(road, next.a), distanceTo(road, next.b)),
                    Math.min(distanceTo(next, road.a), distanceTo(next, road.b))) < 2 * ROAD_RADIUS + 1) return false;
        }
        return true;
    }

    private static boolean blocked(List<Rectangle2D> buildings, GridPos a, GridPos b) {
        for (var box : buildings) if (box.intersectsLine(a.x(), a.z(), b.x(), b.z())) return true;
        return false;
    }

    private static boolean inside(RectInt area, GridPos p, int inset) {
        return area.contains(p.x() - inset, p.z() - inset) && area.contains(p.x() + inset, p.z() + inset);
    }

    private static double distance(GridPos a, GridPos b) { return Math.hypot(a.x() - b.x(), a.z() - b.z()); }

    private static double distanceTo(Link link, GridPos point) {
        return Line2D.ptSegDist(link.a.x(), link.a.z(), link.b.x(), link.b.z(), point.x(), point.z());
    }

    private static Link link(Segment edge, List<Site> sites) {
        return new Link(sites.get(edge.a).point, sites.get(edge.b).point);
    }
}
