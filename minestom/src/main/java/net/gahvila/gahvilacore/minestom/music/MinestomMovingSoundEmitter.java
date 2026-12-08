package net.gahvila.gahvilacore.minestom.music;

import net.gahvila.gahvilacore.music.engine.player.AudioListener;
import net.gahvila.gahvilacore.music.engine.player.SoundCategory;
import net.gahvila.gahvilacore.music.engine.player.emitter.SoundEmitter;
import net.gahvila.gahvilacore.music.teto.TetoSpeechOptions;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.SendablePacket;
import org.jetbrains.annotations.Nullable;

import java.util.function.Supplier;

/**
 * Live-moving 3D positional {@link SoundEmitter} mirroring {@link MinestomStaticSoundEmitter}'s
 * OpenAL distance attenuation and directional projection, updated dynamically per note from a
 * moving entity's live position supplier.
 */
public class MinestomMovingSoundEmitter extends SoundEmitter {

    private final Supplier<@Nullable Instance> instanceSupplier;
    private final Supplier<Pos> posSupplier;
    private final int maxRange;
    private final MinestomSoundDispatch.BatchSession batchSession = new MinestomSoundDispatch.BatchSession();

    public MinestomMovingSoundEmitter(
            Supplier<@Nullable Instance> instanceSupplier,
            Supplier<Pos> posSupplier,
            int maxRange
    ) {
        this.instanceSupplier = instanceSupplier;
        this.posSupplier = posSupplier;
        this.maxRange = Math.max(1, maxRange);
    }

    @Override
    public void playSound(
            AudioListener listener,
            String soundName,
            SoundCategory category,
            float volume,
            float pitch,
            float panning
    ) {
        playSound(listener, soundName, category, volume, pitch, panning, null);
    }

    @Override
    public void beginTickBatch() {
        batchSession.begin();
    }

    @Override
    public void endTickBatch() {
        batchSession.end();
    }

    @Override
    public void playSound(
            AudioListener listener,
            String soundName,
            SoundCategory category,
            float volume,
            float pitch,
            float panning,
            @Nullable Long seed
    ) {
        if (listener == null || soundName == null || soundName.isBlank() || volume <= 1.0e-4f) {
            return;
        }
        MinestomSoundDispatch.ListenerSnapshot snap = batchSession.resolveListener(listener.uuid());
        if (!snap.isOnline() || snap.pos() == null) {
            return;
        }
        Instance emitterInstance = instanceSupplier.get();
        Instance playerInstance = snap.instance();
        if (emitterInstance == null || playerInstance != emitterInstance) {
            return;
        }
        Pos sourcePos = posSupplier.get();
        if (sourcePos == null) {
            return;
        }
        Pos playerPos = snap.pos();
        double px = playerPos.x();
        double py = playerPos.y() + snap.eyeHeight();
        double pz = playerPos.z();

        double dx = sourcePos.x() - px;
        double dy = sourcePos.y() - py;
        double dz = sourcePos.z() - pz;
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (dist > maxRange) {
            return;
        }

        float linear = (float) (volume * Math.max(0.0, 1.0 - dist / (double) maxRange));
        if (linear <= 1.0e-4f) {
            return;
        }
        float clamped = Math.min(1.0f, Math.max(0.0f, linear));
        float targetGain = clamped * clamped;

        double emitX;
        double emitY;
        double emitZ;
        float sendVol;
        if (dist <= 0.1) {
            emitX = px;
            emitY = py;
            emitZ = pz;
            sendVol = targetGain;
        } else {
            double maxProj = 16.0 * Math.max(0.05, 1.0 - targetGain) * 0.9;
            double projDist = Math.min(dist, Math.max(0.5, maxProj));
            double invDist = 1.0 / dist;
            emitX = px + dx * invDist * projDist;
            emitY = py + dy * invDist * projDist;
            emitZ = pz + dz * invDist * projDist;
            double openAlAtten = Math.max(0.02, 1.0 - projDist / 16.0);
            sendVol = (float) Math.min(1.0, targetGain / openAlAtten);
        }

        Sound.Source source = category != null
                ? TetoSpeechOptions.toAdventureSource(category)
                : Sound.Source.NEUTRAL;
        SendablePacket packet = MinestomSoundDispatch.createPositionalSoundPacket(
                soundName, source, emitX, emitY, emitZ, sendVol, pitch, seed
        );
        batchSession.enqueueOrSend(snap.player(), packet);
    }

    @Override
    public boolean supportsBlanketStop() {
        return false;
    }

    @Override
    public void stopSound(AudioListener listener, String soundName, SoundCategory category) {
        if (listener == null || soundName == null || soundName.isBlank()) {
            return;
        }
        MinestomSoundDispatch.ListenerSnapshot snap = batchSession.resolveListener(listener.uuid());
        if (!snap.isOnline()) {
            return;
        }
        Sound.Source source = category != null
                ? TetoSpeechOptions.toAdventureSource(category)
                : null;
        SendablePacket packet = MinestomSoundDispatch.createStopSoundPacket(soundName, source);
        batchSession.enqueueOrSend(snap.player(), packet);
    }
}
