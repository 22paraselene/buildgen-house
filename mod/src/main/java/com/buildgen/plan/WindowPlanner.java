package com.buildgen.plan;

import com.buildgen.csg.CsgShellPlan;
import com.buildgen.config.ComponentProfile;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.Side;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;

/**
 * Selects wall-window sites for the window component. The component layer
 * tables own all block shapes; this planner only decides where a run sits, how
 * wide it is and which actual storey band it uses.
 */
final class WindowPlanner {
    private WindowPlanner() {
    }

    static List<WindowSite> plan(ComponentContext context, ComponentWorld world) {
        List<WindowSite> sites = new ArrayList<>();
        Set<Long> componentRing = componentRing(world);
        int groundCeiling = context.twoStorey() ? context.upperY() : context.roofY();
        addStoreySites(context, world, sites, context.groundShell(),
                context.ground().floor().rooms(), groundCeiling,
                ComponentProfile.Anchor.STOREY_1, "ground",
                context.ground().stair().map(StairReservation::cells).orElse(CellSet.of()),
                passageKeys(context.doors()), groundPostKeys(context),
                componentRing, context.ground().floor().rooms().size());
        if (context.twoStorey()) {
            UpperFloorPlan upper = context.upper().orElseThrow();
            StairFlight flight = context.flight().orElseThrow();
            BuildingShell upperShell = context.upperShell().orElseThrow();
            Set<Long> roofCovered = context.lowerRoof()
                    .map(lower -> roofCoveredWallColumns(upperShell, lower, context.upperY() + 2))
                    .orElse(Set.of());
            addStoreySites(context, world, sites, upperShell,
                    upper.rooms().rooms(), context.roofY(),
                    ComponentProfile.Anchor.STOREY_2, "upper",
                    upper.stairCoreCells(), roofCovered, upperPostKeys(context, upper, flight),
                    componentRing, upper.rooms().rooms().size());
        }
        return List.copyOf(sites);
    }

    private static void addStoreySites(
            ComponentContext context,
            ComponentWorld world,
            List<WindowSite> sites,
            BuildingShell shell,
            List<RoomPlan> rooms,
            int storeyCeiling,
            ComponentProfile.Anchor anchor,
            String floorLabel,
            CellSet stairGuardCells,
            Set<Long> exactBlockedCells,
            Set<Long> postKeys,
            Set<Long> extraBlocked,
            int roomCount) {
        int storeyFloor = anchor == ComponentProfile.Anchor.STOREY_1
                ? context.floorY() : context.upperY();
        Set<Long> doorCells = doorKeys(world, storeyFloor, storeyCeiling);
        CellSet guard = stairGuardCells.isEmpty()
                ? stairGuardCells
                : ShellBuilder.dilate(stairGuardCells);
        StableRandom floorRng = new StableRandom(
                SeedResolver.derive(context.seed(), "windows." + floorLabel));
        Set<Long> doorNeighbourhood = new HashSet<>();
        for (long key : doorCells) {
            int x = (int) (key >> 32);
            int z = (int) key;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    doorNeighbourhood.add(key(x + dx, z + dz));
                }
            }
        }
        Set<Long> blocked = new HashSet<>(doorNeighbourhood);
        blocked.addAll(extraBlocked);
        blocked.addAll(exactBlockedCells);
        for (long postKey : postKeys) {
            int x = (int) (postKey >> 32);
            int z = (int) postKey;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    blocked.add(key(x + dx, z + dz));
                }
            }
        }
        for (CellSet.Cell cell : guard) {
            blocked.add(key(cell.x(), cell.z()));
        }
        Set<Long> extents = new HashSet<>();
        List<CellSet.Cell> candidates = new ArrayList<>();
        Map<Long, WallInfo> wallInfos = new HashMap<>();
        for (Map.Entry<GridPos, WallInfo> entry : shell.walls().entrySet()) {
            GridPos pos = entry.getKey();
            if (windowWall(shell, entry.getValue(), pos.x(), pos.z())) {
                candidates.add(new CellSet.Cell(pos.x(), pos.z()));
                extents.add(key(pos.x(), pos.z()));
                wallInfos.put(key(pos.x(), pos.z()), entry.getValue());
            }
        }
        candidates.sort(Comparator.comparingInt(CellSet.Cell::x)
                .thenComparingInt(CellSet.Cell::z));
        int limit = Math.max(1, roomCount + 1);
        int placed = 0;
        Map<String, List<int[]>> lineWindows = new HashMap<>();
        Set<Long> used = new HashSet<>();
        List<WindowPlacement> chosenWindows = new ArrayList<>();
        for (WindowSegment segment : segments(extents, candidates, used)) {
            if (placed >= limit) {
                break;
            }
            if (floorRng.nextInt(100) >= 75) {
                continue;
            }
            WindowPlacement placement = chooseWindow(
                    segment, blocked, doorCells, postKeys, shell, lineWindows, floorRng);
            if (placement == null) {
                continue;
            }
            lineWindows.computeIfAbsent(segment.lineKey(), ignored -> new ArrayList<>())
                    .add(placement.componentInterval());
            chosenWindows.add(placement);
            placed++;
        }
        if (placed == 0) {
            for (WindowSegment segment : segments(extents, candidates, new HashSet<>())) {
                WindowPlacement placement = chooseWindow(
                        segment, blocked, doorCells, postKeys, shell, lineWindows, null);
                if (placement != null) {
                    chosenWindows.add(placement);
                    break;
                }
            }
        }
        for (WindowPlacement placement : chosenWindows) {
            int startX = placement.alongX() ? placement.from() : placement.fixed();
            int startZ = placement.alongX() ? placement.fixed() : placement.from();
            Side outside = outsideSide(shell, startX, startZ);
            if (outside == null) {
                outside = outsideSide(shell,
                        placement.alongX() ? placement.from() + placement.width() - 1
                                : placement.fixed(),
                        placement.alongX() ? placement.fixed()
                                : placement.from() + placement.width() - 1);
            }
            if (outside == null) {
                continue;
            }
            RoomPlan room = roomFor(wallInfos, startX, startZ, rooms);
            if (room == null) {
                continue;
            }
            Direction tangent = placement.alongX() ? Direction.EAST : Direction.SOUTH;
            int shift = (placement.width() - 1) / 2;
            int anchorX = startX + tangent.getStepX() * shift;
            int anchorZ = startZ + tangent.getStepZ() * shift;
            sites.add(new WindowSite(room, anchorX, anchorZ,
                    directionOf(outside.opposite()), tangent, directionOf(outside),
                    placement.width(), anchor, storeyFloor, storeyCeiling));
        }
    }

    private static Set<Long> doorKeys(ComponentWorld world, int floorY, int ceilingY) {
        Set<Long> keys = new HashSet<>();
        for (CellSet.Cell cell : world.doorColumns(floorY, ceilingY)) {
            keys.add(key(cell.x(), cell.z()));
        }
        return keys;
    }

    private static Set<Long> passageKeys(DoorPlan doors) {
        Set<Long> keys = new HashSet<>();
        for (Passage passage : doors.passages()) {
            keys.add(key(passage.wallCell().x(), passage.wallCell().z()));
        }
        return keys;
    }

    private static Set<Long> groundPostKeys(ComponentContext context) {
        CellSet posts = usableCornerPosts(context.ground().floor(),
                context.doors().doorWallCells().union(context.doors().doorHeadCells()));
        return keys(posts);
    }

    private static Set<Long> upperPostKeys(
            ComponentContext context, UpperFloorPlan upper, StairFlight flight) {
        CellSet stairOpen = flight.openingCells()
                .union(flight.centerColumn())
                .union(flight.entryLanding())
                .union(flight.exitLanding());
        CellSet posts = usableCornerPosts(upper.rooms(), stairOpen)
                .union(CsgShellPlan.stairCornerPosts(context.ground(), upper, flight));
        return keys(posts);
    }

    private static CellSet usableCornerPosts(FloorPlan floor, CellSet blockedColumns) {
        return HouseBlockPlanner.plannedCornerPosts(floor)
                .difference(floor.floorCells())
                .difference(blockedColumns);
    }

    private static Set<Long> keys(CellSet cells) {
        Set<Long> keys = new HashSet<>();
        for (CellSet.Cell cell : cells) {
            keys.add(key(cell.x(), cell.z()));
        }
        return keys;
    }

    private static Set<Long> componentRing(ComponentWorld world) {
        Set<Long> ring = new HashSet<>();
        for (BlockIntent intent : world.values()) {
            if (!intent.owner().startsWith("component.")) {
                continue;
            }
            int x = intent.pos().right();
            int z = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    ring.add(key(x + dx, z + dz));
                }
            }
        }
        return ring;
    }

    private static WindowPlacement chooseWindow(
            WindowSegment segment,
            Set<Long> blocked,
            Set<Long> doorCells,
            Set<Long> postKeys,
            BuildingShell shell,
            Map<String, List<int[]>> lineWindows,
            StableRandom random) {
        for (int width : new int[] {3, 2, 1}) {
            if (segment.length() < width) {
                continue;
            }
            int span = segment.length() - width;
            int start = random == null || span <= 0 ? 0 : random.nextInt(span + 1);
            for (int attempt = 0; attempt <= span; attempt++) {
                int offset = span <= 0 ? 0 : (start + attempt) % (span + 1);
                int from = segment.start() + offset;
                if (!componentFits(segment, from, width, blocked, postKeys, shell)) {
                    continue;
                }
                if (!glassClear(segment, from, width, doorCells)) {
                    continue;
                }
                int[] component = {from - 1, from + width};
                if (!isolated(lineWindows, segment.lineKey(), component, 3)) {
                    continue;
                }
                return new WindowPlacement(segment.alongX(), segment.fixed(), from, width);
            }
        }
        return null;
    }

    private static boolean componentFits(
            WindowSegment segment,
            int from,
            int glassWidth,
            Set<Long> blocked,
            Set<Long> postKeys,
            BuildingShell shell) {
        for (int i = 0; i < glassWidth; i++) {
            int coord = from + i;
            int x = segment.alongX() ? coord : segment.fixed();
            int z = segment.alongX() ? segment.fixed() : coord;
            if (!segment.coords().contains(coord) || blocked.contains(key(x, z))) {
                return false;
            }
        }
        return solidWall(segment, from - 1, postKeys, shell)
                && solidWall(segment, from + glassWidth, postKeys, shell);
    }

    private static boolean solidWall(
            WindowSegment segment, int coord, Set<Long> postKeys, BuildingShell shell) {
        int x = segment.alongX() ? coord : segment.fixed();
        int z = segment.alongX() ? segment.fixed() : coord;
        return shell.wallCells().contains(x, z) || postKeys.contains(key(x, z));
    }

    private static boolean glassClear(
            WindowSegment segment, int from, int glassWidth, Set<Long> doorCells) {
        for (int i = 0; i < glassWidth; i++) {
            int coord = from + i;
            int x = segment.alongX() ? coord : segment.fixed();
            int z = segment.alongX() ? segment.fixed() : coord;
            if (minDoorDistance(x, z, doorCells) < 2) {
                return false;
            }
        }
        return true;
    }

    private static RoomPlan roomFor(
            Map<Long, WallInfo> wallInfos, int x, int z, List<RoomPlan> rooms) {
        WallInfo info = wallInfos.get(key(x, z));
        if (info == null || info.roomIds().size() != 1) {
            return null;
        }
        String id = info.roomIds().iterator().next();
        for (RoomPlan room : rooms) {
            if (room.id().equals(id)) {
                return room;
            }
        }
        return null;
    }

    private static Side outsideSide(BuildingShell shell, int x, int z) {
        for (Side side : Side.values()) {
            int nx = x + side.dx();
            int nz = z + side.dz();
            if (!shell.floorCells().contains(nx, nz) && !shell.wallCells().contains(nx, nz)) {
                return side;
            }
        }
        return null;
    }

    private static Set<Long> roofCoveredWallColumns(
            BuildingShell upperShell, RoofPlan lowerPlan, int sill) {
        Set<Long> covered = new HashSet<>();
        CellSet structural = upperShell.structuralCells();
        Map<RoofPlan.Column, RoofPlan.RoofCell> roof = lowerPlan.cells();
        for (CellSet.Cell cell : upperShell.wallCells()) {
            for (Side side : Side.values()) {
                int nx = cell.x() + side.dx();
                int nz = cell.z() + side.dz();
                if (structural.contains(nx, nz)) {
                    continue;
                }
                RoofPlan.RoofCell outside = roof.get(new RoofPlan.Column(nx, nz));
                if (outside != null && outside.y() >= sill) {
                    covered.add(key(cell.x(), cell.z()));
                    break;
                }
            }
        }
        return covered;
    }

    private static List<WindowSegment> segments(
            Set<Long> extents, List<CellSet.Cell> candidates, Set<Long> used) {
        List<WindowSegment> out = new ArrayList<>();
        for (CellSet.Cell cell : candidates) {
            long start = key(cell.x(), cell.z());
            if (used.contains(start)) {
                continue;
            }
            int xRun = 1;
            while (extents.contains(key(cell.x() + xRun, cell.z()))
                    && !used.contains(key(cell.x() + xRun, cell.z()))) {
                xRun++;
            }
            if (xRun > 1) {
                List<Integer> coords = new ArrayList<>();
                for (int i = 0; i < xRun; i++) {
                    used.add(key(cell.x() + i, cell.z()));
                    coords.add(cell.x() + i);
                }
                out.add(new WindowSegment(true, cell.z(), cell.x(), xRun, coords));
                continue;
            }
            int zRun = 1;
            while (extents.contains(key(cell.x(), cell.z() + zRun))
                    && !used.contains(key(cell.x(), cell.z() + zRun))) {
                zRun++;
            }
            List<Integer> coords = new ArrayList<>();
            for (int i = 0; i < zRun; i++) {
                used.add(key(cell.x(), cell.z() + i));
                coords.add(cell.z() + i);
            }
            out.add(new WindowSegment(false, cell.x(), cell.z(), zRun, coords));
        }
        return out;
    }

    private static boolean isolated(
            Map<String, List<int[]>> lineWindows, String line, int[] interval, int spacing) {
        for (int[] existing : lineWindows.getOrDefault(line, List.of())) {
            if (interval[0] <= existing[1] + spacing && existing[0] <= interval[1] + spacing) {
                return false;
            }
        }
        return true;
    }

    private static boolean windowWall(BuildingShell shell, WallInfo info, int x, int z) {
        if (!info.exterior() || info.roomIds().size() != 1) {
            return false;
        }
        Side roomSide = null;
        int roomSides = 0;
        for (Side side : Side.values()) {
            if (shell.floorCells().contains(x + side.dx(), z + side.dz())) {
                roomSides++;
                roomSide = side;
            }
        }
        if (roomSides != 1 || roomSide == null) {
            return false;
        }
        Side outward = roomSide.opposite();
        int ox = x + outward.dx();
        int oz = z + outward.dz();
        if (!shell.openOutdoorCells().contains(ox, oz)) {
            return false;
        }
        int solidNeighbours = 0;
        for (Side side : Side.values()) {
            if (shell.structuralCells().contains(ox + side.dx(), oz + side.dz())) {
                solidNeighbours++;
            }
        }
        return solidNeighbours <= 1;
    }

    private static int minDoorDistance(int x, int z, Set<Long> doorCells) {
        int best = Integer.MAX_VALUE;
        for (long door : doorCells) {
            int dx = Math.abs(x - (int) (door >> 32));
            int dz = Math.abs(z - (int) door);
            best = Math.min(best, Math.max(dx, dz));
        }
        return best;
    }

    private static Direction directionOf(Side side) {
        return switch (side) {
            case NORTH -> Direction.NORTH;
            case EAST -> Direction.EAST;
            case SOUTH -> Direction.SOUTH;
            case WEST -> Direction.WEST;
        };
    }

    private static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xFFFFFFFFL);
    }

    private record WindowSegment(
            boolean alongX, int fixed, int start, int length, List<Integer> coords) {
        String lineKey() {
            return (alongX ? "x@" : "z@") + fixed;
        }
    }

    private record WindowPlacement(boolean alongX, int fixed, int from, int width) {
        int[] componentInterval() {
            return new int[] {from - 1, from + width};
        }
    }
}
