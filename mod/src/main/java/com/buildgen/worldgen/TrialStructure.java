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
        if (PlainsVillages.enabled(context.randomState())) {
            return PlainsVillages.independent(context,this).map(p->independentStub(p,TrialRegistry.PIECE.get()));
        }
        var plan = VillageTrial.active(context.randomState());
        if (plan == null || !context.chunkPos().equals(plan.centerChunk())) return Optional.empty();

        // 结构存在性预检只要中心，构造片段留到真正生成起点时。
        return Optional.of(stub(plan,TrialRegistry.PIECE.get()));
    }

    static GenerationStub stub(VillageTrial.Published plan,StructurePieceType type) {
        return new GenerationStub(plan.centerPos(), builder -> TrialPiece.pieces(plan,type).forEach(builder::addPiece));
    }

    static GenerationStub independentStub(VillageTrial.Published plan,StructurePieceType type) {
        return new GenerationStub(plan.centerPos(),builder->{
            var pieces=independentPieces(plan,type);
            if (pieces.isEmpty()) return;
            pieces.getFirst().bind(PlainsVillages.revision());
            pieces.forEach(builder::addPiece);
            org.slf4j.LoggerFactory.getLogger(TrialStructure.class).info("BuildGen independent plains start={} center={} pieces={}",
                    plan.centerChunk(),plan.centerPos(),pieces.size());
        });
    }

    static java.util.List<TrialPiece> independentPieces(VillageTrial.Published plan,StructurePieceType type) {
        return TrialPiece.pieces(plan,type,PlainsPlanner.REFERENCE_RADIUS);
    }

    @Override
    public StructureType<?> type() {
        return TrialRegistry.STRUCTURE.get();
    }
}
