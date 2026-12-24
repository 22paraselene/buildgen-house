package com.buildgen.plan;

import com.buildgen.config.ConfigException;
import com.buildgen.config.ConfigLoader;
import java.util.List;
import java.util.HashSet;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RoomPresetTest {
    private static String config(String entry) {
        return """
                {"id":"fixture","category":"residential","style":"plains","content":"house_content",
                 "roof":{"kind":"default"},"floors":[{"floors":1,"weight":100}],
                 "rooms":{"required":[{"id":"living","type":"LIVING","dimensions":[{"width":8,"depth":7}]},%s]},
                 "components":{}}
                """.formatted(entry);
    }

    @Test
    void presetOverridesAreLocalAndRetainComponentOrder() {
        var b = ConfigLoader.parseBuilding(config("""
                {"id":"guest","preset":"bedroom","count":2,"dimensions":[{"width":9,"depth":7}],
                 "publicSpace":true,"roomStructure":{"kind":"rectangle","profile":"stone_hall"},
                 "components":{"wardrobe":{"enabled":false},"desk_set":{"count":1}}},
                {"id":"plain","preset":"bedroom"}
                """));
        var guest = b.requiredRooms().get(1);
        assertEquals(List.of("bed_set","wardrobe","ceiling_light","desk_set"), List.copyOf(guest.components().keySet()));
        assertFalse(guest.components().get("wardrobe").enabled());
        assertTrue(guest.publicSpace());
        assertEquals("stone_hall", guest.roomStructure().profile());
        assertEquals(new RoomDimensions(9,7), guest.dimensions().choose(19,"test"));
        assertTrue(ComponentRuleResolver.resolve(b, "wardrobe", "plain", 0, 1).enabled());
        assertEquals(2, b.requiredRooms().get(2).dimensions().choices().size());
        var requests = RoomProgramPolicy.choose(3, b.toBlueprint()).required();
        assertEquals(List.of(0,1),requests.stream().filter(r -> r.configRoomId().equals("guest"))
                .map(RoomRequest::copyIndex).toList());
    }

    @Test
    void upperPresetKeepsSeparateStructureAndSizeStream() {
        var json = config("""
                {"id":"guest","preset":"bedroom"}],"upperRequired":[
                {"id":"guest","preset":"bedroom","roomStructure":{"kind":"rectangle","profile":"stone_hall"}}
                """);
        var b = ConfigLoader.parseBuilding(json);
        assertFalse(b.hasExplicitRoomStructure("guest"));
        assertEquals("stone_hall", b.roomStructureFor("upper_guest").profile());
        var rule = b.upperRequiredRooms().getFirst();
        boolean differs = false;
        for (int seed = 0; seed < 80; seed++) {
            var lower = RoomProgramPolicy.choose(seed, b.toBlueprint()).required().getLast();
            var upper = RoomProgramPolicy.request(seed, true, rule.type(), true,
                    rule.id(), 0, rule.dimensions(), rule.publicSpace());
            assertEquals("upper_guest", upper.configRoomId());
            differs |= lower.targetWidth() != upper.targetWidth();
        }
        assertTrue(differs);
    }

    @Test
    void independentDrawsUseWholePairsAndRelativeWeights() {
        var b = ConfigLoader.parseBuilding(config("""
                {"id":"guest","preset":"bedroom","dimensions":[{"width":4,"depth":8},
                 {"width":6,"depth":6,"weight":8},{"width":9,"depth":4}]}
                """));
        var seen = new HashSet<RoomDimensions>();
        int common = 0;
        for (int seed=0; seed<1000; seed++) {
            var target = b.requiredRooms().get(1).dimensions().choose(seed,"test");
            seen.add(target);
            if (target.width()==6) common++;
        }
        assertEquals(java.util.Set.of(new RoomDimensions(4,8), new RoomDimensions(6,6),
                new RoomDimensions(9,4)),seen);
        assertTrue(common > 700 && common < 900);
    }

    @Test
    void malformedOrMissingDimensionsAndUnknownPresetsAreRejected() {
        for (String fields : List.of("\"preset\":\"../bedroom\"", "\"preset\":\"missing\"",
                "\"preset\":\"bedroom\",\"type\":\"LIVING\"", "\"type\":\"BEDROOM\"",
                "\"type\":\"BEDROOM\",\"dimensions\":[]", "\"preset\":\"bedroom\",\"sizes\":[]",
                "\"preset\":\"bedroom\",\"dimensions\":[{\"width\":3,\"depth\":4,\"weight\":0}]",
                "\"type\":\"CORRIDOR\",\"dimensions\":[{\"width\":4,\"depth\":4}]")) {
            assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                    config("{\"id\":\"invalid\","+fields+"}")),fields);
        }
    }
}
