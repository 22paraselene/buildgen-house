package com.buildgen.worldgen;

import com.buildgen.plan.*;
import com.buildgen.style.PlainsStyleProfile;
import com.buildgen.world.MinecraftLightEmission;
import com.buildgen.seed.SeedResolver;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.levelgen.structure.placement.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import com.buildgen.worldgen.VillageSkeleton.Request;
import static com.buildgen.worldgen.VillageSkeleton.Role.*;

class PlainsYieldTest {
    private record Mode(String name,int fewer,VillageSkeleton.Experiment experiment) {
        Mode(String name,int fewer,boolean slope,boolean optional,int grade) {
            this(name,fewer,new VillageSkeleton.Experiment(slope,optional,grade));
        }
    }

    private static final List<Mode> MODES=List.of(
            new Mode("base",0,VillageSkeleton.Experiment.BASELINE),new Mode("slope",0,true,false,0),
            new Mode("minus1",1,false,false,0),new Mode("minus2",2,false,false,0),
            new Mode("optional",0,false,true,0),new Mode("grade1",0,false,false,1),new Mode("grade2",0,false,false,2));

    // The fewer modes drop only trailing small houses, independently of the bundled program.
    private static final List<Request> BASELINE_INPUT=List.of(
            new Request("church",LANDMARK),new Request("garden",PUBLIC),new Request("meeting_point",CENTER),
            new Request("fountain",PUBLIC),new Request("armorer",HOUSE),new Request("large_farm",HOUSE),
            new Request("mason",HOUSE),new Request("small_house",HOUSE),new Request("small_house",HOUSE),
            new Request("small_house",HOUSE));

    @Test @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named="BUILDGEN_YIELD",matches="true")
    void compare() throws Exception {
        var world=OverworldFixture.create(3);
        var spread=TrialStructureTest.placement();
        var vanilla=new RandomSpreadStructurePlacement(34,8,RandomSpreadType.LINEAR,10387312);
        var runtime=new GenerationRuntime(com.buildgen.world.MinecraftBlockCatalog.INSTANCE,
                com.buildgen.config.ConfigLoader.loadBundledStateMappings(),com.buildgen.config.ConfigLoader.loadBundledColors());
        var totals=new TreeMap<String,Integer>();
        var missing=new TreeMap<String,Map<String,Integer>>();
        var gradeShifts=new TreeMap<String,Map<Integer,Integer>>();
        var smallHouses=new TreeMap<String,Map<Long,Integer>>();
        var style=new PlainsStyleProfile();
        for (int z=-4;z<=4;z++) for (int x=-4;x<=4;x++) {
            var a=spread.getPotentialStructureChunk(3,x*spread.spacing(),z*spread.spacing());
            if (!PlainsVillages.candidates(vanilla,3,a).isEmpty()) {totals.merge("avoid",1,Integer::sum); continue;}
            var biomeRejected=new java.util.concurrent.atomic.AtomicBoolean();
            var survey=PlainsPlanner.survey(a,b->{
                        boolean allowed=b.is(Biomes.PLAINS) || b.is(Biomes.MEADOW);
                        biomeRejected.set(!allowed);
                        return allowed;
                    },(bx,by,bz)->world.generator().getBiomeSource().getNoiseBiome(bx>>2,by>>2,bz>>2,world.state().sampler()),
                    (bx,bz)->TerrainSurvey.predict(world.generator(),world.state(),world.height(),bx,bz));
            if (survey.isEmpty()) {totals.merge(biomeRejected.get()?"biome":"wet",1,Integer::sum);continue;}
            var center=survey.get().site().orElseThrow().center();
            totals.merge("eligible",1,Integer::sum);
            long seed=SeedResolver.derive(3,"village/plains/"+a.x+"/"+a.z);
            var shapes=new HashMap<String,java.util.function.Function<Direction,BuildingSite>>();
            var cache=new HashMap<String,BuildingSite>();
            java.util.function.BiFunction<String,Direction,BuildingSite> factory=(id,d)->cache.computeIfAbsent(id+":"+d,k->shapes.computeIfAbsent(id,s->{
                var cfg=BuildingBlueprintRegistry.configFor(id);
                return BuildingSite.projections(new GenerationContext(id,cfg.category(),cfg.styleId(),seed,new GridPos(0,64,0),Direction.NORTH,style),MinecraftLightEmission.RESOLVER,runtime);
            }).apply(d));
            for (var mode:MODES) {
                var grid=survey.get().grid().orElseThrow();
                var input=BASELINE_INPUT;
                input=input.subList(0,input.size()-mode.fewer());
                var plan=VillageSkeleton.plan(survey.get(),input,factory,mode.experiment()).orElseThrow();
                var absent=missing.computeIfAbsent(mode.name(),k->new TreeMap<>());
                plan.missing().forEach(id->absent.merge(id,1,Integer::sum));
                for (var plot:plan.plots()) {
                    var box=plot.bounds();
                    int natural=grid.at(box.x0()+box.width()/2,box.z0()+box.height()/2).groundY();
                    if (plot.request().role()!=VillageSkeleton.Role.HOUSE) continue;
                    int shift=plot.site().groundY()-natural;
                    assertEquals(plot.site().groundY(),plot.exit().y());
                    boolean small=plot.request().id().equals("small_house");
                    assertTrue(Math.abs(shift)<=(small?mode.experiment().houseGradeRange():0));
                    if (shift!=0) gradeShifts.computeIfAbsent(mode.name(),k->new TreeMap<>()).merge(shift,1,Integer::sum);
                }
                String status;
                if (!plan.complete()) status="missing";
                else {
                    var roads=RoadNetwork.compile(plan,RoadRaster.STANDARD,(i,j)->grid.at(i,j).groundY());
                    if (!roads.issues().isEmpty()) status="roads";
                    else {
                        var works=VillageWorks.compile(plan,roads,style,runtime.blocks(),seed,BlockSpec.of("minecraft:stone"),grid);
                        var grades=works.grade().compile();
                        var pub=new VillageTrial.Published(survey.get(),works.blocks(),grades,OutdoorPlan.prepare(works,grades));
                        status=publicationStatus(spread,a,pub);
                    }
                }
                totals.merge(mode.name()+"."+status,1,Integer::sum);
                if (status.equals("pass")) {
                    var actual=VillageTrial.assemble(survey.get(),seed,runtime,false,input,mode.experiment()).orElseThrow(
                            ()->new AssertionError(mode.name()+" "+a+" failed with real orientations"));
                    assertEquals("pass",publicationStatus(spread,a,actual));
                    var real=actual.outdoors().works().plan();
                    assertEquals(plan.streets(),real.streets());
                    assertEquals(plan.plots().size(),real.plots().size());
                    for (int i=0;i<plan.plots().size();i++) {
                        var draft=plan.plots().get(i);
                        var built=real.plots().get(i);
                        assertEquals(draft.request(),built.request());
                        assertEquals(draft.site().outward(),built.site().outward());
                        assertEquals(draft.site().opening(),built.site().opening());
                        assertEquals(draft.site().landing(),built.site().landing());
                        assertEquals(draft.exit(),built.exit());
                        assertEquals(draft.access(),built.access());
                        assertTrue(built.site().obstructions().isEmpty());
                    }
                    long count=real.plots().stream().filter(p->p.request().id().equals("small_house")).count();
                    if (mode.experiment().optionalRepeatedHouses()) assertTrue(count>=1 && count<=3);
                    else assertEquals(3-mode.fewer(),count);
                    smallHouses.computeIfAbsent(mode.name(),k->new TreeMap<>()).merge(count,1,Integer::sum);
                    totals.merge(mode.name()+".confirmed",1,Integer::sum);
                }
                System.out.printf("YIELD %s y=%d %s %s %s%n",a,center.floorY(),mode.name(),status,plan.missing());
            }
        }
        System.out.println("TOTAL "+totals);
        System.out.println("MISSING "+missing);
        System.out.println("GRADE SHIFTS "+gradeShifts);
        System.out.println("PUBLISHED SMALL HOUSES "+smallHouses);
        int eligible=totals.get("eligible");
        assertEquals(81,totals.get("avoid")+totals.get("wet")+totals.get("biome")+eligible);
        for (var mode:MODES) {
            assertEquals(eligible,List.of("missing","roads","radius","overlap","pass").stream()
                    .mapToInt(reason->totals.getOrDefault(mode.name()+"."+reason,0)).sum());
            assertEquals(totals.get(mode.name()+".pass"),totals.get(mode.name()+".confirmed"));
        }
    }

    private static String publicationStatus(TrialPlacement spread,ChunkPos anchor,VillageTrial.Published pub) {
        if (pub.grades().keySet().stream().anyMatch(p->p.getChessboardDistance(anchor)>8)
                || pub.outdoors().chunks().stream().anyMatch(p->p.getChessboardDistance(anchor)>8)) return "radius";
        return PlainsVillages.ownsInfluence(spread,3,pub)?"pass":"overlap";
    }
}
