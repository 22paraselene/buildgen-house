package com.buildgen.plan;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ComponentProfile;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.ComponentPlacement.StoreySpan;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;

/**
 * Interior ceiling lights. Each room's visible ceiling cells are cut into
 * disjoint rectangles; a rectangle centre receives a medallion (full block and
 * inverted stair arms) with one hanging lantern underneath.
 *
 * <p>A ground-floor ceiling shared with the upper room floor is not replaced:
 * the medallion hangs one cell below it so the upper floor stays intact. The
 * exposed top-storey ceiling and a DOUBLE slabMode lower ceiling are replaced
 * at the ceiling row.</p>
 */
public final class CeilingLightComponent extends ProfiledHouseComponent {
    public static final String ID = "ceiling_light";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Phase phase() {
        return Phase.AFTER_OPENINGS;
    }

    @Override
    protected ComponentProfile profile(ComponentContext context) {
        return context.style().component(ID);
    }

    @Override
    protected List<RenderTask> planRenders(
            ComponentContext context, ComponentSetting setting, ComponentWorld world) {
        List<RenderTask> tasks = new ArrayList<>();
        for (ComponentPlacement placement : planPlacements(context, setting, world)) {
            int mountY = placement.storeys().get(0).ceilingY();
            int lanternY = mountY - 1;
            tasks.add(new RenderTask(
                    placement,
                    context.withRoofY(mountY),
                    (cell, y, token) -> y == mountY || y == lanternY));
        }
        return List.copyOf(tasks);
    }

    @Override
    protected List<ComponentPlacement> planPlacements(
            ComponentContext context, ComponentSetting setting, ComponentWorld world) {
        ComponentProfile profile = profile(context);
        List<ComponentPlacement> out = new ArrayList<>();
        int storeys = context.twoStorey() ? 2 : 1;
        for (int storey = 1; storey <= storeys; storey++) {
            List<RoomPlan> rooms = new ArrayList<>(
                    storey == 1 ? context.ground().floor().rooms()
                            : context.upper().orElseThrow().rooms().rooms());
            Map<Long, String> clearOwners = new HashMap<>();
            for (RoomPlan room : rooms) {
                for (CellSet.Cell cell : room.cells()) {
                    clearOwners.put(CellSet.columnKey(cell.x(), cell.z()), room.id());
                }
            }
            int ceilingY = storey == 1
                    ? (context.twoStorey() ? context.upperY() : context.roofY())
                    : context.roofY();
            boolean sharedUpperFloor = storey == 1 && context.twoStorey()
                    && context.config().rules().slabMode()
                    != BuildingConfig.SlabMode.DOUBLE;
            int mountY = sharedUpperFloor ? ceilingY - 1 : ceilingY;
            int lanternY = mountY - 1;
            ComponentProfile.Anchor anchor = storey == 1
                    ? ComponentProfile.Anchor.STOREY_1
                    : ComponentProfile.Anchor.STOREY_2;
            for (RoomPlan room : rooms) {
                ComponentRuleResolver.ResolvedRule rule = context.rule(room, ID, storey);
                if (!rule.enabled() || rule.chance() <= 0 || rule.count().max() == 0) {
                    continue;
                }
                CellSet ceilingCells = visibleCeiling(
                        room, clearOwners, world, context, ceilingY);
                if (ceilingCells == null) {
                    continue;
                }
                StableRandom random = new StableRandom(SeedResolver.derive(
                        context.seed(), "components." + ID + "." + room.id() + "." + storey));
                if (!ComponentRuleResolver.roll(rule.chance(), random)) {
                    continue;
                }
                int wanted = ComponentRuleResolver.chooseCount(rule.count(), random);
                List<RectInt> cuts = partition(ceilingCells);
                if (wanted < cuts.size()) {
                    random.shuffle(cuts);
                }
                int placed = 0;
                for (RectInt cut : cuts) {
                    if (placed >= wanted) {
                        break;
                    }
                    int cx = cut.x0() + (cut.width() - 1) / 2;
                    int cz = cut.z0() + (cut.height() - 1) / 2;
                    // TOP anchors count down from ceilingY: offset 0 is the
                    // hanging lantern directly below the ROOF plate at mountY.
                    StoreySpan span = new StoreySpan(anchor, mountY - 2, mountY);
                    for (int width : profile.orderedWidthsWithFallback(rule.widthPriority())) {
                        ComponentProfile.WidthProfile variant = profile.widthVariant(width);
                        if (variant == null) {
                            continue;
                        }
                        ComponentPlacement placement = new ComponentPlacement(
                                room, cx, cz, Direction.SOUTH, Direction.EAST,
                                Direction.NORTH, width, List.of(span), false,
                                ComponentPlacement.DEFAULT_PROFILE, profile.id());
                        if (!fits(context, world, profile, variant, placement,
                                cut, mountY, lanternY, sharedUpperFloor)) {
                            continue;
                        }
                        out.add(placement);
                        placed++;
                        break;
                    }
                }
            }
        }
        return List.copyOf(out);
    }

    /**
     * The cells this room actually shows as its ceiling: its own clear cells,
     * still owned by it after later rooms bite into it, whose winning block is
     * a non-air original ceiling. Returns null when the room has none.
     */
    private static CellSet visibleCeiling(
            RoomPlan room, Map<Long, String> clearOwners, ComponentWorld world,
            ComponentContext context, int ceilingY) {
        CellSet.Builder out = CellSet.builder();
        boolean any = false;
        for (CellSet.Cell cell : room.cells()) {
            if (!room.id().equals(clearOwners.get(CellSet.columnKey(cell.x(), cell.z())))) {
                continue;
            }
            BlockIntent occupant = world.get(context.toLocal(
                    cell.x(), ceilingY, cell.z()));
            if (occupant == null || "minecraft:air".equals(occupant.state().id())
                    || !occupant.owner().startsWith("ceiling.")) {
                continue;
            }
            out.add(new RectInt(cell.x(), cell.x() + 1, cell.z(), cell.z() + 1));
            any = true;
        }
        return any ? out.build() : null;
    }

    /**
     * Deterministic greedy partition into disjoint maximal rectangles. Each
     * round picks the largest all-cell rectangle; ties keep the first one in
     * z0, x0, z1, x1 order, then the rectangle is removed from the mask.
     */
    static List<RectInt> partition(CellSet cells) {
        List<RectInt> result = new ArrayList<>();
        if (cells == null || cells.isEmpty()) {
            return result;
        }
        RectInt bounds = cells.bounds().orElseThrow();
        int width = bounds.width();
        int depth = bounds.height();
        boolean[][] alive = new boolean[depth][width];
        for (CellSet.Cell cell : cells) {
            alive[cell.z() - bounds.z0()][cell.x() - bounds.x0()] = true;
        }
        while (true) {
            int[][] prefix = new int[depth + 1][width + 1];
            boolean any = false;
            for (int z = 0; z < depth; z++) {
                for (int x = 0; x < width; x++) {
                    prefix[z + 1][x + 1] = prefix[z][x + 1] + prefix[z + 1][x]
                            - prefix[z][x] + (alive[z][x] ? 1 : 0);
                    any |= alive[z][x];
                }
            }
            if (!any) {
                break;
            }
            int bestArea = 0;
            int bestZ0 = 0;
            int bestX0 = 0;
            int bestZ1 = 0;
            int bestX1 = 0;
            for (int z0 = 0; z0 < depth; z0++) {
                for (int x0 = 0; x0 < width; x0++) {
                    for (int z1 = z0 + 1; z1 <= depth; z1++) {
                        for (int x1 = x0 + 1; x1 <= width; x1++) {
                            int area = (z1 - z0) * (x1 - x0);
                            if (area <= bestArea) {
                                continue;
                            }
                            int sum = prefix[z1][x1] - prefix[z0][x1]
                                    - prefix[z1][x0] + prefix[z0][x0];
                            if (sum == area) {
                                bestArea = area;
                                bestZ0 = z0;
                                bestX0 = x0;
                                bestZ1 = z1;
                                bestX1 = x1;
                            }
                        }
                    }
                }
            }
            RectInt best = new RectInt(
                    bounds.x0() + bestX0, bounds.x0() + bestX1,
                    bounds.z0() + bestZ0, bounds.z0() + bestZ1);
            result.add(best);
            for (int z = bestZ0; z < bestZ1; z++) {
                for (int x = bestX0; x < bestX1; x++) {
                    alive[z][x] = false;
                }
            }
        }
        result.sort(Comparator.comparingInt(RectInt::z0)
                .thenComparingInt(RectInt::x0)
                .thenComparingInt(RectInt::z1)
                .thenComparingInt(RectInt::x1));
        return result;
    }

    private static boolean fits(
            ComponentContext context, ComponentWorld world, ComponentProfile profile,
            ComponentProfile.WidthProfile variant, ComponentPlacement placement,
            RectInt cut, int mountY, int lanternY, boolean suspended) {
        boolean lantern = false;
        for (Map.Entry<Integer, List<ComponentProfile.SectionSpec>> row
                : ComponentProfileRenderer.storeyRows(
                        variant, placement.storeys().get(0)).entrySet()) {
            int y = row.getKey();
            for (ComponentProfile.SectionSpec section : row.getValue()) {
                List<String> grid = section.grid();
                for (int depth = 0; depth < grid.size(); depth++) {
                    String line = grid.get(depth);
                    for (int column = 0; column < line.length(); column++) {
                        char token = line.charAt(column);
                        if (profile.actionAt(token).kind()
                                == ComponentProfile.TokenKind.NONE) {
                            continue;
                        }
                        int[] cell = placement.cell(
                                depth, column - (line.length() - 1) / 2);
                        int x = cell[0];
                        int z = cell[1];
                        if (x < cut.x0() || x >= cut.x1()
                                || z < cut.z0() || z >= cut.z1()) {
                            return false;
                        }
                        if (y != lanternY) {
                            return false;
                        }
                        BlockIntent existing = world.get(context.toLocal(x, y, z));
                        // Explicit AIR intents reserve a cell (for example a
                        // cabinet window cutout); hanging here would override
                        // that reservation with a higher-priority component.
                        if (existing != null) {
                            return false;
                        }
                        lantern = true;
                    }
                }
            }
        }
        boolean board = false;
        for (ComponentProfile.SectionSpec section : variant.sections()) {
            if (!section.appliesTo(ComponentProfile.Anchor.ROOF)
                    || section.offset() != 0) {
                continue;
            }
            List<String> grid = section.grid();
            for (int depth = 0; depth < grid.size(); depth++) {
                String line = grid.get(depth);
                for (int column = 0; column < line.length(); column++) {
                    char token = line.charAt(column);
                    if (profile.actionAt(token).kind() == ComponentProfile.TokenKind.NONE) {
                        continue;
                    }
                    int[] cell = placement.cell(depth, column - (line.length() - 1) / 2);
                    int x = cell[0];
                    int z = cell[1];
                    if (x < cut.x0() || x >= cut.x1()
                            || z < cut.z0() || z >= cut.z1()) {
                        return false;
                    }
                    BlockIntent existing = world.get(context.toLocal(x, mountY, z));
                    if (existing == null) {
                        if (!suspended) {
                            return false;
                        }
                    } else if (suspended
                            || !existing.owner().startsWith("ceiling.")
                            || "minecraft:air".equals(existing.state().id())) {
                        return false;
                    }
                    board = true;
                }
            }
        }
        return lantern && board;
    }
}
