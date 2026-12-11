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
}