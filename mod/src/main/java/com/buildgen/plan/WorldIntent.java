package com.buildgen.plan;

import java.util.Objects;

/**
 * A block intent after the local-to-world transform. {@code onlyIfReplaceable}
 * keeps a replacement-mode-2 intent from displacing planned blocks and makes
 * the placer write it only over vanilla replaceable world blocks.
 *
 * <p>{@code lootTable} carries the container loot table id and {@code lootSeed}
 * the already-derived per-container seed. The seed is
 * {@code SeedResolver.lootSeed(buildingSeed, x, y, z)} for the final world
 * position, so rotation and translation re-derive it from the
 * plan seed and the new coordinate.</p>
 */
public record WorldIntent(GridPos pos, BlockSpec state, String owner, int priority,
        boolean onlyIfReplaceable, String lootTable, long lootSeed, boolean extendDown) {
    public WorldIntent(GridPos pos, BlockSpec state, String owner, int priority,
            boolean onlyIfReplaceable, String lootTable, long lootSeed) {
        this(pos, state, owner, priority, onlyIfReplaceable, lootTable, lootSeed, false);
    }
    public WorldIntent(GridPos pos, BlockSpec state, String owner, int priority,
            boolean onlyIfReplaceable, String lootTable) {
        this(pos, state, owner, priority, onlyIfReplaceable, lootTable, 0L);
    }

    public WorldIntent(GridPos pos, BlockSpec state, String owner, int priority,
            boolean onlyIfReplaceable) {
        this(pos, state, owner, priority, onlyIfReplaceable, "", 0L);
    }

    public WorldIntent(GridPos pos, BlockSpec state, String owner, int priority) {
        this(pos, state, owner, priority, false, "", 0L);
    }

    public WorldIntent {
        Objects.requireNonNull(pos, "pos");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(owner, "owner");
        lootTable = lootTable == null ? "" : lootTable;
        if (lootTable.isEmpty()) {
            lootSeed = 0L;
        }
        if (owner.isBlank()) {
            throw new IllegalArgumentException("owner must not be blank");
        }
        if (priority < 0) {
            throw new IllegalArgumentException("priority must be >= 0");
        }
    }

    public boolean hasLootTable() {
        return !lootTable.isEmpty();
    }
}
