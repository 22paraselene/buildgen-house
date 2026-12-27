package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Immutable B3 door graph plus no-door passages. This stage is planar: a door
 * is one wall cell with a second head cell; a passage is one wall cell with a
 * two-cell-high clear opening and no door block. Nothing is carved here.
 *
 * <p>{@code doors} is ordered ENTRY, then ROOM doors. {@code passages} is
 * sorted by wall cell {@code (x, y, z)}. A passage is allowed only when its
 * wall touches exactly two rooms, one of them {@code CORRIDOR} and the other an
 * ordinary room; it must not open to the outside or sit on the entry wall.</p>
 *
 * <p>{@code roomDegrees}, {@code roomAdjacency} and
 * {@code reachableRoomIds} count both ROOM doors and passages as room edges.
 * The entry door is the only exterior edge. The stair is a sub-region of an
 * ordinary room, so it contributes no passage and no door.</p>
 */
public record DoorPlan(
        List<Door> doors,
        List<Passage> passages,
        Map<String, String> openRooms,
        Set<String> reachableRoomIds,
        Map<String, Integer> roomDegrees,
        Map<String, RoomType> roomTypes,
        Set<String> publicRoomIds,
        Set<String> privateRoomIds,
        CellSet doorWallCells,
        CellSet doorHeadCells,
        GridPos entryWallCell,
        BuildingShell shell, List<HallOpening> hallOpenings, List<ArcadeConnection> arcadeConnections) {

    /** One public-room graph edge, even when its structural wall has several crossings. */
    public record ArcadeConnection(String host, String room, CellSet columns) {}

    public DoorPlan(List<Door> doors, List<Passage> passages, Map<String, String> openRooms,
            Set<String> reachableRoomIds, Map<String, Integer> roomDegrees, Map<String, RoomType> roomTypes,
            Set<String> publicRoomIds, Set<String> privateRoomIds, CellSet doorWallCells, CellSet doorHeadCells,
            GridPos entryWallCell, BuildingShell shell) {
        this(doors, passages, openRooms, reachableRoomIds, roomDegrees, roomTypes, publicRoomIds,
                privateRoomIds, doorWallCells, doorHeadCells, entryWallCell, shell, List.of(), List.of());
    }

    public DoorPlan {
        Objects.requireNonNull(doors, "doors");
        Objects.requireNonNull(passages, "passages");
        Objects.requireNonNull(openRooms, "openRooms");
        Objects.requireNonNull(reachableRoomIds, "reachableRoomIds");
        Objects.requireNonNull(roomDegrees, "roomDegrees");
        Objects.requireNonNull(roomTypes, "roomTypes");
        Objects.requireNonNull(publicRoomIds, "publicRoomIds");
        Objects.requireNonNull(privateRoomIds, "privateRoomIds");
        Objects.requireNonNull(doorWallCells, "doorWallCells");
        Objects.requireNonNull(doorHeadCells, "doorHeadCells");
        Objects.requireNonNull(entryWallCell, "entryWallCell");
        Objects.requireNonNull(shell, "shell");

        doors = List.copyOf(doors);
        hallOpenings = List.copyOf(hallOpenings);
        arcadeConnections = List.copyOf(arcadeConnections);
        openRooms = Collections.unmodifiableMap(new TreeMap<>(openRooms));
        passages = passages.stream()
                .sorted(Comparator.comparingInt((Passage passage) -> passage.wallCell().x())
                        .thenComparingInt(passage -> passage.wallCell().y())
                        .thenComparingInt(passage -> passage.wallCell().z()))
                .toList();
        reachableRoomIds = Collections.unmodifiableSet(new TreeSet<>(reachableRoomIds));
        roomDegrees = Collections.unmodifiableMap(new TreeMap<>(roomDegrees));
        roomTypes = Collections.unmodifiableMap(new TreeMap<>(roomTypes));
        publicRoomIds = Collections.unmodifiableSet(new TreeSet<>(publicRoomIds));
        privateRoomIds = Collections.unmodifiableSet(new TreeSet<>(privateRoomIds));

        if (!Collections.disjoint(publicRoomIds, privateRoomIds)) {
            throw new IllegalArgumentException("a room cannot be both public and private");
        }
        Set<String> knownRooms = new TreeSet<>(publicRoomIds);
        knownRooms.addAll(privateRoomIds);
        if (!Collections.disjoint(openRooms.keySet(), publicRoomIds)
                || !Collections.disjoint(openRooms.keySet(), privateRoomIds)) {
            throw new IllegalArgumentException("an open room cannot be public or private");
        }
        for (Map.Entry<String, String> open : openRooms.entrySet()) {
            if (!knownRooms.contains(open.getValue())) {
                throw new IllegalArgumentException(
                        "open room " + open.getKey() + " points at unknown host "
                                + open.getValue());
            }
            if (openRooms.containsKey(open.getValue())) {
                throw new IllegalArgumentException(
                        "an open room cannot host another open room: " + open.getValue());
            }
        }
        knownRooms.addAll(openRooms.keySet());
        if (!knownRooms.equals(roomTypes.keySet())) {
            throw new IllegalArgumentException(
                    "roomTypes keys do not match the known room sets");
        }

        Set<GridPos> seenDoorWalls = new HashSet<>();
        for (Door door : doors) {
            if (!seenDoorWalls.add(door.wallCell())) {
                throw new IllegalArgumentException(
                        "only one door may occupy a wall cell: " + door.wallCell());
            }
        }
        Set<GridPos> seenPassageWalls = new HashSet<>();
        for (Passage passage : passages) {
            if (!seenPassageWalls.add(passage.wallCell())) {
                throw new IllegalArgumentException(
                        "only one passage may occupy a wall cell: " + passage.wallCell());
            }
        }
        CellSet passageWalls = cellsOf(passages.stream().map(Passage::wallCell).toList());
        if (!doorWallCells.intersection(passageWalls).isEmpty()) {
            throw new IllegalArgumentException("a wall cell cannot be both a door and a passage");
        }

        CellSet expectedWalls = cellsOf(doors.stream().map(Door::wallCell).toList());
        if (!expectedWalls.equals(doorWallCells)) {
            throw new IllegalArgumentException("doorWallCells does not match the door list");
        }
        CellSet expectedHeads = cellsOf(doors.stream().map(Door::headCell).toList());
        if (!expectedHeads.equals(doorHeadCells)) {
            throw new IllegalArgumentException("doorHeadCells does not match the door list");
        }

        List<Door> entries = doors.stream()
                .filter(door -> door.kind() == DoorKind.ENTRY)
                .toList();
        var openEntries = hallOpenings.stream().filter(HallOpening::entry).toList();
        if (entries.size() + openEntries.size() != 1) {
            throw new IllegalArgumentException(
                    "a door plan needs exactly one ENTRY door: " + entries.size());
        }
        Door entry = entries.isEmpty() ? null : entries.getFirst();
        String entryRoom = entry == null ? openEntries.getFirst().roomA() : entry.roomA();
        if (entry == null ? !openEntries.getFirst().columns().contains(entryWallCell.x(), entryWallCell.z())
                : !entry.wallCell().equals(entryWallCell)) {
            throw new IllegalArgumentException(
                    "entryWallCell " + entryWallCell + " is not in the entrance opening");
        }
        if (!publicRoomIds.contains(entryRoom)) {
            throw new IllegalArgumentException(
                    "ENTRY must start in a public room: " + entryRoom);
        }
        if (entry != null && !entry.exterior()) {
            throw new IllegalArgumentException("ENTRY door must be exterior");
        }

        for (Door door : doors) {
            if (door.kind() != DoorKind.ROOM) {
                continue;
            }
            if (!knownRooms.contains(door.roomA()) || !knownRooms.contains(door.roomB())) {
                throw new IllegalArgumentException(
                        "ROOM door connects an unknown room: " + door.roomA() + " -> "
                                + door.roomB());
            }
        }

        for (Passage passage : passages) {
            if (openRooms.containsKey(passage.roomA())
                    || openRooms.containsKey(passage.roomB())) {
                throw new IllegalArgumentException(
                        "a passage cannot open into an open room: " + passage.wallCell());
            }
        }

        validatePassages(shell, roomTypes, passages, entryWallCell);

        Map<String, Set<String>> adjacency = adjacencyOf(doors, passages, openRooms, hallOpenings, arcadeConnections);
        Set<String> derivedReachable = reachableFrom(entryRoom, adjacency);
        if (!derivedReachable.equals(reachableRoomIds)) {
            throw new IllegalArgumentException(
                    "reachableRoomIds does not match connectivity from the entry hall");
        }
        Map<String, Integer> expectedDegrees = new TreeMap<>();
        for (String roomId : knownRooms) {
            expectedDegrees.put(roomId, 0);
        }
        for (Door door : doors) {
            if (door.kind() == DoorKind.ROOM) {
                expectedDegrees.merge(door.roomA(), 1, Integer::sum);
                expectedDegrees.merge(door.roomB(), 1, Integer::sum);
            }
        }
        for (Passage passage : passages) {
            expectedDegrees.merge(passage.roomA(), 1, Integer::sum);
            expectedDegrees.merge(passage.roomB(), 1, Integer::sum);
        }
        for (Map.Entry<String, String> open : openRooms.entrySet()) {
            expectedDegrees.merge(open.getKey(), 1, Integer::sum);
            expectedDegrees.merge(open.getValue(), 1, Integer::sum);
        }
        CellSet claimed = doorWallCells.union(passageWalls);
        for (HallOpening opening : hallOpenings) {
            if (!opening.columns().difference(shell.wallCells()).isEmpty() || !opening.columns().intersection(claimed).isEmpty()
                    || !knownRooms.contains(opening.roomA()) || !opening.entry() && !knownRooms.contains(opening.roomB())) {
                throw new IllegalArgumentException("hall opening conflicts with a different wall or graph edge: " + opening);
            }
            claimed = claimed.union(opening.columns());
            if (!opening.entry()) {
                expectedDegrees.merge(opening.roomA(), 1, Integer::sum);
                expectedDegrees.merge(opening.roomB(), 1, Integer::sum);
            }
        }
        Set<Set<String>> arcadePairs = new HashSet<>();
        for (ArcadeConnection arcade : arcadeConnections) {
            if (arcade.host().equals(arcade.room()) || !publicRoomIds.contains(arcade.host())
                    || !publicRoomIds.contains(arcade.room()) || arcade.columns().isEmpty()
                    || !arcade.columns().difference(shell.wallCells()).isEmpty()
                    || !arcade.columns().intersection(claimed).isEmpty()
                    || !arcadePairs.add(Set.of(arcade.host(), arcade.room()))) {
                throw new IllegalArgumentException("arcade connection conflicts with a different wall or graph edge: " + arcade);
            }
            claimed = claimed.union(arcade.columns());
            expectedDegrees.merge(arcade.host(), 1, Integer::sum);
            expectedDegrees.merge(arcade.room(), 1, Integer::sum);
        }
        if (!expectedDegrees.equals(roomDegrees)) {
            throw new IllegalArgumentException(
                    "roomDegrees does not match the ROOM doors and passages");
        }
    }

    /**
     * Validates the geometry of passages against a shell. Package-visible tests
     * use this directly for negative cases without having to build a whole
     * DoorPlan.
     */
    public static void validatePassages(
            BuildingShell shell,
            Map<String, RoomType> roomTypes,
            List<Passage> passages,
            GridPos entryWallCell) {
        Objects.requireNonNull(shell, "shell");
        Objects.requireNonNull(roomTypes, "roomTypes");
        Objects.requireNonNull(passages, "passages");
        Objects.requireNonNull(entryWallCell, "entryWallCell");

        for (Passage passage : passages) {
            GridPos wall = passage.wallCell();
            if (wall.equals(entryWallCell)) {
                throw new IllegalArgumentException(
                        "a passage cannot occupy the entry wall cell " + wall);
            }
            if (!shell.wallCells().contains(wall.x(), wall.z())) {
                throw new IllegalArgumentException(
                        "passage wall " + wall + " is not a wall cell");
            }
            WallInfo info = shell.wallAt(wall).orElseThrow(
                    () -> new IllegalArgumentException(
                            "passage wall " + wall + " has no WallInfo"));
            if (!info.pos().equals(wall)) {
                throw new IllegalArgumentException(
                        "passage wall " + wall + " does not match WallInfo pos " + info.pos());
            }

            if (info.exterior()) {
                throw new IllegalArgumentException(
                        "a passage cannot open through an exterior wall " + wall);
            }
            if (info.shaftAdjacent()) {
                throw new IllegalArgumentException(
                        "a passage cannot sit next to the stair shaft " + wall);
            }
            if (info.entryDoorWall()) {
                throw new IllegalArgumentException(
                        "a passage cannot occupy the entry-door wall " + wall);
            }
            if (info.roomIds().size() != 2) {
                throw new IllegalArgumentException(
                        "a passage wall must touch exactly two rooms " + wall
                                + " but touches " + info.roomIds());
            }
            if (!info.roomIds().equals(Set.of(passage.roomA(), passage.roomB()))) {
                throw new IllegalArgumentException(
                        "passage rooms " + Set.of(passage.roomA(), passage.roomB())
                                + " do not match wall rooms " + info.roomIds()
                                + " at " + wall);
            }
            RoomType typeA = requireType(roomTypes, passage.roomA());
            RoomType typeB = requireType(roomTypes, passage.roomB());
            int circulation = (isCirculation(typeA) ? 1 : 0)
                    + (isCirculation(typeB) ? 1 : 0);
            if (circulation != 1) {
                throw new IllegalArgumentException(
                        "a passage needs exactly one corridor side: "
                                + passage.roomA() + "=" + typeA + ", "
                                + passage.roomB() + "=" + typeB);
            }
            if (!shell.floorCells().contains(passage.plusCell().x(), passage.plusCell().z())
                    || !shell.floorCells().contains(
                            passage.minusCell().x(), passage.minusCell().z())) {
                throw new IllegalArgumentException(
                        "both sides of passage wall " + wall + " must have floor");
            }
        }
    }

    /** Room-to-room adjacency through doors and open connections. */
    public Map<String, Set<String>> roomAdjacency() {
        return immutableAdjacency(adjacencyOf(doors, passages, openRooms, hallOpenings, arcadeConnections));
    }

    /** The passage at a wall cell, if any. */
    public Optional<Passage> passageAt(GridPos wallCell) {
        Objects.requireNonNull(wallCell, "wallCell");
        return passageAt(passages, wallCell);
    }

    /** Passages touching {@code roomId}, sorted by wall cell. */
    public List<Passage> passagesForRoom(String roomId) {
        Objects.requireNonNull(roomId, "roomId");
        return passages.stream()
                .filter(passage -> passage.connects(roomId))
                .toList();
    }

    /** Wall cells occupied by passages; doors are not included. */
    public CellSet passageWallCells() {
        return cellsOf(passages.stream().map(Passage::wallCell).toList());
    }

    /** Second opening cell of every passage. */
    public CellSet passageHeadCells() {
        return cellsOf(passages.stream().map(Passage::headCell).toList());
    }

    private static Optional<Passage> passageAt(List<Passage> passages, GridPos wallCell) {
        return passages.stream()
                .filter(passage -> passage.wallCell().equals(wallCell))
                .findFirst();
    }

    private static boolean isCirculation(RoomType type) {
        return type == RoomType.CORRIDOR;
    }

    private static RoomType requireType(Map<String, RoomType> roomTypes, String roomId) {
        RoomType type = roomTypes.get(roomId);
        if (type == null) {
            throw new IllegalArgumentException("passage references unknown room: " + roomId);
        }
        return type;
    }

    private static Map<String, Set<String>> adjacencyOf(
            List<Door> doors,
            List<Passage> passages,
            Map<String, String> openRooms, List<HallOpening> hallOpenings, List<ArcadeConnection> arcades) {
        Map<String, Set<String>> adjacency = new TreeMap<>();
        for (Door door : doors) {
            if (door.kind() != DoorKind.ROOM) {
                continue;
            }
            connect(adjacency, door.roomA(), door.roomB());
        }
        for (Passage passage : passages) {
            connect(adjacency, passage.roomA(), passage.roomB());
        }
        for (Map.Entry<String, String> open : openRooms.entrySet()) {
            connect(adjacency, open.getKey(), open.getValue());
        }
        for (HallOpening opening : hallOpenings) if (!opening.entry()) connect(adjacency, opening.roomA(), opening.roomB());
        for (ArcadeConnection arcade : arcades) connect(adjacency, arcade.host(), arcade.room());
        return adjacency;
    }

    private static Map<String, Set<String>> immutableAdjacency(
            Map<String, Set<String>> adjacency) {
        Map<String, Set<String>> immutable = new TreeMap<>();
        for (Map.Entry<String, Set<String>> entry : adjacency.entrySet()) {
            immutable.put(
                    entry.getKey(),
                    Collections.unmodifiableSet(new TreeSet<>(entry.getValue())));
        }
        return Collections.unmodifiableMap(immutable);
    }

    private static void connect(Map<String, Set<String>> adjacency, String a, String b) {
        adjacency.computeIfAbsent(a, key -> new TreeSet<>()).add(b);
        adjacency.computeIfAbsent(b, key -> new TreeSet<>()).add(a);
    }

    private static Set<String> reachableFrom(String start, Map<String, Set<String>> adjacency) {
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

    private static CellSet cellsOf(List<GridPos> positions) {
        CellSet.Builder builder = CellSet.builder();
        for (GridPos pos : positions) {
            builder.add(new RectInt(pos.x(), pos.x() + 1, pos.z(), pos.z() + 1));
        }
        return builder.build();
    }
}
