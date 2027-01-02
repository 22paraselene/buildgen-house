package com.buildgen.mixin;

import com.buildgen.worldgen.PlainsVillages;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(ConfiguredFeature.class)
abstract class PlotFeatureScopeMixin {
    @WrapMethod(method="place")
    private boolean buildgen$feature(WorldGenLevel level,ChunkGenerator generator,RandomSource random,BlockPos origin,
                                     Operation<Boolean> original){
        if(!PlainsVillages.ENABLED || !(level instanceof WorldGenRegion region)
                || region.getLevel().dimension()!=Level.OVERWORLD)return original.call(level,generator,random,origin);
        return PlainsVillages.duringFeature(region,()->original.call(level,generator,random,origin));
    }
}
