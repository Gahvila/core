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
import net.gahvila.gahvilacore.utils.ChatLinkUtils;
import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.Language;
import net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity;
import net.gahvila.gahvilacore.velocity.punish.PunishmentMessages;
import net.gahvila.gahvilacore.velocity.punish.VelocityPunishmentManager;
import net.kyori.adventure.text.minimessage.MiniMessage;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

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
                    ctx.getSource().sendMessage(toMM(localizeMsg(ctx.getSource(), usageMsg, "<red>Usage: /msg <player> <message></red>")));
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
                            ctx.getSource().sendMessage(toMM(localizeMsg(ctx.getSource(), usageMsg, "<red>Usage: /msg <player> <message></red>")));
                            return Command.SINGLE_SUCCESS;
                        })
                        .then(RequiredArgumentBuilder.<CommandSource, String>argument("message", StringArgumentType.greedyString())
                                .executes(ctx -> {
                                    if (!enabled) return Command.SINGLE_SUCCESS;

                                    CommandSource sender = ctx.getSource();
                                    if (isSenderMuted(sender)) {
                                        return Command.SINGLE_SUCCESS;
                                    }
                                    String targetName = StringArgumentType.getString(ctx, "target");
                                    String rawMessage = StringArgumentType.getString(ctx, "message");

                                    Player target = server.getPlayer(targetName).orElse(null);
                                    if (target == null) {
                                        sender.sendMessage(toMM(localizeMsg(sender, playerNotFound, "<red>Player not found or offline.</red>")));
                                        return Command.SINGLE_SUCCESS;
                                    }

                                    if (sender instanceof Player p && p.equals(target)) {
                                        sender.sendMessage(toMM(localizeMsg(sender, cannotMessageSelf, "<red>You cannot send a message to yourself.</red>")));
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
                    ctx.getSource().sendMessage(toMM(localizeMsg(ctx.getSource(), usageReply, "<red>Usage: /r <message></red>")));
                    return Command.SINGLE_SUCCESS;
                })
                .then(RequiredArgumentBuilder.<CommandSource, String>argument("message", StringArgumentType.greedyString())
                        .executes(ctx -> {
                            if (!enabled) return Command.SINGLE_SUCCESS;

                            CommandSource sender = ctx.getSource();
                            if (isSenderMuted(sender)) {
                                return Command.SINGLE_SUCCESS;
                            }
                            UUID senderUuid = (sender instanceof Player p) ? p.getUniqueId() : CONSOLE_UUID;
                            String rawMessage = StringArgumentType.getString(ctx, "message");

                            UUID targetUuid = lastMessaged.get(senderUuid);
                            if (targetUuid == null) {
                                sender.sendMessage(toMM(localizeMsg(sender, noReplyTarget, "<red>You have no one to reply to.</red>")));
                                return Command.SINGLE_SUCCESS;
                            }

                            if (targetUuid.equals(CONSOLE_UUID)) {
                                sendToConsole(sender, rawMessage);
                            } else {
                                Player target = server.getPlayer(targetUuid).orElse(null);
                                if (target == null) {
                                    sender.sendMessage(toMM(localizeMsg(sender, playerNotFound, "<red>Player not found or offline.</red>")));
                                    return Command.SINGLE_SUCCESS;
                                }
                                sendMessage(sender, target, rawMessage);
                            }
                            return Command.SINGLE_SUCCESS;
                        })
                )
                .build();
    }

    private boolean isSenderMuted(CommandSource sender) {
        if (!(sender instanceof Player p)) {
            return false;
        }
        VelocityPunishmentManager pm = plugin.getPunishmentManager();
        if (pm != null && pm.isActiveEnforcement()) {
            var mute = pm.getActiveMute(p);
            if (mute != null) {
                p.sendMessage(PunishmentMessages.muteLayout(mute));
                return true;
            }
        }
        return false;
    }

    private String localizeMsg(CommandSource source, String fiConfigured, String enFallback) {
        if (source instanceof Player p && GahvilaLang.isEnglish(p.getUniqueId())) {
            return enFallback;
        }
        return fiConfigured;
    }

    private void sendMessage(CommandSource sender, Player target, String rawMessage) {
        Language senderLang = sender instanceof Player p ? GahvilaLang.get(p.getUniqueId()) : Language.DEFAULT;
        Language targetLang = GahvilaLang.get(target.getUniqueId());

        String senderName = (sender instanceof Player p) ? p.getUsername() : targetLang.pick("Konsoli", "Console");
        UUID senderUuid = (sender instanceof Player p) ? p.getUniqueId() : CONSOLE_UUID;
        String safeMsg = MiniMessage.miniMessage().escapeTags(rawMessage);
        safeMsg = ChatLinkUtils.formatLinks(safeMsg);

        String senderFmt = senderLang == Language.EN
                ? formatSender.replace(">minä<", ">me<")
                : formatSender;
        String receiverFmt = targetLang == Language.EN
                ? formatReceiver.replace(">minä<", ">me<")
                : formatReceiver;

        String toSenderText = senderFmt
                .replace("<receiver>", target.getUsername())
                .replace("<message>", safeMsg);
        String toReceiverText = receiverFmt
                .replace("<sender>", senderName)
                .replace("<message>", safeMsg);

        sender.sendMessage(toMM(toSenderText));
        target.sendMessage(toMM(toReceiverText));

        lastMessaged.put(senderUuid, target.getUniqueId());
        lastMessaged.put(target.getUniqueId(), senderUuid);
    }

    private void sendToConsole(CommandSource sender, String rawMessage) {
        Language senderLang = sender instanceof Player p ? GahvilaLang.get(p.getUniqueId()) : Language.DEFAULT;
        String senderName = (sender instanceof Player p) ? p.getUsername() : "Konsoli";
        UUID senderUuid = (sender instanceof Player p) ? p.getUniqueId() : CONSOLE_UUID;
        String safeMsg = MiniMessage.miniMessage().escapeTags(rawMessage);
        safeMsg = ChatLinkUtils.formatLinks(safeMsg);

        String senderFmt = senderLang == Language.EN
                ? formatSender.replace(">minä<", ">me<")
                : formatSender;
        String toSenderText = senderFmt
                .replace("<receiver>", senderLang.pick("Konsoli", "Console"))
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

