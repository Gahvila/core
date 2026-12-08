package net.gahvila.gahvilacore.pets;

import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.Language;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.minimessage.MiniMessage;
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
 * for both Paper and Minestom pet dialogs and {@code /pet} commands.
 */
public final class PetUiSpec {

    public static final String MAIN_TITLE_MM = "<b>Lemmikki | Päävalikko</b>";
    public static final String TYPE_TITLE_MM = "<b>Lemmikki | Lemmikin valinta</b>";
    public static final String INTRO_LINE_MM = "Tällä hetkellä lemmikkisi on:";
    public static final String DIVIDER_MM = "<st>                                           </st>";
    public static final String SELECT_PROMPT_MM = "Valitse alta lemmikki minkä haluat itsellesi käyttöön:";
    public static final String NO_UNLOCKED_MM = "<gray>Sinulla ei ole vielä yhtään avattua lemmikkiä.</gray>";

    public static final String BTN_SELECT_MM = "<b>Lemmikin valinta</b>";
    public static final String BTN_DISABLE_MM = "<b>Poista käytöstä</b>";
    public static final String BTN_CLOSE_TEXT = "Sulje valikko";
    public static final String BTN_MAIN_MENU_MM = "Päävalikko";

    public static final String MSG_CLEARED_MM = "<white>Poistit lemmikin käytöstä.</white>";
    public static final String MSG_UNKNOWN = "Tuota lemmikkiä ei ole.";
    public static final String MSG_NO_PERMISSION = "Ei oikeuksia.";

    public static final int MAIN_COLUMNS = 2;
    public static final int TYPE_COLUMNS = 4;
    public static final int TYPE_BUTTON_WIDTH = 75;

    private PetUiSpec() {}

    public static String mainTitleMm(Language lang) {
        return lang == Language.EN ? "<b>Pets | Main Menu</b>" : MAIN_TITLE_MM;
    }

    public static String typeTitleMm(Language lang) {
        return lang == Language.EN ? "<b>Pets | Selection</b>" : TYPE_TITLE_MM;
    }

    public static String introLineMm(Language lang) {
        return lang == Language.EN ? "Your current companion pet:" : INTRO_LINE_MM;
    }

    public static String selectPromptMm(Language lang) {
        return lang == Language.EN ? "Choose the pet you want to equip below:" : SELECT_PROMPT_MM;
    }

    public static String noUnlockedMm(Language lang) {
        return lang == Language.EN ? "<gray>You haven't unlocked any pets yet.</gray>" : NO_UNLOCKED_MM;
    }

    public static String btnSelectMm(Language lang) {
        return lang == Language.EN ? "<b>Choose Pet</b>" : BTN_SELECT_MM;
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

    public static String currentPetName(@Nullable PetDefinition pet) {
        return currentPetName(pet, Language.FI);
    }

    public static String currentPetName(@Nullable PetDefinition pet, Language lang) {
        return pet != null ? pet.displayName() : (lang == Language.EN ? "None" : "Ei mitään");
    }

    public static Component currentPetLine(@Nullable PetDefinition pet) {
        return currentPetLine(pet, Language.FI);
    }

    public static Component currentPetLine(@Nullable PetDefinition pet, Language lang) {
        return currentPetCarouselLine(pet, List.of(), lang, null, null);
    }

    public static @Nullable PetDefinition cyclePet(
            @Nullable PetDefinition current,
            List<PetDefinition> unlocked,
            int delta
    ) {
        if (unlocked == null || unlocked.isEmpty()) {
            return null;
        }
        List<PetDefinition> cycle = new ArrayList<>(unlocked.size() + 1);
        cycle.add(null);
        cycle.addAll(unlocked);

        int idx = 0;
        if (current != null) {
            for (int i = 1; i < cycle.size(); i++) {
                if (cycle.get(i).id().equalsIgnoreCase(current.id())) {
                    idx = i;
                    break;
                }
            }
        }
        return cycle.get(Math.floorMod(idx + delta, cycle.size()));
    }

    public static Component currentPetCarouselLine(
            @Nullable PetDefinition pet,
            List<PetDefinition> unlocked,
            Language lang,
            @Nullable ClickEvent prevClick,
            @Nullable ClickEvent nextClick
    ) {
        String safeName = MiniMessage.miniMessage().escapeTags(currentPetName(pet, lang));
        String label = lang == Language.EN ? "Active pet" : "Käytössä oleva lemmikki";
        Component activeBadge = toMM("<white><b>" + safeName + "</b></white>");

        if (unlocked == null || unlocked.isEmpty() || prevClick == null || nextClick == null) {
            return toMM("<white>" + label + ": </white>").append(activeBadge);
        }

        PetDefinition prev = cyclePet(pet, unlocked, -1);
        PetDefinition next = cyclePet(pet, unlocked, 1);
        String prevName = MiniMessage.miniMessage().escapeTags(currentPetName(prev, lang));
        String nextName = MiniMessage.miniMessage().escapeTags(currentPetName(next, lang));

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

    public static Component petButtonLabel(PetDefinition pet) {
        String safeName = MiniMessage.miniMessage().escapeTags(pet.displayName());
        return toMM("<b>" + safeName);
    }

    public static Component petSetMessage(PetDefinition pet) {
        return petSetMessage(pet, Language.FI);
    }

    public static Component petSetMessage(PetDefinition pet, Language lang) {
        String safeName = MiniMessage.miniMessage().escapeTags(pet.displayName());
        if (lang == Language.EN) {
            return toMM("<white>Equipped pet <b>" + safeName + "</b>.</white>");
        }
        return toMM("<white>Asetit itsellesi lemmikiksi <b>" + safeName + "</b>.</white>");
    }

    public static Component clearedMessage(Language lang) {
        return toMM(lang == Language.EN ? "<white>Disabled your pet.</white>" : MSG_CLEARED_MM);
    }

    public static List<PetDefinition> getUnlockedPets(Predicate<String> hasPermission) {
        return getUnlockedPets(PetRegistry.getDefault(), hasPermission);
    }

    public static List<PetDefinition> getUnlockedPets(PetRegistry registry, Predicate<String> hasPermission) {
        List<PetDefinition> unlocked = new ArrayList<>();
        for (PetDefinition pet : registry.getAll()) {
            if (hasPermission.test(pet.permissionNode())) {
                unlocked.add(pet);
            }
        }
        return unlocked;
    }

    public static List<String> getSetSuggestions(Predicate<String> hasPermission, @Nullable String remainingLower) {
        return getSetSuggestions(PetRegistry.getDefault(), hasPermission, remainingLower);
    }

    public static List<String> getSetSuggestions(
            PetRegistry registry,
            Predicate<String> hasPermission,
            @Nullable String remainingLower
    ) {
        String prefix = remainingLower != null ? remainingLower.toLowerCase(Locale.ROOT) : "";
        Set<String> results = new LinkedHashSet<>();
        for (PetDefinition pet : registry.getAll()) {
            if (!hasPermission.test(pet.permissionNode())) continue;
            String id = pet.id().toLowerCase(Locale.ROOT);
            if (id.startsWith(prefix)) {
                results.add(id);
            }
        }
        return new ArrayList<>(results);
    }

    public record SetCommandResult(boolean success, Component message) {}

    public static Component executeClear(PetManagerCore core, UUID uuid, @Nullable String username) {
        core.removePet(uuid, username);
        return clearedMessage(GahvilaLang.get(uuid));
    }

    public static SetCommandResult executeSet(
            PetManagerCore core,
            UUID uuid,
            @Nullable String username,
            @Nullable String inputArg
    ) {
        Language lang = GahvilaLang.get(uuid);
        if (PetRegistry.isClearAlias(inputArg)) {
            core.removePet(uuid, username);
            return new SetCommandResult(true, clearedMessage(lang));
        }

        PetDefinition pet = core.getRegistry().find(inputArg);
        if (pet == null) {
            return new SetCommandResult(false, Component.text(lang == Language.EN ? "That pet does not exist." : MSG_UNKNOWN));
        }

        if (core.hasPermission(uuid, pet)) {
            core.setPet(uuid, username, pet);
            return new SetCommandResult(true, petSetMessage(pet, lang));
        }
        return new SetCommandResult(false, Component.text(lang == Language.EN ? "No permission." : MSG_NO_PERMISSION));
    }
}
