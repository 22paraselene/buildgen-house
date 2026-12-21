package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.seed.SeedResolver;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.StylePack;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.Direction;

/**
 * Open-front blacksmith annex expressed as a rectangular shed candidate bitten
 * by the host footprint. It is planned after the ordinary house (and any 2F)
 * is complete: host floors, walls, roof and upper-storey columns already own
 * their cells, so the shed floor/roof/eave simply omit those columns. The
 * dedicated {@link ShackRoofPlanner} keeps the full rectangular perimeter.
 *
 * <p>Furniture templates with {@code placement.type="shack"} are parsed
 * ground-baseline: the bottom grid row is the world floor (the old NBT y0
 * cobblestone pad) and fixtures render at their NBT heights. Every template's
 * two trailing all-AIR {@code ~} layers reserve two front clearance rows; AIR
 * is never written or replaced.</p>
 */
public final class ShackComponent implements HouseComponent {
    public static final String ID = "shack";
    public static final String OWNER = "component." + ID;
    public static final String STRUCTURE_OWNER = OWNER + ".structure";
    public static final String FURNITURE_OWNER = OWNER + ".furniture.";
    /** Style component template that defines the four-corner post column. */
    public static final String CORNER_POST_PROFILE = "shack_corner_posts";
    /** Floor/posts sit above ordinary components so the usable rectangle owns its cells. */
    public static final int STRUCTURE_PRIORITY = HouseBlockPlanner.COMPONENT_PRIORITY + 25;
    /** Ordinary shack furniture may replace a soft house eave at the same cell. */
    public static final int FURNITURE_PRIORITY = HouseBlockPlanner.COMPONENT_PRIORITY + 30;
    /**
     * The smelter may pierce the shed roof or any ordinary component, like the
     * chimney: its real tokens outrank everything below this value.
     */
    public static final int SMELTING_PRIORITY = HouseBlockPlanner.COMPONENT_PRIORITY + 40;
    private static final BlockSpec COBBLESTONE = BlockSpec.of("minecraft:cobblestone");
    /** Diagnostic/test view of the most recent plan on this thread; never read by generation. */
    private static final ThreadLocal<ShackPlan> LAST_PLAN = new ThreadLocal<>();

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Phase phase() {
        // Shack and its dedicated furniture land first, before windows and
        // before ordinary cabinets/room furniture, so facade windows can keep
        // clear of the shed while wardrobes/furniture can avoid those windows.
        return Phase.AFTER_OPENINGS;
    }

    @Override
    public void attach(ComponentContext context, ComponentSetting setting, List<BlockIntent> out) {
        LAST_PLAN.remove();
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
        Optional<ShackPlan> selected = ShackFurniturePacker.plan(context, world, out, pieces);
        if (selected.isEmpty()) {
            return;
        }
        ShackPlan shack = selected.get();
        LAST_PLAN.set(shack);
        MaterialPalette palette = context.materials();
        out.addAll(structure(context, shack, palette));
        out.addAll(ShackRoofPlanner.plan(context, shack, palette));
        out.addAll(furniture(context, shack));
    }

    static Optional<ShackPlan> lastPlanned() {
        return Optional.ofNullable(LAST_PLAN.get());
    }

    /**
     * Template-derived footprint. {@code depth} is the actual furniture body
     * depth; {@code reservedDepth} includes the authored clearance depth layers
     * (the two trailing all-AIR {@code ~} layers), and {@code height} is the
     * highest real token row above the world floor.
     */
    record FurniturePiece(String id, ComponentProfile profile, int width, int depth,
            int height, int reservedDepth) {
        FurniturePiece {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(profile, "profile");
            if (width < 1 || depth < 1 || height < 1 || reservedDepth < depth + 2) {
                throw new IllegalArgumentException("furniture footprint/depth must be positive "
                        + "and reserve two clearance rows");
            }
        }
    }

    static List<FurniturePiece> pieces(ComponentContext context) {
        return pieces(context.style());
    }

    /** Every furniture template opted into shack placement, independent of a house instance. */
    static List<FurniturePiece> pieces(StylePack style) {
        List<FurniturePiece> pieces = new ArrayList<>();
        for (Map.Entry<String, ComponentProfile> entry
                : style.shackFurnitureTemplates().entrySet()) {
            ComponentProfile profile = entry.getValue();
            if (!"shack".equals(profile.placement()) || profile.widths().isEmpty()) {
                continue;
            }
            String id = entry.getKey();
            ComponentProfile.WidthProfile variant = profile.widths().get(0);
            int depth = 0;
            int reservedDepth = 0;
            int height = 0;
            for (ComponentProfile.SectionSpec section : variant.sections()) {
                List<String> grid = section.grid();
                for (int row = 0; row < grid.size(); row++) {
                    String line = grid.get(row);
                    for (int col = 0; col < line.length(); col++) {
                        ComponentProfile.TokenAction action = profile.actionAt(line.charAt(col));
                        if (action.kind() == ComponentProfile.TokenKind.NONE) {
                            continue;
                        }
                        reservedDepth = Math.max(reservedDepth, row + 1);
                        if (action.kind() == ComponentProfile.TokenKind.AIR) {
                            continue;
                        }
                        depth = Math.max(depth, row + 1);
                        height = Math.max(height, section.offset());
                    }
                }
            }
            if (depth < 1 || height < 1) {
                continue;
            }
            int reserved = Math.max(depth + 2, reservedDepth);
            pieces.add(new FurniturePiece(id, profile, variant.width(), depth, height,
                    reserved));
        }
        pieces.sort(Comparator.comparing(FurniturePiece::id));
        return List.copyOf(pieces);
    }

    private static List<BlockIntent> structure(ComponentContext context, ShackPlan shack,
            MaterialPalette palette) {
        List<BlockIntent> out = new ArrayList<>();
        int floorY = shack.floorY();
        Set<Long> postKeys = new HashSet<>();
        for (var post : shack.posts()) {
            postKeys.add(com.buildgen.geom.CellSet.columnKey(post.x(), post.z()));
        }
        // Cobblestone covers the usable rectangle difference only; bitten cells
        // keep the host's own floors/walls.
        for (var cell : shack.floor()) {
            if (postKeys.contains(com.buildgen.geom.CellSet.columnKey(cell.x(), cell.z()))) {
                continue;
            }
            out.add(new BlockIntent(context.toLocal(cell.x(), floorY, cell.z()),
                    COBBLESTONE, STRUCTURE_OWNER, STRUCTURE_PRIORITY));
        }
        ComponentProfile cornerProfile = context.style().components().get(CORNER_POST_PROFILE);
        for (var post : shack.posts()) {
            if (cornerProfile == null) {
                BlockSpec logBase = palette.cornerPost();
                Map<String, String> logProps = new LinkedHashMap<>(logBase.properties());
                logProps.put("axis", "y");
                BlockSpec log = BlockSpec.with(logBase.id(), logProps);
                for (int y = floorY; y < floorY + ShackRoofPlanner.POST_BLOCKS; y++) {
                    out.add(new BlockIntent(context.toLocal(post.x(), y, post.z()), log,
                            STRUCTURE_OWNER, STRUCTURE_PRIORITY));
                }
            } else {
                out.addAll(cornerPostIntents(context, post, cornerProfile, floorY));
            }
        }
        return out;
    }

    /**
     * Applies the config corner-post template centred on one full-rectangle
     * corner. The template owns its glyph/material/height; a corner bitten by
     * host structure is not in {@link ShackPlan#posts()} and writes nothing.
     */
    private static List<BlockIntent> cornerPostIntents(ComponentContext context,
            com.buildgen.geom.CellSet.Cell corner, ComponentProfile profile, int floorY) {
        List<BlockIntent> out = new ArrayList<>();
        Direction inward = Direction.NORTH;
        Direction tangent = inward.getCounterClockWise();
        TokenStateResolver resolver = new TokenStateResolver(context, profile);
        ComponentProfile.WidthProfile variant = profile.widths().get(0);
        int height = variant.sections().stream().mapToInt(
                ComponentProfile.SectionSpec::offset).max().orElse(ShackRoofPlanner.POST_BLOCKS - 1);
        int baseOffset = variant.sections().stream().mapToInt(
                ComponentProfile.SectionSpec::offset).min().orElse(0);
        ComponentPlacement placement = new ComponentPlacement(null, corner.x(), corner.z(),
                inward, tangent, inward.getOpposite(), variant.width(),
                List.of(new ComponentPlacement.StoreySpan(ComponentProfile.Anchor.STOREY_1,
                        floorY, floorY + Math.max(6, height + 2))),
                false, "", STRUCTURE_OWNER);
        for (ComponentProfile.SectionSpec section : variant.sections()) {
            int y = floorY + section.offset() - baseOffset;
            List<String> grid = section.grid();
            for (int row = 0; row < grid.size(); row++) {
                String line = grid.get(row);
                for (int col = 0; col < line.length(); col++) {
                    char glyph = line.charAt(col);
                    ComponentProfile.TokenAction action = profile.actionAt(glyph);
                    if (action.kind() == ComponentProfile.TokenKind.NONE
                            || action.kind() == ComponentProfile.TokenKind.AIR) {
                        continue;
                    }
                    int x = corner.x() + inward.getStepX() * (row - 1)
                            + tangent.getStepX() * (col - (line.length() - 1) / 2);
                    int z = corner.z() + inward.getStepZ() * (row - 1)
                            + tangent.getStepZ() * (col - (line.length() - 1) / 2);
                    String cellKey = STRUCTURE_OWNER + ".corner:" + corner.x() + "," + corner.z()
                            + ":" + x + "," + y + "," + z;
                    BlockSpec state = resolver.state(action, glyph, placement, Map.of(), cellKey);
                    if (state == null || state.id().equals("minecraft:air")) {
                        continue;
                    }
                    out.add(new BlockIntent(context.toLocal(x, y, z), state, STRUCTURE_OWNER,
                            STRUCTURE_PRIORITY));
                }
            }
        }
        return out;
    }

    private static List<BlockIntent> furniture(ComponentContext context, ShackPlan shack) {
        List<BlockIntent> out = new ArrayList<>();
        int floorY = shack.floorY();
        for (ShackFurniturePacker.Placement placed : shack.placements()) {
            FurniturePiece piece = placed.piece();
            String owner = FURNITURE_OWNER + piece.id();
            ComponentProfile profile = piece.profile();
            TokenStateResolver resolver = new TokenStateResolver(context, profile);
            Direction inward = placed.inward();
            Direction tangent = placed.tangent();
            int priority = piece.id().equals("smelting_furnace")
                    ? SMELTING_PRIORITY : FURNITURE_PRIORITY;
            ComponentPlacement placement = new ComponentPlacement(null, placed.originX(),
                    placed.originZ(), inward, tangent, inward.getOpposite(), piece.width(),
                    List.of(new ComponentPlacement.StoreySpan(ComponentProfile.Anchor.STOREY_1,
                            floorY, floorY + Math.max(8, piece.height() + 2))),
                    false, "", owner);
            ComponentProfile.WidthProfile variant = profile.widths().get(0);
            for (ComponentProfile.SectionSpec section : variant.sections()) {
                int y = floorY + section.offset();
                List<String> grid = section.grid();
                for (int depthRow = 0; depthRow < grid.size(); depthRow++) {
                    String row = grid.get(depthRow);
                    for (int col = 0; col < piece.width(); col++) {
                        char glyph = row.charAt(col);
                        ComponentProfile.TokenAction action = profile.actionAt(glyph);
                        // AIR clearance markers are reservation only: never write
                        // and never replace anything, for every furniture piece.
                        if (action.kind() == ComponentProfile.TokenKind.NONE
                                || action.kind() == ComponentProfile.TokenKind.AIR) {
                            continue;
                        }
                        int x = placed.x(depthRow, col);
                        int z = placed.z(depthRow, col);
                        String cellKey = owner + ":" + x + "," + y + "," + z;
                        BlockSpec state = resolver.state(action, glyph, placement, Map.of(),
                                cellKey);
                        if (state == null || state.id().equals("minecraft:air")) {
                            continue;
                        }
                        out.add(new BlockIntent(context.toLocal(x, y, z), state, owner,
                                priority));
                    }
                }
            }
        }
        return out;
    }
}
