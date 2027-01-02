package com.buildgen.plan;

import com.buildgen.seed.SeedResolver;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 按 Orientation 把局部格映射到世界格，保留规划阶段已定向的方块状态。
 * 同格冲突交给 BlockIntentMerger，先区分仅可替换意图，再处理优先级。
 * 编译结果尚未检查世界中的可替换性，也未执行邻居更新。
 */
public final class BlockIntentCompiler {
    private BlockIntentCompiler() {
    }

    public static List<WorldIntent> compile(HousePlan plan, GenerationContext context) {
        Orientation orientation = context.orientation();
        Map<GridPos, WorldIntent> resolved = new LinkedHashMap<>();

        for (BlockIntent intent : plan.localIntents()) {
            GridPos worldPos = orientation.toWorld(context.origin(), intent.pos());
            long lootSeed = intent.lootTable().isEmpty() ? 0L
                    : SeedResolver.lootSeed(plan.resolvedSeed(), worldPos.x(), worldPos.y(), worldPos.z());
            WorldIntent candidate = new WorldIntent(worldPos, intent.state(), intent.owner(),
                     intent.priority(), intent.onlyIfReplaceable(), intent.lootTable(), lootSeed, intent.extendDown());
            WorldIntent existing = resolved.get(worldPos);
            if (existing == null) {
                resolved.put(worldPos, candidate);
                continue;
            }
            if (BlockIntentMerger.replaces(
                    existing.state(), existing.owner(), existing.priority(),
                    existing.onlyIfReplaceable(),
                    candidate.state(), candidate.owner(), candidate.priority(),
                    candidate.onlyIfReplaceable(),
                    "位置 " + worldPos)) {
                resolved.put(worldPos, candidate);
            }
        }

        List<WorldIntent> result = new ArrayList<>(resolved.values());
        result.sort(Comparator.comparingInt((WorldIntent intent) -> intent.pos().y())
                .thenComparingInt(intent -> intent.pos().x())
                .thenComparingInt(intent -> intent.pos().z()));
        return List.copyOf(result);
    }
}
