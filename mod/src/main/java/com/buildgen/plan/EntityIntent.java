package com.buildgen.plan;

import java.util.Objects;
import net.minecraft.core.Direction;

/**
 * One planned entity spawn in house-local coordinates. {@code pos} is the
 * integer standing foot cell; the world placer centers the entity at
 * {@code (x + 0.5, y, z + 0.5)} and rotates {@code facing} through
 * {@link Orientation}.
 */
public record EntityIntent(
        LocalPos pos,
        String entityId,
        Direction facing,
        String owner,
        boolean persistent,
        boolean baby,
        String variant) {
    public EntityIntent {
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
