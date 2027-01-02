package com.buildgen.worldgen;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.CellSet.Cell;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.GridPos;
import com.buildgen.plan.LocalPos;
import com.buildgen.preview.PlanPreviewRenderer;
import com.buildgen.preview.PreviewPaths;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.imageio.ImageIO;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.chunk.ProtoChunk;

final class StreetPreview {
    private static final Color PAGE = new Color(0xF7F4EC), INK = new Color(0x1B2D26), MUTED = new Color(0x43544A);
    private static final Color ROAD = new Color(0x303D42), ENTRY = new Color(0xE7AB50), COURT = new Color(0x9DA8B8);
    private static final Color DOOR = new Color(0xA93643), HOUSE = new Color(0x844D38), LANDMARK = new Color(0x61476D);
    private static final Color NODE = new Color(0x8AD4F1), WATER = new Color(0x87AEBE), NO_DATA = new Color(0xE4E6DA);
    private static final Color LOW = new Color(0x789B80), HIGH = new Color(0xE8D7AA);
    private static final int MARGIN = 48, MAP_TOP = 124, SIDEBAR = 350;

    private StreetPreview() {}

    record Stats(int roadCells, int junctions, int cycles, int diagonalSegments, int graphComponents,
                 int roadComponents, int reachableEntrances, int mainEntrances, int removed, int rerouted) {
        @Override public String toString() {
            return String.format(Locale.ROOT, "roadCells=%d junctions=%d cycles=%d diagonalSegments=%d "
                            + "graphComponents=%d roadComponents=%d reachableMainEntrances=%d/%d removed=%d rerouted=%d",
                    roadCells, junctions, cycles, diagonalSegments, graphComponents, roadComponents,
                    reachableEntrances, mainEntrances, removed, rerouted);
        }
    }

    record Inspection(Stats stats, CellSet road, RoadRaster.Coverage coverage, int[] degree) {}

    static Inspection inspect(VillageTrial.Published village) {
        var works = village.outdoors().works();
        var plan = works.plan();
        var raster = RoadRaster.compile(plan, RoadRaster.STANDARD);
        var road = cells(works.farmSite().roads().tiles().keySet());
        var plaza = plan.plots().stream().filter(p -> p.request().role() == VillageSkeleton.Role.CENTER)
                .findFirst().orElseThrow().access();
        var fromPlaza = road.floodFill4(plaza.x(), plaza.z());
        var publicRoad = raster.publicSurface().union(raster.square()).intersection(fromPlaza);
        var mainEntrances = 0;
        var reachable = 0;
        for (int i = 0; i < plan.plots().size(); i++) {
            var plot = plan.plots().get(i);
            if (!building(plot)) continue;
            mainEntrances++;
            var exit = plot.exit();
            var access = plot.access();
            var site = plot.site();
            var entrance = site.approach().union(site.opening()).floodFill4(exit.x(), exit.z());
            var connector = raster.entries().getOrDefault(i, CellSet.of()).intersection(fromPlaza);
            var route = connector.union(publicRoad).floodFill4(exit.x(), exit.z());
            if (!entrance.intersection(site.opening()).isEmpty() && route.contains(access.x(), access.z())
                    && publicRoad.contains(access.x(), access.z())) reachable++;
        }

        int n = plan.nodes().size();
        var degree = new int[n];
        var parent = new int[n];
        for (int i = 0; i < n; i++) parent[i] = i;
        int components = n, diagonals = 0;
        for (var edge : plan.streets()) {
            degree[edge.a()]++;
            degree[edge.b()]++;
            int a = root(parent, edge.a()), b = root(parent, edge.b());
            if (a != b) {
                parent[b] = a;
                components--;
            }
            var path = edge.path();
            for (int i = 1; i < path.size(); i++) {
                var u = path.get(i - 1);
                var v = path.get(i);
                if (u.x() != v.x() && u.z() != v.z()) diagonals++;
            }
        }
        // Only topology edges count toward E−V+C: adjacent tiles across a wide street are not graph cycles.
        int intersections = 0;
        for (int d : degree) if (d >= 3) intersections++;
        var stats = new Stats(road.size(), intersections, plan.streets().size() - n + components, diagonals,
                components, road.components4().size(), reachable, mainEntrances, plan.removed(), plan.rerouted());
        return new Inspection(stats, road, raster, degree);
    }

    private static int root(int[] parent, int v) {
        while (parent[v] != v) {
            parent[v] = parent[parent[v]];
            v = parent[v];
        }
        return v;
    }

    private static boolean building(VillageSkeleton.Plot plot) {
        return switch (plot.request().role()) {
            case HOUSE, LANDMARK -> true;
            default -> false;
        };
    }

    private static CellSet cells(Iterable<Cell> columns) {
        var out = CellSet.builder();
        for (var c : columns) out.add(new RectInt(c.x(), c.x() + 1, c.z(), c.z() + 1));
        return out.build();
    }

    private static boolean enabled(String name) {
        return name != null && "true".equals(System.getenv("BUILDGEN_STREET_PREVIEW"));
    }

    private static Path path(String name) { return PreviewPaths.resolve("village", "streets", name + ".png"); }

    static void clear(String name) {
        if (!enabled(name)) return;
        try {
            Files.deleteIfExists(path(name));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static void write(String name, String point, long seed, int target, int sampled,
                      VillageTrial.Published village, Inspection streets) {
        if (!enabled(name)) return;
        try {
            var file = path(name);
            Files.createDirectories(file.getParent());
            if (!ImageIO.write(render(point, seed, target, sampled, village, streets), "png", file.toFile()))
                throw new IOException("No PNG writer");
            System.out.println("STREET_PREVIEW " + file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static final List<String> PUBLIC_DETAILS=List.of("meeting_point","garden","fountain");

    static void clearPublicDetails() throws IOException {
        for (var id:PUBLIC_DETAILS) for (var file:List.of("iso.png","top.png","section.png","blocks.tsv"))
            Files.deleteIfExists(PreviewPaths.resolve("village","square","trial-public",id,file));
    }

    static void writePublicDetails(VillageTrial.Published village,Map<ChunkPos,ProtoChunk> chunks) throws IOException {
        for (var plot:village.outdoors().works().plan().plots()) {
            if (!PUBLIC_DETAILS.contains(plot.request().id())) continue;
            var site=plot.site();
            var box=site.projection().union(site.foundation()).union(site.approach()).bounds().orElseThrow();
            int bottom=site.groundY()-1;
            int top=site.blocks().stream().mapToInt(b->b.pos().y()).max().orElseThrow();
            var scene=new HashMap<LocalPos,BlockSpec>();
            var p=new BlockPos.MutableBlockPos();
            for (var c:CellSet.of(box)) {
                var chunk=java.util.Objects.requireNonNull(chunks.get(new ChunkPos(c.x()>>4,c.z()>>4)),c::toString);
                for (int y=bottom;y<=top;y++) {
                    var state=chunk.getBlockState(p.set(c.x(),y,c.z()));
                    if (state.isAir()) continue;
                    var props=new HashMap<String,String>();
                    for (var prop:state.getProperties()) props.put(prop.getName(),propertyValue(state,prop));
                    scene.put(new LocalPos(c.x()-box.x0(),y-bottom,box.z1()-1-c.z()),
                            BlockSpec.with(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString(),props));
                }
            }
            var id=plot.request().id();
            var out=PreviewPaths.resolve("village","square","trial-public",id);
            PlanPreviewRenderer.renderVillage(scene,out,box.width()/2,"Published origin seed 3 / "+id+" / actual blocks");
            System.out.println("PUBLIC_PREVIEW "+out);
        }
    }

    private static <T extends Comparable<T>> String propertyValue(BlockState state,Property<T> property) {
        return property.getName(state.getValue(property));
    }

    private record Frame(RectInt bounds, int scale) {
        int width() { return bounds.width() * scale; }
        int height() { return bounds.height() * scale; }
        int x(int worldX) { return MARGIN + (worldX - bounds.x0()) * scale; }
        int z(int worldZ) { return MAP_TOP + (worldZ - bounds.z0()) * scale; }
        int cx(int worldX) { return x(worldX) + scale / 2; }
        int cz(int worldZ) { return z(worldZ) + scale / 2; }
        void square(Graphics2D g, int x, int z) { g.fillRect(x(x), z(z), scale, scale); }
        void paint(Graphics2D g, Iterable<Cell> cells, Color color) {
            g.setColor(color);
            for (var c : cells) square(g, c.x(), c.z());
        }
    }

    private static BufferedImage render(String point, long seed, int target, int sampled,
                                        VillageTrial.Published village, Inspection streets) {
        var works = village.outdoors().works();
        var plan = works.plan();
        var grid = works.farmSite().grid();
        var samples = grid.columns().values().stream()
                .sorted(Comparator.comparingInt(TerrainSurvey.Sample::z).thenComparingInt(TerrainSurvey.Sample::x)).toList();
        var markers = new ArrayList<Cell>();
        for (var s : samples) markers.add(new Cell(s.x(), s.z()));
        var envelope = cells(markers).union(streets.road());
        for (var plot : plan.plots()) envelope = envelope.union(plot.site().projection());
        var bounds = envelope.bounds().orElseThrow().expand(7);
        var f = new Frame(bounds, Math.clamp(1150 / Math.max(bounds.width(), bounds.height()), 4, 8));
        int sidebarX = MARGIN + f.width() + 35;
        var image = new BufferedImage(sidebarX + SIDEBAR + MARGIN, Math.max(MAP_TOP + f.height() + 62,
                520 + plan.plots().size() * 22), BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(PAGE);
            g.fillRect(0, 0, image.getWidth(), image.getHeight());
            text(g, "PUBLISHED  /  PLAINS STREET NETWORK", MARGIN, 48, 29, Font.BOLD, INK);
            text(g, point + "  |  plan seed " + seed, MARGIN, 77, 15, Font.PLAIN, MUTED);
            text(g, "NORTH UP    /    16-BLOCK GRID    /    ORIGINAL TERRAIN ESTIMATE", MARGIN, 104, 12, Font.BOLD, MUTED);
            int min = samples.stream().filter(TerrainSurvey.Sample::valid).mapToInt(TerrainSurvey.Sample::floorY).min().orElse(0);
            int max = samples.stream().filter(TerrainSurvey.Sample::valid).mapToInt(TerrainSurvey.Sample::floorY).max().orElse(min);
            terrain(g, f, grid, min, max);

            f.paint(g, works.spaces().paving().keySet(), COURT);
            g.setColor(LANDMARK);
            for (var plot:plan.plots()) if (!building(plot)) for (var feature:plot.site().blocks())
                if (feature.pos().y()>=plot.site().groundY() && !feature.state().equals(BlockSpec.AIR)) f.square(g,feature.pos().x(),feature.pos().z());
            for (var p : plan.plots()) if (building(p)) {
                f.paint(g, p.site().projection(), p.request().role() == VillageSkeleton.Role.LANDMARK ? LANDMARK : HOUSE);
                f.paint(g, p.site().foundation().intersection(p.site().projection()),
                        p.request().role() == VillageSkeleton.Role.LANDMARK ? new Color(0xA686AA) : new Color(0xBF8162));
            }
            f.paint(g, streets.road(), ROAD);
            for (var entry : streets.coverage().entries().values()) f.paint(g, entry.intersection(streets.road()), ENTRY);
            for (var plot : plan.plots()) if (building(plot)) {
                f.paint(g, plot.site().approach(), ENTRY);
                f.paint(g, plot.site().opening(), DOOR);
            }
            for (var s : samples) support(g, f, s);
            for (int i = 0; i < plan.nodes().size(); i++) {
                var node = plan.nodes().get(i);
                boolean center = node.role() == VillageSkeleton.Role.CENTER;
                mark(g, f, node.point(), center ? 13 : streets.degree()[i] >= 3 ? 10 : 6, center ? PAGE : NODE);
            }
            for (int i = 0; i < plan.plots().size(); i++) {
                var p = plan.plots().get(i);
                var box = building(p) ? p.site().projection().bounds().orElseThrow() : p.bounds();
                int x = building(p) ? Math.floorDiv(box.x0() + box.x1() - 1, 2) : box.x0();
                int z = building(p) ? Math.floorDiv(box.z0() + box.z1() - 1, 2) : box.z0();
                badge(g, i + 1, f.cx(x), f.cz(z));
            }
            axes(g, f);
            sidebar(g, sidebarX, plan, streets.stats(), target, sampled, samples.size(), min, max);
            return image;
        } finally {
            g.dispose();
        }
    }

    private static void terrain(Graphics2D g, Frame f, PredictionGrid grid, int min, int max) {
        var b = f.bounds();
        var colors = new Color[max - min + 1];
        for (int i = 0; i < colors.length; i++) {
            double t = max == min ? 0.48 : (double) i / (max - min);
            colors[i] = new Color(blend(LOW.getRed(), HIGH.getRed(), t), blend(LOW.getGreen(), HIGH.getGreen(), t),
                    blend(LOW.getBlue(), HIGH.getBlue(), t));
        }
        for (int z = b.z0(); z < b.z1(); z++) for (int x = b.x0(); x < b.x1(); x++) {
            Color color = NO_DATA;
            if (grid.supports(x, z)) {
                var h = grid.at(x, z);
                if (!h.missing()) color = grid.land(x, z, h) ? colors[Math.clamp(h.groundY() - min, 0, colors.length - 1)] : WATER;
            }
            g.setColor(color);
            f.square(g, x, z);
        }
        g.setColor(new Color(0x34474A39, true));
        for (int x = b.x0(); x < b.x1(); x++) if ((x & 15) == 0)
            g.drawLine(f.x(x), MAP_TOP, f.x(x), MAP_TOP + f.height());
        for (int z = b.z0(); z < b.z1(); z++) if ((z & 15) == 0)
            g.drawLine(MARGIN, f.z(z), MARGIN + f.width(), f.z(z));
    }

    private static int blend(int a, int b, double t) { return (int) Math.round(a + (b - a) * t); }

    private static void support(Graphics2D g, Frame f, TerrainSurvey.Sample sample) {
        int x = f.cx(sample.x()), z = f.cz(sample.z());
        g.setColor(INK);
        g.fillRect(x - 4, z - 4, 9, 9);
        g.setColor(PAGE);
        g.fillRect(x - 2, z - 2, 5, 5);
        text(g, sample.valid() ? Integer.toString(sample.floorY()) : "?", x + 7, z - 5, 11, Font.BOLD, INK);
    }

    private static void mark(Graphics2D g, Frame f, GridPos p, int diameter, Color fill) {
        int x = f.cx(p.x()) - diameter / 2, z = f.cz(p.z()) - diameter / 2;
        g.setColor(INK);
        g.fillOval(x - 2, z - 2, diameter + 4, diameter + 4);
        g.setColor(fill);
        g.fillOval(x, z, diameter, diameter);
    }

    private static void badge(Graphics2D g, int index, int x, int z) {
        String number = Integer.toString(index);
        g.setColor(INK);
        g.fillRoundRect(x - 11, z - 9, 22, 18, 8, 8);
        text(g, number, x - (number.length() == 1 ? 4 : 8), z + 4, 12, Font.BOLD, PAGE);
    }

    private static void axes(Graphics2D g, Frame f) {
        var b = f.bounds();
        g.setColor(MUTED);
        g.setStroke(new BasicStroke(1));
        g.drawRect(MARGIN, MAP_TOP, f.width(), f.height());
        for (int x = b.x0(); x < b.x1(); x++) if (Math.floorMod(x, PredictionGrid.STEP) == 24)
            text(g, Integer.toString(x), f.x(x) - 13, MAP_TOP + f.height() + 19, 11, Font.PLAIN, MUTED);
        for (int z = b.z0(); z < b.z1(); z++) if (Math.floorMod(z, PredictionGrid.STEP) == 24)
            text(g, Integer.toString(z), 6, f.z(z) + 4, 11, Font.PLAIN, MUTED);
        text(g, "+X east  /  +Z south   |   Support labels show first air above ground", MARGIN,
                MAP_TOP + f.height() + 41, 12, Font.PLAIN, MUTED);
    }

    private static void sidebar(Graphics2D g, int x, VillageSkeleton.Plan plan, Stats s,
                                int target, int sampled, int supports, int min, int max) {
        int y = MAP_TOP + 15;
        text(g, "NETWORK", x, y, 15, Font.BOLD, INK);
        text(g, plan.plots().size() + " / " + target + " plots   |   " + s.roadCells() + " compiled road cells", x, y += 25, 15, Font.PLAIN, INK);
        text(g, s.junctions() + " junctions  /  " + s.cycles() + " graph cycles  /  " + s.diagonalSegments() + " diagonal segments",
                x, y += 21, 14, Font.PLAIN, INK);
        text(g, s.roadComponents() + " road  /  " + s.graphComponents() + " graph components", x, y += 21, 14, Font.PLAIN, INK);
        text(g, s.reachableEntrances() + " / " + s.mainEntrances() + " main entrances reachable", x, y += 21, 14, Font.PLAIN, INK);
        text(g, supports + " shown supports  /  " + sampled + " sampled columns", x, y += 21, 14, Font.PLAIN, INK);
        text(g, "MAP KEY", x, y += 35, 15, Font.BOLD, INK);
        y = key(g, x, y, ROAD, "Compiled road surface   /   3-block spec");
        y = key(g, x, y, ENTRY, "Dedicated connector / door approach");
        y = key(g, x, y, DOOR, "Main doorway / gate opening");
        y = key(g, x, y, HOUSE, "Actual building projection   /   purple: landmark");
        y = key(g, x, y, COURT, "Public paving   /   dark: built features");
        y = key(g, x, y, NODE, "Street node   /   larger: degree >= 3");
        y = key(g, x, y, WATER, "Predicted non-land   /   grey: unsupported");
        y += 24;
        g.setColor(LOW);
        g.fillRect(x, y - 11, 14, 12);
        g.setColor(HIGH);
        g.fillRect(x + 14, y - 11, 14, 12);
        text(g, "Interpolated dry ground: Y " + min + " to " + max, x + 36, y, 13, Font.PLAIN, INK);
        text(g, "PUBLISHED PLOTS", x, y += 34, 15, Font.BOLD, INK);
        for (int i = 0; i < plan.plots().size(); i++) {
            var p = plan.plots().get(i);
            text(g, String.format(Locale.ROOT, "%02d  %s", i + 1, p.request().id()), x, y += 22, 13, Font.PLAIN, INK);
            text(g, p.request().role() + "  Y " + p.site().groundY(), x + 208, y, 12, Font.PLAIN, MUTED);
        }
    }

    private static int key(Graphics2D g, int x, int y, Color color, String label) {
        y += 21;
        g.setColor(color);
        g.fillRect(x, y - 11, 14, 12);
        text(g, label, x + 23, y, 13, Font.PLAIN, INK);
        return y;
    }

    private static void text(Graphics2D g, String value, int x, int y, int size, int weight, Color color) {
        g.setFont(new Font(Font.SANS_SERIF, weight, size));
        g.setColor(color);
        g.drawString(value, x, y);
    }
}
