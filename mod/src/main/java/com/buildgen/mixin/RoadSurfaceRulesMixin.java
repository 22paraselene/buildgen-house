package com.buildgen.mixin;

import com.buildgen.worldgen.PlainsVillages;
import com.buildgen.worldgen.RoadSurfaceSlice;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.BlockColumn;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.SurfaceSystem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;

@Mixin(SurfaceSystem.class)
abstract class RoadSurfaceRulesMixin {
    // Eroded badlands add pillars after noise grading, before ordinary surface rules.
    @WrapOperation(method="buildSurface",at=@At(value="INVOKE",target="Lnet/minecraft/world/level/levelgen/SurfaceSystem;erodedBadlandsExtension(Lnet/minecraft/world/level/chunk/BlockColumn;IIILnet/minecraft/world/level/LevelHeightAccessor;)V"))
    private void buildgen$keepRoadOpen(SurfaceSystem self, BlockColumn column, int x, int z, int y,
            LevelHeightAccessor height, Operation<Void> original) {
        if (PlainsVillages.ROAD_SURFACE && height instanceof RoadSurfaceSlice.Holder holder) {
            var slice = holder.buildgen$roadSurface();
            if (slice != null && slice.occupies(x,z)) return;
        }
        original.call(self,column,x,z,y,height);
    }

    @WrapOperation(method="buildSurface",at=@At(value="INVOKE",target="Lnet/minecraft/world/level/levelgen/SurfaceRules$SurfaceRule;tryApply(III)Lnet/minecraft/world/level/block/state/BlockState;"))
    private BlockState buildgen$surface(@Coerce Object rule,int x,int y,int z,Operation<BlockState> original,
            @Local(argsOnly=true) ChunkAccess chunk) {
        if(PlainsVillages.ROAD_SURFACE && chunk instanceof RoadSurfaceSlice.Holder holder){
            var slice=holder.buildgen$roadSurface();
            if(slice!=null){var state=slice.at(x,y,z);if(state!=null)return state;}
        }
        return original.call(rule,x,y,z);
    }
}
