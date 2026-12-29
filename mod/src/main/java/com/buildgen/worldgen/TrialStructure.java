package com.buildgen.worldgen;

import com.mojang.serialization.MapCodec;
import java.util.Optional;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureType;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType;

public final class TrialStructure extends Structure {
    public static final MapCodec<TrialStructure> CODEC = simpleCodec(TrialStructure::new);

    public TrialStructure(StructureSettings settings) {
        super(settings);
    }

    @Override
    protected Optional<GenerationStub> findGenerationPoint(GenerationContext context) {
        var plan = VillageTrial.active(context.randomState());
        if (plan == null || !context.chunkPos().equals(plan.centerChunk())) return Optional.empty();

        // 结构存在性预检只要中心，构造片段留到真正生成起点时。
        return Optional.of(stub(plan,TrialRegistry.PIECE.get()));
    }

    static GenerationStub stub(VillageTrial.Published plan,StructurePieceType type) {
        return new GenerationStub(plan.centerPos(), builder -> TrialPiece.pieces(plan,type).forEach(builder::addPiece));
    }

    @Override
    public StructureType<?> type() {
        return TrialRegistry.STRUCTURE.get();
    }
}
