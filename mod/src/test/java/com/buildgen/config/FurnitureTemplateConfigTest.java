package com.buildgen.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.plan.ComponentRuleResolver;
import com.buildgen.plan.TemplatePlacements;
import com.buildgen.style.BlockCatalog;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.StylePack;
import com.buildgen.style.VanillaMaterialTags;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Unified template format: bundled reference templates, wall config, token
 * block selectors with fallback, state mappings for mod blocks and the room
 * rule wiring on both floors.
 */
class FurnitureTemplateConfigTest {
    @Test
    void bundledStylePackShipsUnifiedReferenceTemplates() {
        StylePack pack = ConfigLoader.loadBundledStylePack("plains");
        assertTrue(pack.furnitureTemplates().keySet().containsAll(
                Set.of("bed_set", "desk_set", "dining_table_set", "sofa_set")));
        assertFalse(pack.shackFurnitureTemplates().isEmpty());
        assertTrue(java.util.Collections.disjoint(pack.furnitureTemplates().keySet(),
                pack.shackFurnitureTemplates().keySet()));
        pack.furnitureTemplates().forEach((id, profile) -> {
            assertEquals(id, profile.id());
            assertEquals(ComponentProfile.TemplateKind.FURNITURE, profile.kind(), id);
            assertTrue(TemplatePlacements.supports(profile.placement()), id + " has a registered strategy");
        });
        ComponentProfile bed = pack.furnitureTemplates().get("bed_set");
        assertEquals(List.of(0), bed.wall().distance());
        ComponentProfile.SectionSpec bedSection = bed.widths().get(0).sections().get(0);
        assertTrue(bedSection.defaultsToAllStoreys(),
                "built-in furniture omits anchors to cover every ordinary storey");
        assertTrue(bedSection.appliesTo(ComponentProfile.Anchor.STOREY_1));
        assertTrue(bedSection.appliesTo(ComponentProfile.Anchor.STOREY_2));
        assertFalse(bedSection.appliesTo(ComponentProfile.Anchor.ROOF));
        assertEquals(1, bed.widths().get(0).sections().get(0).offset());
        assertTrue(bed.widths().stream().map(ComponentProfile.WidthProfile::width).toList()
                .containsAll(List.of(4, 2, 1)), "double, single and narrow bed variants");
        assertEquals(Integer.valueOf(1), bed.originColumn(),
                "the width-1 fallback clamps origin col 1 to its only column at placement");
        assertEquals(Map.of(), bed.glyphSlots(), "the bed fills its slots with explicit tokens");
        // A single B token fills both bed halves; AutoBlockProperties derives
        // part=head/foot, facing=TOWARD_WALL and occupied=false from the paired
        // cells at placement time, so B itself carries no authored properties.
        // The old F foot token is gone.
        assertEquals(1, bed.tokens().values().stream().filter(t -> MaterialSlot.of("BED").equals(t.slot())).count());
        assertEquals(ComponentProfile.TokenKind.AIR, bed.actionAt('~').kind());
        ComponentProfile.TokenAction lamp = bed.actionAt('L');
        assertEquals(ComponentProfile.TokenKind.MATERIAL, lamp.kind());
        assertEquals(MaterialSlot.of("TABLE_LAMP"), lamp.slot());
        assertTrue(lamp.chance() > 0 && lamp.chance() < 100, "optional nightstand lamp");
        for (var width : bed.widths()) {
            var floor = width.sections().stream().filter(row -> row.offset() == 1)
                    .findFirst().orElseThrow().grid();
            int pairs = 0;
            for (int col = 0; col < width.width(); col++) {
                boolean headCell = floor.get(0).charAt(col) == 'B';
                assertEquals(headCell, floor.get(1).charAt(col) == 'B', "paired bed at " + col);
                if (headCell) pairs++;
            }
            assertTrue(pairs > 0, "bed variant without a bed");
            if (width.width() == 4) {
                assertEquals(2, pairs);
                assertEquals("NBBN", floor.getFirst());
                assertEquals("~BB~", floor.get(1));
                assertEquals("~~~~", floor.get(2));
            }
            if (floor.getFirst().contains("N")) {
                assertTrue(width.sections().stream().anyMatch(row -> row.offset() == 2),
                        "missing lamp layer above nightstand");
            }
            for (var light : width.sections().stream().filter(row -> row.offset() == 2).toList()) {
                for (int col = 0; col < width.width(); col++) {
                    assertEquals(floor.get(0).charAt(col) == 'N', light.grid().get(0).charAt(col) == 'L',
                            "lamp must align with its nightstand");
                }
                if (pairs == 2) {
                    assertEquals(floor.size(), light.grid().size());
                    for (int row = 1; row < floor.size(); row++) {
                        assertEquals("~".repeat(width.width()), light.grid().get(row), "double bed clearance");
                    }
                }
            }
        }
        ComponentProfile.TokenAction head = bed.actionAt('B');
        assertEquals(ComponentProfile.TokenKind.MATERIAL, head.kind());
        assertEquals(MaterialSlot.of("BED"), head.slot());
        assertNull(head.block(), "built-in furniture selects blocks through material slots");
        assertEquals(TokenFacing.INTO_ROOM, head.facing(),
                "an omitted MATERIAL facing uses the semantic default; the bed pair still overrides its block facing");
        assertTrue(head.properties().isEmpty(),
                "bed part/facing/occupied are auto-derived, not authored on the token");
        assertThrows(ConfigException.class, () -> bed.actionAt('F'),
                "the old foot token must no longer be defined");
        ComponentProfile.TokenAction nightstand = bed.actionAt('N');
        assertEquals(ComponentProfile.TokenKind.MATERIAL, nightstand.kind());
        assertEquals(MaterialSlot.of("NIGHTSTAND"), nightstand.slot());
        assertNull(nightstand.block());
        assertNull(nightstand.facing(),
                "properties.facing pins the fixed direction instead of receiving the semantic default");
        assertEquals("INTO_ROOM", nightstand.properties().get("facing"));
        assertEquals("false", nightstand.properties().get("open"));
        var palette = MaterialResolver.resolve(pack, VanillaMaterialTags.DEFAULT, 7L);
        assertTrue(palette.candidates(nightstand.slot()).contains(palette.require(nightstand.slot())),
                "the reference nightstand must resolve without furniture mods");

        ComponentProfile sofa = pack.furnitureTemplates().get("sofa_set");
        assertEquals(Set.of('~', '!'), sofa.tokens().keySet());
        assertEquals(ComponentProfile.TokenKind.AIR, sofa.actionAt('!').kind());
        assertEquals(ComponentProfile.TokenKind.AIR, sofa.actionAt('~').kind());
        assertEquals(Map.of(ComponentProfile.GlyphFamily.STAIR, MaterialSlot.of("SOFA"),
                        ComponentProfile.GlyphFamily.SLAB, MaterialSlot.of("TEA_TABLE")),
                sofa.glyphSlots());
        assertEquals(List.of("┌───┐~~", "│!!!!~~", "└!■■■~~"),
                sofa.widths().get(0).sections().get(0).grid());
        assertEquals(List.of("┌──┐~", "│!!!~", "└!■■~"),
                sofa.widths().get(1).sections().get(0).grid());
        assertEquals(List.of("┌─┐", "└~~"),
                sofa.widths().get(2).sections().get(0).grid());
        assertEquals(List.of(7, 5, 3), List.of(sofa.widths().get(0).width(),
                sofa.widths().get(1).width(), sofa.widths().get(2).width()));
        assertEquals(Integer.valueOf(0), sofa.originRow());
        assertEquals(Integer.valueOf(1), sofa.originColumn());
        // actionAt has no neighbour grid, so every box glyph resolves as an
        // isolated piece; RoomTemplatePlanner calls resolveBoxShapes for real
        // shapes (covered by GlyphAndMaterialConfigTest).
        assertBoxStair(sofa.actionAt('┌'), MaterialSlot.of("SOFA"), TokenFacing.INTO_ROOM,
                TokenConnection.SINGLE);
        assertBoxStair(sofa.actionAt('─'), MaterialSlot.of("SOFA"), TokenFacing.INTO_ROOM,
                TokenConnection.SINGLE);
        assertBoxStair(sofa.actionAt('│'), MaterialSlot.of("SOFA"), TokenFacing.ALONG_TANGENT,
                TokenConnection.SINGLE);
        assertBoxStair(sofa.actionAt('┐'), MaterialSlot.of("SOFA"), TokenFacing.INTO_ROOM,
                TokenConnection.SINGLE);
        assertBoxStair(sofa.actionAt('└'), MaterialSlot.of("SOFA"), TokenFacing.TOWARD_WALL,
                TokenConnection.SINGLE);
        assertBoxStair(sofa.actionAt('┘'), MaterialSlot.of("SOFA"), TokenFacing.TOWARD_WALL,
                TokenConnection.SINGLE);
        // Outer corners keep their fixed facing and outer connection.
        assertBoxStair(sofa.actionAt('╔'), MaterialSlot.of("SOFA"), TokenFacing.INTO_ROOM,
                TokenConnection.OUTER_RIGHT);
        assertBoxStair(sofa.actionAt('╗'), MaterialSlot.of("SOFA"), TokenFacing.INTO_ROOM,
                TokenConnection.OUTER_LEFT);
        assertBoxStair(sofa.actionAt('╚'), MaterialSlot.of("SOFA"), TokenFacing.TOWARD_WALL,
                TokenConnection.OUTER_LEFT);
        assertBoxStair(sofa.actionAt('╝'), MaterialSlot.of("SOFA"), TokenFacing.TOWARD_WALL,
                TokenConnection.OUTER_RIGHT);
        ComponentProfile.TokenAction sofaSlab = sofa.actionAt('■');
        assertEquals(ComponentProfile.TokenKind.SLAB, sofaSlab.kind());
        assertEquals(MaterialSlot.of("TEA_TABLE"), sofaSlab.slot());
        assertNull(sofaSlab.block());
        assertFalse(sofaSlab.top());
        assertNull(sofaSlab.connection());
        ComponentProfile.TokenAction sofaTopSlab = sofa.actionAt('□');
        assertEquals(ComponentProfile.TokenKind.SLAB, sofaTopSlab.kind());
        assertEquals(MaterialSlot.of("TEA_TABLE"), sofaTopSlab.slot());
        assertTrue(sofaTopSlab.top());
        assertEquals(List.of(0), sofa.wall().distance());
        assertEquals(List.of(WallSpec.CornerGap.exact(0), WallSpec.CornerGap.atLeast(2)),
                sofa.wall().corner(),
                "the short leg is either flush with the side wall or at least two cells away");
        assertEquals(WallSpec.CornerSide.START, sofa.wall().cornerSide(),
                "the L leg (col 0 side), not the far top-row end, measures the side wall");

        ComponentProfile dining = pack.furnitureTemplates().get("dining_table_set");
        assertEquals(List.of(1), dining.wall().distance());
        assertEquals(Integer.valueOf(0), dining.originRow());
        assertEquals(Integer.valueOf(1), dining.originColumn());
        assertEquals(Map.of(ComponentProfile.GlyphFamily.STAIR, MaterialSlot.of("CHAIR")),
                dining.glyphSlots());
        assertEquals(5, dining.widths().get(0).width());
        assertEquals(6, dining.widths().get(0).sections().get(0).grid().size());
        assertEquals(List.of("~~~~~", "~↓↓↓~", "~TTT~", "~TTT~", "~↑↑↑~", "~~~~~"),
                dining.widths().get(0).sections().get(0).grid());
        assertEquals(List.of("~~~~", "~↓↓~", "~TT~", "~↑↑~", "~~~~"),
                dining.widths().get(1).sections().get(0).grid());
        assertEquals(4, dining.widths().get(1).width());
        for (ComponentProfile.WidthProfile variant : dining.widths()) {
            List<String> grid = variant.sections().get(0).grid();
            assertTrue(grid.get(0).chars().allMatch(ch -> ch == '~')
                            && grid.get(grid.size() - 1).chars().allMatch(ch -> ch == '~'),
                    "each dining variant keeps an AIR row at both ends");
            for (String row : grid) {
                assertTrue(row.startsWith("~") && row.endsWith("~"),
                        "each dining row keeps AIR on both sides");
            }
        }
        ComponentProfile.TokenAction table = dining.actionAt('T');
        assertEquals(ComponentProfile.TokenKind.MATERIAL, table.kind());
        assertEquals(MaterialSlot.of("TABLE"), table.slot());
        assertNull(table.block());
        assertEquals(TokenFacing.INTO_ROOM, table.facing());
        assertEquals(Map.of("bottom", "true", "distance", "0", "waterlogged", "false"),
                table.properties());
        // Chairs on the room side face the table (INTO_ROOM); the far row faces
        // the wall (TOWARD_WALL) and is still a bottom stair.
        ComponentProfile.TokenAction frontChair = dining.actionAt('↓');
        assertEquals(ComponentProfile.TokenKind.STAIR, frontChair.kind());
        assertEquals(MaterialSlot.of("CHAIR"), frontChair.slot());
        assertEquals(TokenFacing.INTO_ROOM, frontChair.facing());
        assertFalse(frontChair.top());
        ComponentProfile.TokenAction backChair = dining.actionAt('↑');
        assertEquals(MaterialSlot.of("CHAIR"), backChair.slot());
        assertEquals(TokenFacing.TOWARD_WALL, backChair.facing());
        assertFalse(backChair.top());

        ComponentProfile desk = pack.furnitureTemplates().get("desk_set");
        // The shipped desk template now offers a 3-wide and a 2-wide variant,
        // each with a second shelf row (B=BOOKSHELF, optional L=TABLE_LAMP) above the desk.
        assertEquals(3, desk.widths().get(0).width());
        assertEquals(2, desk.widths().get(0).sections().size());
        assertEquals(List.of("DDD", ".↑."), desk.widths().get(0).sections().get(0).grid());
        assertEquals(List.of("L.B", "..."), desk.widths().get(0).sections().get(1).grid());
        assertEquals(2, desk.widths().get(1).width());
        assertEquals(2, desk.widths().get(1).sections().size());
        assertEquals(List.of("DD", ".↑"), desk.widths().get(1).sections().get(0).grid());
        assertEquals(List.of("LB", ".."), desk.widths().get(1).sections().get(1).grid());
        assertEquals(Integer.valueOf(0), desk.originRow());
        assertEquals(Integer.valueOf(0), desk.originColumn());
        assertEquals(Map.of(ComponentProfile.GlyphFamily.STAIR, MaterialSlot.of("CHAIR")),
                desk.glyphSlots());
        ComponentProfile.TokenAction deskTop = desk.actionAt('D');
        assertEquals(ComponentProfile.TokenKind.MATERIAL, deskTop.kind());
        assertEquals(MaterialSlot.of("TABLE"), deskTop.slot());
        assertNull(deskTop.block());
        assertEquals(TokenFacing.INTO_ROOM, deskTop.facing());
        assertEquals(Map.of("bottom", "true", "distance", "0", "waterlogged", "false"),
                deskTop.properties());
        ComponentProfile.TokenAction deskChair = desk.actionAt('↑');
        assertEquals(ComponentProfile.TokenKind.STAIR, deskChair.kind());
        assertEquals(MaterialSlot.of("CHAIR"), deskChair.slot());
        assertEquals(TokenFacing.TOWARD_WALL, deskChair.facing());
        assertFalse(deskChair.top());
        ComponentProfile.TokenAction deskShelf = desk.actionAt('B');
        assertEquals(ComponentProfile.TokenKind.MATERIAL, deskShelf.kind());
        assertEquals(MaterialSlot.of("LARGE_SHELVES"), deskShelf.slot());
        assertNull(deskShelf.block());
        assertEquals(TokenFacing.INTO_ROOM, deskShelf.facing());
        assertTrue(deskShelf.properties().isEmpty());
        ComponentProfile.TokenAction deskLamp = desk.actionAt('L');
        assertEquals(ComponentProfile.TokenKind.MATERIAL, deskLamp.kind());
        assertEquals(MaterialSlot.of("TABLE_LAMP"), deskLamp.slot());
        assertTrue(deskLamp.chance() > 0, "the optional desk lamp is sampled per placement");
        assertEquals(Map.of("hanging", "false"), deskLamp.properties());
    }

    private static void assertBoxStair(
            ComponentProfile.TokenAction action,
            MaterialSlot slot,
            TokenFacing facing,
            TokenConnection connection) {
        assertEquals(ComponentProfile.TokenKind.STAIR, action.kind());
        assertEquals(slot, action.slot());
        assertNull(action.block(), "box glyphs read their block through glyphSlots");
        assertEquals(facing, action.facing());
        assertEquals(connection, action.connection());
        assertEquals("BOTTOM", action.half());
        assertFalse(action.top());
        assertNull(action.shape(), "the connection names the stair shape");
        assertTrue(action.properties().isEmpty());
    }

    @Test
    void houseRoomsReferenceThePresetTemplatesOnBothFloors() {
        BuildingConfig house = ConfigLoader.loadBundledBuilding("house");
        assertTrue(house.roomRules("living").containsKey("sofa_set"));
        assertTrue(house.roomRules("dining").containsKey("dining_table_set"));
        assertTrue(house.roomRules("bedroom").containsKey("bed_set"));
        assertTrue(house.roomRules("bedroom_2").containsKey("bed_set"));
        assertFalse(house.roomRules("study").containsKey("desk_set"),
                "study desks now come from weighted bookcase layouts");
        assertTrue(house.roomRules("upper_bedroom").containsKey("bed_set"));
        assertTrue(house.roomRules("upper_bedroom_2").containsKey("bed_set"));
        assertFalse(house.roomRules("upper_study").containsKey("desk_set"));
        for (String room : List.of("study", "upper_study")) {
            assertEquals(100, house.roomRules(room).get("bookcase").chance());
        }
        for (String room : List.of("bedroom", "bedroom_2", "upper_bedroom",
                "upper_bedroom_2")) {
            assertEquals(35, house.roomRules(room).get("bookcase").chance(),
                    room + " adds bookcases behind the wardrobe as a secondary chance");
            assertEquals(100, house.roomRules(room).get("wardrobe").chance());
        }
        ComponentRuleResolver.ResolvedRule upperBed =
                ComponentRuleResolver.resolve(house, "bed_set", "upper_bedroom", 0, 2);
        assertTrue(upperBed.enabled());
        assertEquals(1, upperBed.count().max());
        assertFalse(ComponentRuleResolver.resolve(
                house, "bed_set", "upper_bathroom", 0, 2).enabled());
    }

    @Test
    void templatesShareOneFormatAndValidateStrictly() {
        ComponentProfile furniture = ConfigLoader.parseComponentProfile("""
                {"id":"my_piece","kind":"furniture","placement":{"type":"room"},
                 "origin":[0,1],"wall":{"distance":[1,0]},
                 "tokens":{
                   "T":{"kind":"MATERIAL","facing":"INTO_ROOM",
                     "block":{"candidates":[
                       {"tag":"another_furniture:tables"},
                       {"id":"minecraft:scaffolding","weight":2}],
                       "fallback":"minecraft:scaffolding"},
                     "properties":{"bottom":"true"}},
                   "C":{"kind":"STAIR","facing":"TOWARD_WALL","connection":"LEFT",
                     "block":{"candidates":[{"id":"minecraft:oak_stairs"}]}}},
                 "widths":[{"width":2,"sections":[
                   {"anchors":["STOREY_1","STOREY_2"],"offset":1,"grid":["TC","CT"]}]}]}
                """);
        assertEquals(ComponentProfile.TemplateKind.FURNITURE, furniture.kind());
        assertEquals("room", furniture.placement());
        assertEquals(List.of(1, 0), furniture.wall().distance());
        assertEquals(2, furniture.actionAt('T').block().candidates().size());
        assertEquals("minecraft:scaffolding", furniture.actionAt('T').block().fallback());
        assertEquals(TokenConnection.LEFT, furniture.actionAt('C').connection());
        assertEquals(TokenFacing.TOWARD_WALL, furniture.actionAt('C').facing());

        // The old wallLine field is gone: the unified wall config carries line.
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(
                "{\"id\":\"x\",\"wallLine\":2,\"tokens\":{\"#\":\"WALL\"},"
                        + "\"widths\":[{\"width\":3,\"sections\":["
                        + "{\"anchors\":[\"STOREY_1\"],\"grid\":[\"###\"]}]}]}"));
        // Unknown placement types are rejected at load time.
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(
                "{\"id\":\"x\",\"kind\":\"furniture\",\"placement\":{\"type\":\"nope\"},"
                        + "\"tokens\":{\"T\":{\"kind\":\"MATERIAL\","
                        + "\"block\":{\"id\":\"minecraft:stone\"}}},"
                        + "\"widths\":[{\"width\":1,\"sections\":["
                        + "{\"anchors\":[\"STOREY_1\"],\"offset\":1,\"grid\":[\"T\"]}]}]}"));
        // Furniture templates cannot replace existing cells or clear blocks.
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(
                "{\"id\":\"x\",\"kind\":\"furniture\","
                        + "\"tokens\":{\"T\":{\"kind\":\"MATERIAL\","
                        + "\"block\":{\"id\":\"minecraft:stone\"}}},"
                        + "\"replaceModes\":{\"T\":2},"
                        + "\"widths\":[{\"width\":1,\"sections\":["
                        + "{\"anchors\":[\"STOREY_1\"],\"offset\":1,\"grid\":[\"T\"]}]}]}"));
        // AIR is an accepted empty placeholder in room templates; DOOR is not.
        ComponentProfile airPlaceholder = ConfigLoader.parseComponentProfile(
                "{\"id\":\"x\",\"kind\":\"furniture\",\"tokens\":{\"~\":\"AIR\"},"
                        + "\"widths\":[{\"width\":1,\"sections\":["
                        + "{\"anchors\":[\"STOREY_1\"],\"offset\":1,\"grid\":[\"~\"]}]}]}");
        assertEquals(ComponentProfile.TokenKind.AIR, airPlaceholder.actionAt('~').kind());
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(
                "{\"id\":\"x\",\"kind\":\"furniture\",\"tokens\":{\"D\":{\"kind\":\"DOOR\","
                        + "\"slot\":\"DOOR\",\"half\":\"LOWER\",\"hinge\":\"LEFT\"}},"
                        + "\"widths\":[{\"width\":1,\"sections\":["
                        + "{\"anchors\":[\"STOREY_1\"],\"offset\":1,\"grid\":[\"D\"]}]}]}"));
        // A component template keeps wall.line; wall distance/corner is furniture-only.
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(
                "{\"id\":\"x\",\"wall\":{\"line\":2,\"distance\":[0]},"
                        + "\"tokens\":{\"#\":\"WALL\"},"
                        + "\"widths\":[{\"width\":3,\"sections\":["
                        + "{\"anchors\":[\"STOREY_1\"],\"grid\":[\"###\"]}]}]}"));
        // cornerSide picks which end of the grid measures the side wall.
        ComponentProfile sideWall = ConfigLoader.parseComponentProfile(
                "{\"id\":\"x\",\"kind\":\"furniture\","
                        + "\"wall\":{\"distance\":[0],\"corner\":[0],\"cornerSide\":\"start\"},"
                        + "\"tokens\":{\"T\":{\"kind\":\"MATERIAL\","
                        + "\"block\":{\"id\":\"minecraft:stone\"}}},"
                        + "\"widths\":[{\"width\":1,\"sections\":["
                        + "{\"anchors\":[\"STOREY_1\"],\"offset\":1,\"grid\":[\"T\"]}]}]}");
        assertEquals(WallSpec.CornerSide.START, sideWall.wall().cornerSide());
        // corner accepts an exact gap number or an open-ended minimum "N+".
        ComponentProfile gapWall = ConfigLoader.parseComponentProfile(
                "{\"id\":\"x\",\"kind\":\"furniture\","
                + "\"wall\":{\"distance\":[0],\"corner\":[0,\"2+\"],\"cornerSide\":\"start\"},"
                + "\"tokens\":{\"T\":{\"kind\":\"MATERIAL\","
                + "\"block\":{\"id\":\"minecraft:stone\"}}},"
                + "\"widths\":[{\"width\":1,\"sections\":["
                + "{\"anchors\":[\"STOREY_1\"],\"offset\":1,\"grid\":[\"T\"]}]}]}");
        assertEquals(List.of(WallSpec.CornerGap.exact(0), WallSpec.CornerGap.atLeast(2)),
                gapWall.wall().corner());
        WallSpec.CornerGap flush = gapWall.wall().corner().get(0);
        WallSpec.CornerGap spaced = gapWall.wall().corner().get(1);
        assertTrue(flush.matches(0));
        assertFalse(flush.matches(1), "the exact zero gap only accepts flush contact");
        assertFalse(spaced.matches(1), "a one-cell passage is excluded");
        assertTrue(spaced.matches(2));
        assertTrue(spaced.matches(5), "an open-ended minimum accepts larger gaps");
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(
                "{\"id\":\"x\",\"kind\":\"furniture\","
                + "\"wall\":{\"distance\":[0],\"corner\":[\"2\"]},"
                + "\"tokens\":{\"T\":{\"kind\":\"MATERIAL\","
                + "\"block\":{\"id\":\"minecraft:stone\"}}},"
                + "\"widths\":[{\"width\":1,\"sections\":["
                + "{\"anchors\":[\"STOREY_1\"],\"offset\":1,\"grid\":[\"T\"]}]}]}"),
                "a minimum must use the 'N+' form");
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(
                "{\"id\":\"x\",\"kind\":\"furniture\","
                + "\"wall\":{\"distance\":[0],\"corner\":[-1]},"
                + "\"tokens\":{\"T\":{\"kind\":\"MATERIAL\","
                + "\"block\":{\"id\":\"minecraft:stone\"}}},"
                + "\"widths\":[{\"width\":1,\"sections\":["
                + "{\"anchors\":[\"STOREY_1\"],\"offset\":1,\"grid\":[\"T\"]}]}]}"),
                "a negative corner gap is invalid");
        // A narrow fallback may be thinner than the origin column: the room
        // planner clamps the origin to that variant's last column instead of
        // rejecting the whole template.
        ComponentProfile narrow = ConfigLoader.parseComponentProfile(
                "{\"id\":\"x\",\"kind\":\"furniture\",\"origin\":[0,1],"
                        + "\"wall\":{\"distance\":[0]},"
                        + "\"tokens\":{\"T\":{\"kind\":\"MATERIAL\","
                        + "\"block\":{\"id\":\"minecraft:stone\"}}},"
                        + "\"widths\":[{\"width\":3,\"sections\":[{\"anchors\":[\"STOREY_1\"],"
                        + "\"offset\":1,\"grid\":[\"TTT\"]}]},"
                        + "{\"width\":1,\"sections\":[{\"anchors\":[\"STOREY_1\"],"
                        + "\"offset\":1,\"grid\":[\"T\"]}]}]}");
        assertEquals(Integer.valueOf(1), narrow.originColumn());
        assertEquals(2, narrow.widths().size());
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(
                "{\"id\":\"x\",\"kind\":\"furniture\",\"origin\":[0,3],"
                        + "\"wall\":{\"distance\":[0]},"
                        + "\"tokens\":{\"T\":{\"kind\":\"MATERIAL\","
                        + "\"block\":{\"id\":\"minecraft:stone\"}}},"
                        + "\"widths\":[{\"width\":3,\"sections\":[{\"anchors\":[\"STOREY_1\"],"
                        + "\"offset\":1,\"grid\":[\"TTT\"]}]}]}"),
                "origin col beyond every width is still rejected");
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(
                "{\"id\":\"x\",\"kind\":\"furniture\","
                        + "\"wall\":{\"distance\":[0],\"cornerSide\":\"start\"},"
                        + "\"tokens\":{\"T\":{\"kind\":\"MATERIAL\","
                        + "\"block\":{\"id\":\"minecraft:stone\"}}},"
                        + "\"widths\":[{\"width\":1,\"sections\":["
                        + "{\"anchors\":[\"STOREY_1\"],\"offset\":1,\"grid\":[\"T\"]}]}]}"),
                "cornerSide needs a non-empty corner list");
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(
                "{\"id\":\"x\",\"kind\":\"furniture\","
                        + "\"wall\":{\"distance\":[0],\"corner\":[0],\"cornerSide\":\"left\"},"
                        + "\"tokens\":{\"T\":{\"kind\":\"MATERIAL\","
                        + "\"block\":{\"id\":\"minecraft:stone\"}}},"
                        + "\"widths\":[{\"width\":1,\"sections\":["
                        + "{\"anchors\":[\"STOREY_1\"],\"offset\":1,\"grid\":[\"T\"]}]}]}"));
    }

    @Test
    void blockSelectorsUseAvailableCandidatesThenFallback() {
        BlockCatalog withFurniture = new BlockCatalog() {
            @Override
            public boolean available(String blockId) {
                return blockId.startsWith("minecraft:")
                        || blockId.startsWith("another_furniture:");
            }

            @Override
            public List<String> tagIds(String tag) {
                return switch (tag) {
                    case "another_furniture:chairs" -> List.of("another_furniture:oak_chair");
                    case "another_furniture:curtains" -> List.of("another_furniture:white_curtain");
                    default -> List.of();
                };
            }
        };
        BlockSelector tagged = new BlockSelector(
                List.of(BlockSelector.Candidate.tag("another_furniture:chairs", 1)),
                "minecraft:birch_stairs");
        assertEquals("minecraft:birch_stairs",
                tagged.resolve(VanillaMaterialTags.DEFAULT, 1L));
        assertEquals("another_furniture:oak_chair", tagged.resolve(withFurniture, 1L));

        BlockSelector mixed = new BlockSelector(List.of(
                BlockSelector.Candidate.ids(List.of("another_furniture:oak_chair",
                        BlockSelector.FALLBACK_PLACEHOLDER), 1),
                BlockSelector.Candidate.tag("another_furniture:chairs", 3)),
                "minecraft:birch_stairs");
        for (long seed = 0; seed < 16; seed++) {
            String pick = mixed.resolve(VanillaMaterialTags.DEFAULT, seed);
            assertTrue(pick.equals("minecraft:birch_stairs"),
                    "without the mod every seed falls back, got " + pick);
        }
        BlockSelector noFallback = new BlockSelector(
                List.of(BlockSelector.Candidate.tag("another_furniture:curtains", 1)), null);
        assertNull(noFallback.resolve(VanillaMaterialTags.DEFAULT, 3L),
                "a mod-only token is omitted without the mod");
        assertEquals("another_furniture:white_curtain",
                noFallback.resolve(withFurniture, 3L));
        assertThrows(ConfigException.class, () -> new BlockSelector(
                List.of(BlockSelector.Candidate.fallback(1)), null));
    }

    @Test
    void roomTemplatesCanUseGlyphSlotsForStairsAndSlabs() {
        ComponentProfile booth = ConfigLoader.parseComponentProfile("""
                {"id":"booth","kind":"furniture","placement":{"type":"room"},
                 "origin":[0,1],"wall":{"distance":[0]},
                 "glyphSlots":{"STAIR":"STAIRS","SLAB":"SLAB"},
                 "tokens":{},
                 "widths":[{"width":3,"sections":[
                   {"anchors":["STOREY_1","STOREY_2"],"offset":1,"grid":["↓↓↓"]},
                   {"anchors":["STOREY_1","STOREY_2"],"offset":2,"grid":["⇑⇑■"]}]}]}
                """);
        ComponentProfile.TokenAction seat = booth.actionAt('↓');
        assertEquals(ComponentProfile.TokenKind.STAIR, seat.kind());
        assertEquals(MaterialSlot.STAIRS, seat.slot(), "glyph path reads the glyphSlots slot");
        assertNull(seat.block(), "glyphs have no per-token block selector");
        assertEquals(TokenFacing.INTO_ROOM, seat.facing(), "seat faces the room");
        assertFalse(seat.top());
        ComponentProfile.TokenAction back = booth.actionAt('⇑');
        assertEquals(ComponentProfile.TokenKind.STAIR, back.kind());
        assertEquals(MaterialSlot.STAIRS, back.slot());
        assertEquals(TokenFacing.INTO_ROOM, back.facing(),
                "the arrow direction stays the semantic front; the inverted stair flips only its glyph side");
        assertTrue(back.top());
        ComponentProfile.TokenAction slab = booth.actionAt('■');
        assertEquals(ComponentProfile.TokenKind.SLAB, slab.kind());
        assertEquals(MaterialSlot.SLAB, slab.slot());
        assertFalse(slab.top());
        // An explicit token mapping overrides the built-in glyph, so the same
        // grid character can carry a block selector / connection when needed.
        ComponentProfile overridden = ConfigLoader.parseComponentProfile("""
                {"id":"booth_af","kind":"furniture","placement":{"type":"room"},
                 "origin":[0,1],"wall":{"distance":[0]},
                 "tokens":{"↓":{"kind":"STAIR","facing":"INTO_ROOM",
                   "connection":"MIDDLE",
                   "block":{"candidates":[{"tag":"another_furniture:sofas"}],
                            "fallback":"minecraft:birch_stairs"}}},
                 "widths":[{"width":3,"sections":[
                   {"anchors":["STOREY_1","STOREY_2"],"offset":1,"grid":["↓↓↓"]}]}]}
                """);
        ComponentProfile.TokenAction explicit = overridden.actionAt('↓');
        assertEquals(TokenConnection.MIDDLE, explicit.connection());
        assertEquals("another_furniture:sofas",
                explicit.block().candidates().get(0).tag());
        assertEquals("minecraft:birch_stairs",
                explicit.block().resolve(VanillaMaterialTags.DEFAULT, 1L));
        // A retired triangle character is no longer a valid glyph at use time.
        ComponentProfile oldGlyph = ConfigLoader.parseComponentProfile(
                "{\"id\":\"old_glyph\",\"kind\":\"furniture\",\"placement\":{\"type\":\"room\"},"
                        + "\"tokens\":{},\"widths\":[{\"width\":3,\"sections\":["
                        + "{\"anchors\":[\"STOREY_1\"],\"offset\":1,\"grid\":[\"▼▼▼\"]}]}]}");
        assertThrows(ConfigException.class, () -> oldGlyph.actionAt('▼'));
        assertThrows(ConfigException.class, () -> oldGlyph.actionAt('▽'));
    }

    @Test
    void sizeVariantsGateOnRoomAreaAndKeepWidthFallbackOrder() {
        ComponentProfile sizes = ConfigLoader.parseComponentProfile("""
                {"id":"sizes","kind":"furniture","placement":{"type":"room"},
                 "origin":[0,1],"wall":{"distance":[0]},
                 "tokens":{"T":{"kind":"MATERIAL","block":{"id":"minecraft:scaffolding"}}},
                 "widths":[
                   {"width":5,"roomArea":{"min":40},
                    "sections":[{"anchors":["STOREY_1","STOREY_2"],"offset":1,
                                 "grid":["TTTTT","TTTTT"]}]},
                   {"width":4,"roomArea":{"min":20,"max":39},
                    "sections":[{"anchors":["STOREY_1","STOREY_2"],"offset":1,
                                 "grid":["TTTT","TTTT"]}]},
                   {"width":3,
                    "sections":[{"anchors":["STOREY_1","STOREY_2"],"offset":1,
                                 "grid":["TTT","TTT"]}]}
                 ]}
                """);
        assertEquals(3, sizes.widths().size());
        ComponentProfile.WidthProfile large = sizes.widths().get(0);
        assertTrue(large.acceptsArea(40));
        assertFalse(large.acceptsArea(39));
        ComponentProfile.WidthProfile medium = sizes.widths().get(1);
        assertTrue(medium.acceptsArea(20));
        assertTrue(medium.acceptsArea(39));
        assertFalse(medium.acceptsArea(19));
        ComponentProfile.WidthProfile small = sizes.widths().get(2);
        assertTrue(small.acceptsArea(1), "no roomArea means the fallback tier applies anywhere");
        // Declaration order remains the fallback order.
        assertEquals(5, large.width());
        assertEquals(4, medium.width());
        assertEquals(3, small.width());
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(
                "{\"id\":\"bad\",\"kind\":\"furniture\",\"tokens\":{},\"widths\":["
                        + "{\"width\":3,\"roomArea\":{\"min\":40,\"max\":10},"
                        + "\"sections\":[{\"anchors\":[\"STOREY_1\"],\"offset\":1,"
                        + "\"grid\":[\"TTT\",\"TTT\"]}]}]}"));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(
                "{\"id\":\"bad\",\"kind\":\"furniture\",\"tokens\":{},\"widths\":["
                        + "{\"width\":3,\"roomArea\":{\"min\":-1},"
                        + "\"sections\":[{\"anchors\":[\"STOREY_1\"],\"offset\":1,"
                        + "\"grid\":[\"TTT\",\"TTT\"]}]}]}"));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(
                "{\"id\":\"bad\",\"kind\":\"furniture\",\"tokens\":{},\"widths\":["
                        + "{\"width\":3,\"roomArea\":{},"
                        + "\"sections\":[{\"anchors\":[\"STOREY_1\"],\"offset\":1,"
                        + "\"grid\":[\"TTT\",\"TTT\"]}]}]}"));
    }

    @Test
    void stateMappingsRewriteModBlockStatesAndCanMapValues() {
        StateMappings mappings = ConfigLoader.loadBundledStateMappings();
        assertFalse(mappings.isEmpty());
        Map<String, StateMappings.Value> chair = mappings.match("another_furniture:oak_chair");
        assertNotNull(chair);
        assertEquals(Map.of("facing", "south", "tucked", "false", "variant", "1"),
                StateMappings.evaluate("another_furniture:oak_chair", chair,
                        Map.of("facing", "south")));
        assertThrows(ConfigException.class, () -> StateMappings.evaluate(
                "another_furniture:oak_chair", chair, Map.of()));
        Map<String, StateMappings.Value> curtain =
                mappings.match("another_furniture:white_curtain");
        assertNotNull(curtain);
        assertEquals(Map.of("facing", "south", "vertical", "up", "horizontal", "left",
                        "open", "true"),
                StateMappings.evaluate("another_furniture:white_curtain", curtain,
                        Map.of("facing", "south", "half", "top", "connection", "left")));
        Map<String, StateMappings.Value> sofa = mappings.match("another_furniture:white_sofa");
        assertNotNull(sofa);
        // Another Furniture uses the token's semantic facing and connection names
        // verbatim: no inversion like the vanilla stair fallback.
        assertEquals(Map.of("facing", "east", "type", "inner_right"),
                StateMappings.evaluate("another_furniture:white_sofa", sofa,
                        Map.of("facing", "east", "connection", "inner_right")));
        assertEquals("outer_left", StateMappings.tryEvaluate(
                "another_furniture:white_sofa", sofa,
                Map.of("facing", "east", "connection", "outer_left")).get("type"),
                "Another Furniture supports both outer-corner types");
        assertThrows(ConfigException.class, () -> StateMappings.evaluate(
                "another_furniture:white_sofa", sofa, Map.of("facing", "east")),
                "a sofa mapping without $connection must fail instead of guessing a type");
        Map<String, StateMappings.Value> couch = mappings.match("mcwfurnitures:white_couch");
        assertNotNull(couch);
        // MCW's block facing is rotated counter-clockwise from the semantic seat
        // direction, and its left/right names are reversed from AF connections.
        assertEquals(Map.of("facing", "north", "shape", "right_corner"),
                StateMappings.evaluate("mcwfurnitures:white_couch", couch,
                        Map.of("facing", "east", "connection", "inner_right")));
        Map<String, String> expected = Map.of(
                "single", "single", "middle", "middle", "left", "right", "right", "left",
                "inner_left", "left_corner", "inner_right", "right_corner");
        for (Map.Entry<String, String> entry : expected.entrySet()) {
            assertEquals(Map.of("facing", "east", "shape", entry.getValue()),
                    StateMappings.tryEvaluate("mcwfurnitures:white_couch", couch,
                            Map.of("facing", "south", "connection", entry.getKey())),
                    "MCW shape for " + entry.getKey());
        }
        assertNull(StateMappings.tryEvaluate("mcwfurnitures:white_couch", couch,
                        Map.of("facing", "east", "connection", "outer_left")),
                "an unsupported MCW corner must be distinguishable from a broken mapping");
        assertThrows(ConfigException.class, () -> StateMappings.evaluate(
                "mcwfurnitures:white_couch", couch,
                Map.of("facing", "east", "connection", "outer_left")));
        assertThrows(ConfigException.class, () -> StateMappings.tryEvaluate(
                "mcwfurnitures:white_couch", couch, Map.of("facing", "east")),
                "omitting the required variable is still a configuration error");
        // MCW furniture added by the current common slots exposes different
        // property sets than AF/FD; the bundled mappings follow the installed
        // 3.4.1 blockstates so planning states validate before world writes.
        assertEquals(Map.of("facing", "south"), StateMappings.evaluate(
                "mcwfurnitures:oak_chair",
                mappings.match("mcwfurnitures:oak_chair"),
                Map.of("facing", "south")));
        // Tall/wide MCW furniture is placed with player direction rotated
        // clockwise, i.e. the blockstate facing is the semantic front rotated
        // counter-clockwise. Counters use the player direction verbatim, which
        // is opposite the semantic into-room front. Desks encode only the axis.
        Map<String, String> rotatedCounterClockwise = Map.of(
                "north", "west", "east", "north", "south", "east", "west", "south");
        Map<String, String> opposite = Map.of(
                "north", "south", "east", "west", "south", "north", "west", "east");
        Map<String, String> deskAxis = Map.of(
                "north", "east", "east", "north", "south", "east", "west", "north");
        for (String id : List.of("mcwfurnitures:oak_wardrobe",
                "mcwfurnitures:oak_modern_wardrobe", "mcwfurnitures:oak_double_wardrobe",
                "mcwfurnitures:oak_bookshelf", "mcwfurnitures:oak_bookshelf_cupboard",
                "mcwfurnitures:oak_drawer")) {
            for (Map.Entry<String, String> front : rotatedCounterClockwise.entrySet()) {
                Map<String, String> state = StateMappings.evaluate(id, mappings.match(id),
                        Map.of("facing", front.getKey(), "connection", "single"));
                assertEquals(front.getValue(), state.get("facing"), id + " front " + front.getKey());
            }
        }
        for (String id : List.of("mcwfurnitures:oak_counter",
                "mcwfurnitures:oak_drawer_counter",
                "mcwfurnitures:oak_double_drawer_counter")) {
            for (Map.Entry<String, String> front : opposite.entrySet()) {
                Map<String, String> state = StateMappings.evaluate(id, mappings.match(id),
                        Map.of("facing", front.getKey()));
                assertEquals(front.getValue(), state.get("facing"), id + " front " + front.getKey());
            }
        }
        for (Map.Entry<String, String> front : deskAxis.entrySet()) {
            assertEquals(front.getValue(), StateMappings.evaluate(
                    "mcwfurnitures:oak_desk", mappings.match("mcwfurnitures:oak_desk"),
                    Map.of("facing", front.getKey())).get("facing"),
                    "desk axis for " + front.getKey());
        }
        assertEquals(Map.of("facing", "east", "connection", "single"), StateMappings.evaluate(
                "mcwfurnitures:oak_desk", mappings.match("mcwfurnitures:oak_desk"),
                Map.of("facing", "south")));
        assertEquals(Map.of("facing", "north", "connection", "single"), StateMappings.evaluate(
                "mcwfurnitures:oak_desk", mappings.match("mcwfurnitures:oak_desk"),
                Map.of("facing", "east")));
        assertEquals(Map.of("facing", "east", "connection", "single"), StateMappings.evaluate(
                "mcwfurnitures:stripped_oak_drawer",
                mappings.match("mcwfurnitures:stripped_oak_drawer"),
                Map.of("facing", "south", "connection", "single")));
        assertEquals(Map.of("north", "false", "east", "false", "south", "false", "west", "false"),
                StateMappings.evaluate("mcwfurnitures:oak_table",
                        mappings.match("mcwfurnitures:oak_table"), Map.of()));
        assertEquals(Map.of(), StateMappings.evaluate(
                "mcwfurnitures:oak_stool_chair",
                mappings.match("mcwfurnitures:oak_stool_chair"), Map.of()));
        assertEquals(Map.of(), StateMappings.evaluate(
                "minecraft:composter", mappings.match("minecraft:composter"), Map.of()));
        assertNull(mappings.match("minecraft:birch_stairs"),
                "vanilla blocks keep the default vanilla state");
        StateMappings parsed = ConfigLoader.parseStateMappings(
                "{\"mappings\":{\"a:*_b\":{\"x\":\"$missing\"}}}");
        assertNotNull(parsed.match("a:1_b"));
        assertThrows(ConfigException.class, () -> StateMappings.evaluate(
                "a:1_b", parsed.match("a:1_b"), Map.of()));
    }
}
