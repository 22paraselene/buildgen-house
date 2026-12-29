package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;

import com.buildgen.geom.RectInt;
import com.buildgen.worldgen.TerrainSurvey.Sample;
import com.buildgen.worldgen.VillagePredictor.*;
import com.mojang.serialization.Lifecycle;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.BiFunction;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.levelgen.structure.BuiltinStructureSets;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadType;
import net.minecraft.world.level.levelgen.structure.structures.IglooStructure;
import org.junit.jupiter.api.Test;

class VillagePredictorTest {
    private static final OverworldFixture WORLD = OverworldFixture.create(42);
    private static final Holder<Biome> LAND = OverworldFixture.VANILLA.lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.PLAINS);
    private static final Request ORIGIN = new Request(0, 0, false, List.of());
    private static final Limits LIMITS = new Limits(1, 1, 25, 2);

    static StructureSet set(int spacing, int separation, HolderSet<Biome> biomes) {
        var spread = new RandomSpreadStructurePlacement(spacing, separation, RandomSpreadType.LINEAR, 17);
        return new StructureSet(Holder.direct(new IglooStructure(new Structure.StructureSettings(biomes))), spread);
    }

    static VillagePredictor real(OverworldFixture world, long seed, StructureSet set, Limits limits) {
        var registry = new MappedRegistry<StructureSet>(Registries.STRUCTURE_SET, Lifecycle.stable());
        registry.register(BuiltinStructureSets.VILLAGES, set, RegistrationInfo.BUILT_IN);
        var state = world.generator().createState(registry.freeze().asLookup(), world.state(), seed);
        return VillagePredictor.create(world.generator(), state, world.height(), true, limits);
    }

    private static Sample dry(int x, int z, int y) {
        return new Sample(x, z, y, y, Optional.of(LAND), TerrainSurvey.Source.NOISE_COLUMN, true);
    }

    private static VillagePredictor fake(boolean enabled, Limits limits, BiFunction<Integer,Integer,Sample> predictor) {
        return new VillagePredictor(42, Optional.of(set(9, 2, HolderSet.direct(LAND))), null,
                enabled, limits, (x, y, z) -> LAND, predictor);
    }

    static Result run(VillagePredictor predictor, Request request) {
        return predictor.submit(request, Runnable::run).toCompletableFuture().join();
    }

    @Test
    void waterBiomeTagsExcludeDryIslandsFromLandScoringWithoutDestroyingSurveySamples() {
        var registry = new MappedRegistry<Biome>(Registries.BIOME,Lifecycle.stable());
        var lookup = OverworldFixture.VANILLA.lookupOrThrow(Registries.BIOME);
        for (var key : List.of(Biomes.PLAINS,Biomes.RIVER,Biomes.OCEAN))
            registry.register(key,lookup.getOrThrow(key).value(),RegistrationInfo.BUILT_IN);
        registry.freeze();
        var river = registry.getHolderOrThrow(Biomes.RIVER);
        var ocean = registry.getHolderOrThrow(Biomes.OCEAN);
        var land = registry.getHolderOrThrow(Biomes.PLAINS);
        registry.bindTags(java.util.Map.of(net.minecraft.tags.BiomeTags.IS_OCEAN,List.of(ocean),
                net.minecraft.tags.BiomeTags.IS_RIVER,List.of(river)));
        var set = Optional.of(set(9,2,HolderSet.direct(land,river,ocean)));
        for (var water : List.of(river,ocean)) {
            var p = new VillagePredictor(42,set,null,true,LIMITS,(x,y,z) -> land,
                    (x,z) -> new Sample(x,z,70,70,Optional.of(water),TerrainSurvey.Source.NOISE_COLUMN,true));
            var result = run(p,ORIGIN);
            assertEquals(Status.NO_SITE,result.status());
            assertEquals(16,result.grid().orElseThrow().columns().size());
            assertTrue(result.grid().get().columns().values().stream().allMatch(Sample::dryCandidate));
            var anchor = new VillagePredictor(42,set,null,true,LIMITS,(x,y,z) -> water,
                    (x,z) -> new Sample(x,z,70,70,Optional.of(land),TerrainSurvey.Source.NOISE_COLUMN,true));
            assertEquals(Status.NO_SITE,run(anchor,ORIGIN).status());
        }
    }

    @Test
    void earlyExclusionsAndBudgetNeverPredict() {
        BiFunction<Integer,Integer,Sample> none = (x,z) -> fail("unexpected prediction");
        assertEquals(Status.DISABLED, run(fake(false, LIMITS, none), ORIGIN).status());
        assertEquals(Status.RECORDED, run(fake(false, LIMITS, none), new Request(0, 0, true, List.of())).status());
        var p = fake(true, LIMITS, none);
        assertEquals(Status.RECORDED, run(p, new Request(0, 0, true, List.of())).status());
        var occupied = new Reservation(new ChunkPos(4, 4), new RectInt(0, 112, 0, 112));
        assertEquals(Status.EXCLUDED, run(p, new Request(0, 0, false, List.of(occupied))).status());
        var near = new Reservation(new ChunkPos(4, 4), new RectInt(64, 65, 64, 65));
        var farEnough = fake(true, new Limits(1, 1, 25, 10), none);
        assertEquals(Status.EXCLUDED, run(farEnough, new Request(0, 0, false, List.of(near))).status());
        assertEquals(Status.BUDGET, run(fake(true, new Limits(1, 1, 15, 2), none), ORIGIN).status());
        var end = OverworldFixture.VANILLA.lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.THE_END);
        assertEquals(Status.NO_BIOME, run(real(WORLD, 42, set(9, 2, HolderSet.direct(end)), LIMITS), ORIGIN).status());
    }

    @Test
    void oneWorldLatticeEvenAcrossZeroAndNoPredictionsForPlanQueries() {
        var seen = new HashSet<Long>();
        var grid = PredictionGrid.sample(new RectInt(-96, 96, -96, 96), 36, (x,z) -> {
            assertEquals(24, Math.floorMod(x, 48));
            assertEquals(24, Math.floorMod(z, 48));
            assertTrue(seen.add(ChunkPos.asLong(x, z)));
            return dry(x,z, 100 + x/4 + z/4);
        }).orElseThrow();
        assertEquals(20, grid.borderCount());
        for (int x = -96; x < 96; x += 4) for (int z = -96; z < 96; z += 4) {
            assertEquals(100 + x/4 + z/4, grid.at(x,z).groundY());
        }
        assertEquals(36, seen.size());
        assertThrows(IllegalArgumentException.class, () -> grid.at(121, 0));
    }

    @Test
    void doesNotAverageWaterBottomOrClassifyAbsentTerrainAsLand() {
        var wet = PredictionGrid.sample(new RectInt(-24, 25, -24, 25), 4,
                (x,z) -> x < 0 ? dry(x,z,80) : new Sample(x,z,63,-20,Optional.of(LAND),TerrainSurvey.Source.BASE_HEIGHT_WG,true)).orElseThrow();
        assertTrue(wet.at(-8,0).mixed());
        assertEquals(80, wet.at(-8,0).groundY());
        assertFalse(wet.at(8,0).dry());
        var missing = run(fake(true, LIMITS, (x,z) -> new Sample(x,z,-64,-64,Optional.empty(),TerrainSurvey.Source.NOISE_COLUMN,false)), ORIGIN);
        assertEquals(Status.UNCERTAIN, missing.status());
        assertTrue(missing.site().isEmpty());
    }

    @Test
    void betterLandMovesWinnerWhilePartialOccupancyAndBiomeOnlyRemoveAffectedCenters() {
        for (boolean west : new boolean[]{true, false}) {
            var p = fake(true, LIMITS, (x,z) -> (x < 48) == west ? dry(x,z,64)
                    : new Sample(x,z,70,50,Optional.of(LAND),TerrainSurvey.Source.BASE_HEIGHT_WG,true));
            var result = run(p, ORIGIN);
            assertEquals(west, result.site().orElseThrow().center().x() < 48);
        }
        var ocean = OverworldFixture.VANILLA.lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.OCEAN);
        var p = new VillagePredictor(42, Optional.of(set(9,2,HolderSet.direct(LAND))), null, true, LIMITS,
                (x,y,z) -> y == 64 && x == 56 ? LAND : ocean, (x,z) -> dry(x,z,64));
        var r = run(p, new Request(0,0,false,List.of(new Reservation(new ChunkPos(3,0),new RectInt(48,64,0,16)))));
        assertEquals(5, r.candidates());
        assertEquals(56, r.site().orElseThrow().center().x());
        assertTrue(r.site().get().center().z() >= 40);
    }

    @Test
    void oneEligibleGridCenterNeedsOnlyOneColumnAndCannotUseAMissingCorner() {
        var only = new VillagePredictor(42, Optional.of(set(9, 2, HolderSet.direct(LAND))), null, true,
                new Limits(0, 1, 1, 0), (x,y,z) -> LAND, (x,z) -> dry(x,z,72));
        var barriers = List.of(new RectInt(0,16,0,112), new RectInt(32,112,0,112),
                new RectInt(16,32,0,16), new RectInt(16,32,32,112));
        var blocked = barriers.stream().map(b -> new Reservation(new ChunkPos(b.x0() >> 4,b.z0() >> 4), b)).toList();
        var result = run(only, new Request(0,0,false,blocked));
        assertEquals(1, result.grid().orElseThrow().columns().size());
        assertEquals(0, result.grid().get().borderCount());
        assertEquals(24, result.site().orElseThrow().center().x());
        var missing = fake(true, LIMITS, (x,z) -> x == 24 && z == 24
                ? new Sample(x,z,-64,-64,Optional.empty(),TerrainSurvey.Source.NOISE_COLUMN,false) : dry(x,z,72));
        var partial = run(missing, ORIGIN);
        assertTrue(partial.missing() > 0);
        var winner = partial.site().orElseThrow().center();
        assertFalse(partial.grid().get().at(winner.x(), winner.z()).missing());
    }

    @Test
    void inFlightWorkIsSharedAndFailuresAreNotNegativeDecisions() {
        var queue = new ArrayList<Runnable>();
        var p = fake(true, LIMITS, (x,z) -> dry(x,z,75));
        var a = p.submit(ORIGIN, queue::add);
        var b = p.submit(ORIGIN, queue::add);
        assertEquals(1, queue.size());
        queue.getFirst().run();
        assertSame(a.toCompletableFuture().join(), b.toCompletableFuture().join());
        var rejected = p.submit(ORIGIN, task -> { throw new RejectedExecutionException(); });
        assertThrows(CompletionException.class, () -> rejected.toCompletableFuture().join());
        assertEquals(Status.SELECTED, run(p, ORIGIN).status());
        assertThrows(CompletionException.class, () -> run(fake(true, LIMITS, (x,z) -> { throw new IllegalStateException(); }), ORIGIN));
    }
}
