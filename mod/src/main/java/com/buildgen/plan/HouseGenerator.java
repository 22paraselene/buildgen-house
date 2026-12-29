package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.StylePack;
import com.buildgen.style.StylePackRegistry;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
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
    public static final int GENERATOR_VERSION = 209;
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
        Objects.requireNonNull(context, "context");
        var blueprint = BuildingBlueprintRegistry.byId(context.blueprintId());
        return assemble(context, lightEmission, runtime,
                BuildingBlueprintRegistry.configFor(blueprint.id()), blueprint);
    }

    /** Explicit building config entry used by components that are disabled in the bundled house. */
    static HouseAssembly assemble(
            GenerationContext context, LightEmissionResolver lightEmission,
            GenerationRuntime runtime, com.buildgen.config.BuildingConfig config) {
        return assemble(context, lightEmission, runtime, config, config.toBlueprint());
    }

    private static HouseAssembly assemble(GenerationContext context, LightEmissionResolver lightEmission,
            GenerationRuntime runtime, com.buildgen.config.BuildingConfig config, BuildingBlueprint blueprint) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(lightEmission, "lightEmission");
        Objects.requireNonNull(runtime, "runtime");
        Objects.requireNonNull(config, "config");
        long seed = context.resolvedSeed();
        StylePack stylePack = resolveStylePack(context);
        List<SpecialRoomPlan> specialRooms = SpecialRoomHandler.select(
                seed, stylePack, config.specialRooms());
        List<ComponentSetting> components = componentSettings(config);
        var mode = config.rules().layout().mode();
        RoomProgram policy = RoomProgramPolicy.choose(seed, blueprint, config.rules().layout());
        List<RoomProgram> attempts = attempts(policy, blueprint, seed, mode);
        PlanValidationException lastFailure = null;
        for (RoomProgram attempt : attempts) {
            try {
                return assemble(context, attempt, policy.targetFloors(), components, config,
                        specialRooms, lightEmission, runtime);
            } catch (PlanValidationException failure) {
                lastFailure = failure;
            }
        }
        throw lastFailure;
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
            com.buildgen.config.LayoutConfig.Mode mode) {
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
            com.buildgen.config.BuildingConfig config) {
        List<ComponentSetting> settings = new ArrayList<>();
        for (String componentId : config.componentIds()) {
            settings.add(new ComponentSetting(componentId));
        }
        return settings;
    }

    private static HouseAssembly assemble(
            GenerationContext context, RoomProgram program, int requestedFloors,
            List<ComponentSetting> components,
            com.buildgen.config.BuildingConfig config,
            List<SpecialRoomPlan> specialRooms,
            LightEmissionResolver lightEmission,
            GenerationRuntime runtime) {
        long seed = context.resolvedSeed();
        if (program.targetFloors() <= 1) {
            return assembleWithKind(context, program, requestedFloors, null, components, config,
                    specialRooms, lightEmission, runtime);
        }
        // The seed-preferred kind may not fit the grown rooms or the upper plan.
        // Retrying the other kind keeps the storey count without touching the
        // ground layout algorithm.
        StairKind preferred = GroundFloorPlanner.chooseStairKind(seed);
        StairKind other = preferred == StairKind.STRAIGHT ? StairKind.SPIRAL : StairKind.STRAIGHT;
        PlanValidationException lastFailure = null;
        for (StairKind kind : List.of(preferred, other)) {
            try {
                return assembleWithKind(context, program, requestedFloors, kind, components,
                        config, specialRooms, lightEmission, runtime);
            } catch (PlanValidationException failure) {
                lastFailure = failure;
            }
        }
        throw lastFailure;
    }

    private static HouseAssembly assembleWithKind(
            GenerationContext context, RoomProgram program, int requestedFloors,
            StairKind stairKind, List<ComponentSetting> components,
            com.buildgen.config.BuildingConfig config,
            List<SpecialRoomPlan> specialRooms,
            LightEmissionResolver lightEmission,
            GenerationRuntime runtime) {
        long seed = context.resolvedSeed();
        GenerationReport.clear();
        GroundFloorPlan ground = GroundFloorPlanner.plan(
                seed, program, SITE, stairKind, null, config.rules().layout(), specialRooms,
                config.rules().layout().composed() ? config.toBlueprint() : null);
        int builtFloors = ground.effectiveFloors();
        if ((config.hasFloorSpecificRooms() && builtFloors != program.targetFloors())
                || config.floors().stream().noneMatch(f -> f.floors() == builtFloors)) {
            throw new PlanValidationException("floor_program",
                    "floor-specific ground program requires " + program.targetFloors()
                            + " floors, got " + builtFloors);
        }
        StylePack stylePack = resolveStylePack(context);
        if (builtFloors >= 2) {
            ground = expandTemplateOpenAir(ground, stylePack, config, seed);
        }
        BuildingShell groundShell = ShellBuilder.build(ground);
        DoorPlan groundDoors = DoorPlanner.plan(ground, config.rules().layout().openHalls(),
                RoofCatalog.NONE.equals(config.roofKind()));
        MaterialPalette palette = MaterialResolver.resolveStyle(
                context.style(), runtime.blocks(), seed, config.materialRoles());

        HouseBlockPlanner.PlannedBlocks blocks;
        UpperFloorPlan upper = null;
        BuildingShell upperShell = null;
        StairFlight flight = null;
        List<UpperFloorPlan> upperFloors = new ArrayList<>();
        List<BuildingShell> upperShells = new ArrayList<>();
        List<StairFlight> flightChain = new ArrayList<>();
        if (builtFloors >= 2 && ground.stair().isPresent()) {
            flight = StairFlightPlanner.plan(ground);
            upper = UpperFloorPlanner.plan(ground, groundShell, ground.stair().orElseThrow(), flight, config);
            upperFloors.add(upper);
            upperShell = ShellBuilder.buildUpper(upper);
            upperShells.add(upperShell);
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
                groundShell = ShellBuilder.build(ground);
                groundDoors = DoorPlanner.plan(ground);
            }
            // Validates the cross-floor assembly before any block is planned.
            new MultiFloorPlan(ground, upper, flight);
            if (!ground.additionalStairs().isEmpty()) {
                var stairs = ground.stairs();
                var flights = ground.flights(flight);
                for (int i = 0; i < stairs.size(); i++) {
                    StairRouteValidator.validate(groundShell, stairs.get(i), flights.get(i), upper);
                }
            }
        }
        ground = AnnexPlanner.plan(
                ground, groundShell, groundDoors,
                Optional.ofNullable(upper), Optional.ofNullable(upperShell),
                Optional.ofNullable(flight), palette, context.orientation(), seed,
                stylePack, config, components, lightEmission, runtime);
        if (upper != null) {
            blocks = HouseBlockPlanner.multiFloors(
                    ground, groundShell, groundDoors, upper, upperShell, flight, palette,
                    context.orientation(), components, config, context.style(), upperFloors, upperShells, flightChain,
                    lightEmission, runtime);
        } else {
            blocks = HouseBlockPlanner.planSingleFloor(
                    ground, groundShell, groundDoors, palette, context.orientation(),
                    components, config, context.style(), lightEmission, runtime);
        }

        List<String> notes = new ArrayList<>(GenerationReport.drain());
        if (requestedFloors > builtFloors) {
            notes.add("目标 " + requestedFloors + " 层未能生成，已生成 " + builtFloors + " 层");
        }
        for (String note : notes) {
            LOGGER.warn("buildgen {} seed={}: {}", context.blueprintId(), seed, note);
        }

        HousePlan plan = new HousePlan(
                context.categoryId(),
                context.styleId(),
                seed,
                GENERATOR_VERSION,
                Direction.NORTH,
                builtFloors,
                notes,
                blocks.intents());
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
            GroundFloorPlan ground, StylePack style, com.buildgen.config.BuildingConfig config,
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
