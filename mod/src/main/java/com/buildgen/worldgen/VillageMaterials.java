package com.buildgen.worldgen;

import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.GenerationRuntime;
import com.buildgen.style.BlockCatalog;
import com.buildgen.world.ContainerLoot;
import com.buildgen.world.HousePlacer;
import com.buildgen.world.MinecraftBlockCatalog;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;

final class VillageMaterials {
    private VillageMaterials() {}
    static GenerationRuntime freeze(GenerationRuntime runtime){
        return new GenerationRuntime(FrozenCatalog.capture(),runtime.stateMappings(),runtime.colors());
    }

    private record FrozenCatalog(Map<String,List<String>> tags,Set<Block> randomizableContainers) implements BlockCatalog {
        static FrozenCatalog capture() {
            var tags=new HashMap<String,List<String>>();
            var live=MinecraftBlockCatalog.INSTANCE;
            BuiltInRegistries.BLOCK.getTagNames().forEach(tag->{
                String id=tag.location().toString();
                tags.put(id,live.tagIds(id));
            });
            var containers=new HashSet<Block>();
            BuiltInRegistries.BLOCK.forEach(block->{
                if (block instanceof EntityBlock
                        && ContainerLoot.isRandomizableContainer(block.defaultBlockState())) {
                    containers.add(block);
                }
            });
            return new FrozenCatalog(Map.copyOf(tags),Set.copyOf(containers));
        }

        @Override public List<String> tagIds(String tag) {
            var id=net.minecraft.resources.ResourceLocation.tryParse(tag);
            return id==null?List.of():tags.getOrDefault(id.toString(),List.of());
        }

        @Override public boolean available(String id) { return MinecraftBlockCatalog.INSTANCE.available(id); }

        @Override public boolean randomizableContainer(BlockSpec state) {
            return randomizableContainers.contains(HousePlacer.toBlockState(state).getBlock());
        }

        private static void requireStatic(BlockSpec state) {
            // Dynamic shapes may dispatch to mod code; only use precomputed static state data on the detail worker.
            if (HousePlacer.toBlockState(state).getBlock().hasDynamicShape()) throw new IllegalArgumentException("Dynamic support shape in village layout");
        }

        @Override public boolean supportsFloorTorch(BlockSpec state) {
            requireStatic(state);
            return MinecraftBlockCatalog.INSTANCE.supportsFloorTorch(state);
        }

        @Override public boolean supportsHangingLantern(BlockSpec state) {
            requireStatic(state);
            return MinecraftBlockCatalog.INSTANCE.supportsHangingLantern(state);
        }
    }
}
