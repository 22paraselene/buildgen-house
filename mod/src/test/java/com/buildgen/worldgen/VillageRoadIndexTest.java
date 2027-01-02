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

    @Test void relativeGraphIsStableAndSuppressesOnlyLongerLocalEdges() {
        var a=endpoint(0,0);var b=endpoint(20,0);var c=endpoint(60,0);var far=endpoint(200,200);
        var expected=List.of(new VillageRoadIndex.Edge(a,b),new VillageRoadIndex.Edge(b,c));
        assertEquals(expected,VillageRoadIndex.edges(List.of(far,c,b,a,b)));
        assertEquals(expected,VillageRoadIndex.edges(List.of(a,b,c,far)));
        var boundary=endpoint(96,0);var over=endpoint(96,1);
        assertEquals(List.of(new VillageRoadIndex.Edge(a,boundary)),VillageRoadIndex.edges(List.of(boundary,a)));
        assertTrue(VillageRoadIndex.edges(List.of(a,over)).isEmpty());
    }

    private static RuntimeRoads.Endpoint endpoint(int x,int z) {
        return new RuntimeRoads.Endpoint(new ChunkPos(x,z),"test:village",null,null);
    }
}
