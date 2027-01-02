package com.buildgen.mixin;

import com.buildgen.worldgen.PlainsVillages;
import java.util.concurrent.CompletableFuture;
import net.minecraft.server.level.ChunkGenerationTask;
import net.minecraft.server.level.GeneratingChunkMap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ChunkGenerationTask.class)
abstract class RoadGenerationTaskMixin {
    @Shadow @Final private GeneratingChunkMap chunkMap;
    @Shadow @Final private ChunkPos pos;
    @Shadow @Final private net.minecraft.util.StaticCache2D<net.minecraft.server.level.GenerationChunkHolder> cache;
    @Shadow @Final public ChunkStatus targetStatus;
    @Shadow private ChunkStatus scheduledStatus;
    @Shadow private boolean needsGeneration;
    @Shadow private volatile boolean markedForCancellation;
    @Shadow private int getRadiusForLayer(ChunkStatus status,boolean generating){throw new AssertionError();}

    // Returning a dependency here lets ChunkMap resubmit to its own mailbox; never run vanilla work on the road worker.
    @Inject(method="waitForScheduledLayer",at=@At("RETURN"),cancellable=true)
    private void buildgen$beforeBiomes(CallbackInfoReturnable<CompletableFuture<?>> cir){
        if(!PlainsVillages.ENABLED || !needsGeneration || markedForCancellation || cir.getReturnValue()!=null
                || !(chunkMap instanceof RoadChunkMapAccessor map))return;
        if(scheduledStatus==ChunkStatus.SURFACE && targetStatus.isOrAfter(ChunkStatus.CARVERS)){
            var wait=PlainsVillages.awaitBuildings(map.buildgen$context(),cache,pos,getRadiusForLayer(ChunkStatus.CARVERS,true));
            if(wait!=null)cir.setReturnValue(wait);
            return;
        }
        if(!PlainsVillages.ROAD_SURFACE || scheduledStatus!=ChunkStatus.STRUCTURE_REFERENCES || !targetStatus.isOrAfter(ChunkStatus.BIOMES))return;
        var dependency=PlainsVillages.roadDependency(map.buildgen$roadLevel(),pos,getRadiusForLayer(ChunkStatus.BIOMES,true));
        if(dependency!=null)cir.setReturnValue(dependency);
    }
}
