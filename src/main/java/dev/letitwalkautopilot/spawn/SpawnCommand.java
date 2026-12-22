package dev.letitwalkautopilot.spawn;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.letitwalkautopilot.blockentity.AutopilotBlockEntity;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.Arrays;
import java.util.Locale;

/**
 * {@code /autopilot spawn <schematic> [<pos>] [<behavior>]} (operators only): spawns a wild mech from the schematics
 * folder right away, for testing fights. Without a position it lands in front of whoever runs it. The behavior
 * replaces the one in the file name.
 */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID)
public final class SpawnCommand {
    private static final String[] BEHAVIORS = Arrays.stream(AutopilotBlockEntity.BEHAVIOR_NAMES)
            .map(n -> n.toLowerCase(Locale.ROOT)).toArray(String[]::new);

    private SpawnCommand() {
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> dispatcher = event.getDispatcher();
        dispatcher.register(Commands.literal("autopilot")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("spawn")
                        .then(Commands.argument("schematic", StringArgumentType.word())
                                .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(MechSpawner.schematicNames(), builder))
                                .executes(ctx -> spawn(ctx, null, -1))
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .executes(ctx -> spawn(ctx, BlockPosArgument.getLoadedBlockPos(ctx, "pos"), -1))
                                        .then(Commands.argument("behavior", StringArgumentType.word())
                                                .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(BEHAVIORS, builder))
                                                .executes(ctx -> spawn(ctx, BlockPosArgument.getLoadedBlockPos(ctx, "pos"),
                                                        behavior(StringArgumentType.getString(ctx, "behavior")))))))));
    }

    private static int behavior(String name) throws CommandSyntaxException {
        for (int i = 0; i < BEHAVIORS.length; i++) {
            if (BEHAVIORS[i].equalsIgnoreCase(name)) {
                return i;
            }
        }
        throw new SimpleCommandExceptionType(Component.literal("Unknown behavior " + name + " (use one of "
                + String.join(", ", BEHAVIORS) + ")")).create();
    }

    private static int spawn(CommandContext<CommandSourceStack> ctx, @Nullable BlockPos at, int behavior)
            throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        String name = StringArgumentType.getString(ctx, "schematic");
        String error;
        try {
            error = MechSpawner.spawnNamed(source.getLevel(), name, at, source.getPosition(), source.getRotation().y,
                    behavior);
        } catch (IOException | RuntimeException e) {
            LetItWalkAutopilot.LOGGER.warn("Could not spawn mech {}", name, e);
            error = "Could not spawn " + name + ": " + e.getMessage();
        }
        if (error != null) {
            throw new SimpleCommandExceptionType(Component.literal(error)).create();
        }
        source.sendSuccess(() -> Component.literal("Spawned a wild " + name), true);
        return 1;
    }
}
