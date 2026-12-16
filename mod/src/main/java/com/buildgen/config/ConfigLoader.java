package com.buildgen.config;

import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.DoorKind;
import com.buildgen.plan.DoorProfile;
import com.buildgen.plan.HouseSize;
import com.buildgen.plan.RoomCatalog;
import com.buildgen.plan.RoomDimensions;
import com.buildgen.plan.RoomType;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.SlotRule;
import com.buildgen.style.LoadedStylePack;
import com.buildgen.style.StylePack;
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
import java.net.JarURLConnection;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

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
        StylePack pack = loadBundledStylePack("plains");
        return loadBundle(
                pack,
                loadBundledBuilding("house"),
                loadBundledContent("house_content"));
    }

    public static MaterialConfig loadBundledMaterial(String name) {
        return loadBundledStylePack(name).material();
    }

    public static BuildingConfig loadBundledBuilding(String name) {
        String path = ROOT + "building/" + name + ".json";
        if (ConfigLoader.class.getResource(path) != null) {
            return parseBuilding(readResource(path));
        }
        for (BuildingConfig config : loadBundledBuildings()) {
            if (config.id().equals(name)) {
                return config;
            }
        }
        return parseBuilding(readResource(path));
    }

    /** All building config files under {@code /buildgen/configs/building/}. */
    public static List<BuildingConfig> loadBundledBuildings() {
        List<BuildingConfig> configs = new ArrayList<>();
        for (String name : listBundledResourceNames("building")) {
            configs.add(parseBuilding(readResource(ROOT + "building/" + name)));
        }
        if (configs.isEmpty()) {
            // Last-resort compatibility when a loader hides directory listings.
            for (String name : List.of("house", "house_chimney")) {
                String path = ROOT + "building/" + name + ".json";
                if (ConfigLoader.class.getResource(path) != null) {
                    configs.add(parseBuilding(readResource(path)));
                }
            }
        }
        return List.copyOf(configs);
    }

    private static List<String> listBundledResourceNames(String directory) {
        String resourcePath = ROOT + directory;
        URL url = ConfigLoader.class.getResource(resourcePath);
        String prefix = resourcePath.substring(1) + "/";
        List<String> names = new ArrayList<>();
        try {
            if (url != null && "file".equals(url.getProtocol())) {
                collectDirectoryNames(Path.of(url.toURI()), names);
            } else if (url != null && "jar".equals(url.getProtocol())) {
                JarURLConnection connection = (JarURLConnection) url.openConnection();
                collectJarNames(connection.getJarFile(), prefix, names);
            }
            if (names.isEmpty()) {
                // Mod loaders may expose resources through a custom URL protocol;
                // fall back to the mod jar that owns this class.
                var codeSource = ConfigLoader.class.getProtectionDomain().getCodeSource();
                URL location = codeSource == null ? null : codeSource.getLocation();
                if (location != null) {
                    Path source = Path.of(location.toURI());
                    if (Files.isRegularFile(source)) {
                        try (JarFile jar = new JarFile(source.toFile())) {
                            collectJarNames(jar, prefix, names);
                        }
                    } else if (Files.isDirectory(source)) {
                        Path path = source.resolve(resourcePath.substring(1));
                        collectDirectoryNames(path, names);
                    }
                }
            }
        } catch (IOException | URISyntaxException failure) {
            throw new ConfigException("cannot list bundled config directory " + resourcePath,
                    failure);
        }
        names.sort(Comparator.naturalOrder());
        return names;
    }

    private static void collectDirectoryNames(Path directory, List<String> names)
            throws IOException {
        if (!Files.isDirectory(directory)) {
            return;
        }
        try (Stream<Path> files = Files.list(directory)) {
            files.filter(Files::isRegularFile)
                    .map(path -> path.getFileName().toString())
                    .filter(name -> name.endsWith(".json"))
                    .forEach(names::add);
        }
    }

    private static void collectJarNames(JarFile jar, String prefix, List<String> names) {
        var entries = jar.entries();
        while (entries.hasMoreElements()) {
            JarEntry entry = entries.nextElement();
            String name = entry.getName();
            if (entry.isDirectory() || !name.startsWith(prefix)
                    || !name.endsWith(".json")) {
                continue;
            }
            String remainder = name.substring(prefix.length());
            if (!remainder.isEmpty() && !remainder.contains("/")) {
                names.add(remainder);
            }
        }
    }

    public static ContentConfig loadBundledContent(String name) {
        return parseContent(readResource(ROOT + "content/" + name + ".json"));
    }

    public static ComponentProfile loadBundledComponentProfile(String name) {
        return loadBundledStylePack("plains").component(name);
    }

    /** Loads one {@code styles/<name>} package: pack metadata, material, profiles. */
    public static StylePack loadBundledStylePack(String name) {
        String base = ROOT + "styles/" + name + "/";
        JsonObject pack = object(readResource(base + "pack.json"),
                "style pack '" + name + "'");
          strictKeys(pack, Set.of(
                  "prototype", "biomes", "components", "roomStructures", "specialRooms"),
                "style pack '" + name + "'");
        boolean prototype = optionalBoolean(pack, "prototype", false);
        Set<String> biomes = stringSet(pack, "biomes");
        MaterialConfig material = parseStyleMaterial(
                readResource(base + "material.json"), name, prototype, biomes);
        Map<String, ComponentProfile> components = new LinkedHashMap<>();
        if (pack.has("components")) {
            for (String profile : stringList(requiredArray(
                    pack, "components", "style pack '" + name + "'"))) {
                components.put(profile, parseComponentProfile(
                        readResource(base + "components/" + profile + ".json")));
            }
        }
        Map<String, RoomStructureProfile> roomStructures = new LinkedHashMap<>();
        if (pack.has("roomStructures")) {
            for (String profile : stringList(requiredArray(
                    pack, "roomStructures", "style pack '" + name + "'"))) {
                roomStructures.put(profile, parseRoomStructureProfile(
                        readResource(base + "room_structures/" + profile + ".json")));
            }
        }
        Map<String, SpecialRoomTemplate> specialRooms = new LinkedHashMap<>();
        if (pack.has("specialRooms")) {
            for (String profile : stringList(requiredArray(
                    pack, "specialRooms", "style pack '" + name + "'"))) {
                specialRooms.put(profile, parseSpecialRoomTemplate(profile, readResource(
                        base + "special_rooms/" + profile + ".json")));
            }
        }
        return new LoadedStylePack(
                name, prototype, biomes, material, components, roomStructures, specialRooms);
    }

    private static MaterialConfig parseStyleMaterial(
            String json, String id, boolean prototype, Set<String> biomes) {
        JsonObject root = object(json, "style material");
        strictKeys(root, Set.of("slots"), "style material");
        Map<MaterialSlot, SlotRule> slots = parseSlots(root, "style material");
        return new MaterialConfig(id, prototype, slots, biomes);
    }

    public static RoomStructureProfile parseRoomStructureProfile(String json) {
        JsonObject root = object(json, "room structure profile");
        strictKeys(root, Set.of("id", "base", "tokens", "glyphSlots", "sections",
                        "center"),
                "room structure profile");
        String id = requiredString(root, "id", "room structure profile");
        com.buildgen.style.MaterialSlot base = root.has("base")
                ? materialSlot(requiredString(root, "base", "room structure base"))
                : com.buildgen.style.MaterialSlot.WALL;
        Map<ComponentProfile.TokenKind, com.buildgen.style.MaterialSlot> glyphSlots =
                new java.util.EnumMap<>(ComponentProfile.TokenKind.class);
        if (root.has("glyphSlots")) {
            for (Map.Entry<String, JsonElement> entry
                    : requiredObject(root, "glyphSlots", "room structure '" + id + "'").entrySet()) {
                ComponentProfile.TokenKind kind;
                try {
                    kind = ComponentProfile.TokenKind.valueOf(entry.getKey());
                } catch (IllegalArgumentException failure) {
                    throw new ConfigException("unknown glyph slot kind '" + entry.getKey() + "'");
                }
                glyphSlots.put(kind, materialSlot(entry.getValue().getAsString()));
            }
        }
        Map<Character, ComponentProfile.TokenAction> tokens = new LinkedHashMap<>();
        if (root.has("tokens")) {
            JsonObject tokensJson = requiredObject(root, "tokens", "room structure '" + id + "'");
            for (Map.Entry<String, JsonElement> entry : tokensJson.entrySet()) {
                String key = entry.getKey();
                if (key.length() != 1) {
                    throw new ConfigException(
                            "room structure token must be one character: " + key);
                }
                tokens.put(key.charAt(0),
                        tokenAction(id, key.charAt(0), entry.getValue(), glyphSlots));
            }
        }
        List<RoomStructureProfile.Slice> slices = new ArrayList<>();
        if (root.has("sections")) {
            for (JsonElement element : requiredArray(root, "sections",
                    "room structure '" + id + "'")) {
                JsonObject section = object(element, "room structure section");
                strictKeys(section, Set.of("anchors", "offset", "from",
                        "corner", "edge", "center"), "room structure section");
                List<ComponentProfile.Anchor> anchors = new ArrayList<>();
                for (String name : stringList(requiredArray(section, "anchors",
                        "room structure section"))) {
                    try {
                        anchors.add(ComponentProfile.Anchor.valueOf(name));
                    } catch (IllegalArgumentException failure) {
                        throw new ConfigException(
                                "unknown room structure anchor '" + name + "'");
                    }
                }
                int offset = section.has("offset")
                        ? intValue(section.get("offset"), "room structure offset") : 0;
                ComponentProfile.OffsetFrom from = section.has("from")
                        ? offsetFrom(requiredString(section, "from", "room structure section"))
                        : ComponentProfile.OffsetFrom.FLOOR;
                RoomStructureProfile.Tile corner = new RoomStructureProfile.Tile(
                        grid(requiredArray(section, "corner", "room structure section")));
                RoomStructureProfile.Tile edge = new RoomStructureProfile.Tile(
                        grid(requiredArray(section, "edge", "room structure section")));
                RoomStructureProfile.Tile center = new RoomStructureProfile.Tile(
                        grid(requiredArray(section, "center", "room structure section")));
                slices.add(new RoomStructureProfile.Slice(
                        anchors, offset, from, corner, edge, center));
            }
        }
        boolean centerWorldTiled = root.has("center")
                && optionalBoolean(root, "center", false);
        return new RoomStructureProfile(id, base, tokens, glyphSlots, slices,
                centerWorldTiled);
    }

    /** Parses one special-room template body; {@code id} is the pack profile key. */
    public static SpecialRoomTemplate parseSpecialRoomTemplate(String id, String json) {
        JsonObject root = object(json, "special room template '" + id + "'");
        strictKeys(root, Set.of("kind", "size", "storeys", "optional", "joinable", "join",
                "mergeIntoHost", "roomType", "roomStructure"), "special room template '" + id + "'");
        String kind = requiredString(root, "kind", "special room template '" + id + "'");
        JsonObject size = requiredObject(root, "size", "special room template '" + id + "'");
        int width = intValue(size.get("width"), "special room width");
        int depth = intValue(size.get("depth"), "special room depth");
        List<Integer> storeys = new ArrayList<>();
        for (JsonElement element : requiredArray(
                root, "storeys", "special room template '" + id + "'")) {
            storeys.add(intValue(element, "special room storey"));
        }
        boolean optional = optionalBoolean(root, "optional", false);
        boolean joinable = optionalBoolean(root, "joinable", false);
        SpecialRoomTemplate.PlaneSide joinSide = null;
        if (root.has("join")) {
            JsonObject join = requiredObject(root, "join", "special room template '" + id + "'");
            strictKeys(join, Set.of("side"), "special room join");
            joinSide = planeSide(requiredString(join, "side", "special room join"));
        }
        boolean mergeIntoHost = optionalBoolean(root, "mergeIntoHost", false);
        com.buildgen.plan.RoomType roomType = root.has("roomType")
                ? roomType(requiredString(root, "roomType", "special room template '" + id + "'"))
                : null;
        RoomStructureRef roomStructure = root.has("roomStructure")
                ? parseRoomStructureRef(requiredObject(root, "roomStructure",
                        "special room template '" + id + "'"))
                : null;
        SpecialRoomTemplate template = new SpecialRoomTemplate(id, kind, width, depth, storeys,
                optional, joinable, joinSide, mergeIntoHost, roomType, roomStructure);
        // Kind registration and fixed stair-variant size checks live with the
        // handler: the config layer must not grow a second stair-size table.
        com.buildgen.plan.SpecialRoomHandler.validateTemplate(template);
        return template;
    }

    private static SpecialRoomTemplate.PlaneSide planeSide(String name) {
        try {
            return SpecialRoomTemplate.PlaneSide.valueOf(name.toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException failure) {
            throw new ConfigException(
                    "unknown special room plane side '" + name
                            + "'; supported: TOP, BOTTOM, LEFT, RIGHT");
        }
    }

    private static ComponentProfile.OffsetFrom offsetFrom(String origin) {
        try {
            return ComponentProfile.OffsetFrom.valueOf(origin);
        } catch (IllegalArgumentException failure) {
            throw new ConfigException("unknown section offset origin '" + origin);
        }
    }

    public static ComponentProfile parseComponentProfile(String json) {
        JsonObject root = object(json, "component profile");
        strictKeys(root, Set.of("id", "tokens", "glyphSlots", "widths",
                "wallLine", "replaceModes", "origin"), "component profile");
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
              tokens.put(key.charAt(0), tokenAction(id, key.charAt(0),
                      entry.getValue(), glyphSlots));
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
        Integer wallLine = root.has("wallLine")
                ? intValue(root.get("wallLine"), "component wallLine") : null;
        Integer originRow = null;
        Integer originColumn = null;
        if (root.has("origin")) {
            JsonElement origin = root.get("origin");
            if (origin.isJsonArray()) {
                JsonArray pair = origin.getAsJsonArray();
                if (pair.size() != 2) {
                    throw new ConfigException(
                            "component origin array must contain [row, col]");
                }
                originRow = intValue(pair.get(0), "component origin row");
                originColumn = intValue(pair.get(1), "component origin col");
            } else if (origin.isJsonObject()) {
                JsonObject point = origin.getAsJsonObject();
                strictKeys(point, Set.of("row", "col"), "component origin");
                originRow = intValue(point.get("row"), "component origin row");
                originColumn = intValue(point.get("col"), "component origin col");
            } else {
                throw new ConfigException("component origin must be [row, col] or {row,col}");
            }
        }
        Map<Character, Integer> replaceModes = new LinkedHashMap<>();
        if (root.has("replaceModes")) {
            JsonObject modes = requiredObject(root, "replaceModes",
                    "component '" + id + "'");
            for (Map.Entry<String, JsonElement> entry : modes.entrySet()) {
                String key = entry.getKey();
                if (key.length() != 1) {
                    throw new ConfigException(
                            "replaceModes key must be one character: " + key);
                }
                replaceModes.put(key.charAt(0),
                        intValue(entry.getValue(), "replaceModes value for " + key));
            }
        }
        return new ComponentProfile(id, tokens, glyphSlots, widths, wallLine, replaceModes,
                originRow, originColumn);
    }

    /**
     * Parses one token value: a short string form ({@code AIR}, {@code NONE}, a
     * material slot, or {@code STAIR:EAST:TOP:CHIMNEY_STAIRS} / {@code SLAB:BOTTOM}),
     * or an explicit state object with kind/slot/facing/half/shape/waterlogged/properties.
     */
    private static ComponentProfile.TokenAction tokenAction(
            String componentId, char symbol, JsonElement element,
            Map<ComponentProfile.TokenKind, com.buildgen.style.MaterialSlot> glyphSlots) {
        if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
            return stringTokenAction(element.getAsString(), glyphSlots);
        }
        if (!element.isJsonObject()) {
            throw new ConfigException("component token '" + symbol + "' needs a string or object");
        }
        JsonObject value = object(element, "component token '" + symbol + "'");
          strictKeys(value, Set.of("kind", "slot", "facing", "half", "hinge", "shape",
                  "waterlogged", "properties"), "component token '" + symbol + "'");
        String kindName = requiredString(value, "kind", "component token '" + symbol + "'");
        ComponentProfile.TokenKind kind;
        try {
            kind = ComponentProfile.TokenKind.valueOf(kindName);
        } catch (IllegalArgumentException failure) {
            throw new ConfigException("unknown token kind '" + kindName
                    + "' in component '" + componentId + "'");
        }
        if (kind == ComponentProfile.TokenKind.AIR || kind == ComponentProfile.TokenKind.NONE) {
            if (value.has("slot") || value.has("facing") || value.has("half")
                    || value.has("hinge")
                      || value.has("shape") || value.has("waterlogged") || value.has("properties")) {
                throw new ConfigException("token kind " + kind + " cannot carry block state");
            }
            return kind == ComponentProfile.TokenKind.AIR
                    ? ComponentProfile.TokenAction.air()
                    : ComponentProfile.TokenAction.none();
        }
        if (kind == ComponentProfile.TokenKind.MATERIAL && !value.has("slot")) {
            throw new ConfigException(
                    "token kind MATERIAL needs an explicit slot: " + symbol);
        }
        com.buildgen.style.MaterialSlot slot = value.has("slot")
                ? materialSlot(requiredString(value, "slot", "component token '" + symbol + "'"))
                : glyphSlots.getOrDefault(kind,
                        kind == ComponentProfile.TokenKind.SLAB
                                ? com.buildgen.style.MaterialSlot.SLAB
                                : com.buildgen.style.MaterialSlot.STAIRS);
          Map<String, String> properties = new LinkedHashMap<>();
        if (value.has("shape")) {
            properties.put("shape", requiredString(value, "shape", "component token '" + symbol + "'"));
        }
          if (value.has("waterlogged")) {
              boolean logged = optionalBoolean(value, "waterlogged", false);
              properties.put("waterlogged", Boolean.toString(logged));
          }
          if (kind == ComponentProfile.TokenKind.DOOR) {
              if (value.has("facing")) {
                  throw new ConfigException(
                          "DOOR facing follows the placement; do not author a facing field");
              }
              if (value.has("half")) {
                  String half = requiredString(value, "half", "component token '" + symbol + "'")
                          .toLowerCase(java.util.Locale.ROOT);
                  if (!half.equals("lower") && !half.equals("upper")
                          && !half.equals("bottom") && !half.equals("top")) {
                      throw new ConfigException("DOOR half must be lower or upper: " + half);
                  }
                  properties.put("half", half.equals("top") || half.equals("upper")
                          ? "upper" : "lower");
              }
              if (value.has("hinge")) {
                  String hinge = requiredString(value, "hinge", "component token '" + symbol + "'")
                          .toLowerCase(java.util.Locale.ROOT);
                  if (!hinge.equals("left") && !hinge.equals("right")) {
                      throw new ConfigException("DOOR hinge must be left or right: " + hinge);
                  }
                  properties.put("hinge", hinge);
              }
              if (value.has("properties")) {
                  for (Map.Entry<String, JsonElement> entry
                          : requiredObject(value, "properties",
                                  "component token '" + symbol + "'").entrySet()) {
                      JsonElement property = entry.getValue();
                      if (!property.isJsonPrimitive()
                              || !property.getAsJsonPrimitive().isString()) {
                          throw new ConfigException("component token '" + symbol
                                  + "' property '" + entry.getKey() + "' must be a string");
                      }
                      properties.put(entry.getKey(), property.getAsString());
                  }
              }
              return new ComponentProfile.TokenAction(
                      kind, slot, null, false, properties);
          }
          if (value.has("hinge")) {
              throw new ConfigException("hinge is only valid for DOOR tokens");
          }
        if (value.has("properties")) {
            for (Map.Entry<String, JsonElement> entry
                    : requiredObject(value, "properties", "component token '" + symbol + "'")
                            .entrySet()) {
                JsonElement property = entry.getValue();
                if (!property.isJsonPrimitive()
                        || !property.getAsJsonPrimitive().isString()) {
                    throw new ConfigException("component token '" + symbol
                            + "' property '" + entry.getKey() + "' must be a string");
                }
                properties.put(entry.getKey(), property.getAsString());
            }
        }
        if (kind == ComponentProfile.TokenKind.MATERIAL) {
            if (value.has("facing") || value.has("half")) {
                // MATERIAL has no orientation/half typed fields; put explicit
                // properties in its properties map instead.
                throw new ConfigException(
                        "token kind MATERIAL has no facing/half field; use properties");
            }
            return ComponentProfile.TokenAction.material(slot, properties);
        }
        Direction facing = value.has("facing")
                ? direction(requiredString(value, "facing", "component token '" + symbol + "'"))
                : Direction.NORTH;
        boolean top = false;
        if (value.has("half")) {
            String half = requiredString(value, "half", "component token '" + symbol + "'");
            if (half.equals("TOP")) {
                top = true;
            } else if (!half.equals("BOTTOM")) {
                throw new ConfigException("token half must be TOP or BOTTOM: " + half);
            }
        }
        return new ComponentProfile.TokenAction(kind, slot, facing, top, properties);
    }

    private static ComponentProfile.TokenAction stringTokenAction(
            String value,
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
            Map<String, String> properties = new LinkedHashMap<>();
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
                } else if (part.equals("WATERLOGGED") || part.equals("WET")) {
                    properties.put("waterlogged", "true");
                } else if (part.equals("DRY")) {
                    properties.put("waterlogged", "false");
                } else {
                    slot = materialSlot(part);
                }
            }
            return new ComponentProfile.TokenAction(kind, slot, facing, top, properties);
        }
        return ComponentProfile.TokenAction.material(materialSlot(head));
    }

    private static Direction direction(String name) {
        if (!isDirection(name)) {
            throw new ConfigException("unknown direction '" + name + "'");
        }
        return Direction.valueOf(name);
    }

    private static boolean isDirection(String value) {
        return value.equals("NORTH") || value.equals("SOUTH")
                || value.equals("EAST") || value.equals("WEST");
    }

    private static com.buildgen.style.MaterialSlot materialSlot(String name) {
        try {
            return com.buildgen.style.MaterialSlot.of(name);
        } catch (IllegalArgumentException failure) {
            throw new ConfigException("invalid material slot '" + name + "'");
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
        Map<MaterialSlot, SlotRule> slots = parseSlots(root, "material config '" + id + "'");
        return new MaterialConfig(id, prototype, slots, biomes);
    }

    private static Map<MaterialSlot, SlotRule> parseSlots(JsonObject root, String what) {
        JsonObject slotsJson = requiredObject(root, "slots", what);
        Map<MaterialSlot, SlotRule> slots = new LinkedHashMap<>();
        for (String key : slotsJson.keySet()) {
            MaterialSlot slot = materialSlot(key);
            try {
                slots.put(slot, parseSlotRule(slot, slotsJson.get(key)));
            } catch (ConfigException failure) {
                throw failure;
            } catch (IllegalArgumentException failure) {
                throw new ConfigException("slot " + slot + ": " + failure.getMessage(), failure);
            }
        }
        return slots;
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
                "floors", "sizes", "rooms", "components", "specialRooms",
                "roomStructure", "storeyHeight", "rules", "doors"), "building config");
        String id = requiredString(root, "id", "building config");
        String category = requiredString(root, "category", "building config '" + id + "'");
        String style = requiredString(root, "style", "building config '" + id + "'");
        String content = requiredString(root, "content", "building config '" + id + "'");
        RoofConfig roof = parseRoof(requiredObject(root, "roof", "building config '" + id + "'"));
        RoomStructureRef roomStructure = root.has("roomStructure")
                ? parseRoomStructureRef(requiredObject(root, "roomStructure", "building config"))
                : RoomStructureRef.DEFAULT;
        Integer storeyHeight = root.has("storeyHeight")
                ? intValue(root.get("storeyHeight"), "storeyHeight") : null;
        BuildingRules rules = root.has("rules")
                ? parseBuildingRules(requiredObject(root, "rules", "building config"))
                : BuildingRules.DEFAULT;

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
        strictKeys(rooms, Set.of("required", "optional", "upperRequired", "upperOptional"),
                "rooms of '" + id + "'");
        List<BuildingConfig.RoomCount> required = new ArrayList<>();
        for (JsonElement element : requiredArray(rooms, "required", "rooms of '" + id + "'")) {
            required.add(parseRequiredRoom(object(element, "required room")));
        }
        List<BuildingConfig.OptionalRoom> optional = new ArrayList<>();
        if (rooms.has("optional")) {
            for (JsonElement element : requiredArray(rooms, "optional", "rooms of '" + id + "'")) {
                optional.add(parseOptionalRoom(object(element, "optional room")));
            }
        }
        List<BuildingConfig.RoomCount> upperRequired = new ArrayList<>();
        if (rooms.has("upperRequired")) {
            for (JsonElement element : requiredArray(rooms, "upperRequired", "rooms of '" + id + "'")) {
                upperRequired.add(parseRequiredRoom(object(element, "upper required room")));
            }
        }
        List<BuildingConfig.OptionalRoom> upperOptional = new ArrayList<>();
        if (rooms.has("upperOptional")) {
            for (JsonElement element : requiredArray(rooms, "upperOptional", "rooms of '" + id + "'")) {
                upperOptional.add(parseOptionalRoom(object(element, "upper optional room")));
            }
        }

        Map<String, ComponentRule> components = componentRules(root);
        Map<String, BuildingConfig.SpecialRoomRule> specialRooms = parseSpecialRooms(root, id);
        BuildingConfig.DoorRules doors = root.has("doors")
                ? parseDoors(requiredObject(root, "doors", "building config '" + id + "'"))
                : BuildingConfig.DoorRules.DEFAULT;

        return new BuildingConfig(id, category, style, content, roof, floors, sizes,
                required, optional, components, specialRooms, roomStructure, storeyHeight, rules,
                upperRequired, upperOptional, doors);
    }

    private static BuildingConfig.DoorRules parseDoors(JsonObject doors) {
        strictKeys(doors, Set.of("entry", "room"), "doors");
        return new BuildingConfig.DoorRules(
                parseDoorGroup(doors, "entry"), parseDoorGroup(doors, "room"));
    }

    private static List<BuildingConfig.DoorEntry> parseDoorGroup(
            JsonObject doors, String group) {
        List<BuildingConfig.DoorEntry> entries = new ArrayList<>();
        for (JsonElement element : requiredArray(doors, group, "door group '" + group + "'")) {
            JsonObject entry = object(element, "door weight entry of '" + group + "'");
            strictKeys(entry, Set.of("profile", "weight"), "door weight entry of '" + group + "'");
            entries.add(new BuildingConfig.DoorEntry(
                    requiredString(entry, "profile", "door weight entry of '" + group + "'"),
                    intValue(entry.get("weight"), "door weight of '" + group + "'")));
        }
        return List.copyOf(entries);
    }

    private static Map<String, BuildingConfig.SpecialRoomRule> parseSpecialRooms(
            JsonObject root, String buildingId) {
        Map<String, BuildingConfig.SpecialRoomRule> rules = new LinkedHashMap<>();
        if (!root.has("specialRooms")) {
            return rules;
        }
        JsonObject specials = requiredObject(root, "specialRooms", "building config '" + buildingId + "'");
        for (Map.Entry<String, JsonElement> entry : specials.entrySet()) {
            String ruleId = entry.getKey();
            if (ruleId == null || ruleId.isBlank()) {
                throw new ConfigException("special room rule id must not be blank");
            }
            JsonObject rule = object(entry.getValue(), "special room rule '" + ruleId + "'");
            strictKeys(rule, Set.of("template", "chance", "count"),
                    "special room rule '" + ruleId + "'");
            String template = requiredString(rule, "template", "special room rule '" + ruleId + "'");
            int chance = rule.has("chance")
                    ? intValue(rule.get("chance"), "special room chance") : 100;
            int count = rule.has("count")
                    ? intValue(rule.get("count"), "special room count") : 1;
            rules.put(ruleId, new BuildingConfig.SpecialRoomRule(template, chance, count));
        }
        return rules;
    }

    /**
     * Cross-checks a building's special-room references against the loaded style
     * pack: the template must exist in that pack (no implicit cross-pack
     * fallback) and its fixed size must match a registered handler variant.
     */
    public static void validateSpecialRoomReferences(StylePack pack, BuildingConfig building) {
        if (!pack.id().equals(building.styleId())) {
            throw new ConfigException("building '" + building.id() + "' references style '"
                    + building.styleId() + "' but the loaded style pack is '" + pack.id() + "'");
        }
        for (Map.Entry<String, BuildingConfig.SpecialRoomRule> entry
                : building.specialRooms().entrySet()) {
            String ruleId = entry.getKey();
            String templateId = entry.getValue().template();
            SpecialRoomTemplate template = pack.specialRooms().get(templateId);
            if (template == null) {
                throw new ConfigException("special room rule '" + ruleId
                        + "' in building '" + building.id() + "' references unknown template '"
                        + templateId + "' of style '" + pack.id() + "'");
            }
            com.buildgen.plan.SpecialRoomHandler.validateTemplate(template);
        }
    }

    /**
     * Cross-checks a building's door weight lists against the loaded style pack:
     * every profile must exist in that pack and its ENTRY/ROOM purpose must match
     * the list it appears in. There is no cross-pack fallback.
     */
    public static void validateDoorReferences(StylePack pack, BuildingConfig building) {
        if (!pack.id().equals(building.styleId())) {
            throw new ConfigException("building '" + building.id() + "' references style '"
                    + building.styleId() + "' but the loaded style pack is '" + pack.id() + "'");
        }
        for (DoorKind use : DoorKind.values()) {
            for (BuildingConfig.DoorEntry entry : building.doors().forUse(use)) {
                DoorProfile profile = DoorProfile.find(entry.profileId()).orElseThrow(
                        () -> new ConfigException("door weight profile '" + entry.profileId()
                                + "' in building '" + building.id()
                                + "' is not one of the four door component profiles"));
                if (!pack.components().containsKey(profile.id())) {
                    throw new ConfigException("door weight profile '" + entry.profileId()
                            + "' in building '" + building.id()
                            + "' references no component of style '" + pack.id() + "'");
                }
                if (profile.use() != use) {
                    throw new ConfigException("door weight profile '" + entry.profileId()
                            + "' in building '" + building.id() + "' is a " + profile.use()
                            + " profile but is listed in the " + use + " weight group");
                }
            }
        }
    }

    /** Loading entry with the style pack available for special-room cross-checks. */
    public static Bundle loadBundle(StylePack pack, BuildingConfig building,
            ContentConfig content) {
        validateSpecialRoomReferences(pack, building);
        validateDoorReferences(pack, building);
        return loadBundle(pack.material(), building, content);
    }

    private static BuildingConfig.RoomCount parseRequiredRoom(JsonObject room) {
        strictKeys(room, Set.of("id", "type", "count", "components",
                "dimensions", "roomStructure"), "required room");
        RoomType type = roomType(requiredString(room, "type", "required room"));
        String roomId = room.has("id")
                ? requiredString(room, "id", "required room")
                : type.name().toLowerCase(java.util.Locale.ROOT);
        int count = room.has("count") ? intValue(room.get("count"), "room count") : 1;
        return new BuildingConfig.RoomCount(
                roomId, type, count, componentRules(room),
                optionalRoomStructure(room), optionalDimensions(room));
    }

    private static BuildingConfig.OptionalRoom parseOptionalRoom(JsonObject room) {
        strictKeys(room, Set.of(
                "id", "type", "chance", "maxCount", "sizes", "components",
                "dimensions", "roomStructure"),
                "optional room");
        RoomType type = roomType(requiredString(room, "type", "optional room"));
        String roomId = room.has("id")
                ? requiredString(room, "id", "optional room")
                : type.name().toLowerCase(java.util.Locale.ROOT);
        return new BuildingConfig.OptionalRoom(
                roomId, type,
                room.has("chance")
                        ? intValue(room.get("chance"), "optional room chance") : 100,
                room.has("maxCount") ? intValue(room.get("maxCount"), "maxCount") : 1,
                sizeFilter(room), componentRules(room),
                optionalRoomStructure(room), optionalDimensions(room));
    }

    private static BuildingRules parseBuildingRules(JsonObject rules) {
        strictKeys(rules, Set.of("upperSupport", "layout", "slabMode"), "building rules");
        UpperSupportConfig support = UpperSupportConfig.DEFAULT;
        if (rules.has("upperSupport")) {
            JsonObject value = requiredObject(rules, "upperSupport", "building rules");
            strictKeys(value, Set.of("enabled", "kind", "reach", "braces"),
                    "upperSupport");
            support = new UpperSupportConfig(
                    optionalBoolean(value, "enabled", true),
                    value.has("kind") ? requiredString(value, "kind", "upperSupport") : "poles",
                    value.has("reach") ? intValue(value.get("reach"), "reach") : 2,
                    optionalBoolean(value, "braces", true));
        }
        LayoutConfig layout = rules.has("layout")
                ? parseLayout(requiredObject(rules, "layout", "building rules"))
                : LayoutConfig.DEFAULT;
        BuildingConfig.SlabMode slabMode = BuildingConfig.SlabMode.CEILING;
        if (rules.has("slabMode")) {
            String name = requiredString(rules, "slabMode", "building rules");
            try {
                slabMode = BuildingConfig.SlabMode.valueOf(name);
            } catch (IllegalArgumentException failure) {
                throw new ConfigException("unknown slabMode '" + name
                        + "'; supported: CEILING, FLOOR, DOUBLE");
            }
        }
        return new BuildingRules(support, layout, slabMode);
    }

    private static LayoutConfig parseLayout(JsonObject layout) {
        strictKeys(layout, Set.of("roomOrder", "passes", "candidateScan",
                "entranceSkew", "cornerAlignment", "finalAlign", "weldGaps"),
                "layout");
        LayoutConfig.RoomOrder roomOrder = LayoutConfig.DEFAULT.roomOrder();
        if (layout.has("roomOrder")) {
            JsonObject value = requiredObject(layout, "roomOrder", "layout");
            strictKeys(value, Set.of("sequence", "chance"), "layout roomOrder");
            List<String> sequence = new ArrayList<>();
            if (value.has("sequence")) {
                for (JsonElement element : requiredArray(value, "sequence", "layout roomOrder")) {
                    if (!element.isJsonPrimitive()
                            || !element.getAsJsonPrimitive().isString()
                            || element.getAsString().isBlank()) {
                        throw new ConfigException("roomOrder sequence needs non-blank ids");
                    }
                    sequence.add(element.getAsString());
                }
            }
            roomOrder = new LayoutConfig.RoomOrder(sequence,
                    value.has("chance") ? intValue(value.get("chance"), "roomOrder chance") : 0);
        }
        List<LayoutConfig.PassRule> passes = new ArrayList<>();
        if (layout.has("passes")) {
            for (JsonElement element : requiredArray(layout, "passes", "layout")) {
                JsonObject value = object(element, "layout pass");
                strictKeys(value, Set.of("name", "chance"), "layout pass");
                passes.add(new LayoutConfig.PassRule(
                        requiredString(value, "name", "layout pass"),
                        intValue(value.get("chance"), "layout pass chance")));
            }
        }
        LayoutConfig.CandidateScan candidateScan = LayoutConfig.DEFAULT.candidateScan();
        if (layout.has("candidateScan")) {
            JsonObject value = requiredObject(layout, "candidateScan", "layout");
            strictKeys(value, Set.of("mode", "headChoices"), "layout candidateScan");
            candidateScan = new LayoutConfig.CandidateScan(
                    value.has("mode")
                            ? requiredString(value, "mode", "candidateScan") : "CYCLIC",
                    value.has("headChoices")
                            ? intValue(value.get("headChoices"), "headChoices") : 3);
        }
        LayoutConfig.EntranceSkew entranceSkew = LayoutConfig.DEFAULT.entranceSkew();
        if (layout.has("entranceSkew")) {
            JsonObject value = requiredObject(layout, "entranceSkew", "layout");
            strictKeys(value, Set.of("chance", "relaxFromAttempt"), "layout entranceSkew");
            entranceSkew = new LayoutConfig.EntranceSkew(
                    value.has("chance")
                            ? intValue(value.get("chance"), "entranceSkew chance") : 25,
                    value.has("relaxFromAttempt")
                            ? intValue(value.get("relaxFromAttempt"), "relaxFromAttempt") : 6);
        }
        LayoutConfig.CornerAlignment cornerAlignment = LayoutConfig.DEFAULT.cornerAlignment();
        if (layout.has("cornerAlignment")) {
            JsonObject value = requiredObject(layout, "cornerAlignment", "layout");
            strictKeys(value, Set.of("range"), "layout cornerAlignment");
            cornerAlignment = new LayoutConfig.CornerAlignment(
                    value.has("range")
                            ? intValue(value.get("range"), "range") : 2);
        }
        LayoutConfig.FinalAlign finalAlign = LayoutConfig.DEFAULT.finalAlign();
        if (layout.has("finalAlign")) {
            JsonObject value = requiredObject(layout, "finalAlign", "layout");
            strictKeys(value, Set.of("maxPasses", "step"), "layout finalAlign");
            finalAlign = new LayoutConfig.FinalAlign(
                    value.has("maxPasses")
                            ? intValue(value.get("maxPasses"), "maxPasses") : 2,
                    value.has("step") ? intValue(value.get("step"), "step") : 1);
        }
        LayoutConfig.WeldGaps weldGaps = LayoutConfig.DEFAULT.weldGaps();
        if (layout.has("weldGaps")) {
            JsonObject value = requiredObject(layout, "weldGaps", "layout");
            strictKeys(value, Set.of("maxPasses", "step"), "layout weldGaps");
            weldGaps = new LayoutConfig.WeldGaps(
                    value.has("maxPasses")
                            ? intValue(value.get("maxPasses"), "maxPasses") : 3,
                    value.has("step") ? intValue(value.get("step"), "step") : 1);
        }
        return new LayoutConfig(roomOrder, passes, candidateScan, entranceSkew,
                cornerAlignment, finalAlign, weldGaps);
    }

    private static RoomStructureRef optionalRoomStructure(JsonObject room) {
        return room.has("roomStructure")
                ? parseRoomStructureRef(requiredObject(room, "roomStructure", "room rule"))
                : null;
    }

    private static RoomDimensionsConfig optionalDimensions(JsonObject room) {
        return room.has("dimensions")
                ? parseRoomDimensions(requiredObject(room, "dimensions", "room rule"))
                : null;
    }

    private static RoomStructureRef parseRoomStructureRef(JsonObject ref) {
        strictKeys(ref, Set.of("kind", "profile"), "roomStructure");
        return new RoomStructureRef(
                requiredString(ref, "kind", "roomStructure"),
                requiredString(ref, "profile", "roomStructure"));
    }

    private static RoomDimensionsConfig parseRoomDimensions(JsonObject dimensions) {
        strictKeys(dimensions, Set.of("SMALL", "MEDIUM", "minWidth", "minDepth"),
                "room dimensions");
        Map<HouseSize, RoomDimensions> values = new java.util.EnumMap<>(HouseSize.class);
        for (Map.Entry<String, JsonElement> entry : dimensions.entrySet()) {
            if (entry.getKey().equals("minWidth") || entry.getKey().equals("minDepth")) {
                continue;
            }
            HouseSize size = houseSize(entry.getKey());
            JsonObject value = object(entry.getValue(), "room dimensions " + size);
            strictKeys(value, Set.of("width", "depth"), "room dimensions " + size);
            values.put(size, new RoomDimensions(
                    intValue(value.get("width"), "room width"),
                    intValue(value.get("depth"), "room depth")));
        }
        Integer minWidth = dimensions.has("minWidth")
                ? intValue(dimensions.get("minWidth"), "minWidth") : null;
        Integer minDepth = dimensions.has("minDepth")
                ? intValue(dimensions.get("minDepth"), "minDepth") : null;
        return new RoomDimensionsConfig(values, minWidth, minDepth);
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
        Boolean allowOutsideProjection = null;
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
            if (rule.has("allowOutsideProjection")) {
                allowOutsideProjection = optionalBoolean(
                        rule, "allowOutsideProjection", false);
            }
        }
        return new ComponentRule(enabled, chance, count, storeys,
                widthPriority, storeyLimit, fallbackOne, secondChance,
                allowOutsideProjection);
    }

    private static Set<String> componentSpecificKeys(String id) {
        return switch (id) {
            case "windows" -> Set.of("widthPriority", "storeyLimit", "fallbackOne");
            case "dormer" -> Set.of("widthPriority");
            case "support_posts" -> Set.of("widthPriority", "allowOutsideProjection");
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

    private static DoorKind doorUse(String name) {
        try {
            return DoorKind.valueOf(name);
        } catch (IllegalArgumentException failure) {
            throw new ConfigException("unknown door use '" + name + "'; expected ENTRY or ROOM");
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
