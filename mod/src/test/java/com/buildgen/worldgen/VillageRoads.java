package com.buildgen.worldgen;

import static com.buildgen.worldgen.VillageLayout.move;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.GridPos;
import java.util.*;
import net.minecraft.core.Direction;

/** 回归夹具的方块级 A*，不参与节点规划。 */
final class VillageRoads {
    private record State(GridPos p, Direction dir, int flat) {}
    private record Step(State state, int cost, int estimate, Step previous, int serial) {}
    private final PredictionGrid grid;
    private final RectInt bounds;
    private final Map<Long,Integer> heights = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>();
    private final Set<Long> taken = new it.unimi.dsi.fastutil.longs.LongOpenHashSet(), stairs = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
    private final Map<Long,GridPos> streets = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>();
    private final Map<Long,Integer> distances = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>();
    private List<GridPos> sockets;
    int expanded, limited;

    VillageRoads(PredictionGrid grid,RectInt bounds) { this.grid=grid; this.bounds=bounds; }
    private static long key(GridPos p) { return CellSet.columnKey(p.x(),p.z()); }
    int height(int x,int z) {
        if (!bounds.contains(x,z)) return Integer.MIN_VALUE;
        return heights.computeIfAbsent(CellSet.columnKey(x,z),k -> {
            var h=grid.at(x,z);
            return grid.land(x,z,h) ? h.groundY() : Integer.MIN_VALUE;
        });
    }
    boolean land(int x,int z) { return height(x,z)!=Integer.MIN_VALUE; }
    boolean free(GridPos p) { return land(p.x(),p.z()) && !taken.contains(key(p)) && !streets.containsKey(key(p)); }
    void reserve(RectInt r) {
        sockets=null;
        distances.clear();
        for (int x=r.x0(); x<r.x1(); x++) for (int z=r.z0(); z<r.z1(); z++) taken.add(CellSet.columnKey(x,z));
    }
    boolean clear(RectInt r) {
        for (int x=r.x0(); x<r.x1(); x++) for (int z=r.z0(); z<r.z1(); z++) {
            long k=CellSet.columnKey(x,z);
            if (taken.contains(k) || streets.containsKey(k)) return false;
        }
        return true;
    }
    void protect(List<GridPos> lane) {
        sockets=null;
        distances.clear();
        for (var p : lane.subList(0,lane.size()-1)) {
            taken.add(key(p));
            for (var d : VillageLayout.DIRECTIONS) taken.add(key(move(p,d,1)));
        }
    }
    void publish(List<List<GridPos>> lanes) {
        sockets=null;
        distances.clear();
        for (var lane : lanes) {
            GridPos last=null;
            for (var p : lane) {
                streets.put(key(p),p);
                if (last!=null && last.y()!=p.y()) stairs.add(key(last.y()<p.y()?last:p));
                last=p;
            }
        }
    }
    // 接驳点必须至少有一个横断面能容纳三格路面；不把封在路中间的点当作最近目标。
    private List<GridPos> sockets() {
        if (sockets!=null) return sockets;
        sockets=new ArrayList<>();
        for (var p : streets.values()) {
            if (taken.contains(key(p)) || stairs.contains(key(p))) continue;
            for (var d : VillageLayout.DIRECTIONS) {
                var approach=move(p,d,1);
                if (free(approach) && crossClear(p,d,Set.of(),null) && crossClear(approach,d,Set.of(),null)) {
                    sockets.add(p);
                    break;
                }
            }
        }
        return sockets;
    }

    private final ArrayDeque<GridPos> frontier=new ArrayDeque<>();

    int distanceToNetwork(GridPos p) {
        // 从可用接点反向扩散，多个候选共享。只处理已知平面占用，坡度和转角仍交给带高度的 A*。
        if (distances.isEmpty()) {
            frontier.clear();
            for (var q : sockets()) { distances.put(key(q),0); frontier.add(q); }
        }
        long target=key(p);
        while (!frontier.isEmpty() && !distances.containsKey(target)) {
            var q=frontier.remove();
            int next=distances.get(key(q))+1;
            for (var d : VillageLayout.DIRECTIONS) {
                var r=move(q,d,1);
                if (!distances.containsKey(key(r)) && free(r)) {
                    distances.put(key(r),next);
                    frontier.add(r);
                }
            }
        }
        return distances.getOrDefault(target,bounds.width()+bounds.height());
    }

    boolean canStart(GridPos join,Direction outward,RectInt plot) {
        var start=move(join,outward,1);
        if (!crossClear(start,outward,Set.of(),plot)) return false;
        return streets.containsKey(key(start)) || crossClear(move(start,outward,1),outward,Set.of(),plot);
    }

    boolean onLevelStreet(GridPos end) {
        return end.equals(streets.get(key(end))) && !stairs.contains(key(end)) && !taken.contains(key(end));
    }

    // 门前已有可直接接入的平路时不再强制外伸一段新路。
    boolean direct(List<GridPos> lane) {
        var end=lane.getLast();
        if (!onLevelStreet(end)) return false;
        for (var p : lane.subList(0,lane.size()-1)) for (var d : VillageLayout.DIRECTIONS) {
            var q=move(p,d,1);
            if (!q.equals(end) && streets.containsKey(key(q))) return false;
        }
        return true;
    }

    // 入口前两步不能转向。优先对准同高的已有路口，避免最近点实际在房屋背面或楼梯上。
    int approachCost(GridPos join,Direction outward) {
        var forward=move(join,outward,3);
        int best=Integer.MAX_VALUE;
        for (var q : sockets()) {
            int dx=q.x()-forward.x(), dz=q.z()-forward.z();
            int ahead=dx*outward.getStepX()+dz*outward.getStepZ();
            int lateral=Math.abs(dx*outward.getStepZ()-dz*outward.getStepX());
            int distance=Math.abs(dx)+Math.abs(dz);
            int grade=Math.abs(q.y()-join.y());
            int turns=ahead<0 ? 2 : lateral==0 ? 0 : 1;
            best=Math.min(best,distance+turns*4+Math.max(0,grade-distance)*4);
        }
        return best==Integer.MAX_VALUE ? bounds.width()+bounds.height() : best;
    }

    List<List<GridPos>> connect(List<GridPos> entry,Direction outward,RectInt plot,boolean node) {
        var forbidden = new HashSet<Long>();
        for (var p : entry.subList(0,entry.size()-1)) {
            forbidden.add(key(p));
            for (var d : VillageLayout.DIRECTIONS) {
                long k=key(move(p,d,1));
                if (streets.containsKey(k)) return List.of();
                forbidden.add(k);
            }
        }
        var join=entry.getLast();
        forbidden.remove(key(join));
        var start=move(join,outward,1);
        if (!crossClear(start,outward,forbidden,plot)) return List.of();
        if (start.equals(streets.get(key(start)))) return List.of(List.of(join,start));
        var queue=new PriorityQueue<Step>(Comparator.comparingInt(Step::estimate)
                .thenComparing(Comparator.comparingInt(Step::cost).reversed()).thenComparingInt(Step::serial));
        var costs=new HashMap<State,Integer>();
        var initial=new State(start,outward,0);
        queue.add(new Step(initial,0,0,null,0));
        costs.put(initial,0);
        int serial=0;
        for (int budget=0; budget<2048 && !queue.isEmpty(); budget++) {
            var current=queue.remove();
            var s=current.state;
            if (costs.get(s)!=current.cost) continue;
            expanded++;
            var p=s.p;
            if (s.flat>=1 && p.equals(streets.get(key(p))) && !stairs.contains(key(p))) {
                var route=widen(current,join,plot,forbidden,node);
                if (!route.isEmpty()) return route;
                continue;
            }
            for (var dir : VillageLayout.DIRECTIONS) {
                boolean turn=dir!=s.dir;
                if (dir==s.dir.getOpposite() || turn && s.flat<2) continue;
                var q=move(p,dir,1);
                if (!land(q.x(),q.z()) || taken.contains(key(q)) || plot.contains(q.x(),q.z()) || forbidden.contains(key(q))) continue;
                int h=height(q.x(),q.z());
                for (int dy=-1; dy<=1; dy++) {
                    if (dy!=0 && (turn || s.flat<0 || current.previous==null)) continue;
                    var next=q.offset(0,dy,0);
                    if (Math.abs(next.y()-h)>Math.max(6,Math.abs(start.y()-height(start.x(),start.z()))) && !streets.containsKey(key(next))) continue;
                    if (!crossClear(next,dir,forbidden,plot)) continue;
                    int flat=turn ? -1 : dy!=0 ? 0 : Math.min(4,s.flat+1);
                    var state=new State(next,dir,flat);
                    int cost=current.cost+10+(turn?9+5*(4-s.flat):0)+Math.abs(h-next.y())*2+Math.abs(dy);
                    if (flat>=1 && next.equals(streets.get(key(next)))) {
                        for (var side : VillageLayout.DIRECTIONS) {
                            var r=move(next,side,1);
                            if (!r.equals(streets.get(key(r))) || stairs.contains(key(r))) cost+=3;
                        }
                    }
                    if (cost>=costs.getOrDefault(state,Integer.MAX_VALUE)) continue;
                    costs.put(state,cost);
                    // 加权 A* 用固定出队预算优先接通，最终仍须通过拓宽校验，不承诺最短路。
                    queue.add(new Step(state,cost,cost+14*distanceToNetwork(next),current,++serial));
                }
            }
        }
        if (!queue.isEmpty()) limited++;
        return List.of();
    }

    private boolean crossClear(GridPos p,Direction dir,Set<Long> forbidden,RectInt box) {
        for (int i=-1; i<=1; i++) {
            var q=move(p,dir.getClockWise(),i);
            long k=key(q);
            if (!land(q.x(),q.z()) || taken.contains(k) || box!=null && box.contains(q.x(),q.z()) || forbidden.contains(k)
                    || stairs.contains(k) || streets.containsKey(k) && !streets.get(k).equals(q)) return false;
        }
        return true;
    }

    private List<List<GridPos>> widen(Step end,GridPos join,RectInt plot,Set<Long> forbidden,boolean node) {
        var path=new ArrayList<GridPos>();
        for (var step=end; step!=null; step=step.previous) path.add(step.state.p);
        Collections.reverse(path);
        var lanes=new ArrayList<List<GridPos>>();
        var used=new HashMap<Long,GridPos>();
        var rises=new HashMap<Long,Direction>();
        for (int i=0; i<path.size()-1;) {
            var dir=direction(path.get(i),path.get(i+1));
            int j=i+1;
            while (j+1<path.size() && direction(path.get(j),path.get(j+1))==dir) j++;
            for (int offset=-1; offset<=1; offset++) {
                var lane=new ArrayList<GridPos>();
                for (int t=i; t<=j; t++) lane.add(move(path.get(t),dir.getClockWise(),offset));
                if (j<path.size()-1) lane.add(move(lane.getLast(),dir,1));
                if (i>0) lane.addFirst(move(lane.getFirst(),dir,-1));
                lanes.add(lane);
            }
            i=j;
        }
        lanes.add(List.of(join,path.getFirst()));
        for (var lane : lanes) {
            GridPos last=null;
            for (var q : lane) {
                long k=key(q);
                if (!land(q.x(),q.z()) || forbidden.contains(k) || taken.contains(k) || stairs.contains(k)
                        || plot.contains(q.x(),q.z()) && !(node && q.equals(join))) return List.of();
                var old=used.putIfAbsent(k,q);
                if (old!=null && !old.equals(q) || streets.containsKey(k) && !streets.get(k).equals(q)) return List.of();
                if (last!=null && last.y()!=q.y()) {
                    var low=last.y()<q.y()?last:q;
                    var facing=direction(low,low==last?q:last);
                    var prior=rises.putIfAbsent(key(low),facing);
                    if (prior!=null && prior!=facing || streets.containsKey(key(low))) return List.of();
                }
                last=q;
            }
        }
        for (var q : used.values()) for (var dir : VillageLayout.DIRECTIONS) {
            long k=key(move(q,dir,1));
            var neighbor=used.getOrDefault(k,streets.get(k));
            if (neighbor!=null && Math.abs(neighbor.y()-q.y())>1) return List.of();
        }
        return lanes;
    }

    private static Direction direction(GridPos a,GridPos b) {
        return Direction.fromDelta(b.x()-a.x(),0,b.z()-a.z());
    }
}
