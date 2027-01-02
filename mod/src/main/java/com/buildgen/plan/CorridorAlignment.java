package com.buildgen.plan;

import com.buildgen.config.LayoutConfig;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import java.util.List;

/** Adjusts the far end of a corridor already merged into the organic living room. */
final class CorridorAlignment {
    static final int MIN_LENGTH = 3;

    private CorridorAlignment() {}

    record Result(FloorPlan floor, CellSet cells) {}

    static Result align(FloorPlan floor, CellSet corridor, Side farEnd, String attachedRoomId,
            CellSet stairGuard, LayoutConfig.CornerAlignment rules) {
        Result unchanged = new Result(floor, corridor);
        if (corridor.isEmpty() || farEnd == null || rules.range() == 0) return unchanged;
        RoomPlan living = floor.roomById("living").orElseThrow();
        RoomPlan attached = floor.roomById(attachedRoomId).orElseThrow();
        RectInt rect = corridor.bounds().orElseThrow();
        boolean alongX = farEnd.dx() != 0;
        if ((alongX ? rect.height() : rect.width()) != 2
                || rect.area() != corridor.size()
                || !corridor.difference(living.reservedCells()).isEmpty()) return unchanged;

        boolean open = living.openRoomIds().contains(attachedRoomId);
        CellSet guard = floor.protectedCells().union(stairGuard);
        List<CellSet.Cell> doors = open ? List.of()
                : corridorDoors(floor, living, attached, corridor, guard);
        if (open ? !FloorPlan.sharesEdge(corridor, attached.cells()) : doors.isEmpty()) return unchanged;

        RectInt snapped = RoomAlignment.forCorridor(floor, attached, rules).snapCorridorEnd(rect, farEnd);
        if (snapped.equals(rect) || (alongX ? snapped.width() : snapped.height()) < MIN_LENGTH) {
            return unchanged;
        }
        CellSet next = CellSet.of(snapped);
        CellSet added = next.difference(corridor);
        CellSet removed = corridor.difference(next);
        CellSet affected = added.union(removed).dilate4();
        if (!affected.intersection(guard).isEmpty()
                || !added.dilate4().difference(floor.allowedFootprint()).isEmpty()
                || !added.intersection(floor.floorCells()).isEmpty()) return unchanged;

        CellSet body = living.cells().difference(corridor);
        CellSet addedBand = added.ring4();
        if (!addedBand.intersection(body).isEmpty()) return unchanged;
        CellSet previousAccess = removed.isEmpty() ? CellSet.of() : affected.dilate4().dilate4();
        for (RoomPlan room : floor.rooms()) {
            if (room.id().equals(living.id())) continue;
            if (!(room.id().equals(attachedRoomId) && open)
                    && !addedBand.intersection(room.cells()).isEmpty()) return unchanged;
            // A removed end can take away the floor at a door or the wall beside it.
            // Leave that end alone when it can affect a previously joined third room.
            if (!room.id().equals(attachedRoomId)
                    && !previousAccess.intersection(room.cells()).isEmpty()) return unchanged;
        }
        if (!added.isEmpty() && !RoomAlignment.preservesDoorWalls(floor, living, added)) return unchanged;

        CellSet bodyReserved = living.reservedCells().difference(corridor);
        RoomPlan resized = living.withReservedCells(bodyReserved).withCells(body.union(next))
                .withReservedCells(bodyReserved.union(next));
        if (!resized.cornerPostCells().difference(living.cornerPostCells()).intersection(guard).isEmpty()
                || !living.openAirCells().difference(CellSet.of(resized.projectionCube())).isEmpty()) {
            return unchanged;
        }
        if (open && !FloorPlan.sharesEdge(next, attached.cells())) return unchanged;
        FloorPlan updated = floor.replaceRoom(resized.withOpenAirCells(living.openAirCells()));
        if (open && createsOpenPairWall(updated, resized, attached, affected)) return unchanged;
        if (!open && corridorDoors(updated, resized, attached, next, guard).stream().noneMatch(doors::contains)) {
            return unchanged;
        }
        return new Result(updated, next);
    }

    private static boolean createsOpenPairWall(FloorPlan floor, RoomPlan living, RoomPlan attached, CellSet affected) {
        for (CellSet.Cell wall : floor.wallCells().intersection(affected)) {
            for (Side side : Side.values()) {
                if (living.cells().contains(wall.x() + side.dx(), wall.z() + side.dz())
                        && attached.cells().contains(wall.x() - side.dx(), wall.z() - side.dz())) return true;
            }
        }
        return false;
    }

    private static List<CellSet.Cell> corridorDoors(FloorPlan floor, RoomPlan living,
            RoomPlan attached, CellSet corridor, CellSet guard) {
        CellSet band = corridor.ring4();
        CellSet structural = floor.structuralCells();
        return GroundFloorPlanner.doorWalls(floor, attached, living).stream()
                .filter(wall -> band.contains(wall.x(), wall.z()) && !guard.contains(wall.x(), wall.z()))
                .filter(wall -> interior(wall, structural, guard))
                .toList();
    }

    private static boolean interior(CellSet.Cell wall, CellSet structural, CellSet guard) {
        for (Side side : Side.values()) {
            int x = wall.x() + side.dx(), z = wall.z() + side.dz();
            if (!structural.contains(x, z) || guard.contains(x, z)) return false;
        }
        return true;
    }
}
