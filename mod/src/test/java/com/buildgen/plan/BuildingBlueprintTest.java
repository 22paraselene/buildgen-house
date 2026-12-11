package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Blueprints carry the program data; the policy only applies it. */
class BuildingBlueprintTest {

    private static final BuildingBlueprint HOUSE = BuildingBlueprintRegistry.defaultBlueprint();

    @Test
    void houseRollsFloorsAndSizesAtTheShippedWeights() {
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
        assertEquals(40, two);
        assertEquals(10, three);

        int small = 0;
        for (int roll = 0; roll < 100; roll++) {
            if (HOUSE.chooseSize(roll) == HouseSize.SMALL) {
                small++;
            }
        }
        assertEquals(55, small);
        assertEquals(45, 100 - small);
    }

    @Test
    void houseRequiresFourRoomsAndGatesTheSecondBedroom() {
        assertEquals(
                List.of(RoomType.LIVING, RoomType.KITCHEN, RoomType.BATHROOM, RoomType.BEDROOM),
                HOUSE.requiredRooms());

        BuildingBlueprint.OptionalRoomRule bedroom = HOUSE.optionalRooms().stream()
                .filter(rule -> rule.type() == RoomType.BEDROOM)
                .findFirst()
                .orElseThrow();
        assertTrue(bedroom.appliesTo(HouseSize.MEDIUM));
        assertFalse(bedroom.appliesTo(HouseSize.SMALL));

        for (BuildingBlueprint.OptionalRoomRule rule : HOUSE.optionalRooms()) {
            if (rule.type() == RoomType.BEDROOM) {
                continue;
            }
            assertTrue(rule.appliesTo(HouseSize.SMALL), rule.type() + " applies to every size");
            assertTrue(rule.appliesTo(HouseSize.MEDIUM), rule.type() + " applies to every size");
        }
    }

    @Test
    void validationRejectsBrokenBlueprintData() {
        List<BuildingBlueprint.FloorWeight> floorsOk =
                List.of(new BuildingBlueprint.FloorWeight(1, 100));
        List<BuildingBlueprint.SizeWeight> sizesOk =
                List.of(new BuildingBlueprint.SizeWeight(HouseSize.SMALL, 100));
        List<RoomType> roomsOk = List.of(RoomType.LIVING);

        assertThrows(IllegalArgumentException.class,
                () -> new BuildingBlueprint("bad", 5,
                        List.of(new BuildingBlueprint.FloorWeight(1, 40),
                                new BuildingBlueprint.FloorWeight(2, 40)),
                        sizesOk, roomsOk, List.of()),
                "floor weights must sum to 100");
        assertThrows(IllegalArgumentException.class,
                () -> new BuildingBlueprint("bad", 5, floorsOk,
                        List.of(new BuildingBlueprint.SizeWeight(HouseSize.SMALL, 40),
                                new BuildingBlueprint.SizeWeight(HouseSize.MEDIUM, 40)),
                        roomsOk, List.of()),
                "size weights must sum to 100");
        assertThrows(IllegalArgumentException.class,
                () -> new BuildingBlueprint("bad", 5, floorsOk, sizesOk,
                        List.of(RoomType.KITCHEN), List.of()),
                "the living room anchors the entrance");
        assertThrows(IllegalArgumentException.class,
                () -> new BuildingBlueprint("bad", 0, floorsOk, sizesOk, roomsOk, List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new BuildingBlueprint("bad", 5, floorsOk, sizesOk,
                        List.of(RoomType.LIVING, RoomType.CORRIDOR), List.of()),
                "circulation types cannot be required program rooms");
        assertThrows(IllegalArgumentException.class,
                () -> new BuildingBlueprint("bad", 5, floorsOk, sizesOk, roomsOk,
                        List.of(new BuildingBlueprint.OptionalRoomRule(
                                RoomType.DINING, 0, 1))));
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
}