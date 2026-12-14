package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.csg.CsgBuilding;
import com.buildgen.geom.CellSet;
import com.buildgen.style.PlainsStyleProfile;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The single window component owns both wall windows and top-roof gable windows. */
class WindowComponentTest {

    @Test
    void oneRegisteredComponentOwnsAllWindowCells() {
        assertTrue(HouseComponents.find(WindowComponent.ID).isPresent());
        assertFalse(HouseComponents.find("window_sill").isPresent());
        assertEquals(WindowComponent.ID, HouseComponents.find("windows").orElseThrow().id());
    }

    @Test
    void gableWindowsAreWrittenByTheWindowComponent() {
        int gables = 0;
        long seed = 0L;
        for (int attempt = 0; attempt < 16; attempt++) {
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                    new GenerationContext("residential", "plains", seed, new GridPos(0, 64, 0),
                            net.minecraft.core.Direction.NORTH, new PlainsStyleProfile()));
            RoofPlan roof = topRoof(assembly);
            if (roof.windows().isEmpty()) {
                seed++;
                continue;
            }
            int floorY = assembly.ground().floor().floorY();
            for (RoofPlan.GableWindow window : roof.windows()) {
                assertTrue(window.height() >= 3,
                        "the gable component needs its two placeholder rows");
                for (RoofPlan.Column column : window.cells()) {
                    int y = window.fromY();
                    LocalPos expected = new LocalPos(column.x(), y - floorY,
                            column.z() + HouseBlockPlanner.FORWARD_OFFSET);
                    List<BlockIntent> at = assembly.plan().localIntents().stream()
                            .filter(intent -> intent.pos().equals(expected)).toList();
                    assertFalse(at.isEmpty(),
                            "no block at gable window cell " + column + "@" + y);
                    assertTrue(at.stream().anyMatch(intent ->
                                    intent.owner().startsWith("component.windows")
                                            && intent.state().id().equals("minecraft:glass_pane")),
                            "gable window cell is not a component pane: " + at);
                }
                gables++;
            }
            seed++;
        }
        assertTrue(gables > 0, "no top-roof gable window was generated in the sampled seeds");
    }

    private static RoofPlan topRoof(HouseGenerator.HouseAssembly assembly) {
        int floorY = assembly.ground().floor().floorY();
        int storey = assembly.ground().program().storeyHeight();
        if (assembly.upper().isPresent()) {
            UpperFloorPlan upper = assembly.upper().orElseThrow();
            BuildingShell upperShell = assembly.upperShell().orElseThrow();
            int roofY = upper.floorY() + storey;
            CellSet upperSolid = CsgBuilding.ofUpper(upper).solidXZ();
            var stairEnvelope = assembly.ground().floor().roomById("stair_room")
                    .flatMap(RoomPlan::bounds).orElse(null);
            return RoofGenerator.generateRectangular(
                    upper.rooms().rooms(), upperSolid,
                    upper.stairShaftOpeningCells().union(upper.centerColumn()),
                    roofY - 1, assembly.plan().resolvedSeed(), stairEnvelope,
                    upperShell.wallCells(), gableRule());
        }
        int roofY = floorY + storey;
        CellSet solid = CsgBuilding.of(assembly.ground().floor()).solidXZ();
        return RoofGenerator.generateRectangular(
                assembly.ground().floor().rooms(), solid, CellSet.of(),
                roofY - 1, assembly.plan().resolvedSeed(), null,
                assembly.groundShell().wallCells(), gableRule());
    }

    private static com.buildgen.config.GableWindowRule gableRule() {
        return com.buildgen.config.ConfigLoader.loadBundledBuilding("house")
                .roof().gableWindows();
    }
}
