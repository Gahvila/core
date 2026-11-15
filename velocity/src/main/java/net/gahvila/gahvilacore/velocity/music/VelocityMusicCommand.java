package net.gahvila.gahvilacore.velocity.music;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientChatCommand;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientChatCommandUnsigned;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientCustomClickAction;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.LiteralMessage;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.velocitypowered.api.command.BrigadierCommand;
import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import net.gahvila.gahvilacore.Music.MusicSorting;
import net.gahvila.gahvilacore.Music.engine.model.Song;
import net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static net.gahvila.gahvilacore.Utils.MiniMessageUtils.toMM;

public class VelocityMusicCommand extends PacketListenerAbstract {

    private final GahvilaCoreVelocity plugin;
    private final ProxyServer server;
    private final VelocityMusicManager musicManager;
    private final VelocityMusicDialogMenu dialogMenu;

    public VelocityMusicCommand(GahvilaCoreVelocity plugin, ProxyServer server, VelocityMusicManager musicManager, VelocityMusicDialogMenu dialogMenu) {
        super(PacketListenerPriority.HIGH);
        this.plugin = plugin;
        this.server = server;
        this.musicManager = musicManager;
        this.dialogMenu = dialogMenu;
    }

    private boolean isPackEnabled(Player player) {
        return musicManager.isPackEnabled(player.getUniqueId());
    }

    private void sendPackRequiredMessage(Player player) {
        player.sendMessage(toMM("<red>Sinulla ei ole Gahvila-pakettia käytössä. Ota se käyttöön profiilivalikon asetuksista (<yellow>/profiili</yellow>) kuunnellaksesi musiikkia.</red>"));
    }

    public void register() {
        CommandManager cmdMgr = server.getCommandManager();
        LiteralCommandNode<CommandSource> node = createCommandNode();
        cmdMgr.register(cmdMgr.metaBuilder("music").build(), new BrigadierCommand(node));
        PacketEvents.getAPI().getEventManager().registerListener(this);
    }

    public void unregister() {
        PacketEvents.getAPI().getEventManager().unregisterListener(this);
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        var type = event.getPacketType();
        if (type == PacketType.Play.Client.CHAT_COMMAND) {
            try {
                WrapperPlayClientChatCommand wrapper = new WrapperPlayClientChatCommand(event);
                handleInboundCommand(event, wrapper.getCommand());
            } catch (Exception ignored) {}
        } else if (type == PacketType.Play.Client.CHAT_COMMAND_UNSIGNED) {
            try {
                WrapperPlayClientChatCommandUnsigned wrapper = new WrapperPlayClientChatCommandUnsigned(event);
                handleInboundCommand(event, wrapper.getCommand());
            } catch (Exception ignored) {}
        } else if (type == PacketType.Play.Client.CUSTOM_CLICK_ACTION) {
            try {
                WrapperPlayClientCustomClickAction wrapper = new WrapperPlayClientCustomClickAction(event);
                if (wrapper.getId() != null) {
                    String id = wrapper.getId().toString();
                    if (id.contains("music")) {
                        event.setCancelled(true);
                        if (event.getPlayer() instanceof Player player) {
                            dialogMenu.show(player, musicManager.getPage(player));
                        }
                    }
                }
            } catch (Exception ignored) {}
        }
    }

    private void handleInboundCommand(PacketReceiveEvent event, String cmd) {
        if (cmd == null || cmd.isBlank()) return;
        String clean = cmd.startsWith("/") ? cmd.substring(1).trim() : cmd.trim();
        if (clean.equalsIgnoreCase("music")) {
            event.setCancelled(true);
            if (event.getPlayer() instanceof Player player) {
                if (!isPackEnabled(player)) {
                    sendPackRequiredMessage(player);
                    return;
                }
                dialogMenu.show(player, musicManager.getPage(player));
            }
        } else if (clean.toLowerCase(Locale.ROOT).startsWith("music ")) {
            event.setCancelled(true);
            if (event.getPlayer() instanceof Player player) {
                String sub = clean.substring("music ".length()).trim();
                handleMusicSubcommand(player, sub);
            }
        }
    }

    private void handleMusicSubcommand(Player player, String sub) {
        if (sub.toLowerCase(Locale.ROOT).startsWith("click")) {
            String cleanClick = sub.substring("click".length()).trim();
            String action;
            String args = "";
            int space = cleanClick.indexOf(' ');
            if (space == -1) {
                action = cleanClick;
            } else {
                action = cleanClick.substring(0, space);
                args = cleanClick.substring(space + 1).trim();
            }
            handleClickAction(player, action, args);
            return;
        }

        if (!isPackEnabled(player)) {
            sendPackRequiredMessage(player);
            return;
        }

        String lower = sub.toLowerCase(Locale.ROOT);
        if (lower.equals("play")) {
            var sp = musicManager.getSongPlayer(player);
            if (sp != null && !sp.isPlaying()) {
                musicManager.playSong(player, sp);
                player.sendMessage(toMM("<green>Musiikin toistoa jatketaan."));
            } else {
                dialogMenu.show(player, musicManager.getPage(player));
            }
        } else if (lower.startsWith("play ")) {
            String query = sub.substring(5).trim();
            Song song = musicManager.findSong(query);
            if (song != null) {
                musicManager.clearSongPlayer(player);
                musicManager.createSongPlayer(player, song, 0, true);
                String artist = musicManager.getSongArtist(song);
                String artistSuffix = artist.isBlank() ? "" : " <gray>(" + artist + ")</gray>";
                player.sendMessage(toMM("<white>Laitoit kappaleen <yellow>" + song.getMetadata().getTitle() + "</yellow>" + artistSuffix + " soimaan."));
            } else {
                player.sendMessage(toMM("<red>Kappaletta hakusanalla '" + query + "' ei löytynyt."));
            }
        } else if (lower.equals("pause")) {
            var sp = musicManager.getSongPlayer(player);
            if (sp != null) {
                if (sp.isPlaying()) {
                    musicManager.pauseSong(player, sp);
                    player.sendMessage(toMM("<yellow>Musiikki asetettu tauolle."));
                } else {
                    musicManager.playSong(player, sp);
                    player.sendMessage(toMM("<green>Musiikin toistoa jatketaan."));
                }
            } else {
                player.sendMessage(toMM("<red>Sinulla ei ole aktiivista kappaletta soimassa."));
            }
        } else if (lower.equals("stop")) {
            musicManager.clearSongPlayer(player);
            if (musicManager.getRadioEnabled(player)) {
                musicManager.setRadioEnabled(player, false);
            }
            player.sendMessage(toMM("<red>Musiikin toisto lopetettu."));
        } else if (lower.startsWith("volume")) {
            String arg = sub.length() > 6 ? sub.substring(6).trim() : "";
            try {
                int vol = Integer.parseInt(arg);
                if (vol >= 1 && vol <= 10) {
                    musicManager.setVolume(player, vol);
                    player.sendMessage(toMM("<green>Äänenvoimakkuus asetettu tasolle <yellow>" + vol + "/10</yellow>."));
                } else {
                    player.sendMessage(toMM("<red>Äänenvoimakkuuden tulee olla väliltä 1-10."));
                }
            } catch (Exception e) {
                player.sendMessage(toMM("<red>Käyttö: /music volume <1-10>"));
            }
        } else if (lower.equals("speaker")) {
            boolean newVal = musicManager.toggleSpeakerEnabled(player);
            if (newVal) {
                player.sendMessage(toMM("<green>Kaiutintila kytketty päälle. Lähistöllä samalla palvelimella olevat pelaajat kuulevat musiikkisi."));
            } else {
                player.sendMessage(toMM("<red>Kaiutintila sammutettu."));
            }
        } else if (lower.equals("settings")) {
            dialogMenu.showSettings(player);
        } else if (lower.equals("sort")) {
            MusicSorting sort = musicManager.cycleSorting(player);
            player.sendMessage(toMM("<green>Valikon järjestys: <yellow>" + sort.getDisplayName() + "</yellow>."));
        } else if (lower.equals("crossfade")) {
            boolean cf = musicManager.toggleCrossfade(player);
            player.sendMessage(toMM(cf ? "<green>Crossfade kytketty päälle." : "<red>Crossfade sammutettu."));
        } else if (lower.equals("shuffle") || lower.equals("auto")) {
            boolean at = musicManager.toggleAutoEnabled(player);
            player.sendMessage(toMM(at ? "<green>Jatkuva toisto (Shuffle) kytketty päälle." : "<red>Jatkuva toisto sammutettu."));
        } else if (lower.equals("skip")) {
            var sp = musicManager.getSongPlayer(player);
            if (sp != null) {
                sp.skip();
                player.sendMessage(toMM("<green>Kappale ohitettu."));
            } else if (musicManager.getRadioEnabled(player)) {
                if (player.hasPermission("music.admin.radioskip")) {
                    var rp = musicManager.getRadioPlayer();
                    if (rp != null) {
                        rp.skip();
                        player.sendMessage(toMM("<green>Radio-kappale ohitettu."));
                    }
                } else {
                    player.sendMessage(toMM("<red>Sinulla ei ole oikeutta ohittaa radion kappaletta."));
                }
            } else {
                player.sendMessage(toMM("<red>Sinulla ei ole aktiivista kappaletta soimassa."));
            }
        } else if (lower.equals("radio")) {
            boolean current = musicManager.getRadioEnabled(player);
            musicManager.setRadioEnabled(player, !current);
        } else if (lower.equals("reload")) {
            if (player.hasPermission("music.admin.reload")) {
                player.sendMessage(toMM("<yellow>Ladataan musiikkeja uudelleen..."));
                musicManager.loadSongs(time -> {
                    player.sendMessage(toMM("<green>Musiikit ladattu onnistuneesti (" + time + " ms)."));
                });
            } else {
                player.sendMessage(toMM("<red>Sinulla ei ole oikeutta tähän komentoon."));
            }
        } else {
            Song song = musicManager.findSong(sub);
            if (song != null) {
                musicManager.clearSongPlayer(player);
                musicManager.createSongPlayer(player, song, 0, true);
                String artist = musicManager.getSongArtist(song);
                String artistSuffix = artist.isBlank() ? "" : " <gray>(" + artist + ")</gray>";
                player.sendMessage(toMM("<white>Laitoit kappaleen <yellow>" + song.getMetadata().getTitle() + "</yellow>" + artistSuffix + " soimaan."));
            } else {
                dialogMenu.show(player, musicManager.getPage(player));
            }
        }
    }

    private LiteralCommandNode<CommandSource> createCommandNode() {
        return LiteralArgumentBuilder.<CommandSource>literal("music")
                .executes(ctx -> {
                    if (ctx.getSource() instanceof Player player) {
                        if (!isPackEnabled(player)) {
                            sendPackRequiredMessage(player);
                            return Command.SINGLE_SUCCESS;
                        }
                        dialogMenu.show(player, musicManager.getPage(player));
                    } else {
                        ctx.getSource().sendMessage(toMM("<red>Vain pelaajat voivat avata musiikkivalikon."));
                    }
                    return Command.SINGLE_SUCCESS;
                })
                // Unified internal action handler for Dialog UI clicks
                .then(LiteralArgumentBuilder.<CommandSource>literal("click")
                        .then(RequiredArgumentBuilder.<CommandSource, String>argument("action", StringArgumentType.word())
                                .executes(ctx -> {
                                    if (ctx.getSource() instanceof Player player) {
                                        if (!isPackEnabled(player)) {
                                            sendPackRequiredMessage(player);
                                            return Command.SINGLE_SUCCESS;
                                        }
                                        String action = StringArgumentType.getString(ctx, "action");
                                        handleClickAction(player, action, "");
                                    }
                                    return Command.SINGLE_SUCCESS;
                                })
                                .then(RequiredArgumentBuilder.<CommandSource, String>argument("args", StringArgumentType.greedyString())
                                        .executes(ctx -> {
                                            if (ctx.getSource() instanceof Player player) {
                                                if (!isPackEnabled(player)) {
                                                    sendPackRequiredMessage(player);
                                                    return Command.SINGLE_SUCCESS;
                                                }
                                                String action = StringArgumentType.getString(ctx, "action");
                                                String args = StringArgumentType.getString(ctx, "args");
                                                handleClickAction(player, action, args);
                                            }
                                            return Command.SINGLE_SUCCESS;
                                        })
                                )
                        )
                )
                // --- Player Chat / Direct Commands ---
                .then(LiteralArgumentBuilder.<CommandSource>literal("play")
                        .executes(ctx -> {
                            if (ctx.getSource() instanceof Player player) {
                                if (!isPackEnabled(player)) {
                                    sendPackRequiredMessage(player);
                                    return Command.SINGLE_SUCCESS;
                                }
                                var sp = musicManager.getSongPlayer(player);
                                if (sp != null && !sp.isPlaying()) {
                                    musicManager.playSong(player, sp);
                                    player.sendMessage(toMM("<green>Musiikin toistoa jatketaan."));
                                } else {
                                    dialogMenu.show(player, musicManager.getPage(player));
                                }
                            }
                            return Command.SINGLE_SUCCESS;
                        })
                        .then(RequiredArgumentBuilder.<CommandSource, String>argument("title", StringArgumentType.greedyString())
                                .suggests((ctx, builder) -> {
                                    String remaining = builder.getRemaining();
                                    String query = remaining.trim().toLowerCase(Locale.ROOT);

                                    Set<String> suggestedTitles = new HashSet<>();

                                    if (query.isEmpty()) {
                                        for (Song song : musicManager.getSongs()) {
                                            String title = song.getMetadata().getTitle();
                                            if (title == null || title.isBlank()) continue;
                                            if (suggestedTitles.add(title.toLowerCase(Locale.ROOT))) {
                                                String artist = musicManager.getSongArtist(song);
                                                String tooltip = artist.isBlank()
                                                        ? VelocityMusicManager.songLength(song)
                                                        : artist + " • " + VelocityMusicManager.songLength(song);
                                                builder.suggest(title, new LiteralMessage(tooltip));
                                            }
                                        }
                                        return builder.buildFuture();
                                    }

                                    List<Song> ranked = musicManager.searchSongs(query);

                                    for (Song song : ranked) {
                                        String title = song.getMetadata().getTitle();
                                        if (title == null || title.isBlank()) continue;

                                        if (suggestedTitles.add(title.toLowerCase(Locale.ROOT))) {
                                            String artist = musicManager.getSongArtist(song);
                                            String duration = VelocityMusicManager.songLength(song);
                                            String tooltip = artist.isBlank() ? duration : artist + " • " + duration;
                                            builder.suggest(title, new LiteralMessage(tooltip));
                                        }
                                    }

                                    return builder.buildFuture();
                                })
                                .executes(ctx -> {
                                    if (ctx.getSource() instanceof Player player) {
                                        if (!isPackEnabled(player)) {
                                            sendPackRequiredMessage(player);
                                            return Command.SINGLE_SUCCESS;
                                        }
                                        String query = StringArgumentType.getString(ctx, "title");
                                        Song song = musicManager.findSong(query);
                                        if (song != null) {
                                            musicManager.clearSongPlayer(player);
                                            musicManager.createSongPlayer(player, song, 0, true);
                                            String artist = musicManager.getSongArtist(song);
                                            String artistSuffix = artist.isBlank() ? "" : " <gray>(" + artist + ")</gray>";
                                            player.sendMessage(toMM("<white>Laitoit kappaleen <yellow>" + song.getMetadata().getTitle() + "</yellow>" + artistSuffix + " soimaan."));
                                        } else {
                                            player.sendMessage(toMM("<red>Kappaletta hakusanalla '" + query + "' ei löytynyt."));
                                        }
                                    }
                                    return Command.SINGLE_SUCCESS;
                                })
                        )
                )
                .then(LiteralArgumentBuilder.<CommandSource>literal("pause")
                        .executes(ctx -> {
                            if (ctx.getSource() instanceof Player player) {
                                if (!isPackEnabled(player)) {
                                    sendPackRequiredMessage(player);
                                    return Command.SINGLE_SUCCESS;
                                }
                                var sp = musicManager.getSongPlayer(player);
                                if (sp != null) {
                                    if (sp.isPlaying()) {
                                        musicManager.pauseSong(player, sp);
                                        player.sendMessage(toMM("<yellow>Musiikki asetettu tauolle."));
                                    } else {
                                        musicManager.playSong(player, sp);
                                        player.sendMessage(toMM("<green>Musiikin toistoa jatketaan."));
                                    }
                                } else {
                                    player.sendMessage(toMM("<red>Sinulla ei ole aktiivista kappaletta soimassa."));
                                }
                            }
                            return Command.SINGLE_SUCCESS;
                        })
                )
                .then(LiteralArgumentBuilder.<CommandSource>literal("stop")
                        .executes(ctx -> {
                            if (ctx.getSource() instanceof Player player) {
                                if (!isPackEnabled(player)) {
                                    sendPackRequiredMessage(player);
                                    return Command.SINGLE_SUCCESS;
                                }
                                musicManager.clearSongPlayer(player);
                                if (musicManager.getRadioEnabled(player)) {
                                    musicManager.setRadioEnabled(player, false);
                                }
                                player.sendMessage(toMM("<red>Musiikin toisto lopetettu."));
                            }
                            return Command.SINGLE_SUCCESS;
                        })
                )
                .then(LiteralArgumentBuilder.<CommandSource>literal("volume")
                        .then(RequiredArgumentBuilder.<CommandSource, Integer>argument("level", IntegerArgumentType.integer(1, 10))
                                .executes(ctx -> {
                                    if (ctx.getSource() instanceof Player player) {
                                        if (!isPackEnabled(player)) {
                                            sendPackRequiredMessage(player);
                                            return Command.SINGLE_SUCCESS;
                                        }
                                        int vol = IntegerArgumentType.getInteger(ctx, "level");
                                        musicManager.setVolume(player, vol);
                                        player.sendMessage(toMM("<green>Äänenvoimakkuus asetettu tasolle <yellow>" + vol + "/10</yellow>."));
                                    }
                                    return Command.SINGLE_SUCCESS;
                                })
                        )
                )
                .then(LiteralArgumentBuilder.<CommandSource>literal("speaker")
                        .executes(ctx -> {
                            if (ctx.getSource() instanceof Player player) {
                                if (!isPackEnabled(player)) {
                                    sendPackRequiredMessage(player);
                                    return Command.SINGLE_SUCCESS;
                                }
                                boolean newVal = musicManager.toggleSpeakerEnabled(player);
                                if (newVal) {
                                    player.sendMessage(toMM("<green>Kaiutintila kytketty päälle. Lähistöllä samalla palvelimella olevat pelaajat kuulevat musiikkisi."));
                                } else {
                                    player.sendMessage(toMM("<red>Kaiutintila sammutettu."));
                                }
                            }
                            return Command.SINGLE_SUCCESS;
                        })
                )
                .then(LiteralArgumentBuilder.<CommandSource>literal("settings")
                        .executes(ctx -> {
                            if (ctx.getSource() instanceof Player player) {
                                if (!isPackEnabled(player)) {
                                    sendPackRequiredMessage(player);
                                    return Command.SINGLE_SUCCESS;
                                }
                                dialogMenu.showSettings(player);
                            }
                            return Command.SINGLE_SUCCESS;
                        })
                )
                .then(LiteralArgumentBuilder.<CommandSource>literal("sort")
                        .executes(ctx -> {
                            if (ctx.getSource() instanceof Player player) {
                                if (!isPackEnabled(player)) {
                                    sendPackRequiredMessage(player);
                                    return Command.SINGLE_SUCCESS;
                                }
                                MusicSorting sort = musicManager.cycleSorting(player);
                                player.sendMessage(toMM("<green>Valikon järjestys: <yellow>" + sort.getDisplayName() + "</yellow>."));
                            }
                            return Command.SINGLE_SUCCESS;
                        })
                )
                .then(LiteralArgumentBuilder.<CommandSource>literal("crossfade")
                        .executes(ctx -> {
                            if (ctx.getSource() instanceof Player player) {
                                if (!isPackEnabled(player)) {
                                    sendPackRequiredMessage(player);
                                    return Command.SINGLE_SUCCESS;
                                }
                                boolean cf = musicManager.toggleCrossfade(player);
                                player.sendMessage(toMM(cf ? "<green>Crossfade kytketty päälle." : "<red>Crossfade sammutettu."));
                            }
                            return Command.SINGLE_SUCCESS;
                        })
                )
                .then(LiteralArgumentBuilder.<CommandSource>literal("shuffle")
                        .executes(ctx -> {
                            if (ctx.getSource() instanceof Player player) {
                                if (!isPackEnabled(player)) {
                                    sendPackRequiredMessage(player);
                                    return Command.SINGLE_SUCCESS;
                                }
                                boolean at = musicManager.toggleAutoEnabled(player);
                                player.sendMessage(toMM(at ? "<green>Jatkuva toisto (Shuffle) kytketty päälle." : "<red>Jatkuva toisto sammutettu."));
                            }
                            return Command.SINGLE_SUCCESS;
                        })
                )
                .then(LiteralArgumentBuilder.<CommandSource>literal("skip")
                        .executes(ctx -> {
                            if (ctx.getSource() instanceof Player player) {
                                if (!isPackEnabled(player)) {
                                    sendPackRequiredMessage(player);
                                    return Command.SINGLE_SUCCESS;
                                }
                                var sp = musicManager.getSongPlayer(player);
                                if (sp != null) {
                                    sp.skip();
                                    player.sendMessage(toMM("<green>Kappale ohitettu."));
                                } else if (musicManager.getRadioEnabled(player)) {
                                    if (player.hasPermission("music.admin.radioskip")) {
                                        var rp = musicManager.getRadioPlayer();
                                        if (rp != null) {
                                            rp.skip();
                                            player.sendMessage(toMM("<green>Radio-kappale ohitettu."));
                                        }
                                    } else {
                                        player.sendMessage(toMM("<red>Sinulla ei ole oikeutta ohittaa radion kappaletta."));
                                    }
                                } else {
                                    player.sendMessage(toMM("<red>Sinulla ei ole aktiivista kappaletta soimassa."));
                                }
                            }
                            return Command.SINGLE_SUCCESS;
                        })
                )
                .then(LiteralArgumentBuilder.<CommandSource>literal("radio")
                        .executes(ctx -> {
                            if (ctx.getSource() instanceof Player player) {
                                if (!isPackEnabled(player)) {
                                    sendPackRequiredMessage(player);
                                    return Command.SINGLE_SUCCESS;
                                }
                                boolean current = musicManager.getRadioEnabled(player);
                                musicManager.setRadioEnabled(player, !current);
                            }
                            return Command.SINGLE_SUCCESS;
                        })
                )
                .then(LiteralArgumentBuilder.<CommandSource>literal("reload")
                        .requires(src -> src.hasPermission("music.admin.reload"))
                        .executes(ctx -> {
                            ctx.getSource().sendMessage(toMM("<yellow>Ladataan musiikkeja uudelleen..."));
                            musicManager.loadSongs(time -> {
                                ctx.getSource().sendMessage(toMM("<green>Musiikit ladattu onnistuneesti (" + time + " ms)."));
                            });
                            return Command.SINGLE_SUCCESS;
                        })
                )
                .build();
    }

    public void handleClickAction(Player player, String action, String args) {
        String act = action.toLowerCase(Locale.ROOT);
        if ("close".equals(act)) {
            dialogMenu.close(player);
            return;
        }

        if (!isPackEnabled(player)) {
            sendPackRequiredMessage(player);
            return;
        }
        switch (act) {
            case "play" -> {
                Song song = musicManager.findSong(args);
                if (song != null) {
                    musicManager.clearSongPlayer(player);
                    musicManager.createSongPlayer(player, song, 0, true);
                    String artist = musicManager.getSongArtist(song);
                    String artistSuffix = artist.isBlank() ? "" : " <gray>(" + artist + ")</gray>";
                    player.sendMessage(toMM("<white>Laitoit kappaleen <yellow>" + song.getMetadata().getTitle() + "</yellow>" + artistSuffix + " soimaan."));
                } else {
                    player.sendMessage(toMM("<red>Kappaletta hakusanalla '" + args + "' ei löytynyt."));
                }
                dialogMenu.show(player, musicManager.getPage(player));
            }
            case "pause" -> {
                var sp = musicManager.getSongPlayer(player);
                if (sp != null) {
                    if (sp.isPlaying()) {
                        musicManager.pauseSong(player, sp);
                    } else {
                        musicManager.playSong(player, sp);
                    }
                }
                dialogMenu.show(player, musicManager.getPage(player));
            }
            case "stop" -> {
                musicManager.clearSongPlayer(player);
                if (musicManager.getRadioEnabled(player)) {
                    musicManager.setRadioEnabled(player, false);
                }
                dialogMenu.show(player, musicManager.getPage(player));
            }
            case "volume" -> {
                try {
                    int vol = Integer.parseInt(args.trim());
                    musicManager.setVolume(player, vol);
                } catch (Exception ignored) {}
                dialogMenu.showSettings(player);
            }
            case "radio" -> {
                boolean current = musicManager.getRadioEnabled(player);
                musicManager.setRadioEnabled(player, !current);
                dialogMenu.show(player, 0);
            }
            case "speaker" -> {
                boolean newVal = musicManager.toggleSpeakerEnabled(player);
                if (newVal) {
                    player.sendMessage(toMM("<green>Kaiutintila kytketty päälle. Lähistöllä samalla palvelimella olevat pelaajat kuulevat musiikkisi."));
                } else {
                    player.sendMessage(toMM("<red>Kaiutintila sammutettu."));
                }
                if ("settings".equalsIgnoreCase(args.trim())) {
                    dialogMenu.showSettings(player);
                } else {
                    dialogMenu.show(player, musicManager.getPage(player));
                }
            }
            case "settings" -> {
                dialogMenu.showSettings(player);
            }
            case "sort" -> {
                musicManager.cycleSorting(player);
                dialogMenu.showSettings(player);
            }
            case "crossfade" -> {
                musicManager.toggleCrossfade(player);
                dialogMenu.showSettings(player);
            }
            case "shuffle", "auto" -> {
                musicManager.toggleAutoEnabled(player);
                dialogMenu.showSettings(player);
            }
            case "page" -> {
                try {
                    int page = Integer.parseInt(args.trim());
                    dialogMenu.show(player, page);
                } catch (Exception e) {
                    dialogMenu.show(player, 0);
                }
            }
            case "close" -> {
                dialogMenu.close(player);
            }
        }
    }
}
