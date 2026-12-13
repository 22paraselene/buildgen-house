package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/**
 * The attic ladder component reads the planner-chosen sites and writes only the
 * allowed local layout: room-side decor within one cell of the ladder and the
 * single cell above the attic floor. It never overwrites structure and never
 * changes a ladder layer.
 */
class AtticLadderComponentTest {
    private static final MaterialPalette PALETTE =
            MaterialResolver.resolve(new PlainsStyleProfile(), 0L);
    private static final Direction NORTH = Direction.NORTH;

    @Test
    void customProfileDecoratesAllowedCellsOnly() {
        Site site = Site.of(0L);
        assertFalse(site.ladders.isEmpty());
        List<BlockIntent> out = new ArrayList<>(site.intents);
        int before = out.size();
        AtticLadderComponent.attachWithProfile(site.context, decorProfile(), out);

        List<BlockIntent> added = out.subList(before, out.size());
        int aboveSlabs = 0;
        int roomDecor = 0;
        for (BlockIntent intent : added) {
            assertEquals("component.attic_ladder", intent.owner());
            LocalPos pos = intent.pos();
            int x = pos.right();
            int y = pos.y() + site.intentFloorY();
            int z = pos.forward() - HouseBlockPlanner.FORWARD_OFFSET;
            if (y == site.ceilingY + 1) {
                assertEquals(PALETTE.slab().id(), intent.state().id());
                assertTrue(site.ladders.stream().anyMatch(
                        ladder -> ladder.x() == x && ladder.z() == z), "above-cell not on a ladder");
                aboveSlabs++;
            } else {
                assertEquals(PALETTE.wall().id(), intent.state().id());
                roomDecor++;
            }
        }
        assertEquals(site.ladders.size(), aboveSlabs, "one above-cell decoration per ladder");
        for (AtticLadderPlanner.Ladder ladder : site.ladders) {
            for (int y = site.floorY + 1; y <= site.ceilingY; y++) {
                BlockIntent ladderBlock = site.byPosition().get(new LocalPos(
                        ladder.x(), y - site.intentFloorY(),
                        ladder.z() + HouseBlockPlanner.FORWARD_OFFSET));
                assertNotNull(ladderBlock);
                assertFalse(ladderBlock.owner().startsWith("component."),
                        "a ladder layer must stay a ladder");
            }
        }
        assertTrue(roomDecor >= 1, "room-side decor must be placed");
        // The wall-side token is outside the room clear cells: never placed.
        for (AtticLadderPlanner.Ladder ladder : site.ladders) {
            Direction wall = ladder.wall();
            int wallX = ladder.x() + wall.getStepX();
            int wallZ = ladder.z() + wall.getStepZ();
            BlockIntent winner = site.byPosition().get(new LocalPos(
                    wallX, site.floorY + 3 - site.intentFloorY,
                    wallZ + HouseBlockPlanner.FORWARD_OFFSET));
            assertTrue(winner == null || !winner.owner().startsWith("component."),
                    "wall side must not be overridden");
        }
    }

    @Test
    void shippedProfileIsANoOp() {
        Site site = Site.of(0L);
        List<BlockIntent> out = new ArrayList<>(site.intents);
        int before = out.size();
        new AtticLadderComponent().attach(site.context, new ComponentSetting(
                AtticLadderComponent.ID), out);
        assertEquals(before, out.size(), "the shipped default profile must not change blocks");
    }

    @Test
    void secondLadderUsesTheSameProfile() {
        Site site = Site.of(1L);
        assertEquals(2, site.ladders.size(), "fixture seed must have two ladders");
        List<BlockIntent> out = new ArrayList<>(site.intents);
        int before = out.size();
        AtticLadderComponent.attachWithProfile(site.context, decorProfile(), out);
        long above = out.subList(before, out.size()).stream()
                .filter(intent -> intent.pos().y() + site.intentFloorY() == site.ceilingY + 1)
                .count();
        assertEquals(2, above, "both ladders use the same profile");
    }

    private static ComponentProfile decorProfile() {
        Map<Character, ComponentProfile.TokenAction> tokens = new LinkedHashMap<>();
        tokens.put('#', ComponentProfile.TokenAction.material(MaterialSlot.WALL));
        tokens.put('S', ComponentProfile.TokenAction.material(MaterialSlot.SLAB));
        tokens.put('.', ComponentProfile.TokenAction.none());
        List<ComponentProfile.SectionSpec> sections = List.of(
                new ComponentProfile.SectionSpec(
                        ComponentProfile.Anchor.FLOOR, 2, List.of("...", "...", ".#.")),
                new ComponentProfile.SectionSpec(
                        ComponentProfile.Anchor.FLOOR, 3, List.of(".#.", "...", "...")),
                new ComponentProfile.SectionSpec(
                        ComponentProfile.Anchor.FLOOR, 6, List.of("...", ".S.", "...")));
        return new ComponentProfile("attic_ladder_test", tokens,
                Map.of(ComponentProfile.TokenKind.SLAB, MaterialSlot.SLAB),
                List.of(new ComponentProfile.WidthProfile(3, sections)));
    }

    /** One generated house plus the ladder sites and the component context. */
    private record Site(
            ComponentContext context,
            List<AtticLadderPlanner.Ladder> ladders,
            List<BlockIntent> intents,
            Map<LocalPos, BlockIntent> byPosition,
            int floorY,
            int ceilingY,
            int intentFloorY) {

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

            List<BlockIntent> intents = new ArrayList<>(assembly.plan().localIntents());
            Map<LocalPos, BlockIntent> byPosition = new HashMap<>();
            for (BlockIntent intent : intents) {
                BlockIntent previous = byPosition.get(intent.pos());
                if (previous == null || previous.priority() <= intent.priority()) {
                    byPosition.put(intent.pos(), intent);
                }
            }
            // Owners before the ladder stage: no ladder/decor intents yet.
            Map<GridPos, String> owners = new HashMap<>();
            CellSet.Builder doors = CellSet.builder();
            for (BlockIntent intent : byPosition.values()) {
                if (intent.owner().startsWith("ladder.")) {
                    continue;
                }
                owners.put(new GridPos(intent.pos().right(),
                        intent.pos().y() + intentFloorY,
                        intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET),
                        intent.owner());
                if (intent.owner().startsWith("door.")) {
                    int x = intent.pos().right();
                    int z = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
                    doors.add(new com.buildgen.geom.RectInt(x, x + 1, z, z + 1));
                }
            }
            AtticLadderPlanner.LadderPlan plan = AtticLadderPlanner.plan(
                    rooms, roof, owners, doors.build(), floorY, ceilingY, seed);
            ComponentContext context = new ComponentContext(
                    assembly.ground(), assembly.groundShell(), assembly.doors(),
                    assembly.upper(), assembly.upperShell(), assembly.flight(),
                    PALETTE, Orientation.of(NORTH), seed, intentFloorY, storey,
                    two ? floorY : -1, ceilingY, List.of(), List.of(), Optional.of(plan));
            return new Site(context, plan.ladders(), intents, byPosition,
                    floorY, ceilingY, intentFloorY);
        }
    }
}
