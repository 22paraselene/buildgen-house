package com.buildgen.plan;

import com.buildgen.geom.Side;
import java.util.Objects;
import net.minecraft.core.Direction;

/**
 * The single 2D transformer from house-local coordinates to world coordinates.
 * All house geometry and placement use this class; no component keeps its own
 * direction table. Rotating the house means rotating {@code facing} clockwise.
 */
public final class Orientation {
    private final Direction facing;

    private Orientation(Direction facing) {
        this.facing = facing;
    }

    public static Orientation of(Direction facing) {
        Objects.requireNonNull(facing, "facing");
        if (!facing.getAxis().isHorizontal()) {
            throw new IllegalArgumentException("facing must be horizontal: " + facing);
        }
        return new Orientation(facing);
    }

    public Direction facing() {
        return facing;
    }

    public Direction right() {
        return facing.getClockWise();
    }

    /** The door face looks back at the player, opposite the house growth direction. */
    public Direction outwardNormal() {
        return facing.getOpposite();
    }

    public Orientation next() {
        return new Orientation(facing.getClockWise());
    }

    /**
     * Converts a house-local horizontal facing into a world facing. The plan's
     * {@code +z} axis is the growth/forward axis and its {@code +x} axis is
     * right; block states such as stairs, doors and panes must be rotated with
     * the house, otherwise a north-facing player gets east-labelled states.
     */
    public Direction toWorldDirection(Direction local) {
        Objects.requireNonNull(local, "local");
        return switch (local) {
            case EAST -> right();
            case WEST -> right().getOpposite();
            case SOUTH -> facing;
            case NORTH -> facing.getOpposite();
            default -> throw new IllegalArgumentException(
                    "local direction must be horizontal: " + local);
        };
    }

    public GridPos toWorld(GridPos origin, LocalPos local) {
        Direction right = right();
        int x = origin.x() + right.getStepX() * local.right() + facing.getStepX() * local.forward();
        int z = origin.z() + right.getStepZ() * local.right() + facing.getStepZ() * local.forward();
        return new GridPos(x, origin.y() + local.y(), z);
    }

    /** Converts a geometry {@link Side} to its matching horizontal {@link Direction}. */
    public static Direction directionOf(Side side) {
        Objects.requireNonNull(side, "side");
        return switch (side) {
            case NORTH -> Direction.NORTH;
            case EAST -> Direction.EAST;
            case SOUTH -> Direction.SOUTH;
            case WEST -> Direction.WEST;
        };
    }

    /** Converts a horizontal {@link Direction} to its matching geometry {@link Side}. */
    public static Side sideOf(Direction direction) {
        Objects.requireNonNull(direction, "direction");
        return switch (direction) {
            case NORTH -> Side.NORTH;
            case EAST -> Side.EAST;
            case SOUTH -> Side.SOUTH;
            case WEST -> Side.WEST;
            default -> throw new IllegalArgumentException("vertical direction: " + direction);
        };
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Orientation orientation && facing == orientation.facing;
    }

    @Override
    public int hashCode() {
        return facing.hashCode();
    }

    @Override
    public String toString() {
        return "Orientation[" + facing + "]";
    }
}
