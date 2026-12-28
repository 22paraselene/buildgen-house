package com.buildgen.style;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.ConfigException;
import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigLoader;
import com.buildgen.config.ContentConfig;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Folder-pack loading is the only production source of material/component data. */
class StylePackTest {
    @Test
    void plainsFolderLoadsItsMaterialComponentStructureAndSpecialRoom() {
        StylePack pack = StylePackRegistry.defaultPack();
        assertEquals("plains", pack.id());
        assertTrue(pack.prototype());
        assertEquals("plains", pack.material().id());
        assertFalse(pack.components().isEmpty());
        assertTrue(pack.components().containsKey("window_wall_1"));
        assertTrue(pack.roomStructures().containsKey("default"));
        assertTrue(pack.specialRooms().containsKey("stair_room"));
        assertTrue(pack.specialRooms().containsKey("stair_room_spiral"));
        assertEquals(9, pack.specialRooms().get("stair_room").width());
        assertEquals(2, pack.specialRooms().get("stair_room").depth());
        assertEquals(3, pack.specialRooms().get("stair_room_spiral").width());
        assertEquals(5, pack.specialRooms().get("stair_room_spiral").depth());
        assertEquals(java.util.List.of(1),
                pack.specialRooms().get("stair_room").storeys());
        assertEquals("chimney", pack.component("chimney").id());
    }

    @Test
    void aPackCannotSilentlyBorrowAnotherPacksProfile() {
        StylePack pack = StylePackRegistry.defaultPack();
        assertThrows(IllegalArgumentException.class,
                () -> pack.component("missing_window"));
        assertTrue(pack.components().containsKey("entry_door_single"));
        assertThrows(ConfigException.class,
                () -> ConfigLoader.loadBundledStylePack("missing_pack"));
    }

    @Test
    void specialRoomsKeepTheirPackDeclarationOrder() throws java.io.IOException {
        List<String> declared;
        try (var input = StylePackTest.class.getResourceAsStream(
                "/buildgen/configs/styles/plains/pack.json")) {
            declared = JsonParser.parseString(new String(input.readAllBytes(), StandardCharsets.UTF_8))
                    .getAsJsonObject().getAsJsonArray("specialRooms").asList().stream()
                    .map(element -> element.getAsString()).toList();
        }
        assertEquals(declared, List.copyOf(StylePackRegistry.defaultPack().specialRooms().keySet()),
                "special-room fallback order is part of the pack declaration");
    }

    @Test
    void aSecondPackLoadsWithTheSameBuildingShape() {
        StylePack second = ConfigLoader.loadBundledStylePack("test_second");
        assertEquals("test_second", second.id());
        assertFalse(second.prototype());
        assertTrue(second.components().isEmpty());
        assertEquals("default", second.roomStructures().get("default").id());

        String buildingJson = "{\"id\":\"house\",\"category\":\"residential\","
                + "\"style\":\"test_second\",\"content\":\"house_content\","
                + "\"roof\":{\"kind\":\"default\"},"
                + "\"floors\":[{\"floors\":1,\"weight\":100}],"
                + "\"rooms\":{\"required\":[{\"id\":\"living\",\"type\":\"LIVING\","
                + "\"dimensions\":[{\"width\":10,\"depth\":10}]}]},"
                + "\"components\":{}}";
        BuildingConfig building = ConfigLoader.parseBuilding(buildingJson);
        ContentConfig content = ConfigLoader.loadBundledContent("house_content");
        ConfigLoader.Bundle bundle = ConfigLoader.loadBundle(
                second.material(), building, content);
        assertEquals("test_second", bundle.material().id());
        assertEquals(building, bundle.building());

        assertThrows(ConfigException.class,
                () -> ConfigLoader.loadBundle(second.material(),
                        ConfigLoader.loadBundledBuilding("house"), content));
    }
}
