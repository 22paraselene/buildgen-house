package com.buildgen.plan;

import com.buildgen.geom.CellSet;

/**
 * Domain sets used by the house assembly.
 *
 * <p>Weather-required cells are the clear ground cells that still need a roof
 * above them after the upper occupied area, deck, and intentional voids have
 * been removed.</p>
 */
public record BuildingDomains(
        CellSet clearCells,
        CellSet structuralCells,
        CellSet upperOccupiedCells,
        CellSet exposedCells,
        CellSet deckCells,
        CellSet intentionalVoidCells,
        CellSet weatherRequiredCells) {

    public static BuildingDomains singleStorey(GroundFloorPlan ground, BuildingShell shell) {
        CellSet structural = shell.structuralCells();
        CellSet clear = ground.floor().floorCells();
        return new BuildingDomains(clear, structural, CellSet.of(), structural,
                CellSet.of(), CellSet.of(), clear);
    }

    public static BuildingDomains twoStorey(
            GroundFloorPlan ground,
            BuildingShell groundShell,
            BuildingShell upperShell,
            UpperFloorPlan upper,
            CellSet posts) {
        CellSet structural = groundShell.structuralCells();
        CellSet clear = ground.floor().floorCells();
        CellSet upperOccupied = upperShell.structuralCells()
                .union(upper.stairCoreCells())
                .union(posts);
        return new BuildingDomains(clear, structural, upperOccupied,
                structural.difference(upperOccupied), CellSet.of(), CellSet.of(),
                clear.difference(upperOccupied));
    }

    public BuildingDomains withDeck(CellSet deck) {
        return new BuildingDomains(clearCells, structuralCells, upperOccupiedCells,
                exposedCells, deck, intentionalVoidCells,
                clearCells.difference(upperOccupiedCells).difference(deck)
                        .difference(intentionalVoidCells));
    }
}