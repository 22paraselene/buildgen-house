package com.buildgen.csg;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.RoomPlan;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * One room's solid and air before any opening is subtracted.
 *
 * <p>Vertical convention: {@code floorRise = 5} means the floor row at
 * {@code floorY} plus four clear rows plus the ceiling row at
 * {@code floorY + floorRise}. The solid is therefore
 * {@code [floorY, floorY + floorRise + 1)} and the air is
 * {@code [floorY + 1, floorY + clearHeight + 1)}; subtracting air leaves one
 * floor row and one ceiling row. Read as inclusive ranges (as the room brief
 * states them) those are {@code floorY..floorY+floorRise} and
 * {@code floorY+1..floorY+clearHeight}.</p>
 *
 * <p>Horizontal convention: a rectangular room becomes exactly one solid box,
 * the clear rectangle grown by one cell on every side. A room with template
 * open-air cells also keeps its full outer box: the authored void is
 * subtracted as air, not treated as an outdoor bite. Other carved (L/T) rooms
 * keep the true one-cell 4-neighbour envelope as row boxes plus their four
 * rectangle-corner columns. For a rectangle both forms are the same volume,
 * which is why the single-box fast path is safe.</p>
 */
public final class CsgRoomSolid {
    /** Storey height in rows, including the floor slab. */
    public static final int FLOOR_RISE = 5;
    /** Free interior rows above the floor slab. */
    public static final int CLEAR_HEIGHT = 4;

    private final String roomId;
    private final boolean rectangular;
    private final List<CsgBox> solidBoxes;
    private final List<CsgBox> airBoxes;
    private final CsgVolume solid;
    private final CsgVolume air;

    private CsgRoomSolid(
            String roomId,
            boolean rectangular,
            List<CsgBox> solidBoxes,
            List<CsgBox> airBoxes,
            CsgVolume solid,
            CsgVolume air) {
        this.roomId = roomId;
        this.rectangular = rectangular;
        this.solidBoxes = solidBoxes;
        this.airBoxes = airBoxes;
        this.solid = solid;
        this.air = air;
    }

    public static CsgRoomSolid of(RoomPlan room, int floorY) {
        Objects.requireNonNull(room, "room");
        RectInt bounds = room.bounds().orElseThrow(
                () -> new IllegalArgumentException("room has no bounds: " + room.id()));
        RectInt cube = room.projectionCube();
        int ceilingY = floorY + FLOOR_RISE;
        int solidTop = ceilingY + 1;
        int airTop = floorY + CLEAR_HEIGHT + 1;

        CellSet openAir = room.openAirCells();
        // A template void is an intentional hole inside the wall rectangle, not
        // an outdoor bite: the room still owns its full outer cube, then air is
        // subtracted at the floor opening.
        boolean rectangular = room.cells().size() == bounds.area() || !openAir.isEmpty();
        List<CsgBox> solidBoxes = new ArrayList<>();
        if (rectangular) {
            solidBoxes.add(new CsgBox(
                    cube.x0(), cube.x1(), floorY, solidTop, cube.z0(), cube.z1()));
        } else {
            for (RectInt run : room.envelopeCells().rectangles()) {
                solidBoxes.add(new CsgBox(
                        run.x0(), run.x1(), floorY, solidTop, run.z0(), run.z1()));
            }
            for (CellSet.Cell corner : RoomPlan.cornerCellsOf(room.cells())) {
                solidBoxes.add(new CsgBox(
                        corner.x(), corner.x() + 1, floorY, solidTop,
                        corner.z(), corner.z() + 1));
            }
        }

        List<CsgBox> airBoxes = new ArrayList<>();
        for (RectInt run : room.cells().rectangles()) {
            airBoxes.add(new CsgBox(
                    run.x0(), run.x1(), floorY + 1, airTop, run.z0(), run.z1()));
        }
        if (!openAir.isEmpty()) {
            // Ground rooms open their ceiling row; the upper ring opens its floor row.
            boolean ceilingAperture = openAir.difference(room.cells()).isEmpty();
            for (RectInt run : openAir.rectangles()) {
                airBoxes.add(new CsgBox(run.x0(), run.x1(),
                        ceilingAperture ? ceilingY : floorY,
                        ceilingAperture ? ceilingY + 1 : airTop,
                        run.z0(), run.z1()));
            }
        }

        CsgVolume.Builder solid = CsgVolume.builder();
        for (CsgBox box : solidBoxes) {
            solid.add(box);
        }
        CsgVolume.Builder air = CsgVolume.builder();
        for (CsgBox box : airBoxes) {
            air.add(box);
        }
        return new CsgRoomSolid(
                room.id(),
                rectangular,
                List.copyOf(solidBoxes),
                List.copyOf(airBoxes),
                solid.build(),
                air.build());
    }

    public String roomId() {
        return roomId;
    }

    /** True when the room's clear cells fill their bounds, so the solid is one box. */
    public boolean rectangular() {
        return rectangular;
    }

    public List<CsgBox> solidBoxes() {
        return solidBoxes;
    }

    public List<CsgBox> airBoxes() {
        return airBoxes;
    }

    public CsgVolume solid() {
        return solid;
    }

    public CsgVolume air() {
        return air;
    }
}
