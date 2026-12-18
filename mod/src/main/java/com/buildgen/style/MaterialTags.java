package com.buildgen.style;

import com.buildgen.plan.BlockSpec;
import java.util.List;

/**
 * Tag lookup used by the material resolver. The planning layer stays
 * registry-free: the vanilla implementation below is a static table, and a
 * world-backed implementation that reads loaded item/block tags can be plugged
 * in without touching the planner.
 */
public interface MaterialTags {
    /** The candidate blocks of one tag; empty when the tag is unknown or empty. */
    List<BlockSpec> candidates(String tag);

    /**
     * The candidate block of one explicit id; empty when the id is not usable
     * in this catalog. The default treats a non-blank id as usable; catalogs
     * backed by a registry override this with an availability check.
     */
    default List<BlockSpec> blockCandidates(String blockId) {
        return blockId == null || blockId.isBlank()
                ? List.of() : List.of(BlockSpec.of(blockId));
    }
}