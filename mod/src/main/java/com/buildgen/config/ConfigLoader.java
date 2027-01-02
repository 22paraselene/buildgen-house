package com.buildgen.config;

import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.DoorKind;
import com.buildgen.plan.DoorProfile;
import com.buildgen.plan.RoofCatalog;
import com.buildgen.plan.RoomDimensions;
import com.buildgen.plan.RoomType;
import com.buildgen.plan.TemplatePlacements;
import com.buildgen.geom.Side;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.MaterialFamilies;
import com.buildgen.style.MaterialRules;
import com.buildgen.style.MaterialScope;
import com.buildgen.style.MaterialTemplate;
import com.buildgen.style.SlotRule;
import com.buildgen.style.LoadedStylePack;
import com.buildgen.style.StylePack;
import com.buildgen.style.StylePackRegistry;
import com.google.gson.JsonArray;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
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

    private static final java.util.regex.Pattern STYLE_PACK_ENTRY =
            java.util.regex.Pattern.compile("[a-z0-9_][a-z0-9_-]*/pack\\.json");

    private static final class BundledCache {
        static final ColorTable COLORS = loadColorsFresh();
        static final StateMappings STATE_MAPPINGS = loadStateMappingsFresh();
        static final MaterialFamilies.Catalog COMMON_MATERIAL =
                parseCommonMaterial(readResource(ROOT + "materials/common.json"));
    }

    public static BuildingConfig loadBundledBuilding(String name) {
        String suffix = "/" + name + ".json";
        for (String entry : listBundledResourceNames("building")) {
            if (isBuildingEntry(entry) && (entry.endsWith(suffix) || entry.equals(name + ".json"))) {
                BuildingConfig candidate = parseBundledBuilding(entry);
                if (candidate.id().equals(name)) {
                    return candidate;
                }
            }
        }
        for (BuildingConfig config : loadBundledBuildings()) {
            if (config.id().equals(name)) {
                return config;
            }
        }
        throw new ConfigException("unknown bundled building config id: " + name);
    }

    /** All building entry files under {@code /buildgen/configs/building/<category>/}. */
    public static List<BuildingConfig> loadBundledBuildings() {
        List<BuildingConfig> configs = new ArrayList<>();
        for (String name : listBundledResourceNames("building")) {
            if (isBuildingEntry(name)) {
                configs.add(parseBundledBuilding(name));
            }
        }
        if (configs.isEmpty()) {
            // Last-resort compatibility when a loader hides directory listings.
            String path = ROOT + "building/residential/house.json";
            if (ConfigLoader.class.getResource(path) != null) {
                configs.add(parseBundledBuilding("residential/house.json"));
            }
        }
        return List.copyOf(configs);
    }

    /** Simple buildings use category/id.json; complex packages use category/id/building.json. */
    private static boolean isBuildingEntry(String name) {
        String[] parts = name.split("/");
        return parts.length == 2 || parts.length == 3 && "building.json".equals(parts[2]);
    }

    private static BuildingConfig parseBundledBuilding(String name) {
        BuildingConfig config = parseBuilding(readResource(ROOT + "building/" + name));
        String[] parts = name.split("/");
        String expectedId = parts.length == 2
                ? parts[1].substring(0, parts[1].length() - ".json".length()) : parts[1];
        if (!parts[0].equals(config.category())) {
            throw new ConfigException("building '" + config.id() + "' category '" + config.category()
                    + "' does not match resource directory '" + parts[0] + "'");
        }
        if (!expectedId.equals(config.id())) {
            throw new ConfigException("building '" + config.id()
                    + "' does not match resource name '" + name + "'");
        }
        return config;
    }

    /** A village may use a single authored court without changing the registered blueprint. */
    public static BuildingConfig loadBundledSingleRoomCourt(BuildingConfig source, String roomId) {
        return loadBundledSingleRoomCourt(source,roomId,source.styleId());
    }

    public static BuildingConfig loadBundledBuilding(BuildingConfig source,String styleId) {
        return parseBuilding(bundledBuildingRoot(source,styleId));
    }

    public static BuildingConfig loadBundledSingleRoomCourt(BuildingConfig source, String roomId,String styleId) {
        String where = "singleRoomPublic." + source.id();
        var main = source.requiredRooms().stream().filter(room -> room.id().equals(roomId)).findFirst();
        if (main.isEmpty() || main.get().count() != 1 || main.get().type() != RoomType.LIVING
                || !main.get().appliesTo(1)) {
            throw new ConfigException(where + ": expected one required ground-floor LIVING room, got '" + roomId + "'");
        }
        if (source.floors().stream().anyMatch(floor -> floor.floors() != 1)
                || !RoofCatalog.NONE.equals(source.roof().kind())) {
            throw new ConfigException(where + ": only single-storey roofless blueprints can use a single court");
        }
        var root = bundledBuildingRoot(source,styleId);
        var rooms = requiredObject(root, "rooms", where);
        var single = new JsonArray();
        for (var entry : requiredArray(rooms, "required", where)) {
            var room = object(entry, where + ".rooms.required");
            if (requiredString(room, "id", where).equals(roomId)) single.add(room);
        }
        if (single.size() != 1) throw new ConfigException(where + ": expected exactly one authored room '" + roomId + "'");
        rooms.add("required", single);
        rooms.remove("optional");
        if (root.has("rules")) {
            var rules = requiredObject(root, "rules", where);
            if (rules.has("layout")) requiredObject(rules, "layout", where).remove("compose");
        }
        return parseBuilding(root);
    }

    private static JsonObject bundledBuildingRoot(BuildingConfig source,String styleId) {
        String base = ROOT + "building/" + source.category() + "/" + source.id();
        String path = ConfigLoader.class.getResource(base + ".json") != null ? base + ".json" : base + "/building.json";
        var root=object(readResource(path),source.id());
        root.addProperty("style",styleId);
        return root;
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
        try (Stream<Path> files = Files.walk(directory)) {
            files.filter(Files::isRegularFile)
                    .map(path -> directory.relativize(path).toString().replace('\\', '/'))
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
            if (!remainder.isEmpty()) {
                names.add(remainder);
            }
        }
    }

    public static ContentConfig loadBundledContent(String name) {
        return parseContent(readResource(ROOT + "content/" + name + ".json"));
    }

    public record VillageEntry(String id, String role, int min, int target, boolean highland, int flatFallbackAfter) {}

    public record VillageRecipe(List<VillageEntry> entries, Map<String, String> singleRoomPublic) {}

    public static List<VillageEntry> loadBundledVillageProgram(String style) {
        return loadBundledVillageRecipe(style).entries();
    }

    public static VillageRecipe loadBundledVillageRecipe(String style) {
        String path = "styles/" + style + "/village.json";
        return parseVillageRecipe(readResource(ROOT + path), path);
    }

    public static boolean hasBundledVillageRecipe(String style) {
        return ConfigLoader.class.getResource(ROOT+"styles/"+style+"/village.json")!=null;
    }

    public static List<String> bundledStyleIds() {
        return listBundledResourceNames("styles").stream()
                .filter(name->STYLE_PACK_ENTRY.matcher(name).matches())
                .map(name->name.substring(0,name.indexOf('/'))).toList();
    }

    /** Stable signature over sorted bundle paths and normalized JSON text, not Java object identities. */
    public static String bundledStyleFingerprint() {
        var names=listBundledResourceNames("styles");
        var digest=sha256();
        for (var name:names) {
            fingerprintPart(digest,name);
            fingerprintPart(digest,readResource(ROOT+"styles/"+name).replace("\r\n","\n"));
        }
        return java.util.HexFormat.of().formatHex(digest.digest());
    }

    public static String bundledStyleFileFingerprint(String style,String file) {
        var source=readResource(ROOT+"styles/"+style+"/"+file).replace("\r\n","\n");
        return java.util.HexFormat.of().formatHex(sha256().digest(source.getBytes(StandardCharsets.UTF_8)));
    }

    private static java.security.MessageDigest sha256() {
        try { return java.security.MessageDigest.getInstance("SHA-256"); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException("SHA-256 unavailable",e); }
    }

    private static void fingerprintPart(java.security.MessageDigest digest,String text) {
        byte[] bytes=text.getBytes(StandardCharsets.UTF_8);
        digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.length).array());
        digest.update(bytes);
    }

    public static List<VillageEntry> parseVillageProgram(String json, String source) {
        return parseVillageRecipe(json, source).entries();
    }

    public static VillageRecipe parseVillageRecipe(String json, String source) {
        JsonObject root = object(json, source);
        strictKeys(root, Set.of("buildings", "singleRoomPublic"), source);
        var entries = new ArrayList<VillageEntry>();
        for (var element : requiredArray(root, "buildings", source)) {
            String where = source + ".buildings[" + entries.size() + "]";
            JsonObject entry = object(element, where);
            strictKeys(entry, Set.of("id", "role", "count", "min", "target", "site", "flatFallbackAfter"), where);
            int min;
            int target;
            if (entry.has("count")) {
                if (entry.has("min") || entry.has("target")) {
                    throw new ConfigException(where + ": count cannot be combined with min or target");
                }
                min = target = villageInteger(entry, "count", where, 1);
            } else {
                min = villageInteger(entry, "min", where, 0);
                target = villageInteger(entry, "target", where, 1);
                if (min > target) throw new ConfigException(where + ": min must not exceed target");
            }
            boolean highland = entry.has("site");
            if (highland && !requiredString(entry, "site", where).equals("highland")) {
                throw new ConfigException(where + ".site must be 'highland' when specified");
            }
            if (highland && min != 0) throw new ConfigException(where + ": highland entries must have min = 0");
            int flatFallbackAfter = -1;
            if (entry.has("flatFallbackAfter")) {
                if (!highland) throw new ConfigException(where + ": flatFallbackAfter requires site 'highland'");
                flatFallbackAfter = villageInteger(entry, "flatFallbackAfter", where, 0);
            }
            entries.add(new VillageEntry(requiredString(entry, "id", where),
                    requiredString(entry, "role", where), min, target, highland, flatFallbackAfter));
        }
        var singleRoomPublic = new LinkedHashMap<String, String>();
        if (root.has("singleRoomPublic")) {
            var courts = requiredObject(root, "singleRoomPublic", source);
            for (var id : courts.keySet()) {
                var room = requiredString(courts, id, source + ".singleRoomPublic");
                if (entries.stream().noneMatch(entry -> entry.id().equals(id)
                        && (entry.role().equals("CENTER") || entry.role().equals("PUBLIC")))) {
                    throw new ConfigException(source + ".singleRoomPublic: '" + id + "' is not a CENTER or PUBLIC entry");
                }
                singleRoomPublic.put(id, room);
            }
        }
        return new VillageRecipe(List.copyOf(entries), Map.copyOf(singleRoomPublic));
    }

    private static int villageInteger(JsonObject entry, String field, String where, int lowerBound) {
        String name = where + "." + field;
        JsonElement element = entry.get(field);
        int value;
        try {
            intValue(element, name);
            value = element.getAsBigDecimal().intValueExact();
        } catch (ArithmeticException | NumberFormatException failure) {
            throw new ConfigException(name + " must be an integer", failure);
        }
        if (value < lowerBound) throw new ConfigException(name + " must be at least " + lowerBound);
        return value;
    }

    public static ComponentProfile loadBundledComponentProfile(String name) {
        return loadBundledStylePack("plains").component(name);
    }

    /** Loads one {@code styles/<name>} package: pack metadata, material, profiles. */
    /** Loads the bundled block color table; a missing file means the built-in table. */
    public static ColorTable loadBundledColors() {
        return BundledCache.COLORS;
    }

    private static ColorTable loadColorsFresh() {
        String json = readOptionalResource(ROOT + "colors.json");
        return json == null ? ColorTable.builtin() : parseColors(json);
    }

    /** Parses {@code configs/colors.json}: color families and block color overrides. */
    public static ColorTable parseColors(String json) {
        JsonObject root = object(json, "color table");
        strictKeys(root, Set.of("families", "blocks"), "color table");
        Map<String, List<String>> families = new LinkedHashMap<>();
        if (root.has("families")) {
            for (Map.Entry<String, JsonElement> entry
                    : requiredObject(root, "families", "color table").entrySet()) {
                if (!entry.getValue().isJsonArray()) {
                    throw new ConfigException("color family '" + entry.getKey()
                            + "' must be an array of color names");
                }
                families.put(entry.getKey(), stringList(entry.getValue().getAsJsonArray()));
            }
        } else {
            families.put(ColorTable.DYE, ColorTable.DYE_COLORS);
            families.put(ColorTable.WOOD, ColorTable.WOOD_COLORS);
        }
        Map<String, String> blocks = new LinkedHashMap<>();
        if (root.has("blocks")) {
            for (Map.Entry<String, JsonElement> entry
                    : requiredObject(root, "blocks", "color table").entrySet()) {
                if (!entry.getValue().isJsonPrimitive()
                        || !entry.getValue().getAsJsonPrimitive().isString()) {
                    throw new ConfigException("color override for '" + entry.getKey()
                            + "' must be a color name string");
                }
                blocks.put(entry.getKey(), entry.getValue().getAsString());
            }
        }
        return new ColorTable(families, blocks);
    }

    public record StyleApplicability(Set<String> biomes,Set<String> structureTags) {
        public StyleApplicability { biomes=Set.copyOf(biomes); structureTags=Set.copyOf(structureTags); }
    }

    public static StyleApplicability parseStyleApplicability(String json,String source,boolean hasVillageRecipe) {
        return parseStyleApplicability(object(json,source),source,hasVillageRecipe);
    }

    public static StyleApplicability loadBundledStyleApplicability(String style) {
        return parseStyleApplicability(readResource(ROOT+"styles/"+style+"/pack.json"),
                "style pack '"+style+"'",hasBundledVillageRecipe(style));
    }

    private static StyleApplicability parseStyleApplicability(JsonObject pack,String source,boolean hasVillageRecipe) {
        strictKeys(pack, Set.of(
                  "prototype", "biomes", "components", "roomStructures", "specialRooms",
                  "furniture", "cabinets", "shackFurniture", "decorations", "colors", "maxColors", "wood",
                  "stone", "maxWoods", "maxStones", "structureTags", "loot"),source);
        var biomes=new LinkedHashSet<String>();
        for (var biome:stringSet(pack,"biomes")) {
            boolean tag=biome.startsWith("#");
            String id=tag?biome.substring(1):biome;
            var key=styleResourceId(id,source+".biomes");
            biomes.add((tag?"#":"")+key);
        }
        var groups=new LinkedHashSet<String>();
        for (var group:stringSet(pack,"structureTags")) {
            var key=styleResourceId(group.startsWith("#")?group.substring(1):group,source+".structureTags");
            groups.add(key.toString());
        }
        if (hasVillageRecipe && !pack.has("structureTags")) groups.add("minecraft:village");
        return new StyleApplicability(biomes,groups);
    }

    private static ResourceLocation styleResourceId(String id,String source) {
        var parsed=ResourceLocation.tryParse(id);
        if (parsed==null || id.isBlank()) throw new ConfigException(source+": invalid resource id '"+id+"'");
        return parsed;
    }

    public static StylePack loadBundledStylePack(String name) {
        String base = ROOT + "styles/" + name + "/";
        var source="style pack '" + name + "'";
        JsonObject pack = object(readResource(base + "pack.json"),source);
        var applicability=parseStyleApplicability(pack,source,hasBundledVillageRecipe(name));
        boolean prototype = optionalBoolean(pack, "prototype", false);
        Set<String> biomes = applicability.biomes();
        String styleMaterialJson = readResource(base + "material.json");
        Map<String, ComponentProfile> components = new LinkedHashMap<>();
        if (pack.has("components")) {
            for (String profile : stringList(requiredArray(
                    pack, "components", "style pack '" + name + "'"))) {
                components.put(profile, parseComponentProfile(
                        readResource(base + "components/" + profile + ".json")));
            }
        }
        Map<String, RoofFoliageProfile> decorations = new LinkedHashMap<>();
        if (pack.has("decorations")) {
            for (String profile : stringList(requiredArray(
                    pack, "decorations", "style pack '" + name + "'"))) {
                RoofFoliageProfile parsed = parseRoofFoliageProfile(
                        readResource(base + "decorations/" + profile + ".json"));
                if (!parsed.id().equals(profile)) {
                    throw new ConfigException("style pack '" + name + "' decoration path '" + profile
                            + "' does not match id '" + parsed.id() + "'");
                }
                if (decorations.put(parsed.id(), parsed) != null) {
                    throw new ConfigException("style pack '" + name
                            + "' lists decoration '" + parsed.id() + "' twice");
                }
            }
        }
        Map<String, RoomStructureProfile> roomStructures = new LinkedHashMap<>();
        if (pack.has("roomStructures")) {
            for (String profile : stringList(requiredArray(
                    pack, "roomStructures", "style pack '" + name + "'"))) {
                RoomStructureProfile parsed = parseRoomStructureProfile(
                        readResource(base + "room_structures/" + profile + ".json"));
                if (roomStructures.put(parsed.id(), parsed) != null) {
                    throw new ConfigException("style pack '" + name
                            + "' lists room structure '" + parsed.id() + "' twice");
                }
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
        Map<String, ComponentProfile> furniture = new LinkedHashMap<>();
        if (pack.has("furniture")) {
            for (String profile : stringList(requiredArray(
                    pack, "furniture", "style pack '" + name + "'"))) {
                ComponentProfile parsed = parseFurnitureTemplate(
                        readResource(base + "furniture/" + profile + ".json"));
                if ("shack".equals(parsed.placement())) {
                    throw new ConfigException("style pack '" + name
                            + "' furniture template '" + profile
                            + "' uses placement 'shack' and must be listed under shackFurniture");
                }
                if (furniture.put(profile, parsed) != null) {
                    throw new ConfigException("style pack '" + name
                            + "' lists furniture '" + profile + "' twice");
                }
            }
        }
        ComponentCatalog.registerFurnitureTemplates(furniture.keySet());
        Map<String, ComponentProfile> shackFurniture = new LinkedHashMap<>();
        if (pack.has("shackFurniture")) {
            for (String profile : stringList(requiredArray(
                    pack, "shackFurniture", "style pack '" + name + "'"))) {
                ComponentProfile parsed = parseFurnitureTemplate(
                        readResource(base + "annex_templates/" + profile + ".json"));
                if (!"shack".equals(parsed.placement())) {
                    throw new ConfigException("style pack '" + name
                            + "' shackFurniture template '" + profile
                            + "' must declare placement.type 'shack'");
                }
                if (shackFurniture.put(parsed.id(), parsed) != null) {
                    throw new ConfigException("style pack '" + name
                            + "' lists shackFurniture '" + parsed.id() + "' twice");
                }
            }
        }
        Map<String, ComponentProfile> cabinets = new LinkedHashMap<>();
        if (pack.has("cabinets")) {
            for (String profile : stringList(requiredArray(
                    pack, "cabinets", "style pack '" + name + "'"))) {
                cabinets.put(profile, parseCabinetProfile(
                        readResource(base + "cabinets/" + profile + ".json")));
            }
        }
        ComponentCatalog.registerCabinetTemplates(cabinets.keySet());
        for (String id : shackFurniture.keySet()) {
            if (furniture.containsKey(id) || cabinets.containsKey(id)) {
                throw new ConfigException("style pack '" + name + "' template id '" + id
                        + "' appears in both shackFurniture and ordinary furniture/cabinet lists");
            }
        }
        Map<String, String> lootTables = parseLootTables(pack, source,
                furniture.keySet(), cabinets.keySet());
        List<String> colors = new ArrayList<>();
        if (pack.has("colors")) {
            Set<String> seenColors = new java.util.LinkedHashSet<>();
            for (String color : stringList(requiredArray(
                    pack, "colors", "style pack '" + name + "'"))) {
                String key = color == null ? ""
                        : color.trim().toLowerCase(java.util.Locale.ROOT);
                if (!ColorTable.isVanilla(key)) {
                    throw new ConfigException("style pack '" + name
                            + "' colors may only list the 16 vanilla wool colors: "
                            + color);
                }
                if (!seenColors.add(key)) {
                    throw new ConfigException("style pack '" + name
                            + "' lists color '" + color + "' twice");
                }
                colors.add(key);
            }
        }
        int maxColors = pack.has("maxColors")
                ? intValue(pack.get("maxColors"), "style pack '" + name + "' maxColors")
                : StylePack.DEFAULT_MAX_COLORS;
        if (maxColors < 1) {
            throw new ConfigException("style pack '" + name
                    + "' maxColors must be >= 1: " + maxColors);
        }
        int maxWoods = pack.has("maxWoods")
                ? intValue(pack.get("maxWoods"), "style pack '" + name + "' maxWoods")
                : 1;
        if (maxWoods < 1) {
            throw new ConfigException("style pack '" + name
                    + "' maxWoods must be >= 1: " + maxWoods);
        }
        int maxStones = pack.has("maxStones")
                ? intValue(pack.get("maxStones"), "style pack '" + name + "' maxStones")
                : 1;
        if (maxStones < 1) {
            throw new ConfigException("style pack '" + name
                    + "' maxStones must be >= 1: " + maxStones);
        }
        List<String> woods = new ArrayList<>();
        if (pack.has("wood")) {
            JsonElement woodJson = pack.get("wood");
            List<String> names = new ArrayList<>();
            if (woodJson.isJsonPrimitive() && woodJson.getAsJsonPrimitive().isString()) {
                names.add(woodJson.getAsString());
            } else if (woodJson.isJsonArray()) {
                names.addAll(stringList(requiredArray(pack, "wood",
                        "style pack '" + name + "'")));
            } else {
                throw new ConfigException("style pack '" + name
                        + "' wood must be a wood name or a list of wood names");
            }
            Set<String> seenWoods = new java.util.LinkedHashSet<>();
            for (String wood : names) {
                String key = wood == null ? ""
                        : wood.trim().toLowerCase(java.util.Locale.ROOT);
                if (!WoodTypes.isVanillaWood(key)) {
                    throw new ConfigException("style pack '" + name
                            + "' wood may only list vanilla wood types ("
                            + String.join(", ", WoodTypes.VANILLA_WOODS) + "): " + wood);
                }
                if (!seenWoods.add(key)) {
                    throw new ConfigException("style pack '" + name
                            + "' lists wood '" + wood + "' twice");
                }
                woods.add(key);
            }
        }
        if (woods.isEmpty()) {
            // An omitted/empty style wood whitelist selects every vanilla wood.
            woods = new ArrayList<>(WoodTypes.VANILLA_WOODS);
        }
        List<String> stones = new ArrayList<>();
        if (pack.has("stone")) {
            JsonElement stoneJson = pack.get("stone");
            List<String> names = new ArrayList<>();
            if (stoneJson.isJsonPrimitive() && stoneJson.getAsJsonPrimitive().isString()) {
                names.add(stoneJson.getAsString());
            } else if (stoneJson.isJsonArray()) {
                names.addAll(stringList(requiredArray(pack, "stone",
                        "style pack '" + name + "'")));
            } else {
                throw new ConfigException("style pack '" + name
                        + "' stone must be a stone type or a list of stone types");
            }
            Set<String> seenStones = new java.util.LinkedHashSet<>();
            for (String stone : names) {
                String key = stone == null ? ""
                        : stone.trim().toLowerCase(java.util.Locale.ROOT);
                if (key.isEmpty()) {
                    throw new ConfigException("style pack '" + name
                            + "' stone entries must not be blank");
                }
                if (!seenStones.add(key)) {
                    throw new ConfigException("style pack '" + name
                            + "' lists stone '" + stone + "' twice");
                }
                stones.add(key);
            }
        }
        MaterialConfig material = parseStyleMaterialWithCommon(styleMaterialJson,
                name, prototype, biomes, woods, colors, stones, maxColors, maxWoods, maxStones);
        return new LoadedStylePack(
                name, prototype, biomes, material, components, roomStructures, specialRooms,
                furniture, cabinets, shackFurniture, List.copyOf(colors), maxColors,
                List.copyOf(woods), decorations, applicability.structureTags(), lootTables);
    }

    /**
     * Parses the optional style-pack {@code loot} object: furniture or cabinet
     * template id to loot table resource location. Absent means no mapping.
     * Unknown template ids and invalid resource locations fail at load time like
     * other style-pack references; runtime width and mirror variants keep the
     * source template id.
     */
    public static Map<String, String> parseLootTables(JsonObject pack, String source,
            Set<String> furnitureIds, Set<String> cabinetIds) {
        if (!pack.has("loot")) {
            return Map.of();
        }
        JsonObject raw = requiredObject(pack, "loot", source);
        Map<String, String> tables = new LinkedHashMap<>();
        for (var entry : raw.entrySet()) {
            String furniture = entry.getKey();
            String what = source + ".loot." + furniture;
            if (!entry.getValue().isJsonPrimitive()
                    || !entry.getValue().getAsJsonPrimitive().isString()) {
                throw new ConfigException(what + " must be a loot table id string");
            }
            String table = entry.getValue().getAsString();
            if (table.isBlank()) {
                throw new ConfigException(what + " has a blank loot table id");
            }
            ResourceLocation parsed = ResourceLocation.tryParse(table);
            if (parsed == null) {
                throw new ConfigException(what + ": invalid loot table id '" + table + "'");
            }
            if (!furnitureIds.contains(furniture) && !cabinetIds.contains(furniture)) {
                throw new ConfigException(what + ": unknown furniture or cabinet '"
                        + furniture + "' in " + source);
            }
            tables.put(furniture, parsed.toString());
        }
        return Map.copyOf(tables);
    }

    /** Parses an algorithmic decoration; it deliberately has no grid or width variants. */
    public static RoofFoliageProfile parseRoofFoliageProfile(String json) {
        JsonObject root = object(json, "roof foliage");
        strictKeys(root, Set.of("id", "woodRole", "woodLeaves", "coverage", "drape",
                "accents", "surfaces"), "roof foliage");
        String id = requiredString(root, "id", "roof foliage");
        if (!"roof_foliage".equals(id)) {
            throw new ConfigException("unsupported algorithmic decoration id: " + id);
        }
        String woodRole = root.has("woodRole")
                ? requiredString(root, "woodRole", "roof foliage") : "roof";
        JsonObject leaves = requiredObject(root, "woodLeaves", "roof foliage");
        if (leaves.isEmpty()) {
            throw new ConfigException("roof foliage woodLeaves must not be empty");
        }
        Map<String, BlockSelector> woodLeaves = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : leaves.entrySet()) {
            String wood = entry.getKey().trim().toLowerCase(java.util.Locale.ROOT);
            if (wood.isEmpty() || woodLeaves.containsKey(wood)) {
                throw new ConfigException("roof foliage has a blank or duplicate wood key: "
                        + entry.getKey());
            }
            woodLeaves.put(wood, parseBlockSelector(entry.getValue(),
                    "roof foliage woodLeaves." + wood));
        }

        RoofFoliageProfile.Coverage coverage = new RoofFoliageProfile.Coverage(
                32, 5.0, 0.35, 3, 0.65, 1.15, 1.4);
        if (root.has("coverage")) {
            JsonObject value = requiredObject(root, "coverage", "roof foliage");
            strictKeys(value, Set.of("density", "clusterScale", "regularity", "minClusterSize",
                    "ridgeWeight", "eaveWeight", "junctionWeight"), "roof foliage coverage");
            coverage = new RoofFoliageProfile.Coverage(
                    value.has("density") ? intValue(value.get("density"), "foliage density") : 32,
                    value.has("clusterScale") ? decimalValue(value.get("clusterScale"),
                            "foliage clusterScale") : 5.0,
                    value.has("regularity") ? decimalValue(value.get("regularity"),
                            "foliage regularity") : 0.35,
                    value.has("minClusterSize") ? intValue(value.get("minClusterSize"),
                            "foliage minClusterSize") : 3,
                    value.has("ridgeWeight") ? decimalValue(value.get("ridgeWeight"),
                            "foliage ridgeWeight") : 0.65,
                    value.has("eaveWeight") ? decimalValue(value.get("eaveWeight"),
                            "foliage eaveWeight") : 1.15,
                    value.has("junctionWeight") ? decimalValue(value.get("junctionWeight"),
                            "foliage junctionWeight") : 1.4);
        }

        RoofFoliageProfile.Drape drape = new RoofFoliageProfile.Drape(true, 45, 4, 2);
        if (root.has("drape")) {
            JsonObject value = requiredObject(root, "drape", "roof foliage");
            strictKeys(value, Set.of("enabled", "chance", "maxLength", "minGap"),
                    "roof foliage drape");
            drape = new RoofFoliageProfile.Drape(
                    optionalBoolean(value, "enabled", true),
                    value.has("chance") ? intValue(value.get("chance"), "drape chance") : 45,
                    value.has("maxLength") ? intValue(value.get("maxLength"), "drape maxLength") : 4,
                    value.has("minGap") ? intValue(value.get("minGap"), "drape minGap") : 2);
        }

        RoofFoliageProfile.Accents accents = new RoofFoliageProfile.Accents(0, 2.5, null);
        if (root.has("accents")) {
            JsonObject value = requiredObject(root, "accents", "roof foliage");
            strictKeys(value, Set.of("chance", "patchScale", "blocks"), "roof foliage accents");
            accents = new RoofFoliageProfile.Accents(
                    value.has("chance") ? intValue(value.get("chance"), "accent chance") : 0,
                    value.has("patchScale") ? decimalValue(value.get("patchScale"),
                            "accent patchScale") : 2.5,
                    value.has("blocks") ? parseBlockSelector(value.get("blocks"),
                            "roof foliage accents.blocks") : null);
        }

        boolean lowerRoof = false;
        boolean annex = false;
        if (root.has("surfaces")) {
            JsonObject value = requiredObject(root, "surfaces", "roof foliage");
            strictKeys(value, Set.of("lowerRoof", "annex"), "roof foliage surfaces");
            lowerRoof = optionalBoolean(value, "lowerRoof", true);
            annex = optionalBoolean(value, "annex", true);
        } else {
            lowerRoof = true;
            annex = true;
        }
        return new RoofFoliageProfile(id, woodRole, woodLeaves, coverage, drape, accents,
                new RoofFoliageProfile.Surfaces(lowerRoof, annex));
    }

    private static double decimalValue(JsonElement element, String what) {
        if (element == null || !element.isJsonPrimitive()
                || !element.getAsJsonPrimitive().isNumber()) {
            throw new ConfigException(what + " must be a number");
        }
        return element.getAsDouble();
    }

    /** Parses one room template from {@code styles/<style>/furniture/<id>.json}. */
    public static ComponentProfile parseFurnitureTemplate(String json) {
        return parseTemplate(json, ComponentProfile.TemplateKind.FURNITURE);
    }

    /** Parses one template; the file's own kind decides when no directory kind is given. */
    public static ComponentProfile parseComponentProfile(String json) {
        return parseTemplate(json, null);
    }

    /** Loads the bundled block-state mapping table; a missing file means no mappings. */
    public static StateMappings loadBundledStateMappings() {
        return BundledCache.STATE_MAPPINGS;
    }

    private static StateMappings loadStateMappingsFresh() {
        String json = readOptionalResource(ROOT + "state_mappings.json");
        return json == null ? StateMappings.EMPTY : parseStateMappings(json);
    }

    /** Parses {@code configs/state_mappings.json}: block id/pattern -> complete state map. */
    public static StateMappings parseStateMappings(String json) {
        JsonObject root = object(json, "state mappings");
        strictKeys(root, Set.of("mappings"), "state mappings");
        JsonObject mappingsJson = requiredObject(root, "mappings", "state mappings");
        Map<String, Map<String, StateMappings.Value>> mappings = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : mappingsJson.entrySet()) {
            JsonObject state = object(entry.getValue(), "state mapping '" + entry.getKey() + "'");
            Map<String, StateMappings.Value> values = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> property : state.entrySet()) {
                values.put(property.getKey(), parseStateValue(property.getValue(),
                        "state mapping '" + entry.getKey() + "' property '"
                                + property.getKey() + "'"));
            }
            mappings.put(entry.getKey(), values);
        }
        return new StateMappings(mappings);
    }

    private static StateMappings.Value parseStateValue(JsonElement element, String what) {
        if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
            String value = element.getAsString();
            if (value.startsWith("$")) {
                String name = value.substring(1).trim();
                if (name.isEmpty()) {
                    throw new ConfigException(what + " has an empty variable name");
                }
                return new StateMappings.Var(name);
            }
            return new StateMappings.Literal(value);
        }
        if (element.isJsonObject()) {
            JsonObject value = element.getAsJsonObject();
            strictKeys(value, Set.of("var", "map"), what);
            String variable = requiredString(value, "var", what);
            if (!variable.startsWith("$") || variable.length() < 2) {
                throw new ConfigException(what + " var must start with $: " + variable);
            }
            String name = variable.substring(1).trim();
            if (!value.has("map")) {
                return new StateMappings.Var(name);
            }
            JsonObject mapJson = requiredObject(value, "map", what);
            Map<String, String> map = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> entry : mapJson.entrySet()) {
                if (!entry.getValue().isJsonPrimitive()
                        || !entry.getValue().getAsJsonPrimitive().isString()) {
                    throw new ConfigException(what + " map value for '" + entry.getKey()
                            + "' must be a string");
                }
                map.put(entry.getKey(), entry.getValue().getAsString());
            }
            return new StateMappings.VarMap(name, map);
        }
        throw new ConfigException(what + " must be a string or {var, map} object");
    }

    private static WallSpec parseWall(JsonObject wall, String id) {
        strictKeys(wall, Set.of("line", "distance", "corner", "cornerSide"),
                "template '" + id + "' wall");
        if (wall.size() == 0) {
            throw new ConfigException("template '" + id + "' wall needs at least one field");
        }
        Integer line = wall.has("line") ? intValue(wall.get("line"), "wall line") : null;
        List<Integer> distance = wall.has("distance")
                ? intList(requiredArray(wall, "distance", "template '" + id + "' wall"),
                        "template '" + id + "' wall.distance")
                : List.of();
        List<WallSpec.CornerGap> corner = wall.has("corner")
                ? cornerGapList(requiredArray(wall, "corner", "template '" + id + "' wall"),
                        "template '" + id + "' wall.corner")
                : List.of();
        WallSpec.CornerSide cornerSide = WallSpec.CornerSide.EITHER;
        if (wall.has("cornerSide")) {
            String raw = requiredString(wall, "cornerSide", "template '" + id + "' wall")
                    .toUpperCase(java.util.Locale.ROOT);
            try {
                cornerSide = WallSpec.CornerSide.valueOf(raw);
            } catch (IllegalArgumentException unknown) {
                throw new ConfigException("template '" + id
                        + "' wall.cornerSide must be either/start/end: " + raw);
            }
        }
        return new WallSpec(line, distance, corner, cornerSide);
    }

    private static List<Integer> intList(JsonArray array, String what) {
        List<Integer> out = new ArrayList<>();
        for (JsonElement element : array) {
            out.add(intValue(element, what));
        }
        return out;
    }

    /**
     * Corner gap candidates: a JSON number is an exact gap, a string {@code "N+"}
     * is an open-ended minimum. Anything else is rejected instead of guessed.
     */
    private static List<WallSpec.CornerGap> cornerGapList(JsonArray array, String what) {
        List<WallSpec.CornerGap> out = new ArrayList<>();
        for (JsonElement element : array) {
            if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber()) {
                out.add(WallSpec.CornerGap.exact(intValue(element, what)));
                continue;
            }
            if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
                String text = element.getAsString().trim();
                if (text.endsWith("+") && text.length() > 1) {
                    String digits = text.substring(0, text.length() - 1);
                    if (digits.chars().allMatch(Character::isDigit)) {
                        try {
                            out.add(WallSpec.CornerGap.atLeast(Integer.parseInt(digits)));
                            continue;
                        } catch (NumberFormatException ignored) {
                            // fall through to the error below
                        }
                    }
                }
            }
            throw new ConfigException(what + " entries must be a gap number or '<n>+' "
                    + "(for example 2 or \"2+\"): " + element);
        }
        return out;
    }

    /** Parses a token block selector: weighted candidates plus an optional fallback. */
    private static BlockSelector parseBlockSelector(JsonElement element, String what) {
        JsonObject root = object(element, what);
        String fallback = root.has("fallback")
                ? block(requiredString(root, "fallback", what + " fallback")).id() : null;
        List<BlockSelector.Candidate> candidates = new ArrayList<>();
        if (root.has("candidates")) {
            strictKeys(root, Set.of("candidates", "fallback"), what);
            for (JsonElement candidateElement : requiredArray(root, "candidates", what)) {
                candidates.add(parseBlockCandidate(object(candidateElement, what + " candidate"),
                        what));
            }
        } else {
            strictKeys(root, Set.of("id", "ids", "tag", "weight", "fallback"),
                    what + " candidate");
            candidates.add(parseBlockCandidate(root, what));
        }
        return new BlockSelector(candidates, fallback);
    }

    private static BlockSelector.Candidate parseBlockCandidate(JsonObject candidate, String what) {
        strictKeys(candidate, Set.of("id", "ids", "tag", "fallback", "weight"),
                what + " candidate");
        int weight = candidate.has("weight")
                ? intValue(candidate.get("weight"), what + " candidate weight") : 1;
        if (weight <= 0) {
            throw new ConfigException(what + " candidate weight must be positive: " + weight);
        }
        int sources = (candidate.has("id") ? 1 : 0) + (candidate.has("ids") ? 1 : 0)
                + (candidate.has("tag") ? 1 : 0) + (candidate.has("fallback") ? 1 : 0);
        if (sources != 1) {
            throw new ConfigException(what
                    + " candidate needs exactly one of id, ids, tag or fallback");
        }
        if (candidate.has("fallback")) {
            if (!candidate.get("fallback").isJsonPrimitive()
                    || !candidate.get("fallback").getAsJsonPrimitive().isBoolean()
                    || !candidate.get("fallback").getAsBoolean()) {
                throw new ConfigException(what + " candidate fallback must be true");
            }
            return BlockSelector.Candidate.fallback(weight);
        }
        if (candidate.has("tag")) {
            return BlockSelector.Candidate.tag(
                    requiredString(candidate, "tag", what + " candidate"), weight);
        }
        List<String> ids = new ArrayList<>();
        if (candidate.has("ids")) {
            for (JsonElement idElement : requiredArray(candidate, "ids", what + " candidate")) {
                ids.add(blockIdOrFallback(idElement, what + " candidate id"));
            }
        } else {
            ids.add(blockIdOrFallback(candidate.get("id"), what + " candidate id"));
        }
        return BlockSelector.Candidate.ids(ids, weight);
    }

    /** A block id string; the numeric or string {@code 0} is the fallback placeholder. */
    private static String blockIdOrFallback(JsonElement element, String what) {
        if (!element.isJsonPrimitive()) {
            throw new ConfigException(what + " must be a block id or 0");
        }
        if (element.getAsJsonPrimitive().isNumber() && element.getAsInt() == 0) {
            return BlockSelector.FALLBACK_PLACEHOLDER;
        }
        String raw = element.getAsString().trim();
        if (raw.isEmpty()) {
            throw new ConfigException(what + " must not be blank");
        }
        if (raw.equals("0")) {
            return BlockSelector.FALLBACK_PLACEHOLDER;
        }
        return block(raw).id();
    }

    private static Map<ComponentProfile.GlyphFamily, MaterialSlot> parseGlyphSlots(
            JsonObject root, String what) {
        Map<ComponentProfile.GlyphFamily, MaterialSlot> glyphSlots =
                new java.util.EnumMap<>(ComponentProfile.GlyphFamily.class);
        if (root.has("glyphSlots")) {
            for (Map.Entry<String, JsonElement> entry : requiredObject(
                    root, "glyphSlots", what).entrySet()) {
                ComponentProfile.GlyphFamily family;
                try {
                    family = ComponentProfile.GlyphFamily.valueOf(entry.getKey());
                } catch (IllegalArgumentException failure) {
                    throw new ConfigException("unknown glyph slot family '"
                            + entry.getKey() + "'; supported: STAIR, SLAB, LOG");
                }
                glyphSlots.put(family, materialSlot(entry.getValue().getAsString()));
            }
        }
        return glyphSlots;
    }

    private static Map<Character, ComponentProfile.TokenAction> parseTokens(
            JsonObject root,
            String ownerKind,
            String id,
            Map<ComponentProfile.GlyphFamily, MaterialSlot> glyphSlots,
            boolean required) {
        Map<Character, ComponentProfile.TokenAction> tokens = new LinkedHashMap<>();
        if (!required && !root.has("tokens")) {
            return tokens;
        }
        JsonObject tokensJson = requiredObject(root, "tokens", ownerKind + " '" + id + "'");
        for (Map.Entry<String, JsonElement> entry : tokensJson.entrySet()) {
            String key = entry.getKey();
            if (key.length() != 1) {
                throw new ConfigException(ownerKind + " token must be one character: " + key);
            }
            ComponentProfile.TokenAction action = tokenAction(
                    id, key.charAt(0), entry.getValue(), glyphSlots);
            tokens.put(key.charAt(0), action);
        }
        return tokens;
    }

    private static List<ComponentProfile.Anchor> parseAnchors(
            JsonObject section, String what, String errorPrefix) {
        List<ComponentProfile.Anchor> anchors = new ArrayList<>();
        for (String name : stringList(requiredArray(section, "anchors", what))) {
            try {
                anchors.add(ComponentProfile.Anchor.valueOf(name));
            } catch (IllegalArgumentException failure) {
                throw new ConfigException(errorPrefix + " '" + name + "'");
            }
        }
        return anchors;
    }

    /** Omitted anchors means every ordinary storey; an explicit array must stay non-empty. */
    private static List<ComponentProfile.Anchor> parseTemplateAnchors(
            JsonObject section, String templateId) {
        if (!section.has("anchors")) {
            return List.of();
        }
        List<ComponentProfile.Anchor> anchors = parseAnchors(
                section, "section", "unknown section anchor in template '" + templateId + "':");
        if (anchors.isEmpty()) {
            throw new ConfigException("section anchors must not be empty when present in template '"
                    + templateId + "'");
        }
        return anchors;
    }

    private static Map<String, String> parseStringProperties(
            JsonObject holder, String what, String propLabel) {
        Map<String, String> properties = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry
                : requiredObject(holder, "properties", what).entrySet()) {
            JsonElement property = entry.getValue();
            if (!property.isJsonPrimitive() || !property.getAsJsonPrimitive().isString()) {
                throw new ConfigException(propLabel + " '" + entry.getKey()
                        + "' must be a string");
            }
            properties.put(entry.getKey(), property.getAsString());
        }
        return properties;
    }

    private static MaterialConfig parseStyleMaterialWithCommon(String json,
            String id, boolean prototype, Set<String> biomes,
            List<String> woods, List<String> colors, List<String> stones,
            int maxColors, int maxWoods, int maxStones) {
        JsonObject root = object(json, "style material");
        strictKeys(root, Set.of("slots", "materialRoles"), "style material");
        Map<MaterialSlot, SlotRule> slots = parseSlots(root, "style material");
        Map<String, String> roles = new LinkedHashMap<>();
        if (root.has("materialRoles")) {
            for (Map.Entry<String, JsonElement> entry : requiredObject(root,
                    "materialRoles", "style material").entrySet()) {
                String role = entry.getKey().trim().toLowerCase(java.util.Locale.ROOT);
                if (role.isEmpty() || !entry.getValue().isJsonPrimitive()
                        || !entry.getValue().getAsJsonPrimitive().isString()) {
                    throw new ConfigException("style material role '" + entry.getKey()
                            + "' must map to a material type string");
                }
                roles.put(role, entry.getValue().getAsString().trim()
                        .toLowerCase(java.util.Locale.ROOT));
            }
        }
        MaterialFamilies.Catalog catalog = BundledCache.COMMON_MATERIAL;
        MaterialRules rules = MaterialRules.merged(slots, catalog, roles, woods,
                woods.get(0), colors, stones, maxColors, maxWoods, maxStones);
        return new MaterialConfig(id, prototype, rules.rules(), biomes, rules);
    }

    private static MaterialFamilies.Catalog parseCommonMaterial(String json) {
        JsonObject root = object(json, "common material");
        strictKeys(root, Set.of("families", "slots", "slotRoles", "styleColorSlots"),
                "common material");
        Map<String, MaterialFamilies.Family> families = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : requiredObject(root, "families",
                "common material").entrySet()) {
            String name = entry.getKey().trim().toLowerCase(java.util.Locale.ROOT);
            JsonObject def = object(entry.getValue(), "family " + name);
            strictKeys(def, Set.of("complete", "variants", "pattern", "shapes", "overrides"),
                    "family " + name);
            String complete = requiredString(def, "complete", "family " + name)
                    .trim().toLowerCase(java.util.Locale.ROOT);
            Map<String, Map<String, String>> variants = new LinkedHashMap<>();
            JsonElement variantsJson = def.get("variants");
            if (variantsJson != null && variantsJson.isJsonArray()) {
                String pattern = requiredString(def, "pattern", "family " + name);
                Map<String, String> suffixes = new LinkedHashMap<>();
                for (Map.Entry<String, JsonElement> shape : requiredObject(def, "shapes",
                        "family " + name).entrySet()) {
                    suffixes.put(shape.getKey(), shape.getValue().getAsString());
                }
                Map<String, Map<String, String>> overrides = new LinkedHashMap<>();
                if (def.has("overrides")) {
                    for (Map.Entry<String, JsonElement> variant : requiredObject(def,
                            "overrides", "family " + name).entrySet()) {
                        Map<String, String> shapeOverrides = new LinkedHashMap<>();
                        for (Map.Entry<String, JsonElement> shape : object(variant.getValue(),
                                "family override " + variant.getKey()).entrySet()) {
                            shapeOverrides.put(shape.getKey(), shape.getValue().isJsonNull()
                                    ? null : shape.getValue().getAsString());
                        }
                        overrides.put(variant.getKey(), shapeOverrides);
                    }
                }
                for (String variantName : stringList(requiredArray(def, "variants",
                        "family " + name))) {
                    String variant = variantName.trim().toLowerCase(java.util.Locale.ROOT);
                    Map<String, String> shapes = new LinkedHashMap<>();
                    for (Map.Entry<String, String> shape : suffixes.entrySet()) {
                        String shapePattern = shape.getValue().replace("{variant}", variant);
                        String id = pattern.replace("{shape}", shapePattern)
                                .replace("{variant}", variant);
                        Map<String, String> changed = overrides.getOrDefault(variant, Map.of());
                        if (changed.containsKey(shape.getKey())) {
                            id = changed.get(shape.getKey());
                        }
                        if (id != null) {
                            shapes.put(shape.getKey(), id);
                        }
                    }
                    variants.put(variant, shapes);
                }
            } else {
                for (Map.Entry<String, JsonElement> variant : requiredObject(def, "variants",
                        "family " + name).entrySet()) {
                    Map<String, String> shapes = new LinkedHashMap<>();
                    for (Map.Entry<String, JsonElement> shape : object(variant.getValue(),
                            "family variant " + variant.getKey()).entrySet()) {
                        shapes.put(shape.getKey(), shape.getValue().getAsString());
                    }
                    variants.put(variant.getKey(), shapes);
                }
            }
            families.put(name, new MaterialFamilies.Family(name, complete, variants));
        }
        Map<MaterialSlot, String> slotRoles = new LinkedHashMap<>();
        if (root.has("slotRoles")) {
            for (Map.Entry<String, JsonElement> entry : requiredObject(root, "slotRoles",
                    "common material").entrySet()) {
                slotRoles.put(MaterialSlot.of(entry.getKey()),
                        entry.getValue().getAsString().trim()
                                .toLowerCase(java.util.Locale.ROOT));
            }
        }
        Set<MaterialSlot> colorSlots = new java.util.LinkedHashSet<>();
        if (root.has("styleColorSlots")) {
            for (String name : stringList(requiredArray(root, "styleColorSlots",
                    "common material"))) {
                colorSlots.add(MaterialSlot.of(name));
            }
        }
        Map<MaterialSlot, MaterialFamilies.CommonSlot> slots = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : requiredObject(root, "slots",
                "common material").entrySet()) {
            MaterialSlot slot = MaterialSlot.of(entry.getKey());
            JsonObject value = object(entry.getValue(), "common slot " + slot);
            if (value.has("family")) {
                strictKeys(value, Set.of("family", "shape", "role"),
                        "common slot " + slot);
                String role = value.has("role")
                        ? requiredString(value, "role", "common slot " + slot)
                                .trim().toLowerCase(java.util.Locale.ROOT) : "default";
                slots.put(slot, new MaterialFamilies.CommonSlot(null,
                        new MaterialFamilies.FamilyRef(requiredString(value, "family",
                                "common slot " + slot).trim().toLowerCase(java.util.Locale.ROOT),
                                requiredString(value, "shape", "common slot " + slot),
                                role), role));
            } else {
                slots.put(slot, new MaterialFamilies.CommonSlot(
                        parseSlotRule(slot, entry.getValue()), null, slotRoles.get(slot)));
            }
        }
        return new MaterialFamilies.Catalog(families, slots, colorSlots);
    }

    public static RoomStructureProfile parseRoomStructureProfile(String json) {
        JsonObject root = object(json, "room structure profile");
        strictKeys(root, Set.of("id", "base", "tokens", "glyphSlots", "sections",
                        "center", "textures", "fixedOuterPhase", "extendDown"),
                "room structure profile");
        String id = requiredString(root, "id", "room structure profile");
        com.buildgen.style.MaterialSlot base = root.has("base")
                ? materialSlot(requiredString(root, "base", "room structure base"))
                : com.buildgen.style.MaterialSlot.WALL;
        Map<ComponentProfile.GlyphFamily, com.buildgen.style.MaterialSlot> glyphSlots =
                parseGlyphSlots(root, "room structure '" + id + "'");
        Map<Character, ComponentProfile.TokenAction> tokens = parseTokens(
                root, "room structure", id, glyphSlots, false);
        Map<Character, RoomStructureProfile.Texture> textures = new LinkedHashMap<>();
        if (root.has("textures")) {
            for (var entry : requiredObject(root, "textures", "room structure").entrySet()) {
                String what = "texture '" + entry.getKey() + "' in " + id;
                char symbol = singleChar(entry.getKey(), what);
                JsonObject value = object(entry.getValue(), what);
                strictKeys(value, Set.of("pattern", "random"), what);
                boolean random = value.has("random");
                if (random == value.has("pattern")) throw new ConfigException(what + " requires pattern or random, not both");
                var tile = new RoomStructureProfile.Tile(grid(requiredArray(value, random ? "random" : "pattern", what)));
                textures.put(symbol, new RoomStructureProfile.Texture(tile, random));
            }
        }
        List<RoomStructureProfile.Slice> slices = new ArrayList<>();
        if (root.has("sections")) {
            for (JsonElement element : requiredArray(root, "sections",
                    "room structure '" + id + "'")) {
                JsonObject section = object(element, "room structure section");
                strictKeys(section, Set.of("anchors", "offset", "from",
                        "corner", "edge", "center", "region", "innerCorner",
                        "outerEdge", "outerCorner", "innerEdge"), "room structure section");
                List<ComponentProfile.Anchor> anchors = parseAnchors(
                        section, "room structure section", "unknown room structure anchor");
                int offset = section.has("offset")
                        ? intValue(section.get("offset"), "room structure offset") : 0;
                ComponentProfile.OffsetFrom from = section.has("from")
                        ? offsetFrom(requiredString(section, "from", "room structure section"))
                        : ComponentProfile.OffsetFrom.FLOOR;
                String sectionWhat = "room structure '" + id + "' section";
                JsonElement cornerJson = section.get("corner");
                JsonElement edgeJson = section.get("edge");
                if (cornerJson == null || !(cornerJson.isJsonArray() || cornerJson.isJsonObject())) {
                    throw new ConfigException(sectionWhat + ".corner must be a tile array or directional object");
                }
                if (edgeJson == null || !(edgeJson.isJsonArray() || edgeJson.isJsonObject())) {
                    throw new ConfigException(sectionWhat + ".edge must be a tile array or directional object");
                }
                RoomStructureProfile.Tile center = new RoomStructureProfile.Tile(
                        grid(requiredArray(section, "center", sectionWhat)));
                RoomStructureProfile.Tile baseCorner = cornerJson.isJsonArray()
                        ? new RoomStructureProfile.Tile(grid(cornerJson.getAsJsonArray())) : null;
                RoomStructureProfile.Tile baseEdge = edgeJson.isJsonArray()
                        ? new RoomStructureProfile.Tile(grid(edgeJson.getAsJsonArray())) : null;
                Map<Side, RoomStructureProfile.Tile> edgeFaces = new EnumMap<>(Side.class);
                Map<RoomStructureProfile.Slice.Corner, RoomStructureProfile.Tile> cornerFaces =
                        new EnumMap<>(RoomStructureProfile.Slice.Corner.class);
                if (edgeJson.isJsonObject()) {
                    Map<String, RoomStructureProfile.Tile> raw = directionalTiles(
                            "edge", edgeJson.getAsJsonObject(),
                            Set.of("all", "front", "right", "back", "left"),
                            Set.of("front", "right", "back", "left"),
                            new String[]{"front", "right", "back", "left"}, sectionWhat);
                    edgeFaces.put(Side.NORTH, raw.get("front"));
                    edgeFaces.put(Side.EAST, raw.get("right"));
                    edgeFaces.put(Side.SOUTH, raw.get("back"));
                    edgeFaces.put(Side.WEST, raw.get("left"));
                    baseEdge = raw.containsKey("all") ? raw.get("all") : raw.get("front");
                }
                if (cornerJson.isJsonObject()) {
                    Map<String, RoomStructureProfile.Tile> raw = directionalTiles(
                            "corner", cornerJson.getAsJsonObject(),
                            Set.of("all", "frontLeft", "frontRight", "backLeft", "backRight"),
                            Set.of("frontLeft", "frontRight", "backLeft", "backRight"),
                            new String[]{"frontLeft", "frontRight", "backLeft", "backRight"},
                            sectionWhat);
                    cornerFaces.put(RoomStructureProfile.Slice.Corner.FRONT_LEFT, raw.get("frontLeft"));
                    cornerFaces.put(RoomStructureProfile.Slice.Corner.FRONT_RIGHT, raw.get("frontRight"));
                    cornerFaces.put(RoomStructureProfile.Slice.Corner.BACK_LEFT, raw.get("backLeft"));
                    cornerFaces.put(RoomStructureProfile.Slice.Corner.BACK_RIGHT, raw.get("backRight"));
                    RoomStructureProfile.Tile first = raw.containsKey("all")
                            ? raw.get("all") : raw.get("frontLeft");
                    for (RoomStructureProfile.Tile tile : raw.values()) {
                        if (tile.width() != first.width() || tile.height() != first.height()) {
                            throw new ConfigException("room structure '" + id
                                    + "' directional corners must share width and height");
                        }
                    }
                    baseCorner = first;
                }
                RoomStructureProfile.Region region = RoomStructureProfile.Region.ROOM;
                if (section.has("region")) {
                    String rawRegion = requiredString(section, "region",
                            "room structure section").trim().toUpperCase(java.util.Locale.ROOT);
                    try {
                        region = RoomStructureProfile.Region.valueOf(rawRegion);
                    } catch (IllegalArgumentException failure) {
                        throw new ConfigException("unknown room structure region '" + rawRegion
                                + "'; supported: FLOOR, POSTS, ROOF_MAIN, EAVE_LIP");
                    }
                }
                var inner = section.has("innerCorner") ? new RoomStructureProfile.Tile(
                        grid(requiredArray(section, "innerCorner", "room structure section"))) : null;
                Map<Side, RoomStructureProfile.Tile> outerEdges = new EnumMap<>(Side.class);
                Map<RoomStructureProfile.Slice.Corner, RoomStructureProfile.Tile> outerCorners =
                        new EnumMap<>(RoomStructureProfile.Slice.Corner.class);
                if (section.has("outerEdge")) {
                    JsonElement rawOuter = section.get("outerEdge");
                    Map<String, RoomStructureProfile.Tile> tiles;
                    if (rawOuter.isJsonArray()) {
                        RoomStructureProfile.Tile shared = new RoomStructureProfile.Tile(
                                grid(rawOuter.getAsJsonArray()));
                        tiles = Map.of("front", shared, "right", shared, "back", shared, "left", shared);
                    } else if (rawOuter.isJsonObject()) {
                        tiles = directionalTiles("outerEdge", rawOuter.getAsJsonObject(),
                                Set.of("all", "front", "right", "back", "left"),
                                Set.of("front", "right", "back", "left"),
                                new String[]{"front", "right", "back", "left"}, sectionWhat);
                    } else {
                        throw new ConfigException(sectionWhat + ".outerEdge must be a tile array or directional object");
                    }
                    outerEdges.put(Side.NORTH, tiles.get("front"));
                    outerEdges.put(Side.EAST, tiles.get("right"));
                    outerEdges.put(Side.SOUTH, tiles.get("back"));
                    outerEdges.put(Side.WEST, tiles.get("left"));
                }
                if (section.has("outerCorner")) {
                    JsonElement rawOuter = section.get("outerCorner");
                    Map<String, RoomStructureProfile.Tile> tiles;
                    if (rawOuter.isJsonArray()) {
                        RoomStructureProfile.Tile shared = new RoomStructureProfile.Tile(
                                grid(rawOuter.getAsJsonArray()));
                        tiles = Map.of("frontLeft", shared, "frontRight", shared,
                                "backLeft", shared, "backRight", shared);
                    } else if (rawOuter.isJsonObject()) {
                        tiles = directionalTiles("outerCorner", rawOuter.getAsJsonObject(),
                                Set.of("all", "frontLeft", "frontRight", "backLeft", "backRight"),
                                Set.of("frontLeft", "frontRight", "backLeft", "backRight"),
                                new String[]{"frontLeft", "frontRight", "backLeft", "backRight"},
                                sectionWhat);
                    } else {
                        throw new ConfigException(sectionWhat + ".outerCorner must be a tile array or directional object");
                    }
                    outerCorners.put(RoomStructureProfile.Slice.Corner.FRONT_LEFT, tiles.get("frontLeft"));
                    outerCorners.put(RoomStructureProfile.Slice.Corner.FRONT_RIGHT, tiles.get("frontRight"));
                    outerCorners.put(RoomStructureProfile.Slice.Corner.BACK_LEFT, tiles.get("backLeft"));
                    outerCorners.put(RoomStructureProfile.Slice.Corner.BACK_RIGHT, tiles.get("backRight"));
                }
                slices.add(new RoomStructureProfile.Slice(
                        anchors, offset, from, baseCorner, baseEdge, center, region, inner,
                        edgeFaces, cornerFaces, outerEdges, outerCorners, innerEdges(section, sectionWhat)));
            }
        }
        boolean centerWorldTiled = root.has("center")
                && optionalBoolean(root, "center", false);
        return new RoomStructureProfile(id, base, tokens, glyphSlots, slices,
                  centerWorldTiled, textures, optionalBoolean(root, "fixedOuterPhase", false),
                  optionalBoolean(root, "extendDown", false));
    }

    private static Map<Side, RoomStructureProfile.Tile> innerEdges(JsonObject section, String where) {
        if (!section.has("innerEdge")) return Map.of();
        JsonElement raw = section.get("innerEdge");
        if (raw.isJsonArray()) {
            var tile = new RoomStructureProfile.Tile(grid(raw.getAsJsonArray()));
            return Map.of(Side.NORTH, tile, Side.EAST, tile, Side.SOUTH, tile, Side.WEST, tile);
        }
        if (!raw.isJsonObject()) throw new ConfigException(where + ".innerEdge must be a tile array or directional object");
        var tiles = directionalTiles("innerEdge", raw.getAsJsonObject(), Set.of("all", "front", "right", "back", "left"),
                Set.of("front", "right", "back", "left"), new String[]{"front", "right", "back", "left"}, where);
        return Map.of(Side.NORTH, tiles.get("front"), Side.EAST, tiles.get("right"),
                Side.SOUTH, tiles.get("back"), Side.WEST, tiles.get("left"));
    }

    private record DirectionalDefinition(RoomStructureProfile.Tile tile, String mirror) {
    }

    /**
     * Reads one directional nine-slice field. Arrays keep the shared four-side
     * form; objects replace individual faces, with all as their fallback.
     */
    private static Map<String, RoomStructureProfile.Tile> directionalTiles(
            String field, JsonObject value, Set<String> allowed, Set<String> faces,
            String[] faceNames, String what) {
        strictKeys(value, allowed, what + " " + field);
        Map<String, DirectionalDefinition> definitions = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : value.entrySet()) {
            JsonElement raw = entry.getValue();
            String where = what + " " + field + "." + entry.getKey();
            if (raw.isJsonArray()) {
                definitions.put(entry.getKey(), new DirectionalDefinition(
                        new RoomStructureProfile.Tile(grid(raw.getAsJsonArray())), null));
                continue;
            }
            if (!raw.isJsonObject()) {
                throw new ConfigException(where + " must be a tile array or {\"mirror\":\"...\"}");
            }
            JsonObject mirror = raw.getAsJsonObject();
            strictKeys(mirror, Set.of("mirror"), where);
            String target = requiredString(mirror, "mirror", where);
            if (!value.has(target)) {
                throw new ConfigException(where + " refers to missing " + field + " '" + target + "'");
            }
            definitions.put(entry.getKey(), new DirectionalDefinition(null, target));
        }
        if (!definitions.containsKey("all")) {
            for (String face : faceNames) {
                if (!definitions.containsKey(face)) {
                    throw new ConfigException(what + " " + field
                            + " requires 'all' or all four faces '" + face + "'");
                }
            }
        }
        if (definitions.get("all") != null && definitions.get("all").mirror() != null) {
            throw new ConfigException(what + " " + field + ".all must be a tile array");
        }
        Map<String, RoomStructureProfile.Tile> resolved = new LinkedHashMap<>();
        for (String face : faces) {
            String key = definitions.containsKey(face) ? face : "all";
            resolved.put(face, resolveDirectional(field, definitions, key, what));
        }
        return resolved;
    }

    private static RoomStructureProfile.Tile resolveDirectional(
            String field, Map<String, DirectionalDefinition> definitions,
            String name, String what) {
        Set<String> seen = new LinkedHashSet<>();
        String current = name;
        while (true) {
            if (!seen.add(current)) {
                throw new ConfigException(what + " " + field + " mirror cycle: "
                        + String.join(" -> ", seen));
            }
            DirectionalDefinition definition = definitions.get(current);
            if (definition == null) {
                throw new ConfigException(what + " " + field
                        + " mirror refers to missing '" + current + "'");
            }
            if (definition.tile() != null) {
                return definition.tile();
            }
            current = definition.mirror();
        }
    }

    /** Parses one cabinet template. Cabinets now use the shared two-dimensional template model. */
    public static ComponentProfile parseCabinetProfile(String json) {
        return parseTemplate(json, ComponentProfile.TemplateKind.FURNITURE, true);
    }

    /** Parses one special-room template body; {@code id} is the pack profile key. */
    public static SpecialRoomTemplate parseSpecialRoomTemplate(String id, String json) {
        JsonObject root = object(json, "special room template '" + id + "'");
        strictKeys(root, Set.of("kind", "size", "storeys", "optional", "joinable", "join",
                "mergeIntoHost", "roomType", "roomStructure", "hostSides", "stairProfile"), "special room template '" + id + "'");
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
        List<com.buildgen.geom.Side> hostSides = new ArrayList<>();
        if (root.has("hostSides")) for (String name : stringList(requiredArray(root, "hostSides", "special room"))) {
            try {
                hostSides.add(com.buildgen.geom.Side.valueOf(name.toUpperCase(java.util.Locale.ROOT)));
            } catch (IllegalArgumentException badSide) {
                throw new ConfigException("unknown special-room host side '" + name + "'");
            }
        }
        SpecialRoomTemplate template = new SpecialRoomTemplate(id, kind, width, depth, storeys,
                optional, joinable, joinSide, mergeIntoHost, roomType, roomStructure, hostSides,
                root.has("stairProfile") ? requiredString(root, "stairProfile", id) : null);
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


    public static ComponentProfile parseTemplate(
            String json, ComponentProfile.TemplateKind directoryKind) {
        return parseTemplate(json, directoryKind, false);
    }

    private static char singleChar(String value, String what) {
        if (value == null || value.length() != 1) {
            throw new ConfigException(what + " must be one character: " + value);
        }
        return value.charAt(0);
    }

    private static ComponentProfile parseTemplate(
            String json, ComponentProfile.TemplateKind directoryKind,
            boolean cabinet) {
        JsonObject root = object(json, cabinet ? "cabinet template" : "template");
        Set<String> rootKeys = new LinkedHashSet<>(Set.of("id", "kind", "placement", "wall",
                 "tokens", "glyphSlots", "widths", "replaceModes", "origin", "cabinetClearance", "extendDown", "extendDownTokens",
                "lighting", "windowPolicy"));
        if (cabinet) {
            rootKeys.addAll(Set.of("length", "cornerTurn", "cornerPlaceholder", "cornerFill"));
        }
        strictKeys(root, rootKeys, cabinet ? "cabinet template" : "template");
        String id = requiredString(root, "id", cabinet ? "cabinet template" : "template");
        ComponentProfile.TemplateKind kind = directoryKind == null
                ? ComponentProfile.TemplateKind.COMPONENT : directoryKind;
        if (root.has("kind")) {
            String raw = requiredString(root, "kind", "template '" + id + "'");
            ComponentProfile.TemplateKind declared;
            try {
                declared = ComponentProfile.TemplateKind.valueOf(raw.toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException failure) {
                throw new ConfigException("unknown template kind '" + raw + "' in '" + id + "'");
            }
            if (directoryKind != null && declared != directoryKind) {
                throw new ConfigException("template '" + id + "' is kind " + declared
                        + " but sits in the " + directoryKind + " directory");
            }
            kind = declared;
        }
        String placement = null;
        if (root.has("placement")) {
            JsonObject value = requiredObject(root, "placement", "template '" + id + "'");
            strictKeys(value, Set.of("type"), "template '" + id + "' placement");
            placement = requiredString(value, "type", "template '" + id + "' placement");
        }
        if (cabinet) {
            // COUNTER is the authored value for cabinet templates; keep the
            // historical canonical id internally so every planner/registry
            // lookup still has one cabinet placement key.
            if (!"COUNTER".equals(placement) && !"cabinet".equals(placement)) {
                throw new ConfigException("cabinet template '" + id
                        + "' must declare placement.type 'COUNTER' (or legacy 'cabinet')");
            }
            placement = "cabinet";
        }
        WallSpec wall = root.has("wall")
                ? parseWall(requiredObject(root, "wall", "template '" + id + "'"), id) : null;
        Map<ComponentProfile.GlyphFamily, MaterialSlot> glyphSlots = new LinkedHashMap<>();
        glyphSlots.putAll(parseGlyphSlots(root, "template '" + id + "'"));
        Integer originRow = null;
        Integer originColumn = null;
        if (root.has("origin")) {
            JsonElement origin = root.get("origin");
            if (origin.isJsonArray()) {
                JsonArray pair = origin.getAsJsonArray();
                if (pair.size() != 2) {
                    throw new ConfigException("template origin array must contain [row, col]");
                }
                originRow = intValue(pair.get(0), "origin row");
                originColumn = intValue(pair.get(1), "origin col");
            } else if (origin.isJsonObject()) {
                JsonObject point = origin.getAsJsonObject();
                strictKeys(point, Set.of("row", "col"), "template origin");
                originRow = intValue(point.get("row"), "origin row");
                originColumn = intValue(point.get("col"), "origin col");
            } else {
                throw new ConfigException("template origin must be [row, col] or {row,col}");
            }
        }
        Map<Character, ComponentProfile.TokenAction> tokens = new LinkedHashMap<>();
        tokens.putAll(parseTokens(root, cabinet ? "cabinet" : "template", id, glyphSlots,
                !cabinet));
        List<ComponentProfile.WidthProfile> widths = new ArrayList<>();
        JsonArray rootWidths = requiredArray(root, "widths", "template '" + id + "'");
        boolean furniture = kind == ComponentProfile.TemplateKind.FURNITURE;
        boolean interior = furniture && !"shack".equals(placement);
        Set<Character> gridSymbols = new LinkedHashSet<>(tokens.keySet());
        if (interior) gridSymbols.addAll(Set.of('~', '@', '!'));
        boolean wallView = false;
        for (JsonElement element : rootWidths) {
            wallView |= object(element, "width variant").has("view");
        }
        if (!furniture && wallView) {
            // Components share one wall.line across width variants. Normalize every
            // variant to the largest line any old or wall-view variant needs, so
            // legacy variants keep the same world cells as before.
            List<ParsedComponentWidth> parsed = new ArrayList<>();
            int targetLine = wall == null || wall.line() == null ? 0 : wall.line();
            for (JsonElement element : rootWidths) {
                JsonObject variant = object(element, "width variant");
                if (variant.has("view")) {
                    ParsedComponentWidth normalized = parseComponentWallWidth(
                            variant, id, originRow, tokens.keySet());
                    parsed.add(normalized);
                    targetLine = Math.max(targetLine, normalized.usedWallLine());
                } else {
                    if (variant.has("use")) {
                        throw new ConfigException("template '" + id
                                + "' cannot use shared variants outside cabinets");
                    }
                    if (wall == null || wall.line() == null) {
                        throw new ConfigException("component template '" + id
                                + "' needs wall.line to mix legacy and wall-view variants");
                    }
                    ComponentProfile.WidthProfile legacy = parseLegacyCompleteWidth(variant, id);
                    parsed.add(new ParsedComponentWidth(legacy, wall.line(),
                            optionalBoolean(variant, "mirror", false)));
                }
            }
            wall = new WallSpec(targetLine,
                    wall == null ? List.of() : wall.distance(),
                    wall == null ? List.of() : wall.corner(),
                    wall == null ? WallSpec.CornerSide.EITHER : wall.cornerSide());
            for (ParsedComponentWidth item : parsed) {
                if (item.mirror() && !furniture) {
                    throw new ConfigException("template '" + id
                            + "' cannot set mirror=true on non-furniture components");
                }
                ComponentProfile.WidthProfile base = shiftWidthRows(
                        item.profile(), targetLine - item.usedWallLine());
                addWidth(widths, base, item.mirror(), tokens.keySet());
            }
        } else {
            for (JsonElement element : rootWidths) {
                JsonObject variant = object(element, "width variant");
                if (variant.has("use")) {
                    throw new ConfigException("template '" + id
                            + "' cannot reference shared width variants");
                }
                boolean mirror = optionalBoolean(variant, "mirror", false);
                if (mirror && !furniture) {
                    throw new ConfigException("template '" + id
                            + "' cannot set mirror=true on non-furniture components");
                }
                var base = furniture ? parseFurnitureWidth(variant, id, gridSymbols)
                        : parseLegacyCompleteWidth(variant, id);
                addWidth(widths, base, mirror, tokens.keySet());
            }
        }
        Map<Character, Integer> replaceModes = new LinkedHashMap<>();
        if (root.has("replaceModes")) {
            JsonObject modes = requiredObject(root, "replaceModes", "template '" + id + "'");
            for (Map.Entry<String, JsonElement> entry : modes.entrySet()) {
                String key = entry.getKey();
                if (key.equals("STAIR") || key.equals("SLAB") || key.equals("LOG")) {
                    // Family aliases cover the built-in glyphs that resolve through glyphSlots:
                    // they are not explicit token characters, so authors cannot name each one.
                    String glyphs = switch (key) {
                        case "STAIR" -> "↑↓←→⇑⇓⇒⇐┌┐└┘─│╔╗╚╝";
                        case "SLAB" -> "■□";
                        default -> "━┃●";
                    };
                    int mode = intValue(entry.getValue(), "replaceModes value for " + key);
                    for (char glyph : glyphs.toCharArray()) {
                        replaceModes.put(glyph, mode);
                    }
                    continue;
                }
                if (key.length() != 1) {
                    throw new ConfigException("replaceModes key must be one character: " + key);
                }
                replaceModes.put(key.charAt(0),
                        intValue(entry.getValue(), "replaceModes value for " + key));
            }
        }
        int cabinetClearance = root.has("cabinetClearance")
                ? intValue(root.get("cabinetClearance"), "cabinetClearance") : 0;
        if (cabinetClearance < 0) {
            throw new ConfigException("template '" + id
                    + "' cabinetClearance must be >= 0: " + cabinetClearance);
        }
        ComponentProfile.LengthRange length = null;
        boolean cornerTurn = false;
        Character cornerPlaceholder = null;
        boolean cornerFill = false;
        if (cabinet) {
            if (root.has("length")) {
                JsonObject value = requiredObject(root, "length", "template '" + id + "'");
                strictKeys(value, Set.of("min", "max", "perpendicular", "stack"), "template '" + id + "' length");
                if (!value.has("min") || !value.has("max")) {
                    throw new ConfigException("template '" + id
                            + "' length needs both min and max");
                }
                ComponentProfile.CabinetStack stack = null;
                if (value.has("stack")) {
                    String where = "cabinet '" + id + "' length.stack";
                    JsonObject spec = requiredObject(value, "stack", where);
                    strictKeys(spec, Set.of("token", "maxHeight"), where);
                    char token = singleChar(requiredString(spec, "token", where), where);
                    var action = tokens.get(token);
                    if (action == null || action.kind() != ComponentProfile.TokenKind.MATERIAL) {
                        throw new ConfigException(where + " needs a declared cabinet body material");
                    }
                    stack = new ComponentProfile.CabinetStack(token, spec.has("maxHeight")
                            ? intValue(spec.get("maxHeight"), where + ".maxHeight") : null);
                }
                length = new ComponentProfile.LengthRange(
                        intValue(value.get("min"), "template '" + id + "' length.min"),
                        intValue(value.get("max"), "template '" + id + "' length.max"),
                        optionalBoolean(value, "perpendicular", false), stack);
            }
            cornerTurn = optionalBoolean(root, "cornerTurn", false);
            if (root.has("cornerPlaceholder")) {
                String glyph = requiredString(root, "cornerPlaceholder",
                        "template '" + id + "'");
                if (glyph.length() != 1 || tokens.get(glyph.charAt(0)) == null) {
                    throw new ConfigException("template '" + id
                            + "' cornerPlaceholder must be one declared token: " + glyph);
                }
                cornerPlaceholder = glyph.charAt(0);
            }
            cornerFill = optionalBoolean(root, "cornerFill", false);
            if (cornerFill && cornerPlaceholder == null) {
                throw new ConfigException("template '" + id
                        + "' cornerFill needs cornerPlaceholder");
            }
            if (length == null && (cornerTurn || cornerPlaceholder != null || cornerFill)) {
                throw new ConfigException("template '" + id
                        + "' corner fields need a length range");
            }
        }
        ComponentProfile.LightingSpec lighting = null;
        if (root.has("lighting")) {
            String where = "template '" + id + "' lighting";
            JsonObject value = requiredObject(root, "lighting", "template '" + id + "'");
            String modeName = requiredString(value, "mode", where).trim()
                    .toUpperCase(java.util.Locale.ROOT);
            ComponentProfile.LightingMode mode;
            try {
                mode = ComponentProfile.LightingMode.valueOf(modeName);
            } catch (IllegalArgumentException failure) {
                throw new ConfigException("unknown lighting mode '" + modeName
                        + "' in template '" + id + "'");
            }
            if (mode == ComponentProfile.LightingMode.PENDANT) {
                strictKeys(value, Set.of("mode", "lightToken"), where);
                lighting = new ComponentProfile.LightingSpec(mode,
                        singleChar(requiredString(value, "lightToken", where), where + " lightToken"),
                        null, 0, 0, 0, 0);
            } else {
                Set<String> keys = Set.of("mode", "lightToken", "mountToken",
                        "minExistingBrightness", "minSpacing", "brightnessWeight", "distanceWeight");
                strictKeys(value, keys, where);
                for (String key : keys) {
                    if (!value.has(key)) {
                        throw new ConfigException(where + " is missing required field '" + key + "'");
                    }
                }
                lighting = new ComponentProfile.LightingSpec(mode,
                        singleChar(requiredString(value, "lightToken", where), where + " lightToken"),
                        singleChar(requiredString(value, "mountToken", where), where + " mountToken"),
                        intValue(value.get("minExistingBrightness"), where + " minExistingBrightness"),
                        intValue(value.get("minSpacing"), where + " minSpacing"),
                        intValue(value.get("brightnessWeight"), where + " brightnessWeight"),
                        intValue(value.get("distanceWeight"), where + " distanceWeight"));
            }
        }
        ComponentProfile.WindowPolicy windowPolicy = ComponentProfile.WindowPolicy.ALLOW;
        if (root.has("windowPolicy")) {
            String configured = requiredString(root, "windowPolicy",
                    "template '" + id + "'").trim().toUpperCase(java.util.Locale.ROOT);
            try {
                windowPolicy = ComponentProfile.WindowPolicy.valueOf(configured);
            } catch (IllegalArgumentException failure) {
                throw new ConfigException("template '" + id + "' has unknown windowPolicy '"
                        + configured + "'; supported: allow, avoid");
            }
            if (kind != ComponentProfile.TemplateKind.FURNITURE) {
                throw new ConfigException("template '" + id
                        + "' windowPolicy is only valid for furniture/cabinet templates");
            }
        }
        ComponentProfile profile = new ComponentProfile(id, kind, placement, wall, tokens,
                glyphSlots, widths, replaceModes, originRow, originColumn, cabinetClearance,
                 length, cornerTurn, cornerPlaceholder, cornerFill, lighting, windowPolicy,
                 optionalBoolean(root, "extendDown", false), extendDownTokens(root));
        if (profile.kind() == ComponentProfile.TemplateKind.FURNITURE
                && !TemplatePlacements.supports(profile.placement())) {
            throw new ConfigException("unknown placement type '" + profile.placement()
                    + "' in template '" + id + "'; supported: " + TemplatePlacements.types());
        }
        return profile;
    }

    private static java.util.Set<Character> extendDownTokens(JsonObject root) {
        if (!root.has("extendDownTokens")) return java.util.Set.of();
        String symbols = requiredString(root, "extendDownTokens", "component template");
        var tokens = new java.util.LinkedHashSet<Character>();
        for (int i = 0; i < symbols.length(); i++) tokens.add(symbols.charAt(i));
        return tokens;
    }

    private static ComponentProfile.WidthProfile parseLegacyCompleteWidth(
            JsonObject variant, String templateId) {
        strictKeys(variant, Set.of("width", "weight", "mirror", "fallback",
                "sections", "roomArea"), "width variant");
        int width = intValue(variant.get("width"), "width");
        if (width <= 0) {
            throw new ConfigException("template width must be positive: " + width);
        }
        int weight = variant.has("weight")
                ? intValue(variant.get("weight"), "width variant weight") : 1;
        boolean fallback = optionalBoolean(variant, "fallback", false);
        RoomAreaLimits area = parseRoomArea(variant);
        List<ComponentProfile.SectionSpec> sections = new ArrayList<>();
        for (JsonElement sectionElement : requiredArray(variant, "sections", "width " + width)) {
            JsonObject section = object(sectionElement, "section");
            strictKeys(section, Set.of("anchors", "offset", "height", "from", "grid"), "section");
            List<ComponentProfile.Anchor> anchors = parseTemplateAnchors(section, templateId);
            int offset = section.has("offset") ? intValue(section.get("offset"), "offset") : 0;
            ComponentProfile.RoofHeightMode roofHeight = ComponentProfile.RoofHeightMode.PER_COLUMN;
            if (section.has("height")) {
                String height = requiredString(section, "height", "section");
                try {
                    roofHeight = ComponentProfile.RoofHeightMode.valueOf(height);
                } catch (IllegalArgumentException failure) {
                    throw new ConfigException("unknown roof height mode '" + height
                            + "' in template '" + templateId + "'");
                }
            }
            ComponentProfile.OffsetFrom from = ComponentProfile.OffsetFrom.FLOOR;
            if (section.has("from")) {
                String origin = requiredString(section, "from", "section");
                try {
                    from = ComponentProfile.OffsetFrom.valueOf(origin);
                } catch (IllegalArgumentException failure) {
                    throw new ConfigException("unknown section offset origin '" + origin
                            + "' in template '" + templateId + "'");
                }
            }
            if (offset < 0 && (from != ComponentProfile.OffsetFrom.TOP || offset < -1)) {
                throw new ConfigException("section offset must be >= 0; only a pendant ceiling "
                        + "canopy may use from TOP with offset -1");
            }
            List<String> grid = grid(requiredArray(section, "grid", "section"));
            sections.add(new ComponentProfile.SectionSpec(anchors, offset, roofHeight, from, grid));
        }
        return new ComponentProfile.WidthProfile(width, sections,
                area.min(), area.max(), weight, fallback);
    }

    private record RoomAreaLimits(Integer min, Integer max) {
    }

    private record ParsedComponentWidth(
            ComponentProfile.WidthProfile profile, int usedWallLine, boolean mirror) {
    }

    private record WallViewWidth(ComponentProfile.WidthProfile profile, int usedWallLine) {
    }

    private record WallViewLayers(
            int minDepth, int maxDepth, int maxHeight, Map<Integer, List<String>> rowsByDepth) {
    }

    /**
     * Wall-view furniture and cabinets keep their existing depth rows: row 0 is
     * the wall, positive depths go into the room, and height is counted upward
     * from floor + 1. No renderer or room planner branch is needed.
     */
    private static ComponentProfile.WidthProfile parseFurnitureWidth(
            JsonObject variant, String templateId, Set<Character> tokens) {
        if (!variant.has("view")) {
            return parseLegacyCompleteWidth(variant, templateId);
        }
        return normalizeWallView(variant, templateId, true, null, tokens).profile();
    }

    private static ParsedComponentWidth parseComponentWallWidth(
            JsonObject variant, String templateId, Integer originRow, Set<Character> tokens) {
        WallViewWidth normalized =
                normalizeWallView(variant, templateId, false, originRow, tokens);
        return new ParsedComponentWidth(normalized.profile(), normalized.usedWallLine(),
                optionalBoolean(variant, "mirror", false));
    }

    /**
     * Translates a wall-view variant into ordinary sections. The renderer puts
     * component row r at actual inward depth r + 1 - W, or r + 2 - W - O when
     * origin.row is O. Picking the smallest line W that keeps every row inside
     * the grid preserves negative exterior depths and arbitrary interior depths
     * without adding another geometry path to the renderer.
     */
    private static WallViewWidth normalizeWallView(
            JsonObject variant, String templateId, boolean furniture, Integer originRow,
            Set<Character> tokens) {
        strictKeys(variant, Set.of("width", "weight", "mirror", "fallback",
                "roomArea", "view", "anchors", "layers"), "wall-view width variant");
        String view = requiredString(variant, "view", "width variant of '" + templateId + "'");
        if (!"wall".equals(view)) {
            throw new ConfigException("unknown width variant view '" + view
                    + "' in template '" + templateId + "'; supported: wall");
        }
        int width = intValue(variant.get("width"), "width");
        if (width <= 0) {
            throw new ConfigException("template width must be positive: " + width);
        }
        int weight = variant.has("weight")
                ? intValue(variant.get("weight"), "width variant weight") : 1;
        boolean fallback = optionalBoolean(variant, "fallback", false);
        RoomAreaLimits area = parseRoomArea(variant);
        List<ComponentProfile.Anchor> anchors = parseTemplateAnchors(variant, templateId);
        if (!anchors.isEmpty() && (anchors.size() != 1
                || (anchors.get(0) != ComponentProfile.Anchor.STOREY_1
                && anchors.get(0) != ComponentProfile.Anchor.STOREY_2))) {
            throw new ConfigException("wall-view variant of '" + templateId
                    + "' anchors must be omitted or name exactly one ordinary storey: "
                    + "STOREY_1 or STOREY_2");
        }
        WallViewLayers layers =
                parseWallViewLayers(variant, width, templateId, furniture, tokens);
        int usedWallLine;
        int rowCount;
        int canonicalRowOffset;
        if (furniture) {
            // Room templates and cabinets read canonical row directly as inward depth.
            usedWallLine = 0;
            canonicalRowOffset = 0;
            rowCount = layers.maxDepth() + 1;
        } else {
            // Treat a missing origin as its implicit anchor row 1. At ordinary
            // depths this gives W = 1 and row = depth, as in the old tables.
            int anchorRow = originRow != null ? originRow : 1;
            usedWallLine = Math.max(0, 2 - anchorRow - layers.minDepth());
            canonicalRowOffset = usedWallLine + anchorRow - 2;
            rowCount = Math.max(layers.maxDepth() + canonicalRowOffset + 1,
                    Math.max(originRow != null ? originRow + 1 : 0, usedWallLine));
        }
        List<ComponentProfile.SectionSpec> sections = new ArrayList<>();
        for (int height = 1; height <= layers.maxHeight(); height++) {
            char[][] cells = new char[rowCount][width];
            for (char[] row : cells) {
                for (int column = 0; column < width; column++) {
                    row[column] = '.';
                }
            }
            for (Map.Entry<Integer, List<String>> layer : layers.rowsByDepth().entrySet()) {
                List<String> rows = layer.getValue();
                int sourceRow = rows.size() - height;
                if (sourceRow < 0) {
                    continue;
                }
                int canonicalRow = layer.getKey() + canonicalRowOffset;
                rows.get(sourceRow).getChars(0, width, cells[canonicalRow], 0);
            }
            List<String> rows = new ArrayList<>();
            for (char[] row : cells) {
                rows.add(new String(row));
            }
            // Every height is explicit, including an all-NONE layer: otherwise
            // the renderer would copy the previous height into it. Wall-view
            // furniture/cabinets are wall-face based: row 0 of the bottom grid
            // maps to FLOOR+1, the same baseline as legacy sections furniture.
            int offset = height;
            sections.add(new ComponentProfile.SectionSpec(anchors, offset,
                    ComponentProfile.RoofHeightMode.PER_COLUMN,
                    ComponentProfile.OffsetFrom.FLOOR, rows));
        }
        return new WallViewWidth(new ComponentProfile.WidthProfile(width, sections,
                area.min(), area.max(), weight, fallback), usedWallLine);
    }

    private static void addWidth(List<ComponentProfile.WidthProfile> widths,
            ComponentProfile.WidthProfile base, boolean mirror, Set<Character> explicitTokens) {
        widths.add(base);
        if (!mirror) return;
        var reversed = mirrorWidth(base, explicitTokens);
        if (!reversed.sections().equals(base.sections())) widths.add(reversed);
    }

    private static RoomAreaLimits parseRoomArea(JsonObject variant) {
        Integer min = null;
        Integer max = null;
        if (variant.has("roomArea")) {
            JsonObject area = requiredObject(variant, "roomArea", "width variant roomArea");
            strictKeys(area, Set.of("min", "max"), "width variant roomArea");
            if (area.size() == 0) {
                throw new ConfigException("width variant roomArea needs min or max");
            }
            if (area.has("min")) {
                min = intValue(area.get("min"), "roomArea.min");
            }
            if (area.has("max")) {
                max = intValue(area.get("max"), "roomArea.max");
            }
        }
        return new RoomAreaLimits(min, max);
    }

    private static WallViewLayers parseWallViewLayers(
            JsonObject variant, int width, String templateId, boolean furniture,
            Set<Character> tokens) {
        JsonArray layerArray = requiredArray(variant, "layers", "wall-view variant of '"
                + templateId + "'");
        if (layerArray.isEmpty()) {
            throw new ConfigException("wall-view variant of '" + templateId
                    + "' needs at least one layer");
        }
        Map<Integer, List<String>> rowsByDepth = new LinkedHashMap<>();
        int minDepth = Integer.MAX_VALUE;
        int maxDepth = Integer.MIN_VALUE;
        int maxHeight = 0;
        boolean hasToken = false;
        for (JsonElement layerElement : layerArray) {
            JsonObject layer = object(layerElement, "wall-view layer");
            strictKeys(layer, Set.of("depth", "grid"), "wall-view layer");
            int depth = intValue(layer.get("depth"), "wall-view layer depth");
            if (furniture && depth < 0) {
                throw new ConfigException("wall-view furniture/cabinet variant of '" + templateId
                        + "' supports only depth >= 0; found " + depth);
            }
            if (rowsByDepth.containsKey(depth)) {
                throw new ConfigException("wall-view variant of '" + templateId
                        + "' repeats depth " + depth);
            }
            List<String> rows = grid(requiredArray(layer, "grid", "wall-view layer"));
            if (rows.isEmpty()) {
                throw new ConfigException("wall-view layer depth " + depth + " of '"
                        + templateId + "' needs at least one grid row");
            }
            for (String row : rows) {
                if (row.length() != width) {
                    throw new ConfigException("wall-view row length " + row.length()
                            + " does not match width " + width + " in template '"
                            + templateId + "' depth " + depth);
                }
                for (int column = 0; column < row.length(); column++) {
                    char glyph = row.charAt(column);
                    if (glyph != '.' && !tokens.contains(glyph)
                            && ComponentProfile.glyphAction(glyph, java.util.Map.of()) == null) {
                        throw new ConfigException("wall-view grid of '" + templateId
                                + "' uses undeclared token '" + glyph + "' at depth "
                                + depth + ", column " + column);
                    }
                    hasToken |= glyph != '.';
                }
            }
            rowsByDepth.put(depth, rows);
            minDepth = Math.min(minDepth, depth);
            maxDepth = Math.max(maxDepth, depth);
            maxHeight = Math.max(maxHeight, rows.size());
        }
        if (!hasToken) {
            throw new ConfigException("wall-view variant of '" + templateId
                    + "' places no non-NONE token");
        }
        return new WallViewLayers(minDepth, maxDepth, maxHeight, rowsByDepth);
    }

    /** Prepends explicit empty rows so an old or newly parsed variant moves to a shared wall.line. */
    private static ComponentProfile.WidthProfile shiftWidthRows(
            ComponentProfile.WidthProfile variant, int delta) {
        if (delta < 0) {
            throw new ConfigException("wall-view normalization cannot remove grid rows");
        }
        if (delta == 0) {
            return variant;
        }
        String empty = ".".repeat(variant.width());
        List<ComponentProfile.SectionSpec> shifted = new ArrayList<>();
        for (ComponentProfile.SectionSpec section : variant.sections()) {
            List<String> rows = new ArrayList<>();
            for (int i = 0; i < delta; i++) {
                rows.add(empty);
            }
            rows.addAll(section.grid());
            shifted.add(new ComponentProfile.SectionSpec(section.anchors(), section.offset(),
                    section.roofHeight(), section.from(), rows));
        }
        return new ComponentProfile.WidthProfile(variant.width(), shifted,
                variant.minRoomArea(), variant.maxRoomArea(), variant.weight(), variant.fallback());
    }

    private static ComponentProfile.WidthProfile mirrorWidth(
            ComponentProfile.WidthProfile variant, Set<Character> explicitTokens) {
        List<ComponentProfile.SectionSpec> mirrored = new ArrayList<>();
        for (ComponentProfile.SectionSpec section : variant.sections()) {
            List<String> rows = new ArrayList<>();
            for (String row : section.grid()) {
                StringBuilder out = new StringBuilder(row.length());
                for (int i = row.length() - 1; i >= 0; i--) {
                    char ch = row.charAt(i);
                    out.append(explicitTokens.contains(ch) ? ch : flipHorizontalGlyph(ch));
                }
                rows.add(out.toString());
            }
            mirrored.add(new ComponentProfile.SectionSpec(section.anchors(), section.offset(),
                    section.roofHeight(), section.from(), rows));
        }
        return new ComponentProfile.WidthProfile(variant.width(), mirrored,
                variant.minRoomArea(), variant.maxRoomArea(), variant.weight(), variant.fallback());
    }

    private static char flipHorizontalGlyph(char ch) {
        return switch (ch) {
            case '←' -> '→';
            case '→' -> '←';
            case '⇐' -> '⇒';
            case '⇒' -> '⇐';
            case '┌' -> '┐';
            case '┐' -> '┌';
            case '└' -> '┘';
            case '┘' -> '└';
            case '╔' -> '╗';
            case '╗' -> '╔';
            case '╚' -> '╝';
            case '╝' -> '╚';
            default -> ch;
        };
    }

    private static ComponentProfile.TokenAction tokenAction(
            String templateId, char symbol, JsonElement element,
            Map<ComponentProfile.GlyphFamily, MaterialSlot> glyphSlots) {
        if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
            return stringTokenAction(element.getAsString(), glyphSlots);
        }
        if (!element.isJsonObject()) {
            throw new ConfigException("token '" + symbol + "' needs a string or object");
        }
        JsonObject value = object(element, "token '" + symbol + "'");
        strictKeys(value, Set.of("kind", "slot", "block", "facing", "half", "hinge", "shape",
                "waterlogged", "connection", "properties", "required", "choices", "chance",
                "scope"),
                "token '" + symbol + "'");
        String kindName = value.has("kind")
                ? requiredString(value, "kind", "token '" + symbol + "'")
                : ComponentProfile.TokenKind.MATERIAL.name();
        ComponentProfile.TokenKind kind;
        try {
            kind = ComponentProfile.TokenKind.valueOf(kindName);
        } catch (IllegalArgumentException failure) {
            throw new ConfigException("unknown token kind '" + kindName
                    + "' in template '" + templateId + "'");
        }
        if (kind == ComponentProfile.TokenKind.AIR || kind == ComponentProfile.TokenKind.NONE) {
            if (value.size() > 1) {
                throw new ConfigException("token kind " + kind + " cannot carry other fields");
            }
            return kind == ComponentProfile.TokenKind.AIR
                    ? ComponentProfile.TokenAction.air()
                    : ComponentProfile.TokenAction.none();
        }
        if (kind == ComponentProfile.TokenKind.RANDOM) {
            if (value.has("slot") || value.has("block") || value.has("half")
                    || value.has("shape") || value.has("connection")
                    || value.has("hinge") || value.has("waterlogged")
                    || value.has("chance")) {
                throw new ConfigException("RANDOM token only supports facing, properties,"
                        + " required and choices: " + symbol + " in template '"
                        + templateId + "'");
            }
            TokenFacing facing = value.has("facing")
                    ? tokenFacing(requiredString(value, "facing", "token '" + symbol + "'"),
                            "token '" + symbol + "'")
                    : null;
            MaterialScope scope = value.has("scope")
                    ? MaterialScope.parse(
                            requiredString(value, "scope", "token '" + symbol + "'"),
                            "token '" + symbol + "' in template '" + templateId + "'")
                    : MaterialScope.HOUSE;
            Map<String, String> properties = new LinkedHashMap<>();
            if (value.has("properties")) {
                properties.putAll(parseStringProperties(
                        value, "token '" + symbol + "'", "token '" + symbol + "' property"));
            }
            boolean required = value.has("required")
                    && optionalBoolean(value, "required", false);
            JsonArray choiceArray = requiredArray(value, "choices", "token '" + symbol + "'");
            if (choiceArray.size() == 0) {
                throw new ConfigException("RANDOM token '" + symbol + "' needs at least one choice");
            }
            List<ComponentProfile.RandomChoice> choices = new ArrayList<>();
            for (JsonElement choiceElement : choiceArray) {
                JsonObject choice = object(choiceElement,
                        "RANDOM choice of token '" + symbol + "'");
                strictKeys(choice, Set.of("slot", "block", "weight"),
                        "RANDOM choice of token '" + symbol + "'");
                boolean hasSlot = choice.has("slot");
                boolean hasBlock = choice.has("block");
                if (hasSlot == hasBlock) {
                    throw new ConfigException("RANDOM choice needs exactly one of slot or block:"
                            + " token '" + symbol + "'");
                }
                int weight = choice.has("weight")
                        ? intValue(choice.get("weight"), "RANDOM choice weight") : 1;
                if (hasSlot) {
                    choices.add(new ComponentProfile.RandomChoice(
                            materialSlot(requiredString(choice, "slot", "RANDOM choice")),
                            null, weight));
                } else {
                    choices.add(new ComponentProfile.RandomChoice(null,
                            parseBlockSelector(choice.get("block"),
                                    "RANDOM choice of token '" + symbol + "'"),
                            weight));
                }
            }
            return new ComponentProfile.TokenAction(ComponentProfile.TokenKind.RANDOM,
                    null, null, facing, null, null, null, properties, required, choices,
                    100, scope);
        }
        if (value.has("scope")) {
            throw new ConfigException("scope is only valid on RANDOM tokens: token '"
                    + symbol + "' in template '" + templateId + "'");
        }
        if (value.has("choices")) {
            throw new ConfigException("choices are only valid on RANDOM tokens: token '"
                    + symbol + "' in template '" + templateId + "'");
        }
        BlockSelector selector = value.has("block")
                ? parseBlockSelector(value.get("block"),
                        "token '" + symbol + "' in template '" + templateId + "'")
                : null;
        MaterialSlot slot = null;
        if (value.has("slot")) {
            if (selector != null) {
                throw new ConfigException("token '" + symbol + "' cannot carry both slot and block");
            }
            slot = materialSlot(requiredString(value, "slot", "token '" + symbol + "'"));
        } else if (selector == null) {
            if (kind == ComponentProfile.TokenKind.MATERIAL) {
                throw new ConfigException("token needs slot or block (MATERIAL is the default kind): "
                        + symbol + " in template '" + templateId + "'");
            }
            slot = switch (kind) {
                case SLAB -> glyphSlots.getOrDefault(
                        ComponentProfile.GlyphFamily.SLAB, MaterialSlot.SLAB);
                case DOOR -> MaterialSlot.DOOR;
                default -> glyphSlots.getOrDefault(
                        ComponentProfile.GlyphFamily.STAIR, MaterialSlot.STAIRS);
            };
        }
        TokenFacing facing = value.has("facing")
                ? tokenFacing(requiredString(value, "facing", "token '" + symbol + "'"),
                        "token '" + symbol + "'")
                : null;
        String half = null;
        if (value.has("half")) {
            String raw = requiredString(value, "half", "token '" + symbol + "'")
                    .toUpperCase(java.util.Locale.ROOT);
            if (raw.equals("TOP") || raw.equals("BOTTOM")
                    || raw.equals("UPPER") || raw.equals("LOWER")) {
                half = raw;
            } else {
                throw new ConfigException("token half must be TOP/BOTTOM or LOWER/UPPER: " + raw);
            }
        }
        if (kind == ComponentProfile.TokenKind.DOOR) {
            if (half != null && (half.equals("TOP") || half.equals("BOTTOM"))) {
                half = half.equals("TOP") ? "UPPER" : "LOWER";
            }
            // A DOOR token without half is an auto leaf: the component
            // renderer writes its lower and upper halves automatically.
        } else if (half != null && (half.equals("LOWER") || half.equals("UPPER"))
                && kind != ComponentProfile.TokenKind.MATERIAL) {
            throw new ConfigException("token half must be TOP or BOTTOM for " + kind + ": " + half);
        }
        if (kind == ComponentProfile.TokenKind.STAIR && facing == null) {
            facing = TokenFacing.TOWARD_WALL;
        }
        if (kind == ComponentProfile.TokenKind.DOOR && facing != null) {
            throw new ConfigException(
                    "DOOR facing follows the placement; do not author a facing field");
        }
        String shape = value.has("shape")
                ? requiredString(value, "shape", "token '" + symbol + "'") : null;
        TokenConnection connection = null;
        if (value.has("connection")) {
            String raw = requiredString(value, "connection", "token '" + symbol + "'");
            try {
                connection = TokenConnection.valueOf(
                        raw.toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException failure) {
                throw new ConfigException("unknown token connection '" + raw + "'");
            }
        }
        Map<String, String> properties = new LinkedHashMap<>();
        if (shape != null) {
            properties.put("shape", shape);
        }
        if (value.has("waterlogged")) {
            properties.put("waterlogged",
                    Boolean.toString(optionalBoolean(value, "waterlogged", false)));
        }
        if (value.has("hinge")) {
            if (kind != ComponentProfile.TokenKind.DOOR) {
                throw new ConfigException("hinge is only valid for DOOR tokens");
            }
            String hinge = requiredString(value, "hinge", "token '" + symbol + "'")
                    .toLowerCase(java.util.Locale.ROOT);
            if (!hinge.equals("left") && !hinge.equals("right")) {
                throw new ConfigException("DOOR hinge must be left or right: " + hinge);
            }
            properties.put("hinge", hinge);
        }
        if (value.has("properties")) {
            properties.putAll(parseStringProperties(
                    value, "token '" + symbol + "'", "token '" + symbol + "' property"));
        }
        boolean required = value.has("required") && optionalBoolean(value, "required", false);
        int chance = 100;
        if (value.has("chance")) {
            chance = intValue(value.get("chance"), "token '" + symbol + "' chance");
            if (chance < 0 || chance > 100) {
                throw new ConfigException("token '" + symbol + "' chance must be 0..100 in template '"
                        + templateId + "'");
            }
        }
        return new ComponentProfile.TokenAction(kind, slot, selector, facing, half, shape,
                connection, properties, required, List.of(), chance);
    }

    private static ComponentProfile.TokenAction stringTokenAction(
            String value,
            Map<ComponentProfile.GlyphFamily, MaterialSlot> glyphSlots) {
        if (value.equals("AIR")) {
            return ComponentProfile.TokenAction.air();
        }
        if (value.equals("NONE")) {
            return ComponentProfile.TokenAction.none();
        }
        String[] parts = value.split(":");
        String head = parts[0];
        if (head.equals("STAIR") || head.equals("INVERTED_STAIR") || head.equals("SLAB")) {
            ComponentProfile.TokenKind kind = head.equals("SLAB")
                    ? ComponentProfile.TokenKind.SLAB
                    : ComponentProfile.TokenKind.STAIR;
            TokenFacing facing = TokenFacing.TOWARD_WALL;
            boolean top = head.equals("INVERTED_STAIR");
            Map<String, String> properties = new LinkedHashMap<>();
            MaterialSlot slot = kind == ComponentProfile.TokenKind.SLAB
                    ? glyphSlots.getOrDefault(ComponentProfile.GlyphFamily.SLAB, MaterialSlot.SLAB)
                    : glyphSlots.getOrDefault(ComponentProfile.GlyphFamily.STAIR, MaterialSlot.STAIRS);
            for (int i = 1; i < parts.length; i++) {
                String part = parts[i];
                if (part.equals("TOP")) {
                    top = true;
                } else if (part.equals("BOTTOM")) {
                    top = false;
                } else if (isDirection(part)) {
                    facing = tokenFacing(part, "token '" + value + "'");
                } else if (part.equals("WATERLOGGED") || part.equals("WET")) {
                    properties.put("waterlogged", "true");
                } else if (part.equals("DRY")) {
                    properties.put("waterlogged", "false");
                } else {
                    slot = materialSlot(part);
                }
            }
            return new ComponentProfile.TokenAction(kind, slot, null, facing,
                    top ? "TOP" : "BOTTOM", null, null, properties, false);
        }
        return ComponentProfile.TokenAction.material(materialSlot(head));
    }

    /**
     * Accepts the relative facing vocabulary and the legacy frame names, which
     * map through {@code glyphNorth = inward.opposite}.
     */
    private static TokenFacing tokenFacing(String name, String what) {
        String upper = name.toUpperCase(java.util.Locale.ROOT);
        return switch (upper) {
            case "NORTH", "TOWARD_WALL", "OUTWARD" -> TokenFacing.TOWARD_WALL;
            case "SOUTH", "INTO_ROOM", "INWARD" -> TokenFacing.INTO_ROOM;
            case "EAST", "ALONG_TANGENT" -> TokenFacing.ALONG_TANGENT;
            case "WEST", "AGAINST_TANGENT" -> TokenFacing.AGAINST_TANGENT;
            default -> throw new ConfigException("unknown direction '" + name + "' in " + what);
        };
    }

    private static boolean isDirection(String value) {
        String upper = value.toUpperCase(java.util.Locale.ROOT);
        return switch (upper) {
            case "NORTH", "SOUTH", "EAST", "WEST", "INTO_ROOM", "TOWARD_WALL",
                    "ALONG_TANGENT", "AGAINST_TANGENT", "INWARD", "OUTWARD" -> true;
            default -> false;
        };
    }

    private static com.buildgen.style.MaterialSlot materialSlot(String name) {
        try {
            return com.buildgen.style.MaterialSlot.of(name);
        } catch (IllegalArgumentException failure) {
            throw new ConfigException("invalid material slot '" + name + "'");
        }
    }

    private static String readOptionalResource(String path) {
        try (InputStream stream = ConfigLoader.class.getResourceAsStream(path)) {
            if (stream == null) {
                return null;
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

    private static String readResource(String path) {
        String content = readOptionalResource(path);
        if (content == null) {
            throw new ConfigException("bundled config resource is missing: " + path);
        }
        return content;
    }

    /** Cross-checks bundled references. */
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
        return new Bundle(material, building, content);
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
        String mode = rule.has("mode") ? requiredString(rule, "mode", "slot " + slot)
                : inferSlotMode(rule, slot);
        return switch (mode) {
            case "fixed" -> {
                strictKeys(rule, Set.of("mode", "id", "properties"), "slot " + slot);
                BlockSpec block = block(requiredString(rule, "id", "slot " + slot));
                if (rule.has("properties")) {
                    Map<String, String> properties = parseStringProperties(
                            rule, "slot " + slot, "block property in slot " + slot);
                    block = BlockSpec.with(block.id(), properties);
                }
                yield SlotRule.pinned(block);
            }
            case "tiers" -> {
                strictKeys(rule, Set.of("mode", "tiers", "scope"), "slot " + slot);
                MaterialScope scope = rule.has("scope")
                        ? MaterialScope.parse(
                                requiredString(rule, "scope", "slot " + slot), "slot " + slot)
                        : MaterialScope.HOUSE;
                if (!rule.has("tiers")) {
                    throw new ConfigException("slot " + slot
                            + " tiers mode needs a non-empty tiers array");
                }
                JsonElement rawTiers = rule.get("tiers");
                if (!rawTiers.isJsonArray()) {
                    throw new ConfigException("slot " + slot + " tiers must be an array");
                }
                if (rawTiers.getAsJsonArray().isEmpty()) {
                    throw new ConfigException("slot " + slot + " tiers must not be empty");
                }
                List<SlotRule.ListRuleTier> tiers = new ArrayList<>();
                int level = 1;
                for (JsonElement tierElement : rawTiers.getAsJsonArray()) {
                    String where = "slot " + slot + " tier " + level++;
                    JsonObject tier = object(tierElement, where);
                    strictKeys(tier, Set.of("ids", "tags", "templates"), where);
                    List<String> ids = new ArrayList<>();
                    if (tier.has("ids")) {
                        for (String id : stringList(requiredArray(tier, "ids", where))) {
                            ids.add(block(id).id());
                        }
                    }
                    List<String> tags = new ArrayList<>();
                    if (tier.has("tags")) {
                        for (String tag : stringList(requiredArray(tier, "tags", where))) {
                            // Block tags are lowercase ResourceLocations; accept
                            // uppercase spelling from the user-maintained file.
                            String normalizedTag = tag.trim().toLowerCase(java.util.Locale.ROOT);
                            if (!normalizedTag.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) {
                                throw new ConfigException(where + " has invalid block tag '" + tag + "'");
                            }
                            tags.add(normalizedTag);
                        }
                    }
                    List<MaterialTemplate> templates = new ArrayList<>();
                    if (tier.has("templates")) {
                        for (String template : stringList(requiredArray(tier, "templates", where))) {
                            try {
                                templates.add(MaterialTemplate.of(template));
                            } catch (IllegalArgumentException failure) {
                                throw new ConfigException(where + ": " + failure.getMessage(), failure);
                            }
                        }
                    }
                    if (ids.isEmpty() && tags.isEmpty() && templates.isEmpty()) {
                        throw new ConfigException(where + " needs ids, tags or templates");
                    }
                    tiers.add(new SlotRule.ListRuleTier(ids, tags, templates));
                }
                yield SlotRule.tiers(tiers, scope);
            }
            default -> throw new ConfigException("unknown slot mode '" + mode + "' in slot " + slot);
        };
    }

    /**
     * {@code mode} may be omitted: {@code id} implies fixed, {@code tiers} implies
     * ordered candidate pools.
     */
    private static String inferSlotMode(JsonObject rule, MaterialSlot slot) {
        if (rule.has("tiers")) {
            return "tiers";
        }
        if (rule.has("id")) {
            return "fixed";
        }
        throw new ConfigException("slot " + slot
                + " needs id or tiers");
    }

    // ------------------------------------------------------------- building

    public static BuildingConfig parseBuilding(String json) {
        return parseBuilding(object(json, "building config"));
    }

    private static BuildingConfig parseBuilding(JsonObject root) {
        strictKeys(root, Set.of(
                "id", "category", "style", "content", "roof",
                "floors", "rooms", "components", "specialRooms",
                "roomStructure", "storeyHeight", "rules", "doors", "materialRoles"),
                "building config");
        String id = requiredString(root, "id", "building config");
        String category = requiredString(root, "category", "building config '" + id + "'");
        String style = requiredString(root, "style", "building config '" + id + "'");
        StylePack pack = buildingStylePack(style);
        Set<String> furnitureIds = pack != null ? pack.furnitureTemplates().keySet() : Set.of();
        String content = requiredString(root, "content", "building config '" + id + "'");
        RoofConfig roof = parseRoof(requiredObject(root, "roof", "building config '" + id + "'"));
        for (String template : roof.atticTemplates()) {
            if (!furnitureIds.contains(template) && !ComponentCatalog.isCabinetTemplate(template)) {
                throw new ConfigException("building '" + id + "' roof.atticRooms unknown template: " + template);
            }
        }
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
        JsonObject rooms = requiredObject(root, "rooms", "building config '" + id + "'");
        strictKeys(rooms, Set.of("required", "optional", "upperRequired", "upperOptional",
                        "upperLiving"),
                "rooms of '" + id + "'");
        String roomScope = "rooms of '" + id + "'";
        var required = parseRoomList(rooms, "required", roomScope, "required room",
                room -> parseRequiredRoom(room, pack, false));
        var optional = parseRoomList(rooms, "optional", roomScope, "optional room",
                room -> parseOptionalRoom(room, pack));
        var upperRequired = parseRoomList(rooms, "upperRequired", roomScope, "upper required room",
                room -> parseRequiredRoom(room, pack, false));
        var upperOptional = parseRoomList(rooms, "upperOptional", roomScope, "upper optional room",
                room -> parseOptionalRoom(room, pack));
        BuildingConfig.RoomCount upperLiving = rooms.has("upperLiving")
                ? parseRequiredRoom(requiredObject(rooms, "upperLiving", roomScope),
                        pack, true) : null;

        Map<String, ComponentRule> components = componentRules(root, null);
        Map<String, BuildingConfig.SpecialRoomRule> specialRooms = parseSpecialRooms(root, id);
        BuildingConfig.DoorRules doors = root.has("doors")
                ? parseDoors(requiredObject(root, "doors", "building config '" + id + "'"))
                : BuildingConfig.DoorRules.DEFAULT;
        Map<String, String> materialRoles = new LinkedHashMap<>();
        if (root.has("materialRoles")) {
            for (Map.Entry<String, JsonElement> entry : requiredObject(root,
                    "materialRoles", "building config '" + id + "'").entrySet()) {
                materialRoles.put(entry.getKey().trim().toLowerCase(java.util.Locale.ROOT),
                        entry.getValue().getAsString().trim()
                                .toLowerCase(java.util.Locale.ROOT));
            }
        }

        return new BuildingConfig(id, category, style, content, roof, floors,
                required, optional, components, specialRooms, roomStructure, storeyHeight, rules,
                upperRequired, upperOptional, doors, materialRoles, upperLiving);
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

    private static void requireBuildingStyle(StylePack pack, BuildingConfig building) {
        if (!pack.id().equals(building.styleId())) {
            throw new ConfigException("building '" + building.id() + "' references style '"
                    + building.styleId() + "' but the loaded style pack is '" + pack.id() + "'");
        }
    }

    public static void validateSpecialRoomReferences(StylePack pack, BuildingConfig building) {
        requireBuildingStyle(pack, building);
        var aisles = building.rules().layout().aisles();
        if (aisles != null && aisles.structure() != null && !pack.roomStructures().containsKey(aisles.structure())) {
            throw new ConfigException("building '" + building.id() + "' layout.aisles references unknown structure '"
                    + aisles.structure() + "' of style '" + pack.id() + "'");
        }
        for (String id : building.roof().atticTemplates()) {
            var cabinet = pack.cabinetTemplates().get(id);
            if (cabinet != null && cabinet.length() != null) continue;
            ComponentProfile profile = pack.furnitureTemplates().get(id);
            if (profile == null || !"room".equals(profile.placement())
                    || (profile.wall() != null && profile.wall().anchored())) {
                throw new ConfigException("building '" + building.id()
                        + "' roof.atticRooms requires free-standing furniture or a modular cabinet: " + id);
            }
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
            if (template.stairProfile() != null && !pack.components().containsKey(template.stairProfile())) {
                throw new ConfigException("unknown stairProfile '" + template.stairProfile() + "' in " + templateId);
            }
        }
    }

    /**
     * Cross-checks a building's door weight lists against the loaded style pack:
     * every profile must exist in that pack and its ENTRY/ROOM purpose must match
     * the list it appears in. There is no cross-pack fallback.
     */
    public static void validateDoorReferences(StylePack pack, BuildingConfig building) {
        requireBuildingStyle(pack, building);
        for (DoorKind use : DoorKind.values()) {
            for (BuildingConfig.DoorEntry entry : building.doors().forUse(use)) {
                DoorProfile profile = DoorProfile.find(entry.profileId()).orElseThrow(
                        () -> new ConfigException("door weight profile '" + entry.profileId()
                                + "' in building '" + building.id()
                                + "' is not a registered door component profile"));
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

    private static StylePack buildingStylePack(String styleId) {
        StylePack pack = StylePackRegistry.find(styleId).orElse(null);
        if (pack == null) {
            if (ConfigLoader.class.getResource(ROOT + "styles/" + styleId + "/pack.json") == null) {
                return null;
            }
            pack = loadBundledStylePack(styleId);
        }
        ComponentCatalog.registerFurnitureTemplates(pack.furnitureTemplates().keySet());
        ComponentCatalog.registerCabinetTemplates(pack.cabinetTemplates().keySet());
        return pack;
    }

    private static <T> List<T> parseRoomList(JsonObject rooms, String field, String scope,
            String label, java.util.function.Function<JsonObject, T> parse) {
        if (!field.equals("required") && !rooms.has(field)) return List.of();
        List<T> entries = new ArrayList<>();
        for (var element : requiredArray(rooms, field, scope)) {
            entries.add(parse.apply(object(element, label)));
        }
        return entries;
    }

    /** Expand once before typed parsing. Replacing an existing component keeps its position. */
    private static JsonObject expandRoom(JsonObject entry) {
        if (!entry.has("preset")) return entry;
        String name = requiredString(entry, "preset", "room");
        if (!name.matches("[a-z0-9_][a-z0-9_-]*")) {
            throw new ConfigException("invalid room preset id: " + name);
        }
        String what = "room preset '" + name + "'";
        JsonObject room = object(readResource(ROOT + "rooms/" + name + ".json"), what);
        strictKeys(room, Set.of("id", "type", "dimensions", "components", "roomStructure", "publicSpace", "copyToUpper"), what);
        if (!name.equals(requiredString(room, "id", what))) {
            throw new ConfigException(what + " must match its file name");
        }
        requiredString(entry, "id", "room using " + what);
        if (entry.has("type")) throw new ConfigException("room type is defined by " + what);
        for (var field : entry.entrySet()) {
            String key = field.getKey();
            if (key.equals("preset")) continue;
            if (key.equals("components") && room.has(key)) {
                var defaults = requiredObject(room, key, what);
                requiredObject(entry, key, "room").entrySet().forEach(e -> defaults.add(e.getKey(), e.getValue()));
            } else {
                room.add(key, field.getValue());
            }
        }
        return room;
    }

    private static BuildingConfig.RoomCount parseRequiredRoom(
            JsonObject entry, StylePack pack, boolean copied) {
        if (copied && (entry.has("dimensions") || entry.has("preset"))) {
            throw new ConfigException("upperLiving copies ground dimensions; it cannot declare dimensions or preset");
        }
        JsonObject room = expandRoom(entry);
        strictKeys(room, Set.of("id", "type", "count", "components",
                "dimensions", "roomStructure", "targetFloors", "publicSpace", "copyToUpper"), "required room");
        RoomType type = programRoomType(room);
        String roomId = requiredString(room, "id", "required room");
        int count = room.has("count") ? intValue(room.get("count"), "room count") : 1;
        return new BuildingConfig.RoomCount(
                roomId, type, count, componentRules(room, pack),
                optionalRoomStructure(room), copied ? null : parseRoomDimensions(room, roomId),
                targetFloorFilter(room), optionalPublicSpace(room), optionalCopyToUpper(room));
    }

    private static BuildingConfig.OptionalRoom parseOptionalRoom(
            JsonObject entry, StylePack pack) {
        JsonObject room = expandRoom(entry);
        strictKeys(room, Set.of(
                "id", "type", "chance", "maxCount", "components",
                "dimensions", "roomStructure", "targetFloors", "publicSpace", "copyToUpper"),
                "optional room");
        RoomType type = programRoomType(room);
        String roomId = requiredString(room, "id", "optional room");
        return new BuildingConfig.OptionalRoom(
                roomId, type,
                room.has("chance")
                        ? intValue(room.get("chance"), "optional room chance") : 100,
                room.has("maxCount") ? intValue(room.get("maxCount"), "maxCount") : 1,
                componentRules(room, pack),
                optionalRoomStructure(room), parseRoomDimensions(room, roomId),
                targetFloorFilter(room), optionalPublicSpace(room), optionalCopyToUpper(room));
    }

    private static Set<Integer> targetFloorFilter(JsonObject room) {
        Set<Integer> floors = new LinkedHashSet<>();
        if (room.has("targetFloors")) {
            for (JsonElement element : requiredArray(room, "targetFloors", "room targetFloors")) {
                floors.add(intValue(element, "room targetFloors"));
            }
        }
        return Set.copyOf(floors);
    }

    private static Boolean optionalPublicSpace(JsonObject room) {
        return room.has("publicSpace") ? optionalBoolean(room, "publicSpace", false) : null;
    }

    private static Boolean optionalCopyToUpper(JsonObject room) {
        return room.has("copyToUpper") ? optionalBoolean(room, "copyToUpper", false) : null;
    }

    private static BuildingRules parseBuildingRules(JsonObject rules) {
        strictKeys(rules, Set.of("upperSupport", "layout", "slabMode", "shack"), "building rules");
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
        BuildingRules.ShackMode mode = BuildingRules.ShackMode.ADAPTIVE;
        boolean workDoor = false;
        String shackStructure = "shack";
        List<String> shackFurniture = List.of();
        boolean shackExteriorDoor = false;
        BuildingRules.ShackSize shackSize = BuildingRules.ShackSize.STANDARD;
        if (rules.has("shack")) {
            var shack = requiredObject(rules, "shack", "building rules");
            strictKeys(shack, Set.of("mode", "workDoor", "structure", "furniture", "exteriorDoor", "size"),
                    "rules.shack");
            if (shack.has("mode")) {
                String name = requiredString(shack, "mode", "rules.shack");
                try {
                    mode = BuildingRules.ShackMode.valueOf(name);
                } catch (IllegalArgumentException failure) {
                    throw new ConfigException("rules.shack.mode requires ADAPTIVE or CORE: " + name);
                }
            }
            workDoor = optionalBoolean(shack, "workDoor", false);
            if (shack.has("structure")) {
                shackStructure = requiredString(shack, "structure", "rules.shack");
            }
            if (shack.has("furniture")) {
                shackFurniture = stringList(requiredArray(shack, "furniture", "rules.shack"));
            }
            shackExteriorDoor = optionalBoolean(shack, "exteriorDoor", false);
            if (shack.has("size")) {
                String name = requiredString(shack, "size", "rules.shack");
                try {
                    shackSize = BuildingRules.ShackSize.valueOf(name);
                } catch (IllegalArgumentException failure) {
                    throw new ConfigException("rules.shack.size requires STANDARD or COMPACT: " + name);
                }
            }
        }
        return new BuildingRules(support, layout, slabMode, mode, workDoor,
                shackStructure, shackFurniture, shackExteriorDoor, shackSize);
    }

    private static LayoutConfig parseLayout(JsonObject layout) {
        strictKeys(layout, Set.of("mode", "roomOrder", "passes", "candidateScan",
                "entranceSkew", "cornerAlignment", "finalAlign", "weldGaps", "attached", "bays", "compose", "aisles", "entry", "vertical", "openHalls",
                "compositionArcades", "compositionArcadeStep", "compositionArcadeOpenHeight", "adaptiveCompositionArcades", "insetSideRooms"),
                "layout");
        LayoutConfig.Mode mode = LayoutConfig.DEFAULT.mode();
        if (layout.has("mode")) {
            String name = requiredString(layout, "mode", "rules.layout");
            try {
                mode = LayoutConfig.Mode.valueOf(name);
            } catch (IllegalArgumentException invalid) {
                throw new ConfigException("rules.layout.mode must be ORGANIC, ALIGNED or AXIAL: " + name);
            }
        }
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
            strictKeys(value, Set.of("range", "wallRange"), "layout cornerAlignment");
            cornerAlignment = new LayoutConfig.CornerAlignment(
                    value.has("range") ? intValue(value.get("range"), "range") : cornerAlignment.range(),
                    value.has("wallRange") ? intValue(value.get("wallRange"), "wallRange") : cornerAlignment.wallRange());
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
        List<LayoutConfig.Attachment> attached = new ArrayList<>();
        if (layout.has("attached")) {
            for (var element : requiredArray(layout, "attached", "layout")) {
                String where = "layout.attached";
                JsonObject item = object(element, where);
                strictKeys(item, Set.of("room", "host", "side", "offset"), where);
                String side = requiredString(item, "side", where);
                com.buildgen.geom.Side parsed;
                try {
                    parsed = com.buildgen.geom.Side.valueOf(side.toUpperCase(java.util.Locale.ROOT));
                } catch (IllegalArgumentException invalid) {
                    throw new ConfigException(where + ".side must be NORTH, SOUTH, EAST or WEST: " + side);
                }
                attached.add(new LayoutConfig.Attachment(requiredString(item, "room", where),
                        requiredString(item, "host", where), parsed,
                        item.has("offset") ? intValue(item.get("offset"), where + ".offset") : 0));
            }
        }
        return new LayoutConfig(mode, roomOrder, passes, candidateScan, entranceSkew,
                cornerAlignment, finalAlign, weldGaps, attached,
                layout.has("bays") ? parseBayLayout(requiredObject(layout, "bays", "layout")) : null,
                parseCompositions(layout), parseCompositionGroups(layout),
                layout.has("aisles") ? parseAisleLayout(requiredObject(layout, "aisles", "layout")) : null,
                layout.has("entry") ? requiredString(layout, "entry", "layout") : null,
                layout.has("vertical") ? parseVertical(requiredObject(layout, "vertical", "layout")) : null,
                optionalBoolean(layout, "openHalls", false), layout.has("compositionArcades")
                        ? stringList(requiredArray(layout, "compositionArcades", "layout")) : List.of(),
                layout.has("compositionArcadeStep") ? intValue(layout.get("compositionArcadeStep"), "layout.compositionArcadeStep") : null,
                layout.has("compositionArcadeOpenHeight") ? intValue(layout.get("compositionArcadeOpenHeight"), "layout.compositionArcadeOpenHeight") : null,
                optionalBoolean(layout, "adaptiveCompositionArcades", false), layout.has("insetSideRooms")
                        ? stringList(requiredArray(layout, "insetSideRooms", "layout")) : List.of());
    }

    private static VerticalLayout parseVertical(JsonObject value) {
        String where = "layout.vertical";
        strictKeys(value, Set.of("hosts", "wall", "roof", "flank", "wallWeight", "roofWeight", "flanks", "wallTop", "flankTop"), where);
        return new VerticalLayout(stringList(requiredArray(value, "hosts", where)), requiredString(value, "wall", where),
                requiredString(value, "roof", where), requiredString(value, "flank", where), intValue(value.get("wallWeight"), where),
                intValue(value.get("roofWeight"), where), intList(requiredArray(value, "flanks", where), where + ".flanks"),
                intValue(value.get("wallTop"), where), intValue(value.get("flankTop"), where));
    }

    private static AisleLayout parseAisleLayout(JsonObject aisle) {
        String where = "layout.aisles";
        strictKeys(aisle, Set.of("hosts", "step", "bays", "lengths", "widths", "wall", "outer", "roof", "type", "structure", "openHeight", "light", "minBays", "fullLength"), where);
        var hosts = new ArrayList<AisleLayout.Host>();
        for (var element : requiredArray(aisle, "hosts", where)) {
            JsonObject host = object(element, where + ".hosts");
            strictKeys(host, Set.of("room", "chance", "mirrorChance", "axialLight", "axialGrid", "axialY"), where + ".hosts");
            hosts.add(new AisleLayout.Host(requiredString(host, "room", where),
                    intValue(host.get("chance"), where + ".chance"), intValue(host.get("mirrorChance"), where + ".mirrorChance"),
                    optionalBoolean(host, "axialLight", false), host.has("axialGrid")
                        ? stringList(requiredArray(host, "axialGrid", where + ".hosts")) : List.of(),
                    host.has("axialY") ? intValue(host.get("axialY"), where + ".hosts.axialY") : null));
        }
        var widths = new ArrayList<AisleLayout.Width>();
        for (var element : requiredArray(aisle, "widths", where)) {
            JsonObject width = object(element, where + ".widths");
            strictKeys(width, Set.of("width", "weight"), where + ".widths");
            widths.add(new AisleLayout.Width(intValue(width.get("width"), where + ".width"),
                    width.has("weight") ? intValue(width.get("weight"), where + ".weight") : 1));
        }
        int step = intValue(aisle.get("step"), where + ".step");
        String structure = aisle.has("structure") ? requiredString(aisle, "structure", where) : null;
        BayLayout arcade;
        if (structure == null) {
            if (aisle.has("light")) throw new ConfigException(where + ".light requires structure");
            JsonObject wall = requiredObject(aisle, "wall", where);
            strictKeys(wall, Set.of("grid", "openHeight", "tokens", "glyphSlots"), where + ".wall");
            var glyphs = parseGlyphSlots(wall, where + ".wall");
            var grid = stringList(requiredArray(wall, "grid", where + ".wall"));
            if (grid.isEmpty()) throw new ConfigException(where + ".wall.grid must not be empty");
            arcade = new BayLayout("aisles", step, List.of("side"), intValue(wall.get("openHeight"), where + ".wall.openHeight"),
                    grid, 0, List.of(), parseTokens(wall, where, "wall", glyphs, false), glyphs);
        } else {
            if (aisle.has("wall") || aisle.has("outer")) throw new ConfigException(where + " structure replaces wall and outer grids");
            arcade = BayLayout.geometry("aisles", step, intValue(aisle.get("openHeight"), where + ".openHeight"));
            if (aisle.has("light")) {
                var light = requiredObject(aisle, "light", where);
                strictKeys(light, Set.of("y", "grid", "tokens", "glyphSlots"), where + ".light");
                var slots = parseGlyphSlots(light, where + ".light");
                arcade = new BayLayout(arcade.host(), step, arcade.sides(), arcade.openHeight(), List.of(),
                        intValue(light.get("y"), where + ".light.y"), stringList(requiredArray(light, "grid", where + ".light")),
                        parseTokens(light, where, "light", slots, false), slots);
            }
        }
        JsonObject roof = requiredObject(aisle, "roof", where);
        strictKeys(roof, Set.of("profile", "baseY"), where + ".roof");
        return new AisleLayout(hosts, aisle.has("bays") ? intList(requiredArray(aisle, "bays", where), where + ".bays") : List.of(),
                aisle.has("lengths") ? intList(requiredArray(aisle, "lengths", where), where + ".lengths") : List.of(), widths, arcade,
                aisle.has("outer") ? stringList(requiredArray(aisle, "outer", where)) : List.of(),
                requiredString(roof, "profile", where + ".roof"), intValue(roof.get("baseY"), where + ".roof.baseY"),
                roomType(requiredString(aisle, "type", where)), structure,
                aisle.has("minBays") ? intValue(aisle.get("minBays"), where + ".minBays") : 1,
                optionalBoolean(aisle, "fullLength", false));
    }

    private static List<LayoutConfig.Composition> parseCompositions(JsonObject layout) {
        if (!layout.has("compose")) return List.of();
        List<LayoutConfig.Composition> result = new ArrayList<>();
        for (JsonElement element : requiredArray(layout, "compose", "layout")) {
            JsonObject item = object(element, "layout composition");
            if (item.has("choices")) continue;
            strictKeys(item, Set.of("room", "host", "sides", "offsetMin", "offsetMax"), "layout composition");
            List<com.buildgen.geom.Side> sides = new ArrayList<>();
            for (String side : stringList(requiredArray(item, "sides", "layout composition"))) {
                try { sides.add(com.buildgen.geom.Side.valueOf(side.toUpperCase(java.util.Locale.ROOT))); }
                catch (IllegalArgumentException bad) { throw new ConfigException("layout composition side must be NORTH/SOUTH/EAST/WEST: " + side); }
            }
            result.add(new LayoutConfig.Composition(requiredString(item, "room", "layout composition"),
                    requiredString(item, "host", "layout composition"), sides,
                    item.has("offsetMin") ? intValue(item.get("offsetMin"), "composition offsetMin") : 0,
                    item.has("offsetMax") ? intValue(item.get("offsetMax"), "composition offsetMax") : 0));
        }
        return List.copyOf(result);
    }

    private static List<LayoutConfig.CompositionGroup> parseCompositionGroups(JsonObject layout) {
        if (!layout.has("compose")) return List.of();
        List<LayoutConfig.CompositionGroup> result = new ArrayList<>();
        boolean seenGroup = false;
        for (var element : requiredArray(layout, "compose", "layout")) {
            String where = "layout.compose group";
            JsonObject group = object(element, where);
            if (!group.has("choices")) {
                if (seenGroup) throw new ConfigException("layout.compose required joins must precede optional groups");
                continue;
            }
            seenGroup = true;
            strictKeys(group, Set.of("id", "emptyWeight", "choices"), where);
            var choices = new ArrayList<LayoutConfig.CompositionChoice>();
            for (var raw : requiredArray(group, "choices", where)) {
                JsonObject choice = object(raw, where);
                strictKeys(choice, Set.of("room", "host", "hosts", "sides", "offsetMin", "offsetMax", "inside", "mirror", "weight"), where);
                if (choice.has("host") == choice.has("hosts")) throw new ConfigException(where + " needs host or hosts, not both");
                List<String> hosts = choice.has("host") ? List.of(requiredString(choice, "host", where))
                        : stringList(requiredArray(choice, "hosts", where));
                List<com.buildgen.geom.Side> sides = new ArrayList<>();
                for (String side : stringList(requiredArray(choice, "sides", where))) {
                    try { sides.add(com.buildgen.geom.Side.valueOf(side.toUpperCase(java.util.Locale.ROOT))); }
                    catch (IllegalArgumentException bad) { throw new ConfigException(where + " invalid side: " + side); }
                }
                choices.add(new LayoutConfig.CompositionChoice(requiredString(choice, "room", where), hosts, sides,
                        choice.has("offsetMin") ? intValue(choice.get("offsetMin"), where) : 0,
                        choice.has("offsetMax") ? intValue(choice.get("offsetMax"), where) : 0,
                        choice.has("inside") ? intValue(choice.get("inside"), where) : 0,
                        choice.has("mirror") ? requiredString(choice, "mirror", where) : null,
                        choice.has("weight") ? intValue(choice.get("weight"), where) : 1));
            }
            result.add(new LayoutConfig.CompositionGroup(requiredString(group, "id", where),
                    group.has("emptyWeight") ? intValue(group.get("emptyWeight"), where) : 0, choices));
        }
        return List.copyOf(result);
    }

    private static BayLayout parseBayLayout(JsonObject bays) {
        String where = "layout.bays";
        strictKeys(bays, Set.of("host", "step", "sides", "wall", "light"), where);
        JsonObject wall = requiredObject(bays, "wall", where);
        strictKeys(wall, Set.of("openHeight", "grid", "tokens", "glyphSlots"), where + ".wall");
        var slots = parseGlyphSlots(wall, where + ".wall");
        JsonObject light = bays.has("light") ? requiredObject(bays, "light", where) : null;
        if (light != null) strictKeys(light, Set.of("y", "grid"), where + ".light");
        var grid = stringList(requiredArray(wall, "grid", where + ".wall"));
        if (grid.isEmpty()) throw new ConfigException(where + ".wall.grid must not be empty");
        return new BayLayout(requiredString(bays, "host", where), intValue(bays.get("step"), where + ".step"),
                stringList(requiredArray(bays, "sides", where)), intValue(wall.get("openHeight"), where + ".wall.openHeight"),
                grid,
                light == null ? 0 : intValue(light.get("y"), where + ".light.y"),
                light == null ? List.of() : stringList(requiredArray(light, "grid", where + ".light")),
                parseTokens(wall, where, "wall", slots, false), slots);
    }

    private static RoomStructureRef optionalRoomStructure(JsonObject room) {
        return room.has("roomStructure")
                ? parseRoomStructureRef(requiredObject(room, "roomStructure", "room rule"))
                : null;
    }


    private static RoomStructureRef parseRoomStructureRef(JsonObject ref) {
        strictKeys(ref, Set.of("kind", "profile"), "roomStructure");
        return new RoomStructureRef(
                requiredString(ref, "kind", "roomStructure"),
                requiredString(ref, "profile", "roomStructure"));
    }

    private static RoomDimensionsConfig parseRoomDimensions(JsonObject room, String roomId) {
        String what = "dimensions of room " + roomId;
        var choices = new ArrayList<RoomDimensionsConfig.Choice>();
        for (JsonElement element : requiredArray(room, "dimensions", what)) {
            JsonObject value = object(element, what);
            strictKeys(value, Set.of("width", "depth", "weight"), what);
            int width = intValue(value.get("width"), what + " width");
            int depth = intValue(value.get("depth"), what + " depth");
            if (width < 1 || depth < 1 || (long) width * depth > Integer.MAX_VALUE) {
                throw new ConfigException(what + " requires positive width and depth with valid area");
            }
            int weight = value.has("weight") ? intValue(value.get("weight"), what + " weight") : 1;
            choices.add(new RoomDimensionsConfig.Choice(new RoomDimensions(width, depth), weight));
        }
        return new RoomDimensionsConfig(choices);
    }

    private static RoofConfig parseRoof(JsonObject roof) {
        strictKeys(roof, Set.of("kind", "gableWindows", "atticRooms", "ridgeAxis", "section", "rooms",
                "profiles", "pieces", "stairAnnex", "lowerGableTrim"), "roof");
        String kind = requiredString(roof, "kind", "roof");
        if (!"rooms".equals(kind) && (roof.has("rooms") || roof.has("profiles") || roof.has("pieces"))) {
            throw new ConfigException("roof.rooms requires roof kind 'rooms'");
        }
        GableWindowRule gable = GableWindowRule.disabled();
        if (roof.has("gableWindows")) {
            JsonObject object = requiredObject(roof, "gableWindows", "roof");
            gable = parseGableWindows(object);
        }
        List<RoofConfig.AtticRoom> rooms = new ArrayList<>();
        if (roof.has("atticRooms")) {
            for (JsonElement entry : requiredArray(roof, "atticRooms", "roof")) {
                if (entry.isJsonPrimitive() && entry.getAsJsonPrimitive().isString()) {
                    rooms.add(new RoofConfig.AtticRoom(entry.getAsString(), List.of()));
                    continue;
                }
                JsonObject room = object(entry, "roof.atticRooms entry");
                strictKeys(room, Set.of("template", "furniture"), "roof.atticRooms entry");
                List<RoofConfig.Extra> extras = new ArrayList<>();
                if (room.has("furniture")) {
                    for (var item : requiredObject(room, "furniture", "attic room").entrySet()) {
                        String where = "attic furniture " + item.getKey();
                        JsonObject rule = object(item.getValue(), where);
                        strictKeys(rule, Set.of("chance", "count", "areaPerCopy", "allowLow"), where);
                        extras.add(new RoofConfig.Extra(item.getKey(),
                                rule.has("chance") ? intValue(rule.get("chance"), where) : 100,
                                rule.has("count") ? intValue(rule.get("count"), where) : 1,
                                rule.has("areaPerCopy") ? intValue(rule.get("areaPerCopy"), where) : 1,
                                optionalBoolean(rule, "allowLow", false)));
                    }
                }
                rooms.add(new RoofConfig.AtticRoom(requiredString(room, "template", "attic room"), extras));
            }
        }
        RoofConfig.RidgeAxis ridgeAxis = roof.has("ridgeAxis") ? parseRoofAxis(roof, "roof") : null;
        RoofSectionProfile section = roof.has("section")
                ? parseRoofSectionProfile(roof.get("section").toString()) : null;
        Map<String, RoomRoofProfile> roomRoofs = new LinkedHashMap<>();
        if (roof.has("rooms")) {
            for (var entry : requiredObject(roof, "rooms", "roof").entrySet()) {
                String id = entry.getKey();
                roomRoofs.put(id, parseRoomRoof(id, object(entry.getValue(), "roof.rooms." + id)));
            }
        }
        Map<String, RoomRoofProfile> profiles = new LinkedHashMap<>();
        if (roof.has("profiles")) {
            for (var entry : requiredObject(roof, "profiles", "roof").entrySet()) {
                profiles.put(entry.getKey(), parseRoomRoof(entry.getKey(),
                        object(entry.getValue(), "roof.profiles." + entry.getKey())));
            }
        }
        Map<String, RoofConfig.RoomPiece> pieces = new LinkedHashMap<>();
        if (roof.has("pieces")) {
            for (var entry : requiredObject(roof, "pieces", "roof").entrySet()) {
                String where = "roof.pieces." + entry.getKey();
                JsonObject piece = object(entry.getValue(), where);
                strictKeys(piece, Set.of("rooms", "profile", "part", "baseY", "abut", "sequence"), where);
                String part = piece.has("part") ? requiredString(piece, "part", where) : "full";
                RoofConfig.Part face;
                try {
                    face = RoofConfig.Part.valueOf(part.toUpperCase(java.util.Locale.ROOT));
                } catch (IllegalArgumentException invalid) {
                    throw new ConfigException(where + ".part must be full, left or right");
                }
                pieces.put(entry.getKey(), new RoofConfig.RoomPiece(
                        stringList(requiredArray(piece, "rooms", where)),
                        requiredString(piece, "profile", where), face,
                        piece.has("baseY") ? intValue(piece.get("baseY"), where + ".baseY") : 0,
                        piece.has("abut") ? requiredString(piece, "abut", where) : null,
                        piece.has("sequence") ? parseRoofSequence(piece, where) : null));
            }
        }
        var stairAnnex = roof.has("stairAnnex")
                ? parseRoomRoof("stairAnnex", requiredObject(roof, "stairAnnex", "roof")) : null;
        return new RoofConfig(kind, gable, rooms, ridgeAxis, section, roomRoofs, profiles, pieces, stairAnnex,
                roof.has("lowerGableTrim") ? materialSlot(requiredString(roof, "lowerGableTrim", "roof")) : null);
    }

    private static RoofConfig.RidgeAxis parseRoofAxis(JsonObject holder, String where) {
        String raw = requiredString(holder, "ridgeAxis", where).trim().toUpperCase(java.util.Locale.ROOT);
        try {
            return RoofConfig.RidgeAxis.valueOf(raw);
        } catch (IllegalArgumentException invalid) {
            throw new ConfigException(where + ".ridgeAxis must be X or Z: " + raw);
        }
    }

    private static RoomRoofProfile parseRoomRoof(String id, JsonObject room) {
        String where = "roof.rooms." + id;
        strictKeys(room, Set.of("ridgeAxis", "tokens", "glyphSlots", "stretch", "across", "overhang", "ridge",
                "slices", "sections", "sequence"), where);
        RoomRoofProfile.Across across = null;
        if (room.has("across")) {
            JsonObject shape = requiredObject(room, "across", where);
            String path = where + ".across";
            strictKeys(shape, Set.of("left", "right", "rise"), path);
            across = new RoomRoofProfile.Across(roofColumnRange(shape, "left", path),
                    roofColumnRange(shape, "right", path), intValue(shape.get("rise"), path + ".rise"));
        }
        RoomRoofProfile.Overhang overhang = RoomRoofProfile.Overhang.NONE;
        if (room.has("overhang")) {
            JsonObject extensions = requiredObject(room, "overhang", where);
            String path = where + ".overhang";
            strictKeys(extensions, Set.of("left", "right"), path);
            overhang = new RoomRoofProfile.Overhang(
                    extensions.has("left") ? intValue(extensions.get("left"), path + ".left") : 0,
                    extensions.has("right") ? intValue(extensions.get("right"), path + ".right") : 0);
        }
        var glyphSlots = parseGlyphSlots(room, where);
        var tokens = parseTokens(room, "room roof", id, glyphSlots, false);
        Map<String, RoomRoofProfile.Slice> slices = new LinkedHashMap<>();
        for (var entry : requiredObject(room, "slices", where).entrySet()) {
            String name = entry.getKey();
            String path = where + ".slices." + name;
            JsonObject slice = object(entry.getValue(), path);
            if (slice.has("arch")) {
                strictKeys(slice, Set.of("arch"), path);
                slices.put(name, new RoomRoofProfile.Slice(0, List.of(), null, false, false,
                        parseRoomRoofArch(requiredObject(slice, "arch", path), path + ".arch")));
                continue;
            }
            strictKeys(slice, Set.of("baseY", "grid", "fit", "stretch", "carry"), path);
            int baseY = slice.has("baseY") ? intValue(slice.get("baseY"), path + ".baseY") : 0;
            String fit = slice.has("fit") ? requiredString(slice, "fit", path) : "slope";
            if (!fit.equals("slope") && !fit.equals("level") && !fit.equals("center")) {
                throw new ConfigException(path + ".fit must be slope, level or center");
            }
            if (fit.equals("level") != slice.has("stretch")) {
                throw new ConfigException(path + ".stretch is required only when fit is level");
            }
            Integer level = fit.equals("level") ? intValue(slice.get("stretch"), path + ".stretch") : null;
            slices.put(name, new RoomRoofProfile.Slice(baseY, stringList(requiredArray(slice, "grid", path)),
                    level, optionalBoolean(slice, "carry", false), fit.equals("center"), null));
        }
        Map<String, List<String>> sections = new LinkedHashMap<>();
        JsonObject combinations = requiredObject(room, "sections", where);
        for (var entry : combinations.entrySet()) {
            sections.put(entry.getKey(), stringList(requiredArray(combinations, entry.getKey(), where + ".sections")));
        }
        Integer stretch = room.has("stretch") ? intValue(room.get("stretch"), where + ".stretch") : null;
        var ridge = room.has("ridge") ? roofColumnRange(room, "ridge", where) : null;
        return RoomRoofProfile.of(id, parseRoofAxis(room, where), stretch, across, overhang, ridge, tokens, glyphSlots,
                slices, sections, parseRoofSequence(room, where));
    }

    private static RoomRoofArch parseRoomRoofArch(JsonObject arch, String where) {
        strictKeys(arch, Set.of("inset", "spring", "rise", "thickness", "curve", "glyphs"), where);
        var curve = new ArrayList<RoomRoofArch.Point>();
        for (JsonElement point : requiredArray(arch, "curve", where)) {
            if (!point.isJsonArray() || point.getAsJsonArray().size() != 2) {
                throw new ConfigException(where + ".curve points must be [x,y] pairs");
            }
            curve.add(new RoomRoofArch.Point(roofDecimal(point.getAsJsonArray().get(0), where + ".curve x"),
                    roofDecimal(point.getAsJsonArray().get(1), where + ".curve y")));
        }
        JsonObject glyphs = requiredObject(arch, "glyphs", where);
        String path = where + ".glyphs";
        strictKeys(glyphs, Set.of("full", "bottom", "top", "bottomLeft", "bottomRight", "topLeft", "topRight"), path);
        return new RoomRoofArch(arch.has("inset") ? intValue(arch.get("inset"), where + ".inset") : 1,
                roofDecimal(arch.get("spring"), where + ".spring"), roofDecimal(arch.get("rise"), where + ".rise"),
                roofDecimal(arch.get("thickness"), where + ".thickness"), curve,
                new RoomRoofArch.Glyphs(roofGlyph(glyphs, "full", path, null),
                        roofGlyph(glyphs, "bottom", path, '■'), roofGlyph(glyphs, "top", path, '□'),
                        roofGlyph(glyphs, "bottomLeft", path, '→'), roofGlyph(glyphs, "bottomRight", path, '←'),
                        roofGlyph(glyphs, "topLeft", path, '⇒'), roofGlyph(glyphs, "topRight", path, '⇐')));
    }

    private static char roofGlyph(JsonObject glyphs, String field, String where, Character fallback) {
        if (fallback != null && !glyphs.has(field)) return fallback;
        return singleChar(requiredString(glyphs, field, where), where + "." + field);
    }

    private static double roofDecimal(JsonElement value, String where) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()
                || !Double.isFinite(value.getAsDouble())) throw new ConfigException(where + " must be a finite number");
        return value.getAsDouble();
    }

    private static RoomRoofProfile.Sequence parseRoofSequence(JsonObject room, String where) {
        JsonElement raw = room.get("sequence");
        RoomRoofProfile.Sequence sequence;
        if (raw != null && raw.isJsonArray()) {
            sequence = new RoomRoofProfile.Sequence(stringList(raw.getAsJsonArray()), List.of(), List.of());
        } else {
            JsonObject parts = requiredObject(room, "sequence", where);
            String path = where + ".sequence";
            if (parts.has("bays")) {
                strictKeys(parts, Set.of("bays"), path);
                JsonObject section = requiredObject(parts, "bays", path);
                strictKeys(section, Set.of("axis", "span", "start", "end"), path + ".bays");
                String axis = requiredString(section, "axis", path);
                return new RoomRoofProfile.Sequence(List.of(), List.of(), List.of(), new RoomRoofProfile.BaySections(
                        axis, requiredString(section, "span", path),
                        section.has("start") ? requiredString(section, "start", path) : axis,
                        section.has("end") ? requiredString(section, "end", path) : axis));
            }
            strictKeys(parts, Set.of("start", "repeat", "end"), path);
            List<String> repeat = stringList(requiredArray(parts, "repeat", path));
            if (repeat.isEmpty()) throw new ConfigException(path + ".repeat must not be empty");
            sequence = new RoomRoofProfile.Sequence(
                    parts.has("start") ? stringList(requiredArray(parts, "start", path)) : List.of(),
                    repeat,
                    parts.has("end") ? stringList(requiredArray(parts, "end", path)) : List.of());
        }
        return sequence;
    }

    private static RoomRoofProfile.Columns roofColumnRange(JsonObject shape, String key, String where) {
        List<Integer> values = intList(requiredArray(shape, key, where), where + "." + key);
        if (values.size() != 2) throw new ConfigException(where + "." + key + " requires [start, end)");
        return new RoomRoofProfile.Columns(values.get(0), values.get(1));
    }

    /** Parses one symmetric double-pitch cross-section; heights are relative to the eave surface B. */
    public static RoofSectionProfile parseRoofSectionProfile(String json) {
        JsonObject root = object(json, "roof section profile");
        strictKeys(root, Set.of("id", "heights", "fixedRises", "repeatRises", "flatTop"), "roof section profile");
        String id = requiredString(root, "id", "roof section profile");
        List<Integer> heights = root.has("heights")
                ? intList(requiredArray(root, "heights", "roof section profile"), "roof section height")
                : List.of();
        List<Integer> fixed = root.has("fixedRises")
                ? intList(requiredArray(root, "fixedRises", "roof section profile"), "roof section fixed rise")
                : List.of();
        List<Integer> repeat = root.has("repeatRises")
                ? intList(requiredArray(root, "repeatRises", "roof section profile"), "roof section repeat rise")
                : List.of();
        Integer flatTop = root.has("flatTop")
                ? intValue(root.get("flatTop"), "roof section flatTop") : null;
        return new RoofSectionProfile(id, heights, fixed, repeat, flatTop);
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
        List<Integer> widths = windows.has("widthPriority")
                ? intList(requiredArray(windows, "widthPriority", "gableWindows"), "gable window width")
                : List.of(2, 1);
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

    private static Map<String, ComponentRule> componentRules(
            JsonObject holder, StylePack roomStyle) {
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
            boolean roomFurniture = holder.has("type") && ComponentCatalog.isFurnitureTemplate(id);
            boolean roomTemplate = roomStyle != null && !ComponentCatalog.componentIds().contains(id);
            ComponentProfile furniture = roomTemplate ? roomStyle.furnitureTemplates().get(id) : null;
            boolean priorityFurniture = furniture != null && TemplatePlacements.supports(furniture.placement())
                    && !"shack".equals(furniture.placement()) && !"cabinet".equals(furniture.placement());
            ComponentProfile cabinet = roomTemplate ? roomStyle.cabinetTemplates().get(id) : null;
            boolean priorityCabinet = cabinet != null && "cabinet".equals(cabinet.placement());
            var rule = parseComponentRule(id, object(entry.getValue(),
                    "component rule '" + id + "'"), false, roomFurniture, priorityFurniture, priorityCabinet);
            if ((roomFurniture || priorityFurniture) && rule.requiresPlacement()) {
                validateRequiredFurniture(id, rule);
                for (var override : rule.storeys().values()) validateRequiredFurniture(id, override);
            }
            rules.put(id, rule);
        }
        return rules;
    }

    private static void validateRequiredFurniture(String id, ComponentRule rule) {
        if (Boolean.FALSE.equals(rule.enabled()) || rule.chance() != null && rule.chance() != 100
                || rule.count() != null && rule.count().min() == 0) {
            throw new ConfigException("required room furniture '" + id
                    + "' must be enabled with chance 100 and positive count");
        }
    }

    private static ComponentRule parseComponentRule(
            String id, JsonObject rule, boolean storeyRule, boolean roomFurniture,
            boolean priorityFurniture, boolean priorityCabinet) {
        String where = "component rule '" + id + "'";
        Set<String> allowed = new java.util.LinkedHashSet<>(
                Set.of("enabled", "chance", "count", "storeys"));
        if (!storeyRule) {
            allowed.addAll(componentSpecificKeys(id));
            if (roomFurniture) allowed.add("required");
            if (priorityFurniture || priorityCabinet) allowed.add("priority");
        }
        strictKeys(rule, allowed, where);
        ComponentRule.Priority priority = null;
        if (rule.has("priority")) {
            if (rule.has("required")) {
                throw new ConfigException(where + " cannot specify both priority and required");
            }
            priority = switch (requiredString(rule, "priority", where)) {
                case "required" -> ComponentRule.Priority.REQUIRED;
                case "preferred" -> ComponentRule.Priority.PREFERRED;
                case "normal" -> ComponentRule.Priority.NORMAL;
                default -> throw new ConfigException(where + " priority must be required, preferred or normal");
            };
            if (priorityCabinet && priority == ComponentRule.Priority.REQUIRED) {
                throw new ConfigException(where + " cabinet priority must be preferred or normal");
            }
        }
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
                    rule, "storeys", where).entrySet()) {
                int storey = parseIntKey(entry.getKey(), "component storey");
                storeys.put(storey, parseComponentRule(id,
                        object(entry.getValue(), "storey rule"), true, false, false, false));
            }
        }
        List<Integer> widthPriority = null;
        Integer storeyLimit = null;
        Boolean fallbackOne = null;
        Integer secondChance = null;
        Boolean allowOutsideProjection = null;
        Boolean required = null;
        if (!storeyRule) {
            if (rule.has("widthPriority")) {
                widthPriority = intList(requiredArray(rule, "widthPriority",
                        "component rule '" + id + "'"), "widthPriority value");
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
            if (rule.has("required")) {
                required = optionalBoolean(rule, "required", false);
            }
        }
        return new ComponentRule(enabled, chance, count, storeys,
                widthPriority, storeyLimit, fallbackOne, secondChance,
                allowOutsideProjection, required, priority);
    }

    private static Set<String> componentSpecificKeys(String id) {
        return switch (id) {
            case "windows" -> Set.of("widthPriority", "storeyLimit", "fallbackOne");
            case "dormer" -> Set.of("widthPriority");
            case "support_posts" -> Set.of("widthPriority", "allowOutsideProjection");
            case "exterior_wall_light", "terrace_railing_light" -> Set.of("widthPriority");
            case "ceiling_light", "wall_light" -> Set.of("widthPriority");
            case "attic_ladder" -> Set.of("secondChance");
            case "chimney", "shack" -> Set.of("required");
            case "dining_table_set" -> Set.of("widthPriority");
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

    private static RoomType programRoomType(JsonObject room) {
        RoomType type = roomType(requiredString(room, "type", "room"));
        if (!type.isProgramRoom() && type != RoomType.ENTRY_HALL) throw new ConfigException("not a program room: " + type);
        return type;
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
