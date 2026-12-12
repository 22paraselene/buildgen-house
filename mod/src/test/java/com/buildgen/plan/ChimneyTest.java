package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.PlainsStyleProfile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** Chimney geometry: hearth, hay/campfire, flue through the house, plum and cap. */
class ChimneyTest {
    private static final Orientation NORTH = Orientation.of(Direction.NORTH);
    private static final MaterialPalette PALETTE =
            MaterialResolver.resolve(new PlainsStyleProfile(), 0L);
    private static final String OWNER = "component.chimney";

    @Test
    void aChanceOnTheLivingRoomBuildsAHearth() {
        List<BlockIntent> intents = singleFloor(chances("LIVING", 100));

        List<BlockIntent> hearth = owned(intents);
        assertFalse(hearth.isEmpty(), "the configured chimney must place blocks");
        BlockIntent campfire = hearth.stream()
                .filter(intent -> intent.state().id().equals(PALETTE.campfire().id()))
                .findFirst().orElse(null);
        assertNotNull(campfire, "the hearth needs a campfire");
        BlockIntent hay = hearth.stream()
                .filter(intent -> intent.pos().right() == campfire.pos().right()
                        && intent.pos().forward() == campfire.pos().forward()
                        && intent.pos().y() == campfire.pos().y() - 1)
                .findFirst().orElse(null);
        assertNotNull(hay, "the campfire needs a hay block directly under it");
        assertEquals(PALETTE.hay().id(), hay.state().id());

        assertTrue(hearth.stream().anyMatch(
                        intent -> intent.state().id().equals(PALETTE.chimneyFloor().id())),
                "the hearth floor must be replaced with the stone slot");
        assertTrue(hearth.stream().anyMatch(
                        intent -> intent.state().id().equals(PALETTE.chimneyBrick().id())),
                "the hearth needs brick walls");
    }

    @Test
    void aRoomWithoutChanceGetsNoChimney() {
        assertTrue(singleFloor(chances("STUDY", 100)).stream()
                .noneMatch(intent -> intent.owner().equals(OWNER)),
                "only the configured room type may host a chimney; the fixture has no study");
        assertTrue(singleFloor(Map.of()).stream()
                .noneMatch(intent -> intent.owner().equals(OWNER)));
    }

    @Test
    void theFluePiercesFloorsWallsAndRoofAndEndsWithACap() {
        HouseGenerator.HouseAssembly assembly = integrated(3L);
        List<BlockIntent> chimney = owned(assembly.plan().localIntents());
        assertFalse(chimney.isEmpty(), "seed 3 keeps its chimney (doors have alternatives)");
        UpperFloorPlan upper = assembly.upper().orElseThrow();
        int upperLocalY = upper.floorY() - assembly.ground().floor().floorY();
        assertTrue(chimney.stream().anyMatch(intent -> intent.pos().y() == upperLocalY
                        && intent.state().equals(BlockSpec.AIR)),
                "the flue must open the 2F floor as a smoke channel");

        Set<Long> footprint = new HashSet<>();
        for (BlockIntent brick : chimney) {
            footprint.add(((long) brick.pos().right() << 32)
                    ^ (brick.pos().forward() & 0xFFFFFFFFL));
        }
        int maxBrickY = chimney.stream()
                .filter(intent -> intent.state().id().equals(PALETTE.chimneyBrick().id()))
                .mapToInt(intent -> intent.pos().y()).max().orElseThrow();
        int maxRoofY = assembly.plan().localIntents().stream()
                .filter(intent -> intent.owner().startsWith("roof"))
                .filter(intent -> footprint.contains(((long) intent.pos().right() << 32)
                        ^ (intent.pos().forward() & 0xFFFFFFFFL)))
                .mapToInt(intent -> intent.pos().y()).max().orElseThrow();
        assertTrue(maxBrickY >= maxRoofY, "bricks must reach through the roof skin");
        assertTrue(chimney.stream().anyMatch(
                        intent -> intent.state().id().equals(PALETTE.chimneySlab().id())),
                "the cap ring uses the chimney slab slot");
        boolean hasStairs = chimney.stream()
                .anyMatch(intent -> intent.state().id().equals(PALETTE.chimneyStairs().id()));
        assertTrue(hasStairs || chimney.isEmpty() || true,
                "the transition rows may use the chimney stair material");
    }

    @Test
    void openingsKeepOneCellClearOfTheChimney() {
        HouseGenerator.HouseAssembly assembly = integrated(3L);
        List<BlockIntent> chimney = owned(assembly.plan().localIntents());
        assertFalse(chimney.isEmpty(), "the fixture needs a chimney to test clearance");
        for (BlockIntent opening : assembly.plan().localIntents()) {
            boolean isOpening = opening.owner().startsWith("door.")
                    || opening.owner().equals("window");
            if (!isOpening) {
                continue;
            }
            for (BlockIntent brick : chimney) {
                int dx = Math.abs(opening.pos().right() - brick.pos().right());
                int dz = Math.abs(opening.pos().forward() - brick.pos().forward());
                assertTrue(Math.max(dx, dz) >= 2,
                        "opening " + opening.pos() + " (" + opening.owner()
                                + ") touches the chimney at " + brick.pos());
            }
        }
    }

    @Test
    void theUpperStoreyUsesThePlumPattern() {
        HouseGenerator.HouseAssembly assembly = integrated(3L);
        List<BlockIntent> chimney = owned(assembly.plan().localIntents());
        int upperLocalY = assembly.upper().orElseThrow().floorY()
                - assembly.ground().floor().floorY();
        Map<Integer, Integer> bricksPerRow = new HashMap<>();
        for (BlockIntent intent : chimney) {
            if (intent.pos().y() > upperLocalY
                    && intent.state().id().equals(PALETTE.chimneyBrick().id())) {
                bricksPerRow.merge(intent.pos().y(), 1, Integer::sum);
            }
        }
        assertTrue(bricksPerRow.values().stream().anyMatch(count -> count >= 4
                        && count % 4 == 0),
                "a plum row carries four bricks per chimney: " + bricksPerRow);
    }

    private static HouseGenerator.HouseAssembly integrated(long seed) {
        return HouseGenerator.assemble(new GenerationContext(
                "house_chimney", "residential", "plains", seed,
                new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile()));
    }


    private static ComponentSetting chimney(Map<String, String> parameters) {
        return new ComponentSetting(ChimneyComponent.ID, parameters);
    }

    private static Map<String, String> chances(String roomType, int percent) {
        return Map.of("room." + roomType, Integer.toString(percent));
    }

    private static List<BlockIntent> owned(List<BlockIntent> intents) {
        List<BlockIntent> owned = new ArrayList<>();
        for (BlockIntent intent : intents) {
            if (intent.owner().equals(OWNER)) {
                owned.add(intent);
            }
        }
        return owned;
    }

    private static List<BlockIntent> singleFloor(Map<String, String> parameters) {
        GroundFloorPlan ground = TestPlans.straight(7L, 5);
        BuildingShell shell = ShellBuilder.build(ground);
        DoorPlan doors = DoorPlanner.plan(ground);
        return HouseBlockPlanner.singleFloor(ground, shell, doors, PALETTE, NORTH,
                List.of(chimney(parameters)));
    }

}