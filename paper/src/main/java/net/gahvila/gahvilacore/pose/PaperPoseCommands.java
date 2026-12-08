package net.gahvila.gahvilacore.pose;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import net.gahvila.gahvilacore.GahvilaCore;
import org.bukkit.entity.Player;

import java.util.function.Consumer;

/**
 * Registers Paper {@code /sit}, {@code /crawl}, and {@code /lay} Brigadier commands.
 */
public class PaperPoseCommands {

    private final PaperPoseManager poseManager;

    public PaperPoseCommands(PaperPoseManager poseManager) {
        this.poseManager = poseManager;
    }

    public void registerCommands(GahvilaCore plugin) {
        plugin.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, commands -> {
            commands.registrar().register(buildCommand("sit", poseManager::toggleSit));
            commands.registrar().register(buildCommand("crawl", poseManager::toggleCrawl));
            commands.registrar().register(buildCommand("lay", poseManager::toggleLay));
        });
    }

    private static LiteralCommandNode<CommandSourceStack> buildCommand(String name, Consumer<Player> action) {
        return Commands.literal(name)
                .executes(context -> {
                    if (context.getSource().getSender() instanceof Player player) {
                        action.accept(player);
                    }
                    return Command.SINGLE_SUCCESS;
                })
                .build();
    }
}
