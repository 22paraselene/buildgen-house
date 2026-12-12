package com.buildgen.config;

import java.util.List;

/**
 * Optional content a building may place: loot tables, entity tags and
 * furniture/decor tags. It is kept separate from structure and materials so one
 * content package can serve many buildings and one building can swap content
 * without touching geometry or blocks.
 *
 * <p>Nothing consumes these entries yet; chests, entities and furniture are not
 * implemented. The file exists as the third reference the building config
 * carries, so the schema does not have to change when they land.</p>
 */
public record ContentConfig(
        String id,
        List<String> lootTables,
        List<String> entityTags,
        List<String> furnitureTags) {

    public ContentConfig {
        if (id == null || id.isBlank()) {
            throw new ConfigException("content config id must not be blank");
        }
        lootTables = requireIds(lootTables, "loot table");
        entityTags = requireIds(entityTags, "entity tag");
        furnitureTags = requireIds(furnitureTags, "furniture tag");
    }

    private static List<String> requireIds(List<String> ids, String what) {
        if (ids == null) {
            throw new ConfigException("content config needs a " + what + " list");
        }
        for (String id : ids) {
            if (id == null || id.isBlank()) {
                throw new ConfigException(what + " id must not be blank");
            }
        }
        return List.copyOf(ids);
    }
}