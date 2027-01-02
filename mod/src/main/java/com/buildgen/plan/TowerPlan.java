package com.buildgen.plan;

import com.buildgen.config.VerticalLayout;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Wall feet and their external approaches are reserved before optional aisles are fitted. */
record TowerPlan(VerticalLayout config, List<Site> sites, CellSet reserve) {
    enum Kind { WALL, ROOF, FLANK }
    record Site(Kind kind, String host, Side outside, RectInt frame) {
        RectInt crownBounds() { return frame.expand(1); }

        RectInt entranceCell(int towardHost) {
            int x = frame.x0() + 1 - outside.dx() * towardHost;
            int z = frame.z0() + 1 - outside.dz() * towardHost;
            return new RectInt(x, x + 1, z, z + 1);
        }
    }

    TowerPlan { sites = List.copyOf(sites); }

    static TowerPlan reserve(FloorPlan floor, VerticalLayout config, String entry, String primary, long seed, int step,
            com.buildgen.config.RoofConfig.RidgeAxis axis) {
        RoomPlan main = room(floor, primary), vestibule = room(floor, entry);
        RectInt front = main.projectionCube(), porch = vestibule.projectionCube();
        int mid = porch.x0() + porch.x1();
        int left = porch.x0() - 4;
        Site a = new Site(Kind.FLANK, primary, Side.NORTH, footprint(front, Side.NORTH, left));
        Site b = new Site(Kind.FLANK, primary, Side.NORTH, footprint(front, Side.NORTH, mid - left - 3));
        var sites = new ArrayList<Site>();
        CellSet occupied = CellSet.of();
        var available = new ArrayList<Site>();
        if (fits(floor, main, a, occupied)) available.add(a);
        if (fits(floor, main, b, occupied)) available.add(b);
        var possibleFlanks = config.flanks().subList(0, available.size() + 1);
        int count = possibleFlanks.stream().noneMatch(w -> w > 0) ? 0 : weighted(seed, "vertical.flanks", possibleFlanks);
        if (count == 1) {
            Site picked = available.get(Math.floorMod(SeedResolver.derive(seed, "vertical.flank.side"), available.size()));
            sites.add(picked);
            occupied = reserve(picked);
        } else if (count == 2) {
            sites.addAll(available);
            occupied = reserve(a).union(reserve(b));
        }
        var candidates = new ArrayList<Site>();
        if (config.wallWeight() > 0) for (RoomPlan host : floor.rooms()) {
            if (!config.hosts().contains(host.configRoomId())) continue;
            RectInt rect = host.projectionCube();
            for (Side side : Side.values()) {
                boolean lateral = side == Side.WEST || side == Side.EAST;
                int low = lateral ? rect.z0() : rect.x0(), high = lateral ? rect.z1() : rect.x1();
                for (int pos = low + 1; pos + 3 < high; pos++) {
                    Site candidate = new Site(Kind.WALL, host.configRoomId(), side, footprint(rect, side, pos));
                    if (fits(floor, host, candidate, occupied)) candidates.add(candidate);
                }
            }
        }
        int mode = weighted(seed, "vertical.mode", List.of(candidates.isEmpty() ? 0 : config.wallWeight(), config.roofWeight()));
        if (mode == 0) {
            candidates.sort(Comparator.comparingInt(site -> distanceFromMidpoint(site, room(floor, site.host()).projectionCube())));
            int best = distanceFromMidpoint(candidates.getFirst(), room(floor, candidates.getFirst().host()).projectionCube());
            var central = candidates.stream().filter(site -> distanceFromMidpoint(site, room(floor, site.host()).projectionCube()) == best).toList();
            Site picked = central.get(Math.floorMod(SeedResolver.derive(seed, "vertical.wall"), central.size()));
            sites.add(picked);
            occupied = occupied.union(reserve(picked));
        } else {
            var eligible = floor.rooms().stream().filter(r -> primary.equals(r.configRoomId()))
                    .filter(r -> r.bounds().orElseThrow().width() >= 3 && r.bounds().orElseThrow().height() >= 3).toList();
            if (eligible.isEmpty()) throw fail("no room has a 3×3 roof support footprint");
            var host = eligible.get(Math.floorMod(SeedResolver.derive(seed, "vertical.roof"), eligible.size()));
            var r = host.bounds().orElseThrow();
            int x = r.x0() + (r.width() - 3) / 2, z = r.z0() + (r.height() - 3) / 2;
            if (step >= 4 && axis != null) {
                boolean zAxis = axis == com.buildgen.config.RoofConfig.RidgeAxis.Z;
                int span = zAxis ? r.height() : r.width();
                int bays = (span + 1) / step;
                if (bays > 0) {
                    int index = (bays - 1) / 2;
                    if ((bays & 1) == 0) index += Math.floorMod(SeedResolver.derive(seed, "vertical.roof.middle_bay"), 2);
                    int start = (zAxis ? r.z0() : r.x0()) - 1 + index * step + step / 2 - 1;
                    if (zAxis) z = start; else x = start;
                }
            }
            sites.add(new Site(Kind.ROOF, host.configRoomId(), Side.NORTH, new RectInt(x, x + 3, z, z + 3)));
        }
        return new TowerPlan(config, sites, occupied);
    }

    private static int distanceFromMidpoint(Site site, RectInt r) {
        return site.outside().dx() == 0 ? Math.abs(site.frame().x0() + site.frame().x1() - r.x0() - r.x1())
                : Math.abs(site.frame().z0() + site.frame().z1() - r.z0() - r.z1());
    }

    static RectInt footprint(RectInt r, Side side, int along) {
        return switch (side) {
            case NORTH -> new RectInt(along, along + 3, r.z0() - 3, r.z0());
            case SOUTH -> new RectInt(along, along + 3, r.z1(), r.z1() + 3);
            case WEST -> new RectInt(r.x0() - 3, r.x0(), along, along + 3);
            case EAST -> new RectInt(r.x1(), r.x1() + 3, along, along + 3);
        };
    }

    private static CellSet reserve(Site s) {
        RectInt r = s.frame();
        return CellSet.of(switch (s.outside()) {
            case NORTH -> new RectInt(r.x0(), r.x1(), r.z0() - 1, r.z1());
            case SOUTH -> new RectInt(r.x0(), r.x1(), r.z0(), r.z1() + 1);
            case WEST -> new RectInt(r.x0() - 1, r.x1(), r.z0(), r.z1());
            case EAST -> new RectInt(r.x0(), r.x1() + 1, r.z0(), r.z1());
        });
    }

    private static boolean fits(FloorPlan floor, RoomPlan host, Site s, CellSet occupied) {
        RectInt candidate = s.frame(), parent = host.projectionCube();
        boolean lateral = s.outside().dx() != 0;
        if (lateral ? candidate.z0() <= parent.z0() || candidate.z1() >= parent.z1()
                : candidate.x0() <= parent.x0() || candidate.x1() >= parent.x1()) return false;
        CellSet patch = reserve(s);
        return patch.difference(floor.allowedFootprint()).isEmpty()
                && patch.intersection(floor.protectedCells().union(occupied)).isEmpty()
                && floor.rooms().stream().allMatch(room -> patch.intersection(CellSet.of(room.projectionCube())).isEmpty());
    }

    private static RoomPlan room(FloorPlan floor, String id) {
        return floor.rooms().stream().filter(room -> room.configRoomId().equals(id)).findFirst().orElseThrow();
    }

    private static int weighted(long seed, String stream, List<Integer> weights) {
        long total = weights.stream().mapToLong(Integer::longValue).sum();
        if (total == 0) throw fail("no feasible site for " + stream);
        long roll = Math.floorMod(SeedResolver.derive(seed, stream), total);
        for (int i = 0; i < weights.size(); i++) {
            roll -= weights.get(i);
            if (roll < 0) return i;
        }
        throw new IllegalStateException("uncovered tower roll");
    }

    static PlanValidationException fail(String message) { return new PlanValidationException("vertical", "layout.vertical " + message); }
}
