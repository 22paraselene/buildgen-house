package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.Direction;

/**
 * Plans the attic ladder of the top storey. A ladder is a vertical column of
 * {@code minecraft:ladder} blocks against a room wall, climbing from the storey
 * floor through a one-cell ceiling opening into the attic under the top roof.
 *
 * <p>Search order is fixed: the largest top-roof piece (see
 * {@link #mainPiece(RoofPlan)}) first, then the other pieces in case the main
 * attic admits no legal spot. With one ladder placed, the seed decides whether a
 * second ladder is attempted under the main piece in a different room.</p>
 *
 * <p>Only geometry is planned here. Profile tokens own every ladder, ceiling
 * opening and decorative block; missing ladder support is added on demand.</p>
 */
public final class AtticLadderPlanner {

    /** A ladder column: cell, the wall side it stands against, and its room. */
    public record Ladder(int x, int z, Direction wall, String roomId) {
        public Ladder {
            Objects.requireNonNull(wall, "wall");
            Objects.requireNonNull(roomId, "roomId");
            if (wall.getStepY() != 0 || (wall.getStepX() == 0) == (wall.getStepZ() == 0)) {
                throw new IllegalArgumentException("ladder wall must be a horizontal side: " + wall);
            }
        }
    }

    public record LadderPlan(Optional<Ladder> first, Optional<Ladder> second) {
        public LadderPlan {
            Objects.requireNonNull(first, "first");
            Objects.requireNonNull(second, "second");
            if (first.isEmpty() && second.isPresent()) {
                throw new IllegalArgumentException("a second ladder needs a first ladder");
            }
        }

        public static LadderPlan empty() {
            return new LadderPlan(Optional.empty(), Optional.empty());
        }

        public List<Ladder> ladders() {
            List<Ladder> out = new ArrayList<>(2);
            first.ifPresent(out::add);
            second.ifPresent(out::add);
            return List.copyOf(out);
        }
    }

    /** Wall side candidates, in fixed priority order. */
    private static final Direction[] WALL_SIDES = {
        Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};
    /** Percent chance of attempting a second ladder once the first one exists. */
    static final int SECOND_LADDER_PERCENT = 50;
    /** Minimum distance from the roof piece edge: the two-cell headroom rule. */
    static final int MIN_PIECE_EDGE_DISTANCE = 2;
    /** A ladder must stay at least two cells from a door column. */
    private static final int MIN_DOOR_DISTANCE = 2;
    /** Two ladders must stay at least four cells apart. */
    private static final int MIN_LADDER_DISTANCE = 4;
    /** Preferred clearance from corner post columns (avoid their 1-cell neighborhood). */
    private static final int MIN_CORNER_DISTANCE = 2;

    private AtticLadderPlanner() {
    }

    /**
     * Plans up to two attic ladders for the top storey.
     *
     * @param rooms room plans of the top storey (1F for a single-storey house,
     *              2F for a two-storey house)
     * @param roof the top roof plan
     * @param owners winning owner of every cell the block writer already planned,
     *               in plan coordinates
     * @param doorColumns wall columns carrying a door on this storey
     * @param floorY floor row of this storey
     * @param ceilingY ceiling row of this storey (the attic floor)
     */
    public static LadderPlan plan(
            List<RoomPlan> rooms,
            RoofPlan roof,
            Map<GridPos, String> owners,
            CellSet doorColumns,
            int floorY,
            int ceilingY,
            long seed) {
        return plan(rooms, roof, owners, doorColumns, floorY, ceilingY, seed,
                null, 2, SECOND_LADDER_PERCENT);
    }

    /**
     * Rule-aware variant: only {@code eligibleRoomIds} may host a ladder,
     * {@code requestedCount} caps the total and {@code secondChance} replaces
     * the historical fixed 50 percent.
     */
    public static LadderPlan plan(
            List<RoomPlan> rooms,
            RoofPlan roof,
            Map<GridPos, String> owners,
            CellSet doorColumns,
            int floorY,
            int ceilingY,
            long seed,
            Set<String> eligibleRoomIds,
            int requestedCount,
            int secondChance) {
        Objects.requireNonNull(rooms, "rooms");
        Objects.requireNonNull(roof, "roof");
        Objects.requireNonNull(owners, "owners");
        Objects.requireNonNull(doorColumns, "doorColumns");
        CellSet cornerColumns = cornerColumns(rooms);
        Ladder first = mainPiece(roof).map(piece -> firstLadder(
                        rooms, roof, piece, owners, doorColumns, floorY, ceilingY, seed,
                        eligibleRoomIds, cornerColumns))
                .orElse(null);
        if (first == null) {
            // The main piece failed: try the remaining pieces in roof order.
            for (RoofPlan.Piece piece : roof.pieces()) {
                if (piece == mainPiece(roof).orElse(null)) {
                    continue;
                }
                Ladder candidate = firstLadder(
                        rooms, roof, piece, owners, doorColumns, floorY, ceilingY, seed,
                        eligibleRoomIds, cornerColumns);
                if (candidate != null) {
                    first = candidate;
                    break;
                }
            }
        }
        if (first == null) {
            return LadderPlan.empty();
        }
        Optional<Ladder> second = requestedCount >= 2
                ? secondLadder(rooms, roof, first, owners, doorColumns, floorY, ceilingY,
                        seed, eligibleRoomIds, secondChance, cornerColumns)
                : Optional.empty();
        return new LadderPlan(Optional.of(first), second);
    }

    /**
     * The main roof piece. {@code RoofGenerator} sorts the merged projection
     * rectangles by area descending and builds the first piece from
     * {@code candidates.get(0)}, so the first piece is the largest rectangle and
     * is used directly instead of searching the piece list.
     */
    static Optional<RoofPlan.Piece> mainPiece(RoofPlan roof) {
        if (roof.pieces().isEmpty()) {
            return Optional.empty();
        }
        RoofPlan.Piece first = roof.pieces().get(0);
        return first.role() == RoofPlan.PieceRole.MAIN
                ? Optional.of(first) : Optional.empty();
    }

    private static Ladder firstLadder(
            List<RoomPlan> rooms, RoofPlan roof, RoofPlan.Piece piece,
            Map<GridPos, String> owners, CellSet doorColumns,
            int floorY, int ceilingY, long seed, Set<String> eligibleRoomIds) {
        return firstLadder(rooms, roof, piece, owners, doorColumns, floorY, ceilingY,
                seed, eligibleRoomIds, cornerColumns(rooms));
    }

    private static Ladder firstLadder(
            List<RoomPlan> rooms, RoofPlan roof, RoofPlan.Piece piece,
            Map<GridPos, String> owners, CellSet doorColumns,
            int floorY, int ceilingY, long seed, Set<String> eligibleRoomIds,
            CellSet cornerColumns) {
        List<Ladder> candidates = candidates(
                rooms, roof, piece, owners, doorColumns, floorY, ceilingY, null,
                eligibleRoomIds, null);
        if (candidates.isEmpty()) {
            return null;
        }
        candidates = preferAwayFromCorners(candidates, cornerColumns);
        long pick = SeedResolver.derive(seed, "attic.ladder.first");
        return candidates.get((int) Math.floorMod(pick, candidates.size()));
    }

    private static Optional<Ladder> secondLadder(
            List<RoomPlan> rooms, RoofPlan roof, Ladder first,
            Map<GridPos, String> owners, CellSet doorColumns,
            int floorY, int ceilingY, long seed, Set<String> eligibleRoomIds,
            int secondChance, CellSet cornerColumns) {
        long roll = Math.floorMod(SeedResolver.derive(seed, "attic.ladder.second"), 100);
        if (secondChance <= 0 || roll >= secondChance) {
            return Optional.empty();
        }
        Optional<RoofPlan.Piece> main = mainPiece(roof);
        if (main.isEmpty()) {
            return Optional.empty();
        }
        List<Ladder> candidates = candidates(
                rooms, roof, main.orElseThrow(), owners, doorColumns,
                floorY, ceilingY, first.roomId(), eligibleRoomIds, first);
        if (candidates.isEmpty()) {
            return Optional.empty();
        }
        candidates = preferAwayFromCorners(candidates, cornerColumns);
        long pick = SeedResolver.derive(seed, "attic.ladder.second.pick");
        return Optional.of(candidates.get((int) Math.floorMod(pick, candidates.size())));
    }

    /**
     * All legal ladder columns under one roof piece, in deterministic room/cell
     * order. {@code excludedRoomId} drops the first ladder's room for the second
     * ladder.
     */
    private static List<Ladder> candidates(
            List<RoomPlan> rooms, RoofPlan roof, RoofPlan.Piece piece,
            Map<GridPos, String> owners, CellSet doorColumns,
            int floorY, int ceilingY, String excludedRoomId,
            Set<String> eligibleRoomIds, Ladder avoid) {
        List<Ladder> out = new ArrayList<>();
        RectInt rect = piece.rect();
        for (RoomPlan room : rooms) {
            if (room.id().equals(excludedRoomId)) {
                continue;
            }
            if (eligibleRoomIds != null && !eligibleRoomIds.contains(room.id())) {
                continue;
            }
            for (CellSet.Cell cell : room.cells()) {
                int x = cell.x();
                int z = cell.z();
                if (edgeDistance(rect, x, z) < MIN_PIECE_EDGE_DISTANCE) {
                    continue;
                }
                RoofPlan.RoofCell surface = roof.cells().get(new RoofPlan.Column(x, z));
                if (surface == null || surface.owner() != piece) {
                    // The attic above this column belongs to another piece (or
                    // there is no slope to reach); a ladder here would open into
                    // the wrong roof.
                    continue;
                }
                if (nearDoor(doorColumns, x, z)) {
                    continue;
                }
                if (avoid != null && Math.max(Math.abs(x - avoid.x()),
                        Math.abs(z - avoid.z())) < MIN_LADDER_DISTANCE) {
                    continue;
                }
                Direction wall = supportingWall(owners, x, z, floorY, ceilingY);
                if (wall != null) {
                    out.add(new Ladder(x, z, wall, room.id()));
                }
            }
        }
        return out;
    }

    private static int edgeDistance(RectInt rect, int x, int z) {
        int west = x - rect.x0();
        int east = rect.x1() - 1 - x;
        int north = z - rect.z0();
        int south = rect.z1() - 1 - z;
        return Math.min(Math.min(west, east), Math.min(north, south));
    }

    private static CellSet cornerColumns(List<RoomPlan> rooms) {
        CellSet.Builder builder = CellSet.builder();
        for (RoomPlan room : rooms) {
            for (CellSet.Cell cell : room.cornerPostCells()) {
                builder.add(new RectInt(cell.x(), cell.x() + 1,
                        cell.z(), cell.z() + 1));
            }
        }
        return builder.build();
    }

    private static List<Ladder> preferAwayFromCorners(
            List<Ladder> candidates, CellSet cornerColumns) {
        if (cornerColumns.isEmpty()) {
            return candidates;
        }
        List<Ladder> preferred = new ArrayList<>();
        for (Ladder ladder : candidates) {
            if (!nearCorner(cornerColumns, ladder.x(), ladder.z())) {
                preferred.add(ladder);
            }
        }
        return preferred.isEmpty() ? candidates : preferred;
    }

    private static boolean nearCorner(CellSet cornerColumns, int x, int z) {
        for (CellSet.Cell corner : cornerColumns) {
            if (Math.max(Math.abs(x - corner.x()), Math.abs(z - corner.z()))
                    < MIN_CORNER_DISTANCE) {
                return true;
            }
        }
        return false;
    }

    private static boolean nearDoor(CellSet doorColumns, int x, int z) {
        for (CellSet.Cell door : doorColumns) {
            if (Math.max(Math.abs(x - door.x()), Math.abs(z - door.z())) < MIN_DOOR_DISTANCE) {
                return true;
            }
        }
        return false;
    }

    /**
     * The wall side with a complete solid wall behind every ladder row. The wall
     * ends one row below the ceiling; the cell behind the top ladder block is the
     * ceiling beam ring, which is a full block and supports the top ladder cell.
     * A column without a beam gets a support block from the writer.
     */
    private static Direction supportingWall(
            Map<GridPos, String> owners, int x, int z, int floorY, int ceilingY) {
        for (Direction side : WALL_SIDES) {
            int wallX = x + side.getStepX();
            int wallZ = z + side.getStepZ();
            if (!wallRun(owners, wallX, wallZ, floorY, ceilingY)) {
                continue;
            }
            if (!ladderColumnFree(owners, x, z, floorY, ceilingY)) {
                return null;
            }
            return side;
        }
        return null;
    }

    private static boolean wallRun(
            Map<GridPos, String> owners, int x, int z, int floorY, int ceilingY) {
        for (int y = floorY + 1; y < ceilingY; y++) {
            if (!"wall".equals(owners.get(new GridPos(x, y, z)))) {
                return false;
            }
        }
        String top = owners.get(new GridPos(x, ceilingY, z));
        return top == null || "ceiling.beam".equals(top);
    }

    private static boolean ladderColumnFree(
            Map<GridPos, String> owners, int x, int z, int floorY, int ceilingY) {
        for (int y = floorY + 1; y < ceilingY; y++) {
            if (owners.get(new GridPos(x, y, z)) != null) {
                return false;
            }
        }
        String top = owners.get(new GridPos(x, ceilingY, z));
        return top == null || top.startsWith("ceiling.");
    }
}
