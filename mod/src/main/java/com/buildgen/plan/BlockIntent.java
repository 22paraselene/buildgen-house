package com.buildgen.plan;

import java.util.Objects;

/**
 * A block the plan wants at a local position. {@code owner} names the plan
 * component for diagnostics; {@code priority} is only used to resolve two
 * different states at the same world position. Equal priority is an error.
 */
public record BlockIntent(LocalPos pos, BlockSpec state, String owner, int priority) {
    public BlockIntent {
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