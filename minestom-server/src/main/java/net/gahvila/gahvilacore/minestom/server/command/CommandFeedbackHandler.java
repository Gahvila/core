package net.gahvila.gahvilacore.minestom.server.command;

import net.gahvila.gahvilacore.minestom.server.GahvilaServerConfig;
import net.gahvila.gahvilacore.minestom.server.logging.ServerActivityLogger;
import net.minestom.server.command.CommandManager;
import net.minestom.server.command.CommandParser;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.ExecutableCommand;
import net.minestom.server.entity.Player;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.GlobalEventHandler;
import net.minestom.server.event.player.PlayerCommandEvent;
import org.jetbrains.annotations.Nullable;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

/**
 * Central unknown-command, no-permission, and invalid-syntax feedback handler for Minestom 26.3.
 */
public final class CommandFeedbackHandler {

    private final GahvilaServerConfig config;
    private final @Nullable ServerActivityLogger activityLogger;

    public CommandFeedbackHandler(GahvilaServerConfig config, @Nullable ServerActivityLogger activityLogger) {
        this.config = config;
        this.activityLogger = activityLogger;
    }

    public void register(CommandManager commands, GlobalEventHandler events) {
        commands.setUnknownCommandCallback(this::sendUnknownCommand);

        EventNode<Event> feedbackNode = EventNode.all("gahvila-command-feedback").setPriority(1000);
        feedbackNode.addListener(PlayerCommandEvent.class, event -> {
            if (event.isCancelled()) {
                return;
            }
            Player player = event.getPlayer();
            String raw = event.getCommand() != null ? event.getCommand().trim() : "";
            if (raw.isEmpty()) {
                event.setCancelled(true);
                return;
            }

            CommandParser.Result parsed = commands.parseCommand(player, raw);
            ExecutableCommand.Result result = parsed.executable().execute(player);
            event.setCancelled(true);

            if (activityLogger != null) {
                activityLogger.logPlayerCommand(player, raw, result.type());
            }

            switch (result.type()) {
                case UNKNOWN -> sendUnknownCommand(player, raw);
                case PRECONDITION_FAILED -> sendNoPermission(player, raw);
                case INVALID_SYNTAX -> sendInvalidSyntax(player, raw);
                default -> {
                }
            }
        });
        events.addChild(feedbackNode);
    }

    public void sendUnknownCommand(CommandSender sender, String rawCommand) {
        sendConfigured(sender, config.unknownCommandMessage, "<red>Tuntematon komento.</red>", rawCommand);
    }

    public void sendNoPermission(CommandSender sender, String rawCommand) {
        sendConfigured(sender, config.noPermissionMessage, "<red>Sinulla ei ole oikeuksia tähän komentoon.</red>", rawCommand);
    }

    public void sendInvalidSyntax(CommandSender sender, String rawCommand) {
        sendConfigured(sender, config.invalidSyntaxMessage, "<red>Virheellinen komennon syntaksi.</red>", rawCommand);
    }

    private static void sendConfigured(
            CommandSender sender,
            @Nullable String configuredTemplate,
            String fallbackTemplate,
            String rawCommand
    ) {
        String template = (configuredTemplate != null && !configuredTemplate.isBlank())
                ? configuredTemplate
                : fallbackTemplate;
        String label = extractCommandLabel(rawCommand);
        String resolved = template.replace("{command}", label);
        sender.sendMessage(toMM(resolved));
    }

    private static String extractCommandLabel(@Nullable String rawCommand) {
        if (rawCommand == null) {
            return "";
        }
        String trimmed = rawCommand.trim();
        if (trimmed.startsWith("/")) {
            trimmed = trimmed.substring(1).trim();
        }
        int space = trimmed.indexOf(' ');
        return space > 0 ? trimmed.substring(0, space) : trimmed;
    }
}
