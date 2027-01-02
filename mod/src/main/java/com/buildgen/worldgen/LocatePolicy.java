package com.buildgen.worldgen;

import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import net.minecraft.commands.arguments.ResourceOrTagKeyArgument;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.Structure;

public final class LocatePolicy {
    private LocatePolicy() {}

    public static <T> T query(ResourceOrTagKeyArgument.Result<Structure> selection, boolean overworld,
            boolean vanillaDisabled, BooleanSupplier independentEnabled, int callerRings, IntSupplier configuredRings,
            BiFunction<Integer, Supplier<T>, T> measure, IntFunction<T> search) {
        // A tag with one member still requests the tag, not that structure's command policy.
        var key = selection.unwrap().left().orElse(null);
        if (vanillaDisabled && overworld && BuiltinStructures.VILLAGE_PLAINS.equals(key)) return null;
        if (!TrialRegistry.Keys.PLAINS.equals(key) || !independentEnabled.getAsBoolean()) return search.apply(callerRings);

        int rings = Math.min(callerRings, Math.clamp(configuredRings.getAsInt(), 0, 100));
        return measure.apply(rings, () -> search.apply(rings));
    }
}
