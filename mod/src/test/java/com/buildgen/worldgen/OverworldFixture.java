package com.buildgen.worldgen;

import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.fml.loading.LoadingModList;

record OverworldFixture(NoiseBasedChunkGenerator generator, LevelHeightAccessor height, RandomState state) {
    static final HolderLookup.Provider VANILLA = bootstrap();

    private static HolderLookup.Provider bootstrap() {
        // 普通测试 JVM 没有启动 FML，但原版方块初始化会让 NeoForge 读取模组特性标记。
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        return VanillaRegistries.createLookup();
    }

    static OverworldFixture create(long seed) {
        var stem = VANILLA.lookupOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.NORMAL)
                .value().overworld().orElseThrow();
        var generator = (NoiseBasedChunkGenerator) stem.generator();
        var type = stem.type().value();
        var state = RandomState.create(generator.generatorSettings().value(), VANILLA.lookupOrThrow(Registries.NOISE), seed);
        return new OverworldFixture(generator, LevelHeightAccessor.create(type.minY(), type.height()), state);
    }
}
