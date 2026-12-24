package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.PlainsStyleProfile;
import java.util.LinkedHashSet;
import java.util.List;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** Outline statistics are observations, never a reason to reroll a layout. */
class ExteriorGapRegressionTest {
    private static final long REPORTED_SEED = 1952683198545610042L;

    private static GenerationContext context(long seed) {
        return new GenerationContext("residential", "plains", seed, new GridPos(1120, -61, -666),
                Direction.NORTH, new PlainsStyleProfile());
    }

    @Test
    void reportedGroundLayoutKeepsItsRoomsAndCompiles() {
        HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(context(REPORTED_SEED));
        assertEquals(1, assembly.ground().effectiveFloors());
        var ground = assembly.ground();
        var floor = ground.floor();
        var requested = RoomProgramPolicy.choose(REPORTED_SEED);
        for (var request : requested.required()) {
            assertEquals(1L, floor.rooms().stream().filter(room -> room.configRoomId().equals(request.configRoomId())
                    && room.copyIndex() == request.copyIndex()).count(), request.configRoomId());
        }
        List<WorldIntent> compiled = BlockIntentCompiler.compile(assembly.plan(),
                context(REPORTED_SEED));
        assertFalse(compiled.isEmpty(), "the fixed house still compiles to block intents");
        var ctx = context(REPORTED_SEED);
        var solid = new java.util.HashSet<GridPos>();
        for (var intent : compiled) {
            if (!intent.state().id().equals("minecraft:air")) solid.add(intent.pos());
        }
        for (var cell : floor.floorCells()) {
            var pos = new LocalPos(cell.x(), 0, cell.z() + HouseBlockPlanner.FORWARD_OFFSET);
            assertTrue(solid.contains(ctx.orientation().toWorld(ctx.origin(), pos)), "missing floor " + cell);
        }
        reportOutline("house/" + REPORTED_SEED, floor);
    }

    @Test
    void sampleGroundOutlines() {
        for (long seed : new long[]{0L, 3L, 4L, 6L, 11L, 12L, 29L, 104L, 109L}) {
            GroundFloorPlan plan = GroundFloorPlanner.plan(
                    seed, RoomProgramPolicy.choose(seed), HouseGenerator.SITE);
            reportOutline("house/" + seed, plan.floor());
        }
    }

    // A one-cell run is only a proxy for a short step; do not assert zero.
    static void reportOutline(String sample, FloorPlan floor) {
        var projection = CellSet.builder();
        for (var room : floor.rooms()) projection.add(room.projectionCube());
        CellSet shape = projection.build();
        var holes = com.buildgen.geom.OutlineExtractor.enclosedVoids(shape, shape.bounds().orElseThrow().expand(1));
        var edges = new java.util.HashSet<>(shape.union(holes).boundaryEdges());
        int shortRuns = 0;
        for (var e : edges) {
            int dx = e.side().dz(), dz = e.side().dx();
            if (!edges.contains(new com.buildgen.geom.BoundaryEdge(e.x() + dx, e.z() + dz, e.side()))
                    && !edges.contains(new com.buildgen.geom.BoundaryEdge(e.x() - dx, e.z() - dz, e.side()))) {
                shortRuns++;
            }
        }
        System.out.printf("%s/level=%d gapCells=%d enclosedCells=%d singleEdgeRuns=%d%n",
                sample, floor.level(), narrowGapCells(floor).size(), holes.size(), shortRuns);
    }

    @Test
    void detectorFindsSingleCellSlitBetweenTwoRenderedRoomCubes() {
        RoomPlan west = new RoomPlan("west", new RoomSpec(RoomType.BEDROOM, 3, 3), false,
                CellSet.of(new RectInt(0, 3, 0, 3)), CellSet.of(), java.util.Set.of());
        RoomPlan east = new RoomPlan("east", new RoomSpec(RoomType.BEDROOM, 3, 3), false,
                CellSet.of(new RectInt(6, 9, 0, 3)), CellSet.of(), java.util.Set.of());
        FloorPlan floor = new FloorPlan(0, 64,
                CellSet.of(new RectInt(-3, 13, -3, 6)), List.of(west, east), CellSet.of());
        List<String> gaps = narrowGapCells(floor);
        assertTrue(gaps.contains("4,0"), "single empty column between cubes is reported: " + gaps);
        assertTrue(gaps.contains("4,1"), "slit spans the full shared room depth: " + gaps);
        assertTrue(gaps.contains("4,2"), "slit spans the full shared room depth: " + gaps);
    }

    /**
     * Rendered footprint: RoomStructureRenderer fills each room's full
     * projection cube boundary/corners, so diagonal cube corners are solid
     * even though the cell-wise envelope union omits them.
     */
    private static CellSet renderedFootprint(FloorPlan floor) {
        CellSet structural = CellSet.of();
        for (RoomPlan room : floor.rooms()) {
            structural = structural.union(CellSet.of(room.projectionCube()));
        }
        return structural;
    }

    /**
     * Exterior narrow gaps: runs of at most three non-structural cells caught
     * between two structural ends along a row or a column. Row-bounded runs are
     * vertical slits/recesses between wings; column-bounded runs only count
     * when a horizontal side is structural too, so an ordinary stepped facade
     * corner open on both left and right is not reported.
     */
    static List<String> narrowGapCells(FloorPlan floor) {
        CellSet structural = renderedFootprint(floor);
        RectInt bounds = structural.bounds().orElseThrow().expand(2);
        LinkedHashSet<String> gaps = new LinkedHashSet<>();
        for (int z = bounds.z0(); z < bounds.z1(); z++) {
            int runStart = Integer.MIN_VALUE;
            boolean leftBounded = false;
            boolean prevSolid = false;
            for (int x = bounds.x0(); x <= bounds.x1(); x++) {
                boolean solid = x < bounds.x1() && structural.contains(x, z);
                if (solid) {
                    if (runStart != Integer.MIN_VALUE && leftBounded && x - runStart <= 3) {
                        for (int rx = runStart; rx < x; rx++) {
                            gaps.add(rx + "," + z);
                        }
                    }
                    runStart = Integer.MIN_VALUE;
                    leftBounded = false;
                } else if (runStart == Integer.MIN_VALUE) {
                    runStart = x;
                    leftBounded = prevSolid;
                }
                prevSolid = solid;
            }
        }
        for (int x = bounds.x0(); x < bounds.x1(); x++) {
            int runStart = Integer.MIN_VALUE;
            boolean topBounded = false;
            boolean prevSolid = false;
            for (int z = bounds.z0(); z <= bounds.z1(); z++) {
                boolean solid = z < bounds.z1() && structural.contains(x, z);
                if (solid) {
                    if (runStart != Integer.MIN_VALUE && topBounded && z - runStart <= 3) {
                        boolean sideWall = false;
                        for (int rz = runStart; rz < z; rz++) {
                            sideWall |= structural.contains(x - 1, rz)
                                    || structural.contains(x + 1, rz);
                        }
                        if (sideWall) {
                            for (int rz = runStart; rz < z; rz++) {
                                gaps.add(x + "," + rz);
                            }
                        }
                    }
                    runStart = Integer.MIN_VALUE;
                    topBounded = false;
                } else if (runStart == Integer.MIN_VALUE) {
                    runStart = z;
                    topBounded = prevSolid;
                }
                prevSolid = solid;
            }
        }
        return List.copyOf(gaps);
    }
}
