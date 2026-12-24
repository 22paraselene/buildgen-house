package com.buildgen.config;

import java.util.List;
import java.util.Objects;

/**
 * Room-order and placement tuning for the ground-floor planner. Every value
 * defaults to the shipped B1 behaviour, so an empty object changes nothing.
 * Hard invariants (connectivity, wall band, door graph, protected cells) are
 * not configurable.
 */
public record LayoutConfig(
        RoomOrder roomOrder,
        List<PassRule> passes,
        CandidateScan candidateScan,
        EntranceSkew entranceSkew,
        CornerAlignment cornerAlignment,
        FinalAlign finalAlign,
        WeldGaps weldGaps) {

    public static final LayoutConfig DEFAULT = new LayoutConfig(
            new RoomOrder(List.of(), 0),
            List.of(),
            new CandidateScan("CYCLIC", 3),
            new EntranceSkew(25, 6),
            new CornerAlignment(2),
            new FinalAlign(2, 1),
            new WeldGaps(3, 1));

    public record RoomOrder(List<String> sequence, int chance) {
        public RoomOrder {
            Objects.requireNonNull(sequence, "sequence");
            sequence = List.copyOf(sequence);
            if (chance < 0 || chance > 100) {
                throw new ConfigException("roomOrder chance must be 0..100: " + chance);
            }
            for (String id : sequence) {
                if (id == null || id.isBlank()) {
                    throw new ConfigException("roomOrder ids must not be blank");
                }
            }
        }
    }

    /** One optional layout stage; names are matched by the planner. */
    public record PassRule(String name, int chance) {
        public PassRule {
            if (name == null || name.isBlank()) {
                throw new ConfigException("layout pass name must not be blank");
            }
            if (chance < 0 || chance > 100) {
                throw new ConfigException("layout pass chance must be 0..100: " + chance);
            }
        }
    }

    public record CandidateScan(String mode, int headChoices) {
        public CandidateScan {
            if (!"CYCLIC".equals(mode)) {
                throw new ConfigException(
                        "unknown candidateScan mode '" + mode + "'; supported: CYCLIC");
            }
            if (headChoices < 1 || headChoices > 32) {
                throw new ConfigException("candidateScan headChoices must be 1..32");
            }
        }
    }

    public record EntranceSkew(int chance, int relaxFromAttempt) {
        public EntranceSkew {
            if (chance < 0 || chance > 100) {
                throw new ConfigException("entranceSkew chance must be 0..100: " + chance);
            }
            if (relaxFromAttempt < 0) {
                throw new ConfigException("entranceSkew relaxFromAttempt must be >= 0");
            }
        }
    }

    public record CornerAlignment(int range, int wallRange) {
        public CornerAlignment(int range) {
            this(range, 3);
        }

        public CornerAlignment {
            if (range < 0 || range > 16 || wallRange < 0 || wallRange > 16) {
                throw new ConfigException("cornerAlignment range and wallRange must be 0..16");
            }
        }
    }

    public record FinalAlign(int maxPasses, int step) {
        public FinalAlign {
            if (maxPasses < 0 || maxPasses > 16) {
                throw new ConfigException("finalAlign maxPasses must be 0..16");
            }
            if (step < 1 || step > 4) {
                throw new ConfigException("finalAlign step must be 1..4");
            }
        }
    }

    public record WeldGaps(int maxPasses, int step) {
        public WeldGaps {
            if (maxPasses < 0 || maxPasses > 16) {
                throw new ConfigException("weldGaps maxPasses must be 0..16");
            }
            if (step < 1 || step > 4) {
                throw new ConfigException("weldGaps step must be 1..4");
            }
        }
    }

    public LayoutConfig {
        roomOrder = roomOrder == null ? DEFAULT.roomOrder : roomOrder;
        passes = passes == null ? List.of() : List.copyOf(passes);
        candidateScan = candidateScan == null ? DEFAULT.candidateScan : candidateScan;
        entranceSkew = entranceSkew == null ? DEFAULT.entranceSkew : entranceSkew;
        cornerAlignment = cornerAlignment == null ? DEFAULT.cornerAlignment : cornerAlignment;
        finalAlign = finalAlign == null ? DEFAULT.finalAlign : finalAlign;
        weldGaps = weldGaps == null ? DEFAULT.weldGaps : weldGaps;
        for (PassRule pass : passes) {
            Objects.requireNonNull(pass, "layout pass");
        }
    }

    public int passChance(String name, int fallback) {
        for (PassRule pass : passes) {
            if (pass.name().equals(name)) {
                return pass.chance();
            }
        }
        return fallback;
    }
}
