package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.ComponentCatalog;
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
        register(components, new LivingAtriumComponent());
        register(components, new SupportPostComponent());
        register(components, new ExteriorWallLightComponent());
        register(components, new TerraceRailingLightComponent());
        register(components, new CeilingLightComponent());
        register(components, new WallLightComponent());
        register(components, new ShackFurnitureComponent());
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
        List<ComponentSetting> ordered = new ArrayList<>();
        List<ComponentSetting> furniture = new ArrayList<>();
        List<ComponentSetting> cabinets = new ArrayList<>();
        for (ComponentSetting setting : settings) {
            String id = setting.id();
            if (context.style().furnitureTemplates().containsKey(id)) {
                furniture.add(setting);
            } else if (context.style().cabinetTemplates().containsKey(id)) {
                cabinets.add(setting);
            } else if ((ComponentCatalog.isFurnitureTemplate(id)
                    || ComponentCatalog.isCabinetTemplate(id)) && find(id).isEmpty()) {
                // The chosen style pack does not ship this template.
                continue;
            } else {
                ordered.add(setting);
            }
        }
        if (phase == HouseComponent.Phase.AFTER_OPENINGS) {
            // Doors first (shack furniture keeps clear of door heads and upper
            // ladders/windows read the opening layout), then the furniture-only
            // shack pass (annex structure already came from the main FloorPlan
            // renderer), then windows so the facade sees the finished shed.
            // Attic ladder, dormer, terrace lights and ceiling lights keep their
            // relative order after windows. Ordinary cabinets and room furniture
            // are planned after this registered-component pass.
            ordered.sort(Comparator.comparingInt(setting -> {
                HouseComponent component = find(setting.id()).orElseThrow(
                        () -> new IllegalArgumentException(
                                "unknown house component: " + setting.id()));
                return switch (component.id()) {
                    case DoorComponent.ID -> 0;
                    case ShackComponent.ID -> 1;
                    case WindowComponent.ID -> 2;
                    case AtticLadderComponent.ID -> 3;
                    case DormerComponent.ID -> 4;
                    case LivingAtriumComponent.ID -> 5;
                    case TerraceRailingLightComponent.ID -> 6;
                    case CeilingLightComponent.ID -> 7;
                    default -> 10;
                };
            }));
        }
        for (ComponentSetting setting : ordered) {
            HouseComponent component = find(setting.id()).orElseThrow(
                    () -> new IllegalArgumentException(
                            "unknown house component: " + setting.id()));
            if (component.phase() == phase) {
                component.attach(context, setting, out);
            }
        }
        if (phase == HouseComponent.Phase.AFTER_OPENINGS && !cabinets.isEmpty()) {
            // Cabinets are the first non-structural pass inside AFTER_OPENINGS:
            // after chimney (BEFORE_OPENINGS), doors, windows, ladders, dormers
            // and lights, but before every room furniture template so furniture
            // can avoid the cabinet cells (and their standing-row occupancy).
            TemplatePlacements.require("cabinet")
                    .plan(context, cabinets, out);
        }
        if (phase == HouseComponent.Phase.AFTER_OPENINGS && !furniture.isEmpty()) {
            // Dynamic templates are matched to their placement strategy by the
            // template's placement.type; wall-mounted furniture and torches use
            // the same "room" strategy.
            Map<String, List<ComponentSetting>> byType = new LinkedHashMap<>();
            for (ComponentSetting setting : furniture) {
                ComponentProfile template =
                        context.style().furnitureTemplates().get(setting.id());
                if (template == null) {
                    continue;
                }
                byType.computeIfAbsent(template.placement(), ignored -> new ArrayList<>())
                        .add(setting);
            }
            for (Map.Entry<String, List<ComponentSetting>> entry : byType.entrySet()) {
                TemplatePlacements.require(entry.getKey())
                        .plan(context, entry.getValue(), out);
            }
        }
        if (phase == HouseComponent.Phase.AFTER_OPENINGS) {
            // Wall lights read the finished plan, including every light emitted
            // by furniture and cabinets, before choosing supplementary sconces.
            // AFTER_FURNITURE keeps exterior wall lights ahead of wall_light so
            // wall_light's LightField includes exterior lights/furniture and its
            // mode-2 tokens fill only what remains; wall_light stays last.
            List<ComponentSetting> afterFurniture = new ArrayList<>(ordered);
            afterFurniture.sort(Comparator.comparingInt(setting -> {
                HouseComponent component = find(setting.id()).orElseThrow(
                        () -> new IllegalArgumentException(
                                "unknown house component: " + setting.id()));
                return switch (component.id()) {
                    case ShackComponent.ID -> 0;
                    case WindowComponent.ID -> 1;
                    case ExteriorWallLightComponent.ID -> 2;
                    case WallLightComponent.ID -> 100;
                    default -> 50;
                };
            }));
            for (ComponentSetting setting : afterFurniture) {
                HouseComponent component = find(setting.id()).orElseThrow(
                        () -> new IllegalArgumentException(
                                "unknown house component: " + setting.id()));
                if (component.phase() == HouseComponent.Phase.AFTER_FURNITURE) {
                    component.attach(context, setting, out);
                }
            }
        }
    }
}
