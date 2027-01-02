package com.buildgen.worldgen;

import net.minecraft.core.QuartPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.RandomState;

/**
 * 道路估高和严格对照共用原版密度函数；只有道路入口按自顶向下的顺序寻找最高正密度格点。
 *
 * 只处理落在噪声水平格点（cellWidth 的整数倍）上的列：普通主世界生产坐标 48n+24、16n+8 都满足该条件，
 * 插值权重集中在同列单点，不读任何零权重横向邻列；非格点列不读取邻列，直接回退原坐标精确入口。
 * 格点间薄层与高海拔水体可能漏判；求根精度不是与原版床面的误差上界。
 */
final class DensityHeightSampler {
    /** 原版 NoiseChunk 初步地表使用的初始密度阈值；只用于选高度格，不把其返回值当地表。 */
    private static final double PRELIMINARY_SOLID_THRESHOLD = 0.390625;
    /** 估计顶面下方需出现原始终值密度为正的窗口，用于识别逐格噪声把顶面削低造成的虚高。 */
    static final int TOP_CONFIRM_WINDOW = 3;
    /** 估计顶面上方排查浮动密度块的窗口，用于识别跨格薄层/悬崖。 */
    static final int POCKET_GUARD = 10;
    /** 代理在含根高度格的上下边界处密度偏离：过浅的边界转折无法排除含水层压力把固体顶面抬高。 */
    static final double LOWER_BOUNDARY_MIN = 0.02;
    static final double UPPER_BOUNDARY_MAX = -0.06;

    /** 回退原因；NONE 才表示采用了近似估计。 */
    enum Fallback {
        NONE, UNSUPPORTED_GENERATOR, NON_ALIGNED, PRELIMINARY_MISSING, INITIAL_DISAGREES, NEVER_NEGATIVE,
        LOW_OR_SEA, THIN_DENSITY_MARGIN, TOP_NOT_CONFIRMED, POCKET_ABOVE, INVALID_COLUMN, BIOME_UNSTABLE
    }

    /**
     * floorY 是代理函数在所在格内最高正密度整数 Y 加一；bracketWidth 是原始高度格高，binarySteps 是格内二分数。
     * 这些字段只说明二分区间，不给出对原版真实高度的误差上界。
     */
    record Estimate(int floorY, Fallback fallback, int bracketWidth, int binarySteps) {
        boolean estimated() { return fallback == Fallback.NONE; }
    }

    private final DensityFunction preliminary;
    private final DensityFunction surface;
    private final NoiseSettings settings;
    private final int minY, top, seaLevel, cellWidth, cellHeight;
    private static final int WINDOW_CELLS=4;
    private final boolean localWindow;

    DensityHeightSampler(NoiseBasedChunkGenerator generator, RandomState state, LevelHeightAccessor heights) {
        this(generator,state,heights,true);
    }

    DensityHeightSampler(NoiseBasedChunkGenerator generator, RandomState state, LevelHeightAccessor heights,boolean localWindow) {
        this.localWindow=localWindow;
        var value = generator.generatorSettings().value();
        settings = value.noiseSettings().clampToHeightAccessor(heights);
        preliminary = state.router().initialDensityWithoutJaggedness();
        surface = state.router().finalDensity();
        minY = settings.minY();
        top = minY + settings.height();
        seaLevel = value.seaLevel();
        cellWidth = settings.getCellWidth();
        cellHeight = settings.getCellHeight();
    }

    // Road lattice only. An upper solid band can be separated from the preliminary surface by a cave.
    int roadFloor(int x,int z) {
        if (cellWidth<=0 || cellHeight<=0 || Math.floorMod(x,cellWidth)!=0 || Math.floorMod(z,cellWidth)!=0) return minY;
        int hint=top;
        while(hint>=minY && preliminary.compute(new DensityFunction.SinglePointContext(x,hint,z))<=PRELIMINARY_SOLID_THRESHOLD)
            hint-=cellHeight;
        if(hint<minY)return minY;
        double base=at(x,hint,z);
        if(!(base>0))return minY;
        // A positive window ceiling cannot bracket the surface. Return the invalid sentinel for same-column fallback.
        int limit=localWindow?Math.min(top,hint+WINDOW_CELLS*cellHeight):top;
        double above=localWindow&&limit<top?at(x,limit,z):Double.NaN;
        if(above>0)return minY;
        for(int y=localWindow?limit-cellHeight:top;y>=hint;y-=cellHeight){
            double value=y==hint?base:at(x,y,z);
            if(value>0){
                if(!Double.isFinite(above))return minY;
                double a=unsqueeze(value), b=unsqueeze(above);
                int floor=(int)Math.ceil(y+cellHeight*a/(a-b));
                return floor<seaLevel?minY:floor;
            }
            above=value;
        }
        return minY;
    }

    // Invert the monotone portion only. The common factor 0.64 cancels in the root fraction.
    // Saturation and the separate cave minimum make this an estimate, not a vanilla column.
    private static double unsqueeze(double value){
        if(Math.abs(value)>=11.0/24.0)return Math.copySign(1.0,value);
        double lo=-1,hi=1;
        for(int i=0;i<40;i++){
            double mid=(lo+hi)*0.5;
            if(mid/2-mid*mid*mid/24<value)lo=mid;else hi=mid;
        }
        return (lo+hi)*0.5;
    }

    Estimate estimate(int x, int z) {
        // 只有落在噪声格四角网格点上的列能用单点垂直读数等价代替双线性插值；其余坐标不读邻列，直接回退。
        if (Math.floorMod(x, cellWidth) != 0 || Math.floorMod(z, cellWidth) != 0) {
            return new Estimate(minY, Fallback.NON_ALIGNED, cellHeight, 0);
        }
        if (cellHeight <= 0 || top <= minY) return new Estimate(minY, Fallback.PRELIMINARY_MISSING, 0, 0);
        int y0 = top;
        for (; y0 >= minY; y0 -= cellHeight) {
            if (preliminary.compute(new DensityFunction.SinglePointContext(x, y0, z)) > PRELIMINARY_SOLID_THRESHOLD) break;
        }
        if (y0 < minY) return new Estimate(minY, Fallback.PRELIMINARY_MISSING, 0, 0);
        double lower = at(x, y0, z);
        if (!(lower > 0.0)) return new Estimate(y0, Fallback.INITIAL_DISAGREES, cellHeight, 0);
        double upper = Double.NaN;
        int upperY = Integer.MIN_VALUE;
        for (int y = y0 + cellHeight; y <= top; y += cellHeight) {
            double value = at(x, y, z);
            if (!(value > 0.0)) { upper = value; upperY = y; break; }
            lower = value;
        }
        if (upperY == Integer.MIN_VALUE) return new Estimate(top, Fallback.NEVER_NEGATIVE, cellHeight, 0);
        // 代理在同一高度格内随 Y 线性；对整数 Y 二分只收敛代理的区间，不消除代理与原版状态之间的偏差。
        int bottom = upperY - cellHeight;
        int lo = bottom, hi = upperY - 1, best = bottom, steps = 0;
        while (lo <= hi) {
            steps++;
            int mid = midpoint(lo, hi);
            double value = lower + (upper - lower) * (double) (mid - bottom) / cellHeight;
            if (value > 0.0) { best = mid; lo = mid + 1; } else hi = mid - 1;
        }
        int floor = best + 1;
        if (floor < seaLevel) return new Estimate(floor, Fallback.LOW_OR_SEA, cellHeight, steps);
        if (lower < LOWER_BOUNDARY_MIN || upper > UPPER_BOUNDARY_MAX) {
            return new Estimate(floor, Fallback.THIN_DENSITY_MARGIN, cellHeight, steps);
        }
        boolean confirmed = false;
        for (int i = 0; i < TOP_CONFIRM_WINDOW; i++) {
            int y = floor - 1 - i;
            if (y < minY) break;
            if (surface.compute(new DensityFunction.SinglePointContext(x, y, z)) > 0.0) { confirmed = true; break; }
        }
        if (!confirmed) return new Estimate(floor, Fallback.TOP_NOT_CONFIRMED, cellHeight, steps);
        int limit = Math.min(top, floor + POCKET_GUARD);
        for (int y = floor + 1; y <= limit; y++) {
            if (surface.compute(new DensityFunction.SinglePointContext(x, y, z)) > 0.0) {
                return new Estimate(floor, Fallback.POCKET_ABOVE, cellHeight, steps);
            }
        }
        return new Estimate(floor, Fallback.NONE, cellHeight, steps);
    }

    /** Y 可为负；用区间宽度（非负）求中点，避免 (lo+hi)>>>1 对负和产生巨大正数而越界或死循环。 */
    static int midpoint(int lo, int hi) {
        return lo + ((hi - lo) >>> 1);
    }

    /** 对齐列的插值权重全在该列，原版终值密度的格顶面值就是同列单点读数。 */
    private double at(int x, int y, int z) {
        return surface.compute(new DensityFunction.SinglePointContext(x, y, z));
    }
}
