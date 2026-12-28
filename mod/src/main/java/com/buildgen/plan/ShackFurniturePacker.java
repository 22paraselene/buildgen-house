package com.buildgen.plan;

import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.ShackComponent.FurniturePiece;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.Direction;

/**
 * Plans the blacksmith annex as one full rectangle whose usable part is a set
 * difference: {@code rectangle \ host structure}. The host rooms and upper
 * storey bite into the rectangle; the shed never invents a stepped outline.
 * When the site requests it, a feasible shack whose exposed floor is backed
 * by host structure along two adjacent sides scores higher, without excluding
 * one-sided sites.
 *
 * <p>Candidate rectangles start at least {@link #MIN_ENTRY_GAP} cells away
 * from the entrance anchor, may hug any entrance-side, corner or side wall, and
 * are scored for closeness/compactness. Each fixture reserves its body plus
 * at least two clearance rows, including any deeper authored AIR rows.
 * The two largest wall fixtures are preferably backed by a real host wall and
 * always avoid the 2F projection; the roof pass drops any host-owned column at or
 * above the canopy row, so 2F floors, walls and columns naturally pierce it.</p>
 */
final class ShackFurniturePacker {
    /** Minimum cell distance between the entrance anchor and any shed rectangle cell. */
    static final int MIN_ENTRY_GAP = 3;
    /** Contacts counted per side before the two-face preference is saturated. */
    private static final int ADJACENT_FACE_CONTACT_CAP = 6;
    /** Score reduction per host contact on the weaker of two adjacent sides. */
    private static final int ADJACENT_FACE_CONTACT_SCORE = 20;
    private static final int MAX_CANDIDATES_PER_PIECE = 120;
    private static final int MAX_SEARCH_NODES = 30_000;
    private static final int VOLUME_TOP = 5;
    private static final Direction[] HORIZONTAL = {
            Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST
    };

    /** Minimal committed-site view needed by the annex survey and furniture fit. */
    record Site(GroundFloorPlan ground, BuildingShell groundShell, Optional<UpperFloorPlan> upper,
                int floorY, boolean preferTwoAdjacentHostFaces) {
        LocalPos toLocal(int x, int y, int z) {
            return new LocalPos(x, y - floorY, z + HouseBlockPlanner.FORWARD_OFFSET);
        }
    }

    record Placement(FurniturePiece piece, boolean wallBacked, Direction inward,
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

    private record RawRect(RectInt rect, int score) {
    }

    record Policy(int minRectSide, int maxRectSide, int minUsable,
            int minBigRoom, int minRoofMain, int minBigAvail) {
        static final Policy STANDARD = new Policy(9, 13, 78, 44, 30, 42);
        static final Policy COMPACT = new Policy(7, 11, 45, 28, 20, 24);
    }

    private record Prepared(RectInt rect, CellSet usable, CellSet roofMain, CellSet eaveLip,
            List<CellSet.Cell> posts, CellSet postSet, CellSet upperProjection,
            CellSet bigAvail, CellSet smallAvail) {
    }

    private record Candidate(Placement placement, CellSet body,
            CellSet clear, Set<Long> keys, int score) {
    }

    private ShackFurniturePacker() {
    }

    static Optional<ShackPlan> plan(Site site, ComponentWorld existing,
            List<BlockIntent> rawOut, List<FurniturePiece> pieces) {
        return plan(site, existing, rawOut, pieces, Policy.STANDARD);
    }

    static Optional<ShackPlan> plan(Site site, ComponentWorld existing,
            List<BlockIntent> rawOut, List<FurniturePiece> pieces, Policy policy) {
        if (pieces.size() < 3) {
            return Optional.empty();
        }
        List<FurniturePiece> ordered = new ArrayList<>(pieces);
        ordered.sort(Comparator.comparingInt((FurniturePiece p) -> p.height()).reversed()
                .thenComparing(Comparator.comparingInt(
                        (FurniturePiece p) -> p.width() * p.depth()).reversed())
                .thenComparing(FurniturePiece::id));
        List<FurniturePiece> wallPieces = ordered.subList(0, 2);
        List<FurniturePiece> smallPieces = new ArrayList<>(ordered.subList(2, ordered.size()));
        smallPieces.sort(Comparator.comparing(FurniturePiece::id));
        List<FurniturePiece> furnitureOrder = new ArrayList<>(wallPieces);
        furnitureOrder.addAll(smallPieces);

        RectInt siteRect = HouseGenerator.SITE.bounds().orElseThrow();
        BuildingShell shell = site.groundShell();
        CellSet structural = shell.structuralCells();
        CellSet wallCells = shell.wallCells();
        CellSet landing = site.ground().entryLanding();
        BoundaryEdge entrance = site.ground().entranceAnchor();
        Direction outward = Orientation.directionOf(entrance.side());
        Direction along = outward.getClockWise();
        int floorY = site.floorY();
        int ex = entrance.x();
        int ez = entrance.z();

        // Roof/furniture 2F bite uses the exact upper-room projection union
        // (same source as HouseBlockPlanner.twoFloors), never every host block
        // above the canopy: 1F roof eaves outside the 2F rooms are not 2F footprint.
        CellSet roomProjection = site.upper()
                .map(HouseBlockPlanner::upperFloorColumns).orElse(CellSet.of());
        // The roof bite is the exact upper-room projection. Outside it only
        // genuine 2F structural columns / roof-piercing chimneys stay open:
        //   * upper walls / upper slab / upper corner posts,
        //   * chimneys (they physically pass through any roof),
        //   * NOT ground-floor gable corner posts ("corner.post" at y+5) and
        //     NOT overhang support_posts braces: those are later covered by the
        //     shack canopy; their y+6 tokens above the roof still pierce it.
        //     Ground-floor roof eaves / lights are never footprint either.
        CellSet.Builder upperColumns = CellSet.builder();
        for (CellSet.Cell cell : roomProjection) {
            add(upperColumns, cell.x(), cell.z());
        }
        for (BlockIntent intent : rawOut) {
            int planY = intent.pos().y() + floorY;
            String owner = intent.owner();
            boolean pierces = owner.startsWith("component.chimney")
                    || owner.startsWith("corner.post.upper")
                    || owner.startsWith("floor.upper")
                    || (owner.equals("wall") && planY >= floorY + 6)
                    || (owner.startsWith("component.stair_rooms") && planY >= floorY + 5);
            if (planY >= floorY + 5 && pierces) {
                add(upperColumns, intent.pos().right(),
                        intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET);
            }
        }
        CellSet upperProjection = upperColumns.build();
        // Host roof/ceiling/corner columns outside the allowed 2F bite or true
        // penetrations must never be overwritten by the shack canopy. Candidate
        // rectangles overlapping them are rejected (fall through to another
        // rectangle/size or skip) instead of cutting holes into the main house.
        // support_posts main canopy is allowed to cover the y+5 support column
        // (upper y+6 tokens pierce); the eave lip at y+4 still keeps clear of
        // support tokens, so no structural post/brace is overwritten there.
        CellSet.Builder protectedRoofBuilder = CellSet.builder();
        CellSet.Builder protectedEaveBuilder = CellSet.builder();
        for (BlockIntent intent : rawOut) {
            if (intent.owner().startsWith("component.shack")) {
                continue;
            }
            int planY = intent.pos().y() + floorY;
            if (planY < floorY + 4 || planY > floorY + 5) {
                continue;
            }
            int x = intent.pos().right();
            int z = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
            long k = CellSet.columnKey(x, z);
            if (upperProjection.contains(x, z)) {
                continue;
            }
            if (intent.owner().startsWith("component.support_posts")) {
                if (planY == floorY + 4) {
                    add(protectedEaveBuilder, x, z);
                }
                continue;
            }
            // Only the exact rows the shack writes can collide: main slabs at
            // floorY+5 and the eave lip at floorY+4. Upper-storey structure
            // above those rows (e.g. a 2F roof at y+10) is not overwritten.
            if (planY == floorY + 5) {
                add(protectedRoofBuilder, x, z);
            }
            if (planY == floorY + 4) {
                add(protectedEaveBuilder, x, z);
            }
        }
        CellSet protectedRoof = protectedRoofBuilder.build();
        CellSet protectedEave = protectedEaveBuilder.build();
        Set<Long> doorAbove4 = new HashSet<>();
        for (BlockIntent intent : existing.values()) {
            int y = intent.pos().y() + floorY;
            int x = intent.pos().right();
            int z = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
            if (y >= floorY + 4 && intent.owner().startsWith("door.")) {
                doorAbove4.add(CellSet.columnKey(x, z));
            }
        }

        List<RawRect> rawRects = collectRectangles(site, existing, siteRect, structural, landing,
                entrance, upperProjection, policy);
        rawRects.sort(ORDER);
        for (RawRect raw : rawRects) {
            Optional<Prepared> prepared = prepare(raw.rect(), site, existing, siteRect, structural,
                    landing, wallCells, entrance, floorY, upperProjection,
                    doorAbove4, protectedRoof, protectedEave, policy);
            if (prepared.isEmpty()) {
                continue;
            }
            Prepared prep = prepared.get();
            Optional<List<Placement>> chosen = pack(prep, furnitureOrder, wallPieces.size(),
                    site, existing, siteRect, structural, landing, wallCells, entrance, floorY);
            if (chosen.isEmpty()) {
                continue;
            }
            List<Placement> placements = chosen.get();
            CellSet reserved = CellSet.of();
            CellSet bodies = CellSet.of();
            CellSet clear = CellSet.of();
            for (Placement placement : placements) {
                reserved = reserved.union(placement.reservedCells());
                bodies = bodies.union(placement.bodyCells());
                clear = clear.union(placement.clearanceCells());
            }
            return Optional.of(new ShackPlan(entrance.side(), outward, along, floorY,
                    raw.rect(), placements, prep.usable(), bodies, clear, reserved,
                    prep.posts(), prep.roofMain(), prep.eaveLip()));
        }
        return Optional.empty();
    }

    // ---------------------------------------------------------- rectangle survey

    // Prefix counts avoid querying five vertical blocks for every overlapping rectangle.
    // Distance is to the nearest non-host column, not necessarily the nearest free one.
    private static final class Row {
        final int[] host, forbidden, free, uncovered, north, east, south, west, previous, next;
        Row(int width) {
            int n = width + 1;
            host = new int[n]; forbidden = new int[n]; free = new int[n]; uncovered = new int[n];
            north = new int[n]; east = new int[n]; south = new int[n]; west = new int[n];
            previous = new int[n]; next = new int[n];
            previous[0] = -1;
            next[width] = width;
        }

        int distance(int left, int right, int x, int dz) {
            int a = previous[Math.min(x + 1, right)], b = next[Math.max(x, left)];
            int dx = Math.min(a >= left ? x - a : Integer.MAX_VALUE, b < right ? b - x : Integer.MAX_VALUE);
            return Math.max(dx, dz);
        }
    }

    private static final Comparator<RawRect> ORDER = Comparator.comparingInt(RawRect::score)
            .thenComparingInt(r -> r.rect().x0()).thenComparingInt(r -> r.rect().z0())
            .thenComparingInt(r -> r.rect().width()).thenComparingInt(r -> r.rect().height());

    /** Before the upper floor exists, only ground geometry can be promised. */
    static CellSet preferredArea(GroundFloorPlan ground, BuildingShell shell) {
        var site = new Site(ground, shell, Optional.empty(), ground.floor().floorY(), true);
        return collectRectangles(site, null, HouseGenerator.SITE.bounds().orElseThrow(),
                shell.structuralCells(), ground.entryLanding(), ground.entranceAnchor(), CellSet.of(),
                Policy.STANDARD)
                .stream().min(ORDER).map(r -> CellSet.of(r.rect()).difference(shell.structuralCells()))
                .orElse(CellSet.of());
    }

    private static List<RawRect> collectRectangles(Site site,
            ComponentWorld existing, RectInt siteRect, CellSet structural, CellSet landing,
            BoundaryEdge entrance, CellSet upperProjection, Policy policy) {
        List<RawRect> out = new ArrayList<>();
        var boundary = structural.boundaryEdges();
        int ex = entrance.x();
        int ez = entrance.z();
        Row[] rows = new Row[siteRect.height()];
        for (int z = siteRect.z0(); z < siteRect.z1(); z++) {
            Row row = new Row(siteRect.width());
            rows[z - siteRect.z0()] = row;
            for (int x = siteRect.x0(); x < siteRect.x1(); x++) {
                boolean host = structural.contains(x, z);
                boolean free = !host && !landing.contains(x, z)
                        && (existing == null || groundClear(site, existing, x, z, site.floorY()));
                int k = x - siteRect.x0();
                row.host[k + 1] = row.host[k] + (host ? 1 : 0);
                row.forbidden[k + 1] = row.forbidden[k] + (!host && landing.contains(x, z) ? 1 : 0);
                row.free[k + 1] = row.free[k] + (free ? 1 : 0);
                row.uncovered[k + 1] = row.uncovered[k] + (free && !upperProjection.contains(x, z) ? 1 : 0);
                if (site.preferTwoAdjacentHostFaces()) {
                    row.north[k + 1] = row.north[k] + (free && structural.contains(x, z - 1) ? 1 : 0);
                    row.east[k + 1] = row.east[k] + (free && structural.contains(x + 1, z) ? 1 : 0);
                    row.south[k + 1] = row.south[k] + (free && structural.contains(x, z + 1) ? 1 : 0);
                    row.west[k + 1] = row.west[k] + (free && structural.contains(x - 1, z) ? 1 : 0);
                }
                row.previous[k + 1] = host ? row.previous[k] : k;
            }
            for (int k = siteRect.width() - 1; k >= 0; k--) {
                row.next[k] = row.host[k + 1] == row.host[k] ? k : row.next[k + 1];
            }
        }
        for (int width = policy.minRectSide(); width <= policy.maxRectSide(); width++) {
            for (int depth = policy.minRectSide(); depth <= policy.maxRectSide(); depth++) {
                // A rectangle containing both a bite and usable ground must cross
                // at least one real boundary edge. Union the feasible origins of
                // each edge; interior and detached rectangles are never scanned.
                BitSet[] origins = new BitSet[siteRect.width()];
                for (var edge : boundary) {
                    int nx = edge.x() + edge.side().dx(), nz = edge.z() + edge.side().dz();
                    int fromX = Math.max(siteRect.x0() + 1, Math.max(edge.x(), nx) - width + 1);
                    int toX = Math.min(siteRect.x1() - width, Math.min(edge.x(), nx));
                    int fromZ = Math.max(siteRect.z0() + 1, Math.max(edge.z(), nz) - depth + 1);
                    int toZ = Math.min(siteRect.z1() - depth, Math.min(edge.z(), nz));
                    if (fromZ > toZ) continue;
                    for (int x = fromX; x <= toX; x++) {
                        int k = x - siteRect.x0();
                        if (origins[k] == null) origins[k] = new BitSet(siteRect.height());
                        origins[k].set(fromZ - siteRect.z0(), toZ - siteRect.z0() + 1);
                    }
                }
                for (int left = 0; left < origins.length; left++) {
                    BitSet starts = origins[left];
                    if (starts == null) continue;
                    int x0 = siteRect.x0() + left;
                    int x1 = x0 + width;
                    int right = left + width;
                    for (int k = starts.nextSetBit(0); k >= 0; k = starts.nextSetBit(k + 1)) {
                        int z0 = siteRect.z0() + k;
                        int z1 = z0 + depth;
                        if (x0 < ex + MIN_ENTRY_GAP && x1 > ex - MIN_ENTRY_GAP + 1
                                && z0 < ez + MIN_ENTRY_GAP && z1 > ez - MIN_ENTRY_GAP + 1) continue;
                        int bite = 0;
                        int usable = 0;
                        int bigRoom = 0;
                        int minDist = Integer.MAX_VALUE;
                        boolean gapOk = true;
                        int northHostContacts = 0;
                        int eastHostContacts = 0;
                        int southHostContacts = 0;
                        int westHostContacts = 0;
                        for (int z = z0; z < z1; z++) {
                            Row row = rows[z - siteRect.z0()];
                            if (row.forbidden[right] != row.forbidden[left]) {
                                gapOk = false;
                                break;
                            }
                            bite += row.host[right] - row.host[left];
                            usable += row.free[right] - row.free[left];
                            bigRoom += row.uncovered[right] - row.uncovered[left];
                            minDist = Math.min(minDist, row.distance(left, right, ex - siteRect.x0(), Math.abs(z - ez)));
                            if (site.preferTwoAdjacentHostFaces()) {
                                northHostContacts += row.north[right] - row.north[left];
                                eastHostContacts += row.east[right] - row.east[left];
                                southHostContacts += row.south[right] - row.south[left];
                                westHostContacts += row.west[right] - row.west[left];
                            }
                            if (width * depth - bite < policy.minUsable()) {
                                gapOk = false;
                                break;
                            }
                        }
                        if (!gapOk || bite == 0 || usable < policy.minUsable()
                                || minDist == Integer.MAX_VALUE) {
                            continue;
                        }
                        if (bigRoom < policy.minBigRoom()) {
                            continue;
                        }
                        // Prefer near-entrance compact rectangles with a meaningful bite;
                        // corner/side rectangles stay eligible when closer ones cannot fit.
                        int score = minDist * 24 + width * depth - Math.min(bite, 24) * 3
                                + Math.abs(usable - 96) / 2 - Math.min(bigRoom, 90) / 3;
                        if (site.preferTwoAdjacentHostFaces()) {
                            score -= adjacentHostFaceBonus(northHostContacts,
                                    eastHostContacts, southHostContacts, westHostContacts);
                        }
                        out.add(new RawRect(new RectInt(x0, x1, z0, z1), score));
                    }
                }
            }
        }
        return out;
    }

    /**
     * Rewards host contact on both sides of an adjacent pair as far as the
     * weaker side reaches the cap. Incidental single-wall contact still gets
     * less weight than a shed nestled into a corner.
     */
    static int adjacentHostFaceBonus(
            int northHostContacts, int eastHostContacts,
            int southHostContacts, int westHostContacts) {
        int weakestSide = Math.max(
                Math.max(Math.min(northHostContacts, westHostContacts),
                        Math.min(northHostContacts, eastHostContacts)),
                Math.max(Math.min(southHostContacts, westHostContacts),
                        Math.min(southHostContacts, eastHostContacts)));
        return Math.min(weakestSide, ADJACENT_FACE_CONTACT_CAP)
                * ADJACENT_FACE_CONTACT_SCORE;
    }

    private static Optional<Prepared> prepare(RectInt rect, Site site,
            ComponentWorld existing, RectInt siteRect, CellSet structural, CellSet landing,
            CellSet wallCells, BoundaryEdge entrance,
            int floorY, CellSet upperProjection, Set<Long> doorAbove4, CellSet protectedRoof,
            CellSet protectedEave, Policy policy) {
        CellSet.Builder usableBuilder = CellSet.builder();
        CellSet.Builder roofBuilder = CellSet.builder();
        for (int x = rect.x0(); x < rect.x1(); x++) {
            for (int z = rect.z0(); z < rect.z1(); z++) {
                if (structural.contains(x, z) || landing.contains(x, z)) {
                    continue;
                }
                if (groundClear(site, existing, x, z, floorY)) {
                    add(usableBuilder, x, z);
                }
                if (!upperProjection.contains(x, z) && !protectedRoof.contains(x, z)) {
                    add(roofBuilder, x, z);
                }
            }
        }
        CellSet usable = usableBuilder.build();
        CellSet roofMain = roofBuilder.build();
        if (usable.size() < policy.minUsable() || !usable.isConnected()
                || roofMain.size() < policy.minRoofMain() || !roofMain.isConnected()) {
            return Optional.empty();
        }
        // Four-corner posts follow the full shed rectangle; a corner bitten by
        // host structure (not in usable) simply disappears.
        List<CellSet.Cell> posts = cornerPosts(rect, usable);
        CellSet.Builder postBuilder = CellSet.builder();
        for (CellSet.Cell post : posts) {
            add(postBuilder, post.x(), post.z());
        }
        CellSet postSet = postBuilder.build();
        // Large wall fixtures also keep off host main-roof/ceiling columns so
        // tall tokens such as the smelting flue can never replace the main roof.
        CellSet bigAvail = usable.difference(postSet).difference(upperProjection)
                .difference(protectedRoof);
        CellSet smallAvail = usable.difference(postSet);
        if (bigAvail.size() < policy.minBigAvail()) {
            return Optional.empty();
        }
        CellSet.Builder lip = CellSet.builder();
        for (int x = rect.x0() - 1; x <= rect.x1(); x++) {
            for (int z = rect.z0() - 1; z <= rect.z1(); z++) {
                boolean ring = x == rect.x0() - 1 || x == rect.x1()
                        || z == rect.z0() - 1 || z == rect.z1();
                if (!ring || !siteRect.contains(x, z) || structural.contains(x, z)
                        || landing.contains(x, z) || upperProjection.contains(x, z)
                        || doorAbove4.contains(CellSet.columnKey(x, z))
                        || protectedEave.contains(x, z)) {
                    continue;
                }
                add(lip, x, z);
            }
        }
        CellSet lipSet = lip.build();
        return Optional.of(new Prepared(rect, usable, roofMain, lipSet, posts, postSet,
                upperProjection, bigAvail, smallAvail));
    }

    private static List<CellSet.Cell> cornerPosts(RectInt rect, CellSet usable) {
        List<CellSet.Cell> posts = new ArrayList<>();
        int x0 = rect.x0();
        int x1 = rect.x1() - 1;
        int z0 = rect.z0();
        int z1 = rect.z1() - 1;
        for (int[] corner : new int[][]{{x0, z0}, {x1, z0}, {x0, z1}, {x1, z1}}) {
            if (usable.contains(corner[0], corner[1])) {
                posts.add(new CellSet.Cell(corner[0], corner[1]));
            }
        }
        posts.sort(Comparator.comparingInt(CellSet.Cell::x).thenComparingInt(CellSet.Cell::z));
        return List.copyOf(posts);
    }

    // ------------------------------------------------------------ furniture fit

    private static Optional<List<Placement>> pack(Prepared prep,
            List<FurniturePiece> pieces, int wallCount, Site site,
            ComponentWorld existing, RectInt siteRect, CellSet structural, CellSet landing,
            CellSet wallCells, BoundaryEdge entrance, int floorY) {
        List<List<Candidate>> lists = new ArrayList<>();
        for (int i = 0; i < pieces.size(); i++) {
            FurniturePiece piece = pieces.get(i);
            boolean big = i < wallCount;
            CellSet allowed = big ? prep.bigAvail() : prep.smallAvail();
            // Large wall fixtures must back onto the host wall or the shed boundary.
            List<Candidate> candidates = generate(piece, allowed, prep, wallCells, entrance, big);
            if (candidates.isEmpty()) {
                return Optional.empty();
            }
            candidates.sort(Comparator.comparingInt(Candidate::score)
                    .thenComparingInt(c -> c.placement().originX())
                    .thenComparingInt(c -> c.placement().originZ())
                    .thenComparingInt(c -> c.placement().inward().ordinal()));
            if (candidates.size() > MAX_CANDIDATES_PER_PIECE) {
                candidates = new ArrayList<>(candidates.subList(0, MAX_CANDIDATES_PER_PIECE));
            }
            lists.add(candidates);
        }
        List<Candidate> chosen = new ArrayList<>();
        Set<Long> occupied = new HashSet<>();
        if (dfs(0, lists, chosen, occupied, prep, site, existing, siteRect, structural, landing,
                floorY, new SearchBudget())) {
            List<Placement> out = new ArrayList<>();
            for (Candidate c : chosen) {
                out.add(c.placement());
            }
            return Optional.of(out);
        }
        return Optional.empty();
    }

    private static List<Candidate> generate(FurniturePiece piece, CellSet allowed,
            Prepared prep, CellSet wallCells, BoundaryEdge entrance, boolean requireBacked) {
        List<Candidate> out = new ArrayList<>();
        int ex = entrance.x();
        int ez = entrance.z();
        for (Direction inward : HORIZONTAL) {
            Direction tangent = inward.getCounterClockWise();
            for (CellSet.Cell origin : allowed) {
                int ox = origin.x();
                int oz = origin.z();
                boolean backed = true;
                if (requireBacked) {
                    for (int col = 0; col < piece.width(); col++) {
                        int bx = ox + tangent.getStepX() * col;
                        int bz = oz + tangent.getStepZ() * col;
                        int hx = bx - inward.getStepX();
                        int hz = bz - inward.getStepZ();
                        if (!wallCells.contains(hx, hz) && prep.rect().contains(hx, hz)) {
                            backed = false;
                            break;
                        }
                    }
                    if (!backed) {
                        continue;
                    }
                }
                CellSet.Builder reserved = CellSet.builder();
                boolean fits = true;
                for (int depth = 0; depth < piece.reservedDepth() && fits; depth++) {
                    for (int col = 0; col < piece.width(); col++) {
                        int x = ox + inward.getStepX() * depth + tangent.getStepX() * col;
                        int z = oz + inward.getStepZ() * depth + tangent.getStepZ() * col;
                        if (!allowed.contains(x, z)) {
                            fits = false;
                            break;
                        }
                        add(reserved, x, z);
                    }
                }
                if (!fits) {
                    continue;
                }
                Placement placement = new Placement(piece, requireBacked, inward, tangent, ox, oz);
                CellSet reservedSet = reserved.build();
                CellSet body = placement.bodyCells();
                CellSet clear = placement.clearanceCells();
                int score = candidateScore(piece, prep, ex, ez, requireBacked, reservedSet);
                Set<Long> keys = new HashSet<>();
                for (CellSet.Cell cell : reservedSet) {
                    keys.add(CellSet.columnKey(cell.x(), cell.z()));
                }
                out.add(new Candidate(placement, body, clear, keys, score));
            }
        }
        return out;
    }

    private static int candidateScore(FurniturePiece piece, Prepared prep,
            int ex, int ez, boolean requireBacked, CellSet reserved) {
        int minDist = Integer.MAX_VALUE;
        for (CellSet.Cell cell : reserved) {
            minDist = Math.min(minDist,
                    Math.max(Math.abs(cell.x() - ex), Math.abs(cell.z() - ez)));
        }
        boolean prefersFar = piece.height() <= 1;
        int upperPenalty = 0;
        for (CellSet.Cell cell : reserved) {
            if (prep.upperProjection().contains(cell.x(), cell.z())) {
                upperPenalty += 40;
            }
        }
        int score = minDist + upperPenalty + (requireBacked ? 0 : 100);
        if (prefersFar) {
            score = -minDist * 2 + upperPenalty;
        }
        return score;
    }

    // All branches of one rectangle share a budget, never other planning calls.
    private static final class SearchBudget {
        int remaining = MAX_SEARCH_NODES;
    }

    private static boolean dfs(int index, List<List<Candidate>> lists, List<Candidate> chosen,
            Set<Long> occupied, Prepared prep, Site site, ComponentWorld existing,
            RectInt siteRect, CellSet structural, CellSet landing, int floorY, SearchBudget budget) {
        if (budget.remaining-- <= 0) {
            return false;
        }
        if (index == lists.size()) {
            return reachable(chosen, prep, site, existing, siteRect, structural, landing, floorY);
        }
        for (Candidate candidate : lists.get(index)) {
            List<Long> added = new ArrayList<>();
            boolean conflict = false;
            for (long key : candidate.keys()) {
                if (!occupied.add(key)) {
                    conflict = true;
                    break;
                }
                added.add(key);
            }
            if (conflict) {
                for (long key : added) {
                    occupied.remove(key);
                }
                continue;
            }
            chosen.add(candidate);
            if (interiorConnectivityOk(chosen, prep)
                    && dfs(index + 1, lists, chosen, occupied, prep, site, existing, siteRect,
                    structural, landing, floorY, budget)) {
                return true;
            }
            chosen.remove(chosen.size() - 1);
            for (long key : added) {
                occupied.remove(key);
            }
            if (budget.remaining <= 0) return false;
        }
        return false;
    }

    private static boolean interiorConnectivityOk(List<Candidate> chosen, Prepared prep) {
        Set<Long> postKeys = new HashSet<>();
        for (CellSet.Cell post : prep.posts()) {
            postKeys.add(CellSet.columnKey(post.x(), post.z()));
        }
        Set<Long> bodies = new HashSet<>();
        for (Candidate c : chosen) {
            for (CellSet.Cell cell : c.body()) {
                bodies.add(CellSet.columnKey(cell.x(), cell.z()));
            }
        }
        CellSet.Builder walkableBuilder = CellSet.builder();
        for (CellSet.Cell cell : prep.usable()) {
            long k = CellSet.columnKey(cell.x(), cell.z());
            if (!bodies.contains(k) && !postKeys.contains(k)) {
                add(walkableBuilder, cell.x(), cell.z());
            }
        }
        CellSet walkable = walkableBuilder.build();
        if (walkable.isEmpty()) {
            return false;
        }
        Set<Long> interior = RoomInteriorSupport.flood4(walkable,
                List.of(walkable.iterator().next()));
        if (interior.size() != walkable.size()) {
            return false;
        }
        RectInt rect = prep.rect();
        for (int side = 0; side < 4; side++) {
            int usableOnSide = 0;
            int walkableOnSide = 0;
            for (int x = rect.x0(); x < rect.x1(); x++) {
                for (int z = rect.z0(); z < rect.z1(); z++) {
                    boolean onSide = switch (side) {
                        case 0 -> z == rect.z0();
                        case 1 -> z == rect.z1() - 1;
                        case 2 -> x == rect.x0();
                        default -> x == rect.x1() - 1;
                    };
                    if (!onSide || !prep.usable().contains(x, z)) {
                        continue;
                    }
                    usableOnSide++;
                    if (walkable.contains(x, z)) {
                        walkableOnSide++;
                    }
                }
            }
            if (usableOnSide > 0 && walkableOnSide == 0) {
                return false;
            }
        }
        return true;
    }

    private static boolean reachable(List<Candidate> chosen, Prepared prep,
            Site site, ComponentWorld existing, RectInt siteRect, CellSet structural,
            CellSet landing, int floorY) {
        Set<Long> bodies = new HashSet<>();
        Set<Long> clearances = new HashSet<>();
        for (Candidate c : chosen) {
            for (CellSet.Cell cell : c.body()) {
                bodies.add(CellSet.columnKey(cell.x(), cell.z()));
            }
            for (CellSet.Cell cell : c.clear()) {
                clearances.add(CellSet.columnKey(cell.x(), cell.z()));
            }
        }
        Set<Long> postKeys = new HashSet<>();
        for (CellSet.Cell post : prep.posts()) {
            postKeys.add(CellSet.columnKey(post.x(), post.z()));
        }
        Set<Long> seen = new HashSet<>();
        ArrayDeque<Long> queue = new ArrayDeque<>();
        for (CellSet.Cell cell : landing) {
            long k = CellSet.columnKey(cell.x(), cell.z());
            if (seen.add(k)) {
                queue.add(k);
            }
        }
        while (!queue.isEmpty()) {
            long at = queue.removeFirst();
            int x = (int) (at >> 32);
            int z = (int) at;
            for (Direction d : HORIZONTAL) {
                int nx = x + d.getStepX();
                int nz = z + d.getStepZ();
                long nk = CellSet.columnKey(nx, nz);
                if (seen.contains(nk)) {
                    continue;
                }
                boolean passable;
                if (landing.contains(nx, nz)) {
                    passable = true;
                } else if (siteRect.contains(nx, nz) && !structural.contains(nx, nz)
                        && !bodies.contains(nk) && !postKeys.contains(nk)) {
                    // Walk along the gap/outdoor ground and the shed floor; a ground-level
                    // solid intent (e.g. door frame) blocks the walking layer.
                    passable = !hardExisting(existing.get(site.toLocal(nx, floorY + 1, nz)));
                } else {
                    passable = false;
                }
                if (passable && seen.add(nk)) {
                    queue.addLast(nk);
                }
            }
        }
        for (long clear : clearances) {
            if (!seen.contains(clear)) {
                return false;
            }
        }
        // The final DFS edge already proved internal connectivity and open sides.
        // Check the same usable floor against the entry flood, including existing obstacles.
        for (CellSet.Cell cell : prep.usable()) {
            long k = CellSet.columnKey(cell.x(), cell.z());
            if (!bodies.contains(k) && !postKeys.contains(k) && !seen.contains(k)) return false;
        }
        return true;
    }

    private static boolean groundClear(Site site, ComponentWorld existing,
            int x, int z, int floorY) {
        for (int dy = 0; dy < VOLUME_TOP; dy++) {
            BlockIntent intent = existing.get(site.toLocal(x, floorY + dy, z));
            if (intent != null && hardGround(intent)) {
                return false;
            }
        }
        return true;
    }

    private static boolean hardGround(BlockIntent intent) {
        if (intent == null) {
            return false;
        }
        String owner = intent.owner();
        return !(owner.startsWith("roof") || owner.equals("porch")
                || owner.equals("component.exterior_wall_light")
                || owner.startsWith("component.shack")
                || (owner.equals("wall") && intent.state().id().endsWith("_stairs")));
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

    private static void add(CellSet.Builder builder, int x, int z) {
        builder.add(new RectInt(x, x + 1, z, z + 1));
    }
}
