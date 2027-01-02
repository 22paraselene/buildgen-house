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
    /**
     * NOISE_COLUMN_ESTIMATE 用于严格护栏实验；ROAD_ESTIMATE 只用于道路网格，不作为村庄地基实测高度。
     */
    public enum Source { BASE_HEIGHT_WG, NOISE_COLUMN, AFTER_CARVERS, INTERPOLATED, UNSUPPORTED, NOISE_COLUMN_ESTIMATE, ROAD_ESTIMATE }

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

    /** 实验入口的内部结果：sample 总是可用；fallback 为 NONE 时高度是近似估计，否则已回退到精确入口。 */
    record Experimental(Sample sample, DensityHeightSampler.Fallback fallback) {
        boolean estimated() {
            return fallback == DensityHeightSampler.Fallback.NONE;
        }
    }

    /** 近似估计相对真实高度允许的绝对误差目标（格）；只用于群系稳定性和测试，不是二分区间。 */
    static final int ESTIMATE_TOLERANCE = 3;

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
        Optional<Holder<Biome>> biome = biomeAt(generator,state,heights,x,surface-1,z);
        return new Sample(x, z, surface, floor, biome, source, valid);
    }

    /** Both direct prediction and cache refresh supply the top block Y, not the first free Y. */
    static Optional<Holder<Biome>> biomeAt(ChunkGenerator generator,RandomState state,LevelHeightAccessor heights,
                                           int x,int blockY,int z){
        if(heights.isOutsideBuildHeight(blockY))return Optional.empty();
        return Optional.of(generator.getBiomeSource().getNoiseBiome(QuartPos.fromBlock(x),
                QuartPos.fromBlock(blockY),QuartPos.fromBlock(z),state.sampler()));
    }

    /**
     * 严格护栏对照，不参与道路采样器的版本选择。仅对原版噪声生成器尝试垂直密度代理；
     * 低于海平面的低地（含水）、悬崖/浮动密度块、代理顶面未获确认、群系在估计误差带内不稳定或任何不支持情形都回退精确入口。
     * 高海拔水体未由代理识别，仍属未验证边界，因此不接入正式道路预测。
     */
    public static Sample predictExperimental(ChunkGenerator generator, RandomState state, LevelHeightAccessor heights,
                                             int x, int z) {
        return experimental(generator, state, heights, x, z).sample();
    }

    static Experimental experimental(ChunkGenerator generator, RandomState state, LevelHeightAccessor heights,
                                     int x, int z) {
        if (generator.getClass() != NoiseBasedChunkGenerator.class) {
            return new Experimental(predict(generator, state, heights, x, z),
                    DensityHeightSampler.Fallback.UNSUPPORTED_GENERATOR);
        }
        var noise = (NoiseBasedChunkGenerator) generator;
        var estimate = new DensityHeightSampler(noise, state, heights).estimate(x, z);
        int floor = estimate.floorY();
        if (!estimate.estimated()) return new Experimental(predict(generator, state, heights, x, z), estimate.fallback());
        if (!validColumn(heights, floor, floor)) {
            return new Experimental(predict(generator, state, heights, x, z), DensityHeightSampler.Fallback.INVALID_COLUMN);
        }
        // 精确入口在 surface-1 取群系；估计允许 ±误差目标时可能落入相邻的垂直 Quart，全部一致才沿用该群系。
        int quartX = QuartPos.fromBlock(x), quartZ = QuartPos.fromBlock(z);
        int from = QuartPos.fromBlock(floor - 1 - ESTIMATE_TOLERANCE);
        int to = QuartPos.fromBlock(floor - 1 + ESTIMATE_TOLERANCE);
        Holder<Biome> biome = noise.getBiomeSource().getNoiseBiome(quartX, from, quartZ, state.sampler());
        for (int quartY = from + 1; quartY <= to; quartY++) {
            Holder<Biome> candidate = noise.getBiomeSource().getNoiseBiome(quartX, quartY, quartZ, state.sampler());
            if (!candidate.equals(biome)) {
                return new Experimental(predict(generator, state, heights, x, z),
                        DensityHeightSampler.Fallback.BIOME_UNSTABLE);
            }
        }
        var sample = new Sample(x, z, floor, floor, Optional.of(biome), Source.NOISE_COLUMN_ESTIMATE, true);
        return new Experimental(sample, DensityHeightSampler.Fallback.NONE);
    }

    static Sample roadPrediction(NoiseBasedChunkGenerator generator,RandomState state,LevelHeightAccessor heights,
                                 DensityHeightSampler sampler,int x,int z){
        int floor=sampler.roadFloor(x,z);
        if(!validColumn(heights,floor,floor)||floor>=heights.getMaxBuildHeight())return predict(generator,state,heights,x,z);
        int qx=QuartPos.fromBlock(x),qz=QuartPos.fromBlock(z);
        int from=QuartPos.fromBlock(floor-1-ESTIMATE_TOLERANCE),to=QuartPos.fromBlock(floor-1+ESTIMATE_TOLERANCE);
        var source=generator.getBiomeSource();
        var biome=source.getNoiseBiome(qx,from,qz,state.sampler());
        for(int q=from+1;q<=to;q++)if(!biome.equals(source.getNoiseBiome(qx,q,qz,state.sampler())))
            return predict(generator,state,heights,x,z);
        return new Sample(x,z,floor,floor,Optional.of(biome),Source.ROAD_ESTIMATE,true);
    }

    static int firstFree(NoiseColumn column, Heightmap.Types type, int min, int top) {
        while (top > min && !type.isOpaque().test(column.getBlock(top - 1))) top--;
        return top;
    }

    static boolean validColumn(LevelHeightAccessor heights, int surface, int floor) {
        return floor > heights.getMinBuildHeight() && floor <= surface && surface <= heights.getMaxBuildHeight();
    }
}
