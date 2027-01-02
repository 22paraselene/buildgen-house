package com.buildgen.plan;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ComponentProfile;
import com.buildgen.config.RoomStructureProfile;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.plan.NineSlice.Band;
import com.buildgen.plan.NineSlice.Transform;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.StylePack;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import net.minecraft.core.Direction;

/**
 * Expands a room structure profile over each room's full projection cube using
 * Y slices and 9-slice corner/edge/center scaling.
 */
final class RoomStructureRenderer {
    private static boolean bayReplaces(List<BayPlan> bays, int x, int y, int z) {
        if (bays != null) for (BayPlan bay : bays) if (bay.replaces(x, y, z)) return true;
        return false;
    }
    private enum Role { CENTER, EDGE, CORNER }

    private record Key(int x, int y, int z) {
    }

    private record Candidate(BlockSpec state, String owner, int priority, boolean bottomSlab, boolean extendDown) {
        private Candidate(BlockSpec state, String owner, int priority) {
            this(state, owner, priority, false, false);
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
                 floorY, ceilingY, houseFloorY, slabMode, sharedCeiling, Map.of(), Map.of(), 0L, null, null, Map.of(), HallClearance.NONE, CellSet.of(), Map.of());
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
        return renderFloor(config, style, palette, orientation, floor, storeyNumber, floorY, ceilingY,
                houseFloorY, slabMode, sharedCeiling, seed, null);
    }

    static List<BlockIntent> renderFloor(BuildingConfig config, StylePack style,
            MaterialPalette palette, Orientation orientation, FloorPlan floor, int storeyNumber,
            int floorY, int ceilingY, int houseFloorY, BuildingConfig.SlabMode slabMode,
            boolean sharedCeiling, long seed, RoofPlan roof) {
        return renderFloor(config, style, palette, orientation, floor, storeyNumber, floorY, ceilingY,
                houseFloorY, slabMode, sharedCeiling, seed, roof, null);
    }

    static List<BlockIntent> renderFloor(BuildingConfig config, StylePack style,
            MaterialPalette palette, Orientation orientation, FloorPlan floor, int storeyNumber,
            int floorY, int ceilingY, int houseFloorY, BuildingConfig.SlabMode slabMode,
            boolean sharedCeiling, long seed, RoofPlan roof, List<BayPlan> bays) {
        return renderFloor(config, style, palette, orientation, floor, storeyNumber, floorY, ceilingY,
                houseFloorY, slabMode, sharedCeiling, seed, roof, bays, Map.of());
    }

    static List<BlockIntent> renderFloor(BuildingConfig config, StylePack style,
            MaterialPalette palette, Orientation orientation, FloorPlan floor, int storeyNumber,
            int floorY, int ceilingY, int houseFloorY, BuildingConfig.SlabMode slabMode,
            boolean sharedCeiling, long seed, RoofPlan roof, List<BayPlan> bays, Map<String, String> joins) {
        return renderFloor(config, style, palette, orientation, floor, storeyNumber, floorY, ceilingY, houseFloorY,
                slabMode, sharedCeiling, seed, roof, bays, joins, HallClearance.NONE, CellSet.of());
    }

    static List<BlockIntent> renderFloor(BuildingConfig config, StylePack style,
            MaterialPalette palette, Orientation orientation, FloorPlan floor, int storeyNumber,
            int floorY, int ceilingY, int houseFloorY, BuildingConfig.SlabMode slabMode, boolean sharedCeiling,
            long seed, RoofPlan roof, List<BayPlan> bays, Map<String, String> joins, HallClearance clearance, CellSet towerReserve) {
        Map<String, AnnexPlan> annexById = new HashMap<>();
        List<RoomPlan> all = new ArrayList<>(floor.rooms());
        for (AnnexPlan annex : floor.annexPlans()) {
            annexById.put(annex.room().id(), annex);
            all.add(annex.room());
        }
        return renderFloorInternal(config, style, palette, orientation, all, storeyNumber,
                 floorY, ceilingY, houseFloorY, slabMode, sharedCeiling,
                 Map.of(), annexById, seed, roof, bays, joins, clearance, towerReserve, Map.of());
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
        return renderFloor(config, style, palette, orientation, rooms, storeyNumber, floorY,
                ceilingY, houseFloorY, slabMode, sharedCeiling, cubeOverrides, seed, null);
    }

    static List<BlockIntent> renderFloor(BuildingConfig config, StylePack style,
            MaterialPalette palette, Orientation orientation, List<RoomPlan> rooms, int storeyNumber,
            int floorY, int ceilingY, int houseFloorY, BuildingConfig.SlabMode slabMode,
            boolean sharedCeiling, Map<String, RectInt> cubeOverrides, long seed, RoofPlan roof) {
        return renderFloor(config, style, palette, orientation, rooms, storeyNumber, floorY,
                ceilingY, houseFloorY, slabMode, sharedCeiling, cubeOverrides, seed, roof, Map.of());
    }

    static List<BlockIntent> renderFloor(BuildingConfig config, StylePack style,
            MaterialPalette palette, Orientation orientation, List<RoomPlan> rooms, int storeyNumber,
            int floorY, int ceilingY, int houseFloorY, BuildingConfig.SlabMode slabMode,
            boolean sharedCeiling, Map<String, RectInt> cubeOverrides, long seed, RoofPlan roof,
            Map<Long, BlockSpec> lowerSeamMasonry) {
        return renderFloorInternal(config, style, palette, orientation, rooms, storeyNumber,
                 floorY, ceilingY, houseFloorY, slabMode, sharedCeiling,
                 cubeOverrides, Map.of(), seed, roof, null, Map.of(), HallClearance.NONE, CellSet.of(), lowerSeamMasonry);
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
            Map<String, AnnexPlan> annexById, long seed, RoofPlan roof, List<BayPlan> bays, Map<String, String> joins,
            HallClearance clearance, CellSet towerReserve, Map<Long, BlockSpec> lowerSeamMasonry) {
        // Net cells belong to their surviving room. For shared structural cells the
        // later room writes last, regardless of whether its profile was inherited.
        Map<Key, Candidate> winners = new LinkedHashMap<>();
        Map<String, RoofPlan.Authored> roomRoofs = new HashMap<>();
        if (roof != null) {
            for (var piece : roof.authoredPieces()) for (RoomPlan room : piece.rooms()) roomRoofs.put(room.id(), piece);
        }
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
        Map<String, CellSet> structuralByRoom = new HashMap<>();
        for (RoomPlan room : rooms) {
            RectInt override = cubeOverrides.get(room.id());
            CellSet footprint = room.envelopeCells().union(effectiveCornerPosts(rooms, room));
            if (override != null) {
                footprint = footprint.union(CellSet.of(override));
            }
            structuralByRoom.put(room.id(), footprint);
        }
        // The whole exterior relief is resolved before any room writes blocks:
        // exposure is a property of the finished room set, not the write order.
        Map<String, Map<Key, Candidate>> exteriorPatches = new HashMap<>();
        Map<Long, Integer> roofTops = new HashMap<>();
        if (roof != null && !roof.authoredPieces().isEmpty()) roof.cells().forEach((column, cell) ->
                roofTops.put(CellSet.columnKey(column.x(), column.z()), cell.y()));
        for (RoomPlan room : rooms) {
            if (room.spec().type().isAnnex()) {
                continue;
            }
            RoomStructureProfile profile = profile(config, style, room);
            var piece = roomRoofs.get(room.id());
            int effectiveCeiling = piece == null ? ceilingY : piece.baseY();
            if (sharedCeiling && slabMode == BuildingConfig.SlabMode.DOUBLE && storeyNumber == 1) {
                effectiveCeiling = ceilingY - 1;
            }
            CellSet otherStructure = towerReserve;
            Map<Long, Integer> covered = new HashMap<>(roofTops);
            for (Map.Entry<String, CellSet> other : structuralByRoom.entrySet()) {
                if (!other.getKey().equals(room.id())) {
                    var neighbor = roomRoofs.get(other.getKey());
                    if (piece == null || neighbor == null || neighbor == piece) {
                        otherStructure = otherStructure.union(other.getValue());
                    } else {
                        for (CellSet.Cell col : other.getValue()) {
                            var rows = neighbor.columns().get(new RoofPlan.Column(col.x(), col.z()));
                            int max = rows == null ? Integer.MAX_VALUE : rows.stream().mapToInt(RoofPlan.AuthoredCell::y).max().orElseThrow();
                            covered.merge(CellSet.columnKey(col.x(), col.z()), max, Math::max);
                        }
                    }
                }
            }
            BayPlan axis = bays == null ? null : bays.stream().filter(plan -> !plan.compositionArcade()
                    && plan.host().equals(room.id())).findFirst().orElse(null);
            var exterior = planExterior(profile, palette, orientation,
                    room, cubeOverrides.getOrDefault(room.id(), room.projectionCube()),
                    storeyNumber, floorY, effectiveCeiling, slabMode,
                    new Exposure(otherStructure, covered, axis));
            // The previous wall can hide trim on the shared row, but must not
            // change the pattern of the remaining exposed run or hide base walls.
            if (!lowerSeamMasonry.isEmpty()) exterior.entrySet().removeIf(entry -> {
                Key key = entry.getKey();
                BlockSpec trim = entry.getValue().state();
                BlockSpec lower = key.y() == floorY && entry.getValue().bottomSlab()
                        ? lowerSeamMasonry.get(CellSet.columnKey(key.x(), key.z())) : null;
                return lower != null && !lower.equals(trim);
            });
            exteriorPatches.put(room.id(), exterior);
        }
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
            var piece = roomRoofs.get(room.id());
            int effectiveCeiling = piece == null ? ceilingY : piece.baseY();
            if (sharedCeiling && slabMode == BuildingConfig.SlabMode.DOUBLE && storeyNumber == 1) {
                // Double slab: 1F ceiling sits below the shared upper floor row.
                effectiveCeiling = ceilingY - 1;
            }
            renderRoom(profile, palette, orientation, room, effectiveCornerPosts(rooms, room), storeyNumber,
                    floorY, effectiveCeiling, slabMode, winners, clearOwners,
                    cubeOverrides.getOrDefault(room.id(), room.projectionCube()), openWalls, seed,
                    piece != null || !sharedCeiling && config.roof().rooms().containsKey(room.configRoomId()),
                    RoofCatalog.NONE.equals(config.roofKind()), bays);
            winners.putAll(exteriorPatches.getOrDefault(room.id(), Map.of()));
        }
        if (roof != null) {
            for (RoomPlan room : rooms) {
                var piece = roomRoofs.get(room.id());
                if (piece != null && piece.baseY() < ceilingY) extendWallsUnderRoof(room, piece, winners, openWalls, bays, floorY);
            }
        }
        applyInnerWalls(config, style, palette, orientation, rooms, storeyNumber, floorY, ceilingY,
                roomRoofs, winners, bays, joins);
        // At a stepped junction the lower roof can meet the upper window from outside.
        // Resolve the exposed wall only after both rooms have selected their shared face.
        if (roomRoofs.size() > 1 && !clearance.tops().isEmpty()) {
            String pane = palette.require(MaterialSlot.GLASS_PANE).id();
            for (var room : rooms) {
                var high = roomRoofs.get(room.id());
                if (high == null) continue;
                var masonry = palette.require(profile(config, style, room).base());
                for (var edge : room.cells().boundaryEdges()) {
                    int x = edge.x() + edge.side().dx(), z = edge.z() + edge.side().dz();
                    int ox = x + edge.side().dx(), oz = z + edge.side().dz();
                    int top = roofTops.getOrDefault(CellSet.columnKey(ox, oz), floorY);
                    if (top <= floorY || top >= high.baseY() || high.frame().contains(ox, oz)) continue;
                    for (int y = floorY + 1; y <= top; y++) {
                        var key = new Key(x, y, z);
                        var current = winners.get(key);
                        if (current != null && current.owner().equals("wall") && current.state().id().equals(pane)) {
                            winners.put(key, new Candidate(masonry, current.owner(), current.priority()));
                        }
                    }
                }
            }
        }
        connectFences(winners, palette, orientation);
        List<BlockIntent> out = new ArrayList<>(winners.size());
        for (Map.Entry<Key, Candidate> entry : winners.entrySet()) {
            Key key = entry.getKey();
            if (clearance.contains(key.x(), key.y(), key.z())) continue;
            Candidate candidate = entry.getValue();
            out.add(new BlockIntent(
                    new LocalPos(key.x(), key.y() - houseFloorY,
                            key.z() + HouseBlockPlanner.FORWARD_OFFSET),
                     candidate.state(), candidate.owner(), candidate.priority(), false, "", candidate.extendDown()));
        }
        return out;
    }

    private record WallFace(RoomPlan room, Side side, int x, int z, int adjacentX, int adjacentZ) {}

    private static void applyInnerWalls(BuildingConfig config, StylePack style, MaterialPalette palette,
            Orientation orientation, List<RoomPlan> rooms, int storey, int floorY, int ceilingY,
            Map<String, RoofPlan.Authored> roofs, Map<Key, Candidate> winners, List<BayPlan> bays, Map<String, String> joins) {
        var profiles = new HashMap<String, RoomStructureProfile>();
        for (RoomPlan room : rooms) if (!room.spec().type().isAnnex()) profiles.put(room.id(), profile(config, style, room));
        var arcadeProfile = bays != null && bays.stream().anyMatch(BayPlan::compositionArcade)
                ? style.roomStructures().get(config.rules().layout().aisles().structure()) : null;
        if (arcadeProfile == null && profiles.values().stream()
                .noneMatch(p -> p.slices().stream().anyMatch(s -> !s.innerEdges().isEmpty()))) return;
        var faces = new LinkedHashMap<Long, List<WallFace>>();
        for (RoomPlan room : rooms) if (profiles.containsKey(room.id())) for (var edge : room.cells().boundaryEdges()) {
            int x = edge.x() + edge.side().dx(), z = edge.z() + edge.side().dz();
            faces.computeIfAbsent(CellSet.columnKey(x, z), ignored -> new ArrayList<>())
                    .add(new WallFace(room, edge.side(), x, z, edge.x(), edge.z()));
        }
        var rowCache = new HashMap<String, Map<Integer, List<RoomStructureProfile.Slice>>>();
        for (RoomPlan room : rooms) if (profiles.containsKey(room.id())) {
            int base = roofs.containsKey(room.id()) ? roofs.get(room.id()).baseY() : ceilingY;
            rowCache.put(room.id(), activeRows(profiles.get(room.id()), storey, floorY, base));
        }
        for (List<WallFace> pair : faces.values()) {
            if (pair.size() != 2) continue;
            WallFace a = pair.getFirst(), b = pair.getLast();
            if (a.room().id().equals(b.room().id()) || a.side().opposite() != b.side()) continue;
            BayPlan band = null;
            BayPlan.Wall wall = null;
            WallFace attached = null;
            if (bays != null) for (BayPlan candidate : bays) if (candidate.structural()) {
                for (var w : candidate.walls()) {
                    if (w.sideRoom().equals(a.room().id()) && candidate.host().equals(b.room().id())) attached = a;
                    else if (w.sideRoom().equals(b.room().id()) && candidate.host().equals(a.room().id())) attached = b;
                    else continue;
                    band = candidate;
                    wall = w;
                }
            }
            boolean compositionArcade = band != null && band.compositionArcade();
            WallFace chosen = compositionArcade ? attached : chooseInner(a, b, profiles, joins);
            if (chosen == null) continue;
            if (chosen != attached) { band = null; wall = null; }
            WallFace other = chosen == a ? b : a;
            int until = Math.min(roofContact(a, roofs, ceilingY), roofContact(b, roofs, ceilingY));
            RoomStructureProfile chosenProfile = compositionArcade ? arcadeProfile : profiles.get(chosen.room().id());
            int position = band == null ? 0 : band.along(a.x(), a.z());
            boolean passage = band != null && band.passage(wall, position);
            boolean bandEnd = band != null && position > band.lastAxis(wall);
            var spanAt = band == null ? null : wall.spanAt(position);
            boolean adaptive = compositionArcade && !wall.spans().isEmpty();
            int openHeight = band == null ? 0 : band.layout().openHeight();
            // The middle stays open for one more row between the two shoulders.
            if (adaptive && spanAt != null) openHeight = Math.max(1, Math.min(openHeight - 1, spanAt.width() + 1));
            long lintel = floorY + (long) openHeight + 2;
            if (compositionArcade && until < lintel) {
                throw BayPlan.fail("composition arcade roof contact is below the lintel at " + a.x() + ", " + a.z());
            }
            var sourceArcade = compositionArcade ? config.rules().layout().aisles().arcade() : null;
            int sourceTop = compositionArcade ? floorY + sourceArcade.openHeight() : floorY;
            int heightDelta = compositionArcade ? openHeight - sourceArcade.openHeight() : 0;
            var local = activeRows(chosenProfile, storey, floorY, until - heightDelta);
            for (int y = floorY + 1; y < until; y++) {
                WallFace owner = chosen;
                var profile = chosenProfile;
                int sourceY = compositionArcade && y < lintel - 1 ? Math.min(y, sourceTop) : y - heightDelta;
                var tile = interiorTile(local, sourceY, owner.side());
                if (tile == null && !compositionArcade) {
                    owner = other;
                    profile = profiles.get(owner.room().id());
                    tile = interiorTile(rowCache.get(owner.room().id()), y, owner.side());
                }
                if (compositionArcade && y <= lintel && tile == null) {
                    throw BayPlan.fail("composition arcade structure is missing innerEdge at y=" + (y - floorY));
                }
                if (tile == null) continue;
                RectInt rect = owner.room().projectionCube();
                boolean lateral = owner.side() == Side.WEST || owner.side() == Side.EAST;
                int along = lateral ? a.z() - rect.z0() : a.x() - rect.x0();
                int span = lateral ? rect.height() : rect.width();
                int cycle = band == null || bandEnd ? 0 : band.cycle(position);
                int adaptiveColumn = !adaptive || spanAt == null ? 0 : spanAt.width() == 1 ? Math.min(2, tile.width() - 1)
                        : arcadeColumn(position - spanAt.start() + 1, spanAt.width() + 1, tile.width());
                char glyph = adaptive ? NineSlice.tileChar(tile, 0, adaptiveColumn)
                        : band == null ? NineSlice.sampleEdge(tile, 0, 1, along, span)
                        : NineSlice.tileChar(tile, 0, compositionArcade && band.layout().step() != sourceArcade.step()
                                ? arcadeColumn(cycle, band.layout().step(), tile.width()) : cycle);
                var action = profile.actionAt(glyph);
                if (compositionArcade && y <= lintel) {
                    boolean air = action.kind() == ComponentProfile.TokenKind.AIR;
                    boolean clear = passage && y < lintel - 1;
                    if (action.kind() == ComponentProfile.TokenKind.NONE || (y != lintel - 1 || !passage) && air != clear) {
                        throw BayPlan.fail("composition arcade innerEdge must keep its posts and lintel solid and clear its span at "
                                + new GridPos(a.x(), y, a.z()));
                    }
                }
                if (action.kind() == ComponentProfile.TokenKind.NONE) continue;
                if (action.kind() == ComponentProfile.TokenKind.AIR && (!passage || y > floorY + openHeight + 1)) continue;
                var block = blockState(action, palette, orientation, Transform.edge(owner.side()));
                winners.put(new Key(a.x(), y, a.z()), new Candidate(block, "wall.inner", HouseBlockPlanner.WALL_PRIORITY));
            }
        }
        if (bays != null) for (BayPlan band : bays) if (band.structural() && !band.compositionArcade()) for (var wall : band.walls()) {
            var profile = profiles.get(wall.sideRoom());
            var rows = rowCache.get(wall.sideRoom());
            int top = roofs.get(wall.sideRoom()).baseY();
            for (int along = wall.start() + 1; along < wall.end(); along++) for (int y = floorY + 1; y < top; y++) {
                var row = rows.get(y);
                if (row == null || row.isEmpty()) continue;
                char glyph = NineSlice.tileChar(row.getFirst().edge(wall.side()), 0,
                        along > band.lastAxis(wall) ? 0 : band.cycle(along));
                var action = profile.actionAt(glyph);
                if (action.kind() == ComponentProfile.TokenKind.NONE || action.kind() == ComponentProfile.TokenKind.AIR) continue;
                var state = blockState(action, palette, orientation, Transform.edge(wall.side()));
                winners.put(new Key(band.x(wall.outerCross(), along), y, band.z(wall.outerCross(), along)),
                        new Candidate(state, "wall", HouseBlockPlanner.WALL_PRIORITY));
            }
        }
    }

    private static int arcadeColumn(int column, int step, int width) {
        if (width < 4 || width == step) return Math.min(column, width - 1);
        if (column <= 1) return column;
        if (column == step - 1) return width - 1;
        // Keep the jamb and shoulder glyphs at the ends; resize only the space between shoulders.
        return 2 + (int) ((long) (column - 2) * (width - 3) / (step - 3));
    }

    private static WallFace chooseInner(WallFace a, WallFace b, Map<String, RoomStructureProfile> profiles, Map<String, String> joins) {
        boolean left = profiles.get(a.room().id()).slices().stream().anyMatch(s -> s.innerEdges().containsKey(a.side()));
        boolean right = profiles.get(b.room().id()).slices().stream().anyMatch(s -> s.innerEdges().containsKey(b.side()));
        if (!left && !right) return null;
        if (!left) return b;
        if (!right) return a;
        if (b.room().configRoomId().equals(joins.get(a.room().configRoomId()))) return a;
        if (a.room().configRoomId().equals(joins.get(b.room().configRoomId()))) return b;
        return a.room().configRoomId().compareTo(b.room().configRoomId()) <= 0 ? a : b;
    }

    private static int roofContact(WallFace face, Map<String, RoofPlan.Authored> roofs, int ceiling) {
        var roof = roofs.get(face.room().id());
        if (roof == null) return ceiling;
        var cells = roof.columns().get(new RoofPlan.Column(face.adjacentX(), face.adjacentZ()));
        return cells == null ? roof.baseY() : cells.stream().filter(c -> c.y() >= roof.baseY())
                .mapToInt(RoofPlan.AuthoredCell::y).min().orElse(roof.baseY());
    }

    private static RoomStructureProfile.Tile interiorTile(Map<Integer, List<RoomStructureProfile.Slice>> rows, int y, Side side) {
        var slices = rows.get(y);
        if (slices == null) return null;
        return slices.stream().map(s -> s.innerEdges().get(side)).filter(Objects::nonNull).findFirst().orElse(null);
    }

    private static void extendWallsUnderRoof(RoomPlan room, RoofPlan.Authored piece, Map<Key, Candidate> winners,
            CellSet openWalls, List<BayPlan> bays, int floorY) {
        CellSet walls = room.envelopeCells().difference(room.cells()).union(room.cornerPostCells());
        for (CellSet.Cell column : walls) {
            int x = column.x(), z = column.z();
            RectInt frame = piece.wallFrame();
            if (!piece.frame().contains(x, z) || openWalls.contains(x, z)
                    || x != frame.x0() && x != frame.x1() - 1 && z != frame.z0() && z != frame.z1() - 1) continue;
            var roofRows = piece.columns().get(new RoofPlan.Column(x, z));
            if (roofRows == null) continue;
            Candidate wall = winners.get(new Key(x, piece.baseY() - 1, z));
            if (wall == null || wall.state().equals(BlockSpec.AIR)) continue;
            int stop = roofRows.stream().mapToInt(RoofPlan.AuthoredCell::y).min().orElseThrow();
            for (int y = piece.baseY(); y < stop; y++) {
                if (!bayReplaces(bays, x, y - floorY, z)) winners.putIfAbsent(new Key(x, y, z), wall);
            }
        }
    }

    /** FENCE-slot room-structure tokens connect to neighbouring fence tokens on the same row. */
    private static void connectFences(
            Map<Key, Candidate> winners, MaterialPalette palette, Orientation orientation) {
        String fenceId = palette.require(MaterialSlot.FENCE).id();
        java.util.Set<Key> fences = new java.util.HashSet<>();
        for (Map.Entry<Key, Candidate> entry : winners.entrySet()) {
            if (entry.getValue().state().id().equals(fenceId)) {
                fences.add(entry.getKey());
            }
        }
        if (fences.isEmpty()) {
            return;
        }
        java.util.Map<Key, Candidate> connected = new java.util.LinkedHashMap<>();
        for (Key key : fences) {
            Candidate candidate = winners.get(key);
            Map<String, String> properties = new LinkedHashMap<>(candidate.state().properties());
            for (Side side : Side.values()) {
                Direction world = orientation.toWorldDirection(Orientation.directionOf(side));
                properties.put(world.getSerializedName(),
                        fences.contains(new Key(key.x() + side.dx(), key.y(), key.z() + side.dz()))
                                ? "true" : "false");
            }
            properties.putIfAbsent("waterlogged", "false");
            connected.put(key, new Candidate(BlockSpec.with(fenceId, properties),
                    candidate.owner(), candidate.priority()));
        }
        winners.putAll(connected);
    }

    /**
     * Renders a rectangular annex from a formal {@code room_structures/*.json}
     * profile through the same slice/tile and
     * token resolver as ordinary rooms. Unlike a house room there is no hollow
     * base cube: each slice declares a region and writes only its mask:
     * FLOOR = usable annex cells (floor and any authored wall rows), POSTS =
     * surviving rectangle corner columns, ROOF_MAIN = rectangle minus
     * host/structure bites at the canopy row, EAVE_LIP = outer ring top slabs.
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
            Set<Key> rowClaimed = new HashSet<>();
            for(var cell:mask){
                var key=new Key(cell.x(),y,cell.z());
                var prior=winners.get(key);
                if(prior!=null && !prior.owner().equals(structureOwner))rowClaimed.add(key);
            }
            renderSlice(profile, palette, orientation, room, cube,
                    cube.width(), cube.height(), y, floorY, ceilingY, 1,
                    BuildingConfig.SlabMode.CEILING, slice,
                    winners, rowClaimed, Map.of(), room.cells(), posts, false, CellSet.of(),
                    false, mask, CellSet.of(),
                    roofLayer ? roofOwner : structureOwner,
                        roofLayer ? roofPriority : structurePriority, 0L, null);
        }
    }

    static RoomStructureProfile profile(
            BuildingConfig config, StylePack style, RoomPlan room) {
        com.buildgen.config.RoomStructureRef ref = room.roomStructure() != null
                ? room.roomStructure() : config.roomStructureFor(room.configRoomId());
        return ref.resolve(style);
    }

    /** Use the room's tile and state rules without the house's default base, wall or roof passes. */
    static BridgeRoom.Result renderBridge(BridgeRoom bridge, RoomStructureProfile profile, MaterialPalette palette, long seed) {
        var frame = bridge.frame();
        var orientation = Orientation.of(bridge.facing());
        var layers = new LinkedHashMap<LocalPos, BlockIntent>();
        var postCells = new java.util.HashSet<LocalPos>();
        for (var slice : profile.slices()) {
            if (!slice.anchors().contains(ComponentProfile.Anchor.STOREY_1)) continue;
            boolean post = slice.region() == RoomStructureProfile.Region.POSTS;
            if (!post && slice.region() != RoomStructureProfile.Region.FLOOR
                    && slice.region() != RoomStructureProfile.Region.ROOM) continue;
            int row = structureRow(slice, 1 - bridge.thickness(), 0);
            if (row > 0 || row < 1 - bridge.thickness()) continue;
            int cornerW = NineSlice.cornerSpan(slice.corner().width(), frame.width());
            int cornerH = NineSlice.cornerSpan(slice.corner().height(), frame.height());
            for (int z = frame.z0(); z < frame.z1(); z++) {
                for (int x = frame.x0(); x < frame.x1(); x++) {
                    if (post && !bridge.postColumns().contains(x, z)) continue;
                    var look = baseLook(profile, slice, frame, x, z,
                            x - frame.x0(), frame.x1() - 1 - x, z - frame.z0(), frame.z1() - 1 - z,
                            frame.width() - 2 * cornerW, frame.height() - 2 * cornerH, cornerW, cornerH,
                            row, 1 - bridge.thickness(), 1);
                    char token = look.token();
                    var texture = profile.textures().get(token);
                    if (texture != null) token = texture.sample(seed, token, x, z);
                    var state = blockState(profile.actionAt(token), palette, orientation, look.transform());
                    if (state == null) continue;
                    var pos = new LocalPos(x, Math.addExact(bridge.deckOffsets().get(z), row), z);
                    boolean foot = post && !state.equals(BlockSpec.AIR);
                    if (foot) postCells.add(pos);
                    else postCells.remove(pos);
                    layers.put(pos, new BlockIntent(pos, state, foot ? "bridge.post" : "bridge.structure",
                            HouseBlockPlanner.COMPONENT_PRIORITY));
                }
            }
        }
        var lowest = new LinkedHashMap<Long, LocalPos>();
        for (var pos : layers.keySet()) if (postCells.contains(pos)) {
            lowest.merge(CellSet.columnKey(pos.right(), pos.forward()), pos, (a, b) -> a.y() <= b.y() ? a : b);
        }
        var intents = List.copyOf(layers.values());
        // Positions are already unique after the layer merge. States were oriented by blockState.
        var world = intents.stream().map(intent -> new WorldIntent(orientation.toWorld(bridge.origin(), intent.pos()),
                intent.state(), intent.owner(), intent.priority(), intent.onlyIfReplaceable())).toList();
        int last = bridge.deckOffsets().size() - 1;
        var start = orientation.toWorld(bridge.origin(), new LocalPos(0, 1, 0));
        var end = orientation.toWorld(bridge.origin(), new LocalPos(0, Math.addExact(bridge.deckOffsets().get(last), 1), last));
        var feet = lowest.values().stream().map(pos -> orientation.toWorld(bridge.origin(), pos)).toList();
        return new BridgeRoom.Result(intents, world, start, end, feet);
    }

    private static int structureRow(RoomStructureProfile.Slice slice, int floorY, int ceilingY) {
        return slice.from() == ComponentProfile.OffsetFrom.TOP ? ceilingY - slice.offset() : floorY + slice.offset();
    }

    /**
     * Expands the AIR symbols a profile authors on its second-storey floor row.
     * The mask is in plan coordinates over the ground room's projection cube;
     * planning intersects it with that room's clear cells to reserve the void
     * before any upper room is placed. Templates without STOREY_2 slices keep
     * the legacy one-storey fallback and open no floor cells.
     */
    static CellSet upperFloorOpenAir(
            RoomStructureProfile profile, RoomPlan groundRoom,
            int storeyHeight, long seed) {
        boolean hasSecond = profile.slices().stream().anyMatch(slice ->
                slice.anchors().contains(ComponentProfile.Anchor.STOREY_2));
        if (!hasSecond) {
            return CellSet.of();
        }
        List<RoomStructureProfile.Slice> floorRow = new ArrayList<>();
        for (RoomStructureProfile.Slice slice : profile.slices()) {
            if (slice.region() != RoomStructureProfile.Region.ROOM
                    || !slice.anchors().contains(ComponentProfile.Anchor.STOREY_2)) {
                continue;
            }
            int row = slice.from() == ComponentProfile.OffsetFrom.TOP
                    ? storeyHeight - slice.offset() : slice.offset();
            if (row == 0) {
                floorRow.add(slice);
            }
        }
        if (floorRow.isEmpty()) {
            return CellSet.of();
        }
        RectInt cube = groundRoom.projectionCube();
        int width = cube.width();
        int height = cube.height();
        int cornerW = NineSlice.cornerSpan(
                floorRow.getFirst().corner().width(), width);
        int cornerH = NineSlice.cornerSpan(
                floorRow.getFirst().corner().height(), height);
        int mw = width - 2 * cornerW;
        int mh = height - 2 * cornerH;
        CellSet.Builder air = CellSet.builder();
        java.util.Set<Key> claimed = new java.util.HashSet<>();
        for (RoomStructureProfile.Slice slice : floorRow) {
            for (int z = cube.z0(); z < cube.z1(); z++) {
                for (int x = cube.x0(); x < cube.x1(); x++) {
                    Key key = new Key(x, 0, z);
                    if (!claimed.add(key)) {
                        continue;
                    }
                    int dxW = x - cube.x0();
                    int dxE = cube.x1() - 1 - x;
                    int dzN = z - cube.z0();
                    int dzS = cube.z1() - 1 - z;
                    Look look = baseLook(profile, slice, cube, x, z,
                            dxW, dxE, dzN, dzS, mw, mh, cornerW, cornerH,
                            0, 0, 2);
                    char token = look.token();
                    var texture = profile.textures().get(token);
                    if (texture != null) {
                        token = texture.sample(seed, token, x, z);
                    }
                    if (profile.actionAt(token).kind() == ComponentProfile.TokenKind.AIR) {
                        air.add(new RectInt(x, x + 1, z, z + 1));
                    }
                }
            }
        }
        return air.build();
    }

    private static void renderRoom(
            RoomStructureProfile profile,
            MaterialPalette palette,
            Orientation orientation,
            RoomPlan room,
            CellSet effectiveCornerPosts,
            int storeyNumber,
            int floorY,
            int ceilingY,
            BuildingConfig.SlabMode slabMode,
            Map<Key, Candidate> winners,
            Map<Long, String> clearOwners,
            RectInt cube,
            CellSet openWalls,
            long seed, boolean exposedRoof, boolean openAirRoom, List<BayPlan> bays) {
        int width = cube.width();
        int height = cube.height();
        CellSet cells = room.cells();
        boolean carved = cells.size() != cells.bounds().orElseThrow().area();
        CellSet openAir = room.openAirCells();
        // Ground rooms own a ceiling aperture; the upper ring owns a floor hole.
        boolean floorOpening = !openAir.isEmpty() && openAir.intersection(cells).isEmpty();
        boolean effectiveCarved = carved && !floorOpening;
        CellSet cornerPosts = effectiveCornerPosts;
        CellSet blockedCornerPosts = room.cornerPostCells().difference(cornerPosts);
        // Explicit cube overrides (copied stair frames) own their whole frame;
        // ordinary carved rooms own only their clear cells, touching wall band
        // and declared posts rather than the outer bounding projection.
        CellSet ownedColumns = effectiveCarved && cube.equals(room.projectionCube())
                ? room.envelopeCells().union(cornerPosts) : CellSet.of(cube);
        BlockSpec baseState = palette.require(profile.base());
        // Base hollow cube: floor and ceiling full, middle rows perimeter only.
        for (int z = cube.z0(); z < cube.z1(); z++) {
            for (int x = cube.x0(); x < cube.x1(); x++) {
                if (blockedCornerPosts.contains(x, z)) {
                    continue;
                }
                if (effectiveCarved && !ownedColumns.contains(x, z)) {
                    continue;
                }
                String owner = clearOwners.get(CellSet.columnKey(x, z));
                if (owner != null && !owner.equals(room.id())) {
                    continue;
                }
                boolean boundary = x == cube.x0() || x == cube.x1() - 1
                        || z == cube.z0() || z == cube.z1() - 1;
                int lastRow = openAirRoom ? floorY : exposedRoof ? ceilingY - 1 : ceilingY;
                for (int y = floorY; y <= lastRow; y++) {
                    if (bayReplaces(bays, x, y - floorY, z)) continue;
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
                    if (openAir.contains(x, z)
                            && (floorOpening ? y < ceilingY : y == ceilingY)) {
                        continue;
                    }
                    String baseOwner = baseOwner(y, floorY, ceilingY, storeyNumber, x, z, cube);
                    int priority = basePriority(y, floorY, ceilingY);
                    winners.put(new Key(x, y, z), new Candidate(baseState, baseOwner, priority));
                }
            }
        }

        Set<Key> rowClaimed = new HashSet<>();
        for (Map.Entry<Integer, List<RoomStructureProfile.Slice>> row
                : activeRows(profile, storeyNumber, floorY, ceilingY).entrySet()) {
            int y = row.getKey();
            if ((exposedRoof || openAirRoom) && y == ceilingY) continue;
            rowClaimed.clear();
            for (RoomStructureProfile.Slice slice : row.getValue()) {
                renderSlice(profile, palette, orientation, room, cube, width, height,
                        y, floorY, ceilingY, storeyNumber, slabMode, slice, winners, rowClaimed,
                        clearOwners, cells, cornerPosts, room.wholeShapeCorners(), ownedColumns,
                        effectiveCarved, null, openWalls,
                        openAirRoom ? (y == floorY ? "floor.ground" : "plaza.feature") : null,
                        openAirRoom ? (y == floorY ? HouseBlockPlanner.FLOOR_PRIORITY : HouseBlockPlanner.COMPONENT_PRIORITY) : null,
                        seed, bays);
            }
        }
    }

    private static Map<Integer, List<RoomStructureProfile.Slice>> activeRows(
            RoomStructureProfile profile, int storeyNumber, int floorY, int ceilingY) {
        boolean hasSecond = profile.slices().stream().anyMatch(slice ->
                slice.anchors().contains(ComponentProfile.Anchor.STOREY_2));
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
        return ComponentProfileRenderer.carryForward(explicit, floorY, ceilingY);
    }

    /** A room's corner posts minus columns already owned by another room. */
    static CellSet effectiveCornerPosts(List<RoomPlan> rooms, RoomPlan room) {
        CellSet otherEnvelopes = CellSet.of();
        for (RoomPlan other : rooms) {
            if (other.id().equals(room.id()) || other.spec().type().isAnnex()) continue;
            otherEnvelopes = otherEnvelopes.union(other.envelopeCells());
        }
        return room.cornerPostCells().difference(otherEnvelopes);
    }

    /**
     * Precomputes the complete exterior patch of one room. Segment sampling and
     * the few geometry exceptions (real exposure, blocked corner) happen here,
     * before any block intent is written.
     */
    private static Map<Key, Candidate> planExterior(
            RoomStructureProfile profile,
            MaterialPalette palette,
            Orientation orientation,
            RoomPlan room,
            RectInt cube,
            int storeyNumber,
            int floorY,
            int ceilingY,
            BuildingConfig.SlabMode slabMode,
            Exposure exposure) {
        Map<Key, Candidate> patch = new LinkedHashMap<>();
        boolean authored = profile.slices().stream().anyMatch(slice ->
                slice.anchors().contains(storeyNumber == 1
                        ? ComponentProfile.Anchor.STOREY_1 : ComponentProfile.Anchor.STOREY_2)
                        && (!slice.outerEdges().isEmpty() || !slice.outerCorners().isEmpty()));
        if (!authored) {
            return patch;
        }
        Set<Key> claimed = new HashSet<>();
        for (Map.Entry<Integer, List<RoomStructureProfile.Slice>> row
                : activeRows(profile, storeyNumber, floorY, ceilingY).entrySet()) {
            int y = row.getKey();
            claimed.clear();
            for (RoomStructureProfile.Slice slice : row.getValue()) {
                collectExterior(profile, palette, orientation, cube, y, floorY, ceilingY,
                        storeyNumber, slabMode, slice, patch, claimed, exposure);
            }
        }
        return patch;
    }

    private record Exposure(CellSet permanent, Map<Long, Integer> tops, BayPlan axis) {
        boolean blocked(int x, int y, int z) {
            return permanent.contains(x, z) || y <= tops.getOrDefault(CellSet.columnKey(x, z), Integer.MIN_VALUE);
        }
        int column(Side side, int x, int z, int along, int span, int runOffset, int runSpan, int tileWidth,
                boolean fixedOuterPhase) {
            if (axis != null && (axis.axis() == com.buildgen.config.RoofConfig.RidgeAxis.Z ? side.dx() != 0 : side.dz() != 0)
                    && tileWidth == axis.layout().step()) return axis.cycle(axis.along(x, z));
            return !fixedOuterPhase && tops.isEmpty() ? NineSlice.alongCol(runOffset, runSpan, tileWidth)
                    : NineSlice.alongCol(along, span, tileWidth);
        }
    }

    /**
     * Collects outer facade cells beyond the room's projection cube. The room's
     * clear cells, base wall line and roof cube are untouched: only actually
     * exposed runs grow, and cells occupied by another room's structural
     * footprint never receive facade blocks.
     */
    private static void collectExterior(
            RoomStructureProfile profile,
            MaterialPalette palette,
            Orientation orientation,
            RectInt cube,
            int y,
            int floorY,
            int ceilingY,
            int storeyNumber,
            BuildingConfig.SlabMode slabMode,
            RoomStructureProfile.Slice slice,
            Map<Key, Candidate> patch,
            Set<Key> rowClaimed,
            Exposure exposure) {
        if (slice.outerEdges().isEmpty() && slice.outerCorners().isEmpty()) {
            return;
        }
        for (Map.Entry<Side, RoomStructureProfile.Tile> entry : slice.outerEdges().entrySet()) {
            collectOuterEdge(profile, palette, orientation, cube, y, floorY, ceilingY,
                    storeyNumber, slabMode, entry.getKey(), entry.getValue(),
                    patch, rowClaimed, exposure);
        }
        for (Map.Entry<RoomStructureProfile.Slice.Corner, RoomStructureProfile.Tile> entry
                : slice.outerCorners().entrySet()) {
            collectOuterCorner(profile, palette, orientation, cube, y, floorY, ceilingY,
                    storeyNumber, slabMode, entry.getKey(), entry.getValue(),
                    patch, rowClaimed, exposure);
        }
    }

    private static void collectOuterEdge(
            RoomStructureProfile profile,
            MaterialPalette palette,
            Orientation orientation,
            RectInt cube,
            int y,
            int floorY,
            int ceilingY,
            int storeyNumber,
            BuildingConfig.SlabMode slabMode,
            Side side,
            RoomStructureProfile.Tile tile,
            Map<Key, Candidate> patch,
            Set<Key> rowClaimed,
            Exposure exposure) {
        int span = side == Side.NORTH || side == Side.SOUTH
                ? cube.width() : cube.height();
        int[] exposedDepth = new int[span];
        for (int along = 0; along < span; along++) {
            for (int depth = 0; depth < tile.height(); depth++) {
                int[] point = outerPoint(cube, side, along, depth);
                if (exposure.blocked(point[0], y, point[1])) {
                    break;
                }
                exposedDepth[along] = depth + 1;
            }
        }
        Transform transform = Transform.edge(side);
        for (int depth = 0; depth < tile.height(); depth++) {
            int along = 0;
            while (along < span) {
                if (exposedDepth[along] <= depth) {
                    along++;
                    continue;
                }
                int start = along;
                while (along < span && exposedDepth[along] > depth) {
                    along++;
                }
                int runLength = along - start;
                for (int offset = 0; offset < runLength; offset++) {
                    int position = start + offset;
                    int[] point = outerPoint(cube, side, position, depth);
                    Key key = new Key(point[0], y, point[1]);
                    if (rowClaimed.contains(key)) {
                        continue;
                    }
                    char token = NineSlice.tileChar(tile, depth, exposure.column(side, point[0], point[1],
                             position, span, offset, runLength, tile.width(), profile.fixedOuterPhase()));
                    renderCell(profile, palette, orientation, y, floorY, ceilingY,
                            storeyNumber, slabMode, key, Role.EDGE, token, transform,
                            patch, rowClaimed, "wall", HouseBlockPlanner.WALL_PRIORITY);
                }
            }
        }
    }

    private static void collectOuterCorner(
            RoomStructureProfile profile,
            MaterialPalette palette,
            Orientation orientation,
            RectInt cube,
            int y,
            int floorY,
            int ceilingY,
            int storeyNumber,
            BuildingConfig.SlabMode slabMode,
            RoomStructureProfile.Slice.Corner corner,
            RoomStructureProfile.Tile tile,
            Map<Key, Candidate> patch,
            Set<Key> rowClaimed,
            Exposure exposure) {
        // A corner relief is one authored piece: any blocked cell drops the
        // whole piece instead of writing a partial corner.
        for (int row = 0; row < tile.height(); row++) {
            for (int col = 0; col < tile.width(); col++) {
                int[] point = outerCornerPoint(cube, corner, row, col);
                Key key = new Key(point[0], y, point[1]);
                if (exposure.blocked(point[0], y, point[1])
                        || rowClaimed.contains(key)) {
                    return;
                }
            }
        }
        Transform transform = Transform.corner(corner.west(), corner.north());
        for (int row = 0; row < tile.height(); row++) {
            for (int col = 0; col < tile.width(); col++) {
                int[] point = outerCornerPoint(cube, corner, row, col);
                Key key = new Key(point[0], y, point[1]);
                char token = NineSlice.tileChar(tile, row, col);
                renderCell(profile, palette, orientation, y, floorY, ceilingY,
                        storeyNumber, slabMode, key, Role.CORNER, token, transform,
                        patch, rowClaimed, "wall", HouseBlockPlanner.WALL_PRIORITY);
            }
        }
    }

    /** Conservative first-row envelope only. Do not render materials, roof or vertical relief. */
    static CellSet groundRelief(GroundFloorPlan ground,BuildingConfig config,StylePack style){
        var result=CellSet.builder();int y=ground.floor().floorY();
        for(var room:ground.floor().rooms()){
            var cube=room.projectionCube();var profile=profile(config,style,room);
            for(var slice:activeRows(profile,1,y,y+ground.program().storeyHeight()).getOrDefault(y,List.of())){
                slice.outerEdges().forEach((side,tile)->{
                    int span=side.dx()==0?cube.width():cube.height();
                    for(int i=0;i<span;i++)for(int d=0;d<tile.height();d++){
                        var p=outerPoint(cube,side,i,d);result.add(new RectInt(p[0],p[0]+1,p[1],p[1]+1));
                    }
                });
                slice.outerCorners().forEach((corner,tile)->{
                    for(int i=0;i<tile.height();i++)for(int j=0;j<tile.width();j++){
                        var p=outerCornerPoint(cube,corner,i,j);result.add(new RectInt(p[0],p[0]+1,p[1],p[1]+1));
                    }
                });
            }
        }
        return result.build();
    }

    private static int[] outerPoint(RectInt cube, Side side, int along, int depth) {
        return switch (side) {
            case NORTH -> new int[]{cube.x0() + along, cube.z0() - 1 - depth};
            case SOUTH -> new int[]{cube.x0() + along, cube.z1() + depth};
            case WEST -> new int[]{cube.x0() - 1 - depth, cube.z0() + along};
            case EAST -> new int[]{cube.x1() + depth, cube.z0() + along};
        };
    }

    private static int[] outerCornerPoint(
            RectInt cube, RoomStructureProfile.Slice.Corner corner, int row, int col) {
        int x = corner.west() ? cube.x0() - 1 - col : cube.x1() + col;
        int z = corner.north() ? cube.z0() - 1 - row : cube.z1() + row;
        return new int[]{x, z};
    }

    private static String baseOwner(
            int y, int floorY, int ceilingY, int storeyNumber,
            int x, int z, RectInt cube) {
        if (y == floorY) {
            return storeyNumber >= 2 ? "floor.upper" : "floor.ground";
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
            Set<Key> rowClaimed,
            Map<Long, String> clearOwners,
            CellSet cells,
            CellSet cornerPosts,
            boolean wholeShapeCorners,
            CellSet ownedColumns,
            boolean carved,
            CellSet allowedMask,
            CellSet openWalls,
            String forcedOwner,
            Integer forcedPriority, long seed, List<BayPlan> bays) {
        int cornerW = NineSlice.cornerSpan(slice.corner().width(), width);
        int cornerH = NineSlice.cornerSpan(slice.corner().height(), height);
        int mw = width - 2 * cornerW;
        int mh = height - 2 * cornerH;
        boolean surface = y == floorY || y == ceilingY;
        boolean followWalls = allowedMask == null && surface && (carved || !room.openRoomIds().isEmpty());
        CellSet openAir = room.openAirCells();
        boolean floorOpening = !openAir.isEmpty() && openAir.intersection(cells).isEmpty();
        boolean suppressOpenAir = !openAir.isEmpty() && (floorOpening ? y < ceilingY : y == ceilingY);
        CellSet blockedCornerPosts = room.cornerPostCells().difference(cornerPosts);
        // A copied stair can omit shaft/landing cells inside its ground-storey frame.
        // Those holes are not new walls. The explicit projection still defines its border.
        boolean copiedFrame = followWalls && !cube.equals(room.projectionCube());
        var insets = carved && surface && !copiedFrame && slice.innerCorner() != null
                ? innerCorners(room, slice.innerCorner(), clearOwners) : Map.<Long, Look>of();
        for (int z = cube.z0(); z < cube.z1(); z++) {
            for (int x = cube.x0(); x < cube.x1(); x++) {
                if (carved && !ownedColumns.contains(x, z)) continue;
                if (blockedCornerPosts.contains(x, z)) continue;
                if (bayReplaces(bays, x, y - floorY, z)) continue;
                Key key = new Key(x, y, z);
                if (rowClaimed.contains(key)) {
                    continue;
                }
                if (allowedMask != null && !allowedMask.contains(x, z)) {
                    continue;
                }
                if (suppressOpenAir && openAir.contains(x, z)) {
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
                Look sampled = baseLook(profile, slice, cube, x, z,
                        left, right, top, bottom, mw, mh, cornerW, cornerH,
                        y, floorY, storeyNumber);
                Role role = sampled.role();
                char token = sampled.token();
                Transform transform = sampled.transform();
                if (carved && !cells.contains(x, z)) {
                    Look look = carvedWall(slice, cells, cornerPosts, cube,
                            x, z, cornerW, cornerH, mw, mh, dxW, dzN);
                    if (look != null) {
                        role = look.role();
                        token = look.token();
                        transform = look.transform();
                    }
                }
                if (wholeShapeCorners && role != Role.CORNER
                        && cornerPosts.contains(x, z) && !cells.contains(x, z)) {
                    for (int dx : new int[]{-1, 1}) {
                        for (int dz : new int[]{-1, 1}) {
                            if (!cells.contains(x + dx, z + dz)) continue;
                            boolean west = dx > 0;
                            boolean north = dz > 0;
                            role = Role.CORNER;
                            token = NineSlice.tileChar(slice.corner(west, north), 0, 0);
                            transform = Transform.corner(west, north);
                            break;
                        }
                        if (role == Role.CORNER) break;
                    }
                }
                if (wholeShapeCorners && role == Role.CORNER && !cornerPosts.contains(x, z)) {
                    rowClaimed.add(key);
                    continue;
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

    /** Samples one ordinary nine-slice cell before carve, inset and texture edits. */
    private static Look baseLook(
            RoomStructureProfile profile,
            RoomStructureProfile.Slice slice,
            RectInt cube,
            int x,
            int z,
            int left,
            int right,
            int top,
            int bottom,
            int mw,
            int mh,
            int cornerW,
            int cornerH,
            int y,
            int floorY,
            int storeyNumber) {
        int dxW = x - cube.x0();
        int dxE = cube.x1() - 1 - x;
        int dzN = z - cube.z0();
        int dzS = cube.z1() - 1 - z;
        Band xBand = NineSlice.band(left, right, cornerW);
        Band zBand = NineSlice.band(top, bottom, cornerH);
        boolean west = xBand == Band.NEAR;
        boolean north = zBand == Band.NEAR;
        if (xBand != Band.MIDDLE && zBand != Band.MIDDLE) {
            int row = north ? top : bottom;
            int col = west ? left : right;
            return new Look(Role.CORNER,
                    NineSlice.tileChar(slice.corner(west, north), row, col),
                    Transform.corner(west, north));
        }
        if (zBand != Band.MIDDLE) {
            int depth = north ? top : bottom;
            Side side = north ? Side.NORTH : Side.SOUTH;
            return new Look(Role.EDGE,
                    NineSlice.sampleEdge(slice.edge(side), depth, cornerH, dxW - cornerW, mw),
                    Transform.edge(side));
        }
        if (xBand != Band.MIDDLE) {
            int depth = west ? left : right;
            Side side = west ? Side.WEST : Side.EAST;
            return new Look(Role.EDGE,
                    NineSlice.sampleEdge(slice.edge(side), depth, cornerW, dzN - cornerH, mh),
                    Transform.edge(side));
        }
        int tx = dxW - cornerW;
        int tz = dzN - cornerH;
        int row;
        int col;
        if (profile.centerWorldTiled() && storeyNumber == 1 && y == floorY) {
            row = Math.floorMod(z, slice.center().height());
            col = Math.floorMod(x, slice.center().width());
        } else {
            row = NineSlice.alongCol(tz, mh, slice.center().height());
            col = NineSlice.alongCol(tx, mw, slice.center().width());
        }
        return new Look(Role.CENTER,
                NineSlice.tileChar(slice.center(), row, col), Transform.IDENTITY);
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
                Transform facing = Transform.corner(sx > 0, sz > 0);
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
            Side side = northWall ? Side.NORTH : Side.SOUTH;
            return new Look(Role.EDGE,
                    NineSlice.sampleEdge(slice.edge(side), 0, cornerH, dxW - cornerW, mw),
                    Transform.edge(northWall ? Side.NORTH : Side.SOUTH));
        }
        if (westWall || eastWall) {
            Side side = westWall ? Side.WEST : Side.EAST;
            return new Look(Role.EDGE,
                    NineSlice.sampleEdge(slice.edge(side), 0, cornerW, dzN - cornerH, mh),
                    Transform.edge(westWall ? Side.WEST : Side.EAST));
        }
        return null;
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
            Set<Key> rowClaimed,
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
        boolean extendDown = profile.extendDown() && storeyNumber == 1 && y == floorY
                 && ("corner.post".equals(owner) || (forcedOwner != null && forcedOwner.endsWith(".structure")
                         && action.kind() == ComponentProfile.TokenKind.MATERIAL
                         && com.buildgen.style.MaterialSlot.CORNER_POST.equals(action.slot())))
                 && !state.equals(BlockSpec.AIR);
        winners.put(key, new Candidate(state, owner, priority,
                 action.kind() == ComponentProfile.TokenKind.SLAB && !action.top(), extendDown));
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
                Direction local = transform.apply(facing);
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
                Direction world = orientation.toWorldDirection(transform.apply(local));
                properties.put("axis", world.getAxis().getName());
            } else if (key.equals("facing") && isHorizontalName(value)) {
                Direction local = Direction.valueOf(
                        value.toUpperCase(java.util.Locale.ROOT));
                Direction world = orientation.toWorldDirection(transform.apply(local));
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
                return storeyNumber >= 2 ? "corner.post.upper" : "corner.post";
            }
            if (role == Role.CENTER) {
                return storeyNumber >= 2 ? "floor.upper" : "floor.ground";
            }
            return "wall";
        }
        if (action.kind() == ComponentProfile.TokenKind.MATERIAL
                && action.slot() == MaterialSlot.CORNER_POST) {
            return storeyNumber >= 2 ? "corner.post.upper" : "corner.post";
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
            if (slabMode == BuildingConfig.SlabMode.FLOOR && storeyNumber >= 2) {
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
