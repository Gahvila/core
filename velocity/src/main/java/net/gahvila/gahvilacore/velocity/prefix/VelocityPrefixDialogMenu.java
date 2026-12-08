package net.gahvila.gahvilacore.velocity.prefix;

import com.github.retrooper.packetevents.protocol.dialog.Dialog;
import com.github.retrooper.packetevents.protocol.dialog.body.DialogBody;
import com.github.retrooper.packetevents.protocol.dialog.button.ActionButton;
import com.velocitypowered.api.proxy.Player;
import net.gahvila.gahvilacore.profiles.prefix.backend.enums.Prefix;
import net.gahvila.gahvilacore.profiles.prefix.backend.enums.PrefixTypes;
import net.gahvila.gahvilacore.profiles.prefix.backend.enums.prefixtype.Gradient;
import net.gahvila.gahvilacore.profiles.prefix.backend.enums.prefixtype.Single;
import net.gahvila.gahvilacore.profiles.prefix.backend.enums.RankColorPack;
import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.LangKey;
import net.gahvila.gahvilacore.i18n.Language;
import net.gahvila.gahvilacore.velocity.dialog.VelocityDialogHelper;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

public class VelocityPrefixDialogMenu {

    private static final String DIVIDER_MM = "<st>                                           </st>";
    private static final int MAX_RECENT_COLORS = 6;

    private final VelocityPrefixManager prefixManager;
    private final Map<UUID, String> lastColorView = new ConcurrentHashMap<>();
    private final Map<UUID, String> lastPrefixView = new ConcurrentHashMap<>();
    private final Map<UUID, Deque<String>> recentColors = new ConcurrentHashMap<>();

    public VelocityPrefixDialogMenu(VelocityPrefixManager prefixManager) {
        this.prefixManager = prefixManager;
    }

    public void showMain(Player player) {
        if (player == null || !player.isActive()) return;
        Language lang = GahvilaLang.get(player.getUniqueId());
        lastPrefixView.put(player.getUniqueId(), "main");
        List<DialogBody> bodies = buildPreviewBody(player, lang, "main");
        List<ActionButton> buttons = List.of(
                VelocityDialogHelper.customButton(toMM(lang.pick("<b>Prefixin valinta</b>", "<b>Choose Prefix</b>")), Component.empty(), 150, "prefix/type"),
                VelocityDialogHelper.customButton(toMM(lang.pick("<b>Värin valinta</b>", "<b>Choose Color</b>")), Component.empty(), 150, "prefix/color")
        );
        Dialog dialog = VelocityDialogHelper.multiAction(
                GahvilaLang.mm(lang, LangKey.PREFIX_TITLE_MAIN),
                bodies,
                buttons,
                VelocityDialogHelper.closeButton(GahvilaLang.mm(lang, LangKey.UI_CLOSE_MENU)),
                2
        );
        VelocityDialogHelper.sendDialog(player, dialog);
    }

    public void showPrefixType(Player player) {
        if (player == null || !player.isActive()) return;
        Language lang = GahvilaLang.get(player.getUniqueId());
        lastPrefixView.put(player.getUniqueId(), "type");
        List<ActionButton> dynamicButtons = new ArrayList<>();
        for (Prefix prefix : Prefix.values()) {
            if (player.hasPermission(prefix.getPermissionNode())) {
                String labelText = prefix.getDisplayName().isEmpty()
                        ? lang.pick("Oletus", "Default")
                        : prefix.getDisplayName();
                dynamicButtons.add(VelocityDialogHelper.customButton(
                        toMM("<b>" + labelText),
                        Component.empty(),
                        75,
                        "prefix/set/" + prefix.name().toLowerCase(Locale.ROOT)
                ));
            }
        }

        List<DialogBody> bodies = new ArrayList<>(buildPreviewBody(player, lang, "type"));
        bodies.add(VelocityDialogHelper.plainBody(toMM(lang.pick(
                "Valitse alta etuliite minkä haluat itsellesi käyttöön:",
                "Choose the prefix you want to use below:"))));

        Dialog dialog = VelocityDialogHelper.multiAction(
                GahvilaLang.mm(lang, LangKey.PREFIX_TITLE_TYPE),
                bodies,
                dynamicButtons,
                VelocityDialogHelper.customButton(GahvilaLang.mm(lang, LangKey.UI_MAIN_MENU), Component.empty(), 150, "prefix/main"),
                4
        );
        VelocityDialogHelper.sendDialog(player, dialog);
    }

    public void showPrefixColor(Player player) {
        if (player == null || !player.isActive()) return;
        Language lang = GahvilaLang.get(player.getUniqueId());
        lastColorView.put(player.getUniqueId(), "color");
        lastPrefixView.put(player.getUniqueId(), "color");

        List<DialogBody> bodies = new ArrayList<>(buildPreviewBody(player, lang, "color"));
        Component recentRow = buildRecentColorsRow(player, lang);
        if (recentRow != null) {
            bodies.add(VelocityDialogHelper.plainBody(recentRow, 310));
        }
        bodies.add(VelocityDialogHelper.plainBody(toMM(lang.pick(
                "<white>Valitse väripaketti alta:</white>",
                "<white>Choose a color pack below:</white>"))));

        List<ActionButton> buttons = new ArrayList<>();
        for (RankColorPack pack : RankColorPack.values()) {
            boolean unlocked = prefixManager.hasAccess(player, pack);
            int unlockedInPack = countUnlockedInPack(player, pack);
            boolean canOpen = unlocked || unlockedInPack > 0;
            String packName = pack.getDisplayName(lang);

            String statusPrefix = unlocked
                    ? "<green>✔</green> "
                    : (unlockedInPack > 0 ? "<yellow>★</yellow> " : "<gray>🔒</gray> ");
            String label = statusPrefix + "<white><b>" + packName + "</b> (</white><yellow>"
                    + unlockedInPack + "</yellow><white>/</white><yellow>" + pack.getTotalColorCount() + "</yellow><white>)</white>";

            StringBuilder tooltip = new StringBuilder();
            tooltip.append("<white>").append(pack.getDescription(lang)).append("</white>");
            String summary = pack.formatUnlockSummary(lang);
            if (!summary.isEmpty()) {
                tooltip.append("<newline>").append(summary);
            }
            if (unlocked) {
                tooltip.append("<newline><gray>").append(lang.pick("Klikkaa selataksesi värejä", "Click to browse colors")).append("</gray>");
            } else if (unlockedInPack > 0) {
                tooltip.append("<newline><gray>").append(lang.pick(
                        "Omistat osan paketin väreistä. Avaa koko paketti arvolla <b>" + packName + "</b> (/golikot kauppa)",
                        "You own some colors in this pack. Unlock all with rank <b>" + packName + "</b> (/golikot shop)"))
                        .append("</gray>");
            } else {
                tooltip.append("<newline><gray>").append(lang.pick(
                        "Avaa ostamalla arvo <b>" + packName + "</b> (/golikot kauppa)",
                        "Unlock by purchasing rank <b>" + packName + "</b> (/golikot shop)"))
                        .append("</gray>");
            }

            buttons.add(VelocityDialogHelper.customButton(
                    toMM(label),
                    toMM(tooltip.toString()),
                    190,
                    canOpen ? "prefix/pack/" + pack.name().toLowerCase(Locale.ROOT)
                            : "prefix/packlocked/" + pack.name().toLowerCase(Locale.ROOT)
            ));
        }

        buttons.add(VelocityDialogHelper.customButton(
                toMM(lang.pick("<white><b>Kaikki omat värit</b></white>", "<white><b>All unlocked colors</b></white>")),
                toMM(lang.pick(
                        "<gray>Näytä kaikki käytössäsi olevat värit ja liukuvärit yhdessä listassa</gray>",
                        "<gray>Show all colors and gradients you own in one list</gray>")),
                190,
                "prefix/pack/all"
        ));

        Dialog dialog = VelocityDialogHelper.multiAction(
                toMM(lang.pick("<b>Prefix | Väripaketit</b>", "<b>Prefix | Color Packs</b>")),
                bodies,
                buttons,
                VelocityDialogHelper.customButton(GahvilaLang.mm(lang, LangKey.UI_MAIN_MENU), Component.empty(), 150, "prefix/main"),
                2
        );
        VelocityDialogHelper.sendDialog(player, dialog);
    }

    public void showColorPack(Player player, RankColorPack pack) {
        if (player == null || !player.isActive() || pack == null) return;
        Language lang = GahvilaLang.get(player.getUniqueId());
        String packId = pack.name().toLowerCase(Locale.ROOT);
        lastColorView.put(player.getUniqueId(), packId);
        lastPrefixView.put(player.getUniqueId(), "pack:" + packId);
        String packName = pack.getDisplayName(lang);

        record ColorChoice(boolean isGradient, String sortKey, ActionButton button) {}
        List<ColorChoice> choices = new ArrayList<>();

        for (Single single : pack.getSingles()) {
            if (prefixManager.hasAccess(player, single)) {
                String displayName = single.getDisplayName();
                ActionButton btn = VelocityDialogHelper.customButton(
                        toMM("<color:" + single.getColor() + ">" + displayName + "</color>"),
                        toMM("<color:" + single.getColor() + ">" + displayName + "</color><newline><gray>"
                                + lang.pick("Väripaketti", "Color pack") + ": " + packName + "</gray>"),
                        80,
                        "prefix/single/" + single.name().toLowerCase(Locale.ROOT)
                );
                choices.add(new ColorChoice(false, displayName, btn));
            }
        }

        for (Gradient gradient : pack.getGradients()) {
            if (prefixManager.hasAccess(player, gradient)) {
                String displayName = gradient.getDisplayName();
                ActionButton btn = VelocityDialogHelper.customButton(
                        toMM("<gradient:" + gradient.getGradient() + ">" + displayName + "</gradient>"),
                        toMM("<gradient:" + gradient.getGradient() + ">" + displayName + "</gradient><newline><gray>"
                                + lang.pick("Liukuväri", "Gradient") + " • " + packName + "</gray>"),
                        80,
                        "prefix/gradient/" + gradient.name().toLowerCase(Locale.ROOT)
                );
                choices.add(new ColorChoice(true, displayName, btn));
            }
        }

        choices.sort(Comparator.comparing(ColorChoice::isGradient).thenComparing(ColorChoice::sortKey));
        List<ActionButton> dynamicButtons = choices.stream().map(ColorChoice::button).toList();

        List<DialogBody> bodies = new ArrayList<>(buildPreviewBody(player, lang, "color"));
        Component recentRow = buildRecentColorsRow(player, lang);
        if (recentRow != null) {
            bodies.add(VelocityDialogHelper.plainBody(recentRow, 310));
        }
        bodies.add(VelocityDialogHelper.plainBody(toMM("<white>" + pack.getDescription(lang) + "</white>")));

        Dialog dialog = VelocityDialogHelper.multiAction(
                toMM(lang.pick("<b>Väripaketti | " + packName + "</b>", "<b>Color Pack | " + packName + "</b>")),
                bodies,
                dynamicButtons,
                VelocityDialogHelper.customButton(toMM(lang.pick("◀ <b>Väripaketit</b>", "◀ <b>Color Packs</b>")), Component.empty(), 150, "prefix/color"),
                4
        );
        VelocityDialogHelper.sendDialog(player, dialog);
    }

    public void showAllUnlockedColors(Player player) {
        if (player == null || !player.isActive()) return;
        Language lang = GahvilaLang.get(player.getUniqueId());
        lastColorView.put(player.getUniqueId(), "all");
        lastPrefixView.put(player.getUniqueId(), "pack:all");

        record ColorChoice(String sortKey, ActionButton button) {}
        List<ColorChoice> choices = new ArrayList<>();

        for (Gradient gradient : Gradient.values()) {
            if (prefixManager.hasAccess(player, gradient)) {
                String displayName = gradient.getDisplayName();
                RankColorPack pack = RankColorPack.forGradient(gradient);
                ActionButton btn = VelocityDialogHelper.customButton(
                        toMM("<gradient:" + gradient.getGradient() + ">" + displayName + "</gradient>"),
                        toMM("<gradient:" + gradient.getGradient() + ">" + displayName + "</gradient><newline><gray>"
                                + lang.pick("Liukuväri", "Gradient") + " • " + pack.getDisplayName(lang) + "</gray>"),
                        80,
                        "prefix/gradient/" + gradient.name().toLowerCase(Locale.ROOT)
                );
                choices.add(new ColorChoice(displayName, btn));
            }
        }

        for (Single single : Single.values()) {
            if (prefixManager.hasAccess(player, single)) {
                String displayName = single.getDisplayName();
                RankColorPack pack = RankColorPack.forSingle(single);
                ActionButton btn = VelocityDialogHelper.customButton(
                        toMM("<color:" + single.getColor() + ">" + displayName + "</color>"),
                        toMM("<color:" + single.getColor() + ">" + displayName + "</color><newline><gray>"
                                + lang.pick("Väri", "Color") + " • " + pack.getDisplayName(lang) + "</gray>"),
                        80,
                        "prefix/single/" + single.name().toLowerCase(Locale.ROOT)
                );
                choices.add(new ColorChoice(displayName, btn));
            }
        }

        choices.sort(Comparator.comparing(ColorChoice::sortKey));
        List<ActionButton> dynamicButtons = choices.stream().map(ColorChoice::button).toList();

        List<DialogBody> bodies = new ArrayList<>(buildPreviewBody(player, lang, "color"));
        Component recentRow = buildRecentColorsRow(player, lang);
        if (recentRow != null) {
            bodies.add(VelocityDialogHelper.plainBody(recentRow, 310));
        }
        bodies.add(VelocityDialogHelper.plainBody(toMM(lang.pick(
                "<white>Valitse alta väri minkä haluat itsellesi käyttöön:</white>",
                "<white>Choose the color you want to use below:</white>"))));

        Dialog dialog = VelocityDialogHelper.multiAction(
                toMM(lang.pick("<b>Prefix | Kaikki omat värit</b>", "<b>Prefix | All Unlocked Colors</b>")),
                bodies,
                dynamicButtons,
                VelocityDialogHelper.customButton(toMM(lang.pick("◀ <b>Väripaketit</b>", "◀ <b>Color Packs</b>")), Component.empty(), 150, "prefix/color"),
                4
        );
        VelocityDialogHelper.sendDialog(player, dialog);
    }

    private void reopenCurrentColorView(Player player) {
        String view = lastColorView.getOrDefault(player.getUniqueId(), "all");
        if ("all".equals(view)) {
            showAllUnlockedColors(player);
            return;
        }
        RankColorPack pack = RankColorPack.forGroupId(view);
        if (pack != null) {
            showColorPack(player, pack);
        } else {
            showPrefixColor(player);
        }
    }

    private int countUnlockedInPack(Player player, RankColorPack pack) {
        int count = 0;
        for (Single s : pack.getSingles()) {
            if (prefixManager.hasAccess(player, s)) count++;
        }
        for (Gradient g : pack.getGradients()) {
            if (prefixManager.hasAccess(player, g)) count++;
        }
        return count;
    }

    public void handlePrefixClick(Player player, String key) {
        if (player == null || !player.isActive() || key == null) return;
        Language lang = GahvilaLang.get(player.getUniqueId());

        switch (key) {
            case "prefix/main" -> showMain(player);
            case "prefix/type" -> showPrefixType(player);
            case "prefix/color" -> showPrefixColor(player);
            case "prefix/pack/all" -> showAllUnlockedColors(player);
            case "prefix/cycle/prev" -> cyclePrefix(player, -1);
            case "prefix/cycle/next" -> cyclePrefix(player, 1);
            default -> {
                if (key.startsWith("prefix/pack/")) {
                    String packName = key.substring("prefix/pack/".length());
                    RankColorPack pack = RankColorPack.forGroupId(packName);
                    if (pack != null && (prefixManager.hasAccess(player, pack) || countUnlockedInPack(player, pack) > 0)) {
                        showColorPack(player, pack);
                    } else {
                        showPrefixColor(player);
                    }
                } else if (key.startsWith("prefix/packlocked/")) {
                    String packName = key.substring("prefix/packlocked/".length());
                    RankColorPack pack = RankColorPack.forGroupId(packName);
                    if (pack != null) {
                        String pName = pack.getDisplayName(lang);
                        player.sendMessage(toMM(lang.pick(
                                "<white>Väripaketti <b>" + pName + "</b> aukeaa ostamalla arvon <b>" + pName + "</b> komennolla <yellow>/golikot kauppa</yellow>.</white>",
                                "<white>Color pack <b>" + pName + "</b> unlocks by purchasing rank <b>" + pName + "</b> via <yellow>/golikot shop</yellow>.</white>")));
                    }
                    showPrefixColor(player);
                } else if (key.startsWith("prefix/set/")) {
                    String enumName = key.substring("prefix/set/".length()).toUpperCase(Locale.ROOT);
                    try {
                        Prefix prefix = Prefix.valueOf(enumName);
                        if (player.hasPermission(prefix.getPermissionNode())) {
                            prefixManager.setPrefix(player, prefix);
                        } else {
                            player.sendMessage(GahvilaLang.mm(lang, LangKey.NO_PERMISSION));
                        }
                    } catch (IllegalArgumentException ignored) {
                    }
                    showPrefixType(player);
                } else if (key.startsWith("prefix/gradient/")) {
                    String enumName = key.substring("prefix/gradient/".length()).toUpperCase(Locale.ROOT);
                    try {
                        Gradient gradient = Gradient.valueOf(enumName);
                        if (prefixManager.hasAccess(player, gradient)) {
                            prefixManager.setPrefixType(player, PrefixTypes.GRADIENT);
                            prefixManager.setGradient(player, gradient);
                            recordRecentColor(player.getUniqueId(), "gradient:" + gradient.name());
                        } else {
                            player.sendMessage(GahvilaLang.mm(lang, LangKey.NO_PERMISSION));
                        }
                    } catch (IllegalArgumentException ignored) {
                    }
                    reopenCurrentColorView(player);
                } else if (key.startsWith("prefix/single/")) {
                    String enumName = key.substring("prefix/single/".length()).toUpperCase(Locale.ROOT);
                    try {
                        Single single = Single.valueOf(enumName);
                        if (prefixManager.hasAccess(player, single)) {
                            prefixManager.setPrefixType(player, PrefixTypes.SINGLE);
                            prefixManager.setSingle(player, single);
                            recordRecentColor(player.getUniqueId(), "single:" + single.name());
                        } else {
                            player.sendMessage(GahvilaLang.mm(lang, LangKey.NO_PERMISSION));
                        }
                    } catch (IllegalArgumentException ignored) {
                    }
                    reopenCurrentColorView(player);
                }
            }
        }
    }

    private List<Prefix> getUnlockedPrefixes(Player player) {
        List<Prefix> unlocked = new ArrayList<>();
        for (Prefix p : Prefix.values()) {
            if (player.hasPermission(p.getPermissionNode())) {
                unlocked.add(p);
            }
        }
        return unlocked;
    }

    private void cyclePrefix(Player player, int delta) {
        List<Prefix> unlocked = getUnlockedPrefixes(player);
        if (unlocked.size() <= 1) {
            reopenCurrentPrefixView(player);
            return;
        }
        Prefix current = prefixManager.getPrefix(player);
        int idx = unlocked.indexOf(current);
        if (idx < 0) {
            idx = 0;
        }
        int nextIdx = Math.floorMod(idx + delta, unlocked.size());
        prefixManager.setPrefix(player, unlocked.get(nextIdx));
        reopenCurrentPrefixView(player);
    }

    private void reopenCurrentPrefixView(Player player) {
        String view = lastPrefixView.getOrDefault(player.getUniqueId(), "main");
        switch (view) {
            case "type" -> showPrefixType(player);
            case "color" -> showPrefixColor(player);
            case "pack:all" -> showAllUnlockedColors(player);
            default -> {
                if (view.startsWith("pack:")) {
                    RankColorPack pack = RankColorPack.forGroupId(view.substring("pack:".length()));
                    if (pack != null) {
                        showColorPack(player, pack);
                        return;
                    }
                }
                showMain(player);
            }
        }
    }

    private void recordRecentColor(UUID uuid, String token) {
        Deque<String> deque = recentColors.computeIfAbsent(uuid, k -> new ArrayDeque<>());
        synchronized (deque) {
            deque.remove(token);
            deque.addFirst(token);
            while (deque.size() > MAX_RECENT_COLORS) {
                deque.removeLast();
            }
        }
    }

    private Component buildRecentColorsRow(Player player, Language lang) {
        Deque<String> deque = recentColors.get(player.getUniqueId());
        if (deque == null) {
            return null;
        }
        List<String> snapshot;
        synchronized (deque) {
            if (deque.isEmpty()) {
                return null;
            }
            snapshot = new ArrayList<>(deque);
        }

        Component row = toMM("<gray>" + lang.pick("Viimeisimmät: ", "Recent: ") + "</gray>");
        int added = 0;
        for (String token : snapshot) {
            if (token.startsWith("single:")) {
                try {
                    Single s = Single.valueOf(token.substring("single:".length()));
                    if (!prefixManager.hasAccess(player, s)) continue;
                    Component swatch = toMM("<color:" + s.getColor() + "><b>■■</b></color>")
                            .clickEvent(ClickEvent.custom(Key.key(VelocityDialogHelper.NAMESPACE,
                                    "prefix/single/" + s.name().toLowerCase(Locale.ROOT))))
                            .hoverEvent(HoverEvent.showText(toMM("<color:" + s.getColor() + ">" + s.getDisplayName()
                                    + "</color><br><gray>" + lang.pick("Klikkaa ottaaksesi käyttöön", "Click to apply") + "</gray>")));
                    if (added > 0) row = row.append(Component.text(" "));
                    row = row.append(swatch);
                    added++;
                } catch (IllegalArgumentException ignored) {
                }
            } else if (token.startsWith("gradient:")) {
                try {
                    Gradient g = Gradient.valueOf(token.substring("gradient:".length()));
                    if (!prefixManager.hasAccess(player, g)) continue;
                    Component swatch = toMM("<gradient:" + g.getGradient() + "><b>■■</b></gradient>")
                            .clickEvent(ClickEvent.custom(Key.key(VelocityDialogHelper.NAMESPACE,
                                    "prefix/gradient/" + g.name().toLowerCase(Locale.ROOT))))
                            .hoverEvent(HoverEvent.showText(toMM("<gradient:" + g.getGradient() + ">" + g.getDisplayName()
                                    + "</gradient><br><gray>" + lang.pick("Klikkaa ottaaksesi käyttöön", "Click to apply") + "</gray>")));
                    if (added > 0) row = row.append(Component.text(" "));
                    row = row.append(swatch);
                    added++;
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        return added > 0 ? row : null;
    }

    private List<DialogBody> buildPreviewBody(Player player, Language lang, String viewKind) {
        String safeName = GahvilaLang.escape(player.getUsername());
        Prefix activePrefix = prefixManager.getPrefix(player);
        String currentPrefix = activePrefix.getDisplayName();
        List<Prefix> unlocked = getUnlockedPrefixes(player);

        Component headerLine = toMM(lang.pick(
                "Tällä hetkellä etuliitteesi näyttää tältä:",
                "Your prefix currently looks like this:"));
        if (unlocked.size() > 1) {
            int idx = unlocked.indexOf(activePrefix);
            if (idx < 0) idx = 0;
            Prefix prev = unlocked.get(Math.floorMod(idx - 1, unlocked.size()));
            Prefix next = unlocked.get(Math.floorMod(idx + 1, unlocked.size()));
            String prevName = prev.getDisplayName().isEmpty() ? lang.pick("Oletus", "Default") : prev.getDisplayName();
            String nextName = next.getDisplayName().isEmpty() ? lang.pick("Oletus", "Default") : next.getDisplayName();

            Component prevArrow = toMM("<yellow><b>◀</b></yellow>")
                    .clickEvent(ClickEvent.custom(Key.key(VelocityDialogHelper.NAMESPACE, "prefix/cycle/prev")))
                    .hoverEvent(HoverEvent.showText(toMM(lang.pick(
                            "<gray>Edellinen etuliite: <white><b>" + prevName + "</b></white></gray>",
                            "<gray>Previous prefix: <white><b>" + prevName + "</b></white></gray>"))));
            Component nextArrow = toMM("<yellow><b>▶</b></yellow>")
                    .clickEvent(ClickEvent.custom(Key.key(VelocityDialogHelper.NAMESPACE, "prefix/cycle/next")))
                    .hoverEvent(HoverEvent.showText(toMM(lang.pick(
                            "<gray>Seuraava etuliite: <white><b>" + nextName + "</b></white></gray>",
                            "<gray>Next prefix: <white><b>" + nextName + "</b></white></gray>"))));

            headerLine = headerLine
                    .append(Component.text("  "))
                    .append(prevArrow)
                    .append(Component.text(" "))
                    .append(nextArrow);
        }

        boolean onColorScreen = "color".equals(viewKind);
        String previewClickKey = onColorScreen ? "prefix/type" : "prefix/color";
        String previewHover = onColorScreen
                ? lang.pick("<gray>Klikkaa vaihtaaksesi etuliitettä</gray>", "<gray>Click to change prefix</gray>")
                : lang.pick("<gray>Klikkaa vaihtaaksesi väriä</gray>", "<gray>Click to change color</gray>");

        Component clickablePrefixAndName = toMM(prefixManager.generatePrefixAndName(player))
                .clickEvent(ClickEvent.custom(Key.key(VelocityDialogHelper.NAMESPACE, previewClickKey)))
                .hoverEvent(HoverEvent.showText(toMM(previewHover)));

        Component previewLine = clickablePrefixAndName.append(toMM(
                " <yellow><b>></b></yellow> <white>" + lang.pick(
                        "moi, mun nimi on " + safeName + " ja mun lemppari prefix on " + currentPrefix,
                        "hey, my name is " + safeName + " and my favorite prefix is " + currentPrefix)
                        + "</white>"));

        return List.of(
                VelocityDialogHelper.plainBody(headerLine, 310),
                VelocityDialogHelper.plainBody(previewLine, 310),
                VelocityDialogHelper.plainBody(toMM(DIVIDER_MM))
        );
    }
}
