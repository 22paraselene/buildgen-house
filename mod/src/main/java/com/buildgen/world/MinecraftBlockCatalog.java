package com.buildgen.world;

import com.buildgen.style.BlockCatalog;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/**
 * World-backed block availability and block-tag lookup for production
 * generation. Uninstalled mods simply have no registered blocks and no loaded
 * tags, so token block selectors fall back or skip without provider code.
 */
public final class MinecraftBlockCatalog implements BlockCatalog {
    public static final MinecraftBlockCatalog INSTANCE = new MinecraftBlockCatalog();

    @Override
    public boolean supportsHangingLantern(com.buildgen.plan.BlockSpec spec) {
        return HousePlacer.toBlockState(spec).isFaceSturdy(
                net.minecraft.world.level.EmptyBlockGetter.INSTANCE, net.minecraft.core.BlockPos.ZERO,
                net.minecraft.core.Direction.DOWN, net.minecraft.world.level.block.SupportType.CENTER);
    }

    @Override
    public boolean supportsFloorTorch(com.buildgen.plan.BlockSpec spec) {
        return HousePlacer.toBlockState(spec).isFaceSturdy(
                net.minecraft.world.level.EmptyBlockGetter.INSTANCE, net.minecraft.core.BlockPos.ZERO,
                net.minecraft.core.Direction.UP, net.minecraft.world.level.block.SupportType.CENTER);
    }

    private MinecraftBlockCatalog() {
    }

    @Override
    public boolean available(String blockId) {
        ResourceLocation id = ResourceLocation.tryParse(blockId);
        if (id == null || !BuiltInRegistries.BLOCK.containsKey(id)) {
            return false;
        }
        Block block = BuiltInRegistries.BLOCK.get(id);
        return block != null && !(block == Blocks.AIR
                && !id.equals(ResourceLocation.withDefaultNamespace("air")));
    }

    @Override
    public boolean randomizableContainer(com.buildgen.plan.BlockSpec state) {
        return ContainerLoot.isRandomizableContainer(HousePlacer.toBlockState(state));
    }

    @Override
    public List<String> tagIds(String tag) {
        ResourceLocation id = ResourceLocation.tryParse(tag);
        if (id == null) {
            return List.of();
        }
        TagKey<Block> key = TagKey.create(Registries.BLOCK, id);
        HolderSet.Named<Block> named = BuiltInRegistries.BLOCK.getTag(key).orElse(null);
        if (named == null) {
            return List.of();
        }
        List<String> ids = new ArrayList<>();
        for (Holder<Block> holder : named) {
            String blockId = BuiltInRegistries.BLOCK.getKey(holder.value()).toString();
            if (available(blockId)) {
                ids.add(blockId);
            }
        }
        ids.sort(String::compareTo);
        return List.copyOf(ids);
    }
}
