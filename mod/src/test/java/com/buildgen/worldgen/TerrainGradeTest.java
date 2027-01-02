package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;

import com.buildgen.geom.RectInt;
import java.util.Arrays;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.Heightmap;
import org.junit.jupiter.api.Test;

class TerrainGradeTest {
    // 实验只包住 finalDensity，须让原版继续遍历内部噪声、播种和安装插值缓存。
    record Blend(DensityFunction original, TerrainGrade grade) implements DensityFunction {
        @Override public double compute(FunctionContext ctx) {
            double raw = original.compute(ctx);
            return grade == null ? raw : grade.blend(ctx.blockX(),ctx.blockY(),ctx.blockZ(),raw);
        }
        @Override public void fillArray(double[] values, ContextProvider provider) {
            original.fillArray(values,provider);
            if (grade == null) return;
            for (int i = 0; i < values.length; i++) {
                var c = provider.forIndex(i);
                values[i] = grade.blend(c.blockX(),c.blockY(),c.blockZ(),values[i]);
            }
        }
        @Override public DensityFunction mapAll(Visitor visitor) {
            return visitor.apply(new Blend(original.mapAll(visitor),grade));
        }
        @Override public double minValue() { return Math.min(-1,original.minValue()); }
        @Override public double maxValue() { return Math.max(1,original.maxValue()); }
        @Override public KeyDispatchDataCodec<? extends DensityFunction> codec() {
            throw new UnsupportedOperationException("Fixture only");
        }
    }

    @Test
    void boundedInfluencePreservesNaturalDensityAndAcrossChunkRoadGrade() {
        var road = new RectInt(-12,12,-2,3);
        var left = new TerrainGrade(new ChunkPos(-1,0),road,(x,z) -> 70+x,4,8,12,.2);
        var right = new TerrainGrade(new ChunkPos(0,0),road,(x,z) -> 70+x,4,8,12,.2);
        for (int x = -12; x < 12; x++) {
            var grade = x < 0 ? left : right;
            assertTrue(grade.blend(x,69+x,0,-.3) > 0);
            assertTrue(grade.blend(x,70+x,0,.3) < 0);
            assertEquals(.3,grade.blend(x,61+x,0,.3));
            assertEquals(-.3,grade.blend(x,82+x,0,-.3));
            assertEquals(.3,grade.blend(x,70+x,7,.3));
        }
        assertEquals(.3,left.blend(0,70,0,.3));
        double prev = right.blend(0,70,2,.3);
        for (int z = 3; z <= 7; z++) {
            double value = right.blend(0,70,z,.3);
            assertTrue(value > prev && value <= .3);
            prev = value;
        }
    }

    @Test
    void identityWrapperPreservesEveryGeneratedBlock() {
        var base = new CarvedTerrainFixture(42).generate(-1,0);
        var copy = new CarvedTerrainFixture(42,d -> new Blend(d,null)).generate(-1,0);
        var p = new BlockPos.MutableBlockPos();
        for (int y = base.getMinBuildHeight(); y < base.getMaxBuildHeight(); y++) {
            for (int x = -16; x < 0; x++) for (int z = 0; z < 16; z++) {
                p.set(x,y,z);
                assertEquals(base.getBlockState(p),copy.getBlockState(p));
            }
        }
    }

    @Test
    void comparePredictedPadWithNaturalSurfaceAfterCarving() {
        var world = OverworldFixture.create(42);
        var pad = new RectInt(-12,12,-10,10);
        var grid = PredictionGrid.sample(pad,4,(x,z) -> TerrainSurvey.predict(world.generator(),world.state(),world.height(),x,z)).orElseThrow();
        var estimate = grid.at(0,0);
        assertFalse(estimate.missing());
        assertTrue(estimate.dry(), "Fixture requires a land estimate");
        int target = estimate.groundY();
        var baseline = new CarvedTerrainFixture(42);
        for (int offset : new int[]{0,3,-3}) {
            int goal = target + offset;
            int exact = 0, grass = 0, wet = 0, support = 0, near = 0, changed = 0;
            int usable = 0, gaps = 0, deepest = 0, naturalWet = 0;
            long before = 0, after = 0;
            for (int cx = -1; cx <= 0; cx++) for (int cz = -1; cz <= 0; cz++) {
                var grade = new TerrainGrade(new ChunkPos(cx,cz),pad,(x,z) -> goal,4,12,16,.2);
                var shaped = new CarvedTerrainFixture(42,d -> new Blend(d,grade));
                var a = baseline.generate(cx,cz);
                var b = shaped.generate(cx,cz);
                var p = new BlockPos.MutableBlockPos();
                for (int x = cx*16; x < cx*16+16; x++) for (int z = cz*16; z < cz*16+16; z++) {
                    if (!pad.contains(x,z)) continue;
                    int naturalY = floor(a,x,z), shapedY = floor(b,x,z);
                    if (a.getHeight(Heightmap.Types.WORLD_SURFACE_WG,x,z)+1 > naturalY) naturalWet++;
                    before += Math.abs(naturalY-goal);
                    after += Math.abs(shapedY-goal);
                    if (shapedY != naturalY) changed++;
                    if (shapedY == goal) exact++;
                    if (Math.abs(shapedY-goal) <= 1) near++;
                    if (b.getBlockState(p.set(x,goal-1,z)).blocksMotion()) support++;
                    if (b.getBlockState(p.set(x,shapedY-1,z)).is(Blocks.GRASS_BLOCK)) grass++;
                    if (!b.getBlockState(p.set(x,goal,z)).getFluidState().isEmpty()) wet++;
                    if (shapedY == goal && b.getBlockState(p.set(x,goal,z)).isAir()
                            && b.getBlockState(p.set(x,goal+1,z)).isAir()) usable++;
                    int gap = 0;
                    for (int y = goal-1; y >= goal-12; y--) {
                        if (!b.getBlockState(p.set(x,y,z)).blocksMotion()) gap++;
                    }
                    if (gap > 0) gaps++;
                    deepest = Math.max(deepest,gap);
                }
            }
            System.out.printf(Locale.ROOT,"GRADE target=%d offset=%d n=%d beforeMAE=%.3f afterMAE=%.3f changed=%d exact=%d near=%d support=%d grass=%d wet=%d%n",
                    goal,offset,pad.area(),(double)before/pad.area(),(double)after/pad.area(),changed,exact,near,support,grass,wet);
            assertTrue(changed > 0 && after < before, "Grade must improve ground alignment");
            System.out.printf("CHECK naturalCovered=%d clearAndLevel=%d gapsWithin12=%d maxNonSolid=%d%n",
                    naturalWet, usable, gaps, deepest);
            assertTrue(usable + wet <= pad.area());
            if (offset == 0) assertTrue(usable > 0, "Reference plot must have usable headroom");
        }
    }

    @Test
    void gradedRoadKeepsBothSidesOfChunkBoundaryWalkable() {
        var road = new RectInt(-12,12,4,7);
        int exact = 0;
        for (int cx : new int[]{0,-1}) {
            var grade = new TerrainGrade(new ChunkPos(cx,0),road,(x,z) -> 67 + Math.floorDiv(x,4),4,12,16,.2);
            var chunk = new CarvedTerrainFixture(42,d -> new Blend(d,grade)).generate(cx,0);
            for (int x = Math.max(-12,cx*16); x < Math.min(12,cx*16+16); x++) {
                int y = 67 + Math.floorDiv(x,4);
                for (int z = 4; z < 7; z++) {
                    if (floor(chunk,x,z) == y && chunk.getBlockState(new BlockPos(x,y,z)).isAir()
                            && chunk.getBlockState(new BlockPos(x,y+1,z)).isAir()) exact++;
                }
            }
        }
        assertEquals(road.area(),exact,"Both halves must meet the same shared road profile");
    }

    @Test
    void alternatingGenerationAndLateEarthworkTimings() {
        var pad = new RectInt(-12,12,-10,10);
        var target = 64;
        var grade = new TerrainGrade(new ChunkPos(-1,0),pad,(x,z) -> target,4,12,16,.2);
        var natural = new CarvedTerrainFixture(42);
        var early = new CarvedTerrainFixture(42,d -> new Blend(d,grade));
        long[] base = new long[20], shaped = new long[20], late = new long[20];
        int writes = 0;
        for (int i = -6; i < base.length; i++) {
            for (int pass = 0; pass < 2; pass++) {
                boolean apply = (i & 1) == pass;
                long start = System.nanoTime();
                var chunk = (apply ? early : natural).generate(-1,0);
                long elapsed = System.nanoTime()-start;
                if (i >= 0) (apply ? shaped : base)[i] = elapsed;
                if (apply) continue;
                // 下界对照：仅修核心 12×10 区的实体高度与草皮，不含边缘、树木、光照和同步。
                var pos = new BlockPos.MutableBlockPos();
                writes = 0;
                start = System.nanoTime();
                for (int x = -12; x < 0; x++) for (int z = 0; z < 10; z++) {
                    int bottom = floor(chunk,x,z);
                    int top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG,x,z)+1;
                    for (int y = top-1; y >= target; y--) {
                        chunk.setBlockState(pos.set(x,y,z),Blocks.AIR.defaultBlockState(),false);
                        writes++;
                    }
                    for (int y = bottom; y < target-1; y++) {
                        chunk.setBlockState(pos.set(x,y,z),Blocks.STONE.defaultBlockState(),false);
                        writes++;
                    }
                    chunk.setBlockState(pos.set(x,target-1,z),Blocks.GRASS_BLOCK.defaultBlockState(),false);
                    writes++;
                }
                if (i >= 0) late[i] = System.nanoTime()-start;
            }
        }
        Arrays.sort(base); Arrays.sort(shaped); Arrays.sort(late);
        System.out.printf(Locale.ROOT,"TIMINGS ms n=20 baseline=%.3f/%.3f shaped=%.3f/%.3f lateCoreOnly=%.3f/%.3f writes=%d%n",
                base[9]/1e6,base[18]/1e6,shaped[9]/1e6,shaped[18]/1e6,late[9]/1e6,late[18]/1e6,writes);
    }

    @Test
    void joinReturnsNullWhenBothSlicesAbsentAndValidatesBothUpfront() {
        var pos = new ChunkPos(0, 0);
        var open = java.util.Set.of(new com.buildgen.geom.CellSet.Cell(0, 0));
        assertNull(TerrainGrade.join(pos, null, null, open));

        var rect = new RectInt(0, 4, 0, 4);
        var village = new TerrainGrade(pos, rect, (x, z) -> 64, 4, 8, 12, .2);
        var incompatible = new TerrainGrade(new ChunkPos(1, 0), new RectInt(16, 20, 0, 4), (x, z) -> 64, 4, 8, 12, .2);
        assertThrows(IllegalArgumentException.class,
                () -> TerrainGrade.join(pos, village, incompatible, java.util.Set.of()));
    }

    private static int floor(ProtoChunk chunk, int x, int z) {
        return chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG,x,z)+1;
    }
}
