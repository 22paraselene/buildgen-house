package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ComponentProfile;
import com.buildgen.config.ConfigLoader;
import com.buildgen.geom.CellSet;
import com.buildgen.style.PlainsStyleProfile;
import com.buildgen.style.StylePack;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/**
 * Shack-first execution order and the furniture windowPolicy contract:
 * shack lands before windows; ordinary cabinets/furniture are planned after
 * window selection. The default ALLOW keeps historical placements in front of
 * windows; AVOID (wardrobe) rejects candidates whose wall column or own cells
 * carry a selected window/curtain intent.
 */
class WindowPolicyOrderTest {
    private static final long[] SEEDS = {
            0L, 2L, 3L, 4L, 6L, 11L, 12L, 29L, 104L, 109L, 1896005419575819629L
    };

    private static GenerationContext context(long seed) {
        return new GenerationContext("residential", "plains", seed, new GridPos(0, 64, 0),
                Direction.NORTH, new PlainsStyleProfile());
    }

    private static long key(int x, int z) {
        return CellSet.columnKey(x, z);
    }

    @Test
    void shackAndWindowsRunBeforeOrdinaryCabinetsAndFurniture() {
        assertEquals(HouseComponent.Phase.AFTER_OPENINGS,
                HouseComponents.find(ShackComponent.ID).orElseThrow().phase());
        assertEquals(HouseComponent.Phase.AFTER_OPENINGS,
                HouseComponents.find(WindowComponent.ID).orElseThrow().phase());
        assertEquals(HouseComponent.Phase.AFTER_OPENINGS,
                HouseComponents.find(DoorComponent.ID).orElseThrow().phase());
        assertEquals(HouseComponent.Phase.AFTER_OPENINGS,
                HouseComponents.find(ExteriorWallLightComponent.ID).orElseThrow().phase(),
                "restored pre-shack opening order keeps exterior lights before terrace lights");
        assertEquals(HouseComponent.Phase.AFTER_FURNITURE,
                HouseComponents.find(WallLightComponent.ID).orElseThrow().phase(),
                "wall_light stays last");

        StylePack pack = ConfigLoader.loadBundledStylePack("plains");
        assertEquals(Set.of("bed_set", "desk_set", "dining_table_set", "sofa_set"),
                pack.furnitureTemplates().keySet(),
                "ordinary furniture accessor excludes shack-specific pieces");
        assertEquals(Set.of("anvil", "forging_furnace", "smelting_furnace", "smithing_table"),
                pack.shackFurnitureTemplates().keySet());
        for (ComponentProfile ordinary : pack.furnitureTemplates().values()) {
            assertEquals(ComponentProfile.WindowPolicy.ALLOW, ordinary.windowPolicy(),
                    ordinary.id() + " keeps the default allow window policy");
        }
        for (ComponentProfile shack : pack.shackFurnitureTemplates().values()) {
            assertEquals(ComponentProfile.WindowPolicy.ALLOW, shack.windowPolicy(),
                    shack.id() + " defaults to allow (windowPolicy is irrelevant inside the shed)");
        }
        assertEquals(ComponentProfile.WindowPolicy.AVOID,
                pack.cabinetTemplates().get("wardrobe").windowPolicy(),
                "wardrobe explicitly avoids selected windows");
        for (String allowCabinet : List.of("bookcase", "kitchen_cabinet", "living_cabinet")) {
            assertEquals(ComponentProfile.WindowPolicy.ALLOW,
                    pack.cabinetTemplates().get(allowCabinet).windowPolicy(),
                    allowCabinet + " keeps allow");
        }
    }

    @Test
    void wardrobeAvoidsSelectedWindowsWhileAllowFurnitureCanStandInFrontOfThem() {
        int checkedWardrobes = 0;
        int checkedWindows = 0;
        int allowInFrontOfWindow = 0;
        Set<String> allowInFrontOwners = new HashSet<>();
        for (long seed : SEEDS) {
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(context(seed));
            int floorY = assembly.ground().floor().floorY();
            int upperY = assembly.upper().map(UpperFloorPlan::floorY).orElse(-1);
            int roofY = upperY > 0 ? upperY + assembly.ground().program().storeyHeight()
                    : floorY + assembly.ground().program().storeyHeight();
            BuildingShell lowShell = assembly.groundShell();
            BuildingShell upShell = assembly.upperShell().orElse(null);
            List<BlockIntent> local = assembly.plan().localIntents();

            // Selected wall-window columns per storey (component.windows intents
            // on real shell wall cells; curtains/glass at interior columns also
            // count as occupied window cells for the same-column check).
            Set<Long> lowWindowCells = new HashSet<>();
            Set<Long> upWindowCells = new HashSet<>();
            Set<Long> lowWindowWalls = new HashSet<>();
            Set<Long> upWindowWalls = new HashSet<>();
            int localWindows = 0;
            for (BlockIntent intent : local) {
                if (!intent.owner().equals("component.windows")) {
                    continue;
                }
                localWindows++;
                int y = intent.pos().y() + floorY;
                int x = intent.pos().right();
                int z = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
                boolean upper = upperY > 0 && y >= upperY;
                if (upper) {
                    upWindowCells.add(key(x, z));
                    if (upShell.wallCells().contains(x, z)) {
                        upWindowWalls.add(key(x, z));
                    }
                } else {
                    lowWindowCells.add(key(x, z));
                    if (lowShell.wallCells().contains(x, z)) {
                        lowWindowWalls.add(key(x, z));
                    }
                }
            }
            assertTrue(localWindows > 0, "seed " + seed + " still has wall windows after shack-first order");
            checkedWindows += localWindows;

            List<WorldIntent> compiled = BlockIntentCompiler.compile(assembly.plan(), context(seed));
            long compiledWindows = compiled.stream()
                    .filter(i -> i.owner().equals("component.windows")).count();
            assertEquals(localWindows, compiledWindows,
                    "seed " + seed + " selected wall windows survive later furniture/wall lights");

            int seedWardrobes = 0;
            for (BlockIntent intent : local) {
                String owner = intent.owner();
                if (!owner.startsWith("component.")) {
                    continue;
                }
                int y = intent.pos().y() + floorY;
                int x = intent.pos().right();
                int z = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
                boolean upper = upperY > 0 && y >= upperY;
                if (y < floorY || y >= roofY) {
                    continue;
                }
                Set<Long> windowCells = upper ? upWindowCells : lowWindowCells;
                Set<Long> windowWalls = upper ? upWindowWalls : lowWindowWalls;
                String shortOwner = owner.substring("component.".length());
                if (shortOwner.equals("wardrobe")) {
                    seedWardrobes++;
                    checkedWardrobes++;
                    long k = key(x, z);
                    assertFalse(windowCells.contains(k), "seed " + seed
                            + " wardrobe token at " + x + "," + y + "," + z
                            + " occupies a selected window/curtain cell");
                    BuildingShell shell = upper ? upShell : lowShell;
                    for (int[] delta : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                        int nx = x + delta[0];
                        int nz = z + delta[1];
                        // Every wardrobe token is at the wall-facing depth row;
                        // the covered wall column behind it is its neighbour.
                        assertFalse(shell.wallCells().contains(nx, nz)
                                        && windowWalls.contains(key(nx, nz)),
                                "seed " + seed + " wardrobe token at " + x + "," + y + "," + z
                                        + " stands in front of window wall column " + nx + "," + nz);
                    }
                } else {
                    boolean allow = Set.of("bed_set", "sofa_set", "dining_table_set",
                            "desk_set", "bookcase", "kitchen_cabinet", "living_cabinet")
                            .contains(shortOwner);
                    if (!allow) {
                        continue;
                    }
                    BuildingShell shell = upper ? upShell : lowShell;
                    for (int[] delta : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                        int nx = x + delta[0];
                        int nz = z + delta[1];
                        // An allow piece directly in front of a window wall column.
                        if (shell.wallCells().contains(nx, nz) && windowWalls.contains(key(nx, nz))) {
                            allowInFrontOfWindow++;
                            allowInFrontOwners.add(shortOwner);
                        }
                    }
                }
            }
            assertTrue(seedWardrobes > 0, "seed " + seed + " still places a wardrobe when room exists");
        }
        assertTrue(checkedWardrobes > 0 && checkedWindows > 0);
        assertTrue(allowInFrontOfWindow > 0,
                "allow furniture/cabinets still stand directly in front of selected windows; "
                        + "observed none across " + SEEDS.length + " seeds");
        assertTrue(allowInFrontOwners.size() >= 2,
                "allow in-front placement is not limited to a single template: " + allowInFrontOwners);
    }

    @Test
    void wallWindowsAvoidChimneyColumnsBecauseChimneyRunsBeforeWindows() {
        int seedsWithChimney = 0;
        int checkedWindows = 0;
        for (long seed : SEEDS) {
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(context(seed));
            List<BlockIntent> local = assembly.plan().localIntents();
            Set<Long> chimneyColumns = new HashSet<>();
            for (BlockIntent intent : local) {
                if (intent.owner().startsWith("component.chimney")) {
                    chimneyColumns.add(key(intent.pos().right(),
                            intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET));
                }
            }
            if (!chimneyColumns.isEmpty()) {
                seedsWithChimney++;
            }
            for (BlockIntent intent : local) {
                if (!intent.owner().equals("component.windows")) {
                    continue;
                }
                checkedWindows++;
                int wx = intent.pos().right();
                int wz = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
                for (long chimney : chimneyColumns) {
                    int cx = (int) (chimney >> 32);
                    int cz = (int) chimney;
                    assertTrue(Math.max(Math.abs(wx - cx), Math.abs(wz - cz)) > 1,
                            "seed " + seed + " window column " + wx + "," + wz
                                    + " must avoid preexisting chimney column " + cx + "," + cz);
                }
            }
        }
        assertTrue(seedsWithChimney > 0, "sample contains at least one chimney");
        assertTrue(checkedWindows > 0, "sample contains wall windows to check");
    }
}
