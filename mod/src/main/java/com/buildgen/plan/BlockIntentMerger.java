package com.buildgen.plan;

/**
 * Single conflict-resolution rule for block intents occupying one position.
 * Shared by {@link ComponentWorld} during planning and {@link BlockIntentCompiler}
 * when compiling world intents so both phases never disagree on replaceable
 * intents or priority collisions.
 */
final class BlockIntentMerger {
    private BlockIntentMerger() {
    }

    /**
     * Returns {@code true} when {@code candidate} should replace {@code existing}.
     * Throws {@link PlanValidationException} when two non-replaceable intents with
     * different block states claim the same position at equal priority.
     */
    static boolean replaces(
            BlockSpec existingState,
            String existingOwner,
            int existingPriority,
            boolean existingReplaceable,
            BlockSpec candidateState,
            String candidateOwner,
            int candidatePriority,
            boolean candidateReplaceable,
            String positionLabel) {
        if (existingState.equals(candidateState)) {
            if (existingReplaceable && !candidateReplaceable) {
                return true;
            }
            return !existingReplaceable && !candidateReplaceable
                    && candidatePriority > existingPriority;
        }
        // Replace-mode-2 decorations never displace an existing planned block.
        if (candidateReplaceable) {
            return false;
        }
        if (existingReplaceable) {
            return true;
        }
        if (existingPriority != candidatePriority) {
            return candidatePriority > existingPriority;
        }
        throw new PlanValidationException(
                "conflict",
                positionLabel + " 同时要求 " + existingState.id() + "（" + existingOwner
                        + "）与 " + candidateState.id() + "（" + candidateOwner + "）");
    }
}
