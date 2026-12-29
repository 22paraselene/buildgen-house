package com.buildgen.plan;

import com.buildgen.config.BuildingConfig;
import com.buildgen.geom.CellSet;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.StylePack;
import java.util.List;
import java.util.Optional;

/**
 * Read-only view a component gets when it attaches blocks to a planned house:
 * the committed plans, their shells, the door graph, the resolved materials,
 * the lower roof (when present), the top roof and the surface heights of every
 * roof plan. A component must never recompute the room layout or move existing
 * pieces.
 */
public record ComponentContext(
        GroundFloorPlan ground,
        BuildingShell groundShell,
        DoorPlan doors,
        Optional<UpperFloorPlan> upper,
        Optional<BuildingShell> upperShell,
        Optional<StairFlight> flight,
        MaterialPalette materials,
        Orientation orientation,
        long seed,
        int floorY,
        int storey,
        int upperY,
        int roofY,
        Optional<RoofPlan> lowerRoof,
        RoofPlan topRoof,
        RoofSurfaceIndex roofSurfaces,
        BuildingConfig config,
        StylePack style,
        List<DoorSite> doorSites,
        CellSet terraceRailing,
        LightEmissionResolver lightEmission,
        GenerationRuntime runtime,
        ColorPlan colorPlan,
        List<UpperFloorPlan> upperFloors,
        List<BuildingShell> upperShells,
        List<StairFlight> flights) {

    public ComponentContext {
        java.util.Objects.requireNonNull(ground, "ground");
        java.util.Objects.requireNonNull(groundShell, "groundShell");
        java.util.Objects.requireNonNull(doors, "doors");
        java.util.Objects.requireNonNull(upper, "upper");
        java.util.Objects.requireNonNull(upperShell, "upperShell");
        java.util.Objects.requireNonNull(flight, "flight");
        java.util.Objects.requireNonNull(materials, "materials");
        java.util.Objects.requireNonNull(orientation, "orientation");
        java.util.Objects.requireNonNull(lowerRoof, "lowerRoof");
        java.util.Objects.requireNonNull(topRoof, "topRoof");
        java.util.Objects.requireNonNull(roofSurfaces, "roofSurfaces");
        java.util.Objects.requireNonNull(config, "config");
        java.util.Objects.requireNonNull(style, "style");
        doorSites = List.copyOf(java.util.Objects.requireNonNull(doorSites, "doorSites"));
        terraceRailing = java.util.Objects.requireNonNull(terraceRailing, "terraceRailing");
        lightEmission = java.util.Objects.requireNonNull(lightEmission, "lightEmission");
        runtime = java.util.Objects.requireNonNull(runtime, "runtime");
        upperFloors = upperFloors.isEmpty() ? upper.stream().toList() : List.copyOf(upperFloors);
        upperShells = upperShells.isEmpty() ? upperShell.stream().toList() : List.copyOf(upperShells);
        flights = flights.isEmpty() ? flight.stream().toList() : List.copyOf(flights);
        colorPlan = colorPlan == null
                ? new ColorPlan(runtime.colors(), style.colors(), style.maxColors(), seed,
                        style.woods())
                : colorPlan;
    }

    /** Starts a fresh per-building color plan. */
    public ComponentContext(
            GroundFloorPlan ground,
            BuildingShell groundShell,
            DoorPlan doors,
            Optional<UpperFloorPlan> upper,
            Optional<BuildingShell> upperShell,
            Optional<StairFlight> flight,
            MaterialPalette materials,
            Orientation orientation,
            long seed,
            int floorY,
            int storey,
            int upperY,
            int roofY,
            Optional<RoofPlan> lowerRoof,
            RoofPlan topRoof,
            RoofSurfaceIndex roofSurfaces,
            BuildingConfig config,
            StylePack style,
            List<DoorSite> doorSites,
            CellSet terraceRailing,
            LightEmissionResolver lightEmission,
            GenerationRuntime runtime) {
        this(ground, groundShell, doors, upper, upperShell, flight, materials, orientation,
                seed, floorY, storey, upperY, roofY, lowerRoof, topRoof, roofSurfaces,
                config, style, doorSites, terraceRailing, lightEmission, runtime, null,
                upper.stream().toList(), upperShell.stream().toList(), flight.stream().toList());
    }

    /** Readers that do not need door layer-table sites (tests, component-only passes). */
    public ComponentContext(
            GroundFloorPlan ground,
            BuildingShell groundShell,
            DoorPlan doors,
            Optional<UpperFloorPlan> upper,
            Optional<BuildingShell> upperShell,
            Optional<StairFlight> flight,
            MaterialPalette materials,
            Orientation orientation,
            long seed,
            int floorY,
            int storey,
            int upperY,
            int roofY,
            Optional<RoofPlan> lowerRoof,
            RoofPlan topRoof,
            RoofSurfaceIndex roofSurfaces,
            BuildingConfig config,
            StylePack style) {
        this(ground, groundShell, doors, upper, upperShell, flight, materials, orientation,
                seed, floorY, storey, upperY, roofY, lowerRoof, topRoof, roofSurfaces,
                config, style, List.of(), CellSet.of(), LightEmissionResolver.NONE,
                GenerationRuntime.defaults());
    }

    /** Compatibility constructor for callers that only need door sites. */
    public ComponentContext(
            GroundFloorPlan ground,
            BuildingShell groundShell,
            DoorPlan doors,
            Optional<UpperFloorPlan> upper,
            Optional<BuildingShell> upperShell,
            Optional<StairFlight> flight,
            MaterialPalette materials,
            Orientation orientation,
            long seed,
            int floorY,
            int storey,
            int upperY,
            int roofY,
            Optional<RoofPlan> lowerRoof,
            RoofPlan topRoof,
            RoofSurfaceIndex roofSurfaces,
            BuildingConfig config,
            StylePack style,
            List<DoorSite> doorSites) {
        this(ground, groundShell, doors, upper, upperShell, flight, materials, orientation,
                seed, floorY, storey, upperY, roofY, lowerRoof, topRoof, roofSurfaces,
                config, style, doorSites, CellSet.of(), LightEmissionResolver.NONE,
                GenerationRuntime.defaults());
    }

    /** Compatibility constructor for callers that only need terrace geometry. */
    public ComponentContext(
            GroundFloorPlan ground,
            BuildingShell groundShell,
            DoorPlan doors,
            Optional<UpperFloorPlan> upper,
            Optional<BuildingShell> upperShell,
            Optional<StairFlight> flight,
            MaterialPalette materials,
            Orientation orientation,
            long seed,
            int floorY,
            int storey,
            int upperY,
            int roofY,
            Optional<RoofPlan> lowerRoof,
            RoofPlan topRoof,
            RoofSurfaceIndex roofSurfaces,
            BuildingConfig config,
            StylePack style,
            List<DoorSite> doorSites,
            CellSet terraceRailing) {
        this(ground, groundShell, doors, upper, upperShell, flight, materials, orientation,
                seed, floorY, storey, upperY, roofY, lowerRoof, topRoof, roofSurfaces,
                config, style, doorSites, terraceRailing, LightEmissionResolver.NONE,
                GenerationRuntime.defaults());
    }

    /** Compatibility constructor for callers that only need light planning services. */
    public ComponentContext(
            GroundFloorPlan ground,
            BuildingShell groundShell,
            DoorPlan doors,
            Optional<UpperFloorPlan> upper,
            Optional<BuildingShell> upperShell,
            Optional<StairFlight> flight,
            MaterialPalette materials,
            Orientation orientation,
            long seed,
            int floorY,
            int storey,
            int upperY,
            int roofY,
            Optional<RoofPlan> lowerRoof,
            RoofPlan topRoof,
            RoofSurfaceIndex roofSurfaces,
            BuildingConfig config,
            StylePack style,
            List<DoorSite> doorSites,
            CellSet terraceRailing,
            LightEmissionResolver lightEmission) {
        this(ground, groundShell, doors, upper, upperShell, flight, materials, orientation,
                seed, floorY, storey, upperY, roofY, lowerRoof, topRoof, roofSurfaces,
                config, style, doorSites, terraceRailing, lightEmission,
                GenerationRuntime.defaults());
    }

    public boolean twoStorey() {
        return upper.isPresent();
    }

    /** Ground plus every upper level, in ascending order. */
    public int storeyCount() {
        return upperFloors.size() + 1;
    }

    public UpperFloorPlan upperForLevel(int level) {
        if (level < 2 || level >= storeyCount() + 1) {
            throw new IllegalArgumentException("no upper plan for level " + level);
        }
        return upperFloors.get(level - 2);
    }

    public BuildingShell upperShellForLevel(int level) {
        if (level < 2 || level >= storeyCount() + 1) {
            throw new IllegalArgumentException("no upper shell for level " + level);
        }
        return upperShells.get(level - 2);
    }

    public StairFlight flightForLevel(int level) {
        if (level < 2 || level >= storeyCount() + 1) {
            throw new IllegalArgumentException("no flight for level " + level);
        }
        return flights.get(level - 2);
    }

    /** Converts a plan-space {@code (x, y, z)} block coordinate into house-local space. */
    public LocalPos toLocal(int x, int y, int z) {
        return toLocal(x, y, z, floorY);
    }

    static LocalPos toLocal(int x, int y, int z, int floorY) {
        return new LocalPos(x, y - floorY, z + HouseBlockPlanner.FORWARD_OFFSET);
    }

    /** Plan-space X coordinate of a house-local position. */
    public int planX(LocalPos pos) {
        return pos.right();
    }

    /** Plan-space Y coordinate of a house-local position. */
    public int planY(LocalPos pos) {
        return pos.y() + floorY;
    }

    /** Plan-space Z coordinate of a house-local position. */
    public int planZ(LocalPos pos) {
        return pos.forward() - HouseBlockPlanner.FORWARD_OFFSET;
    }

    /**
     * Same committed plan viewed with a different reference row for ROOF
     * sections. Ceiling lights use this so a pendant plate is written at the
     * visible ceiling or suspended just below a shared upper floor, without
     * touching the roof or upper storey itself.
     */
    public ComponentContext withRoofY(int referenceRoofY) {
        return new ComponentContext(ground, groundShell, doors, upper, upperShell, flight,
                materials, orientation, seed, floorY, storey, upperY, referenceRoofY,
                lowerRoof, topRoof, roofSurfaces, config, style, doorSites, terraceRailing,
                lightEmission, runtime, colorPlan, upperFloors, upperShells, flights);
    }

    /** Restricts roof sampling without changing the committed building plan. */
    ComponentContext withRoofSurfaces(RoofSurfaceIndex surfaces) {
        return new ComponentContext(ground, groundShell, doors, upper, upperShell, flight,
                materials, orientation, seed, floorY, storey, upperY, roofY,
                lowerRoof, topRoof, surfaces, config, style, doorSites, terraceRailing,
                lightEmission, runtime, colorPlan, upperFloors, upperShells, flights);
    }

    /** Openings must keep the color selections committed by structural components. */
    ComponentContext withDoorSites(List<DoorSite> sites) {
        return new ComponentContext(ground, groundShell, doors, upper, upperShell, flight,
                materials, orientation, seed, floorY, storey, upperY, roofY,
                lowerRoof, topRoof, roofSurfaces, config, style, sites, terraceRailing,
                lightEmission, runtime, colorPlan, upperFloors, upperShells, flights);
    }

    /** Resolved component rule for one actual room and storey. */
    public ComponentRuleResolver.ResolvedRule rule(
            RoomPlan room, String componentId, int storey) {
        return ComponentRuleResolver.resolve(
                config, componentId, room.configRoomId(), room.copyIndex(), storey);
    }

    /** Resolved house-level rule for components without a room identity. */
    public ComponentRuleResolver.ResolvedRule rule(String componentId, int storey) {
        return ComponentRuleResolver.resolve(config, componentId, storey);
    }
}
