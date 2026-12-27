package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.ConfigLoader;
import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigException;
import com.buildgen.config.GableWindowRule;
import com.buildgen.config.RoofSectionProfile;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** One rectangular hall using compiled cross-section columns in a RoofPlan. */
class RoofSectionPlanTest {
    private static final int WALL_TOP = 68;
    private static final int B = WALL_TOP + 1;
    private static final String FOLDED = """
            {"id":"folded_hall","heights":[0,1,2,4,6,7,6,4,2,1,0]}
            """;
    private static final List<Integer> SURFACE = List.of(0, 1, 2, 4, 6, 7, 6, 4, 2, 1, 0);
    private static final List<Integer> SOLID_FROM = List.of(0, 1, 2, 3, 5, 7, 5, 3, 2, 1, 0);

    @Test
    void foldedSectionExtendsAcrossAnXAxisRidgeWithOnlyItsBackingBelow() {
        RoofSectionProfile profile = ConfigLoader.parseRoofSectionProfile(FOLDED);
        RectInt footprint = new RectInt(0, 4, 0, 11);
        RoofPlan plan = RoofGenerator.generateSection(footprint, profile,
                RoofPlan.RidgeAxis.X, WALL_TOP);
        assertEquals(WALL_TOP, plan.wallTopY());
        assertEquals(CellSet.of(footprint), plan.footprint());
        assertEquals(footprint.width() * footprint.height(), plan.cells().size());
        assertEquals(1, plan.pieces().size());
        RoofPlan.Piece piece = plan.pieces().getFirst();
        assertEquals(RoofPlan.PieceRole.MAIN, piece.role());
        assertEquals(RoofPlan.RidgeAxis.X, piece.ridgeAxis());
        assertEquals(B + 7, piece.ridgeY());
        assertEquals(footprint.area(), plan.cells().keySet().stream().filter(column ->
                footprint.contains(column.x(), column.z())).count());

        for (int z = footprint.z0(); z < footprint.z1(); z++) {
            for (int x = footprint.x0(); x < footprint.x1(); x++) {
                RoofPlan.RoofCell cell = plan.cellAt(x, z).orElseThrow();
                assertEquals(B + SURFACE.get(z), cell.y());
                assertEquals(z == 5 ? RoofPlan.Role.RIDGE : RoofPlan.Role.SLOPE, cell.role());
                Direction expectedFacing = z < 5 ? Direction.SOUTH
                        : z > 5 ? Direction.NORTH : null;
                assertEquals(expectedFacing, cell.facing());
                assertEquals(piece, cell.owner());
                assertTrue(plan.underRoofs().isEmpty());
            }
        }

        Map<Integer, Integer> expectedBacking = Map.of(3, 3, 4, 5, 6, 5, 7, 3);
        assertEquals(footprint.width() * expectedBacking.size(), plan.backing().size());
        for (RoofPlan.Backing backing : plan.backing()) {
            int z = backing.column().z();
            assertEquals(B + expectedBacking.get(z), backing.fromY());
            assertEquals(backing.fromY(), backing.toY());
            assertTrue(backing.fromY() < plan.cellAt(backing.column().x(), z).orElseThrow().y());
            assertEquals(piece, backing.owner());
        }
        assertEquals(B + SOLID_FROM.get(3), lowestBackingAt(plan, 2, 3));
        assertEquals(B + SOLID_FROM.get(4), lowestBackingAt(plan, 2, 4));
        assertEquals(B + SURFACE.get(5), lowestBackingAt(plan, 2, 5),
                "the underside of the ridge stays open");
        assertTrue(plan.backing().stream().noneMatch(solid -> solid.column().z() == 5));
        for (int z = footprint.z0(); z < footprint.z1(); z++) {
            assertEquals(B + SOLID_FROM.get(z), plan.lowestSolidY(2, z).orElseThrow(),
                    "interior blocking row at " + z);
        }
        assertEquals(B + SURFACE.get(5), plan.lowestSolidY(2, 5).orElseThrow());
        assertTrue(plan.lowestSolidY(2, 3).orElseThrow() < plan.cellAt(2, 3).orElseThrow().y());
        assertTrue(plan.lowestSolidY(99, 0).isEmpty());
        assertTrue(plan.gableFills().isEmpty(), "explicit path does not infer gable walls");
    }

    @Test
    void evenSectionRotatesAcrossAZAxisRidgeWithTwoRidgeColumns() {
        RoofSectionProfile profile = ConfigLoader.parseRoofSectionProfile("""
                {"id":"even_hall","heights":[0,1,3,4,4,3,1,0]}
                """);
        RectInt footprint = new RectInt(0, 8, 0, 3);
        RoofPlan plan = RoofGenerator.generateSection(footprint, profile,
                RoofPlan.RidgeAxis.Z, WALL_TOP);
        RoofPlan.Piece piece = plan.pieces().getFirst();
        assertEquals(RoofPlan.RidgeAxis.Z, piece.ridgeAxis());
        assertEquals(2, piece.ridgeWidth());
        assertEquals(B + 4, piece.ridgeY());
        for (int x = footprint.x0(); x < footprint.x1(); x++) {
            for (int z = footprint.z0(); z < footprint.z1(); z++) {
                RoofPlan.RoofCell cell = plan.cellAt(x, z).orElseThrow();
                assertEquals(B + List.of(0, 1, 3, 4, 4, 3, 1, 0).get(x), cell.y());
                assertEquals(x == 3 || x == 4 ? RoofPlan.Role.RIDGE : RoofPlan.Role.SLOPE,
                        cell.role());
                Direction expectedFacing = x < 4 ? Direction.EAST : Direction.WEST;
                assertEquals(expectedFacing, cell.facing());
            }
        }
        assertEquals(2 * footprint.height(), plan.backing().size());
        assertEquals(B + 2, lowestBackingAt(plan, 2, 1));
        assertEquals(B + 2, lowestBackingAt(plan, 5, 1));
        assertTrue(plan.backing().stream().noneMatch(solid ->
                solid.column().x() == 3 || solid.column().x() == 4));
    }

    @Test
    void compiledRoofWritesSurfaceAndBackingWithoutSealingTheRidgeUnderside() {
        RoofSectionProfile profile = ConfigLoader.parseRoofSectionProfile(FOLDED);
        RectInt footprint = new RectInt(0, 4, 0, 11);
        RoofPlan plan = RoofGenerator.generateSection(footprint, profile,
                RoofPlan.RidgeAxis.X, WALL_TOP);
        MaterialPalette palette = MaterialResolver.resolve(
                ConfigLoader.loadBundledStylePack("plains"), 0L);
        List<BlockIntent> out = new ArrayList<>();
        HouseBlockPlanner.addRoofPlan(out, plan, palette,
                Orientation.of(Direction.NORTH), "roof", 64);
        for (int z = footprint.z0(); z < footprint.z1(); z++) {
            for (int x = footprint.x0(); x < footprint.x1(); x++) {
                TreeMap<Integer, BlockIntent> rows = new TreeMap<>();
                for (BlockIntent intent : out) {
                    int planY = intent.pos().y() + 64;
                    if (intent.owner().equals("roof")
                            && intent.pos().right() == x
                            && intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET == z) {
                        rows.put(planY, intent);
                    }
                }
                int expectedBottom = B + SOLID_FROM.get(z);
                int expectedTop = B + SURFACE.get(z);
                assertEquals(expectedTop - expectedBottom + 1, rows.size(),
                        "solid roof rows at " + x + "," + z);
                assertEquals(expectedBottom, rows.firstKey());
                assertEquals(expectedTop, rows.lastKey());
                for (BlockIntent intent : rows.values()) {
                    assertFalse(intent.state().equals(BlockSpec.AIR));
                }
            }
        }
    }

    @Test
    void fixedWidthMismatchReportsTheRequiredSpan() {
        RoofSectionProfile profile = ConfigLoader.parseRoofSectionProfile(FOLDED);
        PlanValidationException narrow = assertThrows(PlanValidationException.class,
                () -> RoofGenerator.generateSection(new RectInt(0, 4, 0, 10), profile,
                        RoofPlan.RidgeAxis.X, WALL_TOP));
        assertTrue(narrow.getMessage().contains("needs 11 columns"));
        assertTrue(narrow.getMessage().contains("got 10"));
        PlanValidationException transposed = assertThrows(PlanValidationException.class,
                () -> RoofGenerator.generateSection(new RectInt(0, 4, 0, 11), profile,
                        RoofPlan.RidgeAxis.Z, WALL_TOP));
        assertTrue(transposed.getMessage().contains("needs 11 columns"));
        assertTrue(transposed.getMessage().contains("got 4"));
    }

    @Test
    void sectionKindRoutesThroughCatalogAndBuildingConfigValidatesIt() {
        BuildingConfig config = ConfigLoader.parseBuilding("""
                {"id":"folded_hall_building","category":"residential","style":"plains","content":"house_content",
                 "roof":{"kind":"section","ridgeAxis":"X",
                         "section":{"id":"folded_hall","heights":[0,1,2,4,6,7,6,4,2,1,0]}},
                 "floors":[{"floors":1,"weight":100}],
                 "rooms":{"required":[{"id":"living","type":"LIVING",
                   "dimensions":[{"width":5,"depth":9}]}]},
                 "components":{}}
                """);
        RoomPlan hall = new RoomPlan("living", new RoomSpec(RoomType.LIVING, 1, 1), true,
                CellSet.of(new RectInt(1, 6, 1, 10)), CellSet.of(), java.util.Set.of());
        RoofCatalog.RoofRequest request = new RoofCatalog.RoofRequest(List.of(hall),
                CellSet.of(hall.projectionCube()), CellSet.of(), WALL_TOP, 0L, null, null,
                GableWindowRule.legacy());
        RoofPlan routed = RoofCatalog.generate(config.roof(), request);
        RoofPlan direct = RoofGenerator.generateSection(hall.projectionCube(),
                config.roof().section(), RoofPlan.RidgeAxis.X, WALL_TOP);
        assertEquals(direct, routed);
        assertTrue(RoofCatalog.supports("section"));

        for (String invalid : List.of(
                "{\"kind\":\"section\",\"ridgeAxis\":\"X\"}",
                "{\"kind\":\"section\",\"section\":{\"id\":\"x\",\"heights\":[0,1,2,1,0]}}",
                "{\"kind\":\"default\",\"section\":{\"id\":\"x\",\"heights\":[0,1,2,1,0]}}")) {
            String json = """
                    {"id":"bad_section","category":"residential","style":"plains","content":"house_content",
                     "roof":%s,"floors":[{"floors":1,"weight":100}],
                     "rooms":{"required":[{"id":"living","type":"LIVING",
                       "dimensions":[{"width":5,"depth":9}]}]},"components":{}}
                    """.formatted(invalid);
            assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(json), invalid);
        }
        RoomPlan extra = new RoomPlan("study", new RoomSpec(RoomType.STUDY, 1, 1), true,
                CellSet.of(new RectInt(8, 11, 1, 5)), CellSet.of(), java.util.Set.of());
        RoofCatalog.RoofRequest twoHalls = new RoofCatalog.RoofRequest(List.of(hall, extra),
                CellSet.of(hall.projectionCube()), CellSet.of(), WALL_TOP, 0L, null, null,
                GableWindowRule.legacy());
        assertThrows(PlanValidationException.class, () -> RoofCatalog.generate(config.roof(), twoHalls));
    }

    private static int lowestBackingAt(RoofPlan plan, int x, int z) {
        int lowest = plan.backing().stream()
                .filter(solid -> solid.column().x() == x && solid.column().z() == z)
                .mapToInt(RoofPlan.Backing::fromY).min()
                .orElse(plan.cellAt(x, z).orElseThrow().y());
        return lowest;
    }
}
