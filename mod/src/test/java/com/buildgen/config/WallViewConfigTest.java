package com.buildgen.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Wall-view depth/height grids normalize to the existing section renderer. */
class WallViewConfigTest {
    private static final String VIEW_BASE = """
            {"id":"view_check","placement":{"type":"cabinet"},"wall":{"distance":[0]},
             "tokens":{"A":"FINE_CABINET","B":"FINE_DRAWER"},
             "widths":[{"id":"one","width":2,"view":"wall","anchors":["STOREY_1"],
               "layers":[{"depth":0,"grid":["AB"]}]}]}
            """;

    @Test
    void furnitureDepthLayersBecomeExplicitStoreySections() {
        ComponentProfile cabinet = ConfigLoader.parseCabinetProfile("""
                {"id":"layered_cabinet","placement":{"type":"cabinet"},
                 "wall":{"distance":[0]},
                 "tokens":{"A":"FINE_CABINET","B":"FINE_DRAWER"},
                 "widths":[
                   {"id":"tall","width":2,"weight":3,"fallback":true,
                    "roomArea":{"min":4,"max":12},"view":"wall","anchors":["STOREY_2"],
                    "layers":[
                      {"depth":0,"grid":["AA","AB"]},
                      {"depth":2,"grid":["BA"]}]},
                   {"id":"legacy","width":1,"sections":[
                     {"anchors":["STOREY_1"],"offset":1,"grid":["A"]}]}]}
                """);
        assertEquals(List.of(2, 1), cabinet.widths().stream().map(
                ComponentProfile.WidthProfile::width).toList());
        ComponentProfile.WidthProfile tall = cabinet.widths().get(0);
        assertEquals("tall", tall.id());
        assertEquals(3, tall.weight());
        assertTrue(tall.fallback());
        assertEquals(Integer.valueOf(4), tall.minRoomArea());
        assertEquals(Integer.valueOf(12), tall.maxRoomArea());
        assertEquals(2, tall.sections().size());
        ComponentProfile.SectionSpec first = tall.sections().get(0);
        assertEquals(List.of(ComponentProfile.Anchor.STOREY_2), first.anchors());
        assertEquals(1, first.offset());
        assertEquals(ComponentProfile.OffsetFrom.FLOOR, first.from());
        assertEquals(ComponentProfile.RoofHeightMode.PER_COLUMN, first.roofHeight());
        assertEquals(List.of("AB", "..", "BA"), first.grid(),
                "bottom rows map to floor+1; depth is the canonical inward row");
        ComponentProfile.SectionSpec second = tall.sections().get(1);
        assertEquals(2, second.offset());
        assertEquals(List.of("AA", "..", ".."), second.grid());
        assertEquals("legacy", cabinet.widths().get(1).id(),
                "a furniture template may mix old and wall-view widths");
    }

    @Test
    void cabinetMirrorAlsoSeesNormalizedLayersAndEmptyHeights() {
        ComponentProfile cabinet = ConfigLoader.parseCabinetProfile("""
                {"id":"mirror_cabinet","placement":{"type":"cabinet"},
                 "wall":{"distance":[0]},
                 "tokens":{"A":"FINE_CABINET","B":"FINE_DRAWER"},
                 "widths":[
                   {"id":"pair","width":2,"weight":2,"fallback":true,"mirror":true,
                    "view":"wall","anchors":["STOREY_1"],
                    "layers":[{"depth":0,"grid":["AB",".."]}]}]}
                """);
        assertEquals(List.of("pair", "pair.mirror"), cabinet.widths().stream().map(
                ComponentProfile.WidthProfile::id).toList());
        ComponentProfile.WidthProfile forward = cabinet.widths().get(0);
        ComponentProfile.WidthProfile reversed = cabinet.widths().get(1);
        assertEquals(List.of(".."), forward.sections().get(0).grid(),
                "the empty height stays explicit instead of inheriting the layer below");
        assertEquals(List.of("AB"), forward.sections().get(1).grid());
        assertEquals(List.of("BA"), reversed.sections().get(1).grid());
        assertEquals(2, reversed.weight());
        assertTrue(reversed.fallback());
    }

    @Test
    void componentDepthDependsOnOriginAndUsesTheExistingWallLine() {
        String tokens = "\"tokens\":{\"A\":\"WALL\",\"B\":\"WALL\"},";
        ComponentProfile exterior = ConfigLoader.parseComponentProfile("""
                {"id":"exterior",%s
                 "widths":[{"id":"w3","width":3,"weight":2,"fallback":true,
                   "roomArea":{"min":6},"view":"wall","anchors":["STOREY_1"],
                   "layers":[{"depth":2,"grid":["..B"]},{"depth":-1,"grid":["A.."]}]}]}
                """.formatted(tokens));
        assertEquals(2, exterior.wall().line(),
                "depth -1 needs two padding rows without changing wall geometry");
        ComponentProfile.WidthProfile width = exterior.widths().get(0);
        assertEquals("w3", width.id());
        assertEquals(3, width.width());
        assertEquals(2, width.weight());
        assertTrue(width.fallback());
        assertEquals(Integer.valueOf(6), width.minRoomArea());
        assertEquals(ComponentProfile.RoofHeightMode.PER_COLUMN,
                width.sections().get(0).roofHeight());
        assertEquals(List.of("A..", "...", "...", "..B"),
                width.sections().get(0).grid());

        ComponentProfile exteriorOld = ConfigLoader.parseComponentProfile("""
                {"id":"exterior","wall":{"line":2},%s
                 "widths":[{"id":"w3","width":3,"weight":2,"fallback":true,
                   "roomArea":{"min":6},"sections":[{"anchors":["STOREY_1"],
                     "offset":1,"grid":["A..","...","...","..B"]}]}]}
                """.formatted(tokens));
        assertEquals(exteriorOld.widths(), exterior.widths(),
                "the old table is the same canonical profile, not a renderer branch");

        ComponentProfile zeroOrigin = ConfigLoader.parseComponentProfile(
                "{\"id\":\"zero_origin\",\"origin\":[0,0],"
                        + tokens
                        + "\"widths\":[{\"id\":\"z\",\"width\":3,\"view\":\"wall\","
                        + "\"anchors\":[\"STOREY_2\"],\"layers\":["
                        + "{\"depth\":1,\"grid\":[\"A..\"]},"
                        + "{\"depth\":2,\"grid\":[\"..B\"]}]}]}");
        assertEquals(1, zeroOrigin.wall().line());
        assertEquals(List.of("A..", "..B"),
                zeroOrigin.widths().get(0).sections().get(0).grid(),
                "origin row zero places depth one at canonical row zero");

        ComponentProfile highOrigin = ConfigLoader.parseComponentProfile("""
                {"id":"high_origin","origin":[5,1],%s
                 "widths":[{"id":"h","width":3,"view":"wall","anchors":["STOREY_2"],
                   "layers":[{"depth":0,"grid":["..A"]},{"depth":-3,"grid":["B.."]}]}]}
                """.formatted(tokens));
        assertEquals(0, highOrigin.wall().line());
        assertEquals(Integer.valueOf(5), highOrigin.originRow());
        assertEquals(List.of("B..", "...", "...", "..A", "...", "..."),
                highOrigin.widths().get(0).sections().get(0).grid(),
                "rows beyond the highest token keep origin.row inside the grid");
    }

    @Test
    void componentCanMixOldAndNewWidthsByRemappingBothToTheSharedWallLine() {
        ComponentProfile mixed = ConfigLoader.parseComponentProfile("""
                {"id":"mixed_widths","wall":{"line":1},
                 "tokens":{"A":"WALL","B":"WALL"},
                 "widths":[
                   {"id":"modern","width":3,"view":"wall","anchors":["STOREY_1"],
                    "layers":[{"depth":-1,"grid":["A.."]}]},
                   {"id":"legacy","width":5,"sections":[
                     {"anchors":["STOREY_1"],"offset":1,"grid":["BBBBB"]}]}]}
                """);
        assertEquals(2, mixed.wall().line());
        ComponentProfile.WidthProfile modern = mixed.widths().get(0);
        ComponentProfile.WidthProfile legacy = mixed.widths().get(1);
        assertEquals(List.of("A..", "..."), modern.sections().get(0).grid());
        assertEquals(List.of(".....", "BBBBB"), legacy.sections().get(0).grid(),
                "the old variant gains leading empty rows so both share wall.line two");
        assertEquals(1, legacy.sections().get(0).offset());
    }

    @Test
    void wallViewRejectsAmbiguousOrMalformedLayersAtLoadTime() {
        assertEquals("view_check", ConfigLoader.parseCabinetProfile(VIEW_BASE).id());
        assertInvalid(VIEW_BASE.replace("\"view\":\"wall\"", "\"view\":\"floor\""));
        assertInvalid(VIEW_BASE.replace("\"anchors\":[\"STOREY_1\"],", ""));
        assertInvalid(VIEW_BASE.replace("\"anchors\":[\"STOREY_1\"]",
                "\"anchors\":[\"STOREY_1\",\"STOREY_2\"]"));
        assertInvalid(VIEW_BASE.replace("\"anchors\":[\"STOREY_1\"]",
                "\"anchors\":[\"STOREY_1\",\"STOREY_1\"]"));
        assertInvalid(VIEW_BASE.replace("\"anchors\":[\"STOREY_1\"]",
                "\"anchors\":[\"ROOF\"]"));
        assertInvalid(VIEW_BASE.replace("\"depth\":0", "\"depth\":-1"));
        assertInvalid(VIEW_BASE.replace("\"layers\":[{\"depth\":0,\"grid\":[\"AB\"]}]",
                "\"layers\":[{\"depth\":0,\"grid\":[\"AB\"]},{\"depth\":0,\"grid\":[\"..\"]}]"));
        assertInvalid(VIEW_BASE.replace("\"layers\":[{\"depth\":0,\"grid\":[\"AB\"]}]",
                "\"layers\":[]"));
        assertInvalid(VIEW_BASE.replace("\"grid\":[\"AB\"]", "\"grid\":[\"A\"]"));
        assertInvalid(VIEW_BASE.replace("\"grid\":[\"AB\"]", "\"grid\":[]"));
        assertInvalid(VIEW_BASE.replace("\"grid\":[\"AB\"]", "\"grid\":[\"..\"]"));
        assertInvalid(VIEW_BASE.replace("\"grid\":[\"AB\"]", "\"grid\":[\"AZ\"]"));
        assertInvalid(VIEW_BASE.replace("\"view\":\"wall\"", "\"view\":\"wall\",\"floorOffset\":1"));
        assertInvalid(VIEW_BASE.replace("\"layers\":[{\"depth\":0,\"grid\":[\"AB\"]}]",
                "\"sections\":[{\"offset\":1,\"grid\":[\"AB\"]}]"));
    }

    @Test
    void bundledCabinetsUseExplicitWallViewVariantsOnly() throws Exception {
        Map<String, Integer> rawWidthCounts = new LinkedHashMap<>();
        rawWidthCounts.put("_common.json", 4);
        rawWidthCounts.put("bookcase.json", 28);
        rawWidthCounts.put("kitchen_cabinet.json", 22);
        rawWidthCounts.put("living_cabinet.json", 34);
        rawWidthCounts.put("wardrobe.json", 28);
        for (Map.Entry<String, Integer> entry : rawWidthCounts.entrySet()) {
            String file = entry.getKey();
            JsonObject root;
            try (InputStreamReader reader = new InputStreamReader(
                    getClass().getResourceAsStream(
                            "/buildgen/configs/styles/plains/cabinets/" + file),
                    StandardCharsets.UTF_8)) {
                root = JsonParser.parseReader(reader).getAsJsonObject();
            }
            JsonArray widths = root.getAsJsonArray("widths");
            assertEquals(entry.getValue(), widths.size(), file);
            Map<String, String> floorsById = new LinkedHashMap<>();
            for (JsonElement element : widths) {
                JsonObject variant = element.getAsJsonObject();
                if (variant.has("use")) {
                    assertFalse(variant.has("sections"), file + " reference still uses sections");
                    assertFalse(variant.has("layers"), file + " reference cannot carry layers");
                    String use = variant.get("use").getAsString();
                    String id = variant.get("id").getAsString();
                    assertTrue(id.equals(use) || id.equals(use + "_2f"),
                            file + " reference must keep its shared name or the _2f copy");
                    continue;
                }
                assertFalse(variant.has("sections"), file + " still contains a legacy variant");
                assertEquals("wall", variant.get("view").getAsString(),
                        file + " width variants must all use wall view");
                JsonArray anchors = variant.getAsJsonArray("anchors");
                assertEquals(1, anchors.size(), file + " must pin each copy to one storey");
                String anchor = anchors.get(0).getAsString();
                assertTrue(anchor.equals("STOREY_1") || anchor.equals("STOREY_2"), anchor);
                String id = variant.get("id").getAsString();
                assertTrue(floorsById.put(id, anchor) == null, "duplicate raw variant " + id);
                int width = variant.get("width").getAsInt();
                JsonArray layers = variant.getAsJsonArray("layers");
                assertFalse(layers.isEmpty(), id + " has no layers");
                for (JsonElement layerElement : layers) {
                    JsonObject layer = layerElement.getAsJsonObject();
                    assertTrue(layer.get("depth").getAsInt() >= 0, id + " cabinet depth");
                    JsonArray grid = layer.getAsJsonArray("grid");
                    assertFalse(grid.isEmpty(), id + " layer has no grid");
                    for (JsonElement row : grid) {
                        assertEquals(width, row.getAsString().length(), id + " row width");
                    }
                }
            }
            for (Map.Entry<String, String> floor : floorsById.entrySet()) {
                String id = floor.getKey();
                if (id.endsWith("_2f")) {
                    String lower = id.substring(0, id.length() - 3);
                    assertEquals("STOREY_1", floorsById.get(lower), lower + " needs its lower-floor copy");
                    assertEquals("STOREY_2", floor.getValue(), id);
                } else {
                    assertEquals("STOREY_1", floor.getValue(), id);
                    assertEquals("STOREY_2", floorsById.get(id + "_2f"), id + " needs its upper-floor copy");
                }
            }
            assertNotNull(ConfigLoader.loadBundledStylePack("plains"), file + " must remain loadable");
        }
    }

    private static void assertInvalid(String json) {
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(json));
    }
}
