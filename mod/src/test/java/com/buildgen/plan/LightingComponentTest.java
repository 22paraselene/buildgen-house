package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.style.PlainsStyleProfile;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class LightingComponentTest {
    private static HouseGenerator.HouseAssembly house(long seed) {
        return HouseGenerator.assemble(new GenerationContext(
                "residential", "plains", seed, new GridPos(0, 64, 0),
                Direction.NORTH, new PlainsStyleProfile()));
    }

    @Test
    void existingStructuresEmbedSingleGlowstoneBlocks() {
        int stairLights = 0;
        int postLights = 0;
        for (long seed = 0; seed < 10; seed++) {
            HouseGenerator.HouseAssembly assembly = house(seed);
            for (BlockIntent intent : assembly.plan().localIntents()) {
                if (!"minecraft:glowstone".equals(intent.state().id())) {
                    continue;
                }
                if (intent.owner().equals("component.stair_rooms")) {
                    stairLights++;
                    assertTrue(intent.pos().y() >= 1 && intent.pos().y() <= 4,
                            "spiral stair glowstone must stay inside the storey");
                } else if (intent.owner().equals("component.support_posts")) {
                    postLights++;
                    assertTrue(intent.pos().y() >= 1 && intent.pos().y() <= 4,
                            "support post glowstone must stay inside the storey");
                }
            }
        }
        assertTrue(stairLights > 0, "sample houses need spiral stair glowstone");
        assertTrue(postLights > 0, "sample houses need support post glowstone");
    }

    @Test
    void exteriorWallLightsAreFenceAndHangingLanternPairs() {
        int fences = 0;
        int lanterns = 0;
        boolean cornerAdjacent = false;
        for (long seed = 0; seed < 10; seed++) {
            HouseGenerator.HouseAssembly assembly = house(seed);
            Map<LocalPos, BlockIntent> byPosition = new HashMap<>();
            for (BlockIntent intent : assembly.plan().localIntents()) {
                byPosition.put(intent.pos(), intent);
            }
            for (BlockIntent intent : byPosition.values()) {
                if (!intent.owner().equals("component.exterior_wall_light")) {
                    continue;
                }
                if (intent.state().id().equals("minecraft:lantern")) {
                    lanterns++;
                    assertEquals("true", intent.state().property("hanging").orElse(""),
                            "exterior wall lantern must be authored hanging=true");
                    BlockIntent fence = byPosition.get(new LocalPos(
                            intent.pos().right(), intent.pos().y() + 1,
                            intent.pos().forward()));
                    assertNotNull(fence, "lantern needs a fence bracket above it");
                    assertEquals("component.exterior_wall_light", fence.owner());
                    assertTrue(fence.state().id().endsWith("_fence"),
                            "bracket above the lantern must be a fence");
                } else if (intent.state().id().endsWith("_fence")) {
                    fences++;
                    assertNotNull(byPosition.get(new LocalPos(
                            intent.pos().right(), intent.pos().y() - 1,
                            intent.pos().forward())),
                            "fence bracket needs a hanging lantern below it");
                    for (Direction side : Direction.Plane.HORIZONTAL) {
                        BlockIntent neighbor = byPosition.get(new LocalPos(
                                intent.pos().right() + side.getStepX(),
                                intent.pos().y() - 1,
                                intent.pos().forward() + side.getStepZ()));
                        if (neighbor != null && neighbor.owner().startsWith("corner.post")) {
                            cornerAdjacent = true;
                        }
                    }
                }
            }
        }
        assertEquals(fences, lanterns, "every bracket has one lantern");
        assertTrue(lanterns > 0, "sample houses need exterior wall lights");
        assertTrue(cornerAdjacent,
                "corner-post outer faces should be used before ordinary walls");
    }

    @Test
    void terraceLanternsSitOnExistingRailingTops() {
        int lanterns = 0;
        for (long seed = 0; seed < 10; seed++) {
            HouseGenerator.HouseAssembly assembly = house(seed);
            Map<LocalPos, BlockIntent> byPosition = new HashMap<>();
            for (BlockIntent intent : assembly.plan().localIntents()) {
                byPosition.put(intent.pos(), intent);
            }
            for (BlockIntent intent : byPosition.values()) {
                if (!intent.owner().equals("component.terrace_railing_light")) {
                    continue;
                }
                lanterns++;
                assertEquals("minecraft:lantern", intent.state().id());
                assertEquals("false", intent.state().property("hanging").orElse(""),
                        "terrace railing lantern must stand upright");
                BlockIntent rail = byPosition.get(new LocalPos(
                        intent.pos().right(), intent.pos().y() - 1,
                        intent.pos().forward()));
                assertNotNull(rail, "terrace lantern must sit on a railing fence");
                assertEquals("roof.terrace.railing", rail.owner());
                assertFalse(intent.state().property("hanging").orElse("").equals("true"));
            }
        }
        assertTrue(lanterns > 0, "sample houses need terrace railing lanterns");
    }

    @Test
    void candleSupplementsUseLitStatesAndKeepTheirStoneSupports() {
        for (String building : List.of("church", "library")) {
            var config = BuildingBlueprintRegistry.configFor(building);
            long seed = building.equals("church") ? 5L : 0L;
            var context = new GenerationContext(config.id(), config.category(), config.styleId(), seed,
                    new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile());
            var assembly = HouseGenerator.assemble(context, LightingComponentTest::emission);
            int floorY = assembly.ground().floor().floorY();
            ComponentWorld world = ComponentWorld.of(assembly.plan().localIntents(), floorY);
            LightField field = LightField.of(world.values(), floorY, LightingComponentTest::emission);
            List<BlockIntent> candles = world.values().stream().filter(intent ->
                    intent.owner().equals("component.candle_light")
                            && intent.state().id().equals("minecraft:candle")).toList();
            assertFalse(candles.isEmpty(), building + " needs at least one supplement in its dark sample");
            for (BlockIntent candle : candles) {
                assertEquals("true", candle.state().property("lit").orElse(""));
                assertTrue(emission(candle.state()) > 0);
                LocalPos p = candle.pos();
                BlockIntent support = world.get(new LocalPos(p.right(), p.y() - 1, p.forward()));
                assertNotNull(support, "candle support");
                assertEquals("component.candle_light", support.owner());
                assertTrue(support.state().id().endsWith("_wall"));
                int x = p.right(), y = p.y() + floorY, z = p.forward() - HouseBlockPlanner.FORWARD_OFFSET;
                assertTrue(field.brightnessAt(x, y + 1, z) > 0,
                        "the lit candle must illuminate an adjacent open cell");
            }
        }
    }

    private static int emission(BlockSpec state) {
        if (state.id().equals("minecraft:candle")) {
            if (!state.property("lit").orElse("false").equals("true")) return 0;
            return 3 * Integer.parseInt(state.property("candles").orElse("1"));
        }
        if (state.id().equals("minecraft:lantern") || state.id().equals("minecraft:glowstone")) {
            return 15;
        }
        return 0;
    }
}
