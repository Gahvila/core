package net.gahvila.gahvilacore.music.engine.decoder;

import net.gahvila.gahvilacore.music.engine.gmus.*;
import net.gahvila.gahvilacore.music.engine.model.Song;
import net.gahvila.gahvilacore.music.engine.model.SongMetadata;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.GZIPInputStream;

/**
 * Decoder for the Gahvila Music Format (.gmus v1 binary, gzip-compressed .gmus, and .gmus.json).
 */
public final class GmusDecoder {

    public static final int FORMAT_VERSION = 1;

    public static final int HEADER_FLAG_UNLISTED = 1 << 0;
    public static final int HEADER_FLAG_STEREO = 1 << 1;
    public static final int HEADER_FLAG_CHRISTMAS = 1 << 2;
    public static final int HEADER_FLAG_LOOP = 1 << 3;
    public static final int HEADER_FLAG_PAN_LAW_COMPENSATION = 1 << 4;
    public static final int HEADER_FLAG_HAS_LYRICS = 1 << 5;
    public static final int HEADER_FLAG_HAS_ALBUM = 1 << 6;
    public static final int HEADER_FLAG_HAS_TRACK_NUMBER = 1 << 7;
    public static final int HEADER_FLAG_HAS_COVER_ART = 1 << 8;
    public static final int HEADER_FLAG_HAS_3D_AUDIO = 1 << 9;

    private static final int MAX_DECOMPRESSED_BYTES = 64 * 1024 * 1024; // 64 MiB safety cap

    private GmusDecoder() {}

    public static boolean isGmusMagic(byte[] bytes) {
        return bytes != null && bytes.length >= 4
                && bytes[0] == 'G' && bytes[1] == 'M' && bytes[2] == 'U' && bytes[3] == 'S';
    }

    public static boolean isGzipMagic(byte[] bytes) {
        return bytes != null && bytes.length >= 2
                && (bytes[0] & 0xFF) == 0x1F && (bytes[1] & 0xFF) == 0x8B;
    }

    public static boolean isJsonObjectStart(byte[] bytes) {
        if (bytes == null || bytes.length < 2) {
            return false;
        }
        int i = 0;
        // Skip optional UTF-8 BOM
        if (bytes.length >= 3
                && (bytes[0] & 0xFF) == 0xEF
                && (bytes[1] & 0xFF) == 0xBB
                && (bytes[2] & 0xFF) == 0xBF) {
            i = 3;
        }
        while (i < bytes.length) {
            byte b = bytes[i++];
            if (b == ' ' || b == '\t' || b == '\r' || b == '\n') {
                continue;
            }
            return b == '{';
        }
        return false;
    }

    @NotNull
    public static Song decode(@NotNull File file) throws IOException {
        byte[] bytes = Files.readAllBytes(file.toPath());
        Song song = decode(bytes);
        song.getMetadata().setSourceFile(file);
        return song;
    }

    @NotNull
    public static Song decode(@NotNull InputStream stream) {
        try {
            return decode(stream.readAllBytes());
        } catch (IOException e) {
            throw new NbsDecodeException("Failed to read GMUS input stream", e);
        }
    }

    @NotNull
    public static Song decode(@NotNull byte[] bytes) {
        if (isGzipMagic(bytes)) {
            bytes = gunzip(bytes);
        }
        if (isGmusMagic(bytes)) {
            return decodeBinary(bytes);
        }
        if (isJsonObjectStart(bytes)) {
            return decodeJson(new String(bytes, StandardCharsets.UTF_8));
        }
        throw new NbsDecodeException("Data is neither binary GMUS nor GMUS JSON", 0);
    }

    @NotNull
    public static Song decodeBinary(@NotNull byte[] bytes) {
        if (bytes.length < 56 || !isGmusMagic(bytes)) {
            throw new NbsDecodeException("Invalid GMUS binary header", 0);
        }

        ByteBuffer buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        buf.position(4); // Skip "GMUS"

        int version = buf.getShort() & 0xFFFF;
        if (version != FORMAT_VERSION) {
            throw new NbsDecodeException("Unsupported GMUS format version: " + version, 4);
        }

        int headerFlags = buf.getShort() & 0xFFFF;
        boolean unlisted = (headerFlags & HEADER_FLAG_UNLISTED) != 0;
        boolean headerStereo = (headerFlags & HEADER_FLAG_STEREO) != 0;
        boolean christmas = (headerFlags & HEADER_FLAG_CHRISTMAS) != 0;
        boolean loop = (headerFlags & HEADER_FLAG_LOOP) != 0;
        boolean panLawCompensation = (headerFlags & HEADER_FLAG_PAN_LAW_COMPENSATION) != 0;
        boolean has3DAudio = (headerFlags & HEADER_FLAG_HAS_3D_AUDIO) != 0;

        long durationUs = buf.getLong();
        float nominalBpm = buf.getFloat();
        float replayGainDb = buf.getFloat();
        int timeSigNum = buf.get() & 0xFF;
        int timeSigDen = buf.get() & 0xFF;
        byte loopMaxCount = buf.get();
        buf.get(); // reserved0

        long loopStartUs = buf.getLong();
        long loopEndUs = buf.getLong();
        long introEndUs = buf.getLong();
        long outroStartUs = buf.getLong();

        String title = readStr16(buf);
        String author = readStr16(buf);
        String originalAuthor = readStr16(buf);
        String description = readStr16(buf);
        String tagsRaw = readStr16(buf);
        List<String> tags = parseTagString(tagsRaw);

        // Instruments
        int instCount = buf.getShort() & 0xFFFF;
        List<GmusInstrument> instruments = new ArrayList<>(instCount);
        for (int i = 0; i < instCount; i++) {
            String instName = readStr16(buf);
            String soundId = readStr16(buf);
            String fallbackSoundId = readStr16(buf);
            int baseKey = buf.get() & 0xFF;
            int tuningCents = buf.getShort();
            int flags = buf.get() & 0xFF;
            GmusRole role = GmusRole.fromId(buf.get() & 0xFF);
            int voicePoolSize = buf.get() & 0xFF;
            int attackOffsetMs = buf.getShort();
            float gainDb = buf.getFloat();
            int priority = buf.get() & 0xFF;
            int chokeGroup = buf.get() & 0xFF;
            int softVel = buf.get() & 0xFF;
            int hardVel = buf.get() & 0xFF;

            instruments.add(new GmusInstrument(
                    i, instName, soundId, fallbackSoundId, baseKey, tuningCents,
                    flags, role, voicePoolSize, attackOffsetMs, gainDb,
                    priority, chokeGroup, softVel, hardVel
            ));
        }

        // Tracks
        int trackCount = buf.getShort() & 0xFFFF;
        List<GmusTrack> tracks = new ArrayList<>(trackCount);
        boolean stereoDetected = headerStereo || has3DAudio;
        for (int i = 0; i < trackCount; i++) {
            String trackName = readStr16(buf);
            GmusRole role = GmusRole.fromId(buf.get() & 0xFF);
            float volume = buf.getFloat();
            int pan = buf.get(); // signed -100..+100
            if (pan != 0) stereoDetected = true;
            int priority = buf.get() & 0xFF;
            int chokeGroup = buf.get() & 0xFF;
            int tFlags = buf.get() & 0xFF;
            boolean muted = (tFlags & GmusTrack.FLAG_MUTED) != 0;
            boolean lowPriority = (tFlags & GmusTrack.FLAG_LOW_PRIORITY) != 0;
            SpatialPosition3D pos3D = null;
            if ((tFlags & GmusTrack.FLAG_HAS_3D_POSITION) != 0) {
                pos3D = readSpatialPosition3D(buf, (tFlags & GmusTrack.FLAG_3D_WORLD_LOCKED) != 0);
                has3DAudio = true;
                stereoDetected = true;
            }

            tracks.add(new GmusTrack(i, trackName, role, volume, pan, priority, chokeGroup, muted, lowPriority, pos3D));
        }

        // Beat / section markers
        int markerCount = buf.getInt();
        if (markerCount < 0 || markerCount > 5_000_000) {
            throw new NbsDecodeException("Invalid GMUS marker count: " + markerCount, buf.position());
        }
        List<GmusBeatMarker> markers = new ArrayList<>(markerCount);
        long maxObservedUs = 0L;
        for (int i = 0; i < markerCount; i++) {
            long timeUs = buf.getLong();
            float bpm = buf.getFloat();
            int beatType = buf.get() & 0xFF;
            String label = readStr16(buf);
            markers.add(new GmusBeatMarker(timeUs, bpm, beatType, label));
            if (timeUs > maxObservedUs) maxObservedUs = timeUs;
        }

        // Notes
        int noteCount = buf.getInt();
        if (noteCount < 0 || noteCount > 10_000_000) {
            throw new NbsDecodeException("Invalid GMUS note count: " + noteCount, buf.position());
        }
        List<GmusNoteEvent> notes = new ArrayList<>(noteCount);
        long currentTimeUs = 0L;
        for (int i = 0; i < noteCount; i++) {
            long deltaUs = Integer.toUnsignedLong(buf.getInt());
            currentTimeUs += deltaUs;
            long noteDurUs = Integer.toUnsignedLong(buf.getInt());
            int trackId = buf.getShort() & 0xFFFF;
            int instId = buf.getShort() & 0xFFFF;
            int key = buf.get() & 0xFF;
            int pitchCents = buf.getShort();
            int velocity = buf.get() & 0xFF;
            int pan = buf.get(); // signed -100..+100 or 127 = inherit
            if (pan != 0 && pan != GmusNoteEvent.INHERIT_TRACK_PAN) {
                stereoDetected = true;
            }
            GmusArticulation articulation = GmusArticulation.fromId(buf.get() & 0xFF);
            int noteFlags = buf.get() & 0xFF;
            Long seed = null;
            if ((noteFlags & GmusNoteEvent.FLAG_HAS_EXPLICIT_SEED) != 0) {
                seed = buf.getLong();
            }
            SpatialPosition3D pos3D = null;
            if ((noteFlags & GmusNoteEvent.FLAG_HAS_3D_POSITION) != 0) {
                pos3D = readSpatialPosition3D(buf, (noteFlags & GmusNoteEvent.FLAG_3D_WORLD_LOCKED) != 0);
                has3DAudio = true;
                stereoDetected = true;
            }

            long attackShiftUs = 0L;
            if (instId >= 0 && instId < instruments.size()) {
                attackShiftUs = instruments.get(instId).attackOffsetMs() * 1000L;
            }
            long triggerTimeUs = Math.max(0L, currentTimeUs - attackShiftUs);

            notes.add(new GmusNoteEvent(
                    triggerTimeUs, currentTimeUs, noteDurUs,
                    trackId, instId, key, pitchCents, velocity, pan,
                    articulation, noteFlags, seed, pos3D
            ));

            long noteEndUs = currentTimeUs + Math.max(noteDurUs, 500_000L);
            if (noteEndUs > maxObservedUs) maxObservedUs = noteEndUs;
        }

        // Control events
        List<GmusControlEvent> controls = new ArrayList<>();
        if (buf.remaining() >= 4) {
            int controlCount = buf.getInt();
            if (controlCount < 0 || controlCount > 1_000_000) {
                throw new NbsDecodeException("Invalid GMUS control count: " + controlCount, buf.position());
            }
            for (int i = 0; i < controlCount; i++) {
                long timeUs = buf.getLong();
                int action = buf.get() & 0xFF;
                int targetId = buf.getShort() & 0xFFFF;
                controls.add(new GmusControlEvent(timeUs, action, targetId));
                if (timeUs > maxObservedUs) maxObservedUs = timeUs;
            }
        }

        // Optional trailing synced lyrics section (backwards-compatible with older GMUS v1 files)
        List<GmusLyricLine> lyrics = new ArrayList<>();
        if (buf.remaining() >= 4) {
            int lyricCount = buf.getInt();
            if (lyricCount < 0 || lyricCount > 200_000) {
                throw new NbsDecodeException("Invalid GMUS lyric count: " + lyricCount, buf.position());
            }
            for (int i = 0; i < lyricCount; i++) {
                long timeUs = buf.getLong();
                long lyricDurUs = Integer.toUnsignedLong(buf.getInt());
                int lFlags = buf.get() & 0xFF;
                String speaker = readStr16(buf);
                String text = readStr16(buf);
                String translation = readStr16(buf);
                List<GmusLyricWord> words = List.of();
                if ((lFlags & GmusLyricLine.FLAG_HAS_WORDS) != 0) {
                    int wordCount = buf.getShort() & 0xFFFF;
                    List<GmusLyricWord> wordList = new ArrayList<>(wordCount);
                    for (int w = 0; w < wordCount; w++) {
                        long offsetUs = Integer.toUnsignedLong(buf.getInt());
                        long wordDurUs = Integer.toUnsignedLong(buf.getInt());
                        String wordText = readStr16(buf);
                        wordList.add(new GmusLyricWord(offsetUs, wordDurUs, wordText));
                    }
                    words = wordList;
                }
                lyrics.add(new GmusLyricLine(timeUs, lyricDurUs, lFlags, speaker, text, translation, words));
                long endUs = timeUs + lyricDurUs;
                if (endUs > maxObservedUs) maxObservedUs = endUs;
            }
        }

        // Optional trailing album metadata (backwards-compatible with older GMUS v1 files)
        String album = "";
        if ((headerFlags & HEADER_FLAG_HAS_ALBUM) != 0 && buf.remaining() >= 2) {
            album = readStr16(buf);
        }

        // Optional trailing album track number (backwards-compatible with older GMUS v1 files)
        int trackNumber = 0;
        if ((headerFlags & HEADER_FLAG_HAS_TRACK_NUMBER) != 0 && buf.remaining() >= 2) {
            trackNumber = buf.getShort() & 0xFFFF;
        }

        // Optional trailing embedded pixel-art cover (backwards-compatible with older GMUS v1 files)
        GmusCoverArt coverArt = null;
        if ((headerFlags & HEADER_FLAG_HAS_COVER_ART) != 0 && buf.remaining() >= 2) {
            int coverW = buf.get() & 0xFF;
            int coverH = buf.get() & 0xFF;
            if (coverW >= 1 && coverW <= GmusCoverArt.MAX_DIMENSION
                    && coverH >= 1 && coverH <= GmusCoverArt.MAX_DIMENSION) {
                int expectedBytes = coverW * coverH * 3;
                if (buf.remaining() >= expectedBytes) {
                    byte[] rgb = new byte[expectedBytes];
                    buf.get(rgb);
                    coverArt = new GmusCoverArt(coverW, coverH, rgb);
                }
            }
        }

        long effectiveDurationUs = durationUs > 0 ? durationUs : maxObservedUs;

        SongMetadata metadata = new SongMetadata()
                .setTitle(title)
                .setAuthor(author)
                .setOriginalAuthor(originalAuthor)
                .setAlbum(album)
                .setTrackNumber(trackNumber)
                .setCoverArt(coverArt)
                .setDescription(description)
                .setTimeSignature((byte) Math.max(1, Math.min(127, timeSigNum)))
                .setLoop(loop)
                .setLoopMaxCount(loopMaxCount)
                .setLoopStartTick((short) Math.min(Short.MAX_VALUE, Math.max(0L, loopStartUs / 1000L)));

        GmusTimelineData timelineData = new GmusTimelineData(
                effectiveDurationUs,
                nominalBpm,
                replayGainDb,
                panLawCompensation,
                christmas,
                has3DAudio,
                timeSigNum,
                timeSigDen,
                loopStartUs,
                loopEndUs,
                introEndUs,
                outroStartUs,
                tags,
                instruments,
                tracks,
                notes,
                markers,
                controls,
                lyrics
        );

        return Song.fromTimeline(metadata, stereoDetected, unlisted, timelineData);
    }

    @NotNull
    @SuppressWarnings("unchecked")
    public static Song decodeJson(@NotNull String jsonText) {
        Object parsed = MinimalJsonParser.parse(jsonText);
        if (!(parsed instanceof Map<?, ?> rawRoot)) {
            throw new NbsDecodeException("GMUS JSON root must be a JSON object", 0);
        }
        Map<String, Object> root = (Map<String, Object>) rawRoot;

        String format = getString(root, "format", "gmus");
        if (!"gmus".equalsIgnoreCase(format)) {
            throw new NbsDecodeException("Unsupported JSON music format: " + format, 0);
        }
        int version = getInt(root, "version", FORMAT_VERSION);
        if (version != FORMAT_VERSION) {
            throw new NbsDecodeException("Unsupported GMUS JSON version: " + version, 0);
        }

        String title = getString(root, "title", "");
        String author = getString(root, "author", "");
        String originalAuthor = getString(root, "originalAuthor", "");
        String album = getString(root, "album", "");
        int trackNumber = Math.max(0, Math.min(65535,
                root.containsKey("trackNumber") ? getInt(root, "trackNumber", 0) : getInt(root, "track_number", 0)));
        String description = getString(root, "description", "");
        boolean unlisted = getBool(root, "unlisted", false);
        boolean christmas = getBool(root, "christmas", false);
        boolean has3DAudio = getBool(root, "has3DAudio", false) || getBool(root, "has_3d_audio", false);
        boolean stereoDetected = getBool(root, "stereo", false) || has3DAudio;
        boolean panLawCompensation = getBool(root, "panLawCompensation", true);
        boolean loop = getBool(root, "loop", false);
        int loopMaxCount = getInt(root, "loopMaxCount", 0);

        long durationUs = getTimeUs(root, "durationUs", "durationMs", 0L);
        float nominalBpm = getFloat(root, "nominalBpm", 120.0f);
        float replayGainDb = getFloat(root, "replayGainDb", 0.0f);
        long loopStartUs = getTimeUs(root, "loopStartUs", "loopStartMs", 0L);
        long loopEndUs = getTimeUs(root, "loopEndUs", "loopEndMs", 0L);
        long introEndUs = getTimeUs(root, "introEndUs", "introEndMs", 0L);
        long outroStartUs = getTimeUs(root, "outroStartUs", "outroStartMs", 0L);

        int timeSigNum = 4;
        int timeSigDen = 4;
        Object tsObj = root.get("timeSignature");
        if (tsObj instanceof List<?> tsList && tsList.size() >= 2) {
            timeSigNum = asInt(tsList.get(0), 4);
            timeSigDen = asInt(tsList.get(1), 4);
        }

        List<String> tags = new ArrayList<>();
        Object tagsObj = root.get("tags");
        if (tagsObj instanceof List<?> tagList) {
            for (Object item : tagList) {
                if (item != null && !item.toString().isBlank()) {
                    tags.add(item.toString().trim());
                }
            }
        } else if (tagsObj instanceof String tagStr) {
            tags.addAll(parseTagString(tagStr));
        }

        // Instruments
        List<GmusInstrument> instruments = new ArrayList<>();
        Object instsObj = root.get("instruments");
        if (instsObj instanceof List<?> instList) {
            for (int i = 0; i < instList.size(); i++) {
                if (!(instList.get(i) instanceof Map<?, ?> rawInst)) continue;
                Map<String, Object> m = (Map<String, Object>) rawInst;
                String name = getString(m, "name", "Instrument " + i);
                String soundId = getString(m, "soundId", "minecraft:block.note_block.harp");
                String fallback = getString(m, "fallbackSoundId", "");
                int baseKey = m.containsKey("baseMidi")
                        ? Math.max(0, Math.min(127, getInt(m, "baseMidi", 66) - 21))
                        : getInt(m, "baseKey", 45);
                int tuningCents = getInt(m, "tuningCents", 0);
                GmusRole role = parseRole(m.get("role"), GmusRole.MELODY);
                int voicePoolSize = getInt(m, "voicePoolSize", 0);
                int attackOffsetMs = getInt(m, "attackOffsetMs", 0);
                float gainDb = getFloat(m, "gainDb", 0.0f);
                int priority = getInt(m, "priority", role.defaultPriority());
                int chokeGroup = getInt(m, "chokeGroup", 0);
                int softVel = getInt(m, "softVelThreshold", 48);
                int hardVel = getInt(m, "hardVelThreshold", 105);

                int flags = getInt(m, "flags", 0);
                if (getBool(m, "extendedOctaves", false)) flags |= GmusInstrument.FLAG_EXTENDED_OCTAVES;
                if (getBool(m, "halfOctaveZones", false)) flags |= GmusInstrument.FLAG_HALF_OCTAVE_ZONES;
                if (getBool(m, "velocityLayers", false)) flags |= GmusInstrument.FLAG_VELOCITY_LAYERS;
                if (getBool(m, "voicePool", voicePoolSize > 0)) flags |= GmusInstrument.FLAG_VOICE_POOL;
                if (getBool(m, "releaseSample", false)) flags |= GmusInstrument.FLAG_RELEASE_SAMPLE;
                if (getBool(m, "unpitched", false)) flags |= GmusInstrument.FLAG_UNPITCHED;
                if (getBool(m, "sustainVariant", false)) flags |= GmusInstrument.FLAG_HAS_SUSTAIN_VARIANT;
                if (getBool(m, "staccatoVariant", false)) flags |= GmusInstrument.FLAG_HAS_STACCATO_VARIANT;

                instruments.add(new GmusInstrument(
                        i, name, soundId, fallback, baseKey, tuningCents,
                        flags, role, voicePoolSize, attackOffsetMs, gainDb,
                        priority, chokeGroup, softVel, hardVel
                ));
            }
        }

        // Tracks
        List<GmusTrack> tracks = new ArrayList<>();
        Object tracksObj = root.get("tracks");
        if (tracksObj instanceof List<?> trackList) {
            for (int i = 0; i < trackList.size(); i++) {
                if (!(trackList.get(i) instanceof Map<?, ?> rawTrack)) continue;
                Map<String, Object> m = (Map<String, Object>) rawTrack;
                String name = getString(m, "name", "Track " + i);
                GmusRole role = parseRole(m.get("role"), GmusRole.MELODY);
                float volume = getFloat(m, "volume", 1.0f);
                int pan = getInt(m, "pan", 0);
                if (pan != 0) stereoDetected = true;
                int priority = getInt(m, "priority", 0);
                int chokeGroup = getInt(m, "chokeGroup", 0);
                boolean muted = getBool(m, "muted", false);
                boolean lowPriority = getBool(m, "lowPriority", false);
                SpatialPosition3D pos3D = parseSpatialPosition3D(m);
                if (pos3D != null) {
                    has3DAudio = true;
                    stereoDetected = true;
                }

                tracks.add(new GmusTrack(i, name, role, volume, pan, priority, chokeGroup, muted, lowPriority, pos3D));
            }
        }

        // Markers
        List<GmusBeatMarker> markers = new ArrayList<>();
        long maxObservedUs = 0L;
        Object markersObj = root.get("markers");
        if (markersObj instanceof List<?> markerList) {
            for (Object item : markerList) {
                if (!(item instanceof Map<?, ?> rawMarker)) continue;
                Map<String, Object> m = (Map<String, Object>) rawMarker;
                long timeUs = getTimeUs(m, "timeUs", "timeMs", 0L);
                float bpm = getFloat(m, "bpm", nominalBpm);
                int beatType = parseBeatType(m.get("type"));
                String label = getString(m, "label", "");
                markers.add(new GmusBeatMarker(timeUs, bpm, beatType, label));
                if (timeUs > maxObservedUs) maxObservedUs = timeUs;
            }
        }

        // Notes
        List<GmusNoteEvent> notes = new ArrayList<>();
        Object notesObj = root.get("notes");
        if (notesObj instanceof List<?> noteList) {
            for (Object item : noteList) {
                if (!(item instanceof Map<?, ?> rawNote)) continue;
                Map<String, Object> m = (Map<String, Object>) rawNote;
                long timeUs = getTimeUs(m, "timeUs", "timeMs", 0L);
                long noteDurUs = getTimeUs(m, "durationUs", "durationMs", 0L);
                int trackId = getInt(m, "track", getInt(m, "trackId", 0));
                int instId = getInt(m, "instrument", getInt(m, "instrumentId", 0));

                int key;
                int pitchCents = getInt(m, "pitchCents", getInt(m, "cents", 0));
                if (m.containsKey("midi")) {
                    double midiVal = asDouble(m.get("midi"), 66.0);
                    int wholeMidi = (int) Math.floor(midiVal);
                    int fracCents = (int) Math.round((midiVal - wholeMidi) * 100.0);
                    key = Math.max(0, Math.min(127, wholeMidi - 21));
                    pitchCents += fracCents;
                } else {
                    key = getInt(m, "key", 45);
                }

                int velocity = getInt(m, "velocity", 100);
                int pan = m.containsKey("pan") ? getInt(m, "pan", 0) : GmusNoteEvent.INHERIT_TRACK_PAN;
                if (pan != 0 && pan != GmusNoteEvent.INHERIT_TRACK_PAN) {
                    stereoDetected = true;
                }
                GmusArticulation articulation = parseArticulation(m.get("articulation"));
                int noteFlags = getInt(m, "flags", 0);
                if (getBool(m, "noAutoStop", false)) noteFlags |= GmusNoteEvent.FLAG_NO_AUTO_STOP;
                if (getBool(m, "accent", false)) noteFlags |= GmusNoteEvent.FLAG_ACCENT;
                if (getBool(m, "skipOnCrossfade", false)) noteFlags |= GmusNoteEvent.FLAG_SKIP_ON_CROSSFADE;

                Long seed = null;
                if (m.get("seed") instanceof Number num) {
                    seed = num.longValue();
                    noteFlags |= GmusNoteEvent.FLAG_HAS_EXPLICIT_SEED;
                }

                SpatialPosition3D pos3D = parseSpatialPosition3D(m);
                if (pos3D != null) {
                    noteFlags |= GmusNoteEvent.FLAG_HAS_3D_POSITION;
                    if (pos3D.worldLocked()) {
                        noteFlags |= GmusNoteEvent.FLAG_3D_WORLD_LOCKED;
                    }
                    has3DAudio = true;
                    stereoDetected = true;
                }

                long attackShiftUs = 0L;
                if (instId >= 0 && instId < instruments.size()) {
                    attackShiftUs = instruments.get(instId).attackOffsetMs() * 1000L;
                }
                long triggerTimeUs = Math.max(0L, timeUs - attackShiftUs);

                notes.add(new GmusNoteEvent(
                        triggerTimeUs, timeUs, noteDurUs,
                        trackId, instId, key, pitchCents, velocity, pan,
                        articulation, noteFlags, seed, pos3D
                ));

                long noteEndUs = timeUs + Math.max(noteDurUs, 500_000L);
                if (noteEndUs > maxObservedUs) maxObservedUs = noteEndUs;
            }
        }

        // Control events
        List<GmusControlEvent> controls = new ArrayList<>();
        Object controlsObj = root.get("controls");
        if (controlsObj instanceof List<?> ctrlList) {
            for (Object item : ctrlList) {
                if (!(item instanceof Map<?, ?> rawCtrl)) continue;
                Map<String, Object> m = (Map<String, Object>) rawCtrl;
                long timeUs = getTimeUs(m, "timeUs", "timeMs", 0L);
                int action = parseControlAction(m.get("action"));
                int targetId = getInt(m, "targetId", 0);
                controls.add(new GmusControlEvent(timeUs, action, targetId));
                if (timeUs > maxObservedUs) maxObservedUs = timeUs;
            }
        }

        // Synced lyrics (line-by-line and optional word-by-word karaoke)
        List<GmusLyricLine> lyrics = new ArrayList<>();
        Object lyricsObj = root.get("lyrics");
        if (lyricsObj instanceof List<?> lyricList) {
            for (Object item : lyricList) {
                if (!(item instanceof Map<?, ?> rawLyric)) continue;
                Map<String, Object> m = (Map<String, Object>) rawLyric;
                long timeUs = getTimeUs(m, "timeUs", "timeMs", 0L);
                long lyricDurUs = getTimeUs(m, "durationUs", "durationMs", 0L);
                int lFlags = getInt(m, "flags", 0);
                if (getBool(m, "clear", false)) lFlags |= GmusLyricLine.FLAG_CLEAR;
                if (getBool(m, "chorus", false)) lFlags |= GmusLyricLine.FLAG_CHORUS;
                String speaker = getString(m, "speaker", "");
                String text = getString(m, "text", "");
                String translation = getString(m, "translation", "");
                List<GmusLyricWord> words = new ArrayList<>();
                if (m.get("words") instanceof List<?> wList) {
                    for (Object wObj : wList) {
                        if (!(wObj instanceof Map<?, ?> rawW)) continue;
                        Map<String, Object> wm = (Map<String, Object>) rawW;
                        long offUs;
                        if (wm.containsKey("offsetUs") || wm.containsKey("offsetMs")) {
                            offUs = getTimeUs(wm, "offsetUs", "offsetMs", 0L);
                        } else {
                            long absUs = getTimeUs(wm, "timeUs", "timeMs", timeUs);
                            offUs = Math.max(0L, absUs - timeUs);
                        }
                        long wDurUs = getTimeUs(wm, "durationUs", "durationMs", 0L);
                        String wText = getString(wm, "text", "");
                        words.add(new GmusLyricWord(offUs, wDurUs, wText));
                    }
                    if (!words.isEmpty()) {
                        lFlags |= GmusLyricLine.FLAG_HAS_WORDS;
                    }
                }
                lyrics.add(new GmusLyricLine(timeUs, lyricDurUs, lFlags, speaker, text, translation, words));
                long endUs = timeUs + lyricDurUs;
                if (endUs > maxObservedUs) maxObservedUs = endUs;
            }
        }

        // Optional embedded pixel-art cover
        GmusCoverArt coverArt = null;
        Object coverObj = root.containsKey("coverArt") ? root.get("coverArt") : root.get("cover");
        if (coverObj instanceof Map<?, ?> rawCover) {
            Map<String, Object> cm = (Map<String, Object>) rawCover;
            int cw = getInt(cm, "width", 0);
            int ch = getInt(cm, "height", cw);
            String b64 = getString(cm, "rgbBase64", "");
            if (!b64.isBlank()) {
                coverArt = GmusCoverArt.fromBase64(cw, ch, b64);
            } else {
                String hex = getString(cm, "rgbHex", "");
                if (!hex.isBlank()) {
                    coverArt = GmusCoverArt.fromHex(cw, ch, hex);
                }
            }
        }

        long effectiveDurationUs = durationUs > 0 ? durationUs : maxObservedUs;

        SongMetadata metadata = new SongMetadata()
                .setTitle(title)
                .setAuthor(author)
                .setOriginalAuthor(originalAuthor)
                .setAlbum(album)
                .setTrackNumber(trackNumber)
                .setCoverArt(coverArt)
                .setDescription(description)
                .setTimeSignature((byte) Math.max(1, Math.min(127, timeSigNum)))
                .setLoop(loop)
                .setLoopMaxCount((byte) Math.max(0, Math.min(255, loopMaxCount)))
                .setLoopStartTick((short) Math.min(Short.MAX_VALUE, Math.max(0L, loopStartUs / 1000L)));

        GmusTimelineData timelineData = new GmusTimelineData(
                effectiveDurationUs,
                nominalBpm,
                replayGainDb,
                panLawCompensation,
                christmas,
                has3DAudio,
                timeSigNum,
                timeSigDen,
                loopStartUs,
                loopEndUs,
                introEndUs,
                outroStartUs,
                tags,
                instruments,
                tracks,
                notes,
                markers,
                controls,
                lyrics
        );

        return Song.fromTimeline(metadata, stereoDetected, unlisted, timelineData);
    }

    private static SpatialPosition3D readSpatialPosition3D(ByteBuffer buf, boolean worldLocked) {
        if (buf.remaining() < 6) {
            throw new NbsDecodeException("Truncated GMUS 3D spatial position payload", buf.position());
        }
        short azimuthDeg10 = buf.getShort();
        short elevationDeg10 = buf.getShort();
        int distanceCm = buf.getShort() & 0xFFFF;
        return new SpatialPosition3D(
                azimuthDeg10 / 10.0f,
                elevationDeg10 / 10.0f,
                distanceCm / 100.0f,
                worldLocked
        );
    }

    private static @Nullable SpatialPosition3D parseSpatialPosition3D(Map<String, Object> m) {
        boolean hasAz = m.get("azimuth") instanceof Number;
        boolean hasEl = m.get("elevation") instanceof Number;
        boolean hasDist = m.get("distance") instanceof Number;
        if (!hasAz && !hasEl && !hasDist) {
            return null;
        }
        float azimuth = getFloat(m, "azimuth", 0.0f);
        float elevation = getFloat(m, "elevation", 0.0f);
        float distance = getFloat(m, "distance", SpatialPosition3D.DEFAULT_DISTANCE);
        boolean worldLocked = m.containsKey("world_locked")
                ? getBool(m, "world_locked", false)
                : getBool(m, "worldLocked", false);
        return new SpatialPosition3D(azimuth, elevation, distance, worldLocked);
    }

    private static byte[] gunzip(byte[] gzBytes) {
        try (GZIPInputStream gis = new GZIPInputStream(new ByteArrayInputStream(gzBytes))) {
            byte[] out = gis.readNBytes(MAX_DECOMPRESSED_BYTES + 1);
            if (out.length > MAX_DECOMPRESSED_BYTES) {
                throw new NbsDecodeException("Decompressed GMUS file exceeds safety limit of 64 MiB", 0);
            }
            return out;
        } catch (IOException e) {
            throw new NbsDecodeException("Failed to decompress gzipped GMUS stream", e);
        }
    }

    private static String readStr16(ByteBuffer buf) {
        if (buf.remaining() < 2) {
            return "";
        }
        int len = buf.getShort() & 0xFFFF;
        if (len == 0) {
            return "";
        }
        if (buf.remaining() < len) {
            throw new NbsDecodeException("Truncated GMUS string of length " + len, buf.position());
        }
        byte[] data = new byte[len];
        buf.get(data);
        return new String(data, StandardCharsets.UTF_8);
    }

    private static List<String> parseTagString(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        String[] parts = raw.split(",");
        List<String> out = new ArrayList<>(parts.length);
        for (String p : parts) {
            String trimmed = p.trim();
            if (!trimmed.isEmpty()) {
                out.add(trimmed);
            }
        }
        return out;
    }

    private static String getString(Map<String, Object> m, String key, String def) {
        Object v = m.get(key);
        return v instanceof String s ? s : def;
    }

    private static boolean getBool(Map<String, Object> m, String key, boolean def) {
        Object v = m.get(key);
        return v instanceof Boolean b ? b : def;
    }

    private static int getInt(Map<String, Object> m, String key, int def) {
        return asInt(m.get(key), def);
    }

    private static float getFloat(Map<String, Object> m, String key, float def) {
        Object v = m.get(key);
        return v instanceof Number n ? n.floatValue() : def;
    }

    private static long getTimeUs(Map<String, Object> m, String usKey, String msKey, long def) {
        Object usVal = m.get(usKey);
        if (usVal instanceof Number n) {
            return Math.max(0L, Math.round(n.doubleValue()));
        }
        Object msVal = m.get(msKey);
        if (msVal instanceof Number n) {
            return Math.max(0L, Math.round(n.doubleValue() * 1000.0));
        }
        return def;
    }

    private static int asInt(Object v, int def) {
        return v instanceof Number n ? n.intValue() : def;
    }

    private static double asDouble(Object v, double def) {
        return v instanceof Number n ? n.doubleValue() : def;
    }

    private static GmusRole parseRole(Object v, GmusRole def) {
        if (v instanceof Number n) return GmusRole.fromId(n.intValue());
        if (v instanceof String s) return GmusRole.fromName(s);
        return def;
    }

    private static GmusArticulation parseArticulation(Object v) {
        if (v instanceof Number n) return GmusArticulation.fromId(n.intValue());
        if (v instanceof String s) return GmusArticulation.fromName(s);
        return GmusArticulation.NORMAL;
    }

    private static int parseBeatType(Object v) {
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            return switch (s.trim().toLowerCase(Locale.ROOT)) {
                case "downbeat", "bar" -> GmusBeatMarker.TYPE_DOWNBEAT;
                case "drop", "accent" -> GmusBeatMarker.TYPE_DROP;
                case "section", "marker" -> GmusBeatMarker.TYPE_SECTION;
                default -> GmusBeatMarker.TYPE_BEAT;
            };
        }
        return GmusBeatMarker.TYPE_BEAT;
    }

    private static int parseControlAction(Object v) {
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            return switch (s.trim().toLowerCase(Locale.ROOT)) {
                case "stop_track", "track" -> GmusControlEvent.ACTION_STOP_TRACK;
                case "stop_choke_group", "choke", "choke_group" -> GmusControlEvent.ACTION_STOP_CHOKE_GROUP;
                default -> GmusControlEvent.ACTION_STOP_ALL;
            };
        }
        return GmusControlEvent.ACTION_STOP_ALL;
    }
}
