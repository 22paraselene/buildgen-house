package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.ConfigException;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;

/** Low stone-and-candle fixtures selected against the furnished room light field. */
final class CandleLightComponent extends ProfiledHouseComponent {
    static final String ID = "candle_light";

    @Override public String id() { return ID; }
    @Override public Phase phase() { return Phase.AFTER_FURNITURE; }
    @Override protected ComponentProfile profile(ComponentContext context) { return context.style().component(ID); }

    @Override
    protected List<ComponentPlacement> planPlacements(
            ComponentContext context, ComponentSetting setting, ComponentWorld world) {
        ComponentProfile profile = profile(context);
        ComponentProfile.LightingSpec lighting = profile.lighting();
        if (lighting == null || lighting.mode() != ComponentProfile.LightingMode.SUPPLEMENT) {
            throw new ConfigException("component 'candle_light' needs supplement lighting rules");
        }
        LightField field = LightField.of(context, world);
        TokenStateResolver resolver = new TokenStateResolver(context, profile);
        List<ComponentPlacement> out = new ArrayList<>();
        int storeys = context.storeyCount();
        for (int storey = 1; storey <= storeys; storey++) {
            var view = RoomInteriorSupport.storeyView(context, world, storey);
            var span = new ComponentPlacement.StoreySpan(
                    view.storeyAnchor(), view.storeyFloor(), view.ceiling());
            var rows = ComponentProfileRenderer.storeyRows(profile.widthVariant(3), span);
            int baseY = rowWithToken(rows, lighting.mountToken());
            int lightY = rowWithToken(rows, lighting.lightToken());
            int standing = view.storeyFloor() + RoomInteriorSupport.STANDING_OFFSET;
            List<RoomPlan> rooms = new ArrayList<>(view.rooms());
            rooms.sort(Comparator.comparing(RoomPlan::id));
            for (RoomPlan room : rooms) {
                ComponentRuleResolver.ResolvedRule rule = context.rule(room, ID, storey);
                if (!rule.enabled() || rule.chance() <= 0 || rule.count().max() == 0) continue;
                StableRandom random = new StableRandom(SeedResolver.derive(
                        context.seed(), "components." + ID + "." + room.id() + "." + storey));
                if (!ComponentRuleResolver.roll(rule.chance(), random)) continue;
                int wanted = ComponentRuleResolver.chooseCount(rule.count(), random);
                CellSet walkable = walkable(context, world, room, standing);
                CellSet terminals = view.terminals().get(room);
                Set<Long> used = new HashSet<>();
                for (int copy = 0; copy < wanted; copy++) {
                    ComponentPlacement chosen = choose(context, world, lighting, field,
                            room, walkable, terminals, used, random, span, baseY, lightY);
                    if (chosen == null) break;
                    out.add(chosen);
                    int x = chosen.x(), z = chosen.z();
                    BlockSpec light = resolver.state(profile.actionAt(lighting.lightToken()),
                            lighting.lightToken(), chosen, Map.of(), ID + ":" + x + "," + lightY + "," + z);
                    int emission = light == null ? 0 : context.lightEmission().emission(light);
                    field.addSource(x, lightY, z, emission);
                    used.add(CellSet.columnKey(x, z));
                    walkable = walkable.difference(CellSet.of(new RectInt(x, x + 1, z, z + 1)));
                }
            }
        }
        return List.copyOf(out);
    }

    private static int rowWithToken(
            Map<Integer, List<ComponentProfile.SectionSpec>> rows, char token) {
        return rows.entrySet().stream().filter(entry -> entry.getValue().stream()
                .anyMatch(section -> section.grid().stream().anyMatch(row -> row.indexOf(token) >= 0)))
                .mapToInt(Map.Entry::getKey).findFirst()
                .orElseThrow(() -> new ConfigException("candle_light is missing token " + token));
    }

    private static CellSet walkable(ComponentContext context, ComponentWorld world,
            RoomPlan room, int standing) {
        CellSet.Builder cells = CellSet.builder();
        for (CellSet.Cell cell : room.cells()) {
            if (clear(context, world, cell.x(), standing, cell.z())
                    && clear(context, world, cell.x(), standing + 1, cell.z())) {
                cells.add(new RectInt(cell.x(), cell.x() + 1, cell.z(), cell.z() + 1));
            }
        }
        return cells.build();
    }

    private static ComponentPlacement choose(ComponentContext context, ComponentWorld world,
            ComponentProfile.LightingSpec lighting, LightField field, RoomPlan room, CellSet walkable,
            CellSet terminals, Set<Long> used, StableRandom random,
            ComponentPlacement.StoreySpan span, int baseY, int lightY) {
        long bestScore = Long.MIN_VALUE;
        List<ComponentPlacement> best = new ArrayList<>();
        int mid = room.bounds().orElseThrow().x0() + room.bounds().orElseThrow().width() / 2;
        List<CellSet.Cell> cells = new ArrayList<>();
        for (CellSet.Cell cell : walkable) cells.add(cell);
        cells.sort(Comparator.comparingInt(CellSet.Cell::x).thenComparingInt(CellSet.Cell::z));
        for (CellSet.Cell cell : cells) {
            int x = cell.x(), z = cell.z();
            if ((room.bounds().orElseThrow().width() >= 5 && Math.abs(x - mid) < 2)
                    || terminals.contains(x, z) || world.reserved(x, baseY, z)
                    || world.reserved(x, lightY, z)
                    || !clear(context, world, x, baseY, z)
                    || !clear(context, world, x, lightY, z)) continue;
            BlockIntent support = world.get(context.toLocal(x, baseY - 1, z));
            if (support == null || support.state().equals(BlockSpec.AIR)) continue;
            boolean near = false;
            for (long key : used) {
                int ux = (int) (key >> 32), uz = (int) key;
                if (Math.max(Math.abs(x - ux), Math.abs(z - uz)) < lighting.minSpacing()) {
                    near = true;
                    break;
                }
            }
            if (near) continue;
            CellSet feet = CellSet.of(new RectInt(x, x + 1, z, z + 1));
            if (!RoomTemplatePlanner.terminalsReachable(room, walkable.difference(feet), terminals)) continue;
            int brightness = field.brightnessAt(x, lightY, z);
            int distance = field.distanceAt(x, lightY, z);
            if (brightness < 0 || brightness >= lighting.minExistingBrightness() || distance < 0) continue;
            long score = (long) (15 - brightness) * lighting.brightnessWeight()
                    + (long) distance * lighting.distanceWeight();
            ComponentPlacement placement = new ComponentPlacement(room, x, z,
                    Direction.NORTH, Direction.SOUTH, 3, List.of(span), true);
            if (score > bestScore) {
                bestScore = score;
                best.clear();
            }
            if (score == bestScore) best.add(placement);
        }
        return best.isEmpty() ? null : best.get(random.nextInt(best.size()));
    }

    private static boolean clear(ComponentContext context, ComponentWorld world, int x, int y, int z) {
        BlockIntent intent = world.get(context.toLocal(x, y, z));
        return intent == null || intent.state().equals(BlockSpec.AIR);
    }
}
