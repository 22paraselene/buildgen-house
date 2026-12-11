package com.buildgen.style;

import com.buildgen.plan.BlockSpec;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * How one material slot is filled. A rule has exactly one source:
 *
 * <ul>
 *   <li>pinned: one concrete block, independent of loaded content;</li>
 *   <li>tag: a tag chain tried in order (custom tag before vanilla tag);</li>
 *   <li>weights: an explicit weighted palette for a configured look.</li>
 * </ul>
 *
 * <p>A tag-driven rule may name a {@code family}: every slot in the same family
 * and with the same tag chain draws the same candidate index, so a house does
 * not mix oak walls with spruce stairs. A vanilla fallback keeps every tag
 * gameplay-grade even when no mod supplies the custom tag.</p>
 */
public record SlotRule(
        BlockSpec pinned,
        List<String> tags,
        String family,
        Map<BlockSpec, Integer> weights,
        BlockSpec fallback) {

    public SlotRule {
        Objects.requireNonNull(tags, "tags");
        Objects.requireNonNull(weights, "weights");
        tags = List.copyOf(tags);
        weights = copyWeights(weights);
        if ((pinned == null ? 0 : 1) + (tags.isEmpty() ? 0 : 1) + (weights.isEmpty() ? 0 : 1) != 1) {
            throw new IllegalArgumentException(
                    "a slot rule needs exactly one of pinned block, tags or weights");
        }
        if (pinned != null || !weights.isEmpty()) {
            if (family != null) {
                throw new IllegalArgumentException("only a tag rule can join a family");
            }
        }
        if (!tags.isEmpty() || !weights.isEmpty()) {
            if (fallback == null) {
                throw new IllegalArgumentException(
                        "a tag or palette rule needs a vanilla fallback block");
            }
        }
        for (String tag : tags) {
            Objects.requireNonNull(tag, "tag");
            if (tag.isBlank()) {
                throw new IllegalArgumentException("tag id must not be blank");
            }
        }
        if (!weights.isEmpty() && weights.values().stream()
                .mapToInt(Integer::intValue).sum() != 100) {
            throw new IllegalArgumentException("palette weights must sum to 100");
        }
        if (family != null && family.isBlank()) {
            throw new IllegalArgumentException("family name must not be blank");
        }
    }

    private static Map<BlockSpec, Integer> copyWeights(Map<BlockSpec, Integer> weights) {
        Map<BlockSpec, Integer> copy = new LinkedHashMap<>();
        for (Map.Entry<BlockSpec, Integer> entry : weights.entrySet()) {
            Objects.requireNonNull(entry.getKey(), "weighted block");
            Objects.requireNonNull(entry.getValue(), "weight");
            if (entry.getValue() <= 0) {
                throw new IllegalArgumentException("palette weight must be positive");
            }
            copy.put(entry.getKey(), entry.getValue());
        }
        return java.util.Collections.unmodifiableMap(copy);
    }

    /** A style that fixes this slot to one block, independent of loaded content. */
    public static SlotRule pinned(BlockSpec block) {
        Objects.requireNonNull(block, "block");
        return new SlotRule(block, List.of(), null, Map.of(), null);
    }

    /** A tag chain plus the vanilla fallback; tags are tried in order. */
    public static SlotRule tagged(List<String> tags, BlockSpec fallback) {
        return new SlotRule(null, tags, null, Map.of(), fallback);
    }

    /** A tag chain whose pick is shared with every slot of the same family. */
    public static SlotRule family(String family, List<String> tags, BlockSpec fallback) {
        Objects.requireNonNull(family, "family");
        return new SlotRule(null, tags, family, Map.of(), fallback);
    }

    /** An explicit weighted palette; the resolver picks one block per house. */
    public static SlotRule weighted(Map<BlockSpec, Integer> weights, BlockSpec fallback) {
        return new SlotRule(null, List.of(), null, weights, fallback);
    }

    public boolean isPinned() {
        return pinned != null;
    }

    public boolean isWeighted() {
        return !weights.isEmpty();
    }

    public boolean isTagDriven() {
        return !tags.isEmpty();
    }
}