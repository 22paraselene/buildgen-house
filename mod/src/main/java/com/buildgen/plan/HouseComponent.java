package com.buildgen.plan;

import java.util.List;

/**
 * An attachable house component: a window, a chimney, an attic ladder, later a
 * dormer or a balcony. Implementations are registered in {@link HouseComponents} and
 * building configs may only name ids that exist there. A component receives the
 * planned house; it does not re-run the room layout or roof geometry.
 */
public interface HouseComponent {
    /** Components may reserve openings or read the final placed openings. */
    enum Phase {
        BEFORE_OPENINGS,
        AFTER_OPENINGS
    }

    String id();

    default Phase phase() {
        return Phase.BEFORE_OPENINGS;
    }

    void attach(ComponentContext context, ComponentSetting setting, List<BlockIntent> out);
}
