package com.buildgen.plan;

import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.style.MaterialSlot;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Result of B1: one-floor clear-space layout plus the stair reservation. Walls,
 * doors, treads and upper floors are not part of this record. {@code skewSide}
 * is the side the layout leaves free of rooms (25% of houses); null means a
 * symmetric plan and the upper floor may use every side.
 */
public record GroundFloorPlan(
        FloorPlan floor,
        RoomProgram program,
        int effectiveFloors,
        Optional<StairReservation> stair,
        CellSet entryLanding,
        BoundaryEdge entranceAnchor,
        long rootSeed,
        Side skewSide,
        CellSet corridorCells,
        Map<GridPos, MaterialSlot> wallOverrides,
        BayPlan bays,
        Map<String, String> compositionHosts,
        java.util.List<AislePlan> aisles, TowerPlan towers, java.util.List<BayPlan> compositionArcades,
        java.util.List<StairReservation> additionalStairs, String stairProfile) {

    public GroundFloorPlan(FloorPlan floor, RoomProgram program, int effectiveFloors, Optional<StairReservation> stair,
            CellSet entryLanding, BoundaryEdge entranceAnchor, long rootSeed, Side skewSide, CellSet corridorCells,
            Map<GridPos, MaterialSlot> wallOverrides, BayPlan bays, Map<String, String> compositionHosts,
            java.util.List<AislePlan> aisles, TowerPlan towers, java.util.List<BayPlan> compositionArcades) {
        this(floor, program, effectiveFloors, stair, entryLanding, entranceAnchor, rootSeed, skewSide, corridorCells,
                wallOverrides, bays, compositionHosts, aisles, towers, compositionArcades, java.util.List.of(), null);
    }

    public java.util.List<StairReservation> stairs() {
        return java.util.stream.Stream.concat(stair.stream(), additionalStairs.stream()).toList();
    }

    public RoomPlan stairRoomFor(StairReservation entry) {
        return stairRoomFor(floor, entry).orElseThrow();
    }

    /** Union for slab and shell planning only. Individual routes retain their own ordered treads. */
    record StairGeometry(CellSet core, CellSet entry, CellSet landing, CellSet approach,
            CellSet opening, CellSet columns, CellSet topTreads) {}

    StairGeometry geometry(StairFlight primary) {
        CellSet core = stair.orElseThrow().cells();
        for (var extra : additionalStairs) core = core.union(extra.cells());
        CellSet entry = CellSet.of(), landing = CellSet.of(), approach = CellSet.of();
        CellSet opening = CellSet.of(), columns = CellSet.of(), top = CellSet.of();
        for (var flight : flights(primary)) {
            entry = entry.union(flight.entryLanding());
            landing = landing.union(flight.exitLanding());
            approach = approach.union(flight.exitApproach());
            opening = opening.union(flight.openingCells());
            columns = columns.union(flight.centerColumn());
            top = top.union(flight.topTreadCells());
        }
        return new StairGeometry(core, entry, landing, approach, opening, columns, top);
    }

    public java.util.List<StairFlight> flights(StairFlight primary) {
        var result = new java.util.ArrayList<StairFlight>();
        result.add(primary);
        for (var extra : additionalStairs) result.add(StairFlightPlanner.plan(extra, floor.floorY(), rootSeed));
        return java.util.List.copyOf(result);
    }

    /** Compatibility constructor for plans without special-room wall overlays. */
    public GroundFloorPlan(
            FloorPlan floor,
            RoomProgram program,
            int effectiveFloors,
            Optional<StairReservation> stair,
            CellSet entryLanding,
            BoundaryEdge entranceAnchor,
            long rootSeed,
            Side skewSide,
            CellSet corridorCells) {
        this(floor, program, effectiveFloors, stair, entryLanding, entranceAnchor, rootSeed,
                skewSide, corridorCells, Map.of());
    }

    public GroundFloorPlan(FloorPlan floor, RoomProgram program, int effectiveFloors, Optional<StairReservation> stair,
            CellSet entryLanding, BoundaryEdge entranceAnchor, long rootSeed, Side skewSide, CellSet corridorCells,
            Map<GridPos, MaterialSlot> wallOverrides) {
        this(floor, program, effectiveFloors, stair, entryLanding, entranceAnchor, rootSeed, skewSide,
                corridorCells, wallOverrides, null);
    }

    public GroundFloorPlan(FloorPlan floor, RoomProgram program, int effectiveFloors, Optional<StairReservation> stair,
            CellSet entryLanding, BoundaryEdge entranceAnchor, long rootSeed, Side skewSide, CellSet corridorCells,
            Map<GridPos, MaterialSlot> wallOverrides, BayPlan bays, Map<String, String> compositionHosts,
            java.util.List<AislePlan> aisles) {
        this(floor, program, effectiveFloors, stair, entryLanding, entranceAnchor, rootSeed, skewSide, corridorCells,
                wallOverrides, bays, compositionHosts, aisles, null, java.util.List.of());
    }

    public GroundFloorPlan(FloorPlan floor, RoomProgram program, int effectiveFloors, Optional<StairReservation> stair,
            CellSet entryLanding, BoundaryEdge entranceAnchor, long rootSeed, Side skewSide, CellSet corridorCells,
            Map<GridPos, MaterialSlot> wallOverrides, BayPlan bays, Map<String, String> compositionHosts) {
        this(floor, program, effectiveFloors, stair, entryLanding, entranceAnchor, rootSeed, skewSide, corridorCells,
                wallOverrides, bays, compositionHosts, java.util.List.of());
    }

    java.util.List<BayPlan> bayPlans() {
        var plans = new java.util.ArrayList<BayPlan>();
        if (bays != null) plans.add(bays);
        aisles.forEach(aisle -> plans.add(aisle.bays()));
        plans.addAll(compositionArcades);
        return java.util.List.copyOf(plans);
    }

    public GroundFloorPlan(FloorPlan floor, RoomProgram program, int effectiveFloors, Optional<StairReservation> stair,
            CellSet entryLanding, BoundaryEdge entranceAnchor, long rootSeed, Side skewSide, CellSet corridorCells,
            Map<GridPos, MaterialSlot> wallOverrides, BayPlan bays) {
        this(floor, program, effectiveFloors, stair, entryLanding, entranceAnchor, rootSeed, skewSide,
                corridorCells, wallOverrides, bays, Map.of());
    }

    public GroundFloorPlan {
        Objects.requireNonNull(floor, "floor");
        Objects.requireNonNull(program, "program");
        Objects.requireNonNull(stair, "stair");
        Objects.requireNonNull(entryLanding, "entryLanding");
        Objects.requireNonNull(entranceAnchor, "entranceAnchor");
        Objects.requireNonNull(corridorCells, "corridorCells");
        Objects.requireNonNull(wallOverrides, "wallOverrides");
        wallOverrides = Map.copyOf(wallOverrides);
        compositionHosts = Map.copyOf(compositionHosts);
        aisles = java.util.List.copyOf(aisles);
        compositionArcades = java.util.List.copyOf(compositionArcades);
        for (Map.Entry<GridPos, MaterialSlot> entry : wallOverrides.entrySet()) {
            GridPos pos = entry.getKey();
            Objects.requireNonNull(entry.getValue(), "wall override slot");
            if (!floor.wallCells().contains(pos.x(), pos.z())) {
                throw new IllegalArgumentException(
                        "wall override " + pos + " is not a wall cell");
            }
            if (pos.y() < floor.floorY()
                    || pos.y() >= floor.floorY() + program.storeyHeight()) {
                throw new IllegalArgumentException(
                        "wall override " + pos + " is outside the ground-floor wall rows");
            }
        }

        if (effectiveFloors < 1 || effectiveFloors > RoomProgram.MAX_FLOORS) {
            throw new IllegalArgumentException("effectiveFloors must be 1.." + RoomProgram.MAX_FLOORS
                    + ": " + effectiveFloors);
        }
        if (effectiveFloors > program.targetFloors()) {
            throw new IllegalArgumentException(
                    "effectiveFloors " + effectiveFloors
                            + " exceeds targetFloors " + program.targetFloors());
        }
        if (stair.isEmpty() && effectiveFloors != 1) {
            throw new IllegalArgumentException("without a stair reservation effectiveFloors must be 1");
        }
        if (stair.isPresent() && effectiveFloors < 2) {
            throw new IllegalArgumentException("with a stair reservation effectiveFloors must be >= 2");
        }

        Map<RoomType, Integer> requiredCounts = new EnumMap<>(RoomType.class);
        for (RoomRequest request : program.required()) {
            requiredCounts.merge(request.type(), 1, Integer::sum);
        }
        Map<RoomType, Integer> roomCounts = new EnumMap<>(RoomType.class);
        for (RoomPlan room : floor.rooms()) {
            roomCounts.merge(room.spec().type(), 1, Integer::sum);
        }
        for (Map.Entry<RoomType, Integer> entry : requiredCounts.entrySet()) {
            if (roomCounts.getOrDefault(entry.getKey(), 0) < entry.getValue()) {
                throw new IllegalArgumentException(
                        "required room type missing from floor: " + entry.getKey());
            }
        }

        if (entryLanding.isEmpty()) {
            throw new IllegalArgumentException("entryLanding must not be empty");
        }
        if (!entryLanding.isConnected()) {
            throw new IllegalArgumentException("entryLanding must be 4-neighbour connected");
        }
        if (!entryLanding.difference(floor.allowedFootprint()).isEmpty()) {
            throw new IllegalArgumentException("entryLanding must stay inside the floor footprint");
        }
        if (!entryLanding.intersection(floor.structuralCells()).isEmpty()) {
            throw new IllegalArgumentException("entryLanding must not overlap rooms");
        }
        int dx = entranceAnchor.side().dx();
        int dz = entranceAnchor.side().dz();
        int doorWallX = entranceAnchor.x() + dx;
        int doorWallZ = entranceAnchor.z() + dz;
        int landingStartX = entranceAnchor.x() + 2 * dx;
        int landingStartZ = entranceAnchor.z() + 2 * dz;
        if (!entryLanding.contains(landingStartX, landingStartZ)) {
            throw new IllegalArgumentException(
                    "entryLanding must contain the anchor's second outside cell");
        }
        if (entryLanding.contains(doorWallX, doorWallZ)) {
            throw new IllegalArgumentException(
                    "entryLanding must not cover the entrance wall cell");
        }
        if (!floor.wallCells().contains(doorWallX, doorWallZ)) {
            throw new IllegalArgumentException(
                    "entrance wall cell must be a wall cell, not floor");
        }
        CellSet doorWall = CellSet.of(
                new RectInt(doorWallX, doorWallX + 1, doorWallZ, doorWallZ + 1));
        if (entryLanding.sharedEdges(doorWall).isEmpty()) {
            throw new IllegalArgumentException(
                    "entryLanding must share an edge with the entrance wall cell");
        }
        boolean anchorCellInRoom = false;
        for (RoomPlan room : floor.rooms()) {
            if (room.cells().contains(entranceAnchor.x(), entranceAnchor.z())) {
                anchorCellInRoom = true;
                break;
            }
        }
        if (!anchorCellInRoom) {
            throw new IllegalArgumentException("entranceAnchor cell must be inside a room");
        }

        additionalStairs = java.util.List.copyOf(additionalStairs);
        if (stair.isEmpty() && !additionalStairs.isEmpty()) throw new IllegalArgumentException("missing primary stair");
        for (var reservation : java.util.stream.Stream.concat(stair.stream(), additionalStairs.stream()).toList()) {
            RoomPlan host = floor.roomById(reservation.hostRoomId()).orElseThrow(
                    () -> new IllegalArgumentException(
                            "stair host room not found: " + reservation.hostRoomId()));
            RoomPlan stairRoom = stairRoomFor(floor, reservation).orElseThrow(
                    () -> new IllegalArgumentException(
                            "stair room is missing from the floor"));
            if (!reservation.cells().difference(stairRoom.cells()).isEmpty()) {
                throw new IllegalArgumentException(
                        "stair sub-region must lie inside the stair room clear cells");
            }
            if (!stairRoom.openRoomIds().contains(host.id())
                    || !host.openRoomIds().contains(stairRoom.id())) {
                throw new IllegalArgumentException(
                        "stair room and its host must be open to each other");
            }
            if (!reservation.cells().intersection(host.cells()).isEmpty()) {
                throw new IllegalArgumentException(
                        "stair room must not overlap the host room clear cells");
            }
            if (!reservation.cells().intersection(entryLanding).isEmpty()) {
                throw new IllegalArgumentException("stair sub-region must not overlap the entry landing");
            }
            // No interior wall or door between the sub-region and its host: the
            // stair edge and the cell behind it are both floor of the host.
            BoundaryEdge entry = reservation.entryDoorEdge();
            if (!floor.floorCells().contains(entry.x(), entry.z())
                    || !floor.floorCells().contains(
                            entry.x() + entry.side().dx(), entry.z() + entry.side().dz())) {
                throw new IllegalArgumentException(
                        "stair entry edge must be open host floor, not a wall");
            }
            BoundaryEdge upper = reservation.upperDoorEdge();
            if (!floor.floorCells().contains(upper.x(), upper.z())) {
                throw new IllegalArgumentException(
                        "stair upper edge must be open host floor, not a wall");
            }
            int upperDx = upper.side().dx();
            int upperDz = upper.side().dz();
            if (!floor.structuralCells().contains(
                    upper.x() + upperDx, upper.z() + upperDz)) {
                throw new IllegalArgumentException(
                        "upper stair edge must open onto a ground structural cell");
            }
        }
    }

    /**
     * The stair annex is derived from the real reservation, not a room name: the
     * room that contains every reservation cell and is open to the host. CSG,
     * platform and block stages use this instead of {@code "stair_room"}.
     */
    /** Returns this plan with one annex committed to the same ground FloorPlan. */
    GroundFloorPlan withAnnex(AnnexPlan annex) {
        return withAnnexFloor(floor.addAnnex(annex));
    }

    GroundFloorPlan withAnnexFloor(FloorPlan updated) {
        return new GroundFloorPlan(updated, program, effectiveFloors, stair,
                entryLanding, entranceAnchor, rootSeed, skewSide, corridorCells, wallOverrides, bays, compositionHosts, aisles, towers, compositionArcades, additionalStairs, stairProfile);
    }

    /** Records the air cells a room's nine-grid leaves open at the upper floor. */
    GroundFloorPlan withOpenAirCells(String roomId, CellSet openAirCells) {
        RoomPlan room = floor.roomById(roomId).orElseThrow(
                () -> new IllegalArgumentException("room not found: " + roomId));
        return new GroundFloorPlan(floor.replaceRoom(room.withOpenAirCells(openAirCells)),
                program, effectiveFloors, stair, entryLanding, entranceAnchor, rootSeed,
                skewSide, corridorCells, wallOverrides, bays, compositionHosts, aisles, towers, compositionArcades, additionalStairs, stairProfile);
    }

    public Optional<RoomPlan> stairRoom() {
        return stair.flatMap(reservation -> stairRoomFor(floor, reservation));
    }

    private static Optional<RoomPlan> stairRoomFor(
            FloorPlan floor, StairReservation reservation) {
        for (RoomPlan room : floor.rooms()) {
            if (room.id().equals(reservation.hostRoomId())) {
                continue;
            }
            if (reservation.cells().difference(room.cells()).isEmpty()
                    && room.openRoomIds().contains(reservation.hostRoomId())) {
                return Optional.of(room);
            }
        }
        return Optional.empty();
    }
}
