package com.buildgen.plan;

import com.buildgen.geom.CellSet;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Independent final-intent audit for roof coverage.
 *
 * <p>Every clear ground column must have exactly one primary source at the
 * correct vertical layer. Walls, windows, posts and decorative roof edges are
 * never accepted in place of a floor slab, deck top or weather roof.</p>
 */
final class FinalRoofCoverageAssert {
    private FinalRoofCoverageAssert() {
    }

    static void assertCoverage(
            HousePlan plan,
            List<WorldIntent> compiled,
            BuildingDomains domains,
            StoreyLevels levels,
            GenerationContext context) {
        assertBasics(plan, compiled, domains, levels);
        Map<Long, List<WorldIntent>> columns = new HashMap<>();
        for (WorldIntent intent : compiled) {
            columns.computeIfAbsent(key(intent.pos().x(), intent.pos().z()),
                    ignored -> new ArrayList<>()).add(intent);
        }
        for (List<WorldIntent> column : columns.values()) {
            column.sort(Comparator.comparingInt(intent -> intent.pos().y()));
        }

        for (CellSet.Cell cell : domains.clearCells()) {
            GridPos world = context.orientation().toWorld(context.origin(),
                    new LocalPos(cell.x(), 0, cell.z() + HouseBlockPlanner.FORWARD_OFFSET));
            List<WorldIntent> column = columns.getOrDefault(key(world.x(), world.z()), List.of());
            WorldIntent bottom = firstAbove(column, levels.floorY());
            if (bottom != null && bottom.owner().startsWith("wall")) {
                continue;
            }
            if (bottom != null && (bottom.owner().startsWith("stair")
                    || bottom.owner().startsWith("corner.post"))) {
                continue;
            }
            boolean intentional = domains.intentionalVoidCells().contains(cell.x(), cell.z());
            if (intentional) {
                if (bottom != null && bottom.pos().y() <= levels.roofBaseY()) {
                    fail("explicitly open cell " + cell.x() + "," + cell.z()
                            + " is covered at y=" + bottom.pos().y() + " by " + bottom.owner());
                }
                continue;
            }
            if (bottom == null) {
                fail("clear cell " + cell.x() + "," + cell.z() + " has no block above the floor");
            }
            boolean upper = domains.upperOccupiedCells().contains(cell.x(), cell.z());
            boolean deck = domains.deckCells().contains(cell.x(), cell.z());
            boolean singleStorey = domains.upperOccupiedCells().isEmpty();
            if (singleStorey) {
                if (bottom.owner().startsWith("door")) {
                    continue;
                }
                if (!bottom.owner().startsWith("roof") || bottom.pos().y() < levels.wallTopY()) {
                    fail("single-storey cell " + cell.x() + "," + cell.z()
                            + " has bottom " + bottom.owner() + " y=" + bottom.pos().y()
                            + ", expected top roof at or above y=" + levels.wallTopY());
                }
                continue;
            }
            if (upper) {
                if (bottom.pos().y() != levels.upperFloorY()) {
                    fail("2F-covered cell " + cell.x() + "," + cell.z()
                            + " has bottom y=" + bottom.pos().y() + " (" + bottom.owner()
                            + "), expected upper floor y=" + levels.upperFloorY());
                }
                if (!isUpperSource(bottom.owner())) {
                    fail("2F-covered cell " + cell.x() + "," + cell.z()
                            + " is covered by " + bottom.owner() + " at y=" + bottom.pos().y()
                            + ", not an upper floor slab or upper structure");
                }
                if (hasOwner(column, "roof.lower")) {
                    fail("2F-covered cell " + cell.x() + "," + cell.z()
                            + " also carries a lower weather roof");
                }
            } else if (deck) {
                if (bottom.owner().startsWith("roof.lower")) {
                    if (!hasOwner(column, "roof.terrace")) {
                        fail("deck cell " + cell.x() + "," + cell.z()
                                + " has no roof terrace above its lower roof");
                    }
                    continue;
                }
                if (bottom.pos().y() != levels.upperFloorY() || !bottom.owner().equals("roof.terrace")) {
                    fail("deck cell " + cell.x() + "," + cell.z()
                            + " has bottom " + bottom.owner() + " y=" + bottom.pos().y()
                            + ", expected roof.terrace at y=" + levels.upperFloorY());
                }
                if (hasOwner(column, "roof.lower")) {
                    fail("deck cell " + cell.x() + "," + cell.z()
                            + " also carries a lower weather roof");
                }
            } else if (domains.weatherRequiredCells().contains(cell.x(), cell.z())) {
                if (bottom.owner().startsWith("stair")) {
                    continue;
                }
                if (bottom.owner().startsWith("floor.upper")) {
                    continue;
                }
                if (!bottom.owner().startsWith("roof.lower")) {
                    fail("weather-required cell " + cell.x() + "," + cell.z()
                            + " has bottom " + bottom.owner() + " y=" + bottom.pos().y()
                            + ", expected roof.lower");
                }
            } else {
                fail("clear cell " + cell.x() + "," + cell.z()
                        + " has no owner in upper/deck/weather domains");
            }
        }
    }

    private static void assertBasics(
            HousePlan plan, List<WorldIntent> compiled, BuildingDomains domains, StoreyLevels levels) {
        if (plan == null || compiled == null || domains == null || levels == null) {
            fail("null audit input");
        }
        if (compiled.isEmpty()) {
            fail("compiled intent list is empty; cannot audit coverage");
        }
        for (WorldIntent intent : compiled) {
            if (intent == null || intent.pos() == null || intent.state() == null
                    || intent.owner().isBlank() || intent.priority() < 0) {
                fail("malformed compiled intent: " + intent);
            }
        }
    }

    private static WorldIntent firstAbove(List<WorldIntent> column, int floorY) {
        for (WorldIntent intent : column) {
            if (intent.pos().y() > floorY) {
                return intent;
            }
        }
        return null;
    }

    private static boolean hasOwner(List<WorldIntent> column, String owner) {
        for (WorldIntent intent : column) {
            if (intent.owner().equals(owner)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isUpperSource(String owner) {
        return owner.equals("floor.upper")
                || owner.equals("floor.upper.infill")
                || owner.equals("wall")
                || owner.equals("window")
                || owner.startsWith("corner.post");
    }

    private static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xffffffffL);
    }

    private static void fail(String message) {
        throw new AssertionError(message);
    }
}