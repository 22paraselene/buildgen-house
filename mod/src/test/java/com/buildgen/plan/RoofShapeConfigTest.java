package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigException;
import com.buildgen.config.ConfigLoader;
import com.buildgen.config.GableWindowRule;
import com.buildgen.config.RoofConfig;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Shared linear Shape parameters and the configurable main ridge of residential roofs. */
class RoofShapeConfigTest {
    private static final String BUILDING = """
            {"id":"roof_probe","category":"residential","style":"plains","content":"house_content",
             "roof":{"kind":"default"%s},
             "floors":[{"floors":1,"weight":100}],
             "rooms":{"required":[{"id":"living","type":"LIVING",
               "dimensions":[{"width":10,"depth":8}]}]},
             "components":{}}
            """;

    @Test
    void ridgeAxisIsOptionalAndValidatesItsConfiguredValue() {
        BuildingConfig automatic = ConfigLoader.parseBuilding(BUILDING.formatted(""));
        assertNull(automatic.roof().ridgeAxis(), "omitted axis keeps automatic selection");
        for (String value : List.of("X", "x")) {
            assertEquals(RoofConfig.RidgeAxis.X,
                    parse(value).roof().ridgeAxis(), value);
        }
        for (String value : List.of("Z", "z")) {
            assertEquals(RoofConfig.RidgeAxis.Z,
                    parse(value).roof().ridgeAxis(), value);
        }
        for (String invalid : List.of("\"Y\"", "\"diagonal\"", "1", "true", "null")) {
            assertThrows(ConfigException.class, () -> parse(invalid), invalid);
        }
    }

    @Test
    void defaultShapeKeepsTheLegacyLinearRoofPlan() {
        RoomPlan room = probeRoom();
        CellSet structural = CellSet.of(room.projectionCube());
        RoofPlan legacy = RoofGenerator.generateRectangular(List.of(room), structural,
                CellSet.of(), 68, 0L, null, null, GableWindowRule.legacy());
        RoofPlan shaped = RoofGenerator.generateRectangular(List.of(room), structural,
                CellSet.of(), 68, 0L, null, null, GableWindowRule.legacy(),
                RoofGenerator.Shape.DEFAULT);
        assertEquals(legacy, shaped);

        RoofCatalog.RoofRequest request = new RoofCatalog.RoofRequest(List.of(room),
                structural, CellSet.of(), 68, 0L, null, null,
                GableWindowRule.legacy());
        RoofConfig automatic = new RoofConfig("default", GableWindowRule.legacy());
        assertNull(automatic.ridgeAxis());
        assertEquals(legacy, RoofCatalog.generate(automatic, request));
        assertTrue(staticPitchIsValid(RoofGenerator.Shape.DEFAULT.pitch()));
    }

    @Test
    void ridgeAxisOverrideChangesOnlyTheMainPieceDirectionAndKeepsCoverage() {
        RoomPlan room = probeRoom();
        CellSet structural = CellSet.of(room.projectionCube());
        RoofPlan automatic = RoofGenerator.generateRectangular(List.of(room), structural,
                CellSet.of(), 68, 0L, null, null, GableWindowRule.legacy(),
                RoofGenerator.Shape.DEFAULT);
        RoofPlan alongLongAxis = RoofCatalog.generate(parse("X").roof(), request(room, structural));
        assertEquals(automatic, alongLongAxis,
                "the longer footprint axis is already the automatic main ridge");
        RoofPlan across = RoofCatalog.generate(parse("Z").roof(), request(room, structural));

        RoofPlan.Piece autoMain = mainPiece(automatic);
        RoofPlan.Piece acrossMain = mainPiece(across);
        assertEquals(RoofPlan.RidgeAxis.X, autoMain.ridgeAxis());
        assertEquals(RoofPlan.RidgeAxis.Z, acrossMain.ridgeAxis());
        double expectedHalfSpan = (room.projectionCube().width() - 1) / 2.0;
        assertEquals(expectedHalfSpan, acrossMain.halfSpan(), 1e-9);
        assertEquals(acrossMain.baseY() + (int) Math.floor(
                expectedHalfSpan * acrossMain.pitch() + 1e-9), acrossMain.ridgeY());
        assertTrue(acrossMain.ridgeY() > autoMain.ridgeY());
        assertTrue(across.cellAt(2, 2).isPresent());

        for (RoofPlan plan : List.of(automatic, alongLongAxis, across)) {
            for (CellSet.Cell cell : plan.footprint()) {
                assertTrue(plan.cellAt(cell.x(), cell.z()).isPresent(),
                        "every footprint column keeps a primary roof owner");
            }
        }
    }

    @Test
    void shapeRejectsInvalidLinearPitch() {
        for (double invalid : new double[]{
                0.0, -0.25, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class,
                    () -> new RoofGenerator.Shape(invalid, null), Double.toString(invalid));
        }
        for (double valid : new double[]{0.25, 1.0, 2.0}) {
            assertTrue(staticPitchIsValid(new RoofGenerator.Shape(valid, null).pitch()));
        }
    }

    private static boolean staticPitchIsValid(double pitch) {
        return Double.isFinite(pitch) && pitch > 0.0;
    }

    private static BuildingConfig parse(String axisJson) {
        return ConfigLoader.parseBuilding(BUILDING.formatted(",\"ridgeAxis\":" + axisJson));
    }

    private static RoomPlan probeRoom() {
        CellSet cells = CellSet.of(new RectInt(1, 13, 1, 7));
        return new RoomPlan("hall", new RoomSpec(RoomType.LIVING, 1, 1), true, cells,
                CellSet.of(), Set.of());
    }

    private static RoofCatalog.RoofRequest request(RoomPlan room, CellSet structural) {
        return new RoofCatalog.RoofRequest(List.of(room), structural, CellSet.of(),
                68, 0L, null, null, GableWindowRule.legacy());
    }

    private static RoofPlan.Piece mainPiece(RoofPlan plan) {
        return plan.pieces().stream()
                .filter(piece -> piece.role() == RoofPlan.PieceRole.MAIN)
                .findFirst().orElseThrow();
    }
}
