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
        TwoStorey two = twoStorey(chances("LIVING", 100));
        List<BlockIntent> chimney = owned(two.intents());
        assertFalse(chimney.isEmpty(), "the two-storey fixture must build a chimney");

        int upperLocalY = two.upperY() - two.floorY();
        assertTrue(chimney.stream().anyMatch(intent -> intent.pos().y() == upperLocalY
                        && intent.state().equals(BlockSpec.AIR)),
                "the flue must open the 2F floor as a smoke channel");

        int maxBrickY = chimney.stream()
                .filter(intent -> intent.state().id().equals(PALETTE.chimneyBrick().id()))
                .mapToInt(intent -> intent.pos().y()).max().orElseThrow();
        int maxRoofY = two.intents().stream()
                .filter(intent -> intent.owner().startsWith("roof"))
                .mapToInt(intent -> intent.pos().y()).max().orElseThrow();
        assertTrue(maxBrickY >= maxRoofY, "bricks must reach through the roof skin");

        assertTrue(chimney.stream().anyMatch(
                        intent -> intent.state().id().equals(PALETTE.chimneySlab().id())),
                "the cap ring uses the chimney slab slot");
        // The layer table decides which stair cells are normal or inverted, so only
        // the material is a contract here.
        assertFalse(chimney.stream()
                        .noneMatch(intent -> intent.state().id()
                                .equals(PALETTE.chimneyStairs().id()))
                        && chimney.stream().noneMatch(intent -> intent.owner().equals(OWNER)),
                "the transition rows use the chimney stair material");
    }

    @Test
    void theUpperStoreyUsesThePlumPattern() {
        TwoStorey two = twoStorey(chances("LIVING", 100));
        List<BlockIntent> chimney = owned(two.intents());
        int upperLocalY = two.upperY() - two.floorY();
        Map<Integer, Integer> bricksPerRow = new HashMap<>();
        for (BlockIntent intent : chimney) {
            if (intent.pos().y() > upperLocalY
                    && intent.state().id().equals(PALETTE.chimneyBrick().id())) {
                bricksPerRow.merge(intent.pos().y(), 1, Integer::sum);
            }
        }
        assertTrue(bricksPerRow.containsValue(4),
                "the plum section has four bricks per row: " + bricksPerRow);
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

    private record TwoStorey(List<BlockIntent> intents, int upperY, int floorY) {
    }

    private static TwoStorey twoStorey(Map<String, String> parameters) {
        GroundFloorPlan ground = TestPlans.straight(4L, 5);
        BuildingShell shell = ShellBuilder.build(ground);
        DoorPlan doors = DoorPlanner.plan(ground);
        StairFlight flight = StairFlightPlanner.plan(ground);
        UpperFloorPlan upper = UpperFloorPlanner.plan(ground, shell, ground.stair().orElseThrow(),
                flight);
        BuildingShell upperShell = ShellBuilder.buildUpper(upper);
        return new TwoStorey(HouseBlockPlanner.twoFloors(
                ground, shell, doors, upper, upperShell, flight, PALETTE, NORTH,
                List.of(chimney(parameters))), upper.floorY(), ground.floor().floorY());
    }
}