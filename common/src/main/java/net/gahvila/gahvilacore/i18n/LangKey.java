package net.gahvila.gahvilacore.i18n;

/**
 * Compile-time safe localization keys for GahvilaCore UIs and command feedback.
 * Finnish ({@code fi}) is the primary language; English ({@code en}) is provided alongside every key.
 * Positional placeholders use {@code {0}}, {@code {1}}, etc.
 */
public enum LangKey {

    // -------------------------------------------------------------------------
    // Shared UI chrome & generic replies
    // -------------------------------------------------------------------------
    UI_CLOSE_MENU("Sulje valikko", "Close menu"),
    UI_MAIN_MENU("Päävalikko", "Main menu"),
    UI_BACK("◀ <b>Takaisin</b>", "◀ <b>Back</b>"),
    UI_ON("Päällä", "On"),
    UI_OFF("Pois", "Off"),
    UI_ON_LOWER("päällä", "on"),
    UI_OFF_LOWER("pois päältä", "off"),
    UI_ALLOWED("Sallittu", "Allowed"),
    UI_BLOCKED("Estetty", "Blocked"),
    UI_ENABLED("Käytössä", "Enabled"),
    UI_DISABLED("Pois", "Off"),
    UI_NONE("Ei käytössä", "None"),
    UI_LOADING("Ladataan...", "Loading..."),
    UI_UNKNOWN("Tuntematon", "Unknown"),

    ERR_NO_PERMISSION("Ei oikeuksia.", "No permission."),
    NO_PERMISSION("Ei oikeuksia.", "No permission."),
    ERR_PLAYER_ONLY("Tämä komento on vain pelaajille.", "This command is for players only."),
    PLAYERS_ONLY("Tämä komento toimii vain pelaajille.", "This command can only be used by players."),
    ERR_PLAYER_NOT_FOUND("Pelaajaa <yellow>{0}</yellow> ei löytynyt.", "Player <yellow>{0}</yellow> not found."),
    ERR_PLAYER_OFFLINE("Pelaaja <yellow>{0}</yellow> ei ole paikalla.", "Player <yellow>{0}</yellow> is not online."),
    ERR_INVALID_NUMBER("Virheellinen numero.", "Invalid number."),

    // -------------------------------------------------------------------------
    // Language selection (/lang, /kieli)
    // -------------------------------------------------------------------------
    LANG_TITLE("<b>Kieli | Valinta</b>", "<b>Language | Selection</b>"),
    LANG_CURRENT_INTRO("Tällä hetkellä kielesi on:", "Your current language is:"),
    LANG_CURRENT_LABEL("Tällä hetkellä kielesi on:", "Your current language is:"),
    LANG_PROMPT("Valitse alta kieli minkä haluat itsellesi käyttöön:", "Choose the language you want to use below:"),
    LANG_SET("Kieleksi asetettiin <yellow>{0}</yellow>.", "Language set to <yellow>{0}</yellow>."),
    LANG_USAGE("Käyttö: <yellow>/lang [fi|en]</yellow>", "Usage: <yellow>/lang [fi|en]</yellow>"),
    LANG_TOOLTIP_FI("<gray>Vaihda kieleksi Suomi</gray>", "<gray>Switch language to Finnish</gray>"),
    LANG_TOOLTIP_EN("<gray>Vaihda kieleksi Englanti</gray>", "<gray>Switch language to English</gray>"),

    // -------------------------------------------------------------------------
    // Profile menu (/profile)
    // -------------------------------------------------------------------------
    PROFILE_TITLE_MAIN("<b>Profiili | Päävalikko</b>", "<b>Profile | Main Menu</b>"),
    PROFILE_WELCOME("Tervetuloa profiiliisi, {0}<white>!</white>", "Welcome to your profile, {0}<white>!</white>"),
    PROFILE_CHOOSE_SECTION("<gray>Valitse haluamasi osio alta:</gray>", "<gray>Select a section below:</gray>"),
    PROFILE_BTN_SETTINGS("<b>Asetukset</b>", "<b>Settings</b>"),
    PROFILE_BTN_SETTINGS_TIP("<gray>Muokkaa tilisi asetuksia ja yksityisyyttä</gray>", "<gray>Edit your account settings and privacy</gray>"),
    PROFILE_BTN_COSMETICS("<b>Kosmetiikka</b>", "<b>Cosmetics</b>"),
    PROFILE_BTN_COSMETICS_TIP("<gray>Etuliitteet, värit, partikkelit ja lemmikit</gray>", "<gray>Prefixes, colors, particles, and pets</gray>"),
    PROFILE_BTN_RANKSHOP("<b>Arvokauppa</b>", "<b>Rank Shop</b>"),
    PROFILE_BTN_RANKSHOP_TIP("<white>Osta ja päivitä arvoja </white>{0}<white>-valuutalla</white>", "<white>Buy and upgrade ranks using </white>{0}"),
    PROFILE_BTN_DATA("<b>Omat tiedot</b>", "<b>My Data</b>"),
    PROFILE_BTN_DATA_TIP("<gray>Tarkastele sinusta tallennettuja tietoja</gray>", "<gray>View information stored about you</gray>"),

    PROFILE_TITLE_SETTINGS("<b>Profiili | Asetukset</b>", "<b>Profile | Settings</b>"),
    PROFILE_SETTINGS_PROMPT("<gray>Muokkaa tilisi asetuksia alta:</gray>", "<gray>Edit your account settings below:</gray>"),
    PROFILE_SETTING_LANGUAGE("Kieli: <yellow><b>{0}</b></yellow>", "Language: <yellow><b>{0}</b></yellow>"),
    PROFILE_SETTING_LANGUAGE_TIP("<gray>Vaihda palvelimen kieli (Suomi / English)</gray>", "<gray>Switch server language (Finnish / English)</gray>"),
    PROFILE_SETTING_DISCORD("Discord: {0}", "Discord: {0}"),
    PROFILE_SETTING_DISCORD_TIP("<gray>Kytke viestien siirtyminen Discordin ja pelin välillä</gray>", "<gray>Toggle chat bridging between Discord and in-game</gray>"),
    PROFILE_SETTING_TPA("TPA-pyynnöt: {0}", "TPA requests: {0}"),
    PROFILE_SETTING_TPA_TIP("<gray>Määrittää voivatko muut pelaajat lähettää sinulle TPA-pyyntöjä</gray>", "<gray>Controls whether other players can send you TPA requests</gray>"),
    PROFILE_SETTING_SPEAKER("Kaiutintila: {0}", "Speaker mode: {0}"),
    PROFILE_SETTING_SPEAKER_TIP("<gray>Musiikin kuuleminen muiden kaiuttimista ja oman kaiuttimen käyttö</gray>", "<gray>Hear music from nearby speakers and use your own speaker</gray>"),
    PROFILE_SETTING_PACK("Gahvila Pack: {0}", "Gahvila Pack: {0}"),
    PROFILE_SETTING_PACK_TIP("<gray>Laajennettu soitinpaketti musiikkiin</gray>", "<gray>Extended instrument resource pack for music</gray>"),
    PROFILE_SETTING_PACK_ON("Käytössä", "Enabled"),

    PROFILE_TITLE_COSMETICS("<b>Profiili | Kosmetiikka</b>", "<b>Profile | Cosmetics</b>"),
    PROFILE_COSMETICS_PROMPT("<gray>Mukauta ulkoasuasi ja efektejäsi alta:</gray>", "<gray>Customize your appearance and effects below:</gray>"),
    PROFILE_BTN_PREFIX("<b>Etuliitteet</b>", "<b>Prefixes</b>"),
    PROFILE_BTN_PREFIX_TIP("<gray>Valitse etuliitteesi tyyli ja värit</gray>", "<gray>Choose your prefix style and colors</gray>"),
    PROFILE_BTN_PARTICLES("<b>Partikkelit</b>", "<b>Particles</b>"),
    PROFILE_BTN_PARTICLES_TIP("<gray>Valitse hahmosi ympärillä näkyvä partikkeliefekti</gray>", "<gray>Choose the particle effect around your character</gray>"),
    PROFILE_BTN_PETS("<b>Lemmikit</b>", "<b>Pets</b>"),
    PROFILE_BTN_PETS_TIP("<gray>Valitse sinua seuraava lemmikki</gray>", "<gray>Choose a companion pet that follows you</gray>"),

    PROFILE_TITLE_DATA("<b>Profiili | Omat tiedot</b>", "<b>Profile | My Data</b>"),
    PROFILE_DATA_INTRO("<gray>Sinusta tallennetut tili- ja historiatiedot:</gray>", "<gray>Account and history information stored for you:</gray>"),
    PROFILE_BTN_INFO("<b>Yleistiedot</b>", "<b>Overview</b>"),
    PROFILE_BTN_INFO_TIP("<gray>Nimi, UUID, saldot, ensimmäinen liittyminen ja sijainti</gray>", "<gray>Username, UUID, balance, first join, and server</gray>"),
    PROFILE_BTN_PLAYTIME("<b>Peliaika</b>", "<b>Playtime</b>"),
    PROFILE_BTN_PLAYTIME_TIP("<gray>Kokonaispeliaika ja palvelinkohtainen erittely</gray>", "<gray>Total playtime and per-server breakdown</gray>"),
    PROFILE_BTN_PUNISHMENTS("<b>Rangaistushistoria</b>", "<b>Punishments</b>"),
    PROFILE_BTN_PUNISHMENTS_TIP("<gray>Näytä rangaistushistoriasi</gray>", "<gray>View your punishment history</gray>"),

    PROFILE_TITLE_INFO("<b>Profiili | Yleistiedot</b>", "<b>Profile | Overview</b>"),
    PROFILE_TITLE_PLAYTIME("<b>Profiili | Peliaika</b>", "<b>Profile | Playtime</b>"),
    PROFILE_TITLE_PUNISHMENTS("<b>Profiili | Rangaistukset</b>", "<b>Profile | Punishments</b>"),

    // -------------------------------------------------------------------------
    // Prefix (/prefix)
    // -------------------------------------------------------------------------
    PREFIX_TITLE_MAIN("<b>Prefix | Päävalikko</b>", "<b>Prefix | Main Menu</b>"),
    PREFIX_TITLE_TYPE("<b>Prefix | Prefixin valinta</b>", "<b>Prefix | Style Selection</b>"),
    PREFIX_TITLE_COLOR("<b>Prefix | Värin valinta</b>", "<b>Prefix | Color Selection</b>"),
    PREFIX_PREVIEW_INTRO("Tällä hetkellä nimesi näyttää tältä:", "Currently your name looks like this:"),
    PREFIX_CHOOSE_TYPE("Valitse alta prefix minkä haluat itsellesi käyttöön:", "Choose the prefix style you want to use below:"),
    PREFIX_CHOOSE_COLOR("Valitse alta väri minkä haluat itsellesi käyttöön:", "Choose the color you want to use below:"),
    PREFIX_BTN_TYPE("<b>Prefixin valinta</b>", "<b>Choose Prefix</b>"),
    PREFIX_BTN_COLOR("<b>Värin valinta</b>", "<b>Choose Color</b>"),
    PREFIX_NO_PERMS("Sinulla ei ole oikeuksia muokata etuliitettäsi.", "You do not have permission to customize your prefix."),
    PREFIX_COLOR_NOT_FOUND("Tuota väriä ei ole.", "That color does not exist."),
    PREFIX_NOT_FOUND("Tuota etuliitettä ei ole.", "That prefix does not exist."),

    // -------------------------------------------------------------------------
    // Particles (/particles, /partikkelit)
    // -------------------------------------------------------------------------
    PARTICLES_TITLE("<b>Partikkelit | Valinta</b>", "<b>Particles | Selection</b>"),
    PARTICLES_CURRENT("Tällä hetkellä käytössä: <yellow>{0}</yellow>", "Currently active: <yellow>{0}</yellow>"),
    PARTICLES_PROMPT("Valitse alta partikkeli minkä haluat itsellesi käyttöön:", "Choose the particle effect you want to use below:"),
    PARTICLES_DISABLE_BTN("<red>Poista partikkeli</red>", "<red>Remove particle</red>"),
    PARTICLES_SELECTED("Asetit partikkelin <yellow>{0}</yellow> käyttöön.", "Enabled particle effect <yellow>{0}</yellow>."),
    PARTICLES_REMOVED("Poistit partikkelin käytöstä.", "Disabled your particle effect."),
    PARTICLES_LOCKED("Sinulla ei ole oikeutta partikkeliin <yellow>{0}</yellow>.", "You have not unlocked the <yellow>{0}</yellow> particle."),
    PARTICLES_LOCKED_TIP("<red>Lukittu</red>", "<red>Locked</red>"),
    PARTICLES_ACTIVE_TIP("<green>Käytössä</green>", "<green>Active</green>"),

    // -------------------------------------------------------------------------
    // Pets (/pets, /lemmikit)
    // -------------------------------------------------------------------------
    PETS_TITLE("<b>Lemmikit | Valinta</b>", "<b>Pets | Selection</b>"),
    PETS_CURRENT("Tällä hetkellä käytössä: <yellow>{0}</yellow>", "Currently active: <yellow>{0}</yellow>"),
    PETS_PROMPT("Valitse alta lemmikki minkä haluat itsellesi käyttöön:", "Choose the companion pet you want to use below:"),
    PETS_DISABLE_BTN("<red>Poista lemmikki</red>", "<red>Dismiss pet</red>"),
    PETS_SELECTED("Kutsuit lemmikin <yellow>{0}</yellow>.", "Summoned companion <yellow>{0}</yellow>."),
    PETS_REMOVED("Poistit lemmikin käytöstä.", "Dismissed your companion pet."),
    PETS_LOCKED("Sinulla ei ole oikeutta lemmikkiin <yellow>{0}</yellow>.", "You have not unlocked the <yellow>{0}</yellow> pet."),
    PETS_LOCKED_TIP("<red>Lukittu</red>", "<red>Locked</red>"),
    PETS_ACTIVE_TIP("<green>Käytössä</green>", "<green>Active</green>"),

    // -------------------------------------------------------------------------
    // Pose (/sit, /crawl, /lay)
    // -------------------------------------------------------------------------
    POSE_CANNOT_SIT_AIR("Et voi istua ilmassa.", "You cannot sit in midair."),
    POSE_CANNOT_CRAWL_AIR("Et voi ryömiä ilmassa.", "You cannot crawl in midair."),
    POSE_CANNOT_LAY_AIR("Et voi maata ilmassa.", "You cannot lay down in midair."),
    POSE_DISMOUNT_HINT("Paina <yellow>Shift</yellow> noustaksesi", "Press <yellow>Shift</yellow> to stand up"),

    // -------------------------------------------------------------------------
    // AFK, Playtime, Ping, Info, Private Messages
    // -------------------------------------------------------------------------
    AFK_NOW("Olet nyt afk.", "You are now AFK."),
    AFK_RETURNED("Et ole enää afk.", "You are no longer AFK."),
    AFK_ON("Olet nyt afk.", "You are now AFK."),
    AFK_OFF("Et ole enää afk.", "You are no longer AFK."),
    AFK_BROADCAST_ON("<yellow>{0}</yellow> on nyt afk.", "<yellow>{0}</yellow> is now AFK."),
    AFK_BROADCAST_OFF("<yellow>{0}</yellow> ei ole enää afk.", "<yellow>{0}</yellow> is no longer AFK."),

    PING_SELF("Yhteytesi viive on <yellow>{0} ms</yellow>.", "Your ping is <yellow>{0} ms</yellow>."),
    PING_OTHER("Pelaajan <yellow>{0}</yellow> viive on <yellow>{1} ms</yellow>.", "<yellow>{0}</yellow>'s ping is <yellow>{1} ms</yellow>."),

    PLAYTIME_SELF("Peliaikasi yhteensä: <yellow>{0}</yellow>.", "Your total playtime: <yellow>{0}</yellow>."),
    PLAYTIME_OTHER("Pelaajan <yellow>{0}</yellow> peliaika: <yellow>{1}</yellow>.", "<yellow>{0}</yellow>'s total playtime: <yellow>{1}</yellow>."),
    PLAYTIME_TOP_HEADER("<b>Peliaikatilasto</b> <dark_gray>(<yellow>Top {0}</yellow><dark_gray>)</dark_gray>", "<b>Playtime Leaderboard</b> <dark_gray>(<yellow>Top {0}</yellow><dark_gray>)</dark_gray>"),
    PLAYTIME_NONE("Ei tallennettua peliaikaa.", "No playtime recorded."),

    // -------------------------------------------------------------------------
    // Essentials / Spawn / TPA
    // -------------------------------------------------------------------------
    SPAWN_TELEPORTED("Teleporttasit spawnille.", "Teleported to spawn."),
    SPAWN_NOT_SET("Spawnia ei ole asetettu.", "Spawn has not been set."),
    SPAWN_SET("Asetit spawnin sijaintiisi.", "Spawn set to your current location."),
    FLY_TOGGLED("Lentotila: {0}", "Flight mode: {0}"),
    FLY_ON("Lentotila: <green>päällä", "Flight mode: <green>on"),
    FLY_OFF("Lentotila: <red>pois päältä", "Flight mode: <red>off"),
    FLY_TOGGLED_OTHER("Asetit pelaajan <yellow>{0}</yellow> lentotilan: {1}", "Set flight mode for <yellow>{0}</yellow>: {1}"),
    SPEED_SET_SELF("Asetit nopeuden <yellow>{0}</yellow> itsellesi.", "Set your speed to <yellow>{0}</yellow>."),
    SPEED_SET_OTHER("Asetit nopeuden <yellow>{0}</yellow> pelaajalle <yellow>{1}</yellow>.", "Set speed to <yellow>{0}</yellow> for <yellow>{1}</yellow>."),
    GAMEMODE_SET_SELF("Pelitilasi on nyt <yellow>{0}</yellow>.", "Your gamemode is now <yellow>{0}</yellow>."),
    GAMEMODE_SET_OTHER("Asetit pelaajan <yellow>{0}</yellow> pelitilaksi <yellow>{1}</yellow>.", "Set <yellow>{0}</yellow>'s gamemode to <yellow>{1}</yellow>."),

    TPA_SELF("Et voi lähettää TPA-pyyntöä itsellesi.", "You cannot send a TPA request to yourself."),
    TPA_DISABLED("Pelaaja <yellow>{0}</yellow> on estänyt TPA-pyynnöt.", "<yellow>{0}</yellow> has TPA requests disabled."),
    TPA_SENT("Lähetit TPA-pyynnön pelaajalle <yellow>{0}</yellow>.", "Sent a TPA request to <yellow>{0}</yellow>."),
    TPA_HERE_SENT("Lähetit TPAHere-pyynnön pelaajalle <yellow>{0}</yellow>.", "Sent a TPAHere request to <yellow>{0}</yellow>."),
    TPA_NO_PENDING("Sinulla ei ole aktiivisia TPA-pyyntöjä.", "You have no pending TPA requests."),
    TPA_ACCEPTED("Hyväksyit TPA-pyynnön.", "Accepted the TPA request."),
    TPA_DENIED("Kieltäydyit TPA-pyynnöstä.", "Declined the TPA request."),
    TPA_EXPIRED("TPA-pyyntö vanheni.", "The TPA request expired."),
    TPA_BTN_ACCEPT("<green><b>Hyväksy</b></green>", "<green><b>Accept</b></green>"),
    TPA_BTN_DECLINE("<red><b>Kieltäydy</b></red>", "<red><b>Decline</b></red>"),
    TPA_TIP_ACCEPT("<green>Klikkaa hyväksyäksesi</green>", "<green>Click to accept</green>"),
    TPA_TIP_DECLINE("<red>Klikkaa kieltäytyäksesi</red>", "<red>Click to decline</red>"),
    TPA_TOGGLE_ON("Kytkit TPA-pyynnöt päälle.", "Enabled TPA requests."),
    TPA_TOGGLE_OFF("Kytkit TPA-pyynnöt pois päältä.", "Disabled TPA requests."),

    // -------------------------------------------------------------------------
    // Music & Visualizer Unlock
    // -------------------------------------------------------------------------
    MUSIC_TITLE("<b>Musiikkivalikko</b>", "<b>Music Menu</b>"),
    MUSIC_TITLE_MAIN("<b>Musiikki | Päävalikko</b>", "<b>Music | Main Menu</b>"),
    MUSIC_TITLE_SETTINGS("<b>Musiikkivalikko</b> <dark_gray>(<yellow>Asetukset</yellow><dark_gray>)</dark_gray>", "<b>Music Menu</b> <dark_gray>(<yellow>Settings</yellow><dark_gray>)</dark_gray>"),
    MUSIC_TITLE_RADIO("<b>Musiikkivalikko</b> <dark_gray>(<yellow>Radio</yellow><dark_gray>)</dark_gray>", "<b>Music Menu</b> <dark_gray>(<yellow>Radio</yellow><dark_gray>)</dark_gray>"),
    MUSIC_TITLE_STATS("<b>Musiikki | Tilastot</b>", "<b>Music | Stats</b>"),
    MUSIC_NOW_PLAYING("<white>Laitoit kappaleen <yellow>{0}</yellow> <white>soimaan.</white>", "<white>Now playing <yellow>{0}</yellow><white>.</white>"),
    MUSIC_STOPPED("Pysäytetty.", "Stopped."),
    MUSIC_VOLUME_SET("Äänenvoimakkuus asetettu: <yellow>{0}</yellow>.", "Volume set to: <yellow>{0}</yellow>."),
    MUSIC_VISUALIZER_UNLOCKED(
            "Avasit uuden partikkelin: <yellow>Visualisoija</yellow>! Voit ottaa sen käyttöön komennolla <yellow>/particles</yellow>.",
            "You unlocked a new particle: <yellow>Visualizer</yellow>! Equip it with <yellow>/particles</yellow>."
    );

    private final String fi;
    private final String en;

    LangKey(String fi, String en) {
        this.fi = fi;
        this.en = en;
    }

    public String raw(Language language) {
        return language == Language.EN ? en : fi;
    }

    public String fi() {
        return fi;
    }

    public String en() {
        return en;
    }
}
