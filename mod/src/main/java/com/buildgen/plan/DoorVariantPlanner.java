package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.seed.SeedResolver;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import net.minecraft.core.Direction;

/**
 * The single door-variant path: picks one {@link DoorProfile} per door from its
 * group's weight list, then expands the profile into one or two leaves on the
 * same wall run. Entry single/double and room single/double differ only in the
 * profile and its weights; there is no per-kind layout algorithm.
 *
 * <p>A double profile is only accepted when the neighbouring wall cell keeps the
 * same two sides (same rooms, same exterior/interior nature) and clears the
 * door openings reserved so far, corner posts, protected cells, the stair shaft
 * and any blocked column. When no second cell qualifies the door falls back to
 * the single profile of the same group and the primary wall cell never moves.
 * The second leaf is added to the caller's reserved set immediately, so later
 * doors, windows and other openings see it as an occupied opening column.</p>
 *
 * <p>All geometry is authored in house-local coordinates; {@link Orientation}
 * converts the stored facing to world direction at write time. Same root seed,
 * same door order and same weights always give the same profiles and leaves.</p>
 */
public final class DoorVariantPlanner {
    /** One entry of a group weight list. Weights are relative; enabled entries sum per group. */
    public record Weight(String profileId, int weight) {
        public Weight {
            Objects.requireNonNull(profileId, "profileId");
            if (profileId.isBlank()) {
                throw new IllegalArgumentException("door weight profile id must not be blank");
            }
            if (weight < 0) {
                throw new IllegalArgumentException(
                        "door weight for '" + profileId + "' must be >= 0: " + weight);
            }
        }
    }

    /**
     * The configured weight list of both door groups. A group needs at least one
     * positive weight; a zero weight keeps the profile known but unselectable.
     */
    public record WeightTable(List<Weight> entry, List<Weight> room) {
        public static final WeightTable DEFAULT = new WeightTable(
                List.of(new Weight(DoorProfile.ENTRY_SINGLE.id(), 20),
                        new Weight(DoorProfile.ENTRY_DOUBLE.id(), 80)),
                List.of(new Weight(DoorProfile.ROOM_SINGLE.id(), 75),
                        new Weight(DoorProfile.ROOM_DOUBLE.id(), 25)));

        public WeightTable {
            entry = List.copyOf(Objects.requireNonNull(entry, "entry"));
            room = List.copyOf(Objects.requireNonNull(room, "room"));
            requirePositive(entry, DoorProfile.ENTRY_GROUP);
            requirePositive(room, DoorProfile.ROOM_GROUP);
        }

        public List<Weight> forUse(DoorKind use) {
            Objects.requireNonNull(use, "use");
            return use == DoorKind.ENTRY ? entry : room;
        }

        private static void requirePositive(List<Weight> weights, String group) {
            if (weights.stream().noneMatch(weight -> weight.weight() > 0)) {
                throw new IllegalArgumentException(
                        "door weight group '" + group + "' needs at least one positive weight");
            }
        }
    }

    /**
     * Everything needed to choose a profile: the known profiles by id plus the
     * two group weight lists. Default wiring keeps the historical ratios.
     */
    public record Catalog(Map<String, DoorProfile> profiles, WeightTable weights) {
        public static final Catalog DEFAULT = new Catalog(
                defaultProfiles(), WeightTable.DEFAULT);

        public Catalog {
            Objects.requireNonNull(profiles, "profiles");
            profiles = Map.copyOf(profiles);
            Objects.requireNonNull(weights, "weights");
            for (Map.Entry<String, DoorProfile> entry : profiles.entrySet()) {
                DoorProfile profile = Objects.requireNonNull(
                        entry.getValue(), "door profile " + entry.getKey());
                if (!entry.getKey().equals(profile.id())) {
                    throw new IllegalArgumentException("door profile map key '"
                            + entry.getKey() + "' does not match profile id '" + profile.id() + "'");
                }
            }
            requireGroupProfiles(profiles, weights.entry(), DoorKind.ENTRY);
            requireGroupProfiles(profiles, weights.room(), DoorKind.ROOM);
        }

        private static Map<String, DoorProfile> defaultProfiles() {
            Map<String, DoorProfile> byId = new LinkedHashMap<>();
            for (DoorProfile profile : DoorProfile.DEFAULTS) {
                byId.put(profile.id(), profile);
            }
            return byId;
        }

        private static void requireGroupProfiles(
                Map<String, DoorProfile> profiles, List<Weight> weights, DoorKind use) {
            for (Weight weight : weights) {
                DoorProfile profile = profiles.get(weight.profileId());
                if (profile == null) {
                    throw new IllegalArgumentException("door weight list references unknown "
                            + "profile '" + weight.profileId() + "'");
                }
                if (profile.use() != use) {
                    throw new IllegalArgumentException("door profile '" + profile.id()
                            + "' belongs to " + profile.use() + " but is listed in the "
                            + use + " weight group");
                }
            }
        }
    }

    /** One door block column with its authored hinge side in house-local terms. */
    public record Leaf(GridPos cell, boolean rightHinge) {
        public Leaf {
            Objects.requireNonNull(cell, "cell");
        }
    }

    /** A door's selected profile and its leaves, primary wall cell first. */
    public record Layout(DoorProfile profile, List<Leaf> leaves) {
        public Layout {
            Objects.requireNonNull(profile, "profile");
            leaves = List.copyOf(Objects.requireNonNull(leaves, "leaves"));
            if (leaves.size() != profile.leafCount()) {
                throw new IllegalArgumentException("door profile '" + profile.id()
                        + "' needs " + profile.leafCount() + " leaves, got " + leaves.size());
            }
        }

        /** The planned wall cell from the door graph; a double door never moves it. */
        public GridPos primary() {
            return leaves.get(0).cell();
        }

        public boolean doubleLeaf() {
            return leaves.size() == 2;
        }

        /** Second leaf cell, or null for a single door. */
        public GridPos second() {
            return leaves.size() == 2 ? leaves.get(1).cell() : null;
        }
    }

    /** Variant per planned door wall cell, keyed by the primary wall cell. */
    public record Plan(Map<GridPos, Layout> layouts) {
        public Plan {
            Objects.requireNonNull(layouts, "layouts");
            layouts = Map.copyOf(layouts);
        }

        public static Plan empty() {
            return new Plan(Map.of());
        }

        public Optional<Layout> at(GridPos wallCell) {
            Objects.requireNonNull(wallCell, "wallCell");
            return Optional.ofNullable(layouts.get(wallCell));
        }

        public CellSet extraLeafCells() {
            CellSet.Builder builder = CellSet.builder();
            for (Layout layout : layouts.values()) {
                for (int index = 1; index < layout.leaves().size(); index++) {
                    GridPos cell = layout.leaves().get(index).cell();
                    builder.add(new RectInt(cell.x(), cell.x() + 1, cell.z(), cell.z() + 1));
                }
            }
            return builder.build();
        }
    }

    private DoorVariantPlanner() {
    }

    // -------------------------------------------------------------- selection

    /**
     * Weighted profile choice for one door. {@code seed} is that door's own
     * subseed, so callers draw one per door and never reuse the root seed for
     * every door; the group seed is derived from it again.
     */
    public static DoorProfile choose(long seed, boolean exterior, String group) {
        return choose(seed, exterior, group, Catalog.DEFAULT);
    }

    public static DoorProfile choose(
            long seed, boolean exterior, String group, Catalog catalog) {
        Objects.requireNonNull(group, "group");
        Objects.requireNonNull(catalog, "catalog");
        DoorKind use = exterior ? DoorKind.ENTRY : DoorKind.ROOM;
        String expected = DoorProfile.groupOf(use);
        if (!expected.equals(group)) {
            throw new IllegalArgumentException(
                    "door group '" + group + "' cannot be used for " + (exterior ? "ENTRY" : "ROOM")
                            + " doors; expected '" + expected + "'");
        }
        List<Weight> weights = catalog.weights().forUse(use);
        long total = 0;
        for (Weight weight : weights) {
            requireProfile(catalog, weight.profileId(), use).requireGroup(exterior);
            total += weight.weight();
        }
        if (total <= 0 || total > Integer.MAX_VALUE) {
            throw new IllegalStateException(
                    "door group '" + group + "' weight total is unusable: " + total);
        }
        StableRandom random = new StableRandom(SeedResolver.derive(seed, "doors.variant." + group));
        int roll = random.nextInt((int) total);
        for (Weight weight : weights) {
            roll -= weight.weight();
            if (roll < 0) {
                return requireProfile(catalog, weight.profileId(), use);
            }
        }
        throw new IllegalStateException(
                "door group '" + group + "' weight total " + total + " does not cover roll");
    }

    private static DoorProfile requireProfile(Catalog catalog, String id, DoorKind use) {
        DoorProfile profile = catalog.profiles().get(id);
        if (profile == null) {
            throw new IllegalStateException("door profile '" + id + "' is not known");
        }
        if (profile.use() != use) {
            throw new IllegalStateException(
                    "door profile '" + id + "' belongs to " + profile.use()
                            + " but the weight list is for " + use);
        }
        return profile;
    }

    // ---------------------------------------------------------------- planning

    /**
     * Plans every ground-floor door variant over the accepted door graph. The
     * primary wall cells are reserved first, then doors are processed in door
     * order so a second leaf can never take another door's opening.
     */
    public static Plan planGround(
            FloorPlan floor, BuildingShell shell, DoorPlan doors, long seed, CellSet posts) {
        return planGround(floor, shell, doors, seed, posts, Catalog.DEFAULT);
    }

    public static Plan planGround(
            FloorPlan floor,
            BuildingShell shell,
            DoorPlan doors,
            long seed,
            CellSet posts,
            Catalog catalog) {
        Objects.requireNonNull(floor, "floor");
        Objects.requireNonNull(shell, "shell");
        Objects.requireNonNull(doors, "doors");
        Objects.requireNonNull(posts, "posts");
        Objects.requireNonNull(catalog, "catalog");
        if (floor.floorY() != doors.entryWallCell().y()) {
            throw new IllegalArgumentException("door graph floor height " + doors.entryWallCell().y()
                    + " does not match the floor " + floor.floorY());
        }
        Set<Long> reserved = keys(doors.doorWallCells());
        reserved.addAll(keys(doors.doorHeadCells()));
        reserved.addAll(keys(doors.passageWallCells()));
        reserved.addAll(keys(doors.passageHeadCells()));
        Set<Long> postKeys = keys(posts);
        StableRandom random = new StableRandom(SeedResolver.derive(seed, "doors.variant.ground"));
        Map<GridPos, Layout> layouts = new LinkedHashMap<>();
        for (Door door : doors.doors()) {
            RoomPlan parent = floor.roomById(door.roomA()).orElseThrow(
                    () -> new IllegalArgumentException(
                            "door parent room '" + door.roomA() + "' does not exist"));
            Direction facing = directionOf(door.axis());
            BiPredicate<WallInfo, GridPos> wallRule;
            Predicate<GridPos> parentSide = pos -> parent.cells().contains(pos.x(), pos.z());
            Predicate<GridPos> childSide;
            if (door.kind() == DoorKind.ENTRY) {
                wallRule = (info, pos) -> info.exterior() && !info.entryDoorWall();
                childSide = pos -> !parent.cells().contains(pos.x(), pos.z());
            } else {
                RoomPlan child = floor.roomById(door.roomB()).orElseThrow(
                        () -> new IllegalArgumentException(
                                "door child room '" + door.roomB() + "' does not exist"));
                CellSet protectedCells = floor.protectedCells();
                wallRule = (info, pos) -> !info.exterior()
                        && !protectedCells.contains(pos.x(), pos.z());
                childSide = pos -> child.cells().contains(pos.x(), pos.z());
            }
            layouts.put(door.wallCell(), planDoor(
                    door.wallCell(), facing, door.kind(), random.nextLong(), shell,
                    wallRule, parentSide, childSide, reserved, postKeys, catalog));
        }
        return new Plan(layouts);
    }

    /**
     * Plans one door variant at an already chosen wall cell. Also used by the
     * upper storey, whose door sites are not part of a {@link DoorPlan}: the
     * caller supplies the side ownership and wall rules in the same shape.
     */
    public static Layout planDoor(
            GridPos wall,
            Direction facing,
            DoorKind use,
            long seed,
            BuildingShell shell,
            BiPredicate<WallInfo, GridPos> wallRule,
            Predicate<GridPos> parentSide,
            Predicate<GridPos> childSide,
            Set<Long> reserved,
            Set<Long> posts,
            Catalog catalog) {
        Objects.requireNonNull(wall, "wall");
        Objects.requireNonNull(facing, "facing");
        Objects.requireNonNull(use, "use");
        Objects.requireNonNull(shell, "shell");
        Objects.requireNonNull(wallRule, "wallRule");
        Objects.requireNonNull(parentSide, "parentSide");
        Objects.requireNonNull(childSide, "childSide");
        Objects.requireNonNull(reserved, "reserved");
        Objects.requireNonNull(posts, "posts");
        Objects.requireNonNull(catalog, "catalog");
        if (!facing.getAxis().isHorizontal()) {
            throw new IllegalArgumentException("door facing must be horizontal: " + facing);
        }
        DoorProfile profile = choose(seed, use == DoorKind.ENTRY, DoorProfile.groupOf(use), catalog);
        if (profile.doubleLeaf()) {
            GridPos second = secondLeaf(
                    wall, facing, shell, wallRule, parentSide, childSide, reserved, posts);
            if (second == null) {
                // A wide hit with no legal neighbour falls back to the single
                // door; the primary wall cell and the door edge never move.
                return single(DoorProfile.singleFallback(use), wall);
            }
            reserved.add(key(second.x(), second.z()));
            return pair(profile, wall, facing, second);
        }
        return single(profile, wall);
    }

    // ---------------------------------------------------------------- geometry

    private static GridPos secondLeaf(
            GridPos wall,
            Direction facing,
            BuildingShell shell,
            BiPredicate<WallInfo, GridPos> wallRule,
            Predicate<GridPos> parentSide,
            Predicate<GridPos> childSide,
            Set<Long> reserved,
            Set<Long> posts) {
        int dx = facing.getStepX();
        int dz = facing.getStepZ();
        for (GridPos candidate : new GridPos[] {
                leftCell(wall, facing), rightCell(wall, facing)}) {
            long candidateKey = key(candidate.x(), candidate.z());
            GridPos beyond = new GridPos(
                    2 * candidate.x() - wall.x(), candidate.y(),
                    2 * candidate.z() - wall.z());
            if (posts.contains(candidateKey) || reserved.contains(candidateKey)
                    || reserved.contains(key(beyond.x(), beyond.z()))
                    || posts.contains(key(beyond.x(), beyond.z()))) {
                continue;
            }
            WallInfo info = shell.wallAt(candidate).orElse(null);
            if (info == null || info.shaftAdjacent() || !wallRule.test(info, candidate)) {
                continue;
            }
            // The second leaf must continue the same straight wall run: the
            // parent stays on the parent side and the child on the child side.
            if (!parentSide.test(candidate.offset(-dx, 0, -dz))
                    || !childSide.test(candidate.offset(dx, 0, dz))) {
                continue;
            }
            return candidate;
        }
        return null;
    }

    private static Layout single(DoorProfile profile, GridPos wall) {
        return new Layout(profile, List.of(new Leaf(wall, false)));
    }

    private static Layout pair(
            DoorProfile profile, GridPos wall, Direction facing, GridPos second) {
        boolean secondIsLeft = second.equals(leftCell(wall, facing));
        return new Layout(profile, List.of(
                new Leaf(wall, secondIsLeft),
                new Leaf(second, !secondIsLeft)));
    }

    /**
     * Cell on the leaf that takes {@code hinge=left} when the door front points
     * along {@code facing}: the left jamb is on the {@code (-dz, dx)} side. With
     * both leaves sharing one facing this puts the hinges on the outer edges and
     * the handles on the middle seam.
     */
    static GridPos leftCell(GridPos wall, Direction facing) {
        return new GridPos(wall.x() - facing.getStepZ(), wall.y(),
                wall.z() + facing.getStepX());
    }

    static GridPos rightCell(GridPos wall, Direction facing) {
        return new GridPos(wall.x() + facing.getStepZ(), wall.y(),
                wall.z() - facing.getStepX());
    }

    static Direction directionOf(Side side) {
        return switch (side) {
            case NORTH -> Direction.NORTH;
            case EAST -> Direction.EAST;
            case SOUTH -> Direction.SOUTH;
            case WEST -> Direction.WEST;
        };
    }

    private static Set<Long> keys(CellSet cells) {
        Set<Long> keys = new HashSet<>();
        for (CellSet.Cell cell : cells) {
            keys.add(key(cell.x(), cell.z()));
        }
        return keys;
    }

    static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xFFFFFFFFL);
    }

}
