package com.buildgen.plan;

import com.buildgen.config.LayoutConfig;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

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
}
