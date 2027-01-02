package com.buildgen.mixin;

import com.buildgen.worldgen.VillageOreGuard;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.feature.OreFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(OreFeature.class)
abstract class OreFeatureMixin {
    @WrapOperation(method = "doPlace", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/world/level/chunk/LevelChunkSection;setBlockState(IIILnet/minecraft/world/level/block/state/BlockState;Z)Lnet/minecraft/world/level/block/state/BlockState;"))
    private BlockState buildgen$preserveVillageBlock(LevelChunkSection section,int x,int y,int z,BlockState target,
            boolean acquire,Operation<BlockState> original,@Local(argsOnly = true) WorldGenLevel level,
            @Local BlockPos.MutableBlockPos pos,@Local BlockState before) {
        // The ore rule and RNG already ran; retain vanilla's loop and result bookkeeping.
        return VillageOreGuard.blocksOre(level,pos,section,before) ? before : original.call(section,x,y,z,target,acquire);
    }
}
