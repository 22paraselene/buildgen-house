package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import com.buildgen.config.RoofConfig;
import com.buildgen.config.RoomDimensionsConfig;
import org.junit.jupiter.api.Test;

/** Blueprints carry the program data; the policy only applies it. */
class BuildingBlueprintTest {

    private static final BuildingBlueprint HOUSE = BuildingBlueprintRegistry.defaultBlueprint();

    @Test
    void plainsVillageBlueprintsHaveNoBathroomOnEitherFloor() {
        for (var entry : com.buildgen.config.ConfigLoader.loadBundledVillageRecipe("plains").entries()) {
            var config = BuildingBlueprintRegistry.configFor(entry.id());
            assertFalse(config.requiredRooms().stream().anyMatch(r -> r.type() == RoomType.BATHROOM), entry.id());
            assertFalse(config.optionalRooms().stream().anyMatch(r -> r.type() == RoomType.BATHROOM), entry.id());
            assertFalse(config.upperRequiredRooms().stream().anyMatch(r -> r.type() == RoomType.BATHROOM), entry.id());
            assertFalse(config.upperOptionalRooms().stream().anyMatch(r -> r.type() == RoomType.BATHROOM), entry.id());
            assertFalse(config.upperLiving() != null && config.upperLiving().type() == RoomType.BATHROOM, entry.id());
        }
    }

    @Test
    void houseRollsFloorsAtTheShippedWeights() {
        int one = 0;
        int two = 0;
        int three = 0;
        for (int roll = 0; roll < 100; roll++) {
            switch (HOUSE.chooseFloors(roll)) {
                case 1 -> one++;
                case 2 -> two++;
                case 3 -> three++;
                default -> throw new AssertionError("unexpected floors");
            }
        }
        assertEquals(50, one);
        assertEquals(50, two);
        assertEquals(0, three);
    }

    @Test
    void houseRequiresLivingKitchenBedroomAndGatesTheSecondBedroom() {
        assertEquals(
                List.of(RoomType.LIVING, RoomType.KITCHEN, RoomType.BEDROOM),
                HOUSE.requiredRooms().stream()
                        .map(BuildingBlueprint.RequiredRoomRule::type).toList());

        BuildingBlueprint.OptionalRoomRule bedroom = HOUSE.optionalRooms().stream()
                .filter(rule -> rule.type() == RoomType.BEDROOM)
                .findFirst()
                .orElseThrow();
        assertEquals(45, bedroom.chance());
        assertEquals(1, bedroom.maxCount());
        assertEquals(1, bedroom.dimensions().choices().size());
        assertEquals(new RoomDimensions(6, 6), bedroom.dimensions().choose(0, "test"));
    }

    @Test
    void validationRejectsBrokenBlueprintData() {
        List<BuildingBlueprint.FloorWeight> floorsOk =
                List.of(new BuildingBlueprint.FloorWeight(1, 100));
        List<BuildingBlueprint.RequiredRoomRule> roomsOk = List.of(required("living", 0, RoomType.LIVING));
        RoofConfig roof = RoofConfig.defaults();
        Map<String, com.buildgen.config.ComponentRule> components = Map.of();

        assertThrows(IllegalArgumentException.class,
                () -> new BuildingBlueprint("bad", 5,
                        List.of(new BuildingBlueprint.FloorWeight(1, 40),
                                new BuildingBlueprint.FloorWeight(2, 40)),
                        roomsOk, List.of(), components, roof),
                "floor weights must sum to 100");
        assertThrows(IllegalArgumentException.class,
                () -> new BuildingBlueprint("bad", 5, floorsOk,
                        List.of(required("kitchen", 0, RoomType.KITCHEN)), List.of(),
                        components, roof),
                "the living room anchors the entrance");
        assertThrows(IllegalArgumentException.class,
                () -> new BuildingBlueprint("bad", 0, floorsOk, roomsOk, List.of(),
                        components, roof));
        assertThrows(IllegalArgumentException.class,
                () -> new BuildingBlueprint("bad", 5, floorsOk,
                        List.of(required("living", 0, RoomType.LIVING),
                                required("corridor", 0, RoomType.CORRIDOR)), List.of(),
                        components, roof),
                "circulation types cannot be required program rooms");
        assertThrows(IllegalArgumentException.class,
                () -> new BuildingBlueprint("bad", 5, floorsOk, roomsOk,
                        List.of(new BuildingBlueprint.OptionalRoomRule(
                                "dining", RoomType.DINING, 0, 1, Map.of(), null,
                                roomsOk.getFirst().dimensions(), Set.of(), null)),
                        components, roof));
    }

    @Test
    void categoriesResolveToRegisteredBlueprints() {
        assertEquals(HOUSE, BuildingBlueprintRegistry.forCategory("residential"));
        assertEquals("house", HOUSE.id());
        assertTrue(BuildingBlueprintRegistry.blueprintIds().contains("house"));
        assertThrows(IllegalArgumentException.class,
                () -> BuildingBlueprintRegistry.forCategory("smithy"));
        assertThrows(IllegalArgumentException.class,
                () -> BuildingBlueprintRegistry.byId("missing"));
    }

    private static BuildingBlueprint.RequiredRoomRule required(
            String id, int copyIndex, RoomType type) {
        return new BuildingBlueprint.RequiredRoomRule(id, copyIndex, type, Map.of(), null,
                new RoomDimensionsConfig(List.of(new RoomDimensionsConfig.Choice(new RoomDimensions(5, 5), 1))));
    }
}
