package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.Structure;
import org.junit.jupiter.api.Test;

class VanillaPlainsTest {
    @Test void disabledSwitchSuppressesOnlyTheExactVanillaPlainsKeyInTheOverworld() {
        var structures = OverworldFixture.VANILLA.lookupOrThrow(Registries.STRUCTURE);
        var plains = structures.getOrThrow(BuiltinStructures.VILLAGE_PLAINS);
        assertFalse(VanillaPlains.suppresses(false, true, plains));
        assertTrue(VanillaPlains.suppresses(true, true, plains));
        assertFalse(VanillaPlains.suppresses(true, false, plains));

        for (var key : List.of(BuiltinStructures.VILLAGE_DESERT, BuiltinStructures.VILLAGE_SAVANNA,
                BuiltinStructures.VILLAGE_SNOWY, BuiltinStructures.VILLAGE_TAIGA)) {
            assertFalse(VanillaPlains.suppresses(true, true, structures.getOrThrow(key)));
        }

        for (var id : List.of("buildgen:village_plains", "othermod:village_plains")) {
            ResourceKey<Structure> key = ResourceKey.create(Registries.STRUCTURE, ResourceLocation.parse(id));
            var other = Holder.Reference.createStandAlone(structures, key);
            assertFalse(VanillaPlains.suppresses(true, true, other));
        }
        assertFalse(VanillaPlains.suppresses(true, true, Holder.direct(plains.value())));
    }
}
