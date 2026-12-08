package net.gahvila.gahvilacore.minestom.music;

import net.gahvila.gahvilacore.music.engine.model.Song;
import net.gahvila.gahvilacore.music.musicblocks.PermissionSubject;
import net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockCore;
import net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockPermissionSpec;
import net.gahvila.gahvilacore.minestom.permission.MinestomPermissionProvider;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

/**
 * Minestom {@code /musicblock} command with full parity with Paper's {@code PlayerMusicBlockCommand}.
 */
public class MinestomPlayerMusicBlockCommand extends Command {

    private final MinestomMusicManager musicManager;
    private final MinestomPlayerMusicBlockManager manager;
    private final MinestomPlayerMusicBlockDialogMenu dialogMenu;
    private final MinestomPermissionProvider permissions;

    public MinestomPlayerMusicBlockCommand(
            MinestomMusicManager musicManager,
            MinestomPlayerMusicBlockManager manager,
            MinestomPlayerMusicBlockDialogMenu dialogMenu,
            MinestomPermissionProvider permissions
    ) {
        super("musicblock");
        this.musicManager = musicManager;
        this.manager = manager;
        this.dialogMenu = dialogMenu;
        this.permissions = permissions;

        setCondition((sender, commandString) ->
                !(sender instanceof Player p) || PlayerMusicBlockPermissionSpec.canUse(permissions.toSubject(p)));

        // /musicblock (opens main Dialog UI)
        setDefaultExecutor((sender, ctx) -> {
            Player player = requirePlayer(sender);
            if (player != null) {
                dialogMenu.showMainMenu(player);
            }
        });

        var idArg = ArgumentType.Integer("id").min(0);
        idArg.setSuggestionCallback((sender, ctx, suggestion) -> {
            if (sender instanceof Player player) {
                String rem = lastToken(suggestion.getInput());
                for (PlayerMusicBlockCore mb : manager.getBlocksOwnedBy(player.getUuid())) {
                    String s = String.valueOf(mb.getId());
                    if (s.startsWith(rem)) {
                        suggestion.addEntry(new SuggestionEntry(s));
                    }
                }
            }
        });

        // set [id]
        addSyntax((sender, ctx) -> {
            Player player = requirePlayer(sender);
            if (player != null) manager.startSetSession(player, null, true);
        }, ArgumentType.Literal("set"));

        addSyntax((sender, ctx) -> {
            Player player = requirePlayer(sender);
            if (player != null) manager.startSetSession(player, ctx.get(idArg), true);
        }, ArgumentType.Literal("set"), idArg);

        // cancel
        addSyntax((sender, ctx) -> {
            Player player = requirePlayer(sender);
            if (player == null) return;
            if (manager.cancelSetSession(player)) {
                player.sendMessage(toMM("<yellow>Musiikkipalikan sijainnin valinta peruutettu.</yellow>"));
            } else {
                player.sendMessage(toMM("<gray>Sinulla ei ole aktiivista valintaa käynnissä.</gray>"));
            }
        }, ArgumentType.Literal("cancel"));

        // list
        addSyntax((sender, ctx) -> {
            Player player = requirePlayer(sender);
            if (player != null) executeList(player);
        }, ArgumentType.Literal("list"));

        // edit <id>
        addSyntax((sender, ctx) -> {
            Player player = requirePlayer(sender);
            if (player == null) return;
            PlayerMusicBlockCore mb = requireOwnedBlock(player, ctx.get(idArg));
            if (mb != null) dialogMenu.openBlockMenuDirect(player, mb);
        }, ArgumentType.Literal("edit"), idArg);

        // play / pause / toggle / skip / delete
        addSyntax((sender, ctx) -> setPaused(sender, ctx.get(idArg), false), ArgumentType.Literal("play"), idArg);
        addSyntax((sender, ctx) -> setPaused(sender, ctx.get(idArg), true), ArgumentType.Literal("pause"), idArg);

        addSyntax((sender, ctx) -> {
            Player player = requirePlayer(sender);
            if (player == null) return;
            PlayerMusicBlockCore mb = requireOwnedBlock(player, ctx.get(idArg));
            if (mb != null) setPaused(sender, mb.getId(), !mb.isPaused());
        }, ArgumentType.Literal("toggle"), idArg);

        addSyntax((sender, ctx) -> {
            Player player = requirePlayer(sender);
            if (player == null) return;
            PlayerMusicBlockCore mb = requireOwnedBlock(player, ctx.get(idArg));
            if (mb == null) return;
            if (!mb.skipSong()) {
                player.sendMessage(toMM("<red>Soittolistalla ei ole kelvollisia kappaleita.</red>"));
                return;
            }
            String nextTitle = mb.getEffectiveCurrentSongTitle();
            player.sendMessage(toMM("<green>Ohitettu kappale. Seuraavana: <yellow>" + (nextTitle != null ? nextTitle : "-") + "</yellow>.</green>"));
        }, ArgumentType.Literal("skip"), idArg);

        addSyntax((sender, ctx) -> {
            Player player = requirePlayer(sender);
            if (player == null) return;
            PlayerMusicBlockCore mb = requireOwnedBlock(player, ctx.get(idArg));
            if (mb == null) return;
            String label = mb.getDisplayLabel();
            manager.deleteBlock(mb);
            player.sendMessage(toMM("<yellow>Musiikkipalikka <white>" + label + "</white> poistettu.</yellow>"));
        }, ArgumentType.Literal("delete"), idArg);

        // add <id> <song...>
        var serverSongArg = ArgumentType.StringArray("song");
        serverSongArg.setSuggestionCallback((sender, ctx, suggestion) -> {
            String rem = lastToken(suggestion.getInput()).toLowerCase(Locale.ROOT);
            for (Song s : musicManager.getSongs()) {
                String title = s.getMetadata().getTitle();
                if (title.toLowerCase(Locale.ROOT).contains(rem)) {
                    suggestion.addEntry(new SuggestionEntry(title));
                }
            }
        });
        addSyntax((sender, ctx) -> {
            Player player = requirePlayer(sender);
            if (player == null) return;
            PlayerMusicBlockCore mb = requireOwnedBlock(player, ctx.get(idArg));
            if (mb == null) return;
            int maxSongs = PlayerMusicBlockPermissionSpec.getMaxPlaylistSize(permissions.toSubject(player));
            if (mb.getSongTitles().size() >= maxSongs) {
                player.sendMessage(toMM("<red>Soittolista on täynnä (max " + maxSongs + ").</red>"));
                return;
            }
            String input = String.join(" ", ctx.get(serverSongArg)).trim();
            Song song = musicManager.getCatalog().findSongCaseInsensitive(input);
            if (song == null) {
                player.sendMessage(toMM("<red>Kappaletta '<yellow>" + input + "</yellow>' ei löytynyt.</red>"));
                return;
            }
            String canonicalTitle = song.getMetadata().getTitle();
            if (!mb.addSong(canonicalTitle)) {
                player.sendMessage(toMM("<yellow>Kappale '<white>" + canonicalTitle + "</white>' on jo soittolistalla.</yellow>"));
                return;
            }
            manager.tryActivateIfNeeded(mb);
            player.sendMessage(toMM("<green>Lisättiin <yellow>" + canonicalTitle + "</yellow> musiikkipalikalle <white>" + mb.getDisplayLabel() + "</white>.</green>"));
        }, ArgumentType.Literal("add"), idArg, serverSongArg);

        // remove <id> <song...>
        var blockSongArg = ArgumentType.StringArray("song");
        blockSongArg.setSuggestionCallback((sender, ctx, suggestion) -> {
            if (sender instanceof Player player) {
                Integer id = ctx.get(idArg);
                PlayerMusicBlockCore mb = id != null ? manager.getBlock(player.getUuid(), id) : null;
                if (mb != null) {
                    String rem = lastToken(suggestion.getInput()).toLowerCase(Locale.ROOT);
                    for (String title : mb.getSongTitles()) {
                        if (title.toLowerCase(Locale.ROOT).contains(rem)) {
                            suggestion.addEntry(new SuggestionEntry(title));
                        }
                    }
                }
            }
        });
        addSyntax((sender, ctx) -> {
            Player player = requirePlayer(sender);
            if (player == null) return;
            PlayerMusicBlockCore mb = requireOwnedBlock(player, ctx.get(idArg));
            if (mb == null) return;
            String input = String.join(" ", ctx.get(blockSongArg)).trim();
            String match = mb.getSongTitles().stream()
                    .filter(s -> s.equalsIgnoreCase(input))
                    .findFirst()
                    .orElse(null);
            if (match == null || !mb.removeSong(match)) {
                player.sendMessage(toMM("<red>Kappaletta '<yellow>" + input + "</yellow>' ei ole tämän palikan soittolistalla.</red>"));
                return;
            }
            player.sendMessage(toMM("<yellow>Poistettiin <white>" + match + "</white> musiikkipalikasta <white>" + mb.getDisplayLabel() + "</white>.</yellow>"));
        }, ArgumentType.Literal("remove"), idArg, blockSongArg);

        // range <id> <range>
        var rangeArg = ArgumentType.Integer("range").between(1, PlayerMusicBlockPermissionSpec.ABS_MAX_RANGE);
        addSyntax((sender, ctx) -> {
            Player player = requirePlayer(sender);
            if (player == null) return;
            PlayerMusicBlockCore mb = requireOwnedBlock(player, ctx.get(idArg));
            if (mb == null) return;
            int requested = ctx.get(rangeArg);
            int maxRange = PlayerMusicBlockPermissionSpec.getMaxRange(permissions.toSubject(player));
            if (requested > maxRange) {
                player.sendMessage(toMM("<red>Suurin sallittu kantamasi on <yellow>" + maxRange + "m</yellow>.</red>"));
                return;
            }
            mb.setRange(requested);
            manager.notifyRangeUpdated(mb);
            manager.tryActivateIfNeeded(mb);
            player.sendMessage(toMM("<green>Kantamaksi asetettu <yellow>" + requested + "m</yellow>.</green>"));
        }, ArgumentType.Literal("range"), idArg, rangeArg);

        // volume <id> <volume>
        var volArg = ArgumentType.Integer("volume").between(0, 100);
        addSyntax((sender, ctx) -> {
            Player player = requirePlayer(sender);
            if (player == null) return;
            PlayerMusicBlockCore mb = requireOwnedBlock(player, ctx.get(idArg));
            if (mb == null) return;
            int requested = ctx.get(volArg);
            int maxVol = PlayerMusicBlockPermissionSpec.getMaxVolume(permissions.toSubject(player));
            if (requested > maxVol) {
                player.sendMessage(toMM("<red>Suurin sallittu voimakkuutesi on <yellow>" + maxVol + "%</yellow>.</red>"));
                return;
            }
            mb.setVolume(requested);
            player.sendMessage(toMM("<green>Äänenvoimakkuudeksi asetettu <yellow>" + requested + "%</yellow>.</green>"));
        }, ArgumentType.Literal("volume"), idArg, volArg);

        // acoustics / shuffle / particles / directional <id> <bool>
        var boolArg = ArgumentType.Boolean("enabled");
        addSyntax((sender, ctx) -> {
            Player player = requirePlayer(sender);
            if (player == null) return;
            PlayerMusicBlockCore mb = requireOwnedBlock(player, ctx.get(idArg));
            if (mb == null) return;
            boolean enabled = ctx.get(boolArg);
            if (enabled && !PlayerMusicBlockPermissionSpec.canUseRaytracing(permissions.toSubject(player))) {
                player.sendMessage(toMM("<red>Sinulla ei ole oikeutta ottaa akustiikkaa (raytracing) käyttöön.</red>"));
                return;
            }
            mb.setAcoustics(enabled);
            player.sendMessage(toMM("<green>Akustiikka asetettu tilaan " + (enabled ? "<gold>päällä</gold>" : "<red>pois</red>") + ".</green>"));
        }, ArgumentType.Literal("acoustics"), idArg, boolArg);

        addSyntax((sender, ctx) -> {
            Player player = requirePlayer(sender);
            if (player == null) return;
            PlayerMusicBlockCore mb = requireOwnedBlock(player, ctx.get(idArg));
            if (mb == null) return;
            boolean enabled = ctx.get(boolArg);
            mb.setShuffle(enabled);
            player.sendMessage(toMM("<green>Sekoitustoisto asetettu tilaan " + (enabled ? "<gold>päällä</gold>" : "<red>pois</red>") + ".</green>"));
        }, ArgumentType.Literal("shuffle"), idArg, boolArg);

        addSyntax((sender, ctx) -> {
            Player player = requirePlayer(sender);
            if (player == null) return;
            PlayerMusicBlockCore mb = requireOwnedBlock(player, ctx.get(idArg));
            if (mb == null) return;
            boolean enabled = ctx.get(boolArg);
            mb.setParticlesEnabled(enabled);
            player.sendMessage(toMM("<green>Nuottipartikkelit asetettu tilaan " + (enabled ? "<gold>päällä</gold>" : "<red>pois</red>") + ".</green>"));
        }, ArgumentType.Literal("particles"), idArg, boolArg);

        addSyntax((sender, ctx) -> {
            Player player = requirePlayer(sender);
            if (player == null) return;
            PlayerMusicBlockCore mb = requireOwnedBlock(player, ctx.get(idArg));
            if (mb == null) return;
            boolean enabled = ctx.get(boolArg);
            mb.setDirectional(enabled);
            player.sendMessage(toMM("<green>Suuntaääni asetettu tilaan "
                    + (enabled ? "<gold>päällä (3D)</gold>" : "<aqua>pois (stereo)</aqua>") + ".</green>"));
        }, ArgumentType.Literal("directional"), idArg, boolArg);
    }

    private void executeList(Player player) {
        PermissionSubject subject = permissions.toSubject(player);
        List<PlayerMusicBlockCore> owned = manager.getBlocksOwnedBy(player.getUuid());
        int max = PlayerMusicBlockPermissionSpec.getMaxBlocks(subject);
        String limitText = max == Integer.MAX_VALUE ? "Rajaton" : String.valueOf(max);

        if (owned.isEmpty()) {
            player.sendMessage(toMM("<yellow>Sinulla ei ole vielä musiikkipalikoita (" + owned.size() + "/" + limitText + "). Luo uusi komennolla <white>/musicblock set</white>.</yellow>"));
            return;
        }

        player.sendMessage(toMM("<gold><b>Omat musiikkipalikat</b></gold> <gray>(" + owned.size() + "/" + limitText + ")</gray>:"));
        for (PlayerMusicBlockCore mb : owned) {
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
    }

    private void setPaused(CommandSender sender, int id, boolean paused) {
        Player player = requirePlayer(sender);
        if (player == null) return;
        PlayerMusicBlockCore mb = requireOwnedBlock(player, id);
        if (mb == null) return;
        mb.setPaused(paused);
        if (!paused) {
            manager.tryActivateIfNeeded(mb);
            player.sendMessage(toMM("<green>Musiikkipalikka <yellow>" + mb.getDisplayLabel() + "</yellow> laitettu toistamaan.</green>"));
        } else {
            player.sendMessage(toMM("<yellow>Musiikkipalikka <white>" + mb.getDisplayLabel() + "</white> laitettu tauolle.</yellow>"));
        }
    }

    private @Nullable Player requirePlayer(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(toMM("<red>Tämä komento toimii vain pelaajille.</red>"));
            return null;
        }
        if (!PlayerMusicBlockPermissionSpec.canUse(permissions.toSubject(player))) {
            player.sendMessage(toMM("<red>Sinulla ei ole oikeutta käyttää musiikkipalikoita.</red>"));
            return null;
        }
        return player;
    }

    private @Nullable PlayerMusicBlockCore requireOwnedBlock(Player player, int id) {
        PlayerMusicBlockCore mb = manager.getBlock(player.getUuid(), id);
        if (mb == null) {
            player.sendMessage(toMM("<red>Musiikkipalikkaa <yellow>#" + id + "</yellow> ei löytynyt.</red>"));
            return null;
        }
        return mb;
    }

    private static String lastToken(String input) {
        if (input == null || input.isEmpty()) return "";
        String cleaned = input.replace("\0", "");
        int idx = cleaned.lastIndexOf(' ');
        return idx >= 0 ? cleaned.substring(idx + 1) : cleaned;
    }
}
