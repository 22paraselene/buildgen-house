package com.buildgen.worldgen;

import com.buildgen.geom.RectInt;
import com.buildgen.plan.GridPos;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HighlandRouteTest {
    @Test void enablesOnlyLongSteepClimbs() {
        var low=new GridPos(0,64,0);
        assertFalse(HighlandRoute.steep(low,new GridPos(20,84,0)));
        assertFalse(HighlandRoute.steep(low,new GridPos(48,72,0)));
        assertTrue(HighlandRoute.steep(low,new GridPos(48,80,0)));
        assertTrue(HighlandRoute.steep(new GridPos(48,80,0),low));
    }

    @Test void exhaustedAllowanceOrNoHighlandLeavesTheAcceptedPlanUntouched() {
        var grid=grid();
        var high=plan(true);
        assertSame(high,HighlandRoute.improve(high,grid,(x,z)->{throw new AssertionError("No remaining columns");},0));
        var ordinary=plan(false);
        assertSame(ordinary,HighlandRoute.improve(ordinary,grid,(x,z)->{throw new AssertionError("Ordinary street should not sample");}));
    }

    @Test void additionalColumnsAreUniqueAtChunkCentersAndRespectSharedAllowance() {
        var ground=grid();
        var known=new HashSet<String>();
        ground.columns().values().forEach(c->known.add(c.x()+","+c.z()));
        int before=known.size();
        var source=plan(true);
        var result=HighlandRoute.improve(source,ground,(x,z)->{
            assertEquals(8,Math.floorMod(x,16));assertEquals(8,Math.floorMod(z,16));
            assertTrue(known.add(x+","+z));
            return sample(x,z,70,64);
        },2);
        assertEquals(2,known.size()-before);
        assertEquals(source.nodes(),result.nodes());
        assertEquals(source.plots(),result.plots());
    }

    private static PredictionGrid grid() {
        return PredictionGrid.sample(new RectInt(-72,169,-72,121),PlainsPlanner.MAX_COLUMNS,
                (x,z)->sample(x,z,64,64)).orElseThrow();
    }

    private static TerrainSurvey.Sample sample(int x,int z,int surface,int bed) {
        return new TerrainSurvey.Sample(x,z,surface,bed,Optional.empty(),TerrainSurvey.Source.NOISE_COLUMN,true);
    }

    private static VillageSkeleton.Plan plan(boolean high) {
        var a=new GridPos(24,64,24);var b=new GridPos(72,80,24);
        var nodes=List.of(new VillageSkeleton.Node("a",VillageSkeleton.Role.JUNCTION,a),
                new VillageSkeleton.Node("b",VillageSkeleton.Role.JUNCTION,b));
        var plot=new VillageSkeleton.Plot(new VillageSkeleton.Request("test",VillageSkeleton.Role.LANDMARK,false,high,-1),
                null,new RectInt(74,81,29,37),new GridPos(76,80,29),b);
        return new VillageSkeleton.Plan(nodes,List.of(new VillageSkeleton.Edge(0,1,List.of(a,b),48,48)),List.of(plot),List.of(),0,0);
    }
}
