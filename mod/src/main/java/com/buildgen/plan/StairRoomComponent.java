package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import java.util.List;
import net.minecraft.core.Direction;

/**
 * Stair annex and its whole flight as one layer-table component. Placement and
 * the reservation stay in the planner; the profile writes walls, straight
 * treads/fills, spiral half slabs and the center column layer by layer. The
 * table is authored with the host side as depth row zero: the host opening is
 * the middle cells of that row. A pack may replace any token with another
 * material or AIR; the planner writes no annex block itself.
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
        String profile = context.ground().stairProfile();
        return context.style().component(profile == null ? ID : profile);
    }

    @Override
    protected String ownerFor(ComponentPlacement placement) {
        return "component.stair_rooms";
    }

    @Override
    protected List<RenderTask> planRenders(
            ComponentContext context, ComponentSetting setting, ComponentWorld world) {
        var tasks = new java.util.ArrayList<RenderTask>();
        for (var reservation : context.ground().stairs()) {
            if (context.upperFloors().isEmpty()) {
                var span = new ComponentPlacement.StoreySpan(ComponentProfile.Anchor.STOREY_1,
                        context.floorY(), context.floorY() + context.ground().program().storeyHeight() + 1);
                tasks.add(new RenderTask(placement(context, context.ground().stairRoomFor(reservation),
                        reservation, List.of(span)), context, null));
                continue;
            }
            int lowerY = context.floorY();
            for (int index = 0; index < context.upperFloors().size(); index++) {
                UpperFloorPlan floor = context.upperFloors().get(index);
                StairFlight flight = context.flights().get(index);
                boolean mirror = flight.kind() == StairKind.STRAIGHT
                        && !flight.lowerDoorEdge().equals(reservation.entryDoorEdge());
                var lowerSpan = new ComponentPlacement.StoreySpan(
                        ComponentProfile.Anchor.STOREY_1, lowerY, floor.floorY());
                var lower = placement(context, context.ground().stairRoomFor(reservation),
                        reservation, List.of(lowerSpan));
                tasks.add(new RenderTask(mirror ? mirror(lower) : lower, context, null));
                int nextY = index + 1 < context.upperFloors().size()
                        ? context.upperFloors().get(index + 1).floorY() : context.roofY();
                var upperSpan = new ComponentPlacement.StoreySpan(
                        ComponentProfile.Anchor.STOREY_2, floor.floorY(), nextY);
                var placement = placement(context, context.ground().stairRoomFor(reservation),
                        reservation, List.of(upperSpan));
                tasks.add(new RenderTask(mirror ? mirror(placement) : placement, context,
                        index + 1 == context.upperFloors().size()
                                ? null : (cell, y, token) -> y == floor.floorY()));
                lowerY = floor.floorY();
            }
        }
        return List.copyOf(tasks);
    }

    private static ComponentPlacement placement(
            ComponentContext context, RoomPlan annex, StairReservation reservation,
            List<ComponentPlacement.StoreySpan> spans) {
        RectInt room = annex.bounds().orElse(null);
        if (room == null) {
            throw new PlanValidationException("stair_room", "committed stair has no fitting frame");
        }
        RectInt outer = new RectInt(
                room.x0() - 1, room.x1() + 1, room.z0() - 1, room.z1() + 1);
        Side hostSide = reservation.entryDoorEdge().side();
        Direction host = directionOf(hostSide);
        Direction inward = host.getOpposite();
        Direction tangent = reservation.kind() == StairKind.STRAIGHT
                ? reservation.ascentFacing().map(Orientation::facing)
                        .orElseGet(host::getClockWise)
                : host.getClockWise();
        int width = reservation.kind() == StairKind.STRAIGHT
                ? 11
                : (reservation.turnDirection().orElse(TurnDirection.CLOCKWISE)
                        == TurnDirection.CLOCKWISE ? 5 : 7);
        int depth = inward.getAxis() == Direction.Axis.X ? outer.width() : outer.height();
        if (depth != (reservation.kind() == StairKind.STRAIGHT ? 4 : 7)) {
            throw new PlanValidationException("stair_room", "committed stair has no fitting frame");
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
        if (spans.isEmpty()) {
            throw new PlanValidationException("stair_room", "stair placement has no storey span");
        }
        return new ComponentPlacement(
                annex, x, z, inward, tangent, inward.getOpposite(), width, spans, false);
    }

    private static ComponentPlacement mirror(ComponentPlacement placement) {
        RectInt room = placement.room().bounds().orElseThrow().expand(1);
        int x = placement.tangent().getStepX() == 0 ? placement.x()
                : room.x0() + room.x1() - 1 - placement.x();
        int z = placement.tangent().getStepZ() == 0 ? placement.z()
                : room.z0() + room.z1() - 1 - placement.z();
        return new ComponentPlacement(placement.room(), x, z, placement.inward(),
                placement.tangent().getOpposite(), placement.glyphNorth(), placement.width(),
                placement.storeys(), placement.confinedToRoom(), placement.profileVariant(),
                placement.owner());
    }

    private static int center(int low, int highExclusive) {
        return low + (highExclusive - low - 1) / 2;
    }

    private static Direction directionOf(Side side) {
        return Orientation.directionOf(side);
    }
}
