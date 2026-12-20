package com.buildgen.plan;

import com.buildgen.config.ColorPolicy;
import com.buildgen.config.ColorTable;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Per-house color budget and per-group (one component placement or one
 * furniture set) color choices for legacy/custom token-level {@code block}
 * selectors. Built-in material slots are resolved by {@code MaterialResolver}
 * with their own color/wood/stone whitelists and counts.
 *
 * <ul>
 *   <li>The style's {@code colors} list (empty = all) and {@code maxColors}
 *       (default 3) apply only to the 16 vanilla wool colors. Any other color
 *       (wood tones, extra mod colors) is free of the budget and the allowed
 *       list.</li>
 *   <li>Inside one group every color family uses one color: all sofa cells, all
 *       curtains of one window, all cells of a bed or a table row share the
 *       chosen color. A mixed set (for example a dyed sofa plus a wooden coffee
 *       table) chooses one color for each family it contains.</li>
 *   <li>Wood tones are not randomized here: the family takes the first allowed
 *       wood option in candidate order from the whitelist passed by the style
 *       (a loaded style with omitted wood supplies all eleven; the programmatic
 *       constructor compatibility default remains oak). Extra mod colors are
 *       always usable and selected by seed without consuming the budget.</li>
 *   <li>House budget: one vanilla slot is reserved per other family that can
 *       carry vanilla colors and has not appeared yet; while the budget allows,
 *       a new group may introduce a fresh vanilla color, otherwise it reuses an
 *       already-used compatible color (or takes an extra mod color). Colors
 *       chosen for a group that later fails to place are rolled back via
 *       {@link #snapshot()} / {@link #restore(Snapshot)}.</li>
 * </ul>
 */
public final class ColorPlan implements ColorPolicy {
    /** Snapshot of the mutable state so a failed placement can roll back. */
    public record Snapshot(Set<String> used, Map<String, String> group, int groupSeq) {
    }

    private final ColorTable table;
    private final List<String> available;
    private final int maxColors;
    private final long seed;
    private final List<String> woods;
    private final Set<String> used = new LinkedHashSet<>();
    private final Map<String, String> group = new LinkedHashMap<>();
    private int groupSeq;

    public ColorPlan(ColorTable table, List<String> available, int maxColors, long seed) {
        this(table, available, maxColors, seed, com.buildgen.config.WoodTypes.DEFAULT_WOODS);
    }

    public ColorPlan(
            ColorTable table, List<String> available, int maxColors, long seed,
            List<String> woods) {
        this.table = Objects.requireNonNull(table, "table");
        this.available = List.copyOf(available == null ? List.of() : available);
        this.maxColors = maxColors;
        this.seed = seed;
        if (maxColors < 1) {
            throw new IllegalArgumentException("maxColors must be >= 1: " + maxColors);
        }
        for (String color : this.available) {
            if (!ColorTable.isVanilla(color)) {
                throw new IllegalArgumentException(
                        "style colors may only list the 16 vanilla wool colors: " + color);
            }
        }
        List<String> woodList = new ArrayList<>();
        if (woods != null) {
            for (String wood : woods) {
                if (wood == null) {
                    continue;
                }
                String key = wood.trim().toLowerCase(java.util.Locale.ROOT);
                if (!com.buildgen.config.WoodTypes.isVanillaWood(key)) {
                    throw new IllegalArgumentException(
                            "style wood may only list vanilla wood types: " + wood);
                }
                if (!woodList.contains(key)) {
                    woodList.add(key);
                }
            }
        }
        this.woods = woodList.isEmpty()
                ? com.buildgen.config.WoodTypes.DEFAULT_WOODS : List.copyOf(woodList);
    }

    /** Allowed vanilla wood types; the first is the fallback wood. */
    public List<String> allowedWoods() {
        return woods;
    }

    @Override
    public String preferredWood() {
        return woods.get(0);
    }

    @Override
    public boolean allowsWood(String wood) {
        return wood != null && woods.contains(wood);
    }

    public ColorTable table() {
        return table;
    }

    public int maxColors() {
        return maxColors;
    }

    /** Allowed vanilla wool colors; empty means all 16 are allowed. */
    public List<String> availableColors() {
        return available;
    }

    /** Colors used by the house so far (diagnostics and tests). */
    public Set<String> usedColors() {
        return Collections.unmodifiableSet(used);
    }

    public Map<String, String> groupColors() {
        return Collections.unmodifiableMap(group);
    }

    public Snapshot snapshot() {
        return new Snapshot(new LinkedHashSet<>(used), new LinkedHashMap<>(group), groupSeq);
    }

    public void restore(Snapshot snapshot) {
        used.clear();
        used.addAll(snapshot.used());
        group.clear();
        group.putAll(snapshot.group());
        groupSeq = snapshot.groupSeq();
    }

    /** Starts a new component/furniture group: family colors are chosen afresh. */
    public void beginGroup() {
        group.clear();
        groupSeq++;
    }

    @Override
    public ColorTable.Color colorOf(String blockId) {
        return table.of(blockId);
    }

    @Override
    public String useFamily(String family, List<String> optionColors, long tokenSeed) {
        String current = group.get(family);
        if (current != null) {
            return current;
        }
        List<String> options = new ArrayList<>();
        for (String color : optionColors) {
            if (color == null) {
                continue;
            }
            String key = color.trim().toLowerCase(java.util.Locale.ROOT);
            if (!options.contains(key)) {
                options.add(key);
            }
        }
        if (options.isEmpty()) {
            return null;
        }
        if (ColorTable.WOOD.equals(family)) {
            // Wood tones are not randomized and never count toward maxColors;
            // they obey the separate style wood whitelist (default oak): the
            // group takes the first allowed wood option in candidate order.
            for (String wood : options) {
                if (woods.contains(wood)) {
                    group.put(family, wood);
                    return wood;
                }
            }
            return null;
        }
        // Only the 16 vanilla wool colors are counted toward maxColors and
        // restricted by the style's colors list. Any extra mod color is always
        // available as an extra option and does not consume the budget.
        List<String> counted = new ArrayList<>();
        List<String> extra = new ArrayList<>();
        for (String key : options) {
            if (ColorTable.isVanilla(key)) {
                if (available.isEmpty() || available.contains(key)) {
                    counted.add(key);
                }
            } else {
                extra.add(key);
            }
        }
        List<String> reuse = new ArrayList<>();
        List<String> fresh = new ArrayList<>();
        for (String color : counted) {
            if (used.contains(color)) {
                reuse.add(color);
            } else {
                fresh.add(color);
            }
        }
        // Reserve one counted-color slot for every other family that can carry
        // vanilla colors and has not appeared yet (the wood family never counts).
        int unseenOther = 0;
        for (String otherFamily : table.families().keySet()) {
            if (otherFamily.equals(family) || ColorTable.WOOD.equals(otherFamily)) {
                continue;
            }
            boolean canCount = false;
            for (String color : table.colorsOf(otherFamily)) {
                if (ColorTable.isVanilla(color)) {
                    canCount = true;
                    break;
                }
            }
            if (!canCount) {
                continue;
            }
            boolean seen = false;
            for (String color : used) {
                if (otherFamily.equals(table.familyOf(color))) {
                    seen = true;
                    break;
                }
            }
            if (!seen) {
                unseenOther++;
            }
        }
        boolean canAddFresh = !fresh.isEmpty() && used.size() < maxColors
                && (used.size() + unseenOther < maxColors || reuse.isEmpty());
        List<String> pool = new ArrayList<>();
        if (canAddFresh) {
            pool.addAll(fresh);
        } else if (!reuse.isEmpty()) {
            pool.addAll(reuse);
        }
        pool.addAll(extra);
        if (pool.isEmpty()) {
            return null;
        }
        pool.sort(String::compareTo);
        long roll = SeedResolver.derive(tokenSeed,
                "color." + family + "." + groupSeq + "." + pool.size());
        String chosen = pool.get((int) Math.floorMod(roll, pool.size()));
        if (fresh.contains(chosen)) {
            used.add(chosen);
        }
        group.put(family, chosen);
        return chosen;
    }
}
