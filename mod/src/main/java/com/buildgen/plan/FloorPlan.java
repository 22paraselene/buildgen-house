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
 * are pairwise disjoint, every clear cell and every envelope cell is inside the
 * allowed footprint, and protected cells do not intersect any clear cell.
 * Protected cells may live in the wall band.</p>
 */
public final class FloorPlan {
    private final int level;
    private final int floorY;
    private final CellSet allowedFootprint;
    private final List<RoomPlan> rooms;
    private final CellSet protectedCells;
    private final boolean allowOutsideEnvelope;

    public FloorPlan(
            int level,
            int floorY,
            CellSet allowedFootprint,
            List<RoomPlan> rooms,
            CellSet protectedCells) {
        this(level, floorY, allowedFootprint, rooms, protectedCells, false);
    }

    public FloorPlan(
            int level,
            int floorY,
            CellSet allowedFootprint,
            List<RoomPlan> rooms,
            CellSet protectedCells,
            boolean allowOutsideEnvelope) {
        if (level < 0) {
            throw new IllegalArgumentException("level must be >= 0: " + level);
        }
        Objects.requireNonNull(allowedFootprint, "allowedFootprint");
        if (allowedFootprint.isEmpty()) {
            throw new IllegalArgumentException("allowedFootprint must not be empty");
        }
        Objects.requireNonNull(rooms, "rooms");
        Objects.requireNonNull(protectedCells, "protectedCells");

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
        for (int i = 0; i < roomList.size(); i++) {
            for (int j = i + 1; j < roomList.size(); j++) {
                RoomPlan a = roomList.get(i);
                RoomPlan b = roomList.get(j);
                if (!a.cells().intersection(b.cells()).isEmpty()) {
                    throw new IllegalArgumentException(
                            "rooms overlap: " + a.id() + " and " + b.id());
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
                CellSet band = ringOf(room.cells());
                if (band.intersection(openRoom.cells()).isEmpty()) {
                    throw new IllegalArgumentException("open rooms " + room.id() + " and "
                            + openId + " do not share a clear-cell edge");
                }
            }
        }
        CellSet structural = unionEnvelopes(roomList);
        if (!allowOutsideEnvelope) {
            requireInside(structural, allowedFootprint, "structuralCells");
        }
        for (RoomPlan room : roomList) {
            if (!room.cells().intersection(protectedCells).isEmpty()) {
                throw new IllegalArgumentException(
                        "protectedCells intersect room " + room.id());
            }
        }

        this.level = level;
        this.floorY = floorY;
        this.allowedFootprint = allowedFootprint;
        this.rooms = roomList;
        this.protectedCells = protectedCells;
        this.allowOutsideEnvelope = allowOutsideEnvelope;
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
        CellSet.Builder builder = CellSet.builder();
        for (CellSet.Cell cell : cells) {
            for (com.buildgen.geom.Side side : com.buildgen.geom.Side.values()) {
                int x = cell.x() + side.dx();
                int z = cell.z() + side.dz();
                if (!cells.contains(x, z)) {
                    builder.add(new RectInt(x, x + 1, z, z + 1));
                }
            }
        }
        return builder.build();
    }

    private static CellSet unionEnvelopes(List<RoomPlan> rooms) {
        CellSet result = CellSet.builder().build();
        for (RoomPlan room : rooms) {
            result = result.union(room.envelopeCells());
        }
        return result;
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

    public CellSet protectedCells() {
        return protectedCells;
    }

    /** Planner builds may grow a wall band past the site while searching. */
    public boolean allowsOutsideEnvelope() {
        return allowOutsideEnvelope;
    }

    /**
     * Structural projection: the union of every room envelope, i.e. clear
     * cells plus their one-cell wall bands. This is the correct input for
     * upper-floor coverage, roof bases and enclosed-void checks.
     */
    public CellSet structuralCells() {
        return unionEnvelopes(rooms);
    }

    /** Cells that receive a floor: the union of room clear cells. */
    public CellSet floorCells() {
        CellSet result = CellSet.builder().build();
        for (RoomPlan room : rooms) {
            result = result.union(room.cells());
        }
        return result;
    }

    /** Wall cells are exactly the structural complement of the floor cells. */
    public CellSet wallCells() {
        return structuralCells().difference(floorCells());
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
        return new FloorPlan(level, floorY, allowedFootprint, next, protectedCells);
    }

    /** Returns a new floor with the same-id room replaced; this instance is unchanged. */
    public FloorPlan replaceRoom(RoomPlan room) {
        Objects.requireNonNull(room, "room");
        List<RoomPlan> next = new ArrayList<>(rooms);
        for (int i = 0; i < next.size(); i++) {
            if (next.get(i).id().equals(room.id())) {
                next.set(i, room);
                return new FloorPlan(level, floorY, allowedFootprint, next, protectedCells);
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
                && protectedCells.equals(other.protectedCells);
    }

    @Override
    public int hashCode() {
        return Objects.hash(level, floorY, allowedFootprint, rooms, protectedCells);
    }

    @Override
    public String toString() {
        return "FloorPlan{level=" + level
                + ", floorY=" + floorY
                + ", rooms=" + rooms.size()
                + '}';
    }
}