package net.gahvila.gahvilacore.minestom.essentials;

import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.Language;
import net.gahvila.gahvilacore.minestom.permission.MinestomPermissionProvider;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.utils.entity.EntityFinder;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

/**
 * Minestom {@code /speed <1-5> [player]} command matching Paper's {@code SpeedCommand}.
 */
public class MinestomSpeedCommand extends Command {

    public static final String PERM_BASE = "gahvilacore.command.speed";
    public static final String PERM_OTHERS = "gahvilacore.command.speed.others";

    public MinestomSpeedCommand(MinestomPermissionProvider permissions) {
        super("speed");
        setCondition((sender, commandString) -> permissions.hasPermission(sender, PERM_BASE));

        var speedArg = ArgumentType.Integer("speed").between(1, 5);
        var playerArg = ArgumentType.Entity("player").onlyPlayers(true).singleEntity(true);

        addSyntax((sender, ctx) -> {
            int speed = ctx.get(speedArg);
            if (!(sender instanceof Player target)) {
                sender.sendMessage(toMM("Sinun täytyy syöttää pelaajan nimi"));
                return;
            }
            applySpeed(sender, target, speed);
        }, speedArg);

        addConditionalSyntax(
                (sender, commandString) -> permissions.hasPermission(sender, PERM_OTHERS),
                (sender, ctx) -> {
                    int speed = ctx.get(speedArg);
                    EntityFinder finder = ctx.get(playerArg);
                    Player target = finder.findFirstPlayer(sender);
                    if (target == null) {
                        sender.sendMessage(toMM("Sinun täytyy syöttää pelaajan nimi"));
                        return;
                    }
                    applySpeed(sender, target, speed);
                },
                speedArg, playerArg
        );
    }

    private static void applySpeed(CommandSender sender, Player target, int speed) {
        Language senderLang = sender instanceof Player p ? GahvilaLang.get(p.getUuid()) : Language.DEFAULT;
        if (speed < 1 || speed > 5) {
            sender.sendMessage(senderLang.pick("Kelvoton nopeus.", "Invalid speed."));
            return;
        }
        // Paper: walkSpeed = 0.1f * speed + 0.1f (Bukkit default 0.2f == vanilla Attribute.MOVEMENT_SPEED 0.1)
        double walkAttribute = 0.05 * speed + 0.05;
        target.getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(walkAttribute);
        target.setFlyingSpeed(0.1f * speed);

        if (sender.equals(target)) {
            target.sendMessage(toMM(senderLang.pick(
                    "Asetit nopeuden <yellow>" + speed + "</yellow> itsellesi.",
                    "Set your speed to <yellow>" + speed + "</yellow>.")));
        } else {
            Language targetLang = GahvilaLang.get(target.getUuid());
            sender.sendMessage(toMM(senderLang.pick(
                    "Asetit nopeuden <yellow>" + speed + "</yellow> pelaajalle <yellow>" + GahvilaLang.escape(target.getUsername()) + "</yellow>.",
                    "Set <yellow>" + GahvilaLang.escape(target.getUsername()) + "</yellow>'s speed to <yellow>" + speed + "</yellow>.")));
            target.sendMessage(toMM(targetLang.pick(
                    "Sinulle asetettiin nopeus <yellow>" + speed + "</yellow>.",
                    "Your speed was set to <yellow>" + speed + "</yellow>.")));
        }
    }
}
