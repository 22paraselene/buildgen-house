package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ComponentProfile;
import com.buildgen.config.ConfigLoader;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.style.PlainsStyleProfile;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.StylePack;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** End-to-end contracts of the specialized residence and blacksmith buildings. */
class SpecializedBuildingTest {
    private record AssemblyPair(HouseGenerator.HouseAssembly oneFloor,
            HouseGenerator.HouseAssembly twoFloors) {
    }

    @Test
    void residenceUsesExactOneAndTwoFloorPrograms() {
        AssemblyPair pair = findPair("residence");
        GroundFloorPlan one = pair.oneFloor().ground();
        List<RoomPlan> oneRooms = one.floor().rooms();
        assertEquals(1, one.program().targetFloors());
        assertEquals(Set.of("living_1f", "kitchen_1f"), nonBedroomConfigIds(oneRooms));
        assertBedrooms(oneRooms, 1, 2);
        assertFalse(oneRooms.stream().anyMatch(room -> room.spec().type() == RoomType.BATHROOM));
        RoomPlan oneKitchen = byConfig(oneRooms, "kitchen_1f");
        assertTrue(oneKitchen.spec().publicSpace());
        assertTrue(byConfig(oneRooms, "living_1f").spec().publicSpace());
        assertChimney(pair.oneFloor());
        assertTrue(one.floor().annexes().isEmpty(), "residence has no blacksmith annex");

        GroundFloorPlan two = pair.twoFloors().ground();
        assertEquals(2, two.program().targetFloors());
        assertEquals(Set.of("living_2f", "kitchen_2f"), nonBedroomConfigIds(two.floor().rooms()));
        assertTrue(two.stair().isPresent());
        assertTrue(byConfig(two.floor().rooms(), "kitchen_2f").spec().publicSpace());
        assertChimney(pair.twoFloors());

        UpperFloorPlan upper = pair.twoFloors().upper().orElseThrow();
        assertUpperDining(two, upper);
        assertBedrooms(upper.rooms().rooms(), 2, 3);
        assertFalse(upper.rooms().rooms().stream()
                .anyMatch(room -> room.spec().type() == RoomType.BATHROOM));
        assertTrue(pair.twoFloors().plan().localIntents().stream()
                .anyMatch(intent -> intent.owner().contains("dining_table_set")));
    }

    @Test
    void blacksmithUsesExactProgramsStorageAndAnnex() {
        AssemblyPair pair = findPair("blacksmith");
        GroundFloorPlan one = pair.oneFloor().ground();
        assertEquals(1, one.program().targetFloors());
        assertEquals(Set.of("stockroom_1f", "kitchen_1f"), nonBedroomConfigIds(one.floor().rooms()));
        assertBedrooms(one.floor().rooms(), 1, 2);
        assertTrue(byConfig(one.floor().rooms(), "kitchen_1f").spec().publicSpace());
        assertTrue(byConfig(one.floor().rooms(), "stockroom_1f").spec().publicSpace());
        assertEquals(1, one.floor().annexes().size());
        assertChimney(pair.oneFloor());
        assertTrue(pair.oneFloor().plan().localIntents().stream()
                .anyMatch(intent -> intent.owner().contains("storage_cabinet")));

        GroundFloorPlan two = pair.twoFloors().ground();
        assertEquals(2, two.program().targetFloors());
        assertEquals(Set.of("stockroom_2f", "kitchen_2f"), nonBedroomConfigIds(two.floor().rooms()));
        assertTrue(two.stair().isPresent());
        assertEquals(1, two.floor().annexes().size());
        assertTrue(byConfig(two.floor().rooms(), "kitchen_2f").spec().publicSpace());
        assertChimney(pair.twoFloors());

        UpperFloorPlan upper = pair.twoFloors().upper().orElseThrow();
        assertUpperDining(two, upper);
        assertBedrooms(upper.rooms().rooms(), 2, 3);
        assertFalse(upper.rooms().rooms().stream()
                .anyMatch(room -> room.spec().type() == RoomType.BATHROOM));
        assertTrue(pair.twoFloors().plan().localIntents().stream()
                .anyMatch(intent -> intent.owner().contains("dining_table_set")));
    }

    @Test
    void specializedBuildingsKeepTheReferenceHouseAndUseSmallerRooms() {
        assertEquals("house", BuildingBlueprintRegistry.defaultBlueprint().id());
        BuildingConfig reference = BuildingBlueprintRegistry.configFor("house");
        assertEquals(List.of("living", "kitchen", "bathroom", "bedroom"),
                reference.requiredRooms().stream().map(BuildingConfig.RoomCount::id).toList());

        for (String id : List.of("residence", "blacksmith")) {
            BuildingConfig config = BuildingBlueprintRegistry.configFor(id);
            assertEquals(65, config.sizes().get(0).weight());
            assertEquals(35, config.sizes().get(1).weight());
            assertNotNull(config.upperLiving());
            assertEquals(RoomType.DINING, config.upperLiving().type());
            assertTrue(config.upperLiving().publicSpace());
            assertTrue(config.hasFloorSpecificRooms());
            assertEquals(List.of(5, 4), ComponentRuleResolver.resolve(
                    config, "dining_table_set", "upper_dining", 0, 2).widthPriority());
        }
        BuildingConfig residence = BuildingBlueprintRegistry.configFor("residence");
        BuildingConfig.RoomCount living = residence.requiredRooms().stream()
                .filter(room -> room.id().equals("living_1f")).findFirst().orElseThrow();
        assertEquals(8, living.dimensions().target(RoomType.LIVING, HouseSize.SMALL).width());
        assertEquals(12, living.dimensions().target(RoomType.LIVING, HouseSize.MEDIUM).width());
        assertEquals(10, living.dimensions().target(RoomType.LIVING, HouseSize.MEDIUM).height());
        assertEquals(List.of(4), ComponentRuleResolver.resolve(
                residence, "dining_table_set", "living_1f", 0, 1).widthPriority());
        BuildingConfig blacksmith = BuildingBlueprintRegistry.configFor("blacksmith");
        assertEquals(List.of(4), ComponentRuleResolver.resolve(
                blacksmith, "dining_table_set", "kitchen_1f", 0, 1).widthPriority());

        StylePack style = ConfigLoader.loadBundledStylePack("plains");
        ComponentProfile storage = style.cabinetTemplates().get("storage_cabinet");
        assertFalse(storage.tokens().containsKey('F'),
                "the storage middle row must not use solid logs");
        assertEquals(MaterialSlot.of("LARGE_SHELVES"), storage.actionAt('S').slot());
        assertEquals("up", storage.actionAt('B').properties().get("facing"));
        assertEquals(MaterialSlot.of("CEILING_LIGHT_PLANKS"),
                style.component("ceiling_light").actionAt('F').slot());
        assertEquals("minecraft:birch_planks",
                style.material().slots().get(MaterialSlot.of("CEILING_LIGHT_PLANKS")).pinned().id());
    }

    @Test
    void exactBlacksmithSeedDoesNotLoseItsSecondFloor() {
        long seed = 807585856437291683L;
        String buildingId = "blacksmith";
        BuildingConfig config = BuildingBlueprintRegistry.configFor(buildingId);
        RoomProgram program = RoomProgramPolicy.choose(
                seed, BuildingBlueprintRegistry.byId(buildingId));
        assertEquals(2, program.targetFloors(), "the reported seed must exercise the 2F attempt");

        HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(new GenerationContext(
                buildingId, config.category(), config.styleId(), seed,
                new GridPos(759, -61, -819), Direction.NORTH, new PlainsStyleProfile()));
        assertTrue(assembly.upper().isPresent(), "the full assembly must retain the second floor");
        assertEquals(2, assembly.plan().floors());
        assertTrue(assembly.upper().orElseThrow().rooms().rooms().stream()
                .anyMatch(room -> room.id().equals("upper_bedroom_2")));
        assertTrue(assembly.plan().localIntents().stream()
                .anyMatch(intent -> intent.owner().startsWith("component.chimney")),
                "the required chimney must survive the upper-door fix");
        assertTrue(assembly.plan().localIntents().stream()
                .anyMatch(intent -> intent.owner().startsWith("component.shack.structure")),
                "the required blacksmith shack must survive the upper-door fix");
    }

    @Test
    void upperWindowsAboveShackGenerateWhileGroundWindowsStillYieldToIt() {
        BuildingConfig blacksmith = BuildingBlueprintRegistry.configFor("blacksmith");
        for (long seed : new long[]{3, 6, 11, 12}) {
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(new GenerationContext(
                    "blacksmith", blacksmith.category(), blacksmith.styleId(), seed,
                    new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile()));
            assertTrue(assembly.upper().isPresent(), "seed " + seed + " must keep its upper storey");
            Set<Long> shackColumns = new HashSet<>();
            List<BlockIntent> wallGlass = new ArrayList<>();
            for (BlockIntent intent : assembly.plan().localIntents()) {
                if (intent.owner().startsWith("component.shack.")) {
                    shackColumns.add(CellSet.columnKey(intent.pos().right(),
                            intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET));
                }
                if (intent.owner().equals("component.windows")
                        && intent.state().id().contains("glass_pane")) {
                    wallGlass.add(intent);
                }
            }
            assertFalse(shackColumns.isEmpty(), "seed " + seed + " has a real shack");
            int upperNearShack = 0;
            for (BlockIntent window : wallGlass) {
                int wx = window.pos().right();
                int wz = window.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
                boolean near = false;
                for (long key : shackColumns) {
                    if (Math.max(Math.abs(wx - (int) (key >> 32)),
                            Math.abs(wz - (int) key)) <= 1) {
                        near = true;
                        break;
                    }
                }
                if (window.pos().y() >= 5) {
                    if (near) {
                        upperNearShack++;
                    }
                } else {
                    assertFalse(near, "seed " + seed + " ground window at " + wx + "," + wz
                            + " must keep clear of shack columns");
                }
            }
            assertTrue(upperNearShack > 0, "seed " + seed
                    + " should place upper windows on walls above/adjacent to the ground-only shack");
        }
    }

    @Test
    void blacksmithKeepsItsSeedChosenIdleSideAndOtherBuildingsKeepTheDefault() {
        BuildingConfig blacksmith = BuildingBlueprintRegistry.configFor("blacksmith");
        assertEquals(100, blacksmith.rules().layout().entranceSkew().chance());
        assertEquals(24, blacksmith.rules().layout().entranceSkew().relaxFromAttempt());
        Set<Side> chosenIdleSides = EnumSet.noneOf(Side.class);
        for (long seed = 0; seed < 12; seed++) {
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                    new GenerationContext("blacksmith", blacksmith.category(),
                            blacksmith.styleId(), seed, new GridPos(0, 64, 0),
                            Direction.NORTH, new PlainsStyleProfile()));
            GroundFloorPlan ground = assembly.ground();
            Side idle = ground.skewSide();
            assertNotNull(idle, "blacksmith seed " + seed + " keeps one idle side");
            chosenIdleSides.add(idle);
            RectInt root = ground.floor().roomById("living").orElseThrow()
                    .bounds().orElseThrow();
            for (RoomPlan room : ground.floor().rooms()) {
                if (room.id().equals("living")) {
                    continue;
                }
                RectInt bounds = room.bounds().orElseThrow();
                if (idle == Side.WEST) {
                    assertTrue(bounds.x0() >= root.x0(), "seed " + seed + " room "
                            + room.id() + " stays east of the idle west side");
                } else {
                    assertEquals(Side.EAST, idle);
                    assertTrue(bounds.x1() <= root.x1(), "seed " + seed + " room "
                            + room.id() + " stays west of the idle east side");
                }
            }
        }
        assertEquals(EnumSet.of(Side.EAST, Side.WEST), chosenIdleSides,
                "the seed still chooses which side stays idle");
        for (String buildingId : List.of("house", "residence")) {
            var skew = BuildingBlueprintRegistry.configFor(buildingId).rules()
                    .layout().entranceSkew();
            assertEquals(25, skew.chance(), buildingId + " keeps the default idle-side chance");
            assertEquals(6, skew.relaxFromAttempt(),
                    buildingId + " keeps the default relaxation attempt");
        }
    }

    @Test
    void publicSpaceOpenEdgesHaveNoStructuralIntents() {
        int openFloors = 0;
        for (String buildingId : List.of("residence", "blacksmith")) {
            BuildingConfig config = BuildingBlueprintRegistry.configFor(buildingId);
            for (long seed = 0; seed < 16; seed++) {
                HouseGenerator.HouseAssembly assembly;
                try {
                    assembly = HouseGenerator.assemble(new GenerationContext(
                            buildingId, config.category(), config.styleId(), seed,
                            new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile()));
                } catch (PlanValidationException failure) {
                    continue;
                }
                GroundFloorPlan ground = assembly.ground();
                assertPublicRoomsOpen(ground.floor());
                CellSet openGround = openColumns(ground.floor().rooms());
                if (!openGround.isEmpty()) {
                    openFloors++;
                    assertOpenFloor(assembly, openGround,
                            ground.floor().floorY(), ground.program().storeyHeight());
                }
                CellSet publicGround = publicColumns(ground.floor().rooms());
                if (!publicGround.isEmpty()) {
                    assertOpenFloor(assembly, publicGround,
                            ground.floor().floorY(), ground.program().storeyHeight());
                }
                if (assembly.upper().isPresent()) {
                    UpperFloorPlan upper = assembly.upper().orElseThrow();
                    assertPublicRoomsOpen(upper.rooms());
                    CellSet openUpper = openColumns(upper.rooms().rooms());
                    if (!openUpper.isEmpty()) {
                        openFloors++;
                        assertOpenFloor(assembly, openUpper,
                                upper.floorY(), ground.program().storeyHeight());
                    }
                    CellSet publicUpper = publicColumns(upper.rooms().rooms());
                    if (!publicUpper.isEmpty()) {
                        assertOpenFloor(assembly, publicUpper,
                                upper.floorY(), ground.program().storeyHeight());
                    }
                }
            }
        }
        assertTrue(openFloors > 0, "the audit must cover real open room edges");
    }

    private static void assertOpenFloor(
            HouseGenerator.HouseAssembly assembly,
            CellSet openColumns,
            int floorY,
            int storeyHeight) {
        for (BlockIntent intent : assembly.plan().localIntents()) {
            int worldY = intent.pos().y() + 64;
            String owner = intent.owner();
            if (!openColumns.contains(intent.pos().right(),
                    intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET)
                    || worldY <= floorY || worldY >= floorY + storeyHeight) {
                continue;
            }
            assertFalse(owner.equals("wall") || owner.startsWith("corner.post")
                            || owner.startsWith("ceiling."),
                    "open edge has structural intent " + intent
                            + " in building " + assembly.plan().resolvedSeed()
                            + " at relativeY=" + intent.pos().y());
        }
    }

    private static CellSet openColumns(List<RoomPlan> rooms) {
        CellSet open = CellSet.of();
        for (RoomPlan room : rooms) {
            for (String openId : room.openRoomIds()) {
                RoomPlan other = rooms.stream()
                        .filter(candidate -> candidate.id().equals(openId))
                        .findFirst().orElse(null);
                if (other != null) {
                    open = open.union(room.cells().ring4().intersection(other.cells()));
                }
            }
        }
        return open;
    }

    private static CellSet publicColumns(List<RoomPlan> rooms) {
        CellSet open = CellSet.of();
        for (RoomPlan room : rooms) {
            if (room.spec().publicSpace()) {
                open = open.union(room.cells());
            }
        }
        return open;
    }

    private static void assertPublicRoomsOpen(FloorPlan floor) {
        List<RoomPlan> rooms = floor.rooms();
        for (int i = 0; i < rooms.size(); i++) {
            RoomPlan a = rooms.get(i);
            if (!a.spec().publicSpace()) {
                continue;
            }
            for (int j = i + 1; j < rooms.size(); j++) {
                RoomPlan b = rooms.get(j);
                if (!b.spec().publicSpace()) {
                    continue;
                }
                CellSet sharedWalls = sharedWallsBetween(floor, a, b);
                assertTrue(sharedWalls.isEmpty(),
                        "public rooms must not share a wall: " + a.id() + " / " + b.id()
                                + " walls=" + sharedWalls);
            }
        }
    }

    private static CellSet sharedWallsBetween(FloorPlan floor, RoomPlan a, RoomPlan b) {
        CellSet walls = CellSet.of();
        for (CellSet.Cell wall : floor.wallCells()) {
            for (Side side : Side.values()) {
                boolean aPlus = a.cells().contains(wall.x() + side.dx(), wall.z() + side.dz())
                        && b.cells().contains(wall.x() - side.dx(), wall.z() - side.dz());
                boolean bPlus = b.cells().contains(wall.x() + side.dx(), wall.z() + side.dz())
                        && a.cells().contains(wall.x() - side.dx(), wall.z() - side.dz());
                if (aPlus || bPlus) {
                    walls = walls.union(CellSet.of(new com.buildgen.geom.RectInt(
                            wall.x(), wall.x() + 1, wall.z(), wall.z() + 1)));
                    break;
                }
            }
        }
        return walls;
    }

    private static void assertUpperDining(GroundFloorPlan ground, UpperFloorPlan upper) {
        RoomPlan groundLiving = ground.floor().roomById("living").orElseThrow();
        RoomPlan dining = upper.rooms().roomById("upper_living").orElseThrow();
        assertEquals(RoomType.DINING, dining.spec().type());
        assertEquals("upper_dining", dining.configRoomId());
        assertTrue(dining.spec().publicSpace());
        assertTrue(dining.cells().difference(groundLiving.cells()).isEmpty(),
                "upper dining must occupy the copied entrance-living footprint");
        assertEquals(1, upper.rooms().rooms().stream()
                .filter(room -> room.spec().type() == RoomType.DINING).count(),
                "upperLiving is not an additional free dining room");
    }

    private static void assertChimney(HouseGenerator.HouseAssembly assembly) {
        assertTrue(assembly.plan().localIntents().stream()
                .anyMatch(intent -> intent.owner().startsWith("component.chimney")),
                "the configured 100% chimney must be present, seed " + assembly.plan().resolvedSeed());
    }

    private static RoomPlan byConfig(List<RoomPlan> rooms, String id) {
        return rooms.stream().filter(room -> room.configRoomId().equals(id))
                .findFirst().orElseThrow();
    }

    private static Set<String> nonBedroomConfigIds(List<RoomPlan> rooms) {
        return rooms.stream().map(RoomPlan::configRoomId)
                .filter(id -> !id.startsWith("bedroom") && !id.startsWith("upper_bedroom")
                        && !id.equals("stair_room") && !id.equals("spiral_stair_room"))
                .collect(Collectors.toSet());
    }

    private static void assertBedrooms(List<RoomPlan> rooms, int min, int max) {
        long count = rooms.stream().filter(room -> room.spec().type() == RoomType.BEDROOM).count();
        assertTrue(count >= min && count <= max,
                "expected " + min + ".." + max + " bedrooms, got " + count);
    }

    private static AssemblyPair findPair(String buildingId) {
        HouseGenerator.HouseAssembly one = null;
        HouseGenerator.HouseAssembly two = null;
        String lastFailure = "";
        for (long seed = 0; seed < 60 && (one == null || two == null); seed++) {
            HouseGenerator.HouseAssembly assembly;
            int requestedFloors = RoomProgramPolicy.choose(seed,
                    BuildingBlueprintRegistry.byId(buildingId)).targetFloors();
            try {
                BuildingConfig config = BuildingBlueprintRegistry.configFor(buildingId);
                assembly = HouseGenerator.assemble(new GenerationContext(
                        buildingId, config.category(), config.styleId(), seed,
                        new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile()));
            } catch (PlanValidationException failure) {
                if (requestedFloors == 2) {
                    lastFailure = failure.toString();
                }
                continue;
            }
            if (assembly.ground().program().targetFloors() == 1 && one == null) {
                one = assembly;
            }
            if (assembly.upper().isPresent() && two == null) {
                two = assembly;
            }
        }
        assertNotNull(one, buildingId + " needs a successful one-floor sample");
        assertNotNull(two, buildingId + " needs a successful two-floor sample; last failure: "
                + lastFailure);
        return new AssemblyPair(one, two);
    }
}
