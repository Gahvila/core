package net.gahvila.gahvilacore.minestom.music;

import net.gahvila.gahvilacore.music.acoustics.MusicBlockAcousticsCore;
import net.gahvila.gahvilacore.music.engine.player.SoundLocation;
import net.gahvila.gahvilacore.music.musicblocks.AdminMusicBlockCore;
import net.gahvila.gahvilacore.minestom.permission.MinestomPermissionProvider;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

/**
 * Minestom {@code /adminmusicblock} command matching Paper's {@code MusicBlockCommand}.
 */
public class MinestomAdminMusicBlockCommand extends Command {

    private final MinestomMusicManager musicManager;
    private final MinestomMusicBlockManager musicBlockManager;

    public MinestomAdminMusicBlockCommand(
            MinestomMusicManager musicManager,
            MinestomMusicBlockManager musicBlockManager,
            MinestomPermissionProvider permissions
    ) {
        super("adminmusicblock");
        this.musicManager = musicManager;
        this.musicBlockManager = musicBlockManager;

        setCondition((sender, commandString) -> permissions.hasPermission(sender, "music.admin.musicblocks"));

        // /adminmusicblock create <name> <range> <volume> <times> <songs...>
        var createLit = ArgumentType.Literal("create");
        var nameArg = ArgumentType.String("name");
        var rangeArg = ArgumentType.Integer("range").min(1);
        var volArg = ArgumentType.Integer("volume").between(0, 100);
        var timesArg = ArgumentType.String("times");
        timesArg.setSuggestionCallback((sender, ctx, suggestion) -> {
            suggestion.addEntry(new SuggestionEntry("-1"));
            suggestion.addEntry(new SuggestionEntry("0"));
            suggestion.addEntry(new SuggestionEntry("0,6000,12000,18000"));
        });
        var songsArg = ArgumentType.StringArray("songs");
        songsArg.setSuggestionCallback((sender, ctx, suggestion) -> {
            String remaining = lastToken(suggestion.getInput()).toLowerCase(Locale.ROOT);
            musicManager.getSongs().stream()
                    .map(s -> s.getMetadata().getTitle())
                    .filter(t -> t.toLowerCase(Locale.ROOT).startsWith(remaining))
                    .forEach(t -> suggestion.addEntry(new SuggestionEntry(t)));
        });

        addSyntax((sender, ctx) -> executeCreate(
                sender,
                ctx.get(nameArg),
                ctx.get(rangeArg),
                ctx.get(volArg),
                ctx.get(timesArg),
                String.join(" ", ctx.get(songsArg))
        ), createLit, nameArg, rangeArg, volArg, timesArg, songsArg);

        // /adminmusicblock remove <name>
        var existingNameArg = ArgumentType.String("name");
        existingNameArg.setSuggestionCallback((sender, ctx, suggestion) -> {
            String rem = lastToken(suggestion.getInput()).toLowerCase(Locale.ROOT);
            musicBlockManager.getActiveBlockNames().stream()
                    .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(rem))
                    .forEach(n -> suggestion.addEntry(new SuggestionEntry(n)));
        });
        addSyntax((sender, ctx) -> {
            String name = ctx.get(existingNameArg);
            if (musicBlockManager.removeMusicBlock(name)) {
                sender.sendMessage(toMM("<green>Music block '" + name + "' has been removed."));
            } else {
                sender.sendMessage(toMM("<red>Error: No music block found with the name '" + name + "'."));
            }
        }, ArgumentType.Literal("remove"), existingNameArg);

        // /adminmusicblock edit <name> ...
        var editLit = ArgumentType.Literal("edit");
        var editVolArg = ArgumentType.Integer("volume").between(0, 100);
        addSyntax((sender, ctx) -> {
            String name = ctx.get(existingNameArg);
            int val = ctx.get(editVolArg);
            if (musicBlockManager.setBlockVolume(name, val)) {
                sender.sendMessage(toMM("<green>Set volume for '" + name + "' to " + val + "%."));
            } else {
                sender.sendMessage(toMM("<red>Error: No music block found with the name '" + name + "'."));
            }
        }, editLit, existingNameArg, ArgumentType.Literal("volume"), editVolArg);

        var editRangeArg = ArgumentType.Integer("range").min(1);
        addSyntax((sender, ctx) -> {
            String name = ctx.get(existingNameArg);
            int val = ctx.get(editRangeArg);
            if (musicBlockManager.setBlockRange(name, val)) {
                sender.sendMessage(toMM("<green>Set range for '" + name + "' to " + val + " blocks."));
            } else {
                sender.sendMessage(toMM("<red>Error: No music block found with the name '" + name + "'."));
            }
        }, editLit, existingNameArg, ArgumentType.Literal("range"), editRangeArg);

        var editTimesArg = ArgumentType.StringArray("times");
        addSyntax((sender, ctx) -> {
            String name = ctx.get(existingNameArg);
            List<Integer> ticks = parseTriggerTicks(String.join(" ", ctx.get(editTimesArg)));
            if (ticks == null) {
                sender.sendMessage(toMM("<red>Error: Invalid time format. Use numbers separated by commas (e.g., '0,6000')."));
                return;
            }
            if (musicBlockManager.setBlockTimes(name, ticks)) {
                sender.sendMessage(toMM("<green>Set trigger times for '" + name + "' to: " + ticks));
            } else {
                sender.sendMessage(toMM("<red>Error: No music block found with the name '" + name + "'."));
            }
        }, editLit, existingNameArg, ArgumentType.Literal("times"), editTimesArg);

        var editAddSongsArg = ArgumentType.StringArray("songs");
        addSyntax((sender, ctx) -> {
            String name = ctx.get(existingNameArg);
            AdminMusicBlockCore block = musicBlockManager.getMusicBlock(name);
            if (block == null) {
                sender.sendMessage(toMM("<red>Error: No music block found with the name '" + name + "'."));
                return;
            }
            List<String> valid = new ArrayList<>();
            for (String title : Arrays.asList(String.join(" ", ctx.get(editAddSongsArg)).split("\\s*,\\s*"))) {
                if (musicManager.getSong(title) != null && !block.getSongTitles().contains(title)) {
                    valid.add(title);
                }
            }
            if (musicBlockManager.addBlockSongs(name, valid)) {
                sender.sendMessage(toMM("<green>Added " + valid.size() + " songs to '" + name + "'."));
            } else {
                sender.sendMessage(toMM("<red>Error: Could not add songs."));
            }
        }, editLit, existingNameArg, ArgumentType.Literal("addsongs"), editAddSongsArg);

        var editRemoveSongsArg = ArgumentType.StringArray("songs");
        addSyntax((sender, ctx) -> {
            String name = ctx.get(existingNameArg);
            AdminMusicBlockCore block = musicBlockManager.getMusicBlock(name);
            if (block == null) {
                sender.sendMessage(toMM("<red>Error: No music block found with the name '" + name + "'."));
                return;
            }
            List<String> valid = new ArrayList<>();
            for (String title : Arrays.asList(String.join(" ", ctx.get(editRemoveSongsArg)).split("\\s*,\\s*"))) {
                if (block.getSongTitles().contains(title)) {
                    valid.add(title);
                }
            }
            if (musicBlockManager.removeBlockSongs(name, valid)) {
                sender.sendMessage(toMM("<green>Removed " + valid.size() + " songs from '" + name + "'."));
            } else {
                sender.sendMessage(toMM("<red>Error: Could not remove songs."));
            }
        }, editLit, existingNameArg, ArgumentType.Literal("removesongs"), editRemoveSongsArg);

        var boolArg = ArgumentType.Boolean("enabled");
        addSyntax((sender, ctx) -> {
            String name = ctx.get(existingNameArg);
            boolean enabled = ctx.get(boolArg);
            if (musicBlockManager.setBlockAcoustics(name, enabled)) {
                sender.sendMessage(toMM("<green>Set acoustics for '" + name + "' to " + (enabled ? "<gold>enabled</gold>" : "<red>disabled</red>") + "."));
            } else {
                sender.sendMessage(toMM("<red>Error: No music block found with the name '" + name + "'."));
            }
        }, editLit, existingNameArg, ArgumentType.Literal("acoustics"), boolArg);

        addSyntax((sender, ctx) -> {
            String name = ctx.get(existingNameArg);
            boolean enabled = ctx.get(boolArg);
            if (musicBlockManager.setBlockMutable(name, enabled)) {
                sender.sendMessage(toMM("<green>Set mutable (can be muted by Velocity music) for '" + name + "' to "
                        + (enabled ? "<gold>enabled</gold>" : "<red>disabled</red>") + "."));
            } else {
                sender.sendMessage(toMM("<red>Error: No music block found with the name '" + name + "'."));
            }
        }, editLit, existingNameArg, ArgumentType.Literal("mutable"), boolArg);

        addSyntax((sender, ctx) -> {
            String name = ctx.get(existingNameArg);
            boolean enabled = ctx.get(boolArg);
            if (musicBlockManager.setBlockDirectional(name, enabled)) {
                sender.sendMessage(toMM("<green>Set directional audio for '" + name + "' to "
                        + (enabled ? "<gold>enabled (3D)</gold>" : "<aqua>disabled (stereo)</aqua>") + "."));
            } else {
                sender.sendMessage(toMM("<red>Error: No music block found with the name '" + name + "'."));
            }
        }, editLit, existingNameArg, ArgumentType.Literal("directional"), boolArg);

        // /adminmusicblock list
        addSyntax((sender, ctx) -> executeList(sender), ArgumentType.Literal("list"));

        // /adminmusicblock debug
        addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player player)) {
                sender.sendMessage("This command can only be run by a player.");
                return;
            }
            boolean enabled = MusicBlockAcousticsCore.toggleDebug(player.getUuid());
            if (enabled) {
                player.sendMessage(toMM("<green>MusicBlock acoustics debugging <bold>enabled</bold>. Visualizing virtual sound origins, beams, and propagation modes.</green>"));
            } else {
                player.sendMessage(toMM("<red>MusicBlock acoustics debugging <bold>disabled</bold>.</red>"));
            }
        }, ArgumentType.Literal("debug"));

        // /adminmusicblock reload
        addSyntax((sender, ctx) -> {
            sender.sendMessage(toMM("<yellow>Ladataan musiikkeja ja musiikkipalikoita uudelleen..."));
            musicManager.loadSongs(ms -> sender.sendMessage(toMM("<green>Musiikit ja musiikkipalikat ladattu uudelleen " + ms + " ms.")));
        }, ArgumentType.Literal("reload"));
    }

    private void executeCreate(CommandSender sender, String name, int range, int volume, String timesInput, String songsInput) {
        if (!(sender instanceof Player player) || player.getInstance() == null) {
            sender.sendMessage("This command can only be run by a player.");
            return;
        }
        List<Integer> triggerTicks = parseTriggerTicks(timesInput);
        if (triggerTicks == null) {
            player.sendMessage(toMM("<red>Error: Invalid time format. Use numbers separated by commas (e.g., '0,6000')."));
            return;
        }

        List<String> validTitles = new ArrayList<>();
        for (String title : Arrays.asList(songsInput.split("\\s*,\\s*"))) {
            if (musicManager.getSong(title) != null) {
                validTitles.add(title);
            }
        }
        if (validTitles.isEmpty()) {
            player.sendMessage(toMM("<red>Error: No valid songs found."));
            return;
        }

        Pos pos = player.getPosition();
        if (musicBlockManager.createMusicBlock(name, player.getInstance(), pos, validTitles, range, volume, triggerTicks)) {
            player.sendMessage(toMM("<green>Music block '" + name + "' created."));
        } else {
            player.sendMessage(toMM("<red>Error: A music block with the name '" + name + "' already exists."));
        }
    }

    private void executeList(CommandSender sender) {
        var blocks = musicBlockManager.getActiveBlockNames();
        if (blocks.isEmpty()) {
            sender.sendMessage(toMM("<yellow>Ei aktiivisia musiikkipalikoita."));
            return;
        }
        sender.sendMessage(toMM("<gold><b>Aktiiviset musiikkipalikat:</b> (" + blocks.size() + ")"));
        for (String name : blocks) {
            AdminMusicBlockCore b = musicBlockManager.getMusicBlock(name);
            if (b != null) {
                SoundLocation loc = b.getLocation();
                sender.sendMessage(toMM("<gray>- <yellow>" + name + "</yellow> <white>(" + loc.world() + " "
                        + (int) Math.floor(loc.x()) + ", " + (int) Math.floor(loc.y()) + ", " + (int) Math.floor(loc.z())
                        + ") <gray>kantama: " + b.getRange() + "m, suuntaääni: "
                        + (b.isDirectional() ? "<green>3D</green>" : "<aqua>stereo</aqua>")
                        + ", akustiikka: " + (b.isAcousticsEnabled() ? "<green>päällä</green>" : "<red>pois</red>")
                        + ", mykistettävissä: " + (b.isMutable() ? "<green>kyllä</green>" : "<red>ei</red>")
                        + ", kappaleita: " + b.getSongTitles().size()));
            }
        }
    }

    private static List<Integer> parseTriggerTicks(String raw) {
        List<Integer> ticks = new ArrayList<>();
        try {
            for (String part : raw.split(",")) {
                ticks.add(Integer.parseInt(part.trim()));
            }
            return ticks;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String lastToken(String input) {
        if (input == null || input.isEmpty()) return "";
        String cleaned = input.replace("\0", "");
        int idx = cleaned.lastIndexOf(' ');
        return idx >= 0 ? cleaned.substring(idx + 1) : cleaned;
    }
}
