package com.buildgen.mixin;

import com.buildgen.worldgen.PlainsVillages;
import com.buildgen.worldgen.RoadSurfaceSlice;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LevelSimulatedReader;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.feature.configurations.TreeConfiguration;
import net.minecraft.world.level.levelgen.feature.foliageplacers.FoliagePlacer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(FoliagePlacer.class)
abstract class RoadLeavesMixin {
    // Resolve the provider first to preserve its RNG consumption. Only consult existing generation dependencies.
    @Inject(method="tryPlaceLeaf",at=@At(value="INVOKE",target="Lnet/minecraft/world/level/levelgen/feature/foliageplacers/FoliagePlacer$FoliageSetter;set(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)V"),cancellable=true)
    private static void buildgen$clearance(LevelSimulatedReader reader,FoliagePlacer.FoliageSetter setter,RandomSource random,
            TreeConfiguration config,BlockPos pos,CallbackInfoReturnable<Boolean> cir){
        if(!PlainsVillages.ROAD_SURFACE || !(reader instanceof WorldGenRegion region))return;
        var chunk=region.getChunk(pos.getX()>>4,pos.getZ()>>4,ChunkStatus.EMPTY,false);
        if(chunk instanceof RoadSurfaceSlice.Holder holder && holder.buildgen$roadHeadroom(pos))cir.setReturnValue(false);
    }
}
