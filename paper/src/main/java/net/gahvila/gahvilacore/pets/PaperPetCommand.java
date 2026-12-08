package net.gahvila.gahvilacore.pets;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import net.gahvila.gahvilacore.GahvilaCore;
import org.bukkit.entity.Player;

import java.util.List;

/**
 * Paper Brigadier {@code /pet} command (aliases: {@code pets}, {@code lemmikki}, {@code lemmikit}).
 */
public class PaperPetCommand {

    private final PaperPetMainDialog mainDialog;
    private final PaperPetTypeDialog typeDialog;
    private final PaperPetManager petManager;

    public PaperPetCommand(
            PaperPetMainDialog mainDialog,
            PaperPetTypeDialog typeDialog,
            PaperPetManager petManager
    ) {
        this.mainDialog = mainDialog;
        this.typeDialog = typeDialog;
        this.petManager = petManager;
    }

    public void registerCommands(GahvilaCore plugin) {
        plugin.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, commands -> {
            LiteralCommandNode<CommandSourceStack> node = create();
            commands.registrar().register(node, "Avaa lemmikkivalikko", List.of("pets", "lemmikki", "lemmikit"));
        });
    }

    private LiteralCommandNode<CommandSourceStack> create() {
        return Commands.literal("pet")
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
                        .then(Commands.argument("pet", StringArgumentType.string())
                                .suggests((ctx, builder) -> {
                                    for (String s : PetUiSpec.getSetSuggestions(
                                            petManager.getCore().getRegistry(),
                                            ctx.getSource().getSender()::hasPermission,
                                            builder.getRemainingLowerCase())) {
                                        builder.suggest(s);
                                    }
                                    return builder.buildFuture();
                                })
                                .executes(this::executeSetPet)
                        )
                )
                .build();
    }

    private int executeMain(CommandContext<CommandSourceStack> context) {
        if (context.getSource().getSender() instanceof Player player) {
            mainDialog.show(player);
        }
        return 1;
    }

    private int executeSelect(CommandContext<CommandSourceStack> context) {
        if (context.getSource().getSender() instanceof Player player) {
            typeDialog.show(player);
        }
        return 1;
    }

    private int executeClear(CommandContext<CommandSourceStack> context) {
        if (context.getSource().getSender() instanceof Player player) {
            player.sendMessage(PetUiSpec.executeClear(
                    petManager.getCore(), player.getUniqueId(), player.getName()));
        }
        return 1;
    }

    private int executeSetPet(CommandContext<CommandSourceStack> context) {
        if (context.getSource().getSender() instanceof Player player) {
            String inputArg = context.getArgument("pet", String.class);
            PetUiSpec.SetCommandResult result = PetUiSpec.executeSet(
                    petManager.getCore(), player.getUniqueId(), player.getName(), inputArg);
            player.sendMessage(result.message());
            return result.success() ? 1 : 0;
        }
        return 1;
    }
}
