package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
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
 * remainder = local expand(rect) - W2, then shed / gable / narrow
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
        RoofGeometry lower = roof(roofArea, w2, eave, upperY, roofY,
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

    private static RoofGeometry roof(
            CellSet remainder, CellSet upperWalls, CellSet reservedEave,
            int baseY, int roofY, int centerX, int centerZ) {
        int maxY = Math.max(baseY, roofY - 1);
        TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells = new TreeMap<>();
        TreeMap<RoofPlan.Column, Integer> gableTops = new TreeMap<>();
        TreeMap<RoofPlan.Column, Integer> gableBottoms = new TreeMap<>();
        Set<RoofPlan.Column> eaveCols = new TreeSet<>();
        Set<RoofPlan.Column> capCols = new TreeSet<>();
        CellSet footprint = CellSet.of();
        List<RectInt> rectangles = new ArrayList<>(
                RoofGenerator.mergedRectangles(remainder, true));
        rectangles.sort(Comparator
                .comparingInt((RectInt rect) -> fullWallEdge(rect, upperWalls) != null ? 1 : 0)
                .thenComparing(Comparator.comparingInt(RectInt::area).reversed()));
        for (RectInt rect : rectangles) {
            CellSet expanded = expand(CellSet.of(rect))
                    .difference(upperWalls).difference(reservedEave);
            if (expanded.isEmpty()) {
                continue;
            }
            footprint = footprint.union(expanded);
            RectInt shape = expanded.bounds().orElseThrow();
            Direction fullWall = fullWallEdge(rect, upperWalls);
            if (fullWall == null) {
                fullWall = fullWallEdge(shape, upperWalls);
            }
            Direction nearestWall = fullWall != null ? fullWall : bestWallEdge(shape, upperWalls);
            boolean narrowRoof = rect.width() <= 2 || rect.height() <= 2
                    || shape.width() <= 2 || shape.height() <= 2;
            int pieceBase = narrowRoof ? baseY - 1 : baseY;
            if (narrowRoof) {
                narrow(expanded, shape, nearestWall, centerX, centerZ,
                        pieceBase, maxY, cells, eaveCols, capCols);
            } else if (fullWall != null) {
                shed(expanded, shape, fullWall, pieceBase, maxY,
                        cells, gableTops, gableBottoms, eaveCols, capCols);
            } else {
                gable(expanded, shape, pieceBase, maxY,
                        cells, gableTops, gableBottoms, eaveCols, capCols);
            }
        }
        List<RoofPlan.GableFill> fills = new ArrayList<>();
        for (Map.Entry<RoofPlan.Column, Integer> entry : gableTops.entrySet()) {
            if (entry.getKey() == null) {
                continue;
            }
            int bottom = gableBottoms.getOrDefault(entry.getKey(), baseY);
            int to = Math.min(entry.getValue(), maxY - 1);
            if (to >= bottom) {
                fills.add(new RoofPlan.GableFill(entry.getKey(), bottom, to, false));
            }
        }
        RoofPlan plan = new RoofPlan(footprint, baseY - 1, List.of(), cells, Map.of(),
                cellsOf(eaveCols), cellsOf(capCols), CellSet.of(), fills, List.of());
        return new RoofGeometry(plan, footprint);
    }

    private static void narrow(
            CellSet shapeCells, RectInt shape, Direction wall, int centerX, int centerZ,
            int baseY, int maxY,
            TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells,
            Set<RoofPlan.Column> eaves, Set<RoofPlan.Column> caps) {
        Direction facing = wall;
        if (facing == null) {
            int cx = (shape.x0() + shape.x1()) / 2;
            int cz = (shape.z0() + shape.z1()) / 2;
            int dx = centerX - cx;
            int dz = centerZ - cz;
            facing = Math.abs(dx) >= Math.abs(dz)
                    ? (dx > 0 ? Direction.EAST : Direction.WEST)
                    : (dz > 0 ? Direction.SOUTH : Direction.NORTH);
        }
        boolean alongZ = facing == Direction.NORTH || facing == Direction.SOUTH;
        int depth = alongZ ? shape.height() : shape.width();
        int maxRise = Math.max(0, maxY - baseY);
        for (CellSet.Cell cell : shapeCells) {
            int fromLow = switch (facing) {
                case NORTH -> shape.z1() - 1 - cell.z();
                case SOUTH -> cell.z() - shape.z0();
                case WEST -> shape.x1() - 1 - cell.x();
                case EAST -> cell.x() - shape.x0();
                default -> 0;
            };
            int raw = baseY + fromLow;
            boolean cap = raw > maxY;
            int y = cap ? maxY : raw;
            RoofPlan.Role role = cap ? RoofPlan.Role.FLAT_COVER
                    : fromLow == 0 ? RoofPlan.Role.EAVE
                    : depth > 1 && fromLow == depth - 1 ? RoofPlan.Role.RIDGE
                    : RoofPlan.Role.SLOPE;
            if (role == RoofPlan.Role.EAVE) {
                eaves.add(new RoofPlan.Column(cell.x(), cell.z()));
            }
            if (cap) {
                caps.add(new RoofPlan.Column(cell.x(), cell.z()));
            }
            cells.putIfAbsent(new RoofPlan.Column(cell.x(), cell.z()),
                    new RoofPlan.RoofCell(y, role, null,
                            role == RoofPlan.Role.RIDGE || cap ? null : facing));
        }
    }

    private static Direction bestWallEdge(RectInt rect, CellSet upperWalls) {
        Direction best = null;
        int bestCount = 0;
        for (Direction side : Direction.Plane.HORIZONTAL) {
            int count = 0;
            for (int x = rect.x0(); x < rect.x1(); x++) {
                for (int z = rect.z0(); z < rect.z1(); z++) {
                    boolean edge = (side == Direction.NORTH && z == rect.z0())
                            || (side == Direction.SOUTH && z == rect.z1() - 1)
                            || (side == Direction.WEST && x == rect.x0())
                            || (side == Direction.EAST && x == rect.x1() - 1);
                    if (edge && upperWalls.contains(
                            x + side.getStepX(), z + side.getStepZ())) {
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
                    if ((side == Direction.NORTH && z == rect.z0())
                            || (side == Direction.SOUTH && z == rect.z1() - 1)
                            || (side == Direction.WEST && x == rect.x0())
                            || (side == Direction.EAST && x == rect.x1() - 1)) {
                        length++;
                        if (!upperWalls.contains(x + side.getStepX(), z + side.getStepZ())) {
                            full = false;
                        }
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

    private static void shed(
            CellSet shapeCells, RectInt shape, Direction wall, int baseY, int maxY,
            TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells,
            TreeMap<RoofPlan.Column, Integer> gableTops,
            TreeMap<RoofPlan.Column, Integer> gableBottoms,
            Set<RoofPlan.Column> eaves, Set<RoofPlan.Column> caps) {
        boolean alongZ = wall == Direction.NORTH || wall == Direction.SOUTH;
        int depth = alongZ ? shape.height() : shape.width();
        int maxRise = Math.max(0, maxY - baseY);
        for (CellSet.Cell cell : shapeCells) {
            int fromLow = switch (wall) {
                case NORTH -> shape.z1() - 1 - cell.z();
                case SOUTH -> cell.z() - shape.z0();
                case WEST -> shape.x1() - 1 - cell.x();
                case EAST -> cell.x() - shape.x0();
                default -> 0;
            };
            int raw = baseY + fromLow;
            boolean cap = raw > maxY;
            int y = cap ? maxY : raw;
            Direction facing = wall;
            RoofPlan.Role role = cap ? RoofPlan.Role.FLAT_COVER
                    : fromLow == 0 ? RoofPlan.Role.EAVE
                    : fromLow == depth - 1 ? RoofPlan.Role.RIDGE
                    : RoofPlan.Role.SLOPE;
            if (role == RoofPlan.Role.EAVE) {
                eaves.add(new RoofPlan.Column(cell.x(), cell.z()));
            }
            if (cap) {
                caps.add(new RoofPlan.Column(cell.x(), cell.z()));
            }
            cells.putIfAbsent(new RoofPlan.Column(cell.x(), cell.z()),
                    new RoofPlan.RoofCell(y, role, null,
                            role == RoofPlan.Role.RIDGE || cap ? null : facing));
        }
        int side0 = alongZ ? shape.x0() + 1 : shape.z0() + 1;
        int side1 = alongZ ? shape.x1() - 2 : shape.z1() - 2;
        for (int side : new int[]{side0, side1}) {
            if (side < (alongZ ? shape.x0() : shape.z0())
                    || side >= (alongZ ? shape.x1() : shape.z1())) {
                continue;
            }
            for (int w = alongZ ? shape.z0() : shape.x0();
                    w < (alongZ ? shape.z1() : shape.x1()); w++) {
                int x = alongZ ? side : w;
                int z = alongZ ? w : side;
                RoofPlan.RoofCell surface = cells.get(new RoofPlan.Column(x, z));
                if (surface == null || surface.y() <= baseY) {
                    // A two-cell-wide slope has no room for an interior side
                    // wall; put that wall one cell outside the roof edge so it
                    // cannot replace the eave stair.
                    boolean narrowAlong = alongZ
                            ? shape.width() <= 2 : shape.height() <= 2;
                    if (narrowAlong) {
                        int outer = alongZ
                                ? (x <= shape.x0() ? x - 1 : x + 1)
                                : (z <= shape.z0() ? z - 1 : z + 1);
                        int ox = alongZ ? outer : x;
                        int oz = alongZ ? z : outer;
                        putGableTop(gableTops, gableBottoms,
                                new RoofPlan.Column(ox, oz), maxY - 1, baseY);
                    }
                    continue;
                }
                putGableTop(gableTops, gableBottoms, new RoofPlan.Column(x, z),
                        Math.min(surface.y() - 1, maxY - 1), baseY);
            }
        }
    }

    private static void gable(
            CellSet shapeCells, RectInt shape, int baseY, int maxY,
            TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells,
            TreeMap<RoofPlan.Column, Integer> gableTops,
            TreeMap<RoofPlan.Column, Integer> gableBottoms,
            Set<RoofPlan.Column> eaves, Set<RoofPlan.Column> caps) {
        boolean alongX = shape.width() >= shape.height();
        int v0 = alongX ? shape.z0() : shape.x0();
        int v1 = alongX ? shape.z1() : shape.x1();
        int span = v1 - v0;
        double ridgeLine = v0 + (span - 1) / 2.0;
        double halfSpan = (span - 1) / 2.0;
        int maxRise = Math.max(0, maxY - baseY);
        for (CellSet.Cell cell : shapeCells) {
            int v = alongX ? cell.z() : cell.x();
            int rise = Math.max(0,
                    (int) Math.floor(halfSpan - Math.abs(v - ridgeLine)));
            int raw = baseY + rise;
            boolean cap = raw > maxY;
            int y = cap ? maxY : raw;
            Direction facing = alongX
                    ? (v < ridgeLine ? Direction.SOUTH : Direction.NORTH)
                    : (v < ridgeLine ? Direction.EAST : Direction.WEST);
            RoofPlan.Role role = cap ? RoofPlan.Role.FLAT_COVER
                    : Math.abs(v - ridgeLine) < 0.5 ? RoofPlan.Role.RIDGE
                    : rise <= 0 ? RoofPlan.Role.EAVE
                    : RoofPlan.Role.SLOPE;
            if (role == RoofPlan.Role.EAVE) {
                eaves.add(new RoofPlan.Column(cell.x(), cell.z()));
            }
            if (cap) {
                caps.add(new RoofPlan.Column(cell.x(), cell.z()));
            }
            cells.putIfAbsent(new RoofPlan.Column(cell.x(), cell.z()),
                    new RoofPlan.RoofCell(y, role, null,
                            role == RoofPlan.Role.RIDGE || cap ? null : facing));
        }
        int endSpan = v1 - v0;
        int[] planes = endSpan <= 2
                ? new int[]{v0 + 1}
                : endSpan == 3
                        ? new int[]{v0 + 1}
                        : new int[]{v0 + 1, v1 - 2};
        for (int plane : planes) {
            addGablePlane(plane, shapeCells, shape, alongX, baseY, maxY,
                    cells, gableTops, gableBottoms);
        }
    }

    private static void addGablePlane(
            int plane, CellSet shapeCells, RectInt shape, boolean alongX,
            int baseY, int maxY,
            TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells,
            TreeMap<RoofPlan.Column, Integer> gableTops,
            TreeMap<RoofPlan.Column, Integer> gableBottoms) {
        int perp0 = alongX ? shape.x0() + 1 : shape.z0() + 1;
        int perp1 = alongX ? shape.x1() - 1 : shape.z1() - 1;
        int sweepEnd = perp0 == perp1 ? perp1 + 1 : perp1;
        for (int p = perp0; p < sweepEnd; p++) {
            int x = alongX ? p : plane;
            int z = alongX ? plane : p;
            RoofPlan.Column column = new RoofPlan.Column(x, z);
            if (!shapeCells.contains(x, z)) {
                continue;
            }
            RoofPlan.RoofCell surface = cells.get(column);
            if (surface == null) {
                // A column with no roof cell is outside the surface; filling it
                // to maxY would put a gable wall one cell beyond the roof edge.
                continue;
            }
            int top = surface.y() <= baseY
                    ? baseY
                    : Math.min(surface.y() - 1, maxY - 1);
            if (top >= baseY) {
                putGableTop(gableTops, gableBottoms, column, top, baseY);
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
}
