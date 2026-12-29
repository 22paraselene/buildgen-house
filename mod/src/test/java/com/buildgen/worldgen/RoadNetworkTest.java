package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.CellSet.Cell;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.BuildingSite;
import com.buildgen.plan.GridPos;
import com.buildgen.world.HousePlacer;
import com.buildgen.worldgen.RoadProfile.Surface;
import com.buildgen.worldgen.RoadProfile.Tile;
import com.buildgen.worldgen.VillageSkeleton.*;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;
import org.junit.jupiter.api.Test;

class RoadNetworkTest {
    private static final RoadRaster.Widths WIDTHS=RoadRaster.STANDARD;
    private static final RoadProfile.Materials MATERIALS=new RoadProfile.Materials(
            "minecraft:stone_bricks","minecraft:stone_brick_slab","minecraft:stone_brick_stairs");

    private static Plan star(GridPos... ends) {
        var root=new GridPos(-1,70,0);
        var nodes=new ArrayList<Node>();
        var streets=new ArrayList<Edge>();
        nodes.add(new Node("root",Role.JUNCTION,root));
        for (var end:ends) {
            int i=nodes.size();
            nodes.add(new Node("end"+i,Role.PUBLIC,end));
            double length=Math.hypot(end.x()-root.x(),end.z()-root.z());
            streets.add(new Edge(0,i,List.of(root,end),length,length));
        }
        return new Plan(nodes,streets,List.of(),List.of(),0,0);
    }

    @Test void sharedPlatform() {
        var west=new GridPos(-20,64,0);
        var east=new GridPos(19,73,0);
        var north=new GridPos(-1,78,-20);
        var south=new GridPos(-1,58,22);
        for (var plan:List.of(star(west,east,north),star(west,east,north,south),
                star(new GridPos(-17,65,-14),new GridPos(16,75,-14),south))) {
            var result=RoadNetwork.compile(plan,WIDTHS,(x,z)->70+.2*x-.25*z);
            assertTrue(result.issues().isEmpty(),result.issues()::toString);
            verify(plan,RoadRaster.compile(plan,WIDTHS),result.tiles());
            var reversed=new Plan(plan.nodes(),plan.streets().reversed().stream()
                    .map(e->new Edge(e.b(),e.a(),e.path().reversed(),e.length(),e.cost())).toList(),List.of(),List.of(),0,0);
            var other=RoadNetwork.compile(reversed,WIDTHS,(x,z)->70+.2*x-.25*z);
            assertTrue(other.issues().isEmpty(),other.issues()::toString);
            assertTrue(result.tiles().equals(other.tiles()),"Edge traversal order changed joint elevations");
            for(int x=-2;x<=0;x++) for(int z=-1;z<=1;z++) {
                var tile=result.tiles().get(new Cell(x,z));
                if (tile!=null) assertEquals(new Tile(69,Surface.FULL,null),tile);
            }
        }
    }

    @Test void insufficientLengthIsReported() {
        var result=RoadNetwork.compile(star(new GridPos(3,80,0)),WIDTHS,(x,z)->70);
        assertFalse(result.issues().isEmpty());
    }

    @Test void sharedLandingsConsumeClimbRun() {
        var a=new GridPos(0,70,0); var b=new GridPos(0,85,17);
        var west=a.offset(-8,0,0); var east=b.offset(8,0,0);
        var plan=new Plan(List.of(new Node("low",Role.JUNCTION,a),new Node("high",Role.JUNCTION,b),
                        new Node("west",Role.PUBLIC,west),new Node("east",Role.PUBLIC,east)),
                List.of(new Edge(0,1,List.of(a,b),17,17),new Edge(0,2,List.of(a,west),8,8),new Edge(1,3,List.of(b,east),8,8)),
                List.of(),List.of(),0,0);
        assertTrue(RoadProfile.compile(a,b,WIDTHS.street(),RoadProfile.Mode.MIXED,(x,z)->70+15*z/17.0,
                Map.of(new Cell(a.x(),a.z()),a.y(),new Cell(b.x(),b.z()),b.y())).isPresent());
        var result=RoadNetwork.compile(plan,WIDTHS,(x,z)->70+15*z/17.0);
        assertTrue(result.issues().stream().anyMatch(issue->issue.startsWith("street 0–1/1: insufficient run")),result.issues()::toString);
    }

    private static Plot house(int x,int y,CellSet wings) {
        var door=CellSet.of(new RectInt(x,x+1,11,12));
        var approach=CellSet.of(new RectInt(x,x+1,10,12));
        var projection=door.union(wings);
        var site=new BuildingSite(null,List.of(),door,projection,y,Direction.NORTH,door,door,approach,List.of());
        return new Plot(new Request("house-"+x,Role.HOUSE),site,projection.union(approach).bounds().orElseThrow(),
                new GridPos(x,y,10),new GridPos(x,70,0));
    }

    private static Plan frontage(Plot... plots) {
        var a=new GridPos(-12,70,0); var b=new GridPos(8,70,0); var c=new GridPos(28,70,0);
        return new Plan(List.of(new Node("center",Role.CENTER,a),new Node("junction",Role.JUNCTION,b),new Node("end",Role.PUBLIC,c)),
                List.of(new Edge(0,1,List.of(a,b),20,20),new Edge(1,2,List.of(b,c),20,20)),List.of(plots),List.of(),0,0);
    }

    @Test void obliqueStreetDoesNotLeaveAnIsolatedEntryTail() {
        var a=new GridPos(-10,70,-7); var b=new GridPos(4,70,2);
        var original=house(2,70,CellSet.of()).site().translate(0,0,-6);
        var plot=new Plot(new Request("oblique",Role.HOUSE),original,original.projection().union(original.approach()).bounds().orElseThrow(),
                new GridPos(2,70,4),new GridPos(0,70,0));
        var plan=new Plan(List.of(new Node("a",Role.CENTER,a),new Node("b",Role.PUBLIC,b)),
                List.of(new Edge(0,1,List.of(a,b),17,17)),List.of(plot),List.of(),0,0);
        var cover=RoadRaster.compile(plan,WIDTHS);
        assertFalse(cover.paving().contains(-1,1));
        var entry=cover.entries().get(0);
        assertTrue(entry.isConnected());
        assertTrue(entry.contains(2,4));
        assertFalse(entry.ring4().intersection(cover.publicSurface()).isEmpty());
        assertTrue(RoadRaster.slice(plan,WIDTHS,new net.minecraft.world.level.ChunkPos(-1,0)).entries().get(0).isEmpty());
    }

    @Test void allRoadsHaveThreeUsableCellsAcross() {
        var plot=house(0,68,CellSet.of());
        var plan=frontage(plot);
        var cover=RoadRaster.compile(plan,WIDTHS);
        var result=RoadNetwork.compile(plan,WIDTHS,(x,z)->70-.2*Math.max(0,z));
        assertTrue(result.issues().isEmpty(),result.issues()::toString);
        verify(plan,cover,result.tiles());
        assertEquals(CellSet.of(new RectInt(-7,-6,-1,2)),cover.main().intersection(CellSet.of(new RectInt(-7,-6,-4,5))));
        assertEquals(CellSet.of(new RectInt(18,19,-1,2)),cover.street().intersection(CellSet.of(new RectInt(18,19,-4,5))));
        assertEquals(CellSet.of(new RectInt(-1,2,2,11)),cover.entries().get(0));
        for (int x=-1;x<=1;x++) {
            assertEquals(new Tile(67,Surface.FULL,null),result.tiles().get(new Cell(x,10)));
            assertEquals(new Tile(69,Surface.FULL,null),result.tiles().get(new Cell(x,1)));
            assertFalse(result.tiles().containsKey(new Cell(x,11)));
        }
    }

    @Test void entrySidesDoNotClaimBuildingOrOtherEntryCells() {
        var wing=CellSet.of(new RectInt(1,2,7,8));
        var blocked=frontage(house(0,68,wing));
        var cover=RoadRaster.compile(blocked,WIDTHS);
        assertEquals(wing,cover.trimmed());
        var result=RoadNetwork.compile(blocked,WIDTHS,(x,z)->70);
        assertFalse(result.issues().isEmpty());
        assertFalse(result.tiles().containsKey(new Cell(1,7)));

        var overlap=frontage(house(0,68,CellSet.of()),house(2,72,CellSet.of()));
        var shared=RoadRaster.compile(overlap,WIDTHS);
        assertEquals(CellSet.of(new RectInt(1,2,2,11)),shared.conflicts());
        assertTrue(shared.paving().intersection(shared.conflicts()).isEmpty());
        var conflicted=RoadNetwork.compile(overlap,WIDTHS,(x,z)->70);
        assertFalse(conflicted.issues().isEmpty());
        for (var cell:shared.conflicts()) assertFalse(conflicted.tiles().containsKey(cell));
    }

    @Test void entryCannotReplaceAJunctionAtAnIncompatibleHeight() {
        var house=house(8,68,CellSet.of());
        var plot=new Plot(house.request(),house.site(),house.bounds(),house.exit(),new GridPos(8,71,0));
        var result=RoadNetwork.compile(frontage(plot),WIDTHS,(x,z)->70);
        assertTrue(result.issues().stream().anyMatch(issue->issue.contains("conflicting fixed landing")),result.issues()::toString);
        assertEquals(new Tile(69,Surface.FULL,null),result.tiles().get(new Cell(8,0)));
    }

    static void preview(Plan plan,PredictionGrid grid,String name,String title) throws IOException {
        var cover=RoadRaster.compile(plan,WIDTHS);
        var result=RoadNetwork.compile(plan,WIDTHS,(x,z)->grid.at(x,z).groundY());
        var tiles=result.tiles();
        System.out.printf("NETWORK %s plots=%d missing=%s tiles=%d/%d stairs=%d slabs=%d issues=%d %s%n",name,
                plan.plots().size(),plan.missing(),tiles.size(),cover.paving().size()+cover.square().size(),
                tiles.values().stream().filter(t->t.surface()==Surface.STAIR).count(),
                tiles.values().stream().filter(t->t.surface()==Surface.SLAB).count(),result.issues().size(),
                result.issues().stream().limit(3).toList());
        if ("true".equals(System.getenv("BUILDGEN_NETWORK3D")))
            RoadNetworkView.render(name,title,plan,cover,tiles,result.issues());
        assertTrue(result.issues().isEmpty(),result.issues()::toString);
        verify(plan,cover,tiles);
        if ("true".equals(System.getenv("BUILDGEN_ROAD_TERRAIN")))
            RoadTerrainTest.place(name,title,grid,result,plan.missing().size());
        if ("true".equals(System.getenv("BUILDGEN_JOINT")))
            RoadTerrainTest.joint(name,title,grid,result,plan);
    }

    private static void verify(Plan plan,RoadRaster.Coverage cover,Map<Cell,Tile> tiles) {
        assertNotNull(OverworldFixture.VANILLA);
        var expected=cover.paving().union(cover.square());
        assertEquals(expected.size(),tiles.size());
        assertTrue(expected.isConnected());
        var pins=new ArrayList<GridPos>();
        for (var edge:plan.streets()) pins.addAll(edge.path());
        for (var plot:plan.plots()) if (plot.request().role()!=Role.CENTER) {
            pins.add(plot.exit()); pins.add(plot.access());
        }
        for (var p:pins) assertEquals(new Tile(p.y()-1,Surface.FULL,null),tiles.get(new Cell(p.x(),p.z())),p::toString);
        var tops=new HashMap<Cell,Integer>();
        for (var c:expected) {
            var tile=tiles.get(c);
            assertNotNull(tile,c::toString);
            var shape=HousePlacer.toBlockState(tile.spec(MATERIALS)).getCollisionShape(EmptyBlockGetter.INSTANCE,BlockPos.ZERO);
            for(int x=0;x<2;x++) for(int z=0;z<2;z++) {
                double h=shape.max(Direction.Axis.Y,.25+.5*z,.25+.5*x);
                assertTrue(h==.5 || h==1);
                tops.put(new Cell(2*c.x()+x,2*c.z()+z),2*tile.blockY()+(int)(2*h));
            }
        }
        tops.forEach((p,h)->{
            for (var q:List.of(new Cell(p.x()+1,p.z()),new Cell(p.x(),p.z()+1)))
                assertTrue(Math.abs(h-tops.getOrDefault(q,h))<=1,()->"Discontinuous surface: "+p+" -> "+q);
        });
    }
}
