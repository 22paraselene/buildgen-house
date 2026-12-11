package com.buildgen.plan;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.core.Direction;

/**
 * A block identified by its registry name plus the explicit block-state
 * properties the plan requires.
 *
 * <p>Planning and tests stay registry-free: only the world layer resolves the id
 * and applies the property map. A component that needs a non-default state must
 * say so here — stairs carry {@code facing/half/shape}, slabs carry
 * {@code type}, doors carry {@code facing/half/hinge}. Property names and values
 * are the same strings used by {@code BlockState}, for example
 * {@code facing=north}, {@code half=top}, {@code shape=straight},
 * {@code type=top}.</p>
 */
public record BlockSpec(String id, Map<String, String> properties) {
    public static final BlockSpec AIR = new BlockSpec("minecraft:air", Map.of());

    public BlockSpec {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(properties, "properties");
        if (id.isBlank()) {
            throw new IllegalArgumentException("block id must not be blank");
        }
        for (Map.Entry<String, String> entry : properties.entrySet()) {
            if (entry.getKey() == null || entry.getKey().isBlank()
                    || entry.getValue() == null || entry.getValue().isBlank()) {
                throw new IllegalArgumentException(
                        "block property names and values must not be blank: " + entry);
            }
        }
        properties = Collections.unmodifiableMap(new LinkedHashMap<>(properties));
    }

    public static BlockSpec of(String id) {
        return new BlockSpec(id, Map.of());
    }

    /** Returns a spec with an explicit property map; later entries keep insertion order. */
    public static BlockSpec with(String id, Map<String, String> properties) {
        return new BlockSpec(id, properties);
    }

    /**
     * A straight stair: {@code facing} is the rise direction, {@code half} is
     * the occupied half of the block, and {@code shape} is pinned to straight so
     * the compiler does not depend on a neighbour-driven default.
     */
    public static BlockSpec stair(String id, Direction facing, boolean top) {
        Objects.requireNonNull(facing, "facing");
        if (!facing.getAxis().isHorizontal()) {
            throw new IllegalArgumentException("stair facing must be horizontal: " + facing);
        }
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put("facing", facing.getSerializedName());
        properties.put("half", top ? "top" : "bottom");
        properties.put("shape", "straight");
        return new BlockSpec(id, properties);
    }

    /** A slab with an explicit {@code type}; spiral treads use {@code type=top}. */
    public static BlockSpec slab(String id, boolean top) {
        return new BlockSpec(id, Map.of("type", top ? "top" : "bottom"));
    }

    /** A 1x2 door half; {@code upper} selects the second block of the door. */
    public static BlockSpec door(String id, Direction facing, boolean upper) {
        return door(id, facing, upper, false);
    }

    /**
     * A 1x2 door half with an explicit hinge. A mirrored pair uses one
     * {@code left} leaf and one {@code right} leaf with the same facing so the
     * two handles meet and the hinges sit on the outer edges.
     */
    public static BlockSpec door(String id, Direction facing, boolean upper, boolean rightHinge) {
        Objects.requireNonNull(facing, "facing");
        if (!facing.getAxis().isHorizontal()) {
            throw new IllegalArgumentException("door facing must be horizontal: " + facing);
        }
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put("facing", facing.getSerializedName());
        properties.put("half", upper ? "upper" : "lower");
        properties.put("hinge", rightHinge ? "right" : "left");
        return new BlockSpec(id, properties);
    }

    public Optional<String> property(String name) {
        return Optional.ofNullable(properties.get(name));
    }
}