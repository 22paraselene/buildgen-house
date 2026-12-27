package com.buildgen.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import com.buildgen.style.MaterialSlot;
import net.minecraft.core.BlockPos;

/** Fits a symmetric arch band to the collision cross-sections of single Minecraft blocks. */
public record RoomRoofArch(int inset, double spring, double rise, double thickness,
        List<Point> curve, Glyphs glyphs) {
    private static final double EPSILON = 1e-8;
    private static final int HEIGHT = 1 << BlockPos.PACKED_Y_LENGTH;

    public record Point(double x, double y) {}

    public record Glyphs(char full, char bottom, char top, char bottomLeft, char bottomRight,
            char topLeft, char topRight) {
        Map<Integer, Character> masks() {
            return Map.of(15, full, 3, bottom, 12, top, 7, bottomLeft, 11, bottomRight,
                    13, topLeft, 14, topRight);
        }
    }

    public RoomRoofArch {
        curve = List.copyOf(curve);
        if (inset < 0 || !Double.isFinite(spring) || !Double.isFinite(rise) || !Double.isFinite(thickness)
                || rise <= 0 || thickness <= 0 || spring <= -HEIGHT || spring + rise + thickness >= HEIGHT
                || Math.max(0, spring + rise + thickness) - Math.min(0, spring) >= HEIGHT) {
            throw new ConfigException("arch needs nonnegative inset, positive rise and thickness, and elevations within the packed Y span");
        }
        if (curve.size() < 2 || !curve.getFirst().equals(new Point(0, 0))
                || !curve.getLast().equals(new Point(1, 1))) {
            throw new ConfigException("arch curve needs normalized endpoints [0,0] and [1,1]");
        }
        for (int i = 1; i < curve.size(); i++) {
            Point a = curve.get(i - 1), b = curve.get(i);
            if (!Double.isFinite(b.x()) || !Double.isFinite(b.y()) || b.x() <= a.x()
                    || b.x() > 1 || b.y() < a.y() || b.y() > 1) {
                throw new ConfigException("arch curve x must strictly increase and y must not descend between 0 and 1");
            }
        }
    }

    void validateTokens(Function<Character, ComponentProfile.TokenAction> resolve) {
        for (var shape : glyphs.masks().entrySet()) {
            var action = resolve.apply(shape.getValue());
            if (decodedMask(action) != shape.getKey() || action.slot() == null || action.chance() != 100) {
                throw new ConfigException("arch glyph '" + shape.getValue() + "' must resolve to unconditional slot shape mask "
                        + shape.getKey());
            }
        }
    }

    private static int decodedMask(ComponentProfile.TokenAction action) {
        var attrs = action.properties();
        return switch (action.kind()) {
            case MATERIAL -> 15;
            case SLAB -> attrs.containsKey("type") || action.slot() != null && action.slot().isSemanticRoofTile()
                    ? 0 : action.top() ? 12 : 3;
            case STAIR -> {
                if (attrs.containsKey("facing") || attrs.containsKey("half")
                        || action.slot() != null && action.slot().isSemanticRoofTile()
                        || MaterialSlot.ROOF_STAIRS.equals(action.slot()) && !action.top()
                        || action.shape() != null && !"straight".equalsIgnoreCase(action.shape())
                        || !"straight".equalsIgnoreCase(attrs.getOrDefault("shape", "straight"))
                        || action.connection() != null && action.connection() != TokenConnection.SINGLE) yield 0;
                yield switch (action.facing() == null ? TokenFacing.INTO_ROOM : action.facing()) {
                    case ALONG_TANGENT -> action.top() ? 14 : 7;
                    case AGAINST_TANGENT -> action.top() ? 13 : 11;
                    default -> 0;
                };
            }
            default -> 0;
        };
    }

    int span(int frameWidth) {
        long span = frameWidth - 2L * inset;
        if (span < 3) throw new ConfigException("arch net span " + span + " needs at least three columns (wall frame "
                + frameWidth + ", inset " + inset + " each side)");
        return (int) span;
    }

    String geometryGap(int frameWidth) {
        try {
            fit(span(frameWidth), false);
            return null;
        } catch (ConfigException gap) {
            return gap.getMessage();
        }
    }

    List<RoomRoofProfile.Cell> compile(int frameWidth, int frameStart) {
        int span = span(frameWidth);
        var half = fit(span, true);
        int start = frameStart + inset;
        var output = new ArrayList<RoomRoofProfile.Cell>();
        var shapes = glyphs.masks();
        for (int col = 0; col < span; col++) {
            boolean mirror = col >= half.size();
            State s = half.get(mirror ? span - col - 1 : col);
            for (int row = s.firstRow(); row <= s.lastRow(); row++) {
                int mask = s.mask(row);
                if (mask == 0) continue;
                if (mirror) mask = (mask & 5) << 1 | (mask & 10) >> 1;
                output.add(new RoomRoofProfile.Cell(start + col, row, shapes.get(mask)));
            }
        }
        return output;
    }

    private record Interval(int low, int high) {
        boolean at(int y) { return low <= y && y < high; }
        boolean touches(Interval other) { return Math.min(high, other.high) > Math.max(low, other.low); }
    }

    private record State(Interval left, Interval right, double error) {
        int firstRow() { return Math.floorDiv(Math.min(left.low, right.low), 2); }
        int lastRow() { return Math.floorDiv(Math.max(left.high, right.high) - 1, 2); }
        int mask(int row) {
            int y = 2 * row;
            return (left.at(y) ? 1 : 0) | (right.at(y) ? 2 : 0)
                    | (left.at(y + 1) ? 4 : 0) | (right.at(y + 1) ? 8 : 0);
        }
    }

    private record Step(State state, double loss, Step previous) {}

    private List<State> fit(int span, boolean retainPath) {
        int count = (span + 1) / 2;
        List<Step> previous = List.of();
        for (int col = 0; col < count; col++) {
            boolean crown = (span & 1) == 1 && col == count - 1;
            double innerLeft = inner(span, col + 0.25);
            double innerRight = inner(span, col + 0.75);
            List<Step> current = new ArrayList<>();
            for (Interval left : candidates(innerLeft)) for (Interval right : candidates(innerRight)) {
                if (!left.touches(right) || (crown && !left.equals(right))) continue;
                State state = new State(left, right, error(left, innerLeft) + error(right, innerRight));
                if (!representable(state)) continue;
                Step best = null;
                for (Step prior : previous) {
                    if (prior.state.right.touches(left) && (best == null || prior.loss < best.loss - EPSILON)) best = prior;
                }
                if (col == 0 || best != null) {
                    current.add(new Step(state, (best == null ? 0 : best.loss) + state.error, retainPath ? best : null));
                }
            }
            if (current.isEmpty()) throw new ConfigException("arch net span " + span
                    + " has no connected half-cell fit at column " + col + " from the left foot");
            previous = current;
        }
        if (!retainPath) return List.of();
        Step best = previous.getFirst();
        for (Step item : previous) if (item.loss < best.loss - EPSILON) best = item;
        var path = new ArrayList<State>(count);
        while (best != null) {
            path.add(best.state);
            best = best.previous;
        }
        return path.reversed();
    }

    private double inner(int span, double sample) {
        double x = (Math.min(sample, span - sample) - 0.25) / (span / 2.0 - 0.25);
        for (int i = 1; i < curve.size(); i++) {
            Point a = curve.get(i - 1), b = curve.get(i);
            if (x <= b.x) {
                return 2 * (spring + rise * (a.y + (b.y - a.y) * (x - a.x) / (b.x - a.x)));
            }
        }
        throw new IllegalStateException("half-cell sample outside normalized arch");
    }

    private List<Interval> candidates(double inner) {
        double outer = inner + 2 * thickness;
        var result = new ArrayList<Interval>();
        // At each half-column center, ceiling rounds the inner edge away from the opening.
        // A one-block tolerance lets a straight slab replace an unrepresentable quarter corner.
        int minimum = (int) Math.ceil(inner - EPSILON);
        int maximum = (int) Math.floor(inner + 2 + EPSILON);
        for (int low = minimum; low <= maximum; low++) {
            for (int high = Math.max(low + 1, (int) Math.ceil(outer - 2 - EPSILON));
                    high <= (int) Math.floor(outer + 2 + EPSILON); high++) {
                result.add(new Interval(low, high));
            }
        }
        return result;
    }

    private double error(Interval interval, double inner) {
        double low = interval.low - inner;
        double high = interval.high - (inner + 2 * thickness);
        return low * low + high * high;
    }

    private static boolean representable(State s) {
        // Continuous intervals are full on every intervening row; only the ends can be partial.
        return representableMask(s.mask(s.firstRow())) && representableMask(s.mask(s.lastRow()));
    }

    private static boolean representableMask(int mask) {
        return switch (mask) {
            case 3, 7, 11, 12, 13, 14, 15 -> true;
            default -> false;
        };
    }
}
