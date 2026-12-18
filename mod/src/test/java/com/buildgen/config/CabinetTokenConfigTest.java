package com.buildgen.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Cabinet tokens use the shared ComponentProfile action schema. */
class CabinetTokenConfigTest {
    private static final String BASE = """
            {"id":"r","placement":{"type":"cabinet"},"wall":{"distance":[0]},
             "tokens":{"C":{"kind":"MATERIAL","slot":"FINE_CABINET"},
                       "R":{"kind":"RANDOM","facing":"INTO_ROOM","choices":[
                         {"slot":"FINE_CABINET","weight":3},{"slot":"FINE_DRAWER"}]}},
             "widths":[{"id":"one","width":1,"sections":[{"anchors":["STOREY_1"],"offset":1,"grid":["R"]}]}]}
            """;

    @Test
    void randomTokensParseChoicesWithDefaultWeight() {
        ComponentProfile valid = ConfigLoader.parseCabinetProfile(BASE);
        assertEquals(2, valid.actionAt('R').choices().size());
        assertEquals(3, valid.actionAt('R').choices().get(0).weight());
        assertEquals(1, valid.actionAt('R').choices().get(1).weight());
        assertEquals(ComponentProfile.TokenKind.RANDOM, valid.actionAt('R').kind());
        assertThrows(ConfigException.class, () -> ConfigLoader.parseFurnitureTemplate(BASE));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(
                BASE.replace("{\"slot\":\"FINE_DRAWER\"}", "{\"slot\":\"FINE_DRAWER\",\"weight\":0}")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(
                BASE.replace("{\"slot\":\"FINE_DRAWER\"}", "{}")));
    }

    @Test
    void omittedSectionAnchorsDefaultToEveryOrdinaryStoreyForCabinetsToo() {
        String defaulted = BASE.replace("\"anchors\":[\"STOREY_1\"],", "");
        ComponentProfile.SectionSpec section = ConfigLoader.parseCabinetProfile(defaulted)
                .widths().get(0).sections().get(0);
        assertTrue(section.defaultsToAllStoreys());
        assertTrue(section.appliesTo(ComponentProfile.Anchor.STOREY_1));
        assertTrue(section.appliesTo(ComponentProfile.Anchor.STOREY_2));
        assertFalse(section.appliesTo(ComponentProfile.Anchor.ROOF));
        assertFalse(section.appliesTo(ComponentProfile.Anchor.ROOF_PLUS));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(
                BASE.replace("\"anchors\":[\"STOREY_1\"]", "\"anchors\":[]")));
    }

    @Test
    void cabinetVariantsValidateTokensWidthsAndAnchors() {
        String base = """
                {"id":"bad_cabinet","placement":{"type":"cabinet"},"tokens":{"C":"FINE_CABINET"},
                 "widths":[{"id":"one","width":1,"sections":[{"anchors":["STOREY_1"],"offset":1,"grid":["C"]}]}]}
                """;
        assertEquals("bad_cabinet", ConfigLoader.parseCabinetProfile(base).id());
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(
                base.replace("\"placement\":{\"type\":\"cabinet\"}", "\"placement\":{\"type\":\"room\"}")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(
                base.replace("\"width\":1", "\"width\":0")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(
                base.replace("\"width\":1", "\"weight\":-1, \"width\":1")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(
                base.replace("\"id\":\"one\",", "")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(
                base.replace("\"anchors\":[\"STOREY_1\"]", "\"anchors\":[\"ROOF\"]")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(
                base.replace("\"grid\":[\"C\"]", "\"grid\":[\"CC\"]")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(
                base.replace("\"tokens\":{\"C\":\"FINE_CABINET\"}", "\"tokens\":{\"CC\":\"FINE_CABINET\"}")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(
                base.replace("\"id\":\"one\"", "\"id\":\"one\",\"use\":\"other\"")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(
                base.replace("\"id\":\"bad_cabinet\"", "\"id\":\"bad_cabinet\",\"extends\":\"missing\"")));
    }
}
