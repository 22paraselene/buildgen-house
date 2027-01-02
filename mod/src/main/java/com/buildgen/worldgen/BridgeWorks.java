package com.buildgen.worldgen;

import com.buildgen.config.RoomStructureProfile;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.CellSet.Cell;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.BridgeRoom;
import com.buildgen.plan.GridPos;
import com.buildgen.plan.WorldIntent;
import com.buildgen.style.MaterialPalette;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;

/** 将冻结的桥面列交给已有桥结构渲染器；不探地、不落块。 */
public final class BridgeWorks {
    private BridgeWorks() {}

    /** 起点和终点均为桥面中心的行走首格。 */
    public record Span(GridPos start,GridPos end,Direction facing,int width,int length) {}

    /** 柱脚掩码沿局部右向 -width/2 起、正向 0..length-1。 */
    public record Design(RoomStructureProfile profile,MaterialPalette palette,long seed,int thickness,CellSet postColumns) {
        public Design { Objects.requireNonNull(profile);Objects.requireNonNull(palette);Objects.requireNonNull(postColumns); }
    }

    public record Slice(List<WorldIntent> worldIntents,List<GridPos> postFeet) {
        public Slice {worldIntents=List.copyOf(worldIntents);postFeet=List.copyOf(postFeet);}
    }

    public record Result(List<Span> spans,List<WorldIntent> worldIntents,List<GridPos> postFeet,Map<ChunkPos,Slice> slices) {
        public Result {
            spans=List.copyOf(spans);worldIntents=List.copyOf(worldIntents);postFeet=List.copyOf(postFeet);
            slices=Collections.unmodifiableMap(new LinkedHashMap<>(slices));
        }
        public Slice slice(ChunkPos chunk) {return slices.getOrDefault(chunk,EMPTY);}
    }
    private static final Slice EMPTY=new Slice(List.of(),List.of());

    public static Result compile(Map<Cell,RoadProfile.Tile> tiles,Set<Cell> bridge,Function<Span,Design> select) {
        Objects.requireNonNull(tiles);Objects.requireNonNull(bridge);Objects.requireNonNull(select);
        var mask=CellSet.builder();
        for(var c:bridge)mask.add(new RectInt(c.x(),c.x()+1,c.z(),c.z()+1));
        var spans=new ArrayList<Span>();
        var writes=new LinkedHashMap<GridPos,WorldIntent>();
        var feet=new ArrayList<GridPos>();
        var groups=mask.build().components4().stream().sorted(Comparator
                .comparingInt((CellSet c)->c.bounds().orElseThrow().x0())
                .thenComparingInt(c->c.bounds().orElseThrow().z0())).toList();
        for(var group:groups) {
            var span=geometry(group,tiles);
            var design=Objects.requireNonNull(select.apply(span),"bridge design");
            var room=new BridgeRoom(span.start().offset(0,-1,0),span.facing(),span.width(),
                    Collections.nCopies(span.length(),0),design.thickness(),design.postColumns());
            var result=room.render(design.profile(),design.palette(),design.seed());
            if(!result.start().equals(span.start()) || !result.end().equals(span.end()))
                throw new IllegalArgumentException("Bridge endpoint moved: "+span);
            int deck=0;
            int y=span.start().y()-1;
            for(var write:result.worldIntents()) {
                var p=write.pos();
                if(!group.contains(p.x(),p.z()) || p.y()>y || writes.putIfAbsent(p,write)!=null)
                    throw new IllegalArgumentException("Bridge write escapes or duplicates its footprint: "+p);
                if(p.y()==y && !write.state().equals(BlockSpec.AIR) && !write.onlyIfReplaceable())
                    deck++;
            }
            if(deck!=group.size()) throw new IllegalArgumentException("Profile does not cover the complete bridge deck: "+span);
            for(var foot:result.postFeet()) {
                var authored=writes.get(foot);
                if(authored==null || authored.state().equals(BlockSpec.AIR) || !authored.owner().equals("bridge.post"))
                    throw new IllegalArgumentException("Bridge foot is not an authored post: "+foot);
                feet.add(foot);
            }
            spans.add(span);
        }
        var writeSlices=new LinkedHashMap<ChunkPos,List<WorldIntent>>();
        var footSlices=new LinkedHashMap<ChunkPos,List<GridPos>>();
        writes.values().forEach(w->writeSlices.computeIfAbsent(chunk(w.pos()),ignored->new ArrayList<>()).add(w));
        feet.forEach(p->footSlices.computeIfAbsent(chunk(p),ignored->new ArrayList<>()).add(p));
        var slices=new LinkedHashMap<ChunkPos,Slice>();
        writeSlices.forEach((c,w)->slices.put(c,new Slice(w,footSlices.getOrDefault(c,List.of()))));
        return new Result(spans,List.copyOf(writes.values()),feet,slices);
    }

    private static Span geometry(CellSet group,Map<Cell,RoadProfile.Tile> tiles) {
        var box=group.bounds().orElseThrow();
        boolean alongX=box.width()>=box.height();
        int length=alongX?box.width():box.height();
        int width=alongX?box.height():box.width();
        if(width<1 || length<=width || length-1>InterRoadPlanner.MAX_BRIDGE || group.size()!=(long)width*length)
            throw new IllegalArgumentException("Expected an unambiguous straight rectangle within the bridge span limit: "+box);
        Integer y=null;
        for(var c:group) {
            var t=tiles.get(c);
            if(t==null || t.surface()!=RoadProfile.Surface.FULL || y!=null && t.blockY()!=y)
                throw new IllegalArgumentException("Bridge requires complete level full-block road: "+c);
            y=t.blockY();
        }
        var direction=alongX?Direction.EAST:Direction.SOUTH;
        var start=new GridPos(box.x0()+(alongX?0:(width-1)/2),y+1,box.z0()+(alongX?width/2:0));
        return new Span(start,start.offset((length-1)*direction.getStepX(),0,(length-1)*direction.getStepZ()),direction,width,length);
    }

    private static ChunkPos chunk(GridPos p){return new ChunkPos(p.x()>>4,p.z()>>4);}
}
