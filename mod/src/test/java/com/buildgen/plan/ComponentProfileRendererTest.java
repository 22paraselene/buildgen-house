package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.ComponentProfile;
import com.buildgen.csg.CsgBuilding;
import com.buildgen.geom.CellSet;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.PlainsStyleProfile;
import java.util.ArrayList;
import java.util.HashMap;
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
                                Direction.EAST, true,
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
    void footprintMaxDoesNotWriteColumnsWithoutARoofSurface() {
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
        assertOnlyCenterColumnHasIntents(placement, context, roofY, added, 3);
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
                Map.of(ComponentProfile.TokenKind.SLAB, MaterialSlot.SLAB),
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
                Map.of(ComponentProfile.TokenKind.SLAB, MaterialSlot.SLAB),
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
                Map.of(ComponentProfile.TokenKind.SLAB, MaterialSlot.SLAB),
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
    }
}
