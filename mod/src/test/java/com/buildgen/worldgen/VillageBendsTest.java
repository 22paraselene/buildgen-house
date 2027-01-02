package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;

import com.buildgen.geom.RectInt;
import com.buildgen.plan.GridPos;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class VillageBendsTest {
    @Test void freeBendCutsTheCornerWithoutMovingItsEnds() {
        var grid=flat();
        var input=star(VillageSkeleton.Role.JUNCTION, point(-15,0),point(0,15));
        var actual=VillageBends.smooth(input,grid);
        assertNotEquals(input.nodes().getFirst().point(),actual.nodes().getFirst().point());
        assertEquals(input.nodes().subList(1,3),actual.nodes().subList(1,3));
        assertEquals(input.plots(),actual.plots());
        assertTrue(actual.streets().stream().mapToDouble(VillageSkeleton.Edge::length).sum()
                <input.streets().stream().mapToDouble(VillageSkeleton.Edge::length).sum());
        assertTrue(RoadNetwork.compile(actual,RoadRaster.STANDARD,(x,z)->64).issues().isEmpty());
        assertSame(input,VillageBends.smooth(input,grid,c->false));
    }

    @Test void skewOppositesAreAlignedAtTheSamePublicCrossing() {
        var input=star(VillageSkeleton.Role.CENTER,point(15,0),point(-15,5),point(0,15),point(4,-15));
        var actual=VillageBends.smooth(input,flat());
        assertEquals(input.nodes(),actual.nodes());
        assertNotEquals(input.streets(),actual.streets());
        for(int i=0;i<4;i+=2) {
            var a=actual.streets().get(i).path().get(1);
            var b=actual.streets().get(i+1).path().get(1);
            assertEquals(0,a.x()+b.x());assertEquals(0,a.z()+b.z());
        }
        assertTrue(RoadNetwork.compile(actual,RoadRaster.STANDARD,(x,z)->64).issues().isEmpty());
        var already=star(VillageSkeleton.Role.CENTER,point(15,0),point(-15,0),point(0,15),point(0,-15));
        assertSame(already,VillageBends.smooth(already,flat()));
    }

    private static VillageSkeleton.Plan star(VillageSkeleton.Role role,GridPos... ends) {
        var at=point(0,0);
        var nodes=new ArrayList<VillageSkeleton.Node>();var edges=new ArrayList<VillageSkeleton.Edge>();
        nodes.add(new VillageSkeleton.Node("hub",role,at));
        for(int i=0;i<ends.length;i++) {
            var p=ends[i];var length=Math.hypot(p.x(),p.z());
            nodes.add(new VillageSkeleton.Node("end"+i,VillageSkeleton.Role.JUNCTION,p));
            edges.add(new VillageSkeleton.Edge(0,i+1,List.of(at,p),length,length));
        }
        return new VillageSkeleton.Plan(nodes,edges,List.of(),List.of(),0,0);
    }

    private static GridPos point(int x,int z){return new GridPos(x,64,z);}

    private static PredictionGrid flat(){
        return PredictionGrid.sample(new RectInt(-32,33,-32,33),25,(x,z)->
                new TerrainSurvey.Sample(x,z,64,64,Optional.empty(),TerrainSurvey.Source.NOISE_COLUMN,true)).orElseThrow();
    }
}
