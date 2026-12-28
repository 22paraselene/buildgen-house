package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.ConfigException;
import com.buildgen.style.StylePack;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.core.Direction;

/**
 * Shared constants and template-derived furniture rendering for a formal
 * annex. Structure is not attached here: the annex is a formal
 * SHACK {@link RoomPlan} committed to {@link FloorPlan#annexes()} and rendered
 * by the main {@link RoomStructureRenderer} floor pass from
 * {@code room_structures/annexes/shack.json}. {@link ShackFurnitureComponent} runs this
 * class's furniture pass after doors and before windows.
 *
 * <p>Furniture templates with {@code placement.type="shack"} use the wall-face
 * baseline: the bottom row maps to FLOOR+1 (world floorY+1). Template AIR rows
 * beyond the body depth reserve clearance only; AIR cells inside the body are
 * hollow passages (the smelting flue) written as air at the furniture priority
 * so they can cut through the canopy above.</p>
 */
public final class ShackComponent {
    public static final String ID = "shack";
    public static final String OWNER = "component." + ID;
    public static final String STRUCTURE_OWNER = OWNER + ".structure";
    public static final String FURNITURE_OWNER = OWNER + ".furniture.";
    /** Formal room-structure profile id (styles/&lt;style&gt;/room_structures/annexes/shack.json). */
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
    /** Diagnostic/test view of the most recent successful annex pre-plan; never read by generation. */
    private static final ThreadLocal<ShackPlan> LAST_PLAN = new ThreadLocal<>();
    private static final ThreadLocal<RoomPlan> LAST_ROOM = new ThreadLocal<>();

    private ShackComponent() {
    }

    /** Records the annex plan selected before the main house block pass. */
    static void remember(ShackPlan plan, RoomPlan room) {
        LAST_PLAN.set(plan);
        LAST_ROOM.set(room);
    }

    static void clearRemembered() {
        LAST_PLAN.remove();
        LAST_ROOM.remove();
    }

    static Optional<ShackPlan> lastPlanned() {
        return Optional.ofNullable(LAST_PLAN.get());
    }

    static Optional<RoomPlan> lastAnnexRoom() {
        return Optional.ofNullable(LAST_ROOM.get());
    }

    /**
     * Template-derived footprint. {@code depth} is the actual furniture body
     * depth; {@code reservedDepth} includes at least two clear rows even when
     * the grid omits trailing AIR, and {@code height} is the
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
        return pieces(context.style(), context.config().rules().shackFurniture());
    }

    static List<FurniturePiece> pieces(StylePack style) {
        return pieces(style, List.of());
    }

    /** Selects one building's fixtures; an empty selection retains the legacy whole-pack view. */
    static List<FurniturePiece> pieces(StylePack style, Collection<String> selectedIds) {
        List<FurniturePiece> pieces = new ArrayList<>();
        Collection<String> ids = selectedIds.isEmpty()
                ? style.shackFurnitureTemplates().keySet() : selectedIds;
        for (String id : ids) {
            ComponentProfile profile = style.shackFurnitureTemplates().get(id);
            if (profile == null) {
                throw new ConfigException("style '" + style.id()
                        + "' has no shack furniture template '" + id + "'");
            }
            if (!"shack".equals(profile.placement()) || profile.widths().isEmpty()) {
                continue;
            }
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

    /** Only the furniture pass: structure is already in the main FloorPlan/renderer output. */
    static List<BlockIntent> renderFurniture(ComponentContext context, ShackPlan shack) {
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
                            if (action.kind() == ComponentProfile.TokenKind.NONE) {
                                continue;
                            }
                            int x = placed.x(depthRow, col);
                            int z = placed.z(depthRow, col);
                            if (action.kind() == ComponentProfile.TokenKind.AIR) {
                                // Trailing AIR rows only reserve clearance; AIR inside the body
                                // is a hollow shaft that must cut through whatever covers it.
                                if (depthRow >= piece.depth()) {
                                    continue;
                                }
                                out.add(new BlockIntent(context.toLocal(x, y, z), BlockSpec.AIR,
                                        owner, priority));
                                continue;
                            }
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
