package com.buildgen.config;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Block color classification for the house color palette.
 *
 * <p>Colors are grouped into families: {@code dye} (vanilla dye colors such as
 * white/red/light_blue) and {@code wood} (oak/spruce/birch/... wood tones).
 * A block is colored when its registry path starts with {@code <color>_}
 * (longest color name wins, so {@code light_blue_wool} and {@code dark_oak_table}
 * resolve correctly), or when the configured {@code blocks} override maps its
 * full id to a color. Mods that follow the vanilla naming convention
 * ({@code another_furniture:white_sofa}, {@code another_furniture:oak_table})
 * need no extra configuration; other mods can add overrides in
 * {@code configs/colors.json}.</p>
 *
 * <p>Color names are unique across families, so a color key (for example
 * {@code white} or {@code oak}) identifies both its family and its value.</p>
 */
public final class ColorTable {
    public static final String DYE = "dye";
    public static final String WOOD = "wood";

    public static final List<String> DYE_COLORS = List.of(
            "white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
            "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black");
    /**
     * The 16 vanilla wool/dye colors. Only these keys are counted toward the
     * per-building {@code maxColors} budget and restricted by the style's
     * {@code colors} list; every other color (wood tones, extra mod colors) is
     * free of the budget and the allowed list.
     */
    public static final List<String> VANILLA_COLORS = DYE_COLORS;

    /** True when the color key is one of the 16 vanilla wool colors. */
    public static boolean isVanilla(String color) {
        return color != null && DYE_COLORS.contains(color.trim().toLowerCase(Locale.ROOT));
    }
    public static final List<String> WOOD_COLORS = List.of(
            "oak", "spruce", "birch", "jungle", "acacia", "dark_oak", "mangrove", "cherry",
            "crimson", "warped", "bamboo");

    /** One block's color: the family and the color key inside it. */
    public record Color(String family, String color) {
        public Color {
            Objects.requireNonNull(family, "family");
            Objects.requireNonNull(color, "color");
        }
    }

    private final Map<String, List<String>> families;
    private final Map<String, String> familyOfColor;
    private final Map<String, String> blockOverrides;
    private final List<String> prefixColors;

    public ColorTable(Map<String, List<String>> families, Map<String, String> blockOverrides) {
        Objects.requireNonNull(families, "families");
        if (families.isEmpty()) {
            throw new ConfigException("color table needs at least one family");
        }
        Map<String, List<String>> copiedFamilies = new LinkedHashMap<>();
        Map<String, String> byColor = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> entry : families.entrySet()) {
            String family = entry.getKey();
            if (family == null || family.isBlank()) {
                throw new ConfigException("color family name must not be blank");
            }
            List<String> colors = new ArrayList<>();
            for (String color : entry.getValue()) {
                if (color == null || color.isBlank()) {
                    throw new ConfigException("color name in family '" + family
                            + "' must not be blank");
                }
                String key = color.trim().toLowerCase(Locale.ROOT);
                if (byColor.containsKey(key)) {
                    throw new ConfigException("color '" + color + "' belongs to both family '"
                            + byColor.get(key) + "' and family '" + family + "'");
                }
                byColor.put(key, family);
                colors.add(key);
            }
            if (colors.isEmpty()) {
                throw new ConfigException("color family '" + family + "' must not be empty");
            }
            copiedFamilies.put(family, List.copyOf(colors));
        }
        Map<String, String> overrides = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : blockOverrides.entrySet()) {
            String blockId = entry.getKey();
            String color = entry.getValue() == null ? ""
                    : entry.getValue().trim().toLowerCase(Locale.ROOT);
            if (blockId == null || blockId.isBlank()) {
                throw new ConfigException("color block override id must not be blank");
            }
            if (!byColor.containsKey(color)) {
                throw new ConfigException("color override for '" + blockId
                        + "' references unknown color '" + entry.getValue() + "'");
            }
            overrides.put(blockId.trim().toLowerCase(Locale.ROOT), color);
        }
        this.families = Collections.unmodifiableMap(copiedFamilies);
        this.familyOfColor = Collections.unmodifiableMap(byColor);
        this.blockOverrides = Collections.unmodifiableMap(overrides);
        List<String> prefixes = new ArrayList<>(byColor.keySet());
        prefixes.sort((a, b) -> {
            int byLength = Integer.compare(b.length(), a.length());
            return byLength != 0 ? byLength : a.compareTo(b);
        });
        this.prefixColors = List.copyOf(prefixes);
    }

    private static final ColorTable BUILTIN = createBuiltin();

    /** Built-in table: the 16 dye colors and the 11 wood tones. */
    public static ColorTable builtin() {
        return BUILTIN;
    }

    private static ColorTable createBuiltin() {
        Map<String, List<String>> families = new LinkedHashMap<>();
        families.put(DYE, DYE_COLORS);
        families.put(WOOD, WOOD_COLORS);
        return new ColorTable(families, Map.of());
    }

    public Map<String, List<String>> families() {
        return families;
    }

    public Set<String> allColors() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(familyOfColor.keySet()));
    }

    public boolean has(String color) {
        return color != null && familyOfColor.containsKey(color.trim().toLowerCase(Locale.ROOT));
    }

    public String familyOf(String color) {
        return color == null ? null : familyOfColor.get(color.trim().toLowerCase(Locale.ROOT));
    }

    public List<String> colorsOf(String family) {
        return families.getOrDefault(family, List.of());
    }

    /** Color of one block id, or null when the block is not color-classified. */
    public Color of(String blockId) {
        if (blockId == null) {
            return null;
        }
        String id = blockId.trim().toLowerCase(Locale.ROOT);
        String override = blockOverrides.get(id);
        if (override != null) {
            return new Color(familyOfColor.get(override), override);
        }
        String path = id;
        int colon = id.indexOf(':');
        if (colon >= 0) {
            path = id.substring(colon + 1);
        }
        for (String color : prefixColors) {
            int len = color.length();
            if (path.length() > len && path.charAt(len) == '_' && path.startsWith(color)) {
                return new Color(familyOfColor.get(color), color);
            }
        }
        return null;
    }
}
