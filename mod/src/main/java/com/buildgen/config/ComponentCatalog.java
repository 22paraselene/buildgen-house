package com.buildgen.config;

import com.buildgen.plan.HouseComponents;
import java.util.Set;

/**
 * The component ids and roof kinds a configuration may name. Code owns the set
 * of legal implementations; a building config only chooses among them, so a
 * file can never describe an assembly procedure the generator does not have.
 *
 * <p>Right now the generator has one roof implementation and no attachable
 * components; M3 registers window sills, chimneys and the like here. Unknown
 * ids are rejected at load time.</p>
 */
public final class ComponentCatalog {
    public static final String ROOF_DEFAULT = "default";

    private static final Set<String> ROOF_KINDS = Set.of(ROOF_DEFAULT);
    private static final Set<String> COMPONENT_IDS = HouseComponents.supportedIds();

    private ComponentCatalog() {
    }

    public static boolean supportsRoofKind(String kind) {
        return ROOF_KINDS.contains(kind);
    }

    public static boolean supportsComponent(String id) {
        return COMPONENT_IDS.contains(id);
    }

    public static Set<String> roofKinds() {
        return ROOF_KINDS;
    }

    public static Set<String> componentIds() {
        return COMPONENT_IDS;
    }
}