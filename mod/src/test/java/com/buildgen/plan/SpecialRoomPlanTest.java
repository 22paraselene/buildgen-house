package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigException;
import com.buildgen.config.ConfigLoader;
import com.buildgen.config.LayoutConfig;
import com.buildgen.config.SpecialRoomTemplate;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.style.LoadedStylePack;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.PlainsStyleProfile;
import com.buildgen.style.StylePack;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** Batch D: template-driven special rooms, join semantics and wall overlay. */
class SpecialRoomPlanTest {
    private static final long SEED = 12L;
    private static final int FLOOR_Y = 64;
    private static final int STOREY = 5;

    private static StylePack styleWith(Map<String, SpecialRoomTemplate> extra) {
        StylePack plains = ConfigLoader.loadBundledStylePack("plains");
        Map<String, SpecialRoomTemplate> templates = new LinkedHashMap<>(plains.specialRooms());
        templates.putAll(extra);
        return new LoadedStylePack("test_special", false, Set.<String>of(), plains.material(),
                plains.components(), plains.roomStructures(), templates, plains.doors());
    }

    private static SpecialRoomTemplate template(String id, String json) {
        return ConfigLoader.parseSpecialRoomTemplate(id, json);
    }

    private static Map<String, BuildingConfig.SpecialRoomRule> rules(
            String ruleId, String templateId, int chance) {
        return Map.of(ruleId, new BuildingConfig.SpecialRoomRule(templateId, chance, 1));
    }

    private static SpecialRoomTemplate straightOverrideTemplate() {
        return template("stair_override", """
                {"kind":"stair","size":{"width":9,"depth":2},"storeys":[1],
                 "optional":true,"joinable":true,"join":{"side":"BOTTOM"},
                 "mergeIntoHost":true,
                 "walls":{"defaultSlot":"CORNER_POST","sections":[
                   {"side":"BOTTOM","grid":["WALL WALL WALL WALL WALL WALL WALL WALL WALL"]},
                   {"side":"TOP","grid":["WALL WALL WALL WALL WALL WALL WALL WALL WALL"]}]}}
                """);
    }

    private static SpecialRoomPlan overridePlan() {
        return new SpecialRoomPlan("stair", straightOverrideTemplate(),
                StairKind.STRAIGHT, SpecialRoomPlan.STAIR_ROOM_ID, 1);
    }

    @Test
    void bundledStraightTemplateDrivesTheActualStairRoomSize() {
        GroundFloorPlan plan = TestPlans.straight(SEED, 5);
        StairReservation stair = plan.stair().orElseThrow();
        RoomPlan annex = plan.stairRoom().orElseThrow();
        assertEquals(SpecialRoomPlan.STAIR_ROOM_ID, annex.id());
        assertEquals(StairKind.STRAIGHT, stair.kind());
        RectInt bounds = annex.bounds().orElseThrow();
        assertTrue((bounds.width() == 9 && bounds.height() == 2)
                        || (bounds.width() == 2 && bounds.height() == 9),
                "template fixed size 9x2 (or its transpose) must own the room: " + bounds);
        assertEquals(bounds.width() * bounds.height(), annex.area(),
                "a straight template annex fills its fixed rectangle");
        assertEquals(2, plan.effectiveFloors());
        assertEquals(SpecialRoomPlan.STRAIGHT_TREADS, stair.treadCount());
        assertEquals(5, StairFlightPlanner.floorRise(stair),
                "the reservation, not the template comment, proves the fit");
    }

    @Test
    void bundledSpiralTemplateDrivesTheActualStairRoomSize() {
        GroundFloorPlan plan = TestPlans.spiral(2L);
        StairReservation stair = plan.stair().orElseThrow();
        RoomPlan annex = plan.stairRoom().orElseThrow();
        assertEquals(StairKind.SPIRAL, stair.kind());
        RectInt bounds = annex.bounds().orElseThrow();
        assertTrue((bounds.width() == 3 && bounds.height() == 5)
                        || (bounds.width() == 5 && bounds.height() == 3),
                "template fixed size 3x5 (or its transpose) must own the room: " + bounds);
        assertEquals(14, annex.area(), "well ring plus two-row landing strip");
        assertEquals(10, stair.treadCount());
    }

    @Test
    void aTemplateThatDoesNotFitAnyRealStairShapeFailsAtLoad() {
        assertThrows(ConfigException.class, () -> template("bad", """
                {"kind":"stair","size":{"width":8,"depth":2},"storeys":[1],
                 "joinable":true,"join":{"side":"BOTTOM"},"mergeIntoHost":true,
                 "walls":{"defaultSlot":"WALL","sections":[]}}
                """));
        assertThrows(ConfigException.class, () -> template("bad", """
                {"kind":"porch","size":{"width":3,"depth":3},"storeys":[1],
                 "walls":{"defaultSlot":"WALL","sections":[]}}
                """));
        assertThrows(ConfigException.class, () -> template("bad", """
                {"kind":"stair","size":{"width":9,"depth":2},"storeys":[2],
                 "joinable":true,"join":{"side":"BOTTOM"},"mergeIntoHost":true,
                 "walls":{"defaultSlot":"WALL","sections":[]}}
                """));
    }

    @Test
    void joinOpensOnlyTheBottomContactSegment() {
        SpecialRoomPlan plan = overridePlan();
        RectInt rect = new RectInt(0, 9, -2, 0);
        CellSet annex = plan.roomCells(rect, Side.NORTH);
        CellSet host = CellSet.of(new RectInt(0, 5, 0, 10));
        CellSet contact = plan.contactCells(annex, host, Side.NORTH);
        assertEquals(5, contact.size(),
                "only the columns backed by host clear cells are joined");
        for (CellSet.Cell cell : contact) {
            assertEquals(-1, cell.z(), "BOTTOM row faces the host after rotation");
            assertTrue(cell.x() < 5);
        }

        CellSet wallCells = ShellBuilder.dilate(annex)
                .difference(annex).difference(host);
        Map<GridPos, MaterialSlot> slots =
                plan.wallSlots(annex, wallCells, Side.NORTH, FLOOR_Y, STOREY);
        for (int x = 5; x < 9; x++) {
            assertEquals(MaterialSlot.WALL, slots.get(new GridPos(x, FLOOR_Y, 0)),
                    "bottom cells off the contact segment keep the declared wall");
        }
        for (int x = 0; x < 5; x++) {
            assertFalse(slots.containsKey(new GridPos(x, FLOOR_Y, 0)),
                    "the joined contact segment carries no wall to override");
        }
        assertEquals(MaterialSlot.WALL, slots.get(new GridPos(0, FLOOR_Y, -3)),
                "TOP section row 0 overrides the template default wall");
        assertEquals(MaterialSlot.CORNER_POST, slots.get(new GridPos(0, FLOOR_Y + 1, -3)),
                "rows without a section token keep the template default slot");
    }

    @Test
    void unjoinedBottomEdgeStillKeepsItsNormalWall() {
        SpecialRoomPlan plan = overridePlan();
        RectInt rect = new RectInt(0, 9, -5, -3);
        CellSet annex = plan.roomCells(rect, Side.NORTH);
        CellSet host = CellSet.of(new RectInt(0, 10, 0, 10));
        assertTrue(plan.contactCells(annex, host, Side.NORTH).isEmpty(),
                "a gap between the annex and the host means no join");

        CellSet wallCells = ShellBuilder.dilate(annex).difference(annex).difference(host);
        Map<GridPos, MaterialSlot> slots =
                plan.wallSlots(annex, wallCells, Side.NORTH, FLOOR_Y, STOREY);
        for (int x = 0; x < 9; x++) {
            assertEquals(MaterialSlot.WALL, slots.get(new GridPos(x, FLOOR_Y, -3)),
                    "unjoined BOTTOM edge still receives the declared wall");
        }
    }

    @Test
    void nonJoinableTemplateCannotPlaceAStairRoom() {
        SpecialRoomTemplate noJoin = template("stair_no_join", """
                {"kind":"stair","size":{"width":9,"depth":2},"storeys":[1],
                 "optional":true,"joinable":false,"mergeIntoHost":false,
                 "walls":{"defaultSlot":"WALL","sections":[]}}
                """);
        assertFalse(new SpecialRoomPlan("stair", noJoin, StairKind.STRAIGHT,
                SpecialRoomPlan.STAIR_ROOM_ID, 1).canJoin());

        StylePack style = styleWith(Map.of("stair_no_join", noJoin));
        List<SpecialRoomPlan> plans = SpecialRoomHandler.select(SEED, style,
                rules("stair", "stair_no_join", 100));
        assertEquals(1, plans.size());
        GroundFloorPlan plan = GroundFloorPlanner.plan(
                SEED, TestPlans.program(2, HouseSize.SMALL), TestPlans.SITE,
                StairKind.STRAIGHT, null, LayoutConfig.DEFAULT, plans);
        assertEquals(1, plan.effectiveFloors(), "no join means the multi-storey target drops");
        assertTrue(plan.stair().isEmpty());
        assertTrue(plan.floor().rooms().stream()
                .noneMatch(room -> room.id().equals(SpecialRoomPlan.STAIR_ROOM_ID)));
    }

    @Test
    void chanceZeroSkipsTheStairRoomAndDowngradesToGroundFloor() {
        List<SpecialRoomPlan> plans = SpecialRoomHandler.select(SEED,
                ConfigLoader.loadBundledStylePack("plains"), rules("stair", "stair_room", 0));
        assertTrue(plans.isEmpty(), "chance 0 disables the rule");
        GroundFloorPlan plan = GroundFloorPlanner.plan(
                SEED, TestPlans.program(2, HouseSize.SMALL), TestPlans.SITE,
                StairKind.STRAIGHT, null, LayoutConfig.DEFAULT, plans);
        assertEquals(1, plan.effectiveFloors());
        assertTrue(plan.stair().isEmpty());
    }

    @Test
    void wallOverridesFlowFromPlanThroughShellIntoBlockIntents() {
        StylePack style = styleWith(Map.of("stair_override", straightOverrideTemplate()));
        List<SpecialRoomPlan> plans = SpecialRoomHandler.select(SEED, style,
                rules("stair", "stair_override", 100));
        GroundFloorPlan ground = GroundFloorPlanner.plan(
                SEED, TestPlans.program(2, HouseSize.MEDIUM), TestPlans.BIG_SITE,
                StairKind.STRAIGHT, null, LayoutConfig.DEFAULT, plans);
        assertFalse(ground.wallOverrides().isEmpty(),
                "the plan stage must carry the template wall overlay");
        BuildingShell shell = ShellBuilder.build(ground);
        assertEquals(ground.wallOverrides(), shell.wallSlots(),
                "the Shell carries the plan override map filtered to real walls");
        assertFalse(shell.wallSlots().isEmpty());

        MaterialPalette palette = MaterialResolver.resolve(new PlainsStyleProfile(), SEED);
        DoorPlan doors = DoorPlanner.plan(ground);
        List<BlockIntent> intents = HouseBlockPlanner.singleFloor(
                ground, shell, doors, palette, Orientation.of(Direction.NORTH),
                List.of(), ConfigLoader.loadBundledBuilding("house"));
        assertTrue(intents.stream()
                        .filter(intent -> intent.owner().equals("wall"))
                        .anyMatch(intent -> intent.state().id()
                                .equals(palette.cornerPost().id())),
                "the overridden wall column must be written with the template slot block");
    }

    @Test
    void stairAnnexStillConnectsTheUpperFloorForBothTemplates() {
        for (GroundFloorPlan ground : List.of(
                TestPlans.straight(SEED, 5), TestPlans.spiral(2L))) {
            assertNotNull(ground.stairRoom().orElse(null));
            StairFlight flight = StairFlightPlanner.plan(ground);
            UpperFloorPlan upper = UpperFloorPlanner.plan(ground);
            assertEquals(ground.stair().orElseThrow().cells(), upper.stairCoreCells(),
                    "the upper shaft reads the real reservation cells");
            assertTrue(upper.rooms().roomById(SpecialRoomPlan.STAIR_ROOM_ID).isEmpty(),
                    "the annex template stays on the ground floor only");
            assertTrue(flight.exitLanding().difference(upper.floorCells()).isEmpty());
        }
    }
}