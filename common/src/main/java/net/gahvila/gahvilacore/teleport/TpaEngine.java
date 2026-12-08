package net.gahvila.gahvilacore.teleport;

import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.Language;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

/**
 * Shared UUID-safe TPA / TPAHere state machine and message formatter used by both Paper and Minestom.
 */
public class TpaEngine {

    public enum RequestType {
        TPA("TPA-pyynnön", "TPA-pyyntö", "TPA-pyyntösi", "TPA-pyynnöstä", "TPA request"),
        TPA_HERE("TPAHere-pyynnön", "TPAHere-pyyntö", "TPAHere-pyyntösi", "TPAHere-pyynnöstä", "TPAHere request");

        private final String accusative;
        private final String nominative;
        private final String possessive;
        private final String elative;
        private final String englishLabel;

        RequestType(String accusative, String nominative, String possessive, String elative, String englishLabel) {
            this.accusative = accusative;
            this.nominative = nominative;
            this.possessive = possessive;
            this.elative = elative;
            this.englishLabel = englishLabel;
        }
    }

    public record TpaRequest(long id, UUID sender, UUID receiver, RequestType type) {}

    public static final long EXPIRE_TICKS = 20L * 30L;

    private final TpaPlatform platform;
    private final AtomicLong idGenerator = new AtomicLong(0L);
    private final Map<UUID, TpaRequest> outgoingBySender = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> latestSenderByReceiver = new ConcurrentHashMap<>();

    public TpaEngine(TpaPlatform platform) {
        this.platform = platform;
    }

    public void sendRequest(UUID senderUuid, UUID receiverUuid, RequestType type) {
        if (senderUuid == null || receiverUuid == null || type == null) {
            return;
        }
        String senderName = platform.getPlayerName(senderUuid);
        String receiverName = platform.getPlayerName(receiverUuid);
        if (senderName == null || receiverName == null) {
            return;
        }

        Language senderLang = GahvilaLang.get(senderUuid);
        Language receiverLang = GahvilaLang.get(receiverUuid);

        if (senderUuid.equals(receiverUuid)) {
            platform.sendMessage(senderUuid, Component.text(senderLang.pick(
                    "Et voi teleportata itseesi.",
                    "You cannot teleport to yourself.")));
            return;
        }
        if (!platform.isTpaEnabled(receiverUuid)) {
            platform.sendMessage(senderUuid, Component.text(senderLang.pick(
                    "Tuolle pelaajalle ei voi lähettää TPA-pyyntöjä.",
                    "That player is not accepting TPA requests.")));
            return;
        }
        if (outgoingBySender.containsKey(senderUuid)) {
            platform.sendMessage(
                    senderUuid,
                    toMM(senderLang.pick(
                            "Sinulla on jo aktiivinen TPA-pyyntö. Lähettääksesi uuden sinun täytyy perua aikaisempi klikkaamalla tätä viestiä tai /tpacancel.",
                            "You already have an active TPA request. Click this message or run /tpacancel to cancel it first."))
                            .hoverEvent(HoverEvent.showText(toMM(senderLang.pick("Klikkaa peruaksesi", "Click to cancel"))))
                            .clickEvent(ClickEvent.runCommand("/tpacancel"))
            );
            return;
        }

        long reqId = idGenerator.incrementAndGet();
        TpaRequest request = new TpaRequest(reqId, senderUuid, receiverUuid, type);
        outgoingBySender.put(senderUuid, request);
        latestSenderByReceiver.put(receiverUuid, senderUuid);

        String safeSender = GahvilaLang.escape(senderName);
        String safeReceiver = GahvilaLang.escape(receiverName);

        platform.playRequestBell(receiverUuid);
        platform.sendMessage(senderUuid, toMM(senderLang.pick(
                "Lähetit " + type.accusative + " <#85FF00>" + safeReceiver + ":lle</#85FF00>.",
                "Sent a " + type.englishLabel + " to <#85FF00>" + safeReceiver + "</#85FF00>.")));

        String prefixBar = type == RequestType.TPA ? "| " : "<white>| ";
        platform.sendMessage(receiverUuid, toMM(receiverLang.pick(
                "\n" + prefixBar + "<#85FF00>" + safeSender + " </#85FF00>lähetti sinulle <#85FF00>" + type.accusative + "</#85FF00>.",
                "\n" + prefixBar + "<#85FF00>" + safeSender + " </#85FF00>sent you a <#85FF00>" + type.englishLabel + "</#85FF00>.")));
        platform.sendMessage(receiverUuid, toMM(receiverLang.pick(
                "<white>| Sinulla on <#85FF00>30 sekuntia</#85FF00> <white>aikaa hyväksyä.",
                "<white>| You have <#85FF00>30 seconds</#85FF00> <white>to accept.")));
        platform.sendMessage(
                receiverUuid,
                toMM(prefixBar + "<green><b>" + receiverLang.pick("Hyväksy", "Accept") + "</b>: /tpayes " + safeSender)
                        .hoverEvent(HoverEvent.showText(toMM(receiverLang.pick("<green>Klikkaa hyväksyäksesi</green>", "<green>Click to accept</green>"))))
                        .clickEvent(ClickEvent.runCommand("/tpayes " + senderName))
        );
        platform.sendMessage(
                receiverUuid,
                toMM(prefixBar + "<red><b>" + receiverLang.pick("Kieltäydy", "Decline") + "</b>: /tpano " + safeSender)
                        .hoverEvent(HoverEvent.showText(toMM(receiverLang.pick("<red>Klikkaa kieltäytyäksesi</red>", "<red>Click to decline</red>"))))
                        .clickEvent(ClickEvent.runCommand("/tpano " + senderName))
        );

        platform.scheduleDelayed(() -> expireIfMatching(request), EXPIRE_TICKS);
    }

    private void expireIfMatching(TpaRequest expected) {
        if (outgoingBySender.remove(expected.sender(), expected)) {
            latestSenderByReceiver.remove(expected.receiver(), expected.sender());
            if (platform.isOnline(expected.sender())) {
                Language senderLang = GahvilaLang.get(expected.sender());
                platform.sendMessage(expected.sender(), Component.text(senderLang.pick(
                        expected.type().possessive + " vanhentui.",
                        "Your " + expected.type().englishLabel + " expired.")));
            }
            if (platform.isOnline(expected.receiver())) {
                String senderName = platform.getPlayerName(expected.sender());
                if (senderName != null) {
                    Language receiverLang = GahvilaLang.get(expected.receiver());
                    String safeSender = GahvilaLang.escape(senderName);
                    platform.sendMessage(
                            expected.receiver(),
                            toMM(receiverLang.pick(
                                    "<#85FF00>" + safeSender + ":n </#85FF00>lähettämä " + expected.type().nominative + " vanhentui.",
                                    "The " + expected.type().englishLabel + " from <#85FF00>" + safeSender + "</#85FF00> expired."))
                    );
                }
            }
        }
    }

    public void cancelRequest(UUID senderUuid) {
        TpaRequest req = outgoingBySender.remove(senderUuid);
        if (req == null) {
            return;
        }
        latestSenderByReceiver.remove(req.receiver(), senderUuid);
        String senderName = platform.getPlayerName(senderUuid);
        Language senderLang = GahvilaLang.get(senderUuid);
        platform.sendMessage(senderUuid, Component.text(senderLang.pick(
                "Peruit " + req.type().possessive + ".",
                "Cancelled your " + req.type().englishLabel + ".")));
        if (senderName != null && platform.isOnline(req.receiver())) {
            Language receiverLang = GahvilaLang.get(req.receiver());
            String possessive3rd = req.type() == RequestType.TPA ? "TPA-pyyntönsä." : "TPAHere-pyyntönsä.";
            platform.sendMessage(req.receiver(), toMM(receiverLang.pick(
                    GahvilaLang.escape(senderName) + " perui " + possessive3rd,
                    GahvilaLang.escape(senderName) + " cancelled their " + req.type().englishLabel + ".")));
        }
    }

    public void acceptLatest(UUID receiverUuid) {
        UUID latestSender = latestSenderByReceiver.get(receiverUuid);
        if (latestSender == null) {
            platform.sendMessage(receiverUuid, Component.text(GahvilaLang.pick(
                    receiverUuid, "Sinulla ei ole TPA-pyyntöjä.", "You have no pending TPA requests.")));
            return;
        }
        TpaRequest req = outgoingBySender.get(latestSender);
        if (req == null || !req.receiver().equals(receiverUuid)) {
            latestSenderByReceiver.remove(receiverUuid, latestSender);
            platform.sendMessage(receiverUuid, Component.text(GahvilaLang.pick(
                    receiverUuid, "Sinulla ei ole TPA-pyyntöjä.", "You have no pending TPA requests.")));
            return;
        }
        acceptInternal(req);
    }

    public void acceptFrom(UUID receiverUuid, UUID senderUuid) {
        TpaRequest req = outgoingBySender.get(senderUuid);
        if (req == null || !req.receiver().equals(receiverUuid)) {
            String senderName = platform.getPlayerName(senderUuid);
            String safeName = GahvilaLang.escape(senderName != null ? senderName : "?");
            platform.sendMessage(receiverUuid, toMM(GahvilaLang.pick(
                    receiverUuid,
                    "<white>Sinulla ei ole TPA-pyyntöjä pelaajalta <#85FF00>" + safeName + "</#85FF00>.",
                    "<white>You have no pending TPA requests from <#85FF00>" + safeName + "</#85FF00>.")));
            return;
        }
        acceptInternal(req);
    }

    public void denyLatest(UUID receiverUuid) {
        UUID latestSender = latestSenderByReceiver.get(receiverUuid);
        if (latestSender == null) {
            platform.sendMessage(receiverUuid, Component.text(GahvilaLang.pick(
                    receiverUuid, "Sinulla ei ole TPA-pyyntöjä.", "You have no pending TPA requests.")));
            return;
        }
        TpaRequest req = outgoingBySender.get(latestSender);
        if (req == null || !req.receiver().equals(receiverUuid)) {
            latestSenderByReceiver.remove(receiverUuid, latestSender);
            platform.sendMessage(receiverUuid, Component.text(GahvilaLang.pick(
                    receiverUuid, "Sinulla ei ole TPA-pyyntöjä.", "You have no pending TPA requests.")));
            return;
        }
        denyInternal(req);
    }

    public void denyFrom(UUID receiverUuid, UUID senderUuid) {
        TpaRequest req = outgoingBySender.get(senderUuid);
        if (req == null || !req.receiver().equals(receiverUuid)) {
            String senderName = platform.getPlayerName(senderUuid);
            String safeName = GahvilaLang.escape(senderName != null ? senderName : "?");
            platform.sendMessage(receiverUuid, toMM(GahvilaLang.pick(
                    receiverUuid,
                    "<white>Sinulla ei ole TPA-pyyntöjä pelaajalta <#85FF00>" + safeName + "</#85FF00>.",
                    "<white>You have no pending TPA requests from <#85FF00>" + safeName + "</#85FF00>.")));
            return;
        }
        denyInternal(req);
    }

    private void acceptInternal(TpaRequest req) {
        outgoingBySender.remove(req.sender(), req);
        latestSenderByReceiver.remove(req.receiver(), req.sender());

        if (!platform.isOnline(req.sender()) || !platform.isOnline(req.receiver())) {
            platform.sendMessage(req.receiver(), Component.text(GahvilaLang.pick(
                    req.receiver(), "Pelaaja ei ole enää paikalla.", "That player is no longer online.")));
            return;
        }

        UUID teleporting = (req.type() == RequestType.TPA) ? req.sender() : req.receiver();
        UUID destination = (req.type() == RequestType.TPA) ? req.receiver() : req.sender();

        if (!platform.isTargetLocationSafe(teleporting, destination)) {
            platform.sendMessage(req.sender(), Component.text(GahvilaLang.pick(
                    req.sender(), "Teleporttaus peruttiin epäturvallisen sijainnin takia.", "Teleport cancelled due to an unsafe location.")));
            platform.sendMessage(req.receiver(), Component.text(GahvilaLang.pick(
                    req.receiver(), "Teleporttaus peruttiin epäturvallisen sijainnin takia.", "Teleport cancelled due to an unsafe location.")));
            return;
        }

        platform.teleportPlayerToPlayer(teleporting, destination);

        String senderName = GahvilaLang.escape(platform.getPlayerName(req.sender()));
        String receiverName = GahvilaLang.escape(platform.getPlayerName(req.receiver()));
        platform.sendMessage(req.receiver(), toMM(GahvilaLang.pick(
                req.receiver(),
                "Hyväksyit <#85FF00>" + senderName + ":n</#85FF00> " + req.type().accusative + ".",
                "Accepted <#85FF00>" + senderName + "</#85FF00>'s " + req.type().englishLabel + ".")));
        platform.sendMessage(req.sender(), toMM(GahvilaLang.pick(
                req.sender(),
                "<#85FF00>" + receiverName + "</#85FF00> hyväksyi " + req.type().possessive + ".",
                "<#85FF00>" + receiverName + "</#85FF00> accepted your " + req.type().englishLabel + ".")));
        platform.playTeleportAccepted(teleporting, destination);
    }

    private void denyInternal(TpaRequest req) {
        outgoingBySender.remove(req.sender(), req);
        latestSenderByReceiver.remove(req.receiver(), req.sender());

        String senderName = GahvilaLang.escape(platform.getPlayerName(req.sender()));
        String receiverName = GahvilaLang.escape(platform.getPlayerName(req.receiver()));

        platform.sendMessage(req.receiver(), toMM(GahvilaLang.pick(
                req.receiver(),
                "Kieltäydyit <#85FF00>" + senderName + ":n</#85FF00> " + req.type().elative + ".",
                "Declined <#85FF00>" + senderName + "</#85FF00>'s " + req.type().englishLabel + ".")));
        if (platform.isOnline(req.sender())) {
            platform.sendMessage(req.sender(), toMM(GahvilaLang.pick(
                    req.sender(),
                    "<#85FF00>" + receiverName + "</#85FF00> kieltäytyi " + req.type().elative + "si.",
                    "<#85FF00>" + receiverName + "</#85FF00> declined your " + req.type().englishLabel + ".")));
            platform.playRequestDenied(req.sender());
        }
    }

    public void onPlayerQuit(UUID uuid) {
        if (uuid == null) return;
        TpaRequest outgoing = outgoingBySender.remove(uuid);
        if (outgoing != null) {
            latestSenderByReceiver.remove(outgoing.receiver(), uuid);
        }
        latestSenderByReceiver.remove(uuid);
        outgoingBySender.entrySet().removeIf(e -> e.getValue().receiver().equals(uuid));
    }

    public void clearAll() {
        outgoingBySender.clear();
        latestSenderByReceiver.clear();
    }
}
