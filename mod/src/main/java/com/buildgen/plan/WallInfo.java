package com.buildgen.plan;

import java.util.Collections;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * One wall cell of a {@link BuildingShell}. The cell is planar: {@link #pos()}
 * carries the floor height only as a representative Y, since this stage works
 * on the per-storey grid.
 *
 * <p>{@code roomIds} are the ids of the rooms whose clear cells touch this wall
 * cell from any 4-neighbour side. They are sorted and immutable; two or more
 * ids mean the wall is shared. {@code shaftAdjacent} means the stair shaft is
 * a 4-neighbour of this cell.</p>
 */
public record WallInfo(
        GridPos pos,
        Set<String> roomIds,
        boolean exterior,
        boolean shaftAdjacent,
        boolean entryDoorWall) {

    public WallInfo {
        Objects.requireNonNull(pos, "pos");
        Objects.requireNonNull(roomIds, "roomIds");
        roomIds = Collections.unmodifiableSet(new TreeSet<>(roomIds));
    }

    /** True when at least two distinct room clear sets touch this wall cell. */
    public boolean shared() {
        return roomIds.size() >= 2;
    }
}