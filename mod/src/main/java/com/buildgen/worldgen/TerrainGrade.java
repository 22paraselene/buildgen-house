package com.buildgen.worldgen;

import com.buildgen.geom.RectInt;
import java.util.Arrays;
import java.util.function.IntBinaryOperator;
import net.minecraft.world.level.ChunkPos;

/** 只保存当前区块 16×16 列的地坪首空格和过渡权重。输入标高须由跨区块共享的规划给出。 */
public final class TerrainGrade {
    // The noise sampler already bounds Y to the dimension. Never fade back into rock above a cut.
    static final int OPEN_SKY=Integer.MAX_VALUE;
    private final double[] target = new double[256];
    private final double[] weights = new double[256];
    private final int x0, z0, depth, clearance;
    private final double gradient;
    private final boolean narrowFill;
    private int[] supportDepth;
    private double[] supportInset;
    private int[] bridgeY;

    TerrainGrade(ChunkPos pos, int depth, int clearance, double gradient) {
        this(pos,depth,clearance,gradient,false);
    }

    TerrainGrade(ChunkPos pos, int depth, int clearance, double gradient, boolean narrowFill) {
        if (depth < 1 || clearance < 1 || !Double.isFinite(gradient) || gradient <= 0)
            throw new IllegalArgumentException("Invalid terrain influence");
        x0 = pos.getMinBlockX();
        z0 = pos.getMinBlockZ();
        this.depth = depth;
        this.clearance = clearance;
        this.gradient = gradient;
        this.narrowFill = narrowFill;
    }

    public TerrainGrade(ChunkPos pos, RectInt footprint, IntBinaryOperator heights, int border,
                        int depth, int clearance, double gradient) {
        this(pos,depth,clearance,gradient);
        if (border < 0) throw new IllegalArgumentException("Negative transition width");
        for (int z = z0; z < z0 + 16; z++) for (int x = x0; x < x0 + 16; x++) {
            int px = Math.clamp(x, footprint.x0(), footprint.x1() - 1);
            int pz = Math.clamp(z, footprint.z0(), footprint.z1() - 1);
            double distance = Math.hypot((double)x - px, (double)z - pz);
            if (distance > border) continue;
            set(x,z,heights.applyAsInt(px, pz),fade(distance / (border + 1.0)));
        }
    }

    void set(int x, int z, double height, double weight) {
        int i = (z - z0) * 16 + x - x0;
        target[i] = height;
        weights[i] = weight;
    }

    void bridge(int x,int z,int deckY) {
        if(bridgeY==null){bridgeY=new int[256];Arrays.fill(bridgeY,Integer.MIN_VALUE);}
        bridgeY[(z-z0)*16+x-x0]=deckY;
    }

    /** Copy the strongest field per column. Village pins win ties, except protected open bridge columns. */
    static TerrainGrade join(ChunkPos pos,TerrainGrade village,TerrainGrade road,java.util.Set<com.buildgen.geom.CellSet.Cell> open) {
        if(village==null && road==null)return null;
        if(village==null && open.isEmpty())return road;
        if(road==null && open.isEmpty())return village;
        var base=village==null?road:village;
        var out=new TerrainGrade(pos,base.depth,base.clearance,base.gradient,base.narrowFill);
        for(var src:new TerrainGrade[]{village,road}) {
            if(src!=null && (src.x0!=out.x0 || src.z0!=out.z0 || src.depth!=base.depth || src.clearance!=base.clearance
                    || src.gradient!=base.gradient || src.narrowFill!=base.narrowFill))
                throw new IllegalArgumentException("Incompatible terrain slices");
        }
        for(int i=0;i<256;i++){
            int x=out.x0+(i&15),z=out.z0+(i>>4);
            if(open.contains(new com.buildgen.geom.CellSet.Cell(x,z))){
                for(var source:new TerrainGrade[]{road,village})if(source!=null && source.bridgeY!=null && source.bridgeY[i]!=Integer.MIN_VALUE){
                    out.bridge(x,z,source.bridgeY[i]);break;
                }
                continue;
            }
            var src=road!=null && (village==null || road.weights[i]>village.weights[i])?road:village;
            if(src==null)continue;
            out.set(x,z,src.target[i],src.weights[i]);
            if(src.supportInset!=null && !Double.isNaN(src.supportInset[i]))
                out.support(x,z,src.supportDepth[i],src.supportInset[i]);
        }
        return out;
    }

    static double fade(double t) {
        return 1.0 - t * t * (3.0 - 2.0 * t);
    }

    void support(int x,int z,int limit,double inset) {
        if (x<x0 || x>=x0+16 || z<z0 || z>=z0+16 || (limit!=0 && limit<depth) || !Double.isFinite(inset))
            throw new IllegalArgumentException("Invalid support column");
        if (supportDepth==null) {
            supportDepth=new int[256];
            supportInset=new double[256];
            Arrays.fill(supportInset,Double.NaN);
        }
        int i=(z-z0)*16+x-x0;
        supportDepth[i]=limit;
        supportInset[i]=inset;
    }

    /** 只用于布置附属的近似标高；沿用同一填方衰减，不重新采噪声。 */
    int estimate(int x,int z,int natural) {
        int i=(z-z0)*16+x-x0;
        double w=weights[i];
        if (narrowFill && target[i]>natural) w=Math.pow(w,8);
        return (int)Math.round(natural+w*(target[i]-natural));
    }

    public double blend(int x, int y, int z, double natural) {
        if (x < x0 || x >= x0+16 || z < z0 || z >= z0+16) return natural;
        int i = (z-z0)*16 + x-x0;
        // Open-air deck: never fill or carve below the walking surface, even on overlapping grades.
        if(bridgeY!=null && bridgeY[i]!=Integer.MIN_VALUE)
            return y<=bridgeY[i]?natural:Math.min(natural,-gradient);
        double weight = weights[i];
        if (weight == 0) return natural;
        // T-1 为实心，T 为空；外半段平滑还原原密度，避免深层洞穴被整列填实。
        double delta = target[i] - 0.5 - y;
        int below = supportDepth==null ? depth : Math.max(depth,supportDepth[i]);
        double t = delta<=0 && clearance==OPEN_SKY ? 0 : Math.abs(delta) / (delta > 0 ? below : clearance);
        if (t >= 1) return natural;
        // 填方比削坡更快退回原密度，避免宽过渡带把低地一起抬到路面。核心权重 1 不变。
        if (narrowFill && delta > 0) {
            weight *= weight;
            weight *= weight;
            weight *= weight;
        }
        double fadeStart = .5;
        if (delta > 0 && supportInset != null && !Double.isNaN(supportInset[i])) {
            // 地基轮廓只限制新增填方，不改正密度的天然岩体。
            if (natural > 0) return natural;
            weight *= FoundationTaper.fillWeight(supportInset[i],delta);
            fadeStart = FoundationTaper.fadeStart(supportDepth[i]);
        }
        if (delta<0 && narrowFill && clearance>=128) {
            // 高处逐步加强过渡带削坡，不能在地面先切穿、屋顶附近又恢复整片山体。
            double rise=Math.min(1,-delta/16);
            weight+=weight*(1-weight)*(2-weight)*(1-fade(rise));
            if (t>.75) weight*=fade(t*4-3);
        } else if (t > fadeStart) weight *= fade((t - fadeStart) / (1 - fadeStart));
        double desired = Math.clamp(delta * gradient, -1.0, 1.0);
        return natural + weight * (desired - natural);
    }
}
