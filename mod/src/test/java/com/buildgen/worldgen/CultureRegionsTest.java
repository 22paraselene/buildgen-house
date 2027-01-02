package com.buildgen.worldgen;

import static com.buildgen.worldgen.VillageSkeleton.Role.*;
import static org.junit.jupiter.api.Assertions.*;

import com.buildgen.geom.CellSet;
import com.buildgen.plan.StableRandom;
import com.buildgen.seed.SeedResolver;
import com.buildgen.worldgen.VillageSkeleton.Request;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class CultureRegionsTest {
    @Test
    void regionsAreStableAcrossNegativeAxesAndAcrossCallOrder() {
        var a=new CultureRegions(1);
        var b=new CultureRegions(1);
        int[] coordinates={Integer.MIN_VALUE,-4097,-2049,-2048,-2047,-1,0,1,2047,2048,Integer.MAX_VALUE};
        for (int x:coordinates) for (int z:coordinates) {
            assertEquals(a.at(x,z),b.at(x,z));
            assertEquals("plains",a.at(x,z).styleId());
        }
        assertTrue(a.at(-4097,-4097).x()<0);
        assertTrue(a.at(-4097,-4097).z()<0);
        assertNotEquals(a.at(-2048,0),new CultureRegions(2).at(-2048,0));
        assertEquals(a.at(-4097,-4097),b.at(-4097,-4097));
    }

    @Test
    void crossingSidestepsTheRectangularGridAndStylesStayPerRegion() {
        var one=new CultureRegions(1,List.of("plains","coastal","highland"));
        var reverse=new CultureRegions(1,List.of("highland","coastal","plains","plains"));
        var boundaryPositions=new HashSet<Integer>();
        var styleIds=new HashSet<String>();
        for (int z=-4096;z<=4096;z+=128) {
            var last=one.at(-4096,z);
            for (int x=-4032;x<=4096;x+=64) {
                var region=one.at(x,z);
                assertEquals(region,reverse.at(x,z));
                assertTrue(Set.of("plains","coastal","highland").contains(region.styleId()));
                styleIds.add(region.styleId());
                if (!region.equals(last)) boundaryPositions.add(x);
                last=region;
            }
        }
        assertTrue(boundaryPositions.size()>8,"Transitions should not all align to nominal cell boundaries");
        assertTrue(styleIds.size()>1,"The supplied style catalog must be used");
        assertThrows(IllegalArgumentException.class,()->new CultureRegions(1,List.of()));
    }

    @Test
    void nearestCenterMatchesWiderSearchAtAndAcrossCellSeams() {
        double[] lines={-4096.125,-4096,-4095.875,-2048.125,-2048,-2047.875,-.125,0,.125,2047.875,2048,2048.125};
        for (long seed:new long[]{1,2,-71}) {
            var regions=new CultureRegions(seed);
            long centerSeed=SeedResolver.derive(seed,"village/culture/centers");
            for (double x:lines) for (double z:lines) {
                int cellX=(int)Math.floor(x/CultureRegions.SCALE), cellZ=(int)Math.floor(z/CultureRegions.SCALE);
                double best=Double.POSITIVE_INFINITY;
                int expectedX=0,expectedZ=0;
                for (int cx=cellX-4;cx<=cellX+4;cx++) for (int cz=cellZ-4;cz<=cellZ+4;cz++) {
                    var jitter=new StableRandom(centerSeed^CellSet.columnKey(cx,cz));
                    double dx=(cx+jitter.nextDouble())*CultureRegions.SCALE-x;
                    double dz=(cz+jitter.nextDouble())*CultureRegions.SCALE-z;
                    double distance=dx*dx+dz*dz;
                    if (distance<best) { best=distance; expectedX=cx; expectedZ=cz; }
                }
                var region=regions.nearestCenter(x,z);
                assertEquals(expectedX,region.x());
                assertEquals(expectedZ,region.z());
            }
        }
    }


}
