package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;
import com.buildgen.geom.CellSet.Cell;
import com.buildgen.geom.RectInt;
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
    @Test void nonOriginPlainsHasItsOwnStartAndReloadsPieces() throws java.io.IOException {
        var world=OverworldFixture.create(3);
        var lookup=OverworldFixture.VANILLA.lookupOrThrow(Registries.BIOME);
        var allowed=net.minecraft.core.HolderSet.direct(lookup.getOrThrow(Biomes.PLAINS),lookup.getOrThrow(Biomes.MEADOW));
        var runtime=new com.buildgen.plan.GenerationRuntime(com.buildgen.world.MinecraftBlockCatalog.INSTANCE,
                com.buildgen.config.ConfigLoader.loadBundledStateMappings(),com.buildgen.config.ConfigLoader.loadBundledColors());
        var spread=TrialStructureTest.placement();
        var own=new TrialStructure(new net.minecraft.world.level.levelgen.structure.Structure.StructureSettings(allowed));
        var anchors=List.of(new ChunkPos(-111,112),new ChunkPos(81,372));
        var cells=List.of(new ChunkPos(-4,3),new ChunkPos(2,12));
        var vanilla=new net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement(34,8,
                net.minecraft.world.level.levelgen.structure.placement.RandomSpreadType.LINEAR,10387312);
        var collision=vanilla.getPotentialStructureChunk(3,0,0);
        assertTrue(PlainsVillages.candidates(vanilla,3,collision).contains(collision));
        var sets=new net.minecraft.core.MappedRegistry<>(Registries.STRUCTURE_SET,com.mojang.serialization.Lifecycle.stable());
        var holder=net.minecraft.core.Holder.<net.minecraft.world.level.levelgen.structure.Structure>direct(own);
        sets.register(TrialRegistry.SET,new net.minecraft.world.level.levelgen.structure.StructureSet(holder,spread),net.minecraft.core.RegistrationInfo.BUILT_IN);
        var state=world.generator().createState(sets.freeze().asLookup(),world.state(),3);
        assertEquals(List.of(spread),state.getPlacementsForStructure(holder));
        assertTrue(PlainsVillages.activate(state,world.generator(),world.height(),own,vanilla,p->true));
        try {
        for (int i=0;i<anchors.size();i++) {
            var cell=cells.get(i);
            var anchor=spread.getPotentialStructureChunk(3,cell.x*spread.spacing(),cell.z*spread.spacing());
            assertEquals(anchors.get(i),anchor);
            assertTrue(spread.isStructureChunk(state,anchor.x,anchor.z));
            assertFalse(spread.isStructureChunk(state,anchor.x+1,anchor.z));
            assertNotEquals(vanilla.getPotentialStructureChunk(3,cell.x*34,cell.z*34),anchor);
            assertTrue(PlainsVillages.candidates(vanilla,3,anchor).isEmpty(),anchor::toString);
            var context=new net.minecraft.world.level.levelgen.structure.Structure.GenerationContext(
                    net.minecraft.core.RegistryAccess.EMPTY,world.generator(),world.generator().getBiomeSource(),world.state(),null,
                    3,anchor,world.height(),allowed::contains);
            var plan=LocateMetrics.measure(8,()->PlainsVillages.independent(context,own)).orElseThrow();
            assertSame(plan,LocateMetrics.measure(8,()->PlainsVillages.independent(context,own)).orElseThrow());
            assertEquals(anchor,plan.centerChunk());
            assertTrue(PlainsVillages.ownsInfluence(spread,3,plan));
            for (var pos:plan.grades().keySet())
                assertTrue(DistrictIndex.candidates(spread,3,pos,PlainsPlanner.WORK_RADIUS).contains(anchor));
            var type=net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType.MINE_SHAFT_ROOM;
            var originalStructure=OverworldFixture.VANILLA.lookupOrThrow(Registries.STRUCTURE)
                    .getOrThrow(net.minecraft.world.level.levelgen.structure.BuiltinStructures.VILLAGE_PLAINS).value();
            var start=new net.minecraft.world.level.levelgen.structure.StructureStart(own,anchor,1,
                    TrialStructure.independentStub(plan,type).getPiecesBuilder().build());
            assertNotSame(originalStructure,start.getStructure());
            assertSame(own,start.getStructure());
            assertEquals(1,start.getReferences());
            assertEquals(anchor,start.getChunkPos());
            assertEquals(plan.centerPos().getX(),spread.getLocatePos(anchor).getX());
            assertEquals(plan.centerPos().getZ(),spread.getLocatePos(anchor).getZ());
            var saved=new java.util.ArrayList<net.minecraft.world.level.levelgen.structure.StructurePiece>();
            for (var piece:start.getPieces()) saved.add(new TrialPiece(type,piece.createTag(null)));
            assertFalse(((TrialPiece)saved.getFirst()).revision().isEmpty());
            var loaded=new net.minecraft.world.level.levelgen.structure.StructureStart(own,anchor,1,
                    new net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer(saved));
             var rebuilt=LocateMetrics.measure(8,()->PlainsPlanner.prepare(world.generator(),world.state(),world.height(),
                     3,anchor,allowed::contains,runtime,p->PlainsVillages.ownsInfluence(spread,3,p))).orElseThrow();
            assertTrue(PlainsVillages.matches(loaded,rebuilt,type));
            assertEquals(plan.outdoors().works().plan().streets(),rebuilt.outdoors().works().plan().streets());
            assertEquals(plan.outdoors().fields(),rebuilt.outdoors().fields());
             assertEquals(plan.workChunks(),rebuilt.workChunks());
             assertEquals(plan.survey().grid().orElseThrow().columns(),rebuilt.survey().grid().orElseThrow().columns());
             assertTrue(plan.workChunks().containsAll(plan.blocks().chunks()));
             for (var pos:plan.workChunks()) assertEquals(new HashSet<>(plan.blocks().slice(pos)),new HashSet<>(rebuilt.blocks().slice(pos)));
             assertTrue(plan.workChunks().stream().allMatch(p->p.getChessboardDistance(anchor)<=PlainsPlanner.WORK_RADIUS));
            System.out.printf("PLAINS anchor=%s center=%s pieces=%d works=%d%n",anchor,plan.centerPos(),saved.size(),plan.workChunks().size());
        }
        } finally { PlainsVillages.release(world.state()); }
        assertFalse(PlainsVillages.enabled(world.state()));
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
            assertEquals(1, columns.get(),"This chunk center coincides with one grid support");
            assertEquals(dry ? 1 : 0, biomeCalls.get());
        }
    }

    @Test void growsTowardDryEdgesOnTheSameGridWithoutResampling() {
        var anchor = new ChunkPos(-1, -1);
        var limit = PlainsPlanner.buildableArea(anchor);
        var calls = new HashSet<Cell>();
        java.util.function.BiFunction<Integer, Integer, TerrainSurvey.Sample> predict = (x, z) -> {
            assertTrue(calls.add(new Cell(x, z)), "Duplicate height prediction");
            boolean dry = x > -72 && z > -72;
            return new TerrainSurvey.Sample(x, z, 64, dry ? 64 : 62, Optional.empty(),
                    TerrainSurvey.Source.NOISE_COLUMN, true);
        };
        var initial = PredictionGrid.sample(new RectInt(-72, 73, -72, 73), 16, predict).orElseThrow();
        var expanded = initial.grow(limit, 25, predict);
        assertEquals(25, calls.size());
        assertTrue(expanded.columns().entrySet().containsAll(initial.columns().entrySet()));
        assertTrue(expanded.columns().values().stream().anyMatch(s -> s.x() == 120 && s.z() == 120));
        var largest = expanded.grow(limit, PlainsPlanner.MAX_COLUMNS, predict);
        assertEquals(36, calls.size());
        assertTrue(largest.columns().entrySet().containsAll(expanded.columns().entrySet()));
        for (int side = 7; side <= 8; side++) {
            var next = largest.grow(limit, PlainsPlanner.MAX_COLUMNS, predict);
            assertEquals(side * side, calls.size());
            assertTrue(next.columns().entrySet().containsAll(largest.columns().entrySet()));
            assertTrue(next.isSquare(side));
            largest = next;
        }
        assertEquals(PlainsPlanner.MAX_COLUMNS, calls.size());
        var full = largest;
        assertThrows(IllegalArgumentException.class, () -> full.grow(limit, PlainsPlanner.MAX_COLUMNS, predict));
        assertEquals(PlainsPlanner.MAX_COLUMNS, calls.size());
        assertTrue(limit.intersection(full.growArea()).filter(full.growArea()::equals).isPresent());
    }

    @Test void highlandAddsOnlyTheUphillStripAndKeepsTheOrdinaryWindow() {
        var initialArea = new RectInt(-72, 73, -72, 73);
        var limit = new RectInt(-150, 150, -150, 150);
        var calls = new HashSet<Cell>();
        java.util.function.BiFunction<Integer, Integer, TerrainSurvey.Sample> predict = (x, z) -> {
            assertTrue(calls.add(new Cell(x, z)), "Duplicate height prediction");
            int y = x <= -72 ? 80 : 64;
            return new TerrainSurvey.Sample(x, z, y, y, Optional.empty(), TerrainSurvey.Source.NOISE_COLUMN, true);
        };
        var initial = PredictionGrid.sample(initialArea, 16, predict).orElseThrow();
        var sampling = new PredictionGrid.Sampling(predict, initial);
        assertFalse(initial.hasHighland(64));
        assertTrue(sampling.highland(initial, initialArea, 64, 64).isEmpty());
        assertTrue(sampling.highland(initial, limit, 64, 19).isEmpty());
        assertEquals(16, calls.size(), "An out-of-bounds or unaffordable strip must not be probed");

        var result = sampling.highland(initial, limit, 64, 64).orElseThrow();
        assertEquals(initialArea, result.growArea());
        assertEquals(new RectInt(-120, 73, -72, 73), result.highlandArea());
        assertTrue(result.hasHighland(64));
        assertTrue(result.supports(-96, 0));
        assertFalse(result.supports(-121, 0));
        assertEquals(80, result.at(-96, 0).groundY());
        assertThrows(IllegalArgumentException.class, () -> result.at(-121, 0));
        assertEquals(20, calls.size());
        assertEquals(4, calls.stream().filter(c -> c.x() == -120).count());
        assertTrue(sampling.highland(result, limit, 64, 64).isEmpty(), "The plateau must not trigger further uphill probes");

        var grown = sampling.grow(result, limit, 64).orElseThrow();
        assertTrue(grown.isSquare(5));
        assertTrue(grown.columns().entrySet().containsAll(result.columns().entrySet()));
        assertEquals(grown.columns().size(), calls.size());
        for (int z = grown.highlandArea().z0(); z < grown.highlandArea().z1(); z++) {
            for (int x = grown.highlandArea().x0(); x < grown.highlandArea().x1(); x++) {
                assertTrue(grown.supports(x, z));
                assertFalse(grown.at(x, z).missing());
            }
        }
    }

    @Test void rejectedHighlandProbesAreReusedByOrdinaryGrowthButNotAsInterpolationSupport() {
        var initialArea = new RectInt(-72, 73, -72, 73);
        var limit = new RectInt(-150, 73, -150, 73);
        var calls = new HashSet<Cell>();
        java.util.function.BiFunction<Integer, Integer, TerrainSurvey.Sample> predict = (x, z) -> {
            assertTrue(calls.add(new Cell(x, z)), "Duplicate height prediction");
            int top = x == -72 ? 80 : 64;
            return new TerrainSurvey.Sample(x, z, top, x < -72 ? 62 : top, Optional.empty(),
                    TerrainSurvey.Source.NOISE_COLUMN, true);
        };
        var initial = PredictionGrid.sample(initialArea, 16, predict).orElseThrow();
        var sampling = new PredictionGrid.Sampling(predict, initial);
        assertTrue(sampling.highland(initial, limit, 80, 64).isEmpty());
        assertEquals(16, calls.size(), "No rise relative to the village center means no probes");
        assertTrue(sampling.highland(initial, limit, 64, 64).isEmpty());
        assertTrue(calls.size() > 16 && calls.size() <= 20);
        assertFalse(initial.supports(-96, 0));
        int afterProbe = calls.size();
        assertTrue(sampling.grow(initial, limit, 24).isEmpty());
        assertEquals(afterProbe, calls.size(), "Ordinary growth must reserve every missing point before predicting");
        var grown = sampling.grow(initial, limit, 25).orElseThrow();
        assertEquals(25, calls.size());
        assertEquals(25, grown.columns().size());
        assertTrue(grown.supports(-96, 0));
        assertFalse(grown.hasHighland(64));
    }

    @Test void nonSelectedSurveyNeverStartsLayoutOrExpansion() {
        for (var status : VillagePredictor.Status.values()) {
            if (status == VillagePredictor.Status.SELECTED) continue;
            var result = VillagePredictor.Result.skipped(status);
            assertTrue(PlainsPlanner.expand(result, 3, null, List.of(), (x,z) -> fail("Unexpected prediction")).isEmpty());
        }
    }

    @Test void onlyConclusiveMissesAreMemoized() {
        var rejected=new AtomicInteger();
        LocateMetrics.attempt(()->{LocateMetrics.uncertain();return Optional.empty();},rejected::incrementAndGet);
        assertThrows(IllegalStateException.class,()->LocateMetrics.attempt(()->{throw new IllegalStateException();},rejected::incrementAndGet));
        LocateMetrics.attempt(()->Optional.of(1),rejected::incrementAndGet);
        assertEquals(0,rejected.get());
        LocateMetrics.attempt(Optional::empty,rejected::incrementAndGet);
        assertEquals(1,rejected.get());
    }

    private static List<Integer> nearestFour(int center) {
        return IntStream.rangeClosed((center >> 4) - 8, (center >> 4) + 8)
                .map(chunk -> chunk * 16 + 8).filter(block -> Math.floorMod(block, 48) == 24).boxed()
                .sorted(Comparator.<Integer>comparingInt(block -> Math.abs(block - center)).thenComparingInt(block -> block))
                .limit(4).toList();
    }
}
