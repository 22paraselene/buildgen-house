package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import org.junit.jupiter.api.Test;

class TerrainSampleCacheTest {
    private static final TerrainSampleCache.Scope SCOPE_A=new TerrainSampleCache.Scope("minecraft:overworld:-1","standard","rev/3",2);
    private static final TerrainSampleCache.Scope SCOPE_B=new TerrainSampleCache.Scope("minecraft:overworld:-2","standard","rev/3",2);
    private static final TerrainSampleCache.BiomeLookup NO_BIOME=(x,y,z)->Optional.empty();

    private static TerrainSurvey.Sample sample(int x,int z,int y,TerrainSurvey.Source source,Optional<Holder<Biome>> biome){
        return new TerrainSurvey.Sample(x,z,y,y,biome,source,true);
    }
    private static Holder<Biome> biome(net.minecraft.resources.ResourceKey<Biome> key){
        return OverworldFixture.VANILLA.lookupOrThrow(Registries.BIOME).getOrThrow(key);
    }

    @Test void cachedTopBlockUsesTheSameVerticalQuartAsDirectPrediction(){
        var w=OverworldFixture.create(42L);
        var source=w.generator().getBiomeSource();
        var h=w.height();int y=h.getMinBuildHeight();
        assertTrue(TerrainSurvey.biomeAt(w.generator(),w.state(),h,8,y-1,8).isEmpty());
        assertTrue(TerrainSurvey.biomeAt(w.generator(),w.state(),h,8,h.getMaxBuildHeight(),8).isEmpty());
        for(int top=y;top<h.getMaxBuildHeight();top+=4){
            var expected=source.getNoiseBiome(2,net.minecraft.core.QuartPos.fromBlock(top),2,w.state().sampler());
            assertEquals(expected,TerrainSurvey.biomeAt(w.generator(),w.state(),h,8,top,8).orElseThrow());
        }
    }

    @Test
    void roadAndExactKeepPrecisionAndRefreshVillageBiome(){
        var plains=biome(Biomes.PLAINS);var river=biome(Biomes.RIVER);
        var roadCalls=new AtomicInteger();var exactCalls=new AtomicInteger();
        var biomeCalls=new AtomicInteger();var geoms=new ArrayList<String>();
        BiFunction<Integer,Integer,TerrainSurvey.Sample> road=(x,z)->{
            roadCalls.incrementAndGet();
            if(x==24)return sample(x,z,70,TerrainSurvey.Source.ROAD_ESTIMATE,Optional.of(plains));
            return sample(x,z,65,TerrainSurvey.Source.NOISE_COLUMN,Optional.of(plains));
        };
        BiFunction<Integer,Integer,TerrainSurvey.Sample> exactFn=(x,z)->{
            exactCalls.incrementAndGet();
            return new TerrainSurvey.Sample(x,z,75,68,Optional.of(plains),TerrainSurvey.Source.NOISE_COLUMN,true);
        };
        TerrainSampleCache.BiomeLookup lookup=(x,y,z)->{
            biomeCalls.incrementAndGet();geoms.add(x+","+y+","+z);
            return Optional.of(x==48?river:plains);
        };
        var cache=new TerrainSampleCache(SCOPE_A,32,road,exactFn,lookup);
        // Road estimate is returned only by road(); exact must invoke the exact supplier.
        var estimate=cache.road(24,24);
        assertEquals(TerrainSurvey.Source.ROAD_ESTIMATE,estimate.source());
        var exactSample=cache.exact(24,24);
        assertEquals(TerrainSurvey.Source.NOISE_COLUMN,exactSample.source());
        assertEquals(75,exactSample.surfaceY());assertEquals(68,exactSample.floorY());
        assertEquals(1,exactCalls.get());
        // Exact cache hit is numeric exact and re-queries biome at the stored original village surface height (75-1=74).
        var exactHit=cache.exact(24,24);
        assertEquals(75,exactHit.surfaceY());assertEquals(68,exactHit.floorY());
        assertEquals(TerrainSurvey.Source.NOISE_COLUMN,exactHit.source());
        assertTrue(geoms.contains("24,74,24"));
        assertEquals(1,exactCalls.get());
        // Road exact fallback (NOISE_COLUMN) is reused numerically by exact, but road's cached plains biome is not handed to village.
        var roadExact=cache.road(48,24);
        assertEquals(TerrainSurvey.Source.NOISE_COLUMN,roadExact.source());
        assertEquals(plains,roadExact.biome().orElseThrow());
        assertEquals(plains,cache.road(48,24).biome().orElseThrow());
        var villageReuse=cache.exact(48,24);
        assertEquals(TerrainSurvey.Source.NOISE_COLUMN,villageReuse.source());
        assertEquals(65,villageReuse.surfaceY());
        assertEquals(river,villageReuse.biome().orElseThrow());
        assertTrue(geoms.contains("48,64,24"));
        assertEquals(1,exactCalls.get(),"exact must reuse the exact road fallback without a second raw exact read");
        var s=cache.stats();
        assertEquals(2,roadCalls.get());assertEquals(1,exactCalls.get());
        assertEquals(2,s.exactHits());assertEquals(1,s.roadExactReuseHits());
        assertEquals(1,s.roadHits());assertEquals(2,s.entries());
    }

    @Test
    void isolatedScopesAndBoundedPerCoordinateLru(){
        var rawA=new AtomicInteger();var rawB=new AtomicInteger();
        BiFunction<Integer,Integer,TerrainSurvey.Sample> roadA=(x,z)->{rawA.incrementAndGet();return sample(x,z,70,TerrainSurvey.Source.ROAD_ESTIMATE,Optional.empty());};
        BiFunction<Integer,Integer,TerrainSurvey.Sample> roadB=(x,z)->{rawB.incrementAndGet();return sample(x,z,90,TerrainSurvey.Source.ROAD_ESTIMATE,Optional.empty());};
        BiFunction<Integer,Integer,TerrainSurvey.Sample> exact=(x,z)->sample(x,z,71,TerrainSurvey.Source.NOISE_COLUMN,Optional.empty());
        var a=new TerrainSampleCache(SCOPE_A,3,roadA,exact,NO_BIOME);
        var b=new TerrainSampleCache(SCOPE_B,3,roadB,exact,NO_BIOME);
        assertNotEquals(a.scope(),b.scope());
        assertEquals(70,a.road(24,24).floorY());
        assertEquals(90,b.road(24,24).floorY());
        assertEquals(1,rawA.get());assertEquals(1,rawB.get());
        // access refreshes LRU order on an independent small cache: 24,48,72 then touch 24, insert 96 evicts 48.
        var lruRaw=new AtomicInteger();
        var lru=new TerrainSampleCache(SCOPE_A,3,(x,z)->{lruRaw.incrementAndGet();return sample(x,z,70,TerrainSurvey.Source.ROAD_ESTIMATE,Optional.empty());},exact,NO_BIOME);
        lru.road(24,24);lru.road(48,24);lru.road(72,24);lru.road(24,24);lru.road(96,24);
        assertEquals(3,lru.stats().entries());assertEquals(1,lru.stats().evictions());
        int before=lruRaw.get();
        assertEquals(70,lru.road(24,24).floorY());assertEquals(before,lruRaw.get());
        assertEquals(70,lru.road(72,24).floorY());assertEquals(before,lruRaw.get());
        assertEquals(70,lru.road(48,24).floorY());assertEquals(before+1,lruRaw.get(),"evicted coordinate is recomputed");
        // Road+exact for one column share one LRU entry.
        var c=new TerrainSampleCache(SCOPE_A,2,roadA,(x,z)->sample(x,z,71,TerrainSurvey.Source.NOISE_COLUMN,Optional.empty()),NO_BIOME);
        c.exact(24,24);c.road(24,24);
        assertEquals(1,c.stats().entries());
        assertEquals(1,c.stats().exactIndependentRawReads());
        assertEquals(0,c.stats().exactUpgradesFromRoadEstimate());
        // Default hard cap is 1504 coordinates per cache/world.
        var cap=new TerrainSampleCache(SCOPE_A,(x,z)->sample(x,z,64,TerrainSurvey.Source.ROAD_ESTIMATE,Optional.empty()),exact,NO_BIOME);
        assertEquals(1504,cap.maxEntries());
        for(int i=0;i<1505;i++)cap.road(24+i*48,24);
        assertEquals(1504,cap.stats().entries());assertEquals(1504,cap.stats().peakEntries());assertEquals(1,cap.stats().evictions());
        cap.road(24+1504*48,24);
        assertTrue(cap.stats().entries()<=1504);
        assertEquals(1504,cap.stats().peakEntries());
        // close releases entries/flights; calls after close no longer retain samples.
        cap.close();
        var after=cap.stats();assertEquals(0,after.entries());assertEquals(0,after.peakEntries());assertEquals(0,after.flights());
        assertTrue(a.stats().entries()>0&&b.stats().entries()>0,"closing one world cache must not clear another");
    }

    @Test
    void expensiveComputeDoesNotHoldGlobalLockAndSameKeyIsCoalesced()throws Exception{
        var entered=new CountDownLatch(1);var release=new CountDownLatch(1);var keyCalls=new AtomicInteger();
        BiFunction<Integer,Integer,TerrainSurvey.Sample> road=(x,z)->{
            if(x==0&&z==0){keyCalls.incrementAndGet();entered.countDown();try{assertTrue(release.await(5,TimeUnit.SECONDS));}catch(InterruptedException e){Thread.currentThread().interrupt();throw new CancellationException();}}
            return sample(x,z,60,TerrainSurvey.Source.ROAD_ESTIMATE,Optional.empty());
        };
        BiFunction<Integer,Integer,TerrainSurvey.Sample> exact=(x,z)->sample(x,z,61,TerrainSurvey.Source.NOISE_COLUMN,Optional.empty());
        var cache=new TerrainSampleCache(SCOPE_A,64,road,exact,NO_BIOME);
        var pool=Executors.newFixedThreadPool(4);
        try{
            var first=pool.submit(()->cache.road(0,0));
            assertTrue(entered.await(5,TimeUnit.SECONDS));
            long t0=System.nanoTime();
            var other=cache.road(24,24); // must not wait for the blocked (0,0) supplier
            long elapsedMs=(System.nanoTime()-t0)/1_000_000;
            assertEquals(60,other.floorY());assertTrue(elapsedMs<1000,"independent key was blocked by expensive compute: "+elapsedMs+"ms");
            var second=pool.submit(()->cache.road(0,0));
            Thread.sleep(50);
            assertEquals(1,keyCalls.get(),"same-coordinate road flight must be coalesced");
            release.countDown();
            assertEquals(60,first.get(5,TimeUnit.SECONDS).floorY());
            assertEquals(60,second.get(5,TimeUnit.SECONDS).floorY());
            assertEquals(1,keyCalls.get());
            var stats=cache.stats();assertEquals(2,stats.entries());assertEquals(0,stats.flights());
        }finally{
            release.countDown();pool.shutdownNow();
        }
    }

    @Test
    void concurrentMixedRoadAndExactRemainPreciseAndBounded()throws Exception{
        int coords=24,threads=16,rounds=6;
        var roadCalls=new AtomicInteger();var exactCalls=new AtomicInteger();
        BiFunction<Integer,Integer,TerrainSurvey.Sample> road=(x,z)->{roadCalls.incrementAndGet();return sample(x,z,70,TerrainSurvey.Source.ROAD_ESTIMATE,Optional.empty());};
        BiFunction<Integer,Integer,TerrainSurvey.Sample> exact=(x,z)->{exactCalls.incrementAndGet();return sample(x,z,72,TerrainSurvey.Source.NOISE_COLUMN,Optional.empty());};
        var cache=new TerrainSampleCache(SCOPE_A,64,road,exact,NO_BIOME);
        var pool=Executors.newFixedThreadPool(threads);var gate=new CountDownLatch(1);
        var futures=new ArrayList<java.util.concurrent.Future<Boolean>>();
        for(int t=0;t<threads;t++){
            final int offset=t;
            futures.add(pool.submit(()->{
                gate.await();
                for(int r=0;r<rounds;r++)for(int c=0;c<coords;c++){
                    int idx=(c+offset+r)%coords;int x=24+idx*48,z=24+idx*48;
                    var roadSample=cache.road(x,z);
                    var exactSample=cache.exact(x,z);
                    if(roadSample.floorY()!=70||roadSample.source()!=TerrainSurvey.Source.ROAD_ESTIMATE)return false;
                    if(exactSample.floorY()!=72||exactSample.source()!=TerrainSurvey.Source.NOISE_COLUMN)return false;
                }
                return true;
            }));
        }
        gate.countDown();
        for(var f:futures)assertTrue(f.get(20,TimeUnit.SECONDS));
        pool.shutdownNow();
        var stats=cache.stats();
        assertEquals(coords,roadCalls.get(),"each coordinate road supplier runs once under flight coalescing");
        assertEquals(coords,exactCalls.get(),"each coordinate exact supplier runs once; road estimates never satisfy exact");
        assertEquals(coords,stats.entries());assertTrue(stats.peakEntries()<=64);assertTrue(stats.entries()<=64);
        assertEquals(0,stats.flights());
        assertEquals(coords,stats.exactUpgradesFromRoadEstimate());
        assertEquals(threads*rounds*coords,stats.exactLookups());
        assertEquals(coords,stats.exactRawReads());
    }

    @Test
    void failedComputeReleasesFlightAndCancellationPropagates(){
        var calls=new AtomicInteger();var failFirst=new java.util.concurrent.atomic.AtomicBoolean(true);
        BiFunction<Integer,Integer,TerrainSurvey.Sample> road=(x,z)->{
            calls.incrementAndGet();if(failFirst.getAndSet(false))throw new CancellationException("cancelled");
            return sample(x,z,63,TerrainSurvey.Source.ROAD_ESTIMATE,Optional.empty());
        };
        var cache=new TerrainSampleCache(SCOPE_A,8,road,(x,z)->sample(x,z,64,TerrainSurvey.Source.NOISE_COLUMN,Optional.empty()),NO_BIOME);
        assertThrows(CancellationException.class,()->cache.road(24,24));
        assertEquals(0,cache.stats().entries());assertEquals(0,cache.stats().flights());
        assertEquals(63,cache.road(24,24).floorY());assertEquals(2,calls.get());assertEquals(1,cache.stats().entries());
        cache.close();
        assertEquals(63,cache.road(96,24).floorY());
        assertEquals(3,calls.get(),"closed cache computes without retaining entries");
    }
}
