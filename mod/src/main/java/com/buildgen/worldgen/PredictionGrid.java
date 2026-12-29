package com.buildgen.worldgen;

import com.buildgen.geom.RectInt;
import com.buildgen.worldgen.TerrainSurvey.Sample;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import net.minecraft.world.level.ChunkPos;

/** 方块坐标。每组 3×3 区块只预测中间区块的中心，所有插值查询均不持有生成器。 */
public final class PredictionGrid {
    public static final int STEP = 48;
    private static final int OFFSET = STEP / 2;
    public record Estimate(int groundY, boolean dry, boolean mixed, boolean missing) {}
    private final Map<Long, Sample> columns;
    private final int borderCount;

    private PredictionGrid(Map<Long, Sample> columns, int borderCount) {
        this.columns = Map.copyOf(columns);
        this.borderCount = borderCount;
    }

    public Map<Long, Sample> columns() { return columns; }
    public int borderCount() { return borderCount; }

    // 仅用于同等可达性的候选：先避开水陆混合点，再偏好有近距离地形证据的位置。
    int uncertainty(Sample center) {
        int x = center.x(), z = center.z();
        int dx = Math.floorMod(x - OFFSET, STEP), dz = Math.floorMod(z - OFFSET, STEP);
        dx = Math.min(dx, STEP - dx);
        dz = Math.min(dz, STEP - dz);
        return (at(x, z).mixed() ? STEP * STEP : 0) + dx * dx + dz * dz;
    }

    private static int lower(int block) {
        return Math.toIntExact(Math.floorDiv((long) block - OFFSET, STEP) * STEP + OFFSET);
    }

    /** 先算出所有支点再决定是否开销可接受，避免半张图也参与选址。 */
    static Optional<PredictionGrid> sample(RectInt blocks, int maxColumns, BiFunction<Integer, Integer, Sample> predict) {
        int x0 = lower(blocks.x0()), z0 = lower(blocks.z0());
        int x1 = upper(blocks.x1() - 1), z1 = upper(blocks.z1() - 1);
        long count = (((long) x1 - x0) / STEP + 1) * (((long) z1 - z0) / STEP + 1);
        if (count > maxColumns) return Optional.empty();
        var columns = new HashMap<Long, Sample>();
        int border = 0;
        for (long z = z0; z <= z1; z += STEP) {
            for (long x = x0; x <= x1; x += STEP) {
                Sample s = predict.apply((int) x, (int) z);
                if (s.x() != x || s.z() != z || (s.source() != TerrainSurvey.Source.BASE_HEIGHT_WG
                        && s.source() != TerrainSurvey.Source.NOISE_COLUMN && s.source() != TerrainSurvey.Source.UNSUPPORTED)) {
                    throw new IllegalArgumentException("Expected an independent prediction at " + x + "," + z);
                }
                columns.put(ChunkPos.asLong(s.x(), s.z()), s);
                if (!blocks.contains(s.x(), s.z())) border++;
            }
        }
        return Optional.of(new PredictionGrid(columns, border));
    }

    private static int upper(int block) {
        int lo = lower(block);
        return lo == block ? lo : Math.addExact(lo, STEP);
    }

    boolean land(int x, int z, Estimate h) {
        return h.dry() && !h.missing() && !nearest(x,z).biome().map(VillagePredictor::waterBiome).orElse(false);
    }

    Sample nearest(int x, int z) {
        int loX = lower(x), loZ = lower(z);
        int px = x - loX > STEP/2 ? loX + STEP : loX;
        int pz = z - loZ > STEP/2 ? loZ + STEP : loZ;
        var sample = columns.get(ChunkPos.asLong(px,pz));
        if (sample == null) throw new IllegalArgumentException("Outside predicted support: " + x + "," + z);
        return sample;
    }

    /** 最近支点决定干湿，参考标高只用陆地；缺失和海岸混合单独报告。 */
    public Estimate at(int x, int z) {
        int x0 = lower(x), z0 = lower(z);
        int dx = x - x0, dz = z - z0;
        long sum = 0, weight = 0;
        int nearest = -1;
        boolean dry = false, mixed = false, missing = false;
        for (int i = 0; i < 4; i++) {
            int wx = (i & 1) == 0 ? STEP - dx : dx;
            int wz = (i & 2) == 0 ? STEP - dz : dz;
            int w = wx * wz;
            if (w == 0) continue;
            var s = columns.get(ChunkPos.asLong(x0 + (i & 1) * STEP, z0 + (i >> 1) * STEP));
            if (s == null) throw new IllegalArgumentException("Outside predicted support: " + x + "," + z);
            if (!s.valid()) { missing = true; continue; }
            if (nearest >= 0 && dry != s.dryCandidate()) mixed = true;
            if (w > nearest) {
                nearest = w;
                dry = s.dryCandidate();
            }
            if (s.dryCandidate()) {
                weight += w;
                sum += (long) w * s.floorY();
            }
        }
        return new Estimate(weight == 0 ? 0 : (int) Math.round((double) sum / weight), dry, mixed, missing);
    }
}
