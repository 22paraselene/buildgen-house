package com.buildgen.plan;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fits every template whose {@code placement.type} is {@code shack} against the
 * open shed's three usable virtual wall lines. Positions are searched, not
 * authored: enlarge the shed or add another shack template and the packer
 * recomputes the layout. The side nearest the entrance is kept clear for walking.
 *
 * <p>Feasibility is checked on the actual footprint rectangles (including
 * sparse fixtures such as the anvil station), not only on their standing-row
 * tokens. A layout is accepted only when a four-neighbour walk from the open
 * entry row reaches a working cell in front of every fixture.</p>
 */
final class ShackFurniturePacker {
    enum Wall {
        /** Back virtual wall, opposite the entry side. */
        BACK,
        /** Left virtual wall (smaller tangent column). */
        LEFT,
        /** Right virtual wall (larger tangent column). */
        RIGHT
    }

    record Placement(ShackComponent.FurniturePiece piece, Wall wall,
            int startRow, int startCol) {
    }

    private record Option(Placement placement, int[] cells, int[] approach) {
    }

    private static final ConcurrentHashMap<String, List<Placement>> CACHE =
            new ConcurrentHashMap<>();

    private ShackFurniturePacker() {
    }

    static List<Placement> pack(int width, int depth, List<ShackComponent.FurniturePiece> pieces) {
        if (width < 3 || depth < 3 || pieces.isEmpty()) {
            return List.of();
        }
        StringBuilder cacheKey = new StringBuilder(width + "x" + depth);
        for (ShackComponent.FurniturePiece piece : pieces) {
            cacheKey.append('|').append(piece.id()).append(':').append(piece.width())
                    .append('x').append(piece.depth());
        }
        List<Placement> cached = CACHE.get(cacheKey.toString());
        if (cached != null) {
            return cached;
        }
        List<ShackComponent.FurniturePiece> ordered = new ArrayList<>(pieces);
        ordered.sort(Comparator.comparingInt((ShackComponent.FurniturePiece p) ->
                        p.width() * p.depth()).reversed()
                .thenComparing(ShackComponent.FurniturePiece::id));
        Search search = new Search(width, depth, ordered);
        search.dfs(0);
        List<Placement> result = search.best == null ? List.of() : List.copyOf(search.best);
        CACHE.put(cacheKey.toString(), result);
        return result;
    }

    private static final class Search {
        private final int width;
        private final int depth;
        private final int clearRows;
        private final List<ShackComponent.FurniturePiece> order;
        private final boolean[][] occupied;
        private final List<Option> current = new ArrayList<>();
        private List<Placement> best;
        private int bestReachable = -1;
        private final int targetReachable;
        private boolean done;

        Search(int width, int depth, List<ShackComponent.FurniturePiece> order) {
            this.width = width;
            this.depth = depth;
            // Two entry rows stay free of furniture: a full-width threshold and a turning row.
            this.clearRows = Math.min(2, Math.max(1, depth / 4));
            this.order = order;
            this.occupied = new boolean[depth][width];
            int blocked = 2; // the two front corner posts
            for (ShackComponent.FurniturePiece piece : order) {
                blocked += piece.width() * piece.depth();
            }
            this.targetReachable = Math.max(0, width * depth - blocked);
        }

        void dfs(int index) {
            if (done) {
                return;
            }
            if (index == order.size()) {
                evaluate();
                return;
            }
            List<Option> options = options(order.get(index));
            // BACK is generated last; try the back wall first so the natural corner pairing is
            // reached early. Side-wall alternatives follow in reverse generation order.
            for (int choice = options.size() - 1; choice >= 0; choice--) {
                Option option = options.get(choice);
                if (!fits(option.cells)) {
                    continue;
                }
                for (int cell : option.cells) {
                    occupied[cell / width][cell % width] = true;
                }
                current.add(option);
                dfs(index + 1);
                current.remove(current.size() - 1);
                for (int cell : option.cells) {
                    occupied[cell / width][cell % width] = false;
                }
                if (done) {
                    return;
                }
            }
        }

        private boolean fits(int[] cells) {
            for (int cell : cells) {
                if (occupied[cell / width][cell % width]) {
                    return false;
                }
            }
            return true;
        }

        private List<Option> options(ShackComponent.FurniturePiece piece) {
            int w = piece.width();
            int d = piece.depth();
            int usableRows = depth - clearRows;
            List<Option> result = new ArrayList<>();
            // Side walls first: their inward depth is horizontal. BACK handles the remaining cases.
            if (d < width && w <= usableRows) {
                for (int row = 0; row + w <= usableRows; row++) {
                    int[] cells = new int[w * d];
                    int at = 0;
                    for (int r = row; r < row + w; r++) {
                        for (int c = 0; c < d; c++) {
                            cells[at++] = r * width + c;
                        }
                    }
                    int[] approach = new int[w];
                    for (int i = 0; i < w; i++) {
                        approach[i] = (row + i) * width + d;
                    }
                    result.add(new Option(new Placement(piece, Wall.LEFT, row, 0),
                            cells, approach));
                }
                for (int row = 0; row + w <= usableRows; row++) {
                    int[] cells = new int[w * d];
                    int at = 0;
                    for (int r = row; r < row + w; r++) {
                        for (int c = width - d; c < width; c++) {
                            cells[at++] = r * width + c;
                        }
                    }
                    int[] approach = new int[w];
                    for (int i = 0; i < w; i++) {
                        approach[i] = (row + i) * width + (width - d - 1);
                    }
                    result.add(new Option(new Placement(piece, Wall.RIGHT, row, width - d),
                            cells, approach));
                }
            }
            if (w <= width && d <= usableRows) {
                // BACK is a real virtual wall line: the fixture's back row is always depth 0.
                int row = 0;
                for (int col = 0; col + w <= width; col++) {
                    int[] cells = new int[w * d];
                    int at = 0;
                    for (int r = row; r < row + d; r++) {
                        for (int c = col; c < col + w; c++) {
                            cells[at++] = r * width + c;
                        }
                    }
                    int[] approach = new int[w];
                    for (int i = 0; i < w; i++) {
                        approach[i] = (row + d) * width + col + i;
                    }
                    result.add(new Option(new Placement(piece, Wall.BACK, row, col),
                            cells, approach));
                }
            }
            return result;
        }

        private void evaluate() {
            // Free cells: no furniture and not a front corner post (bottom row corners).
            boolean[][] free = new boolean[depth][width];
            for (int r = 0; r < depth; r++) {
                for (int c = 0; c < width; c++) {
                    free[r][c] = !occupied[r][c]
                            && !(r == depth - 1 && (c == 0 || c == width - 1));
                }
            }
            boolean[][] reached = new boolean[depth][width];
            ArrayDeque<Integer> queue = new ArrayDeque<>();
            for (int c = 1; c < width - 1; c++) {
                if (free[depth - 1][c]) {
                    reached[depth - 1][c] = true;
                    queue.add((depth - 1) * width + c);
                }
            }
            int[][] steps = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            int reachable = 0;
            while (!queue.isEmpty()) {
                int at = queue.removeFirst();
                reachable++;
                int r = at / width;
                int c = at % width;
                for (int[] step : steps) {
                    int nr = r + step[0];
                    int nc = c + step[1];
                    if (nr < 0 || nr >= depth || nc < 0 || nc >= width
                            || !free[nr][nc] || reached[nr][nc]) {
                        continue;
                    }
                    reached[nr][nc] = true;
                    queue.add(nr * width + nc);
                }
            }
            for (Option chosen : current) {
                boolean access = false;
                for (int cell : chosen.approach) {
                    if (reached[cell / width][cell % width]) {
                        access = true;
                        break;
                    }
                }
                if (!access) {
                    return;
                }
            }
            if (reachable > bestReachable) {
                bestReachable = reachable;
                best = current.stream().map(Option::placement).toList();
                if (reachable >= targetReachable) {
                    done = true;
                }
            }
        }
    }
}
