package net.gahvila.gahvilacore.velocity.profile;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.velocitypowered.api.command.BrigadierCommand;
import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.LangKey;
import net.gahvila.gahvilacore.i18n.Language;
import net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity;

public class VelocityProfileCommand {

    private final GahvilaCoreVelocity plugin;
    private final ProxyServer server;
    private final VelocityProfileManager profileManager;
    private final VelocityProfileDialogMenu dialogMenu;

    public VelocityProfileCommand(
            GahvilaCoreVelocity plugin,
            ProxyServer server,
            VelocityProfileManager profileManager,
            VelocityProfileDialogMenu dialogMenu
    ) {
        this.plugin = plugin;
        this.server = server;
        this.profileManager = profileManager;
        this.dialogMenu = dialogMenu;
    }

    public void register() {
        CommandManager cmdMgr = server.getCommandManager();

        LiteralCommandNode<CommandSource> profileNode = createProfileNode();
        cmdMgr.register(
                cmdMgr.metaBuilder("profile")
                        .aliases("profiili")
                        .plugin(plugin)
                        .build(),
                new BrigadierCommand(profileNode)
        );

        LiteralCommandNode<CommandSource> tpaToggleNode = createTpaToggleNode();
        cmdMgr.register(
                cmdMgr.metaBuilder("tpatoggle")
                        .plugin(plugin)
                        .build(),
                new BrigadierCommand(tpaToggleNode)
        );
    }

    private LiteralCommandNode<CommandSource> createProfileNode() {
        return LiteralArgumentBuilder.<CommandSource>literal("profile")
                .executes(ctx -> {
                    if (ctx.getSource() instanceof Player player) {
                        dialogMenu.showMain(player);
                    } else {
                        ctx.getSource().sendMessage(GahvilaLang.mm(Language.DEFAULT, LangKey.PLAYERS_ONLY));
                    }
                    return Command.SINGLE_SUCCESS;
                })
                .then(LiteralArgumentBuilder.<CommandSource>literal("settings")
                        .executes(ctx -> {
                            if (ctx.getSource() instanceof Player player) {
                                dialogMenu.showSettings(player);
                            } else {
                                ctx.getSource().sendMessage(GahvilaLang.mm(Language.DEFAULT, LangKey.PLAYERS_ONLY));
                            }
                            return Command.SINGLE_SUCCESS;
                        }))
                .then(LiteralArgumentBuilder.<CommandSource>literal("cosmetics")
                        .executes(ctx -> {
                            if (ctx.getSource() instanceof Player player) {
                                dialogMenu.showCosmetics(player);
                            } else {
                                ctx.getSource().sendMessage(GahvilaLang.mm(Language.DEFAULT, LangKey.PLAYERS_ONLY));
                            }
                            return Command.SINGLE_SUCCESS;
                        }))
                .then(LiteralArgumentBuilder.<CommandSource>literal("data")
                        .executes(ctx -> {
                            if (ctx.getSource() instanceof Player player) {
                                dialogMenu.fetchAndShowData(player);
                            } else {
                                ctx.getSource().sendMessage(GahvilaLang.mm(Language.DEFAULT, LangKey.PLAYERS_ONLY));
                            }
                            return Command.SINGLE_SUCCESS;
                        }))
                .build();
    }

    private LiteralCommandNode<CommandSource> createTpaToggleNode() {
        return LiteralArgumentBuilder.<CommandSource>literal("tpatoggle")
                .executes(ctx -> {
                    if (ctx.getSource() instanceof Player player) {
                        boolean enabled = profileManager.toggleTpaEnabled(player);
                        player.sendMessage(GahvilaLang.mm(player.getUniqueId(),
                                enabled ? LangKey.TPA_TOGGLE_ON : LangKey.TPA_TOGGLE_OFF));
                    }
                    return Command.SINGLE_SUCCESS;
                })
                .build();
    }
}
