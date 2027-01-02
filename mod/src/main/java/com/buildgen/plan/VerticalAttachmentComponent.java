package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.geom.RectInt;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;

/** Attaches committed vertical sites using the same profile renderer as ordinary components. */
final class VerticalAttachmentComponent extends ProfiledHouseComponent {
    static final String ID = "vertical_attachment";
    // Only these per-column contact tokens may replace their supporting roof surface.
    private static final String ROOF_FOOT = "Fabcdh";

    private static boolean crownGlyph(char glyph) {
        return "RCIKnewsw".indexOf(glyph) >= 0;
    }

    @Override public String id() { return ID; }
    @Override public Phase phase() { return Phase.AFTER_OPENINGS; }

    @Override protected ComponentProfile profile(ComponentContext context) {
        return context.style().component(context.ground().towers().config().wall());
    }

    @Override protected ComponentProfile profileFor(ComponentContext context, ComponentPlacement placement) {
        return context.style().component(placement.profileVariant());
    }

    @Override protected String ownerFor(ComponentPlacement placement) { return placement.owner(); }

    @Override protected List<RenderTask> planRenders(ComponentContext context, ComponentSetting ignored, ComponentWorld world) {
        TowerPlan plan = context.ground().towers();
        if (plan == null) return List.of();
        RoofSurfaceIndex allSurfaces = context.roofSurfaces();
        var tasks = new ArrayList<RenderTask>();
        int number = 0;
        for (var site : plan.sites()) {
            RoomPlan host = context.ground().floor().rooms().stream().filter(room -> room.configRoomId().equals(site.host()))
                    .findFirst().orElseThrow();
            boolean roof = site.kind() == TowerPlan.Kind.ROOF;
            String profileId = switch (site.kind()) {
                case WALL -> plan.config().wall();
                case ROOF -> plan.config().roof();
                case FLANK -> plan.config().flank();
            };
            String owner = "component." + ID + "." + site.kind().name().toLowerCase(java.util.Locale.ROOT) + "." + number++;
            RectInt body = site.frame();
            RectInt r = site.crownBounds();
            int x = body.x0() + 1, z = body.z0() + 1;
            Direction inward = Orientation.directionOf(site.outside()).getOpposite();
            if (site.kind() == TowerPlan.Kind.WALL) inward = inward.getOpposite();
            int min = context.floorY();
            int top = min + (site.kind() == TowerPlan.Kind.FLANK ? plan.config().flankTop() : plan.config().wallTop());
            int roofMin = min, datum = min;
            if (roof) {
                roofMin = Integer.MAX_VALUE;
                for (int sx = body.x0(); sx < body.x1(); sx++) for (int sz = body.z0(); sz < body.z1(); sz++) {
                    int y = context.roofSurfaces().surfaceY(sx, sz).orElseThrow(() -> TowerPlan.fail("roof tower has an unsupported column"));
                    roofMin = Math.min(roofMin, y);
                    datum = Math.max(datum, y);
                }
            }
            int floor = roof ? roofMin : min;
            int ceiling = roof ? datum + 1 : top + 1;
            var placement = new ComponentPlacement(host, x, z, inward, inward.getCounterClockWise(),
                    inward.getOpposite(), r.width(), List.of(new ComponentPlacement.StoreySpan(ComponentProfile.Anchor.STOREY_1,
                            floor, ceiling)), false, profileId, owner);
            ComponentContext renderContext = context;
            if (roof) {
                var surfaces = new java.util.HashMap<RoofPlan.Column, Integer>();
                for (int sx = body.x0(); sx < body.x1(); sx++) for (int sz = body.z0(); sz < body.z1(); sz++) {
                    int y = context.roofSurfaces().surfaceY(sx, sz).orElseThrow();
                    surfaces.put(new RoofPlan.Column(sx, sz), y);
                }
                renderContext = context.withRoofY(datum).withRoofSurfaces(new RoofSurfaceIndex(surfaces));
            }
            var profile = profileFor(renderContext, placement);
            var variant = profile.widthVariant(r.width());
            if (variant == null || ComponentProfileRenderer.hasAbortingToken(variant.sections(), new TokenStateResolver(renderContext, profile))) {
                throw TowerPlan.fail("template '" + profileId + "' has no available tower variant");
            }
            tasks.add(new RenderTask(placement, renderContext, (cell, y, glyph) -> {
                if (glyph == '.' || profile.actionAt(glyph).kind() == ComponentProfile.TokenKind.NONE) return false;
                BlockIntent claim = world.get(context.toLocal(cell[0], y, cell[1]));
                if (profile.actionAt(glyph).kind() == ComponentProfile.TokenKind.AIR) {
                    if (site.kind() != TowerPlan.Kind.WALL || y < min + 1 || y > min + 2
                            || !(site.entranceCell(1).contains(cell[0], cell[1])
                                    || site.entranceCell(2).contains(cell[0], cell[1]))) {
                        throw TowerPlan.fail("tower doorway extends beyond the reserved host threshold");
                    }
                    if (claim != null && !claim.state().equals(BlockSpec.AIR) && !claim.owner().equals("wall")) {
                        throw TowerPlan.fail("tower doorway conflicts with " + claim.owner());
                    }
                    return true;
                }
                boolean crown = crownGlyph(glyph);
                if (!r.contains(cell[0], cell[1]) || !crown && !body.contains(cell[0], cell[1])) {
                    throw TowerPlan.fail("tower template exceeds 3×3 body or 5×5 crown at "
                            + new GridPos(cell[0], y, cell[1]));
                }
                var surface = allSurfaces.surfaceY(cell[0], cell[1]);
                boolean foot = roof && ROOF_FOOT.indexOf(glyph) >= 0;
                if (crown || roof) {
                    if (surface.isEmpty()) {
                        if (roof && (!crown || body.contains(cell[0], cell[1]))) {
                            throw TowerPlan.fail("roof tower has an unsupported column at " + new GridPos(cell[0], y, cell[1]));
                        }
                    } else {
                        int surfaceY = surface.getAsInt();
                        if (y < surfaceY || y == surfaceY && !crown && !foot) return false;
                    }
                }
                boolean replaceRoofAtSurface = (crown || foot) && surface.isPresent() && y == surface.getAsInt();
                if (claim != null && !claim.state().equals(BlockSpec.AIR)
                        && !(replaceRoofAtSurface && claim.owner().equals("roof"))) {
                    throw TowerPlan.fail("tower conflicts with " + claim.owner() + " at " + new GridPos(cell[0], y, cell[1])
                            + " (roof surface " + surface + ")");
                }
                return true;
            }));
        }
        return List.copyOf(tasks);
    }

    static void validate(ComponentContext context, List<BlockIntent> out) {
        if (context.ground().towers() == null) return;
        String prefix = "component." + ID + ".";
        var world = ComponentWorld.of(out, context.floorY());
        int mainTop = Integer.MIN_VALUE, flankTop = Integer.MIN_VALUE;
        for (int i = 0; i < context.ground().towers().sites().size(); i++) {
            var site = context.ground().towers().sites().get(i);
            String owner = prefix + site.kind().name().toLowerCase(java.util.Locale.ROOT) + "." + i;
            var writes = out.stream().filter(block -> block.owner().equals(owner)).toList();
            if (writes.isEmpty()) throw TowerPlan.fail("template wrote no blocks for " + site.kind());
            int highest = writes.stream().mapToInt(block -> block.pos().y()).max().orElseThrow();
            if (site.kind() == TowerPlan.Kind.FLANK) flankTop = Math.max(flankTop, highest); else mainTop = highest;
            if (site.kind() != TowerPlan.Kind.FLANK && writes.stream().noneMatch(block -> block.state().properties().containsKey("attachment"))) {
                throw TowerPlan.fail("main tower template produced no attached bell");
            }
            for (BlockIntent bell : writes) if (bell.state().properties().containsKey("attachment")) {
                LocalPos p = bell.pos();
                boolean suspended = "ceiling".equals(bell.state().properties().get("attachment"));
                BlockIntent support = world.get(new LocalPos(p.right(), p.y() + (suspended ? 1 : -1), p.forward()));
                if (support == null || support.state().equals(BlockSpec.AIR)) throw TowerPlan.fail("bell has no support");
            }
            var ladders = writes.stream().filter(block -> block.state().id().equals(context.materials().ladder().id())).toList();
            if (site.kind() == TowerPlan.Kind.ROOF && !ladders.isEmpty()) throw TowerPlan.fail("roof attachment must not place a ladder");
            if (site.kind() == TowerPlan.Kind.WALL) {
                if (ladders.isEmpty()) throw TowerPlan.fail("wall attachment requires a ladder");
                var shaft = ladders.stream().map(BlockIntent::pos).sorted(java.util.Comparator.comparingInt(LocalPos::y)).toList();
                String expectedFacing = context.orientation().toWorldDirection(Orientation.directionOf(site.outside()).getOpposite())
                        .getSerializedName();
                if (shaft.getFirst().y() != 1) throw TowerPlan.fail("wall tower ladder must start above the floor");
                for (int step = 0; step < shaft.size(); step++) {
                    LocalPos pos = shaft.get(step);
                    if (pos.y() != step + 1 || pos.right() != shaft.getFirst().right() || pos.forward() != shaft.getFirst().forward()) {
                        throw TowerPlan.fail("wall tower ladder must be continuous and aligned at " + pos);
                    }
                    var actual = world.get(pos);
                    if (actual == null || !expectedFacing.equals(actual.state().properties().get("facing"))) {
                        throw TowerPlan.fail("wall tower ladder must face the room doorway");
                    }
                    BlockIntent back = world.get(new LocalPos(pos.right() + site.outside().dx(), pos.y(), pos.forward() + site.outside().dz()));
                    if (back == null || back.state().equals(BlockSpec.AIR)) throw TowerPlan.fail("wall tower ladder has no exterior backing");
                }
                for (int depth = 1; depth <= 3; depth++) {
                    RectInt cell = site.entranceCell(depth);
                    for (int y : List.of(1, 2)) {
                        var found = world.get(context.toLocal(cell.x0(), context.floorY() + y, cell.z0()));
                        if (found != null && !found.state().equals(BlockSpec.AIR)) {
                            throw TowerPlan.fail("wall tower doorway is blocked at " + new GridPos(cell.x0(), y, cell.z0()));
                        }
                    }
                }
            }
        }
        if (mainTop <= flankTop) throw TowerPlan.fail("flank roof must stay below the actual main tower crown");
    }
}
