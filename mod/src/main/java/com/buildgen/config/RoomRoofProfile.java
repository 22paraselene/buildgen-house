package com.buildgen.config;

import com.buildgen.style.MaterialSlot;
import com.buildgen.plan.RoomDimensions;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.minecraft.core.BlockPos;

/** Authored section cells: column across the ridge, row in block Y, no implicit infill. */
public record RoomRoofProfile(
        String id, RoofConfig.RidgeAxis ridgeAxis, Integer stretch, Across across, Overhang overhang, Columns ridge,
        Map<Character, ComponentProfile.TokenAction> tokens,
        Map<ComponentProfile.GlyphFamily, MaterialSlot> glyphSlots,
        Map<String, List<Pattern>> sections, Sequence sequence, int width) implements TokenTable {
    private static final int PACKED_HEIGHT = 1 << BlockPos.PACKED_Y_LENGTH;

    public RoomRoofProfile withAxis(RoofConfig.RidgeAxis axis) {
        return axis == ridgeAxis ? this : new RoomRoofProfile(id, axis, stretch, across, overhang, ridge,
                tokens, glyphSlots, sections, sequence, width);
    }

    public record Columns(int start, int end) {
        public Columns {
            if (start < 0 || end <= start) throw new ConfigException("room roof repeat range must be nonempty");
        }

        int size() { return end - start; }
    }

    public record Across(Columns left, Columns right, int rise) {
        public Across {
            if (left.end() >= right.start() || rise < 1) {
                throw new ConfigException("room roof across needs ordered disjoint slope ranges, a center and positive rise");
            }
        }

        long step() { return (long) left.size() + right.size(); }
    }

    public record Overhang(int left, int right) {
        static final Overhang NONE = new Overhang(0, 0);

        public Overhang {
            if (left < 0 || right < 0) throw new ConfigException("room roof overhang must not be negative");
        }
    }

    public record Slice(int baseY, List<String> grid, Integer levelStretch, boolean carry,
            boolean center, RoomRoofArch arch) {
        public Slice {
            grid = List.copyOf(grid);
            int width = grid.isEmpty() ? 0 : grid.getFirst().length();
            if (arch == null && (width == 0 || grid.stream().anyMatch(row -> row.length() != width))) {
                throw new ConfigException("room roof slice grid must be a nonempty rectangle");
            }
            if ((long) baseY + grid.size() - 1 > Integer.MAX_VALUE) {
                throw new ConfigException("room roof slice Y overflows: " + baseY);
            }
        }
    }

    public record Cell(int column, int relativeY, char glyph) {}

    public record Pattern(String name, List<Cell> cells, Integer levelStretch, Integer carryRow,
            boolean center, RoomRoofArch arch) {
        public Pattern { cells = List.copyOf(cells); }
    }

    public record Compiled(List<String> sequence, Map<String, List<Cell>> sections) {
        public Compiled {
            sequence = List.copyOf(sequence);
            sections = Map.copyOf(sections);
        }
    }

    public record BaySections(String axis, String span, String start, String end) {}

    public record Sequence(List<String> start, List<String> repeat, List<String> end, BaySections bays) {
        public Sequence(List<String> start, List<String> repeat, List<String> end) {
            this(start, repeat, end, null);
        }

        public Sequence {
            start = List.copyOf(start);
            repeat = List.copyOf(repeat);
            end = List.copyOf(end);
            if (start.isEmpty() && repeat.isEmpty() && end.isEmpty() && bays == null) {
                throw new ConfigException("room roof sequence must not be empty");
            }
        }

        public Sequence resolveBays(int step) {
            if (bays == null) return this;
            if (step < 3) throw new ConfigException("roof sequence.bays needs layout.bays for this room");
            var cycle = new ArrayList<String>(java.util.Collections.nCopies(step - 1, bays.span()));
            cycle.add(bays.axis());
            var tail = new ArrayList<String>(java.util.Collections.nCopies(step - 1, bays.span()));
            tail.add(bays.end());
            // One bay fits without an interior axis. All longer frames repeat whole bay modules.
            return new Sequence(List.of(bays.start()), cycle, tail, null);
        }

        public Sequence resolveBays(int step, long length) {
            if (bays != null && step >= 3 && length == step + 1L) {
                var single = new ArrayList<String>(java.util.Collections.nCopies(step + 1, bays.span()));
                single.set(0, bays.start());
                single.set(step, bays.end());
                return new Sequence(single, List.of(), List.of());
            }
            return resolveBays(step);
        }

        public Sequence resolveAisle(int step, int length) {
            if (bays == null || (length - 1) % step == 0) return resolveBays(step, length);
            List<String> sections = new ArrayList<>(length);
            int last = (length - 1) / step * step;
            for (int u = 0; u < length; u++) {
                sections.add(u == 0 ? bays.start() : u == length - 1 ? bays.end()
                        : u <= last && u % step == 0 ? bays.axis() : bays.span());
            }
            return new Sequence(sections, List.of(), List.of());
        }

        String gap(long length) {
            long fixed = (long) start.size() + end.size();
            long remaining = length - fixed;
            return (repeat.isEmpty() ? remaining == 0 : remaining >= repeat.size() && remaining % repeat.size() == 0)
                    ? null : "sequence cannot fit ridge length " + length + " (fixed "
                            + fixed + ", repeating unit " + repeat.size() + ")";
        }

        public List<String> expand(int length) {
            String gap = gap(length);
            if (gap != null) throw new ConfigException(gap);
            int remaining = length - start.size() - end.size();
            List<String> result = new ArrayList<>(length);
            result.addAll(start);
            if (!repeat.isEmpty()) {
                for (int i = 0; i < remaining; i += repeat.size()) result.addAll(repeat);
            }
            result.addAll(end);
            return List.copyOf(result);
        }
    }

    public RoomRoofProfile {
        Objects.requireNonNull(ridgeAxis, "ridgeAxis");
        tokens = Map.copyOf(tokens);
        glyphSlots = Map.copyOf(glyphSlots);
        sections = Map.copyOf(sections);
    }

    public static RoomRoofProfile of(String id, RoofConfig.RidgeAxis ridgeAxis, Integer stretch,
            Across across, Overhang overhang, Columns ridge,
            Map<Character, ComponentProfile.TokenAction> tokens,
            Map<ComponentProfile.GlyphFamily, MaterialSlot> glyphSlots,
            Map<String, Slice> slices, Map<String, List<String>> combinations, Sequence sequence) {
        String label = "roof.rooms." + id;
        if (slices.isEmpty() || combinations.isEmpty()) {
            throw new ConfigException(label + " needs named slices and sections");
        }
        int width = slices.values().stream().filter(slice -> slice.arch() == null).findFirst()
                .orElseThrow(() -> new ConfigException(label + " needs a drawn roof cover alongside the arch"))
                .grid().getFirst().length();
        int first = overhang.left();
        int limit = width - overhang.right();
        if ((long) limit - first < 3) {
            throw new ConfigException(label + " overhang leaves fewer than three wall-frame columns");
        }
        if (ridge != null && (ridge.start() <= first || ridge.end() >= limit || across != null
                && (ridge.start() < across.left().end() || ridge.end() > across.right().start()))) {
            throw new ConfigException(label + " ridge range needs a slope on each side and cannot overlap across ranges");
        }
        if (stretch != null && (!inside(stretch, first, limit) || across != null)) {
            throw new ConfigException(label + " stretch must be inside the source wall frame and is exclusive with across");
        }
        if (across != null && (across.left().start() < first || across.right().end() > limit)) {
            throw new ConfigException(label + " across ranges must be inside the source wall frame");
        }
        if (tokens.containsKey('.') && tokens.get('.').kind() != ComponentProfile.TokenKind.NONE) {
            throw new ConfigException(label + " reserves '.' for transparent cells");
        }
        Map<String, Pattern> patterns = new LinkedHashMap<>();
        for (var item : slices.entrySet()) {
            String name = item.getKey();
            Slice slice = item.getValue();
            if (slice.arch() != null) {
                if (name.isBlank()) throw new ConfigException(label + " needs a named arch slice");
                slice.arch().validateTokens(glyph -> TokenTable.resolveAction("room roof", id, glyph, tokens, glyphSlots));
                patterns.put(name, new Pattern(name, List.of(), null, null, false, slice.arch()));
                continue;
            }
            if (name.isBlank() || slice.grid().getFirst().length() != width) {
                throw new ConfigException(label + " needs named slices with common width " + width);
            }
            if (slice.levelStretch() != null && (across == null || slice.carry()
                    || !inside(slice.levelStretch(), first, limit))) {
                throw new ConfigException(label + " slice '" + name + "' level stretch needs across and an inner source column, without carry");
            }
            if (slice.carry() && across == null) {
                throw new ConfigException(label + " slice '" + name + "' carry requires across");
            }
            if (slice.center() && ((limit - first) % 2 == 0 || slice.carry() || slice.levelStretch() != null)) {
                throw new ConfigException(label + " slice '" + name + "' fit:center needs an odd source wall frame and no carry");
            }
            List<Cell> cells = new ArrayList<>();
            for (int row = 0; row < slice.grid().size(); row++) {
                int y = slice.baseY() + (slice.grid().size() - 1 - row);
                for (int x = 0; x < width; x++) {
                    char glyph = slice.grid().get(row).charAt(x);
                    var action = TokenTable.resolveAction("room roof", id, glyph, tokens, glyphSlots);
                    if (action.kind() == ComponentProfile.TokenKind.NONE) continue;
                    if ((action.kind() != ComponentProfile.TokenKind.MATERIAL
                            && action.kind() != ComponentProfile.TokenKind.STAIR
                            && action.kind() != ComponentProfile.TokenKind.SLAB)
                            || action.slot() == null || action.chance() != 100) {
                        throw new ConfigException(label + " token '" + glyph
                                + "' must place a material slot, slab or stair unconditionally");
                    }
                    if (slice.carry() && y == slice.baseY()
                            && (!inside(x, first, limit) || action.kind() != ComponentProfile.TokenKind.MATERIAL)) {
                        throw new ConfigException(label + " carry bottom row needs wall-frame material, not an eave, slab or stair");
                    }
                    if (slice.center() && !inside(x, first, limit)) {
                        throw new ConfigException(label + " fit:center slice '" + name + "' cannot occupy an eave column");
                    }
                    cells.add(new Cell(x, y, glyph));
                }
            }
            patterns.put(name, new Pattern(name, cells, slice.levelStretch(), slice.carry() ? slice.baseY() : null,
                    slice.center(), null));
        }
        Map<String, List<Pattern>> compiled = new LinkedHashMap<>();
        for (var entry : combinations.entrySet()) {
            String section = entry.getKey();
            if (section.isBlank() || entry.getValue().isEmpty()) {
                throw new ConfigException(label + " needs named, nonempty sections");
            }
            List<Pattern> parts = new ArrayList<>();
            for (String name : entry.getValue()) {
                Pattern pattern = patterns.get(name);
                if (pattern == null) throw new ConfigException(label + " unknown slice '" + name + "'");
                parts.add(pattern);
            }
            compiled.put(section, List.copyOf(parts));
        }
        RoomRoofProfile profile = new RoomRoofProfile(id, ridgeAxis, stretch, across, overhang, ridge,
                tokens, glyphSlots, compiled, sequence, width);
        profile.validateSequence(sequence);
        profile.compileSections(width, compiled.keySet(), false);
        return profile;
    }

    public void validateSequence(Sequence selected) {
        if (selected.bays() != null) {
            var bays = selected.bays();
            for (String name : List.of(bays.axis(), bays.span(), bays.start(), bays.end())) {
                if (!sections.containsKey(name)) throw new ConfigException("roof profile '" + id + "' unknown section '" + name + "'");
            }
            return;
        }
        for (List<String> part : List.of(selected.start(), selected.repeat(), selected.end())) {
            for (String section : part) if (!sections.containsKey(section)) {
                throw new ConfigException("roof profile '" + id + "' unknown section '" + section + "'");
            }
        }
    }

    private static boolean inside(int column, int first, int limit) {
        return first <= column && column < limit;
    }

    /** A room's width/depth are the clear cells; only the wall frame counts toward the aperture. */
    public String dimensionGap(RoomDimensions target) {
        return dimensionGap(target, sequence);
    }

    public String dimensionGap(RoomDimensions target, Sequence selected) {
        return dimensionGap(target, selected, 0);
    }

    public String dimensionGap(RoomDimensions target, Sequence selected, int step) {
        long width = 2L + (ridgeAxis == RoofConfig.RidgeAxis.X ? target.height() : target.width());
        long length = 2L + (ridgeAxis == RoofConfig.RidgeAxis.X ? target.width() : target.height());
        if (selected.bays() != null) {
            if (step < 3) return "roof sequence.bays needs layout.bays for this room";
            selected = selected.resolveBays(step, length);
        }
        String gap = sizeGap(width, length, selected);
        if (gap != null) return gap;
        var patterns = selectedNames(selected).stream().flatMap(name -> sections.get(name).stream()).distinct().toList();
        if (patterns.stream().anyMatch(part -> part.arch() != null)) {
            var site = com.buildgen.plan.HouseGenerator.SITE.bounds().orElseThrow();
            int maximumSpan = ridgeAxis == RoofConfig.RidgeAxis.X ? site.height() : site.width();
            int maximumLength = ridgeAxis == RoofConfig.RidgeAxis.X ? site.width() : site.height();
            if (width > maximumSpan || length > maximumLength) {
                return "arch room wall frame " + width + "×" + length
                        + " exceeds the generation site " + maximumSpan + "×" + maximumLength;
            }
        }
        for (Pattern part : patterns) {
            if (part.arch() == null) continue;
            gap = part.arch().geometryGap((int) width);
            if (gap != null) return "arch slice '" + part.name() + "': " + gap;
        }
        return null;
    }

    private String sizeGap(long span, long length, Sequence selected) {
        int frameWidth = width - overhang.left() - overhang.right();
        long extra = span - frameWidth;
        if (extra < 0 || (extra > 0 && stretch == null && across == null)) {
            return "roof section width " + frameWidth + " cannot fit projected width " + span;
        }
        if (across != null && extra % across.step() != 0) {
            return "roof section width " + frameWidth + " cannot fit projected width " + span
                    + " (transverse repeat unit " + across.step() + ", extra " + extra + ")";
        }
        long drawnWidth = span + overhang.left() + overhang.right();
        if (drawnWidth > Integer.MAX_VALUE || length > Integer.MAX_VALUE
                || drawnWidth * length > Integer.MAX_VALUE) {
            return "roof drawn footprint exceeds valid area for projected size " + span + "×" + length;
        }
        String lengthGap = selected.gap(length);
        return lengthGap != null ? lengthGap : heightGap(extra);
    }

    public Compiled compile(int projectedWidth, int projectedLength) {
        return compile(projectedWidth, projectedLength, RoofConfig.Part.FULL, sequence);
    }

    public Compiled compile(int projectedWidth, int projectedLength, RoofConfig.Part part, Sequence selected) {
        if (part != RoofConfig.Part.FULL) return compileHalf(projectedWidth, projectedLength, part, selected);
        String gap = sizeGap(projectedWidth, projectedLength, selected);
        if (gap != null) throw new ConfigException(gap);
        return new Compiled(selected.expand(projectedLength),
                compileSections(projectedWidth + overhang.left() + overhang.right(), selectedNames(selected), true));
    }

    private static java.util.Set<String> selectedNames(Sequence selected) {
        var names = new java.util.LinkedHashSet<>(selected.start());
        names.addAll(selected.repeat());
        names.addAll(selected.end());
        return names;
    }

    public int lowColumnOffset(RoofConfig.Part part) {
        return part == RoofConfig.Part.RIGHT ? 0 : overhang.left();
    }

    private Compiled compileHalf(int projectedWidth, int length, RoofConfig.Part part, Sequence selected) {
        String gap = halfSizeGap(projectedWidth, length, part, selected);
        if (gap != null) throw new ConfigException(gap);
        boolean left = part == RoofConfig.Part.LEFT;
        int natural = left ? ridge.start() - overhang.left() : width - overhang.right() - ridge.end();
        int extra = projectedWidth - natural;
        int step = across == null ? 0 : (left ? across.left() : across.right()).size();
        int count = step == 0 ? 0 : extra / step;
        long fullExtra = across == null ? 0 : count * across.step();
        long fullWidth = width + fullExtra;
        List<String> order = selected.expand(length);
        int ridgeShift = across == null ? 0 : count * across.left().size();
        int first = left ? 0 : ridge.end() + ridgeShift;
        int end = left ? ridge.start() + ridgeShift : (int) fullWidth;
        var filtered = new LinkedHashMap<String, List<Cell>>();
        var names = selectedNames(selected);
        for (String name : names) for (var pattern : sections.get(name)) if (pattern.arch() != null) {
            throw new ConfigException("section '" + name + "' uses arch slice '" + pattern.name()
                    + "', which needs a full transverse frame");
        }
        compileSections((int) fullWidth, names, true).forEach((name, cells) -> filtered.put(name, cells.stream()
                .filter(cell -> inside(cell.column(), first, end))
                .map(cell -> new Cell(cell.column() - first, cell.relativeY(), cell.glyph())).toList()));
        return new Compiled(order, filtered);
    }

    public String halfSizeGap(int projectedWidth, int length, RoofConfig.Part part, Sequence selected) {
        boolean left = part == RoofConfig.Part.LEFT;
        int natural = left ? ridge.start() - overhang.left() : width - overhang.right() - ridge.end();
        int extra = projectedWidth - natural;
        int step = across == null ? 0 : (left ? across.left() : across.right()).size();
        if (extra < 0 || extra > 0 && (step == 0 || extra % step != 0)) {
            return part + " half width " + natural + " cannot fit projected width "
                    + projectedWidth + " (transverse repeat unit " + step + ")";
        }
        long fullExtra = step == 0 ? 0 : (extra / step) * across.step();
        long fullWidth = width + fullExtra;
        if (fullWidth > Integer.MAX_VALUE || fullWidth * length > Integer.MAX_VALUE) {
            return "roof drawn footprint exceeds valid area for half-face width " + projectedWidth;
        }
        String gap = selected.gap(length);
        return gap == null ? heightGap(fullExtra) : gap;
    }

    private Map<String, List<Cell>> compileSections(int target, java.util.Set<String> names, boolean includeArches) {
        int extra = target - width;
        String gap = heightGap(extra);
        if (gap != null) throw new ConfigException(gap);
        int repetitions = across == null ? 0 : (int) (extra / across.step());
        Map<String, List<Cell>> result = new LinkedHashMap<>();
        var archCells = new LinkedHashMap<RoomRoofArch, List<Cell>>();
        for (String name : names) {
            Map<Point, Cell> cells = new LinkedHashMap<>();
            for (Pattern part : sections.get(name)) {
                if (part.arch() != null) continue;
                for (Cell cell : part.cells()) {
                    int x = cell.column();
                    if (part.center()) {
                        int sourceCenter = (overhang.left() + width - overhang.right() - 1) / 2;
                        int first = x + extra / 2 + (x > sourceCenter ? extra % 2 : 0);
                        int last = first + (x == sourceCenter ? extra % 2 : 0);
                        for (int col = first; col <= last; col++) put(cells, name, cell, col, 0, null);
                        continue;
                    }
                    Integer level = part.levelStretch() == null ? stretch : part.levelStretch();
                    if (extra == 0 || level != null) {
                        int start = x + (extra > 0 && x > level ? extra : 0);
                        int end = start + (extra > 0 && x == level ? extra : 0);
                        for (int col = start; col <= end; col++) put(cells, name, cell, col, 0, null);
                    } else {
                        placeSlope(cells, name, cell, part.carryRow(), repetitions);
                    }
                }
            }
            boolean[] covered = new boolean[target];
            for (Cell cell : cells.values()) if (cell.relativeY() >= 0) covered[cell.column()] = true;
            for (int col = overhang.left(); col < target - overhang.right(); col++) {
                if (!covered[col]) throw new ConfigException("roof.rooms." + id + " section '" + name
                        + "' has no roof cover at column " + col);
            }
            if (includeArches) for (Pattern part : sections.get(name)) {
                if (part.arch() == null) continue;
                try {
                    for (Cell cell : archCells.computeIfAbsent(part.arch(), arch ->
                            arch.compile(target - overhang.left() - overhang.right(), overhang.left()))) {
                        put(cells, name, cell, cell.column(), 0, null);
                    }
                } catch (ConfigException incompatible) {
                    throw new ConfigException("section '" + name + "' arch slice '" + part.name() + "': "
                            + incompatible.getMessage());
                }
            }
            result.put(name, List.copyOf(cells.values()));
        }
        return result;
    }

    private String heightGap(long extra) {
        long lift = across == null ? 0 : extra / across.step() * across.rise();
        int lowest = 0;
        long highest = 0;
        for (var parts : sections.values()) for (Pattern part : parts) for (Cell cell : part.cells()) {
            lowest = Math.min(lowest, cell.relativeY());
            long y = cell.relativeY();
            if (across != null && part.levelStretch() == null && !part.center() && inside(cell.column(),
                    across.left().start(), across.right().end())) y += lift;
            highest = Math.max(highest, y);
        }
        return highest - lowest >= PACKED_HEIGHT ? "roof relative height " + lowest + ".." + highest
                + " exceeds the packed Y span " + PACKED_HEIGHT : null;
    }

    private record Point(int column, int y) {}

    private void placeSlope(Map<Point, Cell> cells, String section, Cell cell, Integer carry, int count) {
        int x = cell.column();
        Columns left = across.left();
        Columns right = across.right();
        int leftExtra = count * left.size();
        if (x < left.start()) {
            put(cells, section, cell, x, 0, carry);
        } else if (x < left.end()) {
            for (int i = 0; i <= count; i++) {
                put(cells, section, cell, x + i * left.size(), (long) i * across.rise(), carry);
            }
        } else if (x < right.start()) {
            put(cells, section, cell, x + leftExtra, (long) count * across.rise(), carry);
        } else if (x < right.end()) {
            for (int i = 0; i <= count; i++) {
                put(cells, section, cell, x + leftExtra + i * right.size(), (long) (count - i) * across.rise(), carry);
            }
        } else {
            put(cells, section, cell, x + leftExtra + count * right.size(), 0, carry);
        }
    }

    private void put(Map<Point, Cell> cells, String section, Cell cell, int x, long rise, Integer carry) {
        long y = cell.relativeY() + rise;
        if (y > Integer.MAX_VALUE) throw new ConfigException("roof.rooms." + id + " section Y overflows: " + y);
        int first = carry != null && cell.relativeY() == carry ? carry : (int) y;
        for (long row = first; row <= y; row++) {
            Cell previous = cells.putIfAbsent(new Point(x, (int) row), new Cell(x, (int) row, cell.glyph()));
            if (previous != null && previous.glyph() != cell.glyph()) {
                throw new ConfigException("roof.rooms." + id + " section '" + section
                        + "' has conflicting glyphs at column " + x + ", relative Y " + row);
            }
        }
    }

    @Override
    public ComponentProfile.TokenAction actionAt(char token) {
        return TokenTable.resolveAction("room roof", id, token, tokens, glyphSlots);
    }
}
