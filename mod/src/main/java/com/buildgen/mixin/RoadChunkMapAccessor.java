package com.buildgen.mixin;

import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ChunkMap.class)
public interface RoadChunkMapAccessor {
    @Accessor("worldGenContext") net.minecraft.world.level.chunk.status.WorldGenContext buildgen$context();
    @Accessor("level") ServerLevel buildgen$roadLevel();
}
