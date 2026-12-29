package com.buildgen.worldgen;

import com.buildgen.geom.CellSet.Cell;
import com.buildgen.plan.GridPos;
import com.buildgen.preview.PreviewPaths;
import com.buildgen.world.HousePlacer;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import javax.imageio.ImageIO;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;

final class RoadNetworkView {
    private static final RoadProfile.Materials MATERIALS = new RoadProfile.Materials(
            "minecraft:stone_bricks", "minecraft:stone_brick_slab", "minecraft:stone_brick_stairs");
    private static final Color INK = new Color(0x183742), MUTED = new Color(0x4e6872),
            LOW = new Color(0x197e8b), HIGH = new Color(0xe6b347), SQUARE = new Color(0x8474a6),
            MISSING = new Color(0xe43d46), BACKGROUND = new Color(0xf0f3f4), PANEL = new Color(0xfcfdfd);
    private static final int WIDTH = 2200, PANEL_Y = 124, PANEL_H = 810;
    private static final double VERTICAL = 1.8;
    private static final Map<String,String> LABELS = Map.of("meeting_point", "集会广场", "church", "教堂前庭",
            "garden", "花园接入点", "fountain", "喷泉接入点");

    private enum Kind { ROAD, SQUARE, MISSING }

    // x/z 是半格左上角，y 是行走顶面；显示用的缺铺标记不是施工标高。
    private record Patch(int x, int z, double y, double bottom, Kind kind) {
        double west() { return x * .5 - .5; }
        double north() { return z * .5 - .5; }
    }

    private record Segment(GridPos a, GridPos b) {
        double fraction(Cell c) {
            double dx = (double)b.x() - a.x(), dz = (double)b.z() - a.z();
            double length2 = dx * dx + dz * dz;
            return length2 == 0 ? 0 : Math.clamp(((c.x() - a.x()) * dx + (c.z() - a.z()) * dz) / length2, 0, 1);
        }
    }

    private record Projection(boolean iso, double scale, double left, double top) {
        static double u(boolean iso, double x, double z) { return iso ? .866 * (x - z) : x; }
        static double v(boolean iso, double x, double y, double z) { return iso ? .5 * (x + z) - VERTICAL * y : z; }
        double x(double x, double z) { return left + scale * u(iso, x, z); }
        double y(double x, double y, double z) { return top + scale * v(iso, x, y, z); }

        static Projection fit(boolean iso, List<Patch> patches, List<VillageSkeleton.Node> landmarks, Rectangle view) {
            var bounds = new Rectangle2D.Double();
            boolean first = true;
            for (var p : patches) {
                for (double x : new double[]{p.west(), p.west() + .5}) {
                    for (double z : new double[]{p.north(), p.north() + .5}) {
                        double u = u(iso, x, z), v = v(iso, x, p.y(), z);
                        if (first) { bounds.setRect(u, v, 0, 0); first = false; }
                        bounds.add(u, v);
                        bounds.add(u, v(iso, x, p.bottom(), z));
                    }
                }
            }
            for (var landmark : landmarks) {
                var at = landmark.point();
                double u = u(iso, at.x(), at.z()), v = v(iso, at.x(), at.y(), at.z());
                if (first) { bounds.setRect(u, v, 0, 0); first = false; }
                bounds.add(u, v);
            }
            double scale = Math.min(35, Math.min((view.width - 156) / Math.max(1, bounds.width),
                    (view.height - 110) / Math.max(1, bounds.height)));
            return new Projection(iso, scale, view.getCenterX() - scale * bounds.getCenterX(),
                    view.getCenterY() - scale * bounds.getCenterY());
        }
    }

    private RoadNetworkView() {}

    static void render(String name, String title, VillageSkeleton.Plan plan, RoadRaster.Coverage cover,
                       Map<Cell,RoadProfile.Tile> tiles, List<String> issues) throws IOException {
        var landmarks = plan.nodes().stream().filter(n -> n.role() != VillageSkeleton.Role.JUNCTION).toList();
        double squareY = landmarks.stream().filter(n -> n.role() == VillageSkeleton.Role.CENTER)
                .mapToInt(n -> n.point().y()).findFirst().orElse(0);
        var segments = new ArrayList<Segment>();
        for (var edge : plan.streets()) for (int i = 1; i < edge.path().size(); i++) {
            segments.add(new Segment(edge.path().get(i - 1), edge.path().get(i)));
        }
        for (int i : cover.entries().keySet().stream().sorted().toList()) {
            var plot = plan.plots().get(i);
            segments.add(new Segment(plot.exit(), plot.access()));
        }

        var patches = new ArrayList<Patch>();
        var paving = cover.paving().difference(cover.square());
        int missing = 0, missingSquare = 0, stairs = 0, slabs = 0;
        if (!tiles.isEmpty()) Objects.requireNonNull(OverworldFixture.VANILLA);
        for (var c : paving.union(cover.square())) {
            boolean square = cover.square().contains(c.x(), c.z());
            var tile = tiles.get(c);
            if (tile == null) {
                if (square) missingSquare++;
                else missing++;
                double y = square ? squareY : guideY(c, segments, squareY);
                addFlat(patches, c, y, y - .12, Kind.MISSING);
                continue;
            }
            if (!square && tile.surface() == RoadProfile.Surface.STAIR) stairs++;
            if (!square && tile.surface() == RoadProfile.Surface.SLAB) slabs++;
            var state = HousePlacer.toBlockState(tile.spec(MATERIALS));
            var shape = state.getCollisionShape(EmptyBlockGetter.INSTANCE, new BlockPos(c.x(), tile.blockY(), c.z()));
            for (int x = 0; x < 2; x++) for (int z = 0; z < 2; z++) {
                double y = tile.blockY() + shape.max(Direction.Axis.Y, .25 + .5 * z, .25 + .5 * x);
                patches.add(new Patch(2 * c.x() + x, 2 * c.z() + z, y, tile.blockY(),
                        square ? Kind.SQUARE : Kind.ROAD));
            }
        }
        var heights = patches.stream().filter(p -> p.kind() == Kind.ROAD).mapToDouble(Patch::y).summaryStatistics();
        double low = heights.getCount() == 0 ? squareY : heights.getMin();
        double high = heights.getCount() == 0 ? squareY : heights.getMax();

        // 从 +X/+Z 一侧观察，半格列沿 X+Z 从远到近遮挡；屏幕 Y 还含标高，不能据此排序。
        patches.sort(Comparator.comparingLong((Patch p) -> (long)p.x() + p.z()).thenComparingInt(Patch::x));
        int shown = Math.min(issues.size(), 5);
        var image = new BufferedImage(WIDTH, 1090 + (shown == 0 ? 0 : 40 + shown * 27), BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(BACKGROUND);
            g.fillRect(0, 0, image.getWidth(), image.getHeight());
            text(g, title, 36, 58, 34, true, INK);
            text(g, "整张路网  /  仅路面与公共交接，不含地形、建筑或承托填方", 37, 94, 21, false, MUTED);

            panel(g, new Rectangle(32, PANEL_Y, 1280, PANEL_H), true, patches, landmarks, low, high);
            panel(g, new Rectangle(1330, PANEL_Y, 838, PANEL_H), false, patches, landmarks, low, high);
            legend(g, low, high, paving.size(), missing, stairs, slabs, cover.square().size(), missingSquare, plan.missing().size());
            if (shown > 0) {
                text(g, "诊断  /  " + issues.size() + " 项" + (shown < issues.size() ? "（仅显示前 " + shown + " 项）" : ""),
                        37, 1101, 21, true, INK);
                for (int i = 0; i < shown; i++) {
                    g.setFont(new Font("Dialog", Font.PLAIN, 19));
                    var message = issues.get(i).replace('\r', ' ').replace('\n', ' ');
                    while (g.getFontMetrics().stringWidth(message) > WIDTH - 110) {
                        message = message.substring(0, message.length() - 2).stripTrailing() + "…";
                    }
                    text(g, (i + 1) + " · " + message, 39, 1128 + i * 27, 19, false, MUTED);
                }
            }
        } finally {
            g.dispose();
        }
        var out = PreviewPaths.resolve("village", "network3d");
        Files.createDirectories(out);
        if (!ImageIO.write(image, "png", out.resolve(name + ".png").toFile())) throw new IOException("No PNG writer");
    }

    private static void addFlat(List<Patch> patches, Cell c, double y, double bottom, Kind kind) {
        for (int x = 0; x < 2; x++) for (int z = 0; z < 2; z++) {
            patches.add(new Patch(2 * c.x() + x, 2 * c.z() + z, y, bottom, kind));
        }
    }

    private static double guideY(Cell cell, List<Segment> segments, double fallback) {
        double best = Double.POSITIVE_INFINITY, result = fallback;
        for (var s : segments) {
            double t = s.fraction(cell);
            double dx = cell.x() - (s.a().x() + t * (s.b().x() - s.a().x()));
            double dz = cell.z() - (s.a().z() + t * (s.b().z() - s.a().z()));
            double d = dx * dx + dz * dz;
            if (d < best) {
                best = d;
                result = s.a().y() + t * (s.b().y() - s.a().y());
            }
        }
        return result;
    }

    private static void panel(Graphics2D g, Rectangle panel, boolean iso, List<Patch> patches,
                              List<VillageSkeleton.Node> landmarks, double low, double high) {
        g.setColor(PANEL);
        g.fillRoundRect(panel.x, panel.y, panel.width, panel.height, 24, 24);
        text(g, iso ? "01  /  踏面轴测" : "02  /  路网俯视", panel.x + 25, panel.y + 38, 25, true, INK);
        text(g, iso ? "竖向放大 1.8 倍 · 半格踏面" : "北 ↑  ·  东 →  ·  青到金表示踏面高度",
                panel.x + 25, panel.y + 69, 18, false, MUTED);
        var view = new Rectangle(panel.x + 8, panel.y + 82, panel.width - 16, panel.height - 94);
        var p = Projection.fit(iso, patches, landmarks, view);
        // 共边半格无需抗锯齿混入背景，否则平坦路面会产生假的网格缝。
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
        for (var q : patches) drawPatch(g, p, q, low, high);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        if (patches.isEmpty()) text(g, "无路面覆盖", (int)view.getCenterX() - 47, (int)view.getCenterY(), 20, false, MUTED);
        markLandmarks(g, p, view, landmarks);
        if (!iso && !patches.isEmpty()) {
            int x = panel.x + 25, y = panel.y + panel.height - 36;
            int len = (int)Math.round(10 * p.scale());
            if (len >= 8 && len <= 115) {
                g.setColor(INK);
                g.drawLine(x, y, x + len, y);
                g.drawLine(x, y - 4, x, y + 4);
                g.drawLine(x + len, y - 4, x + len, y + 4);
                text(g, "10 格", x, y + 20, 16, false, MUTED);
            }
        }
    }

    private static void drawPatch(Graphics2D g, Projection p, Patch q, double low, double high) {
        var color = switch (q.kind()) {
            case ROAD -> heightColor(low == high ? 0 : (q.y() - low) / (high - low));
            case SQUARE -> SQUARE;
            case MISSING -> MISSING;
        };
        double x = q.west(), z = q.north(), x1 = x + .5, z1 = z + .5, y = q.y(), b = q.bottom();
        if (p.iso()) {
            face(g, p, color.darker(), x, y, z1, x1, y, z1, x1, b, z1, x, b, z1);
            face(g, p, color.darker().darker(), x1, y, z, x1, y, z1, x1, b, z1, x1, b, z);
        }
        face(g, p, color, x, y, z, x1, y, z, x1, y, z1, x, y, z1);
    }

    private static void face(Graphics2D g, Projection p, Color color, double... xyz) {
        var path = new Path2D.Double();
        path.moveTo(p.x(xyz[0], xyz[2]), p.y(xyz[0], xyz[1], xyz[2]));
        for (int i = 3; i < xyz.length; i += 3) path.lineTo(p.x(xyz[i], xyz[i + 2]), p.y(xyz[i], xyz[i + 1], xyz[i + 2]));
        path.closePath();
        g.setColor(color);
        g.fill(path);
    }

    private static void markLandmarks(Graphics2D g, Projection p, Rectangle view, List<VillageSkeleton.Node> landmarks) {
        var placed = new ArrayList<Rectangle>();
        g.setFont(new Font("Dialog", Font.BOLD, 17));
        for (var n : landmarks) {
            var at = n.point();
            String label = LABELS.getOrDefault(n.id(), n.id()) + " · 规划 Y " + at.y();
            int x = (int)Math.round(p.x(at.x(), at.z())), y = (int)Math.round(p.y(at.x(), at.y(), at.z()));
            int w = g.getFontMetrics().stringWidth(label) + 18;
            var box = new Rectangle(x + 12, y - 36, w, 26);
            for (int dy : new int[]{-36, 11, -68, 43}) {
                box.setLocation(Math.clamp(x + 12, view.x, Math.max(view.x, view.x + view.width - w)),
                        Math.clamp(y + dy, view.y, view.y + view.height - box.height));
                if (placed.stream().noneMatch(box::intersects)) break;
            }
            placed.add(box);
            g.setColor(INK);
            g.draw(new Line2D.Double(x, y, box.x, box.getCenterY()));
            g.fillOval(x - 4, y - 4, 8, 8);
            g.setColor(PANEL);
            g.fillOval(x - 2, y - 2, 4, 4);
            g.fillRoundRect(box.x, box.y, box.width, box.height, 8, 8);
            g.setColor(INK);
            g.drawRoundRect(box.x, box.y, box.width, box.height, 8, 8);
            g.drawString(label, box.x + 9, box.y + 19);
        }
    }

    private static void legend(Graphics2D g, double low, double high, int total, int missing, int stairs, int slabs,
                               int square, int missingSquare, int absentPlots) {
        text(g, "道路踏面高度", 37, 978, 20, true, INK);
        if (total == missing) {
            text(g, "无已编译踏面", 212, 978, 20, false, MUTED);
        } else {
            for (int i = 0; i < 256; i++) {
                g.setColor(heightColor(low == high ? 0 : i / 255.0));
                g.fillRect(212 + i, 958, 1, 21);
            }
            text(g, low == high ? "Y " + level(low) : "Y " + level(low) + "  →  " + level(high), 485, 978, 20, false, INK);
        }
        swatch(g, 735, SQUARE, "广场接驳需求 · 不计铺装");
        swatch(g, 1120, MISSING, "缺失踏面 · 轴测高度仅供定位");
        text(g, "铺装覆盖  " + (total - missing) + " / " + total + " 格     ·     楼梯  " + stairs
                + "     ·     半砖  " + slabs + "     ·     缺铺  " + missing + "     ·     广场接驳  " + (square - missingSquare)
                + " / " + square + " 格     ·     骨架地块缺位  " + absentPlots + " 处",
                37, 1026, 21, false, INK);
    }

    private static void swatch(Graphics2D g, int x, Color color, String label) {
        g.setColor(color);
        g.fillRoundRect(x, 959, 22, 20, 5, 5);
        text(g, label, x + 33, 978, 20, false, INK);
    }

    private static Color heightColor(double t) {
        return new Color(mix(LOW.getRed(), HIGH.getRed(), t), mix(LOW.getGreen(), HIGH.getGreen(), t),
                mix(LOW.getBlue(), HIGH.getBlue(), t));
    }

    private static int mix(int a, int b, double t) { return (int)Math.round(a + (b - a) * t); }

    private static String level(double y) { return String.format(Locale.ROOT, "%.1f", y); }

    private static void text(Graphics2D g, String text, int x, int y, int size, boolean bold, Color color) {
        g.setFont(new Font("Dialog", bold ? Font.BOLD : Font.PLAIN, size));
        g.setColor(color);
        g.drawString(text, x, y);
    }
}
