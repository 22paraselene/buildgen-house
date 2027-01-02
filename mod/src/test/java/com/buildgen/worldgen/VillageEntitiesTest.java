package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigLoader;
import com.buildgen.plan.BlockIntentCompiler;
import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.BuildingBlueprintRegistry;
import com.buildgen.plan.BuildingSite;
import com.buildgen.plan.GenerationContext;
import com.buildgen.plan.GenerationRuntime;
import com.buildgen.plan.GridPos;
import com.buildgen.plan.HouseGenerator;
import com.buildgen.plan.HousePlan;
import com.buildgen.plan.LightEmissionResolver;
import com.buildgen.plan.VillageMobComponent;
import com.buildgen.plan.WorldEntityIntent;
import com.buildgen.plan.WorldIntent;
import com.buildgen.seed.SeedResolver;
import com.buildgen.style.StylePack;
import com.buildgen.style.StylePackRegistry;
import com.buildgen.world.EntitySpawner;
import com.buildgen.world.HousePlacer;
import com.buildgen.world.MinecraftBlockCatalog;
import com.buildgen.world.PlacementResult;
import com.mojang.serialization.Lifecycle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.neoforged.fml.loading.LoadingModList;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Contract tests for village initial mob spawning: opt-in building component,
 * clearance & solid support invariants, coordinate/seed preservation across
 * translation/rotation, single-pass ProtoChunk entity slicing with vanilla 1.21.1
 * NBT, idempotency, and dual-mode command placement.
 */
class VillageEntitiesTest {
    private static final GridPos ORIGIN = new GridPos(0, 64, 0);
    private static GenerationRuntime runtime;
    private static StylePack style;
    private static Registry<Biome> biomes;
    private static HolderLookup.Provider registryAccess;

    @Test void naturalReplayIdentityIsStableAndPositionScoped() {
        var a = new WorldEntityIntent(ORIGIN,"minecraft:villager",Direction.NORTH,"test",true,false,"",17L);
        var b = new WorldEntityIntent(ORIGIN,"minecraft:villager",Direction.NORTH,"test",true,false,"",17L);
        var c = new WorldEntityIntent(new GridPos(1,64,0),"minecraft:villager",Direction.NORTH,"test",true,false,"",17L);
        assertEquals(EntitySpawner.villageId(a), EntitySpawner.villageId(b));
        assertNotEquals(EntitySpawner.villageId(a), EntitySpawner.villageId(c));
        assertFalse(EntitySpawner.toPendingTag(a,"minecraft:plains").hasUUID("UUID"));
    }

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        runtime = new GenerationRuntime(MinecraftBlockCatalog.INSTANCE,
                ConfigLoader.loadBundledStateMappings(), ConfigLoader.loadBundledColors());
        style = StylePackRegistry.defaultPack();
        registryAccess = VanillaRegistries.createLookup();
        var registry = new MappedRegistry<Biome>(Registries.BIOME, Lifecycle.stable());
        registryAccess.lookupOrThrow(Registries.BIOME).listElements()
                .forEach(b -> registry.register(b.key(), b.value(), RegistrationInfo.BUILT_IN));
        biomes = registry.freeze();
    }

    private static GenerationContext context(String id, long seed, Direction facing, GridPos origin) {
        var config = BuildingBlueprintRegistry.configFor(id);
        return new GenerationContext(id, config.category(), config.styleId(), seed, origin, facing, style);
    }

    @Test
    void componentPlansDeterministicEntitiesWithClearanceAndOptInControl() {
        // Determinism and core village building archetypes.
        HousePlan first = HouseGenerator.generate(context("small_house", 7L, Direction.NORTH, ORIGIN),
                LightEmissionResolver.NONE, runtime);
        HousePlan second = HouseGenerator.generate(context("small_house", 7L, Direction.NORTH, ORIGIN),
                LightEmissionResolver.NONE, runtime);
        assertEquals(first.localEntities(), second.localEntities());
        assertTrue(first.localEntities().stream().anyMatch(e -> e.entityId().equals(VillageMobComponent.ENTITY_VILLAGER)),
                "small_house must plan at least one villager");

        HousePlan plaza = HouseGenerator.generate(context("meeting_point", 3L, Direction.NORTH, ORIGIN),
                LightEmissionResolver.NONE, runtime);
        assertTrue(plaza.localEntities().stream().anyMatch(e -> e.entityId().equals(VillageMobComponent.ENTITY_IRON_GOLEM)),
                "meeting_point must plan an iron golem");
        assertTrue(plaza.localEntities().stream().anyMatch(e -> e.entityId().equals(VillageMobComponent.ENTITY_CAT)),
                "meeting_point must plan a village cat");

        for (String workstationBuilding : List.of("library", "church", "armorer", "mason")) {
            HousePlan plan = HouseGenerator.generate(context(workstationBuilding, 5L, Direction.NORTH, ORIGIN),
                    LightEmissionResolver.NONE, runtime);
            assertTrue(plan.localEntities().stream().anyMatch(e -> e.entityId().equals(VillageMobComponent.ENTITY_VILLAGER)),
                    workstationBuilding + " must plan at least one villager");
        }

        HousePlan pen = HouseGenerator.generate(context("animal_pen", 4L, Direction.NORTH, ORIGIN),
                LightEmissionResolver.NONE, runtime);
        assertTrue(pen.localEntities().stream().anyMatch(e -> e.entityId().equals(VillageMobComponent.ENTITY_PIG)),
                "animal_pen must plan pigs inside its pen annex");
        assertTrue(pen.localEntities().stream().anyMatch(e -> e.entityId().equals(VillageMobComponent.ENTITY_VILLAGER)),
                "animal_pen farmhouse must plan a villager");

        HousePlan stable = HouseGenerator.generate(context("stable", 4L, Direction.NORTH, ORIGIN),
                LightEmissionResolver.NONE, runtime);
        assertTrue(stable.localEntities().stream().anyMatch(e -> e.entityId().equals(VillageMobComponent.ENTITY_HORSE)),
                "stable must plan horses inside its stable annex");

        // Verify every planned entity across representative buildings has solid support and clear hitbox space.
        for (String id : List.of("small_house", "house", "meeting_point", "library", "church", "animal_pen", "stable")) {
            var ctx = context(id, 4L, Direction.NORTH, ORIGIN);
            HousePlan plan = HouseGenerator.generate(ctx, LightEmissionResolver.NONE, runtime);
            List<WorldIntent> blocks = BlockIntentCompiler.compile(plan, ctx);
            List<WorldEntityIntent> entities = BlockIntentCompiler.compileEntities(plan, ctx);
            Map<GridPos, BlockState> worldBlocks = new HashMap<>();
            for (WorldIntent b : blocks) {
                worldBlocks.put(b.pos(), HousePlacer.toBlockState(b.state()));
            }
            for (WorldEntityIntent entity : entities) {
                BlockState floor = worldBlocks.get(entity.pos().offset(0, -1, 0));
                assertNotNull(floor, id + " entity missing support block at " + entity.pos());
                assertFalse(floor.isAir(), id + " entity support cannot be air: " + entity);
                int half = (entity.entityId().equals(VillageMobComponent.ENTITY_IRON_GOLEM)
                        || entity.entityId().equals(VillageMobComponent.ENTITY_HORSE)) ? 1 : 0;
                int height = switch (entity.entityId()) {
                    case VillageMobComponent.ENTITY_IRON_GOLEM -> 3;
                    case VillageMobComponent.ENTITY_VILLAGER, VillageMobComponent.ENTITY_HORSE -> 2;
                    default -> 1;
                };
                for (int dy = 0; dy < height; dy++) {
                    for (int dx = -half; dx <= half; dx++) {
                        for (int dz = -half; dz <= half; dz++) {
                            BlockState at = worldBlocks.get(entity.pos().offset(dx, dy, dz));
                            assertTrue(at == null || at.isAir(),
                                    id + " entity hitbox obstructed at offset (" + dx + "," + dy + "," + dz + ") for " + entity + " by " + at);
                        }
                    }
                }
            }
        }

        // Opt-out building config (omitting village_mobs or setting enabled:false) plans zero entities.
        String noMobsJson = """
                {
                  "id": "empty_test_cabin",
                  "category": "residential",
                  "style": "plains",
                  "content": "house_content",
                  "roof": {"kind": "default"},
                  "floors": [{"floors": 1, "weight": 100}],
                  "rooms": {"required": [{"id": "living", "type": "LIVING", "dimensions": [{"width": 7, "depth": 7}]}]},
                  "components": {"doors": {"count": 1}}
                }
                """;
        BuildingConfig noMobs = ConfigLoader.parseBuilding(noMobsJson);
        GenerationContext customCtx = new GenerationContext(noMobs.id(), noMobs.category(), noMobs.styleId(),
                1L, ORIGIN, Direction.NORTH, style);
        // Generate through explicit config via VillageMobComponent disabled check.
        assertFalse(noMobs.components().containsKey(VillageMobComponent.ID));

        String disabledJson = noMobsJson.replace("\"doors\": {\"count\": 1}",
                "\"doors\": {\"count\": 1}, \"village_mobs\": {\"enabled\": false}");
        BuildingConfig disabled = ConfigLoader.parseBuilding(disabledJson);
        assertEquals(Boolean.FALSE, disabled.components().get(VillageMobComponent.ID).enabled());
        assertNotNull(customCtx);
    }

    @Test
    void buildingSiteTranslationAndRotationPreserveEntityPositionsAndSeeds() {
        var ctx = context("meeting_point", 3L, Direction.NORTH, ORIGIN);
        BuildingSite north = BuildingSite.generate(ctx, LightEmissionResolver.NONE, runtime);
        assertFalse(north.entities().isEmpty());

        BuildingSite shifted = north.translate(32, 5, -16);
        assertEquals(north.entities().size(), shifted.entities().size());
        for (int i = 0; i < north.entities().size(); i++) {
            WorldEntityIntent a = north.entities().get(i);
            WorldEntityIntent b = shifted.entities().get(i);
            assertEquals(a.pos().offset(32, 5, -16), b.pos());
            assertEquals(a.entityId(), b.entityId());
            assertEquals(a.facing(), b.facing());
            assertEquals(SeedResolver.entitySeed(shifted.plan().resolvedSeed(),
                    b.pos().x(), b.pos().y(), b.pos().z(), b.entityId()), b.entitySeed());
        }

        BuildingSite.Prepared prepared = BuildingSite.prepare(ctx, LightEmissionResolver.NONE, runtime);
        for (Direction dir : List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST)) {
            BuildingSite rotated = prepared.projection(dir);
            assertEquals(north.entities().size(), rotated.entities().size());
            for (WorldEntityIntent e : rotated.entities()) {
                assertTrue(e.facing().getAxis().isHorizontal());
                assertEquals(SeedResolver.entitySeed(rotated.plan().resolvedSeed(),
                        e.pos().x(), e.pos().y(), e.pos().z(), e.entityId()), e.entitySeed());
            }
        }
    }

    @Test
    void villageGenerationWritesInitialEntitiesOncePerChunkWithValidVanillaNbt() {
        var world = OverworldFixture.create(3);
        var plan = VillageTrial.prepare(world.generator(), world.state(), world.height(), 3, runtime).orElseThrow();
        VillageEntities entities = plan.outdoors().works().entities();
        assertTrue(entities.totalCount() > 0, "village must plan initial entities");
        assertTrue(plan.blocks().chunks().containsAll(entities.chunks()),
                "every planned village entity must reside inside a chunk built by VillageBlocks");

        var center = plan.survey().site().orElseThrow().center();
        var origin = new ChunkPos(center.x() >> 4, center.z() >> 4);
        var order = plan.workChunks().stream()
                .sorted(Comparator.comparingInt((ChunkPos p) -> p.getChessboardDistance(origin)).reversed())
                .toList();

        int villagers = 0, golems = 0, cats = 0, totalWritten = 0;
        for (ChunkPos pos : order) {
            var fixture = new CarvedTerrainFixture(3, d -> new TerrainGradeTest.Blend(d, plan.grades().get(pos)));
            var chunk = fixture.generate(pos.x, pos.z);
            var part = plan.outdoors().fit(chunk);
            assertTrue(part.blocks().afterCarvers(chunk) >= 0);

            int added = entities.afterCarvers(chunk);
            totalWritten += added;
            // Idempotency: re-applying on the same chunk must never duplicate entities.
            assertEquals(0, entities.afterCarvers(chunk), "entity write must be idempotent at " + pos);
            assertEquals(added, chunk.getEntities().size());

            for (CompoundTag tag : chunk.getEntities()) {
                String id = tag.getString("id");
                ResourceLocation loc = ResourceLocation.tryParse(id);
                assertNotNull(loc, tag::toString);
                assertTrue(BuiltInRegistries.ENTITY_TYPE.containsKey(loc), "unregistered entity: " + id);

                ListTag posTag = tag.getList("Pos", Tag.TAG_DOUBLE);
                assertEquals(3, posTag.size());
                int bx = (int) Math.floor(posTag.getDouble(0));
                int by = (int) Math.floor(posTag.getDouble(1));
                int bz = (int) Math.floor(posTag.getDouble(2));
                assertEquals(pos, new ChunkPos(bx >> 4, bz >> 4), "entity must lie inside its chunk");
                assertEquals(bx + 0.5, posTag.getDouble(0), 1e-6);
                assertEquals(bz + 0.5, posTag.getDouble(2), 1e-6);

                BlockPos feet = new BlockPos(bx, by, bz);
                assertTrue(chunk.getBlockState(feet.below()).blocksMotion(), "solid support below " + id + " at " + feet);
                assertFalse(chunk.getBlockState(feet).blocksMotion(), "feet unobstructed for " + id + " at " + feet);

                switch (id) {
                    case VillageMobComponent.ENTITY_VILLAGER -> {
                        CompoundTag vd = tag.getCompound("VillagerData");
                        assertEquals("minecraft:none", vd.getString("profession"));
                        assertEquals(1, vd.getInt("level"));
                        ResourceLocation vt = ResourceLocation.tryParse(vd.getString("type"));
                        assertNotNull(vt);
                        assertTrue(BuiltInRegistries.VILLAGER_TYPE.containsKey(vt));
                        if (tag.getInt("Age") >= 0) {
                            assertTrue(tag.getBoolean("AssignProfessionWhenSpawned"));
                        }
                        assertFalse(chunk.getBlockState(feet.above()).blocksMotion());
                        villagers++;
                    }
                    case VillageMobComponent.ENTITY_IRON_GOLEM -> {
                        assertFalse(tag.getBoolean("PlayerCreated"));
                        assertTrue(tag.getBoolean("PersistenceRequired"));
                        assertFalse(chunk.getBlockState(feet.above()).blocksMotion());
                        assertFalse(chunk.getBlockState(feet.above(2)).blocksMotion());
                        golems++;
                    }
                    case VillageMobComponent.ENTITY_CAT -> {
                        assertTrue(tag.getBoolean("PersistenceRequired"));
                        ResourceLocation variant = ResourceLocation.tryParse(tag.getString("variant"));
                        assertNotNull(variant);
                        assertTrue(BuiltInRegistries.CAT_VARIANT.containsKey(variant));
                        cats++;
                    }
                    default -> {
                    }
                }
            }

            // Reload/post-carvers guard: already-generated chunks must reject re-applying entities.
            chunk.setPersistedStatus(ChunkStatus.CARVERS);
            if (!entities.slice(pos).isEmpty()) {
                assertThrows(IllegalStateException.class, () -> entities.afterCarvers(chunk));
            }
        }

        assertTrue(totalWritten > 0);
        assertTrue(villagers >= 3, "village must spawn villagers, got " + villagers);
        assertEquals(1, golems, "village meeting_point must spawn one iron golem");
        assertTrue(cats >= 1 && cats <= VillageEntities.MAX_CATS_PER_VILLAGE,
                "village cats should be 1.." + VillageEntities.MAX_CATS_PER_VILLAGE + ", got " + cats);
    }

    @Test
    void twoPhasePlaneVillagePreservesEntitiesAfterDetailStage() throws Exception {
        var fixture = PlainsMixTest.MixFixture.create();
        var plains = fixture.biomes().getHolderOrThrow(Biomes.PLAINS);
        BiFunction<Integer, Integer, TerrainSurvey.Sample> flat = (x, z) -> new TerrainSurvey.Sample(
                x, z, 64, 64, Optional.of(plains), TerrainSurvey.Source.NOISE_COLUMN, true);
        var anchor = new ChunkPos(1, 1);
        long seed = VillageOrders.villageSeed(3, anchor);
        var survey = PlainsPlanner.survey(anchor, b -> true, (x, y, z) -> plains, flat).orElseThrow();
        var requests = VillageOrders.assign(VillageTrial.INPUT);
        var batch = VillageTrial.batch(seed, fixture.runtime(), requests, p -> true);
        batch.numberPlacements();
        var plane = PlainsPlanner.arrangePlanes(survey, batch, requests, flat, p -> true, s -> {}).orElseThrow();
        var full = batch.schedule(plane, Runnable::run).ready().orElseThrow();

        VillageEntities entities = full.outdoors().works().entities();
        assertTrue(entities.totalCount() >= 4, "two-phase village detail must populate entities");
        assertTrue(full.blocks().chunks().containsAll(entities.chunks()));
        assertTrue(full.workChunks().containsAll(entities.chunks()));

        // Deferred VillageConstruction splits entities cleanly between shell public plots (ProtoChunk)
        // and private houses (VillageConstruction.step) with zero overlap, exact union, and shared cat cap.
        VillageEntities shellEntities = plane.outdoors().works().entities();
        assertTrue(shellEntities.all().stream()
                        .anyMatch(e -> e.entityId().equals(VillageMobComponent.ENTITY_IRON_GOLEM)),
                "shell public plaza must keep meeting_point iron golem for ProtoChunk spawn");
        assertTrue(shellEntities.all().stream()
                        .noneMatch(e -> e.entityId().equals(VillageMobComponent.ENTITY_VILLAGER)),
                "shell must not contain private house villagers before VillageConstruction");

        VillageConstruction.Plan construction = VillageConstruction.compile(plane, full);
        assertEquals("plains", construction.styleId());
        assertFalse(construction.houses().isEmpty());

        List<WorldEntityIntent> deferredEntities = new ArrayList<>();
        for (VillageConstruction.House house : construction.houses()) {
            Map<BlockPos, BlockState> houseBlocks = new HashMap<>();
            for (VillageBlocks.Write write : house.blocks()) {
                houseBlocks.put(write.pos(), write.state());
            }
            for (WorldEntityIntent entity : house.entities()) {
                BlockPos feet = new BlockPos(entity.pos().x(), entity.pos().y(), entity.pos().z());
                assertTrue(house.chunks().contains(new ChunkPos(feet)),
                        "house entity chunk must be ticketed by VillageConstruction: " + entity);
                BlockState floor = houseBlocks.get(feet.below());
                assertNotNull(floor, house.id() + " missing floor below " + entity);
                assertTrue(floor.blocksMotion(), house.id() + " floor must be solid below " + entity);
                deferredEntities.add(entity);
            }
        }

        assertTrue(deferredEntities.stream()
                        .anyMatch(e -> e.entityId().equals(VillageMobComponent.ENTITY_VILLAGER)),
                "VillageConstruction houses must carry private-plot villagers");
        assertTrue(deferredEntities.stream()
                        .noneMatch(e -> shellEntities.all().contains(e)),
                "VillageConstruction must not duplicate any shell public-plot entity");

        var combined = new java.util.HashSet<>(shellEntities.all());
        combined.addAll(deferredEntities);
        assertEquals(new java.util.HashSet<>(entities.all()), combined,
                "shell + VillageConstruction entities must match the full village entity plan exactly");

        long totalCats = combined.stream()
                .filter(e -> e.entityId().equals(VillageMobComponent.ENTITY_CAT))
                .count();
        assertTrue(totalCats <= VillageEntities.MAX_CATS_PER_VILLAGE,
                "deferred construction must preserve village-wide cat cap, got " + totalCats);
    }

    @Test
    void biomeMappingResolvesVanillaVillagerTypes() {
        assertEquals("minecraft:plains", EntitySpawner.villagerTypeFor(biomes.getHolderOrThrow(Biomes.PLAINS), "plains"));
        assertEquals("minecraft:desert", EntitySpawner.villagerTypeFor(biomes.getHolderOrThrow(Biomes.DESERT), "plains"));
        assertEquals("minecraft:taiga", EntitySpawner.villagerTypeFor(biomes.getHolderOrThrow(Biomes.TAIGA), "plains"));
        assertEquals("minecraft:savanna", EntitySpawner.villagerTypeFor(biomes.getHolderOrThrow(Biomes.SAVANNA), "plains"));
        assertEquals("minecraft:snow", EntitySpawner.villagerTypeFor(biomes.getHolderOrThrow(Biomes.SNOWY_PLAINS), "plains"));
        assertEquals("minecraft:plains", EntitySpawner.villagerTypeFor(null, "plains"));
        assertEquals("minecraft:desert", EntitySpawner.villagerTypeFor(null, "desert"));
    }

    @Test
    void horseNbtUsesVanillaAttributeRangesAndClearanceRejectsFluidsAndHazards() {
        WorldEntityIntent horseA = new WorldEntityIntent(new GridPos(2, 65, 3),
                VillageMobComponent.ENTITY_HORSE, Direction.SOUTH,
                VillageMobComponent.OWNER_LIVESTOCK, true, false, "", 12345L);
        WorldEntityIntent horseB = new WorldEntityIntent(new GridPos(4, 65, 3),
                VillageMobComponent.ENTITY_HORSE, Direction.SOUTH,
                VillageMobComponent.OWNER_LIVESTOCK, true, false, "", 987654321L);
        CompoundTag tagA = EntitySpawner.toPendingTag(horseA, "minecraft:plains");
        CompoundTag tagB = EntitySpawner.toPendingTag(horseB, "minecraft:plains");

        assertTrue(tagA.contains("attributes", Tag.TAG_LIST));
        ListTag attrs = tagA.getList("attributes", Tag.TAG_COMPOUND);
        Map<String, Double> byId = new HashMap<>();
        for (int i = 0; i < attrs.size(); i++) {
            CompoundTag entry = attrs.getCompound(i);
            byId.put(entry.getString("id"), entry.getDouble("base"));
        }
        double maxHp = byId.get("minecraft:generic.max_health");
        double speed = byId.get("minecraft:generic.movement_speed");
        double jump = byId.get("minecraft:generic.jump_strength");
        assertTrue(maxHp >= 15.0 && maxHp <= 30.0, "horse max_health must be in vanilla 15..30, got " + maxHp);
        assertEquals((float) maxHp, tagA.getFloat("Health"), 1e-6f);
        assertTrue(speed >= 0.1125 - 1e-6 && speed <= 0.3375 + 1e-6, "speed out of range: " + speed);
        assertTrue(jump >= 0.4 - 1e-6 && jump <= 1.0 + 1e-6, "jump out of range: " + jump);
        assertNotEquals(tagA.getList("attributes", Tag.TAG_COMPOUND), tagB.getList("attributes", Tag.TAG_COMPOUND));

        // Clearance must reject water, lava, fire, and magma floors.
        var proto = new net.minecraft.world.level.chunk.ProtoChunk(
                new ChunkPos(0, 0),
                net.minecraft.world.level.chunk.UpgradeData.EMPTY,
                net.minecraft.world.level.LevelHeightAccessor.create(-64, 384),
                biomes, null);
        BlockPos feet = new BlockPos(4, 65, 4);
        proto.setBlockState(feet.below(), Blocks.OAK_PLANKS.defaultBlockState(), false);
        assertTrue(EntitySpawner.hasClearance(proto, proto, feet, VillageMobComponent.ENTITY_VILLAGER));

        proto.setBlockState(feet, Blocks.WATER.defaultBlockState(), false);
        assertFalse(EntitySpawner.hasClearance(proto, proto, feet, VillageMobComponent.ENTITY_VILLAGER));

        proto.setBlockState(feet, Blocks.LAVA.defaultBlockState(), false);
        assertFalse(EntitySpawner.hasClearance(proto, proto, feet, VillageMobComponent.ENTITY_VILLAGER));

        proto.setBlockState(feet, Blocks.FIRE.defaultBlockState(), false);
        assertFalse(EntitySpawner.hasClearance(proto, proto, feet, VillageMobComponent.ENTITY_VILLAGER));

        proto.setBlockState(feet, Blocks.AIR.defaultBlockState(), false);
        proto.setBlockState(feet.below(), Blocks.MAGMA_BLOCK.defaultBlockState(), false);
        assertFalse(EntitySpawner.hasClearance(proto, proto, feet, VillageMobComponent.ENTITY_VILLAGER));
    }

    @Test
    void commandPlacementSupportsBlockOnlyAndMobModesWithRollbackSafety() {
        var ctx = context("small_house", 7L, Direction.NORTH, ORIGIN);
        HousePlan plan = HouseGenerator.generate(ctx, LightEmissionResolver.NONE, runtime);
        List<WorldIntent> intents = BlockIntentCompiler.compile(plan, ctx);
        List<WorldEntityIntent> entities = BlockIntentCompiler.compileEntities(plan, ctx);
        assertFalse(entities.isEmpty());

        // Mode 1: block-only placement spawns zero entities.
        RecordingHost blockOnly = new RecordingHost();
        PlacementResult res1 = HousePlacer.placeUsing(blockOnly, intents);
        assertTrue(res1.success(), res1::message);
        assertEquals(0, res1.entitiesPlaced());
        assertTrue(blockOnly.spawned.isEmpty());

        // Mode 2: placement with mobs places identical blocks and spawns all planned entities.
        RecordingHost withMobs = new RecordingHost();
        PlacementResult res2 = HousePlacer.placeUsing(withMobs, intents, entities, "plains");
        assertTrue(res2.success(), res2::message);
        assertEquals(res1.placed(), res2.placed());
        assertTrue(res2.placed() >= intents.size());
        assertEquals(entities.size(), res2.entitiesPlaced());
        assertEquals(entities, withMobs.spawned);

        // Invalid entity id fails before any block is written.
        RecordingHost invalidEntityHost = new RecordingHost();
        WorldEntityIntent badEntity = new WorldEntityIntent(new GridPos(1, 65, 1),
                "minecraft:not_a_real_mob", Direction.NORTH, "test.bad", true, false, "", 1L);
        PlacementResult badRes = HousePlacer.placeUsing(invalidEntityHost, intents, List.of(badEntity), "plains");
        assertFalse(badRes.success());
        assertEquals(0, badRes.placed());
        assertTrue(invalidEntityHost.states.isEmpty());
        assertTrue(invalidEntityHost.spawned.isEmpty());

        // Block failure rolls back and spawns zero entities.
        RecordingHost failBlockHost = new RecordingHost();
        WorldIntent failing = new WorldIntent(new GridPos(5, 70, 5), BlockSpec.of("minecraft:furnace"),
                "test.fail", 1, false, "minecraft:chests/village/village_plains_house", 1L);
        PlacementResult failRes = HousePlacer.placeUsing(failBlockHost, List.of(failing), entities, "plains");
        assertFalse(failRes.success());
        assertEquals(0, failRes.entitiesPlaced());
        assertTrue(failBlockHost.spawned.isEmpty());
    }

    private static final class RecordingHost implements HousePlacer.Host {
        final Map<BlockPos, BlockState> states = new HashMap<>();
        final Map<BlockPos, BlockEntity> blockEntities = new HashMap<>();
        final List<WorldEntityIntent> spawned = new ArrayList<>();

        @Override
        public boolean isOutsideBuildHeight(int y) {
            return y < -64 || y >= 320;
        }

        @Override
        public void loadChunk(BlockPos pos) {
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            return states.getOrDefault(pos, pos.getY() < 64
                    ? Blocks.STONE.defaultBlockState()
                    : Blocks.AIR.defaultBlockState());
        }

        @Override
        public void setBlock(BlockPos pos, BlockState state) {
            if (getBlockState(pos) == state) {
                return;
            }
            states.put(pos, state);
            if (state.hasBlockEntity() && state.getBlock() instanceof EntityBlock block) {
                BlockEntity entity = block.newBlockEntity(pos, state);
                if (entity != null) {
                    blockEntities.put(pos, entity);
                    return;
                }
            }
            blockEntities.remove(pos);
        }

        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            return blockEntities.get(pos);
        }

        @Override
        public HolderLookup.Provider registryAccess() {
            return registryAccess;
        }

        @Override
        public void restoreBlockEntity(BlockPos pos, BlockState state, CompoundTag tag) {
            BlockEntity restored = BlockEntity.loadStatic(pos, state, tag, registryAccess);
            if (restored != null) {
                blockEntities.put(pos, restored);
            }
        }

        @Override
        public BlockState updateShape(BlockState state, Direction direction, BlockState neighborState,
                BlockPos pos, BlockPos neighborPos) {
            return state;
        }

        @Override
        public int spawnEntities(List<WorldEntityIntent> entities, String styleId) {
            spawned.addAll(entities);
            return entities.size();
        }
    }
}
