package com.buildgen.worldgen;

import com.buildgen.geom.Side;
import com.buildgen.seed.SeedResolver;
import com.buildgen.worldgen.TerrainSurvey.Sample;
import java.util.Arrays;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/** 单一维度、单一调查域。调用者提供含补边的范围，投递快照不等待邻块。 */
public final class VillageSurveyRegion {
    public record Site(Sample center, int reachable, long totalSteps) {}

    private static final Side[] DIRECTIONS = Side.values();

    private final int minX, minZ, width, depth, stride;
    private final Sample[] cells;
    private final TerrainSurvey.Source source;
    private int received;

    public VillageSurveyRegion(int minChunkX, int minChunkZ, int width, int depth) {
        this(minChunkX, minChunkZ, width, depth, 1);
    }

    /** 宽深按样点计，步长按区块计。稀疏边只能估计坡度，不能证明中间无河沟。 */
    VillageSurveyRegion(int minChunkX, int minChunkZ, int width, int depth, int stride) {
        this(minChunkX, minChunkZ, width, depth, stride, TerrainSurvey.Source.AFTER_CARVERS);
    }

    static VillageSurveyRegion interpolated(int x, int z, int width, int depth) {
        return new VillageSurveyRegion(x, z, width, depth, 1, TerrainSurvey.Source.INTERPOLATED);
    }

    private VillageSurveyRegion(int minChunkX, int minChunkZ, int width, int depth, int stride, TerrainSurvey.Source source) {
        this.source = source;
        if (stride < 1 || width < 1 || depth < 1) throw new IllegalArgumentException("Invalid sample grid");
        TerrainSurvey.checkAxis(minChunkX, Math.addExact(Math.multiplyExact(width - 1, stride), 1));
        TerrainSurvey.checkAxis(minChunkZ, Math.addExact(Math.multiplyExact(depth - 1, stride), 1));
        this.stride = stride;
        this.minX = minChunkX;
        this.minZ = minChunkZ;
        this.width = width;
        this.depth = depth;
        cells = new Sample[Math.multiplyExact(width, depth)];
    }

    public synchronized void accept(Sample sample) {
        long dx = (long) (sample.x() >> 4) - minX, dz = (long) (sample.z() >> 4) - minZ;
        if (sample.source() != source || (sample.x() & 15) != 8
                || (sample.z() & 15) != 8 || dx < 0 || dz < 0 || dx % stride != 0 || dz % stride != 0
                || dx / stride >= width || dz / stride >= depth) {
            throw new IllegalArgumentException("Expected " + source + " chunk center inside the region");
        }
        int i = (int) (dz / stride) * width + (int) (dx / stride);
        if (cells[i] == null) {
            cells[i] = sample;
            received++;
        } else if (!cells[i].equals(sample)) {
            throw new IllegalStateException("Conflicting snapshots at " + sample.x() + "," + sample.z());
        }
    }

    public synchronized int missing() {
        return cells.length - received;
    }

    /** 输入齐全后才比较；空结果表示没有满足本次面积和中心条件的候选，并非仍在等待。 */
    public Optional<Site> select(long seed, int radius, int minReachable, Predicate<Sample> eligibleCenter) {
        return select(seed, radius, minReachable, eligibleCenter, ignored -> 0);
    }

    Optional<Site> select(long seed, int radius, int minReachable, Predicate<Sample> eligibleCenter,
                          ToIntFunction<Sample> uncertainty) {
        if (missing() != 0) throw new IllegalStateException("Incomplete survey");
        if (radius < 0 || 2L * radius >= Math.min(width, depth)) throw new IllegalArgumentException("Invalid border");
        int side = radius * 2 + 1;
        if (minReachable < 1 || minReachable > side * side) throw new IllegalArgumentException("Invalid area");
        Site best = null;
        int bestRisk = Integer.MAX_VALUE;
        long bestTie = 0;
        int[] queue = new int[side * side], distances = new int[side * side];
        for (int z = radius; z < depth - radius; z++) {
            for (int x = radius; x < width - radius; x++) {
                Sample center = cells[z * width + x];
                if (!center.dryCandidate() || !eligibleCenter.test(center)) continue;
                var site = score(center, (z - radius) * width + x - radius, side, queue, distances);
                if (site.reachable() < minReachable) continue;
                int risk = uncertainty.applyAsInt(center);
                if (best != null) {
                    if (site.reachable() < best.reachable()) continue;
                    if (site.reachable() == best.reachable()) {
                        if (site.totalSteps() > best.totalSteps()) continue;
                        if (site.totalSteps() == best.totalSteps() && risk > bestRisk) continue;
                    }
                }
                long tie = SeedResolver.derive(seed, "village/" + center.x() + "/" + center.z());
                if (best != null && site.reachable() == best.reachable() && site.totalSteps() == best.totalSteps()
                        && risk == bestRisk && tie <= bestTie) continue;
                best = site;
                bestRisk = risk;
                bestTie = tie;
            }
        }
        return Optional.ofNullable(best);
    }

    // 这里只估计可达样点和绕行距离；区块中心之间可直连不代表整条路已通过净空与坡度验收。
    private Site score(Sample center, int origin, int side, int[] queue, int[] distance) {
        Arrays.fill(distance, -1);
        queue[0] = queue.length / 2;
        distance[queue[0]] = 0;
        int tail = 1;
        long steps = 0;
        for (int head = 0; head < tail; head++) {
            int id = queue[head], x = id % side, z = id / side;
            Sample here = cells[origin + z * width + x];
            steps += distance[id];
            for (Side direction : DIRECTIONS) {
                int nx = x + direction.dx(), nz = z + direction.dz();
                if (nx < 0 || nz < 0 || nx >= side || nz >= side) continue;
                int next = nz * side + nx;
                if (distance[next] >= 0) continue;
                Sample other = cells[origin + nz * width + nx];
                if (!other.dryCandidate() || Math.abs((long) here.floorY() - other.floorY()) > 16L * stride) continue;
                distance[next] = distance[id] + 1;
                queue[tail++] = next;
            }
        }
        return new Site(center, tail, steps);
    }
}
