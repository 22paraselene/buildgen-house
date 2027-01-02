package com.buildgen.worldgen;

import net.minecraft.core.Holder;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.Structure;

public final class VanillaPlains {
    public static final boolean DISABLED = Boolean.getBoolean("buildgen.disableVanillaPlains");

    private VanillaPlains() {}

    public static boolean suppresses(boolean overworld, Holder<Structure> structure) {
        return suppresses(DISABLED, overworld, structure);
    }

    static boolean suppresses(boolean disabled, boolean overworld, Holder<Structure> structure) {
        return disabled && overworld && structure.is(BuiltinStructures.VILLAGE_PLAINS);
    }
}
