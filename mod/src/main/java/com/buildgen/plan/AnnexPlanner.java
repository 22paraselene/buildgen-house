package com.buildgen.plan;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.BuildingRules;
import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.seed.SeedResolver;
import com.buildgen.style.StylePack;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.Direction;

/** Commit the last ground annex from room geometry, without rendering the host. */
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
            List<UpperFloorPlan> upperFloors,
            long seed,
            StylePack style,
            BuildingConfig config, List<DoorSite> upperDoors) {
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
        List<ShackComponent.FurniturePiece> pieces = ShackComponent.pieces(
                style, config.rules().shackFurniture());
        if (pieces.isEmpty()) {
            if (rule.required()) {
                throw new PlanValidationException("annex", "required shack has no furniture templates");
            }
            return ground;
        }
        int floorY = ground.floor().floorY();
        ShackFurniturePacker.Site site = new ShackFurniturePacker.Site(
                ground, groundShell, upperFloors.stream().findFirst(), floorY, config.rules().shackMode() == BuildingRules.ShackMode.CORE);
        var chimney=ChimneyComponent.reserve(ground,groundShell,groundDoors,upperFloors,config,style,seed,upperDoors);
        Optional<ShackPlan> selected = ShackFurniturePacker.plan(site, pieces,chimney,
                config.rules().shackSize() == BuildingRules.ShackSize.COMPACT
                        ? ShackFurniturePacker.Policy.COMPACT : ShackFurniturePacker.Policy.STANDARD);
        if (selected.isEmpty()) {
            if (rule.required()) {
                throw new PlanValidationException("annex", "required shack has no legal site");
            }
            return ground;
        }
        ShackPlan shack = selected.get();
        RectInt rectangle = shack.rectangle();
        RoomPlan room=room(config.rules().shackStructure(),shack);
        CellSet posts=room.cornerPostCells();
        Optional<DoorSite> door = config.rules().workDoor() && ComponentRuleResolver.resolve(config, DoorComponent.ID, 1).enabled()
                ? workDoor(site, null, shack, posts.union(chimney), HouseBlockPlanner.doorCatalog(config, style),groundDoors.doorWallCells())
                : Optional.empty();
        Optional<DoorSite> exteriorDoor = config.rules().shackExteriorDoor()
                && ComponentRuleResolver.resolve(config, DoorComponent.ID, 1).enabled()
                ? exteriorDoor(site, shack, room, posts, door) : Optional.empty();
        AnnexPlan annex = new AnnexPlan(room, rectangle, shack.roofMain(),
                shack.eaveLip(), shack, door, exteriorDoor);
        return ground.withAnnex(annex);
    }

    private static RoomPlan room(String structure,ShackPlan shack){
        var rectangle=shack.rectangle();
        CellSet posts = CellSet.of();
        for (CellSet.Cell post : shack.posts()) {
            posts = posts.union(CellSet.of(new RectInt(post.x(), post.x() + 1,
                    post.z(), post.z() + 1)));
        }
        return new RoomPlan(
                structure,
                new RoomSpec(RoomType.SHACK, rectangle.width(), rectangle.height()),
                false,
                shack.floor(),
                shack.reserved(),
                Set.of(),
                posts,
                Set.of(),
                RoomCeilingPlan.of(shack.floor()),
                structure,
                0,
                new com.buildgen.config.RoomStructureRef("rectangle",
                        structure));
    }

    record Finished(AnnexPlan annex,HouseBlockPlanner.PlannedBlocks blocks){}
    /** Resolve shared columns against the one real host pass. Keep the rectangle, door sites and equipment fixed. */
    static Finished finish(AnnexPlan annex,HouseBlockPlanner.PlannedBlocks blocks,String profile){
        var plan=annex.shack();var main=CellSet.builder();var lip=CellSet.builder();var solid=CellSet.builder();
        var covered=CellSet.builder();var bearing=CellSet.builder();
        String prefix="component."+profile+".";
        var bounds=annex.rectangle().expand(1);
        for(var b:blocks.intents()){
            String owner=b.owner();int y=b.pos().y();
            if(y<0 || owner.startsWith(ShackComponent.OWNER+".") || owner.startsWith(prefix)
                    || owner.equals("door.shack_work") || owner.equals("door."+profile+"_external"))continue;
            int x=b.pos().right(),z=b.pos().forward()-HouseBlockPlanner.FORWARD_OFFSET;
            if(!bounds.contains(x,z))continue;
            boolean pierces=y>=5 && (owner.startsWith("component.chimney") || owner.startsWith("corner.post.upper")
                    || owner.startsWith("floor.upper") || owner.startsWith("component.stair_rooms") || y>=6 && owner.equals("wall"));
            var column=new RectInt(x,x+1,z,z+1);
            if (y >= 5 && !BlockSpec.AIR.equals(b.state())) {
                if (y == 5 || owner.startsWith("floor.upper") || owner.startsWith("roof.")
                        || owner.startsWith("ceiling.")) covered.add(column);
                if (y == 5 && (owner.equals("wall") || owner.startsWith("corner.post")
                        || owner.startsWith("ceiling.") || owner.startsWith("floor.")
                        || owner.startsWith("roof.") || owner.startsWith("component.support_posts"))) bearing.add(column);
            }
            if(y<5 && !owner.startsWith("roof") && !owner.equals("porch") && !owner.equals("component.exterior_wall_light")
                    && !(owner.equals("wall") && b.state().id().endsWith("_stairs")))solid.add(column);
            if(pierces || y==5 && !owner.startsWith("component.support_posts"))main.add(column);
            if(pierces || y==4 || y>4 && owner.startsWith("door."))lip.add(column);
        }
        var floor=plan.floor().difference(solid.build());
        if(!plan.reserved().difference(floor).isEmpty()){
            var clash=plan.reserved().difference(floor);
            throw new PlanValidationException("annex","Equipment blocked: "+blocks.intents().stream().filter(b->b.pos().y()<5 && clash.contains(b.pos().right(),b.pos().forward()-HouseBlockPlanner.FORWARD_OFFSET)).map(BlockIntent::owner).distinct().toList());
        }
        var posts=plan.posts().stream().filter(c->floor.contains(c.x(),c.z())).toList();
        var roof=plan.roofMain().difference(main.build());var edge=plan.eaveLip().difference(lip.build());
        if (!ShackPlan.supported(roof, annex.room().cornerPostCells().intersection(floor), bearing.build()))
            throw new PlanValidationException("annex", "Missing or unsupported canopy after host clearance");
        if (!plan.bodies().difference(roof).difference(covered.build()).isEmpty())
            throw new PlanValidationException("annex", "Uncovered equipment after host clearance");
        var trimmed=new ShackPlan(plan.entranceSide(),plan.outward(),plan.along(),plan.floorY(),plan.rectangle(),
                plan.placements(),floor,plan.bodies(),plan.clearances(),plan.reserved(),posts,roof,edge);
        var finalRoom=floor.equals(plan.floor())?annex.room():room(annex.room().id(),trimmed);
        var exterior=annex.exteriorDoor().map(d->new DoorSite(finalRoom,d.wallCell(),d.facing(),d.layout(),d.floorY(),d.owner()));
        var finished=new AnnexPlan(finalRoom,annex.rectangle(),roof,edge,trimmed,annex.workDoor(),exterior);
        ShackComponent.remember(trimmed,finalRoom);
        var result=blocks.intents().stream().filter(b->{
            int x=b.pos().right(),z=b.pos().forward()-HouseBlockPlanner.FORWARD_OFFSET;
            if(b.owner().equals(prefix+"structure"))return floor.contains(x,z);
            if(!b.owner().equals(prefix+"roof"))return true;
            return (b.pos().y()==5?roof:edge).contains(x,z);
        }).toList();
        return new Finished(finished,new HouseBlockPlanner.PlannedBlocks(result,blocks.groundDoors()));
    }

    private record ExteriorCandidate(GridPos wall, Direction facing, int score) {
    }

    /** A single outward door on the selected annex wall, independent of the host door graph. */
    static Optional<DoorSite> exteriorDoor(ShackFurniturePacker.Site site,
            ShackPlan shack, RoomPlan room, CellSet posts, Optional<DoorSite> workDoor) {
        RectInt rectangle = shack.rectangle();
        BoundaryEdge entrance = site.ground().entranceAnchor();
        List<ExteriorCandidate> candidates = new ArrayList<>();
        // Trailing AIR clearance is walkable by contract. A door may share it,
        // but the body check below still prevents displacing any solid fixture.
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            int fixed = facing.getStepX() > 0 ? rectangle.x1() - 1
                    : facing.getStepX() < 0 ? rectangle.x0()
                    : facing.getStepZ() > 0 ? rectangle.z1() - 1 : rectangle.z0();
            int start = facing.getAxis() == Direction.Axis.X ? rectangle.z0() + 1 : rectangle.x0() + 1;
            int end = facing.getAxis() == Direction.Axis.X ? rectangle.z1() - 1 : rectangle.x1() - 1;
            for (int along = start; along < end; along++) {
                int x = facing.getAxis() == Direction.Axis.X ? fixed : along;
                int z = facing.getAxis() == Direction.Axis.X ? along : fixed;
                GridPos wall = new GridPos(x, site.floorY(), z);
                GridPos inside = wall.offset(-facing.getStepX(), 0, -facing.getStepZ());
                GridPos outside = wall.offset(facing.getStepX(), 0, facing.getStepZ());
                if (!shack.floor().contains(x, z) || !shack.floor().contains(inside.x(), inside.z())
                        || shack.bodies().contains(x, z)
                        || shack.bodies().contains(inside.x(), inside.z())
                        || posts.contains(x, z) || posts.contains(inside.x(), inside.z())
                        || site.ground().entryLanding().contains(outside.x(), outside.z())
                        || !HouseGenerator.SITE.contains(outside.x(), outside.z())
                        || workDoor.map(DoorSite::wallCell).filter(wall::equals).isPresent()) {
                    continue;
                }
                if (site.groundShell().structuralCells().contains(outside.x(), outside.z())) {
                    continue;
                }
                int score = Math.max(Math.abs(x - entrance.x()), Math.abs(z - entrance.z()));
                candidates.add(new ExteriorCandidate(wall, facing, score));
            }
        }
        candidates.sort(Comparator.comparingInt(ExteriorCandidate::score)
                .thenComparingInt(c -> c.wall().x()).thenComparingInt(c -> c.wall().z())
                .thenComparingInt(c -> c.facing().ordinal()));
        if (candidates.isEmpty()) {
            return Optional.empty();
        }
        ExteriorCandidate selected = candidates.getFirst();
        DoorVariantPlanner.Layout layout = new DoorVariantPlanner.Layout(DoorProfile.ROOM_SINGLE,
                List.of(new DoorVariantPlanner.Leaf(selected.wall(), false)));
        return Optional.of(new DoorSite(room, selected.wall(), selected.facing(), layout,
                site.floorY(), "door." + room.configRoomId() + "_external"));
    }

    /** The annex remains outside the required door graph. Both approaches must already
     * exist, and no committed fixture may be displaced to open this door. */
    static Optional<DoorSite> workDoor(ShackFurniturePacker.Site site, ComponentWorld world,
            ShackPlan shack, CellSet posts, DoorVariantPlanner.Catalog catalog) {
        return workDoor(site,world,shack,posts,catalog,world.doorColumns(site.floorY(),site.floorY()+site.ground().program().storeyHeight()));
    }

    private static Optional<DoorSite> workDoor(ShackFurniturePacker.Site site, ComponentWorld world,
            ShackPlan shack, CellSet posts, DoorVariantPlanner.Catalog catalog,CellSet otherDoors) {
        var ground = site.ground();
        var floor = ground.floor();
        var shell = site.groundShell();
        CellSet outside = shack.floor().difference(shack.reserved()).difference(posts);
        CellSet blocked = floor.protectedCells().union(HouseBlockPlanner.plannedCornerPosts(floor));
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
                    if(world==null)return true;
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
