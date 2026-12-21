package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.csg.CsgBuilding;
import com.buildgen.geom.CellSet;
import com.buildgen.style.PlainsStyleProfile;
import java.util.List;
import java.util.Set;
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

    @Test
    void everyPreexistingComponentIncludingChimneyAndShackJoinsTheWindowRing() {
        int forward = HouseBlockPlanner.FORWARD_OFFSET;
        List<BlockIntent> intents = List.of(
                new BlockIntent(new LocalPos(0, 1, forward),
                        BlockSpec.of("minecraft:stripped_oak_log"),
                        "component.living_cabinet", 60),
                new BlockIntent(new LocalPos(2, 1, forward),
                        BlockSpec.of("minecraft:white_bed"),
                        "component.bed_set", 60),
                new BlockIntent(new LocalPos(4, 1, forward),
                        BlockSpec.of("minecraft:lantern"),
                        "component.ceiling_light", 60),
                new BlockIntent(new LocalPos(6, 1, forward),
                        BlockSpec.of("minecraft:lantern"),
                        "component.terrace_railing_light", 60),
                new BlockIntent(new LocalPos(10, 1, forward),
                        BlockSpec.of("minecraft:blast_furnace"),
                        ShackComponent.FURNITURE_OWNER + "smelting_furnace", 90),
                new BlockIntent(new LocalPos(14, 1, forward),
                        BlockSpec.of("minecraft:cobblestone"),
                        "component.chimney", 60),
                new BlockIntent(new LocalPos(20, 1, forward),
                        BlockSpec.of("minecraft:stone"),
                        "floor.upper", 10));
        Set<Long> ring = WindowPlanner.componentRing(ComponentWorld.of(intents, 64));
        for (int componentX : new int[]{0, 2, 4, 6, 11, 14}) {
            assertTrue(ring.contains(CellSet.columnKey(componentX, 0)),
                    "preexisting component at " + componentX
                            + " excludes its Chebyshev-1 window ring");
        }
        assertFalse(ring.contains(CellSet.columnKey(20, 0)),
                "non-component structural intents do not join the component ring");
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
