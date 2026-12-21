package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.csg.CsgBlockIntents;
import com.buildgen.csg.CsgBuilding;
import com.buildgen.csg.CsgOpening;
import com.buildgen.csg.CsgShellPlan;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.PlainsStyleProfile;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/**
 * S1a: compares the read-only CSG shell against the production shell. Nothing
 * here writes back to {@code ShellBuilder}, {@code HouseBlockPlanner} or the
 * planners; a difference is measured and printed, not repaired.
 */
class CsgShellPlanTest {
    private static final int FLOOR_Y = 64;
    private static final int FORWARD_OFFSET = HouseBlockPlanner.FORWARD_OFFSET;
    private static final MaterialPalette PALETTE = MaterialResolver.resolve(new PlainsStyleProfile(), 0L);
    private static final Orientation NORTH = Orientation.of(Direction.NORTH);
    private static final long[] SEEDS = {0L, 4L, 12L, 29L};

    private record Fixture(
            long seed,
            GroundFloorPlan ground,
            BuildingShell shell,
            DoorPlan doors,
            StairFlight flight,
            UpperFloorPlan upper,
            BuildingShell upperShell,
            List<BlockIntent> intents,
            CsgShellPlan csg) {
    }

    private static Fixture fixture(long seed) {
        RoomProgram program = TestPlans.program(2, HouseSize.SMALL, 5);
        GroundFloorPlan ground = GroundFloorPlanner.plan(
                seed, program, TestPlans.SITE, StairKind.STRAIGHT, 5);
        BuildingShell shell = ShellBuilder.build(ground);
        DoorPlan doors = DoorPlanner.plan(ground);
        StairFlight flight = StairFlightPlanner.plan(ground);
        UpperFloorPlan upper = UpperFloorPlanner.plan(
                ground, shell, ground.stair().orElseThrow(), flight);
        BuildingShell upperShell = ShellBuilder.buildUpper(upper);
        List<BlockIntent> intents = HouseBlockPlanner.twoFloors(
                ground, shell, doors, upper, upperShell, flight, PALETTE, NORTH);
        CsgShellPlan csg = CsgShellPlan.of(
                ground, doors, upper, flight, intents, FORWARD_OFFSET, null);
        return new Fixture(seed, ground, shell, doors, flight, upper, upperShell, intents, csg);
    }

    private static CellSet stairOpen(Fixture fixture) {
        return fixture.flight().openingCells()
                .union(fixture.flight().centerColumn())
                .union(fixture.flight().entryLanding())
                .union(fixture.flight().exitLanding());
    }

    private static java.util.List<CellSet.Cell> cellsSix(CellSet set) {
        java.util.List<CellSet.Cell> out = new java.util.ArrayList<>();
        for (CellSet.Cell cell : set) {
            if (out.size() >= 6) {
                break;
            }
            out.add(cell);
        }
        return out;
    }

    private static CellSet carriedStairPosts(Fixture fixture) {
        RoomPlan stair = null;
        for (RoomPlan room : fixture.ground().floor().rooms()) {
            if ("stair_room".equals(room.id())) {
                stair = room;
            }
        }
        assertTrue(stair != null, "seed " + fixture.seed() + " has no stair_room");
        return stair.cornerPostCells()
                .difference(fixture.upperShell().floorCells())
                .difference(stairOpen(fixture));
    }

    /** Stair corner posts that still stand on the ground storey. */
    private static CellSet groundStairPosts(Fixture fixture) {
        RoomPlan stair = null;
        for (RoomPlan room : fixture.ground().floor().rooms()) {
            if ("stair_room".equals(room.id())) {
                stair = room;
            }
        }
        assertTrue(stair != null, "seed " + fixture.seed() + " has no stair_room");
        return stair.cornerPostCells()
                .difference(fixture.ground().floor().floorCells())
                .difference(fixture.doors().doorWallCells())
                .difference(fixture.doors().doorHeadCells())
                .difference(stairOpen(fixture));
    }

    private static CellSet usablePosts(FloorPlan floor, CellSet blocked) {
        CellSet posts = CellSet.of();
        for (RoomPlan room : floor.rooms()) {
            posts = posts.union(room.cornerPostCells());
        }
        return posts.difference(floor.floorCells()).difference(blocked);
    }

    private static CellSet expectedGroundWalls(Fixture fixture) {
        CellSet blocked = fixture.doors().doorWallCells()
                .union(fixture.doors().doorHeadCells());
        return fixture.shell().wallCells().union(
                usablePosts(fixture.ground().floor(), blocked));
    }

    private static CellSet expectedUpperWalls(Fixture fixture) {
        CellSet posts = usablePosts(fixture.upper().rooms(), stairOpen(fixture));
        return fixture.upperShell().wallCells()
                .union(posts)
                .union(carriedStairPosts(fixture));
    }

    @Test
    void perCellWallsMatchProductionForSeeds() {
        StringBuilder report = new StringBuilder();
        for (long seed : SEEDS) {
            Fixture fixture = fixture(seed);
            CsgShellPlan.WallDiff ground = CsgShellPlan.compare(
                    fixture.csg().ground(), expectedGroundWalls(fixture));
            CsgShellPlan.WallDiff upper = CsgShellPlan.compare(
                    fixture.csg().upper(), expectedUpperWalls(fixture));
            report.append("seed ").append(seed)
                    .append(" ground=csg:").append(ground.actual().size())
                    .append("/expected:").append(ground.expected().size())
                    .append("/missing:").append(ground.missing().size())
                    .append("/extra:").append(ground.extra().size())
                    .append(" upper=csg:").append(upper.actual().size())
                    .append("/expected:").append(upper.expected().size())
                    .append("/missing:").append(upper.missing().size())
                    .append("/extra:").append(upper.extra().size())
                    .append('\n');
            assertEquals(CellSet.of(), ground.missing(),
                    "seed " + seed + " lost 1F wall columns: " + ground.missing());
            assertEquals(CellSet.of(), upper.missing(),
                    "seed " + seed + " lost 2F wall columns: " + cellsSix(upper.missing()) + " extra=" + cellsSix(upper.extra()));
            assertEquals(CellSet.of(), ground.extra(),
                    "seed " + seed + " 1F wall columns not in the production shell: "
                            + ground.extra());
            assertEquals(CellSet.of(), upper.extra(),
                    "seed " + seed + " 2F wall columns not in the production shell: "
                            + upper.extra());
            assertFalse(fixture.csg().stairCornerPosts().isEmpty(),
                    "seed " + seed + " should carry the 2F stair corner posts");
        }
        System.out.println("[t688 wall parity]\n" + report);
    }

    @Test
    void stairCornerPostsAreContinuousAcrossFloors() {
        StringBuilder report = new StringBuilder();
        for (long seed : SEEDS) {
            Fixture fixture = fixture(seed);
            CellSet posts = fixture.csg().stairCornerPosts();
            CellSet groundPosts = groundStairPosts(fixture);
            assertEquals(carriedStairPosts(fixture), posts, "seed " + seed + " stair posts");
            assertEquals(CellSet.of(), groundPosts.difference(
                            fixture.csg().ground().wallColumns()),
                    "seed " + seed + " 1F does not carry the stair posts: "
                            + cellsSix(groundPosts));
            assertEquals(CellSet.of(), posts.difference(fixture.csg().upper().wallColumns()),
                    "seed " + seed + " 2F does not carry the stair posts: " + cellsSix(posts));
            for (CellSet.Cell post : groundPosts) {
                for (int y = FLOOR_Y; y < fixture.csg().ground().ceilingY(); y++) {
                    if (carvedByOpening(fixture.csg(), post.x(), y, post.z())) {
                        continue;
                    }
                    assertTrue(fixture.csg().ground().solid().contains(post.x(), y, post.z()),
                            "seed " + seed + " 1F post is not continuous at " + post + " y=" + y);
                }
            }
            for (CellSet.Cell post : posts) {
                for (int y = fixture.csg().upperY(); y < fixture.csg().upper().ceilingY(); y++) {
                    if (carvedByOpening(fixture.csg(), post.x(), y, post.z())) {
                        continue;
                    }
                    assertTrue(fixture.csg().upper().solid().contains(post.x(), y, post.z()),
                            "seed " + seed + " 2F post is not continuous at " + post + " y=" + y);
                }
            }
            report.append("seed ").append(seed)
                    .append(" stairPosts=").append(posts.size())
                    .append(' ').append(posts).append('\n');
        }
        System.out.println("[t688 stair posts]\n" + report);
    }

    private static boolean carvedByOpening(CsgShellPlan plan, int x, int y, int z) {
        return plan.unifiedOpenings().stream()
                .anyMatch(opening -> opening.volume().contains(x, y, z));
    }

    private static RectInt findTwoByTwo(CellSet cells) {
        for (CellSet.Cell cell : cells) {
            int x = cell.x();
            int z = cell.z();
            if (cells.contains(x + 1, z) && cells.contains(x, z + 1)
                    && cells.contains(x + 1, z + 1)) {
                return new RectInt(x, x + 2, z, z + 2);
            }
        }
        throw new AssertionError("no 2x2 common floor area for the synthetic atrium");
    }

    @Test
    void openingSetCoversRealDoorsStairPassagesWithoutLegacyWindowNormalization() {
        Fixture fixture = fixture(12L);
        List<CsgShellPlan.Opening> all = fixture.csg().unifiedOpenings();
        Set<CsgOpening.Kind> kinds = new HashSet<>();
        Set<String> sources = new HashSet<>();
        for (CsgShellPlan.Opening opening : all) {
            kinds.add(opening.kind());
            sources.add(opening.source());
        }
        assertTrue(kinds.contains(CsgOpening.Kind.DOOR), "doors are normalized: " + sources);
        assertTrue(kinds.contains(CsgOpening.Kind.STAIRWELL),
                "the stair hole is normalized: " + sources);
        assertTrue(sources.stream().anyMatch(source -> source.startsWith("door:ENTRY")),
                "entry door source is kept: " + sources);
        assertTrue(sources.stream().anyMatch(source -> source.startsWith("stair")),
                "stair source is kept: " + sources);
        // CsgShellPlan's optional window normalization only recognizes the legacy
        // plain minecraft:glass_pane under owner component.windows. The current
        // unified window component emits style-resolved stained glass panes and
        // gable panes under component.windows.gable, so real shell opening
        // coverage here is doors/passages/stairwells; no old window source is faked.
        assertEquals(Set.of(CsgOpening.Kind.DOOR, CsgOpening.Kind.STAIRWELL),
                kinds, "current plains shell fixture normalizes its real door/stair openings");
        if (!fixture.doors().passages().isEmpty()) {
            assertTrue(kinds.contains(CsgOpening.Kind.PASSAGE),
                    "passages are normalized when the plan has one: " + sources);
        }

        long normalizedDoors = all.stream()
                .filter(opening -> opening.kind() == CsgOpening.Kind.DOOR).count();
        long normalizedStairwells = all.stream()
                .filter(opening -> opening.kind() == CsgOpening.Kind.STAIRWELL).count();
        assertTrue(normalizedDoors > 0, "real door openings are normalized");
        assertTrue(normalizedStairwells > 0, "real stairwell openings supplement the doors");
        assertEquals(fixture.csg().groundOpenings().size()
                        + fixture.csg().upperOpenings().size(), all.size(),
                "unified opening set is exactly ground openings plus upper openings");
        System.out.println("[t688 openings] ground=" + fixture.csg().groundOpenings().size()
                + " upper=" + fixture.csg().upperOpenings().size()
                + " kinds=" + kinds);
    }

    @Test
    void syntheticAtriumCutsBothSlabsAndAirIsContinuous() {
        Fixture plain = fixture(12L);
        RectInt atrium = findTwoByTwo(
                plain.csg().ground().airAtY(plain.csg().ground().floorY() + 1)
                        .intersection(plain.csg().upper()
                                .airAtY(plain.csg().upper().floorY() + 1)));
        CsgShellPlan withAtrium = CsgShellPlan.of(
                plain.ground(), plain.doors(), plain.upper(), plain.flight(),
                plain.intents(), FORWARD_OFFSET, atrium);
        CsgBuilding ground = withAtrium.ground();
        CsgBuilding upper = withAtrium.upper();
        int ceiling = ground.ceilingY();
        int upperFloor = upper.floorY();
        assertEquals(ceiling, upperFloor, "the two floors share the slab row");

        CellSet hole = CellSet.of(atrium);
        assertEquals(CellSet.of(), ground.solidAtY(ceiling).intersection(hole),
                "1F ceiling still has the synthetic atrium slab");
        assertEquals(CellSet.of(), upper.solidAtY(upperFloor).intersection(hole),
                "2F floor still has the synthetic atrium slab");
        assertEquals(CellSet.of(), hole.difference(ground.airAtY(ceiling)),
                "1F ceiling hole is air");
        assertEquals(CellSet.of(), hole.difference(upper.airAtY(upperFloor)),
                "2F floor hole is air");
        for (CellSet.Cell cell : hole) {
            for (int y = ceiling - 2; y <= upperFloor + 2; y++) {
                boolean inGround = y < ceiling;
                boolean inUpper = y >= upperFloor;
                if (inGround) {
                    assertTrue(ground.air().contains(cell.x(), y, cell.z()),
                            "atrium air gap in 1F at " + cell + " y=" + y);
                }
                if (inUpper) {
                    assertTrue(upper.air().contains(cell.x(), y, cell.z()),
                            "atrium air gap in 2F at " + cell + " y=" + y);
                }
            }
        }
        assertEquals(plain.csg().ground().solid().size() - 2 * 2,
                ground.solid().size(), "the atrium removes four 1F ceiling cells");
        assertEquals(plain.csg().upper().solid().size() - 2 * 2,
                upper.solid().size(), "the atrium removes four 2F floor cells");
        System.out.println("[t688 synthetic atrium] " + atrium
                + " groundSolid " + plain.csg().ground().solid().size() + " -> " + ground.solid().size()
                + " upperSolid " + plain.csg().upper().solid().size() + " -> " + upper.solid().size());
    }

    @Test
    void realCommitterLtIsNotBackfilledByCsg() {
        CellSet site = CellSet.of(new RectInt(-3, 15, -3, 15));
        RoomPlan living = new RoomPlan("living", new RoomSpec(RoomType.LIVING, 1, 1), true,
                CellSet.of(new RectInt(0, 10, 0, 8)), CellSet.of(), Set.of());
        FloorPlan base = new FloorPlan(0, FLOOR_Y, site, List.of(living), CellSet.of());
        RoomPlan kitchen = new RoomPlan("kitchen", new RoomSpec(RoomType.KITCHEN, 1, 1), true,
                CellSet.of(new RectInt(7, 11, 4, 8)), CellSet.of(), Set.of());
        CommitResult result = RoomCommitter.tryCommit(base, kitchen, null);
        assertTrue(result.accepted(), "the committer fixture must be accepted: " + result.detail());

        CsgBuilding carved = CsgBuilding.of(result.plan());
        CellSet projection = carved.solidXZ();
        RectInt bounds = projection.bounds().orElseThrow();
        CellSet box = CellSet.of(bounds);
        assertNotEquals(box, projection, "L/T projection must not be its bounding rectangle");
        CellSet gap = box.difference(projection);
        assertFalse(gap.isEmpty(), "the L/T union leaves a concave gap");
        for (CellSet.Cell cell : gap) {
            assertFalse(carved.solid().contains(cell.x(), FLOOR_Y + 1, cell.z()),
                    "the notch is not filled solid at " + cell);
            assertFalse(carved.air().contains(cell.x(), FLOOR_Y + 1, cell.z()),
                    "the notch is outside the building, not net air at " + cell);
        }
        System.out.println("[t688 L/T] projection=" + projection.size()
                + " bbox=" + box.size() + " gap=" + gap.size());
    }

    @Test
    void roofProjectionAndSinglePassIntentsStayConsistent() {
        for (long seed : SEEDS) {
            Fixture fixture = fixture(seed);
            CellSet productionRoof = fixture.upperShell().structuralCells()
                    .union(usablePosts(fixture.upper().rooms(), stairOpen(fixture)))
                    .union(carriedStairPosts(fixture));
            assertEquals(productionRoof, fixture.csg().upper().solidXZ(),
                    "seed " + seed + " CSG projection would change the roof footprint: csg=" + fixture.csg().upper().solidXZ() + " expected=" + productionRoof);
            RoofPlan roof = RoofGenerator.generateRectangular(productionRoof,
                    CellSet.of(), fixture.upper().floorY() + 4, 0L);
            for (CellSet.Cell cell : productionRoof) {
                assertTrue(roof.footprint().contains(cell.x(), cell.z()),
                        "seed " + seed + " room projection lost structural cell "
                                + cell);
            }
            for (CellSet.Cell cell : roof.footprint()) {
                if (productionRoof.contains(cell.x(), cell.z())) {
                    continue;
                }
                boolean touches = false;
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (productionRoof.contains(cell.x() + dx,
                                cell.z() + dz)) {
                            touches = true;
                            break;
                        }
                    }
                    if (touches) {
                        break;
                    }
                }
                assertTrue(touches, "seed " + seed + " roof grew away from the "
                        + "projection at " + cell);
            }

            List<BlockIntent> intents = CsgBlockIntents.write(
                    fixture.csg().ground(),
                    com.buildgen.plan.BlockSpec.of("minecraft:stone_bricks"),
                    com.buildgen.plan.BlockSpec.of("minecraft:oak_planks"),
                    com.buildgen.plan.BlockSpec.of("minecraft:oak_planks"));
            Set<LocalPos> positions = new HashSet<>();
            Set<LocalPos> solidPositions = new HashSet<>();
            Set<LocalPos> airPositions = new HashSet<>();
            for (BlockIntent intent : intents) {
                assertTrue(positions.add(intent.pos()),
                        "seed " + seed + " wrote one position twice: " + intent.pos());
                if (intent.owner().equals("csg.wall")) {
                    solidPositions.add(intent.pos());
                }
                if (intent.owner().equals("csg.air")) {
                    airPositions.add(intent.pos());
                }
            }
            assertEquals(fixture.csg().ground().solid().size()
                            + fixture.csg().ground().air().size(),
                    intents.size(), "seed " + seed + " intent count is solid + air");
            assertTrue(airPositions.stream().noneMatch(solidPositions::contains),
                    "seed " + seed + " air overwrote a solid position");

            Set<LocalPos> productionWalls = new HashSet<>();
            for (BlockIntent intent : fixture.intents()) {
                if (!intent.owner().equals("wall")) {
                    continue;
                }
                int absoluteY = intent.pos().y() + fixture.ground().floor().floorY();
                if (absoluteY > fixture.csg().ground().floorY()
                        && absoluteY < fixture.csg().ground().ceilingY()) {
                    productionWalls.add(new LocalPos(intent.pos().right(),
                            absoluteY - fixture.csg().ground().floorY(),
                            intent.pos().forward() - FORWARD_OFFSET));
                }
            }
            Set<LocalPos> csgWalls = new HashSet<>();
            for (BlockIntent intent : intents) {
                if (intent.owner().equals("csg.wall")) {
                    csgWalls.add(intent.pos());
                }
            }
            Set<LocalPos> lost = new HashSet<>(productionWalls);
            lost.removeAll(csgWalls);
            Set<LocalPos> extraWalls = new HashSet<>(csgWalls);
            extraWalls.removeAll(productionWalls);
            Set<LocalPos> extraPosts = new HashSet<>();
            Set<LocalPos> extraOther = new HashSet<>();
            for (LocalPos pos : extraWalls) {
                boolean post = false;
                for (BlockIntent intent : fixture.intents()) {
                    if (intent.pos().right() == pos.right()
                            && intent.pos().forward() - FORWARD_OFFSET == pos.forward()
                            && intent.owner().startsWith("corner.post")) {
                        post = true;
                        break;
                    }
                }
                if (post) {
                    extraPosts.add(pos);
                } else {
                    extraOther.add(pos);
                }
            }
            Set<LocalPos> unexplained = new HashSet<>(lost);
            for (LocalPos pos : lost) {
                int absoluteY = fixture.csg().ground().floorY() + pos.y();
                boolean isOpeningCell = false;
                for (CsgShellPlan.Opening opening : fixture.csg().groundOpenings()) {
                    if (opening.volume().contains(pos.right(), absoluteY, pos.forward())) {
                        isOpeningCell = true;
                        break;
                    }
                }
                if (isOpeningCell) {
                    unexplained.remove(pos);
                }
            }
            assertEquals(Set.of(), unexplained,
                    "seed " + seed + " production wall intent lost outside an opening: " + unexplained);
            System.out.println("[t688 intents] seed " + seed
                    + " productionWalls=" + productionWalls.size()
                    + " csgWalls=" + csgWalls.size()
                    + " openingCarved=" + (lost.size() - unexplained.size())
                    + " unexplained=" + unexplained.size()
                    + " extraPosts=" + extraPosts.size()
                    + " extraOther=" + extraOther.size());
            if (!extraOther.isEmpty()) {
                List<LocalPos> sample = extraOther.stream().limit(12).toList();
                System.out.println("[t688 intents extra] seed " + seed + " " + sample);
            }
        }
    }
}
