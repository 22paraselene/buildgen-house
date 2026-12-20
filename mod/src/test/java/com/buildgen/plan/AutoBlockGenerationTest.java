package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.ConfigLoader;
import com.buildgen.style.BlockCatalog;
import com.buildgen.style.LoadedStylePack;
import com.buildgen.style.PlainsStyleProfile;
import com.buildgen.style.StylePack;
import com.buildgen.style.VanillaMaterialTags;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/**
 * End-to-end generation through the production pipeline: auto doors pair lower
 * and upper leaves, auto beds become head/foot pairs facing the wall, and auto
 * chests pick left/right in world space (including mirror frames) for both the
 * vanilla and the Another Furniture catalog.
 */
class AutoBlockGenerationTest {
    private static final class AfCatalog implements BlockCatalog {
        private final Map<String, List<String>> tags = new LinkedHashMap<>();

        AfCatalog() {
            tags.put("another_furniture:curtains", List.of(
                    "another_furniture:white_curtain", "another_furniture:blue_curtain"));
            tags.put("another_furniture:sofas", List.of(
                    "another_furniture:white_sofa", "another_furniture:red_sofa",
                    "another_furniture:blue_sofa"));
            tags.put("another_furniture:chairs", List.of(
                    "another_furniture:oak_chair", "another_furniture:spruce_chair"));
            tags.put("another_furniture:tables", List.of(
                    "another_furniture:oak_table", "another_furniture:spruce_table"));
            tags.put("another_furniture:drawers", List.of(
                    "another_furniture:oak_drawer", "another_furniture:spruce_drawer"));
        }

        @Override
        public boolean available(String blockId) {
            return blockId.startsWith("minecraft:")
                    || blockId.startsWith("another_furniture:");
        }

        @Override
        public List<String> tagIds(String tag) {
            List<String> af = tags.get(tag);
            return af != null ? af : VanillaMaterialTags.DEFAULT.tagIds(tag);
        }
    }

    private static GenerationRuntime runtime(boolean anotherFurniture) {
        if (!anotherFurniture) {
            return GenerationRuntime.defaults();
        }
        return new GenerationRuntime(new AfCatalog(),
                ConfigLoader.loadBundledStateMappings(), ConfigLoader.loadBundledColors());
    }

    private static GenerationContext context(long seed, StylePack style) {
        return new GenerationContext("residential", "plains", seed,
                new GridPos(0, 64, 0), Direction.NORTH, style);
    }

    private static Map<String, WorldIntent> world(GenerationContext context,
            GenerationRuntime runtime) {
        Map<String, WorldIntent> world = new LinkedHashMap<>();
        for (WorldIntent in : BlockIntentCompiler.compile(
                HouseGenerator.assemble(context, LightEmissionResolver.NONE, runtime).plan(),
                context)) {
            world.put(posKey(in.pos()), in);
        }
        return world;
    }

    private static String posKey(GridPos pos) {
        return pos.x() + "," + pos.y() + "," + pos.z();
    }

    private static String neighborKey(GridPos pos, Direction direction) {
        return (pos.x() + direction.getStepX()) + "," + pos.y() + ","
                + (pos.z() + direction.getStepZ());
    }

    @Test
    void generatedDoorsPairLeavesAndBedsCarryWorldTowardWallFacing() {
        Set<String> hinges = new LinkedHashSet<>();
        Set<String> facings = new LinkedHashSet<>();
        for (long seed = 0; seed < 6; seed++) {
            for (boolean af : new boolean[] {false, true}) {
                String label = (af ? "af" : "vanilla") + " seed=" + seed;
                Map<String, WorldIntent> world = world(
                        context(seed, new PlainsStyleProfile()), runtime(af));
                int lowers = assertDoors(label, world, hinges, facings);
                int heads = assertBeds(label, world);
                assertTrue(lowers > 0, label + " must generate doors");
                assertTrue(heads > 0, label + " must generate beds");
            }
        }
        assertEquals(Set.of("left", "right"), hinges,
                "single- and double-leaf hinges both occur across the seeds");
        assertEquals(Set.of("north", "south", "east", "west"), facings,
                "doors face all four world directions across the seeds");
    }

    private static int assertDoors(String label, Map<String, WorldIntent> world,
            Set<String> hinges, Set<String> facings) {
        int lowers = 0;
        int uppers = 0;
        for (WorldIntent in : world.values()) {
            if (!in.state().id().endsWith("_door")) {
                continue;
            }
            String half = in.state().property("half").orElse("");
            String facing = in.state().property("facing").orElse("");
            String hinge = in.state().property("hinge").orElse("");
            boolean cabinetAccentDoor = Set.of("component.living_cabinet",
                            "component.bookcase", "component.wardrobe").contains(in.owner())
                    && in.state().id().equals("minecraft:spruce_door");
            assertTrue(in.owner().startsWith("door.") || cabinetAccentDoor,
                    label + " door block must come from a door owner or a cabinet accent door "
                            + "at " + in.pos() + ": " + in.owner() + " " + in.state().id());
            assertNotNull(Direction.byName(facing),
                    label + " door facing must be a world direction: " + facing);
            assertTrue(hinge.equals("left") || hinge.equals("right"),
                    label + " door hinge must be left/right: " + hinge);
            hinges.add(hinge);
            facings.add(facing);
            int dy = half.equals("lower") ? 1 : half.equals("upper") ? -1 : 0;
            if (dy == 0) {
                throw new AssertionError(label + " door has unexpected half '" + half
                        + "' at " + in.pos());
            }
            WorldIntent mate = world.get(posKey(new GridPos(
                    in.pos().x(), in.pos().y() + dy, in.pos().z())));
            assertNotNull(mate, label + " " + half + " door at " + in.pos()
                    + " has no matching " + (dy == 1 ? "upper" : "lower") + " leaf");
            assertEquals(in.state().id(), mate.state().id(),
                    label + " door leaf id mismatch above/below " + in.pos());
            assertEquals(dy == 1 ? "upper" : "lower",
                    mate.state().property("half").orElse(""),
                    label + " door half mismatch at " + in.pos());
            assertEquals(facing, mate.state().property("facing").orElse(""),
                    label + " door facing mismatch above/below " + in.pos());
            assertEquals(hinge, mate.state().property("hinge").orElse(""),
                    label + " door hinge mismatch above/below " + in.pos());
            assertEquals(in.owner(), mate.owner(),
                    label + " door owner mismatch above/below " + in.pos());
            if (dy == 1) {
                lowers++;
            } else {
                uppers++;
            }
        }
        assertEquals(lowers, uppers, label + " every lower leaf needs one upper leaf");
        return lowers;
    }

    private static int assertBeds(String label, Map<String, WorldIntent> world) {
        Map<String, WorldIntent> beds = new LinkedHashMap<>();
        for (WorldIntent in : world.values()) {
            if (in.state().id().endsWith("_bed")) {
                beds.put(posKey(in.pos()), in);
            }
        }
        int heads = 0;
        int feet = 0;
        for (WorldIntent in : beds.values()) {
            assertEquals("false", in.state().property("occupied").orElse(""),
                    label + " bed occupied must be false at " + in.pos());
            assertTrue(in.owner().startsWith("component."),
                    label + " bed owner " + in.owner());
            String part = in.state().property("part").orElse("");
            String facingName = in.state().property("facing").orElse("");
            Direction facing = Direction.byName(facingName);
            assertNotNull(facing, label + " bed facing must be a world direction: "
                    + facingName + " at " + in.pos());
            if (part.equals("head")) {
                heads++;
                WorldIntent foot = beds.get(neighborKey(in.pos(), facing.getOpposite()));
                assertNotNull(foot, label + " bed head at " + in.pos()
                        + " has no foot on the opposite side of facing " + facingName);
                assertEquals("foot", foot.state().property("part").orElse(""),
                        label + " partner below the head must be the foot");
                assertEquals(facingName, foot.state().property("facing").orElse(""),
                        label + " head and foot share one facing");
                // TOWARD_WALL means the head's facing side is the wall cell, not air/bed.
                WorldIntent wallSide = world.get(neighborKey(in.pos(), facing));
                assertNotNull(wallSide, label + " bed head at " + in.pos()
                        + " must point at a wall on its facing side " + facingName);
                assertFalse(wallSide.state().id().endsWith("_bed"),
                        label + " bed head facing must not point at another bed at " + in.pos());
                assertEquals("false", foot.state().property("occupied").orElse(""),
                        label + " bed foot occupied must be false");
            } else if (part.equals("foot")) {
                feet++;
                WorldIntent head = beds.get(neighborKey(in.pos(), facing));
                assertNotNull(head, label + " bed foot at " + in.pos()
                        + " has no head on its facing side " + facingName);
                assertEquals("head", head.state().property("part").orElse(""),
                        label + " partner above the foot must be the head");
                assertEquals(facingName, head.state().property("facing").orElse(""),
                        label + " foot and head share one facing");
            } else {
                throw new AssertionError(label + " bed at " + in.pos()
                        + " has no head/foot part: '" + part + "'");
            }
            assertEquals("false", in.state().property("occupied").orElse(""),
                    label + " bed occupied must be false");
        }
        assertEquals(heads, feet, label + " every bed head needs one foot");
        return heads;
    }

    @Test
    void autoChestsFollowFacingSidesInWorldSpace() {
        for (boolean af : new boolean[] {false, true}) {
            String label = af ? "af" : "vanilla";
            for (int width : new int[] {2, 1}) {
                Map<String, WorldIntent> world = chestWorld(width, runtime(af));
                Map<String, WorldIntent> chests = new LinkedHashMap<>();
                for (WorldIntent in : world.values()) {
                    if (in.owner().equals("component.sofa_set")
                            && in.state().id().equals("minecraft:chest")) {
                        chests.put(posKey(in.pos()), in);
                    }
                }
                assertTrue(!chests.isEmpty(), label + " width=" + width
                        + ": no auto chests were placed through RoomTemplatePlanner");
                Set<String> types = new LinkedHashSet<>();
                for (WorldIntent in : chests.values()) {
                    String type = in.state().property("type")
                            .orElse("MISSING");
                    String facingName = in.state().property("facing").orElse("MISSING");
                    Direction facing = Direction.byName(facingName);
                    assertNotNull(facing, label + " chest facing must be a world direction: "
                            + facingName);
                    types.add(type);
                    WorldIntent clockwise = chests.get(neighborKey(in.pos(), facing.getClockWise()));
                    WorldIntent counterClockwise = chests.get(
                            neighborKey(in.pos(), facing.getCounterClockWise()));
                    switch (type) {
                        case "left" -> {
                            assertNotNull(clockwise, label + " width=" + width
                                    + ": left chest at " + in.pos() + " needs a CW neighbour ("
                                    + facing.getClockWise() + ")");
                            assertEquals("right",
                                    clockwise.state().property("type").orElse(""),
                                    label + " width=" + width
                                            + ": a left half's CW neighbour is the right half");
                            assertNull(counterClockwise, label + " width=" + width
                                    + ": a left half must not also have a CCW chest neighbour");
                        }
                        case "right" -> {
                            assertNotNull(counterClockwise, label + " width=" + width
                                    + ": right chest at " + in.pos()
                                    + " needs a CCW neighbour (" + facing.getCounterClockWise()
                                    + ")");
                            assertEquals("left",
                                    counterClockwise.state().property("type").orElse(""),
                                    label + " width=" + width
                                            + ": a right half's CCW neighbour is the left half");
                            assertNull(clockwise, label + " width=" + width
                                    + ": a right half must not also have a CW chest neighbour");
                        }
                        case "single" -> {
                            assertNull(clockwise, label + " width=" + width
                                    + ": single chest at " + in.pos() + " must have no CW neighbour");
                            assertNull(counterClockwise, label + " width=" + width
                                    + ": single chest at " + in.pos()
                                    + " must have no CCW neighbour");
                        }
                        default -> throw new AssertionError(label + " width=" + width
                                + ": bad auto chest type '" + type + "' at " + in.pos());
                    }
                }
                if (width == 2) {
                    assertEquals(Set.of("left", "right"), types,
                            label + " width=2 chest template must pair left/right");
                    assertEquals(0, chests.size() % 2, label + " width=2 chests come in pairs");
                } else {
                    assertEquals(Set.of("single"), types,
                            label + " width=1 chest template must stay single");
                }
            }
        }
    }

    private static Map<String, WorldIntent> chestWorld(int width, GenerationRuntime runtime) {
        StylePack base = ConfigLoader.loadBundledStylePack("plains");
        ComponentProfile chest = ConfigLoader.parseFurnitureTemplate(
                chestTemplateJson(width));
        StylePack style = new LoadedStylePack("plains", true, Set.of(),
                base.material(), base.components(), base.roomStructures(),
                base.specialRooms(), Map.of("sofa_set", chest), base.colors(),
                base.maxColors());
        return world(context(3L, style), runtime);
    }

    /**
     * A cabinet rule places one bounded row per configured copy. Weighted tiles
     * tile side by side until blocked or at the configured length cap; at a
     * room corner the row may continue on the perpendicular wall. The reported
     * seed exercises straight rows and turned rows.
     */
    @Test
    void modularCabinetsTileIntoContiguousRowsAlongWalls() {
        long seed = 4755342238513588186L;
        Map<String, WorldIntent> world = world(
                context(seed, new PlainsStyleProfile()), runtime(false));
        Set<String> cabinetOwners = Set.of("component.living_cabinet",
                "component.kitchen_cabinet", "component.wardrobe", "component.bookcase");
        Map<String, Set<String>> columnsByOwner = new LinkedHashMap<>();
        for (WorldIntent in : world.values()) {
            if (cabinetOwners.contains(in.owner())) {
                columnsByOwner.computeIfAbsent(in.owner(), ignored -> new LinkedHashSet<>())
                        .add(in.pos().x() + "," + in.pos().z());
            }
        }
        assertTrue(columnsByOwner.containsKey("component.kitchen_cabinet"));
        assertTrue(columnsByOwner.containsKey("component.living_cabinet"));
        assertTrue(columnsByOwner.containsKey("component.wardrobe"));
        Map<String, Integer> maxLengths = Map.of(
                "component.kitchen_cabinet", 8,
                "component.living_cabinet", 6,
                "component.bookcase", 6,
                "component.wardrobe", 4);
        int longestRun = 0;
        int turnedRows = 0;
        for (Map.Entry<String, Set<String>> entry : columnsByOwner.entrySet()) {
            Set<String> unvisited = new LinkedHashSet<>(entry.getValue());
            while (!unvisited.isEmpty()) {
                String start = unvisited.iterator().next();
                unvisited.remove(start);
                ArrayDeque<int[]> queue = new ArrayDeque<>();
                String[] origin = start.split(",");
                queue.add(new int[] {Integer.parseInt(origin[0]), Integer.parseInt(origin[1])});
                int minX = Integer.MAX_VALUE;
                int maxX = Integer.MIN_VALUE;
                int minZ = Integer.MAX_VALUE;
                int maxZ = Integer.MIN_VALUE;
                Set<Integer> xs = new LinkedHashSet<>();
                Set<Integer> zs = new LinkedHashSet<>();
                while (!queue.isEmpty()) {
                    int[] cell = queue.removeFirst();
                    xs.add(cell[0]);
                    zs.add(cell[1]);
                    minX = Math.min(minX, cell[0]);
                    maxX = Math.max(maxX, cell[0]);
                    minZ = Math.min(minZ, cell[1]);
                    maxZ = Math.max(maxZ, cell[1]);
                    for (int[] step : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                        String next = (cell[0] + step[0]) + "," + (cell[1] + step[1]);
                        if (unvisited.remove(next)) {
                            queue.add(new int[] {cell[0] + step[0], cell[1] + step[1]});
                        }
                    }
                }
                int spanX = maxX - minX + 1;
                int spanZ = maxZ - minZ + 1;
                int cap = maxLengths.get(entry.getKey());
                // A run of path length <= cap may add one foreground depth
                // column perpendicular to its wall, so neither bbox span may
                // exceed cap + 1. A longer span would mean the row ignored
                // length.max.
                assertTrue(spanX <= cap + 1 && spanZ <= cap + 1,
                        entry.getKey() + " run exceeds max length " + cap + ": "
                                + spanX + "x" + spanZ + " cells=" + entry.getValue().size());
                if (Math.min(spanX, spanZ) <= 2) {
                    int major = Math.max(spanX, spanZ);
                    int distinctMajor = spanX >= spanZ ? xs.size() : zs.size();
                    assertEquals(major, distinctMajor,
                            entry.getKey() + " straight run must occupy every column along its wall");
                    assertTrue(major <= cap,
                            entry.getKey() + " straight run length " + major + " exceeds cap " + cap);
                    longestRun = Math.max(longestRun, major);
                } else {
                    // Both axes wider than a single wall row plus foreground:
                    // this connected component wrapped around a room corner.
                    assertTrue(spanX + spanZ <= cap + 3,
                            entry.getKey() + " turned run " + spanX + "x" + spanZ
                                    + " is longer than cap " + cap + " allows");
                    turnedRows++;
                }
            }
        }
        assertTrue(longestRun >= 5,
                "modular components must join into a multi-component row; longest=" + longestRun);
        assertTrue(turnedRows >= 1,
                "a cabinet run that reaches an eligible corner before its cap must turn");
    }

    private static String chestTemplateJson(int width) {
        String grid = width == 2 ? "CC" : "C";
        return """
                {"id":"sofa_set","kind":"furniture","placement":{"type":"room"},
                 "origin":[0,0],"wall":{"distance":[0]},
                 "tokens":{"C":{"kind":"MATERIAL","slot":"CHEST","facing":"INTO_ROOM"}},
                 "glyphSlots":{},
                 "widths":[{"width":%d,"sections":[
                   {"anchors":["STOREY_1","STOREY_2"],"offset":1,"grid":["%s"]}]}]}
                """.formatted(width, grid);
    }
}
