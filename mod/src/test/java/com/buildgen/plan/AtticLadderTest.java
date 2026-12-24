package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.csg.CsgBuilding;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.PlainsStyleProfile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/**
 * Integration rules for the attic ladder: wall-adjacent column, ceiling opening,
 * solid wall run behind every ladder block, slope-boundary distance, door
 * clearance, at most two ladders in different rooms, and a clear lateral exit.
 */
class AtticLadderTest {
    private static final MaterialPalette PALETTE =
            MaterialResolver.resolve(new PlainsStyleProfile(), 0L);
    private static final Direction[] WALL_SIDES = {
        Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};

    @Test
    void laddersFollowTheAtticRules() {
        int withLadder = 0;
        int withSecond = 0;
        int single = 0;
        int two = 0;
        for (long seed = 0; seed < 30; seed++) {
            House house = House.of(seed, Direction.NORTH);
            if (house.floors() == 1) {
                single++;
            } else {
                two++;
            }
            assertTrue(house.ladders().size() <= 2, "seed " + seed);
            if (house.ladders().isEmpty()) {
                continue;
            }
            withLadder++;
            if (house.ladders().size() == 2) {
                withSecond++;
            }
            RoofPlan.Piece mainPiece = house.roof().pieces().get(0);
            assertEquals(RoofPlan.PieceRole.MAIN, mainPiece.role(), "seed " + seed);
            for (Ladder ladder : house.ladders()) {
                String label = "seed " + seed + " ladder " + ladder.x() + "," + ladder.z();
                assertLadderColumn(house, ladder, label);
                assertSlopeDistance(house, ladder, label);
                assertDoorClearance(house, ladder, label);
                assertLanding(house, ladder, label);
            }
            if (house.ladders().size() == 2) {
                assertNotEquals(house.ladders().get(0).roomId(),
                        house.ladders().get(1).roomId(), "seed " + seed);
            }
        }
        assertTrue(withLadder >= 20, "the fixture seeds must mostly have an attic ladder");
        assertTrue(withSecond >= 1, "the fixture seeds must contain a second ladder");
        assertTrue(single > 0 && two > 0,
                "both actual storey branches must run: single=" + single + ", two=" + two);
    }

    @Test
    void ladderPlacementIsSeedDeterministic() {
        for (long seed : new long[] {1L, 4L, 12L, 6284605438433549558L}) {
            House first = House.of(seed, Direction.NORTH);
            House second = House.of(seed, Direction.NORTH);
            assertEquals(columns(first.ladders()), columns(second.ladders()), "seed " + seed);
        }
    }

    @Test
    void ladderFacingFollowsTheHouseOrientation() {
        long seed = 1L;
        House north = House.of(seed, Direction.NORTH);
        assertFalse(north.ladders().isEmpty());
        for (Direction orientation : List.of(
                Direction.SOUTH, Direction.EAST, Direction.WEST)) {
            House rotated = House.of(seed, orientation);
            assertEquals(columns(north.ladders()), columns(rotated.ladders()),
                    "the plan columns do not rotate, only block states do");
            for (Ladder ladder : rotated.ladders()) {
                Direction expected = Orientation.of(orientation)
                        .toWorldDirection(ladder.wall().getOpposite());
                assertEquals(expected.getName(), ladder.facing(), ladder.toString());
            }
        }
    }

    private static void assertLadderColumn(House house, Ladder ladder, String label) {
        for (int y = house.floorY() + 1; y <= house.ceilingY(); y++) {
            BlockIntent intent = house.byPosition().get(
                    new LocalPos(ladder.x(), y - house.intentFloorY(),
                            ladder.z() + HouseBlockPlanner.FORWARD_OFFSET));
            assertNotNull(intent, label + " missing ladder block at y=" + y);
            assertEquals("component.attic_ladder", intent.owner(), label + " at y=" + y);
            assertEquals(PALETTE.ladder().id(), intent.state().id(), label + " at y=" + y);
            assertEquals(ladder.facing(), intent.state().property("facing").orElseThrow(),
                    label + " facing at y=" + y);
            if (y == house.ceilingY()) {
                assertFalse(intent.owner().startsWith("ceiling."), label + " ceiling not opened");
            }
        }
        // The wall behind every ladder row is solid; the top row is the ceiling
        // beam ring (or the writer's support block when no beam landed there).
        int wallX = ladder.x() + ladder.wall().getStepX();
        int wallZ = ladder.z() + ladder.wall().getStepZ();
        for (int y = house.floorY() + 1; y < house.ceilingY(); y++) {
            BlockIntent wall = house.byPosition().get(new LocalPos(
                    wallX, y - house.intentFloorY(), wallZ + HouseBlockPlanner.FORWARD_OFFSET));
            assertNotNull(wall, label + " wall behind missing at y=" + y);
            assertTrue("wall".equals(wall.owner())
                            || "component.attic_ladder".equals(wall.owner()),
                    label + " wall behind at y=" + y + " is " + wall.owner());
        }
        BlockIntent top = house.byPosition().get(new LocalPos(
                wallX, house.ceilingY() - house.intentFloorY(),
                wallZ + HouseBlockPlanner.FORWARD_OFFSET));
        assertNotNull(top, label + " no support behind the top ladder block");
        assertTrue("ceiling.beam".equals(top.owner())
                        || "component.attic_ladder.support".equals(top.owner())
                        || "component.attic_ladder".equals(top.owner()),
                label + " top support is " + top.owner());
    }

    private static void assertSlopeDistance(
            House house, Ladder ladder, String label) {
        RoofPlan.RoofCell surface = house.roof().cells().get(
                new RoofPlan.Column(ladder.x(), ladder.z()));
        assertNotNull(surface, label + " no roof above");
        RoofPlan.Piece piece = surface.owner();
        assertNotNull(piece, label + " roof cell without an owner");
        RectInt rect = piece.rect();
        int edge = Math.min(
                Math.min(ladder.x() - rect.x0(), rect.x1() - 1 - ladder.x()),
                Math.min(ladder.z() - rect.z0(), rect.z1() - 1 - ladder.z()));
        assertTrue(edge >= AtticLadderPlanner.MIN_PIECE_EDGE_DISTANCE,
                label + " slope edge distance " + edge);
    }

    private static void assertDoorClearance(House house, Ladder ladder, String label) {
        for (CellSet.Cell door : house.doorColumns()) {
            int distance = Math.max(
                    Math.abs(ladder.x() - door.x()), Math.abs(ladder.z() - door.z()));
            assertTrue(distance >= 2, label + " is next to a door at " + door);
        }
    }

    private static void assertLanding(House house, Ladder ladder, String label) {
        int floor = house.ceilingY() - house.intentFloorY();
        int forward = ladder.z() + HouseBlockPlanner.FORWARD_OFFSET;
        var blocks = house.byPosition();
        assertFalse(blocks.containsKey(new LocalPos(ladder.x(), floor + 2, forward)), label);
        Direction lateral = ladder.wall().getClockWise();
        for (Direction side : List.of(lateral, lateral.getOpposite())) {
            int x = ladder.x() + side.getStepX(), z = forward + side.getStepZ();
            if (blocks.containsKey(new LocalPos(x, floor, z))
                    && !blocks.containsKey(new LocalPos(x, floor + 1, z))
                    && !blocks.containsKey(new LocalPos(x, floor + 2, z))) {
                return;
            }
        }
        org.junit.jupiter.api.Assertions.fail(label + " no lateral landing");
    }

    private static List<String> columns(List<Ladder> ladders) {
        List<String> out = new ArrayList<>();
        for (Ladder ladder : ladders) {
            out.add(ladder.x() + "," + ladder.z());
        }
        return out;
    }

    /** One generated house with the plan data the ladder rules need. */
    private record Ladder(int x, int z, Direction wall, String roomId, String facing) {
    }

    private record House(
            long seed,
            int floors,
            int floorY,
            int ceilingY,
            int intentFloorY,
            Map<LocalPos, BlockIntent> byPosition,
            List<Ladder> ladders,
            CellSet doorColumns,
            RoofPlan roof) {

        static House of(long seed, Direction orientation) {
            GenerationContext context = new GenerationContext(
                    "residential", "plains", seed, new GridPos(0, 64, 0),
                    orientation, new PlainsStyleProfile());
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(context);
            boolean two = assembly.upper().isPresent();
            int storey = assembly.ground().program().storeyHeight();
            int floorY = two ? assembly.flight().orElseThrow().upperY()
                    : assembly.ground().floor().floorY();
            int ceilingY = floorY + storey;
            int intentFloorY = assembly.ground().floor().floorY();
            List<RoomPlan> rooms = two ? assembly.upper().orElseThrow().rooms().rooms()
                    : assembly.ground().floor().rooms();
            RoofPlan roof;
            if (two) {
                UpperFloorPlan upper = assembly.upper().orElseThrow();
                roof = RoofGenerator.generateRectangular(
                        upper.rooms().rooms(), CsgBuilding.ofUpper(upper).solidXZ(),
                        upper.stairShaftOpeningCells().union(upper.centerColumn()),
                        ceilingY - 1, seed,
                        assembly.ground().floor().roomById("stair_room")
                                .flatMap(RoomPlan::bounds).orElse(null),
                        assembly.upperShell().orElseThrow().wallCells());
            } else {
                GroundFloorPlan ground = assembly.ground();
                roof = RoofGenerator.generateRectangular(
                        ground.floor().rooms(), CsgBuilding.of(ground.floor()).solidXZ(),
                        CellSet.of(), ceilingY - 1, seed, null,
                        assembly.groundShell().wallCells());
            }

            Map<LocalPos, BlockIntent> byPosition = new HashMap<>();
            for (BlockIntent intent : assembly.plan().localIntents()) {
                BlockIntent previous = byPosition.get(intent.pos());
                if (previous != null && previous.priority() == intent.priority()
                        && !previous.state().equals(intent.state())) {
                    throw new PlanValidationException("conflict",
                            "test intent conflict at " + intent.pos());
                }
                if (previous == null || previous.priority() < intent.priority()) {
                    byPosition.put(intent.pos(), intent);
                }
            }
            Set<String> ladderColumns = new LinkedHashSet<>();
            for (BlockIntent intent : byPosition.values()) {
                if (intent.owner().equals("component.attic_ladder")
                        && PALETTE.ladder().id().equals(intent.state().id())) {
                    ladderColumns.add(intent.pos().right() + ","
                            + (intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET));
                }
            }
            CellSet.Builder doors = CellSet.builder();
            for (BlockIntent intent : byPosition.values()) {
                int planY = intent.pos().y() + intentFloorY;
                if (intent.owner().startsWith("door.")
                        && intent.state().property("hinge").isPresent()
                        && planY >= floorY) {
                    int x = intent.pos().right();
                    int z = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
                    doors.add(new RectInt(x, x + 1, z, z + 1));
                }
            }
            CellSet doorColumns = doors.build();
            List<Ladder> ladders = new ArrayList<>();
            for (String column : ladderColumns) {
                String[] parts = column.split(",");
                int x = Integer.parseInt(parts[0]);
                int z = Integer.parseInt(parts[1]);
                Ladder planned = plannedLadder(rooms, x, z, byPosition,
                        floorY, ceilingY, intentFloorY, orientation);
                assertNotNull(planned, "seed " + seed + " no planned ladder at " + column);
                ladders.add(planned);
            }
            return new House(seed, assembly.plan().floors(), floorY, ceilingY, intentFloorY,
                    byPosition, ladders, doorColumns, roof);
        }

        /** Recovers the wall side and room of a written ladder column. */
        private static Ladder plannedLadder(
                List<RoomPlan> rooms, int x, int z,
                Map<LocalPos, BlockIntent> byPosition,
                int floorY, int ceilingY, int intentFloorY, Direction orientation) {
            String roomId = "none";
            for (RoomPlan room : rooms) {
                if (room.cells().contains(x, z)) {
                    roomId = room.id();
                    break;
                }
            }
            String facing = byPosition.get(new LocalPos(
                    x, ceilingY - intentFloorY,
                    z + HouseBlockPlanner.FORWARD_OFFSET))
                    .state().property("facing").orElseThrow();
            for (Direction side : WALL_SIDES) {
                String expected = Orientation.of(orientation)
                        .toWorldDirection(side.getOpposite()).getName();
                if (expected.equals(facing)) {
                    // The ladder facing points away from its wall.
                    return new Ladder(x, z, side, roomId, facing);
                }
            }
            return null;
        }
    }
}
