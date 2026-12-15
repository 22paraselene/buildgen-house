package com.buildgen.plan;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds the world position conflict table. Identical states at one position
 * are deduplicated; different states are resolved only by an explicit priority
 * difference (higher wins). Equal priority is an error, so the last writer can
 * never silently overwrite another component.
 */
public final class BlockIntentCompiler {
    private BlockIntentCompiler() {
    }

    public static List<WorldIntent> compile(HousePlan plan, GenerationContext context) {
        Orientation orientation = context.orientation();
        Map<GridPos, WorldIntent> resolved = new LinkedHashMap<>();

        for (BlockIntent intent : plan.localIntents()) {
            GridPos worldPos = orientation.toWorld(context.origin(), intent.pos());
            WorldIntent candidate = new WorldIntent(worldPos, intent.state(), intent.owner(),
                    intent.priority(), intent.onlyIfReplaceable());
            WorldIntent existing = resolved.get(worldPos);
            if (existing == null) {
                resolved.put(worldPos, candidate);
                continue;
            }
            if (existing.state().equals(candidate.state())) {
                if (existing.onlyIfReplaceable() && !candidate.onlyIfReplaceable()) {
                    resolved.put(worldPos, candidate);
                }
                continue;
            }
            // Decoration never displaces anything, whatever its priority says.
            if (candidate.onlyIfReplaceable()) {
                continue;
            }
            if (existing.onlyIfReplaceable()) {
                resolved.put(worldPos, candidate);
                continue;
            }
            if (existing.priority() != candidate.priority()) {
                if (candidate.priority() > existing.priority()) {
                    resolved.put(worldPos, candidate);
                }
                continue;
            }
            throw new PlanValidationException(
                    "conflict",
                    "位置 " + worldPos + " 同时要求 " + existing.state().id() + "（" + existing.owner()
                            + "）与 " + candidate.state().id() + "（" + candidate.owner() + "）");
        }

        List<WorldIntent> result = new ArrayList<>(resolved.values());
        result.sort(Comparator.comparingInt((WorldIntent intent) -> intent.pos().y())
                .thenComparingInt(intent -> intent.pos().x())
                .thenComparingInt(intent -> intent.pos().z()));
        return List.copyOf(result);
    }
}
