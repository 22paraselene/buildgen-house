package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Priority-resolved block view shared by component placement and rendering. */
final class ComponentWorld {
    private final Map<LocalPos, BlockIntent> byPosition = new HashMap<>();
    private final Map<GridPos, String> owners = new HashMap<>();
    private final Map<Long, Set<Long>> windowColumnCache = new HashMap<>();
    private final int floorY;
    private final Set<Long> interiorClearance = new HashSet<>();

    void reserveInterior(Set<Long> positions) {
        interiorClearance.addAll(positions);
    }

    boolean reserved(int x, int y, int z) {
        return interiorClearance.contains(RoomTemplatePlanner.key3(x, y, z));
    }

    private ComponentWorld(int floorY) {
        this.floorY = floorY;
    }

    static ComponentWorld of(Iterable<BlockIntent> intents, int floorY) {
        ComponentWorld world = new ComponentWorld(floorY);
        for (BlockIntent intent : intents) {
            world.put(intent);
        }
        return world;
    }

    BlockIntent get(LocalPos pos) {
        return byPosition.get(pos);
    }

    Collection<BlockIntent> values() {
        return byPosition.values();
    }

    Map<GridPos, String> owners() {
        return owners;
    }

    void put(BlockIntent candidate) {
        BlockIntent existing = byPosition.get(candidate.pos());
        if (existing == null || BlockIntentMerger.replaces(
                existing.state(), existing.owner(), existing.priority(),
                existing.onlyIfReplaceable(),
                candidate.state(), candidate.owner(), candidate.priority(),
                candidate.onlyIfReplaceable(),
                "组件位置 " + candidate.pos())) {
            byPosition.put(candidate.pos(), candidate);
            owners.put(new GridPos(candidate.pos().right(), candidate.pos().y() + floorY,
                    candidate.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET), candidate.owner());
            windowColumnCache.clear();
        }
    }

    /**
     * Plan columns carrying a selected window/curtain/glass intent on one storey.
     * Used by windowPolicy=avoid furniture: the window set is fixed before
     * cabinets and room furniture run, so the cached set is read-only for them.
     */
    Set<Long> windowColumns(int storeyFloor, int ceilingY) {
        long cacheKey = ((long) storeyFloor << 32) ^ (ceilingY & 0xffffffffL);
        return windowColumnCache.computeIfAbsent(cacheKey, ignored -> {
            Set<Long> columns = new HashSet<>();
            for (Map.Entry<GridPos, String> entry : owners.entrySet()) {
                GridPos pos = entry.getKey();
                if (entry.getValue().startsWith("component.windows")
                        && pos.y() > storeyFloor && pos.y() <= ceilingY) {
                    columns.add(CellSet.columnKey(pos.x(), pos.z()));
                }
            }
            return columns;
        });
    }

    /** Door planning sees raw structural intents; windows see the merged world.
     * Ground-only annex intents are excluded from upper-storey clearance. */
    static Set<Long> componentRing(Iterable<BlockIntent> intents, boolean upper) {
        return componentRing(intents, upper, List.of());
    }

    static Set<Long> componentRing(Iterable<BlockIntent> intents, boolean upper,
            Collection<AnnexPlan> annexes) {
        List<String> groundOnlyOwners = groundOnlyComponentOwners(annexes);
        Set<Long> ring = new HashSet<>();
        for (BlockIntent intent : intents) {
            if (!intent.owner().startsWith("component.")
                    || upper && groundOnlyOwners.stream().anyMatch(intent.owner()::startsWith)) {
                continue;
            }
            addClearance(ring, intent.pos().right(), intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET);
        }
        return ring;
    }

    static List<String> groundOnlyComponentOwners(Collection<AnnexPlan> annexes) {
        List<String> owners = new ArrayList<>();
        if (annexes.isEmpty()) {
            owners.add(ShackComponent.OWNER);
        }
        for (AnnexPlan annex : annexes) {
            owners.add("component." + annex.room().roomStructure().profile());
            owners.add(ShackComponent.FURNITURE_OWNER);
        }
        return owners;
    }

    static void addClearance(Set<Long> columns, int x, int z) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                columns.add(CellSet.columnKey(x + dx, z + dz));
            }
        }
    }

    /** Door columns on one actual storey; other floors do not constrain it. */
    CellSet doorColumns(int storeyFloorY, int ceilingY) {
        CellSet.Builder doors = CellSet.builder();
        for (BlockIntent intent : byPosition.values()) {
            int planY = intent.pos().y() + floorY;
            if (!intent.owner().startsWith("door.")
                    || intent.state().property("hinge").isEmpty()
                    || planY < storeyFloorY || planY >= ceilingY) {
                continue;
            }
            int x = intent.pos().right();
            int z = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
            doors.add(new RectInt(x, x + 1, z, z + 1));
        }
        return doors.build();
    }
}
