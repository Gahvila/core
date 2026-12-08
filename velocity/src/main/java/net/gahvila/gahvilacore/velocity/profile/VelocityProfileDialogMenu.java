package net.gahvila.gahvilacore.velocity.profile;

import com.github.retrooper.packetevents.protocol.dialog.Dialog;
import com.github.retrooper.packetevents.protocol.dialog.body.DialogBody;
import com.github.retrooper.packetevents.protocol.dialog.button.ActionButton;
import com.velocitypowered.api.proxy.Player;
import net.gahvila.gahvilacore.currency.GolikotFormat;
import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.LangKey;
import net.gahvila.gahvilacore.i18n.Language;
import net.gahvila.gahvilacore.model.PunishmentRecord;
import net.gahvila.gahvilacore.util.PlaytimeFormatter;
import net.gahvila.gahvilacore.velocity.currency.VelocityCurrencyManager;
import net.gahvila.gahvilacore.velocity.currency.VelocityRankShopManager;
import net.gahvila.gahvilacore.velocity.dialog.VelocityDialogHelper;
import net.gahvila.gahvilacore.velocity.playtime.VelocityPlaytimeManager;
import net.gahvila.gahvilacore.velocity.prefix.VelocityPrefixDialogMenu;
import net.gahvila.gahvilacore.velocity.prefix.VelocityPrefixManager;
import net.gahvila.gahvilacore.velocity.tracker.PlayerPositionTracker;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

public class VelocityProfileDialogMenu {

    private static final String DIVIDER_MM = "<st>                                           </st>";
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
            .withZone(ZoneId.of("Europe/Helsinki"));

    private final VelocityProfileManager profileManager;
    private final VelocityPrefixManager prefixManager;
    private final VelocityPlaytimeManager playtimeManager;
    private final VelocityPrefixDialogMenu prefixDialogMenu;
    private final PlayerPositionTracker positionTracker;
    private final VelocityCurrencyManager currencyManager;
    private final VelocityRankShopManager rankShopManager;

    public VelocityProfileDialogMenu(
            VelocityProfileManager profileManager,
            VelocityPrefixManager prefixManager,
            VelocityPlaytimeManager playtimeManager,
            VelocityPrefixDialogMenu prefixDialogMenu,
            PlayerPositionTracker positionTracker,
            VelocityCurrencyManager currencyManager,
            VelocityRankShopManager rankShopManager
    ) {
        this.profileManager = profileManager;
        this.prefixManager = prefixManager;
        this.playtimeManager = playtimeManager;
        this.prefixDialogMenu = prefixDialogMenu;
        this.positionTracker = positionTracker;
        this.currencyManager = currencyManager;
        this.rankShopManager = rankShopManager;
    }

    public void showLanguageDialog(Player player) {
        if (player == null || !player.isActive()) return;
        Language current = profileManager.getLanguage(player);

        List<DialogBody> bodies = List.of(
                VelocityDialogHelper.plainBody(GahvilaLang.mm(current, LangKey.LANG_CURRENT_LABEL)),
                VelocityDialogHelper.plainBody(toMM("<yellow><b>" + current.nativeName() + "</b></yellow>")),
                VelocityDialogHelper.plainBody(toMM(DIVIDER_MM)),
                VelocityDialogHelper.plainBody(GahvilaLang.mm(current, LangKey.LANG_PROMPT))
        );

        String fiLabel = current == Language.FI ? "<green><b>Suomi</b></green>" : "<b>Suomi</b>";
        String enLabel = current == Language.EN ? "<green><b>English</b></green>" : "<b>English</b>";

        List<ActionButton> buttons = List.of(
                VelocityDialogHelper.customButton(
                        toMM(fiLabel),
                        toMM(current == Language.FI
                                ? "<green>Käytössä</green>"
                                : current.pick("<gray>Vaihda kieleksi suomi</gray>", "<gray>Switch language to Finnish</gray>")),
                        150,
                        "lang/set/fi"
                ),
                VelocityDialogHelper.customButton(
                        toMM(enLabel),
                        toMM(current == Language.EN
                                ? "<green>Active</green>"
                                : current.pick("<gray>Vaihda kieleksi englanti</gray>", "<gray>Switch language to English</gray>")),
                        150,
                        "lang/set/en"
                )
        );

        Dialog dialog = VelocityDialogHelper.multiAction(
                GahvilaLang.mm(current, LangKey.LANG_TITLE),
                bodies,
                buttons,
                VelocityDialogHelper.closeButton(GahvilaLang.mm(current, LangKey.UI_CLOSE_MENU)),
                2
        );
        VelocityDialogHelper.sendDialog(player, dialog);
    }

    public void handleLangClick(Player player, String key) {
        if (player == null || !player.isActive() || key == null) return;
        Language chosen = switch (key) {
            case "lang/set/fi" -> Language.FI;
            case "lang/set/en" -> Language.EN;
            default -> null;
        };
        if (chosen == null) return;

        profileManager.setLanguage(player, chosen);
        VelocityDialogHelper.playUiClick(player, positionTracker, 1.2f);
        player.sendMessage(GahvilaLang.mm(chosen, LangKey.LANG_SET, chosen.nativeName()));
        showLanguageDialog(player);
    }

    public void showMain(Player player) {
        if (player == null || !player.isActive()) return;
        Language lang = profileManager.getLanguage(player);
        String prefixAndName = prefixManager != null ? prefixManager.generatePrefixAndName(player) : GahvilaLang.escape(player.getUsername());

        List<DialogBody> bodies = List.of(
                VelocityDialogHelper.plainBody(toMM(lang.pick(
                        "Tervetuloa profiiliisi, " + prefixAndName + "<white>!</white>",
                        "Welcome to your profile, " + prefixAndName + "<white>!</white>"))),
                VelocityDialogHelper.plainBody(toMM(lang.pick(
                        "<gray>Valitse haluamasi osio alta:</gray>",
                        "<gray>Choose a section below:</gray>"))),
                VelocityDialogHelper.plainBody(toMM(DIVIDER_MM))
        );

        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(VelocityDialogHelper.customButton(
                toMM(lang.pick("<b>Asetukset</b>", "<b>Settings</b>")),
                toMM(lang.pick("<gray>Muokkaa tilisi asetuksia ja yksityisyyttä</gray>", "<gray>Manage your account settings and privacy</gray>")),
                150,
                "profile/settings"
        ));
        buttons.add(VelocityDialogHelper.customButton(
                toMM(lang.pick("<b>Kosmetiikka</b>", "<b>Cosmetics</b>")),
                toMM(lang.pick("<gray>Etuliitteet, värit, partikkelit ja lemmikit</gray>", "<gray>Prefixes, colors, particles, and pets</gray>")),
                150,
                "profile/cosmetics"
        ));
        if (rankShopManager != null && rankShopManager.isEnabled()) {
            buttons.add(VelocityDialogHelper.customButton(
                    toMM(lang.pick("<b>Arvokauppa</b>", "<b>Rank Shop</b>")),
                    toMM(lang.pick(
                            "<white>Osta ja päivitä arvoja </white>" + GolikotFormat.STYLIZED_NAME_MM + "<white>-valuutalla</white>",
                            "<white>Buy and upgrade ranks with </white>" + GolikotFormat.STYLIZED_NAME_MM)),
                    150,
                    "rankshop/open_from_profile"
            ));
        }
        buttons.add(VelocityDialogHelper.customButton(
                toMM(lang.pick("<b>Omat tiedot</b>", "<b>My Data</b>")),
                toMM(lang.pick("<gray>Tarkastele sinusta tallennettuja tietoja</gray>", "<gray>View information stored about your account</gray>")),
                150,
                "profile/data"
        ));

        Dialog dialog = VelocityDialogHelper.multiAction(
                GahvilaLang.mm(lang, LangKey.PROFILE_TITLE_MAIN),
                bodies,
                buttons,
                VelocityDialogHelper.closeButton(GahvilaLang.mm(lang, LangKey.UI_CLOSE_MENU)),
                1
        );
        VelocityDialogHelper.sendDialog(player, dialog);
    }

    public void showSettings(Player player) {
        if (player == null || !player.isActive()) return;
        Language lang = profileManager.getLanguage(player);

        boolean discord = profileManager.isDiscordEnabled(player);
        boolean tpa = profileManager.isTpaEnabled(player);
        boolean speaker = profileManager.isSpeakerEnabled(player);
        boolean pack = profileManager.isGahvilaPackEnabled(player.getUniqueId());

        String discordStatus = discord
                ? lang.pick("<green><b>Päällä</b></green>", "<green><b>On</b></green>")
                : lang.pick("<red><b>Pois</b></red>", "<red><b>Off</b></red>");
        String tpaStatus = tpa
                ? lang.pick("<green><b>Sallittu</b></green>", "<green><b>Allowed</b></green>")
                : lang.pick("<red><b>Estetty</b></red>", "<red><b>Blocked</b></red>");
        String speakerStatus = speaker
                ? lang.pick("<green><b>Päällä</b></green>", "<green><b>On</b></green>")
                : lang.pick("<red><b>Pois</b></red>", "<red><b>Off</b></red>");
        String packStatus = pack
                ? lang.pick("<green><b>Käytössä</b></green>", "<green><b>Enabled</b></green>")
                : lang.pick("<red><b>Pois</b></red>", "<red><b>Off</b></red>");

        List<DialogBody> bodies = List.of(
                VelocityDialogHelper.plainBody(toMM(lang.pick(
                        "<gray>Muokkaa tilisi asetuksia alta:</gray>",
                        "<gray>Manage your account settings below:</gray>"))),
                VelocityDialogHelper.plainBody(toMM(DIVIDER_MM))
        );

        List<ActionButton> buttons = List.of(
                VelocityDialogHelper.customButton(
                        toMM(lang.pick("Kieli: ", "Language: ") + "<yellow><b>" + lang.nativeName() + "</b></yellow>"),
                        toMM(lang.pick(
                                "<gray>Vaihda käyttöliittymän kieli (Suomi / English)</gray>",
                                "<gray>Switch interface language (Suomi / English)</gray>")),
                        180,
                        "profile/toggle/language"
                ),
                VelocityDialogHelper.customButton(
                        toMM("Discord: " + discordStatus),
                        toMM(lang.pick(
                                "<gray>Kytke viestien siirtyminen Discordin ja pelin välillä</gray>",
                                "<gray>Toggle chat bridging between Discord and in-game</gray>")),
                        180,
                        "profile/toggle/discord"
                ),
                VelocityDialogHelper.customButton(
                        toMM(lang.pick("TPA-pyynnöt: ", "TPA requests: ") + tpaStatus),
                        toMM(lang.pick(
                                "<gray>Määrittää voivatko muut pelaajat lähettää sinulle TPA-pyyntöjä</gray>",
                                "<gray>Controls whether other players can send you TPA requests</gray>")),
                        180,
                        "profile/toggle/tpa"
                ),
                VelocityDialogHelper.customButton(
                        toMM(lang.pick("Kaiutintila: ", "Speaker mode: ") + speakerStatus),
                        toMM(lang.pick(
                                "<gray>Musiikin kuuleminen muiden kaiuttimista ja oman kaiuttimen käyttö</gray>",
                                "<gray>Hear music from nearby speakers and allow using your own speaker</gray>")),
                        180,
                        "profile/toggle/speaker"
                ),
                VelocityDialogHelper.customButton(
                        toMM(lang.pick("Resurssipakki: ", "Resource pack: ") + packStatus),
                        toMM(lang.pick(
                                "<gray>Palvelimen resurssipaketin automaattinen lataus</gray>",
                                "<gray>Automatically load the server resource pack</gray>")),
                        180,
                        "profile/toggle/pack"
                )
        );

        Dialog dialog = VelocityDialogHelper.multiAction(
                GahvilaLang.mm(lang, LangKey.PROFILE_TITLE_SETTINGS),
                bodies,
                buttons,
                VelocityDialogHelper.customButton(GahvilaLang.mm(lang, LangKey.UI_BACK), Component.empty(), 150, "profile/main"),
                1
        );
        VelocityDialogHelper.sendDialog(player, dialog);
    }

    public void showCosmetics(Player player) {
        if (player == null || !player.isActive()) return;
        Language lang = profileManager.getLanguage(player);
        String prefixAndName = prefixManager != null ? prefixManager.generatePrefixAndName(player) : GahvilaLang.escape(player.getUsername());

        Component clickablePrefix = toMM(prefixAndName)
                .clickEvent(ClickEvent.custom(Key.key(VelocityDialogHelper.NAMESPACE, "prefix/main")))
                .hoverEvent(HoverEvent.showText(toMM(lang.pick(
                        "<gray>Klikkaa muokataksesi etuliitettä ja väriä</gray>",
                        "<gray>Click to edit your prefix and color</gray>"))));

        List<DialogBody> bodies = List.of(
                VelocityDialogHelper.plainBody(toMM(lang.pick(
                        "Tällä hetkellä etuliitteesi näyttää tältä:",
                        "Your prefix currently looks like this:"))),
                VelocityDialogHelper.plainBody(clickablePrefix),
                VelocityDialogHelper.plainBody(toMM(DIVIDER_MM))
        );

        List<ActionButton> buttons = List.of(
                VelocityDialogHelper.customButton(
                        toMM(lang.pick("<b>Prefixit ja värit</b>", "<b>Prefixes & Colors</b>")),
                        toMM(lang.pick("<gray>Avaa etuliite- ja värimuokkain</gray>", "<gray>Open prefix and color editor</gray>")),
                        150,
                        "prefix/main"
                ),
                VelocityDialogHelper.customButton(
                        toMM(lang.pick("<b>Partikkelit</b>", "<b>Particles</b>")),
                        toMM(lang.pick("<gray>Valitse ja muokkaa partikkeliefektejäsi</gray>", "<gray>Choose and customize your particle effects</gray>")),
                        150,
                        "profile/particles"
                ),
                VelocityDialogHelper.customButton(
                        toMM(lang.pick("<b>Lemmikit</b>", "<b>Pets</b>")),
                        toMM(lang.pick("<gray>Valitse ja hallitse lemmikkejäsi</gray>", "<gray>Choose and manage your companion pets</gray>")),
                        150,
                        "profile/pets"
                )
        );

        Dialog dialog = VelocityDialogHelper.multiAction(
                GahvilaLang.mm(lang, LangKey.PROFILE_TITLE_COSMETICS),
                bodies,
                buttons,
                VelocityDialogHelper.customButton(GahvilaLang.mm(lang, LangKey.UI_BACK), Component.empty(), 150, "profile/main"),
                1
        );
        VelocityDialogHelper.sendDialog(player, dialog);
    }

    public void fetchAndShowData(Player player) {
        if (player == null || !player.isActive()) return;
        Language lang = profileManager.getLanguage(player);
        player.sendMessage(toMM(lang.pick(
                "<gray>Noudetaan profiilitietojasi...</gray>",
                "<gray>Fetching your profile data...</gray>")));

        var playtimeFuture = playtimeManager != null
                ? playtimeManager.getPlaytimeSnapshot(player.getUniqueId())
                : java.util.concurrent.CompletableFuture.completedFuture(new VelocityPlaytimeManager.PlaytimeSnapshot(0L, java.util.Map.of()));
        var punishmentsFuture = profileManager.queryPunishments(player.getUniqueId());

        playtimeFuture.thenCombine(punishmentsFuture, (snapshot, punishments) -> {
            if (player.isActive()) {
                showData(player, snapshot, punishments);
            }
            return null;
        }).exceptionally(t -> {
            if (player.isActive()) {
                showData(player, new VelocityPlaytimeManager.PlaytimeSnapshot(0L, java.util.Map.of()), List.of());
            }
            return null;
        });
    }

    public void showData(Player player, VelocityPlaytimeManager.PlaytimeSnapshot snapshot, List<PunishmentRecord> punishments) {
        if (player == null || !player.isActive()) return;
        Language lang = profileManager.getLanguage(player);

        List<DialogBody> bodies = new ArrayList<>();
        bodies.add(VelocityDialogHelper.plainBody(toMM(lang.pick(
                "<gray>Sinusta tallennetut tiedot palvelimella:</gray>",
                "<gray>Data stored about you on the server:</gray>"))));
        bodies.add(VelocityDialogHelper.plainBody(toMM(DIVIDER_MM)));
        bodies.add(VelocityDialogHelper.plainBody(toMM(lang.pick("<b>Nimi:</b> ", "<b>Name:</b> ")
                + "<white>" + GahvilaLang.escape(player.getUsername()) + "</white>")));
        String uuidStr = player.getUniqueId().toString();
        Component uuidLine = toMM("<b>UUID:</b> ")
                .append(toMM("<gray><u>" + uuidStr + "</u></gray>")
                        .clickEvent(ClickEvent.copyToClipboard(uuidStr))
                        .hoverEvent(HoverEvent.showText(toMM(lang.pick(
                                "<gray>Klikkaa kopioidaksesi UUID leikepöydälle</gray>",
                                "<gray>Click to copy UUID to clipboard</gray>")))));
        bodies.add(VelocityDialogHelper.plainBody(uuidLine, 310));
        bodies.add(VelocityDialogHelper.plainBody(Component.empty()));

        String currentServer = player.getCurrentServer().map(s -> s.getServerInfo().getName()).orElse("");
        if (!currentServer.isEmpty() && snapshot != null) {
            long serverSecs = snapshot.perServerSeconds().getOrDefault(currentServer.toLowerCase(Locale.ROOT), 0L);
            bodies.add(VelocityDialogHelper.plainBody(toMM(lang.pick(
                    "<b>Peliaika (" + GahvilaLang.escape(currentServer) + "):</b> <yellow>",
                    "<b>Playtime (" + GahvilaLang.escape(currentServer) + "):</b> <yellow>")
                    + PlaytimeFormatter.formatDuration(serverSecs, lang) + "</yellow>")));
        }
        long totalSecs = snapshot != null ? snapshot.totalSeconds() : 0L;
        bodies.add(VelocityDialogHelper.plainBody(toMM(lang.pick(
                "<b>Kokonaispeliaika:</b> <yellow>",
                "<b>Total playtime:</b> <yellow>")
                + PlaytimeFormatter.formatDuration(totalSecs, lang) + "</yellow>")));
        if (currencyManager != null && currencyManager.isEnabled()) {
            var balance = currencyManager.getCachedBalance(player.getUniqueId());
            Component balanceComp = toMM(
                    GolikotFormat.STYLIZED_NAME_MM + "<white>: </white>" + GolikotFormat.formatMiniMessage(balance));
            if (rankShopManager != null && rankShopManager.isEnabled()) {
                balanceComp = balanceComp
                        .clickEvent(ClickEvent.custom(Key.key(VelocityDialogHelper.NAMESPACE, "rankshop/open_from_profile")))
                        .hoverEvent(HoverEvent.showText(toMM(lang.pick(
                                "<gray>Klikkaa avataksesi Arvokaupan</gray>",
                                "<gray>Click to open the Rank Shop</gray>"))));
            }
            bodies.add(VelocityDialogHelper.plainBody(balanceComp));
        }
        bodies.add(VelocityDialogHelper.plainBody(toMM(DIVIDER_MM)));

        int punishmentCount = punishments != null ? punishments.size() : 0;
        bodies.add(VelocityDialogHelper.plainBody(toMM(lang.pick(
                "<b>Rangaistushistoria (" + punishmentCount + "):</b>",
                "<b>Punishment history (" + punishmentCount + "):</b>"))));

        if (punishments == null || punishments.isEmpty()) {
            bodies.add(VelocityDialogHelper.plainBody(toMM(lang.pick(
                    "<green>Ei rekisteröityjä rangaistuksia.</green>",
                    "<green>No recorded punishments.</green>"))));
        } else {
            int limit = Math.min(punishments.size(), 15);
            for (int i = 0; i < limit; i++) {
                PunishmentRecord pr = punishments.get(i);
                String status = pr.isActive()
                        ? lang.pick("<red>[AKTIIVINEN]</red>", "<red>[ACTIVE]</red>")
                        : (pr.permanent()
                        ? lang.pick("<dark_red>[PYSYVÄ]</dark_red>", "<dark_red>[PERMANENT]</dark_red>")
                        : lang.pick("<gray>[Päättynyt]</gray>", "<gray>[Expired]</gray>"));

                String dateStr = pr.startDateMillis() > 0
                        ? DATE_FORMATTER.format(Instant.ofEpochMilli(pr.startDateMillis()))
                        : "-";

                String reasonEsc = GahvilaLang.escape(pr.reason());
                String opEsc = GahvilaLang.escape("Konsoli".equals(pr.operator()) && lang == Language.EN ? "Console" : pr.operator());

                bodies.add(VelocityDialogHelper.plainBody(toMM(
                        pr.getTypeFormatted(lang) + " " + status + " <gray>(" + dateStr + ")</gray><newline>"
                                + "<gray>  " + lang.pick("Syy", "Reason") + ": <white>" + reasonEsc + "</white><newline>"
                                + "  " + lang.pick("Asettaja", "Issued by") + ": <white>" + opEsc + "</white></gray>"
                )));
            }
            if (punishments.size() > limit) {
                int extra = punishments.size() - limit;
                bodies.add(VelocityDialogHelper.plainBody(toMM(lang.pick(
                        "<gray>... ja " + extra + " muuta rangaistusta.</gray>",
                        "<gray>... and " + extra + " more punishments.</gray>"))));
            }
        }

        List<ActionButton> buttons = List.of(
                VelocityDialogHelper.customButton(
                        toMM(lang.pick("<b>Päivitä tiedot</b>", "<b>Refresh data</b>")),
                        toMM(lang.pick("<gray>Nouda tiedot uudelleen</gray>", "<gray>Fetch data again</gray>")),
                        150,
                        "profile/data"
                )
        );

        Dialog dialog = VelocityDialogHelper.multiAction(
                GahvilaLang.mm(lang, LangKey.PROFILE_TITLE_DATA),
                bodies,
                buttons,
                VelocityDialogHelper.customButton(GahvilaLang.mm(lang, LangKey.UI_BACK), Component.empty(), 150, "profile/main"),
                1
        );
        VelocityDialogHelper.sendDialog(player, dialog);
    }

    public void showGahvilaPackPrompt(Player player) {
        if (player == null || !player.isActive()) return;
        Language lang = profileManager.getLanguage(player);

        List<DialogBody> bodies = List.of(
                VelocityDialogHelper.plainBody(toMM(lang.pick(
                        "<gray>Haluatko ottaa käyttöön palvelimen resurssipaketin?</gray>",
                        "<gray>Would you like to enable the server resource pack?</gray>"))),
                VelocityDialogHelper.plainBody(toMM(lang.pick(
                        "<gray>Käyttö ei ole pakollista, mutta jotkin toiminnot eivät ole käytettävissä ilman.</gray>",
                        "<gray>It is optional, but some features will not be available without it.</gray>"))),
                VelocityDialogHelper.plainBody(toMM(DIVIDER_MM)),
                VelocityDialogHelper.plainBody(toMM(lang.pick(
                        "<gray>Voit muuttaa valintaasi milloin vain komennolla <yellow>/profiili</yellow>.</gray>",
                        "<gray>You can change your choice anytime using <yellow>/profile</yellow>.</gray>")))
        );

        List<ActionButton> buttons = List.of(
                VelocityDialogHelper.customButton(
                        toMM(lang.pick("<green><b>Kyllä</b></green>", "<green><b>Yes</b></green>")),
                        toMM(lang.pick("<gray>Lataa resurssipakki</gray>", "<gray>Download resource pack</gray>")),
                        150,
                        "pack/accept"
                ),
                VelocityDialogHelper.customButton(
                        toMM(lang.pick("<red><b>Ei</b></red>", "<red><b>No</b></red>")),
                        toMM(lang.pick("<gray>Jatka ilman resurssipakkia</gray>", "<gray>Continue without resource pack</gray>")),
                        150,
                        "pack/decline"
                )
        );

        Dialog dialog = VelocityDialogHelper.multiAction(
                toMM(lang.pick("<b>Gahvila | Palvelinpaketti</b>", "<b>Gahvila | Resource Pack</b>")),
                bodies,
                buttons,
                null,
                2
        );
        VelocityDialogHelper.sendDialog(player, dialog);
    }

    public void handleProfileClick(Player player, String key) {
        if (player == null || !player.isActive() || key == null) return;
        Language lang = profileManager.getLanguage(player);

        switch (key) {
            case "profile/main" -> showMain(player);
            case "profile/settings" -> showSettings(player);
            case "profile/cosmetics" -> showCosmetics(player);
            case "profile/data" -> fetchAndShowData(player);
            case "profile/toggle/language" -> {
                Language next = profileManager.toggleLanguage(player);
                VelocityDialogHelper.playUiClick(player, positionTracker, 1.2f);
                player.sendMessage(GahvilaLang.mm(next, LangKey.LANG_SET, next.nativeName()));
                showSettings(player);
            }
            case "profile/toggle/discord" -> {
                boolean val = profileManager.toggleDiscordEnabled(player);
                VelocityDialogHelper.playUiClick(player, positionTracker, val ? 1.2f : 0.8f);
                showSettings(player);
            }
            case "profile/toggle/tpa" -> {
                boolean val = profileManager.toggleTpaEnabled(player);
                VelocityDialogHelper.playUiClick(player, positionTracker, val ? 1.2f : 0.8f);
                showSettings(player);
            }
            case "profile/toggle/speaker" -> {
                boolean val = profileManager.toggleSpeakerEnabled(player);
                VelocityDialogHelper.playUiClick(player, positionTracker, val ? 1.2f : 0.8f);
                showSettings(player);
            }
            case "profile/toggle/pack" -> {
                boolean val = profileManager.toggleGahvilaPackEnabled(player);
                VelocityDialogHelper.playUiClick(player, positionTracker, val ? 1.2f : 0.8f);
                if (val) {
                    player.sendMessage(toMM(lang.pick(
                            "<green>Resurssipakki otettu käyttöön! Lähetetään latauspyyntö...</green>",
                            "<green>Resource pack enabled! Sending download request...</green>")));
                } else {
                    player.sendMessage(toMM(lang.pick(
                            "<gray>Resurssipakki estetty.</gray>",
                            "<gray>Resource pack disabled.</gray>")));
                }
                showSettings(player);
            }
            case "profile/prefix" -> {
                if (prefixDialogMenu != null) {
                    prefixDialogMenu.showMain(player);
                }
            }
            case "profile/particles" -> {
                VelocityDialogHelper.playUiClick(player, positionTracker, 1.0f);
                if (!profileManager.openParticlesOnBackend(player)) {
                    VelocityDialogHelper.closeDialog(player);
                }
            }
            case "profile/pets" -> {
                VelocityDialogHelper.playUiClick(player, positionTracker, 1.0f);
                if (!profileManager.openPetsOnBackend(player)) {
                    VelocityDialogHelper.closeDialog(player);
                }
            }
            default -> {
            }
        }
    }

    public void handlePackClick(Player player, String key) {
        if (player == null || !player.isActive() || key == null) return;
        Language lang = profileManager.getLanguage(player);

        if ("pack/accept".equals(key)) {
            profileManager.applyAndPersistPackPreference(player, true);
            VelocityDialogHelper.playUiClick(player, positionTracker, 1.2f);
            player.sendMessage(toMM(lang.pick(
                    "<green>Resurssipakki otettu käyttöön! Lähetetään latauspyyntö...</green>",
                    "<green>Resource pack enabled! Sending download request...</green>")));
            VelocityDialogHelper.closeDialog(player);
        } else if ("pack/decline".equals(key)) {
            profileManager.applyAndPersistPackPreference(player, false);
            VelocityDialogHelper.playUiClick(player, positionTracker, 0.8f);
            player.sendMessage(toMM(lang.pick(
                    "<gray>Resurssipakki estetty. Voit ottaa sen käyttöön myöhemmin komennolla <yellow>/profiili</yellow>.</gray>",
                    "<gray>Resource pack disabled. You can enable it later using <yellow>/profile</yellow>.</gray>")));
            VelocityDialogHelper.closeDialog(player);
        }
    }
}
