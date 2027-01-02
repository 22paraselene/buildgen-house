package com.buildgen.preview;

import com.buildgen.plan.BlockIntent;
import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.HousePlan;
import com.buildgen.plan.LocalPos;
import com.buildgen.plan.BlockIntentCompiler;
import com.buildgen.plan.GenerationContext;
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
import java.util.TreeMap;
import javax.imageio.ImageIO;

/** Offline projections of compiled intents. Coordinates are local, state directions are world-facing. */
public final class PlanPreviewRenderer {
    /** One block edge in the top views. */
    public static final int TOP_SCALE = 32;
    /** Vertical block edge in the isometric views. */
    public static final int ISO_SCALE = 16;
    /** One block edge in the front and side views. */
    public static final int SIDE_SCALE = 32;

    static final int MARGIN = 8;
    static final int HEADER = 26;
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

    /** Horizontal grids display X/Z; vertical grids display X/Y. LocalPos.forward is Z. */
    public record GridSlice(boolean horizontal, int fixed, String title) {}

    public record GridPanel(String title, Map<LocalPos, BlockSpec> blocks) {}

    /** Exact sections without projection or occlusion, using a shared block scale and extent. */
    public static PreviewImage renderGrids(Path outputDir, String name, String title,
            List<GridSlice> slices, List<GridPanel> panels, List<String> notes) throws IOException {
        var positions = panels.stream().flatMap(panel -> panel.blocks().keySet().stream()).toList();
        if (positions.isEmpty() || slices.isEmpty()) throw new IllegalArgumentException("empty grid view");
        boolean horizontal = slices.getFirst().horizontal();
        int left = positions.stream().mapToInt(LocalPos::right).min().orElseThrow();
        int right = positions.stream().mapToInt(LocalPos::right).max().orElseThrow();
        int low = positions.stream().mapToInt(p -> horizontal ? p.forward() : p.y()).min().orElseThrow();
        int high = positions.stream().mapToInt(p -> horizontal ? p.forward() : p.y()).max().orElseThrow();
        int cell = horizontal ? 26 : 24;
        int gridW = (right - left + 1) * cell, gridH = (high - low + 1) * cell;
        int columnW = Math.max(gridW + 48, 170), rowH = gridH + 64;
        int width = Math.max(panels.size() * columnW + 32, 690);
        int height = 52 + slices.size() * rowH + 18 * (notes.size() + 2);
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(new Color(BACKGROUND, true));
            graphics.fillRect(0, 0, width, height);
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            graphics.setColor(new Color(0x202020));
            graphics.setFont(new Font("Dialog", Font.BOLD, 18));
            graphics.drawString(title, 16, 25);
            graphics.setFont(new Font("Dialog", Font.PLAIN, 12));
            graphics.drawString("One square = one block; X across, " + (horizontal ? "Z down" : "Y up"), 16, 44);
            int offset = (width - panels.size() * columnW) / 2;
            for (int row = 0; row < slices.size(); row++) {
                GridSlice slice = slices.get(row);
                if (slice.horizontal() != horizontal) throw new IllegalArgumentException("mixed grid axes");
                int yy = 52 + row * rowH;
                graphics.setColor(new Color(0x202020));
                graphics.setFont(new Font("Dialog", Font.BOLD, 13));
                graphics.drawString(slice.title(), 16, yy + 13);
                for (int i = 0; i < panels.size(); i++) {
                    GridPanel panel = panels.get(i);
                    int x0 = offset + i * columnW + 29;
                    int y0 = yy + 49;
                    graphics.setColor(new Color(0x202020));
                    graphics.setFont(new Font("Dialog", Font.BOLD, 12));
                    graphics.drawString(panel.title(), x0, yy + 30);
                    graphics.setFont(new Font("Monospaced", Font.PLAIN, 10));
                    for (int x = left; x <= right; x++) {
                        graphics.drawString(Integer.toString(x), x0 + (x - left) * cell + 4, y0 - 4);
                    }
                    for (int k = low; k <= high; k++) {
                        int y = y0 + (horizontal ? k - low : high - k) * cell;
                        graphics.setColor(new Color(0x202020));
                        graphics.drawString(Integer.toString(k), x0 - 22, y + cell / 2 + 4);
                        for (int x = left; x <= right; x++) {
                            LocalPos p = horizontal ? new LocalPos(x, slice.fixed(), k)
                                    : new LocalPos(x, k, slice.fixed());
                            drawGridCell(graphics, x0 + (x - left) * cell, y, cell, panel.blocks().get(p));
                        }
                    }
                }
            }
            int foot = 60 + slices.size() * rowH;
            graphics.setColor(new Color(0x202020));
            graphics.setFont(new Font("Dialog", Font.PLAIN, 12));
            graphics.drawString("Stairs: N/E/S/W (lowercase = top half); slab: _ bottom, ^ top; | wall, + bars.", 16, foot);
            graphics.drawString("g glass, B bell, K chain, L ladder. Directions use world states.", 16, foot + 18);
            for (int i = 0; i < notes.size(); i++) graphics.drawString(notes.get(i), 16, foot + 36 + i * 18);
        } finally {
            graphics.dispose();
        }
        Files.createDirectories(outputDir);
        return write(outputDir, name, image);
    }

    private static void drawGridCell(Graphics2D graphics, int x, int y, int size, BlockSpec state) {
        String mark = "";
        int paint = 0xFFFEFEFC;
        if (state != null && !isAir(state)) {
            String id = state.id();
            var facing = state.property("facing").orElse("?").substring(0, 1);
            paint = id.contains("deepslate") ? shade(0xFF455766, propertyShade(state))
                    : id.contains("stone_brick") ? shade(0xFFA69C8E, propertyShade(state))
                    : id.contains("iron_bars") || id.contains("chain") ? 0xFF667783
                    : id.contains("bell") || id.equals("minecraft:candle") ? 0xFFD8AE54
                    : id.endsWith("_bench") ? 0xFF754C2A
                    : id.equals("minecraft:bookshelf") ? 0xFF784052
                    : id.equals("minecraft:lectern") ? 0xFF67512D
                    : id.equals("minecraft:brewing_stand") ? 0xFF717080
                    : id.contains("glass") ? GLASS_OPAQUE
                    : id.startsWith("mcwroofs:") ? shade(0xFF634D3D, propertyShade(state)) : color(state);
            mark = id.contains("stairs") || id.startsWith("mcwroofs:")
                    ? state.property("half").orElse("").equals("top") ? facing : facing.toUpperCase(java.util.Locale.ROOT)
                    : id.contains("slab") ? switch (state.property("type").orElse("")) {
                        case "bottom" -> "_";
                        case "top" -> "^";
                        default -> "=";
                    }
                    : id.endsWith("_wall") ? "|" : id.contains("iron_bars") ? "+"
                    : id.contains("glass") ? "g" : id.contains("bell") ? "B"
                    : id.contains("chain") ? "K" : id.contains("ladder") ? "L"
                    : id.endsWith("_bench") ? facing.toUpperCase(java.util.Locale.ROOT)
                    : id.equals("minecraft:lectern") ? "T" : id.equals("minecraft:bookshelf") ? "#"
                    : id.equals("minecraft:candle") ? "*" : "";
        }
        graphics.setColor(new Color(paint, true));
        graphics.fillRect(x, y, size, size);
        graphics.setColor(new Color(0x9B9690));
        graphics.drawRect(x, y, size, size);
        if (!mark.isEmpty()) {
            int light = (((paint >> 16) & 255) * 3 + ((paint >> 8) & 255) * 6 + (paint & 255)) / 10;
            graphics.setColor(light < 130 ? Color.WHITE : new Color(0x202020));
            graphics.drawString(mark, x + size / 2 - 3, y + size / 2 + 4);
        }
    }

    /** Compile with the original context so state directions and local geometry agree. */
    public static PreviewResult render(HousePlan plan, GenerationContext context, Path outputDir) throws IOException {
        return render(plan, context, outputDir, null, 0, null, null, false);
    }

    static PreviewResult render(HousePlan plan, GenerationContext context, Path outputDir, Integer sliceY,
            int storeyHeight, String sample, String owner, boolean studio)
            throws IOException {
        return render(plan, context, outputDir, sliceY, storeyHeight, sample, owner, studio, 0);
    }

    static PreviewResult render(HousePlan plan, GenerationContext context, Path outputDir, Integer sliceY,
            int storeyHeight, String sample, String owner, boolean studio, int turnDegrees)
            throws IOException {
        if (turnDegrees != 0 && turnDegrees != 180) throw new IllegalArgumentException("preview turn must be 0 or 180");
        String buildingFacing = context.facing().getSerializedName();
        if (turnDegrees == 180) {
            // The plan already has world-facing states. Only the observation frame turns.
            context = new GenerationContext(context.blueprintId(), context.categoryId(), context.styleId(),
                    context.resolvedSeed(), context.origin(), context.facing().getOpposite(), context.style());
        }
        var orientation = context.orientation();
        var origin = context.origin();
        List<BlockIntent> resolved = new ArrayList<>();
        Map<LocalPos, BlockSpec> scene = new LinkedHashMap<>();
        for (var block : BlockIntentCompiler.compile(plan, context)) {
            if (isAir(block.state())) continue;
            int dx = block.pos().x() - origin.x(), dz = block.pos().z() - origin.z();
            var right = orientation.right();
            var forward = orientation.facing();
            LocalPos pos = new LocalPos(dx * right.getStepX() + dz * right.getStepZ(),
                    block.pos().y() - origin.y(), dx * forward.getStepX() + dz * forward.getStepZ());
            scene.put(pos, block.state());
            resolved.add(new BlockIntent(pos, block.state(), block.owner(), block.priority(), block.onlyIfReplaceable()));
        }
        if (resolved.isEmpty()) {
            throw new IllegalStateException("plan has no non-air block intents");
        }

        List<BlockIntent> roof = resolved.stream()
                .filter(PlanPreviewRenderer::isRoofLayer)
                .toList();
        boolean openAir = sample == null && roof.isEmpty() && com.buildgen.plan.RoofCatalog.NONE.equals(
                com.buildgen.plan.BuildingBlueprintRegistry.configFor(context.blueprintId()).roofKind());
        if (sample == null && !openAir && roof.isEmpty()) {
            throw new IllegalStateException("plan has no roof layer");
        }

        List<BlockIntent> cutaway = studio ? studioSection(resolved, storeyHeight)
                : sample == null ? cutaway(resolved) : roomSection(resolved, storeyHeight);
        if (cutaway.isEmpty()) {
            throw new IllegalStateException("plan has no cutaway blocks");
        }

        Files.createDirectories(outputDir);
        long seed = plan.resolvedSeed();

        var shapes = writeScene(outputDir, resolved, scene, orientation);
        String label = context.blueprintId() + " / " + context.styleId() + "   seed=" + seed
                + "   facing=" + buildingFacing + "   v" + plan.generatorVersion();
        if (turnDegrees != 0) label += "   viewTurn=" + turnDegrees;
        if (sample != null) label = sample + "   /   " + label;
        if (sliceY != null) {
            renderGrids(outputDir, "slice-y" + sliceY + ".png", label,
                    List.of(new GridSlice(true, sliceY, "Local Y = " + sliceY)),
                    List.of(new GridPanel("right / forward", scene)), List.of("See blocks.tsv for the compiled states."));
        }
        List<PreviewImage> images = new ArrayList<>();
        for (String name : List.of("top", "front", "side", "iso", "roof-top", "roof-iso",
                "cutaway", "cutaway-front", "cutaway-top")) {
            if ((sample != null || openAir) && name.startsWith("roof")) continue;
            var blocks = name.startsWith("roof") ? roof : name.startsWith("cutaway") ? cutaway : resolved;
            images.add(write(outputDir, name + ".png", project(blocks, shapes, studio && name.startsWith("cutaway") ? "studio-" + name : name, label)));
        }
        if (storeyHeight > 0) {
            for (int index = 0; index < plan.floors(); index++) {
                int base = index * storeyHeight;
                var layer = interior(resolved, base, storeyHeight);
                String prefix = sample == null ? "floor-" + (index + 1) : "room";
                for (String suffix : List.of("-top", "-iso")) {
                    String name = prefix + suffix;
                    images.add(write(outputDir, name + ".png", project(layer, shapes, name, label)));
                }
            }
        }
        if (owner != null) {
            var selected = resolved.stream().filter(i -> owner.equals(i.owner())).toList();
            if (selected.isEmpty()) {
                throw new IllegalArgumentException("No compiled blocks for " + owner + ". Available owners: "
                        + resolved.stream().map(BlockIntent::owner).distinct().sorted().toList());
            }
            // Preserve connections to the hidden part of the host.
            for (String view : List.of("owner-top", "owner-front", "owner-iso")) {
                images.add(write(outputDir, view + ".png", project(selected, shapes, view, owner + " / " + label)));
            }
        }
        return new PreviewResult(seed, resolved.size(), histogram(resolved), images);
    }

    // Only hide the neutral shell. Wall-mounted pieces and the complete flue remain visible.
    static List<BlockIntent> studioSection(List<BlockIntent> blocks, int height) {
        var shell = blocks.stream().filter(i -> !i.owner().startsWith("component.")).toList();
        Bounds b = Bounds.of(shell);
        return blocks.stream().filter(i -> i.owner().startsWith("component.") || i.pos().y() == 0
                || i.pos().y() < height && i.pos().forward() > b.minZ() && i.pos().right() < b.maxX()).toList();
    }

    /** Remove the ceiling and near half, including relief, even for profiles made entirely of walls. */
    private static List<BlockIntent> roomSection(List<BlockIntent> blocks, int height) {
        Bounds bounds = Bounds.of(blocks);
        int middle = Math.floorDiv(bounds.minZ() + bounds.maxZ(), 2);
        return blocks.stream().filter(i -> i.pos().y() < height && i.pos().forward() >= middle).toList();
    }

    /** Two rows above the walking surface keep doors and furniture visible without upper decks. */
    static List<BlockIntent> interior(List<BlockIntent> blocks, int floor, int height) {
        return blocks.stream().filter(i -> i.pos().y() >= floor && i.pos().y() < floor + Math.min(3, height))
                .toList();
    }

    private static Map<LocalPos,List<PreviewGeometry.Box>> writeScene(Path outputDir, List<BlockIntent> resolved,
            Map<LocalPos,BlockSpec> scene, com.buildgen.plan.Orientation orientation) throws IOException {
        var shapes = new LinkedHashMap<LocalPos, List<PreviewGeometry.Box>>();
        try (var out = Files.newBufferedWriter(outputDir.resolve("blocks.tsv"))) {
            out.write("right\ty\tforward\tid\tworld_properties\towner\tpriority\tonlyIfReplaceable\tboxes_16\n");
            for (var block : resolved) {
                LocalPos p = block.pos();
                var boxes = PreviewGeometry.boxes(p, scene, orientation);
                shapes.put(p, boxes);
                out.write(p.right() + "\t" + p.y() + "\t" + p.forward() + "\t" + block.state().id()
                        + "\t" + new TreeMap<>(block.state().properties()) + "\t" + block.owner()
                        + "\t" + block.priority() + "\t" + block.onlyIfReplaceable() + "\t" + boxes + "\n");
            }
        }
        return shapes;
    }

    /** 已经读回的区块方块，不重新调用单栋规划器。局部 +x 朝东，+forward 朝北。 */
    public static void renderVillage(Map<LocalPos,BlockSpec> scene, Path output, int sectionX, String label) throws IOException {
        Files.createDirectories(output);
        var orientation = com.buildgen.plan.Orientation.of(net.minecraft.core.Direction.NORTH);
        var blocks = new ArrayList<BlockIntent>();
        scene.forEach((pos,state) -> blocks.add(new BlockIntent(pos,state,"village",0)));
        var shapes = writeScene(output,blocks,scene,orientation);
        System.out.println("Unmapped village colors: " + scene.values().stream().map(BlockSpec::id).distinct()
                .filter(id -> baseColor(id) == 0xFFFF00FF).toList());
        write(output,"iso.png",project(blocks,shapes,"iso",label));
        write(output,"top.png",project(blocks,shapes,"top",label));
        var slice = blocks.stream().filter(b -> b.pos().right() == sectionX).toList();
        write(output,"section.png",project(slice,shapes,"side",label+"   X="+sectionX));
    }

    public static void gradeComparison(Map<LocalPos,BlockSpec> scene,Path output,String variant) throws IOException {
        villagePanel(scene,output,variant,false);
    }

    public static void automaticVillage(Map<LocalPos,BlockSpec> scene,Path output,long seed) throws IOException {
        villagePanel(scene,output,"seed-"+seed,true);
    }

    private static void villagePanel(Map<LocalPos,BlockSpec> scene,Path output,String variant,boolean automatic) throws IOException {
        Files.createDirectories(output);
        var orientation = com.buildgen.plan.Orientation.of(net.minecraft.core.Direction.NORTH);
        var shapes = new java.util.HashMap<LocalPos,List<PreviewGeometry.Box>>();
        var blocks = new ArrayList<BlockIntent>();
        scene.forEach((pos,state) -> {
            shapes.put(pos,PreviewGeometry.boxes(pos,scene,orientation));
            blocks.add(new BlockIntent(pos,state,"village",0));
        });
        var image = project(blocks,shapes,"iso",(automatic ? "Village " : "Grade ")+variant);
        if (automatic) {
            var top = project(blocks,shapes,"top","Village "+variant);
            var pair = new BufferedImage(1800,850,BufferedImage.TYPE_INT_RGB);
            var graphics = pair.createGraphics();
            graphics.setColor(new Color(BACKGROUND));
            graphics.fillRect(0,0,1800,850);
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            for (var view : List.of(image,top)) {
                int width = view==image ? 1060 : 740;
                double ratio = Math.min((double)width/view.getWidth(),780.0/view.getHeight());
                int w = (int)(view.getWidth()*ratio), h = (int)(view.getHeight()*ratio);
                graphics.drawImage(view,(view==image ? 0 : 1060)+(width-w)/2,60+(780-h)/2,w,h,null);
            }
            graphics.setColor(Color.DARK_GRAY);
            graphics.setFont(new Font("Dialog",Font.BOLD,26));
            graphics.drawString("BuildGen   /   "+variant,32,42);
            graphics.drawString("SOUTH  ↑",1080,42);
            graphics.dispose();
            write(output,variant+".png",pair);
            return;
        }
        var slice = blocks.stream().filter(b -> b.pos().right()==-5).toList();
        var section = project(slice,shapes,"side","X=-5");
        var panel = new BufferedImage(900,850,BufferedImage.TYPE_INT_RGB);
        var g = panel.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setColor(new Color(BACKGROUND));
        g.fillRect(0,0,900,850);
        g.drawImage(image,0,0,900,650,null);
        int h = section.getHeight()*900/section.getWidth();
        g.drawImage(section,0,850-h,900,h,null);
        g.setColor(Color.DARK_GRAY);
        g.setFont(new Font("Dialog",Font.BOLD,28));
        g.drawString(variant,28,50);
        g.dispose();
        write(output,variant+".png",panel);
    }

    static BufferedImage project(List<BlockIntent> blocks,
            Map<LocalPos, List<PreviewGeometry.Box>> shapes, String name, String label) {
        Bounds b = Bounds.of(blocks);
        boolean front = name.endsWith("front"), side = name.equals("side"), top = name.endsWith("top");
        boolean iso = !(front || side || top);
        int span = Math.max(b.widthY(), Math.max(b.widthX(), b.widthZ()));
        int zoom = name.startsWith("owner-") ? Math.clamp(16 / span, 1, 6) : name.startsWith("studio-") && span <= 18 ? 2 : 1;
        int scale = (iso ? ISO_SCALE : top ? TOP_SCALE : SIDE_SCALE) * zoom;
        int contentW = (iso ? b.widthX() + b.widthZ() : side ? b.widthZ() : b.widthX()) * scale;
        int contentH = (top ? b.widthZ() : b.widthY()) * scale + (iso ? contentW / 2 : 0);
        String title = label + "   " + name + "   " + blocks.size() + " blocks";
        var font = new Font("Dialog", Font.BOLD, 12);
        var metrics = new java.awt.font.FontRenderContext(null, true, true);
        int titleWidth = (int) Math.ceil(font.getStringBounds(title, metrics).getWidth());
        int w = Math.max(imageWidth(contentW), titleWidth + 4 * MARGIN);
        int h = imageHeight(contentH);
        int ox = (w - contentW) / 2, oy = HEADER + MARGIN;
        int[] pixels = canvas(w, h);
        // Camera at +right, +height, -forward. Sort cells, then disjoint sub-boxes within each cell.
        var ordered = new ArrayList<>(blocks);
        ordered.sort(Comparator.comparingInt(i -> {
            var p = i.pos();
            return front ? -p.forward() : side ? p.right() : top ? p.y() : p.right() - p.forward() + p.y();
        }));
        for (var block : ordered) {
            var p = block.pos();
            var parts = new ArrayList<>(shapes.get(p));
            parts.sort(Comparator.comparingInt(q -> {
                int x = q.x() + q.endX(), z = q.z() + q.endZ(), y = q.y() + q.endY();
                return front ? -z : side ? x : top ? y : x - z + 4 * y;
            }));
            for (var q : parts) {
                int x = (p.right() - b.minX()) * scale + q.x() * scale / 16;
                int z = (p.forward() - b.minZ()) * scale + q.z() * scale / 16;
                int y = (b.maxY() - p.y()) * scale + (16 - q.endY()) * scale / 16;
                int dx = (q.endX() - q.x()) * scale / 16, dz = (q.endZ() - q.z()) * scale / 16;
                int dy = (q.endY() - q.y()) * scale / 16;
                // Recessed surfaces of the same material need depth contrast in flat elevations.
                int depth = front ? z : side ? b.widthX() * scale - x - dx : top ? y : 0;
                int base = shade(baseColor(block.state().id()), 1 - Math.min(.38, .085 * depth / scale));
                if (iso) {
                    int u = ox + x + z, v = oy + y + (b.widthZ() * scale + x - z) / 2;
                    int mid = v + dx / 2, end = mid - dz / 2;
                    if (block.state().id().endsWith("_wall")) base = shade(base, .86);
                    fillPolygon(pixels, w, h, new int[]{u, u+dx, u+dx, u},
                            new int[]{v, mid, mid+dy, v+dy}, shade(base, .90));
                    fillPolygon(pixels, w, h, new int[]{u+dx, u+dx+dz, u+dx+dz, u+dx},
                            new int[]{mid, end, end+dy, mid+dy}, shade(base, .69));
                    fillPolygon(pixels, w, h, new int[]{u, u+dx, u+dx+dz, u+dz},
                            new int[]{v, mid, end, v-dz/2}, shade(base, 1.15));
                } else {
                    int width = side ? dz : dx, height = top ? dz : dy;
                    int sx = ox + (side ? z : x), sy = oy + (top ? z : y);
                    double light = 1 - (depth % scale) * .009 / zoom;
                    for (int row = 0; row < height; row++) {
                        for (int col = 0; col < width; col++) {
                            blendPixel(pixels, w, h, sx + col, sy + row,
                                    shade(base, light * (row == 0 || col == 0 ? .83 : 1)));
                        }
                    }
                }
            }
        }
        return finish(pixels, w, h, title, contentW, contentH);
    }

    private static int imageWidth(int contentW) {
        return Math.max(contentW + 2 * MARGIN, 640);
    }

    private static int imageHeight(int contentH) {
        return HEADER + MARGIN + contentH + 8 + LEGEND_HEIGHT + MARGIN;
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
        graphics.setFont(new Font("Dialog", Font.PLAIN, 12));
        graphics.drawString("Local axes: X right, Z forward, Y up.  World states and visual boxes: blocks.tsv", MARGIN, height - 24);
        graphics.drawString("Approximate colors, magenta = unmapped. Wall connections estimated when omitted.", MARGIN, height - 8);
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
        if (id.equals("minecraft:barrel") || id.contains("crafting_table") || id.contains("table")) return 0xFF864F31;
        if (id.equals("minecraft:light_gray_concrete")) return 0xFFB6BBC0;
        if (id.equals("minecraft:water")) return 0xFF429BD5;
        if (id.equals("minecraft:dirt")) return 0xFF886447;
        if (id.equals("minecraft:tripwire")) return 0xFF858984;
        if (id.equals("minecraft:copper_block")) return 0xFFBB6B4A;
        if (id.equals("minecraft:composter")) return 0xFF91653C;
        if (id.equals("minecraft:iron_block")) return 0xFFDBDBDA;
        if (id.equals("minecraft:raw_iron_block")) return 0xFFA68B73;
        if (id.equals("minecraft:iron_ore")) return 0xFF8A827A;
        if (id.equals("minecraft:coal_ore")) return 0xFF555759;
        if (id.equals("minecraft:magma_block")) return 0xFFA6461E;
        if (id.equals("minecraft:pumpkin")) return 0xFFD07A22;
        if (id.equals("minecraft:melon")) return 0xFF7FA632;
        if (id.equals("minecraft:loom")) return 0xFF9C7B52;
        if (id.equals("minecraft:target")) return 0xFFD8B898;
        if (id.equals("minecraft:blast_furnace") || id.equals("minecraft:smoker")) return 0xFF57585B;
        if (id.equals("minecraft:potted_azure_bluet")) return 0xFFCFA27B;
        if (id.equals("minecraft:water_cauldron")) return 0xFF475C68;
        if (id.equals("minecraft:anvil")) return 0xFF4C494A;
        if (id.equals("minecraft:brewing_stand")) return 0xFF997647;
        if (id.equals("minecraft:candle")) return 0xFFEADAAB;
        if (id.equals("minecraft:gravel")) return 0xFF928C8A;
        if (id.equals("minecraft:sand")) return 0xFFE1D3A0;
        if (id.equals("minecraft:clay")) return 0xFFA0A9B7;
        if (id.equals("minecraft:granite")) return 0xFF986E5E;
        if (id.equals("minecraft:andesite")) return 0xFF818385;
        if (id.equals("minecraft:diorite")) return 0xFFC7C5C1;
        if (id.endsWith("_ore")) return 0xFF696969;
        if (id.equals("minecraft:grass_block")) return 0xFF87AC52;
        if (id.equals("minecraft:coarse_dirt")) return 0xFF9A7653;
        if (id.equals("minecraft:moss_block")) return 0xFF697F3A;
        if (id.equals("minecraft:bell")) return 0xFFFFC343;
        if (id.equals("minecraft:poppy")) return 0xFFEA4C40;
        if (id.equals("minecraft:allium")) return 0xFFC084DC;
        if (id.equals("minecraft:oxeye_daisy")) return 0xFFFFF5D8;
        if (id.equals("minecraft:cherry_leaves")) return 0xFFF4A9C3;
        if (id.equals("minecraft:polished_andesite")) return 0xFF98999A;
        if (id.equals("minecraft:smooth_stone")) return 0xFFBABAB5;
        if (id.equals("minecraft:bricks") || id.equals("minecraft:brick_slab")) return 0xFFB06751;
        if (id.equals("minecraft:oxidized_copper") || id.equals("minecraft:oxidized_cut_copper_slab")) return 0xFF52A092;
        if (id.contains("flowering_azalea_leaves")) return 0xFF809C62;
        if (id.endsWith("_leaves")) return 0xFF557441;
        if (id.contains("birch")) return 0xFFD6BC83;
        if (id.endsWith("_bed")) return 0xFFA7A6AB;
        if (id.endsWith(":hay_block")) return 0xFFD6A742;
        if (id.endsWith(":jukebox") || id.endsWith(":lectern")) return 0xFF825236;
        if (id.endsWith(":scaffolding")) return 0xFFC49752;
        if (id.endsWith("campfire")) return 0xFFBE6D31;
        if (id.endsWith("chest")) return 0xFFB57937;
        if (id.contains("bookshelf")) return 0xFF784052;
        if (id.contains("lantern")) return 0xFFE3AA53;
        if (id.contains("torch")) return 0xFFF0BA55;
        if (id.equals("minecraft:snow_block")) return 0xFFE9EDF2;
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
        if (id.contains("deepslate")) return 0xFF445260;
        if (id.contains("stone_brick")) return 0xFFA69C90;
        if (id.contains("iron_bars") || id.contains("chain")) return 0xFF667783;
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
     * Extra state contrast for the symbolic grid slices.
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
                || owner.startsWith("roof.")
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
