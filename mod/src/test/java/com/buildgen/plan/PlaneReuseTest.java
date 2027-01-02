package com.buildgen.plan;

import com.buildgen.style.PlainsStyleProfile;
import java.util.List;
import java.util.concurrent.Executors;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PlaneReuseTest {
    @Test void churchTowerFitsPublishedProjectionInEveryFacing(){
        var context=new GenerationContext("church","religious","plains",-2889051768739349303L,
                new GridPos(-1076,64,1296),Direction.EAST,new PlainsStyleProfile());
        var plane=HouseGenerator.plane(context);
        var runtime=GenerationRuntime.defaults();
        for(var facing:Direction.Plane.HORIZONTAL){
            var site=plane.site(facing);
            var built=plane.finish(facing,LightEmissionResolver.NONE,runtime);
            var towers=built.blocks().stream().filter(b->b.owner().startsWith("component.vertical_attachment.")).toList();
            assertFalse(towers.isEmpty());
            for(var block:towers)assertTrue(site.projection().contains(block.pos().x(),block.pos().z()),block::toString);
            var box=site.projection().bounds().orElseThrow().expand(1);
            for(var block:built.blocks())assertTrue(box.contains(block.pos().x(),block.pos().z()),block::toString);
        }
    }

    @Test void villagePrivateDoorsOpenIntoCirculation(){
        var context=new GenerationContext("residence","residential","plains",4108886209756132756L,
                new GridPos(0,64,0),Direction.NORTH,new PlainsStyleProfile());
        var plane=HouseGenerator.plane(context);
        assertFalse(plane.upperDoors().isEmpty());
        var assembly=plane.detail(LightEmissionResolver.NONE,GenerationRuntime.defaults());
        var world=ComponentWorld.of(assembly.plan().localIntents(),context.origin().y());
        for(var upper:assembly.upperFloors())for(var room:upper.rooms().rooms()){
            if(room.spec().publicSpace() || !room.openRoomIds().isEmpty())continue;
            var site=plane.upperDoors().stream().filter(d->d.room()==room).findFirst().orElseThrow();
            for(var leaf:site.layout().leaves()){
                var p=leaf.cell();int dx=site.facing().getStepX(),dz=site.facing().getStepZ();
                assertTrue(room.cells().contains(p.x()-dx,p.z()-dz));
                assertTrue(upper.rooms().rooms().stream().anyMatch(r->r.spec().publicSpace()
                        && r.cells().contains(p.x()+dx,p.z()+dz)));
                for(int dy=1;dy<=2;dy++)for(int step=-1;step<=1;step++){
                    var block=world.get(ComponentContext.toLocal(p.x()+step*dx,p.y()+dy,p.z()+step*dz,context.origin().y()));
                    if(step==0){assertNotNull(block);assertEquals(site.owner(),block.owner());}
                    else assertTrue(block==null || block.state().equals(BlockSpec.AIR),String.valueOf(block));
                }
            }
        }
    }

    @Test void villageShackKeepsEquipmentUnderSplitRoof(){
        var context=new GenerationContext("toolsmith","trade","plains",3631798704543986588L,
                new GridPos(0,64,0),Direction.NORTH,new PlainsStyleProfile());
        var plane=HouseGenerator.plane(context);
        var assembly=plane.detail(LightEmissionResolver.NONE,GenerationRuntime.defaults());
        var shack=assembly.ground().floor().annexPlans().getFirst().shack();
        assertEquals(plane.ground().floor().annexPlans().getFirst().shack().placements(),shack.placements());
        assertFalse(shack.bodies().isEmpty());assertTrue(shack.roofMain().components4().size()>1);
        var world=ComponentWorld.of(assembly.plan().localIntents(),context.origin().y());
        for(var cell:shack.bodies().union(shack.roofMain())){
            assertTrue(world.values().stream().anyMatch(b->b.pos().right()==cell.x()
                    && b.pos().forward()==cell.z()+HouseBlockPlanner.FORWARD_OFFSET
                    && b.pos().y()>=5 && !b.state().equals(BlockSpec.AIR)),cell.toString());
        }
    }

    @Test void siteBeforeBlocksUsesRealEntranceAndUpperAvoidance(){
        var runtime=GenerationRuntime.defaults();var style=new PlainsStyleProfile();
        var problems=new java.util.ArrayList<String>();
        for(String id:List.of("small_house","house","library","church","blacksmith","armorer")){
            var config=BuildingBlueprintRegistry.configFor(id);
            var context=new GenerationContext(id,config.category(),config.styleId(),3,new GridPos(-41,75,29),Direction.NORTH,style);
            var plane=HouseGenerator.plane(context);
            for(var face:Direction.Plane.HORIZONTAL){
                var site=plane.site(face);var actual=plane.finish(face,LightEmissionResolver.NONE,runtime);
                assertTrue(site.blocks().isEmpty());assertTrue(site.plan().localIntents().isEmpty());
                assertEquals(actual.opening(),site.opening());assertEquals(actual.landing(),site.landing());
                assertEquals(actual.outward(),site.outward());assertEquals(actual.groundY(),site.groundY());
                for(var c:plane.upper()){
                    var world=Orientation.of(face).toWorld(context.origin(),ComponentContext.toLocal(c.x(),0,c.z(),0));
                    assertTrue(site.projection().contains(world.x(),world.z()));
                    if(!plane.lower().contains(c.x(),c.z()))assertFalse(site.foundation().contains(world.x(),world.z()));
                }
                long obstructed=actual.blocks().stream().filter(b->b.pos().y()>=site.groundY() && b.pos().y()<=site.groundY()+1
                        && site.approach().contains(b.pos().x(),b.pos().z()) && !b.state().equals(BlockSpec.AIR)).count();
                System.out.printf("EARLY %s %s landMissing=%d landExtra=%d approachDiff=%s blocked=%d exits=%d%n",id,face,
                        actual.foundation().difference(site.foundation()).size(),site.foundation().difference(actual.foundation()).size(),
                        !actual.approach().equals(site.approach()),obstructed,site.roadApproaches().size());
                assertFalse(site.roadApproaches().isEmpty(),id+" "+face);
                for(var b:actual.blocks())if(b.pos().y()<site.groundY() && !b.state().equals(BlockSpec.AIR)
                        && !b.owner().startsWith("component.support_posts"))
                    assertTrue(site.foundation().contains(b.pos().x(),b.pos().z()),id+" "+b);
                if(obstructed>0)problems.add(id+" "+face+" "+actual.blocks().stream().filter(b->b.pos().y()>=site.groundY() && b.pos().y()<=site.groundY()+1
                        && site.approach().contains(b.pos().x(),b.pos().z()) && !b.state().equals(BlockSpec.AIR)).map(WorldIntent::owner).toList());
            }
        }
        assertTrue(problems.isEmpty(),problems::toString);
    }
    private record Detail(HouseGenerator.HouseAssembly assembly,long elapsed,long annex,long preview,long previews){}

    @Test void splitCanopyNeedsSupportOnBothSides(){
        var left=com.buildgen.geom.CellSet.of(new com.buildgen.geom.RectInt(0,2,0,3));
        var right=com.buildgen.geom.CellSet.of(new com.buildgen.geom.RectInt(3,5,0,3));
        var host=com.buildgen.geom.CellSet.of(new com.buildgen.geom.RectInt(5,6,0,3));
        var roof=left.union(right);var empty=com.buildgen.geom.CellSet.of();
        assertTrue(ShackPlan.supported(roof,left,host));
        assertFalse(ShackPlan.supported(roof,left,empty));
        assertFalse(ShackPlan.supported(empty,left,right));
    }

    @Test void geometryCrossesThreadsWithoutRepeatingRoomSelection() throws Exception {
        var runtime=GenerationRuntime.defaults();var style=new PlainsStyleProfile();
        var lights=LightEmissionResolver.NONE;
        try(var worker=Executors.newSingleThreadExecutor()){
            for(int seed=0;seed<3;seed++)for(String id:List.of("small_house","house","library","church","blacksmith","armorer")){
                var config=BuildingBlueprintRegistry.configFor(id);
                var context=new GenerationContext(id,config.category(),config.styleId(),seed,new GridPos(0,64,0),
                        List.of(Direction.NORTH,Direction.EAST,Direction.SOUTH).get(seed),style);
                var expected=BuildingSite.generate(context,lights,runtime);
                HouseGenerator.Plane plane;long planeNs,groundNs,upperNs,annexNs;
                try(var metrics=RoomPlanningMetrics.open()){
                    long t=System.nanoTime();plane=HouseGenerator.plane(context);planeNs=System.nanoTime()-t;
                    groundNs=metrics.groundNs();upperNs=metrics.upperNs();
                    assertEquals(0,metrics.snapshot().shackPreviews());
                    annexNs=metrics.annexNs();assertFalse(plane.lower().isEmpty());
                    for(var a:plane.ground().floor().annexPlans())assertTrue(a.shack().floor().difference(plane.lower()).isEmpty());
                }
                var detail=worker.submit(()->{
                    try(var metrics=RoomPlanningMetrics.open()){
                        GenerationReport.add("thread-local sentinel");
                        long t=System.nanoTime();var assembly=plane.detail(lights,runtime);long elapsed=System.nanoTime()-t;
                        assertEquals(List.of("thread-local sentinel"),GenerationReport.drain());
                        assertEquals(0,metrics.groundNs());assertEquals(0,metrics.upperNs());
                        assertEquals(0,metrics.annexNs());
                        var first=plane.ground().floor();var last=assembly.ground().floor();
                        var world=ComponentWorld.of(assembly.plan().localIntents(),first.floorY());
                        var seen=new java.util.HashSet<GridPos>();
                        for(var door:plane.upperDoors())for(var leaf:door.layout().leaves()){
                            var p=leaf.cell();assertTrue(seen.add(p));
                            for(int dy=1;dy<=2;dy++){
                                var block=world.get(ComponentContext.toLocal(p.x(),p.y()+dy,p.z(),first.floorY()));
                                assertNotNull(block);assertEquals(door.owner(),block.owner());
                                assertTrue(block.state().property("hinge").isPresent());
                            }
                        }
                        assertEquals(first.rooms(),last.rooms());assertEquals(first.annexPlans().size(),last.annexPlans().size());
                        for(int i=0;i<first.annexPlans().size();i++){
                            var before=first.annexPlans().get(i);var after=last.annexPlans().get(i);
                            assertEquals(before.rectangle(),after.rectangle());
                            assertEquals(before.shack().placements(),after.shack().placements());
                            assertEquals(before.workDoor(),after.workDoor());
                            assertEquals(before.exteriorDoor().map(DoorSite::wallCell),after.exteriorDoor().map(DoorSite::wallCell));
                            assertEquals(after.room().cells(),after.shack().floor());
                        }
                        assertSame(plane.doors(),assembly.doors());
                        assertEquals(plane.upper(),assembly.upperFloors().isEmpty()?com.buildgen.geom.CellSet.of():
                                HouseBlockPlanner.upperFloorColumns(assembly.upperFloors().getFirst()));
                        return new Detail(assembly,elapsed,annexNs,metrics.previewNs(),metrics.snapshot().shackPreviews());
                    }
                }).get();
                long t=System.nanoTime();var actual=BuildingSite.project(context,detail.assembly());long compile=System.nanoTime()-t;
                System.out.printf("PLANE %s %d %d %d %d %d %d %d %d %d%n",id,seed,groundNs,upperNs,planeNs,detail.annex(),detail.preview(),detail.elapsed(),compile,detail.previews());
                assertEquals(expected.opening(),actual.opening());assertEquals(expected.approach(),actual.approach());
                assertEquals(expected.foundation(),actual.foundation());assertEquals(expected.projection(),actual.projection());
                assertEquals(expected.blocks().size(),actual.blocks().size());
                for(int i=0;i<expected.blocks().size();i++)assertEquals(expected.blocks().get(i),actual.blocks().get(i));
                assertEquals(expected.plan().notes(),actual.plan().notes());
            }
        }
    }
}
