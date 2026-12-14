package com.buildgen.config;

import java.util.List;
import java.util.Objects;

/**
 * Roof-level gable-window policy. Height is always {@code AUTO} for now: the
 * roof planner derives it from the gable face and the available fill rows. The
 * width list is the preference order of glass widths; a width that no face can
 * host is skipped instead of forced.
 */
public record GableWindowRule(
        boolean enabled,
        int chance,
        CountSpec count,
        List<Integer> widthPriority,
        int maxTotal) {

    public GableWindowRule {
        if (chance < 0 || chance > 100) {
            throw new ConfigException("gable window chance must be 0..100: " + chance);
        }
        Objects.requireNonNull(count, "count");
        Objects.requireNonNull(widthPriority, "widthPriority");
        widthPriority = List.copyOf(widthPriority);
        if (!enabled && chance != 0) {
            // A disabled rule wins; keep the number but never place.
            chance = 0;
        }
        if (widthPriority.isEmpty()) {
            throw new ConfigException("gable window widthPriority must not be empty");
        }
        for (int width : widthPriority) {
            if (width < 1 || width > 3) {
                throw new ConfigException("gable window width must be 1..3: " + width);
            }
        }
        if (maxTotal < 0) {
            throw new ConfigException("gable window maxTotal must be >= 0: " + maxTotal);
        }
    }

    public static GableWindowRule disabled() {
        return new GableWindowRule(false, 0, CountSpec.ONE, List.of(2, 1), 0);
    }

    /** Historical test/default behavior; production always passes the config rule. */
    public static GableWindowRule legacy() {
        return new GableWindowRule(true, 25, CountSpec.ONE, List.of(2, 1), 0);
    }
}
