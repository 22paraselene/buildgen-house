package com.buildgen.plan;

import java.util.List;

/** Deterministic leaf positions before world-collision filtering. */
public record RoofFoliagePlan(
        List<Leaf> leaves,
        int eligibleColumns,
        int canopyColumns,
        int clusterCount) {

    public enum Kind {
        CANOPY,
        DRAPE
    }

    /** Cluster zero is invalid; step marks only the first diagonal down-step outside an eave. */
    public record Leaf(
            int x, int y, int z, int cluster, boolean accent, Kind kind, boolean step) {
        public Leaf(int x, int y, int z, int cluster, boolean accent, Kind kind) {
            this(x, y, z, cluster, accent, kind, false);
        }

        public Leaf {
            if (cluster < 1) {
                throw new IllegalArgumentException("foliage cluster must be positive");
            }
            if (kind == null) {
                throw new NullPointerException("kind");
            }
        }
    }

    public RoofFoliagePlan {
        leaves = List.copyOf(leaves);
        if (eligibleColumns < 0 || canopyColumns < 0 || clusterCount < 0) {
            throw new IllegalArgumentException("negative foliage statistics");
        }
    }

    public static RoofFoliagePlan empty() {
        return new RoofFoliagePlan(List.of(), 0, 0, 0);
    }
}
