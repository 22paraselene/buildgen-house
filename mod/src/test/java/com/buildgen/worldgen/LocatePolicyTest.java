package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.fail;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.commands.arguments.ResourceOrTagKeyArgument;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.levelgen.structure.Structure;
import org.junit.jupiter.api.Test;

class LocatePolicyTest {
    @Test void planningBudgetIsScopedToOneCommand() {
        assertEquals(false,LocateMetrics.exhausted());
        LocateMetrics.measure(8,()->{
            assertEquals(false,LocateMetrics.exhausted());
            for (int i=0;i<16;i++) LocateMetrics.plan();
            assertEquals(true,LocateMetrics.exhausted());
            return null;
        });
        assertEquals(false,LocateMetrics.exhausted());
    }
    @Test void disabledVanillaPlainsSkipsSearchInTheOverworld() throws CommandSyntaxException {
        assertNull(LocatePolicy.query(selection("minecraft:village_plains"), true, true,
                () -> fail("independent world state checked"), 100, () -> fail("rings read"),
                (rings, query) -> fail("metrics invoked"), rings -> fail("search invoked")));
    }

    @Test void activeIndependentSearchClampsAndMeasuresTheActualRadiusOnce() throws CommandSyntaxException {
        assertMeasuredRadius(-1, 100, 0);
        assertMeasuredRadius(0, 100, 0);
        assertMeasuredRadius(8, 100, 8);
        assertMeasuredRadius(8, 3, 3);
        assertMeasuredRadius(200, 120, 100);
    }

    @Test void disabledScopeDoesNotIncludeTagsOtherDimensionsOrOtherStructures() throws CommandSyntaxException {
        assertPassThrough("#minecraft:village_plains", true, true);
        assertPassThrough("#buildgen:village_plains", true, true);
        assertPassThrough("#minecraft:village", true, true);
        assertPassThrough("minecraft:village_plains", false, true);
        assertPassThrough("minecraft:village_plains", true, false);
        assertPassThrough("minecraft:village_desert", true, true);
        assertPassThrough("othermod:village_plains", true, true);
    }

    @Test void inactiveIndependentSearchKeepsOriginalRadiusWithoutMeasuring() throws CommandSyntaxException {
        var calls = new ArrayList<Integer>();
        var result = new Object();
        assertSame(result, LocatePolicy.query(selection("buildgen:village_plains"), true, true,
                () -> false, 100, () -> fail("rings read"), (rings, query) -> fail("metrics invoked"),
                rings -> { calls.add(rings); return result; }));
        assertEquals(List.of(100), calls);
    }

    private static void assertMeasuredRadius(int configuredRings, int callerRings, int expectedRings)
            throws CommandSyntaxException {
        var measured = new ArrayList<Integer>();
        var searched = new ArrayList<Integer>();
        var result = new Object();
        assertSame(result, LocatePolicy.query(selection("buildgen:village_plains"), true, true,
                () -> true, callerRings, () -> configuredRings,
                (rings, query) -> { measured.add(rings); return query.get(); },
                rings -> { searched.add(rings); return result; }));
        assertEquals(List.of(expectedRings), measured);
        assertEquals(List.of(expectedRings), searched);
    }

    private static void assertPassThrough(String input, boolean overworld, boolean vanillaDisabled)
            throws CommandSyntaxException {
        var calls = new ArrayList<Integer>();
        var result = new Object();
        assertSame(result, LocatePolicy.query(selection(input), overworld, vanillaDisabled,
                () -> fail("independent world state checked"), 100, () -> fail("rings read"),
                (rings, query) -> fail("metrics invoked"), rings -> { calls.add(rings); return result; }));
        assertEquals(List.of(100), calls);
    }

    private static ResourceOrTagKeyArgument.Result<Structure> selection(String input) throws CommandSyntaxException {
        return ResourceOrTagKeyArgument.resourceOrTagKey(Registries.STRUCTURE).parse(new StringReader(input));
    }
}
