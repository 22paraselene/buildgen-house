package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;
import com.buildgen.config.ConfigLoader;
import com.buildgen.plan.GenerationRuntime;
import com.buildgen.world.MinecraftBlockCatalog;
import java.util.Comparator;
import java.util.*;
import com.buildgen.geom.CellSet.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.junit.jupiter.api.Test;

class VillageTrialTest {
    @Test void edgeBeforeCenterUsesPublishedSlices() throws java.io.IOException {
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
        int changed=0,entities=0;
        var chunks=new java.util.HashMap<ChunkPos,net.minecraft.world.level.chunk.ProtoChunk>();
        var features=new ArrayList<com.buildgen.plan.WorldIntent>();
        var fixtures=new TreeMap<String,Integer>();
        var crops=new HashMap<Integer,Block>();
        var parts=new HashMap<ChunkPos,OutdoorPlan.Slice>();
        int planted=0,water=0,bins=0;
        int panes=0,inside=0,edges=0;
        for (var pos:order) {
            var fixture=new CarvedTerrainFixture(3,d->new TerrainGradeTest.Blend(d,plan.grades().get(pos)));
            var chunk=fixture.generate(pos.x,pos.z);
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
            for (var w:part.blocks().slice(pos)) {
                if (w.state().getBlock() instanceof IronBarsBlock && !w.onlyIfReplaceable()) {
                    assertTrue(marked.contains(w.pos()),w::toString);
                    panes++;
                    int x=w.pos().getX()&15,z=w.pos().getZ()&15;
                    if (x==0 || x==15 || z==0 || z==15) edges++; else inside++;
                }
                if (w.state().is(Blocks.COMPOSTER)) bins++;
                assertEquals(pos,new ChunkPos(w.pos()));
                if (!w.onlyIfReplaceable()) assertEquals(w.state(),chunk.getBlockState(w.pos()));
                if (w.state().hasBlockEntity() && !w.onlyIfReplaceable()) {
                    assertEquals("DUMMY",chunk.getBlockEntityNbt(w.pos()).getString("id"));
                    entities++;
                }
            }
            chunk.setPersistedStatus(ChunkStatus.CARVERS);
            chunks.put(pos,chunk);
            assertThrows(IllegalStateException.class,()->plan.blocks().afterCarvers(chunk));
        }
        assertTrue(changed>0 && entities>0);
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
        }
        var box=new com.buildgen.geom.RectInt(center.x()-11,center.x()+12,center.z()-11,center.z()+12);
        var open=com.buildgen.geom.CellSet.builder();
        int bells=0;
        for (var c:com.buildgen.geom.CellSet.of(box)) {
            var pos=new net.minecraft.core.BlockPos(c.x(),center.floorY(),c.z());
            var chunk=chunks.get(new ChunkPos(pos));
            if (chunk==null) continue;
            if (chunk.getBlockState(pos.above()).is(net.minecraft.world.level.block.Blocks.BELL)) {
                bells++;
                assertFalse(chunk.getBlockState(pos.above(3)).isAir(),"Missing beam above bell");
            }
            if (chunk.getBlockState(pos).isAir() && chunk.getBlockState(pos.above()).isAir()
                    && plan.blocks().slice(chunk.getPos()).stream().anyMatch(w->w.pos().equals(pos.below())
                    && !w.onlyIfReplaceable() && w.state().isCollisionShapeFullBlock(chunk,pos.below())))
                open.add(new com.buildgen.geom.RectInt(c.x(),c.x()+1,c.z(),c.z()+1));
        }
        var plaza=open.build().floodFill4(center.x(),center.z());
        var core=plaza.intersection(com.buildgen.geom.CellSet.of(new com.buildgen.geom.RectInt(center.x()-5,center.x()+6,center.z()-5,center.z()+6)));
        System.out.printf("TRIAL_SQUARE open11=%d reachable=%d bells=%d%n",core.size(),plaza.size(),bells);
        assertEquals(1,bells);
        assertTrue(core.size()>=75,"A road crossing alone is not a gathering square");
        if ("true".equals(System.getenv("BUILDGEN_JOINT"))) {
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
        }
        System.out.printf("TRIAL center=%s edge=%s affected=%d built=%d changes=%d entities=%d%n",origin,order.getFirst(),plan.grades().size(),order.size(),changed,entities);
    }
}
