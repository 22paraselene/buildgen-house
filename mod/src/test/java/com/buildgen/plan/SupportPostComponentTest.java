package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigLoader;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.LoadedStylePack;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.PlainsStyleProfile;
import com.buildgen.style.StylePack;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.nio.charset.StandardCharsets;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class SupportPostComponentTest {
    private static final long SEED = 5058534025899171913L;

    @Test
    void defaultProfileWritesPostsBracesAndFoundationThroughComponent() {
        HouseGenerator.HouseAssembly assembly = assemble("custom", defaultProfileJson());
        List<BlockIntent> intents = assembly.plan().localIntents();
        assertTrue(assembly.flight().isPresent(), "seed must build two storeys");
        int floorY = assembly.ground().floor().floorY();
        int upperY = assembly.flight().orElseThrow().upperY();
        OverhangSupport.Plan plan = supportPlan(assembly);
        assertFalse(plan.anchors().isEmpty());

        MaterialPalette palette = MaterialResolver.resolve(
                new PlainsStyleProfile(), assembly.plan().resolvedSeed());
        for (OverhangSupport.Anchor anchor : plan.anchors()) {
            int x = anchor.cell().x();
            int z = anchor.cell().z();
            BlockIntent base = find(intents, x, floorY - 1, z);
            assertTrue(base != null && base.owner().equals("component.support_posts"),
                    "support base missing at " + x + "," + z);
            for (int y = floorY; y < upperY; y++) {
                BlockIntent post = find(intents, x, y, z);
                assertTrue(post != null && post.owner().equals("component.support_posts")
                                && post.state().id().equals(palette.cornerPost().id()),
                        "support post missing at " + x + "," + y + "," + z);
            }
        }
        assertFalse(plan.braces().isEmpty());
        for (Map.Entry<CellSet.Cell, Direction> brace : plan.braces().entrySet()) {
            BlockIntent intent = find(intents, brace.getKey().x(), upperY - 1,
                    brace.getKey().z());
            assertTrue(intent != null && intent.owner().equals("component.support_posts"),
                    "support brace missing at " + brace.getKey());
            assertTrue(intent.state().id().contains("stairs"));
            assertEquals("top", intent.state().property("half").orElse(""));
            assertEquals(Orientation.of(Direction.NORTH)
                            .toWorldDirection(brace.getValue()).getSerializedName(),
                    intent.state().property("facing").orElse(""));
        }
        assertTrue(intents.stream().noneMatch(i -> i.owner().startsWith("support.")),
                "legacy hard-coded support owners must stay gone");
    }

    @Test
    void profileCanEditTheCornerFootprintTo2x2Or3x3() {
        for (int size : new int[] {2, 3}) {
            HouseGenerator.HouseAssembly assembly = assemble("custom", footprintProfile(size));
            List<BlockIntent> intents = assembly.plan().localIntents();
            OverhangSupport.Plan plan = supportPlan(assembly);
            int floorY = assembly.ground().floor().floorY();
            MaterialPalette palette = MaterialResolver.resolve(
                    new PlainsStyleProfile(), assembly.plan().resolvedSeed());
            assertFalse(plan.anchors().isEmpty());
            for (OverhangSupport.Anchor anchor : plan.anchors()) {
                List<CellSet.Cell> expected = new ArrayList<>();
                for (int i = 0; i < size; i++) {
                    for (int j = 0; j < size; j++) {
                        int x = anchor.cell().x()
                                + anchor.inward().getStepX() * i
                                + anchor.tangent().getStepX() * j;
                        int z = anchor.cell().z()
                                + anchor.inward().getStepZ() * i
                                + anchor.tangent().getStepZ() * j;
                        if (plan.overhang().contains(x, z)) {
                            expected.add(new CellSet.Cell(x, z));
                        }
                    }
                }
                assertFalse(expected.isEmpty());
                for (CellSet.Cell cell : expected) {
                    BlockIntent post = find(intents, cell.x(), floorY, cell.z());
                    assertTrue(post != null
                                    && post.owner().equals("component.support_posts")
                                    && post.state().id().equals(palette.cornerPost().id()),
                            "missing " + size + "x" + size + " post cell " + cell);
                }
            }
        }
    }

    @Test
    void storey2SectionExtendsTheSupportPostPlacementRange() {
        String json = """
                {
                  "id": "support_posts",
                  "tokens": {"C": "CORNER_POST", "F": "FOUNDATION"},
                  "widths": [{
                    "width": 3,
                    "sections": [
                      {"anchors": ["STOREY_1"], "offset": 0,
                       "grid": ["...", ".F.", "..."]},
                      {"anchors": ["STOREY_2"], "offset": 1,
                       "grid": ["...", ".C.", "..."]}
                    ]
                  }]
                }
                """;
        HouseGenerator.HouseAssembly assembly = assemble("custom", json);
        int upperY = assembly.flight().orElseThrow().upperY();
        OverhangSupport.Plan plan = supportPlan(assembly);
        assertFalse(plan.anchors().isEmpty());
        for (OverhangSupport.Anchor anchor : plan.anchors()) {
            BlockIntent extra = find(assembly.plan().localIntents(),
                    anchor.cell().x(), upperY + 1, anchor.cell().z());
            assertTrue(extra != null
                            && extra.owner().equals("component.support_posts"),
                    "STOREY_2 offset 1 was not rendered at " + anchor.cell());
        }
    }

    @Test
    void originAndOutsideProjectionCanUseTheFullThreeByThreeGrid() {
        String json = """
                {
                  "id": "support_posts",
                  "origin": [0, 0],
                  "tokens": {"C": "CORNER_POST"},
                  "widths": [{
                    "width": 3,
                    "sections": [
                      {"anchors": ["STOREY_1"], "offset": 0,
                       "grid": ["CCC", "CCC", "CCC"]}
                    ]
                  }]
                }
                """;
        StylePack base = ConfigLoader.loadBundledStylePack("plains");
        Map<String, ComponentProfile> components = new LinkedHashMap<>(base.components());
        components.put("support_posts", ConfigLoader.parseComponentProfile(json));
        StylePack style = new LoadedStylePack("custom", base.prototype(), Set.of(),
                base.material(), components, base.roomStructures(), base.specialRooms());
        BuildingConfig config = configWithOutsideProjection();
        GroundFloorPlan ground = TestPlans.straight(4L, 5);
        BuildingShell shell = ShellBuilder.build(ground);
        DoorPlan doors = DoorPlanner.plan(ground);
        StairFlight flight = StairFlightPlanner.plan(ground);
        UpperFloorPlan upper = UpperFloorPlanner.plan(
                ground, shell, ground.stair().orElseThrow(), flight);
        BuildingShell upperShell = ShellBuilder.buildUpper(upper);
        List<BlockIntent> intents = HouseBlockPlanner.twoFloors(
                ground, shell, doors, upper, upperShell, flight,
                MaterialResolver.resolve(style, 0L), Orientation.of(Direction.NORTH),
                List.of(new ComponentSetting(SupportPostComponent.ID)), config, style);
        CellSet upperSolid = com.buildgen.csg.CsgBuilding.ofUpper(upper).solidXZ();
        OverhangSupport.Plan plan = OverhangSupport.plan(
                shell.structuralCells(), upperSolid, 2, true);
        int floorY = ground.floor().floorY();
        MaterialPalette palette = MaterialResolver.resolve(style, 0L);
        for (OverhangSupport.Anchor anchor : plan.anchors()) {
            for (int i = 0; i < 3; i++) {
                for (int j = 0; j < 3; j++) {
                    int x = anchor.cell().x()
                            + anchor.inward().getStepX() * i
                            + anchor.tangent().getStepX() * j;
                    int z = anchor.cell().z()
                            + anchor.inward().getStepZ() * i
                            + anchor.tangent().getStepZ() * j;
                    BlockIntent post = find(intents, x, floorY, z);
                    assertTrue(post != null
                                    && post.owner().equals("component.support_posts")
                                    && post.state().id().equals(palette.cornerPost().id()),
                            "missing full 3x3 post cell " + x + "," + z);
                }
            }
        }
    }

    private static HouseGenerator.HouseAssembly assemble(String styleId, String profileJson) {
        StylePack base = ConfigLoader.loadBundledStylePack("plains");
        StylePack style = base;
        if (profileJson != null) {
            Map<String, ComponentProfile> components = new LinkedHashMap<>(base.components());
            components.put("support_posts", ConfigLoader.parseComponentProfile(profileJson));
            style = new LoadedStylePack(styleId, base.prototype(), Set.of(),
                    base.material(), components, base.roomStructures(), base.specialRooms());
        }
        return HouseGenerator.assemble(new GenerationContext(
                BuildingBlueprintRegistry.defaultBlueprint().id(),
                "residential", styleId, SEED,
                new GridPos(0, 64, 0), Direction.NORTH, style));
    }

    private static BuildingConfig configWithOutsideProjection() {
        try (var in = SupportPostComponentTest.class.getResourceAsStream(
                "/buildgen/configs/building/residential/house.json")) {
            if (in == null) {
                throw new IllegalStateException("house config resource missing");
            }
            String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            if (json.contains("\"allowOutsideProjection\"")) {
                return ConfigLoader.parseBuilding(json);
            }
            String patched = json.replaceFirst(
                    "\"support_posts\"\\s*:\\s*\\{",
                    "\"support_posts\": {\"allowOutsideProjection\": true,");
            return ConfigLoader.parseBuilding(patched);
        } catch (java.io.IOException e) {
            throw new RuntimeException(e);
        }
    }

    private static OverhangSupport.Plan supportPlan(HouseGenerator.HouseAssembly assembly) {
        CellSet upperSolid = com.buildgen.csg.CsgBuilding.ofUpper(
                assembly.upper().orElseThrow()).solidXZ();
        return OverhangSupport.plan(assembly.groundShell().structuralCells(), upperSolid,
                2, true);
    }

    private static String footprintProfile(int size) {
        String rows;
        if (size == 2) {
            rows = "\"...\",\".CC\",\".CC\"";
        } else {
            rows = "\".....\",\"..CCC\",\"..CCC\",\"..CCC\"";
        }
        String base = rows.replace("C", "F");
        return """
                {
                  "id": "support_posts",
                  "tokens": {"C": "CORNER_POST", "F": "FOUNDATION"},
                  "widths": [{
                    "width": 3,
                    "sections": [
                      {"anchors": ["STOREY_1"], "offset": 0, "grid": [%s]},
                      {"anchors": ["STOREY_1"], "offset": 1, "grid": [%s]},
                      {"anchors": ["STOREY_1"], "offset": 0, "from": "TOP",
                       "grid": [%s]}
                    ]
                  }]
                }
                """.formatted(base, rows, rows);
    }

    private static String defaultProfileJson() {
        return """
                {
                  "id": "support_posts",
                  "tokens": {"C": "CORNER_POST", "F": "FOUNDATION"},
                  "widths": [{
                    "width": 3,
                    "sections": [
                      {"anchors": ["STOREY_1"], "offset": 0,
                       "grid": ["...", ".F.", "..."]},
                      {"anchors": ["STOREY_1"], "offset": 1,
                       "grid": ["...", ".C.", "..."]},
                      {"anchors": ["STOREY_1"], "offset": 0, "from": "TOP",
                       "grid": ["...", ".C⇐", ".⇑."]}
                    ]
                  }]
                }
                """;
    }

    private static BlockIntent find(List<BlockIntent> intents, int x, int y, int z) {
        BlockIntent winner = null;
        for (BlockIntent intent : intents) {
            if (intent.pos().right() == x && intent.pos().y() == y - 64
                    && intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET == z
                    && (winner == null || intent.priority() >= winner.priority())) {
                winner = intent;
            }
        }
        return winner;
    }
}
