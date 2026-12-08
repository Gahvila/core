package net.gahvila.gahvilacore.minestom.pets;

import net.gahvila.gahvilacore.minestom.permission.MinestomPermissionProvider;
import net.gahvila.gahvilacore.pets.PetUiSpec;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;

/**
 * Minestom {@code /pet} command (aliases: {@code pets}, {@code lemmikki}, {@code lemmikit})
 * matching Paper's {@code PaperPetCommand}.
 */
public class MinestomPetCommand extends Command {

    public MinestomPetCommand(
            MinestomPetDialogMenu dialogMenu,
            MinestomPetManager petManager,
            MinestomPermissionProvider permissions
    ) {
        super("pet", "pets", "lemmikki", "lemmikit");

        // /pet -> open main dialog
        setDefaultExecutor((sender, context) -> {
            if (sender instanceof Player player) {
                dialogMenu.showMainDialog(player);
            }
        });

        // /pet select -> open selection dialog
        addSyntax((sender, context) -> {
            if (sender instanceof Player player) {
                dialogMenu.showTypeDialog(player);
            }
        }, ArgumentType.Literal("select"));

        // /pet clear & /pet off
        addSyntax((sender, context) -> {
            if (sender instanceof Player player) {
                player.sendMessage(PetUiSpec.executeClear(
                        petManager.getCore(), player.getUuid(), player.getUsername()));
            }
        }, ArgumentType.Literal("clear"));

        addSyntax((sender, context) -> {
            if (sender instanceof Player player) {
                player.sendMessage(PetUiSpec.executeClear(
                        petManager.getCore(), player.getUuid(), player.getUsername()));
            }
        }, ArgumentType.Literal("off"));

        // /pet set <pet>
        var petArg = ArgumentType.Word("pet");
        petArg.setSuggestionCallback((sender, context, suggestion) -> {
            String remaining = lastToken(suggestion.getInput());
            for (String s : PetUiSpec.getSetSuggestions(
                    petManager.getCore().getRegistry(),
                    perm -> permissions.hasPermission(sender, perm),
                    remaining)) {
                suggestion.addEntry(new SuggestionEntry(s));
            }
        });
        addSyntax((sender, context) -> {
            if (sender instanceof Player player) {
                String input = context.get(petArg);
                PetUiSpec.SetCommandResult result = PetUiSpec.executeSet(
                        petManager.getCore(), player.getUuid(), player.getUsername(), input);
                player.sendMessage(result.message());
            }
        }, ArgumentType.Literal("set"), petArg);
    }

    private static String lastToken(String input) {
        if (input == null || input.isEmpty()) return "";
        String cleaned = input.replace("\0", "");
        int idx = cleaned.lastIndexOf(' ');
        return idx >= 0 ? cleaned.substring(idx + 1) : cleaned;
    }
}
