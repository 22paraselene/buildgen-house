package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.CellSet;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.MaterialSlot;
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
    private static final MaterialPalette PALETTE = MaterialResolver.resolve(STYLE, 0L);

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
        return intents.stream()
                .filter(intent -> intent.owner().equals("component.stair_rooms"))
                .filter(intent -> intent.state().id().equals(PALETTE.stairs().id()))
                .filter(intent -> intent.state().property("half").orElse("").equals("bottom"))
                .count();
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
                    assertEquals("component.stair_rooms", intent.owner());
                    BlockSpec state = intent.state();
                    assertEquals(PALETTE.stairs().id(), state.id(),
                            "straight tread material comes from the style STAIRS slot");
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
                    assertEquals("component.stair_rooms", fill.owner());
                    BlockSpec state = fill.state();
                    assertEquals(PALETTE.stairs().id(), state.id(),
                            "inverted fill uses the same style STAIRS material");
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
    void spiralTreadsCarryNoInvertedFill() {
        GroundFloorPlan ground = TestPlans.spiral(-5001817493828578269L);
        StairFlight flight = StairFlightPlanner.plan(ground);
        UpperFloorPlan upper = TestPlans.upper(ground);
        List<BlockIntent> intents = HouseBlockPlanner.twoFloors(
                ground,
                ShellBuilder.build(ground),
                DoorPlanner.plan(ground),
                upper,
                ShellBuilder.buildUpper(upper),
                flight,
                MaterialResolver.resolve(STYLE, 0L),
                NORTH);

        assertEquals(10, flight.treads().size(), "ten half treads");
        assertTrue(intents.stream().noneMatch(intent ->
                        intent.owner().equals("component.stair_rooms")
                                && intent.state().id().equals(PALETTE.stairs().id())
                                && intent.state().property("half").orElse("").equals("top")),
                "a spiral winds around the newel; mirrored fill blocks land on the wrong cell");
        assertEquals(10, intents.stream()
                        .filter(intent -> intent.owner().equals("component.stair_rooms"))
                        .filter(intent -> intent.state().id().equals(PALETTE.slab().id()))
                        .count(),
                "each spiral half tread is one block");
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
                MaterialResolver.resolve(STYLE, 0L),
                NORTH);
        Map<LocalPos, BlockIntent> byPosition = byPosition(intents);
        assertEquals(flight.treads().size(), intents.stream()
                .filter(intent -> intent.owner().equals("component.stair_rooms"))
                .filter(intent -> intent.state().id().equals(PALETTE.slab().id()))
                .count());
        for (StairTread tread : flight.treads()) {
            CellSet.Cell cell = tread.cells().iterator().next();
            LocalPos pos = new LocalPos(cell.x(), tread.blockY() - FLOOR_Y, cell.z() + HouseBlockPlanner.FORWARD_OFFSET);
            BlockIntent intent = byPosition.get(pos);
            assertNotNull(intent, "missing spiral tread block at " + pos);
            BlockSpec state = intent.state();
            assertEquals(PALETTE.slab().id(), state.id(),
                    "spiral half-tread material comes from the style SLAB slot");
            assertEquals(tread.half() == TreadHalf.TOP ? "top" : "bottom",
                    state.property("type").orElseThrow(), "type at " + pos);
            assertTrue(state.property("facing").isEmpty(), "slab must not carry a stair facing");
        }

        int columnBlocks = 0;
        int columnGlowstone = 0;
        for (CellSet.Cell cell : flight.centerColumn()) {
            for (int y = FLOOR_Y + 1; y <= flight.upperY(); y++) {
                BlockIntent intent = byPosition.get(new LocalPos(
                        cell.x(), y - FLOOR_Y, cell.z() + HouseBlockPlanner.FORWARD_OFFSET));
                assertNotNull(intent, "missing spiral column block at " + cell.x() + "," + y + "," + cell.z());
                assertEquals("component.stair_rooms", intent.owner());
                if (intent.state().id().equals(PALETTE.cornerPost().id())) {
                    assertEquals("y", intent.state().property("axis").orElse(""),
                            "center newel log is a Y-axis CORNER_POST log at " + y);
                } else {
                    assertEquals(PALETTE.require(MaterialSlot.of("GLOWSTONE")).id(),
                            intent.state().id(), "center column accepts only log or glowstone");
                    columnGlowstone++;
                }
                columnBlocks++;
            }
        }
        assertTrue(columnBlocks > 0);
        assertTrue(columnGlowstone > 0, "the spiral center column keeps its embedded glowstone light");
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
