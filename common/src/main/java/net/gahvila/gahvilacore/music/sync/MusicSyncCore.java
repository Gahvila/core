package net.gahvila.gahvilacore.music.sync;

import net.gahvila.gahvilacore.music.engine.audio.InstrumentsPack;
import net.gahvila.gahvilacore.network.ChannelConstants;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

/**
 * Platform-agnostic core for synchronized proxy music metadata, beat envelopes,
 * extended 88-key InstrumentsPack status, and external mute sources over {@code gahvila:music_sync}.
 */
public class MusicSyncCore {

    public static final String MUSIC_SYNC_CHANNEL = ChannelConstants.MUSIC_SYNC_CHANNEL;
    private static final MusicSyncState IDLE_STATE = new MusicSyncState();

    private final Map<UUID, MusicSyncState> states = new ConcurrentHashMap<>();
    private final Map<UUID, Set<String>> externalMuteSources = new ConcurrentHashMap<>();
    private final BiConsumer<UUID, byte[]> pluginMessageSender;
    private final @Nullable Logger logger;

    public MusicSyncCore(BiConsumer<UUID, byte[]> pluginMessageSender, @Nullable Logger logger) {
        this.pluginMessageSender = pluginMessageSender;
        this.logger = logger;
    }

    public void handleIncomingMessage(byte[] message) {
        if (message == null || message.length == 0) {
            return;
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(message))) {
            String type = in.readUTF();
            long mostSig = in.readLong();
            long leastSig = in.readLong();
            UUID uuid = new UUID(mostSig, leastSig);

            if ("pack_status".equals(type)) {
                boolean active = in.readBoolean();
                InstrumentsPack.setPackActive(uuid, active);
                if (logger != null) {
                    logger.info("Synced InstrumentsPack active={} for {} from proxy.", active, uuid);
                }
                return;
            }

            MusicSyncState state = states.computeIfAbsent(uuid, k -> new MusicSyncState());
            state.touch();

            if ("state".equals(type)) {
                boolean playing = in.readBoolean();
                float tempo = in.readFloat();
                String title = in.readUTF();
                boolean speakerActive = in.available() > 0 && in.readBoolean();
                state.setPlaying(playing);
                state.setSpeakerActive(playing && speakerActive);
                state.setTempo(tempo > 0.0f ? Math.max(10.0f, Math.min(28.0f, tempo)) : 18.0f);
                state.setSongTitle(title);
                if (!playing) {
                    state.setEnergy(0.0f);
                    state.setBassKick(false);
                    state.setHighAccent(false);
                    state.clearSpectrumBands();
                }
            } else if ("beat".equals(type)) {
                if (isExternalMusicMuted(uuid)) {
                    return;
                }
                float tempo = in.readFloat();
                float energy = in.readFloat();
                boolean bass = in.readBoolean();
                boolean treble = in.readBoolean();
                float pitch = in.readFloat();
                long now = System.currentTimeMillis();

                state.setPlaying(true);
                if (in.available() > 0) {
                    state.setSpeakerActive(in.readBoolean());
                }
                if (in.available() >= MusicSyncState.SPECTRUM_BANDS) {
                    for (int i = 0; i < MusicSyncState.SPECTRUM_BANDS; i++) {
                        float bandVal = in.readUnsignedByte() / 255.0f;
                        state.mergeSpectrumBand(i, bandVal);
                    }
                } else {
                    float[] synth = new float[MusicSyncState.SPECTRUM_BANDS];
                    MusicSpectrumMath.synthesizeFallbackBands(synth, energy, pitch, bass, treble);
                    for (int i = 0; i < MusicSyncState.SPECTRUM_BANDS; i++) {
                        state.mergeSpectrumBand(i, synth[i]);
                    }
                }
                state.setTempo(tempo > 0.0f ? Math.max(10.0f, Math.min(28.0f, tempo)) : 18.0f);
                state.setEnergy(Math.max(state.getEnergy(), energy));
                if (bass) {
                    state.setBassKick(true);
                    state.markBassKick(now);
                }
                if (treble) {
                    state.setHighAccent(true);
                    state.markHighAccent(now);
                }
                state.setAvgPitch(pitch);
            }
        } catch (IOException ignored) {
        }
    }

    public void onPlayerQuit(UUID uuid) {
        if (uuid == null) return;
        InstrumentsPack.setPackActive(uuid, false);
        states.remove(uuid);
        externalMuteSources.remove(uuid);
    }

    public void queryPackStatus(UUID uuid) {
        if (uuid == null || pluginMessageSender == null) return;
        byte[] payload = buildQueryPackStatusPayload(uuid);
        if (payload != null) {
            pluginMessageSender.accept(uuid, payload);
        }
    }

    public void tick(Predicate<UUID> isOnline) {
        if (states.isEmpty()) return;

        long now = System.currentTimeMillis();
        states.entrySet().removeIf(entry -> {
            UUID uuid = entry.getKey();
            if (isOnline != null && !isOnline.test(uuid)) {
                return true;
            }
            return (now - entry.getValue().getLastUpdateMillis() > 60_000L);
        });

        for (MusicSyncState state : states.values()) {
            if (state.isPlaying()) {
                float currentEnergy = state.getEnergy();
                if (currentEnergy > 0.005f) {
                    state.setEnergy(currentEnergy * 0.91f);
                } else {
                    state.setEnergy(0.0f);
                }
                state.decaySpectrumBands();

                long timeSinceLastBeat = now - state.getLastUpdateMillis();
                if (timeSinceLastBeat > 8_000L) {
                    state.setPlaying(false);
                    state.setSpeakerActive(false);
                    state.setEnergy(0.0f);
                    state.clearSpectrumBands();
                } else if (timeSinceLastBeat > 700L) {
                    state.setTempo(state.getTempo() * 0.95f + 14.0f * 0.05f);
                }
            } else {
                state.setSpeakerActive(false);
                state.setEnergy(0.0f);
                state.clearSpectrumBands();
            }
            state.setBassKick(false);
            state.setHighAccent(false);
        }
    }

    public MusicSyncState getSyncState(UUID uuid) {
        if (uuid == null) return IDLE_STATE;
        MusicSyncState state = states.get(uuid);
        return state != null ? state : IDLE_STATE;
    }

    public void setExternalMusicMute(UUID uuid, String source, boolean muted) {
        if (uuid == null || source == null || source.isBlank()) return;
        if (muted) {
            externalMuteSources.computeIfAbsent(uuid, k -> ConcurrentHashMap.newKeySet()).add(source);
        } else {
            externalMuteSources.computeIfPresent(uuid, (k, set) -> {
                set.remove(source);
                return set.isEmpty() ? null : set;
            });
        }
        sendExternalMuteToProxy(uuid, isExternalMusicMuted(uuid));
    }

    public boolean isExternalMusicMuted(UUID uuid) {
        if (uuid == null) return false;
        Set<String> sources = externalMuteSources.get(uuid);
        return sources != null && !sources.isEmpty();
    }

    public void clearAll() {
        states.clear();
        externalMuteSources.clear();
    }

    private void sendExternalMuteToProxy(UUID uuid, boolean muted) {
        if (pluginMessageSender == null) return;
        byte[] payload = buildExternalMutePayload(uuid, muted);
        if (payload != null) {
            pluginMessageSender.accept(uuid, payload);
        }
    }

    public static byte[] buildQueryPackStatusPayload(UUID uuid) {
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream(32);
             DataOutputStream out = new DataOutputStream(baos)) {
            out.writeUTF("query_pack_status");
            out.writeLong(uuid.getMostSignificantBits());
            out.writeLong(uuid.getLeastSignificantBits());
            return baos.toByteArray();
        } catch (IOException e) {
            return null;
        }
    }

    public static byte[] buildExternalMutePayload(UUID uuid, boolean muted) {
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream(32);
             DataOutputStream out = new DataOutputStream(baos)) {
            out.writeUTF("external_mute");
            out.writeLong(uuid.getMostSignificantBits());
            out.writeLong(uuid.getLeastSignificantBits());
            out.writeBoolean(muted);
            return baos.toByteArray();
        } catch (IOException e) {
            return null;
        }
    }
}
