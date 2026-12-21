package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.CellSet;
import com.buildgen.style.PlainsStyleProfile;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/**
 * Upper rooms may extend outside the ground-storey rooms, but they share one
 * slab row ({@code upperY}) with the 1F ceiling. Ground ceiling beams, trim,
 * slabs and ceiling-skin corner logs must survive on every column where 1F has
 * a ceiling; only columns without a ground ceiling expose the 2F floor pattern.
 */
class UpperOverhangCeilingTest {
    private static final long REPORTED_SEED = 1896005419575819629L;
    private static final long[] OVERHANG_SEEDS = {
            REPORTED_SEED, 3L, 4L, 6L, 11L, 12L, 29L, 104L, 109L
    };
    private static final Set<String> UPPER_STRUCTURE_OWNERS =
            Set.of("floor.upper", "wall", "corner.post.upper");

    private static GenerationContext context(long seed) {
        return new GenerationContext("residential", "plains", seed, new GridPos(0, 64, 0),
                Direction.NORTH, new PlainsStyleProfile());
    }

    private static long key(int x, int z) {
        return CellSet.columnKey(x, z);
    }

    private static long localKey(BlockIntent intent) {
        return key(intent.pos().right(),
                intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET);
    }

    private static long compiledKey(WorldIntent intent) {
        return key(intent.pos().x(),
                -intent.pos().z() - HouseBlockPlanner.FORWARD_OFFSET);
    }

    private static boolean isGroundCeiling(BlockIntent intent) {
        return intent.owner().startsWith("ceiling.");
    }

    private static boolean isAllowedCeilingOverride(String owner, String winner) {
        if (owner.equals(winner)) {
            return true;
        }
        return winner.startsWith("roof.")
                || winner.startsWith("door.")
                || winner.startsWith("component.ceiling_light")
                || winner.startsWith("component.stair_rooms")
                || winner.startsWith("component.chimney")
                || winner.startsWith("component.support_posts")
                || winner.startsWith("component.shack.")
                || winner.startsWith("component.windows");
    }

    @Test
    void overhangKeepsGroundCeilingLogsAndStillBuildsUpperFloorBeyondThem() {
        long totalCompiledFloorUpper = 0;
        int checkedSeeds = 0;
        for (long seed : OVERHANG_SEEDS) {
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(context(seed));
            UpperFloorPlan upper = assembly.upper().orElseThrow(
                    () -> new AssertionError("seed " + seed + " should stay two-storey"));
            StairFlight flight = assembly.flight().orElseThrow();
            int floorY = assembly.ground().floor().floorY();
            int upperY = upper.floorY();
            CellSet groundClear = assembly.ground().floor().floorCells();
            CellSet overlap = HouseBlockPlanner.upperFloorColumns(upper).difference(groundClear);
            assertFalse(overlap.isEmpty(), "seed " + seed + " has an upper overhang beyond 1F rooms");
            List<BlockIntent> local = assembly.plan().localIntents();
            List<WorldIntent> compiled = BlockIntentCompiler.compile(assembly.plan(), context(seed));

            Map<Long, WorldIntent> compiledRow = new LinkedHashMap<>();
            for (WorldIntent intent : compiled) {
                if (intent.pos().y() == upperY) {
                    compiledRow.put(compiledKey(intent), intent);
                }
            }

            Map<Long, BlockIntent> groundCeiling = new LinkedHashMap<>();
            for (BlockIntent intent : local) {
                if (intent.pos().y() + floorY == upperY && isGroundCeiling(intent)) {
                    groundCeiling.put(localKey(intent), intent);
                }
            }
            int localOverlapBeams = 0;
            int localOverlapPosts = 0;
            for (Map.Entry<Long, BlockIntent> entry : groundCeiling.entrySet()) {
                BlockIntent ground = entry.getValue();
                if (!overlap.contains((int) (long) (entry.getKey() >> 32),
                        (int) (long) entry.getKey())) {
                    continue;
                }
                if (ground.owner().equals("ceiling.beam")) {
                    localOverlapBeams++;
                } else if (ground.owner().equals("ceiling.post")) {
                    localOverlapPosts++;
                }
            }
            // The reported seed had 41 beam and 29 ceiling-post intents deleted by the
            // overhang clear; all overhang seeds here have a broad ring of them.
            assertTrue(localOverlapBeams >= 30, "seed " + seed
                    + " still authors ground ceiling beams on upper-overlap columns: " + localOverlapBeams);
            assertTrue(localOverlapPosts >= 20, "seed " + seed
                    + " still authors ground ceiling-skin corner logs on overlap: " + localOverlapPosts);

            // Every ground ceiling intent (interior trim/fill/beam and the outer ring
            // beam/post) must compile to itself or a legitimate higher-priority skin
            // (roof, door, stair component, light, support/chimney/shack), never to
            // the upper floor/wall/corner structure.
            Map<String, Integer> allowedLoss = new TreeMap<>();
            Map<String, Integer> allowedOverlapLoss = new TreeMap<>();
            int preservedOnOverlap = 0;
            for (Map.Entry<Long, BlockIntent> entry : groundCeiling.entrySet()) {
                BlockIntent ground = entry.getValue();
                int gx = (int) (long) (entry.getKey() >> 32);
                int gz = (int) (long) entry.getKey();
                boolean inOverlap = overlap.contains(gx, gz);
                WorldIntent winner = compiledRow.get(entry.getKey());
                assertNotNull(winner, "seed " + seed + " ground ceiling at "
                        + (int) (long) (entry.getKey() >> 32) + "," + (int) (long) entry.getKey()
                        + " has an upper-row block");
                assertFalse(UPPER_STRUCTURE_OWNERS.contains(winner.owner()),
                        "seed " + seed + " ground " + ground.owner() + " at "
                                + (int) (long) (entry.getKey() >> 32) + "," + (int) (long) entry.getKey()
                                + " was replaced by upper structure " + winner.owner());
                boolean same = winner.owner().equals(ground.owner())
                        && winner.state().id().equals(ground.state().id());
                if (!same) {
                    assertTrue(isAllowedCeilingOverride(ground.owner(), winner.owner()),
                            "seed " + seed + " " + ground.owner() + " lost to unexpected "
                                    + winner.owner());
                    allowedLoss.merge(ground.owner() + "->" + winner.owner(), 1, Integer::sum);
                    if (inOverlap) {
                        allowedOverlapLoss.merge(ground.owner() + "->" + winner.owner(), 1, Integer::sum);
                    }
                }
                if (inOverlap && same) {
                    preservedOnOverlap++;
                }
            }
            int compiledOverlapBeams = 0;
            int compiledOverlapPosts = 0;
            int compiledOverlapCeiling = 0;
            for (Map.Entry<Long, WorldIntent> entry : compiledRow.entrySet()) {
                if (!overlap.contains((int) (long) (entry.getKey() >> 32), (int) (long) entry.getKey())) {
                    continue;
                }
                WorldIntent intent = entry.getValue();
                if (intent.owner().equals("ceiling.beam")) {
                    compiledOverlapBeams++;
                } else if (intent.owner().equals("ceiling.post")) {
                    compiledOverlapPosts++;
                }
                if (intent.owner().startsWith("ceiling.")) {
                    compiledOverlapCeiling++;
                }
            }
            int allowedBeamLoss = allowedOverlapLoss.entrySet().stream()
                    .filter(e -> e.getKey().startsWith("ceiling.beam->"))
                    .mapToInt(Map.Entry::getValue).sum();
            int allowedPostLoss = allowedOverlapLoss.entrySet().stream()
                    .filter(e -> e.getKey().startsWith("ceiling.post->"))
                    .mapToInt(Map.Entry::getValue).sum();
            assertEquals(localOverlapBeams - allowedBeamLoss, compiledOverlapBeams,
                    "seed " + seed + " compiled overlap beams = authored beams minus allowed higher "
                            + "overrides " + allowedOverlapLoss);
            assertEquals(localOverlapPosts - allowedPostLoss, compiledOverlapPosts,
                    "seed " + seed + " compiled overlap ceiling-skin posts = authored minus allowed "
                            + "higher overrides " + allowedOverlapLoss);
            assertTrue(compiledOverlapBeams >= 30, "seed " + seed
                    + " compiled 1F ceiling beams survive under the overhang: " + compiledOverlapBeams);
            assertTrue(compiledOverlapPosts >= 20, "seed " + seed
                    + " compiled 1F ceiling-skin corner logs survive: " + compiledOverlapPosts);
            assertTrue(compiledOverlapCeiling >= preservedOnOverlap,
                    "seed " + seed + " all preserved overlap ceiling intents are visible");

            // 1F interiors: every ground-room clear cell keeps a compiled ceiling skin
            // (or a legitimate ceiling fixture / stair / upper door at its boundary).
            for (RoomPlan room : assembly.ground().floor().rooms()) {
                for (CellSet.Cell cell : room.cells()) {
                    WorldIntent winner = compiledRow.get(key(cell.x(), cell.z()));
                    assertNotNull(winner, "seed " + seed + " 1F room " + room.id()
                            + " loses its ceiling at " + cell.x() + "," + cell.z());
                    String owner = winner.owner();
                    assertTrue(owner.startsWith("ceiling.")
                                    || owner.startsWith("roof.")
                                    || owner.startsWith("component.ceiling_light")
                                    || owner.startsWith("component.stair_rooms")
                                    || owner.startsWith("component.chimney")
                                    || owner.startsWith("component.support_posts")
                                    || owner.startsWith("door."),
                            "seed " + seed + " 1F room " + room.id() + " at "
                                    + cell.x() + "," + cell.z() + " has " + owner
                                    + " on its ceiling row");
                }
            }

            // 2F: the upper rooms still own the shared row beyond the ground ceiling:
            // every clear cell is solid, and cells not covered by a 1F ceiling use the
            // upper floor/wall/post pattern (no hole is opened by preserving the skin).
            CellSet stairOpen = flight.openingCells().union(flight.centerColumn());
            int upperOwnedBeyondCeiling = 0;
            int upperFloorBeyondCeiling = 0;
            for (RoomPlan room : upper.rooms().rooms()) {
                for (CellSet.Cell cell : room.cells()) {
                    if (stairOpen.contains(cell.x(), cell.z())) {
                        continue;
                    }
                    long k = key(cell.x(), cell.z());
                    WorldIntent winner = compiledRow.get(k);
                    assertNotNull(winner, "seed " + seed + " upper room " + room.id()
                            + " has no compiled floor at " + cell.x() + "," + cell.z());
                    assertFalse(winner.state().id().equals("minecraft:air"),
                            "seed " + seed + " upper room " + room.id() + " floor is air at "
                                    + cell.x() + "," + cell.z());
                    if (groundCeiling.containsKey(k)) {
                        continue;
                    }
                    if (UPPER_STRUCTURE_OWNERS.contains(winner.owner())) {
                        upperOwnedBeyondCeiling++;
                        if (winner.owner().equals("floor.upper")) {
                            upperFloorBeyondCeiling++;
                        }
                    }
                }
            }
            assertTrue(upperOwnedBeyondCeiling > 0, "seed " + seed
                    + " upper rooms still own the shared row outside the ground ceiling");
            totalCompiledFloorUpper += upperFloorBeyondCeiling;
            if (seed == REPORTED_SEED) {
                assertTrue(upperFloorBeyondCeiling >= 10, "reported seed keeps its exposed 2F "
                        + "floor slabs beyond the 1F ceiling: " + upperFloorBeyondCeiling);
                assertTrue(compiledOverlapBeams >= 35, "reported seed restores the dark spruce "
                        + "ceiling beams under the overhang: " + compiledOverlapBeams);
                assertTrue(compiledOverlapPosts >= 25, "reported seed restores the ceiling-skin "
                        + "corner logs under the overhang: " + compiledOverlapPosts);
            }
            checkedSeeds++;
        }
        assertEquals(OVERHANG_SEEDS.length, checkedSeeds);
        assertTrue(totalCompiledFloorUpper > 0,
                "exposed overhang portions of the 2F rooms keep their planks across seeds");
    }
}
