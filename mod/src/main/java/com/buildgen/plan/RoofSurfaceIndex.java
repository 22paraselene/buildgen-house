package com.buildgen.plan;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;

/** Highest actual roof-surface row per column; decoration and gable walls are excluded. */
public record RoofSurfaceIndex(Map<RoofPlan.Column, Integer> surfaces) {
    public RoofSurfaceIndex {
        surfaces = Map.copyOf(surfaces);
    }

    public static RoofSurfaceIndex of(RoofPlan... roofs) {
        return of(List.of(roofs));
    }

    public static RoofSurfaceIndex of(List<RoofPlan> roofs) {
        Map<RoofPlan.Column, Integer> surfaces = new HashMap<>();
        for (RoofPlan roof : roofs) {
            for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : roof.cells().entrySet()) {
                surfaces.merge(entry.getKey(), entry.getValue().y(), Math::max);
            }
            for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : roof.underRoofs().entrySet()) {
                surfaces.merge(entry.getKey(), entry.getValue().y(), Math::max);
            }
        }
        return new RoofSurfaceIndex(surfaces);
    }

    public OptionalInt surfaceY(int x, int z) {
        Integer y = surfaces.get(new RoofPlan.Column(x, z));
        return y == null ? OptionalInt.empty() : OptionalInt.of(y);
    }

}
