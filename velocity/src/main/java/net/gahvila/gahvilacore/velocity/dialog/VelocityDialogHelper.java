package net.gahvila.gahvilacore.velocity.dialog;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.protocol.chat.clickevent.RunCommandClickEvent;
import com.github.retrooper.packetevents.protocol.dialog.CommonDialogData;
import com.github.retrooper.packetevents.protocol.dialog.Dialog;
import com.github.retrooper.packetevents.protocol.dialog.DialogAction;
import com.github.retrooper.packetevents.protocol.dialog.MultiActionDialog;
import com.github.retrooper.packetevents.protocol.dialog.action.DynamicCustomAction;
import com.github.retrooper.packetevents.protocol.dialog.action.StaticAction;
import com.github.retrooper.packetevents.protocol.dialog.body.DialogBody;
import com.github.retrooper.packetevents.protocol.dialog.body.PlainMessage;
import com.github.retrooper.packetevents.protocol.dialog.body.PlainMessageDialogBody;
import com.github.retrooper.packetevents.protocol.dialog.button.ActionButton;
import com.github.retrooper.packetevents.protocol.dialog.button.CommonButtonData;
import com.github.retrooper.packetevents.protocol.sound.Sound;
import com.github.retrooper.packetevents.protocol.sound.SoundCategory;
import com.github.retrooper.packetevents.resources.ResourceLocation;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerClearDialog;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerShowDialog;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntitySoundEffect;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSoundEffect;
import com.velocitypowered.api.proxy.Player;
import net.gahvila.gahvilacore.velocity.music.emitter.VelocityPacketSoundEmitter;
import net.gahvila.gahvilacore.velocity.tracker.PlayerPositionTracker;
import net.kyori.adventure.text.Component;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Helper utilities for building and sending Minecraft Dialog screens and UI
 * click sounds
 * directly from Velocity via PacketEvents.
 */
public final class VelocityDialogHelper {

    public static final String NAMESPACE = "gahvila";
    public static final int DEFAULT_BODY_WIDTH = 280;

    private VelocityDialogHelper() {
    }

    public static void sendDialog(Player player, Dialog dialog) {
        if (player == null || !player.isActive() || dialog == null) {
            return;
        }
        try {
            if (PacketEvents.getAPI().getPlayerManager().getConnectionState(player) != ConnectionState.PLAY) {
                return;
            }
            WrapperPlayServerShowDialog packet = new WrapperPlayServerShowDialog(dialog);
            packet.setServerVersion(ServerVersion.V_26_3);
            PacketEvents.getAPI().getPlayerManager().sendPacket(player, packet);
        } catch (Exception ignored) {
        }
    }

    public static void closeDialog(Player player) {
        if (player == null || !player.isActive()) {
            return;
        }
        try {
            if (PacketEvents.getAPI().getPlayerManager().getConnectionState(player) != ConnectionState.PLAY) {
                return;
            }
            WrapperPlayServerClearDialog clearPacket = new WrapperPlayServerClearDialog();
            clearPacket.setServerVersion(ServerVersion.V_26_3);
            PacketEvents.getAPI().getPlayerManager().sendPacket(player, clearPacket);
        } catch (Exception ignored) {
        }
    }

    public static DialogBody plainBody(Component contents) {
        return plainBody(contents, DEFAULT_BODY_WIDTH);
    }

    public static DialogBody plainBody(Component contents, int width) {
        return new PlainMessageDialogBody(
                new PlainMessage(contents != null ? contents : Component.empty(), width));
    }

    public static ActionButton customButton(Component label, Component tooltip, int width, String key) {
        CommonButtonData buttonData = new CommonButtonData(
                label != null ? label : Component.empty(),
                tooltip != null ? tooltip : Component.empty(),
                width);
        DynamicCustomAction action = new DynamicCustomAction(new ResourceLocation(NAMESPACE, key), null);
        return new ActionButton(buttonData, action);
    }

    public static ActionButton commandButton(Component label, Component tooltip, int width, String command) {
        CommonButtonData buttonData = new CommonButtonData(
                label != null ? label : Component.empty(),
                tooltip != null ? tooltip : Component.empty(),
                width);
        String clean = command != null ? command.trim() : "";
        while (clean.startsWith("/")) {
            clean = clean.substring(1).trim();
        }
        StaticAction action = new StaticAction(new RunCommandClickEvent(clean));
        return new ActionButton(buttonData, action);
    }

    public static ActionButton closeButton(Component label) {
        return customButton(label, Component.empty(), 150, "dialog/close");
    }

    public static MultiActionDialog multiAction(
            Component title,
            List<DialogBody> bodies,
            List<ActionButton> buttons,
            ActionButton exitButton,
            int columns) {
        CommonDialogData commonData = new CommonDialogData(
                title != null ? title : Component.empty(),
                Component.empty(),
                true,
                false,
                DialogAction.NONE,
                bodies != null ? bodies : Collections.emptyList(),
                Collections.emptyList());
        return new MultiActionDialog(
                commonData,
                buttons != null ? buttons : Collections.emptyList(),
                exitButton,
                columns);
    }

    public static void playUiClick(Player player, PlayerPositionTracker positionTracker, float pitch) {
        playUiClick(player, positionTracker, 1.0f, pitch);
    }

    public static void playUiClick(Player player, PlayerPositionTracker positionTracker, float volume, float pitch) {
        if (player == null || !player.isActive() || positionTracker == null || volume <= 0.0f) {
            return;
        }
        try {
            if (PacketEvents.getAPI().getPlayerManager().getConnectionState(player) != ConnectionState.PLAY) {
                return;
            }
            if (!positionTracker.isReady(player.getUniqueId())) {
                return;
            }
            Sound clickSound = VelocityPacketSoundEmitter.getCachedSound("minecraft:ui.button.click");
            if (clickSound == null) {
                return;
            }
            long seed = ThreadLocalRandom.current().nextLong();
            Integer entityId = positionTracker.getEntityId(player.getUniqueId());
            if (entityId != null) {
                WrapperPlayServerEntitySoundEffect entityPacket = new WrapperPlayServerEntitySoundEffect(
                        clickSound,
                        SoundCategory.MASTER,
                        entityId,
                        volume,
                        pitch,
                        seed);
                PacketEvents.getAPI().getPlayerManager().sendPacket(player, entityPacket);
                return;
            }
            PlayerPositionTracker.TrackedPosition pos = positionTracker.getPosition(player.getUniqueId());
            if (pos == null) {
                return;
            }
            double eyeHeight = positionTracker.getEyeHeight(player.getUniqueId());
            WrapperPlayServerSoundEffect packet = new WrapperPlayServerSoundEffect(
                    clickSound,
                    SoundCategory.MASTER,
                    new Vector3d(pos.x(), pos.y() + eyeHeight, pos.z()),
                    volume,
                    pitch,
                    seed);
            PacketEvents.getAPI().getPlayerManager().sendPacket(player, packet);
        } catch (Exception ignored) {
        }
    }
}
