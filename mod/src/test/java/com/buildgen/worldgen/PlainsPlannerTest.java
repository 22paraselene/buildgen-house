package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;
import com.buildgen.geom.CellSet.Cell;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biomes;
import org.junit.jupiter.api.Test;

class PlainsPlannerTest {
    @Test void nonOriginPlainsUsesVanillaStartAndReloadsPieces() {
        var world=OverworldFixture.create(3);
        var lookup=OverworldFixture.VANILLA.lookupOrThrow(Registries.BIOME);
        var allowed=net.minecraft.core.HolderSet.direct(lookup.getOrThrow(Biomes.PLAINS),lookup.getOrThrow(Biomes.MEADOW));
        var runtime=new com.buildgen.plan.GenerationRuntime(com.buildgen.world.MinecraftBlockCatalog.INSTANCE,
                com.buildgen.config.ConfigLoader.loadBundledStateMappings(),com.buildgen.config.ConfigLoader.loadBundledColors());
        var spread=new net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement(34,8,
                net.minecraft.world.level.levelgen.structure.placement.RandomSpreadType.LINEAR,10387312);
        int checked=0,ok=0;
        for (var cell:List.of(new ChunkPos(2,-2),new ChunkPos(3,-2))) {
            var anchor=spread.getPotentialStructureChunk(3,cell.x*34,cell.z*34);
            var result=PlainsPlanner.prepare(world.generator(),world.state(),world.height(),3,anchor,allowed::contains,runtime);
            checked++;
            if (result.isEmpty()) continue;
            var plan=result.get();
            assertEquals(anchor,plan.centerChunk());
            assertTrue(PlainsVillages.ownsInfluence(spread,3,plan));
            for (var pos:plan.grades().keySet()) assertTrue(PlainsVillages.candidates(spread,3,pos).contains(anchor));
            var type=net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType.MINE_SHAFT_ROOM;
            var originalStructure=OverworldFixture.VANILLA.lookupOrThrow(Registries.STRUCTURE)
                    .getOrThrow(net.minecraft.world.level.levelgen.structure.BuiltinStructures.VILLAGE_PLAINS).value();
            var original=new net.minecraft.world.level.levelgen.structure.StructureStart(originalStructure,anchor,1,
                    TrialStructure.stub(plan,type).getPiecesBuilder().build());
            var replaced=PlainsVillages.replaceStart(original,plan,type);
            assertNotSame(original,replaced);
            assertSame(originalStructure,replaced.getStructure());
            assertEquals(1,replaced.getReferences());
            assertEquals(anchor,replaced.getChunkPos());
            var saved=new java.util.ArrayList<net.minecraft.world.level.levelgen.structure.StructurePiece>();
            for (var piece:replaced.getPieces()) saved.add(new TrialPiece(type,piece.createTag(null)));
            assertFalse(((TrialPiece)saved.getFirst()).revision().isEmpty());
            var loaded=new net.minecraft.world.level.levelgen.structure.StructureStart(originalStructure,anchor,1,
                    new net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer(saved));
            var rebuilt=PlainsPlanner.prepare(world.generator(),world.state(),world.height(),3,anchor,allowed::contains,runtime).orElseThrow();
            assertTrue(PlainsVillages.matches(loaded,rebuilt,type));
            assertEquals(plan.workChunks(),rebuilt.workChunks());
            for (var pos:plan.workChunks()) assertEquals(new HashSet<>(plan.blocks().slice(pos)),new HashSet<>(rebuilt.blocks().slice(pos)));
            assertTrue(plan.workChunks().stream().allMatch(p->p.getChessboardDistance(anchor)<=8));
            System.out.printf("PLAINS anchor=%s center=%s pieces=%d works=%d%n",anchor,plan.centerPos(),saved.size(),plan.workChunks().size());
            ok++;
        }
        System.out.printf("PLAINS checked=%d accepted=%d%n",checked,ok);
        assertEquals(2,ok);
    }
    @Test void keepsPositiveAndNegativeAnchorsAndSamplesOnlyTheNearestSixteenColumns() {
        var biomes = OverworldFixture.VANILLA.lookupOrThrow(Registries.BIOME);
        var forest = biomes.getOrThrow(Biomes.FOREST);
        var plains = biomes.getOrThrow(Biomes.PLAINS);
        for (var anchor : List.of(new ChunkPos(4, 5), new ChunkPos(-4, -5), new ChunkPos(6, -6))) {
            int centerX = anchor.getMiddleBlockX(), centerZ = anchor.getMiddleBlockZ();
            var calls = new HashSet<Cell>();
            var biomeCalls = new AtomicInteger();
            var survey = PlainsPlanner.survey(anchor, forest::equals, (x, y, z) -> {
                biomeCalls.incrementAndGet();
                assertEquals(new Cell(centerX, centerZ), new Cell(x, z));
                assertEquals(64, y); // The supporting block 63 belongs to a different quart layer.
                return forest;
            }, (x, z) -> {
                assertTrue(calls.add(new Cell(x, z)), "Duplicate height prediction");
                return new TerrainSurvey.Sample(x, z, 64, 64, Optional.of(plains),
                        TerrainSurvey.Source.NOISE_COLUMN, true);
            }).orElseThrow();
            var expected = new HashSet<Cell>();
            for (int x : nearestFour(centerX)) for (int z : nearestFour(centerZ)) expected.add(new Cell(x, z));
            assertEquals(16, calls.size());
            assertEquals(expected, calls);
            assertEquals(16, survey.grid().orElseThrow().columns().size());
            assertEquals(1, biomeCalls.get());
            var center = survey.site().orElseThrow().center();
            assertEquals(centerX, center.x());
            assertEquals(centerZ, center.z());
            assertEquals(anchor, new ChunkPos(center.x() >> 4, center.z() >> 4));
            assertEquals(Optional.of(forest), center.biome());
        }
    }

    @Test void rejectsIneligibleCenterBiomeAndWetCenterWithoutExtraPredictions() {
        var anchor = new ChunkPos(-5, 7);
        var biomes = OverworldFixture.VANILLA.lookupOrThrow(Registries.BIOME);
        var plains = biomes.getOrThrow(Biomes.PLAINS);
        var forest = biomes.getOrThrow(Biomes.FOREST);
        for (boolean dry : new boolean[]{true, false}) {
            var columns = new AtomicInteger();
            var biomeCalls = new AtomicInteger();
            assertTrue(PlainsPlanner.survey(anchor, plains::equals, (x, y, z) -> {
                biomeCalls.incrementAndGet();
                return forest;
            }, (x, z) -> {
                columns.incrementAndGet();
                return new TerrainSurvey.Sample(x, z, 64, dry ? 64 : 62, Optional.of(plains),
                        TerrainSurvey.Source.NOISE_COLUMN, true);
            }).isEmpty());
            assertEquals(16, columns.get());
            assertEquals(dry ? 1 : 0, biomeCalls.get());
        }
    }

    private static List<Integer> nearestFour(int center) {
        return IntStream.rangeClosed((center >> 4) - 8, (center >> 4) + 8)
                .map(chunk -> chunk * 16 + 8).filter(block -> Math.floorMod(block, 48) == 24).boxed()
                .sorted(Comparator.<Integer>comparingInt(block -> Math.abs(block - center)).thenComparingInt(block -> block))
                .limit(4).toList();
    }
}
