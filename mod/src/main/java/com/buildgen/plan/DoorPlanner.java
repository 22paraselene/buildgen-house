package com.buildgen.plan;

import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Builds the B3 door graph over an accepted {@link BuildingShell}.
 *
 * <p>Hard rules: the ENTRY door occupies {@code shell.entryWallCell}; a
 * connection whose either side is a corridor is a {@link Passage} (a no-door
 * opening), never a door. Declared open public rooms merge first; other public rooms connect only
 * through public-public doors; every required private room gets one direct
 * public edge; optional private components are rooted at a public edge and
 * then spanned as a private forest. ROOM doors plus passages are therefore
 * exactly {@code rooms - 1} and the union with ENTRY is a tree.</p>
 *
 * <p>Only real shared walls qualify: the wall cell must touch exactly two
 * rooms on opposite sides, and the side owner must match the door axis. Walls
 * marked exterior, shaft-adjacent, entry door, protected or no-door are
 * rejected. Nothing is carved here; a door is a plan annotation.</p>
 */
public final class DoorPlanner {
    private static final String STAGE = "doors";
    private static final Set<RoomType> PUBLIC_TYPES = EnumSet.of(
            RoomType.ENTRY_HALL,
            RoomType.LIVING,
            RoomType.KITCHEN,
            RoomType.DINING);

    private DoorPlanner() {
    }

    public static DoorPlan plan(GroundFloorPlan groundFloorPlan) {
        return plan(groundFloorPlan, false);
    }

    public static DoorPlan plan(GroundFloorPlan groundFloorPlan, boolean openHalls) {
        return plan(groundFloorPlan, openHalls, false);
    }

    static DoorPlan plan(GroundFloorPlan groundFloorPlan, boolean openHalls, boolean openAir) {
        Objects.requireNonNull(groundFloorPlan, "groundFloorPlan");
        return plan(groundFloorPlan, ShellBuilder.build(groundFloorPlan), openHalls, openAir);
    }

    static DoorPlan plan(GroundFloorPlan groundFloorPlan, BuildingShell shell, boolean openHalls, boolean openAir) {
        return plan(
                groundFloorPlan.floor(),
                shell,
                groundFloorPlan.stair(),
                groundFloorPlan.entryLanding(),
                groundFloorPlan.entranceAnchor(), groundFloorPlan.bayPlans(),
                openHalls ? groundFloorPlan.compositionHosts() : null, openAir);
    }

    /**
     * Package-private entry used by negative tests with a hand-built floor.
     * Runs the same rules as the public entry point.
     */
    static DoorPlan plan(
            FloorPlan floor,
            BuildingShell shell,
            Optional<StairReservation> stair,
            CellSet entryLanding,
            BoundaryEdge anchor) {
        return plan(floor, shell, stair, entryLanding, anchor, List.of(), null, false);
    }

    private static DoorPlan plan(FloorPlan floor, BuildingShell shell, Optional<StairReservation> stair,
            CellSet entryLanding, BoundaryEdge anchor, List<BayPlan> bays, Map<String, String> hallHosts,
            boolean openAir) {
        Objects.requireNonNull(floor, "floor");
        Objects.requireNonNull(shell, "shell");
        Objects.requireNonNull(stair, "stair");
        Objects.requireNonNull(entryLanding, "entryLanding");
        Objects.requireNonNull(anchor, "anchor");

        List<RoomPlan> rooms = new ArrayList<>(floor.rooms());
        rooms.sort(Comparator.comparing(RoomPlan::id));
        if (rooms.isEmpty()) {
            throw fail("floor has no rooms");
        }
        Map<String, RoomPlan> roomsById = new TreeMap<>();
        Map<String, RoomType> roomTypes = new TreeMap<>();
        Map<CellSet.Cell, String> owners = new HashMap<>();
        Set<String> publicRooms = new TreeSet<>();
        Set<String> privateRooms = new TreeSet<>();
        String entryRoomId = null;
        for (RoomPlan room : rooms) {
            roomsById.put(room.id(), room);
            roomTypes.put(room.id(), room.spec().type());
            for (CellSet.Cell cell : room.cells()) {
                owners.put(cell, room.id());
            }
        }

        // Rooms open to each other share a wall-free edge and merge into one
        // circulation node. The entrance living room is the preferred host;
        // otherwise the established public type wins, then the lower room id.
        Map<String, String> openRooms = new TreeMap<>();
        for (RoomPlan room : rooms) {
            for (String otherId : room.openRoomIds()) {
                RoomPlan other = roomsById.get(otherId);
                if (other == null) {
                    throw fail("open edge of room '" + room.id()
                            + "' points at unknown room '" + otherId + "'");
                }
                if (!room.spec().publicSpace() || !other.spec().publicSpace()) {
                    throw fail("an open edge needs two public rooms: "
                            + room.id() + " / " + otherId);
                }
                boolean selfIsHost = isOpenHost(room, other);
                openRooms.put(selfIsHost ? other.id() : room.id(),
                        selfIsHost ? room.id() : other.id());
            }
        }
        var arcades = new ArrayList<DoorPlan.ArcadeConnection>();
        Set<Pair> arcadePairs = new java.util.HashSet<>();
        for (BayPlan bay : bays) {
            if (!bay.compositionArcade()) openRooms.putAll(bay.openRooms());
            else for (var wall : bay.walls()) {
                arcades.add(new DoorPlan.ArcadeConnection(bay.host(), wall.sideRoom(), bay.crossings(wall)));
                arcadePairs.add(Pair.of(bay.host(), wall.sideRoom()));
            }
        }
        Set<String> annexRooms = openRooms.keySet();
        for (RoomPlan room : rooms) {
            if (annexRooms.contains(room.id())) {
                continue;
            }
            if (PUBLIC_TYPES.contains(room.spec().type())) {
                publicRooms.add(room.id());
            } else {
                privateRooms.add(room.id());
            }
            // The entrance opens directly into the living room; there is no
            // separate entry hall room.
            if (room.spec().type() == RoomType.LIVING) {
                if (entryRoomId != null) {
                    throw fail("more than one living room: " + entryRoomId + ", " + room.id());
                }
                entryRoomId = room.id();
            }
        }
        if (entryRoomId == null) {
            throw fail("floor has no living room to root the entrance");
        }
        String actualEntry = owners.get(new CellSet.Cell(anchor.x(), anchor.z()));
        if (actualEntry != null && roomTypes.get(actualEntry) == RoomType.ENTRY_HALL && publicRooms.contains(actualEntry)) {
            entryRoomId = actualEntry;
        }

        Side entrySide = anchor.side();
        int entryDx = entrySide.dx();
        int entryDz = entrySide.dz();
        GridPos entryWall = new GridPos(
                anchor.x() + entryDx, floor.floorY(), anchor.z() + entryDz);
        if (!entryWall.equals(shell.entryWallCell())) {
            throw fail("entry wall cell " + shell.entryWallCell()
                    + " does not match the anchor " + anchor);
        }
        RoomPlan entryRoom = roomsById.get(entryRoomId);
        if (!entryRoom.cells().contains(anchor.x(), anchor.z())) {
            throw fail("entry anchor " + anchor + " is not inside the living room clear cells");
        }
        if (!entryLanding.contains(entryWall.x() + entryDx, entryWall.z() + entryDz)) {
            throw fail("entry landing must contain the cell outside the entry wall at ("
                    + (entryWall.x() + entryDx) + ", " + (entryWall.z() + entryDz) + ")");
        }
        if (entryLanding.contains(entryWall.x(), entryWall.z())) {
            throw fail("entry landing must not cover the entry wall cell " + entryWall);
        }
        WallInfo entryInfo = requireWall(shell, entryWall);
        if (!entryInfo.exterior() || !entryInfo.entryDoorWall()) {
            throw fail("entry wall cell " + entryWall + " is not an exterior entry-door wall");
        }
        if (!entryInfo.roomIds().contains(entryRoomId)) {
            throw fail("entry wall cell " + entryWall
                    + " does not touch the living room clear cells");
        }
        Door entryDoor = new Door(
                DoorKind.ENTRY, entryWall, entryRoomId, Door.OUTSIDE, entrySide, true);

        if (stair.isPresent()) {
            StairReservation reservation = stair.get();
            RoomPlan host = roomsById.get(reservation.hostRoomId());
            if (host == null) {
                throw fail("stair host room '" + reservation.hostRoomId()
                        + "' does not exist on the floor");
            }
            if (privateRooms.contains(host.id())) {
                throw fail("stair host room '" + host.id() + "' is private");
            }
            String stairRoomId = null;
            for (Map.Entry<String, String> open : openRooms.entrySet()) {
                RoomPlan candidate = roomsById.get(open.getKey());
                if (open.getValue().equals(host.id()) && candidate != null
                        && reservation.cells().difference(candidate.cells()).isEmpty()) {
                    stairRoomId = open.getKey();
                    break;
                }
            }
            if (stairRoomId == null) {
                throw fail("the stair room must contain the reservation and be open to host room '"
                        + host.id() + "'");
            }
            RoomPlan stairRoom = roomsById.get(stairRoomId);
            if (!reservation.cells().difference(stairRoom.cells()).isEmpty()) {
                throw fail("stair sub-region must lie inside the open stair room '"
                        + stairRoomId + "'");
            }
            if (!reservation.cells().intersection(host.cells()).isEmpty()) {
                throw fail("the stair room must not overlap host room clear cells");
            }
        }

        Map<Pair, List<DoorCandidate>> candidates = new TreeMap<>();
        for (WallInfo info : sortedWalls(shell)) {
            if (info.roomIds().size() != 2) {
                continue;
            }
            if (!allowedWall(floor, shell, stair, info)) {
                continue;
            }
            if (!Collections.disjoint(info.roomIds(), openRooms.keySet())) {
                continue;
            }
            DoorCandidate candidate = orient(info, owners);
            if (candidate != null) {
                Pair pair = Pair.of(candidate.roomA(), candidate.roomB());
                if (arcadePairs.contains(pair)) continue;
                candidates
                        .computeIfAbsent(pair,
                                key -> new ArrayList<>())
                        .add(candidate);
            }
        }

        Map<String, Set<String>> publicAdjacency = new TreeMap<>();
        Map<String, Set<String>> privateAdjacency = new TreeMap<>();
        for (var arcade : arcades) {
            if (!publicRooms.contains(arcade.host()) || !publicRooms.contains(arcade.room())) {
                throw fail("a composition arcade needs two public rooms: " + arcade.host() + " / " + arcade.room());
            }
            connect(publicAdjacency, arcade.host(), arcade.room());
        }
        for (Pair pair : candidates.keySet()) {
            if (isCirculation(roomTypes.get(pair.a()))
                    && isCirculation(roomTypes.get(pair.b()))) {
                continue;
            }
            boolean firstPublic = publicRooms.contains(pair.a());
            boolean secondPublic = publicRooms.contains(pair.b());
            if (firstPublic && secondPublic) {
                connect(publicAdjacency, pair.a(), pair.b());
            } else if (!firstPublic && !secondPublic) {
                connect(privateAdjacency, pair.a(), pair.b());
            }
        }

        List<Door> roomDoors = new ArrayList<>();
        Map<String, Integer> publicDepth = new TreeMap<>();
        Deque<String> queue = new ArrayDeque<>();
        publicDepth.put(entryRoomId, 0);
        queue.add(entryRoomId);
        while (!queue.isEmpty()) {
            String current = queue.remove();
            for (String next : publicAdjacency.getOrDefault(current, Set.of())) {
                if (publicDepth.containsKey(next)) {
                    continue;
                }
                if (!arcadePairs.contains(Pair.of(current, next))) {
                    roomDoors.add(roomDoor(candidates, current, next, floor, shell, stair, owners));
                }
                publicDepth.put(next, publicDepth.get(current) + 1);
                queue.add(next);
            }
        }
        for (String publicId : publicRooms) {
            if (!publicDepth.containsKey(publicId)) {
                throw fail("public room '" + publicId
                        + "' is unreachable without crossing a private room");
            }
        }

        Set<String> spannedPrivate = new TreeSet<>();
        for (String privateId : privateRooms) {
            if (!roomsById.get(privateId).required()) {
                continue;
            }
            RootChoice root = choosePublicRoot(
                    candidates, privateId, publicDepth, floor, shell, stair, owners);
            if (root == null) {
                throw new MissingRequiredPrivateDoor(privateId);
            }
            roomDoors.add(root.door());
            spannedPrivate.add(privateId);
        }
        spanPrivate(
                spannedPrivate, privateAdjacency, candidates, roomDoors, floor, shell, stair, owners);

        for (String privateId : privateRooms) {
            if (spannedPrivate.contains(privateId)) {
                continue;
            }
            Set<String> component = privateComponent(privateId, privateAdjacency);
            RootChoice bestRoot = null;
            String bestMember = null;
            for (String member : component) {
                RootChoice candidate = choosePublicRoot(
                        candidates, member, publicDepth, floor, shell, stair, owners);
                if (candidate == null) {
                    continue;
                }
                if (bestRoot == null || isBetterRoot(candidate, member, bestRoot, bestMember)) {
                    bestRoot = candidate;
                    bestMember = member;
                }
            }
            if (bestRoot == null) {
                throw fail("private component containing '" + privateId
                        + "' has no public root door");
            }
            roomDoors.add(bestRoot.door());
            spannedPrivate.add(bestMember);
            spanPrivate(
                    spannedPrivate, privateAdjacency, candidates, roomDoors,
                    floor, shell, stair, owners);
        }
        if (!spannedPrivate.containsAll(privateRooms)) {
            Set<String> missing = new TreeSet<>(privateRooms);
            missing.removeAll(spannedPrivate);
            throw fail("private rooms are not all connected to a public root: " + missing);
        }

        int edges = roomDoors.size() + openRooms.size() + arcades.size();
        if (edges != rooms.size() - 1) {
            throw fail("room door/passage graph must be a tree: expected "
                    + (rooms.size() - 1) + " room edges, got " + edges);
        }

        roomDoors.sort(Comparator
                .comparingInt((Door door) -> door.wallCell().x())
                .thenComparingInt(door -> door.wallCell().z()));
        List<Door> regularDoors = new ArrayList<>();
        List<Passage> passages = new ArrayList<>();
        for (Door door : roomDoors) {
            if (isCirculation(roomTypes.get(door.roomA()))
                    || isCirculation(roomTypes.get(door.roomB()))) {
                passages.add(new Passage(
                        door.wallCell(), door.axis(), door.roomA(), door.roomB()));
            } else {
                regularDoors.add(door);
            }
        }

        List<Door> doors = new ArrayList<>();
        var halls = new ArrayList<HallOpening>();
        if (!openAir && hallHosts == null) doors.add(entryDoor);
        else {
            var cells = CellSet.builder();
            for (CellSet.Cell cell : entryLanding) {
                int x = cell.x() - entryDx, z = cell.z() - entryDz;
                if (entryRoom.cells().contains(x - entryDx, z - entryDz) && shell.wallCells().contains(x, z)) {
                    cells.add(new RectInt(x, x + 1, z, z + 1));
                }
            }
            halls.add(new HallOpening(entryRoomId, Door.OUTSIDE, entrySide, cells.build(), true));
            for (Door door : regularDoors) {
                var a = roomsById.get(door.roomA()); var b = roomsById.get(door.roomB());
                if (!openAir && !a.configRoomId().equals(hallHosts.get(b.configRoomId()))
                        && !b.configRoomId().equals(hallHosts.get(a.configRoomId()))) continue;
                var spanning = CellSet.builder();
                for (CellSet.Cell from : a.cells()) {
                    int x = from.x() + door.axis().dx(), z = from.z() + door.axis().dz();
                    if (b.cells().contains(x + door.axis().dx(), z + door.axis().dz())
                            && shell.wallCells().contains(x, z)) spanning.add(new RectInt(x, x + 1, z, z + 1));
                }
                var segment = spanning.build().components4().stream().filter(run -> run.contains(door.wallCell().x(), door.wallCell().z()))
                        .findFirst().orElseThrow(() -> fail("no connected hall opening at " + door.wallCell()));
                halls.add(new HallOpening(door.roomA(), door.roomB(), door.axis(), segment, false));
            }
        }
        for (Door door : regularDoors) {
            if (halls.stream().noneMatch(open -> open.columns().contains(door.wallCell().x(), door.wallCell().z()))) doors.add(door);
        }

        Map<String, Set<String>> roomAdjacency = new TreeMap<>();
        for (Door door : regularDoors) {
            connect(roomAdjacency, door.roomA(), door.roomB());
        }
        for (Passage passage : passages) {
            connect(roomAdjacency, passage.roomA(), passage.roomB());
        }
        for (Map.Entry<String, String> open : openRooms.entrySet()) {
            connect(roomAdjacency, open.getKey(), open.getValue());
        }
        for (var arcade : arcades) connect(roomAdjacency, arcade.host(), arcade.room());
        Set<String> reachable = reachableFrom(entryRoomId, roomAdjacency);
        if (!reachable.containsAll(roomsById.keySet())) {
            Set<String> missing = new TreeSet<>(roomsById.keySet());
            missing.removeAll(reachable);
            throw fail("rooms are not reachable from the living room: " + missing);
        }

        Map<String, Integer> degrees = new TreeMap<>();
        for (String roomId : roomsById.keySet()) {
            degrees.put(roomId, 0);
        }
        for (Door door : regularDoors) {
            degrees.merge(door.roomA(), 1, Integer::sum);
            degrees.merge(door.roomB(), 1, Integer::sum);
        }
        for (Passage passage : passages) {
            degrees.merge(passage.roomA(), 1, Integer::sum);
            degrees.merge(passage.roomB(), 1, Integer::sum);
        }
        for (Map.Entry<String, String> open : openRooms.entrySet()) {
            degrees.merge(open.getKey(), 1, Integer::sum);
            degrees.merge(open.getValue(), 1, Integer::sum);
        }
        for (var arcade : arcades) {
            degrees.merge(arcade.host(), 1, Integer::sum);
            degrees.merge(arcade.room(), 1, Integer::sum);
        }

        CellSet doorWalls = cellsOf(doors.stream().map(Door::wallCell).toList());
        CellSet doorHeads = cellsOf(doors.stream().map(Door::headCell).toList());
        return new DoorPlan(
                doors,
                passages,
                openRooms,
                reachable,
                degrees,
                roomTypes,
                publicRooms,
                privateRooms,
                doorWalls,
                doorHeads,
                entryWall,
                shell, halls, arcades);
    }

    private static boolean isCirculation(RoomType type) {
        return type == RoomType.CORRIDOR;
    }

    private static boolean isOpenHost(RoomPlan room, RoomPlan other) {
        boolean selfPublicType = PUBLIC_TYPES.contains(room.spec().type());
        boolean otherPublicType = PUBLIC_TYPES.contains(other.spec().type());
        if (selfPublicType != otherPublicType) {
            return selfPublicType;
        }
        if (room.spec().type() == RoomType.LIVING
                && other.spec().type() != RoomType.LIVING) {
            return true;
        }
        if (other.spec().type() == RoomType.LIVING
                && room.spec().type() != RoomType.LIVING) {
            return false;
        }
        return room.id().compareTo(other.id()) < 0;
    }

    /** True when this wall cell may carry an ordinary room-to-room door. */
    static boolean roomDoorAllowed(
            FloorPlan floor,
            BuildingShell shell,
            Optional<StairReservation> stair,
            GridPos wallCell) {
        Objects.requireNonNull(floor, "floor");
        Objects.requireNonNull(shell, "shell");
        Objects.requireNonNull(stair, "stair");
        Objects.requireNonNull(wallCell, "wallCell");
        if (!shell.wallCells().contains(wallCell.x(), wallCell.z())) {
            return false;
        }
        WallInfo info = shell.wallAt(wallCell).orElse(null);
        return info != null && allowedWall(floor, shell, stair, info);
    }

    private static boolean allowedWall(
            FloorPlan floor,
            BuildingShell shell,
            Optional<StairReservation> stair,
            WallInfo info) {
        if (info.exterior()
                || info.shaftAdjacent()
                || info.entryDoorWall()) {
            return false;
        }
        GridPos wall = info.pos();
        if (floor.protectedCells().contains(wall.x(), wall.z())) {
            return false;
        }
        return !shell.floorCells().contains(wall.x(), wall.z())
                && !shell.shaftCells().contains(wall.x(), wall.z());
    }

    private static DoorCandidate orient(
            WallInfo info, Map<CellSet.Cell, String> owners) {
        GridPos wall = info.pos();
        for (Side side : Side.values()) {
            String plus = owners.get(new CellSet.Cell(
                    wall.x() + side.dx(), wall.z() + side.dz()));
            String minus = owners.get(new CellSet.Cell(
                    wall.x() - side.dx(), wall.z() - side.dz()));
            if (plus == null || minus == null || plus.equals(minus)) {
                continue;
            }
            if (info.roomIds().equals(Set.of(plus, minus))) {
                return new DoorCandidate(wall, minus, plus, side);
            }
        }
        return null;
    }

    private static Door roomDoor(
            Map<Pair, List<DoorCandidate>> candidates,
            String parent,
            String child,
            FloorPlan floor,
            BuildingShell shell,
            Optional<StairReservation> stair,
            Map<CellSet.Cell, String> owners) {
        DoorCandidate chosen = chooseEdge(
                candidates.get(Pair.of(parent, child)), parent, child, floor);
        if (chosen == null) {
            throw fail("no usable shared wall between '" + parent + "' and '" + child + "'");
        }
        return verifiedRoomDoor(parent, child, chosen, floor, shell, stair, owners);
    }

    private static Door verifiedRoomDoor(
            String parent,
            String child,
            DoorCandidate candidate,
            FloorPlan floor,
            BuildingShell shell,
            Optional<StairReservation> stair,
            Map<CellSet.Cell, String> owners) {
        GridPos wall = candidate.wall();
        WallInfo info = requireWall(shell, wall);
        if (!allowedWall(floor, shell, stair, info)) {
            throw fail("room door wall " + wall + " is filtered out");
        }
        if (info.roomIds().size() != 2
                || !info.roomIds().equals(Set.of(parent, child))) {
            throw fail("room door wall " + wall + " does not touch exactly '"
                    + parent + "' and '" + child + "'");
        }
        String minus = owners.get(new CellSet.Cell(
                wall.x() - candidate.axis().dx(), wall.z() - candidate.axis().dz()));
        String plus = owners.get(new CellSet.Cell(
                wall.x() + candidate.axis().dx(), wall.z() + candidate.axis().dz()));
        if (!parent.equals(minus) || !child.equals(plus)) {
            throw fail("room door wall " + wall + " has the wrong side owners for '"
                    + parent + "' -> '" + child + "'");
        }
        return new Door(DoorKind.ROOM, wall, parent, child, candidate.axis(), false);
    }

    private static DoorCandidate chooseEdge(
            List<DoorCandidate> candidates,
            String parent,
            String child,
            FloorPlan floor) {
        if (candidates == null || candidates.isEmpty()) {
            return null;
        }
        List<DoorCandidate> oriented = new ArrayList<>();
        for (DoorCandidate raw : candidates) {
            DoorCandidate next = orientFor(raw, parent, child);
            if (next != null) {
                oriented.add(next);
            }
        }
        if (oriented.isEmpty()) {
            return null;
        }
        DoorCandidate best = null;
        int bestLength = -1;
        for (List<DoorCandidate> segment : sharedSegments(oriented)) {
            DoorCandidate pick = pickDoorCell(segment, floor, parent, child);
            if (best == null
                    || segment.size() > bestLength
                    || (segment.size() == bestLength
                            && betterSegmentPick(pick, best, floor, parent, child))) {
                best = pick;
                bestLength = segment.size();
            }
        }
        return best;
    }

    /**
     * Splits the shared-wall candidates of one room pair into maximal
     * straight runs. A run is fixed on one wall line and contiguous along
     * the wall tangent; a corner cell of an L-shaped shared boundary starts
     * a new run because its door axis differs.
     */
    private static List<List<DoorCandidate>> sharedSegments(
            List<DoorCandidate> candidates) {
        Map<SegmentKey, List<DoorCandidate>> lines = new TreeMap<>();
        for (DoorCandidate candidate : candidates) {
            lines.computeIfAbsent(SegmentKey.of(candidate), ignored -> new ArrayList<>())
                    .add(candidate);
        }
        List<List<DoorCandidate>> segments = new ArrayList<>();
        for (List<DoorCandidate> line : lines.values()) {
            line.sort(Comparator.comparingInt(DoorPlanner::tangentCoordinate));
            List<DoorCandidate> run = new ArrayList<>();
            int previous = Integer.MIN_VALUE;
            for (DoorCandidate candidate : line) {
                int coordinate = tangentCoordinate(candidate);
                if (!run.isEmpty() && coordinate != previous + 1) {
                    segments.add(run);
                    run = new ArrayList<>();
                }
                run.add(candidate);
                previous = coordinate;
            }
            if (!run.isEmpty()) {
                segments.add(run);
            }
        }
        return segments;
    }

    private static int tangentCoordinate(DoorCandidate candidate) {
        return candidate.axis().dx() == 0
                ? candidate.wall().x()
                : candidate.wall().z();
    }

    private static DoorCandidate pickDoorCell(
            List<DoorCandidate> segment,
            FloorPlan floor,
            String parent,
            String child) {
        int first = 0;
        int last = segment.size() - 1;
        if (segment.size() >= 3) {
            // Both end cells are wall corners of this run; a three-cell run
            // therefore has exactly one middle cell.
            first = 1;
            last = segment.size() - 2;
        }
        DoorCandidate best = null;
        int bestCenter = Integer.MIN_VALUE;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (int index = first; index <= last; index++) {
            DoorCandidate candidate = segment.get(index);
            int center = Math.min(index, segment.size() - 1 - index);
            double distance = distanceToMidpoint(floor, parent, child, candidate.wall());
            if (best == null
                    || center > bestCenter
                    || (center == bestCenter
                            && (distance < bestDistance
                                    || (distance == bestDistance
                                            && before(candidate.wall(), best.wall()))))) {
                best = candidate;
                bestCenter = center;
                bestDistance = distance;
            }
        }
        return best;
    }

    private static boolean betterSegmentPick(
            DoorCandidate candidate,
            DoorCandidate best,
            FloorPlan floor,
            String parent,
            String child) {
        double candidateDistance =
                distanceToMidpoint(floor, parent, child, candidate.wall());
        double bestDistance =
                distanceToMidpoint(floor, parent, child, best.wall());
        if (candidateDistance != bestDistance) {
            return candidateDistance < bestDistance;
        }
        return before(candidate.wall(), best.wall());
    }

    private static DoorCandidate orientFor(
            DoorCandidate candidate, String parent, String child) {
        if (candidate.roomA().equals(parent) && candidate.roomB().equals(child)) {
            return candidate;
        }
        if (candidate.roomA().equals(child) && candidate.roomB().equals(parent)) {
            return new DoorCandidate(
                    candidate.wall(), parent, child, candidate.axis().opposite());
        }
        return null;
    }

    private static RootChoice choosePublicRoot(
            Map<Pair, List<DoorCandidate>> candidates,
            String privateId,
            Map<String, Integer> publicDepth,
            FloorPlan floor,
            BuildingShell shell,
            Optional<StairReservation> stair,
            Map<CellSet.Cell, String> owners) {
        RootChoice best = null;
        for (Map.Entry<Pair, List<DoorCandidate>> entry : candidates.entrySet()) {
            Pair pair = entry.getKey();
            String publicId;
            if (pair.a().equals(privateId)) {
                publicId = pair.b();
            } else if (pair.b().equals(privateId)) {
                publicId = pair.a();
            } else {
                continue;
            }
            Integer depth = publicDepth.get(publicId);
            if (depth == null) {
                continue;
            }
            DoorCandidate oriented =
                    chooseEdge(entry.getValue(), publicId, privateId, floor);
            if (oriented == null) {
                continue;
            }
            Door door = verifiedRoomDoor(
                    publicId, privateId, oriented, floor, shell, stair, owners);
            RootChoice candidate = new RootChoice(
                    door,
                    depth,
                    distanceToMidpoint(floor, publicId, privateId, oriented.wall()),
                    oriented.wall(),
                    privateId,
                    publicId);
            if (best == null || isBetterRoot(candidate, privateId, best, best.privateId())) {
                best = candidate;
            }
        }
        return best;
    }

    private static boolean isBetterRoot(
            RootChoice candidate, String candidateMember, RootChoice best, String bestMember) {
        if (best == null) {
            return true;
        }
        if (candidate.publicDepth() != best.publicDepth()) {
            return candidate.publicDepth() < best.publicDepth();
        }
        int distance = Double.compare(candidate.distance(), best.distance());
        if (distance != 0) {
            return distance < 0;
        }
        if (!candidate.wall().equals(best.wall())) {
            return before(candidate.wall(), best.wall());
        }
        int publicCompare = candidate.publicId().compareTo(best.publicId());
        if (publicCompare != 0) {
            return publicCompare < 0;
        }
        return candidateMember.compareTo(bestMember) < 0;
    }

    private static void spanPrivate(
            Set<String> spannedPrivate,
            Map<String, Set<String>> privateAdjacency,
            Map<Pair, List<DoorCandidate>> candidates,
            List<Door> roomDoors,
            FloorPlan floor,
            BuildingShell shell,
            Optional<StairReservation> stair,
            Map<CellSet.Cell, String> owners) {
        Deque<String> queue = new ArrayDeque<>(spannedPrivate);
        while (!queue.isEmpty()) {
            String current = queue.remove();
            for (String next : privateAdjacency.getOrDefault(current, Set.of())) {
                if (spannedPrivate.contains(next)) {
                    continue;
                }
                roomDoors.add(roomDoor(
                        candidates, current, next, floor, shell, stair, owners));
                spannedPrivate.add(next);
                queue.add(next);
            }
        }
    }

    private static Set<String> privateComponent(
            String start, Map<String, Set<String>> privateAdjacency) {
        Set<String> component = new TreeSet<>();
        Deque<String> queue = new ArrayDeque<>();
        component.add(start);
        queue.add(start);
        while (!queue.isEmpty()) {
            String current = queue.remove();
            for (String next : privateAdjacency.getOrDefault(current, Set.of())) {
                if (component.add(next)) {
                    queue.add(next);
                }
            }
        }
        return component;
    }

    private static Set<String> reachableFrom(
            String start, Map<String, Set<String>> adjacency) {
        Set<String> visited = new TreeSet<>();
        Deque<String> queue = new ArrayDeque<>();
        visited.add(start);
        queue.add(start);
        while (!queue.isEmpty()) {
            String current = queue.remove();
            for (String next : adjacency.getOrDefault(current, Set.of())) {
                if (visited.add(next)) {
                    queue.add(next);
                }
            }
        }
        return visited;
    }

    private static double distanceToMidpoint(
            FloorPlan floor, String first, String second, GridPos wall) {
        double[] a = centroid(floor, first);
        double[] b = centroid(floor, second);
        double midX = (a[0] + b[0]) / 2.0;
        double midZ = (a[1] + b[1]) / 2.0;
        double dx = wall.x() - midX;
        double dz = wall.z() - midZ;
        return dx * dx + dz * dz;
    }

    private static double[] centroid(FloorPlan floor, String roomId) {
        RoomPlan room = roomById(floor, roomId);
        double sumX = 0.0;
        double sumZ = 0.0;
        for (CellSet.Cell cell : room.cells()) {
            sumX += cell.x();
            sumZ += cell.z();
        }
        int size = room.cells().size();
        return new double[] {sumX / size, sumZ / size};
    }

    private static RoomPlan roomById(FloorPlan floor, String roomId) {
        return floor.roomById(roomId).orElseThrow(
                () -> fail("room '" + roomId + "' does not exist on the floor"));
    }

    private static boolean before(GridPos first, GridPos second) {
        if (first.x() != second.x()) {
            return first.x() < second.x();
        }
        return first.z() < second.z();
    }

    private static WallInfo requireWall(BuildingShell shell, GridPos wall) {
        if (!shell.wallCells().contains(wall.x(), wall.z())) {
            throw fail("cell " + wall + " is not a wall cell");
        }
        return shell.wallAt(wall).orElseThrow(
                () -> fail("wall cell " + wall + " has no WallInfo"));
    }

    private static List<WallInfo> sortedWalls(BuildingShell shell) {
        List<WallInfo> walls = new ArrayList<>(shell.walls().values());
        walls.sort(Comparator
                .comparingInt((WallInfo info) -> info.pos().x())
                .thenComparingInt(info -> info.pos().z())
                .thenComparingInt(info -> info.pos().y()));
        return walls;
    }

    private static void connect(
            Map<String, Set<String>> adjacency, String first, String second) {
        adjacency.computeIfAbsent(first, key -> new TreeSet<>()).add(second);
        adjacency.computeIfAbsent(second, key -> new TreeSet<>()).add(first);
    }

    private static CellSet cellsOf(List<GridPos> positions) {
        CellSet.Builder builder = CellSet.builder();
        for (GridPos pos : positions) {
            builder.add(new RectInt(pos.x(), pos.x() + 1, pos.z(), pos.z() + 1));
        }
        return builder.build();
    }

    private static PlanValidationException fail(String message) {
        return new PlanValidationException(STAGE, message);
    }

    static final class MissingRequiredPrivateDoor extends PlanValidationException {
        private MissingRequiredPrivateDoor(String roomId) {
            super(STAGE, "required private room '" + roomId + "' has no direct door to a public room");
        }
    }

    private record DoorCandidate(GridPos wall, String roomA, String roomB, Side axis) {
    }

    private record SegmentKey(Side axis, int fixed) implements Comparable<SegmentKey> {
        static SegmentKey of(DoorCandidate candidate) {
            int fixed = candidate.axis().dx() == 0
                    ? candidate.wall().z()
                    : candidate.wall().x();
            return new SegmentKey(candidate.axis(), fixed);
        }

        @Override
        public int compareTo(SegmentKey other) {
            int byAxis = axis.compareTo(other.axis);
            return byAxis != 0 ? byAxis : Integer.compare(fixed, other.fixed);
        }
    }

    private record RootChoice(
            Door door,
            int publicDepth,
            double distance,
            GridPos wall,
            String privateId,
            String publicId) {
    }

    private record Pair(String a, String b) implements Comparable<Pair> {
        static Pair of(String first, String second) {
            return first.compareTo(second) <= 0
                    ? new Pair(first, second)
                    : new Pair(second, first);
        }

        @Override
        public int compareTo(Pair other) {
            int byFirst = a.compareTo(other.a);
            return byFirst != 0 ? byFirst : b.compareTo(other.b);
        }
    }
}
