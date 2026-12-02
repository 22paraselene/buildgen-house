package com.buildgen.plan;

import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable room program for one house attempt. Required/optional order is the
 * placement order; a required type must appear at least once.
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

        Set<RoomType> requiredTypes = EnumSet.noneOf(RoomType.class);
        for (RoomRequest request : required) {
            requiredTypes.add(request.type());
        }
        for (RoomType type : List.of(
                RoomType.LIVING,
                RoomType.KITCHEN,
                RoomType.BATHROOM,
                RoomType.BEDROOM)) {
            if (!requiredTypes.contains(type)) {
                throw new IllegalArgumentException("required type missing: " + type);
            }
        }
    }

    /** Free interior rows above the floor slab. */
    public int clearHeight() {
        return storeyHeight - 1;
    }
}