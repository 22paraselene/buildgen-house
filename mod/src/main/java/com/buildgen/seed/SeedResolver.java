package com.buildgen.seed;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.OptionalLong;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Resolves the root seed once and derives stable named subseeds. The root seed
 * is never mixed with the world seed: an explicit seed must reproduce the same
 * plan on any world.
 */
public final class SeedResolver {
    private SeedResolver() {
    }

    public static long resolve(OptionalLong requested) {
        if (requested == null) {
            throw new NullPointerException("requested");
        }
        return requested.isPresent() ? requested.getAsLong() : ThreadLocalRandom.current().nextLong();
    }

    /**
     * Stable across JVM runs: SHA-256 over the big-endian root seed, the UTF-8
     * name length, and the name, truncated to 64 bits. Same root and name always
     * give the same value; changing either changes the value.
     */
    public static long derive(long rootSeed, String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("subseed name must not be blank");
        }
        byte[] nameBytes = name.getBytes(StandardCharsets.UTF_8);
        ByteBuffer input = ByteBuffer.allocate(Long.BYTES + Integer.BYTES + nameBytes.length);
        input.putLong(rootSeed).putInt(nameBytes.length).put(nameBytes);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.array());
            return ByteBuffer.wrap(digest).getLong();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /**
     * Per-container loot seed for a building: the resolved building seed and the
     * final world block position, never the world seed. Command placement and
     * village generation both call this, so adjacent double-chest halves each
     * receive their own stable seed at their own coordinate.
     */
    public static long lootSeed(long buildingSeed, int x, int y, int z) {
        return derive(buildingSeed, "loot.container." + x + "," + y + "," + z);
    }

    /**
     * Per-entity seed for a planned spawn: the resolved building seed, final
     * world standing cell, and entity registry id, never mixed with the world
     * seed directly. Command placement and village generation share this.
     */
    public static long entitySeed(long buildingSeed, int x, int y, int z, String entityId) {
        return derive(buildingSeed, "entity." + entityId + "." + x + "," + y + "," + z);
    }
}
