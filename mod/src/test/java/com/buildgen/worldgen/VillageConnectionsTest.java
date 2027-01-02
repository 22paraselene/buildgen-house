package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.GridPos;
import com.buildgen.plan.WorldIntent;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.PipeBlock;
import net.minecraft.world.level.chunk.ProtoChunk;
import org.junit.jupiter.api.Test;

class VillageConnectionsTest {
    private record Pair(BlockPos first, Direction direction) {
        BlockPos second() {
            return first.relative(direction);
        }
    }

    private static final List<Pair> PANES = List.of(
            new Pair(new BlockPos(5, 200, 5), Direction.EAST),
            new Pair(new BlockPos(-1, 200, 5), Direction.EAST),
            new Pair(new BlockPos(5, 200, 15), Direction.SOUTH));

    @Test
    void schedulesOnlyWrittenConnectionsAndRestoresPaneShapes() {
        var terrain = new CarvedTerrainFixture(3);
        var materials = List.of("glass_pane", "iron_bars", "cobblestone_wall", "oak_fence");
        var writes = new ArrayList<WorldIntent>();
        var expectedMarks = new HashMap<ChunkPos, List<BlockPos>>();
        for (int i = 0; i < materials.size(); i++) {
            for (var pair : PANES) {
                for (var end : List.of(pair.first(), pair.second())) {
                    var pos = end.above(i * 17);
                    writes.add(intent(pos, materials.get(i)));
                    expectedMarks.computeIfAbsent(new ChunkPos(pos), ignored -> new ArrayList<>()).add(pos);
                }
            }
        }
        var air = new BlockPos(-1, 200, 8);
        var bricks = new BlockPos(0, 200, 8);
        writes.add(intent(air, "air"));
        writes.add(intent(bricks, "stone_bricks"));

        var plan = VillageBlocks.furniture(writes);
        var chunks = new HashMap<ChunkPos, ProtoChunk>();
        for (var pos : List.of(new ChunkPos(-1, 0), new ChunkPos(0, 1), new ChunkPos(0, 0))) {
            var chunk = terrain.generate(pos.x, pos.z);
            if (pos.equals(new ChunkPos(air))) chunk.setBlockState(air, Blocks.STONE.defaultBlockState(), false);
            var expected = postprocessing(chunk);
            for (var mark : expectedMarks.get(pos)) expected.merge(mark, 1, Integer::sum);

            assertEquals(plan.slice(pos).size(), plan.afterCarvers(chunk), pos::toString);
            assertEquals(expected, postprocessing(chunk), pos::toString);
            assertEquals(0, plan.afterCarvers(chunk), pos::toString);
            assertEquals(expected, postprocessing(chunk), "Replay added marks in " + pos);
            chunks.put(pos, chunk);
        }
        assertTrue(chunks.get(new ChunkPos(air)).getBlockState(air).isAir());
        assertTrue(chunks.get(new ChunkPos(bricks)).getBlockState(bricks).is(Blocks.STONE_BRICKS));

        var level = paneLevel(chunks);
        for (var pair : PANES) {
            assertRestored(chunks, level, pair.first(), pair.direction());
            assertRestored(chunks, level, pair.second(), pair.direction().getOpposite());
        }
    }

    @Test void villageRoofAndWaterUseVanillaPostprocessing(){
        var terrain=new CarvedTerrainFixture(3);
        var chunk=terrain.generate(0,0);
        var marks=postprocessing(chunk);
        var roof=new BlockPos(5,200,5);var water=roof.east();var slab=roof.west();
        var plan=VillageBlocks.furniture(List.of(intent(roof,"oak_stairs"),intent(water,"water"),
                new WorldIntent(new GridPos(slab.getX(),slab.getY(),slab.getZ()),BlockSpec.with("minecraft:oak_slab",Map.of("waterlogged","true")),"roof",1)));
        assertEquals(3,plan.afterCarvers(chunk));
        for(var p:List.of(roof,water,slab))marks.merge(p,1,Integer::sum);
        assertEquals(marks,postprocessing(chunk));
        assertEquals(0,plan.afterCarvers(chunk));assertEquals(marks,postprocessing(chunk));
        for(var path:List.of("dark_oak_top_roof","dark_oak_roof","dark_oak_steep_roof"))
            assertTrue(VillageBlocks.roofConnection(ResourceLocation.parse("mcwroofs:"+path)));
        assertFalse(VillageBlocks.roofConnection(ResourceLocation.parse("other:dark_oak_roof")));
    }

    @Test
    void matchesKnownConnectedFurnitureWithoutClaimingUnrelatedTables() {
        for (var id : List.of("another_furniture:oak_bench", "another_furniture:oak_table", "mcwfurnitures:oak_glass_table")) {
            assertTrue(VillageBlocks.connectedFurniture(ResourceLocation.parse(id)), id);
        }
        for (var id : List.of("minecraft:crafting_table", "unrelated:oak_table", "another_furniture:oak_chair")) {
            assertFalse(VillageBlocks.connectedFurniture(ResourceLocation.parse(id)), id);
        }
    }

    private static WorldIntent intent(BlockPos pos, String id) {
        return new WorldIntent(new GridPos(pos.getX(), pos.getY(), pos.getZ()), BlockSpec.of("minecraft:" + id), "test.connections", 0);
    }

    private static Map<BlockPos, Integer> postprocessing(ProtoChunk chunk) {
        var marks = new HashMap<BlockPos, Integer>();
        var sections = chunk.getPostProcessing();
        for (int i = 0; i < sections.length; i++) {
            var list = sections[i];
            if (list == null) continue;
            for (int j = 0; j < list.size(); j++) {
                var pos = ProtoChunk.unpackOffsetCoordinates(list.getShort(j), chunk.getSectionYFromSectionIndex(i), chunk.getPos());
                marks.merge(pos, 1, Integer::sum);
            }
        }
        return marks;
    }

    private static LevelAccessor paneLevel(Map<ChunkPos, ProtoChunk> chunks) {
        return (LevelAccessor) Proxy.newProxyInstance(LevelAccessor.class.getClassLoader(),
                new Class<?>[] { LevelAccessor.class }, (proxy, method, args) -> {
                    if (!method.getName().equals("getBlockState")) throw new AssertionError(method);
                    var pos = (BlockPos) args[0];
                    var chunk = chunks.get(new ChunkPos(pos));
                    assertNotNull(chunk, pos::toString);
                    return chunk.getBlockState(pos);
                });
    }

    private static void assertRestored(Map<ChunkPos, ProtoChunk> chunks, LevelAccessor level, BlockPos pos, Direction direction) {
        var chunk = chunks.get(new ChunkPos(pos));
        assertTrue(postprocessing(chunk).containsKey(pos), pos::toString);
        var pane = chunk.getBlockState(pos);
        var connection = PipeBlock.PROPERTY_BY_DIRECTION.get(direction);
        assertTrue(pane.is(Blocks.GLASS_PANE), pos::toString);
        assertFalse(pane.getValue(connection), pos::toString);
        var restored = Block.updateFromNeighbourShapes(pane, level, pos);
        assertTrue(restored.getValue(connection), () -> pos + " must connect " + direction);
    }
}
