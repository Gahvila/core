package net.gahvila.gahvilacore.Music.MusicBlocks;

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
import net.gahvila.gahvilacore.Music.MusicManager;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;

public class MusicBlockCommand {

    private final MusicManager musicManager;
    private final MusicBlockManager musicBlockManager;

    public MusicBlockCommand(MusicManager musicManager, MusicBlockManager musicBlockManager) {
        this.musicManager = musicManager;
        this.musicBlockManager = musicBlockManager;
    }

    public void registerCommands(GahvilaCore plugin) {
        plugin.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, commands -> {
            commands.registrar().register(create("adminmusicblock"));
        });
    }

    private LiteralCommandNode<CommandSourceStack> create(String label) {
        return Commands.literal(label)
                .requires(source -> source.getSender().hasPermission("music.admin.musicblocks"))
                .then(buildCreateNode("create"))
                .then(buildRemoveNode("remove"))
                .then(buildEditNode("edit"))
                // /musicblock list
                .then(Commands.literal("list")
                        .executes(this::executeList))
                // /musicblock debug
                .then(Commands.literal("debug")
                        .executes(this::executeDebug))
                // /musicblock reload
                .then(Commands.literal("reload")
                        .executes(this::executeReload))
                .build();
    }

    private LiteralCommandNode<CommandSourceStack> buildCreateNode(String literal) {
        return Commands.literal(literal)
                .then(Commands.argument("name", StringArgumentType.string())
                        .then(Commands.argument("range", IntegerArgumentType.integer(1))
                                .then(Commands.argument("volume", IntegerArgumentType.integer(0, 100))
                                        .then(Commands.argument("times", StringArgumentType.string())
                                                .suggests((ctx, builder) -> {
                                                    builder.suggest("-1");
                                                    builder.suggest("0");
                                                    builder.suggest("0,6000,12000,18000");
                                                    return builder.buildFuture();
                                                })
                                                .then(Commands.argument("songs", StringArgumentType.greedyString())
                                                        .suggests(this::suggestSongList)
                                                        .executes(this::executeCreateBlock)
                                                )
                                        )
                                )
                        )
                ).build();
    }

    private LiteralCommandNode<CommandSourceStack> buildRemoveNode(String literal) {
        return Commands.literal(literal)
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(this::suggestActiveBlocks)
                        .executes(this::executeRemoveBlock)
                ).build();
    }

    private LiteralCommandNode<CommandSourceStack> buildEditNode(String literal) {
        return Commands.literal(literal)
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(this::suggestActiveBlocks)
                        .then(Commands.literal("volume")
                                .then(Commands.argument("volume", IntegerArgumentType.integer(0, 100))
                                        .executes(this::executeEditVolume)
                                )
                        )
                        .then(Commands.literal("range")
                                .then(Commands.argument("range", IntegerArgumentType.integer(1))
                                        .executes(this::executeEditRange)
                                )
                        )
                        .then(Commands.literal("times")
                                .then(Commands.argument("times", StringArgumentType.greedyString())
                                        .suggests((ctx, builder) -> {
                                            builder.suggest("-1");
                                            builder.suggest("0");
                                            builder.suggest("0,6000,12000,18000");
                                            return builder.buildFuture();
                                        })
                                        .executes(this::executeEditTimes)
                                )
                        )
                        .then(Commands.literal("addsongs")
                                .then(Commands.argument("songs", StringArgumentType.greedyString())
                                        .suggests(this::suggestSongList)
                                        .executes(this::executeEditAddSongs)
                                )
                        )
                        .then(Commands.literal("removesongs")
                                .then(Commands.argument("songs", StringArgumentType.greedyString())
                                        .suggests(this::suggestBlockSongs)
                                        .executes(this::executeEditRemoveSongs)
                                )
                        )
                        .then(Commands.literal("acoustics")
                                .then(Commands.argument("enabled", BoolArgumentType.bool())
                                        .executes(this::executeEditAcoustics)
                                )
                        )
                        .then(Commands.literal("mutable")
                                .then(Commands.argument("enabled", BoolArgumentType.bool())
                                        .executes(this::executeEditMutable)
                                )
                        )
                        .then(Commands.literal("directional")
                                .then(Commands.argument("enabled", BoolArgumentType.bool())
                                        .executes(this::executeEditDirectional)
                                )
                        )
                ).build();
    }

    private CompletableFuture<Suggestions> suggestSongList(CommandContext<CommandSourceStack> ctx, SuggestionsBuilder builder) {
        String input = builder.getRemainingLowerCase();
        String[] currentSongs = input.split("\\s*,\\s*", -1);
        String lastSongFragment = currentSongs.length > 0 ? currentSongs[currentSongs.length - 1] : "";
        String prefix = input.substring(0, input.length() - lastSongFragment.length());

        musicManager.getSongs().stream()
                .map(song -> song.getMetadata().getTitle())
                .filter(title -> title.toLowerCase().startsWith(lastSongFragment))
                .forEach(title -> builder.suggest(prefix + title));

        return builder.buildFuture();
    }

    private CompletableFuture<Suggestions> suggestActiveBlocks(CommandContext<CommandSourceStack> ctx, SuggestionsBuilder builder) {
        musicBlockManager.getActiveBlockNames().stream()
                .filter(name -> name.toLowerCase().startsWith(builder.getRemainingLowerCase()))
                .forEach(builder::suggest);
        return builder.buildFuture();
    }

    private CompletableFuture<Suggestions> suggestBlockSongs(CommandContext<CommandSourceStack> ctx, SuggestionsBuilder builder) {
        String blockName;
        try {
            blockName = ctx.getArgument("name", String.class);
        } catch (IllegalArgumentException e) {
            return builder.buildFuture();
        }

        MusicBlock block = musicBlockManager.getMusicBlock(blockName);
        if (block == null) {
            return builder.buildFuture();
        }

        String input = builder.getRemainingLowerCase();
        String[] currentSongs = input.split("\\s*,\\s*", -1);
        String lastSongFragment = currentSongs.length > 0 ? currentSongs[currentSongs.length - 1] : "";
        String prefix = input.substring(0, input.length() - lastSongFragment.length());

        block.getSongTitles().stream()
                .filter(title -> title.toLowerCase().startsWith(lastSongFragment))
                .forEach(title -> builder.suggest(prefix + title));

        return builder.buildFuture();
    }

    private int executeCreateBlock(CommandContext<CommandSourceStack> context) {
        if (!(context.getSource().getSender() instanceof Player player)) {
            context.getSource().getSender().sendMessage("This command can only be run by a player.");
            return 0;
        }

        String name = context.getArgument("name", String.class);
        int range = context.getArgument("range", Integer.class);
        int volume = context.getArgument("volume", Integer.class);
        String timesInput = context.getArgument("times", String.class);
        String songsInput = context.getArgument("songs", String.class);

        List<Integer> triggerTicks = new ArrayList<>();
        try {
            String[] timesParts = timesInput.split(",");
            for (String t : timesParts) {
                triggerTicks.add(Integer.parseInt(t.trim()));
            }
        } catch (NumberFormatException e) {
            player.sendRichMessage("<red>Error: Invalid time format. Use numbers separated by commas (e.g., '0,6000').");
            return 0;
        }

        Location location = player.getLocation().getBlock().getLocation();

        List<String> songTitles = Arrays.asList(songsInput.split("\\s*,\\s*"));
        List<String> validTitles = new ArrayList<>();

        for (String title : songTitles) {
            if (musicManager.getSong(title) != null) validTitles.add(title);
        }

        if (validTitles.isEmpty()) {
            player.sendRichMessage("<red>Error: No valid songs found.");
            return 0;
        }

        if (musicBlockManager.createMusicBlock(name, location, validTitles, range, volume, triggerTicks)) {
            player.sendRichMessage("<green>Music block '" + name + "' created.");
        } else {
            player.sendRichMessage("<red>Error: A music block with the name '" + name + "' already exists.");
        }

        return Command.SINGLE_SUCCESS;
    }

    private int executeRemoveBlock(CommandContext<CommandSourceStack> context) {
        CommandSender sender = context.getSource().getSender();
        String name = context.getArgument("name", String.class);
        if (musicBlockManager.removeMusicBlock(name)) {
            sender.sendRichMessage("<green>Music block '" + name + "' has been removed.");
        } else {
            sender.sendRichMessage("<red>Error: No music block found with the name '" + name + "'.");
        }
        return Command.SINGLE_SUCCESS;
    }

    private int executeEditVolume(CommandContext<CommandSourceStack> context) {
        CommandSender sender = context.getSource().getSender();
        String name = context.getArgument("name", String.class);
        int newVolume = context.getArgument("volume", Integer.class);

        if (musicBlockManager.setBlockVolume(name, newVolume)) {
            sender.sendRichMessage("<green>Set volume for '" + name + "' to " + newVolume + "%.");
        } else {
            sender.sendRichMessage("<red>Error: No music block found with the name '" + name + "'.");
        }
        return Command.SINGLE_SUCCESS;
    }

    private int executeEditRange(CommandContext<CommandSourceStack> context) {
        CommandSender sender = context.getSource().getSender();
        String name = context.getArgument("name", String.class);
        int newRange = context.getArgument("range", Integer.class);

        if (musicBlockManager.setBlockRange(name, newRange)) {
            sender.sendRichMessage("<green>Set range for '" + name + "' to " + newRange + " blocks.");
        } else {
            sender.sendRichMessage("<red>Error: No music block found with the name '" + name + "'.");
        }
        return Command.SINGLE_SUCCESS;
    }

    private int executeEditTimes(CommandContext<CommandSourceStack> context) {
        CommandSender sender = context.getSource().getSender();
        String name = context.getArgument("name", String.class);
        String timesInput = context.getArgument("times", String.class);

        List<Integer> triggerTicks = new ArrayList<>();
        try {
            String[] timesParts = timesInput.split(",");
            for (String t : timesParts) {
                triggerTicks.add(Integer.parseInt(t.trim()));
            }
        } catch (NumberFormatException e) {
            sender.sendRichMessage("<red>Error: Invalid time format. Use numbers separated by commas (e.g., '0,6000').");
            return 0;
        }

        if (musicBlockManager.setBlockTimes(name, triggerTicks)) {
            sender.sendRichMessage("<green>Set trigger times for '" + name + "' to: " + triggerTicks.toString());
        } else {
            sender.sendRichMessage("<red>Error: No music block found with the name '" + name + "'.");
        }
        return Command.SINGLE_SUCCESS;
    }

    private int executeEditAddSongs(CommandContext<CommandSourceStack> context) {
        CommandSender sender = context.getSource().getSender();
        String name = context.getArgument("name", String.class);
        String songsInput = context.getArgument("songs", String.class);

        MusicBlock block = musicBlockManager.getMusicBlock(name);
        if (block == null) {
            sender.sendRichMessage("<red>Error: No music block found with the name '" + name + "'.");
            return 0;
        }

        List<String> songTitles = Arrays.asList(songsInput.split("\\s*,\\s*"));
        List<String> validTitles = new ArrayList<>();

        for (String title : songTitles) {
            if (musicManager.getSong(title) != null && !block.getSongTitles().contains(title)) {
                validTitles.add(title);
            }
        }

        if (musicBlockManager.addBlockSongs(name, validTitles)) {
            sender.sendRichMessage("<green>Added " + validTitles.size() + " songs to '" + name + "'.");
        } else {
            sender.sendRichMessage("<red>Error: Could not add songs.");
        }
        return Command.SINGLE_SUCCESS;
    }

    private int executeEditRemoveSongs(CommandContext<CommandSourceStack> context) {
        CommandSender sender = context.getSource().getSender();
        String name = context.getArgument("name", String.class);
        String songsInput = context.getArgument("songs", String.class);

        MusicBlock block = musicBlockManager.getMusicBlock(name);
        if (block == null) {
            sender.sendRichMessage("<red>Error: No music block found with the name '" + name + "'.");
            return 0;
        }

        List<String> songsToRemove = Arrays.asList(songsInput.split("\\s*,\\s*"));
        List<String> validRemovals = new ArrayList<>();

        for (String title : songsToRemove) {
            if (block.getSongTitles().contains(title)) validRemovals.add(title);
        }

        if (musicBlockManager.removeBlockSongs(name, validRemovals)) {
            sender.sendRichMessage("<green>Removed " + validRemovals.size() + " songs from '" + name + "'.");
        } else {
            sender.sendRichMessage("<red>Error: Could not remove songs.");
        }
        return Command.SINGLE_SUCCESS;
    }

    private int executeEditAcoustics(CommandContext<CommandSourceStack> context) {
        CommandSender sender = context.getSource().getSender();
        String name = context.getArgument("name", String.class);
        boolean enabled = context.getArgument("enabled", Boolean.class);

        if (musicBlockManager.setBlockAcoustics(name, enabled)) {
            sender.sendRichMessage("<green>Set acoustics for '" + name + "' to " + (enabled ? "<gold>enabled</gold>" : "<red>disabled</red>") + ".");
        } else {
            sender.sendRichMessage("<red>Error: No music block found with the name '" + name + "'.");
        }
        return Command.SINGLE_SUCCESS;
    }

    private int executeEditMutable(CommandContext<CommandSourceStack> context) {
        CommandSender sender = context.getSource().getSender();
        String name = context.getArgument("name", String.class);
        boolean enabled = context.getArgument("enabled", Boolean.class);

        if (musicBlockManager.setBlockMutable(name, enabled)) {
            sender.sendRichMessage("<green>Set mutable (can be muted by Velocity music) for '" + name + "' to "
                    + (enabled ? "<gold>enabled</gold>" : "<red>disabled</red>") + ".");
        } else {
            sender.sendRichMessage("<red>Error: No music block found with the name '" + name + "'.");
        }
        return Command.SINGLE_SUCCESS;
    }

    private int executeEditDirectional(CommandContext<CommandSourceStack> context) {
        CommandSender sender = context.getSource().getSender();
        String name = context.getArgument("name", String.class);
        boolean enabled = context.getArgument("enabled", Boolean.class);

        if (musicBlockManager.setBlockDirectional(name, enabled)) {
            sender.sendRichMessage("<green>Set directional audio for '" + name + "' to "
                    + (enabled ? "<gold>enabled (3D)</gold>" : "<aqua>disabled (stereo)</aqua>") + ".");
        } else {
            sender.sendRichMessage("<red>Error: No music block found with the name '" + name + "'.");
        }
        return Command.SINGLE_SUCCESS;
    }

    private int executeList(CommandContext<CommandSourceStack> context) {
        CommandSender sender = context.getSource().getSender();
        var blocks = musicBlockManager.getActiveBlockNames();
        if (blocks.isEmpty()) {
            sender.sendRichMessage("<yellow>Ei aktiivisia musiikkipalikoita.");
            return Command.SINGLE_SUCCESS;
        }
        sender.sendRichMessage("<gold><b>Aktiiviset musiikkipalikat:</b> (" + blocks.size() + ")");
        for (String name : blocks) {
            MusicBlock b = musicBlockManager.getMusicBlock(name);
            if (b != null) {
                Location loc = b.getLocation();
                sender.sendRichMessage("<gray>- <yellow>" + name + "</yellow> <white>(" + loc.getWorld().getName() + " " + loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ() + ") <gray>kantama: " + b.getRange() + "m, suuntaääni: " + (b.isDirectional() ? "<green>3D</green>" : "<aqua>stereo</aqua>") + ", akustiikka: " + (b.isAcousticsEnabled() ? "<green>päällä</green>" : "<red>pois</red>") + ", mykistettävissä: " + (b.isMutable() ? "<green>kyllä</green>" : "<red>ei</red>") + ", kappaleita: " + b.getSongTitles().size());
            }
        }
        return Command.SINGLE_SUCCESS;
    }

    private int executeReload(CommandContext<CommandSourceStack> context) {
        CommandSender sender = context.getSource().getSender();
        sender.sendRichMessage("<yellow>Ladataan musiikkeja ja musiikkipalikoita uudelleen...");
        musicManager.loadSongs(executionTime -> {
            sender.sendRichMessage("<green>Musiikit ja musiikkipalikat ladattu uudelleen " + executionTime + " ms.");
        });
        return Command.SINGLE_SUCCESS;
    }

    private int executeDebug(CommandContext<CommandSourceStack> context) {
        CommandSender sender = context.getSource().getSender();
        if (!(sender instanceof Player player)) {
            sender.sendMessage("This command can only be run by a player.");
            return Command.SINGLE_SUCCESS;
        }

        boolean enabled = MusicBlockAcoustics.toggleDebug(player.getUniqueId());
        if (enabled) {
            player.sendRichMessage("<green>MusicBlock acoustics debugging <bold>enabled</bold>. Visualizing virtual sound origins, beams, and propagation modes.</green>");
        } else {
            player.sendRichMessage("<red>MusicBlock acoustics debugging <bold>disabled</bold>.</red>");
        }
        return Command.SINGLE_SUCCESS;
    }
}

