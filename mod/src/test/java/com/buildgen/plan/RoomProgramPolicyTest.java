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
import com.buildgen.config.ConfigLoader;
import com.buildgen.config.ConfigException;
import net.minecraft.core.Direction;
import com.buildgen.config.RoomDimensionsConfig;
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
        int extraBedrooms = 0;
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
                    RoomType.BEDROOM)) {
                assertEquals(1, required.getOrDefault(type, 0), "required " + type);
            }
            assertFalse(required.containsKey(RoomType.BATHROOM));
            assertEquals(3, program.required().size(),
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
            if (hasExtraBedroom) extraBedrooms++;
        }
        assertTrue(oneFloor > 0 && twoFloors > 0 && threeFloors == 0);
        assertTrue(extraBedrooms > 0 && extraBedrooms < 200);
    }

    @Test
    void nonstandardHeightsMustStillFitDoorsAndTheSelectedStair() {
        RoomProgram base = RoomProgramPolicy.choose(0L);
        assertEquals(6, new RoomProgram(1, 7, base.required(), base.optional()).clearHeight());
        for (int invalid : new int[]{2, Integer.MAX_VALUE}) {
            assertThrows(IllegalArgumentException.class,
                    () -> new RoomProgram(1, invalid, base.required(), base.optional()));
        }
        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> new RoomProgram(2, 7,
                        base.required(), base.optional()));
        assertTrue(failure.getMessage().contains("must be 5"), failure.getMessage());
    }

    @Test
    void tallHallMovesTheRoofAndKeepsTheDefaultLayoutRepeatable() {
        String hall = """
                {"id":"hall",%s"category":"residential","style":"plains","content":"house_content",
                 "roof":{"kind":"default"},"floors":[{"floors":1,"weight":100}],
                 "rooms":{"required":[{"id":"living","type":"LIVING",
                    "dimensions":[{"width":10,"depth":12}]}]},
                 "components":{}}
                """;
        var style = ConfigLoader.loadBundledStylePack("plains");
        var context = new GenerationContext("hall", "residential", "plains", 47L,
                new GridPos(0, 64, 0), Direction.NORTH, style);
        java.util.function.Function<String, HousePlan> build = options -> HouseGenerator.assemble(
                context, LightEmissionResolver.NONE, GenerationRuntime.defaults(),
                ConfigLoader.parseBuilding(hall.formatted(options))).plan();
        var standard = build.apply("");
        assertEquals(standard, build.apply("\"storeyHeight\":5,\"rules\":{\"layout\":{\"mode\":\"ORGANIC\"}},"));
        var tall = build.apply("\"storeyHeight\":9,\"rules\":{\"layout\":{\"mode\":\"ALIGNED\"}},");
        assertEquals(1, tall.floors());
        assertEquals(4, highestRoof(tall) - highestRoof(standard));
        assertThrows(ConfigException.class, () -> build.apply("\"rules\":{\"layout\":{\"mode\":\"UNKNOWN\"}},"));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                hall.formatted("\"storeyHeight\":9,").replace("\"floors\":1", "\"floors\":2")));
    }

    @Test
    void axialHallSharesPairRollsFromConfigThroughAssembly() {
        var config = ConfigLoader.parseBuilding("""
                {"id":"hall","category":"residential","style":"plains","content":"house_content",
                 "storeyHeight":9,"rules":{"layout":{"mode":"AXIAL"}},
                 "roof":{"kind":"default"},"floors":[{"floors":1,"weight":100}],
                 "rooms":{"required":[
                   {"id":"nave","type":"LIVING","dimensions":[{"width":11,"depth":14}]},
                   {"id":"wing","type":"STUDY","count":2,"dimensions":[
                     {"width":5,"depth":5,"weight":50},{"width":6,"depth":4,"weight":50}]}],
                   "optional":[{"id":"extra","type":"STORAGE","maxCount":2,"chance":50,
                     "dimensions":[{"width":4,"depth":4}]}]},
                 "components":{"doors":{"count":1}}}
                """);
        var blueprint = config.toBlueprint();
        var mode = config.rules().layout().mode();
        for (int seed = 0; seed < 16; seed++) {
            var program = RoomProgramPolicy.choose(seed, blueprint, mode);
            assertEquals(0, program.optional().size() % 2);
            assertEquals(program.required().get(1).targetWidth(), program.required().get(2).targetWidth());
            assertEquals(program.required().get(1).targetHeight(), program.required().get(2).targetHeight());
        }
        var context = new GenerationContext("hall", "residential", "plains", 12L,
                new GridPos(0, 64, 0), Direction.NORTH, ConfigLoader.loadBundledStylePack("plains"));
        var house = HouseGenerator.assemble(context, LightEmissionResolver.NONE, GenerationRuntime.defaults(), config);
        assertEquals(2L, house.ground().floor().rooms().stream()
                .filter(r -> r.configRoomId().equals("wing")).count());
        assertEquals(house.ground().floor().rooms().size(), house.doors().reachableRoomIds().size());
        assertFalse(BlockIntentCompiler.compile(house.plan(), context).isEmpty());
    }

    private static int highestRoof(HousePlan plan) {
        return plan.localIntents().stream().filter(i -> i.owner().startsWith("roof"))
                .mapToInt(i -> i.pos().y()).max().orElseThrow();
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
                () -> new RoomProgram(4, List.of(request), List.of()));

        RoomProgram program = new RoomProgram(1, List.of(request), List.of());
        assertEquals(1, program.required().size());
        org.junit.jupiter.api.Assertions.assertThrows(
                UnsupportedOperationException.class,
                () -> program.required().add(request));
    }

    @Test
    void aBlueprintControlsFloorsAndRoomSet() {
        BuildingBlueprint cottage = new BuildingBlueprint(
                "cottage",
                RoomProgram.DEFAULT_STOREY_HEIGHT,
                List.of(new BuildingBlueprint.FloorWeight(1, 100)),
                List.of(required("living", 0, RoomType.LIVING),
                        required("kitchen", 0, RoomType.KITCHEN),
                        required("bedroom", 0, RoomType.BEDROOM)),
                List.of(), Map.of(), RoofConfig.defaults());
        for (long seed = 0; seed < 50; seed++) {
            RoomProgram program = RoomProgramPolicy.choose(seed, cottage);
            assertEquals(1, program.targetFloors(), "seed " + seed);
            assertEquals(
                    List.of(RoomType.LIVING, RoomType.KITCHEN, RoomType.BEDROOM),
                    program.required().stream().map(RoomRequest::type).toList(),
                    "seed " + seed);
            assertTrue(program.optional().isEmpty(), "seed " + seed);
            assertEquals(RoomProgram.DEFAULT_STOREY_HEIGHT, program.storeyHeight());
        }
    }

    @Test
    void independentCopiesKeepTheirDimensionsWhenTheProgramIsReordered() {
        var config = BuildingBlueprintRegistry.configFor("house");
        var dims = config.requiredRooms().getFirst().dimensions();
        var living = required("living", 0, RoomType.LIVING);
        var first = new BuildingBlueprint.RequiredRoomRule("sleep", 0, RoomType.BEDROOM, Map.of(), null, dims);
        var second = new BuildingBlueprint.RequiredRoomRule("sleep", 1, RoomType.BEDROOM, Map.of(), null, dims);
        var floors = List.of(new BuildingBlueprint.FloorWeight(1, 100));
        var a = new BuildingBlueprint("a", 5, floors, List.of(living, first, second), List.of(), Map.of(), RoofConfig.defaults());
        var b = new BuildingBlueprint("a", 5, floors, List.of(living, second, first), List.of(), Map.of(), RoofConfig.defaults());
        boolean different = false;
        for (int seed = 0; seed < 100; seed++) {
            var x = RoomProgramPolicy.choose(seed, a).required();
            var y = RoomProgramPolicy.choose(seed, b).required();
            assertEquals(x.get(1), y.get(2));
            assertEquals(x.get(2), y.get(1));
            different |= x.get(1).targetWidth() != x.get(2).targetWidth();
        }
        assertTrue(different);
    }
    @Test
    void aWeightedOptionalRuleRollsAndCanBeSkipped() {
        BuildingBlueprint blueprint = new BuildingBlueprint(
                "weighted",
                RoomProgram.DEFAULT_STOREY_HEIGHT,
                List.of(new BuildingBlueprint.FloorWeight(1, 100)),
                List.of(required("living", 0, RoomType.LIVING)),
                List.of(new BuildingBlueprint.OptionalRoomRule(
                        "dining", RoomType.DINING, 50, 1, Map.of(), null,
                        required("dining", 0, RoomType.DINING).dimensions(), Set.of(), null)),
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
        return new BuildingBlueprint.RequiredRoomRule(id, copyIndex, type, Map.of(), null,
                new RoomDimensionsConfig(List.of(new RoomDimensionsConfig.Choice(new RoomDimensions(6, 6), 1))));
    }

}
