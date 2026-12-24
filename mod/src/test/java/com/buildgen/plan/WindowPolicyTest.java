package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigLoader;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.PlainsStyleProfile;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Window component activation and room/storey inheritance through the real planner. */
class WindowPolicyTest {
    private static final MaterialPalette PALETTE =
            MaterialResolver.resolve(new PlainsStyleProfile(), 0L);
    private static final Orientation NORTH = Orientation.of(
            net.minecraft.core.Direction.NORTH);

    @Test
    void aRoomRuleActivatesWindowsWhenTheHouseRuleIsDisabled() {
        BuildingConfig config = config("""
                "components":{"windows":{"enabled":false,"chance":0,"count":1,"widthPriority":[2,1]}},
                "rooms":{"required":[{"id":"living","type":"LIVING","dimensions":[{"width":10,"depth":10}],"components":{
                  "windows":{"widthPriority":[2,1],"storeys":{"1":{"chance":100,"count":1}}}}}]}
                """);
        assertTrue(wallPanes(config) > 0,
                "the room-level rule must activate the component");
    }

    @Test
    void aHouseDefaultAppliesToEveryActualRoom() {
        BuildingConfig config = config("""
                "components":{"windows":{"enabled":true,"chance":100,"count":1,"widthPriority":[2,1],
                  "storeys":{"1":{"chance":100,"count":1}}}},
                "rooms":{"required":[{"id":"living","type":"LIVING","dimensions":[{"width":10,"depth":10}]}]}
                """);
        assertTrue(wallPanes(config) >= 2,
                "a house-level rule is the default for every actual room");
    }

    @Test
    void aStoreyTwoOnlyRuleIsIgnoredOnASingleStoreyHouse() {
        BuildingConfig config = config("""
                "components":{"windows":{"enabled":false,"chance":0,"count":1,"widthPriority":[2,1]}},
                "rooms":{"required":[{"id":"living","type":"LIVING","dimensions":[{"width":10,"depth":10}],"components":{
                  "windows":{"storeys":{"2":{"chance":100,"count":3}}}}}]}
                """);
        assertEquals(0, wallPanes(config));
    }

    private static int wallPanes(BuildingConfig config) {
        GroundFloorPlan ground = TestPlans.straight(7L, 5);
        BuildingShell shell = ShellBuilder.build(ground);
        DoorPlan doors = DoorPlanner.plan(ground);
        List<BlockIntent> intents = HouseBlockPlanner.singleFloor(
                ground, shell, doors, PALETTE, NORTH,
                List.of(new ComponentSetting(WindowComponent.ID)), config);
        return (int) intents.stream()
                .filter(intent -> intent.owner().equals("component.windows"))
                .count();
    }

    private static BuildingConfig config(String body) {
        String json = "{\"id\":\"window_policy\",\"category\":\"residential\","
                + "\"style\":\"plains\",\"content\":\"house_content\","
                + "\"roof\":{\"kind\":\"default\",\"gableWindows\":{\"enabled\":false,"
                + "\"chance\":0,\"count\":1}},"
                + "\"floors\":[{\"floors\":1,\"weight\":100}],"
                + body + "}";
        return ConfigLoader.parseBuilding(json);
    }
}
