package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ComponentProfile;
import com.buildgen.config.ConfigLoader;
import com.buildgen.config.RoomStructureProfile;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.LoadedStylePack;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.StylePack;
import java.util.HashSet;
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
        var byPos = ComponentWorld.of(plan(style), floorY);
        var profile = style.component(StairRoomComponent.ID);
        var span = new ComponentPlacement.StoreySpan(ComponentProfile.Anchor.STOREY_1,
                floorY, floorY + ground.program().storeyHeight() + 1);
        var expected = new HashSet<LocalPos>();
        var bounds = stair.projectionCube();
        var reservation = ground.stair().orElseThrow();
        var ascent = reservation.ascentFacing().orElseThrow().facing();
        var depth = Orientation.directionOf(reservation.entryDoorEdge().side()).getOpposite();
        var variant = profile.widthVariant(ascent.getAxis() == Direction.Axis.X ? bounds.width() : bounds.height());
        int x0 = ascent == Direction.WEST || depth == Direction.WEST ? bounds.x1() - 1 : bounds.x0();
        int z0 = ascent == Direction.NORTH || depth == Direction.NORTH ? bounds.z1() - 1 : bounds.z0();
        for (var layer : ComponentProfileRenderer.storeyRows(variant, span).entrySet()) {
            for (var section : layer.getValue()) {
                for (int z = 0; z < section.grid().size(); z++) {
                    String row = section.grid().get(z);
                    for (int x = 0; x < row.length(); x++) {
                        if (row.charAt(x) != '~') continue;
                        int px = x0 + x * ascent.getStepX() + z * depth.getStepX();
                        int pz = z0 + x * ascent.getStepZ() + z * depth.getStepZ();
                        expected.add(new LocalPos(px, layer.getKey() - floorY, pz + HouseBlockPlanner.FORWARD_OFFSET));
                    }
                }
            }
        }
        assertFalse(expected.isEmpty());
        var actual = new HashSet<LocalPos>();
        for (var intent : byPos.values()) {
            if (intent.owner().equals("component.stair_rooms") && intent.state().id().equals("minecraft:air")) {
                actual.add(intent.pos());
            }
        }
        assertEquals(expected, actual, "only authored AIR cells may be cleared, including carried rows");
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

        RoomStructureProfile plain = new RoomStructureProfile("default");
        StylePack custom = styleWith(plain);
        List<BlockIntent> out = plan(custom);
        assertTrue(out.stream().noneMatch(intent ->
                        (intent.owner().equals("ceiling.trim")
                                || intent.owner().equals("ceiling.beam"))
                                && stair.cells().contains(intent.pos().right(),
                                        intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET)),
                "a plain base cube replaces the default ceiling trim/beam too");
        assertTrue(HouseBlockPlanner.plannedCornerPosts(
                        ground.floor(), config, custom).intersection(stairCorners).isEmpty(),
                "cornerPosts=false must remove the stair room corner posts too");
        assertTrue(out.stream().anyMatch(intent -> intent.owner().equals("wall")
                        && !stair.cells().contains(intent.pos().right(),
                                intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET)),
                "normal walls remain after the rule edit");
    }
}
