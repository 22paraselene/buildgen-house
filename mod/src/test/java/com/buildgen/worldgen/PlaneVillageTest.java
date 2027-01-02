package com.buildgen.worldgen;

import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.function.BiFunction;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biomes;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PlaneVillageTest {
    @Test void planeSeedSurvivesRestartAndCannotReadOldLayout(){
        var border=new PlainsVillages.Border(-1000,1000,-1000,1000);
        var marker=new PlainsVillages.Marker(PlainsVillages.REVISION,"fixture",border,java.util.OptionalLong.of(42));
        var tag=marker.save(new net.minecraft.nbt.CompoundTag(),null);
        assertEquals(42,new PlainsVillages.Marker(tag).architectureSeed().orElseThrow());
        for(var field:java.util.List.of("poolFormat","buildingDraws")){
            var mixed=tag.copy();mixed.putInt(field,1);
            assertFalse(new PlainsVillages.Marker(mixed).matches(PlainsVillages.REVISION,"fixture"));
        }
        tag.putLong("architectureSeed",43);
        assertThrows(IllegalArgumentException.class,()->new PlainsVillages.Marker(tag));
        var old=new PlainsVillages.Marker("independent-plains-13","fixture",border);
        assertFalse(old.matches(PlainsVillages.REVISION,"fixture"));
    }
    @Test void streetLayoutPrecedesPrivateBlockAssembly() throws Exception {verify(false);}
    @Test void numberedVillageRepeatsAndUsesActualPlotOrder() throws Exception {
        var fixture=PlainsMixTest.MixFixture.create();var plains=fixture.biomes().getHolderOrThrow(Biomes.PLAINS);
        BiFunction<Integer,Integer,TerrainSurvey.Sample> flat=(x,z)->new TerrainSurvey.Sample(x,z,64,64,
                Optional.of(plains),TerrainSurvey.Source.NOISE_COLUMN,true);
        var anchor=new ChunkPos(1,1);var seed=VillageOrders.villageSeed(-7688013242988814499L,anchor);
        var survey=PlainsPlanner.survey(anchor,b->true,(x,y,z)->plains,flat).orElseThrow();
        var requests=VillageOrders.assign(VillageTrial.INPUT);
        VillageSkeleton.Plan first=null;
        for(int pass=0;pass<2;pass++){
            var batch=VillageTrial.batch(seed,fixture.runtime(),requests,p->true);batch.numberPlacements();
            var plane=PlainsPlanner.arrangePlanes(survey,batch,requests,flat,p->true,s->{}).orElseThrow();
            var plan=batch.schedule(plane,Runnable::run).detail().join().outdoors().works().plan();
            var used=new java.util.HashSet<Long>();int n=0;
            for(var plot:plan.plots()){
                long value=plot.site().plan().resolvedSeed();assertTrue(used.add(value));
                assertEquals(VillageOrders.placementSeed(seed,++n),value,plot.request().toString());
            }
            if(first!=null)assertEquals(first,plan);first=plan;
            System.out.println("NUMBERED plots="+n+" distinct="+used.size());
        }
    }
    @Test void incrementalGrowthAlsoUsesOnlyPlanes() throws Exception {verify(true);}
    @Test void publishedLayoutsCanFinishWithoutMovingPrivateEntrances() throws Exception {
        var fixture=PlainsMixTest.MixFixture.create();var plains=fixture.biomes().getHolderOrThrow(Biomes.PLAINS);
        BiFunction<Integer,Integer,TerrainSurvey.Sample> flat=(x,z)->new TerrainSurvey.Sample(x,z,64,64,
                Optional.of(plains),TerrainSurvey.Source.NOISE_COLUMN,true);
        var anchor=new ChunkPos(1,1);
        var survey=PlainsPlanner.survey(anchor,b->true,(x,y,z)->plains,flat).orElseThrow();
        var requests=VillageOrders.assign(VillageTrial.INPUT);
        var failures=new java.util.ArrayList<Throwable>();int published=0;
        for(long seed:new long[]{0,1,2,4,5,6}){
            var batch=VillageTrial.batch(seed,fixture.runtime(),requests,p->true);
            try{
                var candidate=PlainsPlanner.arrangePlanes(survey,batch,requests,flat,p->true,s->{});
                if(candidate.isEmpty())continue;
                published++;
                var plane=candidate.orElseThrow();var scheduled=batch.schedule(plane,Runnable::run);
                var full=scheduled.detail().join();
                assertEquals(plane.outdoors().works().farmSite().roads().tiles(),full.outdoors().works().farmSite().roads().tiles());
                System.out.printf("PLANE_VALID seed=%d plots=%d%n",seed,full.outdoors().works().plan().plots().size());
            }catch(RuntimeException ex){
                var reason=ex.getCause()==null?ex:ex.getCause();
                System.out.printf("PLANE_REJECT seed=%d cause=%s%n",seed,reason);
                failures.add(new AssertionError("layout seed="+seed,reason));
            }
        }
        assertTrue(published>0);
        if(!failures.isEmpty())throw new org.opentest4j.MultipleFailuresError("Detail rejected after plan",failures);
    }
    private void verify(boolean grow) throws Exception {
        var fixture=PlainsMixTest.MixFixture.create();var plains=fixture.biomes().getHolderOrThrow(Biomes.PLAINS);
        BiFunction<Integer,Integer,TerrainSurvey.Sample> flat=(x,z)->new TerrainSurvey.Sample(x,z,64,64,
                Optional.of(plains),TerrainSurvey.Source.NOISE_COLUMN,true);
        var survey=PlainsPlanner.survey(new ChunkPos(1,1),b->true,(x,y,z)->plains,flat).orElseThrow();
        var requests=VillageOrders.assign(VillageTrial.INPUT);
        var batch=VillageTrial.batch(3,fixture.runtime(),requests,p->true);
        if(!grow)batch.usePlanes();
        var core=grow?PlainsPlanner.arrangePlanes(survey,batch,requests,flat,p->{
                    assertNull(p.detail());assertFalse(p.buildingChunks().isEmpty());
                    assertTrue(p.workChunks().containsAll(p.buildingChunks()));return true;
                },System.out::println).orElseThrow()
                :batch.tryCore(survey,requests.stream().filter(VillageSkeleton.Request::required).toList(),System.out::println).orElseThrow();
        var preliminary=core.outdoors().works().plan();
        var privatePlots=preliminary.plots().stream().filter(p->!RoadRaster.publicPlot(p.request().role())).toList();
        assertFalse(privatePlots.isEmpty());assertTrue(privatePlots.stream().allMatch(p->p.site().blocks().isEmpty()));
        var roads=core.outdoors().works().farmSite().roads();
        var road=roads.tiles().entrySet().iterator().next();var cell=road.getKey();
        var at=new com.buildgen.plan.GridPos(cell.x(),road.getValue().blockY()+2,cell.z());
        var leaf=com.buildgen.plan.BlockSpec.of("minecraft:oak_leaves");var shape=privatePlots.getFirst().site();
        assertTrue(VillageTrial.Batch.blocksDrape(new com.buildgen.plan.WorldIntent(at,leaf,"component.roof_foliage.drape",1),shape,roads));
        assertFalse(VillageTrial.Batch.blocksDrape(new com.buildgen.plan.WorldIntent(at.offset(0,6,0),leaf,"component.roof_foliage.drape",1),shape,roads));
        assertFalse(VillageTrial.Batch.blocksDrape(new com.buildgen.plan.WorldIntent(at,leaf,"wall",1),shape,roads));
        if(grow)assertTrue(privatePlots.stream().anyMatch(p->!p.request().required()));
        try(var worker=Executors.newSingleThreadExecutor()){
            var tasks=new java.util.ArrayList<Runnable>();
            var scheduled=batch.schedule(core,tasks::add);
            assertEquals(core.workChunks(),scheduled.workChunks());
            assertEquals(1,tasks.size());assertFalse(scheduled.detail().isDone());
            assertThrows(IllegalStateException.class,scheduled::ready);
            assertFalse(scheduled.buildingChunks().isEmpty());
            assertTrue(scheduled.workChunks().containsAll(scheduled.buildingChunks()));
            var target=scheduled.buildingChunks().iterator().next();
            assertNull(scheduled.dependency(new ChunkPos(9000,9000)));
            var signal=scheduled.dependency(target);assertNotNull(signal);
            for(boolean cancel:new boolean[]{true,false}){
                var failed=new java.util.concurrent.CompletableFuture<VillageTrial.Published>();
                var broken=new VillageTrial.Published(core.survey(),core.blocks(),core.grades(),core.outdoors(),failed,scheduled.buildingChunks());
                var wait=broken.dependency(target);assertNotNull(wait);
                if(cancel)failed.cancel(false);else failed.completeExceptionally(new IllegalStateException("test"));
                assertTrue(wait.isDone());assertFalse(wait.isCompletedExceptionally());
                assertNull(broken.dependency(target));assertTrue(broken.ready().isEmpty());
            }
            worker.submit(tasks.getFirst()).get();var full=scheduled.ready().orElseThrow();
            assertTrue(signal.isDone());assertSame(full,scheduled.ready().orElseThrow());assertSame(core.grades(),full.grades());
            var finished=full.outdoors().works().plan();
            assertEquals(preliminary.streets(),finished.streets());assertEquals(preliminary.nodes(),finished.nodes());
            for(int i=0;i<finished.plots().size();i++){
                var before=preliminary.plots().get(i);var after=finished.plots().get(i);
                assertFalse(after.site().blocks().isEmpty());assertEquals(before.site().foundation(),after.site().foundation());
                assertEquals(before.site().opening(),after.site().opening());assertEquals(before.exit(),after.exit());
                assertEquals(before.access(),after.access());assertEquals(before.site().approach(),after.site().approach());
                if(!RoadRaster.publicPlot(before.request().role())){
                    var box=TrialPiece.envelope(before);
                    for(var block:after.site().blocks())if(!block.state().equals(com.buildgen.plan.BlockSpec.AIR)){
                        var pos=block.pos();
                        assertTrue(box.isInside(new net.minecraft.core.BlockPos(pos.x(),pos.y(),pos.z())),
                                ()->before.request().id()+" "+block.owner()+" "+pos+" outside "+box);
                    }
                }
            }
            assertEquals(core.grades().keySet(),full.grades().keySet());
            assertEquals(core.outdoors().works().farmSite().roads().tiles(),full.outdoors().works().farmSite().roads().tiles());
            System.out.printf("PLANE_CORE plots=%d private=%d roadTiles=%d%n",finished.plots().size(),privatePlots.size(),full.outdoors().works().farmSite().roads().tiles().size());
        }
    }
}
