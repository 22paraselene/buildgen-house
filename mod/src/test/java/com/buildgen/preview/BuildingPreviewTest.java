package com.buildgen.preview;

import static org.junit.jupiter.api.Assertions.*;

import com.buildgen.command.BuildTarget;
import com.buildgen.config.ConfigLoader;
import com.buildgen.plan.BlockIntent;
import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.BuildingBlueprintRegistry;
import com.buildgen.plan.GenerationContext;
import com.buildgen.plan.GenerationRuntime;
import com.buildgen.plan.GridPos;
import com.buildgen.plan.HouseGenerator;
import com.buildgen.plan.LightEmissionResolver;
import com.buildgen.plan.LocalPos;
import com.buildgen.plan.Orientation;
import com.buildgen.plan.RoomPreview;
import com.buildgen.plan.TemplateStudio;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class BuildingPreviewTest {
    @Test
    void previewBuilding() throws IOException {
        var target = BuildTarget.resolve(System.getenv().getOrDefault("BUILDGEN_PREVIEW_ID", "small_house"),
                System.getenv("BUILDGEN_PREVIEW_STYLE"));
        long seed = Long.parseLong(System.getenv().getOrDefault("BUILDGEN_PREVIEW_SEED", "0"));
        var context = new GenerationContext(target.blueprintId(), target.categoryId(), target.styleId(),
                seed, new GridPos(0, 64, 0), Direction.NORTH, target.style());
        var runtime = new GenerationRuntime(GenerationRuntime.defaults().blocks(),
                ConfigLoader.loadBundledStateMappings(), ConfigLoader.loadBundledColors());
        String profile = System.getenv("BUILDGEN_PREVIEW_ROOM");
        boolean studio = Boolean.parseBoolean(System.getenv("BUILDGEN_PREVIEW_STUDIO"));
        boolean atWindow = Boolean.parseBoolean(System.getenv("BUILDGEN_PREVIEW_AT_WINDOW"));
        boolean chimney = Boolean.parseBoolean(System.getenv("BUILDGEN_PREVIEW_CHIMNEY"));
        String window = System.getenv("BUILDGEN_PREVIEW_WINDOW");
        String furniture = System.getenv("BUILDGEN_PREVIEW_FURNITURE");
        if (window != null && window.isBlank()) window = null;
        if (furniture != null && furniture.isBlank()) furniture = null;
        boolean isolated = studio || profile != null && !profile.isBlank();
        int width = Integer.parseInt(System.getenv().getOrDefault("BUILDGEN_PREVIEW_WIDTH", "9"));
        int depth = Integer.parseInt(System.getenv().getOrDefault("BUILDGEN_PREVIEW_DEPTH", "9"));
        int storey = Integer.parseInt(System.getenv().getOrDefault("BUILDGEN_PREVIEW_STOREY", "1"));
        var plan = studio ? TemplateStudio.generate(target, context, runtime, width, depth, window, chimney, furniture, atWindow)
                : isolated ? RoomPreview.generate(target, context, profile, width, depth, storey)
                : HouseGenerator.generate(context, LightEmissionResolver.NONE, runtime);
        String sample = isolated ? profile + " " + width + "x" + depth + " STOREY_" + storey : null;
        Path dir = PreviewPaths.resolve(target.blueprintId(), target.styleId(), "seed-" + seed);
        if (studio) {
            sample = "Studio " + width + "x" + depth + (chimney ? " chimney" : "")
                    + (window == null ? "" : " " + window) + (furniture == null ? "" : " " + furniture) + (atWindow ? " at-window" : "");
            dir = dir.resolve("studio").resolve(width + "x" + depth);
            if (atWindow) dir = dir.resolve("at-window");
            if (chimney) dir = dir.resolve("chimney");
            if (window != null) dir = dir.resolve("window-" + window);
            if (furniture != null) dir = dir.resolve("furniture-" + furniture);
        } else if (isolated) dir = dir.resolve("room-" + profile).resolve(width + "x" + depth + "-storey-" + storey);
        int turn = Integer.parseInt(System.getenv().getOrDefault("BUILDGEN_PREVIEW_TURN", "0"));
        if (turn != 0 && turn != 180) throw new IllegalArgumentException("preview turn must be 0 or 180");
        if (turn == 180) dir = dir.resolve("turn-180");
        String owner = System.getenv("BUILDGEN_PREVIEW_OWNER");
        if (owner != null && owner.isBlank()) owner = null;
        if (owner != null) dir = dir.resolve("owner-" + java.net.URLEncoder.encode(owner, java.nio.charset.StandardCharsets.UTF_8));
        String requested = System.getenv("BUILDGEN_PREVIEW_Y");
        Integer y = requested == null || requested.isBlank() ? null : Integer.valueOf(requested);
        if (y != null) dir = dir.resolve("at-y" + y);
        var result = PlanPreviewRenderer.render(plan, context, dir, y, target.config().storeyHeight(), sample, owner, studio, turn);
        if (y != null) assertTrue(Files.size(dir.resolve("slice-y" + y + ".png")) > 0);
        boolean roofViews = !isolated && !com.buildgen.plan.RoofCatalog.NONE.equals(target.config().roofKind());
        assertEquals((roofViews ? 9 : 7) + 2 * plan.floors() + (owner == null ? 0 : 3), result.images().size());
        if (isolated) assertTrue(Files.size(dir.resolve("room-iso.png")) > 0);
        assertEquals(result.nonAir() + 1, Files.readAllLines(dir.resolve("blocks.tsv")).size());
        Files.writeString(dir.resolve("plan.txt"), "building=" + target.blueprintId() + " style=" + target.styleId()
                + " seed=" + seed + " version=" + plan.generatorVersion() + " facing=" + context.facing()
                + (isolated ? " single-room" : " floors=" + plan.floors())
                 + " storeyHeight=" + target.config().storeyHeight() + (isolated ? " sample=" + sample : "") + (owner == null ? "" : " owner=" + owner)
                 + " viewTurn=" + turn
                + "\nnotes=" + plan.notes() + "\nids=" + result.blockCounts()
                + "\nregistered=" + new java.util.TreeSet<>(BuildingBlueprintRegistry.blueprintIds()) + "\n");
        Path pointer = PreviewPaths.resolve(".last-output.txt");
        Files.createDirectories(pointer.getParent());
        Files.writeString(pointer, dir.toAbsolutePath().toString());
    }

    @Test
    void reverseViewKeepsWorldStatesAndMirrorsOnlyObservationCoordinates() throws IOException {
        var target = BuildTarget.resolve("library");
        var context = new GenerationContext(target.blueprintId(), target.categoryId(), target.styleId(),
                0, new GridPos(0, 64, 0), Direction.NORTH, target.style());
        var plan = HouseGenerator.generate(context);
        Path root = PreviewPaths.resolve("view-turn-test");
        var forward = PlanPreviewRenderer.render(plan, context, root.resolve("forward"));
        var reverse = PlanPreviewRenderer.render(plan, context, root.resolve("reverse"),
                null, 5, null, null, false, 180);
        assertEquals(forward.nonAir(), reverse.nonAir());
        assertEquals(readBlockPositions(root.resolve("forward")), readBlockPositions(root.resolve("reverse")));
    }

    private static Map<String, List<String>> readBlockPositions(Path dir) throws IOException {
        var rows = Files.readAllLines(dir.resolve("blocks.tsv")).stream().skip(1).map(row -> row.split("\\t", -1)).toList();
        int x0 = rows.stream().mapToInt(row -> Integer.parseInt(row[0])).min().orElseThrow();
        int z0 = rows.stream().mapToInt(row -> Integer.parseInt(row[2])).min().orElseThrow();
        int y0 = rows.stream().mapToInt(row -> Integer.parseInt(row[1])).min().orElseThrow();
        var result = new java.util.HashMap<String, List<String>>();
        for (String[] cell : rows) {
            String key = (Integer.parseInt(cell[0]) - x0) + "," + (Integer.parseInt(cell[1]) - y0)
                    + "," + (Integer.parseInt(cell[2]) - z0);
            result.computeIfAbsent(key, ignored -> new java.util.ArrayList<>()).add(cell[3] + cell[4] + cell[5]);
        }
        result.values().forEach(java.util.Collections::sort);
        return result;
    }

    private static final LocalPos ZERO = new LocalPos(0, 0, 0);
    private static final Orientation NORTH = Orientation.of(Direction.NORTH);

    @Test
    void studioHasClosedNeutralShellAndRealComponentClearance() {
        var target = BuildTarget.resolve("small_house");
        var input = new GenerationContext(target.blueprintId(), target.categoryId(), target.styleId(),
                0, new GridPos(0, 64, 0), Direction.NORTH, target.style());
        var runtime = new GenerationRuntime(GenerationRuntime.defaults().blocks(),
                ConfigLoader.loadBundledStateMappings(), ConfigLoader.loadBundledColors());
        int height = target.config().storeyHeight();
        var empty = TemplateStudio.generate(target, input, runtime, 9, 8, null, false, null, false);
        var shell = empty.localIntents();
        assertEquals(1, shell.stream().map(BlockIntent::state).distinct().count());
        assertEquals(11 * 10 * (height + 1) - 9 * 8 * (height - 1), shell.size());
        assertEquals(shell.size(), shell.stream().map(BlockIntent::pos).distinct().count());
        assertThrows(IllegalArgumentException.class, () -> TemplateStudio.generate(target, input, runtime,
                9, 9, null, false, "unknown/fixture", false));

        var plan = TemplateStudio.generate(target, input, runtime, 9, 9, "window_wall_2", true, "desk_set", true);
        assertTrue(plan.notes().isEmpty(), () -> plan.notes().toString());
        assertFalse(plan.localIntents().stream().anyMatch(i -> i.owner().startsWith("studio.")));
        var visible = PlanPreviewRenderer.studioSection(plan.localIntents(), height);
        assertTrue(visible.stream().noneMatch(i -> i.owner().equals("ceiling.fill")));
        var finalBlocks = com.buildgen.plan.BlockIntentCompiler.compile(plan, input).stream()
                .filter(i -> !i.state().equals(BlockSpec.AIR)).toList();
        assertTrue(finalBlocks.stream().anyMatch(i -> i.owner().equals("component.chimney")
                && i.pos().y() > input.origin().y() + height));
        var panes = finalBlocks.stream().filter(i -> i.owner().equals("component.windows")).toList();
        var desk = finalBlocks.stream().filter(i -> i.owner().equals("component.desk_set")).toList();
        assertTrue(panes.stream().anyMatch(w -> desk.stream().anyMatch(d ->
                d.pos().x() == w.pos().x() && d.pos().z() == w.pos().z() + 1)));
    }

    @Test
    void isolatedRoomUsesClearDimensionsAndRebasesBothStoreys() {
        var target = BuildTarget.resolve("library");
        var context = new GenerationContext(target.blueprintId(), target.categoryId(), target.styleId(),
                0, new GridPos(0, 64, 0), Direction.NORTH, target.style());
        for (int width : List.of(11, 12)) {
            for (int storey : List.of(1, 2)) {
                var plan = RoomPreview.generate(target, context, target.config().roomStructure().profile(),
                        width, width + 4, storey);
                var deck = plan.localIntents().stream().map(BlockIntent::pos).filter(p -> p.y() == 0).toList();
                var x = deck.stream().mapToInt(LocalPos::right).summaryStatistics();
                var z = deck.stream().mapToInt(LocalPos::forward).summaryStatistics();
                assertFalse(deck.isEmpty());
                assertTrue(x.getMax() - x.getMin() + 1 >= width);
                assertTrue(z.getMax() - z.getMin() + 1 >= width + 4);
            }
        }
    }

    @Test
    void thinPanelsConnectionsAndFurnitureUsePartialVolumes() {
        for (Direction d : Direction.Plane.HORIZONTAL) {
            var frame = Orientation.of(d);
            var door = BlockSpec.door("minecraft:oak_door", d, false);
            var closed = PreviewGeometry.boxes(ZERO, Map.of(ZERO, door), frame).getFirst();
            assertEquals(0, closed.z());
            assertEquals(3, closed.endZ());
            var open = BlockSpec.with(door.id(), Map.of("facing", d.getSerializedName(), "open", "true", "hinge", "left"));
            assertEquals(3, PreviewGeometry.boxes(ZERO, Map.of(ZERO, open), frame).getFirst().endX());
            var bed = BlockSpec.with("minecraft:red_bed", Map.of("part", "head", "facing", d.getSerializedName()));
            var parts = PreviewGeometry.boxes(ZERO, Map.of(ZERO, bed), frame);
            assertTrue(parts.stream().allMatch(b -> b.endY() < 16));
            assertTrue(parts.stream().filter(b -> b.y() == 0).allMatch(b -> b.endZ() == 16));
        }
        for (String id : List.of("minecraft:oak_fence", "minecraft:glass_pane")) {
            var state = BlockSpec.with(id, Map.of("north", "false", "east", "true"));
            var scene = Map.of(ZERO, state, new LocalPos(0, 0, 1), state);
            var parts = PreviewGeometry.boxes(ZERO, scene, NORTH);
            assertTrue(parts.stream().noneMatch(b -> b.endZ() == 16));
            assertTrue(parts.stream().anyMatch(b -> b.endX() == 16));
        }
    }

    @Test
    void interiorKeepsOnlyTheSelectedDeckAndTwoRows() {
        var levels = java.util.stream.IntStream.range(0, 12).mapToObj(y ->
                new BlockIntent(new LocalPos(0, y, 0), BlockSpec.of("minecraft:stone"), "wall", 1)).toList();
        assertEquals(levels.subList(5, 8), PlanPreviewRenderer.interior(levels, 5, 5));
        assertEquals(levels.subList(0, 2), PlanPreviewRenderer.interior(levels, 0, 2));
    }

    @Test
    void stairRiseAndTurnsFollowWorldFacing() {
        for (Direction d : Direction.Plane.HORIZONTAL) {
            var frame = Orientation.of(d);
            for (boolean top : new boolean[]{false, true}) {
                for (String shape : new String[]{"straight", "inner_left", "inner_right", "outer_left", "outer_right"}) {
                    var state = BlockSpec.with("minecraft:oak_stairs", Map.of("facing", d.getSerializedName(),
                            "half", top ? "top" : "bottom", "shape", shape));
                    var boxes = PreviewGeometry.boxes(ZERO, Map.of(ZERO, state), frame);
                    assertEquals(top ? 8 : 0, boxes.getFirst().y());
                    var steps = boxes.subList(1, boxes.size());
                    assertEquals(shape.startsWith("inner") ? 3 : shape.startsWith("outer") ? 1 : 2, steps.size());
                    for (var step : steps) {
                        assertEquals(top ? 0 : 8, step.y());
                        if (!shape.startsWith("inner")) assertEquals(8, step.z());
                        if (shape.startsWith("outer") || step.z() == 0) {
                            Direction localFacing = Direction.Plane.HORIZONTAL.stream()
                                    .filter(side -> frame.toWorldDirection(side) == d).findFirst().orElseThrow();
                            assertEquals(shape.endsWith("left") == (localFacing.getCounterClockWise() == Direction.EAST) ? 8 : 0,
                                    step.x(), "stair left follows ascent, not the world X axis");
                        }
                    }
                }
            }
        }
    }

    private static final int[] STAIRS_SHAPE_BY_STATE = {12, 5, 3, 10, 14, 13, 7, 11, 13, 7, 11, 14, 8, 4, 1, 2, 4, 1, 2, 8};

    @Test
    void stairOctetsMatchVanillaShapeTable() {
        var frame = Orientation.of(Direction.NORTH);
        var distinctShapes = new java.util.HashSet<String>();
        for (var shape : net.minecraft.world.level.block.state.properties.StairsShape.values()) {
            for (Direction d : Direction.Plane.HORIZONTAL) for (boolean top : new boolean[]{false, true}) {
                var state = BlockSpec.with("minecraft:oak_stairs", Map.of("facing", d.getSerializedName(),
                        "half", top ? "top" : "bottom", "shape", shape.getSerializedName()));
                var boxes = PreviewGeometry.boxes(ZERO, Map.of(ZERO, state), frame);
                Direction localFacing = Direction.Plane.HORIZONTAL.stream()
                        .filter(side -> frame.toWorldDirection(side) == d).findFirst().orElseThrow();
                int mask = STAIRS_SHAPE_BY_STATE[shape.ordinal() * 4 + localFacing.get2DDataValue()];
                distinctShapes.add(top + ":" + mask);
                for (int x : new int[]{0, 8}) for (int z : new int[]{0, 8}) {
                    int bit = 1 << ((x == 8 ? 1 : 0) + (z == 8 ? 2 : 0));
                    int y = top ? 0 : 8;
                    assertEquals((mask & bit) != 0, boxes.stream().anyMatch(b -> b.x() == x && b.z() == z
                            && b.y() == y && b.endX() == x + 8 && b.endY() == y + 8 && b.endZ() == z + 8),
                            d + " " + shape + " top=" + top + " at " + x + "," + z);
                }
            }
        }
        assertEquals(24, distinctShapes.size(), "12 bottom and 12 top octet geometries");
    }

    @Test
    void frontProjectionShowsBackingOnlyThroughUnoccupiedParts() {
        var behind = new LocalPos(0, 0, 1);
        var backing = BlockSpec.of("minecraft:stone");
        var background = new BlockIntent(behind, backing, "back", 1);
        for (var state : List.of(BlockSpec.slab("minecraft:oak_slab", false),
                BlockSpec.stair("minecraft:oak_stairs", Direction.EAST, false))) {
            var scene = Map.of(ZERO, state, behind, backing);
            var shapes = Map.of(ZERO, PreviewGeometry.boxes(ZERO, scene, NORTH),
                    behind, PreviewGeometry.boxes(behind, scene, NORTH));
            var image = PlanPreviewRenderer.project(List.of(new BlockIntent(ZERO, state, "front", 1),
                    background), shapes, "front", "occlusion");
            int center = image.getWidth() / 2;
            int quarter = PlanPreviewRenderer.SIDE_SCALE / 4;
            int midY = PlanPreviewRenderer.HEADER + PlanPreviewRenderer.MARGIN + 2 * quarter;
            int upperLeft = image.getRGB(center - quarter, midY - quarter);
            int upperRight = image.getRGB(center + quarter, midY - quarter);
            int lowerLeft = image.getRGB(center - quarter, midY + quarter);
            assertNotEquals(upperLeft, lowerLeft);
            assertEquals(state.property("facing").isPresent() ? lowerLeft : upperLeft, upperRight);
        }
    }

    @Test
    void slabHalvesAndWallConnections() {
        for (var type : new String[]{"top", "bottom", "double"}) {
            var slab = BlockSpec.with("minecraft:stone_slab", Map.of("type", type));
            var box = PreviewGeometry.boxes(ZERO, Map.of(ZERO, slab), NORTH).getFirst();
            assertEquals(type.equals("top") ? 8 : 0, box.y());
            assertEquals(type.equals("bottom") ? 8 : 16, box.endY());
        }
        var wall = BlockSpec.of("minecraft:stone_brick_wall");
        var line = Map.of(ZERO, wall, new LocalPos(-1, 0, 0), wall, new LocalPos(1, 0, 0), wall);
        var arms = PreviewGeometry.boxes(ZERO, line, NORTH);
        assertEquals(2, arms.size());
        assertTrue(arms.stream().allMatch(b -> b.endY() == 14 && b.endZ() - b.z() == 6));
        var corner = BlockSpec.with(wall.id(), Map.of("north", "tall", "east", "none", "up", "true"));
        var boxes = PreviewGeometry.boxes(ZERO, Map.of(ZERO, corner, new LocalPos(1, 0, 0), wall), NORTH);
        assertEquals(2, boxes.size());
        assertTrue(boxes.stream().anyMatch(b -> b.endZ() == 16 && b.endY() == 16));
    }
}
