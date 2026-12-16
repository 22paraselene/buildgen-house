package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.style.MaterialSlot;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.core.Direction;

/**
 * Expands a component profile over actual storeys and the roof surface index.
 * NONE preserves the incumbent; every other token replaces it without an owner
 * or material allowlist and receives a strictly higher priority.
 */
final class ComponentProfileRenderer {
    @FunctionalInterface
    interface Gate {
        boolean allow(int[] cell, int y, char token);
    }

    private ComponentProfileRenderer() {
    }

    static void render(
            ComponentContext context,
            ComponentProfile profile,
            ComponentPlacement placement,
            String owner,
            ComponentWorld world,
            List<BlockIntent> out) {
        render(context, profile, placement, owner, world, out, null);
    }

    static void render(
            ComponentContext context,
            ComponentProfile profile,
            ComponentPlacement placement,
            String owner,
            ComponentWorld world,
            List<BlockIntent> out,
            Gate gate) {
        ComponentProfile.WidthProfile variant = widthVariant(profile, placement.width());
        if (variant == null) {
            return;
        }
        Set<LocalPos> claimed = new HashSet<>();
        for (ComponentPlacement.StoreySpan span : placement.storeys()) {
            for (Map.Entry<Integer, List<ComponentProfile.SectionSpec>> row
                    : storeyRows(variant, span).entrySet()) {
                for (ComponentProfile.SectionSpec section : row.getValue()) {
                    renderRow(context, profile, placement, owner, world, out, claimed,
                            section, row.getKey(), false, gate);
                }
            }
        }
        renderRoof(context, profile, placement, variant, owner, world, claimed, out, gate);
        renderRoofPlus(context, profile, placement, variant, owner, world, claimed, out, gate);
    }

    /** Absolute plan-Y rows; missing rows copy only inside this actual storey. */
    static Map<Integer, List<ComponentProfile.SectionSpec>> storeyRows(
            ComponentProfile.WidthProfile variant, ComponentPlacement.StoreySpan span) {
        TreeMap<Integer, List<ComponentProfile.SectionSpec>> explicit = new TreeMap<>();
        for (ComponentProfile.SectionSpec section : variant.sections()) {
            if (section.anchors().contains(span.anchor())
                    && section.offset() < span.height()) {
                int y = section.from() == ComponentProfile.OffsetFrom.TOP
                        ? span.ceilingY() - 1 - section.offset()
                        : span.floorY() + section.offset();
                explicit.computeIfAbsent(y,
                        ignored -> new ArrayList<>()).add(section);
            }
        }
        TreeMap<Integer, List<ComponentProfile.SectionSpec>> rows = new TreeMap<>();
        List<ComponentProfile.SectionSpec> previous = null;
        for (int y = span.floorY(); y < span.ceilingY(); y++) {
            List<ComponentProfile.SectionSpec> at = explicit.get(y);
            if (at != null) {
                previous = at;
            } else if (previous != null) {
                rows.put(y, previous);
                continue;
            }
            if (at != null) {
                rows.put(y, at);
            }
        }
        return rows;
    }

    private static void renderRoof(
            ComponentContext context,
            ComponentProfile profile,
            ComponentPlacement placement,
            ComponentProfile.WidthProfile variant,
            String owner,
            ComponentWorld world,
            Set<LocalPos> claimed,
            List<BlockIntent> out,
            Gate gate) {
        TreeMap<Integer, List<ComponentProfile.SectionSpec>> explicit = new TreeMap<>();
        int maxSurface = Integer.MIN_VALUE;
        for (ComponentProfile.SectionSpec section : variant.sections()) {
            if (!section.anchors().contains(ComponentProfile.Anchor.ROOF)) {
                continue;
            }
            explicit.computeIfAbsent(section.offset(), ignored -> new ArrayList<>()).add(section);
            maxSurface = Math.max(maxSurface,
                    footprintMax(profile, section, placement, context));
        }
        if (explicit.isEmpty() || maxSurface == Integer.MIN_VALUE) {
            return;
        }
        List<ComponentProfile.SectionSpec> previous = null;
        int maxOffset = maxSurface - context.roofY();
        for (int offset = 0; offset < maxOffset; offset++) {
            List<ComponentProfile.SectionSpec> at = explicit.get(offset);
            if (at != null) {
                previous = at;
            } else if (previous != null) {
                at = previous;
            }
            if (at == null) {
                continue;
            }
            for (ComponentProfile.SectionSpec section : at) {
                renderRow(context, profile, placement, owner, world, out, claimed,
                        section, context.roofY() + offset, true, gate);
            }
        }
    }

    private static void renderRoofPlus(
            ComponentContext context,
            ComponentProfile profile,
            ComponentPlacement placement,
            ComponentProfile.WidthProfile variant,
            String owner,
            ComponentWorld world,
            Set<LocalPos> claimed,
            List<BlockIntent> out,
            Gate gate) {
        for (ComponentProfile.SectionSpec section : variant.sections()) {
            if (!section.anchors().contains(ComponentProfile.Anchor.ROOF_PLUS)) {
                continue;
            }
            Integer shared = section.roofHeight() == ComponentProfile.RoofHeightMode.FOOTPRINT_MAX
                    ? footprintMax(profile, section, placement, context) : null;
            if (shared != null && shared == Integer.MIN_VALUE) {
                continue;
            }
            List<String> grid = section.grid();
            for (int depth = 0; depth < grid.size(); depth++) {
                String row = grid.get(depth);
                for (int column = 0; column < row.length(); column++) {
                    int[] cell = cell(profile, placement, depth, column, row.length());
                    OptionalInt localSurface = context.roofSurfaces().surfaceY(cell[0], cell[1]);
                    if (localSurface.isEmpty()) {
                        continue;
                    }
                    OptionalInt surface = shared != null
                            ? OptionalInt.of(shared) : localSurface;
                    int y = surface.getAsInt() + section.offset();
                    renderCell(context, profile, placement, owner, world, out, claimed,
                            row.charAt(column), cell, y, true, gate);
                }
            }
        }
    }

    private static void renderRow(
            ComponentContext context,
            ComponentProfile profile,
            ComponentPlacement placement,
            String owner,
            ComponentWorld world,
            List<BlockIntent> out,
            Set<LocalPos> claimed,
            ComponentProfile.SectionSpec section,
            int y,
            boolean roof,
            Gate gate) {
        Integer shared = roof && section.roofHeight() == ComponentProfile.RoofHeightMode.FOOTPRINT_MAX
                ? footprintMax(profile, section, placement, context) : null;
        List<String> grid = section.grid();
        for (int depth = 0; depth < grid.size(); depth++) {
            String row = grid.get(depth);
            for (int column = 0; column < row.length(); column++) {
                int[] cell = cell(profile, placement, depth, column, row.length());
                if (roof) {
                    OptionalInt localSurface = context.roofSurfaces().surfaceY(cell[0], cell[1]);
                    // ROOF is the interior below the surface; PLUS handles the surface itself.
                    if (localSurface.isEmpty()) {
                        continue;
                    }
                    OptionalInt surface = shared != null ? OptionalInt.of(shared) : localSurface;
                    if (y >= surface.getAsInt()) {
                        continue;
                    }
                }
                renderCell(context, profile, placement, owner, world, out, claimed,
                        row.charAt(column), cell, y, roof, gate);
            }
        }
    }

    private static void renderCell(
            ComponentContext context,
            ComponentProfile profile,
            ComponentPlacement placement,
            String owner,
            ComponentWorld world,
            List<BlockIntent> out,
            Set<LocalPos> claimed,
            char token,
            int[] cell,
            int y,
            boolean roof,
            Gate gate) {
        if (gate != null && !gate.allow(cell, y, token)) {
            return;
        }
        LocalPos pos = local(cell[0], y, cell[1], context);
        if (claimed.contains(pos)) {
            return;
        }
        ComponentProfile.TokenAction action = profile.actionAt(token);
        int replaceMode = profile.replaceMode(token);
        BlockIntent current = world.get(pos);
        if (!canWrite(placement, current, cell, roof)) {
            return;
        }
        claimed.add(pos);
        if (action.kind() == ComponentProfile.TokenKind.NONE) {
            return;
        }
        if (replaceMode == 2 && current != null) {
            return;
        }
        int priority = current == null ? HouseBlockPlanner.COMPONENT_PRIORITY
                : Math.max(HouseBlockPlanner.COMPONENT_PRIORITY, current.priority() + 1);
        boolean onlyIfReplaceable = replaceMode == 2;
        BlockIntent intent = switch (action.kind()) {
            case NONE -> null;
            case AIR -> new BlockIntent(pos, BlockSpec.AIR, owner, priority);
            case MATERIAL -> new BlockIntent(pos,
                    materialState(action, context, placement), owner, priority);
            case STAIR -> {
                Direction planSide = switch (action.facing()) {
                    case NORTH -> placement.glyphNorth();
                    case SOUTH -> placement.glyphNorth().getOpposite();
                    case EAST -> placement.tangent();
                    case WEST -> placement.tangent().getOpposite();
                    default -> placement.glyphNorth();
                };
                Direction facing = context.orientation()
                        .toWorldDirection(planSide.getOpposite());
                yield new BlockIntent(pos, stairState(action, facing, context),
                        owner, priority);
            }
            case SLAB -> new BlockIntent(pos, slabState(action, context),
                    owner, priority);
            case DOOR -> new BlockIntent(pos, doorState(action, placement, context),
                    owner, priority);
        };
        if (intent == null) {
            return;
        }
        if (onlyIfReplaceable) {
            intent = new BlockIntent(intent.pos(), intent.state(), intent.owner(),
                    intent.priority(), true);
        }
        out.add(intent);
        world.put(intent);
        if (action.kind() == ComponentProfile.TokenKind.MATERIAL
                && action.slot() == MaterialSlot.LADDER) {
            addLadderSupport(context, placement, owner, pos, world, out,
                    onlyIfReplaceable);
        }
    }

    private static BlockSpec materialState(
            ComponentProfile.TokenAction action,
            ComponentContext context,
            ComponentPlacement placement) {
        BlockSpec base = context.materials().require(action.slot());
        if (action.slot() == MaterialSlot.LADDER) {
            Map<String, String> properties = new LinkedHashMap<>(base.properties());
            properties.put("facing",
                    context.orientation().toWorldDirection(placement.inward()).getName());
            properties.putAll(action.properties());
            return BlockSpec.with(base.id(), properties);
        }
        if (action.slot() == MaterialSlot.GLASS_PANE) {
            BlockSpec pane = paneState(context, placement, base);
            Map<String, String> properties = new LinkedHashMap<>(pane.properties());
            properties.putAll(action.properties());
            return BlockSpec.with(base.id(), properties);
        }
        Map<String, String> properties = new LinkedHashMap<>(base.properties());
        properties.putAll(orientedProperties(action.properties(), placement, context));
        if (properties.equals(base.properties())) {
            return base;
        }
        return BlockSpec.with(base.id(), properties);
    }

    /**
     * Explicit component properties that name a direction are authored in the
     * component frame. Translate them through the placement frame and the house
     * orientation so a log axis or a sign rotation never keeps a local label.
     */
    private static Map<String, String> orientedProperties(
            Map<String, String> authored,
            ComponentPlacement placement,
            ComponentContext context) {
        if (authored.isEmpty()) {
            return authored;
        }
        Map<String, String> result = new LinkedHashMap<>(authored);
        String facing = result.get("facing");
        if (facing != null) {
            result.put("facing", worldFrameDirection(facing, placement, context)
                    .getSerializedName());
        }
        String axis = result.get("axis");
        if (axis != null && (axis.equals("x") || axis.equals("z"))) {
            Direction local = axis.equals("x") ? Direction.EAST : Direction.NORTH;
            result.put("axis", worldFrameDirection(local, placement, context).getAxis().getName());
        }
        return result;
    }

    private static Direction worldFrameDirection(
            String name, ComponentPlacement placement, ComponentContext context) {
        Direction local = switch (name.toUpperCase(java.util.Locale.ROOT)) {
            case "NORTH" -> Direction.NORTH;
            case "SOUTH" -> Direction.SOUTH;
            case "EAST" -> Direction.EAST;
            case "WEST" -> Direction.WEST;
            default -> Direction.NORTH;
        };
        return worldFrameDirection(local, placement, context);
    }

    private static Direction worldFrameDirection(
            Direction local, ComponentPlacement placement, ComponentContext context) {
        Direction planDirection = switch (local) {
            case NORTH -> placement.glyphNorth();
            case SOUTH -> placement.glyphNorth().getOpposite();
            case EAST -> placement.tangent();
            case WEST -> placement.tangent().getOpposite();
            default -> placement.glyphNorth();
        };
        return context.orientation().toWorldDirection(planDirection);
    }

    private static BlockSpec doorState(
            ComponentProfile.TokenAction action,
            ComponentPlacement placement,
            ComponentContext context) {
        BlockSpec base = context.materials().require(action.slot());
        Map<String, String> properties = new LinkedHashMap<>(base.properties());
        Direction worldFacing = context.orientation()
                .toWorldDirection(placement.inward().getOpposite());
        properties.put("facing", worldFacing.getSerializedName());
        properties.put("half", action.properties().getOrDefault("half", "lower"));
        properties.put("hinge", action.properties().getOrDefault("hinge", "left"));
        Map<String, String> authored = new LinkedHashMap<>(action.properties());
        authored.remove("half");
        authored.remove("hinge");
        properties.putAll(orientedProperties(authored, placement, context));
        return BlockSpec.with(base.id(), properties);
    }

    /**
     * Typed stair token: facing is rotated from the component frame, half comes
     * from TOP/BOTTOM, shape defaults to straight but may be overridden by an
     * explicit {@code shape} property; waterlogged and any other explicit state
     * are merged last.
     */
    private static BlockSpec stairState(
            ComponentProfile.TokenAction action, Direction worldFacing, ComponentContext context) {
        BlockSpec base = context.materials().require(action.slot());
        Map<String, String> properties = new LinkedHashMap<>(base.properties());
        properties.put("facing", worldFacing.getSerializedName());
        properties.put("half", action.top() ? "top" : "bottom");
        properties.putIfAbsent("shape", "straight");
        properties.putAll(action.properties());
        return BlockSpec.with(base.id(), properties);
    }

    private static BlockSpec slabState(
            ComponentProfile.TokenAction action, ComponentContext context) {
        BlockSpec base = context.materials().require(action.slot());
        Map<String, String> properties = new LinkedHashMap<>(base.properties());
        properties.put("type", action.top() ? "top" : "bottom");
        properties.putAll(action.properties());
        return BlockSpec.with(base.id(), properties);
    }

    private static boolean canWrite(
            ComponentPlacement placement, BlockIntent current, int[] cell, boolean roof) {
        if (current != null) {
            return true;
        }
        return roof || !placement.confinedToRoom()
                || placement.room() != null && placement.room().cells().contains(cell[0], cell[1]);
    }

    private static void addLadderSupport(
            ComponentContext context,
            ComponentPlacement placement,
            String owner,
            LocalPos pos,
            ComponentWorld world,
            List<BlockIntent> out,
            boolean onlyIfReplaceable) {
        Direction back = placement.inward().getOpposite();
        LocalPos support = new LocalPos(pos.right() + back.getStepX(), pos.y(),
                pos.forward() + back.getStepZ());
        if (world.get(support) != null) {
            return;
        }
        BlockIntent intent = new BlockIntent(support, context.materials().wall(),
                owner + ".support", HouseBlockPlanner.COMPONENT_PRIORITY,
                onlyIfReplaceable);
        out.add(intent);
        world.put(intent);
    }

    /**
     * A placed pane has every connection off until a neighbour update. A window
     * pane connects along the wall face (placement tangent) and stays open
     * towards the inside and outside; perpendicular connections would make it
     * render as a post.
     */
    private static BlockSpec paneState(
            ComponentContext context,
            ComponentPlacement placement,
            BlockSpec pane) {
        Map<String, String> props = new java.util.LinkedHashMap<>();
        props.put("waterlogged", "false");
        Direction along = placement.tangent();
        Direction inward = placement.inward();
        props.put(context.orientation().toWorldDirection(along).getSerializedName(), "true");
        props.put(context.orientation().toWorldDirection(along.getOpposite()).getSerializedName(),
                "true");
        props.put(context.orientation().toWorldDirection(inward).getSerializedName(), "false");
        props.put(context.orientation().toWorldDirection(inward.getOpposite()).getSerializedName(),
                "false");
        return BlockSpec.with(pane.id(), props);
    }

    private static int footprintMax(
            ComponentProfile profile,
            ComponentProfile.SectionSpec section,
            ComponentPlacement placement,
            ComponentContext context) {
        int max = Integer.MIN_VALUE;
        List<String> grid = section.grid();
        for (int depth = 0; depth < grid.size(); depth++) {
            String row = grid.get(depth);
            for (int column = 0; column < row.length(); column++) {
                int[] cell = cell(profile, placement, depth, column, row.length());
                OptionalInt surface = context.roofSurfaces().surfaceY(cell[0], cell[1]);
                if (surface.isPresent()) {
                    max = Math.max(max, surface.getAsInt());
                }
            }
        }
        return max;
    }

    private static ComponentProfile.WidthProfile widthVariant(
            ComponentProfile profile, int width) {
        for (ComponentProfile.WidthProfile variant : profile.widths()) {
            if (variant.width() == width) {
                return variant;
            }
        }
        return null;
    }

    private static int[] cell(
            ComponentProfile profile,
            ComponentPlacement placement,
            int depth,
            int column,
            int rowLength) {
        if (profile.originRow() != null) {
            int depthOffset = depth - profile.originRow();
            int columnOffset = column - profile.originColumn();
            return new int[] {
                placement.x() + placement.inward().getStepX() * depthOffset
                        + placement.tangent().getStepX() * columnOffset,
                placement.z() + placement.inward().getStepZ() * depthOffset
                        + placement.tangent().getStepZ() * columnOffset};
        }
        return placement.cell(depth, column - (rowLength - 1) / 2);
    }

    private static LocalPos local(int x, int y, int z, ComponentContext context) {
        return new LocalPos(x, y - context.floorY(), z + HouseBlockPlanner.FORWARD_OFFSET);
    }
}
