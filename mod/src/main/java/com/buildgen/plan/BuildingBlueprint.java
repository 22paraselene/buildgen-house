package com.buildgen.plan;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Data for one building function: how many storeys and which size it rolls,
 * which rooms it always needs, and which optional rooms it may add. A farmhouse
 * and a smithy share the same planner; they differ by a blueprint plus a style
 * package, not by another generator class.
 *
 * <p>Weights are percentages and each list must sum to 100, so the selection is
 * stable across versions. {@code requiredRooms} may repeat a type when a
 * function needs two of one room; {@code LIVING} is mandatory because the
 * entrance anchors the door graph in it.</p>
 */
public record BuildingBlueprint(
        String id,
        int storeyHeight,
        List<FloorWeight> floorWeights,
        List<SizeWeight> sizeWeights,
        List<RoomType> requiredRooms,
        List<OptionalRoomRule> optionalRooms) {

    public record FloorWeight(int floors, int weight) {
        public FloorWeight {
            if (floors < 1 || floors > 3) {
                throw new IllegalArgumentException("floors must be 1..3: " + floors);
            }
            if (weight <= 0) {
                throw new IllegalArgumentException("floor weight must be positive: " + weight);
            }
        }
    }

    public record SizeWeight(HouseSize size, int weight) {
        public SizeWeight {
            Objects.requireNonNull(size, "size");
            if (weight <= 0) {
                throw new IllegalArgumentException("size weight must be positive: " + weight);
            }
        }
    }

    /**
     * One optional room rule. {@code weight} is the percent chance the rule adds
     * a room, {@code maxCount} caps how many copies it may add, and
     * {@code sizes} limits the rule to those house buckets (empty = all).
     */
    public record OptionalRoomRule(
            RoomType type, int weight, int maxCount, Set<HouseSize> sizes) {
        public OptionalRoomRule {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(sizes, "sizes");
            if (weight <= 0 || weight > 100) {
                throw new IllegalArgumentException("optional weight must be 1..100: " + weight);
            }
            if (maxCount < 1) {
                throw new IllegalArgumentException("optional maxCount must be >= 1: " + maxCount);
            }
            sizes = Set.copyOf(sizes);
        }

        public OptionalRoomRule(RoomType type, int weight, int maxCount) {
            this(type, weight, maxCount, Set.of());
        }

        public boolean appliesTo(HouseSize size) {
            return sizes.isEmpty() || sizes.contains(size);
        }
    }

    public BuildingBlueprint {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(floorWeights, "floorWeights");
        Objects.requireNonNull(sizeWeights, "sizeWeights");
        Objects.requireNonNull(requiredRooms, "requiredRooms");
        Objects.requireNonNull(optionalRooms, "optionalRooms");
        if (id.isBlank()) {
            throw new IllegalArgumentException("blueprint id must not be blank");
        }
        if (storeyHeight < 1) {
            throw new IllegalArgumentException("storeyHeight must be positive: " + storeyHeight);
        }
        floorWeights = List.copyOf(floorWeights);
        sizeWeights = List.copyOf(sizeWeights);
        requiredRooms = List.copyOf(requiredRooms);
        optionalRooms = List.copyOf(optionalRooms);
        if (floorWeights.isEmpty() || sizeWeights.isEmpty()) {
            throw new IllegalArgumentException("blueprint " + id + " needs floor and size weights");
        }
        int floorTotal = floorWeights.stream().mapToInt(FloorWeight::weight).sum();
        if (floorTotal != 100) {
            throw new IllegalArgumentException(
                    "blueprint " + id + " floor weights must sum to 100: " + floorTotal);
        }
        int sizeTotal = sizeWeights.stream().mapToInt(SizeWeight::weight).sum();
        if (sizeTotal != 100) {
            throw new IllegalArgumentException(
                    "blueprint " + id + " size weights must sum to 100: " + sizeTotal);
        }
        if (requiredRooms.isEmpty()) {
            throw new IllegalArgumentException("blueprint " + id + " needs required rooms");
        }
        if (!requiredRooms.contains(RoomType.LIVING)) {
            throw new IllegalArgumentException(
                    "blueprint " + id + " needs a LIVING room to anchor the entrance");
        }
        Set<RoomType> seenRequired = new HashSet<>();
        for (RoomType type : requiredRooms) {
            Objects.requireNonNull(type, "required room");
            if (type == RoomType.CORRIDOR || type == RoomType.ENTRY_HALL
                    || type == RoomType.PORCH || type == RoomType.BALCONY) {
                throw new IllegalArgumentException(
                        "blueprint " + id + " cannot require circulation type " + type);
            }
            seenRequired.add(type);
        }
    }

    /** Picks the target floor count for a percent roll in {@code [0, 100)}. */
    public int chooseFloors(int percentRoll) {
        int roll = Math.floorMod(percentRoll, 100);
        int cumulative = 0;
        for (FloorWeight weight : floorWeights) {
            cumulative += weight.weight();
            if (roll < cumulative) {
                return weight.floors();
            }
        }
        throw new IllegalStateException("floor weights do not cover roll " + percentRoll);
    }

    /** Picks the house size for a percent roll in {@code [0, 100)}. */
    public HouseSize chooseSize(int percentRoll) {
        int roll = Math.floorMod(percentRoll, 100);
        int cumulative = 0;
        for (SizeWeight weight : sizeWeights) {
            cumulative += weight.weight();
            if (roll < cumulative) {
                return weight.size();
            }
        }
        throw new IllegalStateException("size weights do not cover roll " + percentRoll);
    }
}