package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.ConfigLoader;
import com.buildgen.plan.BlockIntent;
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
import com.buildgen.plan.PlanValidationException;
import com.buildgen.plan.WorldIntent;
import com.buildgen.seed.SeedResolver;
import com.buildgen.style.StylePack;
import com.buildgen.style.StylePackRegistry;
import com.buildgen.world.ContainerLoot;
import com.buildgen.world.HousePlacer;
import com.buildgen.world.MinecraftBlockCatalog;
import com.mojang.serialization.Lifecycle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.fml.loading.LoadingModList;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Container loot contract for the plains style: mapped furniture containers carry
 * the configured table and a stable per-position seed through planning, command
 * placement and village generation; unmapped or non-container cells stay empty.
 */
class LootContainerTest {
    private static final GridPos ORIGIN = new GridPos(0, 64, 0);
    private static GenerationRuntime runtime;
    private static StylePack style;
    private static Registry<net.minecraft.world.level.biome.Biome> biomes;
    private static net.minecraft.core.HolderLookup.Provider registryAccess;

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
        var registry = new MappedRegistry<net.minecraft.world.level.biome.Biome>(
                Registries.BIOME, Lifecycle.stable());
        registryAccess.lookupOrThrow(Registries.BIOME).listElements()
                .forEach(b -> registry.register(b.key(), b.value(), RegistrationInfo.BUILT_IN));
        biomes = registry.freeze();
    }

    private static GenerationContext context(String id, long seed, Direction facing, GridPos origin) {
        var config = BuildingBlueprintRegistry.configFor(id);
        return new GenerationContext(id, config.category(), config.styleId(), seed, origin, facing, style);
    }

    private static HousePlan plan(String id, long seed) {
        return HouseGenerator.generate(context(id, seed, Direction.NORTH, ORIGIN),
                LightEmissionResolver.NONE, runtime);
    }

    private static String templateId(String owner) {
        return owner.startsWith("component.") ? owner.substring("component.".length()) : "";
    }

    private static boolean container(BlockSpec state) {
        return ContainerLoot.isRandomizableContainer(state);
    }

    /** Every cell follows the mapping: mapped containers get that table, all other cells stay empty. */
    private static void assertLootInvariants(HousePlan plan) {
        Map<String, String> mapping = style.lootTables();
        for (BlockIntent intent : plan.localIntents()) {
            boolean isContainer = container(intent.state());
            String expected = isContainer ? mapping.getOrDefault(templateId(intent.owner()), "") : "";
            assertEquals(expected, intent.lootTable(), () -> "unexpected loot for " + intent);
        }
    }

    @Test
    void generatedPlansRecordCurrentGeneratorVersion() {
        assertEquals(HouseGenerator.GENERATOR_VERSION, plan("house", 0).generatorVersion());
    }

    @Test
    void houseStorageRoomsPlaceMappedStorageChestsWithLoot() {
        long chosenSeed = -1;
        HousePlan chosen = null;
        boolean twoStoreyWithBothFloors = false;
        for (long seed = 0; seed < 96; seed++) {
            HousePlan candidate = plan("house", seed);
            assertLootInvariants(candidate);
            var chests = candidate.localIntents().stream()
                    .filter(i -> i.owner().equals("component.storage_chest")).toList();
            if (chests.isEmpty()) {
                continue;
            }
            for (BlockIntent chest : chests) {
                assertTrue(container(chest.state()),
                        "storage_chest must resolve to a randomizable container: " + chest);
                assertEquals(style.lootTables().get("storage_chest"), chest.lootTable(), chest::toString);
            }
            var heights = new HashSet<Integer>();
            for (BlockIntent chest : chests) {
                heights.add(chest.pos().y());
            }
            if (candidate.floors() >= 2 && heights.size() >= 2) {
                twoStoreyWithBothFloors = true;
            }
            if (chosen == null) {
                chosenSeed = seed;
                chosen = candidate;
            }
        }
        System.out.printf("LOOT house seeds: first=%d chests=%d bothFloors=%s%n", chosenSeed,
                chosen == null ? 0 : chosen.localIntents().stream()
                        .filter(i -> i.owner().equals("component.storage_chest")).count(),
                twoStoreyWithBothFloors);
        assertTrue(chosen != null, "house storage rooms must place storage_chest on some seed");
        assertTrue(twoStoreyWithBothFloors,
                "a two-storey house must exercise storage chests on different floors");
    }

    @Test
    void unmappedContainerFurnitureStaysEmptyWhileMappedContainersCarryTables() {
        boolean sawMappedContainer = false;
        boolean sawMappedNonContainer = false;
        boolean sawUnmappedContainer = false;
        boolean sawDoubleChest = false;
        for (String id : List.of("house", "library", "blacksmith")) {
            for (long seed = 0; seed < 12; seed++) {
                HousePlan plan;
                GenerationContext context = context(id, seed, Direction.NORTH, ORIGIN);
                try {
                    plan = plan(id, seed);
                } catch (PlanValidationException failure) {
                    continue;
                }
                assertLootInvariants(plan);
                List<WorldIntent> world = BlockIntentCompiler.compile(plan, context);
                Map<GridPos, WorldIntent> byPos = new HashMap<>();
                for (WorldIntent intent : world) byPos.put(intent.pos(), intent);
                for (WorldIntent intent : world) {
                    boolean isContainer = container(intent.state());
                    String mapped = style.lootTables().get(templateId(intent.owner()));
                    if (intent.hasLootTable()) {
                        assertTrue(isContainer && mapped != null, intent::toString);
                        sawMappedContainer = true;
                        assertEquals(mapped, intent.lootTable(), intent::toString);
                        assertEquals(SeedResolver.lootSeed(plan.resolvedSeed(), intent.pos().x(),
                                intent.pos().y(), intent.pos().z()), intent.lootSeed(), intent::toString);
                        if ("component.storage_cabinet".equals(intent.owner())) {
                            int x = intent.pos().x();
                            int y = intent.pos().y();
                            int z = intent.pos().z();
                            for (var step : List.of(new int[]{1, 0}, new int[]{-1, 0},
                                    new int[]{0, 1}, new int[]{0, -1})) {
                                WorldIntent other = byPos.get(new GridPos(x + step[0], y, z + step[1]));
                                if (other != null && other.owner().equals(intent.owner())
                                        && container(other.state()) && other.hasLootTable()) {
                                    sawDoubleChest = true;
                                    assertNotEquals(intent.lootSeed(), other.lootSeed(),
                                            "adjacent double-chest halves need their own seeds");
                                }
                            }
                        }
                    } else if (!isContainer && mapped != null) {
                        sawMappedNonContainer = true;
                        assertEquals("", intent.lootTable(), intent::toString);
                    } else if (isContainer && mapped == null) {
                        sawUnmappedContainer = true;
                        assertEquals("", intent.lootTable(), () -> "unmapped container must stay empty: " + intent);
                    }
                }
            }
        }
        System.out.printf("LOOT coverage mappedContainer=%s mappedNonContainer=%s unmappedContainer=%s doubleChest=%s%n",
                sawMappedContainer, sawMappedNonContainer, sawUnmappedContainer, sawDoubleChest);
        assertTrue(sawMappedContainer, "mapped furniture containers must carry their table");
        assertTrue(sawMappedNonContainer, "mapped furniture non-container blocks must exist and stay empty");
        assertTrue(sawUnmappedContainer, "an unmapped container template must be exercised and stay empty");
        assertTrue(sawDoubleChest, "adjacent mapped double-chest halves must each get a seed");
    }

    @Test
    void sameSeedProducesIdenticalLootIntentsAndSeeds() {
        long seed = 0;
        HousePlan probe = null;
        for (long candidate = 0; candidate < 96; candidate++) {
            HousePlan plan = plan("house", candidate);
            if (plan.localIntents().stream().anyMatch(i -> i.owner().equals("component.storage_chest")
                    && i.hasLootTable())) {
                seed = candidate;
                probe = plan;
                break;
            }
        }
        assertNotNull(probe);
        var context = context("house", seed, Direction.NORTH, ORIGIN);
        List<WorldIntent> first = BlockIntentCompiler.compile(probe, context);
        List<WorldIntent> second = BlockIntentCompiler.compile(plan("house", seed), context);
        assertEquals(first, second, "same seed must reproduce identical world intents, tables and seeds");
        long expectedSeed = probe.resolvedSeed();
        boolean sawLoot = false;
        for (WorldIntent intent : first) {
            if (!intent.hasLootTable()) {
                assertEquals(0L, intent.lootSeed(), intent::toString);
                continue;
            }
            sawLoot = true;
            assertEquals(SeedResolver.lootSeed(expectedSeed, intent.pos().x(), intent.pos().y(), intent.pos().z()),
                    intent.lootSeed(), intent::toString);
        }
        assertTrue(sawLoot, "the deterministic sample must contain loot containers");
        assertNotEquals(SeedResolver.lootSeed(expectedSeed, 1, 65, 1),
                SeedResolver.lootSeed(expectedSeed, 2, 65, 1), "adjacent positions get different seeds");
    }

    @Test
    void commandPlacementWritesTablesAndSeedsToBlockEntities() {
        long seed = 0;
        HousePlan probe = null;
        for (long candidate = 0; candidate < 96; candidate++) {
            HousePlan plan = plan("house", candidate);
            if (plan.localIntents().stream().anyMatch(i -> i.owner().equals("component.storage_chest")
                    && i.hasLootTable())) {
                seed = candidate;
                probe = plan;
                break;
            }
        }
        assertNotNull(probe);
        var context = context("house", seed, Direction.NORTH, ORIGIN);
        List<WorldIntent> intents = BlockIntentCompiler.compile(probe, context);
        FakeHost world = new FakeHost();
        var result = HousePlacer.placeUsing(world, intents);
        assertTrue(result.success(), result::message);
        assertEquals(intents.size(), result.placed());
        int looted = 0;
        for (WorldIntent intent : intents) {
            if (!intent.hasLootTable()) continue;
            BlockPos pos = new BlockPos(intent.pos().x(), intent.pos().y(), intent.pos().z());
            WorldIntent placed = new WorldIntent(intent.pos(), intent.state(), intent.owner(), intent.priority(),
                    intent.onlyIfReplaceable(), intent.lootTable(), intent.lootSeed());
            assertTrue(world.getBlockState(pos).equals(HousePlacer.toBlockState(intent.state())), placed::toString);
            BlockEntity entity = world.getBlockEntity(pos);
            assertInstanceOf(RandomizableContainerBlockEntity.class, entity, placed::toString);
            RandomizableContainerBlockEntity container = (RandomizableContainerBlockEntity) entity;
            assertNotNull(container.getLootTable(), placed::toString);
            assertEquals(intent.lootTable(), container.getLootTable().location().toString(), placed::toString);
            long expected = SeedResolver.lootSeed(seed, intent.pos().x(), intent.pos().y(), intent.pos().z());
            assertEquals(expected, intent.lootSeed(), placed::toString);
            assertEquals(expected, container.getLootTableSeed(), placed::toString);
            looted++;
        }
        assertTrue(looted > 0, "command placement must exercise at least one loot container");

        var plain = new WorldIntent(new GridPos(101, 70, 101), BlockSpec.of("minecraft:barrel"), "test.unmapped", 0);
        FakeHost separate = new FakeHost();
        var plainResult = HousePlacer.placeUsing(separate, List.of(plain));
        assertTrue(plainResult.success(), plainResult::message);
        BlockEntity empty = separate.getBlockEntity(new BlockPos(101, 70, 101));
        assertInstanceOf(BarrelBlockEntity.class, empty);
        assertNull(((BarrelBlockEntity) empty).getLootTable(), "an unmapped container must stay without a table");
        assertEquals(0L, ((BarrelBlockEntity) empty).getLootTableSeed());
    }

    @Test
    void commandRollbackRestoresExistingContainerContents() {
        long seed = 7;
        BlockPos existingPos = new BlockPos(50, 70, 50);
        BlockPos failedPos = new BlockPos(51, 70, 50);
        FakeHost world = new FakeHost();
        world.setBlock(existingPos, Blocks.CHEST.defaultBlockState());
        BlockEntity original = world.getBlockEntity(existingPos);
        assertInstanceOf(ChestBlockEntity.class, original);
        ChestBlockEntity chest = (ChestBlockEntity) original;
        chest.setItem(0, new ItemStack(Items.DIAMOND, 7));
        chest.setItem(5, new ItemStack(Items.APPLE, 3));

        var overwrite = new WorldIntent(new GridPos(50, 70, 50), BlockSpec.of("minecraft:chest"),
                "test.overwrite", 1, false, "minecraft:chests/village/village_plains_house",
                SeedResolver.lootSeed(seed, 50, 70, 50));
        var failing = new WorldIntent(new GridPos(51, 70, 50), BlockSpec.of("minecraft:furnace"),
                "test.lootOnNonContainer", 1, false, "minecraft:chests/village/village_plains_house",
                SeedResolver.lootSeed(seed, 51, 70, 50));
        var result = HousePlacer.placeUsing(world, List.of(overwrite, failing));
        assertFalse(result.success(), "loot on a non-container block entity must fail placement");
        assertEquals(0, result.rollbackFailures(), result::message);
        assertEquals(2, result.rolledBack(), result::message);
        assertTrue(result.message().contains("已恢复方块实体 1/1"), result::message);

        BlockEntity restoredEntity = world.getBlockEntity(existingPos);
        assertInstanceOf(ChestBlockEntity.class, restoredEntity);
        ChestBlockEntity restored = (ChestBlockEntity) restoredEntity;
        assertEquals(Items.DIAMOND, restored.getItem(0).getItem());
        assertEquals(7, restored.getItem(0).getCount());
        assertEquals(Items.APPLE, restored.getItem(5).getItem());
        assertEquals(3, restored.getItem(5).getCount());
        assertNull(restored.getLootTable(), "rollback must remove loot written during the failed placement");
        assertEquals(0L, restored.getLootTableSeed());
        assertTrue(world.getBlockState(failedPos).isAir(), "the failed new block must be rolled back");
    }

    @Test
    void villageGenerationWritesRealPendingLootTagsThatLoadBackAndKeepsUnmappedContainersEmpty() {
        long seed = 3;
        BuildingSite north = BuildingSite.generate(context("house", seed, Direction.NORTH, ORIGIN),
                LightEmissionResolver.NONE, runtime);
        var translated = north.translate(16, 3, -8);
        BuildingSite site = translated;
        long resolvedSeed = site.plan().resolvedSeed();
        boolean sawLoot = false;
        for (WorldIntent intent : site.blocks()) {
            if (!intent.hasLootTable()) {
                assertEquals(0L, intent.lootSeed(), intent::toString);
                continue;
            }
            sawLoot = true;
            assertEquals(SeedResolver.lootSeed(resolvedSeed, intent.pos().x(), intent.pos().y(), intent.pos().z()),
                    intent.lootSeed(), "translated site seed must follow its final world coordinate: " + intent);
        }
        assertTrue(sawLoot, "a generated house site must contain loot containers");
        assertEquals(north.blocks().stream().filter(WorldIntent::hasLootTable).map(b -> b.pos().offset(16, 3, -8)).toList(),
                site.blocks().stream().filter(WorldIntent::hasLootTable).map(WorldIntent::pos).toList(),
                "translation must preserve the set of looted coordinates");

        var blocks = VillageBlocks.furniture(site.blocks());
        Map<WorldIntent, VillageBlocks.Write> written = new HashMap<>();
        for (WorldIntent intent : site.blocks()) {
            if (!intent.hasLootTable()) continue;
            ChunkPos chunk = new ChunkPos(intent.pos().x() >> 4, intent.pos().z() >> 4);
            for (var write : blocks.slice(chunk)) {
                if (write.pos().equals(new BlockPos(intent.pos().x(), intent.pos().y(), intent.pos().z()))) {
                    written.put(intent, write);
                    break;
                }
            }
        }
        assertFalse(written.isEmpty(), "loot intents must reach village block writes with tables and seeds");
        Set<ChunkPos> chunks = new HashSet<>();
        for (WorldIntent intent : written.keySet()) {
            chunks.add(new ChunkPos(intent.pos().x() >> 4, intent.pos().z() >> 4));
        }
        for (ChunkPos chunkPos : chunks) {
            ProtoChunk proto = new ProtoChunk(chunkPos, UpgradeData.EMPTY, LevelHeightAccessor.create(-64, 384),
                    biomes, null);
            proto.setPersistedStatus(ChunkStatus.SURFACE);
            assertTrue(blocks.afterCarvers(proto) > 0);
            for (var write : blocks.slice(chunkPos)) {
                if (write.lootTable().isEmpty()) continue;
                BlockPos pos = write.pos();
                CompoundTag tag = proto.getBlockEntityNbts().get(pos);
                assertNotNull(tag, "loot container needs a pending block entity tag: " + pos);
                assertNotEquals("DUMMY", tag.getString("id"),
                        "DUMMY promotion discards loot; the real block entity type id is required");
                assertNotNull(ResourceLocation.tryParse(tag.getString("id")));
                assertEquals(write.lootTable(), tag.getString(ContainerLoot.LOOT_TABLE_TAG));
                assertEquals(write.lootSeed(), tag.getLong(ContainerLoot.LOOT_TABLE_SEED_TAG));
                BlockEntity loaded = BlockEntity.loadStatic(pos, proto.getBlockState(pos), tag, registryAccess);
                assertInstanceOf(RandomizableContainerBlockEntity.class, loaded, pos::toString);
                RandomizableContainerBlockEntity container = (RandomizableContainerBlockEntity) loaded;
                assertNotNull(container.getLootTable(), pos::toString);
                assertEquals(write.lootTable(), container.getLootTable().location().toString(), pos::toString);
                assertEquals(write.lootSeed(), container.getLootTableSeed(), pos::toString);
            }
        }

        BlockPos plainPos = new BlockPos(8, 80, 8);
        var plain = new WorldIntent(new GridPos(8, 80, 8), BlockSpec.of("minecraft:barrel"), "test.unmapped", 0);
        var plainBlocks = VillageBlocks.furniture(List.of(plain));
        ProtoChunk proto = new ProtoChunk(new ChunkPos(0, 0), UpgradeData.EMPTY,
                LevelHeightAccessor.create(-64, 384), biomes, null);
        proto.setPersistedStatus(ChunkStatus.SURFACE);
        assertEquals(1, plainBlocks.afterCarvers(proto));
        CompoundTag tag = proto.getBlockEntityNbts().get(plainPos);
        assertNotNull(tag);
        assertEquals("DUMMY", tag.getString("id"));
        assertFalse(tag.contains(ContainerLoot.LOOT_TABLE_TAG), "an unmapped container keeps no table");
        assertFalse(tag.contains(ContainerLoot.LOOT_TABLE_SEED_TAG));
    }

    private static final class FakeHost implements HousePlacer.Host {
        private final Map<BlockPos, BlockState> states = new HashMap<>();
        private final Map<BlockPos, BlockEntity> entities = new HashMap<>();

        @Override
        public boolean isOutsideBuildHeight(int y) {
            return false;
        }

        @Override
        public void loadChunk(BlockPos pos) {
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            return states.getOrDefault(pos, Blocks.AIR.defaultBlockState());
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
                    entities.put(pos, entity);
                    return;
                }
            }
            entities.remove(pos);
        }

        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            return entities.get(pos);
        }

        @Override
        public HolderLookup.Provider registryAccess() {
            return LootContainerTest.registryAccess;
        }

        @Override
        public void restoreBlockEntity(BlockPos pos, BlockState state, CompoundTag tag) {
            BlockEntity restored = BlockEntity.loadStatic(pos, state, tag, LootContainerTest.registryAccess);
            if (restored == null) {
                throw new IllegalStateException("cannot restore block entity at " + pos);
            }
            entities.put(pos, restored);
        }

        @Override
        public BlockState updateShape(BlockState state, Direction direction, BlockState neighborState,
                BlockPos pos, BlockPos neighborPos) {
            return state;
        }
    }
}
