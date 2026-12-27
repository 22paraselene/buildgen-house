package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.ConfigLoader;
import com.buildgen.config.BuildingConfig;
import com.buildgen.csg.CsgBuilding;
import com.buildgen.geom.CellSet;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.StylePackRegistry;
import com.buildgen.style.StyleRegistry;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class ChapelTest {
    private static final String ID = "church";
    private record Built(HouseGenerator.HouseAssembly house, Map<GridPos, WorldIntent> blocks, GenerationContext context,
            MaterialPalette palette) {
        WorldIntent at(int x, int y, int z) {
            return blocks.get(context.orientation().toWorld(context.origin(), new LocalPos(x, y, z + HouseBlockPlanner.FORWARD_OFFSET)));
        }
    }

    @Test
    void registeredChapelCompilesThroughDifferentTowerAndEntranceRealizations() throws Exception {
        var kinds = new HashSet<TowerPlan.Kind>();
        var counts = new HashSet<Integer>();
        var review = new ArrayList<>(List.of("seed\tkind\thost\tx0\tz0\tx1\tz1\tbaseY\ttopY"));
        var blocks = new ArrayList<>(List.of("seed\tx\ty\tz\towner\tid\tfacing\thalf\ttype\tattachment"));
        var exported = new HashSet<TowerPlan.Kind>();
        for (int seed = 0; seed < 16; seed++) {
            Built built = build(seed, Direction.NORTH, null);
            verify(built);
            var ground = built.house().ground();
            counts.add((int) ground.towers().sites().stream().filter(s -> s.kind() == TowerPlan.Kind.FLANK).count());
            TowerPlan.Kind main = ground.towers().sites().stream().filter(s -> s.kind() != TowerPlan.Kind.FLANK)
                    .findFirst().orElseThrow().kind();
            kinds.add(main);
            int i = 0;
            for (var site : ground.towers().sites()) {
                var writes = towerBlocks(built, site.kind(), i++);
                var r = site.frame();
                int min = writes.stream().mapToInt(b -> b.pos().y() - 64).min().orElseThrow();
                int max = writes.stream().mapToInt(b -> b.pos().y() - 64).max().orElseThrow();
                review.add(seed + "\t" + site.kind() + "\t" + site.host() + "\t" + r.x0() + "\t" + r.z0()
                        + "\t" + r.x1() + "\t" + r.z1() + "\t" + min + "\t" + max);
            }
            if (exported.add(main)) {
                for (var b : BlockIntentCompiler.compile(built.house().plan(), built.context())) {
                    if (b.state().equals(BlockSpec.AIR)) continue;
                    var p = b.pos(); var a = b.state().properties();
                    blocks.add(seed + "\t" + p.x() + "\t" + (p.y() - 64) + "\t" + p.z() + "\t" + b.owner()
                            + "\t" + b.state().id() + "\t" + a.getOrDefault("facing", "") + "\t" + a.getOrDefault("half", "")
                            + "\t" + a.getOrDefault("type", "") + "\t" + a.getOrDefault("attachment", ""));
                }
            }
        }
        var dir = Path.of("build", "tmp");
        Files.createDirectories(dir);
        Files.write(dir.resolve("chapel-review.tsv"), review, StandardCharsets.UTF_8);
        Files.write(dir.resolve("chapel-blocks.tsv"), blocks, StandardCharsets.UTF_8);
        assertEquals(Set.of(TowerPlan.Kind.ROOF, TowerPlan.Kind.WALL), kinds);
        assertTrue(counts.containsAll(Set.of(0, 1, 2)), counts.toString());
    }

    @Test
    void facadeAndTowerRotateAndReferenceFailuresAreNotSilentlyIgnored() throws Exception {
        Built original = build(12, Direction.NORTH, null);
        for (Direction facing : List.of(Direction.EAST, Direction.WEST, Direction.SOUTH)) {
            Built rotated = build(12, facing, null);
            verify(rotated);
            assertEquals(original.house().ground().towers(), rotated.house().ground().towers());
        }
        try (var f = ChapelTest.class.getResourceAsStream("/buildgen/configs/building/religious/church.json")) {
            assertNotNull(f);
            var raw = JsonParser.parseString(new String(f.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
            var t = raw.getAsJsonObject("rules").getAsJsonObject("layout").getAsJsonObject("vertical");
            t.addProperty("wall", "chimney");
            t.addProperty("roof", "chimney");
            var bad = ConfigLoader.parseBuilding(raw.toString());
            assertThrows(PlanValidationException.class, () -> build(12, Direction.NORTH, bad));
        }
    }

    @Test
    void roofTowerRejectsNonRoofAtItsFootAndRoofAboveTheSurface() {
        Built built = build(1, Direction.NORTH, null);
        var assembly = built.house();
        var ground = assembly.ground();
        var site = ground.towers().sites().stream().filter(s -> s.kind() == TowerPlan.Kind.ROOF)
                .findFirst().orElseThrow();
        var config = BuildingBlueprintRegistry.configFor(ID);
        var runtime = GenerationRuntime.defaults();
        var palette = MaterialResolver.resolveStyle(built.context().style(), runtime.blocks(), ground.rootSeed(),
                config.materialRoles());
        int floorY = ground.floor().floorY();
        int storey = ground.program().storeyHeight();
        var roof = roofBeforeAttachment(assembly);
        var surfaces = RoofSurfaceIndex.of(roof);
        var context = new ComponentContext(ground, assembly.groundShell(), assembly.doors(),
                Optional.empty(), Optional.empty(), Optional.empty(), palette, built.context().orientation(),
                ground.rootSeed(), floorY, storey, -1, floorY + storey, Optional.empty(), roof, surfaces,
                config, StylePackRegistry.find(config.styleId()).orElseThrow());
        var frame = site.frame();
        int x = frame.x0() + 1, z = frame.z0() + 1;
        int surface = surfaces.surfaceY(x, z).orElseThrow();
        var component = new VerticalAttachmentComponent();
        var setting = new ComponentSetting(component.id());
        var footConflict = new BlockIntent(context.toLocal(x, surface, z), palette.wall(), "wall", 10);
        int datum = java.util.stream.IntStream.range(frame.x0(), frame.x1()).flatMap(px ->
                java.util.stream.IntStream.range(frame.z0(), frame.z1()).map(pz -> surfaces.surfaceY(px, pz).orElseThrow()))
                .max().orElseThrow();
        var shaftConflict = new BlockIntent(context.toLocal(x, datum + 2, z), palette.wall(), "roof", 10);
        for (var conflict : List.of(footConflict, shaftConflict)) {
            var intents = new ArrayList<>(List.of(conflict));
            var failure = assertThrows(PlanValidationException.class, () -> component.attach(context, setting, intents), () -> intents.stream().filter(w -> w.pos().right() == x && w.pos().forward() == z + HouseBlockPlanner.FORWARD_OFFSET).toList().toString());
            assertTrue(failure.getMessage().contains("tower conflicts with " + conflict.owner()));
        }
    }

    @Test
    void vestibuleKeepsBothPlannedLeavesButNotTheResidentialCanopy() throws Exception {
        try (var f = ChapelTest.class.getResourceAsStream("/buildgen/configs/building/religious/church.json")) {
            assertNotNull(f);
            var raw = JsonParser.parseString(new String(f.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
            var layout = raw.getAsJsonObject("rules").getAsJsonObject("layout");
            layout.addProperty("openHalls", false);
            layout.remove("compositionArcades");
            raw.getAsJsonObject("doors").getAsJsonArray("entry").get(0).getAsJsonObject()
                    .addProperty("profile", "entry_door_double");
            // A second leaf needs a free jamb before the corner post on either side.
            for (var room : raw.getAsJsonObject("rooms").getAsJsonArray("required")) {
                if (room.getAsJsonObject().get("type").getAsString().equals("ENTRY_HALL")) {
                    room.getAsJsonObject().getAsJsonArray("dimensions").get(0).getAsJsonObject().addProperty("width", 5);
                }
            }
            raw.getAsJsonObject("roof").getAsJsonObject("profiles").getAsJsonObject("vestibule_pitch")
                    .addProperty("stretch", 2);
            var built = build(12, Direction.NORTH, ConfigLoader.parseBuilding(raw.toString()));
            var vestibule = built.house().ground().floor().rooms().stream()
                    .filter(r -> r.spec().type() == RoomType.ENTRY_HALL).findFirst().orElseThrow();
            var interior = built.house().doors().doors().stream().filter(d -> !d.exterior()
                    && (d.roomA().equals(vestibule.id()) || d.roomB().equals(vestibule.id()))).findFirst().orElseThrow();
            assertEquals("lower", built.at(interior.wallCell().x(), 1, interior.wallCell().z()).state().properties().get("half"));
            assertEquals("upper", built.at(interior.wallCell().x(), 2, interior.wallCell().z()).state().properties().get("half"));
            var entry = built.blocks().values().stream().filter(b -> b.owner().equals("door.entry")).toList();
            assertEquals(2, entry.stream().filter(b -> "lower".equals(b.state().properties().get("half"))).count());
            assertEquals(2, entry.stream().filter(b -> "upper".equals(b.state().properties().get("half"))).count());
            assertTrue(entry.stream().allMatch(b -> b.pos().y() <= built.context().origin().y() + 2));
        }
    }

    private static void verify(Built b) {
        var rooms = b.house().ground().floor();
        var entry = rooms.rooms().stream().filter(r -> r.spec().type() == RoomType.ENTRY_HALL).findFirst().orElseThrow();
        var main = rooms.rooms().stream().filter(r -> r.spec().type() == RoomType.LIVING).findFirst().orElseThrow();
        var doors = b.house().doors();
        assertEquals(rooms.rooms().size(), doors.reachableRoomIds().size());
        var ext = doors.hallOpenings().stream().filter(HallOpening::entry).findFirst().orElseThrow();
        assertEquals(entry.id(), ext.roomA());
        var inside = doors.arcadeConnections().stream().filter(d -> d.host().equals(main.id()) && d.room().equals(entry.id()))
                .findFirst().orElseThrow();
        assertEquals(entry.bounds().orElseThrow().width(), ext.columns().size());
        assertEquals(ext.columns().size(), inside.columns().size());
        assertTrue(doors.doors().isEmpty());
        for (var cell : ext.columns()) {
            assertNotNull(b.at(cell.x(), 0, cell.z()));
            for (int y : List.of(1, 2, 3, 4)) {
                var block = b.at(cell.x(), y, cell.z());
                assertTrue(block == null || block.state().equals(BlockSpec.AIR));
            }
            assertNotNull(b.at(cell.x(), 5, cell.z()));
        }
        for (var cell : inside.columns()) {
            assertNotNull(b.at(cell.x(), 0, cell.z()));
            for (int y : List.of(1, 2, 3)) {
                var block = b.at(cell.x(), y, cell.z());
                assertTrue(block == null || block.state().equals(BlockSpec.AIR));
            }
            assertNotNull(b.at(cell.x(), 5, cell.z()));
        }
        // Interior automatic arcade gates at hall splices: the clear passage and
        // both approach columns (one cell each side) must be open after roof arch
        // ribs and hanging lantern brackets were generated; wall shoulder stairs stay.
        for (BayPlan bay : b.house().ground().bayPlans()) {
            if (!bay.compositionArcade()) continue;
            int limit = bay.layout().openHeight();
            for (var wall : bay.walls()) {
                boolean spans = !wall.spans().isEmpty();
                int normal = wall.inward();
                int cross = wall.outerCross();
                for (int along = wall.start() + 1; along < wall.end(); along++) {
                    if (!bay.passage(wall, along)) continue;
                    BayPlan.Span span = wall.spanAt(along);
                    int openHeight = spans && span != null
                            ? Math.max(1, Math.min(limit - 1, span.width() + 1)) : limit;
                    int x = bay.x(cross, along), z = bay.z(cross, along);
                    int hx = bay.x(cross + normal, along), hz = bay.z(cross + normal, along);
                    int ax = bay.x(cross - normal, along), az = bay.z(cross - normal, along);
                    for (int y = 1; y <= openHeight; y++) {
                        for (int[] column : new int[][]{{x, z}, {hx, hz}, {ax, az}}) {
                            WorldIntent at = b.at(column[0], y, column[1]);
                            assertTrue(at == null || at.state().equals(BlockSpec.AIR),
                                    "arcade gate " + bay.host() + "-" + wall.sideRoom()
                                            + " doorway and approaches stay open at "
                                            + column[0] + "," + y + "," + column[1]
                                            + (at == null ? "" : " owner=" + at.owner()));
                        }
                    }
                    for (int[] column : new int[][]{{hx, hz}, {ax, az}}) {
                        WorldIntent at = b.at(column[0], openHeight + 1, column[1]);
                        assertTrue(at == null || at.state().equals(BlockSpec.AIR),
                                "arcade gate " + bay.host() + "-" + wall.sideRoom()
                                        + " shoulder approach is truncated at "
                                        + column[0] + "," + (openHeight + 1) + "," + column[1]
                                        + (at == null ? "" : " owner=" + at.owner()));
                    }
                }
            }
        }
        for (var p : entry.cells()) assertNotNull(b.at(p.x(), 0, p.z()));
        assertTrue(entry.bounds().orElseThrow().z0() >= 0);
        var sites = b.house().ground().towers().sites();
        var flankSites = sites.stream().filter(s -> s.kind() == TowerPlan.Kind.FLANK).toList();
        var front = main.projectionCube();
        for (var flank : flankSites) {
            assertEquals(main.configRoomId(), flank.host());
            assertEquals(front.z0(), flank.frame().z1());
        }
        if (flankSites.size() == 2) {
            var left = flankSites.getFirst().frame(); var right = flankSites.getLast().frame();
            int axis = entry.projectionCube().x0() + entry.projectionCube().x1();
            assertEquals(axis - left.x0(), right.x1());
            assertEquals(axis - left.x1(), right.x0());
        }
        int mainTop = Integer.MIN_VALUE;
        Set<Integer> flankTops = new HashSet<>();
        int i = 0;
        for (var s : sites) {
            var blocks = towerBlocks(b, s.kind(), i++);
            assertFalse(blocks.isEmpty());
            int top = blocks.stream().mapToInt(w -> w.pos().y()).max().orElseThrow();
            verifyCrown(b, s, blocks, top);
            if (s.kind() == TowerPlan.Kind.FLANK) flankTops.add(top); else mainTop = top;
            var bells = blocks.stream().filter(w -> w.state().properties().containsKey("attachment")).toList();
            if (s.kind() != TowerPlan.Kind.FLANK) {
                assertEquals(1, bells.size());
                var bell = bells.getFirst();
                assertEquals("ceiling", bell.state().properties().get("attachment"));
                int bellY = bell.pos().y() - b.context().origin().y();
                int cx = s.frame().x0() + 1, cz = s.frame().z0() + 1;
                assertEquals(bell, b.at(cx, bellY, cz));
                assertEquals("y", b.at(cx, bellY + 1, cz).state().properties().get("axis"));
            }
            var ladders = blocks.stream().filter(w -> w.state().id().endsWith(":ladder")).toList();
            if (s.kind() == TowerPlan.Kind.WALL) {
                assertFalse(ladders.isEmpty());
                var ordered = ladders.stream().sorted(java.util.Comparator.comparingInt(w -> w.pos().y())).toList();
                for (int r = 0; r < ordered.size(); r++) {
                    var ladder = ordered.get(r);
                    Direction facing = Direction.byName(ladder.state().properties().get("facing"));
                    assertEquals(b.context().orientation().toWorldDirection(Orientation.directionOf(s.outside()).getOpposite()), facing);
                    var pos = ladder.pos();
                    assertEquals(b.context().origin().y() + 1 + r, pos.y());
                    var support = b.blocks().get(new GridPos(pos.x() - facing.getStepX(), pos.y(), pos.z() - facing.getStepZ()));
                    assertNotNull(support);
                    assertFalse(support.state().equals(BlockSpec.AIR));
                }
            } else assertTrue(ladders.isEmpty());
            if (s.kind() == TowerPlan.Kind.WALL) {
                for (int depth = 1; depth <= 3; depth++) {
                    var p = s.entranceCell(depth);
                    assertNotNull(b.at(p.x0(), 0, p.z0()), "continuous threshold floor");
                    for (int y = 1; y <= 2; y++) {
                        var open = b.at(p.x0(), y, p.z0());
                        assertTrue(open == null || open.state().equals(BlockSpec.AIR), "clear path from room to ladder");
                        if (depth <= 2) assertNotNull(open, "the doorway explicitly clears existing wall blocks");
                    }
                }
            }
            if (s.kind() == TowerPlan.Kind.FLANK) {
                var slab = b.at(s.frame().x0() + 1, 0, s.frame().z0() + 1);
                assertEquals(b.palette().require(MaterialSlot.of("CHIMNEY_SLAB")).id(), slab.state().id());
                assertEquals("bottom", slab.state().properties().get("type"));
                var frame = s.frame();
                for (int x = frame.x0(); x < frame.x1(); x++) for (int z = frame.z0(); z < frame.z1(); z++) {
                    if (x == frame.x0() + 1 && z == frame.z0() + 1) continue;
                    for (int y : List.of(1, 2, top - b.context().origin().y() - 5)) {
                        var wall = b.at(x, y, z);
                        assertNotNull(wall);
                        assertFalse(wall.state().equals(BlockSpec.AIR));
                    }
                }
            }
            if (s.kind() == TowerPlan.Kind.WALL) {
                var slab = b.at(s.frame().x0() + 1, 0, s.frame().z0() + 1);
                assertEquals(b.palette().require(MaterialSlot.of("CHIMNEY_SLAB")).id(), slab.state().id());
                assertEquals("bottom", slab.state().properties().get("type"));
            }
            if (s.kind() == TowerPlan.Kind.ROOF) {
                verifyRoofFoot(b, s, blocks, bells.getFirst(), top);
            }
        }
        assertTrue(flankTops.size() <= 1);
        if (!flankTops.isEmpty()) assertTrue(mainTop > flankTops.iterator().next());
    }

    private static RoofPlan roofBeforeAttachment(HouseGenerator.HouseAssembly house) {
        var config = BuildingBlueprintRegistry.configFor(ID);
        var ground = house.ground();
        var floor = ground.floor();
        var levels = StoreyLevels.singleStorey(floor.floorY(), ground.program().storeyHeight());
        var optionalComposed = config.rules().layout().compositionGroups().stream()
                .flatMap(group -> group.choices().stream()).flatMap(choice -> choice.members().stream())
                .collect(Collectors.toSet());
        return RoofCatalog.generate(config.roof(), new RoofCatalog.RoofRequest(floor.rooms(),
                CsgBuilding.of(floor).solidXZ(), CellSet.of(), levels.wallTopY(), ground.rootSeed(), null,
                house.groundShell().wallCells(), config.roof().gableWindows(), ground.bays(),
                ground.compositionHosts(), optionalComposed, ground.aisles()));
    }

    private static void verifyRoofFoot(Built b, TowerPlan.Site site, List<WorldIntent> blocks, WorldIntent bell, int top) {
        var surfaces = RoofSurfaceIndex.of(roofBeforeAttachment(b.house()));
        var frame = site.frame();
        int floor = b.house().ground().floor().floorY();
        int datum = Integer.MIN_VALUE;
        String owner = bell.owner();
        var contact = new HashSet<LocalPos>();
        for (int x = frame.x0(); x < frame.x1(); x++) for (int z = frame.z0(); z < frame.z1(); z++) {
            int surface = surfaces.surfaceY(x, z).orElseThrow() - floor;
            datum = Math.max(datum, surface);
            contact.add(new LocalPos(x, surface, z + HouseBlockPlanner.FORWARD_OFFSET));
            var foot = b.at(x, surface, z);
            assertNotNull(foot);
            assertEquals(owner, foot.owner());
            assertFalse(foot.state().equals(BlockSpec.AIR));
            int dx = x - frame.x0() - 1, dz = z - frame.z0() - 1;
            if (dx == 0 && dz == 0) {
                assertEquals(b.palette().require(MaterialSlot.of("CHIMNEY_SLAB")).id(), foot.state().id());
                assertEquals("bottom", foot.state().properties().get("type"));
            } else if (dx == 0 || dz == 0) {
                assertEquals("bottom", foot.state().properties().get("half"));
                assertEquals(b.context().orientation().toWorldDirection(Direction.fromDelta(-dx, 0, -dz)),
                        Direction.byName(foot.state().properties().get("facing")));
            }
            int lowest = blocks.stream().filter(w -> w.pos().x() == foot.pos().x() && w.pos().z() == foot.pos().z())
                    .mapToInt(w -> w.pos().y()).min().orElseThrow();
            assertEquals(foot.pos().y(), lowest);
        }
        for (int x = frame.x0(); x < frame.x1(); x++) for (int z = frame.z0(); z < frame.z1(); z++) {
            var platform = b.at(x, datum + 1, z);
            boolean corner = x != frame.x0() + 1 && z != frame.z0() + 1;
            assertEquals(corner, platform != null && platform.owner().equals(owner));
        }
        assertEquals(b.context().origin().y() + datum + 2, bell.pos().y());
        assertEquals(b.context().origin().y() + datum + 7, top);
        for (var roof : b.house().plan().localIntents()) {
            if (!roof.owner().equals("roof")) continue;
            var p = roof.pos();
            if (!frame.contains(p.right(), p.forward() - HouseBlockPlanner.FORWARD_OFFSET)) continue;
            var finalBlock = b.blocks().get(b.context().orientation().toWorld(b.context().origin(), p));
            assertEquals(contact.contains(p) ? owner : roof.owner(), finalBlock.owner());
        }
    }

    private static void verifyCrown(Built b, TowerPlan.Site site, List<WorldIntent> blocks, int top) {
        var frame = site.frame();
        int x = frame.x0() + 1, z = frame.z0() + 1;
        int y = top - b.context().origin().y();
        var crown = b.at(x, y, z);
        assertEquals(b.palette().require(MaterialSlot.of("CHAPEL_PIN")).id(), crown.state().id());
        assertEquals(1, blocks.stream().filter(w -> w.pos().y() == top).count());
        assertEquals(b.palette().require(MaterialSlot.of("CHAPEL_CREST")).id(), b.at(x, y - 1, z).state().id());
        assertEquals(b.palette().require(MaterialSlot.of("CHAPEL_SLATE")).id(), b.at(x, y - 2, z).state().id());
        for (var side : List.of(Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST)) {
            var slope = b.at(x + side.getStepX(), y - 3, z + side.getStepZ());
            assertEquals(crown.owner(), slope.owner());
            assertEquals("bottom", slope.state().properties().get("half"));
            assertEquals(b.context().orientation().toWorldDirection(side.getOpposite()),
                    Direction.byName(slope.state().properties().get("facing")));
            var eave = b.at(x + side.getStepX() * 2, y - 4, z + side.getStepZ() * 2);
            assertEquals(crown.owner(), eave.owner());
            assertEquals("bottom", eave.state().properties().get("half"));
            assertEquals(b.context().orientation().toWorldDirection(side.getOpposite()),
                    Direction.byName(eave.state().properties().get("facing")));
        }
        for (int dx : List.of(-1, 1)) for (int dz : List.of(-1, 1)) {
            assertEquals(b.palette().require(MaterialSlot.of("CHAPEL_SLATE")).id(),
                    b.at(x + dx, y - 4, z + dz).state().id());
        }
        if (site.kind() == TowerPlan.Kind.ROOF) {
            assertEquals(b.palette().require(MaterialSlot.of("CHAPEL_CHAIN")).id(), b.at(x, y - 4, z).state().id());
        }
    }

    private static List<WorldIntent> towerBlocks(Built b, TowerPlan.Kind kind, int n) {
        String owner = "component.vertical_attachment." + kind.name().toLowerCase(java.util.Locale.ROOT) + "." + n;
        return b.blocks().values().stream().filter(w -> w.owner().equals(owner)).toList();
    }

    private static Built build(long seed, Direction facing, BuildingConfig override) {
        var c = override == null ? BuildingBlueprintRegistry.configFor(ID) : override;
        var ctx = new GenerationContext(c.id(), c.category(), c.styleId(), seed, new GridPos(0, 64, 0), facing,
                StyleRegistry.find(c.styleId()).orElseThrow());
        var h = override == null ? HouseGenerator.assemble(ctx)
                : HouseGenerator.assemble(ctx, LightEmissionResolver.NONE, GenerationRuntime.defaults(), c);
        var palette = MaterialResolver.resolveStyle(ctx.style(), GenerationRuntime.defaults().blocks(), seed, c.materialRoles());
        return new Built(h, BlockIntentCompiler.compile(h.plan(), ctx).stream()
                .collect(Collectors.toMap(WorldIntent::pos, w -> w)), ctx, palette);
    }
}
