package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.geom.CellSet;
import com.buildgen.plan.ComponentPlacement.StoreySpan;
import com.buildgen.seed.SeedResolver;
import com.buildgen.style.MaterialSlot;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;

/**
 * Interior wall lights supplement the light field left by structural lights,
 * ceiling pendants, furniture lamps and every other planned emitter. Wall
 * sconces are only supplementary: a room with enough block light at every
 * candidate receives none. When light is missing, the darkest eligible face is
 * chosen first (farther from existing sources on ties), then its actual
 * emission is added to the field before considering another fixture.
 */
public final class WallLightComponent extends ProfiledHouseComponent {
    public static final String ID = "wall_light";
    private static final List<Direction> INWARD_DIRECTIONS = List.of(
            Direction.EAST, Direction.SOUTH, Direction.WEST, Direction.NORTH);

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Phase phase() {
        return Phase.AFTER_FURNITURE;
    }

    @Override
    protected ComponentProfile profile(ComponentContext context) {
        return context.style().component(ID);
    }

    @Override
    protected List<ComponentPlacement> planPlacements(
            ComponentContext context, ComponentSetting setting, ComponentWorld world) {
        ComponentProfile profile = profile(context);
        ComponentProfile.LightingSpec lighting = profile.lighting();
        if (lighting == null
                || lighting.mode() != ComponentProfile.LightingMode.SUPPLEMENT) {
            throw new com.buildgen.config.ConfigException("component 'wall_light' needs "
                    + "lighting.mode 'supplement' with lightToken/mountToken and supplement weights");
        }
        LightField lightField = LightField.of(context, world);
        ComponentProfile.TokenAction lanternAction = profile.actionAt(lighting.lightToken());
        MaterialSlot lanternSlot = lanternAction.slot();
        BlockSpec lanternBlock = lanternSlot == null ? null
                : context.materials().find(lanternSlot);
        int wallEmission = lanternBlock == null
                ? 0 : context.lightEmission().emission(lanternBlock);
        int cabinetClearance = profile.cabinetClearance();
        Set<GridPos> cabinetCells = cabinetCells(context, world);
        List<ComponentPlacement> out = new ArrayList<>();
        int storeys = context.twoStorey() ? 2 : 1;
        for (int storey = 1; storey <= storeys; storey++) {
            List<RoomPlan> rooms = new ArrayList<>(
                    storey == 1 ? context.ground().floor().rooms()
                            : context.upper().orElseThrow().rooms().rooms());
            rooms.sort(Comparator.comparing(RoomPlan::id));
            int storeyFloor = storey == 1 ? context.floorY() : context.upperY();
            int ceiling = storey == 1
                    ? (context.twoStorey() ? context.upperY() : context.roofY())
                    : context.roofY();
            StoreySpan span = new StoreySpan(
                    storey == 1 ? ComponentProfile.Anchor.STOREY_1
                            : ComponentProfile.Anchor.STOREY_2,
                    storeyFloor, ceiling);
            for (RoomPlan room : rooms) {
                ComponentRuleResolver.ResolvedRule rule = context.rule(room, ID, storey);
                if (!rule.enabled() || rule.chance() <= 0 || rule.count().max() == 0) {
                    continue;
                }
                StableRandom random = new StableRandom(SeedResolver.derive(
                        context.seed(), "components." + ID + "." + room.id() + "." + storey));
                if (!ComponentRuleResolver.roll(rule.chance(), random)) {
                    continue;
                }
                int wanted = ComponentRuleResolver.chooseCount(rule.count(), random);
                if (wanted <= 0) {
                    continue;
                }
                List<Candidate> candidates = candidates(
                        context, world, profile, room, rule, span, cabinetCells,
                        cabinetClearance, lighting);
                Set<Long> used = new HashSet<>();
                for (int i = 0; i < wanted; i++) {
                    Candidate chosen = choose(candidates, used, random, lightField, lighting);
                    if (chosen == null) {
                        break;
                    }
                    out.add(chosen.placement());
                    lightField.addSource(
                            chosen.lanternX(), chosen.lanternY(), chosen.lanternZ(),
                            wallEmission);
                    used.add(CellSet.columnKey(chosen.lanternX(), chosen.lanternZ()));
                    candidates.remove(chosen);
                }
            }
        }
        return List.copyOf(out);
    }

    private static List<Candidate> candidates(
            ComponentContext context, ComponentWorld world, ComponentProfile profile,
            RoomPlan room, ComponentRuleResolver.ResolvedRule rule, StoreySpan span,
            Set<GridPos> cabinetCells, int cabinetClearance,
            ComponentProfile.LightingSpec lighting) {
        List<CellSet.Cell> cells = new ArrayList<>();
        for (CellSet.Cell cell : room.cells()) {
            cells.add(cell);
        }
        cells.sort(Comparator.comparingInt(CellSet.Cell::x)
                .thenComparingInt(CellSet.Cell::z));
        List<Candidate> out = new ArrayList<>();
        List<Integer> widths = profile.orderedWidthsWithFallback(rule.widthPriority());
        for (CellSet.Cell cell : cells) {
            for (Direction inward : INWARD_DIRECTIONS) {
                int wallX = cell.x() - inward.getStepX();
                int wallZ = cell.z() - inward.getStepZ();
                for (int width : widths) {
                    ComponentProfile.WidthProfile variant = profile.widthVariant(width);
                    if (variant == null) {
                        continue;
                    }
                    ComponentPlacement placement = ComponentPlacement.atWall(
                            room, wallX, wallZ, inward, inward.getClockWise(),
                            inward.getOpposite(), width, List.of(span), true,
                            ComponentPlacement.DEFAULT_PROFILE, "", profile);
                    Candidate candidate = validate(
                            context, world, profile, variant, placement, room, wallX, wallZ,
                            cabinetCells, cabinetClearance, lighting);
                    if (candidate != null) {
                        out.add(candidate);
                        break;
                    }
                }
            }
        }
        return out;
    }

    private static Candidate validate(
            ComponentContext context, ComponentWorld world, ComponentProfile profile,
            ComponentProfile.WidthProfile variant, ComponentPlacement placement,
            RoomPlan room, int wallX, int wallZ, Set<GridPos> cabinetCells,
            int cabinetClearance, ComponentProfile.LightingSpec lighting) {
        Target lantern = null;
        List<GridPos> occupied = new ArrayList<>();
        int bracketY = Integer.MIN_VALUE;
        int supports = 0;
        for (Map.Entry<Integer, List<ComponentProfile.SectionSpec>> row
                : ComponentProfileRenderer.storeyRows(variant, placement.storeys().get(0))
                        .entrySet()) {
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
                        if (!room.cells().contains(cell[0], cell[1])) {
                            return null;
                        }
                        BlockIntent existing = world.get(
                                context.toLocal(cell[0], y, cell[1]));
                        // Explicit AIR reserves a cleared cell, such as a
                        // cabinet window row; wall lights require vacant cells.
                        if (existing != null) {
                            return null;
                        }
                        Target target = new Target(cell[0], y, cell[1], token);
                        if (token == lighting.lightToken()) {
                            if (lantern == null || y < lantern.y()) {
                                lantern = target;
                            }
                        } else {
                            supports++;
                            if (lighting.mountToken() == null
                                    || token == lighting.mountToken()) {
                                bracketY = Math.max(bracketY, y);
                            }
                        }
                        occupied.add(new GridPos(cell[0], y, cell[1]));
                    }
                }
            }
        }
        if (supports == 0 || lantern == null || bracketY == Integer.MIN_VALUE) {
            return null;
        }
        String wallOwner = world.owners().get(new GridPos(wallX, bracketY, wallZ));
        if (!"wall".equals(wallOwner)) {
            return null;
        }
        // The bracket must sit above the lantern, both directly on the same
        // interior wall face.
        if (bracketY < lantern.y() + 1) {
            return null;
        }
        if (cabinetClearance > 0) {
            for (GridPos light : occupied) {
                for (GridPos cabinet : cabinetCells) {
                    int distance = Math.max(Math.abs(light.x() - cabinet.x()),
                            Math.max(Math.abs(light.y() - cabinet.y()),
                                    Math.abs(light.z() - cabinet.z())));
                    if (distance <= cabinetClearance) {
                        return null;
                    }
                }
            }
        }
        return new Candidate(
                placement, lantern.x(), lantern.y(), lantern.z());
    }

    /**
     * All placed cabinet blocks on any storey, including wall shelves, tops and
     * cabinet-owned fixtures. Foreground chairs carry the cabinet owner too but
     * are seating rather than cabinet footprint. Owners come from the loaded
     * style's cabinet list so new cabinet templates inherit the clearance rule.
     */
    private static Set<GridPos> cabinetCells(ComponentContext context, ComponentWorld world) {
        Set<String> owners = new HashSet<>();
        for (String id : context.style().cabinetTemplates().keySet()) {
            owners.add("component." + id);
        }
        Set<GridPos> cells = new HashSet<>();
        for (BlockIntent intent : world.values()) {
            if (!owners.contains(intent.owner())
                    || intent.state().id().equals("minecraft:air")
                    || intent.state().id().endsWith("_chair")) {
                continue;
            }
            cells.add(new GridPos(
                    context.planX(intent.pos()), context.planY(intent.pos()),
                    context.planZ(intent.pos())));
        }
        return cells;
    }

    private static Candidate choose(
            List<Candidate> candidates, Set<Long> used, StableRandom random,
            LightField lightField, ComponentProfile.LightingSpec lighting) {
        long bestScore = Long.MIN_VALUE;
        List<Candidate> farthest = new ArrayList<>();
        for (Candidate candidate : candidates) {
            boolean near = false;
            for (long key : used) {
                int ux = (int) (key >> 32);
                int uz = (int) key;
                if (Math.max(Math.abs(candidate.lanternX() - ux),
                        Math.abs(candidate.lanternZ() - uz)) < lighting.minSpacing()) {
                    near = true;
                    break;
                }
            }
            if (near) {
                continue;
            }
            int distance = lightField.distanceAt(
                    candidate.lanternX(), candidate.lanternY(), candidate.lanternZ());
            if (distance < 0) {
                continue;
            }
            int brightness = lightField.brightnessAt(candidate.lanternX(),
                    candidate.lanternY(), candidate.lanternZ());
            if (brightness < 0 || brightness >= lighting.minExistingBrightness()) {
                continue;
            }
            long score = (long) (15 - brightness) * lighting.brightnessWeight()
                    + (long) distance * lighting.distanceWeight();
            if (score > bestScore) {
                bestScore = score;
                farthest.clear();
                farthest.add(candidate);
            } else if (score == bestScore) {
                farthest.add(candidate);
            }
        }
        return farthest.isEmpty() ? null : farthest.get(random.nextInt(farthest.size()));
    }

    private record Target(int x, int y, int z, char token) {
    }

    private record Candidate(
            ComponentPlacement placement, int lanternX, int lanternY, int lanternZ) {
    }
}
