package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.buildgen.command.BuildTarget;
import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ComponentProfile;
import com.buildgen.config.ConfigLoader;
import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.style.LoadedStylePack;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.StylePack;
import com.buildgen.world.HousePlacer;
import com.buildgen.world.MinecraftBlockCatalog;
import com.buildgen.world.MinecraftLightEmission;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.SupportType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.neoforged.fml.loading.LoadingModList;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class BedOrderTest {
    private static final GridPos ORIGIN = new GridPos(0, 64, 0);
    private static final String BED_SET_OWNER = "component.bed_set";
    static GenerationRuntime runtime;

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        runtime = new GenerationRuntime(MinecraftBlockCatalog.INSTANCE,
                ConfigLoader.loadBundledStateMappings(), ConfigLoader.loadBundledColors());
    }

    @Test
    void smallFarmOrder() {
        verifyOrder("small_farm", 6740721471549722377L, "bedroom");
    }

    @Test
    void fletcherOrder() {
        verifyOrder("fletcher", -1249695215364319330L, "bedroom_1f");
    }

    @Test
    void ordinarySmallHouse() {
        verifyOrder("small_house", 3L, "bedroom");
    }

    @Test
    void singleWorkstationFallback() {
        WorkFallbackChecks.singleWorkstationFallback();
    }

    @Test void tradeStationsKeepSingleBlockFallbackAndSkipWhenBlocked() {
        WorkFallbackChecks.optionalTradeStations(runtime);
    }

    @Test void extraDoorColumnCanRemoveTheLastUsablePair(){
        var config=narrowBedroomConfig("\"bed_set\":{\"required\":true,\"count\":1}");
        var fixture=narrowBedroom(config,4);
        var walls=fixture.doors().doorWallCells();
        assertTrue(RoomInteriorSupport.hasBedSpace(fixture.bedroom(),fixture.doors(),walls));
        assertFalse(RoomInteriorSupport.hasBedSpace(fixture.bedroom(),fixture.doors(),walls.union(CellSet.of(unit(3,8)))));
    }

    @Test
    void bareSingleBedFitsWhenWiderBedSetsCannot() {
        var style = BuildTarget.resolve("small_house").style();
        var config = narrowBedroomConfig("\"bed_set\":{\"required\":true,\"count\":1}");
        var fixture = narrowBedroom(config, 4);
        var profile = style.furnitureTemplates().get("bed_set");
        assertTrue(profile.widths().stream().anyMatch(width -> width.width() == 4));
        assertTrue(profile.widths().stream().anyMatch(width -> width.width() == 2));
        var widerOnly = withoutSingleColumn(style, profile);
        var settings = List.of(new ComponentSetting("doors"), new ComponentSetting("bed_set"));
        assertTrue(RoomInteriorSupport.hasBedSpace(fixture.bedroom(), fixture.doors()),
                "bare pair and approach fit before furnishing");

        assertAll("one-column bedroom with an actual shared door",
                Direction.Plane.HORIZONTAL.stream().map(facing -> () -> {
                    var failure = assertThrows(PlanValidationException.class,
                            () -> furnish(fixture, config, widerOnly, facing, settings));
                    assertEquals("required_furniture", failure.stage());
                    assertTrue(failure.getMessage().contains("required 'bed_set'"), failure.getMessage());

                    var fitted = furnish(fixture, config, style, facing, settings);
                    assertBareBed(fixture, fitted, "required bare bed facing=" + facing);
                }));
    }

    @Test
    void defaultBedDoesNotRejectBedroomWithNoUsableBedSpace() {
        var style = BuildTarget.resolve("small_house").style();
        var config = narrowBedroomConfig("");
        var fixture = narrowBedroom(config, 2);
        assertFalse(ComponentRuleResolver.resolve(config, "bed_set", "bedroom", 0, 1).required(),
                "the bundled bedroom default must not mandate furniture");
        assertFalse(RoomInteriorSupport.hasBedSpace(fixture.bedroom(), fixture.doors()));
        var fitted = furnish(fixture, config, style, Direction.NORTH,
                List.of(new ComponentSetting("doors"), new ComponentSetting("bed_set")));
        assertTrue(fitted.site().blocks().stream().noneMatch(block -> block.owner().equals(BED_SET_OWNER)));
        assertTrue(fitted.site().obstructions().isEmpty());
        var door = fixture.doors().doors().stream().filter(d -> d.kind() == DoorKind.ROOM).findFirst().orElseThrow();
        var pos = standing(fitted.context(), fixture.ground().floor().floorY(), door.wallCell().x(), door.wallCell().z());
        assertTrue(fitted.site().blocks().stream().anyMatch(block -> block.pos().equals(
                new GridPos(pos.getX(), pos.getY(), pos.getZ()))
                && HousePlacer.toBlockState(block.state()).getBlock() instanceof DoorBlock));
    }

    @Test
    void defaultSingleBedGetsSpaceBeforeOrdinaryWardrobe() {
        var base = BuildTarget.resolve("small_house").style();
        var wardrobe = base.cabinetTemplates().get("wardrobe");
        var cabinets = new HashMap<>(base.cabinetTemplates());
        cabinets.put(wardrobe.id(), withWidths(wardrobe, wardrobe.widths().stream()
                .filter(width -> width.width() == 1).toList()));
        var style = withTemplates(base, base.furnitureTemplates(), cabinets);
        var config = narrowBedroomConfig("\"wardrobe\":{\"count\":1}");
        var cabinetOnlyConfig = narrowBedroomConfig("\"bed_set\":{\"enabled\":false},\"wardrobe\":{\"count\":1}");
        var fixture = narrowBedroom(config, 4);
        var settings = List.of(new ComponentSetting("doors"), new ComponentSetting("wardrobe"),
                new ComponentSetting("bed_set"));
        var cabinetOnly = furnish(fixture, cabinetOnlyConfig, style, Direction.NORTH, settings);
        var both = furnish(fixture, config, style, Direction.NORTH, settings);
        var bedColumns = both.site().blocks().stream().filter(b -> b.owner().equals(BED_SET_OWNER))
                .map(WorldIntent::pos).toList();
        assertTrue(cabinetOnly.site().blocks().stream().anyMatch(b -> b.owner().equals("component.wardrobe")
                && bedColumns.contains(b.pos())), () -> "without the bed the ordinary cupboard uses a bed cell: "
                        + bedColumns + "; actual cupboard=" + cabinetOnly.site().blocks().stream()
                                .filter(b -> b.owner().equals("component.wardrobe")).map(WorldIntent::pos).toList());
        assertBareBed(fixture, both, "default bare bed before wardrobe");
    }

    record BedroomFixture(GroundFloorPlan ground, RoomPlan bedroom, BuildingShell shell, DoorPlan doors) {}

    record FurnishedBedroom(GenerationContext context, HouseGenerator.HouseAssembly assembly, BuildingSite site) {}

    static BedroomFixture narrowBedroom(BuildingConfig config, int depth) {
        var landing = CellSet.of(new RectInt(1, 4, -3, -1));
        var entrance = new BoundaryEdge(2, 0, Side.NORTH);
        var living = new RoomPlan("living", new RoomSpec(RoomType.LIVING, 5, 5), true,
                CellSet.of(new RectInt(0, 5, 0, 5)), CellSet.of(), Set.of()).withCornerPostsWritten();
        var bedroom = new RoomPlan("bedroom", new RoomSpec(RoomType.BEDROOM, 3, 4), true,
                CellSet.of(new RectInt(2, 3, 6, 6 + depth)), CellSet.of(), Set.of()).withCornerPostsWritten();
        var floor = new FloorPlan(1, ORIGIN.y(), TestPlans.BIG_SITE, List.of(living, bedroom),
                landing.union(CellSet.of(unit(2, -1))));
        var ground = new GroundFloorPlan(floor, RoomProgramPolicy.choose(3, config.toBlueprint()),
                1, Optional.empty(), landing, entrance, 3, null, CellSet.of());
        return new BedroomFixture(ground, bedroom, ShellBuilder.build(ground), DoorPlanner.plan(ground));
    }

    static FurnishedBedroom furnish(BedroomFixture fixture, BuildingConfig config, StylePack style,
            Direction facing, List<ComponentSetting> settings) {
        var ground = fixture.ground();
        var context = new GenerationContext(config.id(), config.category(), config.styleId(),
                ground.rootSeed(), ORIGIN, facing, style);
        var palette = MaterialResolver.resolveStyle(style, runtime.blocks(), ground.rootSeed(), config.materialRoles());
        var built = HouseBlockPlanner.planSingleFloor(ground, fixture.shell(), fixture.doors(), palette,
                context.orientation(), settings, config, style, MinecraftLightEmission.RESOLVER, runtime);
        var plan = new HousePlan(config.category(), config.styleId(), ground.rootSeed(),
                HouseGenerator.GENERATOR_VERSION, Direction.NORTH, 1, List.of(), built.intents());
        var assembly = new HouseGenerator.HouseAssembly(plan, ground, fixture.shell(), fixture.doors(), built.groundDoors(),
                Optional.empty(), Optional.empty(), Optional.empty(), List.of(), List.of(), List.of());
        return new FurnishedBedroom(context, assembly, BuildingSite.project(context, assembly));
    }

    static void assertBareBed(BedroomFixture fixture, FurnishedBedroom fitted, String label) {
        var bedSet = fitted.site().blocks().stream().filter(block -> block.owner().equals(BED_SET_OWNER)).toList();
        assertEquals(2, bedSet.size(), label + " exactly head and foot, no nightstand");
        assertTrue(bedSet.stream().allMatch(block -> HousePlacer.toBlockState(block.state())
                .getBlock() instanceof BedBlock), label + " only two actual bed blocks");
        verifyBedAndApproaches(fitted.context(), label, fitted.assembly(), fixture.bedroom(), fitted.site());
    }

    static StylePack withoutSingleColumn(StylePack style, ComponentProfile source) {
        var furniture = new HashMap<>(style.furnitureTemplates());
        furniture.put(source.id(), withWidths(source, source.widths().stream().filter(w -> w.width() > 1).toList()));
        return withTemplates(style, furniture, style.cabinetTemplates());
    }

    static ComponentProfile withWidths(ComponentProfile source, List<ComponentProfile.WidthProfile> widths) {
        return new ComponentProfile(source.id(), source.kind(), source.placement(), source.wall(),
                source.tokens(), source.glyphSlots(), widths,
                source.replaceModes(), source.originRow(), source.originColumn(), source.cabinetClearance(),
                source.length(), source.cornerTurn(), source.cornerPlaceholder(), source.cornerFill(), source.lighting(),
                source.windowPolicy());
    }

    static StylePack withTemplates(StylePack style, Map<String, ComponentProfile> furniture,
            Map<String, ComponentProfile> cabinets) {
        return new LoadedStylePack(style.id(), style.prototype(), Set.of(), style.material(), style.components(),
                style.roomStructures(), style.specialRooms(), furniture, cabinets,
                style.shackFurnitureTemplates(), style.colors(), style.maxColors(), style.woods(), style.decorations());
    }

    private static BuildingConfig narrowBedroomConfig(String overridingComponents) {
        return ConfigLoader.parseBuilding("""
                {"id":"bed_fixture","category":"residential","style":"plains","content":"house_content",
                 "roof":{"kind":"default"},"floors":[{"floors":1,"weight":100}],
                 "rooms":{"required":[
                  {"id":"living","type":"LIVING","dimensions":[{"width":5,"depth":5}]},
                  {"id":"bedroom","preset":"bedroom","dimensions":[{"width":3,"depth":4}],
                   "components":{%s}}]},
                 "components":{"doors":{"count":1}}}
                """.formatted(overridingComponents));
    }

    private static void verifyOrder(String building, long seed, String room) {
        var target = BuildTarget.resolve(building);
        assertAll(building + " seed=" + seed, Direction.Plane.HORIZONTAL.stream().map(facing -> () -> {
            var context = new GenerationContext(target.blueprintId(), target.categoryId(), target.styleId(),
                    seed, ORIGIN, facing, target.style());
            String label = building + " seed=" + seed + " facing=" + facing + " 1F room=" + room;
            verifyFacing(context, room, label);
        }));
    }

    private static void verifyFacing(GenerationContext context, String roomId, String label) {
        var assembly = assemble(context, label);
        var floor = assembly.ground().floor();
        var room = floor.rooms().stream().filter(candidate -> candidate.configRoomId().equals(roomId))
                .findFirst().orElseThrow(() -> new AssertionError(label + " missing first-floor bedroom"));
        var site = BuildingSite.project(context, assembly);
        verifyBedAndApproaches(context, label, assembly, room, site);
        var plane=HouseGenerator.plane(context);
        var detail=plane.detail(MinecraftLightEmission.RESOLVER,runtime);
        var completed=BuildingSite.project(context,detail);
        assertEquals(plane.site(context.facing()).opening(),completed.opening(),label);
        verifyBedAndApproaches(context,label,detail,detail.ground().floor().rooms().stream()
                .filter(candidate->candidate.configRoomId().equals(roomId)).findFirst().orElseThrow(),completed);
        var rebuilt = BuildingSite.generate(context, MinecraftLightEmission.RESOLVER, runtime);
        assertEquals(site.blocks(), rebuilt.blocks(), label + " rebuilt world intents differ");
        assertEquals(site.opening(), rebuilt.opening(), label + " rebuilt entry differs");
        assertEquals(site.plan().floors(), rebuilt.plan().floors(), label + " rebuilt floor count differs");
    }

    private static void verifyBedAndApproaches(GenerationContext context, String label,
            HouseGenerator.HouseAssembly assembly, RoomPlan room, BuildingSite site) {
        assertTrue(site.obstructions().isEmpty(), label + " obstructed house entry: " + site.obstructions());

        int y = site.groundY();
        int floorY = assembly.ground().floor().floorY();
        var blocks = new HashMap<BlockPos, BlockState>();
        for (var block : site.blocks()) {
            var pos = block.pos();
            if (pos.y() >= y - 1 && pos.y() <= y + 1) {
                blocks.put(new BlockPos(pos.x(), pos.y(), pos.z()), HousePlacer.toBlockState(block.state()));
            }
        }
        var bedroom = CellSet.builder();
        for (var cell : room.cells()) {
            var pos = standing(context, floorY, cell.x(), cell.z());
            bedroom.add(unit(pos.getX(), pos.getZ()));
        }
        var bedroomCells = bedroom.build();
        var beds = blocks.keySet().stream()
                .filter(pos -> pos.getY() == y && bedroomCells.contains(pos.getX(), pos.getZ())
                        && state(blocks, pos).getBlock() instanceof BedBlock).toList();
        assertFalse(beds.isEmpty(), label + " no actual bed blocks in the bedroom");

        var walkable = CellSet.builder();
        for (var cell : assembly.groundShell().structuralCells()) {
            var pos = standing(context, floorY, cell.x(), cell.z());
            if (walkable(blocks, pos)) {
                walkable.add(unit(pos.getX(), pos.getZ()));
            }
        }
        var walkableCells = walkable.build();
        var visited = RoomInteriorSupport.flood4(walkableCells, List.of(site.opening().iterator().next()));
        for (var cell : site.opening()) {
            assertTrue(reached(visited, new BlockPos(cell.x(), y, cell.z())),
                    label + " entry door leaf is not passable: " + cell);
        }
        var bedroomApproaches = bedroomApproaches(context, assembly, room, blocks, visited, label);
        var bedroomVisited = RoomInteriorSupport.flood4(walkableCells.intersection(bedroomCells), bedroomApproaches);
        for (var pos : beds) {
            var bed = state(blocks, pos);
            var part = bed.getValue(BedBlock.PART);
            var facing = bed.getValue(BedBlock.FACING);
            assertFalse(bed.getValue(BedBlock.OCCUPIED), label + " new bed is occupied at " + pos);
            var partner = pos.relative(part == BedPart.FOOT ? facing : facing.getOpposite());
            assertTrue(beds.contains(partner), label + " missing bedroom bed partner at " + partner + " for " + pos);
            assertEquals(bed.getBlock(), state(blocks, partner).getBlock(), label + " different bed blocks at " + pos);
            assertEquals(facing, state(blocks, partner).getValue(BedBlock.FACING), label + " bed facing at " + partner);
            assertEquals(part == BedPart.FOOT ? BedPart.HEAD : BedPart.FOOT,
                    state(blocks, partner).getValue(BedBlock.PART), label + " bed part at " + partner);

            if (part == BedPart.FOOT) {
                var left = facing.getCounterClockWise();
                var right = facing.getClockWise();
                var access = List.of(pos.relative(facing.getOpposite()), pos.relative(left), pos.relative(right),
                        partner.relative(left), partner.relative(right));
                assertTrue(access.stream().anyMatch(cell -> reached(bedroomVisited, cell)),
                        label + " no reachable operation cell for bed at " + pos + "; candidates=" + access);
            }
        }

        long bedSetBlocks = site.blocks().stream().filter(block -> block.owner().equals(BED_SET_OWNER)
                && block.pos().y() >= y && block.pos().y() <= y + 1
                && bedroomCells.contains(block.pos().x(), block.pos().z())).count();
        System.out.println("BedOrder " + label + " bounds=" + room.bounds().orElseThrow()
                + " net=" + room.cells().size() + " bedHalves=" + beds.size()
                + " bedSetBlocks=" + bedSetBlocks + " approach=" + bedroomApproaches.size());
    }

    private static HouseGenerator.HouseAssembly assemble(GenerationContext context, String label) {
        try {
            return HouseGenerator.assemble(context, MinecraftLightEmission.RESOLVER, runtime);
        } catch (PlanValidationException failure) {
            return fail(label + " phase=" + failure.stage() + ": " + failure.getMessage(), failure);
        }
    }

    private static List<CellSet.Cell> bedroomApproaches(GenerationContext context,
            HouseGenerator.HouseAssembly assembly, RoomPlan room, Map<BlockPos, BlockState> blocks,
            Set<Long> visited, String label) {
        int floorY = assembly.ground().floor().floorY();
        var approaches = new ArrayList<CellSet.Cell>();
        for (var door : assembly.doors().doors()) {
            boolean parent = room.id().equals(door.roomA());
            if (!parent && !room.id().equals(door.roomB())) {
                continue;
            }
            var inward = parent ? door.axis().opposite() : door.axis();
            for (var leaf : assembly.doorVariants().at(door.wallCell()).orElseThrow().leaves()) {
                var cell = leaf.cell();
                var threshold = standing(context, floorY, cell.x(), cell.z());
                assertTrue(state(blocks, threshold).getBlock() instanceof DoorBlock && reached(visited, threshold),
                        label + " bedroom door leaf missing or unreachable: " + threshold);
                int x = cell.x() + inward.dx();
                int z = cell.z() + inward.dz();
                assertTrue(room.cells().contains(x, z), label + " door leaf has no bedroom-side approach: " + threshold);
                var approach = standing(context, floorY, x, z);
                assertTrue(reached(visited, approach), label + " blocked bedroom-side door approach: " + approach);
                approaches.add(new CellSet.Cell(approach.getX(), approach.getZ()));
            }
        }
        assertFalse(approaches.isEmpty(), label + " no bedroom door approaches");
        return approaches;
    }

    private static BlockPos standing(GenerationContext context, int floorY, int x, int z) {
        var pos = context.orientation().toWorld(context.origin(), ComponentContext.toLocal(x, floorY + 1, z, floorY));
        return new BlockPos(pos.x(), pos.y(), pos.z());
    }

    private static boolean reached(Set<Long> visited, BlockPos pos) {
        return visited.contains(CellSet.columnKey(pos.getX(), pos.getZ()));
    }

    private static BlockState state(Map<BlockPos, BlockState> blocks, BlockPos pos) {
        return blocks.getOrDefault(pos, Blocks.AIR.defaultBlockState());
    }

    private static boolean walkable(Map<BlockPos, BlockState> blocks, BlockPos feet) {
        var head = feet.above();
        var below = feet.below();
        var lower = state(blocks, feet);
        var upper = state(blocks, head);
        var floor = state(blocks, below);
        if (!floor.isFaceSturdy(EmptyBlockGetter.INSTANCE, below, Direction.UP, SupportType.CENTER)) {
            return false;
        }
        // A real two-half door can be opened; other columns need two blocks of standing clearance.
        if (lower.getBlock() instanceof DoorBlock && lower.getBlock() == upper.getBlock()) {
            return lower.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER
                    && upper.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER
                    && lower.getValue(DoorBlock.FACING) == upper.getValue(DoorBlock.FACING)
                    && lower.getValue(DoorBlock.HINGE) == upper.getValue(DoorBlock.HINGE);
        }
        return lower.getCollisionShape(EmptyBlockGetter.INSTANCE, feet).isEmpty()
                && upper.getCollisionShape(EmptyBlockGetter.INSTANCE, head).isEmpty();
    }

    private static RectInt unit(int x, int z) {
        return new RectInt(x, x + 1, z, z + 1);
    }
}
