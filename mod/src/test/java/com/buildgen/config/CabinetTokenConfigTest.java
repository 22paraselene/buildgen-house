package com.buildgen.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.style.MaterialSlot;
import com.buildgen.style.MaterialScope;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Cabinet tokens use the shared ComponentProfile action schema. */
class CabinetTokenConfigTest {
    private static final String BASE = """
            {"id":"r","placement":{"type":"cabinet"},"wall":{"distance":[0]},
             "tokens":{"C":{"kind":"MATERIAL","slot":"CABINET"},
                       "R":{"kind":"RANDOM","facing":"INTO_ROOM","choices":[
                          {"slot":"CABINET","weight":3},{"slot":"DRAWER"}]}},
             "widths":[{"width":1,"sections":[{"anchors":["STOREY_1"],"offset":1,"grid":["R"]}]}]}
            """;

    @Test
    void cabinetStackNeedsMaterialAndPositiveOptionalHeight() {
        var json = BASE.replace("\"tokens\":", """
                "length":{"min":1,"max":4,"perpendicular":true,"stack":{"token":"C"}},
                "tokens":
                """);
        var length = ConfigLoader.parseCabinetProfile(json).length();
        assertTrue(length.perpendicular());
        assertNull(length.stack().maxHeight());
        assertEquals('C', length.stack().token());
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(
                json.replace("\"token\":\"C\"", "\"token\":\"R\"")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(
                json.replace("\"stack\":{", "\"stack\":{\"maxHeight\":0,")));
    }

    @Test
    void randomTokensParseChoicesWithDefaultWeight() {
        ComponentProfile valid = ConfigLoader.parseCabinetProfile(BASE);
        assertEquals(2, valid.actionAt('R').choices().size());
        assertEquals(3, valid.actionAt('R').choices().get(0).weight());
        assertEquals(1, valid.actionAt('R').choices().get(1).weight());
        assertEquals(ComponentProfile.TokenKind.RANDOM, valid.actionAt('R').kind());
        assertEquals(ComponentProfile.TokenKind.RANDOM,
                ConfigLoader.parseFurnitureTemplate(BASE).actionAt('R').kind(),
                "RANDOM is a shared template token, not a cabinet-only extension");
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(
                BASE.replace("{\"slot\":\"DRAWER\"}", "{\"slot\":\"DRAWER\",\"weight\":0}")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(
                BASE.replace("{\"slot\":\"DRAWER\"}", "{}")));
    }

    @Test
    void randomTokensShareTheSamplingScopeVocabulary() {
        String template = """
                {"id":"scoped_random","placement":{"type":"room"},
                 "tokens":{
                   "A":{"slot":"SOFA"},
                   "R":{"kind":"RANDOM","scope":"component","choices":[{"slot":"DRAWER"}]},
                   "B":{"kind":"RANDOM","scope":"block","choices":[{"slot":"CABINET"}]}},
                 "widths":[{"width":1,"sections":[{"offset":1,"grid":["R"]}]}]}
                """;
        ComponentProfile scoped = ConfigLoader.parseFurnitureTemplate(template);
        assertEquals(MaterialScope.HOUSE, scoped.actionAt('A').scope(),
                "MATERIAL inherits its slot's sampling scope");
        assertEquals(MaterialScope.COMPONENT, scoped.actionAt('R').scope());
        assertEquals(MaterialScope.BLOCK, scoped.actionAt('B').scope());
        assertEquals(MaterialScope.HOUSE, ConfigLoader.parseFurnitureTemplate(
                template.replace("\"scope\":\"component\",", "")).actionAt('R').scope(),
                "RANDOM without a scope stays house-scoped");

        assertThrows(ConfigException.class, () -> ConfigLoader.parseFurnitureTemplate(
                template.replace("\"scope\":\"block\"", "\"scope\":\"cell\"")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseFurnitureTemplate(
                template.replace("\"slot\":\"SOFA\"", "\"slot\":\"SOFA\",\"scope\":\"block\"")),
                "only RANDOM carries an explicit scope; MATERIAL inherits its slot");
    }

    @Test
    void materialTokensMayOmitKindAndIntoRoomFacing() {
        String template = """
                {"id":"token_defaults","placement":{"type":"cabinet"},
                 "tokens":{
                   "O":{"slot":"CABINET"},
                   "S":"CABINET",
                   "E":{"kind":"MATERIAL","slot":"CHAIR","facing":"TOWARD_WALL"},
                   "P":{"slot":"NIGHTSTAND","properties":{"facing":"TOWARD_WALL","open":"false"}},
                   "R":{"kind":"RANDOM","choices":[{"slot":"DRAWER"}]},
                   "T":{"kind":"STAIR","slot":"STAIRS"},
                   "L":{"kind":"SLAB","slot":"SLAB"}},
                 "widths":[{"width":1,"sections":[{"anchors":["STOREY_1"],"offset":1,"grid":["O"]}]}]}
                """;
        ComponentProfile profile = ConfigLoader.parseCabinetProfile(template);
        ComponentProfile.TokenAction object = profile.actionAt('O');
        assertEquals(ComponentProfile.TokenKind.MATERIAL, object.kind());
        assertEquals(MaterialSlot.of("CABINET"), object.slot());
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
                template.replace("{\"slot\":\"CABINET\"}", "{\"facing\":\"INTO_ROOM\"}")),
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
                {"id":"bad_cabinet","placement":{"type":"cabinet"},"tokens":{"C":"CABINET"},
                 "widths":[{"width":1,"sections":[{"anchors":["STOREY_1"],"offset":1,"grid":["C"]}]}]}
                """;
        assertEquals("bad_cabinet", ConfigLoader.parseCabinetProfile(base).id());
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(
                base.replace("\"placement\":{\"type\":\"cabinet\"}", "\"placement\":{\"type\":\"room\"}")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(
                base.replace("\"width\":1", "\"width\":0")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(
                base.replace("\"width\":1", "\"weight\":-1, \"width\":1")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(
                base.replace("\"width\":1", "\"id\":\"one\",\"width\":1")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(
                base.replace("\"anchors\":[\"STOREY_1\"]", "\"anchors\":[\"ROOF\"]")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(
                base.replace("\"grid\":[\"C\"]", "\"grid\":[\"CC\"]")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(
                base.replace("\"tokens\":{\"C\":\"CABINET\"}", "\"tokens\":{\"CC\":\"CABINET\"}")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(
                base.replace("\"width\":1", "\"use\":\"other\",\"width\":1")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(
                base.replace("\"id\":\"bad_cabinet\"", "\"id\":\"bad_cabinet\",\"extends\":\"missing\"")));
    }
}
