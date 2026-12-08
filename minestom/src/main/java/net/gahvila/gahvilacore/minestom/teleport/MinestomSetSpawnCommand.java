package net.gahvila.gahvilacore.minestom.teleport;

import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.LangKey;
import net.gahvila.gahvilacore.minestom.permission.MinestomPermissionProvider;
import net.minestom.server.command.builder.Command;
import net.minestom.server.entity.Player;

/**
 * Minestom {@code /setspawn} command allowing admins to save the configured spawn position.
 */
public class MinestomSetSpawnCommand extends Command {

    public MinestomSetSpawnCommand(MinestomTeleportManager teleportManager, MinestomPermissionProvider permissions) {
        super("setspawn");
        setCondition((sender, commandString) -> permissions.hasPermission(sender, "gahvilacore.command.admin"));
        setDefaultExecutor((sender, context) -> {
            if (!(sender instanceof Player player) || player.getInstance() == null) {
                return;
            }
            teleportManager.saveSpawn(player.getInstance(), player.getPosition());
            player.sendMessage(GahvilaLang.mm(player.getUuid(), LangKey.SPAWN_SET));
        });
    }
}
