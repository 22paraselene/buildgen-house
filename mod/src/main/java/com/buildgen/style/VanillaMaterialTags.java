package com.buildgen.style;

import com.buildgen.plan.BlockSpec;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Static vanilla tag tables for the planning layer. These are the grade-3
 * fallback candidates: block ids are vanilla so every generated house works
 * without any mod or datapack. A world-backed tag source should be layered on
 * top later; this class only answers the built-in vanilla tags.
 */
public final class VanillaMaterialTags implements MaterialTags {
    public static final VanillaMaterialTags DEFAULT = new VanillaMaterialTags();

    private static final Map<String, List<BlockSpec>> TAGS = tags();

    private VanillaMaterialTags() {
    }

    private static Map<String, List<BlockSpec>> tags() {
        Map<String, List<BlockSpec>> tags = new LinkedHashMap<>();
        tags.put("minecraft:planks", specs(
                "oak_planks", "spruce_planks", "birch_planks", "jungle_planks",
                "acacia_planks", "dark_oak_planks", "mangrove_planks", "cherry_planks"));
        tags.put("minecraft:logs", specs(
                "oak_log", "spruce_log", "birch_log", "jungle_log",
                "acacia_log", "dark_oak_log", "mangrove_log", "cherry_log"));
        tags.put("minecraft:wooden_stairs", specs(
                "oak_stairs", "spruce_stairs", "birch_stairs", "jungle_stairs",
                "acacia_stairs", "dark_oak_stairs", "mangrove_stairs", "cherry_stairs"));
        tags.put("minecraft:wooden_slabs", specs(
                "oak_slab", "spruce_slab", "birch_slab", "jungle_slab",
                "acacia_slab", "dark_oak_slab", "mangrove_slab", "cherry_slab"));
        tags.put("minecraft:wooden_doors", specs(
                "oak_door", "spruce_door", "birch_door", "jungle_door",
                "acacia_door", "dark_oak_door", "mangrove_door", "cherry_door"));
        tags.put("minecraft:wooden_fences", specs(
                "oak_fence", "spruce_fence", "birch_fence", "jungle_fence",
                "acacia_fence", "dark_oak_fence", "mangrove_fence", "cherry_fence"));
        tags.put("minecraft:glass_panes", specs("glass_pane"));
        tags.put("minecraft:base_stone_overworld", specs(
                "stone", "granite", "diorite", "andesite", "deepslate", "tuff"));
        return Map.copyOf(tags);
    }

    private static List<BlockSpec> specs(String... paths) {
        List<BlockSpec> blocks = new java.util.ArrayList<>();
        for (String path : paths) {
            blocks.add(BlockSpec.of("minecraft:" + path));
        }
        return List.copyOf(blocks);
    }

    @Override
    public List<BlockSpec> candidates(String tag) {
        return TAGS.getOrDefault(tag, List.of());
    }
}