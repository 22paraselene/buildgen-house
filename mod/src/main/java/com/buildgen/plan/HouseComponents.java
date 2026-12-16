package com.buildgen.plan;

import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Registered component implementations. This set is the single source of truth
 * for what a building config may name; {@code ComponentCatalog} reads it so the
 * loader and the planner can never disagree.
 */
public final class HouseComponents {
    private static final Map<String, HouseComponent> BY_ID = registry();

    private HouseComponents() {
    }

    private static Map<String, HouseComponent> registry() {
        Map<String, HouseComponent> components = new LinkedHashMap<>();
        register(components, new StairRoomComponent());
        register(components, new DoorComponent());
        register(components, new WindowComponent());
        register(components, new ChimneyComponent());
        register(components, new AtticLadderComponent());
        register(components, new DormerComponent());
        register(components, new SupportPostComponent());
        return Map.copyOf(components);
    }

    private static void register(Map<String, HouseComponent> components, HouseComponent component) {
        if (components.put(component.id(), component) != null) {
            throw new IllegalStateException("duplicate house component id: " + component.id());
        }
    }

    public static Set<String> supportedIds() {
        return BY_ID.keySet();
    }

    public static Optional<HouseComponent> find(String id) {
        return Optional.ofNullable(BY_ID.get(id));
    }

    /** Applies every configured component of one phase in config order. */
    public static void applyAll(
            ComponentContext context, List<ComponentSetting> settings, List<BlockIntent> out,
            HouseComponent.Phase phase) {
        List<ComponentSetting> ordered = new ArrayList<>(settings);
        if (phase == HouseComponent.Phase.AFTER_OPENINGS) {
            // Doors must be present before windows and attic ladders plan their
            // placements, regardless of the order listed in the building file.
            ordered.sort(Comparator.comparingInt(setting -> {
                HouseComponent component = find(setting.id()).orElseThrow(
                        () -> new IllegalArgumentException(
                                "unknown house component: " + setting.id()));
                return switch (component.id()) {
                    case DoorComponent.ID -> 0;
                    case WindowComponent.ID -> 1;
                    case AtticLadderComponent.ID -> 2;
                    case DormerComponent.ID -> 3;
                    default -> 1;
                };
            }));
        }
        for (ComponentSetting setting : ordered) {
            HouseComponent component = find(setting.id()).orElseThrow(
                    () -> new IllegalArgumentException("unknown house component: " + setting.id()));
            if (component.phase() == phase) {
                component.attach(context, setting, out);
            }
        }
    }
}
