package com.buildgen.plan;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Placement strategies for room templates, matched by the template's
 * {@code placement.type}. Building components keep their registered component
 * ids as placement logic; room-placed templates (furniture, wall torches,
 * wall-mounted decorations, ...) name one of these strategies instead.
 */
public final class TemplatePlacements {
    /** One placement strategy: chooses sites for its templates and writes intents. */
    public interface Strategy {
        String type();

        void plan(ComponentContext context, java.util.List<ComponentSetting> settings,
                java.util.List<BlockIntent> out);
    }

    private static final Map<String, Strategy> BY_TYPE = registry();

    private TemplatePlacements() {
    }

    private static Map<String, Strategy> registry() {
        Map<String, Strategy> byType = new LinkedHashMap<>();
        Strategy room = new RoomTemplatePlanner();
        byType.put(room.type(), room);
        Strategy cabinet = new RoomTemplatePlanner("cabinet");
        byType.put(cabinet.type(), cabinet);
        for (String type : java.util.List.of("axial_rows", "axial_front", "side_bookwall", "axial_stacks")) {
            byType.put(type, new RoomTemplatePlanner(type));
        }
        // Shed-specific furniture is discovered and packed by ShackComponent against the
        // shack's virtual wall lines, never by the ordinary in-room planner.
        byType.put("shack", new Strategy() {
            @Override
            public String type() {
                return "shack";
            }

            @Override
            public void plan(ComponentContext context,
                    java.util.List<ComponentSetting> settings,
                    java.util.List<BlockIntent> out) {
                throw new IllegalArgumentException(
                        "placement.type 'shack' templates are placed by component '" + ShackComponent.ID
                                + "', not as room furniture");
            }
        });
        return Map.copyOf(byType);
    }

    public static boolean supports(String type) {
        return type != null && BY_TYPE.containsKey(type);
    }

    public static Strategy require(String type) {
        Strategy strategy = type == null ? null : BY_TYPE.get(type);
        if (strategy == null) {
            throw new IllegalArgumentException("unknown placement type: " + type);
        }
        return strategy;
    }

    public static Set<String> types() {
        return BY_TYPE.keySet();
    }
}
