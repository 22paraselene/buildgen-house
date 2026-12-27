package com.buildgen.plan;

import java.util.Objects;

/**
 * A block the plan wants at a local position. {@code owner} names the plan
 * component for diagnostics; {@code priority} is only used to resolve two
 * different required states at the same world position. Equal priority then fails.
 *
 * <p>{@code onlyIfReplaceable} marks a replacement-mode-2 intent: it may fill
 * a cell nothing else plans, and the placer writes it only when the world block
 * is replaceable (air, water, lava, plants and other vanilla replaceables).
 * It never displaces a planned block.</p>
 */
public record BlockIntent(LocalPos pos, BlockSpec state, String owner, int priority,
        boolean onlyIfReplaceable) {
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

}
