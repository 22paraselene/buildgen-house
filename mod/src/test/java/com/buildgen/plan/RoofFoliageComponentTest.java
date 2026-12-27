package com.buildgen.plan;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigException;
import com.buildgen.config.ConfigLoader;
import com.buildgen.config.RoofFoliageProfile;
import com.buildgen.style.PlainsStyleProfile;
import com.buildgen.style.StylePack;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RoofFoliageComponentTest {
    @Test
    void bundledDecorationLoadsAndHouseStaysUnchanged() {
        StylePack style = ConfigLoader.loadBundledStylePack("plains");
        RoofFoliageProfile profile = style.decoration(RoofFoliageComponent.ID);
        assertEquals(32, profile.coverage().density());
        assertEquals(12, profile.accents().chance());
        assertEquals(1.4, profile.coverage().junctionWeight());
        assertTrue(profile.drape().enabled());
        assertTrue(profile.surfaces().lowerRoof());
        assertTrue(profile.surfaces().annex());
        assertEquals(Set.of("oak", "dark_oak", "spruce", "birch"),
                profile.woodLeaves().keySet());
        assertTrue(ConfigLoader.loadBundledBuilding("residence").components()
                .get(RoofFoliageComponent.ID).enabled());
        assertTrue(ConfigLoader.loadBundledBuilding("blacksmith").components()
                .get(RoofFoliageComponent.ID).enabled());
    }

    @Test
    void invalidDensityAndMissingAccentBlocksAreRejected() {
        assertThrows(ConfigException.class, () -> ConfigLoader.parseRoofFoliageProfile("""
                {"id":"roof_foliage","woodLeaves":{"oak":{"id":"minecraft:oak_leaves"}},
                 "coverage":{"density":101}}
                """));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseRoofFoliageProfile("""
                {"id":"roof_foliage","woodLeaves":{"oak":{"id":"minecraft:oak_leaves"}},
                 "accents":{"chance":10}}
                """));
    }

    @Test
    void realBlacksmithKeepsPersistentWoodLeavesAndAvoidsProtectedColumns() {
        long seed = 807585856437291683L;
        BuildingConfig config = ConfigLoader.loadBundledBuilding("blacksmith");
        HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(new GenerationContext(
                "blacksmith", config.category(), config.styleId(), seed,
                new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile()));
        List<BlockIntent> foliage = assembly.plan().localIntents().stream()
                .filter(intent -> intent.owner().startsWith("component.roof_foliage."))
                .toList();

        assertFalse(foliage.isEmpty(), "enabled residence/blacksmith decoration must generate");
        assertEquals(2, assembly.plan().floors(), "the previous exact-seed 2F fix must survive");
        assertTrue(foliage.stream().anyMatch(intent ->
                intent.state().id().equals("minecraft:dark_oak_leaves")),
                "roof=dark_oak selects dark oak leaves");
        Set<String> allowed = Set.of("minecraft:dark_oak_leaves", "minecraft:azalea_leaves",
                "minecraft:flowering_azalea_leaves");
        for (BlockIntent intent : foliage) {
            assertTrue(allowed.contains(intent.state().id()), intent.state().id());
            assertEquals("true", intent.state().property("persistent").orElse(""));
        }
        assertConnectedInOrder(foliage);
        assertFoliageOnRoof(assembly, "component.shack.roof");
        assertResidenceLowerRoofFoliage();
        assertFoliageAvoidsAirClearedFlueColumns();

        List<BlockIntent> protectedIntents = assembly.plan().localIntents().stream()
                .filter(intent -> !intent.owner().startsWith("component.roof_foliage."))
                .filter(intent -> intent.owner().startsWith("door.")
                        || intent.owner().startsWith("component.windows")
                        || intent.owner().startsWith("component.chimney")
                        || intent.owner().startsWith("component.dormer")
                        || intent.owner().startsWith("component.exterior_wall_light")
                        || intent.owner().startsWith("component.terrace_railing_light")
                        || intent.owner().startsWith("component.wall_light"))
                .toList();
        for (BlockIntent leaf : foliage) {
            for (BlockIntent other : protectedIntents) {
                int dx = Math.abs(leaf.pos().right() - other.pos().right());
                int dz = Math.abs(leaf.pos().forward() - other.pos().forward());
                assertTrue(Math.max(dx, dz) > 1,
                        "foliage must keep one column clear of " + other.owner());
            }
        }
        assertTrue(assembly.plan().localIntents().stream()
                .anyMatch(intent -> intent.owner().startsWith("component.chimney")));
        assertTrue(assembly.plan().localIntents().stream()
                .anyMatch(intent -> intent.owner().startsWith("component.shack.structure")));
        assertFalse(ConfigLoader.loadBundledBuilding("house").components()
                .containsKey(RoofFoliageComponent.ID));
    }

    private static void assertConnectedInOrder(List<BlockIntent> foliage) {
        Set<LocalPos> placed = new HashSet<>();
        for (BlockIntent intent : foliage) {
            if (intent.owner().endsWith(".drape_step")) {
                boolean stepped = false;
                for (Direction direction : Direction.Plane.HORIZONTAL) {
                    LocalPos parent = new LocalPos(
                            intent.pos().right() + direction.getStepX(), intent.pos().y() + 1,
                            intent.pos().forward() + direction.getStepZ());
                    stepped |= placed.contains(parent);
                }
                assertTrue(stepped, "step leaf must connect to its higher canopy parent");
            } else if (intent.owner().endsWith(".drape")) {
                boolean connected = false;
                for (Direction direction : Direction.values()) {
                    LocalPos next = new LocalPos(
                            intent.pos().right() + direction.getStepX(),
                            intent.pos().y() + direction.getStepY(),
                            intent.pos().forward() + direction.getStepZ());
                    connected |= placed.contains(next);
                }
                assertTrue(connected, "final drape must remain connected after collision filtering");
            }
            placed.add(intent.pos());
        }
    }

    private static void assertFoliageOnRoof(
            HouseGenerator.HouseAssembly assembly, String roofOwner) {
        assertTrue(hasFoliageOnRoof(assembly, roofOwner),
                "foliage must cover actual " + roofOwner + " columns");
    }

    private static boolean hasFoliageOnRoof(
            HouseGenerator.HouseAssembly assembly, String roofOwner) {
        Map<String, Integer> roofHeights = new HashMap<>();
        for (BlockIntent intent : assembly.plan().localIntents()) {
            if (!intent.owner().equals(roofOwner)) {
                continue;
            }
            String column = intent.pos().right() + "," + intent.pos().forward();
            roofHeights.merge(column, intent.pos().y(), Math::max);
        }
        if (roofHeights.isEmpty()) {
            return false;
        }
        return assembly.plan().localIntents().stream()
                .filter(intent -> intent.owner().equals("component.roof_foliage.canopy"))
                .anyMatch(intent -> {
                    Integer roofY = roofHeights.get(
                            intent.pos().right() + "," + intent.pos().forward());
                    return roofY != null && intent.pos().y() == roofY + 1;
                });
    }

    /** AIR cleared by the smelting flue is a finished hole: no foliage may use that column. */
    private static void assertFoliageAvoidsAirClearedFlueColumns() {
        BuildingConfig config = ConfigLoader.loadBundledBuilding("blacksmith");
        for (long seed : new long[]{0, 3, 4}) {
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(new GenerationContext(
                    "blacksmith", config.category(), config.styleId(), seed,
                    new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile()));
            Map<String, Set<Integer>> cleared = new HashMap<>();
            for (BlockIntent intent : assembly.plan().localIntents()) {
                if (intent.owner().equals(ShackComponent.FURNITURE_OWNER + "smelting_furnace")
                        && intent.state().equals(BlockSpec.AIR)) {
                    cleared.computeIfAbsent(intent.pos().right() + ","
                            + (intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET),
                            key -> new HashSet<>()).add(intent.pos().y());
                }
            }
            assertFalse(cleared.isEmpty(), "seed " + seed + " smelting flue AIR is planned");
            boolean anyFoliage = false;
            for (BlockIntent intent : assembly.plan().localIntents()) {
                if (!intent.owner().startsWith("component.roof_foliage.")) continue;
                anyFoliage = true;
                String column = intent.pos().right() + ","
                        + (intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET);
                Set<Integer> airRows = cleared.getOrDefault(column, Set.of());
                // A leaf directly inside the hole or on the next row above it would cap the flue;
                // higher roof layers in the same column are a different, intact roof surface.
                assertFalse(airRows.contains(intent.pos().y()) || airRows.contains(intent.pos().y() - 1),
                        "seed " + seed + " foliage must not cover an AIR-cleared flue cell at "
                                + column + ", y=" + intent.pos().y());
            }
            assertTrue(anyFoliage, "seed " + seed + " still carries roof foliage");
        }
    }

    private static void assertResidenceLowerRoofFoliage() {
        BuildingConfig config = ConfigLoader.loadBundledBuilding("residence");
        for (long seed = 0; seed < 30; seed++) {
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(new GenerationContext(
                    "residence", config.category(), config.styleId(), seed,
                    new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile()));
            if (assembly.plan().floors() != 2) {
                continue;
            }
            if (hasFoliageOnRoof(assembly, "roof.lower")) {
                return;
            }
        }
        fail("residence needs a two-floor sample with a visible lower roof");
    }
}
