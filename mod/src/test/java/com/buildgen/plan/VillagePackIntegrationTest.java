package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ComponentProfile;
import com.buildgen.config.ConfigLoader;
import com.buildgen.config.ContentConfig;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.style.BlockCatalog;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.PlainsStyleProfile;
import com.buildgen.style.StylePack;
import com.buildgen.style.VanillaMaterialTags;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/**
 * Integration contract of the plains village pack: the 21 added buildings load
 * through the normal blueprint registry, generate and compile on the current
 * generator, and agricultural annexes keep their configured fixtures and doors.
 */
class VillagePackIntegrationTest {
    private static final Set<String> ORIGINAL_IDS = Set.of("house", "residence", "blacksmith");
    private static final Set<String> VILLAGE_IDS = new HashSet<>(List.of(
            "small_house", "manor",
            "armorer", "toolsmith", "weaponsmith", "mason", "fletcher", "cartographer",
            "butcher", "shepherd", "tannery", "fisher_cottage",
            "small_farm", "large_farm", "stable", "animal_pen",
            "meeting_point", "fountain", "garden", "library", "church"));
    private static final List<String> VILLAGE_CABINET_IDS =
            List.of("produce_rack", "dye_rack", "metal_rack");
    private static final List<String> VILLAGE_ROOM_STRUCTURES =
            List.of("stone_hall", "timber_bay");

    private static GenerationContext context(String buildingId, long seed) {
        BuildingConfig config = BuildingBlueprintRegistry.configFor(buildingId);
        return new GenerationContext(buildingId, config.category(), config.styleId(), seed,
                new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile());
    }

    @Test
    void villagePackRegistersAllProfilesAndBuildingsThroughExistingRegistries() {
        Set<String> expected = new TreeSet<>(ORIGINAL_IDS);
        expected.addAll(VILLAGE_IDS);
        expected.removeAll(BuildingBlueprintRegistry.blueprintIds());
        assertTrue(expected.isEmpty(), "missing bundled buildings: " + expected);
        assertFalse(BuildingBlueprintRegistry.blueprintIds().stream().anyMatch(id -> id.startsWith("test_")),
                "test fixtures must not become player-facing building IDs");
        assertEquals("house", BuildingBlueprintRegistry.defaultBlueprint().id(),
                "the village pack must not take the default blueprint from house");

        StylePack style = ConfigLoader.loadBundledStylePack("plains");
        for (String id : List.of("oak_pew", "seed_counter")) {
            ComponentProfile profile = style.furnitureTemplates().get(id);
            assertNotNull(profile, "village furniture " + id);
            assertEquals(ComponentProfile.TemplateKind.FURNITURE, profile.kind(), id);
            assertEquals("room", profile.placement(), id);
            assertEquals(3, profile.widths().get(0).width(), id + " starts from three columns");
        }
        for (String id : VILLAGE_CABINET_IDS) {
            ComponentProfile profile = style.cabinetTemplates().get(id);
            assertNotNull(profile, "village cabinet " + id);
            assertEquals("cabinet", profile.placement(), id);
            assertEquals(ComponentProfile.WindowPolicy.AVOID, profile.windowPolicy(),
                    id + " avoids selected windows");
            assertTrue(profile.widths().stream().anyMatch(width -> width.width() == 2
                    && width.fallback()), id + " needs a two-wide fallback");
        }
        for (String id : VILLAGE_ROOM_STRUCTURES) {
            assertNotNull(style.roomStructures().get(id), "village room structure " + id);
        }

        ContentConfig content = ConfigLoader.loadBundledContent("village_content");
        assertEquals("village_content", content.id());
        // Content declares no loot tables of its own; container loot tables come from the plains style's `loot` mapping.
        assertTrue(content.lootTables().isEmpty(),
                "village_content declares no content-level loot tables; loot comes from the plains style `loot` mapping");
        assertTrue(content.entityTags().isEmpty());
        assertTrue(content.furnitureTags().isEmpty());
        assertFalse(style.lootTables().isEmpty(),
                "the plains style `loot` mapping supplies the container loot tables");

        for (String id : VILLAGE_IDS) {
            BuildingConfig config = BuildingBlueprintRegistry.configFor(id);
            assertEquals("plains", config.styleId(), id);
            assertEquals("village_content", config.contentId(), id);
            assertEquals(id, BuildingBlueprintRegistry.byId(id).id(), id);
        }
    }

    private static void assertRequiredRooms(List<BuildingConfig.RoomCount> rules,
            FloorPlan floor, int floors, String prefix, String label) {
        for (var rule : rules) {
            if (prefix.isEmpty() && !rule.appliesTo(floors)) continue;
            String id = prefix + rule.id();
            for (int copy = 0; copy < rule.count(); copy++) {
                int index = copy;
                var matches = floor.rooms().stream().filter(room -> id.equals(room.configRoomId())
                        && room.copyIndex() == index).toList();
                String message = label + " room=" + id + " copy=" + index;
                assertEquals(1, matches.size(), message);
                RoomPlan room = matches.getFirst();
                assertEquals(rule.type(), room.spec().type(), message);
                assertTrue(room.required(), message);
                assertTrue(room.cells().isConnected(), message);
            }
        }
    }

    // The room declares which furniture matters; the template declares the actual work block.
    private static void assertWorkstations(BuildingConfig config, StylePack style,
            List<WorldIntent> compiled, int floors, String label) {
        for (var room : config.requiredRooms()) {
            if (!room.appliesTo(floors)) continue;
            for (var entry : room.components().entrySet()) {
                String id = entry.getKey();
                var template = style.furnitureTemplates().get(id);
                if (HouseComponents.find(id).isPresent()) continue;
                var rule = ComponentRuleResolver.resolve(config, id, room.id(), 0, 1);
                boolean tradeStation = config.category().equals("trade") && rule.preferred()
                        && template != null && template.tokens().values().stream().anyMatch(token -> token.required());
                if (!rule.required() && !tradeStation) continue;
                assertNotNull(template, label + " missing required template " + id);
                assertEquals(ComponentProfile.TemplateKind.FURNITURE, template.kind());
                assertTrue(TemplatePlacements.supports(template.placement()),
                        label + " uses a registered furniture placement strategy");
                var work = template.tokens().entrySet().stream().filter(t -> t.getValue().required())
                        .findFirst().orElse(null);
                if (work == null) continue;
                var ids = work.getValue().block().candidates().stream().flatMap(c -> c.ids().stream()).toList();
                var placed = compiled.stream().filter(block -> block.owner().equals("component." + id)).toList();
                if (rule.required() || !placed.isEmpty()) assertTrue(placed.stream().anyMatch(block ->
                                ids.contains(block.state().id()) && !block.state().id().equals("minecraft:air")),
                        label + " missing functional block for " + id + ": " + ids);
                for (var width : template.widths()) {
                    var rows = width.sections().stream().filter(s -> s.offset() == 1).findFirst().orElseThrow().grid();
                    int col = rows.getFirst().indexOf(work.getKey());
                    assertTrue(col >= 0 && rows.size() > 1 && rows.get(1).charAt(col) == '@', label + " " + id);
                }
            }
        }
    }

    @Test
    void tradeWorkstationsStillPlaceInOrdinaryRooms() {
        BedOrderTest.bootstrap();
        var style = ConfigLoader.loadBundledStylePack("plains");
        int checked = 0, present = 0;
        for (var id : new TreeSet<>(VILLAGE_IDS)) {
            var config = BuildingBlueprintRegistry.configFor(id);
            if (!config.category().equals("trade")) continue;
            for (long seed = 0; seed < 16; seed++) {
                var context = context(id, seed);
                var plan = HouseGenerator.assemble(context).plan();
                var blocks = BlockIntentCompiler.compile(plan, context);
                assertWorkstations(config, style, blocks, plan.floors(), id + " seed=" + seed);
                checked++;
                if (WorkFallbackChecks.hasStation(id, blocks)) present++;
            }
        }
        System.out.println("TRADE_STATIONS present=" + present + " checked=" + checked);
        assertTrue(checked > 0);
        assertEquals(checked, present, "ordinary samples should retain their workstations");
    }

    @Test
    void everyVillageBuildingGeneratesCompilesAndKeepsItsRequiredFunctions() {
        StylePack style = ConfigLoader.loadBundledStylePack("plains");
        List<String> failures = new ArrayList<>();
        int generated = 0;
        int twoStorey = 0;
        for (String id : new TreeSet<>(VILLAGE_IDS)) {
            BuildingConfig config = BuildingBlueprintRegistry.configFor(id);
            for (long seed = 0; seed < 16; seed++) {
                GenerationContext context = context(id, seed);
                HouseGenerator.HouseAssembly assembly;
                try {
                    assembly = HouseGenerator.assemble(context);
                } catch (RuntimeException failure) {
                    failures.add(id + " seed=" + seed + " assemble "
                            + failure.getClass().getSimpleName() + ": " + failure.getMessage());
                    continue;
                }
                generated++;
                if (assembly.upper().isPresent()) {
                    twoStorey++;
                }
                HousePlan plan = assembly.plan();
                String label = id + " seed=" + seed;
                assertTrue(config.floors().stream().anyMatch(choice -> choice.floors() == plan.floors()),
                        label + " undeclared floor count " + plan.floors());
                assertEquals(plan.floors() > 1, assembly.upper().isPresent(), label);
                FloorPlan ground = assembly.ground().floor();
                assertRequiredRooms(config.requiredRooms(), ground, plan.floors(), "", label);
                for (RoomPlan room : ground.rooms()) {
                    assertTrue(assembly.doors().reachableRoomIds().contains(room.id()),
                            label + " unreachable ground room " + room.id());
                }
                assembly.upper().ifPresent(upper -> assertRequiredRooms(config.upperRequiredRooms(),
                        upper.rooms(), plan.floors(), "upper_", label));
                assertFalse(plan.localIntents().isEmpty(), id + " seed=" + seed);
                List<WorldIntent> compiled;
                try {
                    compiled = BlockIntentCompiler.compile(plan, context);
                } catch (RuntimeException failure) {
                    failures.add(id + " seed=" + seed + " compile "
                            + failure.getClass().getSimpleName() + ": " + failure.getMessage());
                    continue;
                }
                assertFalse(compiled.stream().allMatch(
                                intent -> "minecraft:air".equals(intent.state().id())),
                        id + " seed=" + seed + " compiled only air");
                assertWorkstations(config, style, compiled, plan.floors(), label);
                assertCoreFurniture(config, assembly, label);

                if (id.equals("stable") || id.equals("animal_pen")) {
                    assertAgriculturalAnnex(config, assembly, compiled, label);
                }
            }
        }
        assertTrue(failures.isEmpty(), String.join("\n", failures));
        assertEquals(VILLAGE_IDS.size() * 16, generated);
        assertTrue(twoStorey > 0, "some village seeds still reach two storeys");
    }

    private static void assertAgriculturalAnnex(BuildingConfig config,
            HouseGenerator.HouseAssembly assembly, List<WorldIntent> compiled, String label) {
        assertEquals(1, assembly.ground().floor().annexPlans().size(), label + " annex count");
        AnnexPlan annex = assembly.ground().floor().annexPlans().getFirst();
        assertEquals(config.id(), annex.room().roomStructure().profile(), label + " structure");
        assertTrue(annex.exteriorDoor().isPresent(), label + " exterior door");
        assertTrue(compiled.stream().anyMatch(block -> block.owner().equals(
                "door." + config.id() + "_external") && block.state().property("half").isPresent()),
                label + " rendered exterior door");
        assertTrue(compiled.stream().anyMatch(block -> block.owner().equals(
                "component." + config.id() + ".structure")), label + " rendered structure");
        assertTrue(compiled.stream().anyMatch(block -> block.owner().equals(
                "component." + config.id() + ".roof")), label + " rendered roof");
        Set<String> expected = Set.copyOf(config.rules().shackFurniture());
        Set<String> actual = annex.shack().placements().stream()
                .map(placement -> placement.piece().id()).collect(java.util.stream.Collectors.toSet());
        assertEquals(expected, actual, label + " selected furniture group");
        for (String fixture : expected) {
            assertTrue(compiled.stream().anyMatch(block -> block.owner().equals(
                    ShackComponent.FURNITURE_OWNER + fixture)
                    && !"minecraft:air".equals(block.state().id())),
                    label + " missing annex fixture " + fixture);
        }
    }

    @Test
    void openPlazasKeepPavedConnectionsAndTheirFeaturesAcrossSeedsAndRotations() {
        StylePack style = ConfigLoader.loadBundledStylePack("plains");
        for (String id : List.of("garden", "fountain", "meeting_point")) {
            Set<RectInt> sizes = new HashSet<>();
            Set<List<String>> layouts = new HashSet<>();
            Set<Integer> counts = new TreeSet<>();
            boolean secondaryHost = false;
            for (long seed = 0; seed < 32; seed++) {
                String label = id + " seed=" + seed;
                var base = context(id, seed);
                Direction facing = List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST)
                        .get((int) (seed % 4));
                var input = new GenerationContext(id, base.categoryId(), base.styleId(), seed,
                        base.origin(), facing, base.style());
                var assembly = HouseGenerator.assemble(input);
                var plan = assembly.plan();
                var rooms = assembly.ground().floor().rooms();
                sizes.add(rooms.getFirst().bounds().orElseThrow());
                var hosts = assembly.ground().compositionHosts();
                assertTrue(hosts.size() >= 2, label + " needs multiple joins");
                assertEquals(rooms.size() - 1, hosts.size(), label);
                counts.add(rooms.size());
                var byId = rooms.stream().collect(Collectors.toMap(RoomPlan::configRoomId, Function.identity()));
                var branches = new TreeSet<String>();
                for (var join : hosts.entrySet()) {
                    var parent = byId.get(join.getValue());
                    var child = byId.get(join.getKey());
                    secondaryHost |= parent != rooms.getFirst();
                    var shared = parent.cells().ring4().intersection(child.cells().ring4());
                    assertTrue(shared.isConnected() && shared.size() >= 2, label + " short or broken join " + join);
                    var a = parent.projectionCube();
                    var b = child.projectionCube();
                    Side side = b.x1() - 1 == a.x0() ? Side.WEST : b.x0() == a.x1() - 1 ? Side.EAST
                            : b.z0() == a.z1() - 1 ? Side.SOUTH : Side.NORTH;
                    branches.add(parent.configRoomId() + ":" + side + ":" + child.configRoomId());
                }
                layouts.add(List.copyOf(branches));
                assertTrue(assembly.doors().doors().isEmpty(), label);
                var world = BlockIntentCompiler.compile(plan, input).stream()
                        .collect(Collectors.toMap(WorldIntent::pos, Function.identity()));
                var palette = MaterialResolver.resolveStyle(style, GenerationRuntime.defaults().blocks(), seed,
                        BuildingBlueprintRegistry.configFor(id).materialRoles());
                var soilId = palette.require(MaterialSlot.of("PLAZA_GRASS")).id();
                var flowers = List.of("PLAZA_POPPY", "PLAZA_DAISY", "PLAZA_ALLIUM").stream()
                        .map(slot -> palette.require(MaterialSlot.of(slot)).id()).collect(Collectors.toSet());
                assertFalse(world.values().stream().anyMatch(b -> b.state().equals(BlockSpec.AIR)
                        || b.owner().startsWith("roof") || b.owner().startsWith("ceiling")
                        || b.owner().startsWith("wall") || b.owner().startsWith("door")), label);

                var walkable = CellSet.builder();
                for (var b : world.values()) {
                    var p = b.pos();
                    if (b.state().id().endsWith("_leaves")) {
                        assertEquals("true", b.state().property("persistent").orElseThrow(), label + " decaying canopy");
                    }
                    if (b.state().id().equals("minecraft:lantern")) {
                        assertNotNull(world.get(new GridPos(p.x(), p.y() - 1, p.z())), label + " floating lantern " + p);
                    }
                    if (flowers.contains(b.state().id())) {
                        var below = world.get(new GridPos(p.x(), p.y() - 1, p.z()));
                        assertNotNull(below, label + " floating flower " + p);
                        assertTrue(below.state().id().equals(soilId) || below.state().id().endsWith("dirt")
                                || below.state().id().equals(palette.require(MaterialSlot.of("PLAZA_MOSS")).id()),
                                label + " flower on " + below.state().id() + " at " + p);
                    }
                    if (p.y() == input.origin().y() && clearAbove(world, p)) {
                        walkable.add(new RectInt(p.x(), p.x() + 1, p.z(), p.z() + 1));
                    }
                }
                CellSet path = walkable.build();
                assertTrue(path.isConnected(), label + " walkable paving is disconnected");
                for (var room : rooms) {
                    assertTrue(StreamSupport.stream(room.cells().spliterator(), false).map(c -> worldPos(input, c.x(), 0, c.z()))
                            .anyMatch(p -> path.contains(p.x(), p.z())), label + " room has no reachable paving");
                }
                for (var opening : assembly.doors().hallOpenings()) {
                    for (var c : opening.columns()) {
                        var seam = worldPos(input, c.x(), 0, c.z());
                        assertTrue(path.contains(seam.x(), seam.z()), label + " blocked seam " + seam);
                    }
                }

                if (id.equals("garden")) {
                    for (var room : rooms) {
                        assertTrue(StreamSupport.stream(room.cells().spliterator(), false).anyMatch(c -> {
                            var ground = world.get(worldPos(input, c.x(), 0, c.z()));
                            return ground != null && ground.state().id().equals(soilId)
                                    && world.containsKey(worldPos(input, c.x(), 1, c.z()));
                        }), label + " missing planted bed in " + room.id());
                    }
                } else if (id.equals("fountain")) {
                    var water = world.values().stream().filter(VillagePackIntegrationTest::isWater).toList();
                    int floor = input.origin().y();
                    assertTrue(water.stream().anyMatch(b -> b.pos().y() == floor + 2), label + " missing upper water source");
                    for (var b : water) {
                        var p = b.pos();
                        assertEquals("0", b.state().property("level").orElseThrow(), label);
                        assertNotNull(world.get(new GridPos(p.x(), p.y() - 1, p.z())), label + " unsupported water");
                        for (var side : Side.values()) {
                            var neighbor = world.get(new GridPos(p.x() + side.dx(), p.y(), p.z() + side.dz()));
                            assertNotNull(neighbor, label + " open basin edge at " + p);
                            if (p.y() == floor + 2) assertFalse(isWater(neighbor), label + " missing upper stone rim");
                        }
                    }
                } else {
                    var bells = world.values().stream().filter(b -> b.state().id().equals("minecraft:bell")).toList();
                    assertEquals(1, bells.size(), label);
                    var bell = bells.getFirst();
                    assertEquals("floor", bell.state().property("attachment").orElseThrow(), label);
                    assertEquals(facing.getOpposite().getSerializedName(), bell.state().property("facing").orElseThrow(), label);
                    var p = bell.pos();
                    assertNotNull(world.get(new GridPos(p.x(), p.y() - 1, p.z())), label + " bell footing");
                    for (int sign : new int[]{-1, 1}) {
                        assertTrue(path.contains(p.x() + sign * facing.getStepX(), p.z() + sign * facing.getStepZ()),
                                label + " no approach from bell strike side");
                    }
                }
            }
            assertTrue(sizes.size() > 1, id + " needs seeded dimensions");
            assertTrue(layouts.size() >= 3, id + " needs different connections, not just different sizes");
            assertTrue(counts.size() > 1 && secondaryHost, id + " needs branching beyond its root");
            System.out.println(id + " 32 seeds: joined layouts=" + layouts.size() + ", room counts=" + counts);
        }
    }

    @Test
    void plazaFurnitureUsesAvailableSlotsAndRotatesWithItsApproach() {
        var mappings = ConfigLoader.loadBundledStateMappings();
        var colors = ConfigLoader.loadBundledColors();
        String bench = "another_furniture:oak_bench";
        String path = "domum_ornamentum:cream_stone_bricks";
        String border = "domum_ornamentum:roan_stone_bricks";
        String brick = "domum_ornamentum:roan_bricks";
        for (String provider : List.of("vanilla", "another_furniture", "mcwfurnitures")) {
            boolean af = provider.equals("another_furniture");
            boolean modded = !provider.equals("vanilla");
            String stool = af ? "another_furniture:white_stool" : "mcwfurnitures:oak_stool_chair";
            String table = provider + ":oak_table";
            var tags = new BlockCatalog() {
                @Override public boolean available(String id) {
                    return VanillaMaterialTags.DEFAULT.available(id) || af && id.equals(bench)
                            || modded && Set.of(stool, table, path, border, brick).contains(id);
                }
                @Override public List<String> tagIds(String tag) {
                    if (af && tag.equals("another_furniture:benches")) return List.of(bench);
                    if (modded && tag.equals(af ? "another_furniture:stools" : "mcwfurnitures:stool_chair")) return List.of(stool);
                    if (modded && tag.equals(af ? "another_furniture:tables" : "mcwfurnitures:table")) return List.of(table);
                    return VanillaMaterialTags.DEFAULT.tagIds(tag);
                }
            };
            var runtime = new GenerationRuntime(tags, mappings, colors);
            var seen = new HashSet<String>();
            for (long seed = 0; seed < 8; seed++) {
                var base = context("meeting_point", seed);
                var facing = List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST).get((int) seed % 4);
                var input = new GenerationContext(base.blueprintId(), base.categoryId(), base.styleId(), seed,
                        base.origin(), facing, base.style());
                var assembly = HouseGenerator.assemble(input, LightEmissionResolver.NONE, runtime);
                var compiled = BlockIntentCompiler.compile(assembly.plan(), input);
                var palette = MaterialResolver.resolveStyle(input.style(), tags, seed,
                        BuildingBlueprintRegistry.configFor(input.blueprintId()).materialRoles());
                var ids = compiled.stream().map(w -> w.state().id()).collect(Collectors.toSet());
                assertTrue(ids.stream().allMatch(tags::available));
                if (modded) assertTrue(ids.containsAll(List.of(path, border, brick)), provider + " paving: " + ids);
                var world = compiled.stream().collect(Collectors.toMap(WorldIntent::pos, Function.identity()));
                for (RoomPlan room : assembly.ground().floor().rooms()) {
                    var rules = BuildingBlueprintRegistry.configFor(input.blueprintId()).roomRules(room.configRoomId());
                    boolean hasBench = rules.containsKey("garden_bench");
                    if (!hasBench && !rules.containsKey("garden_table")) continue;
                    String owner = hasBench ? "component.garden_bench" : "component.garden_table";
                    seen.add(owner);
                    var row = StreamSupport.stream(room.cells().spliterator(), false)
                            .sorted(java.util.Comparator.comparingInt(CellSet.Cell::x))
                            .map(c -> world.get(worldPos(input, c.x(), 1, c.z())))
                            .filter(w -> w != null && w.owner().equals(owner)).toList();
                    assertEquals(3, row.size(), provider + " " + owner);
                    for (int i = 0; i < row.size(); i++) {
                        var state = row.get(i).state();
                        var pos = row.get(i).pos();
                        String slot = hasBench ? "BENCH" : i == 1 ? "TABLE" : "STOOL";
                        assertTrue(palette.candidates(MaterialSlot.of(slot)).stream().anyMatch(b -> b.id().equals(state.id())),
                                provider + " " + slot + " not selected from the active tier: " + state);
                        assertTrue(clearAbove(world, new GridPos(pos.x() + facing.getStepX(), pos.y() - 1,
                                pos.z() + facing.getStepZ())), owner + " approach");
                        if (hasBench && af) {
                            assertEquals(bench, state.id());
                            assertEquals(facing.getSerializedName(), state.properties().get("facing"));
                            for (String key : List.of("horizontal_1", "horizontal_2")) {
                                assertEquals(List.of("left", "middle", "right").get(i), state.properties().get(key));
                            }
                            assertFalse(state.properties().containsKey("half") || state.properties().containsKey("shape"));
                        } else if (hasBench) {
                            assertEquals(facing.getOpposite().getSerializedName(), state.properties().get("facing"));
                        } else if (modded) {
                            assertEquals(i == 1 ? table : stool, state.id());
                            assertEquals(mappings.match(state.id()).keySet(), state.properties().keySet());
                            if (i == 1 && af) assertEquals(facing.getSerializedName(), state.properties().get("facing"));
                        }
                    }
                }
            }
            assertTrue(seen.containsAll(List.of("component.garden_bench", "component.garden_table")), provider);
        }
    }

    private static GridPos worldPos(GenerationContext input, int x, int y, int z) {
        return input.orientation().toWorld(input.origin(), new LocalPos(x, y, z + HouseBlockPlanner.FORWARD_OFFSET));
    }

    private static boolean clearAbove(Map<GridPos, WorldIntent> world, GridPos p) {
        return !world.containsKey(new GridPos(p.x(), p.y() + 1, p.z()))
                && !world.containsKey(new GridPos(p.x(), p.y() + 2, p.z()));
    }

    private static boolean isWater(WorldIntent intent) {
        return intent.state().id().equals("minecraft:water");
    }

    private static void assertCoreFurniture(BuildingConfig config,
            HouseGenerator.HouseAssembly assembly, String label) {
        int floors = assembly.plan().floors();
        ComponentWorld world = ComponentWorld.of(
                assembly.plan().localIntents(), assembly.ground().floor().floorY());
        for (var rule : config.requiredRooms()) {
            if (!rule.appliesTo(floors)) continue;
            for (int copy = 0; copy < rule.count(); copy++) {
                RoomPlan room = findRoom(assembly.ground().floor().rooms(), rule.id(), copy, label);
                assertCoreFurniture(config, room, 1, world, label);
            }
        }
        assembly.upper().ifPresent(upper -> {
            for (var rule : config.upperRequiredRooms()) {
                for (int copy = 0; copy < rule.count(); copy++) {
                    RoomPlan room = findRoom(upper.rooms().rooms(), "upper_" + rule.id(), copy, label);
                    assertCoreFurniture(config, room, 2, world, label);
                }
            }
            if (config.upperLiving() != null) {
                RoomPlan room = upper.rooms().rooms().stream().filter(candidate ->
                        candidate.configRoomId().equals(config.upperLiving().id())).findFirst().orElseThrow();
                assertCoreFurniture(config, room, 2, world, label);
            }
        });
    }

    private static RoomPlan findRoom(List<RoomPlan> rooms, String id, int copy, String label) {
        return rooms.stream().filter(room -> room.configRoomId().equals(id) && room.copyIndex() == copy)
                .findFirst().orElseThrow(() -> new AssertionError(label + " missing room " + id));
    }

    private static void assertCoreFurniture(BuildingConfig config, RoomPlan room, int storey,
            ComponentWorld world, String label) {
        for (String template : Set.of("bed_set", "dining_table_set", "sofa_set", "desk_set")) {
            var rule = ComponentRuleResolver.resolve(config, template, room.configRoomId(), room.copyIndex(), storey);
            if (!rule.enabled() || rule.chance() != 100) continue;
            boolean placed = world.values().stream().anyMatch(intent ->
                    intent.owner().equals("component." + template)
                            && !"minecraft:air".equals(intent.state().id())
                            && room.cells().contains(intent.pos().right(),
                            intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET));
            assertTrue(placed, label + " room=" + room.configRoomId()
                    + " lost configured furniture " + template);
        }
    }
}
