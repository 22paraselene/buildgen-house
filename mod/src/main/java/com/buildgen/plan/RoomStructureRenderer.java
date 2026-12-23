package com.buildgen.plan;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ComponentProfile;
import com.buildgen.config.RoomStructureProfile;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.StylePack;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;

/**
 * Expands a room structure profile over each room's full projection cube using
 * Y slices and 9-slice corner/edge/center scaling.
 */
final class RoomStructureRenderer {
    private enum Role { BASE, CENTER, EDGE, CORNER }

    private record Key(int x, int y, int z) {
    }

    private record Candidate(BlockSpec state, String owner, int priority,
                             int ownPriority, int interiorPriority,
                             int rolePriority, int orderPriority) {
        boolean betterThan(Candidate other) {
            if (other == null) {
                return true;
            }
            if (ownPriority != other.ownPriority) {
                return ownPriority > other.ownPriority;
            }
            if (interiorPriority != other.interiorPriority) {
                return interiorPriority > other.interiorPriority;
            }
            if (orderPriority != other.orderPriority) {
                return orderPriority > other.orderPriority;
            }
            return rolePriority > other.rolePriority;
        }
    }

    private RoomStructureRenderer() {
    }

    static List<BlockIntent> renderFloor(
            BuildingConfig config,
            StylePack style,
            MaterialPalette palette,
            Orientation orientation,
            List<RoomPlan> rooms,
            int storeyNumber,
            int floorY,
            int ceilingY,
            int houseFloorY,
            BuildingConfig.SlabMode slabMode,
            boolean sharedCeiling) {
        return renderFloorInternal(config, style, palette, orientation, rooms, storeyNumber,
                floorY, ceilingY, houseFloorY, slabMode, sharedCeiling, Map.of(), Map.of());
    }

    /**
     * Main floor entry: regular rooms plus the floor's committed annexes, all
     * rendered in one pass. Annex rooms use the same profile/slices/token state
     * resolver with their region masks; they never draw the hollow base cube.
     */
    static List<BlockIntent> renderFloor(
            BuildingConfig config,
            StylePack style,
            MaterialPalette palette,
            Orientation orientation,
            FloorPlan floor,
            int storeyNumber,
            int floorY,
            int ceilingY,
            int houseFloorY,
            BuildingConfig.SlabMode slabMode,
            boolean sharedCeiling) {
        Map<String, AnnexPlan> annexById = new HashMap<>();
        List<RoomPlan> all = new ArrayList<>(floor.rooms());
        for (AnnexPlan annex : floor.annexPlans()) {
            annexById.put(annex.room().id(), annex);
            all.add(annex.room());
        }
        return renderFloorInternal(config, style, palette, orientation, all, storeyNumber,
                floorY, ceilingY, houseFloorY, slabMode, sharedCeiling,
                Map.of(), annexById);
    }

    static List<BlockIntent> renderFloor(
            BuildingConfig config,
            StylePack style,
            MaterialPalette palette,
            Orientation orientation,
            List<RoomPlan> rooms,
            int storeyNumber,
            int floorY,
            int ceilingY,
            int houseFloorY,
            BuildingConfig.SlabMode slabMode,
            boolean sharedCeiling,
            Map<String, RectInt> cubeOverrides) {
        return renderFloorInternal(config, style, palette, orientation, rooms, storeyNumber,
                floorY, ceilingY, houseFloorY, slabMode, sharedCeiling,
                cubeOverrides, Map.of());
    }

    private static List<BlockIntent> renderFloorInternal(
            BuildingConfig config,
            StylePack style,
            MaterialPalette palette,
            Orientation orientation,
            List<RoomPlan> rooms,
            int storeyNumber,
            int floorY,
            int ceilingY,
            int houseFloorY,
            BuildingConfig.SlabMode slabMode,
            boolean sharedCeiling,
            Map<String, RectInt> cubeOverrides,
            Map<String, AnnexPlan> annexById) {
        // Preserve placement order: a later room that bites into an earlier room
        // must own the overlapping ceiling/wall-band cells.
        List<RoomPlan> ordered = new ArrayList<>(rooms);
        Map<Key, Candidate> winners = new LinkedHashMap<>();
        Map<Long, String> clearOwners = new HashMap<>();
        for (RoomPlan room : ordered) {
            if (room.spec().type().isAnnex()) {
                continue;
            }
        for (com.buildgen.geom.CellSet.Cell cell : room.cells()) {
                clearOwners.put(CellSet.columnKey(cell.x(), cell.z()), room.id());
            }
        }
        CellSet openWalls = openWallCells(ordered);
        for (int order = 0; order < ordered.size(); order++) {
            RoomPlan room = ordered.get(order);
            RoomStructureProfile profile = profile(config, style, room);
            if (room.spec().type().isAnnex()) {
                AnnexPlan annex = annexById.get(room.id());
                if (annex == null) {
                    throw new IllegalArgumentException("annex room is not in FloorPlan.annexes(): "
                            + room.id());
                }
                renderAnnexRoom(profile, palette, orientation, room, annex,
                        floorY, ceilingY, winners, order);
                continue;
            }
            int effectiveCeiling = ceilingY;
            if (slabMode == BuildingConfig.SlabMode.DOUBLE
                    && storeyNumber == 1) {
                // Double slab: 1F ceiling sits below the shared upper floor row.
                effectiveCeiling = ceilingY - 1;
            }
            boolean own = room.roomStructure() != null
                    || config.hasExplicitRoomStructure(room.configRoomId());
            int ownPriority = own ? 1 : 0;
            renderRoom(profile, palette, orientation, room, storeyNumber,
                    floorY, effectiveCeiling, houseFloorY, slabMode,
                     ownPriority, order, winners, clearOwners, sharedCeiling,
                     cubeOverrides.getOrDefault(room.id(), room.projectionCube()), openWalls);
        }
        List<BlockIntent> out = new ArrayList<>(winners.size());
        for (Map.Entry<Key, Candidate> entry : winners.entrySet()) {
            Key key = entry.getKey();
            Candidate candidate = entry.getValue();
            out.add(new BlockIntent(
                    new LocalPos(key.x(), key.y() - houseFloorY,
                            key.z() + HouseBlockPlanner.FORWARD_OFFSET),
                    candidate.state(), candidate.owner(), candidate.priority()));
        }
        return out;
    }

    /**
     * Renders an open rectangular annex (the blacksmith shack) from a formal
     * {@code room_structures/*.json} profile through the same slice/tile and
     * token resolver as ordinary rooms. Unlike a house room there is no hollow
     * base cube: each slice declares a region and writes only its mask:
     * FLOOR = usable annex cells (cobble + corner logs), POSTS = surviving
     * rectangle corner columns, ROOF_MAIN = rectangle minus host/structure
     * bites at the canopy row, EAVE_LIP = outer ring top slabs below it.
     */
    private static void renderAnnexRoom(
            RoomStructureProfile profile,
            MaterialPalette palette,
            Orientation orientation,
            RoomPlan room,
            AnnexPlan annex,
            int floorY,
            int ceilingY,
            Map<Key, Candidate> winners,
            int order) {
        CellSet posts = room.cornerPostCells();
        CellSet roofMain = annex.roofMain();
        CellSet eaveLip = annex.eaveLip();
        RectInt rectangle = annex.rectangle();
        // Annex owners are profile-derived; the canonical shack profile id
        // "shack" therefore yields component.shack.structure/.roof.
        String structureOwner = "component." + profile.id() + ".structure";
        String roofOwner = "component." + profile.id() + ".roof";
        int structurePriority = HouseBlockPlanner.COMPONENT_PRIORITY + 25;
        int roofPriority = HouseBlockPlanner.COMPONENT_PRIORITY + 20;
        List<RoomStructureProfile.Slice> slices = profile.slices();
        for (int index = 0; index < slices.size(); index++) {
            RoomStructureProfile.Slice slice = slices.get(index);
            RoomStructureProfile.Region region = slice.region();
            if (region == RoomStructureProfile.Region.ROOM) {
                continue;
            }
            int y = slice.from() == ComponentProfile.OffsetFrom.TOP
                    ? ceilingY - slice.offset() : floorY + slice.offset();
            if (y < floorY || y > ceilingY) {
                continue;
            }
            boolean roofLayer = region == RoomStructureProfile.Region.ROOF_MAIN
                    || region == RoomStructureProfile.Region.EAVE_LIP;
            CellSet mask = switch (region) {
                case FLOOR -> room.cells();
                case POSTS -> posts;
                case ROOF_MAIN -> roofMain;
                case EAVE_LIP -> eaveLip;
                default -> CellSet.of();
            };
            RectInt cube = region == RoomStructureProfile.Region.EAVE_LIP
                    ? rectangle.expand(1) : rectangle;
            // Each region slice keeps its own row claims: slices sharing a row
            // (floor + post base, or posts + eave rim) cover disjoint masks or
            // compete through the normal Candidate order, never by skipping.
            List<Key> rowClaimed = new ArrayList<>();
            renderSlice(profile, palette, orientation, room, cube,
                    cube.width(), cube.height(), y, floorY, ceilingY, 1,
                    BuildingConfig.SlabMode.CEILING, 1, order * 1000 + index, slice,
                    winners, rowClaimed, Map.of(), true, room.cells(), CellSet.of(),
                    false, mask, CellSet.of(),
                    roofLayer ? roofOwner : structureOwner,
                    roofLayer ? roofPriority : structurePriority);
        }
    }

    private static RoomStructureProfile profile(
            BuildingConfig config, StylePack style, RoomPlan room) {
        com.buildgen.config.RoomStructureRef ref = room.roomStructure() != null
                ? room.roomStructure() : config.roomStructureFor(room.configRoomId());
        return ref.resolve(style);
    }

    private static void renderRoom(
            RoomStructureProfile profile,
            MaterialPalette palette,
            Orientation orientation,
            RoomPlan room,
            int storeyNumber,
            int floorY,
            int ceilingY,
            int houseFloorY,
            BuildingConfig.SlabMode slabMode,
            int ownPriority,
            int order,
            Map<Key, Candidate> winners,
            Map<Long, String> clearOwners,
            boolean sharedCeiling,
            RectInt cube,
            CellSet openWalls) {
        int width = cube.width();
        int height = cube.height();
        CellSet cells = room.cells();
        // A room carved by a later commit keeps the bounding rectangle as its
        // cube, but its walls moved inward to the carve line. Boundary cells and
        // wall-band cells from that shape need shape-aware trim/beam tokens;
        // rectangular rooms keep the plain bbox 9-slice.
        boolean carved = cells.size() != cells.bounds().orElseThrow().area();
        CellSet cornerPosts = carved ? RoomPlan.cornerCellsOf(cells)
                : CellSet.builder().build();
        BlockSpec baseState = palette.require(profile.base());
        // Base hollow cube: floor and ceiling full, middle rows perimeter only.
        for (int z = cube.z0(); z < cube.z1(); z++) {
            for (int x = cube.x0(); x < cube.x1(); x++) {
                String owner = clearOwners.get(CellSet.columnKey(x, z));
                if (owner != null && !owner.equals(room.id())) {
                    continue;
                }
                boolean boundary = x == cube.x0() || x == cube.x1() - 1
                        || z == cube.z0() || z == cube.z1() - 1;
                for (int y = floorY; y <= ceilingY; y++) {
                    boolean solid;
                    if (y == floorY || y == ceilingY) {
                        solid = true;
                    } else {
                        solid = boundary;
                    }
                    if (openWalls.contains(x, z) && y > floorY && y < ceilingY) {
                        solid = false;
                    }
                    if (!solid) {
                        continue;
                    }
                    String baseOwner = baseOwner(y, floorY, ceilingY, storeyNumber, x, z, cube);
                    int priority = basePriority(y, floorY, ceilingY);
                    Candidate c = new Candidate(baseState, baseOwner, priority,
                            ownPriority, room.cells().contains(x, z) ? 1 : 0,
                            Role.BASE.ordinal(), order);
                    Key key = new Key(x, y, z);
                    if (c.betterThan(winners.get(key))) {
                        winners.put(key, c);
                    }
                }
            }
        }

        boolean hasSecond = profile.slices().stream()
                .anyMatch(slice -> slice.anchors().contains(
                        ComponentProfile.Anchor.STOREY_2));
        List<RoomStructureProfile.Slice> active = new ArrayList<>();
        for (RoomStructureProfile.Slice slice : profile.slices()) {
            boolean use = storeyNumber == 1
                    ? slice.anchors().contains(ComponentProfile.Anchor.STOREY_1)
                    : hasSecond ? slice.anchors().contains(ComponentProfile.Anchor.STOREY_2)
                    : slice.anchors().contains(ComponentProfile.Anchor.STOREY_1);
            if (use) {
                active.add(slice);
            }
        }
        int span = ceilingY - floorY;
        Map<Integer, List<RoomStructureProfile.Slice>> explicit = new HashMap<>();
        for (RoomStructureProfile.Slice slice : active) {
            int y = slice.from() == ComponentProfile.OffsetFrom.TOP
                    ? ceilingY - slice.offset() : floorY + slice.offset();
            if (y >= floorY && y <= ceilingY) {
                explicit.computeIfAbsent(y, ignored -> new ArrayList<>()).add(slice);
            }
        }
        List<Key> rowClaimed = new ArrayList<>();
        for (Map.Entry<Integer, List<RoomStructureProfile.Slice>> row
                : ComponentProfileRenderer.carryForward(explicit, floorY, ceilingY).entrySet()) {
            int y = row.getKey();
            rowClaimed.clear();
            for (RoomStructureProfile.Slice slice : row.getValue()) {
                renderSlice(profile, palette, orientation, room, cube, width, height,
                         y, floorY, ceilingY, storeyNumber, slabMode,
                         ownPriority, order, slice, winners, rowClaimed,
                         clearOwners, sharedCeiling, cells, cornerPosts, carved,
                         null, openWalls, null, null);
            }
        }
    }

    private static String baseOwner(
            int y, int floorY, int ceilingY, int storeyNumber,
            int x, int z, RectInt cube) {
        if (y == floorY) {
            return storeyNumber == 2 ? "floor.upper" : "floor.ground";
        }
        if (y == ceilingY) {
            return "ceiling.fill";
        }
        return "wall";
    }

    private static int basePriority(int y, int floorY, int ceilingY) {
        if (y == ceilingY) {
            return HouseBlockPlanner.ROOF_PRIORITY - 2;
        }
        return 1;
    }

    private static void renderSlice(
            RoomStructureProfile profile,
            MaterialPalette palette,
            Orientation orientation,
            RoomPlan room,
            RectInt cube,
            int width,
            int height,
            int y,
            int floorY,
            int ceilingY,
            int storeyNumber,
            BuildingConfig.SlabMode slabMode,
            int ownPriority,
            int order,
            RoomStructureProfile.Slice slice,
            Map<Key, Candidate> winners,
            List<Key> rowClaimed,
            Map<Long, String> clearOwners,
            boolean sharedCeiling,
            CellSet cells,
             CellSet cornerPosts,
             boolean carved,
             CellSet allowedMask,
             CellSet openWalls,
             String forcedOwner,
             Integer forcedPriority) {
        int cornerW = Math.max(1, Math.min(slice.corner().width(), width / 2));
        int cornerH = Math.max(1, Math.min(slice.corner().height(), height / 2));
        int mw = width - 2 * cornerW;
        int mh = height - 2 * cornerH;
        for (int z = cube.z0(); z < cube.z1(); z++) {
            for (int x = cube.x0(); x < cube.x1(); x++) {
                Key key = new Key(x, y, z);
                if (rowClaimed.contains(key)) {
                    continue;
                }
                if (allowedMask != null && !allowedMask.contains(x, z)) {
                    continue;
                }
                if (openWalls.contains(x, z) && y > floorY && y < ceilingY) {
                    continue;
                }
                String owner = clearOwners.get(CellSet.columnKey(x, z));
                if (owner != null && !owner.equals(room.id())) {
                    rowClaimed.add(key);
                    continue;
                }
                int dxW = x - cube.x0();
                int dxE = cube.x1() - 1 - x;
                int dzN = z - cube.z0();
                int dzS = cube.z1() - 1 - z;
                boolean west = dxW < cornerW;
                boolean east = dxE < cornerW;
                boolean north = dzN < cornerH;
                boolean south = dzS < cornerH;
                Role role;
                char token;
                Transform transform;
                if ((west || east) && (north || south)) {
                    role = Role.CORNER;
                    int row = north ? dzN : dzS;
                    int col = west ? dxW : dxE;
                    token = tileChar(slice.corner(), row, col);
                    int sx = west ? 1 : -1;
                    int sz = north ? 1 : -1;
                    transform = (dx, dz) -> new int[] {dx * sx, dz * sz};
                } else if (north || south) {
                    role = Role.EDGE;
                    int depth = north ? dzN : dzS;
                    int len = dxW - cornerW;
                    int row = scaleIndex(depth, cornerH, slice.edge().height());
                    int col = scaleIndex(len, mw, slice.edge().width());
                    token = tileChar(slice.edge(), row, col);
                    transform = north
                            ? (dx, dz) -> new int[] {dx, dz}
                            : (dx, dz) -> new int[] {dx, -dz};
                } else if (west || east) {
                    role = Role.EDGE;
                    int depth = west ? dxW : dxE;
                    int len = dzN - cornerH;
                    int col = scaleIndex(len, mh, slice.edge().width());
                    int row = scaleIndex(depth, cornerW, slice.edge().height());
                    token = tileChar(slice.edge(), row, col);
                    transform = west
                            ? (dx, dz) -> new int[] {dz, dx}
                            : (dx, dz) -> new int[] {-dz, dx};
                } else {
                    role = Role.CENTER;
                    int tx = dxW - cornerW;
                    int tz = dzN - cornerH;
                    int row;
                    int col;
                    if (profile.centerWorldTiled() && storeyNumber == 1
                            && y == floorY) {
                        row = Math.floorMod(z, slice.center().height());
                        col = Math.floorMod(x, slice.center().width());
                    } else {
                        row = scaleIndex(tz, mh, slice.center().height());
                        col = scaleIndex(tx, mw, slice.center().width());
                    }
                    token = tileChar(slice.center(), row, col);
                    transform = (dx, dz) -> new int[] {dx, dz};
                }
                if (carved) {
                    Look look = carvedLook(slice, cells, cornerPosts, cube,
                            x, z, cornerW, cornerH, mw, mh, dxW, dzN);
                    if (look != null) {
                        role = look.role();
                        token = look.token();
                        transform = look.transform();
                    }
                }
                renderCell(profile, palette, orientation, room, y, floorY,
                        ceilingY, storeyNumber, slabMode, ownPriority, order,
                        key, role, token, transform, winners, rowClaimed,
                        sharedCeiling, forcedOwner, forcedPriority);
            }
        }
    }

    private interface Transform {
        int[] apply(int dx, int dz);
    }

    /** Clear cells on the other side of a declared open edge, where no wall may be written. */
    private static CellSet openWallCells(List<RoomPlan> rooms) {
        Map<String, RoomPlan> byId = new HashMap<>();
        for (RoomPlan room : rooms) {
            byId.put(room.id(), room);
        }
        CellSet open = CellSet.of();
        for (RoomPlan room : rooms) {
            for (String openId : room.openRoomIds()) {
                RoomPlan other = byId.get(openId);
                if (other != null) {
                    open = open.union(room.cells().ring4().intersection(other.cells()));
                }
            }
        }
        return open;
    }

    private record Look(Role role, char token, Transform transform) {
    }

    /**
     * Re-derives one column's tile from the room's current clear cells for a
     * carved (L/T) room. A later room's wall band cuts into the older room's
     * cells; the older room's cube stays its bounding rectangle, so bbox
     * anchored beams and trim would stop following the walls the carve left
     * behind. Boundary cells take the edge/corner inner trim and wall-band cells
     * interior to the cube take the outer beam; columns on the cube boundary and
     * the four rectangle corners keep the plain bbox 9-slice, so rectangular
     * rooms and corner posts are unchanged.
     */
    private static Look carvedLook(
            RoomStructureProfile.Slice slice,
            CellSet cells,
            CellSet cornerPosts,
            RectInt cube,
            int x,
            int z,
            int cornerW,
            int cornerH,
            int mw,
            int mh,
            int dxW,
            int dzN) {
        if (cells.contains(x, z)) {
            boolean wallN = !cells.contains(x, z - 1);
            boolean wallS = !cells.contains(x, z + 1);
            boolean wallW = !cells.contains(x - 1, z);
            boolean wallE = !cells.contains(x + 1, z);
            int walls = (wallN ? 1 : 0) + (wallS ? 1 : 0)
                    + (wallW ? 1 : 0) + (wallE ? 1 : 0);
            if (walls == 0) {
                return null;
            }
            boolean vertical = wallN || wallS;
            boolean horizontal = wallW || wallE;
            if (vertical && horizontal && cornerW >= 2 && cornerH >= 2) {
                // Convex corner of the carved shape: the cell sits one step
                // inside both walls and takes the corner tile's inner cell.
                char token = tileChar(slice.corner(), 1, 1);
                int sx = wallW ? 1 : -1;
                int sz = wallN ? 1 : -1;
                return new Look(Role.CORNER, token,
                        (dx, dz) -> new int[] {dx * sx, dz * sz});
            }
            // One wall (or a corner tile too small for an inner cell): take the
            // edge tile's innermost row/column for the wall side.
            if (vertical && cornerH >= 2) {
                int row = scaleIndex(Math.min(1, cornerH - 1), cornerH,
                        slice.edge().height());
                int col = alongCol(dxW - cornerW, mw, slice.edge().width());
                boolean north = wallN;
                return new Look(Role.EDGE,
                        tileChar(slice.edge(), row, col),
                        north
                                ? (dx, dz) -> new int[] {dx, dz}
                                : (dx, dz) -> new int[] {dx, -dz});
            }
            if (horizontal && cornerW >= 2) {
                int row = scaleIndex(Math.min(1, cornerW - 1), cornerW,
                        slice.edge().height());
                int col = alongCol(dzN - cornerH, mh, slice.edge().width());
                boolean west = wallW;
                return new Look(Role.EDGE,
                        tileChar(slice.edge(), row, col),
                        west
                                ? (dx, dz) -> new int[] {dz, dx}
                                : (dx, dz) -> new int[] {-dz, dx});
            }
            return null;
        }
        boolean onBoundary = x == cube.x0() || x == cube.x1() - 1
                || z == cube.z0() || z == cube.z1() - 1;
        if (onBoundary || cornerPosts.contains(x, z)) {
            return null;
        }
        // Wall band interior to the cube: pick the wall side from the clear
        // cell it touches and use the edge tile's outer beam.
        boolean northWall = cells.contains(x, z + 1);
        boolean southWall = cells.contains(x, z - 1);
        boolean westWall = cells.contains(x + 1, z);
        boolean eastWall = cells.contains(x - 1, z);
        if (northWall || southWall) {
            int row = scaleIndex(0, cornerH, slice.edge().height());
            int col = alongCol(dxW - cornerW, mw, slice.edge().width());
            return new Look(Role.EDGE,
                    tileChar(slice.edge(), row, col),
                    northWall
                            ? (dx, dz) -> new int[] {dx, dz}
                            : (dx, dz) -> new int[] {dx, -dz});
        }
        if (westWall || eastWall) {
            int row = scaleIndex(0, cornerW, slice.edge().height());
            int col = alongCol(dzN - cornerH, mh, slice.edge().width());
            return new Look(Role.EDGE,
                    tileChar(slice.edge(), row, col),
                    westWall
                            ? (dx, dz) -> new int[] {dz, dx}
                            : (dx, dz) -> new int[] {-dz, dx});
        }
        return null;
    }

    private static int alongCol(int delta, int targetSize, int sourceSize) {
        if (targetSize <= 0) {
            return 0;
        }
        return scaleIndex(Math.max(0, Math.min(targetSize - 1, delta)),
                targetSize, sourceSize);
    }

    private static char tileChar(RoomStructureProfile.Tile tile, int row, int col) {
        int r = Math.max(0, Math.min(tile.height() - 1, row));
        int c = Math.max(0, Math.min(tile.width() - 1, col));
        return tile.grid().get(r).charAt(c);
    }

    static int scaleIndex(int target, int targetSize, int sourceSize) {
        if (sourceSize <= 1) {
            return 0;
        }
        if (targetSize == sourceSize) {
            return target;
        }
        if (targetSize > sourceSize) {
            // A symmetric 9-slice tile's last cell mirrors its first cell, so the
            // repeating unit is sourceSize - 1. Tile the left half, mirror it
            // around the centre, and only duplicate the centre cell once when
            // the target dimension is even.
            int period = sourceSize % 2 == 0 ? sourceSize : sourceSize - 1;
            int mirrored = Math.min(target, targetSize - 1 - target);
            return mirrored % period;
        }
        int half = sourceSize / 2;
        int outer = (targetSize - 1) / 2;
        if (target < outer) {
            return target;
        }
        if (target >= targetSize - outer) {
            return sourceSize - (targetSize - target);
        }
        return half;
    }

    private static void renderCell(
            RoomStructureProfile profile,
            MaterialPalette palette,
            Orientation orientation,
            RoomPlan room,
            int y,
            int floorY,
            int ceilingY,
            int storeyNumber,
            BuildingConfig.SlabMode slabMode,
            int ownPriority,
            int order,
            Key key,
            Role role,
            char token,
            Transform transform,
            Map<Key, Candidate> winners,
            List<Key> rowClaimed,
            boolean sharedCeiling,
            String forcedOwner,
            Integer forcedPriority) {
        ComponentProfile.TokenAction action = profile.actionAt(token);
        if (action.kind() == ComponentProfile.TokenKind.NONE) {
            rowClaimed.add(key);
            return;
        }
        BlockSpec state = blockState(action, palette, orientation, transform);
        if (state == null) {
            rowClaimed.add(key);
            return;
        }
        rowClaimed.add(key);
        String owner = forcedOwner != null ? forcedOwner
                : ownerFor(role, action, y, floorY, ceilingY, storeyNumber, slabMode);
        int priority = forcedPriority != null ? forcedPriority
                : priorityFor(role, action, y, floorY, ceilingY, storeyNumber, slabMode);
        Candidate c = new Candidate(state, owner, priority, ownPriority,
                room.cells().contains(key.x(), key.z()) ? 1 : 0,
                role.ordinal(), order);
        if (c.betterThan(winners.get(key))) {
            winners.put(key, c);
        }
    }

    private static BlockSpec blockState(
            ComponentProfile.TokenAction action,
            MaterialPalette palette,
            Orientation orientation,
            Transform transform) {
        return switch (action.kind()) {
            case NONE -> null;
            case AIR -> BlockSpec.AIR;
            case MATERIAL -> materialState(action, palette, orientation, transform);
            case STAIR -> {
                // Room structures keep the frame-direction convention; the unified
                // token facing maps back to the legacy frame names.
                Direction facing = switch (action.facing() == null
                        ? com.buildgen.config.TokenFacing.TOWARD_WALL : action.facing()) {
                    case TOWARD_WALL -> Direction.NORTH;
                    case INTO_ROOM -> Direction.SOUTH;
                    case ALONG_TANGENT -> Direction.EAST;
                    case AGAINST_TANGENT -> Direction.WEST;
                };
                int[] t = transform.apply(facing.getStepX(), facing.getStepZ());
                Direction local = direction(t[0], t[1]);
                // The semantic facing is the slope/front direction: a bottom
                // stair rises opposite to it, an inverted top stair descends in
                // the same direction as its block facing.
                Direction world = orientation.toWorldDirection(
                        action.top() ? local : local.getOpposite());
                var props = new LinkedHashMap<String, String>();
                props.put("facing", world.getSerializedName());
                props.put("half", action.top() ? "top" : "bottom");
                props.put("shape", action.shape() != null
                        ? TokenStateResolver.normalizeShape(action.shape())
                        : action.connection() != null
                                ? TokenStateResolver.stairShape(action.connection())
                                : TokenStateResolver.normalizeShape(
                                        action.properties().getOrDefault("shape", "straight")));
                if (action.properties().containsKey("waterlogged")) {
                    props.put("waterlogged", action.properties().get("waterlogged"));
                }
                yield BlockSpec.with(palette.require(action.slot()).id(), props);
            }
            case SLAB -> {
                var props = new LinkedHashMap<String, String>();
                props.put("type", action.top() ? "top" : "bottom");
                if (action.properties().containsKey("waterlogged")) {
                    props.put("waterlogged", action.properties().get("waterlogged"));
                }
                yield BlockSpec.with(palette.require(action.slot()).id(), props);
            }
            case DOOR -> {
                var props = new LinkedHashMap<String, String>();
                props.put("half", action.halfLower() != null
                        ? action.halfLower()
                        : action.properties().getOrDefault("half", "lower"));
                props.put("hinge", action.properties().getOrDefault("hinge", "left"));
                yield BlockSpec.with(palette.require(action.slot()).id(), props);
            }
            case RANDOM -> throw new com.buildgen.config.ConfigException(
                    "RANDOM tokens are only supported by cabinet templates");
        };
    }

    private static Direction direction(int dx, int dz) {
        if (dx > 0) {
            return Direction.EAST;
        }
        if (dx < 0) {
            return Direction.WEST;
        }
        return dz > 0 ? Direction.SOUTH : Direction.NORTH;
    }

    /**
     * Applies authored MATERIAL properties in the tile frame, then rotates/mirrors
     * them through the edge/corner transform and the house orientation. A log's
     * axis or a block's facing therefore follows the side it sits on.
     */
    private static BlockSpec materialState(
            ComponentProfile.TokenAction action, MaterialPalette palette,
            Orientation orientation, Transform transform) {
        BlockSpec base = palette.require(action.slot());
        if (action.properties().isEmpty()) {
            return base;
        }
        Map<String, String> properties = new LinkedHashMap<>(base.properties());
        for (Map.Entry<String, String> entry : action.properties().entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (key.equals("axis") && (value.equalsIgnoreCase("x")
                    || value.equalsIgnoreCase("z"))) {
                Direction local = value.equalsIgnoreCase("x")
                        ? Direction.EAST : Direction.NORTH;
                int[] turned = transform.apply(local.getStepX(), local.getStepZ());
                Direction world = orientation.toWorldDirection(
                        direction(turned[0], turned[1]));
                properties.put("axis", world.getAxis().getName());
            } else if (key.equals("facing") && isHorizontalName(value)) {
                Direction local = Direction.valueOf(
                        value.toUpperCase(java.util.Locale.ROOT));
                int[] turned = transform.apply(local.getStepX(), local.getStepZ());
                Direction world = orientation.toWorldDirection(
                        direction(turned[0], turned[1]));
                properties.put("facing", world.getSerializedName());
            } else {
                properties.put(key, value);
            }
        }
        if (properties.equals(base.properties())) {
            return base;
        }
        return BlockSpec.with(base.id(), properties);
    }

    private static boolean isHorizontalName(String value) {
        String upper = value.toUpperCase(java.util.Locale.ROOT);
        return upper.equals("NORTH") || upper.equals("SOUTH")
                || upper.equals("EAST") || upper.equals("WEST");
    }

    private static String ownerFor(
            Role role, ComponentProfile.TokenAction action,
            int y, int floorY, int ceilingY, int storeyNumber,
            BuildingConfig.SlabMode slabMode) {
        if (y == ceilingY) {
            if (role == Role.CORNER
                    && action.kind() == ComponentProfile.TokenKind.MATERIAL
                    && action.slot() == MaterialSlot.CORNER_POST) {
                // Ceiling-skin corner log: distinct from the structural
                // corner.post columns raised by HouseBlockPlanner, so keeping
                // the 1F ceiling skin never masquerades as a wall/footprint post.
                return "ceiling.post";
            }
            if (action.kind() == ComponentProfile.TokenKind.STAIR) {
                return "ceiling.trim";
            }
            if (action.kind() == ComponentProfile.TokenKind.SLAB) {
                return "ceiling.fill";
            }
            return action.kind() == ComponentProfile.TokenKind.MATERIAL
                    && action.slot() == MaterialSlot.CORNER_POST
                    ? "ceiling.beam" : "ceiling.fill";
        }
        if (y == floorY) {
            if (role == Role.CORNER
                    && action.kind() == ComponentProfile.TokenKind.MATERIAL
                    && action.slot() == MaterialSlot.CORNER_POST) {
                return storeyNumber == 2 ? "corner.post.upper" : "corner.post";
            }
            if (role == Role.CENTER) {
                return storeyNumber == 2 ? "floor.upper" : "floor.ground";
            }
            return "wall";
        }
        if (action.kind() == ComponentProfile.TokenKind.MATERIAL
                && action.slot() == MaterialSlot.CORNER_POST) {
            return storeyNumber == 2 ? "corner.post.upper" : "corner.post";
        }
        return "wall";
    }

    private static int priorityFor(
            Role role, ComponentProfile.TokenAction action,
            int y, int floorY, int ceilingY, int storeyNumber,
            BuildingConfig.SlabMode slabMode) {
        if (y == ceilingY) {
            return HouseBlockPlanner.ROOF_PRIORITY - 1;
        }
        if (y == floorY) {
            int normal;
            if (role == Role.CENTER) {
                normal = HouseBlockPlanner.FLOOR_PRIORITY;
            } else if (role == Role.CORNER) {
                normal = HouseBlockPlanner.CORNER_POST_PRIORITY;
            } else {
                normal = HouseBlockPlanner.WALL_PRIORITY;
            }
            if (slabMode == BuildingConfig.SlabMode.FLOOR && storeyNumber == 2) {
                // Keep the shared row below the 1F ceiling priority; the
                // ceiling must win even when FLOOR mode is requested.
                return Math.max(normal, HouseBlockPlanner.ROOF_PRIORITY - 2);
            }
            return normal;
        }
        if (action.kind() == ComponentProfile.TokenKind.MATERIAL
                && action.slot() == MaterialSlot.CORNER_POST) {
            return HouseBlockPlanner.CORNER_POST_PRIORITY;
        }
        return HouseBlockPlanner.WALL_PRIORITY;
    }
}
