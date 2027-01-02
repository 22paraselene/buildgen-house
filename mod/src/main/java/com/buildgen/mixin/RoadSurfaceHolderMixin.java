package com.buildgen.mixin;

import com.buildgen.worldgen.RoadSurfaceSlice;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.chunk.ProtoChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(ProtoChunk.class)
abstract class RoadSurfaceHolderMixin implements RoadSurfaceSlice.Holder {
    @Unique private volatile RoadSurfaceSlice buildgen$surface;
    public RoadSurfaceSlice buildgen$roadSurface(){return buildgen$surface;}
    public void buildgen$setRoadSurface(RoadSurfaceSlice slice){buildgen$surface=slice;}
    @Unique private volatile int[] buildgen$roadY;
    public void buildgen$protectRoad(BlockPos pos){
        var rows=buildgen$roadY;
        if(rows==null){rows=new int[256];java.util.Arrays.fill(rows,Integer.MIN_VALUE);}
        rows[(pos.getZ()&15)*16+(pos.getX()&15)]=pos.getY();
        buildgen$roadY=rows;
    }
    public boolean buildgen$roadHeadroom(BlockPos pos){
        var rows=buildgen$roadY;if(rows==null)return false;
        int y=rows[(pos.getZ()&15)*16+(pos.getX()&15)];
        return y!=Integer.MIN_VALUE && pos.getY()>y && pos.getY()<=y+2;
    }
}
