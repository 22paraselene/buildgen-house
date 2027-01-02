package com.buildgen.worldgen;

import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/** Transient exact-state claims for the ProtoChunk instance that received village construction. */
public final class VillageOreGuard {
    private VillageOreGuard() {}

    public interface Claims {
        Map<BlockPos, BlockState> buildgen$getOreClaims();
        void buildgen$setOreClaims(Map<BlockPos, BlockState> claims);
    }

    static boolean claimable(VillageBlocks.Write write) {
        return !write.onlyIfReplaceable() && !write.state().isAir() && !write.state().canBeReplaced();
    }

    static void publish(ChunkAccess chunk, Map<BlockPos, BlockState> claimed) {
        if (chunk instanceof Claims claims) claims.buildgen$setOreClaims(Map.copyOf(claimed));
    }

    public static boolean blocksOre(WorldGenLevel level, BlockPos pos, LevelChunkSection section, BlockState current) {
        if (!PlainsVillages.ENABLED && !VillageTrial.ENABLED || !(level instanceof WorldGenRegion region)) return false;
        // OreFeature already acquired this section through the same region's generation cache.
        // WorldGenRegion only reads that cache; false never permits a new chunk request.
        var chunk = region.getChunk(SectionPos.blockToSectionCoord(pos.getX()),
                SectionPos.blockToSectionCoord(pos.getZ()), ChunkStatus.EMPTY, false);
        return blocksOre(chunk, pos, section, current);
    }

    static boolean blocksOre(ChunkAccess chunk, BlockPos pos, LevelChunkSection section, BlockState current) {
        if (!(chunk instanceof Claims claims) || chunk.isUpgrading() || chunk.isOutsideBuildHeight(pos)) return false;
        var saved = claims.buildgen$getOreClaims().get(pos);
        return saved != null && saved == current && chunk.getSection(chunk.getSectionIndex(pos.getY())) == section;
    }
}
