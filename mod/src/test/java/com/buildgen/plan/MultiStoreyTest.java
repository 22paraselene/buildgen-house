package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigLoader;
import com.buildgen.style.PlainsStyleProfile;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class MultiStoreyTest {
    private static GenerationContext context(String building, long seed) {
        BuildingConfig config = BuildingBlueprintRegistry.configFor(building);
        return new GenerationContext(building, config.category(), config.styleId(), seed,
                new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile());
    }

    @Test
    void threeStoreysReuseTheUpperTemplateWithContinuousFlights() {
        var assembly = HouseGenerator.assemble(context("residence", 11L), LightEmissionResolver.NONE,
                GenerationRuntime.defaults(), derivedFloors("residence", 3));
        assertChain(assembly, 3);
        UpperFloorPlan third = assembly.upperFloors().get(1);
        assertTrue(third.entryLanding().isConnected());
        assertFalse(third.entryLanding().isEmpty());
        assertTrue(assembly.plan().localIntents().stream().anyMatch(intent ->
                intent.owner().equals("component.dining_table_set")
                        && intent.pos().y() + assembly.ground().floor().floorY() >= third.floorY()));
        var config = BuildingBlueprintRegistry.configFor("residence");
        var room = third.rooms().rooms().stream().filter(candidate ->
                candidate.configRoomId().equals(config.upperLiving().id())).findFirst().orElseThrow();
        assertEquals(ComponentRuleResolver.resolve(config, "dining_table_set", room.configRoomId(),
                room.copyIndex(), 2).required(),
                ComponentRuleResolver.resolve(config, "dining_table_set", room.configRoomId(),
                        room.copyIndex(), 3).required());
    }

    @Test
    void derivedFourStoreyConfigKeepsTheSameContinuousChain() {
        var assembly = HouseGenerator.assemble(context("residence", 11L), LightEmissionResolver.NONE,
                GenerationRuntime.defaults(), derivedFloors("residence", 4));
        assertChain(assembly, 4);
    }

    @Test
    void largeFarmAlsoBuildsThreeStoreys() {
        var assembly = HouseGenerator.assemble(context("large_farm", 3L), LightEmissionResolver.NONE,
                GenerationRuntime.defaults(), derivedFloors("large_farm", 3));
        assertChain(assembly, 3);
    }

    @Test
    void currentStyleDoesNotEnableThreeStoreys() {
        for (String id : Set.of("residence", "large_farm")) {
            assertTrue(BuildingBlueprintRegistry.configFor(id).floors().stream()
                    .allMatch(choice -> choice.floors() <= 2), id + " keeps 3F opt-in disabled");
        }
    }

    @Test
    void forcedThreeStoreySeedThreeKeepsUpperPrivateRoomsReachable() {
        var assembly = HouseGenerator.assemble(context("residence", 3L), LightEmissionResolver.NONE,
                GenerationRuntime.defaults(), derivedFloors("residence", 3));
        assertChain(assembly, 3);
    }

    private static JsonObject floorChoice(int floors) {
        JsonObject choice = new JsonObject();
        choice.addProperty("floors", floors);
        choice.addProperty("weight", 100);
        return choice;
    }

    private static BuildingConfig derivedFloors(String id, int floors) {
        JsonObject root = resourceBuilding(id);
        while (!root.getAsJsonArray("floors").isEmpty()) {
            root.getAsJsonArray("floors").remove(0);
        }
        root.getAsJsonArray("floors").add(floorChoice(floors));
        var required = new com.google.gson.JsonArray();
        for (var element : root.getAsJsonObject("rooms").getAsJsonArray("required")) {
            JsonObject room = element.getAsJsonObject();
            var targets = room.getAsJsonArray("targetFloors");
            if (targets == null || targets.asList().stream().anyMatch(value -> value.getAsInt() == 2)) {
                if (targets != null) replaceTargetFloors(room, floors);
                required.add(room);
            }
        }
        root.getAsJsonObject("rooms").add("required", required);
        // Derive from the 2F program without mixing its 1F-only required rooms.
        // Optional rooms stay covered by moving their floor filter to this floor.
        var optional = root.getAsJsonObject("rooms").getAsJsonArray("optional");
        if (optional != null) {
            for (var element : optional) {
                JsonObject room = element.getAsJsonObject();
                if (room.has("targetFloors")) replaceTargetFloors(room, floors);
            }
        }
        return ConfigLoader.parseBuilding(root.toString());
    }

    private static void replaceTargetFloors(JsonObject room, int floors) {
        while (!room.getAsJsonArray("targetFloors").isEmpty()) {
            room.getAsJsonArray("targetFloors").remove(0);
        }
        room.getAsJsonArray("targetFloors").add(floors);
    }

    private static JsonObject resourceBuilding(String id) {
        String category = id.equals("large_farm") ? "agriculture" : "residential";
        try (var input = MultiStoreyTest.class.getResourceAsStream(
                "/buildgen/configs/building/" + category + "/" + id + ".json")) {
            return JsonParser.parseString(new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8))
                    .getAsJsonObject();
        } catch (java.io.IOException failure) {
            throw new AssertionError(failure);
        }
    }

    private static void assertChain(HouseGenerator.HouseAssembly assembly, int expectedFloors) {
        assertEquals(expectedFloors, assembly.plan().floors());
        assertEquals(expectedFloors - 1, assembly.upperFloors().size());
        assertEquals(expectedFloors - 1, assembly.upperShells().size());
        assertEquals(expectedFloors - 1, assembly.flights().size());
        if (expectedFloors > 2) {
            assertTrue(assembly.plan().localIntents().stream().noneMatch(intent ->
                    intent.owner().equals("roof.terrace.railing")
                            || intent.owner().equals("roof.terrace.eave")
                            || intent.owner().startsWith("door.terrace")
                            || intent.owner().startsWith("component.terrace_railing_light")),
                    "three-storey and taller plans do not copy the accessible two-storey terrace");
        }
        int groundY = assembly.ground().floor().floorY();
        ComponentWorld world = ComponentWorld.of(assembly.plan().localIntents(), groundY);
        int previousY = groundY;
        for (int index = 0; index < assembly.upperFloors().size(); index++) {
            UpperFloorPlan floor = assembly.upperFloors().get(index);
            StairFlight flight = assembly.flights().get(index);
            assertEquals(index + 2, floor.level());
            assertEquals(floor.floorY(), flight.upperY());
            assertEquals(previousY + flight.floorRise(), floor.floorY());
            assertEquals(flight.lowerY(), index == 0 ? groundY : assembly.upperFloors().get(index - 1).floorY());
            assertTrue(floor.exitLanding().difference(floor.floorCells()).isEmpty());
            assertTrue(floor.entryLanding().difference(floor.floorCells()).isEmpty());
            assertTrue(floor.floorCells().intersection(floor.stairShaftOpeningCells()).isEmpty());
            for (StairTread tread : flight.treads()) {
                LocalPos pos = new LocalPos(tread.footprint().x0(), tread.blockY() - groundY,
                        tread.footprint().z0() + HouseBlockPlanner.FORWARD_OFFSET);
                BlockIntent intent = world.get(pos);
                assertTrue(intent != null && intent.owner().equals("component.stair_rooms")
                        && !"minecraft:air".equals(intent.state().id()), "missing tread at " + pos);
            }
            assertTrue(assembly.plan().localIntents().stream().anyMatch(intent ->
                    intent.owner().startsWith("floor.upper") && intent.pos().y() + groundY == floor.floorY()));
            previousY = floor.floorY();
        }
        assertReachableThroughEveryFlight(assembly, world, groundY);
        assertUpperPrivateDoors(assembly, world);
        int topY = assembly.upperFloors().getLast().floorY();
        assertTrue(assembly.plan().localIntents().stream().filter(intent ->
                intent.owner().startsWith("roof.upper")).allMatch(intent ->
                intent.pos().y() + groundY >= topY));
        assertFalse(BlockIntentCompiler.compile(assembly.plan(),
                context(assembly.plan().categoryId().equals("agriculture") ? "large_farm" : "residence",
                        assembly.plan().resolvedSeed())).isEmpty());
    }

    private static void assertUpperPrivateDoors(
            HouseGenerator.HouseAssembly assembly, ComponentWorld world) {
        for (int index = 0; index < assembly.upperFloors().size(); index++) {
            UpperFloorPlan floor = assembly.upperFloors().get(index);
            BuildingShell shell = assembly.upperShells().get(index);
            for (RoomPlan room : floor.rooms().rooms()) {
                boolean publicRoom = room.spec().publicSpace()
                        || room.id().equals("upper_living") || room.id().equals("upper_corridor")
                        || room.openRoomIds().contains("upper_corridor");
                if (publicRoom) continue;
                List<BlockIntent> doors = world.values().stream()
                        .filter(intent -> intent.owner().equals("door." + room.id()))
                        .filter(intent -> "lower".equals(intent.state().property("half").orElse("")))
                        .toList();
                assertFalse(doors.isEmpty(), "upper private room has no door: " + room.id());
                for (BlockIntent door : doors) {
                    int x = door.pos().right();
                    int z = door.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
                    assertTrue(shell.walls().containsKey(new GridPos(x, floor.floorY(), z)),
                            "upper door is not on a shell wall: " + room.id());
                    Direction facing = Direction.byName(door.state().property("facing").orElseThrow());
                    assertTrue(facing != null, "upper door has no facing: " + room.id());
                    // A door is accessible from both faces; facing is the panel state,
                    // not a one-way restriction on who may open it.
                    boolean opensToPublic = false;
                    for (Direction side : List.of(facing, facing.getOpposite())) {
                        int publicX = x + side.getStepX();
                        int publicZ = z + side.getStepZ();
                        opensToPublic |= floor.rooms().rooms().stream()
                                .filter(candidate -> candidate.cells().contains(publicX, publicZ))
                                .anyMatch(candidate -> candidate.spec().publicSpace()
                                        || candidate.id().equals("upper_living")
                                        || candidate.id().equals("upper_corridor")
                                        || candidate.openRoomIds().contains("upper_corridor"));
                    }
                    assertTrue(opensToPublic, "upper door does not face public circulation: " + room.id()
                            + " at=" + x + "," + z + " facing=" + facing);
                }
            }
        }
    }

    private record Node(int x, int y, int z) {
        Node offset(int dx, int dy, int dz) {
            return new Node(x + dx, y + dy, z + dz);
        }
    }

    private static void assertReachableThroughEveryFlight(
            HouseGenerator.HouseAssembly assembly, ComponentWorld world, int groundY) {
        Map<Node, Set<Node>> graph = new HashMap<>();
        addFloor(graph, world, groundY, assembly.ground().floor().floorCells(), groundY);
        for (UpperFloorPlan floor : assembly.upperFloors()) {
            addFloor(graph, world, groundY, floor.floorCells(), floor.floorY());
        }
        for (StairFlight flight : assembly.flights()) {
            List<Node> entry = landingNodes(flight.entryLanding(), flight.lowerY());
            List<Node> treads = flight.treads().stream().map(tread -> new Node(
                    tread.footprint().x0(), tread.blockY(), tread.footprint().z0())).toList();
            for (Node node : entry) connect(graph, node, treads.getFirst());
            for (int index = 1; index < treads.size(); index++) {
                connect(graph, treads.get(index - 1), treads.get(index));
            }
            for (Node node : landingNodes(flight.exitLanding(), flight.upperY())) {
                connect(graph, treads.getLast(), node);
            }
        }
        Set<Node> visited = new HashSet<>();
        ArrayDeque<Node> queue = new ArrayDeque<>();
        for (var cell : assembly.flights().getFirst().entryLanding()) {
            Node start = new Node(cell.x(), assembly.flights().getFirst().lowerY(), cell.z());
            if (graph.containsKey(start)) {
                visited.add(start);
                queue.add(start);
            }
        }
        assertFalse(queue.isEmpty(), "no reachable ground living cell");
        while (!queue.isEmpty()) {
            Node current = queue.removeFirst();
            for (Node next : graph.getOrDefault(current, Set.of())) {
                if (visited.add(next)) queue.add(next);
            }
        }
        for (int index = 0; index < assembly.upperFloors().size(); index++) {
            UpperFloorPlan floor = assembly.upperFloors().get(index);
            var landings = floor.entryLanding().union(assembly.flights().get(index).exitLanding());
            for (var cell : landings) {
                assertTrue(visited.contains(new Node(cell.x(), floor.floorY(), cell.z())),
                        "unreachable landing at level " + floor.level() + " cell=" + cell
                                + " visited=" + visited.size() + " graph=" + graph.size()
                                + " flights=" + assembly.flights().stream().map(flight ->
                                landingNodes(flight.entryLanding(), flight.lowerY()) + "->"
                                        + landingNodes(flight.exitLanding(), flight.upperY())).toList());
            }
        }
    }

    private static void addFloor(Map<Node, Set<Node>> graph, ComponentWorld world,
            int groundY, Iterable<com.buildgen.geom.CellSet.Cell> cells, int floorY) {
        for (var cell : cells) {
            if (clear(world, groundY, cell.x(), floorY + 1, cell.z())
                    && clear(world, groundY, cell.x(), floorY + 2, cell.z())) {
                graph.computeIfAbsent(new Node(cell.x(), floorY, cell.z()), ignored -> new HashSet<>());
            }
        }
        for (Node node : List.copyOf(graph.keySet())) {
            if (node.y() != floorY) continue;
            for (Direction direction : Direction.Plane.HORIZONTAL) {
                Node next = node.offset(direction.getStepX(), 0, direction.getStepZ());
                if (graph.containsKey(next)) connect(graph, node, next);
            }
        }
    }

    private static List<Node> landingNodes(com.buildgen.geom.CellSet cells, int y) {
        List<Node> result = new java.util.ArrayList<>();
        for (var cell : cells) result.add(new Node(cell.x(), y, cell.z()));
        return result;
    }

    private static void connect(Map<Node, Set<Node>> graph, Node a, Node b) {
        graph.computeIfAbsent(a, ignored -> new HashSet<>()).add(b);
        graph.computeIfAbsent(b, ignored -> new HashSet<>()).add(a);
    }

    private static boolean clear(ComponentWorld world, int groundY, int x, int y, int z) {
        BlockIntent intent = world.get(new LocalPos(x, y - groundY, z + HouseBlockPlanner.FORWARD_OFFSET));
        return intent == null || intent.state().equals(BlockSpec.AIR);
    }
}
