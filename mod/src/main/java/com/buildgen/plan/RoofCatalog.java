package com.buildgen.plan;

import com.buildgen.config.ConfigException;
import com.buildgen.config.GableWindowRule;
import com.buildgen.config.RoofConfig;
import com.buildgen.config.RoomRoofProfile;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.List;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Registered roof implementations. A building config names one id; unknown ids
 * fail at config load, and this is the only place production code dispatches a
 * roof kind.
 */
public final class RoofCatalog {
    public static final String DEFAULT = "default";
    public static final String SECTION = "section";
    public static final String ROOMS = "rooms";
    public static final String NONE = "none";

    public record RoofRequest(
            List<RoomPlan> rooms,
            CellSet structural,
            CellSet atticHoles,
            int wallTopY,
            long rootSeed,
            RectInt extraRoomBounds,
            CellSet gableWalls,
            GableWindowRule gableWindows,
            BayPlan bays, Map<String, String> compositionHosts, java.util.Set<String> optionalRooms,
            List<AislePlan> aisles, List<StairRoofSite> stairRoofSites) {
        public RoofRequest(List<RoomPlan> rooms, CellSet structural, CellSet atticHoles, int wallTopY, long rootSeed,
                RectInt extraRoomBounds, CellSet gableWalls, GableWindowRule gableWindows, BayPlan bays,
                Map<String, String> compositionHosts, java.util.Set<String> optionalRooms, List<AislePlan> aisles) {
            this(rooms, structural, atticHoles, wallTopY, rootSeed, extraRoomBounds, gableWalls, gableWindows,
                    bays, compositionHosts, optionalRooms, aisles, List.of());
        }
        public RoofRequest(List<RoomPlan> rooms, CellSet structural, CellSet atticHoles,
                int wallTopY, long rootSeed, RectInt extraRoomBounds, CellSet gableWalls, GableWindowRule gableWindows) {
            this(rooms, structural, atticHoles, wallTopY, rootSeed, extraRoomBounds, gableWalls, gableWindows, null);
        }
        public RoofRequest(List<RoomPlan> rooms, CellSet structural, CellSet atticHoles, int wallTopY, long rootSeed,
                RectInt extraRoomBounds, CellSet gableWalls, GableWindowRule gableWindows, BayPlan bays) {
            this(rooms, structural, atticHoles, wallTopY, rootSeed, extraRoomBounds, gableWalls, gableWindows,
                    bays, Map.of(), java.util.Set.of());
        }
        public RoofRequest(List<RoomPlan> rooms, CellSet structural, CellSet atticHoles, int wallTopY, long rootSeed,
                RectInt extraRoomBounds, CellSet gableWalls, GableWindowRule gableWindows, BayPlan bays,
                Map<String, String> compositionHosts, java.util.Set<String> optionalRooms) {
            this(rooms, structural, atticHoles, wallTopY, rootSeed, extraRoomBounds, gableWalls, gableWindows,
                    bays, compositionHosts, optionalRooms, List.of());
        }
        public RoofRequest {
            Objects.requireNonNull(rooms, "rooms");
            Objects.requireNonNull(structural, "structural");
            Objects.requireNonNull(atticHoles, "atticHoles");
            Objects.requireNonNull(gableWindows, "gableWindows");
            compositionHosts = Map.copyOf(compositionHosts);
            optionalRooms = java.util.Set.copyOf(optionalRooms);
            aisles = List.copyOf(aisles);
            stairRoofSites = List.copyOf(stairRoofSites);
        }
    }

    record StairRoofSite(RoomPlan room, com.buildgen.geom.Side towardHall) {}

    private interface Implementation {
        RoofPlan generate(RoofConfig config, RoofRequest request);
    }

    private static final Map<String, Implementation> IMPLEMENTATIONS = Map.of(
            DEFAULT, (config, request) -> RoofGenerator.generateRectangular(
                    request.rooms(), request.structural(), request.atticHoles(),
                    request.wallTopY(), request.rootSeed(), request.extraRoomBounds(),
                    request.gableWalls(), request.gableWindows(), shape(config)),
            SECTION, RoofCatalog::generateSection,
            ROOMS, RoofCatalog::generateRooms,
            NONE, (config, request) -> RoofGenerator.emptyPlan(request.wallTopY()));

    private static RoofPlan generateRooms(RoofConfig config, RoofRequest request) {
        Map<String, Bound> bound = new LinkedHashMap<>();
        config.rooms().entrySet().stream().sorted(Map.Entry.comparingByKey())
                .filter(binding -> !absentOptional(request, List.of(binding.getKey()))).forEach(binding ->
                bound.put(binding.getKey(), bind(request, binding.getKey(), List.of(binding.getKey()),
                        binding.getValue(), RoofConfig.Part.FULL, 0, null, null)));
        config.pieces().forEach((id, piece) -> {
            if (!absentOptional(request, piece.rooms())) bound.put(id, bind(request, id, piece.rooms(),
                    config.profile(piece.profile()), piece.part(), piece.baseY(), piece.abut(), piece.sequence()));
        });
        for (var aisle : request.aisles()) for (var wall : aisle.walls()) {
            RoomPlan room = request.rooms().stream().filter(candidate -> candidate.id().equals(wall.sideRoom())).findFirst().orElseThrow();
            var part = wall.side() == com.buildgen.geom.Side.WEST || wall.side() == com.buildgen.geom.Side.NORTH
                    ? RoofConfig.Part.LEFT : RoofConfig.Part.RIGHT;
            String id = room.configRoomId();
            int length = wall.end() - wall.start() + 1;
            bound.put(id, bind(request, id, List.of(id), aisle.profile(), part, aisle.absoluteBaseOffset(), "@host",
                    aisle.profile().sequence().resolveAisle(aisle.bays().layout().step(), length)));
        }
        CellSet footprint = CellSet.of();
        List<RoofPlan.Authored> authored = new ArrayList<>();
        for (var face : bound.values()) {
            RectInt frame = face.frame();
            Bound host = face.abut() == null ? null : abutHost(face, bound, request.compositionHosts());
            boolean fullContact = host != null && face.part() == RoofConfig.Part.FULL;
            if (host != null && !fullContact) frame = abuttingFrame(face, host);
            RoofPlan.Authored surface;
            try {
                var sequence = face.sequence();
                if (sequence.bays() != null) {
                    BayPlan bays = request.bays() == null ? request.aisles().stream().map(AislePlan::bays)
                            .filter(plan -> face.rooms().stream().allMatch(room -> plan.host().equals(room.id())
                                    || plan.openRooms().containsKey(room.id()))).findFirst().orElse(null) : request.bays();
                    if (bays == null || face.profile().ridgeAxis() != bays.axis()
                            || face.rooms().stream().anyMatch(room -> !bays.host().equals(room.id())
                                    && !bays.openRooms().containsKey(room.id()))
                            || bays.cycle(bays.along(frame.x0(), frame.z0())) != 0
                            || bays.cycle(bays.along(frame.x1() - 1, frame.z1() - 1)) != 0) {
                        throw roofFailure(face.id(), "sequence.bays must use the committed local-axis wall frame");
                    }
                    sequence = sequence.resolveBays(bays.layout().step(), bays.axis() == RoofConfig.RidgeAxis.Z
                            ? frame.height() : frame.width());
                }
                surface = RoofGenerator.generateRoomRoof(face.id(), face.rooms(), frame, face.frame(), face.profile(),
                        face.part(), sequence, request.wallTopY() + 1 + face.offset());
            } catch (ConfigException incompatible) {
                throw roofFailure(face.id(), incompatible.getMessage());
            }
            if (fullContact) surface = closeAgainstHigherWall(face, host, surface, request.wallTopY() + 1 + host.offset());
            else if (host != null) verifyHighEdge(face, host, surface, request.wallTopY() + 1 + host.offset());
            for (var previous : authored) {
                CellSet overlap = CellSet.of(previous.frame()).intersection(CellSet.of(frame));
                if (!overlap.isEmpty() && !(face.part() == RoofConfig.Part.FULL
                        && bound.get(previous.id()).part() == RoofConfig.Part.FULL
                        && sharedBoundary(previous.frame(), frame))
                        && !clippedCorner(surface, previous, overlap)) {
                    var at = overlap.iterator().next();
                    throw roofFailure(face.id(), "overlaps roof piece '" + previous.id() + "' at ("
                            + at.x() + ", " + at.z() + "); declare the shared high-wall abutment");
                }
            }
            authored.add(surface);
            footprint = footprint.union(CellSet.of(frame));
        }
        CellSet required = request.structural();
        for (var site : request.stairRoofSites()) {
            var frame = site.room().projectionCube();
            var profile = config.stairAnnex();
            if (profile == null) throw roofFailure("stairAnnex", "the committed stair room needs an authored roof");
            var side = site.towardHall();
            var axis = side.dx() == 0 ? RoofConfig.RidgeAxis.Z : RoofConfig.RidgeAxis.X;
            profile = profile.withAxis(axis);
            var annex = RoofGenerator.generateRoomRoof("stairAnnex." + site.room().id(), List.of(site.room()), frame, frame, profile,
                    RoofConfig.Part.FULL, profile.sequence(), request.wallTopY() + 1);
            var columns = new LinkedHashMap<>(annex.columns());
            // The inboard gable closes the contact above the standing wall wherever the
            // main roof does not already have an authored block at that height.
            for (var high : authored) columns.replaceAll((c, lowRows) -> {
                var highRows = high.columns().get(c);
                if (highRows == null) return lowRows;
                return lowRows.stream().filter(low -> highRows.stream().noneMatch(row -> row.y() == low.y())).toList();
            });
            columns.values().removeIf(List::isEmpty);
            var covered = CellSet.builder();
            columns.keySet().forEach(c -> covered.add(new RectInt(c.x(), c.x() + 1, c.z(), c.z() + 1)));
            footprint = footprint.union(covered.build());
            required = required.union(CellSet.of(frame));
            authored.add(new RoofPlan.Authored(annex.id(), annex.rooms(), frame, frame,
                    annex.baseY(), profile, annex.sequence(), columns));
        }
        if (request.stairRoofSites().isEmpty() && request.extraRoomBounds() != null) {
            throw roofFailure("stairAnnex", "the stair roof must be bound to the committed special room");
        }
        CellSet uncovered = required.difference(footprint);
        if (!uncovered.isEmpty()) {
            CellSet.Cell first = uncovered.iterator().next();
            throw new PlanValidationException("roof_rooms", "room roof leaves " + uncovered.size()
                    + " top columns uncovered (first at "
                    + first.x() + ", " + first.z() + ")");
        }
        return RoofGenerator.assembleRoomRoofs(authored, request.wallTopY());
    }

    private static boolean absentOptional(RoofRequest request, List<String> members) {
        return members.size() == 1 && request.optionalRooms().contains(members.getFirst())
                && request.rooms().stream().noneMatch(room -> room.configRoomId().equals(members.getFirst()));
    }

    private static Bound abutHost(Bound face, Map<String, Bound> bound, Map<String, String> joins) {
        if ("@host".equals(face.abut()) && face.rooms().size() == 1) {
            String id = joins.get(face.rooms().getFirst().configRoomId());
            return bound.values().stream().filter(candidate -> candidate.rooms().stream()
                            .anyMatch(room -> room.configRoomId().equals(id))).findFirst()
                    .orElseThrow(() -> roofFailure(face.id(), "no roof for committed attachment host '" + id + "'"));
        }
        Bound host = bound.get(face.abut());
        if (host == null) throw roofFailure(face.id(), "no active abutment roof '" + face.abut() + "'");
        return host;
    }

    private static boolean clippedCorner(RoofPlan.Authored a, RoofPlan.Authored b, CellSet overlap) {
        if (overlap.size() != 1) return false;
        CellSet.Cell cell = overlap.iterator().next();
        var column = new RoofPlan.Column(cell.x(), cell.z());
        return !a.columns().containsKey(column) && !b.columns().containsKey(column);
    }

    private static RoofPlan.Authored closeAgainstHigherWall(Bound face, Bound host, RoofPlan.Authored surface, int hostBaseY) {
        if (face.offset() >= host.offset() || !sharedBoundary(face.frame(), host.frame())) {
            throw roofFailure(face.id(), "full abutment must meet one boundary of a higher piece '" + host.id() + "'");
        }
        var columns = new LinkedHashMap<>(surface.columns());
        for (var entry : surface.columns().entrySet()) {
            var column = entry.getKey();
            if (!host.frame().contains(column.x(), column.z())) continue;
            if (!face.frame().contains(column.x(), column.z())
                    || entry.getValue().stream().anyMatch(row -> row.y() >= hostBaseY)) {
                throw roofFailure(face.id(), "roof enters or rises past the higher contact wall at " + column);
            }
            columns.remove(column);
        }
        return new RoofPlan.Authored(surface.id(), surface.rooms(), surface.frame(), surface.wallFrame(), surface.baseY(),
                surface.profile(), surface.sequence(), columns);
    }

    private static boolean sharedBoundary(RectInt a, RectInt b) {
        return (a.x1() - 1 == b.x0() || b.x1() - 1 == a.x0())
                && Math.max(a.z0(), b.z0()) < Math.min(a.z1(), b.z1())
                || (a.z1() - 1 == b.z0() || b.z1() - 1 == a.z0())
                && Math.max(a.x0(), b.x0()) < Math.min(a.x1(), b.x1());
    }

    private record Bound(String id, List<RoomPlan> rooms, RectInt frame, RoomRoofProfile profile,
            RoofConfig.Part part, int offset, String abut, RoomRoofProfile.Sequence sequence) {}

    private static Bound bind(RoofRequest request, String id, List<String> members, RoomRoofProfile profile,
            RoofConfig.Part part, int offset, String abut, RoomRoofProfile.Sequence sequence) {
        List<RoomPlan> rooms = new ArrayList<>();
        var cubes = CellSet.builder();
        for (String member : members) {
            var matches = request.rooms().stream()
                    .filter(room -> (room.spec().type().isProgramRoom() || room.spec().type() == RoomType.ENTRY_HALL)
                            && !room.spec().type().isAnnex()
                            && room.configRoomId().equals(member)).toList();
            if (matches.size() != 1) throw roofFailure(id, "requires one matching top room '" + member
                    + "', got " + matches.size());
            RoomPlan room = matches.getFirst();
            if (!room.cells().union(room.openAirCells()).equals(CellSet.of(room.bounds().orElseThrow()))) {
                throw roofFailure(id, "requires a rectangular hall member: '" + member + "'");
            }
            rooms.add(room);
            cubes.add(room.projectionCube());
        }
        CellSet union = cubes.build();
        RectInt frame = union.bounds().orElseThrow();
        if (union.size() != frame.area()) {
            var gap = CellSet.of(frame).difference(union).iterator().next();
            throw roofFailure(id, "members do not cover a complete rectangle; gap at (" + gap.x() + ", " + gap.z() + ")");
        }
        return new Bound(id, List.copyOf(rooms), frame, profile, part, offset, abut,
                sequence == null ? profile.sequence() : sequence);
    }

    private static RectInt abuttingFrame(Bound face, Bound host) {
        RectInt a = face.frame(), b = host.frame();
        boolean left = face.part() == RoofConfig.Part.LEFT;
        boolean ridgeX = face.profile().ridgeAxis() == RoofConfig.RidgeAxis.X;
        if (face.offset() < host.offset() && face.profile().ridgeAxis() == host.profile().ridgeAxis()) {
            if (!ridgeX && a.z0() >= b.z0() && a.z1() <= b.z1() && a.width() > 1) {
                if (left && a.x1() - 1 == b.x0()) return new RectInt(a.x0(), a.x1() - 1, a.z0(), a.z1());
                if (!left && a.x0() == b.x1() - 1) return new RectInt(a.x0() + 1, a.x1(), a.z0(), a.z1());
            }
            if (ridgeX && a.x0() >= b.x0() && a.x1() <= b.x1() && a.height() > 1) {
                if (left && a.z1() - 1 == b.z0()) return new RectInt(a.x0(), a.x1(), a.z0(), a.z1() - 1);
                if (!left && a.z0() == b.z1() - 1) return new RectInt(a.x0(), a.x1(), a.z0() + 1, a.z1());
            }
        }
        throw roofFailure(face.id(), "high edge must share one complete wall with higher piece '"
                + host.id() + "' on the same axis");
    }

    private static void verifyHighEdge(Bound face, Bound host, RoofPlan.Authored surface, int hostBaseY) {
        RectInt frame = surface.frame();
        boolean xRidge = face.profile().ridgeAxis() == RoofConfig.RidgeAxis.X;
        boolean left = face.part() == RoofConfig.Part.LEFT;
        int boundary = xRidge ? (left ? frame.z1() - 1 : frame.z0()) : (left ? frame.x1() - 1 : frame.x0());
        surface.columns().forEach((column, cells) -> {
            int cross = xRidge ? column.z() : column.x();
            if (left ? cross > boundary : cross < boundary) {
                throw roofFailure(face.id(), "has an overhang through the adjoining wall at " + column);
            }
            if (cross == boundary && cells.stream().anyMatch(cell -> cell.y() >= hostBaseY)) {
                throw roofFailure(face.id(), "high edge rises past the wall of '" + host.id() + "' at " + column);
            }
        });
    }

    private static PlanValidationException roofFailure(String id, String message) {
        return new PlanValidationException("roof_rooms", "room roof '" + id + "': " + message);
    }

    private static RoofPlan generateSection(RoofConfig config, RoofRequest request) {
        List<RoomPlan> halls = request.rooms().stream()
                .filter(room -> room.spec().type().isProgramRoom() && !room.spec().type().isAnnex())
                .toList();
        if (halls.size() != 1) {
            throw new PlanValidationException("roof_section",
                    "section roof currently requires exactly one hall room, got " + halls.size());
        }
        RoomPlan hall = halls.getFirst();
        if (hall.cells().size() != hall.bounds().orElseThrow().area()) {
            throw new PlanValidationException("roof_section",
                    "section roof currently requires a rectangular hall");
        }
        RoofPlan.RidgeAxis axis = RoofPlan.RidgeAxis.valueOf(config.ridgeAxis().name());
        return RoofGenerator.generateSection(hall.projectionCube(), config.section(),
                axis, request.wallTopY());
    }

    private static RoofGenerator.Shape shape(RoofConfig config) {
        RoofPlan.RidgeAxis axis = config.ridgeAxis() == null ? null
                : RoofPlan.RidgeAxis.valueOf(config.ridgeAxis().name());
        return new RoofGenerator.Shape(1.0, axis);
    }

    private RoofCatalog() {
    }

    public static RoofPlan generate(RoofConfig config, RoofRequest request) {
        Objects.requireNonNull(config, "config");
        Implementation implementation = IMPLEMENTATIONS.get(config.kind());
        if (implementation == null) {
            throw new IllegalArgumentException("unknown roof kind: " + config.kind());
        }
        return implementation.generate(config, request);
    }

    public static boolean supports(String kind) {
        return IMPLEMENTATIONS.containsKey(kind);
    }

    public static java.util.Set<String> kinds() {
        return IMPLEMENTATIONS.keySet();
    }
}
