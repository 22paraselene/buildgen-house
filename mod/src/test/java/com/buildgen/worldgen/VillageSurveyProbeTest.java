package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.Optional;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkPyramid;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadType;
import net.minecraft.world.level.levelgen.structure.structures.IglooStructure;
import net.neoforged.neoforge.attachment.AttachmentInternals;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class VillageSurveyProbeTest {
    @BeforeAll
    static void registerInOfflineFixture() {
        OverworldFixture.create(42);
        Registry.register(NeoForgeRegistries.ATTACHMENT_TYPES, ResourceLocation.fromNamespaceAndPath("buildgen", "carved_terrain_v1"),
                VillageSurveyProbe.SNAPSHOT);
    }

    @Test
    void vanillaDependenciesCoverExactlyTheRequiredSnapshots() {
        var generation = ChunkPyramid.GENERATION_PYRAMID;
        var features = generation.getStepTo(ChunkStatus.FEATURES);
        assertTrue(features.directDependencies().getRadiusOf(ChunkStatus.CARVERS) >= 1);
        var light = generation.getStepTo(ChunkStatus.LIGHT);
        assertTrue(light.getAccumulatedRadiusOf(ChunkStatus.CARVERS) >= 2);
        assertNotSame(light, ChunkPyramid.LOADING_PYRAMID.getStepTo(ChunkStatus.LIGHT));
        for (int z = -5; z <= 5; z++) {
            for (int x = -5; x <= 5; x++) {
                int owners = 0;
                for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
                    if (VillageSurveyProbe.ownsWindow(new ChunkPos(x + dx, z + dz))) owners++;
                }
                assertEquals(1, owners);
            }
        }
    }

    @Test
    void attachmentIsFrozenAndSurvivesSerializationAndPromotion() {
        var fixture = new CarvedTerrainFixture(42);
        var chunk = fixture.generate(0, 0);
        var type = VillageSurveyProbe.SNAPSHOT;
        assertNull(chunk.getExistingDataOrNull(type));
        chunk.setUnsaved(false);
        VillageSurveyProbe.capture(chunk);
        var original = chunk.getExistingDataOrNull(type);
        assertNotNull(original);
        assertTrue(chunk.isUnsaved());
        chunk.setBlockState(new net.minecraft.core.BlockPos(8, original.surfaceY() + 5, 8), Blocks.STONE.defaultBlockState(), false);
        VillageSurveyProbe.capture(chunk);
        assertSame(original, chunk.getExistingDataOrNull(type));
        var saved = chunk.writeAttachmentsToNBT(OverworldFixture.VANILLA);
        assertNotNull(saved);
        var restored = fixture.generate(0, 0);
        restored.setPersistedStatus(ChunkStatus.CARVERS);
        VillageSurveyProbe.capture(restored);
        assertNull(restored.getExistingDataOrNull(type));
        restored.readAttachmentsFromNBT(OverworldFixture.VANILLA, saved);
        assertEquals(original, restored.getExistingDataOrNull(type));
        var promoted = fixture.generate(0, 0);
        AttachmentInternals.copyChunkAttachmentsOnPromotion(OverworldFixture.VANILLA,
                restored.getAttachmentHolder(), promoted.getAttachmentHolder());
        assertEquals(original, promoted.getExistingDataOrNull(type));
    }

    @Test
    void cacheReadMatchesOfflineDecisionAndMissingNeverFallsBack() {
        var fixture = new CarvedTerrainFixture(42);
        var chunks = new HashMap<Long, ChunkAccess>();
        var offline = new VillageSurveyRegion(-2, -2, 5, 5);
        for (int z = 2; z >= -2; z--) for (int x = 2; x >= -2; x--) {
            var chunk = fixture.generate(x, z);
            VillageSurveyProbe.capture(chunk);
            var captured = chunk.getExistingDataOrNull(VillageSurveyProbe.SNAPSHOT);
            offline.accept(captured);
            chunk.setPersistedStatus(ChunkStatus.CARVERS);
            chunks.put(chunk.getPos().toLong(), chunk);
        }
        var reads = new AtomicInteger();
        StaticCache2D<GenerationChunkHolder> cache = StaticCache2D.create(0, 0, 2, (x, z) ->
                new GenerationChunkHolder(new ChunkPos(x, z)) {
                    @Override public int getTicketLevel() { throw new AssertionError("No tickets"); }
                    @Override public int getQueueLevel() { throw new AssertionError("No scheduling"); }
                    @Override public ChunkAccess getChunkIfPresentUnchecked(ChunkStatus status) {
                        assertSame(ChunkStatus.CARVERS, status);
                        reads.incrementAndGet();
                        return chunks.get(ChunkPos.asLong(x, z));
                    }
                });
        var result = VillageSurveyProbe.evaluate(new ChunkPos(0, 0), 42, cache, s -> true);
        assertEquals(25, reads.get());
        assertEquals(0, result.missing());
        assertEquals(offline.select(42, 1, 1, s -> true), result.site());
        chunks.remove(ChunkPos.asLong(2, 2));
        var old = chunks.get(ChunkPos.asLong(1, 1));
        old.removeData(VillageSurveyProbe.SNAPSHOT);
        var incomplete = VillageSurveyProbe.evaluate(new ChunkPos(0, 0), 42, cache, s -> fail("No partial decision"));
        assertEquals(2, incomplete.missing());
        assertNull(old.getExistingDataOrNull(VillageSurveyProbe.SNAPSHOT));
        assertTrue(incomplete.site().isEmpty());
    }

    @Test
    void centerFilterRespectsBiomeAndNegativeSpreadBoundaries() {
        var biomes = OverworldFixture.VANILLA.lookupOrThrow(Registries.BIOME);
        var allowed = biomes.getOrThrow(Biomes.PLAINS);
        var spread = new RandomSpreadStructurePlacement(12, 4, RandomSpreadType.LINEAR, 1);
        var set = new StructureSet(Holder.direct(new IglooStructure(new Structure.StructureSettings(HolderSet.direct(allowed)))), spread);
        for (int cx = -14; cx < 14; cx++) {
            var sample = new TerrainSurvey.Sample(cx * 16 + 8, 8, 74, 74, Optional.of(allowed), TerrainSurvey.Source.AFTER_CARVERS, true);
            assertEquals(Math.floorMod(cx, 12) < 8, VillageSurveyProbe.eligible(sample, set, spread));
        }
        var ocean = new TerrainSurvey.Sample(8, 8, 70, 70, Optional.of(biomes.getOrThrow(Biomes.OCEAN)), TerrainSurvey.Source.AFTER_CARVERS, true);
        assertFalse(VillageSurveyProbe.eligible(ocean, set, spread));
    }
}
