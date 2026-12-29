package com.buildgen.worldgen;

import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.Locale;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.Heightmap;

/** 独立运行 terrainBenchmark；不把机器速度当作单测断言。 */
public final class TerrainBenchmark {
    private static final int ROUNDS = 20;
    private static final Heightmap.Types SURFACE = Heightmap.Types.WORLD_SURFACE_WG;
    private static final Heightmap.Types FLOOR = Heightmap.Types.OCEAN_FLOOR_WG;
    private static volatile long sink;
    private enum Mode { SURFACE_ONLY, DOUBLE, COLUMN, COARSE, SURVEY, REREAD }

    public static void main(String[] args) {
        var worlds = new OverworldFixture[]{OverworldFixture.create(42), OverworldFixture.create(-701)};
        var bean = ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
        if (bean != null && bean.isThreadAllocatedMemorySupported()) bean.setThreadAllocatedMemoryEnabled(true);
        else bean = null;
        System.out.printf("Overworld seeds=42,-701 rounds=%d java=%s cpu=%d%n", ROUNDS,
                Runtime.version(), Runtime.getRuntime().availableProcessors());
        // 初始化、列对照及预热均不计入区域采样时间。
        compare(worlds);
        measure(worlds, 13, 6, bean, false);
        for (int side : new int[]{7, 13, 30}) measure(worlds, side, ROUNDS, bean, true);
    }

    private static void measure(OverworldFixture[] worlds, int side, int rounds, ThreadMXBean bean, boolean report) {
        var modes = Mode.values();
        long[][] nanos = new long[modes.length][rounds];
        long[] bytes = new long[modes.length];
        for (int r = 0; r < rounds; r++) {
            var w = worlds[r % worlds.length];
            int cx = r * 71 - 630, cz = 418 - r * 53;
            var existing = new TerrainSurvey(w.generator(), w.state(), w.height(), cx, cz, side, side);
            for (int m = 0; m < modes.length; m++) {
                int index = (m + r) % modes.length;
                long alloc = bean == null ? 0 : bean.getCurrentThreadAllocatedBytes();
                long start = System.nanoTime();
                sink = run(modes[index], w, existing, cx, cz, side);
                nanos[index][r] = System.nanoTime() - start;
                if (bean != null) bytes[index] += bean.getCurrentThreadAllocatedBytes() - alloc;
            }
        }
        if (!report) return;
        for (int i = 0; i < modes.length; i++) {
            long[] times = nanos[i];
            Arrays.sort(times);
            double mean = Arrays.stream(times).average().orElseThrow();
            System.out.printf(Locale.ROOT,
                    "TERRAIN n=%d %-12s mean_us/pt=%.3f p50_ms=%.4f p95_ms=%.4f allocated_B/pt=%.1f%n",
                    side * side, modes[i], mean / (1000 * side * side), times[(rounds-1)/2] / 1e6,
                    times[(int) Math.ceil(rounds * 0.95) - 1] / 1e6,
                    bean == null ? -1.0 : (double) bytes[i] / rounds / side / side);
        }
    }

    private static long run(Mode mode, OverworldFixture w, TerrainSurvey existing, int cx, int cz, int side) {
        var grid = mode == Mode.SURVEY ? new TerrainSurvey(w.generator(), w.state(), w.height(), cx, cz, side, side) : existing;
        long sum = 0;
        for (int dz = 0; dz < side; dz++) {
            for (int dx = 0; dx < side; dx++) {
                int x = (cx + dx) * 16 + 8, z = (cz + dz) * 16 + 8;
                sum += switch (mode) {
                    case SURFACE_ONLY -> w.generator().getBaseHeight(x, z, SURFACE, w.height(), w.state());
                    case DOUBLE -> pair(w.generator().getBaseHeight(x, z, SURFACE, w.height(), w.state()),
                            w.generator().getBaseHeight(x, z, FLOOR, w.height(), w.state()));
                    case COLUMN -> column(w, x, z);
                    case COARSE -> coarse(w, x, z);
                    case SURVEY, REREAD -> {
                        var sample = grid.atChunk(cx + dx, cz + dz);
                        yield pair(sample.surfaceY(), sample.floorY());
                    }
                };
            }
        }
        return sum;
    }

    private static long pair(int surface, int floor) {
        return (long) surface << 32 | Integer.toUnsignedLong(floor);
    }

    private static long column(OverworldFixture w, int x, int z) {
        var column = w.generator().getBaseColumn(x, z, w.height(), w.state());
        int min = w.height().getMinBuildHeight();
        int surface = TerrainSurvey.firstFree(column, SURFACE, min, w.height().getMaxBuildHeight());
        int floor = TerrainSurvey.firstFree(column, FLOOR, min, surface);
        return pair(surface, floor);
    }

    // 借用 NoiseChunk 初步地表阈值和步长。直接查 router，没有区块插值缓存，不是最终地面。
    private static int coarse(OverworldFixture w, int x, int z) {
        var density = w.state().router().initialDensityWithoutJaggedness();
        var settings = w.generator().generatorSettings().value().noiseSettings();
        for (int y = settings.minY() + settings.height(); y >= settings.minY(); y -= settings.getCellHeight()) {
            if (density.compute(new DensityFunction.SinglePointContext(x, y, z)) > 0.390625) return y;
        }
        return Integer.MAX_VALUE;
    }

    private static void compare(OverworldFixture[] worlds) {
        int[] errors = new int[worlds.length * 512];
        int count = 0, dry = 0, missing = 0;
        long bias = 0;
        for (var w : worlds) {
            for (int i = 0; i < 512; i++) {
                int x = (i % 32 - 16) * 496 + 8, z = (i / 32 - 8) * 688 + 8;
                var s = TerrainSurvey.predict(w.generator(), w.state(), w.height(), x, z);
                if (s.surfaceY() != w.generator().getBaseHeight(x, z, SURFACE, w.height(), w.state())
                        || s.floorY() != w.generator().getBaseHeight(x, z, FLOOR, w.height(), w.state())) {
                    throw new AssertionError(s);
                }
                if (s.dryCandidate()) dry++;
                int y = coarse(w, x, z);
                if (!s.valid() || y == Integer.MAX_VALUE) { missing++; continue; }
                bias += y - s.floorY();
                errors[count++] = Math.abs(y - s.floorY());
            }
        }
        Arrays.sort(errors, 0, count);
        System.out.printf(Locale.ROOT, "CHECK columns=%d mismatch=0 dry=%d missing=%d coarse_vs_floor bias=%.2f mae=%.2f p95=%d max=%d%n",
                errors.length, dry, missing, (double) bias / count, Arrays.stream(errors, 0, count).average().orElseThrow(),
                errors[(int) Math.ceil(count * .95) - 1], errors[count - 1]);
    }
}
