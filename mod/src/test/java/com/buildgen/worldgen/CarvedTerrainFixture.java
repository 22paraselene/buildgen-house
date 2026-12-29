package com.buildgen.worldgen;

import com.mojang.serialization.Lifecycle;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.WorldGenerationContext;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.carver.CarvingContext;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;

/** 离线生成实际方块，不启动服务器；不含其他结构或旧区块混合。 */
final class CarvedTerrainFixture {
    private final long seed;
    private final OverworldFixture world;
    private final NoiseBasedChunkGenerator generator;
    private final Registry<Biome> biomes;
    private final BiomeManager manager;
    private final StructureManager emptyStructures = new StructureManager(null, null, null) {
        @Override
        public List<StructureStart> startsForStructure(ChunkPos pos, Predicate<Structure> filter) {
            return List.of();
        }
    };

    CarvedTerrainFixture(long seed) {
        this(seed, null);
    }

    CarvedTerrainFixture(long seed, UnaryOperator<DensityFunction> modify) {
        this.seed = seed;
        var base = OverworldFixture.create(seed);
        world = modify == null ? base : withDensity(base, seed, modify);
        generator = new NoiseBasedChunkGenerator(world.generator().getBiomeSource(), world.generator().generatorSettings()) {
            @Override
            public int getBaseHeight(int x, int z, Heightmap.Types type, LevelHeightAccessor heights, RandomState state) {
                throw new AssertionError("Unexpected height prediction");
            }

            @Override
            public NoiseColumn getBaseColumn(int x, int z, LevelHeightAccessor heights, RandomState state) {
                throw new AssertionError("Unexpected column prediction");
            }
        };
        var registry = new MappedRegistry<Biome>(Registries.BIOME, Lifecycle.stable());
        OverworldFixture.VANILLA.lookupOrThrow(Registries.BIOME).listElements()
                .forEach(b -> registry.register(b.key(), b.value(), RegistrationInfo.BUILT_IN));
        biomes = registry.freeze();
        manager = new BiomeManager((x, y, z) -> world.generator().getBiomeSource()
                .getNoiseBiome(x, y, z, world.state().sampler()), BiomeManager.obfuscateSeed(seed));
    }

    private static OverworldFixture withDensity(OverworldFixture base, long seed, UnaryOperator<DensityFunction> modify) {
        var settings = base.generator().generatorSettings().value();
        var r = settings.noiseRouter();
        var router = new NoiseRouter(r.barrierNoise(), r.fluidLevelFloodednessNoise(), r.fluidLevelSpreadNoise(),
                r.lavaNoise(), r.temperature(), r.vegetation(), r.continents(), r.erosion(), r.depth(), r.ridges(),
                r.initialDensityWithoutJaggedness(), modify.apply(r.finalDensity()), r.veinToggle(), r.veinRidged(), r.veinGap());
        var shaped = new NoiseGeneratorSettings(settings.noiseSettings(), settings.defaultBlock(), settings.defaultFluid(),
                router, settings.surfaceRule(), settings.spawnTarget(), settings.seaLevel(), settings.disableMobGeneration(),
                settings.aquifersEnabled(), settings.oreVeinsEnabled(), settings.useLegacyRandomSource());
        return new OverworldFixture(new NoiseBasedChunkGenerator(base.generator().getBiomeSource(), Holder.direct(shaped)),
                base.height(), RandomState.create(shaped, OverworldFixture.VANILLA.lookupOrThrow(Registries.NOISE), seed));
    }

    ProtoChunk generate(int x, int z) {
        var pos = new ChunkPos(x, z);
        var chunk = new ProtoChunk(pos, UpgradeData.EMPTY, world.height(), biomes, null);
        var state = world.state();
        var blender = Blender.empty();
        chunk.setPersistedStatus(ChunkStatus.STRUCTURE_REFERENCES);
        generator.createBiomes(state, blender, emptyStructures, chunk).join();
        chunk.setPersistedStatus(ChunkStatus.BIOMES);
        generator.fillFromNoise(blender, state, emptyStructures, chunk).join();
        chunk.setPersistedStatus(ChunkStatus.NOISE);
        generator.buildSurface(chunk, new WorldGenerationContext(generator, world.height()), state,
                emptyStructures, manager, biomes, blender);
        chunk.setPersistedStatus(ChunkStatus.SURFACE);

        // 无 WorldGenRegion：以源区块原点的群系选取原版 carver，不另造 17×17 个邻块。
        var noise = chunk.getOrCreateNoiseChunk(c -> { throw new AssertionError("Missing noise context"); });
        var context = new CarvingContext(generator, new RegistryAccess.ImmutableRegistryAccess(List.of(biomes)),
                world.height(), noise, state, generator.generatorSettings().value().surfaceRule());
        var step = GenerationStep.Carving.AIR;
        var mask = chunk.getOrCreateCarvingMask(step);
        var random = new WorldgenRandom(new LegacyRandomSource(0));
        for (int i = x - 8; i <= x + 8; i++) {
            for (int j = z - 8; j <= z + 8; j++) {
                var biome = generator.getBiomeSource().getNoiseBiome(i * 4, 0, j * 4, state.sampler());
                int index = 0;
                for (var holder : generator.getBiomeGenerationSettings(biome).getCarvers(step)) {
                    random.setLargeFeatureSeed(seed + index++, i, j);
                    if (holder.value().isStartChunk(random)) {
                        holder.value().carve(context, chunk, manager::getBiome, random, noise.aquifer(), new ChunkPos(i, j), mask);
                    }
                }
            }
        }
        return chunk;
    }
}
