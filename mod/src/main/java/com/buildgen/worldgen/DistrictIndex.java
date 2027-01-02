package com.buildgen.worldgen;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;

/** Per-world, non-locatable index. Cache eviction never changes ownership or eligibility. */
final class DistrictIndex {
    private final long seed;
    private final RandomSpreadStructurePlacement spread;
    private final RandomSpreadStructurePlacement vanilla;
    private final Function<ChunkPos,Optional<VillageTrial.Published>> planner;
    private final Map<ChunkPos,VillageTrial.Published> positive=lru(16);
    private final Map<ChunkPos,Boolean> negative=lru(512);
    private final java.util.concurrent.ConcurrentMap<ChunkPos,java.util.concurrent.CompletableFuture<Optional<VillageTrial.Published>>> inFlight=new java.util.concurrent.ConcurrentHashMap<>();

    DistrictIndex(long seed, RandomSpreadStructurePlacement spread,
                  Function<ChunkPos,Optional<VillageTrial.Published>> planner) {
        this(seed,spread,null,planner);
    }

    DistrictIndex(long seed, RandomSpreadStructurePlacement spread, RandomSpreadStructurePlacement vanilla,
                  Function<ChunkPos,Optional<VillageTrial.Published>> planner) {
        this.seed=seed;
        this.spread=spread;
        this.vanilla=vanilla;
        this.planner=planner;
    }

    private static <V> Map<ChunkPos,V> lru(int limit) {
        return new LinkedHashMap<>(limit,.75f,true) {
            @Override protected boolean removeEldestEntry(Map.Entry<ChunkPos,V> eldest) { return size()>limit; }
        };
    }

    Optional<VillageTrial.Published> plan(ChunkPos anchor) {
        if (!spread.getPotentialStructureChunk(seed,anchor.x,anchor.z).equals(anchor)) return Optional.empty();
        synchronized (this) {
            var cached=positive.get(anchor);
            if (cached!=null) { LocateMetrics.hit(true); return Optional.of(cached); }
            if (negative.get(anchor)!=null) { LocateMetrics.hit(false); return Optional.empty(); }
        }
        // Only share pure planning, never a chunk task or server callback. A random draw must have one winner.
        var mine=new java.util.concurrent.CompletableFuture<Optional<VillageTrial.Published>>();
        var previous=inFlight.putIfAbsent(anchor,mine);
        if(previous!=null)return previous.join();
        try{
            var result=compute(anchor);mine.complete(result);return result;
        }catch(RuntimeException | Error failure){mine.completeExceptionally(failure);throw failure;}
        finally{inFlight.remove(anchor,mine);}
    }

    private Optional<VillageTrial.Published> compute(ChunkPos anchor){
        synchronized(this){
            var cached=positive.get(anchor);if(cached!=null)return Optional.of(cached);
            if(negative.containsKey(anchor))return Optional.empty();
        }
        var result=LocateMetrics.attempt(()-> {
            if (vanilla!=null && !candidates(vanilla,seed,anchor,PlainsPlanner.REFERENCE_RADIUS).isEmpty()) return Optional.empty();
            return planner.apply(anchor).filter(p->p.centerChunk().equals(anchor));
        },()-> { synchronized (this) { negative.put(anchor,true); } });
        if (result.isEmpty()) return result;
        synchronized (this) {
            var cached=positive.get(anchor);
            if (cached!=null) return Optional.of(cached);
            negative.remove(anchor);
            positive.put(anchor,result.orElseThrow());
        }
        return result;
    }

    Selection select(ChunkPos target, Function<ChunkPos,VillageTrial.Published> realStart) {
        var anchor=owner(spread,seed,target);
        if (anchor==null) return null;
        boolean remote=target.getChessboardDistance(anchor)>PlainsPlanner.REFERENCE_RADIUS;
        var plan=remote?plan(anchor).orElse(null):realStart.apply(anchor);
        if (plan==null || !plan.centerChunk().equals(anchor) || !plan.touches(target)) return null;
        return new Selection(target,plan,remote);
    }

    /** Authorization is created only for a touched slice on the validated dispatch path. */
    static final class Selection {
        private final ChunkPos target;
        private final VillageTrial.Published plan;
        private final boolean remote;

        private Selection(ChunkPos target,VillageTrial.Published plan,boolean remote) {
            this.target=target;
            this.plan=plan;
            this.remote=remote;
        }

        VillageTrial.Published plan() { return plan; }
        boolean remote() { return remote; }
        boolean isFor(ChunkPos pos) { return target.equals(pos); }
        TerrainGrade grade() { return plan.grades().get(target); }
    }

    static ChunkPos owner(RandomSpreadStructurePlacement spread,long seed,ChunkPos pos) {
        ChunkPos best=null;
        int bestDistance=PlainsPlanner.WORK_RADIUS+1;
        for (var p:candidates(spread,seed,pos,PlainsPlanner.WORK_RADIUS)) {
            int distance=p.getChessboardDistance(pos);
            if (distance<bestDistance || distance==bestDistance && p.toLong()<best.toLong()) {
                best=p;
                bestDistance=distance;
            }
        }
        return best;
    }

    static List<ChunkPos> candidates(RandomSpreadStructurePlacement spread,long seed,ChunkPos pos,int radius) {
        int size=spread.spacing();
        var result=new ArrayList<ChunkPos>();
        for (int z=Math.floorDiv(pos.z-radius,size);z<=Math.floorDiv(pos.z+radius,size);z++)
            for (int x=Math.floorDiv(pos.x-radius,size);x<=Math.floorDiv(pos.x+radius,size);x++) {
                var p=spread.getPotentialStructureChunk(seed,x*size,z*size);
                if (p.getChessboardDistance(pos)<=radius) result.add(p);
            }
        return result;
    }
}
