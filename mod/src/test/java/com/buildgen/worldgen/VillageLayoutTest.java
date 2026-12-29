package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;
import com.buildgen.plan.BuildingSite;
import com.buildgen.plan.GridPos;
import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderSet;
import org.junit.jupiter.api.Test;

class VillageLayoutTest {
    private static final List<String> IDS = List.of("meeting_point","church","armorer","small_house");
    private static final List<String> NETWORK = List.of("meeting_point","church","armorer","library",
            "cartographer","fletcher","mason","small_house");
    private static BuildingSite building(String id,Direction facing) {
        return BuildingSiteTest.generate(BuildingSiteTest.context(id,3,facing,new GridPos(0,64,0)));
    }

    @Test
    void noSiteNeverBuilds() {
        assertTrue(VillageLayout.plan(VillagePredictor.Result.skipped(VillagePredictor.Status.NO_SITE),IDS,
                (id,facing) -> fail("No selected site")).isEmpty());
    }

    @Test
    void directConnectionCannotUseAStairOrTouchAnotherStreet() {
        var box = new com.buildgen.geom.RectInt(-22,23,-22,23);
        var grid = PredictionGrid.sample(box,4,(x,z) -> new TerrainSurvey.Sample(x,z,65,65,Optional.empty(),
                TerrainSurvey.Source.NOISE_COLUMN,true)).orElseThrow();
        var roads = new VillageRoads(grid,box);
        var p=new GridPos(0,65,0);
        var link=List.of(p.offset(-2,0,0),p.offset(-1,0,0),p);
        roads.publish(List.of(List.of(p)));
        assertTrue(roads.direct(link));
        roads.publish(List.of(List.of(p,p.offset(1,1,0))));
        assertFalse(roads.direct(link));
        var other=new VillageRoads(grid,box);
        other.publish(List.of(List.of(p),List.of(p.offset(-1,0,1))));
        assertFalse(other.direct(link));
    }

    @Test
    void aStarDetoursAndStopsAtPublicGrade() {
        var box = new com.buildgen.geom.RectInt(-22,23,-22,23);
        var grid = PredictionGrid.sample(box,4,(x,z) -> new TerrainSurvey.Sample(x,z,65,65,Optional.empty(),
                TerrainSurvey.Source.NOISE_COLUMN,true)).orElseThrow();
        var roads = new VillageRoads(grid,box);
        var obstacle = new com.buildgen.geom.RectInt(-3,4,-2,3);
        roads.reserve(obstacle);
        var target = new GridPos(11,65,0);
        roads.publish(List.of(List.of(target)));
        var start = List.of(new GridPos(-15,65,0),new GridPos(-14,65,0));
        var result = roads.connect(start,Direction.EAST,new com.buildgen.geom.RectInt(-16,-14,-1,2),false);
        assertFalse(result.isEmpty());
        var cells=result.stream().flatMap(List::stream).toList();
        assertTrue(cells.contains(target));
        assertTrue(cells.stream().noneMatch(p -> obstacle.contains(p.x(),p.z())));
        assertTrue(cells.stream().anyMatch(p -> Math.abs(p.z())>=4));
        roads.reserve(new com.buildgen.geom.RectInt(-3,4,-22,23));
        assertTrue(roads.connect(start,Direction.EAST,new com.buildgen.geom.RectInt(-16,-14,-1,2),false).isEmpty());
    }

    @Test
    void fullPitchStairsAndFlatBends() {
        var world = new CarvedTerrainFixture(42);
        for (int bend : new int[]{0,4}) for (int sign : new int[]{1,-1}) {
            int length = 11, delta = sign*(bend==0 ? 9 : 7);
            var path = new java.util.ArrayList<GridPos>();
            int level=70;
            for (int z=length+1; z>=1; z--) {
                if (z<length && z>1 && (bend==0 || z!=4 && z!=3)) level+=sign;
                if (z==4) for (int k=bend; k>0; k--) path.add(new GridPos(1+k,level,z));
                path.add(new GridPos(z>4 ? 1+bend : 1,level,z));
            }
            var grade = new VillageGradePlan.Builder().road(path).build();
            var work = new VillageBlocks(grade,List.of(),List.of(path),new VillageBlocks.Paving(
                    com.buildgen.plan.BlockSpec.of("minecraft:stone_bricks"),"minecraft:stone_brick_stairs",com.buildgen.plan.BlockSpec.of("minecraft:stone")));
            var chunk = world.generate(0,0);
            chunk.setPersistedStatus(net.minecraft.world.level.chunk.status.ChunkStatus.CARVERS);
            work.apply(chunk);
            int steps=0;
            for (int i=1; i<path.size(); i++) {
                var a=path.get(i-1); var b=path.get(i);
                if (a.y()==b.y()) continue;
                assertEquals(sign,b.y()-a.y());
                var low=sign>0 ? a : b;
                var foot=new net.minecraft.core.BlockPos(low.x(),low.y(),low.z());
                assertEquals(sign>0 ? Direction.NORTH : Direction.SOUTH,chunk.getBlockState(foot)
                        .getValue(net.minecraft.world.level.block.StairBlock.FACING));
                assertTrue(chunk.getBlockState(foot.above(2)).isAir());
                steps++;
            }
            assertEquals(Math.abs(delta),steps);
            if (bend>0) for (var p : path) if (p.z()==4) assertTrue(chunk.getBlockState(new net.minecraft.core.BlockPos(p.x(),p.y(),p.z())).isAir());
        }
    }

    @Test
    void automaticPlotsOnCarvedTerrain() throws IOException {
        exercise(IDS);
    }

    @Test
    void expandedNetworkOnCarvedTerrain() throws IOException {
        exercise(NETWORK);
    }

    @Test
    void publicSquares() throws IOException {
        exercise(List.of("garden","small_house","meeting_point","fountain"));
    }

    private void exercise(List<String> ids) throws IOException {
        var signatures = new HashSet<String>();
        boolean branched = false;
        var prototypes = new java.util.HashMap<String,BuildingSite>();
        java.util.function.BiFunction<String,Direction,BuildingSite> factory = (id,side) ->
                prototypes.computeIfAbsent(id+":"+side,k -> building(id,side));
        for (long seed : new long[]{42,-701,12345,0,1,2,3}) {
            var world = OverworldFixture.create(seed);
            var source = world.generator().getBiomeSource();
            var set = VillagePredictorTest.set(4,2,HolderSet.direct(List.copyOf(source.possibleBiomes())));
            var calls = new AtomicInteger();
            var predictor = new VillagePredictor(seed,Optional.of(set),null,true,new VillagePredictor.Limits(3,1,16,0),
                    (x,y,z) -> source.getNoiseBiome(x>>2,y>>2,z>>2,world.state().sampler()),(x,z) -> {
                        calls.incrementAndGet();
                        return TerrainSurvey.predict(world.generator(),world.state(),world.height(),x,z);
                    });
            var survey = VillagePredictorTest.run(predictor,new VillagePredictor.Request(0,0,false,List.of()));
            System.out.printf("SURVEY seed=%d status=%s center=%s samples=%d%n",seed,survey.status(),survey.site(),calls.get());
            assertEquals(16,calls.get());
            var result = VillageLayout.plan(survey,ids,factory,f -> System.out.println("WHY seed="+seed+" "+f));
            if (result.isEmpty()) {
                System.out.printf("REJECT seed=%d plots=%d reason=%s%n",seed,ids.size(),
                        survey.status()==VillagePredictor.Status.SELECTED ? "NO_FIT" : survey.status());
                continue;
            }
            var layout = result.get();
            if ("true".equals(System.getenv("BUILDGEN_LEVELS"))) levels(seed,survey.grid().orElseThrow(),layout);
            var repeat = VillageLayout.plan(survey,ids,factory).orElseThrow();
            assertEquals(layout.lanes(),repeat.lanes());
            assertEquals(16,calls.get());
            assertEquals(ids.size(),layout.sites().size());
            var street = layout.streets();
            branched |= layout.arms().size()>=3;
            var ordered = VillageLayout.order(ids);
            assertTrue(layout.sites().getFirst().projection().bounds().orElseThrow().contains(layout.center().x(),layout.center().z()));
            assertEquals(ids.stream().filter(id -> List.of("meeting_point","garden","fountain").contains(id)).count(),layout.nodes());
            assertEquals(ids.size()-layout.nodes(),layout.branches().size());
            for (int a=0; a<layout.arms().size()*3; a+=3) {
                var centerLine = street.get(a+1);
                var right = layout.arms().get(a/3).getClockWise();
                for (int i=0; i<centerLine.size(); i++) for (int step : new int[]{-1,1}) {
                    assertEquals(centerLine.get(i).offset(step*right.getStepX(),0,step*right.getStepZ()),
                            street.get(a+1+step).get(i));
                }
            }
            var publicCells = new HashSet<GridPos>();
            for (var lane : street) publicCells.addAll(lane);
            for (var p : publicCells) assertFalse(layout.sites().getFirst().foundation().contains(p.x(),p.z()));
            var square = layout.sites().getFirst();
            var border = square.projection().union(square.approach()).union(square.landing()).bounds().orElseThrow().expand(2);
            for (int x : new int[]{border.x0(),border.x1()-1}) for (int z : new int[]{border.z0(),border.z1()-1})
                assertFalse(publicCells.contains(new GridPos(x,square.groundY(),z)),"No perimeter paving");
            var queue = new java.util.ArrayDeque<GridPos>();
            var remaining = new HashSet<>(publicCells);
            remaining.addAll(layout.squareWalk());
            var root = layout.links().getFirst().getFirst();
            queue.add(root);
            assertTrue(remaining.remove(root));
            while (!queue.isEmpty()) {
                var p = queue.remove();
                for (var side : com.buildgen.geom.Side.values()) for (int dy=-1; dy<=1; dy++) {
                    var q = p.offset(side.dx(),dy,side.dz());
                    if (remaining.remove(q)) queue.add(q);
                }
            }
            assertTrue(remaining.isEmpty(),"Public network must connect without private paths");
            var seen = new HashSet<GridPos>();
            for (int i=0; i<ids.size(); i++) {
                var site = layout.sites().get(i);
                assertEquals(site.blocks(),repeat.sites().get(i).blocks());
                var branch = layout.links().get(i);
                var start = branch.getFirst();
                var end = branch.getLast();
                assertTrue(site.approach().contains(start.x(),start.z()));
                assertEquals(site.outward(),Direction.fromDelta(branch.get(1).x()-start.x(),0,branch.get(1).z()-start.z()));
                assertTrue(street.stream().anyMatch(l -> l.contains(end)));
                for (var p : branch) {
                    assertTrue(seen.add(p));
                    assertEquals(i<layout.nodes() || p.equals(end),publicCells.contains(p));
                }
                System.out.printf("PLOT %s entry=%s outward=%s junction=%s%n",ordered.get(i),start,site.outward(),end);
            }
            signatures.add(layout.arms()+":"+layout.sites().stream().map(BuildingSite::outward).toList()+":"+publicCells.size());
            System.out.printf("AUTO seed=%d plots=%d nodes=%d arms=%s center=%s bounds=%s streetCells=%d expanded=%d%n",seed,ids.size(),layout.nodes(),layout.arms(),layout.center(),layout.bounds(),publicCells.size(),layout.expanded());
            if (layout.nodes()==1) roadStats(layout);
            var fixture = new VillageGradeExperimentTest.Layout(layout.plan(),Set.of(),Set.of(),true,layout.sites(),layout.lanes());
            VillagePlacementTest.verify(fixture,layout.plan().compile(),null,seed,layout.bounds().expand(7),true,layout);
        }
        assertTrue(signatures.size()>=2,"Need distinct buildable layouts");
        if (ids.size()>=8) assertTrue(branched,"Expanded samples need a public junction");
    }

    // 每段三列；转角处的中段在首尾各延伸一格。单格接驳段标记该条公共路线结束。
    private static void roadStats(VillageLayout.Layout layout) {
        var street=layout.streets();
        int turns=0,shortRuns=0,shared=0;
        int i=layout.arms().size()*3;
        var initial=new HashSet<GridPos>();
        street.subList(0,i).forEach(initial::addAll);
        var built=new HashSet<>(initial);
        for (var link : layout.branches()) {
            if (built.contains(link.getLast())) {
                if (!initial.contains(link.getLast())) shared++;
                continue;
            }
            int first=i;
            while (!street.get(i).getFirst().equals(link.getLast())) i+=3;
            int segments=(i-first)/3;
            var end=segments==0 ? street.get(i).getLast() : street.get(i-2).getLast();
            if (!initial.contains(end)) shared++;
            turns+=Math.max(0,segments-1);
            for (int j=first+3;j<i-3;j+=3) if (street.get(j+1).size()-3<=4) shortRuns++;
            i++;
            street.subList(first,i).forEach(built::addAll);
        }
        assertEquals(street.size()-1,i);
        System.out.printf("ROADS turns=%d shortRuns=%d shared=%d%n",turns,shortRuns,shared);
    }

    private static void levels(long seed,PredictionGrid grid,VillageLayout.Layout layout) {
        var natural = new CarvedTerrainFixture(seed);
        var chunks = new java.util.HashMap<net.minecraft.world.level.ChunkPos,net.minecraft.world.level.chunk.ProtoChunk>();
        var raw = new java.util.ArrayList<Integer>();
        var predicted = new java.util.ArrayList<Integer>();
        var planned = new java.util.ArrayList<Integer>();
        var range = new java.util.IntSummaryStatistics();
        for (var site : layout.sites()) {
            int[] a = new int[site.foundation().size()], b = new int[a.length];
            int i=0;
            for (var c : site.foundation()) {
                var chunk = chunks.computeIfAbsent(new net.minecraft.world.level.ChunkPos(c.x()>>4,c.z()>>4),p -> natural.generate(p.x,p.z));
                a[i] = chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR_WG,c.x(),c.z())+1;
                if (a[i]<range.getMin()) {
                    int surface=chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE_WG,c.x(),c.z());
                    System.out.printf("LOW plot=%d x=%d z=%d floor=%d surface=%d top=%s%n",planned.size(),c.x(),c.z(),a[i],surface,
                            chunk.getBlockState(new net.minecraft.core.BlockPos(c.x(),surface,c.z())));
                }
                range.accept(a[i]);
                b[i++] = grid.at(c.x(),c.z()).groundY();
            }
            java.util.Arrays.sort(a); java.util.Arrays.sort(b);
            raw.add(a[i/2]); predicted.add(b[i/2]); planned.add(site.groundY());
        }
        System.out.printf("LEVEL seed=%d range=%d..%d raw=%s predicted=%s planned=%s%n",seed,range.getMin(),range.getMax(),raw,predicted,planned);
    }
}
