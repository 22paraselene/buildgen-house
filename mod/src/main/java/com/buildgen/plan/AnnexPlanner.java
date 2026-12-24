package com.buildgen.plan;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.BuildingRules;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.seed.SeedResolver;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.StylePack;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Generic pre-pass for annex rooms that are committed to the ground
 * {@link FloorPlan}. The annex is selected on the real committed site using the
 * same shells/stair/upper plan as the final block pass.
 *
 * <p>The dry run keeps only components that precede or write doors in
 * {@link HouseComponent.Phase#AFTER_OPENINGS}; it gives the specialist site
 * survey the same raw core intents and shared world it saw as the old attach
 * pass, without planning any furniture/window/post-door component twice. The
 * final house pass then receives the annotated {@link GroundFloorPlan}; its
 * main {@link RoomStructureRenderer} loop renders annex structure and its
 * registered furniture pass emits the dedicated furniture before windows.</p>
 */
final class AnnexPlanner {
    private AnnexPlanner() {
    }

    static boolean coreShackSelected(BuildingConfig config, long seed) {
        return config.rules().shackMode() == BuildingRules.ShackMode.CORE
                && selected(ComponentRuleResolver.resolve(config, ShackComponent.ID, 1), seed);
    }

    private static boolean selected(ComponentRuleResolver.ResolvedRule rule, long seed) {
        return rule.enabled() && rule.count().max() > 0 && ComponentRuleResolver.roll(rule.chance(),
                new StableRandom(SeedResolver.derive(seed, "components." + ShackComponent.ID)));
    }

    static GroundFloorPlan plan(
            GroundFloorPlan ground,
            BuildingShell groundShell,
            DoorPlan groundDoors,
            Optional<UpperFloorPlan> upper,
            Optional<BuildingShell> upperShell,
            Optional<StairFlight> flight,
            MaterialPalette palette,
            Orientation orientation,
            long seed,
            StylePack style,
            BuildingConfig config,
            List<ComponentSetting> components,
            LightEmissionResolver lightEmission,
            GenerationRuntime runtime) {
        ShackComponent.clearRemembered();
        ComponentRuleResolver.ResolvedRule rule = ComponentRuleResolver.resolve(
                config, ShackComponent.ID, 1);
        if (!rule.enabled() || rule.chance() <= 0 || rule.count().max() <= 0) {
            return ground;
        }
        if (!selected(rule, seed)) {
            if (rule.required()) {
                throw new PlanValidationException("annex", "required shack was not selected");
            }
            return ground;
        }
        List<ShackComponent.FurniturePiece> pieces = ShackComponent.pieces(style);
        if (pieces.isEmpty()) {
            if (rule.required()) {
                throw new PlanValidationException("annex", "required shack has no furniture templates");
            }
            return ground;
        }
        List<ComponentSetting> prePass = new ArrayList<>();
        for (ComponentSetting setting : components) {
            if (setting.id().equals(ShackComponent.ID)) {
                continue;
            }
            Optional<HouseComponent> component = HouseComponents.find(setting.id());
            if (component.isEmpty()) {
                continue;
            }
            if (component.get().phase() == HouseComponent.Phase.BEFORE_OPENINGS
                    || component.get().id().equals(DoorComponent.ID)) {
                prePass.add(setting);
            }
        }
        List<BlockIntent> rawOut;
        if (upper.isPresent() && upperShell.isPresent() && flight.isPresent()) {
            rawOut = HouseBlockPlanner.twoFloors(
                    ground, groundShell, groundDoors, upper.get(), upperShell.get(),
                    flight.get(), palette, orientation, prePass, config, style,
                    lightEmission, runtime);
        } else {
            rawOut = HouseBlockPlanner.singleFloor(
                    ground, groundShell, groundDoors, palette, orientation, prePass,
                    config, style, lightEmission, runtime);
        }
        int floorY = ground.floor().floorY();
        ComponentWorld existing = ComponentWorld.of(rawOut, floorY);
        ShackFurniturePacker.Site site = new ShackFurniturePacker.Site(
                ground, groundShell, upper, floorY, config.rules().shackMode() == BuildingRules.ShackMode.CORE);
        Optional<ShackPlan> selected = ShackFurniturePacker.plan(site, existing, rawOut, pieces);
        if (selected.isEmpty()) {
            if (rule.required()) {
                throw new PlanValidationException("annex", "required shack has no legal site");
            }
            return ground;
        }
        ShackPlan shack = selected.get();
        RectInt rectangle = shack.rectangle();
        CellSet posts = CellSet.of();
        for (CellSet.Cell post : shack.posts()) {
            posts = posts.union(CellSet.of(new RectInt(post.x(), post.x() + 1,
                    post.z(), post.z() + 1)));
        }
        RoomPlan room = new RoomPlan(
                "shack",
                new RoomSpec(RoomType.SHACK, rectangle.width(), rectangle.height()),
                false,
                shack.floor(),
                shack.reserved(),
                Set.of(),
                posts,
                Set.of(),
                RoomCeilingPlan.of(shack.floor()),
                ShackComponent.ID,
                0,
                new com.buildgen.config.RoomStructureRef("rectangle",
                        ShackComponent.ROOF_PROFILE));
        Optional<DoorSite> door = config.rules().workDoor() && ComponentRuleResolver.resolve(config, DoorComponent.ID, 1).enabled()
                ? workDoor(site, existing, shack, posts, HouseBlockPlanner.doorCatalog(config, style))
                : Optional.empty();
        AnnexPlan annex = new AnnexPlan(room, rectangle, shack.roofMain(),
                shack.eaveLip(), shack, door);
        ShackComponent.remember(shack, room);
        return ground.withAnnex(annex);
    }

    /** The annex remains outside the required door graph. Both approaches must already
     * exist, and neither a shelf nor a furnace may be displaced to open this door. */
    static Optional<DoorSite> workDoor(ShackFurniturePacker.Site site, ComponentWorld world,
            ShackPlan shack, CellSet posts, DoorVariantPlanner.Catalog catalog) {
        var ground = site.ground();
        var floor = ground.floor();
        var shell = site.groundShell();
        CellSet outside = shack.floor().difference(shack.reserved()).difference(posts);
        CellSet blocked = floor.protectedCells().union(HouseBlockPlanner.plannedCornerPosts(floor));
        CellSet otherDoors = world.doorColumns(site.floorY(), site.floorY() + ground.program().storeyHeight());
        long seed = SeedResolver.derive(ground.rootSeed(), "doors.variant.shack");
        for (var host : floor.rooms()) {
            if (!host.spec().publicSpace() || !host.spec().type().isProgramRoom()) continue;
            for (var edge : host.cells().boundaryEdges()) {
                var facing = Orientation.directionOf(edge.side());
                int dx = facing.getStepX(), dz = facing.getStepZ();
                GridPos wall = new GridPos(edge.x() + dx, site.floorY(), edge.z() + dz);
                java.util.function.Predicate<GridPos> legal = pos -> {
                    var info = shell.wallAt(pos).orElse(null);
                    if (info == null || !info.exterior() || info.shared() || info.entryDoorWall()
                            || info.shaftAdjacent() || !info.roomIds().contains(host.id())
                            || blocked.contains(pos.x(), pos.z()) || RoomTemplatePlanner.nearDoor(otherDoors, pos.x(), pos.z())
                            || !outside.contains(pos.x() + dx, pos.z() + dz)
                            || !host.cells().contains(pos.x() - dx, pos.z() - dz)
                            || host.reservedCells().contains(pos.x() - dx, pos.z() - dz)) return false;
                    for (int side : new int[]{-1, 1}) {
                        var shoulder = shell.wallAt(pos.offset(side * dz, 0, side * dx)).orElse(null);
                        if (shoulder == null || !shoulder.roomIds().contains(host.id())) return false;
                    }
                    for (int h = 0; h <= 2; h++) {
                        var center = world.get(site.toLocal(pos.x(), pos.y() + h, pos.z()));
                        if (center == null || !center.owner().equals("wall")) return false;
                        if (h == 0) continue;
                        for (int side : new int[]{-1, 1}) {
                            if (world.get(site.toLocal(pos.x() + side * dx, pos.y() + h,
                                    pos.z() + side * dz)) != null) return false;
                        }
                    }
                    return true;
                };
                if (!legal.test(wall)) continue;
                var layout = DoorVariantPlanner.planDoor(wall, facing, DoorKind.ROOM, seed, shell,
                        (info, pos) -> legal.test(pos), p -> host.cells().contains(p.x(), p.z()),
                        p -> outside.contains(p.x(), p.z()), new HashSet<>(), Set.of(), catalog);
                return Optional.of(new DoorSite(host, wall, facing, layout, site.floorY(), "door.shack_work"));
            }
        }
        return Optional.empty();
    }
}
