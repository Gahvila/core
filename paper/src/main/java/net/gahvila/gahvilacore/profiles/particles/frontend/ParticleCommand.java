package net.gahvila.gahvilacore.profiles.particles.frontend;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.profiles.particles.backend.ParticleManager;
import net.gahvila.gahvilacore.profiles.particles.frontend.dialogmenu.ParticleMainDialog;
import net.gahvila.gahvilacore.profiles.particles.frontend.dialogmenu.ParticleTypeDialog;
import net.gahvila.gahvilacore.particles.ParticleUiSpec;
import org.bukkit.entity.Player;

import java.util.List;

public class ParticleCommand {

    private final ParticleMainDialog particleMainDialog;
    private final ParticleTypeDialog particleTypeDialog;
    private final ParticleManager particleManager;

    public ParticleCommand(ParticleMainDialog particleMainDialog, ParticleTypeDialog particleTypeDialog, ParticleManager particleManager) {
        this.particleMainDialog = particleMainDialog;
        this.particleTypeDialog = particleTypeDialog;
        this.particleManager = particleManager;
    }

    public void registerCommands(GahvilaCore plugin) {
        plugin.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, commands -> {
            LiteralCommandNode<CommandSourceStack> node = create();
            commands.registrar().register(node, "Avaa partikkelivalikko", List.of("particles", "particle", "partikkelit"));
        });
    }

    private LiteralCommandNode<CommandSourceStack> create() {
        return Commands.literal("particles")
                .executes(this::executeMain)
                .then(Commands.literal("select")
                        .executes(this::executeSelect)
                )
                .then(Commands.literal("clear")
                        .executes(this::executeClear)
                )
                .then(Commands.literal("off")
                        .executes(this::executeClear)
                )
                .then(Commands.literal("set")
                        .then(Commands.argument("particle", StringArgumentType.string())
                                .suggests((ctx, builder) -> {
                                    for (String s : ParticleUiSpec.getSetSuggestions(
                                            ctx.getSource().getSender()::hasPermission,
                                            builder.getRemainingLowerCase())) {
                                        builder.suggest(s);
                                    }
                                    return builder.buildFuture();
                                })
                                .executes(this::executeSetParticle)
                        )
                )
                .build();
    }

    private int executeMain(CommandContext<CommandSourceStack> context) {
        if (context.getSource().getSender() instanceof Player player) {
            particleMainDialog.show(player);
        }
        return 1;
    }

    private int executeSelect(CommandContext<CommandSourceStack> context) {
        if (context.getSource().getSender() instanceof Player player) {
            particleTypeDialog.show(player);
        }
        return 1;
    }

    private int executeClear(CommandContext<CommandSourceStack> context) {
        if (context.getSource().getSender() instanceof Player player) {
            player.sendMessage(ParticleUiSpec.executeClear(
                    particleManager.getCore(), player.getUniqueId(), player.getName()));
        }
        return 1;
    }

    private int executeSetParticle(CommandContext<CommandSourceStack> context) {
        if (context.getSource().getSender() instanceof Player player) {
            String inputArg = context.getArgument("particle", String.class);
            ParticleUiSpec.SetCommandResult result = ParticleUiSpec.executeSet(
                    particleManager.getCore(), player.getUniqueId(), player.getName(), inputArg);
            player.sendMessage(result.message());
            return result.success() ? 1 : 0;
        }
        return 1;
    }
}
