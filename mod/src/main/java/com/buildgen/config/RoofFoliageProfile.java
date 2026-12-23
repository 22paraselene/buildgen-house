package com.buildgen.config;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Algorithmic roof foliage parameters; no authored grid or roof geometry. */
public record RoofFoliageProfile(
        String id,
        String woodRole,
        Map<String, BlockSelector> woodLeaves,
        Coverage coverage,
        Drape drape,
        Accents accents,
        Surfaces surfaces) {

    public record Coverage(
            int density,
            double clusterScale,
            double regularity,
            int minClusterSize,
            double ridgeWeight,
            double eaveWeight,
            double junctionWeight) {
        public Coverage {
            if (density < 0 || density > 100) {
                throw new ConfigException("roof foliage density must be 0..100: " + density);
            }
            if (!Double.isFinite(clusterScale) || clusterScale < 1.0 || clusterScale > 32.0) {
                throw new ConfigException("roof foliage clusterScale must be 1..32: " + clusterScale);
            }
            if (!Double.isFinite(regularity) || regularity < 0.0 || regularity > 1.0) {
                throw new ConfigException("roof foliage regularity must be 0..1: " + regularity);
            }
            if (minClusterSize < 1 || minClusterSize > 256) {
                throw new ConfigException(
                        "roof foliage minClusterSize must be 1..256: " + minClusterSize);
            }
            if (!Double.isFinite(ridgeWeight) || ridgeWeight < 0.0 || ridgeWeight > 4.0
                    || !Double.isFinite(eaveWeight) || eaveWeight < 0.0 || eaveWeight > 4.0
                    || !Double.isFinite(junctionWeight) || junctionWeight < 0.0
                    || junctionWeight > 4.0) {
                throw new ConfigException("roof foliage ridge/eave/junction weights must be 0..4");
            }
        }
    }

    public record Drape(boolean enabled, int chance, int maxLength, int minGap) {
        public Drape {
            if (chance < 0 || chance > 100) {
                throw new ConfigException("roof foliage drape chance must be 0..100: " + chance);
            }
            if (maxLength < 0 || maxLength > 12 || enabled && maxLength < 1) {
                throw new ConfigException(
                        "roof foliage drape maxLength must be 0..12 and positive when enabled");
            }
            if (minGap < 0 || minGap > 16) {
                throw new ConfigException("roof foliage drape minGap must be 0..16: " + minGap);
            }
        }
    }

    public record Accents(int chance, double patchScale, BlockSelector blocks) {
        public Accents {
            if (chance < 0 || chance > 100) {
                throw new ConfigException("roof foliage accent chance must be 0..100: " + chance);
            }
            if (!Double.isFinite(patchScale) || patchScale < 0.5 || patchScale > 16.0) {
                throw new ConfigException("roof foliage accent patchScale must be 0.5..16: "
                        + patchScale);
            }
            if (chance > 0 && blocks == null) {
                throw new ConfigException("roof foliage accents need blocks when chance is positive");
            }
        }
    }

    public record Surfaces(boolean lowerRoof, boolean annex) {
    }

    public RoofFoliageProfile {
        if (id == null || id.isBlank()) {
            throw new ConfigException("roof foliage id must not be blank");
        }
        if (woodRole == null || woodRole.isBlank()) {
            throw new ConfigException("roof foliage woodRole must not be blank");
        }
        Objects.requireNonNull(coverage, "coverage");
        Objects.requireNonNull(drape, "drape");
        Objects.requireNonNull(accents, "accents");
        Objects.requireNonNull(surfaces, "surfaces");
        if (woodLeaves == null || woodLeaves.isEmpty()) {
            throw new ConfigException("roof foliage woodLeaves must not be empty");
        }
        Map<String, BlockSelector> copy = new LinkedHashMap<>();
        for (Map.Entry<String, BlockSelector> entry : woodLeaves.entrySet()) {
            String wood = Objects.requireNonNull(entry.getKey(), "wood").trim()
                    .toLowerCase(java.util.Locale.ROOT);
            if (wood.isEmpty() || entry.getValue() == null) {
                throw new ConfigException("roof foliage woodLeaves has a blank entry");
            }
            copy.put(wood, entry.getValue());
        }
        woodLeaves = Map.copyOf(copy);
    }
}
