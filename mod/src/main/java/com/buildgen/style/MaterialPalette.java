package com.buildgen.style;

import com.buildgen.plan.BlockSpec;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The resolved materials of one house: one block per {@link MaterialSlot} plus
 * the provenance of each choice ({@code pinned}, {@code tag:<id>} or
 * {@code fallback}). This is a per-attempt snapshot; the planner reads slots
 * from here and never knows which style or tag produced them.
 */
public final class MaterialPalette {
    private final Map<MaterialSlot, BlockSpec> bySlot;
    private final Map<MaterialSlot, String> sources;
    private final Map<MaterialSlot, List<BlockSpec>> pools;
    private final Map<MaterialSlot, BlockSpec> fallbacks;

    public MaterialPalette(
            Map<MaterialSlot, BlockSpec> bySlot, Map<MaterialSlot, String> sources) {
        this(bySlot, sources, Map.of());
    }

    public MaterialPalette(
            Map<MaterialSlot, BlockSpec> bySlot, Map<MaterialSlot, String> sources,
            Map<MaterialSlot, List<BlockSpec>> listPools) {
        this(bySlot, sources, listPools, Map.of());
    }

    public MaterialPalette(
            Map<MaterialSlot, BlockSpec> bySlot, Map<MaterialSlot, String> sources,
            Map<MaterialSlot, List<BlockSpec>> listPools,
            Map<MaterialSlot, BlockSpec> fallbacks) {
        Objects.requireNonNull(bySlot, "bySlot");
        Objects.requireNonNull(sources, "sources");
        Objects.requireNonNull(listPools, "listPools");
        Objects.requireNonNull(fallbacks, "fallbacks");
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
                // A custom slot without a fallback is absent when no candidate
                // is available (for example curtains without Another Furniture).
                continue;
            }
            blocks.put(slot, entry.getValue());
            provenance.put(slot, sources.getOrDefault(slot, "unknown"));
        }
        this.bySlot = Collections.unmodifiableMap(blocks);
        this.sources = Collections.unmodifiableMap(provenance);
        Map<MaterialSlot, List<BlockSpec>> poolCopy = new LinkedHashMap<>();
        for (Map.Entry<MaterialSlot, List<BlockSpec>> entry : listPools.entrySet()) {
            poolCopy.put(entry.getKey(), List.copyOf(entry.getValue()));
        }
        this.pools = Collections.unmodifiableMap(poolCopy);
        Map<MaterialSlot, BlockSpec> fallbackCopy = new LinkedHashMap<>();
        for (Map.Entry<MaterialSlot, BlockSpec> entry : fallbacks.entrySet()) {
            if (entry.getValue() != null) {
                fallbackCopy.put(entry.getKey(), entry.getValue());
            }
        }
        this.fallbacks = Collections.unmodifiableMap(fallbackCopy);
    }

    /**
     * The filtered candidates of a slot: a {@code list} slot exposes its whole
     * wood/color-aware pool; any other slot exposes its single resolved block
     * (empty when absent). Cabinet rendering samples this pool per cell and
     * {@code RANDOM} tokens sample it per grid cell; state resolution also
     * scans it for an alternative that supports a token's requested shape.
     * Ordinary templates use {@link #find} instead, the unified choice.
     */
    public List<BlockSpec> randomCandidates(MaterialSlot slot) {
        Objects.requireNonNull(slot, "slot");
        List<BlockSpec> pool = pools.get(slot);
        if (pool != null) {
            return pool;
        }
        BlockSpec block = bySlot.get(slot);
        return block == null ? List.of() : List.of(block);
    }

    /** The resolved block of a slot, or null when the slot is absent. */
    public BlockSpec find(MaterialSlot slot) {
        Objects.requireNonNull(slot, "slot");
        return bySlot.get(slot);
    }

    /**
     * The configured fallback of a slot, even when a candidate was available.
     * State resolution uses it when the selected block cannot express a token's
     * semantic state. Null when the rule declares no fallback.
     */
    public BlockSpec fallback(MaterialSlot slot) {
        Objects.requireNonNull(slot, "slot");
        return fallbacks.get(slot);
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
