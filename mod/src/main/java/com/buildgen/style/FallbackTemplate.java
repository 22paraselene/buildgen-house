package com.buildgen.style;

import com.buildgen.plan.BlockSpec;
import java.util.Locale;
import java.util.Objects;

/**
 * A fallback block id whose material is chosen by the style at resolution time.
 * {@code {wood}} is the slot's resolved wood type (building override, style
 * role, then the building's chosen wood); {@code {color}} is the style dye
 * choice. A fallback id without a placeholder stays a literal block.
 */
public record FallbackTemplate(String pattern) {
    public static final String WOOD = "{wood}";
    public static final String COLOR = "{color}";

    public FallbackTemplate {
        Objects.requireNonNull(pattern, "pattern");
        pattern = pattern.trim().toLowerCase(Locale.ROOT);
        boolean wood = pattern.contains(WOOD);
        boolean color = pattern.contains(COLOR);
        if (!wood && !color) {
            throw new IllegalArgumentException(
                    "fallback template needs {wood} or {color}: " + pattern);
        }
        if (wood && color) {
            throw new IllegalArgumentException(
                    "fallback template cannot combine {wood} and {color}: " + pattern);
        }
        String sample = pattern.replace(WOOD, "oak").replace(COLOR, "red");
        if (sample.indexOf('{') >= 0 || sample.indexOf('}') >= 0) {
            throw new IllegalArgumentException("unknown placeholder in fallback template: " + pattern);
        }
        if (!sample.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) {
            throw new IllegalArgumentException("invalid block id in fallback template: " + pattern);
        }
        BlockSpec.of(sample);
    }

    /** True when a configured fallback string is meant as a template. */
    public static boolean declares(String text) {
        if (text == null) {
            return false;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        return lower.contains(WOOD) || lower.contains(COLOR) || text.indexOf('{') >= 0
                || text.indexOf('}') >= 0;
    }

    public static FallbackTemplate of(String pattern) {
        return new FallbackTemplate(pattern);
    }

    /** Substitutes the variant; the caller supplies an already validated wood/color. */
    public BlockSpec resolve(String wood, String color) {
        String id = pattern;
        if (pattern.contains(WOOD)) {
            id = pattern.replace(WOOD, Objects.requireNonNull(wood, "wood").toLowerCase(Locale.ROOT));
        } else {
            id = pattern.replace(COLOR, Objects.requireNonNull(color, "color").toLowerCase(Locale.ROOT));
        }
        return BlockSpec.of(id);
    }
}
