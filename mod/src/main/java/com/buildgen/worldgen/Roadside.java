package com.buildgen.worldgen;

import com.buildgen.geom.CellSet.Cell;
import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.GenerationRuntime;
import com.buildgen.plan.GridPos;
import com.buildgen.plan.WorldIntent;
import com.buildgen.seed.SeedResolver;
import com.buildgen.style.MaterialSlot;
import com.buildgen.world.HousePlacer;
import java.util.*;
import java.util.function.ToIntFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.levelgen.Heightmap;

/** 路外附属仅占用已生成地表上方的空格，入口和田界先于设施保留。 */
final class Roadside {
    private static final int NONE=Integer.MIN_VALUE;
    private Roadside() {}

    interface Group {
        ChunkPos chunk();
        List<WorldIntent> fit(ToIntFunction<Cell> surface);
    }

    static final class Plan {
        private final Map<ChunkPos,List<Group>> groups;

        private Plan(List<Group> selected) {
            var indexed=new HashMap<ChunkPos,List<Group>>();
            for (var group:selected) indexed.computeIfAbsent(group.chunk(),k->new ArrayList<>()).add(group);
            indexed.replaceAll((k,v)->List.copyOf(v));
            groups=Map.copyOf(indexed);
        }

        Set<ChunkPos> chunks() { return groups.keySet(); }

        /** Only this chunk's supported, unobstructed first-air rows may be queried. */
        List<WorldIntent> fit(ChunkPos pos,ToIntFunction<Cell> surface) {
            var owned=groups.get(pos);
            if (owned==null) return List.of();
            var heights=new HashMap<Cell,Integer>();
            ToIntFunction<Cell> local=c->pos.equals(chunk(c))?heights.computeIfAbsent(c,surface::applyAsInt):NONE;
            var result=new ArrayList<WorldIntent>();
            for (var group:owned) result.addAll(group.fit(local));
            return List.copyOf(result);
        }
    }

    /** Select whole fixtures and spend their village-wide budgets before any chunk fits its own slice. */
    static Plan prepare(VillageWorks works,List<FarmPlots.Field> fields,ToIntFunction<Cell> estimate) {
        return prepare(works,fields,estimate,null);
    }

    static Plan prepare(VillageWorks works,List<FarmPlots.Field> fields,ToIntFunction<Cell> estimate,
                        GenerationRuntime runtime) {
        var heights=available(works,fields,estimate);
        var site=works.farmSite();
        var points=StreetFurniture.select(works.plan(),site.roads(),works.palette(),site.seed(),heights,true,runtime);
        var groups=new ArrayList<Group>(points.fixtures());
        var taken=new HashSet<>(points.reserved());
        for (var fixture:points.fixtures()) for (var b:fixture.blocksAt(fixture.y())) reserve(taken,cell(b.pos()),1);
        groups.addAll(segments(works,heights,taken,true));
        return new Plan(groups);
    }

    private static ToIntFunction<Cell> available(VillageWorks works,List<FarmPlots.Field> fields,ToIntFunction<Cell> surface) {
        var excluded=new HashSet<Cell>();
        for (var field:fields) {
            for (var c:field.heights().keySet()) reserve(excluded,c,1);
            reserve(excluded,field.entrance(),1);
        }
        for (var p:works.plan().plots()) {
            reserve(excluded,cell(p.exit()),2);
            reserve(excluded,cell(p.access()),2);
        }
        var boxes=works.plan().plots().stream().map(p->p.bounds().expand(1)).toList();
        var heights=new HashMap<Cell,Integer>();
        return c->heights.computeIfAbsent(c,key->{
            if (excluded.contains(key) || works.grade().target(key.x(),key.z())!=null
                    || boxes.stream().anyMatch(b->b.contains(key.x(),key.z()))) return NONE;
            return surface.applyAsInt(key);
        });
    }

    static List<WorldIntent> plan(VillageWorks works,Map<ChunkPos,ProtoChunk> chunks,List<FarmPlots.Field> fields) {
        var surface=available(works,fields,key->{
            var chunk=chunks.get(chunk(key));
            if (chunk==null) return NONE;
            int y=chunk.getHeight(Heightmap.Types.WORLD_SURFACE,key.x(),key.z());
            var p=new BlockPos(key.x(),y,key.z());
            var ground=chunk.getBlockState(p);
            if (!ground.isCollisionShapeFullBlock(chunk,p) || !ground.getFluidState().isEmpty()
                    || ground.hasBlockEntity() || chunk.isOutsideBuildHeight(p.above(5))) return NONE;
            for (int i=1;i<=5;i++) if (!chunk.getBlockState(p.above(i)).isAir()) return NONE;
            return y+1;
        });
        var site=works.farmSite();
        var points=StreetFurniture.plan(works.plan(),site.roads(),works.palette(),site.seed(),surface);
        var result=new ArrayList<>(points.blocks());
        var taken=new HashSet<>(points.reserved());
        for (var b:result) {
            var c=cell(b.pos());
            int y=surface.applyAsInt(c);
            if (y==NONE || b.pos().y()<y || b.pos().y()>=y+5) throw new IllegalArgumentException("Invalid street fixture: "+b);
            reserve(taken,c,1);
        }
        for (var segment:segments(works,surface,taken,false)) result.addAll(segment.blocks());
        return List.copyOf(result);
    }

    private static List<Segment> segments(VillageWorks works,ToIntFunction<Cell> surface,Set<Cell> taken,boolean singleChunk) {
        var site=works.farmSite();
        var result=new ArrayList<Segment>();
        var rail=works.palette().fence();
        var hedge=works.palette().find(MaterialSlot.of("PLAZA_HEDGE"));
        if (HousePlacer.toBlockState(rail).getBlock() instanceof FenceBlock)
            selectSegments(site.roads(),surface,taken,result,rail,true,site.seed(),singleChunk);
        if (hedge!=null && HousePlacer.toBlockState(hedge).getBlock() instanceof LeavesBlock)
            selectSegments(site.roads(),surface,taken,result,hedge,false,site.seed(),singleChunk);
        return result;
    }

    static ChunkPos chunk(Cell c) { return new ChunkPos(c.x()>>4,c.z()>>4); }
    private static Cell cell(GridPos p) { return new Cell(p.x(),p.z()); }

    private static Cell offset(Cell c,Direction d,int n) {
        return new Cell(c.x()+n*d.getStepX(),c.z()+n*d.getStepZ());
    }

    private static void reserve(Set<Cell> taken,Cell c,int radius) {
        for (int x=-radius;x<=radius;x++) for (int z=-radius;z<=radius;z++) taken.add(new Cell(c.x()+x,c.z()+z));
    }

    static void segments(RoadNetwork.Result roads,ToIntFunction<Cell> surface,Set<Cell> taken,List<WorldIntent> out,
                          BlockSpec material,boolean guard,long seed) {
        var selected=new ArrayList<Segment>();
        selectSegments(roads,surface,taken,selected,material,guard,seed,false);
        for (var segment:selected) out.addAll(segment.blocks());
    }

    /** 只沿连续同高路肩成段放置，护栏依赖外侧真实落差，空缺数据不视为悬崖。 */
    private static void selectSegments(RoadNetwork.Result roads,ToIntFunction<Cell> surface,Set<Cell> taken,List<Segment> out,
                                       BlockSpec material,boolean guard,long seed,boolean singleChunk) {
        var starts=new ArrayList<>(roads.tiles().keySet());
        starts.sort(Comparator.comparingInt(Cell::x).thenComparingInt(Cell::z));
        Collections.shuffle(starts,new Random(SeedResolver.derive(seed,guard?"road.rail":"road.hedge")));
        int remaining=guard?4:2;
        for (var start:starts) for (var d:Direction.Plane.HORIZONTAL) {
            var along=d.getClockWise();
            var line=new ArrayList<Cell>();
            int y=roads.tiles().get(start).blockY()+1;
            boolean drop=false;
            var owner=chunk(offset(start,d,1));
            for (int i=0;i<(guard?7:5);i++) {
                var road=offset(start,along,i);
                var tile=roads.tiles().get(road);
                var c=offset(road,d,1);
                var outside=offset(c,d,1);
                if (singleChunk && (!owner.equals(chunk(c)) || !owner.equals(chunk(outside)))) break;
                if (tile==null || tile.blockY()+1!=y || taken.contains(c) || surface.applyAsInt(c)!=y) break;
                var outer=surface.applyAsInt(outside);
                if (outer==NONE || (!guard && (outer!=y || tile.surface()!=RoadProfile.Surface.FULL))) break;
                if (guard && outer>=y) break;
                drop|=outer<=y-2;
                line.add(c);
            }
            if (line.size()<(guard?2:4) || guard && !drop) continue;
            out.add(new Segment(List.copyOf(line),d,y,material,guard));
            for (var c:line) reserve(taken,c,guard?2:8);
            if (--remaining==0) return;
        }
    }

    private record Segment(List<Cell> line,Direction outward,int y,BlockSpec material,boolean guard) implements Group {
        @Override public ChunkPos chunk() { return Roadside.chunk(line.getFirst()); }

        @Override public List<WorldIntent> fit(ToIntFunction<Cell> surface) {
            boolean drop=false;
            for (var c:line) {
                if (surface.applyAsInt(c)!=y) return List.of();
                int outer=surface.applyAsInt(offset(c,outward,1));
                if (outer==NONE || (guard ? outer>=y : outer!=y)) return List.of();
                drop|=outer<=y-2;
            }
            return guard && !drop ? List.of() : blocks();
        }

        List<WorldIntent> blocks() {
            var out=new ArrayList<WorldIntent>();
            var along=outward.getClockWise();
            for (int i=0;i<line.size();i++) {
                var c=line.get(i);
                var props=guard ? Map.of(along.getName(),Boolean.toString(i+1<line.size()),
                        along.getOpposite().getName(),Boolean.toString(i>0)) : Map.of("persistent","true");
                out.add(new WorldIntent(new GridPos(c.x(),y,c.z()),BlockSpec.with(material.id(),props),guard?"street.rail":"street.hedge",1));
            }
            return out;
        }
    }
}
