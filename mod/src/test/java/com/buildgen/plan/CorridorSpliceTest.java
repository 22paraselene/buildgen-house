package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.LayoutConfig;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class CorridorSpliceTest {
    private static LayoutConfig withCorridor() {
        return new LayoutConfig(LayoutConfig.Mode.ORGANIC, null,
                List.of(new LayoutConfig.PassRule("corridor", 100)), null, null, null, null, null);
    }

    @Test
    void corridorSplicesOnlyByItsTwoCellShortEndAndVariesWithSeed() {
        int corridors = 0;
        Set<String> placements = new HashSet<>();
        for (long seed = 0; seed < 48; seed++) {
            GroundFloorPlan plan = GroundFloorPlanner.plan(seed, TestPlans.program(1), TestPlans.SITE,
                    null, null, withCorridor());
            CellSet corridor = plan.corridorCells();
            if (corridor.isEmpty()) continue;
            corridors++;
            RoomPlan living = plan.floor().roomById("living").orElseThrow();
            assertTrue(corridor.difference(living.cells()).isEmpty(),
                    "seed " + seed + " corridor stays in the merged living whole");
            assertTrue(corridor.difference(living.reservedCells()).isEmpty(),
                    "seed " + seed + " corridor is reserved against later bites");
            assertTrue(living.wholeShapeCorners(),
                    "seed " + seed + " merged corridor uses whole-shape corners");
            assertEquals(RoomPlan.convexCornerCellsOf(living.cells()), living.cornerPostCells(),
                    "seed " + seed + " corner posts follow the complete merged outline");
            assertTrue(living.cells().isConnected(), "seed " + seed + " merged living stays connected");
            RectInt bounds = corridor.bounds().orElseThrow();
            int shortSide = Math.min(bounds.width(), bounds.height());
            int longSide = Math.max(bounds.width(), bounds.height());
            assertEquals(2, shortSide, "corridor width/end must be two cells");
            assertTrue(longSide >= 3 && longSide <= 6, "corridor length 3..6");
            boolean horizontal = bounds.width() > bounds.height();

            CellSet livingContact = CellSet.of();
            for (CellSet.Cell cell : corridor) {
                for (Side side : Side.values()) {
                    int x = cell.x() + side.dx();
                    int z = cell.z() + side.dz();
                    if (living.cells().contains(x, z) && !corridor.contains(x, z)) {
                        livingContact = livingContact.union(CellSet.of(new RectInt(
                                cell.x(), cell.x() + 1, cell.z(), cell.z() + 1)));
                    }
                }
            }
            RectInt contact = livingContact.bounds().orElseThrow();
            if (horizontal) {
                assertEquals(2, livingContact.size(), "horizontal corridor touches by one short end");
                assertEquals(1, contact.width(), "short end is one column wide");
                CellSet west = CellSet.of(new RectInt(bounds.x0(), bounds.x0() + 1, bounds.z0(), bounds.z1()));
                CellSet east = CellSet.of(new RectInt(bounds.x1() - 1, bounds.x1(), bounds.z0(), bounds.z1()));
                assertTrue(livingContact.equals(west) || livingContact.equals(east),
                        "long sides of horizontal corridor must not touch the host");
                placements.add(horizontal + ":" + contact.x0() + "," + contact.z0());
            } else {
                assertEquals(2, livingContact.size(), "vertical corridor touches by one short end");
                assertEquals(1, contact.height(), "short end is one row high");
                CellSet north = CellSet.of(new RectInt(bounds.x0(), bounds.x1(), bounds.z0(), bounds.z0() + 1));
                CellSet south = CellSet.of(new RectInt(bounds.x0(), bounds.x1(), bounds.z1() - 1, bounds.z1()));
                assertTrue(livingContact.equals(north) || livingContact.equals(south),
                        "long sides of vertical corridor must not touch the host");
                placements.add(horizontal + ":" + contact.x0() + "," + contact.z0());
            }
        }
        assertTrue(corridors >= 8, "forced corridor should be chosen for several seeds, got " + corridors);
        assertTrue(placements.size() > 1, "corridor side/position must not be fixed: " + placements);
    }

    @Test
    void roomsPreferSplicingToTheCorridorBeforeOtherRooms() {
        int checked = 0;
        for (long seed = 0; seed < 48; seed++) {
            GroundFloorPlan plan = GroundFloorPlanner.plan(seed, TestPlans.program(1), TestPlans.SITE,
                    null, null, withCorridor());
            CellSet corridor = plan.corridorCells();
            if (corridor.isEmpty()) continue;
            checked++;
            boolean somePrivateTouches = false;
            for (RoomPlan room : plan.floor().rooms()) {
                if (room.id().equals("living") || room.spec().publicSpace()) continue;
                CellSet walls = room.cells().ring4();
                if (!walls.intersection(corridor).isEmpty()
                        || !walls.intersection(corridor.ring4()).isEmpty()) {
                    somePrivateTouches = true;
                }
            }
            assertTrue(somePrivateTouches, "seed " + seed + " at least one private room splices to corridor");
        }
        assertTrue(checked >= 8, "corridor cases checked=" + checked);
    }
}
