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
    private enum Role { CENTER, EDGE, CORNER }

    private record Key(int x, int y, int z) {
    }

    private record Candidate(BlockSpec state, String owner, int priority) {}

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
                floorY, ceilingY, houseFloorY, slabMode, sharedCeiling, Map.of(), Map.of(), 0L);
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
        return renderFloor(config, style, palette, orientation, floor, storeyNumber,
                floorY, ceilingY, houseFloorY, slabMode, sharedCeiling, 0L);
    }

    static List<BlockIntent> renderFloor(BuildingConfig config, StylePack style,
            MaterialPalette palette, Orientation orientation, FloorPlan floor, int storeyNumber,
            int floorY, int ceilingY, int houseFloorY, BuildingConfig.SlabMode slabMode,
            boolean sharedCeiling, long seed) {
        Map<String, AnnexPlan> annexById = new HashMap<>();
        List<RoomPlan> all = new ArrayList<>(floor.rooms());
        for (AnnexPlan annex : floor.annexPlans()) {
            annexById.put(annex.room().id(), annex);
            all.add(annex.room());
        }
        return renderFloorInternal(config, style, palette, orientation, all, storeyNumber,
                floorY, ceilingY, houseFloorY, slabMode, sharedCeiling,
                Map.of(), annexById, seed);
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
        return renderFloor(config, style, palette, orientation, rooms, storeyNumber,
                floorY, ceilingY, houseFloorY, slabMode, sharedCeiling, cubeOverrides, 0L);
    }

    static List<BlockIntent> renderFloor(BuildingConfig config, StylePack style,
            MaterialPalette palette, Orientation orientation, List<RoomPlan> rooms, int storeyNumber,
            int floorY, int ceilingY, int houseFloorY, BuildingConfig.SlabMode slabMode,
            boolean sharedCeiling, Map<String, RectInt> cubeOverrides, long seed) {
        return renderFloorInternal(config, style, palette, orientation, rooms, storeyNumber,
                floorY, ceilingY, houseFloorY, slabMode, sharedCeiling,
                cubeOverrides, Map.of(), seed);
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
            Map<String, AnnexPlan> annexById, long seed) {
        // Net cells belong to their surviving room. For shared structural cells the
        // later room writes last, regardless of whether its profile was inherited.
        Map<Key, Candidate> winners = new LinkedHashMap<>();
        Map<Long, String> clearOwners = new HashMap<>();
        for (RoomPlan room : rooms) {
            if (room.spec().type().isAnnex()) {
                continue;
            }
            for (CellSet.Cell cell : room.cells()) {
                clearOwners.put(CellSet.columnKey(cell.x(), cell.z()), room.id());
            }
        }
        CellSet openWalls = openWallCells(rooms);
        for (RoomPlan room : rooms) {
            RoomStructureProfile profile = profile(config, style, room);
            if (room.spec().type().isAnnex()) {
                AnnexPlan annex = annexById.get(room.id());
                if (annex == null) {
                    throw new IllegalArgumentException("annex room is not in FloorPlan.annexes(): "
                            + room.id());
                }
                renderAnnexRoom(profile, palette, orientation, room, annex,
                        floorY, ceilingY, winners);
                continue;
            }
            int effectiveCeiling = ceilingY;
            if (sharedCeiling && slabMode == BuildingConfig.SlabMode.DOUBLE && storeyNumber == 1) {
                // Double slab: 1F ceiling sits below the shared upper floor row.
                effectiveCeiling = ceilingY - 1;
            }
            renderRoom(profile, palette, orientation, room, storeyNumber,
                    floorY, effectiveCeiling, slabMode, winners, clearOwners,
                    cubeOverrides.getOrDefault(room.id(), room.projectionCube()), openWalls, seed);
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
            Map<Key, Candidate> winners) {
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
        for (RoomStructureProfile.Slice slice : profile.slices()) {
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
            // The annex mask owns its region. Later slices can replace its floor at post bases.
            List<Key> rowClaimed = new ArrayList<>();
            renderSlice(profile, palette, orientation, room, cube,
                    cube.width(), cube.height(), y, floorY, ceilingY, 1,
                    BuildingConfig.SlabMode.CEILING, slice,
                    winners, rowClaimed, Map.of(), room.cells(), CellSet.of(),
                    false, mask, CellSet.of(),
                    roofLayer ? roofOwner : structureOwner,
                    roofLayer ? roofPriority : structurePriority, 0L);
        }
    }

    static RoomStructureProfile profile(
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
            BuildingConfig.SlabMode slabMode,
            Map<Key, Candidate> winners,
            Map<Long, String> clearOwners,
            RectInt cube,
            CellSet openWalls, long seed) {
        int width = cube.width();
        int height = cube.height();
        CellSet cells = room.cells();
        boolean carved = cells.size() != cells.bounds().orElseThrow().area();
        CellSet cornerPosts = room.cornerPostCells();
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
                    winners.put(new Key(x, y, z), new Candidate(baseState, baseOwner, priority));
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
                        y, floorY, ceilingY, storeyNumber, slabMode, slice, winners, rowClaimed,
                        clearOwners, cells, cornerPosts, carved, null, openWalls, null, null, seed);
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
            return HouseBlockPlanner.ROOF_PRIORITY - 1;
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
            RoomStructureProfile.Slice slice,
            Map<Key, Candidate> winners,
            List<Key> rowClaimed,
            Map<Long, String> clearOwners,
            CellSet cells,
            CellSet cornerPosts,
            boolean carved,
            CellSet allowedMask,
            CellSet openWalls,
            String forcedOwner,
            Integer forcedPriority, long seed) {
        int cornerW = Math.max(1, Math.min(slice.corner().width(), width / 2));
        int cornerH = Math.max(1, Math.min(slice.corner().height(), height / 2));
        int mw = width - 2 * cornerW;
        int mh = height - 2 * cornerH;
        boolean surface = y == floorY || y == ceilingY;
        boolean followWalls = allowedMask == null && surface && (carved || !room.openRoomIds().isEmpty());
        // A copied stair can omit shaft/landing cells inside its ground-storey frame.
        // Those holes are not new walls. The explicit projection still defines its border.
        boolean copiedFrame = followWalls && !cube.equals(room.projectionCube());
        var insets = carved && surface && !copiedFrame && slice.innerCorner() != null
                ? innerCorners(room, slice.innerCorner(), clearOwners) : Map.<Long, Look>of();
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
                // Only perpendicular depth follows the new walls. Keep the along-wall
                // pattern anchored in the original cube so adjacent rows stay in phase.
                int left = dxW, right = dxE, top = dzN, bottom = dzS;
                if (followWalls && cells.contains(x, z)) {
                    left = wallDepth(room, clearOwners, x, z, -1, 0, cornerW, copiedFrame ? dxW : 0);
                    right = wallDepth(room, clearOwners, x, z, 1, 0, cornerW, copiedFrame ? dxE : 0);
                    top = wallDepth(room, clearOwners, x, z, 0, -1, cornerH, copiedFrame ? dzN : 0);
                    bottom = wallDepth(room, clearOwners, x, z, 0, 1, cornerH, copiedFrame ? dzS : 0);
                } else if (carved && !surface && cells.contains(x, z)) {
                    // Vertical slices only follow the immediately adjacent wall, not the slab border.
                    if (cornerW > 1 && !cells.contains(x - 1, z)) left = 1;
                    if (cornerW > 1 && !cells.contains(x + 1, z)) right = 1;
                    if (cornerH > 1 && !cells.contains(x, z - 1)) top = 1;
                    if (cornerH > 1 && !cells.contains(x, z + 1)) bottom = 1;
                }
                boolean west = left < cornerW && left <= right;
                boolean east = right < cornerW && right < left;
                boolean north = top < cornerH && top <= bottom;
                boolean south = bottom < cornerH && bottom < top;
                Role role;
                char token;
                Transform transform;
                if ((west || east) && (north || south)) {
                    role = Role.CORNER;
                    int row = north ? top : bottom;
                    int col = west ? left : right;
                    token = tileChar(slice.corner(), row, col);
                    int sx = west ? 1 : -1;
                    int sz = north ? 1 : -1;
                    transform = (dx, dz) -> new int[] {dx * sx, dz * sz};
                } else if (north || south) {
                    role = Role.EDGE;
                    int depth = north ? top : bottom;
                    int len = dxW - cornerW;
                    int row = scaleIndex(depth, cornerH, slice.edge().height());
                    int col = alongCol(len, mw, slice.edge().width());
                    token = tileChar(slice.edge(), row, col);
                    transform = north
                            ? (dx, dz) -> new int[] {dx, dz}
                            : (dx, dz) -> new int[] {dx, -dz};
                } else if (west || east) {
                    role = Role.EDGE;
                    int depth = west ? left : right;
                    int len = dzN - cornerH;
                    int col = alongCol(len, mh, slice.edge().width());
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
                        row = alongCol(tz, mh, slice.center().height());
                        col = alongCol(tx, mw, slice.center().width());
                    }
                    token = tileChar(slice.center(), row, col);
                    transform = (dx, dz) -> new int[] {dx, dz};
                }
                if (carved && !cells.contains(x, z)) {
                    Look look = carvedWall(slice, cells, cornerPosts, cube,
                            x, z, cornerW, cornerH, mw, mh, dxW, dzN);
                    if (look != null) {
                        role = look.role();
                        token = look.token();
                        transform = look.transform();
                    }
                }
                if (!insets.isEmpty()) {
                    Look inset = insets.get(CellSet.columnKey(x, z));
                    if (inset != null) {
                        token = inset.token();
                        transform = inset.transform();
                    }
                }
                var texture = profile.textures().get(token);
                if (texture != null) {
                    // A floor slice can be carried into unspecified wall rows. Do not paint those.
                    if (!surface) continue;
                    token = texture.sample(seed, token, x, z);
                }
                renderCell(profile, palette, orientation, y, floorY, ceilingY, storeyNumber,
                        slabMode, key, role, token, transform, winners, rowClaimed, forcedOwner, forcedPriority);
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

    /** A re-entrant turn has three clear quadrants. The missing one anchors tile (0,0). */
    private static Map<Long, Look> innerCorners(RoomPlan room, RoomStructureProfile.Tile tile,
            Map<Long, String> owners) {
        var result = new HashMap<Long, Look>();
        CellSet cells = room.cells();
        for (var edge : cells.boundaryEdges()) {
            int sx = -edge.side().dx();
            if (sx == 0) continue; // Visit each turn from its horizontal neighbour only.
            int x = edge.x() - sx, z = edge.z();
            String neighbor = owners.get(CellSet.columnKey(x, z));
            if (neighbor != null && room.openRoomIds().contains(neighbor)) continue;
            for (int sz : new int[]{1, -1}) {
                if (!cells.contains(x, z + sz) || !cells.contains(x + sx, z + sz)) continue;
                Transform facing = (dx, dz) -> new int[]{dx * sx, dz * sz};
                for (int row = 0; row < tile.height(); row++) {
                    int tz = z + row * sz;
                    if (row > 0 && !cells.contains(x, tz)) break;
                    for (int col = row == 0 ? 1 : 0; col < tile.width(); col++) {
                        int tx = x + col * sx;
                        if (!cells.contains(tx, tz)) break;
                        char token = tile.grid().get(row).charAt(col);
                        if (token != '.') result.putIfAbsent(CellSet.columnKey(tx, tz),
                                new Look(Role.CORNER, token, facing));
                    }
                }
            }
        }
        return result;
    }

    /** Positive depth starts at the first clear row. An opening ends the ray without a trim. */
    private static int wallDepth(RoomPlan room, Map<Long, String> owners,
            int x, int z, int dx, int dz, int span, int frameDepth) {
        for (int depth = 1; depth < span; depth++) {
            x += dx;
            z += dz;
            if (room.cells().contains(x, z)) continue;
            String neighbor = owners.get(CellSet.columnKey(x, z));
            if (neighbor != null && room.openRoomIds().contains(neighbor)) return span;
            return frameDepth > 0 ? frameDepth : depth;
        }
        return span;
    }

    private static Look carvedWall(RoomStructureProfile.Slice slice, CellSet cells,
            CellSet cornerPosts, RectInt cube, int x, int z, int cornerW, int cornerH,
            int mw, int mh, int dxW, int dzN) {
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
            int y,
            int floorY,
            int ceilingY,
            int storeyNumber,
            BuildingConfig.SlabMode slabMode,
            Key key,
            Role role,
            char token,
            Transform transform,
            Map<Key, Candidate> winners,
            List<Key> rowClaimed,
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
        winners.put(key, new Candidate(state, owner, priority));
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
                // Ceiling skin is not a vertical wall post, even at the same column.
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
