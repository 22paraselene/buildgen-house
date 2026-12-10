package com.buildgen.plan;

import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.Side;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Validates that the stair segment is actually walkable from the host room to
 * the upper exit. The route is a graph search over standing positions, not a
 * height check: four-direction steps, explicit stair rises and the door wall
 * are the only edges, and every standing position must have two blocks of
 * headroom.
 *
 * <p>C1 validates only the stair segment (host room to upper exit). The
 * entrance-to-upper-room chain belongs to later stages.</p>
 */
public final class StairRouteValidator {

    private static final Comparator<GridPos> NODE_ORDER = Comparator
            .comparingInt(GridPos::y)
            .thenComparingInt(GridPos::z)
            .thenComparingInt(GridPos::x);

    /** A validated stair route from the host room to the upper exit. */
    public record StairRoute(List<GridPos> path) {
        public StairRoute {
            Objects.requireNonNull(path, "path");
            if (path.isEmpty()) {
                throw new IllegalArgumentException("stair route must not be empty");
            }
            path = List.copyOf(path);
        }

        public GridPos start() {
            return path.get(0);
        }

        public GridPos end() {
            return path.get(path.size() - 1);
        }
    }

    private StairRouteValidator() {
    }

    /** Validates against a committed ground plan, rebuilding the shell once. */
    public static StairRoute validate(GroundFloorPlan ground, StairFlight flight, UpperFloorPlan upper) {
        Objects.requireNonNull(ground, "ground");
        StairReservation reservation = ground.stair()
                .orElseThrow(() -> new PlanValidationException("stair_route",
                        "ground floor has no stair reservation"));
        return validate(ShellBuilder.build(ground), reservation, flight, upper);
    }

    /**
     * Validates against a supplied shell and reservation. This overload exists
     * so geometry tests can exercise every entry direction without rerunning
     * the room planner.
     */
    public static StairRoute validate(
            BuildingShell shell, StairReservation reservation, StairFlight flight, UpperFloorPlan upper) {
        Objects.requireNonNull(shell, "shell");
        Objects.requireNonNull(reservation, "reservation");
        Objects.requireNonNull(flight, "flight");
        Objects.requireNonNull(upper, "upper");

        if (upper.floorY() != flight.upperY()) {
            throw failure("upper floor y does not match the stair rise",
                    new GridPos(0, flight.upperY(), 0));
        }

        BoundaryEdge entry = reservation.entryDoorEdge();
        Side entrySide = entry.side();
        GridPos lowerEdge = new GridPos(entry.x(), flight.lowerY(), entry.z());
        GridPos lowerBehind = lowerEdge.offset(entrySide.dx(), 0, entrySide.dz());

        if (!flight.entryLanding().contains(entry.x(), entry.z())) {
            throw failure("stair entry edge is outside the entry landing", lowerEdge);
        }
        // The stair is a sub-region of the host room: the entry edge is an
        // open floor edge, never a wall or a door.
        if (!shell.floorCells().contains(lowerEdge.x(), lowerEdge.z())
                || !shell.floorCells().contains(lowerBehind.x(), lowerBehind.z())) {
            throw failure("stair entry edge is not an open host floor edge", lowerEdge);
        }

        BoundaryEdge upperEdge = reservation.upperDoorEdge();
        Side upperSide = upperEdge.side();
        GridPos upperStairEdge = new GridPos(upperEdge.x(), flight.upperY(), upperEdge.z());
        GridPos upperBehind = upperStairEdge.offset(upperSide.dx(), 0, upperSide.dz());
        if (!flight.exitLanding().contains(upperEdge.x(), upperEdge.z())) {
            throw failure("stair upper edge is not on the exit landing", upperStairEdge);
        }
        if (!upper.floorCells().contains(upperStairEdge.x(), upperStairEdge.z())) {
            throw failure("upper stair exit has no floor slab", upperStairEdge);
        }
        if (!upper.floorCells().contains(upperBehind.x(), upperBehind.z())) {
            throw failure("stair upper exit has no open upper floor beyond it", upperBehind);
        }

        requireFloor(upper, flight.exitLanding(), "exit landing");
        if (!flight.exitApproach().isEmpty()) {
            requireFloor(upper, flight.exitApproach(), "exit approach");
        }
        for (CellSet.Cell cell : flight.topTreadCells()) {
            if (upper.floorCells().contains(cell.x(), cell.z())) {
                throw failure("upper floor slab covers a stair tread",
                        new GridPos(cell.x(), upper.floorY(), cell.z()));
            }
        }

        // The copied upper living room is circulation as well; when the ground
        // floor had no corridor extension the stair opens directly into it.
        CellSet publicCells = CellSet.of();
        for (RoomPlan room : upper.rooms().rooms()) {
            if (room.spec().type() == RoomType.CORRIDOR
                    || room.spec().type() == RoomType.LIVING) {
                publicCells = publicCells.union(room.cells());
            }
        }
        if (publicCells.isEmpty()) {
            throw failure("upper floor has no living room to reach", upperBehind);
        }
        if (!publicCells.contains(upperBehind.x(), upperBehind.z())) {
            throw failure("stair upper door does not open onto the upper living room",
                    upperBehind);
        }

        Set<GridPos> nodes = new TreeSet<>(NODE_ORDER);
        for (CellSet.Cell cell : shell.floorCells()) {
            // The spiral's centre column is solid from the ground storey up, so
            // the ground cell under it is a post, not a standing cell.
            if (flight.centerColumn().contains(cell.x(), cell.z())) {
                continue;
            }
            nodes.add(new GridPos(cell.x(), flight.lowerY(), cell.z()));
        }
        addNodes(nodes, flight.entryLanding(), flight.lowerY());
        for (StairTread tread : flight.treads()) {
            addNodes(nodes, tread.cells(), tread.blockY());
        }
        addNodes(nodes, flight.exitLanding(), flight.upperY());
        addNodes(nodes, flight.exitApproach(), flight.upperY());
        for (CellSet.Cell cell : upper.rooms().floorCells()) {
            nodes.add(new GridPos(cell.x(), flight.upperY(), cell.z()));
        }

        for (GridPos node : nodes) {
            if (node.y() >= upper.floorY()) {
                continue;
            }
            Optional<GridPos> blocked = headroomBlock(shell, flight, upper, node);
            if (blocked.isPresent()) {
                throw failure("stair headroom is blocked", blocked.get());
            }
        }

        Map<GridPos, Set<GridPos>> adjacency = new LinkedHashMap<>();
        for (GridPos node : nodes) {
            adjacency.put(node, new TreeSet<>(NODE_ORDER));
        }
        connect(adjacency, lowerBehind, lowerEdge);
        connect(adjacency, upperStairEdge, upperBehind);
        for (GridPos node : nodes) {
            for (Side step : Side.values()) {
                GridPos neighbour = node.offset(step.dx(), 0, step.dz());
                if (nodes.contains(neighbour)) {
                    connect(adjacency, node, neighbour);
                }
            }
        }
        boolean diagonalAllowed = flight.kind() == StairKind.SPIRAL;
        connectLayers(adjacency, flight.entryLanding(), flight.lowerY(),
                flight.tread(0).cells(), flight.tread(0).blockY(), diagonalAllowed);
        for (int i = 0; i < flight.treads().size() - 1; i++) {
            StairTread from = flight.tread(i);
            StairTread to = flight.tread(i + 1);
            connectLayers(adjacency, from.cells(), from.blockY(),
                    to.cells(), to.blockY(), diagonalAllowed);
        }
        StairTread last = flight.tread(flight.treads().size() - 1);
        connectLayers(adjacency, last.cells(), last.blockY(),
                flight.exitLanding(), flight.upperY(), diagonalAllowed);

        Map<GridPos, GridPos> parent = new HashMap<>();
        Deque<GridPos> queue = new ArrayDeque<>();
        parent.put(lowerBehind, lowerBehind);
        queue.add(lowerBehind);
        while (!queue.isEmpty()) {
            GridPos current = queue.poll();
            if (publicCells.contains(current.x(), current.z())
                    && current.y() == flight.upperY()) {
                return new StairRoute(reconstruct(parent, current));
            }
            for (GridPos next : adjacency.get(current)) {
                if (!parent.containsKey(next)) {
                    parent.put(next, current);
                    queue.add(next);
                }
            }
        }

        CellSet.Cell firstTarget = publicCells.iterator().next();
        throw failure("no stair route from the public room reaches the upper public room",
                new GridPos(firstTarget.x(), flight.upperY(), firstTarget.z()));
    }

    private static void requireFloor(UpperFloorPlan upper, CellSet cells, String what) {
        CellSet missing = cells.difference(upper.floorCells());
        if (!missing.isEmpty()) {
            CellSet.Cell first = missing.iterator().next();
            throw failure(what + " has no upper floor slab",
                    new GridPos(first.x(), upper.floorY(), first.z()));
        }
    }

    private static Optional<GridPos> headroomBlock(
            BuildingShell shell, StairFlight flight, UpperFloorPlan upper, GridPos standing) {
        for (int dy = 1; dy <= 2; dy++) {
            int y = standing.y() + dy;
            GridPos above = new GridPos(standing.x(), y, standing.z());
            if (y <= flight.upperY() && flight.centerColumn().contains(standing.x(), standing.z())) {
                return Optional.of(above);
            }
            if (y < upper.floorY() && shell.wallCells().contains(standing.x(), standing.z())) {
                return Optional.of(above);
            }
            if (y == upper.floorY() && upper.floorCells().contains(standing.x(), standing.z())) {
                return Optional.of(above);
            }
        }
        return Optional.empty();
    }

    private static boolean sameStandingZone(StairFlight flight, GridPos a, GridPos b) {
        if (a.y() != b.y()) {
            return false;
        }
        if (a.y() == flight.upperY()) {
            return isUpperExitArea(flight, a) && isUpperExitArea(flight, b);
        }
        if (a.y() == flight.lowerY()) {
            return flight.entryLanding().contains(a.x(), a.z())
                    && flight.entryLanding().contains(b.x(), b.z());
        }
        return false;
    }

    private static boolean isUpperExitArea(StairFlight flight, GridPos pos) {
        return flight.exitLanding().contains(pos.x(), pos.z())
                || flight.exitApproach().contains(pos.x(), pos.z());
    }

    private static void connectLayers(
            Map<GridPos, Set<GridPos>> adjacency,
            CellSet from, int fromY, CellSet to, int toY, boolean diagonalAllowed) {
        for (CellSet.Cell a : from) {
            for (CellSet.Cell b : to) {
                if (stepAllowed(a.x() - b.x(), a.z() - b.z(), diagonalAllowed)) {
                    connect(adjacency,
                            new GridPos(a.x(), fromY, a.z()),
                            new GridPos(b.x(), toY, b.z()));
                }
            }
        }
    }

    /**
     * A spiral winds around diagonally adjacent ring cells, so its half-block
     * steps may move diagonally; straight flights keep orthogonal steps only.
     */
    private static boolean stepAllowed(int dx, int dz, boolean diagonalAllowed) {
        if (dx == 0 && dz == 0) {
            return false;
        }
        if (Math.abs(dx) + Math.abs(dz) == 1) {
            return true;
        }
        return diagonalAllowed && Math.abs(dx) == 1 && Math.abs(dz) == 1;
    }

    private static void addNodes(Set<GridPos> nodes, CellSet cells, int y) {
        for (CellSet.Cell cell : cells) {
            nodes.add(new GridPos(cell.x(), y, cell.z()));
        }
    }

    private static void connect(Map<GridPos, Set<GridPos>> adjacency, GridPos a, GridPos b) {
        adjacency.get(a).add(b);
        adjacency.get(b).add(a);
    }

    private static List<GridPos> reconstruct(Map<GridPos, GridPos> parent, GridPos end) {
        List<GridPos> reversed = new ArrayList<>();
        GridPos cursor = end;
        while (true) {
            reversed.add(cursor);
            GridPos previous = parent.get(cursor);
            if (previous == null || previous.equals(cursor)) {
                break;
            }
            cursor = previous;
        }
        List<GridPos> path = new ArrayList<>(reversed.size());
        for (int i = reversed.size() - 1; i >= 0; i--) {
            path.add(reversed.get(i));
        }
        return path;
    }

    private static PlanValidationException failure(String reason, GridPos at) {
        return new PlanValidationException("stair_route",
                reason + " at (" + at.x() + ", " + at.y() + ", " + at.z() + ")");
    }
}