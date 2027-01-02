package com.buildgen.worldgen;

import com.buildgen.geom.RectInt;
import com.buildgen.plan.GenerationRuntime;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import org.slf4j.LoggerFactory;

final class PlainsPlanner {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(PlainsPlanner.class);
    static final int INITIAL_SIDE = 4;
    static final int COMPACT_SIDE = 5;
    private static final int MAX_SIDE = 8;
    static final int MAX_COLUMNS = MAX_SIDE * MAX_SIDE;
    private static final int MAX_WINDOWS = MAX_SIDE - INITIAL_SIDE + 1;
    private static final int STALLED_WINDOWS = 2;
    static final int REFERENCE_RADIUS = 8;
    static final int WORK_RADIUS = 12;

    private PlainsPlanner() {}

    static Optional<VillageTrial.Published> prepare(NoiseBasedChunkGenerator generator, RandomState state,
            LevelHeightAccessor height, long worldSeed, ChunkPos anchor, Predicate<Holder<Biome>> allowed,
            GenerationRuntime runtime) {
        return prepare(generator, state, height, worldSeed, anchor, allowed, runtime, plan -> true);
    }

    static Optional<VillageTrial.Published> prepare(NoiseBasedChunkGenerator generator, RandomState state,
            LevelHeightAccessor height, long worldSeed, ChunkPos anchor, Predicate<Holder<Biome>> allowed,
            GenerationRuntime runtime, Predicate<VillageTrial.Published> ownsInfluence) {
        return prepare(generator, state, height, worldSeed, anchor, allowed, runtime, ownsInfluence, chunk -> true);
    }

    static Optional<VillageTrial.Published> prepare(NoiseBasedChunkGenerator generator, RandomState state,
            LevelHeightAccessor height, long worldSeed, ChunkPos anchor, Predicate<Holder<Biome>> allowed,
            GenerationRuntime runtime, Predicate<VillageTrial.Published> ownsInfluence, Predicate<ChunkPos> ownsChunk) {
        return prepare(generator,state,height,worldSeed,anchor,allowed,runtime,ownsInfluence,ownsChunk,null,worldSeed,false,VillageTrial.INPUT,List.of());
    }

    static Optional<VillageTrial.Published> prepare(NoiseBasedChunkGenerator generator,RandomState state,
             LevelHeightAccessor height,long worldSeed,ChunkPos anchor,Predicate<Holder<Biome>> allowed,
             GenerationRuntime runtime,Predicate<VillageTrial.Published> ownsInfluence,Predicate<ChunkPos> ownsChunk,
             java.util.concurrent.Executor details,long architectureSeed,boolean numbered,List<VillageSkeleton.Request> program,List<RectInt> exclusions) {
        var source = generator.getBiomeSource();
        long seed = VillageOrders.villageSeed(worldSeed,anchor);
        var shared=numbered?PlainsVillages.terrainCache(state):null;
        BiFunction<Integer, Integer, TerrainSurvey.Sample> predict = shared!=null
                ? (x,z) -> shared.exact(x,z)
                : (x, z) -> TerrainSurvey.predict(generator, state, height, x, z);
        return survey(anchor, allowed, (x, y, z) -> source.getNoiseBiome(QuartPos.fromBlock(x),
                        QuartPos.fromBlock(y), QuartPos.fromBlock(z), state.sampler()), predict)
                .flatMap(survey -> {
                    Consumer<String> diagnostics=message->LOG.debug("BuildGen plains rejected layout at {}: {}", anchor, message);
                    if(details!=null){
                        long start=System.nanoTime();
                        var requests=VillageOrders.assign(program);
                        var batch=VillageTrial.batch(VillageOrders.villageSeed(architectureSeed,anchor),runtime,requests,ownsChunk);
                        var reserved=new java.util.ArrayList<>(exclusions);
                        if(numbered && program==VillageTrial.INPUT)reserved.addAll(PlainsVillages.mainRoads(state,anchor));
                        batch.exclusions=List.copyOf(reserved);
                        batch.legacyFrontage=program!=VillageTrial.INPUT;
                        if(numbered)batch.numberPlacements();
                        return arrangePlanes(survey,batch,requests,predict,ownsInfluence,diagnostics).map(plane->{
                            LOG.info("Village plane {} plots={} elapsedMs={}",anchor,plane.outdoors().works().plan().plots().size(),(System.nanoTime()-start)/1000000);
                            return batch.schedule(plane,details);
                        });
                    }
                    return expand(survey,seed,runtime,program,predict,ownsInfluence,ownsChunk,diagnostics);
                });
    }

    static Optional<VillageTrial.Published> expand(VillagePredictor.Result initial, long seed,
            GenerationRuntime runtime, List<VillageSkeleton.Request> requests,
            BiFunction<Integer, Integer, TerrainSurvey.Sample> predict) {
        return expand(initial, seed, runtime, requests, predict, message -> {});
    }

    static Optional<VillageTrial.Published> expand(VillagePredictor.Result initial, long seed,
            GenerationRuntime runtime, List<VillageSkeleton.Request> requests,
            BiFunction<Integer, Integer, TerrainSurvey.Sample> predict, Consumer<String> diagnostics) {
        return expand(initial, seed, runtime, requests, predict, plan -> true, diagnostics);
    }

    static Optional<VillageTrial.Published> expand(VillagePredictor.Result initial, long seed,
            GenerationRuntime runtime, List<VillageSkeleton.Request> requests,
            BiFunction<Integer, Integer, TerrainSurvey.Sample> predict, Predicate<VillageTrial.Published> ownsInfluence,
            Consumer<String> diagnostics) {
        return expand(initial, seed, runtime, requests, predict, ownsInfluence, chunk -> true, diagnostics);
    }

    static Optional<VillageTrial.Published> expand(VillagePredictor.Result initial, long seed,
            GenerationRuntime runtime, List<VillageSkeleton.Request> requests,
            BiFunction<Integer, Integer, TerrainSurvey.Sample> predict, Predicate<VillageTrial.Published> ownsInfluence,
            Predicate<ChunkPos> ownsChunk, Consumer<String> diagnostics) {
        if (initial.status() != VillagePredictor.Status.SELECTED) return Optional.empty();
        var center = initial.site().orElseThrow().center();
        var anchor = new ChunkPos(center.x() >> 4, center.z() >> 4);
        var limit = buildableArea(anchor);
        var compact = insetArea(anchor, REFERENCE_RADIUS);
        var grid = initial.grid().orElseThrow().within(compact);
        if (!grid.isSquare(INITIAL_SIDE)) throw new IllegalArgumentException("Expected a 4×4 initial survey");
        var batch=VillageTrial.batch(seed,runtime,requests,ownsChunk);
        return arrange(initial,grid,compact,limit,anchor,batch,requests,predict,ownsInfluence,diagnostics);
    }

    static Optional<VillageTrial.Published> arrangePlanes(VillagePredictor.Result initial,VillageTrial.Batch batch,
            List<VillageSkeleton.Request> requests,BiFunction<Integer,Integer,TerrainSurvey.Sample> predict,
            Predicate<VillageTrial.Published> ownsInfluence,Consumer<String> diagnostics){
        if(initial.status()!=VillagePredictor.Status.SELECTED)return Optional.empty();
        var center=initial.site().orElseThrow().center();var anchor=new ChunkPos(center.x()>>4,center.z()>>4);
        var compact=insetArea(anchor,REFERENCE_RADIUS);var grid=initial.grid().orElseThrow().within(compact);
        if(!grid.isSquare(INITIAL_SIDE))throw new IllegalArgumentException("Expected a 4×4 initial survey");
        batch.usePlanes();
        return arrange(initial,grid,compact,buildableArea(anchor),anchor,batch,requests,predict,ownsInfluence,diagnostics);
    }

    private static Optional<VillageTrial.Published> arrange(VillagePredictor.Result initial,PredictionGrid grid,
            RectInt compact,RectInt limit,ChunkPos anchor,VillageTrial.Batch batch,List<VillageSkeleton.Request> requests,
            BiFunction<Integer,Integer,TerrainSurvey.Sample> predict,Predicate<VillageTrial.Published> ownsInfluence,
            Consumer<String> diagnostics){
        var minimum = requests.stream().filter(VillageSkeleton.Request::required).toList();
        var target = counts(requests);
        if (minimum.size() != requests.size()) {
            return growTarget(initial, grid, compact, limit, anchor, batch, minimum, requests, target,
                    predict, ownsInfluence, diagnostics);
        }
        boolean ordinaryCore = requests.size() > 1
                && requests.stream().filter(r -> r.role() == VillageSkeleton.Role.CENTER).count() == 1
                && requests.stream().allMatch(r -> !r.highland()
                        && (r.role() == VillageSkeleton.Role.CENTER || r.role() == VillageSkeleton.Role.HOUSE));
        for (int side = INITIAL_SIDE; ; side++) {
            String phase = side + "x" + side + " ";
            Consumer<String> log = detail -> diagnostics.accept(phase + detail);
            var survey = withGrid(initial, grid);
            var plan = (ordinaryCore ? batch.tryCore(survey, minimum, log) : batch.tryPlan(survey, true, log))
                    .filter(p -> valid(p, anchor, target, target, ownsInfluence, log));
            if (plan.isPresent() || side == MAX_SIDE) return plan.map(p->batch.finishStreets(p,
                    new PredictionGrid.Sampling((x,z)->measured(predict,x,z),p.survey().grid().orElseThrow()),log)
                    .filter(v->valid(v,anchor,target,target,ownsInfluence,log)).orElse(p));
            long started = System.nanoTime();
            try {
                // Small plans keep their original survey direction and construction window.
                grid = grid.grow(side < COMPACT_SIDE ? compact : limit, MAX_COLUMNS,
                        (x, z) -> measured(predict, x, z));
            } finally {
                LocateMetrics.survey(System.nanoTime() - started);
            }
        }
    }

    private static Optional<VillageTrial.Published> growTarget(VillagePredictor.Result initial, PredictionGrid grid,
            RectInt compact, RectInt limit, ChunkPos anchor, VillageTrial.Batch batch,
            List<VillageSkeleton.Request> minimum, List<VillageSkeleton.Request> requests,
            HashMap<VillageSkeleton.Request, Integer> target, BiFunction<Integer, Integer, TerrainSurvey.Sample> predict,
            Predicate<VillageTrial.Published> ownsInfluence, Consumer<String> diagnostics) {
        var required = counts(minimum);
        var sampling = new PredictionGrid.Sampling((x, z) -> measured(predict, x, z), grid);
        int referenceY = initial.site().orElseThrow().center().floorY();
        int ordinarySide = INITIAL_SIDE, stalled = 0;
        VillageTrial.Published best = null;
        List<VillageSkeleton.Request> pending = List.of();
        for (int window = 1; window <= MAX_WINDOWS; window++) {
            String phase = "window=" + window + " ";
            Consumer<String> log = detail -> diagnostics.accept(phase + detail);
            var survey = withGrid(initial, grid);
            boolean expandedVillage = best != null;
            if (best == null) {
                best = batch.tryCore(survey, minimum, log)
                        .filter(p -> valid(p, anchor, required, required, ownsInfluence, log)).orElse(null);
                if (best != null) pending = remaining(requests, best);
            }
            if (best != null && !pending.isEmpty()) {
                var updated = batch.extend(survey, best, pending, false, log)
                        .filter(p -> valid(p, anchor, required, target, ownsInfluence, log));
                if (updated.isPresent()) {
                    best = updated.orElseThrow();
                    pending = remaining(requests, best);
                    stalled = 0;
                } else if (expandedVillage) stalled++;
            }
            if ((best != null && pending.isEmpty()) || window == MAX_WINDOWS) break;

            long started = System.nanoTime();
            try {
                var next = pending.stream().anyMatch(r -> r.drivesStreetGrowth() && r.highland())
                        ? sampling.highland(grid, limit, referenceY, MAX_COLUMNS) : Optional.<PredictionGrid>empty();
                if (next.isEmpty() && stalled < STALLED_WINDOWS
                        && (best == null || pending.stream().anyMatch(r -> r.drivesStreetGrowth() && !r.highland()))) {
                    next = sampling.grow(grid, ordinarySide < COMPACT_SIDE ? compact : limit, MAX_COLUMNS);
                    if (next.isPresent()) ordinarySide++;
                }
                if (next.isEmpty()) break;
                grid = next.orElseThrow();
            } finally {
                LocateMetrics.survey(System.nanoTime() - started);
            }
        }

        if (best == null) return Optional.empty();
        var built = best.outdoors().works().plan().plots();
        if (built.stream().noneMatch(plot -> plot.request().highland())) {
            long size = built.stream().filter(plot -> plot.request().role() == VillageSkeleton.Role.HOUSE
                    || plot.request().role() == VillageSkeleton.Role.LANDMARK).count();
            // Freeze eligibility before trying any fallback so it cannot qualify another pending plot.
            var fallback = pending.stream().filter(r -> r.drivesStreetGrowth() && r.highland() && r.flatFallbackAfter() >= 0
                    && size > r.flatFallbackAfter()).toList();
            if (!fallback.isEmpty()) {
                Consumer<String> log = detail -> diagnostics.accept("flatFallback " + detail);
                var updated = batch.extend(withGrid(initial, grid), best, fallback, true, log)
                        .filter(p -> valid(p, anchor, required, target, ownsInfluence, log));
                if (updated.isPresent()) best = updated.orElseThrow();
            }
        }
        return Optional.of(batch.finishStreets(best,sampling,diagnostics)
                .filter(v->valid(v,anchor,required,target,ownsInfluence,diagnostics)).orElse(best));
    }

    private static VillagePredictor.Result withGrid(VillagePredictor.Result initial, PredictionGrid grid) {
        return new VillagePredictor.Result(initial.status(), initial.site(), Optional.of(grid),
                initial.candidates(), initial.mixed(), initial.missing());
    }

    private static List<VillageSkeleton.Request> remaining(List<VillageSkeleton.Request> requests, VillageTrial.Published p) {
        var built = plotCounts(p);
        return requests.stream().filter(r -> built.merge(r, -1, Integer::sum) < 0).toList();
    }

    private static boolean valid(VillageTrial.Published p, ChunkPos anchor,
            HashMap<VillageSkeleton.Request, Integer> required, HashMap<VillageSkeleton.Request, Integer> target,
            Predicate<VillageTrial.Published> ownsInfluence, Consumer<String> diagnostics) {
        String rejection;
        if (!p.centerChunk().equals(anchor)) rejection = "movedAnchor";
        else if (p.grades().keySet().stream().anyMatch(chunk -> outside(anchor, chunk))
                || p.workChunks().stream().anyMatch(chunk -> outside(anchor, chunk))) rejection = "workRadius";
        else {
            var built = plotCounts(p);
            if (required.entrySet().stream().anyMatch(e -> built.getOrDefault(e.getKey(), 0) < e.getValue()))
                rejection = "requiredPlots";
            else if (built.entrySet().stream().anyMatch(e -> target.getOrDefault(e.getKey(), 0) < e.getValue()))
                rejection = "unrequestedPlots";
            else if (!ownsInfluence.test(p)) rejection = "neighborOwnership";
            else return true;
        }
        diagnostics.accept(rejection);
        return false;
    }

    private static HashMap<VillageSkeleton.Request, Integer> plotCounts(VillageTrial.Published p) {
        return counts(p.outdoors().works().plan().plots().stream().map(VillageSkeleton.Plot::request).toList());
    }

    private static HashMap<VillageSkeleton.Request, Integer> counts(List<VillageSkeleton.Request> requests) {
        var counts = new HashMap<VillageSkeleton.Request, Integer>();
        for (var request : requests) counts.merge(request, 1, Integer::sum);
        return counts;
    }

    static RectInt buildableArea(ChunkPos anchor) {
        return insetArea(anchor, WORK_RADIUS);
    }

    private static RectInt insetArea(ChunkPos anchor, int radius) {
        return new RectInt((anchor.x - radius) * 16, (anchor.x + radius + 1) * 16,
                (anchor.z - radius) * 16, (anchor.z + radius + 1) * 16)
                .expand(-VillageGradePlan.DEFAULT_RADIUS);
    }

    private static TerrainSurvey.Sample measured(BiFunction<Integer, Integer, TerrainSurvey.Sample> predict, int x, int z) {
        LocateMetrics.column();
        var sample = predict.apply(x, z);
        if (!sample.valid()) LocateMetrics.uncertain();
        return sample;
    }

    static Optional<VillagePredictor.Result> survey(ChunkPos anchor, Predicate<Holder<Biome>> allowed,
            VillagePredictor.Biomes biomes, BiFunction<Integer, Integer, TerrainSurvey.Sample> predict) {
        long started = System.nanoTime();
        try {
            var sampling = new PredictionGrid.Sampling((x, z) -> measured(predict, x, z));
            int x = anchor.getMiddleBlockX(), z = anchor.getMiddleBlockZ(), step = PredictionGrid.STEP;
            var land = sampling.landAt(x, z);
            if (land.isEmpty()) return Optional.empty();
            var estimate = land.orElseThrow();
            int firstFree = estimate.groundY();
            var biome = biomes.at(x, firstFree, z);
            if (!allowed.test(biome)) return Optional.empty();

            // 通过锚点检查后仍按原 4×4 窗口提供布局支点；负侧多一格用于固定距离平局。
            var grid = sampling.grid(new RectInt(x - step - 1, x + step + 1,
                    z - step - 1, z + step + 1), INITIAL_SIDE * INITIAL_SIDE).orElseThrow();
            var center = new TerrainSurvey.Sample(x, z, firstFree, firstFree, Optional.of(biome),
                    TerrainSurvey.Source.INTERPOLATED, true);
            // The independent placement anchor must agree with the position used by /locate.
            var site = new VillageSurveyRegion.Site(center, 1, 0);
            return Optional.of(new VillagePredictor.Result(VillagePredictor.Status.SELECTED, Optional.of(site),
                    Optional.of(grid), 1, estimate.mixed() ? 1 : 0, 0));
        } finally {
            LocateMetrics.survey(System.nanoTime() - started);
        }
    }

    private static boolean outside(ChunkPos anchor, ChunkPos chunk) {
        return chunk.getChessboardDistance(anchor) > WORK_RADIUS;
    }
}
