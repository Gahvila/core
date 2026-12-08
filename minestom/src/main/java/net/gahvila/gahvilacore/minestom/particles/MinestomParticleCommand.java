package net.gahvila.gahvilacore.minestom.particles;

import net.gahvila.gahvilacore.minestom.permission.MinestomPermissionProvider;
import net.gahvila.gahvilacore.particles.ParticleUiSpec;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;

/**
 * Minestom {@code /particles} command (aliases: {@code particle}, {@code partikkelit})
 * matching Paper's {@code ParticleCommand}.
 */
public class MinestomParticleCommand extends Command {

    public MinestomParticleCommand(
            MinestomParticleDialogMenu dialogMenu,
            MinestomParticleManager particleManager,
            MinestomPermissionProvider permissions
    ) {
        super("particles", "particle", "partikkelit");

        // /particles -> open main dialog
        setDefaultExecutor((sender, context) -> {
            if (sender instanceof Player player) {
                dialogMenu.showMainDialog(player);
            }
        });

        // /particles select -> open selection dialog
        addSyntax((sender, context) -> {
            if (sender instanceof Player player) {
                dialogMenu.showTypeDialog(player);
            }
        }, ArgumentType.Literal("select"));

        // /particles clear & /particles off
        addSyntax((sender, context) -> {
            if (sender instanceof Player player) {
                player.sendMessage(ParticleUiSpec.executeClear(
                        particleManager.getCore(), player.getUuid(), player.getUsername()));
            }
        }, ArgumentType.Literal("clear"));

        addSyntax((sender, context) -> {
            if (sender instanceof Player player) {
                player.sendMessage(ParticleUiSpec.executeClear(
                        particleManager.getCore(), player.getUuid(), player.getUsername()));
            }
        }, ArgumentType.Literal("off"));

        // /particles set <particle>
        var particleArg = ArgumentType.Word("particle");
        particleArg.setSuggestionCallback((sender, context, suggestion) -> {
            String remaining = lastToken(suggestion.getInput());
            for (String s : ParticleUiSpec.getSetSuggestions(
                    perm -> permissions.hasPermission(sender, perm), remaining)) {
                suggestion.addEntry(new SuggestionEntry(s));
            }
        });
        addSyntax((sender, context) -> {
            if (sender instanceof Player player) {
                String input = context.get(particleArg);
                ParticleUiSpec.SetCommandResult result = ParticleUiSpec.executeSet(
                        particleManager.getCore(), player.getUuid(), player.getUsername(), input);
                player.sendMessage(result.message());
            }
        }, ArgumentType.Literal("set"), particleArg);
    }

    private static String lastToken(String input) {
        if (input == null || input.isEmpty()) return "";
        // Minestom's TabCompleteListener appends '\0' when the command buffer ends with a space
        String cleaned = input.replace("\0", "");
        int idx = cleaned.lastIndexOf(' ');
        return idx >= 0 ? cleaned.substring(idx + 1) : cleaned;
    }
}
