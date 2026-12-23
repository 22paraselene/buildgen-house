package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.BuildingConfig;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.PlainsStyleProfile;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/**
 * Upper-storey narrow-gap regression. Free upper rooms are selected before the
 * late copyToUpper rooms (upper_stair_room) join the floor. A layout that looked
 * gap-free during private placement can therefore expose a one-cell slit
 * between the copied stair cube and a private room cube in the completed upper
 * floor. UpperFloorPlanner now checks the complete floor (extras + copied rooms)
 * and falls back to the first fitted alternative without such a gap, while a
 * normal gap-free layout is returned unchanged.
 */
class UpperGapRegressionTest {
    private static final long REPORTED_SEED = 4648498763422922573L;

    private static GenerationContext context(String blueprintId, long seed, GridPos origin) {
        BuildingConfig config = BuildingBlueprintRegistry.configFor(blueprintId);
        return new GenerationContext(blueprintId, config.category(), config.styleId(), seed,
                origin, Direction.NORTH, new PlainsStyleProfile());
    }

    private static HouseGenerator.HouseAssembly assemble(String blueprintId, long seed, GridPos origin) {
        return HouseGenerator.assemble(context(blueprintId, seed, origin));
    }

    private static WorldIntent winnerAt(List<WorldIntent> compiled, GridPos pos) {
        for (WorldIntent intent : compiled) {
            if (intent.pos().equals(pos)) {
                return intent;
            }
        }
        return null;
    }

    private static void assertUpperRoomCellsAreSolid(
            HouseGenerator.HouseAssembly assembly, GenerationContext context) {
        UpperFloorPlan upper = assembly.upper().orElseThrow();
        List<WorldIntent> compiled = BlockIntentCompiler.compile(assembly.plan(), context);
        int floorY = assembly.ground().floor().floorY();
        for (RoomPlan room : upper.rooms().rooms()) {
            for (CellSet.Cell cell : room.cells()) {
                LocalPos local = new LocalPos(cell.x(), upper.floorY() - floorY,
                        cell.z() + HouseBlockPlanner.FORWARD_OFFSET);
                GridPos world = context.orientation().toWorld(context.origin(), local);
                WorldIntent winner = winnerAt(compiled, world);
                assertNotNull(winner, "upper clear cell has no compiled block: " + room.id()
                        + " plan " + cell.x() + "," + cell.z());
                assertFalse(winner.state().id().equals("minecraft:air"),
                        "upper clear cell became air: " + room.id() + " plan " + cell.x() + ","
                                + cell.z() + " owner=" + winner.owner());
            }
        }
    }

    @Test
    void reportedBlacksmithSeedHasNoUpperExteriorSlitInPlanOrCompiledHouse() {
        GenerationContext context = context("blacksmith", REPORTED_SEED, new GridPos(847, -61, -919));
        HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(context);
        assertEquals(2, assembly.plan().floors(), "the reported command still builds two floors");
        UpperFloorPlan upper = assembly.upper().orElseThrow();
        assertEquals(List.of(), GroundFloorPlanner.narrowGapCells(assembly.ground().floor()),
                "ground storey remains gap-free");
        assertEquals(List.of(), GroundFloorPlanner.narrowGapCells(upper.rooms()),
                "completed upper storey must have no narrow exterior gap");
        assertEquals(5, upper.rooms().rooms().size(),
                "upper storey keeps its copied public rooms and both required bedrooms");

        // Before the fix the chosen upper_bedroom_2 occupied cells x=6..10,z=9..13
        // (cube x=5..11,z=8..14). Its west wall at x=5 faced upper_stair_room's
        // east cube wall at x=3, leaving plan x=4,z=9..10 as a two-cell slit.
        // The gap-free fitted alternative puts upper_bedroom_2 one row north and
        // one cell west: its cube west/south band at x=4 now closes that column.
        RoomPlan bedroom2 = upper.rooms().roomById("upper_bedroom_2").orElseThrow();
        assertEquals(new RectInt(5, 10, 8, 13), bedroom2.cells().bounds().orElseThrow());
        assertTrue(bedroom2.projectionCube().contains(4, 9),
                "old slit column x=4,z=9 is inside upper_bedroom_2's rendered cube");
        assertTrue(bedroom2.projectionCube().contains(4, 10),
                "old slit column x=4,z=10 is inside upper_bedroom_2's rendered cube");
        RoomPlan stair = upper.rooms().roomById("upper_stair_room").orElseThrow();
        assertTrue(stair.projectionCube().contains(3, 9) && stair.projectionCube().contains(3, 10),
                "copied stair cube remains the west neighbour");

        List<WorldIntent> compiled = BlockIntentCompiler.compile(assembly.plan(), context);
        assertFalse(compiled.isEmpty());
        int floorY = assembly.ground().floor().floorY();
        // The old gap column must compile to solid upper structure from the 2F
        // floor row up through the roof edge, not just be absent from the room plan.
        for (int z : new int[]{9, 10}) {
            for (int planY = upper.floorY(); planY <= upper.floorY() + 6; planY++) {
                LocalPos local = new LocalPos(4, planY - floorY,
                        z + HouseBlockPlanner.FORWARD_OFFSET);
                GridPos world = context.orientation().toWorld(context.origin(), local);
                WorldIntent winner = winnerAt(compiled, world);
                assertNotNull(winner, "compiled house has a hole at old slit plan(4," + z
                        + ") planY=" + planY + " world=" + world);
                assertFalse(winner.state().id().equals("minecraft:air"),
                        "compiled old slit is air at plan(4," + z + ") planY=" + planY
                                + " owner=" + winner.owner());
            }
        }
        assertUpperRoomCellsAreSolid(assembly, context);
    }

    @Test
    void houseSeedThreeLosesItsUpperGapWithoutTradingItForAnAirHole() {
        GenerationContext context = context("house", 3L, new GridPos(0, 64, 0));
        HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(context);
        UpperFloorPlan upper = assembly.upper().orElseThrow();
        // This seed previously had six gap cells at x=4..6,z=-7/-6. It exercises
        // the fallback ranking: a larger-room alternative exists but overlaps the
        // chimney smoke column and puts air into a room's clear cell; the first
        // gap-free fitted alternative keeps every upper clear cell solid.
        assertEquals(List.of(), GroundFloorPlanner.narrowGapCells(upper.rooms()),
                "upper gap is removed by a complete gap-free fitted alternative");
        assertUpperRoomCellsAreSolid(assembly, context);
    }

    @Test
    void multipleTwoStoreySpecializedAndReferenceSamplesStayGapFreeAndSolid() {
        Map<String, long[]> samples = Map.of(
                "house", new long[]{3L, 6L, 13L, 14L},
                "residence", new long[]{3L, 4L, 6L, 11L, 12L},
                "blacksmith", new long[]{4L, 6L, 12L, 13L, 14L});
        int checked = 0;
        for (var entry : samples.entrySet()) {
            for (long seed : entry.getValue()) {
                GenerationContext context = context(entry.getKey(), seed, new GridPos(0, 64, 0));
                HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(context);
                assertTrue(assembly.upper().isPresent(), entry.getKey() + " seed " + seed
                        + " remains a two-storey sample after the fallback");
                assertEquals(List.of(), GroundFloorPlanner.narrowGapCells(assembly.ground().floor()),
                        entry.getKey() + " seed " + seed + " ground gaps");
                assertEquals(List.of(), GroundFloorPlanner.narrowGapCells(
                                assembly.upper().orElseThrow().rooms()),
                        entry.getKey() + " seed " + seed + " upper gaps");
                assertUpperRoomCellsAreSolid(assembly, context);
                checked++;
            }
        }
        assertTrue(checked >= 12, "regression must cover multiple 2F samples of all three buildings");
    }

    @Test
    void blacksmithChimneyYieldsToUpperClearSpaceAndReportsWhenNoOuterWallRemains() {
        BuildingConfig config = BuildingBlueprintRegistry.configFor("blacksmith");
        for (long seed : new long[]{20, 91, 109}) {
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                    new GenerationContext("blacksmith", config.category(), config.styleId(),
                            seed, new GridPos(0, 64, 0), Direction.NORTH,
                            new PlainsStyleProfile()));
            assertEquals(2, assembly.plan().floors(),
                    "seed " + seed + " still generates both floors without retrying");
            assertTrue(assembly.plan().localIntents().stream()
                            .noneMatch(intent -> intent.owner().startsWith("component.chimney")),
                    "seed " + seed + " must not write a chimney into an upper clear cell");
            assertTrue(assembly.plan().notes().stream().anyMatch(note ->
                            note.contains("烟囱") && note.contains("跳过")),
                    "seed " + seed + " reports the omitted kitchen chimney: "
                            + assembly.plan().notes());
        }
        HouseGenerator.HouseAssembly ordinary = HouseGenerator.assemble(
                new GenerationContext("blacksmith", config.category(), config.styleId(), 4L,
                        new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile()));
        assertTrue(ordinary.plan().localIntents().stream()
                        .anyMatch(intent -> intent.owner().startsWith("component.chimney")),
                "an unobstructed outer wall still receives the kitchen chimney");
        assertEquals(List.of(), ordinary.plan().notes(),
                "seed 4 closes its upper gap through alignment without fallback reports");
    }
}
