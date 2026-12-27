package com.buildgen.csg;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.BlockIntent;
import com.buildgen.plan.Door;
import com.buildgen.plan.DoorPlan;
import com.buildgen.plan.FloorPlan;
import com.buildgen.plan.GroundFloorPlan;
import com.buildgen.plan.Passage;
import com.buildgen.plan.RoomPlan;
import com.buildgen.plan.StairFlight;
import com.buildgen.plan.UpperFloorPlan;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Read-only S1a comparison entry: builds the CSG 1F/2F bodies from the existing
 * ground plan, door plan and upper plan, and normalizes every opening into one
 * subtractive set.
 *
 * <p>This class never changes a plan. It reads room envelopes, the stair core and
 * the production door/passage data, then assembles the same CSG bodies the
 * prototype uses. The comparison helpers expose wall-column differences so the
 * report can separate a lost wall from an added corner post. S1b makes the
 * production {@code ShellBuilder} and stair-post carry consume
 * {@link #wallColumns} and {@link #stairCornerPosts}; nothing here writes a plan
 * or a block intent.</p>
 *
 * <p>Opening sources are named so a diff can be traced: {@code door:ENTRY},
 * {@code door:ROOM}, {@code passage}, {@code window}, {@code stair}, and
 * {@code atrium(synthetic)}. Doors and passages are plan data; windows are read
 * from the production block intents because {@link DoorPlan} has no window field;
 * the stair hole is read from {@link StairFlight#openingCells()}.</p>
 */
public final class CsgShellPlan {
    /** One normalized subtractive opening and where it came from. */
    public record Opening(CsgOpening.Kind kind, CsgBox volume, String source) {
        public Opening {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(volume, "volume");
            Objects.requireNonNull(source, "source");
        }
    }

    /** Wall columns that differ between CSG and the production shell. */
    public record WallDiff(CellSet expected, CellSet actual, CellSet missing, CellSet extra) {
        public WallDiff {
            expected = expected == null ? CellSet.of() : expected;
            actual = actual == null ? CellSet.of() : actual;
            missing = missing == null ? CellSet.of() : missing;
            extra = extra == null ? CellSet.of() : extra;
        }
    }

    private final int floorY;
    private final int upperY;
    private final CsgBuilding ground;
    private final CsgBuilding upper;
    private final CellSet stairCornerPosts;
    private final List<Opening> groundOpenings;
    private final List<Opening> upperOpenings;

    private CsgShellPlan(
            int floorY,
            int upperY,
            CsgBuilding ground,
            CsgBuilding upper,
            CellSet stairCornerPosts,
            List<Opening> groundOpenings,
            List<Opening> upperOpenings) {
        this.floorY = floorY;
        this.upperY = upperY;
        this.ground = ground;
        this.upper = upper;
        this.stairCornerPosts = stairCornerPosts;
        this.groundOpenings = List.copyOf(groundOpenings);
        this.upperOpenings = List.copyOf(upperOpenings);
    }

    /**
     * Builds both floors. {@code productionIntents} is read only for windows;
     * {@code productionForwardOffset} is the planner's plan-z offset (4) used to
     * recover the plan cell from a production intent.
     */
    public static CsgShellPlan of(
            GroundFloorPlan groundPlan,
            DoorPlan doors,
            UpperFloorPlan upperPlan,
            StairFlight flight,
            List<BlockIntent> productionIntents,
            int productionForwardOffset,
            RectInt syntheticAtrium) {
        Objects.requireNonNull(groundPlan, "groundPlan");
        Objects.requireNonNull(doors, "doors");
        Objects.requireNonNull(upperPlan, "upperPlan");
        Objects.requireNonNull(flight, "flight");
        Objects.requireNonNull(productionIntents, "productionIntents");
        Objects.requireNonNull(doors.shell(), "doors.shell");

        int floorY = groundPlan.floor().floorY();
        int upperY = upperPlan.floorY();
        List<Opening> groundOpenings = new ArrayList<>();
        List<Opening> upperOpenings = new ArrayList<>();

        for (Door door : doors.doors()) {
            int x = door.wallCell().x();
            int z = door.wallCell().z();
            groundOpenings.add(new Opening(CsgOpening.Kind.DOOR,
                    CsgOpening.door(x, z, floorY).volume(),
                    "door:" + door.kind() + "(" + x + "," + z + ")"));
        }
        for (Passage passage : doors.passages()) {
            int x = passage.wallCell().x();
            int z = passage.wallCell().z();
            groundOpenings.add(new Opening(CsgOpening.Kind.PASSAGE,
                    CsgOpening.passage(x, z, floorY).volume(),
                    "passage(" + x + "," + z + ")"));
        }

        for (BlockIntent intent : productionIntents) {
            boolean legacyWindow = intent.owner().equals("window");
            boolean componentPane = intent.owner().equals("component.windows")
                    && intent.state().id().equals("minecraft:glass_pane");
            if (!legacyWindow && !componentPane) {
                continue;
            }
            int x = intent.pos().right();
            int z = intent.pos().forward() - productionForwardOffset;
            int y = intent.pos().y() + floorY;
            if (y >= floorY && y < ceilingY(floorY)) {
                upperOpeningsForWindow(groundOpenings, x, y, z, floorY);
            } else if (y >= upperY && y < ceilingY(upperY)) {
                upperOpeningsForWindow(upperOpenings, x, y, z, upperY);
            }
        }

        List<Opening> groundSlab = new ArrayList<>();
        List<Opening> upperSlab = new ArrayList<>();
        for (RectInt rect : upperPlan.stairShaftOpeningCells().rectangles()) {
            groundSlab.add(new Opening(CsgOpening.Kind.STAIRWELL,
                    new CsgBox(rect.x0(), rect.x1(),
                            floorY + 1, floorY + CsgRoomSolid.FLOOR_RISE + 1,
                            rect.z0(), rect.z1()),
                    "stair.floor@" + rect));
            upperSlab.add(new Opening(CsgOpening.Kind.STAIRWELL,
                    new CsgBox(rect.x0(), rect.x1(),
                            upperY, upperY + CsgRoomSolid.FLOOR_RISE,
                            rect.z0(), rect.z1()),
                    "stair.upper@" + rect));
        }
        if (syntheticAtrium != null) {
            groundSlab.add(new Opening(CsgOpening.Kind.VOID,
                    new CsgBox(syntheticAtrium.x0(), syntheticAtrium.x1(),
                            floorY + 1, floorY + CsgRoomSolid.FLOOR_RISE + 1,
                            syntheticAtrium.z0(), syntheticAtrium.z1()),
                    "atrium(synthetic).floor@" + syntheticAtrium));
            upperSlab.add(new Opening(CsgOpening.Kind.VOID,
                    new CsgBox(syntheticAtrium.x0(), syntheticAtrium.x1(),
                            upperY, upperY + CsgRoomSolid.FLOOR_RISE,
                            syntheticAtrium.z0(), syntheticAtrium.z1()),
                    "atrium(synthetic).upper@" + syntheticAtrium));
        }

        CellSet stairPosts = stairCornerPosts(groundPlan, upperPlan, flight);
        CellSet stairOpen = upperPlan.stairShaftOpeningCells().union(upperPlan.centerColumn()).union(upperPlan.exitLanding());
        for (var part : groundPlan.flights(flight)) stairOpen = stairOpen.union(part.entryLanding());
        // Free-standing corner posts live outside the room envelopes, so the CSG
        // mass has to carry them explicitly or the wall columns lose them.
        CellSet groundPosts = usablePosts(groundPlan.floor(),
                doors.doorWallCells().union(doors.doorHeadCells()));
        CellSet upperPosts = usablePosts(upperPlan.rooms(), stairOpen);
        CsgBuilding ground = CsgBuilding.of(groundPlan)
                .withExtraSolid(stairPosts.union(groundPosts))
                .withOpenings(toOpenings(groundOpenings))
                .withSlabOpenings(toOpenings(groundSlab));
        CsgBuilding upper = CsgBuilding.ofUpper(upperPlan)
                .withExtraSolid(stairPosts.union(upperPosts))
                .withOpenings(toOpenings(upperOpenings))
                .withSlabOpenings(toOpenings(upperSlab));

        return new CsgShellPlan(floorY, upperY, ground, upper, stairPosts,
                combine(groundOpenings, groundSlab), combine(upperOpenings, upperSlab));
    }

    private static void upperOpeningsForWindow(
            List<Opening> out, int x, int absoluteY, int z, int floorY) {
        out.add(new Opening(CsgOpening.Kind.WINDOW,
                new CsgBox(x, x + 1, absoluteY, absoluteY + 1, z, z + 1),
                "window(" + x + "," + absoluteY + "," + z + ")"));
    }

    /**
     * The stair posts the production planner carries from 1F: the stair room's
     * four corner posts, minus the upper floor cells and the stair opening itself.
     * Without this the upper floor keeps the three outer posts the t682 run
     * measured as missing.
     */
    public static CellSet stairCornerPosts(
            GroundFloorPlan groundPlan, UpperFloorPlan upperPlan, StairFlight flight) {
        RoomPlan stairRoom = groundPlan.stairRoom().orElse(null);
        if (stairRoom == null) {
            return CellSet.of();
        }
        CellSet stairOpen = upperPlan.stairShaftOpeningCells().union(upperPlan.centerColumn()).union(upperPlan.exitLanding());
        for (var part : groundPlan.flights(flight)) stairOpen = stairOpen.union(part.entryLanding());
        CellSet corners = stairRoom.cornerPostCells();
        for (var extra : groundPlan.additionalStairs()) {
            corners = corners.union(groundPlan.stairRoomFor(extra).cornerPostCells());
        }
        return corners
                .difference(upperPlan.floorCells())
                .difference(stairOpen);
    }

    /**
     * The CSG wall columns of one storey: solid columns at the clear rows, after
     * both slabs are carved. Corner-post columns are included; the shell keeps
     * them out of {@code wallCells} because they lie outside the structural
     * envelope.
     */
    public static CellSet wallColumns(FloorPlan floor) {
        Objects.requireNonNull(floor, "floor");
        return CsgBuilding.of(floor).wallColumns();
    }

    /**
     * Upper-storey counterpart. The stair core's solid band is added by
     * {@link CsgBuilding#ofUpper(UpperFloorPlan)}; the caller still subtracts the
     * shaft to match the shell partition.
     */
    public static CellSet wallColumns(UpperFloorPlan upper) {
        Objects.requireNonNull(upper, "upper");
        return CsgBuilding.ofUpper(upper).wallColumns();
    }

    public static WallDiff compare(CsgBuilding building, CellSet expected) {
        Objects.requireNonNull(building, "building");
        Objects.requireNonNull(expected, "expected");
        CellSet actual = building.wallColumns();
        return new WallDiff(expected, actual, expected.difference(actual), actual.difference(expected));
    }

    private static int ceilingY(int floorY) {
        return floorY + CsgRoomSolid.FLOOR_RISE;
    }

    private static List<CsgOpening> toOpenings(List<Opening> openings) {
        List<CsgOpening> out = new ArrayList<>(openings.size());
        for (Opening opening : openings) {
            out.add(new CsgOpening(opening.kind(), opening.volume()));
        }
        return out;
    }

    private static List<Opening> combine(List<Opening> side, List<Opening> slab) {
        List<Opening> out = new ArrayList<>(side.size() + slab.size());
        out.addAll(side);
        out.addAll(slab);
        return out;
    }

    public int floorY() {
        return floorY;
    }

    public int upperY() {
        return upperY;
    }

    public CsgBuilding ground() {
        return ground;
    }

    public CsgBuilding upper() {
        return upper;
    }

    public CellSet stairCornerPosts() {
        return stairCornerPosts;
    }

    public List<Opening> groundOpenings() {
        return groundOpenings;
    }

    public List<Opening> upperOpenings() {
        return upperOpenings;
    }

    /** All openings of both floors in one normalized list. */
    public List<Opening> unifiedOpenings() {
        List<Opening> out = new ArrayList<>(groundOpenings.size() + upperOpenings.size());
        out.addAll(groundOpenings);
        out.addAll(upperOpenings);
        return out;
    }

    /** Room rectangle corners that still stand after floor cells and blocked columns. */
    private static CellSet usablePosts(FloorPlan floor, CellSet blocked) {
        CellSet.Builder builder = CellSet.builder();
        for (RoomPlan room : floor.rooms()) {
            for (CellSet.Cell cell : room.cornerPostCells()) {
                builder.add(new com.buildgen.geom.RectInt(
                        cell.x(), cell.x() + 1, cell.z(), cell.z() + 1));
            }
        }
        return builder.build().difference(floor.floorCells()).difference(blocked);
    }
}
