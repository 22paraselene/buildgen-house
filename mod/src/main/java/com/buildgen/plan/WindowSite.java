package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import net.minecraft.core.Direction;

/**
 * One wall-window site the code selected: the component anchor column, the run
 * direction, the glass width and the actual storey band the window belongs to.
 * The layer table decides the frame, sill and pane rows.
 */
public record WindowSite(
        RoomPlan room,
        int x,
        int z,
        Direction inward,
        Direction tangent,
        Direction glyphNorth,
        int glassWidth,
        ComponentProfile.Anchor anchor,
        int floorY,
        int ceilingY) {

    public WindowSite {
        java.util.Objects.requireNonNull(room, "room");
        java.util.Objects.requireNonNull(inward, "inward");
        java.util.Objects.requireNonNull(tangent, "tangent");
        java.util.Objects.requireNonNull(glyphNorth, "glyphNorth");
        if (glassWidth < 1 || glassWidth > 3) {
            throw new IllegalArgumentException("window glass width must be 1..3: " + glassWidth);
        }
        if (inward.getStepY() != 0 || tangent.getStepY() != 0 || glyphNorth.getStepY() != 0
                || inward.getAxis() == tangent.getAxis()) {
            throw new IllegalArgumentException("window directions must be horizontal and orthogonal");
        }
        if (anchor != ComponentProfile.Anchor.STOREY_1
                && anchor != ComponentProfile.Anchor.STOREY_2) {
            throw new IllegalArgumentException("window site needs a storey anchor: " + anchor);
        }
        if (ceilingY <= floorY) {
            throw new IllegalArgumentException("window storey must have a positive height");
        }
    }

    /** Component grid width: the glass columns plus one wall column on each side. */
    public int componentWidth() {
        return glassWidth + 2;
    }
}
