package net.gahvila.gahvilacore.music.playermusicblocks;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.music.MusicManager;
import net.gahvila.gahvilacore.music.engine.model.Song;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

/**
 * Player-facing /musicblock command for GUI and power-user control.
 */
public class PlayerMusicBlockCommand {

    private final MusicManager musicManager;
    private final PlayerMusicBlockManager manager;
    private final PlayerMusicBlockDialogMenu dialogMenu;

    public PlayerMusicBlockCommand(
            MusicManager musicManager,
            PlayerMusicBlockManager manager,
            PlayerMusicBlockDialogMenu dialogMenu
    ) {
        this.musicManager = musicManager;
        this.manager = manager;
        this.dialogMenu = dialogMenu;
    }

    public void registerCommands(GahvilaCore plugin) {
        plugin.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, commands -> {
            commands.registrar().register(create("musicblock"));
        });
    }

    private LiteralCommandNode<CommandSourceStack> create(String label) {
        return Commands.literal(label)
                .requires(source -> !(source.getSender() instanceof Player p) || PlayerMusicBlockPermissions.canUse(p))
                .executes(this::executeMain)
                .then(Commands.literal("set")
                        .executes(this::executeSetNew)
                        .then(Commands.argument("id", IntegerArgumentType.integer(0))
                                .suggests(this::suggestOwnedIds)
                                .executes(this::executeSetMove)))
                .then(Commands.literal("cancel").executes(this::executeCancel))
                .then(Commands.literal("list").executes(this::executeList))
                .then(Commands.literal("edit")
                        .then(Commands.argument("id", IntegerArgumentType.integer(0))
                                .suggests(this::suggestOwnedIds)
                                .executes(this::executeEdit)))
                .then(Commands.literal("play")
                        .then(Commands.argument("id", IntegerArgumentType.integer(0))
                                .suggests(this::suggestOwnedIds)
                                .executes(ctx -> executeSetPaused(ctx, false))))
                .then(Commands.literal("pause")
                        .then(Commands.argument("id", IntegerArgumentType.integer(0))
                                .suggests(this::suggestOwnedIds)
                                .executes(ctx -> executeSetPaused(ctx, true))))
                .then(Commands.literal("toggle")
                        .then(Commands.argument("id", IntegerArgumentType.integer(0))
                                .suggests(this::suggestOwnedIds)
                                .executes(this::executeToggle)))
                .then(Commands.literal("skip")
                        .then(Commands.argument("id", IntegerArgumentType.integer(0))
                                .suggests(this::suggestOwnedIds)
                                .executes(this::executeSkip)))
                .then(Commands.literal("add")
                        .then(Commands.argument("id", IntegerArgumentType.integer(0))
                                .suggests(this::suggestOwnedIds)
                                .then(Commands.argument("song", StringArgumentType.greedyString())
                                        .suggests(this::suggestServerSongs)
                                        .executes(this::executeAddSong))))
                .then(Commands.literal("remove")
                        .then(Commands.argument("id", IntegerArgumentType.integer(0))
                                .suggests(this::suggestOwnedIds)
                                .then(Commands.argument("song", StringArgumentType.greedyString())
                                        .suggests(this::suggestBlockSongs)
                                        .executes(this::executeRemoveSong))))
                .then(Commands.literal("range")
                        .then(Commands.argument("id", IntegerArgumentType.integer(0))
                                .suggests(this::suggestOwnedIds)
                                .then(Commands.argument("range", IntegerArgumentType.integer(1, PlayerMusicBlockPermissions.ABS_MAX_RANGE))
                                        .executes(this::executeRange))))
                .then(Commands.literal("volume")
                        .then(Commands.argument("id", IntegerArgumentType.integer(0))
                                .suggests(this::suggestOwnedIds)
                                .then(Commands.argument("volume", IntegerArgumentType.integer(0, 100))
                                        .executes(this::executeVolume))))
                .then(Commands.literal("acoustics")
                        .then(Commands.argument("id", IntegerArgumentType.integer(0))
                                .suggests(this::suggestOwnedIds)
                                .then(Commands.argument("enabled", BoolArgumentType.bool())
                                        .executes(this::executeAcoustics))))
                .then(Commands.literal("shuffle")
                        .then(Commands.argument("id", IntegerArgumentType.integer(0))
                                .suggests(this::suggestOwnedIds)
                                .then(Commands.argument("enabled", BoolArgumentType.bool())
                                        .executes(this::executeShuffle))))
                .then(Commands.literal("particles")
                        .then(Commands.argument("id", IntegerArgumentType.integer(0))
                                .suggests(this::suggestOwnedIds)
                                .then(Commands.argument("enabled", BoolArgumentType.bool())
                                        .executes(this::executeParticles))))
                .then(Commands.literal("directional")
                        .then(Commands.argument("id", IntegerArgumentType.integer(0))
                                .suggests(this::suggestOwnedIds)
                                .then(Commands.argument("enabled", BoolArgumentType.bool())
                                        .executes(this::executeDirectional))))
                .then(Commands.literal("delete")
                        .then(Commands.argument("id", IntegerArgumentType.integer(0))
                                .suggests(this::suggestOwnedIds)
                                .executes(this::executeDelete)))
                .build();
    }

    // =========================================================================
    // Tab Suggestions
    // =========================================================================

    private CompletableFuture<Suggestions> suggestOwnedIds(CommandContext<CommandSourceStack> ctx, SuggestionsBuilder builder) {
        if (ctx.getSource().getSender() instanceof Player player) {
            String remaining = builder.getRemaining();
            for (PlayerMusicBlock mb : manager.getBlocksOwnedBy(player.getUniqueId())) {
                String idStr = String.valueOf(mb.getId());
                if (idStr.startsWith(remaining)) {
                    builder.suggest(idStr);
                }
            }
        }
        return builder.buildFuture();
    }

    private CompletableFuture<Suggestions> suggestServerSongs(CommandContext<CommandSourceStack> ctx, SuggestionsBuilder builder) {
        String remaining = builder.getRemainingLowerCase();
        for (Song song : musicManager.getSongs()) {
            String title = song.getMetadata().getTitle();
            if (title.toLowerCase().contains(remaining)) {
                builder.suggest(title);
            }
        }
        return builder.buildFuture();
    }

    private CompletableFuture<Suggestions> suggestBlockSongs(CommandContext<CommandSourceStack> ctx, SuggestionsBuilder builder) {
        if (ctx.getSource().getSender() instanceof Player player) {
            try {
                int id = ctx.getArgument("id", Integer.class);
                PlayerMusicBlock mb = manager.getBlock(player.getUniqueId(), id);
                if (mb != null) {
                    String remaining = builder.getRemainingLowerCase();
                    for (String title : mb.getSongTitles()) {
                        if (title.toLowerCase().contains(remaining)) {
                            builder.suggest(title);
                        }
                    }
                }
            } catch (IllegalArgumentException ignored) {
            }
        }
        return builder.buildFuture();
    }

    // =========================================================================
    // Command Handlers
    // =========================================================================

    private Player requirePlayer(CommandContext<CommandSourceStack> ctx) {
        CommandSender sender = ctx.getSource().getSender();
        if (!(sender instanceof Player player)) {
            sender.sendMessage(toMM("<red>Tämä komento toimii vain pelaajille.</red>"));
            return null;
        }
        if (!PlayerMusicBlockPermissions.canUse(player)) {
            player.sendMessage(toMM("<red>Sinulla ei ole oikeutta käyttää musiikkipalikoita.</red>"));
            return null;
        }
        return player;
    }

    private PlayerMusicBlock requireOwnedBlock(CommandContext<CommandSourceStack> ctx, Player player) {
        int id = ctx.getArgument("id", Integer.class);
        PlayerMusicBlock mb = manager.getBlock(player.getUniqueId(), id);
        if (mb == null) {
            player.sendMessage(toMM("<red>Musiikkipalikkaa <yellow>#" + id + "</yellow> ei löytynyt.</red>"));
            return null;
        }
        return mb;
    }

    private int executeMain(CommandContext<CommandSourceStack> ctx) {
        Player player = requirePlayer(ctx);
        if (player == null) return Command.SINGLE_SUCCESS;
        dialogMenu.showMainMenu(player);
        return Command.SINGLE_SUCCESS;
    }

    private int executeSetNew(CommandContext<CommandSourceStack> ctx) {
        Player player = requirePlayer(ctx);
        if (player == null) return Command.SINGLE_SUCCESS;
        manager.startSetSession(player, null, true);
        return Command.SINGLE_SUCCESS;
    }

    private int executeSetMove(CommandContext<CommandSourceStack> ctx) {
        Player player = requirePlayer(ctx);
        if (player == null) return Command.SINGLE_SUCCESS;
        int id = ctx.getArgument("id", Integer.class);
        manager.startSetSession(player, id, true);
        return Command.SINGLE_SUCCESS;
    }

    private int executeCancel(CommandContext<CommandSourceStack> ctx) {
        Player player = requirePlayer(ctx);
        if (player == null) return Command.SINGLE_SUCCESS;
        if (manager.cancelSetSession(player)) {
            player.sendMessage(toMM("<yellow>Musiikkipalikan sijainnin valinta peruutettu.</yellow>"));
        } else {
            player.sendMessage(toMM("<gray>Sinulla ei ole aktiivista valintaa käynnissä.</gray>"));
        }
        return Command.SINGLE_SUCCESS;
    }

    private int executeList(CommandContext<CommandSourceStack> ctx) {
        Player player = requirePlayer(ctx);
        if (player == null) return Command.SINGLE_SUCCESS;
        List<PlayerMusicBlock> owned = manager.getBlocksOwnedBy(player.getUniqueId());
        int max = PlayerMusicBlockPermissions.getMaxBlocks(player);
        String limitText = max == Integer.MAX_VALUE ? "Rajaton" : String.valueOf(max);

        if (owned.isEmpty()) {
            player.sendMessage(toMM("<yellow>Sinulla ei ole vielä musiikkipalikoita (" + owned.size() + "/" + limitText + "). Luo uusi komennolla <white>/musicblock set</white>.</yellow>"));
            return Command.SINGLE_SUCCESS;
        }

        player.sendMessage(toMM("<gold><b>Omat musiikkipalikat</b></gold> <gray>(" + owned.size() + "/" + limitText + ")</gray>:"));
        for (PlayerMusicBlock mb : owned) {
            String state = mb.isPaused() ? "<red>Tauolla</red>" : (mb.isLoaded() ? "<green>Soi</green>" : "<aqua>Lepää</aqua>");
            String song = mb.getEffectiveCurrentSongTitle() != null ? mb.getEffectiveCurrentSongTitle() : "-";
            player.sendMessage(toMM(
                    "<click:run_command:'/musicblock edit " + mb.getId() + "'><hover:show_text:'<gray>Klikkaa avataksesi valikon</gray>'>"
                            + "<yellow>" + mb.getDisplayLabel() + "</yellow> <gray>("
                            + mb.getBlockX() + ", " + mb.getBlockY() + ", " + mb.getBlockZ() + ")</gray> "
                            + state + " <gray>| Kappale:</gray> <white>" + song.replace("<", "\\<") + "</white>"
                            + "</hover></click>"
            ));
        }
        return Command.SINGLE_SUCCESS;
    }

    private int executeEdit(CommandContext<CommandSourceStack> ctx) {
        Player player = requirePlayer(ctx);
        if (player == null) return Command.SINGLE_SUCCESS;
        PlayerMusicBlock mb = requireOwnedBlock(ctx, player);
        if (mb == null) return 0;
        dialogMenu.openBlockMenuDirect(player, mb);
        return Command.SINGLE_SUCCESS;
    }

    private int executeSetPaused(CommandContext<CommandSourceStack> ctx, boolean paused) {
        Player player = requirePlayer(ctx);
        if (player == null) return Command.SINGLE_SUCCESS;
        PlayerMusicBlock mb = requireOwnedBlock(ctx, player);
        if (mb == null) return 0;

        mb.setPaused(paused);
        if (!paused) {
            manager.tryActivateIfNeeded(mb);
            player.sendMessage(toMM("<green>Musiikkipalikka <yellow>" + mb.getDisplayLabel() + "</yellow> laitettu toistamaan.</green>"));
        } else {
            player.sendMessage(toMM("<yellow>Musiikkipalikka <white>" + mb.getDisplayLabel() + "</white> laitettu tauolle.</yellow>"));
        }
        return Command.SINGLE_SUCCESS;
    }

    private int executeToggle(CommandContext<CommandSourceStack> ctx) {
        Player player = requirePlayer(ctx);
        if (player == null) return Command.SINGLE_SUCCESS;
        PlayerMusicBlock mb = requireOwnedBlock(ctx, player);
        if (mb == null) return 0;
        return executeSetPaused(ctx, !mb.isPaused());
    }

    private int executeSkip(CommandContext<CommandSourceStack> ctx) {
        Player player = requirePlayer(ctx);
        if (player == null) return Command.SINGLE_SUCCESS;
        PlayerMusicBlock mb = requireOwnedBlock(ctx, player);
        if (mb == null) return 0;

        if (!mb.skipSong()) {
            player.sendMessage(toMM("<red>Soittolistalla ei ole kelvollisia kappaleita.</red>"));
            return 0;
        }
        String nextTitle = mb.getEffectiveCurrentSongTitle();
        player.sendMessage(toMM("<green>Ohitettu kappale. Seuraavana: <yellow>" + (nextTitle != null ? nextTitle : "-") + "</yellow>.</green>"));
        return Command.SINGLE_SUCCESS;
    }

    private int executeAddSong(CommandContext<CommandSourceStack> ctx) {
        Player player = requirePlayer(ctx);
        if (player == null) return Command.SINGLE_SUCCESS;
        PlayerMusicBlock mb = requireOwnedBlock(ctx, player);
        if (mb == null) return 0;

        int maxSongs = PlayerMusicBlockPermissions.getMaxPlaylistSize(player);
        if (mb.getSongTitles().size() >= maxSongs) {
            player.sendMessage(toMM("<red>Soittolista on täynnä (max " + maxSongs + ").</red>"));
            return 0;
        }

        String input = ctx.getArgument("song", String.class).trim();
        Song song = findSongCaseInsensitive(input);
        if (song == null) {
            player.sendMessage(toMM("<red>Kappaletta '<yellow>" + input + "</yellow>' ei löytynyt.</red>"));
            return 0;
        }
        String canonicalTitle = song.getMetadata().getTitle();
        if (!mb.addSong(canonicalTitle)) {
            player.sendMessage(toMM("<yellow>Kappale '<white>" + canonicalTitle + "</white>' on jo soittolistalla.</yellow>"));
            return 0;
        }
        manager.tryActivateIfNeeded(mb);
        player.sendMessage(toMM("<green>Lisättiin <yellow>" + canonicalTitle + "</yellow> musiikkipalikalle <white>" + mb.getDisplayLabel() + "</white>.</green>"));
        return Command.SINGLE_SUCCESS;
    }

    private int executeRemoveSong(CommandContext<CommandSourceStack> ctx) {
        Player player = requirePlayer(ctx);
        if (player == null) return Command.SINGLE_SUCCESS;
        PlayerMusicBlock mb = requireOwnedBlock(ctx, player);
        if (mb == null) return 0;

        String input = ctx.getArgument("song", String.class).trim();
        String match = mb.getSongTitles().stream()
                .filter(s -> s.equalsIgnoreCase(input))
                .findFirst()
                .orElse(null);

        if (match == null || !mb.removeSong(match)) {
            player.sendMessage(toMM("<red>Kappaletta '<yellow>" + input + "</yellow>' ei ole tämän palikan soittolistalla.</red>"));
            return 0;
        }
        player.sendMessage(toMM("<yellow>Poistettiin <white>" + match + "</white> musiikkipalikasta <white>" + mb.getDisplayLabel() + "</white>.</yellow>"));
        return Command.SINGLE_SUCCESS;
    }

    private int executeRange(CommandContext<CommandSourceStack> ctx) {
        Player player = requirePlayer(ctx);
        if (player == null) return Command.SINGLE_SUCCESS;
        PlayerMusicBlock mb = requireOwnedBlock(ctx, player);
        if (mb == null) return 0;

        int requested = ctx.getArgument("range", Integer.class);
        int maxRange = PlayerMusicBlockPermissions.getMaxRange(player);
        if (requested > maxRange) {
            player.sendMessage(toMM("<red>Suurin sallittu kantamasi on <yellow>" + maxRange + "m</yellow>.</red>"));
            return 0;
        }
        mb.setRange(requested);
        manager.notifyRangeUpdated(mb);
        manager.tryActivateIfNeeded(mb);
        player.sendMessage(toMM("<green>Kantamaksi asetettu <yellow>" + requested + "m</yellow>.</green>"));
        return Command.SINGLE_SUCCESS;
    }

    private int executeVolume(CommandContext<CommandSourceStack> ctx) {
        Player player = requirePlayer(ctx);
        if (player == null) return Command.SINGLE_SUCCESS;
        PlayerMusicBlock mb = requireOwnedBlock(ctx, player);
        if (mb == null) return 0;

        int requested = ctx.getArgument("volume", Integer.class);
        int maxVol = PlayerMusicBlockPermissions.getMaxVolume(player);
        if (requested > maxVol) {
            player.sendMessage(toMM("<red>Suurin sallittu voimakkuutesi on <yellow>" + maxVol + "%</yellow>.</red>"));
            return 0;
        }
        mb.setVolume(requested);
        player.sendMessage(toMM("<green>Äänenvoimakkuudeksi asetettu <yellow>" + requested + "%</yellow>.</green>"));
        return Command.SINGLE_SUCCESS;
    }

    private int executeAcoustics(CommandContext<CommandSourceStack> ctx) {
        Player player = requirePlayer(ctx);
        if (player == null) return Command.SINGLE_SUCCESS;
        PlayerMusicBlock mb = requireOwnedBlock(ctx, player);
        if (mb == null) return 0;

        boolean enabled = ctx.getArgument("enabled", Boolean.class);
        if (enabled && !PlayerMusicBlockPermissions.canUseRaytracing(player)) {
            player.sendMessage(toMM("<red>Sinulla ei ole oikeutta ottaa akustiikkaa (raytracing) käyttöön.</red>"));
            return 0;
        }
        mb.setAcoustics(enabled);
        player.sendMessage(toMM("<green>Akustiikka asetettu tilaan " + (enabled ? "<gold>päällä</gold>" : "<red>pois</red>") + ".</green>"));
        return Command.SINGLE_SUCCESS;
    }

    private int executeShuffle(CommandContext<CommandSourceStack> ctx) {
        Player player = requirePlayer(ctx);
        if (player == null) return Command.SINGLE_SUCCESS;
        PlayerMusicBlock mb = requireOwnedBlock(ctx, player);
        if (mb == null) return 0;

        boolean enabled = ctx.getArgument("enabled", Boolean.class);
        mb.setShuffle(enabled);
        player.sendMessage(toMM("<green>Sekoitustoisto asetettu tilaan " + (enabled ? "<gold>päällä</gold>" : "<red>pois</red>") + ".</green>"));
        return Command.SINGLE_SUCCESS;
    }

    private int executeParticles(CommandContext<CommandSourceStack> ctx) {
        Player player = requirePlayer(ctx);
        if (player == null) return Command.SINGLE_SUCCESS;
        PlayerMusicBlock mb = requireOwnedBlock(ctx, player);
        if (mb == null) return 0;

        boolean enabled = ctx.getArgument("enabled", Boolean.class);
        mb.setParticlesEnabled(enabled);
        player.sendMessage(toMM("<green>Nuottipartikkelit asetettu tilaan " + (enabled ? "<gold>päällä</gold>" : "<red>pois</red>") + ".</green>"));
        return Command.SINGLE_SUCCESS;
    }

    private int executeDirectional(CommandContext<CommandSourceStack> ctx) {
        Player player = requirePlayer(ctx);
        if (player == null) return Command.SINGLE_SUCCESS;
        PlayerMusicBlock mb = requireOwnedBlock(ctx, player);
        if (mb == null) return 0;

        boolean enabled = ctx.getArgument("enabled", Boolean.class);
        mb.setDirectional(enabled);
        player.sendMessage(toMM("<green>Suuntaääni asetettu tilaan "
                + (enabled ? "<gold>päällä (3D)</gold>" : "<aqua>pois (stereo)</aqua>") + ".</green>"));
        return Command.SINGLE_SUCCESS;
    }

    private int executeDelete(CommandContext<CommandSourceStack> ctx) {
        Player player = requirePlayer(ctx);
        if (player == null) return Command.SINGLE_SUCCESS;
        PlayerMusicBlock mb = requireOwnedBlock(ctx, player);
        if (mb == null) return 0;

        String label = mb.getDisplayLabel();
        manager.deleteBlock(mb);
        player.sendMessage(toMM("<yellow>Musiikkipalikka <white>" + label + "</white> poistettu.</yellow>"));
        return Command.SINGLE_SUCCESS;
    }

    private Song findSongCaseInsensitive(String title) {
        Song exact = musicManager.getSong(title);
        if (exact != null) return exact;
        for (Song song : musicManager.getSongs()) {
            if (song.getMetadata().getTitle().equalsIgnoreCase(title)) {
                return song;
            }
        }
        return null;
    }
}

