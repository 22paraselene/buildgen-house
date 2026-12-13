package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.ComponentProfile;
import com.buildgen.csg.CsgBuilding;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.PlainsStyleProfile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/**
 * The attic ladder component reads the planner-chosen sites and writes the local
 * layout through the shared profile renderer: section anchors pick rows within
 * the actual storey, a missing row copies the previous row, placeholders leave
 * structure alone and real tokens replace floor/wall/ceiling blocks.
 */
class AtticLadderComponentTest {
    private static final MaterialPalette PALETTE =
            MaterialResolver.resolve(new PlainsStyleProfile(), 0L);
    private static final Direction NORTH = Direction.NORTH;

    @Test
    void storeyAnchorPlacesDecorOnEveryClearRow() {
        Site site = Site.of(0L);
        assertFalse(site.ladders.isEmpty());
        List<BlockIntent> added = run(site, profile(
                tokens('.', '$'),
                sections(section(ComponentProfile.Anchor.STOREY_1, 0, "...", "$.$", "..."))));
        for (AtticLadderPlanner.Ladder ladder : site.ladders) {
            for (int rowY = site.floorY + 1; rowY < site.ceilingY; rowY++) {
                assertDecor(site, added, ladder, rowY);
            }
        }
    }

    @Test
    void missingRowCopiesThePreviousRow() {
        Site site = Site.of(0L);
        List<BlockIntent> added = run(site, profile(
                tokens('.', '$'),
                sections(
                        section(ComponentProfile.Anchor.STOREY_1, 1, "...", "$.$", "..."),
                        section(ComponentProfile.Anchor.ROOF, 0, "...", "...", "..."))));
        for (AtticLadderPlanner.Ladder ladder : site.ladders) {
            for (int rowY = site.floorY + 1; rowY < site.ceilingY; rowY++) {
                assertDecor(site, added, ladder, rowY);
            }
        }
    }

    @Test
    void roofRowsKeepOneLadderAboveTheAtticFloor() {
        Site site = Site.of(0L);
        List<BlockIntent> added = run(site, profile(
                tokens('.', 'L'),
                sections(
                        section(ComponentProfile.Anchor.ROOF, 1, "...", ".L.", "..."),
                        section(ComponentProfile.Anchor.ROOF, 2, "...", "...", "..."))));
        for (AtticLadderPlanner.Ladder ladder : site.ladders) {
            LocalPos above = local(ladder.x(), site.ceilingY + 1, ladder.z(), site);
            BlockIntent ladderBlock = byPosition(added).get(above);
            assertNotNull(ladderBlock, "the above-attic cell copies the ceiling layer");
            assertEquals("component.attic_ladder", ladderBlock.owner());
            assertEquals(PALETTE.ladder().id(), ladderBlock.state().id());
            assertEquals(site.worldFacing(ladder).getName(),
                    ladderBlock.state().property("facing").orElseThrow());
            LocalPos support = local(ladder.x() + ladder.wall().getStepX(),
                    site.ceilingY + 1, ladder.z() + ladder.wall().getStepZ(), site);
            BlockIntent supportBlock = byPosition(added).get(support);
            assertNotNull(supportBlock, "the copied ladder gets a support block");
            assertEquals("component.attic_ladder.support", supportBlock.owner());
        }
    }

    @Test
    void realTokensReplaceFloorWallAndCeiling() {
        Site site = Site.of(0L);
        List<BlockIntent> added = run(site, profile(
                tokens('.', '#'),
                sections(
                        section(ComponentProfile.Anchor.STOREY_1, 0, ".#.", ".#.", "..."),
                        section(ComponentProfile.Anchor.STOREY_1, 1, ".#.", "...", "..."),
                        section(ComponentProfile.Anchor.ROOF, 0, "...", "#..", "..."))));
        Map<LocalPos, BlockIntent> byPosition = byPosition(added);
        for (AtticLadderPlanner.Ladder ladder : site.ladders) {
            Direction wall = ladder.wall();
            LocalPos wallBehindFloor = local(ladder.x() + wall.getStepX(),
                    site.floorY, ladder.z() + wall.getStepZ(), site);
            assertReplaced(byPosition, wallBehindFloor);
            LocalPos floorUnderLadder = local(ladder.x(), site.floorY, ladder.z(), site);
            assertReplaced(byPosition, floorUnderLadder);
            LocalPos wallBehindClear = local(ladder.x() + wall.getStepX(),
                    site.floorY + 2, ladder.z() + wall.getStepZ(), site);
            assertReplaced(byPosition, wallBehindClear);
            Direction tangent = wall.getClockWise();
            LocalPos ceilingLeft = local(ladder.x() - tangent.getStepX(),
                    site.ceilingY, ladder.z() - tangent.getStepZ(), site);
            assertReplaced(byPosition, ceilingLeft);
            for (int rowY = site.floorY + 1; rowY <= site.ceilingY; rowY++) {
                BlockIntent centre = byPosition.get(local(
                        ladder.x(), rowY, ladder.z(), site));
                        assertEquals("component.attic_ladder", centre.owner(),
                                "ladder layers stay fixed ladder cells");
            }
        }
    }

    @Test
    void placeholderLeavesStructureUntouched() {
        Site site = Site.of(0L);
        List<BlockIntent> added = run(site, profile(
                tokens('.', '#'),
                sections(
                        section(ComponentProfile.Anchor.STOREY_1, 0, "...", "...", "..."),
                        section(ComponentProfile.Anchor.STOREY_1, 1, "...", "...", "..."),
                        section(ComponentProfile.Anchor.ROOF, 0, "...", "...", "..."))));
        for (BlockIntent intent : added) {
            assertTrue(intent.owner().startsWith("component.attic_ladder"));
            assertTrue(intent.state().id().equals(PALETTE.ladder().id())
                            || intent.state().equals(PALETTE.wall()),
                    "only the fixed ladder and any missing support may be added");
        }
    }

    @Test
    void fixedCeilingLadderDoesNotNeedARoofSection() {
        Site site = Site.of(0L);
        List<BlockIntent> added = run(site, profile(
                tokens('.', '#'),
                sections(section(ComponentProfile.Anchor.STOREY_1, 0, "...", "...", "..."))));
        Map<LocalPos, BlockIntent> byPosition = byPosition(added);
        for (AtticLadderPlanner.Ladder ladder : site.ladders) {
            BlockIntent top = byPosition.get(local(ladder.x(), site.ceilingY, ladder.z(), site));
            assertNotNull(top);
            assertEquals(PALETTE.ladder().id(), top.state().id());
            assertEquals("component.attic_ladder", top.owner());
        }
    }

    @Test
    void fixedLadderRejectsCentreAirAndNonSolidBacking() {
        Site site = Site.of(0L);
        List<BlockIntent> added = run(site, new ComponentProfile(
                "attic_ladder_guard_test",
                Map.of('~', ComponentProfile.TokenAction.air(),
                        '.', ComponentProfile.TokenAction.none()),
                Map.of(), List.of(new ComponentProfile.WidthProfile(3, List.of(
                        new ComponentProfile.SectionSpec(ComponentProfile.Anchor.STOREY_1, 1,
                                List.of(".~.", ".~.", "...")))))));
        Map<LocalPos, BlockIntent> byPosition = byPosition(added);
        assertTrue(added.stream().noneMatch(intent -> intent.state().equals(BlockSpec.AIR)));
        for (AtticLadderPlanner.Ladder ladder : site.ladders) {
            for (int y = site.floorY + 1; y <= site.ceilingY; y++) {
                BlockIntent ladderBlock = byPosition.get(local(ladder.x(), y, ladder.z(), site));
                assertNotNull(ladderBlock);
                assertEquals(PALETTE.ladder().id(), ladderBlock.state().id());
                if (y < site.ceilingY) {
                    assertNull(byPosition.get(local(ladder.x() + ladder.wall().getStepX(), y,
                            ladder.z() + ladder.wall().getStepZ(), site)));
                }
            }
        }
    }

    @Test
    void shippedProfileDecoratesBothStoreys() {
        for (long seed : new long[] {0L, 1L}) {
            Site site = Site.of(seed);
            List<BlockIntent> added = run(site, null);
            assertFalse(added.isEmpty(), "seed " + seed + " needs ladder decor");
            Map<LocalPos, BlockIntent> byPosition = byPosition(added);
            boolean trim = false;
            boolean fence = false;
            for (BlockIntent intent : added) {
                BlockIntent current = site.byPosition().get(intent.pos());
                assertTrue(current == null || Set.of("wall", "floor.ground",
                                "floor.upper", "ceiling.beam", "ceiling.trim",
                                "ceiling.fill").contains(current.owner()),
                        "unexpected shipped-profile target " + current);
                if (PALETTE.require(MaterialSlot.ATTIC_TRIM).equals(intent.state())) {
                    trim = true;
                }
                if (PALETTE.fence().equals(intent.state())) {
                    fence = true;
                }
            }
            assertTrue(trim, "seed " + seed + " needs the stripped-log trim");
            assertTrue(fence, "seed " + seed + " needs the fence sides");
            for (AtticLadderPlanner.Ladder ladder : site.ladders) {
                LocalPos above = local(ladder.x(), site.ceilingY + 1, ladder.z(), site);
                BlockIntent aboveLadder = byPosition.get(above);
                assertNotNull(aboveLadder, "seed " + seed + " needs the extra attic ladder");
                assertEquals(PALETTE.ladder().id(), aboveLadder.state().id());
            }
        }
    }

    @Test
    void secondLadderUsesTheSameProfile() {
        Site site = Site.of(1L);
        assertEquals(2, site.ladders.size(), "fixture seed must have two ladders");
        List<BlockIntent> added = run(site, profile(
                tokens('.', 'L'),
                sections(
                        section(ComponentProfile.Anchor.ROOF, 1, "...", ".L.", "..."),
                        section(ComponentProfile.Anchor.ROOF, 2, "...", "...", "..."))));
        long above = added.stream()
                .filter(intent -> intent.pos().y() + site.intentFloorY == site.ceilingY + 1)
                .filter(intent -> PALETTE.ladder().id().equals(intent.state().id()))
                .count();
        assertEquals(2, above, "both ladders use the same profile");
    }

    @Test
    void protectedOwnersAreNeverOverwritten() {
        Site site = Site.of(1L);
        List<BlockIntent> added = run(site, null);
        for (BlockIntent intent : added) {
            BlockIntent current = site.byPosition().get(intent.pos());
            if (current == null) {
                continue;
            }
            assertTrue(Set.of("wall", "floor.ground", "floor.upper",
                            "ceiling.beam", "ceiling.trim", "ceiling.fill")
                            .contains(current.owner()),
                    "unexpected replacement of " + current.owner()
                            + " at " + intent.pos());
        }
    }

    private static void assertReplaced(Map<LocalPos, BlockIntent> byPosition, LocalPos pos) {
        BlockIntent intent = byPosition.get(pos);
        assertNotNull(intent, "no replacement at " + pos);
        assertEquals("component.attic_ladder", intent.owner());
        assertEquals(PALETTE.require(MaterialSlot.ATTIC_TRIM).id(), intent.state().id());
    }

    /** Asserts the fence decor on both sides of one ladder row when it is legal. */
    private static void assertDecor(
            Site site, List<BlockIntent> added, AtticLadderPlanner.Ladder ladder, int rowY) {
        Map<LocalPos, BlockIntent> byPosition = byPosition(added);
        for (Direction side : List.of(ladder.wall().getClockWise(),
                ladder.wall().getCounterClockWise())) {
            int x = ladder.x() + side.getStepX();
            int z = ladder.z() + side.getStepZ();
            RoomPlan room = site.room(ladder.roomId());
            boolean legal = room.cells().contains(x, z)
                    && site.byPosition().get(local(x, rowY, z, site)) == null
                    && !site.nearDoor(x, z);
            BlockIntent intent = byPosition.get(local(x, rowY, z, site));
            if (legal) {
                assertNotNull(intent, "missing fence at " + x + "," + rowY + "," + z);
                assertEquals(PALETTE.fence(), intent.state());
            } else {
                assertEquals(null, intent, "illegal fence at " + x + "," + rowY + "," + z);
            }
        }
    }

    private static List<BlockIntent> run(Site site, ComponentProfile profile) {
        List<BlockIntent> out = new ArrayList<>(site.intents);
        int before = out.size();
        if (profile == null) {
            new AtticLadderComponent().attach(site.context,
                    new ComponentSetting(AtticLadderComponent.ID), out);
        } else {
            AtticLadderComponent.attachWithProfile(site.context, profile, out);
        }
        return new ArrayList<>(out.subList(before, out.size()));
    }

    private static ComponentProfile profile(
            Map<Character, ComponentProfile.TokenAction> tokens,
            List<ComponentProfile.SectionSpec> sections) {
        return new ComponentProfile("attic_ladder_test", tokens,
                Map.of(ComponentProfile.TokenKind.SLAB, MaterialSlot.SLAB),
                List.of(new ComponentProfile.WidthProfile(3, sections)));
    }

    private static Map<Character, ComponentProfile.TokenAction> tokens(char dot, char decor) {
        Map<Character, ComponentProfile.TokenAction> tokens = new LinkedHashMap<>();
        tokens.put(dot, ComponentProfile.TokenAction.none());
        tokens.put(decor, ComponentProfile.TokenAction.material(
                decor == '#' ? MaterialSlot.ATTIC_TRIM
                        : decor == '$' ? MaterialSlot.FENCE : MaterialSlot.LADDER));
        return tokens;
    }

    @SafeVarargs
    private static List<ComponentProfile.SectionSpec> sections(
            ComponentProfile.SectionSpec... sections) {
        List<ComponentProfile.SectionSpec> out = new ArrayList<>();
        for (ComponentProfile.SectionSpec section : sections) {
            out.add(section);
        }
        return out;
    }

    private static ComponentProfile.SectionSpec section(
            ComponentProfile.Anchor anchor, int offset, String... grid) {
        return new ComponentProfile.SectionSpec(anchor, offset, List.of(grid));
    }

    private static LocalPos local(int x, int y, int z, Site site) {
        return new LocalPos(x, y - site.intentFloorY,
                z + HouseBlockPlanner.FORWARD_OFFSET);
    }

    private static Map<LocalPos, BlockIntent> byPosition(List<BlockIntent> intents) {
        Map<LocalPos, BlockIntent> byPosition = new HashMap<>();
        for (BlockIntent intent : intents) {
            BlockIntent previous = byPosition.get(intent.pos());
            if (previous != null && previous.priority() == intent.priority()
                    && !previous.state().equals(intent.state())) {
                throw new PlanValidationException("conflict", "test intent conflict at " + intent.pos());
            }
            if (previous == null || previous.priority() < intent.priority()) {
                byPosition.put(intent.pos(), intent);
            }
        }
        return byPosition;
    }

    /** One generated house plus the ladder sites and the component context. */
    private record Site(
            ComponentContext context,
            List<AtticLadderPlanner.Ladder> ladders,
            List<BlockIntent> intents,
            Map<LocalPos, BlockIntent> byPosition,
            List<RoomPlan> rooms,
            Set<Long> doorColumns,
            int floorY,
            int ceilingY,
            int intentFloorY) {

        RoomPlan room(String id) {
            for (RoomPlan room : rooms) {
                if (room.id().equals(id)) {
                    return room;
                }
            }
            throw new IllegalArgumentException("unknown room " + id);
        }

        boolean nearDoor(int x, int z) {
            for (long column : doorColumns) {
                int doorX = (int) (column >> 32);
                int doorZ = (int) column;
                if (Math.max(Math.abs(x - doorX), Math.abs(z - doorZ)) <= 1) {
                    return true;
                }
            }
            return false;
        }

        Direction worldFacing(AtticLadderPlanner.Ladder ladder) {
            return Orientation.of(NORTH).toWorldDirection(ladder.wall().getOpposite());
        }

        static Site of(long seed) {
            GenerationContext generation = new GenerationContext(
                    "residential", "plains", seed, new GridPos(0, 64, 0),
                    NORTH, new PlainsStyleProfile());
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(generation);
            boolean two = assembly.upper().isPresent();
            int storey = assembly.ground().program().storeyHeight();
            int intentFloorY = assembly.ground().floor().floorY();
            int floorY = two ? assembly.flight().orElseThrow().upperY() : intentFloorY;
            int ceilingY = floorY + storey;
            List<RoomPlan> rooms = two ? assembly.upper().orElseThrow().rooms().rooms()
                    : assembly.ground().floor().rooms();
            RoofPlan roof;
            if (two) {
                UpperFloorPlan upper = assembly.upper().orElseThrow();
                roof = RoofGenerator.generateRectangular(
                        upper.rooms().rooms(), CsgBuilding.ofUpper(upper).solidXZ(),
                        upper.stairShaftOpeningCells().union(upper.centerColumn()),
                        ceilingY - 1, seed,
                        assembly.ground().floor().roomById("stair_room")
                                .flatMap(RoomPlan::bounds).orElse(null),
                        assembly.upperShell().orElseThrow().wallCells());
            } else {
                GroundFloorPlan ground = assembly.ground();
                roof = RoofGenerator.generateRectangular(
                        ground.floor().rooms(), CsgBuilding.of(ground.floor()).solidXZ(),
                        CellSet.of(), ceilingY - 1, seed, null,
                        assembly.groundShell().wallCells());
            }

            List<BlockIntent> intents = new ArrayList<>();
            for (BlockIntent intent : assembly.plan().localIntents()) {
                if (!intent.owner().startsWith("component.attic_ladder")) {
                    intents.add(intent);
                }
            }
            Map<LocalPos, BlockIntent> byPosition = new HashMap<>();
            for (BlockIntent intent : intents) {
                BlockIntent previous = byPosition.get(intent.pos());
                if (previous != null && previous.priority() == intent.priority()
                        && !previous.state().equals(intent.state())) {
                    throw new PlanValidationException("conflict",
                            "test fixture conflict at " + intent.pos());
                }
                if (previous == null || previous.priority() < intent.priority()) {
                    byPosition.put(intent.pos(), intent);
                }
            }
            Map<GridPos, String> owners = new HashMap<>();
            CellSet.Builder doors = CellSet.builder();
            Set<Long> doorColumns = new java.util.HashSet<>();
            for (BlockIntent intent : byPosition.values()) {
                if (intent.owner().startsWith("ladder.")
                        || intent.owner().startsWith("component.")) {
                    continue;
                }
                owners.put(new GridPos(intent.pos().right(),
                        intent.pos().y() + intentFloorY,
                        intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET),
                        intent.owner());
                if (intent.owner().startsWith("door.")) {
                    int x = intent.pos().right();
                    int z = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
                    doors.add(new RectInt(x, x + 1, z, z + 1));
                    doorColumns.add(((long) x << 32) ^ (z & 0xFFFFFFFFL));
                }
            }
            AtticLadderPlanner.LadderPlan plan = AtticLadderPlanner.plan(
                    rooms, roof, owners, doors.build(), floorY, ceilingY, seed);
            ComponentContext context = new ComponentContext(
                    assembly.ground(), assembly.groundShell(), assembly.doors(),
                    assembly.upper(), assembly.upperShell(), assembly.flight(),
                    PALETTE, Orientation.of(NORTH), seed, intentFloorY, storey,
                    two ? floorY : -1, ceilingY, Optional.empty(), roof,
                    RoofSurfaceIndex.of(roof));
            return new Site(context, plan.ladders(), intents, byPosition, rooms,
                    doorColumns, floorY, ceilingY, intentFloorY);
        }
    }
}
