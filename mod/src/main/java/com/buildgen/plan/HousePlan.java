package com.buildgen.plan;

import java.util.List;
import java.util.Objects;
import net.minecraft.core.Direction;

/**
 * A complete house in local coordinates. The plan carries the resolved seed and
 * generator version so a saved seed can be reproduced only against the same
 * generator version and material snapshot.
 *
 * <p>{@code floors} is the number of storeys actually built, not the requested
 * target; {@code notes} carries user-facing statements such as a downgrade from
 * three storeys. Local Y is measured from the ground floor plan level
 * ({@code GroundFloorPlan.floor().floorY()}), so the compiler can shift the
 * whole house to the player's origin without embedding the planning altitude.</p>
 */
public record HousePlan(
        String categoryId,
        String styleId,
        long resolvedSeed,
        int generatorVersion,
        Direction entranceFacing,
        int floors,
        List<String> notes,
        List<BlockIntent> localIntents,
        List<EntityIntent> localEntities) {
    public HousePlan {
        Objects.requireNonNull(categoryId, "categoryId");
        Objects.requireNonNull(styleId, "styleId");
        Objects.requireNonNull(entranceFacing, "entranceFacing");
        Objects.requireNonNull(notes, "notes");
        if (!entranceFacing.getAxis().isHorizontal()) {
            throw new IllegalArgumentException("entranceFacing must be horizontal: " + entranceFacing);
        }
        if (generatorVersion < 1) {
            throw new IllegalArgumentException("generatorVersion must be >= 1");
        }
        if (floors < 1 || floors > RoomProgram.MAX_FLOORS) {
            throw new IllegalArgumentException("floors must be 1.." + RoomProgram.MAX_FLOORS + ": " + floors);
        }
        notes = List.copyOf(notes);
        localIntents = List.copyOf(Objects.requireNonNull(localIntents, "localIntents"));
        localEntities = List.copyOf(localEntities == null ? List.of() : localEntities);
    }

    /** Compatibility constructor for plans without planned entities. */
    public HousePlan(
            String categoryId,
            String styleId,
            long resolvedSeed,
            int generatorVersion,
            Direction entranceFacing,
            int floors,
            List<String> notes,
            List<BlockIntent> localIntents) {
        this(categoryId, styleId, resolvedSeed, generatorVersion, entranceFacing, floors, notes,
                localIntents, List.of());
    }

    /** Convenience for single-storey plans without a downgrade note. */
    public HousePlan(
            String categoryId,
            String styleId,
            long resolvedSeed,
            int generatorVersion,
            Direction entranceFacing,
            List<BlockIntent> localIntents) {
        this(categoryId, styleId, resolvedSeed, generatorVersion, entranceFacing, 1, List.of(),
                localIntents, List.of());
    }
}