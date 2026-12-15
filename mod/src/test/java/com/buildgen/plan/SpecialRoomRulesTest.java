package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigLoader;
import com.buildgen.config.RoomStructureProfile;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.LoadedStylePack;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.StylePack;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** Special rooms use the normal room shell/ceiling/corner rules before layer edits. */
class SpecialRoomRulesTest {
    private static List<BlockIntent> plan(StylePack style) {
        GroundFloorPlan ground = TestPlans.straight(12L, 5);
        BuildingShell shell = ShellBuilder.build(ground);
        DoorPlan doors = DoorPlanner.plan(ground);
        MaterialPalette palette = MaterialResolver.resolve(style, ground.rootSeed());
        BuildingConfig config = ConfigLoader.loadBundledBuilding("house");
        return HouseBlockPlanner.singleFloor(
                ground, shell, doors, palette, Orientation.of(Direction.NORTH),
                List.of(new ComponentSetting(StairRoomComponent.ID)), config, style);
    }

    private static Map<LocalPos, BlockIntent> winners(List<BlockIntent> intents) {
        Map<LocalPos, BlockIntent> map = new HashMap<>();
        for (BlockIntent intent : intents) {
            BlockIntent old = map.get(intent.pos());
            if (old == null || old.priority() <= intent.priority()) {
                map.put(intent.pos(), intent);
            }
        }
        return map;
    }

    private static StylePack styleWith(RoomStructureProfile structure) {
        StylePack plains = ConfigLoader.loadBundledStylePack("plains");
        Map<String, RoomStructureProfile> structures = new HashMap<>(plains.roomStructures());
        structures.put("default", structure);
        return new LoadedStylePack(plains.id(), plains.prototype(), Set.of(),
                plains.material(), plains.components(), structures, plains.specialRooms());
    }

    @Test
    void defaultStairLayerLeavesNormalWallsFloorAndCeilingAlone() {
        StylePack style = ConfigLoader.loadBundledStylePack("plains");
        GroundFloorPlan ground = TestPlans.straight(12L, 5);
        RoomPlan stair = ground.stairRoom().orElseThrow();
        assertEquals(RoomType.STAIR_ROOM, stair.spec().type());
        assertTrue(stair.spec().type().publicSpace());
        assertTrue(stair.spec().type().copyToUpper());
        int floorY = ground.floor().floorY();
        int roofY = floorY + ground.program().storeyHeight();
        Map<LocalPos, BlockIntent> byPos = winners(plan(style));

        assertTrue(byPos.values().stream()
                        .noneMatch(intent -> intent.owner().equals("component.stair_rooms")
                                && intent.state().id().equals("minecraft:air")),
                "the default stair table must only carve where AIR is explicit");
        for (CellSet.Cell cell : stair.cells()) {
            LocalPos floorPos = new LocalPos(cell.x(), 0, cell.z()
                    + HouseBlockPlanner.FORWARD_OFFSET);
            BlockIntent floor = byPos.get(floorPos);
            assertEquals("floor.ground", floor.owner(),
                    "placeholder stair layer must preserve the normal room floor");
        }
        BuildingShell shell = ShellBuilder.build(ground);
        for (WallInfo info : shell.walls().values()) {
            if (!info.roomIds().contains(stair.id())) {
                continue;
            }
            LocalPos wallPos = new LocalPos(info.pos().x(), 0,
                    info.pos().z() + HouseBlockPlanner.FORWARD_OFFSET);
            BlockIntent wall = byPos.get(wallPos);
            assertTrue(wall.owner().equals("wall")
                            || wall.owner().startsWith("corner.post"),
                    "placeholder stair layer must preserve the normal room wall/corner");
        }
        boolean ceiling = byPos.values().stream()
                .anyMatch(intent -> intent.owner().startsWith("ceiling.")
                        && stair.cells().contains(
                                intent.pos().right(),
                                intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET));
        assertTrue(ceiling, "the default room ceiling rules must cover the stair room");
    }

    @Test
    void changingRoomStructureRulesChangesSpecialRoomCeilingsAndCornerPosts() {
        StylePack plains = ConfigLoader.loadBundledStylePack("plains");
        GroundFloorPlan ground = TestPlans.straight(12L, 5);
        RoomPlan stair = ground.stairRoom().orElseThrow();
        BuildingConfig config = ConfigLoader.loadBundledBuilding("house");
        CellSet.Builder stairCornerBuilder = CellSet.builder();
        for (CellSet.Cell corner : stair.cornerPostCells()) {
            stairCornerBuilder.add(new RectInt(corner.x(), corner.x() + 1,
                    corner.z(), corner.z() + 1));
        }
        CellSet stairCorners = stairCornerBuilder.build();
        assertFalse(HouseBlockPlanner.plannedCornerPosts(
                        ground.floor(), config, plains).intersection(stairCorners).isEmpty(),
                "default room rules give the stair room corner posts");
        List<BlockIntent> defaultOut = plan(plains);
        assertTrue(defaultOut.stream().anyMatch(intent ->
                        intent.owner().startsWith("ceiling.")
                                && stair.cells().contains(intent.pos().right(),
                                        intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET)),
                "default room rules cap the stair room ceiling");

        RoomStructureProfile off = new RoomStructureProfile(
                "default", false, false,
                new RoomStructureProfile.BeamRing(false, MaterialSlot.CORNER_POST),
                new RoomStructureProfile.TrimRule(false, MaterialSlot.STAIRS, 0),
                new RoomStructureProfile.FillRule(false, MaterialSlot.SLAB));
        StylePack custom = styleWith(off);
        List<BlockIntent> out = plan(custom);
        assertTrue(out.stream().noneMatch(intent ->
                        intent.owner().startsWith("ceiling.")
                                && stair.cells().contains(intent.pos().right(),
                                        intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET)),
                "ceilingCap=false must remove the stair room ceiling too");
        assertTrue(HouseBlockPlanner.plannedCornerPosts(
                        ground.floor(), config, custom).intersection(stairCorners).isEmpty(),
                "cornerPosts=false must remove the stair room corner posts too");
        assertTrue(out.stream().anyMatch(intent -> intent.owner().equals("wall")
                        && !stair.cells().contains(intent.pos().right(),
                                intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET)),
                "normal walls remain after the rule edit");
    }
}
