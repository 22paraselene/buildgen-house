package com.buildgen.plan;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Data table of buildable room types. Every size the program or the committer
 * asks for comes from here; adding a room type is one entry here plus its
 * geometry rules, not another branch in a switch.
 *
 * <p>Types that shape circulation rather than get sized (entry hall, corridor,
 * porch, balcony) are deliberately absent: asking the catalog for them is a
 * programming error, exactly as the old size table treated them.</p>
 */
public final class RoomCatalog {
    public static final RoomCatalog DEFAULT = new RoomCatalog(houseRooms());

    private final Map<RoomType, RoomDefinition> byType;

    public RoomCatalog(List<RoomDefinition> definitions) {
        Objects.requireNonNull(definitions, "definitions");
        Map<RoomType, RoomDefinition> map = new LinkedHashMap<>();
        for (RoomDefinition definition : definitions) {
            Objects.requireNonNull(definition, "definition");
            if (map.put(definition.type(), definition) != null) {
                throw new IllegalArgumentException("duplicate room definition: " + definition.type());
            }
        }
        if (map.isEmpty()) {
            throw new IllegalArgumentException("a room catalog needs at least one definition");
        }
        this.byType = Collections.unmodifiableMap(map);
    }

    private static List<RoomDefinition> houseRooms() {
        return List.of(
                sized(RoomType.LIVING, 10, 10, 14, 12),
                sized(RoomType.KITCHEN, 8, 6),
                sized(RoomType.BATHROOM, 5, 4),
                sized(RoomType.BEDROOM, 6, 6, 7, 8),
                sized(RoomType.DINING, 5, 6, 6, 6),
                sized(RoomType.STUDY, 5, 5),
                sized(RoomType.STORAGE, 3, 3));
    }

    /** A room whose size is the same for every house size bucket. */
    private static RoomDefinition sized(RoomType type, int width, int height) {
        Map<HouseSize, RoomDimensions> targets = new EnumMap<>(HouseSize.class);
        for (HouseSize size : HouseSize.values()) {
            targets.put(size, new RoomDimensions(width, height));
        }
        return new RoomDefinition(type, targets);
    }

    /** A room with one target per bucket, in SMALL then MEDIUM order. */
    private static RoomDefinition sized(
            RoomType type,
            int smallWidth, int smallHeight,
            int mediumWidth, int mediumHeight) {
        Map<HouseSize, RoomDimensions> targets = new EnumMap<>(HouseSize.class);
        targets.put(HouseSize.SMALL, new RoomDimensions(smallWidth, smallHeight));
        targets.put(HouseSize.MEDIUM, new RoomDimensions(mediumWidth, mediumHeight));
        return new RoomDefinition(type, targets);
    }

    public Set<RoomType> types() {
        return byType.keySet();
    }

    public boolean has(RoomType type) {
        Objects.requireNonNull(type, "type");
        return byType.containsKey(type);
    }

    public RoomDefinition require(RoomType type) {
        Objects.requireNonNull(type, "type");
        RoomDefinition definition = byType.get(type);
        if (definition == null) {
            throw new IllegalArgumentException("room type is not sized by the catalog: " + type);
        }
        return definition;
    }

    public RoomDimensions target(RoomType type, HouseSize size) {
        return require(type).target(size);
    }

    public RoomSpec spec(RoomType type, HouseSize size) {
        return require(type).spec(size);
    }

    public int areaMin(RoomType type, HouseSize size) {
        return require(type).areaMin(size);
    }

    public int areaMax(RoomType type, HouseSize size) {
        return require(type).areaMax(size);
    }

    public int minSide(RoomType type, HouseSize size) {
        return require(type).minSide(size);
    }
}