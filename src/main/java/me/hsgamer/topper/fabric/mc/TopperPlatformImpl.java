package me.hsgamer.topper.fabric.mc;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import dev.faststats.FastStatsContext;
import dev.faststats.data.Metric;
import dev.faststats.fabric.FastStatsFabric;
import eu.pb4.placeholders.api.ParserContext;
import eu.pb4.placeholders.api.parsers.TagParser;
import me.hsgamer.hscore.common.CollectionUtils;
import me.hsgamer.topper.fabric.Permissions;
import me.hsgamer.topper.fabric.TopperFabric;
import me.hsgamer.topper.fabric.TopperPlatform;
import me.hsgamer.topper.fabric.hook.miniplaceholders.MiniPlaceholdersHook;
import me.hsgamer.topper.fabric.hook.textplaceholderapi.TextPlaceholderAPIHook;
import me.hsgamer.topper.fabric.provider.StatisticValueProvider;
import me.hsgamer.topper.fabric.template.FabricTopDisplayLine;
import me.hsgamer.topper.fabric.util.PermissionUtil;
import me.hsgamer.topper.fabric.util.ProfileUtil;
import me.hsgamer.topper.template.topplayernumber.holder.NumberTopHolder;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
//? if >= 26.4 {
import net.fabricmc.fabric.api.permission.v1.PermissionContext;
import net.fabricmc.fabric.api.permission.v1.PermissionPredicates;
//? }
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
//? if >= 26.4 {
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.commands.suggestions.SuggestionProviders;
//? }
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;

public class TopperPlatformImpl implements TopperPlatform {
    private static TopperPlatformImpl instance;

    private final List<Runnable> disableRunnables = new ArrayList<>();
    private TopperFabric mod;
    private MinecraftServer server;

    public TopperPlatformImpl() {
        instance = this;
    }

    public static TopperPlatformImpl getInstance() {
        return instance;
    }

    public MinecraftServer getServer() {
        return server;
    }

    @Override
    public void initialize(TopperFabric mod) {
        this.mod = mod;

        mod.getValueProviderManager().register(map -> {
            String statType = Optional.ofNullable(map.get("statistic-type")).map(Object::toString).orElse("minecraft:custom");
            List<String> statNames = CollectionUtils.createStringListFromObject(map.get("statistic"), true);
            return new StatisticValueProvider(statType, statNames).beforeApply(uuid -> {
                PlayerList playerManager = server.getPlayerList();
                return playerManager.getPlayer(uuid);
            });
        }, "statistic");

        disableRunnables.add(TextPlaceholderAPIHook.addHook(mod));
        if (MiniPlaceholdersHook.isAvailable()) {
            disableRunnables.add(MiniPlaceholdersHook.addHook(mod));
        }

        ServerLifecycleEvents.SERVER_STARTING.register(this::onServerStart);
        ServerLifecycleEvents.SERVER_STOPPING.register(this::onServerStop);
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> mod.onPlayerJoin(handler.getPlayer().getUUID()));
        CommandRegistrationCallback.EVENT.register(this::registerCommand);
    }

    private void onServerStart(MinecraftServer server) {
        this.server = server;
        mod.getTopTemplate().enable();

        FastStatsContext metrics = FastStatsFabric.builder(server, TopperFabric.MOD_ID)
                .token("314aeec477ff85ca7e547c506bebf24b")
                .metrics(factory -> factory.addMetric(Metric.number("holders", () -> mod.getTopTemplate().getTopManager().getHolderNames().size())).create())
                .build();
        metrics.ready();
        disableRunnables.add(metrics::shutdown);
    }

    private void onServerStop(MinecraftServer server) {
        disableRunnables.forEach(Runnable::run);
        disableRunnables.clear();
        mod.onServerStop();
        this.server = null;
    }

    @Override
    public String getPlayerName(UUID uuid) {
        ServerPlayer player = ProfileUtil.getPlayer(server, uuid);
        return player != null ? ProfileUtil.getName(player.getGameProfile()) : ProfileUtil.getOfflineName(server, uuid);
    }

    @Override
    public boolean hasPermission(UUID uuid, String permission) {
        return PermissionUtil.hasPermission(server, uuid, permission);
    }

    private void registerCommand(CommandDispatcher<CommandSourceStack> commandDispatcher, CommandBuildContext commandRegistryAccess, Commands.CommandSelection registrationEnvironment) {
        commandDispatcher.register(Commands.literal("gettop")
                //? if >= 26.4 {
                .requires(PermissionPredicates.custom(context -> hasPermission(context, 2, Permissions.GET_TOP_LINES), false))
                //? } else {
                //.requires(source -> PermissionUtil.hasPermissionLevel(source, 2) || PermissionUtil.hasPermission(source, Permissions.GET_TOP_LINES))
                //? }
                .then(
                        Commands.argument("holder", wordArgument()).suggests(holderSuggestions())
                                .executes(context -> sendTopLines(getString(context, "holder"), 1, 10, context))
                                .then(
                                        Commands.argument("i1", minOneArgument())
                                                .executes(context -> sendTopLines(getString(context, "holder"), 1, getInteger(context, "i1"), context))
                                                .then(Commands.argument("i2", minOneArgument())
                                                        .executes(context -> sendTopLines(getString(context, "holder"), getInteger(context, "i1"), getInteger(context, "i2"), context))
                                                )
                                )
                ));
        commandDispatcher.register(Commands.literal("reloadtop")
                //? if >= 26.4 {
                .requires(PermissionPredicates.custom(context -> hasPermission(context, 4, Permissions.RELOAD), false))
                //? } else {
                //.requires(source -> PermissionUtil.hasPermissionLevel(source, 4) || PermissionUtil.hasPermission(source, Permissions.RELOAD))
                //? }
                .executes(context -> {
                    mod.reloadTemplate();
                    sendMessage(context.getSource(), mod.getMessageConfig().getSuccess());
                    return Command.SINGLE_SUCCESS;
                })
        );
    }

    private SuggestionProvider<CommandSourceStack> holderSuggestions() {
        //? if >= 26.4 {
        return SuggestionProviders.serverOnly((server, context, builder) ->
                SuggestionContext.suggest(mod.getTopTemplate().getTopManager().getHolderNames(), builder));
        //? } else {
        //return (context, builder) -> {
        //    mod.getTopTemplate().getTopManager().getHolderNames().forEach(builder::suggest);
        //    return builder.buildFuture();
        //};
        //? }
    }

    //? if >= 26.4 {
    private static ArgumentType<String> wordArgument() {
        return StringArgument.word();
    }

    private static ArgumentType<Integer> minOneArgument() {
        return IntegerArgument.integer(1);
    }

    private static String getString(CommandContext<CommandSourceStack> context, String name) {
        return StringArgument.getString(context, name);
    }

    private static int getInteger(CommandContext<CommandSourceStack> context, String name) {
        return IntegerArgument.getInteger(context, name);
    }
    //? } else {
    //private static ArgumentType<String> wordArgument() {
    //    return StringArgumentType.word();
    //}
    //
    //private static ArgumentType<Integer> minOneArgument() {
    //    return IntegerArgumentType.integer(1);
    //}
    //
    //private static String getString(CommandContext<CommandSourceStack> context, String name) {
    //    return StringArgumentType.getString(context, name);
    //}
    //
    //private static int getInteger(CommandContext<CommandSourceStack> context, String name) {
    //    return IntegerArgumentType.getInteger(context, name);
    //}
    //? }

    //? if >= 26.4 {
    private boolean hasPermission(PermissionContext context, int level, String permission) {
        CommandSourceStack source = context.get(PermissionContext.COMMAND_SOURCE_STACK);
        return PermissionUtil.hasPermissionLevel(source, level) || PermissionUtil.hasPermission(source, permission);
    }
    //? }

    private int sendTopLines(String holderName, int fromIndex, int toIndex, CommandContext<CommandSourceStack> context) {
        Optional<NumberTopHolder> optional = mod.getTopTemplate().getTopManager().getHolder(holderName);
        if (optional.isEmpty()) {
            sendMessage(context.getSource(), mod.getMessageConfig().getTopHolderNotFound());
            return 0;
        }
        NumberTopHolder topHolder = optional.get();
        if (fromIndex > toIndex) {
            sendMessage(context.getSource(), mod.getMessageConfig().getIllegalFromToIndex());
            return 0;
        }
        FabricTopDisplayLine topDisplayLine = new FabricTopDisplayLine(topHolder);
        List<String> topList = IntStream.rangeClosed(fromIndex, toIndex).mapToObj(topDisplayLine::display).toList();
        if (topList.isEmpty()) {
            sendMessage(context.getSource(), mod.getMessageConfig().getTopEmpty());
        } else {
            topList.forEach(s -> sendMessage(context.getSource(), s));
        }
        return Command.SINGLE_SUCCESS;
    }

    private void sendMessage(CommandSourceStack serverCommandSource, String message) {
        String prefix = mod.getMessageConfig().getPrefix();
        //? if >= 26.1 {
        Component component = TagParser.QUICK_TEXT.parseComponent(prefix + message, ParserContext.of());
        //? } else {
        //Component component = TagParser.QUICK_TEXT.parseText(prefix + message, ParserContext.of());
        //? }
        serverCommandSource.sendSystemMessage(component);
    }
}
