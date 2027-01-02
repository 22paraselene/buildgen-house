package com.buildgen.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Vanilla wood types and block-id mapping for the style wood whitelist.
 *
 * <p>The style's {@code wood} list may only name the eleven wood types that
 * exist in Minecraft 1.21.1. Blocks are classified by the {@code _}-separated
 * words of the block path: {@code dark_oak_table} belongs to {@code dark_oak}
 * (longest match wins), {@code stripped_oak_log} and
 * {@code another_furniture:oak_chair} to {@code oak}, while
 * {@code minecraft:bookshelf}, {@code minecraft:barrel} or
 * {@code another_furniture:white_sofa} carry no wood type and are never
 * filtered. Modded furniture that follows {@code <wood>_<piece>} naming is
 * therefore mapped without per-mod tables.</p>
 */
public final class WoodTypes {
    /** Vanilla 1.21.1 wood types; the order is the whitelist order. */
    public static final List<String> VANILLA_WOODS = List.of(
            "oak", "spruce", "birch", "jungle", "acacia", "dark_oak",
            "mangrove", "cherry", "bamboo", "crimson", "warped");

    /** Compatibility default for legacy rules without a style whitelist; loaded style packs use all vanilla woods when wood is omitted. */
    public static final List<String> DEFAULT_WOODS = List.of("oak");

    /** Wood names that contain another wood name; check longer names first. */
    private static final List<String> BY_MATCH_LENGTH = List.of(
            "dark_oak", "mangrove", "crimson", "warped", "bamboo", "cherry",
            "spruce", "jungle", "acacia", "birch", "oak");

    private record WoodPattern(String wood, String[] words) {
    }

    private static final List<WoodPattern> PATTERNS = BY_MATCH_LENGTH.stream()
            .map(wood -> new WoodPattern(wood, splitWords(wood).toArray(String[]::new)))
            .toList();

    private WoodTypes() {
    }

    public static boolean isVanillaWood(String name) {
        return name != null && VANILLA_WOODS.contains(name.trim().toLowerCase(Locale.ROOT));
    }

    /**
     * The wood type of a block id, or null when the id carries no vanilla wood
     * word. Matching is word-bounded: {@code oak} matches {@code oak_planks},
     * {@code stripped_oak_log} and {@code another_furniture:oak_chair}, but not
     * an unrelated word such as {@code cloak}.
     */
    public static String woodOf(String blockId) {
        Match match = match(blockId);
        return match == null ? null : match.wood();
    }

    /**
     * Replaces the wood word of a block id with {@code wood}; non-wood block
     * ids are returned unchanged. Used only by the legacy {@code block}
     * selector color fallback in {@code BlockSelector}; material slots express
     * substitutions with explicit templates and never remap literal ids.
     */
    public static String remap(String blockId, String wood) {
        if (blockId == null || wood == null || !isVanillaWood(wood)) {
            return blockId;
        }
        String target = wood.trim().toLowerCase(Locale.ROOT);
        Match match = match(blockId);
        if (match == null) {
            return blockId;
        }
        List<String> words = splitWords(pathOf(blockId));
        List<String> replacement = splitWords(target);
        List<String> out = new ArrayList<>(words.size() - (match.end() - match.start()) + replacement.size());
        out.addAll(words.subList(0, match.start()));
        out.addAll(replacement);
        out.addAll(words.subList(match.end(), words.size()));
        String path = String.join("_", out);
        int colon = blockId.indexOf(':');
        return colon >= 0 ? blockId.substring(0, colon + 1) + path : path;
    }

    /** The first id in {@code ids} whose wood type is {@code wood}. */
    public static String pickForWood(String blockId, String wood) {
        String current = woodOf(blockId);
        return current == null || wood.equals(current) ? blockId : remap(blockId, wood);
    }

    private record Match(String wood, int start, int end) {
    }

    private static Match match(String blockId) {
        if (blockId == null || blockId.isBlank()) {
            return null;
        }
        List<String> words = splitWords(pathOf(blockId.trim().toLowerCase(Locale.ROOT)));
        int wordCount = words.size();
        for (WoodPattern pattern : PATTERNS) {
            String[] woodWords = pattern.words();
            int pLen = woodWords.length;
            for (int i = 0; i + pLen <= wordCount; i++) {
                boolean hit = true;
                for (int j = 0; j < pLen; j++) {
                    if (!words.get(i + j).equals(woodWords[j])) {
                        hit = false;
                        break;
                    }
                }
                if (hit) {
                    return new Match(pattern.wood(), i, i + pLen);
                }
            }
        }
        return null;
    }

    private static String pathOf(String blockId) {
        int colon = blockId.indexOf(':');
        return colon >= 0 ? blockId.substring(colon + 1) : blockId;
    }

    private static List<String> splitWords(String path) {
        List<String> out = new ArrayList<>();
        int start = 0;
        int len = path.length();
        while (start < len) {
            int sep = path.indexOf('_', start);
            int end = sep < 0 ? len : sep;
            if (end > start) {
                out.add(path.substring(start, end));
            }
            if (sep < 0) {
                break;
            }
            start = sep + 1;
        }
        return out;
    }
}
