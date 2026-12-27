package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.ComponentPlacement.StoreySpan;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;

/** Exterior wall lights prefer built corner faces before ordinary exterior walls. */
public final class ExteriorWallLightComponent extends ProfiledHouseComponent {
    public static final String ID = "exterior_wall_light";
    public static final String CHAPEL_ID = "chapel_exterior_wall_light";
    private static final int MIN_SPACING = 2;
    private final String id;
    private final boolean allowWallCorners;

    public ExteriorWallLightComponent() {
        this(ID, false);
    }

    ExteriorWallLightComponent(String id, boolean allowWallCorners) {
        this.id = id;
        this.allowWallCorners = allowWallCorners;
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public Phase phase() {
        return Phase.AFTER_OPENINGS;
    }

    @Override
    protected ComponentProfile profile(ComponentContext context) {
        return context.style().component(id);
    }

    @Override
    protected List<ComponentPlacement> planPlacements(
            ComponentContext context, ComponentSetting setting, ComponentWorld world) {
        ComponentProfile profile = profile(context);
        LightField lightField = LightField.of(context, world);
        List<ComponentPlacement> out = new ArrayList<>();
        for (int storey = 1; storey <= (context.twoStorey() ? 2 : 1); storey++) {
            List<RoomPlan> rooms = new ArrayList<>(
                    storey == 1 ? context.ground().floor().rooms()
                            : context.upper().orElseThrow().rooms().rooms());
            rooms.sort(Comparator.comparing(RoomPlan::id));
            BuildingShell shell = storey == 1
                    ? context.groundShell() : context.upperShell().orElseThrow();
            int storeyFloor = storey == 1 ? context.floorY() : context.upperY();
            int ceiling = storey == 1
                    ? (context.twoStorey() ? context.upperY() : context.roofY())
                    : context.roofY();
            StoreySpan span = new StoreySpan(
                    storey == 1 ? ComponentProfile.Anchor.STOREY_1
                            : ComponentProfile.Anchor.STOREY_2,
                    storeyFloor, ceiling);
            Set<Long> used = new HashSet<>();
            for (RoomPlan room : rooms) {
                ComponentRuleResolver.ResolvedRule rule = context.rule(room, id, storey);
                if (!rule.enabled() || rule.chance() <= 0 || rule.count().max() == 0) {
                    continue;
                }
                StableRandom random = new StableRandom(SeedResolver.derive(
                        context.seed(), "components." + id + "." + room.id() + "." + storey));
                if (!ComponentRuleResolver.roll(rule.chance(), random)) {
                    continue;
                }
                int wanted = ComponentRuleResolver.chooseCount(rule.count(), random);
                if (wanted <= 0) {
                    continue;
                }
                List<Candidate> cornerCandidates = candidates(
                        context, room, shell, profile, rule, span, world,
                        shell.structuralCells(), rooms, true);
                List<Candidate> wallCandidates = candidates(
                        context, room, shell, profile, rule, span, world,
                        shell.structuralCells(), rooms, false);
                for (int i = 0; i < wanted; i++) {
                    Candidate chosen = choose(cornerCandidates, used, random,
                            lightField);
                    if (chosen == null) {
                        chosen = choose(wallCandidates, used, random,
                                lightField);
                    }
                    if (chosen == null) {
                        break;
                    }
                    out.add(chosen.placement());
                    lightField.addSource(chosen.targetX(), chosen.sourceY(),
                            chosen.targetZ());
                    used.add(CellSet.columnKey(chosen.targetX(), chosen.targetZ()));
                    removeNear(cornerCandidates, chosen.targetX(), chosen.targetZ());
                    removeNear(wallCandidates, chosen.targetX(), chosen.targetZ());
                }
            }
        }
        return List.copyOf(out);
    }

    private List<Candidate> candidates(
            ComponentContext context, RoomPlan room, BuildingShell shell,
            ComponentProfile profile, ComponentRuleResolver.ResolvedRule rule,
            StoreySpan span, ComponentWorld world, CellSet structural,
            List<RoomPlan> rooms, boolean cornersOnly) {
        List<Site> sites = new ArrayList<>();
        if (cornersOnly) {
            RectInt bounds = room.bounds().orElseThrow();
            for (CellSet.Cell corner : room.cornerPostCells()) {
                if (!cornerSupportAt(world, corner.x(), corner.z(),
                        span.floorY(), span.ceilingY())) {
                    continue;
                }
                Direction outX = corner.x() < bounds.x0()
                        ? Direction.WEST : Direction.EAST;
                Direction outZ = corner.z() < bounds.z0()
                        ? Direction.NORTH : Direction.SOUTH;
                sites.add(new Site(room, corner.x(), corner.z(), outX, true));
                sites.add(new Site(room, corner.x(), corner.z(), outZ, true));
            }
        } else {
            for (Map.Entry<GridPos, WallInfo> entry : shell.walls().entrySet()) {
                WallInfo info = entry.getValue();
                if (!info.exterior() || !info.roomIds().contains(room.id())) {
                    continue;
                }
                Direction outside = shell.outsideDirection(entry.getKey().x(),
                        entry.getKey().z());
                if (outside != null) {
                    sites.add(new Site(room, entry.getKey().x(), entry.getKey().z(),
                            outside, false));
                }
            }
        }
        sites.sort(Comparator.comparingInt(Site::wallX)
                .thenComparingInt(Site::wallZ)
                .thenComparing(site -> site.outward().ordinal()));
        List<Candidate> out = new ArrayList<>();
        for (Site site : sites) {
            List<Integer> widths = profile.orderedWidths(rule.widthPriority());
            for (int width : widths) {
                ComponentProfile.WidthProfile variant = profile.widthVariant(width);
                if (variant == null) {
                    continue;
                }
                ComponentPlacement placement = ComponentPlacement.atWall(
                        site.room(), site.wallX(), site.wallZ(), site.outward(),
                        site.outward().getClockWise(), site.outward().getOpposite(),
                        width, List.of(span), false, ComponentPlacement.DEFAULT_PROFILE,
                        "", profile);
                if (valid(context, world, profile, variant, placement, site, span,
                        structural, rooms)) {
                    out.add(new Candidate(site, placement,
                            site.wallX() + site.outward().getStepX(),
                            lightSourceY(profile, variant, span),
                            site.wallZ() + site.outward().getStepZ()));
                }
                break;
            }
        }
        return out;
    }

    /** Lowest active non-NONE row of the variant; matches the hanging lantern Y. */
    private static int lightSourceY(
            ComponentProfile profile, ComponentProfile.WidthProfile variant, StoreySpan span) {
        int best = Integer.MAX_VALUE;
        for (Map.Entry<Integer, List<ComponentProfile.SectionSpec>> row
                : ComponentProfileRenderer.storeyRows(variant, span).entrySet()) {
            for (ComponentProfile.SectionSpec section : row.getValue()) {
                for (String line : section.grid()) {
                    for (int col = 0; col < line.length(); col++) {
                        if (profile.actionAt(line.charAt(col)).kind()
                                != ComponentProfile.TokenKind.NONE) {
                            best = Math.min(best, row.getKey());
                        }
                    }
                }
            }
        }
        return best == Integer.MAX_VALUE ? span.floorY() + 3 : best;
    }

    private boolean valid(
            ComponentContext context, ComponentWorld world,
            ComponentProfile profile, ComponentProfile.WidthProfile variant,
            ComponentPlacement placement, Site site, StoreySpan span,
            CellSet structural, List<RoomPlan> rooms) {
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
                        if (context.ground().towers() != null && context.ground().towers().reserve().contains(x, z)) {
                            return false;
                        }
                        if (structural.contains(x, z)) {
                            return false;
                        }
                        for (RoomPlan other : rooms) {
                            if (other.cells().contains(x, z)) {
                                return false;
                            }
                        }
                        if (world.get(context.toLocal(x, y, z)) != null) {
                            return false;
                        }
                        String owner = ownerAt(world, site.wallX(), y, site.wallZ());
                        if (site.corner() ? !isCornerSupport(owner) : !"wall".equals(owner)) {
                            return false;
                        }
                    }
                }
            }
        }
        if (hasOpeningOwner(world, site.wallX(), site.wallZ(),
                span.floorY(), span.ceilingY())) {
            return false;
        }
        int tx = site.wallX() + site.outward().getStepX();
        int tz = site.wallZ() + site.outward().getStepZ();
        for (CellSet.Cell door : world.doorColumns(span.floorY(), span.ceilingY())) {
            if (Math.max(Math.abs(tx - door.x()), Math.abs(tz - door.z())) < 2) {
                return false;
            }
        }
        return true;
    }

    private boolean cornerSupportAt(
            ComponentWorld world, int x, int z, int floorY, int ceilingY) {
        for (int y = floorY + 1; y < ceilingY; y++) {
            if (isCornerSupport(ownerAt(world, x, y, z))) {
                return true;
            }
        }
        return false;
    }

    private boolean isCornerSupport(String owner) {
        return owner != null && (owner.startsWith("corner.post")
                || allowWallCorners && owner.equals("wall"));
    }

    private static boolean hasOpeningOwner(
            ComponentWorld world, int x, int z, int floorY, int ceilingY) {
        for (Map.Entry<GridPos, String> entry : world.owners().entrySet()) {
            GridPos pos = entry.getKey();
            if (pos.x() != x || pos.z() != z
                    || pos.y() < floorY || pos.y() >= ceilingY) {
                continue;
            }
            String owner = entry.getValue();
            if (owner.startsWith("door.") || owner.startsWith("component.")
                    || owner.startsWith("roof.")) {
                return true;
            }
        }
        return false;
    }

    private static String ownerAt(ComponentWorld world, int x, int y, int z) {
        return world.owners().get(new GridPos(x, y, z));
    }

    private static Candidate choose(
            List<Candidate> candidates, Set<Long> used, StableRandom random,
            LightField lightField) {
        List<Candidate> available = new ArrayList<>();
        for (Candidate candidate : candidates) {
            boolean near = false;
            for (long key : used) {
                int ux = (int) (key >> 32);
                int uz = (int) key;
                if (Math.max(Math.abs(candidate.targetX() - ux),
                        Math.abs(candidate.targetZ() - uz)) < MIN_SPACING) {
                    near = true;
                    break;
                }
            }
            if (!near) {
                available.add(candidate);
            }
        }
        if (available.isEmpty()) {
            return null;
        }
        int bestDistance = Integer.MIN_VALUE;
        List<Candidate> farthest = new ArrayList<>();
        for (Candidate candidate : available) {
            int distance = lightField.distanceAt(
                    candidate.targetX(), candidate.sourceY(), candidate.targetZ());
            if (distance > bestDistance) {
                bestDistance = distance;
                farthest.clear();
                farthest.add(candidate);
            } else if (distance == bestDistance) {
                farthest.add(candidate);
            }
        }
        Candidate chosen = farthest.get(random.nextInt(farthest.size()));
        candidates.remove(chosen);
        return chosen;
    }

    private static void removeNear(List<Candidate> candidates, int x, int z) {
        candidates.removeIf(candidate -> Math.max(Math.abs(candidate.targetX() - x),
                Math.abs(candidate.targetZ() - z)) < MIN_SPACING);
    }

    private record Site(
            RoomPlan room, int wallX, int wallZ, Direction outward, boolean corner) {
    }

    private record Candidate(
            Site site, ComponentPlacement placement, int targetX, int sourceY, int targetZ) {
    }
}
