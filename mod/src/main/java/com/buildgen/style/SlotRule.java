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
 *   <li>candidates: an explicit {@code ids} list and/or a tag chain tried in
 *       order (custom tag before vanilla tag);</li>
 *   <li>weights: an explicit weighted palette for a configured look.</li>
 * </ul>
 *
 * <p>The resolver picks exactly one block per slot for the whole building. A
 * {@code list} rule collects every available {@code ids} entry plus the
 * candidates of every listed tag into one pool and the seed picks one of them;
 * a plain tag/family rule walks its tag chain in order instead. Only when the
 * candidate pool is empty does the optional {@code fallback} apply. A fallback
 * is either a literal block id (never rewritten) or a {@link FallbackTemplate}
 * whose wood/color variant comes from the style; without a fallback the slot is
 * absent (tokens using it are skipped, as for curtains without Another
 * Furniture).</p>
 *
 * <p>A tag-driven rule may name a {@code family}: every slot in the same family
 * and with the same tag chain draws the same candidate index, so a house does
 * not mix oak walls with spruce stairs.</p>
 */
public record SlotRule(
        BlockSpec pinned,
        List<String> ids,
        List<String> tags,
        String family,
        Map<BlockSpec, Integer> weights,
        BlockSpec fallback,
        boolean list,
        FallbackTemplate fallbackTemplate) {

    public SlotRule {
        Objects.requireNonNull(ids, "ids");
        Objects.requireNonNull(tags, "tags");
        Objects.requireNonNull(weights, "weights");
        ids = List.copyOf(ids);
        tags = List.copyOf(tags);
        weights = copyWeights(weights);
        if (fallback != null && fallbackTemplate != null) {
            throw new IllegalArgumentException(
                    "a slot rule cannot carry both a literal fallback and a fallback template");
        }
        boolean fallbackPresent = fallback != null || fallbackTemplate != null;
        boolean candidates = !ids.isEmpty() || !tags.isEmpty();
        // A list may start with an empty extension pool while its vanilla
        // fallback still supplies the block. Resolving such a rule must never
        // turn it into a pinned fallback: sources remain "fallback" so a later
        // config can add candidates without changing rule semantics.
        boolean fallbackOnlyList = list && !candidates && fallbackPresent;
        if (list && !candidates && !fallbackOnlyList) {
            throw new IllegalArgumentException("a list rule needs ids or tags or a fallback");
        }
        if (!list && !ids.isEmpty()) {
            throw new IllegalArgumentException("explicit ids require a list rule");
        }
        if (!fallbackOnlyList && (pinned == null ? 0 : 1) + (candidates ? 1 : 0)
                + (weights.isEmpty() ? 0 : 1) != 1) {
            throw new IllegalArgumentException(
                    "a slot rule needs exactly one of pinned block, ids/tags or weights");
        }
        if (pinned != null) {
            if (family != null) {
                throw new IllegalArgumentException("only a tag rule can join a family");
            }
            if (fallbackPresent) {
                throw new IllegalArgumentException(
                        "a pinned rule cannot also carry a fallback");
            }
        }
        if (!weights.isEmpty()) {
            if (family != null) {
                throw new IllegalArgumentException("only a tag rule can join a family");
            }
            if (!fallbackPresent) {
                throw new IllegalArgumentException(
                        "a palette rule needs a fallback");
            }
        }
        if (family != null && (tags.isEmpty() || !ids.isEmpty() || list)) {
            throw new IllegalArgumentException(
                    "a family rule needs a tag chain without explicit ids");
        }
        for (String id : ids) {
            Objects.requireNonNull(id, "block id");
            if (id.isBlank()) {
                throw new IllegalArgumentException("block id must not be blank");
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

    /** Source-compatible shape for in-memory rules with a literal fallback. */
    public SlotRule(
            BlockSpec pinned,
            List<String> ids,
            List<String> tags,
            String family,
            Map<BlockSpec, Integer> weights,
            BlockSpec fallback,
            boolean list) {
        this(pinned, ids, tags, family, weights, fallback, list, null);
    }

    /** Compatibility shape for the original pinned/tag/family/weights/fallback rule. */
    public SlotRule(
            BlockSpec pinned,
            List<String> tags,
            String family,
            Map<BlockSpec, Integer> weights,
            BlockSpec fallback) {
        this(pinned, List.of(), tags, family, weights, fallback, false, null);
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
        return new SlotRule(block, List.of(), List.of(), null, Map.of(), null, false, null);
    }

    /** A tag chain plus the vanilla fallback; tags are tried in order. */
    public static SlotRule tagged(List<String> tags, BlockSpec fallback) {
        return new SlotRule(null, List.of(), tags, null, Map.of(), fallback, false);
    }

    /** A tag chain whose missing-material fallback follows a style template. */
    public static SlotRule taggedTemplate(List<String> tags, FallbackTemplate fallback) {
        Objects.requireNonNull(fallback, "fallback");
        return new SlotRule(null, List.of(), tags, null, Map.of(), null, false, fallback);
    }

    /** A tag chain whose pick is shared with every slot of the same family. */
    public static SlotRule family(String family, List<String> tags, BlockSpec fallback) {
        Objects.requireNonNull(family, "family");
        return new SlotRule(null, List.of(), tags, family, Map.of(), fallback, false);
    }

    /** A tag family whose missing-material fallback follows a style template. */
    public static SlotRule familyTemplate(
            String family, List<String> tags, FallbackTemplate fallback) {
        Objects.requireNonNull(family, "family");
        Objects.requireNonNull(fallback, "fallback");
        return new SlotRule(null, List.of(), tags, family, Map.of(), null, false, fallback);
    }

    /**
     * An explicit id list and/or tag chain; the seed picks one candidate for the
     * whole building. A non-null fallback also permits an initially empty pool:
     * the slot then resolves to that fallback and can gain candidates later.
     * The fallback may be null only with candidates: the slot is then absent
     * when no candidate is available (for example curtains).
     */
    public static SlotRule list(List<String> ids, List<String> tags, BlockSpec fallback) {
        Objects.requireNonNull(ids, "ids");
        Objects.requireNonNull(tags, "tags");
        if (ids.isEmpty() && tags.isEmpty() && fallback == null) {
            throw new IllegalArgumentException("a list rule needs ids or tags or a fallback");
        }
        return new SlotRule(null, ids, tags, null, Map.of(), fallback, true);
    }

    /** A list rule whose missing-material fallback follows a style template. */
    public static SlotRule listTemplate(
            List<String> ids, List<String> tags, FallbackTemplate fallback) {
        Objects.requireNonNull(ids, "ids");
        Objects.requireNonNull(tags, "tags");
        Objects.requireNonNull(fallback, "fallback");
        return new SlotRule(null, ids, tags, null, Map.of(), null, true, fallback);
    }

    /** An explicit weighted palette; the resolver picks one block per house. */
    public static SlotRule weighted(Map<BlockSpec, Integer> weights, BlockSpec fallback) {
        return new SlotRule(null, List.of(), List.of(), null, weights, fallback, false);
    }

    /** An explicit weighted palette with a style-backed fallback declaration. */
    public static SlotRule weightedTemplate(
            Map<BlockSpec, Integer> weights, FallbackTemplate fallback) {
        Objects.requireNonNull(fallback, "fallback");
        return new SlotRule(null, List.of(), List.of(), null, weights, null, false, fallback);
    }

    public boolean isPinned() {
        return pinned != null;
    }

    public boolean isWeighted() {
        return !weights.isEmpty();
    }

    public boolean isIdDriven() {
        return !ids.isEmpty();
    }

    public boolean isTagDriven() {
        return !tags.isEmpty();
    }
}
