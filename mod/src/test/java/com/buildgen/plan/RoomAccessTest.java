package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.ConfigException;
import com.buildgen.config.ConfigLoader;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.LoadedStylePack;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.PlainsStyleProfile;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RoomAccessTest {
    private static CellSet cell(int x, int z) {
        return CellSet.of(new RectInt(x, x + 1, z, z + 1));
    }

    @Test
    void privateClearanceCannotBeTheOnlyPathOrAnAccessPoint() {
        var room = new RoomPlan("shop", new RoomSpec(RoomType.LIVING, 1, 1), true,
                CellSet.of(new RectInt(0, 5, 0, 1)).union(cell(2, 1)), CellSet.of(), Set.of());
        var entry = cell(0, 0);
        var cabinet = new RoomTemplatePlanner.Reservations();
        var sofa = new RoomTemplatePlanner.Reservations();
        cabinet.access = cell(4, 0);
        assertTrue(cabinet.reachable(room, entry, sofa));
        sofa.blocked.add(CellSet.columnKey(2, 0));
        assertFalse(cabinet.reachable(room, entry, sofa));
        assertFalse(sofa.reachable(room, entry, cabinet));
        cabinet.access = cell(2, 0);
        assertFalse(cabinet.reachable(room, entry, sofa));
        cabinet.access = cell(1, 0);
        assertTrue(cabinet.reachable(room, entry, sofa), "unneeded pockets may be isolated");
        assertFalse(cabinet.reachable(room, CellSet.of(), sofa));
    }

    @Test
    void compatibleAirIsShareableButCannotBeFilledByATrialRow() {
        var cabinet = new RoomTemplatePlanner.Reservations();
        cabinet.clear.add(123L);
        var trial = new RoomTemplatePlanner.Reservations();
        trial.include(cabinet);
        assertTrue(trial.accepts(123L, true));
        assertFalse(trial.accepts(123L, false));
        trial.solid.add(456L);
        assertFalse(trial.accepts(456L, true));
        assertTrue(cabinet.accepts(456L, false), "failed rows must not leak into committed state");
    }

    @Test
    void cabinetClearanceSurvivesTheFurniturePassWithoutAirIntents() {
        var base = ConfigLoader.loadBundledStylePack("plains");
        var config = ConfigLoader.parseBuilding("""
                {"id":"test","category":"residential","style":"plains","content":"house_content",
                 "roof":{"kind":"default"},"floors":[{"floors":1,"weight":100}],
                 "rooms":{"required":[{"id":"living","type":"LIVING","dimensions":[{"width":6,"depth":6}],
                 "components":{"living_cabinet":{"count":1},"desk_set":{"count":1}}}]},"components":{}}
                """);
        var desk = ConfigLoader.parseFurnitureTemplate("""
                {"id":"desk_set","kind":"furniture","placement":{"type":"room"},"tokens":{"D":"FLOOR"},
                 "widths":[{"width":1,"sections":[{"offset":1,"grid":["D"]}]}]}
                """);
        var ground = GroundFloorPlanner.plan(5, RoomProgramPolicy.choose(5, config.toBlueprint()), TestPlans.SITE);
        for (String marker : List.of(".", "~")) {
            var cabinet = ConfigLoader.parseCabinetProfile("""
                    {"id":"living_cabinet","kind":"furniture","placement":{"type":"cabinet"},
                     "origin":[0,0],"tokens":{"A":"FLOOR"},"widths":[{"width":1,"view":"wall",
                     "layers":[{"depth":0,"grid":["A","%s"]}]}]}
                    """.formatted(marker));
            var style = new LoadedStylePack(base.id(), true, Set.of(), base.material(), base.components(),
                    base.roomStructures(), base.specialRooms(), Map.of("desk_set", desk),
                    Map.of("living_cabinet", cabinet), Map.of(), base.colors(), base.maxColors(),
                    base.woods(), base.decorations());
            var out = HouseBlockPlanner.singleFloor(ground, ShellBuilder.build(ground), DoorPlanner.plan(ground),
                    MaterialResolver.resolve(style, 5L), Orientation.of(Direction.NORTH),
                    List.of(new ComponentSetting("living_cabinet"), new ComponentSetting("desk_set")), config, style);
            var top = out.stream().filter(i -> i.owner().equals("component.living_cabinet")).findFirst().orElseThrow();
            var foot = out.stream().filter(i -> i.owner().equals("component.desk_set")).findFirst().orElseThrow();
            assertEquals(2, top.pos().y());
            assertEquals(1, foot.pos().y());
            assertEquals(marker.equals("."), top.pos().right() == foot.pos().right()
                    && top.pos().forward() == foot.pos().forward());
            assertFalse(out.stream().anyMatch(i -> i.owner().equals("component.living_cabinet")
                    && i.state().id().equals("minecraft:air")));
        }
    }

    @Test
    void accessMarkerIsScopedToStandingFurniture() {
        String json = """
                {"id":"fixture","kind":"furniture","tokens":{},"widths":[{"width":3,
                 "sections":[{"offset":1,"grid":["~@!"]}]}]}
                """;
        var profile = ConfigLoader.parseFurnitureTemplate(json);
        for (char marker : "~@!".toCharArray()) assertEquals(ComponentProfile.TokenKind.AIR, profile.actionAt(marker).kind());
        assertThrows(ConfigException.class, () -> ConfigLoader.parseFurnitureTemplate(json.replace(":1,", ":2,")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseFurnitureTemplate(json.replace("{}", "{\"!\":\"WALL\"}")));
    }

    @Test
    void requiredFurnitureUsesTheExistingRuleAndCannotSilentlyDisappear() {
        String json = """
                {"id":"test","category":"trade","style":"plains","content":"village_content",
                 "roof":{"kind":"default"},"floors":[{"floors":1,"weight":100}],
                 "rooms":{"required":[{"id":"living","type":"LIVING","dimensions":[{"width":6,"depth":6}],
                 "components":{"desk_set":{"count":1},"tool_bench":{"required":true,"count":1}}}]},
                 "components":{"doors":{"count":1}}}
                """;
        var config = ConfigLoader.parseBuilding(json);
        assertTrue(ComponentRuleResolver.resolve(config, "tool_bench", "living", 0, 1).required());
        for (var bad : List.of("\"chance\":50", "\"enabled\":false", "\"count\":0")) {
            assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                    json.replace("\"required\":true,\"count\":1", "\"required\":true," + bad)));
        }
        var base = ConfigLoader.loadBundledStylePack("plains");
        var ground = GroundFloorPlanner.plan(5, RoomProgramPolicy.choose(5, config.toBlueprint()), TestPlans.SITE);
        var settings = List.of(new ComponentSetting("doors"), new ComponentSetting("desk_set"),
                new ComponentSetting("tool_bench"));
        var shell = ShellBuilder.build(ground);
        var doors = DoorPlanner.plan(ground);
        var palette = MaterialResolver.resolve(base, 5L);
        var north = Orientation.of(Direction.NORTH);
        var actual = HouseBlockPlanner.singleFloor(ground, shell, doors, palette, north, settings, config, base);
        var furniture = actual.stream().filter(i -> i.owner().equals("component.desk_set")
                || i.owner().equals("component.tool_bench")).toList();
        assertEquals("component.tool_bench", furniture.getFirst().owner());
        assertTrue(furniture.stream().anyMatch(i -> i.state().id().equals("minecraft:smithing_table")));
        var missing = new LoadedStylePack(base.id(), true, Set.of(), base.material(), base.components(),
                base.roomStructures(), base.specialRooms());
        assertThrows(ConfigException.class, () -> HouseBlockPlanner.singleFloor(
                ground, shell, doors, palette, north, settings, config, missing));
        var impossible = ConfigLoader.parseBuilding(json.replace("\"required\":true,\"count\":1",
                "\"required\":true,\"count\":64"));
        var error = assertThrows(PlanValidationException.class, () -> HouseBlockPlanner.singleFloor(
                ground, shell, doors, palette, north, settings, impossible, base));
        assertEquals("required_furniture", error.stage());
        assertTrue(error.getMessage().contains("tool_bench"));
    }

    @Test
    void toolsmithHasAnAccessibleWorkFaceAfterAllFurnitureIsPlaced() {
        var ctx = new GenerationContext("toolsmith", "trade", "plains", 14L,
                new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile());
        var assembly = HouseGenerator.assemble(ctx);
        var ground = assembly.ground();
        var room = ground.floor().roomById("living").orElseThrow();
        var world = ComponentWorld.of(assembly.plan().localIntents(), ground.floor().floorY());
        var bench = world.values().stream().filter(i -> i.owner().equals("component.tool_bench")
                && i.state().id().equals("minecraft:smithing_table")).findFirst().orElseThrow().pos();
        var walkable = CellSet.builder();
        for (var c : room.cells()) {
            boolean free = true;
            for (int y = 1; y <= 2; y++) {
                var block = world.get(new LocalPos(c.x(), y, c.z() + HouseBlockPlanner.FORWARD_OFFSET));
                if (block != null && !block.state().id().equals("minecraft:air")) free = false;
            }
            if (free) walkable.add(new RectInt(c.x(), c.x() + 1, c.z(), c.z() + 1));
        }
        var entrance = ground.entranceAnchor();
        var reachable = RoomInteriorSupport.flood4(walkable.build(), cell(entrance.x(), entrance.z()));
        int x = bench.right(), z = bench.forward() - HouseBlockPlanner.FORWARD_OFFSET;
        for (var d : Direction.Plane.HORIZONTAL) {
            if (room.cells().contains(x - d.getStepX(), z - d.getStepZ())) continue;
            if (reachable.contains(CellSet.columnKey(x + d.getStepX(), z + d.getStepZ()))) return;
        }
        fail("no clear path to the work face of " + bench);
    }

    @Test
    void onlyTwoStoreysCannotFallBackWhenNoStairIsConfigured() {
        var config = ConfigLoader.parseBuilding("""
                {"id":"house","category":"residential","style":"plains","content":"house_content",
                 "roof":{"kind":"default"},"floors":[{"floors":2,"weight":100}],
                 "rooms":{"required":[{"id":"living","type":"LIVING","dimensions":[{"width":10,"depth":10}]}]},
                 "components":{}}
                """);
        var context = new GenerationContext("residential", "plains", 0L, new GridPos(0, 64, 0),
                Direction.NORTH, new PlainsStyleProfile());
        var failure = assertThrows(PlanValidationException.class, () -> HouseGenerator.assemble(
                context, LightEmissionResolver.NONE, GenerationRuntime.defaults(), config));
        assertEquals("floor_program", failure.stage());
    }
}
