package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigLoader;
import com.buildgen.config.RoomStructureProfile;
import com.buildgen.config.RoomStructureRef;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.LoadedStylePack;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.StylePack;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** 9-slice room structure scaling, mirroring and 1F/2F fallback. */
class RoomStructureRendererTest {
    private static StylePack styleWith(RoomStructureProfile profile) {
        StylePack plains = ConfigLoader.loadBundledStylePack("plains");
        Map<String, RoomStructureProfile> structures = new HashMap<>(plains.roomStructures());
        structures.put("nine_test", profile);
        return new LoadedStylePack(plains.id(), plains.prototype(), Set.of(),
                plains.material(), plains.components(), structures, plains.specialRooms());
    }

    private static RoomPlan room(String id, RectInt clear) {
        CellSet cells = CellSet.of(clear);
        return new RoomPlan(id, new RoomSpec(RoomType.LIVING, 1, 1), true, cells,
                CellSet.of(), Set.of(), RoomPlan.cornerCellsOf(cells), Set.of(),
                RoomCeilingPlan.of(cells), id, 0,
                new RoomStructureRef("rectangle", "nine_test"));
    }

    private static BlockIntent at(List<BlockIntent> intents, int x, int y, int z) {
        for (BlockIntent intent : intents) {
            if (intent.pos().right() == x && intent.pos().y() == y
                    && intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET == z) {
                return intent;
            }
        }
        return null;
    }

    @Test
    void cornerCropKeepsOuterCellAndEvenCenterDuplicatesFourCells() {
        String json = """
                {"id":"nine_test","base":"WALL","tokens":{
                  "P":"CORNER_POST","W":"WALL","G":"GLASS_PANE"},
                 "sections":[{"anchors":["STOREY_1"],"from":"FLOOR","offset":0,
                   "corner":["PW","WW"],"edge":["W"],
                   "center":["WWW","WGW","WWW"]}]}""";
        RoomStructureProfile profile = ConfigLoader.parseRoomStructureProfile(json);
        StylePack style = styleWith(profile);
        BuildingConfig config = ConfigLoader.loadBundledBuilding("house");
        var palette = MaterialResolver.resolve(style, 0L);
        Orientation north = Orientation.of(Direction.NORTH);

        // clear 1x1 -> cube 3x3; 2x2 corner crops to outer 1x1; center 3x3 crops to G.
        RoomPlan small = room("small", new RectInt(1, 2, 1, 2));
        List<BlockIntent> smallOut = RoomStructureRenderer.renderFloor(
                config, style, palette, north, List.of(small), 1, 64, 69, 64,
                BuildingConfig.SlabMode.CEILING, false);
        assertEquals(MaterialSlot.CORNER_POST,
                paletteSlot(palette, at(smallOut, 0, 0, 0).state().id()));
        assertEquals(MaterialSlot.GLASS_PANE,
                paletteSlot(palette, at(smallOut, 1, 0, 1).state().id()));

        // clear 2x2 -> cube 4x4; center region 2x2 duplicates center into 4 cells.
        RoomPlan even = room("even", new RectInt(1, 3, 1, 3));
        List<BlockIntent> evenOut = RoomStructureRenderer.renderFloor(
                config, style, palette, north, List.of(even), 1, 64, 69, 64,
                BuildingConfig.SlabMode.CEILING, false);
        for (int x = 1; x <= 2; x++) {
            for (int z = 1; z <= 2; z++) {
                assertTrue(at(evenOut, x, 0, z) != null);
                assertEquals(MaterialSlot.GLASS_PANE,
                        paletteSlot(palette, at(evenOut, x, 0, z).state().id()));
            }
        }

        // 2F without its own sections copies the 1F definition.
        List<BlockIntent> upperOut = RoomStructureRenderer.renderFloor(
                config, style, palette, north, List.of(small), 2, 69, 74, 64,
                BuildingConfig.SlabMode.CEILING, false);
        assertEquals(MaterialSlot.GLASS_PANE,
                paletteSlot(palette, at(upperOut, 1, 5, 1).state().id()));
    }

    @Test
    void stretchedEdgesAndCenterTileThePatternInsteadOfStretchingTheCenter() {
        String edgeJson = """
                {"id":"nine_test","base":"WALL","tokens":{
                  "A":"CORNER_POST","B":"GLASS_PANE","C":"SLAB",
                  "E":"STAIRS","W":"WALL"},
                 "sections":[{"anchors":["STOREY_1"],"from":"FLOOR","offset":0,
                   "corner":["C"],"edge":["...","ABA","..."],"center":["E"]}]}""";
        StylePack edgeStyle = styleWith(ConfigLoader.parseRoomStructureProfile(edgeJson));
        BuildingConfig config = ConfigLoader.loadBundledBuilding("house");
        var palette = MaterialResolver.resolve(edgeStyle, 0L);
        Orientation north = Orientation.of(Direction.NORTH);

        // Odd stretch: ABA over 9 cells must alternate A B A B A B A B A.
        List<BlockIntent> odd = RoomStructureRenderer.renderFloor(
                config, edgeStyle, palette, north,
                List.of(room("odd", new RectInt(1, 10, 1, 2))),
                1, 64, 69, 64, BuildingConfig.SlabMode.CEILING, false);
        String expectedOdd = "ABABABABA";
        for (int i = 0; i < expectedOdd.length(); i++) {
            BlockIntent intent = at(odd, 1 + i, 0, 0);
            assertTrue(intent != null, "missing odd edge cell " + i);
            assertEquals(expectedOdd.charAt(i) == 'A' ? MaterialSlot.CORNER_POST
                            : MaterialSlot.GLASS_PANE,
                    paletteSlot(palette, intent.state().id()), "odd edge " + i);
        }

        // Even stretch duplicates the centre point once: ABAB + mirror => ABABBABA.
        List<BlockIntent> even = RoomStructureRenderer.renderFloor(
                config, edgeStyle, palette, north,
                List.of(room("even_edge", new RectInt(1, 9, 1, 2))),
                1, 64, 69, 64, BuildingConfig.SlabMode.CEILING, false);
        String expectedEven = "ABABBABA";
        for (int i = 0; i < expectedEven.length(); i++) {
            BlockIntent intent = at(even, 1 + i, 0, 0);
            assertTrue(intent != null, "missing even edge cell " + i);
            assertEquals(expectedEven.charAt(i) == 'A' ? MaterialSlot.CORNER_POST
                            : MaterialSlot.GLASS_PANE,
                    paletteSlot(palette, intent.state().id()), "even edge " + i);
        }

        // Checkerboard centre AB A / BA B / AB A continues alternating when stretched.
        String centerJson = """
                {"id":"nine_test","base":"WALL","tokens":{
                  "A":"CORNER_POST","B":"GLASS_PANE","C":"SLAB","W":"WALL"},
                 "sections":[{"anchors":["STOREY_1"],"from":"FLOOR","offset":0,
                   "corner":["C"],"edge":["W"],
                   "center":["ABA","BAB","ABA"]}]}""";
        StylePack centerStyle = styleWith(ConfigLoader.parseRoomStructureProfile(centerJson));
        var centerPalette = MaterialResolver.resolve(centerStyle, 0L);
        List<BlockIntent> center = RoomStructureRenderer.renderFloor(
                config, centerStyle, centerPalette, north,
                List.of(room("center", new RectInt(1, 6, 1, 6))),
                1, 64, 69, 64, BuildingConfig.SlabMode.CEILING, false);
        for (int z = 0; z < 5; z++) {
            for (int x = 0; x < 5; x++) {
                BlockIntent intent = at(center, 1 + x, 0, 1 + z);
                assertTrue(intent != null, "missing center cell " + x + "," + z);
                MaterialSlot slot = (x + z) % 2 == 0
                        ? MaterialSlot.CORNER_POST : MaterialSlot.GLASS_PANE;
                assertEquals(slot, paletteSlot(centerPalette, intent.state().id()),
                        "center " + x + "," + z);
            }
        }
    }

    private static MaterialSlot paletteSlot(
            com.buildgen.style.MaterialPalette palette, String blockId) {
        for (MaterialSlot slot : MaterialSlot.values()) {
            if (palette.require(slot).id().equals(blockId)) {
                return slot;
            }
        }
        throw new AssertionError("unknown block id " + blockId);
    }
}
