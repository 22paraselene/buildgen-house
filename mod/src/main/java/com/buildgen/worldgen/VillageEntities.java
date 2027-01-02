package com.buildgen.worldgen;

import com.buildgen.plan.GridPos;
import com.buildgen.plan.VillageMobComponent;
import com.buildgen.plan.WorldEntityIntent;
import com.buildgen.seed.SeedResolver;
import com.buildgen.world.EntitySpawner;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/**
 * Chunk-sliced initial entity plan for a BuildGen village. Mirrors
 * {@link VillageBlocks}: only writes to the supplied fresh {@code ProtoChunk}
 * during initial generation (never on reload, never fetching neighbor chunks),
 * and every planned entity lies inside a chunk already built by this village.
 */
public final class VillageEntities {
    public static final VillageEntities EMPTY = new VillageEntities(Map.of(), "plains");
    static final int MAX_CATS_PER_VILLAGE = 4;

    private final Map<ChunkPos, List<WorldEntityIntent>> slices;
    private final String styleId;

    private VillageEntities(Map<ChunkPos, List<WorldEntityIntent>> slices, String styleId) {
        this.slices = slices;
        this.styleId = styleId == null || styleId.isBlank() ? "plains" : styleId;
    }

    static VillageEntities plan(
            VillageSkeleton.Plan plan, VillageBlocks blocks, long villageSeed, String styleId) {
        Set<ChunkPos> builtChunks = blocks.chunks();
        if (builtChunks.isEmpty()) {
            return new VillageEntities(Map.of(), styleId);
        }

        record Candidate(WorldEntityIntent intent, VillageSkeleton.Role role) {}
        Map<GridPos, Candidate> byPos = new LinkedHashMap<>();
        for (VillageSkeleton.Plot plot : plan.plots()) {
            if (plot.site() == null || plot.site().entities().isEmpty()) {
                continue;
            }
            for (WorldEntityIntent intent : plot.site().entities()) {
                ChunkPos chunk = new ChunkPos(intent.pos().x() >> 4, intent.pos().z() >> 4);
                if (!builtChunks.contains(chunk)) {
                    continue;
                }
                byPos.putIfAbsent(intent.pos(), new Candidate(intent, plot.request().role()));
            }
        }
        if (byPos.isEmpty()) {
            return new VillageEntities(Map.of(), styleId);
        }

        // Apply a deterministic village-wide cap on stray cats, keeping CENTER cats first.
        List<Candidate> cats = new ArrayList<>();
        List<WorldEntityIntent> kept = new ArrayList<>();
        for (Candidate candidate : byPos.values()) {
            if (VillageMobComponent.ENTITY_CAT.equals(candidate.intent().entityId())) {
                cats.add(candidate);
            } else {
                kept.add(candidate.intent());
            }
        }
        if (cats.size() > MAX_CATS_PER_VILLAGE) {
            cats.sort(Comparator
                    .comparingInt((Candidate c) -> catPriority(c.role()))
                    .thenComparingLong(c -> SeedResolver.derive(villageSeed,
                            "village.cat." + c.intent().pos().x() + "," + c.intent().pos().y() + "," + c.intent().pos().z()))
                    .thenComparingInt(c -> c.intent().pos().z())
                    .thenComparingInt(c -> c.intent().pos().x()));
            cats = cats.subList(0, MAX_CATS_PER_VILLAGE);
        }
        for (Candidate cat : cats) {
            kept.add(cat.intent());
        }

        Map<ChunkPos, List<WorldEntityIntent>> grouped = new HashMap<>();
        for (WorldEntityIntent intent : kept) {
            ChunkPos chunk = new ChunkPos(intent.pos().x() >> 4, intent.pos().z() >> 4);
            grouped.computeIfAbsent(chunk, k -> new ArrayList<>()).add(intent);
        }
        grouped.replaceAll((chunk, list) -> {
            list.sort(Comparator.comparingInt((WorldEntityIntent e) -> e.pos().y())
                    .thenComparingInt(e -> e.pos().x())
                    .thenComparingInt(e -> e.pos().z())
                    .thenComparing(WorldEntityIntent::entityId)
                    .thenComparing(WorldEntityIntent::owner));
            return List.copyOf(list);
        });
        return new VillageEntities(Map.copyOf(grouped), styleId);
    }

    public List<WorldEntityIntent> slice(ChunkPos pos) {
        return slices.getOrDefault(pos, List.of());
    }

    Set<ChunkPos> chunks() {
        return Set.copyOf(slices.keySet());
    }

    List<WorldEntityIntent> all() {
        List<WorldEntityIntent> out = new ArrayList<>();
        slices.entrySet().stream()
                .sorted(Comparator.comparingLong(e -> e.getKey().toLong()))
                .forEach(e -> out.addAll(e.getValue()));
        return List.copyOf(out);
    }

    int totalCount() {
        int total = 0;
        for (List<WorldEntityIntent> list : slices.values()) {
            total += list.size();
        }
        return total;
    }

    String styleId() {
        return styleId;
    }

    /**
     * Appends this chunk's initial village entities to a fresh pre-decoration
     * {@code ProtoChunk} right after {@link VillageBlocks#afterCarvers} writes
     * blocks. Idempotent per chunk and never touches neighbor chunks.
     */
    int afterCarvers(ProtoChunk chunk) {
        if (chunk.getPersistedStatus() != ChunkStatus.SURFACE || chunk.isUpgrading()) {
            throw new IllegalStateException("Expected a new pre-decoration chunk");
        }
        List<WorldEntityIntent> slice = slice(chunk.getPos());
        if (slice.isEmpty()) {
            return 0;
        }
        Set<String> existing = existingSignatures(chunk);
        int added = 0;
        for (WorldEntityIntent intent : slice) {
            BlockPos pos = new BlockPos(intent.pos().x(), intent.pos().y(), intent.pos().z());
            if (chunk.isOutsideBuildHeight(pos)
                    || !EntitySpawner.hasClearance(chunk, chunk, pos, intent.entityId())) {
                continue;
            }
            String sig = signature(intent.entityId(), pos.getX(), pos.getY(), pos.getZ());
            if (!existing.add(sig)) {
                continue;
            }
            Holder<Biome> biome = localBiome(chunk, pos);
            String villagerType = EntitySpawner.villagerTypeFor(biome, styleId);
            chunk.addEntity(EntitySpawner.toPendingTag(intent, villagerType));
            added++;
        }
        return added;
    }

    private static int catPriority(VillageSkeleton.Role role) {
        if (role == VillageSkeleton.Role.CENTER) {
            return 0;
        }
        return RoadRaster.publicPlot(role) ? 1 : 2;
    }

    private static Holder<Biome> localBiome(ProtoChunk chunk, BlockPos pos) {
        try {
            return chunk.getNoiseBiome(
                    QuartPos.fromBlock(pos.getX()),
                    QuartPos.fromBlock(pos.getY()),
                    QuartPos.fromBlock(pos.getZ()));
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static Set<String> existingSignatures(ProtoChunk chunk) {
        Set<String> seen = new HashSet<>();
        for (CompoundTag tag : chunk.getEntities()) {
            String id = tag.getString("id");
            if (id.isEmpty() || !tag.contains("Pos", Tag.TAG_LIST)) {
                continue;
            }
            ListTag pos = tag.getList("Pos", Tag.TAG_DOUBLE);
            if (pos.size() == 3) {
                int x = (int) Math.floor(pos.getDouble(0));
                int y = (int) Math.floor(pos.getDouble(1));
                int z = (int) Math.floor(pos.getDouble(2));
                seen.add(signature(id, x, y, z));
            }
        }
        return seen;
    }

    private static String signature(String id, int x, int y, int z) {
        return id + "@" + x + "," + y + "," + z;
    }
}
