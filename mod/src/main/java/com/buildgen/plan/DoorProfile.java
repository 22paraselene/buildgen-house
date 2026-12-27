package com.buildgen.plan;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * One selectable door variant: its connectivity group, how many leaves it has
 * and the default weight it carries inside its group. A profile never changes
 * the door graph; a double profile only adds a second leaf on the same wall
 * run, so the room adjacency of the {@link DoorPlan} stays one edge per door.
 *
 * <p>The standard profiles reproduce the historical wide-door ratios:
 * {@code entry} is single 20 / double 80 and {@code room} is single 75 /
 * double 25. Configuration may override the weights, but a profile whose
 * {@link #use()} does not match its group is invalid and must fail at load
 * time; an interior profile is never used for an exterior door or vice versa.</p>
 */
public record DoorProfile(String id, DoorKind use, int leafCount, int defaultWeight) {
    /** Group id of the entry-door weight list. */
    public static final String ENTRY_GROUP = "entry";
    /** Group id of the room-door weight list; upper room doors reuse it. */
    public static final String ROOM_GROUP = "room";

    public static final DoorProfile ENTRY_SINGLE =
            new DoorProfile("entry_door_single", DoorKind.ENTRY, 1, 20);
    public static final DoorProfile ENTRY_DOUBLE =
            new DoorProfile("entry_door_double", DoorKind.ENTRY, 2, 80);
    public static final DoorProfile ROOM_SINGLE =
            new DoorProfile("room_door_single", DoorKind.ROOM, 1, 75);
    public static final DoorProfile ROOM_DOUBLE =
            new DoorProfile("room_door_double", DoorKind.ROOM, 2, 25);

    /** Bundled lookup, including zero-weight profiles enabled only by explicit building rules. */
    public static final List<DoorProfile> DEFAULTS =
            List.of(ENTRY_SINGLE, ENTRY_DOUBLE, ROOM_SINGLE, ROOM_DOUBLE,
                    new DoorProfile("library_entry", DoorKind.ENTRY, 2, 0));

    public DoorProfile {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(use, "use");
        if (id.isBlank()) {
            throw new IllegalArgumentException("door profile id must not be blank");
        }
        if (leafCount != 1 && leafCount != 2) {
            throw new IllegalArgumentException(
                    "door profile '" + id + "' has an unsupported leaf count: " + leafCount);
        }
        if (defaultWeight < 0) {
            throw new IllegalArgumentException(
                    "door profile '" + id + "' has a negative weight: " + defaultWeight);
        }
    }

    public boolean doubleLeaf() {
        return leafCount == 2;
    }

    /** The weight-list group this profile belongs to. */
    public String group() {
        return groupOf(use);
    }

    /** The weight-list group id for a door purpose. */
    public static String groupOf(DoorKind use) {
        Objects.requireNonNull(use, "use");
        return use == DoorKind.ENTRY ? ENTRY_GROUP : ROOM_GROUP;
    }

    /** A profile by id from the bundled set, or empty. */
    public static Optional<DoorProfile> find(String id) {
        Objects.requireNonNull(id, "id");
        return DEFAULTS.stream().filter(profile -> profile.id().equals(id)).findFirst();
    }

    /** The bundled profile with the given leaf count for a door purpose. */
    public static DoorProfile bundled(DoorKind use, int leafCount) {
        return DEFAULTS.stream()
                .filter(profile -> profile.use() == use && profile.leafCount() == leafCount)
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "no bundled door profile for " + use + " with " + leafCount + " leaves"));
    }

    /** The single-leaf fallback of the same purpose. */
    public static DoorProfile singleFallback(DoorKind use) {
        return bundled(use, 1);
    }

    /**
     * A profile is usable for a door only when its group matches. The caller
     * passes {@code exterior} because the ENTRY door is the only exterior door.
     */
    public void requireGroup(boolean exterior) {
        DoorKind expected = exterior ? DoorKind.ENTRY : DoorKind.ROOM;
        if (use != expected) {
            throw new IllegalArgumentException("door profile '" + id + "' is configured for "
                    + use + " but used for " + expected);
        }
    }
}
