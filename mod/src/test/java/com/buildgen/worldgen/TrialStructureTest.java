package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType;
import org.junit.jupiter.api.Test;

class TrialStructureTest {
    private static JsonObject resource(String name) throws java.io.IOException {
        try (var in=TrialStructureTest.class.getResourceAsStream("/data/"+name+".json")) {
            assertNotNull(in,name);
            return JsonParser.parseReader(new InputStreamReader(in,StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    @Test void additiveTagAndStandaloneSet() throws Exception {
        var world=OverworldFixture.create(3);
        var structure=resource("buildgen/worldgen/structure/village_plains");
        var set=resource("buildgen/worldgen/structure_set/trial_villages");
        var tag=resource("minecraft/tags/worldgen/structure/village");
        assertFalse(tag.get("replace").getAsBoolean());
        var key=TrialRegistry.KEY.location().toString();
        assertTrue(tag.getAsJsonArray("values").asList().stream().anyMatch(v->v.getAsString().equals(key)));
        var maps=resource("minecraft/tags/worldgen/structure/on_plains_village_maps");
        assertFalse(maps.get("replace").getAsBoolean());
        assertTrue(maps.getAsJsonArray("values").asList().stream().anyMatch(v->v.getAsString().equals(key)));
        assertEquals("#minecraft:has_structure/village_plains",structure.get("biomes").getAsString());
        assertEquals(key,set.getAsJsonArray("structures").get(0).getAsJsonObject().get("structure").getAsString());
        assertEquals("buildgen:village",structure.get("type").getAsString());
        assertEquals("none",structure.get("terrain_adaptation").getAsString());
        assertEquals("buildgen:trial_center",set.getAsJsonObject("placement").get("type").getAsString());
        var placement=TrialPlacement.CODEC.codec().parse(JsonOps.INSTANCE,set.get("placement")).getOrThrow();
        assertNull(placement.candidate(world.state(),0,0,0));
    }

    static TrialPlacement placement() throws java.io.IOException {
        return TrialPlacement.CODEC.codec().parse(JsonOps.INSTANCE,resource("buildgen/worldgen/structure_set/trial_villages").get("placement")).getOrThrow();
    }

    static void verifyPublished(OverworldFixture world,VillageTrial.Published plan) throws java.io.IOException {
        var placement=placement();
        var other=OverworldFixture.create(3);
        var center=plan.centerChunk();
        var structure=new TrialStructure(new Structure.StructureSettings(HolderSet.direct(List.copyOf(world.generator().getBiomeSource().possibleBiomes()))));
        var holder=net.minecraft.core.Holder.<Structure>direct(structure);
        var sets=new net.minecraft.core.MappedRegistry<>(Registries.STRUCTURE_SET,com.mojang.serialization.Lifecycle.stable());
        sets.register(net.minecraft.resources.ResourceKey.create(Registries.STRUCTURE_SET,net.minecraft.resources.ResourceLocation.parse("buildgen:trial_villages")),
                new net.minecraft.world.level.levelgen.structure.StructureSet(holder,placement),net.minecraft.core.RegistrationInfo.BUILT_IN);
        var state=world.generator().createState(sets.freeze().asLookup(),world.state(),3);
        assertEquals(List.of(placement),state.getPlacementsForStructure(holder));
        assertFalse(placement.isStructureChunk(state,center.x,center.z));
        VillageTrial.publish(world.state(),plan);
        try {
            assertTrue(placement.isStructureChunk(state,center.x,center.z));
            assertFalse(placement.isStructureChunk(state,center.x+1,center.z));
            assertNull(placement.candidate(other.state(),0,0,0));
            for (int x:new int[]{-69,-34,-1,0,33,34,100}) {
                int hits=0;
                for (int ring=0;ring<=100;ring++) {
                    var candidate=placement.candidate(world.state(),x,-1,ring);
                    if (candidate==null) continue;
                    assertEquals(center,candidate);
                    assertEquals(plan.centerPos().getX(),placement.getLocatePos(candidate).getX());
                    assertEquals(plan.centerPos().getZ(),placement.getLocatePos(candidate).getZ());
                    hits++;
                }
                assertEquals(1,hits);
            }
            // 普通测试 JVM 不注册模组类型，借已注册的片段 ID 验证原版 BB 编码及自定义载荷。
            var type=StructurePieceType.MINE_SHAFT_ROOM;
            var stub=TrialStructure.stub(plan,type);
            var start=new StructureStart(structure,center,0,stub.getPiecesBuilder().build());
            assertTrue(start.isValid());
            assertTrue(start.getBoundingBox().isInside(plan.centerPos()));
            for (var piece:start.getPieces()) {
                var tag=piece.createTag(null);
                var restored=new TrialPiece(type,tag);
                assertEquals(piece.getBoundingBox(),restored.getBoundingBox());
                assertEquals(((TrialPiece)piece).kind(),restored.kind());
            }
            for (ChunkPos pos:plan.workChunks()) {
                assertTrue(pos.getChessboardDistance(center)<=8);
                for (var w:plan.blocks().slice(pos)) if (!w.state().isAir())
                    assertTrue(start.getPieces().stream().anyMatch(p->p.getBoundingBox().isInside(w.pos())));
            }
            System.out.printf("STRUCTURE center=%s pieces=%d bounds=%s%n",stub.position(),start.getPieces().size(),start.getBoundingBox());
        } finally { VillageTrial.release(world.state()); }
        assertNull(placement.candidate(world.state(),0,0,0));
    }
}
