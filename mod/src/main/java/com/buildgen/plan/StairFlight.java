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
 * full tread (bottom stairs) per block, so its tread count equals the rise
 * (5..6). A half-tread spiral has two slabs per block, so its tread count is
 * twice the rise (10..12) and consecutive treads alternate bottom and top
 * slabs. Both land on the upper floor in one storey height.</p>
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
        Objects.requireNonNull(upperDoorEdge, "upperDoorEdge");

        int expectedRise = kind == StairKind.STRAIGHT
                ? treads.size()
                : (treads.size() + 1) / 2 + 1;
        if (upperY != lowerY + expectedRise) {
            throw new IllegalArgumentException(
                    kind + " stair must rise " + expectedRise + " blocks"
                            + ": lowerY=" + lowerY + ", upperY=" + upperY);
        }
        if (kind == StairKind.STRAIGHT && (treads.size() < 5 || treads.size() > 6)) {
            throw new IllegalArgumentException(
                    "straight stair must have 5..6 treads, got " + treads.size());
        }
        if (kind == StairKind.SPIRAL && treads.size() != 8 && treads.size() != 9) {
            throw new IllegalArgumentException(
                    "spiral stair winds eight half treads plus one straight step, got "
                            + treads.size());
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
            // at lowerY+1 has its walkable surface at lowerY+1.5, and the last TOP
            // slab at upperY reaches surface upperY+1, flush with the upper slab.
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
                if (tread.half() != TreadHalf.BOTTOM && tread.half() != TreadHalf.FULL) {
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
            if (openingCells.size() != 8 && openingCells.size() != 9) {
                throw new IllegalArgumentException(
                        "spiral opening covers the eight ring cells plus the straight step: "
                                + openingCells.size());
            }
            for (StairTread tread : treads) {
                if (tread.footprint().area() != 1) {
                    throw new IllegalArgumentException("spiral tread must be 1x1");
                }
            }
            for (int i = 0; i < treads.size(); i++) {
                TreadHalf expected = i < 8
                        ? (i % 2 == 0 ? TreadHalf.BOTTOM : TreadHalf.TOP)
                        : TreadHalf.FULL;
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
}