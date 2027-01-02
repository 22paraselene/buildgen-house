package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.*;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.config.ConfigLoader;
import com.buildgen.preview.PlanPreviewRenderer;
import com.buildgen.preview.PreviewPaths;
import com.buildgen.style.BlockCatalog;
import com.buildgen.style.StyleRegistry;
import com.buildgen.style.VanillaMaterialTags;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class LibraryGalleryTest {
    @Test
    void furnishedGalleryKeepsTwoWideLoopAndReachableBooks() throws Exception {
        verify(GenerationRuntime.defaults(), false);
    }

    @Test
    void moddedShelvesFaceTheirReadingAisle() throws Exception {
        String shelf = "mcwfurnitures:oak_bookshelf";
        BlockCatalog blocks = new BlockCatalog() {
            @Override public List<String> tagIds(String tag) {
                return tag.equals("mcwfurnitures:bookshelf") ? List.of(shelf) : VanillaMaterialTags.DEFAULT.tagIds(tag);
            }
            @Override public boolean available(String id) {
                return id.equals(shelf) || VanillaMaterialTags.DEFAULT.available(id);
            }
        };
        verify(new GenerationRuntime(blocks, ConfigLoader.loadBundledStateMappings(), ConfigLoader.loadBundledColors()), true);
    }

    @Test
    void lowerWingWallDoesNotDisplaceEitherStairOrItsGalleryAccess() {
        verifySeam(GenerationRuntime.defaults(), LightEmissionResolver.NONE);
    }

    @Test
    void missingStairKindIsSkippedOnlyWhenItCannotProduceAnAllowedFloor() {
        var style = StyleRegistry.find("plains").orElseThrow();
        var oneKind = "{\"stair_spiral\":{\"template\":\"stair_room_spiral\",\"chance\":100}}";
        var both = "{\"stair_spiral\":{\"template\":\"stair_room_spiral\",\"chance\":100},"
                + "\"stair_straight\":{\"template\":\"stair_room\",\"chance\":100}}";
        var fixed = stairFixture("[{\"floors\":2,\"weight\":100}]", oneKind);
        var either = stairFixture("[{\"floors\":1,\"weight\":1},{\"floors\":2,\"weight\":99}]", oneKind);
        long seed = java.util.stream.LongStream.range(0, 100)
                .filter(s -> GroundFloorPlanner.chooseStairKind(s) == StairKind.STRAIGHT
                        && RoomProgramPolicy.choose(s, either.toBlueprint(), either.rules().layout()).targetFloors() == 2)
                .findFirst().orElseThrow();
        var ctx = new GenerationContext(fixed.id(), fixed.category(), fixed.styleId(), seed,
                new GridPos(0, 64, 0), Direction.NORTH, style);
        var runtime = GenerationRuntime.defaults();
        try (var metrics = RoomPlanningMetrics.open()) {
            var house = HouseGenerator.assemble(ctx, LightEmissionResolver.NONE, runtime, fixed);
            assertEquals(2, house.plan().floors());
            assertEquals(StairKind.SPIRAL, house.ground().stair().orElseThrow().kind());
            assertEquals(1, metrics.snapshot().attempts());
        }
        try (var metrics = RoomPlanningMetrics.open()) {
            var house = HouseGenerator.assemble(ctx, LightEmissionResolver.NONE, runtime, either);
            assertEquals(1, house.plan().floors());
            assertTrue(house.ground().stair().isEmpty());
            assertFalse(house.plan().notes().isEmpty());
            assertEquals(1, metrics.snapshot().attempts());
        }
        try (var metrics = RoomPlanningMetrics.open()) {
            var noStair = stairFixture("[{\"floors\":2,\"weight\":100}]", "{}");
            var failure = assertThrows(PlanValidationException.class,
                    () -> HouseGenerator.assemble(ctx, LightEmissionResolver.NONE, runtime, noStair));
            assertEquals("floor_program", failure.stage());
            assertTrue(metrics.snapshot().exceptions() > 0);
        }
        try (var metrics = RoomPlanningMetrics.open()) {
            var twoKinds = stairFixture("[{\"floors\":2,\"weight\":100}]", both);
            var house = HouseGenerator.assemble(ctx, LightEmissionResolver.NONE, runtime, twoKinds);
            assertEquals(StairKind.STRAIGHT, house.ground().stair().orElseThrow().kind());
            assertEquals(1, metrics.snapshot().attempts());
        }
    }

    private static com.buildgen.config.BuildingConfig stairFixture(String floors, String specialRooms) {
        return ConfigLoader.parseBuilding("""
                {"id":"house","category":"residential","style":"plains","content":"house_content",
                 "roof":{"kind":"default"},"floors":%s,"specialRooms":%s,
                 "rooms":{"required":[{"id":"living","type":"LIVING","dimensions":[{"width":12,"depth":12}]}]},
                 "components":{"stair_rooms":{"count":1}}}
                """.formatted(floors, specialRooms));
    }

    static void verifySeam(GenerationRuntime runtime, LightEmissionResolver light) {
        var config = BuildingBlueprintRegistry.configFor("library");
        var style = StyleRegistry.find(config.styleId()).orElseThrow();
        for (long seed : List.of(0L, 1L, 8L)) for (Direction facing : Direction.Plane.HORIZONTAL) {
            var ctx = new GenerationContext(config.id(), config.category(), config.styleId(), seed,
                    new GridPos(0, 64, 0), facing, style);
            String sample = "seed=" + seed + " facing=" + facing;
            try (var metrics = RoomPlanningMetrics.open()) {
                var house = HouseGenerator.assemble(ctx, light, runtime);
                assertEquals(2, house.plan().floors(), sample);
                var requested = RoomProgramPolicy.choose(seed, config.toBlueprint(), config.rules().layout());
                var requestedWings = requested.optional().stream().filter(room -> room.configRoomId().equals("study_wing")).toList();
                var wings = house.ground().floor().rooms().stream().filter(room -> room.configRoomId().equals("study_wing")).toList();
                assertFalse(requestedWings.isEmpty(), sample);
                assertEquals(requestedWings.size(), wings.size(), sample);
                for (var wing : wings) assertTrue(house.doors().reachableRoomIds().contains(wing.id()), sample);
                assertEquals(1, metrics.snapshot().attempts(), sample);
                assertEquals(0, metrics.snapshot().exceptions(), sample);

                var blocks = BlockIntentCompiler.compile(house.plan(), ctx).stream()
                        .collect(Collectors.toMap(WorldIntent::pos, b -> b));
                assertEquals(2, house.ground().stairs().size(), sample);
                var flights = house.ground().flights(house.flight().orElseThrow());
                var upper = house.upper().orElseThrow();
                int y = upper.floorY() - house.ground().floor().floorY();
                var walkable = CellSet.builder();
                for (var c : upper.floorCells()) if (!clear(at(blocks, ctx, c.x(), y, c.z()))
                        && clear(at(blocks, ctx, c.x(), y + 1, c.z())) && clear(at(blocks, ctx, c.x(), y + 2, c.z()))) {
                    walkable.add(new RectInt(c.x(), c.x() + 1, c.z(), c.z() + 1));
                }
                var walk = walkable.build();
                var gallery = upper.rooms().roomById("upper_living").orElseThrow().cells().intersection(walk);
                assertFalse(gallery.isEmpty(), sample);
                for (int i = 0; i < flights.size(); i++) {
                    var flight = flights.get(i);
                    verifyStairGeometry(house.ground().stairs().get(i), flight, blocks, ctx);
                    var reached = RoomInteriorSupport.flood4(walk, flight.exitLanding().union(flight.exitApproach()));
                    for (var c : gallery) assertTrue(reached.contains(CellSet.columnKey(c.x(), c.z())), sample + " " + c);
                }
            }
        }
    }

    private static void verify(GenerationRuntime runtime, boolean modded) throws Exception {
        var config = BuildingBlueprintRegistry.configFor("library");
        var annexSides = new java.util.HashSet<com.buildgen.geom.Side>();
        var wingCounts = new java.util.HashSet<Long>();
        for (long seed : List.of(0L, 1L, 2L, 3L, 4L, 5L, 6L, 7L, 12L)) {
            var ctx = new GenerationContext(config.id(), config.category(), config.styleId(), seed,
                    new GridPos(0, 64, 0), seed == 7 ? Direction.EAST : Direction.NORTH,
                    StyleRegistry.find(config.styleId()).orElseThrow());
            var house = HouseGenerator.assemble(ctx, LightEmissionResolver.NONE, runtime);
            var upper = house.upper().orElseThrow();
            assertEquals(2, house.ground().stairs().size(), "both configured flights must be built");
            var wings = house.ground().floor().rooms().stream().filter(room -> room.configRoomId().equals("study_wing")).toList();
            wingCounts.add((long) wings.size());
            var hall = house.ground().floor().roomById("living").orElseThrow();
            var r = hall.bounds().orElseThrow();
            int dy = upper.floorY() - house.ground().floor().floorY();
            assertEquals(11, r.width());
            assertEquals(15, r.height());
            assertEquals(27, upper.openAirCells().size());
            var blocks = BlockIntentCompiler.compile(house.plan(), ctx).stream()
                    .collect(Collectors.toMap(WorldIntent::pos, b -> b));
            var stairFlights = house.ground().flights(house.flight().orElseThrow());
            for (int index = 0; index < stairFlights.size(); index++) {
                verifyStairGeometry(house.ground().stairs().get(index), stairFlights.get(index), blocks, ctx);
            }
            int sills = 0;
            for (int z = r.z0(); z < r.z1(); z++) for (int x : new int[]{r.x0()-2, r.x1()+1}) {
                var sill = at(blocks, ctx, x, dy+2, z);
                if (sill != null && "bottom".equals(sill.state().properties().get("type"))) {
                    var window = at(blocks, ctx, x < r.x0() ? x+1 : x-1, dy+3, z);
                    if (window != null && window.state().id().contains("glass")) {
                        assertFalse(sill.state().properties().containsKey("facing"));
                        sills++;
                    }
                }
            }
            assertTrue(sills > 0, "at least one high window keeps an exterior sill aligned under it");
            var joinSide = house.ground().stair().orElseThrow().entryDoorEdge().side();
            boolean firstOnSide = annexSides.add(joinSide);
            for (var reservation : house.ground().stairs()) {
            var stair = house.ground().stairRoomFor(reservation).projectionCube();
            assertTrue(joinSide != com.buildgen.geom.Side.SOUTH && !CellSet.of(stair).difference(CellSet.of(r)).isEmpty());
            var annexHeight = new java.util.HashSet<Integer>();
            for (var c : CellSet.of(stair)) {
                int high = java.util.stream.IntStream.range(dy * 2, dy * 2 + 9)
                        .filter(y -> {var w = at(blocks, ctx, c.x(), y, c.z()); return !clear(w) && w.owner().startsWith("roof.upper");})
                        .max().orElseThrow(() -> new AssertionError("uncovered stair " + c));
                if (!hall.projectionCube().contains(c.x(), c.z())) annexHeight.add(high);
            }
            assertTrue(annexHeight.size() > 1, "the stair annex must have a pitched roof");
            if (seed == 0) {
                var outside = reservation.entryDoorEdge().side().opposite();
                for (int x : new int[]{stair.x0(), stair.x1() - 1}) {
                    for (int z : new int[]{stair.z0(), stair.z1() - 1}) {
                        if ((outside.dx() < 0 && x != stair.x0()) || (outside.dx() > 0 && x != stair.x1() - 1)
                                || (outside.dz() < 0 && z != stair.z0()) || (outside.dz() > 0 && z != stair.z1() - 1)) continue;
                        int px = x + outside.dx(), pz = z + outside.dz();
                        for (int y = dy + 1; y < dy * 2; y++) {
                            assertFalse(clear(at(blocks, ctx, px, y, pz)), "the exposed pier has an unbroken shaft");
                            assertFalse(clear(at(blocks, ctx, x, y, z)), "the pier meets the stair wall face");
                        }
                        assertTrue(clear(at(blocks, ctx, px, dy * 2, pz)), "pier terminates below the eave");
                    }
                }
            }
            }
            var hole = upper.openAirCells();
            var halo = CellSet.of(hole.bounds().orElseThrow().expand(1));
            var protectedLoop = CellSet.of(new RectInt(r.x0()+1, r.x1()-1, r.z0(), r.z1())).difference(halo);
            for (var c : protectedLoop) {
                assertFalse(clear(at(blocks, ctx, c.x(), dy, c.z())), "missing gallery floor " + c);
                assertTrue(clear(at(blocks, ctx, c.x(), dy+1, c.z())) && clear(at(blocks, ctx, c.x(), dy+2, c.z())),
                        "blocked two-wide loop " + c);
            }
            for (var c : hole) assertTrue(clear(at(blocks, ctx, c.x(), dy, c.z())));
            for (var c : halo.difference(hole)) assertFalse(clear(at(blocks, ctx, c.x(), dy+1, c.z())));
            for (int level : List.of(0, dy)) for (int side : List.of(-1, 1)) {
                int x = side < 0 ? r.x0() : r.x1()-1;
                int first = r.z0() + (level == 0 ? 2 : 3), last = r.z1() - (level == 0 ? 2 : 3);
                int stocked = 0, eligible = 0;
                for (int z = first; z < last; z++) {
                    boolean solidBack = true;
                    boolean nearDoor = false;
                    for (int step = 1; step <= 2; step++) {
                        var back = at(blocks, ctx, x + side, level + step, z);
                        solidBack &= !clear(back) && !back.state().id().contains("glass");
                    }
                    for (int az = z - 1; az <= z + 1; az++) {
                        var back = at(blocks, ctx, x + side, level + 1, az);
                        nearDoor |= back != null && back.state().properties().containsKey("hinge");
                    }
                    if (solidBack && !nearDoor) eligible++;
                    var b = at(blocks, ctx, x, level+2, z);
                    if (b != null && b.owner().equals("component.library_bookwall")) {
                        stocked++;
                        assertTrue(clear(at(blocks, ctx, x-side, level+1, z)) && clear(at(blocks, ctx, x-side, level+2, z)));
                        if (modded) {
                            assertEquals("mcwfurnitures:oak_bookshelf", b.state().id());
                            var aisleDirection = ctx.orientation().toWorldDirection(side < 0 ? Direction.EAST : Direction.WEST);
                            assertEquals(aisleDirection, Direction.byName(b.state().properties().get("facing")).getClockWise(),
                                    "the MCW bookshelf model uses a quarter-turn relative to its facing property");
                        }
                    }
                }
                assertTrue(eligible > 0 && stocked * 3 >= eligible * 2,
                        "insufficient books at seed " + seed + " " + level + "/" + side + ": " + stocked + "/" + eligible);
            }
            assertTrue(blocks.values().stream().anyMatch(w -> w.owner().equals("component.library_reading_desk")));
            assertTrue(blocks.values().stream().anyMatch(w -> w.owner().equals("component.library_low_stacks")));
            var walkable = CellSet.builder();
            for (var c : upper.floorCells()) if (!clear(at(blocks, ctx, c.x(), dy, c.z()))
                    && clear(at(blocks, ctx, c.x(), dy + 1, c.z())) && clear(at(blocks, ctx, c.x(), dy + 2, c.z()))) {
                walkable.add(new RectInt(c.x(), c.x()+1, c.z(), c.z()+1));
            }
            for (var flight : house.ground().flights(house.flight().orElseThrow())) {
                var reached = RoomInteriorSupport.flood4(walkable.build(), flight.exitLanding().union(flight.exitApproach()));
                for (var c : protectedLoop) assertTrue(reached.contains(CellSet.columnKey(c.x(), c.z())), "stair access to loop " + c);
            }
            for (var wing : wings) {
                assertTrue(house.doors().reachableRoomIds().contains(wing.id()), "study wing is connected to the main hall");
                assertEquals("chapel_gallery", config.roomStructureFor(wing.configRoomId()).profile(),
                        "the low wing shares the chapel room structure");
                var face = hall.projectionCube();
                var attached = wing.projectionCube();
                assertTrue(attached.z0() > face.z0() && attached.z1() < face.z1(),
                        "the complete wing wall must be between the hall's corners");
                assertTrue(attached.x1() == face.x0() + 1 || attached.x0() == face.x1() - 1,
                        "one wall column is shared on the lateral face");
                var rim = CellSet.of(attached.expand(1)).difference(CellSet.of(attached))
                        .difference(CellSet.of(face));
                boolean relief = false;
                for (var c : rim) relief |= !clear(at(blocks, ctx, c.x(), 0, c.z()))
                        && !clear(at(blocks, ctx, c.x(), 3, c.z()));
                assertTrue(relief, "wing has an exterior plinth and relief");
                int exposedEnd = attached.x0() < face.x0() ? attached.x0() : attached.x1() - 1;
                if (seed == 0) {
                    int middleZ = attached.z0() + attached.height() / 2;
                    for (int side : new int[]{-1, 1}) {
                        var inward = ctx.orientation().toWorldDirection(side < 0 ? Direction.SOUTH : Direction.NORTH);
                        assertTrue(java.util.stream.IntStream.rangeClosed(dy + 1, dy * 2).anyMatch(y -> {
                            var edge = at(blocks, ctx, exposedEnd, y, middleZ + side);
                            return !clear(edge) && edge.owner().startsWith("roof.lower")
                                    && "bottom".equals(edge.state().properties().get("half"))
                                    && inward.getSerializedName().equals(edge.state().properties().get("facing"));
                        }), "each pitch of the seed-0 gable rim slopes up to its ridge");
                    }
                }
                for (var c : wing.cells()) assertTrue(java.util.stream.IntStream.rangeClosed(dy, dy*2)
                            .mapToObj(y -> at(blocks, ctx, c.x(), y, c.z()))
                            .anyMatch(w -> !clear(w) && w.owner().startsWith("roof.lower")), "uncovered study wing " + c);
            }
            int middle = r.x0() + r.width() / 2;
            for (int x = middle - 1; x <= middle + 1; x++) for (int z = r.z0(); z < r.z1(); z++) {
                assertFalse(clear(at(blocks, ctx, x, 0, z)), "missing main aisle floor");
                assertTrue(clear(at(blocks, ctx, x, 1, z)) && clear(at(blocks, ctx, x, 2, z)), "blocked main aisle");
            }
            assertTrue(blocks.values().stream().anyMatch(w -> w.owner().equals("door.entry")
                    && w.state().properties().containsKey("hinge")), "usable doorway");
            int doorway = 0;
            for (int x = r.x0(); x < r.x1(); x++) {
                var leaf = at(blocks, ctx, x, 1, r.z0() - 1);
                if (leaf != null && leaf.owner().equals("door.entry") && leaf.state().properties().containsKey("hinge")) {
                    doorway++;
                    for (int y : List.of(1, 2)) assertTrue(clear(at(blocks, ctx, x, y, r.z0() - 2)), "stone arch obstructs door leaf");
                }
            }
            assertTrue(doorway > 0);
            var entryLeaves = blocks.values().stream().filter(w -> w.owner().equals("door.entry")
                    && w.state().id().endsWith("_door")).toList();
            var lowWindows = blocks.values().stream().filter(w -> w.owner().equals("wall")
                    && w.state().id().contains("glass") && w.pos().y() >= 65 && w.pos().y() < 74).toList();
            assertFalse(lowWindows.isEmpty());
            for (var window : lowWindows) for (var leaf : entryLeaves) {
                if (window.pos().z() == leaf.pos().z()) {
                    assertTrue(Math.abs(window.pos().x() - leaf.pos().x()) >= 3,
                            "the entrance has two full wall columns before the adjacent low window");
                }
            }
            if (!modded) {
                var other = new GenerationContext("church", "religious", config.styleId(), seed, ctx.origin(),
                        ctx.orientation().facing(), ctx.style());
                var chapel = BlockIntentCompiler.compile(HouseGenerator.generate(other), other);
                assertTrue(volume(blocks.values()) < volume(chapel), "the furnished library envelope stays smaller than the chapel");
            }
            if (!modded) System.out.printf("seed=%d wings=%d stairs=%d%n", seed, wings.size(), house.ground().stairs().size());
            if (firstOnSide && !modded) draw(house, blocks, ctx, r, dy, seed);
        }
        assertTrue(annexSides.size() > 1, "different seeds must change the actual annex distribution");
        assertTrue(wingCounts.size() > 1 && wingCounts.stream().anyMatch(count -> count > 0), "seed changes the number of built side rooms");
    }

    private static WorldIntent at(Map<GridPos, WorldIntent> blocks, GenerationContext ctx, int x, int y, int z) {
        return blocks.get(ctx.orientation().toWorld(ctx.origin(), new LocalPos(x, y, z + HouseBlockPlanner.FORWARD_OFFSET)));
    }

    private static boolean clear(WorldIntent b) { return b == null || b.state().equals(BlockSpec.AIR); }

    private static void verifyStairGeometry(StairReservation reservation, StairFlight flight,
            Map<GridPos, WorldIntent> blocks, GenerationContext ctx) {
        var join = reservation.entryDoorEdge().side();
        verifyStripEdge(reservation.entryDoorEdge(), flight.treads().getFirst(), join, flight.entryLanding());
        verifyStripEdge(reservation.upperDoorEdge(), flight.treads().getLast(), join, flight.exitLanding());
        var well = StairFlightPlanner.spiralWell(reservation.cells());
        int topY = flight.upperY() - ctx.origin().y();
        var center = new LocalPos(well.x0() + 1, 0, well.z0() + 1);
        for (var cell : StairFlightPlanner.ringOf(well)) {
            for (int y = topY; y <= topY + 2; y++) {
                int absoluteY = y + ctx.origin().y();
                var actual = at(blocks, ctx, cell.x(), y, cell.z());
                if (cell.x() == center.right() && cell.z() == center.forward()) {
                    assertFalse(clear(actual), "the central newel remains supported at " + cell);
                    continue;
                }
                var tread = flight.treads().stream().filter(t -> t.blockY() == absoluteY
                        && t.footprint().contains(cell.x(), cell.z())).findFirst();
                if (tread.isPresent()) {
                    assertNotNull(actual, "missing actual tread at " + cell);
                    assertTrue(actual.state().id().endsWith("_slab"), "spiral tread is a half slab");
                    assertEquals(tread.get().half().name().toLowerCase(java.util.Locale.ROOT),
                            actual.state().properties().get("type"));
                } else {
                    assertTrue(clear(actual), "no extra ceiling fill or pier may block the well at " + cell + " y=" + y);
                }
            }
        }
    }

    private static void verifyStripEdge(com.buildgen.geom.BoundaryEdge edge, StairTread tread,
            com.buildgen.geom.Side join, CellSet landing) {
        assertTrue(landing.contains(edge.x(), edge.z()), "entry/exit must be on the open landing strip");
        if (join.dx() == 0) assertEquals(tread.footprint().x0(), edge.x(), "strip column matches actual tread");
        else assertEquals(tread.footprint().z0(), edge.z(), "strip column matches actual tread");
    }

    private static long volume(java.util.Collection<WorldIntent> blocks) {
        var statsX = new java.util.IntSummaryStatistics();
        var statsY = new java.util.IntSummaryStatistics();
        var statsZ = new java.util.IntSummaryStatistics();
        for (var b : blocks) if (!clear(b) && b.pos().y() >= 64) {
            statsX.accept(b.pos().x());
            statsY.accept(b.pos().y());
            statsZ.accept(b.pos().z());
        }
        return (long)(statsX.getMax()-statsX.getMin()+1) * (statsY.getMax()-statsY.getMin()+1)
                * (statsZ.getMax()-statsZ.getMin()+1);
    }

    private static void draw(HouseGenerator.HouseAssembly house, Map<GridPos, WorldIntent> blocks,
            GenerationContext ctx, RectInt r, int upper, long seed) throws Exception {
        Path path = PreviewPaths.resolve("stone-library-v189", "seed-" + seed);
        PlanPreviewRenderer.render(house.plan(), ctx, path);
        var plans = new HashMap<LocalPos, BlockSpec>();
        for (int x=r.x0()-2; x<r.x1()+2; x++) for (int z=r.z0()-2; z<r.z1()+9; z++) {
            for (int y : List.of(1, upper+1)) {
                WorldIntent b = at(blocks, ctx, x, y, z);
                if (clear(b)) b = at(blocks, ctx, x, y-1, z);
                if (!clear(b)) plans.put(new LocalPos(x, y, z), b.state());
            }
        }
        PlanPreviewRenderer.renderGrids(path, "reading-floors.png", "Stone library: two furnished floors",
                List.of(new PlanPreviewRenderer.GridSlice(true, 1, "Ground floor"),
                        new PlanPreviewRenderer.GridSlice(true, upper+1, "Gallery")),
                List.of(new PlanPreviewRenderer.GridPanel("Seed " + seed, plans)), List.of("# bookshelf; T lectern"));
        var section = new HashMap<LocalPos, BlockSpec>();
        int cut = r.z0() + r.height()/2;
        for (int x=r.x0()-2; x<r.x1()+2; x++) for (int y=0; y<=2*upper+8; y++) {
            var block = at(blocks, ctx, x, y, cut);
            if (!clear(block)) section.put(new LocalPos(x, y, 0), block.state());
        }
        PlanPreviewRenderer.renderGrids(path, "bookwall-section.png", "Stone library: transverse section",
                List.of(new PlanPreviewRenderer.GridSlice(false, 0, "Bookwalls, walking strips and atrium")),
                List.of(new PlanPreviewRenderer.GridPanel("Seed " + seed, section)), List.of("# bookshelf; walls drawn from final blocks"));
        var front = new HashMap<LocalPos, BlockSpec>();
        var side = new HashMap<LocalPos, BlockSpec>();
        for (int y = 0; y <= 2 * upper + 7; y++) for (int depth = 0; depth <= 1; depth++) {
            for (int x = r.x0() - 2; x <= r.x1() + 1; x++) {
                var block = at(blocks, ctx, x, y, r.z0() - 2 + depth);
                if (!clear(block)) front.put(new LocalPos(x, y, depth), block.state());
            }
            for (int z = r.z0() - 2; z <= r.z1() + 1; z++) {
                var block = at(blocks, ctx, r.x0() - 2 + depth, y, z);
                if (!clear(block)) side.put(new LocalPos(z, y, depth), block.state());
            }
        }
        PlanPreviewRenderer.renderGrids(path, "facade-slices.png", "Stone library: facade depth slices",
                List.of(new PlanPreviewRenderer.GridSlice(false, 0, "Outer relief: plinth, piers, sills"),
                        new PlanPreviewRenderer.GridSlice(false, 1, "Standing wall: openings and gables")),
                List.of(new PlanPreviewRenderer.GridPanel("Front / X", front),
                        new PlanPreviewRenderer.GridPanel("West / Z (entry left)", side)),
                List.of("One cell = one block. Empty cells in the relief layer are intentional recesses."));
    }
}
