package com.buildgen.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.GridPos;
import com.buildgen.plan.WorldIntent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.loading.LoadingModList;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Resolution failures must be reported before the first world write. The empty
 * list is also a legal no-op: a rejected plan must never reach the placer with
 * blocks to roll back.
 */
class HousePlacerFailureTest {
    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void emptyIntentListWritesNothing() {
        PlacementResult result = HousePlacer.place(null, List.of());
        assertTrue(result.success());
        assertEquals(0, result.placed());
    }

    @Test
    void unregisteredBlockIdFailsAtResolutionBeforeAnyWrite() {
        String missingId = "buildgen:block_that_does_not_exist";
        WorldIntent bad = new WorldIntent(new GridPos(0, 64, 0), BlockSpec.of(missingId), "test", 0);
        RecordingHost host = new RecordingHost();
        PlacementResult result = HousePlacer.placeUsing(host, List.of(bad));
        assertFalse(result.success());
        assertEquals(0, result.placed());
        assertEquals(0, result.rolledBack());
        assertTrue(host.writes.isEmpty(), "resolution failure must not write to the host: " + host.writes);
        assertTrue(result.message().contains("方块解析失败"), result.message());
        assertTrue(result.message().contains(missingId), result.message());
        assertTrue(result.message().contains("未写入世界"), result.message());
    }

    @Test void markedComponentExtendsThroughWaterAndRollsBackWithItsFoot(){
        var foot=new WorldIntent(new GridPos(0,64,0),BlockSpec.of("minecraft:stone"),"component.custom",1,false,"",0L,true);
        var host=new RecordingHost();
        host.failOnce=true;
        var result=HousePlacer.placeUsing(host,List.of(foot));
        assertFalse(result.success());
        assertEquals(4,result.rolledBack());
        assertTrue(host.states.get(new BlockPos(0,63,0)).is(Blocks.WATER));
        assertFalse(host.writes.contains(new BlockPos(0,60,0)));
    }

    @Test
    void pendingLootTagRejectsBlankOrInvalidTableIds() {
        BlockState chest = Blocks.CHEST.defaultBlockState();
        BlockPos pos = new BlockPos(0, 64, 0);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> ContainerLoot.pendingLootTag(chest, pos, "", 1L));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> ContainerLoot.pendingLootTag(chest, pos, "NOT VALID ID!", 1L));
    }

    @Test
    void rollbackClearsNewlyPlacedLootContainerBeforeRemovingBlock() {
        var registries = net.minecraft.data.registries.VanillaRegistries.createLookup();
        var lootHost = new ContainerRecordingHost(registries);
        WorldIntent chest = new WorldIntent(new GridPos(1, 65, 1), BlockSpec.of("minecraft:chest"),
                "component.storage_chest", 10, false, "minecraft:chests/village/village_plains_house", 42L);
        WorldIntent invalidLoot = new WorldIntent(new GridPos(2, 65, 1), BlockSpec.of("minecraft:furnace"),
                "test.fail", 10, false, "minecraft:chests/village/village_plains_house", 43L);
        PlacementResult res = HousePlacer.placeUsing(lootHost, List.of(chest, invalidLoot));
        assertFalse(res.success());
        assertFalse(lootHost.hadLootDuringRollback,
                "newly placed loot container must clear its loot table before rollback overwrites the block");
    }

    private static final class ContainerRecordingHost implements HousePlacer.Host {
        private final HolderLookup.Provider registries;
        private final Map<BlockPos, BlockState> states = new java.util.HashMap<>();
        private final Map<BlockPos, BlockEntity> entities = new java.util.HashMap<>();
        private boolean hadLootDuringRollback;

        ContainerRecordingHost(HolderLookup.Provider registries) {
            this.registries = registries;
        }

        @Override
        public boolean isOutsideBuildHeight(int y) {
            return y < -64 || y >= 320;
        }

        @Override
        public void loadChunk(BlockPos pos) {
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            return states.getOrDefault(pos, Blocks.AIR.defaultBlockState());
        }

        @Override
        public void setBlock(BlockPos pos, BlockState state) {
            setBlock(pos, state, false);
        }

        @Override
        public void setBlock(BlockPos pos, BlockState state, boolean rollback) {
            if (rollback && entities.get(pos) instanceof net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity rc
                    && rc.getLootTable() != null) {
                hadLootDuringRollback = true;
            }
            states.put(pos, state);
            if (state.hasBlockEntity() && state.getBlock() instanceof net.minecraft.world.level.block.EntityBlock eb) {
                entities.put(pos, eb.newBlockEntity(pos, state));
            } else {
                entities.remove(pos);
            }
        }

        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            return entities.get(pos);
        }

        @Override
        public HolderLookup.Provider registryAccess() {
            return registries;
        }

        @Override
        public void restoreBlockEntity(BlockPos pos, BlockState state, CompoundTag tag) {
            entities.put(pos, BlockEntity.loadStatic(pos, state, tag, registries));
        }

        @Override
        public BlockState updateShape(BlockState state, Direction direction, BlockState neighborState,
                BlockPos pos, BlockPos neighborPos) {
            return state;
        }
    }

    private static final class RecordingHost implements HousePlacer.Host {
        private final List<BlockPos> writes = new ArrayList<>();
        private final Map<BlockPos,BlockState> states=new java.util.HashMap<>();
        private boolean failOnce;

        @Override
        public boolean isOutsideBuildHeight(int y) {
            return y < -64 || y>=320;
        }

        @Override
        public void loadChunk(BlockPos pos) {
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            return states.getOrDefault(pos,(pos.getY()<=60?Blocks.GRAVEL:pos.getY()==63?Blocks.WATER:Blocks.AIR).defaultBlockState());
        }

        @Override
        public void setBlock(BlockPos pos, BlockState state) {
            if(failOnce && pos.getY()==61){failOnce=false;throw new IllegalStateException("fixture");}
            states.put(pos,state);
            writes.add(pos);
        }

        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            return null;
        }

        @Override
        public HolderLookup.Provider registryAccess() {
            return null;
        }

        @Override
        public void restoreBlockEntity(BlockPos pos, BlockState state, CompoundTag tag) {
            writes.add(pos);
        }

        @Override
        public BlockState updateShape(BlockState state, Direction direction, BlockState neighborState,
                BlockPos pos, BlockPos neighborPos) {
            return state;
        }
    }
}
