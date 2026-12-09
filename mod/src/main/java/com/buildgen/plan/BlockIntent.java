package com.buildgen.plan;

import java.util.Objects;

/**
 * A block the plan wants at a local position. {@code owner} names the plan
 * component for diagnostics; {@code priority} is only used to resolve two
 * different states at the same world position. Equal priority is an error.
 *
 * <p>{@code onlyIfAir} marks decoration: it may fill a cell nothing else wants,
 * but never replaces a planned block or a non-air block already in the world.
 * Use {@link #airOnly()} to derive one from a normal intent.</p>
 */
public record BlockIntent(LocalPos pos, BlockSpec state, String owner, int priority,
        boolean onlyIfAir) {
    public BlockIntent(LocalPos pos, BlockSpec state, String owner, int priority) {
        this(pos, state, owner, priority, false);
    }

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

    /** The same intent marked "air only": it never replaces anything. */
    public BlockIntent airOnly() {
        return new BlockIntent(pos, state, owner, priority, true);
    }
}