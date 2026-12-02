package com.buildgen.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.GridPos;
import com.buildgen.plan.WorldIntent;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Resolution failures must be reported before the first world write. The empty
 * list is also a legal no-op: a rejected plan must never reach the placer with
 * blocks to roll back.
 */
class HousePlacerFailureTest {
    @Test
    void emptyIntentListWritesNothing() {
        PlacementResult result = HousePlacer.place(null, List.of());
        assertTrue(result.success());
        assertEquals(0, result.placed());
    }

    @Test
    void malformedBlockIdFailsBeforeAnyWrite() {
        WorldIntent bad = new WorldIntent(new GridPos(0, 64, 0), BlockSpec.of("not a valid id"), "test", 0);
        PlacementResult result = HousePlacer.place(null, List.of(bad));
        assertFalse(result.success());
        assertEquals(0, result.placed());
        assertEquals(0, result.rolledBack());
        assertTrue(result.message().contains("未写入世界"), result.message());
    }
}