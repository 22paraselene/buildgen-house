package com.buildgen.worldgen;

import static com.buildgen.worldgen.ColumnSupport.Kind.*;
import static org.junit.jupiter.api.Assertions.*;
import com.mojang.serialization.Lifecycle;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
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
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.neoforged.fml.loading.LoadingModList;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class ColumnSupportTest {
    private static final BlockPos FIRST=new BlockPos(-16,64,-1);
    private static Registry<Biome> biomes;

    @BeforeAll static void bootstrap() {
        if (LoadingModList.get()==null) LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        SharedConstants.tryDetectVersion(); Bootstrap.bootStrap();
        var registry=new MappedRegistry<Biome>(Registries.BIOME,Lifecycle.stable());
        VanillaRegistries.createLookup().lookupOrThrow(Registries.BIOME).listElements()
                .forEach(b->registry.register(b.key(),b.value(),RegistrationInfo.BUILT_IN));
        biomes=registry.freeze();
    }

    @Test void recordsDryDepthAndReadBudgetWithoutCrossingBounds() {
        var chunk=new CountingChunk();
        put(chunk,FIRST.below(),Blocks.STONE.defaultBlockState());
        assertEquals(new ColumnSupport.Probe(0,1,GROUNDED_DRY),ColumnSupport.probe(chunk,FIRST.below(),1,false));
        assertEquals(new ColumnSupport.Probe(1,2,GROUNDED_DRY),ColumnSupport.probe(chunk,FIRST,2,false));
        assertEquals(new ColumnSupport.Probe(1,1,TOO_DEEP),ColumnSupport.probe(chunk,FIRST,1,false));
        int before=chunk.reads;
        assertEquals(new ColumnSupport.Probe(0,0,OUTSIDE_CHUNK),ColumnSupport.probe(chunk,FIRST.west(),3,false));
        assertEquals(new ColumnSupport.Probe(0,0,OUTSIDE_HEIGHT),ColumnSupport.probe(chunk,FIRST.atY(320),3,false));
        assertEquals(before,chunk.reads);
        assertEquals(new ColumnSupport.Probe(1,1,OUTSIDE_HEIGHT),ColumnSupport.probe(chunk,FIRST.atY(-64),3,false));
    }

    @Test void onlyPureWaterIsAnOptionalFillAndStopsAtObstacles() {
        var chunk=new CountingChunk();
        put(chunk,FIRST,Blocks.WATER.defaultBlockState());
        put(chunk,FIRST.below(),Blocks.STONE.defaultBlockState());
        assertEquals(new ColumnSupport.Probe(0,1,WATER_BLOCKED),ColumnSupport.probe(chunk,FIRST,3,false));
        assertEquals(new ColumnSupport.Probe(1,2,GROUNDED_WATER),ColumnSupport.probe(chunk,FIRST,3,true));
        put(chunk,FIRST,Blocks.OAK_SLAB.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,true));
        assertEquals(WATER_BLOCKED,ColumnSupport.probe(chunk,FIRST,3,true).kind());
        put(chunk,FIRST,Blocks.LAVA.defaultBlockState());
        assertEquals(OTHER_FLUID,ColumnSupport.probe(chunk,FIRST,3,true).kind());
        for (var blocker:List.of(Blocks.OAK_LOG,Blocks.OAK_LEAVES,Blocks.OAK_SAPLING,Blocks.SAND,Blocks.OAK_FENCE)) {
            put(chunk,FIRST,blocker.defaultBlockState());
            assertEquals(UNRELIABLE,ColumnSupport.probe(chunk,FIRST,3,true).kind());
        }
        put(chunk,FIRST,Blocks.CHEST.defaultBlockState());
        assertEquals(PROTECTED,ColumnSupport.probe(chunk,FIRST,3,false).kind());
        assertEquals(new ColumnSupport.Probe(0,0,PROTECTED),ColumnSupport.probe(chunk,FIRST,3,false,FIRST::equals));
        chunk.buildgen$setOreClaims(Map.of(FIRST.below(),Blocks.STONE.defaultBlockState()));
        assertEquals(new ColumnSupport.Probe(0,0,PROTECTED),ColumnSupport.probe(chunk,FIRST.below(),3,false));
    }

    @Test void deckClearanceRespectsClaimsFluidsAndBlockEntities(){
        var chunk=new CountingChunk();
        put(chunk,FIRST.above(),Blocks.DIRT.defaultBlockState());
        chunk.buildgen$setOreClaims(Map.of(FIRST.above(),Blocks.DIRT.defaultBlockState()));
        put(chunk,FIRST.above(2),Blocks.WATER.defaultBlockState());
        put(chunk,FIRST.east().above(),Blocks.CHEST.defaultBlockState());
        put(chunk,FIRST.east().above(3),Blocks.STONE.defaultBlockState());
        RuntimeRoads.protectDeck(chunk,java.util.Set.of(FIRST,FIRST.east()));
        assertTrue(chunk.getBlockState(FIRST.above()).is(Blocks.DIRT));
        assertTrue(chunk.getBlockState(FIRST.above(2)).is(Blocks.WATER));
        assertTrue(chunk.getBlockState(FIRST.east().above()).is(Blocks.CHEST));
        assertTrue(chunk.getBlockState(FIRST.east().above(3)).is(Blocks.STONE));
    }

    @Test void pierFollowsWorldBottomWithoutIncreasingRoadLimit(){
        var chunk=new CountingChunk();var stone=Blocks.STONE.defaultBlockState();
        put(chunk,FIRST.below(64),stone);
        assertEquals(TOO_DEEP,ColumnSupport.probe(chunk,FIRST,12,false).kind());
        assertEquals(64,ColumnSupport.bridge(chunk,List.of(FIRST),stone).writes().size());
        var beyond=ColumnSupport.bridge(chunk,List.of(FIRST.above()),stone);
        assertTrue(beyond.grounded());assertEquals(65,beyond.writes().size());
        var bottom=ColumnSupport.bridge(chunk,List.of(FIRST.east().atY(-60)),stone);
        assertEquals(3,bottom.writes().size());assertEquals(-62,bottom.writes().getLast().pos().getY());
    }

    @Test void vanillaPiersStopAtGravelWithoutProbingThroughIt(){
        var chunk=new CountingChunk();var stone=Blocks.STONE.defaultBlockState();
        put(chunk,FIRST,Blocks.WATER.defaultBlockState());
        put(chunk,FIRST.below(),Blocks.GRAVEL.defaultBlockState());
        assertTrue(ColumnSupport.bridge(chunk,List.of(FIRST),stone).grounded());
        put(chunk,FIRST.below(2),stone);
        var pier=ColumnSupport.bridge(chunk,List.of(FIRST),stone);
        assertEquals(List.of(new ColumnSupport.Extension(FIRST,stone)),pier.writes());
        assertEquals(2,pier.probes().getFirst().reads());
        for(var b:List.of(Blocks.AIR,Blocks.WATER,Blocks.LAVA,Blocks.GLOW_LICHEN,Blocks.SEAGRASS,Blocks.TALL_SEAGRASS))
            assertTrue(ColumnSupport.replaceableByStructure(b.defaultBlockState()));
        assertFalse(ColumnSupport.replaceableByStructure(Blocks.OAK_SLAB.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,true)));
        assertEquals(UNRELIABLE,ColumnSupport.probe(chunk,FIRST.below(),12,false).kind());
    }

    @Test void actualFeetUseComponentFlagNotBuildingOrOwner(){
        var tags=List.of("corner.post","foundation","component.support_posts","component.support_posts","corner.post.upper","ceiling.post","foundation");
        int[] xs={0,0,1,2,3,4,5}, ys={65,64,64,67,65,65,64};
        var blocks=new java.util.ArrayList<com.buildgen.plan.WorldIntent>();
        for(int i=0;i<tags.size();i++)blocks.add(new com.buildgen.plan.WorldIntent(new com.buildgen.plan.GridPos(xs[i],ys[i],0),
                com.buildgen.plan.BlockSpec.of("minecraft:stone"),tags.get(i),1,false,"",0L,i==0 || i==2));
        assertEquals(java.util.Set.of(new BlockPos(0,63,0),new BlockPos(1,63,0)),ColumnSupport.feet(blocks).keySet());
    }

    @Test void sectionReturnsOnlyCompleteReadOnlyBottomUpWrites() {
        var chunk=new CountingChunk();var second=FIRST.east();var stone=Blocks.STONE.defaultBlockState();
        put(chunk,FIRST.below(2),stone);put(chunk,second.below(),Blocks.LAVA.defaultBlockState());
        var failed=ColumnSupport.plan(chunk,List.of(FIRST,second),4,false,stone);
        assertFalse(failed.grounded());assertTrue(failed.writes().isEmpty());
        put(chunk,second.below(),stone);
        var success=ColumnSupport.plan(chunk,List.of(FIRST,second),4,false,stone);
        assertTrue(success.grounded());
        assertEquals(List.of(FIRST.below(),FIRST,second),success.writes().stream().map(ColumnSupport.Extension::pos).toList());
        assertTrue(success.writes().stream().allMatch(w->w.state()==stone));
        for (var pos:List.of(FIRST,FIRST.below(),second)) assertTrue(chunk.getBlockState(pos).isAir());
    }

    @Test void downGuardsAgainstIntegerMinUnderflowAndFeetOrderIsDeterministic() {
        var writes = new java.util.ArrayList<ColumnSupport.Extension>();
        var nearBottom = new BlockPos(0, Integer.MIN_VALUE + 4, 0);
        var probe = ColumnSupport.down(nearBottom, Blocks.STONE.defaultBlockState(),
                ignored -> false, ignored -> Blocks.AIR.defaultBlockState(), ignored -> false, writes);
        assertEquals(OUTSIDE_HEIGHT, probe.kind());
        assertTrue(writes.size() <= 4);

        var blocks = List.of(
                new com.buildgen.plan.WorldIntent(new com.buildgen.plan.GridPos(5, 64, 0),
                        com.buildgen.plan.BlockSpec.of("minecraft:stone"), "corner.post", 1, false, "", 0L, true),
                new com.buildgen.plan.WorldIntent(new com.buildgen.plan.GridPos(1, 64, 0),
                        com.buildgen.plan.BlockSpec.of("minecraft:stone"), "corner.post", 1, false, "", 0L, true),
                new com.buildgen.plan.WorldIntent(new com.buildgen.plan.GridPos(3, 64, 0),
                        com.buildgen.plan.BlockSpec.of("minecraft:stone"), "corner.post", 1, false, "", 0L, true));
        assertEquals(List.of(new BlockPos(5, 63, 0), new BlockPos(1, 63, 0), new BlockPos(3, 63, 0)),
                List.copyOf(ColumnSupport.feet(blocks).keySet()));
    }

    private static void put(CountingChunk chunk,BlockPos pos,BlockState state){
        // Heightmap priming during fixture writes uses local coordinates, not the probe's world coordinates.
        chunk.initializing=true;
        try {chunk.setBlockState(pos,state,false);} finally {chunk.initializing=false;}
    }

    private static final class CountingChunk extends ProtoChunk implements VillageOreGuard.Claims {
        int reads;
        boolean initializing;
        private Map<BlockPos,BlockState> claims=Map.of();
        CountingChunk(){super(new ChunkPos(FIRST),UpgradeData.EMPTY,LevelHeightAccessor.create(-64,384),biomes,null);}
        @Override public BlockState getBlockState(BlockPos pos){
            if(initializing)return super.getBlockState(pos);
            assertEquals(getPos(),new ChunkPos(pos));assertFalse(isOutsideBuildHeight(pos));reads++;return super.getBlockState(pos);
        }
        @Override public Map<BlockPos,BlockState> buildgen$getOreClaims(){return claims;}
        @Override public void buildgen$setOreClaims(Map<BlockPos,BlockState> value){claims=value;}
    }
}
