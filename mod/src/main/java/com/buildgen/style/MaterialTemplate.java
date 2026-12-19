package com.buildgen.style;

import com.buildgen.plan.BlockSpec;
import java.util.Locale;
import java.util.Objects;

/**
 * A material tier entry whose block id is chosen by the style at resolution
 * time. {@code {wood}} uses the slot's role wood (building override, style
 * role, then the house wood); {@code {color}} uses the house dye color. A
 * literal block id belongs in the tier's {@code ids}, not here.
 */
public record MaterialTemplate(String pattern) {
    public static final String WOOD = "{wood}";
    public static final String COLOR = "{color}";

    public MaterialTemplate {
        Objects.requireNonNull(pattern, "pattern");
        pattern = pattern.trim().toLowerCase(Locale.ROOT);
        boolean wood = pattern.contains(WOOD);
        boolean color = pattern.contains(COLOR);
        if (!wood && !color) {
            throw new IllegalArgumentException(
                    "material template needs {wood} or {color}: " + pattern);
        }
        if (wood && color) {
            throw new IllegalArgumentException(
                    "material template cannot combine {wood} and {color}: " + pattern);
        }
        String sample = pattern.replace(WOOD, "oak").replace(COLOR, "red");
        if (sample.indexOf('{') >= 0 || sample.indexOf('}') >= 0) {
            throw new IllegalArgumentException(
                    "unknown placeholder in material template: " + pattern);
        }
        if (!sample.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) {
            throw new IllegalArgumentException(
                    "invalid block id in material template: " + pattern);
        }
        BlockSpec.of(sample);
    }

    public static MaterialTemplate of(String pattern) {
        return new MaterialTemplate(pattern);
    }

    /** Substitutes the variant; the caller supplies an already validated wood/color. */
    public BlockSpec resolve(String wood, String color) {
        String id = pattern;
        if (pattern.contains(WOOD)) {
            id = pattern.replace(WOOD,
                    Objects.requireNonNull(wood, "wood").toLowerCase(Locale.ROOT));
        } else {
            id = pattern.replace(COLOR,
                    Objects.requireNonNull(color, "color").toLowerCase(Locale.ROOT));
        }
        return BlockSpec.of(id);
    }
}
