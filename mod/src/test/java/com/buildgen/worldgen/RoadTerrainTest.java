package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.BuildingSite;
import com.buildgen.plan.GridPos;
import com.buildgen.plan.WorldIntent;
import com.buildgen.world.HousePlacer;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import com.buildgen.geom.CellSet.Cell;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import org.junit.jupiter.api.Test;

class RoadTerrainTest {
    static final RoadProfile.Materials STONE=new RoadProfile.Materials(
            "minecraft:stone_bricks","minecraft:stone_brick_slab","minecraft:stone_brick_stairs");
    private static final BlockSpec SUPPORT=BlockSpec.of("minecraft:stone");
    private static VillageWorks compile(VillageSkeleton.Plan plan,RoadNetwork.Result network,long seed,PredictionGrid grid) {
        return VillageWorks.compile(plan,network,new com.buildgen.style.PlainsStyleProfile(),
                com.buildgen.style.VanillaMaterialTags.DEFAULT,seed,SUPPORT,grid);
    }

    @Test void guardRailNeedsSupportedLedgeAndRealDrop() {
        assertNotNull(OverworldFixture.VANILLA);
        var tiles=new HashMap<Cell,RoadProfile.Tile>();
        for (int x=-8;x<=8;x++) tiles.put(new Cell(x,0),new RoadProfile.Tile(63,RoadProfile.Surface.FULL,null));
        var road=new RoadNetwork.Result(tiles,List.of());
        var out=new java.util.ArrayList<com.buildgen.plan.WorldIntent>();
        for (int outer:List.of(Integer.MIN_VALUE,64,60)) {
            var taken=new HashSet<Cell>();
            taken.add(new Cell(0,1));
            Roadside.segments(road,c->c.z()==1?64:c.z()==2?outer:Integer.MIN_VALUE,taken,out,BlockSpec.of("minecraft:oak_fence"),true,3);
            if (outer!=60) assertTrue(out.isEmpty());
        }
        assertTrue(out.size()>=2);
        for (var b:out) {
            assertEquals(1,b.pos().z()); assertNotEquals(0,b.pos().x());
            for (var d:Direction.Plane.HORIZONTAL) {
                var next=b.pos().offset(d.getStepX(),0,d.getStepZ());
                assertEquals(out.stream().anyMatch(o->o.pos().equals(next)),HousePlacer.toBlockState(b.state()).getValue(PipeBlock.PROPERTY_BY_DIRECTION.get(d)));
            }
        }
    }

    @Test void invalidNetworkIsNotConstructionInput() {
        var invalid=new RoadNetwork.Result(Map.of(),List.of("unresolved landing"));
        assertThrows(IllegalArgumentException.class,()->VillageGradePlan.roads(invalid));
        assertThrows(IllegalArgumentException.class,()->VillageBlocks.roads(invalid,STONE,SUPPORT));
        var empty=new VillageSkeleton.Plan(List.of(),List.of(),List.of(),List.of(),0,0);
        assertThrows(IllegalArgumentException.class,()->compile(empty,invalid,0,null));
    }

    @Test void publicSlicesPreserveAuthoredWritesEvenWithoutPaving() {
        int y=180;
        var floor=new GridPos(-1,y-1,0);
        var support=floor.offset(0,-1,0);
        var clear=floor.offset(0,1,0);
        var replaceable=new GridPos(0,y,0);
        var protectedCell=replaceable.offset(0,0,1);
        var masonry=BlockSpec.of("minecraft:polished_andesite");
        var features=List.of(new WorldIntent(floor,masonry,"fixture.public",0,false),
                new WorldIntent(support,BlockSpec.AIR,"fixture.public",0,false),
                new WorldIntent(clear,BlockSpec.AIR,"fixture.public",0,false),
                new WorldIntent(replaceable,masonry,"fixture.public",0,true),
                new WorldIntent(protectedCell,masonry,"fixture.public",0,true));
        var foundation=CellSet.of(new RectInt(-1,0,0,1));
        var projection=CellSet.of(new RectInt(-1,1,0,2));
        var site=new BuildingSite(null,features,foundation,projection,y,Direction.NORTH,foundation,foundation,foundation,List.of());
        var noRoads=new RoadNetwork.Result(Map.of(),List.of());
        var grade=VillageGradePlan.works(noRoads,List.of(),List.of(site),Map.of());
        var layout=new PublicSpaces.Layout(Map.of(),site.blocks());
        var blocks=VillageBlocks.works(grade,List.of(),noRoads,STONE,SUPPORT,layout);
        var west=new CarvedTerrainFixture(3,d->d).generate(-1,0);
        var east=new CarvedTerrainFixture(3,d->d).generate(0,0);
        var masonryState=HousePlacer.toBlockState(masonry);
        var supportState=HousePlacer.toBlockState(SUPPORT);
        var sentinel=Blocks.OBSIDIAN.defaultBlockState();
        var air=Blocks.AIR.defaultBlockState();
        var floorPos=position(features.get(0));
        var supportPos=position(features.get(1));
        var clearPos=position(features.get(2));
        var replacePos=position(features.get(3));
        var protectedPos=position(features.get(4));
        assertEquals(java.util.Set.of(west.getPos(),east.getPos()),blocks.chunks());
        assertEquals(List.of(new VillageBlocks.Write(supportPos,air,false),new VillageBlocks.Write(supportPos,supportState,true)),
                blocks.slice(west.getPos()).stream().filter(w->w.pos().equals(supportPos)).toList());
        assertEquals(List.of(new VillageBlocks.Write(replacePos,masonryState,true),new VillageBlocks.Write(protectedPos,masonryState,true)),
                blocks.slice(east.getPos()));
        west.setBlockState(floorPos,air,false);
        west.setBlockState(supportPos,sentinel,false);
        west.setBlockState(clearPos,sentinel,false);
        east.setBlockState(replacePos,air,false);
        east.setBlockState(protectedPos,sentinel,false);
        for (var chunk:List.of(east,west)) {
            assertEquals(ChunkStatus.SURFACE,chunk.getPersistedStatus());
            var slice=VillageBlocks.combine(chunk.getPos(),blocks);
            assertEquals(blocks.slice(chunk.getPos()),slice.slice(chunk.getPos()));
            assertTrue(slice.afterCarvers(chunk)>0);
            assertEquals(0,slice.afterCarvers(chunk));
        }
        assertEquals(masonryState,west.getBlockState(floorPos));
        assertEquals(supportState,west.getBlockState(supportPos));
        assertTrue(west.getBlockState(clearPos).isAir());
        assertEquals(masonryState,east.getBlockState(replacePos));
        assertEquals(sentinel,east.getBlockState(protectedPos));
    }

    @Test void farmFrontageNeedsDryLandAndLevelAccess() {
        var village=new VillageSkeleton.Plan(List.of(),List.of(),List.of(),List.of(),0,0);
        var tiles=new HashMap<Cell,RoadProfile.Tile>();
        for (int x=-20;x<=20;x++) tiles.put(new Cell(x,0),new RoadProfile.Tile(63,RoadProfile.Surface.FULL,null));
        var road=new RoadNetwork.Result(tiles,List.of());
        var grid=PredictionGrid.sample(new RectInt(-24,25,-24,25),4,(x,z)->new TerrainSurvey.Sample(
                x,z,64,64,java.util.Optional.empty(),TerrainSurvey.Source.NOISE_COLUMN,true)).orElseThrow();
        assertTrue(FarmPlots.parcels(village,road,grid).isEmpty());
        var origin=new com.buildgen.plan.GridPos(0,63,-6);
        var site=BuildingSiteTest.generate(BuildingSiteTest.context("small_farm",3,Direction.NORTH,origin));
        var exit=site.approach().difference(site.landing()).iterator().next();
        site=site.translate(-exit.x(),0,-5-exit.z());
        var plot=new VillageSkeleton.Plot(new VillageSkeleton.Request("small_farm",VillageSkeleton.Role.HOUSE),site,
                site.projection().union(site.approach()).bounds().orElseThrow(),new com.buildgen.plan.GridPos(0,64,-5),new com.buildgen.plan.GridPos(0,64,0));
        village=new VillageSkeleton.Plan(List.of(),List.of(),List.of(plot),List.of(),0,0);
        var parcels=FarmPlots.parcels(village,road,grid);
        var center=new VillageSkeleton.Plot(new VillageSkeleton.Request("meeting_point",VillageSkeleton.Role.CENTER),
                site,plot.bounds(),plot.exit(),plot.access());
        for (int rise:List.of(0,12)) {
            var landmark=new VillageSkeleton.Plot(new VillageSkeleton.Request("church",VillageSkeleton.Role.LANDMARK),
                    site.translate(0,rise,0),plot.bounds(),plot.exit().offset(0,rise,0),plot.access().offset(0,rise,0));
            var sample=new VillageSkeleton.Plan(List.of(),List.of(),List.of(center,landmark),List.of(),0,0);
            var reserved=FarmPlots.exclusions(sample).getLast();
            if (rise==0) assertEquals(plot.bounds(),reserved);
            else assertTrue(reserved.area()>plot.bounds().area());
        }
        assertTrue(FarmPlots.plant(parcels,road,grid,3,c->Integer.MIN_VALUE).isEmpty());
        var fields=FarmPlots.plant(parcels,road,grid,3,c->64);
        assertFalse(fields.isEmpty());
        for (int jobs=0;jobs<=2;jobs++) {
            var limited=VillageWorks.limitJobs(fields,jobs);
            assertTrue(limited.stream().mapToInt(f->f.composters().size()).sum()<=jobs);
            assertEquals(fields.stream().map(FarmPlots.Field::crops).toList(),limited.stream().map(FarmPlots.Field::crops).toList());
        }
        var used=new HashSet<Cell>();
        for (var f:fields) {
            var cells=VillageWorks.columns(f);
            assertTrue(cells.size()<RoadTerrainView.fieldBounds(f).area());
            for (var c:cells) assertTrue(used.add(c) && !tiles.containsKey(c));
        }
        var wet=PredictionGrid.sample(new RectInt(-24,25,-24,25),4,(x,z)->new TerrainSurvey.Sample(
                x,z,64,60,java.util.Optional.empty(),TerrainSurvey.Source.NOISE_COLUMN,true)).orElseThrow();
        assertTrue(FarmPlots.parcels(village,road,wet).isEmpty());
        var steep=PredictionGrid.sample(new RectInt(-24,25,-24,25),4,(x,z)->new TerrainSurvey.Sample(
                x,z,80+x,80+x,java.util.Optional.empty(),TerrainSurvey.Source.NOISE_COLUMN,true)).orElseThrow();
        assertTrue(FarmPlots.parcels(village,road,steep).isEmpty());
        tiles.replaceAll((c,t)->new RoadProfile.Tile(63,RoadProfile.Surface.SLAB,null));
        assertTrue(FarmPlots.plant(parcels,new RoadNetwork.Result(tiles,List.of()),grid,3,c->64).isEmpty());
    }

    @Test void roadSlicesPreserveNegativeCoordinatesAndSurfaceStates() {
        assertNotNull(OverworldFixture.VANILLA);
        var section=RoadProfile.compile(new com.buildgen.plan.GridPos(-18,65,-1),new com.buildgen.plan.GridPos(18,75,4),
                3,RoadProfile.Mode.MIXED,(x,z)->70+x*.28).orElseThrow();
        var result=new RoadNetwork.Result(section.tiles(),List.of());
        var works=VillageBlocks.roads(result,STONE,SUPPORT);
        var chunks=new HashSet<ChunkPos>();
        for (var c:section.tiles().keySet()) chunks.add(new ChunkPos(c.x()>>4,c.z()>>4));
        assertTrue(chunks.size()>1);
        int count=0;
        for (var pos:chunks) for (var w:works.slice(pos)) {
            var p=w.pos();
            assertEquals(pos,new ChunkPos(p));
            var tile=section.tiles().get(new CellSet.Cell(p.getX(),p.getZ()));
            if (p.getY()==tile.blockY()) {
                assertEquals(HousePlacer.toBlockState(tile.spec(STONE)),w.state());
                count++;
            }
        }
        assertEquals(section.tiles().size(),count);
    }

    static void place(String name,String title,PredictionGrid grid,RoadNetwork.Result network,int missing) throws IOException {
        run(name,title,grid,network,missing,null);
    }

    static void joint(String name,String title,PredictionGrid grid,RoadNetwork.Result network,VillageSkeleton.Plan plan) throws IOException {
        run(name,title,grid,network,plan.missing().size(),plan);
    }

    private static void run(String name,String title,PredictionGrid grid,RoadNetwork.Result network,int missing,VillageSkeleton.Plan plan) throws IOException {
        boolean synthetic=!name.startsWith("seed-");
        long seed=synthetic ? 42 : Long.parseLong(name.substring(5).split("-density-",2)[0]);
        var joint=plan==null ? null : compile(plan,network,seed,grid);
        var materials=joint==null ? RoadPalette.resolve(new com.buildgen.style.PlainsStyleProfile(),
                com.buildgen.style.VanillaMaterialTags.DEFAULT,seed) : joint.materials();
        var grade=joint==null ? VillageGradePlan.roads(network) : joint.grade();
        var field=grade.compile();
        var works=joint==null ? VillageBlocks.roads(network,materials,SUPPORT) : joint.blocks();
        var columns=CellSet.builder();
        for (var c:network.tiles().keySet()) columns.add(new RectInt(c.x(),c.x()+1,c.z(),c.z()+1));
        if (plan!=null) for (var plot:plan.plots()) columns.add(plot.bounds());
        if (joint!=null) for (var parcel:joint.farmSite().parcels()) {
            columns.add(parcel.boundary().bounds().orElseThrow());
            if (name.contains("-density-")) for (var plot:plan.plots()) if (plot.request().role()==VillageSkeleton.Role.LANDMARK)
                assertTrue(parcel.boundary().intersection(CellSet.of(plot.bounds().expand(10))).isEmpty());
        }
        var box=columns.build().bounds().orElseThrow().expand(plan==null?12:8);
        var wanted=new HashSet<>(field.keySet());
        for (int z=box.z0()>>4;z<=(box.z1()-1)>>4;z++) for(int x=box.x0()>>4;x<=(box.x1()-1)>>4;x++)
            wanted.add(new ChunkPos(x,z));
        var chunks=new HashMap<ChunkPos,ProtoChunk>();
        var beforePublic=new HashMap<BlockPos,BlockState>();
        int writes=0;
        for (var pos:wanted.stream().sorted(java.util.Comparator.comparingLong(ChunkPos::toLong).reversed()).toList()) {
            // 合成对照只改变路网下的参考地形，真实种子直接使用原版噪声。
            var reference=synthetic ? new TerrainGrade(pos,new RectInt(pos.getMinBlockX(),pos.getMaxBlockX()+1,
                    pos.getMinBlockZ(),pos.getMaxBlockZ()+1),(x,z)->grid.at(Math.clamp(x,-72,72),Math.clamp(z,-72,72)).groundY(),
                    0,80,96,.2) : null;
            var fixture=new CarvedTerrainFixture(seed,d -> new TerrainGradeTest.Blend(
                    synthetic ? new TerrainGradeTest.Blend(d,reference) : d,field.get(pos)));
            var chunk=fixture.generate(pos.x,pos.z);
            chunk.setPersistedStatus(ChunkStatus.CARVERS);
            Heightmap.primeHeightmaps(chunk,ChunkStatus.FINAL_HEIGHTMAPS);
            chunks.put(pos,chunk);
            if (joint!=null) capturePublicInputs(joint,chunk,beforePublic);
            writes+=works.apply(chunk);
            assertEquals(0,works.apply(chunk));
        }
        int buried=0,fluids=0;
        if (joint==null) assertEquals(network.tiles().size(),grade.size());
        for (var e:network.tiles().entrySet()) {
            var c=e.getKey(); var tile=e.getValue();
            var p=new BlockPos(c.x(),tile.blockY(),c.z());
            var chunk=chunks.get(new ChunkPos(p));
            assertEquals(tile.blockY()+1,grade.target(c.x(),c.z()));
            assertEquals(HousePlacer.toBlockState(tile.spec(materials)),chunk.getBlockState(p),p::toString);
            assertTrue(chunk.getBlockState(p.below()).blocksMotion(),p::toString);
            assertTrue(chunk.getBlockState(p.above()).isAir() && chunk.getBlockState(p.above(2)).isAir(),p::toString);
            int top=chunk.getHeight(Heightmap.Types.WORLD_SURFACE,c.x(),c.z());
            if (top>p.getY()) {
                buried++;
                if (!chunk.getBlockState(p.atY(top)).getFluidState().isEmpty()) fluids++;
            }
        }
        System.out.printf("ROAD_TERRAIN %s chunks=%d affected=%d tiles=%d writes=%d covered=%d fluidTop=%d%n",
                name,chunks.size(),field.size(),grade.size(),writes,buried,fluids);
        var label=(synthetic ? "合成坡面  /  "+title : "原版地形  /  "+seed)
                +(name.contains("-density-") ? "  ·  "+title : "")
                +(missing==0 ? "" : "  ·  缺 "+missing+" 处地块");
        if (joint==null) RoadTerrainView.render(name,label,chunks,network,materials);
        else {
            verifyBuildings(name,plan,joint,chunks,network,beforePublic);
            var planted=joint.plant(chunks);
            assertEquals(planted.fields(),joint.plant(chunks).fields());
            for (var farm:planted.fields()) for (var c:VillageWorks.columns(farm)) {
                var chunk=chunks.get(new ChunkPos(c.x()>>4,c.z()>>4));
                assertNull(grade.target(c.x(),c.z()));
                assertEquals(chunk.getHeight(Heightmap.Types.WORLD_SURFACE,c.x(),c.z())+1,farm.heights().get(c),c::toString);
            }
            for (var chunk:chunks.values()) {
                for (var w:planted.blocks().slice(chunk.getPos())) {
                    var p=w.pos();
                    int top=chunk.getHeight(Heightmap.Types.WORLD_SURFACE,p.getX(),p.getZ());
                    assertTrue(p.getY()==top || p.getY()==top+1,p::toString);
                    assertFalse(w.state().isAir());
                }
                planted.blocks().apply(chunk);
                assertEquals(0,planted.blocks().apply(chunk));
            }
            long jobs=chunks.keySet().stream().flatMap(pos->java.util.stream.Stream.concat(works.slice(pos).stream(),planted.blocks().slice(pos).stream()))
                    .filter(w->chunks.get(new ChunkPos(w.pos())).getBlockState(w.pos()).is(Blocks.COMPOSTER)).count();
            var crops=planted.fields().stream().mapToInt(f->f.crops().size()).sum();
            System.out.printf("DISTRICT %s fields=%d crops=%d jobs=%d%n",name,planted.fields().size(),crops,jobs);
            if (name.contains("-density-")) {
                assertFalse(planted.fields().isEmpty());
                if (name.endsWith("-6")) assertTrue(planted.fields().size()>=3,"Lost a farm frontage");
                assertTrue(planted.fields().stream().anyMatch(f->f.crops().size()>81 && f.water().size()>1),"Expected a large irrigated field");
                assertTrue(planted.fields().stream().anyMatch(f->new HashSet<>(f.heights().values()).size()>1));
                assertTrue(jobs>=1 && jobs<=2);
            }
            var decor=joint.furnish(chunks,planted);
            assertEquals(decor.features(),joint.furnish(chunks,planted).features());
            verifyStreet(name,joint,planted,decor,chunks);
            for (var farm:planted.fields()) verifyFarm(name,plan,network,chunks,farm);
            RoadTerrainView.village(name,label,chunks,network,plan,joint,planted.fields(),decor.features());
        }
    }

    private static void verifyStreet(String name,VillageWorks joint,VillageWorks.Planting planted,VillageWorks.Accessories decor,
                                     Map<ChunkPos,ProtoChunk> chunks) {
        var counts=new java.util.TreeMap<String,Integer>();
        var cells=new HashSet<BlockPos>();
        for (var b:decor.features()) {
            var p=new BlockPos(b.pos().x(),b.pos().y(),b.pos().z());
            assertTrue(cells.add(p),p::toString);
            assertNull(joint.grade().target(p.getX(),p.getZ()));
            assertTrue(joint.plan().plots().stream().noneMatch(s->s.bounds().contains(p.getX(),p.getZ())));
            assertTrue(planted.fields().stream().noneMatch(f->f.heights().containsKey(new Cell(p.getX(),p.getZ()))));
            var chunk=chunks.get(new ChunkPos(p));
            assertTrue(chunk.getBlockState(p).isAir());
            assertTrue(p.getY()>chunk.getHeight(Heightmap.Types.WORLD_SURFACE,p.getX(),p.getZ()));
            counts.merge(b.owner(),1,Integer::sum);
        }
        for (var chunk:chunks.values()) {
            decor.blocks().apply(chunk);
            assertEquals(0,decor.blocks().apply(chunk));
        }
        int lights=0;
        for (var b:decor.features()) {
            var p=new BlockPos(b.pos().x(),b.pos().y(),b.pos().z());
            var chunk=chunks.get(new ChunkPos(p));
            var state=chunk.getBlockState(p);
            assertEquals(HousePlacer.toBlockState(b.state()),state);
            if (state.getLightEmission()>0) {
                lights++;
                assertTrue(chunk.getBlockState(p.below()).isFaceSturdy(chunk,p.below(),Direction.UP,SupportType.CENTER),p::toString);
            }
            if (b.owner().equals("street.bench") && state.getBlock() instanceof StairBlock) {
                var front=p.relative(state.getValue(StairBlock.FACING).getOpposite());
                var at=chunks.get(new ChunkPos(front));
                assertTrue(at.getBlockState(front).isAir() && at.getBlockState(front.above()).isAir() && at.getBlockState(front.below()).blocksMotion(),p::toString);
            }
            if (state.getBlock() instanceof LeavesBlock) assertTrue(state.getValue(LeavesBlock.PERSISTENT));
        }
        System.out.printf("STREET %s lights=%d blocks=%s%n",name,lights,counts);
        if (name.contains("-density-")) {
            assertTrue(lights>0);
            assertTrue(counts.containsKey("street.waymark") && counts.containsKey("street.bench") && counts.containsKey("street.lamp"));
        }
    }

    private static void verifyFarm(String name,VillageSkeleton.Plan plan,RoadNetwork.Result roads,
                                   Map<ChunkPos,ProtoChunk> chunks,FarmPlots.Field farm) {
        var columns=VillageWorks.columns(farm);
        var all=new HashSet<>(columns);
        assertEquals(columns.size(),all.size());
        assertFalse(farm.crops().isEmpty());
        assertTrue(farm.path().contains(farm.entrance()));
        var entry=new BlockPos(farm.entrance().x(),farm.y(),farm.entrance().z());
        boolean connected=false;
        var walk=CellSet.builder();
        var boundary=CellSet.builder();
        var bounds=RoadTerrainView.fieldBounds(farm).expand(1);
        var occupied=CellSet.builder();
        for (var c:all) occupied.add(new RectInt(c.x(),c.x()+1,c.z(),c.z()+1));
        var outside=CellSet.of(bounds).difference(occupied.build()).floodFill4(bounds.x0(),bounds.z0());
        var varieties=new HashSet<Block>();
        assertEquals(all,farm.heights().keySet());
        for (var c:all) {
            var p=new BlockPos(c.x(),farm.heights().get(c),c.z());
            var chunk=chunks.get(new ChunkPos(p));
            var state=chunk.getBlockState(p);
            var soil=chunk.getBlockState(p.below());
            assertFalse(roads.tiles().containsKey(c));
            assertTrue(plan.plots().stream().noneMatch(plot->plot.bounds().contains(c.x(),c.z())));
            assertTrue(chunk.getBlockState(p.above()).isAir(),p::toString);
            assertTrue(chunk.getBlockState(p.below(2)).blocksMotion(),p::toString);
            var unit=new RectInt(c.x(),c.x()+1,c.z(),c.z()+1);
            if (farm.crops().contains(c)) {
                assertTrue(state.getBlock() instanceof CropBlock && soil.getValue(FarmBlock.MOISTURE)>0);
                varieties.add(state.getBlock());
                assertTrue(farm.water().stream().anyMatch(w->Math.abs(w.x()-c.x())<=4 && Math.abs(w.z()-c.z())<=4
                        && farm.heights().get(w)>=p.getY() && farm.heights().get(w)<=p.getY()+1),p::toString);
                walk.add(unit);
            } else if (farm.water().contains(c)) {
                assertTrue(soil.is(Blocks.WATER) && soil.getFluidState().isSource() && state.isAir());
            } else if (farm.fence().contains(c)) {
                assertTrue(state.getBlock() instanceof FenceBlock && soil.blocksMotion());
                boundary.add(unit);
            } else if (farm.path().contains(c)) {
                assertTrue(soil.blocksMotion() && state.isAir());
                walk.add(unit);
            } else assertTrue(state.is(Blocks.COMPOSTER) && soil.blocksMotion());
            boolean work=false;
            for (var d:Direction.Plane.HORIZONTAL) {
                var n=new Cell(c.x()+d.getStepX(),c.z()+d.getStepZ());
                if (p.equals(entry)) {
                    var tile=roads.tiles().get(n);
                    connected |= tile!=null && tile.blockY()+1==farm.y() && tile.surface()==RoadProfile.Surface.FULL;
                }
                if (farm.fence().contains(c)) assertEquals(farm.fence().contains(n) && farm.heights().get(n)==p.getY(),state.getValue(PipeBlock.PROPERTY_BY_DIRECTION.get(d)));
                else if (!p.equals(entry)) assertFalse(outside.contains(n.x(),n.z()),"Unenclosed field at "+p);
                if (farm.water().contains(c)) {
                    var q=p.below().relative(d);
                    assertTrue(chunks.get(new ChunkPos(q)).getBlockState(q).blocksMotion(),q::toString);
                }
                work |= farm.path().contains(n) && Math.abs(farm.heights().get(n)-p.getY())<=1;
            }
            if (farm.composters().contains(c)) assertTrue(work);
        }
        assertTrue(connected && walk.build().isConnected());
        assertEquals(1,varieties.size());
        var reached=new HashSet<Cell>();
        var queue=new java.util.ArrayDeque<Cell>();
        queue.add(farm.entrance()); reached.add(farm.entrance());
        while (!queue.isEmpty()) {
            var c=queue.remove();
            for (var d:Direction.Plane.HORIZONTAL) {
                var n=new Cell(c.x()+d.getStepX(),c.z()+d.getStepZ());
                if ((farm.path().contains(n)||farm.crops().contains(n)) && Math.abs(farm.heights().get(n)-farm.heights().get(c))<=1
                        && reached.add(n)) queue.add(n);
            }
        }
        assertEquals(farm.crops().size()+farm.path().size(),reached.size());
        System.out.printf("SLOPE %s %s %s%n",name,varieties,farm.heights().values().stream().mapToInt(v->v).summaryStatistics());
        var fence=boundary.build();
        assertTrue(fence.isConnected());
        System.out.printf("FIELD %s entrance=%s crops=%d water=%d fence=%d path=%d area=%d bounds=%s%n",
                name,entry,farm.crops().size(),farm.water().size(),farm.fence().size(),farm.path().size(),all.size(),RoadTerrainView.fieldBounds(farm));
    }

    private static void verifyBuildings(String name,VillageSkeleton.Plan plan,VillageWorks joint,
                                        Map<ChunkPos,ProtoChunk> chunks,RoadNetwork.Result roads,Map<BlockPos,BlockState> beforePublic) {
        int buildings=0,required=0,thresholds=0;
        assertEquals(plan.plots().size(),plan.plots().stream().map(VillageSkeleton.Plot::site).distinct().count());
        for (var plot:plan.plots()) {
            var role=plot.request().role();
            if (role==VillageSkeleton.Role.CENTER || role==VillageSkeleton.Role.PUBLIC) {
                assertTrue(joint.spaces().paving().keySet().stream().anyMatch(c->plot.bounds().contains(c.x(),c.z())),plot.request()::id);
                continue;
            }
            var site=plot.site();
            buildings++;
            for (var c:site.foundation()) assertEquals(site.groundY(),joint.grade().target(c.x(),c.z()),plot.request()::id);
            for (var block:site.blocks()) {
                var q=block.pos();var p=new BlockPos(q.x(),q.y(),q.z());
                var expected=HousePlacer.toBlockState(block.state());
                if (expected.is(Blocks.COMPOSTER) && (block.owner().equals("component.storage_cabinet")
                        || block.owner().equals("component.kitchen_cabinet"))) expected=Blocks.OAK_PLANKS.defaultBlockState();
                var actual=chunks.get(new ChunkPos(p)).getBlockState(p);
                assertTemplateReadback(block,expected,actual);
                if (!block.onlyIfReplaceable()) required++;
            }
            var exit=plot.exit();
            assertEquals(site.groundY(),exit.y());
            assertTrue(roads.tiles().containsKey(new CellSet.Cell(exit.x(),exit.z())));
            for (var c:site.approach()) {
                var p=new BlockPos(c.x(),site.groundY(),c.z());
                var chunk=chunks.get(new ChunkPos(p));
                assertTrue(chunk.getBlockState(p.below()).blocksMotion() && chunk.getBlockState(p).isAir()
                        && chunk.getBlockState(p.above()).isAir(),p::toString);
                thresholds++;
            }
        }
        verifyPublic(name,joint,chunks,beforePublic);
        System.out.printf("JOINT %s actual=%d required=%d thresholds=%d paving=%d features=%d missing=%s materials=%s%n",name,buildings,required,thresholds,joint.spaces().paving().size(),joint.spaces().features().size(),plan.missing(),joint.materials());
    }

    static void capturePublicInputs(VillageWorks works,ProtoChunk chunk,Map<BlockPos,BlockState> before) {
        for (var plot:works.plan().plots()) if (isPublic(plot)) for (var intent:plot.site().blocks()) {
            var p=position(intent);
            if (intent.onlyIfReplaceable() && chunk.getPos().equals(new ChunkPos(p))) before.put(p,chunk.getBlockState(p));
        }
    }

    static Map<VillageSkeleton.Plot,CellSet> verifyPublic(String name,VillageWorks works,Map<ChunkPos,ProtoChunk> chunks,
                                                          Map<BlockPos,BlockState> before) {
        var plots=works.plan().plots().stream().filter(RoadTerrainTest::isPublic).toList();
        assertEquals(plots.stream().flatMap(plot->plot.site().blocks().stream()).toList(),works.spaces().features(),
                "Published feature payload must be the complete authored sites");
        var roads=works.farmSite().roads().tiles();
        var paving=works.spaces().paving();
        var pavingColumns=CellSet.builder();
        for (var c:paving.keySet()) pavingColumns.add(new RectInt(c.x(),c.x()+1,c.z(),c.z()+1));
        var allPaving=pavingColumns.build();
        var writes=new HashMap<BlockPos,List<VillageBlocks.Write>>();
        for (var pos:chunks.keySet()) for (var w:works.blocks().slice(pos))
            writes.computeIfAbsent(w.pos(),p->new java.util.ArrayList<>()).add(w);
        var features=new HashMap<BlockPos,BlockState>();
        var reachable=new HashMap<VillageSkeleton.Plot,CellSet>();
        int authoredFloors=0,addedFloors=0;
        for (var plot:plots) {
            var site=plot.site();
            var id=plot.request().id();
            int y=site.groundY(),air=0,solid=0,conditional=0;
            var bells=new java.util.ArrayList<BlockPos>();
            var core=new HashSet<BlockState>();
            var floor=CellSet.builder();
            for (var c:site.foundation()) {
                var p=new BlockPos(c.x(),y-1,c.z());
                assertEquals(y,works.grade().target(c.x(),c.z()),p::toString);
                if (!stateAt(chunks,p).isAir()) assertTrue(stateAt(chunks,p.below()).blocksMotion(),p::toString);
            }
            for (var intent:site.blocks()) {
                var p=position(intent);
                var expected=HousePlacer.toBlockState(intent.state());
                assertNull(features.put(p,expected),intent::toString);
                if (expected.isAir()) air++; else solid++;
                var c=new Cell(p.getX(),p.getZ());
                if (!expected.isAir() && p.getY()>=y-1) assertFalse(roads.containsKey(c),intent::toString);
                var local=writes.getOrDefault(p,List.of());
                var authored=new VillageBlocks.Write(p,expected,intent.onlyIfReplaceable());
                assertTrue(local.contains(authored),()->"Missing authored write: "+intent+" in "+local);
                var actual=stateAt(chunks,p);
                if (intent.onlyIfReplaceable()) {
                    conditional++;
                    var source=before.get(p);
                    assertNotNull(source,intent::toString);
                    if (!source.canBeReplaced()) expected=source;
                }
                if (authored.state().isAir() && local.size()>1) {
                    assertEquals(2,local.size(),intent::toString);
                    assertEquals(authored,local.getFirst(),intent::toString);
                    var supplement=local.getLast();
                    if (p.getY()==y-1) {
                        assertEquals(y,paving.get(c),intent::toString);
                        assertFalse(supplement.onlyIfReplaceable(),intent::toString);
                        assertEquals(HousePlacer.toBlockState(BlockSpec.of(works.materials().full())),supplement.state(),intent::toString);
                    } else {
                        assertTrue(site.foundation().contains(c.x(),c.z()) || Integer.valueOf(y).equals(paving.get(c)),intent::toString);
                        assertEquals(y-2,p.getY(),intent::toString);
                        assertTrue(supplement.onlyIfReplaceable() && supplement.state().blocksMotion(),intent::toString);
                    }
                    if (!supplement.onlyIfReplaceable() || expected.canBeReplaced()) expected=supplement.state();
                } else assertEquals(List.of(authored),local,intent::toString);
                assertEquals(expected,actual,intent::toString);
                if (actual.getBlock() instanceof BellBlock) bells.add(p);
                if (!authored.state().isAir() && p.getY()==y-1) floor.add(new RectInt(c.x(),c.x()+1,c.z(),c.z()+1));
                if (!authored.state().isAir() && !actual.isAir() && p.getY()>=y) core.add(actual);
                if (intent.owner().equals("component.garden_bench") && actual.getBlock() instanceof StairBlock) {
                    var front=p.relative(actual.getValue(StairBlock.FACING).getOpposite());
                    assertTrue(clearStandingCell(chunks,front),intent::toString);
                }
            }
            assertTrue(solid>0,id);
            assertFalse(floor.build().isEmpty(),id);
            assertFalse(core.isEmpty(),id);
            switch (id) {
                case "garden" -> assertTrue(core.stream().anyMatch(s->s.getBlock() instanceof LeavesBlock),id);
                case "fountain" -> assertTrue(core.stream().anyMatch(s->s.getFluidState().isSource() && s.getBlock() instanceof LiquidBlock),id);
            }

            var localPaving=allPaving.intersection(CellSet.of(plot.bounds()));
            assertFalse(localPaving.isEmpty(),id);
            var terminal=plot.request().role()==VillageSkeleton.Role.CENTER ? plot.access() : plot.exit();
            assertEquals(y,terminal.y(),id);
            var levelRoad=CellSet.builder();
            for (var c:CellSet.of(plot.bounds().expand(2),new RectInt(terminal.x(),terminal.x()+1,terminal.z(),terminal.z()+1))) {
                var tile=roads.get(c);
                if (tile!=null && tile.surface()==RoadProfile.Surface.FULL && tile.blockY()==y-1) {
                    var p=new BlockPos(c.x(),y,c.z());
                    assertEquals(HousePlacer.toBlockState(tile.spec(works.materials())),stateAt(chunks,p.below()),p::toString);
                    assertTrue(clearStandingCell(chunks,p),p::toString);
                    levelRoad.add(new RectInt(c.x(),c.x()+1,c.z(),c.z()+1));
                }
            }
            var road=levelRoad.build();
            assertTrue(road.contains(terminal.x(),terminal.z()),id+" misses same-height street landing "+terminal);
            var clearEntry=CellSet.builder();
            for (var c:site.opening().union(site.landing()).union(site.approach()))
                if (clearStandingCell(chunks,new BlockPos(c.x(),y,c.z()))) clearEntry.add(new RectInt(c.x(),c.x()+1,c.z(),c.z()+1));
            var entry=clearEntry.build();
            var connected=localPaving.union(entry).union(road).floodFill4(terminal.x(),terminal.z());
            assertFalse(connected.intersection(entry).intersection(site.opening()).isEmpty(),id+" sealed off from the street");
            var connectedPaving=connected.intersection(localPaving);
            assertFalse(connectedPaving.isEmpty(),id+" has no reachable paving from the street");
            reachable.put(plot,connectedPaving);
            if (id.equals("meeting_point")) {
                assertEquals(1,bells.size(),id);
                var bell=bells.getFirst();
                assertTrue(bell.getY()>=y && bell.getY()<=y+2,()->"Bell outside standing reach at "+bell);
                var bellState=stateAt(chunks,bell);
                var facing=bellState.getValue(BellBlock.FACING);
                var attachment=bellState.getValue(BellBlock.ATTACHMENT);
                assertTrue(switch (attachment) {
                    case FLOOR -> bellSupport(chunks,bell,Direction.DOWN);
                    case CEILING -> bellSupport(chunks,bell,Direction.UP);
                    case SINGLE_WALL -> bellSupport(chunks,bell,facing);
                    case DOUBLE_WALL -> bellSupport(chunks,bell,facing) && bellSupport(chunks,bell,facing.getOpposite());
                },()->"Bell missing "+attachment+" support at "+bell);
                var strike=attachment==net.minecraft.world.level.block.state.properties.BellAttachType.DOUBLE_WALL
                        ? facing.getClockWise() : facing;
                for (var d:List.of(strike,strike.getOpposite())) {
                    var standing=bell.atY(y).relative(d);
                    assertTrue(connectedPaving.contains(standing.getX(),standing.getZ()),()->"Unreachable bell strike side "+standing);
                    assertTrue(clearStandingCell(chunks,standing),standing::toString);
                }
            }
            System.out.printf("PUBLIC_READBACK %s %s air=%d nonAir=%d conditional=%d paving=%d reachable=%d%n",
                    name,id,air,solid,conditional,localPaving.size(),connectedPaving.size());
        }
        for (var e:paving.entrySet()) {
            var c=e.getKey();
            var y=e.getValue();
            var p=new BlockPos(c.x(),y,c.z());
            assertFalse(roads.containsKey(c),p::toString);
            assertEquals(y,works.grade().target(c.x(),c.z()),p::toString);
            assertTrue(clearStandingCell(chunks,p),p::toString);
            var floor=features.get(p.below());
            if (floor!=null && !floor.isAir()) authoredFloors++;
            else {
                assertEquals(HousePlacer.toBlockState(BlockSpec.of(works.materials().full())),stateAt(chunks,p.below()),p::toString);
                addedFloors++;
            }
        }
        if (!plots.isEmpty()) assertTrue(authoredFloors+addedFloors>0);
        System.out.printf("PUBLIC_PAVING %s authored=%d supplemental=%d%n",name,authoredFloors,addedFloors);
        return Map.copyOf(reachable);
    }

    private static boolean isPublic(VillageSkeleton.Plot plot) {
        return plot.request().role()==VillageSkeleton.Role.CENTER || plot.request().role()==VillageSkeleton.Role.PUBLIC;
    }

    private static BlockPos position(WorldIntent b) { return new BlockPos(b.pos().x(),b.pos().y(),b.pos().z()); }

    private static boolean bellSupport(Map<ChunkPos,ProtoChunk> chunks,BlockPos bell,Direction towardSupport) {
        var base=bell.relative(towardSupport);
        var chunk=chunkAt(chunks,base);
        return chunk.getBlockState(base).isFaceSturdy(chunk,base,towardSupport.getOpposite(),SupportType.CENTER);
    }

    private static boolean clearStandingCell(Map<ChunkPos,ProtoChunk> chunks,BlockPos p) {
        return stateAt(chunks,p.below()).blocksMotion() && stateAt(chunks,p).isAir() && stateAt(chunks,p.above()).isAir();
    }

    private static BlockState stateAt(Map<ChunkPos,ProtoChunk> chunks,BlockPos p) {
        return chunkAt(chunks,p).getBlockState(p);
    }

    private static ProtoChunk chunkAt(Map<ChunkPos,ProtoChunk> chunks,BlockPos p) {
        var chunk=chunks.get(new ChunkPos(p));
        assertNotNull(chunk,()->"Missing written chunk for "+p);
        return chunk;
    }

    /**
     * Verifies the same replacement contract used by VillageBlocks.write instead of
     * trusting only the propagated feature list. AIR is an actual template output;
     * replaceable writes may preserve a non-replaceable source block.
     */
    private static void assertTemplateReadback(com.buildgen.plan.WorldIntent intent,
                                               net.minecraft.world.level.block.state.BlockState expected,
                                               net.minecraft.world.level.block.state.BlockState actual) {
        if (!intent.onlyIfReplaceable()) {
            assertEquals(expected,actual,intent::toString);
            return;
        }
        assertTrue(actual.equals(expected) || !actual.canBeReplaced(),
                () -> "replaceable template write lost its contract: expected="+expected+" actual="+actual+" intent="+intent);
    }
}
