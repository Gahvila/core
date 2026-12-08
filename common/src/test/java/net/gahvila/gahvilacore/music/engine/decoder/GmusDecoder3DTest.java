package net.gahvila.gahvilacore.music.engine.decoder;

import net.gahvila.gahvilacore.music.engine.gmus.*;
import net.gahvila.gahvilacore.music.engine.model.Song;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class GmusDecoder3DTest {

    private static void writeStr16(ByteArrayOutputStream out, String s) {
        byte[] utf8 = (s == null ? "" : s).getBytes(StandardCharsets.UTF_8);
        ByteBuffer b = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) utf8.length);
        out.writeBytes(b.array());
        out.writeBytes(utf8);
    }

    private static byte[] gzip(byte[] raw) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (GZIPOutputStream gos = new GZIPOutputStream(baos)) {
            gos.write(raw);
        }
        return baos.toByteArray();
    }

    private static byte[] buildBinarySong(
            int headerFlags,
            boolean track0Has3D,
            boolean track0WorldLocked,
            short tAz10,
            short tEl10,
            int tDistCm,
            boolean note0HasSeed,
            long note0Seed,
            boolean note0Has3D,
            boolean note0WorldLocked,
            short n0Az10,
            short n0El10,
            int n0DistCm,
            boolean includeAlbum
    ) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[]{'G', 'M', 'U', 'S'});

        ByteBuffer hdr = ByteBuffer.allocate(56).order(ByteOrder.LITTLE_ENDIAN);
        hdr.putShort((short) GmusDecoder.FORMAT_VERSION);
        hdr.putShort((short) headerFlags);
        hdr.putLong(2_000_000L); // durationUs
        hdr.putFloat(120.0f);    // nominalBpm
        hdr.putFloat(0.0f);      // replayGainDb
        hdr.put((byte) 4);       // timeSigNum
        hdr.put((byte) 4);       // timeSigDen
        hdr.put((byte) 0);       // loopMaxCount
        hdr.put((byte) 0);       // reserved0
        hdr.putLong(0L);         // loopStartUs
        hdr.putLong(0L);         // loopEndUs
        hdr.putLong(0L);         // introEndUs
        hdr.putLong(0L);         // outroStartUs
        out.writeBytes(hdr.array());

        writeStr16(out, "Spatial Test");
        writeStr16(out, "Gahvila");
        writeStr16(out, "Orig");
        writeStr16(out, "Desc");
        writeStr16(out, "genre:electronic");

        // 1 Instrument
        out.writeBytes(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort((short) 1).array());
        writeStr16(out, "Harp");
        writeStr16(out, "minecraft:gmus.harp");
        writeStr16(out, "minecraft:block.note_block.harp");
        ByteBuffer inst = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN);
        inst.put((byte) 45);
        inst.putShort((short) 0);
        inst.put((byte) GmusInstrument.FLAG_HALF_OCTAVE_ZONES);
        inst.put((byte) GmusRole.MELODY.id());
        inst.put((byte) 8);
        inst.putShort((short) 0);
        inst.putFloat(0.0f);
        inst.put((byte) 180);
        inst.put((byte) 0);
        inst.put((byte) 48);
        inst.put((byte) 105);
        out.writeBytes(inst.array());

        // 2 Tracks (track 0 optionally 3D, track 1 always legacy 1D)
        out.writeBytes(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort((short) 2).array());
        writeStr16(out, "StageTrack");
        int t0Flags = 0;
        if (track0Has3D) {
            t0Flags |= GmusTrack.FLAG_HAS_3D_POSITION;
            if (track0WorldLocked) t0Flags |= GmusTrack.FLAG_3D_WORLD_LOCKED;
        }
        ByteBuffer t0 = ByteBuffer.allocate(9).order(ByteOrder.LITTLE_ENDIAN);
        t0.put((byte) GmusRole.MELODY.id());
        t0.putFloat(0.9f);
        t0.put((byte) 0);
        t0.put((byte) 0);
        t0.put((byte) 0);
        t0.put((byte) t0Flags);
        out.writeBytes(t0.array());
        if (track0Has3D) {
            ByteBuffer p3d = ByteBuffer.allocate(6).order(ByteOrder.LITTLE_ENDIAN);
            p3d.putShort(tAz10);
            p3d.putShort(tEl10);
            p3d.putShort((short) tDistCm);
            out.writeBytes(p3d.array());
        }

        writeStr16(out, "LegacyTrack");
        ByteBuffer t1 = ByteBuffer.allocate(9).order(ByteOrder.LITTLE_ENDIAN);
        t1.put((byte) GmusRole.BASS.id());
        t1.putFloat(1.0f);
        t1.put((byte) -40);
        t1.put((byte) 0);
        t1.put((byte) 0);
        t1.put((byte) 0);
        out.writeBytes(t1.array());

        // 0 Markers
        out.writeBytes(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(0).array());

        // 2 Notes: note 0 optionally has seed + 3D, note 1 has no 3D (inherits track 0)
        out.writeBytes(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(2).array());

        int n0Flags = 0;
        if (note0HasSeed) n0Flags |= GmusNoteEvent.FLAG_HAS_EXPLICIT_SEED;
        if (note0Has3D) {
            n0Flags |= GmusNoteEvent.FLAG_HAS_3D_POSITION;
            if (note0WorldLocked) n0Flags |= GmusNoteEvent.FLAG_3D_WORLD_LOCKED;
        }
        ByteBuffer n0 = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN);
        n0.putInt(100_000); // deltaUs
        n0.putInt(0);       // durationUs
        n0.putShort((short) 0); // track 0
        n0.putShort((short) 0); // inst 0
        n0.put((byte) 45);      // key
        n0.putShort((short) 0); // pitchCents
        n0.put((byte) 100);     // velocity
        n0.put((byte) GmusNoteEvent.INHERIT_TRACK_PAN);
        n0.put((byte) GmusArticulation.NORMAL.id());
        n0.put((byte) n0Flags);
        out.writeBytes(n0.array());
        if (note0HasSeed) {
            out.writeBytes(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(note0Seed).array());
        }
        if (note0Has3D) {
            ByteBuffer p3d = ByteBuffer.allocate(6).order(ByteOrder.LITTLE_ENDIAN);
            p3d.putShort(n0Az10);
            p3d.putShort(n0El10);
            p3d.putShort((short) n0DistCm);
            out.writeBytes(p3d.array());
        }

        // Note 1: plain note without 3D
        ByteBuffer n1 = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN);
        n1.putInt(250_000); // deltaUs -> 350_000us
        n1.putInt(0);
        n1.putShort((short) 0); // track 0
        n1.putShort((short) 0);
        n1.put((byte) 48);
        n1.putShort((short) 0);
        n1.put((byte) 95);
        n1.put((byte) GmusNoteEvent.INHERIT_TRACK_PAN);
        n1.put((byte) GmusArticulation.NORMAL.id());
        n1.put((byte) 0);
        out.writeBytes(n1.array());

        // 0 Controls
        out.writeBytes(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(0).array());

        if (includeAlbum) {
            // Trailing lyrics count = 0, then album string
            out.writeBytes(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(0).array());
            writeStr16(out, "3D Album");
        }

        return out.toByteArray();
    }

    @Test
    void decodesLegacyV1BinaryUnchanged() throws IOException {
        byte[] raw = buildBinarySong(
                GmusDecoder.HEADER_FLAG_STEREO | GmusDecoder.HEADER_FLAG_PAN_LAW_COMPENSATION,
                false, false, (short) 0, (short) 0, 0,
                false, 0L,
                false, false, (short) 0, (short) 0, 0,
                false
        );

        for (byte[] payload : new byte[][]{raw, gzip(raw)}) {
            Song song = GmusDecoder.decode(payload);
            assertTrue(song.isTimelineSong());
            assertFalse(song.has3DAudio());
            GmusTimelineData data = song.getTimelineData();
            assertNotNull(data);
            assertFalse(data.has3DAudio());
            assertEquals(2, data.tracks().size());
            assertNull(data.track(0).position3D());
            assertNull(data.track(1).position3D());
            assertEquals(-40, data.track(1).pan());
            assertEquals(2, data.notes().size());
            assertNull(data.notes().get(0).position3D());
            assertNull(data.notes().get(1).position3D());
        }
    }

    @Test
    void decodesBinary3DTrackAndNoteWithSeedAndTrailingMetadata() throws IOException {
        int flags = GmusDecoder.HEADER_FLAG_PAN_LAW_COMPENSATION
                | GmusDecoder.HEADER_FLAG_HAS_ALBUM
                | GmusDecoder.HEADER_FLAG_HAS_3D_AUDIO;
        byte[] raw = buildBinarySong(
                flags,
                true, true, (short) -455, (short) 300, 350,         // track 0: az=-45.5, el=30.0, dist=3.50, worldLocked=true
                true, 0x123456789ABCDEF0L,                          // note 0 explicit seed
                true, false, (short) 1350, (short) -600, 825,       // note 0: az=135.0, el=-60.0, dist=8.25, head-locked
                true
        );

        Song song = GmusDecoder.decode(gzip(raw));
        assertTrue(song.has3DAudio());
        assertTrue(song.isStereo());
        assertEquals("3D Album", song.getMetadata().getAlbum());

        GmusTimelineData data = song.getTimelineData();
        assertNotNull(data);

        // Track 0 has 3D world-locked position; Track 1 has no 3D position
        GmusTrack t0 = data.track(0);
        assertNotNull(t0);
        assertTrue(t0.has3DPosition());
        assertTrue(t0.is3DWorldLocked());
        assertEquals(-45.5f, t0.position3D().azimuthDeg(), 1e-3f);
        assertEquals(30.0f, t0.position3D().elevationDeg(), 1e-3f);
        assertEquals(3.50f, t0.position3D().distance(), 1e-3f);
        assertFalse(data.track(1).has3DPosition());

        // Note 0 has explicit seed + head-locked 3D override
        GmusNoteEvent n0 = data.notes().get(0);
        assertEquals(0x123456789ABCDEF0L, n0.seed());
        assertTrue(n0.has3DPosition());
        assertFalse(n0.is3DWorldLocked());
        assertNotEquals(0, n0.flags() & GmusNoteEvent.FLAG_HAS_3D_POSITION);
        assertEquals(0, n0.flags() & GmusNoteEvent.FLAG_3D_WORLD_LOCKED);
        assertEquals(135.0f, n0.position3D().azimuthDeg(), 1e-3f);
        assertEquals(-60.0f, n0.position3D().elevationDeg(), 1e-3f);
        assertEquals(8.25f, n0.position3D().distance(), 1e-3f);

        // Note 1 has no per-note 3D (inherits track 0 at playback time)
        GmusNoteEvent n1 = data.notes().get(1);
        assertFalse(n1.has3DPosition());
        assertNull(n1.position3D());
    }

    @Test
    void decodesBinary3DAutoDetectedWithoutHeaderFlag() {
        byte[] raw = buildBinarySong(
                GmusDecoder.HEADER_FLAG_PAN_LAW_COMPENSATION, // HEADER_FLAG_HAS_3D_AUDIO intentionally omitted
                false, false, (short) 0, (short) 0, 0,
                false, 0L,
                true, true, (short) 1800, (short) 900, 1500,
                false
        );

        Song song = GmusDecoder.decode(raw);
        assertTrue(song.has3DAudio());
        assertTrue(song.isStereo());
        GmusNoteEvent n0 = song.getTimelineData().notes().get(0);
        assertTrue(n0.has3DPosition());
        assertTrue(n0.is3DWorldLocked());
        assertEquals(180.0f, n0.position3D().azimuthDeg(), 1e-3f);
        assertEquals(90.0f, n0.position3D().elevationDeg(), 1e-3f);
        assertEquals(15.0f, n0.position3D().distance(), 1e-3f);
    }

    @Test
    void decodesJsonLegacyAnd3DFieldsWithDefaults() {
        String legacyJson = """
                {
                  "format": "gmus",
                  "version": 1,
                  "title": "Legacy JSON",
                  "instruments": [{"name": "Harp", "soundId": "minecraft:block.note_block.harp"}],
                  "tracks": [{"name": "Lead", "pan": -25}],
                  "notes": [{"timeUs": 0, "track": 0, "instrument": 0, "key": 45, "velocity": 100}]
                }
                """;
        Song legacy = GmusDecoder.decodeJson(legacyJson);
        assertFalse(legacy.has3DAudio());
        assertTrue(legacy.isStereo());
        assertNull(legacy.getTimelineData().track(0).position3D());
        assertNull(legacy.getTimelineData().notes().get(0).position3D());

        String spatialJson = """
                {
                  "format": "gmus",
                  "version": 1,
                  "title": "3D Stage JSON",
                  "instruments": [{"name": "Flute", "soundId": "minecraft:gmus.flute"}],
                  "tracks": [
                    {"name": "Choir", "elevation": 55.0, "world_locked": true},
                    {"name": "Plain", "pan": 0}
                  ],
                  "notes": [
                    {"timeUs": 0, "track": 0, "instrument": 0, "key": 57},
                    {"timeUs": 100000, "track": 0, "instrument": 0, "key": 60, "azimuth": -90.0},
                    {"timeUs": 200000, "track": 1, "instrument": 0, "key": 64, "distance": 9.5, "world_locked": true}
                  ]
                }
                """;
        Song spatial = GmusDecoder.decodeJson(spatialJson);
        assertTrue(spatial.has3DAudio());
        assertTrue(spatial.isStereo());

        GmusTimelineData data = spatial.getTimelineData();
        // Track 0 defaulted azimuth=0, distance=2.0, world_locked=true
        SpatialPosition3D t0Pos = data.track(0).position3D();
        assertNotNull(t0Pos);
        assertEquals(0.0f, t0Pos.azimuthDeg(), 1e-4f);
        assertEquals(55.0f, t0Pos.elevationDeg(), 1e-4f);
        assertEquals(2.0f, t0Pos.distance(), 1e-4f);
        assertTrue(t0Pos.worldLocked());
        assertNull(data.track(1).position3D());

        // Note 0 has no per-note 3D (inherits track 0 at playback)
        assertNull(data.notes().get(0).position3D());

        // Note 1 overrides with azimuth=-90, default elevation=0, distance=2.0, worldLocked=false
        SpatialPosition3D n1Pos = data.notes().get(1).position3D();
        assertNotNull(n1Pos);
        assertEquals(-90.0f, n1Pos.azimuthDeg(), 1e-4f);
        assertEquals(0.0f, n1Pos.elevationDeg(), 1e-4f);
        assertEquals(2.0f, n1Pos.distance(), 1e-4f);
        assertFalse(n1Pos.worldLocked());

        // Note 2 specifies distance=9.5, world_locked=true -> defaults azimuth=0, elevation=0
        SpatialPosition3D n2Pos = data.notes().get(2).position3D();
        assertNotNull(n2Pos);
        assertEquals(0.0f, n2Pos.azimuthDeg(), 1e-4f);
        assertEquals(0.0f, n2Pos.elevationDeg(), 1e-4f);
        assertEquals(9.5f, n2Pos.distance(), 1e-4f);
        assertTrue(n2Pos.worldLocked());
    }
}
