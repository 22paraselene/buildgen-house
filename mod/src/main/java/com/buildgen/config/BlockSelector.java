package com.buildgen.config;

import com.buildgen.seed.SeedResolver;
import com.buildgen.style.BlockCatalog;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Weighted block candidates of one token, plus an optional vanilla fallback.
 *
 * <p>A candidate is one of:</p>
 * <ul>
 *   <li>{@code {"id": "mod:block"}} or {@code {"ids": [...]}} with an optional
 *       {@code weight}; {@code 0} inside an id list is a placeholder for the
 *       fallback block;</li>
 *   <li>{@code {"tag": "mod:tag"}} with an optional {@code weight};</li>
 *   <li>{@code {"fallback": true}} to put the fallback block itself into the
 *       weighted pool.</li>
 * </ul>
 *
 * <p>Candidates are filtered by the block catalog (registered or static
 * vanilla); a candidate with no available block is skipped. When nothing is
 * left the fallback is used directly; if there is no fallback (or it is not
 * available) {@link #resolve} returns {@code null} and the token is omitted.</p>
 */
public record BlockSelector(List<Candidate> candidates, String fallback) {
    /** Marker inside an id list that stands for the fallback block. */
    public static final String FALLBACK_PLACEHOLDER = "0";

    public enum Source { IDS, TAG, FALLBACK }

    public record Candidate(Source source, List<String> ids, String tag, int weight) {
        public Candidate {
            Objects.requireNonNull(source, "source");
            ids = List.copyOf(ids == null ? List.of() : ids);
            if (weight <= 0) {
                throw new ConfigException("block candidate weight must be positive: " + weight);
            }
            switch (source) {
                case IDS -> {
                    if (ids.isEmpty()) {
                        throw new ConfigException("block candidate ids must not be empty");
                    }
                    for (String id : ids) {
                        if (id == null || id.isBlank()) {
                            throw new ConfigException("block candidate id must not be blank");
                        }
                    }
                    if (tag != null) {
                        throw new ConfigException("block candidate ids cannot carry a tag");
                    }
                }
                case TAG -> {
                    if (tag == null || tag.isBlank()) {
                        throw new ConfigException("block candidate tag must not be blank");
                    }
                    if (!ids.isEmpty()) {
                        throw new ConfigException("block candidate tag cannot carry ids");
                    }
                }
                case FALLBACK -> {
                    if (!ids.isEmpty() || tag != null) {
                        throw new ConfigException("fallback candidate cannot carry ids or tag");
                    }
                }
                default -> throw new ConfigException("unknown block candidate source " + source);
            }
        }

        public static Candidate ids(List<String> ids, int weight) {
            return new Candidate(Source.IDS, ids, null, weight);
        }

        public static Candidate tag(String tag, int weight) {
            return new Candidate(Source.TAG, List.of(), tag, weight);
        }

        public static Candidate fallback(int weight) {
            return new Candidate(Source.FALLBACK, List.of(), null, weight);
        }
    }

    public BlockSelector {
        candidates = List.copyOf(Objects.requireNonNull(candidates, "candidates"));
        if (fallback != null && fallback.isBlank()) {
            throw new ConfigException("block fallback id must not be blank");
        }
        if (candidates.isEmpty() && fallback == null) {
            throw new ConfigException(
                    "block selector needs at least one candidate or a fallback");
        }
        for (Candidate candidate : candidates) {
            boolean usesFallback = candidate.source() == Source.FALLBACK
                    || (candidate.source() == Source.IDS
                            && candidate.ids().contains(FALLBACK_PLACEHOLDER));
            if (usesFallback && fallback == null) {
                throw new ConfigException(
                        "block candidate uses the fallback placeholder but no fallback is set");
            }
        }
    }

    /** A single vanilla fallback that is always the block (no weighted candidates). */
    public static BlockSelector fallbackOnly(String fallback) {
        return new BlockSelector(List.of(Candidate.fallback(1)), fallback);
    }

    public boolean usesFallbackBlock() {
        return fallback != null && candidates.stream().anyMatch(c -> c.source() == Source.FALLBACK
                || (c.source() == Source.IDS && c.ids().contains(FALLBACK_PLACEHOLDER)));
    }

    /** True when the catalog offers a usable candidate or the fallback. */
    public boolean hasUsableBlock(BlockCatalog catalog, boolean nonAir) {
        Objects.requireNonNull(catalog, "catalog");
        boolean hadAvailableOptions = false;
        for (Candidate candidate : candidates) {
            List<String> options = options(candidate, catalog);
            hadAvailableOptions |= !options.isEmpty();
            if (nonAir) {
                options = options.stream().filter(id -> !"minecraft:air".equals(id)).toList();
            }
            if (!options.isEmpty()) {
                return true;
            }
        }
        return !hadAvailableOptions && fallback != null && catalog.available(fallback)
                && (!nonAir || !"minecraft:air".equals(fallback));
    }

    /**
     * Picks one block id for the seed, or {@code null} when nothing is
     * available and no fallback exists. Selection is deterministic per seed:
     * weighted candidates first, then one available block inside the candidate.
     */
    public String resolve(BlockCatalog catalog, long seed) {
        return resolve(catalog, seed, null);
    }

    /**
     * Color-aware resolution: the available candidate options are classified by
     * the runtime {@link ColorPolicy}; for every color family present the policy
     * chooses one color for the current component/furniture group, and only
     * options of those colors remain. When no colored option can be used the
     * selector degrades to uncolored candidate options, then to the fallback
     * block (the fallback is a guarantee and is not color-managed).
     */
    public String resolve(BlockCatalog catalog, long seed, ColorPolicy colors) {
        Objects.requireNonNull(catalog, "catalog");
        List<ResolvedCandidate> available = available(catalog);
        if (available.isEmpty()) {
            return resolveFallback(catalog, seed, colors);
        }
        if (colors == null) {
            return pick(available, seed);
        }
        Map<String, Set<String>> familyColors = new LinkedHashMap<>();
        boolean anyColored = false;
        for (ResolvedCandidate candidate : available) {
            for (String id : candidate.options()) {
                ColorTable.Color color = colors.colorOf(id);
                if (color != null) {
                    anyColored = true;
                    familyColors.computeIfAbsent(color.family(),
                            ignored -> new LinkedHashSet<>()).add(color.color());
                }
            }
        }
        if (!anyColored) {
            return pick(available, seed);
        }
        Map<String, String> chosen = new LinkedHashMap<>();
        for (Map.Entry<String, Set<String>> entry : familyColors.entrySet()) {
            // Keep option order: the wood family takes its first available wood
            // in candidate order instead of rolling dice.
            List<String> optionColors = new ArrayList<>(entry.getValue());
            chosen.put(entry.getKey(),
                    colors.useFamily(entry.getKey(), optionColors, seed));
        }
        List<ResolvedCandidate> colored = new ArrayList<>();
        List<ResolvedCandidate> uncolored = new ArrayList<>();
        for (ResolvedCandidate candidate : available) {
            List<String> matched = new ArrayList<>();
            List<String> plain = new ArrayList<>();
            for (String id : candidate.options()) {
                ColorTable.Color color = colors.colorOf(id);
                if (color == null) {
                    plain.add(id);
                } else {
                    String familyColor = chosen.get(color.family());
                    if (familyColor != null && familyColor.equals(color.color())) {
                        matched.add(id);
                    }
                }
            }
            if (!matched.isEmpty()) {
                colored.add(new ResolvedCandidate(candidate.candidate(), matched));
            }
            if (!plain.isEmpty()) {
                uncolored.add(new ResolvedCandidate(candidate.candidate(), plain));
            }
        }
        if (!colored.isEmpty()) {
            return pick(colored, seed);
        }
        if (!uncolored.isEmpty()) {
            return pick(uncolored, seed);
        }
        return resolveFallback(catalog, seed, colors);
    }

    /**
     * Fallback handling. An uncolored fallback is returned as-is; a colored
     * fallback is still subject to the color family choice (group uniformity,
     * style allowed colors and the house budget). Wood fallbacks follow the
     * style wood whitelist: when the fallback wood is not allowed (or the group
     * chose another allowed wood) the block id is remapped to that wood type
     * (for example {@code oak_stairs} to {@code spruce_stairs}); when no wood
     * fallback can be used the token has no block and is omitted.
     */
    private String resolveFallback(BlockCatalog catalog, long seed, ColorPolicy colors) {
        String fb = fallback;
        if (fb == null || !catalog.available(fb)) {
            return null;
        }
        if (colors == null) {
            return fb;
        }
        ColorTable.Color color = colors.colorOf(fb);
        if (color == null) {
            return fb;
        }
        boolean wood = ColorTable.WOOD.equals(color.family());
        if (wood && !colors.allowsWood(color.color())) {
            String remapped = WoodTypes.remap(fb, colors.preferredWood());
            if (!remapped.equals(fb) && catalog.available(remapped)) {
                fb = remapped;
                ColorTable.Color remappedColor = colors.colorOf(fb);
                color = remappedColor != null ? remappedColor
                        : new ColorTable.Color(ColorTable.WOOD, colors.preferredWood());
            }
        }
        String chosen = colors.useFamily(color.family(), List.of(color.color()), seed);
        if (chosen == null) {
            return null;
        }
        if (chosen.equals(color.color())) {
            return fb;
        }
        if (wood) {
            String remapped = WoodTypes.remap(fb, chosen);
            if (!remapped.equals(fb) && catalog.available(remapped)) {
                return remapped;
            }
        }
        return null;
    }

    private List<ResolvedCandidate> available(BlockCatalog catalog) {
        List<ResolvedCandidate> available = new ArrayList<>();
        for (Candidate candidate : candidates) {
            List<String> options = options(candidate, catalog);
            if (!options.isEmpty()) {
                available.add(new ResolvedCandidate(candidate, options));
            }
        }
        return available;
    }

    private static String pick(List<ResolvedCandidate> available, long seed) {
        int totalWeight = 0;
        for (ResolvedCandidate candidate : available) {
            totalWeight += candidate.candidate().weight();
        }
        int roll = (int) Math.floorMod(SeedResolver.derive(seed, "candidate"), totalWeight);
        ResolvedCandidate chosen = null;
        int cumulative = 0;
        for (ResolvedCandidate candidate : available) {
            cumulative += candidate.candidate().weight();
            if (roll < cumulative) {
                chosen = candidate;
                break;
            }
        }
        if (chosen == null) {
            chosen = available.get(available.size() - 1);
        }
        long pick = SeedResolver.derive(seed, "block");
        return chosen.options().get((int) Math.floorMod(pick, chosen.options().size()));
    }

    private List<String> options(Candidate candidate, BlockCatalog catalog) {
        Set<String> picked = new LinkedHashSet<>();
        switch (candidate.source()) {
            case FALLBACK -> addFallback(catalog, picked);
            case TAG -> {
                List<String> ids = new ArrayList<>(catalog.tagIds(candidate.tag()));
                ids.sort(String::compareTo);
                for (String id : ids) {
                    if (catalog.available(id)) {
                        picked.add(id);
                    }
                }
            }
            case IDS -> {
                for (String id : candidate.ids()) {
                    if (FALLBACK_PLACEHOLDER.equals(id)) {
                        addFallback(catalog, picked);
                    } else if (catalog.available(id)) {
                        picked.add(id);
                    }
                }
            }
            default -> throw new IllegalStateException("unknown source " + candidate.source());
        }
        return new ArrayList<>(picked);
    }

    private void addFallback(BlockCatalog catalog, Set<String> picked) {
        if (fallback != null && catalog.available(fallback)) {
            picked.add(fallback);
        }
    }

    private record ResolvedCandidate(Candidate candidate, List<String> options) {
    }

    /** Canonical id used in diagnostics; normalized lower-case namespace:path. */
    public static String normalizeId(String raw) {
        return raw.trim().toLowerCase(Locale.ROOT);
    }
}
