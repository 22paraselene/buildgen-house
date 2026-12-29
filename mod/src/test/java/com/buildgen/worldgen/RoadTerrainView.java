package com.buildgen.worldgen;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.CellSet.Cell;
import com.buildgen.geom.RectInt;
import com.buildgen.preview.PreviewPaths;
import com.buildgen.world.HousePlacer;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import javax.imageio.ImageIO;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;

final class RoadTerrainView {
    private static final int BORDER = 12, WIDTH = 2640, HEIGHT = 1440;
    private static final int INK = 0x203640, MUTED = 0x536974, PAPER = 0xf0f4f4, PANEL = 0xfcfdfd;
    private static final int ROAD = 0xf1bd68, WATER = 0x4f9fbe, STONE = 0x858781, GRASS = 0x88a56a;
    private static final int GLASS = 0x9fdae5, SECTION = 0x1b5166;
    private static final int FULL = 0xff, FLUID = 256, DETAIL = -1;
    private static final double ISO_U = .866, ISO_Y = 1.2;

    private RoadTerrainView() {}

    static void render(String name, String title, Map<ChunkPos, ProtoChunk> chunks, RoadNetwork.Result network,RoadProfile.Materials materials)
            throws IOException {
        var scene=read(chunks,network.tiles(),materials);
        draw(name,title,scene,false);
        draw(name+"-nw",title,scene,true);
    }

    static void village(String name, String title, Map<ChunkPos, ProtoChunk> chunks, RoadNetwork.Result network,
                        VillageSkeleton.Plan plan, VillageWorks works,List<FarmPlots.Field> fields,
                        List<com.buildgen.plan.WorldIntent> street) throws IOException {
        var occupied = CellSet.builder();
        for (var plot : plan.plots()) occupied.add(plot.bounds());
        for (var farm:fields) occupied.add(fieldBounds(farm));
        for (var c : network.tiles().keySet()) occupied.add(new RectInt(c.x(), c.x() + 1, c.z(), c.z() + 1));
        var bounds = occupied.build().bounds().orElseThrow().expand(8);
        var scene = read(chunks, network.tiles(), bounds, works.spaces().paving(),works.materials());
        var church = plan.plots().stream().filter(plot -> plot.request().id().equals("church")).findFirst();
        var camera = church.map(plot -> Camera.forEntrance(plot.site().outward())).orElse(Camera.SE);
        var section = church.map(plot -> Cut.atEntrance(plot, bounds));
        var image = new BufferedImage(WIDTH, 1750, BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(new Color(PAPER));
            g.fillRect(0, 0, image.getWidth(), image.getHeight());
            text(g, title, 42, 64, 39, true, INK);
            text(g, "街道设施  /  实际区块读回 · 自然地物生成前 · ROAD = "+works.materials().full(), 43, 105, 23, false, MUTED);
            var iso = panel(g, new Rectangle(40, 138, 1500, 1020), "01  /  村庄轴测",
                    "从" + camera.label + "侧观察 · 高度放大 1.2 倍");
            var top = panel(g, new Rectangle(1560, 138, 1040, 1020), "02  /  村庄俯视", "北 ↑   东 →   ·   虚线为教堂剖线");
            drawIso(g, iso, scene.rotated(camera));
            drawTop(g, top, scene);
            section.ifPresent(cut -> cut.mark(g, top, scene));
            var bottom = panel(g, new Rectangle(40, 1178, 2560, 450), "03  /  教堂入口纵剖",
                    section.map(Cut::caption).orElse("本样本未排下教堂"));
            section.ifPresent(cut -> cut.draw(g, bottom, scene));
            text(g, "道路与公共节点统一铺装 · 方块近似色", 43, 1678, 22, false, MUTED);
            swatch(g, 540, 1655, WATER, "地表水域");
            text(g, "裁切范围  X %d…%d   Z %d…%d   ·   地块与道路外扩 8 格".formatted(
                    bounds.x0(), bounds.x1() - 1, bounds.z0(), bounds.z1() - 1), 43, 1721, 23, false, MUTED);
        } finally {
            g.dispose();
        }
        var out = PreviewPaths.resolve("village", "square");
        Files.createDirectories(out);
        if (!ImageIO.write(image, "png", out.resolve(name + ".png").toFile())) throw new IOException("No PNG writer");
        if (name.equals("seed-3")) nodeDetails(chunks,network,plan,works);
        if (name.equals("seed-3-density-6") && !fields.isEmpty()) farmDetails(chunks,network,works,fields);
        if (name.equals("seed-3-density-8")) streetDetails(chunks,network,works,street);
    }

    static void trialSquare(Map<ChunkPos,ProtoChunk> chunks,RectInt box,int y) throws IOException {
        var out=PreviewPaths.resolve("village","square");
        Files.createDirectories(out);
        for (var chunk:chunks.values()) net.minecraft.world.level.levelgen.Heightmap.primeHeightmaps(chunk,
                net.minecraft.world.level.chunk.status.ChunkStatus.FINAL_HEIGHTMAPS);
        var scene=read(chunks,Map.of(),box,Map.of(),RoadTerrainTest.STONE);
        var image=new BufferedImage(1520,790,BufferedImage.TYPE_INT_RGB);
        var g=image.createGraphics();
        try {
            g.setColor(new Color(PAPER));g.fillRect(0,0,1520,790);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            text(g,"集会广场  /  原点试验 · 种子 3",34,51,32,true,INK);
            text(g,"试验入口施工片读回  ·  Y = "+y+"  ·  三格道路  ·  自然地物生成前",36,88,21,false,MUTED);
            drawIso(g,panel(g,new Rectangle(24,118,810,646),"轴测","东南视角"),scene);
            drawTop(g,panel(g,new Rectangle(850,118,646,646),"俯视","北 ↑   东 →"),scene);
        } finally {g.dispose();}
        ImageIO.write(image,"png",out.resolve("trial-square.png").toFile());
    }

    private static void streetDetails(Map<ChunkPos,ProtoChunk> chunks,RoadNetwork.Result network,VillageWorks works,
                                      List<com.buildgen.plan.WorldIntent> street) throws IOException {
        var labels=new java.util.LinkedHashMap<String,String>();
        labels.put("street.waymark","路口双灯标"); labels.put("street.lamp","路灯");
        labels.put("street.bench","街边长椅"); labels.put("street.hedge","短树篱"); labels.put("street.rail","护栏");
        labels.keySet().removeIf(k->street.stream().noneMatch(b->b.owner().equals(k)));
        if (labels.isEmpty()) return;
        int width=560*labels.size();
        var image=new BufferedImage(width,920,BufferedImage.TYPE_INT_RGB);
        var g=image.createGraphics();
        try {
            g.setColor(new Color(PAPER));g.fillRect(0,0,width,920);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            text(g,"道路附属  /  种子 3  ·  八栋沿街房屋",30,48,30,true,INK);
            text(g,"实际区块读回  ·  上：轴测   下：俯视   /   原地表，无附加铺装",30,82,20,false,MUTED);
            int i=0;
            for (var e:labels.entrySet()) {
                var b=street.stream().filter(o->o.owner().equals(e.getKey())).findFirst().orElseThrow();
                var p=b.pos();
                var s=read(chunks,network.tiles(),new RectInt(p.x()-6,p.x()+7,p.z()-6,p.z()+7),works.spaces().paving(),works.materials());
                var camera=Camera.SE;
                var state=HousePlacer.toBlockState(b.state());
                if (state.getBlock() instanceof net.minecraft.world.level.block.StairBlock)
                    camera=Camera.forEntrance(state.getValue(net.minecraft.world.level.block.StairBlock.FACING).getOpposite());
                var frame=panel(g,new Rectangle(12+560*i++,105,536,790),e.getValue(),"X = "+p.x()+"   Z = "+p.z());
                drawIso(g,new Rectangle(frame.x,frame.y,frame.width,330),s.rotated(camera));
                drawTop(g,new Rectangle(frame.x,frame.y+350,frame.width,320),s);
            }
        } finally {g.dispose();}
        ImageIO.write(image,"png",PreviewPaths.resolve("village","square","street-details.png").toFile());
    }

    static RectInt fieldBounds(FarmPlots.Field field) {
        var cells=CellSet.builder();
        for (var c:VillageWorks.columns(field)) cells.add(new RectInt(c.x(),c.x()+1,c.z(),c.z()+1));
        return cells.build().bounds().orElseThrow();
    }

    private static void farmDetails(Map<ChunkPos,ProtoChunk> chunks,RoadNetwork.Result network,VillageWorks works,List<FarmPlots.Field> fields) throws IOException {
        var image=new BufferedImage(850*fields.size(),1000,BufferedImage.TYPE_INT_RGB);
        var g=image.createGraphics();
        try {
            g.setColor(new Color(PAPER)); g.fillRect(0,0,image.getWidth(),image.getHeight());
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            text(g,"农庄耕地  /  种子 3  ·  六栋沿街房屋",30,50,32,true,INK);
            text(g,"区块读回  ·  原地表耕种，作物按种类着色  ·  未生成自然地物",32,88,21,false,MUTED);
            int i=0;
            for (var f:fields) {
                var s=read(chunks,network.tiles(),fieldBounds(f).expand(3),works.spaces().paving(),works.materials());
                var c=f.crops().iterator().next();
                var p=new BlockPos(c.x(),f.heights().get(c),c.z());
                var id=BuiltInRegistries.BLOCK.getKey(chunks.get(new ChunkPos(p)).getBlockState(p).getBlock()).getPath();
                var crop=switch(id) {case "wheat"->"小麦";case "potatoes"->"马铃薯";case "carrots"->"胡萝卜";case "beetroots"->"甜菜";default->id;};
                var ys=f.heights().values().stream().mapToInt(v->v).summaryStatistics();
                var frame=panel(g,new Rectangle(20+850*i++,110,810,870),"田块 "+i+"  /  Y = "+ys.getMin()+"…"+ys.getMax(),
                        crop+" "+f.crops().size()+" 格   ·   水源 "+f.water().size()+"   ·   堆肥桶 "+f.composters().size()+"   ·   田埂 "+f.path().size());
                drawIso(g,new Rectangle(frame.x,frame.y,frame.width,365),s);
                drawTop(g,new Rectangle(frame.x,frame.y+385,frame.width,365),s);
            }
        } finally {g.dispose();}
        ImageIO.write(image,"png",PreviewPaths.resolve("village","square","fields.png").toFile());
    }

    private static void nodeDetails(Map<ChunkPos,ProtoChunk> chunks,RoadNetwork.Result network,
                                    VillageSkeleton.Plan plan,VillageWorks works) throws IOException {
        var image=new BufferedImage(1950,940,BufferedImage.TYPE_INT_RGB);
        var g=image.createGraphics();
        try {
            g.setColor(new Color(PAPER));g.fillRect(0,0,1950,940);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            text(g,"公共节点  /  原版地形 3",30,49,31,true,INK);
            text(g,"实际区块读回  ·  统一铺面："+works.materials().full()+"   /   上：轴测   下：俯视",32,87,20,false,MUTED);
            int i=0;
            for (var p:plan.plots()) {
                if (p.request().role()!=VillageSkeleton.Role.CENTER && p.request().role()!=VillageSkeleton.Role.PUBLIC) continue;
                var box=p.bounds().expand(2);
                var scene=read(chunks,network.tiles(),box,works.spaces().paving(),works.materials());
                int left=20+645*i++;
                var label=switch(p.request().id()) {case "meeting_point"->"集会广场";case "garden"->"花园";case "fountain"->"喷泉";default->p.request().id();};
                var frame=panel(g,new Rectangle(left,110,620,805),label,"Y = "+p.site().groundY());
                drawIso(g,new Rectangle(frame.x,frame.y,frame.width,335),scene.rotated(Camera.forEntrance(p.site().outward())));
                drawTop(g,new Rectangle(frame.x,frame.y+350,frame.width,335),scene);
            }
        } finally { g.dispose(); }
        ImageIO.write(image,"png",PreviewPaths.resolve("village","square","details.png").toFile());
    }

    private static void draw(String name,String title,Scene scene,boolean reverse) throws IOException {
        var image = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
            g.setColor(new Color(PAPER));
            g.fillRect(0, 0, WIDTH, HEIGHT);
            text(g, title, 42, 64, 39, true, INK);
            text(g, "道路与地形  /  落块后区块读回 · 不含建筑", 43, 105, 23, false, MUTED);
            var iso = panel(g, new Rectangle(40, 138, 1500, 1130), "01  /  地形轴测", (reverse?"从西北侧观察":"从东南侧观察")+" · 遮挡按实际方块 · 高度放大 1.2 倍");
            var top = panel(g, new Rectangle(1560, 138, 1040, 1130), "02  /  地表俯视", "北 ↑   东 →   ·   只显示从上方看见的表层");
            drawIso(g, iso, reverse ? scene.rotated(Camera.NW) : scene);
            drawTop(g, top, scene);
            text(g, "裁切范围  X %d…%d   Z %d…%d   ·   路网外扩 %d 格".formatted(
                    scene.x0, scene.x0 + scene.w - 1, scene.z0, scene.z0 + scene.d - 1, BORDER),
                    43, 1386, 23, false, MUTED);
            swatch(g, 43, ROAD, "可见铺装");
            swatch(g, 249, WATER, "地表水域");
            swatch(g, 455, STONE, "天然岩面");
            swatch(g, 661, GRASS, "草地");
        } finally {
            g.dispose();
        }
        var out = PreviewPaths.resolve("village", "road-terrain");
        Files.createDirectories(out);
        if (!ImageIO.write(image, "png", out.resolve(name + ".png").toFile())) throw new IOException("No PNG writer");
    }

    private enum Camera {
        SE("东南"), SW("西南"), NW("西北"), NE("东北");

        private final String label;

        Camera(String label) { this.label = label; }

        static Camera forEntrance(Direction outward) {
            return switch (outward) {
                case NORTH -> NW;
                case SOUTH -> SE;
                case EAST -> NE;
                case WEST -> SW;
                default -> throw new IllegalArgumentException("Non-horizontal entrance " + outward);
            };
        }

        boolean swapsAxes() { return this == SW || this == NE; }

        double x(double x, double z, int w, int d) {
            return switch (this) { case SE -> x; case SW -> z; case NW -> w - x; case NE -> d - z; };
        }

        double z(double x, double z, int w, int d) {
            return switch (this) { case SE -> z; case SW -> w - x; case NW -> d - z; case NE -> x; };
        }

        AABB box(AABB b) {
            return new AABB(x(b.minX, b.minZ, 1, 1), b.minY, z(b.minX, b.minZ, 1, 1),
                    x(b.maxX, b.maxZ, 1, 1), b.maxY, z(b.maxX, b.maxZ, 1, 1));
        }
    }

    private record Cut(boolean alongX, int fixed, int first, int end, int door, int groundY, Direction outward) {
        static Cut atEntrance(VillageSkeleton.Plot plot, RectInt bounds) {
            var site = plot.site();
            var exit = plot.exit();
            var door = site.opening().iterator().next();
            int distance = Integer.MAX_VALUE;
            for (var cell : site.opening()) {
                int d = Math.abs(cell.x() - exit.x()) + Math.abs(cell.z() - exit.z());
                if (d < distance) { distance = d; door = cell; }
            }
            boolean x = site.outward().getStepX() != 0;
            var around = plot.bounds().expand(8).intersection(bounds).orElseThrow();
            return new Cut(x, x ? door.z() : door.x(), x ? around.x0() : around.z0(), x ? around.x1() : around.z1(),
                    x ? door.x() : door.z(), site.groundY(), site.outward());
        }

        String caption() {
            return "%s = %d  ·  门口 (%d, %d)  ·  落脚 Y = %d  ·  %s 侧朝外".formatted(
                    alongX ? "Z" : "X", fixed, alongX ? door : fixed, alongX ? fixed : door, groundY,
                    switch (outward) { case NORTH -> "北"; case SOUTH -> "南"; case EAST -> "东"; case WEST -> "西"; default -> "?"; });
        }

        void mark(Graphics2D g, Rectangle view, Scene s) {
            var p = TopProjection.of(view, s);
            int a = p.x((alongX ? first : fixed + .5) - s.x0);
            int b = p.z((alongX ? fixed + .5 : first) - s.z0);
            int c = p.x((alongX ? end : fixed + .5) - s.x0);
            int d = p.z((alongX ? fixed + .5 : end) - s.z0);
            var previous = g.getStroke();
            g.setStroke(new BasicStroke(5));
            g.setColor(Color.WHITE);
            g.drawLine(a, b, c, d);
            g.setStroke(new BasicStroke(3, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10, new float[]{10, 7}, 0));
            g.setColor(new Color(SECTION));
            g.drawLine(a, b, c, d);
            g.setStroke(previous);
        }

        void draw(Graphics2D g, Rectangle view, Scene s) {
            int low = Math.max(s.y0, groundY - 8), high = Math.max(low + 1, groundY + 3);
            for (int step = first; step < end; step++) {
                int x = (alongX ? step : fixed) - s.x0, z = (alongX ? fixed : step) - s.z0;
                for (int y = s.h - 1; y >= 0; y--) if (s.shape(x, y, z) != 0) {
                    high = Math.max(high, s.y0 + y + 1);
                    break;
                }
            }
            double scale = Math.min((double) (view.width - 64) / (end - first), (double) (view.height - 30) / (high - low));
            double left = view.getCenterX() - (end - first) * scale / 2, top = view.y + 28;
            for (int step = first; step < end; step++) {
                int x = (alongX ? step : fixed) - s.x0, z = (alongX ? fixed : step) - s.z0;
                for (int y = low; y < high; y++) {
                    int layer = y - s.y0, shape = s.shape(x, layer, z);
                    if (shape == 0) continue;
                    int i = s.index(x, layer, z);
                    g.setColor(new Color(s.colors[i]));
                    if (shape == DETAIL) {
                        for (var box : s.details.get(i)) {
                            double a = alongX ? box.minZ : box.minX, b = alongX ? box.maxZ : box.maxX;
                            if (a <= .5 && b >= .5) sectionCell(g, left, top, scale, step - first,
                                    high - y, alongX ? box.minX : box.minZ, alongX ? box.maxX : box.maxZ, box.minY, box.maxY);
                        }
                    } else {
                        // 对半格块取中剖面，从固定坐标正侧逼近网格边界。
                        for (int col = 0; col < 2; col++) for (int row = 0; row < 2; row++) {
                            double h = s.ceiling(x * 2 + (alongX ? col : 1), layer * 2 + row, z * 2 + (alongX ? 1 : col));
                            if (h > 0) sectionCell(g, left, top, scale, step - first, high - y,
                                    col * .5, (col + 1) * .5, row * .5, row * .5 + h);
                        }
                    }
                }
            }
            int marker = (int) Math.round(left + (door - first + .5) * scale);
            text(g, "▼ 入口", marker - 31, view.y + 18, 20, true, SECTION);
            g.setColor(new Color(SECTION));
            int floor = (int) Math.round(top + (high - groundY) * scale);
            g.drawLine(marker, floor - 4, marker, floor + 4);
        }

        private static void sectionCell(Graphics2D g, double left, double top, double scale, int x, int y,
                                        double minX, double maxX, double minY, double maxY) {
            int a = (int) Math.round(left + (x + minX) * scale), b = (int) Math.round(left + (x + maxX) * scale);
            int c = (int) Math.round(top + (y - maxY) * scale), d = (int) Math.round(top + (y - minY) * scale);
            g.fillRect(a, c, b - a, d - c);
        }
    }

    private record Scene(int x0, int z0, int w, int d, int y0, int h, short[] shapes, int[] colors,
                         Map<Integer, List<AABB>> details) {
        int index(int x, int y, int z) { return (y * d + z) * w + x; }

        Scene rotated(Camera camera) {
            if (camera == Camera.SE) return this;
            var result = new Scene(x0, z0, camera.swapsAxes() ? d : w, camera.swapsAxes() ? w : d, y0, h,
                    new short[shapes.length], new int[colors.length], new HashMap<>());
            var bits = new int[8];
            for (int bit = 0; bit < bits.length; bit++) {
                double x = .25 + .5 * (bit & 1), z = .25 + .5 * ((bit >> 1) & 1);
                bits[bit] = (bit & 4) | (int) (2 * camera.x(x, z, 1, 1)) | (int) (2 * camera.z(x, z, 1, 1)) << 1;
            }
            for (int y = 0; y < h; y++) for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) {
                int i = index(x, y, z), shape = shapes[i];
                if (shape == 0) continue;
                int j = result.index((int) camera.x(x + .5, z + .5, w, d), y, (int) camera.z(x + .5, z + .5, w, d));
                if (shape == DETAIL) result.details.put(j, details.get(i).stream().map(camera::box).toList());
                if (shape == DETAIL || shape == FULL || shape >= FLUID) result.shapes[j] = shapes[i];
                else for (int bit = 0; bit < bits.length; bit++) {
                    if ((shape & (1 << bit)) != 0) result.shapes[j] |= (short) (1 << bits[bit]);
                }
                result.colors[j] = colors[i];
            }
            return result;
        }

        int shape(int x, int y, int z) {
            return x < 0 || x >= w || y < 0 || y >= h || z < 0 || z >= d ? 0 : shapes[index(x, y, z)];
        }

        double ceiling(int x2, int y2, int z2) {
            int shape = shape(x2 >> 1, y2 >> 1, z2 >> 1);
            if (shape == DETAIL) return 0;
            int bit = (x2 & 1) | ((z2 & 1) << 1) | ((y2 & 1) << 2);
            if (shape < FLUID) return (shape & (1 << bit)) == 0 ? 0 : .5;
            return Math.clamp((shape - FLUID) / 16.0 - (y2 & 1) * .5, 0, .5);
        }
    }

    private static Scene read(Map<ChunkPos, ProtoChunk> chunks, Map<Cell, RoadProfile.Tile> tiles,RoadProfile.Materials materials) {
        int x0 = tiles.keySet().stream().mapToInt(Cell::x).min().orElseThrow();
        int z0 = tiles.keySet().stream().mapToInt(Cell::z).min().orElseThrow();
        int x1 = tiles.keySet().stream().mapToInt(Cell::x).max().orElseThrow() + 1;
        int z1 = tiles.keySet().stream().mapToInt(Cell::z).max().orElseThrow() + 1;
        return read(chunks, tiles, new RectInt(x0, x1, z0, z1).expand(BORDER), null,materials);
    }

    private static Scene read(Map<ChunkPos, ProtoChunk> chunks, Map<Cell, RoadProfile.Tile> tiles,
                              RectInt bounds, Map<Cell,Integer> plazas,RoadProfile.Materials materials) {
        int x0 = bounds.x0(), z0 = bounds.z0(), w = bounds.width(), d = bounds.height();
        boolean joint = plazas != null;
        var paving = joint ? HousePlacer.toBlockState(com.buildgen.plan.BlockSpec.of(materials.full())) : null;
        int area = Math.multiplyExact(w, d);
        var columns = new ProtoChunk[area];
        var tops = new int[area];
        int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE, minBuild = Integer.MAX_VALUE;
        var pos = new BlockPos.MutableBlockPos();
        for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) {
            int wx = x0 + x, wz = z0 + z, i = z * w + x;
            var at = new ChunkPos(wx >> 4, wz >> 4);
            var chunk = columns[i] = Objects.requireNonNull(chunks.get(at), () -> "Missing preview chunk " + at);
            int bottom = chunk.getMinBuildHeight();
            int top = chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE,wx,wz);
            tops[i] = top;
            if (top >= bottom) {
                low = Math.min(low, top);
                high = Math.max(high, top);
            }
            minBuild = Math.min(minBuild, bottom);
        }
        if (high < minBuild) return new Scene(x0, z0, w, d, minBuild, 1, new short[area], new int[area], Map.of());
        int y0 = Math.max(minBuild, low - 4), h = high - y0 + 1;
        int volume = Math.multiplyExact(area, h);
        var scene = new Scene(x0, z0, w, d, y0, h, new short[volume], new int[volume], new HashMap<>());
        var expected = new HashMap<RoadProfile.Tile, BlockState>();
        var palette = new IdentityHashMap<BlockState, Integer>();
        for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) {
            int wx = x0 + x, wz = z0 + z, i = z * w + x;
            var chunk = columns[i];
            var tile = tiles.get(new Cell(wx, wz));
            Integer plazaY = joint ? plazas.get(new Cell(wx,wz)) : null;
            for (int y = Math.max(y0, chunk.getMinBuildHeight()); y <= tops[i]; y++) {
                var state = chunk.getBlockState(pos.set(wx, y, wz));
                if (state.isAir()) continue;
                var roadState = tile != null && tile.blockY() == y
                        ? expected.computeIfAbsent(tile, key -> HousePlacer.toBlockState(key.spec(materials))) : null;
                boolean road = roadState != null && (joint ? state.equals(roadState) : state.getBlock() == roadState.getBlock());
                boolean plaza = plazaY!=null && y==plazaY-1 && state.equals(paving);
                var fluid = state.getFluidState();
                boolean water = state.getBlock() instanceof LiquidBlock && fluid.getType().isSame(Fluids.WATER);
                int j = scene.index(x, y - y0, z);
                int shape = water ? FLUID + Math.max(1, Math.round(16 * (y<tops[i] && chunk.getBlockState(pos.above()).getFluidState().getType().isSame(Fluids.WATER) ? 1 : fluid.getOwnHeight())))
                        : solidShape(state, chunk, pos, joint, scene.details, j);
                if (shape == 0) continue;
                scene.shapes[j] = (short) shape;
                int base = road || plaza ? (joint ? villageColor(state,chunk,pos) : ROAD) : water ? WATER
                        : palette.computeIfAbsent(state, s -> joint ? villageColor(s, chunk, pos) : terrainColor(s, chunk, pos));
                int noise = Math.floorMod((wx * 1973 ^ wz * 9277 ^ y * 2663) * 1543, 9) - 4;
                scene.colors[j] = shade(base, 1 + (water ? 0 : noise * (road ? .011 : .009)));
            }
        }
        return scene;
    }

    private static int solidShape(BlockState state, ProtoChunk chunk, BlockPos pos, boolean joint,
                                  Map<Integer, List<AABB>> details, int index) {
        var shape = joint ? state.getShape(chunk, pos) : state.getCollisionShape(chunk, pos);
        if (shape == Shapes.block()) return FULL;
        if (shape.isEmpty()) return 0;
        var boxes = shape.toAabbs();
        // 门、栏杆和玻璃板不一定覆盖任一半格采样点，必须保留原轮廓。
        if (joint && boxes.stream().anyMatch(b -> !halfGrid(b.minX) || !halfGrid(b.maxX) || !halfGrid(b.minY)
                || !halfGrid(b.maxY) || !halfGrid(b.minZ) || !halfGrid(b.maxZ))) {
            details.put(index, boxes);
            return DETAIL;
        }
        // 楼梯和半砖的边界都在半格上。记录占据体而非只记顶高，避免倒置形状在侧面被填实。
        int mask = 0;
        for (var box : boxes) for (int bit = 0; bit < 8; bit++) {
            double x = .25 + .5 * (bit & 1), z = .25 + .5 * ((bit >> 1) & 1), y = .25 + .5 * (bit >> 2);
            if (box.contains(x, y, z)) mask |= 1 << bit;
        }
        return mask;
    }

    private static boolean halfGrid(double value) { return value == 0 || value == .5 || value == 1; }

    private static int villageColor(BlockState state, ProtoChunk chunk, BlockPos pos) {
        var id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        if (id.equals("wheat")) return 0xe5be51;
        if (id.equals("lantern")) return 0xffc452;
        if (id.equals("oak_leaves")) return 0x4b773b;
        if (id.equals("carrots")) return 0xe79b4d;
        if (id.equals("potatoes")) return 0xabc451;
        if (id.equals("beetroots")) return 0xb36368;
        if (id.equals("dirt_path")) return 0xba935c;
        if (id.equals("composter")) return 0x844d28;
        if (id.endsWith("_fence")) return 0x906539;
        if (id.contains("glass")) return GLASS;
        if (id.equals("iron_bars")) return 0x657480;
        if (id.startsWith("deepslate") || id.startsWith("polished_deepslate")) return 0x4e5865;
        if (id.startsWith("stone_brick")) return 0xa6a29a;
        if (id.endsWith("_log") || id.endsWith("_wood")) return shade(terrainColor(state, chunk, pos), .78);
        return terrainColor(state, chunk, pos);
    }

    private static int terrainColor(BlockState state, ProtoChunk chunk, BlockPos pos) {
        var map = state.getMapColor(chunk, pos);
        if (map == net.minecraft.world.level.material.MapColor.GRASS) return GRASS;
        if (map == net.minecraft.world.level.material.MapColor.STONE) return STONE;
        int rgb = map.col;
        if (rgb == 0) return STONE;
        return (mix(rgb >> 16 & 255, 133) << 16) | (mix(rgb >> 8 & 255, 135) << 8) | mix(rgb & 255, 129);
    }

    private static int mix(int channel, int neutral) { return (3 * channel + neutral) / 4; }

    private record Projection(double scale, double left, double top) {
        int x(double x, double z) { return (int) Math.round(left + scale * ISO_U * (x - z)); }
        int y(double x, double y, double z) { return (int) Math.round(top + scale * (.5 * (x + z) - ISO_Y * y)); }
    }

    private static void drawIso(Graphics2D g, Rectangle view, Scene s) {
        double width = ISO_U * (s.w + s.d), height = .5 * (s.w + s.d) + ISO_Y * s.h;
        double scale = Math.min(view.width / width, view.height / height);
        var p = new Projection(scale, view.getCenterX() + scale * ISO_U * (s.d - s.w) / 2,
                view.getCenterY() + scale * (ISO_Y * s.h - .5 * (s.w + s.d)) / 2);
        var xs = new int[4];
        var ys = new int[4];
        // 视线朝 +X/+Y/+Z。能互相遮挡的格沿视线三个坐标均不减，故按坐标和由远至近绘制。
        for (int depth = 0; depth < s.w + s.d + s.h - 2; depth++) {
            for (int y = Math.max(0, depth - s.w - s.d + 2); y <= Math.min(s.h - 1, depth); y++) {
                int diagonal = depth - y;
                for (int z = Math.max(0, diagonal - s.w + 1); z <= Math.min(s.d - 1, diagonal); z++) {
                    int x = diagonal - z, i = s.index(x, y, z), shape = s.shapes[i];
                    if (shape == 0 || (s.shape(x + 1, y, z) == FULL && s.shape(x, y, z + 1) == FULL
                            && s.shape(x, y + 1, z) == FULL && shape == FULL)) continue;
                    int color = s.colors[i];
                    if (shape == DETAIL) {
                        drawDetails(g, p, xs, ys, s.details.get(i), color, x, y, z);
                        continue;
                    }
                    for (int bit : BACK_TO_FRONT) {
                        int x2 = 2 * x + (bit & 1), z2 = 2 * z + ((bit >> 1) & 1), y2 = 2 * y + (bit >> 2);
                        double h = s.ceiling(x2, y2, z2);
                        if (h == 0) continue;
                        double a = x2 * .5, b = y2 * .5, c = z2 * .5;
                        double e = a + .5, n = c + .5, upper = b + h;
                        double south = s.ceiling(x2, y2, z2 + 1);
                        if (south < h) face(g, p, xs, ys, shade(color, .79), a, upper, n, e, upper, n, e, b + south, n, a, b + south, n);
                        double east = s.ceiling(x2 + 1, y2, z2);
                        if (east < h) face(g, p, xs, ys, shade(color, .65), e, upper, c, e, upper, n, e, b + east, n, e, b + east, c);
                        if (h < .5 || s.ceiling(x2, y2 + 1, z2) == 0) {
                            face(g, p, xs, ys, color, a, upper, c, e, upper, c, e, upper, n, a, upper, n);
                        }
                    }
                }
            }
        }
    }

    private static final int[] BACK_TO_FRONT = {0, 1, 2, 4, 3, 5, 6, 7};

    private static void drawDetails(Graphics2D g, Projection p, int[] xs, int[] ys, List<AABB> boxes,
                                    int color, int x, int y, int z) {
        for (var box : boxes.stream().sorted(Comparator.comparingDouble(
                b -> b.minX + b.maxX + b.minY + b.maxY + b.minZ + b.maxZ)).toList()) {
            double a = x + box.minX, b = y + box.minY, c = z + box.minZ;
            double e = x + box.maxX, upper = y + box.maxY, n = z + box.maxZ;
            face(g, p, xs, ys, shade(color, .79), a, upper, n, e, upper, n, e, b, n, a, b, n);
            face(g, p, xs, ys, shade(color, .65), e, upper, c, e, upper, n, e, b, n, e, b, c);
            face(g, p, xs, ys, color, a, upper, c, e, upper, c, e, upper, n, a, upper, n);
        }
    }

    private static void face(Graphics2D g, Projection p, int[] xs, int[] ys, int color,
                             double ax, double ay, double az, double bx, double by, double bz,
                             double cx, double cy, double cz, double dx, double dy, double dz) {
        xs[0] = p.x(ax, az); ys[0] = p.y(ax, ay, az);
        xs[1] = p.x(bx, bz); ys[1] = p.y(bx, by, bz);
        xs[2] = p.x(cx, cz); ys[2] = p.y(cx, cy, cz);
        xs[3] = p.x(dx, dz); ys[3] = p.y(dx, dy, dz);
        g.setColor(new Color(color));
        g.fillPolygon(xs, ys, 4);
    }

    private record TopProjection(double left, double top, double scale) {
        static TopProjection of(Rectangle view, Scene s) {
            double scale = Math.min((double) view.width / s.w, (double) view.height / s.d);
            return new TopProjection(view.getCenterX() - s.w * scale / 2, view.getCenterY() - s.d * scale / 2, scale);
        }

        int x(double x) { return (int) Math.round(left + x * scale); }
        int z(double z) { return (int) Math.round(top + z * scale); }
    }

    private static void drawTop(Graphics2D g, Rectangle view, Scene s) {
        var p = TopProjection.of(view, s);
        for (int z = 0; z < 2 * s.d; z++) for (int x = 0; x < 2 * s.w; x++) {
            int y = s.h * 2 - 1;
            while (y >= 0 && s.ceiling(x, y, z) == 0) y--;
            if (y >= 0) {
                int rgb = shade(s.colors[s.index(x >> 1, y >> 1, z >> 1)], .84 + .16 * (y + 1) / (2 * s.h));
                topCell(g, p, rgb, x * .5, z * .5, (x + 1) * .5, (z + 1) * .5);
            }
            if (s.details.isEmpty()) continue;
            int bx = x >> 1, bz = z >> 1;
            double a = (x & 1) * .5, c = (z & 1) * .5;
            for (int by = (y + 1) / 2; by < s.h; by++) {
                if (s.shape(bx, by, bz) != DETAIL) continue;
                int i = s.index(bx, by, bz);
                int rgb = shade(s.colors[i], .84 + .16 * (by + 1) / s.h);
                for (var box : s.details.get(i)) {
                    double x0 = Math.max(a, box.minX), z0 = Math.max(c, box.minZ);
                    double x1 = Math.min(a + .5, box.maxX), z1 = Math.min(c + .5, box.maxZ);
                    if (x0 < x1 && z0 < z1) topCell(g, p, rgb, bx + x0, bz + z0, bx + x1, bz + z1);
                }
            }
        }
    }

    private static void topCell(Graphics2D g, TopProjection p, int color, double x0, double z0, double x1, double z1) {
        int x = p.x(x0), z = p.z(z0);
        g.setColor(new Color(color));
        g.fillRect(x, z, p.x(x1) - x, p.z(z1) - z);
    }

    private static Rectangle panel(Graphics2D g, Rectangle r, String heading, String subtitle) {
        g.setColor(new Color(PANEL));
        g.fillRoundRect(r.x, r.y, r.width, r.height, 24, 24);
        text(g, heading, r.x + 26, r.y + 43, 30, true, INK);
        text(g, subtitle, r.x + 26, r.y + 78, 21, false, MUTED);
        return new Rectangle(r.x + 25, r.y + 108, r.width - 50, r.height - 133);
    }

    private static void swatch(Graphics2D g, int x, int color, String label) {
        swatch(g, x, 1313, color, label);
    }

    private static void swatch(Graphics2D g, int x, int y, int color, String label) {
        g.setColor(new Color(color));
        g.fillRoundRect(x, y, 24, 24, 4, 4);
        text(g, label, x + 35, y + 21, 24, false, INK);
    }

    private static void text(Graphics2D g, String value, int x, int y, int size, boolean bold, int color) {
        g.setFont(new Font("Dialog", bold ? Font.BOLD : Font.PLAIN, size));
        g.setColor(new Color(color));
        g.drawString(value, x, y);
    }

    private static int shade(int rgb, double factor) {
        return (shadeChannel(rgb >> 16 & 255, factor) << 16) | (shadeChannel(rgb >> 8 & 255, factor) << 8)
                | shadeChannel(rgb & 255, factor);
    }

    private static int shadeChannel(int value, double factor) { return Math.min(255, (int) Math.round(value * factor)); }
}
