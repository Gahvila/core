package net.gahvila.gahvilacore.minestom.teleport;

import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.LangKey;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.command.builder.Command;
import net.minestom.server.entity.Player;

/**
 * Minestom {@code /spawn} command matching Paper's {@code SpawnCommand}.
 */
public class MinestomSpawnCommand extends Command {

    public MinestomSpawnCommand(MinestomTeleportManager teleportManager) {
        super("spawn");
        setDefaultExecutor((sender, context) -> {
            if (!(sender instanceof Player player)) {
                return;
            }
            MinestomTeleportManager.ResolvedLocation spawn = teleportManager.getSpawn();
            if (spawn == null) {
                player.sendMessage(GahvilaLang.mm(player.getUuid(), LangKey.SPAWN_NOT_SET));
                return;
            }
            teleportManager.teleport(player, spawn);
            player.sendMessage(GahvilaLang.mm(player.getUuid(), LangKey.SPAWN_TELEPORTED));
            player.playSound(
                    Sound.sound(Key.key("minecraft:entity.player.teleport"), Sound.Source.MASTER, 1.0f, 1.0f),
                    Sound.Emitter.self()
            );
        });
    }
}
