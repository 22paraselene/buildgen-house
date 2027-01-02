package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

class VillageConstructionTest {
    @Test void midPlotResumeKeepsOrderAndConflicts() {
        var p=new VillageConstruction.Progress();
        var anchor=new ChunkPos(-17,3);
        p.identity="village-a";
        p.next(false);p.next(true);p.offset=131;
        var tag=p.save(anchor);
        var restored=new VillageConstruction.Progress(tag);
        assertEquals(anchor.toLong(),tag.getLong("anchor"));
        assertEquals(2,restored.plot);
        assertEquals(131,restored.offset);
        assertEquals(p.protectedPlots,restored.protectedPlots);
        assertEquals(p.identity,restored.identity);
        restored.next(false);
        assertEquals(0,restored.offset);
        assertEquals(3,restored.plot);
    }
    @Test void projectionIsLocalAndLeavesUndergroundAndOutsideUntouched() {
        var chunk=new ChunkPos(-2,1);
        var mask=new ProjectionGuard();
        mask.include(chunk,-32,20,63,79);
        var restored=ProjectionGuard.CODEC.parse(com.mojang.serialization.JsonOps.INSTANCE,
                ProjectionGuard.CODEC.encodeStart(com.mojang.serialization.JsonOps.INSTANCE,mask).getOrThrow()).getOrThrow();
        assertTrue(restored.contains(new net.minecraft.core.BlockPos(-32,64,20)));
        assertTrue(restored.contains(new net.minecraft.core.BlockPos(-31,79,21)));
        assertFalse(restored.contains(new net.minecraft.core.BlockPos(-32,62,20)));
        assertFalse(restored.contains(new net.minecraft.core.BlockPos(-32,80,20)));
        assertFalse(restored.contains(new net.minecraft.core.BlockPos(-17,64,20)));
        assertFalse(restored.contains(new net.minecraft.core.BlockPos(-30,64,20)));
    }
    @Test void invalidProgressCannotSilentlyRestart() {
        var p=new VillageConstruction.Progress();
        var tag=p.save(new ChunkPos(0,0));
        tag.putInt("offset",1);
        assertThrows(IllegalArgumentException.class,()->new VillageConstruction.Progress(tag));
        tag.putString("identity","abc");
        tag.putInt("plot",-1);
        assertThrows(IllegalArgumentException.class,()->new VillageConstruction.Progress(tag));
        tag.putInt("plot",1);tag.putIntArray("protected",new int[]{1});
        assertThrows(IllegalArgumentException.class,()->new VillageConstruction.Progress(tag));
        tag.remove("offset");
        assertThrows(IllegalArgumentException.class,()->new VillageConstruction.Progress(tag));
    }
}
