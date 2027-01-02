package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigLoader;
import java.util.List;
import org.junit.jupiter.api.Test;

/** House defaults, room overrides, storey replacement and room identity. */
class ComponentRuleResolverTest {
    private static final BuildingConfig CONFIG = ConfigLoader.parseBuilding("""
            {"id":"policy_test","category":"residential","style":"plains",
            "content":"house_content","roof":{"kind":"default"},
            "floors":[{"floors":1,"weight":100}],
            "rooms":{
              "required":[
                {"id":"living","type":"LIVING","dimensions":[{"width":10,"depth":10}],"components":{
                  "windows":{"storeys":{"1":{"chance":100,"count":3}}},
                  "chimney":{"enabled":true,"chance":100,"count":2}
                }},
                {"id":"kitchen","type":"KITCHEN","dimensions":[{"width":10,"depth":10}],"components":{
                  "windows":{"enabled":false}
                }}
              ],
              "optional":[
                {"id":"storage","type":"STORAGE","dimensions":[{"width":10,"depth":10}],"chance":100,"maxCount":1}
              ]
            },
            "components":{
              "windows":{"enabled":true,"chance":75,"count":1,
                "storeys":{"1":{"chance":80,"count":2},"2":{"chance":70,"count":1}},
                "widthPriority":[3,2,1],"fallbackOne":true}
            }}
            """);

    @Test
    void roomStoreyReplacesOnlyThatStoreyAndKeepsTheHouseDefaultElsewhere() {
        ComponentRuleResolver.ResolvedRule living1 =
                ComponentRuleResolver.resolve(CONFIG, "windows", "living", 0, 1);
        assertTrue(living1.enabled());
        assertEquals(100, living1.chance());
        assertEquals(3, living1.count().max());
        assertEquals(List.of(3, 2, 1), living1.widthPriority(),
                "room storey override inherits house widthPriority when unspecified");
        assertTrue(living1.fallbackOne(),
                "room storey override inherits house fallbackOne when unspecified");

        ComponentRuleResolver.ResolvedRule living2 =
                ComponentRuleResolver.resolve(CONFIG, "windows", "living", 0, 2);
        assertTrue(living2.enabled());
        assertEquals(70, living2.chance());
        assertEquals(1, living2.count().max());
        assertEquals(List.of(3, 2, 1), living2.widthPriority());
    }

    @Test
    void roomDisabledRuleBlocksTheHouseDefaultForEveryStorey() {
        for (int storey = 1; storey <= 2; storey++) {
            ComponentRuleResolver.ResolvedRule kitchen =
                    ComponentRuleResolver.resolve(CONFIG, "windows", "kitchen", 0, storey);
            assertFalse(kitchen.enabled(), "storey " + storey);
            assertEquals(0, kitchen.chance());
        }
    }

    @Test
    void aRoomRuleCanActivateAComponentThatHasNoHouseDefault() {
        ComponentRuleResolver.ResolvedRule chimney =
                ComponentRuleResolver.resolve(CONFIG, "chimney", "living", 0, 1);
        assertTrue(chimney.enabled());
        assertEquals(100, chimney.chance());
        assertEquals(2, chimney.count().max());

        ComponentRuleResolver.ResolvedRule other =
                ComponentRuleResolver.resolve(CONFIG, "chimney", "storage", 0, 1);
        assertFalse(other.enabled(), "only the room with a chimney rule may place one");
    }

    @Test
    void aRuntimeOnlyRoomFallsBackToTheHouseDefault() {
        ComponentRuleResolver.ResolvedRule freeRoom =
                ComponentRuleResolver.resolve(CONFIG, "windows", "upper_bedroom", 0, 2);
        assertTrue(freeRoom.enabled());
        assertEquals(70, freeRoom.chance());
    }
}
