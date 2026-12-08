package net.gahvila.gahvilacore.minestom.pets;

import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.Language;
import net.gahvila.gahvilacore.minestom.permission.MinestomPermissionProvider;
import net.gahvila.gahvilacore.pets.PetDefinition;
import net.gahvila.gahvilacore.pets.PetUiSpec;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.minestom.server.dialog.Dialog;
import net.minestom.server.dialog.DialogAction;
import net.minestom.server.dialog.DialogActionButton;
import net.minestom.server.dialog.DialogAfterAction;
import net.minestom.server.dialog.DialogBody;
import net.minestom.server.dialog.DialogMetadata;
import net.minestom.server.entity.Player;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerCustomClickEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

/**
 * Native Minestom Dialog UI for companion pets with 1:1 parity with Paper's
 * {@code PaperPetMainDialog} and {@code PaperPetTypeDialog}.
 */
public class MinestomPetDialogMenu {

    private static final String ACTION_NAMESPACE = "gahvilacore";
    private static final String ACTION_PREFIX = "pets/";

    private final MinestomPetManager manager;
    private final MinestomPermissionProvider permissions;
    private final Map<UUID, Map<String, Runnable>> activeCallbacks = new ConcurrentHashMap<>();

    public MinestomPetDialogMenu(
            MinestomPetManager manager,
            MinestomPermissionProvider permissions
    ) {
        this.manager = manager;
        this.permissions = permissions;
    }

    public void init(EventNode<Event> eventNode) {
        eventNode.addListener(PlayerCustomClickEvent.class, this::onCustomClick);
        eventNode.addListener(PlayerDisconnectEvent.class, event ->
                activeCallbacks.remove(event.getPlayer().getUuid()));
    }

    public void shutdown() {
        activeCallbacks.clear();
    }

    private void onCustomClick(PlayerCustomClickEvent event) {
        Key key = event.getKey();
        if (key == null || !ACTION_NAMESPACE.equals(key.namespace()) || !key.value().startsWith(ACTION_PREFIX)) {
            return;
        }
        Map<String, Runnable> handlers = activeCallbacks.get(event.getPlayer().getUuid());
        if (handlers == null) {
            return;
        }
        Runnable action = handlers.get(key.value());
        if (action != null) {
            action.run();
        }
    }

    public void showMainDialog(Player player) {
        if (player == null || !player.isOnline()) return;

        Language lang = GahvilaLang.get(player.getUuid());
        List<PetDefinition> unlocked = PetUiSpec.getUnlockedPets(
                manager.getCore().getRegistry(),
                perm -> permissions.hasPermission(player, perm)
        );
        PetDefinition current = manager.getPet(player);
        DialogSession session = new DialogSession();

        Component carouselLine = buildCarouselLine(player, current, unlocked, lang, session, () -> showMainDialog(player));
        List<DialogBody> body = List.of(
                plainBody(toMM(PetUiSpec.introLineMm(lang))),
                plainBody(carouselLine),
                plainBody(toMM(PetUiSpec.DIVIDER_MM))
        );

        List<DialogActionButton> buttons = List.of(
                session.button(toMM(PetUiSpec.btnSelectMm(lang)), DialogActionButton.DEFAULT_WIDTH,
                        () -> showTypeDialog(player)),
                session.button(toMM(PetUiSpec.btnDisableMm(lang)), DialogActionButton.DEFAULT_WIDTH, () -> {
                    manager.removePet(player);
                    showMainDialog(player);
                })
        );
        DialogActionButton closeButton = session.button(
                Component.text(PetUiSpec.btnCloseText(lang)),
                DialogActionButton.DEFAULT_WIDTH,
                () -> closeDialog(player)
        );

        Dialog dialog = new Dialog.MultiAction(
                metadata(toMM(PetUiSpec.mainTitleMm(lang)), body),
                buttons,
                closeButton,
                PetUiSpec.MAIN_COLUMNS
        );
        present(player, session, dialog);
    }

    public void showTypeDialog(Player player) {
        if (player == null || !player.isOnline()) return;

        Language lang = GahvilaLang.get(player.getUuid());
        List<PetDefinition> unlocked = PetUiSpec.getUnlockedPets(
                manager.getCore().getRegistry(),
                perm -> permissions.hasPermission(player, perm)
        );
        PetDefinition current = manager.getPet(player);
        DialogSession session = new DialogSession();

        Component carouselLine = buildCarouselLine(player, current, unlocked, lang, session, () -> showTypeDialog(player));
        List<DialogBody> body = List.of(
                plainBody(toMM(PetUiSpec.introLineMm(lang))),
                plainBody(carouselLine),
                plainBody(toMM(PetUiSpec.DIVIDER_MM)),
                plainBody(toMM(unlocked.isEmpty() ? PetUiSpec.noUnlockedMm(lang) : PetUiSpec.selectPromptMm(lang)))
        );

        List<DialogActionButton> dynamicButtons = new ArrayList<>(unlocked.size());
        for (PetDefinition pet : unlocked) {
            dynamicButtons.add(session.button(
                    PetUiSpec.petButtonLabel(pet),
                    PetUiSpec.TYPE_BUTTON_WIDTH,
                    () -> {
                        manager.setPet(player, pet);
                        showTypeDialog(player);
                    }
            ));
        }

        DialogActionButton mainMenuBtn = session.button(
                toMM(PetUiSpec.btnMainMenuMm(lang)),
                DialogActionButton.DEFAULT_WIDTH,
                () -> showMainDialog(player)
        );

        DialogMetadata meta = metadata(toMM(PetUiSpec.typeTitleMm(lang)), body);
        Dialog dialog = dynamicButtons.isEmpty()
                ? new Dialog.Notice(meta, mainMenuBtn)
                : new Dialog.MultiAction(meta, dynamicButtons, mainMenuBtn, PetUiSpec.TYPE_COLUMNS);
        present(player, session, dialog);
    }

    private void present(Player player, DialogSession session, Dialog dialog) {
        activeCallbacks.put(player.getUuid(), session.handlers);
        player.showDialog(dialog);
    }

    private void closeDialog(Player player) {
        activeCallbacks.remove(player.getUuid());
        player.closeDialog();
    }

    private Component buildCarouselLine(
            Player player,
            PetDefinition current,
            List<PetDefinition> unlocked,
            Language lang,
            DialogSession session,
            Runnable reopen
    ) {
        if (unlocked.isEmpty()) {
            return PetUiSpec.currentPetLine(current, lang);
        }
        ClickEvent prev = session.customClick(() -> {
            applyCycledPet(player, PetUiSpec.cyclePet(current, unlocked, -1));
            reopen.run();
        });
        ClickEvent next = session.customClick(() -> {
            applyCycledPet(player, PetUiSpec.cyclePet(current, unlocked, 1));
            reopen.run();
        });
        return PetUiSpec.currentPetCarouselLine(current, unlocked, lang, prev, next);
    }

    private void applyCycledPet(Player player, @Nullable PetDefinition target) {
        if (target == null) {
            manager.removePet(player);
        } else {
            manager.setPet(player, target);
        }
    }

    private static DialogBody plainBody(Component contents) {
        return new DialogBody.PlainMessage(contents, 300);
    }

    private static DialogMetadata metadata(Component title, List<DialogBody> body) {
        return new DialogMetadata(
                title,
                null,
                true,
                false,
                DialogAfterAction.NONE,
                body,
                List.of()
        );
    }

    private static final class DialogSession {
        private final Map<String, Runnable> handlers = new HashMap<>();
        private final AtomicInteger counter = new AtomicInteger(0);

        ClickEvent customClick(Runnable onClick) {
            String path = ACTION_PREFIX + counter.incrementAndGet();
            handlers.put(path, onClick);
            return ClickEvent.custom(Key.key(ACTION_NAMESPACE, path));
        }

        DialogActionButton button(Component label, int width, @Nullable Runnable onClick) {
            DialogAction action = null;
            if (onClick != null) {
                String path = ACTION_PREFIX + counter.incrementAndGet();
                handlers.put(path, onClick);
                action = new DialogAction.Custom(Key.key(ACTION_NAMESPACE, path), null);
            }
            return new DialogActionButton(label, null, width, action);
        }
    }
}
