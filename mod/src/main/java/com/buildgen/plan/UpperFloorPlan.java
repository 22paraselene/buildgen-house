package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import java.util.List;
import java.util.Objects;

/**
 * Room-based upper floor. Unlike the C1 slab placeholder this floor owns a real
 * {@link FloorPlan} of rooms and a corridor, and adds the stair shell around the
 * shaft. The structural projection is the rooms' wall envelopes union the stair
 * core's one-cell envelope; it no longer copies the whole ground projection.
 *
 * <p>The constructor checks only local shape consistency. Cross-checks that
 * need the flight, the ground shell and the ground plan (opening exactly under
 * the treads, structural subset of the ground projection, three-floor
 * rejection) belong to {@link MultiFloorPlan}.</p>
 */
public record UpperFloorPlan(
        int level,
        int floorY,
        FloorPlan rooms,
        CellSet stairCoreCells,
        CellSet structuralCells,
        CellSet floorCells,
        CellSet stairShaftOpeningCells,
        CellSet exitLanding,
        CellSet exitApproach,
        CellSet centerColumn,
        CellSet entryLanding,
        CellSet openAirCells) {

    /** Compatibility constructor for upper floors without template-authored voids. */
    public UpperFloorPlan(
            int level, int floorY, FloorPlan rooms, CellSet stairCoreCells,
            CellSet structuralCells, CellSet floorCells, CellSet stairShaftOpeningCells,
            CellSet exitLanding, CellSet exitApproach, CellSet centerColumn) {
        this(level, floorY, rooms, stairCoreCells, structuralCells, floorCells,
                stairShaftOpeningCells, exitLanding, exitApproach, centerColumn,
                CellSet.of(), CellSet.of());
    }

    /** Compatibility with the base upper storey, which has no onward flight entry. */
    public UpperFloorPlan(
            int level, int floorY, FloorPlan rooms, CellSet stairCoreCells,
            CellSet structuralCells, CellSet floorCells, CellSet stairShaftOpeningCells,
            CellSet exitLanding, CellSet exitApproach, CellSet centerColumn, CellSet openAirCells) {
        this(level, floorY, rooms, stairCoreCells, structuralCells, floorCells,
                stairShaftOpeningCells, exitLanding, exitApproach, centerColumn,
                CellSet.of(), openAirCells);
    }

    /** The only upper level this stage builds. */
    public static final int LEVEL = 2;

    public UpperFloorPlan {
        Objects.requireNonNull(rooms, "rooms");
        Objects.requireNonNull(stairCoreCells, "stairCoreCells");
        Objects.requireNonNull(structuralCells, "structuralCells");
        Objects.requireNonNull(floorCells, "floorCells");
        Objects.requireNonNull(stairShaftOpeningCells, "stairShaftOpeningCells");
        Objects.requireNonNull(exitLanding, "exitLanding");
        Objects.requireNonNull(exitApproach, "exitApproach");
        Objects.requireNonNull(centerColumn, "centerColumn");
        openAirCells = openAirCells == null ? CellSet.of() : openAirCells;
        entryLanding = entryLanding == null ? CellSet.of() : entryLanding;
        if (level < LEVEL) {
            throw new IllegalArgumentException("upper floor must be level >= " + LEVEL + ", got " + level);
        }
        if (floorY <= 0) {
            throw new IllegalArgumentException("upper floor y must be positive: " + floorY);
        }
        if (rooms.level() != level || rooms.floorY() != floorY) {
            throw new IllegalArgumentException("room plan level/y does not match the upper floor");
        }
        if (stairCoreCells.isEmpty()) {
            throw new IllegalArgumentException("upper floor requires a stair core");
        }
        if (structuralCells.isEmpty()) {
            throw new IllegalArgumentException("upper floor structural set must not be empty");
        }
        if (!structuralCells.equals(structuralCells.union(rooms.structuralCells()))) {
            throw new IllegalArgumentException("upper structural set must contain the room envelopes");
        }
        if (!structuralCells.equals(structuralCells.union(stairCoreCells))) {
            throw new IllegalArgumentException("upper structural set must contain the stair core");
        }
        if (!floorCells.difference(structuralCells).isEmpty()) {
            throw new IllegalArgumentException("upper floor slab must stay inside the structural set");
        }
        if (!rooms.floorCells().difference(floorCells).isEmpty()) {
            throw new IllegalArgumentException("upper floor slab must contain every room clear cell");
        }
        for (CellSet set : java.util.List.of(
                stairShaftOpeningCells, exitLanding, exitApproach, centerColumn, entryLanding)) {
            if (!set.difference(structuralCells).isEmpty()) {
                throw new IllegalArgumentException("upper stair cells must stay inside the structural set");
            }
        }
        if (!stairShaftOpeningCells.difference(stairCoreCells).isEmpty()) {
            throw new IllegalArgumentException("stair opening must stay inside the stair core");
        }
        if (!centerColumn.intersection(floorCells).isEmpty()) {
            throw new IllegalArgumentException("center column may not carry floor slab");
        }
        if (!exitLanding.difference(stairCoreCells).isEmpty()) {
            throw new IllegalArgumentException("exit landing must stay inside the stair core");
        }
        if (!entryLanding.difference(stairCoreCells).isEmpty()) {
            throw new IllegalArgumentException("entry landing must stay inside the stair core");
        }
        if (!exitApproach.intersection(stairCoreCells).isEmpty()) {
            throw new IllegalArgumentException("exit approach must stay outside the stair core");
        }
        // The landing and approach are unions; each flight validates its own connected route.
        if (exitLanding.isEmpty()) throw new IllegalArgumentException("exit landing must not be empty");
        if (!stairShaftOpeningCells.intersection(exitLanding).isEmpty()) {
            throw new IllegalArgumentException("stair opening may not cover the exit landing");
        }
        if (!stairShaftOpeningCells.intersection(entryLanding).isEmpty()) {
            throw new IllegalArgumentException("stair opening may not cover the entry landing");
        }
        CellSet treadOpenCells = stairShaftOpeningCells.union(centerColumn);
        if (!floorCells.intersection(treadOpenCells).isEmpty()) {
            throw new IllegalArgumentException("upper floor slab may not cover the stair opening or column");
        }
        if (!exitLanding.difference(floorCells).isEmpty()) {
            throw new IllegalArgumentException("exit landing must be floored on the upper level");
        }
        if (!exitApproach.difference(floorCells).isEmpty()) {
            throw new IllegalArgumentException("exit approach must be floored on the upper level");
        }
        if (!entryLanding.difference(floorCells).isEmpty()) {
            throw new IllegalArgumentException("entry landing must be floored on the upper level");
        }
        if (!floorCells.intersection(stairCoreCells).equals(exitLanding.union(entryLanding))) {
            throw new IllegalArgumentException("only the entry and exit landings of the stair core may be floored");
        }
        if (!stairShaftOpeningCells.difference(rooms.protectedCells()).isEmpty()) {
            throw new IllegalArgumentException("upper room plan must protect the open stair cells");
        }
        if (!rooms.floorCells().intersection(stairShaftOpeningCells).isEmpty()) {
            throw new IllegalArgumentException("upper rooms may not cover the stair opening");
        }
        if (!openAirCells.difference(structuralCells).isEmpty()) {
            throw new IllegalArgumentException("upper floor openings must stay inside the structural set");
        }
        if (!openAirCells.intersection(floorCells).isEmpty()) {
            throw new IllegalArgumentException("upper floor openings may not carry a floor slab");
        }
        CellSet roomOpenAir = CellSet.builder().build();
        for (RoomPlan room : rooms.rooms()) {
            if (!room.openAirCells().isEmpty()) {
                if (!roomOpenAir.isEmpty() && !roomOpenAir.intersection(room.openAirCells()).isEmpty()) {
                    throw new IllegalArgumentException("upper rooms may not overlap template void cells");
                }
                roomOpenAir = roomOpenAir.union(room.openAirCells());
            }
        }
        if (!openAirCells.equals(roomOpenAir)) {
            throw new IllegalArgumentException("upper floor openings must equal the rooms' template AIR cells");
        }
    }

    /** Copies the complete upper template to a new level and attaches the next flight entry. */
    static UpperFloorPlan replicate(UpperFloorPlan template, int level, StairFlight flight) {
        if (level <= template.level) {
            throw new IllegalArgumentException("replica level must increase");
        }
        int expectedLower = template.floorY + (level - template.level - 1) * flight.floorRise();
        if (flight.lowerY() != expectedLower) {
            throw new IllegalArgumentException("replica flight is not continuous with the template");
        }
        List<RoomPlan> replicas = template.rooms.rooms().stream().map(room -> new RoomPlan(
                room.id(), room.spec(), room.required(), room.cells(), room.reservedCells(),
                room.doorIds(), room.cornerPostCells(), room.openRoomIds(), room.ceilingPlan(),
                room.configRoomId(), room.copyIndex(), room.roomStructure(), room.openAirCells(),
                room.wholeShapeCorners()))
                .toList();
        FloorPlan rooms = new FloorPlan(level, flight.upperY(), template.rooms.allowedFootprint(),
                replicas, template.rooms.protectedCells(), template.rooms.annexPlans());
        StairFlight onward = flight.nextStorey();
        CellSet landing = template.exitLanding.union(flight.exitLanding());
        return new UpperFloorPlan(level, flight.upperY(), rooms, template.stairCoreCells,
                template.structuralCells, template.floorCells.union(landing).union(onward.entryLanding()),
                template.stairShaftOpeningCells, landing, template.exitApproach,
                template.centerColumn, onward.entryLanding(), template.openAirCells);
    }
}
