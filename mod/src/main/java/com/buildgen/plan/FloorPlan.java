package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Immutable room layout for one floor under the clear-space-plus-wall-band
 * contract. Each room owns its clear cells {@code R}; its envelope
 * {@code E = R + 1-cell 4-neighbour dilation} is the structural footprint of
 * that room. The floor derives:
 *
 * <ul>
 *   <li>{@code structuralCells = union(E)} — clear cells plus every wall band;</li>
 *   <li>{@code floorCells = union(R)} — cells that receive a floor;</li>
 *   <li>{@code wallCells = structuralCells - floorCells} — the wall complement.</li>
 * </ul>
 *
 * <p>The constructor enforces what a committed floor must satisfy: clear cells
 * are pairwise disjoint and inside the allowed footprint, and protected cells
 * do not intersect any clear cell. The wall band may extend outside the footprint.
 * Protected cells may live in the wall band.</p>
 */
public final class FloorPlan {
    private final int level;
    private final int floorY;
    private final CellSet allowedFootprint;
    private final List<RoomPlan> rooms;
    private final List<AnnexPlan> annexes;
    private final CellSet protectedCells;
    private volatile CellSet floorCells;
    private volatile CellSet structuralCells;
    private volatile CellSet wallCells;

    public FloorPlan(
            int level,
            int floorY,
            CellSet allowedFootprint,
            List<RoomPlan> rooms,
            CellSet protectedCells) {
        this(level, floorY, allowedFootprint, rooms, protectedCells, List.of());
    }

    FloorPlan(
            int level,
            int floorY,
            CellSet allowedFootprint,
            List<RoomPlan> rooms,
            CellSet protectedCells,
            List<AnnexPlan> annexes) {
        if (level < 0) {
            throw new IllegalArgumentException("level must be >= 0: " + level);
        }
        Objects.requireNonNull(allowedFootprint, "allowedFootprint");
        if (allowedFootprint.isEmpty()) {
            throw new IllegalArgumentException("allowedFootprint must not be empty");
        }
        Objects.requireNonNull(rooms, "rooms");
        Objects.requireNonNull(protectedCells, "protectedCells");
        Objects.requireNonNull(annexes, "annexes");

        List<RoomPlan> roomList = List.copyOf(rooms);
        Set<String> ids = new HashSet<>();
        for (RoomPlan room : roomList) {
            if (!ids.add(room.id())) {
                throw new IllegalArgumentException("duplicate room id: " + room.id());
            }
            requireInside(room.cells(), allowedFootprint, "room " + room.id() + " cells");
            requireInside(room.reservedCells(), allowedFootprint,
                    "room " + room.id() + " reservedCells");
        }
        RectInt[] roomBounds = new RectInt[roomList.size()];
        for (int i = 0; i < roomList.size(); i++) {
            roomBounds[i] = roomList.get(i).bounds().orElse(null);
        }
        for (int i = 0; i < roomList.size(); i++) {
            RectInt bi = roomBounds[i];
            for (int j = i + 1; j < roomList.size(); j++) {
                RectInt bj = roomBounds[j];
                if (bi != null && bj != null && !bi.intersects(bj)) {
                    continue;
                }
                RoomPlan a = roomList.get(i);
                RoomPlan b = roomList.get(j);
                if (!a.cells().intersection(b.cells()).isEmpty()) {
                    throw new IllegalArgumentException(
                            "rooms overlap: " + a.id() + " and " + b.id());
                }
            }
        }
        // Two public-space rooms that share a clear-cell edge are open to each
        // other automatically: no wall band is generated between them. The
        // explicit openRoomIds are still recorded so door/route stages see the
        // same wall-free edge.
        List<RoomPlan> joined = new ArrayList<>(roomList);
        for (int i = 0; i < joined.size(); i++) {
            RoomPlan a = joined.get(i);
            if (!a.spec().publicSpace()) {
                continue;
            }
            RectInt bi = roomBounds[i];
            for (int j = i + 1; j < joined.size(); j++) {
                RoomPlan b = joined.get(j);
                RectInt bj = roomBounds[j];
                if (!b.spec().publicSpace()
                        || (bi != null && bj != null && !boundsTouch(bi, bj))
                        || !sharesEdge(a.cells(), b.cells())) {
                    continue;
                }
                joined.set(i, joined.get(i).withOpenRoom(b.id()));
                joined.set(j, joined.get(j).withOpenRoom(a.id()));
                a = joined.get(i);
            }
        }
        roomList = List.copyOf(joined);
        for (int i = 0; i < roomList.size(); i++) {
            RectInt bi = roomBounds[i];
            for (int j = i + 1; j < roomList.size(); j++) {
                RectInt bj = roomBounds[j];
                if (bi != null && bj != null && !boundsTouch(bi, bj)) {
                    continue;
                }
                RoomPlan a = roomList.get(i);
                RoomPlan b = roomList.get(j);
                if (sharesEdge(a.cells(), b.cells())
                        && !(a.openRoomIds().contains(b.id())
                                && b.openRoomIds().contains(a.id()))) {
                    throw new IllegalArgumentException("rooms " + a.id() + " and " + b.id()
                            + " share a clear-cell edge without a wall band");
                }
            }
        }
        Map<String, RoomPlan> byId = new HashMap<>();
        for (RoomPlan room : roomList) {
            byId.put(room.id(), room);
        }
        for (RoomPlan room : roomList) {
            for (String openId : room.openRoomIds()) {
                RoomPlan openRoom = byId.get(openId);
                if (openRoom == null) {
                    throw new IllegalArgumentException("room " + room.id()
                            + " is open to unknown room " + openId);
                }
                if (!openRoom.openRoomIds().contains(room.id())) {
                    throw new IllegalArgumentException("open edge must be declared on both rooms: "
                            + room.id() + " -> " + openId);
                }
                if (!room.spec().publicSpace()
                        || !openRoom.spec().publicSpace()) {
                    throw new IllegalArgumentException(
                            "open rooms " + room.id() + " and " + openRoom.id()
                                    + " must both be public-space room types");
                }
                CellSet band = ringOf(room.cells());
                if (band.intersection(openRoom.cells()).isEmpty()) {
                    throw new IllegalArgumentException("open rooms " + room.id() + " and "
                            + openId + " do not share a clear-cell edge");
                }
            }
        }
        // Clear cells are checked against allowedFootprint above. The wall band is
        // deliberately allowed one cell outside: a room at the site edge still needs
        // its outer wall, and rejecting it makes edge bites impossible.
        for (RoomPlan room : roomList) {
            if (!room.cells().intersection(protectedCells).isEmpty()) {
                throw new IllegalArgumentException(
                        "protectedCells intersect room " + room.id());
            }
        }
        List<AnnexPlan> annexList = List.copyOf(annexes);
        for (AnnexPlan annex : annexList) {
            if (!ids.add(annex.room().id())) {
                throw new IllegalArgumentException("duplicate floor id: " + annex.room().id());
            }
        }

        this.level = level;
        this.floorY = floorY;
        this.allowedFootprint = allowedFootprint;
        this.rooms = roomList;
        this.annexes = annexList;
        this.protectedCells = protectedCells;
    }

    private static void requireInside(CellSet cells, CellSet allowedFootprint, String label) {
        CellSet outside = cells.difference(allowedFootprint);
        if (!outside.isEmpty()) {
            throw new IllegalArgumentException(
                    label + " must stay inside allowedFootprint: " + outside.size()
                            + " cell(s) outside, first " + outside.iterator().next());
        }
    }

    /**
     * Returns the one-cell 4-neighbour ring around {@code cells} (never the
     * cells themselves). Two rooms that are open to each other must touch along
     * this ring, which is also why no wall cell exists between them.
     */
    static CellSet ringOf(CellSet cells) {
        return cells.ring4();
    }

    /** True when two clear-cell sets touch along at least one shared edge. */
    static boolean sharesEdge(CellSet a, CellSet b) {
        for (CellSet.Cell cell : a) {
            for (com.buildgen.geom.Side side : com.buildgen.geom.Side.values()) {
                if (b.contains(cell.x() + side.dx(), cell.z() + side.dz())) {
                    return true;
                }
            }
        }
        return false;
    }

    public int level() {
        return level;
    }

    public int floorY() {
        return floorY;
    }

    public CellSet allowedFootprint() {
        return allowedFootprint;
    }

    public List<RoomPlan> rooms() {
        return rooms;
    }

    /**
     * Annex rooms belonging to this same floor and using the same
     * {@link RoomPlan} model, kept outside the clear-room set so they never
     * enter the host door graph, room statistics or ordinary roof envelope.
     */
    public List<RoomPlan> annexes() {
        return annexes.stream().map(AnnexPlan::room).toList();
    }

    List<AnnexPlan> annexPlans() {
        return annexes;
    }

    FloorPlan finishAnnex(AnnexPlan previous,AnnexPlan next){
        if(!previous.rectangle().equals(next.rectangle()) || !previous.room().id().equals(next.room().id()))
            throw new IllegalArgumentException("Annex moved after layout");
        var updated=new ArrayList<>(annexes);
        updated.set(updated.indexOf(previous),next);
        return new FloorPlan(level,floorY,allowedFootprint,rooms,protectedCells,updated);
    }

    /** Returns a new floor with one annex appended; this instance is unchanged. */
    FloorPlan addAnnex(AnnexPlan annex) {
        Objects.requireNonNull(annex, "annex");
        List<AnnexPlan> next = new ArrayList<>(annexes);
        next.add(annex);
        return new FloorPlan(level, floorY, allowedFootprint, rooms, protectedCells, next);
    }

    public CellSet protectedCells() {
        return protectedCells;
    }

    /**
     * Structural projection: the union of every room envelope, i.e. clear
     * cells plus their one-cell wall bands. This is the correct input for
     * upper-floor coverage, roof bases and enclosed-void checks.
     */
    public CellSet structuralCells() {
        CellSet result = structuralCells;
        if (result == null) {
            // Four-neighbour dilation distributes over the union of clear cells.
            result = floorCells().dilate4();
            structuralCells = result;
        }
        return result;
    }

    /** Cells that receive a floor: the union of room clear cells. */
    public CellSet floorCells() {
        CellSet result = floorCells;
        if (result == null) {
            if (rooms.size() == 1) {
                result = rooms.getFirst().cells();
            } else {
                CellSet.Builder builder = CellSet.builder();
                for (RoomPlan room : rooms) {
                    for (RectInt row : room.cells().rectangles()) {
                        builder.add(row);
                    }
                }
                result = builder.build();
            }
            floorCells = result;
        }
        return result;
    }

    /** Wall cells are exactly the structural complement of the floor cells. */
    public CellSet wallCells() {
        CellSet result = wallCells;
        if (result == null) {
            result = structuralCells().difference(floorCells());
            wallCells = result;
        }
        return result;
    }

    public Optional<RoomPlan> roomById(String id) {
        Objects.requireNonNull(id, "id");
        for (RoomPlan room : rooms) {
            if (room.id().equals(id)) {
                return Optional.of(room);
            }
        }
        return Optional.empty();
    }

    /** Returns a new floor with the room appended; this instance is unchanged. */
    public FloorPlan addRoom(RoomPlan room) {
        Objects.requireNonNull(room, "room");
        List<RoomPlan> next = new ArrayList<>(rooms);
        next.add(room);
        return new FloorPlan(level, floorY, allowedFootprint, next, protectedCells, annexes);
    }

    /** Returns a new floor with the same-id room replaced; this instance is unchanged. */
    public FloorPlan replaceRoom(RoomPlan room) {
        Objects.requireNonNull(room, "room");
        List<RoomPlan> next = new ArrayList<>(rooms);
        for (int i = 0; i < next.size(); i++) {
            if (next.get(i).id().equals(room.id())) {
                next.set(i, room);
                return new FloorPlan(level, floorY, allowedFootprint, next, protectedCells, annexes);
            }
        }
        throw new IllegalArgumentException("room not found: " + room.id());
    }

    @Override
    public boolean equals(Object object) {
        if (this == object) {
            return true;
        }
        if (!(object instanceof FloorPlan other)) {
            return false;
        }
        return level == other.level
                && floorY == other.floorY
                && allowedFootprint.equals(other.allowedFootprint)
                && rooms.equals(other.rooms)
                && protectedCells.equals(other.protectedCells)
                && annexes.equals(other.annexes);
    }

    @Override
    public int hashCode() {
        return Objects.hash(level, floorY, allowedFootprint, rooms, protectedCells, annexes);
    }

    private static boolean boundsTouch(RectInt a, RectInt b) {
        return a.x0() <= b.x1() && b.x0() <= a.x1()
                && a.z0() <= b.z1() && b.z0() <= a.z1();
    }

    @Override
    public String toString() {
        return "FloorPlan{level=" + level
                + ", floorY=" + floorY
                + ", rooms=" + rooms.size()
                + ", annexes=" + annexes.size()
                + '}';
    }
}
