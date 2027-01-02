package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.ConfigLoader;
import com.buildgen.config.LayoutConfig;
import com.buildgen.config.RoomStructureProfile;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.StylePack;
import com.buildgen.style.StyleRegistry;
import com.buildgen.world.MinecraftBlockCatalog;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import net.minecraft.core.Direction;
import net.neoforged.fml.ModList;

/** Adapter for placing existing room furniture without rebuilding the source building. */
public final class PublicRoom {
    public record Bench(List<WorldIntent> blocks, CellSet clearance, CellSet access, Direction inward) {}
    public record Waymark(Direction inward, List<WorldIntent> beam, List<WorldIntent> post) {}
    public record StreetModules(List<Bench> benches, List<Waymark> waymarks) {}

    private static final String BENCH = "garden_bench";
    private static final String OWNER = "component." + BENCH;

    private PublicRoom() {}

    private static class Bundled {
        static final GenerationRuntime RUNTIME = new GenerationRuntime(
                ModList.get() == null ? GenerationRuntime.defaults().blocks() : MinecraftBlockCatalog.INSTANCE,
                ConfigLoader.loadBundledStateMappings(), ConfigLoader.loadBundledColors());
    }

    /** Origin-relative modules, with all directions already resolved by the furniture renderer. */
    public static List<Bench> benches(String blueprint, HousePlan source) {
        var style = StyleRegistry.find(source.styleId()).orElseThrow();
        var config = BuildingBlueprintRegistry.configFor(blueprint);
        long seed = source.resolvedSeed();
        var materials = MaterialResolver.resolveStyle(style,Bundled.RUNTIME.blocks(),seed,config.materialRoles());
        return benches(context(config,style,materials,seed,Bundled.RUNTIME));
    }

    /** Street modules share the village's palette, not the plaza building's material draw. */
    public static StreetModules streetModules(String blueprint, HousePlan source, MaterialPalette materials, long seed) {
        return streetModules(blueprint,source,materials,seed,Bundled.RUNTIME);
    }

    /** Worker-safe overload that honors a frozen {@link GenerationRuntime} on background threads. */
    public static StreetModules streetModules(String blueprint, HousePlan source, MaterialPalette materials,
                                              long seed, GenerationRuntime runtime) {
        var effective = runtime == null ? Bundled.RUNTIME : runtime;
        var style = StyleRegistry.find(source.styleId()).orElseThrow();
        var context = context(BuildingBlueprintRegistry.configFor(blueprint),style,materials,seed,effective);
        return new StreetModules(benches(context),waymarks(context));
    }

    private static ComponentContext context(com.buildgen.config.BuildingConfig config, StylePack style,
                                            MaterialPalette materials, long seed, GenerationRuntime runtime) {
        // The renderer requires a floor/shell context; only the first room is needed for this unconfined placement.
        var program = RoomProgramPolicy.choose(seed,config.toBlueprint(),config.rules().layout());
        var host = new RoomProgram(1,program.storeyHeight(),List.of(program.required().getFirst()),List.of());
        var ground = GroundFloorPlanner.plan(seed,host,HouseGenerator.SITE,null,null,LayoutConfig.DEFAULT,List.of());
        var shell = ShellBuilder.build(ground);
        var doors = DoorPlanner.plan(ground,false,true);
        var roof = RoofGenerator.emptyPlan(host.storeyHeight());
        return new ComponentContext(ground,shell,doors,Optional.empty(),Optional.empty(),Optional.empty(),
                materials,Orientation.of(Direction.SOUTH),seed,0,1,0,host.storeyHeight(),Optional.empty(),
                roof,RoofSurfaceIndex.of(roof),config,style,List.of(),CellSet.of(),LightEmissionResolver.NONE,runtime);
    }

    private static List<Bench> benches(ComponentContext context) {
        var furniture = context.style().furnitureTemplates().get(BENCH);
        if (furniture == null) return List.of();
        var orientation = context.orientation();
        var out = new ArrayList<Bench>();
        for (var inward : Direction.Plane.HORIZONTAL) {
            for (int width : furniture.orderedWidths(List.of())) {
                var variant = furniture.widthVariant(width);
                var rows = ComponentProfileRenderer.furnitureRows(variant,ComponentProfile.Anchor.STOREY_1);
                if (rows.isEmpty()) continue;
                var span = new ComponentPlacement.StoreySpan(ComponentProfile.Anchor.STOREY_1,0,rows.lastKey()+1);
                var placement = new ComponentPlacement(null,0,0,inward,inward.getOpposite(),width,List.of(span),false);
                var access = CellSet.builder();
                var clearance = CellSet.builder();
                var intents = new ArrayList<BlockIntent>();
                ComponentProfileRenderer.render(context,furniture,placement,OWNER,
                        ComponentWorld.of(List.of(),0),intents,(cell,y,token) -> {
                            if (token == '@' || token == '~' || token == '!') {
                                var p = offset(orientation,cell[0],y,cell[1]);
                                var column = new RectInt(p.x(),p.x()+1,p.z(),p.z()+1);
                                clearance.add(column);
                                if (token == '@') access.add(column);
                                return false;
                            }
                            return true;
                        });
                var operating = access.build();
                if (!intents.isEmpty() && !operating.isEmpty()) {
                    var blocks = intents.stream().map(b -> new WorldIntent(offset(orientation,context.planX(b.pos()),
                            context.planY(b.pos()),context.planZ(b.pos())),b.state(),b.owner(),b.priority(),
                            b.onlyIfReplaceable())).toList();
                    out.add(new Bench(blocks,clearance.build(),operating,orientation.toWorldDirection(inward)));
                }
            }
        }
        return List.copyOf(out);
    }

    private static List<Waymark> waymarks(ComponentContext context) {
        var profile = context.style().roomStructures().get("waymark");
        if (profile == null) return List.of();
        var rows = new TreeMap<Integer,RoomStructureProfile.Tile>();
        for (var row : profile.slices()) {
            if (row.anchors().contains(ComponentProfile.Anchor.STOREY_1)
                    && row.from() == ComponentProfile.OffsetFrom.FLOOR && row.offset() > 0) {
                rows.put(row.offset(),row.center());
            }
        }
        var lamps = rows.entrySet().stream().filter(row -> middle(row.getValue()).chars()
                .anyMatch(glyph -> MaterialSlot.of("LANTERN").equals(profile.actionAt((char) glyph).slot())))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Waymark has no lantern row"));
        var resolver = new TokenStateResolver(context,profile);
        var out = new ArrayList<Waymark>();
        for (var inward : Direction.Plane.HORIZONTAL) {
            var span = new ComponentPlacement.StoreySpan(ComponentProfile.Anchor.STOREY_1,0,lamps.getKey()+1);
            var placement = new ComponentPlacement(null,0,0,inward,inward.getOpposite(),1,List.of(span),false);
            var beam = new ArrayList<WorldIntent>();
            var post = new ArrayList<WorldIntent>();
            WorldIntent lamp = null;
            for (var row : rows.headMap(lamps.getKey(),true).entrySet()) {
                var strip = middle(row.getValue());
                for (int col=0; col<strip.length(); col++) {
                    int dx = col-strip.length()/2;
                    int y = row.getKey();
                    char glyph = strip.charAt(col);
                    if (dx!=0 && y<lamps.getKey()-1) continue;
                    var state = resolver.state(glyph,placement,Map.of(),new GridPos(dx,y,0));
                    if (state==null || state.equals(BlockSpec.AIR)) continue;
                    var tangent = placement.tangent();
                    var block = new WorldIntent(offset(context.orientation(),dx*tangent.getStepX(),y,
                            dx*tangent.getStepZ()),state,"plaza.feature",0);
                    beam.add(block);
                    if (dx==0 && y<lamps.getKey()) post.add(block);
                    if (y==lamps.getKey() && MaterialSlot.of("LANTERN").equals(profile.actionAt(glyph).slot())) lamp=block;
                }
            }
            if (lamp==null || post.isEmpty()) throw new IllegalArgumentException("Waymark has no standing lamp or post");
            post.add(new WorldIntent(new GridPos(0,lamp.pos().y(),0),lamp.state(),lamp.owner(),lamp.priority()));
            out.add(new Waymark(context.orientation().toWorldDirection(inward),List.copyOf(beam),List.copyOf(post)));
        }
        return List.copyOf(out);
    }

    private static String middle(RoomStructureProfile.Tile tile) { return tile.grid().get(tile.height()/2); }

    private static GridPos offset(Orientation orientation, int x, int y, int z) {
        // Same frame as state resolution; offset zero is the first standing row, not the floor.
        return orientation.toWorld(new GridPos(0,-1,0),new LocalPos(x,y,z));
    }
}
