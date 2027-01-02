package com.buildgen.worldgen;

import com.buildgen.geom.CellSet.Cell;
import com.buildgen.plan.GenerationRuntime;
import com.buildgen.plan.WorldIntent;
import java.util.*;
import java.util.function.ToIntFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;

/** 规划只发布一次。每个施工任务仅持有自己的 ProtoChunk，绝不从缓存请求相邻地表。 */
record OutdoorPlan(VillageWorks works,List<FarmPlots.Field> fields,Roadside.Plan streets,Set<ChunkPos> chunks) {
    record Slice(VillageBlocks blocks,List<FarmPlots.Field> fields,List<WorldIntent> fixtures) {}

    static OutdoorPlan prepare(VillageWorks works,Map<ChunkPos,TerrainGrade> grades) {
        return prepare(works,grades,null);
    }

    static OutdoorPlan prepare(VillageWorks works,Map<ChunkPos,TerrainGrade> grades,GenerationRuntime runtime) {
        var site=works.farmSite();
        var grid=site.grid();
        var slope=estimatedGround(grid,works.grade(),grades);
        ToIntFunction<Cell> estimate=c->works.grade().target(c.x(),c.z())!=null ? Integer.MIN_VALUE : slope.applyAsInt(c);
        var fields=VillageWorks.limitJobs(FarmPlots.plant(site.parcels(),site.roads(),grid,site.seed(),estimate,slope),site.remainingJobs());
        var streets=Roadside.prepare(works,fields,estimate,runtime);
        var keys=new HashSet<>(streets.chunks());
        for (var f:fields) for (var c:f.heights().keySet()) keys.add(new ChunkPos(c.x()>>4,c.z()>>4));
        return new OutdoorPlan(works,fields,streets,Set.copyOf(keys));
    }

    // 硬占位列参与相邻坡度比较，但不作为可耕地或田门。
    static ToIntFunction<Cell> estimatedGround(PredictionGrid grid,VillageGradePlan works,Map<ChunkPos,TerrainGrade> grades) {
        var bounds=FarmPlots.support(grid);
        return c->{
            int x=c.x(),z=c.z();
            if (!bounds.contains(x,z)) return Integer.MIN_VALUE;
            var target=works.target(x,z);
            if (target!=null) return target;
            var h=grid.at(x,z);
            if (!grid.land(x,z,h)) return Integer.MIN_VALUE;
            var grade=grades.get(new ChunkPos(x>>4,z>>4));
            return grade==null?h.groundY():grade.estimate(x,z,h.groundY());
        };
    }

    Slice fit(ProtoChunk chunk) {
        if (chunk.isUpgrading() || chunk.getPersistedStatus()!=ChunkStatus.SURFACE)
            throw new IllegalStateException("Expected a new chunk at the end of carving");
        var pos=chunk.getPos();
        if (!chunks.contains(pos)) return new Slice(works.blocks(),List.of(),List.of());
        var site=works.farmSite();
        var road=chunk instanceof RoadSurfaceSlice.Holder holder ? holder.buildgen$roadSurface() : null;
        var local=LocalFarms.fit(fields,pos,c->{
            requireLocal(pos,c);
            if(road!=null && road.occupies(c.x(),c.z())) return Integer.MIN_VALUE;
            return VillageWorks.soil(chunk,c,Heightmap.Types.WORLD_SURFACE_WG);
        });
        var fixtures=streets.fit(pos,c->{
            requireLocal(pos,c);
            if(road!=null && road.occupies(c.x(),c.z()) && !site.roads().tiles().containsKey(c)) return Integer.MIN_VALUE;
            int top=chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG,c.x(),c.z());
            var p=new BlockPos(c.x(),top,c.z());
            var state=chunk.getBlockState(p);
            if (chunk.isOutsideBuildHeight(p.above(5)) || !state.isCollisionShapeFullBlock(chunk,p)
                    || state.hasBlockEntity() || !state.getFluidState().isEmpty()) return Integer.MIN_VALUE;
            for (int i=1;i<=5;i++) if (!chunk.getBlockState(p.above(i)).isAir()) return Integer.MIN_VALUE;
            return top+1;
        });
        for (var b:fixtures) requireLocal(pos,new Cell(b.pos().x(),b.pos().z()));
        for (var f:local) for (var c:f.heights().keySet()) requireLocal(pos,c);
        var planting=VillageBlocks.planting(local,site.fence(),site.seed());
        return new Slice(VillageBlocks.combine(pos,works.blocks(),planting,VillageBlocks.furniture(fixtures)),local,fixtures);
    }

    private static void requireLocal(ChunkPos pos,Cell c) {
        if ((c.x()>>4)!=pos.x || (c.z()>>4)!=pos.z) throw new IllegalArgumentException("Outside current chunk: "+c);
    }
}
