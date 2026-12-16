package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;

/**
 * Support for the part of the 2F volume that hangs outside the 1F structure.
 *
 * <p>The candidates are the convex outer corners of the 2F solid projection
 * ({@code upperSolid − groundStructural}). A corner further than three cells
 * from the 1F structure gets a post from the ground to the floor row; two
 * inverted stairs lean against that post on the corner's two boundary edges.
 * Stair facing is fixed by which boundary edge the stair sits on, never by the
 * surrounding voxels, so orientation cannot drift with the projection shape.</p>
 */
final class OverhangSupport {
    /**
     * A corner is supported without a post when it sits within two cells of the
     * 1F structure. Three-cell projections are the shortest that need a column,
     * so the reach stays below three.
     */
    static final int SUPPORT_REACH = 2;

    /**
     * One support placement frame. The corner cell is grid anchor (row 1,
     * centered column); {@code inward} and {@code tangent} point from the
     * outside corner into the 2F overhang.
     */
    record Anchor(CellSet.Cell cell, Direction inward, Direction tangent) {
    }

    record Plan(
            CellSet posts,
            Map<CellSet.Cell, Direction> braces,
            List<Anchor> anchors,
            CellSet overhang) {
        static Plan empty() {
            return new Plan(CellSet.builder().build(), Map.of(), List.of(),
                    CellSet.builder().build());
        }
    }

    private OverhangSupport() {
    }

    static Plan plan(CellSet groundStructural, CellSet upperSolid) {
        return plan(groundStructural, upperSolid, SUPPORT_REACH, true);
    }

    static Plan plan(CellSet groundStructural, CellSet upperSolid, int reach, boolean withBraces) {
        CellSet supported = groundStructural;
        for (int i = 0; i < reach; i++) {
            supported = supported.union(ShellBuilder.dilate(supported));
        }
        CellSet overhang = upperSolid.difference(groundStructural);
        if (overhang.isEmpty()) {
            return Plan.empty();
        }
        CellSet.Builder posts = CellSet.builder();
        Map<CellSet.Cell, Direction> braces = new LinkedHashMap<>();
        List<Anchor> anchors = new ArrayList<>();
        for (CellSet.Cell cell : overhang) {
            if (supported.contains(cell.x(), cell.z())) {
                continue;
            }
            Direction[] outside = outsideEdges(overhang, cell);
            if (outside == null) {
                continue;
            }
            posts.add(unit(cell));
            anchors.add(new Anchor(cell, outside[0].getOpposite(),
                    outside[1].getOpposite()));
            if (withBraces) {
                for (Direction edge : outside) {
                    addBracket(braces, overhang, cell, outside, edge);
                }
            }
        }
        return new Plan(posts.build(), Map.copyOf(braces), List.copyOf(anchors),
                overhang);
    }

    /**
     * The two perpendicular directions in which the projection leaves the
     * corner, or {@code null} when the cell is not a convex outer corner.
     */
    private static Direction[] outsideEdges(CellSet overhang, CellSet.Cell cell) {
        Direction first = null;
        Direction second = null;
        for (Direction side : Direction.Plane.HORIZONTAL) {
            if (overhang.contains(cell.x() + side.getStepX(),
                    cell.z() + side.getStepZ())) {
                continue;
            }
            if (first == null) {
                first = side;
            } else if (second == null) {
                second = side;
            } else {
                return null;
            }
        }
        if (first == null || second == null || first.getAxis() == second.getAxis()) {
            return null;
        }
        return new Direction[] {first, second};
    }

    private static void addBracket(Map<CellSet.Cell, Direction> braces,
            CellSet overhang, CellSet.Cell corner, Direction[] outside, Direction edge) {
        // The bracket on this edge sits one cell inside the corner along the
        // OTHER outside axis, and opens across this edge.
        Direction other = outside[0] == edge ? outside[1] : outside[0];
        CellSet.Cell cell = new CellSet.Cell(
                corner.x() - other.getStepX(), corner.z() - other.getStepZ());
        if (!overhang.contains(cell.x(), cell.z())) {
            return;
        }
        // The post stands one cell away along {@code other}; the stair's back
        // must touch the post, so its step faces away from the post.
        braces.putIfAbsent(cell, other);
    }

    private static RectInt unit(CellSet.Cell cell) {
        return new RectInt(cell.x(), cell.x() + 1, cell.z(), cell.z() + 1);
    }
}
