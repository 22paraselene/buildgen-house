package com.buildgen.worldgen;

import com.buildgen.geom.CellSet.Cell;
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
        var site=works.farmSite();
        var grid=site.grid();
        var xs=grid.columns().values().stream().mapToInt(TerrainSurvey.Sample::x).summaryStatistics();
        var zs=grid.columns().values().stream().mapToInt(TerrainSurvey.Sample::z).summaryStatistics();
        ToIntFunction<Cell> estimate=c->{
            int x=c.x(),z=c.z();
            if (x<xs.getMin() || x>xs.getMax() || z<zs.getMin() || z>zs.getMax() || works.grade().target(x,z)!=null)
                return Integer.MIN_VALUE;
            var h=grid.at(x,z);
            if (!grid.land(x,z,h)) return Integer.MIN_VALUE;
            var grade=grades.get(new ChunkPos(x>>4,z>>4));
            return grade==null?h.groundY():grade.estimate(x,z,h.groundY());
        };
        var fields=VillageWorks.limitJobs(FarmPlots.plant(site.parcels(),site.roads(),grid,site.seed(),estimate),site.remainingJobs());
        var streets=Roadside.prepare(works,fields,estimate);
        var keys=new HashSet<>(streets.chunks());
        for (var f:fields) for (var c:f.heights().keySet()) keys.add(new ChunkPos(c.x()>>4,c.z()>>4));
        return new OutdoorPlan(works,fields,streets,Set.copyOf(keys));
    }

    Slice fit(ProtoChunk chunk) {
        if (chunk.isUpgrading() || chunk.getPersistedStatus()!=ChunkStatus.SURFACE)
            throw new IllegalStateException("Expected a new chunk at the end of carving");
        var pos=chunk.getPos();
        if (!chunks.contains(pos)) return new Slice(works.blocks(),List.of(),List.of());
        var site=works.farmSite();
        var local=LocalFarms.fit(fields,pos,c->{
            requireLocal(pos,c);
            return VillageWorks.soil(chunk,c,Heightmap.Types.WORLD_SURFACE_WG);
        });
        var fixtures=streets.fit(pos,c->{
            requireLocal(pos,c);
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
