package com.buildgen.worldgen;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.CellSet.Cell;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.GridPos;
import com.buildgen.plan.WorldIntent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import net.minecraft.world.level.ChunkPos;

/** 世界调用方持有一个实例；取片只读取一次不可变发布快照。 */
public final class RoadPublication {
    public record OutpostSlice(List<WorldIntent> blocks,ProjectionGuard guard) {
        public static final OutpostSlice EMPTY=new OutpostSlice(List.of(),null);
        public OutpostSlice { blocks=List.copyOf(blocks); }
    }
    public record Slice(RoadSurfaceSlice surface,BridgeWorks.Slice bridge,boolean hasLandGrade,OutpostSlice outpost) {
        public Slice(RoadSurfaceSlice surface,BridgeWorks.Slice bridge,boolean hasLandGrade) {
            this(surface,bridge,hasLandGrade,OutpostSlice.EMPTY);
        }
        public Slice { outpost=outpost==null?OutpostSlice.EMPTY:outpost; }
    }

    private final String worldKey,revision;
    private final AtomicBoolean claimed=new AtomicBoolean();
    private volatile Map<Long,Slice> index;

    public RoadPublication(String worldKey,String revision) {
        if (Objects.requireNonNull(worldKey).isBlank() || Objects.requireNonNull(revision).isBlank())
            throw new IllegalArgumentException("Publication requires a world key and revision");
        this.worldKey=worldKey;this.revision=revision;
    }

    public String worldKey(){return worldKey;}
    public String revision(){return revision;}
    public boolean published(){return index!=null;}

    public Optional<Slice> slice(ChunkPos chunk) {
        var snapshot=index;
        return snapshot==null?Optional.empty():Optional.ofNullable(snapshot.get(chunk.toLong()));
    }

    public Set<ChunkPos> chunks() {
        var snapshot=index;
        return snapshot==null?Set.of():snapshot.keySet().stream().map(ChunkPos::new).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    /** Compose already validated publications without rebuilding old grades or modifying published slices. */
    public RoadPublication append(RoadPublication next) {
        if(!worldKey.equals(next.worldKey) || !revision.equals(next.revision))
            throw new IllegalArgumentException("Publications belong to a different world or revision");
        var prior=index;var extra=next.index;
        if(prior==null || extra==null)throw new IllegalStateException("Append requires two published snapshots");
        var combined=new HashMap<>(prior);
        extra.forEach((key,slice)->combined.merge(key,slice,(a,b)->join(new ChunkPos(key),a,b)));
        var merged=new RoadPublication(worldKey,revision);
        merged.claimed.set(true);merged.index=Map.copyOf(combined);
        return merged;
    }

    private static Slice join(ChunkPos pos,Slice old,Slice next) {
        var deck=new HashSet<>(old.surface.openColumns());deck.addAll(next.surface.openColumns());
        var grade=TerrainGrade.join(pos,old.surface.grade(),next.surface.grade(),deck);
        var surface=next.surface.withVillage(old.surface,grade);
        var writes=new java.util.LinkedHashMap<GridPos,WorldIntent>();
        for(var side:List.of(old.bridge,next.bridge)) for(var intent:side.worldIntents()) {
            var existing=writes.putIfAbsent(intent.pos(),intent);
            if(existing!=null && !existing.equals(intent))throw new IllegalArgumentException("Conflicting bridge intent: "+intent.pos());
        }
        var feet=new java.util.LinkedHashSet<>(old.bridge.postFeet());feet.addAll(next.bridge.postFeet());
        requireOutpostClear(old.outpost(),next.surface());
        requireOutpostClear(next.outpost(),old.surface());
        var outpost=joinOutpost(old.outpost,next.outpost);
        return new Slice(surface,new BridgeWorks.Slice(new ArrayList<>(writes.values()),new ArrayList<>(feet)),old.hasLandGrade||next.hasLandGrade,outpost);
    }

    private static void requireOutpostClear(OutpostSlice outpost,RoadSurfaceSlice road) {
        for(var intent:outpost.blocks()) {
            if(intent.owner().equals("road.outpost_entry"))continue;
            var p=intent.pos();
            if(road.occupies(p.x(),p.z()))
                throw new IllegalArgumentException("Outpost overlaps a published road column: "+p.x()+","+p.z());
        }
    }

    private static OutpostSlice joinOutpost(OutpostSlice a,OutpostSlice b) {
        if(a.blocks().isEmpty() && a.guard()==null) return b;
        if(b.blocks().isEmpty() && b.guard()==null) return a;
        var columns=new HashSet<Long>();
        for(var intent:a.blocks())columns.add(CellSet.columnKey(intent.pos().x(),intent.pos().z()));
        for(var intent:b.blocks())if(columns.contains(CellSet.columnKey(intent.pos().x(),intent.pos().z())))
            throw new IllegalArgumentException("Overlapping outpost columns: "+intent.pos().x()+","+intent.pos().z());
        var mergedBlocks=new java.util.LinkedHashMap<GridPos,WorldIntent>();
        for(var intent:a.blocks()) mergedBlocks.put(intent.pos(),intent);
        for(var intent:b.blocks()) mergedBlocks.put(intent.pos(),intent);
        ProjectionGuard guard=null;
        if(a.guard()!=null){guard=a.guard().copy();guard.merge(b.guard());}
        else if(b.guard()!=null){guard=b.guard().copy();}
        return new OutpostSlice(new ArrayList<>(mergedBlocks.values()),guard);
    }

    /** Publish one rural road branch together with its environment-matched road-end outpost. */
    boolean publishOutpost(InterRoadPlanner.Published route,RoadEndPlanner.Outpost outpost,
                           List<RectInt> protectedAreas,RoadProfile.Materials materials,
                           Function<BridgeWorks.Span,BridgeWorks.Design> selectBridge) {
        if(!claimed.compareAndSet(false,true)) return false;
        try {
            var base=new HashMap<>(compile(List.of(route),List.copyOf(protectedAreas),
                    Objects.requireNonNull(materials),Objects.requireNonNull(selectBridge)));
            for(var intent:outpost.blocks()) {
                if(intent.owner().equals("road.outpost_entry"))continue;
                var p=intent.pos();
                var slice=base.get(new ChunkPos(p.x()>>4,p.z()>>4).toLong());
                if(slice!=null && slice.surface().occupies(p.x(),p.z()))
                    throw new IllegalArgumentException("Outpost overlaps its road column: "+p.x()+","+p.z());
            }
            var byChunk=new HashMap<ChunkPos,List<WorldIntent>>();
            for(var w:outpost.blocks()){
                byChunk.computeIfAbsent(new ChunkPos(w.pos().x()>>4,w.pos().z()>>4),k->new ArrayList<>()).add(w);
            }
            var touched=new HashSet<ChunkPos>();
            touched.addAll(byChunk.keySet());
            touched.addAll(outpost.grades().keySet());
            touched.addAll(outpost.guards().keySet());
            var emptyBridge=new BridgeWorks.Slice(List.of(),List.of());
            for(var cp:touched){
                var open=new HashSet<Cell>();
                for(var c:outpost.openColumns())if((c.x()>>4)==cp.x && (c.z()>>4)==cp.z)open.add(c);
                var grade=outpost.grades().get(cp);
                boolean land=grade!=null;
                if(grade==null)grade=new TerrainGrade(cp,12,TerrainGrade.OPEN_SKY,.2,true);
                var surface=new RoadSurfaceSlice(cp,grade,Map.of(),open,materials);
                var slice=new Slice(surface,emptyBridge,land,
                        new OutpostSlice(byChunk.getOrDefault(cp,List.of()),outpost.guards().get(cp)));
                base.merge(cp.toLong(),slice,(oldSlice,newSlice)->join(cp,oldSlice,newSlice));
            }
            index=Map.copyOf(base);
            return true;
        } finally {
            if(index==null) claimed.set(false);
        }
    }

    /** 只有完整成功才可见；重发和同时进入的第二个提交不消费调用方配方。 */
    public boolean publish(List<InterRoadPlanner.Published> routes,List<RectInt> protectedAreas,RoadProfile.Materials materials,
                           Function<BridgeWorks.Span,BridgeWorks.Design> selectBridge) {
        if(!claimed.compareAndSet(false,true)) return false;
        try {
            index=compile(List.copyOf(routes),List.copyOf(protectedAreas),Objects.requireNonNull(materials),Objects.requireNonNull(selectBridge));
            return true;
        } finally {
            if(index==null) claimed.set(false);
        }
    }

    private static Map<Long,Slice> compile(List<InterRoadPlanner.Published> routes,List<RectInt> protectedAreas,
                                          RoadProfile.Materials materials,Function<BridgeWorks.Span,BridgeWorks.Design> selectBridge) {
        var merged=merge(routes,protectedAreas);
        var tiles=merged.tiles;var bridges=merged.bridges;
        var bridgePlans=BridgeWorks.compile(tiles,bridges,selectBridge);
        var grades=InterRoadPlanner.grades(tiles,bridges,protectedAreas);
        var local=new HashMap<ChunkPos,Map<Cell,RoadProfile.Tile>>();
        var localBridges=new HashMap<ChunkPos,Set<Cell>>();
        tiles.forEach((p,t)->{
            var chunk=new ChunkPos(p.x()>>4,p.z()>>4);
            local.computeIfAbsent(chunk,k->new HashMap<>()).put(p,t);
            if(bridges.contains(p))localBridges.computeIfAbsent(chunk,k->new HashSet<>()).add(p);
        });
        var touched=new HashSet<>(grades.keySet());touched.addAll(local.keySet());touched.addAll(bridgePlans.slices().keySet());
        var result=new HashMap<Long,Slice>();
        for(var chunk:touched) {
            var grade=grades.get(chunk);
            boolean land=grade!=null;
            if(!land) grade=new TerrainGrade(chunk,12,TerrainGrade.OPEN_SKY,.2,true);
            var surface=new RoadSurfaceSlice(chunk,grade,local.getOrDefault(chunk,Map.of()),localBridges.getOrDefault(chunk,Set.of()),materials);
            result.put(chunk.toLong(),new Slice(surface,bridgePlans.slice(chunk),land));
        }
        return Map.copyOf(result);
    }

    /** Validate a proposed batch without changing accepted routes, allocating grade slices, or querying terrain. */
    public static void validate(List<InterRoadPlanner.Published> routes,List<RectInt> protectedAreas) {
        var merged=merge(routes,protectedAreas);
        var mask=CellSet.builder();
        for(var c:merged.bridges)mask.add(new RectInt(c.x(),c.x()+1,c.z(),c.z()+1));
        for(var span:mask.build().components4()) {
            var box=span.bounds().orElseThrow();
            int width=Math.min(box.width(),box.height()),length=Math.max(box.width(),box.height());
            if(width>=length || length-1>InterRoadPlanner.MAX_BRIDGE || span.size()!=(long)width*length)
                throw new IllegalArgumentException("Incompatible bridge footprint: "+box);
            Integer y=null;
            for(var c:span) {
                var tile=merged.tiles.get(c);
                if(tile.surface()!=RoadProfile.Surface.FULL || y!=null && y!=tile.blockY())
                    throw new IllegalArgumentException("Incompatible bridge surface: "+c);
                y=tile.blockY();
            }
        }
    }

    /** Optionally validate the actual bridge profile as well, still without density or terrain work. */
    public static void validate(List<InterRoadPlanner.Published> routes,List<RectInt> protectedAreas,
                                Function<BridgeWorks.Span,BridgeWorks.Design> selectBridge) {
        var merged=merge(routes,protectedAreas);
        BridgeWorks.compile(merged.tiles,merged.bridges,selectBridge);
    }

    private record Merged(Map<Cell,RoadProfile.Tile> tiles,Set<Cell> bridges) {}

    private static Merged merge(List<InterRoadPlanner.Published> routes,List<RectInt> protectedAreas) {
        if(routes.isEmpty()) throw new IllegalArgumentException("No roads to publish");
        var tiles=new HashMap<Cell,RoadProfile.Tile>();
        var bridges=new HashSet<Cell>();
        for(var route:routes) {
            validate(route);
            for(var e:route.tiles().entrySet()) {
                var p=e.getKey();boolean deck=route.bridge().contains(p);
                if(protectedAreas.stream().anyMatch(box->box.contains(p.x(),p.z())))
                    throw new IllegalArgumentException("Road overlaps a protected column: "+p);
                var previous=tiles.putIfAbsent(p,e.getValue());
                if(previous!=null && (!previous.equals(e.getValue()) || deck!=bridges.contains(p)))
                    throw new IllegalArgumentException("Conflicting road overlap: "+p);
                if(deck) bridges.add(p);
            }
        }
        validateSeams(tiles);
        return new Merged(tiles,bridges);
    }

    private static void validate(InterRoadPlanner.Published route) {
        var path=route.waypoints();var tiles=route.tiles();
        if(tiles.isEmpty() || path.size()<2 || path.getFirst().equals(path.getLast()) || !tiles.keySet().containsAll(route.bridge()))
            throw new IllegalArgumentException("Empty or incomplete road");
        var shape=CellSet.builder();
        for(int i=1;i<path.size();i++) {
            var a=path.get(i-1);var b=path.get(i);
            if(a.x()==b.x() && a.z()==b.z()) throw new IllegalArgumentException("Zero-length road segment");
            RoadRaster.stroke(shape,a,b,RoadRaster.STANDARD.street(),null);
        }
        var coverage=shape.build();
        if(coverage.size()!=tiles.size() || !coverage.isConnected()) throw new IllegalArgumentException("Road coverage is disconnected or incomplete");
        for(var c:coverage) if(!tiles.containsKey(c)) throw new IllegalArgumentException("Missing road cell: "+c);
        for(var end:List.of(path.getFirst(),path.getLast())) {
            var tile=tiles.get(new Cell(end.x(),end.z()));
            if(tile==null || tile.surface()!=RoadProfile.Surface.FULL || tile.blockY()+1!=end.y())
                throw new IllegalArgumentException("Missing level road endpoint: "+end);
        }
    }

    private static void validateSeams(Map<Cell,RoadProfile.Tile> tiles) {
        tiles.forEach((p,t)->{
            var east=tiles.get(new Cell(p.x()+1,p.z()));var south=tiles.get(new Cell(p.x(),p.z()+1));
            for(int half=0;half<=1;half++) {
                if(east!=null && Math.abs(RoadNetwork.half(t,1,half)-RoadNetwork.half(east,0,half))>1
                        || south!=null && Math.abs(RoadNetwork.half(t,half,1)-RoadNetwork.half(south,half,0))>1)
                    throw new IllegalArgumentException("Disconnected road seam: "+p);
            }
        });
    }

}
