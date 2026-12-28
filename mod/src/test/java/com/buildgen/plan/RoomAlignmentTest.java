package com.buildgen.plan;

import com.buildgen.config.LayoutConfig;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RoomAlignmentTest {
    private static final RoomSpec SPEC = new RoomSpec(RoomType.BEDROOM, 2, 2);
    private static final CellSet HOST = CellSet.of(new RectInt(0, 10, 0, 12));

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
    void rejectedShrinkCannotInvertOrUndersizeAnAxis() {
        var target = new RectInt(9, 12, 4, 8);
        assertEquals(target, alignment(HOST, 2, 3).snap(target, SPEC));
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
