package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.PlainsStyleProfile;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/**
 * Coordinate-level audit of the visible body of real generated houses. Every post
 * must be one of the rectangle corners its own storey's rooms wrote at commit
 * time: no post is moved for support, so 2F posts without a ground column are
 * counted and reported instead of rejected. Every window must sit on a
 * single-room exterior wall, start two rows above the floor block, face open air
 * and keep its distance from doors and corner posts. Zero-window seeds are
 * reported, never counted as a pass.
 */
class HouseBlockPlannerWindowAuditTest {
    private static final MaterialPalette PALETTE = MaterialResolver.resolve(new PlainsStyleProfile(), 0L);
    private static final int SEEDS = 16;

    @Test
    void auditsPostsAndWindowsAcrossHouseTypes() {
        List<House> houses = new ArrayList<>();
        for (long seed = 0; seed < SEEDS; seed++) {
            GenerationContext context = new GenerationContext("residential", "plains", seed,
                    new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile());
            houses.add(House.of(seed, HouseGenerator.assemble(context)));
        }

        long oneStorey = houses.stream().filter(house -> house.assembly().plan().floors() == 1).count();
        long twoStorey = houses.size() - oneStorey;
        long spiral = houses.stream()
                .filter(house -> house.assembly().flight().map(f -> f.kind() == StairKind.SPIRAL).orElse(false))
                .count();
        assertTrue(oneStorey >= 1, "audit must cover a single-storey house");
        assertTrue(twoStorey >= 1, "audit must cover a two-storey house");
        assertTrue(spiral >= 1, "audit must cover a two-storey spiral stair");

        int totalWindows = 0;
        int auditedWindowSeeds = 0;
        for (House house : houses) {
            List<String> problems = new ArrayList<>();
            auditPosts(house, problems);
            auditWindows(house, problems);
            assertTrue(problems.isEmpty(), "seed " + house.seed() + ": " + problems);

            int windows = windowCount(house.groundWindows()) + windowCount(house.upperWindows());
            totalWindows += windows;
            if (windows > 0) {
                auditedWindowSeeds++;
            }

            System.out.println("AUDIT seed=" + house.seed() + " floors=" + house.assembly().plan().floors()
                    + " storey=" + house.assembly().ground().program().storeyHeight()
                    + " stair=" + house.assembly().flight().map(f -> f.kind().name()).orElse("none")
                    + " posts1F=" + house.groundPosts().size()
                    + " posts2F=" + house.upperPosts().size()
                    + " unsupported2FPosts=" + house.unsupportedUpperPosts()
                    + " windows1F=" + windowCount(house.groundWindows())
                    + " windows2F=" + windowCount(house.upperWindows()));
            for (String sample : house.samples()) {
                System.out.println("  " + sample);
            }
        }

        assertTrue(totalWindows > 0, "the audit set must contain at least one window");
        assertTrue(auditedWindowSeeds >= 3, "too few seeds actually produced windows");
    }

    private static void auditPosts(House house, List<String> problems) {
        HouseGenerator.HouseAssembly assembly = house.assembly();
        int floorY = assembly.ground().floor().floorY();
        int storey = assembly.ground().program().storeyHeight();
        int groundRoofY = floorY + storey;
        int upperY = assembly.upper().map(UpperFloorPlan::floorY).orElse(groundRoofY);
        // Visible structural corner posts stop under the ceiling skin row: the
        // ceiling row itself is owned by ceiling.post (ROOF_PRIORITY-1, 49),
        // which wins over both corner.post and corner.post.upper at that row.
        int groundPostTopY = upperY - 1;

        Set<Long> groundCorners = cornersOf(assembly.ground().floor());
        Set<Long> upperCorners = new HashSet<>(assembly.upper()
                .map(plan -> cornersOf(plan.rooms())).orElse(Set.of()));
        if (assembly.flight().isPresent() && assembly.upperShell().isPresent()) {
            StairFlight flight = assembly.flight().orElseThrow();
            CellSet stairVoid = flight.openingCells()
                    .union(flight.centerColumn())
                    .union(flight.entryLanding())
                    .union(flight.exitLanding());
            BuildingShell upperShell = assembly.upperShell().orElseThrow();
            assembly.ground().floor().roomById("stair_room").ifPresent(stair ->
                    stair.cornerPostCells().forEach(corner -> {
                        // The stair room's outer corners stand diagonally outside
                        // the upper structural ring, so they are not part of it;
                        // they still carry their post to the 2F roof.
                        if (!upperShell.floorCells().contains(corner.x(), corner.z())
                                && !stairVoid.contains(corner.x(), corner.z())) {
                            upperCorners.add(key(corner.x(), corner.z()));
                        }
                    }));
        }

        for (Column column : house.columnMap().values()) {
            if (column.groundTopY != null) {
                if (!groundCorners.contains(key(column.x, column.z))) {
                    problems.add("1F post is not a room rectangle corner " + column.x + "," + column.z);
                }
                if (column.groundBottomY == null || column.groundBottomY != floorY
                        || column.groundTopY != groundPostTopY) {
                    problems.add("1F post column " + column.x + "," + column.z
                            + " spans y=" + column.groundBottomY + ".." + column.groundTopY
                            + " instead of " + floorY + ".." + groundPostTopY);
                }
            }
            if (column.upperBottomY != null) {
                if (!upperCorners.contains(key(column.x, column.z))) {
                    problems.add("2F post is not a 2F room rectangle corner "
                            + column.x + "," + column.z);
                }
                // The unified room renderer can expose a 2F corner log from the
                // floor row or only above an attached roof/wall/slab band; what
                // must hold for the visible structural column is a contiguous
                // run ending at the roof-base row, never floating above it.
                if (column.upperBottomY < upperY
                        || column.upperBottomY >= column.upperTopY
                        || column.upperTopY != upperY + storey) {
                    problems.add("2F post column " + column.x + "," + column.z
                            + " spans y=" + column.upperBottomY + ".." + (column.upperTopY - 1)
                            + " outside visible upper storey "
                            + upperY + ".." + (upperY + storey - 1));
                }
            }
            BlockIntent sample = column.postIntents.get(0);
            String postAxis = sample.state().property("axis").orElse("");
            boolean validPost = PALETTE.cornerPost().id().equals(sample.state().id())
                    && (sample.state().properties().isEmpty() || "y".equals(postAxis));
            if (!validPost) {
                problems.add("post is not " + PALETTE.cornerPost().id() + " at "
                        + column.x + "," + column.z);
            }
        }

        assertPostContinuity(house, problems, floorY, upperY);
    }

    private static void assertPostContinuity(
            House house, List<String> problems, int floorY, int upperY) {
        for (Column column : house.columnMap().values()) {
            if (column.groundTopY == null) {
                continue;
            }
            for (int y = floorY; y <= column.groundTopY; y++) {
                boolean filled = house.groundColumnCells().contains(new GridPos(column.x, y, column.z));
                if (!filled) {
                    problems.add("1F column gap at " + column.x + "," + y + "," + column.z
                            + " (post claims support up to " + column.groundTopY + ")");
                    break;
                }
            }
        }
        for (Column column : house.columnMap().values()) {
            if (column.upperBottomY == null) {
                continue;
            }
            for (int y = column.upperBottomY; y < column.upperTopY; y++) {
                boolean filled = house.upperColumnCells().contains(new GridPos(column.x, y, column.z));
                if (!filled) {
                    problems.add("2F column gap at " + column.x + "," + y + "," + column.z);
                    break;
                }
            }
        }
    }

    private static void auditWindows(House house, List<String> problems) {
        HouseGenerator.HouseAssembly assembly = house.assembly();
        int floorY = assembly.ground().floor().floorY();
        int storey = assembly.ground().program().storeyHeight();
        int upperY = assembly.upper().map(UpperFloorPlan::floorY).orElse(Integer.MAX_VALUE);

        auditWindowsOfStorey(problems, house.groundWindows(), assembly.groundShell(),
                assembly.ground().floor(), floorY, floorY, storey, house.groundPosts(),
                house.doorColumnsBelow(upperY), "1F", house);
        if (assembly.upper().isPresent()) {
            auditWindowsOfStorey(problems, house.upperWindows(), assembly.upperShell().orElseThrow(),
                    assembly.upper().orElseThrow().rooms(), upperY, upperY, storey, house.upperPosts(),
                    house.doorColumnsAtOrAbove(upperY), "2F", house);
        }

        // WindowPlanner rolls chance/count per contiguous exterior wall segment
        // (not once per room), so the old "rooms + 1" cap is obsolete and would
        // reject legitimate multi-segment facades. Per-window geometry, door
        // clearance and post clearance are audited above.
    }

    private static void auditWindowsOfStorey(
            List<String> problems,
            Map<Long, WindowColumn> windows,
            BuildingShell shell,
            FloorPlan floor,
            int wallY,
            int baseY,
            int storey,
            Set<Long> posts,
            Set<Long> doors,
            String label,
            House house) {
        for (WindowColumn window : windows.values()) {
            int x = window.x;
            int z = window.z;
            WallInfo info = shell.walls().get(new GridPos(x, wallY, z));
            if (info == null) {
                problems.add(label + " window not on a wall " + x + "," + z);
                continue;
            }
            if (!info.exterior()) {
                problems.add(label + " window on interior wall " + x + "," + z
                        + " rooms=" + info.roomIds());
            }
            if (info.roomIds().size() != 1) {
                problems.add(label + " window on a shared wall " + x + "," + z
                        + " rooms=" + info.roomIds());
            }
            Side roomSide = null;
            int roomSides = 0;
            for (Side side : Side.values()) {
                if (floor.floorCells().contains(x + side.dx(), z + side.dz())) {
                    roomSides++;
                    roomSide = side;
                }
            }
            if (roomSides != 1) {
                problems.add(label + " window wall touches " + roomSides + " room cells " + x + "," + z);
                continue;
            }
            Side out = roomSide.opposite();
            if (!shell.openOutdoorCells().contains(x + out.dx(), z + out.dz())) {
                problems.add(label + " window does not face open air " + x + "," + z);
            }
            int doorDistance = distance(x, z, doors);
            if (doorDistance < 2) {
                problems.add(label + " window touches a door d=" + doorDistance + " " + x + "," + z);
            }
            int postDistance = distance(x, z, posts);
            if (postDistance < 2) {
                problems.add(label + " window touches a corner post d=" + postDistance + " " + x + "," + z);
            }
            if (window.bottomY != baseY + 2) {
                problems.add(label + " window bottom y=" + window.bottomY + " expected " + (baseY + 2));
            }
            if (window.bottomY + window.height - 1 >= baseY + storey) {
                problems.add(label + " window runs into the ceiling " + x + "," + z);
            }
            for (WindowCell cell : window.cells) {
                if (posts.contains(key(cell.x, cell.z))) {
                    problems.add(label + " window shares a column with a post " + x + "," + z);
                }
                if (doors.contains(key(cell.x, cell.z))) {
                    problems.add(label + " window shares a column with a door " + x + "," + z);
                }
            }
            if (house.samples().size() < 6 && label.equals("1F")) {
                house.samples().add("window " + x + "," + window.bottomY + "," + z
                        + " rooms=" + info.roomIds()
                        + " outward=" + out + " doorDistance=" + doorDistance
                        + " postDistance=" + postDistance + " height=" + window.height);
            }
        }
        for (WindowColumn window : windows.values()) {
            if (window.cells.size() < 2 || window.cells.size() > 3) {
                problems.add(label + " window height " + window.cells.size() + " at " + window.x + "," + window.z);
            }
            Set<Integer> ys = new HashSet<>();
            for (WindowCell cell : window.cells) {
                ys.add(cell.y);
            }
            if (ys.size() != window.cells.size()) {
                problems.add(label + " window rows repeat at " + window.x + "," + window.z);
            }
        }
    }

    /** Counts window openings: adjacent columns of equal rows form one window. */
    private static int windowCount(Map<Long, WindowColumn> columns) {
        Set<Long> remaining = new HashSet<>(columns.keySet());
        int count = 0;
        while (!remaining.isEmpty()) {
            long start = remaining.iterator().next();
            remaining.remove(start);
            ArrayDeque<Long> queue = new ArrayDeque<>();
            queue.add(start);
            WindowColumn first = columns.get(start);
            while (!queue.isEmpty()) {
                long current = queue.poll();
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (Math.abs(dx) + Math.abs(dz) != 1) {
                            continue;
                        }
                        long neighbour = key(xOf(current) + dx, zOf(current) + dz);
                        WindowColumn other = columns.get(neighbour);
                        if (other != null && remaining.contains(neighbour)
                                && other.bottomY() == first.bottomY()
                                && other.height() == first.height()) {
                            remaining.remove(neighbour);
                            queue.add(neighbour);
                        }
                    }
                }
            }
            count++;
        }
        return count;
    }

    /** Corner-post cells the rooms of one floor wrote when they were committed. */
    private static Set<Long> cornersOf(FloorPlan floor) {
        Set<Long> cells = new HashSet<>();
        for (RoomPlan room : floor.rooms()) {
            for (CellSet.Cell corner : room.cornerPostCells()) {
                cells.add(key(corner.x(), corner.z()));
            }
        }
        return cells;
    }

    private static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xFFFFFFFFL);
    }

    private static int xOf(long key) {
        return (int) (key >> 32);
    }

    private static int zOf(long key) {
        return (int) key;
    }

    private static int distance(int x, int z, Set<Long> cells) {
        int best = Integer.MAX_VALUE;
        for (long cell : cells) {
            best = Math.min(best, Math.max(Math.abs(x - xOf(cell)), Math.abs(z - zOf(cell))));
        }
        return best;
    }

    private record WindowCell(int x, int y, int z) {
    }

    private record WindowColumn(int x, int z, int bottomY, int height, List<WindowCell> cells) {
    }

    private static final class Column {
        private final int x;
        private final int z;
        private Integer groundBottomY;
        private Integer groundTopY;
        private Integer upperBottomY;
        private int upperTopY;
        private final List<BlockIntent> postIntents = new ArrayList<>();

        private Column(int x, int z) {
            this.x = x;
            this.z = z;
        }
    }

    private record House(
            long seed,
            HouseGenerator.HouseAssembly assembly,
            Map<Long, Column> columnMap,
            Set<GridPos> groundColumnCells,
            Set<GridPos> upperColumnCells,
            Map<Long, WindowColumn> groundWindows,
            Map<Long, WindowColumn> upperWindows,
            Set<Long> groundPosts,
            Set<Long> upperPosts,
            Set<Long> doorColumnsAll,
            int unsupportedUpperPosts,
            List<String> samples) {

        private static House of(long seed, HouseGenerator.HouseAssembly assembly) {
            int floorY = assembly.ground().floor().floorY();
            int upperY = assembly.upper().map(UpperFloorPlan::floorY).orElse(Integer.MAX_VALUE);
            Map<Long, Column> columns = new LinkedHashMap<>();
            Set<GridPos> groundCells = new HashSet<>();
            Set<GridPos> upperCells = new HashSet<>();
            Set<Long> groundPosts = new HashSet<>();
            Set<Long> upperPosts = new HashSet<>();
            Set<Long> doors = new HashSet<>();
            Map<Long, List<WindowCell>> groundRows = new LinkedHashMap<>();
            Map<Long, List<WindowCell>> upperRows = new LinkedHashMap<>();
            Map<Long, Integer> windowXZ = new HashMap<>();
            // Audit the visible winner per position (the same precedence the
            // BlockIntentCompiler applies), not raw overwritten corner.post
            // intents at ceiling-skin rows.
            Map<LocalPos, BlockIntent> visible = new LinkedHashMap<>();
            for (BlockIntent intent : assembly.plan().localIntents()) {
                BlockIntent previous = visible.get(intent.pos());
                if (previous == null || previous.priority() <= intent.priority()) {
                    visible.put(intent.pos(), intent);
                }
            }
            for (BlockIntent intent : visible.values()) {
                int x = intent.pos().right();
                int planY = intent.pos().y() + floorY;
                int z = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
                long columnKey = key(x, z);
                boolean verticalLog = intent.state().properties().isEmpty()
                        || "y".equals(intent.state().property("axis").orElse(""));
                if (intent.owner().startsWith("corner.post") && verticalLog) {
                    Column column = columns.computeIfAbsent(columnKey, ignored -> new Column(x, z));
                    column.postIntents.add(intent);
                    boolean upper = intent.owner().endsWith("upper");
                    if (upper) {
                        upperPosts.add(columnKey);
                        column.upperBottomY = column.upperBottomY == null
                                ? planY : Math.min(column.upperBottomY, planY);
                        column.upperTopY = Math.max(column.upperTopY, planY + 1);
                        upperCells.add(new GridPos(x, planY, z));
                    } else {
                        groundPosts.add(columnKey);
                        column.groundBottomY = column.groundBottomY == null
                                ? planY : Math.min(column.groundBottomY, planY);
                        column.groundTopY = column.groundTopY == null
                                ? planY : Math.max(column.groundTopY, planY);
                        groundCells.add(new GridPos(x, planY, z));
                    }
                }
                if (intent.owner().startsWith("door")
                        && intent.state().id().endsWith("_door")) {
                    doors.add(columnKey);
                }
                if (intent.owner().equals("component.windows")
                        && isGlassPaneFamily(intent.state().id())) {
                    (planY >= upperY ? upperRows : groundRows)
                            .computeIfAbsent(columnKey, ignored -> new ArrayList<>())
                            .add(new WindowCell(x, planY, z));
                    windowXZ.put(columnKey, x);
                }
            }
            Map<Long, WindowColumn> groundWindows = windowColumns(groundRows);
            Map<Long, WindowColumn> upperWindows = windowColumns(upperRows);

            int unsupported = 0;
            for (long column : upperPosts) {
                if (!groundPosts.contains(column)) {
                    unsupported++;
                }
            }
            return new House(seed, assembly, columns, groundCells, upperCells,
                    groundWindows, upperWindows, groundPosts, upperPosts, doors, unsupported,
                    new ArrayList<>());
        }

        private static Map<Long, WindowColumn> windowColumns(Map<Long, List<WindowCell>> rows) {
            Map<Long, WindowColumn> columns = new LinkedHashMap<>();
            for (Map.Entry<Long, List<WindowCell>> entry : rows.entrySet()) {
                List<WindowCell> cells = entry.getValue().stream()
                        .sorted((a, b) -> Integer.compare(a.y, b.y)).toList();
                int bottom = cells.get(0).y;
                int height = cells.get(cells.size() - 1).y - bottom + 1;
                WindowCell first = cells.get(0);
                columns.put(entry.getKey(),
                        new WindowColumn(first.x, first.z, bottom, height, cells));
            }
            return columns;
        }

        private Set<Long> doorColumnsBelow(int upperY) {
            return doorColumnsUnder(Integer.MIN_VALUE, upperY);
        }

        private static boolean isGlassPaneFamily(String blockId) {
            int colon = blockId.indexOf(':');
            String path = colon >= 0 ? blockId.substring(colon + 1) : blockId;
            return path.equals("glass_pane") || path.endsWith("_glass_pane");
        }

        private Set<Long> doorColumnsAtOrAbove(int upperY) {
            return doorColumnsUnder(upperY, Integer.MAX_VALUE);
        }

        private Set<Long> doorColumnsUnder(int minY, int maxY) {
            Set<Long> keys = new HashSet<>();
            int floorY = assembly.ground().floor().floorY();
            for (BlockIntent intent : assembly.plan().localIntents()) {
                if (!intent.owner().startsWith("door")
                        || !intent.state().id().endsWith("_door")) {
                    continue;
                }
                int planY = intent.pos().y() + floorY;
                if (planY >= minY && planY < maxY) {
                    keys.add(key(intent.pos().right(),
                            intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET));
                }
            }
            return keys;
        }
    }
}
