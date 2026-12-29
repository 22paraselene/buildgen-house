package com.buildgen.worldgen;

import static com.buildgen.worldgen.RoadProfile.Mode.*;
import static org.junit.jupiter.api.Assertions.*;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.CellSet.Cell;
import com.buildgen.plan.GridPos;
import com.buildgen.preview.PreviewPaths;
import com.buildgen.world.HousePlacer;
import com.buildgen.worldgen.RoadProfile.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class RoadProfileTest {
    private static final RoadRaster.Widths WIDTHS=RoadRaster.STANDARD;
    private static final Materials MATERIALS=new Materials("minecraft:stone_bricks","minecraft:stone_brick_slab","minecraft:stone_brick_stairs");
    private static final GridPos A=new GridPos(-16,64,-3);
    private static final Grade TERRAIN=(x,z)->64+Math.clamp((x+16)*.1,0,1)+Math.clamp((x+3)*.9,0,6)+Math.clamp((x-5)*.12,0,1);
    private record Sample(String label,Section road,Map<Cell,Integer> feet) {}
    @BeforeAll static void bootstrap() { assertNotNull(OverworldFixture.VANILLA); }

    private static Sample sample(String label,int dx,int dz,int dy,int width,Mode mode,Grade terrain) {
        var b=A.offset(dx,dy,dz);
        var road=RoadProfile.compile(A,b,width,mode,terrain).orElseThrow();
        assertEquals(road,RoadProfile.compile(b,A,width,mode,terrain).orElseThrow());
        var mask=CellSet.builder(); RoadRaster.stroke(mask,A,b,width,null);
        var coverage=mask.build();
        assertEquals(coverage.size(),road.tiles().size());
        assertTrue(coverage.isConnected());
        var feet=new HashMap<Cell,Integer>();
        int stairs=0,slabs=0;
        for (var c:coverage) {
            var tile=road.tiles().get(c);
            var state=HousePlacer.toBlockState(tile.spec(MATERIALS));
            var pos=new BlockPos(c.x(),tile.blockY(),c.z());
            var shape=state.getCollisionShape(EmptyBlockGetter.INSTANCE,pos);
            if (tile.surface()==Surface.STAIR) stairs++;
            if (tile.surface()==Surface.SLAB) slabs++;
            for (int x=0;x<2;x++) for (int z=0;z<2;z++) {
                double y=shape.max(Direction.Axis.Y,.25+.5*z,.25+.5*x);
                assertTrue(y==.5 || y==1,"Non-walkable subcell: "+state);
                if (tile.surface()==Surface.STAIR) {
                    int dot=Math.abs(dx)>=Math.abs(dz)?(2*x-1)*dx:(2*z-1)*dz;
                    assertEquals(dot>0?1:.5,y);
                }
                int h=tile.blockY()*2+(int)(y*2);
                feet.put(new Cell(2*c.x()+x,2*c.z()+z),h);
                for (var end:List.of(A,b)) if (Math.hypot(c.x()-end.x(),c.z()-end.z())<=width*.5)
                    assertEquals(2*end.y(),h,label+" cap "+c);
            }
        }
        int max=0;
        for (var e:feet.entrySet()) {
            var p=e.getKey();
            for (var q:List.of(new Cell(p.x()+1,p.z()),new Cell(p.x(),p.z()+1))) {
                Integer y=feet.get(q);
                if (y==null) continue;
                int diff=Math.abs(y-e.getValue());
                assertTrue(diff<=1,label+" cliff at "+p+" -> "+q+" delta="+diff);
                max=Math.max(max,diff);
            }
        }
        if (!label.isEmpty()) System.out.printf("PROFILE %s width=%d run=%d,%d rise=%d tiles=%d stairs=%d slabs=%d maxStep=%.1f axial=%s%n",
                label,width,dx,dz,dy,feet.size()/4,stairs,slabs,max*.5,road.axialFallback());
        return new Sample(label,road,feet);
    }

    @Test void straightProfiles() throws IOException {
        int width=WIDTHS.main();
        var samples=List.of(sample("均匀楼梯",32,0,8,width,EVEN_STAIRS,TERRAIN),sample("随坡集中楼梯",32,0,8,width,GROUPED_STAIRS,TERRAIN),
                sample("均匀半砖",32,0,8,width,SLABS,TERRAIN),sample("随坡混合",32,0,8,width,MIXED,TERRAIN));
        assertTrue(samples.getLast().road.tiles().values().stream().anyMatch(t->t.surface()==Surface.STAIR));
        assertTrue(samples.getLast().road.tiles().values().stream().anyMatch(t->t.surface()==Surface.SLAB));
        assertTrue(error(samples.getLast())<error(samples.getFirst()));
        assertNotEquals(samples.get(0).road.halfLevels(),samples.get(1).road.halfLevels());
        for (var s:samples) System.out.printf("SURFACE %s meanAbs=%.3f%n",s.label,error(s)/33);
        draw(samples,"straight","正交道路   /   前进 32 格 · 抬高 8 格 · 宽 "+width+" 格",true);
    }

    private static double error(Sample s) {
        double sum=0;
        for (int i=0;i<=32;i++) for (int x=0;x<2;x++) sum+=.5*Math.abs(s.feet.get(new Cell(2*(A.x()+i)+x,2*A.z()))*.5-TERRAIN.height(A.x()+i,A.z()));
        return sum;
    }

    @Test void diagonalProfiles() throws IOException {
        var samples=List.of(sample("45° 斜向半砖 · 宽 3",18,18,8,WIDTHS.street(),SLABS,TERRAIN),
                sample("45° 斜向半砖 · 宽 5",18,18,8,5,SLABS,TERRAIN),
                sample("斜向缓坡 · 24 × 9",24,9,8,5,SLABS,TERRAIN),
                sample("斜向陡坡 · 主轴楼梯",24,9,18,5,MIXED,(x,z)->64+.75*(x-A.x())));
        assertTrue(samples.getLast().road.axialFallback());
        draw(samples,"diagonal","斜向样板   /   左：原版碰撞面轴测    右：俯视高度",false);
    }

    @Test void mirroredSlopesAndCapacity() {
        for (int width:List.of(1,2,3,5)) for (int sign:List.of(-1,1)) for (int minor:List.of(0,1,7,15,16)) {
            sample("",sign*16,minor,5,width,SLABS,TERRAIN);
            sample("",minor,sign*16,8,width,EVEN_STAIRS,TERRAIN);
        }
        var full=sample("连续 45°",0,-12,9,3,EVEN_STAIRS,TERRAIN);
        assertEquals(27,full.road.tiles().values().stream().filter(t->t.surface()==Surface.STAIR).count());
        assertTrue(RoadProfile.compile(A,A.offset(11,10,0),3,MIXED,TERRAIN).isEmpty());
        assertTrue(RoadProfile.compile(A,A.offset(11,9,0),3,EVEN_STAIRS,TERRAIN).isEmpty());
        assertTrue(RoadProfile.compile(A,A.offset(24,18,9),5,SLABS,TERRAIN).isEmpty());
        assertTrue(RoadProfile.compile(A,A.offset(24,20,9),5,MIXED,TERRAIN).isEmpty());
    }

    @Test void publicPortsFollowRoadsNotTemplates() {
        var nodes=new java.util.ArrayList<VillageSkeleton.Node>();
        var edges=new java.util.ArrayList<VillageSkeleton.Edge>();
        nodes.add(new VillageSkeleton.Node("hub",VillageSkeleton.Role.PUBLIC,A));
        for (var b:List.of(A.offset(8,1,4),A.offset(-9,-3,2),A.offset(2,0,-7),A.offset(0,4,12))) {
            int id=nodes.size();
            nodes.add(new VillageSkeleton.Node("n"+id,VillageSkeleton.Role.JUNCTION,b));
            edges.add(new VillageSkeleton.Edge(id,0,List.of(b,A),Math.hypot(b.x()-A.x(),b.z()-A.z()),0));
            var plan=new VillageSkeleton.Plan(nodes,edges,List.of(),List.of(),0,0);
            var ports=RoadProfile.ports(plan,0,WIDTHS);
            assertEquals(id,ports.size());
            assertEquals(new Port(A,b.x()-A.x(),b.z()-A.z(),3),ports.getLast());
        }
    }

    private static Color color(int h) {
        float t=Math.clamp((h-128)/36f,0f,1f);
        return new Color(.13f+.78f*t,.36f+.28f*t,.42f-.20f*t);
    }
    private static void draw(List<Sample> samples,String name,String title,boolean straight) throws IOException {
        if (!"true".equals(System.getenv("BUILDGEN_PROFILE"))) return;
        int row=straight?245:335;
        var image=new BufferedImage(1460,100+samples.size()*row,BufferedImage.TYPE_INT_RGB);
        var g=image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(0xf5f3ed));g.fillRect(0,0,image.getWidth(),image.getHeight());
        g.setColor(new Color(0x173c45));g.setFont(new Font("Dialog",Font.BOLD,26));g.drawString(title,35,42);
        g.setFont(new Font("Dialog",Font.PLAIN,18));g.drawString(straight?"左：原版碰撞面轴测     右：纵剖面   /   橙线为参考地形，青色为实际踏面":"青色为低端，金色为高端。每个方块按 2 × 2 个半格读取真实碰撞顶面。",36,76);
        int base=100;
        for (var sample:samples) {
            g.setColor(Color.WHITE);g.fillRoundRect(20,base,1420,row-10,18,18);
            g.setColor(new Color(0x173c45));g.setFont(new Font("Dialog",Font.BOLD,19));g.drawString(sample.label,40,base+29);
            var feet=sample.feet;
            var ordered=feet.keySet().stream().sorted(java.util.Comparator.comparingInt((Cell c)->c.z()-c.x()).thenComparingInt(Cell::x)).toList();
            var xs=ordered.stream().mapToInt(c->c.x()+c.z()).summaryStatistics();
            var ys=ordered.stream().mapToInt(c->c.z()-c.x()-2*(feet.get(c)-128)).summaryStatistics();
            int scale=Math.min(8,Math.min(680/(xs.getMax()-xs.getMin()+3),2*(row-64)/(ys.getMax()-ys.getMin()+5)));
            int left=385-(xs.getMax()-xs.getMin())*scale/2;
            for (var c:ordered) {
                int h=feet.get(c),x=left+(c.x()+c.z()-xs.getMin())*scale;
                int y=base+42+(c.z()-c.x()-2*(h-128)-ys.getMin())*scale/2;
                g.setColor(color(h).darker());g.fillPolygon(new int[]{x-scale,x,x+scale,x+scale,x,x-scale},
                        new int[]{y,y+scale/2,y,y+scale,y+scale+scale/2,y+scale},6);
                g.setColor(color(h));g.fillPolygon(new int[]{x-scale,x,x+scale,x},new int[]{y,y-scale/2,y,y+scale/2},4);
            }
            if (straight) {
                int y0=base+row-42;
                for(int i=0;i<66;i++) {
                    int h=feet.get(new Cell(A.x()*2+i,A.z()*2))-128;
                    g.setColor(new Color(0x357e81));g.fillRect(790+i*9,y0-9*h,9,9*h+12);
                }
                g.setColor(new Color(0xdd8137));g.setStroke(new BasicStroke(3));
                for(int i=0;i<32;i++) g.drawLine(799+i*18,y0-(int)Math.round(18*(TERRAIN.height(A.x()+i,0)-64)),
                        817+i*18,y0-(int)Math.round(18*(TERRAIN.height(A.x()+i+1,0)-64)));
            } else {
                var limits=ordered.stream().mapToInt(Cell::x).summaryStatistics();
                var zs=ordered.stream().mapToInt(Cell::z).summaryStatistics();
                int size=Math.min(11,275/(zs.getMax()-zs.getMin()+1));
                for (var c:ordered) {
                    int x=1100+(2*c.x()-limits.getMax()-limits.getMin())*size/2;
                    int y=base+row/2+(2*c.z()-zs.getMax()-zs.getMin())*size/2;
                    g.setColor(color(feet.get(c)));g.fillRect(x,y,size-(c.x()&1),size-(c.z()&1));
                }
            }
            base+=row;
        }
        g.dispose();var out=PreviewPaths.resolve("village","profile");Files.createDirectories(out);
        ImageIO.write(image,"png",out.resolve(name+".png").toFile());
    }
}
