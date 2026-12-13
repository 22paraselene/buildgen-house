package com.buildgen.plan;

import java.util.List;

/**
 * An attachable house component: a chimney, a window sill, later a dormer or a
 * balcony. Implementations are registered in {@link HouseComponents} and
 * building configs may only name ids that exist there. A component receives the
 * planned house and adds blocks; it does not re-run the layout or roofs.
 */
public interface HouseComponent {
    /**
     * Components run before door/window blocks (so openings can yield to them,
     * e.g. a chimney) or after them (so they can read the placed windows, e.g.
     * a sill). Structural components default to before openings.
     */
    enum Phase {
        BEFORE_OPENINGS,
        AFTER_OPENINGS,
        /** Runs after the attic ladders are planned, for ladder-local layout. */
        AFTER_LADDERS
    }

    String id();

    default Phase phase() {
        return Phase.BEFORE_OPENINGS;
    }

    void attach(ComponentContext context, ComponentSetting setting, List<BlockIntent> out);
}
