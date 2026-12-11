package com.buildgen.plan;

import com.buildgen.csg.CsgBuilding;
import com.buildgen.geom.CellSet;
import com.buildgen.style.PlainsStyleProfile;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

class TmpCoverageProbeTest {
    @Test
    void dump() throws IOException {
        GenerationContext context = new GenerationContext(
                "residential", "plains", 0L, new GridPos(0, 64, 0),
                Direction.NORTH, new PlainsStyleProfile());
        HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(context);
        StringBuilder out = new StringBuilder();
        out.append("upper=").append(assembly.upper().isPresent()).append('\n');
        int floorY = assembly.ground().floor().floorY();
        int roofY;
        CellSet outline;
        CellSet holes;
        if (assembly.upper().isPresent()) {
            UpperFloorPlan upper = assembly.upper().get();
            roofY = assembly.flight().orElseThrow().upperY()
                    + assembly.ground().program().storeyHeight();
            outline = CsgBuilding.ofUpper(upper).solidXZ();
            holes = upper.stairShaftOpeningCells().union(upper.centerColumn());
            out.append("branch=upper\n");
        } else {
            roofY = floorY + assembly.ground().program().storeyHeight();
            outline = CsgBuilding.of(assembly.ground().floor()).solidXZ();
            holes = CellSet.of();
            out.append("branch=ground\n");
        }
        RoofPlan roof = HouseBlockPlanner.topRoofPlanRectangular(outline, roofY, holes, 0L);
        CellSet missing = outline.difference(roof.footprint());
        out.append("outline=").append(outline.size())
                .append(" footprint=").append(roof.footprint().size())
                .append(" missing=").append(missing.size()).append('\n');
        int n = 0;
        for (CellSet.Cell c : missing) {
            if (n++ < 10) {
                out.append(" miss ").append(c.x()).append(',').append(c.z()).append('\n');
            }
        }
        Files.createDirectories(Path.of("build", "tmp"));
        Files.writeString(Path.of("build", "tmp", "coverage-probe.txt"), out.toString());
    }
}