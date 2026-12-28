package com.buildgen.plan;

import com.buildgen.config.ComponentRule;
import com.buildgen.config.RoomDimensionsConfig;
import com.buildgen.config.RoomStructureRef;
import com.buildgen.config.RoofConfig;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Data for one building function: storey weights, required/optional room
 * entries with their stable config identity, and the component/roof policy.
 * A farmhouse and a smithy share the same planner; they differ by a blueprint
 * plus a style package, not by another generator class.
 */
public record BuildingBlueprint(
        String id,
        int storeyHeight,
        List<FloorWeight> floorWeights,
        List<RequiredRoomRule> requiredRooms,
        List<OptionalRoomRule> optionalRooms,
        Map<String, ComponentRule> components,
        RoofConfig roof,
        RoomStructureRef roomStructure) {

    public record FloorWeight(int floors, int weight) {
        public FloorWeight {
            if (floors < 1 || floors > RoomProgram.MAX_FLOORS) {
                throw new IllegalArgumentException("floors must be 1.." + RoomProgram.MAX_FLOORS + ": " + floors);
            }
            if (weight <= 0) {
                throw new IllegalArgumentException("floor weight must be positive: " + weight);
            }
        }
    }

    public record RequiredRoomRule(
            String configRoomId,
            int copyIndex,
            RoomType type,
            Map<String, ComponentRule> components,
            RoomStructureRef roomStructure,
            RoomDimensionsConfig dimensions,
            Set<Integer> targetFloors,
            Boolean publicSpace) {
        public RequiredRoomRule {
            if (configRoomId == null || configRoomId.isBlank()) {
                throw new IllegalArgumentException("required room id must not be blank");
            }
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(dimensions, "dimensions");
            components = Map.copyOf(Objects.requireNonNull(components, "components"));
            roomStructure = roomStructure == null ? RoomStructureRef.DEFAULT : roomStructure;
            targetFloors = Set.copyOf(targetFloors == null ? Set.of() : targetFloors);
            for (int floors : targetFloors) {
                if (floors < 1 || floors > RoomProgram.MAX_FLOORS) {
                    throw new IllegalArgumentException("room targetFloors must be 1.." + RoomProgram.MAX_FLOORS);
                }
            }
        }

        public RequiredRoomRule(String configRoomId, int copyIndex, RoomType type,
                Map<String, ComponentRule> components, RoomStructureRef roomStructure,
                RoomDimensionsConfig dimensions) {
            this(configRoomId, copyIndex, type, components, roomStructure, dimensions,
                    Set.of(), null);
        }

        public boolean appliesTo(int floors) {
            return targetFloors.isEmpty() || targetFloors.contains(floors);
        }
    }

    /** Optional room probability is evaluated per copy. */
    public record OptionalRoomRule(
            String configRoomId,
            RoomType type,
            int chance,
            int maxCount,
            Map<String, ComponentRule> components,
            RoomStructureRef roomStructure,
            RoomDimensionsConfig dimensions,
            Set<Integer> targetFloors,
            Boolean publicSpace) {
        public OptionalRoomRule {
            if (configRoomId == null || configRoomId.isBlank()) {
                throw new IllegalArgumentException("optional room id must not be blank");
            }
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(dimensions, "dimensions");
            if (chance <= 0 || chance > 100) {
                throw new IllegalArgumentException("optional chance must be 1..100: " + chance);
            }
            if (maxCount < 1) {
                throw new IllegalArgumentException("optional maxCount must be >= 1: " + maxCount);
            }
            components = Map.copyOf(Objects.requireNonNull(components, "components"));
            roomStructure = roomStructure == null ? RoomStructureRef.DEFAULT : roomStructure;
            targetFloors = Set.copyOf(targetFloors == null ? Set.of() : targetFloors);
            for (int floors : targetFloors) {
                if (floors < 1 || floors > RoomProgram.MAX_FLOORS) {
                    throw new IllegalArgumentException("optional room targetFloors must be 1.." + RoomProgram.MAX_FLOORS);
                }
            }
        }

        public boolean appliesTo(int floors) {
            return targetFloors.isEmpty() || targetFloors.contains(floors);
        }
    }

    public BuildingBlueprint {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(floorWeights, "floorWeights");
        Objects.requireNonNull(requiredRooms, "requiredRooms");
        Objects.requireNonNull(optionalRooms, "optionalRooms");
        Objects.requireNonNull(components, "components");
        Objects.requireNonNull(roof, "roof");
        roomStructure = roomStructure == null ? RoomStructureRef.DEFAULT : roomStructure;
        if (id.isBlank()) {
            throw new IllegalArgumentException("blueprint id must not be blank");
        }
        if (storeyHeight < 1) {
            throw new IllegalArgumentException("storeyHeight must be positive: " + storeyHeight);
        }
        floorWeights = List.copyOf(floorWeights);
        requiredRooms = List.copyOf(requiredRooms);
        optionalRooms = List.copyOf(optionalRooms);
        components = Map.copyOf(components);
        if (floorWeights.isEmpty()) {
            throw new IllegalArgumentException("blueprint " + id + " needs floor weights");
        }
        int floorTotal = floorWeights.stream().mapToInt(FloorWeight::weight).sum();
        if (floorTotal != 100) {
            throw new IllegalArgumentException(
                    "blueprint " + id + " floor weights must sum to 100: " + floorTotal);
        }
        if (requiredRooms.isEmpty()) {
            throw new IllegalArgumentException("blueprint " + id + " needs required rooms");
        }
        if (requiredRooms.stream().noneMatch(rule -> rule.type() == RoomType.LIVING)) {
            throw new IllegalArgumentException(
                    "blueprint " + id + " needs a LIVING room to anchor the entrance");
        }
        record Instance(String id, int copy) {}
        Set<Instance> seenRoomIds = new HashSet<>();
        for (RequiredRoomRule rule : requiredRooms) {
            Objects.requireNonNull(rule, "required room");
            if (!rule.type().isProgramRoom() && rule.type() != RoomType.ENTRY_HALL) {
                throw new IllegalArgumentException(
                        "blueprint " + id + " cannot require circulation type " + rule.type());
            }
            if (!seenRoomIds.add(new Instance(rule.configRoomId(), rule.copyIndex()))) {
                throw new IllegalArgumentException(
                        "blueprint " + id + " has duplicate room id " + rule.configRoomId());
            }
            if (rule.copyIndex() < 0) {
                throw new IllegalArgumentException("room copy index must be >= 0");
            }
        }
    }

    public BuildingBlueprint(String id, int storeyHeight, List<FloorWeight> floorWeights,
            List<RequiredRoomRule> requiredRooms,
            List<OptionalRoomRule> optionalRooms, Map<String, ComponentRule> components,
            RoofConfig roof) {
        this(id, storeyHeight, floorWeights, requiredRooms, optionalRooms,
                components, roof, RoomStructureRef.DEFAULT);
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

}
