package com.buildgen.worldgen;

import com.buildgen.config.ConfigLoader;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.*;
import com.buildgen.style.PlainsStyleProfile;
import com.buildgen.world.MinecraftBlockCatalog;
import com.buildgen.world.MinecraftLightEmission;
import com.buildgen.worldgen.VillageSkeleton.Request;
import static com.buildgen.worldgen.VillageSkeleton.Role.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.status.WorldGenContext;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.slf4j.LoggerFactory;

/** 仅限新实验世界的原点窗口；不替换结构集，不对生成中的区块提出额外依赖。 */
public final class VillageTrial {
    public static final boolean ENABLED=Boolean.getBoolean("buildgen.villageTrial") && !PlainsVillages.ENABLED;
    private static final org.slf4j.Logger LOG=LoggerFactory.getLogger(VillageTrial.class);
    private static final Map<RandomState,Published> ACTIVE=new ConcurrentHashMap<>();
    private static final String REVISION="origin-trial-11";
    static final VillageProgram.Program INPUT=VillageProgram.bundled("plains");
    // 原点和旧版全域档必须用相同配方重建已登记的起点。
    private static final List<Request> LEGACY_INPUT=List.of(new Request("church",LANDMARK),new Request("garden",PUBLIC),
            new Request("meeting_point",CENTER),new Request("fountain",PUBLIC),new Request("armorer",HOUSE),
            new Request("large_farm",HOUSE),new Request("mason",HOUSE),new Request("small_house",HOUSE),
            new Request("small_house",HOUSE),new Request("small_house",HOUSE));

    private VillageTrial() {}

    public static void register() {
        if (!ENABLED) return;
        NeoForge.EVENT_BUS.addListener(VillageTrial::load);
        NeoForge.EVENT_BUS.addListener(VillageTrial::unload);
    }

    record Published(VillagePredictor.Result survey, VillageBlocks blocks,Map<ChunkPos,TerrainGrade> grades,OutdoorPlan outdoors,
                     java.util.concurrent.CompletableFuture<Published> detail,Set<ChunkPos> buildingChunks) {
        Published(VillagePredictor.Result survey,VillageBlocks blocks,Map<ChunkPos,TerrainGrade> grades,OutdoorPlan outdoors){
            this(survey,blocks,grades,outdoors,null,Set.of());
        }
        java.util.concurrent.CompletableFuture<Void> dependency(ChunkPos target){
            if(detail==null || !builds(target) || detail.isDone())return null;
            // ChunkMap uses thenRun, so a failed job must also complete the scheduling signal normally.
            return detail.handle((value,error)->null);
        }
        Optional<Published> ready(){
            if(detail==null)return Optional.of(this);
            if(!detail.isDone())throw new IllegalStateException("Missing pre-carver building dependency at "+centerChunk());
            if(detail.isCompletedExceptionally())return Optional.empty();
            return Optional.of(detail.getNow(null));
        }
        net.minecraft.core.BlockPos centerPos() {
            var site=survey.site().orElseThrow().center();
            return new net.minecraft.core.BlockPos(site.x(),site.floorY(),site.z());
        }
        ChunkPos centerChunk() { return new ChunkPos(centerPos()); }
        boolean builds(ChunkPos pos) { return buildingChunks.contains(pos) || !blocks.slice(pos).isEmpty() || outdoors.chunks().contains(pos); }
        boolean touches(ChunkPos pos) { return grades.containsKey(pos) || builds(pos); }
        Set<ChunkPos> workChunks() {
            var keys=new HashSet<>(outdoors.chunks());
            keys.addAll(buildingChunks);
            keys.addAll(blocks.chunks());
            return Set.copyOf(keys);
        }
        RectInt influence() {
            var keys=new HashSet<>(grades.keySet());
            keys.addAll(workChunks());
            var xs=keys.stream().mapToInt(p->p.x).summaryStatistics();
            var zs=keys.stream().mapToInt(p->p.z).summaryStatistics();
            return new RectInt(xs.getMin()*16,(xs.getMax()+1)*16,zs.getMin()*16,(zs.getMax()+1)*16);
        }
    }

    private static void load(LevelEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.dimension()!=Level.OVERWORLD
                || !level.getServer().getWorldData().worldGenOptions().generateStructures()
                || !(level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator generator)
                || generator.getClass()!=NoiseBasedChunkGenerator.class) return;
        var ledger=VillageLedger.get(level);
        var old=ledger.decision(0,0);
        if (old.isEmpty() && level.getServer().getWorldData().overworldData().isInitialized()) {
            LOG.warn("Village trial refused: initialized world without trial claim");
            return;
        }
        if (old.isPresent() && (!REVISION.equals(old.get().revision()) || old.get().claim().isEmpty())) return;
        var state=level.getChunkSource().randomState();
        var runtime=new GenerationRuntime(MinecraftBlockCatalog.INSTANCE,ConfigLoader.loadBundledStateMappings(),ConfigLoader.loadBundledColors());
        Optional<Published> result;
        try {
            result=prepare(generator,state,level,level.getSeed(),runtime);
        } catch (RuntimeException failure) {
            LOG.error("Origin trial planning failed before publication; no terrain or blocks will be changed",failure);
            return;
        }
        if (result.isEmpty()) { LOG.warn("Village trial: no complete origin plan"); return; }
        var ready=result.get();
        var generatorState=level.getChunkSource().getGeneratorState();
        var holder=level.registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.STRUCTURE)
                .getHolder(TrialRegistry.KEY).orElse(null);
        var p=ready.centerPos();
        if (holder==null || !(holder.value() instanceof TrialStructure) || generatorState.getPlacementsForStructure(holder)
                .stream().noneMatch(TrialPlacement.class::isInstance) || !holder.value().biomes().contains(generator.getBiomeSource()
                .getNoiseBiome(p.getX()>>2,p.getY()>>2,p.getZ()>>2,state.sampler()))) {
            LOG.warn("Village trial refused: structure, placement or center biome unavailable"); return;
        }
        if (ready.workChunks().stream().anyMatch(c->c.getChessboardDistance(ready.centerChunk())>8)) {
            LOG.warn("Village trial refused: plan exceeds vanilla reference radius"); return;
        }
        var pieces=TrialStructure.stub(ready,TrialRegistry.PIECE.get()).getPiecesBuilder().build();
        var start=new StructureStart(holder.value(),ready.centerChunk(),0,pieces);
        var context=StructurePieceSerializationContext.fromLevel(level);
        var restored=StructureStart.loadStaticStart(context,start.createTag(context,ready.centerChunk()),level.getSeed());
        if (!start.isValid() || restored==null || !restored.isValid() || restored.getStructure()!=holder.value()
                || !restored.getChunkPos().equals(ready.centerChunk()) || !restored.getBoundingBox().equals(start.getBoundingBox())
                || restored.getPieces().size()!=start.getPieces().size()) {
            LOG.error("Village trial refused: structure start did not survive NBT round trip"); return;
        }
        LOG.info("Village trial structure NBT verified start={} pieces={} bounds={}",start.getChunkPos(),start.getPieces().size(),start.getBoundingBox());
        var decision=ledger.commit(ledger.request(0,0,REVISION),REVISION,ready.survey(),ready.influence(),0);
        var site=ready.survey().site().orElseThrow().center();
        if (decision.isEmpty() || decision.get().groundY()!=site.floorY() || decision.get().claim().filter(c->
                c.footprint().equals(ready.influence()) && c.center().equals(new ChunkPos(site.x()>>4,site.z()>>4))).isEmpty()) {
            LOG.error("Village trial refused: inconsistent claim"); return;
        }
        publish(state,ready);
        LOG.info("Village trial published center=({}, {}, {}) chunks={}",site.x(),site.floorY(),site.z(),ready.grades().size());
    }

    static Optional<Published> prepare(NoiseBasedChunkGenerator generator,RandomState state,LevelHeightAccessor height,
                                       long seed,GenerationRuntime runtime) {
        var grid=PredictionGrid.sample(new RectInt(-40,57,-40,57),16,
                (x,z)->TerrainSurvey.predict(generator,state,height,x,z)).orElseThrow();
        var region=VillageSurveyRegion.interpolated(-3,-3,8,8);
        for (int z=-40;z<=72;z+=16) for (int x=-40;x<=72;x+=16) {
            var h=grid.at(x,z);
            region.accept(new TerrainSurvey.Sample(x,z,h.groundY(),h.groundY(),Optional.empty(),
                    TerrainSurvey.Source.INTERPOLATED,grid.land(x,z,h)));
        }
        var site=region.select(seed,3,1,s->true,grid::uncertainty);
        if (site.isEmpty()) return Optional.empty();
        var survey=new VillagePredictor.Result(VillagePredictor.Status.SELECTED,site,Optional.of(grid),4,0,0);
        return assemble(survey,seed,runtime);
    }

    static Optional<Published> assemble(VillagePredictor.Result survey,long seed,GenerationRuntime runtime) {
        LocateMetrics.plan();
        return assemble(survey,seed,runtime,true);
    }

    static Optional<Published> assemble(VillagePredictor.Result survey,long seed,GenerationRuntime runtime,boolean project) {
        return assemble(survey,seed,runtime,project,LEGACY_INPUT,VillageSkeleton.Experiment.BASELINE);
    }

    static Optional<Published> assemble(VillagePredictor.Result survey,long seed,GenerationRuntime runtime,boolean project,
                                        List<Request> requests,VillageSkeleton.Experiment experiment) {
        return new Batch(seed,runtime,requests,false,chunk->true).assemble(survey,requests,Batch.Layout.LEGACY,project,experiment,ignored->{});
    }

    static Batch batch(long seed,GenerationRuntime runtime,List<Request> requests) {
        return batch(seed,runtime,requests,chunk->true);
    }

    static Batch batch(long seed,GenerationRuntime runtime,List<Request> requests,Predicate<ChunkPos> ownsChunk) {
        var batch=new Batch(seed,runtime,requests,true,ownsChunk);
        LocateMetrics.plan();
        return batch;
    }

    static final class Batch {
        private enum Layout { LEGACY, ALL_REQUIRED, CORE }
        private record Order(String id,int slot,int ordinal) {}
        private final Map<Request,Integer> ordinals=new HashMap<>();
        private boolean numbered;
        boolean legacyFrontage;
        List<com.buildgen.geom.RectInt> exclusions=List.of();
        void numberPlacements(){numbered=true;}
        private Order order(Request r){return new Order(r.id(),r.slot(),numbered?ordinals.get(r):0);}
        private GenerationContext context(Request r){
            return numbered?VillageOrders.placement(seed,r,ordinals.get(r),style):VillageOrders.context(seed,r,Direction.NORTH,style);
        }
        private BiFunction<Request,Direction,BuildingSite> numbered(BiFunction<Request,Direction,BuildingSite> delegate){
            if(!numbered)return legacyFrontage?new VillageSkeleton.LegacyFrontage(){
                public BuildingSite apply(Request r,Direction d){return delegate.apply(r,d);}
            }:delegate;
            return new VillageSkeleton.PlacementFactory(){
                public boolean legacy(){return legacyFrontage;}
                public List<com.buildgen.geom.RectInt> exclusions(){return exclusions;}
                public void begin(Request request,int ordinal){ordinals.put(request,ordinal);}
                public BuildingSite apply(Request r,Direction d){return delegate.apply(r,d);}
            };
        }
        private record Shape(Order order,Direction direction) {}

        private final long seed;
        private final GenerationRuntime runtime;
        private final List<Request> requests;
        private final boolean independent;
        private final Predicate<ChunkPos> ownsChunk;
        private Map<Order,HouseGenerator.Plane> planes;
        void usePlanes(){
            if(!independent)throw new IllegalStateException("Incompatible layout sources");
            planes=new HashMap<>();
        }
        private boolean planar(Request request){return planes!=null && !RoadRaster.publicPlot(request.role());}
        private HouseGenerator.Plane plane(Request r){
            return planes.computeIfAbsent(order(r),key->HouseGenerator.plane(context(r)));
        }
        private final com.buildgen.style.StyleProfile style;
        private final Map<Shape,BuildingSite> shapes=new HashMap<>();
        private final Map<Shape,BuildingSite> actual=new HashMap<>();
        private final Map<Order,BuildingSite.Prepared> prepared=new HashMap<>();
        private final Set<Shape> unfitOptionalShapes=new HashSet<>();

        private Batch(long seed,GenerationRuntime runtime,List<Request> requests,boolean independent,Predicate<ChunkPos> ownsChunk) {
            this.seed=seed;
            this.runtime=runtime;
            this.requests=List.copyOf(requests);
            this.independent=independent;
            this.style=new PlainsStyleProfile();
            var owned=new HashMap<ChunkPos,Boolean>();
            this.ownsChunk=chunk->owned.computeIfAbsent(chunk,ownsChunk::test);
        }

        Optional<Published> tryPlan(VillagePredictor.Result survey,boolean grow) {
            return tryPlan(survey,grow,LOG::debug);
        }

        Optional<Published> tryPlan(VillagePredictor.Result survey,boolean grow,Consumer<String> diagnostics) {
            if (survey.status()!=VillagePredictor.Status.SELECTED) return Optional.empty();
            return assemble(survey,requests,grow?Layout.ALL_REQUIRED:Layout.LEGACY,true,VillageSkeleton.Experiment.BASELINE,diagnostics);
        }

        Optional<Published> tryCore(VillagePredictor.Result survey,List<Request> minimum,Consumer<String> diagnostics) {
            if (survey.status()!=VillagePredictor.Status.SELECTED) return Optional.empty();
            return assemble(survey,minimum,Layout.CORE,true,VillageSkeleton.Experiment.BASELINE,diagnostics);
        }

        Optional<Published> extend(VillagePredictor.Result survey,Published base,List<Request> additions,boolean flat,
                                   Consumer<String> diagnostics) {
            long started=System.nanoTime();
            var previous=base.outdoors().works().plan();
            var candidate=VillageSkeleton.extendRequests(survey,previous,additions,
                    numbered((r,d)->extensionShape(r,d,true,diagnostics)),
                    numbered((r,d)->extensionShape(r,d,false,diagnostics)),flat,ownsChunk);
            LocateMetrics.layout(System.nanoTime()-started);
            if (candidate.isEmpty() || !candidate.orElseThrow().complete()) {
                diagnostics.accept("invalidGrowth");
                return Optional.empty();
            }
            var plan=candidate.orElseThrow();
            if (plan.plots().size()<previous.plots().size()
                    || !plan.plots().subList(0,previous.plots().size()).equals(previous.plots())) {
                diagnostics.accept("changedExistingPlots");
                return Optional.empty();
            }
            if (plan.plots().size()==previous.plots().size()) {
                diagnostics.accept("noGrowth");
                return Optional.empty();
            }
            return compile(survey,plan,diagnostics);
        }

        private BuildingSite.Prepared prepared(Request request) {
            return prepared.computeIfAbsent(order(request),key->{
                var config=independent && RoadRaster.publicPlot(request.role())?INPUT.singleRoomPublic().get(request.id()):null;
                var context=context(request);
                return BuildingSite.prepare(context,MinecraftLightEmission.RESOLVER,runtime,null,config);
            });
        }

        private BuildingSite shape(Request request,Direction direction) {
            return shapes.computeIfAbsent(new Shape(order(request),direction),key->{
                if (direction==Direction.NORTH) {
                    var real=actual.get(key);
                    if (real!=null) return real;
                }
                if(planar(request))return plane(request).site(direction);
                return prepared(request).projection(direction);
            });
        }

        Direction facing(VillageSkeleton.Plot plot){
            var order=order(plot.request());
            for(var direction:Direction.Plane.HORIZONTAL){
                var key=new Shape(order,direction);
                var site=actual.getOrDefault(key,shapes.get(key));
                if(site!=null && site.plan()==plot.site().plan() && site.outward()==plot.site().outward())return direction;
            }
            throw new IllegalStateException("Missing accepted orientation for "+plot.request());
        }

        BuildingSite actual(Request request,Direction direction) {
            if(planar(request))return shape(request,direction);
            return actual.computeIfAbsent(new Shape(order(request),direction),key->prepared(request).actual(direction));
        }

        private BuildingSite candidateShape(Request request,Direction direction) {
            var real=actual.get(new Shape(order(request),direction));
            return real!=null?real:shape(request,direction);
        }

        private BuildingSite extensionShape(Request request,Direction direction,boolean project,Consumer<String> diagnostics) {
            if (request.required() || request.role()!=HOUSE)
                return project?candidateShape(request,direction):actual(request,direction);
            var key=new Shape(order(request),direction);
            var real=actual.get(key);
            if (real!=null) return real;
            // All projected directions share the same compiled north site; actual directions do not.
            var source=project && !planar(request)?new Shape(key.order(),Direction.NORTH):key;
            if (unfitOptionalShapes.contains(source)) return null;
            try {
                return project?candidateShape(request,direction):actual(request,direction);
            } catch (PlanValidationException failure) {
                if (!"required_furniture".equals(failure.stage())) throw failure;
                unfitOptionalShapes.add(source);
                var detail="optionalHouseNoFit"+" id="+request.id()+" slot="+request.slot()
                          +" seed="+context(request).resolvedSeed()
                         +" facing="+source.direction().getName()
                         +" stage="+failure.stage()+" reason="+failure.getMessage();
                diagnostics.accept(detail);
                return null;
            }
        }

        private Optional<VillageSkeleton.Plan> verifyDirections(VillageSkeleton.Plan plan) {
            var plots=new ArrayList<VillageSkeleton.Plot>();
            for (var plot:plan.plots()) {
                var request=plot.request();
                if(planar(request)){plots.add(plot);continue;}
                var order=order(request);
                var site=plot.site();
                var key=shapes.entrySet().stream().filter(e->e.getKey().order().equals(order) && e.getValue().outward()==site.outward())
                        .map(Map.Entry::getKey).findFirst().orElseThrow();
                if (key.direction()==Direction.NORTH) { plots.add(plot); continue; }
                var real=actual(request,key.direction());
                var old=shapes.get(key);
                if (real.outward()!=old.outward() || !real.projection().equals(old.projection()) || !real.foundation().equals(old.foundation())
                        || !real.opening().equals(old.opening()) || !real.landing().equals(old.landing()) || !real.approach().equals(old.approach())
                        || !real.obstructions().isEmpty()) {
                    return Optional.empty();
                }
                var before=old.opening().iterator().next(); var after=site.opening().iterator().next();
                var moved=real.translate(after.x()-before.x(),site.groundY()-real.groundY(),after.z()-before.z());
                plots.add(new VillageSkeleton.Plot(plot.request(),moved,plot.bounds(),plot.exit(),plot.access()));
            }
            return Optional.of(new VillageSkeleton.Plan(plan.nodes(),plan.streets(),plots,plan.missing(),plan.removed(),plan.rerouted()));
        }

        private Optional<Published> assemble(VillagePredictor.Result survey,List<Request> wanted,Layout layout,boolean project,
                                              VillageSkeleton.Experiment experiment,Consumer<String> diagnostics) {
            long started=System.nanoTime();
            BiFunction<Request,Direction,BuildingSite> factory=numbered(project?this::shape:this::actual);
            var candidate=switch (layout) {
                case LEGACY -> VillageSkeleton.planRequests(survey,wanted,factory,experiment);
                case ALL_REQUIRED -> VillageSkeleton.growRequests(survey,wanted,factory);
                case CORE -> VillageSkeleton.growCoreRequests(survey,wanted,factory,wanted.size(),ownsChunk);
            };
            if (candidate.isEmpty()) {
                LocateMetrics.layout(System.nanoTime()-started);
                diagnostics.accept("missing=unknown");
                return Optional.empty();
            }
            var plan=candidate.orElseThrow();
            if (!plan.complete()) {
                LocateMetrics.layout(System.nanoTime()-started);
                diagnostics.accept(layout!=Layout.LEGACY && plan.missing().contains(VillageSkeleton.UNBUILDABLE_STREETS)
                        ? "roadIssues=unknown" : "missing="+plan.missing().size());
                return Optional.empty();
            }
            if (project) {
                var checked=verifyDirections(plan);
                if (checked.isEmpty()) {
                    LocateMetrics.layout(System.nanoTime()-started);
                    return assemble(survey,wanted,layout,false,experiment,diagnostics);
                }
                plan=checked.orElseThrow();
            }
            LocateMetrics.layout(System.nanoTime()-started);
            return compile(survey,plan,diagnostics);
        }

        Optional<Published> finishStreets(Published accepted,PredictionGrid.Sampling sampling,Consumer<String> diagnostics){
            var grid=accepted.survey().grid().orElseThrow();var original=accepted.outdoors().works().plan();
            int before=sampling.remainingColumns();
            var high=HighlandRoute.improve(original,grid,sampling::routeColumn,before);
            var smooth=VillageBends.smooth(high,grid,ownsChunk);
            LOG.debug("Village final roads {} localColumns={} highland={} smooth={}",accepted.centerChunk(),
                    before-sampling.remainingColumns(),high!=original,smooth!=high);
            if(smooth==original)return Optional.empty();
            return compile(accepted.survey(),smooth,diagnostics);
        }

        Published schedule(Published plane,java.util.concurrent.Executor executor){
            var works=plane.outdoors().works();var plan=works.plan();
            var task=java.util.concurrent.CompletableFuture.supplyAsync(()->{
                long started=System.nanoTime();
                var finished=detail(plan,works.farmSite().roads());
                var full=VillageWorks.compile(finished,works.farmSite().roads(),style,runtime.blocks(),seed,BlockSpec.of("minecraft:stone"),works.farmSite().grid());
                for(var chunk:full.blocks().chunks())if(!plane.builds(chunk))
                    throw new IllegalStateException("Building exceeds planned chunks: "+chunk);
                var result=new Published(plane.survey(),full.blocks(),plane.grades(),OutdoorPlan.prepare(full,plane.grades()));
                LOG.info("Village detail {} plots={} elapsedMs={}",plane.centerChunk(),finished.plots().size(),(System.nanoTime()-started)/1000000);
                return result;
            },executor);
            task.whenComplete((result,error)->{if(error!=null)LOG.error("Village detail failed at {}",plane.centerChunk(),error);});
            return new Published(plane.survey(),plane.blocks(),plane.grades(),plane.outdoors(),task,plane.buildingChunks());
        }

        static boolean blocksDrape(WorldIntent block,BuildingSite shape,RoadNetwork.Result roads){
            if(!block.owner().startsWith("component.roof_foliage.drape"))return false;
            var p=block.pos();var tile=roads.tiles().get(new com.buildgen.geom.CellSet.Cell(p.x(),p.z()));
            if(tile!=null && p.y()<=tile.blockY()+2)return true;
            return shape.approach().contains(p.x(),p.z()) && p.y()<=shape.groundY()+1;
        }

        private VillageSkeleton.Plan detail(VillageSkeleton.Plan plan,RoadNetwork.Result roads){
            var plots=new ArrayList<VillageSkeleton.Plot>();
            for(var plot:plan.plots()){
                var request=plot.request();
                if(!planar(request)){plots.add(plot);continue;}
                var shape=plot.site();var direction=facing(plot);
                var rendered=planes.get(order(request)).finish(direction,MinecraftLightEmission.RESOLVER,runtime);
                var a=shape.opening().iterator().next();var b=rendered.opening().iterator().next();
                var moved=rendered.translate(a.x()-b.x(),shape.groundY()-rendered.groundY(),a.z()-b.z());
                if(!moved.opening().equals(shape.opening()) || !moved.landing().equals(shape.landing())
                        || moved.outward()!=shape.outward() || !moved.obstructions().isEmpty())
                    throw new PlanValidationException("village_entry","Detail changed entrance of "+request.id());
                var kept=moved.blocks().stream().filter(intent->!blocksDrape(intent,shape,roads)).toList();
                for(var block:kept){
                    var p=block.pos();
                    if(!block.state().equals(BlockSpec.AIR) && shape.approach().contains(p.x(),p.z())
                            && (p.y()==shape.groundY() || p.y()==shape.groundY()+1))
                        throw new PlanValidationException("village_entry","Blocked reserved path of "+request.id()+": "+block);
                }
                var site=new BuildingSite(moved.plan(),kept,shape.foundation(),shape.projection(),shape.groundY(),
                        shape.outward(),shape.opening(),shape.landing(),shape.approach(),List.of(),moved.entities());
                plots.add(new VillageSkeleton.Plot(request,site,plot.bounds(),plot.exit(),plot.access()));
            }
            return new VillageSkeleton.Plan(plan.nodes(),plan.streets(),plots,plan.missing(),plan.removed(),plan.rerouted());
        }

        Optional<Published> compile(VillagePredictor.Result survey,VillageSkeleton.Plan plan,Consumer<String> diagnostics) {
            var grid=survey.grid().orElseThrow();
            long started=System.nanoTime();
            var roads=RoadNetwork.compile(plan,RoadRaster.STANDARD,(x,z)->grid.at(x,z).groundY());
            LocateMetrics.roads(System.nanoTime()-started);
            if (!roads.issues().isEmpty()) {
                LOG.warn("Village trial road conflict: {}",roads.issues().stream().limit(3).toList());
                diagnostics.accept("roadIssues="+roads.issues().size());
                return Optional.empty();
            }
            VillageWorks works;
            try {
                works=VillageWorks.compile(plan,roads,style,runtime.blocks(),seed,BlockSpec.of("minecraft:stone"),grid);
            } catch (PublicSpaces.NoFit failure) {
                if (!independent) LOG.warn("Village trial public space rejected: {}",failure.getMessage());
                diagnostics.accept("publicSpace="+failure.getMessage());
                return Optional.empty();
            }
            var keys=new HashSet<ChunkPos>();
            for(var p:plan.plots())if(planar(p.request())){
                var box=TrialPiece.horizontalBounds(p.site());
                for(int z=box.z0()>>4;z<=(box.z1()-1)>>4;z++)for(int x=box.x0()>>4;x<=(box.x1()-1)>>4;x++)
                    keys.add(new ChunkPos(x,z));
            }
            var grades=works.grade().compile();
            return Optional.of(new Published(survey,works.blocks(),grades,OutdoorPlan.prepare(works,grades),null,Set.copyOf(keys)));
        }
    }

    static Published active(RandomState state) { return ACTIVE.get(state); }
    static void publish(RandomState state,Published plan) { ACTIVE.put(state,plan); }
    static void release(RandomState state) { ACTIVE.remove(state); }

    private static void unload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level && level.dimension()==Level.OVERWORLD)
            release(level.getChunkSource().randomState());
    }

    public static TerrainGrade grade(RandomState state,ChunkAccess chunk) {
        if (!(chunk instanceof ProtoChunk) || chunk.isUpgrading()) return null;
        var plan=ACTIVE.get(state);
        return plan==null?null:plan.grades().get(chunk.getPos());
    }

    public static void afterCarvers(WorldGenContext context,StaticCache2D<GenerationChunkHolder> cache,ChunkAccess chunk) {
        var level=context.level();
        if (level.dimension()!=Level.OVERWORLD || !(chunk instanceof ProtoChunk proto) || proto.isUpgrading()
                || proto.getPersistedStatus()!=ChunkStatus.SURFACE) return;
        var plan=ACTIVE.get(level.getChunkSource().randomState());
        if (plan==null || !plan.builds(proto.getPos())) return;
        var structure=level.registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.STRUCTURE).get(TrialRegistry.KEY);
        applyOriginSlice(level,proto,plan,structure,owner->publishedStartChunk(cache,owner));
    }

    static ChunkAccess publishedStartChunk(StaticCache2D<GenerationChunkHolder> cache,ChunkPos owner) {
        return cache.contains(owner.x,owner.z)?cache.get(owner.x,owner.z).getChunkIfPresentUnchecked(ChunkStatus.STRUCTURE_STARTS):null;
    }

    private static void applyOriginSlice(ServerLevel level,ProtoChunk proto,Published plan,
                            net.minecraft.world.level.levelgen.structure.Structure structure,Function<ChunkPos,ChunkAccess> starts) {
        var pos=proto.getPos();
        var center=plan.centerChunk();
        var central=starts.apply(center);
        var registered=central==null || structure==null ? null : central.getStartForStructure(structure);
        if (registered==null || !registered.isValid() || !registered.getChunkPos().equals(center)) {
            LOG.error("Village trial skipped {}: missing registered structure start at {}",pos,center); return;
        }
        if (pos.equals(center)) LOG.info("Village trial actual start={} pieces={} references={}",center,
                registered.getPieces().size(),proto.getReferencesForStructure(structure).size());
        int changed=applyBlocks(proto,plan,structure,registered,starts);
        if (changed==0) return;
        level.getServer().execute(()->{
            if (ACTIVE.get(level.getChunkSource().randomState())==plan) VillageLedger.get(level).markBuilt(ChunkPos.asLong(0,0),pos);
        });
        LOG.info("Village trial applied {} writes={} before FEATURES",pos,changed);
    }

    static int applyIndependentSlice(ProtoChunk proto,DistrictIndex.Selection selection,
                            net.minecraft.world.level.levelgen.structure.Structure structure,Function<ChunkPos,ChunkAccess> starts) {
        return applyIndependentSlice(proto,selection,structure,starts,false);
    }

    static int applyIndependentSlice(ProtoChunk proto,DistrictIndex.Selection selection,
                            net.minecraft.world.level.levelgen.structure.Structure structure,Function<ChunkPos,ChunkAccess> starts,
                            boolean deferred) {
        var pos=proto.getPos();
        if (selection==null || !selection.isFor(pos) || structure==null || proto.isUpgrading()) return 0;
        if(!selection.plan().builds(pos))return 0;
        var plan=deferred?selection.plan():selection.plan().ready().orElse(null);
        if (plan==null || !plan.builds(pos)) return 0;
        var center=plan.centerChunk();
        if (selection.remote()) {
            // The authorization is for this target only. A remote center is not an available start dependency.
            return applyBlocks(proto,plan,structure,null,owner->owner.equals(center)?null:starts.apply(owner));
        }
        var source=starts.apply(center);
        var registered=source==null?null:source.getStartForStructure(structure);
        if (!PlainsVillages.isIndependentStart(registered,center)) return 0;
        return applyBlocks(proto,plan,structure,registered,starts);
    }

    private static int applyBlocks(ProtoChunk proto,Published plan,net.minecraft.world.level.levelgen.structure.Structure structure,
                                   StructureStart registered,Function<ChunkPos,ChunkAccess> starts) {
        var pos=proto.getPos();
        var center=plan.centerChunk();
        var fitted=plan.outdoors().fit(proto);
        var slice=fitted.blocks().slice(pos);
        if (slice.isEmpty()) return 0;
        var ys=slice.stream().mapToInt(w->w.pos().getY()).summaryStatistics();
        var works=plan.outdoors().works();
        var support=fitted.blocks().planSupports(proto,works);
        for(var e:support.extensions())ys.accept(e.pos().getY());
        // 只查看 CARVERS 已有的 STRUCTURE_STARTS 依赖。二维引用还包括远在地下的矿井。
        for (var ref:proto.getAllReferences().entrySet()) for (long key:ref.getValue()) {
            var owner=new ChunkPos(key);
            var source=starts.apply(owner);
            var start=source==null?null:source.getStartForStructure(ref.getKey());
            if (registered!=null && ref.getKey()==structure && owner.equals(center) && start==registered) continue;
            if (start==null || !start.isValid() || (start.getBoundingBox().maxY()>=ys.getMin()
                    && start.getBoundingBox().minY()<=ys.getMax() && (plan.detail()==null || start.getPieces().stream().anyMatch(piece->{
                        var box=piece.getBoundingBox();
                        return slice.stream().anyMatch(w->box.isInside(w.pos()))
                                || support.extensions().stream().anyMatch(w->box.isInside(w.pos()));
                    })))) {
                LOG.warn("Village trial skipped conflicting slice {} structure owner={}",pos,owner); return 0;
            }
        }
        for (var w:slice) if (proto.getBlockState(w.pos()).hasBlockEntity()) {
            LOG.warn("Village trial skipped occupied slice {} at {}",pos,w.pos()); return 0;
        }
        int changed=fitted.blocks().afterCarvers(proto,support);
        if (changed>0) {
            works.entities().afterCarvers(proto);
        }
        if(proto instanceof RoadSurfaceSlice.Holder holder)for(var w:slice){
            var p=w.pos();
            var tile=works.farmSite().roads().tiles().get(new com.buildgen.geom.CellSet.Cell(p.getX(),p.getZ()));
            if(tile!=null && p.getY()==tile.blockY() && !w.state().isAir() && proto.getBlockState(p)==w.state())
                holder.buildgen$protectRoad(p);
        }
        return changed;
    }
}
