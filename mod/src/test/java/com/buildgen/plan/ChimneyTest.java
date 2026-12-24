package com.buildgen.plan;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigLoader;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.PlainsStyleProfile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
        List<BlockIntent> intents = singleFloor(100, "living");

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
        assertTrue(singleFloor(100, "study").stream()
                .noneMatch(intent -> intent.owner().equals(OWNER)),
                "only the configured room type may host a chimney; the fixture has no study");
        assertTrue(singleFloorWithoutChimney().stream()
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

        int maxBrickY = chimney.stream()
                .filter(intent -> intent.state().id().equals(PALETTE.chimneyBrick().id()))
                .mapToInt(intent -> intent.pos().y()).max().orElseThrow();
        assertTrue(maxBrickY >= upperLocalY, "bricks must reach through the 2F floor row");
        assertTrue(chimney.stream().anyMatch(
                        intent -> intent.state().id().equals(PALETTE.chimneySlab().id())),
                "the cap ring uses the chimney slab slot");
    }

    @Test
    void openingsKeepOneCellClearOfTheChimney() {
        HouseGenerator.HouseAssembly assembly = integrated(3L);
        List<BlockIntent> chimney = owned(assembly.plan().localIntents());
        assertFalse(chimney.isEmpty(), "the fixture needs a chimney to test clearance");
        for (BlockIntent opening : assembly.plan().localIntents()) {
            boolean isOpening = opening.owner().startsWith("door.")
                    || opening.owner().equals("component.windows");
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

    @Test
    void roofSurfaceAndCapHaveExactRelativeRows() {
        assertRoofAndCapRows(singleFloor(100, "living"));
    }

    @Test
    void flueAndBricksReplaceTheCeilingAtTheirExactColumns() {
        assertCeilingChannel(singleFloor(100, "living"), List.of(5));
        HouseGenerator.HouseAssembly assembly = integrated(3L);
        int upper = assembly.upper().orElseThrow().floorY()
                - assembly.ground().floor().floorY();
        int roof = upper + assembly.ground().program().storeyHeight();
        assertCeilingChannel(assembly.plan().localIntents(), List.of(upper, roof));
        int checked = 0;
        for (long seed = 0; seed < 5; seed++) {
            HouseGenerator.HouseAssembly other = integrated(seed);
            if (owned(other.plan().localIntents()).stream()
                    .noneMatch(intent -> intent.state().id().equals(PALETTE.campfire().id()))) {
                continue;
            }
            int storey = other.ground().program().storeyHeight();
            List<Integer> ceilings = other.upper().isPresent()
                    ? List.of(other.upper().orElseThrow().floorY() - other.ground().floor().floorY(),
                            other.upper().orElseThrow().floorY() - other.ground().floor().floorY()
                                    + storey)
                    : List.of(storey);
            assertCeilingChannel(other.plan().localIntents(), ceilings);
            checked++;
        }
        assertTrue(checked >= 2, "the sweep needs several chimney placements");
    }

    private static HouseGenerator.HouseAssembly integrated(long seed) {
        return HouseGenerator.assemble(new GenerationContext(
                "house_chimney", "residential", "plains", seed,
                new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile()));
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

    private static void assertRoofAndCapRows(List<BlockIntent> intents) {
        List<BlockIntent> chimney = owned(intents);
        List<BlockIntent> caps = chimney.stream()
                .filter(intent -> intent.state().id().equals(PALETTE.chimneySlab().id()))
                .toList();
        assertFalse(caps.isEmpty(), "each fixture needs a chimney cap");
        Set<String> footprint = chimney.stream()
                .map(intent -> intent.pos().right() + "," + intent.pos().forward())
                .collect(java.util.stream.Collectors.toSet());
        int sharedSurfaceY = intents.stream()
                .filter(intent -> footprint.contains(
                        intent.pos().right() + "," + intent.pos().forward()))
                .filter(intent -> Set.of("roof", "roof.upper", "roof.lower")
                        .contains(intent.owner()))
                .mapToInt(intent -> intent.pos().y())
                .max().orElseThrow();
        for (BlockIntent cap : caps) {
            assertEquals(sharedSurfaceY + 3, cap.pos().y(),
                    "cap must be three rows above the shared roof surface");
        }
        assertTrue(chimney.stream().anyMatch(intent -> intent.pos().y() == sharedSurfaceY
                        && intent.state().id().equals(PALETTE.chimneyBrick().id())),
                "ROOF_PLUS0 must place flue brick on the surface row");
        assertTrue(chimney.stream().anyMatch(intent -> intent.pos().y() == sharedSurfaceY + 2
                        && intent.state().id().equals(PALETTE.chimneyBrick().id())),
                "the flue must extend two rows above the surface");
    }

    private static List<BlockIntent> singleFloor(int chance, String roomId) {
        BuildingConfig config = chimneyConfig(roomId, chance);
        GroundFloorPlan ground = TestPlans.straight(7L, 5);
        BuildingShell shell = ShellBuilder.build(ground);
        DoorPlan doors = DoorPlanner.plan(ground);
        return HouseBlockPlanner.singleFloor(ground, shell, doors, PALETTE, NORTH,
                List.of(new ComponentSetting(ChimneyComponent.ID)), config);
    }

    private static List<BlockIntent> singleFloorWithoutChimney() {
        BuildingConfig config = ConfigLoader.parseBuilding("""
                {"id":"chimney_test","category":"residential","style":"plains",
                "content":"house_content","roof":{"kind":"default"},
                "floors":[{"floors":1,"weight":100}],
                "rooms":{"required":[{"id":"living","type":"LIVING","dimensions":[{"width":10,"depth":10}]}]},
                "components":{}}
                """);
        GroundFloorPlan ground = TestPlans.straight(7L, 5);
        BuildingShell shell = ShellBuilder.build(ground);
        DoorPlan doors = DoorPlanner.plan(ground);
        return HouseBlockPlanner.singleFloor(ground, shell, doors, PALETTE, NORTH,
                List.of(), config);
    }

    private static BuildingConfig chimneyConfig(String roomId, int chance) {
        String roomComponent = "{\"chimney\":{\"chance\":" + chance + ",\"count\":1}}";
        String rooms = roomId.equals("living")
                ? "{\"id\":\"living\",\"type\":\"LIVING\",\"dimensions\":[{\"width\":10,\"depth\":10}],\"components\":"
                        + roomComponent + "}"
                : "{\"id\":\"living\",\"type\":\"LIVING\",\"dimensions\":[{\"width\":10,\"depth\":10}]},"
                        + "{\"id\":\"study\",\"type\":\"STUDY\",\"dimensions\":[{\"width\":10,\"depth\":10}],\"components\":"
                        + roomComponent + "}";
        String json = """
                {"id":"chimney_test","category":"residential","style":"plains",
                "content":"house_content","roof":{"kind":"default"},
                "floors":[{"floors":1,"weight":100}],
                "rooms":{"required":[%s]},
                "components":{}}
                """.formatted(rooms);
        return ConfigLoader.parseBuilding(json);
    }

    private static void assertCeilingChannel(List<BlockIntent> intents, List<Integer> ceilingRows) {
        List<BlockIntent> fires = owned(intents).stream()
                .filter(intent -> intent.state().id().equals(PALETTE.campfire().id()))
                .toList();
        assertFalse(fires.isEmpty());
        for (BlockIntent fire : fires) {
            for (int y : ceilingRows) {
                assertWinner(intents, fire.pos().right(), y, fire.pos().forward(), BlockSpec.AIR);
                for (int[] offset : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                    assertWinner(intents,
                            fire.pos().right() + offset[0], y, fire.pos().forward() + offset[1],
                            PALETTE.chimneyBrick());
                }
            }
        }
    }

    private static void assertWinner(
            List<BlockIntent> intents, int x, int y, int z, BlockSpec expected) {
        BlockIntent winner = null;
        for (BlockIntent intent : intents) {
            if (intent.pos().right() != x || intent.pos().y() != y || intent.pos().forward() != z) {
                continue;
            }
            if (winner == null || intent.priority() > winner.priority()) {
                winner = intent;
            } else if (winner.priority() == intent.priority()
                    && !winner.state().equals(intent.state())) {
                throw new AssertionError("equal-priority conflict at " + intent.pos());
            }
        }
        assertNotNull(winner, "missing block at " + x + "," + y + "," + z);
        assertEquals(expected, winner.state(),
                "wrong winner at " + x + "," + y + "," + z + ": " + winner.owner());
    }

}
