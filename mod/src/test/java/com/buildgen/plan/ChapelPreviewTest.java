package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.buildgen.config.ConfigLoader;
import com.buildgen.config.RoofConfig;
import com.buildgen.csg.CsgBuilding;
import com.buildgen.geom.CellSet;
import com.buildgen.preview.PlanPreviewRenderer;
import com.buildgen.preview.PreviewPaths;
import com.buildgen.preview.PlanPreviewRenderer.GridPanel;
import com.buildgen.preview.PlanPreviewRenderer.GridSlice;
import com.buildgen.style.StyleRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import net.minecraft.core.Direction;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.Test;

class ChapelPreviewTest {
    private static final String ID = "church";
    private static final Path OUTPUT = PreviewPaths.resolve("chapel-review");
    private static final Path REFERENCES = Path.of("..", "saves", "新的世界 (2)", "generated", "minecraft", "structures");
    private static final Comparator<LocalPos> CELL_ORDER = Comparator.comparingInt(LocalPos::forward)
            .thenComparingInt(LocalPos::y).thenComparingInt(LocalPos::right);

    private record Sample(BlockSpec state, GridPos source, String owner) {}

    private record Panel(String name, Map<LocalPos, Sample> cells) {
        Panel(String name) { this(name, new LinkedHashMap<>()); }

        void add(LocalPos at, Sample sample) { if (sample != null) cells.put(at, sample); }

        GridPanel grid() {
            return new GridPanel(name, cells.entrySet().stream()
                    .collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().state())));
        }
    }

    private record Built(long seed, GenerationContext context, HouseGenerator.HouseAssembly house,
            RoofPlan roof, Map<GridPos, WorldIntent> blocks) {
        Sample sample(int x, int y, int z, String owner, Direction across, Direction depth) {
            int floor = house.ground().floor().floorY();
            var at = context.orientation().toWorld(context.origin(),
                    new LocalPos(x, y - floor, z + HouseBlockPlanner.FORWARD_OFFSET));
            var block = blocks.get(at);
            if (block == null || air(block.state()) || owner != null && !block.owner().equals(owner)) return null;
            return new Sample(normalize(block.state(), context.orientation().toWorldDirection(across),
                    context.orientation().toWorldDirection(depth)), at, block.owner());
        }
    }

    @Test
    void drawReferenceAndCompiledChapel() throws IOException {
        assumeTrue(Files.isRegularFile(REFERENCES.resolve("example_church.nbt")),
                "Local Minecraft reference saves are needed for the offline review");
        var one = readNbt("1.nbt");
        var two = readNbt("2.nbt");
        var three = readNbt("3.nbt");
        var four = readNbt("4.nbt");
        var church = readNbt("example_church.nbt");
        var built = List.of(build(0), build(1), build(7));
        var report = new Review();
        var towers = new LinkedHashMap<TowerPlan.Kind, Panel>();
        for (Built b : built) {
            var sites = b.house().ground().towers().sites();
            for (int i = 0; i < sites.size(); i++) {
                var site = sites.get(i);
                if (!towers.containsKey(site.kind())) towers.put(site.kind(), tower(b, site, i));
            }
        }
        assertTrue(towers.keySet().containsAll(EnumSet.allOf(TowerPlan.Kind.class)));
        var towerRef = new Panel("1.nbt");
        one.forEach((pos, state) -> towerRef.add(new LocalPos(pos.x() - 2, pos.y(), pos.z() - 2),
                new Sample(state, pos, "1.nbt")));
        var towerPanels = List.of(towerRef, towers.get(TowerPlan.Kind.ROOF), towers.get(TowerPlan.Kind.WALL),
                towers.get(TowerPlan.Kind.FLANK));
        if (Files.isRegularFile(REFERENCES.resolve("10.nbt"))) {
            var ref = readNbt("10.nbt");
            var b = built.stream().filter(h -> h.house().ground().towers().sites().stream()
                    .anyMatch(s -> s.kind() == TowerPlan.Kind.WALL)).findFirst().orElseThrow();
            var site = b.house().ground().towers().sites().stream().filter(s -> s.kind() == TowerPlan.Kind.WALL)
                    .findFirst().orElseThrow();
            var panel = new Panel("Compiled room to tower");
            var example = new Panel("10.nbt - ladder and central bell");
            var towardRoom = Orientation.directionOf(site.outside()).getOpposite();
            var tangent = towardRoom.getCounterClockWise();
            for (int i = -1; i <= 3; i++) for (int y = 0; y <= 30; y++) {
                var p = site.entranceCell(i);
                panel.add(new LocalPos(i, y, 0), b.sample(p.x0(), b.house().ground().floor().floorY() + y, p.z0(),
                        null, towardRoom, tangent));
            }
            for (var e : ref.entrySet()) if (e.getKey().z() == 2) {
                var p = e.getKey();
                example.add(new LocalPos(p.x() - 2, p.y(), 0), new Sample(e.getValue(), p, "10.nbt"));
            }
            PlanPreviewRenderer.renderGrids(OUTPUT, "tower-doorway-10.png", "Wall tower - continuous doorway and shaft",
                    List.of(new GridSlice(false, 0, "Outside left / room right")), List.of(example.grid(), panel.grid()),
                    List.of("The reference is shorter; the compiled host wall is the column at X=2."));
        }
        report.draw("tower-base", "Tower foot, platform and bell level", List.of(
                new GridSlice(true, 0, "Y=0  Foot (roof tower sampled per roof column)"),
                new GridSlice(true, 1, "Y=1  Upper platform / corner posts"),
                new GridSlice(true, 2, "Y=2  Bell chamber")), towerPanels,
                List.of("Wall and flank upper platforms are the rows below their bell chamber, not their floor plates."));
        report.draw("tower-crown", "Tower crown, layer by layer", List.of(
                new GridSlice(true, 3, "Y=3  5 x 5 eave"), new GridSlice(true, 4, "Y=4  Inner slopes"),
                new GridSlice(true, 5, "Y=5  Full tile"), new GridSlice(true, 6, "Y=6  Tile wall"),
                new GridSlice(true, 7, "Y=7  Iron pin")), towerPanels, List.of());

        Built nave = built.getFirst();
        report.draw("main-gable", "Main hall gable C", List.of(new GridSlice(false, 0, "C / 2.nbt Z=1")),
                List.of(section("2.nbt", two, 0, 16, 8, 0, 1, 1, 0),
                        roof(nave, piece(nave, "primary"), -1, List.of("C"))),
                List.of("Reference width 17; actual centered without stretching. Y=0 is the corresponding roof base."));

        Built cross = built.stream().filter(b -> b.roof().authoredPieces().stream()
                .anyMatch(p -> p.id().equals("cross"))).findFirst().orElseThrow();
        report.draw("cross-gable", "Second hall gable and ordinary roof", List.of(
                new GridSlice(false, 0, "C / NBT Z=1"), new GridSlice(false, 1, "B / NBT Z=2"),
                new GridSlice(false, 2, "B / NBT Z=3")),
                List.of(section("4.nbt target", four, 0, 12, 5, 9, 1, 1, 2),
                        roof(cross, piece(cross, "cross"), -1, List.of("C", "B", "B")),
                        section("3.nbt earlier", three, 0, 12, 5, 9, 1, 1, 2)),
                List.of("The reference center is NBT X=5; X=11 and 12 lie beyond the reference roof.",
                        "The third panel records the earlier reference, not another generated seed."));

        var aisle = built.stream().flatMap(b -> b.roof().authoredPieces().stream()
                .filter(p -> p.profile().id().equals("aisle_slope") && p.frame().x0() < piece(b, "primary").frame().x0())
                .map(p -> Map.entry(b, p)))
                .min(Comparator.comparingInt(pair -> Math.abs(pair.getValue().frame().width() - 5))).orElseThrow();
        report.draw("aisle-gable", "Left aisle: outer eave to high wall", List.of(
                new GridSlice(false, 0, "C / example_church Z=17"), new GridSlice(false, 1, "B / example_church Z=16")),
                List.of(section("example_church.nbt", church, 0, 4, 0, 5, 17, -1, 1),
                        roof(aisle.getKey(), aisle.getValue(), 0, List.of("C", "B"))),
                List.of("Five reference columns start at the low eave; near the high end the NBT also contains main-hall blocks.",
                        "Actual panels show compiled roof owner only; measurements never rescale the section."));

        report.draw("vestibule-gable", "Entrance hall: gable and inside roof", List.of(
                new GridSlice(false, 0, "C / example_church Z=29"), new GridSlice(false, 1, "B / example_church Z=28"),
                new GridSlice(false, 2, "B / example_church Z=27")),
                List.of(section("example_church.nbt", church, 8, 16, 12, 4, 29, -1, 2),
                        roof(nave, piece(nave, "vestibule"), -1, List.of("C", "B", "B"))),
                List.of("Three outer rows only. The authored C0 at the host wall is not equated to a reference B row."));
        drawContextViews(nave, cross, aisle.getKey(), aisle.getValue());
        report.write();
    }

    private static void drawContextViews(Built nave, Built cross, Built aisleHouse, RoofPlan.Authored aisle) throws IOException {
        for (var pair : List.of(Map.entry(nave, piece(nave, "primary")), Map.entry(cross, piece(cross, "cross")),
                Map.entry(aisleHouse, aisle))) {
            var p = pair.getValue();
            String id = p.profile().id();
            var panel = roof(pair.getKey(), p, -1, List.of("C", "B"), true);
            PlanPreviewRenderer.renderGrids(OUTPUT, id + "-context.png", p.id() + " - final blocks including facade",
                    List.of(new GridSlice(false, -1, "Outside facade"), new GridSlice(false, 0, "Gable C"),
                            new GridSlice(false, 1, "Adjacent slope B")), List.of(panel.grid()), List.of("Y=0: roof baseline"));
        }
        var panels = new ArrayList<GridPanel>();
        for (Built b : List.of(cross, build(7))) for (var bay : b.house().ground().compositionArcades()) {
            var wall = bay.walls().getFirst();
            if (wall.spans().isEmpty()) continue;
            var panel = new Panel("Seed " + b.seed() + " / " + wall.sideRoom() + " "
                    + wall.spans().stream().map(BayPlan.Span::width).toList());
            var across = bay.axis() == RoofConfig.RidgeAxis.X ? Direction.EAST : Direction.SOUTH;
            for (int u = wall.start() + 1; u < wall.end(); u++) for (int y = 0; y <= 10; y++) {
                panel.add(new LocalPos(u - (wall.start() + wall.end()) / 2, y, 0),
                        b.sample(bay.x(wall.x(), u), b.house().ground().floor().floorY() + y, bay.z(wall.x(), u),
                                null, across, across.getClockWise()));
            }
            panels.add(panel.grid());
        }
        PlanPreviewRenderer.renderGrids(OUTPUT, "composition-arcades.png", "Adaptive chapel arcades",
                List.of(new GridSlice(false, 0, "Final compiled shared walls")), panels, List.of("Y=0: floor"));
    }

    private static Map<GridPos, BlockSpec> readNbt(String file) throws IOException {
        var doc = NbtIo.readCompressed(REFERENCES.resolve(file), NbtAccounter.unlimitedHeap());
        var palette = doc.getList("palette", Tag.TAG_COMPOUND);
        var states = new ArrayList<BlockSpec>();
        for (int i = 0; i < palette.size(); i++) {
            var entry = palette.getCompound(i);
            var props = entry.getCompound("Properties");
            var state = new TreeMap<String, String>();
            props.getAllKeys().forEach(key -> state.put(key, props.getString(key)));
            states.add(BlockSpec.with(entry.getString("Name"), state));
        }
        var blocks = doc.getList("blocks", Tag.TAG_COMPOUND);
        var result = new LinkedHashMap<GridPos, BlockSpec>();
        for (int i = 0; i < blocks.size(); i++) {
            var entry = blocks.getCompound(i);
            var pos = entry.getList("pos", Tag.TAG_INT);
            var state = states.get(entry.getInt("state"));
            if (!air(state)) result.put(new GridPos(pos.getInt(0), pos.getInt(1), pos.getInt(2)), state);
        }
        assertFalse(result.isEmpty(), file);
        return result;
    }

    private static boolean air(BlockSpec state) {
        return switch (state.id()) {
            case "minecraft:air", "minecraft:cave_air", "minecraft:void_air", "minecraft:structure_void" -> true;
            default -> false;
        };
    }

    private static Built build(long seed) {
        var config = BuildingBlueprintRegistry.configFor(ID);
        var context = new GenerationContext(ID, config.category(), config.styleId(), seed, new GridPos(0, 64, 0),
                Direction.NORTH, StyleRegistry.find(config.styleId()).orElseThrow());
        var runtime = new GenerationRuntime(GenerationRuntime.defaults().blocks(),
                ConfigLoader.loadBundledStateMappings(), ConfigLoader.loadBundledColors());
        var house = HouseGenerator.assemble(context, LightEmissionResolver.NONE, runtime);
        var g = house.ground();
        var f = g.floor();
        var levels = StoreyLevels.singleStorey(f.floorY(), g.program().storeyHeight());
        var optional = config.rules().layout().compositionGroups().stream().flatMap(group -> group.choices().stream())
                .flatMap(choice -> choice.members().stream()).collect(Collectors.toSet());
        var roof = RoofCatalog.generate(config.roof(), new RoofCatalog.RoofRequest(f.rooms(), CsgBuilding.of(f).solidXZ(),
                CellSet.of(), levels.wallTopY(), g.rootSeed(), null, house.groundShell().wallCells(),
                config.roof().gableWindows(), g.bays(), g.compositionHosts(), optional, g.aisles()));
        var blocks = BlockIntentCompiler.compile(house.plan(), context).stream()
                .collect(Collectors.toMap(WorldIntent::pos, w -> w));
        return new Built(seed, context, house, roof, blocks);
    }

    private static Panel tower(Built b, TowerPlan.Site site, int number) {
        var kind = site.kind();
        String name = kind.name().toLowerCase(Locale.ROOT);
        String owner = "component.vertical_attachment." + name + "." + number;
        var panel = new Panel("seed " + b.seed() + " / " + name);
        int top = b.blocks().values().stream().filter(w -> w.owner().equals(owner))
                .mapToInt(w -> w.pos().y()).max().orElseThrow() - b.context().origin().y() + b.house().ground().floor().floorY();
        int floor = b.house().ground().floor().floorY();
        int cx = site.frame().x0() + 1, cz = site.frame().z0() + 1;
        var depth = Orientation.directionOf(site.outside());
        if (kind != TowerPlan.Kind.WALL) depth = depth.getOpposite();
        var across = depth.getCounterClockWise();
        var surfaces = RoofSurfaceIndex.of(b.roof());
        for (int z = -2; z <= 2; z++) for (int x = -2; x <= 2; x++) {
            int px = cx + x * across.getStepX() + z * depth.getStepX();
            int pz = cz + x * across.getStepZ() + z * depth.getStepZ();
            for (int y = 0; y < 8; y++) {
                int sourceY = top - 7 + y;
                if (y == 0) {
                    if (kind == TowerPlan.Kind.ROOF) {
                        if (!site.frame().contains(px, pz)) continue;
                        sourceY = surfaces.surfaceY(px, pz).orElseThrow();
                    } else sourceY = floor;
                }
                panel.add(new LocalPos(x, y, z), b.sample(px, sourceY, pz, owner, across, depth));
            }
        }
        assertFalse(panel.cells().isEmpty(), owner);
        return panel;
    }

    private static RoofPlan.Authored piece(Built b, String id) {
        return b.roof().authoredPieces().stream().filter(p -> p.id().equals(id)).findFirst().orElseThrow();
    }

    private static Panel roof(Built b, RoofPlan.Authored p, int fixedOrigin, List<String> requested) {
        return roof(b, p, fixedOrigin, requested, false);
    }

    private static Panel roof(Built b, RoofPlan.Authored p, int fixedOrigin, List<String> requested, boolean context) {
        var panel = new Panel("seed " + b.seed() + " / " + p.id());
        var frame = p.frame();
        boolean xRidge = p.profile().ridgeAxis() == RoofConfig.RidgeAxis.X;
        int width = xRidge ? frame.height() : frame.width();
        int origin = fixedOrigin < 0 ? width / 2 : fixedOrigin;
        int start = p.sequence().indexOf("C");
        int end = p.sequence().lastIndexOf("C");
        assertTrue(start >= 0, p.id());
        int step = 1;
        if (start != end && switch (p.id()) {
            case "primary" -> true;
            case "cross" -> sharedEnd(b, p, start) > sharedEnd(b, p, end);
            default -> false;
        }) {
            start = end;
            step = -1;
        } else if (start == p.sequence().size() - 1) step = -1;
        Direction along = xRidge ? Direction.EAST : Direction.SOUTH;
        Direction across = xRidge ? Direction.SOUTH : Direction.EAST;
        Direction depth = step == 1 ? along : along.getOpposite();
        int at = start;
        if (context) addContext(b, p, panel, start - step, -1, origin, width, across, depth);
        for (int z = 0; z < requested.size(); z++) {
            String section = requested.get(z);
            while (at >= 0 && at < p.sequence().size() && !p.sequence().get(at).equals(section)) at += step;
            assertTrue(at >= 0 && at < p.sequence().size(), p.id() + " has no " + section + " at comparison row " + z);
            if (context) {
                addContext(b, p, panel, at, z, origin, width, across, depth);
                at += step;
                continue;
            }
            for (var entry : p.columns().entrySet()) {
                int dx = entry.getKey().x() - frame.x0(), dz = entry.getKey().z() - frame.z0();
                if ((xRidge ? dx : dz) != at) continue;
                for (var row : entry.getValue()) {
                    int y = row.y() - p.baseY();
                    if (y < 0) continue;
                    panel.add(new LocalPos((xRidge ? dz : dx) - origin, y, z),
                            b.sample(entry.getKey().x(), row.y(), entry.getKey().z(), "roof", across, depth));
                }
            }
            at += step;
        }
        assertFalse(panel.cells().isEmpty(), p.id());
        return panel;
    }

    private static void addContext(Built b, RoofPlan.Authored p, Panel panel, int at, int depthIndex,
            int origin, int width, Direction across, Direction depth) {
        boolean xRidge = p.profile().ridgeAxis() == RoofConfig.RidgeAxis.X;
        for (int u = -1; u <= width; u++) for (int y = -3; y <= 12; y++) {
            panel.add(new LocalPos(u - origin, y, depthIndex), b.sample(p.frame().x0() + (xRidge ? at : u),
                    p.baseY() + y, p.frame().z0() + (xRidge ? u : at), null, across, depth));
        }
    }

    private static int sharedEnd(Built b, RoofPlan.Authored p, int along) {
        var frame = p.frame();
        return (int) IntStream.range(frame.z0(), frame.z1()).filter(z -> b.roof().authoredPieces().stream()
                .anyMatch(other -> other != p && other.frame().contains(frame.x0() + along, z))).count();
    }

    private static Panel section(String name, Map<GridPos, BlockSpec> blocks, int minX, int maxX, int center,
            int baseY, int startZ, int step, int lastDepth) {
        var panel = new Panel(name);
        blocks.forEach((p, state) -> {
            int z = (p.z() - startZ) * step;
            if (p.x() >= minX && p.x() <= maxX && p.y() >= baseY && z >= 0 && z <= lastDepth) {
                panel.add(new LocalPos(p.x() - center, p.y() - baseY, z),
                        new Sample(normalize(state, Direction.EAST, step > 0 ? Direction.SOUTH : Direction.NORTH), p, name));
            }
        });
        for (int x : new int[] {minX, maxX}) {
            panel.cells().putIfAbsent(new LocalPos(x - center, 0, 0), new Sample(BlockSpec.AIR, null, name));
        }
        return panel;
    }

    private static BlockSpec normalize(BlockSpec state, Direction across, Direction depth) {
        Map<String, String> directions = Map.of(across.getSerializedName(), "east",
                across.getOpposite().getSerializedName(), "west", depth.getSerializedName(), "south",
                depth.getOpposite().getSerializedName(), "north");
        var properties = new TreeMap<String, String>();
        state.properties().forEach((key, value) -> {
            if (key.equals("facing")) value = directions.getOrDefault(value, value);
            if (key.equals("axis") && (value.equals("x") || value.equals("z"))) {
                value = across.getAxis().getName().equals(value) ? "x" : "z";
            }
            properties.put(directions.getOrDefault(key, key), value);
        });
        return BlockSpec.with(state.id(), properties);
    }

    private static final class Review {
        private final List<String> details = new ArrayList<>(List.of("view\tactual_or_earlier\tkind\tx\ty\tz\treference_xyz\tactual_xyz\treference_state\tactual_state\tactual_owner"));
        private final List<String> summary = new ArrayList<>(List.of("view\tcomparison\tmissing\textra\tstate\tidentical\tsame_with_unspecified_literal_properties"));

        void draw(String id, String title, List<GridSlice> slices, List<Panel> panels, List<String> notes) throws IOException {
            PlanPreviewRenderer.renderGrids(OUTPUT, id + ".png", title, slices,
                    panels.stream().map(Panel::grid).toList(), notes);
            var reference = panels.getFirst();
            for (var actual : panels.subList(1, panels.size())) {
                var coords = new TreeSet<>(CELL_ORDER);
                coords.addAll(reference.cells().keySet());
                coords.addAll(actual.cells().keySet());
                int missing = 0, extra = 0, state = 0, identical = 0, unspecified = 0;
                for (var cell : coords) {
                    if (slices.stream().noneMatch(slice -> (slice.horizontal() ? cell.y() : cell.forward()) == slice.fixed())) continue;
                    var ref = reference.cells().get(cell);
                    var got = actual.cells().get(cell);
                    if (ref != null && air(ref.state())) ref = null;
                    if (got != null && air(got.state())) got = null;
                    if (ref == null && got == null) continue;
                    String kind;
                    if (ref == null) { kind = "extra"; extra++; }
                    else if (got == null) { kind = "missing"; missing++; }
                    else if (!ref.state().equals(got.state()) && ref.state().id().equals(got.state().id())
                            && ref.state().properties().entrySet().containsAll(got.state().properties().entrySet())) {
                        kind = "unspecified"; unspecified++;
                    }
                    else if (!ref.state().equals(got.state())) { kind = "state"; state++; }
                    else { identical++; continue; }
                    details.add(String.join("\t", id, actual.name(), kind, "" + cell.right(), "" + cell.y(), "" + cell.forward(),
                            coord(ref), coord(got), value(ref), value(got), got == null ? "" : got.owner()));
                }
                summary.add(String.join("\t", id, actual.name(), "" + missing, "" + extra, "" + state, "" + identical, "" + unspecified));
            }
        }

        void write() throws IOException {
            Files.write(OUTPUT.resolve("differences.tsv"), details);
            Files.write(OUTPUT.resolve("summary.tsv"), summary);
        }

        private static String coord(Sample b) {
            return b == null ? "" : b.source().x() + "," + b.source().y() + "," + b.source().z();
        }

        private static String value(Sample b) {
            return b == null ? "" : b.state().id() + b.state().properties();
        }
    }
}
