package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;
import com.buildgen.config.ConfigLoader;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.GenerationRuntime;
import com.buildgen.preview.PreviewPaths;
import com.buildgen.world.ContainerLoot;
import com.buildgen.world.MinecraftBlockCatalog;
import java.nio.file.Files;
import java.util.*;
import com.buildgen.geom.CellSet.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

class VillageTrialTest {
    @Test void edgeBeforeCenterUsesPublishedSlices() throws java.io.IOException {
        String picture="public-published-origin-3";
        StreetPreview.clear(picture);
        boolean render="true".equals(System.getenv("BUILDGEN_JOINT"));
        if (render) {
            for (var name:List.of("trial-square.png","trial-outdoor.png"))
                Files.deleteIfExists(PreviewPaths.resolve("village","square",name));
            StreetPreview.clearPublicDetails();
        }
        var world=OverworldFixture.create(3);
        var runtime=new GenerationRuntime(MinecraftBlockCatalog.INSTANCE,ConfigLoader.loadBundledStateMappings(),ConfigLoader.loadBundledColors());
        var plan=VillageTrial.prepare(world.generator(),world.state(),world.height(),3,runtime).orElseThrow();
        TrialStructureTest.verifyPublished(world,plan);
        var center=plan.survey().site().orElseThrow().center();
        var origin=new ChunkPos(center.x()>>4,center.z()>>4);
        var order=plan.workChunks().stream()
                .sorted(Comparator.comparingInt((ChunkPos p)->p.getChessboardDistance(origin)).reversed()).toList();
        assertTrue(order.size()>4 && !order.getFirst().equals(origin));
        assertTrue(order.contains(origin));
        int changed=0,entities=0,looted=0;
        var chunks=new java.util.HashMap<ChunkPos,net.minecraft.world.level.chunk.ProtoChunk>();
        var beforePublic=new HashMap<BlockPos,BlockState>();
        var features=new ArrayList<com.buildgen.plan.WorldIntent>();
        var fixtures=new TreeMap<String,Integer>();
        var crops=new HashMap<Integer,Block>();
        var parts=new HashMap<ChunkPos,OutdoorPlan.Slice>();
        int planted=0,water=0,bins=0;
        int panes=0,inside=0,edges=0;
        for (var pos:order) {
            var fixture=new CarvedTerrainFixture(3,d->new TerrainGradeTest.Blend(d,plan.grades().get(pos)));
            var chunk=fixture.generate(pos.x,pos.z);
            RoadTerrainTest.capturePublicInputs(plan.outdoors().works(),chunk,beforePublic);
            assertEquals(ChunkStatus.SURFACE,chunk.getPersistedStatus());
            assertNull(VillageTrial.grade(world.state(),chunk));
            var part=plan.outdoors().fit(chunk);
            parts.put(pos,part);
            assertTrue(plan.influence().contains(pos.getMinBlockX(),pos.getMinBlockZ()));
            features.addAll(part.fixtures());
            for (var b:part.fixtures()) {
                fixtures.merge(b.owner(),1,Integer::sum);
                assertNull(plan.outdoors().works().grade().target(b.pos().x(),b.pos().z()));
                assertTrue(chunk.getBlockState(new BlockPos(b.pos().x(),b.pos().y(),b.pos().z())).isAir());
            }
            for (var f:part.fields()) for (var c:f.heights().keySet()) {
                assertEquals(f.heights().get(c),chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG,c.x(),c.z())+1);
                assertNull(plan.outdoors().works().grade().target(c.x(),c.z()));
            }
            changed+=part.blocks().afterCarvers(chunk);
            assertEquals(0,part.blocks().afterCarvers(chunk));
            var marked=new HashSet<BlockPos>();
            var lists=chunk.getPostProcessing();
            for (int section=0;section<lists.length;section++) if (lists[section]!=null)
                for (short packed:lists[section]) marked.add(net.minecraft.world.level.chunk.ProtoChunk.unpackOffsetCoordinates(
                        packed,chunk.getSectionYFromSectionIndex(section),pos));
            for (int i=0;i<part.fields().size();i++) {
                var f=part.fields().get(i);
                for (var c:f.crops()) {
                    int y=f.heights().get(c);
                    var p=new BlockPos(c.x(),y,c.z());
                    var crop=chunk.getBlockState(p).getBlock();
                    assertTrue(crop instanceof CropBlock && chunk.getBlockState(p.below()).is(Blocks.FARMLAND));
                    assertSame(crop,crops.computeIfAbsent(i,k->crop));
                    assertTrue(f.water().stream().anyMatch(w->Math.abs(w.x()-c.x())<=4 && Math.abs(w.z()-c.z())<=4
                            && f.heights().get(w)>=y && f.heights().get(w)<=y+1));
                    planted++;
                }
                for (var c:f.water()) {
                    var p=new BlockPos(c.x(),f.heights().get(c)-1,c.z());
                    assertTrue(chunk.getBlockState(p).is(Blocks.WATER) && chunk.getBlockState(p.below()).blocksMotion());
                    for (var d:Direction.Plane.HORIZONTAL) {
                        assertEquals(pos,new ChunkPos(p.relative(d)));
                        assertTrue(chunk.getBlockState(p.relative(d)).blocksMotion());
                    }
                    water++;
                }
            }
            var finalWrites=new LinkedHashMap<BlockPos,VillageBlocks.Write>();
            for (var w:part.blocks().slice(pos)) {
                assertEquals(pos,new ChunkPos(w.pos()));
                finalWrites.put(w.pos(),w);
            }
            for (var w:finalWrites.values()) {
                if (w.state().getBlock() instanceof IronBarsBlock && !w.onlyIfReplaceable()) {
                    assertTrue(marked.contains(w.pos()),w::toString);
                    panes++;
                    int x=w.pos().getX()&15,z=w.pos().getZ()&15;
                    if (x==0 || x==15 || z==0 || z==15) edges++; else inside++;
                }
                if (w.state().is(Blocks.COMPOSTER)) bins++;
                if (!w.onlyIfReplaceable()) assertEquals(w.state(),chunk.getBlockState(w.pos()));
                if (w.state().hasBlockEntity() && !w.onlyIfReplaceable()) {
                    CompoundTag tag=chunk.getBlockEntityNbt(w.pos());
                    assertNotNull(tag,w::toString);
                    if (w.lootTable().isEmpty()) {
                        assertEquals("DUMMY",tag.getString("id"),w::toString);
                    } else {
                        // Loot containers need their real block entity type id; DUMMY would drop the loot tags.
                        String entityId=tag.getString("id");
                        assertNotEquals("DUMMY",entityId,"loot container must keep its real block entity id: "+w);
                        ResourceLocation typeId=ResourceLocation.tryParse(entityId);
                        assertNotNull(typeId,w::toString);
                        assertNotNull(BuiltInRegistries.BLOCK_ENTITY_TYPE.get(typeId),
                                "loot container block entity type must be registered: "+entityId);
                        assertEquals(w.lootTable(),tag.getString(ContainerLoot.LOOT_TABLE_TAG),w::toString);
                        assertEquals(w.lootSeed(),tag.getLong(ContainerLoot.LOOT_TABLE_SEED_TAG),w::toString);
                        looted++;
                    }
                    entities++;
                }
            }
            chunk.setPersistedStatus(ChunkStatus.CARVERS);
            chunks.put(pos,chunk);
            assertThrows(IllegalStateException.class,()->plan.blocks().afterCarvers(chunk));
        }
        assertTrue(changed>0 && entities>0);
        assertTrue(looted>0,"seed 3 village must exercise at least one loot container");
        System.out.printf("CONNECTIONS panesAndBars=%d interior=%d edge=%d%n",panes,inside,edges);
        System.out.printf("OUTDOOR fields=%d crops=%d water=%d bins=%d varieties=%s street=%s%n",plan.outdoors().fields().size(),planted,water,bins,crops,fixtures);
        assertTrue(planted>81 && water>1 && bins>=1 && bins<=2);
        assertTrue(fixtures.containsKey("street.lamp") && fixtures.containsKey("street.waymark") && fixtures.containsKey("street.bench"));
        int seams=0;
        for (int i=0;i<plan.outdoors().fields().size();i++) {
            var f=plan.outdoors().fields().get(i);
            var entry=f.entrance();
            var local=parts.get(new ChunkPos(entry.x()>>4,entry.z()>>4)).fields().get(i);
            assertTrue(local.path().contains(entry));
            assertEquals(f.y(),local.heights().get(entry),entry::toString);
            for (var c:f.fence()) {
                var pos=new ChunkPos(c.x()>>4,c.z()>>4);
                var fitted=parts.get(pos).fields().get(i);
                if (!fitted.fence().contains(c)) continue;
                var p=new BlockPos(c.x(),fitted.heights().get(c),c.z());
                assertTrue(chunks.get(pos).getBlockState(p).getBlock() instanceof FenceBlock);
                for (var d:List.of(Direction.EAST,Direction.SOUTH)) {
                    var q=p.relative(d);
                    var n=new Cell(q.getX(),q.getZ());
                    var other=new ChunkPos(q);
                    if (other.equals(pos) || !f.fence().contains(n)) continue;
                    if (!parts.get(other).fields().get(i).fence().contains(n)) continue;
                    assertTrue(Arrays.stream(chunks.get(pos).getPostProcessing()).anyMatch(s->s!=null && !s.isEmpty()));
                    seams++;
                }
            }
        }
        assertTrue(seams>0);
        System.out.printf("FIELD_SEAMS %d%n",seams);
        var squares=assertSeed3PublishedTemplates(plan,chunks,beforePublic);
        for (var b:features) {
            var p=new BlockPos(b.pos().x(),b.pos().y(),b.pos().z());
            var chunk=chunks.get(new ChunkPos(p));
            var s=chunk.getBlockState(p);
            if (s.getLightEmission()>0) assertTrue(chunk.getBlockState(p.below()).isFaceSturdy(chunk,p.below(),Direction.UP,SupportType.CENTER));
            if (b.owner().equals("street.bench") && s.getBlock() instanceof StairBlock) {
                var front=p.relative(s.getValue(StairBlock.FACING).getOpposite());
                var at=chunks.get(new ChunkPos(front));
                assertTrue(at.getBlockState(front).isAir() && at.getBlockState(front.above()).isAir() && at.getBlockState(front.below()).blocksMotion());
            }
        }
        var restart=VillageTrial.prepare(world.generator(),world.state(),world.height(),3,runtime).orElseThrow();
        assertEquals(plan.workChunks(),restart.workChunks());
        assertEquals(plan.outdoors().fields(),restart.outdoors().fields());
        for (var pos:order.reversed()) if (restart.outdoors().chunks().contains(pos)) {
            var raw=new CarvedTerrainFixture(3,d->new TerrainGradeTest.Blend(d,restart.grades().get(pos))).generate(pos.x,pos.z);
            var reverse=restart.outdoors().fit(raw);
            assertEquals(parts.get(pos).fields(),reverse.fields());
            assertEquals(parts.get(pos).fixtures(),reverse.fixtures());
            assertEquals(new HashSet<>(parts.get(pos).blocks().slice(pos)),new HashSet<>(reverse.blocks().slice(pos)));
            var byPosition=java.util.stream.Collectors.groupingBy(VillageBlocks.Write::pos);
            assertEquals(parts.get(pos).blocks().slice(pos).stream().collect(byPosition),
                    reverse.blocks().slice(pos).stream().collect(byPosition));
        }
        var box=new RectInt(center.x()-11,center.x()+12,center.z()-11,center.z()+12);
        var plaza=squares.entrySet().stream().filter(e->e.getKey().request().role()==VillageSkeleton.Role.CENTER)
                .findFirst().orElseThrow().getValue();
        var core=plaza.intersection(CellSet.of(new RectInt(center.x()-5,center.x()+6,center.z()-5,center.z()+6)));
        System.out.printf("TRIAL_SQUARE open11=%d reachable=%d%n",core.size(),plaza.size());
        assertTrue(core.size()>=75,"A road crossing alone is not a gathering square");
        if (render) {
            for (int x=box.x0()>>4;x<=(box.x1()-1)>>4;x++) for (int z=box.z0()>>4;z<=(box.z1()-1)>>4;z++) {
                var pos=new ChunkPos(x,z);
                chunks.computeIfAbsent(pos,key->new CarvedTerrainFixture(3,d->new TerrainGradeTest.Blend(d,plan.grades().get(key)))
                        .generate(key.x,key.z));
            }
            RoadTerrainView.trialSquare(chunks,box,center.floorY());
            var works=plan.outdoors().works();
            var region=plan.influence().expand(16);
            for (int x=region.x0()>>4;x<region.x1()>>4;x++) for (int z=region.z0()>>4;z<region.z1()>>4;z++) {
                var pos=new ChunkPos(x,z);
                chunks.computeIfAbsent(pos,key->new CarvedTerrainFixture(3,d->new TerrainGradeTest.Blend(d,plan.grades().get(key))).generate(key.x,key.z));
            }
            for (var chunk:chunks.values()) Heightmap.primeHeightmaps(chunk,ChunkStatus.FINAL_HEIGHTMAPS);
            RoadTerrainView.village("trial-outdoor","原点试验  /  种子 3 · 分块施工",chunks,works.farmSite().roads(),works.plan(),works,plan.outdoors().fields(),features);
            StreetPreview.writePublicDetails(plan,chunks);
        }
        var works=plan.outdoors().works();
        StreetPreview.write(picture,"Origin trial / world seed 3",3,works.plan().plots().size()+works.plan().missing().size(),
                works.farmSite().grid().columns().size(),plan,StreetPreview.inspect(plan));
        System.out.printf("TRIAL center=%s edge=%s affected=%d built=%d changes=%d entities=%d%n",origin,order.getFirst(),plan.grades().size(),order.size(),changed,entities);
    }

    private static Map<VillageSkeleton.Plot,CellSet> assertSeed3PublishedTemplates(VillageTrial.Published published,
            Map<ChunkPos,net.minecraft.world.level.chunk.ProtoChunk> chunks,Map<BlockPos,BlockState> beforePublic) {
        var works=published.outdoors().works();
        var roads=works.farmSite().roads();
        for (var plot:works.plan().plots()) {
            var site=plot.site();
            if (plot.request().role()==VillageSkeleton.Role.HOUSE || plot.request().role()==VillageSkeleton.Role.LANDMARK) {
                var exit=plot.exit();
                var road=roads.tiles().get(new CellSet.Cell(exit.x(),exit.z()));
                assertNotNull(road,plot.request()::id);
                assertEquals(site.groundY(),exit.y(),plot.request()::id);
                var p=new BlockPos(exit.x(),exit.y(),exit.z());
                var chunk=chunks.get(new ChunkPos(p));
                assertNotNull(chunk,p::toString);
                assertTrue(chunk.getBlockState(p).isAir() && chunk.getBlockState(p.above()).isAir(),p::toString);
            }
        }
        var publicPlots=RoadTerrainTest.verifyPublic("origin-seed-3",works,chunks,beforePublic);
        assertEquals(3,publicPlots.size(),"seed3 must retain meeting point, garden and fountain");
        assertEquals(Set.of("meeting_point","garden","fountain"),publicPlots.keySet().stream().map(p->p.request().id()).collect(java.util.stream.Collectors.toSet()));
        return publicPlots;
    }

    @Test
    @EnabledIfEnvironmentVariable(named="BUILDGEN_STREET_PREVIEW",matches="true")
    void previewsPublishedOverworldVillages() throws Exception {
        record Sample(long worldSeed,int x,int z) {
            String picture() { return "public-published-overworld-"+worldSeed+"-"+x+"_"+z; }
        }
        var samples=List.of(new Sample(17,-1,2),new Sample(3,1,-1));
        samples.forEach(s->StreetPreview.clear(s.picture()));
        var fixture=PlainsMixTest.MixFixture.create();
        var failures=new ArrayList<AssertionError>();
        for (var sample:samples) {
            var world=fixture.world(sample.worldSeed());
            var anchor=fixture.anchor(sample.worldSeed(),sample.x(),sample.z());
            var label="Overworld seed "+sample.worldSeed()+" / cell "+sample.x()+","+sample.z()+" / "+anchor;
            assertTrue(fixture.conflicts(sample.worldSeed(),anchor).isEmpty(),label);
            var seed=PlainsMixTest.planSeed(sample.worldSeed(),anchor);
            var sampled=new HashSet<Cell>();
            var diagnostics=new ArrayList<String>();
            var predict=(java.util.function.BiFunction<Integer,Integer,TerrainSurvey.Sample>)(x,z)->{
                sampled.add(new Cell(x,z));
                return world.noise().apply(x,z);
            };
            var survey=PlainsPlanner.survey(anchor,PlainsMixTest::allowedBiome,world.biomeAt(),predict);
            var village=survey.flatMap(s->PlainsPlanner.expand(s,seed,fixture.runtime(),VillageTrial.INPUT,predict,
                    p->PlainsVillages.ownsInfluence(fixture.spread(),sample.worldSeed(),p) && PlainsMixTest.hasNearNonAir(anchor,p),
                    c->anchor.equals(DistrictIndex.owner(fixture.spread(),sample.worldSeed(),c)),diagnostics::add));
            if (village.isEmpty()) {
                failures.add(new AssertionError(label+" did not publish: "+diagnostics));
                continue;
            }
            var published=village.orElseThrow();
            var streets=StreetPreview.inspect(published);
            assertEquals(streets.stats().mainEntrances(),streets.stats().reachableEntrances(),label);
            StreetPreview.write(sample.picture(),label,seed,VillageTrial.INPUT.size(),sampled.size(),published,streets);
        }
        if (!failures.isEmpty()) throw new org.opentest4j.MultipleFailuresError("Published Overworld previews",failures);
    }
}
