package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import java.util.Objects;

/**
 * Multi-floor bundle: the committed ground plan, the room-based upper storey
 * and the stair segment that links them. Construction is the cross-check
 * between the three pieces; it deliberately rejects three-floor input instead
 * of emitting a partial building.
 *
 * <p>The upper structure no longer copies the whole ground projection: it must
 * be the room envelopes plus the stair core's one-cell envelope, and stay
 * inside the ground projection.</p>
 */
public record MultiFloorPlan(
        GroundFloorPlan ground,
        UpperFloorPlan upper,
        StairFlight stair) {

    public MultiFloorPlan {
        Objects.requireNonNull(ground, "ground");
        Objects.requireNonNull(upper, "upper");
        Objects.requireNonNull(stair, "stair");
        if (ground.effectiveFloors() < 2) {
            throw new PlanValidationException("multi_floor",
                    "multi-floor planning requires at least two effective floors, got "
                            + ground.effectiveFloors());
        }
        StairReservation reservation = ground.stair()
                .orElseThrow(() -> new PlanValidationException("multi_floor",
                        "two-floor plan requires a stair reservation"));
        if (stair.kind() != reservation.kind()) {
            throw new PlanValidationException("multi_floor",
                    "stair flight kind " + stair.kind() + " does not match reservation " + reservation.kind());
        }
        if (!stair.hostRoomId().equals(reservation.hostRoomId())) {
            throw new PlanValidationException("multi_floor",
                    "stair flight host does not match reservation host");
        }
        int lowerY = ground.floor().floorY();
        if (stair.lowerY() != lowerY) {
            throw new PlanValidationException("multi_floor",
                    "stair starts at y=" + stair.lowerY() + ", ground floor is y=" + lowerY);
        }
        if (upper.level() != UpperFloorPlan.LEVEL || upper.floorY() != stair.upperY()) {
            throw new PlanValidationException("multi_floor",
                    "upper floor level/y does not match the stair rise");
        }

        // The upper storey is planned independently of the ground projection:
        // its own support is generated with the upper structure, so walking out
        // of the ground footprint is legal here. Cross-floor checks below keep
        // the stair well, openings and slabs aligned.
        var geometry = ground.geometry(stair);
        CellSet expectedStructural = upper.rooms().structuralCells()
                .union(ShellBuilder.dilate(geometry.core()))
                .union(upper.openAirCells());
        if (!upper.structuralCells().equals(expectedStructural)) {
            throw validation("multi_floor",
                    "upper structure must be room envelopes plus the stair envelope and template voids",
                    upper.structuralCells().difference(expectedStructural)
                            .union(expectedStructural.difference(upper.structuralCells())),
                    upper.floorY());
        }
        if (!upper.stairCoreCells().equals(geometry.core())) {
            throw validation("multi_floor", "upper stair core does not match the reservation",
                    upper.stairCoreCells().difference(geometry.core())
                            .union(geometry.core().difference(upper.stairCoreCells())),
                    upper.floorY());
        }
        if (!upper.stairShaftOpeningCells().equals(geometry.opening())) {
            throw new PlanValidationException("multi_floor",
                    "upper stair opening does not match the stair flight");
        }
        if (!upper.exitLanding().equals(geometry.landing())) {
            throw new PlanValidationException("multi_floor",
                    "upper exit landing does not match the stair flight");
        }
        if (!upper.exitApproach().equals(geometry.approach())) {
            throw new PlanValidationException("multi_floor",
                    "upper exit approach does not match the stair flight");
        }
        if (!upper.centerColumn().equals(geometry.columns())) {
            throw new PlanValidationException("multi_floor",
                    "upper center column does not match the stair flight");
        }
        if (!upper.stairShaftOpeningCells().intersection(geometry.landing()).isEmpty()) {
            throw validation("multi_floor", "stair opening may not cover the exit landing",
                    upper.stairShaftOpeningCells().intersection(geometry.landing()), upper.floorY());
        }
        if (!upper.openAirCells().intersection(upper.stairCoreCells()).isEmpty()) {
            throw validation("multi_floor", "template void may not overlap the stair core",
                    upper.openAirCells().intersection(upper.stairCoreCells()), upper.floorY());
        }

        CellSet treads = geometry.topTreads();
        CellSet coveredTreads = upper.floorCells().intersection(treads);
        if (!coveredTreads.isEmpty()) {
            throw validation("multi_floor", "upper floor slab covers the top of a stair tread", coveredTreads,
                    upper.floorY());
        }
        CellSet openTreads = geometry.topTreads().difference(upper.stairShaftOpeningCells());
        if (!openTreads.isEmpty()) {
            throw validation("multi_floor", "stair opening leaves treads under the upper floor slab", openTreads,
                    upper.floorY());
        }
        CellSet coveredOpening = upper.floorCells().intersection(upper.stairShaftOpeningCells());
        if (!coveredOpening.isEmpty()) {
            throw validation("multi_floor", "upper floor slab covers the stair opening", coveredOpening, upper.floorY());
        }
        CellSet missingExit = geometry.landing().difference(upper.floorCells());
        if (!missingExit.isEmpty()) {
            throw validation("multi_floor", "exit landing has no upper floor slab", missingExit, upper.floorY());
        }
        if (!geometry.approach().isEmpty()) {
            CellSet missingApproach = geometry.approach().difference(upper.floorCells());
            if (!missingApproach.isEmpty()) {
                throw validation("multi_floor", "exit approach has no upper floor slab", missingApproach, upper.floorY());
            }
        }

        CellSet expectedFloor = upper.rooms().floorCells()
                .union(upper.entryLanding())
                .union(geometry.landing())
                .union(geometry.approach());
        CellSet mismatch = upper.floorCells().difference(expectedFloor)
                .union(expectedFloor.difference(upper.floorCells()));
        if (!mismatch.isEmpty()) {
            throw validation("multi_floor",
                    "upper floor slab must be room clear cells plus the exit landing and approach",
                    mismatch, upper.floorY());
        }
    }

    private static PlanValidationException validation(String stage, String message, CellSet cells, int y) {
        CellSet.Cell first = cells.iterator().next();
        return new PlanValidationException(stage,
                message + " at (" + first.x() + ", " + y + ", " + first.z() + ")");
    }
}
