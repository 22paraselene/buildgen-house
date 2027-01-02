package com.buildgen.worldgen;

import com.buildgen.BuildGen;
import java.util.function.Supplier;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureType;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacementType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

/** 即使试验关闭，也要能解码已保存的结构。是否产生新起点只由当前世界的发布计划决定。 */
public final class TrialRegistry {
    private static final DeferredRegister<StructureType<?>> TYPES=DeferredRegister.create(Registries.STRUCTURE_TYPE,BuildGen.MODID);
    private static final DeferredRegister<StructurePieceType> PIECES=DeferredRegister.create(Registries.STRUCTURE_PIECE,BuildGen.MODID);
    private static final DeferredRegister<StructurePlacementType<?>> PLACEMENTS=DeferredRegister.create(Registries.STRUCTURE_PLACEMENT,BuildGen.MODID);
    static final Supplier<StructureType<TrialStructure>> STRUCTURE=TYPES.register("village",()->()->TrialStructure.CODEC);
    static final Supplier<StructurePieceType> PIECE=PIECES.register("village_piece",()->TrialPiece::new);
    static final Supplier<StructurePlacementType<TrialPlacement>> PLACEMENT=PLACEMENTS.register("trial_center",()->()->TrialPlacement.CODEC);
    static final class Keys {
        static final ResourceKey<Structure> PLAINS=ResourceKey.create(Registries.STRUCTURE,ResourceLocation.fromNamespaceAndPath(BuildGen.MODID,"village_plains"));
    }
    static final ResourceKey<Structure> KEY=Keys.PLAINS;
    static final ResourceKey<net.minecraft.world.level.levelgen.structure.StructureSet> SET=ResourceKey.create(Registries.STRUCTURE_SET,ResourceLocation.fromNamespaceAndPath(BuildGen.MODID,"trial_villages"));

    private TrialRegistry() {}
    public static void register(IEventBus bus) {
        TYPES.register(bus); PIECES.register(bus); PLACEMENTS.register(bus);
    }
}
