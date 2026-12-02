package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Rectangular decomposition of the top-storey projection before the roof is laid. */
class RoofSectionsTest {
    @Test
    void crossProjectionIsSplitAtItsInnerCornersAndCoveredExactlyOnce() {
        CellSet cross = CellSet.of(
                new RectInt(0, 10, 3, 7),
                new RectInt(3, 7, 0, 10));

        List<RoofSections.Section> sections = RoofSections.partition(cross);

        assertTrue(sections.size() >= 2, "a cross needs more than one rectangle");
        Set<CellSet.Cell> seen = new HashSet<>();
        for (RoofSections.Section section : sections) {
            for (int x = section.rect().x0(); x < section.rect().x1(); x++) {
                for (int z = section.rect().z0(); z < section.rect().z1(); z++) {
                    assertTrue(cross.contains(x, z),
                            "section leaves the footprint at " + x + "," + z);
                    assertTrue(seen.add(new CellSet.Cell(x, z)),
                            "sections overlap at " + x + "," + z);
                }
            }
        }
        assertEquals(cross.size(), seen.size(), "every footprint cell belongs to a section");
        assertEquals(4, RoofSections.innerCorners(cross).size(),
                "a cross has four inner corners");
    }

    @Test
    void lShapedProjectionKeepsItsNotchOpen() {
        CellSet l = CellSet.of(
                new RectInt(0, 6, 0, 3),
                new RectInt(0, 3, 3, 7));

        List<RoofSections.Section> sections = RoofSections.partition(l);

        assertTrue(sections.size() >= 2, "an L needs a second rectangle for the leg");
        for (RoofSections.Section section : sections) {
            assertFalse(section.rect().contains(4, 5),
                    "no section may bridge the missing corner");
        }
        Set<CellSet.Cell> seen = new HashSet<>();
        for (RoofSections.Section section : sections) {
            for (int x = section.rect().x0(); x < section.rect().x1(); x++) {
                for (int z = section.rect().z0(); z < section.rect().z1(); z++) {
                    assertTrue(seen.add(new CellSet.Cell(x, z)));
                }
            }
        }
        assertEquals(l.size(), seen.size());
        assertEquals(1, RoofSections.innerCorners(l).size());
    }

    @Test
    void smallWingTurnsItsRidgeAgainstTheMainSection() {
        CellSet wing = CellSet.of(
                new RectInt(0, 12, 0, 8),
                new RectInt(12, 16, 0, 5));

        List<RoofSections.Section> sections = RoofSections.partition(wing);

        RoofSections.Section main = sections.stream()
                .filter(RoofSections.Section::primary)
                .findFirst()
                .orElseThrow();
        assertEquals(96, main.area());
        RoofSections.Section small = sections.stream()
                .filter(section -> !section.primary())
                .findFirst()
                .orElseThrow();
        assertTrue(small.reversed(), "the wing must turn its ridge");
        assertEquals(main.ridge() == RoofSections.Axis.X
                        ? RoofSections.Axis.Z : RoofSections.Axis.X,
                small.ridge());
        assertNotNull(small.rect());
    }

    @Test
    void largerWingKeepsTheMainRidgeDirection() {
        CellSet wing = CellSet.of(
                new RectInt(0, 10, 0, 10),
                new RectInt(10, 16, 0, 6));

        List<RoofSections.Section> sections = RoofSections.partition(wing);

        RoofSections.Section main = sections.stream()
                .filter(RoofSections.Section::primary)
                .findFirst()
                .orElseThrow();
        for (RoofSections.Section section : sections) {
            if (!section.primary() && section.area() >= 36) {
                assertFalse(section.reversed(), "a 36-cell wing is not a small appendage");
                assertEquals(main.ridge(), section.ridge());
            }
        }
    }
}