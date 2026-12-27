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
        register(components, new VerticalAttachmentComponent());
        register(components, new WindowComponent());
        register(components, new ChimneyComponent());
        register(components, new AtticLadderComponent());
        register(components, new DormerComponent());
        register(components, new LivingAtriumComponent());
        register(components, new SupportPostComponent());
        register(components, new ExteriorWallLightComponent());
        register(components, new ExteriorWallLightComponent(ExteriorWallLightComponent.CHAPEL_ID, true));
        register(components, new TerraceRailingLightComponent());
        register(components, new CeilingLightComponent());
        register(components, new WallLightComponent());
        register(components, new ChapelCandlesComponent());
        register(components, new RoofFoliageComponent());
        register(components, new ShackFurnitureComponent());
        for (String id : List.of("crop_plot", "crop_field", "paddock", "horse_stalls",
                "fish_pond", "bell_square", "stone_fountain", "flower_garden")) {
            register(components, new SideYardComponent(id));
        }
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
                if (phase == HouseComponent.Phase.AFTER_OPENINGS && RoomTemplatePlanner.requiresFurniture(context, id)) {
                    throw new com.buildgen.config.ConfigException("missing required furniture '" + id
                            + "' in style '" + context.style().id() + "'");
                }
                continue;
            } else {
                ordered.add(setting);
            }
        }
        if (phase == HouseComponent.Phase.AFTER_OPENINGS) {
            ordered.sort(Comparator.comparingInt(setting -> {
                HouseComponent component = find(setting.id()).orElseThrow(
                        () -> new IllegalArgumentException(
                                "unknown house component: " + setting.id()));
                return switch (component.id()) {
                    case DoorComponent.ID -> 0;
                    case VerticalAttachmentComponent.ID -> 1;
                    case ShackComponent.ID -> 1;
                    case WindowComponent.ID -> 2;
                    case AtticLadderComponent.ID -> 3;
                    case DormerComponent.ID -> 4;
                    case LivingAtriumComponent.ID -> 5;
                    case ExteriorWallLightComponent.ID, ExteriorWallLightComponent.CHAPEL_ID -> 6;
                    case TerraceRailingLightComponent.ID -> 7;
                    case CeilingLightComponent.ID -> 8;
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
        ComponentWorld interior = null;
        if (phase == HouseComponent.Phase.AFTER_OPENINGS && (!cabinets.isEmpty() || !furniture.isEmpty())) {
            // Dynamic templates are matched to their placement strategy by the
            // template's placement.type; wall-mounted furniture and torches use
            // the same "room" strategy.
            Map<String, List<ComponentSetting>> byType = new LinkedHashMap<>();
            if (!cabinets.isEmpty()) byType.put("cabinet", cabinets);
            for (ComponentSetting setting : furniture) {
                ComponentProfile template =
                        context.style().furnitureTemplates().get(setting.id());
                if (template == null) {
                    continue;
                }
                byType.computeIfAbsent(template.placement(), ignored -> new ArrayList<>())
                        .add(setting);
            }
            interior = RoomTemplatePlanner.planInterior(context, byType, out);
        }
        if (phase == HouseComponent.Phase.AFTER_OPENINGS) {
            if (interior == null) {
                interior = ComponentWorld.of(out, context.floorY());
            }
            AtticInterior.apply(context, interior, out);
            // Furniture and LightField are complete. Roof foliage is forced last
            // so its canopy and hanging leaves observe every opening and light.
            List<ComponentSetting> afterFurniture = new ArrayList<>();
            for (ComponentSetting setting : ordered) {
                HouseComponent component = find(setting.id()).orElseThrow(
                        () -> new IllegalArgumentException(
                                "unknown house component: " + setting.id()));
                if (component.phase() == HouseComponent.Phase.AFTER_FURNITURE) {
                    afterFurniture.add(setting);
                }
            }
            afterFurniture.sort(Comparator.comparingInt(setting ->
                    setting.id().equals(RoofFoliageComponent.ID) ? 1 : 0));
            for (ComponentSetting setting : afterFurniture) {
                var component = find(setting.id()).orElseThrow();
                if (component instanceof ProfiledHouseComponent light
                        && (component instanceof WallLightComponent || component instanceof ChapelCandlesComponent)) {
                    light.attach(context, setting, out, interior);
                } else {
                    component.attach(context, setting, out);
                }
            }
        }
    }
}
