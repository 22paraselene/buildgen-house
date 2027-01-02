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
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;

/** 道路接点与地表施工。旧版端点对仅供已登记存档复原。 */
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
        InterRoadPlanner.Port atGrade(InterRoadPlanner.Port port,InterRoadPlanner.Session session){
            if(own!=null)return port;
            var p=port.point();var d=port.outward();
            int back=2;
            var y=session.portY(p.x()-back*d.getStepX(),p.z()-back*d.getStepZ());
            return y.isEmpty()?null:new InterRoadPlanner.Port(new GridPos(p.x(),y.getAsInt(),p.z()),d);
        }
        void reserve(List<RectInt> into){
            if(own!=null)protect(own,into);
            else {into.addAll(external.protectedAreas());into.addAll(external.streets().rectangles());}
        }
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

    static void protect(VillageTrial.Published village,List<RectInt> into) {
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
        var bridge=slice.bridge();
        if(!bridge.worldIntents().isEmpty()){
            var blocks=new LinkedHashMap<BlockPos,BlockState>();
            boolean safe=true;
            for(var w:bridge.worldIntents()){
                var p=w.pos();var at=new BlockPos(p.x(),p.y(),p.z());
                if(chunk.isOutsideBuildHeight(at)||chunk.getBlockState(at).hasBlockEntity()||chunk.getBlockEntityNbt(at)!=null){safe=false;break;}
                blocks.put(at,com.buildgen.world.HousePlacer.toBlockState(w.state()));
            }
            if(safe){
                var plan=supportBridge(chunk,bridge,net.minecraft.world.level.block.Blocks.STONE_BRICKS.defaultBlockState());
                if(plan.probes().stream().noneMatch(p->p.kind()==ColumnSupport.Kind.PROTECTED)){
                    for(var w:plan.writes())chunk.setBlockState(w.pos(),w.state(),false);
                    blocks.forEach((p,s)->chunk.setBlockState(p,s,false));
                    protectDeck(chunk,blocks.keySet());
                }
            }
        }
        buildOutpost(chunk,slice.outpost());
    }

    private static void buildOutpost(ProtoChunk chunk,RoadPublication.OutpostSlice outpost){
        if(outpost==null || outpost.blocks().isEmpty())return;
        var fixed=new HashSet<BlockPos>();
        for(var w:outpost.blocks()){
            var at=new BlockPos(w.pos().x(),w.pos().y(),w.pos().z());
            if(chunk.isOutsideBuildHeight(at))return;
            if(!w.onlyIfReplaceable()){
                if(chunk.getBlockState(at).hasBlockEntity()||chunk.getBlockEntityNbt(at)!=null)return;
                fixed.add(at);
            }
        }
        var extensions=new ArrayList<ColumnSupport.Extension>();
        var feet=ColumnSupport.feet(outpost.blocks());
        for(var e:feet.entrySet()){
            var footPos=e.getKey();
            if(chunk.isOutsideBuildHeight(footPos)||fixed.contains(footPos))continue;
            ColumnSupport.down(footPos,com.buildgen.world.HousePlacer.toBlockState(e.getValue()),
                    chunk::isOutsideBuildHeight,chunk::getBlockState,
                    p->fixed.contains(p)||chunk.getBlockEntityNbt(p)!=null,extensions);
        }
        for(var ext:extensions)chunk.setBlockState(ext.pos(),ext.state(),false);
        Map<BlockPos,BlockState> claims=chunk instanceof VillageOreGuard.Claims ? new HashMap<>() : null;
        for(var w:outpost.blocks()){
            var at=new BlockPos(w.pos().x(),w.pos().y(),w.pos().z());
            var state=com.buildgen.world.HousePlacer.toBlockState(w.state());
            if(w.onlyIfReplaceable() && !chunk.getBlockState(at).canBeReplaced())continue;
            chunk.setBlockState(at,state,false);
            if(claims!=null && !state.isAir() && !w.onlyIfReplaceable() && chunk.getBlockState(at)==state)claims.put(at,state);
            if(VillageBlocks.needsConnections(state))chunk.markPosForPostprocessing(at);
            if(state.hasBlockEntity()){
                if(!w.lootTable().isEmpty()){
                    chunk.setBlockEntityNbt(com.buildgen.world.ContainerLoot.pendingLootTag(state,at,w.lootTable(),w.lootSeed()));
                }else{
                    var tag=new net.minecraft.nbt.CompoundTag();
                    tag.putInt("x",at.getX());tag.putInt("y",at.getY());tag.putInt("z",at.getZ());
                    tag.putString("id","DUMMY");
                    chunk.setBlockEntityNbt(tag);
                }
            }
        }
        if(claims!=null && !claims.isEmpty())VillageOreGuard.publish(chunk,claims);
    }
}
