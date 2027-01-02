package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

class VillageRoadIndexTest {
    @Test void scanRankingIsBoundedDistinctAndNearestFirst() {
        var center=new ChunkPos(-100,300);
        var hints=new ArrayList<ChunkPos>();
        for(int i=40;i>=0;i--)hints.add(new ChunkPos(center.x+i,center.z));
        hints.add(center);
        hints.add(new ChunkPos(center.x,center.z+97));
        var ranked=VillageRoadIndex.rank(center,hints);
        assertEquals(25,ranked.size());
        for(int i=0;i<25;i++)assertEquals(new ChunkPos(center.x+i,center.z),ranked.get(i));
        assertEquals(List.of(center),VillageRoadIndex.rank(center,List.of(center,new ChunkPos(center.x,center.z-97))));
    }

    @Test void trunkEdgesAreIndependentOfVillageDiscoveryOrder() {
        var expected=TrunkGraph.near(37,-512,768,1536);
        assertFalse(expected.isEmpty());
        var points=List.of(new ChunkPos(1,-20),new ChunkPos(45,1),new ChunkPos(0,0));
        var origin=new ChunkPos(0,0);
        assertEquals(VillageRoadIndex.rank(origin,points),VillageRoadIndex.rank(origin,points.reversed()));
        assertEquals(expected,TrunkGraph.near(37,-512,768,1536));
        for(var edge:expected)assertEquals(edge,new TrunkGraph.Edge(edge.b(),edge.a()));
    }
}
