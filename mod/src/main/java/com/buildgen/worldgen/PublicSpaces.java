package com.buildgen.worldgen;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.CellSet.Cell;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.BuildingSite;
import com.buildgen.plan.GridPos;
import com.buildgen.plan.WorldIntent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.core.Direction;

/** Publishes public sites without rebuilding, rotating, or selectively replaying their contents. */
public final class PublicSpaces {
    /** Y is the first standing row; features are the complete compiled site payload. */
    public record Layout(Map<Cell,Integer> paving, List<WorldIntent> features) {
        public Layout { paving=Map.copyOf(paving); features=List.copyOf(features); }
    }

    static final class NoFit extends IllegalArgumentException {
        private NoFit(String id, GridPos at, String detail) {
            super("Public feature and road landing do not fit: "+id+" at "+at+detail);
        }
    }

    private PublicSpaces() {}

    public static Layout plan(VillageSkeleton.Plan plan, RoadNetwork.Result network) {
        var protectedColumns=protectedColumns(plan.plots());
        var paving=new LinkedHashMap<Cell,Integer>();
        var features=new ArrayList<WorldIntent>();
        for (var plot:plan.plots()) if (RoadRaster.publicPlot(plot.request().role())) {
            var court=court(plot,protectedColumns);
            court.validate(network);
            features.addAll(plot.site().blocks());
            court.floor.forEach(c -> paving.put(c,plot.site().groundY()));
        }
        return new Layout(paving,features);
    }

    static CellSet protectedColumns(List<VillageSkeleton.Plot> plots) {
        var out=CellSet.builder();
        for (var plot:plots) if (!RoadRaster.publicPlot(plot.request().role())) {
            var site=plot.site();
            for (var cells:List.of(site.projection(),site.foundation(),site.landing(),site.approach()))
                for (var c:cells) out.add(column(c.x(),c.z()));
        }
        return out.build();
    }

    static Court court(VillageSkeleton.Plot plot, CellSet protectedColumns) {
        var site=plot.site();
        var occupied=columns(site.blocks(),b -> !b.state().equals(BlockSpec.AIR) && b.pos().y()>=site.groundY()-1);
        var bell=plot.request().id().equals("meeting_point");
        var bells=bell?site.blocks().stream().filter(b -> b.state().id().equals("minecraft:bell")).toList():List.<WorldIntent>of();
        var operated=CellSet.builder();
        for (var block:bells) {
            var facing=Direction.byName(block.state().property("facing").orElse(""));
            if (facing==null || !facing.getAxis().isHorizontal()) continue;
            var p=block.pos();
            operated.add(column(p.x()+facing.getStepX(),p.z()+facing.getStepZ()));
            operated.add(column(p.x()-facing.getStepX(),p.z()-facing.getStepZ()));
        }
        return new Court(plot,occupied,walkable(site).difference(protectedColumns),
                site.approach().union(site.landing()),bell,!bells.isEmpty(),operated.build());
    }

    static final class Court {
        private final VillageSkeleton.Plot plot;
        private final GridPos at;
        private final CellSet occupied,floor,ring,entry,operated,operableFloor;
        private final RectInt floorBounds;
        private final boolean bell,hasBell;

        private Court(VillageSkeleton.Plot plot, CellSet occupied, CellSet floor, CellSet entry,
                      boolean bell, boolean hasBell, CellSet operated) {
            this.plot=plot;
            this.at=plot.request().role()==VillageSkeleton.Role.CENTER?plot.access():plot.exit();
            this.occupied=occupied;
            this.floor=floor;
            this.ring=floor.ring4();
            this.floorBounds=floor.bounds().orElse(null);
            this.entry=entry;
            this.bell=bell;
            this.hasBell=hasBell;
            this.operated=operated;
            CellSet reachable=CellSet.of();
            for (var c:operated) if (floor.contains(c.x(),c.z()) && !reachable.contains(c.x(),c.z()))
                reachable=reachable.union(floor.floodFill4(c.x(),c.z()));
            this.operableFloor=reachable;
        }

        Court protecting(VillageSkeleton.Plot other) {
            // A district lot's bounds cover all four protected masks of its actual site.
            if (floorBounds==null || !floorBounds.intersects(other.bounds())) return this;
            var narrowed=floor.difference(protectedColumns(List.of(other)));
            return narrowed==floor?this:new Court(plot,occupied,narrowed,entry,bell,hasBell,operated);
        }

        void validate(RoadNetwork.Result network) {
            var tiles=network.tiles();
            if (!flat(tiles.get(cell(at)),at.y())) throw failure("missing same-height road landing");
            for (var c:occupied) if (tiles.containsKey(c)) throw failure("road crosses original public feature");

            // The authored floor is a subset of occupied, so no road tile can subtract from it here.
            if (floor.isEmpty()) throw failure("no walkable authored floor");
            int y=plot.site().groundY();
            if (!bell) {
                for (var c:ring) if (flat(tiles.get(c),y)) return;
                throw failure("no same-height road step onto authored floor");
            }
            var roadEdge=CellSet.builder();
            for (var c:ring) if (flat(tiles.get(c),y)) roadEdge.add(column(c.x(),c.z()));
            var sameHeightRoad=roadEdge.build();
            if (sameHeightRoad.isEmpty()) throw failure("no same-height road step onto authored floor");
            if (!hasBell) throw failure("missing authored bell");
            var floorEdge=floor.intersection(sameHeightRoad.ring4());
            var seeds=floor.intersection(sameHeightRoad.intersection(entry).ring4())
                    .union(floorEdge.intersection(entry));
            if (seeds.isEmpty()) seeds=floorEdge;
            if (seeds.intersection(operableFloor).isEmpty()) throw failure("bell has no road-reachable operation cell");
        }

        private NoFit failure(String detail) { return new NoFit(plot.request().id(),at," ("+detail+")"); }
    }

    static CellSet walkable(BuildingSite site) {
        var floor=columns(site.blocks(),b -> b.pos().y()==site.groundY()-1
                && !b.state().equals(BlockSpec.AIR));
        // Only the two standing rows block a ground path. Higher crowns and suspended
        // decoration remain authored projection, but do not invalidate the ground tile.
        var projection=columns(site.blocks(),b -> b.pos().y()>=site.groundY()
                && b.pos().y()<site.groundY()+2
                && !b.state().equals(BlockSpec.AIR));
        return floor.difference(projection);
    }

    static CourtAccess courtAccess(BuildingSite site) {
        var floor=walkable(site);
        return new CourtAccess(floor,floor.ring4().difference(RoadRaster.authoredColumns(site)));
    }

    record CourtAccess(CellSet floor, CellSet openRing, RectInt floorBounds) {
        CourtAccess(CellSet floor,CellSet openRing) { this(floor,openRing,floor.bounds().orElse(null)); }

        /** 任何现有保护格裁进地坪都可能改变四邻环；此时不在前筛下结论。 */
        boolean couldReach(int dx,int dz,CellSet protectedColumns,RectInt protectedBounds,CellSet rawRoads,CellSet newEntry) {
            if (protectedBounds!=null && floorBounds!=null && floorBounds.translate(dx,dz).intersects(protectedBounds)) {
                for (var c:floor) if (protectedColumns.contains(c.x()+dx,c.z()+dz)) return true;
            }
            for (var c:openRing) {
                int x=c.x()+dx,z=c.z()+dz;
                if (rawRoads.contains(x,z) || newEntry.contains(x,z)) return true;
            }
            return false;
        }
    }

    private static boolean flat(RoadProfile.Tile tile, int y) {
        return tile!=null && tile.surface()==RoadProfile.Surface.FULL && tile.blockY()+1==y;
    }

    private static CellSet columns(List<WorldIntent> blocks, Predicate<WorldIntent> include) {
        var out=CellSet.builder();
        for (var b:blocks) if (include.test(b)) {
            var p=b.pos(); out.add(column(p.x(),p.z()));
        }
        return out.build();
    }

    private static RectInt column(int x, int z) { return new RectInt(x,x+1,z,z+1); }
    private static Cell cell(GridPos p) { return new Cell(p.x(),p.z()); }
}
