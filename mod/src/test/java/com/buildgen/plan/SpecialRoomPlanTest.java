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
                plains.components(), plains.roomStructures(), templates);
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
                 "mergeIntoHost":true}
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
                 "joinable":true,"join":{"side":"BOTTOM"},"mergeIntoHost":true}
                """));
        assertThrows(ConfigException.class, () -> template("bad", """
                {"kind":"porch","size":{"width":3,"depth":3},"storeys":[1],
                 }
                """));
        assertThrows(ConfigException.class, () -> template("bad", """
                {"kind":"stair","size":{"width":9,"depth":2},"storeys":[2],
                  "joinable":true,"join":{"side":"BOTTOM"},"mergeIntoHost":true}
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

    }

    @Test
    void nonJoinableTemplateCannotPlaceAStairRoom() {
        SpecialRoomTemplate noJoin = template("stair_no_join", """
                {"kind":"stair","size":{"width":9,"depth":2},"storeys":[1],
                  "optional":true,"joinable":false,"mergeIntoHost":false}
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
    void stairAnnexStillConnectsTheUpperFloorForBothTemplates() {
        for (GroundFloorPlan ground : List.of(
                TestPlans.straight(SEED, 5), TestPlans.spiral(2L))) {
            assertNotNull(ground.stairRoom().orElse(null));
            StairFlight flight = StairFlightPlanner.plan(ground);
            UpperFloorPlan upper = UpperFloorPlanner.plan(ground);
            assertEquals(ground.stair().orElseThrow().cells(), upper.stairCoreCells(),
                    "the upper shaft reads the real reservation cells");
            RoomPlan upperStair = upper.rooms().roomById("upper_stair_room").orElseThrow();
            assertEquals(flight.kind() == StairKind.SPIRAL
                            ? RoomType.SPIRAL_STAIR_ROOM : RoomType.STAIR_ROOM,
                    upperStair.spec().type());
            assertEquals(flight.exitLanding(), upperStair.cells(),
                    "the copied upper stair room owns the exit landing");
            assertTrue(upperStair.openRoomIds().contains("upper_living"));
            assertTrue(flight.exitLanding().difference(upper.floorCells()).isEmpty());
        }
    }

    @Test
    void roomTypeAttributesUnifyUpperCopyAndPublicSpace() {
        for (RoomType type : List.of(RoomType.LIVING, RoomType.CORRIDOR,
                RoomType.STAIR_ROOM, RoomType.SPIRAL_STAIR_ROOM)) {
            assertTrue(type.publicSpace(), type + " is public space");
            assertTrue(type.copyToUpper(), type + " copies to 2F");
        }
        for (RoomType type : List.of(RoomType.KITCHEN, RoomType.BEDROOM,
                RoomType.BATHROOM, RoomType.STUDY)) {
            assertFalse(type.publicSpace(), type + " is not public space");
            assertFalse(type.copyToUpper(), type + " is not copied to 2F");
        }
        assertEquals(RoomType.STAIR_ROOM,
                ConfigLoader.loadBundledStylePack("plains").specialRooms()
                        .get("stair_room").roomType());
        assertEquals(RoomType.SPIRAL_STAIR_ROOM,
                ConfigLoader.loadBundledStylePack("plains").specialRooms()
                        .get("stair_room_spiral").roomType());
    }
}
