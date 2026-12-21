package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.seed.SeedResolver;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.StylePack;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.core.Direction;

/**
 * Open-front blacksmith shack attached to the outermost building wall near the
 * entrance. It is planned after the ordinary house is complete: the host keeps
 * all of its own walls/roof, and the shack adds only an outdoor extension.
 *
 * <p>All four sides are virtual wall lines only: the open shed adds no walls.
 * Its nominal interior is a fixed near-square 9x9; a grid search places every
 * template registered with {@code placement.type="shack"} on the three usable
 * wall lines while keeping the entrance-side threshold walkable. Only when new
 * furniture cannot fit the nominal square may the component try larger squares
 * outward; it never shrinks or hardcodes which template goes on which wall.</p>
 */
public final class ShackComponent implements HouseComponent {
    public static final String ID = "shack";
    public static final String OWNER = "component." + ID;
    public static final String STRUCTURE_OWNER = OWNER + ".structure";
    public static final String FURNITURE_OWNER = OWNER + ".furniture.";
    /** Above ordinary roof/light components: the shed canopy intentionally replaces an eave row. */
    static final int PRIORITY = HouseBlockPlanner.COMPONENT_PRIORITY + 20;
    /** Fixed near-square nominal interior; never shrinks below this. */
    public static final int NOMINAL_INTERIOR_WIDTH = 9;
    public static final int NOMINAL_INTERIOR_DEPTH = 9;
    /** Only if newly registered shack furniture cannot fit the nominal square may it grow outward. */
    private static final int MAX_OUTWARD_GROWTH = 8;
    private static final BlockSpec COBBLESTONE = BlockSpec.of("minecraft:cobblestone");

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Phase phase() {
        // Reads the completed house intents so existing walls, rock blocks and furniture win.
        return Phase.AFTER_FURNITURE;
    }

    @Override
    public void attach(ComponentContext context, ComponentSetting setting, List<BlockIntent> out) {
        ComponentRuleResolver.ResolvedRule rule = context.rule(ID, 1);
        if (!rule.enabled() || rule.chance() <= 0 || rule.count().max() <= 0) {
            return;
        }
        StableRandom random = new StableRandom(SeedResolver.derive(context.seed(),
                "components." + ID));
        if (!ComponentRuleResolver.roll(rule.chance(), random)) {
            return;
        }
        List<FurniturePiece> pieces = pieces(context);
        if (pieces.isEmpty()) {
            return;
        }
        ComponentWorld world = ComponentWorld.of(out, context.floorY());
        ShackPlan shack = null;
        List<ShackFurniturePacker.Placement> layout = List.of();
        for (int extra = 0; extra <= MAX_OUTWARD_GROWTH && shack == null; extra++) {
            int width = NOMINAL_INTERIOR_WIDTH + extra;
            int depth = NOMINAL_INTERIOR_DEPTH + extra;
            List<ShackFurniturePacker.Placement> packed =
                    ShackFurniturePacker.pack(width, depth, pieces);
            if (packed.size() != pieces.size()) {
                continue;
            }
            Optional<ShackPlan> selected = choosePlan(context, width, depth, world);
            if (selected.isPresent()) {
                shack = selected.get();
                layout = packed;
            }
        }
        if (shack == null) {
            return;
        }
        MaterialPalette palette = context.materials();
        out.addAll(structure(context, shack, palette));
        out.addAll(ShackRoofPlanner.plan(context, shack, palette));
        out.addAll(furniture(context, shack, layout));
    }

    /** Template-derived footprint: one width variant, height = highest non-empty section. */
    record FurniturePiece(String id, ComponentProfile profile, int width, int depth, int height) {
        FurniturePiece {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(profile, "profile");
            if (width < 1 || depth < 1 || height < 1) {
                throw new IllegalArgumentException("furniture footprint must be positive");
            }
        }
    }

    static List<FurniturePiece> pieces(ComponentContext context) {
        return pieces(context.style());
    }

    /** Every furniture template opted into shed placement, independent of a house instance. */
    static List<FurniturePiece> pieces(StylePack style) {
        List<FurniturePiece> pieces = new ArrayList<>();
        for (Map.Entry<String, ComponentProfile> entry
                : style.furnitureTemplates().entrySet()) {
            ComponentProfile profile = entry.getValue();
            if (!"shack".equals(profile.placement()) || profile.widths().isEmpty()) {
                continue;
            }
            String id = entry.getKey();
            ComponentProfile.WidthProfile variant = profile.widths().get(0);
            int depth = 0;
            int height = 0;
            for (ComponentProfile.SectionSpec section : variant.sections()) {
                depth = Math.max(depth, section.grid().size());
                height = Math.max(height, section.offset());
            }
            pieces.add(new FurniturePiece(id, profile, variant.width(), depth, height));
        }
        pieces.sort(java.util.Comparator.comparing(FurniturePiece::id));
        return List.copyOf(pieces);
    }

    /**
     * Picks the nearest usable exterior side and tangent offset. Full footprint
     * (lateral roof overhang and the front eave row included) must stay in the
     * planning site, must not overlap the porch, and on the entrance side must
     * not cross the exit corridor projected from the landing.
     */
    static Optional<ShackPlan> choosePlan(ComponentContext context, int width, int depth,
            ComponentWorld existing) {
        RectInt site = HouseGenerator.SITE.bounds().orElseThrow();
        RectInt building = context.groundShell().structuralCells().bounds().orElseThrow();
        BoundaryEdge entrance = context.ground().entranceAnchor();
        RectInt landing = context.ground().entryLanding().bounds().orElseThrow();
        Side entranceSide = entrance.side();
        ShackPlan best = null;
        long bestScore = Long.MAX_VALUE;
        for (Side side : Side.values()) {
            Direction inward = Orientation.directionOf(side);
            Direction tangent = inward.getCounterClockWise();
            boolean tangentAlongX = tangent.getAxis() == Direction.Axis.X;
            int siteMin = tangentAlongX ? site.x0() : site.z0();
            int siteMax = tangentAlongX ? site.x1() : site.z1();
            for (int t0 = siteMin - width - 2; t0 <= siteMax + width + 2; t0++) {
                int ax;
                int az;
                switch (side) {
                    case NORTH -> {
                        ax = t0;
                        az = building.z0() - 1;
                    }
                    case SOUTH -> {
                        ax = t0;
                        az = building.z1();
                    }
                    case EAST -> {
                        ax = building.x1();
                        az = t0;
                    }
                    case WEST -> {
                        ax = building.x0() - 1;
                        az = t0;
                    }
                    default -> throw new IllegalStateException();
                }
                ShackPlan candidate = new ShackPlan(side, inward, tangent, ax, az, width, depth,
                        context.floorY());
                if (!footprintInsideSite(candidate, site) || overlapsLanding(candidate, landing)) {
                    continue;
                }
                if (!clearOfExisting(context, candidate, existing)) {
                    continue;
                }
                int tangentMin = Integer.MAX_VALUE;
                int tangentMax = Integer.MIN_VALUE;
                for (int d = -1; d <= depth; d++) {
                    for (int c = -1; c <= width; c++) {
                        int value = tangentAlongX ? candidate.x(d, c) : candidate.z(d, c);
                        tangentMin = Math.min(tangentMin, value);
                        tangentMax = Math.max(tangentMax, value);
                    }
                }
                if (side == entranceSide) {
                    int exitMin = tangentAlongX ? landing.x0() : landing.z0();
                    int exitMax = (tangentAlongX ? landing.x1() : landing.z1()) - 1;
                    // The back wall must not cut across the path from the entry landing.
                    if (!(tangentMax < exitMin || tangentMin > exitMax)) {
                        continue;
                    }
                }
                RectInt interior = candidate.interior();
                int dx = entrance.x() < interior.x0() ? interior.x0() - entrance.x()
                        : entrance.x() >= interior.x1() ? entrance.x() - interior.x1() + 1 : 0;
                int dz = entrance.z() < interior.z0() ? interior.z0() - entrance.z()
                        : entrance.z() >= interior.z1() ? entrance.z() - interior.z1() + 1 : 0;
                int sidePenalty = side == entranceSide ? 0
                        : side == entranceSide.opposite() ? 10 : 4;
                int buildingMin = tangentAlongX ? building.x0() : building.z0();
                int buildingMax = (tangentAlongX ? building.x1() : building.z1()) - 1;
                int outside = 0;
                for (int c = -1; c <= width; c++) {
                    int value = tangentAlongX ? candidate.x(0, c) : candidate.z(0, c);
                    if (value < buildingMin || value > buildingMax) {
                        outside++;
                    }
                }
                long score = (long) (dx + dz) * 10 + sidePenalty * 10L + outside;
                if (score < bestScore
                        || score == bestScore && best != null
                        && side.ordinal() < best.side().ordinal()) {
                    best = candidate;
                    bestScore = score;
                }
            }
        }
        return Optional.ofNullable(best);
    }

    /**
     * The annex is additive: its floor, posts, canopy and furniture volume must be
     * free of structural host intents (walls, floors, chimney, overhang braces).
     * A roof eave or exterior-wall light hanging over the same outdoor cells is
     * soft: the shed canopy may replace it so the shed can lean directly under
     * the house eave. Shared wall-baseline intents are always kept.
     */
    private static boolean clearOfExisting(ComponentContext context, ShackPlan shack,
            ComponentWorld existing) {
        int floorY = shack.floorY();
        for (int d = 0; d < shack.depth(); d++) {
            for (int c = 0; c < shack.width(); c++) {
                for (int dy = 0; dy < ShackRoofPlanner.POST_BLOCKS; dy++) {
                    BlockIntent occupied = existing.get(context.toLocal(shack.x(d, c),
                            floorY + dy, shack.z(d, c)));
                    if (hardExisting(occupied)) {
                        return false;
                    }
                }
            }
        }
        for (int c = -1; c <= shack.width(); c++) {
            for (int d = 0; d < shack.depth(); d++) {
                BlockIntent occupied = existing.get(context.toLocal(shack.x(d, c),
                        floorY + ShackRoofPlanner.MAIN_ABOVE_FLOOR, shack.z(d, c)));
                if (hardExisting(occupied)) {
                    return false;
                }
            }
            BlockIntent occupied = existing.get(context.toLocal(shack.x(shack.depth(), c),
                    floorY + ShackRoofPlanner.EAVE_ABOVE_FLOOR, shack.z(shack.depth(), c)));
            if (hardExisting(occupied)) {
                return false;
            }
        }
        return true;
    }

    private static boolean hardExisting(BlockIntent intent) {
        if (intent == null) {
            return false;
        }
        String owner = intent.owner();
        return !(owner.equals("roof") || owner.startsWith("roof.upper")
                || owner.equals("component.exterior_wall_light"));
    }

    private static boolean footprintInsideSite(ShackPlan shack, RectInt site) {
        for (int d = -1; d <= shack.depth(); d++) {
            for (int c = -1; c <= shack.width(); c++) {
                if (!site.contains(shack.x(d, c), shack.z(d, c))) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean overlapsLanding(ShackPlan shack, RectInt landing) {
        // Only real floor/columns/roof contact matters here; the exterior wall baseline
        // against the building is covered by the exit-corridor rule on the entry side.
        for (int d = 0; d <= shack.depth(); d++) {
            for (int c = -1; c <= shack.width(); c++) {
                if (landing.contains(shack.x(d, c), shack.z(d, c))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static List<BlockIntent> structure(ComponentContext context, ShackPlan shack,
            MaterialPalette palette) {
        List<BlockIntent> out = new ArrayList<>();
        BlockSpec logBase = palette.cornerPost();
        Map<String, String> logProps = new LinkedHashMap<>(logBase.properties());
        logProps.put("axis", "y");
        BlockSpec log = BlockSpec.with(logBase.id(), logProps);
        int floorY = shack.floorY();
        // Cobblestone floor: the NBT y=0 pads of all four fixtures are supplied here.
        for (int d = 0; d < shack.depth(); d++) {
            for (int c = 0; c < shack.width(); c++) {
                if (isPostCell(shack, d, c)) {
                    continue;
                }
                out.add(new BlockIntent(context.toLocal(shack.x(d, c), floorY, shack.z(d, c)),
                        COBBLESTONE, STRUCTURE_OWNER, PRIORITY));
            }
        }
        for (int i = 0; i < 2; i++) {
            int c = shack.postCol(i);
            for (int y = floorY; y < floorY + ShackRoofPlanner.POST_BLOCKS; y++) {
                out.add(new BlockIntent(context.toLocal(shack.x(shack.depth() - 1, c), y,
                        shack.z(shack.depth() - 1, c)), log, STRUCTURE_OWNER,
                        PRIORITY));
            }
        }
        // No walls: all four sides are only virtual placement lines. Where the baseline
        // coincides with a real host wall, the host's own intents simply remain untouched.
        return out;
    }

    private static boolean isPostCell(ShackPlan shack, int depth, int col) {
        return depth == shack.depth() - 1 && (col == 0 || col == shack.width() - 1);
    }

    private static List<BlockIntent> furniture(ComponentContext context, ShackPlan shack,
            List<ShackFurniturePacker.Placement> layout) {
        List<BlockIntent> out = new ArrayList<>();
        for (ShackFurniturePacker.Placement placed : layout) {
            FurniturePiece piece = placed.piece();
            String owner = FURNITURE_OWNER + piece.id();
            ComponentProfile profile = piece.profile();
            TokenStateResolver resolver = new TokenStateResolver(context, profile);
            Direction frameInward;
            Direction frameTangent;
            int originDepth;
            int originCol;
            switch (placed.wall()) {
                case BACK -> {
                    frameInward = shack.inward();
                    frameTangent = shack.tangent();
                    originDepth = placed.startRow();
                    originCol = placed.startCol();
                }
                case LEFT -> {
                    frameInward = shack.tangent();
                    frameTangent = shack.inward().getOpposite();
                    originDepth = placed.startRow() + piece.width() - 1;
                    originCol = 0;
                }
                case RIGHT -> {
                    frameInward = shack.tangent().getOpposite();
                    frameTangent = shack.inward();
                    originDepth = placed.startRow();
                    originCol = shack.width() - 1;
                }
                default -> throw new IllegalStateException();
            }
            int anchorX = shack.x(originDepth, originCol);
            int anchorZ = shack.z(originDepth, originCol);
            ComponentPlacement placement = new ComponentPlacement(null, anchorX, anchorZ,
                    frameInward, frameTangent, frameInward.getOpposite(), piece.width(),
                    List.of(new ComponentPlacement.StoreySpan(ComponentProfile.Anchor.STOREY_1,
                            shack.floorY(), shack.floorY() + piece.height() + 1)),
                    false, "", owner);
            for (ComponentProfile.SectionSpec section : profile.widths().get(0).sections()) {
                int y = shack.floorY() + section.offset();
                for (int localDepth = 0; localDepth < section.grid().size(); localDepth++) {
                    String row = section.grid().get(localDepth);
                    for (int col = 0; col < piece.width(); col++) {
                        char glyph = row.charAt(col);
                        ComponentProfile.TokenAction action = profile.actionAt(glyph);
                        if (action.kind() == ComponentProfile.TokenKind.NONE) {
                            continue;
                        }
                        int planDepth;
                        int planCol;
                        switch (placed.wall()) {
                            case BACK -> {
                                planDepth = placed.startRow() + localDepth;
                                planCol = placed.startCol() + col;
                            }
                            case LEFT -> {
                                planDepth = originDepth - col;
                                planCol = localDepth;
                            }
                            case RIGHT -> {
                                planDepth = originDepth + col;
                                planCol = shack.width() - 1 - localDepth;
                            }
                            default -> throw new IllegalStateException();
                        }
                        int x = shack.x(planDepth, planCol);
                        int z = shack.z(planDepth, planCol);
                        String cellKey = owner + ":" + x + "," + y + "," + z;
                        BlockSpec state = resolver.state(action, glyph, placement, Map.of(),
                                cellKey);
                        if (state == null || state.id().equals("minecraft:air")) {
                            continue;
                        }
                        out.add(new BlockIntent(context.toLocal(x, y, z), state, owner,
                                PRIORITY));
                    }
                }
            }
        }
        return out;
    }
}
