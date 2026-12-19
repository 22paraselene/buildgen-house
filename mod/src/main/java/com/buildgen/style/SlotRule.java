package com.buildgen.style;

import com.buildgen.plan.BlockSpec;
import java.util.List;
import java.util.Objects;

/**
 * How one material slot is filled. A rule is either one pinned block or an
 * ordered list of material tiers.
 *
 * <p>Tiers are exclusive priority levels: the first tier that yields at least
 * one available candidate supplies the pool for this slot; lower tiers are
 * never mixed into it. Every tier may combine explicit block ids, tags and
 * style templates. A template is written with {@code {wood}} or {@code {color}}
 * and resolves to a literal block id from the slot's role wood or the house
 * color before catalog filtering. If every tier is empty the slot is absent;
 * tokens that reference it are omitted, and required tokens abandon placement.
 * A vanilla block is not special: it is simply a later tier.</p>
 *
 * <p>{@code scope} decides when a non-pinned slot samples its winning pool:
 * once per house, once per placed component or once per written cell. Pinned
 * rules do not sample and always use the house scope.</p>
 */
public record SlotRule(
        BlockSpec pinned,
        List<ListRuleTier> tiers,
        MaterialScope scope) {

    /** One priority level; ids, tags and templates share the same candidate pool. */
    public record ListRuleTier(
            List<String> ids,
            List<String> tags,
            List<MaterialTemplate> templates) {
        public ListRuleTier {
            Objects.requireNonNull(ids, "ids");
            Objects.requireNonNull(tags, "tags");
            Objects.requireNonNull(templates, "templates");
            ids = List.copyOf(ids);
            tags = List.copyOf(tags);
            templates = templates.stream()
                    .map(template -> Objects.requireNonNull(template, "tier template"))
                    .toList();
            if (ids.isEmpty() && tags.isEmpty() && templates.isEmpty()) {
                throw new IllegalArgumentException(
                        "a material tier needs at least one id, tag or template");
            }
            for (String id : ids) {
                if (id == null || id.isBlank()) {
                    throw new IllegalArgumentException("tier block id must not be blank");
                }
                BlockSpec.of(id);
            }
            for (String tag : tags) {
                if (tag == null || tag.isBlank()) {
                    throw new IllegalArgumentException("tier tag id must not be blank");
                }
            }
        }

        public ListRuleTier(List<String> ids, List<String> tags) {
            this(ids, tags, List.of());
        }
    }

    public SlotRule {
        Objects.requireNonNull(tiers, "tiers");
        Objects.requireNonNull(scope, "scope");
        tiers = tiers.stream()
                .map(tier -> Objects.requireNonNull(tier, "material tier"))
                .toList();
        if ((pinned == null) == tiers.isEmpty()) {
            throw new IllegalArgumentException(
                    "a slot rule needs exactly one of a pinned block or non-empty tiers");
        }
        if (pinned != null && scope != MaterialScope.HOUSE) {
            throw new IllegalArgumentException("a pinned slot does not sample; scope must be house");
        }
    }

    /** A style that fixes this slot to one block, independent of loaded content. */
    public static SlotRule pinned(BlockSpec block) {
        Objects.requireNonNull(block, "block");
        return new SlotRule(block, List.of(), MaterialScope.HOUSE);
    }

    /** One priority tier built from explicit block ids and/or tags; house scope. */
    public static SlotRule list(List<String> ids, List<String> tags) {
        return tiers(List.of(new ListRuleTier(ids, tags)));
    }

    /** One priority tier built from explicit block ids and/or tags with a scope. */
    public static SlotRule list(List<String> ids, List<String> tags, MaterialScope scope) {
        return tiers(List.of(new ListRuleTier(ids, tags)), scope);
    }

    /** Ordered priority tiers sampled once per house. */
    public static SlotRule tiers(List<ListRuleTier> tiers) {
        return tiers(tiers, MaterialScope.HOUSE);
    }

    /** Ordered priority tiers sampled at the requested scope. */
    public static SlotRule tiers(List<ListRuleTier> tiers, MaterialScope scope) {
        Objects.requireNonNull(tiers, "tiers");
        Objects.requireNonNull(scope, "scope");
        if (tiers.isEmpty()) {
            throw new IllegalArgumentException("a tiered rule needs at least one tier");
        }
        return new SlotRule(null, tiers, scope);
    }

    public boolean isPinned() {
        return pinned != null;
    }

    public boolean isTiered() {
        return !tiers.isEmpty();
    }
}