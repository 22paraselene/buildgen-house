package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.command.BuildTarget;
import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ComponentProfile;
import com.buildgen.config.ConfigException;
import com.buildgen.config.ConfigLoader;
import com.buildgen.config.CountSpec;
import com.buildgen.style.StylePack;
import com.buildgen.world.MinecraftLightEmission;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class FurniturePriorityTest {
    private static final String BED = "bed_set";
    private static final String SOFA = "sofa_set";
    private static final String DINING = "dining_table_set";
    private static final String CUPBOARD = "wardrobe";
    private static final String STATION = "bow_bench";
    private static final String FIRST = "desk_set";
    private static final String SECOND = "reading_stand";
    private static final String HEAD_BLOCKER = "garden_table";
    private static final String UNFIT = "garden_bench";
    private static final GridPos ORIGIN = new GridPos(0, 64, 0);
    private static WorkFallbackChecks.Station fletching;
    private static StylePack plains;
    private static StylePack probes;

    @BeforeAll
    static void bootstrap() {
        BedOrderTest.bootstrap();
        fletching = new WorkFallbackChecks.Station("fletcher", STATION, PoiTypes.FLETCHER, false);
        plains = BuildTarget.resolve("small_house").style();
        var furniture = new HashMap<>(plains.furnitureTemplates());
        for (String id : List.of(FIRST, SECOND)) {
            furniture.put(id, probe(id, 1, 1, "\"X\",\"@\""));
        }
        furniture.put(HEAD_BLOCKER, probe(HEAD_BLOCKER, 1, 2, "\".\",\"X\""));
        furniture.put(UNFIT, probe(UNFIT, 128, 1, "\"" + "X".repeat(128) + "\""));
        probes = BedOrderTest.withTemplates(plains, furniture, plains.cabinetTemplates());
    }

    @Test
    void resolvesThreePrioritiesAndLegacyRequired() {
        var config = building("""
                "%s":{"priority":"required"}, "%s":{"priority":"preferred"},
                "%s":{"priority":"normal"}, "%s":{"required":true},
                "%s":{"required":false}
                """.formatted(FIRST, SECOND, HEAD_BLOCKER, STATION, BED));
        assertPriority(config, FIRST, true, false, true);
        assertPriority(config, SECOND, false, true, true);
        assertPriority(config, HEAD_BLOCKER, false, false, true);
        assertTrue(rule(config, STATION, 1).required(), "legacy true still mandates furniture");
        assertPriority(config, BED, false, false, false);
    }

    @Test
    void preferredKeepsDisableChanceCountAndStoreyRules() {
        var config = building("""
                "%s":{"priority":"preferred","chance":37,"count":{"min":1,"max":3},
                       "widthPriority":[3,1],"storeys":{"2":{"chance":100,"count":2}}},
                "%s":{"priority":"preferred","enabled":false,"count":3}
                """.formatted(DINING, SOFA));
        var ground = rule(config, DINING, 1);
        assertTrue(ground.enabled());
        assertTrue(ground.preferred());
        assertEquals(37, ground.chance());
        assertEquals(CountSpec.between(1, 3), ground.count());
        assertEquals(List.of(3, 1), ground.widthPriority());
        var upper = rule(config, DINING, 2);
        assertTrue(upper.preferred());
        assertEquals(100, upper.chance());
        assertEquals(CountSpec.of(2), upper.count());
        assertEquals(ground.widthPriority(), upper.widthPriority());
        assertFalse(rule(config, SOFA, 1).enabled());
        assertEquals(CountSpec.of(0), rule(config, SOFA, 1).count());

        for (String suppressed : List.of("\"enabled\":false", "\"chance\":0", "\"count\":0",
                "\"storeys\":{\"1\":{\"enabled\":false},\"2\":{\"enabled\":true}}")) {
            var suppressedConfig = building(entry(SOFA, "\"priority\":\"preferred\"," + suppressed));
            var fixture = workFixture(plains, suppressedConfig, Direction.NORTH, 3);
            try (var metrics = RoomTemplatePlanner.measureFurniture()) {
                assertTrue(owned(interior(fixture, Map.of("room", settings(SOFA))).values(), SOFA).isEmpty(), suppressed);
                assertEquals(0, metrics.snapshot(RoomTemplatePlanner.Pass.PREFERRED).attempts(), suppressed);
            }
        }
    }

    @Test
    void rejectsConflictsAndPriorityOutsideAnIndoorFurnitureRule() {
        for (String rule : List.of("\"priority\":\"preferred\",\"required\":true",
                "\"priority\":\"normal\",\"required\":false", "\"priority\":\"PreferRed\"",
                "\"priority\":true", "\"storeys\":{\"2\":{\"priority\":\"preferred\"}}")) {
            rejects(() -> building(entry(SOFA, rule)), "priority");
        }
        rejects(() -> building("", "," + entry(SOFA, "\"priority\":\"preferred\"")), "priority");
        rejects(() -> building(entry("doors", "\"priority\":\"preferred\"")), "priority");
        rejects(() -> building(entry("shack", "\"priority\":\"preferred\"")), "priority");
        rejects(() -> building(entry(CUPBOARD, "\"priority\":\"required\"")), "cabinet");
        assertPriority(building(entry(CUPBOARD, "\"priority\":\"preferred\"")), CUPBOARD, false, true, true);
    }

    @Test
    void requiredAndLegacyTrueRejectImpossibleTriggerRules() {
        for (String required : List.of("\"priority\":\"required\"", "\"required\":true")) {
            for (String incompatible : List.of("\"enabled\":false", "\"chance\":99", "\"count\":0",
                    "\"count\":{\"min\":0,\"max\":2}", "\"storeys\":{\"2\":{\"enabled\":false}}")) {
                rejects(() -> building(entry(STATION, required + "," + incompatible)), "required");
            }
        }
    }

    @Test
    void bundledSofaAndDiningTableUseSmallerVariantsInARestrictedRoom() {
        for (String id : List.of(SOFA, DINING)) {
            var config = building(entry(id, "\"priority\":\"preferred\""));
            var profile = plains.furnitureTemplates().get(id);
            int largest = profile.widths().stream().mapToInt(ComponentProfile.WidthProfile::width).max().orElseThrow();
            var mainOnly = withWidths(plains, id, profile.widths().stream().filter(w -> w.width() == largest).toList());
            for (Direction facing : Direction.Plane.HORIZONTAL) {
                var widest = workFixture(mainOnly, config, facing, 3);
                assertTrue(owned(interior(widest, Map.of("room", settings(id))).values(), id).isEmpty(),
                        id + " widest variant should not fit facing " + facing);

                var full = workFixture(plains, config, facing, 3);
                try (var metrics = RoomTemplatePlanner.measureFurniture()) {
                    var result = interior(full, Map.of("room", settings(id)));
                    var blocks = owned(result.values(), id);
                    assertFalse(blocks.isEmpty(), id + " needs a real smaller furnishing facing " + facing);
                    assertTrue(blocks.stream().allMatch(b -> full.room().cells().contains(
                            full.context().planX(b.pos()), full.context().planZ(b.pos()))));
                    var counts = metrics.snapshot(RoomTemplatePlanner.Pass.PREFERRED);
                    assertEquals(1, counts.attempts());
                    assertEquals(1, counts.placed());
                    assertEquals(1, counts.narrowed());
                    assertEquals(0, counts.noFit());
                }
            }
        }
    }

    @Test
    void unplaceablePreferredStillCompletesWithoutExtraAssemblyAttempts() {
        var context = new GenerationContext("furniture_priority_test", "residential", probes.id(), 3,
                ORIGIN, Direction.NORTH, probes);
        var control = building(entry(UNFIT, "\"enabled\":false"));
        RoomPlanningMetrics.Snapshot baseline;
        HouseGenerator.HouseAssembly controlPlan;
        try (var assembly = RoomPlanningMetrics.open()) {
            controlPlan = assemble(context, control);
            baseline = assembly.snapshot();
        }
        var preferred = building(entry(UNFIT, "\"priority\":\"preferred\""));
        try (var assembly = RoomPlanningMetrics.open(); var furniture = RoomTemplatePlanner.measureFurniture()) {
            var actual = assemble(context, preferred);
            assertEquals(controlPlan.plan().floors(), actual.plan().floors());
            assertEquals(controlPlan.plan().localIntents(), actual.plan().localIntents());
            var measured = assembly.snapshot();
            assertEquals(baseline.attempts(), measured.attempts());
            assertEquals(baseline.exceptions(), measured.exceptions());
            assertEquals(baseline.lowerFallbacks(), measured.lowerFallbacks());
            var counts = furniture.snapshot(RoomTemplatePlanner.Pass.PREFERRED);
            assertEquals(1, counts.attempts());
            assertEquals(1, counts.noFit());
            assertEquals(0, counts.placed());
            assertEquals(0, counts.narrowed());
        }

        for (String required : List.of("\"priority\":\"required\"", "\"required\":true")) {
            var strict = building(entry(UNFIT, required));
            var failure = assertThrows(PlanValidationException.class, () -> assemble(context, strict));
            assertEquals("required_furniture", failure.stage());
            assertTrue(failure.getMessage().contains("required '" + UNFIT + "'"), failure.getMessage());
        }
    }

    @Test
    void unwrittenAndLegacyOptionalBedKeepFirstClaimButNormalYieldsIt() {
        var wardrobe = plains.cabinetTemplates().get(CUPBOARD);
        var cabinets = new HashMap<>(plains.cabinetTemplates());
        cabinets.put(CUPBOARD, BedOrderTest.withWidths(wardrobe,
                wardrobe.widths().stream().filter(width -> width.width() == 1).toList()));
        var style = BedOrderTest.withTemplates(plains, plains.furnitureTemplates(), cabinets);
        var settings = settings("doors", CUPBOARD, BED);
        for (String rule : List.of("\"count\":1", "\"required\":false", "\"priority\":\"preferred\"")) {
            var config = bedroom(rule);
            if (!rule.contains("priority")) {
                assertFalse(ComponentRuleResolver.resolve(config, BED, "bedroom", 0, 1).priorityExplicit());
            }
            var fixture = BedOrderTest.narrowBedroom(config, 4);
            var plan = BedOrderTest.furnish(fixture, config, style, Direction.NORTH, settings);
            BedOrderTest.assertBareBed(fixture, plan, "bed priority declaration: " + rule);
        }
        var normal = bedroom("\"priority\":\"normal\"");
        var fixture = BedOrderTest.narrowBedroom(normal, 4);
        var result = BedOrderTest.furnish(fixture, normal, style, Direction.NORTH, settings);
        var withoutBed = BedOrderTest.furnish(fixture, bedroom("\"enabled\":false"), style, Direction.NORTH, settings);
        assertFalse(withoutBed.site().blocks().stream().filter(b -> b.owner().equals("component." + CUPBOARD)).toList().isEmpty());
        assertEquals(withoutBed.site().blocks(), result.site().blocks(), "normal bed must yield the shared space");
    }

    @Test
    void changingPriorityChangesTheWinnerWithoutRenamingTemplatesOrReorderingRules() {
        for (String winner : List.of(FIRST, SECOND)) {
            String loser = winner.equals(FIRST) ? SECOND : FIRST;
            var config = building(entry(FIRST, priority(winner.equals(FIRST))) + ","
                    + entry(SECOND, priority(winner.equals(SECOND))));
            var fixture = workFixture(probes, config, Direction.NORTH, 1);
            var result = interior(fixture, Map.of("room", settings(FIRST, SECOND)));
            assertEquals(1, owned(result.values(), winner).size(), "actual furniture block must belong to " + winner);
            assertTrue(owned(result.values(), loser).isEmpty(), "single shared footprint must not fit " + loser);
        }
    }

    @Test
    void requiredOccupationKeepsItsBlockAndOperationHeadroomAgainstPreferredFurniture() {
        var competing = entry(HEAD_BLOCKER, "\"priority\":\"preferred\"");
        var full = building(competing + "," + entry(STATION, "\"priority\":\"required\""));
        var control = building(competing);
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            var alone = workFixture(probes, control, facing, 1);
            var fixture = workFixture(probes, full, facing, 1);
            var obstructed = owned(operationCompetition(alone, settings(HEAD_BLOCKER)).values(), HEAD_BLOCKER);
            assertEquals(1, obstructed.size(), "the preferred piece fits alone");
            var result = operationCompetition(fixture, settings(HEAD_BLOCKER, STATION));
            var work = owned(result.values(), STATION);
            assertEquals(1, work.size());
            assertTrue(owned(result.values(), HEAD_BLOCKER).isEmpty());
            var head = obstructed.getFirst().pos();
            var context = fixture.context();
            assertEquals(context.floorY() + 2, context.planY(head));
            assertTrue(result.reserved(context.planX(head), context.planY(head), context.planZ(head)),
                    "the preferred piece would have occupied the actual operation headroom");
            WorkFallbackChecks.verifyWorkBlock(fletching, fixture,
                    new WorkFallbackChecks.Placement(result, work), work.getFirst());
        }
    }

    private static ComponentWorld operationCompetition(WorkFallbackChecks.Fixture fixture, List<ComponentSetting> settings) {
        // Keep the door-side head cell open but unavailable as a furniture anchor, so the
        // competing piece can only use the work position's head cell at the back of the room.
        var structure = new ArrayList<>(fixture.structure());
        var context = fixture.context();
        var bounds = fixture.room().bounds().orElseThrow();
        var doorSide = context.toLocal(bounds.x0(), context.floorY() + 2, bounds.z0() + 1);
        structure.add(new BlockIntent(doorSide, BlockSpec.AIR, "test.clearance", HouseBlockPlanner.COMPONENT_PRIORITY));
        return RoomTemplatePlanner.planInterior(context, Map.of("room", settings), structure);
    }

    private static ComponentProfile probe(String id, int width, int offset, String rows) {
        return ConfigLoader.parseFurnitureTemplate("""
                {"id":"%s","kind":"furniture","placement":{"type":"room"},
                 "wall":{"distance":[0]},"tokens":{"X":{"required":true,"block":{"id":"minecraft:crafting_table"}}},
                 "widths":[{"width":%d,"sections":[{"offset":%d,"grid":[%s]}]}]}
                """.formatted(id, width, offset, rows));
    }

    private static StylePack withWidths(StylePack style, String id, List<ComponentProfile.WidthProfile> widths) {
        var furniture = new HashMap<>(style.furnitureTemplates());
        furniture.put(id, BedOrderTest.withWidths(furniture.get(id), widths));
        return BedOrderTest.withTemplates(style, furniture, style.cabinetTemplates());
    }

    private static HouseGenerator.HouseAssembly assemble(GenerationContext context, BuildingConfig config) {
        return HouseGenerator.assemble(context, MinecraftLightEmission.RESOLVER, BedOrderTest.runtime, config);
    }

    private static WorkFallbackChecks.Fixture workFixture(StylePack style, BuildingConfig config, Direction facing, int span) {
        return WorkFallbackChecks.fixture(fletching, BedOrderTest.runtime, style, config, facing, span);
    }

    private static ComponentWorld interior(WorkFallbackChecks.Fixture fixture, Map<String, List<ComponentSetting>> groups) {
        return RoomTemplatePlanner.planInterior(fixture.context(), groups, new ArrayList<>(fixture.structure()));
    }

    private static List<BlockIntent> owned(java.util.Collection<BlockIntent> blocks, String template) {
        return blocks.stream().filter(b -> b.owner().equals("component." + template)).toList();
    }

    private static List<ComponentSetting> settings(String... ids) {
        return java.util.Arrays.stream(ids).map(ComponentSetting::new).toList();
    }

    private static ComponentRuleResolver.ResolvedRule rule(BuildingConfig config, String id, int floor) {
        return ComponentRuleResolver.resolve(config, id, "work", 0, floor);
    }

    private static void assertPriority(BuildingConfig config, String id, boolean required, boolean preferred,
            boolean explicit) {
        var rule = rule(config, id, 1);
        assertEquals(required, rule.required(), id + " required");
        assertEquals(preferred, rule.preferred(), id + " preferred");
        assertEquals(explicit, rule.priorityExplicit(), id + " explicit priority");
    }

    private static void rejects(org.junit.jupiter.api.function.Executable parse, String description) {
        var failure = assertThrows(ConfigException.class, parse);
        assertTrue(failure.getMessage().contains(description), failure.getMessage());
    }

    private static String entry(String id, String fields) {
        return "\"" + id + "\":{" + fields + "}";
    }

    private static String priority(boolean preferred) {
        return preferred ? "\"priority\":\"preferred\"" : "\"priority\":\"normal\"";
    }

    private static BuildingConfig building(String roomComponents) {
        return building(roomComponents, "");
    }

    private static BuildingConfig building(String roomComponents, String houseComponents) {
        return ConfigLoader.parseBuilding("""
                {"id":"furniture_priority_test","category":"residential","style":"plains","content":"house_content",
                 "roof":{"kind":"default"},"floors":[{"floors":1,"weight":100}],
                 "rooms":{"required":[
                   {"id":"living","type":"LIVING","dimensions":[{"width":7,"depth":5}]},
                   {"id":"work","type":"STUDY","dimensions":[{"width":5,"depth":5}],"components":{%s}}]},
                 "components":{"doors":{"count":1}%s}}
                """.formatted(roomComponents, houseComponents));
    }

    private static BuildingConfig bedroom(String bedRule) {
        return ConfigLoader.parseBuilding("""
                {"id":"priority_bed_test","category":"residential","style":"plains","content":"house_content",
                 "roof":{"kind":"default"},"floors":[{"floors":1,"weight":100}],
                 "rooms":{"required":[
                   {"id":"living","type":"LIVING","dimensions":[{"width":5,"depth":5}]},
                   {"id":"bedroom","type":"BEDROOM","dimensions":[{"width":3,"depth":4}],
                    "components":{"wardrobe":{"count":1},"bed_set":{%s}}}]},
                 "components":{"doors":{"count":1}}}
                """.formatted(bedRule));
    }
}
