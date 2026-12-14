package com.buildgen.config;

import com.buildgen.style.MaterialSlot;
import java.util.Objects;

/**
 * Per-style rules for the generic rectangular room structure. Geometry stays in
 * RoomPlan/RoomCeilingPlan; this profile only switches which parts are emitted
 * and which material slots they use.
 */
public record RoomStructureProfile(
        String id,
        boolean cornerPosts,
        boolean ceilingCap,
        BeamRing beamRing,
        TrimRule trim,
        FillRule fill) {

    public record BeamRing(boolean enabled, MaterialSlot slot) {
        public BeamRing {
            Objects.requireNonNull(slot, "beam slot");
        }
    }

    public record TrimRule(boolean enabled, MaterialSlot slot, int minArea) {
        public TrimRule {
            Objects.requireNonNull(slot, "trim slot");
            if (minArea < 0) {
                throw new ConfigException("trim minArea must be >= 0: " + minArea);
            }
        }
    }

    public record FillRule(boolean enabled, MaterialSlot slot) {
        public FillRule {
            Objects.requireNonNull(slot, "fill slot");
        }
    }

    public RoomStructureProfile {
        if (id == null || id.isBlank()) {
            throw new ConfigException("room structure profile id must not be blank");
        }
        Objects.requireNonNull(beamRing, "beamRing");
        Objects.requireNonNull(trim, "trim");
        Objects.requireNonNull(fill, "fill");
    }
}
