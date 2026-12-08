package net.gahvila.gahvilacore.essentials.commands;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.command.brigadier.argument.ArgumentTypes;
import io.papermc.paper.command.brigadier.argument.resolvers.selector.PlayerSelectorArgumentResolver;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.profiles.profile.PaperProfileListener;
import net.gahvila.gahvilacore.teleport.TpaEngine;
import net.gahvila.gahvilacore.teleport.TpaPlatform;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.jetbrains.annotations.Nullable;

import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

import static net.gahvila.gahvilacore.GahvilaCore.instance;

/**
 * Paper TPA command suite backed by shared {@link TpaEngine}.
 */
public class TeleportCommands implements Listener {

    private static final Set<Material> DANGEROUS_BLOCKS = EnumSet.of(
            Material.LAVA,
            Material.FIRE,
            Material.SOUL_FIRE,
            Material.CACTUS,
            Material.MAGMA_BLOCK
    );

    private final TpaEngine engine;

    public TeleportCommands() {
        this.engine = new TpaEngine(new PaperTpaPlatform());
    }

    public TpaEngine getEngine() {
        return engine;
    }

    public void registerCommands(GahvilaCore plugin) {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, commands -> {
            commands.registrar().register(createTpaCommand("tpa", TpaEngine.RequestType.TPA));
            commands.registrar().register(createTpaCommand("tpahere", TpaEngine.RequestType.TPA_HERE));
            commands.registrar().register(createTpaCancelCommand());

            commands.registrar().register(createTpaYesCommand("tpayes"));
            commands.registrar().register(createTpaYesCommand("tpy"));

            commands.registrar().register(createTpaNoCommand("tpano"));
            commands.registrar().register(createTpaNoCommand("tpn"));
        });
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        engine.onPlayerQuit(event.getPlayer().getUniqueId());
    }

    private LiteralCommandNode<CommandSourceStack> createTpaCommand(String name, TpaEngine.RequestType type) {
        return Commands.literal(name)
                .then(Commands.argument("target", ArgumentTypes.player())
                        .executes(ctx -> {
                            CommandSender sender = ctx.getSource().getSender();
                            if (sender instanceof Player tpasender) {
                                PlayerSelectorArgumentResolver selector = ctx.getArgument("target", PlayerSelectorArgumentResolver.class);
                                Player tpareceiver = selector.resolve(ctx.getSource()).getFirst();
                                engine.sendRequest(tpasender.getUniqueId(), tpareceiver.getUniqueId(), type);
                            }
                            return Command.SINGLE_SUCCESS;
                        }))
                .build();
    }

    private LiteralCommandNode<CommandSourceStack> createTpaCancelCommand() {
        return Commands.literal("tpacancel")
                .executes(ctx -> {
                    CommandSender sender = ctx.getSource().getSender();
                    if (sender instanceof Player tpasender) {
                        engine.cancelRequest(tpasender.getUniqueId());
                    }
                    return Command.SINGLE_SUCCESS;
                }).build();
    }

    private LiteralCommandNode<CommandSourceStack> createTpaYesCommand(String commandName) {
        return Commands.literal(commandName)
                .executes(ctx -> {
                    if (ctx.getSource().getSender() instanceof Player receiver) {
                        engine.acceptLatest(receiver.getUniqueId());
                    }
                    return Command.SINGLE_SUCCESS;
                })
                .then(Commands.argument("target", ArgumentTypes.player())
                        .executes(ctx -> {
                            if (ctx.getSource().getSender() instanceof Player receiver) {
                                PlayerSelectorArgumentResolver selector = ctx.getArgument("target", PlayerSelectorArgumentResolver.class);
                                Player sender = selector.resolve(ctx.getSource()).getFirst();
                                engine.acceptFrom(receiver.getUniqueId(), sender.getUniqueId());
                            }
                            return Command.SINGLE_SUCCESS;
                        }))
                .build();
    }

    private LiteralCommandNode<CommandSourceStack> createTpaNoCommand(String commandName) {
        return Commands.literal(commandName)
                .executes(ctx -> {
                    if (ctx.getSource().getSender() instanceof Player receiver) {
                        engine.denyLatest(receiver.getUniqueId());
                    }
                    return Command.SINGLE_SUCCESS;
                })
                .then(Commands.argument("target", ArgumentTypes.player())
                        .executes(ctx -> {
                            if (ctx.getSource().getSender() instanceof Player receiver) {
                                PlayerSelectorArgumentResolver selector = ctx.getArgument("target", PlayerSelectorArgumentResolver.class);
                                Player sender = selector.resolve(ctx.getSource()).getFirst();
                                engine.denyFrom(receiver.getUniqueId(), sender.getUniqueId());
                            }
                            return Command.SINGLE_SUCCESS;
                        }))
                .build();
    }

    public static boolean isLocationSafe(Player player, Location location) {
        if (player == null || location == null || location.getWorld() == null) {
            return false;
        }
        if (player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) {
            return true;
        }
        int x = location.getBlockX();
        int y = location.getBlockY();
        int z = location.getBlockZ();
        Block block = location.getWorld().getBlockAt(x, y, z);
        Block below = location.getWorld().getBlockAt(x, y - 1, z);
        Block above = location.getWorld().getBlockAt(x, y + 1, z);

        if (DANGEROUS_BLOCKS.contains(below.getType()) || DANGEROUS_BLOCKS.contains(block.getType()) || DANGEROUS_BLOCKS.contains(above.getType())) {
            return false;
        }
        if (!below.getType().isSolid() && !below.isLiquid()) {
            return false;
        }
        return !block.getType().isSolid() && !above.getType().isSolid();
    }

    private static final class PaperTpaPlatform implements TpaPlatform {

        @Override
        public boolean isOnline(UUID uuid) {
            Player p = Bukkit.getPlayer(uuid);
            return p != null && p.isOnline();
        }

        @Override
        public @Nullable String getPlayerName(UUID uuid) {
            Player p = Bukkit.getPlayer(uuid);
            return p != null ? p.getName() : null;
        }

        @Override
        public boolean isTpaEnabled(UUID receiverUuid) {
            Player p = Bukkit.getPlayer(receiverUuid);
            return p == null || PaperProfileListener.isTpaEnabled(p);
        }

        @Override
        public boolean isTargetLocationSafe(UUID teleportingUuid, UUID destinationPlayerUuid) {
            Player teleporting = Bukkit.getPlayer(teleportingUuid);
            Player dest = Bukkit.getPlayer(destinationPlayerUuid);
            if (teleporting == null || dest == null) return false;
            return isLocationSafe(teleporting, dest.getLocation());
        }

        @Override
        public void teleportPlayerToPlayer(UUID teleportingUuid, UUID destinationPlayerUuid) {
            Player teleporting = Bukkit.getPlayer(teleportingUuid);
            Player dest = Bukkit.getPlayer(destinationPlayerUuid);
            if (teleporting != null && dest != null) {
                teleporting.teleportAsync(dest.getLocation());
            }
        }

        @Override
        public void sendMessage(UUID uuid, Component message) {
            Player p = Bukkit.getPlayer(uuid);
            if (p != null && p.isOnline()) {
                p.sendMessage(message);
            }
        }

        @Override
        public void playRequestBell(UUID receiverUuid) {
            Player p = Bukkit.getPlayer(receiverUuid);
            if (p != null && p.isOnline()) {
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 2F, 1F);
            }
        }

        @Override
        public void playTeleportAccepted(UUID teleportedUuid, UUID otherUuid) {
            Player teleported = Bukkit.getPlayer(teleportedUuid);
            Player other = Bukkit.getPlayer(otherUuid);
            if (teleported != null && other != null) {
                Location destLoc = other.getLocation();
                teleported.playSound(destLoc, Sound.ENTITY_ENDERMAN_TELEPORT, 2F, 1F);
                other.playSound(destLoc, Sound.ENTITY_VILLAGER_YES, 2F, 1F);
            }
        }

        @Override
        public void playRequestDenied(UUID senderUuid) {
            Player p = Bukkit.getPlayer(senderUuid);
            if (p != null && p.isOnline()) {
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 2F, 1F);
            }
        }

        @Override
        public void scheduleDelayed(Runnable task, long delayTicks) {
            if (instance != null && instance.isEnabled()) {
                Bukkit.getScheduler().runTaskLater(instance, task, delayTicks);
            }
        }
    }
}
