package net.gahvila.gahvilacore.velocity.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.velocitypowered.api.command.BrigadierCommand;
import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import de.leonhard.storage.Yaml;
import net.gahvila.gahvilacore.Utils.ChatLinkUtils;
import net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity;
import net.kyori.adventure.text.minimessage.MiniMessage;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static net.gahvila.gahvilacore.Utils.MiniMessageUtils.toMM;

public class VelocityPrivateMessageCommand {

    private static final UUID CONSOLE_UUID = new UUID(0, 0);

    private final GahvilaCoreVelocity plugin;
    private final ProxyServer server;
    private final Path dataDirectory;

    private final Map<UUID, UUID> lastMessaged = new ConcurrentHashMap<>();

    private boolean enabled = true;
    private String formatSender = "<gray>[<gold>minä</gold> <yellow>→</yellow> <gold><receiver></gold>]</gray> <white><message></white>";
    private String formatReceiver = "<gray>[<gold><sender></gold> <yellow>→</yellow> <gold>minä</gold>]</gray> <white><message></white>";
    private String playerNotFound = "<red>Pelaajaa ei löytynyt tai hän ei ole paikalla.</red>";
    private String noReplyTarget = "<red>Sinulla ei ole ketään kenelle vastata.</red>";
    private String cannotMessageSelf = "<red>Et voi lähettää viestiä itsellesi.</red>";
    private String usageMsg = "<red>Käyttö: /msg <pelaaja> <viesti></red>";
    private String usageReply = "<red>Käyttö: /r <viesti></red>";

    public VelocityPrivateMessageCommand(GahvilaCoreVelocity plugin, ProxyServer server, Path dataDirectory) {
        this.plugin = plugin;
        this.server = server;
        this.dataDirectory = dataDirectory;
    }

    public void register() {
        loadConfig();
        CommandManager cmdMgr = server.getCommandManager();

        // /msg, /tell, /w, /whisper
        LiteralCommandNode<CommandSource> msgNode = createMsgNode();
        cmdMgr.register(
                cmdMgr.metaBuilder("msg")
                        .aliases("tell", "w", "whisper")
                        .plugin(plugin)
                        .build(),
                new BrigadierCommand(msgNode)
        );

        // /r, /reply
        LiteralCommandNode<CommandSource> replyNode = createReplyNode();
        cmdMgr.register(
                cmdMgr.metaBuilder("r")
                        .aliases("reply")
                        .plugin(plugin)
                        .build(),
                new BrigadierCommand(replyNode)
        );
    }

    public synchronized void reload() {
        loadConfig();
    }

    private void loadConfig() {
        try {
            Yaml config = new Yaml("config.yml", dataDirectory.toString());
            this.enabled = config.getOrDefault("messaging.enabled", true);
            this.formatSender = config.getOrDefault("messaging.format-sender", "<gray>[<gold>minä</gold> <yellow>→</yellow> <gold><receiver></gold>]</gray> <white><message></white>");
            this.formatReceiver = config.getOrDefault("messaging.format-receiver", "<gray>[<gold><sender></gold> <yellow>→</yellow> <gold>minä</gold>]</gray> <white><message></white>");
            this.playerNotFound = config.getOrDefault("messaging.player-not-found", "<red>Pelaajaa ei löytynyt tai hän ei ole paikalla.</red>");
            this.noReplyTarget = config.getOrDefault("messaging.no-reply-target", "<red>Sinulla ei ole ketään kenelle vastata.</red>");
            this.cannotMessageSelf = config.getOrDefault("messaging.cannot-message-self", "<red>Et voi lähettää viestiä itsellesi.</red>");
            this.usageMsg = config.getOrDefault("messaging.usage-msg", "<red>Käyttö: /msg <pelaaja> <viesti></red>");
            this.usageReply = config.getOrDefault("messaging.usage-reply", "<red>Käyttö: /r <viesti></red>");
        } catch (Exception e) {
            plugin.getLogger().warn("Failed to load messaging config: {}", e.getMessage());
        }
    }

    private LiteralCommandNode<CommandSource> createMsgNode() {
        return LiteralArgumentBuilder.<CommandSource>literal("msg")
                .executes(ctx -> {
                    ctx.getSource().sendMessage(toMM(usageMsg));
                    return Command.SINGLE_SUCCESS;
                })
                .then(RequiredArgumentBuilder.<CommandSource, String>argument("target", StringArgumentType.word())
                        .suggests((ctx, builder) -> {
                            String query = builder.getRemainingLowerCase();
                            CommandSource src = ctx.getSource();
                            server.getAllPlayers().stream()
                                    .filter(p -> !(src instanceof Player player && player.equals(p)))
                                    .map(Player::getUsername)
                                    .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(query))
                                    .forEach(builder::suggest);
                            return builder.buildFuture();
                        })
                        .executes(ctx -> {
                            ctx.getSource().sendMessage(toMM(usageMsg));
                            return Command.SINGLE_SUCCESS;
                        })
                        .then(RequiredArgumentBuilder.<CommandSource, String>argument("message", StringArgumentType.greedyString())
                                .executes(ctx -> {
                                    if (!enabled) return Command.SINGLE_SUCCESS;

                                    CommandSource sender = ctx.getSource();
                                    String targetName = StringArgumentType.getString(ctx, "target");
                                    String rawMessage = StringArgumentType.getString(ctx, "message");

                                    Player target = server.getPlayer(targetName).orElse(null);
                                    if (target == null) {
                                        sender.sendMessage(toMM(playerNotFound));
                                        return Command.SINGLE_SUCCESS;
                                    }

                                    if (sender instanceof Player p && p.equals(target)) {
                                        sender.sendMessage(toMM(cannotMessageSelf));
                                        return Command.SINGLE_SUCCESS;
                                    }

                                    sendMessage(sender, target, rawMessage);
                                    return Command.SINGLE_SUCCESS;
                                })
                        )
                )
                .build();
    }

    private LiteralCommandNode<CommandSource> createReplyNode() {
        return LiteralArgumentBuilder.<CommandSource>literal("r")
                .executes(ctx -> {
                    ctx.getSource().sendMessage(toMM(usageReply));
                    return Command.SINGLE_SUCCESS;
                })
                .then(RequiredArgumentBuilder.<CommandSource, String>argument("message", StringArgumentType.greedyString())
                        .executes(ctx -> {
                            if (!enabled) return Command.SINGLE_SUCCESS;

                            CommandSource sender = ctx.getSource();
                            UUID senderUuid = (sender instanceof Player p) ? p.getUniqueId() : CONSOLE_UUID;
                            String rawMessage = StringArgumentType.getString(ctx, "message");

                            UUID targetUuid = lastMessaged.get(senderUuid);
                            if (targetUuid == null) {
                                sender.sendMessage(toMM(noReplyTarget));
                                return Command.SINGLE_SUCCESS;
                            }

                            if (targetUuid.equals(CONSOLE_UUID)) {
                                sendToConsole(sender, rawMessage);
                            } else {
                                Player target = server.getPlayer(targetUuid).orElse(null);
                                if (target == null) {
                                    sender.sendMessage(toMM(playerNotFound));
                                    return Command.SINGLE_SUCCESS;
                                }
                                sendMessage(sender, target, rawMessage);
                            }
                            return Command.SINGLE_SUCCESS;
                        })
                )
                .build();
    }

    private void sendMessage(CommandSource sender, Player target, String rawMessage) {
        String senderName = (sender instanceof Player p) ? p.getUsername() : "Konsoli";
        UUID senderUuid = (sender instanceof Player p) ? p.getUniqueId() : CONSOLE_UUID;
        String safeMsg = MiniMessage.miniMessage().escapeTags(rawMessage);
        safeMsg = ChatLinkUtils.formatLinks(safeMsg);

        String toSenderText = formatSender
                .replace("<receiver>", target.getUsername())
                .replace("<message>", safeMsg);
        String toReceiverText = formatReceiver
                .replace("<sender>", senderName)
                .replace("<message>", safeMsg);

        sender.sendMessage(toMM(toSenderText));
        target.sendMessage(toMM(toReceiverText));

        lastMessaged.put(senderUuid, target.getUniqueId());
        lastMessaged.put(target.getUniqueId(), senderUuid);
    }

    private void sendToConsole(CommandSource sender, String rawMessage) {
        String senderName = (sender instanceof Player p) ? p.getUsername() : "Konsoli";
        UUID senderUuid = (sender instanceof Player p) ? p.getUniqueId() : CONSOLE_UUID;
        String safeMsg = MiniMessage.miniMessage().escapeTags(rawMessage);
        safeMsg = ChatLinkUtils.formatLinks(safeMsg);

        String toSenderText = formatSender
                .replace("<receiver>", "Konsoli")
                .replace("<message>", safeMsg);
        String toReceiverText = formatReceiver
                .replace("<sender>", senderName)
                .replace("<message>", safeMsg);

        sender.sendMessage(toMM(toSenderText));
        server.getConsoleCommandSource().sendMessage(toMM(toReceiverText));

        lastMessaged.put(senderUuid, CONSOLE_UUID);
        lastMessaged.put(CONSOLE_UUID, senderUuid);
    }
}

