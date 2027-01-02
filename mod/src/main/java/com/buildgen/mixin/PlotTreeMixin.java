package com.buildgen.mixin;

import com.buildgen.worldgen.PlainsVillages;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.TreeFeature;
import net.minecraft.world.level.levelgen.feature.configurations.TreeConfiguration;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(TreeFeature.class)
abstract class PlotTreeMixin {
    @Inject(method="place",at=@At("HEAD"),cancellable=true)
    private void buildgen$skipTree(FeaturePlaceContext<TreeConfiguration> context,CallbackInfoReturnable<Boolean> result){
        if(context.level() instanceof WorldGenRegion region && PlainsVillages.protectedPlot(region,context.origin()))
            result.setReturnValue(false);
    }
}
