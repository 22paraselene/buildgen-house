package com.buildgen.style;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.ConfigException;
import com.buildgen.config.ConfigLoader;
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
        assertEquals("chimney", pack.component("chimney").id());
    }

    @Test
    void aPackCannotSilentlyBorrowAnotherPacksProfile() {
        StylePack pack = StylePackRegistry.defaultPack();
        assertThrows(IllegalArgumentException.class,
                () -> pack.component("entry_door_single"));
        assertThrows(ConfigException.class,
                () -> ConfigLoader.loadBundledStylePack("missing_pack"));
    }
}
