package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.ConfigLoader;
import com.buildgen.config.StateMappings;
import com.buildgen.config.TokenConnection;
import com.buildgen.config.TokenFacing;
import com.buildgen.csg.CsgBuilding;
import com.buildgen.geom.CellSet;
import com.buildgen.style.BlockCatalog;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.MaterialScope;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.PlainsStyleProfile;
import com.buildgen.style.StylePack;
import com.buildgen.style.VanillaMaterialTags;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** Unified component layer tables over real storeys and indexed roof surfaces. */
class ComponentProfileRendererTest {
    private static final Direction NORTH = Direction.NORTH;
    private static final MaterialPalette PALETTE =
            MaterialResolver.resolve(new PlainsStyleProfile(), 0L);
    private static final String OWNER = "component.profile_test";

    @Test
    void storeyRowsExpandActualHeightsAndNeverCopyAcrossStoreys() {
        for (int height : new int[] {4, 5, 7}) {
            ComponentProfile.SectionSpec base = section(ComponentProfile.Anchor.STOREY_1, 0, "A");
            ComponentProfile.SectionSpec middle = section(ComponentProfile.Anchor.STOREY_1, 2, "B");
            ComponentProfile.SectionSpec outside = section(
                    ComponentProfile.Anchor.STOREY_1, height, "X");
            ComponentProfile.SectionSpec upper = section(ComponentProfile.Anchor.STOREY_2, 1, "C");
            ComponentProfile.WidthProfile variant = new ComponentProfile.WidthProfile(
                    3, List.of(base, middle, outside, upper));

            Map<Integer, List<ComponentProfile.SectionSpec>> first = ComponentProfileRenderer.storeyRows(
                    variant, new ComponentPlacement.StoreySpan(
                            ComponentProfile.Anchor.STOREY_1, 10, 10 + height));
            assertEquals(height, first.size(), "1F height " + height);
            for (int y = 10; y < 10 + height; y++) {
                assertTrue(first.containsKey(y), "missing 1F row " + y);
                ComponentProfile.SectionSpec expected = y < 12 ? base : middle;
                assertEquals(List.of(expected), first.get(y), "1F row " + y);
            }
            assertFalse(first.containsKey(10 + height), "offset >= height must be skipped");
            assertFalse(first.values().stream().flatMap(List::stream).anyMatch(outside::equals));

            int upperFloor = 40;
            Map<Integer, List<ComponentProfile.SectionSpec>> second = ComponentProfileRenderer.storeyRows(
                    variant, new ComponentPlacement.StoreySpan(
                            ComponentProfile.Anchor.STOREY_2, upperFloor, upperFloor + height));
            assertEquals(height - 1, second.size(), "2F height " + height);
            assertFalse(second.containsKey(upperFloor), "1F's last row must not seed 2F");
            for (int y = upperFloor + 1; y < upperFloor + height; y++) {
                assertEquals(List.of(upper), second.get(y), "2F row " + y);
            }
        }
    }

    @Test
    void furnitureAndAnnexRowsShareCarryForwardUntilHighestAuthoredRow() {
        ComponentProfile.SectionSpec body = section(ComponentProfile.Anchor.STOREY_1, 1, "A");
        ComponentProfile.SectionSpec rim = section(ComponentProfile.Anchor.STOREY_1, 2, "B");
        ComponentProfile.SectionSpec top = section(ComponentProfile.Anchor.STOREY_1, 6, "Z");
        ComponentProfile.WidthProfile variant = new ComponentProfile.WidthProfile(
                1, List.of(body, rim, top));
        Map<Integer, List<ComponentProfile.SectionSpec>> rows =
                ComponentProfileRenderer.furnitureRows(variant, ComponentProfile.Anchor.STOREY_1);
        assertEquals(List.of(1, 2, 3, 4, 5, 6), List.copyOf(rows.keySet()));
        assertEquals(List.of(body), rows.get(1));
        for (int offset = 2; offset <= 5; offset++) {
            assertEquals(List.of(rim), rows.get(offset),
                    "missing offset " + offset + " repeats the previous authored row");
        }
        assertEquals(List.of(top), rows.get(6), "explicit top row replaces the carried row");
        assertFalse(rows.containsKey(0), "no row is invented below the first authored row");
        assertFalse(rows.containsKey(7), "nothing is carried past the highest authored row");
    }

    @Test
    void defaultAnchorsReachEveryOrdinaryStoreyButNeverRoofLayers() {
        ComponentProfile.SectionSpec everywhere = new ComponentProfile.SectionSpec(
                List.of(), 1, ComponentProfile.RoofHeightMode.PER_COLUMN,
                ComponentProfile.OffsetFrom.FLOOR, List.of("A"));
        assertTrue(everywhere.defaultsToAllStoreys());
        assertTrue(everywhere.appliesTo(ComponentProfile.Anchor.STOREY_1));
        assertTrue(everywhere.appliesTo(ComponentProfile.Anchor.STOREY_2));
        assertFalse(everywhere.appliesTo(ComponentProfile.Anchor.ROOF));
        assertFalse(everywhere.appliesTo(ComponentProfile.Anchor.ROOF_PLUS));
        ComponentProfile.WidthProfile variant = new ComponentProfile.WidthProfile(
                3, List.of(everywhere));
        Map<Integer, List<ComponentProfile.SectionSpec>> first = ComponentProfileRenderer.storeyRows(
                variant, new ComponentPlacement.StoreySpan(
                        ComponentProfile.Anchor.STOREY_1, 10, 15));
        Map<Integer, List<ComponentProfile.SectionSpec>> second = ComponentProfileRenderer.storeyRows(
                variant, new ComponentPlacement.StoreySpan(
                        ComponentProfile.Anchor.STOREY_2, 40, 45));
        assertEquals(List.of(everywhere), first.get(11));
        assertEquals(List.of(everywhere), first.get(14));
        assertEquals(List.of(everywhere), second.get(41));
        assertEquals(List.of(everywhere), second.get(44));
        assertFalse(first.containsKey(10), "offset 1 must not seed the floor row");
        assertFalse(second.containsKey(40), "the default scope copies only inside each storey");

        ComponentProfile.SectionSpec groundOnly = section(
                ComponentProfile.Anchor.STOREY_1, 1, "A");
        ComponentProfile.WidthProfile restricted = new ComponentProfile.WidthProfile(
                3, List.of(groundOnly));
        assertTrue(ComponentProfileRenderer.storeyRows(restricted,
                new ComponentPlacement.StoreySpan(
                        ComponentProfile.Anchor.STOREY_2, 40, 45)).isEmpty(),
                "an explicit storey restriction must still exclude other storeys");
    }

    @Test
    void perColumnRoofStaysBelowSurfaceAndPlusRowsSitOnAndAboveIt() {
        Fixture fixture = Fixture.create();
        ComponentPlacement placement = fixture.placement();
        int roofY = fixture.roofY;
        Integer[] surfaceOffsets = {3, 2, 1};
        ComponentContext context = fixture.context(surfaces(placement, roofY, surfaceOffsets), roofY);
        ComponentProfile profile = profile(
                Map.of(
                        '#', material(MaterialSlot.CHIMNEY_BRICK),
                        'P', material(MaterialSlot.CHIMNEY_FLOOR),
                        'Q', material(MaterialSlot.ATTIC_TRIM)),
                section(ComponentProfile.Anchor.ROOF, 0,
                        ComponentProfile.RoofHeightMode.PER_COLUMN, "###"),
                section(ComponentProfile.Anchor.ROOF_PLUS, 0,
                        ComponentProfile.RoofHeightMode.PER_COLUMN, "PPP"),
                section(ComponentProfile.Anchor.ROOF_PLUS, 1,
                        ComponentProfile.RoofHeightMode.PER_COLUMN, "QQQ"));

        Map<LocalPos, BlockIntent> added = byPosition(render(context, profile, placement, List.of()).added);
        assertEquals(12, added.size());
        for (int column = 0; column < 3; column++) {
            int surfaceY = roofY + surfaceOffsets[column];
            for (int y = roofY; y < surfaceY; y++) {
                assertEquals(PALETTE.require(MaterialSlot.CHIMNEY_BRICK),
                        added.get(pos(placement, context, column, y)).state(),
                        "ROOF must be strictly below the column surface");
            }
            assertEquals(PALETTE.require(MaterialSlot.CHIMNEY_FLOOR),
                    added.get(pos(placement, context, column, surfaceY)).state(),
                    "ROOF_PLUS0 belongs on the surface");
            assertEquals(PALETTE.require(MaterialSlot.ATTIC_TRIM),
                    added.get(pos(placement, context, column, surfaceY + 1)).state(),
                    "ROOF_PLUS1 belongs outside the surface");
            assertNull(added.get(pos(placement, context, column, surfaceY + 2)));
        }
    }

    @Test
    void footprintMaxUsesOneHighestSurfaceForTheWholeGrid() {
        Fixture fixture = Fixture.create();
        ComponentPlacement placement = fixture.placement();
        int roofY = fixture.roofY;
        int highest = roofY + 4;
        ComponentContext context = fixture.context(surfaces(placement, roofY, 1, 4, 2), roofY);
        ComponentProfile profile = profile(
                Map.of(
                        '#', material(MaterialSlot.CHIMNEY_BRICK),
                        'P', material(MaterialSlot.CHIMNEY_FLOOR)),
                section(ComponentProfile.Anchor.ROOF, 0,
                        ComponentProfile.RoofHeightMode.FOOTPRINT_MAX, "###"),
                section(ComponentProfile.Anchor.ROOF_PLUS, 0,
                        ComponentProfile.RoofHeightMode.FOOTPRINT_MAX, "PPP"));

        Map<LocalPos, BlockIntent> added = byPosition(render(context, profile, placement, List.of()).added);
        assertEquals(15, added.size());
        for (int column = 0; column < 3; column++) {
            for (int y = roofY; y < highest; y++) {
                assertEquals(PALETTE.require(MaterialSlot.CHIMNEY_BRICK),
                        added.get(pos(placement, context, column, y)).state(),
                        "all columns share the footprint maximum, including above lower surfaces");
            }
            assertEquals(PALETTE.require(MaterialSlot.CHIMNEY_FLOOR),
                    added.get(pos(placement, context, column, highest)).state());
        }
    }

    @Test
    void topOriginCountsDownFromTheHighestUsableRow() {
        Fixture fixture = Fixture.create();
        ComponentPlacement placement = fixture.placement();
        ComponentContext context = fixture.context(Map.of(), fixture.roofY);
        int top = placement.storeys().get(0).ceilingY() - 1;
        ComponentProfile profile = profile(
                Map.of(
                        '#', material(MaterialSlot.WALL),
                        'F', material(MaterialSlot.FENCE),
                        'T', material(MaterialSlot.ATTIC_TRIM)),
                sectionTop(ComponentProfile.Anchor.STOREY_1, 0, "#"),
                sectionTop(ComponentProfile.Anchor.STOREY_1, 1, "F"),
                sectionTop(ComponentProfile.Anchor.STOREY_1, 2, "T"));

        Map<LocalPos, BlockIntent> added =
                byPosition(render(context, profile, placement, List.of()).added);
        assertEquals(3, added.size());
        assertEquals(PALETTE.wall(), added.get(pos(placement, context, 1, top)).state());
        assertEquals(PALETTE.fence(), added.get(pos(placement, context, 1, top - 1)).state());
        assertEquals(PALETTE.require(MaterialSlot.ATTIC_TRIM),
                added.get(pos(placement, context, 1, top - 2)).state());
        assertNull(added.get(pos(placement, context, 1, top - 3)),
                "rows below the last TOP section stay untouched");
    }

    @Test
    void evenWidthProfilesAreAcceptedAndAddressEveryColumn() {
        Fixture fixture = Fixture.create();
        ComponentContext context = fixture.context(Map.of(), fixture.roofY);
        ComponentPlacement placement = new ComponentPlacement(
                fixture.placement().room(), 0, 0, NORTH, NORTH,
                4, fixture.placement().storeys(), false);
        int topOffset = placement.storeys().get(0).height() - 1;
        ComponentProfile profile = new ComponentProfile(
                "even_width_test",
                Map.of('#', material(MaterialSlot.WALL)),
                Map.of(),
                List.of(new ComponentProfile.WidthProfile(
                        4, List.of(section(
                                ComponentProfile.Anchor.STOREY_1, topOffset, "####")))));

        Map<LocalPos, BlockIntent> added =
                byPosition(render(context, profile, placement, List.of()).added);
        assertEquals(4, added.size());
        for (int column = 0; column < 4; column++) {
            int[] cell = placement.cell(0, column - 1);
            assertEquals(PALETTE.wall(),
                    added.get(new LocalPos(
                            cell[0], topOffset, cell[1] + HouseBlockPlanner.FORWARD_OFFSET))
                            .state(),
                    "column " + column);
        }
    }

    @Test
    void floorAndTopSectionsCanBeMixedInOneProfile() {
        Fixture fixture = Fixture.create();
        ComponentPlacement placement = fixture.placement();
        ComponentContext context = fixture.context(Map.of(), fixture.roofY);
        int top = placement.storeys().get(0).ceilingY() - 1;
        ComponentProfile profile = profile(
                Map.of(
                        'A', material(MaterialSlot.WALL),
                        'B', material(MaterialSlot.FENCE),
                        'C', material(MaterialSlot.ATTIC_TRIM)),
                section(ComponentProfile.Anchor.STOREY_1, 2, "A"),
                sectionTop(ComponentProfile.Anchor.STOREY_1, 0, "B"),
                sectionTop(ComponentProfile.Anchor.STOREY_1, 1, "C"));

        Map<LocalPos, BlockIntent> added =
                byPosition(render(context, profile, placement, List.of()).added);
        assertEquals(3, added.size());
        assertEquals(PALETTE.wall(), added.get(pos(placement, context, 1, top - 2)).state());
        assertEquals(PALETTE.require(MaterialSlot.ATTIC_TRIM),
                added.get(pos(placement, context, 1, top - 1)).state());
        assertEquals(PALETTE.fence(), added.get(pos(placement, context, 1, top)).state());
    }

    @Test
    void glassPaneTokenWritesExplicitWallPlaneConnections() {
        Fixture fixture = Fixture.create();
        ComponentPlacement placement = fixture.placement();
        ComponentContext context = fixture.context(Map.of(), fixture.roofY);
        ComponentProfile profile = profile(
                Map.of('G', material(MaterialSlot.GLASS_PANE)),
                sectionTop(ComponentProfile.Anchor.STOREY_1, 0, "GGG"));

        Map<LocalPos, BlockIntent> added =
                byPosition(render(context, profile, placement, List.of()).added);
        assertEquals(3, added.size());
        for (BlockIntent pane : added.values()) {
            assertEquals("false", pane.state().property("waterlogged").orElseThrow());
            long connected = List.of("north", "east", "south", "west").stream()
                    .filter(side -> "true".equals(pane.state().property(side).orElse("false")))
                    .count();
            assertEquals(2, connected, "a pane connects along the wall face only");
        }
    }

    @Test
    void explicitTokenObjectsWriteStairsSlabsAndWaterloggedStates() {
        Fixture fixture = Fixture.create();
        ComponentPlacement placement = fixture.placement();
        ComponentContext context = fixture.context(Map.of(), fixture.roofY);
        int row = fixture.floorY + 1;
        ComponentProfile profile = profile(
                Map.of(
                        'S', new ComponentProfile.TokenAction(
                                ComponentProfile.TokenKind.STAIR, MaterialSlot.STAIRS,
                                com.buildgen.config.TokenFacing.ALONG_TANGENT, true,
                                Map.of("shape", "outer_left", "waterlogged", "true")),
                        'L', new ComponentProfile.TokenAction(
                                ComponentProfile.TokenKind.SLAB, MaterialSlot.SLAB,
                                null, false,
                                Map.of("waterlogged", "false")),
                        'G', ComponentProfile.TokenAction.material(
                                MaterialSlot.GLASS_PANE, Map.of("waterlogged", "true"))),
                section(ComponentProfile.Anchor.STOREY_1, 1, "SLG"));

        Map<LocalPos, BlockIntent> added = byPosition(
                render(context, profile, placement, List.of()).added);
        BlockIntent stairIntent = added.get(pos(placement, context, 0, row));
        assertTrue(stairIntent != null, "missing stair at row " + row + ": " + added.keySet());
        BlockSpec stair = stairIntent.state();
        assertEquals(PALETTE.require(MaterialSlot.STAIRS).id(), stair.id());
        assertEquals("top", stair.property("half").orElseThrow());
        assertEquals("outer_left", stair.property("shape").orElseThrow());
        assertEquals("true", stair.property("waterlogged").orElseThrow());
        assertTrue(stair.property("facing").isPresent());

        BlockSpec slab = added.get(pos(placement, context, 1, row)).state();
        assertEquals(PALETTE.require(MaterialSlot.SLAB).id(), slab.id());
        assertEquals("bottom", slab.property("type").orElseThrow());
        assertEquals("false", slab.property("waterlogged").orElseThrow());

        BlockSpec pane = added.get(pos(placement, context, 2, row)).state();
        assertEquals("true", pane.property("waterlogged").orElseThrow(),
                "an explicit pane waterlogged state wins over the default false");
    }

    @Test
    void mirroredPlacementSwapsAuthoredConnectionSides() {
        Fixture fixture = Fixture.create();
        ComponentContext context = fixture.context(Map.of(), fixture.roofY);
        ComponentProfile profile = new ComponentProfile(
                "mirror_test", ComponentProfile.TemplateKind.FURNITURE, "room", null,
                Map.of('C', new ComponentProfile.TokenAction(
                        ComponentProfile.TokenKind.STAIR, MaterialSlot.STAIRS, null,
                        com.buildgen.config.TokenFacing.INTO_ROOM, null, null,
                        com.buildgen.config.TokenConnection.INNER_RIGHT, Map.of(), false)),
                Map.of(), List.of(new ComponentProfile.WidthProfile(3,
                        List.of(section(ComponentProfile.Anchor.STOREY_1, 1, "CCC")))),
                null, null, null);
        ComponentPlacement preferred = new ComponentPlacement(
                fixture.placement().room(), 0, 0, NORTH, NORTH.getCounterClockWise(), NORTH,
                3, fixture.placement().storeys(), false);
        ComponentPlacement mirrored = new ComponentPlacement(
                fixture.placement().room(), 0, 0, NORTH, NORTH.getClockWise(), NORTH,
                3, fixture.placement().storeys(), false);
        BlockIntent normal = render(context, profile, preferred, List.of()).added().get(0);
        BlockIntent flipped = render(context, profile, mirrored, List.of()).added().get(0);
        assertEquals("inner_right", normal.state().property("shape").orElseThrow(),
                "the preferred counter-clockwise tangent keeps the authored side");
        assertEquals("inner_left", flipped.state().property("shape").orElseThrow(),
                "the clockwise mirror tangent swaps the authored connection side");
        assertEquals("north", flipped.state().property("facing").orElseThrow(),
                "mirroring the tangent leaves the semantic facing (rise side opposite) unchanged");
    }

    @Test
    void perColumnDoesNotWriteColumnsWithoutARoofSurface() {
        Fixture fixture = Fixture.create();
        ComponentPlacement placement = fixture.placement();
        int roofY = fixture.roofY;
        ComponentContext context = fixture.context(surfaces(placement, roofY, null, 2, null), roofY);
        ComponentProfile profile = profile(
                Map.of('#', material(MaterialSlot.CHIMNEY_BRICK)),
                section(ComponentProfile.Anchor.ROOF, 0,
                        ComponentProfile.RoofHeightMode.PER_COLUMN, "###"),
                section(ComponentProfile.Anchor.ROOF_PLUS, 0,
                        ComponentProfile.RoofHeightMode.PER_COLUMN, "###"));

        Map<LocalPos, BlockIntent> added = byPosition(render(context, profile, placement, List.of()).added);
        assertOnlyCenterColumnHasIntents(placement, context, roofY, added, 3);
    }

    @Test
    void footprintMaxUsesSharedHeightForTerraceColumnsWithoutLocalSurface() {
        Fixture fixture = Fixture.create();
        ComponentPlacement placement = fixture.placement();
        int roofY = fixture.roofY;
        ComponentContext context = fixture.context(surfaces(placement, roofY, null, 2, null), roofY);
        ComponentProfile profile = profile(
                Map.of('#', material(MaterialSlot.CHIMNEY_BRICK)),
                section(ComponentProfile.Anchor.ROOF, 0,
                        ComponentProfile.RoofHeightMode.FOOTPRINT_MAX, "###"),
                section(ComponentProfile.Anchor.ROOF_PLUS, 0,
                        ComponentProfile.RoofHeightMode.FOOTPRINT_MAX, "###"));

        Map<LocalPos, BlockIntent> added = byPosition(render(context, profile, placement, List.of()).added);
        assertEquals(9, added.size(), "all three columns get two ROOF rows and one shared cap row");
        for (int column = 0; column < 3; column++) {
            for (int y = roofY; y <= roofY + 2; y++) {
                assertEquals(PALETTE.require(MaterialSlot.CHIMNEY_BRICK),
                        added.get(pos(placement, context, column, y)).state(),
                        "terrace and roof columns share the complete chimney at row " + y);
            }
        }
    }

    @Test
    void footprintMaxWithoutAnySurfaceStillWritesNothing() {
        Fixture fixture = Fixture.create();
        ComponentPlacement placement = fixture.placement();
        ComponentContext context = fixture.context(Map.of(), fixture.roofY);
        ComponentProfile profile = profile(
                Map.of('#', material(MaterialSlot.CHIMNEY_BRICK)),
                section(ComponentProfile.Anchor.ROOF_PLUS, 0,
                        ComponentProfile.RoofHeightMode.FOOTPRINT_MAX, "###"));

        assertTrue(render(context, profile, placement, List.of()).added().isEmpty(),
                "a wholly terrace-bound footprint has no shared roof height and stays unchanged");
    }

    @Test
    void nonePreservesAndEveryOtherTokenReplacesAnyOwner() {
        Fixture fixture = Fixture.create();
        ComponentPlacement placement = fixture.placement();
        ComponentContext context = fixture.context(Map.of(), fixture.roofY);
        int y = fixture.floorY;
        List<BlockIntent> initial = new ArrayList<>();
        for (int column = 0; column < 3; column++) {
            initial.add(new BlockIntent(pos(placement, context, column, y),
                    PALETTE.wall(), "wall", HouseBlockPlanner.WALL_PRIORITY));
        }
        BlockIntent door = new BlockIntent(pos(placement, context, 3, y),
                PALETTE.door(), "door.test", HouseBlockPlanner.OPENING_PRIORITY);
        initial.add(door);
        ComponentProfile profile = profile(
                Map.of(
                        '#', material(MaterialSlot.ATTIC_TRIM),
                        '@', material(MaterialSlot.FENCE),
                        '~', ComponentProfile.TokenAction.air(),
                        '.', ComponentProfile.TokenAction.none()),
                section(ComponentProfile.Anchor.STOREY_1, 0, "#.~~"),
                section(ComponentProfile.Anchor.STOREY_1, 0, "@@@@"),
                section(ComponentProfile.Anchor.STOREY_1, 1, "...."));

        Rendered rendered = render(context, profile, placement, initial);
        Map<LocalPos, BlockIntent> added = byPosition(rendered.added);
        assertEquals(3, added.size(), "NONE alone emits nothing; later sections cannot claim again");
        assertEquals(PALETTE.require(MaterialSlot.ATTIC_TRIM),
                added.get(pos(placement, context, 0, y)).state());
        assertEquals(BlockSpec.AIR, added.get(pos(placement, context, 2, y)).state());
        assertEquals(BlockSpec.AIR, rendered.world.get(door.pos()).state(),
                "AIR replaces any existing owner");
        assertEquals(PALETTE.wall(), rendered.world.get(pos(placement, context, 1, y)).state(),
                "NONE preserves the existing structure");
        assertTrue(added.values().stream().noneMatch(intent -> PALETTE.fence().equals(intent.state())),
                "a later section must not overwrite a cell claimed by an earlier section");
    }

    @Test
    void nonPlaceholderOutranksArbitraryOwnersAndHigherExistingPriorities() {
        Fixture fixture = Fixture.create();
        ComponentPlacement placement = fixture.placement();
        ComponentContext context = fixture.context(Map.of(), fixture.roofY);
        int y = fixture.floorY;
        String[] owners = {"wall", "corner.post.ceiling", "unknown.structure"};
        int[] priorities = {HouseBlockPlanner.COMPONENT_PRIORITY,
                HouseBlockPlanner.COMPONENT_PRIORITY + 40, 200};
        List<BlockIntent> initial = new ArrayList<>();
        for (int column = 0; column < 3; column++) {
            initial.add(new BlockIntent(pos(placement, context, column, y),
                    PALETTE.wall(), owners[column], priorities[column]));
        }
        ComponentProfile profile = profile(
                Map.of('#', material(MaterialSlot.ATTIC_TRIM)),
                section(ComponentProfile.Anchor.STOREY_1, 0, "###"),
                section(ComponentProfile.Anchor.STOREY_1, 1, "..."));

        Rendered rendered = render(context, profile, placement, initial);
        assertEquals(3, rendered.added.size());
        for (int column = 0; column < 3; column++) {
            BlockIntent previous = initial.get(column);
            BlockIntent replacement = rendered.world.get(previous.pos());
            assertEquals(PALETTE.require(MaterialSlot.ATTIC_TRIM), replacement.state());
            assertTrue(replacement.priority() > previous.priority(),
                    "replacement must outrank " + previous.owner());
        }
    }

    @Test
    void replaceModeTwoFillsOnlyPlanEmptyCellsAndCarriesCondition() {
        Fixture fixture = Fixture.create();
        ComponentPlacement placement = fixture.placement();
        ComponentContext context = fixture.context(Map.of(), fixture.roofY);
        int y = placement.storeys().get(0).ceilingY() - 1;
        LocalPos wallPos = pos(placement, context, 0, y);
        LocalPos airPos = pos(placement, context, 1, y);
        LocalPos gapPos = pos(placement, context, 2, y);
        List<BlockIntent> initial = new ArrayList<>();
        initial.add(new BlockIntent(wallPos, PALETTE.wall(), "wall",
                HouseBlockPlanner.WALL_PRIORITY));
        initial.add(new BlockIntent(airPos, BlockSpec.AIR, "component.other",
                HouseBlockPlanner.COMPONENT_PRIORITY + 3));
        ComponentProfile profile = new ComponentProfile(
                "replace_mode_test",
                Map.of('#', material(MaterialSlot.ATTIC_TRIM)),
                Map.of(ComponentProfile.GlyphFamily.SLAB, MaterialSlot.SLAB),
                List.of(new ComponentProfile.WidthProfile(3, List.of(
                        sectionTop(ComponentProfile.Anchor.STOREY_1, 0, "###")))),
                null, Map.of('#', 2));

        Rendered rendered = render(context, profile, placement, initial);
        assertEquals(1, rendered.added.size());
        BlockIntent added = rendered.added.get(0);
        assertEquals(gapPos, added.pos());
        assertTrue(added.onlyIfReplaceable());
        assertEquals(PALETTE.require(MaterialSlot.ATTIC_TRIM), added.state());
        assertEquals(PALETTE.wall(), rendered.world.get(wallPos).state(),
                "mode 2 must not replace a planned wall");
        assertEquals(BlockSpec.AIR, rendered.world.get(airPos).state(),
                "mode 2 must not replace an explicit planned AIR gap");

        ComponentProfile allReplace = new ComponentProfile(
                "replace_mode_one_test",
                Map.of('#', material(MaterialSlot.ATTIC_TRIM)),
                Map.of(ComponentProfile.GlyphFamily.SLAB, MaterialSlot.SLAB),
                List.of(new ComponentProfile.WidthProfile(3, List.of(
                        sectionTop(ComponentProfile.Anchor.STOREY_1, 0, "###")))),
                null, Map.of());
        Rendered normal = render(context, allReplace, placement, initial);
        assertEquals(3, normal.added.size(), "default mode 1 keeps replacing every cell");
        assertTrue(normal.added.stream().noneMatch(BlockIntent::onlyIfReplaceable));
    }

    @Test
    void productionPriorityDoesNotBecomeLastWriterWins() {
        LocalPos pos = new LocalPos(0, 0, HouseBlockPlanner.FORWARD_OFFSET);
        BlockIntent higher = new BlockIntent(pos, PALETTE.wall(), "wall",
                HouseBlockPlanner.COMPONENT_PRIORITY + 1);
        ComponentWorld world = ComponentWorld.of(List.of(higher), 64);

        world.put(new BlockIntent(pos, BlockSpec.AIR, OWNER, HouseBlockPlanner.COMPONENT_PRIORITY));
        assertSame(higher, world.get(pos), "a later lower-priority intent must be ignored");

        BlockIntent equal = new BlockIntent(pos, PALETTE.fence(), "component.other", higher.priority());
        assertThrows(PlanValidationException.class, () -> world.put(equal),
                "different states at equal priority must remain a conflict");
        assertSame(higher, world.get(pos), "a rejected conflict must not replace the incumbent");
    }

    private static void assertOnlyCenterColumnHasIntents(
            ComponentPlacement placement,
            ComponentContext context,
            int roofY,
            Map<LocalPos, BlockIntent> added,
            int expectedCount) {
        assertEquals(expectedCount, added.size());
        for (int y = roofY; y <= roofY + 2; y++) {
            assertTrue(added.containsKey(pos(placement, context, 1, y)),
                    "the surfaced centre column needs its row at " + y);
            assertFalse(added.containsKey(pos(placement, context, 0, y)),
                    "a column without a roof surface must stay untouched");
            assertFalse(added.containsKey(pos(placement, context, 2, y)),
                    "a column without a roof surface must stay untouched");
        }
    }

    private static Rendered render(
            ComponentContext context,
            ComponentProfile profile,
            ComponentPlacement placement,
            List<BlockIntent> initial) {
        ComponentWorld world = ComponentWorld.of(initial, context.floorY());
        List<BlockIntent> out = new ArrayList<>(initial);
        int before = out.size();
        ComponentProfileRenderer.render(context, profile, placement, OWNER, world, out);
        return new Rendered(List.copyOf(out.subList(before, out.size())), world);
    }

    private static Map<LocalPos, BlockIntent> byPosition(List<BlockIntent> intents) {
        Map<LocalPos, BlockIntent> byPosition = new HashMap<>();
        for (BlockIntent intent : intents) {
            BlockIntent previous = byPosition.put(intent.pos(), intent);
            assertNull(previous, "duplicate component intent at " + intent.pos());
        }
        return byPosition;
    }

    private static Map<RoofPlan.Column, Integer> surfaces(
            ComponentPlacement placement, int roofY, Integer... offsets) {
        Map<RoofPlan.Column, Integer> surfaces = new HashMap<>();
        for (int column = 0; column < offsets.length; column++) {
            if (offsets[column] == null) {
                continue;
            }
            int[] cell = placement.cell(0, column - 1);
            surfaces.put(new RoofPlan.Column(cell[0], cell[1]), roofY + offsets[column]);
        }
        return surfaces;
    }

    private static LocalPos pos(
            ComponentPlacement placement, ComponentContext context, int column, int y) {
        int[] cell = placement.cell(0, column - 1);
        return new LocalPos(cell[0], y - context.floorY(), cell[1] + HouseBlockPlanner.FORWARD_OFFSET);
    }

    private static ComponentProfile.TokenAction material(MaterialSlot slot) {
        return ComponentProfile.TokenAction.material(slot);
    }

    private static ComponentProfile profile(
            Map<Character, ComponentProfile.TokenAction> tokens,
            ComponentProfile.SectionSpec... sections) {
        return new ComponentProfile("profile_renderer_test", tokens,
                Map.of(ComponentProfile.GlyphFamily.SLAB, MaterialSlot.SLAB),
                List.of(new ComponentProfile.WidthProfile(3, List.of(sections))));
    }

    private static ComponentProfile.SectionSpec section(
            ComponentProfile.Anchor anchor, int offset, String... grid) {
        return new ComponentProfile.SectionSpec(anchor, offset, List.of(grid));
    }

    private static ComponentProfile.SectionSpec sectionTop(
            ComponentProfile.Anchor anchor, int offset, String... grid) {
        return new ComponentProfile.SectionSpec(
                List.of(anchor), offset, ComponentProfile.RoofHeightMode.PER_COLUMN,
                ComponentProfile.OffsetFrom.TOP, List.of(grid));
    }

    private static ComponentProfile.SectionSpec section(
            ComponentProfile.Anchor anchor,
            int offset,
            ComponentProfile.RoofHeightMode height,
            String... grid) {
        return new ComponentProfile.SectionSpec(List.of(anchor), offset, height, List.of(grid));
    }

    private record Rendered(List<BlockIntent> added, ComponentWorld world) {
    }

    @Test
    void explicitTokenPropertiesOverrideMappedModBlockDefaults() {
        Fixture fixture = Fixture.create();
        ComponentPlacement placement = fixture.placement();
        BlockCatalog af = new BlockCatalog() {
            @Override
            public boolean available(String blockId) {
                return blockId.startsWith("minecraft:")
                        || blockId.startsWith("another_furniture:");
            }

            @Override
            public List<String> tagIds(String tag) {
                return switch (tag) {
                    case "another_furniture:curtains" ->
                            List.of("another_furniture:white_curtain");
                    case "another_furniture:tables" ->
                            List.of("another_furniture:oak_table");
                    default -> List.of();
                };
            }
        };
        GenerationRuntime runtime = new GenerationRuntime(
                af, ConfigLoader.loadBundledStateMappings(),
                ConfigLoader.loadBundledColors());
        ComponentContext context = fixture.context(runtime);

        // A curtain token that authors open=true keeps open=true while the
        // mapping still supplies facing/vertical/horizontal.
        ComponentProfile curtain = ConfigLoader.parseComponentProfile("""
                {"id":"curtain_test","wall":{"line":2},"tokens":{
                  "o":{"kind":"MATERIAL","facing":"INTO_ROOM","half":"BOTTOM",
                       "connection":"MIDDLE","properties":{"open":"true"},
                       "block":{"candidates":[{"tag":"another_furniture:curtains"}]}},
                  "c":{"kind":"MATERIAL","facing":"INTO_ROOM","half":"BOTTOM",
                       "connection":"MIDDLE","properties":{"open":"false"},
                       "block":{"candidates":[{"tag":"another_furniture:curtains"}]}},
                  "d":{"kind":"MATERIAL","facing":"INTO_ROOM","half":"BOTTOM",
                       "connection":"MIDDLE",
                       "block":{"candidates":[{"tag":"another_furniture:curtains"}]}}},
                 "widths":[{"width":3,"sections":[
                   {"anchors":["STOREY_1"],"offset":2,"grid":["...","...","o.."]},
                   {"anchors":["STOREY_1"],"offset":3,"grid":["...","...","c.."]},
                   {"anchors":["STOREY_1"],"offset":4,"grid":["...","...","d.."]}]}]}
                """);
        TokenStateResolver resolver = new TokenStateResolver(context, curtain);
        BlockSpec opened = resolver.state('o', placement);
        assertEquals("another_furniture:white_curtain", opened.id());
        assertEquals("true", opened.property("open").orElse(""));
        assertEquals("down", opened.property("vertical").orElse(""));
        assertEquals("middle", opened.property("horizontal").orElse(""));
        assertEquals("south", opened.property("facing").orElse(""),
                "INTO_ROOM faces the room interior in world coordinates");
        BlockSpec closed = resolver.state('c', placement);
        assertEquals("false", closed.property("open").orElse(""),
                "a token may still close the curtain explicitly");
        BlockSpec defaulted = resolver.state('d', placement);
        assertEquals("true", defaulted.property("open").orElse(""),
                "the curtain mapping opens curtains by default");

        // The table token writes scaffolding-only properties (bottom/distance);
        // they must not leak into the AF table state. Built-in dining now reads
        // its table from the TABLE material slot, so use a synthetic block
        // selector here to exercise the mapped mod block.
        ComponentProfile tableToken = ConfigLoader.parseComponentProfile("""
                {"id":"table_mapping_test","wall":{"line":2},
                 "tokens":{"T":{"kind":"MATERIAL","facing":"INTO_ROOM",
                   "properties":{"bottom":"true","distance":"0","waterlogged":"false"},
                   "block":{"candidates":[{"tag":"another_furniture:tables"}],
                            "fallback":"minecraft:scaffolding"}}},
                 "widths":[{"width":3,"sections":[
                   {"anchors":["STOREY_1"],"offset":2,"grid":["...","...","T.."]}]}]}
                """);
        TokenStateResolver tableResolver = new TokenStateResolver(context, tableToken);
        BlockSpec table = tableResolver.state('T', placement);
        assertEquals("another_furniture:oak_table", table.id());
        assertTrue(table.property("waterlogged").isEmpty(),
                "AF 4.0.3 tables have no waterlogged property, so it must not leak");
        assertTrue(table.property("bottom").isEmpty(),
                "scaffolding bottom must not leak into the mapped mod block");
        assertTrue(table.property("distance").isEmpty(),
                "scaffolding distance must not leak into the mapped mod block");
        assertEquals("true", table.property("leg_1").orElse(""));

        // Without the mod the same token falls back to scaffolding and keeps its
        // authored vanilla state (the default runtime has no state mappings).
        ComponentContext vanilla = fixture.context(Map.of(), fixture.roofY);
        BlockSpec scaffold = new TokenStateResolver(vanilla, tableToken).state('T', placement);
        assertEquals("minecraft:scaffolding", scaffold.id());
        assertEquals("true", scaffold.property("bottom").orElse(""));
        assertEquals("0", scaffold.property("distance").orElse(""));
        assertTrue(scaffold.property("leg_1").isEmpty());

        // The shipped dining template's table token reads the TABLE list slot;
        // the vanilla palette has no AF table, so it resolves to the scaffolding
        // fallback and keeps the authored vanilla state.
        ComponentProfile dining = ConfigLoader.loadBundledStylePack("plains")
                .furnitureTemplates().get("dining_table_set");
        BlockSpec diningScaffold =
                new TokenStateResolver(vanilla, dining).state('T', placement);
        assertEquals("minecraft:scaffolding", diningScaffold.id());
        assertEquals("true", diningScaffold.property("bottom").orElse(""));
        assertEquals("0", diningScaffold.property("distance").orElse(""));
        assertTrue(diningScaffold.property("leg_1").isEmpty());
    }

    /**
     * Arrow glyphs carry the semantic slope/front direction: a bottom stair's
     * block facing is the opposite of the arrow, a top (inverted) stair's block
     * facing follows the arrow, and {@code $facing} is always the semantic
     * world direction.
     */
    @Test
    void arrowGlyphsResolveBottomAndTopStairStatesWithSemanticFacing() {
        Fixture fixture = Fixture.create();
        ComponentPlacement placement = componentPlacement(fixture);
        ComponentProfile profile = ConfigLoader.parseComponentProfile("""
                {"id":"arrow_test","glyphSlots":{"STAIR":"STAIRS"},"tokens":{"#":"WALL"},
                 "widths":[{"width":8,"sections":[{"anchors":["STOREY_1"],"offset":1,
                   "grid":["↑↓→←⇑⇓⇒⇐"]}]}]}
                """);
        ComponentContext plain = fixture.context(GenerationRuntime.defaults());
        TokenStateResolver resolver = new TokenStateResolver(plain, profile);
        // Orientation NORTH, placement inward=NORTH, tangent=EAST:
        // world EAST=east, WEST=west, plan SOUTH=north, plan NORTH=south.
        // Bottom stairs flip the semantic front into the block facing.
        assertStair(resolver.state('↑', placement), "minecraft:birch_stairs",
                "south", "bottom", "straight");
        assertStair(resolver.state('↓', placement), "minecraft:birch_stairs",
                "north", "bottom", "straight");
        assertStair(resolver.state('→', placement), "minecraft:birch_stairs",
                "west", "bottom", "straight");
        assertStair(resolver.state('←', placement), "minecraft:birch_stairs",
                "east", "bottom", "straight");
        // Top (inverted) stairs keep the semantic front as the block facing.
        assertStair(resolver.state('⇑', placement), "minecraft:birch_stairs",
                "south", "top", "straight");
        assertStair(resolver.state('⇓', placement), "minecraft:birch_stairs",
                "north", "top", "straight");
        assertStair(resolver.state('⇒', placement), "minecraft:birch_stairs",
                "west", "top", "straight");
        assertStair(resolver.state('⇐', placement), "minecraft:birch_stairs",
                "east", "top", "straight");

        // A mapping that echoes $facing shows the semantic direction is the
        // arrow world direction for both bottom and top stairs.
        StateMappings mappings = ConfigLoader.parseStateMappings("""
                {"mappings":{"minecraft:birch_stairs":{
                  "facing":"$facing","shape":"$shape","half":"$half"}}}
                """);
        GenerationRuntime mappedRuntime = new GenerationRuntime(
                VanillaMaterialTags.DEFAULT, mappings,
                ConfigLoader.loadBundledColors());
        ComponentContext mapped = fixture.context(mappedRuntime);
        TokenStateResolver mappedResolver = new TokenStateResolver(mapped, profile);
        assertSemantic(mappedResolver.state('↑', placement), "north", "bottom");
        assertSemantic(mappedResolver.state('↓', placement), "south", "bottom");
        assertSemantic(mappedResolver.state('→', placement), "east", "bottom");
        assertSemantic(mappedResolver.state('←', placement), "west", "bottom");
        assertSemantic(mappedResolver.state('⇑', placement), "south", "top");
        assertSemantic(mappedResolver.state('⇓', placement), "north", "top");
        assertSemantic(mappedResolver.state('⇒', placement), "west", "top");
        assertSemantic(mappedResolver.state('⇐', placement), "east", "top");
    }

    @Test
    void explicitStairShapeIsNormalizedToMinecraftPropertyValues() {
        Fixture fixture = Fixture.create();
        ComponentPlacement placement = componentPlacement(fixture);
        ComponentProfile profile = ConfigLoader.parseComponentProfile("""
                {"id":"uppercase_shape","tokens":{"S":{"kind":"STAIR","slot":"STAIRS",
                  "facing":"EAST","half":"TOP","shape":"STRAIGHT","waterlogged":true}},
                 "widths":[{"width":3,"sections":[{"anchors":["STOREY_1"],"offset":1,
                   "grid":["S.."]}]}]}
                """);
        TokenStateResolver resolver = new TokenStateResolver(
                fixture.context(GenerationRuntime.defaults()), profile);
        BlockSpec stair = resolver.state('S', placement);
        assertStair(stair, "minecraft:birch_stairs", "east", "top", "straight");
        assertEquals("true", stair.property("waterlogged").orElse(""));
    }

    private static void assertStair(
            BlockSpec state, String blockId, String facing, String half, String shape) {
        assertTrue(state != null, "stair token must resolve");
        assertEquals(blockId, state.id());
        assertEquals(facing, state.property("facing").orElse(""));
        assertEquals(half, state.property("half").orElse(""));
        assertEquals(shape, state.property("shape").orElse(""));
    }

    private static void assertSemantic(BlockSpec state, String facing, String half) {
        assertTrue(state != null, "mapped stair token must resolve");
        assertEquals("minecraft:birch_stairs", state.id());
        assertEquals(facing, state.property("facing").orElse(""),
                "$facing is the semantic world direction");
        assertEquals(half, state.property("half").orElse(""));
        assertEquals("straight", state.property("shape").orElse(""));
    }

    /**
     * Box glyphs resolved with neighbour detection feed stair states through
     * {@code TokenStateResolver}: the connection becomes the stair shape and the
     * mirror (clockwise tangent) frame swaps left/right shapes.
     */
    @Test
    void boxGlyphsMapToStairShapesAndRespectTheMirrorFrame() {
        Fixture fixture = Fixture.create();
        ComponentContext context = fixture.context(Map.of(), fixture.roofY);
        ComponentProfile sofa = ConfigLoader.parseComponentProfile("""
                {"id":"sofa_glyph_test","kind":"furniture","placement":{"type":"room"},
                 "glyphSlots":{"STAIR":"SOFA","SLAB":"TEA_TABLE"},"tokens":{},
                 "widths":[{"width":5,"sections":[{"anchors":["STOREY_1"],"offset":1,
                   "grid":["┌───┐","│....","└.■■■"]}]}]}
                """);
        List<String> grid = sofa.widths().get(0).sections().get(0).grid();
        Map<Long, Character> glyphs = new LinkedHashMap<>();
        for (int row = 0; row < grid.size(); row++) {
            for (int col = 0; col < grid.get(row).length(); col++) {
                char glyph = grid.get(row).charAt(col);
                if (ComponentProfile.isBoxGlyph(glyph)) {
                    glyphs.put(ComponentProfile.boxCellKey(0, row, col), glyph);
                }
            }
        }
        Map<Long, ComponentProfile.BoxShape> shapes = ComponentProfile.resolveBoxShapes(glyphs);
        TokenStateResolver resolver = new TokenStateResolver(context, sofa);
        String stairId = PALETTE.require(MaterialSlot.of("SOFA")).id();
        String slabId = PALETTE.require(MaterialSlot.of("TEA_TABLE")).id();
        ComponentPlacement preferred = new ComponentPlacement(
                fixture.placement().room(), 0, 0, NORTH, Direction.WEST, NORTH, 5,
                fixture.placement().storeys(), false);
        // ┌ top-left is the inner corner: semantic INTO_ROOM + bottom stair
        // flips the block facing (plan north → world north here) and connection
        // INNER_RIGHT becomes shape inner_right.
        BlockSpec corner = boxState(resolver, sofa, shapes, grid, 0, 0, preferred);
        assertStair(corner, stairId, "north", "bottom", "inner_right");
        BlockSpec topMiddle = boxState(resolver, sofa, shapes, grid, 0, 2, preferred);
        assertStair(topMiddle, stairId, "north", "bottom", "straight");
        BlockSpec topEnd = boxState(resolver, sofa, shapes, grid, 0, 4, preferred);
        assertStair(topEnd, stairId, "north", "bottom", "straight");
        // │ on the left column faces ALONG_TANGENT (plan west → world east for
        // the preferred counter-clockwise tangent).
        BlockSpec side = boxState(resolver, sofa, shapes, grid, 1, 0, preferred);
        assertStair(side, stairId, "east", "bottom", "straight");
        BlockSpec bottomEnd = boxState(resolver, sofa, shapes, grid, 2, 0, preferred);
        assertStair(bottomEnd, stairId, "east", "bottom", "straight");
        BlockSpec slab = boxState(resolver, sofa, shapes, grid, 2, 2, preferred);
        assertEquals(slabId, slab.id());
        assertEquals("bottom", slab.property("type").orElse(""));

        // Mirrored (clockwise tangent) frame: the authored inner_right becomes
        // inner_left while the semantic facing is unchanged.
        ComponentPlacement mirrored = new ComponentPlacement(
                fixture.placement().room(), 0, 0, NORTH, Direction.EAST, NORTH, 5,
                fixture.placement().storeys(), false);
        BlockSpec mirroredCorner = boxState(resolver, sofa, shapes, grid, 0, 0, mirrored);
        assertStair(mirroredCorner, stairId, "north", "bottom", "inner_left");
        BlockSpec mirroredBottom = boxState(resolver, sofa, shapes, grid, 2, 0, mirrored);
        assertStair(mirroredBottom, stairId, "west", "bottom", "straight");

        // Fixed outer corners also swap side under the mirror frame.
        ComponentProfile.TokenAction outer = ComponentProfile.boxAction(
                '╔', sofa.glyphSlots(), ComponentProfile.isolatedBoxShape('╔'));
        BlockSpec outerPreferred = resolver.state(outer, '╔', preferred);
        assertStair(outerPreferred, stairId, "north", "bottom", "outer_right");
        BlockSpec outerMirrored = resolver.state(outer, '╔', mirrored);
        assertStair(outerMirrored, stairId, "north", "bottom", "outer_left");
    }

    /**
     * MCW's dynamic couch shapes are renamed and rotated relative to the
     * semantic token frame. Its six supported shapes stay on the mapped MCW
     * block; the unsupported outer corners use Another Furniture when that
     * candidate is present, otherwise the slot's vanilla stair fallback.
     */
    @Test
    void mappedCouchesUseTheirOwnShapesAndUnsupportedCornersUseTheSofaFallback() {
        Fixture fixture = Fixture.create();
        MaterialSlot sofaSlot = MaterialSlot.of("SOFA");
        BlockSpec mcwCouch = BlockSpec.of("mcwfurnitures:white_couch");
        BlockSpec afSofa = BlockSpec.of("another_furniture:white_sofa");
        BlockSpec stairs = BlockSpec.of("minecraft:oak_stairs");
        MaterialPalette base = MaterialResolver.resolve(new PlainsStyleProfile(), 0L);
        MaterialPalette mcwOnly = withSofa(base, sofaSlot, mcwCouch,
                List.of(mcwCouch), stairs);
        GenerationRuntime mappedRuntime = new GenerationRuntime(
                VanillaMaterialTags.DEFAULT, ConfigLoader.loadBundledStateMappings(),
                ConfigLoader.loadBundledColors());
        ComponentContext mcwContext = fixture.context(mappedRuntime, mcwOnly);
        ComponentProfile sofa = ConfigLoader.parseComponentProfile("""
                {"id":"mcw_sofa_glyph_test","kind":"furniture","placement":{"type":"room"},
                 "glyphSlots":{"STAIR":"SOFA","SLAB":"TEA_TABLE"},"tokens":{},
                 "widths":[{"width":5,"sections":[{"anchors":["STOREY_1"],"offset":1,
                   "grid":["┌───┐","│....","└.■■■"]}]}]}
                """);
        List<String> grid = sofa.widths().get(0).sections().get(0).grid();
        Map<Long, ComponentProfile.BoxShape> shapes =
                ComponentProfile.resolveBoxShapes(boxGlyphs(grid));
        TokenStateResolver resolver = new TokenStateResolver(mcwContext, sofa);
        ComponentPlacement preferred = new ComponentPlacement(
                fixture.placement().room(), 0, 0, NORTH, Direction.WEST, NORTH, 5,
                fixture.placement().storeys(), false);
        assertCouch(boxState(resolver, sofa, shapes, grid, 0, 0, preferred),
                "east", "right_corner",
                "inner corner facing south maps to MCW north-facing geometry, right_corner");
        assertCouch(boxState(resolver, sofa, shapes, grid, 0, 2, preferred),
                "east", "middle", "middle run");
        assertCouch(boxState(resolver, sofa, shapes, grid, 0, 4, preferred),
                "east", "right", "semantic left end becomes MCW right");
        assertCouch(boxState(resolver, sofa, shapes, grid, 1, 0, preferred),
                "south", "middle", "side run faces west semantically");
        assertCouch(boxState(resolver, sofa, shapes, grid, 2, 0, preferred),
                "south", "left", "semantic right becomes MCW left");

        ComponentPlacement mirrored = new ComponentPlacement(
                fixture.placement().room(), 0, 0, NORTH, Direction.EAST, NORTH, 5,
                fixture.placement().storeys(), false);
        assertCouch(boxState(resolver, sofa, shapes, grid, 0, 0, mirrored),
                "east", "left_corner", "mirrored inner corner");
        assertCouch(boxState(resolver, sofa, shapes, grid, 0, 4, mirrored),
                "east", "left", "mirrored right end becomes MCW left");
        assertCouch(boxState(resolver, sofa, shapes, grid, 2, 0, mirrored),
                "north", "right", "mirrored left end becomes MCW right");
        assertCouch(boxState(resolver, sofa, shapes, grid, 1, 0, mirrored),
                "north", "middle", "mirrored side run faces east semantically");

        ComponentProfile.TokenAction outer = ComponentProfile.boxAction(
                '╔', sofa.glyphSlots(), ComponentProfile.isolatedBoxShape('╔'));
        BlockSpec stairFallback = resolver.state(outer, '╔', preferred);
        assertStair(stairFallback, "minecraft:oak_stairs", "north", "bottom", "outer_right");
        assertTrue(stairFallback.property("shape").isPresent(),
                "without a compatible mod candidate an outer corner must remain a stair");

        MaterialPalette withAf = withSofa(base, sofaSlot, mcwCouch,
                List.of(afSofa, mcwCouch), stairs);
        TokenStateResolver mixed = new TokenStateResolver(
                fixture.context(mappedRuntime, withAf), sofa);
        BlockSpec supportedByAf = mixed.state(outer, '╔', preferred);
        assertEquals(afSofa.id(), supportedByAf.id(),
                "a same-slot candidate that supports the outer corner is preferred over stairs");
        assertEquals("south", supportedByAf.property("facing").orElse(""));
        assertEquals("outer_right", supportedByAf.property("type").orElse(""));
        assertTrue(supportedByAf.property("shape").isEmpty());

        MaterialPalette afOnly = withSofa(base, sofaSlot, afSofa,
                List.of(afSofa), stairs);
        TokenStateResolver afResolver = new TokenStateResolver(
                fixture.context(mappedRuntime, afOnly), sofa);
        BlockSpec afCorner = afResolver.state(outer, '╔', preferred);
        assertEquals(afSofa.id(), afCorner.id(), "AF keeps its existing outer-corner support");
        assertEquals("outer_right", afCorner.property("type").orElse(""));
    }

    private static MaterialPalette withSofa(
            MaterialPalette base, MaterialSlot slot, BlockSpec primary,
            List<BlockSpec> pool, BlockSpec fallback) {
        Map<MaterialSlot, BlockSpec> blocks = new LinkedHashMap<>(base.blocks());
        blocks.put(slot, primary);
        Map<MaterialSlot, String> sources = new LinkedHashMap<>();
        for (MaterialSlot present : base.blocks().keySet()) {
            sources.put(present, base.source(present));
        }
        sources.put(slot, "list");
        return MaterialPalette.ofPlans(blocks, sources,
                Map.of(slot, new MaterialPalette.SlotPlan(
                        List.of(List.copyOf(pool), List.of(fallback)), com.buildgen.style.MaterialScope.HOUSE)));
    }

    /**
     * One sampling contract serves material slots and RANDOM tokens: house scope
     * is constant across placements, component scope is one block per placed
     * combination, and block scope may vary at every written cell.
     */
    @Test
    void materialAndRandomSamplingRespectHouseComponentAndBlockScopes() {
        Fixture fixture = Fixture.create();
        MaterialScope house = MaterialScope.HOUSE;
        MaterialSlot slot = MaterialSlot.of("SOFA");
        List<BlockSpec> pool = List.of(
                BlockSpec.of("minecraft:oak_planks"), BlockSpec.of("minecraft:spruce_planks"),
                BlockSpec.of("minecraft:birch_planks"), BlockSpec.of("minecraft:jungle_planks"),
                BlockSpec.of("minecraft:acacia_planks"), BlockSpec.of("minecraft:dark_oak_planks"),
                BlockSpec.of("minecraft:mangrove_planks"));
        GenerationRuntime runtime = new GenerationRuntime(
                VanillaMaterialTags.DEFAULT, ConfigLoader.loadBundledStateMappings(),
                ConfigLoader.loadBundledColors());
        ComponentProfile material = ConfigLoader.parseComponentProfile("""
                {"id":"scope_material_test","kind":"furniture","placement":{"type":"room"},
                 "origin":[0,0],"tokens":{"T":"SOFA"},"glyphSlots":{},
                 "widths":[{"width":7,"sections":[{"anchors":["STOREY_1"],"offset":1,
                   "grid":["TTTTTTT"]}]}]}
                """);

        for (MaterialScope scope : MaterialScope.values()) {
            MaterialPalette palette = withTieredSlot(PALETTE, slot, pool, scope);
            TokenStateResolver resolver = new TokenStateResolver(
                    fixture.context(runtime, palette), material);
            assertSamplingScope(resolver, fixture, scope, "MATERIAL " + scope);
        }
        for (String scope : List.of("", "\"scope\":\"component\",", "\"scope\":\"block\",")) {
            MaterialScope expected = scope.contains("component") ? MaterialScope.COMPONENT
                    : scope.contains("block") ? MaterialScope.BLOCK : MaterialScope.HOUSE;
            ComponentProfile random = ConfigLoader.parseComponentProfile(
                    "{\"id\":\"scope_random_test\",\"kind\":\"furniture\",\"placement\":{\"type\":\"room\"},"
                    + "\"origin\":[0,0],\"tokens\":{\"T\":{\"kind\":\"RANDOM\"," + scope
                    + "\"choices\":[{\"slot\":\"SOFA\"}]}},\"glyphSlots\":{},"
                    + "\"widths\":[{\"width\":7,\"sections\":[{\"anchors\":[\"STOREY_1\"],"
                    + "\"offset\":1,\"grid\":[\"TTTTTTT\"]}]}]}");
            MaterialPalette palette = withTieredSlot(PALETTE, slot, pool, house);
            TokenStateResolver resolver = new TokenStateResolver(
                    fixture.context(runtime, palette), random);
            assertSamplingScope(resolver, fixture, expected, "RANDOM " + expected);
        }
    }

    private static MaterialPalette withTieredSlot(
            MaterialPalette base, MaterialSlot slot, List<BlockSpec> pool, MaterialScope scope) {
        Map<MaterialSlot, BlockSpec> blocks = new LinkedHashMap<>(base.blocks());
        blocks.put(slot, pool.get(0));
        Map<MaterialSlot, String> sources = new LinkedHashMap<>();
        for (MaterialSlot present : base.blocks().keySet()) {
            sources.put(present, base.source(present));
        }
        sources.put(slot, "list");
        return MaterialPalette.ofPlans(blocks, sources,
                Map.of(slot, new MaterialPalette.SlotPlan(List.of(List.copyOf(pool)), scope)));
    }

    private static void assertSamplingScope(
            TokenStateResolver resolver, Fixture fixture, MaterialScope scope, String label) {
        List<String> houseIds = new ArrayList<>();
        List<String> componentIds = new ArrayList<>();
        boolean blockMixed = false;
        for (int p = 0; p < 24; p++) {
            ComponentPlacement placement = new ComponentPlacement(
                    fixture.placement().room(), p, 0, NORTH, Direction.WEST, NORTH, 7,
                    fixture.placement().storeys(), false);
            List<String> row = new ArrayList<>();
            for (int col = 0; col < 7; col++) {
                BlockSpec state = resolver.state('T', placement, Map.of(), p + "," + col);
                assertNotNull(state, label);
                row.add(state.id());
            }
            houseIds.addAll(row);
            componentIds.add(row.get(0));
            if (!row.stream().distinct().toList().equals(List.of(row.get(0)))) {
                blockMixed = true;
            }
            if (scope == MaterialScope.COMPONENT) {
                assertEquals(1, row.stream().distinct().toList().size(),
                        label + ": all cells of one combination select the same block");
            }
        }
        if (scope == MaterialScope.HOUSE) {
            assertEquals(1, houseIds.stream().distinct().toList().size(),
                    label + ": the whole house samples one block");
        } else if (scope == MaterialScope.COMPONENT) {
            assertTrue(componentIds.stream().distinct().toList().size() > 1,
                    label + ": different combinations can select different blocks");
        } else {
            assertTrue(blockMixed, label + ": cells inside one combination can select different blocks");
        }
    }

    private static Map<Long, Character> boxGlyphs(List<String> grid) {
        Map<Long, Character> glyphs = new LinkedHashMap<>();
        for (int row = 0; row < grid.size(); row++) {
            for (int col = 0; col < grid.get(row).length(); col++) {
                char glyph = grid.get(row).charAt(col);
                if (ComponentProfile.isBoxGlyph(glyph)) {
                    glyphs.put(ComponentProfile.boxCellKey(0, row, col), glyph);
                }
            }
        }
        return glyphs;
    }

    private static void assertCouch(BlockSpec state, String facing, String shape, String why) {
        assertEquals("mcwfurnitures:white_couch", state.id(), why);
        assertEquals(facing, state.property("facing").orElse(""), why);
        assertEquals(shape, state.property("shape").orElse(""), why);
        assertTrue(state.property("type").isEmpty(), why + ": AF type must not leak into MCW");
        assertTrue(state.property("waterlogged").isEmpty(),
                why + ": AF waterlogged must not leak into MCW");
        assertTrue(state.property("half").isEmpty(), why + ": stair half must not leak into MCW");
    }

    private static BlockSpec boxState(
            TokenStateResolver resolver,
            ComponentProfile profile,
            Map<Long, ComponentProfile.BoxShape> shapes,
            List<String> grid,
            int row,
            int col,
            ComponentPlacement placement) {
        char glyph = grid.get(row).charAt(col);
        if (!ComponentProfile.isBoxGlyph(glyph)) {
            return resolver.state(glyph, placement);
        }
        ComponentProfile.BoxShape shape =
                shapes.get(ComponentProfile.boxCellKey(0, row, col));
        return resolver.state(ComponentProfile.boxAction(glyph, profile.glyphSlots(), shape),
                glyph, placement);
    }

    /** Log glyphs emit MATERIAL actions whose axis rotates into world axes. */
    @Test
    void logGlyphsWriteWorldAxesThroughTheRenderer() {
        Fixture fixture = Fixture.create();
        ComponentProfile logs = ConfigLoader.parseComponentProfile("""
                {"id":"log_test","glyphSlots":{"LOG":"CORNER_POST"},
                 "tokens":{"#":"WALL"},
                 "widths":[{"width":3,"sections":[{"anchors":["STOREY_1"],"offset":1,
                   "grid":["━┃●"]}]}]}
                """);
        ComponentContext northContext = fixture.context(GenerationRuntime.defaults());
        ComponentPlacement placement = componentPlacement(fixture);
        int row = fixture.floorY + 1;
        Map<LocalPos, BlockIntent> north = byPosition(
                render(northContext, logs, placement, List.of()).added);
        BlockSpec tangent = north.get(pos(placement, northContext, 0, row)).state();
        assertEquals("minecraft:spruce_log", tangent.id());
        assertEquals("x", tangent.property("axis").orElse(""),
                "━ runs along the tangent (plan east)");
        BlockSpec inward = north.get(pos(placement, northContext, 1, row)).state();
        assertEquals("minecraft:spruce_log", inward.id());
        assertEquals("z", inward.property("axis").orElse(""),
                "┃ runs along the inward axis (plan north)");
        BlockSpec vertical = north.get(pos(placement, northContext, 2, row)).state();
        assertEquals("minecraft:spruce_log", vertical.id());
        assertEquals("y", vertical.property("axis").orElse(""),
                "● is always the Y-axis log");

        // Rotating the house 90° swaps which world axis the horizontal log glyphs
        // land on; the Y-axis log is unchanged.
        ComponentContext eastContext = fixture.context(
                GenerationRuntime.defaults(), Orientation.of(Direction.EAST));
        Map<LocalPos, BlockIntent> east = byPosition(
                render(eastContext, logs, placement, List.of()).added);
        BlockSpec rotatedTangent = east.get(pos(placement, eastContext, 0, row)).state();
        assertEquals("minecraft:spruce_log", rotatedTangent.id());
        assertEquals("z", rotatedTangent.property("axis").orElse(""),
                "plan east maps to world south under Orientation.EAST");
        BlockSpec rotatedInward = east.get(pos(placement, eastContext, 1, row)).state();
        assertEquals("minecraft:spruce_log", rotatedInward.id());
        assertEquals("x", rotatedInward.property("axis").orElse(""),
                "plan north maps to world west under Orientation.EAST");
        BlockSpec rotatedVertical = east.get(pos(placement, eastContext, 2, row)).state();
        assertEquals("minecraft:spruce_log", rotatedVertical.id());
        assertEquals("y", rotatedVertical.property("axis").orElse(""));
    }

    private static ComponentPlacement componentPlacement(Fixture fixture) {
        return new ComponentPlacement(
                fixture.placement().room(), 0, 0, NORTH, Direction.EAST, NORTH, 3,
                fixture.placement().storeys(), false);
    }

    private static Map<Long, ComponentProfile.BoxShape> resolveBoxShapes(List<String> grid) {
        Map<Long, Character> glyphs = new LinkedHashMap<>();
        for (int row = 0; row < grid.size(); row++) {
            for (int col = 0; col < grid.get(row).length(); col++) {
                char glyph = grid.get(row).charAt(col);
                if (ComponentProfile.isBoxGlyph(glyph)) {
                    glyphs.put(ComponentProfile.boxCellKey(0, row, col), glyph);
                }
            }
        }
        return ComponentProfile.resolveBoxShapes(glyphs);
    }

    private static final class FurnitureCatalog implements BlockCatalog {
        private final String wood;
        private final List<String> colors;

        private FurnitureCatalog(String wood, List<String> colors) {
            this.wood = wood;
            this.colors = List.copyOf(colors);
        }

        @Override
        public boolean available(String blockId) {
            return blockId.startsWith("minecraft:")
                    || blockId.startsWith("another_furniture:");
        }

        @Override
        public List<String> tagIds(String tag) {
            if (tag.startsWith("minecraft:")) {
                return VanillaMaterialTags.DEFAULT.tagIds(tag);
            }
            return switch (tag) {
                case "another_furniture:sofas" -> colors.stream()
                        .map(color -> "another_furniture:" + color + "_sofa").toList();
                case "another_furniture:chairs" -> List.of(
                        "another_furniture:" + wood + "_chair");
                case "another_furniture:tables" -> List.of(
                        "another_furniture:" + wood + "_table");
                case "another_furniture:drawers" -> List.of(
                        "another_furniture:" + wood + "_drawer");
                case "another_furniture:curtains" -> colors.stream()
                        .map(color -> "another_furniture:" + color + "_curtain").toList();
                default -> List.of();
            };
        }
    }

    /**
     * Bundled furniture templates read their blocks from the list material slots
     * and feed glyph connections/facings into the state mappings. With an
     * Another Furniture catalog the sofas/chairs/tables/curtains carry their mod
     * states; without it the vanilla fallbacks keep the authored properties.
     */
    @Test
    void shippedTemplatesMapGlyphsToAnotherFurnitureStatesThroughMaterialSlots() {
        Fixture fixture = Fixture.create();
        String wood = "oak";
        StylePack plains = new PlainsStyleProfile();
        List<String> colors = MaterialResolver.chooseColors(0L,
                plains.materials().allowedColors(), plains.materials().maxColors());
        assertEquals(3, colors.size());
        String color = colors.get(0);
        String curtainColor = colors.get(2);
        FurnitureCatalog catalog = new FurnitureCatalog(wood, colors);
        GenerationRuntime runtime = new GenerationRuntime(
                catalog, ConfigLoader.loadBundledStateMappings(),
                ConfigLoader.loadBundledColors());
        MaterialPalette palette = MaterialResolver.resolve(
                new PlainsStyleProfile(), catalog, 0L);
        ComponentContext context = fixture.context(runtime, palette);
        StylePack pack = ConfigLoader.loadBundledStylePack("plains");

        // Unspecified furniture resolves to the default oak role; list slots
        // then pick one Another Furniture block for the whole building.
        String sofaId = palette.require(MaterialSlot.of("SOFA")).id();
        assertEquals("another_furniture:" + color + "_sofa", sofaId);
        assertEquals("list", palette.source(MaterialSlot.of("SOFA")));
        String chairId = palette.require(MaterialSlot.of("CHAIR")).id();
        assertEquals("another_furniture:" + wood + "_chair", chairId);
        String tableId = palette.require(MaterialSlot.of("TABLE")).id();
        assertEquals("another_furniture:" + wood + "_table", tableId);
        assertEquals("another_furniture:" + wood + "_drawer",
                palette.require(MaterialSlot.of("NIGHTSTAND")).id());
        assertEquals("another_furniture:" + curtainColor + "_curtain",
                palette.require(MaterialSlot.of("CURTAIN")).id());
        String bedId = palette.require(MaterialSlot.of("BED")).id();
        assertTrue(bedId.startsWith("minecraft:") && bedId.endsWith("_bed"), bedId);

        // Sofa box glyphs: connection maps to AF type, semantic facing to AF facing.
        ComponentProfile sofa = pack.furnitureTemplates().get("sofa_set");
        List<String> sofaGrid = sofa.widths().get(0).sections().get(0).grid();
        Map<Long, ComponentProfile.BoxShape> shapes = resolveBoxShapes(sofaGrid);
        TokenStateResolver resolver = new TokenStateResolver(context, sofa);
        ComponentPlacement preferred = new ComponentPlacement(
                fixture.placement().room(), 0, 0, NORTH, Direction.WEST, NORTH, 5,
                fixture.placement().storeys(), false);
        BlockSpec corner = boxState(resolver, sofa, shapes, sofaGrid, 0, 0, preferred);
        assertEquals(sofaId, corner.id());
        assertEquals("inner_right", corner.property("type").orElse(""));
        assertEquals("south", corner.property("facing").orElse(""),
                "AF sofa facing is the semantic front direction, not the stair flip");
        assertTrue(corner.property("waterlogged").isEmpty(),
                "AF 4.0.3 sofas do not declare waterlogged");
        assertTrue(corner.property("half").isEmpty(), "stair half must not leak into AF sofas");
        assertTrue(corner.property("shape").isEmpty(), "stair shape must not leak into AF sofas");
        BlockSpec topMiddle = boxState(resolver, sofa, shapes, sofaGrid, 0, 2, preferred);
        assertEquals("middle", topMiddle.property("type").orElse(""));
        assertEquals("south", topMiddle.property("facing").orElse(""));
        BlockSpec topRight = boxState(resolver, sofa, shapes, sofaGrid, 0, 4, preferred);
        assertEquals("left", topRight.property("type").orElse(""));
        BlockSpec sideMiddle = boxState(resolver, sofa, shapes, sofaGrid, 1, 0, preferred);
        assertEquals("middle", sideMiddle.property("type").orElse(""));
        assertEquals("west", sideMiddle.property("facing").orElse(""),
                "the left column faces ALONG_TANGENT (plan west → world west)");
        BlockSpec bottomLeft = boxState(resolver, sofa, shapes, sofaGrid, 2, 0, preferred);
        assertEquals("right", bottomLeft.property("type").orElse(""));
        assertEquals("west", bottomLeft.property("facing").orElse(""));
        BlockSpec sofaSlab = boxState(resolver, sofa, shapes, sofaGrid, 2, 2, preferred);
        assertEquals(PALETTE.require(MaterialSlot.of("TEA_TABLE")).id(), sofaSlab.id());
        assertEquals("bottom", sofaSlab.property("type").orElse(""));

        // Mirror frame swaps left/right types without changing the facing.
        ComponentPlacement mirrored = new ComponentPlacement(
                fixture.placement().room(), 0, 0, NORTH, Direction.EAST, NORTH, 5,
                fixture.placement().storeys(), false);
        BlockSpec mirroredCorner = boxState(resolver, sofa, shapes, sofaGrid, 0, 0, mirrored);
        assertEquals("inner_left", mirroredCorner.property("type").orElse(""));
        assertEquals("south", mirroredCorner.property("facing").orElse(""));
        BlockSpec mirroredTopRight = boxState(resolver, sofa, shapes, sofaGrid, 0, 4, mirrored);
        assertEquals("right", mirroredTopRight.property("type").orElse(""));
        BlockSpec mirroredBottomLeft = boxState(resolver, sofa, shapes, sofaGrid, 2, 0, mirrored);
        assertEquals("left", mirroredBottomLeft.property("type").orElse(""));
        BlockSpec mirroredSide = boxState(resolver, sofa, shapes, sofaGrid, 1, 0, mirrored);
        assertEquals("middle", mirroredSide.property("type").orElse(""));
        assertEquals("east", mirroredSide.property("facing").orElse(""));

        // Dining set: table + chairs on the CHAIR slot; bottom chairs flip the
        // stair facing for the vanilla default but keep the semantic front for
        // the AF chair mapping.
        ComponentProfile dining = pack.furnitureTemplates().get("dining_table_set");
        ComponentPlacement diningPlacement = new ComponentPlacement(
                fixture.placement().room(), 0, 0, NORTH, Direction.WEST, NORTH, 3,
                fixture.placement().storeys(), false);
        TokenStateResolver diningResolver = new TokenStateResolver(context, dining);
        BlockSpec table = diningResolver.state('T', diningPlacement);
        assertEquals(tableId, table.id());
        assertEquals("south", table.property("facing").orElse(""));
        assertEquals("true", table.property("leg_1").orElse(""));
        assertEquals("true", table.property("leg_4").orElse(""));
        assertTrue(table.property("waterlogged").isEmpty(),
                "AF 4.0.3 tables do not declare waterlogged");
        assertTrue(table.property("bottom").isEmpty(),
                "scaffolding bottom must not leak into the mapped mod block");
        assertTrue(table.property("distance").isEmpty(),
                "scaffolding distance must not leak into the mapped mod block");
        BlockSpec frontChair = diningResolver.state('↓', diningPlacement);
        assertEquals(chairId, frontChair.id());
        assertEquals("south", frontChair.property("facing").orElse(""));
        assertEquals("false", frontChair.property("tucked").orElse(""));
        assertEquals("1", frontChair.property("variant").orElse(""));
        assertTrue(frontChair.property("waterlogged").isEmpty(),
                "AF 4.0.3 chairs do not declare waterlogged");
        assertTrue(frontChair.property("half").isEmpty(), "stair half must not leak into chairs");
        BlockSpec backChair = diningResolver.state('↑', diningPlacement);
        assertEquals(chairId, backChair.id());
        assertEquals("north", backChair.property("facing").orElse(""),
                "TOWARD_WALL semantic front is world north here");

        // Bed tokens read the BED/NIGHTSTAND list slots; the nightstand drawer
        // mapping supplies facing/open. One B token fills both halves:
        // AutoBlockProperties derives part/occupied/facing from the paired
        // cells and the resolver orients TOWARD_WALL into the world frame.
        ComponentProfile bed = pack.furnitureTemplates().get("bed_set");
        ComponentProfile.TokenAction bedToken = bed.actionAt('B');
        Map<Long, Map<String, String>> bedAuto = AutoBlockProperties.resolve(List.of(
                new AutoBlockProperties.Cell(1, 0, 1, bedToken, bedId),
                new AutoBlockProperties.Cell(1, 0, 2, bedToken, bedId),
                new AutoBlockProperties.Cell(1, 1, 1, bedToken, bedId),
                new AutoBlockProperties.Cell(1, 1, 2, bedToken, bedId)));
        TokenStateResolver bedResolver = new TokenStateResolver(context, bed);
        BlockSpec head = bedResolver.state('B', preferred,
                bedAuto.get(ComponentProfile.boxCellKey(1, 0, 1)));
        assertEquals(bedId, head.id());
        assertEquals("north", head.property("facing").orElse(""), "beds face the wall");
        assertEquals("head", head.property("part").orElse(""));
        assertEquals("false", head.property("occupied").orElse(""));
        BlockSpec foot = bedResolver.state('B', preferred,
                bedAuto.get(ComponentProfile.boxCellKey(1, 1, 1)));
        assertEquals(bedId, foot.id());
        assertEquals("foot", foot.property("part").orElse(""));
        assertEquals("north", foot.property("facing").orElse(""),
                "both bed halves share the TOWARD_WALL facing");
        assertEquals("false", foot.property("occupied").orElse(""));
        BlockSpec nightstand = bedResolver.state('N', preferred);
        assertEquals("another_furniture:" + wood + "_drawer", nightstand.id());
        assertEquals("south", nightstand.property("facing").orElse(""));
        assertEquals("false", nightstand.property("open").orElse(""));

        // Curtains (window_wall_1 b/e) read the CURTAIN slot and the curtain
        // mapping; without Another Furniture the slot is absent, the curtain
        // token is omitted, and the window pane still resolves.
        ComponentProfile window = ConfigLoader.loadBundledComponentProfile("window_wall_1");
        ComponentPlacement curtainPlacement = new ComponentPlacement(
                fixture.placement().room(), 0, 0, NORTH, Direction.EAST, NORTH, 3,
                fixture.placement().storeys(), false);
        TokenStateResolver windowResolver = new TokenStateResolver(context, window);
        BlockSpec curtain = windowResolver.state('b', curtainPlacement);
        assertTrue(curtain != null, "AF curtain must resolve");
        assertEquals("another_furniture:" + curtainColor + "_curtain", curtain.id());
        assertEquals("south", curtain.property("facing").orElse(""));
        assertEquals("down", curtain.property("vertical").orElse(""));
        assertEquals("middle", curtain.property("horizontal").orElse(""));
        assertEquals("true", curtain.property("open").orElse(""));
        assertTrue(curtain.property("waterlogged").isEmpty(),
                "AF 4.0.3 curtains do not declare waterlogged");
        BlockSpec topCurtain = windowResolver.state('e', curtainPlacement);
        assertEquals("another_furniture:" + curtainColor + "_curtain", topCurtain.id());
        assertEquals("up", topCurtain.property("vertical").orElse(""));
        assertEquals("middle", topCurtain.property("horizontal").orElse(""));
        ComponentContext vanilla = fixture.context(Map.of(), fixture.roofY);
        assertNull(new TokenStateResolver(vanilla, window).state('b', curtainPlacement),
                "an absent CURTAIN slot omits the token");
        BlockSpec pane = new TokenStateResolver(vanilla, window).state('G', curtainPlacement);
        assertEquals("minecraft:light_blue_stained_glass_pane", pane.id());
    }

    /**
     * Auto door leaves: a DOOR token without half writes lower at the token row
     * and upper at y+1 with the same facing and run-ordered hinges. A NONE row
     * at offset 2 must not write over the automatically claimed upper cell.
     */
    @Test
    void autoDoorLeavesPairLowerAndUpperAndOrderHingesByRun() {
        Fixture fixture = Fixture.create();
        ComponentContext context = fixture.context(Map.of(), fixture.roofY);
        int y = fixture.floorY + 1;
        ComponentPlacement p3 = fixture.placement();

        // Single leaf: auto hinge left, placement-derived facing on both halves.
        ComponentProfile single = ConfigLoader.parseComponentProfile("""
                {"id":"auto_door_single","wall":{"line":0},"tokens":{
                  "D":{"kind":"DOOR","slot":"DOOR"},".":"NONE"},
                 "widths":[{"width":3,"sections":[
                   {"anchors":["STOREY_1"],"offset":1,"grid":["...","...",".D."]},
                   {"anchors":["STOREY_1"],"offset":2,"grid":["...","...","..."]},
                   {"anchors":["STOREY_1"],"offset":3,"grid":["...","...","..."]},
                   {"anchors":["STOREY_1"],"offset":4,"grid":["...","...","..."]}]}]}
                """);
        Map<LocalPos, BlockIntent> singleOut = byPosition(
                render(context, single, p3, List.of()).added);
        assertEquals(2, singleOut.size(), "one auto leaf writes exactly lower and upper");
        BlockIntent lower = singleOut.get(gridPos(p3, context, 2, 1, 3, y));
        BlockIntent upper = singleOut.get(gridPos(p3, context, 2, 1, 3, y + 1));
        assertNotNull(lower, "auto door lower half sits at the token row");
        assertNotNull(upper, "auto door upper half sits at y+1");
        assertEquals(PALETTE.door().id(), lower.state().id());
        assertEquals(PALETTE.door().id(), upper.state().id());
        assertEquals("lower", lower.state().property("half").orElse(""));
        assertEquals("upper", upper.state().property("half").orElse(""));
        assertEquals("left", lower.state().property("hinge").orElse(""));
        assertEquals("left", upper.state().property("hinge").orElse(""));
        assertEquals("north", lower.state().property("facing").orElse(""),
                "door facing comes from the placement, not the token");
        assertEquals("north", upper.state().property("facing").orElse(""));
        assertNull(singleOut.get(gridPos(p3, context, 2, 1, 3, y + 2)),
                "the offset-2 NONE row must not write above the auto upper half");

        // Two adjacent auto leaves: first column hinge right, second left.
        ComponentProfile dbl = ConfigLoader.parseComponentProfile("""
                {"id":"auto_door_double","wall":{"line":0},"tokens":{
                  "D":{"kind":"DOOR","slot":"DOOR"},".":"NONE"},
                 "widths":[{"width":4,"sections":[
                   {"anchors":["STOREY_1"],"offset":1,
                    "grid":["....","....",".DD."]},
                   {"anchors":["STOREY_1"],"offset":2,
                    "grid":["....","....","...."]},
                   {"anchors":["STOREY_1"],"offset":3,
                    "grid":["....","....","...."]},
                   {"anchors":["STOREY_1"],"offset":4,
                    "grid":["....","....","...."]}]}]}
                """);
        ComponentPlacement p4 = placementOfWidth(fixture, 4);
        Map<LocalPos, BlockIntent> doubleOut = byPosition(
                render(context, dbl, p4, List.of()).added);
        assertEquals(4, doubleOut.size(), "a double door writes two columns of leaves");
        for (int col = 1; col <= 2; col++) {
            String expectedHinge = col == 1 ? "right" : "left";
            for (int dy = 0; dy <= 1; dy++) {
                BlockIntent leaf = doubleOut.get(
                        gridPos(p4, context, 2, col, 4, y + dy));
                assertNotNull(leaf, "missing double-door leaf col " + col + " dy " + dy);
                assertEquals(expectedHinge, leaf.state().property("hinge").orElse(""),
                        "double-door hinge order, col " + col);
                assertEquals(dy == 0 ? "lower" : "upper",
                        leaf.state().property("half").orElse(""));
                assertEquals("north", leaf.state().property("facing").orElse(""));
            }
        }

        // A run longer than two leaves: last column left, all earlier right.
        ComponentProfile run3 = ConfigLoader.parseComponentProfile("""
                {"id":"auto_door_run3","wall":{"line":0},"tokens":{
                  "D":{"kind":"DOOR","slot":"DOOR"},".":"NONE"},
                 "widths":[{"width":5,"sections":[
                   {"anchors":["STOREY_1"],"offset":1,
                    "grid":[".....",".....",".DDD."]},
                   {"anchors":["STOREY_1"],"offset":2,
                    "grid":[".....",".....","....."]},
                   {"anchors":["STOREY_1"],"offset":3,
                    "grid":[".....",".....","....."]},
                   {"anchors":["STOREY_1"],"offset":4,
                    "grid":[".....",".....","....."]}]}]}
                """);
        ComponentPlacement p5 = placementOfWidth(fixture, 5);
        Map<LocalPos, BlockIntent> runOut = byPosition(
                render(context, run3, p5, List.of()).added);
        assertEquals(6, runOut.size(), "a three-leaf run writes three full door pairs");
        for (int col = 1; col <= 3; col++) {
            String expectedHinge = col == 3 ? "left" : "right";
            for (int dy = 0; dy <= 1; dy++) {
                BlockIntent leaf = runOut.get(gridPos(p5, context, 2, col, 5, y + dy));
                assertNotNull(leaf);
                assertEquals(expectedHinge, leaf.state().property("hinge").orElse(""),
                        "run>2 puts left only on the last column, col " + col);
            }
        }
    }

    /**
     * Explicit half/hinge keeps the legacy single-cell behaviour and overrides
     * the automatic single-leaf hinge when mixed with an omitted half.
     */
    @Test
    void explicitDoorHalvesAndHingesKeepLegacyBehavior() {
        Fixture fixture = Fixture.create();
        ComponentContext context = fixture.context(Map.of(), fixture.roofY);
        int y = fixture.floorY + 1;
        ComponentPlacement p3 = fixture.placement();

        ComponentProfile explicit = ConfigLoader.parseComponentProfile("""
                {"id":"explicit_door","wall":{"line":0},"tokens":{
                  "l":{"kind":"DOOR","slot":"DOOR","half":"LOWER","hinge":"RIGHT"},
                  "U":{"kind":"DOOR","slot":"DOOR","half":"UPPER","hinge":"LEFT"},
                  ".":"NONE"},
                 "widths":[{"width":3,"sections":[
                   {"anchors":["STOREY_1"],"offset":1,"grid":["...","...",".l."]},
                   {"anchors":["STOREY_1"],"offset":2,"grid":["...","...",".U."]},
                   {"anchors":["STOREY_1"],"offset":3,"grid":["...","...","..."]},
                   {"anchors":["STOREY_1"],"offset":4,"grid":["...","...","..."]}]}]}
                """);
        Map<LocalPos, BlockIntent> out = byPosition(
                render(context, explicit, p3, List.of()).added);
        assertEquals(2, out.size());
        BlockIntent lower = out.get(gridPos(p3, context, 2, 1, 3, y));
        BlockIntent upper = out.get(gridPos(p3, context, 2, 1, 3, y + 1));
        assertNotNull(lower);
        assertNotNull(upper);
        assertEquals("lower", lower.state().property("half").orElse(""));
        assertEquals("right", lower.state().property("hinge").orElse(""));
        assertEquals("upper", upper.state().property("half").orElse(""));
        assertEquals("left", upper.state().property("hinge").orElse(""));
        assertEquals("north", lower.state().property("facing").orElse(""));
        assertEquals("north", upper.state().property("facing").orElse(""));

        // Explicit LOWER must not grow an automatic upper half.
        ComponentProfile lowerOnly = ConfigLoader.parseComponentProfile("""
                {"id":"explicit_door_lower_only","wall":{"line":0},"tokens":{
                  "l":{"kind":"DOOR","slot":"DOOR","half":"LOWER","hinge":"LEFT"},
                  ".":"NONE"},
                 "widths":[{"width":3,"sections":[
                   {"anchors":["STOREY_1"],"offset":1,"grid":["...","...",".l."]},
                   {"anchors":["STOREY_1"],"offset":2,"grid":["...","...","..."]},
                   {"anchors":["STOREY_1"],"offset":3,"grid":["...","...","..."]},
                   {"anchors":["STOREY_1"],"offset":4,"grid":["...","...","..."]}]}]}
                """);
        Map<LocalPos, BlockIntent> lowerOnlyOut = byPosition(
                render(context, lowerOnly, p3, List.of()).added);
        assertEquals(1, lowerOnlyOut.size(),
                "an explicit half keeps the old single-cell write");
        assertNull(lowerOnlyOut.get(gridPos(p3, context, 2, 1, 3, y + 1)));

        // Auto half with an explicit hinge still writes the pair, both with
        // the authored hinge instead of the single-leaf default left.
        ComponentProfile hinged = ConfigLoader.parseComponentProfile("""
                {"id":"auto_door_hinge","wall":{"line":0},"tokens":{
                  "h":{"kind":"DOOR","slot":"DOOR","hinge":"RIGHT"},".":"NONE"},
                 "widths":[{"width":3,"sections":[
                   {"anchors":["STOREY_1"],"offset":1,"grid":["...","...",".h."]},
                   {"anchors":["STOREY_1"],"offset":2,"grid":["...","...","..."]},
                   {"anchors":["STOREY_1"],"offset":3,"grid":["...","...","..."]},
                   {"anchors":["STOREY_1"],"offset":4,"grid":["...","...","..."]}]}]}
                """);
        Map<LocalPos, BlockIntent> hingedOut = byPosition(
                render(context, hinged, p3, List.of()).added);
        assertEquals(2, hingedOut.size());
        BlockIntent hingedLower = hingedOut.get(gridPos(p3, context, 2, 1, 3, y));
        BlockIntent hingedUpper = hingedOut.get(gridPos(p3, context, 2, 1, 3, y + 1));
        assertNotNull(hingedLower);
        assertNotNull(hingedUpper);
        assertEquals("right", hingedLower.state().property("hinge").orElse(""));
        assertEquals("right", hingedUpper.state().property("hinge").orElse(""));
        assertEquals("lower", hingedLower.state().property("half").orElse(""));
        assertEquals("upper", hingedUpper.state().property("half").orElse(""));
    }

    /**
     * The auto upper half replaces the wall under OPENING precedence, outranks
     * any higher incumbent priority, and claims the cell so a later section
     * (the offset-2 NONE row in the shipped tables, or any token) cannot rewrite it.
     */
    @Test
    void autoDoorUpperOverridesWallPriorityAndClaimsTheCell() {
        Fixture fixture = Fixture.create();
        ComponentPlacement p3 = fixture.placement();
        ComponentContext context = fixture.context(Map.of(), fixture.roofY);
        int y = fixture.floorY + 1;
        LocalPos lowerPos = gridPos(p3, context, 2, 1, 3, y);
        LocalPos upperPos = gridPos(p3, context, 2, 1, 3, y + 1);
        int upperOldPriority = HouseBlockPlanner.COMPONENT_PRIORITY + 25;
        List<BlockIntent> initial = new ArrayList<>();
        initial.add(new BlockIntent(lowerPos, PALETTE.wall(), "wall",
                HouseBlockPlanner.WALL_PRIORITY));
        initial.add(new BlockIntent(upperPos, PALETTE.wall(), "wall", upperOldPriority));

        ComponentProfile profile = ConfigLoader.parseComponentProfile("""
                {"id":"auto_door_claims","wall":{"line":0},"tokens":{
                  "D":{"kind":"DOOR","slot":"DOOR"},
                  "F":{"kind":"MATERIAL","slot":"FENCE"},
                  ".":"NONE"},
                 "widths":[{"width":3,"sections":[
                   {"anchors":["STOREY_1"],"offset":1,"grid":["...","...",".D."]},
                   {"anchors":["STOREY_1"],"offset":2,"grid":["...","...",".F."]},
                   {"anchors":["STOREY_1"],"offset":3,"grid":["...","...","..."]},
                   {"anchors":["STOREY_1"],"offset":4,"grid":["...","...","..."]}]}]}
                """);
        Rendered rendered = render(context, profile, p3, initial);
        Map<LocalPos, BlockIntent> added = byPosition(rendered.added);
        assertEquals(2, added.size(), "only the lower and upper door leaves are emitted");
        BlockIntent lower = added.get(lowerPos);
        BlockIntent upper = added.get(upperPos);
        assertNotNull(lower);
        assertNotNull(upper);
        assertEquals(PALETTE.door().id(), lower.state().id());
        assertEquals(PALETTE.door().id(), upper.state().id());
        assertEquals("lower", lower.state().property("half").orElse(""));
        assertEquals("upper", upper.state().property("half").orElse(""));
        assertTrue(lower.priority() > HouseBlockPlanner.WALL_PRIORITY);
        assertEquals(upperOldPriority + 1, upper.priority(),
                "the upper half must outrank the wall it replaces");
        assertTrue(upper.priority() > lower.priority(),
                "a higher incumbent priority stays above the lower leaf");
        assertEquals(PALETTE.door().id(), rendered.world.get(upperPos).state().id(),
                "the claimed upper half must not be rewritten by the offset-2 token");
    }

    /**
     * Auto chest properties: facing is the oriented semantic facing, type is
     * derived in the template frame and swapped left/right under a mirror
     * (clockwise tangent) furniture placement; explicit properties still win.
     */
    @Test
    void autoChestPropertiesOrientAndSwapSidesInMirrorFrames() {
        Fixture fixture = Fixture.create();
        ComponentContext context = fixture.context(Map.of(), fixture.roofY);
        ComponentProfile chest = ConfigLoader.parseComponentProfile("""
                {"id":"chest_test","kind":"furniture","placement":{"type":"room"},
                 "origin":[0,0],"wall":{"distance":[0]},
                 "tokens":{"C":{"slot":"CHEST"}},
                 "glyphSlots":{},
                 "widths":[{"width":2,"sections":[{"anchors":["STOREY_1"],"offset":1,
                   "grid":["CC"]}]}]}
                """);
        ComponentProfile.TokenAction chestAction = chest.actionAt('C');
        assertEquals(ComponentProfile.TokenKind.MATERIAL, chestAction.kind());
        assertEquals(TokenFacing.INTO_ROOM, chestAction.facing(),
                "omitted kind/facing still orient the chest into the room");
        Map<Long, Map<String, String>> auto = AutoBlockProperties.resolve(List.of(
                new AutoBlockProperties.Cell(1, 0, 0, chestAction, "minecraft:chest"),
                new AutoBlockProperties.Cell(1, 0, 1, chestAction, "minecraft:chest")));
        Map<String, String> leftAuto = auto.get(ComponentProfile.boxCellKey(1, 0, 0));
        Map<String, String> rightAuto = auto.get(ComponentProfile.boxCellKey(1, 0, 1));
        assertNotNull(leftAuto);
        assertNotNull(rightAuto);
        assertEquals("left", leftAuto.get("type"),
                "col 0 has its chest neighbour on the clockwise side");
        assertEquals("right", rightAuto.get("type"));
        assertEquals("INTO_ROOM", leftAuto.get("facing"));

        TokenStateResolver resolver = new TokenStateResolver(context, chest);
        ComponentPlacement preferred = new ComponentPlacement(
                fixture.placement().room(), 0, 0, NORTH, Direction.WEST, NORTH, 2,
                fixture.placement().storeys(), false);
        BlockSpec left = resolver.state('C', preferred, leftAuto);
        BlockSpec right = resolver.state('C', preferred, rightAuto);
        assertNotNull(left);
        assertNotNull(right);
        assertEquals("minecraft:chest", left.id());
        assertEquals("left", left.property("type").orElse(""));
        assertEquals("right", right.property("type").orElse(""));
        assertEquals("south", left.property("facing").orElse(""),
                "INTO_ROOM is oriented into the world frame");
        assertEquals(left.property("facing"), right.property("facing"));

        // Mirror frame: the tangent flips to EAST, so the same template-frame
        // neighbour now sits on the counter-clockwise world side. The auto type
        // swaps while the semantic facing stays world-south.
        ComponentPlacement mirrored = new ComponentPlacement(
                fixture.placement().room(), 0, 0, NORTH, Direction.EAST, NORTH, 2,
                fixture.placement().storeys(), false);
        BlockSpec mirroredLeft = resolver.state('C', mirrored, leftAuto);
        BlockSpec mirroredRight = resolver.state('C', mirrored, rightAuto);
        assertNotNull(mirroredLeft);
        assertNotNull(mirroredRight);
        assertEquals("right", mirroredLeft.property("type").orElse(""));
        assertEquals("left", mirroredRight.property("type").orElse(""));
        assertEquals("south", mirroredLeft.property("facing").orElse(""));
        assertEquals("south", mirroredRight.property("facing").orElse(""));

        // Explicit properties override auto values.
        ComponentProfile explicit = ConfigLoader.parseComponentProfile("""
                {"id":"chest_explicit","kind":"furniture","placement":{"type":"room"},
                 "origin":[0,0],"wall":{"distance":[0]},
                 "tokens":{"E":{"kind":"MATERIAL","slot":"CHEST","facing":"INTO_ROOM",
                   "properties":{"type":"right"}}},
                 "glyphSlots":{},
                 "widths":[{"width":2,"sections":[{"anchors":["STOREY_1"],"offset":1,
                   "grid":["EE"]}]}]}
                """);
        ComponentProfile.TokenAction explicitAction = explicit.actionAt('E');
        Map<Long, Map<String, String>> explicitAuto = AutoBlockProperties.resolve(List.of(
                new AutoBlockProperties.Cell(1, 0, 0, explicitAction, "minecraft:chest"),
                new AutoBlockProperties.Cell(1, 0, 1, explicitAction, "minecraft:chest")));
        TokenStateResolver explicitResolver = new TokenStateResolver(context, explicit);
        BlockSpec overridden = explicitResolver.state('E', preferred,
                explicitAuto.get(ComponentProfile.boxCellKey(1, 0, 0)));
        assertNotNull(overridden);
        assertEquals("right", overridden.property("type").orElse(""),
                "authored type overrides the auto left");
        assertEquals("south", overridden.property("facing").orElse(""),
                "the auto semantic facing is still oriented into the world frame");
    }

    private static ComponentPlacement placementOfWidth(Fixture fixture, int width) {
        return new ComponentPlacement(
                fixture.placement().room(), 0, 0, NORTH, NORTH, width,
                fixture.placement().storeys(), false);
    }

    @Test
    void wallViewArrowGlyphBoundToChairMaterialKeepsGroundBaselineFacing() {
        Fixture fixture = Fixture.create();
        BlockCatalog af = new FurnitureCatalog("oak", List.of("white"));
        GenerationRuntime runtime = new GenerationRuntime(af,
                ConfigLoader.loadBundledStateMappings(), ConfigLoader.loadBundledColors());
        MaterialPalette palette = MaterialResolver.resolve(
                new PlainsStyleProfile(), af, 0L);
        ComponentContext context = fixture.context(runtime, palette);
        ComponentProfile viewProfile = ConfigLoader.parseCabinetProfile("""
                {"id":"wall_chair_test","placement":{"type":"cabinet"},"wall":{"distance":[0]},
                 "tokens":{"A":"CABINET"},"glyphSlots":{"STAIR":"CHAIR"},
                 "widths":[{"width":3,"view":"wall","layers":[
                   {"depth":0,"grid":["..↑"]}]}]}
                """);
        TokenStateResolver resolver = new TokenStateResolver(context, viewProfile);
        ComponentPlacement placement = placementOfWidth(fixture, 3);
        BlockSpec arrowChair = resolver.state('↑', placement);
        assertEquals("another_furniture:oak_chair", arrowChair.id(),
                "↑ with glyphSlots.STAIR=CHAIR uses the configured CHAIR material");
        assertEquals("false", arrowChair.property("tucked").orElse(""),
                "chair still goes through the normal state mapping");
        assertEquals("1", arrowChair.property("variant").orElse(""));
        ComponentProfile.TokenAction backToWall = new ComponentProfile.TokenAction(
                ComponentProfile.TokenKind.MATERIAL, MaterialSlot.of("CHAIR"), null,
                TokenFacing.TOWARD_WALL, null, null, null, Map.of(), false);
        BlockSpec reference = resolver.resolveState(
                BlockSpec.of("another_furniture:oak_chair"), backToWall, placement);
        assertEquals(reference.property("facing").orElse(""),
                arrowChair.property("facing").orElse(""),
                "↑ resolves TOWARD_WALL (away from room centre) in a view:wall cabinet exactly "
                        + "like the legacy floor-baseline template frame");
    }

    @Test
    void mcwNightstandUsesItsOwnReversedFacingWithoutChangingOtherCatalogs() {
        Fixture fixture = Fixture.create();
        ComponentProfile bed = ConfigLoader.loadBundledStylePack("plains")
                .furnitureTemplates().get("bed_set");
        ComponentPlacement placement = fixture.placement();

        ComponentContext vanillaContext = fixture.context(GenerationRuntime.defaults());
        BlockSpec barrel = new TokenStateResolver(vanillaContext, bed).state('N', placement);
        assertEquals("minecraft:barrel", barrel.id());
        String semanticFacing = barrel.property("facing").orElseThrow();
        String reversed = Direction.byName(semanticFacing).getOpposite().getSerializedName();

        BlockCatalog mcw = new BlockCatalog() {
            @Override
            public boolean available(String blockId) {
                return blockId.startsWith("minecraft:") || blockId.startsWith("mcwfurnitures:");
            }

            @Override
            public List<String> tagIds(String tag) {
                return switch (tag) {
                    case "mcwfurnitures:drawer_counter" ->
                            List.of("mcwfurnitures:oak_drawer_counter");
                    case "mcwfurnitures:double_drawer_counter" ->
                            List.of("mcwfurnitures:oak_double_drawer_counter");
                    default -> VanillaMaterialTags.DEFAULT.tagIds(tag);
                };
            }
        };
        GenerationRuntime mcwRuntime = new GenerationRuntime(mcw,
                ConfigLoader.loadBundledStateMappings(), ConfigLoader.loadBundledColors());
        MaterialPalette mcwPalette = MaterialResolver.resolve(
                new PlainsStyleProfile(), mcw, 0L);
        ComponentContext mcwContext = fixture.context(mcwRuntime, mcwPalette);
        BlockSpec mcwNightstand = new TokenStateResolver(mcwContext, bed)
                .state('N', placement);
        assertTrue(mcwNightstand.id().equals("mcwfurnitures:oak_drawer_counter")
                        || mcwNightstand.id().equals("mcwfurnitures:oak_double_drawer_counter"),
                mcwNightstand.id());
        assertEquals(reversed, mcwNightstand.property("facing").orElse(""),
                "MCW counter/drawer-counter facing is opposite the visual front; the pinned "
                        + "N token facing must not overwrite the mapped direction");
        assertTrue(mcwNightstand.property("open").isEmpty(),
                "open=false is for AF/vanilla drawers and must not leak into MCW counters");

        GenerationRuntime afRuntime = new GenerationRuntime(
                new FurnitureCatalog("oak", List.of("white")),
                ConfigLoader.loadBundledStateMappings(), ConfigLoader.loadBundledColors());
        MaterialPalette afPalette = MaterialResolver.resolve(new PlainsStyleProfile(),
                new FurnitureCatalog("oak", List.of("white")), 0L);
        BlockSpec afDrawer = new TokenStateResolver(
                fixture.context(afRuntime, afPalette), bed).state('N', placement);
        assertEquals("another_furniture:oak_drawer", afDrawer.id());
        assertEquals(semanticFacing, afDrawer.property("facing").orElse(""),
                "AF drawers keep facing = semantic INTO_ROOM");
        assertEquals("false", afDrawer.property("open").orElse(""));

        BlockSpec mcwCounter = new TokenStateResolver(mcwContext, bed).resolveState(
                BlockSpec.of("mcwfurnitures:oak_double_drawer_counter"),
                bed.actionAt('N'), placement);
        assertEquals(reversed, mcwCounter.property("facing").orElse(""),
                "both single and double drawer counters use the same per-mod mapping");
    }

    private static LocalPos gridPos(
            ComponentPlacement placement, ComponentContext context,
            int depth, int col, int width, int y) {
        int[] cell = placement.cell(depth, col - (width - 1) / 2);
        return new LocalPos(cell[0], y - context.floorY(),
                cell[1] + HouseBlockPlanner.FORWARD_OFFSET);
    }

    /**
     * resolveState applies state mappings of a concrete per-cell cabinet block:
     * mappings give barrel/chiseled/shelf/table/drawer their facing (and table
     * legs, shelf horizontal, barrel open), bookshelf stays un-mapped, air is
     * the AIR marker, and RANDOM actions resolve like MATERIAL.
     */
    @Test
    void resolveStateAppliesStateMappingsToConcreteCabinetBlocks() {
        Fixture fixture = Fixture.create();
        GenerationRuntime runtime = new GenerationRuntime(
                VanillaMaterialTags.DEFAULT, ConfigLoader.loadBundledStateMappings(),
                ConfigLoader.loadBundledColors());
        ComponentContext context = fixture.context(runtime);
        ComponentPlacement placement = new ComponentPlacement(
                fixture.placement().room(), 0, 0, NORTH, Direction.WEST, NORTH, 3,
                fixture.placement().storeys(), false);
        ComponentProfile cabinet = ConfigLoader.loadBundledStylePack("plains")
                .cabinetTemplates().get("living_cabinet");
        TokenStateResolver resolver = new TokenStateResolver(context, cabinet);
        ComponentProfile.TokenAction material = new ComponentProfile.TokenAction(
                ComponentProfile.TokenKind.MATERIAL, MaterialSlot.of("CABINET"), null,
                TokenFacing.INTO_ROOM, null, null, null, Map.of(), false);

        // barrel: facing is the world INTO_ROOM direction, open=false from mapping.
        BlockSpec barrel = resolver.resolveState(
                BlockSpec.of("minecraft:barrel"), material, placement);
        assertEquals("minecraft:barrel", barrel.id());
        assertEquals("south", barrel.property("facing").orElse(""),
                "INTO_ROOM with plan inward north maps to world south");
        assertEquals("false", barrel.property("open").orElse(""));
        assertEquals(2, barrel.properties().size(), "only facing/open, no vanilla leakage");

        // chiseled_bookshelf: only facing.
        BlockSpec chiseled = resolver.resolveState(
                BlockSpec.of("minecraft:chiseled_bookshelf"), material, placement);
        assertEquals("minecraft:chiseled_bookshelf", chiseled.id());
        assertEquals(Map.of("facing", "south"), chiseled.properties());

        // AF oak table: facing + four legs from its mapping.
        BlockSpec table = resolver.resolveState(
                BlockSpec.of("another_furniture:oak_table"), material, placement);
        assertEquals("another_furniture:oak_table", table.id());
        assertEquals("south", table.property("facing").orElse(""));
        for (String leg : List.of("leg_1", "leg_2", "leg_3", "leg_4")) {
            assertEquals("true", table.property(leg).orElse(""), leg);
        }
        assertTrue(table.property("waterlogged").isEmpty());

        // AF drawer and shelf mappings.
        BlockSpec drawer = resolver.resolveState(
                BlockSpec.of("another_furniture:oak_drawer"), material, placement);
        assertEquals("south", drawer.property("facing").orElse(""));
        assertEquals("false", drawer.property("open").orElse(""));
        BlockSpec shelf = resolver.resolveState(
                BlockSpec.of("another_furniture:oak_shelf"), material, placement);
        assertEquals("south", shelf.property("facing").orElse(""));
        assertEquals("single", shelf.property("horizontal").orElse(""));

        // unmapped vanilla bookshelf keeps no state properties.
        BlockSpec bookshelf = resolver.resolveState(
                BlockSpec.of("minecraft:bookshelf"), material, placement);
        assertEquals("minecraft:bookshelf", bookshelf.id());
        assertTrue(bookshelf.properties().isEmpty(),
                "an unmapped cabinet block must not inherit facing/legs/waterlogged");

        // minecraft:air is the empty-cell marker; null block stays null.
        assertEquals(BlockSpec.AIR, resolver.resolveState(
                BlockSpec.of("minecraft:air"), material, placement));
        assertNull(resolver.resolveState(null, material, placement));

        // RANDOM actions follow the same MATERIAL mapping path.
        ComponentProfile.TokenAction random = new ComponentProfile.TokenAction(
                ComponentProfile.TokenKind.RANDOM, null, null, TokenFacing.INTO_ROOM,
                null, null, null, Map.of(), false,
                List.of(ComponentProfile.RandomChoice.slot(MaterialSlot.of("CABINET"), 1)));
        assertEquals(barrel, resolver.resolveState(
                BlockSpec.of("minecraft:barrel"), random, placement),
                "a RANDOM action resolves the chosen block state exactly like MATERIAL");

        // Explicit token properties still override mapped values.
        ComponentProfile.TokenAction opened = new ComponentProfile.TokenAction(
                ComponentProfile.TokenKind.MATERIAL, MaterialSlot.of("CABINET"), null,
                TokenFacing.INTO_ROOM, null, null, null, Map.of("open", "true"), false);
        BlockSpec openedBarrel = resolver.resolveState(
                BlockSpec.of("minecraft:barrel"), opened, placement);
        assertEquals("true", openedBarrel.property("open").orElse(""));
        assertEquals("south", openedBarrel.property("facing").orElse(""));

        // Under a rotated orientation the mapping facing follows the world frame.
        ComponentContext eastContext = fixture.context(runtime,
                Orientation.of(Direction.EAST));
        TokenStateResolver eastResolver = new TokenStateResolver(eastContext, cabinet);
        BlockSpec eastBarrel = eastResolver.resolveState(
                BlockSpec.of("minecraft:barrel"), material, placement);
        String expectedEast = Orientation.of(Direction.EAST)
                .toWorldDirection(NORTH).getSerializedName();
        assertEquals(expectedEast, eastBarrel.property("facing").orElse(""));
        assertFalse("south".equals(expectedEast), "rotated world facing must differ");
    }

    @Test
    void farmersDelightKitchenStatesPreserveFunctionalDirectionsAndSupport() {
        Fixture fixture = Fixture.create();
        ComponentContext context = fixture.context(new GenerationRuntime(
                VanillaMaterialTags.DEFAULT, ConfigLoader.loadBundledStateMappings(),
                ConfigLoader.loadBundledColors()));
        ComponentPlacement placement = new ComponentPlacement(
                fixture.placement().room(), 0, 0, NORTH, Direction.WEST, NORTH, 3,
                fixture.placement().storeys(), false);
        ComponentProfile kitchen = ConfigLoader.loadBundledStylePack("plains")
                .cabinetTemplates().get("kitchen_cabinet");
        TokenStateResolver resolver = new TokenStateResolver(
                context, kitchen);

        BlockSpec board = resolver.resolveState(
                BlockSpec.of("farmersdelight:cutting_board"), kitchen.actionAt('K'), placement);
        assertEquals("south", board.property("facing").orElse(""));
        assertTrue(board.property("waterlogged").isEmpty());

        BlockSpec basket = resolver.resolveState(
                BlockSpec.of("farmersdelight:wooden_basket"), kitchen.actionAt('B'), placement);
        assertEquals("up", basket.property("facing").orElse(""),
                "the floor basket collects the diagonally elevated board output");
        assertTrue(basket.property("enabled").isEmpty(),
                "FarmersDelight 1.3.4 baskets have no enabled property");
        assertTrue(basket.property("waterlogged").isEmpty());
        BlockSpec cauldronFallback = resolver.resolveState(
                BlockSpec.of("minecraft:cauldron"), kitchen.actionAt('B'), placement);
        assertEquals("minecraft:cauldron", cauldronFallback.id());
        assertTrue(cauldronFallback.properties().isEmpty(),
                "the cauldron fallback must not inherit basket facing/enabled");

        BlockSpec cabinet = resolver.resolveState(
                BlockSpec.of("farmersdelight:oak_cabinet"), kitchen.actionAt('C'), placement);
        assertEquals(Map.of("facing", "south", "open", "false"), cabinet.properties());
        BlockSpec stove = resolver.resolveState(
                BlockSpec.of("farmersdelight:stove"), kitchen.actionAt('S'), placement);
        assertEquals(Map.of("facing", "south", "lit", "false"), stove.properties());
        BlockSpec pot = resolver.resolveState(
                BlockSpec.of("farmersdelight:cooking_pot"), kitchen.actionAt('P'), placement);
        assertEquals("none", pot.property("support").orElse(""));
        assertEquals("south", pot.property("facing").orElse(""));
        BlockSpec skillet = resolver.resolveState(
                BlockSpec.of("farmersdelight:skillet"), kitchen.actionAt('P'), placement);
        assertEquals("north", skillet.property("facing").orElse(""),
                "skillet handle/pan faces opposite the pot while sharing token P");
        assertEquals("false", skillet.property("support").orElse(""));
        assertEquals(BlockSpec.AIR, resolver.resolveState(
                BlockSpec.AIR, kitchen.actionAt('P'), placement));
        BlockSpec smoker = resolver.resolveState(
                BlockSpec.of("minecraft:smoker"), kitchen.actionAt('S'), placement);
        assertEquals(Map.of("facing", "south", "lit", "false"), smoker.properties());
        BlockSpec furnace = resolver.resolveState(
                BlockSpec.of("minecraft:furnace"), kitchen.actionAt('S'), placement);
        assertEquals(Map.of("facing", "south", "lit", "false"), furnace.properties());
    }

    @Test
    void autoDoorPreservesFixedBlockAndSkipsWholeDoorWhenUpperCellBlockedUnderMode2() {
        Fixture fixture = Fixture.create();
        ComponentContext context = fixture.context(Map.of(), fixture.roofY);
        ComponentPlacement placement = fixture.placement();
        var chestAction = new ComponentProfile.TokenAction(
                ComponentProfile.TokenKind.MATERIAL, MaterialSlot.WALL, null,
                TokenFacing.INTO_ROOM, null, null, null, Map.of(), false);
        var enderResolved = AutoBlockProperties.resolve(List.of(
                new AutoBlockProperties.Cell(1, 0, 0, chestAction, "minecraft:ender_chest"),
                new AutoBlockProperties.Cell(1, 0, 1, chestAction, "minecraft:ender_chest")));
        assertTrue(enderResolved.isEmpty(), "ender_chest must not be paired as a double chest");
        var chestResolved = AutoBlockProperties.resolve(List.of(
                new AutoBlockProperties.Cell(1, 0, 0, chestAction, "minecraft:chest"),
                new AutoBlockProperties.Cell(1, 0, 1, chestAction, "minecraft:chest")));
        assertEquals(2, chestResolved.size(), "ordinary chests still pair automatically");

        ComponentProfile profile = ConfigLoader.parseComponentProfile("""
                {
                  "id": "auto_door_test",
                  "tokens": {"D": {"kind": "DOOR", "block": {"id": "minecraft:spruce_door"}}},
                  "replaceModes": {"D": 2},
                  "widths": [{
                    "width": 3,
                    "sections": [
                      {"anchors": ["STOREY_1"], "offset": 1, "grid": [".D."]},
                      {"anchors": ["STOREY_1"], "offset": 2, "grid": ["..."]}
                    ]
                  }]
                }
                """);

        // Case 1: both cells free -> fixed block minecraft:spruce_door is preserved for lower & upper
        Map<LocalPos, BlockIntent> clean = byPosition(render(context, profile, placement, List.of()).added);
        assertEquals(2, clean.size(), "auto-door writes both lower and upper halves");
        LocalPos lowerPos = pos(placement, context, 1, fixture.floorY + 1);
        LocalPos upperPos = pos(placement, context, 1, fixture.floorY + 2);
        assertEquals("minecraft:spruce_door", clean.get(lowerPos).state().id());
        assertEquals("lower", clean.get(lowerPos).state().property("half").orElse(""));
        assertEquals("minecraft:spruce_door", clean.get(upperPos).state().id());
        assertEquals("upper", clean.get(upperPos).state().property("half").orElse(""));

        // Case 2: upper cell already occupied under replaceMode=2 -> neither half is written
        BlockIntent blocker = new BlockIntent(upperPos, BlockSpec.of("minecraft:stone"),
                "test.blocker", HouseBlockPlanner.COMPONENT_PRIORITY, false);
        List<BlockIntent> blocked = render(context, profile, placement, List.of(blocker)).added;
        assertTrue(blocked.isEmpty(),
                "replaceMode=2 must not write a half-door when the upper cell is occupied");
    }

    private static final class Fixture {
        private final GroundFloorPlan ground;
        private final BuildingShell shell;
        private final DoorPlan doors;
        private final RoofPlan topRoof;
        private final RoomPlan room;
        private final int floorY;
        private final int roofY;

        private Fixture(
                GroundFloorPlan ground,
                BuildingShell shell,
                DoorPlan doors,
                RoofPlan topRoof,
                int floorY,
                int roofY) {
            this.ground = ground;
            this.shell = shell;
            this.doors = doors;
            this.topRoof = topRoof;
            this.room = ground.floor().rooms().get(0);
            this.floorY = floorY;
            this.roofY = roofY;
        }

        static Fixture create() {
            GroundFloorPlan ground = TestPlans.straight(0L, 5);
            BuildingShell shell = ShellBuilder.build(ground);
            DoorPlan doors = DoorPlanner.plan(ground);
            int floorY = ground.floor().floorY();
            int roofY = floorY + ground.program().storeyHeight();
            RoofPlan topRoof = RoofGenerator.generateRectangular(
                    ground.floor().rooms(), CsgBuilding.of(ground.floor()).solidXZ(),
                    CellSet.of(), roofY - 1, 0L, null, shell.wallCells());
            return new Fixture(ground, shell, doors, topRoof, floorY, roofY);
        }

        ComponentPlacement placement() {
            return new ComponentPlacement(room, 0, 0, NORTH, NORTH, 3,
                    List.of(new ComponentPlacement.StoreySpan(
                            ComponentProfile.Anchor.STOREY_1, floorY, roofY)), false);
        }

        ComponentContext context(Map<RoofPlan.Column, Integer> surfaces, int contextRoofY) {
            return new ComponentContext(
                    ground, shell, doors, Optional.empty(), Optional.empty(), Optional.empty(),
                    PALETTE, Orientation.of(NORTH), 0L, floorY, roofY - floorY, -1,
                    contextRoofY, Optional.empty(), topRoof, new RoofSurfaceIndex(surfaces),
                    com.buildgen.config.ConfigLoader.loadBundledBuilding("house"),
                    new PlainsStyleProfile());
        }

        ComponentContext context(GenerationRuntime runtime) {
            return context(runtime, Orientation.of(NORTH));
        }

        ComponentContext context(GenerationRuntime runtime, Orientation orientation) {
            return context(runtime, orientation, PALETTE);
        }

        ComponentContext context(GenerationRuntime runtime, MaterialPalette materials) {
            return context(runtime, Orientation.of(NORTH), materials);
        }

        ComponentContext context(
                GenerationRuntime runtime,
                Orientation orientation,
                MaterialPalette materials) {
            return new ComponentContext(
                    ground, shell, doors, Optional.empty(), Optional.empty(), Optional.empty(),
                    materials, orientation, 0L, floorY, roofY - floorY, -1, roofY,
                    Optional.empty(), topRoof, new RoofSurfaceIndex(Map.of()),
                    ConfigLoader.loadBundledBuilding("house"), new PlainsStyleProfile(),
                    List.of(), CellSet.of(), LightEmissionResolver.NONE, runtime);
        }
    }
}
