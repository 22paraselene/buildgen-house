package com.buildgen.worldgen;

import com.buildgen.geom.RectInt;
import com.buildgen.worldgen.TerrainSurvey.Sample;
import java.util.BitSet;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.structure.BuiltinStructureSets;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;

/** 每个世界、维度与配置快照各用一个实例。只提名，不认领、不加载区块。 */
public final class VillagePredictor {
    public enum Status { DISABLED, RECORDED, UNSUPPORTED, EXCLUDED, NO_BIOME, BUDGET, UNCERTAIN, NO_SITE, SELECTED }
    public enum ShorePreference { NONE, RIVER_BANK, SEA_COAST }
    public record Limits(int radiusChunks, int minReachable, int maxColumns, int minDistanceChunks,
                         ShorePreference shorePreference) {
        public Limits(int radiusChunks, int minReachable, int maxColumns, int minDistanceChunks) {
            this(radiusChunks,minReachable,maxColumns,minDistanceChunks,ShorePreference.NONE);
        }
        public Limits {
            if (shorePreference != ShorePreference.NONE) throw new IllegalArgumentException("Shore preference is reserved, not enabled");
            if (radiusChunks < 0 || minReachable < 1 || maxColumns < 1 || minDistanceChunks < 0)
                throw new IllegalArgumentException("Invalid survey limits");
            int side = Math.addExact(Math.multiplyExact(radiusChunks, 2), 1);
            if (minReachable > Math.multiplyExact(side, side)) throw new IllegalArgumentException("Impossible area");
        }
    }
    /** 中心坐标和最小间距按区块计，实际占地按方块半开矩形计。 */
    public record Reservation(ChunkPos center, RectInt footprint, int minDistanceChunks) {
        public Reservation(ChunkPos center, RectInt footprint) { this(center, footprint, 0); }
        public Reservation {
            if (minDistanceChunks < 0) throw new IllegalArgumentException("Negative spacing");
        }
    }
    public record Request(int cellX, int cellZ, boolean recorded, List<Reservation> neighbors) {
        public Request { neighbors = List.copyOf(neighbors); }
    }
    public record Result(Status status, Optional<VillageSurveyRegion.Site> site, Optional<PredictionGrid> grid,
                         int candidates, int mixed, int missing) {
        static Result skipped(Status status) {
            return new Result(status, Optional.empty(), Optional.empty(), 0, 0, 0);
        }
    }
    @FunctionalInterface
    interface Biomes { Holder<Biome> at(int x, int y, int z); }

    private final Limits limits;
    private final long seed;
    private final RandomSpreadStructurePlacement spread;
    private final Predicate<ChunkPos> allowed;
    private final Predicate<Holder<Biome>> allowedBiome;
    private final Biomes biomes;
    private final BiFunction<Integer, Integer, Sample> predict;
    private final Status skip;
    private final ConcurrentHashMap<Request, CompletableFuture<Result>> running = new ConcurrentHashMap<>();

    public static VillagePredictor create(ChunkGenerator generator, ChunkGeneratorStructureState state,
                                          LevelHeightAccessor height, boolean enabled, Limits limits) {
        var set = state.possibleStructureSets().stream().filter(h -> h.is(BuiltinStructureSets.VILLAGES))
                .map(Holder::value).findFirst();
        var source = generator.getBiomeSource();
        if (source.possibleBiomes().stream().allMatch(VillagePredictor::waterBiome)) set = Optional.empty();
        return new VillagePredictor(state.getLevelSeed(), set, state, enabled, limits,
                (x, y, z) -> source.getNoiseBiome(QuartPos.fromBlock(x), QuartPos.fromBlock(y),
                        QuartPos.fromBlock(z), state.randomState().sampler()),
                (x, z) -> TerrainSurvey.predict(generator, state.randomState(), height, x, z));
    }

    VillagePredictor(long seed, Optional<StructureSet> set, ChunkGeneratorStructureState state, boolean enabled,
                     Limits limits, Biomes biomes, BiFunction<Integer, Integer, Sample> predict) {
        this.seed = seed;
        this.limits = limits;
        this.biomes = biomes;
        this.predict = predict;
        spread = set.isPresent() && set.get().placement().getClass() == RandomSpreadStructurePlacement.class
                ? (RandomSpreadStructurePlacement) set.get().placement() : null;
        // 原版 possibleStructureSets 已与 BiomeSource.possibleBiomes 求交；不能用某个固定 Y 判死整格。
        skip = !enabled ? Status.DISABLED : set.isEmpty() ? Status.NO_BIOME : spread == null ? Status.UNSUPPORTED : null;
        allowed = p -> spread.applyInteractionsWithOtherStructures(state, p.x, p.z);
        allowedBiome = b -> !waterBiome(b) && set.orElseThrow().structures().stream()
                .anyMatch(e -> e.structure().value().biomes().contains(b));
    }

    static boolean waterBiome(Holder<Biome> biome) {
        return biome.is(BiomeTags.IS_OCEAN) || biome.is(BiomeTags.IS_RIVER);
    }

    /** 只合并在途同输入请求。由调用层保存决策；回调不持锁、不阻塞生成工作线程。 */
    public CompletionStage<Result> submit(Request request, Executor executor) {
        var future = new CompletableFuture<Result>();
        var prior = running.putIfAbsent(request, future);
        if (prior != null) return prior.minimalCompletionStage();
        future.whenComplete((result, error) -> running.remove(request, future));
        try {
            executor.execute(() -> {
                try { future.complete(evaluate(request)); }
                catch (Throwable error) { future.completeExceptionally(error); }
            });
        } catch (Throwable error) {
            future.completeExceptionally(error);
            if (error instanceof Error fatal) {
                throw fatal;
            }
        }
        return future.minimalCompletionStage();
    }

    private Result evaluate(Request request) {
        if (request.recorded()) return Result.skipped(Status.RECORDED);
        if (skip != null) return Result.skipped(skip);
        int x0 = Math.multiplyExact(request.cellX(), spread.spacing());
        int z0 = Math.multiplyExact(request.cellZ(), spread.spacing());
        int span = spread.spacing() - spread.separation();
        int r = limits.radiusChunks();
        TerrainSurvey.checkAxis(Math.subtractExact(x0, r), Math.addExact(span, 2 * r));
        TerrainSurvey.checkAxis(Math.subtractExact(z0, r), Math.addExact(span, 2 * r));
        // 用带盐的原版候选做一次频率门控，不把它当成村址，也不让多个候选反复掷频率。
        var anchor = spread.getPotentialStructureChunk(seed, x0, z0);
        if (!spread.applyAdditionalChunkRestrictions(anchor.x, anchor.z, seed)) return Result.skipped(Status.EXCLUDED);
        var possible = new BitSet();
        int left = x0 + span, right = x0, top = z0 + span, bottom = z0;
        for (int z = z0; z < z0 + span; z++) for (int x = x0; x < x0 + span; x++) {
            var center = new ChunkPos(x, z);
            if (conflicts(center, request.neighbors()) || !allowed.test(center)) continue;
            possible.set((z - z0) * span + x - x0);
            left = Math.min(left, x); right = Math.max(right, x);
            top = Math.min(top, z); bottom = Math.max(bottom, z);
        }
        if (possible.isEmpty()) return Result.skipped(Status.EXCLUDED);
        // 区域评分只访问区块中心。把未使用的半区块也纳入补边会额外预测一整行或一整列。
        var bounds = new RectInt((left-r)*16+8, (right+r)*16+9, (top-r)*16+8, (bottom+r)*16+9);
        var grid = PredictionGrid.sample(bounds, limits.maxColumns(), predict);
        if (grid.isEmpty()) return Result.skipped(Status.BUDGET);
        var region = VillageSurveyRegion.interpolated(left-r, top-r, right-left+1+2*r, bottom-top+1+2*r);
        int mixed = 0, missing = 0, candidates = 0;
        for (int z = top-r; z <= bottom+r; z++) for (int x = left-r; x <= right+r; x++) {
            int bx = x*16+8, bz = z*16+8;
            var h = grid.get().at(bx, bz);
            // 海河样本不作为陆地走廊支点；保留原始高度、干湿和群系供其他结构使用。
            boolean land = grid.get().land(bx,bz,h);
            if (h.mixed()) mixed++;
            if (h.missing()) missing++;
            Optional<Holder<Biome>> biome = Optional.empty();
            if (land && x >= left && x <= right && z >= top && z <= bottom
                    && possible.get((z - z0) * span + x - x0)) {
                // 村庄投影锚点是地面上方的首格，不是承托块；跨 quart 层时两者可能不同。
                biome = Optional.of(biomes.at(bx, h.groundY(), bz)).filter(allowedBiome);
                if (biome.isPresent()) candidates++;
            }
            region.accept(new Sample(bx, bz, h.groundY(), h.groundY(), biome, TerrainSurvey.Source.INTERPOLATED,
                    land));
        }
        var site = region.select(seed ^ anchor.toLong(), r, limits.minReachable(),
                s -> s.biome().isPresent(), grid.get()::uncertainty);
        Status status = site.isPresent() ? Status.SELECTED : missing > 0 ? Status.UNCERTAIN : Status.NO_SITE;
        return new Result(status, site, grid, candidates, mixed, missing);
    }

    private boolean conflicts(ChunkPos pos, List<Reservation> neighbors) {
        int r = limits.radiusChunks();
        if (neighbors.isEmpty()) return false;
        var area = new RectInt((pos.x-r)*16, (pos.x+r)*16+16, (pos.z-r)*16, (pos.z+r)*16+16);
        for (var neighbor : neighbors) if (conflicts(pos, area, limits.minDistanceChunks(), neighbor)) return true;
        return false;
    }

    static boolean conflicts(ChunkPos pos, RectInt area, long min, Reservation neighbor) {
        min = Math.max(min, neighbor.minDistanceChunks());
        long dx = (long) pos.x - neighbor.center().x, dz = (long) pos.z - neighbor.center().z;
        return area.intersects(neighbor.footprint())
                || (Math.abs(dx) < min && Math.abs(dz) < min && dx*dx + dz*dz < min*min);
    }
}
