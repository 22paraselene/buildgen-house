package com.buildgen.style;

import com.buildgen.plan.BlockSpec;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The resolved materials of one house: one preferred block per present
 * {@link MaterialSlot}, its provenance ({@code pinned}, {@code list} or
 * {@code inherit:<slot>}) and the ordered usable pools for tiered slots. This is
 * a per-attempt snapshot; planners and renderers only read the palette.
 */
public final class MaterialPalette {
    /** Ordered usable pools of one tiered slot and the scope used to sample them. */
    public record SlotPlan(List<List<BlockSpec>> tiers, MaterialScope scope) {
        public SlotPlan {
            tiers = tiers.stream().map(List::copyOf).toList();
            Objects.requireNonNull(scope, "scope");
        }
    }

    private final Map<MaterialSlot, BlockSpec> bySlot;
    private final Map<MaterialSlot, String> sources;
    private final Map<MaterialSlot, SlotPlan> plans;

    /** Snapshot assembled from already resolved pools; shared by resolvers and rendering tests. */
    public static MaterialPalette ofPlans(
            Map<MaterialSlot, BlockSpec> bySlot, Map<MaterialSlot, String> sources,
            Map<MaterialSlot, SlotPlan> plans) {
        return new MaterialPalette(bySlot, sources, plans);
    }

    MaterialPalette(
            Map<MaterialSlot, BlockSpec> bySlot, Map<MaterialSlot, String> sources,
            Map<MaterialSlot, SlotPlan> plans) {
        Objects.requireNonNull(bySlot, "bySlot");
        Objects.requireNonNull(sources, "sources");
        Objects.requireNonNull(plans, "plans");
        Map<MaterialSlot, BlockSpec> blocks = new LinkedHashMap<>();
        Map<MaterialSlot, String> provenance = new LinkedHashMap<>();
        for (MaterialSlot slot : MaterialSlot.values()) {
            BlockSpec block = bySlot.get(slot);
            if (block == null) {
                throw new IllegalArgumentException("no material resolved for slot " + slot);
            }
            blocks.put(slot, block);
            provenance.put(slot, sources.getOrDefault(slot, "unknown"));
        }
        for (Map.Entry<MaterialSlot, BlockSpec> entry : bySlot.entrySet()) {
            MaterialSlot slot = entry.getKey();
            if (slot.isStandard() || entry.getValue() == null) {
                // A custom slot with no available candidate is absent, for
                // example curtains without Another Furniture.
                continue;
            }
            blocks.put(slot, entry.getValue());
            provenance.put(slot, sources.getOrDefault(slot, "unknown"));
        }
        this.bySlot = Collections.unmodifiableMap(blocks);
        this.sources = Collections.unmodifiableMap(provenance);
        this.plans = Collections.unmodifiableMap(new LinkedHashMap<>(plans));
    }

    /**
     * Usable candidates in the winning priority tier for this slot: the first
     * non-empty wood/color-filtered pool. Pinned slots and inherited roof slots
     * expose their single block. Sampling is separate and governed by
     * {@link #scope}; callers sample only from this winning pool.
     */
    public List<BlockSpec> candidates(MaterialSlot slot) {
        Objects.requireNonNull(slot, "slot");
        SlotPlan plan = plans.get(slot);
        if (plan != null) {
            for (List<BlockSpec> tier : plan.tiers()) {
                if (!tier.isEmpty()) {
                    return tier;
                }
            }
            BlockSpec resolved = bySlot.get(slot);
            return resolved == null ? List.of() : List.of(resolved);
        }
        BlockSpec block = bySlot.get(slot);
        return block == null ? List.of() : List.of(block);
    }

    /**
     * Every non-empty usable tier in priority order. State compatibility may
     * walk these pools when the sampled block cannot express a token's state.
     */
    public List<List<BlockSpec>> tiers(MaterialSlot slot) {
        Objects.requireNonNull(slot, "slot");
        SlotPlan plan = plans.get(slot);
        if (plan != null) {
            return plan.tiers().stream().filter(tier -> !tier.isEmpty()).toList();
        }
        BlockSpec block = bySlot.get(slot);
        return block == null ? List.of() : List.of(List.of(block));
    }

    /** Sampling scope of a tiered slot; other slots are house-scoped singletons. */
    public MaterialScope scope(MaterialSlot slot) {
        Objects.requireNonNull(slot, "slot");
        SlotPlan plan = plans.get(slot);
        return plan == null ? MaterialScope.HOUSE : plan.scope();
    }

    /** The resolved block of a slot, or null when the slot is absent. */
    public BlockSpec find(MaterialSlot slot) {
        Objects.requireNonNull(slot, "slot");
        return bySlot.get(slot);
    }

    public boolean has(MaterialSlot slot) {
        Objects.requireNonNull(slot, "slot");
        return bySlot.containsKey(slot);
    }

    public BlockSpec require(MaterialSlot slot) {
        Objects.requireNonNull(slot, "slot");
        BlockSpec block = bySlot.get(slot);
        if (block == null) {
            throw new IllegalArgumentException("no material resolved for slot " + slot);
        }
        return block;
    }

    /** How this slot was chosen; useful in diagnostics and snapshot records. */
    public String source(MaterialSlot slot) {
        Objects.requireNonNull(slot, "slot");
        return sources.get(slot);
    }

    public Map<MaterialSlot, BlockSpec> blocks() {
        return bySlot;
    }

    public BlockSpec foundation() {
        return require(MaterialSlot.FOUNDATION);
    }

    public BlockSpec floor() {
        return require(MaterialSlot.FLOOR);
    }

    public BlockSpec wall() {
        return require(MaterialSlot.WALL);
    }

    public BlockSpec cornerPost() {
        return require(MaterialSlot.CORNER_POST);
    }

    public BlockSpec roof() {
        return require(MaterialSlot.ROOF_SURFACE);
    }

    public BlockSpec roofStairs() {
        return require(MaterialSlot.ROOF_STAIRS);
    }

    public BlockSpec roofSlab() {
        return require(MaterialSlot.ROOF_SLAB);
    }

    /** Roof stair material on eave cells; inherits {@link #roofStairs()} when unset. */
    public BlockSpec roofEaveStairs() {
        return require(MaterialSlot.ROOF_EAVE_STAIRS);
    }

    /** Roof stair material on two-wide ridge bodies; inherits {@link #roofStairs()}. */
    public BlockSpec roofRidgeStairs() {
        return require(MaterialSlot.ROOF_RIDGE_STAIRS);
    }

    /** Bottom-slab material on one-wide ridge bodies; inherits {@link #roofSlab()}. */
    public BlockSpec roofRidgeSlab() {
        return require(MaterialSlot.ROOF_RIDGE_SLAB);
    }

    /** Bottom-slab material of a flat roof fragment; inherits {@link #roofSlab()}. */
    public BlockSpec roofFlatSlab() {
        return require(MaterialSlot.ROOF_FLAT_SLAB);
    }

    /** Full block where opposite eaves meet; inherits {@link #roof()}. */
    public BlockSpec roofSeamBlock() {
        return require(MaterialSlot.ROOF_SEAM_BLOCK);
    }

    public BlockSpec glass() {
        return require(MaterialSlot.GLASS);
    }

    public BlockSpec door() {
        return require(MaterialSlot.DOOR);
    }

    public BlockSpec stairs() {
        return require(MaterialSlot.STAIRS);
    }

    public BlockSpec slab() {
        return require(MaterialSlot.SLAB);
    }

    public BlockSpec ladder() {
        return require(MaterialSlot.LADDER);
    }

    public BlockSpec fence() {
        return require(MaterialSlot.FENCE);
    }

    public BlockSpec glassPane() {
        return require(MaterialSlot.GLASS_PANE);
    }

    public BlockSpec valleyMarker() {
        return require(MaterialSlot.VALLEY_MARKER);
    }

    public BlockSpec chimneyBrick() {
        return require(MaterialSlot.CHIMNEY_BRICK);
    }

    public BlockSpec chimneyFloor() {
        return require(MaterialSlot.CHIMNEY_FLOOR);
    }

    public BlockSpec campfire() {
        return require(MaterialSlot.CAMPFIRE);
    }

    public BlockSpec hay() {
        return require(MaterialSlot.HAY);
    }

    public BlockSpec chimneyStairs() {
        return require(MaterialSlot.CHIMNEY_STAIRS);
    }

    public BlockSpec chimneySlab() {
        return require(MaterialSlot.CHIMNEY_SLAB);
    }
}
