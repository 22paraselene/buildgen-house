package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigException;
import com.buildgen.config.ConfigLoader;
import com.buildgen.config.RoofConfig.RidgeAxis;
import com.buildgen.style.StyleRegistry;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.google.gson.JsonParser;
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

class InteriorWallTest {
    private record Built(HouseGenerator.HouseAssembly house, Map<GridPos, WorldIntent> blocks, GenerationContext context,
            MaterialPalette palette) {
        WorldIntent at(int x, int y, int z) {
            return blocks.get(context.orientation().toWorld(context.origin(), new LocalPos(x, y, z + HouseBlockPlanner.FORWARD_OFFSET)));
        }
        boolean clear(int x, int y, int z) { return at(x,y,z) == null || at(x,y,z).state().equals(BlockSpec.AIR); }
        String material(RoomPlan room, BuildingConfig config, char glyph) {
            var style = StyleRegistry.find(config.styleId()).orElseThrow();
            return palette.require(RoomStructureRenderer.profile(config, style, room).actionAt(glyph).slot()).id();
        }
    }

    @Test
    void fiveLengthsUseFullBaysAndTheSameRoomWallWriter() throws Exception {
        var exported = new ArrayList<>(List.of("seed\thost\tlength\taxis\talong\ty\tplane\towner\tid\tfacing\thalf"));
        var axes = new HashSet<RidgeAxis>();
        boolean mirror = false;
        for (int length : List.of(13,14,15,16,17)) {
            var raw = read();
            var layout = raw.getAsJsonObject("rules").getAsJsonObject("layout").getAsJsonObject("aisles");
            layout.add("lengths", JsonParser.parseString("[" + length + "]"));
            layout.addProperty("fullLength", false);
            var config = ConfigLoader.parseBuilding(raw.toString());
            boolean saved = false;
            for (int seed = 0; seed < 8; seed++) {
                var built = build(config, seed, seed % 2 == 0 ? Direction.NORTH : Direction.EAST);
                for (var aisle : built.house().ground().aisles()) {
                    var bay = aisle.bays();
                    if (!bay.walls().isEmpty()) axes.add(bay.axis());
                    if (bay.paired()) {
                        mirror = true;
                        assertEquals(bay.walls().getFirst().start(), bay.walls().getLast().start());
                        assertEquals(bay.walls().getFirst().end(), bay.walls().getLast().end());
                    }
                    for (var wall : bay.walls()) {
                        verify(built, config, bay, wall, length);
                        if (bay.host().equals("living")) verifyHighWindows(built, config, bay, wall);
                        if (!saved) { sample(exported, built, seed, bay, wall, length); saved = true; }
                    }
                }
            }
            assertTrue(saved, "length " + length + " has a usable site");
        }
        Path path = Path.of("build", "tmp", "interior-review.tsv");
        Files.createDirectories(path.getParent());
        Files.write(path, exported, StandardCharsets.UTF_8);
        assertTrue(mirror);
        assertEquals(Set.of(RidgeAxis.X, RidgeAxis.Z), axes);
    }

    @Test
    void ordinarySharedWallMayUseInnerEdgeButOrdinaryAirDoesNotOpenIt() throws Exception {
        var raw = read();
        raw.getAsJsonObject("rules").getAsJsonObject("layout").remove("compositionArcades");
        raw.getAsJsonObject("rules").getAsJsonObject("layout").addProperty("openHalls", false);
        raw.getAsJsonObject("roomStructure").addProperty("profile", "chapel_aisle");
        var example = build(ConfigLoader.parseBuilding(raw.toString()), 1, Direction.NORTH);
        var floor = example.house().ground().floor();
        RoomPlan entry = floor.rooms().stream().filter(room -> room.spec().type() == RoomType.ENTRY_HALL).findFirst().orElseThrow();
        var r = entry.projectionCube();
        var doorColumns = example.house().doors().doorWallCells();
        var nonDoor = java.util.stream.IntStream.range(r.x0() + 1, r.x1() - 1)
                .filter(x -> !doorColumns.contains(x, r.z1() - 1)).boxed().toList();
        assertFalse(nonDoor.isEmpty());
        int pillar = nonDoor.stream().filter(x -> x == r.x0() + 1 || x == r.x1() - 2).findFirst().orElseThrow();
        assertEquals("wall.inner", example.at(pillar, 4, r.z1() - 1).owner());
        assertTrue(java.util.stream.IntStream.range(r.x0() + 1, r.x1() - 1)
                .noneMatch(x -> example.clear(x, 3, r.z1() - 1)));
        var baseline = read();
        baseline.getAsJsonObject("rules").getAsJsonObject("layout").remove("compositionArcades");
        baseline.getAsJsonObject("rules").getAsJsonObject("layout").addProperty("openHalls", false);
        var plain = build(ConfigLoader.parseBuilding(baseline.toString()), 1, Direction.NORTH);
        assertFalse(plain.at(pillar, 4, r.z1() - 1).owner().equals("wall.inner"));
        assertFalse(plain.blocks().values().stream().anyMatch(block -> block.owner().equals("arcade.outer")));
    }

    @Test
    void compositionArcadesUseSharedWallRowsWithoutBecomingHallClearanceOrAisles() throws Exception {
        var raw = read();
        var layout = raw.getAsJsonObject("rules").getAsJsonObject("layout");
        layout.add("compositionArcades", JsonParser.parseString("[\"cross\",\"arm_w\",\"arm_e\"]"));
        layout.remove("compositionArcadeStep");
        layout.remove("compositionArcadeOpenHeight");
        layout.remove("adaptiveCompositionArcades");
        var config = ConfigLoader.parseBuilding(raw.toString());
        var observedAxes = new HashSet<RidgeAxis>();
        boolean tail = false, hostedAisle = false;
        for (int seed = 0; seed < 12; seed++) {
            var built = build(config, seed, seed % 2 == 0 ? Direction.NORTH : Direction.EAST);
            var ground = built.house().ground();
            var doors = built.house().doors();
            assertEquals(ground.floor().rooms().size(), doors.reachableRoomIds().size());
            assertTrue(doors.hallOpenings().stream().anyMatch(HallOpening::entry));
            assertTrue(doors.hallOpenings().stream().anyMatch(opening -> !opening.entry()
                    && (doors.roomTypes().get(opening.roomA()) == RoomType.ENTRY_HALL
                            || doors.roomTypes().get(opening.roomB()) == RoomType.ENTRY_HALL)));
            for (BayPlan bay : ground.bayPlans()) if (bay.compositionArcade()) for (var wall : bay.walls()) {
                observedAxes.add(bay.axis());
                var graph = doors.arcadeConnections().stream().filter(edge -> edge.room().equals(wall.sideRoom()))
                        .findFirst().orElseThrow();
                var host = ground.floor().roomById(bay.host()).orElseThrow();
                var room = ground.floor().roomById(wall.sideRoom()).orElseThrow();
                assertTrue(doors.roomAdjacency().get(host.id()).contains(room.id()));
                assertTrue(doors.publicRoomIds().contains(room.id()));
                assertFalse(doors.openRooms().containsKey(room.id()));
                hostedAisle |= doors.openRooms().containsValue(room.id());
                assertEquals(host.id(), graph.host());
                assertEquals(bay.crossings(wall), graph.columns());
                assertTrue(doors.hallOpenings().stream().noneMatch(open -> !open.columns().intersection(graph.columns()).isEmpty()));
                for (int along = wall.start() + 1; along < wall.end(); along++) {
                    int x = bay.x(wall.x(), along), z = bay.z(wall.x(), along);
                    boolean passage = bay.passage(wall, along);
                    tail |= along > bay.lastAxis(wall);
                    assertFalse(built.clear(x, 0, z));
                    for (int y = 1; y <= bay.layout().openHeight(); y++) assertEquals(passage, built.clear(x, y, z));
                    assertFalse(built.clear(x, bay.layout().openHeight() + 2, z));
                    if (!passage) continue;
                    for (int dx : new int[]{-1, 1}) {
                        int normal = wall.x() + dx;
                        int ax = bay.x(normal, along), az = bay.z(normal, along);
                        assertTrue(bay.terminals(host).union(bay.terminals(room)).contains(ax, az));
                        assertTrue(built.clear(ax, 1, az) && built.clear(ax, 2, az));
                    }
                }
            }
        }
        assertTrue(observedAxes.containsAll(Set.of(RidgeAxis.X, RidgeAxis.Z)));
        assertTrue(tail);
        assertTrue(hostedAisle);
    }

    @Test
    void configuredCompositionArcadesCenterAnOddNumberOfOddWidthSpans() throws Exception {
        var config = ConfigLoader.parseBuilding(read().toString());
        var layout = config.rules().layout();
        var aisle = layout.aisles().arcade();
        boolean observedAnnex = false;
        for (int seed = 0; seed < 12; seed++) {
            var built = build(config, seed, seed % 2 == 0 ? Direction.NORTH : Direction.EAST);
            var ground = built.house().ground();
            var doors = built.house().doors();
            var entry = ground.floor().rooms().stream().filter(room -> room.configRoomId().equals(layout.entry()))
                    .findFirst().orElseThrow();
            assertEquals(ground.floor().rooms().size(), doors.reachableRoomIds().size());
            assertTrue(doors.hallOpenings().stream().anyMatch(open -> open.entry() && open.roomA().equals(entry.id())));
            assertTrue(doors.hallOpenings().stream().noneMatch(open -> !open.entry()
                    && (open.roomA().equals(entry.id()) || open.roomB().equals(entry.id()))));
            assertTrue(doors.arcadeConnections().stream().anyMatch(edge -> edge.room().equals(entry.id())));
            for (var band : ground.bayPlans()) {
                if (!band.compositionArcade()) {
                    assertEquals(aisle.step(), band.layout().step());
                    assertEquals(aisle.openHeight(), band.layout().openHeight());
                    continue;
                }
                for (var wall : band.walls()) {
                    boolean entryArch = wall.sideRoom().equals(entry.id());
                    observedAnnex |= !entryArch;
                     if (entryArch) {
                         assertEquals(4, band.layout().step());
                         assertEquals(3, band.layout().openHeight());
                         assertTrue(wall.spans().isEmpty());
                     } else {
                         var spans = wall.spans();
                         assertTrue(List.of(1, 3, 5).contains(spans.size()));
                         var middle = spans.get(spans.size() / 2);
                         int axis = 2 * middle.start() + middle.width() - 1;
                         assertTrue(Math.abs(wall.start() + wall.end() - axis) <= 1,
                                 "the shared wall center belongs to the middle opening");
                         for (int i = 0; i < spans.size(); i++) {
                             var a = spans.get(i);
                             var opposite = spans.get(spans.size() - i - 1);
                             assertTrue(List.of(1, 3, 5).contains(a.width()) && a.width() <= middle.width());
                             assertEquals(axis, a.start() + opposite.start() + a.width() - 1);
                         }
                     }
                    var edge = doors.arcadeConnections().stream().filter(link -> link.room().equals(wall.sideRoom()))
                            .findFirst().orElseThrow();
                    assertEquals(band.crossings(wall), edge.columns());
                    assertTrue(band.lastAxis(wall) > wall.start());
                    for (int u = wall.start() + 1; u < wall.end(); u++) {
                        int x = band.x(wall.x(), u), z = band.z(wall.x(), u);
                         var span = wall.spanAt(u);
                         boolean opening = entryArch ? u < band.lastAxis(wall) && band.cycle(u) != 0 : span != null;
                         int height = entryArch ? 3 : span == null ? 6 : Math.min(5, span.width() + 1);
                        assertEquals(opening, edge.columns().contains(x, z));
                        for (int y = 1; y <= height; y++) assertEquals(opening, built.clear(x, y, z));
                        assertFalse(built.clear(x, height + 2, z));
                        if (!opening) continue;
                         int width = entryArch ? 3 : span.width();
                         int column = entryArch ? band.cycle(u) : u - span.start() + 1;
                         if (width > 1 && (column == 1 || column == width)) {
                            assertFalse(built.clear(x, height + 1, z));
                            Direction forward = band.axis() == RidgeAxis.Z ? Direction.SOUTH : Direction.EAST;
                            Direction towardPillar = column == 1 ? forward.getOpposite() : forward;
                            assertEquals(built.context().orientation().toWorldDirection(towardPillar).getSerializedName(),
                                    built.at(x, height + 1, z).state().properties().get("facing"));
                        } else {
                            assertTrue(built.clear(x, height + 1, z));
                        }
                    }
                }
            }
        }
        assertTrue(observedAnnex);
    }

    @Test
    void invalidInnerEdgeDoesNotGetPastTemplateLoading() {
        String template = """
                {"id":"inner_invalid","tokens":{"S":"WALLB"},"sections":[
                  {"anchors":["STOREY_1"],"offset":1,"corner":["S"],"edge":["S"],"center":["."],"innerEdge":%s}]}
                """;
        assertThrows(ConfigException.class, () -> ConfigLoader.parseRoomStructureProfile(template.formatted("[\"?\"]")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseRoomStructureProfile(template.formatted(
                "{\"all\":[\"S\"],\"right\":{\"mirror\":\"unknown\"}}")));
    }

    private static void verify(Built built, BuildingConfig config, BayPlan bay, BayPlan.Wall wall, int length) {
        assertEquals(length, wall.end() - wall.start() + 1);
        assertEquals(bay.host(), built.house().doors().openRooms().get(wall.sideRoom()));
        var aisle = built.house().ground().floor().roomById(wall.sideRoom()).orElseThrow();
        String glass = built.material(aisle, config, 'G');
        String masonry = built.material(aisle, config, 'S');
        for (int u = wall.start() + 1; u < wall.end(); u++) {
            int x = bay.x(wall.x(), u), z = bay.z(wall.x(), u);
            assertEquals(bay.passage(wall, u), built.clear(x,1,z));
            assertEquals(bay.passage(wall, u), built.clear(x,2,z));
            if (!bay.passage(wall, u)) assertFalse(built.clear(x, 3, z));
            if (bay.passage(wall,u) && (bay.cycle(u) == 1 || bay.cycle(u) == 3)) {
                var shoulder = built.at(x,4,z);
                assertEquals("top", shoulder.state().properties().get("half"));
                Direction forward = bay.axis() == RidgeAxis.Z ? Direction.SOUTH : Direction.EAST;
                Direction pillar = bay.cycle(u) == 1 ? forward.getOpposite() : forward;
                assertEquals(built.context().orientation().toWorldDirection(pillar).getSerializedName(),
                        shoulder.state().properties().get("facing"));
            }
            int outsideX = bay.x(wall.outerCross(), u), outsideZ = bay.z(wall.outerCross(), u);
            var window = built.at(outsideX,2,outsideZ);
            assertNotNull(window);
            if (bay.cycle(u) == 2 && u < bay.lastAxis(wall)) assertEquals(glass, window.state().id());
            else assertEquals(masonry, window.state().id(), "axis and tail use the template's solid material");
            int close = wall.x() - wall.inward();
            int roofX = bay.x(close,u), roofZ = bay.z(close,u);
            int contact = java.util.stream.IntStream.range(5, 12).filter(y -> {
                var block = built.at(roofX,y,roofZ);
                return block != null && block.owner().equals("roof");
            }).findFirst().orElseThrow();
            for (int y = 5; y < contact; y++) {
                var closure = built.at(x, y, z);
                assertNotNull(closure);
                assertEquals(masonry, closure.state().id());
                assertFalse(closure.state().properties().containsKey("half"), "arched shoulder must not repeat up to the roof");
            }
            var host = built.house().ground().floor().roomById(bay.host()).orElseThrow();
            int hostBase = config.storeyHeight() + config.roof().pieces().values().stream()
                    .filter(piece -> piece.rooms().contains(host.configRoomId())).mapToInt(piece -> piece.baseY()).findFirst().orElse(0);
            int upper = Math.min(11, hostBase - 1);
            assertFalse(built.clear(x,upper,z), "upper host wall remains above the aisle");
            for (int y = contact; y < hostBase; y++) assertFalse(built.clear(x,y,z), "wall remains above low roof");
        }
    }

    private static void verifyHighWindows(Built built, BuildingConfig config, BayPlan bay, BayPlan.Wall wall) {
        boolean before = false, above = false;
        var host = built.house().ground().floor().roomById(bay.host()).orElseThrow();
        String glass = built.material(host, config, 'G');
        for (int u = bay.front() + 1; u < bay.back(); u++) {
            var w = built.at(bay.x(wall.x(),u), 11, bay.z(wall.x(),u));
            if (w == null || !w.state().id().equals(glass)) continue;
            assertEquals(bay.layout().step() / 2, bay.cycle(u), "clerestory glazing must land at the host bay midpoint");
            assertFalse(w.owner().equals("wall.inner"));
            if (u >= wall.start() && u <= wall.end()) above = true;
            else before = true;
        }
        assertTrue(above, "main wall keeps real clerestory glazing above the lower roof");
        if (wall.start() - bay.front() >= 5 || bay.back() - wall.end() >= 5) {
            assertTrue(before, "unattached segment retains its exterior glazing");
        }
    }

    private static void sample(List<String> output, Built built, int seed, BayPlan bay, BayPlan.Wall wall, int length) {
        for (int u = bay.front(); u <= bay.back(); u++) for (int y = 0; y < 25; y++) {
            for (String plane : List.of("shared", "outer", "roof")) {
                int cross = plane.equals("shared") ? wall.x() : plane.equals("outer") ? wall.outerCross() : wall.x() - wall.inward();
                var w = built.at(bay.x(cross,u),y,bay.z(cross,u));
                if (w == null || w.state().equals(BlockSpec.AIR) || plane.equals("roof") && !w.owner().equals("roof")) continue;
                output.add(seed + "\t" + bay.host() + "\t" + length + "\t" + bay.axis() + "\t" + (u - wall.start()) + "\t" + y
                        + "\t" + plane + "\t" + w.owner() + "\t" + w.state().id() + "\t" + w.state().properties().getOrDefault("facing", "")
                        + "\t" + w.state().properties().getOrDefault("half", ""));
            }
        }
    }

    private static Built build(BuildingConfig config, long seed, Direction facing) {
        var c = config == null ? BuildingBlueprintRegistry.configFor("church") : config;
        var ctx = new GenerationContext(c.id(),c.category(),c.styleId(),seed,new GridPos(0,64,0),facing,StyleRegistry.find(c.styleId()).orElseThrow());
        var h = config == null ? HouseGenerator.assemble(ctx) : HouseGenerator.assemble(ctx,LightEmissionResolver.NONE,GenerationRuntime.defaults(),c);
        var palette = MaterialResolver.resolveStyle(ctx.style(), GenerationRuntime.defaults().blocks(), seed, c.materialRoles());
        return new Built(h,BlockIntentCompiler.compile(h.plan(),ctx).stream().collect(Collectors.toMap(WorldIntent::pos,w->w)),ctx,palette);
    }

    private static com.google.gson.JsonObject read() throws Exception {
        try (var stream = InteriorWallTest.class.getResourceAsStream("/buildgen/configs/building/religious/church.json")) {
            assertNotNull(stream);
            return JsonParser.parseString(new String(stream.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }
}
