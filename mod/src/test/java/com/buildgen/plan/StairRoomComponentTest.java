package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.ConfigLoader;
import com.buildgen.style.LoadedStylePack;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.PlainsStyleProfile;
import com.buildgen.style.StylePack;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** Stair-room walls are layer-table data, not a planner wall pass. */
class StairRoomComponentTest {
    @Test
    void defaultTableWritesTheAnnexWallRingForBothStairKinds() {
        for (GroundFloorPlan ground : List.of(
                TestPlans.straight(12L, 5), TestPlans.spiral(2L))) {
            List<BlockIntent> intents = singleFloor(ground,
                    ConfigLoader.loadBundledStylePack("plains"));
            assertTrue(intents.stream().anyMatch(
                            intent -> intent.owner().equals("component.stair_rooms")),
                    "the stair component must write the annex walls");
        }
    }

    @Test
    void packCanReplaceEveryWallTokenWithAir() {
        StylePack plains = ConfigLoader.loadBundledStylePack("plains");
        Map<String, ComponentProfile> components = new LinkedHashMap<>(plains.components());
        components.put("stair_rooms", ConfigLoader.parseComponentProfile("""
                {"id":"stair_rooms","tokens":{"W":"AIR",".":"NONE"},
                 "glyphSlots":{},
                 "widths":[
                   {"width":11,"sections":[{"anchors":["STOREY_1"],"offset":0,
                    "grid":["W.........W","W.........W","W.........W","WWWWWWWWWWW"]}]},
                   {"width":7,"sections":[{"anchors":["STOREY_1"],"offset":0,
                    "grid":["W.....W","W.....W","W.....W","W.....W","WWWWWWW"]}]},
                   {"width":5,"sections":[{"anchors":["STOREY_1"],"offset":0,
                    "grid":["W...W","W...W","W...W","W...W","W...W","W...W","WWWWW"]}]}]}
                """));
        StylePack custom = new LoadedStylePack("plains", true, java.util.Set.of(),
                plains.material(), components, plains.roomStructures(), plains.specialRooms());
        GroundFloorPlan ground = TestPlans.straight(12L, 5);
        List<BlockIntent> intents = singleFloor(ground, custom);
        assertTrue(intents.stream()
                        .filter(intent -> intent.owner().equals("component.stair_rooms"))
                        .allMatch(intent -> intent.state() == BlockSpec.AIR),
                "an AIR wall token must replace the wall block instead of silently keeping it");
    }

    private static List<BlockIntent> singleFloor(GroundFloorPlan ground, StylePack style) {
        BuildingShell shell = ShellBuilder.build(ground);
        DoorPlan doors = DoorPlanner.plan(ground);
        MaterialPalette palette = MaterialResolver.resolve(style, ground.rootSeed());
        return HouseBlockPlanner.singleFloor(
                ground, shell, doors, palette, Orientation.of(Direction.NORTH),
                List.of(new ComponentSetting(StairRoomComponent.ID)),
                ConfigLoader.loadBundledBuilding("house"), style);
    }
}
