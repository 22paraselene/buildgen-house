package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.Direction;

/**
 * Stair annex walls as a layer-table component. Placement and the stair
 * reservation stay in the planner; the component owns the wall ring around the
 * committed annex. The table is authored with the host side as depth row zero:
 * the host opening is the middle cells of that row, and all three other sides
 * plus the two host corners are WALL by default. A pack may replace any token
 * with another material or AIR; the planner never writes an annex wall itself.
 */
public final class StairRoomComponent extends ProfiledHouseComponent {
    public static final String ID = "stair_rooms";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Phase phase() {
        return Phase.BEFORE_OPENINGS;
    }

    @Override
    protected ComponentProfile profile(ComponentContext context) {
        return context.style().component("stair_rooms");
    }

    @Override
    protected String ownerFor(ComponentPlacement placement) {
        return "component.stair_rooms";
    }

    @Override
    protected List<ComponentPlacement> planPlacements(
            ComponentContext context, ComponentSetting setting, ComponentWorld world) {
        Optional<RoomPlan> annex = context.ground().stairRoom();
        Optional<StairReservation> reservation = context.ground().stair();
        if (annex.isEmpty() || reservation.isEmpty()) {
            return List.of();
        }
        ComponentPlacement placement = placement(context, annex.get(), reservation.get());
        return placement == null ? List.of() : List.of(placement);
    }

    private static ComponentPlacement placement(
            ComponentContext context, RoomPlan annex, StairReservation reservation) {
        RectInt room = annex.bounds().orElse(null);
        if (room == null) {
            return null;
        }
        RectInt outer = new RectInt(
                room.x0() - 1, room.x1() + 1, room.z0() - 1, room.z1() + 1);
        Side hostSide = reservation.entryDoorEdge().side();
        Direction host = directionOf(hostSide);
        Direction inward = host.getOpposite();
        Direction tangent = host.getClockWise();
        int width = tangent.getAxis() == Direction.Axis.X ? outer.width() : outer.height();
        if (reservation.kind() == StairKind.STRAIGHT && width != 11) {
            return null;
        }
        if (reservation.kind() == StairKind.SPIRAL && width != 5 && width != 7) {
            return null;
        }
        int depth = inward.getAxis() == Direction.Axis.X ? outer.width() : outer.height();
        if (depth != (reservation.kind() == StairKind.STRAIGHT ? 4 : 7)) {
            return null;
        }
        int hostX = switch (host) {
            case EAST -> outer.x1() - 1;
            case WEST -> outer.x0();
            default -> center(outer.x0(), outer.x1());
        };
        int hostZ = switch (host) {
            case NORTH -> outer.z0();
            case SOUTH -> outer.z1() - 1;
            default -> center(outer.z0(), outer.z1());
        };
        int x = hostX + inward.getStepX();
        int z = hostZ + inward.getStepZ();
        return new ComponentPlacement(
                annex, x, z, inward, tangent, tangent, width,
                List.of(new ComponentPlacement.StoreySpan(
                        ComponentProfile.Anchor.STOREY_1,
                        context.floorY(),
                        context.floorY() + context.ground().program().storeyHeight())),
                false);
    }

    private static int center(int low, int highExclusive) {
        return low + (highExclusive - low - 1) / 2;
    }

    private static Direction directionOf(Side side) {
        return switch (side) {
            case NORTH -> Direction.NORTH;
            case EAST -> Direction.EAST;
            case SOUTH -> Direction.SOUTH;
            case WEST -> Direction.WEST;
        };
    }
}
