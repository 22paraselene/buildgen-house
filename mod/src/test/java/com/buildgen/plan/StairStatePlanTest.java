package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.CellSet;
import com.buildgen.style.PlainsStyleProfile;
import com.buildgen.style.StyleProfile;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/**
 * The stair blocks must carry their explicit state in the block spec: a stair
 * tread is {@code facing/half/shape=straight}, a spiral tread is a slab whose
 * {@code type} alternates top/bottom so the half-step surface keeps rising. A
 * missing property would silently fall back to the block default in the world
 * layer, so these assertions guard the spec contract.
 */
class StairStatePlanTest {
    private static final int FLOOR_Y = 64;
    private static final Orientation NORTH = Orientation.of(Direction.NORTH);
    private static final StyleProfile STYLE = new PlainsStyleProfile();

    private static GenerationContext context(long seed) {
        return new GenerationContext(
                "residential", "plains", seed, new GridPos(0, 64, 0), Direction.NORTH,
                new PlainsStyleProfile());
    }

    /** Keeps the winning intent per position the same way the compiler does. */
    private static Map<LocalPos, BlockIntent> byPosition(List<BlockIntent> intents) {
        Map<LocalPos, BlockIntent> byPosition = new HashMap<>();
        for (BlockIntent intent : intents) {
            BlockIntent previous = byPosition.get(intent.pos());
            if (previous == null || previous.priority() <= intent.priority()) {
                byPosition.put(intent.pos(), intent);
            }
        }
        return byPosition;
    }

    private static long treadCount(List<BlockIntent> intents) {
        return intents.stream().filter(intent -> intent.owner().equals("stair.tread")).count();
    }

    @Test
    void straightTreadsCarryFacingHalfAndStraightShape() {
        long seed = 4L;
        HousePlan plan = HouseGenerator.generate(context(seed));
        assertEquals(2, plan.floors());

        RoomProgram program = RoomProgramPolicy.choose(seed);
        GroundFloorPlan ground =
                GroundFloorPlanner.plan(seed, program, HouseGenerator.SITE, StairKind.STRAIGHT);
        StairFlight flight = StairFlightPlanner.plan(ground);
        assertEquals(StairKind.STRAIGHT, flight.kind());
        assertEquals(program.storeyHeight(), flight.treads().size(),
                "one riser per block: treads must equal the storey height");

        Map<LocalPos, BlockIntent> byPosition = byPosition(plan.localIntents());
        assertEquals(flight.treadCells().size(), treadCount(plan.localIntents()));
        for (StairTread tread : flight.treads()) {
            for (int x = tread.footprint().x0(); x < tread.footprint().x1(); x++) {
                for (int z = tread.footprint().z0(); z < tread.footprint().z1(); z++) {
                    LocalPos pos = new LocalPos(x, tread.blockY() - FLOOR_Y, z + HouseBlockPlanner.FORWARD_OFFSET);
                    BlockIntent intent = byPosition.get(pos);
                    assertNotNull(intent, "missing stair tread block at " + pos);
                    assertEquals("stair.tread", intent.owner());
                    BlockSpec state = intent.state();
                    assertEquals("minecraft:oak_stairs", state.id());
                    assertEquals(NORTH.toWorldDirection(tread.facing().facing()).getSerializedName(),
                            state.property("facing").orElseThrow(), "facing at " + pos);
                    assertEquals("bottom", state.property("half").orElseThrow(), "half at " + pos);
                    assertEquals("straight", state.property("shape").orElseThrow(), "shape at " + pos);
                }
            }
        }
    }

    @Test
    void everyStraightTreadCarriesItsInvertedCounterpartBelow() {
        long seed = 4L;
        HousePlan plan = HouseGenerator.generate(context(seed));
        assertEquals(2, plan.floors());
        RoomProgram program = RoomProgramPolicy.choose(seed);
        GroundFloorPlan ground =
                GroundFloorPlanner.plan(seed, program, HouseGenerator.SITE, StairKind.STRAIGHT);
        StairFlight flight = StairFlightPlanner.plan(ground);
        Map<LocalPos, BlockIntent> byPosition = byPosition(plan.localIntents());

        for (StairTread tread : flight.treads()) {
            for (int x = tread.footprint().x0(); x < tread.footprint().x1(); x++) {
                for (int z = tread.footprint().z0(); z < tread.footprint().z1(); z++) {
                    if (tread.blockY() - 1 < FLOOR_Y + 1) {
                        continue;
                    }
                    LocalPos pos = new LocalPos(
                            x, tread.blockY() - 1 - FLOOR_Y, z + HouseBlockPlanner.FORWARD_OFFSET);
                    BlockIntent fill = byPosition.get(pos);
                    assertNotNull(fill, "missing inverted tread block at " + pos);
                    assertEquals("stair.tread.fill", fill.owner());
                    BlockSpec state = fill.state();
                    assertEquals("minecraft:oak_stairs", state.id());
                    assertEquals("top", state.property("half").orElseThrow(), "half at " + pos);
                    // The fill faces back the other way so the pair closes the
                    // ◢◤ edge; the same facing would stack ◢◥ and leave the
                    // back of the step open.
                    assertEquals(NORTH.toWorldDirection(tread.facing().facing().getOpposite())
                                    .getSerializedName(),
                            state.property("facing").orElseThrow(), "facing at " + pos);
                    assertEquals("straight", state.property("shape").orElseThrow(), "shape at " + pos);
                }
            }
        }
    }

    @Test
    void everySpiralTreadClosesTheHalfStepUnderIt() {
        GroundFloorPlan ground = TestPlans.spiral(2L);
        StairFlight flight = StairFlightPlanner.plan(ground);
        UpperFloorPlan upper = TestPlans.upper(ground);
        List<BlockIntent> intents = HouseBlockPlanner.twoFloors(
                ground,
                ShellBuilder.build(ground),
                DoorPlanner.plan(ground),
                upper,
                ShellBuilder.buildUpper(upper),
                flight,
                STYLE.palette(),
                NORTH);
        Map<LocalPos, BlockIntent> byPosition = byPosition(intents);

        for (StairTread tread : flight.treads()) {
            for (CellSet.Cell cell : tread.cells()) {
                if (tread.blockY() - 1 < FLOOR_Y + 1) {
                    continue;
                }
                boolean treadBelow = flight.treads().stream().anyMatch(other ->
                        other.blockY() == tread.blockY() - 1
                                && other.cells().contains(cell.x(), cell.z()));
                LocalPos pos = new LocalPos(
                        cell.x(), tread.blockY() - 1 - FLOOR_Y,
                        cell.z() + HouseBlockPlanner.FORWARD_OFFSET);
                BlockIntent fill = byPosition.get(pos);
                assertNotNull(fill, "missing slab under the spiral tread at " + pos);
                if (treadBelow) {
                    assertEquals("stair.tread", fill.owner(), "tread below at " + pos);
                } else {
                    assertEquals("stair.tread.fill", fill.owner(), "fill at " + pos);
                    assertEquals("minecraft:oak_slab", fill.state().id());
                    assertEquals(tread.half() == TreadHalf.TOP ? "bottom" : "top",
                            fill.state().property("type").orElseThrow(), "type at " + pos);
                }
            }
        }
    }

    @Test
    void spiralTreadsAreHalfSlabsAlternatingTopAndBottom() {
        GroundFloorPlan ground = TestPlans.spiral(2L);
        StairFlight flight = StairFlightPlanner.plan(ground);
        assertEquals(StairKind.SPIRAL, flight.kind());
        assertFalse(flight.centerColumn().isEmpty());

        UpperFloorPlan upper = TestPlans.upper(ground);
        List<BlockIntent> intents = HouseBlockPlanner.twoFloors(
                ground,
                ShellBuilder.build(ground),
                DoorPlanner.plan(ground),
                upper,
                ShellBuilder.buildUpper(upper),
                flight,
                STYLE.palette(),
                NORTH);
        Map<LocalPos, BlockIntent> byPosition = byPosition(intents);
        assertEquals(flight.treads().size(), treadCount(intents));
        for (StairTread tread : flight.treads()) {
            CellSet.Cell cell = tread.cells().iterator().next();
            LocalPos pos = new LocalPos(cell.x(), tread.blockY() - FLOOR_Y, cell.z() + HouseBlockPlanner.FORWARD_OFFSET);
            BlockIntent intent = byPosition.get(pos);
            assertNotNull(intent, "missing spiral tread block at " + pos);
            BlockSpec state = intent.state();
            assertEquals("minecraft:oak_slab", state.id());
            assertEquals(tread.half() == TreadHalf.TOP ? "top" : "bottom",
                    state.property("type").orElseThrow(), "type at " + pos);
            assertTrue(state.property("facing").isEmpty(), "slab must not carry a stair facing");
        }

        int columnBlocks = 0;
        for (CellSet.Cell cell : flight.centerColumn()) {
            for (int y = FLOOR_Y + 1; y <= flight.upperY(); y++) {
                BlockIntent intent = byPosition.get(new LocalPos(
                        cell.x(), y - FLOOR_Y, cell.z() + HouseBlockPlanner.FORWARD_OFFSET));
                assertNotNull(intent, "missing spiral column block at " + cell.x() + "," + y + "," + cell.z());
                assertEquals("stair.column", intent.owner());
                assertEquals("minecraft:oak_planks", intent.state().id());
                columnBlocks++;
            }
        }
        assertTrue(columnBlocks > 0);
    }

    @Test
    void specHelpersStatePropertiesExplicitly() {
        BlockSpec stair = BlockSpec.stair("minecraft:oak_stairs", Direction.EAST, false);
        assertEquals("east", stair.property("facing").orElseThrow());
        assertEquals("bottom", stair.property("half").orElseThrow());
        assertEquals("straight", stair.property("shape").orElseThrow());

        BlockSpec topSlab = BlockSpec.slab("minecraft:oak_slab", true);
        assertEquals("top", topSlab.property("type").orElseThrow());

        BlockSpec lowerDoor = BlockSpec.door("minecraft:oak_door", Direction.NORTH, false);
        assertEquals("lower", lowerDoor.property("half").orElseThrow());
        BlockSpec upperDoor = BlockSpec.door("minecraft:oak_door", Direction.NORTH, true);
        assertEquals("upper", upperDoor.property("half").orElseThrow());
        assertEquals("north", upperDoor.property("facing").orElseThrow());
        assertEquals("left", upperDoor.property("hinge").orElseThrow());

        assertTrue(BlockSpec.of("minecraft:stone").properties().isEmpty());
    }
}