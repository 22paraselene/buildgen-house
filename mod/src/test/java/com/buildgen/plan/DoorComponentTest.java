package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.ConfigLoader;
import com.buildgen.style.LoadedStylePack;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.StylePack;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** Door blocks ship from layer tables; the planner no longer hardcodes a door id. */
class DoorComponentTest {
    @Test
    void aPackCanReplaceTheDoorBlockSlot() {
        StylePack plains = ConfigLoader.loadBundledStylePack("plains");
        Map<String, ComponentProfile> components = new LinkedHashMap<>(plains.components());
        components.put("entry_door_single", custom("entry_door_single", 3));
        components.put("entry_door_double", custom("entry_door_double", 4));
        components.put("room_door_single", custom("room_door_single", 3));
        components.put("room_door_double", custom("room_door_double", 4));
        StylePack custom = new LoadedStylePack("plains", true, java.util.Set.of(),
                plains.material(), components, plains.roomStructures(), plains.specialRooms());
        GroundFloorPlan ground = TestPlans.straight(7L, 5);
        BuildingShell shell = ShellBuilder.build(ground);
        DoorPlan doors = DoorPlanner.plan(ground);
        MaterialPalette palette = MaterialResolver.resolve(custom, ground.rootSeed());
        List<BlockIntent> intents = HouseBlockPlanner.singleFloor(
                ground, shell, doors, palette, Orientation.of(Direction.NORTH),
                List.of(new ComponentSetting(DoorComponent.ID)),
                ConfigLoader.loadBundledBuilding("house"), custom);
        List<BlockIntent> leaves = intents.stream()
                .filter(intent -> intent.owner().startsWith("door.")
                        && intent.state().property("half").isPresent())
                .toList();
        assertFalse(leaves.isEmpty(), "the door component must write door blocks");
        assertTrue(leaves.stream().allMatch(intent -> intent.state().id()
                        .equals(palette.wall().id())),
                "the DOOR token slot must select the configured block, not a fixed door");
    }

    private static ComponentProfile custom(String id, int width) {
        String row = width == 3 ? ".d." : ".dD.";
        String upper = width == 3 ? ".u." : ".uU.";
        return ConfigLoader.parseComponentProfile("""
                {"id":"%s","wall":{"line":2},"tokens":{
                  "d":{"kind":"DOOR","slot":"WALL","half":"LOWER","hinge":"LEFT"},
                  "D":{"kind":"DOOR","slot":"WALL","half":"LOWER","hinge":"RIGHT"},
                  "u":{"kind":"DOOR","slot":"WALL","half":"UPPER","hinge":"LEFT"},
                  "U":{"kind":"DOOR","slot":"WALL","half":"UPPER","hinge":"RIGHT"},
                  ".":"NONE"},
                 "glyphSlots":{},
                 "widths":[{"width":%d,"sections":[
                   {"anchors":["STOREY_1"],"offset":1,"grid":["....","%s","...."]},
                   {"anchors":["STOREY_1"],"offset":2,"grid":["....","%s","...."]}]}]}
                """.formatted(id, width, row, upper));
    }
}
