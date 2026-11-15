package net.gahvila.gahvilacore.velocity.music.emitter;

import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.sound.SoundCategory;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;

/**
 * PacketEvents serverbound STOP_SOUND packet wrapper.
 * Lazily serializes payload fields during PacketWrapper#write() when Netty ByteBuf is allocated.
 */
public class WrapperPlayServerStopSound extends PacketWrapper<WrapperPlayServerStopSound> {

    private final byte flags;
    private final SoundCategory category;
    private final String sound;

    public WrapperPlayServerStopSound(byte flags, SoundCategory category, String sound) {
        super(PacketType.Play.Server.STOP_SOUND);
        this.flags = flags;
        this.category = category;
        this.sound = sound;
    }

    @Override
    public void write() {
        writeByte(flags);
        if ((flags & 0x01) != 0 && category != null) {
            writeVarInt(category.ordinal());
        }
        if ((flags & 0x02) != 0 && sound != null && !sound.isBlank()) {
            writeString(sound);
        }
    }
}

