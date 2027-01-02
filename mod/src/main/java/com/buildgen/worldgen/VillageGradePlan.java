package com.buildgen.worldgen;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.Side;
import com.buildgen.plan.BuildingSite;
import com.buildgen.plan.GridPos;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.IdentityHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.world.level.ChunkPos;

/** 以行走首格 Y 约束地形。过渡场只插值非核心列，门槛与路面保留各自的标高。 */
public final class VillageGradePlan {
    static final int DEFAULT_RADIUS = 24;
    private final Long2ObjectOpenHashMap<Integer> targets;
    private final it.unimi.dsi.fastutil.longs.LongSet roads;
    private final List<CellSet> foundations;

    private VillageGradePlan(Long2ObjectOpenHashMap<Integer> targets, Set<Long> streets, Set<Long> branches,
                             List<CellSet> foundations) {
        this.foundations = foundations;
        // X/Z 在相邻格经常有相同的 Long.hashCode，保留独立快照并使用混合全部 64 位的键表。
        this.targets = targets.clone();
        roads = new it.unimi.dsi.fastutil.longs.LongOpenHashSet(streets);
        roads.addAll(branches);
    }

    /** 原版密度的首空格在实际路面方块之上，半砖与楼梯也不例外。 */
    public static VillageGradePlan roads(RoadNetwork.Result network) {
        return works(network,List.of(),Map.of());
    }

    static VillageGradePlan works(RoadNetwork.Result network, List<BuildingSite> sites, Map<CellSet.Cell,Integer> surfaces) {
        return works(network,sites,List.of(),surfaces);
    }

    static VillageGradePlan works(RoadNetwork.Result network, List<BuildingSite> sites, List<BuildingSite> publicSites,
                                  Map<CellSet.Cell,Integer> surfaces) {
        requireCompleteRoads(network);
        var targets = new Long2ObjectOpenHashMap<Integer>(network.tiles().size());
        var occupied = new HashSet<Long>();
        var entries = CellSet.of();
        for (var site : sites) {
            registerBuilding(targets,occupied,site);
            entries = entries.union(site.landing().union(site.approach()).difference(site.foundation()));
        }
        var streets = new HashSet<Long>();
        for (var e : network.tiles().entrySet()) {
            var c = e.getKey(); var tile = e.getValue();
            long key = CellSet.columnKey(c.x(),c.z());
            int y = tile.blockY()+1;
            if (occupied.contains(key) && (!entries.contains(c.x(),c.z())
                    || tile.surface()!=RoadProfile.Surface.FULL || !Integer.valueOf(y).equals(targets.get(key))))
                throw new IllegalArgumentException("Road overlaps building or conflicts with entrance grade: " + c);
            targets.put(key,Integer.valueOf(y));
            streets.add(key);
        }
        var publicFoundation=CellSet.builder();
        for (var site : publicSites) {
            for (var c : site.projection().union(site.foundation())) {
                long key = CellSet.columnKey(c.x(),c.z());
                if (streets.contains(key) || !occupied.add(key))
                    throw new IllegalArgumentException("Public site overlaps other works: " + c);
            }
            for (var c : site.foundation()) targets.put(CellSet.columnKey(c.x(),c.z()),Integer.valueOf(site.groundY()));
            for (var rect : site.foundation().rectangles()) publicFoundation.add(rect);
        }
        var publicGround=publicFoundation.build();
        surfaces.forEach((c,y) -> {
            long key = CellSet.columnKey(c.x(),c.z());
            var prior=targets.get(key);
            if (prior!=null ? !publicGround.contains(c.x(),c.z()) || !prior.equals(y) : occupied.contains(key))
                throw new IllegalArgumentException("Surface overlaps other works: " + c);
            targets.put(key,y);
        });
        var foundations = java.util.stream.Stream.concat(sites.stream(),publicSites.stream()).map(BuildingSite::foundation).toList();
        return new VillageGradePlan(targets,streets,Set.of(),foundations);
    }

    static void requireCompleteRoads(RoadNetwork.Result network) {
        if (!network.issues().isEmpty()) throw new IllegalArgumentException("Unbuildable road network: " + network.issues());
    }

    private static void registerBuilding(Long2ObjectOpenHashMap<Integer> targets, Set<Long> reserved, BuildingSite site) {
        if (!site.obstructions().isEmpty()) throw new IllegalArgumentException("Obstructed entrance: " + site.obstructions());
        var land = site.foundation().union(site.landing()).union(site.approach());
        var occupied = land.union(site.projection());
        for (var c : occupied) {
            long key = CellSet.columnKey(c.x(),c.z());
            if (targets.containsKey(key) || reserved.contains(key)) throw new IllegalArgumentException("Occupied plot: " + c);
        }
        for (var c : occupied) reserved.add(CellSet.columnKey(c.x(),c.z()));
        for (var c : land) targets.put(CellSet.columnKey(c.x(),c.z()),Integer.valueOf(site.groundY()));
    }

    public static final class Builder {
        private final Long2ObjectOpenHashMap<Integer> targets = new Long2ObjectOpenHashMap<>();
        private final Set<Long> streets = new HashSet<>();
        private final Set<Long> privatePaths = new HashSet<>();
        private final Set<Long> reserved = new HashSet<>();
        private final IdentityHashMap<BuildingSite,Boolean> connected = new IdentityHashMap<>();

        public Builder building(BuildingSite site) {
            registerBuilding(targets,reserved,site);
            connected.put(site,false);
            return this;
        }

        /** 广场内部通行列只约束高度，不生成路面方块，不可作为私人接街点。 */
        Builder squareWalk(BuildingSite square,Set<GridPos> walk) {
            if (!Boolean.FALSE.equals(connected.get(square))) throw new IllegalArgumentException("Missing square");
            for (var p : walk) {
                if (p.y()!=square.groundY()) throw new IllegalArgumentException("Off grade square");
                long key = CellSet.columnKey(p.x(),p.z());
                reserved.add(key);
                targets.put(key,Integer.valueOf(p.y()));
            }
            return this;
        }

        /** 节点入口与公共步道共用首格，保留其余蓝图投影的避让约束。 */
        Builder nodeLink(BuildingSite site,List<GridPos> lane) {
            var start = lane.getFirst();
            var end = lane.getLast();
            if (!Boolean.FALSE.equals(connected.get(site)) || lane.size()<2 || !site.approach().contains(start.x(),start.z())
                    || site.landing().contains(start.x(),start.z()) || start.y()!=site.groundY()
                    || !streets.contains(CellSet.columnKey(end.x(),end.z()))) throw new IllegalArgumentException("Invalid node link");
            validate(lane);
            road(lane.subList(1,lane.size()));
            streets.add(CellSet.columnKey(start.x(),start.z()));
            connected.put(site,true);
            return this;
        }

        /** 已选直街的独立支路：从平台外第一格到街边，末端与街道共享标高。 */
        public Builder branch(BuildingSite site, List<GridPos> lane, GridPos junction) {
            if (!Boolean.FALSE.equals(connected.get(site))) throw new IllegalArgumentException("Missing or connected plot");
            if (lane.size() < 2 || !lane.getLast().equals(junction)) throw new IllegalArgumentException("Missing junction");
            var start = lane.getFirst();
            if (!site.approach().contains(start.x(),start.z()) || site.landing().contains(start.x(),start.z())
                    || start.y() != site.groundY()) throw new IllegalArgumentException("Branch must leave the porch");
            if (!streets.contains(CellSet.columnKey(junction.x(),junction.z()))) throw new IllegalArgumentException("No matching street");
            for (int i = 0; i < lane.size()-1; i++) {
                GridPos p = lane.get(i);
                long key = CellSet.columnKey(p.x(),p.z());
                if (i > 0 && (targets.containsKey(key) || reserved.contains(key))) throw new IllegalArgumentException("Through route: " + p);
                for (Side side : Side.values()) {
                    int x = p.x()+side.dx(), z = p.z()+side.dz();
                    long adjacent = CellSet.columnKey(x,z);
                    if (privatePaths.contains(adjacent) || (streets.contains(adjacent) && (x != junction.x() || z != junction.z())))
                        throw new IllegalArgumentException("Extra street connection: " + p);
                }
            }
            validate(lane);
            for (var p : lane.subList(0,lane.size()-1)) {
                long column = CellSet.columnKey(p.x(),p.z());
                privatePaths.add(column);
                targets.put(column,Integer.valueOf(p.y()));
            }
            connected.put(site,true);
            return this;
        }

        /** 先定公共路网再接支路，避免后铺的街道把入户路变成捷径。 */
        public Builder road(List<GridPos> lane) {
            if (!privatePaths.isEmpty()) throw new IllegalArgumentException("Street layout already fixed");
            validate(lane);
            for (var p : lane) {
                long key = CellSet.columnKey(p.x(),p.z());
                if (reserved.contains(key)) throw new IllegalArgumentException("Street crosses private plot: " + p);
                for (Side side : Side.values()) {
                    long adjacent = CellSet.columnKey(p.x()+side.dx(),p.z()+side.dz());
                    if (streets.contains(adjacent) && Math.abs((long) targets.get(adjacent) - p.y()) > 1)
                        throw new IllegalArgumentException("Street edge exceeds a stair step: " + p);
                }
            }
            for (var p : lane) {
                long key = CellSet.columnKey(p.x(),p.z());
                streets.add(key);
                targets.put(key,Integer.valueOf(p.y()));
            }
            return this;
        }

        private void validate(List<GridPos> lane) {
            if (lane.isEmpty()) throw new IllegalArgumentException("Empty road");
            var seen = new HashSet<Long>();
            GridPos last = null;
            for (var p : lane) {
                if (last != null && (Math.abs((long) p.x()-last.x()) + Math.abs((long) p.z()-last.z()) != 1
                        || Math.abs((long) p.y()-last.y()) > 1)) throw new IllegalArgumentException("Invalid road step: " + p);
                long key = CellSet.columnKey(p.x(),p.z());
                Integer prior = targets.get(key);
                if (!seen.add(key) || (prior != null && prior != p.y()))
                    throw new IllegalArgumentException("Conflicting grades at " + p);
                last = p;
            }
        }

        public VillageGradePlan build() {
            if (connected.containsValue(Boolean.FALSE)) throw new IllegalStateException("Unconnected plot");
            var foundations = connected.keySet().stream().map(BuildingSite::foundation).toList();
            return new VillageGradePlan(targets,streets,privatePaths,foundations);
        }
    }

    public Integer target(int x, int z) { return targets.get(CellSet.columnKey(x,z)); }
    public int size() { return targets.size(); }

    public Map<ChunkPos,TerrainGrade> compile() {
        var rings = new Long2IntOpenHashMap();
        for (var foundation : foundations) {
            for (var column : FoundationTaper.rings(foundation).long2IntEntrySet()) {
                long key = column.getLongKey();
                if (!roads.contains(key)) rings.put(key, column.getIntValue());
            }
        }
        return GradeField.compile(targets, roads, DEFAULT_RADIUS, TerrainGrade.OPEN_SKY, false, true, rings);
    }

    Map<ChunkPos,TerrainGrade> compile(int radius, int clearance, boolean merge, boolean narrowFill) {
        return GradeField.compile(targets,roads,radius,clearance,merge,narrowFill);
    }
}
