package net.gahvila.gahvilacore.velocity.discord;

import com.google.gson.*;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import de.leonhard.storage.Yaml;
import net.gahvila.gahvilacore.utils.ChatLinkUtils;
import net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.slf4j.Logger;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

public class VelocityDiscordManager {

    private final GahvilaCoreVelocity plugin;
    private final ProxyServer server;
    private final Logger logger;
    private final Path dataDirectory;

    private final HttpClient httpClient;
    private WebSocket webSocket;
    private ScheduledTask heartbeatTask;
    private ScheduledTask reconnectTask;
    private ScheduledTask presenceTask;
    private volatile boolean shuttingDown = false;
    private volatile boolean authenticated = false;

    private final Queue<String> sendQueue = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean isSending = new AtomicBoolean(false);

    private String token = "";
    private String chatMessage = "**<username>**: <message>";
    private String joinMessage = "**<username>** liittyi palvelimelle.";
    private String leaveMessage = "**<username>** poistui palvelimelta.";
    private String webhookAvatarUrl = "http://cravatar.eu/avatar/<uuid>/128.png";
    private String webhookUsername = "<username>";
    private String webhookMessage = "<message>";
    private boolean showBotMessages = false;
    private boolean showAttachmentsIngame = true;
    private boolean showStickersIngame = true;
    private boolean showActivity = true;
    private String activityText = "pelaa <amount> pelaajan kanssa";
    private boolean enableMentions = true;
    private boolean enableEveryoneAndHere = false;
    private boolean preferWebhook = true;

    // Minecraft display format from Discord
    private String minecraftFormat = "<discord_format> <reply_format><username_format> <yellow>»</yellow> <reset><message><attachments>";
    private String discordFormat = "<color:#5865F2><b>DC</b><reset>";
    private String usernameFormat = "<color:<role_color>><hover:show_text:<username>><nickname></hover><reset>";
    private String mentionFormat = "<color:<role_color>><underlined>@<nickname></underlined></color>";
    private String replyFormat = "<dark_gray><click:open_url:<reply_url>>[<color:#4abdff>←<color:<reply_role_color>><hover:show_text:<reply_username>><reply_nickname></hover><dark_gray>]</click><reset> ";
    private String attachmentFormat = "<dark_gray><click:open_url:<attachment_url>>[<color:#4abdff>Tiedosto<dark_gray>]</click><reset>";
    private String stickerFormat = "<dark_gray><click:open_url:<sticker_url>>[<color:#4abdff>Tarra<dark_gray>]</click><reset>";

    private String channelId = "";
    private String webhookUrl = "";
    private boolean broadcastEvents = true;

    private final Map<String, Map<String, DiscordRole>> guildRoles = new ConcurrentHashMap<>();

    private Integer lastSequence = null;
    private String sessionId = null;
    private String botUserId = null;

    public VelocityDiscordManager(GahvilaCoreVelocity plugin, ProxyServer server, Logger logger, Path dataDirectory) {
        this.plugin = plugin;
        this.server = server;
        this.logger = logger;
        this.dataDirectory = dataDirectory;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    public void init() {
        loadConfig();
        if (hasBotToken()) {
            connectGateway();
        } else {
            logger.info("Discord bot token is not configured in config.yml. Discord Gateway is inactive.");
        }

        // Periodic presence update task (every 60s)
        this.presenceTask = server.getScheduler().buildTask(plugin, this::updatePresence)
                .repeat(60, TimeUnit.SECONDS)
                .schedule();
    }

    public synchronized void reload() {
        logger.info("Reloading Discord configuration...");
        String oldToken = this.token;
        loadConfig();

        if (hasBotToken()) {
            if (!this.token.equals(oldToken) || webSocket == null || webSocket.isInputClosed() || webSocket.isOutputClosed()) {
                cleanupWebSocket();
                connectGateway();
            } else {
                updatePresence();
            }
        } else {
            cleanupWebSocket();
        }
    }

    private synchronized void loadConfig() {
        try {
            Yaml config = new Yaml("config.yml", dataDirectory.toString());

            String rawToken = config.getString("discord.token");
            if (rawToken == null || rawToken.isBlank() || rawToken.equals("token was here")) {
                this.token = "";
            } else {
                this.token = rawToken.replaceAll("^['\"]|['\"]$", "").trim();
                if (this.token.startsWith("Bot ")) {
                    this.token = this.token.substring(4).trim();
                }
            }

            this.chatMessage = config.getOrDefault("discord.messages.chat_message", "**<username>**: <message>");
            this.joinMessage = config.getOrDefault("discord.messages.join_message", "**<username>** liittyi palvelimelle.");
            this.leaveMessage = config.getOrDefault("discord.messages.leave_message", "**<username>** poistui palvelimelta.");

            this.webhookAvatarUrl = config.getOrDefault("discord.webhook.avatar_url", "http://cravatar.eu/avatar/<uuid>/128.png");
            this.webhookUsername = config.getOrDefault("discord.webhook.username", "<username>");
            this.webhookMessage = config.getOrDefault("discord.webhook.message", "<message>");

            this.showBotMessages = config.getOrDefault("discord.show_bot_messages", false);
            this.showAttachmentsIngame = config.getOrDefault("discord.show_attachments_ingame", true);
            this.showStickersIngame = config.getOrDefault("discord.show_stickers_ingame", true);
            this.showActivity = config.getOrDefault("discord.show_activity", true);
            this.activityText = config.getOrDefault("discord.activity_text", "pelaa <amount> pelaajan kanssa");
            this.enableMentions = config.getOrDefault("discord.enable_mentions", true);
            this.enableEveryoneAndHere = config.getOrDefault("discord.enable_everyone_and_here", false);
            this.preferWebhook = config.getOrDefault("discord.prefer_webhook", true);

            this.minecraftFormat = config.getOrDefault("minecraft.format", "<discord_format> <reply_format><username_format> <yellow>»</yellow> <reset><message><attachments>");
            this.discordFormat = config.getOrDefault("minecraft.discord_format", "<color:#5865F2><b>DC</b><reset>");
            this.usernameFormat = config.getOrDefault("minecraft.username_format", "<color:<role_color>><hover:show_text:<username>><nickname></hover><reset>");
            this.mentionFormat = config.getOrDefault("minecraft.mention_format", "<color:<role_color>><underlined>@<nickname></underlined></color>");
            this.replyFormat = config.getOrDefault("minecraft.reply_format", "<dark_gray><click:open_url:<reply_url>>[<color:#4abdff>←<color:<reply_role_color>><hover:show_text:<reply_username>><reply_nickname></hover><dark_gray>]</click><reset> ");
            this.attachmentFormat = config.getOrDefault("minecraft.attachment_format", "<dark_gray><click:open_url:<attachment_url>>[<color:#4abdff>Tiedosto<dark_gray>]</click><reset>");
            this.stickerFormat = config.getOrDefault("minecraft.sticker_format", "<dark_gray><click:open_url:<sticker_url>>[<color:#4abdff>Tarra<dark_gray>]</click><reset>");

            this.channelId = config.getOrDefault("discord.channel_id", "").trim();
            this.webhookUrl = config.getOrDefault("discord.webhook_url", "").trim();
            if (this.webhookUrl.isEmpty()) {
                this.webhookUrl = config.getOrDefault("discord.webhook.url", "").trim();
            }
            this.broadcastEvents = config.getOrDefault("discord.broadcast_events", true);

            // Backward compatibility: read from channels: if present and channel_id / webhook_url are unset
            Object channelsObj = config.get("channels");
            if (channelsObj instanceof List<?> list && !list.isEmpty()) {
                for (Object item : list) {
                    if (item instanceof Map<?, ?> map) {
                        boolean enabled = map.containsKey("enabled") ? Boolean.parseBoolean(String.valueOf(map.get("enabled"))) : true;
                        if (!enabled) continue;
                        if (map.containsKey("broadcast_events")) {
                            this.broadcastEvents = Boolean.parseBoolean(String.valueOf(map.get("broadcast_events")));
                        }
                        Object discordObj = map.get("discord");
                        if (discordObj instanceof Map<?, ?> discordMap) {
                            if (this.channelId.isEmpty()) {
                                this.channelId = getMapString(discordMap, "channel_id", "").trim();
                            }
                            if (this.webhookUrl.isEmpty()) {
                                Object webhookObj = discordMap.get("webhook");
                                if (webhookObj instanceof Map<?, ?> webhookMap) {
                                    this.webhookUrl = getMapString(webhookMap, "url", "").trim();
                                }
                            }
                        }
                        break;
                    }
                }
            }

            logger.info("Loaded Discord bridge configuration (channel_id: {}, webhook: {})",
                    this.channelId.isEmpty() ? "none" : this.channelId,
                    this.webhookUrl.isEmpty() ? "none" : "configured");
        } catch (Exception e) {
            logger.error("Failed to load Discord configuration: {}", e.getMessage(), e);
        }
    }

    private static String getMapString(Map<?, ?> map, String key, String def) {
        if (map == null) return def;
        Object val = map.get(key);
        return val != null ? String.valueOf(val) : def;
    }

    public boolean hasBotToken() {
        return token != null && !token.isBlank();
    }

    public boolean hasChannelId() {
        return channelId != null && !channelId.isBlank();
    }

    public boolean hasWebhook() {
        return webhookUrl != null && !webhookUrl.isBlank();
    }

    // =======================================================
    // Outbound: Minecraft -> Discord
    // =======================================================

    public void onPlayerChat(UUID uuid, String username, String message, String formattedMiniMessage) {
        if (preferWebhook && hasWebhook()) {
            String avatarUrl = webhookAvatarUrl
                    .replace("<uuid>", uuid.toString())
                    .replace("<username>", username);
            String user = webhookUsername
                    .replace("<username>", username);
            String content = webhookMessage
                    .replace("<message>", message);

            sendWebhook(webhookUrl, user, avatarUrl, content);
        } else if (hasBotToken() && hasChannelId()) {
            String content = chatMessage
                    .replace("<username>", username)
                    .replace("<message>", message);
            sendBotMessage(channelId, content);
        }
    }

    public void onPlayerJoin(String username) {
        if (!broadcastEvents || joinMessage == null || joinMessage.isBlank()) return;
        String content = joinMessage.replace("<username>", username);

        // Send event messages using the bot to preserve webhook rate limits
        if (hasBotToken() && hasChannelId()) {
            sendBotMessage(channelId, content);
        } else if (hasWebhook()) {
            sendWebhook(webhookUrl, null, null, content);
        }
        updatePresence();
    }

    public void onPlayerLeave(String username) {
        if (!broadcastEvents || leaveMessage == null || leaveMessage.isBlank()) return;
        String content = leaveMessage.replace("<username>", username);

        // Send event messages using the bot to preserve webhook rate limits
        if (hasBotToken() && hasChannelId()) {
            sendBotMessage(channelId, content);
        } else if (hasWebhook()) {
            sendWebhook(webhookUrl, null, null, content);
        }
        updatePresence();
    }

    private void sendWebhook(String webhookUrl, String username, String avatarUrl, String content) {
        if (webhookUrl == null || webhookUrl.isBlank()) return;

        if (!enableEveryoneAndHere) {
            content = content.replace("@everyone", "@\u200beveryone").replace("@here", "@\u200bhere");
        }

        JsonObject body = new JsonObject();
        body.addProperty("content", content);
        if (username != null && !username.isBlank()) {
            body.addProperty("username", username);
        }
        if (avatarUrl != null && !avatarUrl.isBlank()) {
            body.addProperty("avatar_url", avatarUrl);
        }

        JsonObject allowedMentions = new JsonObject();
        JsonArray parse = new JsonArray();
        if (enableMentions) {
            parse.add("users");
            parse.add("roles");
        }
        allowedMentions.add("parse", parse);
        body.add("allowed_mentions", allowedMentions);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(webhookUrl))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                .timeout(Duration.ofSeconds(10))
                .build();

        httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenAccept(res -> {
                    if (res.statusCode() >= 400) {
                        logger.warn("Discord webhook returned HTTP status {}: {}", res.statusCode(), res.body());
                    }
                })
                .exceptionally(err -> {
                    logger.debug("Failed to send Discord webhook: {}", err.getMessage());
                    return null;
                });
    }

    private void sendBotMessage(String channelId, String content) {
        if (token == null || token.isBlank() || channelId == null || channelId.isBlank()) return;

        if (!enableEveryoneAndHere) {
            content = content.replace("@everyone", "@\u200beveryone").replace("@here", "@\u200bhere");
        }

        JsonObject body = new JsonObject();
        body.addProperty("content", content);

        JsonObject allowedMentions = new JsonObject();
        JsonArray parse = new JsonArray();
        if (enableMentions) {
            parse.add("users");
            parse.add("roles");
        }
        allowedMentions.add("parse", parse);
        body.add("allowed_mentions", allowedMentions);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("https://discord.com/api/v10/channels/" + channelId + "/messages"))
                .header("Authorization", "Bot " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                .timeout(Duration.ofSeconds(10))
                .build();

        httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenAccept(res -> {
                    if (res.statusCode() >= 400) {
                        logger.warn("Discord bot message returned HTTP status {}: {}", res.statusCode(), res.body());
                    }
                })
                .exceptionally(err -> {
                    logger.debug("Failed to send Discord bot message: {}", err.getMessage());
                    return null;
                });
    }

    // =======================================================
    // Inbound: Discord Gateway WebSocket
    // =======================================================

    private synchronized void connectGateway() {
        if (shuttingDown || !hasBotToken()) return;

        cleanupWebSocket();
        logger.info("Connecting to Discord Gateway (v10)...");

        URI gatewayUri = URI.create("wss://gateway.discord.gg/?v=10&encoding=json");
        httpClient.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .buildAsync(gatewayUri, new GatewayListener())
                .thenAccept(ws -> {
                    this.webSocket = ws;
                })
                .exceptionally(err -> {
                    logger.warn("Failed to connect to Discord Gateway: {}", err.getMessage());
                    scheduleReconnect();
                    return null;
                });
    }

    private class GatewayListener implements WebSocket.Listener {
        private final StringBuilder textAccumulator = new StringBuilder();

        @Override
        public void onOpen(WebSocket ws) {
            webSocket = ws;
            authenticated = false;
            logger.info("Connected to Discord Gateway WebSocket.");
            ws.request(1);
            WebSocket.Listener.super.onOpen(ws);
        }

        @Override
        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            textAccumulator.append(data);
            if (last) {
                String completeText = textAccumulator.toString();
                textAccumulator.setLength(0);
                try {
                    handleGatewayMessage(ws, completeText);
                } catch (Exception e) {
                    logger.warn("Error handling Discord Gateway message: {}", e.getMessage());
                }
            }
            ws.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket ws, int statusCode, String reason) {
            authenticated = false;
            if (statusCode == 4014) {
                logger.error("Discord Gateway closed (4014: Disallowed intent(s)). Please enable 'Message Content Intent' in Discord Developer Portal -> Applications -> [Bot] -> Bot -> Privileged Gateway Intents!");
            } else if (statusCode == 4004) {
                logger.error("Discord Gateway closed (4004: Authentication failed). The bot token configured in config.yml is invalid!");
            } else {
                logger.info("Discord Gateway closed ({}: {})", statusCode, reason);
            }
            cleanupWebSocket();
            scheduleReconnect();
            return null;
        }

        @Override
        public void onError(WebSocket ws, Throwable error) {
            authenticated = false;
            logger.warn("Discord Gateway error: {}", error.getMessage());
            cleanupWebSocket();
            scheduleReconnect();
        }
    }

    private synchronized void scheduleReconnect() {
        if (shuttingDown || !hasBotToken()) return;
        if (reconnectTask != null) return;

        logger.info("Scheduling Discord Gateway reconnect in 10 seconds...");
        reconnectTask = server.getScheduler().buildTask(plugin, () -> {
            reconnectTask = null;
            connectGateway();
        }).delay(10, TimeUnit.SECONDS).schedule();
    }

    private synchronized void cleanupWebSocket() {
        authenticated = false;
        if (heartbeatTask != null) {
            heartbeatTask.cancel();
            heartbeatTask = null;
        }
        sendQueue.clear();
        isSending.set(false);
        if (webSocket != null) {
            try {
                webSocket.abort();
            } catch (Exception ignored) {}
            webSocket = null;
        }
    }

    private void sendWsText(String json) {
        if (webSocket == null || webSocket.isOutputClosed()) return;
        sendQueue.offer(json);
        drainSendQueue();
    }

    private void drainSendQueue() {
        WebSocket ws = this.webSocket;
        if (ws == null || ws.isOutputClosed()) {
            sendQueue.clear();
            isSending.set(false);
            return;
        }

        if (isSending.compareAndSet(false, true)) {
            String msg = sendQueue.poll();
            if (msg == null) {
                isSending.set(false);
                return;
            }

            ws.sendText(msg, true).whenComplete((res, ex) -> {
                if (ex != null) {
                    logger.warn("WebSocket send error: {}", ex.getMessage());
                }
                isSending.set(false);
                drainSendQueue();
            });
        }
    }

    private void handleGatewayMessage(WebSocket ws, String rawJson) {
        JsonObject root = JsonParser.parseString(rawJson).getAsJsonObject();
        int op = root.get("op").getAsInt();

        if (root.has("s") && !root.get("s").isJsonNull()) {
            this.lastSequence = root.get("s").getAsInt();
        }

        switch (op) {
            case 10 -> { // HELLO
                long heartbeatInterval = root.getAsJsonObject("d").get("heartbeat_interval").getAsLong();
                logger.info("Received Gateway HELLO (heartbeat interval: {} ms). Identifying...", heartbeatInterval);
                sendIdentify(ws);
                startHeartbeat(heartbeatInterval);
            }
            case 1 -> sendHeartbeat(); // Heartbeat requested
            case 7 -> { // RECONNECT
                logger.info("Discord requested reconnect.");
                cleanupWebSocket();
                scheduleReconnect();
            }
            case 9 -> { // INVALID_SESSION
                logger.warn("Discord session invalidated.");
                this.sessionId = null;
                cleanupWebSocket();
                scheduleReconnect();
            }
            case 11 -> {} // Heartbeat ACK
            case 0 -> { // DISPATCH
                String type = root.get("t").getAsString();
                JsonObject d = root.getAsJsonObject("d");
                handleDispatch(type, d);
            }
        }
    }

    private void startHeartbeat(long intervalMs) {
        if (heartbeatTask != null) {
            heartbeatTask.cancel();
        }
        // Discord spec: initial heartbeat should be sent after intervalMs * jitter
        long initialDelay = Math.max(1000, (long) (intervalMs * 0.75));
        heartbeatTask = server.getScheduler().buildTask(plugin, this::sendHeartbeat)
                .delay(initialDelay, TimeUnit.MILLISECONDS)
                .repeat(intervalMs, TimeUnit.MILLISECONDS)
                .schedule();
    }

    private void sendHeartbeat() {
        if (webSocket == null || webSocket.isOutputClosed()) return;
        JsonObject heartbeat = new JsonObject();
        heartbeat.addProperty("op", 1);
        if (lastSequence != null) {
            heartbeat.addProperty("d", lastSequence);
        } else {
            heartbeat.add("d", JsonNull.INSTANCE);
        }
        sendWsText(heartbeat.toString());
    }

    private void sendIdentify(WebSocket ws) {
        if (ws == null || ws.isOutputClosed()) return;

        JsonObject identify = new JsonObject();
        identify.addProperty("op", 2);

        JsonObject d = new JsonObject();
        d.addProperty("token", token);
        // Intents: GUILDS (1) | GUILD_MESSAGES (512) | MESSAGE_CONTENT (32768) = 33281
        d.addProperty("intents", 33281);

        JsonObject properties = new JsonObject();
        properties.addProperty("os", "linux");
        properties.addProperty("browser", "gahvilacore");
        properties.addProperty("device", "gahvilacore");
        d.add("properties", properties);

        if (showActivity) {
            JsonObject presence = new JsonObject();
            presence.addProperty("status", "online");
            presence.addProperty("afk", false);
            presence.add("since", JsonNull.INSTANCE);
            JsonArray activities = new JsonArray();
            JsonObject act = new JsonObject();
            int count = server.getPlayerCount();
            act.addProperty("name", activityText.replace("<amount>", String.valueOf(count)));
            act.addProperty("type", 0); // Playing
            activities.add(act);
            presence.add("activities", activities);
            d.add("presence", presence);
        }

        identify.add("d", d);
        sendWsText(identify.toString());
    }

    public void updatePresence() {
        if (!authenticated || webSocket == null || webSocket.isOutputClosed() || !showActivity) return;

        int count = server.getPlayerCount();
        String currentActivity = activityText.replace("<amount>", String.valueOf(count));

        JsonObject presenceUpdate = new JsonObject();
        presenceUpdate.addProperty("op", 3);

        JsonObject d = new JsonObject();
        d.addProperty("status", "online");
        d.addProperty("afk", false);
        d.add("since", JsonNull.INSTANCE);

        JsonArray activities = new JsonArray();
        JsonObject act = new JsonObject();
        act.addProperty("name", currentActivity);
        act.addProperty("type", 0); // Playing
        activities.add(act);
        d.add("activities", activities);

        presenceUpdate.add("d", d);
        sendWsText(presenceUpdate.toString());
    }

    private void handleDispatch(String eventType, JsonObject d) {
        switch (eventType) {
            case "READY" -> {
                this.authenticated = true;
                this.sessionId = d.get("session_id").getAsString();
                this.botUserId = d.getAsJsonObject("user").get("id").getAsString();
                String botName = d.getAsJsonObject("user").get("username").getAsString();
                logger.info("Discord Gateway ready! Authenticated as {} ({})", botName, botUserId);
                updatePresence();
            }
            case "GUILD_CREATE" -> {
                String guildId = d.get("id").getAsString();
                Map<String, DiscordRole> rolesMap = new ConcurrentHashMap<>();
                if (d.has("roles")) {
                    for (JsonElement rElem : d.getAsJsonArray("roles")) {
                        JsonObject rObj = rElem.getAsJsonObject();
                        String rId = rObj.get("id").getAsString();
                        String rName = rObj.get("name").getAsString();
                        int color = rObj.get("color").getAsInt();
                        int pos = rObj.get("position").getAsInt();
                        rolesMap.put(rId, new DiscordRole(rId, rName, color, pos));
                    }
                }
                guildRoles.put(guildId, rolesMap);
            }
            case "GUILD_ROLE_CREATE", "GUILD_ROLE_UPDATE" -> {
                if (d.has("guild_id") && d.has("role")) {
                    String guildId = d.get("guild_id").getAsString();
                    JsonObject rObj = d.getAsJsonObject("role");
                    String rId = rObj.get("id").getAsString();
                    String rName = rObj.get("name").getAsString();
                    int color = rObj.get("color").getAsInt();
                    int pos = rObj.get("position").getAsInt();
                    Map<String, DiscordRole> rolesMap = guildRoles.computeIfAbsent(guildId, k -> new ConcurrentHashMap<>());
                    rolesMap.put(rId, new DiscordRole(rId, rName, color, pos));
                }
            }
            case "GUILD_ROLE_DELETE" -> {
                if (d.has("guild_id") && d.has("role_id")) {
                    String guildId = d.get("guild_id").getAsString();
                    String rId = d.get("role_id").getAsString();
                    Map<String, DiscordRole> rolesMap = guildRoles.get(guildId);
                    if (rolesMap != null) {
                        rolesMap.remove(rId);
                    }
                }
            }
            case "MESSAGE_CREATE" -> handleIncomingChatMessage(d);
        }
    }

    private void handleIncomingChatMessage(JsonObject d) {
        // 1. Ignore if sent by webhook (avoids echoes)
        if (d.has("webhook_id") && !d.get("webhook_id").isJsonNull()) {
            return;
        }

        JsonObject author = d.getAsJsonObject("author");
        String authorId = author.get("id").getAsString();

        // 2. Ignore bot messages if disabled or if message was sent by this bot
        if (authorId.equals(botUserId)) {
            return;
        }
        if (author.has("bot") && author.get("bot").getAsBoolean() && !showBotMessages) {
            return;
        }

        // 3. Match channel
        String msgChannelId = d.get("channel_id").getAsString();
        if (this.channelId.isBlank() || !this.channelId.equals(msgChannelId)) {
            return;
        }

        // 4. Resolve username, nickname, role color
        String username = author.get("username").getAsString();
        String nickname = username;
        if (author.has("global_name") && !author.get("global_name").isJsonNull() && !author.get("global_name").getAsString().isBlank()) {
            nickname = author.get("global_name").getAsString();
        }
        if (d.has("member") && !d.get("member").isJsonNull()) {
            JsonObject member = d.getAsJsonObject("member");
            if (member.has("nick") && !member.get("nick").isJsonNull() && !member.get("nick").getAsString().isBlank()) {
                nickname = member.get("nick").getAsString();
            }
        }

        String roleColor = "#ffffff";
        if (d.has("member") && !d.get("member").isJsonNull() && d.has("guild_id")) {
            JsonObject member = d.getAsJsonObject("member");
            String guildId = d.get("guild_id").getAsString();
            Map<String, DiscordRole> rolesMap = guildRoles.get(guildId);
            if (rolesMap != null && member.has("roles")) {
                DiscordRole highestRole = null;
                for (JsonElement rElem : member.getAsJsonArray("roles")) {
                    DiscordRole role = rolesMap.get(rElem.getAsString());
                    if (role != null && role.color != 0) {
                        if (highestRole == null || role.position > highestRole.position) {
                            highestRole = role;
                        }
                    }
                }
                if (highestRole != null) {
                    roleColor = String.format("#%06X", (0xFFFFFF & highestRole.color));
                }
            }
        }

        // 5. Message content and escaping
        String rawContent = d.has("content") ? d.get("content").getAsString() : "";
        if (!enableEveryoneAndHere) {
            rawContent = rawContent.replace("@everyone", "@\u200beveryone").replace("@here", "@\u200bhere");
        }

        // Safely escape MiniMessage tags typed by discord users
        String safeContent = MiniMessage.miniMessage().escapeTags(rawContent);

        // Process mentions if enabled
        if (enableMentions && d.has("mentions")) {
            for (JsonElement mElem : d.getAsJsonArray("mentions")) {
                JsonObject mObj = mElem.getAsJsonObject();
                String mId = mObj.get("id").getAsString();
                String mNick = mObj.has("global_name") && !mObj.get("global_name").isJsonNull()
                        ? mObj.get("global_name").getAsString()
                        : mObj.get("username").getAsString();

                String formattedMention = mentionFormat
                        .replace("<role_color>", "#5865F2")
                        .replace("<nickname>", mNick)
                        .replace("<username>", mObj.get("username").getAsString());

                safeContent = safeContent.replace("<@" + mId + ">", formattedMention)
                        .replace("<@!" + mId + ">", formattedMention)
                        .replace("\\<@" + mId + "\\>", formattedMention)
                        .replace("\\<@!" + mId + "\\>", formattedMention);
            }
        }

        // Format clickable links in message text
        safeContent = ChatLinkUtils.formatLinks(safeContent);

        // 6. Attachments
        StringBuilder attachmentsBuilder = new StringBuilder();
        if (showAttachmentsIngame && d.has("attachments")) {
            for (JsonElement aElem : d.getAsJsonArray("attachments")) {
                JsonObject aObj = aElem.getAsJsonObject();
                String url = aObj.get("url").getAsString();
                String attPart = attachmentFormat.replace("<attachment_url>", url);
                attachmentsBuilder.append(" ").append(attPart);
            }
        }

        // 7. Stickers
        if (showStickersIngame && d.has("sticker_items")) {
            for (JsonElement sElem : d.getAsJsonArray("sticker_items")) {
                JsonObject sObj = sElem.getAsJsonObject();
                String sId = sObj.get("id").getAsString();
                String sUrl = "https://media.discordapp.net/stickers/" + sId + ".png";
                String stickerPart = stickerFormat.replace("<sticker_url>", sUrl);
                attachmentsBuilder.append(" ").append(stickerPart);
            }
        }

        // 8. Reply reference
        String replyPart = "";
        if (d.has("referenced_message") && !d.get("referenced_message").isJsonNull()) {
            JsonObject ref = d.getAsJsonObject("referenced_message");
            String refId = ref.get("id").getAsString();
            JsonObject refAuthor = ref.getAsJsonObject("author");
            String refUsername = refAuthor.get("username").getAsString();
            String refNickname = refAuthor.has("global_name") && !refAuthor.get("global_name").isJsonNull()
                    ? refAuthor.get("global_name").getAsString()
                    : refUsername;
            String guildId = d.has("guild_id") ? d.get("guild_id").getAsString() : "@me";
            String replyUrl = "https://discord.com/channels/" + guildId + "/" + msgChannelId + "/" + refId;

            String refContent = ref.has("content") ? ref.get("content").getAsString() : "";
            if (refContent.length() > 30) {
                refContent = refContent.substring(0, 30) + "...";
            }
            refContent = MiniMessage.miniMessage().escapeTags(refContent);

            replyPart = replyFormat
                    .replace("<reply_url>", replyUrl)
                    .replace("<reply_username>", refUsername)
                    .replace("<reply_nickname>", refNickname)
                    .replace("<reply_role_color>", "#ffffff")
                    .replace("<reply_message>", refContent);
        }

        // 9. Username format
        String userPart = usernameFormat
                .replace("<role_color>", roleColor)
                .replace("<username>", username)
                .replace("<nickname>", nickname);

        // 10. Assemble final message
        String fullString = minecraftFormat
                .replace("<discord_format>", discordFormat)
                .replace("<reply_format>", replyPart)
                .replace("<username_format>", userPart)
                .replace("<message>", safeContent)
                .replace("<attachments>", attachmentsBuilder.toString());

        Component component = toMM(fullString);

        // Broadcast to all proxy players and console
        for (Player p : server.getAllPlayers()) {
            if (plugin.getProfileManager() != null && !plugin.getProfileManager().isDiscordEnabled(p.getUniqueId())) {
                continue;
            }
            p.sendMessage(component);
        }
        server.getConsoleCommandSource().sendMessage(component);
    }

    public synchronized void shutdown() {
        this.shuttingDown = true;
        if (presenceTask != null) {
            presenceTask.cancel();
            presenceTask = null;
        }
        if (reconnectTask != null) {
            reconnectTask.cancel();
            reconnectTask = null;
        }
        cleanupWebSocket();
    }

    public static class DiscordRole {
        public final String id;
        public final String name;
        public final int color;
        public final int position;

        public DiscordRole(String id, String name, int color, int position) {
            this.id = id;
            this.name = name;
            this.color = color;
            this.position = position;
        }
    }
}
