package com.buildgen.mixin;

import com.buildgen.worldgen.TrialPlacement;
import com.buildgen.worldgen.PlainsVillages;
import com.mojang.datafixers.util.Pair;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ChunkGenerator.class)
abstract class TrialLocateMixin {
    @Inject(method="getStructureGeneratingAt",at=@At("HEAD"),cancellable=true)
    private static void buildgen$limitPlans(Set<Holder<Structure>> structures,LevelReader level,StructureManager manager,
            boolean skipKnown,StructurePlacement placement,ChunkPos pos,CallbackInfoReturnable<Pair<BlockPos,Holder<Structure>>> callback) {
        if (placement instanceof TrialPlacement && !skipKnown && com.buildgen.worldgen.LocateMetrics.exhausted())
            callback.setReturnValue(null);
    }
    @Shadow private static Pair<BlockPos,Holder<Structure>> getStructureGeneratingAt(Set<Holder<Structure>> structures,
            LevelReader level,StructureManager manager,boolean skipKnown,StructurePlacement placement,ChunkPos pos) {
        throw new AssertionError();
    }

    // 原版搜索不调用 isPlacementChunk；仅替换本试验的候选枚举，存在性、引用计数与混合标签比较仍走原版。
    @Inject(method="getNearestGeneratedStructure(Ljava/util/Set;Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/world/level/StructureManager;IIIZJLnet/minecraft/world/level/levelgen/structure/placement/RandomSpreadStructurePlacement;)Lcom/mojang/datafixers/util/Pair;",
            at=@At("HEAD"),cancellable=true)
    private static void buildgen$locate(Set<Holder<Structure>> structures, LevelReader reader,StructureManager manager,
            int x,int z,int ring,boolean skipKnown,long seed,RandomSpreadStructurePlacement placement,
            CallbackInfoReturnable<Pair<BlockPos,Holder<Structure>>> callback) {
        if (!(placement instanceof TrialPlacement trial)) return;
        if (reader instanceof ServerLevel server && PlainsVillages.enabled(server.getChunkSource().randomState())) {
            if (!skipKnown && com.buildgen.worldgen.LocateMetrics.exhausted()) { callback.setReturnValue(null); return; }
            com.buildgen.worldgen.LocateMetrics.ring(ring);
            return;
        }
        var pos=reader instanceof ServerLevel level ? trial.candidate(level.getChunkSource().randomState(),x,z,ring) : null;
        callback.setReturnValue(pos==null ? null : getStructureGeneratingAt(structures,reader,manager,skipKnown,placement,pos));
    }
}
