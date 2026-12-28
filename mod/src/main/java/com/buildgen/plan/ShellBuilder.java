package com.buildgen.plan;

import com.buildgen.csg.CsgShellPlan;
import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.OutlineExtractor;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;

/**
 * Derives the B2 {@link BuildingShell} from a B1 plan.
 *
 * <p>The shell is a complement, not a second room layout:
 * {@code structural = floor.structuralCells()},
 * {@code wall = CSG wall columns ∩ structural - shaft}, and
 * {@code openOutdoor = site - structural}. Free corner posts are CSG solid cells
 * outside the structural envelope, so they stay planner-owned post intents
 * rather than {@code wallCells}. The stair is a normal room, so its clear cells
 * are floor cells; only an upper storey carries a stair shaft.</p>
 *
 * <p>Every check fails with {@link PlanValidationException}; there is no
 * partially built shell. The package-private overload exists so negative tests
 * can inject a floor that the B1 entry point would reject; the public entry
 * point runs exactly the same checks.</p>
 */
public final class ShellBuilder {
    private static final String STAGE = "building_shell";

    private ShellBuilder() {
    }

    public static BuildingShell build(GroundFloorPlan plan) {
        Objects.requireNonNull(plan, "plan");
        return build(plan.floor(), plan.entryLanding(), plan.entranceAnchor(),
                plan.wallOverrides());
    }

    static BuildingShell build(
            FloorPlan floor,
            CellSet entryLanding,
            BoundaryEdge entranceAnchor) {
        return build(floor, entryLanding, entranceAnchor, java.util.Map.of());
    }

    static BuildingShell build(
            FloorPlan floor,
            CellSet entryLanding,
            BoundaryEdge entranceAnchor,
            java.util.Map<GridPos, com.buildgen.style.MaterialSlot> wallOverrides) {
        Objects.requireNonNull(floor, "floor");
        Objects.requireNonNull(entryLanding, "entryLanding");
        Objects.requireNonNull(entranceAnchor, "entranceAnchor");
        Objects.requireNonNull(wallOverrides, "wallOverrides");
        if (entryLanding.isEmpty()) {
            throw fail("entry landing must not be empty");
        }

        CellSet site = floor.allowedFootprint();
        CellSet roomStructural = floor.structuralCells();
        CellSet floorCells = floor.floorCells();
        CellSet shaft = CellSet.of();

        requireInside(roomStructural, site, "room structural cells");
        requireInside(entryLanding, site, "entry landing");
        CellSet structural = roomStructural;
        // CSG wall columns include free-standing corner posts outside the room
        // envelope. Those posts are carried by the block planner, not by
        // wallCells: intersecting with the structural envelope keeps the
        // floor/wall/shaft partition and every WallInfo on the envelope.
        CellSet wall = CsgShellPlan.wallColumns(floor).intersection(structural).difference(shaft);
        CellSet openOutdoor = site.difference(structural);
        for (GridPos pos : wallOverrides.keySet()) {
            if (!wall.contains(pos.x(), pos.z())) {
                throw fail("wall override " + pos + " is not a ground-floor wall cell");
            }
        }

        requireDisjoint(floorCells, shaft, "floor cells", "stair shaft");
        requireDisjoint(floorCells, wall, "floor cells", "wall cells");
        requireDisjoint(wall, shaft, "wall cells", "stair shaft");
        if (!floorCells.union(wall).union(shaft).equals(structural)) {
            throw fail("floor, wall and shaft cells must partition the structural cells");
        }
        requireInside(structural, site, "structural cells");

        if (!structural.isConnected()) {
            throw fail("structural cells must be 4-neighbour connected");
        }

        for (CellSet.Cell cell : floorCells) {
            for (Side side : Side.values()) {
                int x = cell.x() + side.dx();
                int z = cell.z() + side.dz();
                if (!structural.contains(x, z)) {
                    throw fail("floor cell " + cell + " is exposed to open outdoor cell ("
                            + x + ", " + z + ")");
                }
            }
        }

        for (CellSet.Cell cell : wall) {
            boolean supported = false;
            for (Side side : Side.values()) {
                if (floorCells.contains(cell.x() + side.dx(), cell.z() + side.dz())
                        || shaft.contains(cell.x() + side.dx(), cell.z() + side.dz())) {
                    supported = true;
                    break;
                }
            }
            if (!supported) {
                throw fail("wall cell " + cell + " touches neither a floor cell nor the stair shaft");
            }
        }

        for (CellSet.Cell cell : shaft) {
            for (Side side : Side.values()) {
                int x = cell.x() + side.dx();
                int z = cell.z() + side.dz();
                if (!shaft.contains(x, z) && !wall.contains(x, z)) {
                    throw fail("stair shaft cell " + cell + " is not enclosed by wall at ("
                            + x + ", " + z + ")");
                }
            }
        }

        for (CellSet component : openOutdoor.components4()) {
            if (!touchesSiteBoundary(component, site)) {
                throw fail("ENCLOSED_OUTDOOR_VOID at " + describe(component));
            }
        }
        CellSet enclosedVoids = OutlineExtractor.enclosedVoids(
                structural, site.bounds().orElseThrow().expand(1));
        if (!enclosedVoids.isEmpty()) {
            throw fail("structural cells enclose an outdoor void at " + describe(enclosedVoids));
        }

        int wallY = floor.floorY();
        int dx = entranceAnchor.side().dx();
        int dz = entranceAnchor.side().dz();
        GridPos entryWall = new GridPos(
                entranceAnchor.x() + dx, wallY, entranceAnchor.z() + dz);
        if (!wall.contains(entryWall.x(), entryWall.z())) {
            throw fail("entry wall cell " + entryWall + " is not a wall cell");
        }
        if (floorCells.contains(entryWall.x(), entryWall.z())
                || shaft.contains(entryWall.x(), entryWall.z())) {
            throw fail("entry wall cell " + entryWall + " is floor or stair shaft");
        }
        if (!floorCells.contains(entranceAnchor.x(), entranceAnchor.z())) {
            throw fail("entrance anchor " + entranceAnchor + " is not inside a room clear cell");
        }
        if (!entryLanding.contains(entranceAnchor.x() + 2 * dx, entranceAnchor.z() + 2 * dz)) {
            throw fail("entry landing must contain the anchor's second outward cell ("
                    + (entranceAnchor.x() + 2 * dx) + ", " + (entranceAnchor.z() + 2 * dz) + ")");
        }
        CellSet entryWallSet = CellSet.of(
                new RectInt(entryWall.x(), entryWall.x() + 1, entryWall.z(), entryWall.z() + 1));
        if (entryLanding.sharedEdges(entryWallSet).isEmpty()) {
            throw fail("entry landing " + entryLanding.bounds().orElseThrow()
                    + " does not share an edge with entry wall cell " + entryWall);
        }
        if (!entryLanding.intersection(structural).isEmpty()) {
            throw fail("entry landing overlaps structural cells at "
                    + describe(entryLanding.intersection(structural)));
        }

        // The stair is a sub-region of a normal room. It adds no wall, door or
        // shaft cell: its cells are already floor of the host room.

        Map<CellSet.Cell, String> floorOwners = new HashMap<>();
        for (RoomPlan room : floor.rooms()) {
            for (CellSet.Cell cell : room.cells()) {
                floorOwners.put(cell, room.id());
            }
        }

        Map<GridPos, WallInfo> walls = new LinkedHashMap<>();
        CellSet.Builder exterior = CellSet.builder();
        CellSet.Builder interior = CellSet.builder();
        CellSet.Builder shared = CellSet.builder();
        CellSet.Builder shaftWall = CellSet.builder();
        for (CellSet.Cell cell : wall) {
            boolean isExterior = false;
            boolean shaftAdjacent = false;
            TreeSet<String> roomIds = new TreeSet<>();
            for (Side side : Side.values()) {
                int x = cell.x() + side.dx();
                int z = cell.z() + side.dz();
                if (!structural.contains(x, z)) {
                    isExterior = true;
                }
                if (shaft.contains(x, z)) {
                    shaftAdjacent = true;
                }
                String owner = floorOwners.get(new CellSet.Cell(x, z));
                if (owner != null) {
                    roomIds.add(owner);
                }
            }
            GridPos pos = new GridPos(cell.x(), wallY, cell.z());
            boolean entryDoorWall = pos.x() == entryWall.x() && pos.z() == entryWall.z();
            WallInfo info = new WallInfo(
                    pos, roomIds, isExterior, shaftAdjacent, entryDoorWall);
            walls.put(pos, info);
            RectInt rect = new RectInt(cell.x(), cell.x() + 1, cell.z(), cell.z() + 1);
            (isExterior ? exterior : interior).add(rect);
            if (info.shared()) {
                shared.add(rect);
            }
            if (shaftAdjacent) {
                shaftWall.add(rect);
            }
        }

        return new BuildingShell(
                site,
                structural,
                floorCells,
                shaft,
                wall,
                openOutdoor,
                exterior.build(),
                interior.build(),
                shared.build(),
                shaftWall.build(),
                walls,
                wallOverrides,
                entryWall);
    }

    /**
     * Builds the upper storey's shell from its room-based floor plan. The upper
     * storey has no entrance door, so {@link BuildingShell#NO_ENTRY_WALL} is
     * carried instead and {@code stairEntryWallCell} stays empty: the stair
     * reaches this storey through the shaft opening, not through a wall.
     *
     * <p>The site is the ground projection; upper structure is the room
     * envelopes union the stair core envelope, so unused ground projection
     * becomes open outdoor space instead of an invented roof slab.</p>
     */
    public static BuildingShell buildUpper(UpperFloorPlan upper) {
        Objects.requireNonNull(upper, "upper");
        FloorPlan rooms = upper.rooms();
        CellSet site = rooms.allowedFootprint();
        CellSet structural = upper.structuralCells();
        CellSet exitFloors = upper.exitLanding().union(upper.exitApproach()).union(upper.entryLanding());
        CellSet floorCells = upper.floorCells();
        CellSet openAir = upper.openAirCells();
        CellSet shaft = upper.stairCoreCells()
                .difference(upper.exitLanding()).difference(upper.entryLanding());
        CellSet wall = CsgShellPlan.wallColumns(upper).intersection(structural).difference(shaft);
        CellSet openOutdoor = site.difference(structural);

        requireInside(structural, site, "upper structural cells");
        requireInside(floorCells, site, "upper floor cells");
        requireInside(shaft, site, "upper stair shaft");
        requireInside(openAir, site, "upper template voids");
        requireDisjoint(floorCells, shaft, "upper floor cells", "upper stair shaft");
        requireDisjoint(floorCells, wall, "upper floor cells", "upper wall cells");
        requireDisjoint(floorCells, openAir, "upper floor cells", "upper template voids");
        requireDisjoint(wall, shaft, "upper wall cells", "upper stair shaft");
        requireDisjoint(wall, openAir, "upper wall cells", "upper template voids");
        requireDisjoint(shaft, openAir, "upper stair shaft", "upper template voids");
        if (!floorCells.union(wall).union(shaft).union(openAir).equals(structural)) {
            throw fail("upper floor, wall, shaft and template voids must partition the upper structure");
        }
        if (!structural.isConnected()) {
            throw fail("upper structural cells must be 4-neighbour connected");
        }
        for (CellSet.Cell cell : floorCells) {
            for (Side side : Side.values()) {
                int x = cell.x() + side.dx();
                int z = cell.z() + side.dz();
                if (!structural.contains(x, z)) {
                    throw fail("upper floor cell " + cell + " is exposed to open outdoor cell ("
                            + x + ", " + z + ")");
                }
            }
        }
        for (CellSet.Cell cell : wall) {
            boolean supported = false;
            for (Side side : Side.values()) {
                if (floorCells.contains(cell.x() + side.dx(), cell.z() + side.dz())
                        || shaft.contains(cell.x() + side.dx(), cell.z() + side.dz())) {
                    supported = true;
                    break;
                }
            }
            if (!supported) {
                throw fail("upper wall cell " + cell
                        + " touches neither a floor cell nor the stair shaft");
            }
        }
        for (CellSet.Cell cell : shaft) {
            for (Side side : Side.values()) {
                int x = cell.x() + side.dx();
                int z = cell.z() + side.dz();
                if (!shaft.contains(x, z) && !wall.contains(x, z)
                        && !exitFloors.contains(x, z)) {
                    throw fail("upper stair shaft cell " + cell + " is not enclosed at ("
                            + x + ", " + z + ")");
                }
            }
        }
        for (CellSet component : openOutdoor.components4()) {
            if (!touchesSiteBoundary(component, site)) {
                throw fail("ENCLOSED_OUTDOOR_VOID at " + describe(component));
            }
        }
        CellSet enclosedVoids = OutlineExtractor.enclosedVoids(
                structural, site.bounds().orElseThrow().expand(1));
        if (!enclosedVoids.isEmpty()) {
            throw fail("upper structural cells enclose an outdoor void at " + describe(enclosedVoids));
        }

        int wallY = upper.floorY();
        Map<CellSet.Cell, String> floorOwners = new HashMap<>();
        for (RoomPlan room : rooms.rooms()) {
            for (CellSet.Cell cell : room.cells()) {
                floorOwners.put(cell, room.id());
            }
        }
        Map<GridPos, WallInfo> walls = new LinkedHashMap<>();
        CellSet.Builder exterior = CellSet.builder();
        CellSet.Builder interior = CellSet.builder();
        CellSet.Builder shared = CellSet.builder();
        CellSet.Builder shaftWall = CellSet.builder();
        for (CellSet.Cell cell : wall) {
            boolean isExterior = false;
            boolean shaftAdjacent = false;
            TreeSet<String> roomIds = new TreeSet<>();
            for (Side side : Side.values()) {
                int x = cell.x() + side.dx();
                int z = cell.z() + side.dz();
                if (!structural.contains(x, z)) {
                    isExterior = true;
                }
                if (shaft.contains(x, z)) {
                    shaftAdjacent = true;
                }
                String owner = floorOwners.get(new CellSet.Cell(x, z));
                if (owner != null) {
                    roomIds.add(owner);
                }
            }
            GridPos pos = new GridPos(cell.x(), wallY, cell.z());
            WallInfo info = new WallInfo(pos, roomIds, isExterior, shaftAdjacent, false);
            walls.put(pos, info);
            RectInt rect = new RectInt(cell.x(), cell.x() + 1, cell.z(), cell.z() + 1);
            (isExterior ? exterior : interior).add(rect);
            if (info.shared()) {
                shared.add(rect);
            }
            if (shaftAdjacent) {
                shaftWall.add(rect);
            }
        }

        return new BuildingShell(
                site,
                structural,
                floorCells,
                shaft,
                wall,
                openOutdoor,
                exterior.build(),
                interior.build(),
                shared.build(),
                shaftWall.build(),
                walls,
                java.util.Map.of(),
                BuildingShell.NO_ENTRY_WALL,
                openAir);
    }

    static CellSet dilate(CellSet cells) {
        return cells.dilate4();
    }

    private static RoomPlan roomById(FloorPlan floor, String roomId) {
        for (RoomPlan room : floor.rooms()) {
            if (room.id().equals(roomId)) {
                return room;
            }
        }
        throw fail("stair reservation host room '" + roomId + "' does not exist");
    }

    private static boolean touchesSiteBoundary(CellSet component, CellSet site) {
        for (CellSet.Cell cell : component) {
            for (Side side : Side.values()) {
                if (!site.contains(cell.x() + side.dx(), cell.z() + side.dz())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void requireInside(CellSet cells, CellSet site, String what) {
        CellSet outside = cells.difference(site);
        if (!outside.isEmpty()) {
            throw fail(what + " leave the site at " + describe(outside));
        }
    }

    private static void requireDisjoint(CellSet first, CellSet second, String firstName, String secondName) {
        CellSet overlap = first.intersection(second);
        if (!overlap.isEmpty()) {
            throw fail(firstName + " and " + secondName + " overlap at " + describe(overlap));
        }
    }

    private static String describe(CellSet cells) {
        CellSet.Cell cell = cells.iterator().next();
        return "(" + cell.x() + ", " + cell.z() + ")";
    }

    private static PlanValidationException fail(String message) {
        return new PlanValidationException(STAGE, message);
    }
}
