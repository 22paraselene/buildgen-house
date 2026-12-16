package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.plan.ComponentPlacement.StoreySpan;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import net.minecraft.core.Direction;

/**
 * Places a dormer on one top-roof slope. The component itself only chooses the
 * slope site and width; every wall, glass and miniature roof block comes from
 * the style pack's {@code dormer} layer table.
 */
public final class DormerComponent extends ProfiledHouseComponent {
    public static final String ID = "dormer";
    /** Table rows 0..4: front/downslope, anchor, then three rows upslope. */
    static final int DEPTH = 5;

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
        int storeyNumber = context.twoStorey() ? 2 : 1;
        ComponentRuleResolver.ResolvedRule rule = context.rule(ID, storeyNumber);
        if (!rule.enabled() || rule.chance() <= 0) {
            return List.of();
        }
        StableRandom random = new StableRandom(
                SeedResolver.derive(context.seed(), "components.dormer"));
        if (!ComponentRuleResolver.roll(rule.chance(), random)) {
            return List.of();
        }
        int wanted = ComponentRuleResolver.chooseCount(rule.count(), random);
        if (wanted <= 0) {
            return List.of();
        }
        List<Integer> widths = orderedWidths(context, rule.widthPriority());
        List<Candidate> candidates = candidates(context, world, widths);
        if (candidates.isEmpty()) {
            return List.of();
        }
        List<Candidate> setBack = new ArrayList<>();
        for (Candidate candidate : candidates) {
            if (!candidate.frontOnEdge()) {
                setBack.add(candidate);
            }
        }
        List<Candidate> remaining = new ArrayList<>(setBack.isEmpty() ? candidates : setBack);
        StableRandom pick = new StableRandom(
                SeedResolver.derive(context.seed(), "components.dormer.pick"));
        List<ComponentPlacement> out = new ArrayList<>();
        while (out.size() < wanted && !remaining.isEmpty()) {
            Candidate chosen = remaining.remove(pick.nextInt(remaining.size()));
            out.add(chosen.placement());
            remaining.removeIf(other -> overlaps(other.footprint(), chosen.footprint()));
        }
        return List.copyOf(out);
    }

    private static List<Integer> orderedWidths(
            ComponentContext context, List<Integer> widthPriority) {
        List<Integer> available = new ArrayList<>();
        for (ComponentProfile.WidthProfile variant
                : context.style().component(ID).widths()) {
            available.add(variant.width());
        }
        if (widthPriority == null || widthPriority.isEmpty()) {
            return available;
        }
        List<Integer> ordered = new ArrayList<>();
        for (int width : widthPriority) {
            if (available.contains(width) && !ordered.contains(width)) {
                ordered.add(width);
            }
        }
        return ordered.isEmpty() ? available : ordered;
    }

    private static List<Candidate> candidates(
            ComponentContext context, ComponentWorld world, List<Integer> widths) {
        RoofPlan roof = context.topRoof();
        ComponentProfile profile = context.style().component(ID);
        List<Candidate> out = new ArrayList<>();
        for (RoofPlan.Piece piece : roof.pieces()) {
            if (piece.leanShape() != RoofPlan.LeanShape.GABLE) {
                continue;
            }
            for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry
                    : roof.cells().entrySet()) {
                RoofPlan.Column column = entry.getKey();
                RoofPlan.RoofCell cell = entry.getValue();
                if (cell.owner() != piece || cell.role() != RoofPlan.Role.SLOPE
                        || cell.facing() == null) {
                    continue;
                }
                Direction inward = cell.facing();
                if (!slopeMatches(piece, inward)) {
                    continue;
                }
                Direction tangent = inward.getClockWise();
                for (int width : widths) {
                    if (!hasWidth(profile, width)) {
                        continue;
                    }
                    ComponentPlacement placement = new ComponentPlacement(
                            null, column.x(), column.z(), inward, tangent,
                            inward.getOpposite(), width,
                            List.of(new StoreySpan(ComponentProfile.Anchor.STOREY_1,
                                    context.floorY(), context.roofY())),
                            false);
                    Candidate candidate = validate(context, world, roof, profile, piece,
                            placement, cell.y());
                    if (candidate != null) {
                        out.add(candidate);
                    }
                }
            }
        }
        return out;
    }

    private static boolean hasWidth(ComponentProfile profile, int width) {
        for (ComponentProfile.WidthProfile variant : profile.widths()) {
            if (variant.width() == width) {
                return true;
            }
        }
        return false;
    }

    /** A ridge along X rises along Z, and a ridge along Z rises along X. */
    private static boolean slopeMatches(RoofPlan.Piece piece, Direction inward) {
        return piece.ridgeAxis() == RoofPlan.RidgeAxis.X
                ? inward.getAxis() == Direction.Axis.Z
                : inward.getAxis() == Direction.Axis.X;
    }

    private static Candidate validate(
            ComponentContext context, ComponentWorld world, RoofPlan roof,
            ComponentProfile profile, RoofPlan.Piece piece, ComponentPlacement placement,
            int anchorY) {
        int half = (placement.width() - 1) / 2;
        int minY = anchorY - 1;
        int maxY = anchorY + DEPTH - 1;
        List<int[]> footprint = new ArrayList<>();
        boolean frontOnEdge = false;
        for (int depth = 0; depth < DEPTH; depth++) {
            int expectedY = anchorY + depth - 1;
            for (int turn = -half; turn <= half; turn++) {
                int[] cell = placement.cell(depth, turn);
                RoofPlan.Column column = new RoofPlan.Column(cell[0], cell[1]);
                RoofPlan.RoofCell surface = roof.cells().get(column);
                if (surface == null || surface.owner() != piece
                        || surface.role() != RoofPlan.Role.SLOPE
                        || surface.facing() != placement.inward()
                        || surface.y() != expectedY
                        || !piece.rect().contains(cell[0], cell[1])
                        || !insideGableMargin(piece, cell[0], cell[1])) {
                    return null;
                }
                OptionalInt indexY = context.roofSurfaces().surfaceY(cell[0], cell[1]);
                if (indexY.isEmpty() || indexY.getAsInt() != expectedY) {
                    return null;
                }
                if (!clearOfOtherBlocks(context, world, cell[0], cell[1], minY, maxY)) {
                    return null;
                }
                footprint.add(cell);
                if (depth == 0 && onLowEdge(piece, cell[0], cell[1], placement.inward())) {
                    frontOnEdge = true;
                }
            }
        }
        return new Candidate(placement, List.copyOf(footprint), frontOnEdge);
    }

    /** Keep the dormer off the gable wall planes at both ridge-axis ends. */
    private static boolean insideGableMargin(RoofPlan.Piece piece, int x, int z) {
        if (piece.ridgeAxis() == RoofPlan.RidgeAxis.X) {
            return x >= piece.rect().x0() + 1 && x <= piece.rect().x1() - 2;
        }
        return z >= piece.rect().z0() + 1 && z <= piece.rect().z1() - 2;
    }

    private static boolean onLowEdge(
            RoofPlan.Piece piece, int x, int z, Direction inward) {
        return switch (inward) {
            case NORTH -> z == piece.rect().z1() - 1;
            case SOUTH -> z == piece.rect().z0();
            case EAST -> x == piece.rect().x0();
            case WEST -> x == piece.rect().x1() - 1;
            default -> false;
        };
    }

    private static boolean clearOfOtherBlocks(
            ComponentContext context, ComponentWorld world, int x, int z,
            int minY, int maxY) {
        for (int y = minY; y <= maxY; y++) {
            BlockIntent current = world.get(new LocalPos(
                    x, y - context.floorY(), z + HouseBlockPlanner.FORWARD_OFFSET));
            if (current != null && !current.owner().startsWith("roof")) {
                return false;
            }
        }
        return true;
    }

    private static boolean overlaps(List<int[]> a, List<int[]> b) {
        Set<Long> keys = new HashSet<>();
        for (int[] cell : b) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    keys.add(key(cell[0] + dx, cell[1] + dz));
                }
            }
        }
        for (int[] cell : a) {
            if (keys.contains(key(cell[0], cell[1]))) {
                return true;
            }
        }
        return false;
    }

    private static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xFFFFFFFFL);
    }

    private record Candidate(
            ComponentPlacement placement, List<int[]> footprint, boolean frontOnEdge) {
    }
}
