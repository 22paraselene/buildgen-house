package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.PlainsStyleProfile;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/**
 * T02 contract: audit final compiled coverage, never intermediate plan sets.
 */
class RoofCoverageContractTest {
    private static GenerationContext context(long seed) {
        return new GenerationContext(
                "residential", "plains", seed, new GridPos(0, 64, 0),
                Direction.NORTH, new PlainsStyleProfile());
    }

    private record Fixture(
            GenerationContext context,
            HousePlan plan,
            List<WorldIntent> compiled,
            BuildingDomains domains,
            StoreyLevels levels,
            CellSet upperFloorCells,
            CellSet upperOpenCells) {
    }

    private static Fixture fixture(long seed) {
        GenerationContext context = context(seed);
        HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(context);
        HousePlan plan = assembly.plan();
        List<WorldIntent> compiled = BlockIntentCompiler.compile(plan, context);
        GroundFloorPlan ground = assembly.ground();
        BuildingShell groundShell = assembly.groundShell();
        Optional<UpperFloorPlan> upper = assembly.upper();
        Optional<BuildingShell> upperShell = assembly.upperShell();
        Optional<StairFlight> flight = assembly.flight();
        if (upper.isEmpty() || upperShell.isEmpty() || flight.isEmpty()) {
            StoreyLevels levels = StoreyLevels.singleStorey(
                    ground.floor().floorY(), ground.program().storeyHeight());
            CellSet clear = roomCells(ground.floor().rooms());
            CellSet structural = groundShell.structuralCells();
            BuildingDomains domains = new BuildingDomains(
                    clear, structural, CellSet.of(), structural, CellSet.of(), CellSet.of(),
                    clear);
            return new Fixture(context, plan, compiled, domains, levels, CellSet.of(), CellSet.of());
        }
        UpperFloorPlan upperFloor = upper.get();
        BuildingShell shell = upperShell.get();
        StairFlight stair = flight.get();
        CellSet voidCells = stair.openingCells()
                .union(stair.centerColumn())
                .union(stair.entryLanding())
                .union(stair.exitLanding());
        CellSet posts = HouseBlockPlanner.plannedCornerPosts(upperFloor.rooms())
                .difference(upperFloor.rooms().floorCells())
                .difference(voidCells);
        if (ground.floor().roomById("stair_room").isPresent()) {
            posts = posts.union(ground.floor().roomById("stair_room").get().cornerPostCells()
                    .difference(shell.floorCells())
                    .difference(voidCells));
        }
        CellSet clear = roomCells(ground.floor().rooms());
        CellSet structural = groundShell.structuralCells();
        CellSet upperOccupied = shell.structuralCells()
                .union(upperFloor.stairCoreCells())
                .union(posts);
        CellSet deck = deckCells(plan);
        BuildingDomains domains = new BuildingDomains(
                clear, structural, upperOccupied, structural.difference(upperOccupied),
                deck, CellSet.of(), clear.difference(upperOccupied).difference(deck));
        StoreyLevels levels = StoreyLevels.twoStorey(
                ground.floor().floorY(), upperFloor.floorY(), ground.program().storeyHeight());
        return new Fixture(context, plan, compiled, domains, levels, upperFloor.floorCells(),
                upperFloor.stairShaftOpeningCells().union(upperFloor.centerColumn()));
    }

    private static CellSet deckCells(HousePlan plan) {
        CellSet deck = CellSet.of();
        for (BlockIntent intent : plan.localIntents()) {
            if (intent.owner().equals("roof.terrace")) {
                deck = deck.union(CellSet.of(new RectInt(
                        intent.pos().right(), intent.pos().right() + 1,
                        intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET,
                        intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET + 1)));
            }
        }
        return deck;
    }

    private static CellSet roomCells(List<RoomPlan> rooms) {
        CellSet cells = CellSet.of();
        for (RoomPlan room : rooms) {
            cells = cells.union(room.cells());
        }
        return cells;
    }

    private static void audit(Fixture fixture) {
        FinalRoofCoverageAssert.assertCoverage(
                fixture.plan(), fixture.compiled(), fixture.domains(),
                fixture.levels(), fixture.context());
    }

    @Test
    void twoStoreyFullCoverageHasNoLowerRoofUnderTheUpperFloor() {
        int full = 0;
        for (long seed = 0; seed < 16; seed++) {
            Fixture fixture = fixture(seed);
            if (fixture.domains().upperOccupiedCells().isEmpty()) {
                continue;
            }
            audit(fixture);
            full++;
        }
        assertTrue(full > 0, "expected at least one fully covered two-storey fixture");
    }

    @Test
    void partialCoverageDeckKeepsOneSourcePerColumn() {
        int partial = 0;
        for (long seed = 0; seed < 16; seed++) {
            Fixture fixture = fixture(seed);
            if (fixture.domains().upperOccupiedCells().isEmpty()
                    || fixture.domains().deckCells().isEmpty()
                    || fixture.domains().weatherRequiredCells().isEmpty()) {
                continue;
            }
            audit(fixture);
            partial++;
        }
        assertTrue(partial > 0, "expected at least one partially covered fixture with a deck");
    }

    @Test
    void explicitOpenCellMustNotBeCoveredByARoof() {
        Fixture fixture = fixture(4L);
        CellSet.Cell open = fixture.domains().clearCells().iterator().next();
        BuildingDomains declaredOpen = new BuildingDomains(
                CellSet.of(new RectInt(open.x(), open.x() + 1, open.z(), open.z() + 1)),
                CellSet.of(new RectInt(open.x(), open.x() + 1, open.z(), open.z() + 1)),
                CellSet.of(),
                CellSet.of(),
                CellSet.of(),
                CellSet.of(new RectInt(open.x(), open.x() + 1, open.z(), open.z() + 1)),
                CellSet.of());
        assertThrows(AssertionError.class, () -> FinalRoofCoverageAssert.assertCoverage(
                fixture.plan(), fixture.compiled(), declaredOpen, fixture.levels(), fixture.context()));
    }

    @Test
    void singleStoreyClearCellsAreCoveredByTopRoof() {
        audit(fixture(0L));
    }

    @Test
    void rectangularLAndNotchShapesStayContinuousAndKeepTheNotch() {
        CellSet rectangle = CellSet.of(new RectInt(0, 8, 0, 8));
        CellSet lShape = rectangle.union(CellSet.of(new RectInt(8, 12, 0, 3)));
        CellSet notch = rectangle.union(CellSet.of(new RectInt(8, 12, 0, 8)))
                .difference(CellSet.of(new RectInt(9, 10, 4, 6)));
        for (CellSet shape : List.of(rectangle, lShape, notch)) {
            RoofPlan roof = RoofGenerator.generateRectangular(shape, CellSet.of(), 64, 11L);
            assertFalse(roof.cells().isEmpty(), "shape has no top roof: " + shape);
            for (CellSet.Cell cell : shape) {
                assertTrue(roof.covers(cell.x(), cell.z()),
                        "outline column has no top surface: " + cell + " in " + shape);
            }
        }
        RoofPlan notched = RoofGenerator.generateRectangular(notch, CellSet.of(), 64, 11L);
        assertFalse(notched.cells().isEmpty(), "the shape must produce roof cells");
        RoofPlan lRoof = RoofGenerator.generateRectangular(lShape, CellSet.of(), 64, 11L);
        assertFalse(lRoof.covers(10, 5), "the edge notch must stay open");
    }

    @Test
    void twoStoreyCoveredColumnsUseOnlyUpperFloorAsCeiling() {
        int full = 0;
        for (long seed = 0; seed < 16; seed++) {
            Fixture fixture = fixture(seed);
            if (fixture.domains().upperOccupiedCells().isEmpty()) {
                continue;
            }
            full++;
            for (CellSet.Cell cell : fixture.upperFloorCells()) {
                if (fixture.upperOpenCells().contains(cell.x(), cell.z())) {
                    continue;
                }
                List<WorldIntent> column = column(fixture, cell);
                WorldIntent ceiling = firstNonSupportAbove(column, fixture.levels().floorY());
                assertNotNull(ceiling, "2F-covered cell " + cell.x() + "," + cell.z() + " has no ceiling");
                assertEquals(fixture.levels().upperFloorY(), ceiling.pos().y(),
                        "2F-covered cell " + cell.x() + "," + cell.z() + " has ceiling at "
                                + ceiling.pos().y() + " owner=" + ceiling.owner() + " column=" + column);
                assertTrue(isUpperSource(ceiling.owner()),
                        "2F-covered cell " + cell.x() + "," + cell.z() + " is covered by " + ceiling.owner());
                assertFalse(hasOwnerAtOrAbove(column, "roof.lower", fixture.levels().upperFloorY()),
                        "2F-covered cell " + cell.x() + "," + cell.z() + " also carries an independent lower roof");
            }
        }
        assertTrue(full > 0, "expected at least one fully covered two-storey fixture");
    }

    @Test
    void deckTopIsSingleTerraceAndNeverOpenAirRoof() {
        int decks = 0;
        for (long seed = 0; seed < 16; seed++) {
            Fixture fixture = fixture(seed);
            if (fixture.domains().deckCells().isEmpty()) {
                continue;
            }
            decks++;
            for (CellSet.Cell cell : fixture.domains().deckCells()) {
                List<WorldIntent> column = column(fixture, cell);
                List<WorldIntent> tops = new ArrayList<>();
                for (WorldIntent intent : column) {
                    if (intent.pos().y() == fixture.levels().upperFloorY()) {
                        tops.add(intent);
                    }
                }
                assertEquals(1, tops.size(),
                        "deck cell " + cell.x() + "," + cell.z() + " has " + tops.size() + " deck tops");
                assertEquals("roof.terrace", tops.get(0).owner(),
                        "deck cell " + cell.x() + "," + cell.z() + " is not owned by the terrace");
                assertFalse(hasOwnerAtOrAbove(column, "roof.lower", fixture.levels().upperFloorY()),
                        "deck cell " + cell.x() + "," + cell.z() + " is misjudged as a 1F open-air roof");
            }
        }
        assertTrue(decks > 0, "expected at least one deck fixture");
    }

    @Test
    void oneStoreyOpenAirColumnsStillCarryLowerRoof() {
        int open = 0;
        for (long seed = 0; seed < 16; seed++) {
            Fixture fixture = fixture(seed);
            if (fixture.domains().weatherRequiredCells().isEmpty()
                    || fixture.domains().upperOccupiedCells().isEmpty()) {
                continue;
            }
            open++;
            for (CellSet.Cell cell : fixture.domains().weatherRequiredCells()) {
                List<WorldIntent> column = column(fixture, cell);
                WorldIntent roof = firstAbove(column, fixture.levels().floorY());
                assertNotNull(roof, "weather-required cell " + cell.x() + "," + cell.z() + " has no lower roof");
                assertTrue(roof.owner().startsWith("roof.lower"),
                        "weather-required cell " + cell.x() + "," + cell.z() + " has " + roof.owner());
            }
        }
        assertTrue(open > 0, "expected at least one open-air fixture");
    }

    private static List<WorldIntent> column(Fixture fixture, CellSet.Cell cell) {
        GridPos world = fixture.context().orientation().toWorld(fixture.context().origin(),
                new LocalPos(cell.x(), 0, cell.z() + HouseBlockPlanner.FORWARD_OFFSET));
        List<WorldIntent> column = new ArrayList<>();
        for (WorldIntent intent : fixture.compiled()) {
            if (intent.pos().x() == world.x() && intent.pos().z() == world.z()) {
                column.add(intent);
            }
        }
        column.sort(Comparator.comparingInt(intent -> intent.pos().y()));
        return column;
    }

    private static WorldIntent firstAbove(List<WorldIntent> column, int floorY) {
        for (WorldIntent intent : column) {
            if (intent.pos().y() > floorY) {
                return intent;
            }
        }
        return null;
    }

    private static WorldIntent firstNonSupportAbove(List<WorldIntent> column, int floorY) {
        for (WorldIntent intent : column) {
            if (intent.pos().y() > floorY && !isStructural(intent.owner())) {
                return intent;
            }
        }
        return null;
    }

    private static boolean hasOwnerAtOrAbove(List<WorldIntent> column, String owner, int y) {
        for (WorldIntent intent : column) {
            if (intent.pos().y() >= y && intent.owner().equals(owner)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isUpperSource(String owner) {
        return owner.equals("floor.upper")
                || owner.equals("floor.upper.infill")
                || owner.equals("wall")
                || owner.equals("window")
                || owner.startsWith("corner.post");
    }

    private static boolean isStructural(String owner) {
        return owner.startsWith("support.")
                || owner.startsWith("corner.post")
                || owner.contains("wall")
                || owner.contains("window")
                || owner.contains("door")
                || owner.contains("stair");
    }
}