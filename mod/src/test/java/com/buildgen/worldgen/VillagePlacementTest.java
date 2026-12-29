package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;

import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.GridPos;
import com.buildgen.plan.LocalPos;
import com.buildgen.preview.PlanPreviewRenderer;
import com.buildgen.preview.PreviewPaths;
import com.buildgen.world.HousePlacer;
import java.io.IOException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.ArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import org.junit.jupiter.api.Test;

class VillagePlacementTest {
    private static final VillageBlocks.Paving PAVING = new VillageBlocks.Paving(BlockSpec.of("minecraft:stone_bricks"),
            "minecraft:stone_brick_stairs",BlockSpec.of("minecraft:stone"));

    @Test
    void readBackFourBuildingsAndRoads() throws IOException {
        var layout = VillageGradeExperimentTest.layout(42,0,true);
        var field = layout.plan().compile();
        verify(layout,field,null,42,VillageGradeExperimentTest.AREA.expand(5),false);
        if ("true".equals(System.getenv("BUILDGEN_GRADE_COMPARE"))) compare(layout);
    }

    private record Run(String name,int radius,int clearance,boolean merge,boolean narrowFill) {}

    private void compare(VillageGradeExperimentTest.Layout layout) throws IOException {
        var runs = List.of(new Run("A",5,16,false,false),new Run("B",12,16,false,false),new Run("C",24,16,false,false),
                new Run("D",32,16,false,false),new Run("E",24,16,true,false),new Run("F",24,32,true,false),new Run("G",24,16,false,true));
        var fields = new ArrayList<Map<ChunkPos,TerrainGrade>>();
        for (var r : runs) {
            long[] times = new long[11];
            Map<ChunkPos,TerrainGrade> result = null;
            for (int i=0; i<times.length; i++) {
                long start = System.nanoTime();
                result = layout.plan().compile(r.radius,r.clearance,r.merge,r.narrowFill);
                times[i] = System.nanoTime()-start;
            }
            java.util.Arrays.sort(times);
            fields.add(result);
            System.out.printf("FIELD %s chunks=%d compileMedianMs=%.3f%n",r,result.size(),times[5]/1e6);
        }
        var bounds = VillageGradeExperimentTest.AREA.expand(32);
        int width = bounds.x1()-bounds.x0(), height = bounds.z1()-bounds.z0();
        int n = runs.size()+1;
        var heights = new int[n][width*height];
        var wet = new boolean[n][width*height];
        var times = new long[n];
        var baseline = new long[n];
        var natural = new CarvedTerrainFixture(42);
        int count = 0;
        for (int z=bounds.z0()>>4; z<=(bounds.z1()-1)>>4; z++) for (int x=bounds.x0()>>4; x<=(bounds.x1()-1)>>4; x++) {
            var pos = new ChunkPos(x,z);
            long raw = 0;
            for (int step=0; step<n; step++) {
                int k = (step+count)%n;
                var slice = k == 0 ? null : fields.get(k-1).get(pos);
                if (k != 0 && slice == null) continue;
                var fixture = slice == null ? natural : new CarvedTerrainFixture(42,d -> new TerrainGradeTest.Blend(d,slice));
                long t = System.nanoTime();
                var c = fixture.generate(x,z);
                long elapsed = System.nanoTime()-t;
                times[k] += elapsed;
                if (k == 0) raw = elapsed;
                for (int bz=Math.max(z*16,bounds.z0()); bz<Math.min(z*16+16,bounds.z1()); bz++)
                    for (int bx=Math.max(x*16,bounds.x0()); bx<Math.min(x*16+16,bounds.x1()); bx++) {
                        int i = (bz-bounds.z0())*width+bx-bounds.x0();
                        heights[k][i] = c.getHeight(Heightmap.Types.WORLD_SURFACE_WG,bx,bz);
                        wet[k][i] = c.getBlockState(new BlockPos(bx,heights[k][i],bz)).getFluidState()
                                .is(net.minecraft.world.level.material.Fluids.WATER);
                    }
            }
            for (int k=1; k<n; k++) if (fields.get(k-1).containsKey(pos)) baseline[k] += raw;
            count++;
        }
        var inner = VillageGradeExperimentTest.AREA.expand(5);
        for (int k=0; k<n; k++) {
            int steep = 0, outside = 0, peak = 0, changed = 0, water = 0, retained = 0;
            var h = heights[k];
            for (int i=0; i<h.length; i++) {
                int x = i%width+bounds.x0(), z = i/width+bounds.z0();
                if (k>0 && !fields.get(k-1).containsKey(new ChunkPos(x>>4,z>>4))) {
                    h[i] = heights[0][i];
                    wet[k][i] = wet[0][i];
                }
                if (x>=inner.x0() && x<inner.x1() && z>=inner.z0() && z<inner.z1() && wet[k][i]) {
                    water++;
                    if (wet[0][i]) retained++;
                }
                if (h[i] != heights[0][i]) changed++;
                for (int step : new int[]{1,width}) {
                    if (step == 1 ? i%width == 0 : i<width) continue;
                    int delta = Math.abs(h[i]-h[i-step]);
                    if (x-(step==1?1:0)>=inner.x0() && x<inner.x1() && z-(step==width?1:0)>=inner.z0() && z<inner.z1()) {
                        if (delta>=3) steep++;
                        peak = Math.max(peak,delta);
                    } else if (delta>=3) outside++;
                }
            }
            System.out.printf("SLOPE %s inner=%d outer=%d max=%d changed=%d water=%d retained=%d rawMs=%.2f generatedMs=%.2f%n",
                    k==0 ? "natural" : runs.get(k-1).name,steep,outside,peak,changed,water,retained,baseline[k]/1e6,times[k]/1e6);
        }
        for (int i=0; i<runs.size(); i++) verify(layout,fields.get(i),runs.get(i).name,42,inner,false);
    }

    static void verify(VillageGradeExperimentTest.Layout layout, Map<ChunkPos,TerrainGrade> field, String variant,
                       long seed,com.buildgen.geom.RectInt bounds,boolean automatic) throws IOException {
        verify(layout,field,variant,seed,bounds,automatic,null);
    }

    static void verify(VillageGradeExperimentTest.Layout layout, Map<ChunkPos,TerrainGrade> field, String variant,
                       long seed,com.buildgen.geom.RectInt bounds,boolean automatic,VillageLayout.Layout network) throws IOException {
        var works = new VillageBlocks(layout.plan(),layout.sites(),layout.lanes(),PAVING);
        var chunks = new HashMap<ChunkPos,ProtoChunk>();
        var natural = new CarvedTerrainFixture(seed);
        int changed = 0, wet = 0, blocked = 0;
        for (int z = (bounds.z1()-1)>>4; z >= bounds.z0()>>4; z--) for (int x = (bounds.x1()-1)>>4; x >= bounds.x0()>>4; x--) {
            var pos = new ChunkPos(x,z);
            var grade = field.get(pos);
            var fixture = grade != null ? new CarvedTerrainFixture(seed,d -> new TerrainGradeTest.Blend(d,grade)) : natural;
            var chunk = fixture.generate(x,z);
            chunk.setPersistedStatus(ChunkStatus.CARVERS);
            Heightmap.primeHeightmaps(chunk,ChunkStatus.FINAL_HEIGHTMAPS);
            chunks.put(pos,chunk);
            if (automatic) for (var lane : layout.lanes()) for (var p : lane) {
                if ((p.x()>>4)!=x || (p.z()>>4)!=z) continue;
                var feet = new BlockPos(p.x(),p.y(),p.z());
                if (!chunk.getBlockState(feet).getFluidState().isEmpty()) wet++;
                if (chunk.getBlockState(feet).blocksMotion() || chunk.getBlockState(feet.above()).blocksMotion()) blocked++;
            }
            changed += works.apply(chunk);
            assertEquals(0,works.apply(chunk),"Reapplying a slice must not change blocks");
            for (var w : works.slice(pos)) {
                assertEquals(pos,new ChunkPos(w.pos()));
                if (!w.onlyIfReplaceable()) assertEquals(w.state(),chunk.getBlockState(w.pos()),w.pos()::toString);
            }
        }
        int mandatory = 0, stairs = 0;
        if (automatic) for (var p : network.squareWalk()) {
            assertTrue(state(chunks,p.offset(0,-1,0)).blocksMotion(),p::toString);
            assertTrue(state(chunks,p).isAir() && state(chunks,p.offset(0,1,0)).isAir(),p::toString);
        }
        int columns=0, shallow=0, gaps=0, min=12;
        for (var site : layout.sites()) {
            var touched = new java.util.HashSet<ChunkPos>();
            for (var c : site.foundation()) {
                var p=new GridPos(c.x(),site.groundY(),c.z());
                int depth=1;
                while (depth<12 && state(chunks,p.offset(0,-depth-1,0)).blocksMotion()) depth++;
                if (depth<12 && "true".equals(System.getenv("BUILDGEN_LEVELS"))) {
                    int below=depth+1;
                    while (below<48 && !state(chunks,p.offset(0,-below,0)).blocksMotion()) below++;
                    if (below-depth>=15) System.out.printf("DEEP %s depth=%d gap=%s nextDepth=%d%n",p,depth,
                            state(chunks,p.offset(0,-depth-1,0)),below);
                }
                columns++;
                if (depth<6) shallow++;
                if (depth<12) gaps++;
                if (depth<min) {
                    min=depth;
                    System.out.printf("SHALLOW %s depth=%d gap=%s%n",p,depth,state(chunks,p.offset(0,-depth-1,0)));
                }
            }
            for (var intent : site.blocks()) {
                if (intent.onlyIfReplaceable()) continue;
                mandatory++;
                touched.add(new ChunkPos(intent.pos().x() >> 4,intent.pos().z() >> 4));
                assertEquals(HousePlacer.toBlockState(intent.state()),state(chunks,intent.pos()),intent::toString);
            }
            System.out.printf("FOOTPRINT chunks=%d opening=%s ground=%d%n",touched.size(),site.opening().bounds(),site.groundY());
            for (var c : site.approach()) {
                var p = new GridPos(c.x(),site.groundY(),c.z());
                assertTrue(state(chunks,p.offset(0,-1,0)).blocksMotion(),p::toString);
                assertTrue(state(chunks,p).isAir() && state(chunks,p.offset(0,1,0)).isAir(),p::toString);
            }
        }
        System.out.printf("SUPPORT columns=%d min=%d shallow=%d gaps12=%d%n",columns,min,shallow,gaps);
        assertEquals(0,shallow,"Gap immediately below foundation in full influence band");
        for (var lane : layout.lanes()) {
            GridPos last = null;
            for (var p : lane) {
                assertEquals(HousePlacer.toBlockState(PAVING.surface()),state(chunks,p.offset(0,-1,0)));
                assertTrue(state(chunks,p.offset(0,-2,0)).blocksMotion(),p::toString);
                var foot = state(chunks,p);
                assertTrue(foot.isAir() || foot.getBlock() instanceof StairBlock,p::toString);
                assertTrue(state(chunks,p.offset(0,1,0)).isAir());
                if (last != null && last.y() != p.y()) {
                    var lower = p.y() < last.y() ? p : last;
                    var upper = lower == p ? last : p;
                    assertEquals(1,upper.y()-lower.y());
                    assertEquals(Direction.fromDelta(upper.x()-lower.x(),0,upper.z()-lower.z()),state(chunks,lower).getValue(StairBlock.FACING));
                    assertTrue(state(chunks,lower.offset(0,2,0)).isAir());
                    stairs++;
                }
                last = p;
            }
        }
        if (!automatic) assertTrue(stairs > 0);
        else System.out.printf("BEFORE_PAVING wet=%d blocked=%d%n",wet,blocked);
        if (!automatic) assertEquals(4,layout.sites().size());
        int publicLanes = layout.lanes().size()-layout.sites().size();
        if (!automatic) assertTrue(publicLanes>=3 && publicLanes%3==0);
        if (automatic) for (var lane : layout.lanes().subList(0,network.arms().size()*3)) {
            for (var p : lane.subList(0,2)) assertTrue(state(chunks,p).isAir(),"No stair in intersection");
        }
        for (int i = 0; i < layout.sites().size(); i++) {
            var exit = layout.lanes().get(i+publicLanes).getFirst();
            var junction = layout.lanes().get(i+publicLanes).getLast();
            assertTrue(layout.sites().get(i).approach().contains(exit.x(),exit.z()));
            assertTrue(layout.lanes().subList(0,publicLanes).stream().anyMatch(lane -> lane.contains(junction)));
            assertTrue(state(chunks,junction).isAir(),"No steps on a junction");
        }
        System.out.printf("PLACED chunks=%d changed=%d mandatory=%d stairs=%d lanes=%d%n",chunks.size(),changed,mandatory,stairs,layout.lanes().size());
        if (variant != null || "true".equals(System.getenv(automatic ? "BUILDGEN_AUTO_PREVIEW" : "BUILDGEN_VILLAGE_PREVIEW"))) {
            var scene = new LinkedHashMap<LocalPos,BlockSpec>();
            var palette = new HashMap<BlockState,BlockSpec>();
            var p = new BlockPos.MutableBlockPos();
            int bottom = automatic ? layout.sites().stream().mapToInt(com.buildgen.plan.BuildingSite::groundY).min().orElseThrow()-9 : 55;
            for (int z = bounds.z0(); z < bounds.z1(); z++) for (int x = bounds.x0(); x < bounds.x1(); x++) {
                var chunk = chunks.get(new ChunkPos(x>>4,z>>4));
                int top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE,x,z);
                for (int y = bottom; y <= top; y++) {
                    var state = chunk.getBlockState(p.set(x,y,z));
                    if (!state.isAir()) scene.put(new LocalPos(x,y,-z),palette.computeIfAbsent(state,VillagePlacementTest::spec));
                }
            }
            int section = layout.lanes().get(5).getFirst().x();
            if (automatic) PlanPreviewRenderer.automaticVillage(scene,PreviewPaths.resolve("village",network.nodes()>1 ? "nodes" : layout.sites().size()>4 ? "network" : "auto"),seed);
            else if (variant == null) PlanPreviewRenderer.renderVillage(scene,PreviewPaths.resolve("village","seed-42"),section,"BuildGen | village | seed 42");
            else PlanPreviewRenderer.gradeComparison(scene,PreviewPaths.resolve("village","gradient"),variant);
        }
    }

    private static BlockState state(Map<ChunkPos,ProtoChunk> chunks, GridPos p) {
        var pos = new BlockPos(p.x(),p.y(),p.z());
        return chunks.get(new ChunkPos(pos)).getBlockState(pos);
    }

    private static BlockSpec spec(BlockState state) {
        var values = new HashMap<String,String>();
        for (var prop : state.getProperties()) values.put(prop.getName(),value(state,prop));
        return BlockSpec.with(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString(),values);
    }

    private static <T extends Comparable<T>> String value(BlockState state, Property<T> prop) {
        return prop.getName(state.getValue(prop));
    }
}
