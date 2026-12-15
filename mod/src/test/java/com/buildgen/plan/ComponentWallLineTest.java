package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.ConfigException;
import com.buildgen.config.ConfigLoader;
import com.buildgen.plan.ComponentPlacement.StoreySpan;
import java.util.List;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** The profile wall line maps the real wall cell onto its declared depth row. */
class ComponentWallLineTest {
    private static ComponentProfile profile(Integer wallLine) {
        String line = wallLine == null ? "" : "\"wallLine\":" + wallLine + ",";
        return ConfigLoader.parseComponentProfile("{"
                + "\"id\":\"wall_test\"," + line
                + "\"tokens\":{\".\":\"NONE\"},"
                + "\"widths\":[{\"width\":3,\"sections\":[{\"anchors\":[\"STOREY_1\"],"
                + "\"offset\":0,\"grid\":[\"...\",\"...\",\"...\"]}]}]}");
    }

    private static int zAt(ComponentPlacement placement, int depth) {
        return placement.cell(depth, 0)[1];
    }

    @Test
    void wallLineZeroOneTwoPlaceTheWallRowAsDeclared() {
        StoreySpan span = new StoreySpan(ComponentProfile.Anchor.STOREY_1, 0, 5);
        ComponentPlacement lineZero = ComponentPlacement.atWall(
                null, 10, 10, Direction.NORTH, 3, List.of(span), false, profile(0));
        assertEquals(9, zAt(lineZero, 0), "wallLine 0 starts one cell inside the wall");
        assertEquals(10, zAt(lineZero, -1), "the wall cell is outside the grid");

        ComponentPlacement lineOne = ComponentPlacement.atWall(
                null, 10, 10, Direction.NORTH, 3, List.of(span), false, profile(1));
        assertEquals(10, zAt(lineOne, 0), "wallLine 1 puts the wall on row 0");

        ComponentPlacement lineTwo = ComponentPlacement.atWall(
                null, 10, 10, Direction.NORTH, 3, List.of(span), false, profile(2));
        assertEquals(10, zAt(lineTwo, 1), "wallLine 2 puts the wall on row 1");
        assertEquals(11, zAt(lineTwo, 0), "row 0 is outside the wall");
        assertEquals(9, zAt(lineTwo, 2), "row 2 is inside the wall");
    }

    @Test
    void wallAnchoredPlacementNeedsAProfileWallLine() {
        assertThrows(ConfigException.class, () -> profile(null).requireWallLine());
        assertThrows(ConfigException.class, () -> ComponentPlacement.atWall(
                null, 10, 10, Direction.NORTH, 3,
                List.of(new StoreySpan(ComponentProfile.Anchor.STOREY_1, 0, 5)),
                false, profile(null)));
    }
}
