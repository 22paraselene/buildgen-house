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
    private record Hint(ChunkPos pos,StructureSet set) {}
    record Edge(Endpoint a,Endpoint b) {}

    VillageRoadIndex(ServerLevel level,Predicate<ChunkPos> inside,Function<ChunkPos,Optional<VillageTrial.Published>> own){
        this.level=level;this.inside=inside;this.own=own;seed=level.getSeed();
        state=level.getChunkSource().getGeneratorState();
        vanilla=state.possibleStructureSets().stream().filter(h->h.is(net.minecraft.world.level.levelgen.structure.BuiltinStructureSets.VILLAGES))
                .map(h->h.value().placement()).filter(RandomSpreadStructurePlacement.class::isInstance)
                .map(RandomSpreadStructurePlacement.class::cast).findFirst().orElse(null);
        sets=state.possibleStructureSets().stream().filter(h->h.value().structures().stream().anyMatch(e->e.structure().is(VillageStyles.VILLAGE)))
                .sorted(Comparator.comparing(h->h.unwrapKey().map(k->k.location().toString()).orElse("")))
                .map(h->h.value()).toList();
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
        var spawn=new ChunkPos(level.getChunkSource().randomState().sampler().findSpawnPosition());
        var hints=around(spawn);hints.sort(near(spawn));
        var window=new ArrayList<>(hints.stream().limit(LIMIT).toList());
        Endpoint a=null;
        while(!window.isEmpty()){
            var hint=window.removeFirst();
            if(a!=null && !RuntimeRoads.withinRange(a.anchor(),hint.pos))continue;
            var candidate=resolve(hint);
            if(candidate==null)continue;
            if(a!=null)return List.of(a,candidate);
            a=candidate;window.sort(near(a.anchor()));
        }
        return List.of();
    }

    /** Cheap placement hints only, in deterministic nearest-first order. */
    List<ChunkPos> scan(ChunkPos center){
        checkThread();
        return rank(center,around(center).stream().map(Hint::pos).toList());
    }

    List<ChunkPos> neighborhood(ChunkPos center){
        checkThread();
        return around(center).stream().map(Hint::pos).filter(p->p.equals(center)||RuntimeRoads.withinRange(center,p))
                .distinct().sorted(Comparator.comparingLong((ChunkPos p)->distanceSquared(center,p))
                        .thenComparingLong(ChunkPos::toLong)).toList();
    }
    private final Set<ChunkPos> unrecognized=new HashSet<>();
    boolean uncertain(ChunkPos pos){return unrecognized.contains(pos);}

    Endpoint locatedStreet(ChunkPos target,String id){
        checkThread();
        for(var set:sets)if(set.placement()==vanilla && set.structures().stream().noneMatch(e->e.structure().is(TrialRegistry.KEY))){
            var endpoint=resolve(new Hint(target,set));
            if(endpoint!=null && endpoint.id().equals(id))return endpoint;
        }
        return null;
    }

    List<ChunkPos> independentHints(ChunkPos center,List<ChunkPos> ranked){
        checkThread();
        if(sets.stream().anyMatch(s->!(s.placement() instanceof RandomSpreadStructurePlacement)))return List.of();
        for(var set:sets)if(set.placement() instanceof TrialPlacement p && set.structures().size()==1
                && set.structures().getFirst().structure().is(TrialRegistry.KEY))
            return ranked.stream().filter(pos->RuntimeRoads.withinRange(center,pos)
                    && p.getPotentialStructureChunk(seed,pos.x,pos.z).equals(pos) && p.canWarm(seed,pos)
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

    /** Relative neighborhood: a closer common neighbor suppresses the longer edge. */
    static List<Edge> edges(List<Endpoint> endpoints){
        var unique=new LinkedHashMap<ChunkPos,Endpoint>();
        endpoints.stream().sorted(Comparator.comparingInt((Endpoint e)->e.anchor().x)
                .thenComparingInt(e->e.anchor().z).thenComparing(Endpoint::id))
                .forEach(e->unique.putIfAbsent(e.anchor(),e));
        var nodes=List.copyOf(unique.values());
        var result=new ArrayList<Edge>();
        for(int i=0;i<nodes.size();i++)for(int j=i+1;j<nodes.size();j++){
            var a=nodes.get(i);var b=nodes.get(j);
            if(!RuntimeRoads.withinRange(a.anchor(),b.anchor()))continue;
            var d=distanceSquared(a.anchor(),b.anchor());
            boolean shadowed=false;
            for(var c:nodes){
                if(RuntimeRoads.withinRange(a.anchor(),c.anchor()) && RuntimeRoads.withinRange(b.anchor(),c.anchor())
                        && distanceSquared(a.anchor(),c.anchor())<d && distanceSquared(b.anchor(),c.anchor())<d){
                    shadowed=true;break;
                }
            }
            if(!shadowed)result.add(new Edge(a,b));
        }
        return List.copyOf(result);
    }

    private static long distanceSquared(ChunkPos a,ChunkPos b){
        long dx=(long)a.x-b.x,dz=(long)a.z-b.z;
        return dx*dx+dz*dz;
    }

    private void checkThread(){
        if(!level.getServer().isSameThread())throw new IllegalStateException("Village road hints require the server thread");
    }

    private static Comparator<Hint> near(ChunkPos c){
        return Comparator.comparingDouble((Hint h)->Math.hypot(h.pos.x-c.x,h.pos.z-c.z)).thenComparingLong(h->h.pos.toLong());
    }
    Endpoint restore(ChunkPos p,String id){
        return restore(p,id,false);
    }
    private Endpoint restore(ChunkPos p,String id,boolean legacy){
        checkThread();
        for(var hint:around(p))if(hint.pos.equals(p)){
            var endpoint=resolve(hint,legacy);if(endpoint!=null&&endpoint.id().equals(id))return endpoint;
        }
        return null;
    }

    private Endpoint resolve(Hint h){
        return resolve(h,false);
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
            if(street.isEmpty())unrecognized.add(pos);
            return street.map(v->new Endpoint(pos,id,null,v)).orElse(null);
        }
        return null;
    }

    List<RectInt> protect(Endpoint a,Endpoint b){
        var result=new ArrayList<RectInt>();
        var center=new ChunkPos((a.anchor().x+b.anchor().x)>>1,(a.anchor().z+b.anchor().z)>>1);
        for(var hint:around(center)){
            var p=hint.pos;if(p.equals(a.anchor())||p.equals(b.anchor()))continue;
            // DistrictIndex excludes BuildGen starts inside any vanilla village's reference radius.
            if(hint.set.placement() instanceof TrialPlacement && vanilla!=null &&
                    !DistrictIndex.candidates(vanilla,seed,p,PlainsPlanner.REFERENCE_RADIUS).isEmpty())continue;
            int radius=hint.set.placement() instanceof TrialPlacement?PlainsPlanner.WORK_RADIUS:PlainsPlanner.REFERENCE_RADIUS;
            result.add(new RectInt(p.getMinBlockX(),p.getMaxBlockX()+1,p.getMinBlockZ(),p.getMaxBlockZ()+1).expand(radius*16));
        }
        return result;
    }
}
