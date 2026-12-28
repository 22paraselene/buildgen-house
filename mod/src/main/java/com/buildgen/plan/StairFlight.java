package com.buildgen.plan;

import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.CellSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Planned stair segment inside one stair room. It carries the entry/exit
 * landings, the upper-floor opening, the spiral center column, the treads and
 * the two same-side door edges, so later stages can validate the complete
 * lower-to-upper route without recomputing the flight.
 *
 * <p>The vertical rise follows the storey height. A straight flight has one
 * full tread (bottom stairs) per block, so its tread count equals the five-row
 * rise. A half-tread spiral has two slabs per block, so eight treads rise four
 * blocks, and the landing strip floor is the final step onto the storey.
 * Consecutive spiral treads alternate bottom and top slabs.</p>
 */
public record StairFlight(
        StairKind kind,
        String hostRoomId,
        int lowerY,
        int upperY,
        CellSet entryLanding,
        CellSet exitLanding,
        CellSet exitApproach,
        CellSet openingCells,
        CellSet centerColumn,
        Optional<TurnDirection> turnDirection,
        Optional<Orientation> ascentFacing,
        List<StairTread> treads,
        BoundaryEdge lowerDoorEdge,
        BoundaryEdge upperDoorEdge) {

    public StairFlight {
        Objects.requireNonNull(kind, "kind");
        if (hostRoomId == null || hostRoomId.isBlank()) {
            throw new IllegalArgumentException("hostRoomId must not be blank");
        }
        Objects.requireNonNull(entryLanding, "entryLanding");
        Objects.requireNonNull(exitLanding, "exitLanding");
        Objects.requireNonNull(exitApproach, "exitApproach");
        Objects.requireNonNull(openingCells, "openingCells");
        Objects.requireNonNull(centerColumn, "centerColumn");
        Objects.requireNonNull(turnDirection, "turnDirection");
        Objects.requireNonNull(ascentFacing, "ascentFacing");
        Objects.requireNonNull(treads, "treads");
        Objects.requireNonNull(lowerDoorEdge, "lowerDoorEdge");
        Objects.requireNonNull(upperDoorEdge, "upperDoorEdge");

        int expectedRise = kind == StairKind.STRAIGHT
                ? treads.size()
                : treads.size() / 2;
        if (upperY != lowerY + expectedRise) {
            throw new IllegalArgumentException(
                    kind + " stair must rise " + expectedRise + " blocks"
                            + ": lowerY=" + lowerY + ", upperY=" + upperY);
        }
        if (kind == StairKind.STRAIGHT && treads.size() != 5) {
            throw new IllegalArgumentException(
                    "straight stair must have 5 treads, got " + treads.size());
        }
        if (kind == StairKind.SPIRAL && treads.size() != 10) {
            throw new IllegalArgumentException(
                    "spiral stair winds ten half treads, got " + treads.size());
        }
        if (entryLanding.isEmpty() || !entryLanding.isConnected()) {
            throw new IllegalArgumentException(
                    "entry landing must be non-empty and connected: " + entryLanding);
        }
        if (exitLanding.isEmpty() || !exitLanding.isConnected()) {
            throw new IllegalArgumentException(
                    "exit landing must be non-empty and connected: " + exitLanding);
        }
        if (!exitApproach.isEmpty()) {
            throw new IllegalArgumentException("C1 has no separate exit approach");
        }

        CellSet footprintCells = unionTreads(treads);
        java.util.Set<String> occupied = new java.util.HashSet<>();
        for (StairTread tread : treads) {
            for (com.buildgen.geom.CellSet.Cell cell : tread.cells()) {
                String key = cell.x() + "," + tread.blockY() + "," + cell.z();
                if (!occupied.add(key)) {
                    throw new IllegalArgumentException("stair treads overlap at " + key);
                }
            }
        }
        // A multi-turn spiral passes above its own entry landing at a higher
        // tread y; the landing itself stays walkable at the lower floor.
        if (kind == StairKind.STRAIGHT
                && !entryLanding.intersection(footprintCells).isEmpty()) {
            throw new IllegalArgumentException("entry landing overlaps a stair tread");
        }
        if (kind == StairKind.STRAIGHT
                && !exitLanding.intersection(footprintCells).isEmpty()) {
            throw new IllegalArgumentException("exit landing overlaps a stair tread");
        }
        if (!centerColumn.intersection(footprintCells).isEmpty()) {
            throw new IllegalArgumentException("stair treads overlap the center column");
        }
        // A multi-turn spiral reaches the upper floor after a full turn, so its
        // low treads may pass under the exit cell. Only the treads within two
        // blocks of the upper floor need the shaft open above them.
        if (!topTreads(treads, upperY).difference(openingCells).isEmpty()) {
            throw new IllegalArgumentException(
                    "upper-floor opening must contain the treads near the upper floor");
        }
        if (!openingCells.intersection(centerColumn).isEmpty()) {
            throw new IllegalArgumentException("center column must stay out of the stair opening");
        }
        if (!openingCells.intersection(exitLanding).isEmpty()) {
            throw new IllegalArgumentException("stair opening may not cover the exit landing");
        }
        for (int i = 0; i < treads.size(); i++) {
            // Half-slab spirals start one row above the lower floor: a BOTTOM slab
            // at lowerY+1 has its walkable surface at lowerY+1.5. The last two
            // treads sit in the upper slab row: the BOTTOM one closes its lower
            // half and the TOP one is flush with the 2F floor.
            int expectedY = kind == StairKind.STRAIGHT ? lowerY + 1 + i : lowerY + 1 + i / 2;
            if (treads.get(i).blockY() != expectedY) {
                throw new IllegalArgumentException(
                        "tread " + i + " must sit at y=" + expectedY
                                + ", got " + treads.get(i).blockY());
            }
        }
        if (!exitLanding.contains(upperDoorEdge.x(), upperDoorEdge.z())) {
            throw new IllegalArgumentException("upper door edge must sit on the exit landing");
        }
        if (!entryLanding.contains(lowerDoorEdge.x(), lowerDoorEdge.z())) {
            throw new IllegalArgumentException("lower door edge must sit on the entry landing");
        }
        if (exitLanding.contains(
                upperDoorEdge.x() + upperDoorEdge.side().dx(),
                upperDoorEdge.z() + upperDoorEdge.side().dz())) {
            throw new IllegalArgumentException("upper door edge must point out of the exit landing");
        }

        if (kind == StairKind.STRAIGHT) {
            if (turnDirection.isPresent()) {
                throw new IllegalArgumentException("straight stair cannot carry a turn direction");
            }
            if (ascentFacing.isEmpty()) {
                throw new IllegalArgumentException("straight stair needs an ascent facing");
            }
            if (!centerColumn.isEmpty()) {
                throw new IllegalArgumentException("straight stair cannot carry a center column");
            }
            for (StairTread tread : treads) {
                if (tread.footprint().area() != 2 || tread.shape() != StairShape.STRAIGHT) {
                    throw new IllegalArgumentException("straight tread must be 1x2 with STRAIGHT shape");
                }
                if (tread.half() != TreadHalf.BOTTOM) {
                    throw new IllegalArgumentException("straight tread needs a bottom surface");
                }
            }
            if (!openingCells.equals(footprintCells)) {
                throw new IllegalArgumentException(
                        "straight stair opening must equal the tread cells");
            }
        } else {
            if (ascentFacing.isPresent()) {
                throw new IllegalArgumentException("spiral stair has no single ascent facing");
            }
            if (turnDirection.isEmpty()) {
                throw new IllegalArgumentException("spiral stair needs a turn direction");
            }
            if (centerColumn.size() != 1) {
                throw new IllegalArgumentException(
                        "spiral stair needs exactly one center column cell");
            }
            if (openingCells.size() != 8) {
                throw new IllegalArgumentException(
                        "spiral opening covers the eight ring cells: " + openingCells.size());
            }
            for (StairTread tread : treads) {
                if (tread.footprint().area() != 1) {
                    throw new IllegalArgumentException("spiral tread must be 1x1");
                }
            }
            for (int i = 0; i < treads.size(); i++) {
                TreadHalf expected = i % 2 == 0 ? TreadHalf.BOTTOM : TreadHalf.TOP;
                if (treads.get(i).half() != expected) {
                    throw new IllegalArgumentException(
                            "spiral tread " + i + " must be " + expected + ", got "
                                    + treads.get(i).half());
                }
            }
        }
        treads = List.copyOf(treads);
    }

    private static CellSet unionTreads(List<StairTread> treads) {
        CellSet.Builder builder = CellSet.builder();
        for (StairTread tread : treads) {
            builder.add(tread.footprint());
        }
        return builder.build();
    }

    private static CellSet topTreads(List<StairTread> treads, int upperY) {
        CellSet.Builder builder = CellSet.builder();
        for (StairTread tread : treads) {
            if (tread.blockY() >= upperY - 2) {
                builder.add(tread.footprint());
            }
        }
        return builder.build();
    }

    /** Treads close enough to the upper floor that a slab above them would block the head. */
    public CellSet topTreadCells() {
        return topTreads(treads, upperY);
    }

    public boolean isStraight() {
        return kind == StairKind.STRAIGHT;
    }

    /** All tread footprint cells; the upper floor must leave them open. */
    public CellSet treadCells() {
        return unionTreads(treads);
    }

    public StairTread tread(int index) {
        return treads.get(index);
    }

    /** Floor-to-floor rise carried by this flight. */
    public int floorRise() {
        return upperY - lowerY;
    }

    /** Clear interior height above the lower floor: rise minus the upper slab. */
    public int clearHeight() {
        return floorRise() - 1;
    }

    /** Reuses the same horizontal flight one storey above, with no tread overlap. */
    public StairFlight nextStorey() {
        int rise = floorRise();
        if (kind == StairKind.STRAIGHT) {
            List<StairTread> raised = new java.util.ArrayList<>();
            for (int index = treads.size() - 1; index >= 0; index--) {
                StairTread source = treads.get(index);
                raised.add(new StairTread(source.footprint(), lowerY + rise + 1 + raised.size(),
                        Orientation.of(source.facing().facing().getOpposite()),
                        source.shape(), source.half()));
            }
            return new StairFlight(kind, hostRoomId, lowerY + rise, upperY + rise,
                    exitLanding, entryLanding, exitApproach, openingCells, centerColumn,
                    turnDirection, ascentFacing.map(facing ->
                            Orientation.of(facing.facing().getOpposite())), raised,
                    upperDoorEdge, lowerDoorEdge);
        }
        List<StairTread> raised = treads.stream().map(tread -> new StairTread(
                tread.footprint(), tread.blockY() + rise, tread.facing(), tread.shape(), tread.half()))
                .toList();
        return new StairFlight(kind, hostRoomId, lowerY + rise, upperY + rise,
                entryLanding, exitLanding, exitApproach, openingCells, centerColumn,
                turnDirection, ascentFacing, raised, lowerDoorEdge, upperDoorEdge);
    }
}
