package com.buildgen.plan;

import java.util.Objects;

/**
 * A block intent after the local-to-world transform. {@code onlyIfReplaceable}
 * keeps a replacement-mode-2 intent from displacing planned blocks and makes
 * the placer write it only over vanilla replaceable world blocks.
 */
public record WorldIntent(GridPos pos, BlockSpec state, String owner, int priority,
        boolean onlyIfReplaceable) {
    public WorldIntent(GridPos pos, BlockSpec state, String owner, int priority) {
        this(pos, state, owner, priority, false);
    }

    public WorldIntent {
        Objects.requireNonNull(pos, "pos");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(owner, "owner");
        if (owner.isBlank()) {
            throw new IllegalArgumentException("owner must not be blank");
        }
        if (priority < 0) {
            throw new IllegalArgumentException("priority must be >= 0");
        }
    }
}
