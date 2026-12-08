package net.gahvila.gahvilacore.velocity.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.velocitypowered.api.command.BrigadierCommand;
import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.Language;
import net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

public class VelocityInfoCommands {

    private final GahvilaCoreVelocity plugin;
    private final ProxyServer server;

    public VelocityInfoCommands(GahvilaCoreVelocity plugin, ProxyServer server) {
        this.plugin = plugin;
        this.server = server;
    }

    public void register() {
        CommandManager cmdMgr = server.getCommandManager();

        LiteralCommandNode<CommandSource> discordNode = LiteralArgumentBuilder.<CommandSource>literal("discord")
                .executes(ctx -> {
                    Language lang = ctx.getSource() instanceof Player p ? GahvilaLang.get(p.getUniqueId()) : Language.DEFAULT;
                    ctx.getSource().sendMessage(toMM(lang.pick(
                            "<white>Gahvilan Discordin osoite: <yellow><click:open_url:'https://dc.gahvila.net'>dc.gahvila.net</click></yellow>",
                            "<white>Gahvila's Discord invite: <yellow><click:open_url:'https://dc.gahvila.net'>dc.gahvila.net</click></yellow>")));
                    return Command.SINGLE_SUCCESS;
                })
                .build();
        cmdMgr.register(cmdMgr.metaBuilder("discord").plugin(plugin).build(), new BrigadierCommand(discordNode));

        LiteralCommandNode<CommandSource> rulesNode = LiteralArgumentBuilder.<CommandSource>literal("rules")
                .executes(ctx -> {
                    Language lang = ctx.getSource() instanceof Player p ? GahvilaLang.get(p.getUniqueId()) : Language.DEFAULT;
                    ctx.getSource().sendMessage(toMM(lang.pick(
                            "<white>Säännöt löytyvät osoitteesta: <yellow><click:open_url:'https://gahvila.net/rules'>gahvila.net/rules</click></yellow>",
                            "<white>Server rules can be found at: <yellow><click:open_url:'https://gahvila.net/rules'>gahvila.net/rules</click></yellow>")));
                    return Command.SINGLE_SUCCESS;
                })
                .build();
        cmdMgr.register(cmdMgr.metaBuilder("rules").plugin(plugin).build(), new BrigadierCommand(rulesNode));
    }
}
