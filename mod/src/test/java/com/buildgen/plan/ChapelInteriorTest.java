package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.*;

import com.buildgen.config.ConfigLoader;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.preview.PlanPreviewRenderer;
import com.buildgen.preview.PreviewPaths;
import com.buildgen.preview.PlanPreviewRenderer.GridPanel;
import com.buildgen.preview.PlanPreviewRenderer.GridSlice;
import com.buildgen.style.BlockCatalog;
import com.buildgen.style.StyleRegistry;
import com.buildgen.style.VanillaMaterialTags;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class ChapelInteriorTest {
    private static final String BENCH = "another_furniture:oak_bench";
    private static final String SEAT = "component.chapel_pew";
    private static final String CANDLES = "component.chapel_candles";
    private static final Path OUTPUT = PreviewPaths.resolve("chapel-interior");

    @Test
    void benchesRemainSymmetricAndAllTransitionsAreWalkableWithOrWithoutMod() throws Exception {
        for (boolean modded : List.of(true, false)) for (long seed : List.of(0L, 2L, 7L)) {
            var catalog = new BlockCatalog() {
                @Override public boolean available(String id) { return modded && id.equals(BENCH) || VanillaMaterialTags.DEFAULT.available(id); }
                @Override public List<String> tagIds(String tag) {
                    return modded && tag.equals("another_furniture:benches") ? List.of(BENCH) : VanillaMaterialTags.DEFAULT.tagIds(tag);
                }
            };
            var runtime = new GenerationRuntime(catalog, ConfigLoader.loadBundledStateMappings(), ConfigLoader.loadBundledColors());
            var config = BuildingBlueprintRegistry.configFor("church");
            Direction entrance = seed == 7 ? Direction.EAST : Direction.NORTH;
            var context = new GenerationContext(config.id(), config.category(), config.styleId(), seed,
                    new GridPos(0, 64, 0), entrance, StyleRegistry.find(config.styleId()).orElseThrow());
            var assembly = HouseGenerator.assemble(context, b -> b.id().equals("minecraft:candle") ? 12 : 0, runtime);
            var room = assembly.ground().floor().rooms().stream().filter(r -> r.configRoomId().equals("nave")).findFirst().orElseThrow();
            var bounds = room.bounds().orElseThrow();
            int mid = bounds.x0() + bounds.width() / 2, width = (bounds.width() - 5) / 2;
            Map<LocalPos, WorldIntent> blocks = new HashMap<>();
            var compiled = BlockIntentCompiler.compile(assembly.plan(), context);
            // Go through the compiler, then index only the local cells this inspection uses.
            var world = compiled.stream().collect(java.util.stream.Collectors.toMap(WorldIntent::pos, w -> w));
            for (int z = bounds.z0() - 1; z <= bounds.z1(); z++) for (int x = bounds.x0() - 1; x <= bounds.x1(); x++) {
                for (int y = 0; y <= 3; y++) {
                    var key = new LocalPos(x, y, z);
                    var w = world.get(context.orientation().toWorld(context.origin(), new LocalPos(x, y, z + HouseBlockPlanner.FORWARD_OFFSET)));
                    if (w != null) blocks.put(key, w);
                }
            }
            var rows = new TreeMap<Integer, Map<Integer, BlockSpec>>();
            for (var entry : blocks.entrySet()) if (entry.getValue().owner().equals(SEAT)) {
                var p = entry.getKey();
                assertEquals(1, p.y());
                rows.computeIfAbsent(p.forward(), ignored -> new TreeMap<>()).put(p.right(), entry.getValue().state());
            }
            assertTrue(rows.size() >= 2, "expected coherent rows with seed " + seed);
            int last = bounds.z0();
            for (var row : rows.entrySet()) {
                assertTrue(row.getKey() - last >= 2);
                assertEquals(0, (row.getKey() - rows.firstKey()) % 2);
                last = row.getKey();
                assertEquals(2 * width, row.getValue().size());
                for (int start : List.of(mid - 1 - width, mid + 2)) for (int i = 0; i < width; i++) {
                    var state = row.getValue().get(start + i);
                    assertNotNull(state);
                    if (modded) {
                        assertEquals(BENCH, state.id());
                        String end = i == 0 ? "left" : i == width - 1 ? "right" : "middle";
                        assertEquals(end, state.properties().get("horizontal_1"));
                        assertEquals(end, state.properties().get("horizontal_2"));
                        assertEquals("true", state.properties().get("back"));
                    } else {
                        assertTrue(state.id().startsWith("minecraft:") && state.id().endsWith("_stairs"));
                        assertEquals("bottom", state.properties().get("half"));
                    }
                    assertEquals(context.orientation().toWorldDirection(modded ? Direction.SOUTH : Direction.NORTH)
                            .getSerializedName(), state.properties().get("facing"));
                }
            }
            var lectern = blocks.entrySet().stream().filter(e -> e.getValue().owner().equals("component.chapel_lectern")).toList();
            assertEquals(1, lectern.size());
            assertEquals(context.orientation().toWorldDirection(Direction.SOUTH).getSerializedName(), lectern.getFirst().getValue().state().properties().get("facing"));
            var lit = blocks.entrySet().stream().filter(e -> e.getValue().owner().equals(CANDLES)
                    && e.getValue().state().id().equals("minecraft:candle")).toList();
            assertEquals(2, lit.size());
            for (var e : lit) {
                assertEquals("true", e.getValue().state().properties().get("lit"));
                assertEquals("4", e.getValue().state().properties().get("candles"));
                var p = e.getKey();
                assertEquals(CANDLES, blocks.get(new LocalPos(p.right(), p.y() - 1, p.forward())).owner());
                assertTrue(blocks.get(new LocalPos(p.right(), p.y() - 1, p.forward())).state().id().endsWith("_wall"));
            }
            var shelves = blocks.values().stream().filter(w -> w.owner().equals("component.chapel_books")).count();
            assertTrue(shelves == 0 || shelves == 4);
            var terminals = CellSet.builder();
            for (var band : assembly.ground().bayPlans()) for (var cell : band.terminals(room)) {
                terminals.add(new RectInt(cell.x(), cell.x() + 1, cell.z(), cell.z() + 1));
            }
            var free = CellSet.builder();
            for (var cell : room.cells()) if (clear(blocks, cell.x(), 1, cell.z()) && clear(blocks, cell.x(), 2, cell.z())) {
                free.add(new RectInt(cell.x(), cell.x() + 1, cell.z(), cell.z() + 1));
            }
            for (int z = bounds.z0(); z < bounds.z1(); z++) for (int x = mid - 1; x <= mid + 1; x++) {
                assertTrue(clear(blocks, x, 1, z) && clear(blocks, x, 2, z), "center aisle obstructed");
            }
            assertTrue(RoomTemplatePlanner.terminalsReachable(room, free.build(), terminals.build()));
            if (seed == 0 || seed == 2) draw(blocks, bounds, seed, modded);
        }
    }

    private static boolean clear(Map<LocalPos, WorldIntent> blocks, int x, int y, int z) {
        var w = blocks.get(new LocalPos(x, y, z));
        return w == null || w.state().equals(BlockSpec.AIR);
    }

    private static void draw(Map<LocalPos, WorldIntent> blocks, RectInt r, long seed, boolean modded) throws Exception {
        Map<LocalPos, BlockSpec> top = new HashMap<>(), length = new HashMap<>();
        int mid = r.x0() + r.width() / 2;
        int lecternX = blocks.entrySet().stream().filter(e -> e.getValue().owner().equals("component.chapel_lectern"))
                .findFirst().orElseThrow().getKey().right();
        for (var entry : blocks.entrySet()) {
            var p = entry.getKey();
            if (p.y() > 2) continue;
            if (p.y() == 1 || p.y() == 2 && entry.getValue().state().id().equals("minecraft:candle")) {
                var pos = new LocalPos(p.right() - mid, 1, p.forward() - r.z0());
                if (p.y() == 2) top.put(pos, entry.getValue().state()); else top.putIfAbsent(pos, entry.getValue().state());
            }
            if (Set.of(lecternX, mid).contains(p.right())) length.put(new LocalPos(p.forward() - r.z0(), p.y(),
                    p.right() == mid ? 0 : 1), entry.getValue().state());
        }
        String mode = modded ? "bench" : "vanilla";
        PlanPreviewRenderer.renderGrids(OUTPUT, "floor-" + mode + "-" + seed + ".png", "Chapel interior - seed " + seed,
                List.of(new GridSlice(true, 1, "Entrance at top / front at bottom")), List.of(new GridPanel(mode, top)),
                List.of("T lectern, # bookcase, * lit candles above stone, S / N row facing."));
        if (modded) PlanPreviewRenderer.renderGrids(OUTPUT, "along-" + seed + ".png", "Chapel longitudinal section - seed " + seed,
                List.of(new GridSlice(false, 0, "Center aisle"), new GridSlice(false, 1, "Lectern and pew line")),
                List.of(new GridPanel("Entrance left / front right", length)), List.of("Horizontal coordinate is distance from entrance."));
    }
}
