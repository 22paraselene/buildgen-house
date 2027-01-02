package com.buildgen.worldgen;

import com.buildgen.geom.CellSet.Cell;
import com.buildgen.world.HousePlacer;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;

/** Only attached to an explicitly selected proto chunk, before the first NoiseChunk is created. */
public final class RoadSurfaceSlice {
    public interface Holder {
        RoadSurfaceSlice buildgen$roadSurface();
        void buildgen$setRoadSurface(RoadSurfaceSlice slice);
        void buildgen$protectRoad(BlockPos pos);
        boolean buildgen$roadHeadroom(BlockPos pos);
    }
    private final ChunkPos chunk;
    private final TerrainGrade grade;
    private final BlockState[] states=new BlockState[256];
    private final int[] ys=new int[256];
    private final java.util.BitSet deck=new java.util.BitSet(256);

    private RoadSurfaceSlice(ChunkPos chunk,TerrainGrade grade){
        this.chunk=chunk;
        this.grade=java.util.Objects.requireNonNull(grade);
    }

    /** Reuse the final, conflict-checked paving state. The public square and building entrances own their own surfaces. */
    static RoadSurfaceSlice village(ChunkPos chunk,TerrainGrade grade,VillageWorks works){
        if(grade==null) return null;
        var roads=works.farmSite().roads().tiles();
        RoadSurfaceSlice slice=null;
        for(var write:works.blocks().slice(chunk)){
            if(write.onlyIfReplaceable() || write.state().isAir()) continue;
            var pos=write.pos();
            var cell=new Cell(pos.getX(),pos.getZ());
            var tile=roads.get(cell);
            if(tile==null || pos.getY()!=tile.blockY() || works.spaces().paving().containsKey(cell)) continue;
            if(works.plan().plots().stream().anyMatch(plot -> {
                var site=plot.site();
                return site!=null && (site.projection().contains(cell.x(),cell.z())
                        || site.foundation().contains(cell.x(),cell.z()) || site.landing().contains(cell.x(),cell.z()));
            })) continue;
            if(slice==null) slice=new RoadSurfaceSlice(chunk,grade);
            int i=index(cell.x(),cell.z());
            slice.states[i]=write.state();slice.ys[i]=pos.getY();
        }
        return slice;
    }

    public RoadSurfaceSlice(ChunkPos chunk,TerrainGrade grade,Map<Cell,RoadProfile.Tile> local,
                            Set<Cell> bridge,RoadProfile.Materials materials) {
        this(chunk,grade);
        for(var c:bridge) if((c.x()>>4)==chunk.x && (c.z()>>4)==chunk.z) deck.set(index(c.x(),c.z()));
        local.forEach((cell,tile)->{
            if((cell.x()>>4)!=chunk.x || (cell.z()>>4)!=chunk.z) throw new IllegalArgumentException("Wrong road chunk");
            if(bridge.contains(cell)) {
                grade.bridge(cell.x(),cell.z(),tile.blockY());
                return;
            }
            int i=index(cell.x(),cell.z());
            ys[i]=tile.blockY();
            states[i]=HousePlacer.toBlockState(tile.spec(materials));
        });
    }
    public TerrainGrade grade(){return grade;}
    public void protect(ProtoChunk proto){
        if(!(proto instanceof Holder holder) || proto.isUpgrading() || !proto.getPos().equals(chunk))return;
        for(int i=0;i<states.length;i++)if(states[i]!=null){
            var pos=new BlockPos(chunk.getMinBlockX()+(i&15),ys[i],chunk.getMinBlockZ()+(i>>4));
            if(proto.getBlockState(pos)==states[i])holder.buildgen$protectRoad(pos);
        }
    }
    Set<Cell> openColumns(){
        if(deck.isEmpty()) return Set.of();
        var out=new java.util.HashSet<Cell>();
        deck.stream().forEach(i->out.add(new Cell(chunk.getMinBlockX()+(i&15),chunk.getMinBlockZ()+(i>>4))));
        return out;
    }
    RoadSurfaceSlice withVillage(RoadSurfaceSlice village,TerrainGrade merged){
        var out=new RoadSurfaceSlice(chunk,merged);
        out.deck.or(deck);
        if(village!=null)out.deck.or(village.deck);
        for(int i=0;i<256;i++){
            var src=village!=null && village.states[i]!=null?village:this;
            out.states[i]=src.states[i];out.ys[i]=src.ys[i];
        }
        return out;
    }
    /** Replace only the missing immediate base of an intact land tile, never a fluid or bridge column. */
    public int restoreBase(ProtoChunk proto,BlockState support){
        if(!chunk.equals(proto.getPos()) || proto.isUpgrading() || support.isAir() || !support.getFluidState().isEmpty())
            throw new IllegalArgumentException("Invalid road support slice");
        int count=0;
        for(int i=0;i<states.length;i++) if(states[i]!=null){
            var pos=new BlockPos(chunk.getMinBlockX()+(i&15),ys[i],chunk.getMinBlockZ()+(i>>4));
            if(proto.getBlockState(pos)!=states[i])continue;
            var probe=ColumnSupport.probe(proto,pos.below(),12,false);
            if(probe.grounded() && probe.depth()==1){
                proto.setBlockState(pos.below(),support,false);
                count++;
            }
        }
        return count;
    }
    private static int index(int x,int z){return (z&15)*16+(x&15);}
    /** World XZ: actual road and bridge columns only, never the grading halo. */
    public boolean occupies(int x,int z){return (x>>4)==chunk.x && (z>>4)==chunk.z && (states[index(x,z)]!=null || deck.get(index(x,z)));}
    public BlockState at(int x,int y,int z){
        int i=index(x,z);
        return ys[i]==y && x>>4==chunk.x && z>>4==chunk.z ? states[i] : null;
    }
}
