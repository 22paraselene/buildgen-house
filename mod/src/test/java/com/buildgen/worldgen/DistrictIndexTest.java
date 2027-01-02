package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;

import com.mojang.serialization.Lifecycle;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.LongPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderSet;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class DistrictIndexTest {
    @BeforeAll static void bootstrap() {
        assertNotNull(OverworldFixture.VANILLA);
    }

    @Test void remoteChunkBuildsBeforeTheCenterExistsAndMatchesARestart() throws IOException {
        var fixture = VillageScaleTest.flatRemoteVillage();
        var centerPos = fixture.centerChunk();
        var pieceType = StructurePieceType.MINE_SHAFT_ROOM;
        var spread = TrialStructureTest.placement();
        long seed = findSeed(spread, centerPos, s -> PlainsVillages.ownsInfluence(spread, s, fixture));
        var world = OverworldFixture.create(seed);
        var structure = structure(world);
        var target = remoteBuildingChunks(fixture).stream().filter(fixture.grades()::containsKey)
                .max(Comparator.comparingInt((ChunkPos pos) -> pos.getChessboardDistance(centerPos))
                        .thenComparingLong(ChunkPos::toLong)).orElseThrow();
        var firstRequests = new ArrayList<ChunkPos>();
        var index = new DistrictIndex(seed, spread, anchor -> {
            firstRequests.add(anchor);
            assertEquals(centerPos, anchor);
            return Optional.of(VillageScaleTest.planFlatRemoteVillage());
        });

        assertTrue(firstRequests.isEmpty());
        var remote = index.select(target, anchor -> fail("Remote callback queried a start at " + anchor));
        assertNotNull(remote);
        assertTrue(remote.remote());
        assertEquals(List.of(centerPos), firstRequests);
        assertNotSame(fixture, remote.plan());
        assertEquivalentPlans(fixture, remote.plan());
        assertDensityReplay(target, fixture.grades().get(target), remote.grade(), fixture.centerPos().getY());
        var firstChunk = flatChunk(world, target, fixture.centerPos().getY());
        assertBuilt(firstChunk, remote, structure);
        assertSame(remote.plan(), index.plan(centerPos).orElseThrow(), "Center and remote must receive the same cached plan");
        assertEquals(List.of(centerPos), firstRequests);
        var stub = TrialStructure.independentStub(index.plan(centerPos).orElseThrow(), pieceType);
        var start = new StructureStart(structure, centerPos, 0, stub.getPiecesBuilder().build());
        assertSingleLocateTarget(world, seed, spread, structure, remote.plan(), start);
        var center = index.select(centerPos, anchor -> {
            assertEquals(centerPos, anchor);
            return index.plan(anchor).orElseThrow();
        });
        assertNotNull(center);
        assertFalse(center.remote());
        assertSame(center.plan(), remote.plan());
        assertNull(index.select(centerPos, anchor -> null), "Within the vanilla reference radius a cached plan is not a start");
        var centerChunk = flatChunk(world, centerPos, fixture.centerPos().getY());
        assertEquals(0, applyWithoutDependencies(centerChunk, remote, structure), "Remote authorization must be limited to its target");
        centerChunk.setStartForStructure(structure, start);
        assertTrue(VillageTrial.applyIndependentSlice(centerChunk, center, structure, pos -> {
            assertEquals(centerPos, pos);
            return centerChunk;
        }) > 0);

        var replayRequests = new ArrayList<ChunkPos>();
        var restarted = new DistrictIndex(seed, spread, anchor -> {
            replayRequests.add(anchor);
            assertEquals(centerPos, anchor);
            return Optional.of(VillageScaleTest.planFlatRemoteVillage());
        });
        var rebuilt = restarted.plan(centerPos).orElseThrow();
        assertNotSame(remote.plan(), rebuilt, "Restart shall rebuild, not retain the prior index entry");
        var replay = restarted.select(target, anchor -> fail("Rebuilt remote queried a start at " + anchor));
        assertNotNull(replay);
        assertTrue(replay.remote());
        assertSame(rebuilt, replay.plan());
        assertEquals(List.of(centerPos), replayRequests);
        assertEquivalentPlans(remote.plan(), rebuilt);
        var oldPieces = start.getPieces().stream().map(piece -> new TrialPiece(pieceType, piece.createTag(null))).toList();
        var loaded = new StructureStart(structure, centerPos, 0,
                new net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer(new ArrayList<>(oldPieces)));
        assertTrue(PlainsVillages.matches(loaded, rebuilt, pieceType));
        assertDensityReplay(target, remote.grade(), replay.grade(), rebuilt.centerPos().getY());

        var replayChunk = flatChunk(world, target, rebuilt.centerPos().getY());
        assertBuilt(replayChunk, replay, structure);
        var height = rebuilt.centerPos().getY();
        var check = new BlockPos.MutableBlockPos();
        for (int z = target.getMinBlockZ(); z <= target.getMaxBlockZ(); z++) {
            for (int x = target.getMinBlockX(); x <= target.getMaxBlockX(); x++) {
                for (int y = height - 8; y <= height + 32; y++) {
                    check.set(x, y, z);
                    assertEquals(firstChunk.getBlockState(check), replayChunk.getBlockState(check), check::toString);
                }
            }
        }
    }

    @Test void reverseSearchFindsTheSameSpreadAnchorsAcrossPositiveAndNegativeRegions() throws IOException {
        var spread = TrialStructureTest.placement();
        var radius = PlainsPlanner.WORK_RADIUS;
        long seed = 3;
        var anchors = new HashSet<ChunkPos>();
        for (int z = -4; z <= 4; z++) for (int x = -4; x <= 4; x++)
            anchors.add(spread.getPotentialStructureChunk(seed, x * spread.spacing(), z * spread.spacing()));
        for (int z = -1; z <= 1; z++) for (int x = -1; x <= 1; x++) {
            var center = spread.getPotentialStructureChunk(seed, x * spread.spacing(), z * spread.spacing());
            for (int dz : new int[]{-radius, 0, radius}) for (int dx : new int[]{-radius, 0, radius}) {
                var target = new ChunkPos(center.x + dx, center.z + dz);
                var expected = anchors.stream().filter(a -> a.getChessboardDistance(target) <= radius).toList();
                var actual = DistrictIndex.candidates(spread, seed, target, radius);
                assertEquals(expected.size(), actual.size(), target::toString);
                assertEquals(new HashSet<>(expected), new HashSet<>(actual), target::toString);
                assertTrue(actual.contains(center), target::toString);
            }
        }
    }

    @Test void competingDistrictCannotClaimAChunkOwnedByItsNeighbor() {
        var plan = VillageScaleTest.flatRemoteVillage();
        var center = plan.centerChunk();
        var spread = new RandomSpreadStructurePlacement(16, 1, RandomSpreadType.LINEAR, 17483691);
        var targets = remoteBuildingChunks(plan);
        long seed = findSeed(spread, center, s -> targets.stream().anyMatch(pos -> !center.equals(nearest(spread, s, pos)))
                && losingTie(spread, s, center).isPresent());
        var target = targets.stream().filter(pos -> !center.equals(nearest(spread, seed, pos))).findFirst().orElseThrow();
        var winner = nearest(spread, seed, target);
        assertNotEquals(center, winner);
        assertFalse(PlainsVillages.ownsInfluence(spread, seed, plan), "A village must not publish influence in its neighbor's district");
        assertNoFallback(spread, seed, target, winner);

        var tied = losingTie(spread, seed, center).orElseThrow();
        var tieWinner = nearest(spread, seed, tied);
        assertEquals(center.getChessboardDistance(tied), tieWinner.getChessboardDistance(tied));
        assertTrue(tieWinner.toLong() < center.toLong());
        assertNoFallback(spread, seed, tied, tieWinner);
    }

    private static void assertNoFallback(RandomSpreadStructurePlacement spread, long seed, ChunkPos target, ChunkPos winner) {
        var requests = new ArrayList<ChunkPos>();
        var index = new DistrictIndex(seed, spread, anchor -> {
            assertEquals(winner, anchor);
            requests.add(anchor);
            return Optional.empty();
        });
        var selection = index.select(target, anchor -> {
            assertEquals(winner, anchor);
            requests.add(anchor);
            return null;
        });
        assertNull(selection, "An ineligible neighbor must not let the losing district claim the chunk");
        assertEquals(List.of(winner), requests);
    }

    @Test void vanillaPlacementConflictCannotProduceAStartOrAnyRemoteWrites() throws IOException {
        var fixture = VillageScaleTest.flatRemoteVillage();
        var center = fixture.centerChunk();
        var spread = TrialStructureTest.placement();
        var vanilla = new RandomSpreadStructurePlacement(34, 8, RandomSpreadType.LINEAR, 10387312);
        long seed = findSeed(spread, center, s -> PlainsVillages.ownsInfluence(spread, s, fixture)
                && !DistrictIndex.candidates(vanilla, s, center, PlainsPlanner.REFERENCE_RADIUS).isEmpty());
        var target = remoteBuildingChunks(fixture).getFirst();
        var index = new DistrictIndex(seed, spread, vanilla, anchor -> fail("Ineligible anchor reached planner: " + anchor));
        var world = OverworldFixture.create(seed);
        var chunk = flatChunk(world, target, fixture.centerPos().getY());
        var writes = fixture.blocks().slice(target);
        assertFalse(writes.isEmpty());
        var before = writes.stream().map(w -> chunk.getBlockState(w.pos())).toList();
        assertTrue(index.plan(center).isEmpty());
        var selection = index.select(target, anchor -> fail("Ineligible remote queried a start at " + anchor));
        assertNull(selection);
        assertEquals(0, applyWithoutDependencies(chunk, selection, structure(world)));
        assertEquals(before, writes.stream().map(w -> chunk.getBlockState(w.pos())).toList());
        assertTrue(chunk.getAllStarts().isEmpty());
    }

    private static long findSeed(RandomSpreadStructurePlacement spread, ChunkPos center, LongPredicate accept) {
        for (long seed = 0; seed < 500_000; seed++) {
            if (spread.getPotentialStructureChunk(seed, center.x, center.z).equals(center) && accept.test(seed)) return seed;
        }
        throw new AssertionError("No spread key for this synthetic ownership case");
    }

    private static Optional<ChunkPos> losingTie(RandomSpreadStructurePlacement spread, long seed, ChunkPos center) {
        int r = PlainsPlanner.WORK_RADIUS;
        for (int z = center.z - r; z <= center.z + r; z++) for (int x = center.x - r; x <= center.x + r; x++) {
            var pos = new ChunkPos(x, z);
            if (center.getChessboardDistance(pos) <= PlainsPlanner.REFERENCE_RADIUS) continue;
            var winner = nearest(spread, seed, pos);
            if (winner != null && winner.toLong() < center.toLong()
                    && winner.getChessboardDistance(pos) == center.getChessboardDistance(pos)) return Optional.of(pos);
        }
        return Optional.empty();
    }

    private static ChunkPos nearest(RandomSpreadStructurePlacement spread, long seed, ChunkPos pos) {
        return DistrictIndex.candidates(spread, seed, pos, PlainsPlanner.WORK_RADIUS).stream()
                .min(Comparator.comparingInt((ChunkPos p) -> p.getChessboardDistance(pos))
                        .thenComparingLong(ChunkPos::toLong)).orElse(null);
    }

    private static List<ChunkPos> remoteBuildingChunks(VillageTrial.Published plan) {
        var buildingPositions = plan.outdoors().works().plan().plots().stream()
                .filter(plot -> plot.request().role() == VillageSkeleton.Role.HOUSE
                        || plot.request().role() == VillageSkeleton.Role.LANDMARK)
                .flatMap(plot -> plot.site().blocks().stream().filter(w -> w.pos().y() >= plot.site().groundY()))
                .filter(write -> !write.onlyIfReplaceable())
                .map(write -> new BlockPos(write.pos().x(), write.pos().y(), write.pos().z()))
                .collect(java.util.stream.Collectors.toSet());
        return plan.blocks().chunks().stream()
                .filter(pos -> pos.getChessboardDistance(plan.centerChunk()) > PlainsPlanner.REFERENCE_RADIUS)
                .filter(pos -> plan.blocks().slice(pos).stream().anyMatch(w -> !w.state().isAir()
                        && !w.onlyIfReplaceable() && buildingPositions.contains(w.pos())))
                .sorted(Comparator.comparingLong(ChunkPos::toLong)).toList();
    }

    private static TrialStructure structure(OverworldFixture world) {
        return new TrialStructure(new Structure.StructureSettings(
                HolderSet.direct(List.copyOf(world.generator().getBiomeSource().possibleBiomes()))));
    }

    private static ProtoChunk flatChunk(OverworldFixture world, ChunkPos pos, int surface) {
        var biomes = new MappedRegistry<Biome>(Registries.BIOME, Lifecycle.stable());
        OverworldFixture.VANILLA.lookupOrThrow(Registries.BIOME).listElements()
                .forEach(b -> biomes.register(b.key(), b.value(), RegistrationInfo.BUILT_IN));
        var chunk = new ProtoChunk(pos, UpgradeData.EMPTY, world.height(), biomes.freeze(), null);
        var block = new BlockPos.MutableBlockPos();
        for (int z = pos.getMinBlockZ(); z <= pos.getMaxBlockZ(); z++) for (int x = pos.getMinBlockX(); x <= pos.getMaxBlockX(); x++) {
            chunk.setBlockState(block.set(x, surface - 3, z), Blocks.STONE.defaultBlockState(), false);
            chunk.setBlockState(block.set(x, surface - 2, z), Blocks.DIRT.defaultBlockState(), false);
            chunk.setBlockState(block.set(x, surface - 1, z), Blocks.GRASS_BLOCK.defaultBlockState(), false);
        }
        chunk.setPersistedStatus(ChunkStatus.SURFACE);
        Heightmap.primeHeightmaps(chunk, EnumSet.of(Heightmap.Types.WORLD_SURFACE_WG));
        return chunk;
    }

    private static void assertBuilt(ProtoChunk chunk, DistrictIndex.Selection selection, Structure structure) {
        var required = selection.plan().blocks().slice(chunk.getPos()).stream()
                .filter(write -> !write.onlyIfReplaceable() && !write.state().isAir()).toList();
        assertFalse(required.isEmpty());
        assertTrue(required.stream().anyMatch(w -> chunk.getBlockState(w.pos()) != w.state()));
        assertTrue(applyWithoutDependencies(chunk, selection, structure) > 0);
        required.forEach(w -> assertEquals(w.state(), chunk.getBlockState(w.pos()), w.pos()::toString));
        assertTrue(chunk.getAllStarts().isEmpty(), "Remote construction must not create a second start");
    }

    private static int applyWithoutDependencies(ProtoChunk chunk, DistrictIndex.Selection selection, Structure structure) {
        Function<ChunkPos, ChunkAccess> noNeighborLoads = pos -> fail("Local construction queried chunk " + pos);
        return VillageTrial.applyIndependentSlice(chunk, selection, structure, noNeighborLoads);
    }

    private static void assertDensityReplay(ChunkPos pos, TerrainGrade a, TerrainGrade b, int floor) {
        assertNotNull(a);
        assertNotNull(b);
        boolean changed = false;
        double natural = .25;
        for (int z = pos.getMinBlockZ(); z <= pos.getMaxBlockZ(); z++) for (int x = pos.getMinBlockX(); x <= pos.getMaxBlockX(); x++) {
            for (int y : new int[]{floor - 2, floor, floor + 2, floor + 16}) {
                double blended = a.blend(x, y, z, natural);
                changed |= blended != natural;
                assertEquals(blended, b.blend(x, y, z, natural));
            }
        }
        assertTrue(changed, "Remote density slice must change at least one sampled density");
    }

    private static void assertEquivalentPlans(VillageTrial.Published first, VillageTrial.Published second) {
        assertEquals(first.centerPos(), second.centerPos());
        assertEquals(first.survey().grid().orElseThrow().columns(), second.survey().grid().orElseThrow().columns());
        assertEquals(first.workChunks(), second.workChunks());
        assertEquals(first.grades().keySet(), second.grades().keySet());
        assertEquals(first.outdoors().fields(), second.outdoors().fields());
        for (var pos : second.workChunks())
            assertEquals(new HashSet<>(first.blocks().slice(pos)), new HashSet<>(second.blocks().slice(pos)), pos::toString);
    }

    private static void assertSingleLocateTarget(OverworldFixture world, long seed, TrialPlacement spread,
            TrialStructure structure, VillageTrial.Published plan, StructureStart start) {
        var center = plan.centerChunk();
        assertTrue(start.isValid());
        assertEquals(center, start.getChunkPos());
        assertTrue(start.getBoundingBox().isInside(plan.centerPos()));
        assertTrue(plan.workChunks().stream().filter(p -> p.getChessboardDistance(center) > PlainsPlanner.REFERENCE_RADIUS)
                .noneMatch(p -> start.getBoundingBox().intersects(p.getMinBlockX(), p.getMinBlockZ(), p.getMaxBlockX(), p.getMaxBlockZ())));
        var sets = new MappedRegistry<StructureSet>(Registries.STRUCTURE_SET, Lifecycle.stable());
        var holder = net.minecraft.core.Holder.<Structure>direct(structure);
        sets.register(TrialRegistry.SET, new StructureSet(holder, spread), RegistrationInfo.BUILT_IN);
        var state = world.generator().createState(sets.freeze().asLookup(), world.state(), seed);
        assertEquals(List.of(spread), state.getPlacementsForStructure(holder));
        int x0 = Math.floorDiv(center.x, spread.spacing()) * spread.spacing();
        int z0 = Math.floorDiv(center.z, spread.spacing()) * spread.spacing();
        var targets = new HashSet<ChunkPos>();
        for (int z = z0; z < z0 + spread.spacing(); z++) for (int x = x0; x < x0 + spread.spacing(); x++)
            targets.add(spread.getPotentialStructureChunk(seed, x, z));
        assertEquals(java.util.Set.of(center), targets);
        var locate = spread.getLocatePos(targets.iterator().next());
        assertEquals(plan.centerPos().getX(), locate.getX());
        assertEquals(plan.centerPos().getZ(), locate.getZ());
    }
}
