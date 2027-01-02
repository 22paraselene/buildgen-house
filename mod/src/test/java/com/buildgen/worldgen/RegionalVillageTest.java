package com.buildgen.worldgen;

import static com.buildgen.worldgen.VillageSkeleton.Role.CENTER;
import static com.buildgen.worldgen.VillageSkeleton.Role.HOUSE;
import static org.junit.jupiter.api.Assertions.*;

import com.buildgen.plan.BuildingSite;
import com.buildgen.style.PlainsStyleProfile;
import com.buildgen.world.MinecraftLightEmission;
import com.buildgen.worldgen.VillageSkeleton.Request;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.BiFunction;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biomes;
import net.neoforged.neoforge.common.IOUtilities;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RegionalVillageTest {
    private static final String REVISION=PlainsVillages.REVISION;
    private static final String FINGERPRINT="observation world-generation settings";
    private static final PlainsVillages.Border BORDER=new PlainsVillages.Border(-5000,5000,-5000,5000);
    @Test
    void planeMarkerReopensWithoutRewritingAndRejectsCorruption(@TempDir Path temporary) throws Exception {
        PlainsMixTest.MixFixture.create(); // Initialize the game version used in the SavedData envelope.
        var path=temporary.resolve("new-world/data/buildgen_plains.dat");
        assertThrows(IOException.class,()->PlainsVillages.loadPlaneMarker(path,true,FINGERPRINT,BORDER,null));
        assertFalse(Files.exists(path.getParent()));
        var first=PlainsVillages.loadPlaneMarker(path,false,FINGERPRINT,BORDER,null);
        assertTrue(first.matches(REVISION,FINGERPRINT));
        var valid=NbtIo.readCompressed(path,NbtAccounter.unlimitedHeap());
        var encoded=valid.getCompound("data");
        assertTrue(encoded.contains("architectureSeed",Tag.TAG_LONG));
        assertEquals(first.architectureSeed().getAsLong(),encoded.getLong("architectureSeed"));
        var saved=Files.readAllBytes(path);
        var reopened=PlainsVillages.loadPlaneMarker(path,true,FINGERPRINT,BORDER,null);
        assertEquals(first.architectureSeed(),reopened.architectureSeed());
        assertArrayEquals(saved,Files.readAllBytes(path));
        assertThrows(IOException.class,()->PlainsVillages.loadPlaneMarker(path,true,"other settings",BORDER,null));
        var preserved=PlainsVillages.loadPlaneMarker(path,true,"new recipe",BORDER,null,0L,FINGERPRINT);
        assertTrue(preserved.matches(REVISION,FINGERPRINT));
        assertThrows(IOException.class,()->PlainsVillages.loadPlaneMarker(path,true,"new recipe",BORDER,null,0L,"wrong recipe"));
        assertArrayEquals(saved,Files.readAllBytes(path));

        var zero=new PlainsVillages.Marker(REVISION,FINGERPRINT,BORDER,OptionalLong.of(0));
        assertEquals(OptionalLong.of(0),new PlainsVillages.Marker(zero.save(new CompoundTag(),null)).architectureSeed());
        for (String field : List.of("architectureSeed","architectureSeedCheck","minX","placementVersion")) {
            var broken=valid.copy();
            broken.getCompound("data").remove(field);
            IOUtilities.writeNbtCompressed(broken,path);
            assertThrows(IllegalArgumentException.class,()->PlainsVillages.loadPlaneMarker(path,false,FINGERPRINT,BORDER,null),field);
        }
        var broken=valid.copy();
        broken.getCompound("data").putInt("architectureSeed",12);
        IOUtilities.writeNbtCompressed(broken,path);
        assertThrows(IllegalArgumentException.class,()->PlainsVillages.loadPlaneMarker(path,false,FINGERPRINT,BORDER,null));
        broken.getCompound("data").putLong("architectureSeed",first.architectureSeed().getAsLong() ^ 1);
        IOUtilities.writeNbtCompressed(broken,path);
        assertThrows(IllegalArgumentException.class,()->PlainsVillages.loadPlaneMarker(path,true,FINGERPRINT,BORDER,null));

        var old=new PlainsVillages.Marker("independent-plains-regional-1",FINGERPRINT,BORDER);
        var legacy=valid.copy();
        legacy.put("data",old.save(new CompoundTag(),null));
        assertFalse(legacy.getCompound("data").contains("architectureSeed"));
        IOUtilities.writeNbtCompressed(legacy,path);
        var legacyBytes=Files.readAllBytes(path);
        assertThrows(IOException.class,()->PlainsVillages.loadPlaneMarker(path,false,FINGERPRINT,BORDER,null));
        assertArrayEquals(legacyBytes,Files.readAllBytes(path));
        Files.write(path,new byte[]{1,2,3});
        assertThrows(IOException.class,()->PlainsVillages.loadPlaneMarker(path,false,FINGERPRINT,BORDER,null));
        assertArrayEquals(new byte[]{1,2,3},Files.readAllBytes(path));
    }

    @Test
    void assignedPlotsRebuildTheSameSlices() throws Exception {
        var fixture=PlainsMixTest.MixFixture.create();
        var runtime=fixture.runtime();
        var anchor=new ChunkPos(1,1);
        long villageSeed=VillageOrders.villageSeed(3,anchor);
        var plains=fixture.biomes().getHolderOrThrow(Biomes.PLAINS);
        BiFunction<Integer,Integer,TerrainSurvey.Sample> flat=(x,z)->new TerrainSurvey.Sample(x,z,64,64,
                Optional.of(plains),TerrainSurvey.Source.NOISE_COLUMN,true);
        var initial=PlainsPlanner.survey(anchor,PlainsMixTest::allowedBiome,(x,y,z)->plains,flat).orElseThrow();
        var core=List.of(new Request("meeting_point",CENTER),new Request("large_farm",HOUSE),
                new Request("small_house",HOUSE),new Request("small_house",HOUSE),new Request("small_house",HOUSE));
        var recipe=new java.util.ArrayList<>(core);
        recipe.add(new Request("small_house",HOUSE,false,false,-1));
        recipe.add(new Request("small_house",HOUSE,false,false,-1));
        var assigned=VillageOrders.assign(recipe);
        assertNotEquals(VillageOrders.seed(villageSeed,assigned.get(2)),VillageOrders.seed(villageSeed,assigned.get(3)));
        var first=VillageTrial.batch(villageSeed,runtime,assigned,c->true);
        var second=VillageTrial.batch(villageSeed,runtime,assigned,c->true);
        var a=PlainsPlanner.arrangePlanes(initial,first,assigned,flat,p->true,s->{}).orElseThrow();
        var b=PlainsPlanner.arrangePlanes(initial,second,assigned,flat,p->true,s->{}).orElseThrow();
        var cold=first.schedule(a,Runnable::run).ready().orElseThrow();
        var rebuilt=second.schedule(b,Runnable::run).ready().orElseThrow();
        assertSameVillage(cold,rebuilt);
        var homes=cold.outdoors().works().plan().plots().stream().filter(p->p.request().id().equals("small_house")).toList();
        assertTrue(homes.size()>=3);
        assertEquals(homes.size(),homes.stream().map(p->p.site().plan().resolvedSeed()).distinct().count());
    }

    private static void assertSameVillage(VillageTrial.Published expected,VillageTrial.Published built) {
        assertEquals(expected.centerChunk(),built.centerChunk());
        assertEquals(expected.outdoors().works().plan(),built.outdoors().works().plan());
        assertEquals(expected.grades().keySet(),built.grades().keySet());
        var order=java.util.Comparator.comparingLong((ChunkPos chunk)->chunk.toLong());
        var chunks=expected.blocks().chunks().stream().sorted(order).toList();
        assertTrue(chunks.stream().anyMatch(c->!c.equals(expected.centerChunk())));
        Map<ChunkPos,Set<VillageBlocks.Write>> forward=new HashMap<>(),reverse=new HashMap<>();
        for (var chunk:chunks) forward.put(chunk,new HashSet<>(expected.blocks().slice(chunk)));
        for (var chunk:built.blocks().chunks().stream().sorted(order.reversed()).toList()) {
            reverse.put(chunk,new HashSet<>(built.blocks().slice(chunk)));
        }
        assertEquals(forward,reverse);
    }
}
