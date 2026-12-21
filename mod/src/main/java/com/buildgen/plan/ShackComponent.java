package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.RoomStructureProfile;
import com.buildgen.geom.CellSet;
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
 * their cells, so the shed floor/roof/eave simply omit those columns. Structure
 * intents come from the formal {@code room_structures/shack.json} profile via
 * {@link RoomStructureRenderer#renderAnnex}; this class only selects the site
 * masks and places the dedicated shack furniture templates.
 *
 * <p>Furniture templates with {@code placement.type="shack"} use the same
 * wall-face baseline as ordinary furniture: the bottom row maps to FLOOR+1
 * (world floorY+1) and fixtures render upward from there. Template AIR
 * clearance rows reserve depth; AIR is never written or replaced.</p>
 */
public final class ShackComponent implements HouseComponent {
    public static final String ID = "shack";
    public static final String OWNER = "component." + ID;
    public static final String STRUCTURE_OWNER = OWNER + ".structure";
    public static final String FURNITURE_OWNER = OWNER + ".furniture.";
    /** Formal room-structure profile id (styles/&lt;style&gt;/room_structures/shack.json). */
    public static final String ROOF_PROFILE = "shack";
    public static final String ROOF_OWNER = OWNER + ".roof";
    public static final int ROOF_PRIORITY = HouseBlockPlanner.COMPONENT_PRIORITY + 20;
    /** Floor/posts sit above ordinary components so the usable rectangle owns its cells. */
    public static final int STRUCTURE_PRIORITY = HouseBlockPlanner.COMPONENT_PRIORITY + 25;
    /** Ordinary shack furniture may replace a soft house eave at the same cell. */
    public static final int FURNITURE_PRIORITY = HouseBlockPlanner.COMPONENT_PRIORITY + 30;
    /**
     * The smelter may pierce the shed roof or any ordinary component, like the
     * chimney: its real tokens outrank everything below this value.
     */
    public static final int SMELTING_PRIORITY = HouseBlockPlanner.COMPONENT_PRIORITY + 40;
    /** Diagnostic/test view of the most recent plan on this thread; never read by generation. */
    private static final ThreadLocal<ShackPlan> LAST_PLAN = new ThreadLocal<>();
    /** Diagnostic/test view of the formal annex RoomPlan rendered by RoomStructureRenderer. */
    private static final ThreadLocal<RoomPlan> LAST_ROOM = new ThreadLocal<>();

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
        LAST_ROOM.remove();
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
        out.addAll(annexStructure(context, shack));
        out.addAll(furniture(context, shack));
    }

    static Optional<ShackPlan> lastPlanned() {
        return Optional.ofNullable(LAST_PLAN.get());
    }

    /** Diagnostic/test view of the annex RoomPlan rendered through the room-structure path. */
    static Optional<RoomPlan> lastAnnexRoom() {
        return Optional.ofNullable(LAST_ROOM.get());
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

    /**
     * Structure output for the shack annex: floor cobblestone, five-high
     * rectangle-corner log posts, bottom-slab main canopy and top-slab eave lip
     * all come from the configured {@code room_structures/shack.json} profile
     * through {@link RoomStructureRenderer#renderAnnex}. Java only supplies the
     * rectangle/usable/post/roof/eave masks selected for this site; no block id,
     * slab state or log geometry is hardcoded here.
     */
    private static List<BlockIntent> annexStructure(ComponentContext context, ShackPlan shack) {
        RoomStructureProfile profile = context.style().roomStructure(ROOF_PROFILE);
        int canopyOffset = profile.slices().stream()
                .filter(slice -> slice.region() == RoomStructureProfile.Region.ROOF_MAIN)
                .mapToInt(RoomStructureProfile.Slice::offset).max().orElse(5);
        CellSet posts = CellSet.of();
        for (CellSet.Cell post : shack.posts()) {
            posts = posts.union(CellSet.of(new com.buildgen.geom.RectInt(
                    post.x(), post.x() + 1, post.z(), post.z() + 1)));
        }
        RoomPlan annexRoom = new RoomPlan("shack",
                new RoomSpec(RoomType.LIVING, shack.rectangle().width(), shack.rectangle().height()),
                false, shack.floor(), CellSet.of(), Set.of(), posts, Set.of(),
                RoomCeilingPlan.of(shack.floor()), "shack", 0,
                new com.buildgen.config.RoomStructureRef("rectangle", ROOF_PROFILE));
        LAST_ROOM.set(annexRoom);
        return RoomStructureRenderer.renderAnnex(
                context.style(), context.materials(), context.orientation(),
                ROOF_PROFILE, annexRoom, shack.rectangle(), posts,
                shack.roofMain(), shack.eaveLip(),
                shack.floorY(), shack.floorY() + canopyOffset,
                STRUCTURE_OWNER, STRUCTURE_PRIORITY, ROOF_OWNER, ROOF_PRIORITY);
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
            for (Map.Entry<Integer, List<ComponentProfile.SectionSpec>> authored
                    : ComponentProfileRenderer.furnitureRows(variant,
                            ComponentProfile.Anchor.STOREY_1).entrySet()) {
                int y = floorY + authored.getKey();
                for (ComponentProfile.SectionSpec section : authored.getValue()) {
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
        }
        return out;
    }
}
