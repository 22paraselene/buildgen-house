package com.buildgen.world;

import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.GridPos;
import com.buildgen.seed.SeedResolver;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Clearable;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootTable;

/**
 * Writes loot tables to randomizable containers on both placement paths. The
 * container test asks the live registry for the real block entity instead of
 * matching block ids. A modded container qualifies only when it extends
 * {@link RandomizableContainerBlockEntity} and keeps the vanilla loot loading
 * path for the top-level LootTable/LootTableSeed keys. A modded container that
 * overrides that loading path can end up with an empty container. Modded
 * containers have not been verified in a live game.
 */
public final class ContainerLoot {
    public static final String LOOT_TABLE_TAG = "LootTable";
    public static final String LOOT_TABLE_SEED_TAG = "LootTableSeed";

    private ContainerLoot() {
    }

    public static boolean isRandomizableContainer(BlockState state) {
        return state.hasBlockEntity()
                && state.getBlock() instanceof EntityBlock entityBlock
                && entityBlock.newBlockEntity(BlockPos.ZERO, state) instanceof RandomizableContainerBlockEntity;
    }

    public static boolean isRandomizableContainer(BlockSpec spec) {
        return isRandomizableContainer(HousePlacer.toBlockState(spec));
    }

    public static long seed(long buildingSeed, GridPos pos) {
        return SeedResolver.lootSeed(buildingSeed, pos.x(), pos.y(), pos.z());
    }

    /**
     * Applies the planned table and seed to a live block entity. An empty table
     * leaves the container untouched (no loot). A missing or non-randomizable
     * entity is an error: placement must roll back instead of leaving a silent
     * empty container.
     */
    public static void apply(BlockEntity blockEntity, String lootTable, long seed) {
        if (lootTable == null || lootTable.isEmpty()) {
            return;
        }
        if (!(blockEntity instanceof RandomizableContainerBlockEntity container)) {
            throw new IllegalStateException("Planned loot container has no randomizable block entity: "
                    + (blockEntity == null ? "null" : blockEntity.getType()));
        }
        ResourceLocation id = ResourceLocation.tryParse(lootTable);
        if (id == null) {
            throw new IllegalArgumentException("Invalid loot table id: " + lootTable);
        }
        container.setLootTable(ResourceKey.create(Registries.LOOT_TABLE, id));
        container.setLootTableSeed(seed);
        container.setChanged();
    }

    /**
     * Clears any pending loot table and inventory contents before overwriting
     * or rolling back a container so {@code onRemove} never spills items or
     * unpacks a failed placement's loot table onto the ground.
     */
    static void clearBeforeOverwrite(BlockEntity blockEntity) {
        if (blockEntity == null) {
            return;
        }
        if (blockEntity instanceof RandomizableContainer container) {
            container.setLootTable(null);
        }
        Clearable.tryClear(blockEntity);
    }

    /**
     * Pending block entity tag for a ProtoChunk. Vanilla's DUMMY tag only
     * recreates an empty block entity, ignoring every other field, so a loot
     * container needs its real block entity type id; LevelChunk then promotes it
     * through BlockEntity.loadStatic, which reads LootTable/LootTableSeed.
     * Those two keys sit at the top level, so only containers whose loading path
     * reads them recover the loot; containers overriding that path may get an
     * empty container.
     */
    public static CompoundTag pendingLootTag(BlockState state, BlockPos pos, String lootTable, long seed) {
        if (lootTable == null || lootTable.isBlank() || ResourceLocation.tryParse(lootTable) == null) {
            throw new IllegalArgumentException("Invalid loot table id: " + lootTable);
        }
        if (!(state.getBlock() instanceof EntityBlock entityBlock)) {
            throw new IllegalStateException("Loot container state is not an entity block: " + state);
        }
        BlockEntity created = entityBlock.newBlockEntity(pos, state);
        if (!(created instanceof RandomizableContainerBlockEntity)) {
            throw new IllegalStateException("Loot container state has no randomizable block entity: " + state);
        }
        ResourceLocation typeId = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(created.getType());
        if (typeId == null) {
            throw new IllegalStateException("Unregistered block entity type for loot container: " + state);
        }
        CompoundTag tag = new CompoundTag();
        tag.putInt("x", pos.getX());
        tag.putInt("y", pos.getY());
        tag.putInt("z", pos.getZ());
        tag.putString("id", typeId.toString());
        tag.putString(LOOT_TABLE_TAG, lootTable);
        tag.putLong(LOOT_TABLE_SEED_TAG, seed);
        return tag;
    }
}
