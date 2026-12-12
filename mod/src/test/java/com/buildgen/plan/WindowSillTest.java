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
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** Sill width follows the run: stair ends, slab middle, space checked first. */
class WindowSillTest {
    private static final Orientation NORTH = Orientation.of(Direction.NORTH);
    private static final MaterialPalette PALETTE =
            MaterialResolver.resolve(new PlainsStyleProfile(), 0L);
    private static final String SILL_OWNER = "component.window_sill";

    @Test
    void aRunGetsStairEndsAndSlabMiddle() {
        Fixture fixture = fixture();
        PlacedWindowRun run = straightRun(fixture.shell(), 3);
        List<BlockIntent> out = new ArrayList<>();
        new WindowSillComponent().attach(
                fixture.context(java.util.List.of(run), java.util.List.of()),
                new ComponentSetting(WindowSillComponent.ID), out);

        assertEquals(3, out.size(), "one piece per window column");
        Set<String> ids = new HashSet<>();
        for (BlockIntent intent : out) {
            assertEquals(SILL_OWNER, intent.owner());
            ids.add(intent.state().id());
        }
        assertEquals(Set.of(PALETTE.stairs().id(), PALETTE.slab().id()), ids);
        BlockIntent first = out.get(0);
        BlockIntent last = out.get(out.size() - 1);
        assertEquals(PALETTE.stairs().id(), first.state().id(), "run start needs a stair end");
        assertEquals(PALETTE.stairs().id(), last.state().id(), "run end needs a stair end");
        if (out.size() == 3) {
            assertEquals(PALETTE.slab().id(), out.get(1).state().id(), "middle is a slab");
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
                new LocalPos(x, run.bottomY() - fixture.floorY(),
                        z + HouseBlockPlanner.FORWARD_OFFSET),
                BlockSpec.of("minecraft:stone"), "blocker",
                HouseBlockPlanner.OPENING_PRIORITY));
        new WindowSillComponent().attach(
                fixture.context(java.util.List.of(run), java.util.List.of()),
                new ComponentSetting(WindowSillComponent.ID), out);
        assertEquals(1, out.size(), "a blocked middle cell must drop the whole run");
    }

    @Test
    void everyPlacedWindowGetsASillAtItsOutsideCell() {
        List<BlockIntent> plain = singleFloor(List.of());
        List<BlockIntent> silled = singleFloor(
                List.of(new ComponentSetting(WindowSillComponent.ID)));
        assertFalse(plain.stream().anyMatch(intent -> intent.owner().equals(SILL_OWNER)));
        assertFalse(silled.stream().noneMatch(intent -> intent.owner().equals(SILL_OWNER)));
        Set<LocalPos> sills = new HashSet<>();
        for (BlockIntent intent : silled) {
            if (intent.owner().equals(SILL_OWNER)) {
                sills.add(intent.pos());
            }
        }
        BuildingShell shell = fixture().shell();
        Map<Long, Integer> windowBottoms = new HashMap<>();
        for (BlockIntent window : plain) {
            if (window.owner().equals("window")) {
                windowBottoms.merge(column(window.pos().right(), window.pos().forward()),
                        window.pos().y(), Math::min);
            }
        }
        int windows = windowBottoms.size();
        for (Map.Entry<Long, Integer> entry : windowBottoms.entrySet()) {
            long key = entry.getKey();
            int x = (int) (key >> 32);
            int forward = (int) key;
            int bottom = entry.getValue();
            boolean hasSill = false;
            for (Side side : Side.values()) {
                int nx = x + side.dx();
                int nf = forward + side.dz();
                int planZ = nf - HouseBlockPlanner.FORWARD_OFFSET;
                if (shell.floorCells().contains(nx, planZ)
                        || shell.wallCells().contains(nx, planZ)) {
                    continue;
                }
                hasSill |= sills.contains(new LocalPos(nx, bottom, nf));
            }
            if (!hasSill) {
            }
            assertTrue(hasSill, "window column " + x + "," + forward + " has no sill");
        }
        assertTrue(windows > 0, "the fixture must have windows");

        Set<LocalPos> base = new HashSet<>();
        plain.forEach(intent -> base.add(intent.pos()));
        for (BlockIntent intent : silled) {
            if (!intent.owner().equals(SILL_OWNER)) {
                assertTrue(base.contains(intent.pos()), "sill pass must not remove blocks");
            }
        }
    }

    private static long column(int right, int forward) {
        return ((long) right << 32) ^ (forward & 0xFFFFFFFFL);
    }

    private static Side outsideSide(BuildingShell shell, int x, int z) {
        for (Side side : Side.values()) {
            int nx = x + side.dx();
            int nz = z + side.dz();
            if (!shell.floorCells().contains(nx, nz) && !shell.wallCells().contains(nx, nz)) {
                return side;
            }
        }
        return null;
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
                if (outside == null) {
                    continue;
                }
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
                    return new PlacedWindowRun(cell.x(), cell.z(), alongX, width,
                            64 + 2, outside);
                }
            }
        }
        throw new AssertionError("the fixture has no straight exterior wall run");
    }

    private record Fixture(GroundFloorPlan ground, BuildingShell shell, DoorPlan doors) {
        int floorY() {
            return ground.floor().floorY();
        }

        ComponentContext context(
                List<PlacedWindowRun> groundRuns, List<PlacedWindowRun> upperRuns) {
            return new ComponentContext(
                    ground, shell, doors, Optional.empty(), Optional.empty(), Optional.empty(),
                    PALETTE, NORTH, ground.rootSeed(), floorY(),
                    ground.program().storeyHeight(), -1, floorY() + 5, groundRuns, upperRuns);
        }
    }

    private static Fixture fixture() {
        GroundFloorPlan ground = TestPlans.straight(7L, 5);
        BuildingShell shell = ShellBuilder.build(ground);
        DoorPlan doors = DoorPlanner.plan(ground);
        return new Fixture(ground, shell, doors);
    }

    private static List<BlockIntent> singleFloor(List<ComponentSetting> components) {
        Fixture fixture = fixture();
        return HouseBlockPlanner.singleFloor(
                fixture.ground(), fixture.shell(), fixture.doors(), PALETTE, NORTH, components);
    }
}