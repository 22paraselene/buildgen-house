package com.buildgen.style;

import com.buildgen.config.ConfigLoader;
import com.buildgen.config.MaterialConfig;

/**
 * The default prototype style, loaded from the bundled material config. Every
 * slot is pinned to a vanilla block, so the sample houses stay byte-identical
 * across seeds and versions. It is a prototype, not a biome style: future biome
 * packages select their own blocks through tags and this profile is excluded
 * from that selection.
 */
public final class PlainsStyleProfile implements StyleProfile {
    public static final String ID = "plains";

    private static final MaterialConfig CONFIG = ConfigLoader.loadBundledMaterial(ID);
    private static final MaterialRules MATERIALS = CONFIG.rules();

    @Override
    public String id() {
        return ID;
    }

    @Override
    public boolean prototype() {
        return CONFIG.prototype();
    }

    @Override
    public MaterialRules materials() {
        return MATERIALS;
    }
}