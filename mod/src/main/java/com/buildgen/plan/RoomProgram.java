package com.buildgen.plan;

import java.util.List;
import java.util.Objects;

/**
 * Immutable room program for one house attempt. Required/optional order is the
 * placement order. Which types are required belongs to the
 * {@link BuildingBlueprint}; a program only carries the resulting requests, so
 * a non-residential function can require a different room set.
 *
 * <p>A storey is five rows including its floor slab, which leaves four clear
 * rows above it. The slab counts inside the storey, so no taller storey is
 * generated.</p>
 */
public record RoomProgram(
        int targetFloors,
        HouseSize size,
        int storeyHeight,
        List<RoomRequest> required,
        List<RoomRequest> optional) {

    /**
     * Default storey height used by tests and fixed programs: five rows, which
     * leaves four clear rows above the floor slab.
     */
    public static final int DEFAULT_STOREY_HEIGHT = 5;

    public RoomProgram(int targetFloors, HouseSize size, List<RoomRequest> required, List<RoomRequest> optional) {
        this(targetFloors, size, DEFAULT_STOREY_HEIGHT, required, optional);
    }

    public RoomProgram {
        if (targetFloors < 1 || targetFloors > 3) {
            throw new IllegalArgumentException("targetFloors must be 1..3: " + targetFloors);
        }
        if (storeyHeight != DEFAULT_STOREY_HEIGHT) {
            throw new IllegalArgumentException(
                    "storeyHeight must be " + DEFAULT_STOREY_HEIGHT + ": " + storeyHeight);
        }
        Objects.requireNonNull(size, "size");
        required = List.copyOf(Objects.requireNonNull(required, "required"));
        optional = List.copyOf(Objects.requireNonNull(optional, "optional"));

        for (RoomRequest request : required) {
            Objects.requireNonNull(request, "required request");
            if (!request.required()) {
                throw new IllegalArgumentException(
                        "required list contains optional request " + request.type());
            }
        }
        for (RoomRequest request : optional) {
            Objects.requireNonNull(request, "optional request");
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