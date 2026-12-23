package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.ConfigLoader;
import com.buildgen.config.RoomStructureProfile;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.PlainsStyleProfile;
import com.buildgen.style.StylePack;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/**
 * The shack structure is authored in room_structures/annexes/shack.json and rendered
 * through RoomStructureRenderer's annex path using the shared slice/tile and
 * token-state resolver. Java must not retain a second roof/floor/post writer.
 */
class ShackRoomStructurePathTest {
    private static final long REPORTED_SEED = 1896005419575819629L;

    private static GenerationContext context(long seed) {
        return new GenerationContext("residential", "plains", seed, new GridPos(0, 64, 0),
                Direction.NORTH, new PlainsStyleProfile());
    }

    @Test
    void bundledShackStructureComesFromRoomStructureProfile() {
        StylePack pack = ConfigLoader.loadBundledStylePack("plains");
        RoomStructureProfile profile = pack.roomStructure("shack");
        assertEquals("shack", profile.id());
        assertEquals("shack_floor", profile.base().name().toLowerCase(java.util.Locale.ROOT));
        assertEquals(MaterialSlot.of("SHACK_FLOOR"), profile.actionAt('F').slot());
        assertEquals("minecraft:cobblestone",
                ConfigLoader.loadBundledMaterial("plains").slots()
                        .get(MaterialSlot.of("SHACK_FLOOR")).pinned().id(),
                "cobblestone floor is configured through the SHACK_FLOOR material slot");
        assertEquals(MaterialSlot.of("CORNER_POST"),
                profile.glyphSlots().get(com.buildgen.config.ComponentProfile.GlyphFamily.LOG));
        assertEquals(ComponentProfileTokenInspect.kindOf(profile, 'R'),
                "slab", "main canopy token R is a configured slab");
        assertEquals(ComponentProfileTokenInspect.halfOf(profile, 'R'), "bottom");
        assertEquals(ComponentProfileTokenInspect.halfOf(profile, 'E'), "top");
        assertEquals(1, profile.slices().stream()
                .filter(s -> s.region() == RoomStructureProfile.Region.FLOOR).count());
        assertEquals(5, profile.slices().stream()
                .filter(s -> s.region() == RoomStructureProfile.Region.POSTS).count(),
                "posts run from floor row through offset 4");
        assertEquals(List.of(4), profile.slices().stream()
                .filter(s -> s.region() == RoomStructureProfile.Region.EAVE_LIP)
                .map(RoomStructureProfile.Slice::offset).toList());
        assertEquals(List.of(5), profile.slices().stream()
                .filter(s -> s.region() == RoomStructureProfile.Region.ROOF_MAIN)
                .map(RoomStructureProfile.Slice::offset).toList(),
                "low canopy row is authored in the profile, not hardcoded in Java");
        assertThrows(ClassNotFoundException.class,
                () -> Class.forName("com.buildgen.plan.ShackRoofPlanner"),
                "independent ShackRoofPlanner production class is gone");
        assertFalse(HouseComponent.class.isAssignableFrom(ShackComponent.class),
                "ShackComponent no longer attaches structure or furniture");
        assertEquals(ShackFurnitureComponent.class,
                HouseComponents.find(ShackComponent.ID).orElseThrow().getClass(),
                "registered shack pass is furniture-only");
        assertTrue(java.util.Arrays.stream(RoomStructureRenderer.class.getDeclaredMethods())
                        .noneMatch(method -> method.getName().equals("renderAnnex")),
                "no parallel RoomStructureRenderer.renderAnnex entry remains");
    }

    @Test
    void renderedStructureUsesProfileTokensAndAnnexRoomPlan() {
        StylePack base = ConfigLoader.loadBundledStylePack("plains");
        // Same slice geometry but a different floor token material: if the
        // renderer ever hardcoded cobblestone this assertion would fail.
        String custom = """
                {"id":"shack_test","base":"FOUNDATION",
                 "tokens":{"F":"FOUNDATION",
                   "R":{"kind":"SLAB","slot":"ROOF_SLAB","half":"BOTTOM","properties":{"waterlogged":"false"}},
                   "E":{"kind":"SLAB","slot":"ROOF_SLAB","half":"TOP","properties":{"waterlogged":"false"}}},
                 "glyphSlots":{"LOG":"CORNER_POST"},
                 "sections":[
                   {"anchors":["STOREY_1"],"from":"FLOOR","offset":0,"region":"FLOOR",
                    "corner":["F"],"edge":["F"],"center":["F"]},
                   {"anchors":["STOREY_1"],"from":"FLOOR","offset":0,"region":"POSTS",
                    "corner":["●"],"edge":["●"],"center":["●"]},
                   {"anchors":["STOREY_1"],"from":"FLOOR","offset":1,"region":"POSTS",
                    "corner":["●"],"edge":["●"],"center":["●"]},
                   {"anchors":["STOREY_1"],"from":"FLOOR","offset":2,"region":"POSTS",
                    "corner":["●"],"edge":["●"],"center":["●"]},
                   {"anchors":["STOREY_1"],"from":"FLOOR","offset":3,"region":"POSTS",
                    "corner":["●"],"edge":["●"],"center":["●"]},
                   {"anchors":["STOREY_1"],"from":"FLOOR","offset":4,"region":"POSTS",
                    "corner":["●"],"edge":["●"],"center":["●"]},
                   {"anchors":["STOREY_1"],"from":"FLOOR","offset":4,"region":"EAVE_LIP",
                    "corner":["E"],"edge":["E"],"center":["E"]},
                   {"anchors":["STOREY_1"],"from":"FLOOR","offset":5,"region":"ROOF_MAIN",
                    "corner":["R"],"edge":["R"],"center":["R"]}]}
                """;
        RoomStructureProfile parsed = ConfigLoader.parseRoomStructureProfile(custom);
        Map<String, RoomStructureProfile> structures = new HashMap<>(base.roomStructures());
        structures.put("shack_test", parsed);
        StylePack style = new com.buildgen.style.LoadedStylePack(
                base.id(), base.prototype(), Set.of(), base.material(), base.components(),
                structures, base.specialRooms());
        MaterialPalette palette = MaterialResolver.resolve(style, 0L);
        CellSet cells = CellSet.of(new RectInt(0, 3, 0, 3));
        RectInt rectangle = new RectInt(0, 3, 0, 3);
        CellSet posts = CellSet.of(new RectInt(0, 1, 0, 1))
                .union(CellSet.of(new RectInt(2, 3, 0, 1)))
                .union(CellSet.of(new RectInt(0, 1, 2, 3)))
                .union(CellSet.of(new RectInt(2, 3, 2, 3)));
        CellSet eave = CellSet.of(new RectInt(-1, 4, -1, 4)).difference(
                CellSet.of(rectangle));
        RoomPlan annex = new RoomPlan("shack",
                new RoomSpec(RoomType.SHACK, 3, 3), false, cells, CellSet.of(), Set.of(),
                posts, Set.of(), RoomCeilingPlan.of(cells), "shack", 0,
                new com.buildgen.config.RoomStructureRef("rectangle", "shack_test"));
        ShackPlan dummy = new ShackPlan(com.buildgen.geom.Side.NORTH, Direction.NORTH,
                Direction.EAST, 64, rectangle, List.of(), cells, CellSet.of(), CellSet.of(),
                CellSet.of(), List.of(), cells, eave);
        FloorPlan floor = new FloorPlan(0, 64, CellSet.of(new RectInt(-2, 6, -2, 6)),
                List.of(), CellSet.of(),
                List.of(new AnnexPlan(annex, rectangle, cells, eave, dummy)));
        List<BlockIntent> out = RoomStructureRenderer.renderFloor(
                ConfigLoader.loadBundledBuilding("house"), style, palette,
                Orientation.of(Direction.NORTH), floor, 1, 64, 69, 64,
                com.buildgen.config.BuildingConfig.SlabMode.CEILING, false);
        long stoneFloor = 0;
        long postsLog = 0;
        long roofBottom = 0;
        long roofTop = 0;
        for (BlockIntent intent : out) {
            int x = intent.pos().right();
            int y = intent.pos().y() + 64;
            int z = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
            String id = intent.state().id();
            assertFalse(id.equals("minecraft:cobblestone"),
                    "custom F token must be used instead of hardcoded cobblestone at " + x + "," + y + "," + z);
            if (intent.owner().equals("component.shack_test.structure")
                    && id.equals("minecraft:stone") && y == 64) {
                stoneFloor++;
            } else if (intent.owner().equals("component.shack_test.structure")
                    && id.equals("minecraft:spruce_log") && y >= 64 && y <= 68) {
                assertEquals("y", intent.state().property("axis").orElse(""));
                assertEquals("component.shack_test.structure", intent.owner());
                postsLog++;
            } else if (intent.owner().equals("component.shack_test.roof")
                    && id.equals("minecraft:dark_oak_slab")) {
                assertEquals("false", intent.state().property("waterlogged").orElse(""));
                if ("bottom".equals(intent.state().property("type").orElse(""))) {
                    assertEquals(69, y);
                    roofBottom++;
                } else if ("top".equals(intent.state().property("type").orElse(""))) {
                    assertEquals(68, y);
                    roofTop++;
                } else {
                    throw new AssertionError("unexpected slab type " + intent.state());
                }
            } else {
                throw new AssertionError("unexpected annex structural intent " + intent);
            }
        }
        assertEquals(5, stoneFloor, "non-post floor cells come from F=FOUNDATION");
        assertEquals(20, postsLog, "four rectangle corners x five log rows");
        assertEquals(9, roofBottom, "3x3 main canopy bottom slabs");
        assertEquals(16, roofTop, "outer ring eave top slabs");
    }

    @Test
    void generatedShackRecordsAnnexRoomPlanAndKeepsOldRules() {
        for (long seed : new long[]{0L, 4L, 6L, REPORTED_SEED}) {
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(context(seed));
            ShackPlan plan = ShackComponent.lastPlanned().orElseThrow();
            RoomPlan room = ShackComponent.lastAnnexRoom().orElseThrow();
            assertEquals("shack", room.id());
            assertEquals(RoomType.SHACK, room.spec().type(),
                    "annex uses its own formal room type, never LIVING");
            assertEquals(List.of(room), assembly.ground().floor().annexes(),
                    "ground FloorPlan.annexes() carries the rendered annex RoomPlan");
            assertTrue(assembly.ground().floor().rooms().stream()
                            .noneMatch(candidate -> candidate.id().equals("shack")),
                    "annex stays outside host clear-room list/door/statistics");
            assertNotNull(room.roomStructure(), "annex carries a formal RoomStructureRef");
            assertEquals("rectangle", room.roomStructure().kind());
            assertEquals(ShackComponent.ROOF_PROFILE, room.roomStructure().profile());
            assertEquals(plan.floor(), room.cells(), "annex RoomPlan cells are the usable shack floor mask");
            Set<Long> expectedPosts = new HashSet<>();
            for (CellSet.Cell post : plan.posts()) {
                expectedPosts.add(CellSet.columnKey(post.x(), post.z()));
            }
            assertEquals(expectedPosts, new HashSet<>(postColumns(room.cornerPostCells())));
            List<BlockIntent> structure = assembly.plan().localIntents().stream()
                    .filter(i -> i.owner().equals(ShackComponent.STRUCTURE_OWNER))
                    .toList();
            long cobble = structure.stream()
                    .filter(p -> p.state().id().equals("minecraft:cobblestone")).count();
            long logs = structure.stream()
                    .filter(p -> p.state().id().equals("minecraft:spruce_log")).count();
            assertEquals(plan.floor().size() - plan.posts().size(), cobble,
                    "seed " + seed + " FLOOR template slice writes cobble on non-post usable cells");
            assertEquals(plan.posts().size() * 5L, logs,
                    "seed " + seed + " POSTS template slices write five logs per surviving corner");
            assertTrue(cobble > 0, "seed " + seed + " really rendered the configured shack profile");
        }
    }

    private static Set<Long> postColumns(CellSet cells) {
        Set<Long> out = new HashSet<>();
        for (CellSet.Cell cell : cells) {
            out.add(CellSet.columnKey(cell.x(), cell.z()));
        }
        return out;
    }

    /** Tiny reflection-free helper to read the TokenAction fields used by the test. */
    private static final class ComponentProfileTokenInspect {
        static String kindOf(RoomStructureProfile profile, char glyph) {
            return profile.actionAt(glyph).kind() == com.buildgen.config.ComponentProfile.TokenKind.SLAB
                    ? "slab" : profile.actionAt(glyph).kind().name().toLowerCase(java.util.Locale.ROOT);
        }

        static String halfOf(RoomStructureProfile profile, char glyph) {
            return profile.actionAt(glyph).half() == null ? ""
                    : profile.actionAt(glyph).half().toLowerCase(java.util.Locale.ROOT);
        }
    }
}
