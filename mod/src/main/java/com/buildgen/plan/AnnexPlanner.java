package com.buildgen.plan;

import com.buildgen.config.BuildingConfig;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.seed.SeedResolver;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.StylePack;
import java.util.ArrayList;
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
        StableRandom random = new StableRandom(SeedResolver.derive(seed,
                "components." + ShackComponent.ID));
        if (!ComponentRuleResolver.roll(rule.chance(), random)) {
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
        // The standalone blacksmith opts into corner nesting; legacy houses
        // keep their existing rectangle ordering.
        ShackFurniturePacker.Site site = new ShackFurniturePacker.Site(
                ground, groundShell, upper, floorY, "blacksmith".equals(config.id()));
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
        AnnexPlan annex = new AnnexPlan(room, rectangle, shack.roofMain(),
                shack.eaveLip(), shack);
        ShackComponent.remember(shack, room);
        return ground.withAnnex(annex);
    }
}
