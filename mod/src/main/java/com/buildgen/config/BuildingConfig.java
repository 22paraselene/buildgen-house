package com.buildgen.config;

import com.buildgen.plan.BuildingBlueprint;
import com.buildgen.plan.HouseSize;
import com.buildgen.plan.RoomProgram;
import com.buildgen.plan.RoomType;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Structure configuration of one building function: how many storeys and which
 * size it rolls, which rooms it requires or may add, which roof implementation
 * it names and which components it attaches. It never names a block: the
 * {@code styleId} points at a material config and the {@code contentId} points
 * at a content config.
 *
 * <p>The runtime {@link BuildingBlueprint} is derived from here, so the data can
 * move to a datapack without the planner noticing.</p>
 */
public record BuildingConfig(
        String id,
        String category,
        String styleId,
        String contentId,
        String roofKind,
        List<FloorChoice> floors,
        List<SizeChoice> sizes,
        List<RoomCount> requiredRooms,
        List<OptionalRoom> optionalRooms,
        List<ComponentConfig> components) {

    public record FloorChoice(int floors, int weight) {
        public FloorChoice {
            if (floors < 1 || floors > 3) {
                throw new ConfigException("floor count must be 1..3: " + floors);
            }
            if (weight <= 0) {
                throw new ConfigException("floor weight must be positive: " + weight);
            }
        }
    }

    public record SizeChoice(HouseSize size, int weight) {
        public SizeChoice {
            Objects.requireNonNull(size, "size");
            if (weight <= 0) {
                throw new ConfigException("size weight must be positive: " + weight);
            }
        }
    }

    public record RoomCount(RoomType type, int count, Map<String, Integer> components) {
        public RoomCount {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(components, "components");
            if (count < 1 || count > 8) {
                throw new ConfigException("room count must be 1..8: " + count);
            }
            components = componentChances(components);
        }

        public RoomCount(RoomType type, int count) {
            this(type, count, Map.of());
        }
    }

    public record OptionalRoom(
            RoomType type, int weight, int maxCount, Set<HouseSize> sizes,
            Map<String, Integer> components) {
        public OptionalRoom {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(sizes, "sizes");
            Objects.requireNonNull(components, "components");
            if (weight <= 0 || weight > 100) {
                throw new ConfigException("optional room weight must be 1..100: " + weight);
            }
            if (maxCount < 1) {
                throw new ConfigException("optional room maxCount must be >= 1: " + maxCount);
            }
            sizes = Set.copyOf(sizes);
            components = componentChances(components);
        }

        public OptionalRoom(RoomType type, int weight, int maxCount, Set<HouseSize> sizes) {
            this(type, weight, maxCount, sizes, Map.of());
        }
    }

    public record ComponentConfig(String id, Map<String, String> parameters) {
        public ComponentConfig {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(parameters, "parameters");
            if (id.isBlank()) {
                throw new ConfigException("component id must not be blank");
            }
            parameters = Collections.unmodifiableMap(new LinkedHashMap<>(parameters));
        }
    }

    public BuildingConfig {
        requireId(id, "building config id");
        requireId(category, "category");
        requireId(styleId, "style reference");
        requireId(contentId, "content reference");
        requireId(roofKind, "roof kind");
        Objects.requireNonNull(floors, "floors");
        Objects.requireNonNull(sizes, "sizes");
        Objects.requireNonNull(requiredRooms, "requiredRooms");
        Objects.requireNonNull(optionalRooms, "optionalRooms");
        Objects.requireNonNull(components, "components");
        if (!ComponentCatalog.supportsRoofKind(roofKind)) {
            throw new ConfigException("unknown roof kind '" + roofKind + "'; supported: "
                    + ComponentCatalog.roofKinds());
        }
        floors = List.copyOf(floors);
        sizes = List.copyOf(sizes);
        requiredRooms = List.copyOf(requiredRooms);
        optionalRooms = List.copyOf(optionalRooms);
        components = List.copyOf(components);
        if (floors.isEmpty() || sizes.isEmpty()) {
            throw new ConfigException("building config '" + id + "' needs floor and size choices");
        }
        if (floors.stream().mapToInt(FloorChoice::weight).sum() != 100) {
            throw new ConfigException("building config '" + id + "' floor weights must sum to 100");
        }
        if (sizes.stream().mapToInt(SizeChoice::weight).sum() != 100) {
            throw new ConfigException("building config '" + id + "' size weights must sum to 100");
        }
        if (requiredRooms.isEmpty()) {
            throw new ConfigException("building config '" + id + "' needs required rooms");
        }
        boolean hasLiving = requiredRooms.stream().anyMatch(room -> room.type() == RoomType.LIVING);
        if (!hasLiving) {
            throw new ConfigException(
                    "building config '" + id + "' needs a LIVING room to anchor the entrance");
        }
        for (ComponentConfig component : components) {
            if (!ComponentCatalog.supportsComponent(component.id())) {
                throw new ConfigException("unknown component '" + component.id()
                        + "'; supported: " + ComponentCatalog.componentIds());
            }
        }
    }

    /**
     * Room-level component chances (component id to percent). They bind a
     * component to room types through the building config, so another style or
     * building can simply omit them instead of inheriting a hardcoded chimney.
     */
    static Map<String, Integer> componentChances(Map<String, Integer> components) {
        Map<String, Integer> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> entry : components.entrySet()) {
            String id = entry.getKey();
            Integer chance = entry.getValue();
            if (id == null || id.isBlank()) {
                throw new ConfigException("room component id must not be blank");
            }
            if (!ComponentCatalog.supportsComponent(id)) {
                throw new ConfigException("unknown room component '" + id
                        + "'; supported: " + ComponentCatalog.componentIds());
            }
            if (chance == null || chance <= 0 || chance > 100) {
                throw new ConfigException(
                        "room component chance must be 1..100: " + id + "=" + chance);
            }
            copy.put(id, chance);
        }
        return Collections.unmodifiableMap(copy);
    }

    /** Component chances per room type over all room rules of this building. */
    public Map<RoomType, Map<String, Integer>> roomComponentChances() {
        Map<RoomType, Map<String, Integer>> merged = new java.util.EnumMap<>(RoomType.class);
        for (RoomCount room : requiredRooms) {
            mergeChances(merged, room.type(), room.components());
        }
        for (OptionalRoom room : optionalRooms) {
            mergeChances(merged, room.type(), room.components());
        }
        return Collections.unmodifiableMap(merged);
    }

    private static void mergeChances(
            Map<RoomType, Map<String, Integer>> merged,
            RoomType type,
            Map<String, Integer> chances) {
        if (chances.isEmpty()) {
            return;
        }
        Map<String, Integer> existing = merged.computeIfAbsent(
                type, ignored -> new LinkedHashMap<>());
        for (Map.Entry<String, Integer> entry : chances.entrySet()) {
            existing.merge(entry.getKey(), entry.getValue(), Math::max);
        }
    }

    private static void requireId(String value, String what) {
        if (value == null || value.isBlank()) {
            throw new ConfigException(what + " must not be blank");
        }
    }

    /** Projects the structure config onto the runtime blueprint record. */
    public BuildingBlueprint toBlueprint() {
        List<BuildingBlueprint.FloorWeight> floorWeights = new ArrayList<>();
        for (FloorChoice choice : floors) {
            floorWeights.add(new BuildingBlueprint.FloorWeight(choice.floors(), choice.weight()));
        }
        List<BuildingBlueprint.SizeWeight> sizeWeights = new ArrayList<>();
        for (SizeChoice choice : sizes) {
            sizeWeights.add(new BuildingBlueprint.SizeWeight(choice.size(), choice.weight()));
        }
        List<RoomType> required = new ArrayList<>();
        for (RoomCount room : requiredRooms) {
            for (int copy = 0; copy < room.count(); copy++) {
                required.add(room.type());
            }
        }
        List<BuildingBlueprint.OptionalRoomRule> optional = new ArrayList<>();
        for (OptionalRoom room : optionalRooms) {
            optional.add(new BuildingBlueprint.OptionalRoomRule(
                    room.type(), room.weight(), room.maxCount(), room.sizes()));
        }
        return new BuildingBlueprint(
                id,
                RoomProgram.DEFAULT_STOREY_HEIGHT,
                floorWeights,
                sizeWeights,
                required,
                optional);
    }
}