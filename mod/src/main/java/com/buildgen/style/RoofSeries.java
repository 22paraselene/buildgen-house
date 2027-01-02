package com.buildgen.style;

import com.buildgen.plan.BlockSpec;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Classifies explicit roof candidates by MOD naming fields; never infers from the block tag. */
public final class RoofSeries {
    private static final Pattern MCWROOFS = Pattern.compile(
            "^mcwroofs:([a-z0-9_]+?)_(upper_steep_roof|upper_lower_roof|steep_roof|attic_roof|lower_roof|top_roof|roof)$");
    private static final Set<String> FINISHES = Set.of("planks", "stripped", "cracked");
    private RoofSeries() {}

    public static Optional<String> of(String id) {
        Matcher m = MCWROOFS.matcher(id);
        if (!m.matches()) return Optional.empty();
        List<String> words = List.of(m.group(1).split("_"));
        List<String> material = new ArrayList<>(); List<String> finish = new ArrayList<>();
        for (String word : words) {
            if (FINISHES.contains(word)) { if (!finish.contains(word)) finish.add(word); }
            else material.add(word);
        }
        if (material.isEmpty()) return Optional.empty();
        Collections.sort(finish);
        return Optional.of("mcwroofs/" + String.join("_", material) + "/"
                + (finish.isEmpty() ? "log" : String.join("+", finish)));
    }

    static String choose(MaterialRules rules, MaterialTags tags, long seed, String chosenWood,
            List<String> chosenColors, List<MaterialSlot> colorSlots) {
        Set<String> common = null;
        List<MaterialSlot> slots = new ArrayList<>(MaterialSlot.standardSlots());
        for (MaterialSlot slot : slots) {
            if (!slot.isSemanticRoofTile() || !rules.has(slot)) continue;
            SlotRule rule = rules.require(slot);
            if (rule.isPinned()) return null;
            Set<String> available = new LinkedHashSet<>();
            String slotColor = MaterialResolver.colorForSlot(slot, colorSlots, chosenColors);
            // Inspect only the highest-priority non-empty tier so lower tiers never override higher ones.
            for (List<BlockSpec> pool : MaterialResolver.tierPools(slot, rule, rules, tags, seed,
                    chosenWood, slotColor)) {
                if (pool.isEmpty()) continue;
                for (BlockSpec candidate : pool) of(candidate.id()).ifPresent(available::add);
                break;
            }
            if (available.isEmpty()) return null;
            if (common == null) common = available; else common.retainAll(available);
            if (common.isEmpty()) return null;
        }
        if (common == null || common.isEmpty()) return null;
        List<String> ordered = new ArrayList<>(common); Collections.sort(ordered);
        return ordered.get(Math.floorMod(SeedResolver.derive(seed, "materials.roof.series"),
                ordered.size()));
    }
}