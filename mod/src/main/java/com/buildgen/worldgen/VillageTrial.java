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
    private static final String REVISION="origin-trial-4";
    private static final List<Request> INPUT=List.of(new Request("church",LANDMARK),new Request("garden",PUBLIC),
            new Request("meeting_point",CENTER),new Request("fountain",PUBLIC),new Request("armorer",HOUSE),
            new Request("large_farm",HOUSE),new Request("mason",HOUSE),new Request("small_house",HOUSE),
            new Request("small_house",HOUSE),new Request("small_house",HOUSE));

    private VillageTrial() {}

    public static void register() {
        if (!ENABLED) return;
        NeoForge.EVENT_BUS.addListener(VillageTrial::load);
        NeoForge.EVENT_BUS.addListener(VillageTrial::unload);
    }

    record Published(VillagePredictor.Result survey, VillageBlocks blocks,Map<ChunkPos,TerrainGrade> grades,OutdoorPlan outdoors) {
        net.minecraft.core.BlockPos centerPos() {
            var site=survey.site().orElseThrow().center();
            return new net.minecraft.core.BlockPos(site.x(),site.floorY(),site.z());
        }
        ChunkPos centerChunk() { return new ChunkPos(centerPos()); }
        Set<ChunkPos> workChunks() {
            var keys=new HashSet<>(outdoors.chunks());
            for (var pos:grades.keySet()) if (!blocks.slice(pos).isEmpty()) keys.add(pos);
            return Set.copyOf(keys);
        }
        RectInt influence() {
            var keys=new HashSet<>(grades.keySet());
            keys.addAll(outdoors.chunks());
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
        var grid=survey.grid().orElseThrow();
        var style=new PlainsStyleProfile();
        record Shape(String id,Direction direction) {}
        var shapes=new HashMap<Shape,BuildingSite>();
        var plan=VillageSkeleton.plan(survey,INPUT,(id,d)->shapes.computeIfAbsent(new Shape(id,d),k->{
            var config=BuildingBlueprintRegistry.configFor(id);
            var context=new GenerationContext(id,config.category(),config.styleId(),seed,new GridPos(0,64,0),d,style);
            return BuildingSite.generate(context,MinecraftLightEmission.RESOLVER,runtime);
        })).orElseThrow();
        if (!plan.complete()) return Optional.empty();
        var roads=RoadNetwork.compile(plan,RoadRaster.STANDARD,(x,z)->grid.at(x,z).groundY());
        if (!roads.issues().isEmpty()) {
            LOG.warn("Village trial road conflict: {}",roads.issues().stream().limit(3).toList());
            return Optional.empty();
        }
        var works=VillageWorks.compile(plan,roads,style,runtime.blocks(),seed,BlockSpec.of("minecraft:stone"),grid);
        var grades=works.grade().compile();
        return Optional.of(new Published(survey,works.blocks(),grades,OutdoorPlan.prepare(works,grades)));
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
        if (plan==null || (plan.blocks().slice(proto.getPos()).isEmpty() && !plan.outdoors().chunks().contains(proto.getPos()))) return;
        var structure=level.registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.STRUCTURE).get(TrialRegistry.KEY);
        applySlice(level,cache,proto,plan,structure,true);
    }

    static void applySlice(ServerLevel level,StaticCache2D<GenerationChunkHolder> cache,ProtoChunk proto,Published plan,
                           net.minecraft.world.level.levelgen.structure.Structure structure,boolean originTrial) {
        var pos=proto.getPos();
        var center=plan.centerChunk();
        var central=cache.contains(center.x,center.z)?cache.get(center.x,center.z).getChunkIfPresentUnchecked(ChunkStatus.STRUCTURE_STARTS):null;
        var registered=central==null || structure==null ? null : central.getStartForStructure(structure);
        if (registered==null || !registered.isValid() || !registered.getChunkPos().equals(center)) {
            LOG.error("Village trial skipped {}: missing registered structure start at {}",pos,center); return;
        }
        if (pos.equals(center)) LOG.info("Village trial actual start={} pieces={} references={}",center,
                registered.getPieces().size(),proto.getReferencesForStructure(structure).size());
        var fitted=plan.outdoors().fit(proto);
        var slice=fitted.blocks().slice(pos);
        if (slice.isEmpty()) return;
        var ys=slice.stream().mapToInt(w->w.pos().getY()).summaryStatistics();
        // 只查看 CARVERS 已有的 STRUCTURE_STARTS 依赖。二维引用还包括远在地下的矿井。
        for (var ref:proto.getAllReferences().entrySet()) for (long key:ref.getValue()) {
            var owner=new ChunkPos(key);
            var source=cache.contains(owner.x,owner.z)?cache.get(owner.x,owner.z).getChunkIfPresentUnchecked(ChunkStatus.STRUCTURE_STARTS):null;
            var start=source==null?null:source.getStartForStructure(ref.getKey());
            if (ref.getKey()==structure && owner.equals(center) && start==registered) continue;
            if (start==null || !start.isValid() || (start.getBoundingBox().maxY()>=ys.getMin()
                    && start.getBoundingBox().minY()<=ys.getMax())) {
                LOG.warn("Village trial skipped conflicting slice {} structure owner={}",pos,owner); return;
            }
        }
        for (var w:slice) if (proto.getBlockState(w.pos()).hasBlockEntity()) {
            LOG.warn("Village trial skipped occupied slice {} at {}",pos,w.pos()); return;
        }
        int changed=fitted.blocks().afterCarvers(proto);
        if (originTrial) level.getServer().execute(()->{
            if (ACTIVE.get(level.getChunkSource().randomState())==plan) VillageLedger.get(level).markBuilt(ChunkPos.asLong(0,0),pos);
        });
        if (originTrial) LOG.info("Village trial applied {} writes={} crops={} fixtures={} before FEATURES",pos,changed,
                fitted.fields().stream().mapToInt(f->f.crops().size()).sum(),fitted.fixtures().size());
    }
}
