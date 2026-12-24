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
 * <p>Rank entrances by usable connected area. Cover another region before
 * rolling for a redundant entrance under the main roof.</p>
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
     * {@code requestedCount} caps the total and {@code secondChance} applies only
     * when no legal entrance can reach a different region.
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
        if (requestedCount <= 0) {
            return LadderPlan.empty();
        }
        AtticSpace attic = AtticSpace.of(roof, owners, ceilingY);
        List<Entrance> entrances = candidates(rooms, attic, owners, doorColumns,
                floorY, ceilingY, eligibleRoomIds);
        if (entrances.isEmpty()) {
            return LadderPlan.empty();
        }
        CellSet corners = cornerColumns(rooms);
        List<Entrance> primary = largest(entrances);
        List<Entrance> other = requestedCount < 2 ? List.of() : entrances.stream()
                .filter(e -> e.region() != primary.getFirst().region()).toList();
        // Avoid spending the first entrance on a spot that precludes a legal pair.
        List<Entrance> paired = other.isEmpty() ? List.of()
                : primary.stream().filter(a -> other.stream()
                        .anyMatch(b -> compatible(a.ladder(), b.ladder()))).toList();
        Ladder first = pick(paired.isEmpty() ? primary : paired, corners, seed, "attic.ladder.first");
        Optional<Ladder> second = Optional.empty();
        if (requestedCount >= 2) {
            List<Entrance> choices = other.stream().filter(e -> compatible(first, e.ladder())).toList();
            if (!choices.isEmpty()) {
                choices = largest(choices);
            } else if (Math.floorMod(SeedResolver.derive(seed, "attic.ladder.second"), 100) < secondChance) {
                choices = primary.stream().filter(e -> e.main() && compatible(first, e.ladder())).toList();
            }
            if (!choices.isEmpty()) {
                second = Optional.of(pick(choices, corners, seed, "attic.ladder.second.pick"));
            }
        }
        return new LadderPlan(Optional.of(first), second);
    }

    private record Entrance(Ladder ladder, int region, int area, boolean main) {}

    private static List<Entrance> largest(List<Entrance> choices) {
        Entrance best = choices.getFirst();
        for (Entrance e : choices) {
            if (e.area() > best.area() || (e.area() == best.area() && e.main() && !best.main())) {
                best = e;
            }
        }
        int region = best.region();
        return choices.stream().filter(e -> e.region() == region).toList();
    }

    private static boolean compatible(Ladder a, Ladder b) {
        return !a.roomId().equals(b.roomId()) && Math.max(Math.abs(a.x() - b.x()),
                Math.abs(a.z() - b.z())) >= MIN_LADDER_DISTANCE;
    }

    private static Ladder pick(List<Entrance> choices, CellSet corners, long seed, String key) {
        List<Ladder> preferred = preferAwayFromCorners(
                choices.stream().map(Entrance::ladder).toList(), corners);
        return preferred.get(Math.floorMod(SeedResolver.derive(seed, key), preferred.size()));
    }

    private static List<Entrance> candidates(
            List<RoomPlan> rooms, AtticSpace attic, Map<GridPos, String> owners,
            CellSet doorColumns, int floorY, int ceilingY, Set<String> eligibleRoomIds) {
        List<Entrance> out = new ArrayList<>();
        for (RoomPlan room : rooms) {
            if (eligibleRoomIds != null && !eligibleRoomIds.contains(room.id())) {
                continue;
            }
            for (CellSet.Cell cell : room.cells()) {
                int x = cell.x(), z = cell.z();
                AtticSpace.Column column = attic.columns().get(new RoofPlan.Column(x, z));
                if (column == null || column.region() < 0
                        || edgeDistance(column.piece().rect(), x, z) < MIN_PIECE_EDGE_DISTANCE
                        || nearDoor(doorColumns, x, z)) {
                    continue;
                }
                CellSet region = attic.regions().get(column.region());
                Direction wall = supportingWall(owners, x, z, floorY, ceilingY, region);
                if (wall != null) {
                    out.add(new Entrance(new Ladder(x, z, wall, room.id()), column.region(),
                            region.size(), column.piece().role() == RoofPlan.PieceRole.MAIN));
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
            Map<GridPos, String> owners, int x, int z, int floorY, int ceilingY, CellSet region) {
        for (Direction side : WALL_SIDES) {
            int wallX = x + side.getStepX();
            int wallZ = z + side.getStepZ();
            if (!wallRun(owners, wallX, wallZ, floorY, ceilingY)) {
                continue;
            }
            if (!ladderColumnFree(owners, x, z, floorY, ceilingY)) {
                return null;
            }
            // Keep a lateral step clear of the hatch hinge and opposite slab.
            Direction lateral = side.getClockWise();
            if (region.contains(x + lateral.getStepX(), z + lateral.getStepZ())
                    || region.contains(x - lateral.getStepX(), z - lateral.getStepZ())) {
                return side;
            }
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
