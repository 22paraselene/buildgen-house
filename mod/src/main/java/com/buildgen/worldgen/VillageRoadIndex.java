package com.buildgen.worldgen;

import com.buildgen.geom.RectInt;
import com.buildgen.worldgen.RuntimeRoads.Endpoint;
import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.placement.*;

/** A placement hint is not a confirmed street or a structure start. */
final class VillageRoadIndex {
    private static final int RADIUS=96, LIMIT=25;
    private final ServerLevel level;
    private final long seed;
    private final ChunkGeneratorStructureState state;
    private final Predicate<ChunkPos> inside;
    private final Function<ChunkPos,Optional<VillageTrial.Published>> own;
    private final List<StructureSet> sets;
    private final RandomSpreadStructurePlacement vanilla;
    private final Map<ChunkPos,List<RectInt>> vanillaPieces=new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<StructureSet,List<ChunkPos>> rings=new IdentityHashMap<>();
    private final Function<ChunkPos,List<RectInt>> piecesAt;
    private record Hint(ChunkPos pos,StructureSet set) {}

    VillageRoadIndex(ServerLevel level,Predicate<ChunkPos> inside,Function<ChunkPos,Optional<VillageTrial.Published>> own){
        this.level=level;this.inside=inside;this.own=own;seed=level.getSeed();
        state=level.getChunkSource().getGeneratorState();
        vanilla=state.possibleStructureSets().stream().filter(h->h.is(net.minecraft.world.level.levelgen.structure.BuiltinStructureSets.VILLAGES))
                .map(h->h.value().placement()).filter(RandomSpreadStructurePlacement.class::isInstance)
                .map(RandomSpreadStructurePlacement.class::cast).findFirst().orElse(null);
        sets=state.possibleStructureSets().stream().filter(h->h.value().structures().stream().anyMatch(e->e.structure().is(VillageStyles.VILLAGE)))
                .sorted(Comparator.comparing(h->h.unwrapKey().map(k->k.location().toString()).orElse("")))
                 .map(h->h.value()).toList();
        for(var set:sets)if(set.placement() instanceof ConcentricRingsStructurePlacement placement){
            var positions=state.getRingPositionsFor(placement);
            if(positions!=null)rings.put(set,List.copyOf(positions));
        }
        var registry=level.registryAccess();var templates=level.getServer().getStructureManager();
        var generator=level.getChunkSource().getGenerator();var random=state.randomState();
        var bounds=net.minecraft.world.level.LevelHeightAccessor.create(level.getMinBuildHeight(),level.getHeight());
        var villageSet=sets.stream().filter(s->s.placement()==vanilla).findFirst().orElse(null);
        piecesAt=pos->{
            if(villageSet==null||!vanilla.isStructureChunk(state,pos.x,pos.z))return List.of();
            for(var entry:villageSet.structures()){
                if(VanillaPlains.suppresses(true,entry.structure()))continue;
                var structure=entry.structure().value();
                var start=structure.generate(registry,generator,generator.getBiomeSource(),random,templates,seed,pos,0,bounds,structure.biomes()::contains);
                if(start.isValid())return TaggedVillage.footprint(start).map(TaggedVillage::protectedAreas).orElse(List.of());
            }
            return List.of();
        };
    }

    boolean supports(net.minecraft.core.Holder<net.minecraft.world.level.levelgen.structure.Structure> type){
        return type.is(VillageStyles.VILLAGE) && sets.stream().anyMatch(set->set.structures().stream()
                .anyMatch(entry->entry.structure().value()==type.value()));
    }

    private List<Hint> around(ChunkPos center){
        var result=new ArrayList<Hint>();
        for(var set:sets){
            var placement=set.placement();
            List<ChunkPos> candidates;
            if(placement instanceof RandomSpreadStructurePlacement spread)candidates=DistrictIndex.candidates(spread,seed,center,RADIUS);
            else if(placement instanceof ConcentricRingsStructurePlacement rings)candidates=state.getRingPositionsFor(rings);
            else continue;
            if(candidates!=null)for(var p:candidates)if(center.getChessboardDistance(p)<=RADIUS && inside.test(p))result.add(new Hint(p,set));
        }
        return result;
    }

    List<Endpoint> select(long[] saved,String first,String second){
        if(saved.length==2){
            var a=new ChunkPos(saved[0]);var b=new ChunkPos(saved[1]);
            if(!RuntimeRoads.withinRange(a,b))return List.of();
            var one=restore(a,first,true);var two=restore(b,second,true);
            return one!=null && two!=null?List.of(one,two):List.of();
        }
        return List.of();
    }

    /** Cheap placement hints only, in deterministic nearest-first order. */
    List<ChunkPos> scan(ChunkPos center){
        checkThread();
        return rank(center,around(center).stream().map(Hint::pos).toList());
    }

    List<ChunkPos> independentOnly(List<ChunkPos> ranked){
        checkThread();
        if(sets.stream().anyMatch(s->!(s.placement() instanceof RandomSpreadStructurePlacement)))return List.of();
        for(var set:sets)if(set.placement() instanceof TrialPlacement p && set.structures().size()==1
                && set.structures().getFirst().structure().is(TrialRegistry.KEY))
            return ranked.stream().filter(pos->p.getPotentialStructureChunk(seed,pos.x,pos.z).equals(pos) && p.canWarm(seed,pos)
                    && sets.stream().noneMatch(s->s!=set && ((RandomSpreadStructurePlacement)s.placement())
                        .getPotentialStructureChunk(seed,pos.x,pos.z).equals(pos))).toList();
        return List.of();
    }

    Optional<Endpoint> independent(ChunkPos pos){
        return own.apply(pos).map(plan->new Endpoint(pos,TrialRegistry.KEY.location().toString(),plan,null));
    }

    static List<ChunkPos> rank(ChunkPos center,List<ChunkPos> hints){
        return hints.stream().filter(p->Math.abs((long)p.x-center.x)<=RADIUS && Math.abs((long)p.z-center.z)<=RADIUS)
                .distinct().sorted(Comparator.comparingLong((ChunkPos p)->distanceSquared(center,p))
                        .thenComparingLong(ChunkPos::toLong)).limit(LIMIT).toList();
    }

    /** Validate a single anchor from a scan without resolving any neighbor. */
    Optional<Endpoint> resolve(ChunkPos candidate){
        checkThread();
        if(!inside.test(candidate))return Optional.empty();
        for(var set:sets){
            var endpoint=resolve(new Hint(candidate,set));
            if(endpoint!=null)return Optional.of(endpoint);
        }
        return Optional.empty();
    }

    private static long distanceSquared(ChunkPos a,ChunkPos b){
        long dx=(long)a.x-b.x,dz=(long)a.z-b.z;
        return dx*dx+dz*dz;
    }

    private void checkThread(){
        if(!level.getServer().isSameThread())throw new IllegalStateException("Village road hints require the server thread");
    }

    private Endpoint restore(ChunkPos p,String id,boolean legacy){
        checkThread();
        for(var hint:around(p))if(hint.pos.equals(p)){
            var endpoint=resolve(hint,legacy);if(endpoint!=null&&endpoint.id().equals(id))return endpoint;
        }
        return null;
    }

    private Endpoint resolve(Hint h){
        return resolve(h,true);
    }
    private Endpoint resolve(Hint h,boolean legacy){
        var pos=h.pos;if(!h.set.placement().isStructureChunk(state,pos.x,pos.z))return null;
        var options=new ArrayList<>(h.set.structures());
        var rng=new WorldgenRandom(new LegacyRandomSource(0));rng.setLargeFeatureSeed(level.getSeed(),pos.x,pos.z);
        var source=level.getChunkSource();var generator=source.getGenerator();
        while(!options.isEmpty()){
            int weight=rng.nextInt(options.stream().mapToInt(StructureSet.StructureSelectionEntry::weight).sum());int i=0;
            for(;i<options.size();i++)if((weight-=options.get(i).weight())<0)break;
            var holder=options.remove(i).structure();if(VanillaPlains.suppresses(true,holder))continue;
            var id=holder.unwrapKey().map(k->k.location().toString()).orElse("");
            if(holder.is(TrialRegistry.KEY)){
                var plan=own.apply(pos);if(plan.isEmpty())continue;
                return holder.is(VillageStyles.VILLAGE)?new Endpoint(pos,id,plan.get(),null):null;
            }
            var structure=holder.value();
            var start=structure.generate(level.registryAccess(),generator,generator.getBiomeSource(),source.randomState(),
                    level.getServer().getStructureManager(),level.getSeed(),pos,0,level,structure.biomes()::contains);
            if(!start.isValid())continue;
            if(!holder.is(VillageStyles.VILLAGE)||id.isEmpty())return null;
            var street=legacy?TaggedVillage.inspect(level,start):TaggedVillage.footprint(start);
            return street.map(v->new Endpoint(pos,id,null,v)).orElse(null);
        }
        return null;
    }

    // A potential BuildGen start is not an occupied district. Its projection reserves the main road instead.
    List<RectInt> trunkProtection(TrunkGraph.Edge edge){
        var mid=new ChunkPos(((edge.a().x()+edge.b().x())>>1)>>4,((edge.a().z()+edge.b().z())>>1)>>4);
        int span=Math.max(Math.abs(edge.a().x()-edge.b().x()),Math.abs(edge.a().z()-edge.b().z()));
        int range=Math.ceilDiv(span,32)+16+PlainsPlanner.WORK_RADIUS;
        var result=new ArrayList<RectInt>();
        for(var set:sets){
            if(set.placement() instanceof TrialPlacement)continue;
            int radius=PlainsPlanner.REFERENCE_RADIUS;
            var candidates=set.placement() instanceof RandomSpreadStructurePlacement spread?
                    DistrictIndex.candidates(spread,seed,mid,range):rings.getOrDefault(set,List.of());
            for(var p:candidates){
                if(p.getChessboardDistance(mid)>range)continue;
                if(set.placement()==vanilla)result.addAll(vanillaPieces.computeIfAbsent(p,piecesAt));
                else result.add(new RectInt(p.getMinBlockX(),p.getMaxBlockX()+1,p.getMinBlockZ(),p.getMaxBlockZ()+1).expand(radius*16));
            }
        }
        return List.copyOf(result);
    }

    List<RectInt> protect(Endpoint a,Endpoint b){
        return protect(new ChunkPos((a.anchor().x+b.anchor().x)>>1,(a.anchor().z+b.anchor().z)>>1),Set.of(a.anchor(),b.anchor()));
    }

    List<RectInt> protect(ChunkPos center,Set<ChunkPos> except){
        var result=new ArrayList<RectInt>();
        for(var hint:around(center)){
            var p=hint.pos;if(except.contains(p))continue;
            if(except.size()==1&&hint.set.placement()==vanilla){
                if(p.getChessboardDistance(center)<=64)result.addAll(vanillaPieces.computeIfAbsent(p,piecesAt));
                continue;
            }
            // DistrictIndex excludes BuildGen starts inside any vanilla village's reference radius.
            if(hint.set.placement() instanceof TrialPlacement && vanilla!=null &&
                    !DistrictIndex.candidates(vanilla,seed,p,PlainsPlanner.REFERENCE_RADIUS).isEmpty())continue;
            int radius=hint.set.placement() instanceof TrialPlacement?PlainsPlanner.WORK_RADIUS:PlainsPlanner.REFERENCE_RADIUS;
            result.add(new RectInt(p.getMinBlockX(),p.getMaxBlockX()+1,p.getMinBlockZ(),p.getMaxBlockZ()+1).expand(radius*16));
        }
        return result;
    }
}
