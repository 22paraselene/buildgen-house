package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.ConfigException;
import com.buildgen.config.StateMappings;
import com.buildgen.config.TokenConnection;
import com.buildgen.config.TokenFacing;
import com.buildgen.config.TokenTable;
import com.buildgen.seed.SeedResolver;
import com.buildgen.style.MaterialSlot;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.core.Direction;

/**
 * Resolves template tokens into concrete block states for one generation run.
 *
 * <p>Block selection: a token's {@code block} selector picks an available block
 * by seed (falling back to its vanilla fallback), or a {@code slot} reads the
 * style's named material. State: the token kind computes the vanilla default
 * state from the semantic fields in world directions; when the chosen block id
 * has a {@link StateMappings} entry, that entry supplies the mapped state from
 * variables in the default state and semantic fields, and explicit token
 * properties override the mapping's values for properties it declares. A token
 * whose selector resolves nothing is omitted, unless it is marked
 * {@code required}, in which case the whole placement is abandoned. Cabinet
 * placements additionally sample list pools per cell and resolve
 * {@code RANDOM} choices through the same block/state path.</p>
 */
final class TokenStateResolver {
    private final ComponentContext context;
    private final TokenTable profile;
    private final Map<Object, String> blockIds = new HashMap<>();
    private final Map<Object, Boolean> looked = new HashMap<>();

    TokenStateResolver(ComponentContext context, TokenTable profile) {
        this.context = context;
        this.profile = profile;
    }

    /** Chosen block id for a glyph; null when the token is omitted. */
    String blockId(char glyph) {
        if (looked.containsKey(glyph)) {
            return blockIds.get(glyph);
        }
        return cachedBlockId(glyph, profile.actionAt(glyph));
    }

    private String cachedBlockId(Object cacheKey, ComponentProfile.TokenAction action) {
        if (looked.containsKey(cacheKey)) {
            return blockIds.get(cacheKey);
        }
        String id;
        if (action.kind() == ComponentProfile.TokenKind.AIR
                || action.kind() == ComponentProfile.TokenKind.NONE) {
            id = null;
        } else if (action.block() != null) {
            long seed = SeedResolver.derive(context.seed(),
                    "tokens." + profile.id() + "." + cacheKey);
            id = action.block().resolve(context.runtime().blocks(), seed,
                    context.colorPlan());
        } else {
            BlockSpec resolved = context.materials().find(action.slot());
            id = resolved == null ? null : resolved.id();
        }
        looked.put(cacheKey, true);
        blockIds.put(cacheKey, id);
        return id;
    }

    /** True when a required token has no available block, so the placement must be skipped. */
    boolean aborts(char glyph) {
        ComponentProfile.TokenAction action = profile.actionAt(glyph);
        if (action.kind() == ComponentProfile.TokenKind.AIR
                || action.kind() == ComponentProfile.TokenKind.NONE
                || !action.required()) {
            return false;
        }
        if (action.kind() == ComponentProfile.TokenKind.RANDOM || action.slot() != null) {
            return !available(action, true);
        }
        return blockId(glyph) == null;
    }

    /**
     * Resolves one grid glyph at a placement frame. Returns null for an omitted
     * token ({@code NONE} or an optional token without a block).
     */
    BlockSpec state(char glyph, ComponentPlacement placement) {
        return state(profile.actionAt(glyph), glyph, placement, Map.of());
    }

    /** Resolves a glyph with auto-derived properties (bed/chest recognition). */
    BlockSpec state(char glyph, ComponentPlacement placement,
            Map<String, String> autoProperties) {
        return state(profile.actionAt(glyph), glyph, placement, autoProperties);
    }

    /**
     * Resolves an already chosen action (used by neighbour-aware glyph shapes)
     * at a placement frame. {@code cacheKey} keeps the per-glyph block id cache.
     */
    BlockSpec state(ComponentProfile.TokenAction action, char cacheKey,
            ComponentPlacement placement) {
        return state(action, cacheKey, placement, Map.of());
    }

    /**
     * Resolves an action with auto-derived state properties (bed part/facing,
     * chest type/facing). Auto properties are oriented like authored properties
     * and explicit token properties still win over them.
     */
    BlockSpec state(ComponentProfile.TokenAction action, char cacheKey,
            ComponentPlacement placement, Map<String, String> autoProperties) {
        return state(action, (Object) cacheKey, placement, autoProperties);
    }

    /**
     * Same as the char-keyed overload, but the cache key may be any object so
     * per-cell RANDOM choices do not share a cached block id.
     */
    BlockSpec state(ComponentProfile.TokenAction action, Object cacheKey,
            ComponentPlacement placement, Map<String, String> autoProperties) {
        if (action.kind() == ComponentProfile.TokenKind.NONE) {
            return null;
        }
        if (action.kind() == ComponentProfile.TokenKind.AIR) {
            return BlockSpec.AIR;
        }
        String blockId = cachedBlockId(cacheKey, action);
        if (blockId == null) {
            return null;
        }
        BlockSpec base = action.slot() == null ? null
                : context.materials().find(action.slot());
        return resolveState(blockId, base, action, placement, autoProperties);
    }

    /**
     * Resolves the state of one concrete block chosen outside the slot cache
     * (cabinet cell/module list sampling and RANDOM choices). The block's own
     * properties seed the defaults and state mappings supply the rest, so a
     * chosen barrel/chiseled/table gets the same facing/connection mapping as a
     * slot-resolved block. {@code RANDOM} actions are treated like MATERIAL.
     */
    BlockSpec stateForBlock(BlockSpec block, ComponentProfile.TokenAction action,
            ComponentPlacement placement) {
        return stateForBlock(block, action, placement, Map.of());
    }

    BlockSpec stateForBlock(BlockSpec block, ComponentProfile.TokenAction action,
            ComponentPlacement placement, Map<String, String> autoProperties) {
        if (block == null) {
            return null;
        }
        if ("minecraft:air".equals(block.id())) {
            return BlockSpec.AIR;
        }
        return resolveState(block.id(), block, action, placement, autoProperties);
    }

    /** True when a cabinet token can sample at least one usable block. */
    boolean available(ComponentProfile.TokenAction action, boolean nonAir) {
        if (action.kind() == ComponentProfile.TokenKind.AIR) {
            return !nonAir;
        }
        if (action.kind() == ComponentProfile.TokenKind.NONE) {
            return false;
        }
        if (action.kind() == ComponentProfile.TokenKind.RANDOM) {
            for (ComponentProfile.RandomChoice choice : action.choices()) {
                if (choice.slot() != null) {
                    for (BlockSpec block : context.materials().randomCandidates(choice.slot())) {
                        if (!nonAir || !"minecraft:air".equals(block.id())) {
                            return true;
                        }
                    }
                } else if (choice.block().hasUsableBlock(
                        context.runtime().blocks(), nonAir)) {
                    return true;
                }
            }
            return false;
        }
        if (action.slot() != null) {
            for (BlockSpec block : context.materials().randomCandidates(action.slot())) {
                if (!nonAir || !"minecraft:air".equals(block.id())) {
                    return true;
                }
            }
            return false;
        }
        if (action.block() != null) {
            return action.block().hasUsableBlock(context.runtime().blocks(), nonAir);
        }
        return false;
    }

    /**
     * Resolves one cabinet cell: list/tag pools sample one block per cell and
     * RANDOM picks a weighted choice pool before sampling its block. The state
     * itself still goes through {@link #stateForBlock}, so mapped facing and
     * connection rules have a single implementation.
     */
    BlockSpec stateForCell(ComponentProfile.TokenAction action, Object cacheKey,
            ComponentPlacement placement, Map<String, String> autoProperties) {
        if (action.kind() == ComponentProfile.TokenKind.AIR) {
            return BlockSpec.AIR;
        }
        if (action.kind() == ComponentProfile.TokenKind.NONE) {
            return null;
        }
        boolean nonAir = action.required();
        BlockSpec selected;
        if (action.kind() == ComponentProfile.TokenKind.RANDOM) {
            selected = sampleRandom(action, cacheKey, nonAir);
        } else if (action.slot() != null) {
            selected = samplePool(context.materials().randomCandidates(action.slot()),
                    "cabinets.material." + profile.id() + "." + cacheKey, nonAir);
        } else if (action.block() != null) {
            long seed = SeedResolver.derive(context.seed(),
                    "cabinets.selector." + profile.id() + "." + cacheKey);
            String id = action.block().resolve(context.runtime().blocks(), seed,
                    context.colorPlan());
            selected = id == null ? null : new BlockSpec(id, Map.of());
        } else {
            return null;
        }
        if (selected == null) {
            return null;
        }
        return stateForBlock(selected, action, placement, autoProperties);
    }

    private BlockSpec sampleRandom(ComponentProfile.TokenAction action, Object cacheKey,
            boolean nonAir) {
        List<List<BlockSpec>> pools = new java.util.ArrayList<>();
        List<Integer> weights = new java.util.ArrayList<>();
        int choiceIndex = 0;
        for (ComponentProfile.RandomChoice choice : action.choices()) {
            List<BlockSpec> pool = new java.util.ArrayList<>();
            if (choice.slot() != null) {
                for (BlockSpec block : context.materials().randomCandidates(choice.slot())) {
                    if (!nonAir || !"minecraft:air".equals(block.id())) {
                        pool.add(block);
                    }
                }
            } else {
                long selectorSeed = SeedResolver.derive(context.seed(),
                        "cabinets.random." + profile.id() + "." + cacheKey
                                + ".selector." + choiceIndex);
                String id = choice.block().resolve(context.runtime().blocks(), selectorSeed,
                        context.colorPlan());
                if (id != null && (!nonAir || !"minecraft:air".equals(id))) {
                    pool.add(new BlockSpec(id, Map.of()));
                }
            }
            if (!pool.isEmpty()) {
                pools.add(pool);
                weights.add(choice.weight());
            }
            choiceIndex++;
        }
        if (pools.isEmpty()) {
            return null;
        }
        long total = weights.stream().mapToLong(Integer::longValue).sum();
        long roll = Math.floorMod(SeedResolver.derive(context.seed(),
                "cabinets.random." + profile.id() + "." + cacheKey + ".choice"), total);
        int chosen = 0;
        for (int i = 0; i < weights.size(); i++) {
            if (roll < weights.get(i)) {
                chosen = i;
                break;
            }
            roll -= weights.get(i);
        }
        List<BlockSpec> pool = pools.get(chosen);
        if (pool.size() == 1) {
            return pool.get(0);
        }
        long pick = Math.floorMod(SeedResolver.derive(context.seed(),
                "cabinets.random." + profile.id() + "." + cacheKey + ".block." + chosen),
                (long) pool.size());
        return pool.get((int) pick);
    }

    private BlockSpec samplePool(List<BlockSpec> pool, String seedKey, boolean nonAir) {
        List<BlockSpec> candidates = nonAir
                ? pool.stream().filter(block -> !"minecraft:air".equals(block.id())).toList()
                : pool;
        if (candidates.isEmpty()) {
            return null;
        }
        long pick = Math.floorMod(SeedResolver.derive(context.seed(), seedKey),
                (long) candidates.size());
        return candidates.get((int) pick);
    }

    private BlockSpec resolveState(
            String blockId,
            BlockSpec base,
            ComponentProfile.TokenAction action,
            ComponentPlacement placement,
            Map<String, String> autoProperties) {
        while (true) {
            Map<String, String> defaults = new LinkedHashMap<>();
            if (base != null) {
                defaults.putAll(base.properties());
            }
            Direction tangentWorld = context.orientation().toWorldDirection(placement.tangent());
            // Room templates prefer the counter-clockwise tangent and fall back to
            // its clockwise mirror. A connection/shape names the left or right side
            // of the semantic facing, so a mirrored room frame swaps the authored
            // side; without this an L corner keeps its back on the wrong side.
            // Building components pick their own tangent (window walls use
            // EAST/SOUTH), so they are never treated as mirrored here.
            boolean mirrored = profile.templateKind() == ComponentProfile.TemplateKind.FURNITURE
                    && placement.tangent() == placement.inward().getClockWise();
            TokenConnection connection = action.connection() == null
                    ? TokenConnection.SINGLE : action.connection();
            if (mirrored) {
                connection = mirrorConnection(connection);
            }
            String connectionName = connection.name().toLowerCase(Locale.ROOT);
            String shape = normalizeShape(
                    action.shape() != null ? action.shape() : stairShape(connection));
            if (mirrored && action.shape() != null) {
                shape = mirrorShape(shape);
            }
            Direction semantic = action.facing() == null ? null
                    : context.orientation().toWorldDirection(
                            planDirection(action.facing(), placement));
            Direction blockFacing = null;
            switch (action.kind()) {
                case STAIR -> {
                    Direction plan = action.facing() == null
                            ? placement.inward().getOpposite()
                            : planDirection(action.facing(), placement);
                    // Semantic facing is the slope/front direction (the arrow):
                    // a bottom stair rises opposite to it, while an inverted top
                    // stair descends in the same direction as its block facing.
                    boolean top = "TOP".equals(action.half());
                    blockFacing = context.orientation().toWorldDirection(
                            top ? plan : plan.getOpposite());
                    defaults.put("facing", blockFacing.getSerializedName());
                    defaults.put("half", "TOP".equals(action.half()) ? "top" : "bottom");
                    defaults.putIfAbsent("shape", shape);
                }
                case SLAB -> defaults.put("type", "TOP".equals(action.half()) ? "top" : "bottom");
                case DOOR -> {
                    blockFacing = context.orientation().toWorldDirection(
                            placement.inward().getOpposite());
                    defaults.put("facing", blockFacing.getSerializedName());
                    defaults.put("half", action.half() == null
                            ? "lower" : action.half().toLowerCase(Locale.ROOT));
                    defaults.put("hinge", action.properties().getOrDefault("hinge", "left"));
                }
                case MATERIAL, RANDOM -> {
                    // Explicit properties (and the semantic facing field for the
                    // state map only) define this kind's state. RANDOM is converted
                    // to a concrete block before state resolution and follows the
                    // same MATERIAL rules.
                }
                default -> throw new ConfigException("token kind " + action.kind()
                        + " cannot write blocks");
            }
            if (autoProperties != null && !autoProperties.isEmpty()) {
                Map<String, String> auto = orientedProperties(autoProperties, placement, context);
                // Auto chest type is derived in the template (preferred) frame;
                // a mirrored furniture placement flips the world CW/CCW sides.
                if (mirrored) {
                    String type = auto.get("type");
                    if ("left".equals(type)) {
                        auto.put("type", "right");
                    } else if ("right".equals(type)) {
                        auto.put("type", "left");
                    }
                }
                defaults.putAll(auto);
            }
            Map<String, String> authored = new LinkedHashMap<>(action.properties());
            if (action.kind() == ComponentProfile.TokenKind.DOOR) {
                authored.remove("facing");
                authored.remove("half");
                authored.remove("hinge");
            }
            if (action.kind() == ComponentProfile.TokenKind.MATERIAL
                    && action.slot() == MaterialSlot.GLASS_PANE) {
                defaults.clear();
                defaults.putAll(paneState(context, placement));
                defaults.putAll(authored);
            } else if (action.kind() == ComponentProfile.TokenKind.MATERIAL
                    && action.slot() == MaterialSlot.LADDER) {
                defaults.put("facing", context.orientation()
                        .toWorldDirection(placement.inward()).getSerializedName());
                defaults.putAll(authored);
            } else {
                defaults.putAll(orientedProperties(authored, placement, context));
            }

            if (action.kind() == ComponentProfile.TokenKind.STAIR
                    && defaults.containsKey("shape")) {
                // Token properties retain the authored spelling for config
                // introspection, so an uppercase field can overwrite the default
                // added above. Minecraft block property values are lowercase.
                String resolvedShape = action.shape() != null
                        ? shape : normalizeShape(defaults.get("shape"));
                defaults.put("shape", resolvedShape);
            }
            Map<String, String> variables = new LinkedHashMap<>(defaults);
            Direction semanticFacing = semantic;
            if (semanticFacing == null && defaults.containsKey("facing")) {
                semanticFacing = Direction.byName(defaults.get("facing"));
            }
            if (semanticFacing != null) {
                variables.put("facing", semanticFacing.getSerializedName());
                variables.put("facingOpposite", semanticFacing.getOpposite().getSerializedName());
            }
            variables.put("tangent", tangentWorld.getSerializedName());
            variables.put("tangentOpposite", tangentWorld.getOpposite().getSerializedName());
            variables.put("connection", connectionName);
            variables.put("shape", defaults.getOrDefault("shape", shape));
            String half = action.halfLower();
            if (half == null) {
                half = defaults.get("half") != null ? defaults.get("half") : defaults.get("type");
            }
            if (half != null) {
                variables.put("half", half);
            }

            StateMappings mappings = context.runtime().stateMappings();
            Map<String, StateMappings.Value> mapping = mappings.match(blockId);
            if (mapping == null) {
                return BlockSpec.with(blockId, defaults);
            }
            Map<String, String> state = StateMappings.tryEvaluate(blockId, mapping, variables);
            if (state == null) {
                // A mapped block may lack a shape the semantic token asks for
                // (MCW couches have no outer corners). Keep the slot's materials
                // first and fall back only when no mapped candidate can express it.
                BlockSpec replacement = supportingReplacement(blockId, action, variables);
                if (replacement == null) {
                    throw new ConfigException("state mapping for '" + blockId
                            + "' cannot express the requested token state and material slot '"
                            + action.slot() + "' has no compatible alternative or fallback");
                }
                blockId = replacement.id();
                base = replacement;
                continue;
            }
            // Explicit token properties win over the mapping's defaults for
            // properties the mapping declares (for example a curtain token's
            // open=true). Properties meant only for a vanilla fallback (the
            // scaffolding bottom/distance on the table token) are not declared
            // by the mod mapping and are therefore not injected into it.
            for (String key : authored.keySet()) {
                if (state.containsKey(key) && defaults.containsKey(key)) {
                    state.put(key, defaults.get(key));
                }
            }
            return BlockSpec.with(blockId, state);
        }
    }

    /**
     * Finds a block that can express the current semantic variables when the
     * primary mapped block cannot. Other candidates in the slot's filtered pool
     * come first; the declared material fallback is the last resort.
     */
    private BlockSpec supportingReplacement(
            String rejectedId,
            ComponentProfile.TokenAction action,
            Map<String, String> variables) {
        if (action.slot() == null) {
            return null;
        }
        StateMappings mappings = context.runtime().stateMappings();
        for (BlockSpec candidate : context.materials().randomCandidates(action.slot())) {
            if (candidate.id().equals(rejectedId)) {
                continue;
            }
            Map<String, StateMappings.Value> candidateMapping = mappings.match(candidate.id());
            if (candidateMapping != null
                    && StateMappings.tryEvaluate(candidate.id(), candidateMapping,
                            variables) != null) {
                return candidate;
            }
        }
        BlockSpec fallback = context.materials().fallback(action.slot());
        if (fallback == null || fallback.id().equals(rejectedId)) {
            return null;
        }
        Map<String, StateMappings.Value> fallbackMapping = mappings.match(fallback.id());
        if (fallbackMapping == null
                || StateMappings.tryEvaluate(fallback.id(), fallbackMapping,
                        variables) != null) {
            return fallback;
        }
        return null;
    }

    private static Direction planDirection(TokenFacing facing, ComponentPlacement placement) {
        return switch (facing) {
            case INTO_ROOM -> placement.inward();
            case TOWARD_WALL -> placement.inward().getOpposite();
            case ALONG_TANGENT -> placement.tangent();
            case AGAINST_TANGENT -> placement.tangent().getOpposite();
        };
    }

    /**
     * A placed pane has every connection off until a neighbour update. A window
     * pane connects along the wall face (placement tangent) and stays open
     * towards the inside and outside; perpendicular connections would make it
     * render as a post.
     */
    private static Map<String, String> paneState(
            ComponentContext context, ComponentPlacement placement) {
        Map<String, String> props = new LinkedHashMap<>();
        props.put("waterlogged", "false");
        Direction along = placement.tangent();
        Direction inward = placement.inward();
        props.put(context.orientation().toWorldDirection(along).getSerializedName(), "true");
        props.put(context.orientation().toWorldDirection(along.getOpposite())
                .getSerializedName(), "true");
        props.put(context.orientation().toWorldDirection(inward).getSerializedName(), "false");
        props.put(context.orientation().toWorldDirection(inward.getOpposite())
                .getSerializedName(), "false");
        return props;
    }

    private static TokenConnection mirrorConnection(TokenConnection connection) {
        return switch (connection) {
            case LEFT -> TokenConnection.RIGHT;
            case RIGHT -> TokenConnection.LEFT;
            case INNER_LEFT -> TokenConnection.INNER_RIGHT;
            case INNER_RIGHT -> TokenConnection.INNER_LEFT;
            case OUTER_LEFT -> TokenConnection.OUTER_RIGHT;
            case OUTER_RIGHT -> TokenConnection.OUTER_LEFT;
            case SINGLE, MIDDLE -> connection;
        };
    }

    private static String mirrorShape(String shape) {
        return switch (shape) {
            case "inner_left" -> "inner_right";
            case "inner_right" -> "inner_left";
            case "outer_left" -> "outer_right";
            case "outer_right" -> "outer_left";
            default -> shape;
        };
    }

    static String normalizeShape(String shape) {
        return shape == null ? null : shape.toLowerCase(Locale.ROOT);
    }

    /** String shape of a continuous run; matches the old provider mapping. */
    static String stairShape(TokenConnection connection) {
        return switch (connection) {
            case INNER_LEFT -> "inner_left";
            case INNER_RIGHT -> "inner_right";
            case OUTER_LEFT -> "outer_left";
            case OUTER_RIGHT -> "outer_right";
            default -> "straight";
        };
    }

    /**
     * Rotates explicit state properties authored in the component frame (or with
     * a relative facing value) into world directions.
     */
    static Map<String, String> orientedProperties(
            Map<String, String> authored,
            ComponentPlacement placement,
            ComponentContext context) {
        if (authored.isEmpty()) {
            return authored;
        }
        Map<String, String> result = new LinkedHashMap<>(authored);
        String facing = result.get("facing");
        if (facing != null) {
            if (facing.equalsIgnoreCase("up")) {
                result.put("facing", "up");
                return result;
            }
            if (facing.equalsIgnoreCase("down")) {
                result.put("facing", "down");
                return result;
            }
            result.put("facing", worldFrameDirection(facing, placement, context)
                    .getSerializedName());
        }
        String axis = result.get("axis");
        if (axis != null && (axis.equals("x") || axis.equals("z"))) {
            Direction local = axis.equals("x") ? Direction.EAST : Direction.NORTH;
            result.put("axis",
                    worldFrameDirection(local.getSerializedName(), placement, context)
                            .getAxis().getName());
        }
        return result;
    }

    private static Direction worldFrameDirection(
            String value, ComponentPlacement placement, ComponentContext context) {
        String upper = value.toUpperCase(Locale.ROOT);
        Direction plan = switch (upper) {
            case "NORTH" -> placement.glyphNorth();
            case "SOUTH" -> placement.glyphNorth().getOpposite();
            case "EAST" -> placement.tangent();
            case "WEST" -> placement.tangent().getOpposite();
            case "INTO_ROOM", "INWARD" -> placement.inward();
            case "TOWARD_WALL", "OUTWARD" -> placement.inward().getOpposite();
            case "ALONG_TANGENT" -> placement.tangent();
            case "AGAINST_TANGENT" -> placement.tangent().getOpposite();
            default -> throw new ConfigException(
                    "unknown direction '" + value + "' in a token property");
        };
        return context.orientation().toWorldDirection(plan);
    }
}
