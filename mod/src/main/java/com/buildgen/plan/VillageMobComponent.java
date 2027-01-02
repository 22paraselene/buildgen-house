package com.buildgen.plan;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ComponentRule;
import com.buildgen.config.CountSpec;
import com.buildgen.geom.CellSet;
import com.buildgen.seed.SeedResolver;
import com.buildgen.style.StylePack;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;

/**
 * Building component that plans initial village-mob spawns (villagers, iron
 * golem, stray cats, and enclosed pen/stable livestock) from the finished
 * building geometry and placed beds, bells, workstations and annexes.
 *
 * <p>Opt-in per building via {@code components.village_mobs}. Block generation
 * is unchanged: {@link #attach} emits no block intents, and {@link #plan}
 * inspects the merged final block intents after annexes finish so every chosen
 * spawn cell has verified solid support and collision-free headroom inside the
 * building footprint.</p>
 */
public final class VillageMobComponent implements HouseComponent {
    public static final String ID = "village_mobs";

    public static final String OWNER_VILLAGER = "component." + ID + ".villager";
    public static final String OWNER_IRON_GOLEM = "component." + ID + ".iron_golem";
    public static final String OWNER_CAT = "component." + ID + ".cat";
    public static final String OWNER_LIVESTOCK = "component." + ID + ".livestock";

    public static final String ENTITY_VILLAGER = "minecraft:villager";
    public static final String ENTITY_IRON_GOLEM = "minecraft:iron_golem";
    public static final String ENTITY_CAT = "minecraft:cat";
    public static final String ENTITY_PIG = "minecraft:pig";
    public static final String ENTITY_HORSE = "minecraft:horse";

    private static final int MAX_VILLAGERS_PER_BUILDING = 3;
    private static final int BABY_CHANCE_PERCENT = 15;
    private static final int HOUSE_CAT_CHANCE_PERCENT = 20;
    private static final int PIGS_PER_PEN = 2;
    private static final int HORSES_PER_STABLE = 2;

    /** Vanilla 1.21.1 CatVariant registry ids used for deterministic selection. */
    private static final List<String> CAT_VARIANTS = List.of(
            "minecraft:tabby",
            "minecraft:black",
            "minecraft:red",
            "minecraft:siamese",
            "minecraft:british_shorthair",
            "minecraft:calico",
            "minecraft:persian",
            "minecraft:ragdoll",
            "minecraft:white",
            "minecraft:jellie",
            "minecraft:all_black");

    private static final Set<String> ALWAYS_WORKSTATIONS = Set.of(
            "minecraft:blast_furnace",
            "minecraft:smoker",
            "minecraft:cartography_table",
            "minecraft:brewing_stand",
            "minecraft:composter",
            "minecraft:fletching_table",
            "minecraft:grindstone",
            "minecraft:lectern",
            "minecraft:loom",
            "minecraft:smithing_table",
            "minecraft:stonecutter");

    private static final Direction[] HORIZONTAL = {
            Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST
    };

    private record Anchor(RoomPlan room, int floorLocalY, LocalPos pos) {}

    private record FloorView(int floorLocalY, List<RoomPlan> rooms) {}

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Phase phase() {
        return Phase.AFTER_FURNITURE;
    }

    @Override
    public void attach(ComponentContext context, ComponentSetting setting, List<BlockIntent> out) {
        // Entity planning runs once after annexes finish; this component emits no blocks.
    }

    static List<EntityIntent> plan(
            GroundFloorPlan ground,
            List<UpperFloorPlan> upperFloors,
            BuildingConfig config,
            StylePack style,
            List<BlockIntent> finalBlocks,
            long seed) {
        ComponentRule rawRule = config.components().get(ID);
        if (rawRule == null) {
            return List.of();
        }
        ComponentRuleResolver.ResolvedRule resolved = ComponentRuleResolver.resolve(config, ID, 1);
        if (!resolved.enabled() || resolved.chance() <= 0) {
            return List.of();
        }
        StableRandom rng = new StableRandom(SeedResolver.derive(seed, "components." + ID));
        if (!ComponentRuleResolver.roll(resolved.chance(), rng)) {
            return List.of();
        }

        Map<LocalPos, BlockIntent> merged = mergeBlocks(finalBlocks);
        int groundFloorY = ground.floor().floorY();
        List<FloorView> floors = collectFloors(ground, upperFloors, groundFloorY);

        List<EntityIntent> planned = new ArrayList<>();
        Set<LocalPos> occupied = new HashSet<>();

        List<LocalPos> bells = findBells(merged);
        boolean openPlaza = RoofCatalog.NONE.equals(config.roofKind());
        if (openPlaza && !bells.isEmpty()) {
            planGatheringPlaza(floors, merged, bells.getFirst(), rng, occupied, planned);
            return List.copyOf(planned);
        }
        if (openPlaza) {
            planOpenPublicPlaza(floors, merged, rng, occupied, planned);
            return List.copyOf(planned);
        }

        // Enclosed buildings: villagers from beds/workstations + optional stray cat + annex livestock.
        List<Anchor> beds = findBeds(floors, merged, groundFloorY);
        List<Anchor> stations = findWorkstations(floors, ground.floor().annexPlans(), config, style,
                merged, groundFloorY);
        boolean hasLivestockAnnex = false;
        for (AnnexPlan annex : ground.floor().annexPlans()) {
            String profileId = RoomStructureRenderer.profile(config, style, annex.room()).id();
            if (isLivestockAnnex(profileId)) {
                hasLivestockAnnex = true;
                planAnnexLivestock(annex, profileId, groundFloorY, merged, rng, occupied, planned);
            }
        }

        int villagerTarget = resolveVillagerCount(rawRule, resolved.count(), beds.size(),
                stations.size(), hasLivestockAnnex, rng);
        planVillagers(villagerTarget, beds, stations, floors, merged, groundFloorY, rng, occupied, planned);

        if (!beds.isEmpty() && ComponentRuleResolver.roll(HOUSE_CAT_CHANCE_PERCENT, rng)) {
            planHouseCat(floors, merged, groundFloorY, rng, occupied, planned);
        }

        return List.copyOf(planned);
    }

    private static void planGatheringPlaza(
            List<FloorView> floors,
            Map<LocalPos, BlockIntent> merged,
            LocalPos bellPos,
            StableRandom rng,
            Set<LocalPos> occupied,
            List<EntityIntent> out) {
        if (floors.isEmpty()) {
            return;
        }
        FloorView ground = floors.getFirst();
        List<LocalPos> golemCandidates = collectStandCells(ground.rooms(), ground.floorLocalY(),
                merged, 3, 3, occupied);
        golemCandidates.sort(Comparator
                .comparingInt((LocalPos p) -> horizontalDistSq(p, bellPos))
                .thenComparingInt(LocalPos::forward)
                .thenComparingInt(LocalPos::right));
        if (!golemCandidates.isEmpty()) {
            LocalPos spot = golemCandidates.getFirst();
            reserveWide(occupied, spot);
            out.add(new EntityIntent(spot, ENTITY_IRON_GOLEM, facingToward(spot, bellPos, rng),
                    OWNER_IRON_GOLEM, true, false, ""));
        }

        List<LocalPos> catCandidates = collectStandCells(ground.rooms(), ground.floorLocalY(),
                merged, 1, 2, occupied);
        if (!catCandidates.isEmpty()) {
            LocalPos spot = pickSpread(catCandidates, bellPos, rng);
            occupied.add(spot);
            out.add(new EntityIntent(spot, ENTITY_CAT, randomFacing(rng),
                    OWNER_CAT, true, false, pickCatVariant(rng)));
        }
    }

    private static void planOpenPublicPlaza(
            List<FloorView> floors,
            Map<LocalPos, BlockIntent> merged,
            StableRandom rng,
            Set<LocalPos> occupied,
            List<EntityIntent> out) {
        if (floors.isEmpty()) {
            return;
        }
        FloorView ground = floors.getFirst();
        List<LocalPos> catCandidates = collectStandCells(ground.rooms(), ground.floorLocalY(),
                merged, 1, 2, occupied);
        if (!catCandidates.isEmpty()) {
            LocalPos spot = catCandidates.get(rng.nextInt(catCandidates.size()));
            occupied.add(spot);
            out.add(new EntityIntent(spot, ENTITY_CAT, randomFacing(rng),
                    OWNER_CAT, true, false, pickCatVariant(rng)));
        }
    }

    private static int resolveVillagerCount(
            ComponentRule rawRule,
            CountSpec resolvedCount,
            int bedCount,
            int stationCount,
            boolean hasLivestockAnnex,
            StableRandom rng) {
        if (rawRule.count() != null) {
            int min = Math.max(0, resolvedCount.min());
            int max = Math.max(min, resolvedCount.max());
            return min == max ? min : min + rng.nextInt(max - min + 1);
        }
        if (bedCount > 0) {
            return Math.min(bedCount, MAX_VILLAGERS_PER_BUILDING);
        }
        if (stationCount > 0) {
            return 1;
        }
        // Bedless pure-animal stable with no beds or workstations keeps its animals without forcing a villager.
        return hasLivestockAnnex ? 0 : 1;
    }

    private static void planVillagers(
            int target,
            List<Anchor> beds,
            List<Anchor> stations,
            List<FloorView> floors,
            Map<LocalPos, BlockIntent> merged,
            int groundFloorY,
            StableRandom rng,
            Set<LocalPos> occupied,
            List<EntityIntent> out) {
        if (target <= 0 || floors.isEmpty()) {
            return;
        }
        List<Anchor> anchors = new ArrayList<>();
        anchors.addAll(beds);
        anchors.addAll(stations);

        int placed = 0;
        for (int i = 0; i < target; i++) {
            LocalPos spot = null;
            LocalPos focus = null;
            if (i < anchors.size()) {
                Anchor anchor = anchors.get(i);
                focus = anchor.pos();
                spot = pickInRoomNear(anchor.room(), anchor.floorLocalY(), anchor.pos(),
                        merged, 1, 2, occupied);
                if (spot == null) {
                    spot = pickOnFloorNear(findFloor(floors, anchor.floorLocalY()),
                            anchor.pos(), merged, 1, 2, occupied);
                }
            }
            if (spot == null) {
                spot = pickAnyIndoor(floors, merged, 1, 2, occupied, rng);
            }
            if (spot == null) {
                break;
            }
            occupied.add(spot);
            boolean baby = target >= 2 && placed >= 1 && ComponentRuleResolver.roll(BABY_CHANCE_PERCENT, rng);
            Direction facing = focus != null ? facingToward(spot, focus, rng) : randomFacing(rng);
            out.add(new EntityIntent(spot, ENTITY_VILLAGER, facing, OWNER_VILLAGER, false, baby, ""));
            placed++;
        }
    }

    private static void planHouseCat(
            List<FloorView> floors,
            Map<LocalPos, BlockIntent> merged,
            int groundFloorY,
            StableRandom rng,
            Set<LocalPos> occupied,
            List<EntityIntent> out) {
        if (floors.isEmpty()) {
            return;
        }
        FloorView ground = floors.getFirst();
        List<LocalPos> living = new ArrayList<>();
        for (RoomPlan room : ground.rooms()) {
            if (room.spec().type() == RoomType.LIVING) {
                living.addAll(collectStandCells(List.of(room), ground.floorLocalY(), merged, 1, 1, occupied));
            }
        }
        List<LocalPos> candidates = living.isEmpty()
                ? collectStandCells(ground.rooms(), ground.floorLocalY(), merged, 1, 1, occupied)
                : living;
        if (!candidates.isEmpty()) {
            LocalPos spot = candidates.get(rng.nextInt(candidates.size()));
            occupied.add(spot);
            out.add(new EntityIntent(spot, ENTITY_CAT, randomFacing(rng),
                    OWNER_CAT, true, false, pickCatVariant(rng)));
        }
    }

    private static boolean isLivestockAnnex(String profileId) {
        return "animal_pen".equals(profileId) || "stable".equals(profileId);
    }

    private static void planAnnexLivestock(
            AnnexPlan annex,
            String profileId,
            int groundFloorY,
            Map<LocalPos, BlockIntent> merged,
            StableRandom rng,
            Set<LocalPos> occupied,
            List<EntityIntent> out) {
        int floorLocalY = annex.shack().floorY() - groundFloorY;
        if ("animal_pen".equals(profileId)) {
            List<LocalPos> candidates = collectStandCells(List.of(annex.room()), floorLocalY,
                    merged, 1, 1, occupied);
            placeSpreadLivestock(candidates, PIGS_PER_PEN, ENTITY_PIG, false, rng, occupied, out);
        } else if ("stable".equals(profileId)) {
            // Horse hitbox is ~1.4x1.6: require 3x3 horizontal x 2 vertical clearance so it never suffocates.
            List<LocalPos> candidates = collectStandCells(List.of(annex.room()), floorLocalY,
                    merged, 3, 2, occupied);
            placeSpreadLivestock(candidates, HORSES_PER_STABLE, ENTITY_HORSE, true, rng, occupied, out);
        }
    }

    private static void placeSpreadLivestock(
            List<LocalPos> candidates,
            int maxCount,
            String entityId,
            boolean wide,
            StableRandom rng,
            Set<LocalPos> occupied,
            List<EntityIntent> out) {
        if (candidates.isEmpty() || maxCount <= 0) {
            return;
        }
        List<LocalPos> pool = new ArrayList<>(candidates);
        List<LocalPos> chosen = new ArrayList<>();
        for (int i = 0; i < maxCount && !pool.isEmpty(); i++) {
            LocalPos pick;
            if (chosen.isEmpty()) {
                pick = pool.get(rng.nextInt(pool.size()));
            } else {
                LocalPos anchor = chosen.getLast();
                pool.sort(Comparator
                        .comparingInt((LocalPos p) -> horizontalDistSq(p, anchor)).reversed()
                        .thenComparingInt(LocalPos::forward)
                        .thenComparingInt(LocalPos::right));
                pick = pool.getFirst();
            }
            if (occupied.contains(pick)) {
                pool.remove(pick);
                i--;
                continue;
            }
            if (wide) {
                reserveWide(occupied, pick);
            } else {
                occupied.add(pick);
            }
            chosen.add(pick);
            pool.removeIf(p -> occupied.contains(p) || (wide && chebyshev(p, pick) <= 2));
            out.add(new EntityIntent(pick, entityId, randomFacing(rng),
                    OWNER_LIVESTOCK, true, false, ""));
        }
    }

    private static List<FloorView> collectFloors(
            GroundFloorPlan ground, List<UpperFloorPlan> upperFloors, int groundFloorY) {
        List<FloorView> views = new ArrayList<>();
        views.add(new FloorView(0, ground.floor().rooms()));
        for (UpperFloorPlan upper : upperFloors) {
            views.add(new FloorView(upper.floorY() - groundFloorY, upper.rooms().rooms()));
        }
        return views;
    }

    private static FloorView findFloor(List<FloorView> floors, int floorLocalY) {
        for (FloorView floor : floors) {
            if (floor.floorLocalY() == floorLocalY) {
                return floor;
            }
        }
        return floors.getFirst();
    }

    private static List<LocalPos> findBells(Map<LocalPos, BlockIntent> merged) {
        List<LocalPos> bells = new ArrayList<>();
        for (BlockIntent intent : merged.values()) {
            if ("minecraft:bell".equals(intent.state().id())) {
                bells.add(intent.pos());
            }
        }
        bells.sort(Comparator.comparingInt(LocalPos::y)
                .thenComparingInt(LocalPos::forward)
                .thenComparingInt(LocalPos::right));
        return bells;
    }

    private static List<Anchor> findBeds(
            List<FloorView> floors, Map<LocalPos, BlockIntent> merged, int groundFloorY) {
        List<Anchor> beds = new ArrayList<>();
        for (FloorView floor : floors) {
            int standY = floor.floorLocalY() + 1;
            for (RoomPlan room : floor.rooms()) {
                for (CellSet.Cell cell : sortedCells(room.cells())) {
                    LocalPos pos = ComponentContext.toLocal(cell.x(), groundFloorY + standY, cell.z(), groundFloorY);
                    BlockIntent intent = merged.get(pos);
                    if (intent != null && isBedHead(intent.state())) {
                        beds.add(new Anchor(room, floor.floorLocalY(), pos));
                    }
                }
            }
        }
        return beds;
    }

    private static List<Anchor> findWorkstations(
            List<FloorView> floors,
            List<AnnexPlan> annexes,
            BuildingConfig config,
            StylePack style,
            Map<LocalPos, BlockIntent> merged,
            int groundFloorY) {
        List<Anchor> stations = new ArrayList<>();
        for (FloorView floor : floors) {
            scanWorkstationsInRooms(floor.rooms(), floor.floorLocalY(), groundFloorY, merged, stations);
        }
        // Scan non-livestock annexes (e.g. blacksmith smithy) while excluding livestock pens/stables.
        for (AnnexPlan annex : annexes) {
            String profileId = RoomStructureRenderer.profile(config, style, annex.room()).id();
            if (isLivestockAnnex(profileId)) {
                continue;
            }
            int annexFloorLocalY = annex.shack().floorY() - groundFloorY;
            scanWorkstationsInRooms(List.of(annex.room()), annexFloorLocalY, groundFloorY, merged, stations);
        }
        return stations;
    }

    private static void scanWorkstationsInRooms(
            List<RoomPlan> rooms,
            int floorLocalY,
            int groundFloorY,
            Map<LocalPos, BlockIntent> merged,
            List<Anchor> out) {
        int standY = floorLocalY + 1;
        for (RoomPlan room : rooms) {
            for (CellSet.Cell cell : sortedCells(room.cells())) {
                for (int dy = 0; dy <= 1; dy++) {
                    LocalPos pos = ComponentContext.toLocal(
                            cell.x(), groundFloorY + standY + dy, cell.z(), groundFloorY);
                    BlockIntent intent = merged.get(pos);
                    if (intent != null && isWorkstation(intent)) {
                        out.add(new Anchor(room, floorLocalY, pos));
                        break;
                    }
                }
            }
        }
    }

    static boolean isBedHead(BlockSpec state) {
        return state.id().endsWith("_bed") && "head".equals(state.property("part").orElse(""));
    }

    static boolean isWorkstation(BlockIntent intent) {
        String id = intent.state().id();
        String owner = intent.owner();
        if ("minecraft:composter".equals(id)
                && ("component.kitchen_cabinet".equals(owner) || "component.storage_cabinet".equals(owner))) {
            return false;
        }
        if (ALWAYS_WORKSTATIONS.contains(id)) {
            return true;
        }
        if ("minecraft:barrel".equals(id)) {
            return "component.fish_counter".equals(owner);
        }
        if ("minecraft:cauldron".equals(id) || "minecraft:water_cauldron".equals(id)) {
            return "component.vat_bench".equals(owner);
        }
        return false;
    }

    private static LocalPos pickInRoomNear(
            RoomPlan room,
            int floorLocalY,
            LocalPos target,
            Map<LocalPos, BlockIntent> merged,
            int widthCells,
            int heightCells,
            Set<LocalPos> occupied) {
        List<LocalPos> cells = collectStandCells(List.of(room), floorLocalY, merged, widthCells, heightCells, occupied);
        if (cells.isEmpty()) {
            return null;
        }
        cells.sort(Comparator
                .comparingInt((LocalPos p) -> horizontalDistSq(p, target))
                .thenComparingInt(LocalPos::forward)
                .thenComparingInt(LocalPos::right));
        return cells.getFirst();
    }

    private static LocalPos pickOnFloorNear(
            FloorView floor,
            LocalPos target,
            Map<LocalPos, BlockIntent> merged,
            int widthCells,
            int heightCells,
            Set<LocalPos> occupied) {
        List<LocalPos> cells = collectStandCells(floor.rooms(), floor.floorLocalY(), merged,
                widthCells, heightCells, occupied);
        if (cells.isEmpty()) {
            return null;
        }
        cells.sort(Comparator
                .comparingInt((LocalPos p) -> horizontalDistSq(p, target))
                .thenComparingInt(LocalPos::forward)
                .thenComparingInt(LocalPos::right));
        return cells.getFirst();
    }

    private static LocalPos pickAnyIndoor(
            List<FloorView> floors,
            Map<LocalPos, BlockIntent> merged,
            int widthCells,
            int heightCells,
            Set<LocalPos> occupied,
            StableRandom rng) {
        for (FloorView floor : floors) {
            List<LocalPos> cells = collectStandCells(floor.rooms(), floor.floorLocalY(), merged,
                    widthCells, heightCells, occupied);
            if (!cells.isEmpty()) {
                return cells.get(rng.nextInt(cells.size()));
            }
        }
        return null;
    }

    private static List<LocalPos> collectStandCells(
            List<RoomPlan> rooms,
            int floorLocalY,
            Map<LocalPos, BlockIntent> merged,
            int widthCells,
            int heightCells,
            Set<LocalPos> occupied) {
        int standY = floorLocalY + 1;
        List<LocalPos> valid = new ArrayList<>();
        Set<LocalPos> seen = new HashSet<>();
        for (RoomPlan room : rooms) {
            for (CellSet.Cell cell : sortedCells(room.cells())) {
                LocalPos pos = new LocalPos(cell.x(), standY, cell.z() + HouseBlockPlanner.FORWARD_OFFSET);
                if (!seen.add(pos) || occupied.contains(pos)) {
                    continue;
                }
                if (isSafeStand(merged, pos, widthCells, heightCells)) {
                    valid.add(pos);
                }
            }
        }
        return valid;
    }

    static boolean isSafeStand(
            Map<LocalPos, BlockIntent> merged, LocalPos stand, int widthCells, int heightCells) {
        int half = widthCells / 2;
        for (int dx = -half; dx <= half; dx++) {
            for (int dz = -half; dz <= half; dz++) {
                BlockIntent support = merged.get(offset(stand, dx, -1, dz));
                if (support == null || !isWalkableSupport(support)) {
                    return false;
                }
            }
        }
        for (int dy = 0; dy < heightCells; dy++) {
            for (int dx = -half; dx <= half; dx++) {
                for (int dz = -half; dz <= half; dz++) {
                    BlockIntent block = merged.get(offset(stand, dx, dy, dz));
                    if (block != null && !block.state().equals(BlockSpec.AIR)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private static LocalPos offset(LocalPos base, int dr, int dy, int df) {
        return new LocalPos(base.right() + dr, base.y() + dy, base.forward() + df);
    }

    static boolean isWalkableSupport(BlockIntent intent) {
        String owner = intent.owner();
        if (owner.equals("roof") || owner.startsWith("roof.") || owner.startsWith("component.roof_foliage")) {
            return false;
        }
        BlockSpec state = intent.state();
        if (state.equals(BlockSpec.AIR)) {
            return false;
        }
        String id = state.id().toLowerCase(Locale.ROOT);
        int colon = id.indexOf(':');
        String path = colon >= 0 ? id.substring(colon + 1) : id;
        if (path.endsWith("_slab")) {
            String type = state.property("type").orElse("bottom");
            return "top".equals(type) || "double".equals(type);
        }
        if (path.equals("air") || path.equals("cave_air") || path.equals("void_air")
                || path.equals("water") || path.equals("lava") || path.equals("fire")
                || path.equals("soul_fire") || path.equals("campfire") || path.equals("soul_campfire")
                || path.equals("magma_block") || path.equals("farmland") || path.equals("scaffolding")
                || path.equals("torch") || path.equals("lantern") || path.equals("candle")
                || path.equals("cactus") || path.equals("sweet_berry_bush")
                || path.equals("wither_rose") || path.equals("powder_snow")
                || path.equals("ladder") || path.equals("chain") || path.equals("iron_bars")
                || path.equals("tripwire") || path.equals("lever") || path.equals("vine")
                || path.equals("composter") || path.equals("cauldron") || path.equals("water_cauldron")
                || path.equals("lava_cauldron") || path.equals("powder_snow_cauldron")
                || path.equals("brewing_stand") || path.equals("lectern") || path.equals("bell")
                || path.equals("anvil") || path.equals("chipped_anvil") || path.equals("damaged_anvil")
                || path.equals("grindstone") || path.equals("stonecutter")
                || path.equals("chest") || path.equals("trapped_chest") || path.equals("flower_pot")
                || path.startsWith("potted_")
                || path.equals("lily_pad") || path.equals("snow") || path.equals("rail")) {
            return false;
        }
        if (path.endsWith("_bed") || path.endsWith("_stairs") || path.endsWith("_fence")
                || path.endsWith("_fence_gate") || path.endsWith("_wall") || path.endsWith("_door")
                || path.endsWith("_trapdoor") || path.endsWith("_pane") || path.endsWith("_carpet")
                || path.endsWith("_button") || path.endsWith("_pressure_plate")
                || path.endsWith("_sign") || path.endsWith("_banner")
                || path.endsWith("_torch") || path.endsWith("_lantern") || path.endsWith("_candle")
                || path.endsWith("_leaves") || path.endsWith("_rail")
                || path.endsWith("_chair") || path.endsWith("_bench") || path.endsWith("_stool")
                || path.endsWith("_table") || path.endsWith("_sofa") || path.endsWith("_shelf")
                || path.endsWith("_flower") || path.contains("allium") || path.contains("daisy")
                || path.contains("poppy") || path.contains("dandelion") || path.contains("tulip")
                || path.contains("grass") && !path.equals("grass_block")) {
            return false;
        }
        return true;
    }

    private static Map<LocalPos, BlockIntent> mergeBlocks(List<BlockIntent> intents) {
        Map<LocalPos, BlockIntent> map = new LinkedHashMap<>();
        for (BlockIntent candidate : intents) {
            BlockIntent existing = map.get(candidate.pos());
            if (existing == null || BlockIntentMerger.replaces(
                    existing.state(), existing.owner(), existing.priority(),
                    existing.onlyIfReplaceable(),
                    candidate.state(), candidate.owner(), candidate.priority(),
                    candidate.onlyIfReplaceable(),
                    "entity_plan " + candidate.pos())) {
                map.put(candidate.pos(), candidate);
            }
        }
        return map;
    }

    private static List<CellSet.Cell> sortedCells(CellSet cells) {
        List<CellSet.Cell> list = new ArrayList<>();
        for (CellSet.Cell cell : cells) {
            list.add(cell);
        }
        list.sort(Comparator.comparingInt(CellSet.Cell::z).thenComparingInt(CellSet.Cell::x));
        return list;
    }

    private static LocalPos pickSpread(List<LocalPos> candidates, LocalPos anchor, StableRandom rng) {
        List<LocalPos> sorted = new ArrayList<>(candidates);
        sorted.sort(Comparator
                .comparingInt((LocalPos p) -> horizontalDistSq(p, anchor))
                .thenComparingInt(LocalPos::forward)
                .thenComparingInt(LocalPos::right));
        int upper = Math.min(sorted.size(), 6);
        return sorted.get(rng.nextInt(upper));
    }

    private static void reserveWide(Set<LocalPos> occupied, LocalPos center) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                occupied.add(offset(center, dx, 0, dz));
            }
        }
    }

    private static int horizontalDistSq(LocalPos a, LocalPos b) {
        int dx = a.right() - b.right();
        int dz = a.forward() - b.forward();
        return dx * dx + dz * dz;
    }

    private static int chebyshev(LocalPos a, LocalPos b) {
        return Math.max(Math.abs(a.right() - b.right()), Math.abs(a.forward() - b.forward()));
    }

    private static Direction facingToward(LocalPos from, LocalPos to, StableRandom rng) {
        int dx = to.right() - from.right();
        int dz = to.forward() - from.forward();
        if (dx == 0 && dz == 0) {
            return randomFacing(rng);
        }
        if (Math.abs(dx) >= Math.abs(dz)) {
            return dx > 0 ? Direction.EAST : Direction.WEST;
        }
        // In Orientation's local frame, +forward maps to SOUTH and -forward to NORTH.
        return dz > 0 ? Direction.SOUTH : Direction.NORTH;
    }

    private static Direction randomFacing(StableRandom rng) {
        return HORIZONTAL[rng.nextInt(HORIZONTAL.length)];
    }

    private static String pickCatVariant(StableRandom rng) {
        return CAT_VARIANTS.get(rng.nextInt(CAT_VARIANTS.size()));
    }
}
