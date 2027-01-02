package com.buildgen.worldgen;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import net.minecraft.world.level.ChunkPos;

/** One in-flight edge. Timeout only releases generation; bind/commit still arbitrate late publication. */
final class RoadGate {
    private int minX,minZ,maxX,maxZ;
    private final CompletableFuture<Void> ready=new CompletableFuture<>();
    private final long timeoutMillis;
    private boolean armed;

    RoadGate(ChunkPos a,ChunkPos b){this(a,b,5000);}
    RoadGate(ChunkPos a,ChunkPos b,long timeoutMillis){
        this.timeoutMillis=timeoutMillis;
        minX=maxX=a.x;minZ=maxZ=a.z;
        include(a);include(b);
    }
    synchronized void include(ChunkPos endpoint){
        // Village extent + sampling margin, interpolation border and grade transition, in chunks.
        int pad=PlainsPlanner.WORK_RADIUS+(4*PredictionGrid.STEP+VillageGradePlan.DEFAULT_RADIUS+15)/16;
        minX=Math.min(minX,endpoint.x-pad);maxX=Math.max(maxX,endpoint.x+pad);
        minZ=Math.min(minZ,endpoint.z-pad);maxZ=Math.max(maxZ,endpoint.z+pad);
    }

    synchronized CompletableFuture<Void> dependency(ChunkPos centre,int radius){
        if(ready.isDone() || centre.x+radius<minX || centre.x-radius>maxX || centre.z+radius<minZ || centre.z-radius>maxZ)return null;
        if(!armed){
            armed=true;
            org.slf4j.LoggerFactory.getLogger(RoadGate.class).info("Road dependency before BIOMES: center={} radius={}",centre,radius);
            ready.completeOnTimeout(null,timeoutMillis,TimeUnit.MILLISECONDS);
        }
        return ready;
    }

    boolean finished(){return ready.isDone();}
    void release(){ready.complete(null);}
}
