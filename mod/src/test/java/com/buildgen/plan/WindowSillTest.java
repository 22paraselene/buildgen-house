package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.PlainsStyleProfile;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** The window sill proves the component seam: configured, foreign blocks only. */
class WindowSillTest {
    private static final Orientation NORTH = Orientation.of(Direction.NORTH);
    private static final MaterialPalette PALETTE =
            MaterialResolver.resolve(new PlainsStyleProfile(), 0L);
    private static final int FLOOR_Y = 64;
    private static final String SILL_OWNER = "component.window_sill";

    @Test
    void aConfiguredSillSitsOutsideEveryWindow() {
        List<BlockIntent> plain = singleFloor(List.of());
        List<BlockIntent> silled = singleFloor(
                List.of(new ComponentSetting(WindowSillComponent.ID)));

        assertFalse(plain.stream().anyMatch(intent -> intent.owner().equals(SILL_OWNER)),
                "without the component no sill may appear");
        assertTrue(silled.stream().anyMatch(intent -> intent.owner().equals(SILL_OWNER)),
                "the configured component must place sills");

        Set<LocalPos> base = positions(plain);
        for (BlockIntent intent : silled) {
            if (!intent.owner().equals(SILL_OWNER)) {
                assertTrue(base.contains(intent.pos()), "sill pass must not remove blocks");
            }
        }

        List<BlockIntent> windows = new ArrayList<>();
        for (BlockIntent intent : plain) {
            if (intent.owner().equals("window")) {
                windows.add(intent);
            }
        }
        assertFalse(windows.isEmpty(), "the fixture must have windows");
        Set<Long> windowColumns = new HashSet<>();
        for (BlockIntent window : windows) {
            windowColumns.add(column(window.pos()));
        }
        for (long column : windowColumns) {
            int x = (int) (column >> 32);
            int z = (int) column;
            int bottom = windows.stream()
                    .filter(window -> column(window.pos()) == column)
                    .mapToInt(window -> window.pos().y()).min().orElseThrow();
            BlockIntent sill = silled.stream()
                    .filter(intent -> intent.owner().equals(SILL_OWNER))
                    .filter(intent -> intent.pos().y() == bottom)
                    .filter(intent -> Math.abs(intent.pos().right() - x)
                            + Math.abs(intent.pos().forward() - (z + HouseBlockPlanner.FORWARD_OFFSET))
                            == 1)
                    .findFirst().orElse(null);
            assertNotNull(sill, "window column " + x + "," + z + " has no sill");
            assertEquals(PALETTE.slab().id(), sill.state().id());
        }
    }

    @Test
    void upperWindowsAlsoGetSills() {
        TwoStorey two = twoStorey(List.of(new ComponentSetting(WindowSillComponent.ID)));
        Set<Integer> upperWindowRows = new HashSet<>();
        for (BlockIntent intent : two.intents()) {
            if (intent.owner().equals("window") && intent.pos().y() >= 5) {
                upperWindowRows.add(intent.pos().y());
            }
        }
        assertFalse(upperWindowRows.isEmpty(), "the fixture must have upper windows");
        List<BlockIntent> sills = two.intents().stream()
                .filter(intent -> intent.owner().equals(SILL_OWNER))
                .filter(intent -> upperWindowRows.stream()
                        .anyMatch(row -> intent.pos().y() == row))
                .toList();
        assertFalse(sills.isEmpty(), "upper windows need exterior sills too");
    }

    private static long column(LocalPos pos) {
        return ((long) pos.right() << 32) ^ ((pos.forward() - HouseBlockPlanner.FORWARD_OFFSET)
                & 0xFFFFFFFFL);
    }

    private static Set<LocalPos> positions(List<BlockIntent> intents) {
        Set<LocalPos> positions = new HashSet<>();
        for (BlockIntent intent : intents) {
            positions.add(intent.pos());
        }
        return positions;
    }

    private static List<BlockIntent> singleFloor(List<ComponentSetting> components) {
        GroundFloorPlan ground = TestPlans.straight(7L, 5);
        BuildingShell shell = ShellBuilder.build(ground);
        DoorPlan doors = DoorPlanner.plan(ground);
        return HouseBlockPlanner.singleFloor(
                ground, shell, doors, PALETTE, NORTH, components);
    }

    private record TwoStorey(List<BlockIntent> intents) {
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
                ground, shell, doors, upper, upperShell, flight, PALETTE, NORTH, components));
    }
}