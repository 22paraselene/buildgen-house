package com.buildgen.plan;

import java.util.LinkedHashMap;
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
        for (ComponentSetting setting : settings) {
            HouseComponent component = find(setting.id()).orElseThrow(
                    () -> new IllegalArgumentException("unknown house component: " + setting.id()));
            if (component.phase() == phase) {
                component.attach(context, setting, out);
            }
        }
    }
}
