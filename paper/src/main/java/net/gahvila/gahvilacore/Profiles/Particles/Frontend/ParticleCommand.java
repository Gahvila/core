package net.gahvila.gahvilacore.Profiles.Particles.Frontend;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.Profiles.Particles.Backend.Enum.ParticleEffect;
import net.gahvila.gahvilacore.Profiles.Particles.Backend.ParticleManager;
import net.gahvila.gahvilacore.Profiles.Particles.Frontend.DialogMenu.ParticleMainDialog;
import net.gahvila.gahvilacore.Profiles.Particles.Frontend.DialogMenu.ParticleTypeDialog;
import org.bukkit.entity.Player;

import java.util.Arrays;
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
                                    Arrays.stream(ParticleEffect.values())
                                            .filter(e -> e != ParticleEffect.NONE)
                                            .filter(e -> ctx.getSource().getSender().hasPermission(e.getPermissionNode()))
                                            .flatMap(e -> java.util.stream.Stream.of(e.getId(), e.name().toLowerCase()).distinct())
                                            .filter(entry -> entry.startsWith(builder.getRemainingLowerCase()))
                                            .forEach(builder::suggest);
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
            particleManager.removeParticle(player);
            player.sendRichMessage("<white>Poistit partikkelin käytöstä.</white>");
        }
        return 1;
    }

    private int executeSetParticle(CommandContext<CommandSourceStack> context) {
        if (context.getSource().getSender() instanceof Player player) {
            String inputArg = context.getArgument("particle", String.class);
            ParticleEffect effect = ParticleEffect.fromString(inputArg);

            if (effect == ParticleEffect.NONE && !inputArg.equalsIgnoreCase("none") && !inputArg.equalsIgnoreCase("off") && !inputArg.equalsIgnoreCase("pois")) {
                player.sendMessage("Tuota partikkelia ei ole.");
                return 0;
            }

            if (effect == ParticleEffect.NONE) {
                particleManager.removeParticle(player);
                player.sendRichMessage("<white>Poistit partikkelin käytöstä.</white>");
                return 1;
            }

            if (player.hasPermission(effect.getPermissionNode())) {
                particleManager.setParticle(player, effect);
                player.sendRichMessage("<white>Asetit itsellesi partikkeliksi <b>" + effect.getDisplayName() + "</b>.</white>");
            } else {
                player.sendMessage("Ei oikeuksia.");
            }
        }
        return 1;
    }
}

