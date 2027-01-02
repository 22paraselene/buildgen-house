package com.buildgen.worldgen;

import com.buildgen.geom.CellSet;
import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.BuildingSite;
import com.buildgen.plan.GridPos;
import com.buildgen.plan.WorldIntent;
import java.util.Set;
import java.util.LinkedHashSet;
import com.buildgen.style.MaterialTags;
import com.buildgen.style.StyleProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.core.BlockPos;

/** 每村只解析一次 ROAD；道路、公共面与门前补铺共享同一份材料。 */
public record VillageWorks(VillageGradePlan grade, VillageBlocks blocks, PublicSpaces.Layout spaces,
                           RoadProfile.Materials materials, FarmSite farmSite,VillageSkeleton.Plan plan,
                           com.buildgen.style.MaterialPalette palette, VillageEntities entities) {
    public VillageWorks(VillageGradePlan grade, VillageBlocks blocks, PublicSpaces.Layout spaces,
                        RoadProfile.Materials materials, FarmSite farmSite, VillageSkeleton.Plan plan,
                        com.buildgen.style.MaterialPalette palette) {
        this(grade, blocks, spaces, materials, farmSite, plan, palette, VillageEntities.EMPTY);
    }
    public record Planting(VillageBlocks blocks,List<FarmPlots.Field> fields) {}
    public record FarmSite(List<FarmPlots.Parcel> parcels, RoadNetwork.Result roads, PredictionGrid grid,
                           long seed, BlockSpec fence, int remainingJobs) {}
    public static VillageWorks compile(VillageSkeleton.Plan plan, RoadNetwork.Result network,
                                       StyleProfile style, MaterialTags tags, long seed, BlockSpec support, PredictionGrid grid) {
        VillageGradePlan.requireCompleteRoads(network);
        var palette=com.buildgen.style.MaterialResolver.resolve(style,tags,seed);
        var materials=RoadPalette.resolve(style,tags,seed,palette);
        var sites=new ArrayList<BuildingSite>();
        var publicSites=new ArrayList<BuildingSite>();
        for (var plot:plan.plots()) {
            switch (plot.request().role()) {
                case HOUSE, LANDMARK -> {
                    var site=plot.site();
                    var exit=plot.exit();
                    if (site.groundY()!=exit.y() || !site.approach().contains(exit.x(),exit.z()))
                        throw new IllegalArgumentException("Road exit is not the building approach: "+plot.request().id());
                    requireLanding(network,exit);
                    requireLanding(network,plot.access());
                    sites.add(withoutDecorativeJobs(site));
                }
                case CENTER -> {
                    requireLanding(network,plot.access());
                    publicSites.add(plot.site());
                }
                case PUBLIC -> {
                    requireLanding(network,plot.exit());
                    requireLanding(network,plot.access());
                    publicSites.add(plot.site());
                }
                case JUNCTION -> throw new IllegalArgumentException("Junction is not a plot: "+plot.request().id());
            }
        }
        var spaces=PublicSpaces.plan(plan,network);
        var grade=VillageGradePlan.works(network,sites,publicSites,spaces.paving());
        var blocks=VillageBlocks.works(grade,sites,network,materials,support,spaces);
        var entities=VillageEntities.plan(plan,blocks,seed,style.id());
        var existing=java.util.stream.Stream.concat(sites.stream().flatMap(s->s.blocks().stream()),spaces.features().stream())
                .filter(b->b.state().id().equals("minecraft:composter")).limit(2).count();
        return new VillageWorks(grade,blocks,spaces,materials,new FarmSite(FarmPlots.candidates(plan,network,grid),network,grid,seed,palette.fence(),2-(int)existing),plan,palette,entities);
    }

    // 柜子模板的篮子、灰桶在原版环境会回退成农民工作站。村庄内改为无职业的木质收纳块。
    static BuildingSite withoutDecorativeJobs(BuildingSite site) {
        if (site.blocks().stream().noneMatch(VillageWorks::decorativeBin)) return site;
        var blocks=site.blocks().stream().map(b->decorativeBin(b) ? new WorldIntent(b.pos(),BlockSpec.of("minecraft:oak_planks"),
                b.owner(),b.priority(),b.onlyIfReplaceable()) : b).toList();
        return new BuildingSite(site.plan(),blocks,site.foundation(),site.projection(),site.groundY(),site.outward(),
                site.opening(),site.landing(),site.approach(),site.obstructions(),site.entities());
    }

    private static boolean decorativeBin(WorldIntent b) {
        return b.state().id().equals("minecraft:composter") && (b.owner().equals("component.kitchen_cabinet")
                || b.owner().equals("component.storage_cabinet"));
    }

    /** 仅消费本批已生成的地表；不向世界索取邻块，不向密度场回写田块高度。 */
    public Planting plant(Map<ChunkPos,ProtoChunk> chunks) {
        return plant(chunks,grade.compile());
    }

    Planting plant(Map<ChunkPos,ProtoChunk> chunks,Map<ChunkPos,TerrainGrade> grades) {
        var f=farmSite;
        var slope=OutdoorPlan.estimatedGround(f.grid(),grade,grades);
        var plots=FarmPlots.plant(f.parcels(),f.roads(),f.grid(),f.seed(),c->surface(chunks,c),slope);
        var planted=limitJobs(plots,f.remainingJobs());
        var planting=VillageBlocks.planting(planted,f.fence(),f.seed());
        return new Planting(planting,planted);
    }

    public record Accessories(VillageBlocks blocks,List<WorldIntent> features) {}

    public Accessories furnish(Map<ChunkPos,ProtoChunk> chunks,Planting planting) {
        var features=Roadside.plan(this,chunks,planting.fields());
        return new Accessories(VillageBlocks.furniture(features),features);
    }

    private int surface(Map<ChunkPos,ProtoChunk> chunks,CellSet.Cell c) {
        if (grade.target(c.x(),c.z())!=null) return Integer.MIN_VALUE;
        var chunk=chunks.get(new ChunkPos(c.x()>>4,c.z()>>4));
        if (chunk==null) return Integer.MIN_VALUE;
        return soil(chunk,c,Heightmap.Types.WORLD_SURFACE);
    }

    static int soil(ProtoChunk chunk,CellSet.Cell c,Heightmap.Types map) {
        int y=chunk.getHeight(map,c.x(),c.z());
        var p=new BlockPos(c.x(),y,c.z());
        var s=chunk.getBlockState(p);
        if (!(s.is(Blocks.GRASS_BLOCK)||s.is(Blocks.DIRT)||s.is(Blocks.COARSE_DIRT)||s.is(Blocks.PODZOL))) return Integer.MIN_VALUE;
        if (!chunk.getBlockState(p.below()).isCollisionShapeFullBlock(chunk,p.below()) || !chunk.getBlockState(p.above()).isAir()
                || !chunk.getBlockState(p.above(2)).isAir()) return Integer.MIN_VALUE;
        return y+1;
    }

    static List<FarmPlots.Field> limitJobs(List<FarmPlots.Field> fields,int remaining) {
        var out=new ArrayList<FarmPlots.Field>();
        for (var f:fields) {
            if (f.composters().size()<=remaining) { remaining-=f.composters().size(); out.add(f); continue; }
            var path=new LinkedHashSet<>(f.path());
            var kept=new LinkedHashSet<CellSet.Cell>();
            for (var c:f.composters()) {
                if (remaining>0) { kept.add(c); remaining--; } else path.add(c);
            }
            out.add(new FarmPlots.Field(f.y(),f.crops(),f.water(),f.fence(),Set.copyOf(path),f.entrance(),Set.copyOf(kept),f.heights()));
        }
        return List.copyOf(out);
    }

    static List<CellSet.Cell> columns(FarmPlots.Field field) {
        var cells=new ArrayList<>(field.crops());
        cells.addAll(field.fence()); cells.addAll(field.path()); cells.addAll(field.water()); cells.addAll(field.composters());
        return cells;
    }

    private static void requireLanding(RoadNetwork.Result network,GridPos at) {
        var tile=network.tiles().get(new CellSet.Cell(at.x(),at.z()));
        if (tile==null || tile.blockY()+1!=at.y() || tile.surface()!=RoadProfile.Surface.FULL)
            throw new IllegalArgumentException("Missing or conflicting road landing: "+at);
    }
}
