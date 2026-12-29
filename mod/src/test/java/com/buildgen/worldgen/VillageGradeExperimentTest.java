package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.BuildingSite;
import com.buildgen.plan.GridPos;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.QuartPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import org.junit.jupiter.api.Test;

class VillageGradeExperimentTest {
    private record Plot(String id, int x, int z, Direction facing) {}
    private static final List<Plot> PLOTS = List.of(new Plot("small_house",-23,-10,Direction.NORTH),
            new Plot("armorer",6,-10,Direction.NORTH), new Plot("church",-12,10,Direction.SOUTH),
            new Plot("meeting_point",24,10,Direction.SOUTH));
    static final RectInt AREA = new RectInt(-32,40,-32,52);

    record Layout(VillageGradePlan plan, Set<Long> roads, Set<Long> branches, boolean waterAware,
                  List<BuildingSite> sites, List<List<GridPos>> lanes) {}

    // 固定街道布置只为隔离地形误差；入口取自本次编译，不把门位锁在预设坐标。
    static Layout layout(long seed, int shift, boolean waterAware) {
        var world = OverworldFixture.create(seed);
        var grid = PredictionGrid.sample(AREA.translate(shift,shift),16,(x,z) -> TerrainSurvey.predict(world.generator(),world.state(),world.height(),x,z)).orElseThrow();
        var builder = new VillageGradePlan.Builder();
        var roads = new HashSet<Long>();
        var branches = new HashSet<Long>();
        var sites = new ArrayList<BuildingSite>();
        var levels = new ArrayList<Integer>();
        var lanes = new ArrayList<List<GridPos>>();
        if (!waterAware) {
            var samples = new TreeMap<String,Integer>();
            for (var s : grid.columns().values()) {
                var biome = s.biome().orElseThrow().unwrapKey().orElseThrow().location().getPath();
                samples.merge(biome + (s.dryCandidate() ? ":dry" : ":covered"),1,Integer::sum);
            }
            System.out.println("SAMPLES " + seed + " " + samples);
        }
        int base = grid.at(shift,shift).groundY();
        assertTrue(grid.at(shift,shift).dry(),"Requires a dry predicted center: " + seed);
        // 仅作对照：不追加预测，取已有覆盖列的最高表面作为这段短街的保守下界。
        int low = waterAware ? grid.columns().values().stream().filter(s -> s.valid() && !s.dryCandidate())
                .mapToInt(TerrainSurvey.Sample::surfaceY).max().orElse(Integer.MIN_VALUE) : Integer.MIN_VALUE;
        for (int z = -1; z <= 1; z++) {
            var lane = new ArrayList<GridPos>();
            for (int x = -30; x <= 30; x++) {
                lane.add(new GridPos(x+shift,Math.max(low,base + Math.floorDiv(x,12)),z+shift));
                roads.add(CellSet.columnKey(x+shift,z+shift));
            }
            builder.road(lane);
            lanes.add(List.copyOf(lane));
        }
        for (var plot : PLOTS) {
            var h = grid.at(plot.x()+shift,plot.z()+shift);
            int y = Math.max(low,h.dry() ? h.groundY() : base);
            var site = BuildingSiteTest.generate(BuildingSiteTest.context(plot.id(),3,plot.facing(),new GridPos(plot.x()+shift,y-1,plot.z()+shift)));
            for (var other : sites) assertTrue(site.projection().intersection(other.projection()).isEmpty());
            sites.add(site);
            levels.add(y);
            builder.building(site);
        }
        for (var site : sites) {
            var exits = site.approach().difference(site.landing());
            var exit = exits.iterator().next();
            int x = exit.x(), z = exit.z(), step = site.outward().getStepZ();
            int end = shift-step, delta = Math.max(low,base + Math.floorDiv(x-shift,12)) - site.groundY();
            int length = (end-z)*step;
            assertTrue(length > 2 && Math.abs(delta) <= length-2, "Insufficient run " + delta + "/" + length);
            var lane = new ArrayList<GridPos>();
            for (int i = 0; i <= length; i++) {
                int rise = Math.round(delta * Math.clamp(i-1,0,length-2)/(float)(length-2));
                var p = new GridPos(x,site.groundY()+rise,z+step*i);
                lane.add(p);
                if (i < length) assertTrue(branches.add(CellSet.columnKey(x,p.z())));
                for (var building : sites) for (var block : building.blocks()) {
                    if (block.pos().x() == x && block.pos().z() == p.z() && block.pos().y() >= p.y()
                            && block.pos().y() <= p.y()+1 && !block.state().equals(com.buildgen.plan.BlockSpec.AIR))
                        fail("Blocked branch " + p + " by " + block);
                }
            }
            builder.branch(site,lane,lane.getLast());
            lanes.add(List.copyOf(lane));
            assertThrows(IllegalArgumentException.class, () -> builder.road(lane));
        }
        assertTrue(java.util.Collections.disjoint(roads,branches));
        System.out.printf("LAYOUT seed=%d columns=%d base=%d waterAware=%s lowerBound=%s levels=%s%n",seed,grid.columns().size(),base,waterAware,low==Integer.MIN_VALUE?"none":low,levels);
        return new Layout(builder.build(),roads,branches,waterAware,List.copyOf(sites),List.copyOf(lanes));
    }

    @Test
    void wetCenterIsNotALandFixture() {
        var world = OverworldFixture.create(-701);
        var grid = PredictionGrid.sample(AREA,16,(x,z) -> TerrainSurvey.predict(world.generator(),world.state(),world.height(),x,z)).orElseThrow();
        assertFalse(grid.at(0,0).dry());
    }

    @Test
    void compareTwoWorlds() {
        for (long seed : new long[]{42,-701}) {
            int shift = seed == 42 ? 0 : -96;
            var control = measure(seed,layout(seed,shift,false),shift);
            var adjusted = measure(seed,layout(seed,shift,true),shift);
            assertTrue(adjusted <= control, "Local surface control increased wet road columns");
        }
    }

    private int measure(long seed, Layout layout, int shift) {
        var plan = layout.plan();
        var natural = new CarvedTerrainFixture(seed);
        int chunks = 0;
        var plots = new Counts(); var streets = new Counts(); var paths = new Counts();
        long compile = 0, baseTime = 0, gradeTime = 0;
        long start = System.nanoTime();
        var field = plan.compile();
        compile = System.nanoTime()-start;
        for (var pos : field.keySet().stream().sorted(java.util.Comparator.comparingLong(ChunkPos::toLong)).toList()) {
            int x = pos.x, z = pos.z;
            var shaped = new CarvedTerrainFixture(seed,d -> new TerrainGradeTest.Blend(d,field.get(pos)));
            ProtoChunk a = null, b = null;
            for (int pass = 0; pass < 2; pass++) {
                boolean early = (chunks & 1) == pass;
                start = System.nanoTime();
                if (early) { b = shaped.generate(x,z); gradeTime += System.nanoTime()-start; }
                else { a = natural.generate(x,z); baseTime += System.nanoTime()-start; }
            }
            chunks++;
            for (int u = pos.getMinBlockX(); u <= pos.getMaxBlockX(); u++) for (int v = pos.getMinBlockZ(); v <= pos.getMaxBlockZ(); v++) {
                var y = plan.target(u,v);
                if (y == null) continue;
                long key = CellSet.columnKey(u,v);
                var group = layout.roads().contains(key) ? streets : layout.branches().contains(key) ? paths : plots;
                group.check(a,b,u,y,v);
            }
        }
        assertEquals(plan.size(),plots.n + streets.n + paths.n);
        assertEquals(layout.roads().size(),streets.n);
        assertEquals(layout.branches().size(),paths.n);
        System.out.printf(Locale.ROOT,"WORLD seed=%d chunks=%d compileMs=%.2f naturalMs=%.2f gradeMs=%.2f%n",seed,chunks,compile/1e6,baseTime/1e6,gradeTime/1e6);
        plots.report("plots");streets.report("street");paths.report("paths");
        assertTrue(plots.after < plots.before,"Check residual terrain before adjusting limits");
        if (layout.waterAware()) {
            assertEquals(0,streets.unsupported + paths.unsupported + plots.unsupported);
            assertEquals(0,streets.wet + paths.wet + plots.wet);
            assertTrue(streets.after <= streets.before && paths.after <= paths.before);
            assertTrue(plots.repairWrites + streets.repairWrites + paths.repairWrites
                    < plots.lateWrites + streets.lateWrites + paths.lateWrites);
        }
        return streets.wet + paths.wet;
    }

    private static class Counts {
        final TreeMap<String,Integer> originalBiome = new TreeMap<>();
        int originallySubmerged, originalSurfaceWater;
        int n, exact, clear, wet, unsupported, gaps, before, after, lateWrites, repairWrites;
        long lateTime, repairTime;

        void check(ProtoChunk a, ProtoChunk b, int x,int y,int z) {
            n++;
            int base = a.getHeight(Heightmap.Types.OCEAN_FLOOR_WG,x,z)+1;
            int actual = b.getHeight(Heightmap.Types.OCEAN_FLOOR_WG,x,z)+1;
            before += Math.abs(y-base); after += Math.abs(y-actual);
            var p = new BlockPos(x,y,z);
            if (actual == y) exact++;
            if (!b.getBlockState(p.below()).blocksMotion()) unsupported++;
            if (!b.getBlockState(p).getFluidState().isEmpty()) {
                wet++;
                int surface = a.getHeight(Heightmap.Types.WORLD_SURFACE_WG,x,z);
                var biome = a.getNoiseBiome(QuartPos.fromBlock(x),QuartPos.fromBlock(surface),QuartPos.fromBlock(z));
                originalBiome.merge(biome.unwrapKey().orElseThrow().location().toString(),1,Integer::sum);
                if (a.getBlockState(p).getFluidState().is(net.minecraft.world.level.material.Fluids.WATER)) originallySubmerged++;
                if (a.getBlockState(p.atY(surface)).getFluidState().is(net.minecraft.world.level.material.Fluids.WATER)) originalSurfaceWater++;
            }
            if (actual == y && b.getBlockState(p).isAir() && b.getBlockState(p.above()).isAir()) clear++;
            for (int i = 1; i <= 12; i++) if (!b.getBlockState(p.below(i)).blocksMotion()) { gaps++; break; }
            long start = System.nanoTime();
            lateWrites += repair(a,p);
            lateTime += System.nanoTime()-start;
            start = System.nanoTime();
            repairWrites += repair(b,p);
            repairTime += System.nanoTime()-start;
            for (var chunk : List.of(a,b)) {
                assertTrue(chunk.getBlockState(p.below()).blocksMotion() && chunk.getBlockState(p.below(2)).blocksMotion());
                assertTrue(chunk.getBlockState(p).isAir() && chunk.getBlockState(p.above()).isAir());
            }
        }

        // 只比较目标地面、两格净空及脚下两格承托，不把无限填深沟计为合格修整。
        int repair(ProtoChunk chunk,BlockPos p) {
            int writes = 0;
            for (int dy = -2; dy <= 1; dy++) {
                var cell = p.above(dy);
                var state = chunk.getBlockState(cell);
                if (dy < 0 ? state.blocksMotion() : state.isAir()) continue;
                chunk.setBlockState(cell, (dy < 0 ? Blocks.STONE : Blocks.AIR).defaultBlockState(),false);
                writes++;
            }
            return writes;
        }

        void report(String name) {
            if (wet != 0) System.out.printf("WET %s biome=%s alreadyWaterAtTarget=%d waterAtSurface=%d%n",
                    name,originalBiome,originallySubmerged,originalSurfaceWater);
            System.out.printf(Locale.ROOT,"%s n=%d MAE=%.2f->%.2f exact=%d clear=%d wet=%d unsupported=%d gaps12=%d late=%d/%.2fms repair=%d/%.2fms%n",
                    name,n,(double)before/n,(double)after/n,exact,clear,wet,unsupported,gaps,lateWrites,lateTime/1e6,repairWrites,repairTime/1e6);
        }
    }
}
