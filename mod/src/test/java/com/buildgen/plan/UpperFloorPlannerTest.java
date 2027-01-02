package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.ConfigLoader;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.PlainsStyleProfile;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.nio.charset.StandardCharsets;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class UpperFloorPlannerTest {
    @Test
    void bundledRoomRulesExposeExplicitUpperCopyPolicy() {
        var config = ConfigLoader.loadBundledBuilding("house");
        var study = config.optionalRooms().stream()
                .filter(room -> room.id().equals("study")).findFirst().orElseThrow();
        assertFalse(study.shouldCopyToUpper(), "ordinary optional rooms stay off unless copyToUpper is explicit");
        assertTrue(config.copyToUpper("living", RoomType.LIVING),
                "the legacy living core keeps its vertical copy policy");
    }

    @Test
    void parsedExplicitCopyPolicyIsRetainedOnGroundRoomRule() throws Exception {
        String raw;
        try (var in = UpperFloorPlannerTest.class.getResourceAsStream(
                "/buildgen/configs/building/residential/house.json")) {
            raw = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        String patched = raw.replaceFirst("(\\\"id\\\"\\s*:\\s*\\\"study\\\")",
                "$1,\\\"copyToUpper\\\":true");
        var parsed = ConfigLoader.parseBuilding(patched);
        var study = parsed.optionalRooms().stream()
                .filter(room -> room.id().equals("study")).findFirst().orElseThrow();
        assertTrue(study.copyToUpper());
        assertTrue(parsed.copyToUpper("study", RoomType.STUDY));
    }

    @Test
    void explicitPrivateCopyIsGeneratedOneToOneWithAnUpperDoorVariant() throws Exception {
        String raw;
        try (var in = UpperFloorPlannerTest.class.getResourceAsStream(
                "/buildgen/configs/building/residential/house.json")) {
            raw = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        String patched = raw.replaceFirst("(\\\"id\\\"\\s*:\\s*\\\"kitchen\\\")",
                "$1,\\\"copyToUpper\\\":true");
        var config = ConfigLoader.parseBuilding(patched);
        var context = new GenerationContext("house", "residential", "plains", 12L,
                new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile());
        var assembly = HouseGenerator.assemble(context, LightEmissionResolver.NONE,
                GenerationRuntime.defaults(), config);
        RoomPlan groundKitchen = assembly.ground().floor().rooms().stream()
                .filter(room -> room.configRoomId().equals("kitchen")).findFirst().orElseThrow();
        RoomPlan upperKitchen = assembly.upper().orElseThrow().rooms().roomById("upper_kitchen")
                .orElseThrow();
        assertEquals(groundKitchen.cells(), upperKitchen.cells(), "explicit copy keeps the exact 1:1 outline");
        int upperFloorY = assembly.upper().orElseThrow().floorY();
        var upperDoorIntents = assembly.plan().localIntents().stream()
                .filter(intent -> intent.owner().equals("door.upper_kitchen")
                        && intent.state().property("half").isPresent())
                .toList();
        assertTrue(upperDoorIntents.stream().anyMatch(intent ->
                        intent.state().property("half").orElseThrow().equals("lower")),
                "the copied private room has a lower upper-floor door leaf");
        assertTrue(upperDoorIntents.stream().anyMatch(intent ->
                        intent.state().property("half").orElseThrow().equals("upper")),
                "the copied private room has an upper upper-floor door leaf");
        assertTrue(upperDoorIntents.stream().anyMatch(intent ->
                        intent.state().property("half").orElseThrow().equals("lower")
                                && intent.pos().y() == upperFloorY - context.origin().y() + 1),
                "the lower leaf starts at upper floorY+1");
        assertTrue(upperDoorIntents.stream().anyMatch(intent ->
                        intent.state().property("half").orElseThrow().equals("upper")
                                && intent.pos().y() == upperFloorY - context.origin().y() + 2),
                "the upper leaf is at upper floorY+2");
    }

    @Test
    void privateRoomCommitsIncludeTheFixedShaftWhenCheckingVoids() throws Exception {
        var ground = TestPlans.straight(4L, 5);
        // Keep the two-room shaft fixture independent of the village's required room count.
        String raw;
        try (var in = UpperFloorPlannerTest.class.getResourceAsStream(
                "/buildgen/configs/building/residential/house.json")) {
            raw = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        var fixture = com.google.gson.JsonParser.parseString(raw).getAsJsonObject();
        var required = fixture.getAsJsonObject("rooms").getAsJsonArray("upperRequired");
        required.asList().add(0, com.google.gson.JsonParser.parseString("""
                {"id":"bathroom","type":"BATHROOM","dimensions":[{"width":5,"depth":4}]}
                """));
        var upper = UpperFloorPlanner.plan(ground, ConfigLoader.parseBuilding(fixture.toString()));
        var shell = ShellBuilder.buildUpper(upper);
        assertTrue(upper.rooms().roomById("upper_bedroom").isPresent());
        assertTrue(upper.rooms().roomById("upper_bathroom").isPresent());
        assertTrue(ShellBuilder.dilate(upper.stairCoreCells()).difference(shell.structuralCells()).isEmpty());
        assertTrue(com.buildgen.geom.OutlineExtractor.enclosedVoids(shell.structuralCells(),
                shell.structuralCells().bounds().orElseThrow().expand(1)).isEmpty());
    }

    @Test
    void upperLivingCopiesTheGroundLivingRoomAndStairWell() {
        GroundFloorPlan ground = TestPlans.straight(12L, 5);
        StairFlight flight = TestPlans.flight(ground);
        UpperFloorPlan upper = TestPlans.upper(ground);
        StairReservation stair = ground.stair().orElseThrow();
        RoomPlan groundLiving = ground.floor().roomById("living").orElseThrow();
        RoomPlan upperLiving = upper.rooms().roomById("upper_living").orElseThrow();

        assertEquals(stair.cells(), upper.stairCoreCells(),
                "the upper stair well is the ground stair room, cell for cell");
        assertTrue(upperLiving.cells().difference(groundLiving.cells()).isEmpty(),
                "the upper living room copies the ground living room");
        RoomPlan upperStair = upper.rooms().roomById("upper_stair_room").orElseThrow();
        assertEquals(RoomType.STAIR_ROOM, upperStair.spec().type());
        assertEquals(flight.exitLanding(), upperStair.cells(),
                "the copied upper stair room keeps the exit-landing clear cells");
        assertTrue(upperStair.openRoomIds().contains("upper_living"),
                "public-space stair room is open to the copied public living room");
        assertTrue(flight.exitLanding().difference(upper.floorCells()).isEmpty(),
                "the stair exit landing is an upper floor slab");
        assertTrue(upper.floorCells().intersection(flight.treadCells()).isEmpty(),
                "treads stay open through the upper slab");
        if (!ground.corridorCells().isEmpty()) {
            assertTrue(upper.rooms().roomById("upper_corridor").isPresent(),
                    "a ground corridor produces an upper corridor");
            assertTrue(upperLiving.openRoomIds().contains("upper_corridor"),
                    "public upper living is connected to the copied corridor by an open edge");
            assertTrue(upper.rooms().roomById("upper_corridor").orElseThrow()
                    .openRoomIds().contains("upper_living"),
                    "copied corridor is open back to upper living");
        } else {
            assertTrue(upper.rooms().roomById("upper_corridor").isEmpty(),
                    "without a ground corridor no upper corridor is invented");
            assertTrue(upperLiving.openRoomIds().stream()
                    .noneMatch(id -> id.equals("upper_corridor")),
                    "without a ground corridor living has no corridor opening");
        }
        assertTrue(upperStair.openRoomIds().contains("upper_living"),
                "the stair landing remains open to public upper living");
    }

    @Test
    void spiralUpperFloorStacksTheSameStairWell() {
        GroundFloorPlan ground = TestPlans.spiral(2L);
        StairFlight flight = TestPlans.flight(ground);
        UpperFloorPlan upper = TestPlans.upper(ground);
        assertEquals(ground.stair().orElseThrow().cells(), upper.stairCoreCells());
        assertTrue(upper.rooms().roomById("upper_living").isPresent());
        RoomPlan upperStair = upper.rooms().roomById("upper_stair_room").orElseThrow();
        assertEquals(RoomType.SPIRAL_STAIR_ROOM, upperStair.spec().type());
        assertEquals(flight.exitLanding(), upperStair.cells());
        assertTrue(upper.rooms().roomById("upper_bedroom").isPresent());
        assertTrue(upper.rooms().rooms().stream().noneMatch(r -> r.spec().type() == RoomType.BATHROOM));
        assertTrue(flight.exitLanding().difference(upper.floorCells()).isEmpty());
    }

    @Test
    void knownCorridorSampleKeepsBothOpenDirections() {
        GroundFloorPlan ground = null;
        for (long seed = 0; seed < 48 && (ground == null || ground.corridorCells().isEmpty()); seed++) {
            ground = GroundFloorPlanner.plan(seed, TestPlans.program(2), TestPlans.SITE,
                    StairKind.STRAIGHT, 5);
        }
        assertTrue(ground != null && !ground.corridorCells().isEmpty(),
                "the sample range must include a real corridor");
        UpperFloorPlan upper = TestPlans.upper(ground);
        RoomPlan living = upper.rooms().roomById("upper_living").orElseThrow();
        RoomPlan corridor = upper.rooms().roomById("upper_corridor").orElseThrow();
        assertTrue(living.openRoomIds().contains(corridor.id()));
        assertTrue(corridor.openRoomIds().contains(living.id()));
    }

    @Test
    void sameSeedGivesTheSameUpperFloor() {
        UpperFloorPlan first = TestPlans.upper(TestPlans.straight(12L, 5));
        UpperFloorPlan again = TestPlans.upper(TestPlans.straight(12L, 5));
        assertEquals(first.rooms().structuralCells(), again.rooms().structuralCells());
        assertEquals(first.floorCells(), again.floorCells());
        assertEquals(first.structuralCells(), again.structuralCells());
    }

    @Test
    void upperRoomsAreNotConstrainedToTheGroundProjection() {
        GroundFloorPlan ground = TestPlans.straight(12L, 5);
        BuildingShell groundShell = ShellBuilder.build(ground);
        UpperFloorPlan upper = TestPlans.upper(ground);
        CellSet outside = upper.structuralCells()
                .difference(groundShell.structuralCells());
        assertTrue(outside.size() > 0,
                "the upper rooms are planned independently of the ground projection");
    }

    @Test
    void theSuppliedGroundShellDoesNotConstrainTheUpperPlan() {
        GroundFloorPlan ground = TestPlans.straight(12L, 5);
        BuildingShell real = ShellBuilder.build(ground);
        StairReservation stair = ground.stair().orElseThrow();
        StairFlight flight = TestPlans.flight(ground);
        CellSet core = stair.cells();
        CellSet floor = flight.exitLanding();
        BuildingShell minimal = new BuildingShell(
                core,
                core,
                floor,
                CellSet.of(),
                core.difference(floor),
                CellSet.of(),
                CellSet.of(),
                core.difference(floor),
                core.difference(floor),
                CellSet.of(),
                Map.of(),
                BuildingShell.NO_ENTRY_WALL);

        UpperFloorPlan fromReal = UpperFloorPlanner.plan(ground, real, stair, flight);
        UpperFloorPlan fromMinimal = UpperFloorPlanner.plan(ground, minimal, stair, flight);
        assertEquals(fromReal.rooms().structuralCells(), fromMinimal.rooms().structuralCells(),
                "the upper plan only copies the ground rooms, not the ground shell");
        assertEquals(fromReal.structuralCells(), fromMinimal.structuralCells());
    }

    @Test
    void upperFloorGrowsOptionalRoomsWithTheirOwnCorners() {
        for (long seed : new long[] {4L, 12L, 29L}) {
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                    new GenerationContext("residential", "plains", seed,
                            new GridPos(0, 64, 0), Direction.NORTH,
                            new PlainsStyleProfile()));
            UpperFloorPlan upper = assembly.upper().orElseThrow();
            BuildingShell shell = assembly.upperShell().orElseThrow();
            List<RoomPlan> rooms = upper.rooms().rooms();
            assertTrue(assembly.ground().floor().rooms().stream().noneMatch(r -> r.spec().type() == RoomType.BATHROOM));
            assertTrue(rooms.stream().noneMatch(r -> r.spec().type() == RoomType.BATHROOM));
            assertTrue(ShellBuilder.dilate(upper.stairCoreCells()).difference(shell.structuralCells()).isEmpty());
            Set<String> ids = rooms.stream().map(RoomPlan::id).collect(Collectors.toSet());
            assertTrue(rooms.size() >= 4,
                    "seed " + seed + " only planned " + rooms.size() + " upper rooms");
            assertTrue(ids.stream().anyMatch(id -> id.equals("upper_study")
                            || id.equals("upper_storage") || id.equals("upper_bedroom_2")),
                    "seed " + seed + " planned no optional upper room: " + ids);

            for (RoomPlan room : rooms) {
                assertEquals(4, room.cornerPostCells().size(),
                        room.id() + " must write the four corners of its rectangle");
                RectInt bounds = room.bounds().orElseThrow();
                assertTrue(bounds.width() > 1 && bounds.height() > 1,
                        room.id() + " must not be a one-cell-wide room");
                assertTrue(room.cells().difference(upper.floorCells()).isEmpty(),
                        room.id() + " clear cells are upper floor cells");
                if (room.spec().type().publicSpace()) {
                    continue;
                }
                boolean sharedWall = shell.walls().values().stream()
                        .anyMatch(info -> !info.exterior() && info.roomIds().contains(room.id())
                                && (info.roomIds().contains("upper_corridor")
                                || info.roomIds().contains("upper_living")));
                assertTrue(sharedWall,
                        room.id() + " has no wall shared with the copied living/corridor");
            }
        }
    }
}
