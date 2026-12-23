package com.buildgen.plan;

import com.buildgen.csg.CsgShellPlan;
import com.buildgen.csg.CsgBuilding;
import com.buildgen.config.BuildingConfig;
import com.buildgen.config.StateMappings;
import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.seed.SeedResolver;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.PlainsStyleProfile;
import com.buildgen.style.StylePack;
import com.buildgen.style.StylePackRegistry;
import com.buildgen.style.StyleProfile;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.Direction;

/**
 * Turns validated plan geometry into local {@link BlockIntent}s: foundation,
 * floor slabs, walls, corner posts, doors, stair treads and the pitched top
 * roof. Windows and other attachable parts are components.
 *
 * <p>Two invariants drive the priorities: every wall cell of every row is laid
 * first, then doors overwrite exactly the cells they occupy at a higher
 * priority, so no doorway can leave a hollow frame. Roof layers sit above the
 * walls and never overwrite a wall row; components attach above all of it.</p>
 *
 * <p>Level heights follow the room program's storey height (five rows), and the
 * stair rise must equal it. Horizontal block states (stairs, doors) are
 * authored in house-local directions and converted to world directions through
 * {@link Orientation}, so four player facings produce four correct rotations.</p>
 */
public final class HouseBlockPlanner {
    static final int FOUNDATION_PRIORITY = 0;
    static final int FLOOR_PRIORITY = 10;
    static final int WALL_PRIORITY = 20;
    static final int CORNER_POST_PRIORITY = 21;
    static final int OPENING_PRIORITY = 40;
    static final int ROOF_PRIORITY = 50;
    /** Base component priority; profile replacement raises it above the incumbent. */
    static final int COMPONENT_PRIORITY = 60;

    private static StylePack stylePack(StyleProfile profile) {
        return profile instanceof StylePack pack ? pack : StylePackRegistry.defaultPack();
    }

    private static com.buildgen.config.RoomStructureProfile structure(
            com.buildgen.config.BuildingConfig config, StyleProfile style, RoomPlan room) {
        return config.roomStructureFor(room.configRoomId()).resolve(stylePack(style));
    }

    /**
     * Door profiles come from the style pack and the two group weight lists from
     * the building; the catalog validates both against each other before any
     * door is planned, so a mismatched profile purpose fails at generation time.
     */
    private static DoorVariantPlanner.Catalog doorCatalog(
            BuildingConfig config, StyleProfile style) {
        BuildingConfig.DoorRules rules = config.doors();
        return new DoorVariantPlanner.Catalog(
                stylePack(style).doors(),
                new DoorVariantPlanner.WeightTable(
                        doorWeights(rules.entry()), doorWeights(rules.room())));
    }

    private static List<DoorVariantPlanner.Weight> doorWeights(
            List<BuildingConfig.DoorEntry> entries) {
        List<DoorVariantPlanner.Weight> weights = new ArrayList<>(entries.size());
        for (BuildingConfig.DoorEntry entry : entries) {
            weights.add(new DoorVariantPlanner.Weight(entry.profileId(), entry.weight()));
        }
        return List.copyOf(weights);
    }

    /**
     * B1 plan z=-3 is the outermost stoop row. Mapping it to forward=1 keeps the
     * whole house in front of the player, so no floor block lands at the
     * player's feet.
     */
    static final int FORWARD_OFFSET = 4;
    /** Deck depth in front of a terrace door; a shallower strip is a sill, not an exit. */
    static final String UPPER_CORRIDOR_ID = "upper_corridor";
    /** Windows are core house geometry, so the component-less overloads still build them. */
    private static final List<ComponentSetting> DEFAULT_COMPONENTS =
            List.of(new ComponentSetting(StairRoomComponent.ID),
                    new ComponentSetting(DoorComponent.ID),
                    new ComponentSetting(WindowComponent.ID),
                    new ComponentSetting(SupportPostComponent.ID));

    private HouseBlockPlanner() {
    }

    static List<BlockIntent> singleFloor(
            GroundFloorPlan ground,
            BuildingShell shell,
            DoorPlan doors,
            MaterialPalette palette,
            Orientation orientation) {
        return singleFloor(ground, shell, doors, palette, orientation, DEFAULT_COMPONENTS);
    }

    static List<BlockIntent> singleFloor(
            GroundFloorPlan ground,
            BuildingShell shell,
            DoorPlan doors,
            MaterialPalette palette,
            Orientation orientation,
            List<ComponentSetting> components) {
        return singleFloor(ground, shell, doors, palette, orientation, components,
                com.buildgen.config.ConfigLoader.loadBundledBuilding("house"),
                new PlainsStyleProfile());
    }

    static List<BlockIntent> singleFloor(
            GroundFloorPlan ground,
            BuildingShell shell,
            DoorPlan doors,
            MaterialPalette palette,
            Orientation orientation,
            List<ComponentSetting> components,
            com.buildgen.config.BuildingConfig config) {
        return singleFloor(ground, shell, doors, palette, orientation, components,
                config, new PlainsStyleProfile());
    }

    static List<BlockIntent> singleFloor(
            GroundFloorPlan ground,
            BuildingShell shell,
            DoorPlan doors,
            MaterialPalette palette,
            Orientation orientation,
            List<ComponentSetting> components,
            com.buildgen.config.BuildingConfig config,
            StyleProfile styleProfile) {
        return singleFloor(ground, shell, doors, palette, orientation, components,
                config, styleProfile, LightEmissionResolver.NONE);
    }

    static List<BlockIntent> singleFloor(
            GroundFloorPlan ground,
            BuildingShell shell,
            DoorPlan doors,
            MaterialPalette palette,
            Orientation orientation,
            List<ComponentSetting> components,
            com.buildgen.config.BuildingConfig config,
            StyleProfile styleProfile,
            LightEmissionResolver lightEmission) {
        return singleFloor(ground, shell, doors, palette, orientation, components,
                config, styleProfile, lightEmission, GenerationRuntime.defaults());
    }

    static List<BlockIntent> singleFloor(
            GroundFloorPlan ground,
            BuildingShell shell,
            DoorPlan doors,
            MaterialPalette palette,
            Orientation orientation,
            List<ComponentSetting> components,
            com.buildgen.config.BuildingConfig config,
            StyleProfile styleProfile,
            LightEmissionResolver lightEmission,
            GenerationRuntime runtime) {
        Objects.requireNonNull(components, "components");
        Objects.requireNonNull(ground, "ground");
        Objects.requireNonNull(shell, "shell");
        Objects.requireNonNull(doors, "doors");
        Objects.requireNonNull(palette, "palette");
        Objects.requireNonNull(orientation, "orientation");
        int floorY = ground.floor().floorY();
        int storey = ground.program().storeyHeight();
        StoreyLevels levels = StoreyLevels.singleStorey(floorY, storey);
        int roofY = levels.roofBaseY();
        CellSet posts = usableCornerPosts(ground.floor(),
                doors.doorWallCells().union(doors.doorHeadCells()), config, styleProfile);
        DoorVariantPlanner.Catalog doorCatalog = doorCatalog(config, styleProfile);
        DoorVariantPlanner.Plan doorVariants = DoorVariantPlanner.planGround(
                ground.floor(), shell, doors, ground.rootSeed(), posts, doorCatalog);
        List<DoorSite> doorSites = groundDoorSites(ground, doors, doorVariants);
        List<BlockIntent> out = new ArrayList<>();
        addFoundation(out, shell.structuralCells().union(posts), floorY, palette);
        List<BlockIntent> groundStructure = new ArrayList<>(RoomStructureRenderer.renderFloor(
                config, stylePack(styleProfile), palette, orientation,
                ground.floor(), 1, floorY, roofY, floorY,
                config.rules().slabMode(), false));
        CellSet doorColumns = doors.doorWallCells().union(doors.doorHeadCells());
        groundStructure = replaceDoorCornerPosts(groundStructure, doorColumns, palette);
        out.addAll(groundStructure);
        addPostColumns(out, posts, floorY, roofY, palette.cornerPost(), "corner.post", floorY);
        CellSet solid = CsgBuilding.of(ground.floor()).solidXZ();
        RoofPlan topRoof = RoofCatalog.generate(config.roof(), new RoofCatalog.RoofRequest(
                ground.floor().rooms(), solid, CellSet.of(), roofY - 1,
                ground.rootSeed(), null, shell.wallCells(),
                config.roof().gableWindows()));
        addRoofPlan(out, topRoof, palette, orientation, "roof", floorY, runtime.stateMappings());
        RoofSurfaceIndex roofSurfaces = RoofSurfaceIndex.of(topRoof);
        ColorPlan colorPlan = new ColorPlan(runtime.colors(), stylePack(styleProfile).colors(),
                stylePack(styleProfile).maxColors(), ground.rootSeed(),
                stylePack(styleProfile).woods());
        ComponentContext context = new ComponentContext(
                ground, shell, doors, Optional.empty(), Optional.empty(), Optional.empty(),
                palette, orientation, ground.rootSeed(), floorY, storey, -1, roofY,
                Optional.empty(), topRoof, roofSurfaces, config, stylePack(styleProfile),
                List.of(), CellSet.of(), lightEmission, runtime, colorPlan);
        // Structural components come first; openings then keep clear of them.
        HouseComponents.applyAll(context, components, out, HouseComponent.Phase.BEFORE_OPENINGS);
        ComponentContext afterContext = new ComponentContext(
                ground, shell, doors, Optional.empty(), Optional.empty(), Optional.empty(),
                palette, orientation, ground.rootSeed(), floorY, storey, -1, roofY,
                Optional.empty(), topRoof, roofSurfaces, config, stylePack(styleProfile),
                doorSites, CellSet.of(), lightEmission, runtime, colorPlan);
        HouseComponents.applyAll(afterContext, components, out,
                HouseComponent.Phase.AFTER_OPENINGS);
        return List.copyOf(out);
    }

    static List<BlockIntent> twoFloors(
            GroundFloorPlan ground,
            BuildingShell groundShell,
            DoorPlan groundDoors,
            UpperFloorPlan upper,
            BuildingShell upperShell,
            StairFlight flight,
            MaterialPalette palette,
            Orientation orientation) {
        return twoFloors(ground, groundShell, groundDoors, upper, upperShell, flight,
                palette, orientation, DEFAULT_COMPONENTS);
    }

    static List<BlockIntent> twoFloors(
            GroundFloorPlan ground,
            BuildingShell groundShell,
            DoorPlan groundDoors,
            UpperFloorPlan upper,
            BuildingShell upperShell,
            StairFlight flight,
            MaterialPalette palette,
            Orientation orientation,
            List<ComponentSetting> components) {
        return twoFloors(ground, groundShell, groundDoors, upper, upperShell, flight,
                palette, orientation, components,
                com.buildgen.config.ConfigLoader.loadBundledBuilding("house"),
                new PlainsStyleProfile());
    }

    static List<BlockIntent> twoFloors(
            GroundFloorPlan ground,
            BuildingShell groundShell,
            DoorPlan groundDoors,
            UpperFloorPlan upper,
            BuildingShell upperShell,
            StairFlight flight,
            MaterialPalette palette,
            Orientation orientation,
            List<ComponentSetting> components,
            com.buildgen.config.BuildingConfig config,
            StyleProfile styleProfile) {
        return twoFloors(ground, groundShell, groundDoors, upper, upperShell, flight,
                palette, orientation, components, config, styleProfile,
                LightEmissionResolver.NONE);
    }

    static List<BlockIntent> twoFloors(
            GroundFloorPlan ground,
            BuildingShell groundShell,
            DoorPlan groundDoors,
            UpperFloorPlan upper,
            BuildingShell upperShell,
            StairFlight flight,
            MaterialPalette palette,
            Orientation orientation,
            List<ComponentSetting> components,
            com.buildgen.config.BuildingConfig config,
            StyleProfile styleProfile,
            LightEmissionResolver lightEmission) {
        return twoFloors(ground, groundShell, groundDoors, upper, upperShell, flight,
                palette, orientation, components, config, styleProfile, lightEmission,
                GenerationRuntime.defaults());
    }

    static List<BlockIntent> twoFloors(
            GroundFloorPlan ground,
            BuildingShell groundShell,
            DoorPlan groundDoors,
            UpperFloorPlan upper,
            BuildingShell upperShell,
            StairFlight flight,
            MaterialPalette palette,
            Orientation orientation,
            List<ComponentSetting> components,
            com.buildgen.config.BuildingConfig config,
            StyleProfile styleProfile,
            LightEmissionResolver lightEmission,
            GenerationRuntime runtime) {
        Objects.requireNonNull(components, "components");
        Objects.requireNonNull(ground, "ground");
        Objects.requireNonNull(groundShell, "groundShell");
        Objects.requireNonNull(groundDoors, "groundDoors");
        Objects.requireNonNull(upper, "upper");
        Objects.requireNonNull(upperShell, "upperShell");
        Objects.requireNonNull(flight, "flight");
        Objects.requireNonNull(palette, "palette");
        Objects.requireNonNull(orientation, "orientation");
        int floorY = ground.floor().floorY();
        int storey = ground.program().storeyHeight();
        int upperY = flight.upperY();
        if (upper.floorY() != upperY) {
            throw new PlanValidationException("block_plan",
                    "上层楼板高度 " + upper.floorY() + " 与楼梯上层高度 " + upperY + " 不一致");
        }
        if (flight.floorRise() != storey) {
            throw new PlanValidationException("block_plan",
                    "楼梯层高 " + flight.floorRise() + " 与楼层高度 " + storey + " 不一致");
        }
        StoreyLevels levels = StoreyLevels.twoStorey(floorY, upperY, storey);
        int roofY = levels.roofBaseY();

        List<BlockIntent> out = new ArrayList<>();

        CellSet baseDoorCells = groundDoors.doorWallCells().union(groundDoors.doorHeadCells());
        DoorVariantPlanner.Catalog doorCatalog = doorCatalog(config, styleProfile);
        DoorVariantPlanner.Plan groundDoorVariants = DoorVariantPlanner.planGround(
                ground.floor(), groundShell, groundDoors, ground.rootSeed(),
                plannedCornerPosts(ground.floor()).difference(baseDoorCells), doorCatalog);
        LowerPlatformPlanner.PlatformPlan platform = LowerPlatformPlanner.plan(
                ground, upper, upperShell, upperY, roofY, ground.rootSeed());
        Set<Long> terraceDoorColumns = new HashSet<>();
        for (RoofPlan.Column column : platform.doors().keySet()) {
            terraceDoorColumns.add(key(column.x(), column.z()));
        }

        // Posts are not derived from either outline: each committed room wrote the
        // four corners of its own rectangle, and the 2F posts come from the 2F rooms
        // alone. Whether a 2F post has a ground column under it is a support
        // question handled separately, so nothing here moves a post to gain support.
        CellSet groundDoorCells = baseDoorCells
                .union(groundDoorVariants.extraLeafCells());
        // Public-space clear cells are open floor: no room's corner frame may
        // remain inside them, including a stair annex that opens into living.
        CellSet groundPosts = plannedCornerPosts(ground.floor(), config, styleProfile)
                .difference(publicSpaceClearCells(ground.floor()))
                .difference(groundDoorCells);
        // A 2F post may not stand on the stair opening, the newel or a landing
        // cell: those cells are open to the storey below.
        CellSet stairOpen = flight.openingCells()
                .union(flight.centerColumn())
                .union(flight.entryLanding())
                .union(flight.exitLanding());
        CellSet upperPosts = usableCornerPosts(upper.rooms(), stairOpen, config, styleProfile);
        // The stair room is a ground room with no upper room above it, so its own
        // outer corners would stop at the ground roof. Its outer corners stand
        // one cell diagonally outside the upper structural ring, so they are not
        // part of the upper structure; carry them to the 2F roof anyway unless a
        // 2F floor or the stair void already owns the cell.
        upperPosts = upperPosts.union(CsgShellPlan.stairCornerPosts(ground, upper, flight));

        // The deck follows the exposed ground projection and every eave cell,
        // including the cells over ground posts: a post that stops one row short
        // of the deck reads as a floating column top, and the deck cell above it
        // is exactly the cap that makes the column end under a cover. Only the
        // upper shell is cut out, so the deck never overwrites upper floor.
        CellSet upperSolid = CsgBuilding.ofUpper(upper).solidXZ();
        // D1 supported overhang: the upper shell may sit one cell outside the
        // ground ring. Each such cell gets an outdoor column and a beam under the
        // upper slab, so the overhang rests on a continuous load path to the
        // foundation instead of floating. Columns stand outside every room's
        // clear cells; corner posts are planned from room corners and never
        // double as support.
        CellSet groundSolid = CsgBuilding.of(ground.floor()).solidXZ();
        CellSet overhang = upperSolid.difference(groundSolid);
        if (!overhang.intersection(groundShell.floorCells()).isEmpty()) {
            throw new PlanValidationException("block_plan",
                    "overhang support enters a ground room clear cell at "
                            + describeFirst(overhang.intersection(groundShell.floorCells())));
        }
        addFoundation(out, groundShell.structuralCells().union(groundPosts),
                floorY, palette);
        List<BlockIntent> groundStructure = new ArrayList<>(RoomStructureRenderer.renderFloor(
                config, stylePack(styleProfile), palette, orientation,
                ground.floor(), 1, floorY, upperY, floorY,
                config.rules().slabMode(),
                config.rules().slabMode() == BuildingConfig.SlabMode.DOUBLE
                        ? false : true));
        groundStructure = replaceDoorCornerPosts(groundStructure, groundDoorCells, palette);
        out.addAll(groundStructure);
        addPostColumns(out, groundPosts, floorY, upperY + 1,
                palette.cornerPost(), "corner.post", floorY);
        // The stair room is one open shaft in plan terms, but only the tread
        // footprint actually has to stay open. Everything else in the shaft is
        // floored so the upper storey has a slab around the stair mouth; treads,
        // the opening and the centre column are subtracted so no slab covers them.
        CellSet stairInfill = upperShell.shaftCells()
                .difference(flight.openingCells())
                .difference(flight.centerColumn());
        addLayer(out, stairInfill, upperY, palette.floor(), "floor.upper.infill",
                FLOOR_PRIORITY, floorY);

        // Lower roof: only the weather-required 1F cells and the one-cell ring
        // on their real open-air or deck edges. The upper floor, stair shaft,
        // and deck are cut out; no building-wide rectangle is added, so no
        // floating frame can survive where the ground outline has no weather.
        RoofPlan lowerPlan = platform.lowerRoof();
        RectInt stairEnvelope = ground.stairRoom()
                .flatMap(RoomPlan::bounds).orElse(null);
        RoofPlan upperPlan = RoofCatalog.generate(config.roof(), new RoofCatalog.RoofRequest(
                upper.rooms().rooms(), upperSolid,
                upper.stairShaftOpeningCells().union(upper.centerColumn()),
                roofY - 1, ground.rootSeed(), stairEnvelope,
                upperShell.wallCells(), config.roof().gableWindows()));
        int lowerBase = ROOF_PRIORITY + (roofPeak(lowerPlan) < roofPeak(upperPlan) ? 3 : 0);
        int upperBase = ROOF_PRIORITY + (roofPeak(upperPlan) < roofPeak(lowerPlan) ? 3 : 0);
        // Lowest roof row per column in local Y across both surface layers,
        // including the eave row that lands exactly on the ceiling row. Columns
        // are keyed in the intent frame (forward carries FORWARD_OFFSET).
        Map<Long, Integer> lowerRoofFoot = new HashMap<>();
        for (Map<RoofPlan.Column, RoofPlan.RoofCell> layer
                : List.of(lowerPlan.cells(), lowerPlan.underRoofs())) {
            for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : layer.entrySet()) {
                lowerRoofFoot.merge(key(entry.getKey().x(),
                        entry.getKey().z() + FORWARD_OFFSET),
                        entry.getValue().y() - floorY, Math::min);
            }
        }
        // A ceiling cell strictly above the roof surface is not a ceiling: the
        // roof is the visible skin there, so the cell would read as a log
        // floating over the eave. A ceiling below the surface is the room's own
        // ceiling and stays. Walls and corner posts follow the same rule: a
        // column that pokes out over the shipped roof is a stray block on it.
        out.removeIf(intent -> {
            Integer foot = lowerRoofFoot.get(key(intent.pos().right(), intent.pos().forward()));
            if (foot == null || !isAboveRoofSkin(intent.owner())) {
                return false;
            }
            return intent.pos().y() > foot;
        });
        addLayer(out, platform.floor(), upperY,
                BlockSpec.slab(palette.slab().id(), true), "roof.terrace",
                FLOOR_PRIORITY, floorY);
        addRoofPlan(out, lowerPlan, palette, orientation, "roof.lower", floorY,
                runtime.stateMappings(), lowerBase);
        // A lower roof owns the ceiling row in its own columns: its stairs/slabs
        // must eat the wall/log row instead of losing to the ceiling frame. The
        // lower layer of a two-wide protrusion needs the same priority: its top
        // eave is above the ceiling while its dropped eave shares the beam row.
        for (Map<RoofPlan.Column, RoofPlan.RoofCell> layer
                : List.of(lowerPlan.cells(), lowerPlan.underRoofs())) {
            for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : layer.entrySet()) {
                RoofPlan.RoofCell cell = entry.getValue();
                if (cell.y() > upperY) {
                    continue;
                }
                out.add(intent(entry.getKey().x(), cell.y(), entry.getKey().z(),
                        roofState(cell, palette, orientation, runtime.stateMappings()), "roof.lower",
                        lowerBase + 3, floorY));
            }
        }
        for (Map.Entry<RoofPlan.Column, Direction> stair : platform.eaveStairs().entrySet()) {
            RoofPlan.Column column = stair.getKey();
            out.add(intent(column.x(), upperY, column.z(),
                    roofStairState(roofEaveMaterial(palette),
                            orientation.toWorldDirection(stair.getValue()), false,
                            runtime.stateMappings()),
                    "roof.terrace.eave", ROOF_PRIORITY + 2, floorY));
        }
        addLayer(out, platform.railing(), upperY + 1, palette.fence(),
                "roof.terrace.railing", ROOF_PRIORITY, floorY);
        List<Map.Entry<RoofPlan.Column, Direction>> terraceDoors =
                new ArrayList<>(platform.doors().entrySet());
        for (Map.Entry<RoofPlan.Column, Direction> door : terraceDoors) {
            addDoorLeaf(out, door.getKey().x(), door.getKey().z(),
                    orientation.toWorldDirection(door.getValue()), upperY, floorY,
                    palette.door(), "door.terrace", false);
        }

        Map<String, RectInt> upperCubeOverrides = new HashMap<>();
        ground.stairRoom().ifPresent(stair -> upperCubeOverrides.put(
                "upper_" + stair.id(), stair.projectionCube()));
        List<BlockIntent> upperStructure = new ArrayList<>(RoomStructureRenderer.renderFloor(
                config, stylePack(styleProfile), palette, orientation,
                upper.rooms().rooms(), 2, upperY, roofY, floorY,
                config.rules().slabMode(), false, upperCubeOverrides));
        CellSet upperStairOpen = flight.openingCells().union(flight.centerColumn());
        upperStructure.removeIf(intent -> intent.pos().y() + floorY == upperY
                && upperStairOpen.contains(intent.pos().right(),
                        intent.pos().forward() - FORWARD_OFFSET));
        // Overhang columns outside the ground rooms yield their low-priority
        // structural wall/post intents so the upper floor/structure can own the
        // new footprint. The 1F ceiling skin at the shared row (ceiling.* including
        // the 9-slice ceiling.post corner log, priority ROOF_PRIORITY-1) is NOT
        // part of that clearance: where 1F has a ceiling it stays and wins over
        // the upper floor plank/wall (lower priority); only columns with no 1F
        // ceiling get the exposed upper floor pattern.
        CellSet upperOverlapColumns = upperFloorColumns(upper).difference(
                ground.floor().floorCells());
        out.removeIf(intent -> intent.pos().y() + floorY == upperY
                && upperOverlapColumns.contains(intent.pos().right(),
                        intent.pos().forward() - FORWARD_OFFSET)
                && intent.priority() < ROOF_PRIORITY - 2
                && (intent.owner().equals("wall")
                        || intent.owner().startsWith("corner.post")));
        out.addAll(upperStructure);
        addUpperPostColumns(out, upperPosts, upper.floorCells(), upperShell.wallCells(),
                upperY, roofY, palette.cornerPost(), floorY);
        addRoofPlan(out, upperPlan, palette, orientation, "roof.upper", floorY,
                runtime.stateMappings(), upperBase);
        RoofSurfaceIndex roofSurfaces = RoofSurfaceIndex.of(lowerPlan, upperPlan);
        ColorPlan colorPlan = new ColorPlan(runtime.colors(), stylePack(styleProfile).colors(),
                stylePack(styleProfile).maxColors(), ground.rootSeed(),
                stylePack(styleProfile).woods());
        ComponentContext componentContext = new ComponentContext(
                ground, groundShell, groundDoors, Optional.of(upper), Optional.of(upperShell),
                Optional.of(flight), palette, orientation, ground.rootSeed(),
                floorY, storey, upperY, roofY, Optional.of(lowerPlan), upperPlan,
                roofSurfaces, config, stylePack(styleProfile), List.of(),
                platform.railing(), lightEmission, runtime, colorPlan);
        // Chimney before the ground openings; upper doors/terrace doors already
        // exist and the component keeps its distance from every opening intent.
        HouseComponents.applyAll(componentContext, components, out,
                HouseComponent.Phase.BEFORE_OPENINGS);
        Set<Long> componentRing = upperDoorComponentRing(out);
        List<DoorSite> groundDoorSites = groundDoorSites(
                ground, groundDoors, groundDoorVariants);
        // Upper doors are chosen now so they can yield to a chimney; when no wall
        // remains, the doors win and the chimney placement is dropped whole.
        List<DoorSite> upperDoorSites;
        try {
            upperDoorSites = addUpperDoors(upper, upperShell, flight,
                    ground.rootSeed(), terraceDoorColumns, componentRing, doorCatalog);
        } catch (PlanValidationException noUpperDoor) {
            boolean requiredChimney = out.stream()
                    .anyMatch(intent -> intent.owner().startsWith("component.chimney"))
                    && ground.floor().rooms().stream().anyMatch(room ->
                            ComponentRuleResolver.resolve(config, "chimney", room.configRoomId(),
                                    room.copyIndex(), 1).required());
            if (requiredChimney) {
                throw noUpperDoor;
            }
            // Only the chimney (the other BEFORE_OPENINGS component) may yield
            // to upper doors; the stair room component must survive the retry.
            out.removeIf(intent -> intent.owner().startsWith("component.chimney"));
            componentRing = new HashSet<>();
            upperDoorSites = addUpperDoors(upper, upperShell, flight,
                    ground.rootSeed(), terraceDoorColumns, componentRing, doorCatalog);
        }
        List<DoorSite> allDoorSites = new ArrayList<>(groundDoorSites);
        allDoorSites.addAll(upperDoorSites);
        ComponentContext afterContext = new ComponentContext(
                ground, groundShell, groundDoors, Optional.of(upper), Optional.of(upperShell),
                Optional.of(flight), palette, orientation, ground.rootSeed(),
                floorY, storey, upperY, roofY, Optional.of(lowerPlan), upperPlan,
                roofSurfaces, config, stylePack(styleProfile), allDoorSites,
                platform.railing(), lightEmission, runtime, colorPlan);
        HouseComponents.applyAll(afterContext, components, out,
                HouseComponent.Phase.AFTER_OPENINGS);
        return List.copyOf(out);
    }

    /**
     * Exact upper-storey room projection columns used by the two-floor roof and
     * opening passes: the union of each upper room's projection cube. Axis-aligned
     * 1F roof eaves outside this set are not part of the 2F footprint.
     */
    static CellSet upperFloorColumns(UpperFloorPlan upper) {
        Objects.requireNonNull(upper, "upper");
        CellSet columns = CellSet.of();
        for (RoomPlan room : upper.rooms().rooms()) {
            columns = columns.union(CellSet.of(room.projectionCube()));
        }
        return columns;
    }

    private static void addFoundation(
            List<BlockIntent> out, CellSet structural, int floorY,
            MaterialPalette palette) {
        addLayer(out, structural, floorY - 1, palette.foundation(), "foundation",
                FOUNDATION_PRIORITY, floorY);
    }

    private static List<BlockIntent> replaceDoorCornerPosts(
            List<BlockIntent> intents, CellSet doorColumns, MaterialPalette palette) {
        List<BlockIntent> out = new ArrayList<>(intents.size());
        for (BlockIntent intent : intents) {
            if (intent.owner().equals("corner.post")
                    && doorColumns.contains(intent.pos().right(),
                            intent.pos().forward() - FORWARD_OFFSET)) {
                out.add(new BlockIntent(intent.pos(), palette.wall(), "wall",
                        WALL_PRIORITY));
            } else {
                out.add(intent);
            }
        }
        return out;
    }

    private static void addLayer(
            List<BlockIntent> out, CellSet cells, int planY, BlockSpec state, String owner,
            int priority, int floorY) {
        for (CellSet.Cell cell : cells) {
            out.add(intent(cell.x(), planY, cell.z(), state, owner, priority, floorY));
        }
    }

    /**
     * A corner post is one column of the storey it belongs to; it never reaches
     * into the next floor slab, or the slab and the post would fight for a cell.
     */
    private static void addPostColumns(
            List<BlockIntent> out, CellSet posts, int baseY, int topExclusive,
            BlockSpec material, String owner, int floorY) {
        java.util.Set<LocalPos> occupiedCorner = new java.util.HashSet<>();
        for (BlockIntent existing : out) {
            if (existing.owner().startsWith("corner.post")) {
                occupiedCorner.add(existing.pos());
            }
        }
        for (CellSet.Cell cell : posts) {
            for (int y = baseY; y < topExclusive; y++) {
                LocalPos pos = new LocalPos(cell.x(), y - floorY,
                        cell.z() + FORWARD_OFFSET);
                if (occupiedCorner.contains(pos)) {
                    continue;
                }
                out.add(intent(cell.x(), y, cell.z(), material, owner,
                        CORNER_POST_PRIORITY, floorY));
                occupiedCorner.add(pos);
            }
        }
    }

    /**
     * An upper post on a room or wall column starts one row above the 2F slab;
     * the slab itself owns that row, so the post never punches a hole in it. An
     * overhang post has no slab under it: its lower end is the upper storey
     * floor row, otherwise the 1F support ends and leaves an air gap at that row.
     */
    private static void addUpperPostColumns(
            List<BlockIntent> out, CellSet posts, CellSet upperFloor, CellSet upperWalls,
            int upperY, int roofY, BlockSpec material, int floorY) {
        java.util.Set<LocalPos> occupiedCorner = new java.util.HashSet<>();
        for (BlockIntent existing : out) {
            if (existing.owner().startsWith("corner.post")) {
                occupiedCorner.add(existing.pos());
            }
        }
        for (CellSet.Cell cell : posts) {
            boolean onSlab = upperFloor.contains(cell.x(), cell.z())
                    || upperWalls.contains(cell.x(), cell.z());
            for (int y = onSlab ? upperY + 1 : upperY; y < roofY; y++) {
                LocalPos pos = new LocalPos(cell.x(), y - floorY,
                        cell.z() + FORWARD_OFFSET);
                if (occupiedCorner.contains(pos)) {
                    continue;
                }
                out.add(intent(cell.x(), y, cell.z(), material, "corner.post.upper",
                        CORNER_POST_PRIORITY, floorY));
                occupiedCorner.add(pos);
            }
        }
    }

    private static String describeFirst(CellSet cells) {
        CellSet.Cell first = cells.iterator().next();
        return "(" + first.x() + ", " + first.z() + ")";
    }

    /** Fixture adapter: projects only the wall cells, not the room rectangles. */
    static RoofPlan topRoofPlanRectangular(
            CellSet structural, int roofY, CellSet atticHoles,
            long rootSeed) {
        return RoofGenerator.generateRectangular(
                structural, atticHoles, roofY - 1, rootSeed);
    }

    static void addTopRoof(
            List<BlockIntent> out, CellSet structural, CellSet posts, int roofY, int floorY,
            MaterialPalette palette, Orientation orientation, String owner,
            CellSet atticHoles) {
        addTopRoof(out, structural, posts, roofY, floorY, palette, orientation, owner,
                atticHoles, 0L);
    }

    static void addTopRoof(
            List<BlockIntent> out, CellSet structural, CellSet posts, int roofY, int floorY,
            MaterialPalette palette, Orientation orientation, String owner,
            CellSet atticHoles, long rootSeed) {
        addRoofPlan(out, topRoofPlanRectangular(structural.union(posts), roofY,
                        atticHoles, rootSeed),
                palette, orientation, owner, floorY);
    }

    /**
     * Writes one roof plan. Both roof paths share this writer so a plan's
     * surface and gable fills can never be placed by two competing
     * implementations. The attic slab is gone: the storey below gets the same
     * room-ceiling cap the ground floor uses.
     */
    static void addRoofPlan(
            List<BlockIntent> out, RoofPlan plan, MaterialPalette palette,
            Orientation orientation, String owner, int floorY) {
        addRoofPlan(out, plan, palette, orientation, owner, floorY, StateMappings.EMPTY);
    }

    static void addRoofPlan(
            List<BlockIntent> out, RoofPlan plan, MaterialPalette palette,
            Orientation orientation, String owner, int floorY, StateMappings mappings) {
        addRoofPlan(out, plan, palette, orientation, owner, floorY, mappings, ROOF_PRIORITY);
    }

    /** Highest occupied roof row; the lower ridge wins material collisions. */
    private static int roofPeak(RoofPlan plan) {
        int peak = Integer.MIN_VALUE;
        for (RoofPlan.RoofCell cell : plan.cells().values()) peak = Math.max(peak, cell.y());
        for (RoofPlan.RoofCell cell : plan.underRoofs().values()) peak = Math.max(peak, cell.y());
        return peak;
    }

    static void addRoofPlan(
            List<BlockIntent> out, RoofPlan plan, MaterialPalette palette,
            Orientation orientation, String owner, int floorY, StateMappings mappings,
            int basePriority) {
        Map<LocalPos, BlockIntent> cells = new LinkedHashMap<>();
        // Placed roof blocks from earlier plans (the lower roof is written
        // before the upper one). The crossing rule looks here for the cell.
        Map<LocalPos, BlockIntent> placedRoof = new HashMap<>();
        for (BlockIntent earlier : out) {
            if (earlier.owner().startsWith("roof")) {
                placedRoof.put(earlier.pos(), earlier);
            }
        }
        // Roof surface first, gable wall second, attic floor last: the roof
        // and the wall own the attic row where they close it, and the slab is
        // only laid on columns no final roof cell uses. A flat cover is an
        // ordinary roof cell, so it replaces the slab by being written first
        // and by being the only cell on that column.
        for (RoofPlan.Column column : plan.cells().keySet()) {
            RoofPlan.RoofCell cell = plan.cells().get(column);
            BlockSpec state = roofState(cell, palette, orientation, mappings);
            BlockIntent roof = intent(column.x(), cell.y(), column.z(), state,
                    owner, basePriority, floorY);
            BlockIntent crossing = oppositeEaveAt(placedRoof, cell, roof);
            if (crossing != null) {
                // Rule 2: an eave landing on an opposite-facing eave at the
                // same cell becomes one full roof block, and the row above
                // carries a string so the crossing never spawns mobs.
                roof = intent(column.x(), cell.y(), column.z(), palette.roofSeamBlock(),
                        owner, basePriority + 1, floorY);
                cells.put(roof.pos(), roof);
                placedRoof.put(roof.pos(), roof);
                BlockSpec string = BlockSpec.with(palette.valleyMarker().id(), Map.of(
                        "attached", "false", "disarmed", "false", "powered", "false",
                        "north", "false", "east", "false", "south", "false",
                        "west", "false"));
                BlockIntent line = intent(column.x(), cell.y() + 1, column.z(), string,
                        "roof.line", Math.max(basePriority + 4, ROOF_PRIORITY + 4), floorY);
                cells.put(line.pos(), line);
                placedRoof.put(line.pos(), line);
                continue;
            }
            cells.put(roof.pos(), roof);
            placedRoof.put(roof.pos(), roof);
        }
        for (RoofPlan.Column column : plan.underRoofs().keySet()) {
            RoofPlan.RoofCell cell = plan.underRoofs().get(column);
            BlockSpec state = roofState(cell, palette, orientation, mappings);
            BlockIntent roof = intent(column.x(), cell.y(), column.z(), state,
                    owner, basePriority, floorY);
            cells.putIfAbsent(roof.pos(), roof);
            placedRoof.putIfAbsent(roof.pos(), roof);
        }
        for (RoofPlan.GableFill fill : plan.gableFills()) {
            for (int y = fill.fromY(); y <= fill.toY(); y++) {
                BlockSpec state = palette.wall();
                boolean topRoof = owner.equals("roof") || owner.startsWith("roof.upper");
                BlockIntent gable = intent(fill.column().x(), y, fill.column().z(),
                        state, owner,
                        topRoof ? basePriority + 1 : WALL_PRIORITY - 1, floorY);
                if (topRoof) {
                    cells.put(gable.pos(), gable);
                } else {
                    cells.putIfAbsent(gable.pos(), gable);
                }
            }
        }
        for (CellSet.Cell cell : plan.tripwires()) {
            RoofPlan.Column column = new RoofPlan.Column(cell.x(), cell.z());
            RoofPlan.RoofCell surface = plan.cells().get(column);
            if (surface == null || surface.role() != RoofPlan.Role.SOLID) {
                // A valley formed by the lower eave layer has its solid seam
                // in the under layer, not in the visible top surface.
                surface = plan.underRoofs().get(column);
            }
            if (surface == null || surface.role() != RoofPlan.Role.SOLID) {
                continue;
            }
            int lineY = surface.y() + 1;
            boolean insideGable = plan.gableFills().stream().anyMatch(fill ->
                    fill.column().equals(column)
                            && fill.fromY() <= lineY && lineY <= fill.toY());
            if (insideGable) {
                // A lower valley may be covered by the gable, but its marker
                // must not replace the wall block at the same position.
                continue;
            }
            BlockSpec state = BlockSpec.with(palette.valleyMarker().id(), Map.of(
                    "attached", "false", "disarmed", "false", "powered", "false",
                    "north", "false", "east", "false", "south", "false",
                    "west", "false"));
            out.add(intent(cell.x(), lineY, cell.z(), state,
                    "roof.line", Math.max(basePriority + 4, ROOF_PRIORITY + 4), floorY));
        }
        out.addAll(cells.values());
    }

    private static final List<MaterialSlot> ROOF_TILE_SLOTS = List.of(
            MaterialSlot.ROOF_SLOPE, MaterialSlot.ROOF_TOP,
            MaterialSlot.ROOF_SHALLOW_LOWER, MaterialSlot.ROOF_SHALLOW_UPPER,
            MaterialSlot.ROOF_STEEP_LOWER, MaterialSlot.ROOF_STEEP_UPPER,
            MaterialSlot.ROOF_ATTIC);

    private static BlockSpec roofState(RoofPlan.RoofCell cell, MaterialPalette palette,
            Orientation orientation, StateMappings mappings) {
        return switch (cell.role()) {
            case SLOPE, VALLEY, GABLE_OVERHANG -> roofStairState(
                    palette.require(MaterialSlot.ROOF_SLOPE),
                    orientation.toWorldDirection(requireFacing(cell)), false, mappings);
            case EAVE -> roofStairState(
                    roofEaveMaterial(palette),
                    orientation.toWorldDirection(requireFacing(cell)), false, mappings);
            case RIDGE, RIDGE_OVERHANG -> ridgeEdgeState(cell, palette, orientation, mappings);
            case FLAT_COVER -> roofTileState(MaterialSlot.ROOF_TOP,
                    palette.roofFlatSlab(), null, false, mappings);
            case SOLID -> palette.roofSeamBlock();
        };
    }

    /**
     * Legacy region slots remain explicit overrides; otherwise the eave is an
     * ordinary roof stair and follows the semantic slope candidate.
     */
    private static BlockSpec roofEaveMaterial(MaterialPalette palette) {
        return palette.source(MaterialSlot.ROOF_EAVE_STAIRS)
                .startsWith("inherit:") ? palette.require(MaterialSlot.ROOF_SLOPE)
                : palette.roofEaveStairs();
    }

    private static BlockSpec roofStairState(BlockSpec material, Direction facing, boolean top,
            StateMappings mappings) {
        return roofTileState(MaterialSlot.ROOF_SLOPE, material, facing, top, mappings);
    }

    /**
     * Produces the target state from one semantic roof role. A mapped mod block
     * receives only properties its mapping declares, with the shared vocabulary
     * (facing/half/shape). An unmatched mod block keeps its default state rather
     * than receiving vanilla properties it may not define. Vanilla fallbacks
     * deliberately reuse one block across roles but use the role's own shape:
     * slabs carry only type, full blocks carry no state, stairs carry all three.
     */
    static BlockSpec roofTileState(MaterialSlot slot, BlockSpec material, Direction facing,
            boolean top, StateMappings mappings) {
        if (!ROOF_TILE_SLOTS.contains(slot)) {
            throw new IllegalArgumentException("not a semantic roof tile slot: " + slot);
        }
        Map<String, String> variables = new LinkedHashMap<>();
        if (facing != null) {
            if (!facing.getAxis().isHorizontal()) {
                throw new IllegalArgumentException("roof facing must be horizontal: " + facing);
            }
            variables.put("facing", facing.getSerializedName());
        }
        variables.put("half", top ? "top" : "bottom");
        variables.put("shape", "straight");
        Map<String, StateMappings.Value> mapping = mappings.match(material.id());
        if (mapping != null) {
            return BlockSpec.with(material.id(), StateMappings.evaluate(material.id(), mapping,
                    variables));
        }
        if (!material.id().startsWith("minecraft:")) {
            return BlockSpec.of(material.id());
        }
        if (slot == MaterialSlot.ROOF_SLOPE || slot == MaterialSlot.ROOF_STEEP_UPPER
                || slot == MaterialSlot.ROOF_ATTIC) {
            return BlockSpec.stair(material.id(),
                    Objects.requireNonNull(facing, "stair fallback needs a facing"), top);
        }
        if (slot == MaterialSlot.ROOF_TOP || slot == MaterialSlot.ROOF_SHALLOW_LOWER) {
            return BlockSpec.slab(material.id(), false);
        }
        if (slot == MaterialSlot.ROOF_SHALLOW_UPPER || slot == MaterialSlot.ROOF_STEEP_LOWER) {
            return BlockSpec.of(material.id());
        }
        throw new AssertionError("unreachable roof slot " + slot);
    }

    private static Direction requireFacing(RoofPlan.RoofCell cell) {
        if (cell.facing() == null) {
            throw new IllegalStateException("roof stair without facing: " + cell);
        }
        return cell.facing();
    }

    /**
     * Rule 2 lookup: an eave cell about to be written where an earlier roof
     * already placed the opposite-facing eave stair at the same block.
     */
    private static BlockIntent oppositeEaveAt(
            Map<LocalPos, BlockIntent> placedRoof, RoofPlan.RoofCell cell,
            BlockIntent roof) {
        if (!isRoofStair(cell.role())) {
            return null;
        }
        BlockIntent earlier = placedRoof.get(roof.pos());
        if (earlier == null || !earlier.owner().startsWith("roof")) {
            return null;
        }
        String mine = roof.state().property("facing").orElse(null);
        String theirs = earlier.state().property("facing").orElse(null);
        if (mine == null || theirs == null) {
            return null;
        }
        boolean opposite = (mine.equals("north") && theirs.equals("south"))
                || (mine.equals("south") && theirs.equals("north"))
                || (mine.equals("east") && theirs.equals("west"))
                || (mine.equals("west") && theirs.equals("east"));
        return opposite ? earlier : null;
    }

    private static boolean isRoofStair(RoofPlan.Role role) {
        return role == RoofPlan.Role.SLOPE || role == RoofPlan.Role.EAVE
                || role == RoofPlan.Role.VALLEY
                || role == RoofPlan.Role.GABLE_OVERHANG;
    }

    /**
     * Odd ridge widths use a bottom slab on the ridge and its two end
     * overhangs. Even widths keep two stair columns, each facing its own slope,
     * and the end overhang keeps the same stair shape.
     */
    private static BlockSpec ridgeEdgeState(RoofPlan.RoofCell cell, MaterialPalette palette,
            Orientation orientation, StateMappings mappings) {
        if (cell.facing() == null) {
            return roofTileState(MaterialSlot.ROOF_TOP, palette.require(MaterialSlot.ROOF_TOP),
                    null, false, mappings);
        }
        // A one-column ridge has no slope to face: an odd-width gable and a
        // lean-to whose high edge lies on its own rectangle boundary both land
        // here. The slab is the only stable shape for such a ridge.
        if (cell.owner() != null
                && (cell.owner().ridgeWidth() == 1 || cell.facing() == null)) {
            return roofTileState(MaterialSlot.ROOF_TOP, palette.require(MaterialSlot.ROOF_TOP),
                    null, false, mappings);
        }
        BlockSpec material = palette.source(MaterialSlot.ROOF_RIDGE_STAIRS)
                .startsWith("inherit:") ? palette.require(MaterialSlot.ROOF_SLOPE)
                : palette.roofRidgeStairs();
        return roofStairState(material, orientation.toWorldDirection(cell.facing()), false,
                mappings);
    }



    /**
     * Reads the corner posts the rooms already carry. Each room wrote the four
     * corners of its own rectangle when it was committed; this method only
     * unions those cells, it never inspects the building outline.
     */
    static CellSet plannedCornerPosts(FloorPlan floor) {
        CellSet.Builder builder = CellSet.builder();
        for (RoomPlan room : floor.rooms()) {
            for (CellSet.Cell cell : room.cornerPostCells()) {
                builder.add(new com.buildgen.geom.RectInt(
                        cell.x(), cell.x() + 1, cell.z(), cell.z() + 1));
            }
        }
        return builder.build();
    }

    static CellSet plannedCornerPosts(FloorPlan floor,
            com.buildgen.config.BuildingConfig config, StyleProfile style) {
        CellSet.Builder builder = CellSet.builder();
        for (RoomPlan room : floor.rooms()) {
            if (!structure(config, style, room).hasCornerPosts()) {
                continue;
            }
            for (CellSet.Cell cell : room.cornerPostCells()) {
                builder.add(new com.buildgen.geom.RectInt(
                        cell.x(), cell.x() + 1, cell.z(), cell.z() + 1));
            }
        }
        return builder.build();
    }

    private static CellSet publicSpaceClearCells(FloorPlan floor) {
        CellSet.Builder clear = CellSet.builder();
        for (RoomPlan room : floor.rooms()) {
            if (room.spec().publicSpace()) {
                for (CellSet.Cell cell : room.cells()) {
                    clear.add(new com.buildgen.geom.RectInt(
                            cell.x(), cell.x() + 1, cell.z(), cell.z() + 1));
                }
            }
        }
        return clear.build();
    }

    /**
     * Corner posts that still make sense after the whole floor is carved.
     *
     * <p>A room writes its outer corner cells when it is committed, but a later
     * room may claim the same cell as indoor floor, and a door may open on one.
     * Such a post is dropped here; it is never moved to another cell, because
     * the plan owns the position and support is a separate question.
     */
    private static CellSet usableCornerPosts(FloorPlan floor, CellSet blockedColumns) {
        return plannedCornerPosts(floor)
                .difference(floor.floorCells())
                .difference(blockedColumns);
    }

    private static CellSet usableCornerPosts(FloorPlan floor, CellSet blockedColumns,
            com.buildgen.config.BuildingConfig config, StyleProfile style) {
        return plannedCornerPosts(floor, config, style)
                .difference(floor.floorCells())
                .difference(blockedColumns);
    }

    /**
     * Blocks that must give way when a lower roof is the visible skin of their
     * column: a ceiling, wall or corner post above the roof row would be a
     * block sticking out of the roof. Below the row the room keeps its own
     * structure.
     */
    private static boolean isAboveRoofSkin(String owner) {
        return owner.startsWith("ceiling.") || owner.equals("wall")
                || owner.startsWith("corner.post");
    }

    /**
     * Writes every ground door from the variant plan. The plan already fixed the
     * profile, the second leaf column and the mirrored hinges; this writer only
     * converts the door axis to a world facing and lays the leaves out.
     */
    /** Ground door sites resolved once; the door component renders every leaf itself. */
    private static List<DoorSite> groundDoorSites(
            GroundFloorPlan ground, DoorPlan doors, DoorVariantPlanner.Plan variants) {
        List<DoorSite> sites = new ArrayList<>();
        for (Door door : doors.doors()) {
            DoorVariantPlanner.Layout layout = variants.at(door.wallCell()).orElseThrow(
                    () -> new PlanValidationException("block_plan",
                            "no door variant planned at " + door.wallCell()));
            RoomPlan room = ground.floor().roomById(door.roomA()).orElse(null);
            sites.add(DoorSite.ground(door, room, layout));
        }
        return List.copyOf(sites);
    }

    /** Upper-door clearance excludes the ground-only annex and its furniture. */
    private static Set<Long> upperDoorComponentRing(List<BlockIntent> out) {
        Set<Long> ring = new HashSet<>();
        for (BlockIntent intent : out) {
            if (!intent.owner().startsWith("component.")
                    || intent.owner().startsWith("component.shack.")) {
                continue;
            }
            int x = intent.pos().right();
            int z = intent.pos().forward() - FORWARD_OFFSET;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    ring.add(key(x + dx, z + dz));
                }
            }
        }
        return ring;
    }

    /**
     * The upper storey has no DoorPlan; it needs the stair exit door plus one
     * door for every private room so the upper floor is reachable. Every second
     * leaf is reserved before windows run, so a later opening cannot take it.
     */
    private static List<DoorSite> addUpperDoors(
            UpperFloorPlan upper,
            BuildingShell shell,
            StairFlight flight,
            long seed,
            Set<Long> reservedColumns,
            Set<Long> blockedColumns,
            DoorVariantPlanner.Catalog doorCatalog) {
        StableRandom random = new StableRandom(SeedResolver.derive(seed, "doors.variant.upper"));
        CellSet upperPosts = plannedCornerPosts(upper.rooms());
        Set<Long> upperPostKeys = keys(upperPosts);
        // The stair is a sub-region of the ground living room and the upper
        // corridor starts on the first cell beyond the exit landing: that edge
        // is an open floor edge, so no stair door or wall block is placed here.
        BoundaryEdge edge = flight.upperDoorEdge();
        int stairWallX = edge.x() + edge.side().dx();
        int stairWallZ = edge.z() + edge.side().dz();
        // Every primary door column is fixed before any door widens: a second
        // leaf must never land on the wall cell of another room's door. Terrace
        // doors and the stair edge are reserved the same way.
        Set<Long> reserved = new HashSet<>(reservedColumns);
        reserved.add(key(stairWallX, stairWallZ));

        Map<Long, Set<String>> owners = upperRoomOwners(upper);
        Set<String> publicIds = new HashSet<>();
        publicIds.add(UPPER_CORRIDOR_ID);
        // The copied upper living room is open circulation as well; a private
        // room may take its door from the living room when the ground floor had
        // no corridor extension.
        publicIds.add("upper_living");
        for (RoomPlan room : upper.rooms().rooms()) {
            if (room.spec().publicSpace()
                    || room.openRoomIds().contains(UPPER_CORRIDOR_ID)) {
                publicIds.add(room.id());
            }
        }
        List<RoomPlan> rooms = new ArrayList<>(upper.rooms().rooms());
        rooms.sort(Comparator.comparing(RoomPlan::id));
        // Component columns already written are openings the second leaf must
        // not take; the primary sites were found with the same blocked set.
        Set<Long> variantReserved = new HashSet<>(reserved);
        variantReserved.addAll(blockedColumns);
        Map<String, UpperDoorLocation> locations = new HashMap<>();
        List<DoorSite> sites = new ArrayList<>();
        for (RoomPlan room : rooms) {
            // Only private rooms need a leaf on the upper floor: the corridor,
            // the stair edge and the copied living room are open circulation,
            // and a public room must not grow a door on some other room's wall.
            if (publicIds.contains(room.id())
                    || room.openRoomIds().contains(UPPER_CORRIDOR_ID)) {
                continue;
            }
            UpperDoorLocation location = findUpperDoor(
                    shell, owners, publicIds, room.id(), true, blockedColumns);
            if (location == null) {
                // A corner contact still lets the player walk corridor -> door
                // cell -> room, so accept it only after no straight wall exists.
                location = findUpperDoor(shell, owners, publicIds, room.id(), false,
                        blockedColumns);
            }
            if (location == null) {
                throw new PlanValidationException("upper_doors",
                        "上层房间 " + room.id() + " 找不到与走廊或楼梯间相对的可开门共墙");
            }
            locations.put(room.id(), location);
            reserved.add(key(location.x(), location.z()));
        }
        for (RoomPlan room : rooms) {
            UpperDoorLocation location = locations.get(room.id());
            if (location == null) {
                continue;
            }
            GridPos wall = new GridPos(location.x(), upper.floorY(), location.z());
            DoorVariantPlanner.Layout layout = DoorVariantPlanner.planDoor(
                    wall, location.facing(), DoorKind.ROOM, random.nextLong(), shell,
                    (info, pos) -> !info.exterior() && !info.shaftAdjacent(),
                    pos -> ownersAt(owners, pos.x(), pos.z()).contains(room.id()),
                    pos -> ownersAt(owners, pos.x(), pos.z()).stream()
                            .anyMatch(publicIds::contains),
                    variantReserved, upperPostKeys, doorCatalog);
            sites.add(DoorSite.upper(room, wall, location.facing(), layout));
        }
        return List.copyOf(sites);
    }

    private record UpperDoorLocation(int x, int z, Direction facing) {
    }

    private static UpperDoorLocation findUpperDoor(
            BuildingShell shell, Map<Long, Set<String>> owners, Set<String> publicIds,
            String roomId, boolean straightOnly, Set<Long> blockedColumns) {
        List<GridPos> walls = new ArrayList<>(shell.walls().keySet());
        walls.sort(Comparator.comparingInt(GridPos::x).thenComparingInt(GridPos::z));
        for (GridPos pos : walls) {
            if (blockedColumns.contains(key(pos.x(), pos.z()))) {
                continue;
            }
            WallInfo info = shell.walls().get(pos);
            if (info.exterior() || info.shaftAdjacent() || !info.roomIds().contains(roomId)) {
                continue;
            }
            Side roomSide = null;
            Side publicSide = null;
            for (Side side : Side.values()) {
                Set<String> near = ownersAt(owners, pos.x() + side.dx(), pos.z() + side.dz());
                Set<String> far = ownersAt(owners, pos.x() - side.dx(), pos.z() - side.dz());
                if (roomSide == null && (near.contains(roomId) || far.contains(roomId))) {
                    roomSide = side;
                }
                // The door must open into a public room other than the room
                // itself: a public room's own wall must not count as its public
                // side, or two rooms can claim the same wall cell as a door.
                if (publicSide == null
                        && (near.stream().anyMatch(id -> isOtherPublic(id, publicIds, roomId))
                                || far.stream().anyMatch(
                                        id -> isOtherPublic(id, publicIds, roomId)))) {
                    publicSide = side;
                }
            }
            if (roomSide == null || publicSide == null) {
                continue;
            }
            if (straightOnly && roomSide != publicSide.opposite()) {
                continue;
            }
            // Face the door toward the corridor side; the hinge is cosmetic.
            return new UpperDoorLocation(pos.x(), pos.z(), directionOf(publicSide));
        }
        return null;
    }

    private static boolean isOtherPublic(
            String candidate, Set<String> publicIds, String roomId) {
        return publicIds.contains(candidate) && !candidate.equals(roomId);
    }

    private static Map<Long, Set<String>> upperRoomOwners(UpperFloorPlan upper) {
        Map<Long, Set<String>> owners = new HashMap<>();
        for (RoomPlan room : upper.rooms().rooms()) {
            for (CellSet.Cell cell : room.cells()) {
                owners.computeIfAbsent(key(cell.x(), cell.z()), ignored -> new HashSet<>())
                        .add(room.id());
            }
        }
        return owners;
    }

    private static Set<String> ownersAt(Map<Long, Set<String>> owners, int x, int z) {
        return owners.getOrDefault(key(x, z), Set.of());
    }

    /**
     * Writes one 1x2 door leaf. The wall row at {@code wallY} stays a wall block
     * (the threshold) and the rows above the two door halves stay wall (the
     * lintel), so the frame is never hollow and the door keeps its sill.
     */
    private static void addDoorLeaf(
            List<BlockIntent> out,
            int x,
            int z,
            Direction facing,
            int wallY,
            int floorY,
            BlockSpec doorBlock,
            String owner,
            boolean rightHinge) {
        out.add(intent(x, wallY + 1, z,
                BlockSpec.door(doorBlock.id(), facing, false, rightHinge), owner,
                OPENING_PRIORITY, floorY));
        out.add(intent(x, wallY + 2, z,
                BlockSpec.door(doorBlock.id(), facing, true, rightHinge), owner,
                OPENING_PRIORITY, floorY));
    }

    private static Set<Long> keys(CellSet cells) {
        Set<Long> keys = new HashSet<>();
        for (CellSet.Cell cell : cells) {
            keys.add(key(cell.x(), cell.z()));
        }
        return keys;
    }

    /**
     * Adds the room's own ceiling cap at the upper floor row. The cap is the
     * room envelope, not the upper shell: a room with no upper room above it
     * still gets a full 2F floor, and the stair mouth stays open. The outer ring
     * is horizontal log beams; the ring under it is the hanging ceiling trim.
     * The cap floor uses a priority above the terrace slab so a real room floor
     * wins over the slab fallback without changing the shell floor path.
     */
    /**
     * The same ceiling cap for any storey's rooms at {@code ceilingY}: the outer
     * ring is horizontal log beams, the ring under it is the hanging trim, the
     * rest is a top slab; {@code stairOpen} keeps the stair mouth clear.
     */
    private static long key(int x, int z) {
        return CellSet.columnKey(x, z);
    }

    private static Direction directionOf(Side side) {
        return Orientation.directionOf(side);
    }

    private static BlockIntent intent(
            int x, int planY, int z, BlockSpec state, String owner, int priority, int floorY) {
        return new BlockIntent(
                new LocalPos(x, planY - floorY, z + FORWARD_OFFSET), state, owner, priority);
    }
}
