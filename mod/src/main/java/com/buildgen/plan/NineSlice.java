package com.buildgen.plan;

import com.buildgen.config.RoomStructureProfile.Tile;
import com.buildgen.geom.Side;
import net.minecraft.core.Direction;

/** Tile sampling and tile-to-plan transforms for symmetric nine-slice templates. */
final class NineSlice {
    enum Band { NEAR, MIDDLE, FAR }

    enum Transform {
        IDENTITY(false, 1, 1),
        MIRROR_X(false, -1, 1),
        MIRROR_Z(false, 1, -1),
        MIRROR_BOTH(false, -1, -1),
        SWAP_AXES(true, 1, 1),
        SWAP_AXES_MIRROR_X(true, -1, 1);

        private final boolean swapAxes;
        private final int xSign;
        private final int zSign;

        Transform(boolean swapAxes, int xSign, int zSign) {
            this.swapAxes = swapAxes;
            this.xSign = xSign;
            this.zSign = zSign;
        }

        static Transform corner(boolean west, boolean north) {
            if (west) {
                return north ? IDENTITY : MIRROR_Z;
            }
            return north ? MIRROR_X : MIRROR_BOTH;
        }

        static Transform edge(Side side) {
            return switch (side) {
                case NORTH -> IDENTITY;
                case SOUTH -> MIRROR_Z;
                case WEST -> SWAP_AXES;
                case EAST -> SWAP_AXES_MIRROR_X;
            };
        }

        Direction apply(Direction facing) {
            if (facing.getAxis() == Direction.Axis.Y) {
                return facing;
            }
            int dx = (swapAxes ? facing.getStepZ() : facing.getStepX()) * xSign;
            int dz = (swapAxes ? facing.getStepX() : facing.getStepZ()) * zSign;
            if (dx > 0) {
                return Direction.EAST;
            }
            if (dx < 0) {
                return Direction.WEST;
            }
            return dz > 0 ? Direction.SOUTH : Direction.NORTH;
        }
    }

    private NineSlice() {
    }

    static int cornerSpan(int sourceSize, int targetSize) {
        return Math.max(1, Math.min(sourceSize, targetSize / 2));
    }

    /** Uses the nearer edge for overlaps, with ties going to the near side. */
    static Band band(int nearDepth, int farDepth, int cornerSpan) {
        if (nearDepth <= farDepth) {
            return nearDepth < cornerSpan ? Band.NEAR : Band.MIDDLE;
        }
        return farDepth < cornerSpan ? Band.FAR : Band.MIDDLE;
    }

    static char sampleEdge(Tile tile, int depth, int depthSpan, int along, int alongSpan) {
        return tileChar(tile, scaleIndex(depth, depthSpan, tile.height()),
                alongCol(along, alongSpan, tile.width()));
    }

    static char tileChar(Tile tile, int row, int col) {
        int r = Math.max(0, Math.min(tile.height() - 1, row));
        int c = Math.max(0, Math.min(tile.width() - 1, col));
        return tile.grid().get(r).charAt(c);
    }

    static int alongCol(int delta, int targetSize, int sourceSize) {
        if (targetSize <= 0) {
            return 0;
        }
        return scaleIndex(Math.max(0, Math.min(targetSize - 1, delta)),
                targetSize, sourceSize);
    }

    static int scaleIndex(int target, int targetSize, int sourceSize) {
        if (sourceSize <= 1) {
            return 0;
        }
        if (targetSize == sourceSize) {
            return target;
        }
        if (targetSize > sourceSize) {
            // Odd tiles share their end cell with the next repeat. Even tiles
            // repeat in full. Mirror the first half across the target centre.
            int period = sourceSize % 2 == 0 ? sourceSize : sourceSize - 1;
            int mirrored = Math.min(target, targetSize - 1 - target);
            return mirrored % period;
        }
        int half = sourceSize / 2;
        int outer = (targetSize - 1) / 2;
        if (target < outer) {
            return target;
        }
        if (target >= targetSize - outer) {
            return sourceSize - (targetSize - target);
        }
        return half;
    }
}
