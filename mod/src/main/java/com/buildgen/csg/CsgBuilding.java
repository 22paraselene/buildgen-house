package com.buildgen.csg;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.FloorPlan;
import com.buildgen.plan.GroundFloorPlan;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A CSG room assembly for one floor: every room contributes its solid box and
 * its net-space air box; rooms are unioned first and the union of all air is
 * subtracted once. That ordering is what keeps a shared wall at one cell — two
 * adjacent room boxes overlap on exactly the shared column — and what removes
 * the wall on an open edge (the neighbour's clear cells sit inside one envelope
 * and are subtracted as air).
 *
 * <p>{@link #withOpening(CsgOpening)} subtracts a door/window hole from the
 * already built solid and adds the same cells to the air volume. A hole must
 * lie fully inside the solid, must not overlap net air, and must stay between
 * the floor and ceiling rows.</p>
 */
public final class CsgBuilding {
    private final int floorY;
    private final List<CsgRoomSolid> rooms;
    private final List<CsgOpening> openings;
    private final CsgVolume solid;
    private final CsgVolume air;

    private CsgBuilding(
            int floorY,
            List<CsgRoomSolid> rooms,
            List<CsgOpening> openings) {
        this.floorY = floorY;
        this.rooms = rooms;
        this.openings = openings;

        int ceilingY = ceilingYOf(floorY);
        CsgVolume.Builder solidBuilder = CsgVolume.builder();
        CsgVolume.Builder airBuilder = CsgVolume.builder();
        for (CsgRoomSolid room : rooms) {
            for (CsgBox box : room.solidBoxes()) {
                solidBuilder.add(box);
            }
            for (CsgBox box : room.airBoxes()) {
                airBuilder.add(box);
            }
        }
        CsgVolume solidUnion = solidBuilder.build();
        CsgVolume airUnion = airBuilder.build();

        CsgVolume.Builder openingBuilder = CsgVolume.builder();
        for (CsgOpening opening : openings) {
            checkOpening(opening, floorY, ceilingY, solidUnion, airUnion);
            openingBuilder.add(opening.volume());
        }
        CsgVolume openingVolume = openingBuilder.build();

        this.solid = solidUnion.subtract(airUnion).subtract(openingVolume);
        this.air = airUnion.union(openingVolume);
    }

    public static CsgBuilding of(GroundFloorPlan plan) {
        Objects.requireNonNull(plan, "plan");
        return of(plan.floor());
    }

    public static CsgBuilding of(FloorPlan floor) {
        Objects.requireNonNull(floor, "floor");
        List<CsgRoomSolid> rooms = new ArrayList<>();
        for (var room : floor.rooms()) {
            rooms.add(CsgRoomSolid.of(room, floor.floorY()));
        }
        return new CsgBuilding(floor.floorY(), List.copyOf(rooms), List.of());
    }

    private static void checkOpening(
            CsgOpening opening,
            int floorY,
            int ceilingY,
            CsgVolume solid,
            CsgVolume air) {
        CsgBox box = opening.volume();
        if (box.y0() < floorY + 1 || box.y1() > ceilingY) {
            throw new IllegalArgumentException(
                    "opening " + opening.kind() + " " + box
                            + " would cut a floor or ceiling row; allowed y is "
                            + (floorY + 1) + ".." + ceilingY);
        }
        CsgVolume hole = CsgVolume.of(box);
        CsgVolume outside = hole.subtract(solid);
        if (!outside.isEmpty()) {
            throw new IllegalArgumentException(
                    "opening " + opening.kind() + " at " + box
                            + " is not fully inside a room solid: " + outside.size()
                            + " cell(s) outside");
        }
        CsgVolume overAir = hole.intersection(air);
        if (!overAir.isEmpty()) {
            throw new IllegalArgumentException(
                    "opening " + opening.kind() + " at " + box
                            + " overlaps net air: " + overAir.size() + " cell(s)");
        }
    }

    private static int ceilingYOf(int floorY) {
        return floorY + CsgRoomSolid.FLOOR_RISE;
    }

    public CsgBuilding withOpening(CsgOpening opening) {
        Objects.requireNonNull(opening, "opening");
        List<CsgOpening> next = new ArrayList<>(openings);
        next.add(opening);
        return new CsgBuilding(floorY, rooms, List.copyOf(next));
    }

    public int floorY() {
        return floorY;
    }

    public int ceilingY() {
        return ceilingYOf(floorY);
    }

    public List<CsgRoomSolid> rooms() {
        return rooms;
    }

    public List<CsgOpening> openings() {
        return openings;
    }

    public CsgVolume solid() {
        return solid;
    }

    public CsgVolume air() {
        return air;
    }

    public CellSet solidAtY(int y) {
        return solid.sliceY(y);
    }

    public CellSet airAtY(int y) {
        return air.sliceY(y);
    }

    /** Cells occupied by solid on any net-space row, i.e. the wall band columns. */
    public CellSet wallColumns() {
        CellSet.Builder builder = CellSet.builder();
        for (CsgCell cell : solid) {
            if (cell.y() > floorY && cell.y() < ceilingY()) {
                builder.add(new RectInt(cell.x(), cell.x() + 1, cell.z(), cell.z() + 1));
            }
        }
        return builder.build();
    }

    public CellSet solidXZ() {
        return solid.xzProjection();
    }

    public CellSet airXZ() {
        return air.xzProjection();
    }
}