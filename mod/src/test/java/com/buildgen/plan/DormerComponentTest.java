package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.style.PlainsStyleProfile;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** The default house carries a dormer written entirely by the style-pack table. */
class DormerComponentTest {
    @Test
    void defaultHouseWritesDormerBlocksFromTheLayerTable() {
        boolean found = false;
        for (long seed : new long[] {0L, 3L, 4L, 12L, 29L}) {
            HousePlan plan = HouseGenerator.generate(new GenerationContext(
                    "residential", "plains", seed, new GridPos(0, 64, 0),
                    Direction.NORTH, new PlainsStyleProfile()));
            List<BlockIntent> dormer = plan.localIntents().stream()
                    .filter(intent -> intent.owner().equals("component.dormer"))
                    .toList();
            if (dormer.isEmpty()) {
                continue;
            }
            found = true;
            Set<String> blocks = dormer.stream()
                    .map(intent -> intent.state().id())
                    .collect(Collectors.toSet());
            assertTrue(blocks.contains("minecraft:oak_planks"), "dormer wall: " + blocks);
            assertTrue(blocks.contains("minecraft:glass_pane"), "dormer window: " + blocks);
            assertTrue(blocks.contains("minecraft:dark_oak_stairs"), "dormer roof: " + blocks);
            assertTrue(blocks.contains("minecraft:dark_oak_slab"), "dormer ridge: " + blocks);
            assertNotNull(plan);
            assertFalse(dormer.isEmpty());
        }
        assertTrue(found, "at least one default seed must place a dormer");
    }
}
