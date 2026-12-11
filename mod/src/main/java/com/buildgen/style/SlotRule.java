package com.buildgen.style;

import com.buildgen.plan.BlockSpec;
import java.util.List;
import java.util.Objects;

/**
 * How one material slot is filled. A rule is either pinned to a concrete block
 * (the prototype style) or tag-driven: the resolver walks the tag list in
 * order, and only when every tag is empty falls back to a guaranteed vanilla
 * block. The fallback grade is a complete, good-looking answer, not a
 * placeholder — it is what most players actually see when no mod supplies the
 * custom tag.
 */
public record SlotRule(BlockSpec pinned, List<String> tags, BlockSpec fallback) {

    public SlotRule {
        Objects.requireNonNull(tags, "tags");
        tags = List.copyOf(tags);
        if ((pinned == null) == (fallback == null)) {
            throw new IllegalArgumentException(
                    "a slot rule needs exactly one of pinned block or fallback block");
        }
        if (fallback != null && tags.isEmpty()) {
            throw new IllegalArgumentException(
                    "a tag-driven slot rule needs at least one tag before its fallback");
        }
        for (String tag : tags) {
            Objects.requireNonNull(tag, "tag");
            if (tag.isBlank()) {
                throw new IllegalArgumentException("tag id must not be blank");
            }
        }
    }

    /** A style that fixes this slot to one block, independent of loaded content. */
    public static SlotRule pinned(BlockSpec block) {
        Objects.requireNonNull(block, "block");
        return new SlotRule(block, List.of(), null);
    }

    /**
     * A tag chain plus the vanilla fallback. Tags are tried in order, so a
     * custom tag belongs before the vanilla one.
     */
    public static SlotRule tagged(List<String> tags, BlockSpec fallback) {
        return new SlotRule(null, tags, fallback);
    }

    public boolean isPinned() {
        return pinned != null;
    }
}