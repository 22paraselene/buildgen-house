package com.buildgen.plan;

import com.buildgen.command.BuildTarget;
import com.buildgen.config.ComponentProfile;
import com.buildgen.config.ConfigLoader;
import com.buildgen.config.RoomStructureProfile;
import com.buildgen.config.RoomStructureRef;
import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.style.LoadedStylePack;
import com.buildgen.style.MaterialResolver;
import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.Direction;

/** Neutral test host. Wall anchors are fixed for comparison, furniture uses the normal placement pass. */
public final class TemplateStudio {
    private TemplateStudio() {}

    public static HousePlan generate(BuildTarget target, GenerationContext input, GenerationRuntime runtime,
            int width, int depth, String window, boolean chimney, String furniture, boolean atWindow) {
        if (atWindow && (window == null || furniture == null)) {
            throw new IllegalArgumentException("AtWindow requires both a window and furniture");
        }
        var style = target.style();
        long seed = input.resolvedSeed();
        int base = input.origin().y(), height = target.config().storeyHeight(), top = base + height;
        var template = furniture == null ? null : style.furnitureTemplates().getOrDefault(furniture,
                style.cabinetTemplates().get(furniture));
        if (furniture != null && template == null) throw new IllegalArgumentException("Unknown furniture: " + furniture);
        // Supply only the requested room rule, so the reference building cannot add other furniture.
        var config = ConfigLoader.parseBuilding(new Gson().toJson(Map.of(
                "id", "studio", "category", "residential", "style", style.id(),
                "content", target.config().contentId(), "storeyHeight", height,
                "roof", Map.of("kind", "default"), "floors", List.of(Map.of("floors", 1, "weight", 100)),
                "rooms", Map.of("required", List.of(Map.of("id", "living", "type", "LIVING",
                        "dimensions", List.of(Map.of("width", width, "depth", depth)),
                        "components", template == null ? Map.of() : Map.of(furniture, Map.of("count", 1))))),
                "components", Map.of())));
        var program = RoomProgramPolicy.choose(seed, config.toBlueprint());
        var clear = CellSet.of(new RectInt(0, width, 0, depth));
        var room = new RoomPlan("living", new RoomSpec(RoomType.LIVING, width, depth), true, clear,
                CellSet.of(), Set.of(), RoomPlan.cornerCellsOf(clear), Set.of(), RoomCeilingPlan.of(clear),
                "living", 0, RoomStructureRef.DEFAULT);
        var footprint = CellSet.of(room.projectionCube());
        int mid = (width - 1) / 2;
        var landing = CellSet.of(new RectInt(mid, mid + 1, -2, -1));
        var floor = new FloorPlan(1, base, footprint.union(landing), List.of(room), CellSet.of());
        var ground = new GroundFloorPlan(floor, program, 1, Optional.empty(), landing,
                new BoundaryEdge(mid, 0, Side.NORTH), seed, null, CellSet.of());
        var palette = MaterialResolver.resolveStyle(style, runtime.blocks(), seed, target.config().materialRoles());
        var plain = new LoadedStylePack(style.id(), style.prototype(), Set.of(), style.material(),
                style.components(), Map.of("default", new RoomStructureProfile("default")), style.specialRooms());
        var out = new ArrayList<BlockIntent>();
        var gray = BlockSpec.of("minecraft:light_gray_concrete");
        for (var b : RoomStructureRenderer.renderFloor(config, plain, palette, input.orientation(), floor,
                1, base, top, base, config.rules().slabMode(), false, seed)) {
            out.add(new BlockIntent(b.pos(), gray, b.owner(), b.priority()));
        }
        // A flat lid gives ROOF_PLUS a real reference plane without introducing a pitched roof.
        var roof = new RoofPlan(footprint, top - 1, List.of(), Map.of(), Map.of(), CellSet.of(),
                footprint, List.of(), List.of(), CellSet.of());
        var surfaces = new HashMap<RoofPlan.Column, Integer>();
        for (var cell : footprint) surfaces.put(new RoofPlan.Column(cell.x(), cell.z()), top);
        var ctx = new ComponentContext(ground, ShellBuilder.build(ground), DoorPlanner.plan(ground),
                Optional.empty(), Optional.empty(), Optional.empty(), palette, input.orientation(), seed,
                base, height, -1, top, Optional.empty(), roof, new RoofSurfaceIndex(surfaces),
                config, style, List.of(), CellSet.of(), LightEmissionResolver.NONE, runtime);
        if (window != null) {
            if (!window.startsWith("window_wall_")) throw new IllegalArgumentException("Expected wall window: " + window);
            wall(ctx, room, style.component(window), width, Direction.NORTH, "component.windows", out);
        }
        if (chimney) wall(ctx, room, style.component(ChimneyComponent.ID), depth, Direction.EAST,
                "component.chimney", out);
        var notes = new ArrayList<String>();
        if (template != null) {
            // Reserve other wall runs only in the planner input. AIR allows circulation but
            // prevents template writes. Keep these fixture constraints out of the compiled plan.
            var work = new ArrayList<>(out);
            if (atWindow) {
                int span = Math.min(width, Math.max(style.component(window).widths().getFirst().width(),
                        template.widths().stream().mapToInt(ComponentProfile.WidthProfile::width).max().orElseThrow()));
                int left = (width - span) / 2;
                var occupied = ComponentWorld.of(out, base);
                for (var cell : clear) {
                    int x = cell.x(), z = cell.z();
                    if (x > 0 && x < width - 1 && z > 0 && z < depth - 1) continue;
                    if (z == depth - 1 && x >= left && x < left + span) continue;
                    for (int y = base + 1; y < top; y++) {
                        LocalPos pos = ctx.toLocal(x, y, z);
                        if (occupied.get(pos) == null) work.add(new BlockIntent(pos, BlockSpec.AIR, "studio.reserve", 0));
                    }
                }
            }
            int first = work.size();
            RoomTemplatePlanner.planInterior(ctx,
                    Map.of(template.placement(), List.of(new ComponentSetting(furniture))), work);
            out.addAll(work.subList(first, work.size()));
            if (out.stream().noneMatch(b -> b.owner().equals("component." + furniture)
                    && !b.state().equals(BlockSpec.AIR))) notes.add("No furniture placement: " + furniture);
        }
        return new HousePlan(input.categoryId(), input.styleId(), seed, HouseGenerator.GENERATOR_VERSION,
                Direction.NORTH, 1, notes, out);
    }

    private static void wall(ComponentContext ctx, RoomPlan room, ComponentProfile profile,
            int span, Direction inward, String owner, List<BlockIntent> out) {
        var variant = profile.widths().getFirst();
        int width = variant.width();
        if (width > span) throw new IllegalArgumentException(profile.id() + " needs wall width " + width);
        int center = (span - width) / 2 + (width - 1) / 2;
        var cube = room.projectionCube();
        boolean back = inward == Direction.NORTH;
        var placement = ComponentPlacement.atWall(room, back ? center : cube.x0(), back ? cube.z1() - 1 : center,
                inward, back ? Direction.EAST : Direction.SOUTH, inward.getOpposite(), width,
                List.of(new ComponentPlacement.StoreySpan(ComponentProfile.Anchor.STOREY_1, ctx.floorY(), ctx.roofY())),
                false, ComponentPlacement.DEFAULT_PROFILE, "", profile);
        ComponentProfileRenderer.render(ctx, profile, placement, owner, ComponentWorld.of(out, ctx.floorY()), out);
        if (out.stream().noneMatch(b -> b.owner().equals(owner) && !b.state().equals(BlockSpec.AIR))) {
            throw new IllegalStateException("No visible blocks for " + profile.id());
        }
    }
}
