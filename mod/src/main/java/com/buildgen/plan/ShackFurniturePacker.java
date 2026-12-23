package com.buildgen.plan;

import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.ShackComponent.FurniturePiece;
import java.util.ArrayDeque;
import java.util.ArrayList;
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
 * are scored for closeness/compactness. Each low fixture reserve their actual
 * body rectangle plus two authored clearance rows ({@code ~} AIR layers).
 * Furnaces are preferably backed by a real host wall and always avoid the 2F
 * projection; the roof pass drops any column already owned by the host at or
 * above the canopy row, so 2F floors, walls and columns naturally pierce it.</p>
 */
final class ShackFurniturePacker {
    /** Minimum cell distance between the entrance anchor and any shed rectangle cell. */
    static final int MIN_ENTRY_GAP = 3;
    private static final int MIN_RECT_SIDE = 9;
    private static final int MAX_RECT_SIDE = 13;
    private static final int MIN_USABLE = 78;
    /** Contacts counted per side before the two-face preference is saturated. */
    private static final int ADJACENT_FACE_CONTACT_CAP = 6;
    /** Score reduction per host contact on the weaker of two adjacent sides. */
    private static final int ADJACENT_FACE_CONTACT_SCORE = 20;
    private static final int MAX_SMALL_CANDIDATES = 120;
    private static final int MAX_BIG_CANDIDATES = 120;
    private static final int[] MAX_SEARCH_NODES = {30000};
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

    private record Prepared(RectInt rect, CellSet usable, CellSet roofMain, CellSet eaveLip,
            List<CellSet.Cell> posts, CellSet postSet, CellSet upperProjection,
            CellSet bigAvail, CellSet smallAvail) {
    }

    private record Candidate(Placement placement, CellSet reserved, CellSet body,
            CellSet clear, Set<Long> keys, int score) {
    }

    private ShackFurniturePacker() {
    }

    static Optional<ShackPlan> plan(Site site, ComponentWorld existing,
            List<BlockIntent> rawOut, List<FurniturePiece> pieces) {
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
                wallCells, entrance, along, outward, floorY, upperProjection, protectedRoof);
        rawRects.sort(Comparator.comparingInt(RawRect::score)
                .thenComparingInt(r -> r.rect().x0())
                .thenComparingInt(r -> r.rect().z0())
                .thenComparingInt(r -> r.rect().x1() - r.rect().x0())
                .thenComparingInt(r -> r.rect().z1() - r.rect().z0()));
        for (RawRect raw : rawRects) {
            Optional<Prepared> prepared = prepare(raw.rect(), site, existing, siteRect, structural,
                    landing, wallCells, entrance, along, outward, floorY, upperProjection,
                    doorAbove4, protectedRoof, protectedEave);
            if (prepared.isEmpty()) {
                continue;
            }
            Prepared prep = prepared.get();
            Optional<List<Placement>> chosen = pack(prep, furnitureOrder, wallPieces.size(),
                    site, existing, siteRect, structural, landing, wallCells, entrance, along,
                    outward, floorY);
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

    private static List<RawRect> collectRectangles(Site site,
            ComponentWorld existing, RectInt siteRect, CellSet structural, CellSet landing,
            CellSet wallCells, BoundaryEdge entrance, Direction along, Direction outward,
            int floorY, CellSet upperProjection, CellSet protectedRoof) {
        List<RawRect> out = new ArrayList<>();
        RectInt building = structural.bounds().orElseThrow();
        int ex = entrance.x();
        int ez = entrance.z();
        for (int width = MIN_RECT_SIDE; width <= MAX_RECT_SIDE; width++) {
            for (int depth = MIN_RECT_SIDE; depth <= MAX_RECT_SIDE; depth++) {
                int xMin = building.x0() - width + 1;
                int xMax = building.x1() - 1;
                int zMin = building.z0() - depth + 1;
                int zMax = building.z1() - 1;
                for (int x0 = xMin; x0 <= xMax; x0++) {
                    int x1 = x0 + width;
                    if (x0 - 1 < siteRect.x0() || x1 > siteRect.x1()) {
                        continue;
                    }
                    for (int z0 = zMin; z0 <= zMax; z0++) {
                        int z1 = z0 + depth;
                        if (z0 - 1 < siteRect.z0() || z1 > siteRect.z1()) {
                            continue;
                        }
                        RectInt rect = new RectInt(x0, x1, z0, z1);
                        int bite = 0;
                        int usable = 0;
                        int minDist = Integer.MAX_VALUE;
                        boolean gapOk = true;
                        int northHostContacts = 0;
                        int eastHostContacts = 0;
                        int southHostContacts = 0;
                        int westHostContacts = 0;
                        for (int x = x0; x < x1 && gapOk; x++) {
                            for (int z = z0; z < z1; z++) {
                                int cheb = Math.max(Math.abs(x - ex), Math.abs(z - ez));
                                if (cheb < MIN_ENTRY_GAP) {
                                    gapOk = false;
                                    break;
                                }
                                if (structural.contains(x, z)) {
                                    bite++;
                                    continue;
                                }
                                if (landing.contains(x, z)) {
                                    gapOk = false;
                                    break;
                                }
                                minDist = Math.min(minDist, cheb);
                                if (groundClear(site, existing, x, z, floorY)) {
                                    usable++;
                                    if (structural.contains(x, z - 1)) {
                                        northHostContacts++;
                                    }
                                    if (structural.contains(x + 1, z)) {
                                        eastHostContacts++;
                                    }
                                    if (structural.contains(x, z + 1)) {
                                        southHostContacts++;
                                    }
                                    if (structural.contains(x - 1, z)) {
                                        westHostContacts++;
                                    }
                                }
                            }
                        }
                        if (!gapOk || bite == 0 || usable < MIN_USABLE
                                || minDist == Integer.MAX_VALUE) {
                            continue;
                        }
                        int bigRoom = 0;
                        for (int x = x0; x < x1; x++) {
                            for (int z = z0; z < z1; z++) {
                                if (!structural.contains(x, z) && !landing.contains(x, z)
                                        && groundClear(site, existing, x, z, floorY)
                                        && !upperProjection.contains(x, z)) {
                                    bigRoom++;
                                }
                            }
                        }
                        if (bigRoom < 44) {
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
                        out.add(new RawRect(rect, score));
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
            CellSet wallCells, BoundaryEdge entrance, Direction along, Direction outward,
            int floorY, CellSet upperProjection, Set<Long> doorAbove4, CellSet protectedRoof,
            CellSet protectedEave) {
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
        if (usable.size() < MIN_USABLE || !usable.isConnected()
                || roofMain.size() < 30 || !roofMain.isConnected()) {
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
        // Big furnaces also keep off host main-roof/ceiling columns so a tall
        // smelting flue (now reaching y+5/y+6) can never replace the main roof.
        CellSet bigAvail = usable.difference(postSet).difference(upperProjection)
                .difference(protectedRoof);
        CellSet smallAvail = usable.difference(postSet);
        if (bigAvail.size() < 42) {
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
            CellSet wallCells, BoundaryEdge entrance, Direction along, Direction outward,
            int floorY) {
        List<List<Candidate>> lists = new ArrayList<>();
        for (int i = 0; i < pieces.size(); i++) {
            FurniturePiece piece = pieces.get(i);
            boolean big = i < wallCount;
            CellSet allowed = big ? prep.bigAvail() : prep.smallAvail();
            List<Candidate> candidates = new ArrayList<>();
            if (big) {
                candidates.addAll(generate(piece, allowed, prep, site, existing, siteRect,
                        structural, landing, wallCells, entrance, floorY, true));
                // Both furnace-line pieces must back onto a real host wall or
                // the shed's own rectangle boundary line. No free-standing
                // interior fallback: an infeasible rectangle is skipped and the
                // outer search tries another position/size.
            } else {
                candidates.addAll(generate(piece, allowed, prep, site, existing, siteRect,
                        structural, landing, wallCells, entrance, floorY, false));
            }
            if (candidates.isEmpty()) {
                return Optional.empty();
            }
            candidates.sort(Comparator.comparingInt(Candidate::score)
                    .thenComparingInt(c -> c.placement().originX())
                    .thenComparingInt(c -> c.placement().originZ())
                    .thenComparingInt(c -> c.placement().inward().ordinal()));
            int cap = big ? MAX_BIG_CANDIDATES : MAX_SMALL_CANDIDATES;
            if (candidates.size() > cap) {
                candidates = new ArrayList<>(candidates.subList(0, cap));
            }
            lists.add(candidates);
        }
        MAX_SEARCH_NODES[0] = 30000;
        List<Candidate> chosen = new ArrayList<>();
        Set<Long> occupied = new HashSet<>();
        if (dfs(0, lists, chosen, occupied, prep, site, existing, siteRect, structural, landing,
                floorY)) {
            List<Placement> out = new ArrayList<>();
            for (Candidate c : chosen) {
                out.add(c.placement());
            }
            return Optional.of(out);
        }
        return Optional.empty();
    }

    private static List<Candidate> generate(FurniturePiece piece, CellSet allowed,
            Prepared prep, Site site, ComponentWorld existing, RectInt siteRect,
            CellSet structural, CellSet landing, CellSet wallCells, BoundaryEdge entrance,
            int floorY, boolean requireBacked) {
        List<Candidate> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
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
                // Backing check used the back row at origin; wall cells are not in allowed.
                if (requireBacked && !backed) {
                    continue;
                }
                Placement placement = new Placement(piece, requireBacked, inward, tangent, ox, oz);
                CellSet reservedSet = reserved.build();
                StringBuilder key = new StringBuilder();
                for (CellSet.Cell cell : reservedSet) {
                    key.append(cell.x()).append(',').append(cell.z()).append(';');
                }
                if (!seen.add(inward.ordinal() + "|" + key)) {
                    continue;
                }
                CellSet body = placement.bodyCells();
                CellSet clear = placement.clearanceCells();
                int score = candidateScore(piece, placement, prep, ex, ez, requireBacked,
                        reservedSet, siteRect, existing, floorY);
                Set<Long> keys = new HashSet<>();
                for (CellSet.Cell cell : reservedSet) {
                    keys.add(CellSet.columnKey(cell.x(), cell.z()));
                }
                out.add(new Candidate(placement, reservedSet, body, clear, keys, score));
            }
        }
        return out;
    }

    private static int candidateScore(FurniturePiece piece, Placement placement, Prepared prep,
            int ex, int ez, boolean requireBacked, CellSet reserved, RectInt siteRect,
            ComponentWorld existing, int floorY) {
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

    private static boolean dfs(int index, List<List<Candidate>> lists, List<Candidate> chosen,
            Set<Long> occupied, Prepared prep, Site site, ComponentWorld existing,
            RectInt siteRect, CellSet structural, CellSet landing, int floorY) {
        if (MAX_SEARCH_NODES[0]-- <= 0) {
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
            // Bodies only remove walkable cells, so interior disconnection / a
            // blocked open side can never recover after more pieces are added.
            // Prune such prefixes immediately instead of exploding the leaf search.
            if (interiorConnectivityOk(chosen, prep)
                    && dfs(index + 1, lists, chosen, occupied, prep, site, existing, siteRect,
                    structural, landing, floorY)) {
                return true;
            }
            chosen.remove(chosen.size() - 1);
            for (long key : added) {
                occupied.remove(key);
            }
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
        Set<Long> floorKeys = new HashSet<>();
        for (CellSet.Cell cell : prep.usable()) {
            floorKeys.add(CellSet.columnKey(cell.x(), cell.z()));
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
        for (long floor : floorKeys) {
            if (bodies.contains(floor) || postKeys.contains(floor)) {
                continue;
            }
            int fx = (int) (floor >> 32);
            int fz = (int) floor;
            if (hardExisting(existing.get(site.toLocal(fx, floorY + 1, fz)))) {
                continue;
            }
            if (!seen.contains(floor)) {
                return false;
            }
        }
        // Interior walking connectivity: the walkable usable floor (body/post
        // cells removed) must be one connected component reachable from the
        // landing, so furniture cannot wall off an interior pocket or separate
        // the open sides from each other.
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
        CellSet.Cell firstWalkable = walkable.iterator().next();
        Set<Long> interior = RoomInteriorSupport.flood4(walkable,
                List.of(firstWalkable));
        if (interior.size() != walkable.size()) {
            return false;
        }
        for (CellSet.Cell cell : walkable) {
            if (!seen.contains(CellSet.columnKey(cell.x(), cell.z()))) {
                return false;
            }
        }
        // Every rectangle side that is not fully bitten by the host is an open
        // wall line/front: it needs at least one walkable perimeter cell in
        // that same connected interior domain. (All walkable cells are already
        // in one component above, so these edges are pairwise connected.)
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
                    if (!onSide) {
                        continue;
                    }
                    if (prep.usable().contains(x, z)) {
                        usableOnSide++;
                        if (walkable.contains(x, z)) {
                            walkableOnSide++;
                        }
                    }
                }
            }
            if (usableOnSide > 0 && walkableOnSide == 0) {
                return false;
            }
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
