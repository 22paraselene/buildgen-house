package com.buildgen.preview;

import com.buildgen.plan.BlockIntent;
import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.HousePlan;
import com.buildgen.plan.LocalPos;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import javax.imageio.ImageIO;

/**
 * Test-only orthographic preview renderer for a generated house plan.
 *
 * <p>This reads {@link HousePlan#localIntents()} after the same priority
 * resolution the world compiler uses: at one position a higher priority wins,
 * identical states are deduplicated, and an equal-priority conflict is an
 * error. It never writes to a level and never calls production placement.</p>
 *
 * <p>This is a geometry check rather than a client screenshot: it shows block
 * ids, stairs/slab facing, and transparency; it has no textures, lighting
 * model, block model geometry, or ambient occlusion. Different scales are used
 * per view so that roof edges, deck undersides, and window columns can be
 * inspected offline.</p>
 */
public final class PlanPreviewRenderer {
    /** One block edge in the top and isometric views. */
    public static final int TOP_SCALE = 6;
    /** One block edge in the isometric cutaway views. */
    public static final int ISO_SCALE = 6;
    /** One block edge in the front and side views. */
    public static final int SIDE_SCALE = 4;

    private static final int MARGIN = 8;
    private static final int HEADER = 26;
    private static final int LEGEND_HEIGHT = 38;
    private static final int BACKGROUND = 0xFFF5F5F2;
    private static final int GLASS = 0x99A8D8E8;
    private static final int GLASS_OPAQUE = 0xFF7FA8C8;

    private PlanPreviewRenderer() {
    }

    /** One written PNG. */
    public record PreviewImage(String name, Path path, int width, int height, int paintedPixels) {
    }

    /** Summary of one render call. */
    public record PreviewResult(
            long seed,
            int nonAir,
            Map<String, Integer> blockCounts,
            List<PreviewImage> images) {
        public PreviewResult {
            blockCounts = Collections.unmodifiableMap(new TreeMap<>(blockCounts));
            images = List.copyOf(images);
        }
    }

    /**
     * Resolves the plan's local intents and writes the nine preview PNGs into
     * {@code outputDir}.
     */
    public static PreviewResult render(HousePlan plan, Path outputDir) throws IOException {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(outputDir, "outputDir");

        List<BlockIntent> resolved = resolve(plan.localIntents()).stream()
                .filter(intent -> !isAir(intent.state()))
                .toList();
        if (resolved.isEmpty()) {
            throw new IllegalStateException("plan has no non-air block intents");
        }

        List<BlockIntent> roof = resolved.stream()
                .filter(PlanPreviewRenderer::isRoofLayer)
                .toList();
        if (roof.isEmpty()) {
            throw new IllegalStateException("plan has no roof layer");
        }

        List<BlockIntent> cutaway = cutaway(resolved);
        if (cutaway.isEmpty()) {
            throw new IllegalStateException("plan has no cutaway blocks");
        }

        Files.createDirectories(outputDir);
        long seed = plan.resolvedSeed();

        List<PreviewImage> images = new ArrayList<>(9);
        images.add(write(outputDir, "top.png",
                renderTop(resolved, TOP_SCALE, "top", seed)));
        images.add(write(outputDir, "front.png",
                renderFront(resolved, SIDE_SCALE, "front", seed)));
        images.add(write(outputDir, "side.png",
                renderSide(resolved, SIDE_SCALE, "side", seed)));
        images.add(write(outputDir, "iso.png",
                renderIso(resolved, ISO_SCALE, "iso", seed)));

        images.add(write(outputDir, "roof-top.png",
                renderTop(roof, TOP_SCALE, "roof-top", seed)));
        images.add(write(outputDir, "roof-iso.png",
                renderIso(roof, ISO_SCALE, "roof-iso", seed)));

        images.add(write(outputDir, "cutaway.png",
                renderIso(cutaway, ISO_SCALE, "cutaway", seed)));
        images.add(write(outputDir, "cutaway-front.png",
                renderFront(cutaway, SIDE_SCALE, "cutaway-front", seed)));
        images.add(write(outputDir, "cutaway-top.png",
                renderTop(cutaway, TOP_SCALE, "cutaway-top", seed)));

        return new PreviewResult(seed, resolved.size(), histogram(resolved), images);
    }

    /**
     * Applies the compiler's conflict rule to local positions. A local position
     * maps one-to-one to a world position for a horizontal facing, so resolving
     * here produces the same winning state as {@code BlockIntentCompiler}.
     */
    static List<BlockIntent> resolve(List<BlockIntent> intents) {
        Map<LocalPos, BlockIntent> byPosition = new LinkedHashMap<>();
        for (BlockIntent intent : intents) {
            BlockIntent existing = byPosition.get(intent.pos());
            if (existing == null) {
                byPosition.put(intent.pos(), intent);
                continue;
            }
            if (existing.state().equals(intent.state())) {
                continue;
            }
            if (existing.priority() != intent.priority()) {
                if (intent.priority() > existing.priority()) {
                    byPosition.put(intent.pos(), intent);
                }
                continue;
            }
            throw new IllegalStateException("preview conflict at " + intent.pos()
                    + ": " + existing.state().id() + " (" + existing.owner() + ") vs "
                    + intent.state().id() + " (" + intent.owner() + ")");
        }
        return List.copyOf(byPosition.values());
    }

    /** Orthographic top view at {@code scale} pixels per block. */
    private static BufferedImage renderTop(
            List<BlockIntent> blocks, int scale, String view, long seed) {
        Bounds bounds = Bounds.of(blocks);
        int contentW = bounds.widthX() * scale;
        int contentH = bounds.widthZ() * scale;
        int width = imageWidth(contentW);
        int height = imageHeight(contentH);
        int contentX = (width - contentW) / 2;
        int contentY = HEADER + MARGIN;
        int[] pixels = canvas(width, height);

        blocks.stream()
                .sorted(Comparator.comparingInt((BlockIntent intent) -> intent.pos().y())
                        .thenComparingInt(intent -> intent.pos().right())
                        .thenComparingInt(intent -> intent.pos().forward()))
                .forEach(intent -> {
                    int x = contentX + (intent.pos().right() - bounds.minX()) * scale;
                    int y = contentY + (intent.pos().forward() - bounds.minZ()) * scale;
                    fillCell(pixels, width, height, x, y, scale, color(intent.state()));
                });
        return finish(pixels, width, height,
                title(seed, view, scale, blocks.size()), contentW, contentH);
    }

    /** Orthographic view from the entrance side at {@code scale} pixels per block. */
    private static BufferedImage renderFront(
            List<BlockIntent> blocks, int scale, String view, long seed) {
        Bounds bounds = Bounds.of(blocks);
        int contentW = bounds.widthX() * scale;
        int contentH = bounds.widthY() * scale;
        int width = imageWidth(contentW);
        int height = imageHeight(contentH);
        int contentX = (width - contentW) / 2;
        int contentY = HEADER + MARGIN;
        int[] pixels = canvas(width, height);

        blocks.stream()
                .sorted(Comparator.comparingInt((BlockIntent intent) -> -intent.pos().forward())
                        .thenComparingInt(intent -> intent.pos().right())
                        .thenComparingInt(intent -> intent.pos().y()))
                .forEach(intent -> {
                    int x = contentX + (intent.pos().right() - bounds.minX()) * scale;
                    int y = contentY + (bounds.maxY() - intent.pos().y()) * scale;
                    fillCell(pixels, width, height, x, y, scale, color(intent.state()));
                });
        return finish(pixels, width, height,
                title(seed, view, scale, blocks.size()), contentW, contentH);
    }

    /** Orthographic view from the positive-right side at {@code scale} pixels per block. */
    private static BufferedImage renderSide(
            List<BlockIntent> blocks, int scale, String view, long seed) {
        Bounds bounds = Bounds.of(blocks);
        int contentW = bounds.widthZ() * scale;
        int contentH = bounds.widthY() * scale;
        int width = imageWidth(contentW);
        int height = imageHeight(contentH);
        int contentX = (width - contentW) / 2;
        int contentY = HEADER + MARGIN;
        int[] pixels = canvas(width, height);

        blocks.stream()
                .sorted(Comparator.comparingInt((BlockIntent intent) -> intent.pos().right())
                        .thenComparingInt(intent -> intent.pos().forward())
                        .thenComparingInt(intent -> intent.pos().y()))
                .forEach(intent -> {
                    int x = contentX + (intent.pos().forward() - bounds.minZ()) * scale;
                    int y = contentY + (bounds.maxY() - intent.pos().y()) * scale;
                    fillCell(pixels, width, height, x, y, scale, color(intent.state()));
                });
        return finish(pixels, width, height,
                title(seed, view, scale, blocks.size()), contentW, contentH);
    }

    /**
     * A simple 2:1 isometric view from the negative-right, negative-forward,
     * positive-height corner. Cubes are painted far to near with three visible
     * faces; no textures, lighting, or ambient occlusion are used.
     */
    private static BufferedImage renderIso(
            List<BlockIntent> blocks, int scale, String view, long seed) {
        int minSx = Integer.MAX_VALUE;
        int maxSx = Integer.MIN_VALUE;
        int minSy = Integer.MAX_VALUE;
        int maxSy = Integer.MIN_VALUE;
        for (BlockIntent intent : blocks) {
            int sx = isoX(intent.pos(), scale);
            int sy = isoY(intent.pos(), scale);
            minSx = Math.min(minSx, sx - scale);
            maxSx = Math.max(maxSx, sx + scale);
            minSy = Math.min(minSy, sy - scale);
            maxSy = Math.max(maxSy, sy + scale * 2);
        }

        int contentW = maxSx - minSx;
        int contentH = maxSy - minSy;
        int width = imageWidth(contentW);
        int height = imageHeight(contentH);
        int offsetX = (width - contentW) / 2 - minSx;
        int offsetY = HEADER + MARGIN - minSy;
        int[] pixels = canvas(width, height);

        blocks.stream()
                .sorted(Comparator.comparingInt((BlockIntent intent) -> intent.pos().y())
                        .thenComparingInt(intent -> -isoDepth(intent.pos())))
                .forEach(intent -> {
                    int sx = isoX(intent.pos(), scale) + offsetX;
                    int sy = isoY(intent.pos(), scale) + offsetY;
                    int base = color(intent.state());
                    if (base == 0) {
                        return;
                    }
                    int top = shade(base, 1.15);
                    int left = shade(base, 0.72);
                    int right = shade(base, 0.90);

                    fillPolygon(pixels, width, height,
                            new int[] {sx - scale, sx, sx, sx - scale},
                            new int[] {sy, sy + scale / 2, sy + 3 * scale / 2, sy + scale},
                            left);
                    fillPolygon(pixels, width, height,
                            new int[] {sx, sx + scale, sx + scale, sx},
                            new int[] {sy - scale / 2, sy, sy + scale, sy + scale / 2},
                            right);
                    fillPolygon(pixels, width, height,
                            new int[] {sx, sx + scale, sx, sx - scale},
                            new int[] {sy - scale / 2, sy, sy + scale / 2, sy},
                            top);
                });
        return finish(pixels, width, height,
                title(seed, view, scale, blocks.size()), contentW, contentH);
    }

    private static int imageWidth(int contentW) {
        return Math.max(contentW + 2 * MARGIN, 4 * 74 + 2 * MARGIN);
    }

    private static int imageHeight(int contentH) {
        return HEADER + MARGIN + contentH + 8 + LEGEND_HEIGHT + MARGIN;
    }

    private static String title(long seed, String view, int scale, int painted) {
        return "seed=" + seed + " " + view + " " + scale + "px/block non-air=" + painted;
    }

    private static int isoX(LocalPos pos, int scale) {
        return (pos.right() - pos.forward()) * scale;
    }

    private static int isoY(LocalPos pos, int scale) {
        return (pos.right() + pos.forward()) * (scale / 2) - pos.y() * scale;
    }

    private static int isoDepth(LocalPos pos) {
        return pos.right() + pos.forward();
    }

    private static PreviewImage write(Path outputDir, String name, BufferedImage image)
            throws IOException {
        Path path = outputDir.resolve(name);
        if (!ImageIO.write(image, "png", path.toFile())) {
            throw new IOException("no PNG image writer for " + path);
        }
        return new PreviewImage(name, path, image.getWidth(), image.getHeight(), countPainted(image));
    }

    /** Counts pixels changed from the flat canvas background, including the legend. */
    private static int countPainted(BufferedImage image) {
        int painted = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if (image.getRGB(x, y) != BACKGROUND) {
                    painted++;
                }
            }
        }
        return painted;
    }

    private static int[] canvas(int width, int height) {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("image size must be positive: " + width + "x" + height);
        }
        int[] pixels = new int[width * height];
        Arrays.fill(pixels, BACKGROUND);
        return pixels;
    }

    private static BufferedImage image(int[] pixels, int width, int height) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, width, height, pixels, 0, width);
        return image;
    }

    private static BufferedImage finish(
            int[] pixels, int width, int height, String title,
            int contentW, int contentH) {
        BufferedImage image = image(pixels, width, height);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setRenderingHint(
                    RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON);
            int contentX = (width - contentW) / 2;
            graphics.setColor(new Color(0x60A0A0A0, true));
            graphics.drawRect(contentX - 1, HEADER + MARGIN - 1,
                    contentW + 1, contentH + 1);
            graphics.setFont(new Font("Dialog", Font.BOLD, 12));
            graphics.setColor(new Color(0xFF202020));
            graphics.drawString(title, MARGIN, 17);
            drawLegend(graphics, width, height);
        } finally {
            graphics.dispose();
        }
        return image;
    }

    private static void drawLegend(Graphics2D graphics, int width, int height) {
        String[] labels = {"屋顶", "墙", "楼梯", "半砖", "玻璃", "门", "栏杆", "梯子"};
        int[] colors = {
            0xFF4A3320,
            0xFFB08050,
            0xFFC58A4A,
            0xFFD0A06A,
            GLASS_OPAQUE,
            0xFF9A6A38,
            0xFFA87848,
            0xFF8B6B3A
        };
        int columns = 4;
        int cellW = 74;
        int rowH = 16;
        int swatch = 10;
        int legendW = columns * cellW;
        int x0 = (width - legendW) / 2;
        int y0 = height - LEGEND_HEIGHT + 4;

        graphics.setFont(new Font("Dialog", Font.PLAIN, 11));
        for (int i = 0; i < labels.length; i++) {
            int x = x0 + (i % columns) * cellW;
            int y = y0 + (i / columns) * rowH;
            graphics.setColor(new Color(colors[i], true));
            graphics.fillRect(x, y, swatch, swatch);
            graphics.setColor(new Color(0xFF505050));
            graphics.drawRect(x, y, swatch, swatch);
            graphics.setColor(new Color(0xFF303030));
            graphics.drawString(labels[i], x + swatch + 4, y + swatch - 1);
        }
    }

    /** A filled square block face, scaled to one block edge. */
    private static void fillCell(
            int[] pixels, int width, int height, int x0, int y0, int scale, int argb) {
        for (int dy = 0; dy < scale; dy++) {
            for (int dx = 0; dx < scale; dx++) {
                blendPixel(pixels, width, height, x0 + dx, y0 + dy, argb);
            }
        }
    }

    /** Scanline fill for a small convex polygon with integer vertices. */
    private static void fillPolygon(
            int[] pixels, int width, int height, int[] xs, int[] ys, int argb) {
        int minY = Integer.MAX_VALUE;
        int maxY = Integer.MIN_VALUE;
        for (int y : ys) {
            minY = Math.min(minY, y);
            maxY = Math.max(maxY, y);
        }
        minY = Math.max(0, minY);
        maxY = Math.min(height - 1, maxY);

        List<Double> nodes = new ArrayList<>(4);
        for (int y = minY; y <= maxY; y++) {
            double scanY = y + 0.5;
            nodes.clear();
            for (int edge = 0; edge < xs.length; edge++) {
                int next = (edge + 1) % xs.length;
                double y0 = ys[edge];
                double y1 = ys[next];
                if ((y0 <= scanY && y1 > scanY) || (y1 <= scanY && y0 > scanY)) {
                    double x0 = xs[edge];
                    double x1 = xs[next];
                    nodes.add(x0 + (scanY - y0) * (x1 - x0) / (y1 - y0));
                }
            }
            nodes.sort(Double::compare);
            for (int i = 0; i + 1 < nodes.size(); i += 2) {
                int start = (int) Math.ceil(nodes.get(i) - 0.5);
                int end = (int) Math.floor(nodes.get(i + 1) - 0.5);
                for (int x = Math.max(0, start); x <= Math.min(width - 1, end); x++) {
                    blendPixel(pixels, width, height, x, y, argb);
                }
            }
        }
    }

    private static void blendPixel(int[] pixels, int width, int height, int x, int y, int argb) {
        if (x < 0 || x >= width || y < 0 || y >= height) {
            return;
        }
        int srcAlpha = argb >>> 24;
        if (srcAlpha == 0) {
            return;
        }
        int index = y * width + x;
        int dst = pixels[index];
        int dstAlpha = dst >>> 24;
        if (srcAlpha == 255 || dstAlpha == 0) {
            pixels[index] = argb;
            return;
        }

        int outAlpha = srcAlpha + dstAlpha * (255 - srcAlpha) / 255;
        int srcR = (argb >> 16) & 0xFF;
        int srcG = (argb >> 8) & 0xFF;
        int srcB = argb & 0xFF;
        int dstR = (dst >> 16) & 0xFF;
        int dstG = (dst >> 8) & 0xFF;
        int dstB = dst & 0xFF;
        int dstWeight = dstAlpha * (255 - srcAlpha) / 255;
        int outR = (srcR * srcAlpha + dstR * dstWeight) / outAlpha;
        int outG = (srcG * srcAlpha + dstG * dstWeight) / outAlpha;
        int outB = (srcB * srcAlpha + dstB * dstWeight) / outAlpha;
        pixels[index] = (outAlpha << 24) | (outR << 16) | (outG << 8) | outB;
    }

    /**
     * Base ARGB by block id. Wall oak, the default dark oak roof, stairs, slabs,
     * glass and air stay distinct; unknown ids fall back to magenta so a new
     * block cannot be mistaken for air.
     */
    private static int baseColor(String id) {
        if (id.equals("minecraft:air")) {
            return 0;
        }
        if (id.contains("glass")) {
            return GLASS;
        }
        if (id.contains("door")) {
            return 0xFF9A6A38;
        }
        if (id.contains("fence")) {
            return 0xFFA87848;
        }
        if (id.contains("ladder")) {
            return 0xFF8B6B3A;
        }
        if (id.contains("cobblestone") || id.contains("stone")) {
            return 0xFF7C7C7C;
        }
        if (id.contains("log")) {
            return 0xFF6B4626;
        }
        if (id.contains("dark_oak") && id.contains("stairs")) {
            return 0xFF3A2618;
        }
        if (id.contains("dark_oak") && id.contains("slab")) {
            return 0xFF2F1E14;
        }
        if (id.contains("dark_oak")) {
            return 0xFF4A3320;
        }
        if (id.contains("spruce") && id.contains("stairs")) {
            return 0xFF8A5136;
        }
        if (id.contains("oak") && id.contains("stairs")) {
            return 0xFFC58A4A;
        }
        if (id.contains("stairs")) {
            return 0xFFB07C48;
        }
        if (id.contains("spruce") && id.contains("slab")) {
            return 0xFF74422C;
        }
        if (id.contains("oak") && id.contains("slab")) {
            return 0xFFD0A06A;
        }
        if (id.contains("slab")) {
            return 0xFFB98A58;
        }
        if (id.contains("spruce")) {
            return 0xFF6B4634;
        }
        if (id.contains("planks")) {
            return 0xFFB08050;
        }
        return 0xFFFF00FF;
    }

    private static int color(BlockSpec spec) {
        int base = baseColor(spec.id());
        if (base == 0) {
            return 0;
        }
        return shade(base, propertyShade(spec));
    }

    /**
     * Stronger brightness for stairs and slabs by facing and half, so their
     * orientation remains readable at four pixels per block.
     */
    private static double propertyShade(BlockSpec spec) {
        double factor = 1.0;
        String facing = spec.property("facing").orElse("");
        factor *= switch (facing) {
            case "north" -> 1.18;
            case "south" -> 0.78;
            case "east" -> 1.08;
            case "west" -> 0.68;
            default -> 1.0;
        };
        String half = spec.property("half")
                .or(() -> spec.property("type"))
                .orElse("");
        factor *= switch (half) {
            case "top" -> 1.15;
            case "bottom" -> 0.78;
            case "upper" -> 1.08;
            case "lower" -> 0.88;
            default -> 1.0;
        };
        return factor;
    }

    private static int shade(int argb, double factor) {
        int alpha = argb >>> 24;
        if (alpha == 0) {
            return 0;
        }
        int red = clamp((int) Math.round(((argb >> 16) & 0xFF) * factor));
        int green = clamp((int) Math.round(((argb >> 8) & 0xFF) * factor));
        int blue = clamp((int) Math.round((argb & 0xFF) * factor));
        return (alpha << 24) | (red << 16) | (green << 8) | blue;
    }

    private static int clamp(int value) {
        return Math.max(0, Math.min(255, value));
    }

    private static boolean isAir(BlockSpec spec) {
        return spec.id().equals("minecraft:air");
    }

    private static boolean isRoofLayer(BlockIntent intent) {
        String owner = intent.owner();
        return "roof".equals(owner)
                || "roof.lower".equals(owner)
                || "roof.upper".equals(owner)
                || "component.dormer".equals(owner);
    }

    private static boolean isWall(BlockIntent intent) {
        String owner = intent.owner();
        return owner != null && (owner.equals("wall") || owner.startsWith("wall."));
    }

    private static boolean isGlass(BlockIntent intent) {
        return intent.state().id().contains("glass");
    }

    private static boolean isDoor(BlockIntent intent) {
        return intent.state().id().contains("door");
    }

    private static boolean isFence(BlockIntent intent) {
        return intent.state().id().contains("fence");
    }

    /**
     * Removes the near-side half of walls, roofs, doors, glass and fences so the
     * deck underside and stair well remain visible. Floors, stairs, slabs and
     * other structure stay.
     */
    private static List<BlockIntent> cutaway(List<BlockIntent> blocks) {
        int minForward = Integer.MAX_VALUE;
        int maxForward = Integer.MIN_VALUE;
        for (BlockIntent intent : blocks) {
            minForward = Math.min(minForward, intent.pos().forward());
            maxForward = Math.max(maxForward, intent.pos().forward());
        }
        int midForward = minForward + (maxForward - minForward) / 2;
        return blocks.stream()
                .filter(intent -> {
                    if (intent.pos().forward() > midForward) {
                        return true;
                    }
                    return !(isRoofLayer(intent) || isWall(intent)
                            || isGlass(intent) || isDoor(intent) || isFence(intent));
                })
                .toList();
    }

    private static Map<String, Integer> histogram(List<BlockIntent> blocks) {
        Map<String, Integer> counts = new TreeMap<>();
        for (BlockIntent block : blocks) {
            counts.merge(block.state().id(), 1, Integer::sum);
        }
        return counts;
    }

    /** Inclusive local bounds of all non-air intents. */
    private record Bounds(
            int minX, int maxX, int minY, int maxY, int minZ, int maxZ) {
        static Bounds of(List<BlockIntent> blocks) {
            int minX = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE;
            int minY = Integer.MAX_VALUE;
            int maxY = Integer.MIN_VALUE;
            int minZ = Integer.MAX_VALUE;
            int maxZ = Integer.MIN_VALUE;
            for (BlockIntent block : blocks) {
                LocalPos pos = block.pos();
                minX = Math.min(minX, pos.right());
                maxX = Math.max(maxX, pos.right());
                minY = Math.min(minY, pos.y());
                maxY = Math.max(maxY, pos.y());
                minZ = Math.min(minZ, pos.forward());
                maxZ = Math.max(maxZ, pos.forward());
            }
            return new Bounds(minX, maxX, minY, maxY, minZ, maxZ);
        }

        int widthX() {
            return maxX - minX + 1;
        }

        int widthY() {
            return maxY - minY + 1;
        }

        int widthZ() {
            return maxZ - minZ + 1;
        }
    }
}
