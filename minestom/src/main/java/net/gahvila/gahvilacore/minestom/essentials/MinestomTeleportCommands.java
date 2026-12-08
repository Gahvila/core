package net.gahvila.gahvilacore.minestom.essentials;

import net.gahvila.gahvilacore.minestom.profile.MinestomProfileSync;
import net.gahvila.gahvilacore.teleport.TpaEngine;
import net.gahvila.gahvilacore.teleport.TpaPlatform;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.timer.ExecutionType;
import net.minestom.server.timer.TaskSchedule;
import net.minestom.server.utils.entity.EntityFinder;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Minestom TPA command suite ({@code /tpa}, {@code /tpahere}, {@code /tpacancel}, {@code /tpayes}/{@code /tpy},
 * {@code /tpano}/{@code /tpn}) backed by shared {@link TpaEngine} and {@link MinestomProfileSync}.
 */
public class MinestomTeleportCommands {

    private static final Set<String> DANGEROUS_BLOCK_KEYS = Set.of(
            "lava",
            "fire",
            "soul_fire",
            "cactus",
            "magma_block"
    );

    private final TpaEngine engine;

    public MinestomTeleportCommands(@Nullable MinestomProfileSync profileSync) {
        this.engine = new TpaEngine(new MinestomTpaPlatform(profileSync));
    }

    public TpaEngine getEngine() {
        return engine;
    }

    public void init(EventNode<Event> eventNode) {
        eventNode.addListener(PlayerDisconnectEvent.class, event ->
                engine.onPlayerQuit(event.getPlayer().getUuid()));
    }

    public void shutdown() {
        engine.clearAll();
    }

    public List<Command> createCommands() {
        return List.of(
                createRequestCommand("tpa", TpaEngine.RequestType.TPA),
                createRequestCommand("tpahere", TpaEngine.RequestType.TPA_HERE),
                createCancelCommand(),
                createResponseCommand("tpayes", "tpy", true),
                createResponseCommand("tpano", "tpn", false)
        );
    }

    private Command createRequestCommand(String name, TpaEngine.RequestType type) {
        Command cmd = new Command(name);
        var targetArg = ArgumentType.Entity("target").onlyPlayers(true).singleEntity(true);
        cmd.addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            EntityFinder finder = ctx.get(targetArg);
            Player target = finder.findFirstPlayer(sender);
            if (target != null) {
                engine.sendRequest(player.getUuid(), target.getUuid(), type);
            }
        }, targetArg);
        return cmd;
    }

    private Command createCancelCommand() {
        Command cmd = new Command("tpacancel");
        cmd.setDefaultExecutor((sender, ctx) -> {
            if (sender instanceof Player player) {
                engine.cancelRequest(player.getUuid());
            }
        });
        return cmd;
    }

    private Command createResponseCommand(String name, String alias, boolean accept) {
        Command cmd = new Command(name, alias);
        var targetArg = ArgumentType.Entity("target").onlyPlayers(true).singleEntity(true);

        cmd.setDefaultExecutor((sender, ctx) -> {
            if (!(sender instanceof Player receiver)) return;
            if (accept) {
                engine.acceptLatest(receiver.getUuid());
            } else {
                engine.denyLatest(receiver.getUuid());
            }
        });

        cmd.addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player receiver)) return;
            EntityFinder finder = ctx.get(targetArg);
            Player target = finder.findFirstPlayer(sender);
            if (target == null) return;
            if (accept) {
                engine.acceptFrom(receiver.getUuid(), target.getUuid());
            } else {
                engine.denyFrom(receiver.getUuid(), target.getUuid());
            }
        }, targetArg);

        return cmd;
    }

    public static boolean isLocationSafe(Player teleporting, Instance instance, Pos pos) {
        if (teleporting == null || instance == null || pos == null) {
            return false;
        }
        if (teleporting.getGameMode() == GameMode.CREATIVE || teleporting.getGameMode() == GameMode.SPECTATOR) {
            return true;
        }
        int x = pos.blockX();
        int y = pos.blockY();
        int z = pos.blockZ();
        if (!instance.isChunkLoaded(x >> 4, z >> 4)) {
            return true;
        }
        Block block = instance.getBlock(x, y, z);
        Block below = instance.getBlock(x, y - 1, z);
        Block above = instance.getBlock(x, y + 1, z);

        if (isDangerous(below) || isDangerous(block) || isDangerous(above)) {
            return false;
        }
        if (!below.solid() && !below.liquid()) {
            return false;
        }
        return !block.solid() && !above.solid();
    }

    private static boolean isDangerous(Block block) {
        return block != null && DANGEROUS_BLOCK_KEYS.contains(block.key().value());
    }

    private record MinestomTpaPlatform(@Nullable MinestomProfileSync profileSync) implements TpaPlatform {

        @Override
        public boolean isOnline(UUID uuid) {
            Player p = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid);
            return p != null && p.isOnline();
        }

        @Override
        public @Nullable String getPlayerName(UUID uuid) {
            Player p = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid);
            return p != null ? p.getUsername() : null;
        }

        @Override
        public boolean isTpaEnabled(UUID receiverUuid) {
            return profileSync == null || profileSync.isTpaEnabled(receiverUuid);
        }

        @Override
        public boolean isTargetLocationSafe(UUID teleportingUuid, UUID destinationPlayerUuid) {
            Player teleporting = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(teleportingUuid);
            Player dest = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(destinationPlayerUuid);
            if (teleporting == null || dest == null || dest.getInstance() == null) {
                return false;
            }
            return isLocationSafe(teleporting, dest.getInstance(), dest.getPosition());
        }

        @Override
        public void teleportPlayerToPlayer(UUID teleportingUuid, UUID destinationPlayerUuid) {
            Player teleporting = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(teleportingUuid);
            Player dest = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(destinationPlayerUuid);
            if (teleporting == null || dest == null || dest.getInstance() == null) {
                return;
            }
            if (dest.getInstance().equals(teleporting.getInstance())) {
                teleporting.teleport(dest.getPosition());
            } else {
                teleporting.setInstance(dest.getInstance(), dest.getPosition());
            }
        }

        @Override
        public void sendMessage(UUID uuid, Component message) {
            Player p = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid);
            if (p != null && p.isOnline()) {
                p.sendMessage(message);
            }
        }

        @Override
        public void playRequestBell(UUID receiverUuid) {
            playSound(receiverUuid, "minecraft:block.note_block.bell", 2.0f, 1.0f);
        }

        @Override
        public void playTeleportAccepted(UUID teleportedUuid, UUID otherUuid) {
            playSound(teleportedUuid, "minecraft:entity.enderman.teleport", 2.0f, 1.0f);
            playSound(otherUuid, "minecraft:entity.villager.yes", 2.0f, 1.0f);
        }

        @Override
        public void playRequestDenied(UUID senderUuid) {
            playSound(senderUuid, "minecraft:entity.villager.no", 2.0f, 1.0f);
        }

        @Override
        public void scheduleDelayed(Runnable task, long delayTicks) {
            if (!MinecraftServer.isStarted()) {
                return;
            }
            MinecraftServer.getSchedulerManager()
                    .buildTask(task)
                    .delay(TaskSchedule.tick((int) Math.max(1L, delayTicks)))
                    .executionType(ExecutionType.TICK_START)
                    .schedule();
        }

        private static void playSound(UUID uuid, String soundKey, float volume, float pitch) {
            Player p = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid);
            if (p != null && p.isOnline()) {
                p.playSound(Sound.sound(Key.key(soundKey), Sound.Source.MASTER, volume, pitch), Sound.Emitter.self());
            }
        }
    }
}
