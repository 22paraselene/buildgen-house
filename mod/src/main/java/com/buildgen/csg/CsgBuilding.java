package com.buildgen.csg;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.FloorPlan;
import com.buildgen.plan.GroundFloorPlan;
import com.buildgen.plan.UpperFloorPlan;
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
 *
 * <p>{@link #withSlabOpening(CsgOpening)} is the stair/atrium path: it may
 * consume the floor or ceiling row, because a shaft joins two storeys there.
 * It is deliberately a separate method so a door or window can never cut a
 * slab by accident.</p>
 */
public final class CsgBuilding {
    private final int floorY;
    private final List<CsgRoomSolid> rooms;
    private final List<CsgBox> extraSolidBoxes;
    private final List<CsgBox> extraAirBoxes;
    private final List<CsgOpening> openings;
    private final List<CsgOpening> slabOpenings;
    private final CsgVolume solid;
    private final CsgVolume air;

    private CsgBuilding(
            int floorY,
            List<CsgRoomSolid> rooms,
            List<CsgBox> extraSolidBoxes,
            List<CsgBox> extraAirBoxes,
            List<CsgOpening> openings,
            List<CsgOpening> slabOpenings) {
        this.floorY = floorY;
        this.rooms = rooms;
        this.extraSolidBoxes = extraSolidBoxes;
        this.extraAirBoxes = extraAirBoxes;
        this.openings = openings;
        this.slabOpenings = slabOpenings;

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
        for (CsgBox box : extraSolidBoxes) {
            solidBuilder.add(box);
        }
        for (CsgBox box : extraAirBoxes) {
            airBuilder.add(box);
        }
        CsgVolume solidUnion = solidBuilder.build();
        CsgVolume airUnion = airBuilder.build();

        CsgVolume.Builder openingBuilder = CsgVolume.builder();
        for (CsgOpening opening : openings) {
            checkOpening(opening, floorY, ceilingY, solidUnion, airUnion);
            openingBuilder.add(opening.volume());
        }
        for (CsgOpening opening : slabOpenings) {
            checkSlabOpening(opening, floorY, ceilingY, solidUnion, airUnion);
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
        return new CsgBuilding(
                floor.floorY(), List.copyOf(rooms), List.of(), List.of(), List.of(), List.of());
    }

    /**
     * Builds a 2F body from the upper room plan plus the stair core.
     *
     * <p>The core envelope is solid on every row, and the core clear cells are
     * air except the spiral center column. The exit landing stays solid on the
     * floor row because it is walked on; it is air on the clear rows above.</p>
     */
    public static CsgBuilding ofUpper(UpperFloorPlan upper) {
        Objects.requireNonNull(upper, "upper");
        List<CsgRoomSolid> rooms = new ArrayList<>();
        for (var room : upper.rooms().rooms()) {
            rooms.add(CsgRoomSolid.of(room, upper.floorY()));
        }

        int ceilingY = ceilingYOf(upper.floorY());
        int airTop = upper.floorY() + CsgRoomSolid.CLEAR_HEIGHT + 1;
        CellSet extraSolid = upper.structuralCells()
                .difference(upper.rooms().structuralCells())
                .difference(upper.openAirCells());
        CellSet extraAir = upper.stairCoreCells().difference(upper.centerColumn());
        List<CsgBox> extraSolidBoxes = new ArrayList<>();
        for (RectInt run : extraSolid.rectangles()) {
            extraSolidBoxes.add(new CsgBox(
                    run.x0(), run.x1(), upper.floorY(), ceilingY + 1,
                    run.z0(), run.z1()));
        }
        List<CsgBox> extraAirBoxes = new ArrayList<>();
        for (RectInt run : extraAir.rectangles()) {
            extraAirBoxes.add(new CsgBox(
                    run.x0(), run.x1(), upper.floorY() + 1, airTop,
                    run.z0(), run.z1()));
        }
        return new CsgBuilding(
                upper.floorY(), List.copyOf(rooms),
                List.copyOf(extraSolidBoxes), List.copyOf(extraAirBoxes),
                List.of(), List.of());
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

    private static void checkSlabOpening(
            CsgOpening opening,
            int floorY,
            int ceilingY,
            CsgVolume solid,
            CsgVolume air) {
        if (opening.kind() != CsgOpening.Kind.STAIRWELL
                && opening.kind() != CsgOpening.Kind.VOID) {
            throw new IllegalArgumentException(
                    "a slab opening must be STAIRWELL or VOID, got " + opening.kind());
        }
        CsgBox box = opening.volume();
        if (box.y0() < floorY || box.y1() > ceilingY + 1) {
            throw new IllegalArgumentException(
                    "slab opening " + opening.kind() + " " + box
                            + " lies outside the storey " + floorY + ".." + ceilingY);
        }
        if (box.y0() > floorY && box.y1() < ceilingY + 1) {
            throw new IllegalArgumentException(
                    "slab opening " + opening.kind() + " " + box
                            + " must include the floor row " + floorY
                            + " or the ceiling row " + ceilingY);
        }
        CsgVolume hole = CsgVolume.of(box);
        CsgVolume outside = hole.subtract(solid.union(air));
        if (!outside.isEmpty()) {
            throw new IllegalArgumentException(
                    "slab opening " + opening.kind() + " at " + box
                            + " is not inside the storey body: " + outside.size()
                            + " cell(s) outside");
        }
    }

    private static int ceilingYOf(int floorY) {
        return floorY + CsgRoomSolid.FLOOR_RISE;
    }

    public CsgBuilding withOpening(CsgOpening opening) {
        Objects.requireNonNull(opening, "opening");
        List<CsgOpening> next = new ArrayList<>(openings);
        next.add(opening);
        return new CsgBuilding(
                floorY, rooms, extraSolidBoxes, extraAirBoxes, List.copyOf(next), slabOpenings);
    }

    /**
     * Adds several side openings between the slab rows. The normalized opening
     * set is built once; applying it as one batch keeps the constructor's
     * single subtract pass instead of rebuilding the volume per opening.
     */
    public CsgBuilding withOpenings(List<CsgOpening> batch) {
        Objects.requireNonNull(batch, "batch");
        if (batch.isEmpty()) {
            return this;
        }
        List<CsgOpening> next = new ArrayList<>(openings);
        next.addAll(batch);
        return new CsgBuilding(
                floorY, rooms, extraSolidBoxes, extraAirBoxes, List.copyOf(next), slabOpenings);
    }

    /**
     * Cuts a stairwell or atrium through the slab rows. Call once per
     * {@code CellSet.rectangles()} run of the opening: a carved opening is not
     * one box, and filling its bounding box would remove solid corners.
     */
    public CsgBuilding withSlabOpening(CsgOpening opening) {
        Objects.requireNonNull(opening, "opening");
        List<CsgOpening> next = new ArrayList<>(slabOpenings);
        next.add(opening);
        return new CsgBuilding(
                floorY, rooms, extraSolidBoxes, extraAirBoxes, openings, List.copyOf(next));
    }

    public CsgBuilding withSlabOpenings(List<CsgOpening> batch) {
        Objects.requireNonNull(batch, "batch");
        if (batch.isEmpty()) {
            return this;
        }
        List<CsgOpening> next = new ArrayList<>(slabOpenings);
        next.addAll(batch);
        return new CsgBuilding(
                floorY, rooms, extraSolidBoxes, extraAirBoxes, openings, List.copyOf(next));
    }

    /**
     * Adds solid columns that the room plans do not carry: the upper stair core
     * band and the carried 1F stair corner posts. Each column is solid from the
     * floor row through the ceiling row, so a post added to both storeys is
     * continuous. A column already covered by a room box is unioned, not
     * duplicated.
     */
    public CsgBuilding withExtraSolid(CellSet columns) {
        Objects.requireNonNull(columns, "columns");
        if (columns.isEmpty()) {
            return this;
        }
        List<CsgBox> next = new ArrayList<>(extraSolidBoxes);
        for (RectInt run : columns.rectangles()) {
            next.add(new CsgBox(
                    run.x0(), run.x1(), floorY, ceilingY() + 1, run.z0(), run.z1()));
        }
        return new CsgBuilding(
                floorY, rooms, List.copyOf(next), extraAirBoxes, openings, slabOpenings);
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

    public List<CsgOpening> slabOpenings() {
        return slabOpenings;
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
