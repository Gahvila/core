package net.gahvila.gahvilacore.minestom.essentials;

import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.Language;
import net.gahvila.gahvilacore.minestom.permission.MinestomPermissionProvider;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.ArgumentEnum;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.utils.entity.EntityFinder;

import java.util.List;
import java.util.Locale;

/**
 * Minestom {@code /gamemode}, {@code /gm}, {@code /gmc}, {@code /gms}, {@code /gma}, {@code /gmsp}
 * commands matching Paper's {@code GamemodeCommand}.
 */
public final class MinestomGamemodeCommand {

    public static final String PERM_BASE = "gahvilacore.command.gamemode";
    public static final String PERM_OTHERS = "gahvilacore.command.gamemode.others";

    private MinestomGamemodeCommand() {}

    public static List<Command> createCommands(MinestomPermissionProvider permissions) {
        return List.of(
                createMain(permissions),
                createShortcut("gmc", GameMode.CREATIVE, permissions),
                createShortcut("gms", GameMode.SURVIVAL, permissions),
                createShortcut("gma", GameMode.ADVENTURE, permissions),
                createShortcut("gmsp", GameMode.SPECTATOR, permissions)
        );
    }

    private static Command createMain(MinestomPermissionProvider permissions) {
        Command cmd = new Command("gamemode", "gm");
        cmd.setCondition((sender, commandString) -> permissions.hasPermission(sender, PERM_BASE));

        ArgumentEnum<GameMode> modeArg = ArgumentType.Enum("gamemode", GameMode.class)
                .setFormat(ArgumentEnum.Format.LOWER_CASED);
        var playerArg = ArgumentType.Entity("player").onlyPlayers(true).singleEntity(true);

        cmd.addSyntax((sender, ctx) -> {
            GameMode mode = ctx.get(modeArg);
            applyGamemode(sender, sender instanceof Player p ? p : null, mode);
        }, modeArg);

        cmd.addConditionalSyntax(
                (sender, commandString) -> permissions.hasPermission(sender, PERM_OTHERS),
                (sender, ctx) -> {
                    GameMode mode = ctx.get(modeArg);
                    EntityFinder finder = ctx.get(playerArg);
                    Player target = finder.findFirstPlayer(sender);
                    applyGamemode(sender, target, mode);
                },
                modeArg, playerArg
        );
        return cmd;
    }

    private static Command createShortcut(String label, GameMode mode, MinestomPermissionProvider permissions) {
        Command cmd = new Command(label);
        cmd.setCondition((sender, commandString) -> permissions.hasPermission(sender, PERM_BASE));

        var playerArg = ArgumentType.Entity("player").onlyPlayers(true).singleEntity(true);

        cmd.setDefaultExecutor((sender, ctx) -> applyGamemode(sender, sender instanceof Player p ? p : null, mode));

        cmd.addConditionalSyntax(
                (sender, commandString) -> permissions.hasPermission(sender, PERM_OTHERS),
                (sender, ctx) -> {
                    EntityFinder finder = ctx.get(playerArg);
                    Player target = finder.findFirstPlayer(sender);
                    applyGamemode(sender, target, mode);
                },
                playerArg
        );
        return cmd;
    }

    private static void applyGamemode(CommandSender sender, Player target, GameMode gamemode) {
        Language senderLang = sender instanceof Player p ? GahvilaLang.get(p.getUuid()) : Language.DEFAULT;
        if (target == null) {
            sender.sendMessage(MiniMessage.miniMessage().deserialize(senderLang.pick(
                    "Kohde ei ole pelaaja tai sinun täytyy syöttää pelaajan nimi.",
                    "Target is not a player or you must specify a player name.")));
            return;
        }
        target.setGameMode(gamemode);
        Component modeName = Component.translatable("gameMode." + gamemode.name().toLowerCase(Locale.ROOT));

        if (sender.equals(target)) {
            sender.sendMessage(MiniMessage.miniMessage().deserialize(
                    senderLang.pick(
                            "Asetit pelitilan <yellow><gamemode></yellow> itsellesi.",
                            "Set your gamemode to <yellow><gamemode></yellow>."),
                    Placeholder.component("gamemode", modeName)));
        } else {
            Language targetLang = GahvilaLang.get(target.getUuid());
            sender.sendMessage(MiniMessage.miniMessage().deserialize(
                    senderLang.pick(
                            "Asetit pelitilan <yellow><gamemode></yellow> pelaajalle <yellow>" + GahvilaLang.escape(target.getUsername()) + "</yellow>.",
                            "Set <yellow>" + GahvilaLang.escape(target.getUsername()) + "</yellow>'s gamemode to <yellow><gamemode></yellow>."),
                    Placeholder.component("gamemode", modeName)));
            target.sendMessage(MiniMessage.miniMessage().deserialize(
                    targetLang.pick(
                            "Sinulle asetettiin pelitila <yellow><gamemode></yellow>.",
                            "Your gamemode was set to <yellow><gamemode></yellow>."),
                    Placeholder.component("gamemode", modeName)));
        }
    }
}
