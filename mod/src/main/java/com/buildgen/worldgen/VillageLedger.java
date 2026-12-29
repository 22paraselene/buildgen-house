package com.buildgen.worldgen;

import com.buildgen.geom.RectInt;
import com.buildgen.worldgen.VillagePredictor.Reservation;
import com.buildgen.worldgen.VillagePredictor.Status;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.minecraft.world.level.storage.LevelResource;

/** 维度内的提交点。工作线程只拿 Request 快照，存储访问与最终复核由创建账本的服务端线程串行完成。 */
public final class VillageLedger extends SavedData {
    static final String ID = "buildgen_village_ledger";
    private static final int VERSION = 1;
    private final Thread owner = Thread.currentThread();
    private final long worldSeed;
    private final Map<Long, Decision> decisions = new HashMap<>();
    private final Map<Long, Set<Long>> finished = new HashMap<>();

    /** footprint 含过渡带，采用方块半开边界；空占位只表示该版本已确认无址。 */
    public record Decision(long cell, String revision, Optional<Reservation> claim, int groundY) {
        public Decision {
            if (revision.isBlank()) throw new IllegalArgumentException("Invalid decision");
            claim.ifPresent(c -> {
                if (!c.footprint().contains(c.center().getMiddleBlockX(), c.center().getMiddleBlockZ()))
                    throw new IllegalArgumentException("Center outside influence");
            });
        }
    }

    VillageLedger(long worldSeed) { this.worldSeed = worldSeed; }

    public static VillageLedger get(ServerLevel level) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Ledger requires the server thread");
        Path root = level.getServer().getWorldPath(LevelResource.ROOT);
        return open(level.getDataStorage(), DimensionType.getStorageFolder(level.dimension(), root).resolve("data"), level.getSeed());
    }

    static VillageLedger open(DimensionDataStorage storage, Path directory, long seed) {
        var factory = new Factory<>(() -> new VillageLedger(seed), (tag, lookup) -> load(tag, seed));
        var loaded = storage.get(factory, ID);
        if (loaded != null) {
            if (loaded.worldSeed != seed) throw new IllegalStateException("Wrong ledger seed");
            return loaded;
        }
        // DimensionDataStorage 会把反序列化异常折为 null。只在确认没有旧文件时才允许初始化。
        if (!Files.notExists(directory.resolve(ID + ".dat"))) throw new IllegalStateException("Unreadable village ledger");
        return storage.computeIfAbsent(factory, ID);
    }

    private void checkThread() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("Wrong ledger thread");
    }

    public Optional<Decision> decision(int x, int z) {
        checkThread();
        return Optional.ofNullable(decisions.get(ChunkPos.asLong(x, z)));
    }

    public VillagePredictor.Request request(int x, int z, String revision) {
        var previous = decision(x, z);
        boolean known = previous.filter(d -> d.claim().isPresent() || d.revision().equals(revision)).isPresent();
        var neighbors = new ArrayList<Reservation>();
        if (!known) for (var d : decisions.values()) d.claim().ifPresent(neighbors::add);
        return new VillagePredictor.Request(x, z, known, neighbors);
    }

    /** 仅提交明确的结果；空返回要求调用方区分临时失败与并发占位冲突，不落负记录。 */
    public Optional<Decision> commit(VillagePredictor.Request request, String revision, VillagePredictor.Result result,
                                     RectInt influence, int distance) {
        var old = decision(request.cellX(), request.cellZ());
        if (old.isPresent() && (old.get().claim().isPresent() || old.get().revision().equals(revision))) return old;
        long key = ChunkPos.asLong(request.cellX(), request.cellZ());
        Decision decision;
        if (result.status() == Status.NO_SITE && result.missing() == 0) {
            decision = new Decision(key, revision, Optional.empty(), 0);
        } else if (result.status() == Status.SELECTED) {
            var s = result.site().orElseThrow().center();
            var claim = new Reservation(new ChunkPos(s.x() >> 4, s.z() >> 4), influence, distance);
            if (conflicts(claim)) return Optional.empty();
            decision = new Decision(key, revision, Optional.of(claim), s.floorY());
        } else return Optional.empty();
        decisions.put(key, decision);
        setDirty();
        return Optional.of(decision);
    }

    private boolean conflicts(Reservation claim) {
        for (var d : decisions.values()) {
            if (d.claim().isPresent() && VillagePredictor.conflicts(claim.center(), claim.footprint(),
                    claim.minDistanceChunks(), d.claim().get())) return true;
        }
        return false;
    }

    public List<Decision> intersecting(ChunkPos chunk) {
        checkThread();
        var area = chunkArea(chunk);
        return decisions.values().stream().filter(d -> d.claim().filter(c -> area.intersects(c.footprint())).isPresent()).toList();
    }

    private static RectInt chunkArea(ChunkPos chunk) {
        int x = Math.multiplyExact(chunk.x, 16), z = Math.multiplyExact(chunk.z, 16);
        return new RectInt(x, Math.addExact(x, 16), z, Math.addExact(z, 16));
    }

    public boolean isBuilt(long cell, ChunkPos chunk) {
        checkThread();
        return finished.getOrDefault(cell, Set.of()).contains(chunk.toLong());
    }

    public void markBuilt(long cell, ChunkPos chunk) {
        checkThread();
        var d = decisions.get(cell);
        if (d == null || d.claim().isEmpty() || !d.claim().get().footprint().intersects(chunkArea(chunk)))
            throw new IllegalArgumentException("Unclaimed chunk");
        if (finished.computeIfAbsent(cell, k -> new HashSet<>()).add(chunk.toLong())) setDirty();
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        checkThread();
        tag.putInt("version", VERSION);
        tag.putLong("seed", worldSeed);
        var list = new ListTag();
        for (var d : decisions.values()) {
            var row = new CompoundTag();
            row.putLong("cell", d.cell());
            row.putString("revision", d.revision());
            row.putBoolean("claimed", d.claim().isPresent());
            d.claim().ifPresent(c -> {
                var b = c.footprint();
                row.putLong("center", c.center().toLong());
                row.putIntArray("bounds", new int[]{b.x0(), b.x1(), b.z0(), b.z1()});
                row.putInt("ground", d.groundY());
                row.putInt("distance", c.minDistanceChunks());
                row.put("built", new LongArrayTag(finished.getOrDefault(d.cell(), Set.of()).stream().mapToLong(Long::longValue).sorted().toArray()));
            });
            list.add(row);
        }
        tag.put("decisions", list);
        return tag;
    }

    static VillageLedger load(CompoundTag tag, long seed) {
        if (!tag.contains("version", Tag.TAG_INT) || tag.getInt("version") != VERSION || !tag.contains("seed", Tag.TAG_LONG) || tag.getLong("seed") != seed
                || !(tag.get("decisions") instanceof ListTag list)) throw new IllegalArgumentException("Unknown ledger format or world");
        var ledger = new VillageLedger(seed);
        for (Tag element : list) {
            if (!(element instanceof CompoundTag row) || !row.contains("cell", Tag.TAG_LONG) || !row.contains("claimed", Tag.TAG_BYTE))
                throw new IllegalArgumentException("Incomplete decision");
            long key = row.getLong("cell");
            if (ledger.decisions.containsKey(key)) throw new IllegalArgumentException("Duplicate decision");
            String revision = row.getString("revision");
            if (row.getByte("claimed") == 0 && row.size() == 3) {
                ledger.decisions.put(key, new Decision(key, revision, Optional.empty(), 0));
                continue;
            }
            if (row.getByte("claimed") != 1) throw new IllegalArgumentException("Invalid claim marker");
            int[] b = row.getIntArray("bounds");
            if (b.length != 4 || !row.contains("center", Tag.TAG_LONG) || !row.contains("ground", Tag.TAG_INT)
                    || !row.contains("distance", Tag.TAG_INT) || !row.contains("built", Tag.TAG_LONG_ARRAY))
                throw new IllegalArgumentException("Incomplete claim");
            var claim = new Reservation(new ChunkPos(row.getLong("center")), new RectInt(b[0], b[1], b[2], b[3]), row.getInt("distance"));
            if (ledger.conflicts(claim)) throw new IllegalArgumentException("Conflicting claims");
            ledger.decisions.put(key, new Decision(key, revision, Optional.of(claim), row.getInt("ground")));
            for (long chunk : row.getLongArray("built")) ledger.markBuilt(key, new ChunkPos(chunk));
        }
        ledger.setDirty(false);
        return ledger;
    }
}
