package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.core.Direction;

/**
 * Builds a top gable roof from the true top projection.
 *
 * <p>The projection is cleaned only for roof decomposition; every original
 * column is still checked for coverage at the end. The cleaned shape is split
 * into a largest main rectangle and at most two wings, each with its own
 * two-slope height function. Heights are merged per column by maximum, so the
 * intersection of two pieces produces valleys without polygon clipping.</p>
 *
 * <p>All thresholds and tie-breaks are fixed. The same footprint and wall top
 * therefore always produce the same plan.</p>
 */
public final class RoofGenerator {
    static final int EAVES = 1;
    static final double PITCH = 1.0;
    static final int MAX_PIECES = 3;
    static final int MIN_PIECE_SHORT_SIDE = 4;
    static final int MIN_WING_AREA = 16;

    private static final Direction[] SIDES = {
        Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST
    };

    private RoofGenerator() {
    }

    public static RoofPlan generate(CellSet footprint, int wallTopY) {
        Objects.requireNonNull(footprint, "footprint");
        int baseY = wallTopY + 1;
        if (footprint.isEmpty()) {
            return new RoofPlan(footprint, wallTopY, List.of(),
                    Map.of(), CellSet.of(), CellSet.of(), List.of(), Map.of());
        }

        CellSet clean = clean(footprint);
        List<RectInt> rectangles = decompose(clean, MAX_PIECES);
        List<RoofPlan.Piece> pieces = new ArrayList<>();
        if (!rectangles.isEmpty()
                && shortSide(rectangles.get(0)) >= MIN_PIECE_SHORT_SIDE) {
            RectInt mainRect = rectangles.get(0);
            RoofPlan.Piece main = piece(mainRect, longAxis(mainRect),
                    RoofPlan.PieceRole.MAIN, baseY, slopeDomain(mainRect, longAxis(mainRect)));
            pieces.add(main);
            int minWingArea = Math.max(MIN_WING_AREA,
                    (int) Math.ceil(mainRect.area() * 0.08));
            for (int i = 1; i < rectangles.size() && pieces.size() < MAX_PIECES; i++) {
                RectInt candidate = rectangles.get(i);
                if (shortSide(candidate) < MIN_PIECE_SHORT_SIDE
                        || candidate.area() < minWingArea
                        || !adjacent(candidate, pieces)) {
                    continue;
                }
                RoofPlan.Piece wing = wing(candidate, main, baseY);
                if (wing != null) {
                    pieces.add(wing);
                }
            }
        }
        return assemble(footprint, wallTopY, pieces);
    }

    private static RoofPlan assemble(
            CellSet footprint, int wallTopY, List<RoofPlan.Piece> pieces) {
        int baseY = wallTopY + 1;
        TreeMap<RoofPlan.Column, List<RoofPlan.Piece>> contributions = new TreeMap<>();
        for (RoofPlan.Piece piece : pieces) {
            for (CellSet.Cell cell : piece.domain()) {
                OptionalInt height = piece.heightAt(cell.x(), cell.z());
                if (height.isPresent()) {
                    contributions.computeIfAbsent(new RoofPlan.Column(cell.x(), cell.z()),
                            ignored -> new ArrayList<>()).add(piece);
                }
            }
        }

        TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells = new TreeMap<>();
        for (Map.Entry<RoofPlan.Column, List<RoofPlan.Piece>> entry : contributions.entrySet()) {
            RoofPlan.Column column = entry.getKey();
            int bestY = Integer.MIN_VALUE;
            int owners = 0;
            RoofPlan.Piece best = null;
            for (RoofPlan.Piece piece : entry.getValue()) {
                int y = piece.heightAt(column.x(), column.z()).orElseThrow();
                if (y > bestY) {
                    bestY = y;
                    best = piece;
                    owners = 1;
                } else if (y == bestY) {
                    owners++;
                }
            }
            RoofPlan.Role role;
            if (!footprint.contains(column.x(), column.z())) {
                role = RoofPlan.Role.EAVE;
            } else if (owners > 1) {
                role = RoofPlan.Role.VALLEY;
            } else if (best != null && best.isRidge(column.x(), column.z())) {
                role = RoofPlan.Role.RIDGE;
            } else {
                role = RoofPlan.Role.SLOPE;
            }
            cells.put(column, new RoofPlan.RoofCell(bestY, role, best,
                    best == null ? null : best.slopeFacing(column.x(), column.z())));
        }

        CellSet.Builder eaveBuilder = CellSet.builder();
        for (CellSet.Cell cell : footprint) {
            for (Direction side : SIDES) {
                int x = cell.x() + side.getStepX();
                int z = cell.z() + side.getStepZ();
                RoofPlan.Column column = new RoofPlan.Column(x, z);
                if (!footprint.contains(x, z) && !cells.containsKey(column)) {
                    cells.put(column, new RoofPlan.RoofCell(wallTopY,
                            RoofPlan.Role.EAVE, null, side.getOpposite()));
                    eaveBuilder.add(new RectInt(x, x + 1, z, z + 1));
                }
            }
        }

        CellSet.Builder flatBuilder = CellSet.builder();
        for (CellSet.Cell cell : footprint) {
            RoofPlan.Column column = new RoofPlan.Column(cell.x(), cell.z());
            RoofPlan.RoofCell surface = cells.get(column);
            if (surface == null || surface.y() < baseY) {
                cells.put(column, new RoofPlan.RoofCell(baseY,
                        RoofPlan.Role.FLAT_COVER, null, null));
                flatBuilder.add(new RectInt(cell.x(), cell.x() + 1,
                        cell.z(), cell.z() + 1));
            }
        }

        List<RoofPlan.GableFill> gableFills = new ArrayList<>();
        for (CellSet.Cell cell : footprint) {
            if (!isBoundary(footprint, cell.x(), cell.z())) {
                continue;
            }
            RoofPlan.RoofCell surface = cells.get(new RoofPlan.Column(cell.x(), cell.z()));
            if (surface != null && surface.y() > baseY) {
                gableFills.add(new RoofPlan.GableFill(
                        new RoofPlan.Column(cell.x(), cell.z()), baseY, surface.y() - 1));
            }
        }

        TreeMap<RoofPlan.Column, RoofPlan.RoofCell> protrusions = new TreeMap<>();
        for (RoofPlan.Piece piece : pieces) {
            addGableProtrusions(piece, footprint, cells, protrusions);
        }

        return new RoofPlan(footprint, wallTopY, pieces, cells,
                eaveBuilder.build(), flatBuilder.build(), gableFills, protrusions);
    }

    private static RoofPlan.Piece wing(
            RectInt rect, RoofPlan.Piece main, int baseY) {
        RoofPlan.RidgeAxis axis = directionTo(main.rect(), rect);
        RoofPlan.Piece wing = piece(rect, axis, RoofPlan.PieceRole.WING, baseY,
                slopeDomain(rect, axis));
        if (wing.ridgeY() > main.ridgeY() - 1) {
            return null;
        }
        CellSet extension = extensionIntoMain(wing, main);
        return piece(rect, axis, RoofPlan.PieceRole.WING, baseY,
                wing.domain().union(extension));
    }

    /** Ridge axis points from the wing toward the main rectangle. */
    private static RoofPlan.RidgeAxis directionTo(RectInt main, RectInt wing) {
        double mainX = (main.x0() + main.x1() - 1) / 2.0;
        double mainZ = (main.z0() + main.z1() - 1) / 2.0;
        double wingX = (wing.x0() + wing.x1() - 1) / 2.0;
        double wingZ = (wing.z0() + wing.z1() - 1) / 2.0;
        return Math.abs(mainX - wingX) >= Math.abs(mainZ - wingZ)
                ? RoofPlan.RidgeAxis.X : RoofPlan.RidgeAxis.Z;
    }

    private static RoofPlan.Piece piece(
            RectInt rect, RoofPlan.RidgeAxis axis, RoofPlan.PieceRole role,
            int baseY, CellSet domain) {
        int v0 = axis == RoofPlan.RidgeAxis.X ? rect.z0() : rect.x0();
        int v1 = axis == RoofPlan.RidgeAxis.X ? rect.z1() : rect.x1();
        double ridgeLine = v0 + (v1 - v0 - 1) / 2.0;
        double halfSpan = (v1 - v0 - 1) / 2.0;
        return new RoofPlan.Piece(rect, axis, ridgeLine, halfSpan, baseY, PITCH, role, domain);
    }

    private static CellSet extensionIntoMain(RoofPlan.Piece wing, RoofPlan.Piece main) {
        RectInt wingRect = wing.rect();
        RectInt mainRect = main.rect();
        boolean alongX = wing.ridgeAxis() == RoofPlan.RidgeAxis.X;
        int wingAlong0 = alongX ? wingRect.x0() : wingRect.z0();
        int wingAlong1 = alongX ? wingRect.x1() : wingRect.z1();
        int wingPerp0 = alongX ? wingRect.z0() : wingRect.x0();
        int wingPerp1 = alongX ? wingRect.z1() : wingRect.x1();
        int mainAlong0 = alongX ? mainRect.x0() : mainRect.z0();
        int mainAlong1 = alongX ? mainRect.x1() : mainRect.z1();
        int mainPerp0 = alongX ? mainRect.z0() : mainRect.x0();
        int mainPerp1 = alongX ? mainRect.z1() : mainRect.x1();
        int perp0 = Math.max(wingPerp0, mainPerp0);
        int perp1 = Math.min(wingPerp1, mainPerp1);
        if (perp0 >= perp1) {
            return CellSet.of();
        }

        double wingCentre = (wingAlong0 + wingAlong1 - 1) / 2.0;
        int extension0;
        int extension1;
        if (wingCentre < main.ridgeLine()) {
            extension0 = wingAlong1;
            extension1 = Math.min(mainAlong1, (int) Math.floor(main.ridgeLine()) + 1);
        } else {
            extension0 = Math.max(mainAlong0, (int) Math.ceil(main.ridgeLine()));
            extension1 = wingAlong0;
        }
        if (extension0 >= extension1) {
            return CellSet.of();
        }
        RectInt extension = alongX
                ? new RectInt(extension0, extension1, perp0, perp1)
                : new RectInt(perp0, perp1, extension0, extension1);
        return CellSet.of(extension);
    }

    private static CellSet slopeDomain(RectInt rect, RoofPlan.RidgeAxis axis) {
        CellSet.Builder builder = CellSet.builder();
        builder.add(rect);
        if (axis == RoofPlan.RidgeAxis.X) {
            builder.add(new RectInt(rect.x0(), rect.x1(), rect.z0() - EAVES, rect.z0()));
            builder.add(new RectInt(rect.x0(), rect.x1(), rect.z1(), rect.z1() + EAVES));
        } else {
            builder.add(new RectInt(rect.x0() - EAVES, rect.x0(), rect.z0(), rect.z1()));
            builder.add(new RectInt(rect.x1(), rect.x1() + EAVES, rect.z0(), rect.z1()));
        }
        return builder.build();
    }

    private static boolean adjacent(RectInt rect, List<RoofPlan.Piece> pieces) {
        for (RoofPlan.Piece piece : pieces) {
            if (rect.expand(1).intersects(piece.rect())) {
                return true;
            }
        }
        return false;
    }

    private static void addGableProtrusions(
            RoofPlan.Piece piece, CellSet footprint,
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells,
            Map<RoofPlan.Column, RoofPlan.RoofCell> protrusions) {
        RectInt rect = piece.rect();
        boolean alongX = piece.ridgeAxis() == RoofPlan.RidgeAxis.X;
        int ridgeV = ridgeCoordinate(rect, piece);
        for (int end = 0; end < 2; end++) {
            boolean low = end == 0;
            int fixed = alongX
                    ? (low ? rect.x0() : rect.x1() - 1)
                    : (low ? rect.z0() : rect.z1() - 1);
            int outside = low ? fixed - 1 : fixed + 1;
            int fixedX = alongX ? fixed : ridgeV;
            int fixedZ = alongX ? ridgeV : fixed;
            int x = alongX ? outside : ridgeV;
            int z = alongX ? ridgeV : outside;
            RoofPlan.Column column = new RoofPlan.Column(x, z);
            RoofPlan.RoofCell existing = cells.get(new RoofPlan.Column(fixedX, fixedZ));
            if (!footprint.contains(fixedX, fixedZ) || footprint.contains(x, z)
                    || existing == null || existing.owner() != piece
                    || existing.y() != piece.ridgeY()
                    || protrusions.containsKey(column)) {
                continue;
            }
            Direction outward = alongX
                    ? (low ? Direction.WEST : Direction.EAST)
                    : (low ? Direction.NORTH : Direction.SOUTH);
            protrusions.put(column, new RoofPlan.RoofCell(piece.ridgeY(),
                    RoofPlan.Role.GABLE_PROTRUSION, piece, outward));
        }
    }

    private static int ridgeCoordinate(RectInt rect, RoofPlan.Piece piece) {
        boolean alongX = piece.ridgeAxis() == RoofPlan.RidgeAxis.X;
        int v0 = alongX ? rect.z0() : rect.x0();
        int v1 = alongX ? rect.z1() : rect.x1();
        int best = v0;
        double bestDistance = Double.MAX_VALUE;
        for (int v = v0; v < v1; v++) {
            double distance = Math.abs(v - piece.ridgeLine());
            if (distance < bestDistance - 1e-9) {
                bestDistance = distance;
                best = v;
            }
        }
        return best;
    }

    private static boolean isBoundary(CellSet footprint, int x, int z) {
        for (Direction side : SIDES) {
            if (!footprint.contains(x + side.getStepX(), z + side.getStepZ())) {
                return true;
            }
        }
        return false;
    }

    private static CellSet clean(CellSet raw) {
        RectInt scan = raw.bounds().orElseThrow().expand(EAVES);
        CellSet current = raw;
        for (int pass = 0; pass < 2; pass++) {
            CellSet.Builder filled = CellSet.builder();
            for (int z = scan.z0(); z < scan.z1(); z++) {
                for (int x = scan.x0(); x < scan.x1(); x++) {
                    if (!current.contains(x, z) && neighbours(current, x, z) >= 3) {
                        filled.add(new RectInt(x, x + 1, z, z + 1));
                    }
                }
            }
            current = current.union(filled.build());

            CellSet.Builder removed = CellSet.builder();
            for (CellSet.Cell cell : current) {
                if (neighbours(current, cell.x(), cell.z()) <= 1) {
                    removed.add(new RectInt(cell.x(), cell.x() + 1,
                            cell.z(), cell.z() + 1));
                }
            }
            current = current.difference(removed.build());
        }
        return current;
    }

    private static int neighbours(CellSet cells, int x, int z) {
        int count = 0;
        for (Direction side : SIDES) {
            if (cells.contains(x + side.getStepX(), z + side.getStepZ())) {
                count++;
            }
        }
        return count;
    }

    private static List<RectInt> decompose(CellSet clean, int limit) {
        CellSet remaining = clean;
        List<RectInt> rectangles = new ArrayList<>();
        while (rectangles.size() < limit) {
            RectInt rectangle = maximalRectangle(remaining);
            if (rectangle == null) {
                break;
            }
            rectangles.add(rectangle);
            remaining = remaining.difference(CellSet.of(rectangle));
        }
        return Collections.unmodifiableList(rectangles);
    }

    private static RectInt maximalRectangle(CellSet cells) {
        RectInt bounds = cells.bounds().orElse(null);
        if (bounds == null) {
            return null;
        }
        int width = bounds.width();
        int[] heights = new int[width];
        RectInt best = null;
        int[] stack = new int[width + 1];
        for (int z = bounds.z0(); z < bounds.z1(); z++) {
            for (int i = 0; i < width; i++) {
                int x = bounds.x0() + i;
                heights[i] = cells.contains(x, z) ? heights[i] + 1 : 0;
            }
            int top = 0;
            for (int i = 0; i <= width; i++) {
                int height = i == width ? 0 : heights[i];
                while (top > 0 && heights[stack[top - 1]] > height) {
                    int popped = heights[stack[--top]];
                    int left = top == 0 ? 0 : stack[top - 1] + 1;
                    RectInt candidate = new RectInt(bounds.x0() + left,
                            bounds.x0() + i, z - popped + 1, z + 1);
                    if (better(candidate, best)) {
                        best = candidate;
                    }
                }
                stack[top++] = i;
            }
        }
        return best;
    }

    private static boolean better(RectInt candidate, RectInt best) {
        if (best == null) {
            return true;
        }
        int byArea = Integer.compare(candidate.area(), best.area());
        if (byArea != 0) {
            return byArea > 0;
        }
        int byShort = Integer.compare(shortSide(candidate), shortSide(best));
        if (byShort != 0) {
            return byShort > 0;
        }
        int byLong = Integer.compare(longSide(candidate), longSide(best));
        if (byLong != 0) {
            return byLong > 0;
        }
        if (candidate.x0() != best.x0()) {
            return candidate.x0() < best.x0();
        }
        return candidate.z0() < best.z0();
    }

    private static int shortSide(RectInt rect) {
        return Math.min(rect.width(), rect.height());
    }

    private static int longSide(RectInt rect) {
        return Math.max(rect.width(), rect.height());
    }

    private static RoofPlan.RidgeAxis longAxis(RectInt rect) {
        return rect.width() >= rect.height() ? RoofPlan.RidgeAxis.X : RoofPlan.RidgeAxis.Z;
    }

    static Set<RoofPlan.Column> columns(RectInt rect) {
        return Set.copyOf(CellSet.of(rect).rectangles().stream()
                .flatMap(r -> java.util.stream.IntStream.range(r.z0(), r.z1())
                        .boxed()
                        .flatMap(z -> java.util.stream.IntStream.range(r.x0(), r.x1())
                                .mapToObj(x -> new RoofPlan.Column(x, z))))
                .toList());
    }
}