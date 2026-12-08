package net.gahvila.gahvilacore.velocity.currency;

import com.github.retrooper.packetevents.protocol.dialog.Dialog;
import com.github.retrooper.packetevents.protocol.dialog.body.DialogBody;
import com.github.retrooper.packetevents.protocol.dialog.button.ActionButton;
import com.velocitypowered.api.proxy.Player;
import net.gahvila.gahvilacore.profiles.prefix.backend.enums.RankColorPack;
import net.gahvila.gahvilacore.currency.GolikotFormat;
import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.LangKey;
import net.gahvila.gahvilacore.i18n.Language;
import net.gahvila.gahvilacore.velocity.dialog.VelocityDialogHelper;
import net.gahvila.gahvilacore.velocity.tracker.PlayerPositionTracker;
import net.kyori.adventure.text.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

/**
 * Native Minecraft Dialog UI for purchasing server ranks with {@code Ⓖolikot},
 * including upgrade pricing display and a confirmation step.
 */
public class VelocityRankShopDialogMenu {

    private static final String DIVIDER_MM = "<st>                                           </st>";

    private final VelocityRankShopManager rankShopManager;
    private final VelocityCurrencyManager currencyManager;
    private final PlayerPositionTracker positionTracker;

    private final Map<UUID, Boolean> openedFromProfile = new ConcurrentHashMap<>();

    public VelocityRankShopDialogMenu(
            VelocityRankShopManager rankShopManager,
            VelocityCurrencyManager currencyManager,
            PlayerPositionTracker positionTracker
    ) {
        this.rankShopManager = rankShopManager;
        this.currencyManager = currencyManager;
        this.positionTracker = positionTracker;
    }

    public void showShop(Player player, boolean fromProfile) {
        if (player == null || !player.isActive()) return;
        Language lang = GahvilaLang.get(player.getUniqueId());
        if (!rankShopManager.isEnabled()) {
            player.sendMessage(toMM(GolikotFormat.message(lang.pick(
                    "Arvokauppa ei ole tällä hetkellä käytössä.",
                    "The Rank Shop is currently unavailable."))));
            return;
        }
        openedFromProfile.put(player.getUniqueId(), fromProfile);
        currencyManager.getBalance(player.getUniqueId()).thenAccept(balance -> {
            if (player.isActive()) {
                renderShop(player, balance, fromProfile);
            }
        });
    }

    private void renderShop(Player player, BigDecimal balance, boolean fromProfile) {
        Language lang = GahvilaLang.get(player.getUniqueId());
        VelocityRankShopManager.RankTier highestOwned = rankShopManager.getHighestOwnedTier(player);

        List<DialogBody> bodies = new ArrayList<>();
        bodies.add(VelocityDialogHelper.plainBody(toMM(
                "<white>" + lang.pick("Saldosi: ", "Your balance: ") + "</white>" + GolikotFormat.formatMiniMessage(balance))));
        if (highestOwned != null) {
            bodies.add(VelocityDialogHelper.plainBody(toMM(
                    "<white>" + lang.pick("Nykyinen arvo: ", "Current rank: ") + "<b>" + highestOwned.displayName() + "</b></white>")));
            if (rankShopManager.isUpgradePricingEnabled()) {
                bodies.add(VelocityDialogHelper.plainBody(toMM(lang.pick(
                        "<gray>Päivityshinnoittelu käytössä — maksat vain erotuksen!</gray>",
                        "<gray>Upgrade pricing active — you only pay the difference!</gray>"))));
            }
        } else {
            bodies.add(VelocityDialogHelper.plainBody(toMM(lang.pick(
                    "<white>Valitse haluamasi arvo alta:</white>",
                    "<white>Choose a rank below:</white>"))));
        }
        bodies.add(VelocityDialogHelper.plainBody(toMM(DIVIDER_MM)));

        List<ActionButton> buttons = new ArrayList<>();
        for (VelocityRankShopManager.RankTier tier : rankShopManager.getTiers()) {
            VelocityRankShopManager.RankQuote quote = rankShopManager.quote(player, tier);
            String desc = localizeTierDescription(tier, lang);

            if (quote.alreadyOwned()) {
                buttons.add(VelocityDialogHelper.customButton(
                        toMM("<green>✔</green> <white><b>" + tier.displayName() + "</b> ("
                                + lang.pick("Omistat jo", "Owned") + ")</white>"),
                        toMM("<white>" + (desc.isBlank()
                                ? lang.pick("Omistat jo tämän arvon.", "You already own this rank.")
                                : desc) + "</white>"),
                        200,
                        "rankshop/owned/" + tier.id()
                ));
                continue;
            }

            BigDecimal cost = quote.effectivePrice();
            boolean canAfford = balance.compareTo(cost) >= 0;

            StringBuilder tooltip = new StringBuilder();
            if (!desc.isBlank()) {
                tooltip.append("<white>").append(desc).append("</white><newline>");
            }
            RankColorPack colorPack = RankColorPack.forGroupId(tier.luckpermsGroup());
            if (colorPack == null) {
                colorPack = RankColorPack.forGroupId(tier.id());
            }
            if (colorPack != null && colorPack.getTotalColorCount() > 0) {
                tooltip.append("<white>").append(lang.pick("Väripaketti: ", "Color pack: ")).append("</white>")
                        .append(colorPack.formatUnlockSummary(lang)).append("<newline>");
            }
            if (quote.isUpgrade()) {
                tooltip.append("<white>").append(lang.pick("Päivityshinta: ", "Upgrade price: ")).append("</white>")
                        .append(GolikotFormat.formatMiniMessage(cost))
                        .append(" <white>(").append(lang.pick("norm. ", "reg. ")).append("</white>")
                        .append(GolikotFormat.formatMiniMessage(quote.fullPrice()))
                        .append("<white>)</white>");
            } else {
                tooltip.append("<white>").append(lang.pick("Hinta: ", "Price: ")).append("</white>")
                        .append(GolikotFormat.formatMiniMessage(cost));
            }

            if (canAfford) {
                tooltip.append("<newline><gray>").append(lang.pick("Klikkaa ostaaksesi", "Click to purchase")).append("</gray>");
            } else {
                BigDecimal missing = GolikotFormat.normalize(cost.subtract(balance));
                tooltip.append("<newline><white>").append(lang.pick("Puuttuu: ", "Missing: ")).append("</white>")
                        .append(GolikotFormat.formatMiniMessage(missing));
            }

            String label = "<white><b>" + tier.displayName() + "</b> — </white>" + GolikotFormat.formatMiniMessage(cost);
            buttons.add(VelocityDialogHelper.customButton(
                    toMM(label),
                    toMM(tooltip.toString()),
                    200,
                    "rankshop/confirm/" + tier.id()
            ));
        }

        ActionButton exitButton = fromProfile
                ? VelocityDialogHelper.customButton(GahvilaLang.mm(lang, LangKey.UI_BACK), Component.empty(), 150, "profile/main")
                : VelocityDialogHelper.closeButton(GahvilaLang.mm(lang, LangKey.UI_CLOSE_MENU));

        Dialog dialog = VelocityDialogHelper.multiAction(
                toMM(GolikotFormat.STYLIZED_NAME_MM + " <white>| <b>" + lang.pick("Arvokauppa", "Rank Shop") + "</b></white>"),
                bodies,
                buttons,
                exitButton,
                1
        );
        VelocityDialogHelper.sendDialog(player, dialog);
    }

    private void showConfirm(Player player, VelocityRankShopManager.RankTier tier) {
        if (player == null || !player.isActive() || tier == null) return;
        Language lang = GahvilaLang.get(player.getUniqueId());

        currencyManager.getBalance(player.getUniqueId()).thenAccept(balance -> {
            if (!player.isActive()) return;
            VelocityRankShopManager.RankQuote quote = rankShopManager.quote(player, tier);
            if (quote.alreadyOwned()) {
                VelocityDialogHelper.playUiClick(player, positionTracker, 0.8f);
                player.sendMessage(toMM(GolikotFormat.message(lang.pick(
                        "Omistat jo arvon " + tier.displayName() + ".",
                        "You already own rank " + tier.displayName() + "."))));
                renderShop(player, balance, openedFromProfile.getOrDefault(player.getUniqueId(), false));
                return;
            }

            BigDecimal cost = quote.effectivePrice();
            if (balance.compareTo(cost) < 0) {
                BigDecimal missing = GolikotFormat.normalize(cost.subtract(balance));
                VelocityDialogHelper.playUiClick(player, positionTracker, 0.6f);
                player.sendMessage(toMM(GolikotFormat.message(lang.pick(
                        "Sinulla ei ole tarpeeksi golikoita arvoon " + tier.displayName()
                                + ". Tarvitset vielä " + GolikotFormat.formatMiniMessage(missing) + "<white>.</white>",
                        "You don't have enough Golikot for " + tier.displayName()
                                + ". You still need " + GolikotFormat.formatMiniMessage(missing) + "<white>.</white>"))));
                renderShop(player, balance, openedFromProfile.getOrDefault(player.getUniqueId(), false));
                return;
            }

            BigDecimal afterBalance = GolikotFormat.normalize(balance.subtract(cost));
            List<DialogBody> bodies = new ArrayList<>();
            bodies.add(VelocityDialogHelper.plainBody(toMM(lang.pick(
                    "<white>Haluatko varmasti ostaa arvon <b>" + tier.displayName() + "</b>?</white>",
                    "<white>Are you sure you want to buy rank <b>" + tier.displayName() + "</b>?</white>"))));
            if (quote.isUpgrade() && quote.currentHighestOwned() != null) {
                bodies.add(VelocityDialogHelper.plainBody(toMM(lang.pick(
                        "<white>Päivitys arvosta <b>" + quote.currentHighestOwned().displayName()
                                + "</b> (norm. </white>" + GolikotFormat.formatMiniMessage(quote.fullPrice()) + "<white>)</white>",
                        "<white>Upgrade from <b>" + quote.currentHighestOwned().displayName()
                                + "</b> (reg. </white>" + GolikotFormat.formatMiniMessage(quote.fullPrice()) + "<white>)</white>"))));
            }
            RankColorPack confirmPack = RankColorPack.forGroupId(tier.luckpermsGroup());
            if (confirmPack == null) {
                confirmPack = RankColorPack.forGroupId(tier.id());
            }
            if (confirmPack != null && confirmPack.getTotalColorCount() > 0) {
                bodies.add(VelocityDialogHelper.plainBody(toMM(
                        "<white>" + lang.pick("Sisältää väripaketin: ", "Includes color pack: ") + "</white>"
                                + confirmPack.formatUnlockSummary(lang))));
            }
            bodies.add(VelocityDialogHelper.plainBody(toMM(DIVIDER_MM)));
            bodies.add(VelocityDialogHelper.plainBody(toMM(
                    "<white>" + lang.pick("Hinta: ", "Price: ") + "</white>" + GolikotFormat.formatMiniMessage(cost))));
            bodies.add(VelocityDialogHelper.plainBody(toMM(
                    "<white>" + lang.pick("Saldo oston jälkeen: ", "Balance after purchase: ") + "</white>"
                            + GolikotFormat.formatMiniMessage(afterBalance))));

            List<ActionButton> buttons = List.of(
                    VelocityDialogHelper.customButton(
                            toMM(lang.pick("<green><b>Osta</b></green>", "<green><b>Buy</b></green>")),
                            toMM(lang.pick("<gray>Vahvista arvon " + tier.displayName() + " osto</gray>",
                                    "<gray>Confirm purchase of " + tier.displayName() + "</gray>")),
                            150,
                            "rankshop/buy/" + tier.id()
                    ),
                    VelocityDialogHelper.customButton(
                            toMM(lang.pick("<red><b>Peruuta</b></red>", "<red><b>Cancel</b></red>")),
                            toMM(lang.pick("<gray>Palaa arvokauppaan</gray>", "<gray>Return to Rank Shop</gray>")),
                            150,
                            "rankshop/open"
                    )
            );

            Dialog dialog = VelocityDialogHelper.multiAction(
                    toMM(GolikotFormat.STYLIZED_NAME_MM + " <white>| <b>" + lang.pick("Vahvista osto", "Confirm Purchase") + "</b></white>"),
                    bodies,
                    buttons,
                    null,
                    2
            );
            VelocityDialogHelper.sendDialog(player, dialog);
        });
    }

    public void handleShopClick(Player player, String key) {
        if (player == null || !player.isActive() || key == null) return;
        Language lang = GahvilaLang.get(player.getUniqueId());

        if ("rankshop/open".equals(key)) {
            showShop(player, openedFromProfile.getOrDefault(player.getUniqueId(), false));
            return;
        }
        if ("rankshop/open_from_profile".equals(key)) {
            showShop(player, true);
            return;
        }
        if (key.startsWith("rankshop/owned/")) {
            VelocityDialogHelper.playUiClick(player, positionTracker, 0.9f);
            showShop(player, openedFromProfile.getOrDefault(player.getUniqueId(), false));
            return;
        }
        if (key.startsWith("rankshop/confirm/")) {
            String tierId = key.substring("rankshop/confirm/".length());
            VelocityRankShopManager.RankTier tier = rankShopManager.getTierById(tierId);
            if (tier != null) {
                VelocityDialogHelper.playUiClick(player, positionTracker, 1.1f);
                showConfirm(player, tier);
            }
            return;
        }
        if (key.startsWith("rankshop/buy/")) {
            String tierId = key.substring("rankshop/buy/".length());
            VelocityRankShopManager.RankTier tier = rankShopManager.getTierById(tierId);
            if (tier == null) {
                return;
            }

            rankShopManager.purchase(player, tier).thenAccept(result -> {
                if (!player.isActive()) return;
                if (result.success()) {
                    VelocityDialogHelper.playUiClick(player, positionTracker, 1.4f);
                    VelocityDialogHelper.closeDialog(player);
                    player.sendMessage(toMM(GolikotFormat.message(lang.pick(
                            "Ostit arvon <b>" + tier.displayName() + "</b> hintaan "
                                    + GolikotFormat.formatMiniMessage(result.chargedAmount())
                                    + "<white>! Golikkosaldosi on nyt </white>" + GolikotFormat.formatMiniMessage(result.newBalance()) + "<white>.</white>",
                            "You purchased rank <b>" + tier.displayName() + "</b> for "
                                    + GolikotFormat.formatMiniMessage(result.chargedAmount())
                                    + "<white>! Your balance is now </white>" + GolikotFormat.formatMiniMessage(result.newBalance()) + "<white>.</white>"))));
                } else {
                    VelocityDialogHelper.playUiClick(player, positionTracker, 0.6f);
                    String msg = switch (result.error() != null ? result.error() : "") {
                        case "ALREADY_OWNED" -> lang.pick(
                                "Omistat jo arvon " + tier.displayName() + ".",
                                "You already own rank " + tier.displayName() + ".");
                        case "INSUFFICIENT_FUNDS" -> lang.pick(
                                "Sinulla ei ole tarpeeksi golikoita arvoon " + tier.displayName() + ".",
                                "You don't have enough Golikot for " + tier.displayName() + ".");
                        case "PURCHASE_IN_PROGRESS" -> lang.pick(
                                "Osto on jo käynnissä, odota hetki.",
                                "A purchase is already in progress, please wait.");
                        case "LUCKPERMS_UNAVAILABLE", "LUCKPERMS_ERROR" -> lang.pick(
                                "Arvon myöntäminen epäonnistui. Golikkosaldoasi ei veloitettu.",
                                "Failed to grant rank. Your balance was not charged.");
                        default -> lang.pick(
                                "Osto epäonnistui (" + result.error() + ").",
                                "Purchase failed (" + result.error() + ").");
                    };
                    player.sendMessage(toMM(GolikotFormat.message(msg)));
                    showShop(player, openedFromProfile.getOrDefault(player.getUniqueId(), false));
                }
            });
        }
    }

    private static String localizeTierDescription(VelocityRankShopManager.RankTier tier, Language lang) {
        String raw = tier.description() != null ? tier.description() : "";
        if (lang != Language.EN) {
            return raw;
        }
        return switch (raw) {
            case "Aloitusarvo kahvilassa" -> "Starter rank in the café";
            case "Keskitason arvo kahvilassa" -> "Mid-tier rank in the café";
            case "Korkean tason arvo kahvilassa" -> "High-tier rank in the café";
            case "Kahvilan arvostetuin arvo" -> "Most prestigious rank in the café";
            default -> raw;
        };
    }
}
