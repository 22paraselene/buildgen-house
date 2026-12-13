package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.geom.CellSet;
import com.buildgen.style.MaterialSlot;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.core.Direction;

/** Expands a component profile over actual storeys and the roof surface index. */
final class ComponentProfileRenderer {
    private static final Set<String> REPLACEABLE = Set.of(
            "wall", "floor.ground", "floor.upper", "floor.upper.infill",
            "ceiling.beam", "ceiling.trim", "ceiling.fill");
    private static final Set<MaterialSlot> SOLID_MATERIALS = Set.of(
            MaterialSlot.FOUNDATION, MaterialSlot.FLOOR, MaterialSlot.WALL,
            MaterialSlot.CORNER_POST, MaterialSlot.ROOF_SURFACE, MaterialSlot.GLASS,
            MaterialSlot.CHIMNEY_BRICK, MaterialSlot.CHIMNEY_FLOOR,
            MaterialSlot.ATTIC_TRIM);

    private ComponentProfileRenderer() {
    }

    static void render(
            ComponentContext context,
            ComponentProfile profile,
            ComponentPlacement placement,
            String owner,
            ComponentWorld world,
            List<BlockIntent> out) {
        ComponentProfile.WidthProfile variant = widthVariant(profile, placement.width());
        if (variant == null) {
            return;
        }
        Set<LocalPos> claimed = new HashSet<>();
        for (ComponentPlacement.StoreySpan span : placement.storeys()) {
            if (placement.fixedLadderColumn()) {
                for (int y = span.floorY() + 1; y < span.ceilingY(); y++) {
                    emitFixedLadder(context, placement, owner, span, y, world, claimed, out);
                }
            }
            for (Map.Entry<Integer, List<ComponentProfile.SectionSpec>> row
                    : storeyRows(variant, span).entrySet()) {
                for (ComponentProfile.SectionSpec section : row.getValue()) {
                    renderRow(context, profile, placement, owner, world, out, claimed,
                            span, section, row.getKey(), false);
                }
            }
        }
        if (placement.fixedLadderColumn()) {
            ComponentPlacement.StoreySpan top = placement.storeys().get(placement.storeys().size() - 1);
            emitFixedLadder(context, placement, owner, top, context.roofY(), world, claimed, out);
        }
        renderRoof(context, profile, placement, variant, owner, world, claimed, out);
        renderRoofPlus(context, profile, placement, variant, owner, world, claimed, out);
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
            List<BlockIntent> out) {
        TreeMap<Integer, List<ComponentProfile.SectionSpec>> explicit = new TreeMap<>();
        int maxSurface = Integer.MIN_VALUE;
        for (ComponentProfile.SectionSpec section : variant.sections()) {
            if (!section.anchors().contains(ComponentProfile.Anchor.ROOF)) {
                continue;
            }
            explicit.computeIfAbsent(section.offset(), ignored -> new ArrayList<>()).add(section);
            maxSurface = Math.max(maxSurface, footprintMax(section, placement, context));
        }
        if (explicit.isEmpty() || maxSurface == Integer.MIN_VALUE) {
            return;
        }
        ComponentPlacement.StoreySpan top = placement.storeys().get(placement.storeys().size() - 1);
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
                        top, section, context.roofY() + offset, true);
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
            List<BlockIntent> out) {
        ComponentPlacement.StoreySpan top = placement.storeys().get(placement.storeys().size() - 1);
        for (ComponentProfile.SectionSpec section : variant.sections()) {
            if (!section.anchors().contains(ComponentProfile.Anchor.ROOF_PLUS)) {
                continue;
            }
            Integer shared = section.roofHeight() == ComponentProfile.RoofHeightMode.FOOTPRINT_MAX
                    ? footprintMax(section, placement, context) : null;
            if (shared != null && shared == Integer.MIN_VALUE) {
                continue;
            }
            List<String> grid = section.grid();
            for (int depth = 0; depth < grid.size(); depth++) {
                String row = grid.get(depth);
                for (int column = 0; column < row.length(); column++) {
                    int[] cell = placement.cell(depth, column - (row.length() - 1) / 2);
                    OptionalInt localSurface = context.roofSurfaces().surfaceY(cell[0], cell[1]);
                    if (localSurface.isEmpty()) {
                        continue;
                    }
                    OptionalInt surface = shared != null
                            ? OptionalInt.of(shared) : localSurface;
                    int y = surface.getAsInt() + section.offset();
                    renderCell(context, profile, placement, owner, world, out, claimed, top,
                            section, depth, column, row.charAt(column), cell, y, true);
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
            ComponentPlacement.StoreySpan span,
            ComponentProfile.SectionSpec section,
            int y,
            boolean roof) {
        Integer shared = roof && section.roofHeight() == ComponentProfile.RoofHeightMode.FOOTPRINT_MAX
                ? footprintMax(section, placement, context) : null;
        List<String> grid = section.grid();
        for (int depth = 0; depth < grid.size(); depth++) {
            String row = grid.get(depth);
            for (int column = 0; column < row.length(); column++) {
                int[] cell = placement.cell(depth, column - (row.length() - 1) / 2);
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
                renderCell(context, profile, placement, owner, world, out, claimed, span,
                        section, depth, column, row.charAt(column), cell, y, roof);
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
            ComponentPlacement.StoreySpan span,
            ComponentProfile.SectionSpec section,
            int depth,
            int column,
            char token,
            int[] cell,
            int y,
            boolean roof) {
        LocalPos pos = local(cell[0], y, cell[1], context);
        if (claimed.contains(pos)) {
            return;
        }
        ComponentProfile.TokenAction action = profile.actionAt(token);
        BlockIntent current = world.get(pos);
        if (!allowed(context, placement, span, section, action, current,
                depth, column, cell, y, roof, world)) {
            return;
        }
        claimed.add(pos);
        if (action.kind() == ComponentProfile.TokenKind.NONE) {
            return;
        }
        BlockIntent intent = switch (action.kind()) {
            case NONE -> null;
            case AIR -> new BlockIntent(pos, BlockSpec.AIR, owner,
                    HouseBlockPlanner.COMPONENT_PRIORITY);
            case MATERIAL -> {
                BlockSpec state = context.materials().require(action.slot());
                if (action.slot() == MaterialSlot.LADDER) {
                    state = BlockSpec.with(state.id(), Map.of("facing",
                            context.orientation().toWorldDirection(placement.inward()).getName()));
                } else if (action.slot() == MaterialSlot.GLASS_PANE) {
                    state = paneState(context, placement, state);
                }
                yield new BlockIntent(pos, state, owner, HouseBlockPlanner.COMPONENT_PRIORITY);
            }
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
                yield new BlockIntent(pos, BlockSpec.stair(
                        context.materials().require(action.slot()).id(), facing, action.top()),
                        owner, HouseBlockPlanner.COMPONENT_PRIORITY);
            }
            case SLAB -> new BlockIntent(pos, BlockSpec.slab(
                    context.materials().require(action.slot()).id(), action.top()),
                    owner, HouseBlockPlanner.COMPONENT_PRIORITY);
        };
        if (intent == null) {
            return;
        }
        out.add(intent);
        world.put(intent);
        if (action.kind() == ComponentProfile.TokenKind.MATERIAL
                && action.slot() == MaterialSlot.LADDER) {
            addLadderSupport(context, placement, owner, pos, world, out);
        }
    }

    private static boolean allowed(
            ComponentContext context,
            ComponentPlacement placement,
            ComponentPlacement.StoreySpan span,
            ComponentProfile.SectionSpec section,
            ComponentProfile.TokenAction action,
            BlockIntent current,
            int depth,
            int column,
            int[] cell,
            int y,
            boolean roof,
            ComponentWorld world) {
        if (placement.fixedLadderColumn()) {
            boolean centre = depth == 1 && column == 1;
            boolean fixedCore = centre && y > span.floorY() && y <= span.ceilingY();
            if (fixedCore) {
                return false;
            }
            if (nearDoor(world.doorColumns(span.floorY(), span.ceilingY()), cell[0], cell[1])) {
                return false;
            }
            if (depth == 0 && column == 1 && y > span.floorY()
                    && (action.kind() != ComponentProfile.TokenKind.MATERIAL
                    || !SOLID_MATERIALS.contains(action.slot()))) {
                return false;
            }
        }
        if (current == null) {
            return roof || !placement.confinedToRoom()
                    || placement.room().cells().contains(cell[0], cell[1]);
        }
        if (REPLACEABLE.contains(current.owner())) {
            return true;
        }
        if (current.owner().equals("support.beam") && placement.replaceStructuralShell()) {
            return true;
        }
        if (current.owner().startsWith("roof") && placement.replaceStructuralShell()) {
            return !roof
                    || section.roofHeight() == ComponentProfile.RoofHeightMode.FOOTPRINT_MAX
                    || section.anchors().contains(ComponentProfile.Anchor.ROOF_PLUS)
                    && section.offset() == 0;
        }
        if (!roof && placement.replaceRoofFill() && depth == 1
                && (current.owner().startsWith("roof") || current.owner().equals("wall"))) {
            return true;
        }
        if (roof && current.owner().startsWith("roof")) {
            return section.roofHeight() == ComponentProfile.RoofHeightMode.FOOTPRINT_MAX
                    || section.anchors().contains(ComponentProfile.Anchor.ROOF_PLUS)
                    && section.offset() == 0;
        }
        return false;
    }

    private static void emitFixedLadder(
            ComponentContext context,
            ComponentPlacement placement,
            String owner,
            ComponentPlacement.StoreySpan span,
            int y,
            ComponentWorld world,
            Set<LocalPos> claimed,
            List<BlockIntent> out) {
        LocalPos pos = local(placement.x(), y, placement.z(), context);
        claimed.add(pos);
        if (world.get(pos) != null) {
            BlockIntent current = world.get(pos);
            if (!REPLACEABLE.contains(current.owner())) {
                return;
            }
        }
        BlockSpec state = BlockSpec.with(context.materials().require(MaterialSlot.LADDER).id(),
                Map.of("facing", context.orientation().toWorldDirection(placement.inward()).getName()));
        BlockIntent intent = new BlockIntent(pos, state, owner, HouseBlockPlanner.COMPONENT_PRIORITY);
        out.add(intent);
        world.put(intent);
        addLadderSupport(context, placement, owner, pos, world, out);
    }

    private static void addLadderSupport(
            ComponentContext context,
            ComponentPlacement placement,
            String owner,
            LocalPos pos,
            ComponentWorld world,
            List<BlockIntent> out) {
        Direction back = placement.inward().getOpposite();
        LocalPos support = new LocalPos(pos.right() + back.getStepX(), pos.y(),
                pos.forward() + back.getStepZ());
        if (world.get(support) != null) {
            return;
        }
        BlockIntent intent = new BlockIntent(support, context.materials().wall(),
                owner + ".support", HouseBlockPlanner.COMPONENT_PRIORITY);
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
            ComponentProfile.SectionSpec section,
            ComponentPlacement placement,
            ComponentContext context) {
        int max = Integer.MIN_VALUE;
        List<String> grid = section.grid();
        for (int depth = 0; depth < grid.size(); depth++) {
            String row = grid.get(depth);
            for (int column = 0; column < row.length(); column++) {
                int[] cell = placement.cell(depth, column - (row.length() - 1) / 2);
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

    private static LocalPos local(int x, int y, int z, ComponentContext context) {
        return new LocalPos(x, y - context.floorY(), z + HouseBlockPlanner.FORWARD_OFFSET);
    }

    private static boolean nearDoor(CellSet doors, int x, int z) {
        for (CellSet.Cell door : doors) {
            if (Math.max(Math.abs(x - door.x()), Math.abs(z - door.z())) <= 1) {
                return true;
            }
        }
        return false;
    }
}
