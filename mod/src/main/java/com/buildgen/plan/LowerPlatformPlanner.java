package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import net.minecraft.core.Direction;

/**
 * Plans the 2F floor ring and the 1F platform under it. One pipeline:
 *
 * <pre>
 * W1 = 1F room projections (wall included)
 * W2 = 2F room projections (wall included) plus the stair room
 * H  = W1 - W2
 * deck = largest door-capable rectangle of H
 * floor = H minus the deck eave and every lower roof footprint
 * eave = expand(deck) - deck - W2, one stair row at the floor height
 * pieces = mergedRectangles(remainder), each judged on its own shape
 * thin L = one wrapped roof: two single-slope strips + a two-slope elbow
 * </pre>
 *
 * <p>This type only computes geometry. Materials and placement stay in
 * {@link HouseBlockPlanner}.</p>
 */
public final class LowerPlatformPlanner {

    private static final int MIN_DECK_DEPTH = 2;

    private LowerPlatformPlanner() {
    }

    /** Geometry consumed by {@link HouseBlockPlanner#twoFloors}. */
    public record PlatformPlan(
            CellSet outdoor,
            CellSet deck,
            CellSet floor,
            Map<RoofPlan.Column, Direction> eaveStairs,
            CellSet railing,
            Map<RoofPlan.Column, Direction> doors,
            RoofPlan lowerRoof) {

        public PlatformPlan {
            eaveStairs = Map.copyOf(eaveStairs);
            doors = Map.copyOf(doors);
        }
    }

    private record Door(RoofPlan.Column wall, Direction facing, int depth) {
    }

    private record RoofGeometry(RoofPlan plan, CellSet footprint) {
    }

    /**
     * A connected roof area shaped as a rectangle minus one corner rectangle:
     * the corner is where the 2F sits, and the remaining two strips wrap around
     * it. {@code armX}/{@code armZ} are the strip widths; thin arms read as one
     * wrapped roof, wider arms are two houses and stay split.
     */
    private record LShape(RectInt bbox, RectInt missing, int armX, int armZ) {
    }

    public static PlatformPlan plan(
            GroundFloorPlan ground, UpperFloorPlan upper, BuildingShell upperShell,
            int upperY, int roofY, long seed) {
        CellSet stairProjection = ground.floor().roomById("stair_room")
                .flatMap(room -> room.envelopeBounds().map(rect -> CellSet.of(rect.expand(1))))
                .orElse(CellSet.of());
        CellSet stairCells = ground.floor().roomById("stair_room")
                .map(RoomPlan::cells)
                .orElse(CellSet.of());

        CellSet w1 = projections(ground.floor().rooms()).union(stairProjection);
        CellSet w2 = projections(upper.rooms().rooms()).union(stairProjection);
        CellSet outdoor = w1.difference(w2);

        CellSet deck = chooseDeck(outdoor, upperShell, stairProjection, stairCells);
        Door door = deck.isEmpty() ? null
                : chooseDoor(deck, upperShell, stairProjection, stairCells, seed);

        CellSet eave = deck.isEmpty() ? CellSet.of() : eaveRing(deck, w2);
        Map<RoofPlan.Column, Direction> eaveStairs = eaveStairs(eave, deck);
        CellSet railing = CellSet.of();
        if (!deck.isEmpty()) {
            railing = railingCells(deck, w2, upperShell);
            if (door != null) {
                railing = railing.difference(doorGap(deck, door));
            }
        }

        // Step 4: the projection is the base floor. Later eave/roof/gable
        // structures replace it at the same height by priority.
        CellSet floor = outdoor;
        CellSet roofArea = outdoor.difference(deck).difference(eave);
        RoofGeometry lower = roof(roofArea, w2, eave, deck, upperY, roofY,
                centerX(outdoor), centerZ(outdoor));
        Map<RoofPlan.Column, Direction> doors = door == null
                ? Map.of()
                : Map.of(door.wall(), door.facing());

        return new PlatformPlan(outdoor, deck, floor, eaveStairs, railing,
                doors, lower.plan());
    }

    private static CellSet projections(List<RoomPlan> rooms) {
        CellSet out = CellSet.of();
        for (RoomPlan room : rooms) {
            if (room.envelopeBounds().isPresent()) {
                out = out.union(CellSet.of(room.envelopeBounds().orElseThrow().expand(1)));
            }
        }
        return out;
    }

    private static CellSet expand(CellSet cells) {
        CellSet out = cells;
        for (CellSet.Cell cell : cells) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    out = out.union(CellSet.of(new RectInt(
                            cell.x() + dx, cell.x() + dx + 1,
                            cell.z() + dz, cell.z() + dz + 1)));
                }
            }
        }
        return out;
    }

    private static CellSet chooseDeck(
            CellSet outdoor, BuildingShell shell, CellSet stairProjection,
            CellSet stairCells) {
        List<CellSet> components = components(outdoor);
        components.sort(Comparator.comparingInt(LowerPlatformPlanner::count).reversed());
        for (CellSet component : components) {
            RectInt bounds = component.bounds().orElseThrow();
            if (bounds.width() < 2 || bounds.height() < 2) {
                continue;
            }
            if (!doorCandidates(component, shell, stairProjection, stairCells).isEmpty()) {
                return component;
            }
        }
        return CellSet.of();
    }

    private static List<CellSet> components(CellSet cells) {
        List<CellSet> out = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (CellSet.Cell start : cells) {
            long startKey = key(start.x(), start.z());
            if (!seen.add(startKey)) {
                continue;
            }
            CellSet component = CellSet.of();
            ArrayDeque<int[]> queue = new ArrayDeque<>();
            queue.add(new int[]{start.x(), start.z()});
            while (!queue.isEmpty()) {
                int[] cell = queue.removeFirst();
                component = component.union(CellSet.of(
                        new RectInt(cell[0], cell[0] + 1, cell[1], cell[1] + 1)));
                for (Direction side : Direction.Plane.HORIZONTAL) {
                    int nx = cell[0] + side.getStepX();
                    int nz = cell[1] + side.getStepZ();
                    if (cells.contains(nx, nz) && seen.add(key(nx, nz))) {
                        queue.addLast(new int[]{nx, nz});
                    }
                }
            }
            out.add(component);
        }
        return out;
    }

    private static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xffffffffL);
    }

    private static int count(CellSet cells) {
        int count = 0;
        for (CellSet.Cell ignored : cells) {
            count++;
        }
        return count;
    }

    private static List<Door> doorCandidates(
            CellSet deck, BuildingShell shell, CellSet stairProjection,
            CellSet stairCells) {
        List<Door> candidates = new ArrayList<>();
        for (Map.Entry<GridPos, WallInfo> entry : shell.walls().entrySet()) {
            GridPos wall = entry.getKey();
            WallInfo info = entry.getValue();
            if (!info.exterior() || info.roomIds().isEmpty()
                    || info.roomIds().contains("stair_room")) {
                continue;
            }
            for (Direction out : Direction.Plane.HORIZONTAL) {
                int deckX = wall.x() + out.getStepX();
                int deckZ = wall.z() + out.getStepZ();
                if (!deck.contains(deckX, deckZ)) {
                    continue;
                }
                int insideX = wall.x() - out.getStepX();
                int insideZ = wall.z() - out.getStepZ();
                if (stairProjection.contains(insideX, insideZ)
                        || stairCells.contains(insideX, insideZ)) {
                    continue;
                }
                int depth = 0;
                int x = deckX;
                int z = deckZ;
                while (deck.contains(x, z)) {
                    depth++;
                    x += out.getStepX();
                    z += out.getStepZ();
                }
                if (depth < MIN_DECK_DEPTH || isCorner(deck, deckX, deckZ)) {
                    continue;
                }
                candidates.add(new Door(new RoofPlan.Column(wall.x(), wall.z()), out, depth));
            }
        }
        return candidates;
    }

    private static Door chooseDoor(
            CellSet deck, BuildingShell shell, CellSet stairProjection,
            CellSet stairCells, long seed) {
        List<Door> candidates = doorCandidates(deck, shell, stairProjection, stairCells);
        if (candidates.isEmpty()) {
            return null;
        }
        candidates.sort(Comparator
                .comparingInt((Door door) -> door.wall().x())
                .thenComparingInt(door -> door.wall().z())
                .thenComparing(Door::facing));
        RectInt bounds = deck.bounds().orElseThrow();
        long doorSeed = SeedResolver.derive(seed,
                "lowerPlatform.door." + bounds.x0() + "." + bounds.z0());
        return candidates.get(new StableRandom(doorSeed).nextInt(candidates.size()));
    }

    private static CellSet eaveRing(CellSet deck, CellSet w2) {
        CellSet out = CellSet.of();
        for (CellSet.Cell cell : deck) {
            for (Direction side : Direction.Plane.HORIZONTAL) {
                int nx = cell.x() + side.getStepX();
                int nz = cell.z() + side.getStepZ();
                if (!deck.contains(nx, nz) && !w2.contains(nx, nz)) {
                    out = out.union(CellSet.of(new RectInt(nx, nx + 1, nz, nz + 1)));
                }
            }
        }
        return out;
    }

    private static Map<RoofPlan.Column, Direction> eaveStairs(CellSet eave, CellSet deck) {
        Map<RoofPlan.Column, Direction> out = new TreeMap<>();
        for (CellSet.Cell cell : eave) {
            for (Direction side : Direction.Plane.HORIZONTAL) {
                if (deck.contains(cell.x() + side.getStepX(), cell.z() + side.getStepZ())) {
                    out.put(new RoofPlan.Column(cell.x(), cell.z()), side);
                    break;
                }
            }
        }
        return out;
    }

    private static CellSet railingCells(
            CellSet deck, CellSet w2, BuildingShell shell) {
        CellSet out = CellSet.of();
        for (CellSet.Cell cell : deck) {
            int x = cell.x();
            int z = cell.z();
            boolean openSide = false;
            for (Direction outDir : Direction.Plane.HORIZONTAL) {
                int nx = x + outDir.getStepX();
                int nz = z + outDir.getStepZ();
                if (!deck.contains(nx, nz)
                        && !w2.contains(nx, nz)
                        && !shell.wallCells().contains(nx, nz)) {
                    openSide = true;
                    break;
                }
            }
            if (openSide) {
                out = out.union(CellSet.of(new RectInt(x, x + 1, z, z + 1)));
            }
        }
        return out;
    }

    private static boolean isCorner(CellSet deck, int x, int z) {
        int outside = 0;
        for (Direction side : Direction.Plane.HORIZONTAL) {
            if (!deck.contains(x + side.getStepX(), z + side.getStepZ())) {
                outside++;
            }
        }
        return outside >= 2;
    }

    private static CellSet doorGap(CellSet deck, Door door) {
        int x = door.wall().x() + door.facing().getStepX();
        int z = door.wall().z() + door.facing().getStepZ();
        Direction side = door.facing().getClockWise();
        CellSet gap = CellSet.of(new RectInt(x, x + 1, z, z + 1));
        for (int offset : new int[]{-1, 1}) {
            int gx = x + side.getStepX() * offset;
            int gz = z + side.getStepZ() * offset;
            if (deck.contains(gx, gz)) {
                gap = gap.union(CellSet.of(new RectInt(gx, gx + 1, gz, gz + 1)));
            }
        }
        return gap;
    }

    private static int centerX(CellSet cells) {
        return cells.bounds().map(rect -> (rect.x0() + rect.x1()) / 2).orElse(0);
    }

    private static int centerZ(CellSet cells) {
        return cells.bounds().map(rect -> (rect.z0() + rect.z1()) / 2).orElse(0);
    }

    private static CellSet cellsOf(Iterable<RoofPlan.Column> columns) {
        CellSet out = CellSet.of();
        for (RoofPlan.Column column : columns) {
            out = out.union(CellSet.of(new RectInt(
                    column.x(), column.x() + 1, column.z(), column.z() + 1)));
        }
        return out;
    }

    /**
     * One roof piece per merged rectangle, each with exactly one model:
     *
     * <pre>
     * rect   = mergedRectangles(remainder): full-wall-edge first, then area desc
     * shape  = rect - upperWalls - reservedEave (no ring added, nothing inset)
     * narrow = span 2 or less: one band rising from the wall side, no end fills
     * shed   = one slope down from the piece's only long full-wall edge
     * gable  = ridge along the long axis, the two end planes filled as triangles
     * </pre>
     *
     * <p>Roof cells use putIfAbsent: the first piece owns a column, a later
     * piece never raises or replaces it.</p>
     */
    private static RoofGeometry roof(
            CellSet remainder, CellSet upperWalls, CellSet reservedEave,
            CellSet deck, int baseY, int roofY, int centerX, int centerZ) {
        CellSet blocked = deck.union(reservedEave);
        int maxY = Math.max(baseY, roofY - 1);
        TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells = new TreeMap<>();
        TreeMap<RoofPlan.Column, Integer> gableTops = new TreeMap<>();
        TreeMap<RoofPlan.Column, Integer> gableBottoms = new TreeMap<>();
        Set<RoofPlan.Column> eaveCols = new TreeSet<>();
        Set<RoofPlan.Column> capCols = new TreeSet<>();
        CellSet footprint = CellSet.of();
        Map<RoofPlan.Column, RoofPlan.RoofCell> underRoofs = new TreeMap<>();
        // A thin L cannot be two rectangles without a step at the elbow: the
        // two strips are one continuous roof that wraps the 2F corner. Wider Ls
        // stay split because each arm is a roof of its own.
        List<LShape> wrapped = new ArrayList<>();
        Set<RoofPlan.Column> wrappedCols = new HashSet<>();
        CellSet rectArea = remainder;
        for (CellSet component : components(remainder)) {
            LShape shape = thinL(component);
            if (shape != null) {
                wrapped.add(shape);
                rectArea = rectArea.difference(component);
            }
        }
        List<RectInt> rectangles = rectArea.isEmpty()
                ? new ArrayList<>()
                : new ArrayList<>(RoofGenerator.mergedRectangles(rectArea, true));
        rectangles.sort(Comparator.<RectInt>comparingInt(
                        rect -> fullWallEdge(rect, upperWalls) != null ? 1 : 0)
                .thenComparing(Comparator.comparingInt(RectInt::area).reversed()));
        List<RectInt> bodies = new ArrayList<>();
        List<RectInt> slivers = new ArrayList<>();
        for (RectInt rect : rectangles) {
            if (rect.width() <= 2 || rect.height() <= 2) {
                slivers.add(rect);
            } else {
                bodies.add(rect);
            }
        }
        for (RectInt rect : bodies) {
            // The body is the 1F wall footprint itself: no ring is added and
            // nothing is inset. The eave is a later pass on the outside.
            CellSet shapeCells = CellSet.of(rect)
                    .difference(upperWalls)
                    .difference(blocked);
            if (shapeCells.isEmpty()) {
                continue;
            }
            footprint = footprint.union(shapeCells);
            RectInt shape = shapeCells.bounds().orElseThrow();
            Direction fullWall = leanToWall(shape, upperWalls);
            // A gable/shed body starts one row above the wall line, because the
            // eave stair below it is added by the outside pass.
            int pieceBase = baseY + 1;
            if (fullWall != null) {
                shed(shapeCells, shape, fullWall, pieceBase, maxY,
                        cells, gableTops, gableBottoms, eaveCols, capCols);
            } else {
                gable(shapeCells, shape, pieceBase, maxY,
                        cells, gableTops, gableBottoms, eaveCols, capCols);
            }
        }
        // A sliver touching the body is not a roof of its own: it is the
        // eave overhang of the neighbour, so it continues the neighbour plane
        // as a one-row-per-cell stair cascade.
        CellSet overhang = CellSet.of();
        List<RectInt> isolated = new ArrayList<>();
        for (RectInt rect : slivers) {
            CellSet cellsOfSliver = CellSet.of(rect)
                    .difference(upperWalls)
                    .difference(blocked);
            if (cellsOfSliver.isEmpty()) {
                continue;
            }
            if (touches(cellsOfSliver, footprint)) {
                overhang = overhang.union(cellsOfSliver);
            } else {
                isolated.add(rect);
            }
        }
        overhangCascade(footprint, overhang, baseY, cells, eaveCols);
        for (RectInt rect : isolated) {
            CellSet shapeCells = CellSet.of(rect)
                    .difference(upperWalls)
                    .difference(blocked);
            if (shapeCells.isEmpty()) {
                continue;
            }
            footprint = footprint.union(shapeCells);
            RectInt shape = shapeCells.bounds().orElseThrow();
            Direction nearestWall = bestWallEdge(shape, upperWalls);
            // A small isolated piece starts on the eave row, not one row under
            // it: the outer eave pass adds the next step down from its surface.
            narrow(shapeCells, shape, nearestWall, centerX, centerZ, baseY, maxY,
                    cells, eaveCols, capCols);
        }
        for (LShape shape : wrapped) {
            CellSet component = CellSet.of(shape.bbox())
                    .difference(CellSet.of(shape.missing()));
            footprint = footprint.union(component);
            wrappedL(component, shape, baseY, maxY, cells, capCols, wrappedCols);
        }
        // Merged protrusions are part of the roof skin too: their free edges
        // need the same eave as a body, otherwise the overhang ends flush.
        CellSet eaveSources = footprint.union(overhang);
        addOutsideEaves(eaveSources, upperWalls, blocked, baseY,
                cells, underRoofs, eaveCols, wrappedCols);
        addCornerEaves(eaveSources, upperWalls, blocked, cells, eaveCols);
        List<RoofPlan.GableFill> fills = new ArrayList<>();
        for (Map.Entry<RoofPlan.Column, Integer> entry : gableTops.entrySet()) {
            // The gable wall plane starts at the floor row, not at the body row.
            int bottom = Math.min(baseY,
                    gableBottoms.getOrDefault(entry.getKey(), baseY));
            int to = Math.min(entry.getValue(), maxY - 1);
            if (to >= bottom) {
                fills.add(new RoofPlan.GableFill(entry.getKey(), bottom, to));
            }
        }
        RoofPlan plan = new RoofPlan(footprint, baseY - 1, List.of(), cells, underRoofs,
                cellsOf(eaveCols), cellsOf(capCols), fills, List.of());
        return new RoofGeometry(plan, footprint);
    }

    /**
     * Narrow piece: one band rising by one per cell away from the piece's wall
     * (or away from its centre when no wall borders it), capped at maxY. The
     * far end is a RIDGE cell and the near end an EAVE cell, so the band needs
     * no side triangles.
     */
    private static void narrow(
            CellSet shapeCells, RectInt shape, Direction wall, int centerX, int centerZ,
            int baseY, int maxY, TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells,
            Set<RoofPlan.Column> eaves, Set<RoofPlan.Column> caps) {
        Direction facing = wall;
        if (facing == null) {
            int dx = centerX - (shape.x0() + shape.x1()) / 2;
            int dz = centerZ - (shape.z0() + shape.z1()) / 2;
            facing = Math.abs(dx) >= Math.abs(dz)
                    ? (dx > 0 ? Direction.EAST : Direction.WEST)
                    : (dz > 0 ? Direction.SOUTH : Direction.NORTH);
        }
        boolean alongZ = facing == Direction.NORTH || facing == Direction.SOUTH;
        int depth = alongZ ? shape.height() : shape.width();
        for (CellSet.Cell cell : shapeCells) {
            int fromLow = fromLow(facing, shape, cell.x(), cell.z());
            int raw = baseY + fromLow;
            boolean cap = raw > maxY;
            int y = cap ? maxY : raw;
            RoofPlan.Role role = cap ? RoofPlan.Role.FLAT_COVER
                    : fromLow == 0 ? RoofPlan.Role.EAVE
                    : (depth > 1 && fromLow == depth - 1 ? RoofPlan.Role.RIDGE
                            : RoofPlan.Role.SLOPE);
            RoofPlan.Column column = new RoofPlan.Column(cell.x(), cell.z());
            if (role == RoofPlan.Role.EAVE) {
                eaves.add(column);
            }
            if (cap) {
                caps.add(column);
            }
            cells.putIfAbsent(column, new RoofPlan.RoofCell(y, role, null,
                    role != RoofPlan.Role.RIDGE && !cap ? facing : null));
        }
    }

    private static Direction bestWallEdge(RectInt rect, CellSet upperWalls) {
        Direction best = null;
        int bestCount = 0;
        for (Direction side : Direction.Plane.HORIZONTAL) {
            int count = 0;
            for (int x = rect.x0(); x < rect.x1(); x++) {
                for (int z = rect.z0(); z < rect.z1(); z++) {
                    if (isEdge(rect, side, x, z)
                            && upperWalls.contains(x + side.getStepX(), z + side.getStepZ())) {
                        count++;
                    }
                }
            }
            if (count > bestCount) {
                best = side;
                bestCount = count;
            }
        }
        return best;
    }

    private static Direction fullWallEdge(RectInt rect, CellSet upperWalls) {
        Direction best = null;
        int bestLength = 0;
        for (Direction side : Direction.Plane.HORIZONTAL) {
            int length = 0;
            boolean full = true;
            for (int x = rect.x0(); x < rect.x1(); x++) {
                for (int z = rect.z0(); z < rect.z1(); z++) {
                    if (!isEdge(rect, side, x, z)) {
                        continue;
                    }
                    length++;
                    if (!upperWalls.contains(x + side.getStepX(), z + side.getStepZ())) {
                        full = false;
                    }
                }
            }
            if (full && length > bestLength) {
                best = side;
                bestLength = length;
            }
        }
        return best;
    }

    /**
     * The only wall a piece may lean on: exactly one full wall edge, and that
     * edge must be the piece's long side. A piece walled at a short end, or
     * walled on two sides, cannot be a lean-to; it gets a gable so both ends
     * stay readable instead of turning into a wedge.
     */
    private static Direction leanToWall(RectInt rect, CellSet upperWalls) {
        Direction lean = null;
        int fullEdges = 0;
        int longest = Math.max(rect.width(), rect.height());
        int leanLength = -1;
        for (Direction side : Direction.Plane.HORIZONTAL) {
            int length = 0;
            boolean full = true;
            for (int x = rect.x0(); x < rect.x1(); x++) {
                for (int z = rect.z0(); z < rect.z1(); z++) {
                    if (!isEdge(rect, side, x, z)) {
                        continue;
                    }
                    length++;
                    if (!upperWalls.contains(x + side.getStepX(), z + side.getStepZ())) {
                        full = false;
                    }
                }
            }
            if (!full || length == 0) {
                continue;
            }
            fullEdges++;
            if (length == longest && length > leanLength) {
                lean = side;
                leanLength = length;
            }
        }
        return fullEdges == 1 ? lean : null;
    }

    private static boolean isEdge(RectInt rect, Direction side, int x, int z) {
        return switch (side) {
            case NORTH -> z == rect.z0();
            case SOUTH -> z == rect.z1() - 1;
            case WEST -> x == rect.x0();
            case EAST -> x == rect.x1() - 1;
            default -> false;
        };
    }

    /**
     * Shed: one slope down from the piece's full wall edge, capped at maxY.
     * Both side edges get fills up to one below the local surface, so an end
     * wall sees a filled triangle; a piece two cells across puts a single
     * outside column so the triangle still closes.
     */
    private static void shed(
            CellSet shapeCells, RectInt shape, Direction wall, int baseY, int maxY,
            TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells,
            TreeMap<RoofPlan.Column, Integer> gableTops,
            TreeMap<RoofPlan.Column, Integer> gableBottoms,
            Set<RoofPlan.Column> eaves, Set<RoofPlan.Column> caps) {
        boolean alongZ = wall == Direction.NORTH || wall == Direction.SOUTH;
        int depth = alongZ ? shape.height() : shape.width();
        for (CellSet.Cell cell : shapeCells) {
            int fromLow = fromLow(wall, shape, cell.x(), cell.z());
            int raw = baseY + fromLow;
            boolean cap = raw > maxY;
            int y = cap ? maxY : raw;
            RoofPlan.Role role = cap ? RoofPlan.Role.FLAT_COVER
                    : (fromLow == depth - 1 ? RoofPlan.Role.RIDGE : RoofPlan.Role.SLOPE);
            RoofPlan.Column column = new RoofPlan.Column(cell.x(), cell.z());
            if (role == RoofPlan.Role.EAVE) {
                eaves.add(column);
            }
            if (cap) {
                caps.add(column);
            }
            cells.putIfAbsent(column, new RoofPlan.RoofCell(y, role, null,
                    role != RoofPlan.Role.RIDGE && !cap ? wall : null));
        }
        // The shed's side walls stand on the piece's own edge rows: the body is
        // the wall footprint, so an inset side plane reads as a wall recessed
        // one cell behind the roof it carries.
        int side0 = alongZ ? shape.x0() : shape.z0();
        int side1 = alongZ ? shape.x1() - 1 : shape.z1() - 1;
        for (int side : new int[]{side0, side1}) {
            int low = alongZ ? shape.x0() : shape.z0();
            int high = alongZ ? shape.x1() : shape.z1();
            if (side < low || side >= high) {
                continue;
            }
            int w0 = alongZ ? shape.z0() : shape.x0();
            int w1 = alongZ ? shape.z1() : shape.x1();
            for (int w = w0; w < w1; w++) {
                int x = alongZ ? side : w;
                int z = alongZ ? w : side;
                RoofPlan.Column column = new RoofPlan.Column(x, z);
                RoofPlan.RoofCell surface = cells.get(column);
                if (surface != null && surface.y() > baseY) {
                    putGableTop(gableTops, gableBottoms, column,
                            Math.min(surface.y() - 1, maxY - 1), baseY);
                } else if ((alongZ ? shape.width() : shape.height()) <= 2) {
                    int outer = alongZ ? (x <= shape.x0() ? x - 1 : x + 1)
                            : (z <= shape.z0() ? z - 1 : z + 1);
                    int ox = alongZ ? outer : x;
                    int oz = alongZ ? z : outer;
                    putGableTop(gableTops, gableBottoms,
                            new RoofPlan.Column(ox, oz), maxY - 1, baseY);
                }
            }
        }
    }

    /**
     * Gable: one ridge along the long axis, two slopes. Both end planes are
     * filled as triangles up to one below the surface; a piece whose planes
     * coincide gets one plane only.
     */
    private static void gable(
            CellSet shapeCells, RectInt shape, int baseY, int maxY,
            TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells,
            TreeMap<RoofPlan.Column, Integer> gableTops,
            TreeMap<RoofPlan.Column, Integer> gableBottoms,
            Set<RoofPlan.Column> eaves, Set<RoofPlan.Column> caps) {
        boolean alongX = shape.width() >= shape.height();
        int v0 = alongX ? shape.z0() : shape.x0();
        int span = alongX ? shape.height() : shape.width();
        double ridgeLine = v0 + (span - 1) / 2.0;
        double halfSpan = (span - 1) / 2.0;
        for (CellSet.Cell cell : shapeCells) {
            int v = alongX ? cell.z() : cell.x();
            int rise = Math.max(0, (int) Math.floor(halfSpan - Math.abs(v - ridgeLine)));
            int raw = baseY + rise;
            boolean cap = raw > maxY;
            int y = cap ? maxY : raw;
            Direction facing = alongX
                    ? (v < ridgeLine ? Direction.SOUTH : Direction.NORTH)
                    : (v < ridgeLine ? Direction.EAST : Direction.WEST);
            RoofPlan.Role role = cap ? RoofPlan.Role.FLAT_COVER
                    : Math.abs(v - ridgeLine) < 0.5 ? RoofPlan.Role.RIDGE
                    : RoofPlan.Role.SLOPE;
            RoofPlan.Column column = new RoofPlan.Column(cell.x(), cell.z());
            if (role == RoofPlan.Role.EAVE) {
                eaves.add(column);
            }
            if (cap) {
                caps.add(column);
            }
            cells.putIfAbsent(column, new RoofPlan.RoofCell(y, role, null,
                    role != RoofPlan.Role.RIDGE && !cap ? facing : null));
        }
        int low = alongX ? shape.x0() : shape.z0();
        int high = alongX ? shape.x1() : shape.z1();
        // The gable planes stand on the body's own end rows. The body is the
        // wall footprint, so an inset plane reads as a roof pulled one cell
        // inward and leaves a second, floating eave row under the end wall.
        int[] planes = high - 1 <= low ? new int[]{low} : new int[]{low, high - 1};
        for (int plane : planes) {
            addGablePlane(plane, shapeCells, shape, alongX, baseY, maxY, ridgeLine, halfSpan,
                    gableTops, gableBottoms);
        }
    }

    private static void addGablePlane(
            int plane, CellSet shapeCells, RectInt shape, boolean alongX,
            int baseY, int maxY, double ridgeLine, double halfSpan,
            TreeMap<RoofPlan.Column, Integer> gableTops,
            TreeMap<RoofPlan.Column, Integer> gableBottoms) {
        int v0 = alongX ? shape.z0() : shape.x0();
        int v1 = alongX ? shape.z1() : shape.x1();
        int inner0 = v0 + 1;
        int inner1 = v1 - 1;
        int sweepEnd = inner0 == inner1 ? inner1 + 1 : inner1;
        for (int p = inner0; p < sweepEnd; p++) {
            int x = alongX ? plane : p;
            int z = alongX ? p : plane;
            int rise = Math.max(0, (int) Math.floor(halfSpan - Math.abs(p - ridgeLine)));
            if (rise == 0 || !shapeCells.contains(x, z)) {
                continue;
            }
            int top = Math.min(Math.min(baseY + rise, maxY) - 1, maxY - 1);
            if (top >= baseY) {
                putGableTop(gableTops, gableBottoms,
                        new RoofPlan.Column(x, z), top, baseY);
            }
        }
    }

    private static void putGableTop(
            TreeMap<RoofPlan.Column, Integer> tops,
            TreeMap<RoofPlan.Column, Integer> bottoms,
            RoofPlan.Column column, int top, int bottom) {
        tops.merge(column, top, Math::max);
        bottoms.merge(column, bottom, Math::min);
    }

    private static boolean touches(CellSet cells, CellSet footprint) {
        for (CellSet.Cell cell : cells) {
            for (Direction side : Direction.Plane.HORIZONTAL) {
                if (footprint.contains(cell.x() + side.getStepX(),
                        cell.z() + side.getStepZ())) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * A thin protrusion beyond the body is the eave overhang: every merged cell
     * drops exactly one row below the body and stays there, one stair facing
     * back at the roof. Stepping down once per cell produced a staircase roof
     * that no longer read as an eave.
     */
    private static void overhangCascade(
            CellSet footprint, CellSet overhang, int eaveY,
            TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells,
            Set<RoofPlan.Column> eaveCols) {
        Map<RoofPlan.Column, Integer> dist = new HashMap<>();
        Map<RoofPlan.Column, Direction> facing = new HashMap<>();
        Map<RoofPlan.Column, Integer> height = new HashMap<>();
        Deque<RoofPlan.Column> queue = new ArrayDeque<>();
        for (CellSet.Cell cell : overhang) {
            RoofPlan.Column column = new RoofPlan.Column(cell.x(), cell.z());
            Direction inward = null;
            for (Direction side : Direction.Plane.HORIZONTAL) {
                if (footprint.contains(cell.x() + side.getStepX(), cell.z() + side.getStepZ())) {
                    inward = side;
                    break;
                }
            }
            if (inward == null) {
                continue;
            }
            RoofPlan.RoofCell body = cells.get(new RoofPlan.Column(
                    cell.x() + inward.getStepX(), cell.z() + inward.getStepZ()));
            boolean downslope = body != null && body.facing() != null
                    && inward == body.facing().getOpposite();
            dist.put(column, 1);
            facing.put(column, body == null || body.facing() == null
                    ? inward
                    : (downslope ? inward : body.facing()));
            // A cell that continues the slope drops one row; a cell that grows
            // sideways along a rake keeps the row of the edge it grows from.
            // Same height for every overhang cell made a fragment roof lie flat
            // above the slope it belongs to.
            height.put(column, body == null ? eaveY
                    : Math.max(eaveY - 1, body.y() - (downslope ? 1 : 0)));
            queue.add(column);
        }
        while (!queue.isEmpty()) {
            RoofPlan.Column column = queue.removeFirst();
            int d = dist.get(column);
            for (Direction side : Direction.Plane.HORIZONTAL) {
                RoofPlan.Column next = new RoofPlan.Column(
                        column.x() + side.getStepX(), column.z() + side.getStepZ());
                if (!overhang.contains(next.x(), next.z()) || dist.containsKey(next)) {
                    continue;
                }
                dist.put(next, d + 1);
                Direction up = facing.get(column);
                boolean nextDownslope = up != null && side == up.getOpposite();
                facing.put(next, up == null ? side.getOpposite() : up);
                height.put(next, Math.max(eaveY - 1,
                        height.get(column) - (nextDownslope ? 1 : 0)));
                queue.addLast(next);
            }
        }
        for (RoofPlan.Column column : dist.keySet()) {
            cells.putIfAbsent(column, new RoofPlan.RoofCell(
                    height.get(column), RoofPlan.Role.EAVE, null, facing.get(column)));
            eaveCols.add(column);
        }
    }

    /**
     * Adds the eave ring after the roof bodies exist: every free side of the
     * body footprint gets one stair one row below the body, facing inward.
     *
     * <p>An eave may sit over another roof. The column keeps both layers: the
     * higher one in {@code cells}, the lower one in {@code underRoofs}. The
     * eave never replaces a roof cell at the same row.</p>
     */
    private static void addOutsideEaves(
            CellSet sources, CellSet upperWalls, CellSet blocked, int eaveY,
            TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells,
            Map<RoofPlan.Column, RoofPlan.RoofCell> underRoofs,
            Set<RoofPlan.Column> eaveCols, Set<RoofPlan.Column> dropAllSides) {
        for (CellSet.Cell cell : sources) {
            RoofPlan.RoofCell surface = cells.get(
                    new RoofPlan.Column(cell.x(), cell.z()));
            for (Direction side : Direction.Plane.HORIZONTAL) {
                int nx = cell.x() + side.getStepX();
                int nz = cell.z() + side.getStepZ();
                if (sources.contains(nx, nz) || upperWalls.contains(nx, nz)
                        || blocked.contains(nx, nz)) {
                    continue;
                }
                RoofPlan.Column column = new RoofPlan.Column(nx, nz);
                // A free low edge gets the next step down; a free rake edge
                // (a gable end) gets one row at the surface height so the roof
                // protrudes one cell along the slope instead of hanging below it.
                boolean downslope = surface != null && surface.facing() != null
                        && side == surface.facing().getOpposite();
                if (dropAllSides.contains(new RoofPlan.Column(cell.x(), cell.z()))) {
                    // A wrapped L is one continuous run: every free side of it
                    // takes the next step down, including the sides that would
                    // otherwise run level along a rake.
                    downslope = true;
                }
                int y = surface == null ? eaveY
                        : surface.y() - (downslope ? 1 : 0);
                Direction facing = downslope || surface == null || surface.facing() == null
                        ? side.getOpposite()
                        : surface.facing();
                if (cells.containsKey(column)) {
                    RoofPlan.RoofCell existing = cells.get(column);
                    if (existing.y() == y) {
                        continue;
                    }
                    eaveCols.add(column);
                    RoofPlan.RoofCell eaveCell = new RoofPlan.RoofCell(
                            y, RoofPlan.Role.EAVE, null, facing);
                    if (existing.y() > y) {
                        underRoofs.putIfAbsent(column, eaveCell);
                    } else {
                        underRoofs.putIfAbsent(column, existing);
                        cells.put(column, eaveCell);
                    }
                    continue;
                }
                eaveCols.add(column);
                cells.put(column, new RoofPlan.RoofCell(
                        y, RoofPlan.Role.EAVE, null, facing));
            }
        }
    }

    private static int fromLow(Direction facing, RectInt shape, int x, int z) {
        return switch (facing) {
            case NORTH -> shape.z1() - 1 - z;
            case SOUTH -> z - shape.z0();
            case WEST -> shape.x1() - 1 - x;
            default -> x - shape.x0();
        };
    }

    /**
     * One roof over a thin L: each strip is a single slope rising toward the 2F
     * wall it leans on, and the elbow of the two strips takes the lower of the
     * two planes so the elbow is a continuous two-sided slope instead of the
     * step two separate pieces leave at the seam.
     */
    private static void wrappedL(
            CellSet component, LShape shape, int baseY, int maxY,
            TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells,
            Set<RoofPlan.Column> capCols, Set<RoofPlan.Column> wrappedCols) {
        RectInt bbox = shape.bbox();
        RectInt missing = shape.missing();
        boolean missingWest = missing.x0() == bbox.x0();
        boolean missingNorth = missing.z0() == bbox.z0();
        Direction wallX = missingWest ? Direction.WEST : Direction.EAST;
        Direction wallZ = missingNorth ? Direction.NORTH : Direction.SOUTH;
        // The arm that loses its wall row to the 2F room reads one step lower
        // than the arm that keeps it: the two wall rows sit at
        // pieceBase + (armWidth - 2), and each arm descends from there.
        int wallRowX = baseY + 1 + (shape.armX() - 2);
        int wallRowZ = baseY + 1 + (shape.armZ() - 2);
        for (CellSet.Cell cell : component) {
            int distX = missingWest
                    ? cell.x() - missing.x1() + 1
                    : missing.x0() - cell.x();
            int distZ = missingNorth
                    ? cell.z() - missing.z1() + 1
                    : missing.z0() - cell.z();
            boolean inX = cell.x() < missing.x0() || cell.x() >= missing.x1();
            boolean inZ = cell.z() < missing.z0() || cell.z() >= missing.z1();
            int rawX = inX ? wallRowX - (Math.max(1, distX) - 1) : Integer.MAX_VALUE;
            int rawZ = inZ ? wallRowZ - (Math.max(1, distZ) - 1) : Integer.MAX_VALUE;
            int raw = Math.min(rawX, rawZ);
            boolean cap = raw > maxY;
            int y = cap ? maxY : raw;
            RoofPlan.Column column = new RoofPlan.Column(cell.x(), cell.z());
            if (cap) {
                capCols.add(column);
            }
            // The stair faces the wall of the plane that wins this cell.
            Direction facing = rawX <= rawZ ? wallX : wallZ;
            cells.putIfAbsent(column, new RoofPlan.RoofCell(y,
                    cap ? RoofPlan.Role.FLAT_COVER : RoofPlan.Role.SLOPE,
                    null, cap ? null : facing));
            wrappedCols.add(column);
        }
    }

    private static LShape thinL(CellSet component) {
        RectInt bbox = component.bounds().orElseThrow();
        int width = bbox.width();
        int height = bbox.height();
        if (component.size() >= width * height || width < 2 || height < 2) {
            return null;
        }
        for (int west = 0; west < 2; west++) {
            for (int north = 0; north < 2; north++) {
                for (int cw = 1; cw < width; cw++) {
                    for (int ch = 1; ch < height; ch++) {
                        int x0 = west == 0 ? bbox.x0() : bbox.x1() - cw;
                        int z0 = north == 0 ? bbox.z0() : bbox.z1() - ch;
                        RectInt missing = new RectInt(x0, x0 + cw, z0, z0 + ch);
                        CellSet rest = CellSet.of(bbox).difference(CellSet.of(missing));
                        if (!rest.equals(component)) {
                            continue;
                        }
                        int armX = width - cw;
                        int armZ = height - ch;
                        if (armX <= 2 && armZ <= 2) {
                            return new LShape(bbox, missing, armX, armZ);
                        }
                    }
                }
            }
        }
        return null;
    }

    /**
     * The four eave corners. Two eave rows that meet at a free corner leave the
     * diagonal cell empty; a gable or a merged roof reads as cut off there, so
     * the corner takes the lower of the two rows and that row's facing.
     */
    private static void addCornerEaves(
            CellSet sources, CellSet upperWalls, CellSet blocked,
            TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells,
            Set<RoofPlan.Column> eaveCols) {
        Map<RoofPlan.Column, RoofPlan.RoofCell> eaves = new HashMap<>();
        for (RoofPlan.Column column : eaveCols) {
            eaves.put(column, cells.get(column));
        }
        List<Direction> sides = List.of(Direction.NORTH, Direction.EAST,
                Direction.SOUTH, Direction.WEST);
        for (CellSet.Cell cell : sources) {
            for (int i = 0; i < sides.size(); i++) {
                Direction a = sides.get(i);
                Direction b = sides.get((i + 1) % sides.size());
                RoofPlan.RoofCell first = eaves.get(new RoofPlan.Column(
                        cell.x() + a.getStepX(), cell.z() + a.getStepZ()));
                RoofPlan.RoofCell second = eaves.get(new RoofPlan.Column(
                        cell.x() + b.getStepX(), cell.z() + b.getStepZ()));
                if (first == null || second == null) {
                    continue;
                }
                int x = cell.x() + a.getStepX() + b.getStepX();
                int z = cell.z() + a.getStepZ() + b.getStepZ();
                if (sources.contains(x, z) || upperWalls.contains(x, z)
                        || blocked.contains(x, z)) {
                    continue;
                }
                RoofPlan.Column corner = new RoofPlan.Column(x, z);
                if (cells.containsKey(corner)) {
                    continue;
                }
                RoofPlan.RoofCell lower = first.y() <= second.y() ? first : second;
                cells.put(corner, new RoofPlan.RoofCell(
                        lower.y(), RoofPlan.Role.EAVE, null, lower.facing()));
                eaveCols.add(corner);
            }
        }
    }

}
