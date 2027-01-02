package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.ComponentPlacement.StoreySpan;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;

/**
 * Interior ceiling lights. Each room's visible ceiling cells are cut into
 * disjoint rectangles; a rectangle centre receives the configured hanging
 * fixture directly below the existing ceiling. The fixture's tokens and grid
 * come from {@code components/ceiling_light.json}; this class only selects
 * candidate sites and verifies that the fixture hangs from real overhead
 * blocks without replacing or floating below them.
 *
 * <p>The fixture always occupies the last interior row, one cell below the
 * real visible ceiling row, and never replaces a ceiling block. That applies
 * equally to a shared upper-floor slab, an exposed top-storey ceiling and a
 * DOUBLE-slab lower ceiling.</p>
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
    protected List<ComponentPlacement> planPlacements(
            ComponentContext context, ComponentSetting setting, ComponentWorld world) {
        ComponentProfile profile = profile(context);
        requirePendant(profile);
        List<ComponentPlacement> out = new ArrayList<>();
        int storeys = context.storeyCount();
        for (int storey = 1; storey <= storeys; storey++) {
            List<RoomPlan> rooms = new ArrayList<>(
                    storey == 1 ? context.ground().floor().rooms()
                            : context.upperForLevel(storey).rooms().rooms());
            Map<Long, String> clearOwners = new HashMap<>();
            for (RoomPlan room : rooms) {
                for (CellSet.Cell cell : room.cells()) {
                    clearOwners.put(CellSet.columnKey(cell.x(), cell.z()), room.id());
                }
            }
            int ceilingY = storey < context.storeyCount()
                    ? context.upperForLevel(storey + 1).floorY() : context.roofY();
            if (storey == 1 && context.twoStorey()
                    && context.config().rules().slabMode() == com.buildgen.config.BuildingConfig.SlabMode.DOUBLE) {
                ceilingY--;
            }
            int storeyFloor = storey == 1 ? context.floorY() : context.upperForLevel(storey).floorY();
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
                    // A normal storey span maps TOP offset 0 to ceilingY - 1:
                    // the last interior row, directly below the real ceiling.
                    StoreySpan span = new StoreySpan(anchor, storeyFloor, ceilingY);
                    for (int width : profile.orderedWidthsWithFallback(rule.widthPriority())) {
                        ComponentProfile.WidthProfile variant = profile.widthVariant(width);
                        if (variant == null) {
                            continue;
                        }
                        ComponentPlacement placement = new ComponentPlacement(
                                room, cx, cz, Direction.SOUTH, Direction.EAST,
                                Direction.NORTH, width, List.of(span), false,
                                ComponentPlacement.DEFAULT_PROFILE, profile.id());
                        if (!fits(context, world, profile, variant, placement, cut)) {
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

    private static void requirePendant(ComponentProfile profile) {
        ComponentProfile.LightingSpec lighting = profile.lighting();
        if (lighting == null
                || lighting.mode() != ComponentProfile.LightingMode.PENDANT) {
            throw new com.buildgen.config.ConfigException("component 'ceiling_light' needs "
                    + "lighting.mode 'pendant' with a declared lightToken");
        }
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

    /**
     * Validates one configured pendant variant at a ceiling cut centre.
     *
     * <p>The fixture may replace existing solid ceiling blocks on the real
     * ceiling row {@code ceilingY} (a full-block canopy or decorative stair
     * medallion written with {@code from:TOP, offset:-1}). Cells below that row
     * must still be vacant; they may hold the hanging lantern or a chain. Every
     * fixture token below the ceiling row must connect upward either to another
     * fixture token in the same column or to a real non-air ceiling block, so no
     * lantern or ornament can float independently.</p>
     */
    private static boolean fits(
            ComponentContext context, ComponentWorld world, ComponentProfile profile,
            ComponentProfile.WidthProfile variant, ComponentPlacement placement, RectInt cut) {
        int ceilingY = placement.storeys().get(0).ceilingY();
        Set<String> fixture = new HashSet<>();
        List<int[]> cells = new ArrayList<>();
        boolean any = false;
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
                        if (y > ceilingY) {
                            return false;
                        }
                        BlockIntent existing = world.get(context.toLocal(x, y, z));
                        if (y == ceilingY) {
                            // A ceiling canopy may replace a real top slab,
                            // inverted stair or beam, but never fill air.
                            if (existing == null
                                    || "minecraft:air".equals(existing.state().id())) {
                                return false;
                            }
                        } else if (existing != null) {
                            // Explicit AIR intents reserve a cell (for example
                            // a cabinet window cutout); hanging here would
                            // override that reservation with higher priority.
                            return false;
                        }
                        any = true;
                        fixture.add(x + "," + y + "," + z);
                        cells.add(new int[] {x, y, z});
                    }
                }
            }
        }
        if (!any) {
            return false;
        }
        for (int[] cell : cells) {
            int x = cell[0];
            int y = cell[1];
            int z = cell[2];
            if (y < ceilingY && !fixture.contains(x + "," + (y + 1) + "," + z)) {
                BlockIntent above = world.get(context.toLocal(x, y + 1, z));
                if (above == null || "minecraft:air".equals(above.state().id())) {
                    return false;
                }
            }
        }
        return true;
    }
}
