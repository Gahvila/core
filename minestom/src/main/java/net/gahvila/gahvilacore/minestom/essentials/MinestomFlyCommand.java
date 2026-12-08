package net.gahvila.gahvilacore.minestom.essentials;

import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.LangKey;
import net.gahvila.gahvilacore.minestom.permission.MinestomPermissionProvider;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.property.ServerProperties;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

/**
 * Minestom {@code /fly} command matching Paper's {@code FlyCommand}.
 */
public class MinestomFlyCommand extends Command {

    public MinestomFlyCommand(MinestomPermissionProvider permissions) {
        super("fly");
        setCondition((sender, commandString) -> permissions.hasPermission(sender, "gahvilacore.command.fly"));
        setDefaultExecutor((sender, context) -> {
            if (!(sender instanceof Player player)) {
                return;
            }
            if (player.isAllowFlying()) {
                player.sendMessage(GahvilaLang.mm(player.getUuid(), LangKey.FLY_OFF));
                player.setAllowFlying(false);
                player.setFlying(false);
            } else {
                player.sendMessage(GahvilaLang.mm(player.getUuid(), LangKey.FLY_ON));
                player.setAllowFlying(true);

                Vec vel = player.getVelocity();
                player.setVelocity(vel.withY(0.5 * ServerProperties.SERVER_TICKS_PER_SECOND.get()));

                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    if (player.isOnline() && player.isAllowFlying()) {
                        player.setFlying(true);
                    }
                });
            }
        });
    }
}
