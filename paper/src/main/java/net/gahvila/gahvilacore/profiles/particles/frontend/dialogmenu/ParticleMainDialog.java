package net.gahvila.gahvilacore.profiles.particles.frontend.dialogmenu;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.gahvila.gahvilacore.profiles.particles.backend.ParticleManager;
import net.gahvila.gahvilacore.profiles.particles.backend.enums.ParticleEffect;
import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.Language;
import net.gahvila.gahvilacore.particles.ParticleEffectType;
import net.gahvila.gahvilacore.particles.ParticleUiSpec;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.entity.Player;

import java.util.List;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

public class ParticleMainDialog {

    private final ParticleManager particleManager;

    public ParticleMainDialog(ParticleManager particleManager) {
        this.particleManager = particleManager;
    }

    public void show(Player player) {
        player.showDialog(createMainDialog(player));
    }

    public Dialog createMainDialog(Player player) {
        Language lang = GahvilaLang.get(player.getUniqueId());
        List<ParticleEffectType> unlocked = ParticleUiSpec.getUnlockedEffects(player::hasPermission);
        ParticleEffectType current = particleManager.getCore().getParticle(player.getUniqueId());
        Component carouselLine = buildCarouselLine(player, current, unlocked, lang);

        return Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(toMM(ParticleUiSpec.mainTitleMm(lang)))
                        .body(List.of(
                                DialogBody.plainMessage(toMM(ParticleUiSpec.introLineMm(lang))),
                                DialogBody.plainMessage(carouselLine, 300),
                                DialogBody.plainMessage(toMM(ParticleUiSpec.DIVIDER_MM))
                        ))
                        .build())
                .type(DialogType.multiAction(
                        List.of(
                                ActionButton.builder(toMM(ParticleUiSpec.btnSelectMm(lang)))
                                        .action(DialogAction.staticAction(ClickEvent.runCommand("particles select"))).build(),
                                ActionButton.builder(toMM(ParticleUiSpec.btnDisableMm(lang)))
                                        .action(DialogAction.customClick((resp, aud) -> {
                                            particleManager.removeParticle(player);
                                            show(player);
                                        }, ClickCallback.Options.builder().build())).build()
                        ),
                        ActionButton.builder(Component.text(ParticleUiSpec.btnCloseText(lang))).build(),
                        ParticleUiSpec.MAIN_COLUMNS
                )));
    }

    private Component buildCarouselLine(Player player, ParticleEffectType current, List<ParticleEffectType> unlocked, Language lang) {
        if (unlocked.isEmpty()) {
            return ParticleUiSpec.currentParticleLine(current, lang);
        }
        ClickEvent prev = ClickEvent.callback(audience -> {
            applyCycledParticle(player, ParticleUiSpec.cycleEffect(current, unlocked, -1));
            show(player);
        }, ClickCallback.Options.builder().build());
        ClickEvent next = ClickEvent.callback(audience -> {
            applyCycledParticle(player, ParticleUiSpec.cycleEffect(current, unlocked, 1));
            show(player);
        }, ClickCallback.Options.builder().build());
        return ParticleUiSpec.currentParticleCarouselLine(current, unlocked, lang, prev, next);
    }

    private void applyCycledParticle(Player player, ParticleEffectType target) {
        if (target == null || target == ParticleEffectType.NONE) {
            particleManager.removeParticle(player);
        } else {
            particleManager.setParticle(player, ParticleEffect.fromType(target));
        }
    }
}
