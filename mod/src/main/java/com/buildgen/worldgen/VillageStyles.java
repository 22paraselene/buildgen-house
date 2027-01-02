package com.buildgen.worldgen;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigLoader;
import com.buildgen.plan.BuildingBlueprintRegistry;
import com.buildgen.seed.SeedResolver;
import com.buildgen.style.PlainsStyleProfile;
import com.buildgen.style.StylePack;
import com.buildgen.style.StylePackRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.structure.Structure;

/** 冻结配置目录；实际群系标签由已通过结构准入的调用方提供。 */
final class VillageStyles {
    static final TagKey<Structure> VILLAGE=TagKey.create(Registries.STRUCTURE,ResourceLocation.withDefaultNamespace("village"));
    private static final String PLAIN_PACK="fc094fadb44419df1ad5f2e57dfd027ce1930128c818eb724671ec2d80c1f80b";
    private static final String PLAIN_RECIPE="11d7fad4f83b51e318e6b66a032313dc105b9c2d659e8f099c3f8d5efd4b4fd6";
    private final List<Entry> entries;
    private final Map<String,Entry> index;
    private final String fingerprint;
    private final boolean legacyPlainsOnly;

    static VillageStyles bundled() {
        var entries=new ArrayList<Entry>();
        for (var style:StylePackRegistry.packs()) {
            if (!ConfigLoader.hasBundledVillageRecipe(style.id())) continue;
            var entry=new Entry(style,VillageProgram.bundled(style.id()),ConfigLoader.loadBundledStyleApplicability(style.id()));
            entry.freezeConfigurations();
            entries.add(entry);
        }
        boolean legacy=entries.size()==1 && entries.getFirst().id().equals(PlainsStyleProfile.ID)
                && entries.getFirst().style() instanceof PlainsStyleProfile
                && entries.getFirst().applies.structureTags().equals(Set.of(VILLAGE.location().toString()))
                && entries.getFirst().applies.biomes().isEmpty()
                && ConfigLoader.bundledStyleFileFingerprint(PlainsStyleProfile.ID,"pack.json").equals(PLAIN_PACK)
                && ConfigLoader.bundledStyleFileFingerprint(PlainsStyleProfile.ID,"village.json").equals(PLAIN_RECIPE);
        return new VillageStyles(entries,ConfigLoader.bundledStyleFingerprint(),legacy);
    }

    VillageStyles(List<Entry> entries,String resourceSignature) { this(entries,resourceSignature,false); }

    private VillageStyles(List<Entry> source,String resourceSignature,boolean legacyPlainsOnly) {
        var byId=new TreeMap<String,Entry>();
        for (var entry:source) if (byId.putIfAbsent(entry.id(),entry)!=null)
            throw new IllegalArgumentException("Duplicate village style: "+entry.id());
        entries=List.copyOf(byId.values());
        index=Map.copyOf(byId);
        this.legacyPlainsOnly=legacyPlainsOnly;
        var signature=new StringBuilder(resourceSignature);
        for (var entry:entries) {
            part(signature,entry.id());
            part(signature,Boolean.toString(entry.style().prototype()));
            part(signature,new TreeSet<>(entry.applies.biomes()).toString());
            part(signature,new TreeSet<>(entry.applies.structureTags()).toString());
            part(signature,entry.program().toString());
            part(signature,entry.program().courtSignature());
        }
        fingerprint=java.util.HexFormat.of().toHexDigits(SeedResolver.derive(0,"village/style/catalog/"+signature));
    }

    private static void part(StringBuilder out,String value) { out.append('/').append(value.length()).append(':').append(value); }

    List<Entry> entries() { return entries; }
    Optional<Entry> entry(String id) { return Optional.ofNullable(index.get(id)); }
    String fingerprint() { return fingerprint; }
    boolean legacyPlainsOnly() { return legacyPlainsOnly; }

    Optional<Entry> uniqueFor(TagKey<Structure> group) {
        var possible=entries.stream().filter(entry->entry.eligibleGroup(group)).toList();
        if (possible.isEmpty()) return fallback(group);
        return possible.size()==1 && fallback(group).isEmpty()?Optional.of(possible.getFirst()):Optional.empty();
    }

    List<Entry> eligible(Holder<Biome> biome,TagKey<Structure> group) {
        return entries.stream().filter(entry->entry.eligibleGroup(group) && entry.matches(biome)).toList();
    }

    Optional<Entry> select(CultureRegions.Region region,Holder<Biome> biome,TagKey<Structure> group) {
        return select(region,group,eligible(biome,group));
    }

    Optional<Entry> select(CultureRegions.Region region,TagKey<Structure> group,List<Entry> frozenEligible) {
        if (frozenEligible.isEmpty()) return fallback(group);
        Entry best=null;
        long bestScore=0;
        for (var entry:frozenEligible) {
            if (!entry.eligibleGroup(group)) throw new IllegalArgumentException("Style is not in group: "+entry.id());
            long score=SeedResolver.derive(region.seed(),"village/style/rank/"+group.location()+"/"+entry.id());
            if (best==null || Long.compareUnsigned(score,bestScore)>0
                    || score==bestScore && entry.id().compareTo(best.id())<0) {
                best=entry;
                bestScore=score;
            }
        }
        return Optional.ofNullable(best);
    }

    private Optional<Entry> fallback(TagKey<Structure> group) {
        return group.equals(VILLAGE)?entry(PlainsStyleProfile.ID):Optional.empty();
    }

    static final class Entry {
        private final StylePack style;
        private final VillageProgram.Program program;
        private final ConfigLoader.StyleApplicability applies;
        private final Set<TagKey<Biome>> tags;
        private final Set<ResourceLocation> biomeIds;
        private Map<String,BuildingConfig> configs=Map.of();

        Entry(StylePack style,VillageProgram.Program program,ConfigLoader.StyleApplicability applies) {
            this.style=style;
            this.program=program;
            this.applies=applies;
            var keys=new java.util.HashSet<ResourceLocation>();
            var tags=new java.util.HashSet<TagKey<Biome>>();
            for (var selector:applies.biomes()) {
                boolean strictTag=selector.startsWith("#");
                var loc=ResourceLocation.parse(strictTag?selector.substring(1):selector);
                if (!strictTag) keys.add(loc);
                tags.add(TagKey.create(Registries.BIOME,loc));
            }
            biomeIds=Set.copyOf(keys);
            this.tags=Set.copyOf(tags);
        }

        String id() { return style.id(); }
        StylePack style() { return style; }
        VillageProgram.Program program() { return program; }

        BuildingConfig config(String blueprintId) {
            var config=configs.get(blueprintId);
            if (config==null) throw new IllegalArgumentException("Not in village style '"+id()+"': "+blueprintId);
            return config;
        }

        private void freezeConfigurations() {
            var result=new TreeMap<String,BuildingConfig>();
            var courts=program.singleRoomPublic();
            for (var r:program) result.computeIfAbsent(r.id(),key-> {
                var court=courts.get(key);
                if (court!=null) return court;
                var source=BuildingBlueprintRegistry.configFor(key);
                if (source.styleId().equals(id())) return source;
                var resolved=ConfigLoader.loadBundledBuilding(source,id());
                ConfigLoader.validateSpecialRoomReferences(style,resolved);
                ConfigLoader.validateDoorReferences(style,resolved);
                return resolved;
            });
            configs=Map.copyOf(result);
        }

        private boolean eligibleGroup(TagKey<Structure> group) {
            return !style.prototype() && applies.structureTags().contains(group.location().toString());
        }

        private boolean matches(Holder<Biome> biome) {
            return biome.unwrapKey().map(key->biomeIds.contains(key.location())).orElse(false)
                    || tags.stream().anyMatch(biome::is);
        }
    }
}
