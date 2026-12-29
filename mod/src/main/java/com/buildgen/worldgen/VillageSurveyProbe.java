package com.buildgen.worldgen;

import com.buildgen.BuildGen;
import com.buildgen.worldgen.TerrainSurvey.Sample;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkPyramid;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.status.ChunkStep;
import net.minecraft.world.level.chunk.status.WorldGenContext;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BuiltinStructureSets;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 只读选址诊断。窗口中心是比较任务的归属区块，不是村址；不同窗口的结果不用于落块。 */
public final class VillageSurveyProbe {
    public static final boolean ENABLED = Boolean.getBoolean("buildgen.surveyProbe");
    private static final Logger LOG = LoggerFactory.getLogger(VillageSurveyProbe.class);
    private static final AtomicLong WINDOWS = new AtomicLong();
    private static final AtomicLong INCOMPLETE = new AtomicLong();
    private static final AtomicLong SELECTED = new AtomicLong();
    private static final AtomicLong NANOS = new AtomicLong();
    private static final AttachmentType<SparseSurveyCache> WIDE = AttachmentType.builder(() -> new SparseSurveyCache(128)).build();
    static final AttachmentType<Sample> SNAPSHOT = AttachmentType.<Sample>builder(() -> {
        throw new IllegalStateException("Terrain snapshots must come from the carving stage");
    }).serialize(TerrainSurvey.SNAPSHOT_CODEC).copyHandler((sample, holder, provider) -> sample).build();

    private VillageSurveyProbe() {}

    public static void register(IEventBus modBus) {
        // 即使关闭探针，也应能读取此前由探针写入的附件。
        var types = DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, BuildGen.MODID);
        types.register("carved_terrain_v1", () -> SNAPSHOT);
        types.register("sparse_survey", () -> WIDE);
        types.register(modBus);
        if (ENABLED) {
            NeoForge.EVENT_BUS.addListener(VillageSurveyProbe::onStop);
            NeoForge.EVENT_BUS.addListener(VillageSurveyProbe::onChunkLoad);
            NeoForge.EVENT_BUS.addListener(VillageSurveyProbe::onUnload);
            LOG.info("BuildGen survey probe enabled: FEATURES direct CARVERS radius={}, LIGHT accumulated radius={}",
                    ChunkPyramid.GENERATION_PYRAMID.getStepTo(ChunkStatus.FEATURES).directDependencies().getRadiusOf(ChunkStatus.CARVERS),
                    ChunkPyramid.GENERATION_PYRAMID.getStepTo(ChunkStatus.LIGHT).getAccumulatedRadiusOf(ChunkStatus.CARVERS));
        }
    }

    // 此时尚不能向世界索取邻块。仅消费事件自带区块的冻结附件，包括从磁盘恢复的旧样本。
    private static void onChunkLoad(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD) return;
        var chunk = event.getChunk();
        var pos = chunk.getPos();
        if (!SparseSurveyCache.samples(pos.x, pos.z)) return;
        var sample = chunk.getExistingDataOrNull(SNAPSHOT);
        if (sample == null || sample.x() != pos.getMiddleBlockX() || sample.z() != pos.getMiddleBlockZ()) return;
        var set = level.registryAccess().registryOrThrow(Registries.STRUCTURE_SET).getOptional(BuiltinStructureSets.VILLAGES);
        if (set.isEmpty() || !(set.get().placement() instanceof RandomSpreadStructurePlacement spread)) return;
        var wide = level.getData(WIDE);
        wide.offer(sample, level.getSeed(), s -> eligible(s, set.get(), spread)).ifPresent(result -> {
            var stats = wide.stats();
            if (stats.completed() == 1 || stats.completed() % 64 == 0) LOG.info("BuildGen sparse survey {}", stats);
            if (LOG.isDebugEnabled()) LOG.debug("BuildGen sparse origin={},{} candidate={}", result.minX(), result.minZ(),
                    result.site().map(site -> site.center().x() + "," + site.center().z()).orElse("none"));
        });
    }

    private static void onUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level && level.dimension() == Level.OVERWORLD) {
            var cache = level.getExistingDataOrNull(WIDE);
            if (cache != null) LOG.info("BuildGen sparse survey totals {}", cache.stats());
        }
    }

    private static void onStop(ServerStoppedEvent event) {
        LOG.info("BuildGen survey totals: windows={} incomplete={} selected={} evaluationUs={}",
                WINDOWS.getAndSet(0), INCOMPLETE.getAndSet(0), SELECTED.getAndSet(0), NANOS.getAndSet(0) / 1000);
    }

    public static void capture(WorldGenContext context, ChunkAccess chunk) {
        if (context.level().dimension() == Level.OVERWORLD && chunk instanceof ProtoChunk proto) capture(proto);
    }

    static void capture(ProtoChunk chunk) {
        if (chunk.isUpgrading() || chunk.getPersistedStatus() != ChunkStatus.SURFACE
                || !chunk.hasPrimedHeightmap(Heightmap.Types.WORLD_SURFACE_WG)
                || !chunk.hasPrimedHeightmap(Heightmap.Types.OCEAN_FLOOR_WG)
                || chunk.getExistingDataOrNull(SNAPSHOT) != null) return;
        chunk.setData(SNAPSHOT, TerrainSurvey.captureAfterCarvers(chunk));
    }

    // LIGHT 的 3×3 INITIALIZE_LIGHT 各自依赖 FEATURES 的 3×3 CARVERS。
    // 只读已发布的 5×5 快照，不读取超出 WorldGenRegion 直接依赖的活方块。
    public static void compare(WorldGenContext context, ChunkStep step,
                               StaticCache2D<GenerationChunkHolder> cache, ChunkAccess chunk) {
        if (context.level().dimension() != Level.OVERWORLD || chunk.isUpgrading()
                || step != ChunkPyramid.GENERATION_PYRAMID.getStepTo(ChunkStatus.LIGHT)
                || step.getAccumulatedRadiusOf(ChunkStatus.CARVERS) < 2) return;
        ChunkPos pos = chunk.getPos();
        if (!ownsWindow(pos)) return;
        var set = context.level().registryAccess().registryOrThrow(Registries.STRUCTURE_SET)
                .getOptional(BuiltinStructureSets.VILLAGES);
        if (set.isEmpty() || !(set.get().placement() instanceof RandomSpreadStructurePlacement spread)) {
            LOG.debug("BuildGen survey {}: unsupported village placement", pos);
            return;
        }
        long start = System.nanoTime();
        var result = evaluate(pos, context.level().getSeed(), cache, s -> eligible(s, set.get(), spread));
        NANOS.addAndGet(System.nanoTime() - start);
        if (result.missing() > 0) INCOMPLETE.incrementAndGet();
        if (result.site().isPresent()) SELECTED.incrementAndGet();
        long windows = WINDOWS.incrementAndGet();
        if (windows == 1 || windows % 256 == 0) {
            LOG.info("BuildGen survey windows={} incomplete={} selected={} evaluationUs={}",
                    windows, INCOMPLETE.get(), SELECTED.get(), NANOS.get() / 1000);
        }
        if (LOG.isDebugEnabled()) {
            LOG.debug("BuildGen survey {} missing={} site={}", pos, result.missing(),
                    result.site().map(site -> site.center().x() + "," + site.center().z()
                            + " reachable=" + site.reachable()).orElse("none"));
        }
    }

    static boolean ownsWindow(ChunkPos pos) {
        return Math.floorMod(pos.x, 3) == 0 && Math.floorMod(pos.z, 3) == 0;
    }

    static boolean eligible(Sample sample, StructureSet set, RandomSpreadStructurePlacement spread) {
        int span = spread.spacing() - spread.separation();
        return Math.floorMod(sample.x() >> 4, spread.spacing()) < span
                && Math.floorMod(sample.z() >> 4, spread.spacing()) < span
                && sample.biome().filter(biome -> set.structures().stream()
                        .anyMatch(entry -> entry.structure().value().biomes().contains(biome))).isPresent();
    }

    record Result(int missing, Optional<VillageSurveyRegion.Site> site) {}

    static Result evaluate(ChunkPos pos, long seed, StaticCache2D<GenerationChunkHolder> cache, Predicate<Sample> eligible) {
        var region = new VillageSurveyRegion(pos.x - 2, pos.z - 2, 5, 5);
        for (int z = pos.z - 2; z <= pos.z + 2; z++) {
            for (int x = pos.x - 2; x <= pos.x + 2; x++) {
                if (!cache.contains(x, z)) continue;
                var neighbor = cache.get(x, z).getChunkIfPresentUnchecked(ChunkStatus.CARVERS);
                if (neighbor == null) continue;
                Sample s = neighbor.getExistingDataOrNull(SNAPSHOT);
                if (s != null && s.x() == x * 16 + 8 && s.z() == z * 16 + 8) region.accept(s);
            }
        }
        int missing = region.missing();
        return new Result(missing, missing == 0 ? region.select(seed, 1, 1, eligible) : Optional.empty());
    }
}
