package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.Constructor;
import java.util.List;
import java.util.Map;
import com.mojang.serialization.Lifecycle;
import net.minecraft.SharedConstants;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.neoforged.fml.loading.LoadingModList;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class VillageOreGuardTest {
    private static Registry<Biome> biomes;

    @BeforeAll static void bootstrap() {
        if (LoadingModList.get() == null) LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var registry = new MappedRegistry<Biome>(Registries.BIOME,Lifecycle.stable());
        VanillaRegistries.createLookup().lookupOrThrow(Registries.BIOME).listElements()
                .forEach(b -> registry.register(b.key(),b.value(),RegistrationInfo.BUILT_IN));
        biomes = registry.freeze();
    }

    @Test void guardsExactMandatoryPlacementAndAlreadyMatchingStateOnly() throws Exception {
        var chunk = new TestChunk(new ChunkPos(-2, 3));
        var neighbor = new TestChunk(new ChunkPos(-1, 3));
        var built = new BlockPos(-32, 66, 50);
        var same = built.east();
        var soft = built.east(2);
        var air = built.east(3);
        var other = built.east(4);
        var replaceableState = built.east(5);
        var stone = Blocks.STONE.defaultBlockState();
        var dirt = Blocks.DIRT.defaultBlockState();
        chunk.setBlockState(built,dirt,false);
        chunk.setBlockState(same,stone,false);
        chunk.setBlockState(air,stone,false);
        chunk.setBlockState(other,stone,false);
        var writes = blocks(Map.of(built,write(built,stone,false),same,write(same,stone,false),
                soft,write(soft,stone,true),air,write(air,Blocks.AIR.defaultBlockState(),false),
                replaceableState,write(replaceableState,Blocks.WATER.defaultBlockState(),false)));
        assertEquals(4,writes.afterCarvers(chunk));
        assertEquals(Map.of(built,stone,same,stone),chunk.buildgen$getOreClaims());
        assertTrue(blocked(chunk,built,stone)); assertTrue(blocked(chunk,same,stone));
        assertFalse(blocked(chunk,built,dirt));
        assertFalse(blocked(chunk,soft,stone)); assertFalse(blocked(chunk,other,stone));
        assertFalse(blocked(chunk,air,Blocks.AIR.defaultBlockState()));
        assertFalse(blocked(chunk,replaceableState,Blocks.WATER.defaultBlockState()));
        var foreignSection=neighbor.getSection(neighbor.getSectionIndex(built.getY()));
        assertFalse(VillageOreGuard.blocksOre(chunk,built,foreignSection,stone));
        assertFalse(blocked(neighbor,built,stone));
        assertEquals(0,writes.afterCarvers(chunk));
        assertTrue(blocked(chunk,same,stone));
    }

    @Test void manualAndNewProtoInstancesDoNotCarryClaims() throws Exception {
        var p=new BlockPos(1,64,1);
        var stone=Blocks.STONE.defaultBlockState();
        var manual=new TestChunk(new ChunkPos(p));
        manual.setPersistedStatus(ChunkStatus.CARVERS);
        assertEquals(1,blocks(Map.of(p,write(p,stone,false))).apply(manual));
        assertFalse(blocked(manual,p,stone));
        assertFalse(blocked(new TestChunk(new ChunkPos(p)),p,stone));
    }

    private static VillageBlocks.Write write(BlockPos pos,BlockState state,boolean soft) {
        return new VillageBlocks.Write(pos,state,soft);
    }

    private static VillageBlocks blocks(Map<BlockPos,VillageBlocks.Write> writes) throws Exception {
        Constructor<VillageBlocks> init=VillageBlocks.class.getDeclaredConstructor(Map.class);
        init.setAccessible(true);
        return init.newInstance(writes);
    }

    private static boolean blocked(ProtoChunk chunk,BlockPos pos,BlockState state) {
        return VillageOreGuard.blocksOre(chunk,pos,chunk.getSection(chunk.getSectionIndex(pos.getY())),state);
    }

    private static final class TestChunk extends ProtoChunk implements VillageOreGuard.Claims {
        private Map<BlockPos,BlockState> claims=Map.of();
        TestChunk(ChunkPos pos) {
            super(pos,UpgradeData.EMPTY,LevelHeightAccessor.create(-64,384),biomes,null);
            setPersistedStatus(ChunkStatus.SURFACE);
        }
        @Override public Map<BlockPos,BlockState> buildgen$getOreClaims() { return claims; }
        @Override public void buildgen$setOreClaims(Map<BlockPos,BlockState> claims) { this.claims=claims; }
    }
}
