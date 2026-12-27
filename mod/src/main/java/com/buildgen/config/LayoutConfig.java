package com.buildgen.config;

import com.buildgen.geom.Side;
import java.util.List;
import java.util.Objects;

/**
 * Room-order and placement tuning for the ground-floor planner. Every value
 * defaults to the shipped B1 behaviour, so an empty object changes nothing.
 * Hard invariants (connectivity, wall band, door graph, protected cells) are
 * not configurable.
 */
public record LayoutConfig(
        Mode mode,
        RoomOrder roomOrder,
        List<PassRule> passes,
        CandidateScan candidateScan,
        EntranceSkew entranceSkew,
        CornerAlignment cornerAlignment,
        FinalAlign finalAlign,
        WeldGaps weldGaps,
        List<Attachment> attached,
        BayLayout bays,
        List<Composition> compositions,
        List<CompositionGroup> compositionGroups,
        AisleLayout aisles, String entry, VerticalLayout vertical, boolean openHalls,
        List<String> compositionArcades, Integer compositionArcadeStep, Integer compositionArcadeOpenHeight,
        boolean adaptiveCompositionArcades, List<String> insetSideRooms) {

    public enum Mode { ORGANIC, ALIGNED, AXIAL }

    public record Attachment(String room, String host, Side side, int offset) {
        public Attachment {
            if (room.isBlank() || host.isBlank() || room.equals(host)) {
                throw new ConfigException("layout attachment needs different room and host ids");
            }
            Objects.requireNonNull(side, "side");
        }
    }

    public record Composition(String room, String host, List<Side> sides, int offsetMin, int offsetMax) {
        public Composition {
            sides = List.copyOf(sides);
            if (room.isBlank() || host.isBlank() || room.equals(host) || sides.isEmpty()
                    || sides.stream().anyMatch(Objects::isNull) || offsetMin > offsetMax) {
                throw new ConfigException("layout composition needs room, host, sides and an ordered offset range");
            }
        }
    }

    public record CompositionChoice(String room, List<String> hosts, List<Side> sides,
            int offsetMin, int offsetMax, int inside, String mirror, int weight) {
        public CompositionChoice {
            hosts = List.copyOf(hosts);
            sides = List.copyOf(sides);
            if (room.isBlank() || hosts.isEmpty() || hosts.stream().anyMatch(String::isBlank)
                    || hosts.contains(room) || sides.isEmpty() || offsetMin > offsetMax || inside < 0 || weight < 1
                    || mirror != null && (mirror.isBlank() || mirror.equals(room) || hosts.contains(mirror))) {
                throw new ConfigException("layout.compose choice needs room, host(s), sides, valid offsets and weight");
            }
        }
        public List<String> members() { return mirror == null ? List.of(room) : List.of(room, mirror); }
    }

    public record CompositionGroup(String id, int emptyWeight, List<CompositionChoice> choices) {
        public CompositionGroup {
            choices = List.copyOf(choices);
            if (id.isBlank() || emptyWeight < 0 || choices.isEmpty()) {
                throw new ConfigException("layout.compose group needs a name, choices and nonnegative emptyWeight");
            }
        }
    }

    public boolean composed() { return !compositions.isEmpty() || !compositionGroups.isEmpty(); }

    public LayoutConfig(Mode mode, RoomOrder roomOrder, List<PassRule> passes, CandidateScan candidateScan,
            EntranceSkew entranceSkew, CornerAlignment cornerAlignment, FinalAlign finalAlign, WeldGaps weldGaps) {
        this(mode, roomOrder, passes, candidateScan, entranceSkew, cornerAlignment, finalAlign, weldGaps, List.of(), null, List.of(), List.of(), null, null, null, false, List.of(), null, null, false, List.of());
    }

    public LayoutConfig(Mode mode, RoomOrder roomOrder, List<PassRule> passes, CandidateScan candidateScan,
            EntranceSkew entranceSkew, CornerAlignment cornerAlignment, FinalAlign finalAlign, WeldGaps weldGaps,
            List<Attachment> attached) {
        this(mode, roomOrder, passes, candidateScan, entranceSkew, cornerAlignment, finalAlign, weldGaps, attached, null, List.of(), List.of(), null, null, null, false, List.of(), null, null, false, List.of());
    }

    public LayoutConfig(RoomOrder roomOrder, List<PassRule> passes, CandidateScan candidateScan,
            EntranceSkew entranceSkew, CornerAlignment cornerAlignment, FinalAlign finalAlign,
            WeldGaps weldGaps) {
        this(Mode.ORGANIC, roomOrder, passes, candidateScan, entranceSkew,
                cornerAlignment, finalAlign, weldGaps);
    }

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
        insetSideRooms = List.copyOf(insetSideRooms);
        Objects.requireNonNull(mode, "layout mode");
        compositions = List.copyOf(compositions);
        compositionGroups = List.copyOf(compositionGroups);
        compositionArcades = List.copyOf(compositionArcades);
        if (compositionArcadeStep != null && compositionArcadeStep < 3
                || compositionArcadeOpenHeight != null && compositionArcadeOpenHeight < 2) {
            throw new ConfigException("layout.compositionArcadeStep must be >= 3 and layout.compositionArcadeOpenHeight must be >= 2");
        }
        if (!compositionArcades.isEmpty()) {
            var members = new java.util.HashSet<String>();
            for (var join : compositions) members.add(join.room());
            for (var group : compositionGroups) for (var choice : group.choices()) members.addAll(choice.members());
            if (aisles == null || aisles.structure() == null || !openHalls
                    || compositionArcades.stream().distinct().count() != compositionArcades.size()
                    || !members.containsAll(compositionArcades)) {
                throw new ConfigException("layout.compositionArcades needs distinct composed rooms, openHalls and aisles.structure");
            }
        }
        attached = List.copyOf(attached);
        if (!attached.isEmpty() && mode == Mode.ORGANIC) {
            throw new ConfigException("layout.attached requires ALIGNED or AXIAL mode");
        }
        if (attached.stream().map(Attachment::room).distinct().count() != attached.size()) {
            throw new ConfigException("layout.attached may place a room only once");
        }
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
