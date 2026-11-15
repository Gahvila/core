package net.gahvila.gahvilacore.Music.engine.decoder;

import net.gahvila.gahvilacore.Music.engine.model.*;
import org.jetbrains.annotations.NotNull;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

/**
 * Zero-dependency, low-allocation Little-Endian binary decoder for Note Block Song (.nbs) files.
 * Supports Open Note Block Studio formats from Classic (v0) up to v3.12.0 Beta 5 (v1 through v5/v6).
 * Uses Java 25 pattern matching, records, and memory-efficient binary scanning.
 */
public final class NbsDecoder {

    private NbsDecoder() {}

    @NotNull
    public static Song decode(@NotNull File file) throws IOException {
        byte[] bytes = Files.readAllBytes(file.toPath());
        Song song = decode(bytes);
        song.getMetadata().setSourceFile(file);
        return song;
    }

    @NotNull
    public static Song decode(@NotNull InputStream inputStream) {
        try {
            byte[] bytes = inputStream.readAllBytes();
            return decode(bytes);
        } catch (IOException e) {
            throw new NbsDecodeException("Failed to read NBS input stream", e);
        }
    }

    @NotNull
    public static Song decode(@NotNull byte[] bytes) {
        if (bytes.length < 4) {
            throw new NbsDecodeException("NBS data stream is too short to contain a valid header", 0);
        }

        // Support for zipped Note Block Studio songs (*.zip containing song.nbs)
        if (bytes[0] == 0x50 && bytes[1] == 0x4B && bytes[2] == 0x03 && bytes[3] == 0x04) {
            return decodeFromZip(bytes);
        }

        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        return decodeFromBuffer(buffer, null);
    }

    private static Song decodeFromZip(byte[] zipBytes) {
        byte[] nbsBytes = null;
        String zipMetadataJson = null;

        try (java.util.zip.ZipInputStream zis = new java.util.zip.ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            java.util.zip.ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName().replace('\\', '/').toLowerCase(Locale.ROOT);
                if (name.endsWith(".nbs") && (nbsBytes == null || name.endsWith("song.nbs"))) {
                    nbsBytes = zis.readAllBytes();
                } else if (name.endsWith("song.metadata.json") || name.endsWith("metadata.json")) {
                    zipMetadataJson = new String(zis.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        } catch (IOException e) {
            throw new NbsDecodeException("Failed to read zipped NBS song file", e);
        }

        if (nbsBytes == null) {
            throw new NbsDecodeException("ZIP file does not contain a valid .nbs song file", 0);
        }

        List<String> mappings = null;
        if (zipMetadataJson != null && !zipMetadataJson.isBlank()) {
            mappings = parseZipMetadataMappings(zipMetadataJson);
        }

        ByteBuffer buffer = ByteBuffer.wrap(nbsBytes).order(ByteOrder.LITTLE_ENDIAN);
        return decodeFromBuffer(buffer, mappings);
    }

    private static List<String> parseZipMetadataMappings(String json) {
        List<String> mappings = new ArrayList<>();
        try {
            java.util.regex.Pattern pattern = java.util.regex.Pattern.compile("\"minecraft_sound\"\\s*:\\s*\"([^\"]+)\"");
            java.util.regex.Matcher matcher = pattern.matcher(json);
            while (matcher.find()) {
                mappings.add(matcher.group(1));
            }
        } catch (Exception ignored) {}
        return mappings;
    }

    private static Song decodeFromBuffer(ByteBuffer buffer, @org.jetbrains.annotations.Nullable List<String> zipMappedSounds) {
        // Step 1: Format Detection & Header
        short firstShort = buffer.getShort();
        int version;
        int vanillaInstrumentCount;
        int songLengthHeader = 0;

        if (firstShort == 0) {
            // Modern OpenNBS format (v1 to v5/v6)
            version = buffer.get() & 0xFF;
            vanillaInstrumentCount = buffer.get() & 0xFF;
            if (version >= 3) {
                songLengthHeader = buffer.getShort() & 0xFFFF;
            }
        } else {
            // Classic format (version 0)
            version = 0;
            vanillaInstrumentCount = 10; // Classic 1.12 standard instrument count
            songLengthHeader = firstShort & 0xFFFF;
        }

        int layerCount = buffer.getShort() & 0xFFFF;
        SongMetadata metadata = new SongMetadata();

        metadata.setTitle(readString(buffer));
        metadata.setAuthor(readString(buffer));
        metadata.setOriginalAuthor(readString(buffer));
        metadata.setDescription(readString(buffer));

        float initialTempo = (buffer.getShort() & 0xFFFF) / 100.0f;
        if (initialTempo <= 0) {
            initialTempo = Song.DEFAULT_TEMPO;
        }

        metadata.setAutoSave(buffer.get() != 0);
        metadata.setAutoSaveDuration(buffer.get());
        metadata.setTimeSignature(buffer.get());

        metadata.setMinutesSpent(buffer.getInt());
        metadata.setLeftClicks(buffer.getInt());
        metadata.setRightClicks(buffer.getInt());
        metadata.setNoteBlocksAdded(buffer.getInt());
        metadata.setNoteBlocksRemoved(buffer.getInt());
        metadata.setOriginalMidiFileName(readString(buffer));

        // Looping properties (v4+)
        if (version >= 4) {
            metadata.setLoop(buffer.get() != 0);
            metadata.setLoopMaxCount(buffer.get());
            metadata.setLoopStartTick(buffer.getShort());
        }

        // Step 2: Sparse Note Stream Decoding
        long maxTickFound = -1;
        long currentTick = -1;
        boolean hasStereoNote = false;

        // Map layerId -> Map<Tick, Note>
        Map<Integer, Map<Long, Note>> layerNotes = new HashMap<>();

        while (buffer.hasRemaining()) {
            short jumpTicks = buffer.getShort();
            if (jumpTicks == 0) {
                break; // End of notes section
            }
            currentTick += jumpTicks;
            if (currentTick > maxTickFound) {
                maxTickFound = currentTick;
            }

            short currentLayer = -1;
            while (buffer.hasRemaining()) {
                short jumpLayers = buffer.getShort();
                if (jumpLayers == 0) {
                    break; // Move to next tick
                }
                currentLayer += jumpLayers;

                byte instrumentRaw = buffer.get();
                byte key = buffer.get();

                byte velocity;
                int panning;
                short pitch;

                if (version >= 4) {
                    velocity = buffer.get();
                    panning = buffer.get() & 0xFF; // 0 = 2 blocks left, 100 = center, 200 = 2 blocks right
                    pitch = buffer.getShort();
                } else {
                    velocity = 100;
                    panning = 100; // Center
                    pitch = 0;
                }

                if (panning != 100) {
                    hasStereoNote = true;
                }

                boolean isCustom = (instrumentRaw & 0xFF) >= vanillaInstrumentCount;
                int instrumentId = isCustom ? (instrumentRaw & 0xFF) - vanillaInstrumentCount : (instrumentRaw & 0xFF);

                Note note = new Note(instrumentId, key & 0xFF, velocity, panning, pitch, isCustom);
                layerNotes.computeIfAbsent((int) currentLayer, k -> new HashMap<>()).put(currentTick, note);
            }
        }

        // Step 3: Layer Stream Decoding (v2+)
        List<Layer> layers = new ArrayList<>();
        boolean hasStereoLayer = false;

        int totalLayersToRead = Math.max(layerCount, layerNotes.keySet().stream().mapToInt(v -> v + 1).max().orElse(0));

        for (int i = 0; i < totalLayersToRead; i++) {
            if (buffer.hasRemaining() && i < layerCount) {
                String layerName = readString(buffer);
                boolean locked = false;
                if (version >= 4) {
                    locked = buffer.get() == 1;
                }
                byte layerVolume = buffer.get();
                int layerPanning = 100;
                if (version >= 2) {
                    layerPanning = buffer.get() & 0xFF;
                    if (layerPanning != 100) {
                        hasStereoLayer = true;
                    }
                }

                Map<Long, Note> notes = layerNotes.getOrDefault(i, Collections.emptyMap());
                layers.add(new Layer(i, layerName, locked, layerVolume, layerPanning, notes));
            } else {
                // Synthesize layer if notes existed beyond header layerCount or layers omitted
                Map<Long, Note> notes = layerNotes.getOrDefault(i, Collections.emptyMap());
                layers.add(new Layer(i, "Layer " + (i + 1), false, (byte) 100, 100, notes));
            }
        }

        // Step 4: Custom Instruments Decoding (v1 to v5)
        List<CustomInstrument> customInstruments = new ArrayList<>();
        if (buffer.hasRemaining()) {
            int customCount = buffer.get() & 0xFF;
            for (int i = 0; i < customCount; i++) {
                if (!buffer.hasRemaining()) break;
                String name = readString(buffer);
                String soundFile = readString(buffer);
                byte soundKey = buffer.get();
                boolean pressPianoKey = buffer.get() == 1;

                if (zipMappedSounds != null && i < zipMappedSounds.size()) {
                    String override = zipMappedSounds.get(i);
                    if (override != null && !override.isBlank()) {
                        soundFile = override;
                    }
                }

                customInstruments.add(new CustomInstrument(i, name, soundFile, soundKey, pressPianoKey));
            }
        }

        // Step 5: Functional Instruments Handling (v3.12+)
        // Detect Tempo Changer and Sound Stopper
        Map<Long, Float> tempoChanges = new HashMap<>();
        tempoChanges.put(Song.INITIAL_TEMPO_TICK, initialTempo);

        int tempoChangerIndex = -1;
        for (int i = 0; i < customInstruments.size(); i++) {
            if (customInstruments.get(i).isTempoChanger()) {
                tempoChangerIndex = i;
                break;
            }
        }

        if (tempoChangerIndex != -1) {
            final int tIdx = tempoChangerIndex;
            List<Layer> cleanedLayers = new ArrayList<>(layers.size());

            for (Layer layer : layers) {
                Map<Long, Note> filteredNotes = new HashMap<>();
                for (Map.Entry<Long, Note> entry : layer.notes().entrySet()) {
                    Note note = entry.getValue();
                    if (note.isCustomInstrument() && note.instrument() == tIdx) {
                        // Tempo Changer note event!
                        float dynamicTempo = Math.abs(note.pitch()) / 15.0f;
                        if (dynamicTempo <= 0) {
                            dynamicTempo = note.key() > 0 ? (float) note.key() : initialTempo;
                        }
                        tempoChanges.put(entry.getKey(), dynamicTempo);
                    } else {
                        filteredNotes.put(entry.getKey(), note);
                    }
                }
                cleanedLayers.add(new Layer(layer.id(), layer.name(), layer.locked(), layer.volume(), layer.panning(), filteredNotes));
            }
            layers = cleanedLayers;
        }

        long finalSongLength = Math.max(songLengthHeader, maxTickFound + 1);
        boolean isStereo = hasStereoNote || hasStereoLayer;

        return new Song(
                metadata,
                finalSongLength,
                initialTempo,
                isStereo,
                vanillaInstrumentCount,
                layers,
                customInstruments,
                tempoChanges
        );
    }

    @NotNull
    private static String readString(ByteBuffer buffer) {
        if (buffer.remaining() < 4) {
            return "";
        }
        int length = buffer.getInt();
        if (length <= 0 || buffer.remaining() < length) {
            return "";
        }

        byte[] strBytes = new byte[length];
        buffer.get(strBytes);

        // Sanitize carriage returns if present
        for (int i = 0; i < length; i++) {
            if (strBytes[i] == 0x0D) {
                strBytes[i] = ' ';
            }
        }

        return new String(strBytes, StandardCharsets.UTF_8);
    }
}
