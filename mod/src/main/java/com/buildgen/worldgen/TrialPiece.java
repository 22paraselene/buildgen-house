package com.buildgen.worldgen;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType;

public final class TrialPiece extends StructurePiece implements net.neoforged.neoforge.common.world.PieceBeardifierModifier {
    private static final String KIND_TAG = "Kind";
    private final String kind;
    private String revision="";
    private volatile boolean verified;

    @Override public BoundingBox getBeardifierBox() { return getBoundingBox(); }
    @Override public int getGroundLevelDelta() { return 0; }
    @Override public net.minecraft.world.level.levelgen.structure.TerrainAdjustment getTerrainAdjustment() {
        return net.minecraft.world.level.levelgen.structure.TerrainAdjustment.NONE;
    }

    void bind(String version) { revision=version; verified=true; }
    String revision() { return revision; }
    boolean verified() { return verified; }
    void verify() { verified=true; }

    private TrialPiece(StructurePieceType type, String kind, BoundingBox bounds) {
        super(type, 0, bounds);
        this.kind = kind;
    }

    public TrialPiece(StructurePieceSerializationContext context, CompoundTag tag) {
        this(TrialRegistry.PIECE.get(), tag);
    }

    public TrialPiece(StructurePieceType type, CompoundTag tag) {
        super(type, tag);
        this.kind = tag.getString(KIND_TAG);
        this.revision=tag.getString("BuildGenRevision");
    }

    public String kind() {
        return kind;
    }

    static List<TrialPiece> pieces(VillageTrial.Published plan, StructurePieceType type) {
        return pieces(plan,type,Integer.MAX_VALUE);
    }

    static com.buildgen.geom.RectInt horizontalBounds(com.buildgen.plan.BuildingSite site){
        return site.projection().bounds().orElseThrow().expand(1);
    }

    /** Registration only: storeys plus the longest pitched span or taller authored section. Never used for grading. */
    static BoundingBox envelope(VillageSkeleton.Plot plot){
        var site=plot.site();var box=horizontalBounds(site);
        var config=com.buildgen.plan.BuildingBlueprintRegistry.configFor(plot.request().id());
        var roof=config.roof();
        int rise=Math.max(box.width(),box.height());
        for(var profiles:List.of(roof.rooms(),roof.profiles()))for(var profile:profiles.values())
            for(var patterns:profile.sections().values())for(var pattern:patterns)for(var cell:pattern.cells())
                rise=Math.max(rise,cell.relativeY()+1);
        int floor=site.groundY()-1;
        int top=floor+config.storeyHeight()*site.plan().floors()+rise;
        return new BoundingBox(box.x0(),floor-1,box.z0(),box.x1()-1,top,box.z1()-1);
    }

    static List<TrialPiece> pieces(VillageTrial.Published plan, StructurePieceType type,int radius) {
        var pieces = new ArrayList<TrialPiece>();
        var occupied = new HashSet<BlockPos>();
        var center = plan.centerChunk();
        var chunks = plan.workChunks().stream()
                .filter(pos->pos.getChessboardDistance(center)<=radius)
                .sorted(Comparator.comparingInt((ChunkPos pos) -> pos.x).thenComparingInt(pos -> pos.z)).toList();
        for (var chunk : chunks) {
            for (var write : plan.blocks().slice(chunk)) if (!write.state().isAir()) occupied.add(write.pos());
        }

        // 公共地块的模板会裁切和重定位，只有实际施工切片能代表其几何。
        for (var plot : plan.outdoors().works().plan().plots()) {
            if (plot.request().role() != VillageSkeleton.Role.HOUSE && plot.request().role() != VillageSkeleton.Role.LANDMARK)
                continue;
            if(plan.detail()!=null){
                var box=envelope(plot);
                int padding=Math.min(radius,PlainsPlanner.WORK_RADIUS)*16;
                int x0=Math.max(box.minX(),center.getMinBlockX()-padding),x1=Math.min(box.maxX(),center.getMaxBlockX()+padding);
                int z0=Math.max(box.minZ(),center.getMinBlockZ()-padding),z1=Math.min(box.maxZ(),center.getMaxBlockZ()+padding);
                if(x0<=x1 && z0<=z1)pieces.add(new TrialPiece(type,plot.request().id(),new BoundingBox(x0,box.minY(),z0,x1,box.maxY(),z1)));
                continue;
            }
            var positions = new ArrayList<BlockPos>();
            for (var block : plot.site().blocks()) {
                var grid = block.pos();
                var pos = new BlockPos(grid.x(), grid.y(), grid.z());
                if (occupied.remove(pos)) positions.add(pos);
            }
            BoundingBox.encapsulatingPositions(positions)
                    .ifPresent(bounds -> pieces.add(new TrialPiece(type, plot.request().id(), bounds)));
        }
        for (var chunk : chunks) {
            var positions = plan.blocks().slice(chunk).stream().map(VillageBlocks.Write::pos)
                    .filter(occupied::contains).toList();
            BoundingBox.encapsulatingPositions(positions)
                    .ifPresent(bounds -> pieces.add(new TrialPiece(type, "works", bounds)));
        }
        return List.copyOf(pieces);
    }

    @Override
    protected void addAdditionalSaveData(StructurePieceSerializationContext context, CompoundTag tag) {
        tag.putString(KIND_TAG, kind);
        if (!revision.isEmpty()) tag.putString("BuildGenRevision",revision);
    }

    @Override
    public void postProcess(WorldGenLevel level, StructureManager structures, ChunkGenerator generator, RandomSource random,
                            BoundingBox chunkBounds, ChunkPos chunk, BlockPos pivot) {
        // VillageTrial.afterCarvers 是施工唯一入口；这里再写会绕过地表适配和原版结构冲突检查。
    }
}
