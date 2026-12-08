package net.gahvila.gahvilacore.particles;

import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.Language;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

/**
 * Shared UI copy, layout constants, command messages, and tab-completion helpers
 * for both Paper and Minestom particle dialogs and {@code /particles} commands.
 */
public final class ParticleUiSpec {

    public static final String MAIN_TITLE_MM = "<b>Partikkeli | Päävalikko</b>";
    public static final String TYPE_TITLE_MM = "<b>Partikkeli | Partikkelin valinta</b>";
    public static final String INTRO_LINE_MM = "Tällä hetkellä partikkelisi näyttää tältä:";
    public static final String DIVIDER_MM = "<st>                                           </st>";
    public static final String SELECT_PROMPT_MM = "Valitse alta partikkeli minkä haluat itsellesi käyttöön:";
    public static final String NO_UNLOCKED_MM = "<gray>Sinulla ei ole vielä yhtään avattua partikkelia.</gray>";

    public static final String BTN_SELECT_MM = "<b>Partikkelin valinta</b>";
    public static final String BTN_DISABLE_MM = "<b>Poista käytöstä</b>";
    public static final String BTN_CLOSE_TEXT = "Sulje valikko";
    public static final String BTN_MAIN_MENU_MM = "Päävalikko";

    public static final String MSG_CLEARED_MM = "<white>Poistit partikkelin käytöstä.</white>";
    public static final String MSG_UNKNOWN = "Tuota partikkelia ei ole.";
    public static final String MSG_NO_PERMISSION = "Ei oikeuksia.";

    public static final int MAIN_COLUMNS = 2;
    public static final int TYPE_COLUMNS = 4;
    public static final int TYPE_BUTTON_WIDTH = 75;

    private ParticleUiSpec() {}

    public static String mainTitleMm(Language lang) {
        return lang == Language.EN ? "<b>Particles | Main Menu</b>" : MAIN_TITLE_MM;
    }

    public static String typeTitleMm(Language lang) {
        return lang == Language.EN ? "<b>Particles | Selection</b>" : TYPE_TITLE_MM;
    }

    public static String introLineMm(Language lang) {
        return lang == Language.EN ? "Your current particle effect:" : INTRO_LINE_MM;
    }

    public static String selectPromptMm(Language lang) {
        return lang == Language.EN ? "Choose the particle effect you want to equip below:" : SELECT_PROMPT_MM;
    }

    public static String noUnlockedMm(Language lang) {
        return lang == Language.EN ? "<gray>You haven't unlocked any particle effects yet.</gray>" : NO_UNLOCKED_MM;
    }

    public static String btnSelectMm(Language lang) {
        return lang == Language.EN ? "<b>Choose Particle</b>" : BTN_SELECT_MM;
    }

    public static String btnDisableMm(Language lang) {
        return lang == Language.EN ? "<b>Disable</b>" : BTN_DISABLE_MM;
    }

    public static String btnCloseText(Language lang) {
        return lang == Language.EN ? "Close menu" : BTN_CLOSE_TEXT;
    }

    public static String btnMainMenuMm(Language lang) {
        return lang == Language.EN ? "Main menu" : BTN_MAIN_MENU_MM;
    }

    public static String currentParticleName(@Nullable ParticleEffectType effect) {
        return currentParticleName(effect, Language.FI);
    }

    public static String currentParticleName(@Nullable ParticleEffectType effect, Language lang) {
        return (effect != null && effect != ParticleEffectType.NONE)
                ? effect.getDisplayName(lang)
                : (lang == Language.EN ? "None" : "Ei mitään");
    }

    public static Component currentParticleLine(@Nullable ParticleEffectType effect) {
        return currentParticleLine(effect, Language.FI);
    }

    public static Component currentParticleLine(@Nullable ParticleEffectType effect, Language lang) {
        return currentParticleCarouselLine(effect, List.of(), lang, null, null);
    }

    public static ParticleEffectType cycleEffect(
            @Nullable ParticleEffectType current,
            List<ParticleEffectType> unlocked,
            int delta
    ) {
        if (unlocked == null || unlocked.isEmpty()) {
            return ParticleEffectType.NONE;
        }
        List<ParticleEffectType> cycle = new ArrayList<>(unlocked.size() + 1);
        cycle.add(ParticleEffectType.NONE);
        cycle.addAll(unlocked);

        ParticleEffectType normalized = current != null ? current : ParticleEffectType.NONE;
        int idx = cycle.indexOf(normalized);
        if (idx < 0) {
            idx = 0;
        }
        return cycle.get(Math.floorMod(idx + delta, cycle.size()));
    }

    public static Component currentParticleCarouselLine(
            @Nullable ParticleEffectType effect,
            List<ParticleEffectType> unlocked,
            Language lang,
            @Nullable ClickEvent prevClick,
            @Nullable ClickEvent nextClick
    ) {
        ParticleEffectType normalized = effect != null ? effect : ParticleEffectType.NONE;
        String label = lang == Language.EN ? "Active particle" : "Käytössä oleva partikkeli";
        String activeName = currentParticleName(normalized, lang);
        Component activeBadge = toMM("<white><b>" + activeName + "</b></white>")
                .hoverEvent(HoverEvent.showText(toMM(
                        "<white><b>" + activeName + "</b></white><br><gray>"
                                + normalized.getDescription(lang) + "</gray>")));

        if (unlocked == null || unlocked.isEmpty() || prevClick == null || nextClick == null) {
            return toMM("<white>" + label + ": </white>").append(activeBadge);
        }

        ParticleEffectType prev = cycleEffect(normalized, unlocked, -1);
        ParticleEffectType next = cycleEffect(normalized, unlocked, 1);
        String prevName = currentParticleName(prev, lang);
        String nextName = currentParticleName(next, lang);

        Component prevArrow = toMM("<yellow><b>◀</b></yellow>")
                .clickEvent(prevClick)
                .hoverEvent(HoverEvent.showText(toMM(lang == Language.EN
                        ? "<gray>Previous: <white><b>" + prevName + "</b></white></gray>"
                        : "<gray>Edellinen: <white><b>" + prevName + "</b></white></gray>")));
        Component nextArrow = toMM("<yellow><b>▶</b></yellow>")
                .clickEvent(nextClick)
                .hoverEvent(HoverEvent.showText(toMM(lang == Language.EN
                        ? "<gray>Next: <white><b>" + nextName + "</b></white></gray>"
                        : "<gray>Seuraava: <white><b>" + nextName + "</b></white></gray>")));

        return toMM("<white>" + label + ": </white>")
                .append(prevArrow)
                .append(Component.text("  "))
                .append(activeBadge)
                .append(Component.text("  "))
                .append(nextArrow);
    }

    public static Component particleButtonLabel(ParticleEffectType effect) {
        return particleButtonLabel(effect, Language.FI);
    }

    public static Component particleButtonLabel(ParticleEffectType effect, Language lang) {
        return toMM("<b>" + effect.getDisplayName(lang));
    }

    public static Component particleSetMessage(ParticleEffectType effect) {
        return particleSetMessage(effect, Language.FI);
    }

    public static Component particleSetMessage(ParticleEffectType effect, Language lang) {
        if (lang == Language.EN) {
            return toMM("<white>Equipped particle <b>" + effect.getDisplayName(lang) + "</b>.</white>");
        }
        return toMM("<white>Asetit itsellesi partikkeliksi <b>" + effect.getDisplayName(lang) + "</b>.</white>");
    }

    public static Component clearedMessage(Language lang) {
        return toMM(lang == Language.EN ? "<white>Disabled your particle effect.</white>" : MSG_CLEARED_MM);
    }

    public static List<ParticleEffectType> getUnlockedEffects(Predicate<String> hasPermission) {
        List<ParticleEffectType> unlocked = new ArrayList<>();
        for (ParticleEffectType effect : ParticleEffectType.values()) {
            if (effect == ParticleEffectType.NONE) continue;
            if (hasPermission.test(effect.getPermissionNode())) {
                unlocked.add(effect);
            }
        }
        return unlocked;
    }

    public static List<String> getSetSuggestions(Predicate<String> hasPermission, @Nullable String remainingLower) {
        String prefix = remainingLower != null ? remainingLower.toLowerCase(Locale.ROOT) : "";
        Set<String> results = new LinkedHashSet<>();
        for (ParticleEffectType effect : ParticleEffectType.values()) {
            if (effect == ParticleEffectType.NONE) continue;
            if (!hasPermission.test(effect.getPermissionNode())) continue;
            String id = effect.getId().toLowerCase(Locale.ROOT);
            String enumName = effect.name().toLowerCase(Locale.ROOT);
            if (id.startsWith(prefix)) {
                results.add(id);
            }
            if (enumName.startsWith(prefix)) {
                results.add(enumName);
            }
        }
        return new ArrayList<>(results);
    }

    public record SetCommandResult(boolean success, Component message) {}

    public static Component executeClear(ParticleManagerCore core, UUID uuid, @Nullable String username) {
        core.removeParticle(uuid, username);
        return clearedMessage(GahvilaLang.get(uuid));
    }

    public static SetCommandResult executeSet(
            ParticleManagerCore core,
            UUID uuid,
            @Nullable String username,
            @Nullable String inputArg
    ) {
        Language lang = GahvilaLang.get(uuid);
        ParticleEffectType effect = ParticleEffectType.fromString(inputArg);

        if (effect == ParticleEffectType.NONE && !ParticleEffectType.isClearAlias(inputArg)) {
            return new SetCommandResult(false, Component.text(lang == Language.EN ? "That particle does not exist." : MSG_UNKNOWN));
        }

        if (effect == ParticleEffectType.NONE) {
            core.removeParticle(uuid, username);
            return new SetCommandResult(true, clearedMessage(lang));
        }

        if (core.hasPermission(uuid, effect)) {
            core.setParticle(uuid, username, effect);
            return new SetCommandResult(true, particleSetMessage(effect, lang));
        }
        return new SetCommandResult(false, Component.text(lang == Language.EN ? "No permission." : MSG_NO_PERMISSION));
    }
}
