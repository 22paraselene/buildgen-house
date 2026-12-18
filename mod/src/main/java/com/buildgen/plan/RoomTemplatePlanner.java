package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.TokenConnection;
import com.buildgen.config.TokenFacing;
import com.buildgen.config.WallSpec;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.MaterialSlot;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;

/**
 * Room-scoped template placement ({@code placement.type: "room"}): furniture
 * and other room-placed pieces such as wall torches or wall-mounted items.
 *
 * <p>All room templates share this one mechanism; the template's {@code wall}
 * decides free versus wall-anchored placement (and optional corner contact),
 * its sections anchor the grid layers at storey rows (standing layer or above),
 * and only tokens at the standing layer block walking. Rooms are processed
 * smallest first; templates follow the room {@code components} order; every
 * placement keeps the room's doors, stair landings, attic ladder and open
 * public edges mutually reachable.</p>
 */
final class RoomTemplatePlanner implements TemplatePlacements.Strategy {
    private final String type;
    private static final Direction[] HORIZONTAL = {
        Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST
    };
    /** Standing row offset above a storey floor: only these cells block walking. */
    private static final int STANDING_OFFSET = RoomInteriorSupport.STANDING_OFFSET;

    private record Orientation(int x, int z, Direction wallDir, Direction tangent, int score) {
    }

    private record TokenCell(char glyph, int row, int column, int offset, boolean upperDoor) {
        TokenCell(char glyph, int row, int column, int offset) {
            this(glyph, row, column, offset, false);
        }
    }

    private record LayoutResult(
            List<BlockIntent> intents, Set<Long> usedKeys, Set<Long> blockedKeys) {
    }

    RoomTemplatePlanner() {
        this("room");
    }

    RoomTemplatePlanner(String type) {
        this.type = type;
    }

    @Override
    public String type() {
        return type;
    }

    @Override
    public void plan(
            ComponentContext context, List<ComponentSetting> settings, List<BlockIntent> out) {
        out.addAll(plan(context, ComponentWorld.of(out, context.floorY()), type));
    }

    static List<BlockIntent> plan(ComponentContext context, ComponentWorld world) {
        return plan(context, world, "room");
    }

    static List<BlockIntent> plan(
            ComponentContext context, ComponentWorld world, String placementType) {
        List<BlockIntent> out = new ArrayList<>();
        boolean cabinet = "cabinet".equals(placementType);
        Map<String, ComponentProfile> catalog = cabinet
                ? context.style().cabinetTemplates() : context.style().furnitureTemplates();
        for (int storey = 1; storey <= (context.twoStorey() ? 2 : 1); storey++) {
            RoomInteriorSupport.StoreyView view =
                    RoomInteriorSupport.storeyView(context, world, storey);
            Set<Long> standingOccupied = standingOccupied(world, context,
                    view.storeyFloor() + STANDING_OFFSET);
            for (RoomPlan room : view.rooms()) {
                Set<Long> usedKeys = new HashSet<>();
                Set<Long> blockedXZ = RoomInteriorSupport.blockedForRoom(
                        standingOccupied, room, view.terminals().get(room));
                List<String> templates = RoomInteriorSupport.orderedTemplates(
                        context, room, id -> {
                            ComponentProfile candidate =
                                    catalog.get(id);
                            return candidate != null && placementType.equals(candidate.placement());
                        });
                for (String templateId : templates) {
                    ComponentProfile template = catalog.get(templateId);
                    if (template == null || !placementType.equals(template.placement())) {
                        continue;
                    }
                    int maxCopies = RoomInteriorSupport.maxCopiesIfTriggered(
                            context, room, templateId, storey);
                    if (maxCopies <= 0) {
                        continue;
                    }
                    for (int copy = 0; copy < maxCopies; copy++) {
                        LayoutResult result = placeTemplate(context, world, room, template,
                                view.storeyAnchor(), view.storeyFloor(), view.ceiling(),
                                view.wallCells(), view.terminals().get(room),
                                usedKeys, blockedXZ);
                        if (result == null) {
                            break;
                        }
                        for (BlockIntent intent : result.intents()) {
                            out.add(intent);
                            world.put(intent);
                        }
                        usedKeys.addAll(result.usedKeys());
                        blockedXZ.addAll(result.blockedKeys());
                    }
                }
            }
        }
        return out;
    }

    private static LayoutResult placeTemplate(
            ComponentContext context, ComponentWorld world, RoomPlan room,
            ComponentProfile template, ComponentProfile.Anchor storeyAnchor,
            int storeyFloor, int ceiling, CellSet wallCells, CellSet terminals,
            Set<Long> used, Set<Long> blockedWalk) {
        int standingY = storeyFloor + STANDING_OFFSET;
        CellSet doorColumns = world.doorColumns(storeyFloor, ceiling);
        String owner = "component." + template.id();
        WallSpec wall = template.wall();
        boolean anchored = wall != null && wall.anchored();
        List<Integer> distances = anchored ? wall.distanceCandidates() : List.of(0);
        List<WallSpec.CornerGap> corners = anchored ? wall.corner() : List.of();
        List<Orientation> orientations = orientations(room);
        List<ComponentPlacement.StoreySpan> stateSpans = List.of(
                new ComponentPlacement.StoreySpan(storeyAnchor, storeyFloor, ceiling));
        int roomArea = room.cells().size();
        ColorPlan colorPlan = context.colorPlan();
        ColorPlan.Snapshot colorStart = colorPlan.snapshot();
        colorPlan.beginGroup();
        boolean cabinet = "cabinet".equals(template.placement());
        for (ComponentProfile.WidthProfile width : orderedVariants(
                context, room, template, storeyAnchor, storeyFloor, roomArea, cabinet)) {
            // Area gating turns the ordered width fallback into a size tier:
            // a large layout can be limited to large rooms while a smaller
            // layout stays available as the fallback for the rest.
            if (!width.acceptsArea(roomArea)) {
                continue;
            }
            // Color choices made while trying one size variant are rolled back
            // unless that variant actually places, so a failed big tier never
            // consumes the house color budget.
            ColorPlan.Snapshot widthStart = colorPlan.snapshot();
            int originCol = template.originColumn() == null
                    ? (width.width() - 1) / 2
                    : Math.min(template.originColumn(), width.width() - 1);
            TokenStateResolver resolver = new TokenStateResolver(context, template);
            List<ComponentProfile.SectionSpec> sections =
                    storeySections(width, storeyAnchor);
            if (sections.isEmpty() || hasAbortingToken(template, sections, resolver)) {
                colorPlan.restore(widthStart);
                continue;
            }
            List<TokenCell> cells = new ArrayList<>();
            for (ComponentProfile.SectionSpec section : sections) {
                for (int row = 0; row < section.grid().size(); row++) {
                    String line = section.grid().get(row);
                    for (int col = 0; col < line.length(); col++) {
                        char glyph = line.charAt(col);
                        if (glyph == '.' || glyph == ' ') {
                            continue;
                        }
                        ComponentProfile.TokenAction action = template.actionAt(glyph);
                        if (action.kind() == ComponentProfile.TokenKind.NONE
                                || (cabinet
                                    ? !resolver.available(action, action.required())
                                    : resolver.blockId(glyph) == null)) {
                            continue;
                        }
                        cells.add(new TokenCell(glyph, row, col, section.offset()));
                    }
                }
            }
            if (cabinet) {
                // A door token without a half occupies y and y+1 of the same
                // grid cell. Add the upper cell to the footprint so clearance,
                // reserved cells and written intents all cover both halves.
                List<TokenCell> original = new ArrayList<>(cells);
                boolean roomForUpper = true;
                for (TokenCell cell : original) {
                    ComponentProfile.TokenAction action = template.actionAt(cell.glyph());
                    if (action.kind() == ComponentProfile.TokenKind.DOOR
                            && action.half() == null) {
                        if (storeyFloor + cell.offset() + 1 >= ceiling) {
                            roomForUpper = false;
                            break;
                        }
                        cells.add(new TokenCell(cell.glyph(), cell.row(), cell.column(),
                                cell.offset() + 1, true));
                    }
                }
                if (!roomForUpper) {
                    colorPlan.restore(widthStart);
                    continue;
                }
            }
            if (cells.isEmpty()) {
                colorPlan.restore(widthStart);
                continue;
            }
            int[] tangentRange = tangentRange(cells, originCol);
            // Necessary-condition prefilter: skip a variant whose footprint
            // cannot fit in the room's bounding box at all, so an oversized
            // fallback tier costs O(cells) instead of a full candidate sweep.
            if (!bboxCanFit(room, anchored, wall, cells, originCol)) {
                colorPlan.restore(widthStart);
                continue;
            }
            Map<Long, ComponentProfile.BoxShape> boxShapes = boxShapes(cells);
            List<AutoBlockProperties.Cell> autoCells = new ArrayList<>();
            for (TokenCell cell : cells) {
                if (cell.upperDoor()) {
                    continue;
                }
                autoCells.add(new AutoBlockProperties.Cell(cell.offset(), cell.row(),
                        cell.column(), template.actionAt(cell.glyph()),
                        resolver.blockId(cell.glyph())));
            }
            Map<Long, Map<String, String>> autoProps = AutoBlockProperties.resolve(autoCells);
            int cornerChoices = corners.isEmpty() ? 1 : corners.size();
            for (int gap : distances) {
                for (int ci = 0; ci < cornerChoices; ci++) {
                    WallSpec.CornerGap cornerNeed = corners.isEmpty() ? null : corners.get(ci);
                    for (Orientation orientation : orientations) {
                        LayoutResult result = tryCandidate(context, world, room, template,
                                width, cells, tangentRange, originCol, orientation, gap,
                                cornerNeed, wall.cornerSide(), anchored, storeyAnchor,
                                storeyFloor, standingY, wallCells, terminals, used,
                                blockedWalk, doorColumns, resolver, boxShapes, autoProps,
                                stateSpans, owner);
                        if (result != null) {
                            return result;
                        }
                    }
                }
            }
            colorPlan.restore(widthStart);
        }
        colorPlan.restore(colorStart);
        return null;
    }

    /**
     * Resolves box-glyph cells of one width variant with neighbour detection:
     * a corner glyph with a perpendicular continuation is an inner/outer corner
     * piece, without one it is an armrest end (left/right), and straight glyphs
     * take left/middle/right/single from their neighbours.
     */
    private static List<ComponentProfile.WidthProfile> orderedVariants(
            ComponentContext context, RoomPlan room, ComponentProfile template,
            ComponentProfile.Anchor anchor, int storeyFloor, int roomArea, boolean cabinet) {
        if (!cabinet) {
            return template.widths();
        }
        TokenStateResolver resolver = new TokenStateResolver(context, template);
        java.util.function.Predicate<ComponentProfile.WidthProfile> usable = width -> {
            if (!width.acceptsArea(roomArea)) {
                return false;
            }
            List<ComponentProfile.SectionSpec> sections = storeySections(width, anchor);
            return !sections.isEmpty() && !hasAbortingToken(template, sections, resolver);
        };
        List<ComponentProfile.WidthProfile> normal = template.widths().stream()
                .filter(width -> !width.fallback()).filter(usable).toList();
        List<ComponentProfile.WidthProfile> pool = !normal.isEmpty() ? normal
                : template.widths().stream().filter(ComponentProfile.WidthProfile::fallback)
                        .filter(usable).toList();
        if (pool.size() < 2) {
            return pool;
        }
        List<ComponentProfile.WidthProfile> remaining = new ArrayList<>(pool);
        List<ComponentProfile.WidthProfile> ordered = new ArrayList<>();
        String prefix = "cabinets.variant." + template.id() + "." + room.id() + "."
                + storeyFloor + ".";
        int round = 0;
        while (!remaining.isEmpty()) {
            long total = remaining.stream().mapToLong(ComponentProfile.WidthProfile::weight).sum();
            long roll = Math.floorMod(com.buildgen.seed.SeedResolver.derive(
                    context.seed(), prefix + round), total);
            int chosen = 0;
            for (int i = 0; i < remaining.size(); i++) {
                if (roll < remaining.get(i).weight()) {
                    chosen = i;
                    break;
                }
                roll -= remaining.get(i).weight();
            }
            ordered.add(remaining.remove(chosen));
            round++;
        }
        return ordered;
    }

    /**
     * Resolves box-glyph cells of one width variant with neighbour detection:
     */
    private static Map<Long, ComponentProfile.BoxShape> boxShapes(List<TokenCell> cells) {
        Map<Long, Character> glyphs = new HashMap<>();
        for (TokenCell cell : cells) {
            if (ComponentProfile.isBoxGlyph(cell.glyph())) {
                glyphs.put(ComponentProfile.boxCellKey(cell.offset(), cell.row(), cell.column()),
                        cell.glyph());
            }
        }
        return glyphs.isEmpty() ? Map.of() : ComponentProfile.resolveBoxShapes(glyphs);
    }

    private static LayoutResult tryCandidate(
            ComponentContext context, ComponentWorld world, RoomPlan room,
            ComponentProfile template, ComponentProfile.WidthProfile width,
            List<TokenCell> cells, int[] tangentRange, int originCol,
            Orientation orientation, int gap, WallSpec.CornerGap cornerNeed,
            WallSpec.CornerSide cornerSide, boolean anchored,
            ComponentProfile.Anchor storeyAnchor, int storeyFloor, int standingY,
            CellSet wallCells, CellSet terminals, Set<Long> used, Set<Long> blockedWalk,
            CellSet doorColumns, TokenStateResolver resolver,
            Map<Long, ComponentProfile.BoxShape> boxShapes,
            Map<Long, Map<String, String>> autoProps,
            List<ComponentPlacement.StoreySpan> stateSpans, String owner) {
        int anchorX = orientation.x();
        int anchorZ = orientation.z();
        Direction inward = orientation.wallDir();
        Direction tangent = orientation.tangent();
        // Quick wall checks: the back edge needs a real wall cell behind the gap,
        // and the gap cells themselves must be empty, free floor cells.
        Set<Long> gapKeys = new HashSet<>();
        if (anchored) {
            for (int c = tangentRange[0]; c <= tangentRange[1]; c++) {
                int wx = anchorX + tangent.getStepX() * c
                        - inward.getStepX() * (gap + 1);
                int wz = anchorZ + tangent.getStepZ() * c
                        - inward.getStepZ() * (gap + 1);
                if (!wallCells.contains(wx, wz)) {
                    return null;
                }
            }
            for (int k = 1; k <= gap; k++) {
                for (int c = tangentRange[0]; c <= tangentRange[1]; c++) {
                    int x = anchorX + tangent.getStepX() * c - inward.getStepX() * k;
                    int z = anchorZ + tangent.getStepZ() * c - inward.getStepZ() * k;
                    long key3 = key3(x, standingY, z);
                    if (!room.cells().contains(x, z) || used.contains(key3)
                            || !gapKeys.add(key3) || nearDoor(doorColumns, x, z)
                            || world.get(local(context, x, standingY, z)) != null) {
                        return null;
                    }
                }
            }
        }
        List<int[]> placed = new ArrayList<>();
        Set<Long> placedKeys = new HashSet<>();
        Set<Long> layoutUsed = new HashSet<>();
        Set<Long> blocking = new HashSet<>();
        List<TokenCell> placedCells = new ArrayList<>();
        for (TokenCell cell : cells) {
            int tangentOffset = cell.column() - originCol;
            int depth = cell.row();
            int x = anchorX + tangent.getStepX() * tangentOffset + inward.getStepX() * depth;
            int z = anchorZ + tangent.getStepZ() * tangentOffset + inward.getStepZ() * depth;
            int y = storeyFloor + cell.offset();
            if (!rollTokenChance(context, room, template, cell, x, y, z)) {
                continue;
            }
            long key3 = key3(x, y, z);
            if (!room.cells().contains(x, z) || used.contains(key3)
                    || gapKeys.contains(key3) || !placedKeys.add(key3)
                    || world.get(local(context, x, y, z)) != null) {
                return null;
            }
            boolean standing = y == standingY;
            if (standing) {
                if (terminals.contains(x, z) || nearDoor(doorColumns, x, z)) {
                    return null;
                }
                blocking.add(key(x, z));
            }
            placed.add(new int[] {x, y, z});
            placedCells.add(cell);
            layoutUsed.add(key3);
        }
        if (cornerNeed != null
                && !cornerMatches(room, wallCells, placed, tangent, cornerNeed, cornerSide)) {
            return null;
        }
        // Reachability: only standing-layer furniture blocks walking.
        Set<Long> walkBlocked = new HashSet<>(blockedWalk);
        walkBlocked.addAll(blocking);
        CellSet remaining = room.cells();
        for (long key : walkBlocked) {
            int x = (int) (key >> 32);
            int z = (int) key;
            remaining = remaining.difference(CellSet.of(new RectInt(x, x + 1, z, z + 1)));
        }
        if (!terminalsReachable(room, remaining, terminals)) {
            return null;
        }
        ComponentPlacement placement = new ComponentPlacement(room, anchorX, anchorZ,
                inward, tangent, inward.getOpposite(), width.width(), stateSpans,
                false, "", owner);
        List<BlockIntent> intents = new ArrayList<>();
        int index = 0;
        for (TokenCell cell : placedCells) {
            int[] xyz = placed.get(index++);
            long cellKey = ComponentProfile.boxCellKey(
                    cell.offset(), cell.row(), cell.column());
            Map<String, String> auto = autoProps.getOrDefault(cellKey, Map.of());
            BlockSpec state;
            if ("cabinet".equals(template.placement())) {
                Object stateKey = template.id() + "." + room.id() + "."
                        + xyz[0] + "." + xyz[1] + "." + xyz[2] + "." + cell.glyph();
                state = resolver.stateForCell(template.actionAt(cell.glyph()),
                        stateKey, placement, auto);
                if (state != null && "minecraft:air".equals(state.id())) {
                    state = null;
                }
            } else if (ComponentProfile.isBoxGlyph(cell.glyph())) {
                ComponentProfile.BoxShape shape = boxShapes.get(cellKey);
                state = resolver.state(ComponentProfile.boxAction(
                        cell.glyph(), template.glyphSlots(), shape),
                        cell.glyph(), placement, auto);
            } else {
                state = resolver.state(cell.glyph(), placement, auto);
            }
            if (state == null) {
                continue;
            }
            intents.add(new BlockIntent(
                    local(context, xyz[0], xyz[1], xyz[2]), state, owner,
                    HouseBlockPlanner.COMPONENT_PRIORITY));
        }
        if ("cabinet".equals(template.placement())) {
            connectShelves(context, intents, owner);
        }
        Set<Long> usedKeys = new HashSet<>(layoutUsed);
        usedKeys.addAll(gapKeys);
        return new LayoutResult(intents, usedKeys, blocking);
    }

    /**
     * AF-style shelves sample {@code horizontal: auto} in the shared token
     * table; after the complete candidate is written, adjacent shelves of the
     * same cabinet, storey, block and facing resolve to left/middle/right.
     */
    private static void connectShelves(
            ComponentContext context, List<BlockIntent> intents, String owner) {
        List<BlockSpec> replacements = new ArrayList<>();
        for (BlockIntent intent : intents) {
            BlockSpec state = intent.state();
            if (!"auto".equals(state.property("horizontal").orElse(null))) {
                continue;
            }
            Direction facing = Direction.byName(state.property("facing").orElse(""));
            if (facing == null) {
                continue;
            }
            boolean left = hasShelfNeighbour(context, intents, intent, owner, state,
                    facing.getCounterClockWise());
            boolean right = hasShelfNeighbour(context, intents, intent, owner, state,
                    facing.getClockWise());
            Map<String, String> props = new LinkedHashMap<>(state.properties());
            props.put("horizontal", left && right ? "middle" : left ? "left"
                    : right ? "right" : "single");
            replacements.add(BlockSpec.with(state.id(), props));
        }
        int next = 0;
        for (int i = 0; i < intents.size(); i++) {
            if ("auto".equals(intents.get(i).state().property("horizontal").orElse(null))) {
                BlockIntent old = intents.get(i);
                intents.set(i, new BlockIntent(old.pos(), replacements.get(next++),
                        old.owner(), old.priority()));
            }
        }
    }

    private static boolean hasShelfNeighbour(ComponentContext context,
            List<BlockIntent> intents, BlockIntent origin, String owner,
            BlockSpec state, Direction step) {
        Direction planStep;
        com.buildgen.plan.Orientation orientation = context.orientation();
        if (step == orientation.right()) {
            planStep = Direction.EAST;
        } else if (step == orientation.right().getOpposite()) {
            planStep = Direction.WEST;
        } else if (step == orientation.facing()) {
            planStep = Direction.SOUTH;
        } else {
            planStep = Direction.NORTH;
        }
        int x = context.planX(origin.pos()) + planStep.getStepX();
        int z = context.planZ(origin.pos()) + planStep.getStepZ();
        for (BlockIntent other : intents) {
            if (other == origin || !other.owner().equals(owner)) {
                continue;
            }
            if (context.planX(other.pos()) != x || other.pos().y() != origin.pos().y()
                    || context.planZ(other.pos()) != z) {
                continue;
            }
            BlockSpec candidate = other.state();
            if (candidate.id().equals(state.id())
                    && state.property("facing").orElse("")
                            .equals(candidate.property("facing").orElse(""))
                    && candidate.property("horizontal").orElse("").equals("auto")) {
                return true;
            }
        }
        return false;
    }

    /** Optional furniture tokens are rolled per cell, independently of placement orientation. */
    private static boolean rollTokenChance(
            ComponentContext context, RoomPlan room, ComponentProfile template,
            TokenCell cell, int x, int y, int z) {
        return RoomInteriorSupport.rollTokenChance(
                context, template.actionAt(cell.glyph()).chance(),
                template.id() + "." + room.id() + "." + x + "." + y + "."
                        + z + "." + cell.glyph());
    }

    private static List<ComponentProfile.SectionSpec> storeySections(
            ComponentProfile.WidthProfile width, ComponentProfile.Anchor anchor) {
        List<ComponentProfile.SectionSpec> sections = new ArrayList<>();
        for (ComponentProfile.SectionSpec section : width.sections()) {
            if (section.appliesTo(anchor)) {
                sections.add(section);
            }
        }
        return sections;
    }

    private static boolean hasAbortingToken(
            ComponentProfile template, List<ComponentProfile.SectionSpec> sections,
            TokenStateResolver resolver) {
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

    private static int[] tangentRange(List<TokenCell> cells, int originCol) {
        int min = Integer.MAX_VALUE;
        int max = Integer.MIN_VALUE;
        for (TokenCell cell : cells) {
            int tangent = cell.column() - originCol;
            min = Math.min(min, tangent);
            max = Math.max(max, tangent);
        }
        return new int[] {min, max};
    }

    /**
     * Necessary-condition footprint check against the room's bounding box.
     *
     * <p>A wall-anchored variant needs {@code gap + 1 + maxRow} cells along its
     * inward axis (the wall cell, the gap cells and the depth rows) and a
     * {@code span} wide tangent run; a free variant needs {@code maxRow + 1}
     * cells along its inward axis. The inward axis can be either box axis and
     * the tangent the other, so one of the two pairings must fit. Irregular
     * (L/T) rooms may still fail later; this only rejects variants that cannot
     * fit anywhere in the box.</p>
     */
    private static boolean bboxCanFit(
            RoomPlan room, boolean anchored, WallSpec wall, List<TokenCell> cells,
            int originCol) {
        RectInt bounds = room.bounds().orElseThrow();
        int boxX = bounds.x1() - bounds.x0();
        int boxZ = bounds.z1() - bounds.z0();
        int maxRow = 0;
        int minCol = Integer.MAX_VALUE;
        int maxCol = Integer.MIN_VALUE;
        for (TokenCell cell : cells) {
            maxRow = Math.max(maxRow, cell.row());
            minCol = Math.min(minCol, cell.column());
            maxCol = Math.max(maxCol, cell.column());
        }
        int span = maxCol - minCol + 1;
        int minGap = Integer.MAX_VALUE;
        if (anchored && wall != null) {
            for (int gap : wall.distanceCandidates()) {
                minGap = Math.min(minGap, gap);
            }
        }
        if (minGap == Integer.MAX_VALUE) {
            minGap = 0;
        }
        int extent = anchored ? minGap + 1 + maxRow : maxRow + 1;
        return (extent <= boxX && span <= boxZ) || (extent <= boxZ && span <= boxX);
    }

    /**
     * Corner contact: the nearest occupied cell on the requested tangent side
     * must sit {@code need} empty cells away from a real perpendicular wall.
     * {@code START} measures the grid's col 0 side ({@code -tangent}) only, so
     * an asymmetric L layout cannot pass the check from its far top-row end.
     */
    private static boolean cornerMatches(
            RoomPlan room, CellSet wallCells, List<int[]> placed, Direction tangent,
            WallSpec.CornerGap need, WallSpec.CornerSide cornerSide) {
        // START/END measure the grid's first/last column only (the placed cells
        // with the smallest/largest tangent coordinate). Measuring every cell
        // lets a notch in an irregular room satisfy the check from a column
        // that is not on the requested side.
        int minT = Integer.MAX_VALUE;
        int maxT = Integer.MIN_VALUE;
        for (int[] xyz : placed) {
            int t = xyz[0] * tangent.getStepX() + xyz[2] * tangent.getStepZ();
            minT = Math.min(minT, t);
            maxT = Math.max(maxT, t);
        }
        Direction[] sides = switch (cornerSide) {
            case START -> new Direction[] {tangent.getOpposite()};
            case END -> new Direction[] {tangent};
            case EITHER -> new Direction[] {tangent, tangent.getOpposite()};
        };
        for (Direction side : sides) {
            int best = Integer.MAX_VALUE;
            for (int[] xyz : placed) {
                int x = xyz[0];
                int z = xyz[2];
                int t = x * tangent.getStepX() + z * tangent.getStepZ();
                if ((cornerSide == WallSpec.CornerSide.START && t != minT)
                        || (cornerSide == WallSpec.CornerSide.END && t != maxT)) {
                    continue;
                }
                int gap = 0;
                int nx = x + side.getStepX();
                int nz = z + side.getStepZ();
                while (room.cells().contains(nx, nz)) {
                    gap++;
                    nx += side.getStepX();
                    nz += side.getStepZ();
                }
                if (wallCells.contains(nx, nz)) {
                    best = Math.min(best, gap);
                }
            }
            if (best != Integer.MAX_VALUE && need.matches(best)) {
                return true;
            }
        }
        return false;
    }

    /**
     * XZ cells that already hold a block on the standing row (cabinets and
     * other components placed before furniture). Room furniture must both avoid
     * these cells and keep its terminal walk-reachability around them.
     */
    static Set<Long> standingOccupied(
            ComponentWorld world, ComponentContext context, int standingY) {
        Set<Long> out = new HashSet<>();
        for (BlockIntent intent : world.values()) {
            if (intent.pos().y() + context.floorY() != standingY) {
                continue;
            }
            // Clearance AIR markers (door approaches, window air rows) are not
            // blocks; walking through them is allowed and cabinets may not treat
            // them as occupied structure.
            if ("minecraft:air".equals(intent.state().id())) {
                continue;
            }
            int x = intent.pos().right();
            int z = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
            out.add(key(x, z));
        }
        return out;
    }

    static CellSet terminals(
            ComponentContext context, RoomPlan room, int storey, int ceiling,
            ComponentWorld world, Map<String, RoomPlan> roomsById) {
        int storeyFloor = storey == 1 ? context.floorY() : context.upperY();
        CellSet terminals = CellSet.of();
        for (BlockIntent intent : world.values()) {
            String owner = intent.owner();
            int x = intent.pos().right();
            int z = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
            int intentY = intent.pos().y() + context.floorY();
            if (intentY <= storeyFloor || intentY > ceiling) {
                continue;
            }
            if (owner.startsWith("door.")
                    && intent.state().property("hinge").isPresent()) {
                // Every built door leaf, including terrace doors that carry no
                // DoorSite, keeps the cells on this room's side of its wall.
                for (Direction side : HORIZONTAL) {
                    int nx = x + side.getStepX();
                    int nz = z + side.getStepZ();
                    if (room.cells().contains(nx, nz)) {
                        terminals = terminals.union(unit(nx, nz));
                    }
                }
            } else if (owner.startsWith("component.attic_ladder")
                    || owner.startsWith("ladder.")) {
                if (room.cells().contains(x, z)) {
                    terminals = terminals.union(unit(x, z));
                }
            }
        }
        if (context.flight().isPresent()) {
            StairFlight flight = context.flight().orElseThrow();
            if (storey == 1) {
                terminals = addCells(terminals, room, flight.entryLanding());
                terminals = addCells(terminals, room, flight.treadCells());
            } else {
                terminals = addCells(terminals, room, flight.exitLanding());
                terminals = addCells(terminals, room, flight.exitApproach());
            }
        }
        if (storey == 2 && context.upper().isPresent()) {
            UpperFloorPlan upper = context.upper().orElseThrow();
            terminals = addCells(terminals, room, upper.exitLanding());
            terminals = addCells(terminals, room, upper.exitApproach());
        }
        // Public rooms that share a clean edge have no wall band between them,
        // so the room's side of that open edge must stay passable too.
        for (String openId : room.openRoomIds()) {
            RoomPlan open = roomsById.get(openId);
            if (open != null) {
                terminals = terminals.union(openBoundary(room.cells(), open.cells()));
            }
        }
        return terminals;
    }

    private static CellSet openBoundary(CellSet roomCells, CellSet openCells) {
        CellSet.Builder boundary = CellSet.builder();
        for (CellSet.Cell cell : roomCells) {
            for (Direction side : HORIZONTAL) {
                if (openCells.contains(cell.x() + side.getStepX(),
                        cell.z() + side.getStepZ())) {
                    boundary.add(new RectInt(cell.x(), cell.x() + 1, cell.z(), cell.z() + 1));
                    break;
                }
            }
        }
        return boundary.build();
    }

    private static CellSet addCells(CellSet out, RoomPlan room, CellSet cells) {
        for (CellSet.Cell cell : cells) {
            if (room.cells().contains(cell.x(), cell.z())) {
                out = out.union(unit(cell.x(), cell.z()));
            }
        }
        return out;
    }

    static boolean terminalsReachable(
            RoomPlan room, CellSet remaining, CellSet terminals) {
        List<CellSet.Cell> targets = new ArrayList<>();
        for (CellSet.Cell cell : terminals) {
            if (room.cells().contains(cell.x(), cell.z())) {
                targets.add(cell);
            }
        }
        if (targets.isEmpty()) {
            return true;
        }
        CellSet.Cell start = targets.get(0);
        if (!remaining.contains(start.x(), start.z())) {
            return false;
        }
        Set<Long> visited = new HashSet<>();
        ArrayDeque<CellSet.Cell> queue = new ArrayDeque<>();
        visited.add(key(start.x(), start.z()));
        queue.add(start);
        while (!queue.isEmpty()) {
            CellSet.Cell current = queue.poll();
            for (Direction side : HORIZONTAL) {
                int nx = current.x() + side.getStepX();
                int nz = current.z() + side.getStepZ();
                long key = key(nx, nz);
                if (remaining.contains(nx, nz) && visited.add(key)) {
                    queue.add(new CellSet.Cell(nx, nz));
                }
            }
        }
        for (CellSet.Cell target : targets) {
            if (!visited.contains(key(target.x(), target.z()))) {
                return false;
            }
        }
        return true;
    }

    static boolean nearDoor(CellSet doorColumns, int x, int z) {
        for (CellSet.Cell door : doorColumns) {
            if (Math.max(Math.abs(x - door.x()), Math.abs(z - door.z())) < 2) {
                return true;
            }
        }
        return false;
    }

    /** Cell ordering: wall/corner cells first, then coordinates and frame directions. */
    private static List<Orientation> orientations(RoomPlan room) {
        RectInt bounds = room.bounds().orElseThrow();
        List<Orientation> out = new ArrayList<>();
        for (CellSet.Cell cell : room.cells()) {
            for (Direction wallDir : HORIZONTAL) {
                int score = Math.min(
                        Math.min(Math.abs(cell.x() - bounds.x0()),
                                Math.abs(cell.x() - (bounds.x1() - 1))),
                        Math.min(Math.abs(cell.z() - bounds.z0()),
                                Math.abs(cell.z() - (bounds.z1() - 1))));
                out.add(new Orientation(cell.x(), cell.z(), wallDir,
                        wallDir.getClockWise(), score));
                out.add(new Orientation(cell.x(), cell.z(), wallDir,
                        wallDir.getCounterClockWise(), score));
            }
        }
        out.sort(Comparator.comparingInt(Orientation::score)
                .thenComparingInt(Orientation::x)
                .thenComparingInt(Orientation::z)
                .thenComparingInt(o -> o.wallDir().ordinal())
                // Preferred tangent is the plan counter-clockwise side of
                // inward; that is the frame templates are authored in. The
                // clockwise tangent is the mirrored fallback, and
                // TokenStateResolver swaps authored left/right connections
                // there so LEFT/RIGHT and inner/outer stay correct.
                .thenComparingInt(o -> o.tangent() == o.wallDir().getCounterClockWise()
                        ? 0 : 1)
                .thenComparingInt(o -> o.tangent().ordinal()));
        return out;
    }

    private static CellSet unit(int x, int z) {
        return CellSet.of(new RectInt(x, x + 1, z, z + 1));
    }

    static LocalPos local(ComponentContext context, int x, int y, int z) {
        return context.toLocal(x, y, z);
    }

    static long key(int x, int z) {
        return CellSet.columnKey(x, z);
    }

    private static long key3(int x, int y, int z) {
        long k = x + 100000L;
        k = (k << 21) | (z + 100000L);
        return (k << 17) | (y + 1000L);
    }
}
