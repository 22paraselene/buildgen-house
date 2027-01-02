package com.buildgen.worldgen;

import com.buildgen.geom.CellSet;
import com.buildgen.plan.StableRandom;
import com.buildgen.seed.SeedResolver;
import com.buildgen.style.PlainsStyleProfile;
import java.util.Collection;
import java.util.List;
import java.util.Objects;

/** 只依赖存档建筑种子和方块坐标，不读取世界或库存。 */
final class CultureRegions {
    static final int SCALE=2048;
    private static final int WARP_SCALE=1536, DETAIL_SCALE=512;
    private static final double WARP_AMPLITUDE=420, DETAIL_AMPLITUDE=70;
    private final long centerSeed,regionSeed,warpX,warpZ,detailX,detailZ;
    private final double phaseX,phaseZ;
    private final List<String> styles;

    /** x/z 是获选文化中心所在的网格坐标，不是世界中的村庄坐标。 */
    record Region(int x,int z,long seed,String styleId) {}

    CultureRegions(long architectureSeed) {
        this(architectureSeed,List.of(PlainsStyleProfile.ID));
    }

    CultureRegions(long architectureSeed,Collection<String> availableStyles) {
        Objects.requireNonNull(availableStyles,"availableStyles");
        styles=availableStyles.stream().distinct().sorted().toList();
        if (styles.isEmpty() || styles.stream().anyMatch(String::isBlank))
            throw new IllegalArgumentException("Expected non-empty style IDs");
        centerSeed=SeedResolver.derive(architectureSeed,"village/culture/centers");
        regionSeed=SeedResolver.derive(architectureSeed,"village/culture/regions");
        warpX=SeedResolver.derive(architectureSeed,"village/culture/warp/x");
        warpZ=SeedResolver.derive(architectureSeed,"village/culture/warp/z");
        detailX=SeedResolver.derive(architectureSeed,"village/culture/warp/detail/x");
        detailZ=SeedResolver.derive(architectureSeed,"village/culture/warp/detail/z");
        var phase=new StableRandom(SeedResolver.derive(architectureSeed,"village/culture/phase"));
        phaseX=phase.nextDouble()*SCALE;
        phaseZ=phase.nextDouble()*SCALE;
    }

    Region at(int blockX,int blockZ) {
        return nearestCenter(blockX+warp(warpX,detailX,blockX,blockZ)-phaseX,
                blockZ+warp(warpZ,detailZ,blockX,blockZ)-phaseZ);
    }

    Region nearestCenter(double x,double z) {
        int gx=(int)Math.floor(x/SCALE), gz=(int)Math.floor(z/SCALE);
        int bestX=gx,bestZ=gz;
        double best=Double.POSITIVE_INFINITY;
        // 每个中心在所属格内。当前中心最远 sqrt(2) 格；五乘五以外的中心至少相隔两格。
        // 按 x、z 升序遍历，仅在距离严格变小时替换，边界同距唯一归属。
        for (int cx=gx-2;cx<=gx+2;cx++) for (int cz=gz-2;cz<=gz+2;cz++) {
            var jitter=new StableRandom(centerSeed^CellSet.columnKey(cx,cz));
            double dx=(cx+jitter.nextDouble())*SCALE-x;
            double dz=(cz+jitter.nextDouble())*SCALE-z;
            double distance=dx*dx+dz*dz;
            if (distance<best) { best=distance; bestX=cx; bestZ=cz; }
        }
        long seed=new StableRandom(regionSeed^CellSet.columnKey(bestX,bestZ)).nextLong();
        return new Region(bestX,bestZ,seed,new StableRandom(seed).pick(styles));
    }

    private static double warp(long coarse,long detail,int x,int z) {
        return WARP_AMPLITUDE*noise(coarse,x,z,WARP_SCALE)+DETAIL_AMPLITUDE*noise(detail,x,z,DETAIL_SCALE);
    }

    private static double noise(long seed,int x,int z,int scale) {
        int ix=Math.floorDiv(x,scale), iz=Math.floorDiv(z,scale);
        double tx=smooth(Math.floorMod(x,scale)/(double)scale);
        double tz=smooth(Math.floorMod(z,scale)/(double)scale);
        return blend(blend(sample(seed,ix,iz),sample(seed,ix+1,iz),tx),
                blend(sample(seed,ix,iz+1),sample(seed,ix+1,iz+1),tx),tz);
    }

    private static double sample(long seed,int x,int z) {
        return 2*new StableRandom(seed^CellSet.columnKey(x,z)).nextDouble()-1;
    }

    private static double smooth(double t) { return t*t*(3-2*t); }
    private static double blend(double a,double b,double t) { return a+(b-a)*t; }
}
