package com.buildgen.plan;

import com.buildgen.style.PlainsStyleProfile;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

class TmpMarkerProbeTest {
    @Test
    void dump() throws IOException {
        long seed = 184492299545572472L;
        HouseGenerator.HouseAssembly asm = HouseGenerator.assemble(new GenerationContext(
                "residential", "plains", seed, new GridPos(0, 64, 0),
                Direction.NORTH, new PlainsStyleProfile()));
        UpperFloorPlan upper = asm.upper().orElseThrow();
        int upperY = asm.flight().orElseThrow().upperY();
        int roofY = StoreyLevels.twoStorey(asm.ground().floor().floorY(), upperY,
                asm.ground().program().storeyHeight()).roofBaseY();
        RoofPlan top = RoofGenerator.generateRectangular(upper.rooms().rooms(),
                com.buildgen.csg.CsgBuilding.ofUpper(upper).solidXZ(),
                upper.stairShaftOpeningCells().union(upper.centerColumn()),
                roofY - 1, seed,
                upper.rooms().roomById("stair_room").flatMap(RoomPlan::bounds).orElse(null),
                asm.upperShell().orElseThrow().wallCells());
        StringBuilder out = new StringBuilder();
        // markers: (world, planY, 4 orientation candidates of [x, z])
        Object[][] markers = {
            {"M1 (-549,-47,807)", 78, new int[][]{{-3, -17}, {3, 9}, {13, -7}, {-13, -1}}},
            {"M2 (-549,-51,803)", 74, new int[][]{{-3, -13}, {3, 5}, {9, -7}, {-9, -1}}},
            {"M3 (-540,-51,803)", 74, new int[][]{{6, -13}, {-6, 5}, {9, 2}, {-9, -10}}}
        };
        for (Object[] marker : markers) {
            out.append(marker[0]).append('\n');
            int[][] cands = (int[][]) marker[2];
            for (int[] c : cands) {
                RoofPlan.RoofCell cell = top.cells().get(new RoofPlan.Column(c[0], c[1]));
                String desc = cell == null ? "none"
                        : cell.y() + "/" + cell.role() + "/" + cell.facing()
                                + "/" + (cell.owner() == null ? "-" : cell.owner().role());
                out.append("  ").append(c[0]).append(',').append(c[1]).append(" -> ").append(desc);
                if (cell != null) {
                    out.append(" layers=").append(top.layersAt(c[0], c[1]));
                }
                out.append('\n');
                if (cell == null) {
                    continue;
                }
                for (Direction d : Direction.Plane.HORIZONTAL) {
                    RoofPlan.RoofCell nb = top.cells().get(new RoofPlan.Column(
                            c[0] + d.getStepX(), c[1] + d.getStepZ()));
                    out.append("     ").append(d).append(' ').append(nb == null ? "none"
                            : nb.y() + "/" + nb.role() + "/" + nb.facing()).append('\n');
                }
            }
        }
        Files.createDirectories(Path.of("build", "tmp"));
        Files.writeString(Path.of("build", "tmp", "marker-probe.txt"), out.toString());
    }
}