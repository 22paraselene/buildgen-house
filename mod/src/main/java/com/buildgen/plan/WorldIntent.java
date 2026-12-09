package com.buildgen.plan;

import java.util.Objects;

/**
 * A block intent after the local-to-world transform. {@code onlyIfAir} keeps
 * decoration from replacing a planned block or a non-air world block.
 */
public record WorldIntent(GridPos pos, BlockSpec state, String owner, int priority,
        boolean onlyIfAir) {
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