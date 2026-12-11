package com.buildgen.style;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The sample house is a prototype and must stay out of biome style selection. */
class StyleRegistryTest {

    @Test
    void plainsIsRegisteredAsThePrototype() {
        StyleProfile plains = StyleRegistry.find("plains").orElseThrow();
        assertTrue(plains.prototype());
        assertEquals("plains", plains.id());
        assertTrue(StyleRegistry.findPrototype("plains").isPresent());
        assertEquals(1, StyleRegistry.prototypes().size());
        assertTrue(StyleRegistry.prototypeIds().contains("plains"));
    }

    @Test
    void thePrototypeIsNeverABiomeStyle() {
        assertTrue(StyleRegistry.biomeStyles().isEmpty(),
                "no biome style ships yet, and the prototype must not count as one");
        assertFalse(StyleRegistry.findBiome("plains").isPresent());
        assertTrue(StyleRegistry.find("plains").isPresent(),
                "an explicit command may still name the prototype");
        assertTrue(StyleRegistry.ids().contains("plains"));
    }
}