package com.buildgen.worldgen;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.mixin.SinglePoolElementAccessor;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

/** New roads protect every piece. Only saved v2 pairs reconstruct the original template streets. */
record TaggedVillage(ChunkPos anchor, CellSet streets, List<RectInt> protectedAreas) {
    TaggedVillage { protectedAreas=List.copyOf(protectedAreas); }

    static Optional<TaggedVillage> footprint(StructureStart start){
        if(start==null || !start.isValid())return Optional.empty();
        var areas=new ArrayList<RectInt>();
        for(var piece:start.getPieces()){
            var b=piece.getBoundingBox();
            areas.add(new RectInt(b.minX(),Math.addExact(b.maxX(),1),b.minZ(),Math.addExact(b.maxZ(),1)));
        }
        return areas.isEmpty()?Optional.empty():Optional.of(new TaggedVillage(start.getChunkPos(),CellSet.builder().build(),areas));
    }

    static Optional<TaggedVillage> inspect(ServerLevel level, StructureStart start) {
        if (start==null || !start.isValid()) return Optional.empty();
        var manager=level.getServer().getStructureManager();
        var streets=CellSet.builder();
        var areas=new ArrayList<RectInt>();
        for (var part:start.getPieces()) {
            var box=part.getBoundingBox();
            var area=new RectInt(box.minX(),Math.addExact(box.maxX(),1),box.minZ(),Math.addExact(box.maxZ(),1));
            if (part instanceof PoolElementStructurePiece piece && piece.getElement() instanceof SinglePoolElementAccessor accessor) {
                var id=accessor.buildgen$template().left().orElse(null);
                var materials=roadMaterials(id);
                if (!materials.isEmpty()) {
                    var template=manager.get(id).orElse(null);
                    if (template!=null) {
                        var cells=streetColumns(template,piece.getPosition(),piece.getRotation(),materials);
                        if (!cells.isEmpty()) {
                            for (var row:cells.rectangles()) streets.add(row);
                            continue;
                        }
                    }
                }
            }
            areas.add(area);
        }
        var protectedCells=CellSet.of(areas.toArray(RectInt[]::new));
        var usable=streets.build().difference(protectedCells);
        return usable.isEmpty()?Optional.empty():Optional.of(new TaggedVillage(start.getChunkPos(),usable,areas));
    }

    static List<Block> roadMaterials(ResourceLocation id) {
        if (id==null) return List.of();
        var path=id.getPath();
        if (!List.of(path.split("/")).contains("streets")) return List.of();
        // Vanilla desert templates author sandstone; the other four author dirt path.
        // Unknown packs can expose their public route through explicit path blocks.
        return id.getNamespace().equals("minecraft") && path.startsWith("village/desert/")
                ? List.of(Blocks.SMOOTH_SANDSTONE) : List.of(Blocks.DIRT_PATH);
    }

    static CellSet streetColumns(StructureTemplate template, BlockPos origin, Rotation rotation, List<Block> materials) {
        var settings=new StructurePlaceSettings().setRotation(rotation);
        var cells=CellSet.builder();
        for (var material:materials) for (var block:template.filterBlocks(origin,settings,material)) {
            var p=block.pos();
            cells.add(new RectInt(p.getX(),p.getX()+1,p.getZ(),p.getZ()+1));
        }
        return cells.build();
    }
}
