package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.TokenFacing;
import com.buildgen.style.MaterialSlot;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Auto-recognition of multi-cell blocks inside one template grid: bed pairs
 * derive head/foot and TOWARD_WALL, chests derive facing and left/right/single
 * from the neighbour on the clockwise/counter-clockwise side of the facing.
 */
class AutoBlockPropertiesTest {
    private static final ComponentProfile.TokenAction BED = new ComponentProfile.TokenAction(
            ComponentProfile.TokenKind.MATERIAL, MaterialSlot.of("BED"), null, null,
            null, null, null, Map.of(), false);
    private static final String WHITE_BED = "minecraft:white_bed";

    private static ComponentProfile.TokenAction chest(TokenFacing facing) {
        return new ComponentProfile.TokenAction(
                ComponentProfile.TokenKind.MATERIAL, MaterialSlot.of("CHEST"), null, facing,
                null, null, null, Map.of(), false);
    }

    private static AutoBlockProperties.Cell cell(
            int offset, int row, int col,
            ComponentProfile.TokenAction action, String blockId) {
        return new AutoBlockProperties.Cell(offset, row, col, action, blockId);
    }

    private static AutoBlockProperties.Cell bed(int offset, int row, int col) {
        return cell(offset, row, col, BED, WHITE_BED);
    }

    private static long key(int offset, int row, int col) {
        return ComponentProfile.boxCellKey(offset, row, col);
    }

    @Test
    void bedPairsAlongDepthBecomeHeadAndFootWithTowardWallState() {
        Map<Long, Map<String, String>> pair = AutoBlockProperties.resolve(List.of(
                bed(1, 0, 1), bed(1, 1, 1)));
        assertEquals(2, pair.size());
        Map<String, String> head = pair.get(key(1, 0, 1));
        Map<String, String> foot = pair.get(key(1, 1, 1));
        assertNotNull(head);
        assertNotNull(foot);
        assertEquals("head", head.get("part"), "the cell nearer the wall is the head");
        assertEquals("TOWARD_WALL", head.get("facing"));
        assertEquals("false", head.get("occupied"));
        assertEquals("foot", foot.get("part"), "the inward cell is the foot");
        assertEquals("TOWARD_WALL", foot.get("facing"));
        assertEquals("false", foot.get("occupied"));
    }

    @Test
    void sideBySideBedsPairColumnByColumn() {
        // The 4-wide bed_set rows ["NBBN", ".BB."]: two bed columns share a row.
        Map<Long, Map<String, String>> beds = AutoBlockProperties.resolve(List.of(
                bed(1, 0, 1), bed(1, 0, 2), bed(1, 1, 1), bed(1, 1, 2)));
        assertEquals(4, beds.size());
        assertEquals("head", beds.get(key(1, 0, 1)).get("part"));
        assertEquals("head", beds.get(key(1, 0, 2)).get("part"));
        assertEquals("foot", beds.get(key(1, 1, 1)).get("part"));
        assertEquals("foot", beds.get(key(1, 1, 2)).get("part"));
    }

    @Test
    void horizontalIsolatedSplitAndNonBedBedCellsGetNoAutoProperties() {
        // Same row, adjacent columns: a bed is only multi-cell along depth.
        assertTrue(AutoBlockProperties.resolve(List.of(
                bed(1, 0, 0), bed(1, 0, 1))).isEmpty(),
                "a horizontal pair is not a bed pair");
        // A single bed cell has no partner.
        assertTrue(AutoBlockProperties.resolve(List.of(bed(1, 0, 0))).isEmpty());
        // Same row/col but a different section offset is not a neighbour.
        assertTrue(AutoBlockProperties.resolve(List.of(
                bed(0, 0, 0), bed(1, 1, 0))).isEmpty(),
                "bed pairing must not cross the y offset");
        // A bed next to a non-bed block does not pair.
        assertTrue(AutoBlockProperties.resolve(List.of(
                bed(1, 0, 0),
                cell(1, 1, 0, ComponentProfile.TokenAction.material(MaterialSlot.WALL),
                        "minecraft:stone"))).isEmpty());
        // A bed action with no resolved block is skipped.
        assertTrue(AutoBlockProperties.resolve(List.of(
                cell(1, 0, 0, BED, null), bed(1, 1, 0))).isEmpty());
        // Non-MATERIAL actions never receive auto properties, even for *_bed ids.
        assertTrue(AutoBlockProperties.resolve(List.of(
                cell(1, 0, 0, new ComponentProfile.TokenAction(
                        ComponentProfile.TokenKind.STAIR, MaterialSlot.STAIRS, null, null,
                        null, null, null, Map.of(), false), WHITE_BED))).isEmpty());
    }

    @Test
    void chestPairFacingIntoRoomUsesClockwiseNeighbourForLeft() {
        // Facing INTO_ROOM: clockwise side is ALONG_TANGENT (column + 1).
        Map<Long, Map<String, String>> pair = AutoBlockProperties.resolve(List.of(
                cell(1, 0, 0, chest(TokenFacing.INTO_ROOM), "minecraft:chest"),
                cell(1, 0, 1, chest(TokenFacing.INTO_ROOM), "minecraft:chest")));
        assertEquals(2, pair.size());
        Map<String, String> left = pair.get(key(1, 0, 0));
        Map<String, String> right = pair.get(key(1, 0, 1));
        assertNotNull(left);
        assertNotNull(right);
        assertEquals("left", left.get("type"),
                "the chest with its neighbour on the CW side is the left half");
        assertEquals("right", right.get("type"),
                "the chest with its neighbour on the CCW side is the right half");
        assertEquals("INTO_ROOM", left.get("facing"));
        assertEquals("INTO_ROOM", right.get("facing"));
    }

    @Test
    void chestPairWithFacingAlongTangentUsesDepthNeighbours() {
        // Facing ALONG_TANGENT: clockwise side is TOWARD_WALL (row - 1), so in
        // a vertical pair row 1 sees row 0 on its CW side and becomes the left
        // half, while row 0 sees row 1 on its CCW side and becomes the right.
        Map<Long, Map<String, String>> pair = AutoBlockProperties.resolve(List.of(
                cell(1, 0, 0, chest(TokenFacing.ALONG_TANGENT), "minecraft:chest"),
                cell(1, 1, 0, chest(TokenFacing.ALONG_TANGENT), "minecraft:chest")));
        assertEquals("right", pair.get(key(1, 0, 0)).get("type"));
        assertEquals("left", pair.get(key(1, 1, 0)).get("type"));
        assertEquals("ALONG_TANGENT", pair.get(key(1, 0, 0)).get("facing"));

        // Facing TOWARD_WALL: clockwise side is AGAINST_TANGENT (col - 1), so
        // in a horizontal pair col 1 sees col 0 on its CW side and is the left
        // half; col 0 sees col 1 on its CCW side and is the right half.
        Map<Long, Map<String, String>> wallPair = AutoBlockProperties.resolve(List.of(
                cell(1, 0, 0, chest(TokenFacing.TOWARD_WALL), "minecraft:chest"),
                cell(1, 0, 1, chest(TokenFacing.TOWARD_WALL), "minecraft:chest")));
        assertEquals("right", wallPair.get(key(1, 0, 0)).get("type"));
        assertEquals("left", wallPair.get(key(1, 0, 1)).get("type"));
        assertEquals("TOWARD_WALL", wallPair.get(key(1, 0, 0)).get("facing"));
    }

    @Test
    void loneChestGetsFacingAndSingleType() {
        Map<Long, Map<String, String>> single = AutoBlockProperties.resolve(List.of(
                cell(1, 0, 0, chest(TokenFacing.INTO_ROOM), "minecraft:chest")));
        assertEquals(1, single.size());
        assertEquals("single", single.get(key(1, 0, 0)).get("type"));
        assertEquals("INTO_ROOM", single.get(key(1, 0, 0)).get("facing"));

        // A non-chest neighbour does not turn the chest into a double chest.
        Map<Long, Map<String, String>> nextToStone = AutoBlockProperties.resolve(List.of(
                cell(1, 0, 0, chest(TokenFacing.INTO_ROOM), "minecraft:chest"),
                cell(1, 0, 1, ComponentProfile.TokenAction.material(MaterialSlot.WALL),
                        "minecraft:stone")));
        assertEquals(1, nextToStone.size());
        assertEquals("single", nextToStone.get(key(1, 0, 0)).get("type"));

        // A chest neighbour in another offset is not adjacent; it stays single.
        Map<Long, Map<String, String>> split = AutoBlockProperties.resolve(List.of(
                cell(1, 0, 0, chest(TokenFacing.INTO_ROOM), "minecraft:chest"),
                cell(2, 0, 1, chest(TokenFacing.INTO_ROOM), "minecraft:chest")));
        assertEquals("single", split.get(key(1, 0, 0)).get("type"));
        assertEquals("single", split.get(key(2, 0, 1)).get("type"));
    }

    @Test
    void trappedChestAndChestNeighboursPairButUnfacedChestsDoNot() {
        // isChestId accepts any *chest id, including trapped_chest, and a
        // chest/trapped_chest pair still counts as neighbours.
        Map<Long, Map<String, String>> trapped = AutoBlockProperties.resolve(List.of(
                cell(1, 0, 0, chest(TokenFacing.INTO_ROOM), "minecraft:trapped_chest"),
                cell(1, 0, 1, chest(TokenFacing.INTO_ROOM), "minecraft:chest")));
        assertEquals("left", trapped.get(key(1, 0, 0)).get("type"));
        assertEquals("right", trapped.get(key(1, 0, 1)).get("type"));

        // Without a semantic facing there is nothing to derive left/right from.
        assertTrue(AutoBlockProperties.resolve(List.of(
                cell(1, 0, 0, chest(null), "minecraft:chest"),
                cell(1, 0, 1, chest(null), "minecraft:chest"))).isEmpty());

        // A chest next to another block id ending in chest still pairs; a
        // chest-shaped token whose block is not a chest gets nothing.
        Map<Long, Map<String, String>> pair = AutoBlockProperties.resolve(List.of(
                cell(1, 0, 0, chest(TokenFacing.INTO_ROOM), "minecraft:chest"),
                cell(1, 0, 1, chest(TokenFacing.INTO_ROOM), "minecraft:barrel")));
        assertEquals(1, pair.size());
        assertEquals("single", pair.get(key(1, 0, 0)).get("type"));
    }

    @Test
    void unrelatedBlocksNeverGetAutoProperties() {
        ComponentProfile.TokenAction planks = ComponentProfile.TokenAction.material(
                MaterialSlot.WALL);
        Map<Long, Map<String, String>> other = AutoBlockProperties.resolve(List.of(
                cell(1, 0, 0, planks, "minecraft:oak_planks"),
                cell(1, 1, 0, planks, "minecraft:oak_planks"),
                cell(1, 0, 1, planks, "minecraft:barrel")));
        assertTrue(other.isEmpty());
        assertFalse(other.containsKey(key(1, 0, 0)));
        assertNull(other.get(key(1, 1, 0)));
        // Auto properties only exist for MATERIAL actions; stairs/slabs with a
        // chest-like id are left alone.
        ComponentProfile.TokenAction slab = ComponentProfile.TokenAction.material(
                MaterialSlot.SLAB);
        assertTrue(AutoBlockProperties.resolve(List.of(
                cell(1, 0, 0, slab, "minecraft:chest"),
                cell(1, 0, 1, slab, "minecraft:chest"))).isEmpty());
    }
}
