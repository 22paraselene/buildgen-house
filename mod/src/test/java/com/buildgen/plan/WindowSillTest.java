package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.Side;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.PlainsStyleProfile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** Sills sit one row under the window, only upstairs, with stair ends. */
class WindowSillTest {
    private static final Orientation NORTH = Orientation.of(Direction.NORTH);
    private static final MaterialPalette PALETTE =
            MaterialResolver.resolve(new PlainsStyleProfile(), 0L);
    private static final String SILL_OWNER = "component.window_sill";

    @Test
    void aRunGetsStairEndsAndSlabMiddleOneRowLower() {
        Fixture fixture = fixture();
        PlacedWindowRun run = straightRun(fixture.shell(), 3);
        List<BlockIntent> out = new ArrayList<>();
        Map<LocalPos, Integer> occupied = new HashMap<>();
        WindowSillComponent.attachRun(fixture.shell(), PALETTE, NORTH, fixture.floorY(), run,
                occupied, out);

        assertEquals(3, out.size(), "one piece per window column");
        Set<String> ids = new HashSet<>();
        for (BlockIntent intent : out) {
            assertEquals(SILL_OWNER, intent.owner());
            ids.add(intent.state().id());
        }
        assertEquals(Set.of(PALETTE.stairs().id(), PALETTE.slab().id()), ids);
        assertEquals(PALETTE.stairs().id(), out.get(0).state().id(), "run start is a stair end");
        assertEquals(PALETTE.stairs().id(), out.get(out.size() - 1).state().id(),
                "run end is a stair end");
        if (out.size() == 3) {
            assertEquals(PALETTE.slab().id(), out.get(1).state().id(), "middle is a slab");
        }
        int expectedY = run.bottomY() - 1 - fixture.floorY();
        for (BlockIntent intent : out) {
            assertEquals(expectedY, intent.pos().y(), "the sill sits one row under the window");
        }
    }

    @Test
    void aBlockedRunIsDroppedWhole() {
        Fixture fixture = fixture();
        PlacedWindowRun run = straightRun(fixture.shell(), 3);
        List<BlockIntent> out = new ArrayList<>();
        int blockedIndex = 1;
        int x = run.columnX(blockedIndex) + run.outside().dx();
        int z = run.columnZ(blockedIndex) + run.outside().dz();
        out.add(new BlockIntent(
                new LocalPos(x, run.bottomY() - 1 - fixture.floorY(),
                        z + HouseBlockPlanner.FORWARD_OFFSET),
                BlockSpec.of("minecraft:stone"), "blocker",
                HouseBlockPlanner.OPENING_PRIORITY));
        Map<LocalPos, Integer> occupied = new HashMap<>();
        occupied.put(out.get(0).pos(), HouseBlockPlanner.OPENING_PRIORITY);
        WindowSillComponent.attachRun(fixture.shell(), PALETTE, NORTH, fixture.floorY(), run,
                occupied, out);
        assertEquals(1, out.size(), "a blocked middle cell must drop the whole run");
    }

    @Test
    void onlyTheUpperStoreyGetsSills() {
        TwoStorey plain = twoStorey(List.of());
        TwoStorey silled = twoStorey(List.of(new ComponentSetting(WindowSillComponent.ID)));
        int upperStart = plain.upperY() - plain.floorY();

        assertFalse(plain.intents().stream()
                .anyMatch(intent -> intent.owner().equals(SILL_OWNER)));
        Set<LocalPos> sills = new HashSet<>();
        for (BlockIntent intent : silled.intents()) {
            if (intent.owner().equals(SILL_OWNER)) {
                sills.add(intent.pos());
                assertTrue(intent.pos().y() >= upperStart,
                        "a 1F sill would sit on the ground: " + intent.pos());
            }
        }
        assertFalse(sills.isEmpty(), "upper windows must get sills");

        Set<Long> upperWindowColumns = new HashSet<>();
        for (BlockIntent window : plain.intents()) {
            if (window.owner().equals("window") && window.pos().y() >= upperStart) {
                upperWindowColumns.add(column(window.pos().right(), window.pos().forward()));
            }
        }
        assertFalse(upperWindowColumns.isEmpty(), "the fixture must have upper windows");
        for (LocalPos sill : sills) {
            boolean underWindow = false;
            for (Side side : Side.values()) {
                long column = column(sill.right() + side.dx(), sill.forward() + side.dz());
                underWindow |= upperWindowColumns.contains(column);
            }
            assertTrue(underWindow, "every sill sits beside an upper window column: " + sill);
        }
    }

    private static Side outsideSide(BuildingShell shell, int x, int z) {
        for (Side side : Side.values()) {
            int nx = x + side.dx();
            int nz = z + side.dz();
            if (!shell.floorCells().contains(nx, nz) && !shell.wallCells().contains(nx, nz)) {
                return side;
            }
        }
        return Side.NORTH;
    }

    /** Finds a straight three-cell exterior wall run with open air on one side. */
    private static PlacedWindowRun straightRun(BuildingShell shell, int width) {
        for (Side axis : List.of(Side.EAST, Side.NORTH)) {
            boolean alongX = axis == Side.EAST;
            for (CellSet.Cell cell : shell.wallCells()) {
                boolean straight = true;
                for (int i = 1; i < width; i++) {
                    int nx = alongX ? cell.x() + i : cell.x();
                    int nz = alongX ? cell.z() : cell.z() + i;
                    if (!shell.wallCells().contains(nx, nz)) {
                        straight = false;
                        break;
                    }
                }
                if (!straight) {
                    continue;
                }
                Side outside = outsideSide(shell, cell.x(), cell.z());
                boolean sameSide = true;
                for (int i = 1; i < width; i++) {
                    int nx = alongX ? cell.x() + i : cell.x();
                    int nz = alongX ? cell.z() : cell.z() + i;
                    if (outsideSide(shell, nx, nz) != outside) {
                        sameSide = false;
                        break;
                    }
                }
                if (sameSide) {
                    return new PlacedWindowRun(cell.x(), cell.z(), alongX, width, 66, outside);
                }
            }
        }
        throw new AssertionError("the fixture has no straight exterior wall run");
    }

    private record Fixture(GroundFloorPlan ground, BuildingShell shell, DoorPlan doors) {
        int floorY() {
            return ground.floor().floorY();
        }
    }

    private static Fixture fixture() {
        GroundFloorPlan ground = TestPlans.straight(7L, 5);
        BuildingShell shell = ShellBuilder.build(ground);
        DoorPlan doors = DoorPlanner.plan(ground);
        return new Fixture(ground, shell, doors);
    }

    private record TwoStorey(List<BlockIntent> intents, BuildingShell upperShell, int upperY,
            int floorY) {
    }

    private static TwoStorey twoStorey(List<ComponentSetting> components) {
        GroundFloorPlan ground = TestPlans.straight(4L, 5);
        BuildingShell shell = ShellBuilder.build(ground);
        DoorPlan doors = DoorPlanner.plan(ground);
        StairFlight flight = StairFlightPlanner.plan(ground);
        UpperFloorPlan upper = UpperFloorPlanner.plan(ground, shell, ground.stair().orElseThrow(),
                flight);
        BuildingShell upperShell = ShellBuilder.buildUpper(upper);
        return new TwoStorey(HouseBlockPlanner.twoFloors(
                ground, shell, doors, upper, upperShell, flight, PALETTE, NORTH, components),
                upperShell, upper.floorY(), ground.floor().floorY());
    }

    private static long column(int right, int forward) {
        return ((long) right << 32) ^ (forward & 0xFFFFFFFFL);
    }
}