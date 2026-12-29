package com.buildgen.worldgen;

import com.buildgen.style.MaterialFamilies;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.MaterialSampler;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.MaterialTags;
import com.buildgen.style.StyleProfile;
import java.util.Locale;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;

/** Resolves one shared road and public paving palette for the village. */
public final class RoadPalette {
    private static final MaterialSlot ROAD = MaterialSlot.of("ROAD");
    private static final MaterialSlot ROAD_SLAB = MaterialSlot.of("ROAD_SLAB");
    private static final MaterialSlot ROAD_STAIRS = MaterialSlot.of("ROAD_STAIRS");
    private static final RoadProfile.Materials VANILLA = new RoadProfile.Materials(
            "minecraft:stone_bricks", "minecraft:stone_brick_slab", "minecraft:stone_brick_stairs");

    private RoadPalette() {}

    /** Call once per village after block registration, then reuse the result for all paving. */
    public static RoadProfile.Materials resolve(StyleProfile style, MaterialTags tags, long seed) {
        return resolve(style,tags,seed,MaterialResolver.resolve(style,tags,seed));
    }

    static RoadProfile.Materials resolve(StyleProfile style, MaterialTags tags, long seed, MaterialPalette palette) {
        String full = fromSlot(palette, ROAD, RoadProfile.Surface.FULL, tags, seed);
        var catalog = style.materials().catalog();
        String slab = companion(catalog, full, "SLAB", RoadProfile.Surface.SLAB, tags);
        String stair = companion(catalog, full, "STAIRS", RoadProfile.Surface.STAIR, tags);
        if (slab == null) slab = fromSlot(palette, ROAD_SLAB, RoadProfile.Surface.SLAB, tags, seed);
        if (stair == null) stair = fromSlot(palette, ROAD_STAIRS, RoadProfile.Surface.STAIR, tags, seed);
        return new RoadProfile.Materials(full == null ? VANILLA.full() : full,
                slab == null ? VANILLA.slab() : slab, stair == null ? VANILLA.stair() : stair);
    }

    private static String fromSlot(MaterialPalette palette, MaterialSlot slot, RoadProfile.Surface surface,
                                   MaterialTags tags, long seed) {
        for (var tier : palette.tiers(slot)) {
            var usable = tier.stream().map(spec -> spec.id()).filter(id -> usable(id, surface, tags)).toList();
            if (!usable.isEmpty()) {
                return MaterialSampler.pick(seed, usable, "materials." + slot.name().toLowerCase(Locale.ROOT) + ".list");
            }
        }
        return null;
    }

    private static String companion(MaterialFamilies.Catalog catalog, String full, String shape,
                                   RoadProfile.Surface surface, MaterialTags tags) {
        if (full == null) return null;
        var fullId = ResourceLocation.tryParse(full);
        for (var family : catalog.families().values()) {
            for (Map<String, String> variant : family.variants().values()) {
                String base = variant.getOrDefault("BLOCK", variant.get("PLANKS"));
                // Family.resolve would substitute another variant when this shape is missing.
                if (base != null && fullId.equals(ResourceLocation.tryParse(base))) {
                    String id = variant.get(shape);
                    if (usable(id, surface, tags)) return id;
                }
            }
        }
        // Outside the explicit family tables, only accept an exact namespaced stem
        // with a registered counterpart of the required block type (e.g. smooth_stone_slab).
        String id = ResourceLocation.fromNamespaceAndPath(fullId.getNamespace(),
                fullId.getPath() + (surface == RoadProfile.Surface.SLAB ? "_slab" : "_stairs")).toString();
        return usable(id, surface, tags) ? id : null;
    }

    private static boolean usable(String id, RoadProfile.Surface surface, MaterialTags tags) {
        if (id == null) return false;
        var key = ResourceLocation.tryParse(id);
        if (key == null || !BuiltInRegistries.BLOCK.containsKey(key) || tags.blockCandidates(id).isEmpty()) {
            return false;
        }
        Block block = BuiltInRegistries.BLOCK.get(key);
        return switch (surface) {
            case FULL -> !(block instanceof SlabBlock || block instanceof StairBlock)
                    && block.defaultBlockState().isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
            case SLAB -> block instanceof SlabBlock;
            case STAIR -> block instanceof StairBlock;
        };
    }
}
