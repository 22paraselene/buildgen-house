package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.ConfigException;
import com.buildgen.config.ConfigLoader;
import com.buildgen.csg.CsgBuilding;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class ParametricArchTest {
    private static final List<Integer> SPANS = List.of(9, 10, 13, 16, 19);
    private static final Map<Character, Integer> SHAPES = Map.of('M', 15, '■', 3, '□', 12,
            '→', 7, '←', 11, '⇒', 13, '⇐', 14);

    private record Generated(GenerationContext context, RoofPlan roof, Map<GridPos, WorldIntent> world,
            int floorY) {
        WorldIntent at(int x, int y, int z) {
            return world.get(context.orientation().toWorld(context.origin(),
                    new LocalPos(x, y - floorY, z + HouseBlockPlanner.FORWARD_OFFSET)));
        }
    }

    private record Cell(int x, int y, char glyph, int mask, int actualMask) {}
    private record Half(int x, int y) {}

    @Test
    void everyHallSpanFromNineThroughNineteenHasAConnectedArchBand() throws IOException {
        var rows = new ArrayList<>(List.of("span\tx\ty\tmask\tglyph"));
        Set<Integer> used = new HashSet<>();
        for (int span = 9; span <= 19; span++) {
            var fixture = fixture(span);
            Generated result = build(fixture, Direction.NORTH);
            List<Cell> cells = arch(result);
            assertEquals(cells, arch(build(fixture, Direction.NORTH)), "same input renders the same arch");
            verifyBand(span, cells, profile(fixture));
            for (Cell cell : cells) {
                used.add(cell.actualMask());
                if (SPANS.contains(span)) {
                    rows.add(span + "\t" + cell.x() + "\t" + cell.y() + "\t" + cell.actualMask() + "\t" + cell.glyph());
                }
            }
            verifyHandDrawnParts(result, span, cells);
        }
        Path output = Path.of("build", "tmp", "arch-review.tsv");
        Files.createDirectories(output.getParent());
        Files.write(output, rows, StandardCharsets.UTF_8);
        assertTrue(used.stream().anyMatch(mask -> mask == 3 || mask == 12));
        assertTrue(used.stream().anyMatch(mask -> mask == 7 || mask == 11));
        assertTrue(used.stream().anyMatch(mask -> mask == 13 || mask == 14));
    }

    @Test
    void statesRotateAndKeepTheSameHalfCellCollisionOnBothRidgeAxes() throws IOException {
        var fixture = fixture(13);
        List<Cell> reference = arch(build(fixture, Direction.NORTH));
        for (String axis : List.of("Z", "X")) {
            profile(fixture).addProperty("ridgeAxis", axis);
            dimension(fixture).addProperty("width", axis.equals("Z") ? 13 : 8);
            dimension(fixture).addProperty("depth", axis.equals("Z") ? 8 : 13);
            for (Direction facing : List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST)) {
                assertEquals(reference, arch(build(fixture, facing)));
            }
        }
    }

    @Test
    void changingNormalizedCurveChangesTheShapeWithoutChangingTheSpan() throws IOException {
        var fixture = fixture(16);
        List<Cell> defaultCurve = arch(build(fixture, Direction.NORTH));
        archConfig(fixture).add("curve", JsonParser.parseString("[[0,0],[0.25,0.28],[0.5,0.54],[0.75,0.8],[1,1]]"));
        List<Cell> alternative = arch(build(fixture, Direction.NORTH));
        assertFalse(defaultCurve.equals(alternative));
        verifyBand(16, alternative, profile(fixture));
    }

    @Test
    void incompatibleSizesAndConflictingSolidGlyphsAreDiagnosedWithoutFallbackFill() throws IOException {
        var narrow = fixture(9);
        archConfig(narrow).addProperty("inset", 5);
        var noFit = assertThrows(PlanValidationException.class, () -> build(narrow, Direction.NORTH));
        assertTrue(noFit.getMessage().contains("arch slice 'voussoirs'") && noFit.getMessage().contains("net span 1"));

        var impossible = fixture(9);
        archConfig(impossible).add("curve", JsonParser.parseString("[[0,0],[0.15,0.35],[0.42,0.72],[0.72,0.90],[1,1]]"));
        var gap = assertThrows(PlanValidationException.class, () -> build(impossible, Direction.NORTH));
        assertTrue(gap.getMessage().contains("no connected half-cell fit at column"), gap.getMessage());

        var collision = fixture(13);
        profile(collision).getAsJsonObject("slices").getAsJsonObject("crown_mark").addProperty("baseY", -5);
        var closed = assertThrows(PlanValidationException.class, () -> build(collision, Direction.NORTH));
        assertTrue(closed.getMessage().contains("section 'A' arch slice 'voussoirs'")
                && closed.getMessage().contains("conflicting glyphs at column"));

        var wrongShape = fixture(13);
        archConfig(wrongShape).getAsJsonObject("glyphs").addProperty("bottomLeft", "←");
        var invalid = assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(wrongShape.toString()));
        assertTrue(invalid.getMessage().contains("shape mask"));
    }

    @Test
    void archFitsOnlyTheSelectedActualFrameAndIsNotNeededByUnselectedHalfFaceSections() throws IOException {
        var fixture = fixture(13);
        archConfig(fixture).add("curve", JsonParser.parseString("[[0,0],[0.15,0.35],[0.42,0.72],[0.72,0.90],[1,1]]"));
        profile(fixture).add("ridge", JsonParser.parseString("[6,7]"));
        var parsed = ConfigLoader.parseBuilding(fixture.toString()).roof().rooms().get("nave");
        var skinOnly = new com.buildgen.config.RoomRoofProfile.Sequence(java.util.Collections.nCopies(10, "B"), List.of(), List.of());
        var half = parsed.compile(5, 10, com.buildgen.config.RoofConfig.Part.LEFT, skinOnly);
        assertEquals(Set.of("B"), half.sections().keySet());
        assertTrue(half.sections().get("B").stream().noneMatch(cell -> SHAPES.containsKey(cell.glyph())));
        assertFalse(arch(build(fixture, Direction.NORTH)).isEmpty(), "larger actual frame fits even if the source grid width does not");

        var huge = fixture(9);
        dimension(huge).addProperty("width", 100_000_000);
        var error = assertThrows(PlanValidationException.class, () -> build(huge, Direction.NORTH));
        assertTrue(error.getMessage().contains("exceeds the generation site"));
    }

    private static List<Cell> arch(Generated result) {
        var roof = result.roof().authored();
        RectInt r = roof.frame();
        boolean xRidge = roof.profile().ridgeAxis().name().equals("X");
        int at = roof.sequence().indexOf("A");
        List<Cell> cells = new ArrayList<>();
        for (int col = 1; col < (xRidge ? r.height() : r.width()) - 1; col++) {
            int x = r.x0() + (xRidge ? at : col);
            int z = r.z0() + (xRidge ? col : at);
            var band = roof.columns().get(new RoofPlan.Column(x, z)).stream()
                    .filter(cell -> SHAPES.containsKey(cell.glyph())).sorted(java.util.Comparator.comparingInt(RoofPlan.AuthoredCell::y));
            int outColumn = col - 1;
            band.forEach(cell -> {
                WorldIntent block = result.at(x, cell.y(), z);
                assertNotNull(block);
                assertEquals("roof", block.owner());
                int actual = mask(block, result.context().orientation().toWorldDirection(xRidge ? Direction.SOUTH : Direction.EAST));
                assertEquals(SHAPES.get(cell.glyph()), actual, "planned glyph survives actual state mapping");
                cells.add(new Cell(outColumn, cell.y() - roof.baseY(), cell.glyph(), SHAPES.get(cell.glyph()), actual));
            });
        }
        return List.copyOf(cells);
    }

    private static int mask(WorldIntent block, Direction towardRight) {
        var props = block.state().properties();
        if (props.containsKey("type")) return props.get("type").equals("top") ? 12 : 3;
        if (!props.containsKey("half")) return 15;
        assertEquals("straight", props.get("shape"));
        var facing = Direction.byName(props.get("facing"));
        assertTrue(facing == towardRight || facing == towardRight.getOpposite());
        return props.get("half").equals("top") ? facing == towardRight ? 14 : 13
                : facing == towardRight ? 11 : 7;
    }

    private static void verifyBand(int span, List<Cell> cells, JsonObject profile) {
        Set<Half> filled = new HashSet<>();
        for (Cell cell : cells) for (int i = 0; i < 4; i++) if ((cell.mask() & 1 << i) != 0) {
            filled.add(new Half(2 * cell.x() + i % 2, 2 * cell.y() + i / 2));
        }
        var spec = profile.getAsJsonObject("slices").getAsJsonObject("voussoirs").getAsJsonObject("arch");
        for (int x = 0; x < span * 2; x++) {
            final int column = x;
            double sample = (x + 0.5) / 2;
            double t = (Math.min(sample, span - sample) - 0.25) / (span / 2.0 - 0.25);
            double inner = spec.get("spring").getAsDouble() + spec.get("rise").getAsDouble() * interpolate(spec, t);
            double outer = inner + spec.get("thickness").getAsDouble();
            int low = filled.stream().filter(p -> p.x() == column).mapToInt(Half::y).min().orElseThrow();
            int high = filled.stream().filter(p -> p.x() == column).mapToInt(Half::y).max().orElseThrow() + 1;
            assertTrue(low / 2.0 >= inner - 1e-8 && low / 2.0 <= inner + 1 + 1e-8);
            assertTrue(Math.abs(high / 2.0 - outer) <= 1 + 1e-8);
            for (int y = low; y < high; y++) assertTrue(filled.contains(new Half(x, y)), "continuous thickness");
            if (x > 0) assertTrue(filled.stream().anyMatch(p -> p.x() == column
                    && filled.contains(new Half(column - 1, p.y()))), "adjacent bands meet over a half cell");
        }
        for (Half p : filled) assertTrue(filled.contains(new Half(2 * span - 1 - p.x(), p.y())), "mirror symmetry");
    }

    private static double interpolate(JsonObject spec, double t) {
        var points = spec.getAsJsonArray("curve");
        for (int i = 1; i < points.size(); i++) {
            var a = points.get(i - 1).getAsJsonArray();
            var b = points.get(i).getAsJsonArray();
            double right = b.get(0).getAsDouble();
            if (t <= right) {
                double left = a.get(0).getAsDouble();
                return a.get(1).getAsDouble() + (b.get(1).getAsDouble() - a.get(1).getAsDouble()) * (t - left) / (right - left);
            }
        }
        throw new IllegalArgumentException("outside curve");
    }

    private static void verifyHandDrawnParts(Generated built, int span, List<Cell> cells) {
        var piece = built.roof().authored();
        var rect = piece.frame();
        int z = rect.z0() + piece.sequence().indexOf("A");
        int left = rect.x0();
        int right = rect.x1() - 1;
        assertEquals(span + 2, rect.width());
        assertTrue(built.roof().eaveCells().contains(left - 1, z));
        for (int x : List.of(left, right)) {
            assertEquals("roof", built.at(x, piece.baseY() - 10, z).owner());
            assertEquals("roof", built.at(x, piece.baseY() - 9, z).owner());
        }
        for (int col : List.of(0, span - 1)) assertTrue(cells.stream().anyMatch(cell -> cell.x() == col
                && (cell.y() == -10 || cell.y() == -9)), "curve reaches the fixed hand-drawn foot");
        for (int center : List.of(left + (span + 1) / 2, right - (span + 1) / 2)) {
            int markY = -4;
            var mark = built.at(center, piece.baseY() + markY, z);
            assertEquals("roof", mark.owner());
            assertEquals(15, mask(mark, built.context().orientation().toWorldDirection(Direction.EAST)));
            assertTrue(cells.stream().anyMatch(cell -> cell.x() == center - left - 1
                    && cell.y() == markY - 1 && (cell.actualMask() & 12) != 0),
                    "the crown ornament has at least half a block of real support from the arch below");
        }
        assertEquals(piece.baseY(), piece.columns().get(new RoofPlan.Column(left, z)).stream()
                .mapToInt(RoofPlan.AuthoredCell::y).max().orElseThrow(), "roof meets the wall cap");
        int center = left + (span + 1) / 2;
        assertTrue(built.at(center, piece.baseY() - 7, z) == null, "crown opening remains clear");
        assertTrue(built.at(center, piece.baseY() - 5, z + 1) == null, "an unframed slice is not filled");
    }

    private static Generated build(JsonObject fixture, Direction facing) {
        var config = ConfigLoader.parseBuilding(fixture.toString());
        var ctx = new GenerationContext(config.id(), config.category(), "plains", 12, new GridPos(0, 64, 0),
                facing, ConfigLoader.loadBundledStylePack("plains"));
        var assembly = HouseGenerator.assemble(ctx, LightEmissionResolver.NONE, GenerationRuntime.defaults(), config);
        var floor = assembly.ground().floor();
        var roof = RoofCatalog.generate(config.roof(), new RoofCatalog.RoofRequest(floor.rooms(),
                CsgBuilding.of(floor).solidXZ(), CellSet.of(), floor.floorY() + config.storeyHeight() - 1,
                ctx.resolvedSeed(), null, assembly.groundShell().wallCells(), config.roof().gableWindows()));
        return new Generated(ctx, roof, BlockIntentCompiler.compile(assembly.plan(), ctx).stream()
                .collect(Collectors.toMap(WorldIntent::pos, block -> block)), floor.floorY());
    }

    private static JsonObject fixture(int span) throws IOException {
        try (var input = ParametricArchTest.class.getResourceAsStream("/roof/arch_hall.json")) {
            assertNotNull(input);
            JsonObject value = JsonParser.parseString(new String(input.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
            var dims = dimensions(value);
            while (dims.size() > 1) dims.remove(dims.size() - 1);
            dimension(value).addProperty("width", span);
            return value;
        }
    }

    private static com.google.gson.JsonArray dimensions(JsonObject fixture) {
        return fixture.getAsJsonObject("rooms").getAsJsonArray("required").get(0).getAsJsonObject().getAsJsonArray("dimensions");
    }

    private static JsonObject dimension(JsonObject fixture) { return dimensions(fixture).get(0).getAsJsonObject(); }

    private static JsonObject profile(JsonObject fixture) {
        return fixture.getAsJsonObject("roof").getAsJsonObject("rooms").getAsJsonObject("nave");
    }

    private static JsonObject archConfig(JsonObject fixture) {
        return profile(fixture).getAsJsonObject("slices").getAsJsonObject("voussoirs").getAsJsonObject("arch");
    }
}
