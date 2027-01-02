package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.GridPos;
import com.buildgen.preview.PreviewPaths;
import com.buildgen.worldgen.RoadRaster.Coverage;
import com.buildgen.worldgen.RoadRaster.Widths;
import com.buildgen.worldgen.VillageSkeleton.Plan;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import javax.imageio.ImageIO;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

class RoadRasterTest {
    private static final Widths WIDTHS=RoadRaster.STANDARD;
    private static final int BG=0xf5f3ed, STREET=0x418d89, MAIN=0x205261, ENTRY=0xd68837, NODE=0x8772a6, BUILDING=0xd9dcd6;
    private static final boolean DRAW="true".equals(System.getenv("BUILDGEN_RASTER"));
    private static GridPos p(int x,int z) { return new GridPos(x,0,z); }

    private static CellSet stroke(GridPos a,GridPos b,int width) {
        var cells=CellSet.builder(); RoadRaster.stroke(cells,a,b,width,null); return cells.build();
    }

    @Test void widthAnglesAndReverse() {
        for (int w : new int[]{1,2,3,5}) {
            for(int i=-24;i<=24;i++) {
                var a=p(-16,-15); var b=p(8,-15+i);
                var line=stroke(a,b,w);
                assertEquals(line,stroke(b,a,w));
                assertTrue(line.contains(a.x(),a.z()) && line.contains(b.x(),b.z()) && line.isConnected());
                assertEquals(0,holes(line));
                for (int x=-15;x<8;x++) {
                    int count=0;
                    for(int z=-44;z<=14;z++) if (line.contains(x,z)) count++;
                    double expected=w*Math.hypot(24,i)/24;
                    assertTrue(count>=Math.floor(expected)-1 && count<=Math.ceil(expected)+1);
                    if(i==0) assertEquals(w,count);
                }
                for (var c:line) assertTrue(java.awt.geom.Line2D.ptSegDist(a.x(),a.z(),b.x(),b.z(),c.x(),c.z())<=Math.max(w*.5,.708));
            }
            assertEquals(w,stroke(p(0,-20),p(0,20),w).intersection(CellSet.of(new RectInt(-8,9,0,1))).size());
        }
    }

    @Test void diagonalWidthUsesPerpendicularDistance() {
        var diagonal=stroke(p(-12,-12),p(12,12),WIDTHS.entry());
        // 45° 时侧列距轴线分别为 1/√2、2/√2；再外一列已超出 1.5 格。
        assertEquals(CellSet.of(new RectInt(0,1,-2,3)),diagonal.intersection(CellSet.of(new RectInt(0,1,-5,6))));
    }

    private static int holes(CellSet surface) {
        int holes=0;
        for (var c:surface.ring4()) if (surface.contains(c.x()-1,c.z()) && surface.contains(c.x()+1,c.z())
                && surface.contains(c.x(),c.z()-1) && surface.contains(c.x(),c.z()+1)) holes++;
        return holes;
    }

    private static int tips(CellSet surface) {
        int tips=0;
        for (var c:surface) {
            int count=0;
            for (var d:com.buildgen.geom.Side.values()) if (surface.contains(c.x()+d.dx(),c.z()+d.dz())) count++;
            if (count<=1) tips++;
        }
        return tips;
    }

    static void checkPlan(Plan plan,String name,String title) throws IOException {
        var buildings=CellSet.of();
        for (var plot:plan.plots()) buildings=buildings.union(plot.site().projection());
        var obstacle=plan.plots().get(1).site().projection().iterator().next();
        var across=List.of(p(obstacle.x()-4,obstacle.z()),p(obstacle.x()+4,obstacle.z()));
        var bad=new Plan(plan.nodes(),List.of(new VillageSkeleton.Edge(0,1,across,8,8)),plan.plots(),List.of(),0,0);
        var blocked=RoadRaster.compile(bad,WIDTHS);
        assertTrue(blocked.trimmed().contains(obstacle.x(),obstacle.z()));
        assertFalse(blocked.paving().contains(obstacle.x(),obstacle.z()));
        {
            var c=RoadRaster.compile(plan,WIDTHS);
            var net=c.publicSurface().union(c.square());
            assertTrue(!net.isEmpty() && net.isConnected(),name);
            assertTrue(c.main().intersection(c.street()).isEmpty());
            assertTrue(c.paving().intersection(c.square()).isEmpty());
            assertEquals(0,holes(net.union(c.paving())));
            assertTrue(c.paving().intersection(buildings).isEmpty());
            assertTrue(c.trimmed().isEmpty(),name+" attempted overlap");
            assertTrue(c.conflicts().isEmpty());
            for (var n:plan.nodes()) {
                var roadPoint=plan.roadPoint(n);
                assertTrue(net.contains(roadPoint.x(),roadPoint.z()),n::id);
            }
            for (var plot:plan.plots()) if (RoadRaster.publicPlot(plot.request().role())) {
                var site=plot.site();
                var floor=site.blocks().stream().filter(b->b.pos().y()==site.groundY()-1 && !b.state().equals(BlockSpec.AIR)).toList();
                assertFalse(floor.isEmpty(),plot.request()::id);
                for (var b:floor) assertFalse(c.paving().union(c.square()).contains(b.pos().x(),b.pos().z()),b::toString);
            }
            var seen=CellSet.of();
            for (var e:c.entries().entrySet()) {
                var plot=plan.plots().get(e.getKey()); var path=e.getValue();
                var exit=plot.exit(); var access=plot.access();
                assertTrue(path.isConnected(),plot.request()::id);
                assertTrue(path.union(net).contains(exit.x(),exit.z()),plot.request()::id);
                assertTrue(seen.dilate4().intersection(path).isEmpty(),"Joined entrances");
                seen=seen.union(path);
                var contact=path.ring4().intersection(net);
                if (!path.isEmpty()) assertFalse(contact.isEmpty(),plot.request()::id);
                if (plot.request().role()==VillageSkeleton.Role.HOUSE) {
                    assertFalse(path.isEmpty(),"Missing independent approach: "+name);
                    assertTrue(contact.dilate4().intersection(net).isConnected(),"Separated mouths: "+name);
                }
                for (var q:contact) assertTrue(Math.hypot(q.x()-access.x(),q.z()-access.z())<=WIDTHS.main()+1,"Extra connection "+q);
            }
            var merged=CellSet.builder();
            var box=c.paving().union(c.square()).bounds().orElseThrow().expand(2);
            for (int x=box.x0()>>4;x<=(box.x1()-1)>>4;x++) for (int z=box.z0()>>4;z<=(box.z1()-1)>>4;z++) {
                var chunk=new ChunkPos(x,z);
                var slice=RoadRaster.slice(plan,WIDTHS,chunk);
                var clip=CellSet.of(new RectInt(x*16,x*16+16,z*16,z*16+16));
                assertEquals(c.main().intersection(clip),slice.main());
                assertEquals(c.street().intersection(clip),slice.street());
                assertEquals(c.square().intersection(clip),slice.square());
                assertEquals(c.trimmed().intersection(clip),slice.trimmed());
                assertEquals(c.conflicts().intersection(clip),slice.conflicts());
                c.entries().forEach((id,entry)->assertEquals(entry.intersection(clip),slice.entries().get(id)));
                for (var rect:slice.paving().rectangles()) merged.add(rect);
            }
            assertEquals(c.paving(),merged.build());
            System.out.printf("RASTER %s %s main=%d street=%d links=%d trim=%d holes=%d tips=%d%n",name,WIDTHS,c.main().size(),c.street().size(),seen.size(),c.trimmed().size(),holes(net),tips(net));
            assertEquals(0,holes(net));
            assertEquals(0,tips(net));
        }
        if (DRAW) overview(plan,name,title,buildings);
        if (DRAW && name.equals("seed-2")) details(plan,buildings,true);
        if (DRAW && name.equals("seed-3")) details(plan,buildings,false);
    }

    private static void details(Plan plan,CellSet buildings,boolean tee) throws IOException {
        var image=new BufferedImage(590,670,BufferedImage.TYPE_INT_RGB);
        var g=graphics(image,tee?"种子 2   /   斜向三岔口与广场出口":"种子 3   /   石匠入口与斜向街道");
        var focus=tee ? plan.nodes().stream().filter(n->n.id().startsWith("tee-")).findFirst().orElseThrow().point()
                : plan.plots().stream().filter(p->p.request().id().equals("mason")).findFirst().orElseThrow().access();
        var c=RoadRaster.compile(plan,WIDTHS);
        int s=15,left=40,x=left+255-focus.x()*s,z=355-focus.z()*s;
        g.setColor(new Color(MAIN));g.drawString("广场段 "+WIDTHS.main()+"    街道 "+WIDTHS.street()+"    接入 "+WIDTHS.entry(),left+125,80);
        g.setClip(left,93,510,510);
        g.setColor(new Color(0xe6e5de));
        for (int t=-17;t<=17;t++) {
            g.drawLine(left,355+t*s-8,left+510,355+t*s-8);
            g.drawLine(left+255+t*s-8,93,left+255+t*s-8,603);
        }
        paint(g,buildings,x,z,s,BUILDING);paint(g,c.square(),x,z,s,NODE);
        paint(g,c.main(),x,z,s,MAIN);paint(g,c.street(),x,z,s,STREET);
        for (var path:c.entries().values()) paint(g,path,x,z,s,ENTRY);
        g.setClip(null);
        g.setColor(new Color(MAIN));g.drawString("深青：广场段    青绿：街道    橙：接入    灰：建筑    紫：广场交接",30,643);
        g.dispose();save(image,tee?"tee":"entry");
    }

    @Test void junctions() throws IOException {
        var image=new BufferedImage(1440,1160,BufferedImage.TYPE_INT_RGB);
        var g=graphics(image,"道路几何样板   /   每个方格代表一列方块");
        var ends=List.of(List.of(p(-10,0),p(10,0),p(0,10)),List.of(p(-9,-7),p(9,-7),p(0,10)),
                List.of(p(-10,0),p(10,0),p(0,-10),p(0,10)),List.of(p(-10,10),p(10,-10)),
                List.of(p(-10,4),p(10,-4)),List.of(p(-10,0),p(8,-7),p(8,7),p(0,-10)));
        for (int i=0;i<ends.size();i++) {
            int x=244+i%3*476,z=350+i/3*530;
            var cells=CellSet.of();
            for (var end:ends.get(i)) cells=cells.union(stroke(p(0,0),end,i==5 && end.x()<0?5:3));
            assertTrue(cells.isConnected()); assertEquals(0,holes(cells));
            paint(g,cells,x,z,18,STREET);
            g.setColor(new Color(MAIN));g.drawString(List.of("T 形","Y 形","十字","45° 斜线","任意斜率","5 格接 3 格").get(i),x-50,z-245);
        }
        g.dispose(); if (DRAW) save(image,"junctions");
    }

    private static Graphics2D graphics(BufferedImage image,String title) {
        var g=image.createGraphics();g.setColor(new Color(BG));g.fillRect(0,0,image.getWidth(),image.getHeight());
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(new Color(MAIN));g.setFont(new Font("Dialog",Font.BOLD,26));g.drawString(title,30,40);
        g.setFont(new Font("Dialog",Font.BOLD,19));return g;
    }
    private static void paint(Graphics2D g,CellSet cells,int x,int z,int s,int color) {
        g.setColor(new Color(color));
        for (var c:cells) g.fillRect(x+c.x()*s-s/2,z+c.z()*s-s/2,s-(s>=6?1:0),s-(s>=6?1:0));
    }
    private static void save(BufferedImage image,String name) throws IOException {
        var out=PreviewPaths.resolve("village","raster");Files.createDirectories(out);
        ImageIO.write(image,"png",out.resolve(name+".png").toFile());
    }
    private static void overview(Plan plan,String name,String title,CellSet buildings) throws IOException {
        var image=new BufferedImage(1550,930,BufferedImage.TYPE_INT_RGB);
        var g=graphics(image,title+"    /    中心线与方块覆盖");
        var c=RoadRaster.compile(plan,WIDTHS);
        var bounds=buildings.union(c.paving()).bounds().orElseThrow();
        int s=Math.min(10,Math.min(730/bounds.width(),730/bounds.height()));
        for (int i=0;i<2;i++) {
            int x=390+770*i-(bounds.x0()+bounds.x1()-1)*s/2,z=470-(bounds.z0()+bounds.z1()-1)*s/2;
            paint(g,buildings,x,z,s,BUILDING);
            if (i==0) {
                g.setStroke(new BasicStroke(3));g.setColor(new Color(STREET));
                for (var e:plan.streets()) for (int j=1;j<e.path().size();j++) {
                    var a=e.path().get(j-1);var b=e.path().get(j);
                    g.drawLine(x+a.x()*s,z+a.z()*s,x+b.x()*s,z+b.z()*s);
                }
                g.setColor(new Color(ENTRY));
                for (var p:plan.plots()) if(p.request().role()!=VillageSkeleton.Role.CENTER)
                    g.drawLine(x+p.exit().x()*s,z+p.exit().z()*s,x+p.access().x()*s,z+p.access().z()*s);
            } else {
                paint(g,c.main(),x,z,s,MAIN);paint(g,c.street(),x,z,s,STREET);paint(g,c.square(),x,z,s,NODE);
                for (var entry:c.entries().values()) paint(g,entry,x,z,s,ENTRY);
                paint(g,c.trimmed(),x,z,s,0xc33e42);
            }
            g.setColor(new Color(MAIN));g.drawString(i==0?"原始中心线":"三类道路均三格宽    ·    俯视",40+770*i,82);
        }
        g.drawString("北 ↑     深青：广场放射段    青绿：公共街道    橙：接入    紫：广场交接（不铺）    灰：建筑投影    红：避让裁边",32,898);
        g.dispose();save(image,name);
    }
}
