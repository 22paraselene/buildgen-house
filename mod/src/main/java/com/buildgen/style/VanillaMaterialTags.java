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
public final class VanillaMaterialTags implements BlockCatalog {
    public static final VanillaMaterialTags DEFAULT = new VanillaMaterialTags();

    private static final Map<String, List<BlockSpec>> TAGS = tags();

    private VanillaMaterialTags() {
    }

    private static Map<String, List<BlockSpec>> tags() {
        Map<String, List<BlockSpec>> tags = new LinkedHashMap<>();
        tags.put("minecraft:planks", specs(
                "oak_planks", "spruce_planks", "birch_planks", "jungle_planks",
                "acacia_planks", "dark_oak_planks", "mangrove_planks", "cherry_planks",
                "bamboo_planks", "crimson_planks", "warped_planks"));
        tags.put("minecraft:logs", specs(
                "oak_log", "spruce_log", "birch_log", "jungle_log",
                "acacia_log", "dark_oak_log", "mangrove_log", "cherry_log",
                "crimson_stem", "warped_stem"));
        tags.put("minecraft:wooden_stairs", specs(
                "oak_stairs", "spruce_stairs", "birch_stairs", "jungle_stairs",
                "acacia_stairs", "dark_oak_stairs", "mangrove_stairs", "cherry_stairs",
                "bamboo_stairs", "crimson_stairs", "warped_stairs"));
        tags.put("minecraft:wooden_slabs", specs(
                "oak_slab", "spruce_slab", "birch_slab", "jungle_slab",
                "acacia_slab", "dark_oak_slab", "mangrove_slab", "cherry_slab",
                "bamboo_slab", "crimson_slab", "warped_slab"));
        tags.put("minecraft:wooden_doors", specs(
                "oak_door", "spruce_door", "birch_door", "jungle_door",
                "acacia_door", "dark_oak_door", "mangrove_door", "cherry_door",
                "bamboo_door", "crimson_door", "warped_door"));
        tags.put("minecraft:wooden_fences", specs(
                "oak_fence", "spruce_fence", "birch_fence", "jungle_fence",
                "acacia_fence", "dark_oak_fence", "mangrove_fence", "cherry_fence",
                "bamboo_fence", "crimson_fence", "warped_fence"));
        tags.put("minecraft:glass_panes", specs("glass_pane"));
        tags.put("minecraft:base_stone_overworld", specs(
                "stone", "granite", "diorite", "andesite", "deepslate", "tuff"));
        // Colored vanilla families for the house color palette (block selectors).
        tags.put("minecraft:wool", specs(
                "white_wool", "orange_wool", "magenta_wool", "light_blue_wool", "yellow_wool",
                "lime_wool", "pink_wool", "gray_wool", "light_gray_wool", "cyan_wool",
                "purple_wool", "blue_wool", "brown_wool", "green_wool", "red_wool",
                "black_wool"));
        tags.put("minecraft:beds", specs(
                "white_bed", "orange_bed", "magenta_bed", "light_blue_bed", "yellow_bed",
                "lime_bed", "pink_bed", "gray_bed", "light_gray_bed", "cyan_bed",
                "purple_bed", "blue_bed", "brown_bed", "green_bed", "red_bed",
                "black_bed"));
        tags.put("minecraft:terracotta", specs(
                "white_terracotta", "orange_terracotta", "magenta_terracotta",
                "light_blue_terracotta", "yellow_terracotta", "lime_terracotta",
                "pink_terracotta", "gray_terracotta", "light_gray_terracotta",
                "cyan_terracotta", "purple_terracotta", "blue_terracotta",
                "brown_terracotta", "green_terracotta", "red_terracotta",
                "black_terracotta"));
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

    @Override
    public boolean available(String blockId) {
        return blockId != null && blockId.startsWith("minecraft:");
    }

    @Override
    public List<String> tagIds(String tag) {
        List<String> ids = new java.util.ArrayList<>();
        for (BlockSpec block : TAGS.getOrDefault(tag, List.of())) {
            ids.add(block.id());
        }
        return List.copyOf(ids);
    }
}
