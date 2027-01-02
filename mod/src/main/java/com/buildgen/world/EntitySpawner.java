package com.buildgen.world;

import com.buildgen.plan.StableRandom;
import com.buildgen.plan.VillageMobComponent;
import com.buildgen.plan.WorldEntityIntent;
import java.util.List;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.npc.VillagerType;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Single NBT and spawn path for planned entities shared by worldgen
 * ({@code ProtoChunk.addEntity}) and live command placement
 * ({@code /buildgen generate ... true}).
 *
 * <p>Uses vanilla Minecraft 1.21.1 structure-entity conventions: villagers
 * start with {@code profession: "minecraft:none"} and {@code level: 1} so
 * Minecraft's native POI system claims nearby beds, bells and workstations
 * without locking trades; biome outfits come from {@link VillagerType#byBiome}
 * with a style fallback.</p>
 */
public final class EntitySpawner {
    private static final int BABY_AGE = -24000;
    private static final int HORSE_COLORS = 7;
    private static final int HORSE_MARKINGS = 5;

    private EntitySpawner() {
    }

    /** Validates every planned entity id against the live entity registry before any world write. */
    public static void validateAll(List<WorldEntityIntent> entities) {
        for (WorldEntityIntent intent : entities) {
            requireRegisteredType(intent.entityId());
        }
    }

    public static EntityType<?> requireRegisteredType(String entityId) {
        ResourceLocation id = ResourceLocation.tryParse(entityId);
        if (id == null || !BuiltInRegistries.ENTITY_TYPE.containsKey(id)) {
            throw new IllegalArgumentException("未注册的实体 ID: " + entityId);
        }
        return BuiltInRegistries.ENTITY_TYPE.get(id);
    }

    /** Resolves vanilla villager biome outfit, falling back to style id when biome is unavailable. */
    public static String villagerTypeFor(Holder<Biome> biome, String fallbackStyleId) {
        if (biome != null) {
            VillagerType type = VillagerType.byBiome(biome);
            ResourceLocation key = BuiltInRegistries.VILLAGER_TYPE.getKey(type);
            if (key != null) {
                return key.toString();
            }
        }
        String style = fallbackStyleId == null ? "" : fallbackStyleId.toLowerCase(Locale.ROOT);
        return switch (style) {
            case "desert" -> "minecraft:desert";
            case "taiga" -> "minecraft:taiga";
            case "savanna" -> "minecraft:savanna";
            case "snow", "snowy" -> "minecraft:snow";
            case "jungle" -> "minecraft:jungle";
            case "swamp" -> "minecraft:swamp";
            default -> "minecraft:plains";
        };
    }

    /**
     * Builds the vanilla entity NBT compound stored in a {@code ProtoChunk}
     * (loaded once when promoted to {@code LevelChunk}) or loaded directly into
     * a {@code ServerLevel} on command placement.
     */
    public static CompoundTag toPendingTag(WorldEntityIntent intent, String villagerTypeId) {
        requireRegisteredType(intent.entityId());
        CompoundTag tag = new CompoundTag();
        tag.putString("id", intent.entityId());

        ListTag pos = new ListTag();
        pos.add(DoubleTag.valueOf(intent.pos().x() + 0.5));
        pos.add(DoubleTag.valueOf(intent.pos().y()));
        pos.add(DoubleTag.valueOf(intent.pos().z() + 0.5));
        tag.put("Pos", pos);

        ListTag motion = new ListTag();
        motion.add(DoubleTag.valueOf(0.0));
        motion.add(DoubleTag.valueOf(0.0));
        motion.add(DoubleTag.valueOf(0.0));
        tag.put("Motion", motion);

        ListTag rotation = new ListTag();
        rotation.add(FloatTag.valueOf(intent.facing().toYRot()));
        rotation.add(FloatTag.valueOf(0.0f));
        tag.put("Rotation", rotation);

        if (intent.persistent()) {
            tag.putBoolean("PersistenceRequired", true);
        }
        if (intent.baby()) {
            tag.putInt("Age", BABY_AGE);
        }

        switch (intent.entityId()) {
            case VillageMobComponent.ENTITY_VILLAGER -> {
                CompoundTag data = new CompoundTag();
                data.putInt("level", 1);
                data.putString("profession", "minecraft:none");
                data.putString("type", normalizeVillagerType(villagerTypeId));
                tag.put("VillagerData", data);
                tag.putInt("Xp", 0);
                // Matches vanilla MobSpawnType.STRUCTURE so adults immediately acquire nearby job sites.
                if (!intent.baby()) {
                    tag.putBoolean("AssignProfessionWhenSpawned", true);
                }
            }
            case VillageMobComponent.ENTITY_IRON_GOLEM -> {
                tag.putBoolean("PlayerCreated", false);
                tag.putBoolean("PersistenceRequired", true);
            }
            case VillageMobComponent.ENTITY_CAT -> {
                if (!intent.variant().isEmpty()) {
                    tag.putString("variant", intent.variant());
                }
                tag.putBoolean("PersistenceRequired", true);
            }
            case VillageMobComponent.ENTITY_HORSE -> {
                int color = Math.floorMod(intent.entitySeed(), HORSE_COLORS);
                int markings = Math.floorMod(Long.rotateRight(intent.entitySeed(), 17), HORSE_MARKINGS);
                tag.putInt("Variant", (color & 0xFF) | ((markings & 0xFF) << 8));
                tag.putBoolean("PersistenceRequired", true);
                // Vanilla AbstractHorse defaults MAX_HEALTH=53.0 unless randomizeAttributes() runs;
                // loading from NBT bypasses finalizeSpawn(), so populate legal vanilla-range stats here.
                StableRandom rng = new StableRandom(intent.entitySeed() ^ 0x6A09E667F3BCC909L);
                float maxHealth = 15.0f + rng.nextInt(8) + rng.nextInt(9);
                double movementSpeed = (0.45f + rng.nextDouble() * 0.3 + rng.nextDouble() * 0.3
                        + rng.nextDouble() * 0.3) * 0.25;
                double jumpStrength = 0.4f + rng.nextDouble() * 0.2 + rng.nextDouble() * 0.2
                        + rng.nextDouble() * 0.2;
                ListTag attributes = new ListTag();
                attributes.add(attributeTag(Attributes.MAX_HEALTH, maxHealth));
                attributes.add(attributeTag(Attributes.MOVEMENT_SPEED, movementSpeed));
                attributes.add(attributeTag(Attributes.JUMP_STRENGTH, jumpStrength));
                tag.put("attributes", attributes);
                tag.putFloat("Health", maxHealth);
            }
            default -> {
            }
        }
        return tag;
    }

    /**
     * Verifies solid non-hazardous floor support and fluid/hazard/collision-free
     * vertical headroom for the entity column without reading neighbor chunks.
     * Shared by ProtoChunk worldgen and live ServerLevel spawning.
     */
    public static boolean hasClearance(
            BlockGetter blocks, LevelHeightAccessor height, BlockPos feet, String entityId) {
        if (height.isOutsideBuildHeight(feet.below())) {
            return false;
        }
        BlockState below = blocks.getBlockState(feet.below());
        if (!below.blocksMotion() || !below.getFluidState().isEmpty() || isHazardousFloor(below)) {
            return false;
        }
        int headroom = switch (entityId) {
            case VillageMobComponent.ENTITY_IRON_GOLEM -> 3;
            case VillageMobComponent.ENTITY_VILLAGER, VillageMobComponent.ENTITY_HORSE -> 2;
            default -> 1;
        };
        for (int dy = 0; dy < headroom; dy++) {
            BlockPos check = feet.above(dy);
            if (height.isOutsideBuildHeight(check)) {
                return false;
            }
            BlockState state = blocks.getBlockState(check);
            if (state.blocksMotion() || !state.getFluidState().isEmpty() || isHazardousSpace(state)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isHazardousFloor(BlockState state) {
        return state.is(Blocks.MAGMA_BLOCK)
                || state.is(Blocks.CAMPFIRE)
                || state.is(Blocks.SOUL_CAMPFIRE)
                || state.is(BlockTags.CAMPFIRES)
                || state.is(Blocks.CACTUS)
                || isHazardousSpace(state);
    }

    private static boolean isHazardousSpace(BlockState state) {
        return state.is(Blocks.FIRE)
                || state.is(Blocks.SOUL_FIRE)
                || state.is(BlockTags.FIRE)
                || state.is(Blocks.POWDER_SNOW)
                || state.is(Blocks.SWEET_BERRY_BUSH)
                || state.is(Blocks.WITHER_ROSE)
                || state.is(Blocks.CACTUS);
    }

    private static CompoundTag attributeTag(Holder<Attribute> attribute, double base) {
        CompoundTag entry = new CompoundTag();
        entry.putString("id", attribute.unwrapKey().orElseThrow().location().toString());
        entry.putDouble("base", base);
        return entry;
    }

    /** Spawns planned entities into a live {@link ServerLevel} after blocks are committed. */
    public static int spawnAll(ServerLevel level, List<WorldEntityIntent> entities, String styleId) {
        return spawn(level, entities, styleId, false);
    }

    /** Natural plot replay uses stable identities; manually repeated commands are independent placements. */
    public static int spawnVillage(ServerLevel level, List<WorldEntityIntent> entities, String styleId) {
        return spawn(level, entities, styleId, true);
    }

    public static java.util.UUID villageId(WorldEntityIntent intent) {
        var p = intent.pos();
        String key = "buildgen:village/" + intent.entityId() + "/" + intent.entitySeed() + "/" + p.x() + "/" + p.y() + "/" + p.z();
        return java.util.UUID.nameUUIDFromBytes(key.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static int spawn(ServerLevel level, List<WorldEntityIntent> entities, String styleId, boolean village) {
        if (entities.isEmpty()) {
            return 0;
        }
        int spawned = 0;
        for (WorldEntityIntent intent : entities) {
            BlockPos pos = new BlockPos(intent.pos().x(), intent.pos().y(), intent.pos().z());
            var id = village ? villageId(intent) : null;
            if (id != null && level.getEntity(id) != null) continue;
            if (!hasClearance(level, level, pos, intent.entityId())) {
                continue;
            }
            Holder<Biome> biome = level.getBiome(pos);
            CompoundTag tag = toPendingTag(intent, villagerTypeFor(biome, styleId));
            if (id != null) tag.putUUID("UUID", id);
            Entity loaded = EntityType.loadEntityRecursive(tag, level, entity -> entity);
            if (loaded != null && level.tryAddFreshEntityWithPassengers(loaded)) {
                spawned++;
            }
        }
        return spawned;
    }

    private static String normalizeVillagerType(String villagerTypeId) {
        if (villagerTypeId == null || villagerTypeId.isBlank()) {
            return "minecraft:plains";
        }
        ResourceLocation id = ResourceLocation.tryParse(villagerTypeId);
        if (id != null && BuiltInRegistries.VILLAGER_TYPE.containsKey(id)) {
            return id.toString();
        }
        return "minecraft:plains";
    }
}
