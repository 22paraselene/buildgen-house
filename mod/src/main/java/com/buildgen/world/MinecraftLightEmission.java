package com.buildgen.world;

import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.LightEmissionResolver;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * World-side light emission lookup for planning. The cache is keyed by the
 * complete BlockSpec (including properties), so candle counts/lit and campfire
 * state are respected without hardcoding block ids in the planner.
 */
public final class MinecraftLightEmission {
    private static final Map<BlockSpec, Integer> CACHE = new ConcurrentHashMap<>();
    public static final LightEmissionResolver RESOLVER =
            spec -> CACHE.computeIfAbsent(spec, MinecraftLightEmission::resolve);

    private MinecraftLightEmission() {
    }

    private static int resolve(BlockSpec spec) {
        return HousePlacer.toBlockState(spec).getLightEmission();
    }
}
