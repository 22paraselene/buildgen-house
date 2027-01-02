package com.buildgen.mixin;

import com.buildgen.worldgen.VillageOreGuard;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(ProtoChunk.class)
abstract class ProtoChunkOreClaimsMixin implements VillageOreGuard.Claims {
    // Adjacent feature tasks may use this ProtoChunk. Publish only a complete immutable set.
    // Nothing is copied to LevelChunk or serialized with an interrupted proto save.
    @Unique private volatile Map<BlockPos, BlockState> buildgen$oreClaims = Map.of();

    @Override public Map<BlockPos, BlockState> buildgen$getOreClaims() { return buildgen$oreClaims; }

    @Override public void buildgen$setOreClaims(Map<BlockPos, BlockState> claims) { buildgen$oreClaims = claims; }
}
