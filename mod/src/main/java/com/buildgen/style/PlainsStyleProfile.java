package com.buildgen.style;

import com.buildgen.plan.BlockSpec;
import java.util.EnumMap;
import java.util.Map;

/**
 * The default prototype style. Every slot is pinned to a vanilla block, so the
 * sample houses stay byte-identical across seeds and versions. It is a
 * prototype, not a biome style: future biome packages select their own blocks
 * through tags and this profile is excluded from that selection.
 */
public final class PlainsStyleProfile implements StyleProfile {
    public static final String ID = "plains";

    private static final MaterialRules MATERIALS = rules();

    private static MaterialRules rules() {
        Map<MaterialSlot, SlotRule> rules = new EnumMap<>(MaterialSlot.class);
        rules.put(MaterialSlot.FOUNDATION, SlotRule.pinned(BlockSpec.of("minecraft:cobblestone")));
        rules.put(MaterialSlot.FLOOR, SlotRule.pinned(BlockSpec.of("minecraft:oak_planks")));
        rules.put(MaterialSlot.WALL, SlotRule.pinned(BlockSpec.of("minecraft:oak_planks")));
        rules.put(MaterialSlot.CORNER_POST, SlotRule.pinned(BlockSpec.of("minecraft:oak_log")));
        rules.put(MaterialSlot.ROOF_SURFACE, SlotRule.pinned(BlockSpec.of("minecraft:spruce_planks")));
        rules.put(MaterialSlot.ROOF_STAIRS, SlotRule.pinned(BlockSpec.of("minecraft:spruce_stairs")));
        rules.put(MaterialSlot.ROOF_SLAB, SlotRule.pinned(BlockSpec.of("minecraft:spruce_slab")));
        rules.put(MaterialSlot.GLASS, SlotRule.pinned(BlockSpec.of("minecraft:glass")));
        rules.put(MaterialSlot.DOOR, SlotRule.pinned(BlockSpec.of("minecraft:oak_door")));
        rules.put(MaterialSlot.STAIRS, SlotRule.pinned(BlockSpec.of("minecraft:oak_stairs")));
        rules.put(MaterialSlot.SLAB, SlotRule.pinned(BlockSpec.of("minecraft:oak_slab")));
        rules.put(MaterialSlot.FENCE, SlotRule.pinned(BlockSpec.of("minecraft:oak_fence")));
        rules.put(MaterialSlot.GLASS_PANE, SlotRule.pinned(BlockSpec.of("minecraft:glass_pane")));
        rules.put(MaterialSlot.VALLEY_MARKER, SlotRule.pinned(BlockSpec.of("minecraft:tripwire")));
        return MaterialRules.of(rules);
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public boolean prototype() {
        return true;
    }

    @Override
    public MaterialRules materials() {
        return MATERIALS;
    }
}