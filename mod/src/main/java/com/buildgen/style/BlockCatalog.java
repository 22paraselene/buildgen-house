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
}
