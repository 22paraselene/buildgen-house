package com.buildgen.worldgen;

import com.mojang.serialization.Codec;
import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.tags.BlockTags;

/** One local interval per column, including the one-block eave margin used by TrialPiece. */
final class ProjectionGuard {
    static final Codec<ProjectionGuard> CODEC=Codec.INT_STREAM.xmap(stream->new ProjectionGuard(stream.toArray()),
            mask->Arrays.stream(mask.rows));
    private final int[] rows;
    ProjectionGuard(){
        rows=new int[512];Arrays.fill(rows,0,256,Integer.MAX_VALUE);Arrays.fill(rows,256,512,Integer.MIN_VALUE);
    }
    private ProjectionGuard(int[] rows){
        if(rows.length!=512)throw new IllegalArgumentException("Invalid plot mask");
        this.rows=rows;
    }
    void include(ChunkPos cp,int x,int z,int bottom,int top){
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
            int bx=x+dx,bz=z+dz;
            if((bx>>4)!=cp.x||(bz>>4)!=cp.z)continue;
            int i=(bz&15)*16+(bx&15);
            rows[i]=Math.min(rows[i],bottom);rows[i+256]=Math.max(rows[i+256],top);
        }
    }
    void merge(ProjectionGuard other){
        if(other==null)return;
        for(int i=0;i<256;i++){
            if(other.rows[i]<=other.rows[i+256]){
                rows[i]=Math.min(rows[i],other.rows[i]);
                rows[i+256]=Math.max(rows[i+256],other.rows[i+256]);
            }
        }
    }
    ProjectionGuard copy(){return new ProjectionGuard(rows.clone());}
    static ProjectionGuard fromIntents(ChunkPos cp,java.util.List<com.buildgen.plan.WorldIntent> intents){
        var mask=new ProjectionGuard();
        int minX=cp.getMinBlockX()-1,maxX=cp.getMaxBlockX()+1,minZ=cp.getMinBlockZ()-1,maxZ=cp.getMaxBlockZ()+1;
        for(var w:intents){
            var p=w.pos();
            if(p.x()<minX||p.x()>maxX||p.z()<minZ||p.z()>maxZ)continue;
            mask.include(cp,p.x(),p.z(),p.y()-1,p.y()+1);
        }
        for(int i=0;i<256;i++)if(mask.rows[i]<=mask.rows[i+256])return mask;
        return null;
    }
    static ProjectionGuard slice(ChunkPos cp,VillageSkeleton.Plan plan){
        var mask=new ProjectionGuard();
        for(var plot:plan.plots()){
            if(RoadRaster.publicPlot(plot.request().role()))continue;
            var site=plot.site();
            if(!plot.bounds().expand(1).intersects(new com.buildgen.geom.RectInt(cp.getMinBlockX(),cp.getMaxBlockX()+1,cp.getMinBlockZ(),cp.getMaxBlockZ()+1)))continue;
            var box=TrialPiece.envelope(plot);
            for(var cells:java.util.List.of(site.projection(),site.foundation(),site.landing(),site.approach(),site.opening()))
                for(var c:cells)mask.include(cp,c.x(),c.z(),box.minY(),box.maxY());
        }
        for(int i=0;i<256;i++)if(mask.rows[i]<=mask.rows[i+256])return mask;
        return null;
    }
    boolean contains(BlockPos p){
        int i=(p.getZ()&15)*16+(p.getX()&15);
        return p.getY()>=rows[i]&&p.getY()<=rows[i+256];
    }
    static boolean vegetation(BlockState state){
        return state.is(BlockTags.LOGS)||state.is(BlockTags.LEAVES)||state.is(BlockTags.FLOWERS)
                ||state.is(BlockTags.SAPLINGS)||state.is(Blocks.BEE_NEST)||state.is(Blocks.VINE)
                ||state.is(Blocks.SHORT_GRASS)||state.is(Blocks.TALL_GRASS)||state.is(Blocks.FERN)
                ||state.is(Blocks.LARGE_FERN)||state.is(Blocks.BAMBOO)||state.is(Blocks.SUGAR_CANE)
                ||state.is(Blocks.CACTUS)||state.is(Blocks.MANGROVE_ROOTS)||state.is(Blocks.MUDDY_MANGROVE_ROOTS)
                ||state.is(Blocks.BROWN_MUSHROOM)||state.is(Blocks.RED_MUSHROOM)||state.is(Blocks.MUSHROOM_STEM)
                ||state.is(Blocks.BROWN_MUSHROOM_BLOCK)||state.is(Blocks.RED_MUSHROOM_BLOCK);
    }
}
