package com.buildgen.mixin;

import com.buildgen.worldgen.VanillaPlains;
import com.buildgen.worldgen.LocateMetrics;
import net.minecraft.world.level.levelgen.structure.StructureCheckResult;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureCheck;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(StructureCheck.class)
abstract class VanillaPlainsLocateMixin {
    @Shadow @Final private ResourceKey<Level> dimension;
    @Shadow @Final private RegistryAccess registryAccess;

    @Inject(method="checkStart",at=@At("HEAD"))
    private void buildgen$countCandidate(CallbackInfoReturnable<StructureCheckResult> callback) {
        LocateMetrics.candidate();
    }

    @Inject(method="tryLoadFromStorage",at=@At("HEAD"))
    private void buildgen$beginScan(CallbackInfoReturnable<StructureCheckResult> callback) {
        LocateMetrics.storage(true);
    }

    @Inject(method="tryLoadFromStorage",at=@At("RETURN"))
    private void buildgen$endScan(CallbackInfoReturnable<StructureCheckResult> callback) {
        LocateMetrics.storage(false);
    }

    // Presence checks use cached and saved starts before predicting new starts.
    @Inject(method = "canCreateStructure", at = @At("HEAD"), cancellable = true)
    private void buildgen$skipVanillaPlainsPrediction(ChunkPos pos, Structure structure,
            CallbackInfoReturnable<Boolean> callback) {
        if (VanillaPlains.DISABLED && dimension == Level.OVERWORLD && VanillaPlains.suppresses(true,
                registryAccess.registryOrThrow(Registries.STRUCTURE).wrapAsHolder(structure))) {
            callback.setReturnValue(false);
        }
    }
}
