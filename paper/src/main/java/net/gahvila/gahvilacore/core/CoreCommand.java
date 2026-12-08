package net.gahvila.gahvilacore.core;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import net.gahvila.gahvilacore.config.ConfigManager;
import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.music.teto.FinnishPhonemizer;
import net.gahvila.gahvilacore.music.teto.TetoSpeechAPI;
import net.gahvila.gahvilacore.music.teto.TetoSpeechHandle;
import net.gahvila.gahvilacore.music.teto.TetoSpeechManager;
import net.gahvila.gahvilacore.teleport.TeleportManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

public class CoreCommand {

    private final TeleportManager teleportManager;
    private final TetoSpeechAPI tetoSpeech;

    public CoreCommand(TeleportManager teleportManager, TetoSpeechAPI tetoSpeech) {
        this.teleportManager = teleportManager;
        this.tetoSpeech = tetoSpeech;
    }

    public void registerCommands(GahvilaCore plugin) {
        plugin.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, commands -> {
            commands.registrar().register(create());
            commands.registrar().register(createAlias());
        });
    }

    private LiteralCommandNode<CommandSourceStack> create() {
        return Commands.literal("gahvilacore")
                .requires(source -> source.getSender().hasPermission("gahvilacore.command.admin"))
                .then(Commands.literal("debug").executes(this::executeDebug))
                .then(Commands.literal("reload").executes(this::executeReload))
                .then(Commands.literal("setspawn").executes(this::executeSetSpawn))
                .then(Commands.literal("teto")
                        .executes(this::executeTetoStop)
                        .then(Commands.argument("text", StringArgumentType.greedyString())
                                .executes(this::executeTeto)))
                .then(Commands.literal("tetosing")
                        .executes(this::executeTetoSingStop)
                        .then(Commands.argument("notes", StringArgumentType.greedyString())
                                .executes(this::executeTetoSing)))
                .build();
    }

    private LiteralCommandNode<CommandSourceStack> createAlias() {
        return Commands.literal("gc")
                .requires(source -> source.getSender().hasPermission("gahvilacore.command.admin"))
                .redirect(create())
                .build();
    }

    private int executeTetoStop(CommandContext<CommandSourceStack> context) {
        CommandSender sender = context.getSource().getSender();
        if (tetoSpeech.stopAll()) {
            sender.sendMessage(Component.text("Teto hiljennetty.", NamedTextColor.YELLOW));
        } else {
            sender.sendMessage(Component.text("Käyttö: /gahvilacore teto <teksti>", NamedTextColor.GRAY));
        }
        return 1;
    }

    private int executeTeto(CommandContext<CommandSourceStack> context) {
        CommandSender sender = context.getSource().getSender();
        String rawText = StringArgumentType.getString(context, "text").trim();
        if (rawText.isEmpty()) {
            sender.sendMessage(Component.text("Anna tekstiä Teto-puhesynteesille.", NamedTextColor.RED));
            return 0;
        }
        if (rawText.length() > TetoSpeechManager.MAX_TEXT_LENGTH) {
            sender.sendMessage(Component.text(
                    "Teksti on liian pitkä (enintään " + TetoSpeechManager.MAX_TEXT_LENGTH + " merkkiä).",
                    NamedTextColor.RED));
            return 0;
        }

        TetoSpeechHandle handle = tetoSpeech.speak(rawText);
        if (handle.getFrameCount() == 0) {
            sender.sendMessage(Component.text("Tekstistä ei löytynyt äännettäviä yksiköitä.", NamedTextColor.RED));
            return 0;
        }

        sender.sendMessage(Component.text("Teto puhuu: ", NamedTextColor.GREEN)
                .append(Component.text(rawText, NamedTextColor.WHITE)));
        return 1;
    }

    private int executeTetoSingStop(CommandContext<CommandSourceStack> context) {
        CommandSender sender = context.getSource().getSender();
        if (tetoSpeech.stopAll()) {
            sender.sendMessage(Component.text("Teto hiljennetty.", NamedTextColor.YELLOW));
        } else {
            sender.sendMessage(Component.text(
                    "Käyttö: /gahvilacore tetosing <tavu:sävel[:ms]> ... (esim. la:A4:350 lu:C#5:500)",
                    NamedTextColor.GRAY));
        }
        return 1;
    }

    private int executeTetoSing(CommandContext<CommandSourceStack> context) {
        CommandSender sender = context.getSource().getSender();
        String raw = StringArgumentType.getString(context, "notes").trim();
        if (raw.isEmpty()) {
            sender.sendMessage(Component.text(
                    "Käyttö: /gahvilacore tetosing <tavu:sävel[:ms]> ...",
                    NamedTextColor.RED));
            return 0;
        }

        String[] tokens = raw.split("\\s+");
        java.util.List<FinnishPhonemizer.SingNote> notes = new java.util.ArrayList<>(tokens.length);
        for (String token : tokens) {
            String[] parts = token.split(":");
            if (parts.length < 2 || parts.length > 3 || parts[0].isEmpty() || parts[1].isEmpty()) {
                sender.sendMessage(Component.text(
                        "Virheellinen nuotti: '" + token + "'. Muoto: tavu:sävel[:ms] (esim. la:A4:350)",
                        NamedTextColor.RED));
                return 0;
            }
            int midi = parseMidiNote(parts[1]);
            if (midi < 0 || midi > 127) {
                sender.sendMessage(Component.text(
                        "Virheellinen sävel: '" + parts[1] + "'. Käytä MIDI-numeroa (0-127) tai nimeä (esim. C#4, A4, D5).",
                        NamedTextColor.RED));
                return 0;
            }
            long durMs = 400L;
            if (parts.length == 3) {
                try {
                    durMs = Long.parseLong(parts[2]);
                } catch (NumberFormatException e) {
                    sender.sendMessage(Component.text("Virheellinen kesto (ms): '" + parts[2] + "'", NamedTextColor.RED));
                    return 0;
                }
                if (durMs < 20L || durMs > 10000L) {
                    sender.sendMessage(Component.text("Keston on oltava 20-10000 ms.", NamedTextColor.RED));
                    return 0;
                }
            }
            notes.add(new FinnishPhonemizer.SingNote(parts[0], midi, durMs));
        }

        TetoSpeechHandle handle = tetoSpeech.sing(notes);
        if (handle.getFrameCount() == 0) {
            sender.sendMessage(Component.text("Nuoteista ei löytynyt laulettavia yksiköitä.", NamedTextColor.RED));
            return 0;
        }

        sender.sendMessage(Component.text("Teto laulaa (" + notes.size() + " nuottia).", NamedTextColor.GREEN));
        return 1;
    }

    private static int parseMidiNote(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException ignored) {
        }
        String u = s.trim().toUpperCase(java.util.Locale.ROOT);
        if (u.length() < 2) {
            return -1;
        }
        int base = switch (u.charAt(0)) {
            case 'C' -> 0;
            case 'D' -> 2;
            case 'E' -> 4;
            case 'F' -> 5;
            case 'G' -> 7;
            case 'A' -> 9;
            case 'B', 'H' -> 11;
            default -> -100;
        };
        if (base < 0) {
            return -1;
        }
        int idx = 1;
        if (idx < u.length() && (u.charAt(idx) == '#' || u.charAt(idx) == 'B')) {
            base += (u.charAt(idx) == '#') ? 1 : -1;
            idx++;
        }
        try {
            int octave = Integer.parseInt(u.substring(idx));
            return (octave + 1) * 12 + base;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private int executeDebug(CommandContext<CommandSourceStack> context) {
        CommandSender sender = context.getSource().getSender();
        if (sender.hasPermission("gahvilacore.command.admin")) {
            boolean isDebugging = DebugMode.isDebugging();
            DebugMode.setDebugging(!isDebugging);
            sender.sendRichMessage(isDebugging
                    ? "<red>Debug kytketty pois päältä."
                    : "<green>Debug kytketty päälle.");
        }
        return 1;
    }

    private int executeReload(CommandContext<CommandSourceStack> context) {
        CommandSender sender = context.getSource().getSender();
        if (!sender.hasPermission("gahvilacore.command.admin")) {
            return 0;
        }
        ConfigManager.reload();
        GahvilaCore plugin = GahvilaCore.getInstance();
        if (plugin != null && plugin.getCommandWhitelistManager() != null) {
            plugin.getCommandWhitelistManager().reload();
        }
        sender.sendRichMessage("<green>GahvilaCoren asetukset ja komentolista ladattu uudelleen.");
        return 1;
    }

    private int executeSetSpawn(CommandContext<CommandSourceStack> context) {
        CommandSender sender = context.getSource().getSender();
        if (sender.hasPermission("gahvilacore.command.admin")) {
            if (!(sender instanceof Player player)) return 0;
            teleportManager.saveTeleport(GahvilaCore.instance, "spawn", player.getLocation());
            player.sendMessage("Asetit spawnin uuden sijainnin.");
        }
        return 1;
    }
}
