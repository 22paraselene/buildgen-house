package com.buildgen.plan;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.LayoutConfig;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.StylePack;
import com.buildgen.style.StylePackRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.Direction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 按建筑 ID 取得蓝图与配置。房间程序、楼梯候选、外壳和门、上层及附属空间
 * 先完成规划，再由 HouseBlockPlanner 输出意图。只有 PlanValidationException
 * 进入既有候选回退，具体顺序见 attempts 与 assemble。单层回退受楼层权重约束。
 * 同种子复现还需相同的配置、材料目录、运行环境和朝向。这里不写世界。
 */
public final class HouseGenerator {
    private static final Logger LOGGER = LoggerFactory.getLogger(HouseGenerator.class);
    /** Bumped whenever local geometry or block output changes for the same seed. */
    public static final int GENERATOR_VERSION = 220;
    /** 单栋布局的局部规划画布，不代表实际占地或地形修整范围。 */
    public static final CellSet SITE = CellSet.of(new RectInt(-28, 44, -10, 46));

    private HouseGenerator() {
    }

    /**
     * Everything one successful attempt produced: the finished plan plus the
     * intermediate geometry the block audit needs. Exposed package-private so
     * tests can verify posts and windows against the real shells instead of a
     * rebuilt approximation.
     */
    record HouseAssembly(
            HousePlan plan,
            GroundFloorPlan ground,
            BuildingShell groundShell,
            DoorPlan doors,
            DoorVariantPlanner.Plan doorVariants,
            Optional<UpperFloorPlan> upper,
            Optional<BuildingShell> upperShell,
            Optional<StairFlight> flight,
            List<UpperFloorPlan> upperFloors,
            List<BuildingShell> upperShells,
            List<StairFlight> flights) {

        HouseAssembly {
            upperFloors = upperFloors.isEmpty() ? upper.stream().toList() : List.copyOf(upperFloors);
            upperShells = upperShells.isEmpty() ? upperShell.stream().toList() : List.copyOf(upperShells);
            flights = flights.isEmpty() ? flight.stream().toList() : List.copyOf(flights);
        }
    }

    public static HousePlan generate(GenerationContext context) {
        return generate(context, LightEmissionResolver.NONE,
                GenerationRuntime.defaults());
    }

    public static HousePlan generate(
            GenerationContext context, LightEmissionResolver lightEmission) {
        return generate(context, lightEmission, GenerationRuntime.defaults());
    }

    public static HousePlan generate(
            GenerationContext context, LightEmissionResolver lightEmission,
            GenerationRuntime runtime) {
        return assemble(context, lightEmission, runtime).plan();
    }

    static HouseAssembly assemble(GenerationContext context) {
        return assemble(context, LightEmissionResolver.NONE,
                GenerationRuntime.defaults());
    }

    static HouseAssembly assemble(
            GenerationContext context, LightEmissionResolver lightEmission) {
        return assemble(context, lightEmission, GenerationRuntime.defaults());
    }

    static HouseAssembly assemble(
            GenerationContext context, LightEmissionResolver lightEmission,
            GenerationRuntime runtime) {
        return assemble(prepareLayouts(context), context, lightEmission, runtime);
    }

    /** Explicit building config entry used by components that are disabled in the bundled house. */
    static HouseAssembly assemble(
            GenerationContext context, LightEmissionResolver lightEmission,
            GenerationRuntime runtime, BuildingConfig config) {
        return assemble(new PreparedLayouts(context, Objects.requireNonNull(config, "config")),
                context, lightEmission, runtime);
    }

    static PreparedLayouts prepareLayouts(GenerationContext context) {
        return prepareLayouts(context, null);
    }

    static PreparedLayouts prepareLayouts(GenerationContext context, BuildingConfig config) {
        return new PreparedLayouts(context, config);
    }

    static HouseAssembly assemble(PreparedLayouts prepared, GenerationContext context,
            LightEmissionResolver lightEmission, GenerationRuntime runtime) {
        var recipe = prepared.recipe(context);
        Objects.requireNonNull(lightEmission, "lightEmission");
        Objects.requireNonNull(runtime, "runtime");
        PlanValidationException lastFailure = null;
        for (LayoutAttempt attempt : recipe.attempts()) {
            RoomPlanningMetrics.attempt();
            if (attempt.kind != null) {
                RoomPlanningMetrics.stair();
            }
            if (attempt.program.targetFloors() < recipe.requestedFloors()) {
                RoomPlanningMetrics.lowerFallback();
            }
            try {
                HouseAssembly assembly = assembleWithKind(context, recipe, attempt, lightEmission, runtime);
                RoomPlanningMetrics.success();
                return assembly;
            } catch (PlanValidationException failure) {
                RoomPlanningMetrics.exception();
                lastFailure = failure;
            }
        }
        throw lastFailure;
    }

    /** Single-caller memo for one blueprint, seed and style; never retains rendered blocks. */
    static final class PreparedLayouts {
        private final GenerationContext source;
        private final BuildingConfig explicitConfig;
        private LayoutRecipe recipe;

        private PreparedLayouts(GenerationContext context, BuildingConfig explicitConfig) {
            this.source = Objects.requireNonNull(context, "context");
            this.explicitConfig = explicitConfig;
        }

        private synchronized LayoutRecipe recipe(GenerationContext context) {
            if (!source.blueprintId().equals(context.blueprintId())
                    || source.resolvedSeed() != context.resolvedSeed()
                    || !source.styleId().equals(context.styleId()) || source.style() != context.style()) {
                throw new IllegalArgumentException("prepared layouts require the same blueprint, seed and style");
            }
            if (recipe == null) {
                BuildingBlueprint blueprint = explicitConfig == null
                        ? BuildingBlueprintRegistry.byId(source.blueprintId()) : explicitConfig.toBlueprint();
                BuildingConfig config = explicitConfig == null
                        ? BuildingBlueprintRegistry.configFor(blueprint.id()) : explicitConfig;
                long seed = source.resolvedSeed();
                StylePack style = resolveStylePack(source);
                var specialRooms = SpecialRoomHandler.select(seed, style, config.specialRooms());
                var components = List.copyOf(componentSettings(config));
                var policy = RoomProgramPolicy.choose(seed, blueprint, config.rules().layout());
                boolean canLowerWithoutReprogramming = !config.hasFloorSpecificRooms()
                        && config.floors().stream().anyMatch(floor -> floor.floors() == 1);
                var stairKinds = java.util.EnumSet.noneOf(StairKind.class);
                for (var room : specialRooms) {
                    if (room.isStair() && room.stairKind() != null) stairKinds.add(room.stairKind());
                }
                boolean restrictStairKinds = !config.rules().layout().composed()
                        && !canLowerWithoutReprogramming && !stairKinds.isEmpty();
                var candidates = new ArrayList<LayoutAttempt>();
                for (RoomProgram program : attempts(policy, blueprint, seed, config.rules().layout().mode())) {
                    if (program.targetFloors() <= 1) {
                        candidates.add(new LayoutAttempt(program, null));
                    } else {
                        StairKind preferred = GroundFloorPlanner.chooseStairKind(seed);
                        StairKind other = preferred == StairKind.STRAIGHT ? StairKind.SPIRAL : StairKind.STRAIGHT;
                        // Missing kinds can still produce a permitted single floor. With no
                        // selected kinds, retain the original layout failure diagnostics.
                        if (!restrictStairKinds || stairKinds.contains(preferred)) {
                            candidates.add(new LayoutAttempt(program, preferred));
                        }
                        if (!restrictStairKinds || stairKinds.contains(other)) {
                            candidates.add(new LayoutAttempt(program, other));
                        }
                    }
                }
                recipe = new LayoutRecipe(config, style, specialRooms, components, policy.targetFloors(),
                        List.copyOf(candidates));
            }
            return recipe;
        }
    }

    private record LayoutRecipe(BuildingConfig config, StylePack style, List<SpecialRoomPlan> specialRooms,
            List<ComponentSetting> components, int requestedFloors, List<LayoutAttempt> attempts) {}

    private record GroundLayout(GroundFloorPlan floor, BuildingShell shell, DoorPlan doors) {}

    private record HouseLayout(GroundLayout ground, List<UpperFloorPlan> upperFloors,
            List<BuildingShell> upperShells, List<StairFlight> flights, List<DoorSite> upperDoors) {}

    /** A single geometric candidate; detail failure must not silently change its published footprint. */
    public static final class Plane {
        private final GenerationContext context;
        private final LayoutRecipe recipe;
        private final HouseLayout layout;
        private final List<String> groundNotes,upperNotes;
        private final CellSet lower,upper,clearance;
        private final HouseBlockPlanner.GroundFrame frame;
        private final CellSet footings;

        private Plane(GenerationContext context,LayoutRecipe source,LayoutAttempt attempt,HouseLayout layout){
            this.context=context;
            recipe=new LayoutRecipe(source.config(),source.style(),source.specialRooms(),source.components(),source.requestedFloors(),List.of());
            this.layout=layout;
            groundNotes=List.copyOf(attempt.groundNotes);upperNotes=List.copyOf(attempt.layoutNotes);
            var footprint=HouseBlockPlanner.projectionColumns(ground().floor());
            frame=HouseBlockPlanner.groundFrame(ground(),layout.ground().shell(),doors(),recipe.config(),context.style(),!layout.upperFloors().isEmpty());
            // The floor search only knew primary door cells. A chosen double leaf can close the last bed position.
            if(!frame.variants().extraLeafCells().isEmpty() && !recipe.config().rules().layout().composed()){
                var beds=RoomInteriorSupport.requiredGroundBeds(recipe.config(),recipe.style(),ground().program());
                var openings=doors().doorWallCells().union(frame.variants().extraLeafCells());
                for(var room:ground().floor().rooms())if(beds.contains(room.configRoomId())
                        && !RoomInteriorSupport.hasBedSpace(room,doors(),openings)){
                    RoomPlanningMetrics.bedPrecheckRejection();
                    throw new PlanValidationException("required_furniture","No bed access after door selection: "+room.id());
                }
            }
            var land=layout.ground().shell().structuralCells().union(frame.posts());
            land=land.union(RoomStructureRenderer.groundRelief(ground(),recipe.config(),recipe.style()))
                    .union(ChimneyComponent.reserve(ground(),layout.ground().shell(),doors(),layout.upperFloors(),
                            recipe.config(),recipe.style(),context.resolvedSeed(),layout.upperDoors()));
            for(var annex:ground().floor().annexPlans())land=land.union(annex.shack().floor());
            footings=land;
            lower=footprint.union(land);
            upper=layout.upperFloors().isEmpty()?CellSet.of():HouseBlockPlanner.upperFloorColumns(layout.upperFloors().getFirst());
            // The tower crown extends past the room walls but is not a terrain footing.
            var outline=lower.union(upper).dilate8();
            if (ground().towers()!=null) for (var tower:ground().towers().sites())
                outline=outline.union(CellSet.of(tower.crownBounds()));
            clearance=outline;
        }
        GroundFloorPlan ground(){return layout.ground().floor();}
        List<DoorSite> upperDoors(){return layout.upperDoors();}
        DoorPlan doors(){return layout.ground().doors();}
        CellSet lower(){return lower;}
        CellSet upper(){return upper;}
        public BuildingSite site(Direction facing){
            return BuildingSite.planned(BuildingSite.withFacing(context,facing),ground(),doors(),frame.variants(),footings,clearance,upper);
        }
        public BuildingSite finish(Direction facing,LightEmissionResolver lights,GenerationRuntime runtime){
            var target=BuildingSite.withFacing(context,facing);
            return BuildingSite.project(target,detail(target,lights,runtime));
        }
        HouseAssembly detail(LightEmissionResolver lights,GenerationRuntime runtime){
            return detail(context,lights,runtime);
        }
        private HouseAssembly detail(GenerationContext target,LightEmissionResolver lights,GenerationRuntime runtime){
            var previous=GenerationReport.drain();
            try{
                GenerationReport.addAll(groundNotes);
                var palette=MaterialResolver.resolveStyle(context.style(),runtime.blocks(),context.resolvedSeed(),recipe.config().materialRoles());
                GenerationReport.addAll(upperNotes);
                return renderLayout(target,recipe,layout,palette,lights,runtime);
            }finally{GenerationReport.clear();GenerationReport.addAll(previous);}
        }
    }

    public static Plane plane(GenerationContext context){
        var previous=GenerationReport.drain();
        try{
            var recipe=prepareLayouts(context).recipe(context);
            PlanValidationException last=null;
            for(var attempt:recipe.attempts()){
                try{
                    attempt.prepareGround(context.resolvedSeed(),recipe);
                    return new Plane(context,recipe,attempt,attempt.completeLayout(recipe));
                }catch(PlanValidationException failure){last=failure;}
            }
            throw Objects.requireNonNull(last,"Empty layout candidates");
        }finally{GenerationReport.clear();GenerationReport.addAll(previous);}
    }

    private record LayoutFailure(String stage, String message, StackTraceElement[] trace) {
        private LayoutFailure(PlanValidationException failure) {
            this(failure.stage(), failure.getMessage(), failure.getStackTrace());
        }

        private PlanValidationException replay() {
            var failure = new PlanValidationException(stage, message);
            failure.setStackTrace(trace);
            return failure;
        }
    }

    private static final class LayoutAttempt {
        private final RoomProgram program;
        private final StairKind kind;
        private GroundLayout ground;
        private HouseLayout layout;
        private LayoutFailure groundFailure;
        private LayoutFailure upperFailure;
        private List<String> groundNotes = List.of();
        private List<String> layoutNotes = List.of();

        private LayoutAttempt(RoomProgram program, StairKind kind) {
            this.program = program;
            this.kind = kind;
        }

        private void prepareGround(long seed, LayoutRecipe recipe) {
            GenerationReport.clear();
            if (ground != null || layout != null || groundFailure != null || upperFailure != null) {
                GenerationReport.addAll(groundNotes);
                if (groundFailure != null) throw groundFailure.replay();
                return;
            }
            try {
                long start=RoomPlanningMetrics.clock();
                try{ground = planGround(seed, program, kind, recipe);}
                finally{RoomPlanningMetrics.groundTime(start);}
            } catch (PlanValidationException failure) {
                groundFailure = new LayoutFailure(failure);
                throw failure;
            } finally {
                groundNotes = GenerationReport.snapshot();
            }
        }

        private HouseLayout completeLayout(LayoutRecipe recipe) {
            if (layout != null || upperFailure != null) {
                GenerationReport.addAll(layoutNotes);
                if (upperFailure != null) throw upperFailure.replay();
                return layout;
            }
            // Only upper-layout notes belong in this checkpoint, not notes from runtime lookups.
            var previousNotes = GenerationReport.drain();
            try {
                long start=RoomPlanningMetrics.clock();
                HouseLayout main;
                try{main = planUpper(ground, recipe.config(), recipe.style());}
                finally{RoomPlanningMetrics.upperTime(start);}
                var base=main.ground();
                long annexStart=RoomPlanningMetrics.clock();
                try{
                    var floor=AnnexPlanner.plan(base.floor(),base.shell(),base.doors(),main.upperFloors(),
                            base.floor().rootSeed(),recipe.style(),recipe.config(),main.upperDoors());
                    layout=floor==base.floor()?main:new HouseLayout(new GroundLayout(floor,base.shell(),base.doors()),
                            main.upperFloors(),main.upperShells(),main.flights(),main.upperDoors());
                }finally{RoomPlanningMetrics.annexTime(annexStart);}
                ground = null;
                return layout;
            } catch (PlanValidationException failure) {
                upperFailure = new LayoutFailure(failure);
                ground = null;
                throw failure;
            } finally {
                layoutNotes = GenerationReport.drain();
                GenerationReport.addAll(previousNotes);
                GenerationReport.addAll(layoutNotes);
            }
        }
    }

    /** The style pack that owns this plan's templates; the command style if registered. */
    private static StylePack resolveStylePack(GenerationContext context) {
        Optional<StylePack> registered = StylePackRegistry.find(context.styleId());
        if (registered.isPresent()) {
            return registered.get();
        }
        if (context.style() instanceof StylePack pack) {
            return pack;
        }
        return StylePackRegistry.defaultPack();
    }

    private static List<RoomProgram> attempts(
            RoomProgram policy, BuildingBlueprint blueprint, long rootSeed,
            LayoutConfig.Mode mode) {
        List<RoomProgram> attempts = new ArrayList<>();
        attempts.add(policy);
        if (!policy.optional().isEmpty()) {
            attempts.add(new RoomProgram(
                    policy.targetFloors(), policy.storeyHeight(),
                    policy.required(), List.of()));
        }
        if (policy.targetFloors() > 1 && blueprint.floorWeights().stream().anyMatch(f -> f.floors() == 1)) {
            RoomProgram oneFloor = RoomProgramPolicy.choose(rootSeed, blueprint, 1, mode);
            attempts.add(new RoomProgram(
                    1, oneFloor.storeyHeight(), oneFloor.required(), List.of()));
        }
        return attempts;
    }

    private static List<ComponentSetting> componentSettings(
            BuildingConfig config) {
        List<ComponentSetting> settings = new ArrayList<>();
        for (String componentId : config.componentIds()) {
            settings.add(new ComponentSetting(componentId));
        }
        return settings;
    }

    private static GroundLayout planGround(long seed, RoomProgram program, StairKind stairKind,
            LayoutRecipe recipe) {
        BuildingConfig config = recipe.config();
        Set<String> needsBed = config.rules().layout().composed() ? Set.of()
                : RoomInteriorSupport.requiredGroundBeds(config, recipe.style(), program);
        return GroundFloorPlanner.plan(
                seed, program, SITE, stairKind, null, config.rules().layout(), recipe.specialRooms(),
                config.rules().layout().composed() ? config.toBlueprint() : null,
                ground -> finishGround(ground, program, recipe, seed, needsBed));
    }

    private static GroundLayout finishGround(GroundFloorPlan ground, RoomProgram program,
            LayoutRecipe recipe, long seed, Set<String> needsBed) {
        BuildingConfig config = recipe.config();
        int builtFloors = ground.effectiveFloors();
        if ((config.hasFloorSpecificRooms() && builtFloors != program.targetFloors())
                || config.floors().stream().noneMatch(f -> f.floors() == builtFloors)) {
            throw new PlanValidationException("floor_program",
                    "floor-specific ground program requires " + program.targetFloors()
                            + " floors, got " + builtFloors);
        }
        if (builtFloors >= 2) {
            ground = expandTemplateOpenAir(ground, recipe.style(), config, seed);
        }
        BuildingShell groundShell = ShellBuilder.build(ground);
        DoorPlan groundDoors = DoorPlanner.plan(ground, groundShell, config.rules().layout().openHalls(),
                RoofCatalog.NONE.equals(config.roofKind()));
        GroundFloorPlanner.requireBedSpace(ground, groundDoors, needsBed);
        return new GroundLayout(ground, groundShell, groundDoors);
    }

    private static HouseLayout planUpper(GroundLayout base, BuildingConfig config, StylePack style) {
        GroundFloorPlan ground = base.floor();
        BuildingShell groundShell = base.shell();
        DoorPlan groundDoors = base.doors();
        int builtFloors = ground.effectiveFloors();
        if (builtFloors < 2 || ground.stair().isEmpty()) {
            return new HouseLayout(base, List.of(), List.of(), List.of(), List.of());
        }
        List<UpperFloorPlan> upperFloors = new ArrayList<>();
        List<BuildingShell> upperShells = new ArrayList<>();
        List<StairFlight> flightChain = new ArrayList<>();
        StairFlight flight = StairFlightPlanner.plan(ground);
        UpperFloorPlan upper = UpperFloorPlanner.plan(ground, groundShell, ground.stair().orElseThrow(), flight, config);
        upperFloors.add(upper);
        upperShells.add(ShellBuilder.buildUpper(upper));
        flightChain.add(flight);
        for (int level = 3; level <= builtFloors; level++) {
            StairFlight next = flightChain.getLast().nextStorey();
            UpperFloorPlan replica = UpperFloorPlan.replicate(upper, level, next);
            flightChain.add(next);
            upperFloors.add(replica);
            upperShells.add(ShellBuilder.buildUpper(replica));
        }
        if ("blacksmith".equals(config.id())) {
            ground = KitchenChimneyAligner.align(ground, groundShell, upper);
            if (ground != base.floor()) {
                groundShell = ShellBuilder.build(ground);
                groundDoors = DoorPlanner.plan(ground, groundShell, false, false);
            }
        }
        new MultiFloorPlan(ground, upper, flight);
        if (!ground.additionalStairs().isEmpty()) {
            var stairs = ground.stairs();
            var flights = ground.flights(flight);
            for (int i = 0; i < stairs.size(); i++) {
                StairRouteValidator.validate(groundShell, stairs.get(i), flights.get(i), upper);
            }
        }
        return new HouseLayout(new GroundLayout(ground, groundShell, groundDoors),
                List.copyOf(upperFloors), List.copyOf(upperShells), List.copyOf(flightChain),
                HouseBlockPlanner.upperDoors(ground.rootSeed(), upperFloors, upperShells, flightChain, config, style));
    }

    private static HouseAssembly assembleWithKind(GenerationContext context, LayoutRecipe recipe,
            LayoutAttempt attempt, LightEmissionResolver lightEmission, GenerationRuntime runtime) {
        long seed = context.resolvedSeed();
        var config = recipe.config();
        attempt.prepareGround(seed, recipe);
        // A material/runtime failure must still precede an upper-layout failure.
        MaterialPalette palette = MaterialResolver.resolveStyle(
                context.style(), runtime.blocks(), seed, config.materialRoles());
        var layout = attempt.completeLayout(recipe);
        return renderLayout(context,recipe,layout,palette,lightEmission,runtime);
    }

    private static HouseAssembly renderLayout(GenerationContext context,LayoutRecipe recipe,HouseLayout layout,
            MaterialPalette palette,LightEmissionResolver lightEmission,GenerationRuntime runtime){
        long seed=context.resolvedSeed();
        var config=recipe.config();
        GroundFloorPlan ground = layout.ground().floor();
        BuildingShell groundShell = layout.ground().shell();
        DoorPlan groundDoors = layout.ground().doors();
        int builtFloors = ground.effectiveFloors();
        var upperFloors = layout.upperFloors();
        var upperShells = layout.upperShells();
        var flightChain = layout.flights();
        UpperFloorPlan upper = upperFloors.isEmpty() ? null : upperFloors.getFirst();
        BuildingShell upperShell = upperShells.isEmpty() ? null : upperShells.getFirst();
        StairFlight flight = flightChain.isEmpty() ? null : flightChain.getFirst();
        var components = recipe.components();
        ShackComponent.clearRemembered();
        HouseBlockPlanner.PlannedBlocks blocks;
        if (upper != null) {
            blocks = HouseBlockPlanner.multiFloors(
                    ground, groundShell, groundDoors, upper, upperShell, flight, palette,
                    context.orientation(), components, config, context.style(), upperFloors, upperShells, flightChain,
                    layout.upperDoors(), lightEmission, runtime);
        } else {
            blocks = HouseBlockPlanner.planSingleFloor(
                    ground, groundShell, groundDoors, palette, context.orientation(),
                    components, config, context.style(), lightEmission, runtime);
        }

        for(var annex:ground.floor().annexPlans()){
            var finished=AnnexPlanner.finish(annex,blocks,RoomStructureRenderer.profile(config,recipe.style(),annex.room()).id());
            ground=ground.withAnnexFloor(ground.floor().finishAnnex(annex,finished.annex()));
            blocks=finished.blocks();
        }
        List<String> notes = new ArrayList<>(GenerationReport.drain());
        if (recipe.requestedFloors() > builtFloors) {
            notes.add("目标 " + recipe.requestedFloors() + " 层未能生成，已生成 " + builtFloors + " 层");
        }
        for (String note : notes) {
            LOGGER.warn("buildgen {} seed={}: {}", context.blueprintId(), seed, note);
        }

        List<EntityIntent> entities = VillageMobComponent.plan(
                ground, upperFloors, config, recipe.style(), blocks.intents(), seed);

        HousePlan plan = new HousePlan(
                context.categoryId(),
                context.styleId(),
                seed,
                GENERATOR_VERSION,
                Direction.NORTH,
                builtFloors,
                notes,
                blocks.intents(),
                entities);
        return new HouseAssembly(
                plan,
                ground,
                groundShell,
                groundDoors,
                blocks.groundDoors(),
                Optional.ofNullable(upperFloors.isEmpty() ? null : upperFloors.getLast()),
                Optional.ofNullable(upperShells.isEmpty() ? null : upperShells.getLast()),
                Optional.ofNullable(flightChain.isEmpty() ? null : flightChain.getLast()),
                upperFloors,
                upperShells,
                flightChain);
    }

    /**
     * Reads a room template's second-storey AIR cells into the ground room before
     * the upper planner runs. AIR at the wall band or touching the room boundary
     * is not an interior gallery opening and is reported instead of guessed.
     */
    private static GroundFloorPlan expandTemplateOpenAir(
            GroundFloorPlan ground, StylePack style, BuildingConfig config,
            long seed) {
        RoomPlan living = ground.floor().roomById("living").orElse(null);
        if (living == null) {
            return ground;
        }
        var profile = RoomStructureRenderer.profile(config, style, living);
        CellSet authored = RoomStructureRenderer.upperFloorOpenAir(
                profile, living, ground.program().storeyHeight(), seed);
        if (authored.isEmpty()) {
            return ground;
        }
        CellSet openAir = authored.intersection(living.cells());
        CellSet wallBandAir = authored.difference(living.cells());
        if (!wallBandAir.isEmpty()) {
            CellSet.Cell cell = wallBandAir.iterator().next();
            throw new PlanValidationException("room_structure",
                    "template '" + profile.id() + "' leaves AIR on the upper wall band at ("
                            + cell.x() + ", " + cell.z() + ")");
        }
        if (openAir.isEmpty() || openAir.equals(living.cells())
                || !openAir.dilate4().difference(openAir).difference(living.cells()).isEmpty()) {
            throw new PlanValidationException("room_structure",
                    "template '" + profile.id()
                            + "' must leave a closed interior opening for the upper gallery");
        }
        return ground.withOpenAirCells(living.id(), openAir);
    }
}
