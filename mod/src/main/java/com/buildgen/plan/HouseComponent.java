package com.buildgen.plan;

import java.util.List;

/**
 * An attachable house component: a chimney, a window sill, later a dormer or a
 * balcony. Implementations are registered in {@link HouseComponents} and
 * building configs may only name ids that exist there. A component receives the
 * planned house and adds blocks; it does not re-run the layout or roofs.
 */
public interface HouseComponent {
    String id();

    void attach(ComponentContext context, ComponentSetting setting, List<BlockIntent> out);
}