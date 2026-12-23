package com.buildgen.config;

import com.buildgen.plan.BuildingBlueprint;
import com.buildgen.plan.DoorKind;
import com.buildgen.plan.HouseSize;
import com.buildgen.plan.RoomProgram;
import com.buildgen.plan.RoomType;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Structure configuration of one building function: storey/size weights, room
 * entries with stable ids and typed component rules, the roof implementation
 * and the gable-window policy. It never names a block: the {@code styleId}
 * points at a material config and the {@code contentId} at a content config.
 */
public record BuildingConfig(
        String id,
        String category,
        String styleId,
        String contentId,
        RoofConfig roof,
        List<FloorChoice> floors,
        List<SizeChoice> sizes,
        List<RoomCount> requiredRooms,
        List<OptionalRoom> optionalRooms,
        Map<String, ComponentRule> components,
        Map<String, SpecialRoomRule> specialRooms,
        RoomStructureRef roomStructure,
        Integer storeyHeight,
        BuildingRules rules,
        List<RoomCount> upperRequiredRooms,
        List<OptionalRoom> upperOptionalRooms,
        DoorRules doors,
        Map<String, String> materialRoles,
        RoomCount upperLiving) {

    /** How the shared 1F-ceiling / 2F-floor row is resolved. */
    public enum SlabMode {
        CEILING,
        FLOOR,
        DOUBLE
    }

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

    /** One required-room entry; {@code id} is the stable config room identity. */
    public record RoomCount(
            String id,
            RoomType type,
            int count,
            Map<String, ComponentRule> components,
            RoomStructureRef roomStructure,
            RoomDimensionsConfig dimensions,
            Set<Integer> targetFloors,
            Boolean publicSpace) {
        public RoomCount {
            requireRoomId(id);
            Objects.requireNonNull(type, "type");
            if (count < 1 || count > 8) {
                throw new ConfigException("room count must be 1..8: " + count);
            }
            components = componentRules(components);
            targetFloors = Set.copyOf(targetFloors == null ? Set.of() : targetFloors);
            for (int floors : targetFloors) {
                if (floors < 1 || floors > 3) {
                    throw new ConfigException("room targetFloors must be 1..3: " + id);
                }
            }
        }

        public RoomCount(String id, RoomType type, int count,
                Map<String, ComponentRule> components, RoomStructureRef roomStructure,
                RoomDimensionsConfig dimensions) {
            this(id, type, count, components, roomStructure, dimensions, Set.of(), null);
        }

        public RoomCount(String id, RoomType type, int count) {
            this(id, type, count, Map.of(), null, null);
        }

        public RoomCount(String id, RoomType type, int count,
                Map<String, ComponentRule> components) {
            this(id, type, count, components, null, null);
        }

        public boolean appliesTo(int floors) {
            return targetFloors.isEmpty() || targetFloors.contains(floors);
        }
    }

    /** One optional-room entry; {@code chance} is the percent chance per copy. */
    public record OptionalRoom(
            String id,
            RoomType type,
            int chance,
            int maxCount,
            Set<HouseSize> sizes,
            Map<String, ComponentRule> components,
            RoomStructureRef roomStructure,
            RoomDimensionsConfig dimensions,
            Set<Integer> targetFloors,
            Boolean publicSpace) {
        public OptionalRoom {
            requireRoomId(id);
            Objects.requireNonNull(type, "type");
            if (chance <= 0 || chance > 100) {
                throw new ConfigException("optional room chance must be 1..100: " + chance);
            }
            if (maxCount < 1) {
                throw new ConfigException("optional room maxCount must be >= 1: " + maxCount);
            }
            Objects.requireNonNull(sizes, "sizes");
            sizes = Set.copyOf(sizes);
            components = componentRules(components);
            targetFloors = Set.copyOf(targetFloors == null ? Set.of() : targetFloors);
            for (int floors : targetFloors) {
                if (floors < 1 || floors > 3) {
                    throw new ConfigException("optional room targetFloors must be 1..3: " + id);
                }
            }
        }

        public OptionalRoom(String id, RoomType type, int chance, int maxCount,
                Set<HouseSize> sizes, Map<String, ComponentRule> components,
                RoomStructureRef roomStructure, RoomDimensionsConfig dimensions) {
            this(id, type, chance, maxCount, sizes, components, roomStructure, dimensions,
                    Set.of(), null);
        }

        public OptionalRoom(String id, RoomType type, int chance, int maxCount,
                Set<HouseSize> sizes) {
            this(id, type, chance, maxCount, sizes, Map.of(), null, null);
        }

        public OptionalRoom(String id, RoomType type, int chance, int maxCount,
                Set<HouseSize> sizes, Map<String, ComponentRule> components) {
            this(id, type, chance, maxCount, sizes, components, null, null);
        }

        public boolean appliesTo(int floors) {
            return targetFloors.isEmpty() || targetFloors.contains(floors);
        }
    }

    /**
     * One special-room entry: which style-pack template is used and how often.
     * {@code chance} is a percent per house attempt; {@code count} is the number
     * of copies the rule asks for. A stair handler can only carry one stair
     * reservation per plan, so a stair rule is clamped to one copy at runtime.
     */
    public record SpecialRoomRule(String template, int chance, int count) {
        public SpecialRoomRule {
            if (template == null || template.isBlank()) {
                throw new ConfigException("special room rule needs a template");
            }
            if (chance < 0 || chance > 100) {
                throw new ConfigException("special room chance must be 0..100: " + chance);
            }
            if (count < 1 || count > 8) {
                throw new ConfigException("special room count must be 1..8: " + count);
            }
        }
    }

    /**
     * One door weight entry: the style-pack door profile and its share of its
     * purpose group. The group is fixed by which list the entry belongs to; the
     * profile's own ENTRY/ROOM purpose is cross-checked against the style pack.
     */
    public record DoorEntry(String profileId, int weight) {
        public DoorEntry {
            if (profileId == null || profileId.isBlank()) {
                throw new ConfigException("door weight profile id must not be blank");
            }
            if (weight < 1 || weight > 100) {
                throw new ConfigException("door weight must be 1..100: " + weight);
            }
        }
    }

    /**
     * Entry and room door weight lists. Only enabled profiles are listed, so each
     * group sums to 100; a zero-weight disabled entry does not exist.
     */
    public record DoorRules(List<DoorEntry> entry, List<DoorEntry> room) {
        public static final DoorRules DEFAULT = new DoorRules(
                List.of(new DoorEntry("entry_door_single", 20),
                        new DoorEntry("entry_door_double", 80)),
                List.of(new DoorEntry("room_door_single", 75),
                        new DoorEntry("room_door_double", 25)));

        public DoorRules {
            entry = requireGroup(entry, "entry");
            room = requireGroup(room, "room");
        }

        /** The weight list of one door purpose, already checked. */
        public List<DoorEntry> forUse(DoorKind use) {
            Objects.requireNonNull(use, "use");
            return use == DoorKind.ENTRY ? entry : room;
        }

        private static List<DoorEntry> requireGroup(List<DoorEntry> weights, String group) {
            Objects.requireNonNull(weights, "door weight group " + group);
            if (weights.isEmpty()) {
                throw new ConfigException("door weight group '" + group + "' must not be empty");
            }
            Set<String> profileIds = new java.util.LinkedHashSet<>();
            int total = 0;
            for (DoorEntry weight : weights) {
                if (!profileIds.add(weight.profileId())) {
                    throw new ConfigException("door weight group '" + group
                            + "' lists profile '" + weight.profileId() + "' twice");
                }
                total += weight.weight();
            }
            if (total != 100) {
                throw new ConfigException(
                        "door weight group '" + group + "' must sum to 100: " + total);
            }
            return List.copyOf(weights);
        }
    }

    public BuildingConfig(
            String id,
            String category,
            String styleId,
            String contentId,
            RoofConfig roof,
            List<FloorChoice> floors,
            List<SizeChoice> sizes,
            List<RoomCount> requiredRooms,
            List<OptionalRoom> optionalRooms,
            Map<String, ComponentRule> components,
            Map<String, SpecialRoomRule> specialRooms,
            RoomStructureRef roomStructure,
            Integer storeyHeight,
            BuildingRules rules,
            List<RoomCount> upperRequiredRooms,
            List<OptionalRoom> upperOptionalRooms,
            DoorRules doors,
            Map<String, String> materialRoles) {
        this(id, category, styleId, contentId, roof, floors, sizes, requiredRooms,
                optionalRooms, components, specialRooms, roomStructure, storeyHeight, rules,
                upperRequiredRooms, upperOptionalRooms, doors, materialRoles, null);
    }

    public BuildingConfig {
        requireId(id, "building config id");
        requireId(category, "category");
        requireId(styleId, "style reference");
        requireId(contentId, "content reference");
        Objects.requireNonNull(roof, "roof");
        Objects.requireNonNull(floors, "floors");
        Objects.requireNonNull(sizes, "sizes");
        Objects.requireNonNull(requiredRooms, "requiredRooms");
        Objects.requireNonNull(optionalRooms, "optionalRooms");
        Objects.requireNonNull(components, "components");
        Objects.requireNonNull(specialRooms, "specialRooms");
        doors = doors == null ? DoorRules.DEFAULT : doors;
        materialRoles = Map.copyOf(materialRoles == null ? Map.of() : materialRoles);
        if (!ComponentCatalog.supportsRoofKind(roof.kind())) {
            throw new ConfigException("unknown roof kind '" + roof.kind() + "'; supported: "
                    + ComponentCatalog.roofKinds());
        }
        floors = List.copyOf(floors);
        sizes = List.copyOf(sizes);
        requiredRooms = List.copyOf(requiredRooms);
        optionalRooms = List.copyOf(optionalRooms);
        components = componentRules(components);
        Map<String, SpecialRoomRule> specialCopy = new LinkedHashMap<>();
        for (Map.Entry<String, SpecialRoomRule> entry : specialRooms.entrySet()) {
            String ruleId = entry.getKey();
            if (ruleId == null || ruleId.isBlank()) {
                throw new ConfigException("special room rule id must not be blank");
            }
            specialCopy.put(ruleId, Objects.requireNonNull(
                    entry.getValue(), "special room rule " + ruleId));
        }
        specialRooms = Collections.unmodifiableMap(specialCopy);
        roomStructure = roomStructure == null ? RoomStructureRef.DEFAULT : roomStructure;
        if (storeyHeight == null) {
            storeyHeight = RoomProgram.DEFAULT_STOREY_HEIGHT;
        }
        if (storeyHeight < 1) {
            throw new ConfigException("storeyHeight must be >= 1: " + storeyHeight);
        }
        rules = rules == null ? BuildingRules.DEFAULT : rules;
        upperRequiredRooms = upperRequiredRooms == null ? List.of() : List.copyOf(upperRequiredRooms);
        upperOptionalRooms = upperOptionalRooms == null ? List.of() : List.copyOf(upperOptionalRooms);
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
        for (FloorChoice choice : floors) {
            int target = choice.floors();
            for (RoomCount room : requiredRooms) {
                if (!room.appliesTo(target)) {
                    continue;
                }
                for (int floor : room.targetFloors()) {
                    if (floors.stream().noneMatch(candidate -> candidate.floors() == floor)) {
                        throw new ConfigException("room '" + room.id()
                                + "' targets undeclared floor count " + floor);
                    }
                }
            }
            for (OptionalRoom room : optionalRooms) {
                for (int floor : room.targetFloors()) {
                    if (floors.stream().noneMatch(candidate -> candidate.floors() == floor)) {
                        throw new ConfigException("optional room '" + room.id()
                                + "' targets undeclared floor count " + floor);
                    }
                }
            }
            if (requiredRooms.stream().filter(room -> room.appliesTo(target))
                    .noneMatch(room -> room.type() == RoomType.LIVING)) {
                throw new ConfigException("building config '" + id
                        + "' needs a LIVING room for targetFloors=" + target);
            }
        }
        boolean hasLiving = requiredRooms.stream().anyMatch(room -> room.type() == RoomType.LIVING);
        if (!hasLiving) {
            throw new ConfigException(
                    "building config '" + id + "' needs a LIVING room to anchor the entrance");
        }
        Set<String> roomIds = new java.util.LinkedHashSet<>();
        for (RoomCount room : requiredRooms) {
            if (!roomIds.add(room.id())) {
                throw new ConfigException("duplicate room id '" + room.id() + "'");
            }
        }
        for (OptionalRoom room : optionalRooms) {
            if (!roomIds.add(room.id())) {
                throw new ConfigException("duplicate room id '" + room.id() + "'");
            }
        }
        for (String componentId : components.keySet()) {
            requireKnownComponent(componentId, "building");
        }
        for (RoomCount room : requiredRooms) {
            validateRoomComponents(room.id(), room.components());
        }
        for (OptionalRoom room : optionalRooms) {
            validateRoomComponents(room.id(), room.components());
        }
        for (RoomCount room : upperRequiredRooms) {
            validateRoomComponents(room.id(), room.components());
        }
        for (OptionalRoom room : upperOptionalRooms) {
            validateRoomComponents(room.id(), room.components());
        }
        if (upperLiving != null) {
            if (upperLiving.count() != 1 || !upperLiving.targetFloors().isEmpty()) {
                throw new ConfigException("upperLiving must be one room without targetFloors");
            }
            if (roomIds.contains(upperLiving.id())) {
                throw new ConfigException("duplicate room id '" + upperLiving.id() + "'");
            }
            validateRoomComponents(upperLiving.id(), upperLiving.components());
        }
    }

    /** True when ground entries differ by the selected total floor count. */
    public boolean hasFloorSpecificRooms() {
        return requiredRooms.stream().anyMatch(room -> !room.targetFloors().isEmpty())
                || optionalRooms.stream().anyMatch(room -> !room.targetFloors().isEmpty());
    }

    /** The legacy scalar accessor kept for command diagnostics and tests. */
    public String roofKind() {
        return roof.kind();
    }

    /** Every component id that can be activated by this building. */
    public Set<String> componentIds() {
        Set<String> ids = new java.util.LinkedHashSet<>(components.keySet());
        for (RoomCount room : requiredRooms) {
            ids.addAll(room.components().keySet());
        }
        for (OptionalRoom room : optionalRooms) {
            ids.addAll(room.components().keySet());
        }
        for (RoomCount room : upperRequiredRooms) {
            ids.addAll(room.components().keySet());
        }
        for (OptionalRoom room : upperOptionalRooms) {
            ids.addAll(room.components().keySet());
        }
        if (upperLiving != null) {
            ids.addAll(upperLiving.components().keySet());
        }
        return Collections.unmodifiableSet(ids);
    }

    /** Room-level rule by stable config room id, or null for a runtime-only room. */
    public Map<String, ComponentRule> roomRules(String configRoomId) {
        if (upperLiving != null && upperLiving.id().equals(configRoomId)) {
            return upperLiving.components();
        }
        for (RoomCount room : requiredRooms) {
            if (room.id().equals(configRoomId)) {
                return room.components();
            }
        }
        for (OptionalRoom room : optionalRooms) {
            if (room.id().equals(configRoomId)) {
                return room.components();
            }
        }
        // Upper free rooms carry the runtime id "upper_" + their config id, so
        // the building's upperRequired/upperOptional entries own their rules.
        if (configRoomId != null && configRoomId.startsWith("upper_")) {
            String configId = configRoomId.substring("upper_".length());
            for (RoomCount room : upperRequiredRooms) {
                if (room.id().equals(configRoomId) || room.id().equals(configId)) {
                    return room.components();
                }
            }
            for (OptionalRoom room : upperOptionalRooms) {
                if (room.id().equals(configRoomId) || room.id().equals(configId)) {
                    return room.components();
                }
            }
        }
        return null;
    }

    /** Structure ref for one config room id: room override, else building default. */
    public RoomStructureRef roomStructureFor(String configRoomId) {
        if (upperLiving != null && upperLiving.id().equals(configRoomId)
                && upperLiving.roomStructure() != null) {
            return upperLiving.roomStructure();
        }
        for (RoomCount room : requiredRooms) {
            if (room.id().equals(configRoomId) && room.roomStructure() != null) {
                return room.roomStructure();
            }
        }
        for (OptionalRoom room : optionalRooms) {
            if (room.id().equals(configRoomId) && room.roomStructure() != null) {
                return room.roomStructure();
            }
        }
        for (RoomCount room : upperRequiredRooms) {
            if (room.id().equals(configRoomId) && room.roomStructure() != null) {
                return room.roomStructure();
            }
        }
        for (OptionalRoom room : upperOptionalRooms) {
            if (room.id().equals(configRoomId) && room.roomStructure() != null) {
                return room.roomStructure();
            }
        }
        return roomStructure;
    }

    /** True when the named room entry carries its own structure profile. */
    public boolean hasExplicitRoomStructure(String configRoomId) {
        if (upperLiving != null && upperLiving.id().equals(configRoomId)
                && upperLiving.roomStructure() != null) {
            return true;
        }
        for (RoomCount room : requiredRooms) {
            if (room.id().equals(configRoomId) && room.roomStructure() != null) {
                return true;
            }
        }
        for (OptionalRoom room : optionalRooms) {
            if (room.id().equals(configRoomId) && room.roomStructure() != null) {
                return true;
            }
        }
        for (RoomCount room : upperRequiredRooms) {
            if (room.id().equals(configRoomId) && room.roomStructure() != null) {
                return true;
            }
        }
        for (OptionalRoom room : upperOptionalRooms) {
            if (room.id().equals(configRoomId) && room.roomStructure() != null) {
                return true;
            }
        }
        return false;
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
        List<BuildingBlueprint.RequiredRoomRule> required = new ArrayList<>();
        for (RoomCount room : requiredRooms) {
            for (int copy = 0; copy < room.count(); copy++) {
                required.add(new BuildingBlueprint.RequiredRoomRule(
                        room.id(), copy, room.type(), room.components(),
                        room.roomStructure(), room.dimensions(), room.targetFloors(),
                        room.publicSpace()));
            }
        }
        List<BuildingBlueprint.OptionalRoomRule> optional = new ArrayList<>();
        for (OptionalRoom room : optionalRooms) {
            optional.add(new BuildingBlueprint.OptionalRoomRule(
                    room.id(), room.type(), room.chance(), room.maxCount(), room.sizes(),
                    room.components(), room.roomStructure(), room.dimensions(),
                    room.targetFloors(), room.publicSpace()));
        }
        return new BuildingBlueprint(
                id,
                storeyHeight,
                floorWeights,
                sizeWeights,
                required,
                optional,
                components,
                roof,
                roomStructure);
    }

    private static void validateRoomComponents(
            String roomId, Map<String, ComponentRule> rules) {
        for (String componentId : rules.keySet()) {
            requireKnownComponent(componentId, "room '" + roomId + "'");
        }
    }

    private static void requireKnownComponent(String id, String what) {
        if (!ComponentCatalog.supportsComponent(id)) {
            throw new ConfigException("unknown component '" + id + "' in " + what
                    + "; supported: " + ComponentCatalog.componentIds());
        }
    }

    private static Map<String, ComponentRule> componentRules(
            Map<String, ComponentRule> components) {
        Objects.requireNonNull(components, "components");
        Map<String, ComponentRule> copy = new LinkedHashMap<>();
        for (Map.Entry<String, ComponentRule> entry : components.entrySet()) {
            String id = entry.getKey();
            if (id == null || id.isBlank()) {
                throw new ConfigException("component id must not be blank");
            }
            copy.put(id, Objects.requireNonNull(entry.getValue(), "component rule " + id));
        }
        return Collections.unmodifiableMap(copy);
    }

    private static void requireRoomId(String value) {
        if (value == null || value.isBlank()) {
            throw new ConfigException("room id must not be blank");
        }
    }

    private static void requireId(String value, String what) {
        if (value == null || value.isBlank()) {
            throw new ConfigException(what + " must not be blank");
        }
    }
}
