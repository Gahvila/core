package net.gahvila.gahvilacore.minestom.pose;

import net.minestom.server.command.builder.Command;
import net.minestom.server.entity.Player;

import java.util.List;
import java.util.function.Consumer;

/**
 * Factory for Minestom {@code /sit}, {@code /crawl}, and {@code /lay} commands.
 */
public final class MinestomPoseCommands {

    private MinestomPoseCommands() {
    }

    public static List<Command> createCommands(MinestomPoseManager poseManager) {
        return List.of(
                buildCommand("sit", poseManager::toggleSit),
                buildCommand("crawl", poseManager::toggleCrawl),
                buildCommand("lay", poseManager::toggleLay)
        );
    }

    private static Command buildCommand(String name, Consumer<Player> action) {
        Command cmd = new Command(name);
        cmd.setDefaultExecutor((sender, context) -> {
            if (sender instanceof Player player) {
                action.accept(player);
            }
        });
        return cmd;
    }
}
