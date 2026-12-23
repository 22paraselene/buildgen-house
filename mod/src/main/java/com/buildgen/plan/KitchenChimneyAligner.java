package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Extra post-upper alignment for the kitchen. A chimney may pass through an
 * upper wall, but not an upper clear cell. If every exterior kitchen wall is
 * covered by upper clear space, move the rectangular kitchen to a nearby corner
 * of the upper storey and keep the first legal position exposing an exterior
 * wall. No new layout attempt is generated; failure leaves the chimney out.
 */
final class KitchenChimneyAligner {
    private static final int MAX_CORNER_SHIFT = 8;

    private KitchenChimneyAligner() {
    }

    static GroundFloorPlan align(GroundFloorPlan ground, BuildingShell groundShell,
            UpperFloorPlan upper) {
        FloorPlan floor = ground.floor();
        RoomPlan kitchen = null;
        for (RoomPlan room : floor.rooms()) {
            if (room.spec().type() == RoomType.KITCHEN) {
                kitchen = room;
                break;
            }
        }
        if (kitchen == null || !isRectangle(kitchen.cells())
                || hasUnobstructedKitchenWall(groundShell, kitchen, upper)) {
            return ground;
        }
        RectInt original = kitchen.cells().bounds().orElseThrow();
        List<Shift> shifts = new ArrayList<>();
        for (RoomPlan upperRoom : upper.rooms().rooms()) {
            RectInt corner = upperRoom.projectionCube();
            for (int dx = -MAX_CORNER_SHIFT; dx <= MAX_CORNER_SHIFT; dx++) {
                for (int dz = -MAX_CORNER_SHIFT; dz <= MAX_CORNER_SHIFT; dz++) {
                    if (dx == 0 && dz == 0) {
                        continue;
                    }
                    RectInt moved = original.translate(dx, dz);
                    RectInt cube = moved.expand(1);
                    if (aligned(cube, corner)) {
                        shifts.add(new Shift(dx, dz));
                    }
                }
            }
        }
        shifts.sort(Comparator.comparingInt((Shift s) -> Math.abs(s.dx()) + Math.abs(s.dz()))
                .thenComparingInt(s -> Math.abs(s.dx()))
                .thenComparingInt(s -> Math.abs(s.dz()))
                .thenComparingInt(Shift::dx)
                .thenComparingInt(Shift::dz));
        for (Shift shift : shifts) {
            RectInt moved = original.translate(shift.dx(), shift.dz());
            if (!respectsIdleSide(ground, moved)
                    || !insideAllowedFootprint(floor.allowedFootprint(), moved)
                    || !intersectsOnlySelf(floor, kitchen, moved)
                    || overlapsProtected(floor, moved)) {
                continue;
            }
            RoomPlan replacement = kitchen.withCells(CellSet.of(moved));
            List<RoomPlan> rooms = new ArrayList<>(floor.rooms());
            rooms.set(rooms.indexOf(kitchen), replacement);
            FloorPlan nextFloor;
            try {
                nextFloor = new FloorPlan(floor.level(), floor.floorY(),
                        floor.allowedFootprint(), rooms, floor.protectedCells());
            } catch (IllegalArgumentException noLongerAdjacentToPublicHost) {
                continue;
            }
            GroundFloorPlan candidate = new GroundFloorPlan(
                    nextFloor, ground.program(), ground.effectiveFloors(), ground.stair(),
                    ground.entryLanding(), ground.entranceAnchor(), ground.rootSeed(),
                    ground.skewSide(), ground.corridorCells(), ground.wallOverrides());
            BuildingShell shell;
            try {
                shell = ShellBuilder.build(candidate);
                DoorPlanner.plan(candidate);
            } catch (RuntimeException invalid) {
                continue;
            }
            if (hasUnobstructedKitchenWall(shell, replacement, upper)) {
                return candidate;
            }
        }
        return ground;
    }

    private static boolean aligned(RectInt movedCube, RectInt otherCube) {
        return movedCube.x0() == otherCube.x0() || movedCube.x0() == otherCube.x1()
                || movedCube.x1() == otherCube.x0() || movedCube.x1() == otherCube.x1()
                || movedCube.z0() == otherCube.z0() || movedCube.z0() == otherCube.z1()
                || movedCube.z1() == otherCube.z0() || movedCube.z1() == otherCube.z1();
    }

    private static boolean respectsIdleSide(GroundFloorPlan ground, RectInt moved) {
        if (ground.skewSide() == null) {
            return true;
        }
        RectInt root = ground.floor().roomById("living").orElseThrow()
                .cells().bounds().orElseThrow();
        return ground.skewSide() == Side.WEST
                ? moved.x0() >= root.x0()
                : moved.x1() <= root.x1();
    }

    private static boolean insideAllowedFootprint(CellSet allowed, RectInt moved) {
        return CellSet.of(moved).difference(allowed).isEmpty()
                && ShellBuilder.dilate(CellSet.of(moved)).difference(allowed).isEmpty();
    }

    private static boolean intersectsOnlySelf(FloorPlan floor, RoomPlan kitchen, RectInt moved) {
        CellSet cells = CellSet.of(moved);
        for (RoomPlan other : floor.rooms()) {
            if (!other.id().equals(kitchen.id()) && !cells.intersection(other.cells()).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private static boolean overlapsProtected(FloorPlan floor, RectInt moved) {
        CellSet cells = CellSet.of(moved);
        return !cells.intersection(floor.protectedCells()).isEmpty()
                || !ShellBuilder.dilate(cells).intersection(floor.protectedCells()).isEmpty();
    }

    private static boolean hasUnobstructedKitchenWall(BuildingShell shell, RoomPlan kitchen,
            UpperFloorPlan upper) {
        CellSet upperClear = CellSet.builder().build();
        for (RoomPlan room : upper.rooms().rooms()) {
            upperClear = upperClear.union(room.cells());
        }
        for (Map.Entry<GridPos, WallInfo> entry : shell.walls().entrySet()) {
            WallInfo info = entry.getValue();
            GridPos wall = entry.getKey();
            if (info.exterior() && info.roomIds().equals(java.util.Set.of(kitchen.id()))
                    && !upperClear.contains(wall.x(), wall.z())) {
                return true;
            }
        }
        return false;
    }

    private static boolean isRectangle(CellSet cells) {
        RectInt bounds = cells.bounds().orElseThrow();
        return cells.size() == bounds.width() * bounds.height();
    }

    private record Shift(int dx, int dz) {
    }
}