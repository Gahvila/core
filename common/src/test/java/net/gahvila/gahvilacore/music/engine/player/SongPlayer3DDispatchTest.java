package net.gahvila.gahvilacore.music.engine.player;

import net.gahvila.gahvilacore.music.engine.audio.AudioMath;
import net.gahvila.gahvilacore.music.engine.gmus.*;
import net.gahvila.gahvilacore.music.engine.model.Song;
import net.gahvila.gahvilacore.music.engine.model.SongMetadata;
import net.gahvila.gahvilacore.music.engine.player.emitter.SoundEmitter;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class SongPlayer3DDispatchTest {

    private record RecordedCall(
            boolean is3D,
            String sound,
            float volume,
            float pitch,
            float panning,
            @Nullable SpatialPosition3D pos3D,
            float referenceYawDeg,
            @Nullable Long seed
    ) {}

    @Test
    void defaultSoundEmitterPlaySound3DFallsBackToLegacy1DPan() {
        List<RecordedCall> calls = new CopyOnWriteArrayList<>();
        SoundEmitter legacyEmitter = new SoundEmitter() {
            @Override
            public void playSound(AudioListener listener, String sound, SoundCategory category, float volume, float pitch, float panning) {
                calls.add(new RecordedCall(false, sound, volume, pitch, panning, null, 0.0f, null));
            }

            @Override
            public void playSound(AudioListener listener, String sound, SoundCategory category, float volume, float pitch, float panning, @Nullable Long seed) {
                calls.add(new RecordedCall(false, sound, volume, pitch, panning, null, 0.0f, seed));
            }
        };

        AudioListener listener = new AudioListener(1, UUID.randomUUID());
        legacyEmitter.playSound3D(listener, "minecraft:block.note_block.harp", SoundCategory.RECORDS,
                0.8f, 1.0f, new SpatialPosition3D(90.0f, 0.0f, 2.0f, false), 180.0f, 42L);
        legacyEmitter.playSound3D(listener, "minecraft:block.note_block.harp", SoundCategory.RECORDS,
                0.8f, 1.0f, new SpatialPosition3D(-90.0f, 0.0f, 2.0f, true), 180.0f, 99L);

        assertEquals(2, calls.size());
        assertEquals(200.0f, calls.get(0).panning(), 1e-4f);
        assertEquals(42L, calls.get(0).seed());
        assertEquals(0.0f, calls.get(1).panning(), 1e-4f);
        assertEquals(99L, calls.get(1).seed());
    }

    @Test
    void songPlayerDispatches3DTrackInheritNoteOverrideAndWorldLockedReferenceYaw() throws InterruptedException {
        List<RecordedCall> calls = new CopyOnWriteArrayList<>();
        CountDownLatch latch = new CountDownLatch(3);
        AtomicReference<Float> liveYaw = new AtomicReference<>(90.0f);

        SoundEmitter recordingEmitter = new SoundEmitter() {
            @Override
            public void playSound(AudioListener listener, String sound, SoundCategory category, float volume, float pitch, float panning) {
                playSound(listener, sound, category, volume, pitch, panning, null);
            }

            @Override
            public void playSound(AudioListener listener, String sound, SoundCategory category, float volume, float pitch, float panning, @Nullable Long seed) {
                calls.add(new RecordedCall(false, sound, volume, pitch, panning, null, 0.0f, seed));
                latch.countDown();
            }

            @Override
            public void playSound3D(AudioListener listener, String sound, SoundCategory category, float volume, float pitch, @Nullable SpatialPosition3D pos3D, float referenceYawDeg, @Nullable Long seed) {
                calls.add(new RecordedCall(true, sound, volume, pitch, 100.0f, pos3D, referenceYawDeg, seed));
                latch.countDown();
            }

            @Override
            public @Nullable Float getListenerYaw(AudioListener listener) {
                return liveYaw.get();
            }
        };

        GmusInstrument harp = new GmusInstrument(
                0, "Harp", "minecraft:block.note_block.harp", "minecraft:block.note_block.harp",
                45, 0, 0, GmusRole.MELODY, 0, 0, 0.0f, 150, 0, 48, 105
        );
        SpatialPosition3D trackPos = new SpatialPosition3D(45.0f, 30.0f, 2.0f, true);
        SpatialPosition3D noteOverridePos = new SpatialPosition3D(-120.0f, 60.0f, 8.0f, false);

        GmusTrack track3D = new GmusTrack(0, "3D Track", GmusRole.MELODY, 0.5f, 0, 0, 0, false, false, trackPos);
        GmusTrack trackLegacy = new GmusTrack(1, "Legacy Track", GmusRole.BASS, 0.5f, -50, 0, 0, false, false, null);

        GmusNoteEvent noteInheritTrack3D = new GmusNoteEvent(
                0L, 0L, 0L, 0, 0, 45, 0, 100, GmusNoteEvent.INHERIT_TRACK_PAN,
                GmusArticulation.NORMAL, 0, 11L, null
        );
        GmusNoteEvent noteOverride3D = new GmusNoteEvent(
                10_000L, 10_000L, 0L, 0, 0, 47, 0, 100, GmusNoteEvent.INHERIT_TRACK_PAN,
                GmusArticulation.NORMAL, 0, 22L, noteOverridePos
        );
        GmusNoteEvent noteLegacy1D = new GmusNoteEvent(
                20_000L, 20_000L, 0L, 1, 0, 48, 0, 100, GmusNoteEvent.INHERIT_TRACK_PAN,
                GmusArticulation.NORMAL, 0, 33L, null
        );

        GmusTimelineData timeline = new GmusTimelineData(
                500_000L, 120.0f, 0.0f, true, false, true,
                4, 4, 0L, 0L, 0L, 0L,
                List.of(), List.of(harp), List.of(track3D, trackLegacy),
                List.of(noteInheritTrack3D, noteOverride3D, noteLegacy1D),
                List.of(), List.of(), List.of()
        );
        Song song = Song.fromTimeline(new SongMetadata().setTitle("3D Dispatch Test"), true, false, timeline);

        UUID listenerId = UUID.randomUUID();
        SongPlayer player = new SongPlayer.Builder()
                .soundEmitter(recordingEmitter)
                .volume(100)
                .build();
        try {
            player.addListener(new AudioListener(7, listenerId, 1.0f));
            assertEquals(90.0f, player.getListenerReferenceYaw(listenerId));

            // Start song while listener faces 90 deg, then rotate live yaw to 215 deg
            liveYaw.set(90.0f);
            player.playSong(song);
            liveYaw.set(215.0f);

            assertTrue(latch.await(3, TimeUnit.SECONDS), "Expected all 3 notes to dispatch");

            assertEquals(3, calls.size());

            // 1. Inherited world-locked track 3D position uses captured referenceYaw = 90 deg and 3D compensation
            RecordedCall c0 = calls.get(0);
            assertTrue(c0.is3D());
            assertEquals(trackPos, c0.pos3D());
            assertEquals(90.0f, c0.referenceYawDeg(), 1e-4f);
            assertEquals(AudioMath.compensate3DVolume(0.5f, 2.0f), c0.volume(), 1e-4f);
            assertEquals(11L, c0.seed());

            // 2. Per-note 3D override takes precedence over track 3D and uses distance 8.0 compensation
            RecordedCall c1 = calls.get(1);
            assertTrue(c1.is3D());
            assertEquals(noteOverridePos, c1.pos3D());
            assertEquals(AudioMath.compensate3DVolume(0.5f, 8.0f), c1.volume(), 1e-4f);
            assertEquals(22L, c1.seed());

            // 3. Legacy track + note takes exact legacy 1D pan path
            RecordedCall c2 = calls.get(2);
            assertFalse(c2.is3D());
            assertEquals(50.0f, c2.panning(), 1e-4f);
            assertEquals(AudioMath.compensateStereoPanVolume(0.5f, 50.0f), c2.volume(), 1e-4f);
            assertEquals(33L, c2.seed());

            // Stop clears captured reference yaws
            player.stop();
            assertNull(player.getListenerReferenceYaw(listenerId));
        } finally {
            player.stop();
        }
    }
}
