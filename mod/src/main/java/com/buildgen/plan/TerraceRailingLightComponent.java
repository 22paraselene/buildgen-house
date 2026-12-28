package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.geom.CellSet;
import com.buildgen.plan.ComponentPlacement.StoreySpan;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;

/**
 * Standing lanterns on the existing terrace railing tops. The railing geometry
 * comes from LowerPlatformPlanner through ComponentContext; this component
 * only selects the fence posts and writes the lantern above each one.
 */
public final class TerraceRailingLightComponent extends ProfiledHouseComponent {
    public static final String ID = "terrace_railing_light";
    private static final int MIN_SPACING = 3;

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
        if (!context.twoStorey() || context.terraceRailing().isEmpty()) {
            return List.of();
        }
        ComponentRuleResolver.ResolvedRule rule = context.rule(ID, 2);
        if (!rule.enabled() || rule.chance() <= 0 || rule.count().max() == 0) {
            return List.of();
        }
        StableRandom random = new StableRandom(
                SeedResolver.derive(context.seed(), "components." + ID));
        if (!ComponentRuleResolver.roll(rule.chance(), random)) {
            return List.of();
        }
        int wanted = ComponentRuleResolver.chooseCount(rule.count(), random);
        if (wanted <= 0) {
            return List.of();
        }
        ComponentProfile profile = profile(context);
        LightField lightField = LightField.of(context, world);
        int width = profile.orderedWidths(rule.widthPriority()).stream()
                .findFirst().orElse(-1);
        if (width < 0) {
            return List.of();
        }
        ComponentProfile.WidthProfile variant = profile.widthVariant(width);
        if (variant == null) {
            return List.of();
        }
        StoreySpan span = new StoreySpan(ComponentProfile.Anchor.STOREY_2,
                context.upperFloors().getFirst().floorY(),
                context.upperFloors().getFirst().floorY() + context.storey());
        CellSet railing = context.terraceRailing();
        CellSet structural = context.upperShellForLevel(2).structuralCells();
        List<Site> sites = new ArrayList<>();
        for (CellSet.Cell cell : railing) {
            int x = cell.x();
            int z = cell.z();
            ComponentPlacement placement = new ComponentPlacement(
                    null, x, z, Direction.NORTH, Direction.EAST, Direction.SOUTH,
                    width, List.of(span), false);
            if (!valid(context, world, profile, variant, placement, span,
                    structural, x, z)) {
                continue;
            }
            sites.add(new Site(x, z, cornerPriority(railing, x, z)));
        }
        sites.sort(Comparator.comparingInt(Site::priority)
                .thenComparingInt(Site::x)
                .thenComparingInt(Site::z));
        List<ComponentPlacement> out = new ArrayList<>();
        Set<Long> used = new HashSet<>();
        while (out.size() < wanted) {
            Site chosen = choose(sites, used, random, lightField, context.upperY() + 2);
            if (chosen == null) {
                break;
            }
            ComponentPlacement placement = new ComponentPlacement(
                    null, chosen.x(), chosen.z(), Direction.NORTH, Direction.EAST,
                    Direction.SOUTH, width, List.of(span), false);
            out.add(placement);
            lightField.addSource(chosen.x(), context.upperY() + 2, chosen.z());
            used.add(CellSet.columnKey(chosen.x(), chosen.z()));
            removeNear(sites, chosen.x(), chosen.z());
        }
        return List.copyOf(out);
    }

    private static boolean valid(
            ComponentContext context, ComponentWorld world,
            ComponentProfile profile, ComponentProfile.WidthProfile variant,
            ComponentPlacement placement, StoreySpan span, CellSet structural,
            int siteX, int siteZ) {
        String fenceOwner = ownerAt(world, siteX, context.upperY() + 1, siteZ);
        if (fenceOwner == null || !fenceOwner.startsWith("roof.terrace.railing")) {
            return false;
        }
        for (Map.Entry<Integer, List<ComponentProfile.SectionSpec>> row
                : ComponentProfileRenderer.storeyRows(variant, span).entrySet()) {
            int y = row.getKey();
            for (ComponentProfile.SectionSpec section : row.getValue()) {
                List<String> grid = section.grid();
                for (int depth = 0; depth < grid.size(); depth++) {
                    String line = grid.get(depth);
                    for (int column = 0; column < line.length(); column++) {
                        if (profile.actionAt(line.charAt(column)).kind()
                                == ComponentProfile.TokenKind.NONE) {
                            continue;
                        }
                        int[] cell = placement.cell(
                                depth, column - (line.length() - 1) / 2);
                        int x = cell[0];
                        int z = cell[1];
                        if (structural.contains(x, z)) {
                            return false;
                        }
                        if (world.get(context.toLocal(x, y, z)) != null) {
                            return false;
                        }
                    }
                }
            }
        }
        return true;
    }

    private static int cornerPriority(CellSet railing, int x, int z) {
        int count = 0;
        Direction first = null;
        boolean straight = true;
        for (Direction side : Direction.Plane.HORIZONTAL) {
            if (!railing.contains(x + side.getStepX(), z + side.getStepZ())) {
                continue;
            }
            count++;
            if (first == null) {
                first = side;
            } else if (first.getAxis() != side.getAxis()) {
                straight = false;
            }
        }
        return count == 2 && straight ? 1 : 0;
    }

    private static Site choose(
            List<Site> sites, Set<Long> used, StableRandom random,
            LightField lightField, int sourceY) {
        List<Site> available = new ArrayList<>();
        for (Site site : sites) {
            boolean near = false;
            for (long key : used) {
                int ux = (int) (key >> 32);
                int uz = (int) key;
                if (Math.max(Math.abs(site.x() - ux), Math.abs(site.z() - uz))
                        < MIN_SPACING) {
                    near = true;
                    break;
                }
            }
            if (!near) {
                available.add(site);
            }
        }
        if (available.isEmpty()) {
            return null;
        }
        int bestPriority = Integer.MAX_VALUE;
        for (Site site : available) {
            bestPriority = Math.min(bestPriority, site.priority());
        }
        List<Site> preferred = new ArrayList<>();
        for (Site site : available) {
            if (site.priority() == bestPriority) {
                preferred.add(site);
            }
        }
        int bestDistance = Integer.MIN_VALUE;
        List<Site> farthest = new ArrayList<>();
        for (Site site : preferred) {
            int distance = lightField.distanceAt(site.x(), sourceY, site.z());
            if (distance > bestDistance) {
                bestDistance = distance;
                farthest.clear();
                farthest.add(site);
            } else if (distance == bestDistance) {
                farthest.add(site);
            }
        }
        Site chosen = farthest.get(random.nextInt(farthest.size()));
        sites.remove(chosen);
        return chosen;
    }

    private static void removeNear(List<Site> sites, int x, int z) {
        sites.removeIf(site -> Math.max(Math.abs(site.x() - x),
                Math.abs(site.z() - z)) < MIN_SPACING);
    }

    private static String ownerAt(ComponentWorld world, int x, int y, int z) {
        return world.owners().get(new GridPos(x, y, z));
    }

    private record Site(int x, int z, int priority) {
    }
}
