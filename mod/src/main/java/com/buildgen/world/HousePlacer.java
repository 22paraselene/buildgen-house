package com.buildgen.world;

import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.GridPos;
import com.buildgen.plan.WorldEntityIntent;
import com.buildgen.plan.WorldIntent;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/**
 * Writes a validated intent list. Every block id and every explicit property is
 * resolved before the first write, chunks are force-loaded, and the previous
 * states are snapshotted so a write failure can be rolled back.
 */
public final class HousePlacer {
    private HousePlacer() {
    }

    /** Minimal world view used by placement; production wraps a ServerLevel. */
    public interface Host {
        boolean isOutsideBuildHeight(int y);

        void loadChunk(BlockPos pos);

        BlockState getBlockState(BlockPos pos);

        void setBlock(BlockPos pos, BlockState state);

        /** Writes a block state; rollback suppresses item drops and neighbor breakage on live worlds. */
        default void setBlock(BlockPos pos, BlockState state, boolean rollback) {
            setBlock(pos, state);
        }

        BlockEntity getBlockEntity(BlockPos pos);

        HolderLookup.Provider registryAccess();

        void restoreBlockEntity(BlockPos pos, BlockState state, CompoundTag tag);

        BlockState updateShape(BlockState state, Direction direction, BlockState neighborState,
                BlockPos pos, BlockPos neighborPos);

        /** Spawns planned entities once block placement succeeds; defaults to no-op for block-only hosts. */
        default int spawnEntities(List<WorldEntityIntent> entities, String styleId) {
            return 0;
        }
    }

    private record LevelHost(ServerLevel level) implements Host {
        @Override
        public boolean isOutsideBuildHeight(int y) {
            return level.isOutsideBuildHeight(y);
        }

        @Override
        public void loadChunk(BlockPos pos) {
            level.getChunk(pos.getX() >> 4, pos.getZ() >> 4);
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            return level.getBlockState(pos);
        }

        @Override
        public void setBlock(BlockPos pos, BlockState state) {
            setBlock(pos, state, false);
        }

        @Override
        public void setBlock(BlockPos pos, BlockState state, boolean rollback) {
            int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE
                    | (rollback ? Block.UPDATE_SUPPRESS_DROPS : 0);
            level.setBlock(pos, state, flags);
        }

        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            return level.getBlockEntity(pos);
        }

        @Override
        public HolderLookup.Provider registryAccess() {
            return level.registryAccess();
        }

        @Override
        public void restoreBlockEntity(BlockPos pos, BlockState state, CompoundTag tag) {
            BlockEntity restored = BlockEntity.loadStatic(pos, state, tag, level.registryAccess());
            if (restored == null) {
                throw new IllegalStateException("无法还原方块实体: " + pos);
            }
            var chunk = level.getChunk(pos.getX() >> 4, pos.getZ() >> 4);
            chunk.removeBlockEntity(pos);
            chunk.addAndRegisterBlockEntity(restored);
            restored.setChanged();
            level.sendBlockUpdated(pos, state, state, Block.UPDATE_ALL);
        }

        @Override
        public BlockState updateShape(BlockState state, Direction direction, BlockState neighborState,
                BlockPos pos, BlockPos neighborPos) {
            return state.updateShape(direction, neighborState, level, pos, neighborPos);
        }

        @Override
        public int spawnEntities(List<WorldEntityIntent> entities, String styleId) {
            return EntitySpawner.spawnAll(level, entities, styleId);
        }
    }

    public static PlacementResult place(ServerLevel level, List<WorldIntent> intents) {
        return placeUsing(new LevelHost(level), intents);
    }

    public static PlacementResult place(
            ServerLevel level, List<WorldIntent> intents,
            List<WorldEntityIntent> entities, String styleId) {
        return placeUsing(new LevelHost(level), intents, entities, styleId);
    }

    /**
     * Validates planned entities before touching blocks, writes blocks with full
     * rollback protection, and only spawns entities if block placement succeeded.
     */
    public static PlacementResult placeUsing(
            Host host, List<WorldIntent> intents,
            List<WorldEntityIntent> entities, String styleId) {
        List<WorldEntityIntent> planned = entities == null ? List.of() : entities;
        if (!planned.isEmpty()) {
            try {
                for (WorldEntityIntent entity : planned) {
                    if (host.isOutsideBuildHeight(entity.pos().y())) {
                        return PlacementResult.failed(0, 0, 0,
                                "生物超出世界高度，未写入世界: " + entity.pos());
                    }
                }
                EntitySpawner.validateAll(planned);
            } catch (RuntimeException e) {
                return PlacementResult.failed(0, 0, 0, "生物解析失败，未写入世界: " + e.getMessage());
            }
        }
        PlacementResult blocks = placeUsing(host, intents);
        if (!blocks.success() || planned.isEmpty()) {
            return blocks;
        }
        if (intents.isEmpty()) {
            for (WorldEntityIntent entity : planned) {
                host.loadChunk(toBlockPos(entity.pos()));
            }
        }
        int spawned = host.spawnEntities(planned, styleId);
        return PlacementResult.ok(blocks.placed(), spawned);
    }

    /**
     * Writes intents through {@code host}. A container intent with a loot table
     * receives that table and its derived seed on the block entity right after
     * the block write; a missing or non-randomizable entity aborts placement and
     * rolls back rather than leaving a silently empty container.
     */
    public static PlacementResult placeUsing(Host host, List<WorldIntent> intents) {
        if (intents.isEmpty()) {
            return PlacementResult.ok(0);
        }

        List<Resolved> resolved = new ArrayList<>(intents.size());
        try {
            for (WorldIntent intent : intents) {
                if (host.isOutsideBuildHeight(intent.pos().y())) {
                    return PlacementResult.failed(0, 0, 0,
                            "建筑超出世界高度，未写入世界: " + intent.pos());
                }
                resolved.add(new Resolved(toBlockPos(intent.pos()), toBlockState(intent.state()),
                        intent.owner(), intent.onlyIfReplaceable(), intent.lootTable(), intent.lootSeed()));
            }
        } catch (RuntimeException e) {
            return PlacementResult.failed(0, 0, 0, "方块解析失败，未写入世界: " + e.getMessage());
        }

        Map<BlockPos, BlockState> snapshot = new LinkedHashMap<>();
        for (Resolved block : resolved) {
            host.loadChunk(block.pos());
            snapshot.putIfAbsent(block.pos(), host.getBlockState(block.pos()));
        }

        // Resolve footing extensions before writes so the normal rollback covers every added block.
        var feet = com.buildgen.worldgen.ColumnSupport.feet(intents);
        if (!feet.isEmpty()) {
            try {
                var extensions = new ArrayList<com.buildgen.worldgen.ColumnSupport.Extension>();
                for (var foot : feet.entrySet()) {
                    var state = toBlockState(foot.getValue());
                    com.buildgen.worldgen.ColumnSupport.down(foot.getKey(), state, host::isOutsideBuildHeight,
                            host::getBlockState, p -> snapshot.containsKey(p) || host.getBlockEntity(p) != null,
                            extensions);
                }
                for (var e : extensions) {
                    snapshot.putIfAbsent(e.pos(), host.getBlockState(e.pos()));
                    resolved.add(new Resolved(e.pos(), e.state(), "structure.foot", false, "", 0L));
                }
            } catch (RuntimeException e) {
                return PlacementResult.failed(0, 0, 0, "支撑解析失败，未写入世界: " + e.getMessage());
            }
        }

        // Capture all existing block entities up front so attached signs/banners cannot be lost before writes.
        Map<BlockPos, CompoundTag> blockEntitiesBefore = new LinkedHashMap<>();
        for (BlockPos pos : snapshot.keySet()) {
            BlockEntity existing = host.getBlockEntity(pos);
            if (existing != null) {
                blockEntitiesBefore.put(pos, existing.saveWithFullMetadata(host.registryAccess()));
            }
        }

        // A hanging lantern must see its roof support before receiving neighbour updates.
        resolved.sort(Comparator.comparing(block -> "component.attic_lantern".equals(block.owner())
                || "arcade.light".equals(block.owner()) && block.state().hasProperty(BlockStateProperties.HANGING)
                        && block.state().getValue(BlockStateProperties.HANGING)
                || block.owner().startsWith("component.vertical_attachment.") && block.state().is(Blocks.LADDER)));
        int placed = 0;
        Set<BlockPos> placedPositions = new HashSet<>();
        try {
            for (Resolved block : resolved) {
                if (block.onlyIfReplaceable()
                        && !host.getBlockState(block.pos()).canBeReplaced()) {
                    continue;
                }
                // Clear existing container contents/loot before overwriting so rollback never duplicates items.
                ContainerLoot.clearBeforeOverwrite(host.getBlockEntity(block.pos()));
                host.setBlock(block.pos(), block.state());
                if (!block.lootTable().isEmpty()) {
                    ContainerLoot.apply(host.getBlockEntity(block.pos()), block.lootTable(),
                            block.lootSeed());
                }
                placedPositions.add(block.pos());
                placed++;
            }
            refreshPlacedShapes(host, resolved, placedPositions);
            if (host instanceof LevelHost live) {
                for (var p : placedPositions) {
                    var fluid = live.level().getFluidState(p);
                    if (!fluid.isEmpty()) {
                        live.level().scheduleTick(p, fluid.getType(), fluid.getType().getTickDelay(live.level()));
                    }
                }
            }
        } catch (RuntimeException e) {
            int rolledBack = 0;
            int rollbackFailures = 0;
            int restoredBlockEntities = 0;
            for (Map.Entry<BlockPos, BlockState> entry : snapshot.entrySet()) {
                try {
                    // Prevent newly placed loot containers from unpacking onto the ground during rollback.
                    ContainerLoot.clearBeforeOverwrite(host.getBlockEntity(entry.getKey()));
                    host.setBlock(entry.getKey(), entry.getValue(), true);
                    rolledBack++;
                } catch (RuntimeException rollbackError) {
                    rollbackFailures++;
                }
            }
            for (Map.Entry<BlockPos, CompoundTag> entry : blockEntitiesBefore.entrySet()) {
                try {
                    host.restoreBlockEntity(entry.getKey(), snapshot.get(entry.getKey()), entry.getValue());
                    restoredBlockEntities++;
                } catch (RuntimeException rollbackError) {
                    rollbackFailures++;
                }
            }
            StringBuilder message = new StringBuilder("写入阶段异常: ")
                    .append(e.getMessage())
                    .append("；已回滚 ")
                    .append(rolledBack)
                    .append("/")
                    .append(snapshot.size())
                    .append(" 个方块");
            if (!blockEntitiesBefore.isEmpty()) {
                message.append("；已恢复方块实体 ")
                        .append(restoredBlockEntities)
                        .append("/")
                        .append(blockEntitiesBefore.size())
                        .append(" 个");
            }
            if (rollbackFailures > 0) {
                message.append("；回滚失败 ").append(rollbackFailures).append(" 处，世界可能留有半成品");
            } else {
                message.append("；已恢复到写入前状态");
            }
            return PlacementResult.failed(placed, rolledBack, rollbackFailures, message.toString());
        }
        return PlacementResult.ok(placed);
    }

    private static BlockPos toBlockPos(GridPos pos) {
        return new BlockPos(pos.x(), pos.y(), pos.z());
    }

    /**
     * Every placed block gets a deterministic neighbor shape pass after all
     * intents exist. Stairs, walls, fences, panes/bars, lanterns, tripwire
     * and similar blocks derive connection/support properties from neighbors;
     * only changed states are written back.
     */
    private static void refreshPlacedShapes(
            Host host, List<Resolved> resolved, Set<BlockPos> placed) {
        List<BlockPos> positions = new ArrayList<>();
        for (Resolved block : resolved) {
            if (placed.contains(block.pos())) {
                positions.add(block.pos());
            }
        }
        positions.sort(Comparator.comparingInt((BlockPos pos) -> pos.getY())
                .thenComparingInt(pos -> pos.getX())
                .thenComparingInt(pos -> pos.getZ()));
        for (int pass = 0; pass < 2; pass++) {
            boolean changed = false;
            for (BlockPos pos : positions) {
                BlockState current = host.getBlockState(pos);
                if (current.isAir()) {
                    continue;
                }
                BlockState refreshed = current;
                for (Direction direction : Direction.values()) {
                    BlockPos neighbour = pos.relative(direction);
                    refreshed = host.updateShape(refreshed, direction,
                            host.getBlockState(neighbour), pos, neighbour);
                }
                if (!refreshed.equals(current)) {
                    host.setBlock(pos, refreshed);
                    changed = true;
                }
            }
            if (!changed) {
                break;
            }
        }
    }

    /**
     * Resolves a spec to a state without relying on the block default: each
     * explicit property is looked up on the block's state definition and applied
     * by name. Unknown property names and rejected values fail here, before the
     * placer takes its snapshot, so a bad plan cannot leave a partial house.
     */
    public static BlockState toBlockState(BlockSpec spec) {
        ResourceLocation id = ResourceLocation.tryParse(spec.id());
        if (id == null) {
            throw new IllegalArgumentException("非法的方块 ID: " + spec.id());
        }
        Block block = BuiltInRegistries.BLOCK.get(id);
        if (block == null || (block == Blocks.AIR && !id.equals(ResourceLocation.withDefaultNamespace("air")))) {
            throw new IllegalArgumentException("未注册的方块 ID: " + spec.id());
        }
        Set<String> unknown = new TreeSet<>();
        for (String name : spec.properties().keySet()) {
            if (block.getStateDefinition().getProperty(name) == null) {
                unknown.add(name);
            }
        }
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException("方块 " + spec.id() + " 没有属性 " + unknown);
        }
        BlockState state = block.defaultBlockState();
        for (Map.Entry<String, String> entry : spec.properties().entrySet()) {
            state = applyProperty(state, block, entry.getKey(), entry.getValue());
        }
        return state;
    }

    private static <T extends Comparable<T>> BlockState applyProperty(
            BlockState state, Block block, String name, String rawValue) {
        Property<T> property = propertyOf(block, name);
        Optional<T> parsed = property.getValue(rawValue);
        if (parsed.isEmpty()) {
            throw new IllegalArgumentException(
                    "方块 " + BuiltInRegistries.BLOCK.getKey(block) + " 的属性 " + name
                            + " 不接受值 '" + rawValue + "'");
        }
        return state.setValue(property, parsed.get());
    }

    @SuppressWarnings("unchecked")
    private static <T extends Comparable<T>> Property<T> propertyOf(Block block, String name) {
        return (Property<T>) block.getStateDefinition().getProperty(name);
    }

    private record Resolved(
            BlockPos pos, BlockState state, String owner, boolean onlyIfReplaceable,
            String lootTable, long lootSeed) {
    }
}
