package com.buildgen.worldgen;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.CellSet.Cell;
import com.buildgen.geom.Side;
import com.buildgen.plan.GridPos;
import com.buildgen.worldgen.RoadProfile.Tile;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 在原有骨架与覆盖内编译路面；广场格只表示标高交接，不是模板的施工格。 */
public final class RoadNetwork {
    private RoadNetwork() {}

    public record Result(Map<Cell,Tile> tiles,List<String> issues) {
        public Result { tiles=Map.copyOf(tiles); issues=List.copyOf(issues); }
    }

    public static Result compile(VillageSkeleton.Plan plan,RoadRaster.Widths widths,RoadProfile.Grade grade) {
        var raster=RoadRaster.compile(plan,widths);
        var streets=raster.publicSurface().union(raster.square());
        var target=raster.paving().union(raster.square());
        var issues=new ArrayList<String>();
        if (!raster.trimmed().isEmpty() || !raster.conflicts().isEmpty())
            issues.add("Road footprint conflict: clipped="+raster.trimmed().size()+", shared entries="+raster.conflicts().size());
        var pieces=new ArrayList<Piece>();
        var owners=new LinkedHashMap<Cell,List<Piece>>();
        var anchors=new LinkedHashMap<Cell,Integer>();
        for (var edge:plan.streets()) {
            var path=edge.path();
            int width=widths.trunk(plan,edge) ? widths.main() : widths.street();
            for (int i=1;i<path.size();i++) {
                var a=path.get(i-1); var b=path.get(i);
                var piece=new Piece("street "+edge.a()+"–"+edge.b()+"/"+i,a,b,width,streets);
                pieces.add(piece);
                for (var c:piece.output) owners.computeIfAbsent(c,key->new ArrayList<>()).add(piece);
                anchor(anchors,issues,target,a,piece.label);
                anchor(anchors,issues,target,b,piece.label);
            }
        }
        for (var node:plan.nodes()) anchor(anchors,issues,target,node.point(),node.id());
        // 同一节点的搭接格与独占区之间的贴边均留平，不能依赖哪条街先写。
        for (var cell:owners.entrySet()) {
            var c=cell.getKey(); var here=cell.getValue();
            for (int i=0;i<here.size();i++) for (int j=0;j<i;j++) joint(here.get(i),c,here.get(j),c);
            for (var side:List.of(Side.EAST,Side.SOUTH)) {
                var q=neighbor(c,side); var there=owners.get(q);
                if (there==null || here.stream().anyMatch(there::contains)) continue;
                for (var a:here) for (var b:there) joint(a,c,b,q);
            }
        }

        for (int i=0;i<plan.plots().size();i++) {
            var plot=plan.plots().get(i);
            if (plot.request().role()==VillageSkeleton.Role.CENTER) continue;
            var exit=plot.exit(); var access=plot.access();
            var label="entry "+plot.request().id()+"/"+i;
            anchor(anchors,issues,streets,access,label+" access");
            var piece=new Piece(label,exit,access,widths.entry(),raster.entries().get(i));
            anchor(anchors,issues,piece.output,exit,label+" exit");
            for (var c:piece.output) if (RoadRaster.entryDepth(plot,c)==0) piece.pin(c,exit.y());
            pieces.add(piece);
            var mouth=piece.output.ring4().intersection(streets);
            if (!piece.output.isConnected() || (!piece.output.isEmpty() && mouth.isEmpty()))
                issues.add(label+": disconnected after raster clipping");
            // 固定街边接缝，不只固定近似中心线上的 access 一格。
            for (var c:mouth) {
                for (var street:owners.get(c)) street.pin(c,access.y());
                if (piece.mask.contains(c.x(),c.z())) piece.pin(c,access.y());
            }
        }

        var tiles=new LinkedHashMap<Cell,Tile>();
        for (var c:anchors.entrySet()) tiles.put(c.getKey(),full(c.getValue()));
        var incompatible=new LinkedHashMap<Cell,String>();
        for (var piece:pieces) {
            for (var c:piece.output) {
                var y=anchors.get(c);
                if (y!=null) piece.pin(c,y);
            }
            if (piece.conflict!=null) {
                issues.add(piece.label+": conflicting landing heights at "+piece.conflict);
                continue;
            }
            if (piece.output.isEmpty()) continue;
            var section=RoadProfile.compile(piece.a,piece.b,piece.width,RoadProfile.Mode.MIXED,grade,piece.flats);
            if (section.isEmpty()) {
                var blend=piece.halfStepTransition();
                if (!blend.isEmpty()) {
                    blend.forEach((c,tile)->{
                        var prior=tiles.putIfAbsent(c,tile);
                        if (prior!=null && !prior.equals(tile)) incompatible.putIfAbsent(c,piece.label);
                    });
                    continue;
                }
                issues.add(piece.label+": insufficient run between fixed landings "+piece.a+" -> "+piece.b
                        +" (width="+piece.width+", fixed cells="+piece.flats.size()+")");
                continue;
            }
            for (var c:piece.output) {
                var tile=section.get().tiles().get(c);
                if (tile==null) throw new IllegalStateException("Profile omitted raster cell "+c);
                var prior=tiles.putIfAbsent(c,tile);
                if (prior!=null && !prior.equals(tile)) incompatible.putIfAbsent(c,piece.label);
            }
        }
        if (!incompatible.isEmpty()) {
            var first=incompatible.entrySet().iterator().next();
            issues.add("Incompatible overlapping tiles: "+incompatible.size()+", first "+first.getKey()+" on "+first.getValue());
            for (var c:incompatible.keySet()) if (!anchors.containsKey(c)) tiles.remove(c);
        }
        checkSeams(target,tiles,issues);
        return new Result(tiles,issues);
    }

    private static final class Piece {
        final String label;
        final GridPos a,b;
        final int width;
        final CellSet mask,output;
        final Map<Cell,Integer> flats=new LinkedHashMap<>();
        Cell conflict;

        Piece(String label,GridPos a,GridPos b,int width,CellSet allowed) {
            this.label=label; this.a=a; this.b=b; this.width=width;
            var cells=CellSet.builder(); RoadRaster.stroke(cells,a,b,width,null);
            mask=cells.build(); output=mask.intersection(allowed);
        }

        void pin(Cell c,int y) {
            var old=flats.putIfAbsent(c,y);
            if (old!=null && old!=y && conflict==null) conflict=c;
        }

        // 短斜段的同一投影站可能同时触及两个平台。以每格半级的距离包络限制横坡，仅在原覆盖内插值。
        Map<Cell,Tile> halfStepTransition() {
            if (a.x()==b.x() || a.z()==b.z() || flats.isEmpty()) return Map.of();
            var result=new LinkedHashMap<Cell,Tile>();
            long dx=b.x()-a.x(),dz=b.z()-a.z(),norm=dx*dx+dz*dz;
            for (var c:output) {
                int lo=2*Math.min(a.y(),b.y()),hi=2*Math.max(a.y(),b.y());
                for (var pin:flats.entrySet()) {
                    var q=pin.getKey();
                    int distance=Math.abs(q.x()-c.x())+Math.abs(q.z()-c.z());
                    lo=Math.max(lo,2*pin.getValue()-distance);
                    hi=Math.min(hi,2*pin.getValue()+distance);
                    if (lo>hi) return Map.of();
                }
                long dot=(c.x()-a.x())*dx+(c.z()-a.z())*dz;
                int h=Math.clamp(2L*a.y()+Math.floorDiv(2L*(b.y()-a.y())*dot+norm/2,norm),lo,hi);
                result.put(c,(h&1)==0?full(h/2):new Tile(Math.floorDiv(h,2),RoadProfile.Surface.SLAB,null));
            }
            return result;
        }

    }

    private static void joint(Piece a,Cell c,Piece b,Cell q) {
        for (var p:List.of(a.a,a.b)) if (p.equals(b.a) || p.equals(b.b)) {
            a.pin(c,p.y()); b.pin(q,p.y());
        }
    }

    private static void anchor(Map<Cell,Integer> anchors,List<String> issues,CellSet mask,GridPos at,String label) {
        var c=new Cell(at.x(),at.z());
        if (!mask.contains(c.x(),c.z())) issues.add(label+": fixed landing outside coverage at "+at);
        else lock(anchors,issues,c,at.y(),label);
    }

    private static void lock(Map<Cell,Integer> anchors,List<String> issues,Cell c,int y,String label) {
        var prior=anchors.putIfAbsent(c,y);
        if (prior!=null && prior!=y) issues.add(label+": conflicting fixed landing at "+c+" ("+prior+" / "+y+")");
    }

    private static Tile full(int y) { return new Tile(y-1,RoadProfile.Surface.FULL,null); }

    private static Cell neighbor(Cell c,Side side) { return new Cell(c.x()+side.dx(),c.z()+side.dz()); }

    /** 每条方格邻边检查两个半格，不用楼梯厚边高度替代另一半。 */
    private static void checkSeams(CellSet target,Map<Cell,Tile> tiles,List<String> issues) {
        int cliffs=0; String first=null;
        for (var c:target) {
            var a=tiles.get(c);
            if (a==null) continue;
            for (var side:List.of(Side.EAST,Side.SOUTH)) {
                var q=neighbor(c,side); var b=tiles.get(q);
                if (b==null) continue;
                boolean east=side==Side.EAST;
                for (int i=0;i<=1;i++) {
                    int h=half(a,east?1:i,east?i:1),k=half(b,east?0:i,east?i:0);
                    if (Math.abs(h-k)<=1) continue;
                    cliffs++;
                    if (first==null) first=c+" -> "+q+" ("+h+" / "+k+" half blocks)";
                }
            }
        }
        if (cliffs>0) issues.add("Unwalkable half-cell edges: "+cliffs+", first "+first);
        if (tiles.size()!=target.size()) issues.add("Missing road coverage: "+(target.size()-tiles.size())+" cells");
        if (!target.isConnected()) issues.add("Road coverage disconnected after raster clipping");
    }

    private static int half(Tile tile,int x,int z) {
        return tile.blockY()*2+switch (tile.surface()) {
            case FULL -> 2;
            case SLAB -> 1;
            case STAIR -> (2*x-1)*tile.rise().getStepX()+(2*z-1)*tile.rise().getStepZ()>0 ? 2 : 1;
        };
    }
}
