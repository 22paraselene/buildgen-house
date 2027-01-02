package com.buildgen.mixin;

import com.buildgen.worldgen.LocateMetrics;
import com.buildgen.worldgen.LocatePolicy;
import com.buildgen.worldgen.PlainsVillages;
import com.buildgen.worldgen.VanillaPlains;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.datafixers.util.Pair;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.ResourceOrTagKeyArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.server.commands.LocateCommand;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.structure.Structure;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LocateCommand.class)
abstract class LocateCommandMixin {
    @WrapOperation(method = "locateStructure", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/world/level/chunk/ChunkGenerator;findNearestMapStructure(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/HolderSet;Lnet/minecraft/core/BlockPos;IZ)Lcom/mojang/datafixers/util/Pair;"))
    private static Pair<BlockPos, Holder<Structure>> buildgen$locateStructure(ChunkGenerator generator,
            ServerLevel level, HolderSet<Structure> structures, BlockPos origin, int rings, boolean skipKnown,
            Operation<Pair<BlockPos, Holder<Structure>>> original, CommandSourceStack source,
            ResourceOrTagKeyArgument.Result<Structure> selection) {
        var result=LocatePolicy.query(selection, level.dimension() == Level.OVERWORLD, VanillaPlains.DISABLED,
                () -> PlainsVillages.enabled(level.getChunkSource().randomState()), rings,
                () -> Integer.getInteger("buildgen.locateRings", 8), LocateMetrics::measure,
                actualRings -> original.call(generator, level, structures, origin, actualRings, skipKnown));
        if(result!=null)PlainsVillages.prioritizeRoads(level,result.getFirst(),result.getSecond(),source.getPlayer());
        return result;
    }
}
