package com.buildgen.worldgen;

import static com.buildgen.worldgen.VillageSkeleton.Role.*;
import static org.junit.jupiter.api.Assertions.*;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.BuildingSite;
import com.buildgen.plan.GridPos;
import com.buildgen.preview.PreviewPaths;
import com.buildgen.worldgen.VillageSkeleton.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.util.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderSet;
import org.junit.jupiter.api.Test;

class VillageSkeletonTest {
    private static final List<Request> INPUT=List.of(new Request("church",LANDMARK),new Request("garden",PUBLIC),
            new Request("meeting_point",CENTER),new Request("fountain",PUBLIC),new Request("armorer",HOUSE),
            new Request("cartographer",HOUSE),new Request("mason",HOUSE),new Request("small_house",HOUSE));
    private static final Map<String,BuildingSite> SHAPES=new HashMap<>();
    private static BuildingSite shape(String id,Direction facing) {
        return SHAPES.computeIfAbsent(id+facing,k -> BuildingSiteTest.generate(BuildingSiteTest.context(id,3,facing,new GridPos(0,64,0))));
    }

    @Test void shoreIsReserved() {
        assertEquals(VillagePredictor.ShorePreference.NONE,new VillagePredictor.Limits(3,1,16,0).shorePreference());
        for (var p : List.of(VillagePredictor.ShorePreference.RIVER_BANK,VillagePredictor.ShorePreference.SEA_COAST))
            assertThrows(IllegalArgumentException.class,()->new VillagePredictor.Limits(3,1,16,0,p));
    }

    private static VillagePredictor.Result synthetic(int peak) {
        var grid=PredictionGrid.sample(new RectInt(-72,73,-72,73),16,(x,z)->{
            int h=x==24 && z==-24 ? peak : 64;
            return new TerrainSurvey.Sample(x,z,h,h,Optional.empty(),TerrainSurvey.Source.NOISE_COLUMN,true);
        }).orElseThrow();
        var c=new TerrainSurvey.Sample(-24,24,64,64,Optional.empty(),TerrainSurvey.Source.INTERPOLATED,true);
        return new VillagePredictor.Result(VillagePredictor.Status.SELECTED,Optional.of(new VillageSurveyRegion.Site(c,1,0)),Optional.of(grid),1,0,0);
    }

    @Test void prominenceAndFlatFallback() throws IOException {
        var flat=check("平地对照",synthetic(64),"flat");
        assertTrue(flat.plots().stream().allMatch(p -> p.site().groundY()==64));
        var hill=check("独立高地",synthetic(88),"hill");
        var church=hill.plots().stream().filter(p -> p.request().role()==LANDMARK).findFirst().orElseThrow();
        assertTrue(church.site().groundY()>hill.nodes().getFirst().point().y());
        assertTrue(hill.plots().stream().filter(p -> p.request().role()==HOUSE).allMatch(p -> p.site().groundY()<church.site().groundY()));
        assertTrue(flat.complete());
    }

    @Test void libraryOnHighGroundPlan() throws IOException {
        var requests=List.of(new Request("meeting_point",CENTER),new Request("church",LANDMARK),
                new Request("garden",PUBLIC),new Request("fountain",PUBLIC),new Request("library",HOUSE),
                new Request("small_house",HOUSE));
        var survey=synthetic(88);
        var plan=VillageSkeleton.plan(survey,requests,VillageSkeletonTest::shape).orElseThrow();
        assertTrue(plan.complete(),plan.missing()::toString);
        RoadNetworkTest.preview(plan,survey.grid().orElseThrow(),"library","高地 · 图书馆");
    }

    private static VillagePredictor.Result predict(long seed) {
            var world=OverworldFixture.create(seed);
            var source=world.generator().getBiomeSource();
            var set=VillagePredictorTest.set(4,2,HolderSet.direct(List.copyOf(source.possibleBiomes())));
            var calls=new AtomicInteger();
            var predictor=new VillagePredictor(seed,Optional.of(set),null,true,new VillagePredictor.Limits(3,1,16,0),
                    (x,y,z)->source.getNoiseBiome(x>>2,y>>2,z>>2,world.state().sampler()),(x,z)->{
                        calls.incrementAndGet();
                        return TerrainSurvey.predict(world.generator(),world.state(),world.height(),x,z);
                    });
            var survey=VillagePredictorTest.run(predictor,new VillagePredictor.Request(0,0,false,List.of()));
            assertEquals(16,calls.get());
            return survey;
    }

    @Test @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named="BUILDGEN_DENSITY",matches="true")
    void frontageDensity() throws IOException {
        var survey=predict(3);
        var requests=new ArrayList<>(INPUT);
        requests.replaceAll(r->r.id().equals("cartographer") ? new Request("large_farm",HOUSE) : r);
        List<Node> baseline=null;
        for (int extra:List.of(0,2,4)) {
            if (extra>0) requests.addAll(Collections.nCopies(2,new Request("small_house",HOUSE)));
            var plan=VillageSkeleton.plan(survey,requests,VillageSkeletonTest::shape).orElseThrow();
            if (baseline==null) baseline=plan.nodes();
            assertEquals(baseline,plan.nodes());
            assertEquals(requests.size(),plan.plots().size()+plan.missing().size());
            long placed=plan.plots().stream().filter(p->p.request().role()==HOUSE).count();
            for (var p:plan.plots()) if (p.request().role()==HOUSE)
                System.out.printf("ESTATE %s %s %s exit=%s bins=%s%n",placed,p.request().id(),p.bounds(),p.exit(),
                        p.site().blocks().stream().filter(b->b.state().id().equals("minecraft:composter")).map(b->b.owner()).toList());
            RoadNetworkTest.preview(plan,survey.grid().orElseThrow(),"seed-3-density-"+(4+extra),
                    "沿街房屋 "+placed+" / "+(4+extra));
        }
    }

    @Test void predictionsOnly() throws IOException {
        int selected=0;
        for (long seed : new long[]{42,-701,12345,0,1,2,3}) {
            var survey=predict(seed);
            if (survey.status()!=VillagePredictor.Status.SELECTED) {
                assertTrue(VillageSkeleton.plan(survey,INPUT,(id,d)->fail("No selected site")).isEmpty());
                System.out.println("SKIP "+seed+" "+survey.status());
            } else {
                check("原版预测  /  "+seed,survey,"seed-"+seed);
                selected++;
            }
        }
        assertTrue(selected>=2);
    }

    @Test void unreachableHighPointIsNotAFreePass() {
        var survey=synthetic(300);
        var plan=VillageSkeleton.plan(survey,INPUT,VillageSkeletonTest::shape).orElseThrow();
        assertTrue(plan.plots().stream().filter(p -> p.request().role()==LANDMARK).allMatch(p -> p.site().groundY()<250));
        assertTrue(plan.plots().stream().anyMatch(p -> p.request().role()==LANDMARK) || plan.missing().contains("church"));
    }

    private static Plan check(String title,VillagePredictor.Result survey,String name) throws IOException {
        var p=VillageSkeleton.plan(survey,INPUT,VillageSkeletonTest::shape).orElseThrow();
        long start=System.nanoTime();
        var repeat=VillageSkeleton.plan(survey,INPUT,VillageSkeletonTest::shape).orElseThrow();
        double ms=(System.nanoTime()-start)/1e6;
        assertEquals(p.nodes(),repeat.nodes()); assertEquals(p.streets(),repeat.streets());
        assertEquals(p.plots().stream().map(Plot::bounds).toList(),repeat.plots().stream().map(Plot::bounds).toList());
        System.out.printf("MAP %s plots=%d nodes=%d links=%d length=%.1f removed=%d rerouted=%d ms=%.2f missing=%s levels=%s%n",name,p.plots().size(),p.nodes().size(),p.streets().size(),
                p.streets().stream().mapToDouble(Edge::length).sum(),p.removed(),p.rerouted(),ms,p.missing(),p.plots().stream().map(q -> q.request().id()+":"+q.site().groundY()).toList());
        assertEquals(CENTER,p.nodes().getFirst().role());
        var reachable=new HashSet<Integer>(); reachable.add(0);
        for (int i=0;i<p.nodes().size();i++) for (var edge:p.streets()) {
            if (reachable.contains(edge.a())) reachable.add(edge.b());
            if (reachable.contains(edge.b())) reachable.add(edge.a());
            assertEquals(p.nodes().get(edge.a()).point(),edge.path().getFirst());
            assertEquals(p.nodes().get(edge.b()).point(),edge.path().getLast());
        }
        assertEquals(p.nodes().size(),reachable.size());
        var rays=new HashMap<GridPos,List<GridPos>>();
        for (var e:p.streets()) for (int i=1;i<e.path().size();i++) {
            var a=e.path().get(i-1); var b=e.path().get(i);
            rays.computeIfAbsent(a,k->new ArrayList<>()).add(b);
            rays.computeIfAbsent(b,k->new ArrayList<>()).add(a);
        }
        double min=180;
        for (var entry:rays.entrySet()) {
            var ray=entry.getValue();
            for(int i=0;i<ray.size();i++) for(int j=0;j<i;j++)
                min=Math.min(min,VillageSkeleton.angle(ray.get(i),entry.getKey(),ray.get(j)));
        }
        System.out.printf("GRAPH %s minAngle=%.2f tees=%s%n",name,min,p.nodes().stream().filter(n->n.id().startsWith("tee-")).map(Node::point).toList());
        assertTrue(min>=45-1e-8);
        for (var n:p.nodes()) if (n.id().startsWith("tee-")) assertTrue(rays.get(n.point()).size()>=3);
        for (var n:p.nodes()) if (n.role()==JUNCTION && rays.get(n.point()).size()==1) {
            var edge=p.streets().stream().filter(e->e.path().contains(n.point())).findFirst().orElseThrow();
            assertTrue(p.plots().stream().filter(q->q.request().role()==HOUSE).anyMatch(q -> {
                var a=edge.path().getFirst(); var b=edge.path().getLast();
                return java.awt.geom.Line2D.ptSegDist(a.x(),a.z(),b.x(),b.z(),q.access().x(),q.access().z())<=.71;
            }),"Unserved virtual endpoint");
        }
        if (name.equals("seed-0")) {
            assertTrue(p.streets().stream().anyMatch(e -> Set.of(p.nodes().get(e.a()).id(),p.nodes().get(e.b()).id()).equals(Set.of("church","fountain"))));
            var garden=p.streets().stream().filter(e -> p.nodes().get(e.a()).id().equals("garden") || p.nodes().get(e.b()).id().equals("garden")).findFirst().orElseThrow();
            var a=garden.path().getFirst(); var b=garden.path().getLast();
            assertTrue(garden.length()<1.25*Math.hypot(a.x()-b.x(),a.z()-b.z()));
        }
        if (name.equals("seed-2")) {
            var tee=p.nodes().stream().filter(n->n.id().startsWith("tee-") && n.point().x()<p.nodes().getFirst().point().x()).findFirst().orElseThrow();
            assertTrue(p.streets().stream().anyMatch(e->e.path().contains(tee.point()) &&
                    (p.nodes().get(e.a()).id().equals("south") || p.nodes().get(e.b()).id().equals("south"))));
        }
        for (var plot:p.plots()) {
            assertTrue(plot.site().approach().contains(plot.exit().x(),plot.exit().z()));
            for (var other:p.plots()) if (other!=plot) assertFalse(other.bounds().intersects(plot.bounds()));
            if (plot.request().role()==CENTER) continue;
            boolean attached=false;
            for (var e:p.streets()) for (int i=1;i<e.path().size();i++) {
                var a=e.path().get(i-1); var b=e.path().get(i);
                assertTrue(Math.abs(a.y()-b.y())<=Math.max(Math.abs(a.x()-b.x()),Math.abs(a.z()-b.z()))-2);
                var r=plot.bounds();
                assertFalse(new Rectangle(r.x0(),r.z0(),r.width(),r.height()).intersectsLine(a.x(),a.z(),b.x(),b.z()));
                var q=plot.access();
                if (java.awt.geom.Line2D.ptSegDist(a.x(),a.z(),b.x(),b.z(),q.x(),q.z())<=.71) attached=true;
            }
            assertTrue(attached,plot.request()::id);
        }
        if ("true".equals(System.getenv("BUILDGEN_MAP"))) render(title,survey.grid().orElseThrow(),p,name);
        RoadRasterTest.checkPlan(p,name,title);
        RoadNetworkTest.preview(p,survey.grid().orElseThrow(),name,title);
        return p;
    }

    private static final Map<String,String> LABELS=Map.of("meeting_point","集会广场","church","教堂","garden","花园","fountain","喷泉",
            "armorer","铠甲匠","cartographer","制图师","mason","石匠","small_house","小住宅");
    private static void render(String title,PredictionGrid grid,Plan plan,String name) throws IOException {
        var out=PreviewPaths.resolve("village","topology"); Files.createDirectories(out);
        var image=new BufferedImage(1120,1230,BufferedImage.TYPE_INT_RGB);
        var g=image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(0xf6f4eb));g.fillRect(0,0,1120,1230);
        g.setColor(new Color(0x203c37));g.setFont(new Font("Dialog",Font.BOLD,32));g.drawString(title,50,52);
        g.setFont(new Font("Dialog",Font.PLAIN,19));g.drawString("公共节点规划   /   48 格预测网格     北 ↑",690,50);
        g.translate(560,595);
        int base=plan.nodes().getFirst().point().y();
        for(int z=-72;z<=72;z++) for(int x=-72;x<=72;x++) {
            var h=grid.at(x,z); int delta=Math.clamp(h.groundY()-base,-10,28);
            g.setColor(!grid.land(x,z,h)?new Color(0x9ac9d6):new Color(186+2*delta,209-delta,166-delta));
            g.fillRect(x*7-3,z*7-3,7,7);
            if(grid.land(x,z,h)) {
                g.setColor(new Color(52,88,58,70));
                if(x>-72 && Math.floorDiv(grid.at(x-1,z).groundY(),3)!=Math.floorDiv(h.groundY(),3)) g.drawLine(x*7-3,z*7-3,x*7-3,z*7+3);
                if(z>-72 && Math.floorDiv(grid.at(x,z-1).groundY(),3)!=Math.floorDiv(h.groundY(),3)) g.drawLine(x*7-3,z*7-3,x*7+3,z*7-3);
            }
        }
        for(var s:grid.columns().values()) {
            int x=s.x()*7,z=s.z()*7;
            g.setColor(new Color(0x425c58));g.fillOval(x-4,z-4,8,8);
            g.setFont(new Font("Dialog",Font.PLAIN,15));g.drawString(""+s.surfaceY(),x+6,z-5);
        }
        for(var e:plan.streets()) for(int i=1;i<e.path().size();i++) {
            var a=e.path().get(i-1); var b=e.path().get(i);
            g.setColor(new Color(0xfff0cd));g.setStroke(new BasicStroke(18,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
            g.drawLine(a.x()*7,a.z()*7,b.x()*7,b.z()*7);
        }
        for(var p:plan.plots()) {
            var a=p.exit(); var b=p.access();
            g.setColor(new Color(0xfffaee));g.setStroke(new BasicStroke(7));g.drawLine(a.x()*7,a.z()*7,b.x()*7,b.z()*7);
            g.setColor(switch(p.request().role()){case CENTER->new Color(0x116b65);case LANDMARK->new Color(0xa94e2e);case PUBLIC->new Color(0x3e7960);default->new Color(0x455668);});
            for(var c:p.site().projection()) g.fillRect(c.x()*7-3,c.z()*7-3,7,7);
            var r=p.bounds(); int x=(r.x0()+r.x1()-1)*7/2,z=(r.z0()+r.z1()-1)*7/2;
            String label=LABELS.get(p.request().id())+" "+p.site().groundY();
            g.setFont(new Font("Dialog",Font.BOLD,16)); int width=g.getFontMetrics().stringWidth(label);
            g.fillRoundRect(x-width/2-4,z-12,width+8,24,8,8);g.setColor(Color.WHITE);g.drawString(label,x-width/2,z+6);
            g.fillOval(a.x()*7-4,a.z()*7-4,8,8);
        }
        for(var n:plan.nodes()) if(n.role()!=CENTER) {
            int x=n.point().x()*7,z=n.point().z()*7;
            g.setColor(new Color(0xfff9dd));g.fillOval(x-8,z-8,16,16);g.setColor(new Color(n.id().startsWith("tee-")?0x00759a:0x704530));g.fillOval(x-5,z-5,10,10);
        }
        g.translate(-560,-595);g.setColor(new Color(0x203c37));g.setFont(new Font("Dialog",Font.PLAIN,19));
        g.drawString("浅黄：公共路    白线：接入    圆点：路口    蓝色：非陆地预测    等高距 3 格    数字：Y",50,1155);
        g.drawString("已排 "+plan.plots().size()+" / "+INPUT.size()+"     未排："+(plan.missing().isEmpty()?"无":plan.missing())+"      二维插值示意，非落块结果",50,1196);
        g.dispose(); ImageIO.write(image,"png",out.resolve(name+".png").toFile());
    }
}
