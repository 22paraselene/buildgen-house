package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.style.PlainsStyleProfile;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/**
 * End-to-end plan assertions for the T06 wall/eave contract: a wall top must
 * meet the roof underside, a wall must not punch through the roof, and a
 * planned window must not be covered by a roof block at the same height.
 */
class T06WallEaveTest {
    private static GenerationContext context(long seed) {
        return new GenerationContext("residential", "plains", seed,
                new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile());
    }

    private static long key(int x, int z) {
        return (((long) x) << 32) ^ (z & 0xFFFFFFFFL);
    }

    @Test
    void wallTopsNeverPunchThroughRoofAndWindowsStayOpen() {
        for (long seed : new long[] {3L, 12L}) {
            HousePlan plan = HouseGenerator.generate(context(seed));
            Map<Long, Integer> wallTop = new HashMap<>();
            Map<Long, Integer> roofLow = new HashMap<>();
            Map<Long, Set<Integer>> roofAt = new HashMap<>();
            for (BlockIntent intent : plan.localIntents()) {
                int x = intent.pos().right();
                int z = intent.pos().forward();
                long k = key(x, z);
                String owner = intent.owner();
                if (owner.equals("wall")) {
                    wallTop.merge(k, intent.pos().y(), Math::max);
                }
                if (owner.startsWith("roof") || owner.startsWith("roof.")) {
                    roofLow.merge(k, intent.pos().y(), Math::min);
                    roofAt.computeIfAbsent(k, key0 -> new HashSet<>())
                            .add(intent.pos().y());
                }
                if (owner.equals("component.windows")
                        && intent.state().id().contains("glass_pane")) {
                    Set<Integer> ys = roofAt.get(k);
                    assertFalse(ys != null && ys.contains(intent.pos().y()),
                            "seed " + seed + " window " + x + ","
                                    + intent.pos().y() + "," + z
                                    + " is covered by a roof block");
                }
            }
            for (Map.Entry<Long, Integer> entry : wallTop.entrySet()) {
                Integer low = roofLow.get(entry.getKey());
                if (low == null) {
                    continue;
                }
                assertTrue(low >= entry.getValue(), "seed " + seed + " wall top "
                        + entry.getValue() + " punches through roof at " + low);
                assertFalse(roofAt.getOrDefault(entry.getKey(), Set.of()).isEmpty(),
                        "seed " + seed + " wall column has no roof surface");
            }
            assertFalse(roofLow.isEmpty(),
                    "seed " + seed + " lower roof is missing entirely");
        }
    }
}
