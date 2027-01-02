package com.buildgen.plan;

import com.buildgen.config.RoomStructureProfile;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.MaterialPalette;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.Direction;

/** An open, straight room whose local forward axis follows the crossing. */
public record BridgeRoom(GridPos origin, Direction facing, int width, List<Integer> deckOffsets,
        int thickness, CellSet postColumns) {
    public BridgeRoom {
        Objects.requireNonNull(origin, "origin");
        Orientation.of(facing);
        Objects.requireNonNull(postColumns, "postColumns");
        deckOffsets = List.copyOf(deckOffsets);
        if (width < 1 || deckOffsets.size() < 2 || thickness < 1 || deckOffsets.getFirst() != 0) {
            throw new IllegalArgumentException("Bridge requires a positive section, two rows, and a zero start offset");
        }
        for (int i = 1; i < deckOffsets.size(); i++) {
            if (Math.abs((long) deckOffsets.get(i) - deckOffsets.get(i - 1)) > 1) {
                throw new IllegalArgumentException("Bridge grade may change at most one block per row");
            }
        }
        if (!postColumns.difference(CellSet.of(frame(width, deckOffsets.size()))).isEmpty()) {
            throw new IllegalArgumentException("Bridge post columns must be inside the authored cross-section");
        }
    }

    RectInt frame() { return frame(width, deckOffsets.size()); }

    private static RectInt frame(int width, int length) {
        int left = -width / 2;
        return new RectInt(left, left + width, 0, length);
    }

    public Result render(RoomStructureProfile profile, MaterialPalette palette, long seed) {
        return RoomStructureRenderer.renderBridge(this, profile, palette, seed);
    }

    /** Deck connections are walking heights; post feet are the lowest authored solid blocks. */
    public record Result(List<BlockIntent> intents, List<WorldIntent> worldIntents,
            GridPos start, GridPos end, List<GridPos> postFeet) {
        public Result {
            intents = List.copyOf(intents);
            worldIntents = List.copyOf(worldIntents);
            postFeet = List.copyOf(postFeet);
        }
    }
}
