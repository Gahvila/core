package net.gahvila.gahvilacore.Profiles.Profile;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.Profiles.Profile.DialogMenu.ProfileCosmeticsDialog;
import net.gahvila.gahvilacore.Profiles.Profile.DialogMenu.ProfileDataDialog;
import net.gahvila.gahvilacore.Profiles.Profile.DialogMenu.ProfileMainDialog;
import net.gahvila.gahvilacore.Profiles.Profile.DialogMenu.ProfileSettingsDialog;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import static net.gahvila.gahvilacore.Utils.MiniMessageUtils.toMM;

public class ProfileCommand {

    private final ProfileMainDialog mainDialog;
    private final ProfileSettingsDialog settingsDialog;
    private final ProfileCosmeticsDialog cosmeticsDialog;
    private final ProfileDataDialog dataDialog;

    public ProfileCommand(
            ProfileMainDialog mainDialog,
            ProfileSettingsDialog settingsDialog,
            ProfileCosmeticsDialog cosmeticsDialog,
            ProfileDataDialog dataDialog
    ) {
        this.mainDialog = mainDialog;
        this.settingsDialog = settingsDialog;
        this.cosmeticsDialog = cosmeticsDialog;
        this.dataDialog = dataDialog;
    }

    public void registerCommands(GahvilaCore plugin) {
        plugin.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, commands -> {
            commands.registrar().register(create());
        });
    }

    private LiteralCommandNode<CommandSourceStack> create() {
        return Commands.literal("profile")
                .executes(this::executeMain)
                .then(Commands.literal("settings")
                        .executes(this::executeSettings))
                .then(Commands.literal("cosmetics")
                        .executes(this::executeCosmetics))
                .then(Commands.literal("data")
                        .executes(this::executeData))
                .build();
    }

    private int executeMain(CommandContext<CommandSourceStack> ctx) {
        CommandSender sender = ctx.getSource().getSender();
        if (sender instanceof Player player) {
            mainDialog.show(player);
        } else {
            sender.sendMessage(toMM("<red>Tämä komento toimii vain pelaajille.</red>"));
        }
        return Command.SINGLE_SUCCESS;
    }

    private int executeSettings(CommandContext<CommandSourceStack> ctx) {
        CommandSender sender = ctx.getSource().getSender();
        if (sender instanceof Player player) {
            settingsDialog.show(player);
        } else {
            sender.sendMessage(toMM("<red>Tämä komento toimii vain pelaajille.</red>"));
        }
        return Command.SINGLE_SUCCESS;
    }

    private int executeCosmetics(CommandContext<CommandSourceStack> ctx) {
        CommandSender sender = ctx.getSource().getSender();
        if (sender instanceof Player player) {
            cosmeticsDialog.show(player);
        } else {
            sender.sendMessage(toMM("<red>Tämä komento toimii vain pelaajille.</red>"));
        }
        return Command.SINGLE_SUCCESS;
    }

    private int executeData(CommandContext<CommandSourceStack> ctx) {
        CommandSender sender = ctx.getSource().getSender();
        if (sender instanceof Player player) {
            dataDialog.fetchAndShow(player);
        } else {
            sender.sendMessage(toMM("<red>Tämä komento toimii vain pelaajille.</red>"));
        }
        return Command.SINGLE_SUCCESS;
    }
}

