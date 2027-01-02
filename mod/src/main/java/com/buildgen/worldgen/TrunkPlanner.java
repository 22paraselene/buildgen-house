package com.buildgen.worldgen;

import com.buildgen.geom.CellSet.Cell;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.GridPos;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.function.BiFunction;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;

/**
 * Plans one main-road parent edge inside the original survey envelope. The
 * world prediction is read only by the shared endpoint picker and the one
 * parent session; every relay child then solves once against that frozen grid.
 */
final class TrunkPlanner {
    private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger(TrunkPlanner.class);
    private static final int SPACING=288,RADIUS=48;
    private static final int ENDPOINT_SEARCH=144,PICK_REACH=96,PICK_STEP=24;
    private TrunkPlanner(){}

    static List<InterRoadPlanner.Published> solve(TrunkGraph.Edge edge,
            BiFunction<Integer,Integer,TerrainSurvey.Sample> predict,List<RectInt> obstacles){
        if(edge==null || predict==null || obstacles==null)return List.of();
        // The caller may share this cache between neighbouring edges. Keeping
        // another per-call cache avoids charging one edge twice for a coarse
        // column sampled by both endpoints and the parent session.
        var samples=new HashMap<Long,TerrainSurvey.Sample>();
        BiFunction<Integer,Integer,TerrainSurvey.Sample> world=(x,z)->
                samples.computeIfAbsent(ChunkPos.asLong(x,z),key->predict.apply(x,z));
        var rawA=raw(edge.a());var rawB=raw(edge.b());
        var area=new RectInt(Math.min(rawA.x(),rawB.x())-ENDPOINT_SEARCH,
                Math.max(rawA.x(),rawB.x())+ENDPOINT_SEARCH+1,
                Math.min(rawA.z(),rawB.z())-ENDPOINT_SEARCH,
                Math.max(rawA.z(),rawB.z())+ENDPOINT_SEARCH+1);
        // Establish the parent budget before any prediction. The endpoint
        // picker below reads these same coarse columns; it never owns a
        // second sampling window or a separate allowance.
        var coarse=PredictionGrid.sample(area,InterRoadPlanner.MAX_SEARCH_COLUMNS,world).orElse(null);
        if(coarse==null){LOG.info("Trunk {} outside survey budget",edge);return List.of();}
        var a=pick(rawA,coarse);if(a==null){LOG.info("Trunk {} no dry start",edge);return List.of();}
        var b=pick(rawB,coarse);if(b==null){LOG.info("Trunk {} no dry end",edge);return List.of();}
        if(a.equals(b))return List.of();
        int pieces=(int)Math.ceil(distance(a,b)/SPACING);
        if(pieces<1)return List.of();
        var session=InterRoadPlanner.Session.sample(area,world,rawA,rawB).orElse(null);
        if(session==null)return List.of();
        var relays=relays(a,b,pieces,session);
        if(relays==null || relays.size()-1!=pieces){LOG.info("Trunk {} missing relay",edge);return List.of();}
        var roads=new ArrayList<InterRoadPlanner.Published>(pieces);
        for(int i=1;i<relays.size();i++){
            var from=relays.get(i-1);var to=relays.get(i);
            if(from.equals(to))return List.of();
            var outward=direction(from,to);
            var result=InterRoadPlanner.solve(new InterRoadPlanner.Port(from,outward),
                    new InterRoadPlanner.Port(to,outward.getOpposite()),obstacles,session);
            if(result.road().isEmpty()){LOG.info("Trunk {} piece={} rejected={}",edge,i,result.reason());return List.of();}
            var road=result.road().get();
            if(!pad(road,from)||!pad(road,to))return List.of();
            roads.add(road);
        }
        return List.copyOf(roads);
    }

    static boolean pad(InterRoadPlanner.Published road,GridPos point){
        if(road==null||point==null)return false;
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            var cell=new Cell(point.x()+dx,point.z()+dz);
            var tile=road.tiles().get(cell);
            if(tile==null||tile.surface()!=RoadProfile.Surface.FULL||tile.blockY()+1!=point.y()
                    ||road.bridge().contains(cell))return false;
        }
        return true;
    }

    private static GridPos raw(TrunkGraph.Point p){return new GridPos(p.x(),0,p.z());}

    /**
     * A junction belongs to its skeleton point, not to whichever incident edge
     * asks first. Only the world-predicted coarse grid is consulted; no trial
     * TSV, neighbour-arm table or sea-level constant participates in the tie.
     */
    private static GridPos pick(GridPos point,PredictionGrid grid){
        GridPos best=null;double bestScore=Double.POSITIVE_INFINITY;
        for(int dx=-PICK_REACH;dx<=PICK_REACH;dx+=PICK_STEP)
            for(int dz=-PICK_REACH;dz<=PICK_REACH;dz+=PICK_STEP){
                double d=Math.hypot(dx,dz);if(d>PICK_REACH)continue;
                int x=point.x()+dx,z=point.z()+dz;var estimate=grid.at(x,z);
                if(!estimate.dry()||estimate.missing())continue;
                int y=estimate.groundY(),lo=y,hi=y,sum=0,count=0;double score=d/8;
                for(int ox=-48;ox<=48;ox+=48)for(int oz=-48;oz<=48;oz+=48){
                    if(ox==0&&oz==0)continue;
                    var near=grid.at(x+ox,z+oz);
                    if(!near.dry()||near.missing())continue;
                    lo=Math.min(lo,near.groundY());hi=Math.max(hi,near.groundY());
                    sum+=near.groundY();count++;
                }
                score+=(hi-lo)*.5+Math.abs(y-(count==0?y:(double)sum/count))+2*(8-count);
                if(score<bestScore){bestScore=score;best=new GridPos(x,y,z);}
            }
        return best;
    }

    private static boolean dryPad(InterRoadPlanner.Session session,int x,int z){
        int half=RoadRaster.STANDARD.street()/2;
        for(int dx=-half;dx<=half;dx++)for(int dz=-half;dz<=half;dz++)
            if(session.portY(x+dx,z+dz).isEmpty())return false;
        return true;
    }

    /** Original 288-block relay spacing, 48-block offset radius and two-way approach scoring. */
    private static List<GridPos> relays(GridPos a,GridPos b,int pieces,InterRoadPlanner.Session session){
        var out=new ArrayList<GridPos>();out.add(a);
        for(int i=1;i<pieces;i++){
            double t=(double)i/pieces;
            int x=a.x()+(int)Math.round((b.x()-a.x())*t);
            int z=a.z()+(int)Math.round((b.z()-a.z())*t);
            GridPos best=null;double bestScore=Double.POSITIVE_INFINITY;
            int stride=RADIUS/3;
            for(int dx=-RADIUS;dx<=RADIUS;dx+=stride)
                for(int dz=-RADIUS;dz<=RADIUS;dz+=stride){
                    if(Math.hypot(dx,dz)>RADIUS)continue;
                    int u=x+dx,v=z+dz;if(!dryPad(session,u,v))continue;
                    int y=session.portY(u,v).orElseThrow();int rise=0;
                    for(var side:Direction.Plane.HORIZONTAL){
                        var h=session.portY(u+side.getStepX()*16,v+side.getStepZ()*16);
                        rise+=h.isEmpty()?24:Math.abs(y-h.getAsInt());
                    }
                    double cost=rise+Math.hypot(dx,dz)/8
                            +Math.abs(y-(a.y()+(b.y()-a.y())*t))*.25;
                    var point=new GridPos(u,y,v);
                    cost+=(approach(point,out.getLast(),session)+approach(point,b,session))*.5;
                    if(cost<bestScore){bestScore=cost;best=point;}
                }
            if(best==null)return null;
            out.add(best);
        }
        out.add(b);
        return out;
    }

    private static double approach(GridPos p,GridPos q,InterRoadPlanner.Session session){
        double dist=distance(p,q);
        if(dist<48)return Double.POSITIVE_INFINITY;
        double cost=Math.max(0,Math.abs(p.y()-q.y())*2+5-dist);
        int last=p.y();
        for(int k=1;k<=3;k++){
            double t=Math.min(1,k*32/dist);
            int x=p.x()+(int)Math.round((q.x()-p.x())*t);
            int z=p.z()+(int)Math.round((q.z()-p.z())*t);
            var h=session.portY(x,z);
            if(h.isEmpty()){cost+=16;continue;}
            int rise=Math.abs(h.getAsInt()-last);
            cost+=rise+Math.max(0,rise-8)*2;last=h.getAsInt();
            if(t>=1)break;
        }
        return cost;
    }

    private static Direction direction(GridPos from,GridPos to){
        int dx=to.x()-from.x(),dz=to.z()-from.z();
        return Math.abs(dx)>Math.abs(dz)?(dx>0?Direction.EAST:Direction.WEST)
                :(dz>0?Direction.SOUTH:Direction.NORTH);
    }

    private static double distance(GridPos a,GridPos b){
        return Math.hypot((double)a.x()-b.x(),(double)a.z()-b.z());
    }
}
