package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;

import com.buildgen.config.ConfigException;
import com.buildgen.plan.BuildingBlueprintRegistry;
import com.buildgen.plan.GenerationRuntime;
import com.buildgen.worldgen.VillageSkeleton.Request;
import com.buildgen.worldgen.VillageSkeleton.Role;
import java.util.List;
import org.junit.jupiter.api.Test;

class VillageProgramTest {
    private static final String CENTER = """
            {"id":"meeting_point","role":"CENTER","count":1}
            """;

    @Test void bundledProgramHasRegisteredBuildingsAndOneCenter() {
        var requests = VillageTrial.INPUT;
        assertEquals(1, requests.stream().filter(r -> r.role() == Role.CENTER).count());
        assertTrue(requests.stream().anyMatch(r -> r.role() == Role.CENTER && r.required()));
        assertTrue(requests.stream().anyMatch(r -> r.role() == Role.HOUSE && r.required()));
        assertTrue(requests.stream().anyMatch(r -> !r.required() && !r.highland()));
        assertTrue(requests.stream().anyMatch(Request::highland));
        assertTrue(requests.stream().noneMatch(r -> r.highland() && r.required()));
        assertTrue(requests.stream().allMatch(r -> BuildingBlueprintRegistry.blueprintIds().contains(r.id())));
        assertThrows(UnsupportedOperationException.class, () -> requests.add(requests.getFirst()));
    }

    @Test void demonstrationHouseIsCommandOnlyForNewVillages() {
        assertTrue(BuildingBlueprintRegistry.blueprintIds().contains("house"));
        var current = VillageTrial.INPUT;
        assertTrue(current.stream().noneMatch(r -> r.id().equals("house")));
        var prior = VillageProgram.previousPlains(current);
        assertEquals(current, prior.stream().filter(r -> !r.id().equals("house")).toList());
        assertEquals(current.size()+1,prior.size());
        assertEquals(current.stream().filter(Request::required).toList(),prior.stream().filter(Request::required).toList());
    }

    @Test void expandsRepeatsInDeclarationOrderWithoutDroppingCopies() {
        for (int copies : new int[]{18, 38}) {
            var requests = VillageProgram.parse("""
                    {"buildings":[
                      {"id":"small_house","role":"HOUSE","count":%d},
                      {"id":"meeting_point","role":"CENTER","count":1},
                      {"id":"small_house","role":"HOUSE","count":1}
                    ]}
                    """.formatted(copies));
            var house = new Request("small_house", Role.HOUSE);
            assertEquals(copies + 2, requests.size());
            assertTrue(requests.subList(0, copies).stream().allMatch(house::equals));
            assertTrue(requests.stream().allMatch(Request::required));
            assertEquals(Role.CENTER, requests.get(copies).role());
            assertEquals(house, requests.getLast());
        }
    }

    @Test void expandsMinimumThenExtrasAndAcceptsMoreThanOneKindOfHighlandBuilding() {
        var requests = VillageProgram.parse(program("""
                {"id":"meeting_point","role":"CENTER","min":1,"target":1},
                {"id":"small_house","role":"HOUSE","min":2,"target":4},
                {"id":"manor","role":"HOUSE","min":0,"target":2,"site":"highland"},
                {"id":"library","role":"LANDMARK","min":0,"target":1,"site":"highland","flatFallbackAfter":0},
                {"id":"church","role":"LANDMARK","min":0,"target":1,"site":"highland","flatFallbackAfter":20}
                """));
        var house = new Request("small_house", Role.HOUSE);
        var extraHouse = new Request("small_house", Role.HOUSE, false, false, -1);
        var manor = new Request("manor", Role.HOUSE, false, true, -1);
        assertEquals(List.of(new Request("meeting_point", Role.CENTER), house, house, extraHouse, extraHouse,
                manor, manor, new Request("library", Role.LANDMARK, false, true, 0),
                new Request("church", Role.LANDMARK, false, true, 20)), requests);
    }

    @Test void rejectsInvalidEntryFieldsAndCenterCounts() {
        for (String count : List.of("0", "-1", "1.5", "1.0000000000000001", "2147483648", "\"1\"", "null")) {
            assertThrows(ConfigException.class, () -> VillageProgram.parse(program(CENTER + "," + """
                    {"id":"small_house","role":"HOUSE","count":%s}
                    """.formatted(count))), count);
        }
        for (String invalid : List.of(
                """
                {"id":"no_such_building","role":"HOUSE","count":1}
                """,
                """
                {"id":"small_house","role":"JUNCTION","count":1}
                """,
                """
                {"id":"small_house","role":"HOUSE"}
                """,
                CENTER,
                CENTER.replace("\"count\":1", "\"count\":2"))) {
            assertThrows(ConfigException.class, () -> VillageProgram.parse(program(CENTER + "," + invalid)), invalid);
        }
        assertThrows(ConfigException.class, () -> VillageProgram.parse(program("")));
        for (String counts : List.of("\"count\":2", "\"min\":0,\"target\":1", "\"min\":1,\"target\":2")) {
            assertThrows(ConfigException.class, () -> VillageProgram.parse(
                    program(CENTER.replace("\"count\":1", counts))), counts);
        }
    }

    @Test void rejectsInvalidBoundsAndHighlandCombinations() {
        for (String fields : List.of(
                "\"count\":1,\"min\":0", "\"count\":1,\"target\":1", "\"min\":0", "\"target\":1",
                "\"min\":-1,\"target\":1", "\"min\":2,\"target\":1", "\"min\":0,\"target\":0",
                "\"min\":0.0000000000000000001,\"target\":1", "\"min\":0,\"target\":1.5",
                "\"min\":0,\"target\":2147483647",
                "\"count\":1,\"site\":\"highland\"", "\"count\":1,\"flatFallbackAfter\":0",
                "\"min\":1,\"target\":2,\"site\":\"highland\"", "\"min\":0,\"target\":1,\"site\":\"flat\"",
                "\"min\":0,\"target\":1,\"site\":null", "\"min\":0,\"target\":1,\"other\":true")) {
            assertThrows(ConfigException.class, () -> VillageProgram.parse(program(CENTER + ","
                    + "{\"id\":\"small_house\",\"role\":\"HOUSE\"," + fields + "}")), fields);
        }
        String highland = "{\"id\":\"church\",\"role\":\"LANDMARK\",\"min\":0,\"target\":1,\"site\":\"highland\"";
        for (String limit : List.of("-1", "0.5", "2147483648", "\"0\"", "null")) {
            assertThrows(ConfigException.class, () -> VillageProgram.parse(
                    program(CENTER + "," + highland + ",\"flatFallbackAfter\":" + limit + "}")), limit);
        }
        for (Role role : List.of(Role.CENTER, Role.PUBLIC)) {
            assertThrows(ConfigException.class, () -> VillageProgram.parse(
                    program(CENTER + "," + highland.replace("LANDMARK", role.name()) + "}")), role.name());
        }
    }

    @Test void batchIgnoresUnselectedSurveyInBothModes() {
        var batch = VillageTrial.batch(3, GenerationRuntime.defaults(), VillageTrial.INPUT);
        var skipped = VillagePredictor.Result.skipped(VillagePredictor.Status.NO_SITE);
        assertTrue(batch.tryPlan(skipped, false).isEmpty());
        assertTrue(batch.tryPlan(skipped, true).isEmpty());
    }

    private static String program(String rows) {
        return "{\"buildings\":[" + rows + "]}";
    }
}
