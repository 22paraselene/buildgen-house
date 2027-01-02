package com.buildgen.style;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.ConfigLoader;
import com.buildgen.config.MaterialConfig;
import com.buildgen.config.RoomStructureProfile;
import com.buildgen.config.RoofFoliageProfile;
import com.buildgen.config.SpecialRoomTemplate;
import com.buildgen.plan.DoorProfile;
import java.util.Map;

/**
 * The default prototype style, loaded from the bundled material config. Every
 * slot is pinned to a vanilla block, so the sample houses stay byte-identical
 * across seeds and versions. It is a prototype, not a biome style: future biome
 * packages select their own blocks through tags and this profile is excluded
 * from that selection.
 */
public final class PlainsStyleProfile implements StylePack {
    public static final String ID = "plains";

    private static final StylePack PACK = ConfigLoader.loadBundledStylePack(ID);

    @Override
    public String id() {
        return ID;
    }

    @Override
    public boolean prototype() {
        return PACK.prototype();
    }

    @Override
    public MaterialRules materials() {
        return PACK.materials();
    }

    @Override
    public MaterialConfig material() {
        return PACK.material();
    }

    @Override
    public Map<String, ComponentProfile> components() {
        return PACK.components();
    }

    @Override
    public Map<String, RoomStructureProfile> roomStructures() {
        return PACK.roomStructures();
    }

    @Override
    public Map<String, SpecialRoomTemplate> specialRooms() {
        return PACK.specialRooms();
    }

    @Override
    public Map<String, ComponentProfile> furnitureTemplates() {
        return PACK.furnitureTemplates();
    }

    @Override
    public Map<String, ComponentProfile> cabinetTemplates() {
        return PACK.cabinetTemplates();
    }

    @Override
    public Map<String, ComponentProfile> shackFurnitureTemplates() {
        return PACK.shackFurnitureTemplates();
    }

    @Override
    public Map<String, RoofFoliageProfile> decorations() {
        return PACK.decorations();
    }

    @Override
    public Map<String, String> lootTables() {
        return PACK.lootTables();
    }

    @Override
    public java.util.List<String> colors() {
        return PACK.colors();
    }

    @Override
    public int maxColors() {
        return PACK.maxColors();
    }

    @Override
    public java.util.List<String> woods() {
        return PACK.woods();
    }

    @Override
    public java.util.Set<String> biomes() {
        return PACK.biomes();
    }

    @Override
    public java.util.Set<String> structureTags() {
        return PACK.structureTags();
    }

}
