package com.buildgen.mixin;

import com.buildgen.worldgen.TerrainGrade;
import com.buildgen.worldgen.RoadSurfaceSlice;
import com.buildgen.worldgen.VillageTrial;
import com.buildgen.worldgen.PlainsVillages;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.blending.Blender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(NoiseChunk.class)
abstract class NoiseChunkMixin {
    @Unique private TerrainGrade buildgen$grade;

    // forChunk 可能早在 BIOMES 调用；列预测直接构造的 NoiseChunk 不绑定施工片。
    @Inject(method="forChunk",at=@At("RETURN"))
    private static void buildgen$attach(ChunkAccess chunk, RandomState random, DensityFunctions.BeardifierOrMarker beard,
            NoiseGeneratorSettings settings, Aquifer.FluidPicker picker, Blender blender, CallbackInfoReturnable<NoiseChunk> result) {
        if (VillageTrial.ENABLED) ((NoiseChunkMixin)(Object)result.getReturnValue()).buildgen$grade=VillageTrial.grade(random,chunk);
        if (PlainsVillages.ENABLED) ((NoiseChunkMixin)(Object)result.getReturnValue()).buildgen$grade=PlainsVillages.grade(chunk);
        if (chunk instanceof RoadSurfaceSlice.Holder h && h.buildgen$roadSurface()!=null) {
            var noise=(NoiseChunkMixin)(Object)result.getReturnValue();
            noise.buildgen$grade=PlainsVillages.combinedGrade(chunk,noise.buildgen$grade,h.buildgen$roadSurface());
        }
    }

    @ModifyArg(method="lambda$new$0",at=@At(value="INVOKE",target="Lnet/minecraft/world/level/levelgen/Aquifer;computeSubstance(Lnet/minecraft/world/level/levelgen/DensityFunction$FunctionContext;D)Lnet/minecraft/world/level/block/state/BlockState;"),index=1)
    private double buildgen$blend(DensityFunction.FunctionContext point,double density) {
        var grade=buildgen$grade;
        return grade==null ? density : grade.blend(point.blockX(),point.blockY(),point.blockZ(),density);
    }
}
