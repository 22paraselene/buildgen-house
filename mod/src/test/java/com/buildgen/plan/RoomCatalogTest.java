package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The room catalog is the single size table: adding a type is data, not a switch. */
class RoomCatalogTest {

    private static void assertTarget(
            HouseSize size, RoomType type, int width, int height) {
        RoomDimensions target = RoomCatalog.DEFAULT.target(type, size);
        assertEquals(width, target.width(), size + " " + type);
        assertEquals(height, target.height(), size + " " + type);
    }

    @Test
    void shippingTableMatchesTheCurrentSizes() {
        assertTarget(HouseSize.SMALL, RoomType.LIVING, 10, 10);
        assertTarget(HouseSize.SMALL, RoomType.KITCHEN, 8, 6);
        assertTarget(HouseSize.SMALL, RoomType.BATHROOM, 5, 4);
        assertTarget(HouseSize.SMALL, RoomType.BEDROOM, 6, 6);
        assertTarget(HouseSize.SMALL, RoomType.DINING, 5, 6);
        assertTarget(HouseSize.SMALL, RoomType.STUDY, 5, 5);
        assertTarget(HouseSize.SMALL, RoomType.STORAGE, 3, 3);

        assertTarget(HouseSize.MEDIUM, RoomType.LIVING, 14, 12);
        assertTarget(HouseSize.MEDIUM, RoomType.KITCHEN, 8, 6);
        assertTarget(HouseSize.MEDIUM, RoomType.BATHROOM, 5, 4);
        assertTarget(HouseSize.MEDIUM, RoomType.BEDROOM, 7, 8);
        assertTarget(HouseSize.MEDIUM, RoomType.DINING, 6, 6);
        assertTarget(HouseSize.MEDIUM, RoomType.STUDY, 5, 5);
        assertTarget(HouseSize.MEDIUM, RoomType.STORAGE, 3, 3);

        assertEquals(100, RoomCatalog.DEFAULT.areaMin(RoomType.LIVING, HouseSize.SMALL));
        assertEquals(168, RoomCatalog.DEFAULT.areaMax(RoomType.LIVING, HouseSize.MEDIUM));
        assertEquals(9, RoomCatalog.DEFAULT.areaMax(RoomType.STORAGE, HouseSize.SMALL));
        assertEquals(12, RoomCatalog.DEFAULT.minSide(RoomType.LIVING, HouseSize.MEDIUM));
        assertEquals(3, RoomCatalog.DEFAULT.minSide(RoomType.STORAGE, HouseSize.SMALL));
    }

    @Test
    void circulationTypesAreNotSized() {
        for (RoomType type : List.of(
                RoomType.ENTRY_HALL,
                RoomType.CORRIDOR,
                RoomType.PORCH,
                RoomType.BALCONY)) {
            assertFalse(RoomCatalog.DEFAULT.has(type), type + " must stay unsized");
            assertThrows(IllegalArgumentException.class,
                    () -> RoomCatalog.DEFAULT.target(type, HouseSize.SMALL),
                    type + " must reject a size lookup");
        }
    }

    @Test
    void aCustomCatalogAddsRoomsWithoutEditingAnySwitch() {
        RoomDefinition forge = new RoomDefinition(
                RoomType.STUDY,
                Map.of(HouseSize.SMALL, new RoomDimensions(4, 3),
                        HouseSize.MEDIUM, new RoomDimensions(4, 3)));
        RoomDefinition kitchen = new RoomDefinition(
                RoomType.KITCHEN,
                Map.of(HouseSize.SMALL, new RoomDimensions(6, 5),
                        HouseSize.MEDIUM, new RoomDimensions(6, 5)));
        RoomCatalog custom = new RoomCatalog(List.of(forge, kitchen));

        assertSame(forge, custom.require(RoomType.STUDY));
        assertEquals(4, custom.target(RoomType.STUDY, HouseSize.MEDIUM).width());
        assertFalse(custom.has(RoomType.LIVING));
        assertThrows(IllegalArgumentException.class, () -> new RoomCatalog(List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new RoomCatalog(List.of(forge, forge)));

        RoomDefinition smallOnly = new RoomDefinition(
                RoomType.DINING, Map.of(HouseSize.SMALL, new RoomDimensions(4, 4)));
        RoomCatalog partial = new RoomCatalog(List.of(smallOnly));
        assertThrows(IllegalArgumentException.class,
                () -> partial.target(RoomType.DINING, HouseSize.MEDIUM),
                "a definition without a bucket must reject that bucket");
    }
}