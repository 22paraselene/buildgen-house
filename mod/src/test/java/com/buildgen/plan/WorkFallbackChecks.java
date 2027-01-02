package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.command.BuildTarget;
import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigLoader;
import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.StylePack;
import com.buildgen.world.HousePlacer;
import com.buildgen.world.MinecraftBlockCatalog;
import com.buildgen.world.MinecraftLightEmission;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

final class WorkFallbackChecks {
    private static final int FLOOR = 64;
    private static final long SEED = 3;

    record Station(String building, String template, ResourceKey<PoiType> profession, boolean axial) {}

    private static final List<Station> STATIONS = List.of(
            new Station("armorer", "armor_hearth", PoiTypes.ARMORER, false),
            new Station("butcher", "smoke_counter", PoiTypes.BUTCHER, false),
            new Station("cartographer", "map_desk", PoiTypes.CARTOGRAPHER, false),
            new Station("fisher_cottage", "fish_counter", PoiTypes.FISHERMAN, false),
            new Station("fletcher", "bow_bench", PoiTypes.FLETCHER, false),
            new Station("mason", "cutting_bench", PoiTypes.MASON, false),
            new Station("shepherd", "weaving_bench", PoiTypes.SHEPHERD, false),
            new Station("tannery", "vat_bench", PoiTypes.LEATHERWORKER, false),
            new Station("toolsmith", "tool_bench", PoiTypes.TOOLSMITH, false),
            new Station("weaponsmith", "blade_bench", PoiTypes.WEAPONSMITH, false),
            new Station("church", "altar", PoiTypes.CLERIC, false),
            new Station("church", "chapel_lectern", PoiTypes.LIBRARIAN, true),
            new Station("library", "library_reading_desk", PoiTypes.LIBRARIAN, true));

    private WorkFallbackChecks() {}

    static boolean hasStation(String id, List<WorldIntent> blocks) {
        return STATIONS.stream().filter(s -> s.building().equals(id)).anyMatch(s -> blocks.stream()
                .anyMatch(b -> b.owner().equals("component." + s.template())
                        && PoiTypes.forState(HousePlacer.toBlockState(b.state())).filter(p -> p.is(s.profession())).isPresent()));
    }

    static void singleWorkstationFallback() {
        var runtime = new GenerationRuntime(MinecraftBlockCatalog.INSTANCE,
                ConfigLoader.loadBundledStateMappings(), ConfigLoader.loadBundledColors());
        assertAll("single occupational sites",
                STATIONS.stream().map(station -> () -> verifyStation(station, runtime)));
    }

    static void optionalTradeStations(GenerationRuntime runtime) {
        for (var station : STATIONS) {
            var target = BuildTarget.resolve(station.building());
            if (!target.config().category().equals("trade")) continue;
            var rule = ComponentRuleResolver.resolve(target.config(), station.template(), "workshop", 0, 1);
            assertTrue(rule.enabled() && rule.preferred() && !rule.required(), station.template());
            assertEquals(100, rule.chance());
            assertEquals(1, rule.count().max());
            var config = fixtureConfig(station, "\"priority\":\"preferred\"");
            var fixture = fixture(station, runtime, target.style(), config, Direction.NORTH, 1);
            var placed = fixture.place();
            assertEquals(1, placed.blocks().size(), station.template());
            verifyWorkBlock(station, fixture, placed, placed.blocks().getFirst());
            var structure = new ArrayList<>(fixture.structure());
            for (var cell : fixture.room().cells()) {
                if (cell.equals(fixture.approach())) continue;
                var pos = fixture.context().toLocal(cell.x(), FLOOR + 1, cell.z());
                structure.add(new BlockIntent(pos, BlockSpec.of("minecraft:stone"), "test.occupied", HouseBlockPlanner.COMPONENT_PRIORITY));
            }
            var blocked = new Fixture(fixture.context(), station, fixture.room(), fixture.approach(), fixture.placementType(), structure);
            try (var metrics = RoomTemplatePlanner.measureFurniture()) {
                assertTrue(blocked.place().blocks().isEmpty(), station.template());
                assertEquals(1, metrics.snapshot(RoomTemplatePlanner.Pass.PREFERRED).noFit(), station.template());
            }
        }
    }

    private static void verifyStation(Station station, GenerationRuntime runtime) {
        var target = BuildTarget.resolve(station.building());
        assertTrue(target.config().componentIds().contains(station.template()), "building must reference its station");
        var style = target.style();
        var profile = style.furnitureTemplates().get(station.template());
        assertNotNull(profile);
        var config = fixtureConfig(station);
        var widerOnly = profile.widths().stream().anyMatch(w -> w.width() > 1)
                ? BedOrderTest.withoutSingleColumn(style, profile) : null;

        assertAll(station.template(), Direction.Plane.HORIZONTAL.stream().map(facing -> () -> {
            int span = station.axial() ? 5 : 1;
            var fixture = fixture(station, runtime, style, config, facing, span);
            if (widerOnly != null) {
                var wideFixture = fixture(station, runtime, widerOnly, config, facing, span);
                var failure = assertThrows(PlanValidationException.class, wideFixture::place);
                assertEquals("required_furniture", failure.stage());
                assertTrue(failure.getMessage().contains("required '" + station.template() + "'"));
            }
            var planned = fixture.place();
            assertEquals(1, planned.blocks().size(), "only the work block should be emitted");
            verifyWorkBlock(station, fixture, planned, planned.blocks().getFirst());

            if (station.template().equals("library_reading_desk")) {
                // The first axial location fits a bare lectern, but a later one fits the whole desk.
                var fullRoom = fixture(station, runtime, style, config, facing, 6);
                var full = fullRoom.place();
                assertTrue(full.blocks().size() > 1, "a later full reading desk must beat an early bare lectern");
            }
        }));
    }

    static void verifyWorkBlock(Station station, Fixture fixture, Placement planned, BlockIntent work) {
        var context = fixture.context();
        var state = HousePlacer.toBlockState(work.state());
        assertTrue(PoiTypes.forState(state).filter(poi -> poi.is(station.profession())).isPresent(),
                () -> "incorrect profession for " + work.state());
        int x = context.planX(work.pos()), z = context.planZ(work.pos());
        assertEquals(FLOOR + 1, context.planY(work.pos()));
        var fronts = Direction.Plane.HORIZONTAL.stream().filter(direction -> {
            int ax = x + direction.getStepX(), az = z + direction.getStepZ();
            return planned.world().reserved(ax, FLOOR + 1, az) && planned.world().reserved(ax, FLOOR + 2, az);
        }).toList();
        assertEquals(1, fronts.size(), "exactly one operation position must reserve both feet and head");
        var front = fronts.getFirst();
        var access = new CellSet.Cell(x + front.getStepX(), z + front.getStepZ());
        if (!station.axial()) {
            assertTrue(context.groundShell().wallCells().contains(x - front.getStepX(), z - front.getStepZ()),
                    "operation position must be in front of the wall-mounted workstation");
        }
        if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            assertEquals(context.orientation().toWorldDirection(front), state.getValue(BlockStateProperties.HORIZONTAL_FACING));
        } else if (state.hasProperty(BlockStateProperties.FACING)) {
            assertEquals(context.orientation().toWorldDirection(front), state.getValue(BlockStateProperties.FACING));
        }

        var walkable = CellSet.builder();
        for (var c : fixture.room().cells()) {
            if (air(planned.world().get(context.toLocal(c.x(), FLOOR + 1, c.z())))
                    && air(planned.world().get(context.toLocal(c.x(), FLOOR + 2, c.z())))) {
                walkable.add(unit(c.x(), c.z()));
            }
        }
        assertTrue(RoomInteriorSupport.flood4(walkable.build(), List.of(fixture.approach()))
                .contains(CellSet.columnKey(access.x(), access.z())), "the actual door must lead to the operation position");
    }

    private static boolean air(BlockIntent intent) {
        return intent == null || intent.state().equals(BlockSpec.AIR);
    }

    record Placement(ComponentWorld world, List<BlockIntent> blocks) {}

    record Fixture(ComponentContext context, Station station, RoomPlan room, CellSet.Cell approach,
            String placementType, List<BlockIntent> structure) {
        Placement place() {
            var out = new ArrayList<>(structure);
            var world = RoomTemplatePlanner.planInterior(context,
                    Map.of(placementType, List.of(new ComponentSetting(station.template()))), out);
            var blocks = world.values().stream()
                    .filter(block -> block.owner().equals("component." + station.template())).toList();
            return new Placement(world, blocks);
        }
    }

    static Fixture fixture(Station station, GenerationRuntime runtime, StylePack style,
            BuildingConfig config, Direction facing, int span) {
        var living = room("living", RoomType.LIVING, new RectInt(0, 7, 0, 5));
        int x0 = span == 1 ? 3 : 0;
        var work = room("work", RoomType.STUDY, new RectInt(x0, x0 + span, 6, 11));
        var landing = CellSet.of(new RectInt(2, 5, -3, -1));
        var floor = new FloorPlan(1, FLOOR, TestPlans.BIG_SITE, List.of(living, work),
                landing.union(CellSet.of(unit(3, -1))));
        var program = RoomProgramPolicy.choose(SEED, config.toBlueprint());
        var ground = new GroundFloorPlan(floor, program, 1, Optional.empty(), landing,
                new BoundaryEdge(3, 0, Side.NORTH), SEED, null, CellSet.of());
        var shell = ShellBuilder.build(ground);
        var doors = DoorPlanner.plan(ground);
        var palette = MaterialResolver.resolveStyle(style, runtime.blocks(), SEED, config.materialRoles());
        var orientation = Orientation.of(facing);
        var structure = HouseBlockPlanner.planSingleFloor(ground, shell, doors, palette, orientation,
                List.of(new ComponentSetting("doors")), config, style, MinecraftLightEmission.RESOLVER, runtime);
        var door = doors.doors().stream().filter(d -> d.roomB().equals(work.id())).findFirst().orElseThrow();
        var approach = door.childCell();
        var wall = door.wallCell();
        var doorPos = ComponentContext.toLocal(wall.x(), FLOOR + 1, wall.z(), FLOOR);
        assertTrue(structure.intents().stream().anyMatch(b -> b.pos().equals(doorPos)
                && b.owner().startsWith("door.") && b.state().property("hinge").isPresent()),
                "fixture must render the door to the workstation");
        int top = FLOOR + program.storeyHeight();
        var roof = new RoofPlan(shell.structuralCells(), top - 1, List.of(), Map.of(), Map.of(), CellSet.of(),
                shell.structuralCells(), List.of(), List.of(), CellSet.of());
        var context = new ComponentContext(ground, shell, doors, Optional.empty(), Optional.empty(), Optional.empty(),
                palette, orientation, SEED, FLOOR, program.storeyHeight(), -1, top, Optional.empty(), roof,
                RoofSurfaceIndex.of(roof), config, style, List.of(), CellSet.of(), LightEmissionResolver.NONE, runtime);
        return new Fixture(context, station, work, new CellSet.Cell(approach.x(), approach.z()),
                style.furnitureTemplates().get(station.template()).placement(), structure.intents());
    }

    private static BuildingConfig fixtureConfig(Station station) {
        return fixtureConfig(station, "\"required\":true");
    }

    private static BuildingConfig fixtureConfig(Station station, String priority) {
        return ConfigLoader.parseBuilding("""
                {"id":"work_fixture","category":"residential","style":"plains","content":"house_content",
                 "roof":{"kind":"default"},"floors":[{"floors":1,"weight":100}],
                 "rooms":{"required":[
                   {"id":"living","type":"LIVING","dimensions":[{"width":7,"depth":5}]},
                   {"id":"work","type":"STUDY","dimensions":[{"width":5,"depth":5}],
                    "components":{"%s":{%s,"count":1}}}]},
                 "components":{"doors":{"count":1}}}
                """.formatted(station.template(), priority));
    }

    private static RoomPlan room(String id, RoomType type, RectInt rect) {
        return new RoomPlan(id, new RoomSpec(type, rect.width(), rect.height()), true,
                CellSet.of(rect), CellSet.of(), Set.of()).withCornerPostsWritten();
    }

    private static RectInt unit(int x, int z) {
        return new RectInt(x, x + 1, z, z + 1);
    }
}
