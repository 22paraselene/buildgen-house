package com.buildgen.plan;

import java.util.Objects;
import net.minecraft.core.Direction;

/**
 * A planned entity spawn after the local-to-world transform. {@code entitySeed}
 * is derived from the resolved building seed and final world position so
 * translation and rotation preserve deterministic traits (variants, age, etc.).
 */
public record WorldEntityIntent(
        GridPos pos,
        String entityId,
        Direction facing,
        String owner,
        boolean persistent,
        boolean baby,
        String variant,
        long entitySeed) {
    public WorldEntityIntent {
        Objects.requireNonNull(pos, "pos");
        Objects.requireNonNull(entityId, "entityId");
        Objects.requireNonNull(facing, "facing");
        Objects.requireNonNull(owner, "owner");
        if (entityId.isBlank()) {
            throw new IllegalArgumentException("entityId must not be blank");
        }
        if (!facing.getAxis().isHorizontal()) {
            throw new IllegalArgumentException("entity facing must be horizontal: " + facing);
        }
        if (owner.isBlank()) {
            throw new IllegalArgumentException("owner must not be blank");
        }
        variant = variant == null ? "" : variant;
    }
}
