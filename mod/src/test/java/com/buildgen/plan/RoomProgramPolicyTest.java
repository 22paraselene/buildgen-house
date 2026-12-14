package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.buildgen.config.RoofConfig;
import org.junit.jupiter.api.Test;

class RoomProgramPolicyTest {

    @Test
    void sameSeedProducesTheSameProgram() {
        RoomProgram first = RoomProgramPolicy.choose(20261201L);
        RoomProgram second = RoomProgramPolicy.choose(20261201L);
        assertEquals(first, second);
        assertEquals(first.targetFloors(), second.targetFloors());
        assertEquals(first.required(), second.required());
        assertEquals(first.optional(), second.optional());
    }

    @Test
    void twoHundredSeedsKeepTheProgramInvariants() {
        int oneFloor = 0;
        int twoFloors = 0;
        int threeFloors = 0;
        for (long seed = 0; seed < 200; seed++) {
            RoomProgram program = RoomProgramPolicy.choose(seed);
            assertTrue(program.targetFloors() >= 1 && program.targetFloors() <= 3);
            switch (program.targetFloors()) {
                case 1 -> oneFloor++;
                case 2 -> twoFloors++;
                case 3 -> threeFloors++;
                default -> throw new AssertionError("unexpected floors");
            }

            Map<RoomType, Integer> required = new EnumMap<>(RoomType.class);
            for (RoomRequest request : program.required()) {
                required.merge(request.type(), 1, Integer::sum);
            }
            for (RoomType type : List.of(
                    RoomType.LIVING,
                    RoomType.KITCHEN,
                    RoomType.BATHROOM,
                    RoomType.BEDROOM)) {
                assertEquals(1, required.getOrDefault(type, 0), "required " + type);
            }
            assertEquals(4, program.required().size(),
                    "the stair is never a program room");
            assertEquals(RoomProgram.DEFAULT_STOREY_HEIGHT, program.storeyHeight(),
                    "seed " + seed + " keeps the fixed five-row storey");

            boolean hasStorage = false;
            boolean hasExtraBedroom = false;
            for (RoomRequest request : program.optional()) {
                if (request.type() == RoomType.STORAGE) {
                    hasStorage = true;
                }
                if (request.type() == RoomType.BEDROOM) {
                    hasExtraBedroom = true;
                }
            }
            assertTrue(hasStorage, "storage is always attempted");
            assertEquals(program.size() == HouseSize.MEDIUM, hasExtraBedroom);
        }
        assertTrue(threeFloors < oneFloor);
        assertTrue(threeFloors < twoFloors);
    }

    @Test
    void aSevenRowStoreyIsRejected() {
        RoomProgram base = RoomProgramPolicy.choose(0L);
        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> new RoomProgram(base.targetFloors(), base.size(), 7,
                        base.required(), base.optional()));
        assertTrue(failure.getMessage().contains("must be 5"), failure.getMessage());
    }

    @Test
    void sizingTableMatchesTheCurrentTuning() {
        assertTarget(HouseSize.SMALL, RoomType.LIVING, 10, 10);
        assertTarget(HouseSize.SMALL, RoomType.KITCHEN, 8, 6);
        assertTarget(HouseSize.SMALL, RoomType.BATHROOM, 5, 4);
        assertTarget(HouseSize.SMALL, RoomType.BEDROOM, 6, 6);
        assertTarget(HouseSize.SMALL, RoomType.DINING, 5, 6);
        assertTarget(HouseSize.SMALL, RoomType.STUDY, 5, 5);
        assertTarget(HouseSize.SMALL, RoomType.STORAGE, 3, 3);

        assertTarget(HouseSize.MEDIUM, RoomType.LIVING, 14, 12);
        assertTarget(HouseSize.MEDIUM, RoomType.KITCHEN, 8, 6);
        assertTarget(HouseSize.MEDIUM, RoomType.BATHROOM, 5, 4);
        assertTarget(HouseSize.MEDIUM, RoomType.BEDROOM, 7, 8);
        assertTarget(HouseSize.MEDIUM, RoomType.DINING, 6, 6);
        assertTarget(HouseSize.MEDIUM, RoomType.STUDY, 5, 5);
        assertTarget(HouseSize.MEDIUM, RoomType.STORAGE, 3, 3);

        assertSpec(HouseSize.SMALL, RoomType.LIVING, 10, 10);
        assertSpec(HouseSize.SMALL, RoomType.KITCHEN, 8, 6);
        assertSpec(HouseSize.SMALL, RoomType.BATHROOM, 5, 4);
        assertSpec(HouseSize.SMALL, RoomType.BEDROOM, 6, 6);
        assertSpec(HouseSize.SMALL, RoomType.DINING, 5, 6);
        assertSpec(HouseSize.SMALL, RoomType.STUDY, 5, 5);
        assertSpec(HouseSize.SMALL, RoomType.STORAGE, 3, 3);

        assertSpec(HouseSize.MEDIUM, RoomType.LIVING, 14, 12);
        assertSpec(HouseSize.MEDIUM, RoomType.KITCHEN, 8, 6);
        assertSpec(HouseSize.MEDIUM, RoomType.BATHROOM, 5, 4);
        assertSpec(HouseSize.MEDIUM, RoomType.BEDROOM, 7, 8);
        assertSpec(HouseSize.MEDIUM, RoomType.DINING, 6, 6);
        assertSpec(HouseSize.MEDIUM, RoomType.STUDY, 5, 5);
        assertSpec(HouseSize.MEDIUM, RoomType.STORAGE, 3, 3);

        assertEquals(100, GroundFloorSizing.areaMax(RoomType.LIVING, HouseSize.SMALL));
        assertEquals(168, GroundFloorSizing.areaMax(RoomType.LIVING, HouseSize.MEDIUM));
        assertEquals(48, GroundFloorSizing.areaMax(RoomType.KITCHEN, HouseSize.SMALL));
        assertEquals(20, GroundFloorSizing.areaMax(RoomType.BATHROOM, HouseSize.SMALL));
        assertEquals(36, GroundFloorSizing.areaMax(RoomType.BEDROOM, HouseSize.SMALL));
        assertEquals(56, GroundFloorSizing.areaMax(RoomType.BEDROOM, HouseSize.MEDIUM));
        assertEquals(30, GroundFloorSizing.areaMax(RoomType.DINING, HouseSize.SMALL));
        assertEquals(36, GroundFloorSizing.areaMax(RoomType.DINING, HouseSize.MEDIUM));
        assertEquals(25, GroundFloorSizing.areaMax(RoomType.STUDY, HouseSize.SMALL));
        assertEquals(9, GroundFloorSizing.areaMax(RoomType.STORAGE, HouseSize.SMALL));
        assertEquals(20, GroundFloorSizing.areaMin(RoomType.BATHROOM, HouseSize.MEDIUM));
        assertEquals(36, GroundFloorSizing.areaMin(RoomType.BEDROOM, HouseSize.SMALL));
        assertEquals(100, GroundFloorSizing.areaMin(RoomType.LIVING, HouseSize.SMALL));
        assertEquals(10, GroundFloorSizing.minSide(RoomType.LIVING, HouseSize.SMALL));
        assertEquals(3, GroundFloorSizing.minSide(RoomType.STORAGE, HouseSize.SMALL));
        assertEquals(168, GroundFloorSizing.areaMin(RoomType.LIVING, HouseSize.MEDIUM));
        assertEquals(12, GroundFloorSizing.minSide(RoomType.LIVING, HouseSize.MEDIUM));
    }

    @Test
    void stableRandomIsRepeatableAndBounded() {
        StableRandom first = new StableRandom(99L);
        StableRandom second = new StableRandom(99L);
        for (int i = 0; i < 64; i++) {
            assertEquals(first.nextLong(), second.nextLong());
        }

        StableRandom bounded = new StableRandom(7L);
        for (int i = 0; i < 100; i++) {
            int value = bounded.nextInt(11);
            assertTrue(value >= 0 && value < 11);
        }

        List<Integer> left = new ArrayList<>();
        List<Integer> right = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            left.add(i);
            right.add(i);
        }
        new StableRandom(123L).shuffle(left);
        new StableRandom(123L).shuffle(right);
        assertEquals(left, right);
        assertFalse(left.equals(List.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9,
                10, 11, 12, 13, 14, 15, 16, 17, 18, 19)));
    }

    @Test
    void requestAndProgramRejectInvalidInput() {
        RoomSpec spec = new RoomSpec(RoomType.LIVING, 4, 4);
        RoomRequest request = new RoomRequest(RoomType.LIVING, spec, 5, 5, true);
        assertEquals(5, request.targetWidth());

        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class,
                () -> new RoomDimensions(0, 3));
        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class,
                () -> new RoomRequest(RoomType.LIVING, spec, 3, 5, true));
        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class,
                () -> new RoomProgram(4, HouseSize.SMALL, List.of(request), List.of()));

        List<RoomRequest> required = List.of(
                request(RoomType.DINING, HouseSize.SMALL),
                request(RoomType.LIVING, HouseSize.SMALL),
                request(RoomType.KITCHEN, HouseSize.SMALL),
                request(RoomType.BATHROOM, HouseSize.SMALL),
                request(RoomType.BEDROOM, HouseSize.SMALL));
        RoomProgram program = new RoomProgram(1, HouseSize.SMALL, required, List.of());
        assertEquals(5, program.required().size());
        org.junit.jupiter.api.Assertions.assertThrows(
                UnsupportedOperationException.class,
                () -> program.required().add(request));
    }

    private static RoomRequest request(RoomType type, HouseSize size) {
        RoomDimensions target = GroundFloorSizing.target(type, size);
        return new RoomRequest(
                type,
                GroundFloorSizing.spec(type, size),
                target.width(),
                target.height(),
                true);
    }

    private static void assertTarget(
            HouseSize size, RoomType type, int width, int height) {
        RoomDimensions target = GroundFloorSizing.target(type, size);
        assertEquals(width, target.width(), size + " " + type);
        assertEquals(height, target.height(), size + " " + type);
    }

    private static void assertSpec(HouseSize size, RoomType type, int width, int height) {
        RoomSpec spec = GroundFloorSizing.spec(type, size);
        assertEquals(width, spec.minWidth(), size + " " + type);
        assertEquals(height, spec.minHeight(), size + " " + type);
    }

    @Test
    void aBlueprintControlsFloorsSizeAndRoomSet() {
        BuildingBlueprint cottage = new BuildingBlueprint(
                "cottage",
                RoomProgram.DEFAULT_STOREY_HEIGHT,
                List.of(new BuildingBlueprint.FloorWeight(1, 100)),
                List.of(new BuildingBlueprint.SizeWeight(HouseSize.SMALL, 100)),
                List.of(required("living", 0, RoomType.LIVING),
                        required("kitchen", 0, RoomType.KITCHEN),
                        required("bedroom", 0, RoomType.BEDROOM)),
                List.of(), Map.of(), RoofConfig.defaults());
        for (long seed = 0; seed < 50; seed++) {
            RoomProgram program = RoomProgramPolicy.choose(seed, cottage);
            assertEquals(1, program.targetFloors(), "seed " + seed);
            assertEquals(HouseSize.SMALL, program.size(), "seed " + seed);
            assertEquals(
                    List.of(RoomType.LIVING, RoomType.KITCHEN, RoomType.BEDROOM),
                    program.required().stream().map(RoomRequest::type).toList(),
                    "seed " + seed);
            assertTrue(program.optional().isEmpty(), "seed " + seed);
            assertEquals(RoomProgram.DEFAULT_STOREY_HEIGHT, program.storeyHeight());
        }
    }

    @Test
    void optionalRulesHonourTheSizeFilterAndCopyLimit() {
        BuildingBlueprint blueprint = new BuildingBlueprint(
                "half-and-half",
                RoomProgram.DEFAULT_STOREY_HEIGHT,
                List.of(new BuildingBlueprint.FloorWeight(1, 100)),
                List.of(
                        new BuildingBlueprint.SizeWeight(HouseSize.SMALL, 50),
                        new BuildingBlueprint.SizeWeight(HouseSize.MEDIUM, 50)),
                List.of(required("living", 0, RoomType.LIVING)),
                List.of(
                        new BuildingBlueprint.OptionalRoomRule(
                                "storage", RoomType.STORAGE, 100, 2, Set.of(), Map.of()),
                        new BuildingBlueprint.OptionalRoomRule(
                                "dining", RoomType.DINING, 100, 1,
                                Set.of(HouseSize.MEDIUM), Map.of())),
                Map.of(), RoofConfig.defaults());
        int small = 0;
        int medium = 0;
        for (long seed = 0; seed < 60; seed++) {
            RoomProgram program = RoomProgramPolicy.choose(seed, blueprint);
            long storage = program.optional().stream()
                    .filter(request -> request.type() == RoomType.STORAGE)
                    .count();
            long dining = program.optional().stream()
                    .filter(request -> request.type() == RoomType.DINING)
                    .count();
            assertEquals(2, storage, "seed " + seed + " takes both storage copies");
            if (program.size() == HouseSize.MEDIUM) {
                medium++;
                assertEquals(1, dining, "seed " + seed + " gets the medium-only dining room");
            } else {
                small++;
                assertEquals(0, dining, "seed " + seed + " never gets dining");
            }
        }
        assertTrue(small > 0, "the sample must cover the small bucket");
        assertTrue(medium > 0, "the sample must cover the medium bucket");
    }



    @Test
    void aWeightedOptionalRuleRollsAndCanBeSkipped() {
        BuildingBlueprint blueprint = new BuildingBlueprint(
                "weighted",
                RoomProgram.DEFAULT_STOREY_HEIGHT,
                List.of(new BuildingBlueprint.FloorWeight(1, 100)),
                List.of(new BuildingBlueprint.SizeWeight(HouseSize.SMALL, 100)),
                List.of(required("living", 0, RoomType.LIVING)),
                List.of(new BuildingBlueprint.OptionalRoomRule(
                        "dining", RoomType.DINING, 50, 1, Set.of(), Map.of())),
                Map.of(), RoofConfig.defaults());
        int withDining = 0;
        for (long seed = 0; seed < 80; seed++) {
            RoomProgram program = RoomProgramPolicy.choose(seed, blueprint);
            if (program.optional().size() == 1) {
                assertEquals(RoomType.DINING, program.optional().get(0).type());
                withDining++;
            } else {
                assertTrue(program.optional().isEmpty(), "seed " + seed);
            }
        }
        assertTrue(withDining > 0 && withDining < 80,
                "a 50% rule must sometimes add and sometimes skip: " + withDining);
    }

    @Test
    void programKeepsConfigRoomIdAndCopyIndex() {
        BuildingBlueprint blueprint = new BuildingBlueprint(
                "identity",
                RoomProgram.DEFAULT_STOREY_HEIGHT,
                List.of(new BuildingBlueprint.FloorWeight(1, 100)),
                List.of(new BuildingBlueprint.SizeWeight(HouseSize.SMALL, 100)),
                List.of(required("living_a", 0, RoomType.LIVING),
                        required("bedroom_a", 0, RoomType.BEDROOM),
                        required("bedroom_b", 1, RoomType.BEDROOM)),
                List.of(),
                Map.of(), RoofConfig.defaults());
        RoomProgram program = RoomProgramPolicy.choose(0L, blueprint);
        assertEquals(List.of("living_a", "bedroom_a", "bedroom_b"),
                program.required().stream().map(RoomRequest::configRoomId).toList());
        assertEquals(List.of(0, 0, 1),
                program.required().stream().map(RoomRequest::copyIndex).toList());
    }

    private static BuildingBlueprint.RequiredRoomRule required(
            String id, int copyIndex, RoomType type) {
        return new BuildingBlueprint.RequiredRoomRule(id, copyIndex, type, Map.of());
    }

}
