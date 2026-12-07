package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import org.junit.jupiter.api.Test;

class BuildingDomainsTest {

    private static final RectInt CLEAR = new RectInt(0, 4, 0, 4);
    private static final RectInt UPPER = new RectInt(0, 2, 0, 2);
    private static final RectInt DECK = new RectInt(2, 4, 0, 2);
    private static final RectInt POST = new RectInt(9, 10, 9, 10);

    @Test
    void storeyLevelsDescribeSingleAndTwoStoreyRoofBases() {
        StoreyLevels single = StoreyLevels.singleStorey(64, 5);
        assertEquals(64, single.floorY());
        assertEquals(64, single.upperFloorY());
        assertEquals(68, single.wallTopY());
        assertEquals(69, single.ceilingY());
        assertEquals(69, single.roofBaseY());

        StoreyLevels two = StoreyLevels.twoStorey(64, 69, 5);
        assertEquals(64, two.floorY());
        assertEquals(69, two.upperFloorY());
        assertEquals(73, two.wallTopY());
        assertEquals(69, two.ceilingY());
        assertEquals(74, two.roofBaseY());
    }

    @Test
    void weatherRequiredRemovesUpperOccupiedDeckAndVoids() {
        CellSet clear = CellSet.of(CLEAR);
        CellSet upper = CellSet.of(UPPER);
        CellSet deck = CellSet.of(DECK);
        BuildingDomains domains = new BuildingDomains(
                clear,
                clear,
                upper,
                clear.difference(upper),
                CellSet.of(),
                CellSet.of(),
                clear.difference(upper));
        BuildingDomains withDeck = domains.withDeck(deck);

        assertEquals(upper, withDeck.upperOccupiedCells());
        assertEquals(deck, withDeck.deckCells());
        assertEquals(clear.difference(upper).difference(deck),
                withDeck.weatherRequiredCells());
        assertEquals(CellSet.of(), withDeck.intentionalVoidCells());
    }

    @Test
    void aPlannedPostOutsideTheUpperStructureIsUpperOccupied() {
        CellSet upperStructure = CellSet.of(UPPER);
        CellSet post = CellSet.of(POST);
        CellSet upperOccupied = upperStructure.union(post);

        assertEquals(post, upperOccupied.difference(upperStructure));
        assertEquals(5, upperOccupied.size());
    }
}