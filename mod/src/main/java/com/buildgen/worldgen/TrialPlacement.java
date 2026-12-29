package com.buildgen.worldgen;

import com.mojang.serialization.MapCodec;
import java.util.Optional;
import net.minecraft.core.Vec3i;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.placement.*;

/** 只参与原点试验。共享的注册表对象不能保存世界、种子或上一次查询的坐标。 */
public final class TrialPlacement extends RandomSpreadStructurePlacement {
    public static final MapCodec<TrialPlacement> CODEC=MapCodec.unit(TrialPlacement::new);

    public TrialPlacement() {
        super(new Vec3i(8,0,8),FrequencyReductionMethod.DEFAULT,1,0,Optional.empty(),34,8,RandomSpreadType.LINEAR);
    }

    @Override protected boolean isPlacementChunk(ChunkGeneratorStructureState state,int x,int z) {
        var plan=VillageTrial.active(state.randomState());
        return plan!=null && plan.centerChunk().x==x && plan.centerChunk().z==z;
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
