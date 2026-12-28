package com.buildgen.plan;

import com.buildgen.config.BlockSelector;
import com.buildgen.config.ConfigException;
import com.buildgen.config.RoofFoliageProfile;
import com.buildgen.config.StateMappings;
import com.buildgen.config.WoodTypes;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;

/** Whole-house, algorithmic leaf cover over the already-generated roof. */
public final class RoofFoliageComponent implements HouseComponent {
    public static final String ID = "roof_foliage";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Phase phase() {
        return Phase.AFTER_FURNITURE;
    }

    @Override
    public void attach(ComponentContext context, ComponentSetting setting, List<BlockIntent> out) {
        ComponentRuleResolver.ResolvedRule rule = context.rule(ID, 1);
        if (!rule.enabled() || rule.count().max() <= 0) {
            return;
        }
        if (!ComponentRuleResolver.roll(rule.chance(),
                new StableRandom(SeedResolver.derive(context.seed(), "components." + ID)))) {
            return;
        }
        RoofFoliageProfile profile = context.style().decorations().get(ID);
        if (profile == null) {
            return;
        }
        String wood = primaryWood(context, profile.woodRole());
        BlockSelector primarySelector = wood == null ? null : profile.woodLeaves().get(wood);
        if (primarySelector == null) {
            return;
        }
        String primary = primarySelector.resolve(context.runtime().blocks(),
                SeedResolver.derive(context.seed(), "components.roof_foliage.primary." + wood),
                context.colorPlan());
        if (primary == null || "minecraft:air".equals(primary)) {
            return;
        }

        ComponentWorld world = ComponentWorld.of(out, context.floorY());
        Protection protection = protection(context, out);
        List<RoofPlan> annexRoofs = annexRoofs(context, world);
        List<RoofPlan> surfaceRoofs = new ArrayList<>();
        surfaceRoofs.add(context.topRoof());
        context.lowerRoof().ifPresent(surfaceRoofs::add);
        surfaceRoofs.addAll(annexRoofs);
        RoofSurfaceIndex surfaceIndex = RoofSurfaceIndex.of(surfaceRoofs);
        Set<Long> excluded = new HashSet<>(protection.excluded());
        for (RoofPlan roof : surfaceRoofs) {
            excludeAirClearedColumns(excluded, world, context, roof);
        }
        RoofFoliagePlan plan = RoofFoliagePlanner.plan(
                context.topRoof(), context.lowerRoof().orElse(null), surfaceIndex,
                profile, context.seed(), excluded, protection.junction(), annexRoofs);
        if (plan.leaves().isEmpty()) {
            return;
        }
        Map<Integer, String> accentCache = new HashMap<>();
        Set<LocalPos> placed = new HashSet<>();
        List<BlockIntent> result = new ArrayList<>();
        for (RoofFoliagePlan.Leaf leaf : plan.leaves()) {
            if (protection.excluded().contains(CellSet.columnKey(leaf.x(), leaf.z()))) {
                continue;
            }
            LocalPos pos = context.toLocal(leaf.x(), leaf.y(), leaf.z());
            BlockIntent existing = world.get(pos);
            boolean roofLine = leaf.kind() == RoofFoliagePlan.Kind.CANOPY && existing != null
                    && existing.owner().equals("roof.line");
            // An explicit AIR intent (cleared flue, gate, void) is a finished hole: never leaf over it.
            if (existing != null && !roofLine) {
                continue;
            }
            if (leaf.kind() == RoofFoliagePlan.Kind.DRAPE
                    && !hasPlacedNeighbour(pos, placed)
                    && !(leaf.step() && hasStepParent(pos, placed))) {
                continue;
            }
            String block = primary;
            if (leaf.accent() && profile.accents().blocks() != null) {
                block = accentCache.computeIfAbsent(leaf.cluster(), cluster -> {
                    String selected = profile.accents().blocks().resolve(context.runtime().blocks(),
                            SeedResolver.derive(context.seed(),
                                    "components.roof_foliage.accent.block." + cluster),
                            context.colorPlan());
                    return selected == null || "minecraft:air".equals(selected) ? primary : selected;
                });
            }
            BlockIntent intent = new BlockIntent(pos, leafState(context, block),
                    leaf.kind() == RoofFoliagePlan.Kind.CANOPY
                            ? "component.roof_foliage.canopy"
                            : leaf.step() ? "component.roof_foliage.drape_step"
                            : "component.roof_foliage.drape",
                    HouseBlockPlanner.COMPONENT_PRIORITY);
            world.put(intent);
            placed.add(pos);
            result.add(intent);
        }
        out.addAll(result);
    }

    private static String primaryWood(ComponentContext context, String role) {
        String sampled = WoodTypes.woodOf(context.materials().roofStairs().id());
        if (sampled == null) {
            sampled = WoodTypes.woodOf(context.materials().wall().id());
        }
        String resolved = context.style().materials().woodForRole(
                role, sampled, context.config().materialRoles());
        if (resolved == null || resolved.isBlank()) {
            return sampled;
        }
        return resolved.trim().toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * A roof surface cell replaced by AIR (hollow flue, carved gate, void) is no
     * longer a surface; planning must not count it as coverable roof area.
     */
    private static void excludeAirClearedColumns(Set<Long> excluded, ComponentWorld world,
            ComponentContext context, RoofPlan roof) {
        Map<RoofPlan.Column, RoofPlan.RoofCell> visible = new LinkedHashMap<>();
        for (Map<RoofPlan.Column, RoofPlan.RoofCell> layer
                : List.of(roof.underRoofs(), roof.cells())) {
            for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : layer.entrySet()) {
                visible.merge(entry.getKey(), entry.getValue(), (a, b) -> b.y() >= a.y() ? b : a);
            }
        }
        for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : visible.entrySet()) {
            RoofPlan.Column column = entry.getKey();
            BlockIntent resolved = world.get(context.toLocal(
                    column.x(), entry.getValue().y(), column.z()));
            if (resolved != null && resolved.state().equals(BlockSpec.AIR)) {
                excluded.add(CellSet.columnKey(column.x(), column.z()));
            }
        }
    }

    /** Read-only RoofPlan views of actual surviving annex roof intents. */
    private static List<RoofPlan> annexRoofs(ComponentContext context, ComponentWorld world) {
        List<RoofPlan> result = new ArrayList<>();
        for (AnnexPlan annex : context.ground().floor().annexPlans()) {
            String roofOwner = "component." + annex.room().roomStructure().profile() + ".roof";
            CellSet roofColumns = annex.roofMain().union(annex.eaveLip());
            Map<RoofPlan.Column, Integer> heights = new HashMap<>();
            for (BlockIntent intent : world.values()) {
                if (!intent.owner().equals(roofOwner)
                        || intent.state().equals(BlockSpec.AIR)) {
                    continue;
                }
                int x = context.planX(intent.pos());
                int z = context.planZ(intent.pos());
                if (!roofColumns.contains(x, z)) {
                    continue;
                }
                RoofPlan.Column column = new RoofPlan.Column(x, z);
                heights.merge(column, context.planY(intent.pos()), Math::max);
            }
            if (heights.isEmpty()) {
                continue;
            }
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells = new HashMap<>();
            CellSet footprint = CellSet.of();
            CellSet eaves = CellSet.of();
            for (Map.Entry<RoofPlan.Column, Integer> entry : heights.entrySet()) {
                RoofPlan.Column column = entry.getKey();
                boolean eave = annex.eaveLip().contains(column.x(), column.z());
                Direction outward = eave ? annexOutward(annex, column) : null;
                RoofPlan.RoofCell cell = new RoofPlan.RoofCell(entry.getValue(),
                        eave ? RoofPlan.Role.EAVE : RoofPlan.Role.FLAT_COVER, null,
                        outward == null ? Direction.NORTH : outward.getOpposite());
                cells.put(column, cell);
                CellSet unit = CellSet.of(new RectInt(column.x(), column.x() + 1,
                        column.z(), column.z() + 1));
                footprint = footprint.union(unit);
                if (eave) {
                    eaves = eaves.union(unit);
                }
            }
            int wallTop = heights.values().stream().mapToInt(Integer::intValue).min().orElse(1) - 1;
            result.add(new RoofPlan(footprint, wallTop, List.of(), cells, Map.of(), eaves,
                    CellSet.of(), List.of(), List.of(), CellSet.of()));
        }
        return result;
    }

    private static Direction annexOutward(AnnexPlan annex, RoofPlan.Column column) {
        Direction preferred = annex.shack().outward();
        if (annexBoundary(annex.rectangle(), column, preferred)) {
            return preferred;
        }
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            if (annexBoundary(annex.rectangle(), column, direction)) {
                return direction;
            }
        }
        return null;
    }

    private static boolean annexBoundary(
            RectInt rectangle, RoofPlan.Column column, Direction direction) {
        return switch (direction) {
            case NORTH -> column.z() <= rectangle.z0();
            case SOUTH -> column.z() >= rectangle.z1() - 1;
            case WEST -> column.x() <= rectangle.x0();
            case EAST -> column.x() >= rectangle.x1() - 1;
            default -> false;
        };
    }

    private static Protection protection(ComponentContext context, List<BlockIntent> out) {
        CellSet general = CellSet.of();
        CellSet junctionSources = CellSet.of();
        for (BlockIntent intent : out) {
            if (!protectsFoliage(intent.owner())) {
                continue;
            }
            int x = context.planX(intent.pos());
            int z = context.planZ(intent.pos());
            CellSet unit = CellSet.of(new RectInt(x, x + 1, z, z + 1));
            if (intent.owner().startsWith("component.chimney")
                    || intent.owner().startsWith("component.dormer")) {
                junctionSources = junctionSources.union(unit);
            } else {
                general = general.union(unit);
            }
        }
        CellSet sourceClearance = junctionSources.dilate8();
        CellSet excludedCells = general.dilate8().union(sourceClearance);
        CellSet junctionRing = sourceClearance.dilate8().difference(excludedCells);
        return new Protection(columnKeys(excludedCells), columnKeys(junctionRing));
    }

    private static Set<Long> columnKeys(CellSet cells) {
        Set<Long> columns = new HashSet<>();
        for (CellSet.Cell cell : cells) {
            columns.add(CellSet.columnKey(cell.x(), cell.z()));
        }
        return columns;
    }

    private static boolean protectsFoliage(String owner) {
        return owner.startsWith("door.")
                || owner.startsWith("component.windows")
                || owner.startsWith("component.chimney")
                || owner.startsWith("component.dormer")
                || owner.startsWith("component.exterior_wall_light")
                || owner.startsWith("component.terrace_railing_light")
                || owner.startsWith("component.wall_light")
                || owner.startsWith("component.living_atrium");
    }

    private static boolean hasPlacedNeighbour(LocalPos pos, Set<LocalPos> placed) {
        for (Direction direction : Direction.values()) {
            LocalPos neighbour = new LocalPos(
                    pos.right() + direction.getStepX(),
                    pos.y() + direction.getStepY(),
                    pos.forward() + direction.getStepZ());
            if (placed.contains(neighbour)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasStepParent(LocalPos pos, Set<LocalPos> placed) {
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            LocalPos parent = new LocalPos(
                    pos.right() + direction.getStepX(), pos.y() + 1,
                    pos.forward() + direction.getStepZ());
            if (placed.contains(parent)) {
                return true;
            }
        }
        return false;
    }

    private static BlockSpec leafState(ComponentContext context, String block) {
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put("persistent", "true");
        Map<String, StateMappings.Value> mapping = context.runtime().stateMappings().match(block);
        if (mapping != null) {
            Map<String, String> variables = new LinkedHashMap<>();
            variables.put("facing", "north");
            variables.put("facingOpposite", "south");
            variables.put("tangent", "east");
            variables.put("tangentOpposite", "west");
            variables.put("connection", "single");
            variables.put("shape", "straight");
            variables.put("half", "bottom");
            variables.put("persistent", "true");
            Map<String, String> mapped = StateMappings.tryEvaluate(block, mapping, variables);
            if (mapped == null) {
                throw new ConfigException("state mapping for roof foliage block '" + block
                        + "' cannot express the leaf state");
            }
            properties.putAll(mapped);
            properties.put("persistent", "true");
        }
        return BlockSpec.with(block, properties);
    }

    private record Protection(Set<Long> excluded, Set<Long> junction) {
    }
}
