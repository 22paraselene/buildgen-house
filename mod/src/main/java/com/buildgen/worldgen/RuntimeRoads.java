package com.buildgen.worldgen;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.RoomStructureProfile;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.CellSet.Cell;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.GridPos;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialSlot;
import java.util.*;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;

/** 可选的有限村际路预规划；不寻找村庄、不加载区块、不修改已接受布局。 */
public final class RuntimeRoads {
    private static final int MAX_DISTANCE=1536, REPS_PER_VILLAGE=12;
    private static final List<Direction> SIDES=List.of(Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST);
    private static final RoomStructureProfile BRIDGE=bridgeProfile();
    private RuntimeRoads() {}

    static boolean withinRange(ChunkPos a,ChunkPos b){
        long dx=((long)a.x-b.x)*16,dz=((long)a.z-b.z)*16;
        return !a.equals(b) && Math.abs(dx)<=MAX_DISTANCE && Math.abs(dz)<=MAX_DISTANCE
                && dx*dx+dz*dz<=(long)MAX_DISTANCE*MAX_DISTANCE;
    }

    record Endpoint(ChunkPos anchor,String id,VillageTrial.Published own,TaggedVillage external){
        GridPos target(){return new GridPos(anchor.getMiddleBlockX(),0,anchor.getMiddleBlockZ());}
        List<InterRoadPlanner.Port> outlets(GridPos target,List<RectInt> obstacles){
            if(own!=null){
                var works=own.outdoors().works();
                return ports(RoadRaster.compile(works.plan(),RoadRaster.STANDARD).publicSurface(),works.farmSite().roads().tiles(),target,obstacles);
            }
            var mask=external.streets();var tiles=new HashMap<Cell,RoadProfile.Tile>();
            var placeholder=new RoadProfile.Tile(0,RoadProfile.Surface.FULL,null);
            for(var c:mask)tiles.put(c,placeholder);
            return ports(mask,tiles,target,obstacles);
        }
        InterRoadPlanner.Port atGrade(InterRoadPlanner.Port port,InterRoadPlanner.Session session,boolean perimeter){
            if(!perimeter && own!=null)return port;
            var p=port.point();var d=port.outward();
            int back=perimeter?0:2;
            var y=session.portY(p.x()-back*d.getStepX(),p.z()-back*d.getStepZ());
            return y.isEmpty()?null:new InterRoadPlanner.Port(new GridPos(p.x(),y.getAsInt(),p.z()),d);
        }
        void reserve(List<RectInt> into){
            if(own!=null)protect(own,into);
            else {into.addAll(external.protectedAreas());into.addAll(external.streets().rectangles());}
        }
    }

    /** 调用方必须独占首次生成调度，确认全部受影响区块尚未开始噪声。该谓词不是调度屏障。 */
    public static Optional<RoadPublication> plan(String worldKey,String revision,VillageTrial.Published first,
            VillageTrial.Published second,NoiseBasedChunkGenerator generator,RandomState random,LevelHeightAccessor height,
            RoadProfile.Materials materials,MaterialPalette palette,long seed,Predicate<ChunkPos> beforeNoise) {
        if(generator.getClass()!=NoiseBasedChunkGenerator.class || first.centerChunk().equals(second.centerChunk())) return Optional.empty();
        return plan(worldKey,revision,first,second,materials,palette,seed,beforeNoise,
                (x,z)->TerrainSurvey.predict(generator,random,height,x,z),List.of());
    }

    static Optional<RoadPublication> plan(String worldKey,String revision,VillageTrial.Published first,VillageTrial.Published second,
            RoadProfile.Materials materials,MaterialPalette palette,long seed,Predicate<ChunkPos> beforeNoise,
             java.util.function.BiFunction<Integer,Integer,TerrainSurvey.Sample> predict) {
        return plan(worldKey,revision,first,second,materials,palette,seed,beforeNoise,predict,List.of());
    }

    static Optional<RoadPublication> plan(String worldKey,String revision,VillageTrial.Published first,VillageTrial.Published second,
            RoadProfile.Materials materials,MaterialPalette palette,long seed,Predicate<ChunkPos> beforeNoise,
            java.util.function.BiFunction<Integer,Integer,TerrainSurvey.Sample> predict,List<RectInt> exclusions) {
        Objects.requireNonNull(beforeNoise);
        if(first.centerChunk().equals(second.centerChunk())
                || distance(first.centerPos().getX(),first.centerPos().getZ(),second.centerPos().getX(),second.centerPos().getZ())>MAX_DISTANCE)
            return Optional.empty();
        var a=first.outdoors().works();var b=second.outdoors().works();
        var ax=ports(a,b.plan().centerPlot().map(VillageSkeleton.Plot::access).orElse(null));
        var bx=ports(b,a.plan().centerPlot().map(VillageSkeleton.Plot::access).orElse(null));
        var protect=new ArrayList<RectInt>(exclusions);
        protect(first,protect);protect(second,protect);
        return connect(worldKey,revision,materials,palette,seed,beforeNoise,predict,protect,ax,bx,null,null);
    }

    static Optional<RoadPublication> tagged(String worldKey,String revision,Endpoint a,Endpoint b,
            RoadProfile.Materials materials,MaterialPalette palette,long seed,Predicate<ChunkPos> beforeNoise,
            java.util.function.BiFunction<Integer,Integer,TerrainSurvey.Sample> predict,List<RectInt> exclusions){
        if(!withinRange(a.anchor,b.anchor))return Optional.empty();
        var protect=new ArrayList<RectInt>(exclusions);a.reserve(protect);b.reserve(protect);
        return connect(worldKey,revision,materials,palette,seed,beforeNoise,predict,protect,
                 a.outlets(b.target(),protect),b.outlets(a.target(),protect),a,b);
    }

    /** Returns one complete edge for the caller to validate against its already accepted network. */
    static Optional<InterRoadPlanner.Published> route(Endpoint a,Endpoint b,
            BiFunction<Integer,Integer,TerrainSurvey.Sample> predict,List<RectInt> exclusions) {
        if(!withinRange(a.anchor,b.anchor))return Optional.empty();
        var left=new ArrayList<RectInt>();var right=new ArrayList<RectInt>();a.reserve(left);b.reserve(right);
        var protect=new ArrayList<RectInt>(exclusions);protect.addAll(left);protect.addAll(right);
        return solveCandidates(predict,protect,perimeter(left,b.target(),protect),perimeter(right,a.target(),protect),a,b,true,
                Optional::of);
    }

    // Outermost occupied cell on each scan line, not the empty corners of an enclosing rectangle.
    static List<InterRoadPlanner.Port> perimeter(List<RectInt> areas,GridPos target,List<RectInt> obstacles){
        var choices=new ArrayList<InterRoadPlanner.Port>();
        for(var side:SIDES){
            int dx=side.getStepX(),dz=side.getStepZ(),sign=dx+dz;
            var edge=new HashMap<Integer,Integer>();
            for(var r:areas){
                int lo=dx==0?r.x0():r.z0(),hi=dx==0?r.x1():r.z1();
                int face=dx==0?(sign>0?r.z1()-1:r.z0()):(sign>0?r.x1()-1:r.x0());
                for(int i=lo;i<hi;i++)edge.merge(i,face*sign,Math::max);
            }
            for(var entry:edge.entrySet()){
                int face=(entry.getValue()+8)*sign;
                int x=dx==0?entry.getKey():face,z=dx==0?face:entry.getKey();
                if((target.x()-x)*dx+(target.z()-z)*dz<=0)continue;
                int half=RoadRaster.STANDARD.street()/2;
                var lead=new RectInt(Math.min(x,x+4*dx)-half,Math.max(x,x+4*dx)+half+1,
                        Math.min(z,z+4*dz)-half,Math.max(z,z+4*dz)+half+1);
                if(obstacles.stream().noneMatch(lead::intersects))choices.add(new InterRoadPlanner.Port(new GridPos(x,0,z),side));
            }
        }
        return representatives(choices,target);
    }

    private static Optional<RoadPublication> connect(String worldKey,String revision,RoadProfile.Materials materials,
            MaterialPalette palette,long seed,Predicate<ChunkPos> beforeNoise,
            java.util.function.BiFunction<Integer,Integer,TerrainSurvey.Sample> predict,List<RectInt> protect,
             List<InterRoadPlanner.Port> ax,List<InterRoadPlanner.Port> bx,Endpoint a,Endpoint b){
        return solveCandidates(predict,protect,ax,bx,a,b,false,road->{
            var pub=new RoadPublication(worldKey,revision);
            try { pub.publish(List.of(road),protect,materials,bridgeDesign(palette,seed)); }
            catch(IllegalArgumentException rejected) { return Optional.empty(); }
            return pub.chunks().stream().sorted(Comparator.comparingInt((ChunkPos c)->c.x).thenComparingInt(c->c.z)).allMatch(beforeNoise)
                    ?Optional.of(pub):Optional.empty();
        });
    }

    private static <T> Optional<T> solveCandidates(BiFunction<Integer,Integer,TerrainSurvey.Sample> predict,List<RectInt> protect,
            List<InterRoadPlanner.Port> ax,List<InterRoadPlanner.Port> bx,Endpoint a,Endpoint b,boolean diverse,
            Function<InterRoadPlanner.Published,Optional<T>> accept) {
        var log=org.slf4j.LoggerFactory.getLogger(RuntimeRoads.class);
        log.info("Road outlets: {} / {}",ax.size(),bx.size());
        if(ax.isEmpty() || bx.isEmpty()) return Optional.empty();
        var ranked=pairs(ax,bx);
        var initial=ranked.stream().limit(InterRoadPlanner.MAX_ATTEMPTS).toList();
        if(initial.isEmpty()) return Optional.empty();
        var area=sampleArea(initial);
        var candidates=diverse?disperse(ranked,area):initial;
        var grid=InterRoadPlanner.Session.sample(area,predict,initial.getFirst().a.point(),initial.getFirst().b.point());
        if(grid.isEmpty()) return Optional.empty();
        log.info("Road survey columns={} local16={}",grid.get().columns().size(),grid.get().refinedColumns());
        for(var raw:candidates) {
            var pair=a==null?raw:new Pair(a.atGrade(raw.a,grid.get(),diverse),b.atGrade(raw.b,grid.get(),diverse),raw.distance);
            if(pair.a==null || pair.b==null){
                if(diverse)log.info("Road pair {} -> {}: no dry modeled endpoint",raw.a,raw.b);
                continue;
            }
            var result=InterRoadPlanner.solve(pair.a,pair.b,protect,grid.orElseThrow(),diverse);
            if(result.road().isEmpty()){
                if(diverse)log.info("Road pair {} -> {} rejected: {}",raw.a,raw.b,result.reason());
                else log.info("Road rejected: {}",result.reason());
                continue;
            }
            var road=result.road().orElseThrow();
            if(!preservesJoin(road.tiles(),pair.a) || !preservesJoin(road.tiles(),pair.b)) continue;
            var accepted=accept.apply(road);
            if(accepted.isPresent())return accepted;
        }
        return Optional.empty();
    }

    private record Pair(InterRoadPlanner.Port a,InterRoadPlanner.Port b,double distance) {}
    private static List<Pair> pairs(List<InterRoadPlanner.Port> a,List<InterRoadPlanner.Port> b) {
        var out=new ArrayList<Pair>();
        for(var p:a) for(var q:b) {
            var from=p.point();var to=q.point();
            int dx=to.x()-from.x(), dz=to.z()-from.z();
            double d=Math.hypot(dx,dz);
            if(d>0 && d<=MAX_DISTANCE && dx*p.outward().getStepX()+dz*p.outward().getStepZ()>=0
                    && dx*q.outward().getStepX()+dz*q.outward().getStepZ()<=0) out.add(new Pair(p,q,d));
        }
        out.sort(Comparator.comparingDouble(Pair::distance));
        return out;
    }

    private static List<Pair> disperse(List<Pair> byDistance,RectInt area) {
        var selected=new ArrayList<Pair>();
        var usedA=new HashSet<Long>();var usedB=new HashSet<Long>();
        // Stay inside the original nearest-eight envelope: no wider prediction window or extra samples.
        for(int distinct=2;distinct>=0;distinct--) for(var p:byDistance) {
            if(selected.size()==InterRoadPlanner.MAX_ATTEMPTS)return List.copyOf(selected);
            long a=portRegion(p.a),b=portRegion(p.b);
            if((usedA.contains(a)?0:1)+(usedB.contains(b)?0:1)<distinct || selected.contains(p)
                    || !inEnvelope(p,area))continue;
            selected.add(p);usedA.add(a);usedB.add(b);
        }
        return List.copyOf(selected);
    }

    private static boolean inEnvelope(Pair pair,RectInt area) {
        int margin=3*PredictionGrid.STEP;
        for(var p:List.of(pair.a.point(),pair.b.point()))
            if(p.x()<area.x0()+margin || p.x()>=area.x1()-margin || p.z()<area.z0()+margin || p.z()>=area.z1()-margin)
                return false;
        return true;
    }

    private static long portRegion(InterRoadPlanner.Port port) {
        var p=port.point();
        return CellSet.columnKey(Math.floorDiv(p.x(),PredictionGrid.STEP),Math.floorDiv(p.z(),PredictionGrid.STEP));
    }

    static List<InterRoadPlanner.Port> ports(VillageWorks village,GridPos target) {
        if(target==null) return List.of();
        var streets=RoadRaster.compile(village.plan(),RoadRaster.STANDARD).publicSurface();
        return ports(streets,village.farmSite().roads().tiles(),target);
    }

    static List<InterRoadPlanner.Port> ports(CellSet streets,Map<Cell,RoadProfile.Tile> tiles,GridPos target) {
        return ports(streets,tiles,target,List.of());
    }

    private static List<InterRoadPlanner.Port> ports(CellSet streets,Map<Cell,RoadProfile.Tile> tiles,GridPos target,List<RectInt> obstacles) {
        var choices=new ArrayList<InterRoadPlanner.Port>();
        int half=RoadRaster.STANDARD.street()/2;
        for(var c:streets) for(var side:SIDES) {
            int dx=side.getStepX(),dz=side.getStepZ();
            if((target.x()-c.x())*dx+(target.z()-c.z())*dz<=0) continue;
            var tile=tiles.get(c);
            if(tile==null || tile.surface()!=RoadProfile.Surface.FULL) continue;
            boolean safe=true;
            for(int n=-half;n<=half && safe;n++) {
                int x=c.x()+n*dz,z=c.z()+n*dx;
                safe=streets.contains(x,z) && tile.equals(tiles.get(new Cell(x,z)))
                        && !tiles.containsKey(new Cell(x+dx,z+dz)) && !tiles.containsKey(new Cell(x+2*dx,z+2*dz));
            }
            if(safe){
                int x=c.x()+2*dx,z=c.z()+2*dz;
                var lead=new RectInt(Math.min(x,x+4*dx)-half,Math.max(x,x+4*dx)+half+1,
                        Math.min(z,z+4*dz)-half,Math.max(z,z+4*dz)+half+1);
                if(obstacles.stream().noneMatch(lead::intersects))choices.add(new InterRoadPlanner.Port(new GridPos(x,tile.blockY()+1,z),side));
            }
        }
        return representatives(choices,target);
    }

    private static List<InterRoadPlanner.Port> representatives(List<InterRoadPlanner.Port> choices,GridPos target){
        choices.sort(Comparator.comparingDouble((InterRoadPlanner.Port p)->distance(p.point().x(),p.point().z(),target.x(),target.z()))
                .thenComparingInt(p->p.point().x()).thenComparingInt(p->p.point().z()).thenComparingInt(p->p.outward().ordinal()));
        var reps=new ArrayList<InterRoadPlanner.Port>();
        for(var c:choices) {
            if(reps.stream().noneMatch(p->p.outward()==c.outward() && distance(p.point().x(),p.point().z(),c.point().x(),c.point().z())<16))
                reps.add(c);
            if(reps.size()==REPS_PER_VILLAGE) break;
        }
        return List.copyOf(reps);
    }

    /** 每一条车道都要在相同标高接已有公共路，不能只接中心一格。 */
    static boolean preservesJoin(Map<Cell,RoadProfile.Tile> road,InterRoadPlanner.Port port) {
        var p=port.point();int dx=port.outward().getStepX(), dz=port.outward().getStepZ();
        int half=RoadRaster.STANDARD.street()/2;
        for(int side=-half;side<=half;side++) {
            var seam=road.get(new Cell(p.x()-dx+side*dz,p.z()-dz+side*dx));
            if(seam==null || seam.surface()!=RoadProfile.Surface.FULL || seam.blockY()+1!=p.y())return false;
        }
        return true;
    }

    private static RectInt sampleArea(List<Pair> candidates) {
        int minX=Integer.MAX_VALUE,minZ=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,maxZ=Integer.MIN_VALUE;
        for(var c:candidates) for(var p:List.of(c.a.point(),c.b.point())) {
            minX=Math.min(minX,p.x());minZ=Math.min(minZ,p.z());maxX=Math.max(maxX,p.x());maxZ=Math.max(maxZ,p.z());
        }
        int margin=3*PredictionGrid.STEP;
        return new RectInt(minX-margin,maxX+margin+1,minZ-margin,maxZ+margin+1);
    }

    private static void protect(VillageTrial.Published village,List<RectInt> into) {
        var works=village.outdoors().works();
        works.plan().plots().forEach(p->into.add(p.bounds()));
        var occupied=CellSet.builder();
        for(var c:works.farmSite().roads().tiles().keySet()) add(occupied,c.x(),c.z());
        for(var c:works.spaces().paving().keySet()) add(occupied,c.x(),c.z());
        for(var chunk:village.workChunks()) for(var w:village.blocks().slice(chunk)) {
            if(!w.state().isAir()) add(occupied,w.pos().getX(),w.pos().getZ());
        }
        into.addAll(occupied.build().rectangles());
    }

    private static void add(CellSet.Builder cells,int x,int z) {cells.add(new RectInt(x,x+1,z,z+1));}
    private static double distance(int x,int z,int a,int b) {return Math.hypot((double)x-a,(double)z-b);}

    /** 复用两层技术桥，不选择风格或结构造型。 */
    public static Function<BridgeWorks.Span,BridgeWorks.Design> bridgeDesign(MaterialPalette palette,long seed) {
        Objects.requireNonNull(palette);
        return span->{
            var posts=CellSet.builder();int left=-span.width()/2,right=left+span.width()-1;
            for(int row:new int[]{0,span.length()/2,span.length()-1}) {add(posts,left,row);add(posts,right,row);}
            return new BridgeWorks.Design(BRIDGE,palette,seed,2,posts.build());
        };
    }

    private static RoomStructureProfile bridgeProfile() {
        var t=new RoomStructureProfile.Tile(List.of("X"));var anchor=List.of(ComponentProfile.Anchor.STOREY_1);
        return new RoomStructureProfile("interroad_technical_bridge",MaterialSlot.FLOOR,
                Map.of('X',ComponentProfile.TokenAction.material(MaterialSlot.FLOOR)),Map.of(),List.of(
                new RoomStructureProfile.Slice(anchor,0,ComponentProfile.OffsetFrom.FLOOR,t,t,t,RoomStructureProfile.Region.FLOOR),
                new RoomStructureProfile.Slice(anchor,0,ComponentProfile.OffsetFrom.TOP,t,t,t,RoomStructureProfile.Region.FLOOR),
                new RoomStructureProfile.Slice(anchor,0,ComponentProfile.OffsetFrom.FLOOR,t,t,t,RoomStructureProfile.Region.POSTS)));
    }

    public static ColumnSupport.Plan supportBridge(ProtoChunk chunk,BridgeWorks.Slice bridge,BlockState material) {
        var firsts=bridge.postFeet().stream().map(p->new BlockPos(p.x(),p.y()-1,p.z())).toList();
        return ColumnSupport.bridge(chunk,firsts,material);
    }

    // Surface generation may deposit bank sediment above an already graded deck.
    static void protectDeck(ProtoChunk chunk,Collection<BlockPos> bridge){
        var claims=chunk instanceof VillageOreGuard.Claims c?c.buildgen$getOreClaims():Map.<BlockPos,BlockState>of();
        for(var pos:bridge){
            if(bridge.contains(pos.above()))continue;
            if(chunk instanceof RoadSurfaceSlice.Holder holder)holder.buildgen$protectRoad(pos);
            for(int dy=1;dy<=2;dy++){
                var p=pos.above(dy);
                if(chunk.isOutsideBuildHeight(p)||claims.containsKey(p)||chunk.getBlockEntityNbt(p)!=null)continue;
                var state=chunk.getBlockState(p);
                if(state.hasBlockEntity()||!state.getFluidState().isEmpty()||state.is(net.minecraft.tags.BlockTags.FEATURES_CANNOT_REPLACE))continue;
                if(state.is(net.minecraft.tags.BlockTags.DIRT)||state.is(net.minecraft.tags.BlockTags.SAND)
                        ||state.is(net.minecraft.tags.BlockTags.TERRACOTTA)||state.is(net.minecraft.tags.BlockTags.BASE_STONE_OVERWORLD))
                    chunk.setBlockState(p,net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(),false);
            }
        }
    }

    static void build(ProtoChunk chunk,RoadPublication.Slice slice){
        var stone=net.minecraft.world.level.block.Blocks.STONE.defaultBlockState();
        slice.surface().restoreBase(chunk,stone);
        var bridge=slice.bridge();if(bridge.worldIntents().isEmpty())return;
        var blocks=new LinkedHashMap<BlockPos,BlockState>();
        for(var w:bridge.worldIntents()){
            var p=w.pos();var at=new BlockPos(p.x(),p.y(),p.z());
            if(chunk.isOutsideBuildHeight(at)||chunk.getBlockState(at).hasBlockEntity()||chunk.getBlockEntityNbt(at)!=null)return;
            blocks.put(at,com.buildgen.world.HousePlacer.toBlockState(w.state()));
        }
        var plan=supportBridge(chunk,bridge,net.minecraft.world.level.block.Blocks.STONE_BRICKS.defaultBlockState());
        if(plan.probes().stream().anyMatch(p->p.kind()==ColumnSupport.Kind.PROTECTED))return;
        for(var w:plan.writes())chunk.setBlockState(w.pos(),w.state(),false);
        blocks.forEach((p,s)->chunk.setBlockState(p,s,false));
        protectDeck(chunk,blocks.keySet());
    }
}
