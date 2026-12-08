package net.gahvila.gahvilacore.velocity.server;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.velocitypowered.api.command.BrigadierCommand;
import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.CommandMeta;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import de.leonhard.storage.Yaml;
import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.LangKey;
import net.gahvila.gahvilacore.i18n.Language;
import net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import org.slf4j.Logger;

import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

public class VelocitySlashServerManager {

    private final GahvilaCoreVelocity plugin;
    private final ProxyServer server;
    private final Logger logger;
    private final Path dataDirectory;

    private final List<CommandMeta> registeredMetas = new CopyOnWriteArrayList<>();

    private boolean enabled = true;
    private boolean requirePermission = false;
    private final Map<String, List<String>> configuredAliases = new HashMap<>();

    private String msgAlreadyConnected = "<red>Olet jo yhdistettynä palvelimelle <gold><server></gold>.</red>";
    private String msgConnecting = "<gray>Yhdistetään palvelimelle <gold><server></gold>...</gray>";
    private String msgConnectionFailed = "<red>Yhteys palvelimelle <gold><server></gold> epäonnistui.</red>";
    private String msgConnectionInProgress = "<red>Yhteys palvelimelle on jo muodostumassa...</red>";
    private String msgNoPermission = "<red>Sinulla ei ole oikeutta siirtyä tälle palvelimelle.</red>";

    public VelocitySlashServerManager(GahvilaCoreVelocity plugin, ProxyServer server, Logger logger, Path dataDirectory) {
        this.plugin = plugin;
        this.server = server;
        this.logger = logger;
        this.dataDirectory = dataDirectory;
    }

    private Yaml getConfig() {
        return new Yaml("config.yml", dataDirectory.toString());
    }

    public synchronized void loadConfig() {
        Yaml config = getConfig();

        this.enabled = config.getOrDefault("slash-server.enabled", true);
        this.requirePermission = config.getOrDefault("slash-server.require-permission", false);

        this.msgAlreadyConnected = config.getOrDefault("slash-server.messages.already-connected", "<red>Olet jo yhdistettynä palvelimelle <gold><server></gold>.</red>");
        this.msgConnecting = config.getOrDefault("slash-server.messages.connecting", "<gray>Yhdistetään palvelimelle <gold><server></gold>...</gray>");
        this.msgConnectionFailed = config.getOrDefault("slash-server.messages.connection-failed", "<red>Yhteys palvelimelle <gold><server></gold> epäonnistui.</red>");
        this.msgConnectionInProgress = config.getOrDefault("slash-server.messages.connection-in-progress", "<red>Yhteys palvelimelle on jo muodostumassa...</red>");
        this.msgNoPermission = config.getOrDefault("slash-server.messages.no-permission", "<red>Sinulla ei ole oikeutta siirtyä tälle palvelimelle.</red>");

        this.configuredAliases.clear();
        for (RegisteredServer rs : server.getAllServers()) {
            String sName = rs.getServerInfo().getName();
            List<String> aliases = config.getStringList("slash-server.aliases." + sName);
            if (aliases == null || aliases.isEmpty()) {
                aliases = config.getStringList("slash-server.aliases." + sName.toLowerCase(Locale.ROOT));
            }
            if (aliases != null && !aliases.isEmpty()) {
                configuredAliases.put(sName.toLowerCase(Locale.ROOT), aliases);
            }
        }
    }

    public synchronized void register() {
        unregisterAll();
        loadConfig();

        if (!enabled) {
            logger.info("SlashServer commands are disabled in config.yml.");
            return;
        }

        CommandManager cmdMgr = server.getCommandManager();

        // 1. Register main /server and /servers command
        LiteralCommandNode<CommandSource> serverListNode = createServerListNode();
        CommandMeta serverMeta = cmdMgr.metaBuilder("server")
                .aliases("servers")
                .plugin(plugin)
                .build();
        cmdMgr.register(serverMeta, new BrigadierCommand(serverListNode));
        registeredMetas.add(serverMeta);

        // 2. Register a command for each server (e.g., /survival, /aula, etc.)
        int count = 0;
        for (RegisteredServer targetServer : server.getAllServers()) {
            String serverName = targetServer.getServerInfo().getName();
            String commandName = serverName.toLowerCase(Locale.ROOT);

            List<String> aliases = configuredAliases.getOrDefault(commandName, Collections.emptyList());

            CommandMeta.Builder metaBuilder = cmdMgr.metaBuilder(commandName).plugin(plugin);
            if (!aliases.isEmpty()) {
                metaBuilder.aliases(aliases.toArray(new String[0]));
            }
            CommandMeta meta = metaBuilder.build();

            LiteralCommandNode<CommandSource> node = createServerCommandNode(targetServer, serverName);
            cmdMgr.register(meta, new BrigadierCommand(node));
            registeredMetas.add(meta);
            count++;
        }

        logger.info("Registered {} server shortcut command(s) (SlashServer replacement).", count);
    }

    public synchronized void unregisterAll() {
        CommandManager cmdMgr = server.getCommandManager();
        for (CommandMeta meta : registeredMetas) {
            try {
                cmdMgr.unregister(meta);
            } catch (Exception ignored) {}
        }
        registeredMetas.clear();
    }

    public synchronized void reload() {
        register();
    }

    private LiteralCommandNode<CommandSource> createServerCommandNode(RegisteredServer targetServer, String serverName) {
        return LiteralArgumentBuilder.<CommandSource>literal(serverName.toLowerCase(Locale.ROOT))
                .executes(ctx -> {
                    connectPlayer(ctx.getSource(), targetServer, serverName);
                    return Command.SINGLE_SUCCESS;
                })
                .build();
    }

    private LiteralCommandNode<CommandSource> createServerListNode() {
        return LiteralArgumentBuilder.<CommandSource>literal("server")
                .executes(ctx -> {
                    listServers(ctx.getSource());
                    return Command.SINGLE_SUCCESS;
                })
                .then(RequiredArgumentBuilder.<CommandSource, String>argument("target", StringArgumentType.word())
                        .suggests((ctx, builder) -> {
                            String query = builder.getRemainingLowerCase();
                            server.getAllServers().stream()
                                    .map(s -> s.getServerInfo().getName())
                                    .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(query))
                                    .forEach(builder::suggest);
                            return builder.buildFuture();
                        })
                        .executes(ctx -> {
                            String targetName = StringArgumentType.getString(ctx, "target");
                            RegisteredServer target = server.getServer(targetName).orElse(null);
                            if (target == null) {
                                Language lang = ctx.getSource() instanceof Player p ? GahvilaLang.get(p.getUniqueId()) : Language.DEFAULT;
                                ctx.getSource().sendMessage(toMM(lang.pick(
                                        "<red>Palvelinta '" + GahvilaLang.escape(targetName) + "' ei löytynyt.</red>",
                                        "<red>Server '" + GahvilaLang.escape(targetName) + "' not found.</red>")));
                                return Command.SINGLE_SUCCESS;
                            }
                            connectPlayer(ctx.getSource(), target, target.getServerInfo().getName());
                            return Command.SINGLE_SUCCESS;
                        })
                )
                .build();
    }

    public void connectPlayer(CommandSource source, RegisteredServer targetServer, String serverName) {
        if (!(source instanceof Player player)) {
            source.sendMessage(GahvilaLang.mm(Language.DEFAULT, LangKey.PLAYERS_ONLY));
            return;
        }
        Language lang = GahvilaLang.get(player.getUniqueId());
        String safeServer = GahvilaLang.escape(serverName);

        // Permission check
        if (requirePermission) {
            String lower = serverName.toLowerCase(Locale.ROOT);
            if (!player.hasPermission("gahvilacore.server." + lower) && !player.hasPermission("slashserver." + lower)) {
                player.sendMessage(toMM(lang == Language.EN
                        ? "<red>You do not have permission to join this server.</red>"
                        : msgNoPermission.replace("<server>", safeServer)));
                return;
            }
        }

        // If player is currently held during a server shutdown/restart, redirect cleanly via ReconnectManager
        // instead of creating a competing connection request (which would trigger DisconnectPlayer on the paused kick).
        var reconnectManager = plugin.getReconnectManager();
        if (reconnectManager != null && reconnectManager.isHolding(player.getUniqueId())) {
            reconnectManager.switchHeldPlayer(player, targetServer);
            return;
        }

        // Check if already on this server
        Optional<ServerConnection> currentServerOpt = player.getCurrentServer();
        if (currentServerOpt.isPresent() && currentServerOpt.get().getServerInfo().getName().equalsIgnoreCase(serverName)) {
            player.sendMessage(toMM(lang == Language.EN
                    ? "<red>You are already connected to <yellow>" + safeServer + "</yellow>.</red>"
                    : msgAlreadyConnected.replace("<server>", safeServer)));
            return;
        }

        player.sendMessage(toMM(lang == Language.EN
                ? "<gray>Connecting to <yellow>" + safeServer + "</yellow>...</gray>"
                : msgConnecting.replace("<server>", safeServer)));

        player.createConnectionRequest(targetServer).connect().thenAccept(result -> {
            if (!result.isSuccessful()) {
                switch (result.getStatus()) {
                    case ALREADY_CONNECTED -> {
                        player.sendMessage(toMM(lang == Language.EN
                                ? "<red>You are already connected to <yellow>" + safeServer + "</yellow>.</red>"
                                : msgAlreadyConnected.replace("<server>", safeServer)));
                    }
                    case CONNECTION_IN_PROGRESS -> {
                        player.sendMessage(toMM(lang == Language.EN
                                ? "<red>A server connection is already in progress...</red>"
                                : msgConnectionInProgress));
                    }
                    default -> {
                        if (result.getReasonComponent().isPresent()) {
                            player.sendMessage(result.getReasonComponent().get());
                        } else {
                            player.sendMessage(toMM(lang == Language.EN
                                    ? "<red>Failed to connect to <yellow>" + safeServer + "</yellow>.</red>"
                                    : msgConnectionFailed.replace("<server>", safeServer)));
                        }
                    }
                }
            }
        });
    }

    public void listServers(CommandSource source) {
        Language lang = source instanceof Player p ? GahvilaLang.get(p.getUniqueId()) : Language.DEFAULT;
        String currentServerName = "";
        if (source instanceof Player player) {
            currentServerName = player.getCurrentServer().map(s -> s.getServerInfo().getName()).orElse("");
            if (!currentServerName.isBlank()) {
                source.sendMessage(toMM(lang.pick(
                        "<gray>Olet tällä hetkellä palvelimella: <yellow><b>" + GahvilaLang.escape(currentServerName) + "</b></yellow></gray>",
                        "<gray>You are currently connected to: <yellow><b>" + GahvilaLang.escape(currentServerName) + "</b></yellow></gray>")));
            }
        }

        Component listComp = toMM(lang.pick(
                "<gray>Käytettävissä olevat palvelimet: </gray>",
                "<gray>Available servers: </gray>"));
        boolean first = true;
        for (RegisteredServer rs : server.getAllServers()) {
            String sName = rs.getServerInfo().getName();
            boolean isCurrent = sName.equalsIgnoreCase(currentServerName);

            String color = isCurrent ? "<green>" : "<aqua>";
            Component pill = toMM(color + "<u>[" + GahvilaLang.escape(sName) + "]</u></color>")
                    .clickEvent(ClickEvent.runCommand("/server " + sName))
                    .hoverEvent(HoverEvent.showText(toMM(lang.pick(
                            "<gray>Klikkaa siirtyäksesi palvelimelle <yellow>" + GahvilaLang.escape(sName) + "</yellow></gray>",
                            "<gray>Click to switch to <yellow>" + GahvilaLang.escape(sName) + "</yellow></gray>"))));

            if (!first) {
                listComp = listComp.append(toMM(" "));
            }
            listComp = listComp.append(pill);
            first = false;
        }

        source.sendMessage(listComp);
    }
}

