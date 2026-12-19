package com.buildgen.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.style.MaterialSlot;
import java.util.Map;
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
    void materialTokensMayOmitKindAndIntoRoomFacing() {
        String template = """
                {"id":"token_defaults","placement":{"type":"cabinet"},
                 "tokens":{
                   "O":{"slot":"FINE_CABINET"},
                   "S":"FINE_CABINET",
                   "E":{"kind":"MATERIAL","slot":"FINE_CHAIR","facing":"TOWARD_WALL"},
                   "P":{"slot":"NIGHTSTAND","properties":{"facing":"TOWARD_WALL","open":"false"}},
                   "R":{"kind":"RANDOM","choices":[{"slot":"FINE_DRAWER"}]},
                   "T":{"kind":"STAIR","slot":"STAIRS"},
                   "L":{"kind":"SLAB","slot":"SLAB"}},
                 "widths":[{"id":"one","width":1,"sections":[{"anchors":["STOREY_1"],"offset":1,"grid":["O"]}]}]}
                """;
        ComponentProfile profile = ConfigLoader.parseCabinetProfile(template);
        ComponentProfile.TokenAction object = profile.actionAt('O');
        assertEquals(ComponentProfile.TokenKind.MATERIAL, object.kind());
        assertEquals(MaterialSlot.of("FINE_CABINET"), object.slot());
        assertEquals(TokenFacing.INTO_ROOM, object.facing());
        assertTrue(object.properties().isEmpty());
        assertEquals(object, profile.actionAt('S'),
                "the slot string shorthand and the minimal object carry the same action");

        assertEquals(TokenFacing.TOWARD_WALL, profile.actionAt('E').facing(),
                "an explicit non-default facing is preserved");
        ComponentProfile.TokenAction pinned = profile.actionAt('P');
        assertNull(pinned.facing(),
                "properties.facing keeps the fixed direction without a second injected facing");
        assertEquals(Map.of("facing", "TOWARD_WALL", "open", "false"), pinned.properties());

        ComponentProfile.TokenAction random = profile.actionAt('R');
        assertEquals(ComponentProfile.TokenKind.RANDOM, random.kind());
        assertNull(random.facing(), "RANDOM is not MATERIAL and keeps its existing facing rule");
        assertEquals(TokenFacing.TOWARD_WALL, profile.actionAt('T').facing());
        assertNull(profile.actionAt('L').facing());

        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(
                template.replace("{\"slot\":\"FINE_CABINET\"}", "{\"facing\":\"INTO_ROOM\"}")),
                "a default kind still needs a slot or block selector");
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(
                template.replace("\"facing\":\"TOWARD_WALL\"}",
                        "\"facing\":\"TOWARD_WALL\",\"properties\":{\"facing\":\"INTO_ROOM\"}}")),
                "explicit facing and properties.facing still conflict");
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
