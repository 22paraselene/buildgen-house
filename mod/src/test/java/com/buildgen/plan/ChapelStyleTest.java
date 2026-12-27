package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.ConfigLoader;
import com.buildgen.style.BlockCatalog;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.StyleRegistry;
import com.buildgen.style.VanillaMaterialTags;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class ChapelStyleTest {
    private static final Set<Integer> PREVIEW = Set.of(0, 1, 7, 12, 15);
    private static final GenerationRuntime VANILLA = new GenerationRuntime(VanillaMaterialTags.DEFAULT,
            ConfigLoader.loadBundledStateMappings(), ConfigLoader.loadBundledColors());
    private static final GenerationRuntime ROOF_MOD = new GenerationRuntime(new BlockCatalog() {
        @Override public boolean available(String id) { return id.startsWith("mcwroofs:") || VanillaMaterialTags.DEFAULT.available(id); }
        @Override public List<String> tagIds(String tag) { return VanillaMaterialTags.DEFAULT.tagIds(tag); }
    }, ConfigLoader.loadBundledStateMappings(), ConfigLoader.loadBundledColors());

    @Test
    void realChapelSeedsKeepGeometryWhileInstallingTheStyledSurfacesAndFurnishings() throws Exception {
        var tsv = new ArrayList<>(List.of("seed\tx\ty\tz\towner\tid\tfacing\thalf\ttype\tattachment"));
        var scales = new ArrayList<>(List.of("seed\twidth\tdepth\teaveY\tridgeY\tx0\tz0\tx1\tz1\tannexHalls"));
        for (int seed = 0; seed < 16; seed++) {
            Built built = build(seed, Direction.NORTH, VANILLA);
            verify(built, false);
            var floor = built.assembly().ground().floor();
            var main = floor.rooms().stream().filter(r -> r.spec().type() == RoomType.LIVING).findFirst().orElseThrow();
            var size = main.bounds().orElseThrow();
            var axis = main.projectionCube();
            int x = (axis.x0() + axis.x1() - 1) / 2, z = axis.z0() + 1;
            int ridge = built.assembly().plan().localIntents().stream().filter(w -> w.owner().equals("roof")
                    && w.pos().right() == x && w.pos().forward() == z + HouseBlockPlanner.FORWARD_OFFSET)
                    .mapToInt(w -> w.pos().y()).max().orElseThrow();
            int eave = built.assembly().plan().localIntents().stream().filter(w -> w.owner().equals("roof")
                    && w.pos().right() == axis.x0() && w.pos().forward() == z + HouseBlockPlanner.FORWARD_OFFSET)
                    .mapToInt(w -> w.pos().y()).max().orElseThrow();
            var all = built.compiled().stream().filter(w -> !w.state().equals(BlockSpec.AIR)).toList();
            int x0 = all.stream().mapToInt(w -> w.pos().x()).min().orElseThrow();
            int z0 = all.stream().mapToInt(w -> w.pos().z()).min().orElseThrow();
            int x1 = all.stream().mapToInt(w -> w.pos().x()).max().orElseThrow() + 1;
            int z1 = all.stream().mapToInt(w -> w.pos().z()).max().orElseThrow() + 1;
            int annex = (int) floor.rooms().stream().filter(r -> r.spec().type() != RoomType.ENTRY_HALL && !r.equals(main)
                    && built.assembly().ground().aisles().stream().flatMap(a -> a.walls().stream()).noneMatch(w -> w.sideRoom().equals(r.id()))).count();
            var config = BuildingBlueprintRegistry.configFor("church");
            var primary = config.roof().pieces().values().stream().filter(piece -> piece.rooms().equals(List.of(main.configRoomId())))
                    .findFirst().orElseThrow();
            var section = config.roof().profile(primary.profile());
            var plan = section.compile(axis.width(), axis.height(), primary.part(),
                    section.sequence().resolveBays(config.rules().layout().aisles().arcade().step(), axis.height()));
            var strip = plan.sections().get(plan.sequence().get(1));
            assertEquals(config.storeyHeight() + primary.baseY() + strip.stream().filter(cell -> cell.column() == 0)
                    .mapToInt(com.buildgen.config.RoomRoofProfile.Cell::relativeY).max().orElseThrow(), eave);
            assertEquals(config.storeyHeight() + primary.baseY() + strip.stream().filter(cell -> cell.column() == (axis.width() - 1) / 2)
                    .mapToInt(com.buildgen.config.RoomRoofProfile.Cell::relativeY).max().orElseThrow(), ridge);
            scales.add(seed + "\t" + size.width() + "\t" + size.height() + "\t" + eave + "\t" + ridge
                    + "\t" + x0 + "\t" + z0 + "\t" + x1 + "\t" + z1 + "\t" + annex);
            if (PREVIEW.contains(seed)) for (var block : built.compiled()) {
                if (block.state().equals(BlockSpec.AIR)) continue;
                var pos = block.pos(); var prop = block.state().properties();
                tsv.add(seed + "\t" + pos.x() + "\t" + (pos.y() - 64) + "\t" + pos.z() + "\t" + block.owner()
                        + "\t" + block.state().id() + "\t" + prop.getOrDefault("facing", "") + "\t" + prop.getOrDefault("half", "")
                        + "\t" + prop.getOrDefault("type", "") + "\t" + prop.getOrDefault("attachment", ""));
            }
        }
        Path output = Path.of("build", "tmp", "style-chapel.tsv");
        Files.createDirectories(output.getParent());
        Files.write(output, tsv, StandardCharsets.UTF_8);
        Files.write(output.resolveSibling("scale187.tsv"), scales, StandardCharsets.UTF_8);
        for (Direction facing : List.of(Direction.EAST, Direction.SOUTH, Direction.WEST)) verify(build(12, facing, VANILLA), false);
    }

    @Test
    void availableRoofModUsesMappedStatesWithoutChangingTheStoneRibsOrPassages() {
        for (int seed : List.of(0, 1)) {
            Built vanilla = build(seed, Direction.NORTH, VANILLA);
            Built modded = build(seed, Direction.NORTH, ROOF_MOD);
            assertEquals(vanilla.assembly().ground().floor().rooms(), modded.assembly().ground().floor().rooms());
            assertEquals(vanilla.assembly().doors(), modded.assembly().doors());
            verify(modded, true);
            var rib = modded.palette().require(MaterialSlot.of("DEEPSLATE_TILE_STAIRS")).id();
            assertEquals(vanilla.compiled().stream().filter(w -> w.owner().equals("roof") && w.state().id().equals(rib)).toList(),
                    modded.compiled().stream().filter(w -> w.owner().equals("roof") && w.state().id().equals(rib)).toList());
        }
    }

    private static void verify(Built built, boolean mod) {
        var house = built.assembly();
        var ground = house.ground();
        assertEquals(ground.floor().rooms().size(), house.doors().reachableRoomIds().size());
        assertTrue(built.compiled().stream().anyMatch(w -> w.owner().contains("altar")));
        assertTrue(built.compiled().stream().anyMatch(w -> w.owner().contains("pew")));
        var ribId = built.palette().require(MaterialSlot.of("DEEPSLATE_TILE_STAIRS")).id();
        var ribs = built.compiled().stream().filter(w -> w.owner().equals("roof") && w.state().id().equals(ribId)).toList();
        assertFalse(ribs.isEmpty());
        for (var rib : ribs) {
            assertEquals("bottom", rib.state().properties().get("half"));
            assertNotNull(Direction.byName(rib.state().properties().get("facing")));
        }
        assertTrue(built.compiled().stream().anyMatch(w -> w.owner().equals("wall")
                && w.state().id().equals(ribId) && "bottom".equals(w.state().properties().get("half"))
                && Direction.byName(w.state().properties().get("facing")) != null),
                "room exterior keeps the authored deep-slate eave");
        var facadeEaves = built.compiled().stream().filter(w -> w.owner().equals("wall") && w.state().id().equals(ribId))
                .map(WorldIntent::pos).collect(Collectors.toSet());
        assertTrue(facadeEaves.stream().noneMatch(p -> facadeEaves.contains(new GridPos(p.x(), p.y() + 1, p.z()))),
                "the exterior stair belt must not carry forward into the next row");
        var ridgeSlab = built.palette().require(MaterialSlot.of("CHAPEL_SLATE_SLAB")).id();
        assertTrue(built.compiled().stream().anyMatch(w -> w.owner().equals("roof")
                && w.state().id().equals(ridgeSlab) && "bottom".equals(w.state().properties().get("type"))),
                "ordinary ridges use the configured bottom-slab material");
        assertTrue(built.compiled().stream().anyMatch(w -> w.owner().equals("roof")
                && w.state().id().equals(ribId) && "bottom".equals(w.state().properties().get("half"))
                && Direction.byName(w.state().properties().get("facing")) != null),
                "roof eaves keep the configured stair shape and facing");
        var slope = built.palette().require(MaterialSlot.ROOF_SLOPE).id();
        var field = built.compiled().stream().filter(w -> w.owner().equals("roof") && w.state().id().equals(slope)).toList();
        assertFalse(field.isEmpty());
        assertEquals(mod, slope.startsWith("mcwroofs:"));
        assertTrue(field.stream().allMatch(w -> Direction.byName(w.state().properties().get("facing")) != null));
        var glass = built.palette().require(MaterialSlot.GLASS_PANE).id();
        assertTrue(built.compiled().stream().anyMatch(w -> w.owner().equals("roof") && w.state().id().equals(glass)));
        var lamp = built.palette().require(MaterialSlot.of("LANTERN")).id();
        assertTrue(built.compiled().stream().anyMatch(w -> w.state().id().equals(lamp)));
        assertAxialDetails(built, lamp);
        assertTrue(built.compiled().stream().anyMatch(w -> w.owner().startsWith("component.chapel_exterior_wall_light")));
        var stoneWall = built.palette().require(MaterialSlot.of("STONE_WALL")).id();
        assertTrue(built.compiled().stream().anyMatch(w -> w.owner().equals("wall") && w.state().id().equals(stoneWall)));
        assertTrue(built.compiled().stream().anyMatch(w -> w.owner().equals("wall") && "top".equals(w.state().properties().get("half"))));
        var light = LightField.of(ComponentWorld.of(house.plan().localIntents(), ground.floor().floorY()).values(),
                ground.floor().floorY(), built.light());
        assertTrue(house.doors().doors().isEmpty());
        assertEquals(1, house.doors().hallOpenings().size());
        assertTrue(house.doors().hallOpenings().stream().allMatch(HallOpening::entry));
        for (HallOpening opening : house.doors().hallOpenings()) for (var col : opening.columns()) {
            assertNotNull(built.at(col.x(), 0, col.z()));
            for (int y : List.of(1, 2, 3, 4)) {
                var w = built.at(col.x(), y, col.z());
                assertTrue(w == null || w.state().equals(BlockSpec.AIR));
            }
        }
        for (var raw : house.plan().localIntents()) if (raw.owner().startsWith("component.chapel_exterior_wall_light")) {
            assertFalse(ground.towers().reserve().contains(raw.pos().right(), raw.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET));
        }
        assertTrue(house.plan().localIntents().stream().filter(w -> w.state().id().equals(lamp)).anyMatch(w ->
                Direction.Plane.HORIZONTAL.stream().anyMatch(d -> light.brightnessAt(w.pos().right() + d.getStepX(),
                        w.pos().y() + ground.floor().floorY(),
                        w.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET + d.getStepZ()) > 0)));
        for (var aisle : ground.aisles()) for (var wall : aisle.walls()) {
            var bay = aisle.bays();
            for (int u = wall.start() + bay.layout().step(); !bay.axialLight() && u < bay.lastAxis(wall); u += bay.layout().step()) {
                int x = bay.x(wall.x() + wall.inward(),u), z = bay.z(wall.x() + wall.inward(),u);
                var pendant = built.at(x, bay.layout().lightY(), z);
                assertEquals(lamp, pendant.state().id());
                assertEquals("true", pendant.state().properties().get("hanging"));
                assertEquals(built.palette().require(MaterialSlot.of("STONE_WALL")).id(),
                        built.at(x, bay.layout().lightY() + 1, z).state().id());
            }
            for (int u = wall.start() + 1; u < wall.end(); u++) if (bay.passage(wall, u)) {
                for (int v = wall.x() - 1; v <= wall.x() + 1; v++) for (int y : List.of(1, 2)) {
                    var block = built.at(bay.x(v,u), y, bay.z(v,u));
                    assertTrue(block == null || block.state().equals(BlockSpec.AIR), "furnishings preserve the arcade approaches");
                }
            }
        }
    }

    private static void assertAxialDetails(Built built, String lamp) {
        var house = built.assembly();
        var ground = house.ground();
        var roof = RoofCatalog.generate(BuildingBlueprintRegistry.configFor("church").roof(), new RoofCatalog.RoofRequest(
                ground.floor().rooms(), com.buildgen.csg.CsgBuilding.of(ground.floor()).solidXZ(), com.buildgen.geom.CellSet.of(),
                ground.floor().floorY() + ground.program().storeyHeight() - 1, ground.rootSeed(), null,
                house.groundShell().wallCells(), BuildingBlueprintRegistry.configFor("church").roof().gableWindows(), null,
                ground.compositionHosts(), BuildingBlueprintRegistry.configFor("church").optionalRooms().stream()
                        .map(com.buildgen.config.BuildingConfig.OptionalRoom::id).collect(Collectors.toSet()), ground.aisles()));
        for (var plan : ground.aisles()) {
            BayPlan bay = plan.bays();
            if (!bay.axialLight()) continue;
            var host = ground.floor().roomById(bay.host()).orElseThrow();
            var frame = host.projectionCube();
            var pane = built.palette().require(MaterialSlot.GLASS_PANE).id();
            for (var edge : host.cells().boundaryEdges()) {
                int wx = edge.x() + edge.side().dx(), wz = edge.z() + edge.side().dz();
                var outside = roof.cellAt(wx + edge.side().dx(), wz + edge.side().dz());
                if (outside.isEmpty()) continue;
                int top = outside.get().y() - ground.floor().floorY();
                for (int y = 1; y <= top; y++) {
                    var w = built.at(wx, y, wz);
                    if (w != null && w.owner().equals("wall")) {
                        assertFalse(w.state().id().equals(pane), "a lower roof masks this clerestory cell");
                    }
                }
            }
            boolean zAxis = bay.axis() == com.buildgen.config.RoofConfig.RidgeAxis.Z;
            int min = zAxis ? frame.x0() : frame.z0(), max = zAxis ? frame.x1() - 1 : frame.z1() - 1;
            int axials = 0;
            int resumed = 0;
            for (var wall : bay.walls()) for (int u = wall.start() + 1; u < wall.end(); u++) {
                int outside = wall.x() - wall.inward();
                int x = bay.x(outside,u), z = bay.z(outside,u);
                int roofY = roof.cellAt(x,z).orElseThrow().y() - ground.floor().floorY();
                for (int y = 1; y <= roofY; y++) {
                    var block = built.at(x,y,z);
                    assertTrue(block == null || block.owner().equals("roof") || !block.owner().startsWith("wall"),
                            "host relief must not occupy interior aisle space below the local slope");
                }
                for (int y = roofY + 1; y < ground.program().storeyHeight(); y++) {
                    var block = built.at(x,y,z);
                    if (block != null && block.owner().equals("wall") && !block.state().equals(BlockSpec.AIR)) resumed++;
                }
            }
            if (!bay.walls().isEmpty()) assertTrue(resumed > 0, "the exposed band resumes above the local slope");
            for (int u = bay.front() + bay.layout().step(); u < bay.back(); u += bay.layout().step()) {
                for (int side : new int[]{-1, 1}) {
                    int v = side < 0 ? min + 1 : max - 1;
                    int x = bay.x(v,u), z = bay.z(v,u);
                    int floor = ground.floor().floorY();
                    var arch = roof.authoredPieces().stream().filter(piece -> piece.rooms().contains(host))
                            .flatMap(piece -> piece.columns().getOrDefault(new RoofPlan.Column(x,z), List.of()).stream()
                                    .filter(row -> row.y() < piece.baseY()))
                            .mapToInt(RoofPlan.AuthoredCell::y).min().orElse(Integer.MIN_VALUE);
                    var bottom = built.at(x,bay.layout().lightY(),z);
                    if (bottom == null || !bottom.owner().equals("arcade.light")) continue;
                    assertEquals("top", bottom.state().properties().get("half"));
                    Direction towardWall = zAxis ? (side < 0 ? Direction.WEST : Direction.EAST)
                            : side < 0 ? Direction.NORTH : Direction.SOUTH;
                    assertEquals(built.context().orientation().toWorldDirection(towardWall).getSerializedName(),
                            bottom.state().properties().get("facing"));
                    axials++;
                    for (int y = bay.layout().lightY(); y < arch - floor; y++) {
                        var portion = built.at(x,y,z);
                        assertNotNull(portion, "axial stonework connects to the first authored arch row");
                        assertEquals("arcade.light", portion.owner());
                    }
                    assertEquals("roof", built.at(x,arch - floor,z).owner());
                    int lampV = v - side;
                    int lampY = bay.layout().lightY() + 1;
                    var source = built.at(bay.x(lampV,u),lampY,bay.z(lampV,u));
                    assertEquals(lamp, source.state().id());
                    assertEquals("true", source.state().properties().get("hanging"));
                    var support = built.at(bay.x(lampV,u),lampY + 1,bay.z(lampV,u));
                    assertNotNull(support);
                    assertEquals(built.palette().require(MaterialSlot.of("STONE_WALL")).id(), support.state().id());
                }
            }
            assertTrue(axials > 0, "main axial fixtures exist even if no side bay owns the column");
        }
    }

    private record Built(HouseGenerator.HouseAssembly assembly, GenerationContext context,
            com.buildgen.style.MaterialPalette palette, LightEmissionResolver light, List<WorldIntent> compiled,
            Map<GridPos, WorldIntent> blocks) {
        WorldIntent at(int x, int y, int z) {
            return blocks.get(context.orientation().toWorld(context.origin(), new LocalPos(x, y, z + HouseBlockPlanner.FORWARD_OFFSET)));
        }
    }

    private static Built build(long seed, Direction facing, GenerationRuntime runtime) {
        var config = BuildingBlueprintRegistry.configFor("church");
        var style = StyleRegistry.find(config.styleId()).orElseThrow();
        var context = new GenerationContext(config.id(), config.category(), config.styleId(), seed, new GridPos(0,64,0), facing, style);
        var palette = MaterialResolver.resolveStyle(style, runtime.blocks(), seed, config.materialRoles());
        String lamp = palette.require(MaterialSlot.of("GLOWSTONE")).id(), lantern = palette.require(MaterialSlot.of("LANTERN")).id();
        LightEmissionResolver light = state -> state.id().equals(lamp) || state.id().equals(lantern) ? 15 : 0;
        var assembly = HouseGenerator.assemble(context, light, runtime);
        var compiled = BlockIntentCompiler.compile(assembly.plan(), context);
        return new Built(assembly, context, palette, light, compiled,
                compiled.stream().collect(Collectors.toMap(WorldIntent::pos, w -> w)));
    }
}
