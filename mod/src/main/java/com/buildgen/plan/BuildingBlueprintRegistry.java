package com.buildgen.plan;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Registered building blueprints and the category-to-blueprint mapping. Adding
 * a building function is one blueprint entry here plus, at most, new room
 * catalog rows; the category planner and generator stay unchanged.
 *
 * <p>The current residential category maps to the {@code house} blueprint. The
 * house numbers are the tuning that B1 shipped with: floors 50/40/10, size
 * 55/45 SMALL/MEDIUM, four required rooms, storage always attempted, dining and
 * study on every size, the second bedroom only on medium.</p>
 */
public final class BuildingBlueprintRegistry {
    public static final String HOUSE_ID = "house";
    private static final BuildingBlueprint HOUSE = house();
    private static final Map<String, BuildingBlueprint> BY_ID = Map.of(HOUSE_ID, HOUSE);
    private static final Map<String, String> CATEGORY_TO_BLUEPRINT =
            Map.of("residential", HOUSE_ID);

    private BuildingBlueprintRegistry() {
    }

    public static BuildingBlueprint defaultBlueprint() {
        return HOUSE;
    }

    public static BuildingBlueprint byId(String id) {
        Objects.requireNonNull(id, "id");
        BuildingBlueprint blueprint = BY_ID.get(id);
        if (blueprint == null) {
            throw new IllegalArgumentException("unknown building blueprint: " + id);
        }
        return blueprint;
    }

    /** The blueprint a command category generates; unknown categories fail loudly. */
    public static BuildingBlueprint forCategory(String categoryId) {
        Objects.requireNonNull(categoryId, "categoryId");
        String id = CATEGORY_TO_BLUEPRINT.get(categoryId);
        if (id == null) {
            throw new IllegalArgumentException("no building blueprint for category: " + categoryId);
        }
        return byId(id);
    }

    public static Set<String> blueprintIds() {
        return BY_ID.keySet();
    }

    private static BuildingBlueprint house() {
        return new BuildingBlueprint(
                HOUSE_ID,
                RoomProgram.DEFAULT_STOREY_HEIGHT,
                List.of(
                        new BuildingBlueprint.FloorWeight(1, 50),
                        new BuildingBlueprint.FloorWeight(2, 40),
                        new BuildingBlueprint.FloorWeight(3, 10)),
                List.of(
                        new BuildingBlueprint.SizeWeight(HouseSize.SMALL, 55),
                        new BuildingBlueprint.SizeWeight(HouseSize.MEDIUM, 45)),
                List.of(RoomType.LIVING, RoomType.KITCHEN, RoomType.BATHROOM, RoomType.BEDROOM),
                List.of(
                        new BuildingBlueprint.OptionalRoomRule(RoomType.STORAGE, 100, 1),
                        new BuildingBlueprint.OptionalRoomRule(RoomType.DINING, 100, 1),
                        new BuildingBlueprint.OptionalRoomRule(RoomType.STUDY, 100, 1),
                        new BuildingBlueprint.OptionalRoomRule(
                                RoomType.BEDROOM, 100, 1, Set.of(HouseSize.MEDIUM))));
    }
}