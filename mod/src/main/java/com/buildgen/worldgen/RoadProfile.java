package com.buildgen.worldgen;

import com.buildgen.geom.CellSet;
import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.GridPos;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.Direction;

/** 单段纵断面。端点为整格行走高度，沿低端到高端统一排坡；不依赖广场外框或模板门数。 */
public final class RoadProfile {
    private RoadProfile() {}
    public enum Mode { EVEN_STAIRS, GROUPED_STAIRS, SLABS, MIXED }
    public enum Surface { FULL, SLAB, STAIR }
    @FunctionalInterface public interface Grade { double height(int x,int z); }
    public record Materials(String full,String slab,String stair) {}
    public record Tile(int blockY,Surface surface,Direction rise) {
        public BlockSpec spec(Materials materials) {
            return switch (surface) {
                case FULL -> BlockSpec.of(materials.full);
                case SLAB -> BlockSpec.slab(materials.slab,false);
                case STAIR -> BlockSpec.stair(materials.stair,rise,false);
            };
        }
    }
    public record Port(GridPos at,int dx,int dz,int width) {}

    /** 每条实际相邻边交付一个朝外向量；节点模板由调用方决定，不从蓝图形状推断开口。 */
    public static List<Port> ports(VillageSkeleton.Plan plan,int node,RoadRaster.Widths widths) {
        var at=plan.nodes().get(node).point();
        var ports=new ArrayList<Port>();
        for (var edge:plan.streets()) {
            if (edge.a()!=node && edge.b()!=node) continue;
            var path=edge.path();
            var next=path.get(edge.a()==node ? 1 : path.size()-2);
            boolean main=widths.trunk(plan,edge);
            ports.add(new Port(at,next.x()-at.x(),next.z()-at.z(),main ? widths.main() : widths.street()));
        }
        return List.copyOf(ports);
    }
    public record Section(Port low,Port high,boolean axialFallback,List<Integer> halfLevels,Map<CellSet.Cell,Tile> tiles) {
        public Section { halfLevels=List.copyOf(halfLevels); tiles=Map.copyOf(tiles); }
    }

    /** 只读既有插值坡面；无可行纵断面时返回空，不移动路口。 */
    public static Optional<Section> compile(GridPos a,GridPos b,int width,Mode mode,Grade grade) {
        return compile(a,b,width,mode,grade,Map.of());
    }

    /** 固定标高约束施加在原栅格的纵轴上，不能用取整后的接街坐标切改中心线。 */
    static Optional<Section> compile(GridPos a,GridPos b,int width,Mode mode,Grade grade,Map<CellSet.Cell,Integer> flats) {
        if (a.y()>b.y() || a.y()==b.y() && (a.x()>b.x() || a.x()==b.x() && a.z()>b.z())) {
            var swap=a; a=b; b=swap;
        }
        int dx=b.x()-a.x(),dz=b.z()-a.z(),rise=b.y()-a.y();
        int major=Math.max(Math.abs(dx),Math.abs(dz));
        if (major==0 || width<1) throw new IllegalArgumentException("Invalid segment");
        boolean diagonal=dx!=0 && dz!=0;
        double norm=(double)dx*dx+(double)dz*dz;
        // 相邻四方向的投影步长≤1，半格级差沿全路宽成立。圆端帽全部落在水平平台。
        int projected=(int)Math.floor(norm/major);
        int pad=diagonal ? (int)Math.ceil(Math.sqrt(norm)/major*width*.5) : Math.max(1,width/2);
        boolean fallback=diagonal && rise>0 && (mode==Mode.EVEN_STAIRS || mode==Mode.GROUPED_STAIRS || 2*rise>projected-2*pad);
        if (fallback && mode==Mode.SLABS) return Optional.empty();
        if (!fallback) {
            var section=fit(a,b,width,mode,grade,flats,projected,pad,diagonal ? pad : width/2+1,false);
            if (section.isPresent() || flats.isEmpty() || !diagonal || mode!=Mode.MIXED) return section;
        }
        return fit(a,b,width,mode,grade,flats,major,Math.max(1,width/2),width/2+1,true);
    }

    private static Optional<Section> fit(GridPos a,GridPos b,int width,Mode mode,Grade grade,
                                        Map<CellSet.Cell,Integer> flats,int steps,int pad,int endPad,boolean axial) {
        var section=section(a,b,width,mode,grade,flats,steps,pad,endPad,axial);
        if (section.isPresent() || flats.isEmpty()) return section;
        // 接缝约束不减，只回收不属于共享平台的标准端部余量。
        return section(a,b,width,mode,grade,flats,steps,0,0,axial);
    }

    private static Optional<Section> section(GridPos a,GridPos b,int width,Mode mode,Grade grade,
                                            Map<CellSet.Cell,Integer> flats,int steps,int pad,int endPad,boolean fallback) {
        int dx=b.x()-a.x(),dz=b.z()-a.z(),rise=b.y()-a.y();
        boolean alongX=Math.abs(dx)>=Math.abs(dz), diagonal=dx!=0 && dz!=0;
        // 末级楼梯有半块处于低侧，不能占用高端圆帽内的第一列。半砖没有此限制。
        if (mode==Mode.SLABS) endPad=pad;
        if (rise>0 && rise>steps-pad-endPad) return Optional.empty();
        var fixed=new Integer[steps+1];
        for (var flat:flats.entrySet()) {
            int i=station(a,b,flat.getKey(),steps,fallback),y=flat.getValue();
            if (y<a.y() || y>b.y() || fixed[i]!=null && fixed[i]!=y || i==0 && y!=a.y()) return Optional.empty();
            fixed[i]=y;
        }
        var levels=solve(a,b,steps,pad,endPad,mode,diagonal && !fallback,grade,fixed);
        if (levels.isEmpty()) return Optional.empty();
        var mask=CellSet.builder();
        RoadRaster.stroke(mask,a,b,width,null);
        var tiles=new LinkedHashMap<CellSet.Cell,Tile>();
        var facing=Direction.fromDelta(alongX?Integer.signum(dx):0,0,alongX?0:Integer.signum(dz));
        for (var cell:mask.build()) {
            int i=station(a,b,cell,steps,fallback);
            int h=levels.get(i);
            // 楼梯占上一级所在列，厚边顶面等于该列标高，前一列即使是半砖也不会叠出整格断差。
            boolean stair=i>0 && levels.get(i-1)==h-2;
            int y=Math.floorDiv(h,2);
            tiles.put(cell,stair ? new Tile(y-1,Surface.STAIR,facing) : (h&1)==1 ? new Tile(y,Surface.SLAB,null)
                    : new Tile(y-1,Surface.FULL,null));
        }
        return Optional.of(new Section(new Port(a,dx,dz,width),new Port(b,-dx,-dz,width),fallback,levels,tiles));
    }

    private static int station(GridPos a,GridPos b,CellSet.Cell cell,int steps,boolean axial) {
        int dx=b.x()-a.x(),dz=b.z()-a.z(),x=cell.x()-a.x(),z=cell.z()-a.z();
        long norm=(long)dx*dx+(long)dz*dz;
        long i=axial ? (Math.abs(dx)>=Math.abs(dz) ? x*Integer.signum(dx) : z*Integer.signum(dz))
                : Math.floorDiv(((long)x*dx+(long)z*dz)*steps+norm/2,norm);
        return Math.clamp(i,0,steps);
    }

    // 动态规划只沿纵轴。整级楼梯须从整格起步；地形误差相近时，混合模式偏好半级。
    private static List<Integer> solve(GridPos a,GridPos b,int steps,int pad,int endPad,Mode mode,boolean projected,
                                       Grade grade,Integer[] fixed) {
        int total=2*(b.y()-a.y());
        if (total==0) return java.util.Collections.nCopies(steps+1,2*a.y());
        if (mode==Mode.SLABS && total>steps-pad-endPad) return List.of();
        double[] prev=new double[total+1];
        java.util.Arrays.fill(prev,Double.POSITIVE_INFINITY); prev[0]=0;
        byte[][] back=new byte[steps+1][total+1];
        for (int i=1;i<=steps;i++) {
            double t=(double)i/steps;
            double uniform=total*Math.clamp((double)(i-pad)/(steps-pad-endPad),0,1);
            double target=uniform;
            if (mode==Mode.GROUPED_STAIRS || mode==Mode.MIXED) {
                int x=a.x()+(int)Math.round((b.x()-a.x())*t),z=a.z()+(int)Math.round((b.z()-a.z())*t);
                target=2*(grade.height(x,z)-a.y());
                if (!Double.isFinite(target)) throw new IllegalArgumentException("Non-finite reference height");
            }
            double[] next=new double[total+1]; java.util.Arrays.fill(next,Double.POSITIVE_INFINITY);
            int max=i<=pad || i>steps-endPad ? 0 : mode==Mode.SLABS || projected ? 1 : 2;
            for (int h=0;h<=total;h++) for (int d=0;d<=Math.min(h,max);d++) {
                if (fixed[i]!=null && (h!=2*(fixed[i]-a.y()) || d==2)) continue;
                if (d==2 && (h&1)!=0 || d==1 && (mode==Mode.EVEN_STAIRS || mode==Mode.GROUPED_STAIRS)) continue;
                double cost=prev[h-d]+(h-target)*(h-target)+(mode==Mode.MIXED && d==2 ? 2 : 0);
                if (cost<next[h]) { next[h]=cost; back[i][h]=(byte)d; }
            }
            prev=next;
        }
        if (!Double.isFinite(prev[total])) return List.of();
        var result=new ArrayList<Integer>(steps+1);
        for (int i=steps,h=total;i>=0;i--) { result.add(2*a.y()+h); h-=back[i][h]; }
        return result.reversed();
    }
}
