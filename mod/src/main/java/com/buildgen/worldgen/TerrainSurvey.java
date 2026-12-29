package com.buildgen.worldgen;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Optional;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.DebugLevelSource;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;

/** 一次调查覆盖所有候选窗口及其边缘；完成后只保留样本，不持有生成器或世界。 */
public final class TerrainSurvey {
    public enum Source { BASE_HEIGHT_WG, NOISE_COLUMN, AFTER_CARVERS, INTERPOLATED, UNSUPPORTED }

    /** 仅编码装饰前快照。由外层划分世界、维度和版本，群系随注册表上下文恢复。 */
    public static final Codec<Sample> SNAPSHOT_CODEC = Codec.lazyInitialized(() -> RecordCodecBuilder.<Sample>create(b -> b.group(
            Codec.INT.fieldOf("x").forGetter(Sample::x), Codec.INT.fieldOf("z").forGetter(Sample::z),
            Codec.INT.fieldOf("surface").forGetter(Sample::surfaceY), Codec.INT.fieldOf("floor").forGetter(Sample::floorY),
            Biome.CODEC.optionalFieldOf("biome").forGetter(Sample::biome), Codec.BOOL.fieldOf("valid").forGetter(Sample::valid)
    ).apply(b, (x, z, surface, floor, biome, valid) -> new Sample(x, z, surface, floor, biome, Source.AFTER_CARVERS, valid)))
            .validate(s -> s.source() == Source.AFTER_CARVERS && (s.x() & 15) == 8 && (s.z() & 15) == 8
                    && (!s.valid() || (s.biome().isPresent() && s.floorY() <= s.surfaceY()))
                    ? com.mojang.serialization.DataResult.success(s)
                    : com.mojang.serialization.DataResult.error(() -> "Invalid captured chunk center")));

    /** 两个高度都是匹配方块上方的首格 Y；缺失或矛盾的列仍保留原值。 */
    public record Sample(int x, int z, int surfaceY, int floorY, Optional<Holder<Biome>> biome,
                         Source source, boolean valid) {
        public boolean dryCandidate() {
            return valid && surfaceY == floorY;
        }
    }

    private final int minChunkX, minChunkZ, width, depth;
    private final Sample[] samples;

    public TerrainSurvey(ChunkGenerator generator, RandomState state, LevelHeightAccessor heights,
                         int minChunkX, int minChunkZ, int width, int depth) {
        checkAxis(minChunkX, width);
        checkAxis(minChunkZ, depth);
        this.minChunkX = minChunkX;
        this.minChunkZ = minChunkZ;
        this.width = width;
        this.depth = depth;
        samples = new Sample[Math.multiplyExact(width, depth)];
        for (int dz = 0; dz < depth; dz++) {
            for (int dx = 0; dx < width; dx++) {
                int x = (minChunkX + dx) * 16 + 8;
                int z = (minChunkZ + dz) * 16 + 8;
                samples[dz * width + dx] = predict(generator, state, heights, x, z);
            }
        }
    }

    static void checkAxis(int first, int size) {
        if (size <= 0) throw new IllegalArgumentException("Empty survey window");
        Math.multiplyExact(first, 16);
        Math.multiplyExact(Math.addExact(first, size - 1), 16);
    }

    public Sample atChunk(int chunkX, int chunkZ) {
        long dx = (long) chunkX - minChunkX, dz = (long) chunkZ - minChunkZ;
        if (dx < 0 || dx >= width || dz < 0 || dz >= depth) {
            throw new IndexOutOfBoundsException("Chunk outside survey: " + chunkX + ", " + chunkZ);
        }
        return samples[(int) dz * width + (int) dx];
    }

    /** 由调用方在雕刻返回、ChunkStep 发布 CARVERS 前调用，此时仍按 SURFACE 维护两张 WG 图。 */
    public static Sample captureAfterCarvers(ProtoChunk chunk) {
        if (chunk.getPersistedStatus() != ChunkStatus.SURFACE
                || !chunk.hasPrimedHeightmap(Heightmap.Types.WORLD_SURFACE_WG)
                || !chunk.hasPrimedHeightmap(Heightmap.Types.OCEAN_FLOOR_WG)) {
            throw new IllegalStateException("Expected both live WG maps before CARVERS publication: " + chunk.getPos());
        }
        int x = chunk.getPos().getMiddleBlockX(), z = chunk.getPos().getMiddleBlockZ();
        int surface = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z) + 1;
        int floor = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z) + 1;
        Optional<Holder<Biome>> biome = surface > chunk.getMinBuildHeight() && surface <= chunk.getMaxBuildHeight()
                ? Optional.of(chunk.getNoiseBiome(QuartPos.fromBlock(x), QuartPos.fromBlock(surface - 1), QuartPos.fromBlock(z)))
                : Optional.empty();
        return new Sample(x, z, surface, floor, biome, Source.AFTER_CARVERS, validColumn(chunk, surface, floor));
    }

    /** 单列预测入口。两张图相等不能排除含水实体，不能代替施工时的流体检查。 */
    public static Sample predict(ChunkGenerator generator, RandomState state, LevelHeightAccessor heights,
                                 int x, int z) {
        // 调试世界的高度固定返回 0，不能当作真实地表。
        if (generator instanceof DebugLevelSource) {
            int min = heights.getMinBuildHeight();
            return new Sample(x, z, min, min, Optional.empty(), Source.UNSUPPORTED, false);
        }
        int surface, floor;
        Source source;
        // 原版双查询会创建两次 NoiseChunk。子类可能单独重写高度语义，仍遵循其公开接口。
        if (generator.getClass() == NoiseBasedChunkGenerator.class) {
            var column = generator.getBaseColumn(x, z, heights, state);
            int min = heights.getMinBuildHeight();
            if (column == null) return new Sample(x, z, min, min, Optional.empty(), Source.NOISE_COLUMN, false);
            surface = firstFree(column, Heightmap.Types.WORLD_SURFACE_WG, min, heights.getMaxBuildHeight());
            floor = firstFree(column, Heightmap.Types.OCEAN_FLOOR_WG, min, surface);
            source = Source.NOISE_COLUMN;
        } else {
            surface = generator.getBaseHeight(x, z, Heightmap.Types.WORLD_SURFACE_WG, heights, state);
            floor = generator.getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, heights, state);
            source = Source.BASE_HEIGHT_WG;
        }
        boolean valid = validColumn(heights, surface, floor);
        Optional<Holder<Biome>> biome = surface > heights.getMinBuildHeight() && surface <= heights.getMaxBuildHeight()
                ? Optional.of(generator.getBiomeSource().getNoiseBiome(QuartPos.fromBlock(x),
                        QuartPos.fromBlock(surface - 1), QuartPos.fromBlock(z), state.sampler()))
                : Optional.empty();
        return new Sample(x, z, surface, floor, biome, source, valid);
    }

    static int firstFree(NoiseColumn column, Heightmap.Types type, int min, int top) {
        while (top > min && !type.isOpaque().test(column.getBlock(top - 1))) top--;
        return top;
    }

    static boolean validColumn(LevelHeightAccessor heights, int surface, int floor) {
        return floor > heights.getMinBuildHeight() && floor <= surface && surface <= heights.getMaxBuildHeight();
    }
}
