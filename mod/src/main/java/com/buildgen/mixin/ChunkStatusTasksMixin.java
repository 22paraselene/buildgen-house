package com.buildgen.mixin;

import com.buildgen.worldgen.VillageSurveyProbe;
import com.buildgen.worldgen.VillageTrial;
import com.buildgen.worldgen.PlainsVillages;
import java.util.concurrent.CompletableFuture;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatusTasks;
import net.minecraft.world.level.chunk.status.ChunkStep;
import net.minecraft.world.level.chunk.status.WorldGenContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ChunkStatusTasks.class)
abstract class ChunkStatusTasksMixin {
    @Inject(method={"generateBiomes","generateNoise"},at=@At("HEAD"))
    private static void buildgen$bind(WorldGenContext context,ChunkStep step,StaticCache2D<GenerationChunkHolder> cache,
            ChunkAccess chunk,CallbackInfoReturnable<CompletableFuture<ChunkAccess>> callback) {
        if (PlainsVillages.ENABLED) PlainsVillages.bind(context,cache,chunk);
    }

    @Inject(method="generateSurface",at=@At("HEAD"))
    private static void buildgen$surface(WorldGenContext context,ChunkStep step,StaticCache2D<GenerationChunkHolder> cache,
            ChunkAccess chunk,CallbackInfoReturnable<CompletableFuture<ChunkAccess>> callback) {
        if(PlainsVillages.ENABLED && PlainsVillages.ROAD_SURFACE) PlainsVillages.bindSurface(context,cache,chunk);
    }

    @Inject(method = "generateCarvers", at = @At("RETURN"))
    private static void buildgen$capture(WorldGenContext context, ChunkStep step,
            StaticCache2D<GenerationChunkHolder> cache, ChunkAccess chunk,
            CallbackInfoReturnable<CompletableFuture<ChunkAccess>> callback) {
        if (VillageSurveyProbe.ENABLED) VillageSurveyProbe.capture(context, chunk);
        if (VillageTrial.ENABLED) VillageTrial.afterCarvers(context,cache,chunk);
        if(PlainsVillages.ROAD_SURFACE && chunk instanceof com.buildgen.worldgen.RoadSurfaceSlice.Holder holder
                && holder.buildgen$roadSurface()!=null && chunk instanceof net.minecraft.world.level.chunk.ProtoChunk proto)
            holder.buildgen$roadSurface().protect(proto);
        if (PlainsVillages.ENABLED) PlainsVillages.afterCarvers(context,cache,chunk);
    }

    @Inject(method = "light", at = @At("HEAD"))
    private static void buildgen$compare(WorldGenContext context, ChunkStep step,
            StaticCache2D<GenerationChunkHolder> cache, ChunkAccess chunk,
            CallbackInfoReturnable<CompletableFuture<ChunkAccess>> callback) {
        if (VillageSurveyProbe.ENABLED) VillageSurveyProbe.compare(context, step, cache, chunk);
    }
}
