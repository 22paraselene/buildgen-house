package com.buildgen.worldgen;

import com.buildgen.geom.RectInt;
import java.util.function.IntBinaryOperator;
import net.minecraft.world.level.ChunkPos;

/** 只保存当前区块 16×16 列的地坪首空格和过渡权重。输入标高须由跨区块共享的规划给出。 */
public final class TerrainGrade {
    private final double[] target = new double[256];
    private final double[] weights = new double[256];
    private final int x0, z0, depth, clearance;
    private final double gradient;
    private final boolean narrowFill;
    private double[] upper;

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

    static double fade(double t) {
        return 1.0 - t * t * (3.0 - 2.0 * t);
    }

    // 地坪上半段才开始衰减：建筑顶端仍须在满权段内，外缘平滑退回常规道路净高。
    void reserveRoof(RectInt bounds,int roof,int radius) {
        if (x0>=bounds.x1()+radius || x0+16<=bounds.x0()-radius || z0>=bounds.z1()+radius || z0+16<=bounds.z0()-radius) return;
        for (int z=z0;z<z0+16;z++) for (int x=x0;x<x0+16;x++) {
            int i=(z-z0)*16+x-x0;
            if (weights[i]==0) continue;
            double d=Math.hypot(x-Math.clamp(x,bounds.x0(),bounds.x1()-1),z-Math.clamp(z,bounds.z0(),bounds.z1()-1));
            if (d>=radius) continue;
            double extra=2*(roof+1-target[i])-clearance;
            if (extra<=0) continue;
            if (upper==null) upper=new double[256];
            upper[i]=Math.max(upper[i],extra*fade(d/radius));
        }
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
        double weight = weights[i];
        if (weight == 0) return natural;
        // T-1 为实心，T 为空；外半段平滑还原原密度，避免深层洞穴被整列填实。
        double delta = target[i] - 0.5 - y;
        double t = Math.abs(delta) / (delta > 0 ? depth : clearance+(upper==null ? 0 : upper[i]));
        if (t >= 1) return natural;
        // 填方比削坡更快退回原密度，避免宽过渡带把低地一起抬到路面。核心权重 1 不变。
        if (narrowFill && delta > 0) {
            weight *= weight;
            weight *= weight;
            weight *= weight;
        }
        if (t > 0.5) weight *= fade(t * 2 - 1);
        double desired = Math.clamp(delta * gradient, -1.0, 1.0);
        return natural + weight * (desired - natural);
    }
}
