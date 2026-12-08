package net.gahvila.gahvilacore.actionbar;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

/**
 * Binary plugin-message protocol for {@code gahvila:actionbar}.
 */
public final class ActionBarChannelProtocol {

    public static final byte OP_SET = 1;
    public static final byte OP_CLEAR = 2;
    public static final byte OP_CLEAR_ALL_BACKEND = 3;
    public static final byte OP_PROXY_HELLO = 4;

    private static final MiniMessage MM = MiniMessage.miniMessage();

    private ActionBarChannelProtocol() {
    }

    public record DecodedMessage(
            byte opcode,
            @Nullable String channelId,
            ActionBarPriority priority,
            long durationMs,
            boolean exclusive,
            @Nullable Component content
    ) {
    }

    public static byte[] encodeSet(
            String channelId,
            ActionBarPriority priority,
            long durationMs,
            boolean exclusive,
            Component content
    ) {
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream(96);
             DataOutputStream out = new DataOutputStream(baos)) {
            out.writeByte(OP_SET);
            out.writeUTF(channelId != null ? channelId : "default");
            out.writeByte((priority != null ? priority : ActionBarPriority.NORMAL).ordinal());
            out.writeLong(durationMs);
            out.writeBoolean(exclusive);
            out.writeUTF(MM.serialize(content != null ? content : Component.empty()));
            return baos.toByteArray();
        } catch (IOException e) {
            return new byte[0];
        }
    }

    public static byte[] encodeClear(String channelId) {
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream(32);
             DataOutputStream out = new DataOutputStream(baos)) {
            out.writeByte(OP_CLEAR);
            out.writeUTF(channelId != null ? channelId : "");
            return baos.toByteArray();
        } catch (IOException e) {
            return new byte[0];
        }
    }

    public static byte[] encodeClearAllBackend() {
        return new byte[]{OP_CLEAR_ALL_BACKEND};
    }

    public static byte[] encodeProxyHello() {
        return new byte[]{OP_PROXY_HELLO};
    }

    public static @Nullable DecodedMessage decode(byte @Nullable [] data) {
        if (data == null || data.length < 1) {
            return null;
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            byte op = in.readByte();
            return switch (op) {
                case OP_SET -> {
                    String channelId = in.readUTF();
                    int ord = in.readUnsignedByte();
                    long durationMs = in.readLong();
                    boolean exclusive = in.readBoolean();
                    String mm = in.readUTF();
                    yield new DecodedMessage(
                            op,
                            channelId,
                            ActionBarPriority.fromOrdinal(ord),
                            durationMs,
                            exclusive,
                            MM.deserialize(mm)
                    );
                }
                case OP_CLEAR -> new DecodedMessage(
                        op,
                        in.readUTF(),
                        ActionBarPriority.NORMAL,
                        0L,
                        false,
                        null
                );
                case OP_CLEAR_ALL_BACKEND, OP_PROXY_HELLO -> new DecodedMessage(
                        op,
                        null,
                        ActionBarPriority.NORMAL,
                        0L,
                        false,
                        null
                );
                default -> null;
            };
        } catch (Exception ignored) {
            return null;
        }
    }
}
