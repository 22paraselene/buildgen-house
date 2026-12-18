package com.buildgen.config;

import com.buildgen.plan.HouseComponents;
import com.buildgen.plan.RoofCatalog;
import java.util.Collection;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The component ids and roof kinds a configuration may name. Code owns the set
 * of legal implementations; a building config only chooses among them, so a
 * file can never describe an assembly procedure the generator does not have.
 *
 * <p>The generator has one roof implementation and registered window, chimney
 * and attic-ladder components. Unknown ids are rejected at load time.</p>
 */
public final class ComponentCatalog {
    public static final String ROOF_DEFAULT = RoofCatalog.DEFAULT;

    private static final Set<String> ROOF_KINDS = RoofCatalog.kinds();
    private static final Set<String> COMPONENT_IDS = HouseComponents.supportedIds();
    private static final Set<String> FURNITURE_TEMPLATE_IDS =
            ConcurrentHashMap.newKeySet();
    private static final Set<String> CABINET_TEMPLATE_IDS =
            ConcurrentHashMap.newKeySet();

    private ComponentCatalog() {
    }

    public static boolean supportsRoofKind(String kind) {
        return ROOF_KINDS.contains(kind);
    }

    public static boolean supportsComponent(String id) {
        return COMPONENT_IDS.contains(id) || FURNITURE_TEMPLATE_IDS.contains(id)
                || CABINET_TEMPLATE_IDS.contains(id);
    }

    /** Registers dynamic furniture template ids loaded from a style pack. */
    public static void registerFurnitureTemplates(Collection<String> ids) {
        FURNITURE_TEMPLATE_IDS.addAll(ids);
    }

    /** Registers dynamic cabinet template ids loaded from a style pack. */
    public static void registerCabinetTemplates(Collection<String> ids) {
        CABINET_TEMPLATE_IDS.addAll(ids);
    }

    /** True when the id is a room template loaded from some style pack. */
    public static boolean isFurnitureTemplate(String id) {
        return FURNITURE_TEMPLATE_IDS.contains(id);
    }

    /** True when the id is a cabinet template loaded from some style pack. */
    public static boolean isCabinetTemplate(String id) {
        return CABINET_TEMPLATE_IDS.contains(id);
    }

    public static Set<String> roofKinds() {
        return ROOF_KINDS;
    }

    public static Set<String> componentIds() {
        return COMPONENT_IDS;
    }
}
