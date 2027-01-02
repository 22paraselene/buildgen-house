package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.TokenFacing;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Auto-recognition of multi-cell blocks inside one template grid (furniture
 * templates):
 *
 * <ul>
 *   <li>a bed pair along the template depth gets {@code part=head} on the
 *       cell nearer the wall and {@code part=foot} on the inner cell, with
 *       {@code facing=TOWARD_WALL} and {@code occupied=false};</li>
 *   <li>a chest gets {@code facing} from the token's semantic facing and
 *       {@code type=left/right/single} from an adjacent chest cell: a chest
 *       whose neighbour sits on the clockwise side of the facing is the left
 *       half, one whose neighbour sits on the counter-clockwise side is the
 *       right half (matching {@code ChestBlock.getConnectedDirection}).</li>
 * </ul>
 *
 * <p>Explicit token properties are merged later by {@link TokenStateResolver}
 * and still win over these auto values.</p>
 */
final class AutoBlockProperties {
    private AutoBlockProperties() {
    }

    /** One grid cell participating in auto recognition. */
    record Cell(int offset, int row, int col, ComponentProfile.TokenAction action,
            String blockId) {
    }

    static Map<Long, Map<String, String>> resolve(List<Cell> cells) {
        Map<Long, Cell> byKey = new HashMap<>();
        for (Cell cell : cells) {
            byKey.put(key(cell), cell);
        }
        Map<Long, Map<String, String>> out = new HashMap<>();
        for (Cell cell : cells) {
            if (cell.action().kind() == ComponentProfile.TokenKind.DOOR
                    && cell.action().half() == null) {
                // A room-placed door without an explicit half is a complete
                // two-cell door: the upper property belongs to y+1 of the same
                // grid cell, and adjacent door cells share one hinge rule.
                int left = 0;
                while (isAutoDoor(cell, byKey, cell.col() - left - 1)) {
                    left++;
                }
                int right = 0;
                while (isAutoDoor(cell, byKey, cell.col() + right + 1)) {
                    right++;
                }
                int length = left + 1 + right;
                String hinge = length == 1 || left == length - 1 ? "left" : "right";
                Map<String, String> lower = new LinkedHashMap<>();
                lower.put("half", "lower");
                lower.put("hinge", hinge);
                out.put(key(cell), lower);
                Map<String, String> upper = new LinkedHashMap<>();
                upper.put("half", "upper");
                upper.put("hinge", hinge);
                out.put(ComponentProfile.boxCellKey(
                        cell.offset() + 1, cell.row(), cell.col()), upper);
                continue;
            }
            if (cell.blockId() == null
                    || cell.action().kind() != ComponentProfile.TokenKind.MATERIAL) {
                continue;
            }
            if (cell.blockId().endsWith("_bed")) {
                boolean inward = isFamily(byKey, cell.offset(), cell.row() + 1, cell.col(),
                        "_bed");
                boolean outward = isFamily(byKey, cell.offset(), cell.row() - 1, cell.col(),
                        "_bed");
                if (!inward && !outward) {
                    continue;
                }
                Map<String, String> props = new LinkedHashMap<>();
                props.put("part", inward ? "head" : "foot");
                props.put("facing", "TOWARD_WALL");
                props.put("occupied", "false");
                out.put(key(cell), props);
            } else if (isChestId(cell.blockId()) && cell.action().facing() != null) {
                TokenFacing facing = cell.action().facing();
                boolean left = neighborIsChest(byKey, cell,
                        ComponentProfile.glyphRightOf(facing));
                boolean right = neighborIsChest(byKey, cell,
                        ComponentProfile.glyphLeftOf(facing));
                Map<String, String> props = new LinkedHashMap<>();
                props.put("facing", facing.name());
                props.put("type", left ? "left" : right ? "right" : "single");
                out.put(key(cell), props);
            }
        }
        return out;
    }

    private static boolean isAutoDoor(Cell cell, Map<Long, Cell> byKey, int col) {
        Cell other = byKey.get(ComponentProfile.boxCellKey(
                cell.offset(), cell.row(), col));
        return other != null
                && other.action().kind() == ComponentProfile.TokenKind.DOOR
                && other.action().half() == null;
    }

    private static long key(Cell cell) {
        return ComponentProfile.boxCellKey(cell.offset(), cell.row(), cell.col());
    }

    private static boolean isFamily(Map<Long, Cell> byKey, int offset, int row, int col,
            String suffix) {
        Cell other = byKey.get(ComponentProfile.boxCellKey(offset, row, col));
        return other != null && other.blockId() != null && other.blockId().endsWith(suffix);
    }

    private static boolean neighborIsChest(Map<Long, Cell> byKey, Cell cell, TokenFacing side) {
        int[] step = ComponentProfile.glyphStep(side);
        Cell other = byKey.get(ComponentProfile.boxCellKey(
                cell.offset(), cell.row() + step[0], cell.col() + step[1]));
        return other != null && other.blockId() != null && isChestId(other.blockId());
    }

    /** Vanilla chest ids are {@code minecraft:chest} / {@code minecraft:trapped_chest} (not ender_chest). */
    private static boolean isChestId(String id) {
        return id.endsWith("chest") && !id.endsWith("ender_chest");
    }
}
