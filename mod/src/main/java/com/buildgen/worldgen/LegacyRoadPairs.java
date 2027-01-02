package com.buildgen.worldgen;

import com.buildgen.geom.RectInt;
import com.buildgen.style.MaterialPalette;
import java.util.*;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.world.level.ChunkPos;

import static com.buildgen.worldgen.RuntimeRoads.*;
import com.buildgen.worldgen.RuntimeRoads.Endpoint;

/** Only replay endpoints already recorded in version 1 and 2 saves. */
final class LegacyRoadPairs {
    private LegacyRoadPairs() {}
    private static final int MAX_DISTANCE=1536;
    static Optional<RoadPublication> plan(String worldKey,String revision,VillageTrial.Published first,VillageTrial.Published second,
            RoadProfile.Materials materials,MaterialPalette palette,long seed,Predicate<ChunkPos> beforeNoise,
            java.util.function.BiFunction<Integer,Integer,TerrainSurvey.Sample> predict,List<RectInt> exclusions) {
        Objects.requireNonNull(beforeNoise);
        if(first.centerChunk().equals(second.centerChunk())
                || Math.hypot(first.centerPos().getX()-second.centerPos().getX(),first.centerPos().getZ()-second.centerPos().getZ())>MAX_DISTANCE)
            return Optional.empty();
        var a=first.outdoors().works();var b=second.outdoors().works();
        var ax=ports(a,b.plan().centerPlot().map(VillageSkeleton.Plot::access).orElse(null));
        var bx=ports(b,a.plan().centerPlot().map(VillageSkeleton.Plot::access).orElse(null));
        var protect=new ArrayList<RectInt>(exclusions);
        RuntimeRoads.protect(first,protect);RuntimeRoads.protect(second,protect);
        return connect(worldKey,revision,materials,palette,seed,beforeNoise,predict,protect,ax,bx,null,null);
    }

    static Optional<RoadPublication> tagged(String worldKey,String revision,Endpoint a,Endpoint b,
            RoadProfile.Materials materials,MaterialPalette palette,long seed,Predicate<ChunkPos> beforeNoise,
            java.util.function.BiFunction<Integer,Integer,TerrainSurvey.Sample> predict,List<RectInt> exclusions){
        if(!withinRange(a.anchor(),b.anchor()))return Optional.empty();
        var protect=new ArrayList<RectInt>(exclusions);a.reserve(protect);b.reserve(protect);
        return connect(worldKey,revision,materials,palette,seed,beforeNoise,predict,protect,
                 a.outlets(b.target(),protect),b.outlets(a.target(),protect),a,b);
    }

    private static Optional<RoadPublication> connect(String worldKey,String revision,RoadProfile.Materials materials,
            MaterialPalette palette,long seed,Predicate<ChunkPos> beforeNoise,
            java.util.function.BiFunction<Integer,Integer,TerrainSurvey.Sample> predict,List<RectInt> protect,
             List<InterRoadPlanner.Port> ax,List<InterRoadPlanner.Port> bx,Endpoint a,Endpoint b){
        return solveCandidates(predict,protect,ax,bx,a,b,road->{
            var pub=new RoadPublication(worldKey,revision);
            try { pub.publish(List.of(road),protect,materials,bridgeDesign(palette,seed)); }
            catch(IllegalArgumentException rejected) { return Optional.empty(); }
            return pub.chunks().stream().sorted(Comparator.comparingInt((ChunkPos c)->c.x).thenComparingInt(c->c.z)).allMatch(beforeNoise)
                    ?Optional.of(pub):Optional.empty();
        });
    }

    private static <T> Optional<T> solveCandidates(BiFunction<Integer,Integer,TerrainSurvey.Sample> predict,List<RectInt> protect,
            List<InterRoadPlanner.Port> ax,List<InterRoadPlanner.Port> bx,Endpoint a,Endpoint b,
            Function<InterRoadPlanner.Published,Optional<T>> accept) {
        var log=org.slf4j.LoggerFactory.getLogger(RuntimeRoads.class);
        log.info("Road outlets: {} / {}",ax.size(),bx.size());
        if(ax.isEmpty() || bx.isEmpty()) return Optional.empty();
        var ranked=pairs(ax,bx);
        var initial=ranked.stream().limit(InterRoadPlanner.MAX_ATTEMPTS).toList();
        if(initial.isEmpty()) return Optional.empty();
        var area=sampleArea(initial);
        var candidates=initial;
        var grid=InterRoadPlanner.Session.sample(area,predict,initial.getFirst().a.point(),initial.getFirst().b.point());
        if(grid.isEmpty()) return Optional.empty();
        log.info("Road survey columns={} local16={}",grid.get().columns().size(),grid.get().refinedColumns());
        for(var raw:candidates) {
            var pair=a==null?raw:new Pair(a.atGrade(raw.a,grid.get()),b.atGrade(raw.b,grid.get()),raw.distance);
            if(pair.a==null || pair.b==null){
                continue;
            }
            var result=InterRoadPlanner.solve(pair.a,pair.b,protect,grid.orElseThrow(),false);
            if(result.road().isEmpty()){
                log.info("Road rejected: {}",result.reason());
                continue;
            }
            var road=result.road().orElseThrow();
            if(!preservesJoin(road.tiles(),pair.a) || !preservesJoin(road.tiles(),pair.b)) continue;
            var accepted=accept.apply(road);
            if(accepted.isPresent())return accepted;
        }
        return Optional.empty();
    }

    private record Pair(InterRoadPlanner.Port a,InterRoadPlanner.Port b,double distance) {}
    private static List<Pair> pairs(List<InterRoadPlanner.Port> a,List<InterRoadPlanner.Port> b) {
        var out=new ArrayList<Pair>();
        for(var p:a) for(var q:b) {
            var from=p.point();var to=q.point();
            int dx=to.x()-from.x(), dz=to.z()-from.z();
            double d=Math.hypot(dx,dz);
            if(d>0 && d<=MAX_DISTANCE && dx*p.outward().getStepX()+dz*p.outward().getStepZ()>=0
                    && dx*q.outward().getStepX()+dz*q.outward().getStepZ()<=0) out.add(new Pair(p,q,d));
        }
        out.sort(Comparator.comparingDouble(Pair::distance));
        return out;
    }

    private static RectInt sampleArea(List<Pair> candidates) {
        int minX=Integer.MAX_VALUE,minZ=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,maxZ=Integer.MIN_VALUE;
        for(var c:candidates) for(var p:List.of(c.a.point(),c.b.point())) {
            minX=Math.min(minX,p.x());minZ=Math.min(minZ,p.z());maxX=Math.max(maxX,p.x());maxZ=Math.max(maxZ,p.z());
        }
        int margin=3*PredictionGrid.STEP;
        return new RectInt(minX-margin,maxX+margin+1,minZ-margin,maxZ+margin+1);
    }

}
