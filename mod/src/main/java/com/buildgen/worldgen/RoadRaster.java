package com.buildgen.worldgen;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.BuildingSite;
import com.buildgen.plan.GridPos;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.world.level.ChunkPos;

/** 水平覆盖；整数 X/Z 表示方块中心。广场原方块不属于道路覆盖。 */
public final class RoadRaster {
    private RoadRaster() {}

    public static final Widths STANDARD = new Widths(3,3,BuildingSite.ROAD_ENTRY_WIDTH);

    public record Widths(int main,int street,int entry) {
        public Widths {
            if (entry<1 || street<entry || main<street) throw new IllegalArgumentException("Invalid road widths");
        }
        boolean trunk(VillageSkeleton.Plan plan,VillageSkeleton.Edge edge) {
            return plan.nodes().get(edge.a()).role()==VillageSkeleton.Role.CENTER
                    || plan.nodes().get(edge.b()).role()==VillageSkeleton.Role.CENTER;
        }
    }

    public record Coverage(CellSet main, CellSet street, CellSet square, Map<Integer,CellSet> entries,
                           CellSet trimmed, CellSet conflicts) {
        public Coverage { entries=Map.copyOf(entries); }
        public CellSet publicSurface() { return main.union(street); }
        public CellSet paving() {
            var all=publicSurface();
            for (var entry:entries.values()) all=all.union(entry);
            return all;
        }
    }

    public static Coverage compile(VillageSkeleton.Plan plan,Widths widths) {
        return raster(plan,widths);
    }

    /** 路面裁切前的覆盖上界；增设入户段可能恢复曾被裁掉的旧路格。 */
    static CellSet uncutRoads(VillageSkeleton.Plan plan,Widths widths) {
        var out=CellSet.builder();
        for (var edge:plan.streets()) {
            int width=widths.trunk(plan,edge)?widths.main:widths.street;
            var path=edge.path();
            for (int i=1;i<path.size();i++) stroke(out,path.get(i-1),path.get(i),width,null);
        }
        for (var plot:plan.plots()) if (plot.request().role()!=VillageSkeleton.Role.CENTER)
            stroke(out,plot.exit(),plot.access(),widths.entry,null);
        return out.build();
    }

    public static Coverage slice(VillageSkeleton.Plan plan,Widths widths,ChunkPos chunk) {
        int x=chunk.getMinBlockX(),z=chunk.getMinBlockZ();
        var clip=CellSet.of(new RectInt(x,x+16,z,z+16));
        var all=compile(plan,widths);
        var entries=new LinkedHashMap<Integer,CellSet>();
        all.entries().forEach((id,cells)->entries.put(id,cells.intersection(clip)));
        return new Coverage(all.main().intersection(clip),all.street().intersection(clip),all.square().intersection(clip),
                entries,all.trimmed().intersection(clip),all.conflicts().intersection(clip));
    }

    private static Coverage raster(VillageSkeleton.Plan plan,Widths widths) {
        var main=CellSet.builder(); var street=CellSet.builder();
        var authored=CellSet.builder();
        for (var plot:plan.plots()) if (publicPlot(plot.request().role()))
            addAuthored(authored,plot.site());
        var publicGround=authored.build();
        var publicBounds=publicGround.bounds().orElse(null);
        var publicConflict=CellSet.builder();
        var service=plan.centerPlot().map(VillageSkeleton.Plot::access).orElse(null);
        for (var edge:plan.streets()) {
            boolean trunk=widths.trunk(plan,edge);
            int width=trunk?widths.main:widths.street;
            var path=edge.path();
            for (int i=1;i<path.size();i++) {
                var a=path.get(i-1); var b=path.get(i);
                stroke(trunk?main:street,a,b,width,null);
                add(publicConflict,publicCrossing(publicGround,publicBounds,a,b,width,trunk?service:null));
            }
        }
        var a=main.build(); var b=street.build().difference(a);
        var all=a.union(b);
        var protectedColumns=CellSet.builder();
        var entries=new LinkedHashMap<Integer,CellSet>();
        for (int i=0;i<plan.plots().size();i++) {
            var plot=plan.plots().get(i);
            var site=plot.site();
            if (!publicPlot(plot.request().role())) {
                add(protectedColumns,site.projection());
                add(protectedColumns,site.opening());
                add(protectedColumns,site.landing());
            }
            if (plot.request().role()!=VillageSkeleton.Role.CENTER) {
                var line=CellSet.builder();
                stroke(line,plot.exit(),plot.access(),widths.entry,null);
                // 圆端帽从门外第一排截断；朝门内的部分是建筑门槛和落脚面。
                var front=CellSet.builder();
                for (var c:line.build()) if (entryDepth(plot,c)>=0) add(front,c.x(),c.z());
                entries.put(i,front.build());
            }
        }
        var buildings=protectedColumns.build();
        add(publicConflict,all.intersection(buildings));
        var excluded=buildings.union(publicGround);
        var privateBuildingColumns=buildings.difference(publicGround);
        a=a.difference(excluded); b=b.difference(excluded);
        var publicRoad=a.union(b);
        var seen=CellSet.of(); var conflicts=CellSet.of();
        for (var entry:entries.entrySet()) {
            var cells=entry.getValue().difference(publicRoad);
            var plot=plan.plots().get(entry.getKey());
            // 斜街裁开圆端帽后，孤立的一格是街道另一侧的残片，不属于门与街之间的接路。
            var tails=CellSet.builder();
            for (var part:cells.components4()) if (part.size()==1) {
                var c=part.iterator().next();
                int fromDoor=Math.abs(c.x()-plot.exit().x())+Math.abs(c.z()-plot.exit().z());
                int fromStreet=Math.abs(c.x()-plot.access().x())+Math.abs(c.z()-plot.access().z());
                if (fromStreet<fromDoor && !part.ring4().intersection(publicRoad).isEmpty()) add(tails,c.x(),c.z());
            }
            cells=cells.difference(tails.build());
            add(publicConflict,cells.intersection(privateBuildingColumns));
            if (publicPlot(plot.request().role()))
                add(publicConflict,publicCrossing(publicGround,publicBounds,plot.exit(),plot.access(),widths.entry,plot.exit()));
            else add(publicConflict,cells.intersection(publicGround));
            cells=cells.difference(excluded);
            conflicts=conflicts.union(cells.intersection(seen));
            seen=seen.union(cells);
            entry.setValue(cells);
        }
        var shared=conflicts;
        if (!shared.isEmpty()) entries.replaceAll((i,cells)->cells.difference(shared));
        return new Coverage(a,b,CellSet.of(),entries,publicConflict.build(),conflicts);
    }

    static boolean publicPlot(VillageSkeleton.Role role) {
        return role==VillageSkeleton.Role.CENTER || role==VillageSkeleton.Role.PUBLIC;
    }

    static CellSet authoredColumns(BuildingSite site) {
        var columns=CellSet.builder();
        addAuthored(columns,site);
        return columns.build();
    }

    private static void addAuthored(CellSet.Builder columns,BuildingSite site) {
        for (var block:site.blocks()) add(columns,block.pos().x(),block.pos().z());
        add(columns,site.projection());
    }

    static CellSet publicCrossing(CellSet authored,GridPos a,GridPos b,int width,GridPos service) {
        return publicCrossing(authored,authored.bounds().orElse(null),a,b,width,service);
    }

    private static CellSet publicCrossing(CellSet authored,RectInt clip,GridPos a,GridPos b,int width,GridPos service) {
        if (clip==null) return CellSet.of();
        var cells=CellSet.builder();
        stroke(cells,a,b,width,clip);
        var overlap=cells.build().intersection(authored);
        if (overlap.isEmpty() || service==null || !service.equals(a) && !service.equals(b)) return overlap;
        // 入口侧圆端帽贴靠原地坪，但中心线和端帽以外的路幅不得深入模板。
        var cap=CellSet.builder(); var line=CellSet.builder();
        stroke(cap,service,service,width,clip);
        stroke(line,a,b,1,clip);
        return overlap.difference(cap.build()).union(line.build().intersection(overlap));
    }

    static int entryDepth(VillageSkeleton.Plot plot,CellSet.Cell cell) {
        var outward=plot.site().outward();
        return (cell.x()-plot.exit().x())*outward.getStepX()+(cell.z()-plot.exit().z())*outward.getStepZ();
    }

    private static void add(CellSet.Builder out,int x,int z) { out.add(new RectInt(x,x+1,z,z+1)); }

    private static void add(CellSet.Builder out,CellSet cells) {
        for (var c:cells) add(out,c.x(),c.z());
    }

    static void stroke(CellSet.Builder out,GridPos a,GridPos b,int width,RectInt clip) {
        if (width<1) throw new IllegalArgumentException("Non-positive road width");
        // 统一端点顺序；偶数宽恰好落在边界的格只取法向一侧，反向绘制不换边。
        if (a.x()>b.x() || a.x()==b.x() && a.z()>b.z()) { var swap=a; a=b; b=swap; }
        int pad=width/2+1;
        var bounds=new RectInt(a.x()-pad,b.x()+pad+1,Math.min(a.z(),b.z())-pad,Math.max(a.z(),b.z())+pad+1);
        if (clip!=null) {
            if (!bounds.intersects(clip)) return;
            bounds=bounds.intersection(clip).orElseThrow();
        }
        int dx=b.x()-a.x(),dz=b.z()-a.z();
        if (width==1) {
            // 比较到下一条 X/Z 格边的参数，角点相等时先迈 X，保证单格路四连通。
            int x=a.x(),z=a.z(),nx=0,nz=0;
            if (bounds.contains(x,z)) add(out,x,z);
            while (x!=b.x() || z!=b.z()) {
                if (z==b.z() || x!=b.x() && (2L*nx+1)*Math.abs(dz)<=(2L*nz+1)*dx) { x++; nx++; }
                else { z+=Integer.signum(dz); nz++; }
                if (bounds.contains(x,z)) add(out,x,z);
            }
            return;
        }
        double len2=(double)dx*dx+(double)dz*dz;
        for (int z=bounds.z0();z<bounds.z1();z++) for (int x=bounds.x0();x<bounds.x1();x++) {
            double u=x-a.x(),v=z-a.z(),dot=u*dx+v*dz,side=dx*v-dz*u;
            double dist=dot<=0 ? u*u+v*v : dot>=len2 ? (u-dx)*(u-dx)+(v-dz)*(v-dz) : side*side/len2;
            double radius2=width*(double)width/4;
            if (dist<radius2 || dist==radius2 && (side>0 || side==0 && (u>0 || u==0 && v>0))) add(out,x,z);
        }
    }
}
