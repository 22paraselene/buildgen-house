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
import com.buildgen.style.PlainsStyleProfile;
import com.buildgen.style.StylePack;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/**
 * Integration contract of the plains village pack: the 21 added buildings load
 * through the normal blueprint registry, generate and compile on the current
 * generator, and the side-yard component keeps its footprint clear.
 */
class VillagePackIntegrationTest {
    private static final Set<String> ORIGINAL_IDS = Set.of("house", "residence", "blacksmith");
    private static final Set<String> VILLAGE_IDS = new HashSet<>(List.of(
            "small_house", "manor",
            "armorer", "toolsmith", "weaponsmith", "mason", "fletcher", "cartographer",
            "butcher", "shepherd", "tannery", "fisher_cottage",
            "small_farm", "large_farm", "stable", "animal_pen",
            "meeting_point", "fountain", "garden", "library", "church"));
    private static final List<String> SIDE_YARD_IDS = List.of(
            "crop_plot", "crop_field", "paddock", "horse_stalls",
            "fish_pond", "bell_square", "stone_fountain", "flower_garden");
    private static final List<String> VILLAGE_CABINET_IDS =
            List.of("produce_rack", "dye_rack", "metal_rack");
    private static final List<String> VILLAGE_ROOM_STRUCTURES =
            List.of("stone_hall", "timber_bay");

    private static GenerationContext context(String buildingId, long seed) {
        BuildingConfig config = BuildingBlueprintRegistry.configFor(buildingId);
        return new GenerationContext(buildingId, config.category(), config.styleId(), seed,
                new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile());
    }

    private static boolean isYardOwner(String owner, String yardId) {
        String prefix = "component." + yardId;
        return owner.equals(prefix) || owner.startsWith(prefix + ".");
    }

    private static boolean isYardOwner(String owner) {
        for (String yardId : SIDE_YARD_IDS) {
            if (isYardOwner(owner, yardId)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isRoofFoliage(String owner) {
        return owner.startsWith("component.roof_foliage");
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
        for (String id : SIDE_YARD_IDS) {
            HouseComponent component = HouseComponents.find(id).orElseThrow(
                    () -> new AssertionError("side-yard component not registered: " + id));
            assertEquals(id, component.id());
            assertEquals(HouseComponent.Phase.AFTER_OPENINGS, component.phase(),
                    id + " stays in the ordinary opening pass");
            assertTrue(style.components().containsKey(id), "style component profile " + id);
            assertEquals(List.of(0, 0), List.of(style.component(id).originRow() == null ? -1
                    : style.component(id).originRow(), style.component(id).originColumn()), id);
        }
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
        assertTrue(content.lootTables().isEmpty());
        assertTrue(content.entityTags().isEmpty());
        assertTrue(content.furnitureTags().isEmpty());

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
                if (!Boolean.TRUE.equals(entry.getValue().required()) || HouseComponents.find(id).isPresent()) continue;
                assertNotNull(template, label + " missing required template " + id);
                assertEquals(ComponentProfile.TemplateKind.FURNITURE, template.kind());
                assertTrue(TemplatePlacements.supports(template.placement()),
                        label + " uses a registered furniture placement strategy");
                var work = template.tokens().entrySet().stream().filter(t -> t.getValue().required())
                        .findFirst().orElseThrow(() -> new AssertionError(label + " missing work token " + id));
                var ids = work.getValue().block().candidates().stream().flatMap(c -> c.ids().stream()).toList();
                assertTrue(compiled.stream().anyMatch(block -> block.owner().equals("component." + id)
                                && ids.contains(block.state().id()) && !block.state().id().equals("minecraft:air")),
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
    void everyVillageBuildingGeneratesCompilesAndKeepsItsSideYardSeparated() {
        StylePack style = ConfigLoader.loadBundledStylePack("plains");
        List<String> failures = new ArrayList<>();
        int generated = 0;
        int twoStorey = 0;
        int sideYards = 0;
        for (String id : new TreeSet<>(VILLAGE_IDS)) {
            BuildingConfig config = BuildingBlueprintRegistry.configFor(id);
            List<String> yardIds = SIDE_YARD_IDS.stream()
                    .filter(yardId -> config.components().containsKey(yardId))
                    .sorted(Comparator.naturalOrder())
                    .toList();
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
                assertEquals(plan.floors() == 2, assembly.upper().isPresent(), label);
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

                List<BlockIntent> intents = plan.localIntents();
                Map<Long, String> otherColumns = new HashMap<>();
                int otherMinX = Integer.MAX_VALUE;
                int otherMaxX = Integer.MIN_VALUE;
                int structuralMinX = Integer.MAX_VALUE;
                int structuralMaxX = Integer.MIN_VALUE;
                for (BlockIntent intent : intents) {
                    if ("minecraft:air".equals(intent.state().id()) || intent.onlyIfReplaceable()
                            || isYardOwner(intent.owner())) {
                        continue;
                    }
                    int x = intent.pos().right();
                    int z = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
                    otherColumns.put(CellSet.columnKey(x, z), intent.owner());
                    otherMinX = Math.min(otherMinX, x);
                    otherMaxX = Math.max(otherMaxX, x);
                    if (!isRoofFoliage(intent.owner())) {
                        structuralMinX = Math.min(structuralMinX, x);
                        structuralMaxX = Math.max(structuralMaxX, x);
                    }
                }
                int front = assembly.groundShell().structuralCells().bounds()
                        .orElseThrow().z0();
                for (String yardId : yardIds) {
                    int x0 = Integer.MAX_VALUE;
                    int x1 = Integer.MIN_VALUE;
                    int z0 = Integer.MAX_VALUE;
                    int z1 = Integer.MIN_VALUE;
                    for (BlockIntent intent : intents) {
                        if (!isYardOwner(intent.owner(), yardId)
                                || "minecraft:air".equals(intent.state().id())) {
                            continue;
                        }
                        int x = intent.pos().right();
                        int z = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
                        x0 = Math.min(x0, x);
                        x1 = Math.max(x1, x + 1);
                        z0 = Math.min(z0, z);
                        z1 = Math.max(z1, z + 1);
                    }
                    assertTrue(x0 < x1 && z0 < z1, id + " seed=" + seed
                            + " configured side yard " + yardId + " must be placed");
                    RectInt yard = new RectInt(x0, x1, z0, z1);
                    assertTrue(CellSet.of(yard).difference(HouseGenerator.SITE).isEmpty(),
                            id + " seed=" + seed + " yard " + yard + " leaves the planning site");
                    assertEquals(front, z0, id + " seed=" + seed + " yard " + yardId
                            + " must share the house front row");
                    for (int x = x0; x < x1; x++) {
                        for (int z = z0; z < z1; z++) {
                            assertFalse(otherColumns.containsKey(CellSet.columnKey(x, z)),
                                    id + " seed=" + seed + " yard " + yardId + " at " + yard
                                            + " overlaps " + otherColumns.get(CellSet.columnKey(x, z))
                                            + " at " + x + "," + z);
                        }
                    }
                    int gap = x0 > structuralMaxX ? x0 - structuralMaxX
                            : structuralMinX - (x1 - 1);
                    assertTrue(gap >= 2, id + " seed=" + seed + " yard " + yardId + " at " + yard
                            + " must leave at least one non-foliage column between itself and "
                            + "the other components; gap=" + gap);
                    sideYards++;
                }
            }
        }
        assertTrue(failures.isEmpty(), String.join("\n", failures));
        assertEquals(VILLAGE_IDS.size() * 16, generated);
        assertTrue(twoStorey > 0, "some village seeds still reach two storeys");
        assertTrue(sideYards > 0, "the side-yard contract must be exercised");
    }
}
