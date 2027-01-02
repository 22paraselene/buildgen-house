package com.buildgen.worldgen;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.BiFunction;
import net.minecraft.core.Holder;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;

/**
 * Bounded per-world terrain sample cache shared by formal road prediction and numbered village
 * exact prediction. One LRU entry per block-column coordinate, hard-capped at 1504 coordinates.
 * The map lock is held only for lookup/insertion/eviction; expensive terrain prediction runs
 * outside it, with single-flight coalescing per coordinate and precision.
 *
 * <p>Road hits return the stored formal road Sample (existing road-cache semantics). Exact requests
 * only accept an exact supplier result or an exact source ({@code NOISE_COLUMN}/{@code BASE_HEIGHT_WG})
 * produced by the road predictor; {@code ROAD_ESTIMATE} is never returned by {@link #exact(int,int)}.
 * On an exact cache hit or exact-source reuse the biome is re-queried at the original village
 * coordinate and stored surface height through {@link BiomeLookup}, so a road-cache tie biome is not
 * frozen into village exact results. The cache has no static coordinate storage and must be owned per
 * world/network using an isolated {@link Scope}; {@link #close()} clears all entries and flights.</p>
 */
final class TerrainSampleCache implements AutoCloseable {
    static final int DEFAULT_CAPACITY=1504;
    record Scope(String worldKey,String settingsKey,String revision,int samplerVersion){
        Scope {
            if(worldKey==null||worldKey.isBlank()||settingsKey==null||settingsKey.isBlank()
                    ||revision==null||revision.isBlank())throw new IllegalArgumentException("cache scope keys must be nonblank");
        }
    }
    @FunctionalInterface
    interface BiomeLookup {
        Optional<Holder<Biome>> at(int x,int y,int z);
    }
    record Stats(long roadLookups,long roadHits,long roadRawReads,long exactLookups,long exactHits,long exactRawReads,
                 long roadExactReuseHits,long exactUpgradesFromRoadEstimate,long exactIndependentRawReads,long exactOtherRawReads,
                 long evictions,int entries,int peakEntries,int maxEntries,int flights){}

    private static final class Entry {
        final long key;
        TerrainSurvey.Sample road,exact;
        boolean exactFromRoad;
        Entry(long key){this.key=key;}
    }

    private final Scope scope;
    private final int maxEntries;
    private final BiFunction<Integer,Integer,TerrainSurvey.Sample> roadFn,exactFn;
    private final BiomeLookup biomes;
    private final Object lock=new Object();
    private final LinkedHashMap<Long,Entry> lru;
    private final ConcurrentHashMap<Long,CompletableFuture<TerrainSurvey.Sample>> roadFlights=new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long,CompletableFuture<TerrainSurvey.Sample>> exactFlights=new ConcurrentHashMap<>();
    private final LongAdder roadLookups=new LongAdder(),roadHits=new LongAdder(),roadRawReads=new LongAdder();
    private final LongAdder exactLookups=new LongAdder(),exactHits=new LongAdder(),exactRawReads=new LongAdder();
    private final LongAdder roadExactReuseHits=new LongAdder(),exactUpgrades=new LongAdder(),exactIndependent=new LongAdder(),exactOther=new LongAdder();
    private final LongAdder evictions=new LongAdder();
    private final AtomicInteger peakEntries=new AtomicInteger();
    private volatile boolean closed;

    TerrainSampleCache(Scope scope,int maxEntries,
                       BiFunction<Integer,Integer,TerrainSurvey.Sample> road,
                       BiFunction<Integer,Integer,TerrainSurvey.Sample> exact,
                       BiomeLookup biomes){
        this.scope=Objects.requireNonNull(scope,"scope");
        if(maxEntries<1)throw new IllegalArgumentException("maxEntries must be positive");
        this.maxEntries=maxEntries;
        this.roadFn=Objects.requireNonNull(road,"road");
        this.exactFn=Objects.requireNonNull(exact,"exact");
        this.biomes=Objects.requireNonNull(biomes,"biomes");
        this.lru=new LinkedHashMap<>(Math.min(maxEntries,256),.75f,true);
    }
    TerrainSampleCache(Scope scope,BiFunction<Integer,Integer,TerrainSurvey.Sample> road,
                       BiFunction<Integer,Integer,TerrainSurvey.Sample> exact,BiomeLookup biomes){
        this(scope,DEFAULT_CAPACITY,road,exact,biomes);
    }
    Scope scope(){return scope;}
    int maxEntries(){return maxEntries;}

    TerrainSurvey.Sample road(int x,int z){
        if(Thread.currentThread().isInterrupted())throw new CancellationException();
        roadLookups.increment();
        if(closed)return Objects.requireNonNull(roadFn.apply(x,z),"road sample");
        long key=ChunkPos.asLong(x,z);
        TerrainSurvey.Sample cached=cachedRoad(key);
        if(cached!=null)return cached;
        var flight=new CompletableFuture<TerrainSurvey.Sample>();
        var prior=roadFlights.putIfAbsent(key,flight);
        if(prior!=null)return await(prior);
        try{
            cached=cachedRoad(key);
            if(cached!=null){flight.complete(cached);return cached;}
            roadRawReads.increment();
            TerrainSurvey.Sample sample=Objects.requireNonNull(roadFn.apply(x,z),"road sample");
            putRoad(key,sample);
            flight.complete(sample);
            return sample;
        }catch(Throwable failure){
            flight.completeExceptionally(failure);
            if(failure instanceof RuntimeException runtime)throw runtime;
            if(failure instanceof Error error)throw error;
            throw new IllegalStateException(failure);
        }finally{
            roadFlights.remove(key,flight);
        }
    }

    TerrainSurvey.Sample exact(int x,int z){
        if(Thread.currentThread().isInterrupted())throw new CancellationException();
        exactLookups.increment();
        if(closed)return Objects.requireNonNull(exactFn.apply(x,z),"exact sample");
        long key=ChunkPos.asLong(x,z);
        TerrainSurvey.Sample cached=cachedExact(key);
        if(cached!=null)return refreshedExact(cached,x,z);
        var flight=new CompletableFuture<TerrainSurvey.Sample>();
        var prior=exactFlights.putIfAbsent(key,flight);
        if(prior!=null)return refreshedExact(await(prior),x,z);
        try{
            cached=cachedExact(key);
            if(cached!=null){flight.complete(cached);return refreshedExact(cached,x,z);}
            boolean hadEstimate,hadNoRoad;
            synchronized(lock){
                Entry entry=lru.get(key);
                hadEstimate=entry!=null&&entry.road!=null&&entry.road.source()==TerrainSurvey.Source.ROAD_ESTIMATE;
                hadNoRoad=entry==null||entry.road==null;
            }
            exactRawReads.increment();
            TerrainSurvey.Sample sample=Objects.requireNonNull(exactFn.apply(x,z),"exact sample");
            putExact(key,sample);
            if(hadEstimate)exactUpgrades.increment();
            else if(hadNoRoad)exactIndependent.increment();
            else exactOther.increment();
            flight.complete(sample);
            return sample;
        }catch(Throwable failure){
            flight.completeExceptionally(failure);
            if(failure instanceof RuntimeException runtime)throw runtime;
            if(failure instanceof Error error)throw error;
            throw new IllegalStateException(failure);
        }finally{
            exactFlights.remove(key,flight);
        }
    }

    private TerrainSurvey.Sample cachedRoad(long key){
        synchronized(lock){
            Entry entry=lru.get(key);
            if(entry==null||entry.road==null)return null;
            roadHits.increment();
            return entry.road;
        }
    }
    private TerrainSurvey.Sample cachedExact(long key){
        synchronized(lock){
            Entry entry=lru.get(key);
            if(entry==null||entry.exact==null)return null;
            exactHits.increment();
            if(entry.exactFromRoad)roadExactReuseHits.increment();
            return entry.exact;
        }
    }
    private void putRoad(long key,TerrainSurvey.Sample sample){
        synchronized(lock){
            if(closed)return;
            Entry entry=lru.get(key);
            if(entry==null){entry=new Entry(key);lru.put(key,entry);evictLocked();}
            entry.road=sample;
            if(isExactSource(sample.source())&&entry.exact==null){entry.exact=sample;entry.exactFromRoad=true;}
            peakEntries.accumulateAndGet(lru.size(),Math::max);
        }
    }
    private void putExact(long key,TerrainSurvey.Sample sample){
        synchronized(lock){
            if(closed)return;
            Entry entry=lru.get(key);
            if(entry==null){entry=new Entry(key);lru.put(key,entry);evictLocked();}
            entry.exact=sample;
            entry.exactFromRoad=false;
            peakEntries.accumulateAndGet(lru.size(),Math::max);
        }
    }
    private void evictLocked(){
        while(lru.size()>maxEntries){
            var iterator=lru.entrySet().iterator();iterator.next();iterator.remove();evictions.increment();
        }
    }
    private TerrainSurvey.Sample refreshedExact(TerrainSurvey.Sample stored,int x,int z){
        if(stored.biome().isEmpty())return stored;
        Optional<Holder<Biome>> biome=biomes.at(x,stored.surfaceY()-1,z);
        if(biome==null)biome=Optional.empty();
        return new TerrainSurvey.Sample(x,z,stored.surfaceY(),stored.floorY(),biome,stored.source(),stored.valid());
    }
    private static boolean isExactSource(TerrainSurvey.Source source){
        return source==TerrainSurvey.Source.NOISE_COLUMN||source==TerrainSurvey.Source.BASE_HEIGHT_WG;
    }
    private static TerrainSurvey.Sample await(CompletableFuture<TerrainSurvey.Sample> flight){
        try{return flight.join();}
        catch(CompletionException exception){
            Throwable cause=exception.getCause();
            if(cause instanceof RuntimeException runtime)throw runtime;
            if(cause instanceof Error error)throw error;
            throw exception;
        }
    }

    synchronized Stats stats(){
        int entries;int peak;
        synchronized(lock){entries=lru.size();peak=peakEntries.get();}
        return new Stats(roadLookups.sum(),roadHits.sum(),roadRawReads.sum(),exactLookups.sum(),exactHits.sum(),exactRawReads.sum(),
                roadExactReuseHits.sum(),exactUpgrades.sum(),exactIndependent.sum(),exactOther.sum(),evictions.sum(),
                entries,peak,maxEntries,roadFlights.size()+exactFlights.size());
    }

    void clear(){
        synchronized(lock){lru.clear();}
        roadLookups.reset();roadHits.reset();roadRawReads.reset();exactLookups.reset();exactHits.reset();exactRawReads.reset();
        roadExactReuseHits.reset();exactUpgrades.reset();exactIndependent.reset();exactOther.reset();evictions.reset();peakEntries.set(0);
    }

    @Override public void close(){
        closed=true;
        clear();
        roadFlights.clear();exactFlights.clear();
    }
}