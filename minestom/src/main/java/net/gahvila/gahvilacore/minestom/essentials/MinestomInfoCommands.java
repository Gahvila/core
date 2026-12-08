package net.gahvila.gahvilacore.minestom.essentials;

import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.Language;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.entity.Player;

import java.util.List;
import java.util.function.Supplier;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

/**
 * Minestom {@code /serverinfo} command matching Paper's {@code InfoCommands}.
 */
public class MinestomInfoCommands extends Command {

    public MinestomInfoCommands(Supplier<List<String>> activeModulesSupplier) {
        super("serverinfo");
        setDefaultExecutor((sender, context) -> {
            List<String> modules = activeModulesSupplier != null ? activeModulesSupplier.get() : List.of();
            Language lang = sender instanceof Player p ? GahvilaLang.get(p.getUuid()) : Language.DEFAULT;
            sender.sendMessage(toMM(lang.pick(
                    "Tämä palvelin käyttää <yellow>" + MinecraftServer.getBrandName()
                            + " " + MinecraftServer.VERSION_NAME + "</yellow> <white>protokollaversiota</white><yellow> "
                            + MinecraftServer.PROTOCOL_VERSION + "</yellow>.<br><br>"
                            + "Aktiivisia GahvilaCore-moduuleja on <yellow>" + modules.size() + "</yellow>: <yellow>"
                            + String.join("<white>,<yellow> ", modules),
                    "This server is running <yellow>" + MinecraftServer.getBrandName()
                            + " " + MinecraftServer.VERSION_NAME + "</yellow> <white>protocol version</white><yellow> "
                            + MinecraftServer.PROTOCOL_VERSION + "</yellow>.<br><br>"
                            + "Active GahvilaCore modules (<yellow>" + modules.size() + "</yellow>): <yellow>"
                            + String.join("<white>,<yellow> ", modules)
            )));
        });
    }
}
