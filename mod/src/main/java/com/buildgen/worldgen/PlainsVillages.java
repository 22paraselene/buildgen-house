package com.buildgen.worldgen;

import com.buildgen.BuildGen;
import com.buildgen.config.ConfigLoader;
import com.buildgen.plan.GenerationRuntime;
import com.buildgen.seed.SeedResolver;
import com.buildgen.world.MinecraftBlockCatalog;
import com.mojang.serialization.JsonOps;
import java.util.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.function.Predicate;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.status.WorldGenContext;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.structure.*;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.core.HolderLookup;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.common.IOUtilities;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import org.slf4j.LoggerFactory;

/** 独立结构集负责选点，原版平原的生成策略不参与本结构的注册或施工。 */
public final class PlainsVillages {
    public static final boolean ENABLED=Boolean.parseBoolean(System.getProperty("buildgen.plainsVillages",
            Boolean.toString(!Boolean.getBoolean("buildgen.villageTrial"))));
    public static final boolean ROAD_SURFACE=Boolean.parseBoolean(System.getProperty("buildgen.roadSurface",Boolean.toString(ENABLED)));
    static final String REVISION="independent-plains-plane-2";
    private static final String MARKER_NAME="buildgen_plains";
    static String revision() { return REVISION; }
    private static final Set<RandomState> OVERWORLDS=java.util.concurrent.ConcurrentHashMap.newKeySet();
    public static boolean isOverworld(RandomState state) { return OVERWORLDS.contains(state); }
    public static boolean enabled(RandomState state) { return WORLDS.containsKey(state); }
    private static final Map<RandomState,World> WORLDS=new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<RandomState,RoadPublication> ROADS=new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<RandomState,RegionRoads> NETWORKS=new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<RandomState,VillageConstruction> WORK=new java.util.concurrent.ConcurrentHashMap<>();
    static VillageConstruction construction(ServerLevel level){return WORK.get(level.getChunkSource().randomState());}
    public static java.util.concurrent.CompletableFuture<Void> roadDependency(ServerLevel level,ChunkPos pos,int radius){
        if(level.dimension()!=Level.OVERWORLD)return null;
        var network=NETWORKS.get(level.getChunkSource().randomState());
        return network==null?null:network.dependency(pos,radius);
    }
    public static void prioritizeRoads(ServerLevel level,net.minecraft.core.BlockPos pos,net.minecraft.core.Holder<Structure> type){
        prioritizeRoads(level,pos,type,null);
    }
    public static void prioritizeRoads(ServerLevel level,net.minecraft.core.BlockPos pos,net.minecraft.core.Holder<Structure> type,
                                       net.minecraft.server.level.ServerPlayer player){
        if(level.dimension()!=Level.OVERWORLD || !level.getServer().isSameThread())return;
        var network=NETWORKS.get(level.getChunkSource().randomState());
        if(network!=null)network.prioritize(new ChunkPos(pos),type,player==null?null:player.getUUID());
    }
    public static Optional<RoadPublication> roads(RandomState state){
        var network=NETWORKS.get(state);
        return Optional.ofNullable(network==null?ROADS.get(state):network.snapshot());
    }
    static List<com.buildgen.geom.RectInt> mainRoads(RandomState state,ChunkPos anchor){
        var network=NETWORKS.get(state);
        return network==null?List.of():network.reserve(anchor);
    }
    static TerrainSampleCache terrainCache(RandomState state){
        var network=NETWORKS.get(state);
        return network==null?null:network.terrainCache();
    }
    private record World(long seed,NoiseBasedChunkGenerator generator,TrialStructure structure,DistrictIndex index,
                         TrialPlacement spread,RandomSpreadStructurePlacement vanilla,Predicate<ChunkPos> inBounds,
                         java.util.concurrent.ExecutorService details) {}
    private static final org.slf4j.Logger LOG=LoggerFactory.getLogger(PlainsVillages.class);
    private record Binding(DistrictIndex.Selection selection) {}
    private static final AttachmentType<Binding> LOCAL=AttachmentType.builder(()->new Binding(null)).build();
    private static final AttachmentType<ProjectionGuard> PROJECTION=AttachmentType.builder(ProjectionGuard::new)
            .serialize(ProjectionGuard.CODEC).build();
    public static boolean protectedPlot(net.minecraft.server.level.WorldGenRegion region,net.minecraft.core.BlockPos pos){
        if(!ENABLED || region.getLevel().dimension()!=Level.OVERWORLD)return false;
        var chunk=region.getChunk(pos.getX()>>4,pos.getZ()>>4,ChunkStatus.EMPTY,false);
        var mask=chunk==null?null:chunk.getExistingDataOrNull(PROJECTION);
        return mask!=null&&mask.contains(pos);
    }
    private static final ThreadLocal<net.minecraft.server.level.WorldGenRegion> FEATURE=new ThreadLocal<>();
    public static boolean duringFeature(net.minecraft.server.level.WorldGenRegion region,java.util.function.BooleanSupplier place){
        var previous=FEATURE.get();
        if(previous==region)return place.getAsBoolean();
        FEATURE.set(region);
        try{return place.getAsBoolean();}
        finally{if(previous==null)FEATURE.remove();else FEATURE.set(previous);}
    }
    public static boolean protectedVegetation(net.minecraft.server.level.WorldGenRegion region,net.minecraft.core.BlockPos pos,
                                               net.minecraft.world.level.block.state.BlockState state){
        return ENABLED && FEATURE.get()==region && !state.isAir() && ProjectionGuard.vegetation(state) && protectedPlot(region,pos);
    }
    private static final class Runtime {
        static final GenerationRuntime INSTANCE=new GenerationRuntime(MinecraftBlockCatalog.INSTANCE,
                ConfigLoader.loadBundledStateMappings(),ConfigLoader.loadBundledColors());
    }
    private PlainsVillages() {}
    public static void register(IEventBus bus) {
        var types=DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES,BuildGen.MODID);
        types.register("plains_generation",()->LOCAL);
        types.register("plains_projection",()->PROJECTION);
        types.register(bus);
        if (ENABLED || VanillaPlains.DISABLED) {
            NeoForge.EVENT_BUS.addListener(PlainsVillages::load);
            NeoForge.EVENT_BUS.addListener(PlainsVillages::unload);
        }
        if(ENABLED){
            NeoForge.EVENT_BUS.addListener(PlainsVillages::tickRoads);
            NeoForge.EVENT_BUS.addListener(PlainsVillages::stopRoads);
            NeoForge.EVENT_BUS.addListener(VillageConstruction::placed);
            NeoForge.EVENT_BUS.addListener(VillageConstruction::broken);
        }
    }

    static final class Marker extends SavedData {
        private final String version;
        private final String fingerprint;
        private final Border border;
        private final OptionalLong architectureSeed;
        private boolean numbered;
        private long[] roadPair=new long[0];
        private String roadA="",roadB="";
        private CompoundTag network;
        private RegionRoads activeRoads;
        private CompoundTag progress;
        private VillageConstruction activeConstruction;
        private boolean incompatiblePool;
        Marker(String version,String fingerprint,Border border) {
            this(version,fingerprint,border,OptionalLong.empty());
        }
        Marker(String version,String fingerprint,Border border,OptionalLong architectureSeed) {
            this.version=version; this.fingerprint=fingerprint; this.border=border; this.architectureSeed=architectureSeed;
        }
        Marker(CompoundTag tag) {
            this(tag.getString("revision"),tag.getString("worldgen"),new Border(tag.getDouble("minX"),tag.getDouble("maxX"),
                    tag.getDouble("minZ"),tag.getDouble("maxZ")),readArchitectureSeed(tag));
            incompatiblePool=tag.contains("poolFormat") || tag.contains("buildingDraws");
            if(tag.contains("construction")){
                if(!tag.contains("construction",Tag.TAG_COMPOUND))throw new IllegalArgumentException("Invalid construction data");
                progress=tag.getCompound("construction").copy();
            }
            if(tag.contains("placementVersion")){
                if(tag.getInt("placementVersion")!=1)throw new IllegalArgumentException("Unsupported placement seed version");
                numbered=true;
            }
            if(tag.getInt("roadVersion")==1)roadPair=tag.getLongArray("roadPair");
            if(tag.getInt("roadVersion")==3 && tag.contains("roads",Tag.TAG_COMPOUND))network=tag.getCompound("roads").copy();
            if(tag.getInt("roadVersion")==2){
                roadA=tag.getString("roadA");roadB=tag.getString("roadB");
                if(!roadA.isEmpty()&&!roadB.isEmpty())roadPair=tag.getLongArray("roadPair");
            }
        }
        private static OptionalLong readArchitectureSeed(CompoundTag tag) {
            if (!REVISION.equals(tag.getString("revision"))) return OptionalLong.empty();
            for (String coordinate : List.of("minX","maxX","minZ","maxZ")) {
                if (!tag.contains(coordinate,Tag.TAG_DOUBLE) || !Double.isFinite(tag.getDouble(coordinate))) {
                    throw new IllegalArgumentException("missing or invalid plane border coordinate: "+coordinate);
                }
            }
            if (!tag.contains("architectureSeed",Tag.TAG_LONG) || !tag.contains("architectureSeedCheck",Tag.TAG_LONG)) {
                throw new IllegalArgumentException("missing or invalid plane architecture seed");
            }
            long seed=tag.getLong("architectureSeed");
            if (tag.getLong("architectureSeedCheck")!=seedCheck(seed,tag.getString("worldgen"),tag.contains("placementVersion"))) {
                throw new IllegalArgumentException("plane architecture seed check mismatch");
            }
            return OptionalLong.of(seed);
        }
        private static long seedCheck(long seed,String fingerprint,boolean numbered) {
            return SeedResolver.derive(seed,"buildgen/plains/architecture-marker/"+(numbered?"placement-1/":"")+fingerprint);
        }
        OptionalLong architectureSeed() { return architectureSeed; }
        boolean matches(String revision,String expectedFingerprint) {
            return !incompatiblePool && revision.equals(version) && expectedFingerprint.equals(fingerprint) && border.valid();
        }
        @Override public CompoundTag save(CompoundTag tag,HolderLookup.Provider provider) {
            tag.putString("revision",version);
            tag.putString("worldgen",fingerprint);
            if(activeConstruction!=null)tag.put("construction",activeConstruction.snapshot());
            else if(progress!=null)tag.put("construction",progress.copy());
            if(numbered)tag.putInt("placementVersion",1);
            tag.putDouble("minX",border.minX()); tag.putDouble("maxX",border.maxX());
            tag.putDouble("minZ",border.minZ()); tag.putDouble("maxZ",border.maxZ());
            if(network!=null){
                var saved=activeRoads==null?network.copy():activeRoads.savedSnapshot();
                tag.putInt("roadVersion",3);tag.put("roads",saved);
            }
            if(roadPair.length==2){
                tag.putInt("roadVersion",roadA.isEmpty()?1:2);tag.putLongArray("roadPair",roadPair);
                if(!roadA.isEmpty()){tag.putString("roadA",roadA);tag.putString("roadB",roadB);}
            }
            if (architectureSeed.isPresent()) {
                long seed=architectureSeed.getAsLong();
                tag.putLong("architectureSeed",seed);
                tag.putLong("architectureSeedCheck",seedCheck(seed,fingerprint,numbered));
            }
            return tag;
        }
    }

    record Border(double minX,double maxX,double minZ,double maxZ) {
        static Border initial(ServerLevel level) {
            // LevelEvent.Load precedes applying saved border settings to the live border.
            var settings=level.getServer().getWorldData().overworldData().getWorldBorder();
            double radius=Math.min(settings.getSizeLerpTime()>0?settings.getSizeLerpTarget():settings.getSize(),settings.getSize())/2;
            double limit=level.getServer().getAbsoluteMaxWorldSize();
            return new Border(Math.clamp(settings.getCenterX()-radius,-limit,limit),Math.clamp(settings.getCenterX()+radius,-limit,limit),
                    Math.clamp(settings.getCenterZ()-radius,-limit,limit),Math.clamp(settings.getCenterZ()+radius,-limit,limit));
        }
        boolean valid() { return minX<maxX && minZ<maxZ; }
        boolean contains(ChunkPos pos) {
            return pos.getMinBlockX()>=minX && pos.getMaxBlockX()<maxX && pos.getMinBlockZ()>=minZ && pos.getMaxBlockZ()<maxZ;
        }
    }

    static Marker loadPlaneMarker(Path path,boolean initialized,String fingerprint,Border border,
                                     HolderLookup.Provider registries) throws IOException {
        return loadPlaneMarker(path,initialized,fingerprint,border,registries,0L);
    }
    static Marker loadPlaneMarker(Path path,boolean initialized,String fingerprint,Border border,
                                      HolderLookup.Provider registries,long worldSeed) throws IOException {
        return loadPlaneMarker(path,initialized,fingerprint,border,registries,worldSeed,null);
    }
    static Marker loadPlaneMarker(Path path,boolean initialized,String fingerprint,Border border,
                                      HolderLookup.Provider registries,long worldSeed,String previous) throws IOException {
        if (Files.notExists(path,LinkOption.NOFOLLOW_LINKS)) {
            if (initialized || !border.valid()) throw new IOException("initialized world without plane marker or invalid border");
            Files.createDirectories(path.toAbsolutePath().getParent());
            var fresh=new Marker(REVISION,fingerprint,border,OptionalLong.of(worldSeed));
            fresh.numbered=true;
            var root=new CompoundTag();
            root.put("data",fresh.save(new CompoundTag(),registries));
            NbtUtils.addCurrentDataVersion(root);
            // SavedData's asynchronous save cannot gate the first structure start.
            IOUtilities.writeNbtCompressed(root,path);
        }
        if (!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)) throw new IOException("plane marker is not a regular file");
        var root=NbtIo.readCompressed(path,NbtAccounter.create(64L << 20));
        if (!root.contains("data",Tag.TAG_COMPOUND)) throw new IOException("missing plane marker data");
        if(!REVISION.equals(root.getCompound("data").getString("revision")))throw new IOException("plane revision mismatch");
        var marker=new Marker(root.getCompound("data"));
        if (!marker.matches(REVISION,fingerprint) && (previous==null || !marker.matches(REVISION,previous)))
            throw new IOException("plane revision or generation settings mismatch");
        if(marker.numbered && marker.architectureSeed().orElseThrow()!=worldSeed)throw new IOException("placement world seed mismatch");
        return marker;
    }

    private static void load(LevelEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.dimension()!=Level.OVERWORLD) return;
        OVERWORLDS.add(level.getChunkSource().randomState());
        LOG.info("BuildGen plains settings: independent={} disableVanillaPlains={}",ENABLED,VanillaPlains.DISABLED);
        if (!ENABLED || !(level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator generator)
                || generator.getClass()!=NoiseBasedChunkGenerator.class
                || !level.getServer().getWorldData().worldGenOptions().generateStructures()) return;
        var state=level.getChunkSource().getGeneratorState();
        var structures=level.registryAccess().registryOrThrow(Registries.STRUCTURE);
        var registered=structures.get(TrialRegistry.KEY);
        if (!(registered instanceof TrialStructure structure) || eligibleSpread(state,structure)==null) {
            LOG.warn("BuildGen plains refused: independent structure or unique structure set is unavailable"); return;
        }
        var vanillaSet=state.possibleStructureSets().stream().filter(h->h.is(BuiltinStructureSets.VILLAGES))
                .map(h->h.value()).findFirst().orElse(null);
        if (vanillaSet!=null && vanillaSet.placement().getClass()!=RandomSpreadStructurePlacement.class) {
            LOG.warn("BuildGen plains refused: vanilla village placement is not comparable random spread"); return;
        }
        var vanilla=vanillaSet==null?null:(RandomSpreadStructurePlacement)vanillaSet.placement();
        String fingerprint,previous;
        var oldProgram=VillageProgram.previousPlains(VillageTrial.INPUT);
        try {
            fingerprint=fingerprint(level,state,generator,structure,VillageTrial.INPUT);
            previous=oldProgram.isEmpty()?null:fingerprint(level,state,generator,structure,oldProgram);
        }
        catch (RuntimeException failure) {
            LOG.error("BuildGen plains refused: cannot identify effective generation settings",failure); return;
        }
        var storage=level.getDataStorage();
        boolean initialized=level.getServer().getWorldData().overworldData().isInitialized();
        var path=level.getServer().getWorldPath(LevelResource.ROOT).resolve("data").resolve(MARKER_NAME+".dat");
        boolean fresh=Files.notExists(path,LinkOption.NOFOLLOW_LINKS);
        Marker marker;
        try {marker=loadPlaneMarker(path,initialized,fingerprint,Border.initial(level),level.registryAccess(),level.getSeed(),previous);}
        catch(IOException | RuntimeException failure){
            LOG.error("BuildGen plains refused: incompatible or unwritable plane marker",failure);return;
        }
        storage.set(MARKER_NAME,marker);
        var program=marker.fingerprint.equals(fingerprint)?VillageTrial.INPUT:oldProgram;
        if (!activate(state,generator,level,structure,vanilla,marker.border::contains,marker.architectureSeed(),marker.numbered,program)) return;
        if(marker.numbered && program==VillageTrial.INPUT){
            try {
                var world=WORLDS.get(state.randomState());
                var work=new VillageConstruction(level,world.index(),world.structure(),marker::setDirty,marker.progress);
                marker.activeConstruction=work;
                WORK.put(state.randomState(),work);
            } catch (RuntimeException failure) {
                LOG.error("BuildGen plains refused: invalid saved construction ledger",failure);
                release(state.randomState());
                return;
            }
        }
        LOG.info("BuildGen building seeds: {}",marker.numbered?"world + anchor + placement":"saved legacy architecture seed");
        if(ROAD_SURFACE && (fresh || marker.network!=null || marker.roadPair.length==2)){
            try {prepareRoads(level,marker,fresh);} catch(RuntimeException failure){
                LOG.error("BuildGen could not initialize the regional road network",failure);
            }
        }
        if (fresh) marker.setDirty();
        LOG.info("BuildGen independent plains enabled revision={}",revision());
    }

    /** Restore saved geometry before dispatch. Legacy pair-only saves never discover extra connections. */
    private static void prepareRoads(ServerLevel level,Marker marker,boolean fresh){
        var random=level.getChunkSource().randomState();var world=WORLDS.get(random);
        if(fresh || marker.network!=null){
            var index=new VillageRoadIndex(level,marker.border::contains,world.index()::plan);
            var network=new RegionRoads(level,index,marker.border::contains,revision(),tag->{marker.network=tag;marker.setDirty();},marker::setDirty);
            network.start(marker.network);
            marker.activeRoads=network;
            NETWORKS.put(random,network);
            return;
        }
        if(!marker.roadA.isEmpty()){
            var discovery=new VillageRoadIndex(level,marker.border::contains,world.index()::plan);
            var pair=discovery.select(marker.roadPair,marker.roadA,marker.roadB);
            if(pair.isEmpty()){LOG.info("BuildGen roads: no eligible tagged pair");return;}
            var a=pair.getFirst();var b=pair.getLast();
            var own=a.own()!=null?a.own():b.own();
            var style=new com.buildgen.style.PlainsStyleProfile();
            var palette=own==null?com.buildgen.style.MaterialResolver.resolve(style,Runtime.INSTANCE.blocks(),world.seed()):own.outdoors().works().palette();
            var material=own==null?RoadPalette.resolve(style,Runtime.INSTANCE.blocks(),world.seed(),palette):own.outdoors().works().materials();
            var edge=LegacyRoadPairs.tagged(level.dimension().location()+":"+world.seed(),revision()+"/2",a,b,material,palette,world.seed(),
                    marker.border::contains,(x,z)->TerrainSurvey.predict(world.generator(),random,level,x,z),discovery.protect(a,b));
            LOG.info("BuildGen roads: {} {} -> {} {} published={} restored={}",a.id(),a.anchor(),b.id(),b.anchor(),edge.isPresent(),!fresh);
            if(edge.isPresent()){
                marker.roadPair=new long[]{a.anchor().toLong(),b.anchor().toLong()};marker.roadA=a.id();marker.roadB=b.id();
                ROADS.put(random,edge.get());
            }
            return;
        }
        // Version 1 only stored two BuildGen anchors. Rebuild them with the original endpoint ordering.
        var selected=new ArrayList<VillageTrial.Published>();
        for(long key:marker.roadPair){
            var anchor=new ChunkPos(key);if(!marker.border.contains(anchor))return;
            world.index().plan(anchor).ifPresent(selected::add);
        }
        if(selected.size()!=2){LOG.info("BuildGen roads: no pair in initial window");return;}
        var a=selected.getFirst();var b=selected.getLast();var works=a.outdoors().works();
        var protect=new ArrayList<com.buildgen.geom.RectInt>();
        var center=new ChunkPos((a.centerChunk().x+b.centerChunk().x)>>1,(a.centerChunk().z+b.centerChunk().z)>>1);
        for(var placement:new RandomSpreadStructurePlacement[]{world.spread(),world.vanilla()}){
            if(placement==null)continue;
            for(var other:DistrictIndex.candidates(placement,world.seed(),center,96)){
                if(placement==world.spread() && (other.equals(a.centerChunk()) || other.equals(b.centerChunk())))continue;
                int range=placement==world.spread()?PlainsPlanner.WORK_RADIUS:PlainsPlanner.REFERENCE_RADIUS;
                protect.add(new com.buildgen.geom.RectInt(other.getMinBlockX(),other.getMaxBlockX()+1,
                        other.getMinBlockZ(),other.getMaxBlockZ()+1).expand(range*16));
            }
        }
        var pub=LegacyRoadPairs.plan(level.dimension().location()+":"+world.seed(),revision()+"/1",a,b,
                works.materials(),works.palette(),world.seed(),marker.border::contains,
                (x,z)->TerrainSurvey.predict(world.generator(),random,level,x,z),protect);
        if(pub.isEmpty()){LOG.info("BuildGen roads: rejected {} -> {}",a.centerChunk(),b.centerChunk());return;}
        marker.roadPair=new long[]{a.centerChunk().toLong(),b.centerChunk().toLong()};
        ROADS.put(random,pub.orElseThrow());
        LOG.info("BuildGen roads: {} -> {} chunks={} restored={}",a.centerChunk(),b.centerChunk(),pub.get().chunks().size(),!fresh);
    }

    private static TrialPlacement eligibleSpread(ChunkGeneratorStructureState state,TrialStructure structure) {
        var containing=state.possibleStructureSets().stream().filter(h->h.value().structures().stream()
                .anyMatch(s->s.structure().value()==structure || s.structure().is(TrialRegistry.KEY))).toList();
        if (structure.terrainAdaptation()!=TerrainAdjustment.NONE || containing.size()!=1) return null;
        var h=containing.getFirst();
        var set=h.value();
        if (!h.is(TrialRegistry.SET) || set.structures().size()!=1 || set.structures().getFirst().structure().value()!=structure
                || !(set.placement() instanceof TrialPlacement spread)) return null;
        return spread;
    }

    private static String fingerprint(ServerLevel level,ChunkGeneratorStructureState state,NoiseBasedChunkGenerator generator,
                                      TrialStructure structure,List<VillageSkeleton.Request> program) {
        var ops=RegistryOps.create(JsonOps.INSTANCE,level.registryAccess());
        var sets=state.possibleStructureSets().stream().map(h->
                h.unwrapKey().orElseThrow().location()+":"+StructurePlacement.CODEC.encodeStart(ops,h.value().placement()).getOrThrow())
                .sorted().toList();
        var biomes=structure.biomes().stream().map(h->h.unwrapKey().orElseThrow().location().toString()).sorted().toList();
        var gen=net.minecraft.world.level.chunk.ChunkGenerator.CODEC.encodeStart(ops,generator).getOrThrow();
        var requests=VillageOrders.assign(program);
        return state.getLevelSeed()+"\n"+sets+"\n"+biomes+"\n"+gen+"\n"+requests+"\n"+VillageTrial.INPUT.courtSignature()
                +"\nplane="+com.buildgen.plan.HouseGenerator.GENERATOR_VERSION;
    }

    static boolean activate(ChunkGeneratorStructureState state,NoiseBasedChunkGenerator generator,LevelHeightAccessor height,
                            TrialStructure structure,RandomSpreadStructurePlacement vanilla,Predicate<ChunkPos> inBounds) {
        return activate(state,generator,height,structure,vanilla,inBounds,OptionalLong.empty(),false,VillageTrial.INPUT);
    }

    private static boolean activate(ChunkGeneratorStructureState state,NoiseBasedChunkGenerator generator,LevelHeightAccessor height,
                            TrialStructure structure,RandomSpreadStructurePlacement vanilla,Predicate<ChunkPos> inBounds,
                            OptionalLong architectureSeed,boolean numbered,List<VillageSkeleton.Request> program) {
        var spread=eligibleSpread(state,structure);
        if (spread==null || generator.getClass()!=NoiseBasedChunkGenerator.class) return false;
        long seed=state.getLevelSeed();
        var bounds=LevelHeightAccessor.create(height.getMinBuildHeight(),height.getHeight());
        var details=architectureSeed.isPresent()?java.util.concurrent.Executors.newFixedThreadPool(2,
                 Thread.ofPlatform().daemon().name("BuildGen-detail-",0).factory()):null;
        var runtime=details==null?Runtime.INSTANCE:VillageMaterials.freeze(Runtime.INSTANCE);
        var villages=state.possibleStructureSets().stream().filter(h->h.is(BuiltinStructureSets.VILLAGES))
                .map(h->h.value()).findFirst().orElse(null);
        var templates=height instanceof ServerLevel server?server.getServer().getStructureManager():null;
        var registries=height instanceof ServerLevel server?server.registryAccess():null;
        var index=new DistrictIndex(seed,spread,vanilla,anchor->{
            var exclusions=new ArrayList<com.buildgen.geom.RectInt>();
            if(numbered && program==VillageTrial.INPUT && vanilla!=null && villages!=null && templates!=null){
                for(var other:DistrictIndex.candidates(vanilla,seed,anchor,PlainsPlanner.WORK_RADIUS+PlainsPlanner.REFERENCE_RADIUS)){
                    if(!vanilla.isStructureChunk(state,other.x,other.z))continue;
                    for(var entry:villages.structures()){
                        var holder=entry.structure();if(VanillaPlains.suppresses(true,holder))continue;
                        var neighbor=holder.value();
                        var start=neighbor.generate(registries,generator,generator.getBiomeSource(),state.randomState(),templates,
                                seed,other,0,bounds,neighbor.biomes()::contains);
                        if(!start.isValid())continue;
                        TaggedVillage.footprint(start).ifPresent(tag->exclusions.addAll(tag.protectedAreas()));
                        break;
                    }
                }
            }
            return prepare(state,generator,bounds,structure,spread,inBounds,anchor,details,architectureSeed.orElse(seed),runtime,numbered,program,List.copyOf(exclusions));
        });
        var previous=WORLDS.put(state.randomState(),new World(seed,generator,structure,index,spread,vanilla,inBounds,details));
        closeDetails(previous);
        return true;
    }

    static void release(RandomState state) {
        var work=WORK.remove(state);if(work!=null)work.close();
        var network=NETWORKS.remove(state);if(network!=null)network.close();
        ROADS.remove(state);
        closeDetails(WORLDS.remove(state));
        OVERWORLDS.remove(state);
    }

    private static void closeDetails(World world) {
        if(world!=null && world.details()!=null)world.details().shutdownNow();
    }

    private static void tickRoads(ServerTickEvent.Post event){
        var level=event.getServer().overworld();if(level==null)return;
        var network=NETWORKS.get(level.getChunkSource().randomState());
        if(network!=null)network.tick();
        var work=construction(level);if(work!=null)work.tick(network);
    }

    private static void stopRoads(ServerStoppingEvent event){
        var level=event.getServer().overworld();if(level==null)return;
        var network=NETWORKS.get(level.getChunkSource().randomState());
        if(network!=null)network.stopScheduling();
        var work=construction(level);if(work!=null)work.close();
    }

    private static void unload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level && level.dimension()==Level.OVERWORLD) {
            release(level.getChunkSource().randomState());
        }
    }

    private static World worldFor(WorldGenContext context,ChunkAccess chunk) {
        var level=context.level();
        if (level.dimension()!=Level.OVERWORLD || !(chunk instanceof ProtoChunk) || chunk.isUpgrading()
                || !level.getWorldBorder().isWithinBounds(chunk.getPos())) return null;
        var world=WORLDS.get(level.getChunkSource().randomState());
        return world!=null && world.generator()==context.generator()?world:null;
    }

    private static Optional<VillageTrial.Published> prepare(ChunkGeneratorStructureState state,NoiseBasedChunkGenerator generator,
            LevelHeightAccessor height, TrialStructure structure,TrialPlacement spread,Predicate<ChunkPos> inBounds,ChunkPos anchor,
             java.util.concurrent.Executor details,long architectureSeed,GenerationRuntime runtime,boolean numbered,List<VillageSkeleton.Request> program,
             List<com.buildgen.geom.RectInt> exclusions) {
        try {
            if (!inBounds.test(anchor) || !spread.isStructureChunk(state,anchor.x,anchor.z)) return Optional.empty();
            return PlainsPlanner.prepare(generator,state.randomState(),height,state.getLevelSeed(),anchor,
                    structure.biomes()::contains,runtime,p->ownsInfluence(spread,state.getLevelSeed(),p)
                            && p.grades().keySet().stream().allMatch(inBounds) && p.workChunks().stream().allMatch(inBounds)
                            && p.blocks().chunks().stream().filter(c->c.getChessboardDistance(anchor)<=PlainsPlanner.REFERENCE_RADIUS)
                             .anyMatch(c->p.blocks().slice(c).stream().anyMatch(w->!w.state().isAir())),
                       pos->inBounds.test(pos) && anchor.equals(DistrictIndex.owner(spread,state.getLevelSeed(),pos)),
                        details,architectureSeed,numbered,program,exclusions);
        } catch (RuntimeException failure) {
            LocateMetrics.uncertain();
            LOG.error("BuildGen independent plains planning failed at {}",anchor,failure);
            return Optional.empty();
        }
    }

    static Optional<VillageTrial.Published> independent(Structure.GenerationContext context,Structure structure) {
        var world=WORLDS.get(context.randomState());
        if (world==null || world.generator()!=context.chunkGenerator() || world.structure()!=structure || context.seed()!=world.seed()) return Optional.empty();
        return world.index().plan(context.chunkPos());
    }

    static boolean isIndependentStart(StructureStart start,ChunkPos anchor) {
        return start!=null && start.isValid() && start.getChunkPos().equals(anchor)
                && start.getPieces().getFirst() instanceof TrialPiece first && revision().equals(first.revision());
    }

    private static VillageTrial.Published registeredPlan(World world,StaticCache2D<GenerationChunkHolder> cache,ChunkPos anchor) {
        var source=VillageTrial.publishedStartChunk(cache,anchor);
        var start=source==null?null:source.getStartForStructure(world.structure());
        if (!isIndependentStart(start,anchor)) return null;
        var plan=world.index().plan(anchor).orElse(null);
        var first=(TrialPiece)start.getPieces().getFirst();
        if (plan==null || !first.verified() && !matches(start,plan,TrialRegistry.PIECE.get())) {
            LOG.error("BuildGen plains refused incompatible saved plan at {}",anchor);
            return null;
        }
        first.verify();
        return plan;
    }

    static boolean matches(StructureStart start,VillageTrial.Published plan,StructurePieceType type) {
        var pieces=TrialStructure.independentPieces(plan,type);
        if (!start.getChunkPos().equals(plan.centerChunk()) || pieces.size()!=start.getPieces().size()) return false;
        for (int i=0;i<pieces.size();i++) if (!(start.getPieces().get(i) instanceof TrialPiece old)
                || !old.kind().equals(pieces.get(i).kind()) || !old.getBoundingBox().equals(pieces.get(i).getBoundingBox())) return false;
        return true;
    }

    static List<ChunkPos> candidates(RandomSpreadStructurePlacement spread,long seed,ChunkPos pos) {
        return DistrictIndex.candidates(spread,seed,pos,PlainsPlanner.REFERENCE_RADIUS);
    }

    static boolean ownsInfluence(RandomSpreadStructurePlacement spread,long seed,VillageTrial.Published plan) {
        var center=plan.centerChunk();
        var keys=new HashSet<>(plan.grades().keySet());
        keys.addAll(plan.workChunks());
        return keys.stream().allMatch(pos->center.equals(DistrictIndex.owner(spread,seed,pos)));
    }

    /** 近端读取原版已提供的起点；远端只用固定资格和种子反查。 */
    public static void bind(WorldGenContext context,StaticCache2D<GenerationChunkHolder> cache,ChunkAccess chunk) {
        var world=worldFor(context,chunk);
        if (world==null || chunk.getExistingDataOrNull(LOCAL)!=null) return;
        var selection=world.index().select(chunk.getPos(),anchor->registeredPlan(world,cache,anchor));
        var state=context.level().getChunkSource().randomState();
        if(selection!=null && WORK.containsKey(state)){
            var mask=ProjectionGuard.slice(chunk.getPos(),selection.plan().outdoors().works().plan());
            if(mask!=null)chunk.setData(PROJECTION,mask);
        }
        var network=NETWORKS.get(state);
        var roads=network==null?ROADS.get(state):network.bind(chunk.getPos());
        if(roads!=null)roads.slice(chunk.getPos()).ifPresent(slice->{
            if(chunk instanceof RoadSurfaceSlice.Holder holder)holder.buildgen$setRoadSurface(slice.surface());
            var guard=slice.outpost().guard();
            if(guard!=null){
                var existing=chunk.getExistingDataOrNull(PROJECTION);
                if(existing!=null){var combined=existing.copy();combined.merge(guard);chunk.setData(PROJECTION,combined);}
                else chunk.setData(PROJECTION,guard.copy());
            }
        });
        chunk.setData(LOCAL,new Binding(selection));
    }

    public static TerrainGrade grade(ChunkAccess chunk) {
        var b=chunk.getExistingDataOrNull(LOCAL);
        return b==null || b.selection()==null ? null : b.selection().grade();
    }

    public static TerrainGrade combinedGrade(ChunkAccess chunk,TerrainGrade village,RoadSurfaceSlice road){
        if(village==null || village==road.grade())return road.grade();
        return TerrainGrade.join(chunk.getPos(),village,road.grade(),road.openColumns());
    }

    /** Surface runs before the final authorization at CARVERS. Decline early paving if other starts may interfere. */
    public static void bindSurface(WorldGenContext context,StaticCache2D<GenerationChunkHolder> cache,ChunkAccess chunk) {
        bind(context,cache,chunk);
        var binding=chunk.getExistingDataOrNull(LOCAL);
        if(binding==null || binding.selection()==null || chunk.isUpgrading()
                || !(chunk instanceof RoadSurfaceSlice.Holder holder)) return;
        var selection=binding.selection();var plan=selection.plan();var pos=chunk.getPos();
        if(!selection.isFor(pos) || plan.blocks().slice(pos).isEmpty()) return;
        var world=worldFor(context,chunk);if(world==null) return;
        var center=plan.centerChunk();
        if(!selection.remote()) {
            var source=VillageTrial.publishedStartChunk(cache,center);
            if(source==null || !isIndependentStart(source.getStartForStructure(world.structure()),center))return;
        }
        for(var ref:chunk.getAllReferences().entrySet()) for(long key:ref.getValue())
            if(ref.getKey()!=world.structure() || key!=center.toLong())return;
        for(var write:plan.blocks().slice(pos)) if(chunk.getBlockState(write.pos()).hasBlockEntity())return;
        var village=RoadSurfaceSlice.village(pos,selection.grade(),plan.outdoors().works());
        var road=holder.buildgen$roadSurface();
        if(village!=null)holder.buildgen$setRoadSurface(road==null?village:road.withVillage(village,road.grade()));
    }

    public static java.util.concurrent.CompletableFuture<?> awaitBuildings(WorldGenContext context,
            StaticCache2D<GenerationChunkHolder> cache,ChunkPos center,int radius){
        if(!ENABLED || context.level().dimension()!=Level.OVERWORLD)return null;
        if(construction(context.level())!=null)return null;
        var world=WORLDS.get(context.level().getChunkSource().randomState());
        if(world==null || world.generator()!=context.generator())return null;
        // Read-only inspection on worldgenMailbox: never mutate AttachmentHolder on neighbor chunks
        // because another worker may concurrently run afterCarvers/removeData on that chunk.
        for(int z=center.z-radius;z<=center.z+radius;z++)for(int x=center.x-radius;x<=center.x+radius;x++){
            var chunk=cache.get(x,z).getChunkIfPresentUnchecked(ChunkStatus.SURFACE);
            if(chunk==null || chunk.getPersistedStatus()!=ChunkStatus.SURFACE || chunk.isUpgrading()
                    || !context.level().getWorldBorder().isWithinBounds(chunk.getPos()))continue;
            var selection=world.index().select(chunk.getPos(),anchor->registeredPlan(world,cache,anchor));
            if(selection==null)continue;
            var plan=selection.plan();var future=plan.dependency(chunk.getPos());
            if(future!=null){
                LOG.debug("Village dependency before CARVERS {} at {}",plan.centerChunk(),chunk.getPos());
                return future;
            }
        }
        return null;
    }

    public static void afterCarvers(WorldGenContext context,StaticCache2D<GenerationChunkHolder> cache,ChunkAccess chunk) {
        var world=worldFor(context,chunk);
        if (world==null || chunk.getPersistedStatus()!=ChunkStatus.SURFACE) return;
        bind(context,cache,chunk);
        var binding=chunk.getExistingDataOrNull(LOCAL);
        if (binding==null) return;
        chunk.removeData(LOCAL);
        try {
            if(ROAD_SURFACE && chunk instanceof RoadSurfaceSlice.Holder holder
                    && holder.buildgen$roadSurface()!=null)
                holder.buildgen$roadSurface().protect((ProtoChunk)chunk);
            var roads=roads(context.level().getChunkSource().randomState()).orElse(null);
            if(roads!=null)roads.slice(chunk.getPos()).ifPresent(slice->RuntimeRoads.build((ProtoChunk)chunk,slice));
            var work=construction(context.level());
            var selection=binding.selection();
            int applied=VillageTrial.applyIndependentSlice((ProtoChunk)chunk,selection,world.structure(),owner->VillageTrial.publishedStartChunk(cache,owner),work!=null);
            if(applied>0 && work!=null && selection!=null && !selection.remote() && selection.isFor(selection.plan().centerChunk()))
                work.discovered(selection.plan().centerChunk());
        } finally {
            if(ROAD_SURFACE && chunk instanceof RoadSurfaceSlice.Holder holder) holder.buildgen$setRoadSurface(null);
        }
    }
}
