package com.buildgen.plan;

import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import java.util.Objects;

/**
 * Geometry of the open-front shack annex. The wall baseline is one row outside
 * the outermost building band; the interior extends farther outward along
 * {@code inward}. Columns follow the preferred template tangent
 * ({@code inward.getCounterClockWise()}), so furniture templates never render in
 * the mirrored frame.
 *
 * <p>{@code depth} indexes the wall-adjacent interior row at 0 and increases
 * toward the open front. {@code col} indexes the preferred tangent. Negative
 * depth ({@code -1}) is the original-wall baseline; {@code depth == depth()} is
 * the front eave row. Columns {@code -1} and {@code width()} are the lateral
 * roof overhangs.</p>
 */
record ShackPlan(
        Side side,
        net.minecraft.core.Direction inward,
        net.minecraft.core.Direction tangent,
        int anchorX,
        int anchorZ,
        int width,
        int depth,
        int floorY) {

    ShackPlan {
        Objects.requireNonNull(side, "side");
        Objects.requireNonNull(inward, "inward");
        Objects.requireNonNull(tangent, "tangent");
        if (width < 1 || depth < 1) {
            throw new IllegalArgumentException("shack width/depth must be positive");
        }
        if (inward.getAxis() == tangent.getAxis()) {
            throw new IllegalArgumentException("shack tangent must be perpendicular to inward");
        }
        if (tangent != inward.getCounterClockWise()) {
            throw new IllegalArgumentException("shack columns use the preferred tangent only");
        }
    }

    int x(int depth, int col) {
        return anchorX + inward.getStepX() * depth + tangent.getStepX() * col;
    }

    int z(int depth, int col) {
        return anchorZ + inward.getStepZ() * depth + tangent.getStepZ() * col;
    }

    /** Inclusive interior rectangle in plan coordinates (baseline row excluded). */
    RectInt interior() {
        int x0 = Integer.MAX_VALUE;
        int x1 = Integer.MIN_VALUE;
        int z0 = Integer.MAX_VALUE;
        int z1 = Integer.MIN_VALUE;
        for (int d = 0; d < depth; d++) {
            for (int c = 0; c < width; c++) {
                int x = x(d, c);
                int z = z(d, c);
                x0 = Math.min(x0, x);
                x1 = Math.max(x1, x);
                z0 = Math.min(z0, z);
                z1 = Math.max(z1, z);
            }
        }
        return new RectInt(x0, x1 + 1, z0, z1 + 1);
    }

    /** One-based column of the front-row support posts; the outer pair frame the opening. */
    int postCol(int index) {
        return index == 0 ? 0 : width - 1;
    }
}