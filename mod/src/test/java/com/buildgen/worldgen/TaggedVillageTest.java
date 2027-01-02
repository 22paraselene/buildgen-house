package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.GridPos;
import net.minecraft.world.level.ChunkPos;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.neoforged.fml.loading.LoadingModList;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class TaggedVillageTest {
    @BeforeAll static void bootstrap() {
        if (LoadingModList.get()==null) LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void roadlessSitesProtectTheirPiecesAndNeverInventAnOutlet(){
        var left=List.of(new RectInt(-50,-20,-10,10),new RectInt(-20,0,4,10));
        var right=List.of(new RectInt(300,320,-12,14));
        var empty=CellSet.builder().build();
        var a=new RuntimeRoads.Endpoint(new ChunkPos(-2,0),"test:west",null,new TaggedVillage(new ChunkPos(-2,0),empty,left));
        var b=new RuntimeRoads.Endpoint(new ChunkPos(19,0),"test:east",null,new TaggedVillage(new ChunkPos(19,0),empty,right));
        var areas=new java.util.ArrayList<>(left);areas.addAll(right);
        var reserved=new java.util.ArrayList<RectInt>();a.reserve(reserved);b.reserve(reserved);
        assertEquals(areas,reserved);
        assertTrue(VillageBranch.solve(a,List.of(),(x,z)->fail("no trunk to join"),areas).isEmpty());
        assertTrue(a.outlets(b.target(),areas).isEmpty(),"A roadless template must not synthesize an exit");
        assertTrue(b.outlets(a.target(),areas).isEmpty());
    }

    @Test void realTemplatesForAllFiveVillagesKeepTheirRotatedRoadColumns() throws IOException {
        for (String type:List.of("desert","plains","savanna","snowy","taiga")) {
            var id=ResourceLocation.parse("minecraft:village/"+type+"/streets/straight_02");
            var path="/data/minecraft/structure/"+id.getPath()+".nbt";
            var template=new StructureTemplate();
            try (var input=TaggedVillageTest.class.getResourceAsStream(path)) {
                assertNotNull(input,path);
                template.load(BuiltInRegistries.BLOCK.asLookup(),NbtIo.readCompressed(input,NbtAccounter.unlimitedHeap()));
            }
            var materials=TaggedVillage.roadMaterials(id);
            var north=TaggedVillage.streetColumns(template,BlockPos.ZERO,Rotation.NONE,materials);
            assertFalse(north.isEmpty(),type);
            var origin=new BlockPos(-43,75,20);
            var turned=TaggedVillage.streetColumns(template,origin,Rotation.CLOCKWISE_90,materials);
            assertEquals(north.size(),turned.size(),type);
            for (var pos:north) assertTrue(turned.contains(origin.getX()-pos.z(),origin.getZ()+pos.x()),type);
        }
    }

    @Test void pathContractDoesNotGuessHousesOrUnknownTemplates() {
        assertTrue(TaggedVillage.roadMaterials(null).isEmpty());
        assertTrue(TaggedVillage.roadMaterials(ResourceLocation.parse("minecraft:village/desert/houses/house_1")).isEmpty());
        assertTrue(TaggedVillage.roadMaterials(ResourceLocation.parse("test:village/backstreets/foo")).isEmpty());
        assertEquals(List.of(Blocks.DIRT_PATH),TaggedVillage.roadMaterials(ResourceLocation.parse("test:hamlet/streets/road")));
    }
}
