package com.buildgen.plan;

import java.util.List;
import java.util.Objects;

/**
 * Immutable room program for one house attempt. Required/optional order is the
 * placement order. Which types are required belongs to the
 * {@link BuildingBlueprint}; a program only carries the resulting requests, so
 * a non-residential function can require a different room set.
 *
 * <p>The floor slab counts inside the storey. Only multi-storey programs
 * must match the rise of the registered stair templates.</p>
 */
public record RoomProgram(
        int targetFloors,
        int storeyHeight,
        List<RoomRequest> required,
        List<RoomRequest> optional) {

    /**
     * Default storey height used by tests and fixed programs: five rows, which
     * leaves four clear rows above the floor slab.
     */
    public static final int DEFAULT_STOREY_HEIGHT = 5;
    public static final int MAX_FLOORS = 8;

    /** Leave room for the floor, two clear door rows and a roof above the storey. */
    public static String heightProblem(int floors, int height) {
        if (height < 3 || height >= (1 << net.minecraft.core.BlockPos.PACKED_Y_LENGTH)) {
            return "storeyHeight must leave two clear rows and fit the world height: " + height;
        }
        if (floors > 1 && height != DEFAULT_STOREY_HEIGHT) {
            return "storeyHeight must be " + DEFAULT_STOREY_HEIGHT
                    + " for the current stair templates, got " + height;
        }
        return null;
    }

    public RoomProgram(int targetFloors, List<RoomRequest> required, List<RoomRequest> optional) {
        this(targetFloors, DEFAULT_STOREY_HEIGHT, required, optional);
    }

    public RoomProgram {
        if (targetFloors < 1 || targetFloors > MAX_FLOORS) {
            throw new IllegalArgumentException("targetFloors must be 1.." + MAX_FLOORS + ": " + targetFloors);
        }
        String problem = heightProblem(targetFloors, storeyHeight);
        if (problem != null) {
            throw new IllegalArgumentException(problem);
        }
        required = List.copyOf(Objects.requireNonNull(required, "required"));
        optional = List.copyOf(Objects.requireNonNull(optional, "optional"));

        for (RoomRequest request : required) {
            if (!request.required()) {
                throw new IllegalArgumentException(
                        "required list contains optional request " + request.type());
            }
        }
        for (RoomRequest request : optional) {
            if (request.required()) {
                throw new IllegalArgumentException(
                        "optional list contains required request " + request.type());
            }
        }

        if (required.isEmpty()) {
            throw new IllegalArgumentException("a room program needs at least one required room");
        }
    }

    /** Free interior rows above the floor slab. */
    public int clearHeight() {
        return storeyHeight - 1;
    }
}
