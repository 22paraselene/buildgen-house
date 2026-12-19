package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.seed.SeedResolver;
import com.buildgen.style.MaterialSlot;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;

/** Template-driven two-storey living-room void, guard ring and chandelier. */
public final class LivingAtriumComponent implements HouseComponent {
    public static final String ID = "living_atrium";
    private static final String OWNER = "component." + ID;
    private static final String RAILING = OWNER + ".railing";
    private static final String CHANDELIER = OWNER + ".chandelier";
    private static final Direction[] SIDES = {
            Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Phase phase() {
        return Phase.AFTER_OPENINGS;
    }

    @Override
    public void attach(ComponentContext context, ComponentSetting setting, List<BlockIntent> out) {
        if (!context.twoStorey()) {
            return;
        }
        Map<String, RoomPlan> rooms = new HashMap<>();
        for (RoomPlan room : context.upper().orElseThrow().rooms().rooms()) {
            rooms.put(room.id(), room);
        }
        RoomPlan living = rooms.get("upper_living");
        if (living == null) {
            living = rooms.values().stream().filter(room ->
                    "living".equals(room.configRoomId())).findFirst().orElse(null);
        }
        ComponentProfile profile = context.style().components().get(ID);
        if (living == null || profile == null) {
            return;
        }
        ComponentRuleResolver.ResolvedRule rule = context.rule(living, ID, 2);
        if (!rule.enabled() || rule.chance() <= 0 || rule.count().max() <= 0) {
            return;
        }
        StableRandom random = new StableRandom(SeedResolver.derive(context.seed(),
                "components.living_atrium"));
        if (!ComponentRuleResolver.roll(rule.chance(), random)) {
            return;
        }
        int area = context.ground().floor().rooms().stream()
                .filter(room -> "living".equals(room.configRoomId()))
                .mapToInt(RoomPlan::area).max().orElse(living.area());
        ComponentWorld world = ComponentWorld.of(out, context.floorY());
        CellSet replaceable = CellSet.builder().build();
        for (CellSet.Cell cell : living.cells()) {
            BlockIntent current = world.get(RoomTemplatePlanner.local(
                    context, cell.x(), context.upperY(), cell.z()));
            if (current != null && ComponentProfileRenderer.isOriginalRoomStructure(current.owner())) {
                replaceable = replaceable.union(CellSet.of(new RectInt(
                        cell.x(), cell.x() + 1, cell.z(), cell.z() + 1)));
            }
        }
        for (ComponentProfile.WidthProfile width : profile.widths()) {
            if (!width.acceptsArea(area)) {
                continue;
            }
            Template template = Template.of(profile, width);
            if (template == null) {
                continue;
            }
            CellSet forbidden = CellSet.builder().build();
            for (BlockIntent existing : world.values()) {
                int planY = existing.pos().y() + context.floorY();
                if (planY >= context.upperY() && planY < context.roofY()
                        && !ComponentProfileRenderer.isOriginalRoomStructure(
                                existing.owner())) {
                    int x = existing.pos().right();
                    int z = existing.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
                    forbidden = forbidden.union(CellSet.of(
                            new RectInt(x, x + 1, z, z + 1)));
                }
            }
            // Forbidden cells use template-local coordinates until the opening is known.
            LivingAtriumPlanner.Plan plan = LivingAtriumPlanner.plan(context, living, world,
                    rooms, template.openingWidth, replaceable, forbidden);
            if (plan != null) {
                render(context, living, out, profile, template, plan, world);
                return;
            }
        }
    }

    private static void render(ComponentContext context, RoomPlan living, List<BlockIntent> out,
            ComponentProfile profile, Template template, LivingAtriumPlanner.Plan plan,
            ComponentWorld world) {
        RectInt hole = plan.opening();
        int priority = HouseBlockPlanner.COMPONENT_PRIORITY + 10;
        for (CellSet.Cell cell : LivingAtriumPlanner.cellsFor(hole)) {
            out.add(new BlockIntent(RoomTemplatePlanner.local(context, cell.x(),
                    context.upperY(), cell.z()), BlockSpec.AIR, OWNER,
                    HouseBlockPlanner.COMPONENT_PRIORITY + 5));
        }
        ComponentPlacement placement = new ComponentPlacement(living,
                template.left(hole), template.top(hole), Direction.NORTH, Direction.EAST,
                Direction.SOUTH, template.width,
                List.of(new ComponentPlacement.StoreySpan(ComponentProfile.Anchor.STOREY_2,
                        context.upperY(), context.roofY())),
                false, "", OWNER);
        TokenStateResolver resolver = new TokenStateResolver(context, profile);
        for (Layer roof : template.roofLayers) {
            for (int row = 0; row < roof.grid.size(); row++) {
                String line = roof.grid.get(row);
                for (int col = 0; col < line.length(); col++) {
                    char glyph = line.charAt(col);
                    ComponentProfile.TokenAction action = profile.actionAt(glyph);
                    if (action.kind() == ComponentProfile.TokenKind.NONE) {
                        continue;
                    }
                    int x = template.left(hole) + col;
                    int z = template.top(hole) + row;
                    BlockSpec state = resolver.state(action, glyph, placement, Map.of(),
                            x + "," + (context.roofY() + roof.offset) + "," + z);
                    if (state == null || state.id().equals("minecraft:air")) {
                        continue;
                    }
                    out.add(new BlockIntent(RoomTemplatePlanner.local(context, x,
                            context.roofY() + roof.offset, z), state, CHANDELIER, priority));
                }
            }
        }
        Map<Integer, Set<Long>> fencesByY = new HashMap<>();
        for (Layer layer : template.layers) {
            for (int row = 0; row < layer.grid.size(); row++) {
                String line = layer.grid.get(row);
                for (int col = 0; col < line.length(); col++) {
                    ComponentProfile.TokenAction action = profile.actionAt(line.charAt(col));
                    if (action.kind() == ComponentProfile.TokenKind.MATERIAL
                            && action.slot() == MaterialSlot.FENCE) {
                        fencesByY.computeIfAbsent(layer.offset, ignored -> new HashSet<>())
                                .add(key(template.left(hole) + col, template.top(hole) + row));
                    }
                }
            }
        }
        for (Layer layer : template.layers) {
            for (int row = 0; row < layer.grid.size(); row++) {
                String line = layer.grid.get(row);
                for (int col = 0; col < line.length(); col++) {
                    char glyph = line.charAt(col);
                    ComponentProfile.TokenAction action = profile.actionAt(glyph);
                    if (action.kind() == ComponentProfile.TokenKind.NONE
                            || action.kind() == ComponentProfile.TokenKind.AIR) {
                        continue;
                    }
                    int x = template.left(hole) + col;
                    int z = template.top(hole) + row;
                    int y = context.upperY() + layer.offset;
                    if (action.kind() == ComponentProfile.TokenKind.MATERIAL
                            && action.slot() == MaterialSlot.FENCE) {
                        Set<Long> fences = fencesByY.get(layer.offset);
                        Map<String, String> properties = new LinkedHashMap<>();
                        for (Direction side : SIDES) {
                            properties.put(context.orientation().toWorldDirection(side)
                                            .getSerializedName(),
                                    fences.contains(key(x + side.getStepX(),
                                            z + side.getStepZ())) ? "true" : "false");
                        }
                        properties.put("waterlogged", "false");
                        String owner = y == context.upperY() + 1 && !hole.contains(x, z)
                                ? RAILING : CHANDELIER;
                        out.add(new BlockIntent(RoomTemplatePlanner.local(context, x, y, z),
                                BlockSpec.with(context.materials().fence().id(), properties),
                                owner, priority));
                        continue;
                    }
                    BlockSpec state = resolver.state(action, glyph, placement, Map.of(),
                            x + "," + y + "," + z);
                    if (state == null) {
                        if (action.required()) {
                            return;
                        }
                        continue;
                    }
                    if (state.id().equals("minecraft:air")) {
                        continue;
                    }
                    out.add(new BlockIntent(RoomTemplatePlanner.local(context, x, y, z),
                            state, CHANDELIER, priority));
                }
            }
        }
    }

    private record Layer(int offset, List<String> grid) {
    }

    private record Template(int width, List<Layer> layers, List<Layer> roofLayers,
            int openingWidth,
            int minRow, int minCol) {
        int left(RectInt hole) {
            return hole.x0() - minCol;
        }

        int top(RectInt hole) {
            return hole.z0() - minRow;
        }

        static Template of(ComponentProfile profile, ComponentProfile.WidthProfile variant) {
            List<Layer> layers = new ArrayList<>();
            List<Layer> roofLayers = new ArrayList<>();
            Layer base = null;
            for (ComponentProfile.SectionSpec section : variant.sections()) {
                if (section.appliesTo(ComponentProfile.Anchor.ROOF)) {
                    roofLayers.add(new Layer(section.offset(), section.grid()));
                    continue;
                }
                if (!section.appliesTo(ComponentProfile.Anchor.STOREY_2)
                        || section.from() != ComponentProfile.OffsetFrom.FLOOR
                        || section.roofHeight() != ComponentProfile.RoofHeightMode.PER_COLUMN) {
                    continue;
                }
                Layer layer = new Layer(section.offset(), section.grid());
                layers.add(layer);
                if (layer.offset == 0) {
                    base = layer;
                }
            }
            if (base == null) {
                return null;
            }
            int minRow = 100, maxRow = -1, minCol = 100, maxCol = -1;
            for (int row = 0; row < base.grid.size(); row++) {
                String line = base.grid.get(row);
                for (int col = 0; col < line.length(); col++) {
                    if (profile.actionAt(line.charAt(col)).kind()
                            == ComponentProfile.TokenKind.AIR) {
                        minRow = Math.min(minRow, row);
                        maxRow = Math.max(maxRow, row);
                        minCol = Math.min(minCol, col);
                        maxCol = Math.max(maxCol, col);
                    }
                }
            }
            int openingWidth = maxCol - minCol + 1;
            if (openingWidth <= 0 || maxRow - minRow + 1 != openingWidth
                    || variant.width() != openingWidth + 2) {
                return null;
            }
            return new Template(variant.width(), layers, roofLayers, openingWidth,
                    minRow, minCol);
        }
    }

    private static long key(int x, int z) {
        return (long) x << 32 | (z & 0xffffffffL);
    }
}
