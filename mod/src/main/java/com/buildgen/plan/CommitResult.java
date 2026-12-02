package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import java.util.Objects;

/**
 * Outcome of a room transaction. A rejected result carries the original
 * {@link FloorPlan} reference; an accepted result carries a new immutable plan.
 */
public record CommitResult(
        boolean accepted,
        FloorPlan plan,
        CommitFailure failure,
        String detail,
        CellSet blockingCells) {

    public CommitResult {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(failure, "failure");
        Objects.requireNonNull(detail, "detail");
        Objects.requireNonNull(blockingCells, "blockingCells");
        if (accepted && failure != CommitFailure.NONE) {
            throw new IllegalArgumentException("accepted result requires failure NONE");
        }
        if (!accepted && failure == CommitFailure.NONE) {
            throw new IllegalArgumentException("rejected result requires a failure reason");
        }
    }

    public static CommitResult accepted(FloorPlan plan, String detail) {
        return new CommitResult(true, plan, CommitFailure.NONE, detail, empty());
    }

    public static CommitResult rejected(
            FloorPlan original,
            CommitFailure failure,
            String detail,
            CellSet blockingCells) {
        Objects.requireNonNull(failure, "failure");
        if (failure == CommitFailure.NONE) {
            throw new IllegalArgumentException("rejected result requires a failure reason");
        }
        return new CommitResult(false, original, failure, detail, blockingCells);
    }

    private static CellSet empty() {
        return CellSet.builder().build();
    }
}