package com.buildgen.worldgen;

import com.buildgen.BuildGen;
import com.buildgen.config.ConfigLoader;
import com.buildgen.plan.GenerationRuntime;
import com.buildgen.world.MinecraftBlockCatalog;
import java.util.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.status.WorldGenContext;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.structure.*;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.core.HolderLookup;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import org.slf4j.LoggerFactory;

/** 沿用原版结构集的抽签结果，只在发布起点前换入完整的平原方案。 */
public final class PlainsVillages {
    public static final boolean ENABLED=Boolean.getBoolean("buildgen.plainsVillages");
    private static final String REVISION="plains-1";
    private static final Map<RandomState,RandomSpreadStructurePlacement> WORLDS=new java.util.concurrent.ConcurrentHashMap<>();
    private static final org.slf4j.Logger LOG=LoggerFactory.getLogger(PlainsVillages.class);
    private record Binding(VillageTrial.Published plan) {}
    private static final AttachmentType<Binding> LOCAL=AttachmentType.builder(()->new Binding(null)).build();
    private static final class Runtime {
        static final GenerationRuntime INSTANCE=new GenerationRuntime(MinecraftBlockCatalog.INSTANCE,
                ConfigLoader.loadBundledStateMappings(),ConfigLoader.loadBundledColors());
    }
    private PlainsVillages() {}
    public static void register(IEventBus bus) {
        var types=DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES,BuildGen.MODID);
        types.register("plains_generation",()->LOCAL);
        types.register(bus);
        if (ENABLED) {
            NeoForge.EVENT_BUS.addListener(PlainsVillages::load);
            NeoForge.EVENT_BUS.addListener(PlainsVillages::unload);
        }
    }

    private static final class Marker extends SavedData {
        private final String version;
        Marker(String version) { this.version=version; }
        @Override public CompoundTag save(CompoundTag tag,HolderLookup.Provider provider) {
            tag.putString("revision",version); return tag;
        }
    }

    private static void load(LevelEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.dimension()!=Level.OVERWORLD
                || level.getChunkSource().getGenerator().getClass()!=NoiseBasedChunkGenerator.class
                || !level.getServer().getWorldData().worldGenOptions().generateStructures()) return;
        var state=level.getChunkSource().getGeneratorState();
        var set=state.possibleStructureSets().stream().filter(h->h.is(BuiltinStructureSets.VILLAGES))
                .map(h->h.value()).findFirst().orElse(null);
        if (set==null || set.placement().getClass()!=RandomSpreadStructurePlacement.class
                || set.structures().stream().noneMatch(s->s.structure().is(BuiltinStructures.VILLAGE_PLAINS))) return;
        var storage=level.getDataStorage();
        var factory=new SavedData.Factory<>(()->new Marker(REVISION),(tag,lookup)->new Marker(tag.getString("revision")));
        var marker=storage.get(factory,"buildgen_plains");
        if (marker==null && level.getServer().getWorldData().overworldData().isInitialized()) {
            LOG.warn("BuildGen plains refused: initialized world without matching marker"); return;
        }
        if (marker==null) storage.computeIfAbsent(factory,"buildgen_plains").setDirty();
        else if (!REVISION.equals(marker.version)) { LOG.warn("BuildGen plains refused: revision mismatch"); return; }
        var spread=(RandomSpreadStructurePlacement)set.placement();
        WORLDS.put(state.randomState(),spread);
        LOG.info("BuildGen plains enabled spacing={} separation={}",spread.spacing(),spread.separation());
    }

    private static void unload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level && level.dimension()==Level.OVERWORLD)
            WORLDS.remove(level.getChunkSource().randomState());
    }

    private static Structure plains(WorldGenContext context) {
        return context.level().registryAccess().registryOrThrow(Registries.STRUCTURE).get(BuiltinStructures.VILLAGE_PLAINS);
    }

    private static boolean eligible(WorldGenContext context,ChunkAccess chunk) {
        return context.level().dimension()==Level.OVERWORLD && chunk instanceof ProtoChunk && !chunk.isUpgrading()
                && context.generator().getClass()==NoiseBasedChunkGenerator.class
                && WORLDS.containsKey(context.level().getChunkSource().randomState());
    }

    private static Optional<VillageTrial.Published> prepare(WorldGenContext context,Structure structure,ChunkPos pos) {
        var level=context.level();
        try {
            return PlainsPlanner.prepare((NoiseBasedChunkGenerator)context.generator(),level.getChunkSource().randomState(),
                    level,level.getSeed(),pos,structure.biomes()::contains,Runtime.INSTANCE);
        } catch (RuntimeException failure) {
            LOG.error("BuildGen plains planning failed at {}",pos,failure);
            return Optional.empty();
        }
    }

    public static void replace(WorldGenContext context,ChunkAccess chunk) {
        if (!eligible(context,chunk) || chunk.getAllStarts().isEmpty()) return;
        var structure=plains(context);
        if (!(structure instanceof net.minecraft.world.level.levelgen.structure.structures.JigsawStructure)) return;
        var original=chunk.getStartForStructure(structure);
        if (original==null || !original.isValid() || !original.getChunkPos().equals(chunk.getPos())
                || original.getPieces().stream().anyMatch(TrialPiece.class::isInstance)) return;
        var spread=WORLDS.get(context.level().getChunkSource().randomState());
        if (spread==null || !spread.getPotentialStructureChunk(context.level().getSeed(),chunk.getPos().x,chunk.getPos().z).equals(chunk.getPos())) return;
        var proposal=prepare(context,structure,chunk.getPos());
        if (proposal.isEmpty()) { LOG.info("BuildGen plains retained vanilla at {}",chunk.getPos()); return; }
        // 相邻责任格的起点可在两端同时生成，按确定的中垂线划界，避免调度先后造成半座村庄。
        if (!ownsInfluence(spread,context.level().getSeed(),proposal.get())) return;
        var replacement=replaceStart(original,proposal.get(),TrialRegistry.PIECE.get());
        if (replacement==original) return;
        chunk.setStartForStructure(structure,replacement);
        LOG.info("BuildGen plains start={} center={} pieces={}",chunk.getPos(),proposal.get().centerPos(),replacement.getPieces().size());
    }

    static StructureStart replaceStart(StructureStart original,VillageTrial.Published plan,StructurePieceType type) {
        if (!original.isValid() || !original.getChunkPos().equals(plan.centerChunk())) return original;
        var pieces=TrialPiece.pieces(plan,type);
        if (pieces.isEmpty()) return original;
        pieces.getFirst().bind(REVISION,plan);
        return new StructureStart(original.getStructure(),original.getChunkPos(),original.getReferences(),
                new PiecesContainer(new ArrayList<>(pieces)));
    }

    private static VillageTrial.Published restore(WorldGenContext context,StructureStart start,TrialPiece first) {
        if (!REVISION.equals(first.revision())) return null;
        if (first.cached()!=null) return first.cached();
        synchronized(first) {
            if (first.cached()!=null) return first.cached();
            var plan=prepare(context,start.getStructure(),start.getChunkPos()).orElse(null);
            if (plan==null || !matches(start,plan,TrialRegistry.PIECE.get())) {
                LOG.error("BuildGen plains refused incompatible saved plan at {}",start.getChunkPos());
                return null;
            }
            first.bind(REVISION,plan);
            return plan;
        }
    }

    static boolean matches(StructureStart start,VillageTrial.Published plan,StructurePieceType type) {
        var pieces=TrialPiece.pieces(plan,type);
        if (!start.getChunkPos().equals(plan.centerChunk()) || pieces.size()!=start.getPieces().size()) return false;
        for (int i=0;i<pieces.size();i++) if (!(start.getPieces().get(i) instanceof TrialPiece old)
                || !old.kind().equals(pieces.get(i).kind()) || !old.getBoundingBox().equals(pieces.get(i).getBoundingBox())) return false;
        return true;
    }

    static List<ChunkPos> candidates(RandomSpreadStructurePlacement spread,long seed,ChunkPos pos) {
        int size=spread.spacing();
        var result=new ArrayList<ChunkPos>();
        for (int z=Math.floorDiv(pos.z-8,size);z<=Math.floorDiv(pos.z+8,size);z++)
            for (int x=Math.floorDiv(pos.x-8,size);x<=Math.floorDiv(pos.x+8,size);x++) {
                var p=spread.getPotentialStructureChunk(seed,x*size,z*size);
                if (p.getChessboardDistance(pos)<=8) result.add(p);
            }
        return result;
    }

    static boolean ownsInfluence(RandomSpreadStructurePlacement spread,long seed,VillageTrial.Published plan) {
        var center=plan.centerChunk();
        var keys=new HashSet<>(plan.grades().keySet());
        keys.addAll(plan.workChunks());
        for (var pos:keys) for (var other:candidates(spread,seed,pos)) {
            if (other.equals(center)) continue;
            int delta=pos.getChessboardDistance(other)-pos.getChessboardDistance(center);
            if (delta<0 || delta==0 && other.toLong()<center.toLong()) return false;
        }
        return true;
    }

    /** 密度过渡带可能超出结构引用盒，只读原版已经提供的 8 格起点依赖。 */
    public static void bind(WorldGenContext context,StaticCache2D<GenerationChunkHolder> cache,ChunkAccess chunk) {
        if (!eligible(context,chunk) || chunk.getExistingDataOrNull(LOCAL)!=null) return;
        var structure=plains(context);
        if (structure==null) return;
        var pos=chunk.getPos();
        VillageTrial.Published best=null;
        var spread=WORLDS.get(context.level().getChunkSource().randomState());
        if (spread==null) return;
        for (var anchor:candidates(spread,context.level().getSeed(),pos)) {
            int x=anchor.x,z=anchor.z;
            if (!cache.contains(x,z)) continue;
            var source=cache.get(x,z).getChunkIfPresentUnchecked(ChunkStatus.STRUCTURE_STARTS);
            if (source==null) continue;
            var start=source.getStartForStructure(structure);
            if (start==null || !start.isValid() || !(start.getPieces().getFirst() instanceof TrialPiece first)) continue;
            var plan=restore(context,start,first);
            if (plan==null || (!plan.grades().containsKey(pos) && !plan.outdoors().chunks().contains(pos))) continue;
            if (best==null || pos.getChessboardDistance(plan.centerChunk())<pos.getChessboardDistance(best.centerChunk())) best=plan;
        }
        chunk.setData(LOCAL,new Binding(best));
    }

    public static TerrainGrade grade(ChunkAccess chunk) {
        var b=chunk.getExistingDataOrNull(LOCAL);
        return b==null || b.plan()==null ? null : b.plan().grades().get(chunk.getPos());
    }

    public static void afterCarvers(WorldGenContext context,StaticCache2D<GenerationChunkHolder> cache,ChunkAccess chunk) {
        if (!eligible(context,chunk) || chunk.getPersistedStatus()!=ChunkStatus.SURFACE) return;
        bind(context,cache,chunk);
        var binding=chunk.getExistingDataOrNull(LOCAL);
        if (binding==null) return;
        chunk.removeData(LOCAL);
        var plan=binding.plan();
        if (plan==null || (plan.blocks().slice(chunk.getPos()).isEmpty() && !plan.outdoors().chunks().contains(chunk.getPos()))) return;
        VillageTrial.applySlice(context.level(),cache,(ProtoChunk)chunk,plan,plains(context),false);
    }
}
