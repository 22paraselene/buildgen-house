package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.CellSet;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.PlainsStyleProfile;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/**
 * Guards the single door-variant path: the four profiles and their group
 * weights, the deterministic weighted choice, one or two tangent leaves with
 * mirrored hinges, the single-door fallback when a second leaf does not fit,
 * the reserved second-leaf column and the orientation conversion at write time.
 */
class DoorVariantPlannerTest {
    private static final Orientation NORTH = Orientation.of(Direction.NORTH);
    private static final MaterialPalette PALETTE =
            MaterialResolver.resolve(new PlainsStyleProfile(), 0L);
    // ---------------------------------------------------------------- profiles

    @Test
    void fourBundledProfilesMatchThePlanContract() {
        assertEquals(4, DoorProfile.DEFAULTS.size());
        assertProfile(DoorProfile.ENTRY_SINGLE, DoorKind.ENTRY, 1, 20);
        assertProfile(DoorProfile.ENTRY_DOUBLE, DoorKind.ENTRY, 2, 80);
        assertProfile(DoorProfile.ROOM_SINGLE, DoorKind.ROOM, 1, 75);
        assertProfile(DoorProfile.ROOM_DOUBLE, DoorKind.ROOM, 2, 25);
        assertEquals("entry_door_single", DoorProfile.ENTRY_SINGLE.id());
        assertEquals("entry_door_double", DoorProfile.ENTRY_DOUBLE.id());
        assertEquals("room_door_single", DoorProfile.ROOM_SINGLE.id());
        assertEquals("room_door_double", DoorProfile.ROOM_DOUBLE.id());
        assertEquals(DoorProfile.ENTRY_GROUP, DoorProfile.ENTRY_SINGLE.group());
        assertEquals(DoorProfile.ROOM_GROUP, DoorProfile.ROOM_DOUBLE.group());
        assertEquals(DoorProfile.ENTRY_SINGLE.id(),
                DoorProfile.singleFallback(DoorKind.ENTRY).id());
        assertEquals(DoorProfile.ROOM_SINGLE.id(),
                DoorProfile.singleFallback(DoorKind.ROOM).id());
        assertTrue(DoorProfile.ENTRY_DOUBLE.doubleLeaf());
        assertFalse(DoorProfile.ROOM_SINGLE.doubleLeaf());
    }

    @Test
    void profileRejectsUnsupportedDefinitions() {
        assertThrows(IllegalArgumentException.class,
                () -> new DoorProfile("bad", DoorKind.ENTRY, 3, 10));
        assertThrows(IllegalArgumentException.class,
                () -> new DoorProfile("bad", DoorKind.ENTRY, 0, 10));
        assertThrows(IllegalArgumentException.class,
                () -> new DoorProfile("bad", DoorKind.ENTRY, 1, -1));
        assertThrows(IllegalArgumentException.class,
                () -> new DoorProfile(" ", DoorKind.ENTRY, 1, 10));
        assertThrows(IllegalArgumentException.class,
                () -> DoorProfile.ENTRY_SINGLE.requireGroup(false));
        assertThrows(IllegalArgumentException.class,
                () -> DoorProfile.ROOM_DOUBLE.requireGroup(true));
        DoorProfile.ENTRY_SINGLE.requireGroup(true);
        DoorProfile.ROOM_DOUBLE.requireGroup(false);
    }

    @Test
    void weightGroupsMustMatchTheirDoorPurpose() {
        assertEquals(DoorProfile.ENTRY_GROUP, DoorProfile.groupOf(DoorKind.ENTRY));
        assertEquals(DoorProfile.ROOM_GROUP, DoorProfile.groupOf(DoorKind.ROOM));
        assertThrows(IllegalArgumentException.class,
                () -> DoorVariantPlanner.choose(3L, true, DoorProfile.ROOM_GROUP));
        assertThrows(IllegalArgumentException.class,
                () -> DoorVariantPlanner.choose(3L, false, DoorProfile.ENTRY_GROUP));
        assertThrows(IllegalArgumentException.class,
                () -> new DoorVariantPlanner.WeightTable(
                        List.of(new DoorVariantPlanner.Weight("entry_door_single", 0)),
                        List.of(new DoorVariantPlanner.Weight("room_door_single", 1))));
    }

    @Test
    void weightListRejectsUnknownOrWrongGroupProfiles() {
        Map<String, DoorProfile> profiles = new HashMap<>();
        for (DoorProfile profile : DoorProfile.DEFAULTS) {
            profiles.put(profile.id(), profile);
        }
        assertThrows(IllegalArgumentException.class,
                () -> new DoorVariantPlanner.Catalog(
                        profiles, new DoorVariantPlanner.WeightTable(
                                List.of(new DoorVariantPlanner.Weight("missing_door", 1)),
                                List.of(new DoorVariantPlanner.Weight(
                                        DoorProfile.ROOM_SINGLE.id(), 1)))));
        assertThrows(IllegalArgumentException.class,
                () -> new DoorVariantPlanner.Catalog(
                        profiles, new DoorVariantPlanner.WeightTable(
                                List.of(new DoorVariantPlanner.Weight(
                                        DoorProfile.ROOM_SINGLE.id(), 1)),
                                List.of(new DoorVariantPlanner.Weight(
                                        DoorProfile.ROOM_SINGLE.id(), 1)))));
    }

    // ------------------------------------------------------------------ choice

    @Test
    void sameDoorSeedChoosesTheSameProfile() {
        for (long seed = 0; seed < 100; seed++) {
            assertEquals(
                    DoorVariantPlanner.choose(seed, true, DoorProfile.ENTRY_GROUP),
                    DoorVariantPlanner.choose(seed, true, DoorProfile.ENTRY_GROUP));
            assertEquals(
                    DoorVariantPlanner.choose(seed, false, DoorProfile.ROOM_GROUP),
                    DoorVariantPlanner.choose(seed, false, DoorProfile.ROOM_GROUP));
        }
    }

    @Test
    void defaultWeightsReproduceEntry20AndRoom25() {
        int samples = 4000;
        int entryDouble = 0;
        int roomDouble = 0;
        for (long seed = 0; seed < samples; seed++) {
            if (DoorVariantPlanner.choose(seed, true, DoorProfile.ENTRY_GROUP)
                    == DoorProfile.ENTRY_DOUBLE) {
                entryDouble++;
            }
            if (DoorVariantPlanner.choose(seed, false, DoorProfile.ROOM_GROUP)
                    == DoorProfile.ROOM_DOUBLE) {
                roomDouble++;
            }
        }
        assertEquals(0.80, entryDouble / (double) samples, 0.02,
                "entry doors widen 80% of the time");
        assertEquals(0.25, roomDouble / (double) samples, 0.02,
                "room doors widen 25% of the time");
    }

    @Test
    void configuredWeightsPinProfilesPerGroup() {
        DoorVariantPlanner.Catalog pinned = new DoorVariantPlanner.Catalog(
                DoorVariantPlanner.Catalog.DEFAULT.profiles(),
                new DoorVariantPlanner.WeightTable(
                        List.of(new DoorVariantPlanner.Weight(
                                DoorProfile.ENTRY_SINGLE.id(), 1)),
                        List.of(new DoorVariantPlanner.Weight(
                                DoorProfile.ROOM_DOUBLE.id(), 1))));
        for (long seed = 0; seed < 50; seed++) {
            assertEquals(DoorProfile.ENTRY_SINGLE,
                    DoorVariantPlanner.choose(seed, true, DoorProfile.ENTRY_GROUP, pinned));
            assertEquals(DoorProfile.ROOM_DOUBLE,
                    DoorVariantPlanner.choose(seed, false, DoorProfile.ROOM_GROUP, pinned));
        }
    }

    // ---------------------------------------------------------------- planning

    @Test
    void groundPlanKeepsTheDoorGraphAndPrimaryWallsUntouched() {
        int plans = 0;
        int doubles = 0;
        for (long seed = 0; seed < 12; seed++) {
            GroundFloorPlan ground;
            try {
                ground = TestPlans.straight(seed, 5);
            } catch (RuntimeException noPlan) {
                continue;
            }
            BuildingShell shell = ShellBuilder.build(ground);
            DoorPlan doors = DoorPlanner.plan(ground);
            CellSet baseDoorCells = doors.doorWallCells().union(doors.doorHeadCells());
            CellSet posts = HouseBlockPlanner.plannedCornerPosts(ground.floor())
                    .difference(baseDoorCells);
            DoorVariantPlanner.Plan variants = DoorVariantPlanner.planGround(
                    ground.floor(), shell, doors, ground.rootSeed(), posts);
            plans++;
            assertEquals(doors.doors().size(), variants.layouts().size(),
                    "seed " + seed + ": every planned door needs one variant");
            assertEquals(variants, DoorVariantPlanner.planGround(
                            ground.floor(), shell, doors, ground.rootSeed(), posts),
                    "seed " + seed + ": the variant plan must be seed-reproducible");
            assertEquals(ground.floor().rooms().size(),
                    doors.doors().size() + doors.passages().size()
                            + doors.openRooms().size(),
                    "seed " + seed + ": a second leaf is not a new door-graph edge");
            assertTrue(variants.extraLeafCells()
                            .intersection(doors.doorWallCells()).isEmpty(),
                    "seed " + seed + ": a second leaf never takes another wall cell");
            assertTrue(variants.extraLeafCells()
                            .intersection(doors.doorHeadCells()).isEmpty(),
                    "seed " + seed + ": a second leaf never takes another head cell");
            for (Door door : doors.doors()) {
                DoorVariantPlanner.Layout layout = variants.at(door.wallCell())
                        .orElseThrow();
                assertEquals(door.wallCell(), layout.primary(),
                        "seed " + seed + ": a wide door never moves the plan wall cell");
                assertEquals(door.kind(), layout.profile().use(),
                        "seed " + seed + ": profile purpose must match the door");
                if (layout.doubleLeaf()) {
                    doubles++;
                }
            }
        }
        assertTrue(plans >= 8, "too few straight plans: " + plans);
        assertTrue(doubles > 0, "no door widened in the sample");
    }

    @Test
    void doubleDoorsUseTangentAdjacentCellsWithMirroredHinges() {
        int widened = 0;
        for (long seed = 0; seed < 12; seed++) {
            GroundFloorPlan ground;
            try {
                ground = TestPlans.straight(seed, 5);
            } catch (RuntimeException noPlan) {
                continue;
            }
            BuildingShell shell = ShellBuilder.build(ground);
            DoorPlan doors = DoorPlanner.plan(ground);
            CellSet baseDoorCells = doors.doorWallCells().union(doors.doorHeadCells());
            DoorVariantPlanner.Plan variants = DoorVariantPlanner.planGround(
                    ground.floor(), shell, doors, ground.rootSeed(),
                    HouseBlockPlanner.plannedCornerPosts(ground.floor())
                            .difference(baseDoorCells));
            Map<GridPos, Door> byWall = new HashMap<>();
            for (Door door : doors.doors()) {
                byWall.put(door.wallCell(), door);
            }
            Set<GridPos> secondCells = new HashSet<>();
            for (Map.Entry<GridPos, DoorVariantPlanner.Layout> entry
                    : variants.layouts().entrySet()) {
                DoorVariantPlanner.Layout layout = entry.getValue();
                if (!layout.doubleLeaf()) {
                    continue;
                }
                widened++;
                Door door = byWall.get(entry.getKey());
                assertNotNull(door, "a variant cell must be a planned door");
                GridPos second = layout.second();
                Direction facing = DoorVariantPlanner.directionOf(door.axis());
                assertEquals(1, Math.abs(second.x() - door.wallCell().x())
                                + Math.abs(second.z() - door.wallCell().z()),
                        "the second leaf is one tangential cell away: " + second);
                assertTrue(second.equals(DoorVariantPlanner.leftCell(door.wallCell(), facing))
                                || second.equals(
                                        DoorVariantPlanner.rightCell(door.wallCell(), facing)),
                        "the second leaf must sit on the same wall line");
                assertEquals(0, (second.x() - door.wallCell().x()) * facing.getStepX()
                                + (second.z() - door.wallCell().z()) * facing.getStepZ(),
                        "the second leaf must not move along the door axis");
                // The second leaf keeps the same two sides of the wall.
                WallInfo info = shell.wallAt(second).orElseThrow();
                assertTrue(info.roomIds().contains(door.roomA()),
                        "the second leaf loses the parent side: " + info.roomIds());
                if (door.kind() == DoorKind.ENTRY) {
                    assertTrue(info.exterior(), "an entry second leaf stays exterior");
                } else {
                    assertTrue(info.roomIds().contains(door.roomB()),
                            "the second leaf loses the child side: " + info.roomIds());
                }
                // Mirror hinges: hinges sit on the outer edges, handles meet.
                assertNotEquals(layout.leaves().get(0).rightHinge(),
                        layout.leaves().get(1).rightHinge());
                assertEquals(second.equals(DoorVariantPlanner.leftCell(
                                door.wallCell(), facing)),
                        layout.leaves().get(0).rightHinge(),
                        "the primary leaf hinge mirrors the second leaf side");
                assertTrue(secondCells.add(second),
                        "two wide doors must not share a second leaf");
            }
        }
        assertTrue(widened > 0, "no wide door in the sample");
    }

    @Test
    void forcedDoubleFallsBackToSingleWithoutMovingThePrimaryWall() {
        DoorVariantPlanner.Catalog forced = new DoorVariantPlanner.Catalog(
                DoorVariantPlanner.Catalog.DEFAULT.profiles(),
                new DoorVariantPlanner.WeightTable(
                        List.of(new DoorVariantPlanner.Weight(
                                DoorProfile.ENTRY_DOUBLE.id(), 1)),
                        List.of(new DoorVariantPlanner.Weight(
                                DoorProfile.ROOM_DOUBLE.id(), 1))));
        int singles = 0;
        int doubles = 0;
        for (long seed = 0; seed < 12; seed++) {
            GroundFloorPlan ground;
            try {
                ground = TestPlans.straight(seed, 5);
            } catch (RuntimeException noPlan) {
                continue;
            }
            BuildingShell shell = ShellBuilder.build(ground);
            DoorPlan doors = DoorPlanner.plan(ground);
            CellSet baseDoorCells = doors.doorWallCells().union(doors.doorHeadCells());
            DoorVariantPlanner.Plan variants = DoorVariantPlanner.planGround(
                    ground.floor(), shell, doors, ground.rootSeed(),
                    HouseBlockPlanner.plannedCornerPosts(ground.floor())
                            .difference(baseDoorCells), forced);
            for (Door door : doors.doors()) {
                DoorVariantPlanner.Layout layout = variants.at(door.wallCell())
                        .orElseThrow();
                assertEquals(door.wallCell(), layout.primary(),
                        "a fallback never moves the primary wall cell");
                if (layout.doubleLeaf()) {
                    doubles++;
                } else {
                    singles++;
                    assertEquals(1, layout.profile().leafCount());
                    assertEquals(DoorProfile.singleFallback(door.kind()),
                            layout.profile(),
                            "a failed wide hit falls back to the single profile of its group");
                }
            }
        }
        assertTrue(singles > 0, "forced double must fall back where no second leaf fits");
        assertTrue(doubles > 0, "forced double still widens where a second leaf fits");
    }

    @Test
    void entryAndRoomSingleAndDoubleAllReachThePlan() {
        DoorVariantPlanner.Catalog singles = new DoorVariantPlanner.Catalog(
                DoorVariantPlanner.Catalog.DEFAULT.profiles(),
                new DoorVariantPlanner.WeightTable(
                        List.of(new DoorVariantPlanner.Weight(
                                DoorProfile.ENTRY_SINGLE.id(), 1)),
                        List.of(new DoorVariantPlanner.Weight(
                                DoorProfile.ROOM_SINGLE.id(), 1))));
        DoorVariantPlanner.Catalog doubles = new DoorVariantPlanner.Catalog(
                DoorVariantPlanner.Catalog.DEFAULT.profiles(),
                new DoorVariantPlanner.WeightTable(
                        List.of(new DoorVariantPlanner.Weight(
                                DoorProfile.ENTRY_DOUBLE.id(), 1)),
                        List.of(new DoorVariantPlanner.Weight(
                                DoorProfile.ROOM_DOUBLE.id(), 1))));
        int entryDoubles = 0;
        int roomDoubles = 0;
        for (long seed = 0; seed < 24; seed++) {
            GroundFloorPlan ground;
            try {
                ground = TestPlans.straight(seed, 5);
            } catch (RuntimeException noPlan) {
                continue;
            }
            BuildingShell shell = ShellBuilder.build(ground);
            DoorPlan doors = DoorPlanner.plan(ground);
            CellSet baseDoorCells = doors.doorWallCells().union(doors.doorHeadCells());
            CellSet posts = HouseBlockPlanner.plannedCornerPosts(ground.floor())
                    .difference(baseDoorCells);
            DoorVariantPlanner.Plan singlePlan = DoorVariantPlanner.planGround(
                    ground.floor(), shell, doors, ground.rootSeed(), posts, singles);
            DoorVariantPlanner.Plan doublePlan = DoorVariantPlanner.planGround(
                    ground.floor(), shell, doors, ground.rootSeed(), posts, doubles);
            for (Door door : doors.doors()) {
                DoorVariantPlanner.Layout single = singlePlan.at(door.wallCell())
                        .orElseThrow();
                DoorVariantPlanner.Layout wide = doublePlan.at(door.wallCell())
                        .orElseThrow();
                assertEquals(door.kind() == DoorKind.ENTRY
                                ? DoorProfile.ENTRY_SINGLE : DoorProfile.ROOM_SINGLE,
                        single.profile(),
                        "a pinned single weight list must never widen a door");
                assertEquals(door.wallCell(), single.primary());
                assertEquals(door.wallCell(), wide.primary());
                if (wide.profile().id().equals(DoorProfile.ENTRY_DOUBLE.id())) {
                    entryDoubles++;
                } else if (wide.profile().id().equals(DoorProfile.ROOM_DOUBLE.id())) {
                    roomDoubles++;
                } else {
                    assertEquals(DoorProfile.singleFallback(door.kind()), wide.profile(),
                            "a failed wide hit must fall back within its own group");
                }
            }
        }
        assertTrue(entryDoubles > 0, "no entry double door reached the plan");
        assertTrue(roomDoubles > 0, "no room double door reached the plan");
    }

    @Test
    void secondLeafJoinsTheReservationSet() {
        GroundFloorPlan ground = TestPlans.straight(7L, 5);
        BuildingShell shell = ShellBuilder.build(ground);
        DoorPlan doors = DoorPlanner.plan(ground);
        Map<GridPos, Door> byWall = new HashMap<>();
        for (Door door : doors.doors()) {
            byWall.put(door.wallCell(), door);
        }
        DoorVariantPlanner.Catalog forced = new DoorVariantPlanner.Catalog(
                DoorVariantPlanner.Catalog.DEFAULT.profiles(),
                new DoorVariantPlanner.WeightTable(
                        List.of(new DoorVariantPlanner.Weight(
                                DoorProfile.ENTRY_DOUBLE.id(), 1)),
                        List.of(new DoorVariantPlanner.Weight(
                                DoorProfile.ROOM_DOUBLE.id(), 1))));
        Set<Long> reserved = new HashSet<>();
        for (Door door : doors.doors()) {
            reserved.add(DoorVariantPlanner.key(door.wallCell().x(), door.wallCell().z()));
        }
        int observed = 0;
        for (Door door : doors.doors()) {
            DoorVariantPlanner.Layout layout = DoorVariantPlanner.planDoor(
                    door.wallCell(), DoorVariantPlanner.directionOf(door.axis()), door.kind(),
                    11L, shell, (info, pos) -> true, pos -> true, pos -> true,
                    reserved, Set.of(), forced);
            if (!layout.doubleLeaf()) {
                continue;
            }
            observed++;
            GridPos second = layout.second();
            assertTrue(reserved.contains(
                            DoorVariantPlanner.key(second.x(), second.z())),
                    "a second leaf must be reserved for later doors");
        }
        assertTrue(observed > 0, "no direct double layout in the sample");
    }

    // -------------------------------------------------------------- rendering

    @Test
    void fourOrientationsRotateFacingAndKeepMirrorHinges() {
        GroundFloorPlan ground = TestPlans.straight(7L, 5);
        BuildingShell shell = ShellBuilder.build(ground);
        DoorPlan doors = DoorPlanner.plan(ground);
        CellSet baseDoorCells = doors.doorWallCells().union(doors.doorHeadCells());
        DoorVariantPlanner.Plan variants = DoorVariantPlanner.planGround(
                ground.floor(), shell, doors, ground.rootSeed(),
                HouseBlockPlanner.plannedCornerPosts(ground.floor()).difference(baseDoorCells));
        for (Direction houseFacing : List.of(Direction.NORTH, Direction.EAST,
                Direction.SOUTH, Direction.WEST)) {
            Orientation orientation = Orientation.of(houseFacing);
            List<BlockIntent> intents = HouseBlockPlanner.singleFloor(
                    ground, shell, doors, PALETTE, orientation);
            int leaves = 0;
            for (Door door : doors.doors()) {
                DoorVariantPlanner.Layout layout = variants.at(door.wallCell()).orElseThrow();
                Direction worldFacing = orientation.toWorldDirection(
                        DoorVariantPlanner.directionOf(door.axis()));
                for (DoorVariantPlanner.Leaf leaf : layout.leaves()) {
                    leaves++;
                    BlockIntent lower = doorIntent(intents, leaf.cell(), 1);
                    BlockIntent upper = doorIntent(intents, leaf.cell(), 2);
                    assertNotNull(lower, "no lower leaf at " + leaf.cell()
                            + " for " + houseFacing);
                    assertNotNull(upper, "no upper leaf at " + leaf.cell()
                            + " for " + houseFacing);
                    assertEquals(worldFacing.getSerializedName(),
                            lower.state().property("facing").orElseThrow(),
                            "door facing must rotate with the house");
                    assertEquals(worldFacing.getSerializedName(),
                            upper.state().property("facing").orElseThrow());
                    String hinge = leaf.rightHinge() ? "right" : "left";
                    assertEquals(hinge,
                            lower.state().property("hinge").orElseThrow());
                    assertEquals(hinge,
                            upper.state().property("hinge").orElseThrow());
                }
                if (layout.doubleLeaf()) {
                    BlockIntent first = doorIntent(
                            intents, layout.leaves().get(0).cell(), 1);
                    BlockIntent second = doorIntent(
                            intents, layout.leaves().get(1).cell(), 1);
                    assertNotNull(first);
                    assertNotNull(second);
                    assertNotEquals(first.state().property("hinge"),
                            second.state().property("hinge"),
                            "the pair mirrors its hinges in every orientation");
                }
            }
            Set<Long> doorColumns = new HashSet<>();
            for (BlockIntent intent : intents) {
                if (intent.owner().startsWith("door.") && intent.pos().y() == 1
                        && intent.state().property("hinge").isPresent()) {
                    assertEquals("lower", intent.state().property("half").orElseThrow());
                    assertTrue(doorColumns.add(DoorVariantPlanner.key(
                            intent.pos().right(), intent.pos().forward())), "duplicate leaf " + intent.pos());
                }
            }
            assertEquals(leaves, doorColumns.size(),
                    "every leaf is written exactly once for " + houseFacing);
        }
    }

    @Test
    void secondLeafCellsAreNotCornerPosts() {
        for (long seed = 0; seed < 8; seed++) {
            GroundFloorPlan ground;
            try {
                ground = TestPlans.straight(seed, 5);
            } catch (RuntimeException noPlan) {
                continue;
            }
            BuildingShell shell = ShellBuilder.build(ground);
            DoorPlan doors = DoorPlanner.plan(ground);
            CellSet baseDoorCells = doors.doorWallCells().union(doors.doorHeadCells());
            CellSet posts = HouseBlockPlanner.plannedCornerPosts(ground.floor())
                    .difference(baseDoorCells);
            DoorVariantPlanner.Plan variants = DoorVariantPlanner.planGround(
                    ground.floor(), shell, doors, ground.rootSeed(), posts);
            assertTrue(variants.extraLeafCells().intersection(posts).isEmpty(),
                    "seed " + seed + ": a second leaf may not take a corner post");
        }
    }

    // ---------------------------------------------------------------- helpers

    private static void assertProfile(
            DoorProfile profile, DoorKind use, int leafCount, int weight) {
        assertEquals(use, profile.use());
        assertEquals(leafCount, profile.leafCount());
        assertEquals(weight, profile.defaultWeight());
        assertEquals(leafCount == 2, profile.doubleLeaf());
    }

    private static BlockIntent doorIntent(
            List<BlockIntent> intents, GridPos cell, int localY) {
        for (BlockIntent intent : intents) {
            if (intent.owner().startsWith("door.")
                    && intent.pos().right() == cell.x()
                    && intent.pos().forward()
                            == cell.z() + HouseBlockPlanner.FORWARD_OFFSET
                    && intent.pos().y() == localY) {
                return intent;
            }
        }
        return null;
    }
}
