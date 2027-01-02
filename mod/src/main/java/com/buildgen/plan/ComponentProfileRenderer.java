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
        ComponentProfile.WidthProfile variant = profile.widthVariant(placement.width());
        if (variant == null) {
            return;
        }
        TokenStateResolver resolver = new TokenStateResolver(context, profile);
        ColorPlan colorPlan = context.colorPlan();
        ColorPlan.Snapshot colorStart = colorPlan.snapshot();
        colorPlan.beginGroup();
        if (hasAbortingToken(variant.sections(), resolver)) {
            colorPlan.restore(colorStart);
            return;
        }
        Set<LocalPos> claimed = new HashSet<>();
        for (ComponentPlacement.StoreySpan span : placement.storeys()) {
            for (Map.Entry<Integer, List<ComponentProfile.SectionSpec>> row
                    : storeyRows(variant, span).entrySet()) {
                for (ComponentProfile.SectionSpec section : row.getValue()) {
                    renderRow(context, profile, placement, owner, world, out, claimed,
                            resolver, section, row.getKey(), false, gate,
                            profile.extendDown() && span.anchor() == ComponentProfile.Anchor.STOREY_1
                                    && row.getKey() == span.floorY());
                }
            }
        }
        renderRoof(context, profile, placement, variant,
                owner, world, claimed, resolver, out, gate);
        renderRoofPlus(context, profile, placement, variant,
                owner, world, claimed, resolver, out, gate);
    }

    /** True when a required token has no available block, so nothing may be written. */
    static boolean hasAbortingToken(
            List<ComponentProfile.SectionSpec> sections, TokenStateResolver resolver) {
        for (ComponentProfile.SectionSpec section : sections) {
            for (String row : section.grid()) {
                for (int column = 0; column < row.length(); column++) {
                    if (resolver.aborts(row.charAt(column))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
    /**
     * Absolute plan-Y rows; missing rows copy only inside this actual storey.
     * Explicit rows above {@code ceilingY} are kept as-is for pendant ceiling
     * canopies ({@code from:TOP, offset:-1}); no fill/copy happens upward.
     */
    static Map<Integer, List<ComponentProfile.SectionSpec>> storeyRows(
            ComponentProfile.WidthProfile variant, ComponentPlacement.StoreySpan span) {
        TreeMap<Integer, List<ComponentProfile.SectionSpec>> explicit = new TreeMap<>();
        for (ComponentProfile.SectionSpec section : variant.sections()) {
            if (section.appliesTo(span.anchor())
                    && section.offset() < span.height()) {
                int y = section.from() == ComponentProfile.OffsetFrom.TOP
                        ? span.ceilingY() - 1 - section.offset()
                        : span.floorY() + section.offset();
                explicit.computeIfAbsent(y,
                        ignored -> new ArrayList<>()).add(section);
            }
        }
        TreeMap<Integer, List<ComponentProfile.SectionSpec>> rows =
                carryForward(explicit, span.floorY(), span.ceilingY() - 1);
        for (Map.Entry<Integer, List<ComponentProfile.SectionSpec>> entry : explicit.entrySet()) {
            if (entry.getKey() >= span.ceilingY()) {
                rows.put(entry.getKey(), entry.getValue());
            }
        }
        return rows;
    }

    /**
     * Shared floor-relative vertical fill: each explicit row replaces the carried
     * row, a missing row repeats the nearest previous explicit row, and nothing is
     * carried beyond {@code lastRow}. Components fill their actual storey height;
     * furniture fills through its highest authored offset (no fill past it).
     */
    static <T> TreeMap<Integer, List<T>> carryForward(
            Map<Integer, List<T>> explicit,
            int firstRow, int lastRow) {
        TreeMap<Integer, List<T>> rows = new TreeMap<>();
        List<T> previous = null;
        for (int row = firstRow; row <= lastRow; row++) {
            List<T> at = explicit.get(row);
            if (at != null) {
                previous = at;
            }
            if (previous != null) {
                rows.put(row, previous);
            }
        }
        return rows;
    }

    /**
     * Room/cabinet/shack furniture rows use the same carry-forward rule as
     * components, bounded by the highest explicit FLOOR offset of the variant.
     * A gap such as offsets 1,2,3,7 repeats row 3 over 4..6 and then uses row 7.
     */
    static TreeMap<Integer, List<ComponentProfile.SectionSpec>> furnitureRows(
            ComponentProfile.WidthProfile variant, ComponentProfile.Anchor anchor) {
        TreeMap<Integer, List<ComponentProfile.SectionSpec>> explicit = new TreeMap<>();
        for (ComponentProfile.SectionSpec section : variant.sections()) {
            if (section.appliesTo(anchor)
                    && section.from() == ComponentProfile.OffsetFrom.FLOOR) {
                explicit.computeIfAbsent(section.offset(),
                        ignored -> new ArrayList<>()).add(section);
            }
        }
        if (explicit.isEmpty()) {
            return new TreeMap<>();
        }
        return carryForward(explicit, explicit.firstKey(), explicit.lastKey());
    }

    private static void renderRoof(
            ComponentContext context,
            ComponentProfile profile,
            ComponentPlacement placement,
            ComponentProfile.WidthProfile variant,
            String owner,
            ComponentWorld world,
            Set<LocalPos> claimed,
            TokenStateResolver resolver,
            List<BlockIntent> out,
            Gate gate) {
        TreeMap<Integer, List<ComponentProfile.SectionSpec>> explicit = new TreeMap<>();
        int maxSurface = Integer.MIN_VALUE;
        for (ComponentProfile.SectionSpec section : variant.sections()) {
        if (!section.appliesTo(ComponentProfile.Anchor.ROOF)) {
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
                         resolver, section, context.roofY() + offset, true, gate, false);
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
            TokenStateResolver resolver,
            List<BlockIntent> out,
            Gate gate) {
        for (ComponentProfile.SectionSpec section : variant.sections()) {
        if (!section.appliesTo(ComponentProfile.Anchor.ROOF_PLUS)) {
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
                    if (shared == null && localSurface.isEmpty()) {
                        continue;
                    }
                    OptionalInt surface = shared != null
                            ? OptionalInt.of(shared) : localSurface;
                    int y = surface.getAsInt() + section.offset();
                    renderCell(context, profile, placement, owner, world, out, claimed,
                             resolver, row.charAt(column), cell, y, true, gate, false);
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
            TokenStateResolver resolver,
            ComponentProfile.SectionSpec section,
            int y,
            boolean roof,
            Gate gate,
            boolean baseRow) {
        Integer shared = roof && section.roofHeight() == ComponentProfile.RoofHeightMode.FOOTPRINT_MAX
                ? footprintMax(profile, section, placement, context) : null;
        List<String> grid = section.grid();
        for (int depth = 0; depth < grid.size(); depth++) {
            String row = grid.get(depth);
            int column = 0;
            while (column < row.length()) {
                char token = row.charAt(column);
                ComponentProfile.TokenAction action = profile.actionAt(token);
                if (!roof && action.kind() == ComponentProfile.TokenKind.DOOR
                        && action.half() == null) {
                    // Auto door: a door token without an explicit half is one
                    // leaf; the lower block sits here and the upper one is
                    // emitted at y+1. Adjacent auto leaves form a double door
                    // and get their hinges from their column order.
                    int end = column + 1;
                    while (end < row.length()) {
                        ComponentProfile.TokenAction next = profile.actionAt(row.charAt(end));
                        if (next.kind() != ComponentProfile.TokenKind.DOOR
                                || next.half() != null) {
                            break;
                        }
                        end++;
                    }
                    int run = end - column;
                    for (int c = column; c < end; c++) {
                        char ch = row.charAt(c);
                        ComponentProfile.TokenAction doorAction = profile.actionAt(ch);
                        String hinge = doorAction.properties().get("hinge");
                        if (hinge == null) {
                            if (run == 1) {
                                hinge = "left";
                            } else if (run == 2) {
                                hinge = c == column ? "right" : "left";
                            } else {
                                hinge = c == end - 1 ? "left" : "right";
                            }
                        }
                        int[] cell = cell(profile, placement, depth, c, row.length());
                        renderAutoDoor(context, profile, placement, owner, world, out,
                                claimed, resolver, ch, cell, y, gate, hinge);
                    }
                    column = end;
                    continue;
                }
                int[] cell = cell(profile, placement, depth, column, row.length());
                if (roof) {
                    // ROOF is the interior below the surface; PLUS handles the surface itself.
                    OptionalInt localSurface = context.roofSurfaces().surfaceY(cell[0], cell[1]);
                    if (shared == null && localSurface.isEmpty()) {
                        column++;
                        continue;
                    }
                    OptionalInt surface = shared != null ? OptionalInt.of(shared) : localSurface;
                    if (y >= surface.getAsInt()) {
                        column++;
                        continue;
                    }
                }
                renderCell(context, profile, placement, owner, world, out, claimed,
                        resolver, token, cell, y, roof, gate, baseRow);
                column++;
            }
        }
    }

    /**
     * Writes one auto door leaf: lower half at the token row and upper half at
     * y+1, both with the placement-derived facing and the auto hinge.
     */
    private static void renderAutoDoor(
            ComponentContext context,
            ComponentProfile profile,
            ComponentPlacement placement,
            String owner,
            ComponentWorld world,
            List<BlockIntent> out,
            Set<LocalPos> claimed,
            TokenStateResolver resolver,
            char token,
            int[] cell,
            int y,
            Gate gate,
            String hinge) {
        if (gate != null && (!gate.allow(cell, y, token) || !gate.allow(cell, y + 1, token))) {
            return;
        }
        ComponentProfile.TokenAction base = profile.actionAt(token);
        Map<String, String> props = new java.util.LinkedHashMap<>(base.properties());
        props.put("hinge", hinge);
        int replaceMode = profile.replaceMode(token);
        LocalPos[] positions = {local(cell[0], y, cell[1], context), local(cell[0], y + 1, cell[1], context)};
        BlockIntent[] existing = {world.get(positions[0]), world.get(positions[1])};
        for (int dy = 0; dy < 2; dy++) {
            if (claimed.contains(positions[dy])
                    || !canWrite(placement, existing[dy], cell, false)
                    || (replaceMode == 2 && existing[dy] != null)) {
                return;
            }
        }
        BlockSpec[] resolved = new BlockSpec[2];
        for (int dy = 0; dy < 2; dy++) {
            int yy = y + dy;
            ComponentProfile.TokenAction action = new ComponentProfile.TokenAction(
                    ComponentProfile.TokenKind.DOOR, base.slot(), base.block(), null,
                    dy == 0 ? "LOWER" : "UPPER", null, null, props, base.required());
            resolved[dy] = resolver.state(action, token, placement, Map.of(),
                    cell[0] + "," + yy + "," + cell[1]);
            if (resolved[dy] == null) {
                return;
            }
        }
        for (int dy = 0; dy < 2; dy++) {
            claimed.add(positions[dy]);
            int priority = existing[dy] == null ? HouseBlockPlanner.COMPONENT_PRIORITY
                    : Math.max(HouseBlockPlanner.COMPONENT_PRIORITY, existing[dy].priority() + 1);
            BlockIntent intent = new BlockIntent(positions[dy], resolved[dy], owner, priority,
                    replaceMode == 2);
            out.add(intent);
            world.put(intent);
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
            TokenStateResolver resolver,
            char token,
            int[] cell,
            int y,
            boolean roof,
            Gate gate,
            boolean baseRow) {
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
        if (action.kind() == ComponentProfile.TokenKind.NONE) {
            claimed.add(pos);
            return;
        }
        if (replaceMode == 3
                && (current == null || !isOriginalRoomStructure(current.owner()))) {
            return;
        }
        BlockSpec state = resolver.state(token, placement, Map.of(),
                cell[0] + "," + y + "," + cell[1]);
        if (state == null) {
            // Optional token without an available block: leave the cell untouched.
            return;
        }
        claimed.add(pos);
        if (replaceMode == 2 && current != null) {
            return;
        }
        int priority = current == null ? HouseBlockPlanner.COMPONENT_PRIORITY
                : Math.max(HouseBlockPlanner.COMPONENT_PRIORITY, current.priority() + 1);
        boolean onlyIfReplaceable = replaceMode == 2;
        boolean extendDown = baseRow && !onlyIfReplaceable && action.kind() == ComponentProfile.TokenKind.MATERIAL
                && (profile.extendDownTokens().isEmpty() ? MaterialSlot.FOUNDATION.equals(action.slot())
                        : profile.extendDownTokens().contains(token)) && !state.equals(BlockSpec.AIR);
        BlockIntent intent = new BlockIntent(pos, state, owner, priority, onlyIfReplaceable, "", extendDown);
        out.add(intent);
        world.put(intent);
        if (action.kind() == ComponentProfile.TokenKind.MATERIAL
                && action.slot() == MaterialSlot.LADDER && !action.properties().containsKey("facing")) {
            // A custom ladder direction requires an explicit backing in the same template.
            addLadderSupport(context, placement, owner, pos, world, out,
                    onlyIfReplaceable);
        }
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

    /** The only owners mode 3 may replace: original room walls, floors and ceilings. */
    static boolean isOriginalRoomStructure(String owner) {
        return Set.of("wall", "floor", "floor.ground", "floor.upper", "floor.upper.infill",
                "ceiling.fill", "ceiling.trim", "ceiling.beam").contains(owner);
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
        return context.toLocal(x, y, z);
    }
}
