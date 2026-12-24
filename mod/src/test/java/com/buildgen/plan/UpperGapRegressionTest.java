package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.BuildingConfig;
import com.buildgen.geom.CellSet;
import com.buildgen.style.PlainsStyleProfile;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** Completed-floor structure is mandatory; silhouette metrics are diagnostic only. */
class UpperGapRegressionTest {
    private static final long REPORTED_SEED = 4648498763422922573L;

    private static GenerationContext context(String blueprintId, long seed, GridPos origin) {
        BuildingConfig config = BuildingBlueprintRegistry.configFor(blueprintId);
        return new GenerationContext(blueprintId, config.category(), config.styleId(), seed,
                origin, Direction.NORTH, new PlainsStyleProfile());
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
    void reportedBlacksmithKeepsSolidStructureAtTheStairContact() {
        GenerationContext context = context("blacksmith", REPORTED_SEED, new GridPos(847, -61, -919));
        HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(context);
        assertEquals(2, assembly.plan().floors(), "the reported command still builds two floors");
        UpperFloorPlan upper = assembly.upper().orElseThrow();
        var stair = upper.rooms().roomById("upper_stair_room").orElseThrow();
        var source = assembly.ground().stairRoom().orElseThrow();
        assertTrue(stair.cells().difference(source.cells()).isEmpty());
        for (String id : List.of("upper_living", "upper_corridor", "upper_bedroom", "upper_bedroom_2")) {
            assertTrue(upper.rooms().roomById(id).isPresent(), id);
        }
        var compiled = BlockIntentCompiler.compile(assembly.plan(), context);
        int slab = upper.floorY() - assembly.ground().floor().floorY();
        int checked = 0;
        for (var cell : source.cornerPostCells()) {
            if (upper.floorCells().contains(cell.x(), cell.z()) || upper.rooms().protectedCells().contains(cell.x(), cell.z())) continue;
            for (int y = slab + 1; y < slab + assembly.ground().program().storeyHeight(); y++) {
                var local = new LocalPos(cell.x(), y, cell.z() + HouseBlockPlanner.FORWARD_OFFSET);
                var pos = context.orientation().toWorld(context.origin(), local);
                var winner = winnerAt(compiled, pos);
                assertNotNull(winner, "missing stair contact at " + pos);
                assertFalse(winner.state().id().equals("minecraft:air"), "air at stair contact " + pos);
            }
            checked++;
        }
        assertTrue(checked > 0, "must exercise an exterior stair corner");
        ExteriorGapRegressionTest.reportOutline("blacksmith/" + REPORTED_SEED, upper.rooms());
        assertUpperRoomCellsAreSolid(assembly, context);
    }

    @Test
    void houseSeedThreeKeepsSolidUpperFloor() {
        GenerationContext context = context("house", 3L, new GridPos(0, 64, 0));
        assertUpperRoomCellsAreSolid(HouseGenerator.assemble(context), context);
    }

    @Test
    void twoStoreySamplesHaveSolidFloors() {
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
                        + " must exercise the upper floor");
                String sample = entry.getKey() + "/" + seed;
                ExteriorGapRegressionTest.reportOutline(sample, assembly.ground().floor());
                ExteriorGapRegressionTest.reportOutline(sample, assembly.upper().orElseThrow().rooms());
                assertUpperRoomCellsAreSolid(assembly, context);
                checked++;
            }
        }
        assertTrue(checked >= 12, "regression must cover multiple 2F samples of all three buildings");
    }

    @Test
    void blacksmithChimneyYieldsToUpperClearSpaceAndReportsWhenNoOuterWallRemains() {
        BuildingConfig config = BuildingBlueprintRegistry.configFor("blacksmith");
        int omitted = 0;
        for (long seed : new long[]{20, 91, 109}) {
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                    new GenerationContext("blacksmith", config.category(), config.styleId(),
                            seed, new GridPos(0, 64, 0), Direction.NORTH,
                            new PlainsStyleProfile()));
            assertEquals(2, assembly.plan().floors(),
                    "seed " + seed + " still generates both floors without retrying");
            var upper = assembly.upper().orElseThrow();
            var chimney = assembly.plan().localIntents().stream()
                    .filter(intent -> intent.owner().startsWith("component.chimney")).toList();
            int slab = upper.floorY() - assembly.ground().floor().floorY();
            for (var intent : chimney) {
                if (intent.pos().y() < slab) continue;
                assertFalse(upper.rooms().floorCells().contains(intent.pos().right(),
                        intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET),
                        "chimney enters upper clear space: " + intent);
            }
            if (chimney.isEmpty()) {
                omitted++;
                assertTrue(assembly.plan().notes().stream().anyMatch(note ->
                                note.contains("烟囱") && note.contains("跳过")),
                        "seed " + seed + " reports the omitted kitchen chimney: " + assembly.plan().notes());
            }
        }
        assertTrue(omitted > 0, "exercise an actual chimney omission");
        HouseGenerator.HouseAssembly ordinary = HouseGenerator.assemble(
                new GenerationContext("blacksmith", config.category(), config.styleId(), 4L,
                        new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile()));
        assertTrue(ordinary.plan().localIntents().stream()
                        .anyMatch(intent -> intent.owner().startsWith("component.chimney")),
                "an unobstructed outer wall still receives the kitchen chimney");
        assertEquals(List.of(), ordinary.plan().notes(),
                "seed 4 has an unobstructed chimney");
    }
}
