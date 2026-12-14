package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.Direction;

/**
 * One code-selected site and the actual vertical bands available to its profile.
 * The variant selects data, never permission to replace an existing structure.
 */
public record ComponentPlacement(
        RoomPlan room,
        int x,
        int z,
        Direction inward,
        Direction tangent,
        Direction glyphNorth,
        int width,
        List<StoreySpan> storeys,
        boolean confinedToRoom,
        String profileVariant,
        String owner) {

    public static final String DEFAULT_PROFILE = "";

    public ComponentPlacement {
        Objects.requireNonNull(inward, "inward");
        Objects.requireNonNull(tangent, "tangent");
        Objects.requireNonNull(glyphNorth, "glyphNorth");
        profileVariant = Objects.requireNonNull(profileVariant, "profileVariant");
        owner = Objects.requireNonNull(owner, "owner");
        if (inward.getStepY() != 0 || tangent.getStepY() != 0 || glyphNorth.getStepY() != 0) {
            throw new IllegalArgumentException("component directions must be horizontal");
        }
        if (inward.getAxis() == tangent.getAxis()) {
            throw new IllegalArgumentException("component tangent must be perpendicular to inward");
        }
        if (width < 1) {
            throw new IllegalArgumentException("component width must be positive");
        }
        storeys = List.copyOf(storeys);
        if (storeys.isEmpty()) {
            throw new IllegalArgumentException("component placement needs a storey");
        }
    }

    public ComponentPlacement(
            RoomPlan room, int x, int z, Direction inward, Direction glyphNorth, int width,
            List<StoreySpan> storeys, boolean confinedToRoom) {
        this(room, x, z, inward, inward.getCounterClockWise(), glyphNorth, width,
                storeys, confinedToRoom, DEFAULT_PROFILE, "");
    }

    public ComponentPlacement(
            RoomPlan room, int x, int z, Direction inward, Direction tangent,
            Direction glyphNorth, int width, List<StoreySpan> storeys,
            boolean confinedToRoom) {
        this(room, x, z, inward, tangent, glyphNorth, width, storeys,
                confinedToRoom, DEFAULT_PROFILE, "");
    }

    public ComponentPlacement(
            RoomPlan room,
            int x,
            int z,
            Direction inward,
            Direction tangent,
            Direction glyphNorth,
            int width,
            List<StoreySpan> storeys,
            boolean confinedToRoom,
            String profileVariant) {
        this(room, x, z, inward, tangent, glyphNorth, width, storeys,
                confinedToRoom, profileVariant, "");
    }

    /** Row zero is the back row, row one the anchor, row two the inward row. */
    public int[] cell(int depth, int tangentIndex) {
        int depthOffset = depth - 1;
        return new int[] {
                x + inward.getStepX() * depthOffset + tangent.getStepX() * tangentIndex,
                z + inward.getStepZ() * depthOffset + tangent.getStepZ() * tangentIndex};
    }

    /** The ceiling row is excluded: a storey contains its floor and clear rows. */
    public record StoreySpan(ComponentProfile.Anchor anchor, int floorY, int ceilingY) {
        public StoreySpan {
            if (anchor != ComponentProfile.Anchor.STOREY_1
                    && anchor != ComponentProfile.Anchor.STOREY_2) {
                throw new IllegalArgumentException("not a storey anchor: " + anchor);
            }
            if (ceilingY <= floorY) {
                throw new IllegalArgumentException("storey ceiling must be above its floor");
            }
        }

        public int height() {
            return ceilingY - floorY;
        }
    }
}
