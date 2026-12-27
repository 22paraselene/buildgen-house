package com.buildgen.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Cross-section compilation: surface columns, folded backing and ridge parity. */
class RoofSectionProfileTest {
    @Test
    void foldedSampleCompilesSurfaceAndOnlyTheNeededBackingRows() {
        RoofSectionProfile profile = ConfigLoader.parseRoofSectionProfile("""
                {"id":"folded_sample","heights":[0,1,2,4,6,7,6,4,2,1,0]}
                """);
        RoofSectionProfile.Compiled compiled = profile.compile();
        assertEquals(11, compiled.width());
        assertEquals(5, compiled.ridgeStart());
        assertEquals(1, compiled.ridgeWidth());
        assertEquals(7, compiled.peak());
        assertEquals(List.of(0, 1, 2, 4, 6, 7, 6, 4, 2, 1, 0),
                compiled.columns().stream().map(RoofSectionProfile.Column::surface).toList());
        assertEquals(List.of(0, 1, 2, 3, 5, 7, 5, 3, 2, 1, 0),
                compiled.columns().stream().map(RoofSectionProfile.Column::solidFrom).toList());
        assertEquals(List.of(new RoofSectionProfile.Fill(3, 3, 3),
                        new RoofSectionProfile.Fill(4, 5, 5),
                        new RoofSectionProfile.Fill(6, 5, 5),
                        new RoofSectionProfile.Fill(7, 3, 3)),
                compiled.backing());
        for (RoofSectionProfile.Column column : compiled.columns()) {
            assertEquals(column.x() == 5, column.ridge());
            assertTrue(column.solidFrom() <= column.surface());
        }
        assertEquals(List.of(0, 1, 2, 4, 6), compiled.leftHalf().stream()
                .map(RoofSectionProfile.Column::surface).toList());
        assertEquals(List.of(0, 1, 2, 4, 6), compiled.rightHalf().stream()
                .map(RoofSectionProfile.Column::surface).toList());
        assertTrue(compiled.leftHalf().stream().noneMatch(column -> column.ridge() || column.flat()));
        assertTrue(compiled.rightHalf().stream().noneMatch(column -> column.ridge() || column.flat()));
    }

    @Test
    void evenWidthUsesTwoRidgeColumnsAndOddWidthUsesOne() {
        RoofSectionProfile even = ConfigLoader.parseRoofSectionProfile("""
                {"id":"even_fold","heights":[0,1,3,4,4,3,1,0]}
                """);
        RoofSectionProfile.Compiled evenPlan = even.compile();
        assertEquals(2, evenPlan.ridgeWidth());
        assertEquals(3, evenPlan.ridgeStart());
        assertEquals(List.of(3, 4), evenPlan.columns().stream()
                .filter(RoofSectionProfile.Column::ridge)
                .map(RoofSectionProfile.Column::x).toList());
        assertEquals(List.of(new RoofSectionProfile.Fill(2, 2, 2),
                        new RoofSectionProfile.Fill(5, 2, 2)), evenPlan.backing());

        RoofSectionProfile odd = ConfigLoader.parseRoofSectionProfile("""
                {"id":"odd_linear","heights":[0,1,2,3,2,1,0]}
                """);
        RoofSectionProfile.Compiled oddPlan = odd.compile();
        assertEquals(1, oddPlan.ridgeWidth());
        assertEquals(6, oddPlan.width() - oddPlan.ridgeWidth());
        assertTrue(oddPlan.backing().isEmpty(), "single-row rises need no backing fill");
        for (RoofSectionProfile.Column column : oddPlan.columns()) {
            assertFalse(column.ridge() && column.solidFrom() < column.surface());
        }
    }

    @Test
    void invalidSectionDefinitionsFailWhileLoading() {
        for (String invalid : List.of(
                "{\"id\":\"short\",\"heights\":[]}",
                "{\"id\":\"short\",\"heights\":[0,0]}",
                "{\"id\":\"raised\",\"heights\":[1,2,3,2,1]}",
                "{\"id\":\"asym\",\"heights\":[0,1,2,3,2,1,1,0]}",
                "{\"id\":\"falls\",\"heights\":[0,2,1,2,0]}",
                "{\"id\":\"flat_ridge\",\"heights\":[0,1,2,2,2,1,0]}",
                "{\"id\":\"jump_ridge\",\"heights\":[0,1,3,3,1,0]}",
                "{\"id\":\"\\u0020\",\"heights\":[0,1,2,1,0]}",
                "{\"id\":\"frac\",\"heights\":[0,1.5,2,1,0]}",
                "{\"id\":\"text\",\"heights\":[0,\"2\",1]}",
                "{\"id\":\"unknown\",\"heights\":[0,1,2,1,0],\"width\":5}",
                "{\"heights\":[0,1,2,1,0]}")) {
            assertThrows(ConfigException.class,
                    () -> ConfigLoader.parseRoofSectionProfile(invalid), invalid);
        }
    }

    @Test
    void fixedRisesStayFirstAndWholeRepeatUnitsFillTheRemainingSpan() {
        RoofSectionProfile fragments = ConfigLoader.parseRoofSectionProfile("""
                {"id":"folded_fragments","fixedRises":[1,1],"repeatRises":[2,2,1]}
                """);
        RoofSectionProfile heights = ConfigLoader.parseRoofSectionProfile("""
                {"id":"folded_fragments","heights":[0,1,2,4,6,7,6,4,2,1,0]}
                """);
        assertFalse(fragments.fixedWidth());
        RoofSectionProfile.Compiled atEleven = fragments.compile(11);
        assertEquals(heights.compile(), atEleven);
        assertEquals(5, atEleven.ridgeStart());
        assertEquals(1, atEleven.ridgeWidth());

        RoofSectionProfile.Compiled atSeventeen = fragments.compile(17);
        assertEquals(17, atSeventeen.width());
        assertEquals(List.of(0, 1, 2, 4, 6, 7, 9, 11, 12, 11, 9, 7, 6, 4, 2, 1, 0),
                atSeventeen.columns().stream().map(RoofSectionProfile.Column::surface).toList());
        assertEquals(1, atSeventeen.ridgeWidth());
        assertEquals(8, atSeventeen.ridgeStart());
    }

    @Test
    void fragmentGapsReportSlopeStepsAndFixedOnlyClosesAtTheRidge() {
        RoofSectionProfile fragments = ConfigLoader.parseRoofSectionProfile("""
                {"id":"gap_check","fixedRises":[1,1],"repeatRises":[2,2,1]}
                """);
        com.buildgen.plan.PlanValidationException gap = assertThrows(
                com.buildgen.plan.PlanValidationException.class, () -> fragments.compile(13));
        assertTrue(gap.getMessage().contains("leaves 4 slope steps"));
        assertTrue(gap.getMessage().contains("needs 2 more slope steps"));
        com.buildgen.plan.PlanValidationException tooWideFixed = assertThrows(
                com.buildgen.plan.PlanValidationException.class, () -> fragments.compile(3));
        assertTrue(tooWideFixed.getMessage().contains("need 2 slope steps but width 3 provides 1"));

        RoofSectionProfile fixedOnly = ConfigLoader.parseRoofSectionProfile("""
                {"id":"fixed_only","fixedRises":[1,2,1]}
                """);
        assertEquals(List.of(0, 1, 3, 4, 3, 1, 0),
                fixedOnly.compile(7).columns().stream().map(RoofSectionProfile.Column::surface).toList());
        RoofSectionProfile.Compiled even = ConfigLoader.parseRoofSectionProfile("""
                {"id":"even_repeat","repeatRises":[1,2,1]}
                """).compile(8);
        assertEquals(List.of(3, 4), even.columns().stream()
                .filter(RoofSectionProfile.Column::ridge).map(RoofSectionProfile.Column::x).toList());
        for (String invalid : List.of(
                "{\"id\":\"both\",\"heights\":[0,1,2,1,0],\"fixedRises\":[1,1]}",
                "{\"id\":\"none\"}",
                "{\"id\":\"zero\",\"fixedRises\":[0,1],\"repeatRises\":[1]}",
                "{\"id\":\"bad_repeat_end\",\"fixedRises\":[1,1],\"repeatRises\":[2,1,2]}")) {
            assertThrows(ConfigException.class,
                    () -> ConfigLoader.parseRoofSectionProfile(invalid), invalid);
        }
    }

    @Test
    void flatTopTruncatesExcessColumnsIntoAPlatformAndRecompilesBacking() {
        RoofSectionProfile clipped = ConfigLoader.parseRoofSectionProfile("""
                {"id":"clipped_hall","heights":[0,1,2,4,6,7,6,4,2,1,0],"flatTop":5}
                """);
        RoofSectionProfile.Compiled plan = clipped.compile();
        assertEquals(5, plan.peak());
        assertEquals(List.of(0, 1, 2, 4, 5, 5, 5, 4, 2, 1, 0),
                plan.columns().stream().map(RoofSectionProfile.Column::surface).toList());
        assertEquals(List.of(4, 5, 6), plan.columns().stream()
                .filter(RoofSectionProfile.Column::flat).map(RoofSectionProfile.Column::x).toList());
        assertTrue(plan.columns().stream().noneMatch(RoofSectionProfile.Column::ridge));
        assertEquals(List.of(new RoofSectionProfile.Fill(3, 3, 3),
                new RoofSectionProfile.Fill(7, 3, 3)), plan.backing());
        RoofSectionProfile.Compiled flat = ConfigLoader.parseRoofSectionProfile("""
                {"id":"flat","heights":[0,1,2,1,0],"flatTop":0}
                """).compile();
        assertTrue(flat.columns().stream().allMatch(column -> column.surface() == 0 && column.flat()));
        assertTrue(flat.backing().isEmpty());
        RoofSectionProfile.Compiled clippedPlan = clipped.compile();
        assertEquals(List.of(0, 1, 2, 4), clippedPlan.leftHalf().stream()
                .map(RoofSectionProfile.Column::surface).toList());
        assertEquals(List.of(0, 1, 2, 4), clippedPlan.rightHalf().stream()
                .map(RoofSectionProfile.Column::surface).toList());
        assertThrows(ConfigException.class, () -> ConfigLoader.parseRoofSectionProfile("""
                {"id":"bad","heights":[0,1,2,1,0],"flatTop":-1}
                """));
    }
}
