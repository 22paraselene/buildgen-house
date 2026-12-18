package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.style.PlainsStyleProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class LightFieldTest {
    private static final int FLOOR_Y = 64;
    private static final LightEmissionResolver RESOLVER = spec ->
            spec.id().endsWith("glowstone") || spec.id().endsWith("lantern")
                    || spec.id().endsWith("campfire") ? 15 : 0;

    private static BlockIntent intent(int x, int y, int z, BlockSpec state) {
        return new BlockIntent(new LocalPos(x, y - FLOOR_Y,
                z + HouseBlockPlanner.FORWARD_OFFSET), state, "test", 0);
    }

    private static List<BlockIntent> closedRoom(BlockSpec source) {
        List<BlockIntent> intents = new ArrayList<>();
        BlockSpec stone = BlockSpec.of("minecraft:stone");
        for (int x = 0; x <= 4; x++) {
            for (int z = 0; z <= 4; z++) {
                intents.add(intent(x, 64, z, stone));
                intents.add(intent(x, 68, z, stone));
            }
        }
        for (int y = 65; y <= 67; y++) {
            for (int x = 0; x <= 4; x++) {
                intents.add(intent(x, y, 0, stone));
                intents.add(intent(x, y, 4, stone));
            }
            for (int z = 0; z <= 4; z++) {
                intents.add(intent(0, y, z, stone));
                intents.add(intent(4, y, z, stone));
            }
        }
        if (source != null) {
            intents.add(intent(2, 66, 2, source));
        }
        return intents;
    }

    @Test
    void wallsSeparateRegionsAndBlockLightInfluence() {
        LightField field = LightField.of(
                closedRoom(BlockSpec.of("minecraft:glowstone")), FLOOR_Y, RESOLVER);
        int inside = field.regionAt(2, 66, 1);
        int outside = field.regionAt(-1, 66, 2);
        assertTrue(inside >= 0);
        assertNotEquals(inside, outside, "the wall must isolate the outside air");
        assertEquals(1, field.distanceAt(2, 66, 1),
                "the air cell next to the light source has distance one");
        assertEquals(LightField.UNSOURCED, field.distanceAt(-1, 66, 2),
                "light must not cross the wall boundary");
    }

    @Test
    void addingASourceOnlyChangesItsReachableRegion() {
        LightField field = LightField.of(
                closedRoom(null), FLOOR_Y, RESOLVER);
        assertEquals(LightField.UNSOURCED, field.distanceAt(2, 66, 2));
        int region = field.regionAt(2, 66, 2);
        assertTrue(region >= 0);
        field.addSource(3, 66, 3);
        field.addSource(1, 66, 1);
        assertEquals(0, field.distanceAt(1, 66, 1));
        assertEquals(0, field.distanceAt(3, 66, 3));
        assertEquals(2, field.distanceAt(2, 66, 2));
        assertEquals(LightField.UNSOURCED, field.distanceAt(-1, 66, 2),
                "an added source must stay inside its own connected region");
    }

    @Test
    void brightnessUsesActualStrengthForLanternsTorchesCandlesCampfiresAndTableLamps() {
        Map<String, Integer> emissions = Map.of(
                "minecraft:lantern", 15,
                "minecraft:torch", 14,
                "minecraft:candle", 3,
                "minecraft:campfire", 15,
                "another_furniture:white_lamp", 15);
        LightEmissionResolver resolver = spec -> {
            if (spec.id().endsWith("_lamp")) {
                boolean lit = "true".equals(spec.properties().get("lit"));
                return lit ? emissions.get("another_furniture:white_lamp") : 0;
            }
            return emissions.getOrDefault(spec.id(), 0);
        };
        for (String id : List.of("minecraft:lantern", "minecraft:torch",
                "minecraft:candle", "minecraft:campfire")) {
            BlockSpec source = BlockSpec.of(id);
            LightField field = LightField.of(closedRoom(source), FLOOR_Y, resolver);
            assertEquals(emissions.get(id) - 1, field.brightnessAt(2, 66, 1),
                    id + " must seed the adjacent open cell from its actual emission");
        }
        Map<String, String> lit = Map.of("lit", "true");
        LightField lamp = LightField.of(closedRoom(
                BlockSpec.with("another_furniture:white_lamp", lit)), FLOOR_Y, resolver);
        assertEquals(14, lamp.brightnessAt(2, 66, 1), "lit AF table lamp emits light");
        LightField unlit = LightField.of(closedRoom(
                BlockSpec.with("another_furniture:white_lamp", Map.of("lit", "false"))),
                FLOOR_Y, resolver);
        assertEquals(0, unlit.brightnessAt(2, 66, 1), "unlit lamp is not a light source");
    }

    @Test
    void brightnessDecaysWithDistanceAndIncrementalEmittersUseTheirOwnStrength() {
        LightField field = LightField.of(
                closedRoom(BlockSpec.of("minecraft:glowstone")), FLOOR_Y, RESOLVER);
        assertEquals(14, field.brightnessAt(2, 66, 1));
        assertEquals(13, field.brightnessAt(1, 66, 1));
        assertEquals(14, field.brightnessAt(1, 66, 2),
                "every open face of the emitting block starts one below its emission");
        assertEquals(-1, field.brightnessAt(2, 66, 2), "source block itself is not open");

        LightField added = LightField.of(closedRoom(null), FLOOR_Y, RESOLVER);
        assertEquals(0, added.brightnessAt(1, 66, 1));
        added.addSource(1, 66, 1, 3);
        assertEquals(3, added.brightnessAt(1, 66, 1),
                "open added emitter carries its full requested level");
        assertEquals(2, added.brightnessAt(2, 66, 1));
        assertEquals(1, added.brightnessAt(2, 66, 2));
    }

    @Test
    void generatedHouseSuppliesExistingLightSourcesToTheField() {
        int[] queried = {0};
        LightEmissionResolver counting = spec -> {
            queried[0]++;
            return RESOLVER.emission(spec);
        };
        for (long seed = 0; seed < 4; seed++) {
            HouseGenerator.assemble(new GenerationContext(
                    "residential", "plains", seed, new GridPos(0, 64, 0),
                    Direction.NORTH, new PlainsStyleProfile()), counting);
        }
        assertTrue(queried[0] > 0,
                "the production resolver path must query block emissions");
    }
}
