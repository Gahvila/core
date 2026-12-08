package net.gahvila.gahvilacore.essentials.commands;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.ServerBuildInfo;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.Language;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;

public class InfoCommands {

    public void registerCommands(GahvilaCore plugin) {
        plugin.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, commands -> {
            commands.registrar().register(createServerInfoCommand());
        });
    }

    private static LiteralCommandNode<CommandSourceStack> createServerInfoCommand() {
        return Commands.literal("serverinfo")
                .executes(context -> {
                    final ServerBuildInfo build = ServerBuildInfo.buildInfo();
                    List<String> plugins = new ArrayList<>();
                    for (Plugin plugin : Bukkit.getServer().getPluginManager().getPlugins()) {
                        plugins.add(plugin.getName());
                    }
                    int buildNumber = build.buildNumber().isPresent() ? build.buildNumber().getAsInt() : 0;
                    Language lang = context.getSource().getSender() instanceof Player p
                            ? GahvilaLang.get(p.getUniqueId())
                            : Language.DEFAULT;
                    context.getSource().getSender().sendRichMessage(lang.pick(
                            "Tämä palvelin käyttää <yellow>" + build.brandName()
                                    + " " + build.minecraftVersionName() + "</yellow> <white>koontiversiota</white><yellow> " + buildNumber + "</yellow>.<br><br>"
                                    + "Palvelimella on <yellow>" + plugins.size() + "</yellow> lisäosaa: <yellow>" + String.join("<white>,<yellow> ", plugins),
                            "This server is running <yellow>" + build.brandName()
                                    + " " + build.minecraftVersionName() + "</yellow> <white>build</white><yellow> " + buildNumber + "</yellow>.<br><br>"
                                    + "Loaded plugins (<yellow>" + plugins.size() + "</yellow>): <yellow>" + String.join("<white>,<yellow> ", plugins)
                    ));
                    return Command.SINGLE_SUCCESS;
                }).build();
    }
}
