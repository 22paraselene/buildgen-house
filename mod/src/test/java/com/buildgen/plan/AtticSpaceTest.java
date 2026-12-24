package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class AtticSpaceTest {
    private final Map<GridPos, String> owners = new HashMap<>();
    private final Map<RoofPlan.Column, RoofPlan.RoofCell> surfaces = new HashMap<>();
    private final Map<RoofPlan.Column, RoofPlan.RoofCell> lower = new HashMap<>();
    private final RoofPlan.Piece main = piece(0, RoofPlan.PieceRole.MAIN);
    private final RoofPlan.Piece wing = piece(7, RoofPlan.PieceRole.WING);

    private RoofPlan.Piece piece(int start, RoofPlan.PieceRole role) {
        RectInt rect = new RectInt(start, start + 7, 0, 7);
        var piece = new RoofPlan.Piece(rect, RoofPlan.RidgeAxis.X, 3, 3, 5, 1, role, CellSet.of(rect));
        for (int x = start; x < start + 7; x++) {
            owners.put(new GridPos(x, 4, 3), "ceiling.fill");
            surfaces.put(new RoofPlan.Column(x, 3),
                    new RoofPlan.RoofCell(8, RoofPlan.Role.SLOPE, piece, null));
        }
        for (int y = 1; y < 4; y++) {
            owners.put(new GridPos(start + 3, y, 2), "wall");
        }
        return piece;
    }

    @Test
    void aStepNeedsClearanceAboveItsOccupiedRow() {
        var step = CellSet.of(new RectInt(6, 7, 3, 4));
        owners.put(new GridPos(6, 5, 3), "component.attic_ladder");
        var space = AtticSpace.of(roof(), owners, 4, CellSet.of(), step);
        assertEquals(1, space.regions().size());
        assertTrue(space.columns().get(new RoofPlan.Column(6, 3)).step());
        owners.put(new GridPos(6, 7, 3), "beam");
        assertEquals(2, AtticSpace.of(roof(), owners, 4, CellSet.of(), step).regions().size());
        assertTrue(AtticInterior.isStep(BlockSpec.slab("minecraft:oak_slab", false)));
        assertTrue(AtticInterior.isStep(BlockSpec.stair("minecraft:oak_stairs",
                net.minecraft.core.Direction.NORTH, false)));
        assertTrue(!AtticInterior.isStep(BlockSpec.slab("minecraft:oak_slab", true)));
    }

    private RoofPlan roof() {
        return new RoofPlan(main.domain().union(wing.domain()), 3, List.of(main, wing),
                surfaces, lower, CellSet.of(), CellSet.of(), List.of(), List.of(), CellSet.of());
    }

    private RoomPlan room(String id, int x) {
        return new RoomPlan(id, new RoomSpec(RoomType.LIVING, 1, 1), true,
                CellSet.of(new RectInt(x, x + 1, 3, 4)), CellSet.of(), Set.of(), CellSet.of());
    }

    private AtticLadderPlanner.LadderPlan plan(int count) {
        return AtticLadderPlanner.plan(List.of(room("a", 3), room("b", 10)), roof(),
                owners, CellSet.of(), 0, 4, 42, null, count, 0);
    }

    @Test
    void connectedPiecesKeepTheirIdentityAndRespectZeroChance() {
        var attic = AtticSpace.of(roof(), owners, 4);
        assertEquals(1, attic.regions().size());
        assertEquals(14, attic.regions().getFirst().size());
        assertEquals(wing, attic.columns().get(new RoofPlan.Column(8, 3)).piece());
        assertEquals(1, plan(2).ladders().size());
    }

    @Test
    void redundantEntranceStillRequiresChanceAndMainRoof() {
        var rect = new RectInt(0, 14, 0, 7);
        var single = new RoofPlan.Piece(rect, RoofPlan.RidgeAxis.X, 3, 3, 5, 1,
                RoofPlan.PieceRole.MAIN, CellSet.of(rect));
        surfaces.replaceAll((pos, cell) -> new RoofPlan.RoofCell(8, RoofPlan.Role.SLOPE, single, null));
        var roof = new RoofPlan(single.domain(), 3, List.of(single), surfaces, Map.of(),
                CellSet.of(), CellSet.of(), List.of(), List.of(), CellSet.of());
        var rooms = List.of(room("a", 3), room("b", 10));
        for (int chance : List.of(0, 100)) {
            var result = AtticLadderPlanner.plan(rooms, roof, owners, CellSet.of(),
                    0, 4, 42, null, 2, chance);
            assertEquals(chance == 100, result.second().isPresent());
        }
    }

    @Test
    void lowerSeamSplitsRegionsAndOverridesZeroChanceButNotCount() {
        var seam = new RoofPlan.Column(6, 3);
        lower.put(seam, new RoofPlan.RoofCell(6, RoofPlan.Role.SLOPE, main, null));
        var attic = AtticSpace.of(roof(), owners, 4);
        assertEquals(1, attic.columns().get(seam).clearance());
        assertEquals(2, attic.regions().size());
        assertEquals("b", plan(1).first().orElseThrow().roomId());
        assertTrue(plan(1).second().isEmpty());
        assertEquals("a", plan(2).second().orElseThrow().roomId());
        owners.remove(new GridPos(12, 4, 3));
        assertEquals("b", plan(2).second().orElseThrow().roomId());
    }

    @Test
    void missingFloorAndHeadObstructionBlockBothExits() {
        owners.remove(new GridPos(2, 4, 3));
        owners.put(new GridPos(4, 6, 3), "chimney");
        assertEquals("b", plan(2).first().orElseThrow().roomId());
        assertTrue(plan(2).second().isEmpty());
        owners.put(new GridPos(10, 6, 3), "chimney");
        assertTrue(plan(2).ladders().isEmpty());
    }
}
