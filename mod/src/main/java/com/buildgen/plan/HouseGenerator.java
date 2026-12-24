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
 * F1 pipeline for the residential category: program policy, ground floor,
 * optional second storey with a real stair flight and upper rooms, shells,
 * doors, block intents.
 *
 * <p>The three-storey target is not implemented yet. When the policy asks for
 * three storeys the ground planner already caps the result at two; the plan
 * records that downgrade in {@code notes} so the command can say it instead of
 * silently building less.</p>
 *
 * <p>A plan that the door graph rejects is retried with fewer optional rooms,
 * then as a single-storey program. Retries are deterministic because they use
 * the same seed and a fixed program order, and they never write a partial
 * house: intents only exist after every stage succeeded.</p>
 *
 * <p>The local site is fixed so an explicit seed reproduces the same local
 * layout: it only bounds room growth and is never written to the world.</p>
 */
public final class HouseGenerator {
    private static final Logger LOGGER = LoggerFactory.getLogger(HouseGenerator.class);
    /** Bumped whenever local geometry or block output changes for the same seed. */
    public static final int GENERATOR_VERSION = 165;
    /** Fixed planning site; the outer terrain is never modified. */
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
            Optional<UpperFloorPlan> upper,
            Optional<BuildingShell> upperShell,
            Optional<StairFlight> flight) {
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
        RoomProgram policy = RoomProgramPolicy.choose(seed, blueprint);
        List<RoomProgram> attempts = attempts(policy, blueprint, seed);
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
            RoomProgram policy, BuildingBlueprint blueprint, long rootSeed) {
        List<RoomProgram> attempts = new ArrayList<>();
        attempts.add(policy);
        if (!policy.optional().isEmpty()) {
            attempts.add(new RoomProgram(
                    policy.targetFloors(), policy.storeyHeight(),
                    policy.required(), List.of()));
        }
        if (policy.targetFloors() > 1 && blueprint.floorWeights().stream().anyMatch(f -> f.floors() == 1)) {
            RoomProgram oneFloor = RoomProgramPolicy.choose(rootSeed, blueprint, 1);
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
                seed, program, SITE, stairKind, null, config.rules().layout(), specialRooms);
        int builtFloors = ground.effectiveFloors();
        if ((config.hasFloorSpecificRooms() && builtFloors != program.targetFloors())
                || config.floors().stream().noneMatch(f -> f.floors() == builtFloors)) {
            throw new PlanValidationException("floor_program",
                    "floor-specific ground program requires " + program.targetFloors()
                            + " floors, got " + builtFloors);
        }
        BuildingShell groundShell = ShellBuilder.build(ground);
        DoorPlan groundDoors = DoorPlanner.plan(ground);
        MaterialPalette palette = MaterialResolver.resolveStyle(
                context.style(), runtime.blocks(), seed, config.materialRoles());
        StylePack stylePack = resolveStylePack(context);

        List<BlockIntent> intents;
        UpperFloorPlan upper = null;
        BuildingShell upperShell = null;
        StairFlight flight = null;
        if (builtFloors >= 2 && ground.stair().isPresent()) {
            flight = StairFlightPlanner.plan(ground);
            upper = UpperFloorPlanner.plan(ground, groundShell, ground.stair().orElseThrow(), flight, config);
            if ("blacksmith".equals(config.id())) {
                ground = KitchenChimneyAligner.align(ground, groundShell, upper);
                groundShell = ShellBuilder.build(ground);
                groundDoors = DoorPlanner.plan(ground);
            }
            upperShell = ShellBuilder.buildUpper(upper);
            // Validates the cross-floor assembly before any block is planned.
            new MultiFloorPlan(ground, upper, flight);
        }
        ground = AnnexPlanner.plan(
                ground, groundShell, groundDoors,
                Optional.ofNullable(upper), Optional.ofNullable(upperShell),
                Optional.ofNullable(flight), palette, context.orientation(), seed,
                stylePack, config, components, lightEmission, runtime);
        if (upper != null) {
            intents = HouseBlockPlanner.twoFloors(
                    ground, groundShell, groundDoors, upper, upperShell, flight, palette,
                    context.orientation(), components, config, context.style(),
                    lightEmission, runtime);
        } else {
            intents = HouseBlockPlanner.singleFloor(
                    ground, groundShell, groundDoors, palette, context.orientation(),
                    components, config, context.style(), lightEmission, runtime);
        }

        List<String> notes = new ArrayList<>(GenerationReport.drain());
        if (requestedFloors >= 3) {
            notes.add(builtFloors >= 2
                    ? "三层尚未实现，已生成两层"
                    : "三层尚未实现，已生成一层");
        } else if (requestedFloors == 2 && builtFloors < 2) {
            notes.add("二层未能生成，已生成一层");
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
                intents);
        return new HouseAssembly(
                plan,
                ground,
                groundShell,
                groundDoors,
                Optional.ofNullable(upper),
                Optional.ofNullable(upperShell),
                Optional.ofNullable(flight));
    }
}
