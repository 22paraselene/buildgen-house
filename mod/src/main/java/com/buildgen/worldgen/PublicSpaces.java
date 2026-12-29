package com.buildgen.worldgen;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.CellSet.Cell;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.BuildingSite;
import com.buildgen.plan.GridPos;
import com.buildgen.plan.PublicRoom;
import com.buildgen.plan.WorldIntent;
import com.buildgen.world.HousePlacer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

/** Grafts compiled public-room features onto the road network, without drawing a perimeter street. */
public final class PublicSpaces {
    private static final String FEATURE = "plaza.feature";
    private static final int PLAZA_MIN_SPAN = 11;
    private static final int PLAZA_MAX_SPAN = 15;

    /** Y is the first standing row; feature intents take precedence over paving at Y-1 and above. */
    public record Layout(Map<Cell,Integer> paving, List<WorldIntent> features) {
        public Layout { paving=Map.copyOf(paving); features=List.copyOf(features); }
    }

    private PublicSpaces() {}

    public static Layout plan(VillageSkeleton.Plan plan, RoadNetwork.Result network) {
        var protectedColumns=CellSet.of();
        for (var plot:plan.plots()) if (!isPublic(plot)) {
            var site=plot.site();
            protectedColumns=protectedColumns.union(site.projection()).union(site.foundation())
                    .union(site.landing()).union(site.approach());
        }
        var paving=new LinkedHashMap<Cell,Integer>();
        var features=new ArrayList<WorldIntent>();
        for (var plot:plan.plots()) if (isPublic(plot)) {
            var site=plot.site();
            var at=plot.request().role()==VillageSkeleton.Role.CENTER ? plot.access() : plot.exit();
            var tile=network.tiles().get(cell(at));
            if (!flat(tile,at.y())) throw new IllegalArgumentException("Missing public road landing: "+at);
            var bounds=CellSet.of(plot.bounds());
            var roads=select(CellSet.of(plot.bounds().expand(1)),network.tiles()::containsKey);
            var flatRoads=select(roads,c -> flat(network.tiles().get(c),at.y()));
            var free=bounds.difference(roads).difference(protectedColumns).difference(select(bounds,paving::containsKey));
            var room=site.foundation().union(site.projection()).union(site.landing()).union(site.approach()).union(site.opening());
            var entry=site.approach().union(site.landing()).union(site.opening());
            var original=core(plot.request().id(),site);
            boolean meeting=plot.request().id().equals("meeting_point");
            var allowed=meeting ? free : room.intersection(free);
            var plaza=meeting ? plazaFrame(plot.bounds(),cell(at)) : CellSet.of();
            var court=meeting ? meetingCourt(original,allowed,entry,flatRoads,plaza,at,site.groundY())
                    : place(original,allowed,entry,flatRoads,at,site.groundY());
            if (court==null) throw new IllegalArgumentException("Public feature and road landing do not fit: "
                    +plot.request().id()+" at "+at);
            var openCenter=unit(cell(at)).expand(2);
            var edge=meeting ? plaza.ring4() : court.paving().ring4();
            var bench=seat(plot,court,meeting ? court.paving() : allowed,entry,flatRoads,edge,
                    meeting ? openCenter : null,at.y());
            for (var c:court.paving().union(columns(bench.blocks(),b -> true))) paving.put(c,at.y());
            features.addAll(court.blocks());
            features.addAll(bench.blocks());
            if (meeting) features.addAll(edgeLamp(site,original,court,bench,entry,edge,openCenter,at.y()));
        }
        return new Layout(paving,features);
    }

    private record Court(CellSet paving, CellSet walk, List<WorldIntent> blocks) {}

    private static CellSet plazaFrame(RectInt bounds, Cell center) {
        int width=Math.min(PLAZA_MAX_SPAN,bounds.width());
        int depth=Math.min(PLAZA_MAX_SPAN,bounds.height());
        int x=Math.clamp(center.x()-width/2,bounds.x0(),bounds.x1()-width);
        int z=Math.clamp(center.z()-depth/2,bounds.z0(),bounds.z1()-depth);
        var frame=CellSet.of(new RectInt(x,x+width,z,z+depth));
        if (width<PLAZA_MIN_SPAN || depth<PLAZA_MIN_SPAN) return frame;
        return select(frame,c -> Math.min(c.x()-x,x+width-1-c.x())+Math.min(c.z()-z,z+depth-1-c.z())>=2);
    }

    private static Court meetingCourt(List<WorldIntent> original, CellSet allowed, CellSet entry, CellSet roads,
                                      CellSet frame, GridPos at, int sourceY) {
        var anchor=cell(at);
        // Only actual same-height road cells can connect the paved portions on opposite sides of a street.
        var area=allowed.union(roads).intersection(frame);
        if (!has(area,anchor)) return null;
        var connected=area.floodFill4(anchor.x(),anchor.z());
        var paving=connected.difference(roads);
        var edge=frame.ring4();
        var openCenter=CellSet.of(unit(anchor).expand(2));
        var fixtures=paving.difference(entry).difference(openCenter);
        var beamEnds=edge.intersection(allowed).difference(entry).difference(openCenter);
        var upperSpace=fixtures.union(beamEnds);
        var bell=original.stream().filter(PublicSpaces::bell).findFirst().orElseThrow();
        var compact=original.stream().filter(b -> cell(b.pos()).equals(cell(bell.pos()))
                && b.pos().y()<=bell.pos().y()).toList();
        var candidates=new ArrayList<Cell>();
        for (var c:fixtures) candidates.add(c);
        candidates.sort(Comparator.comparingInt((Cell c) -> nearest(c,edge))
                .thenComparing(Comparator.comparingInt((Cell c) -> distance(c,anchor)).reversed()));
        var origin=cell(bell.pos());
        // 两端仅有高位挑梁时，可收至两根立柱；保留钟、梁、双灯和原有承托。
        var feetBounds=columns(original,b->b.pos().y()<sourceY+2).bounds().orElseThrow();
        var flush=original.stream().filter(b->feetBounds.contains(b.pos().x(),b.pos().z())).toList();
        for (int variant=0;variant<5;variant++) {
            var module=switch (variant) {
                case 0 -> original;
                case 1 -> quarterTurn(original,origin);
                case 2 -> flush;
                case 3 -> quarterTurn(flush,origin);
                default -> compact;
            };
            var feet=columns(module,b -> b.pos().y()<sourceY+2);
            var upper=columns(module,b -> b.pos().y()>=sourceY+2);
            for (var c:candidates) {
                int dx=c.x()-origin.x(), dz=c.z()-origin.z();
                var base=shift(feet,dx,dz);
                var canopy=shift(upper,dx,dz);
                if (!base.difference(fixtures).isEmpty() || !canopy.difference(upperSpace).isEmpty()) continue;
                var overhang=canopy.difference(paving);
                if (!overhang.difference(base.ring4()).isEmpty()) continue;
                var blocks=move(module,dx,at.y()-sourceY,dz);
                var walk=connected.union(overhang).difference(obstructions(blocks,at.y()));
                if (walk.isConnected() && !walk.intersection(bellAccess(blocks)).isEmpty()) {
                    // VillageBlocks requires a reserved surface column even for a feature above standing clearance.
                    return new Court(paving.union(overhang),walk,blocks);
                }
            }
        }
        return null;
    }

    private static List<WorldIntent> quarterTurn(List<WorldIntent> original, Cell pivot) {
        return original.stream().map(b -> {
            var pos=b.pos();
            var rotated=HousePlacer.toBlockState(b.state()).rotate(Rotation.CLOCKWISE_90);
            var props=new LinkedHashMap<String,String>();
            for (var property:rotated.getProperties()) props.put(property.getName(),value(rotated,property));
            return new WorldIntent(new GridPos(pivot.x()-(pos.z()-pivot.z()),pos.y(),pivot.z()+(pos.x()-pivot.x())),
                    BlockSpec.with(b.state().id(),props),b.owner(),b.priority(),b.onlyIfReplaceable());
        }).toList();
    }

    private static <T extends Comparable<T>> String value(BlockState state, Property<T> property) {
        return property.getName(state.getValue(property));
    }

    private static Court place(List<WorldIntent> original, CellSet allowed, CellSet entry, CellSet roads,
                               GridPos at, int sourceY) {
        var footprint=columns(original,b -> true);
        var extent=footprint.bounds().orElseGet(() -> unit(cell(at)));
        var origin=middle(extent);
        var anchors=new ArrayList<Cell>();
        if (original.isEmpty()) anchors.add(origin);
        else for (var c:allowed) anchors.add(c);
        anchors.sort(Comparator.comparingInt(c -> distance(c,origin)));
        var ports=roads.ring4();
        for (var c:anchors) {
            int dx=c.x()-origin.x(),dz=c.z()-origin.z();
            var occupied=shift(footprint,dx,dz);
            if (!occupied.difference(allowed).isEmpty() || !occupied.intersection(entry).isEmpty()) continue;
            var blocks=move(original,dx,at.y()-sourceY,dz);
            var blocked=obstructions(blocks,at.y());
            var bellAccess=bellAccess(blocks);
            var walk=allowed.difference(blocked);
            var local=walk.intersection(CellSet.of(extent.translate(dx,dz).expand(2)));
            var pieces=new ArrayList<>(local.components4());
            pieces.sort(Comparator.comparingInt(CellSet::size).reversed());
            for (var piece:pieces) {
                if (!occupied.isEmpty() && piece.intersection(blocked.ring4()).isEmpty()) continue;
                if (!bellAccess.isEmpty() && piece.intersection(bellAccess).isEmpty()) continue;
                var path=join(walk,piece,ports);
                if (path.isEmpty()) continue;
                var surface=piece.union(path);
                return new Court(surface.union(occupied),surface,blocks);
            }
        }
        return null;
    }

    private static List<WorldIntent> core(String id, BuildingSite site) {
        int y=site.groundY();
        var blocks=site.blocks().stream().filter(b -> b.owner().equals(FEATURE) && !b.state().equals(BlockSpec.AIR)).toList();
        CellSet footprint;
        switch (id) {
            case "meeting_point" -> {
                var bell=blocks.stream().filter(PublicSpaces::bell).findFirst().orElseThrow();
                var beam=columns(blocks,b -> b.pos().y()==bell.pos().y()+2);
                footprint=beam.components4().stream().filter(p -> has(p,cell(bell.pos()))).findFirst().orElseThrow();
            }
            case "fountain" -> {
                var water=columns(blocks,b -> b.pos().y()==y && b.state().id().equals("minecraft:water"));
                if (water.isEmpty()) throw new IllegalArgumentException("Fountain has no compiled water basin");
                // Each source keeps its full horizontal boundary and its authored floor below.
                footprint=water.dilate8();
            }
            case "garden" -> {
                var opening=middle(site.opening().bounds().orElseThrow());
                var trunk=blocks.stream().filter(b -> b.pos().y()==y+3 && "y".equals(b.state().properties().get("axis")))
                        .map(b -> cell(b.pos()))
                        .min(Comparator.comparingInt(c -> distance(c,opening))).orElseThrow();
                var upper=columns(blocks,b -> b.pos().y()>=y+2);
                // Restrict the crown to this garden tree rather than consuming the optional adjoining bower.
                var crown=upper.intersection(CellSet.of(unit(trunk).expand(3))).components4().stream()
                        .filter(p -> has(p,trunk)).findFirst().orElseThrow();
                var base=CellSet.of(unit(trunk)).dilate8();
                var core=blocks.stream().filter(b -> has(b.pos().y()<y+2 ? base : crown,cell(b.pos()))).toList();
                return supported(site,core,columns(core,b -> b.pos().y()==y));
            }
            default -> { return List.of(); }
        }
        var core=blocks.stream().filter(b -> has(footprint,cell(b.pos()))).toList();
        return supported(site,core,columns(core,b -> b.pos().y()==y));
    }

    private static List<WorldIntent> supported(BuildingSite site, List<WorldIntent> blocks, CellSet feet) {
        var result=new ArrayList<>(blocks);
        for (var b:site.blocks()) if (b.pos().y()==site.groundY()-1 && has(feet,cell(b.pos()))
                && !b.state().equals(BlockSpec.AIR)) result.add(b);
        return result;
    }

    private record Seat(List<WorldIntent> blocks, CellSet clearance) {}

    private static Seat seat(VillageSkeleton.Plot plot, Court court, CellSet allowed, CellSet entry,
                             CellSet roads, CellSet edge, RectInt openCenter, int y) {
        if (court.blocks().isEmpty()) return new Seat(List.of(),CellSet.of());
        var occupied=obstructions(court.blocks(),y);
        var accessArea=court.walk();
        var ports=roads.ring4().union(roads);
        var bellAccess=bellAccess(court.blocks()).intersection(accessArea);
        var usable=allowed.difference(occupied).difference(entry).difference(bellAccess);
        if (openCenter!=null) usable=usable.difference(CellSet.of(openCenter));
        var candidates=new ArrayList<Cell>();
        for (var c:accessArea.dilate4().intersection(usable)) candidates.add(c);
        var modules=PublicRoom.benches(plot.request().id(),plot.site().plan());
        var byEdge=Comparator.comparingInt((Cell c) -> nearest(c,edge));
        var byRoad=Comparator.comparingInt((Cell c) -> nearest(c,roads));
        candidates.sort(openCenter!=null ? byEdge.thenComparing(byRoad) : byRoad.thenComparing(byEdge));
        for (var c:candidates) for (var bench:modules) {
            var blocks=move(bench.blocks(),c.x(),y,c.z());
            var body=columns(blocks,b -> true);
            var clearance=shift(bench.clearance(),c.x(),c.z());
            var standing=shift(bench.access(),c.x(),c.z());
            if (!body.difference(usable).isEmpty()
                    || !clearance.intersection(occupied).isEmpty() || !standing.difference(accessArea).isEmpty()
                    || !standing.intersection(body).isEmpty()
                    || blocks.stream().anyMatch(b -> court.blocks().stream().anyMatch(a -> a.pos().equals(b.pos())))) continue;
            if (openCenter!=null) {
                var center=middle(openCenter);
                var front=bench.inward();
                if ((center.x()-c.x())*front.getStepX()+(center.z()-c.z())*front.getStepZ()<=0) continue;
            }
            var remaining=accessArea.difference(body);
            if (remaining.intersection(ports).isEmpty() || !remaining.isConnected()) continue;
            return new Seat(blocks,clearance);
        }
        return new Seat(List.of(),CellSet.of());
    }

    private static List<WorldIntent> edgeLamp(BuildingSite site, List<WorldIntent> bellFrame, Court court, Seat seat, CellSet entry,
                                               CellSet edge, RectInt openCenter, int y) {
        var bellColumns=columns(court.blocks(),b -> true);
        var seatColumns=columns(seat.blocks(),b -> true);
        var reserved=entry.union(bellAccess(court.blocks())).union(seat.clearance()).union(seatColumns)
                .union(bellColumns).union(CellSet.of(openCenter));
        var candidates=new ArrayList<Cell>();
        for (var c:court.paving().difference(reserved)) candidates.add(c);
        var fixtures=columns(court.blocks(),PublicSpaces::lantern).union(seatColumns);
        candidates.sort(Comparator.comparingInt((Cell c) -> nearest(c,edge))
                .thenComparing(Comparator.comparingInt((Cell c) -> nearest(c,fixtures)).reversed()));
        var source=site.blocks().stream().filter(b -> b.owner().equals(FEATURE)
                && !b.state().equals(BlockSpec.AIR) && !bellFrame.contains(b)).toList();
        var walk=court.walk().difference(seatColumns);
        for (var light:source) {
            if (!lantern(light) || !"false".equals(light.state().properties().get("hanging"))) continue;
            var origin=cell(light.pos());
            var post=source.stream().filter(b -> cell(b.pos()).equals(origin) && b.pos().y()<=light.pos().y()
                    && b.pos().y()>=site.groundY()).toList();
            // Only relocate a lamp with its complete stand, not the lantern of a multi-column fixture.
            if (post.size()!=light.pos().y()-site.groundY()+1 || post.size()<2) continue;
            for (var c:candidates) if (walk.difference(CellSet.of(unit(c))).isConnected()) {
                return move(post,c.x()-origin.x(),y-site.groundY(),c.z()-origin.z());
            }
        }
        return List.of();
    }

    /** Shortest connector inside the reserved plot, from any local court cell to a same-height road seam. */
    private static CellSet join(CellSet allowed, CellSet court, CellSet ports) {
        var queue=new ArrayDeque<Cell>();
        var previous=new HashMap<Cell,Cell>();
        for (var c:court) { queue.add(c); previous.put(c,null); }
        while (!queue.isEmpty()) {
            var c=queue.removeFirst();
            if (has(ports,c)) {
                var path=CellSet.builder();
                do { path.add(unit(c)); c=previous.get(c); } while (c!=null);
                return path.build();
            }
            for (var side:Side.values()) {
                var next=new Cell(c.x()+side.dx(),c.z()+side.dz());
                if (!has(allowed,next) || previous.containsKey(next)) continue;
                previous.put(next,c);
                queue.addLast(next);
            }
        }
        return CellSet.of();
    }

    private static boolean isPublic(VillageSkeleton.Plot plot) {
        return plot.request().role()==VillageSkeleton.Role.CENTER || plot.request().role()==VillageSkeleton.Role.PUBLIC;
    }

    private static boolean flat(RoadProfile.Tile tile, int y) {
        return tile!=null && tile.surface()==RoadProfile.Surface.FULL && tile.blockY()+1==y;
    }

    private static boolean bell(WorldIntent block) { return block.state().id().equals("minecraft:bell"); }

    private static boolean lantern(WorldIntent block) { return block.state().id().equals("minecraft:lantern"); }

    private static CellSet bellAccess(List<WorldIntent> blocks) {
        var stands=CellSet.builder();
        for (var b:blocks) if (bell(b)) {
            var facing=Direction.byName(b.state().properties().get("facing"));
            for (var dir:List.of(facing,facing.getOpposite())) {
                stands.add(unit(cell(b.pos().offset(dir.getStepX(),0,dir.getStepZ()))));
            }
        }
        return stands.build();
    }

    private static CellSet obstructions(List<WorldIntent> blocks, int y) {
        return columns(blocks,b -> b.pos().y()>=y && b.pos().y()<y+2);
    }

    private static CellSet columns(List<WorldIntent> blocks, Predicate<WorldIntent> include) {
        var out=CellSet.builder();
        for (var b:blocks) if (include.test(b)) out.add(unit(cell(b.pos())));
        return out.build();
    }

    private static CellSet select(CellSet cells, Predicate<Cell> include) {
        var out=CellSet.builder();
        for (var c:cells) if (include.test(c)) out.add(unit(c));
        return out.build();
    }

    private static CellSet shift(CellSet set, int dx, int dz) {
        var out=CellSet.builder();
        for (var rect:set.rectangles()) out.add(rect.translate(dx,dz));
        return out.build();
    }

    private static List<WorldIntent> move(List<WorldIntent> blocks, int dx, int dy, int dz) {
        return blocks.stream().map(b -> new WorldIntent(b.pos().offset(dx,dy,dz),b.state(),b.owner(),
                b.priority(),b.onlyIfReplaceable())).toList();
    }

    private static Cell cell(GridPos p) { return new Cell(p.x(),p.z()); }
    private static RectInt unit(Cell c) { return new RectInt(c.x(),c.x()+1,c.z(),c.z()+1); }
    private static boolean has(CellSet set, Cell c) { return set.contains(c.x(),c.z()); }
    private static Cell middle(RectInt r) { return new Cell(r.x0()+r.width()/2,r.z0()+r.height()/2); }
    private static int distance(Cell a, Cell b) { return Math.abs(a.x()-b.x())+Math.abs(a.z()-b.z()); }
    private static int nearest(Cell c, CellSet cells) {
        int best=Integer.MAX_VALUE;
        for (var other:cells) best=Math.min(best,distance(c,other));
        return best;
    }
}
