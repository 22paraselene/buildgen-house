package com.buildgen.config;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Block-state mapping table for blocks whose states differ from the vanilla
 * default naming ({@code configs/state_mappings.json}).
 *
 * <p>Keys are block ids or {@code prefix*suffix} patterns ({@code *} matches any
 * text). Exact ids win; otherwise patterns are tried in declaration order. A hit
 * replaces the whole state map computed by the token's default vanilla writer
 * (it is not merged), so a mapped block never keeps a vanilla property it does
 * not have; values are the mapping's defaults. Explicit token properties then
 * override those defaults for properties the mapping declares, so a template can
 * open a curtain or toggle a mapped block without editing the mapping. A token
 * property the mapping does not declare (for example a vanilla fallback's
 * {@code bottom}/{@code distance} on scaffolding) is never injected into the
 * mapped mod block. Values may be literals, {@code $variable}, or
 * {@code {"var": "$name", "map": {"a": "b"}}} value translations.</p>
 *
 * <p>Variables come from the token's default state plus semantic values:
 * {@code $facing}/{@code $facingOpposite} (semantic front direction in world
 * coordinates), {@code $tangent}/{@code $tangentOpposite},
 * {@code $connection} (lower-case single/left/middle/right/...),
 * {@code $shape} (stair shape), {@code $half} (top/bottom or lower/upper), and
 * every default-state property name ({@code $part}, {@code $open}, ...).</p>
 */
public final class StateMappings {
    public static final StateMappings EMPTY = new StateMappings(Map.of());

    public sealed interface Value permits Literal, Var, VarMap {
    }

    public record Literal(String value) implements Value {
    }

    public record Var(String name) implements Value {
    }

    public record VarMap(String name, Map<String, String> map) implements Value {
        public VarMap {
            if (name == null || name.isBlank()) {
                throw new ConfigException("state mapping var name must not be blank");
            }
            map = Map.copyOf(Objects.requireNonNull(map, "map"));
        }
    }

    private record Wildcard(String prefix, String suffix, Map<String, Value> state) {
    }

    private final Map<String, Map<String, Value>> exact;
    private final List<Wildcard> wildcards;

    public StateMappings(Map<String, Map<String, Value>> mappings) {
        Objects.requireNonNull(mappings, "mappings");
        Map<String, Map<String, Value>> byExact = new LinkedHashMap<>();
        List<Wildcard> patterns = new ArrayList<>();
        for (Map.Entry<String, Map<String, Value>> entry : mappings.entrySet()) {
            String pattern = entry.getKey();
            if (pattern == null || pattern.isBlank()) {
                throw new ConfigException("state mapping block id must not be blank");
            }
            Map<String, Value> state = new LinkedHashMap<>();
            for (Map.Entry<String, Value> property : entry.getValue().entrySet()) {
                if (property.getKey() == null || property.getKey().isBlank()) {
                    throw new ConfigException("state mapping for '" + pattern
                            + "' has a blank property name");
                }
                if (property.getValue() == null) {
                    throw new ConfigException("state mapping for '" + pattern
                            + "' property '" + property.getKey() + "' has no value");
                }
                state.put(property.getKey(), property.getValue());
            }
            int star = pattern.indexOf('*');
            if (star < 0) {
                byExact.put(pattern, Map.copyOf(state));
            } else {
                if (pattern.indexOf('*', star + 1) >= 0) {
                    throw new ConfigException("state mapping pattern supports one '*': " + pattern);
                }
                patterns.add(new Wildcard(pattern.substring(0, star),
                        pattern.substring(star + 1), Map.copyOf(state)));
            }
        }
        this.exact = Map.copyOf(byExact);
        this.wildcards = List.copyOf(patterns);
    }

    /** Matching state map, or null when the block uses the vanilla default state. */
    public Map<String, Value> match(String blockId) {
        if (blockId == null) {
            return null;
        }
        Map<String, Value> direct = exact.get(blockId);
        if (direct != null) {
            return direct;
        }
        for (Wildcard wildcard : wildcards) {
            if (blockId.startsWith(wildcard.prefix())
                    && blockId.endsWith(wildcard.suffix())
                    && blockId.length() >= wildcard.prefix().length()
                            + wildcard.suffix().length()) {
                return wildcard.state();
            }
        }
        return null;
    }

    /** True when any mapping entry exists (diagnostics and tests). */
    public boolean isEmpty() {
        return exact.isEmpty() && wildcards.isEmpty();
    }

    public int size() {
        return exact.size() + wildcards.size();
    }

    /**
     * Evaluates one mapping against the token's variables. Returns the complete
     * target state; throws {@link ConfigException} when a variable is missing or
     * a value map has no entry for the variable's value.
     */
    public static Map<String, String> evaluate(
            String blockId, Map<String, Value> mapping, Map<String, String> variables) {
        return evaluate(blockId, mapping, variables, true);
    }

    /**
     * Evaluates one mapping like {@link #evaluate}, but returns {@code null}
     * when the token's variable value has no entry in a value map. That means
     * the block cannot express the requested semantic state (for example an
     * outer sofa corner on a block with only inner-corner shapes), so callers
     * may choose another block. A variable missing from the token itself still
     * throws: that is a broken mapping, not an unsupported state.
     */
    public static Map<String, String> tryEvaluate(
            String blockId, Map<String, Value> mapping, Map<String, String> variables) {
        return evaluate(blockId, mapping, variables, false);
    }

    private static Map<String, String> evaluate(String blockId, Map<String, Value> mapping,
            Map<String, String> variables, boolean rejectUnknownValue) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, Value> entry : mapping.entrySet()) {
            String value = evaluateValue(blockId, entry.getKey(), entry.getValue(),
                    variables, rejectUnknownValue);
            if (value == null) {
                return null;
            }
            out.put(entry.getKey(), value);
        }
        return out;
    }

    private static String evaluateValue(
            String blockId, String property, Value value, Map<String, String> variables,
            boolean rejectUnknownValue) {
        if (value instanceof Literal literal) {
            return literal.value();
        }
        String name;
        if (value instanceof Var variable) {
            name = variable.name();
        } else {
            name = ((VarMap) value).name();
        }
        String resolved = variables.get(name);
        if (resolved == null) {
            throw new ConfigException("state mapping for '" + blockId + "' property '"
                    + property + "' needs $" + name + " but the token does not provide it");
        }
        if (value instanceof Var) {
            return resolved;
        }
        VarMap mapped = (VarMap) value;
        String target = mapped.map().get(resolved);
        if (target == null) {
            if (rejectUnknownValue) {
                throw new ConfigException("state mapping for '" + blockId + "' property '"
                        + property + "' has no mapping for $" + name + "='" + resolved + "'");
            }
            return null;
        }
        return target;
    }
}
