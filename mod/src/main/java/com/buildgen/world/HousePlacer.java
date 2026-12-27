package com.buildgen.world;

import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.GridPos;
import com.buildgen.plan.WorldIntent;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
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

    public static PlacementResult place(ServerLevel level, List<WorldIntent> intents) {
        if (intents.isEmpty()) {
            return PlacementResult.ok(0);
        }

        List<Resolved> resolved = new ArrayList<>(intents.size());
        try {
            for (WorldIntent intent : intents) {
                if (level.isOutsideBuildHeight(intent.pos().y())) {
                    return PlacementResult.failed(0, 0, 0,
                            "建筑超出世界高度，未写入世界: " + intent.pos());
                }
                resolved.add(new Resolved(toBlockPos(intent.pos()), toBlockState(intent.state()),
                        intent.owner(), intent.onlyIfReplaceable()));
            }
        } catch (RuntimeException e) {
            return PlacementResult.failed(0, 0, 0, "方块解析失败，未写入世界: " + e.getMessage());
        }

        Map<BlockPos, BlockState> snapshot = new HashMap<>();
        for (Resolved block : resolved) {
            level.getChunk(block.pos().getX() >> 4, block.pos().getZ() >> 4);
            snapshot.put(block.pos(), level.getBlockState(block.pos()));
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
                        && !level.getBlockState(block.pos()).canBeReplaced()) {
                    continue;
                }
                level.setBlock(block.pos(), block.state(), 3);
                placedPositions.add(block.pos());
                placed++;
            }
            refreshPlacedShapes(level, resolved, placedPositions);
        } catch (RuntimeException e) {
            int rolledBack = 0;
            int rollbackFailures = 0;
            for (Map.Entry<BlockPos, BlockState> entry : snapshot.entrySet()) {
                try {
                    level.setBlock(entry.getKey(), entry.getValue(), 3);
                    rolledBack++;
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
            ServerLevel level, List<Resolved> resolved, Set<BlockPos> placed) {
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
                BlockState current = level.getBlockState(pos);
                if (current.isAir()) {
                    continue;
                }
                BlockState refreshed = current;
                for (Direction direction : Direction.values()) {
                    BlockPos neighbour = pos.relative(direction);
                    refreshed = refreshed.updateShape(direction,
                            level.getBlockState(neighbour), level, pos, neighbour);
                }
                if (!refreshed.equals(current)) {
                    level.setBlock(pos, refreshed, 3);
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
            BlockPos pos, BlockState state, String owner, boolean onlyIfReplaceable) {
    }
}
