package com.buildgen.plan;

import com.buildgen.config.LayoutConfig;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RoomAlignmentTest {
    private static final RoomSpec SPEC = new RoomSpec(RoomType.BEDROOM, 2, 2);
    private static final CellSet HOST = CellSet.of(new RectInt(0, 10, 0, 12));
    private static final LayoutConfig.CornerAlignment RULES = new LayoutConfig.CornerAlignment(2, 3);

    private static RoomAlignment alignment(CellSet cells, int post, int wall) {
        var host = new RoomPlan("host", SPEC, true, cells, CellSet.of(), Set.of()).withCornerPostsWritten();
        var floor = new FloorPlan(0, 64, TestPlans.BIG_SITE, List.of(host), CellSet.of());
        return new RoomAlignment(floor, new LayoutConfig.CornerAlignment(post, wall));
    }

    @Test
    void aPostMovesBothIncidentFacesButNotTheirOpposites() {
        var target = new RectInt(13, 19, 2, 7);
        var snap = alignment(HOST, 2, 3);
        assertEquals(new RectInt(11, 19, 0, 7), snap.snap(target, SPEC));
        assertEquals(target, alignment(HOST, 0, 3).snap(target, SPEC));
    }

    @Test
    void oppositeEndsUseTheSameSnapshot() {
        var target = new RectInt(12, 18, 1, 10);
        assertEquals(new RectInt(11, 18, 0, 12), alignment(HOST, 2, 3).snap(target, SPEC));
    }

    @Test
    void wallSnapRequiresAnActualPerpendicularFoot() {
        var snap = alignment(HOST, 2, 3);
        assertEquals(new RectInt(11, 20, 4, 8), snap.snap(new RectInt(14, 20, 4, 8), SPEC));
        var beyond = new RectInt(14, 20, 15, 19);
        assertEquals(beyond, snap.snap(beyond, SPEC));
        var carved = HOST.difference(CellSet.of(new RectInt(5, 10, 3, 10)));
        var mouth = new RectInt(13, 20, 5, 8);
        assertEquals(mouth, alignment(carved, 2, 3).snap(mouth, SPEC));
        // The recess also has horizontal walls at z=3 and z=9, sampled at x=7.
        assertEquals(new RectInt(6, 12, 4, 9),
                alignment(carved, 2, 3).snap(new RectInt(8, 12, 5, 8), SPEC));
    }

    @Test
    void inwardAlignmentDoesNotShrinkTheIncomingRoom() {
        var target = new RectInt(9, 10, 4, 5);
        assertEquals(target, alignment(HOST, 2, 3).snap(target, SPEC));
    }

    @Test
    void anInwardTargetOnOneAxisDoesNotPreventExpansionOnTheOther() {
        var target = new RectInt(12, 18, -1, 8);
        assertEquals(new RectInt(11, 18, -1, 8), alignment(HOST, 2, 3).snap(target, SPEC));
    }

    @Test
    void incomingOriginalOutlineCanExpandAnExistingRoom() {
        var existing = room("existing", new RectInt(0, 4, 0, 5));
        var incoming = room("incoming", new RectInt(-1, 4, 6, 10));
        var snap = new RoomAlignment(floor(existing), RULES);
        var committed = floor(existing, incoming);
        var result = snap.expandExisting(committed, incoming.bounds().orElseThrow(), incoming.id(),
                Set.of(), CellSet.of());
        var expanded = result.roomById(existing.id()).orElseThrow();
        assertEquals(CellSet.of(new RectInt(-1, 4, 0, 5)), expanded.cells());
        assertEquals(new RectInt(-2, 5, -1, 6), expanded.projectionCube());
        assertEquals(incoming.cells(), result.roomById(incoming.id()).orElseThrow().cells());
        assertEquals(existing.cells(), committed.roomById(existing.id()).orElseThrow().cells());
    }

    @Test
    void existingExpansionDoesNotTakeTheWallBandFromAThirdRoom() {
        var existing = room("existing", new RectInt(0, 4, 0, 5));
        var incoming = room("incoming", new RectInt(-1, 4, 6, 10));
        var third = room("third", new RectInt(-4, -1, 1, 4));
        var snap = new RoomAlignment(floor(existing, third), RULES);
        var committed = floor(existing, third, incoming);
        var result = snap.expandExisting(committed, incoming.bounds().orElseThrow(), incoming.id(),
                Set.of(third.id()), CellSet.of());
        for (var prior : committed.rooms()) {
            assertEquals(prior.cells(), result.roomById(prior.id()).orElseThrow().cells(), prior.id());
        }
        assertEquals(CellSet.of(new RectInt(-1, 0, 1, 4)),
                result.wallCells().intersection(CellSet.of(new RectInt(-1, 0, 1, 4))));
    }

    @Test
    void corridorLengthensAndShortensAtTheFarEndWithoutMovingItsTwoCellSeam() {
        var body = CellSet.of(new RectInt(0, 5, 0, 6));
        var corridor = CellSet.of(new RectInt(5, 9, 2, 4));
        var seam = CellSet.of(new RectInt(5, 6, 2, 4));
        var living = new RoomPlan("living", new RoomSpec(RoomType.LIVING, 4, 4), true,
                body.union(corridor), corridor, Set.of()).withWholeShapeCorners();
        for (int farEnd : List.of(8, 10)) {
            var attached = room("attached", new RectInt(6, farEnd, 5, 8));
            var placed = floor(living, attached);
            var adjusted = CorridorAlignment.align(placed, corridor, Side.EAST, attached.id(), CellSet.of(), RULES);
            var expected = CellSet.of(new RectInt(5, farEnd, 2, 4));
            assertEquals(expected, adjusted.cells(), "corridor far end " + farEnd);
            assertEquals(seam, adjusted.cells().intersection(body.ring4()));
            var adjustedLiving = adjusted.floor().roomById(living.id()).orElseThrow();
            assertEquals(body.union(expected), adjustedLiving.cells());
            assertEquals(expected, adjustedLiving.reservedCells());
            assertTrue(adjustedLiving.cells().isConnected());
            assertEquals(attached.cells(), adjusted.floor().roomById(attached.id()).orElseThrow().cells());
            var sharedWall = CellSet.of(new RectInt(6, farEnd, 4, 5));
            assertFalse(adjusted.floor().wallCells().intersection(sharedWall).isEmpty(),
                    "the attached room must still have a shared wall at its door");
            assertEquals(body.union(corridor), placed.roomById(living.id()).orElseThrow().cells());
        }
    }

    @Test
    void bothResizedCorridorsKeepTheirTwoCellSeamAndCopyUpstairs() {
        assertCorridorCopies(14L, TestPlans.program(2), LayoutConfig.DEFAULT, true);

        var compact = new RoomProgram(2, List.of(TestPlans.request(RoomType.LIVING, 10, 10),
                TestPlans.request(RoomType.BEDROOM, 3, 3)), List.of());
        var rules = new LayoutConfig(LayoutConfig.Mode.ORGANIC, null,
                List.of(new LayoutConfig.PassRule("corridor", 100)), null, null, null, null, null);
        assertCorridorCopies(10L, compact, rules, false);
    }

    private static void assertCorridorCopies(long seed, RoomProgram program, LayoutConfig rules, boolean extendsEnd) {
        try (var metrics = RoomPlanningMetrics.open()) {
            var ground = GroundFloorPlanner.plan(seed, program, TestPlans.BIG_SITE, StairKind.STRAIGHT, 5, rules);
            var result = metrics.snapshot();
            assertEquals(extendsEnd ? 1 : 0, result.corridorsExtended(), "seed " + seed + " " + result.report());
            assertEquals(extendsEnd ? 0 : 1, result.corridorsShortened(), "seed " + seed + " " + result.report());
            assertEquals(2, ground.effectiveFloors(), "seed " + seed);
            var corridor = ground.corridorCells();
            var rect = corridor.bounds().orElseThrow();
            assertEquals(CellSet.of(rect), corridor, "the corridor remains rectangular");
            assertEquals(2, Math.min(rect.width(), rect.height()), "the corridor cross-section stays two wide");
            var body = ground.floor().roomById("living").orElseThrow().cells().difference(corridor);
            var seam = corridor.intersection(body.ring4());
            assertEquals(2, seam.size(), "only the near-end two columns join the living room");
            assertTrue(seam.isConnected());

            var upper = UpperFloorPlanner.plan(ground);
            var upperCorridor = upper.rooms().rooms().stream().filter(room -> room.spec().type() == RoomType.CORRIDOR)
                    .findFirst().orElseThrow();
            assertEquals(corridor, upperCorridor.cells(), "upstairs must copy even the resized far end");
            assertTrue(FloorPlan.sharesEdge(upperCorridor.cells(),
                    upper.rooms().roomById("upper_living").orElseThrow().cells()));
        }
    }

    private static RoomPlan room(String id, RectInt rect) {
        return new RoomPlan(id, SPEC, true, CellSet.of(rect), CellSet.of(), Set.of()).withCornerPostsWritten();
    }

    private static FloorPlan floor(RoomPlan... rooms) {
        return new FloorPlan(1, 64, TestPlans.BIG_SITE, List.of(rooms), CellSet.of());
    }

    @Test
    void corridorsAndStairsAnchorOthersButNeverSnapThemselves() {
        for (RoomType type : List.of(RoomType.CORRIDOR,
                RoomType.STAIR_ROOM, RoomType.SPIRAL_STAIR_ROOM)) {
            var spec = new RoomSpec(type, 1, 1);
            var host = new RoomPlan("public", spec, true, HOST, CellSet.of(), Set.of())
                    .withCornerPostsWritten();
            var floor = new FloorPlan(0, 64, TestPlans.BIG_SITE, List.of(host), CellSet.of());
            var snap = new RoomAlignment(floor, new LayoutConfig.CornerAlignment(2, 3));
            var nearPost = new RectInt(13, 19, 2, 7);
            assertEquals(new RectInt(11, 19, 0, 7), snap.snap(nearPost, SPEC),
                    type + " posts must still pull a private room's corner");
            var nearWall = new RectInt(14, 20, 4, 8);
            assertEquals(new RectInt(11, 20, 4, 8), snap.snap(nearWall, SPEC),
                    type + " walls must still pull a private room's edge");
            assertEquals(nearPost, snap.snap(nearPost, spec),
                    type + " must not move its own post-facing corners");
            assertEquals(nearWall, snap.snap(nearWall, spec),
                    type + " must not move its own wall-facing corners");
        }
    }

    @Test
    void mergedCorridorConvexCornersAnchorPrivateRooms() {
        CellSet shape = CellSet.of(new RectInt(0, 5, 0, 5))
                .union(CellSet.of(new RectInt(5, 8, 0, 2)));
        RoomPlan living = new RoomPlan("living", new RoomSpec(RoomType.LIVING, 3, 3), true,
                shape, CellSet.of(), Set.of()).withWholeShapeCorners();
        FloorPlan floor = new FloorPlan(0, 64, TestPlans.BIG_SITE, List.of(living), CellSet.of());
        assertTrue(living.wholeShapeCorners());
        CellSet.Cell corridorCorner = null;
        for (CellSet.Cell post : living.cornerPostCells()) {
            if (post.x() >= 6) {
                corridorCorner = post;
                break;
            }
        }
        assertNotNull(corridorCorner, "the appended corridor owns its outer convex corners");
        int x = corridorCorner.x();
        int z = corridorCorner.z();
        var snap = new RoomAlignment(floor, new LayoutConfig.CornerAlignment(2, 0));
        RectInt probe = new RectInt(x + 2, x + 4, z + 2, z + 4);
        assertNotEquals(probe, snap.snap(probe, SPEC),
                "a private room's corner must snap to the corridor's convex post");
    }
}
