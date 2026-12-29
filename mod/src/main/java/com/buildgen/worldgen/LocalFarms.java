package com.buildgen.worldgen;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.CellSet.Cell;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToIntFunction;
import net.minecraft.world.level.ChunkPos;

/** 以当前块的天然表面落实村级田界，不重新分田或选入口。 */
final class LocalFarms {
    private LocalFarms() {}

    /** {@code surface} 返回有完整表土及下一格承托的列首空格，不可用列返回 MIN_VALUE。 */
    static List<FarmPlots.Field> fit(List<FarmPlots.Field> planned, ChunkPos pos, ToIntFunction<Cell> surface) {
        var result = new ArrayList<FarmPlots.Field>(planned.size());
        var chunk = CellSet.of(new RectInt(pos.getMinBlockX(), pos.getMaxBlockX() + 1,
                pos.getMinBlockZ(), pos.getMaxBlockZ() + 1));
        for (var field : planned) result.add(fit(field, chunk, surface));
        return List.copyOf(result);
    }

    private static FarmPlots.Field fit(FarmPlots.Field field, CellSet chunk, ToIntFunction<Cell> surface) {
        var available = new LinkedHashMap<Cell, Integer>();
        var growing = CellSet.builder();
        var interior = CellSet.builder();
        var fence = new LinkedHashSet<Cell>();
        var paths = new LinkedHashSet<Cell>();
        var bins = new LinkedHashSet<Cell>();
        var lane = entryLane(field);
        for (var cell : chunk) {
            if (!field.heights().containsKey(cell)) continue;
            int y = surface.applyAsInt(cell);
            if (y == Integer.MIN_VALUE) continue;
            available.put(cell, y);
            if (field.fence().contains(cell)) {
                fence.add(cell);
                continue;
            }
            if (!cell.equals(field.entrance())) interior.add(FarmPlots.column(cell));
            if (field.composters().contains(cell)) bins.add(cell);
            else if (lane.contains(cell)) paths.add(cell);
            else growing.add(FarmPlots.column(cell));
        }

        var sowable = growing.build();
        var usable = interior.build();
        ToIntFunction<Cell> height = c -> available.getOrDefault(c, Integer.MIN_VALUE);
        var wells = new HashMap<Cell, Set<Cell>>();
        for (var cell : sowable) {
            // 完整八邻留在本块及田界内；水高处的侧壁依赖真实下层，不补方块。
            if (FarmPlots.canHoldWater(cell, usable, height)) {
                var coverage = FarmPlots.wettedBy(cell, sowable, height);
                coverage.remove(cell);
                if (!coverage.isEmpty()) wells.put(cell, coverage);
            }
        }

        var water = new LinkedHashSet<Cell>();
        var wet = new HashSet<Cell>();
        for (var cell : sowable) {
            if (field.water().contains(cell) && wells.containsKey(cell) && FarmPlots.clearOfWells(cell, water)) {
                water.add(cell);
                wet.addAll(wells.get(cell));
            }
        }
        for (var cell : sowable) {
            if (wet.contains(cell) || water.contains(cell)) continue;
            var well = FarmPlots.nearbyWell(cell, wells, water, wet);
            if (well != null) {
                water.add(well);
                wet.addAll(wells.get(well));
            }
        }
        var crops = new LinkedHashSet<Cell>();
        for (var cell : sowable) if (wet.contains(cell) && !water.contains(cell)) crops.add(cell);
        available.keySet().removeIf(c -> !crops.contains(c) && !water.contains(c) && !fence.contains(c)
                && !paths.contains(c) && !bins.contains(c));
        return new FarmPlots.Field(field.y(), Collections.unmodifiableSet(crops), Collections.unmodifiableSet(water),
                Collections.unmodifiableSet(fence), Collections.unmodifiableSet(paths), field.entrance(),
                Collections.unmodifiableSet(bins), Collections.unmodifiableMap(available));
    }

    private static Set<Cell> entryLane(FarmPlots.Field field) {
        // 全村计划把干地和入口通道都编码成 path；这里只铺入口向内的直线通道。
        var entrance = field.entrance();
        var lane = new HashSet<Cell>();
        lane.add(entrance);
        int length = FarmPlots.laneLength(field.heights().size() - field.fence().size() - 1);
        for (var side : Side.values()) {
            for (int i = 1; i <= length; i++) {
                var cell = new Cell(entrance.x() + i * side.dx(), entrance.z() + i * side.dz());
                if (!field.path().contains(cell)) break;
                lane.add(cell);
            }
        }
        return lane;
    }
}
