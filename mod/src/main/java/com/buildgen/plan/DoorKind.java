package com.buildgen.plan;

/**
 * Connectivity role of a planned door. {@code ENTRY} connects the entry hall
 * to the outdoor landing and {@code ROOM} connects two rooms.
 *
 * <p>Stair and corridor connections are not doors: they are
 * {@link Passage} openings without a door block.</p>
 */
public enum DoorKind {
    ENTRY,
    ROOM
}