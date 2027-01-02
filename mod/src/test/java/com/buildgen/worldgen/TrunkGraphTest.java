package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.Test;

class TrunkGraphTest {
    private static final long SEED=-7688013242988814499L;

    @Test
    void nearIsDeterministicNormalizedSortedDedupedAndInsideWindow(){
        int x=-1600,z=-1500,radius=700;
        var edges=TrunkGraph.near(SEED,x,z,radius);
        assertFalse(edges.isEmpty());
        assertEquals(edges,TrunkGraph.near(SEED,x,z,radius));
        var unique=new HashSet<TrunkGraph.Edge>();
        for(var edge:edges){
            assertTrue(edge.a().compareTo(edge.b())<0);
            assertEquals(edge,new TrunkGraph.Edge(edge.b(),edge.a()));
            assertTrue(unique.add(edge));
            long minX=Math.min(edge.a().x(),edge.b().x()),maxX=Math.max(edge.a().x(),edge.b().x());
            long minZ=Math.min(edge.a().z(),edge.b().z()),maxZ=Math.max(edge.a().z(),edge.b().z());
            assertTrue(maxX>=(long)x-radius&&minX<=(long)x+radius);
            assertTrue(maxZ>=(long)z-radius&&minZ<=(long)z+radius);
        }
        for(int i=1;i<edges.size();i++)assertTrue(edges.get(i-1).compareTo(edges.get(i))<0);
    }

    @Test
    void overlappingNegativeWindowsShareTheSameEdges(){
        var first=TrunkGraph.near(SEED,-2000,-1800,1200);
        var second=TrunkGraph.near(SEED,-1600,-1400,900);
        assertFalse(first.isEmpty());
        assertFalse(second.isEmpty());
        var shared=first.stream().filter(second::contains).toList();
        assertFalse(shared.isEmpty());
        for(var edge:shared)assertTrue(second.contains(new TrunkGraph.Edge(edge.b(),edge.a())));

        var inside=first.stream().filter(edge->
                edge.a().x()<0&&edge.b().x()<0&&edge.a().z()<0&&edge.b().z()<0).findFirst();
        assertTrue(inside.isPresent());
        var edge=inside.get();
        int midX=(edge.a().x()+edge.b().x())/2,midZ=(edge.a().z()+edge.b().z())/2;
        assertTrue(TrunkGraph.near(SEED,midX,midZ,0).contains(edge));
    }

    @Test
    void differentSeedsChangeTheSkeleton(){
        var base=TrunkGraph.near(SEED,-1600,-1500,700);
        for(long seed:new long[]{17L,-99173L}){
            var other=TrunkGraph.near(seed,-1600,-1500,700);
            assertFalse(other.isEmpty());
            assertNotEquals(base,other);
            assertEquals(other,TrunkGraph.near(seed,-1600,-1500,700));
        }
    }
}