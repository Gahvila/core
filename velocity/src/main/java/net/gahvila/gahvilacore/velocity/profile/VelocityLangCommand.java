package net.gahvila.gahvilacore.velocity.profile;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.velocitypowered.api.command.BrigadierCommand;
import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.LangKey;
import net.gahvila.gahvilacore.i18n.Language;
import net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity;

import java.util.List;
import java.util.Locale;

/**
 * Proxy-wide language selection command ({@code /lang}, {@code /language}, {@code /kieli}).
 * Opens the native language picker dialog when invoked without arguments, or switches directly
 * when passed a language code/name ({@code fi}, {@code en}, {@code suomi}, {@code english}).
 */
public class VelocityLangCommand {

    private static final List<String> SUGGESTIONS = List.of("fi", "en", "suomi", "english");

    private final GahvilaCoreVelocity plugin;
    private final ProxyServer server;
    private final VelocityProfileManager profileManager;
    private final VelocityProfileDialogMenu dialogMenu;

    public VelocityLangCommand(
            GahvilaCoreVelocity plugin,
            ProxyServer server,
            VelocityProfileManager profileManager,
            VelocityProfileDialogMenu dialogMenu
    ) {
        this.plugin = plugin;
        this.server = server;
        this.profileManager = profileManager;
        this.dialogMenu = dialogMenu;
    }

    public void register() {
        CommandManager cmdMgr = server.getCommandManager();
        LiteralCommandNode<CommandSource> node = LiteralArgumentBuilder.<CommandSource>literal("lang")
                .executes(ctx -> {
                    if (ctx.getSource() instanceof Player player) {
                        dialogMenu.showLanguageDialog(player);
                    } else {
                        ctx.getSource().sendMessage(GahvilaLang.mm(Language.DEFAULT, LangKey.PLAYERS_ONLY));
                    }
                    return Command.SINGLE_SUCCESS;
                })
                .then(RequiredArgumentBuilder.<CommandSource, String>argument("language", StringArgumentType.word())
                        .suggests((ctx, builder) -> {
                            String rem = builder.getRemaining().toLowerCase(Locale.ROOT);
                            for (String s : SUGGESTIONS) {
                                if (s.startsWith(rem)) {
                                    builder.suggest(s);
                                }
                            }
                            return builder.buildFuture();
                        })
                        .executes(ctx -> {
                            if (!(ctx.getSource() instanceof Player player)) {
                                ctx.getSource().sendMessage(GahvilaLang.mm(Language.DEFAULT, LangKey.PLAYERS_ONLY));
                                return Command.SINGLE_SUCCESS;
                            }
                            String raw = StringArgumentType.getString(ctx, "language");
                            Language parsed = Language.parseUserInput(raw);
                            if (parsed == null) {
                                player.sendMessage(GahvilaLang.mm(player.getUniqueId(), LangKey.LANG_USAGE));
                                return Command.SINGLE_SUCCESS;
                            }
                            profileManager.setLanguage(player, parsed);
                            player.sendMessage(GahvilaLang.mm(parsed, LangKey.LANG_SET, parsed.nativeName()));
                            return Command.SINGLE_SUCCESS;
                        }))
                .build();

        cmdMgr.register(
                cmdMgr.metaBuilder("lang")
                        .aliases("language", "kieli")
                        .plugin(plugin)
                        .build(),
                new BrigadierCommand(node)
        );
    }
}
