package com.buildgen.config;

import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.HouseSize;
import com.buildgen.plan.RoomCatalog;
import com.buildgen.plan.RoomType;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.SlotRule;
import com.google.gson.JsonArray;
import net.minecraft.core.Direction;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads the JSON configuration files and projects them onto the runtime data
 * records. Parsing is strict: unknown keys, unknown enum names, missing
 * references, bad weights and unsupported components fail at load time with a
 * {@link ConfigException}, never silently fall back to a default.
 *
 * <p>The bundled files live under {@code /buildgen/configs/}; a datapack loader
 * can feed the same {@code parse*} methods without touching the parser.</p>
 */
public final class ConfigLoader {
    private static final String ROOT = "/buildgen/configs/";

    private ConfigLoader() {
    }

    /** One building plus the material and content files it references. */
    public record Bundle(MaterialConfig material, BuildingConfig building, ContentConfig content) {
    }

    // ------------------------------------------------------------------ load

    public static Bundle loadBundledDefaults() {
        return loadBundle(
                loadBundledMaterial("plains"),
                loadBundledBuilding("house"),
                loadBundledContent("house_content"));
    }

    public static MaterialConfig loadBundledMaterial(String name) {
        return parseMaterial(readResource(ROOT + "material/" + name + ".json"));
    }

    public static BuildingConfig loadBundledBuilding(String name) {
        return parseBuilding(readResource(ROOT + "building/" + name + ".json"));
    }

    public static ContentConfig loadBundledContent(String name) {
        return parseContent(readResource(ROOT + "content/" + name + ".json"));
    }

    public static ComponentProfile loadBundledComponentProfile(String name) {
        return parseComponentProfile(readResource(ROOT + "component/" + name + ".json"));
    }

    public static ComponentProfile parseComponentProfile(String json) {
        JsonObject root = object(json, "component profile");
        strictKeys(root, Set.of("id", "tokens", "glyphSlots", "widths"), "component profile");
        String id = requiredString(root, "id", "component profile");
        Map<ComponentProfile.TokenKind, com.buildgen.style.MaterialSlot> glyphSlots =
                new java.util.EnumMap<>(ComponentProfile.TokenKind.class);
        if (root.has("glyphSlots")) {
            for (Map.Entry<String, JsonElement> entry
                    : requiredObject(root, "glyphSlots", "component '" + id + "'").entrySet()) {
                ComponentProfile.TokenKind kind;
                try {
                    kind = ComponentProfile.TokenKind.valueOf(entry.getKey());
                } catch (IllegalArgumentException failure) {
                    throw new ConfigException("unknown glyph slot kind '" + entry.getKey() + "'");
                }
                glyphSlots.put(kind, materialSlot(entry.getValue().getAsString()));
            }
        }
        JsonObject tokensJson = requiredObject(root, "tokens", "component '" + id + "'");
        Map<Character, ComponentProfile.TokenAction> tokens = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : tokensJson.entrySet()) {
            String key = entry.getKey();
            if (key.length() != 1) {
                throw new ConfigException("component token must be one character: " + key);
            }
            if (!entry.getValue().isJsonPrimitive()
                    || !entry.getValue().getAsJsonPrimitive().isString()) {
                throw new ConfigException("component token '" + key + "' needs a value");
            }
            tokens.put(key.charAt(0), tokenAction(id, key.charAt(0),
                    entry.getValue().getAsString(), glyphSlots));
        }
        List<ComponentProfile.WidthProfile> widths = new ArrayList<>();
        for (JsonElement element : requiredArray(root, "widths", "component '" + id + "'")) {
            JsonObject variant = object(element, "width variant");
            strictKeys(variant, Set.of("width", "sections"), "width variant");
            int width = intValue(variant.get("width"), "width");
            List<ComponentProfile.SectionSpec> sections = new ArrayList<>();
            for (JsonElement sectionElement
                    : requiredArray(variant, "sections", "width " + width)) {
                JsonObject section = object(sectionElement, "section");
                strictKeys(section, Set.of("anchors", "offset", "height", "from", "grid"),
                        "section");
                List<ComponentProfile.Anchor> anchors = new ArrayList<>();
                for (String name : stringList(requiredArray(section, "anchors", "section"))) {
                    try {
                        anchors.add(ComponentProfile.Anchor.valueOf(name));
                    } catch (IllegalArgumentException failure) {
                        throw new ConfigException(
                                "unknown section anchor '" + name + "' in component '" + id + "'");
                    }
                }
                int offset = section.has("offset")
                        ? intValue(section.get("offset"), "offset")
                        : 0;
                if (offset < 0) {
                    throw new ConfigException("section offset must be >= 0");
                }
                ComponentProfile.RoofHeightMode roofHeight = ComponentProfile.RoofHeightMode.PER_COLUMN;
                if (section.has("height")) {
                    String height = requiredString(section, "height", "section");
                    try {
                        roofHeight = ComponentProfile.RoofHeightMode.valueOf(height);
                    } catch (IllegalArgumentException failure) {
                        throw new ConfigException("unknown roof height mode '" + height
                                + "' in component '" + id + "'");
                    }
                }
                ComponentProfile.OffsetFrom from = ComponentProfile.OffsetFrom.FLOOR;
                if (section.has("from")) {
                    String origin = requiredString(section, "from", "section");
                    try {
                        from = ComponentProfile.OffsetFrom.valueOf(origin);
                    } catch (IllegalArgumentException failure) {
                        throw new ConfigException("unknown section offset origin '" + origin
                                + "' in component '" + id + "'");
                    }
                }
                List<String> grid = grid(requiredArray(section, "grid", "section"));
                sections.add(new ComponentProfile.SectionSpec(
                        anchors, offset, roofHeight, from, grid));
            }
            widths.add(new ComponentProfile.WidthProfile(width, sections));
        }
        return new ComponentProfile(id, tokens, glyphSlots, widths);
    }

    /**
     * Parses one token value: a material slot name, AIR, NONE, or a directional
     * spec such as {@code STAIR:EAST:TOP:CHIMNEY_STAIRS} / {@code SLAB:BOTTOM}.
     */
    private static ComponentProfile.TokenAction tokenAction(
            String componentId, char symbol, String value,
            Map<ComponentProfile.TokenKind, com.buildgen.style.MaterialSlot> glyphSlots) {
        if (value.equals("AIR")) {
            return ComponentProfile.TokenAction.air();
        }
        if (value.equals("NONE")) {
            return ComponentProfile.TokenAction.none();
        }
        String[] parts = value.split(":");
        String head = parts[0];
        if (head.equals("STAIR") || head.equals("INVERTED_STAIR")
                || head.equals("SLAB")) {
            ComponentProfile.TokenKind kind = head.equals("SLAB")
                    ? ComponentProfile.TokenKind.SLAB
                    : ComponentProfile.TokenKind.STAIR;
            Direction facing = Direction.NORTH;
            boolean top = head.equals("INVERTED_STAIR");
            com.buildgen.style.MaterialSlot slot = glyphSlots.getOrDefault(kind,
                    kind == ComponentProfile.TokenKind.SLAB
                            ? com.buildgen.style.MaterialSlot.SLAB
                            : com.buildgen.style.MaterialSlot.STAIRS);
            for (int i = 1; i < parts.length; i++) {
                String part = parts[i];
                if (part.equals("TOP")) {
                    top = true;
                } else if (part.equals("BOTTOM")) {
                    top = false;
                } else if (isDirection(part)) {
                    facing = Direction.valueOf(part);
                } else {
                    slot = materialSlot(part);
                }
            }
            return new ComponentProfile.TokenAction(kind, slot, facing, top);
        }
        return ComponentProfile.TokenAction.material(materialSlot(head));
    }

    private static boolean isDirection(String value) {
        return value.equals("NORTH") || value.equals("SOUTH")
                || value.equals("EAST") || value.equals("WEST");
    }

    private static com.buildgen.style.MaterialSlot materialSlot(String name) {
        try {
            return com.buildgen.style.MaterialSlot.valueOf(name);
        } catch (IllegalArgumentException failure) {
            throw new ConfigException("unknown material slot '" + name + "'");
        }
    }

    private static String readResource(String path) {
        try (InputStream stream = ConfigLoader.class.getResourceAsStream(path)) {
            if (stream == null) {
                throw new ConfigException("bundled config resource is missing: " + path);
            }
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                StringBuilder text = new StringBuilder();
                char[] buffer = new char[2048];
                int read;
                while ((read = reader.read(buffer)) >= 0) {
                    text.append(buffer, 0, read);
                }
                return text.toString();
            }
        } catch (IOException failure) {
            throw new ConfigException("cannot read bundled config " + path, failure);
        }
    }

    /** Cross-checks the three references and validates rooms against the catalog. */
    public static Bundle loadBundle(
            MaterialConfig material, BuildingConfig building, ContentConfig content) {
        if (!material.id().equals(building.styleId())) {
            throw new ConfigException("building '" + building.id() + "' references style '"
                    + building.styleId() + "' but the loaded material is '" + material.id() + "'");
        }
        if (!content.id().equals(building.contentId())) {
            throw new ConfigException("building '" + building.id() + "' references content '"
                    + building.contentId() + "' but the loaded content is '" + content.id() + "'");
        }
        validateRooms(building);
        return new Bundle(material, building, content);
    }

    private static void validateRooms(BuildingConfig building) {
        for (BuildingConfig.RoomCount room : building.requiredRooms()) {
            requireSizedRoom(building, room.type(), "required");
        }
        for (BuildingConfig.OptionalRoom room : building.optionalRooms()) {
            requireSizedRoom(building, room.type(), "optional");
        }
    }

    private static void requireSizedRoom(BuildingConfig building, RoomType type, String kind) {
        if (!RoomCatalog.DEFAULT.has(type)) {
            throw new ConfigException("building '" + building.id() + "' names " + kind
                    + " room type " + type + " that the room catalog does not size");
        }
    }

    private static List<String> grid(JsonArray array) {
        List<String> rows = new ArrayList<>();
        for (JsonElement element : array) {
            if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
                throw new ConfigException("a grid row must be a string");
            }
            rows.add(element.getAsString());
        }
        if (rows.isEmpty()) {
            throw new ConfigException("a grid needs at least one row");
        }
        return rows;
    }

    // ------------------------------------------------------------- material

    public static MaterialConfig parseMaterial(String json) {
        JsonObject root = object(json, "material config");
        strictKeys(root, Set.of("id", "prototype", "slots", "biomes"), "material config");
        String id = requiredString(root, "id", "material config");
        boolean prototype = optionalBoolean(root, "prototype", false);
        Set<String> biomes = stringSet(root, "biomes");
        JsonObject slotsJson = requiredObject(root, "slots", "material config '" + id + "'");
        Map<MaterialSlot, SlotRule> slots = new EnumMap<>(MaterialSlot.class);
        for (String key : slotsJson.keySet()) {
            MaterialSlot slot;
            try {
                slot = MaterialSlot.valueOf(key);
            } catch (IllegalArgumentException failure) {
                throw new ConfigException("unknown material slot '" + key + "'");
            }
            try {
                slots.put(slot, parseSlotRule(slot, slotsJson.get(key)));
            } catch (ConfigException failure) {
                throw failure;
            } catch (IllegalArgumentException failure) {
                throw new ConfigException("slot " + slot + ": " + failure.getMessage(), failure);
            }
        }
        return new MaterialConfig(id, prototype, slots, biomes);
    }

    private static SlotRule parseSlotRule(MaterialSlot slot, JsonElement element) {
        JsonObject rule = object(element, "slot " + slot);
        String mode = requiredString(rule, "mode", "slot " + slot);
        return switch (mode) {
            case "fixed" -> {
                strictKeys(rule, Set.of("mode", "id", "properties"), "slot " + slot);
                BlockSpec block = block(requiredString(rule, "id", "slot " + slot));
                if (rule.has("properties")) {
                    Map<String, String> properties = new LinkedHashMap<>();
                    for (Map.Entry<String, JsonElement> entry
                            : requiredObject(rule, "properties", "slot " + slot).entrySet()) {
                        if (!entry.getValue().isJsonPrimitive()
                                || !entry.getValue().getAsJsonPrimitive().isString()) {
                            throw new ConfigException("block property '" + entry.getKey()
                                    + "' in slot " + slot + " must be a string");
                        }
                        properties.put(entry.getKey(), entry.getValue().getAsString());
                    }
                    block = BlockSpec.with(block.id(), properties);
                }
                yield SlotRule.pinned(block);
            }
            case "tag" -> {
                strictKeys(rule, Set.of("mode", "tag", "tags", "customTag", "fallback"),
                        "slot " + slot);
                yield SlotRule.tagged(tagChain(rule, slot), fallbackBlock(rule, slot));
            }
            case "family" -> {
                strictKeys(rule, Set.of(
                        "mode", "family", "tag", "tags", "customTag", "fallback"), "slot " + slot);
                String family = requiredString(rule, "family", "slot " + slot);
                yield SlotRule.family(family, tagChain(rule, slot), fallbackBlock(rule, slot));
            }
            case "palette" -> {
                strictKeys(rule, Set.of("mode", "weights", "fallback"), "slot " + slot);
                yield SlotRule.weighted(parseWeights(rule, slot), fallbackBlock(rule, slot));
            }
            default -> throw new ConfigException("unknown slot mode '" + mode + "' in slot " + slot);
        };
    }

    private static List<String> tagChain(JsonObject rule, MaterialSlot slot) {
        List<String> tags = new ArrayList<>();
        if (rule.has("customTag")) {
            tags.add(requiredString(rule, "customTag", "slot " + slot));
        }
        if (rule.has("tag")) {
            tags.add(requiredString(rule, "tag", "slot " + slot));
        } else if (rule.has("tags")) {
            tags.addAll(stringList(requiredArray(rule, "tags", "slot " + slot)));
        }
        if (tags.isEmpty()) {
            throw new ConfigException("slot " + slot + " needs tag or tags");
        }
        return tags;
    }

    private static BlockSpec fallbackBlock(JsonObject rule, MaterialSlot slot) {
        return block(requiredString(rule, "fallback", "slot " + slot));
    }

    private static Map<BlockSpec, Integer> parseWeights(JsonObject rule, MaterialSlot slot) {
        JsonObject weightsJson = requiredObject(rule, "weights", "slot " + slot);
        Map<BlockSpec, Integer> weights = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : weightsJson.entrySet()) {
            weights.put(block(entry.getKey()), intValue(entry.getValue(),
                    "weight of " + entry.getKey() + " in slot " + slot));
        }
        return weights;
    }

    // ------------------------------------------------------------- building

    public static BuildingConfig parseBuilding(String json) {
        JsonObject root = object(json, "building config");
        strictKeys(root, Set.of(
                "id", "category", "style", "content", "roof",
                "floors", "sizes", "rooms", "components"), "building config");
        String id = requiredString(root, "id", "building config");
        String category = requiredString(root, "category", "building config '" + id + "'");
        String style = requiredString(root, "style", "building config '" + id + "'");
        String content = requiredString(root, "content", "building config '" + id + "'");
        RoofConfig roof = parseRoof(requiredObject(root, "roof", "building config '" + id + "'"));

        List<BuildingConfig.FloorChoice> floors = new ArrayList<>();
        for (JsonElement element : requiredArray(root, "floors", "building config '" + id + "'")) {
            JsonObject floor = object(element, "floor choice");
            strictKeys(floor, Set.of("floors", "weight"), "floor choice");
            floors.add(new BuildingConfig.FloorChoice(
                    intValue(floor.get("floors"), "floors"),
                    intValue(floor.get("weight"), "floor weight")));
        }
        List<BuildingConfig.SizeChoice> sizes = new ArrayList<>();
        for (JsonElement element : requiredArray(root, "sizes", "building config '" + id + "'")) {
            JsonObject size = object(element, "size choice");
            strictKeys(size, Set.of("size", "weight"), "size choice");
            sizes.add(new BuildingConfig.SizeChoice(
                    houseSize(requiredString(size, "size", "size choice")),
                    intValue(size.get("weight"), "size weight")));
        }

        JsonObject rooms = requiredObject(root, "rooms", "building config '" + id + "'");
        strictKeys(rooms, Set.of("required", "optional"), "rooms of '" + id + "'");
        List<BuildingConfig.RoomCount> required = new ArrayList<>();
        for (JsonElement element : requiredArray(rooms, "required", "rooms of '" + id + "'")) {
            JsonObject room = object(element, "required room");
            strictKeys(room, Set.of("id", "type", "count", "components"), "required room");
            RoomType type = roomType(requiredString(room, "type", "required room"));
            String roomId = room.has("id")
                    ? requiredString(room, "id", "required room")
                    : type.name().toLowerCase(java.util.Locale.ROOT);
            int count = room.has("count") ? intValue(room.get("count"), "room count") : 1;
            required.add(new BuildingConfig.RoomCount(
                    roomId, type, count, componentRules(room)));
        }
        List<BuildingConfig.OptionalRoom> optional = new ArrayList<>();
        if (rooms.has("optional")) {
            for (JsonElement element : requiredArray(rooms, "optional", "rooms of '" + id + "'")) {
                JsonObject room = object(element, "optional room");
                strictKeys(room, Set.of(
                        "id", "type", "chance", "maxCount", "sizes", "components"),
                        "optional room");
                RoomType type = roomType(requiredString(room, "type", "optional room"));
                String roomId = room.has("id")
                        ? requiredString(room, "id", "optional room")
                        : type.name().toLowerCase(java.util.Locale.ROOT);
                optional.add(new BuildingConfig.OptionalRoom(
                        roomId, type,
                        room.has("chance")
                                ? intValue(room.get("chance"), "optional room chance") : 100,
                        room.has("maxCount") ? intValue(room.get("maxCount"), "maxCount") : 1,
                        sizeFilter(room), componentRules(room)));
            }
        }

        Map<String, ComponentRule> components = componentRules(root);

        return new BuildingConfig(id, category, style, content, roof, floors, sizes,
                required, optional, components);
    }

    private static RoofConfig parseRoof(JsonObject roof) {
        strictKeys(roof, Set.of("kind", "gableWindows"), "roof");
        String kind = requiredString(roof, "kind", "roof");
        GableWindowRule gable = GableWindowRule.disabled();
        if (roof.has("gableWindows")) {
            JsonObject object = requiredObject(roof, "gableWindows", "roof");
            gable = parseGableWindows(object);
        }
        return new RoofConfig(kind, gable);
    }

    private static GableWindowRule parseGableWindows(JsonObject windows) {
        strictKeys(windows, Set.of(
                "enabled", "chance", "count", "widthPriority", "maxTotal", "height"),
                "gableWindows");
        boolean enabled = optionalBoolean(windows, "enabled", true);
        int chance = windows.has("chance")
                ? intValue(windows.get("chance"), "gable window chance") : 25;
        CountSpec count = windows.has("count")
                ? parseCount(windows.get("count"), "gable window count") : CountSpec.ONE;
        List<Integer> widths = new ArrayList<>();
        if (windows.has("widthPriority")) {
            for (JsonElement element : requiredArray(windows, "widthPriority",
                    "gableWindows")) {
                widths.add(intValue(element, "gable window width"));
            }
        } else {
            widths.addAll(List.of(2, 1));
        }
        int maxTotal = windows.has("maxTotal")
                ? intValue(windows.get("maxTotal"), "gable window maxTotal") : 0;
        if (windows.has("height")) {
            String height = requiredString(windows, "height", "gableWindows");
            if (!height.equals("AUTO")) {
                throw new ConfigException(
                        "gable window height must be AUTO (dynamic in this batch): " + height);
            }
        }
        return new GableWindowRule(enabled, chance, count, widths, maxTotal);
    }

    private static Map<String, ComponentRule> componentRules(JsonObject holder) {
        Map<String, ComponentRule> rules = new LinkedHashMap<>();
        if (!holder.has("components")) {
            return rules;
        }
        for (Map.Entry<String, JsonElement> entry
                : requiredObject(holder, "components", "components").entrySet()) {
            String id = entry.getKey();
            if (!ComponentCatalog.supportsComponent(id)) {
                throw new ConfigException("unknown component '" + id
                        + "'; supported: " + ComponentCatalog.componentIds());
            }
            rules.put(id, parseComponentRule(id, object(entry.getValue(),
                    "component rule '" + id + "'"), false));
        }
        return rules;
    }

    private static ComponentRule parseComponentRule(
            String id, JsonObject rule, boolean storeyRule) {
        Set<String> allowed = new java.util.LinkedHashSet<>(
                Set.of("enabled", "chance", "count", "storeys"));
        if (!storeyRule) {
            allowed.addAll(componentSpecificKeys(id));
        }
        strictKeys(rule, allowed, "component rule '" + id + "'");
        Boolean enabled = rule.has("enabled")
                ? optionalBoolean(rule, "enabled", true) : null;
        Integer chance = rule.has("chance")
                ? intValue(rule.get("chance"), "component chance") : null;
        CountSpec count = rule.has("count")
                ? parseCount(rule.get("count"), "component count") : null;
        Map<Integer, ComponentRule> storeys = new LinkedHashMap<>();
        if (rule.has("storeys")) {
            if (storeyRule) {
                throw new ConfigException("component storeys cannot nest");
            }
            for (Map.Entry<String, JsonElement> entry : requiredObject(
                    rule, "storeys", "component rule '" + id + "'").entrySet()) {
                int storey = parseIntKey(entry.getKey(), "component storey");
                storeys.put(storey, parseComponentRule(id,
                        object(entry.getValue(), "storey rule"), true));
            }
        }
        List<Integer> widthPriority = null;
        Integer storeyLimit = null;
        Boolean fallbackOne = null;
        Integer secondChance = null;
        if (!storeyRule) {
            if (rule.has("widthPriority")) {
                widthPriority = new ArrayList<>();
                for (JsonElement element : requiredArray(rule, "widthPriority",
                        "component rule '" + id + "'")) {
                    widthPriority.add(intValue(element, "widthPriority value"));
                }
            }
            if (rule.has("storeyLimit")) {
                storeyLimit = intValue(rule.get("storeyLimit"), "storeyLimit");
            }
            if (rule.has("fallbackOne")) {
                fallbackOne = optionalBoolean(rule, "fallbackOne", false);
            }
            if (rule.has("secondChance")) {
                secondChance = intValue(rule.get("secondChance"), "secondChance");
            }
        }
        return new ComponentRule(enabled, chance, count, storeys,
                widthPriority, storeyLimit, fallbackOne, secondChance);
    }

    private static Set<String> componentSpecificKeys(String id) {
        return switch (id) {
            case "windows" -> Set.of("widthPriority", "storeyLimit", "fallbackOne");
            case "attic_ladder" -> Set.of("secondChance");
            default -> Set.of();
        };
    }

    private static CountSpec parseCount(JsonElement element, String what) {
        if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber()) {
            return CountSpec.of(intValue(element, what));
        }
        JsonObject object = object(element, what);
        strictKeys(object, Set.of("min", "max"), what);
        int min = intValue(object.get("min"), what + " min");
        int max = intValue(object.get("max"), what + " max");
        return CountSpec.between(min, max);
    }

    private static int parseIntKey(String key, String what) {
        try {
            return Integer.parseInt(key);
        } catch (NumberFormatException failure) {
            throw new ConfigException(what + " must be an integer: " + key);
        }
    }

    private static Set<HouseSize> sizeFilter(JsonObject room) {
        Set<HouseSize> sizes = new LinkedHashSet<>();
        if (room.has("sizes")) {
            for (String name : stringList(requiredArray(room, "sizes", "optional room"))) {
                sizes.add(houseSize(name));
            }
        }
        return sizes;
    }

    private static HouseSize houseSize(String name) {
        try {
            return HouseSize.valueOf(name);
        } catch (IllegalArgumentException failure) {
            throw new ConfigException("unknown house size '" + name + "'");
        }
    }

    private static RoomType roomType(String name) {
        try {
            return RoomType.valueOf(name);
        } catch (IllegalArgumentException failure) {
            throw new ConfigException("unknown room type '" + name + "'");
        }
    }

    // -------------------------------------------------------------- content

    public static ContentConfig parseContent(String json) {
        JsonObject root = object(json, "content config");
        strictKeys(root, Set.of("id", "lootTables", "entityTags", "furnitureTags"),
                "content config");
        String id = requiredString(root, "id", "content config");
        List<String> lootTables = root.has("lootTables")
                ? stringList(requiredArray(root, "lootTables", "content config"))
                : List.of();
        List<String> entityTags = root.has("entityTags")
                ? stringList(requiredArray(root, "entityTags", "content config"))
                : List.of();
        List<String> furnitureTags = root.has("furnitureTags")
                ? stringList(requiredArray(root, "furnitureTags", "content config"))
                : List.of();
        return new ContentConfig(id, lootTables, entityTags, furnitureTags);
    }

    // ---------------------------------------------------------------- utils

    private static JsonObject object(String json, String what) {
        JsonElement parsed;
        try {
            parsed = JsonParser.parseString(json);
        } catch (JsonParseException failure) {
            throw new ConfigException(what + " is not valid JSON: " + failure.getMessage(), failure);
        }
        return object(parsed, what);
    }

    private static JsonObject object(JsonElement element, String what) {
        if (element == null || !element.isJsonObject()) {
            throw new ConfigException(what + " must be a JSON object");
        }
        return element.getAsJsonObject();
    }

    private static void strictKeys(JsonObject object, Set<String> allowed, String what) {
        for (String key : object.keySet()) {
            if (!allowed.contains(key)) {
                throw new ConfigException(what + " has unknown field '" + key + "'");
            }
        }
    }

    private static String requiredString(JsonObject object, String field, String what) {
        JsonElement element = object.get(field);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            throw new ConfigException(what + " needs a string field '" + field + "'");
        }
        String value = element.getAsString();
        if (value.isBlank()) {
            throw new ConfigException(what + " has a blank field '" + field + "'");
        }
        return value;
    }

    private static boolean optionalBoolean(JsonObject object, String field, boolean fallback) {
        JsonElement element = object.get(field);
        if (element == null) {
            return fallback;
        }
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isBoolean()) {
            throw new ConfigException("field '" + field + "' must be a boolean");
        }
        return element.getAsBoolean();
    }

    private static int intValue(JsonElement element, String what) {
        if (element == null || !element.isJsonPrimitive()
                || !element.getAsJsonPrimitive().isNumber()) {
            throw new ConfigException(what + " must be a number");
        }
        int value = element.getAsInt();
        if (value != element.getAsDouble()) {
            throw new ConfigException(what + " must be an integer");
        }
        return value;
    }

    private static JsonArray requiredArray(JsonObject object, String field, String what) {
        JsonElement element = object.get(field);
        if (element == null || !element.isJsonArray()) {
            throw new ConfigException(what + " needs an array field '" + field + "'");
        }
        return element.getAsJsonArray();
    }

    private static JsonObject requiredObject(JsonObject object, String field, String what) {
        JsonElement element = object.get(field);
        if (element == null || !element.isJsonObject()) {
            throw new ConfigException(what + " needs an object field '" + field + "'");
        }
        return element.getAsJsonObject();
    }

    private static Set<String> stringSet(JsonObject object, String field) {
        Set<String> values = new LinkedHashSet<>();
        if (object.has(field)) {
            for (String value : stringList(requiredArray(object, field, "config"))) {
                values.add(value);
            }
        }
        return values;
    }

    private static List<String> stringList(JsonArray array) {
        List<String> values = new ArrayList<>();
        for (JsonElement element : array) {
            if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
                throw new ConfigException("expected a string in array");
            }
            values.add(element.getAsString());
        }
        return values;
    }

    private static BlockSpec block(String id) {
        if (!id.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) {
            throw new ConfigException("invalid block id '" + id + "'");
        }
        return BlockSpec.of(id);
    }
}
