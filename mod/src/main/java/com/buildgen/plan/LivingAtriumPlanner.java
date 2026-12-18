package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;

/** Edge-first atrium placement; centred fallback uses maximal inscribed rectangles. */
final class LivingAtriumPlanner {
    private static final Direction[] SIDES = {
            Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST};

    record Plan(RectInt opening, CellSet railing, EnumSet<Direction> passageSides,
                int flushFreeSides, int size) {
    }

    private LivingAtriumPlanner() {
    }

    static Plan plan(ComponentContext context, RoomPlan living, ComponentWorld world,
            Map<String, RoomPlan> roomsById, int size, CellSet replaceable,
            CellSet forbidden) {
        EnumSet<Direction> passage = passageSides(context, living, world, roomsById);
        CellSet terminals = RoomTemplatePlanner.terminals(
                context, living, 2, context.roofY(), world, roomsById);
        RectInt bounds = living.bounds().orElseThrow();
        int footprint = size + 2;
        Plan bestEdge = null;
        int bestEdgeCount = 0;
        for (int fx = bounds.x0(); fx + footprint <= bounds.x1(); fx++) {
            for (int fz = bounds.z0(); fz + footprint <= bounds.z1(); fz++) {
                Plan candidate = candidate(living, fx, fz, size, passage, terminals,
                        replaceable, forbidden);
                if (candidate == null) {
                    continue;
                }
                if (candidate.flushFreeSides() > bestEdgeCount) {
                    bestEdge = candidate;
                    bestEdgeCount = candidate.flushFreeSides();
                }
            }
        }
        if (bestEdge != null) {
            return bestEdge;
        }
        List<RectInt> rectangles = maximalRectangles(living.cells(), bounds);
        rectangles.sort(Comparator.comparingInt(
                        (RectInt rect) -> rect.x1() - rect.x0())
                .thenComparingInt(rect -> rect.z1() - rect.z0()).reversed()
                .thenComparingInt(RectInt::x0).thenComparingInt(RectInt::z0));
        for (RectInt rect : rectangles) {
            int width = rect.x1() - rect.x0();
            int depth = rect.z1() - rect.z0();
            if (width < footprint || depth < footprint) {
                continue;
            }
            int fx = rect.x0() + (width - footprint) / 2;
            int fz = rect.z0() + (depth - footprint) / 2;
            Plan candidate = candidate(living, fx, fz, size, passage, terminals,
                    replaceable, forbidden);
            if (candidate != null) {
                return candidate;
            }
        }
        return null;
    }

    private static Plan candidate(RoomPlan living, int footprintX, int footprintZ, int size,
            EnumSet<Direction> passage, CellSet terminals, CellSet replaceable,
            CellSet forbidden) {
        int footprint = size + 2;
        RectInt frame = new RectInt(footprintX, footprintX + footprint,
                footprintZ, footprintZ + footprint);
        for (int x = frame.x0(); x < frame.x1(); x++) {
            for (int z = frame.z0(); z < frame.z1(); z++) {
                if (!living.cells().contains(x, z) || !replaceable.contains(x, z)
                        || forbidden.contains(x, z)) {
                    return null;
                }
            }
        }
        RectInt hole = new RectInt(footprintX + 1, footprintX + 1 + size,
                footprintZ + 1, footprintZ + 1 + size);
        CellSet ring = ring(frame, hole);
        if (!marginsFit(living, hole, ring, passage)) {
            return null;
        }
        CellSet remaining = living.cells().difference(CellSet.of(frame));
        if (!RoomTemplatePlanner.terminalsReachable(living, remaining, terminals)) {
            return null;
        }
        int edges = 0;
        for (Direction side : SIDES) {
            if (!passage.contains(side) && touchesBoundary(living, hole, side)) {
                edges++;
            }
        }
        return new Plan(hole, ring, EnumSet.copyOf(passage), edges, size);
    }

    private static boolean touchesBoundary(RoomPlan living, RectInt hole, Direction side) {
        switch (side) {
            case NORTH -> {
                for (int x = hole.x0() - 1; x <= hole.x1(); x++) {
                    if (living.cells().contains(x, hole.z0() - 2)) {
                        return false;
                    }
                }
            }
            case SOUTH -> {
                for (int x = hole.x0() - 1; x <= hole.x1(); x++) {
                    if (living.cells().contains(x, hole.z1() + 1)) {
                        return false;
                    }
                }
            }
            case WEST -> {
                for (int z = hole.z0() - 1; z <= hole.z1(); z++) {
                    if (living.cells().contains(hole.x0() - 2, z)) {
                        return false;
                    }
                }
            }
            case EAST -> {
                for (int z = hole.z0() - 1; z <= hole.z1(); z++) {
                    if (living.cells().contains(hole.x1() + 1, z)) {
                        return false;
                    }
                }
            }
            default -> throw new IllegalArgumentException("horizontal side expected");
        }
        return true;
    }

    private static EnumSet<Direction> passageSides(ComponentContext context, RoomPlan living,
            ComponentWorld world, Map<String, RoomPlan> rooms) {
        EnumSet<Direction> sides = EnumSet.noneOf(Direction.class);
        for (CellSet.Cell cell : living.cells()) {
            for (Direction side : SIDES) {
                int nx = cell.x() + side.getStepX();
                int nz = cell.z() + side.getStepZ();
                if (living.cells().contains(nx, nz)) {
                    continue;
                }
                boolean needed = false;
                for (String openId : living.openRoomIds()) {
                    RoomPlan open = rooms.get(openId);
                    if (open != null && open.cells().contains(nx, nz)) {
                        needed = true;
                    }
                }
                if (!needed) {
                    for (BlockIntent intent : world.values()) {
                        if (!intent.owner().startsWith("door.")
                                || intent.state().property("hinge").isEmpty()) {
                            continue;
                        }
                        int planY = intent.pos().y() + context.floorY();
                        int x = intent.pos().right();
                        int z = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
                        if (planY > context.upperY() && planY < context.roofY()
                                && x == nx && z == nz) {
                            needed = true;
                            break;
                        }
                    }
                }
                if (needed) {
                    sides.add(side);
                }
            }
        }
        return sides;
    }

    private static boolean marginsFit(RoomPlan living, RectInt hole, CellSet ring,
            EnumSet<Direction> passage) {
        for (Direction side : passage) {
            for (int distance = 1; distance <= 2; distance++) {
                for (CellSet.Cell cell : sideLine(hole, side, distance)) {
                    if (distance == 1) {
                        if (!ring.contains(cell.x(), cell.z())) {
                            return false;
                        }
                    } else if (!living.cells().contains(cell.x(), cell.z())) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private static List<CellSet.Cell> sideLine(RectInt hole, Direction side, int distance) {
        List<CellSet.Cell> out = new ArrayList<>();
        switch (side) {
            case NORTH -> {
                for (int x = hole.x0(); x < hole.x1(); x++) {
                    out.add(new CellSet.Cell(x, hole.z0() - distance));
                }
            }
            case SOUTH -> {
                for (int x = hole.x0(); x < hole.x1(); x++) {
                    out.add(new CellSet.Cell(x, hole.z1() - 1 + distance));
                }
            }
            case WEST -> {
                for (int z = hole.z0(); z < hole.z1(); z++) {
                    out.add(new CellSet.Cell(hole.x0() - distance, z));
                }
            }
            case EAST -> {
                for (int z = hole.z0(); z < hole.z1(); z++) {
                    out.add(new CellSet.Cell(hole.x1() - 1 + distance, z));
                }
            }
            default -> throw new IllegalArgumentException("horizontal side expected");
        }
        return out;
    }

    private static CellSet ring(RectInt frame, RectInt hole) {
        CellSet.Builder out = CellSet.builder();
        for (int x = frame.x0(); x < frame.x1(); x++) {
            for (int z = frame.z0(); z < frame.z1(); z++) {
                if (!hole.contains(x, z)) {
                    out.add(new RectInt(x, x + 1, z, z + 1));
                }
            }
        }
        return out.build();
    }

    private static List<RectInt> maximalRectangles(CellSet cells, RectInt bounds) {
        List<RectInt> out = new ArrayList<>();
        for (int x0 = bounds.x0(); x0 < bounds.x1(); x0++) {
            for (int x1 = x0 + 1; x1 <= bounds.x1(); x1++) {
                for (int z0 = bounds.z0(); z0 < bounds.z1(); z0++) {
                    for (int z1 = z0 + 1; z1 <= bounds.z1(); z1++) {
                        RectInt rect = new RectInt(x0, x1, z0, z1);
                        if (!allClear(cells, rect) || expandable(cells, rect)
                                || rect.x1() - rect.x0() < 3
                                || rect.z1() - rect.z0() < 3) {
                            continue;
                        }
                        out.add(rect);
                    }
                }
            }
        }
        return out;
    }

    private static boolean allClear(CellSet cells, RectInt rect) {
        for (int x = rect.x0(); x < rect.x1(); x++) {
            for (int z = rect.z0(); z < rect.z1(); z++) {
                if (!cells.contains(x, z)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean expandable(CellSet cells, RectInt rect) {
        for (int z = rect.z0(); z < rect.z1(); z++) {
            if (cells.contains(rect.x0() - 1, z) || cells.contains(rect.x1(), z)) {
                return true;
            }
        }
        for (int x = rect.x0(); x < rect.x1(); x++) {
            if (cells.contains(x, rect.z0() - 1) || cells.contains(x, rect.z1())) {
                return true;
            }
        }
        return false;
    }

    static List<CellSet.Cell> cellsFor(RectInt rect) {
        List<CellSet.Cell> out = new ArrayList<>();
        for (int x = rect.x0(); x < rect.x1(); x++) {
            for (int z = rect.z0(); z < rect.z1(); z++) {
                out.add(new CellSet.Cell(x, z));
            }
        }
        return out;
    }
}
