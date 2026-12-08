package net.gahvila.gahvilacore.minestom.server.whitelist;

import net.gahvila.gahvilacore.minestom.GahvilaCoreMinestom;
import net.gahvila.gahvilacore.minestom.permission.GahvilaCorePermissions;
import net.gahvila.gahvilacore.minestom.server.whitelist.WhitelistManager.WhitelistEntry;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

/**
 * Standard Minecraft-style {@code /whitelist} administration command (console &amp; admins).
 */
public final class WhitelistCommand extends Command {

    private static final Logger LOGGER = LoggerFactory.getLogger(WhitelistCommand.class);
    private final WhitelistManager whitelist;

    public WhitelistCommand(WhitelistManager whitelist, GahvilaCoreMinestom core) {
        super("whitelist", "wl");
        this.whitelist = whitelist;

        setCondition((sender, commandString) ->
                core.hasPermission(sender, GahvilaCorePermissions.WHITELIST)
                        || core.hasPermission(sender, GahvilaCorePermissions.COMMAND_ADMIN)
                        || core.hasPermission(sender, GahvilaCorePermissions.SERVER_ADMIN));

        setDefaultExecutor((sender, ctx) -> sendUsage(sender));

        addSyntax((sender, ctx) -> {
            int kicked = whitelist.setEnabled(true);
            LOGGER.info("[Whitelist] {} enabled whitelist (kicked={})", actorName(sender), kicked);
            String extra = kicked > 0 ? " <gray>(potkittu " + kicked + " pelaajaa)</gray>" : "";
            sender.sendMessage(toMM("<green>Whitelist on nyt <b>PÄÄLLÄ</b>.</green>" + extra));
        }, ArgumentType.Literal("on"));

        addSyntax((sender, ctx) -> {
            whitelist.setEnabled(false);
            LOGGER.info("[Whitelist] {} disabled whitelist", actorName(sender));
            sender.sendMessage(toMM("<yellow>Whitelist on nyt <b>POIS PÄÄLTÄ</b>.</yellow>"));
        }, ArgumentType.Literal("off"));

        addSyntax((sender, ctx) -> sendStatus(sender), ArgumentType.Literal("status"));
        addSyntax((sender, ctx) -> sendList(sender), ArgumentType.Literal("list"));

        addSyntax((sender, ctx) -> {
            whitelist.load();
            sender.sendMessage(toMM("<green>Whitelist ladattiin uudelleen (<white>"
                    + whitelist.getEntries().size() + "</white> pelaajaa, tila: "
                    + (whitelist.isEnabled() ? "<green>PÄÄLLÄ</green>" : "<yellow>POIS</yellow>") + ").</green>"));
        }, ArgumentType.Literal("reload"));

        var addTargetArg = ArgumentType.Word("player");
        addTargetArg.setSuggestionCallback((sender, ctx, suggestion) -> {
            for (Player p : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
                suggestion.addEntry(new SuggestionEntry(p.getUsername()));
            }
        });
        addSyntax((sender, ctx) -> {
            String target = ctx.get(addTargetArg);
            if (whitelist.add(target)) {
                LOGGER.info("[Whitelist] {} added '{}' to whitelist", actorName(sender), target);
                sender.sendMessage(toMM("<green>Lisättiin <white>" + target + "</white> whitelistille.</green>"));
            } else {
                sender.sendMessage(toMM("<yellow><white>" + target + "</white> on jo whitelistillä.</yellow>"));
            }
        }, ArgumentType.Literal("add"), addTargetArg);

        var removeTargetArg = ArgumentType.Word("player");
        removeTargetArg.setSuggestionCallback((sender, ctx, suggestion) -> {
            for (WhitelistEntry e : whitelist.getEntries()) {
                if (e.name != null && !e.name.isBlank()) {
                    suggestion.addEntry(new SuggestionEntry(e.name));
                } else if (e.uuid != null && !e.uuid.isBlank()) {
                    suggestion.addEntry(new SuggestionEntry(e.uuid));
                }
            }
        });
        addSyntax((sender, ctx) -> {
            String target = ctx.get(removeTargetArg);
            if (whitelist.remove(target)) {
                LOGGER.info("[Whitelist] {} removed '{}' from whitelist", actorName(sender), target);
                sender.sendMessage(toMM("<green>Poistettiin <white>" + target + "</white> whitelistiltä.</green>"));
            } else {
                sender.sendMessage(toMM("<red><white>" + target + "</white> ei ole whitelistillä.</red>"));
            }
        }, ArgumentType.Literal("remove"), removeTargetArg);

        var enforceLit = ArgumentType.Literal("enforce");
        addSyntax((sender, ctx) -> {
            whitelist.setEnforceOnEnable(true);
            int kicked = whitelist.isEnabled() ? whitelist.kickDisallowedOnlinePlayers() : 0;
            String extra = kicked > 0 ? " <gray>(potkittu " + kicked + " pelaajaa)</gray>" : "";
            sender.sendMessage(toMM("<green>Whitelist enforce on nyt <b>PÄÄLLÄ</b>.</green>" + extra));
        }, enforceLit, ArgumentType.Literal("on"));
        addSyntax((sender, ctx) -> {
            whitelist.setEnforceOnEnable(false);
            sender.sendMessage(toMM("<yellow>Whitelist enforce on nyt <b>POIS PÄÄLTÄ</b>.</yellow>"));
        }, enforceLit, ArgumentType.Literal("off"));

        var messageArg = ArgumentType.StringArray("message");
        addSyntax((sender, ctx) -> {
            String raw = String.join(" ", ctx.get(messageArg));
            whitelist.setKickMessage(raw);
            sender.sendMessage(toMM("<green>Whitelist-viesti päivitetty:</green> ").append(whitelist.getKickMessageComponent()));
        }, ArgumentType.Literal("message"), messageArg);
    }

    private void sendStatus(CommandSender sender) {
        sender.sendMessage(toMM("<aqua>Whitelist:</aqua> tila="
                + (whitelist.isEnabled() ? "<green><b>PÄÄLLÄ</b></green>" : "<yellow><b>POIS</b></yellow>")
                + " <gray>|</gray> pelaajia=<white>" + whitelist.getEntries().size() + "</white>"
                + " <gray>|</gray> admin-ohitus=" + (whitelist.isAllowAdmins() ? "<green>kyllä</green>" : "<red>ei</red>")
                + " <gray>|</gray> enforce=" + (whitelist.isEnforceOnEnable() ? "<green>kyllä</green>" : "<gray>ei</gray>")));
    }

    private void sendList(CommandSender sender) {
        List<WhitelistEntry> entries = whitelist.getEntries();
        if (entries.isEmpty()) {
            sender.sendMessage(toMM("<yellow>Whitelist on tyhjä.</yellow>"));
            return;
        }
        sender.sendMessage(toMM("<aqua>Whitelist (<white>" + entries.size() + "</white>):</aqua>"));
        for (WhitelistEntry e : entries) {
            String display = (e.name != null ? e.name : "<tuntematon>")
                    + (e.uuid != null ? " <gray>(" + e.uuid + ")</gray>" : " <dark_gray>(UUID haetaan kirjautuessa)</dark_gray>");
            sender.sendMessage(toMM("  <gray>- <white>" + display + "</white></gray>"));
        }
    }

    private static String actorName(CommandSender sender) {
        return sender instanceof Player p ? p.getUsername() : "Console";
    }

    private static void sendUsage(CommandSender sender) {
        sender.sendMessage(toMM("""
                <aqua><b>Whitelist-komennot:</b></aqua>
                  <white>/whitelist on|off</white> <gray>- kytke whitelist päälle/pois</gray>
                  <white>/whitelist add|remove <pelaaja|uuid></white> <gray>- lisää tai poista</gray>
                  <white>/whitelist list|status|reload</white> <gray>- näytä tai lataa uudelleen</gray>
                  <white>/whitelist enforce on|off</white> <gray>- potki listan ulkopuoliset heti</gray>
                  <white>/whitelist message <viesti></white> <gray>- aseta potkuviesti (MiniMessage)</gray>"""));
    }
}
