package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import org.junit.jupiter.api.Test;

class CarvedTerrainTest {
    @Test
    void compareAllNineCentersAfterCollectingBorderAndRestoreInReverse() {
        var fixture = new CarvedTerrainFixture(42L);
        var region = new VillageSurveyRegion(-2, -2, 5, 5);
        var restored = new VillageSurveyRegion(-2, -2, 5, 5);
        var snapshots = new ArrayList<TerrainSurvey.Sample>();
        var ops = OverworldFixture.VANILLA.createSerializationContext(NbtOps.INSTANCE);
        long generation = 0, capture = 0;
        for (int z = -2; z <= 2; z++) {
            for (int x = -2; x <= 2; x++) {
                long start = System.nanoTime();
                var chunk = fixture.generate(x, z);
                long ready = System.nanoTime();
                var sample = TerrainSurvey.captureAfterCarvers(chunk);
                capture += System.nanoTime() - ready;
                generation += ready - start;
                for (int dz = 0; dz < 16; dz++) {
                    for (int dx = 0; dx < 16; dx++) {
                        int bx = chunk.getPos().getBlockX(dx), bz = chunk.getPos().getBlockZ(dz);
                        for (var type : new Heightmap.Types[]{Heightmap.Types.WORLD_SURFACE_WG, Heightmap.Types.OCEAN_FLOOR_WG}) {
                            assertEquals(scan(chunk, type, bx, bz), chunk.getHeight(type, bx, bz) + 1);
                        }
                    }
                }
                region.accept(sample);
                var tag = TerrainSurvey.SNAPSHOT_CODEC.encodeStart(ops, sample).getOrThrow();
                var copy = TerrainSurvey.SNAPSHOT_CODEC.parse(ops, tag).getOrThrow();
                assertEquals(sample, copy);
                snapshots.add(copy);
            }
        }
        Collections.reverse(snapshots);
        snapshots.forEach(restored::accept);
        long started = System.nanoTime();
        var selected = region.select(42L, 1, 1, s -> true);
        long elapsed = System.nanoTime() - started;
        assertEquals(selected, restored.select(42L, 1, 1, s -> true));
        int dry = (int) snapshots.stream().filter(TerrainSurvey.Sample::dryCandidate).count();
        assertEquals(snapshots.stream().anyMatch(s -> s.dryCandidate() && (s.x() >> 4) >= -1 && (s.x() >> 4) <= 1
                && (s.z() >> 4) >= -1 && (s.z() >> 4) <= 1), selected.isPresent());
        System.out.printf("CARVED seed=42 chunks=25 dry=%d generation_ms=%.2f capture_us=%.2f select_us=%.2f winner=%s%n",
                dry, generation / 1e6, capture / 1e3, elapsed / 1e3,
                selected.map(s -> s.center().x() + "," + s.center().z() + " reachable=" + s.reachable()).orElse("none"));
    }

    @Test
    void swapBuildableBankWithoutChangingSeedOrCandidateBounds() {
        var fixture = new CarvedTerrainFixture(42L);
        var left = new VillageSurveyRegion(-2, -1, 5, 3);
        var right = new VillageSurveyRegion(-2, -1, 5, 3);
        for (int z = -1; z <= 1; z++) {
            for (int x = -2; x <= 2; x++) {
                var chunk = fixture.generate(x, z);
                // 控制变量：在地形上方造同一组小平台，保持两个备选点干燥，只交换外围水带。
                var pad = new BlockPos(x * 16 + 8, chunk.getMaxBuildHeight() - 20 + z * 4, z * 16 + 8);
                chunk.setBlockState(pad, Blocks.STONE.defaultBlockState(), false);
                chunk.setBlockState(pad.above(), (x == 2 || (x == 1 && z != 0) ? Blocks.WATER : Blocks.AIR).defaultBlockState(), false);
                left.accept(TerrainSurvey.captureAfterCarvers(chunk));
                chunk.setBlockState(pad.above(), (x == -2 || (x == -1 && z != 0) ? Blocks.WATER : Blocks.AIR).defaultBlockState(), false);
                right.accept(TerrainSurvey.captureAfterCarvers(chunk));
            }
        }
        var a = left.select(42, 1, 1, s -> true).orElseThrow();
        var b = right.select(42, 1, 1, s -> true).orElseThrow();
        assertEquals(-8, a.center().x());
        assertEquals(24, b.center().x());
        assertEquals(9, a.reachable());
        assertEquals(9, b.reachable());
    }

    @Test
    void warmSnapshotReadsExcludeGeneration() {
        var chunk = new CarvedTerrainFixture(42L).generate(0, 0);
        var samples = new TerrainSurvey.Sample[1024];
        long[] times = new long[41];
        for (int round = -10; round < times.length; round++) {
            long start = System.nanoTime();
            for (int i = 0; i < samples.length; i++) samples[i] = TerrainSurvey.captureAfterCarvers(chunk);
            if (round >= 0) times[round] = System.nanoTime() - start;
            assertEquals(samples[0], samples[samples.length - 1]);
        }
        java.util.Arrays.sort(times);
        System.out.printf("HOT same_chunk reads=1024 rounds=41 p50_us=%.2f p95_us=%.2f%n", times[20] / 1e3, times[38] / 1e3);
    }

    @Test
    void snapshotMatchesBlocksAndSurvivesLaterWrites() {
        var chunk = new CarvedTerrainFixture(42L).generate(-1, 0);
        var before = TerrainSurvey.captureAfterCarvers(chunk);
        assertTrue(before.biome().isPresent());
        assertEquals(-8, before.x());
        assertEquals(8, before.z());
        assertEquals(scan(chunk, Heightmap.Types.WORLD_SURFACE_WG, -8, 8), before.surfaceY());
        assertEquals(scan(chunk, Heightmap.Types.OCEAN_FLOOR_WG, -8, 8), before.floorY());
        var above = new BlockPos(before.x(), before.surfaceY() + 5, before.z());
        chunk.setBlockState(above, Blocks.STONE.defaultBlockState(), false);
        assertEquals(before.surfaceY() + 6, TerrainSurvey.captureAfterCarvers(chunk).surfaceY());
        chunk.setPersistedStatus(ChunkStatus.CARVERS);
        assertThrows(IllegalStateException.class, () -> TerrainSurvey.captureAfterCarvers(chunk));
    }

    private static int scan(ProtoChunk chunk, Heightmap.Types type, int x, int z) {
        int y = chunk.getMaxBuildHeight();
        var pos = new BlockPos.MutableBlockPos();
        while (y > chunk.getMinBuildHeight() && !type.isOpaque().test(chunk.getBlockState(pos.set(x, y - 1, z)))) y--;
        return y;
    }
}
