package com.buildgen.worldgen;

import java.util.concurrent.TimeUnit;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RoadGateTest {
    @Test void overlapSharesOneDependencyAndDistantChunksPass(){
        var a=new ChunkPos(-107,101);var b=new ChunkPos(-90,78);var gate=new RoadGate(a,b);
        assertNull(gate.dependency(new ChunkPos(100,100),8));
        var wait=gate.dependency(a,0);assertNotNull(wait);assertFalse(wait.isDone());
        assertSame(wait,gate.dependency(b,2));gate.release();assertTrue(wait.isDone());
        assertNull(gate.dependency(a,0));
    }
    @Test void locatedVillageAndResolvedNeighborShareTheSameDeadline(){
        var a=new ChunkPos(-90,78);var b=new ChunkPos(-10,78);
        var gate=new RoadGate(a,a);var pending=gate.dependency(a,0);
        assertNotNull(pending);assertNull(gate.dependency(b,0));
        gate.include(b);assertSame(pending,gate.dependency(b,0));
        gate.release();gate.include(b);assertTrue(gate.finished());assertNull(gate.dependency(b,0));
    }
    @Test void timeoutResumesNormallyEvenIfPlannerHasNotFinished() throws Exception {
        var p=new ChunkPos(0,0);var gate=new RoadGate(p,new ChunkPos(5,6),25);
        var wait=gate.dependency(p,1);assertNull(wait.get(2,TimeUnit.SECONDS));
        assertNull(gate.dependency(p,1));gate.release();
    }
}
