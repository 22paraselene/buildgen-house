package com.buildgen.plan;

import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.plan.ShackComponent.FurniturePiece;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.Direction;

/**
 * Plans the L-shaped blacksmith shack against the host's real exterior wall
 * contour near the entrance.
 *
 * <p>Tall fixtures (height &gt;= 2) are wall-backed candidates: their back row
 * must sit outside real wall cells. The two low fixtures form the return edge
 * far from the entrance, facing back toward it; their widths along the outward
 * axis determine how far the shack reaches. A constrained search places the
 * wall leg and the return leg, then the floor/passage is exactly the union of
 * each template's reserved footprint (body + two clearance rows, including
 * {@code ~} AIR depth) and the entry passage. No fixed square is assumed.</p>
 */
final class ShackFurniturePacker {
    enum Role {
        WALL_BACKED,
        RETURN_EDGE
    }

    private static final int MAX_WALL_NEAR = 12;
    /** Keeps the annex attached: oversized entry detours mean the wall pair was too far apart. */
    private static final int MAX_PASSAGE = 24;
    private static final int MIN_SIDE_REL = 2;
    private static final int VOLUME_TOP = 5;
    private static final Direction[] HORIZONTAL = {
            Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST
    };

    record Placement(FurniturePiece piece, Role role, Direction inward,
            Direction tangent, int originX, int originZ) {
        int x(int depth, int col) {
            return originX + inward.getStepX() * depth + tangent.getStepX() * col;
        }

        int z(int depth, int col) {
            return originZ + inward.getStepZ() * depth + tangent.getStepZ() * col;
        }

        CellSet bodyCells() {
            return rectangle(piece.depth(), piece.width());
        }

        CellSet clearanceCells() {
            CellSet.Builder out = CellSet.builder();
            for (int depth = piece.depth(); depth < piece.reservedDepth(); depth++) {
                for (int col = 0; col < piece.width(); col++) {
                    add(out, x(depth, col), z(depth, col));
                }
            }
            return out.build();
        }

        CellSet reservedCells() {
            return rectangle(piece.reservedDepth(), piece.width());
        }

        private CellSet rectangle(int depthCount, int width) {
            CellSet.Builder out = CellSet.builder();
            for (int depth = 0; depth < depthCount; depth++) {
                for (int col = 0; col < width; col++) {
                    add(out, x(depth, col), z(depth, col));
                }
            }
            return out.build();
        }
    }

    private record WallCandidate(Placement placement, CellSet reserved, CellSet body,
            CellSet clear, int minRel, int dirPenalty) {
    }

    private record Passage(CellSet floor, CellSet passage, List<CellSet.Cell> posts,
            CellSet eaveLip) {
    }

    private ShackFurniturePacker() {
    }

    static Optional<ShackPlan> plan(ComponentContext context, ComponentWorld existing,
            List<FurniturePiece> pieces) {
        if (pieces.size() < 3) {
            return Optional.empty();
        }
        List<FurniturePiece> ordered = new ArrayList<>(pieces);
        ordered.sort(Comparator.comparingInt((FurniturePiece p) -> p.height()).reversed()
                .thenComparing(Comparator.comparingInt(
                        (FurniturePiece p) -> p.width() * p.depth()).reversed())
                .thenComparing(FurniturePiece::id));
        List<FurniturePiece> wallPieces = ordered.subList(0, 2);
        List<FurniturePiece> returnPieces = new ArrayList<>(ordered.subList(2, ordered.size()));
        returnPieces.sort(Comparator.comparing(FurniturePiece::id));

        RectInt site = HouseGenerator.SITE.bounds().orElseThrow();
        BuildingShell shell = context.groundShell();
        CellSet structural = shell.structuralCells();
        CellSet wallCells = shell.wallCells();
        CellSet landing = context.ground().entryLanding();
        BoundaryEdge entrance = context.ground().entranceAnchor();
        Direction outward = Orientation.directionOf(entrance.side());
        int floorY = context.floorY();

        ShackPlan best = null;
        long bestScore = Long.MAX_VALUE;
        for (int sideSign : new int[]{1, -1}) {
            Direction along = sideSign > 0 ? outward.getClockWise()
                    : outward.getCounterClockWise();
            int s0 = dot(entrance.x(), entrance.z(), along);
            int e0 = dot(entrance.x(), entrance.z(), outward);

            List<WallCandidate> first = wallCandidates(wallPieces.get(0), context, existing,
                    site, structural, wallCells, landing, entrance, along, outward, sideSign,
                    floorY);
            List<WallCandidate> second = wallCandidates(wallPieces.get(1), context, existing,
                    site, structural, wallCells, landing, entrance, along, outward, sideSign,
                    floorY);
            if (first.isEmpty() || second.isEmpty()) {
                continue;
            }
            int pairs = 0;
            int passageOk = 0;
            int reservedValid = 0;
            int maxReturnReserved = returnPieces.stream()
                    .mapToInt(FurniturePiece::reservedDepth).max().orElse(1);
            List<List<FurniturePiece>> orders = permutations(returnPieces);
            for (WallCandidate a : first) {
                for (WallCandidate b : second) {
                    if (!a.reserved.intersection(b.reserved).isEmpty()) {
                        continue;
                    }
                    pairs++;
                    CellSet wallReserved = a.reserved.union(b.reserved);
                    int farS = Integer.MIN_VALUE;
                    int outerWall = Integer.MIN_VALUE;
                    int baseE = Integer.MAX_VALUE;
                    for (CellSet.Cell cell : wallReserved) {
                        farS = Math.max(farS, dot(cell.x(), cell.z(), along));
                        outerWall = Math.max(outerWall, dot(cell.x(), cell.z(), outward));
                        baseE = Math.min(baseE, dot(cell.x(), cell.z(), outward));
                    }
                    int wallScore = (a.minRel() + b.minRel()) * 20
                            + a.dirPenalty() + b.dirPenalty();
                    for (List<FurniturePiece> order : orders) {
                        for (int startOffset = 0; startOffset <= 2; startOffset++) {
                            for (int delta = 0; delta <= 1; delta++) {
                            List<Placement> placements = new ArrayList<>();
                            placements.add(a.placement());
                            placements.add(b.placement());
                            // The return leg sits entirely beyond the wall leg
                            // along the side axis; its widths stack outward from
                            // the wall line, so the low fixtures decide its length.
                            int cursorE = baseE + startOffset;
                            int backS = farS + maxReturnReserved + delta;
                            boolean valid = true;
                            for (FurniturePiece piece : order) {
                                int originE = sideSign > 0 ? cursorE + piece.width() - 1 : cursorE;
                                cursorE += piece.width();
                                int[] origin = fromSE(entrance, along, outward, backS, originE);
                                Direction inward = along.getOpposite();
                                Direction tangent = inward.getCounterClockWise();
                                Placement placement = new Placement(piece, Role.RETURN_EDGE,
                                        inward, tangent, origin[0], origin[1]);
                                if (!validateReserved(placement, context, existing, site,
                                        structural, landing, floorY)) {
                                    valid = false;
                                    break;
                                }
                                placements.add(placement);
                            }
                            if (!valid) {
                                continue;
                            }
                            reservedValid++;
                            CellSet reserved = CellSet.of();
                            CellSet bodies = CellSet.of();
                            CellSet clear = CellSet.of();
                            boolean disjoint = true;
                            for (Placement placement : placements) {
                                CellSet r = placement.reservedCells();
                                if (!reserved.intersection(r).isEmpty()) {
                                    disjoint = false;
                                    break;
                                }
                                reserved = reserved.union(r);
                                bodies = bodies.union(placement.bodyCells());
                                clear = clear.union(placement.clearanceCells());
                            }
                            if (!disjoint || reserved.size() != bodies.size() + clear.size()) {
                                continue;
                            }
                            Optional<Passage> passage = buildPassage(placements, reserved, bodies,
                                    clear, context, existing, site, structural, landing,
                                    along, outward, sideSign, floorY);
                            if (passage.isEmpty()) {
                                continue;
                            }
                            passageOk++;
                            Passage pass = passage.get();
                            if (pass.floor().size() - reserved.size() > MAX_PASSAGE) {
                                continue;
                            }
                            int orderPenalty = returnOrderPenalty(order);
                            long score = wallScore + (long) (farS - s0) * 4
                                    + (long) (outerWall - e0) * 2 + delta * 3
                                    + startOffset * 6 + orderPenalty
                                    + pass.floor().size();
                            if (score < bestScore) {
                                bestScore = score;
                                best = new ShackPlan(entrance.side(), outward, along,
                                        sideSign, floorY, placements, pass.floor(), bodies,
                                        clear, reserved, pass.posts(), pass.floor(),
                                        pass.eaveLip());
                            }
                            }
                        }
                    }
                }
            }
        }
        return Optional.ofNullable(best);
    }

    private static int returnOrderPenalty(List<FurniturePiece> order) {
        // Prefer the compact anvil first (smaller id in the built-in set), then the table.
        int penalty = 0;
        for (int i = 1; i < order.size(); i++) {
            if (order.get(i - 1).id().compareTo(order.get(i).id()) > 0) {
                penalty += 2;
            }
        }
        return penalty;
    }

    private static List<List<FurniturePiece>> permutations(List<FurniturePiece> pieces) {
        List<List<FurniturePiece>> out = new ArrayList<>();
        permute(new ArrayList<>(pieces), 0, out);
        return out;
    }

    private static void permute(List<FurniturePiece> current, int index,
            List<List<FurniturePiece>> out) {
        if (index == current.size()) {
            out.add(List.copyOf(current));
            return;
        }
        for (int i = index; i < current.size(); i++) {
            java.util.Collections.swap(current, index, i);
            permute(current, index + 1, out);
            java.util.Collections.swap(current, index, i);
        }
    }

    private static List<WallCandidate> wallCandidates(FurniturePiece piece,
            ComponentContext context, ComponentWorld existing, RectInt site,
            CellSet structural, CellSet wallCells, CellSet landing, BoundaryEdge entrance,
            Direction along, Direction outward, int sideSign, int floorY) {
        int ex = entrance.x();
        int ez = entrance.z();
        int radius = MAX_WALL_NEAR + piece.width() + 2;
        List<WallCandidate> result = new ArrayList<>();
        for (int x = ex - radius; x <= ex + radius; x++) {
            for (int z = ez - radius; z <= ez + radius; z++) {
                for (Direction d : HORIZONTAL) {
                    if (!validBack(x, z, d, site, structural, wallCells, landing)) {
                        continue;
                    }
                    Direction tangent = d.getCounterClockWise();
                    if (validBack(x - tangent.getStepX(), z - tangent.getStepZ(), d, site,
                            structural, wallCells, landing)) {
                        continue;
                    }
                    int length = 0;
                    while (validBack(x + tangent.getStepX() * length,
                            z + tangent.getStepZ() * length, d, site, structural, wallCells,
                            landing)) {
                        length++;
                    }
                    for (int start = 0; start + piece.width() <= length; start++) {
                        int ax = x + tangent.getStepX() * start;
                        int az = z + tangent.getStepZ() * start;
                        boolean near = true;
                        boolean side = true;
                        int minRel = Integer.MAX_VALUE;
                        for (int col = 0; col < piece.width(); col++) {
                            int bx = ax + tangent.getStepX() * col;
                            int bz = az + tangent.getStepZ() * col;
                            int rel = dot(bx - ex, bz - ez, along);
                            int outRel = dot(bx - ex, bz - ez, outward);
                            minRel = Math.min(minRel, rel);
                            if (rel < MIN_SIDE_REL || rel > MAX_WALL_NEAR) {
                                side = false;
                            }
                            if (outRel < -4) {
                                near = false;
                            }
                        }
                        if (!side || !near) {
                            continue;
                        }
                        Placement placement = new Placement(piece, Role.WALL_BACKED, d,
                                tangent, ax, az);
                        if (!validateReserved(placement, context, existing, site, structural,
                                landing, floorY)) {
                            continue;
                        }
                        int dirPenalty = d == outward ? 0 : d == outward.getOpposite() ? 14 : 6;
                        result.add(new WallCandidate(placement, placement.reservedCells(),
                                placement.bodyCells(), placement.clearanceCells(), minRel,
                                dirPenalty));
                    }
                }
            }
        }
        result.sort(Comparator.comparingInt(WallCandidate::dirPenalty)
                .thenComparingInt(WallCandidate::minRel)
                .thenComparingInt(c -> c.placement().originX())
                .thenComparingInt(c -> c.placement().originZ())
                .thenComparing(c -> c.placement().inward()));
        return result;
    }

    private static boolean validBack(int x, int z, Direction d, RectInt site,
            CellSet structural, CellSet wallCells, CellSet landing) {
        if (!site.contains(x, z) || structural.contains(x, z) || landing.contains(x, z)) {
            return false;
        }
        return wallCells.contains(x - d.getStepX(), z - d.getStepZ());
    }

    private static boolean validateReserved(Placement placement, ComponentContext context,
            ComponentWorld existing, RectInt site, CellSet structural, CellSet landing,
            int floorY) {
        for (int depth = 0; depth < placement.piece().reservedDepth(); depth++) {
            for (int col = 0; col < placement.piece().width(); col++) {
                int x = placement.x(depth, col);
                int z = placement.z(depth, col);
                if (!site.contains(x, z) || structural.contains(x, z)
                        || landing.contains(x, z)) {
                    return false;
                }
                if (!volumeClear(context, existing, x, z, floorY)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean volumeClear(ComponentContext context, ComponentWorld existing,
            int x, int z, int floorY) {
        for (int dy = 0; dy < VOLUME_TOP; dy++) {
            if (hardExisting(existing.get(context.toLocal(x, floorY + dy, z)))) {
                return false;
            }
        }
        // The canopy row at floorY+5 may replace soft roof/gable trim (stairs,
        // slabs, upper corner posts) of the host; real upper-floor structure is hard.
        return !hardTop(existing.get(context.toLocal(x, floorY + VOLUME_TOP, z)));
    }

    private static boolean hardTop(BlockIntent intent) {
        if (intent == null) {
            return false;
        }
        String owner = intent.owner();
        String id = intent.state().id();
        if (owner.startsWith("roof") || owner.equals("porch")
                || owner.equals("component.exterior_wall_light")
                || owner.startsWith("component.shack")) {
            return false;
        }
        if (owner.equals("corner.post.upper")) {
            return false;
        }
        return !(owner.equals("wall") && (id.endsWith("_stairs") || id.endsWith("_slab")));
    }

    private static boolean hardExisting(BlockIntent intent) {
        if (intent == null) {
            return false;
        }
        String owner = intent.owner();
        return !(owner.startsWith("roof") || owner.equals("porch")
                || owner.equals("component.exterior_wall_light")
                || owner.startsWith("component.shack"));
    }

    private static Optional<Passage> buildPassage(List<Placement> placements, CellSet reserved,
            CellSet bodies, CellSet clear, ComponentContext context, ComponentWorld existing,
            RectInt site, CellSet structural, CellSet landing, Direction along,
            Direction outward, int sideSign, int floorY) {
        Direction entryDir = along.getOpposite();
        CellSet passage = CellSet.of();
        for (int iteration = 0; iteration < 64; iteration++) {
            Set<Long> reachable = reachFromLanding(landing, clear, passage, bodies);
            long target = -1;
            for (CellSet.Cell cell : clear) {
                if (!reachable.contains(CellSet.columnKey(cell.x(), cell.z()))) {
                    target = CellSet.columnKey(cell.x(), cell.z());
                    break;
                }
            }
            if (target == -1) {
                break;
            }
            Set<Long> visited = new HashSet<>(reachable);
            Map<Long, Long> parent = new HashMap<>();
            ArrayDeque<Long> queue = new ArrayDeque<>(reachable);
            long found = -1;
            while (!queue.isEmpty() && found == -1) {
                long at = queue.removeFirst();
                int ax = (int) (at >> 32);
                int az = (int) at;
                for (Direction d : HORIZONTAL) {
                    int nx = ax + d.getStepX();
                    int nz = az + d.getStepZ();
                    long next = CellSet.columnKey(nx, nz);
                    if (visited.contains(next) || !passable(nx, nz, landing, clear, reserved,
                            passage, site, structural, context, existing, floorY)) {
                        continue;
                    }
                    visited.add(next);
                    parent.put(next, at);
                    if (clear.contains(nx, nz)) {
                        found = next;
                        break;
                    }
                    queue.addLast(next);
                }
            }
            if (found == -1) {
                return Optional.empty();
            }
            CellSet.Builder added = CellSet.builder();
            long cur = found;
            while (!reachable.contains(cur)) {
                int x = (int) (cur >> 32);
                int z = (int) cur;
                if (!clear.contains(x, z)) {
                    add(added, x, z);
                }
                Long prev = parent.get(cur);
                if (prev == null) {
                    return Optional.empty();
                }
                cur = prev;
            }
            passage = passage.union(added.build());
        }
        // Entry lane is at least two cells wide so the outer edge posts never
        // cut the only way from the landing into the clearances.
        CellSet.Builder widened = CellSet.builder();
        boolean widenedAny = false;
        for (CellSet.Cell cell : passage) {
            int qx = cell.x() + entryDir.getStepX();
            int qz = cell.z() + entryDir.getStepZ();
            if (reserved.contains(qx, qz) || landing.contains(qx, qz)) {
                continue;
            }
            if (passable(qx, qz, landing, clear, reserved, passage, site, structural,
                    context, existing, floorY)) {
                add(widened, qx, qz);
                widenedAny = true;
            }
        }
        if (widenedAny) {
            passage = passage.union(widened.build());
        }
        CellSet floor = reserved.union(passage);
        List<CellSet.Cell> boundary = new ArrayList<>();
        for (CellSet.Cell cell : passage) {
            int qx = cell.x() + entryDir.getStepX();
            int qz = cell.z() + entryDir.getStepZ();
            if (!floor.contains(qx, qz) && !landing.contains(cell.x(), cell.z())) {
                boundary.add(cell);
            }
        }
        if (boundary.size() < 2) {
            return Optional.empty();
        }
        boundary.sort(Comparator.comparingInt((CellSet.Cell c) -> dot(c.x(), c.z(), outward))
                .thenComparingInt(CellSet.Cell::x)
                .thenComparingInt(CellSet.Cell::z));
        CellSet.Cell firstPost = boundary.get(0);
        CellSet.Cell lastPost = boundary.get(boundary.size() - 1);
        if (firstPost.equals(lastPost)) {
            return Optional.empty();
        }
        List<CellSet.Cell> posts = List.of(firstPost, lastPost);
        CellSet blocked = bodies.union(cellSetOf(posts));
        CellSet walkable = landing.union(floor).difference(blocked);
        Set<Long> finalReach = floodFromLanding(landing, walkable);
        for (CellSet.Cell cell : clear) {
            if (!finalReach.contains(CellSet.columnKey(cell.x(), cell.z()))) {
                return Optional.empty();
            }
        }
        for (CellSet.Cell cell : floor) {
            if (!blocked.contains(cell.x(), cell.z())
                    && !finalReach.contains(CellSet.columnKey(cell.x(), cell.z()))) {
                return Optional.empty();
            }
        }
        CellSet.Builder lip = CellSet.builder();
        for (CellSet.Cell cell : floor) {
            int qx = cell.x() + entryDir.getStepX();
            int qz = cell.z() + entryDir.getStepZ();
            if (floor.contains(qx, qz) || landing.contains(qx, qz) || !site.contains(qx, qz)
                    || structural.contains(qx, qz)) {
                continue;
            }
            if (hardExisting(existing.get(context.toLocal(qx, floorY + 4, qz)))
                    || hardExisting(existing.get(context.toLocal(qx, floorY + 5, qz)))) {
                continue;
            }
            add(lip, qx, qz);
        }
        return Optional.of(new Passage(floor, passage, posts, lip.build()));
    }

    private static boolean passable(int x, int z, CellSet landing, CellSet clear,
            CellSet reserved, CellSet passage, RectInt site, CellSet structural,
            ComponentContext context, ComponentWorld existing, int floorY) {
        if (landing.contains(x, z) || passage.contains(x, z) || clear.contains(x, z)) {
            return true;
        }
        if (reserved.contains(x, z) || !site.contains(x, z) || structural.contains(x, z)) {
            return false;
        }
        return volumeClear(context, existing, x, z, floorY);
    }

    private static Set<Long> reachFromLanding(CellSet landing, CellSet clear,
            CellSet passage, CellSet bodies) {
        CellSet walkable = landing.union(clear).union(passage).difference(bodies);
        return floodFromLanding(landing, walkable);
    }

    private static Set<Long> floodFromLanding(CellSet landing, CellSet walkable) {
        Set<Long> seen = new HashSet<>();
        ArrayDeque<Long> queue = new ArrayDeque<>();
        for (CellSet.Cell cell : landing) {
            if (walkable.contains(cell.x(), cell.z())) {
                long key = CellSet.columnKey(cell.x(), cell.z());
                if (seen.add(key)) {
                    queue.add(key);
                }
            }
        }
        while (!queue.isEmpty()) {
            long at = queue.removeFirst();
            int x = (int) (at >> 32);
            int z = (int) at;
            for (Direction d : HORIZONTAL) {
                int nx = x + d.getStepX();
                int nz = z + d.getStepZ();
                if (!walkable.contains(nx, nz)) {
                    continue;
                }
                long key = CellSet.columnKey(nx, nz);
                if (seen.add(key)) {
                    queue.addLast(key);
                }
            }
        }
        return seen;
    }

    private static CellSet cellSetOf(List<CellSet.Cell> cells) {
        CellSet.Builder out = CellSet.builder();
        for (CellSet.Cell cell : cells) {
            add(out, cell.x(), cell.z());
        }
        return out.build();
    }

    private static int[] fromSE(BoundaryEdge entrance, Direction along, Direction outward,
            int s, int e) {
        int ex = entrance.x();
        int ez = entrance.z();
        int s0 = dot(ex, ez, along);
        int e0 = dot(ex, ez, outward);
        return new int[]{
                ex + (s - s0) * along.getStepX() + (e - e0) * outward.getStepX(),
                ez + (s - s0) * along.getStepZ() + (e - e0) * outward.getStepZ()};
    }

    private static int dot(int x, int z, Direction d) {
        return x * d.getStepX() + z * d.getStepZ();
    }

    private static void add(CellSet.Builder builder, int x, int z) {
        builder.add(new RectInt(x, x + 1, z, z + 1));
    }
}
