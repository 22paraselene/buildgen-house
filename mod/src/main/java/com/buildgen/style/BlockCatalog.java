package com.buildgen.style;

import com.buildgen.plan.BlockSpec;
import java.util.ArrayList;
import java.util.List;

/**
 * Block availability and block-tag lookup for token block selectors.
 *
 * <p>The planning layer stays registry-free: tests and plain planners use the
 * static vanilla catalog ({@link VanillaMaterialTags}), while production
 * injects a registry/tag-backed implementation through the generation runtime.
 * A token candidate is only chosen when its block is available here, so an
 * uninstalled mod never generates an unregistered block id.</p>
 */
public interface BlockCatalog extends MaterialTags {
    /** True when the block id is registered/available in this catalog. */
    boolean available(String blockId);

    /** Conservative offline estimate for planned attic floors. */
    default boolean supportsFloorTorch(BlockSpec state) {
        if (state.id().endsWith("_stairs")) return state.property("half").orElse("").equals("top");
        if (state.id().endsWith("_slab")) return !state.property("type").orElse("bottom").equals("bottom");
        return state.id().endsWith("_planks") || state.id().endsWith("_log")
                || state.id().endsWith("_wood") || state.id().equals("minecraft:barrel");
    }

    /** Offline roof shapes with a known solid underside. Live catalogs query the block state. */
    default boolean supportsHangingLantern(BlockSpec state) {
        if (state.id().endsWith("_stairs")) return state.property("half").orElse("").equals("bottom");
        if (state.id().endsWith("_slab")) return !state.property("type").orElse("top").equals("top");
        return state.id().endsWith("_planks") || state.id().endsWith("_log");
    }

    /** Block ids of one block tag, sorted by id; empty when the tag is unknown or empty. */
    List<String> tagIds(String tag);

    @Override
    default List<BlockSpec> candidates(String tag) {
        List<BlockSpec> out = new ArrayList<>();
        for (String id : tagIds(tag)) {
            out.add(BlockSpec.of(id));
        }
        return List.copyOf(out);
    }

    @Override
    default List<BlockSpec> blockCandidates(String blockId) {
        return available(blockId) ? List.of(BlockSpec.of(blockId)) : List.of();
    }

    /**
     * True when this catalog's live block for {@code state} is a
     * {@code RandomizableContainerBlockEntity} such as a chest, barrel or mod
     * container. Offline catalogs without a block registry must not guess from
     * ids and keep the default false.
     */
    default boolean randomizableContainer(BlockSpec state) {
        return false;
    }
}
