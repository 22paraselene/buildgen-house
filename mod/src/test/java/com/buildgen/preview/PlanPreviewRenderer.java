package com.buildgen.preview;

import com.buildgen.plan.BlockIntent;
import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.HousePlan;
import com.buildgen.plan.LocalPos;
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
 * <p>One block is {@value #PIXELS_PER_BLOCK} pixels in every view. The renderer
 * shows block ids and stair/slab facing shades only; it has no textures,
 * lighting model, block model geometry, or ambient occlusion, so it is a
 * geometry check rather than a client screenshot.</p>
 */
public final class PlanPreviewRenderer {
    /** One block edge in every orthographic view and one iso axis step. */
    public static final int PIXELS_PER_BLOCK = 2;
    private static final int MARGIN = 2;
    private static final int BACKGROUND = 0xFFF5F5F2;
    private static final int GLASS = 0x99A8D8E8;

    private PlanPreviewRenderer() {
    }

    /** One written PNG. */
    public record PreviewImage(String name, Path path, int width, int height) {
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
     * Resolves the plan's local intents and writes {@code top.png},
     * {@code front.png}, {@code side.png} and {@code iso.png} into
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

        Bounds bounds = Bounds.of(resolved);
        Files.createDirectories(outputDir);

        List<PreviewImage> images = new ArrayList<>(4);
        images.add(write(outputDir, "top.png", renderTop(resolved, bounds)));
        images.add(write(outputDir, "front.png", renderFront(resolved, bounds)));
        images.add(write(outputDir, "side.png", renderSide(resolved, bounds)));
        images.add(write(outputDir, "iso.png", renderIso(resolved)));

        return new PreviewResult(plan.resolvedSeed(), resolved.size(), histogram(resolved), images);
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

    private static BufferedImage renderTop(List<BlockIntent> blocks, Bounds bounds) {
        int width = bounds.widthX() * PIXELS_PER_BLOCK;
        int height = bounds.widthZ() * PIXELS_PER_BLOCK;
        int[] pixels = canvas(width, height);

        blocks.stream()
                .sorted(Comparator.comparingInt((BlockIntent intent) -> intent.pos().y())
                        .thenComparingInt(intent -> intent.pos().right())
                        .thenComparingInt(intent -> intent.pos().forward()))
                .forEach(intent -> {
                    int x = (intent.pos().right() - bounds.minX()) * PIXELS_PER_BLOCK;
                    int z = (intent.pos().forward() - bounds.minZ()) * PIXELS_PER_BLOCK;
                    fillCell(pixels, width, x, z, color(intent.state()));
                });
        return image(pixels, width, height);
    }

    /** Looks at the entrance side: the camera sits at negative forward. */
    private static BufferedImage renderFront(List<BlockIntent> blocks, Bounds bounds) {
        int width = bounds.widthX() * PIXELS_PER_BLOCK;
        int height = bounds.widthY() * PIXELS_PER_BLOCK;
        int[] pixels = canvas(width, height);

        blocks.stream()
                .sorted(Comparator.comparingInt((BlockIntent intent) -> -intent.pos().forward())
                        .thenComparingInt(intent -> intent.pos().right())
                        .thenComparingInt(intent -> intent.pos().y()))
                .forEach(intent -> {
                    int x = (intent.pos().right() - bounds.minX()) * PIXELS_PER_BLOCK;
                    int y = (bounds.maxY() - intent.pos().y()) * PIXELS_PER_BLOCK;
                    fillCell(pixels, width, x, y, color(intent.state()));
                });
        return image(pixels, width, height);
    }

    /** Looks at the right side: the camera sits at positive right. */
    private static BufferedImage renderSide(List<BlockIntent> blocks, Bounds bounds) {
        int width = bounds.widthZ() * PIXELS_PER_BLOCK;
        int height = bounds.widthY() * PIXELS_PER_BLOCK;
        int[] pixels = canvas(width, height);

        blocks.stream()
                .sorted(Comparator.comparingInt((BlockIntent intent) -> intent.pos().right())
                        .thenComparingInt(intent -> intent.pos().forward())
                        .thenComparingInt(intent -> intent.pos().y()))
                .forEach(intent -> {
                    int x = (intent.pos().forward() - bounds.minZ()) * PIXELS_PER_BLOCK;
                    int y = (bounds.maxY() - intent.pos().y()) * PIXELS_PER_BLOCK;
                    fillCell(pixels, width, x, y, color(intent.state()));
                });
        return image(pixels, width, height);
    }

    /**
     * A simple 2:1 isometric view from the negative-right, negative-forward,
     * positive-height corner. Cubes are painted far to near with three visible
     * faces; no block model, texture, lighting, or ambient occlusion is used.
     */
    private static BufferedImage renderIso(List<BlockIntent> blocks) {
        int minSx = Integer.MAX_VALUE;
        int maxSx = Integer.MIN_VALUE;
        int minSy = Integer.MAX_VALUE;
        int maxSy = Integer.MIN_VALUE;
        for (BlockIntent intent : blocks) {
            int sx = isoX(intent.pos());
            int sy = isoY(intent.pos());
            minSx = Math.min(minSx, sx - PIXELS_PER_BLOCK);
            maxSx = Math.max(maxSx, sx + PIXELS_PER_BLOCK);
            minSy = Math.min(minSy, sy - PIXELS_PER_BLOCK / 2);
            maxSy = Math.max(maxSy, sy + 3 * PIXELS_PER_BLOCK / 2);
        }

        int offsetX = MARGIN - minSx;
        int offsetY = MARGIN - minSy;
        int width = maxSx - minSx + 1 + 2 * MARGIN;
        int height = maxSy - minSy + 1 + 2 * MARGIN;
        int[] pixels = canvas(width, height);
        int px = PIXELS_PER_BLOCK;

        blocks.stream()
                .sorted(Comparator.comparingInt((BlockIntent intent) -> -isoDepth(intent.pos()))
                        .thenComparingInt(intent -> intent.pos().y()))
                .forEach(intent -> {
                    int sx = isoX(intent.pos()) + offsetX;
                    int sy = isoY(intent.pos()) + offsetY;
                    int base = color(intent.state());
                    int top = shade(base, 1.18);
                    int left = shade(base, 0.66);
                    int right = shade(base, 0.88);

                    fillPolygon(pixels, width, height,
                            new int[] {sx - px, sx, sx, sx - px},
                            new int[] {sy, sy + px / 2, sy + 3 * px / 2, sy + px},
                            left);
                    fillPolygon(pixels, width, height,
                            new int[] {sx, sx + px, sx + px, sx},
                            new int[] {sy - px / 2, sy, sy + px, sy + px / 2},
                            right);
                    fillPolygon(pixels, width, height,
                            new int[] {sx, sx + px, sx, sx - px},
                            new int[] {sy - px / 2, sy, sy + px / 2, sy},
                            top);
                });
        return image(pixels, width, height);
    }

    private static int isoX(LocalPos pos) {
        return (pos.right() - pos.forward()) * PIXELS_PER_BLOCK;
    }

    private static int isoY(LocalPos pos) {
        return (pos.right() + pos.forward()) * (PIXELS_PER_BLOCK / 2)
                - pos.y() * PIXELS_PER_BLOCK;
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
        return new PreviewImage(name, path, image.getWidth(), image.getHeight());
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

    /** A 2x2 block cell, or one block-sized strip in the iso projection. */
    private static void fillCell(int[] pixels, int width, int x0, int y0, int argb) {
        int height = pixels.length / width;
        for (int dy = 0; dy < PIXELS_PER_BLOCK; dy++) {
            for (int dx = 0; dx < PIXELS_PER_BLOCK; dx++) {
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
     * Base ARGB by block id. Wall oak, roof spruce, stairs, slabs, glass and
     * air stay distinct; unknown ids fall back to magenta so a new block cannot
     * be mistaken for air.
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
        if (id.contains("cobblestone") || id.contains("stone")) {
            return 0xFF7C7C7C;
        }
        if (id.contains("log")) {
            return 0xFF6B4626;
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
            return 0xFF6B4A34;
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

    /** Brighter for north/top/upper, darker for south/west/bottom/lower. */
    private static double propertyShade(BlockSpec spec) {
        double factor = 1.0;
        String facing = spec.property("facing").orElse("");
        factor *= switch (facing) {
            case "north" -> 1.06;
            case "south" -> 0.96;
            case "east" -> 1.02;
            case "west" -> 0.90;
            default -> 1.0;
        };
        String half = spec.property("half")
                .or(() -> spec.property("type"))
                .orElse("");
        factor *= switch (half) {
            case "top" -> 1.08;
            case "bottom" -> 0.92;
            case "upper" -> 1.05;
            case "lower" -> 0.95;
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

    private static Map<String, Integer> histogram(List<BlockIntent> blocks) {
        Map<String, Integer> counts = new TreeMap<>();
        for (BlockIntent block : blocks) {
            counts.merge(block.state().id(), 1, Integer::sum);
        }
        return counts;
    }

    /** Inclusive local bounds of all non-air intents. */
    private record Bounds(int minX, int maxX, int minY, int maxY, int minZ, int maxZ) {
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