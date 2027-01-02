package com.buildgen.command;

import com.buildgen.plan.BlockIntentCompiler;
import com.buildgen.plan.BuildingBlueprintRegistry;
import com.buildgen.config.ConfigLoader;
import com.buildgen.plan.GenerationContext;
import com.buildgen.plan.GenerationRuntime;
import com.buildgen.plan.GridPos;
import com.buildgen.plan.HouseGenerator;
import com.buildgen.plan.HousePlan;
import com.buildgen.plan.PlanValidationException;
import com.buildgen.plan.WorldEntityIntent;
import com.buildgen.plan.WorldIntent;
import com.buildgen.seed.SeedResolver;
import com.buildgen.style.StyleRegistry;
import com.buildgen.world.HousePlacer;
import com.buildgen.world.MinecraftBlockCatalog;
import com.buildgen.world.MinecraftLightEmission;
import com.buildgen.world.PlacementResult;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.List;
import java.util.OptionalLong;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Registers and executes {@code /buildgen generate <building> [style] [seed] [spawnMobs]}.
 *
 * <p>The building id is the configuration identity (it selects the structure
 * blueprint, its content package and its default style); the optional style id
 * overrides the material package for this build. Both block-only (default /
 * {@code false}) and entity-spawning ({@code true}) modes are supported, with or
 * without specifying {@code style} or {@code seed}.</p>
 */
public final class BuildGenCommand {
    private static final Logger LOGGER = LoggerFactory.getLogger(BuildGenCommand.class);

    private BuildGenCommand() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("buildgen")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("generate")
                        .then(Commands.argument("building", StringArgumentType.word())
                                .suggests((context, builder) -> SharedSuggestionProvider.suggest(
                                        BuildingBlueprintRegistry.blueprintIds(), builder))
                                .executes(context -> execute(context, null, OptionalLong.empty(), false))
                                .then(Commands.literal("true")
                                        .executes(context -> execute(context, null, OptionalLong.empty(), true)))
                                .then(Commands.literal("false")
                                        .executes(context -> execute(context, null, OptionalLong.empty(), false)))
                                .then(Commands.argument("style", StringArgumentType.word())
                                        .suggests((context, builder) -> SharedSuggestionProvider.suggest(
                                                StyleRegistry.ids(), builder))
                                        .executes(context -> execute(
                                                context,
                                                StringArgumentType.getString(context, "style"),
                                                OptionalLong.empty(),
                                                false))
                                        .then(Commands.argument("spawnMobs", BoolArgumentType.bool())
                                                .executes(context -> execute(
                                                        context,
                                                        StringArgumentType.getString(context, "style"),
                                                        OptionalLong.empty(),
                                                        BoolArgumentType.getBool(context, "spawnMobs"))))
                                        .then(Commands.argument("seed", LongArgumentType.longArg())
                                                .executes(context -> execute(
                                                        context,
                                                        StringArgumentType.getString(
                                                                context, "style"),
                                                        OptionalLong.of(LongArgumentType.getLong(
                                                                context, "seed")),
                                                        false))
                                                .then(Commands.argument("spawnMobs", BoolArgumentType.bool())
                                                        .executes(context -> execute(
                                                                context,
                                                                StringArgumentType.getString(
                                                                        context, "style"),
                                                                OptionalLong.of(LongArgumentType.getLong(
                                                                        context, "seed")),
                                                                BoolArgumentType.getBool(
                                                                        context, "spawnMobs")))))))));
    }

    private static int execute(
            CommandContext<CommandSourceStack> context,
            String requestedStyleId,
            OptionalLong requestedSeed,
            boolean spawnMobs) {
        CommandSourceStack source = context.getSource();
        ServerPlayer player;
        try {
            player = source.getPlayerOrException();
        } catch (CommandSyntaxException e) {
            source.sendFailure(Component.literal("该命令必须由玩家执行"));
            return 0;
        }

        ResolvedArgs args = resolveStyleAndSeed(requestedStyleId, requestedSeed);
        String buildingId = StringArgumentType.getString(context, "building");
        BuildTarget target;
        try {
            target = BuildTarget.resolve(buildingId, args.styleId());
        } catch (IllegalArgumentException failure) {
            source.sendFailure(Component.literal(failure.getMessage()));
            return 0;
        }

        Direction facing = player.getDirection();
        if (!facing.getAxis().isHorizontal()) {
            source.sendFailure(Component.literal("无法确定水平朝向: " + facing));
            return 0;
        }
        BlockPos playerPos = player.blockPosition();
        GridPos origin = originFor(playerPos);
        ServerLevel level = player.serverLevel();
        if ((long) origin.y() + target.config().storeyHeight() >= level.getMaxBuildHeight()) {
            source.sendFailure(Component.literal("当前位置到世界上限的空间不足以容纳首层及屋顶"));
            return 0;
        }
        long seed = SeedResolver.resolve(args.seed());
        GenerationContext generation = new GenerationContext(
                target.blueprintId(), target.categoryId(), target.styleId(), seed, origin,
                facing, target.style());

        HousePlan plan;
        try {
            GenerationRuntime runtime = new GenerationRuntime(
                    MinecraftBlockCatalog.INSTANCE, ConfigLoader.loadBundledStateMappings(),
                    ConfigLoader.loadBundledColors());
            plan = HouseGenerator.generate(
                    generation, MinecraftLightEmission.RESOLVER, runtime);
        } catch (RuntimeException e) {
            LOGGER.error("BuildGen planning failed", e);
            source.sendFailure(Component.literal("规划阶段失败: " + e.getMessage()));
            return 0;
        }

        List<WorldIntent> intents;
        List<WorldEntityIntent> entities;
        try {
            intents = BlockIntentCompiler.compile(plan, generation);
            entities = spawnMobs ? BlockIntentCompiler.compileEntities(plan, generation) : List.of();
        } catch (PlanValidationException e) {
            source.sendFailure(Component.literal("校验阶段失败[" + e.stage() + "]: " + e.getMessage()));
            return 0;
        } catch (RuntimeException e) {
            LOGGER.error("BuildGen compile failed", e);
            source.sendFailure(Component.literal("校验阶段异常: " + e.getMessage()));
            return 0;
        }

        PlacementResult result;
        try {
            result = spawnMobs
                    ? HousePlacer.place(level, intents, entities, target.styleId())
                    : HousePlacer.place(level, intents);
        } catch (RuntimeException e) {
            LOGGER.error("BuildGen placement failed", e);
            source.sendFailure(Component.literal("放置阶段异常: " + e.getMessage()));
            return 0;
        }
        if (!result.success()) {
            source.sendFailure(Component.literal("放置阶段失败: " + result.message()));
            return 0;
        }

        String message = successMessage(target.blueprintId(), target.categoryId(),
                target.styleId(), seed, result.placed(), origin, plan, result.entitiesPlaced());
        source.sendSuccess(() -> Component.literal(message), false);
        return 1;
    }

    record ResolvedArgs(String styleId, OptionalLong seed) {
    }

    /**
     * Allows omitting {@code style} when passing an explicit numeric seed
     * ({@code /buildgen generate <building> <seed> [true|false]}).
     */
    static ResolvedArgs resolveStyleAndSeed(String requestedStyleId, OptionalLong requestedSeed) {
        if (requestedSeed.isEmpty() && requestedStyleId != null && StyleRegistry.find(requestedStyleId).isEmpty()) {
            try {
                return new ResolvedArgs(null, OptionalLong.of(Long.parseLong(requestedStyleId)));
            } catch (NumberFormatException ignored) {
                // Not a numeric seed; let BuildTarget report unknown style.
            }
        }
        return new ResolvedArgs(requestedStyleId, requestedSeed);
    }

    /** 命令以玩家脚下的方块为地板原点；脚所在的格子是地板上方的通行空间。 */
    static GridPos originFor(BlockPos playerPos) {
        return new GridPos(playerPos.getX(), playerPos.getY() - 1, playerPos.getZ());
    }

    /**
     * Single source for the success feedback: the resolved seed must be readable
     * from the text so a random build can be reproduced with an explicit seed.
     */
    static String successMessage(
            String buildingId, String categoryId, String styleId, long seed, int placed,
            GridPos origin, HousePlan plan) {
        return successMessage(buildingId, categoryId, styleId, seed, placed, origin, plan, 0);
    }

    static String successMessage(
            String buildingId, String categoryId, String styleId, long seed, int placed,
            GridPos origin, HousePlan plan, int entitiesPlaced) {
        java.util.List<String> extra = new java.util.ArrayList<>(plan.notes());
        if (entitiesPlaced > 0) {
            extra.add("生物=" + entitiesPlaced);
        }
        String notes = extra.isEmpty() ? "" : "（" + String.join("；", extra) + "）";
        return "已生成 " + buildingId + "（" + categoryId + "/" + styleId + "）"
                + "，种子=" + seed
                + "，方块=" + placed
                + "，原点=" + origin.x() + "," + origin.y() + "," + origin.z()
                + "，层数=" + plan.floors()
                + notes;
    }
}
