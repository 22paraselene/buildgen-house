package com.buildgen.plan;

import com.buildgen.command.BuildTarget;
import com.buildgen.config.RoomStructureRef;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.MaterialResolver;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;

/** Test fixture for a single rectangle. Use the production renderer for all nine-slice sampling. */
public final class RoomPreview {
    private RoomPreview() {}

    public static HousePlan generate(BuildTarget target, GenerationContext context, String profile,
            int width, int depth, int storey) {
        var ref = new RoomStructureRef("rectangle", profile);
        ref.resolve(target.style());
        if (storey != 1 && storey != 2) throw new IllegalArgumentException("Expected STOREY_1 or STOREY_2");
        var spec = new RoomSpec(RoomType.LIVING, width, depth);
        var clear = CellSet.of(new RectInt(1, 1 + width, 1, 1 + depth));
        var room = new RoomPlan("preview", spec, true, clear, CellSet.of(), Set.of(),
                RoomPlan.cornerCellsOf(clear), Set.of(), RoomCeilingPlan.of(clear), "preview", 0, ref);
        var config = target.config();
        var palette = MaterialResolver.resolveStyle(target.style(), GenerationRuntime.defaults().blocks(),
                context.resolvedSeed(), config.materialRoles());
        // Keep Y relative to this sample floor, including for STOREY_2.
        int base = context.origin().y();
        int ceiling = StoreyLevels.singleStorey(base, config.storeyHeight()).ceilingY();
        var intents = RoomStructureRenderer.renderFloor(config, target.style(), palette,
                context.orientation(), List.of(room), storey, base, ceiling, base,
                config.rules().slabMode(), false, Map.of(), context.resolvedSeed());
        return new HousePlan(context.categoryId(), context.styleId(), context.resolvedSeed(),
                HouseGenerator.GENERATOR_VERSION, Direction.NORTH, intents);
    }
}
