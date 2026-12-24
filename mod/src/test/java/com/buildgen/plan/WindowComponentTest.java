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
                java.util.Set<Long> windowColumns = new java.util.HashSet<>();
                for (RoofPlan.Column column : window.cells()) {
                    windowColumns.add(CellSet.columnKey(column.x(), column.z()));
                }
                List<BlockIntent> panes = assembly.plan().localIntents().stream()
                        .filter(intent -> intent.owner().equals("component.windows.gable"))
                        .filter(intent -> isGlassPaneFamily(intent.state().id()))
                        .filter(intent -> intent.state().property("waterlogged").isPresent())
                        .filter(intent -> {
                            int x = intent.pos().right();
                            int z = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
                            int y = intent.pos().y() + floorY;
                            return windowColumns.contains(CellSet.columnKey(x, z))
                                    && y >= window.fromY()
                                    && y < window.fromY() + window.height();
                        })
                        .toList();
                assertFalse(panes.isEmpty(),
                        "no gable component pane in the window span seed=" + seed
                                + " window=" + window);
                for (RoofPlan.Column column : window.cells()) {
                    assertTrue(panes.stream().anyMatch(intent ->
                                    intent.pos().right() == column.x()
                                            && intent.pos().forward()
                                                    - HouseBlockPlanner.FORWARD_OFFSET == column.z()),
                            "gable window column " + column + " has no component pane seed=" + seed);
                }
                gables++;
            }
            seed++;
        }
        assertTrue(gables > 0, "no top-roof gable window was generated in the sampled seeds");
    }

    /** Plain or coloured (stained) glass pane family; never other window-like blocks. */
    private static boolean isGlassPaneFamily(String blockId) {
        int colon = blockId.indexOf(':');
        String path = colon >= 0 ? blockId.substring(colon + 1) : blockId;
        return path.equals("glass_pane") || path.endsWith("_glass_pane");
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
        var visible = ComponentWorld.of(intents, 64).values();
        Set<Long> ring = ComponentWorld.componentRing(visible, false);
        for (int componentX : new int[]{0, 2, 4, 6, 11, 14}) {
            assertTrue(ring.contains(CellSet.columnKey(componentX, 0)),
                    "preexisting component at " + componentX
                            + " excludes its Chebyshev-1 window ring");
        }
        assertFalse(ring.contains(CellSet.columnKey(20, 0)),
                "non-component structural intents do not join the component ring");
        Set<Long> upperRing = ComponentWorld.componentRing(visible, true);
        for (int componentX : new int[]{0, 2, 4, 6, 14}) {
            assertTrue(upperRing.contains(CellSet.columnKey(componentX, 0)),
                    "non-shack component at " + componentX + " still excludes the upper wall");
        }
        assertFalse(upperRing.contains(CellSet.columnKey(10, 0))
                        || upperRing.contains(CellSet.columnKey(11, 0))
                        || upperRing.contains(CellSet.columnKey(9, 0)),
                "ground-only shack pieces do not exclude an upper-storey window");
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
