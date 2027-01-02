package com.buildgen.worldgen;

import com.mojang.serialization.MapCodec;
import java.util.Optional;
import net.minecraft.core.Vec3i;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.placement.*;

/** 全域模式沿用原版随机散布与定位，原点模式仅提供已发布的中心。 */
public final class TrialPlacement extends RandomSpreadStructurePlacement {
    public static final MapCodec<TrialPlacement> CODEC=com.mojang.serialization.codecs.RecordCodecBuilder.<TrialPlacement>mapCodec(i->
            placementCodec(i).and(i.group(
                    com.mojang.serialization.Codec.intRange(1,4096).fieldOf("spacing").forGetter(TrialPlacement::spacing),
                    com.mojang.serialization.Codec.intRange(0,4095).fieldOf("separation").forGetter(TrialPlacement::separation),
                    RandomSpreadType.CODEC.optionalFieldOf("spread_type",RandomSpreadType.LINEAR).forGetter(TrialPlacement::spreadType)))
                    .apply(i,TrialPlacement::new)).validate(p->p.spacing()>p.separation()?com.mojang.serialization.DataResult.success(p):
                            com.mojang.serialization.DataResult.error(()->"spacing must exceed separation"));

    private TrialPlacement(Vec3i offset,FrequencyReductionMethod reduction,float frequency,int salt,
                           Optional<ExclusionZone> exclusion,int spacing,int separation,RandomSpreadType spread) {
        super(offset,reduction,frequency,salt,exclusion,spacing,separation,spread);
    }

    @Override protected boolean isPlacementChunk(ChunkGeneratorStructureState state,int x,int z) {
        if (PlainsVillages.enabled(state.randomState())) return super.isPlacementChunk(state,x,z);
        var plan=VillageTrial.active(state.randomState());
        return plan!=null && plan.centerChunk().x==x && plan.centerChunk().z==z;
    }

    boolean canWarm(long seed,ChunkPos potential) {
        // Exclusion zones can resolve other placements and cannot be evaluated by a road worker.
        return exclusionZone().isEmpty() && applyAdditionalChunkRestrictions(potential.x,potential.z,seed);
    }

    public ChunkPos candidate(RandomState state,int x,int z,int ring) {
        var plan=VillageTrial.active(state);
        if (plan==null) return null;
        var center=plan.centerChunk();
        int dx=Math.floorDiv(x,spacing())-Math.floorDiv(center.x,spacing());
        int dz=Math.floorDiv(z,spacing())-Math.floorDiv(center.z,spacing());
        return Math.max(Math.abs(dx),Math.abs(dz))==ring ? center : null;
    }

    @Override public StructurePlacementType<?> type() { return TrialRegistry.PLACEMENT.get(); }
}
