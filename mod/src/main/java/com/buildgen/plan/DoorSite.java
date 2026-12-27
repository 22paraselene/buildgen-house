package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.Direction;

/**
 * One door decided by the door graph or the upper-storey door pass, ready for a
 * layer-table component. The component width is three for a single leaf and
 * four for a double leaf; the wall plane is the middle depth row.
 *
 * <p>For a double door the placement origin is the right leaf when looking along
 * the facing direction, so the table columns always mean right leaf, left leaf.
 * The component tangent is {@code facing.getClockWise()} (the left jamb side),
 * which keeps the authored hinge labels correct under every house rotation.</p>
 */
public record DoorSite(
        RoomPlan room,
        GridPos wallCell,
        Direction facing,
        DoorVariantPlanner.Layout layout,
        int floorY,
        String owner) {

    public DoorSite {
        Objects.requireNonNull(wallCell, "wallCell");
        Objects.requireNonNull(facing, "facing");
        Objects.requireNonNull(layout, "layout");
        Objects.requireNonNull(owner, "owner");
        if (!facing.getAxis().isHorizontal()) {
            throw new IllegalArgumentException("door facing must be horizontal: " + facing);
        }
        if (layout.doubleLeaf() != (layout.leaves().size() == 2)) {
            throw new IllegalArgumentException("door layout leaf count is inconsistent");
        }
    }

    public static DoorSite ground(Door door, RoomPlan room, DoorVariantPlanner.Layout layout) {
        Objects.requireNonNull(door, "door");
        return new DoorSite(room, door.wallCell(),
                DoorVariantPlanner.directionOf(door.axis()), layout, door.wallCell().y(),
                "door." + door.kind().name().toLowerCase(java.util.Locale.ROOT));
    }

    public static DoorSite upper(
            RoomPlan room, GridPos wall, Direction facing, DoorVariantPlanner.Layout layout) {
        return new DoorSite(room, wall, facing, layout, wall.y(),
                "door." + (room == null ? "room" : room.id()));
    }

    public String profileId() {
        return layout.profile().id();
    }

    public boolean doubleLeaf() {
        return layout.doubleLeaf();
    }

    public int componentWidth() {
        return doubleLeaf() ? 4 : 3;
    }

    public Direction tangent() {
        return facing.getClockWise();
    }

    public Direction inward() {
        return facing.getOpposite();
    }

    /** Table column zero for a double door is the right leaf; single stays centered. */
    public int originX() {
        return doubleLeaf() ? origin().x() : wallCell.x();
    }

    public int originZ() {
        return doubleLeaf() ? origin().z() : wallCell.z();
    }

    private GridPos origin() {
        Direction tangent = tangent();
        GridPos first = layout.leaves().get(0).cell();
        GridPos second = layout.leaves().get(1).cell();
        int firstCoord = first.x() * tangent.getStepX() + first.z() * tangent.getStepZ();
        int secondCoord = second.x() * tangent.getStepX() + second.z() * tangent.getStepZ();
        return firstCoord <= secondCoord ? first : second;
    }

    /** The placement writes the door and its wall frame across the wall depth. */
    public ComponentPlacement placement(ComponentProfile profile, int storeyHeight) {
        return ComponentPlacement.atWall(
                room, originX(), originZ(), inward(), tangent(), facing,
                componentWidth(),
                List.of(new ComponentPlacement.StoreySpan(
                        com.buildgen.config.ComponentProfile.Anchor.STOREY_1,
                        floorY, floorY + storeyHeight)),
                false, profileId(), owner, profile);
    }
}
