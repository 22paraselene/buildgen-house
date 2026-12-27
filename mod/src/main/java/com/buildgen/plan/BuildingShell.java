package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.Side;
import com.buildgen.style.MaterialSlot;
import net.minecraft.core.Direction;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Immutable B2 view of one storey's building envelope.
 *
 * <p>Partition: {@code structuralCells} is exactly the union of
 * {@code floorCells}, {@code wallCells}, {@code shaftCells} and
 * {@code openAirCells}; the four are pairwise disjoint. Open air cells are
 * template-authored floor voids, not outdoor space. Walls are a complement,
 * never carved out of rooms.
 * {@code openOutdoorCells} is the part of the site outside the structure.
 * {@code site} must contain every other CellSet.</p>
 *
 * <p>{@link #entryWallCell()} uses
 * {@code floorY} as their Y; this stage is planar. An upper storey has no
 * entrance door, so it carries {@link #NO_ENTRY_WALL} instead of inventing a
 * wall cell; {@link #hasEntryWall()} tells the two cases apart.</p>
 */
public record BuildingShell(
        CellSet site,
        CellSet structuralCells,
        CellSet floorCells,
        CellSet shaftCells,
        CellSet wallCells,
        CellSet openOutdoorCells,
        CellSet exteriorWallCells,
        CellSet interiorWallCells,
        CellSet sharedWallCells,
        CellSet shaftWallCells,
        Map<GridPos, WallInfo> walls,
        Map<GridPos, MaterialSlot> wallSlots,
        GridPos entryWallCell,
        CellSet openAirCells) {

    /** Sentinel for a storey without an entrance door (the upper floor). */
    public static final GridPos NO_ENTRY_WALL =
            new GridPos(Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE);

    /** Compatibility constructor for shells without plan-stage wall overlays. */
    public BuildingShell(
            CellSet site,
            CellSet structuralCells,
            CellSet floorCells,
            CellSet shaftCells,
            CellSet wallCells,
            CellSet openOutdoorCells,
            CellSet exteriorWallCells,
            CellSet interiorWallCells,
            CellSet sharedWallCells,
            CellSet shaftWallCells,
            Map<GridPos, WallInfo> walls,
            GridPos entryWallCell) {
        this(site, structuralCells, floorCells, shaftCells, wallCells, openOutdoorCells,
                exteriorWallCells, interiorWallCells, sharedWallCells, shaftWallCells,
                walls, Map.of(), entryWallCell, CellSet.of());
    }

    /** Compatibility constructor for shells with wall overlays but no template voids. */
    public BuildingShell(
            CellSet site, CellSet structuralCells, CellSet floorCells, CellSet shaftCells,
            CellSet wallCells, CellSet openOutdoorCells, CellSet exteriorWallCells,
            CellSet interiorWallCells, CellSet sharedWallCells, CellSet shaftWallCells,
            Map<GridPos, WallInfo> walls, Map<GridPos, MaterialSlot> wallSlots,
            GridPos entryWallCell) {
        this(site, structuralCells, floorCells, shaftCells, wallCells, openOutdoorCells,
                exteriorWallCells, interiorWallCells, sharedWallCells, shaftWallCells,
                walls, wallSlots, entryWallCell, CellSet.of());
    }

    public BuildingShell {
        Objects.requireNonNull(site, "site");
        Objects.requireNonNull(structuralCells, "structuralCells");
        Objects.requireNonNull(floorCells, "floorCells");
        Objects.requireNonNull(shaftCells, "shaftCells");
        Objects.requireNonNull(wallCells, "wallCells");
        Objects.requireNonNull(openOutdoorCells, "openOutdoorCells");
        Objects.requireNonNull(exteriorWallCells, "exteriorWallCells");
        Objects.requireNonNull(interiorWallCells, "interiorWallCells");
        Objects.requireNonNull(sharedWallCells, "sharedWallCells");
        Objects.requireNonNull(shaftWallCells, "shaftWallCells");
        Objects.requireNonNull(walls, "walls");
        Objects.requireNonNull(wallSlots, "wallSlots");
        Objects.requireNonNull(entryWallCell, "entryWallCell");
        openAirCells = openAirCells == null ? CellSet.of() : openAirCells;
        walls = Collections.unmodifiableMap(new LinkedHashMap<>(walls));
        wallSlots = Map.copyOf(wallSlots);
    }

    /** False for the upper storey, which has no door in an exterior wall. */
    public boolean hasEntryWall() {
        return !entryWallCell.equals(NO_ENTRY_WALL);
    }

    /** Wall record at {@code pos}, or empty when the cell is not a wall. */
    public Optional<WallInfo> wallAt(GridPos pos) {
        Objects.requireNonNull(pos, "pos");
        return Optional.ofNullable(walls.get(pos));
    }

    /** Room ids touching the wall at {@code pos}; empty when it is not a wall. */
    public Set<String> roomIdsAt(GridPos pos) {
        Objects.requireNonNull(pos, "pos");
        WallInfo info = walls.get(pos);
        return info == null ? Set.of() : info.roomIds();
    }

    /**
     * Returns the first side of column {@code (x, z)} that steps outside both
     * floor and wall cells, or {@code null} when every side stays inside.
     */
    public Side outsideSide(int x, int z) {
        for (Side side : Side.values()) {
            int nx = x + side.dx();
            int nz = z + side.dz();
            if (!floorCells.contains(nx, nz) && !wallCells.contains(nx, nz)
                    && !openAirCells.contains(nx, nz)) {
                return side;
            }
        }
        return null;
    }

    /** Direction form of {@link #outsideSide(int, int)}. */
    public Direction outsideDirection(int x, int z) {
        Side side = outsideSide(x, z);
        return side == null ? null : Orientation.directionOf(side);
    }
}
