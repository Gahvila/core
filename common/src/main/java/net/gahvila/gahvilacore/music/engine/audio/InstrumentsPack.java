package net.gahvila.gahvilacore.music.engine.audio;

import net.gahvila.gahvilacore.music.engine.gmus.GmusArticulation;
import net.gahvila.gahvilacore.music.engine.gmus.GmusInstrument;
import net.gahvila.gahvilacore.music.engine.model.CustomInstrument;
import net.gahvila.gahvilacore.music.engine.model.Note;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Handles Instruments.zip extended 88-key piano range sound mapping,
 * player resource pack tracking, dynamic octave folding, and pitch clamping.
 */
public final class InstrumentsPack {

    private static final Set<UUID> PACK_ACTIVE_PLAYERS = ConcurrentHashMap.newKeySet();

    // Vanilla instrument base sound identifiers (0 to 19)
    private static final String[] VANILLA_SOUNDS = {
            "minecraft:block.note_block.harp",              // 0
            "minecraft:block.note_block.bass",              // 1
            "minecraft:block.note_block.basedrum",          // 2
            "minecraft:block.note_block.snare",             // 3
            "minecraft:block.note_block.hat",               // 4
            "minecraft:block.note_block.guitar",            // 5
            "minecraft:block.note_block.flute",             // 6
            "minecraft:block.note_block.bell",              // 7
            "minecraft:block.note_block.chime",             // 8
            "minecraft:block.note_block.xylophone",         // 9
            "minecraft:block.note_block.iron_xylophone",    // 10
            "minecraft:block.note_block.cow_bell",          // 11
            "minecraft:block.note_block.didgeridoo",        // 12
            "minecraft:block.note_block.bit",               // 13
            "minecraft:block.note_block.banjo",             // 14
            "minecraft:block.note_block.pling",             // 15
            "minecraft:block.note_block.trumpet",           // 16
            "minecraft:block.note_block.trumpet_exposed",   // 17
            "minecraft:block.note_block.trumpet_weathered", // 18
            "minecraft:block.note_block.trumpet_oxidized"   // 19
    };

    // Fallback vanilla sounds for instruments 0-19 when resource pack is not active on client
    private static final String[] VANILLA_FALLBACK_SOUNDS = {
            VANILLA_SOUNDS[0],  // 0 harp
            VANILLA_SOUNDS[1],  // 1 bass
            VANILLA_SOUNDS[2],  // 2 basedrum
            VANILLA_SOUNDS[3],  // 3 snare
            VANILLA_SOUNDS[4],  // 4 hat
            VANILLA_SOUNDS[5],  // 5 guitar
            VANILLA_SOUNDS[6],  // 6 flute
            VANILLA_SOUNDS[7],  // 7 bell
            VANILLA_SOUNDS[8],  // 8 chime
            VANILLA_SOUNDS[9],  // 9 xylophone
            VANILLA_SOUNDS[10], // 10 iron_xylophone
            VANILLA_SOUNDS[11], // 11 cow_bell
            VANILLA_SOUNDS[12], // 12 didgeridoo
            VANILLA_SOUNDS[13], // 13 bit
            VANILLA_SOUNDS[14], // 14 banjo
            VANILLA_SOUNDS[15], // 15 pling
            VANILLA_SOUNDS[6],  // 16 trumpet -> flute fallback
            VANILLA_SOUNDS[6],  // 17 trumpet_exposed -> flute fallback
            VANILLA_SOUNDS[12], // 18 trumpet_weathered -> didgeridoo fallback
            VANILLA_SOUNDS[1]   // 19 trumpet_oxidized -> bass fallback
    };

    private static final String[] OCTAVE_SUFFIXES = {"_-2", "_-1", "", "_1", "_2"};
    private static final int[] HALF_OCTAVE_ZONE_SEMITONES = {-36, -24, -18, -12, -6, 0, 6, 12, 18, 24, 36};
    private static final String[] HALF_OCTAVE_ZONE_SUFFIXES = {
            ".m36", ".m24", ".m18", ".m12", ".m6", ".p0", ".p6", ".p12", ".p18", ".p24", ".p36"
    };
    private static final String[][] VANILLA_OCTAVE_SOUNDS = new String[VANILLA_SOUNDS.length][OCTAVE_SUFFIXES.length];
    private static final Map<String, Integer> VANILLA_SOUND_INDEX_MAP = new HashMap<>();
    private static final Map<CustomInstrument, String> CUSTOM_SOUND_CACHE = new ConcurrentHashMap<>();
    private static final int MAX_SANITIZED_ID_CACHE = 4096;
    private static final Map<String, String> SANITIZED_ID_CACHE = new ConcurrentHashMap<>();
    private static final Set<String> EXTENDED_CUSTOM_SOUNDS = Set.of(
            "minecraft:teto.sing_a",
            "minecraft:teto.sing_e",
            "minecraft:teto.sing_i",
            "minecraft:teto.sing_o",
            "minecraft:teto.sing_u",
            "minecraft:teto.sing_la",
            "minecraft:teto.sing_na",
            "minecraft:teto.sing_hum"
    );

    static {
        for (int i = 0; i < VANILLA_SOUNDS.length; i++) {
            VANILLA_SOUND_INDEX_MAP.put(VANILLA_SOUNDS[i], i);
            for (int oct = 0; oct < OCTAVE_SUFFIXES.length; oct++) {
                String suffix = OCTAVE_SUFFIXES[oct];
                if (i == 4 && !suffix.isEmpty()) {
                    VANILLA_OCTAVE_SOUNDS[i][oct] = "minecraft:block.note_block.click" + suffix;
                } else {
                    VANILLA_OCTAVE_SOUNDS[i][oct] = VANILLA_SOUNDS[i] + suffix;
                }
            }
        }
    }

    /**
     * Map translating legacy Note Block Studio / pre-1.9 Minecraft sound paths
     * to modern namespaced Minecraft sound events.
     */
    private static final Map<String, String> LEGACY_SOUND_MAP = Map.ofEntries(
            // Environmental / Blocks
            Map.entry("random/fizz", "minecraft:block.fire.extinguish"),
            Map.entry("random.fizz", "minecraft:block.fire.extinguish"),
            Map.entry("fizz", "minecraft:block.fire.extinguish"),
            Map.entry("portal/trigger", "minecraft:block.portal.trigger"),
            Map.entry("portal.trigger", "minecraft:block.portal.trigger"),
            Map.entry("portal/travel", "minecraft:block.portal.travel"),
            Map.entry("portal.travel", "minecraft:block.portal.travel"),
            Map.entry("portal/portal", "minecraft:block.portal.ambient"),
            Map.entry("portal", "minecraft:block.portal.ambient"),
            Map.entry("fire/ignite", "minecraft:item.flintandsteel.use"),
            Map.entry("ignite", "minecraft:item.flintandsteel.use"),
            Map.entry("random/glass", "minecraft:block.glass.break"),
            Map.entry("random/glass1", "minecraft:block.glass.break"),
            Map.entry("random/glass2", "minecraft:block.glass.break"),
            Map.entry("random/glass3", "minecraft:block.glass.break"),
            Map.entry("glass", "minecraft:block.glass.break"),
            Map.entry("glass1", "minecraft:block.glass.break"),
            Map.entry("dig/sand", "minecraft:block.sand.break"),
            Map.entry("dig/sand1", "minecraft:block.sand.break"),
            Map.entry("dig/sand2", "minecraft:block.sand.break"),
            Map.entry("sand_break", "minecraft:block.sand.break"),
            Map.entry("dig/gravel", "minecraft:block.gravel.break"),
            Map.entry("dig/gravel1", "minecraft:block.gravel.break"),
            Map.entry("gravel_break", "minecraft:block.gravel.break"),
            Map.entry("dig/wood", "minecraft:block.wood.break"),
            Map.entry("dig/wood1", "minecraft:block.wood.break"),
            Map.entry("wood_break", "minecraft:block.wood.break"),
            Map.entry("dig/stone", "minecraft:block.stone.break"),
            Map.entry("dig/stone1", "minecraft:block.stone.break"),
            Map.entry("stone_break", "minecraft:block.stone.break"),
            Map.entry("dig/grass", "minecraft:block.grass.break"),
            Map.entry("dig/grass1", "minecraft:block.grass.break"),
            Map.entry("grass_break", "minecraft:block.grass.break"),
            Map.entry("random/anvil_land", "minecraft:block.anvil.land"),
            Map.entry("random.anvil_land", "minecraft:block.anvil.land"),
            Map.entry("random/anvil_use", "minecraft:block.anvil.use"),
            Map.entry("random.anvil_use", "minecraft:block.anvil.use"),
            Map.entry("random/chestopen", "minecraft:block.chest.open"),
            Map.entry("random.chestopen", "minecraft:block.chest.open"),
            Map.entry("random/chestclosed", "minecraft:block.chest.close"),
            Map.entry("random.chestclosed", "minecraft:block.chest.close"),
            Map.entry("random/door_open", "minecraft:block.wooden_door.open"),
            Map.entry("random/door_close", "minecraft:block.wooden_door.close"),

            // Damage / Player / Items
            Map.entry("damage/fallsmall", "minecraft:entity.generic.small_fall"),
            Map.entry("damage.fallsmall", "minecraft:entity.generic.small_fall"),
            Map.entry("fallsmall", "minecraft:entity.generic.small_fall"),
            Map.entry("damage/fallbig", "minecraft:entity.generic.big_fall"),
            Map.entry("damage.fallbig", "minecraft:entity.generic.big_fall"),
            Map.entry("fallbig", "minecraft:entity.generic.big_fall"),
            Map.entry("damage/hit", "minecraft:entity.player.hurt"),
            Map.entry("damage.hit", "minecraft:entity.player.hurt"),
            Map.entry("random/burp", "minecraft:entity.player.burp"),
            Map.entry("random.burp", "minecraft:entity.player.burp"),
            Map.entry("random/drink", "minecraft:entity.generic.drink"),
            Map.entry("random.drink", "minecraft:entity.generic.drink"),
            Map.entry("random/eat", "minecraft:entity.generic.eat"),
            Map.entry("random.eat", "minecraft:entity.generic.eat"),
            Map.entry("random/splash", "minecraft:entity.generic.splash"),
            Map.entry("random.splash", "minecraft:entity.generic.splash"),
            Map.entry("random/pop", "minecraft:entity.item.pickup"),
            Map.entry("random.pop", "minecraft:entity.item.pickup"),
            Map.entry("random/explode", "minecraft:entity.generic.explode"),
            Map.entry("random/explode1", "minecraft:entity.generic.explode"),
            Map.entry("random.explode", "minecraft:entity.generic.explode"),
            Map.entry("tnt", "minecraft:entity.generic.explode"),
            Map.entry("tnt1", "minecraft:entity.generic.explode"),
            Map.entry("item/shield/block", "minecraft:item.shield.block"),
            Map.entry("item/shield/block5", "minecraft:item.shield.block"),
            Map.entry("shield_block", "minecraft:item.shield.block"),
            Map.entry("shield_block5", "minecraft:item.shield.block"),
            Map.entry("random/bow", "minecraft:entity.arrow.shoot"),
            Map.entry("random.bow", "minecraft:entity.arrow.shoot"),
            Map.entry("random/bowhit", "minecraft:entity.arrow.hit"),
            Map.entry("random.bowhit", "minecraft:entity.arrow.hit"),
            Map.entry("random/orb", "minecraft:entity.experience_orb.pickup"),
            Map.entry("random.orb", "minecraft:entity.experience_orb.pickup"),
            Map.entry("entity.experience_orb.pickup", "minecraft:entity.experience_orb.pickup"),

            // Fireworks
            Map.entry("fireworks/blast", "minecraft:entity.firework_rocket.blast"),
            Map.entry("fireworks/blast_far", "minecraft:entity.firework_rocket.blast_far"),
            Map.entry("fireworks/blast_far1", "minecraft:entity.firework_rocket.blast_far"),
            Map.entry("entity.firework.blast_far", "minecraft:entity.firework_rocket.blast_far"),
            Map.entry("entity.firework.blast", "minecraft:entity.firework_rocket.blast"),
            Map.entry("fireworks/twinkle", "minecraft:entity.firework_rocket.twinkle"),
            Map.entry("fireworks/twinkle_far", "minecraft:entity.firework_rocket.twinkle_far"),
            Map.entry("fireworks/launch", "minecraft:entity.firework_rocket.launch"),

            // Mobs
            Map.entry("mob/silverfish/hit", "minecraft:entity.silverfish.hurt"),
            Map.entry("mob/silverfish/hit1", "minecraft:entity.silverfish.hurt"),
            Map.entry("mob.silverfish.hit", "minecraft:entity.silverfish.hurt"),
            Map.entry("silverfishhit", "minecraft:entity.silverfish.hurt"),
            Map.entry("mob/blaze/hit", "minecraft:entity.blaze.hurt"),
            Map.entry("mob/blaze/hit1", "minecraft:entity.blaze.hurt"),
            Map.entry("mob/blaze/hit2", "minecraft:entity.blaze.hurt"),
            Map.entry("blaze_hit", "minecraft:entity.blaze.hurt"),
            Map.entry("blaze_hit2", "minecraft:entity.blaze.hurt"),
            Map.entry("mob/zombie/wood", "minecraft:entity.zombie.attack_wooden_door"),
            Map.entry("mob.zombie.wood", "minecraft:entity.zombie.attack_wooden_door"),
            Map.entry("mob/zombie/woodbreak", "minecraft:entity.zombie.break_wooden_door"),
            Map.entry("mob.zombie.woodbreak", "minecraft:entity.zombie.break_wooden_door"),
            Map.entry("mob/creeper/say", "minecraft:entity.creeper.primed"),
            Map.entry("mob.creeper.say", "minecraft:entity.creeper.primed"),
            Map.entry("mob/endermen/hit", "minecraft:entity.enderman.hurt"),
            Map.entry("mob.endermen.hit", "minecraft:entity.enderman.hurt"),
            Map.entry("mob/endermen/scream", "minecraft:entity.enderman.scream"),
            Map.entry("mob.endermen.scream", "minecraft:entity.enderman.scream"),
            Map.entry("mob/endermen/portal", "minecraft:entity.enderman.teleport"),
            Map.entry("mob.endermen.portal", "minecraft:entity.enderman.teleport"),
            Map.entry("mob/ghast/scream", "minecraft:entity.ghast.scream"),
            Map.entry("mob.ghast.scream", "minecraft:entity.ghast.scream"),
            Map.entry("mob/ghast/fireball", "minecraft:entity.ghast.shoot"),
            Map.entry("mob.ghast.fireball", "minecraft:entity.ghast.shoot"),
            Map.entry("mob/skeleton/say", "minecraft:entity.skeleton.ambient"),
            Map.entry("mob.skeleton.say", "minecraft:entity.skeleton.ambient"),
            Map.entry("mob/spider/say", "minecraft:entity.spider.ambient"),
            Map.entry("mob.spider.say", "minecraft:entity.spider.ambient"),

            // Kasane Teto melodic singing instruments (F#4 base with 10-octave variants)
            Map.entry("teto", "minecraft:teto.sing_la"),
            Map.entry("teto/sing_la", "minecraft:teto.sing_la"),
            Map.entry("teto.sing_la", "minecraft:teto.sing_la"),
            Map.entry("teto.la", "minecraft:teto.sing_la"),
            Map.entry("teto_la", "minecraft:teto.sing_la"),
            Map.entry("teto/sing_a", "minecraft:teto.sing_a"),
            Map.entry("teto.sing_a", "minecraft:teto.sing_a"),
            Map.entry("teto.a", "minecraft:teto.sing_a"),
            Map.entry("teto_a", "minecraft:teto.sing_a"),
            Map.entry("teto/sing_e", "minecraft:teto.sing_e"),
            Map.entry("teto.sing_e", "minecraft:teto.sing_e"),
            Map.entry("teto.e", "minecraft:teto.sing_e"),
            Map.entry("teto_e", "minecraft:teto.sing_e"),
            Map.entry("teto/sing_i", "minecraft:teto.sing_i"),
            Map.entry("teto.sing_i", "minecraft:teto.sing_i"),
            Map.entry("teto.i", "minecraft:teto.sing_i"),
            Map.entry("teto_i", "minecraft:teto.sing_i"),
            Map.entry("teto/sing_o", "minecraft:teto.sing_o"),
            Map.entry("teto.sing_o", "minecraft:teto.sing_o"),
            Map.entry("teto.o", "minecraft:teto.sing_o"),
            Map.entry("teto_o", "minecraft:teto.sing_o"),
            Map.entry("teto/sing_u", "minecraft:teto.sing_u"),
            Map.entry("teto.sing_u", "minecraft:teto.sing_u"),
            Map.entry("teto.u", "minecraft:teto.sing_u"),
            Map.entry("teto_u", "minecraft:teto.sing_u"),
            Map.entry("teto/sing_na", "minecraft:teto.sing_na"),
            Map.entry("teto.sing_na", "minecraft:teto.sing_na"),
            Map.entry("teto.na", "minecraft:teto.sing_na"),
            Map.entry("teto_na", "minecraft:teto.sing_na"),
            Map.entry("teto/sing_hum", "minecraft:teto.sing_hum"),
            Map.entry("teto.sing_hum", "minecraft:teto.sing_hum"),
            Map.entry("teto.hum", "minecraft:teto.sing_hum"),
            Map.entry("teto_hum", "minecraft:teto.sing_hum")
    );

    public record ResolvedVoice(@NotNull String soundEvent, float pitch) {}

    public record ResolvedGmusVoice(
            @NotNull String soundEvent,
            @NotNull String poolBaseKey,
            float pitch,
            @Nullable String releaseSoundEvent,
            float releasePitch,
            boolean usedVoicePool
    ) {
        public ResolvedGmusVoice withPoolSlot(int slot) {
            if (slot < 0) return this;
            return new ResolvedGmusVoice(poolBaseKey + ".v" + slot, poolBaseKey, pitch, releaseSoundEvent, releasePitch, true);
        }
    }

    private InstrumentsPack() {}

    /**
     * Updates pack status for a player UUID.
     */
    public static void setPackActive(UUID uuid, boolean active) {
        if (uuid == null) return;
        if (active) {
            PACK_ACTIVE_PLAYERS.add(uuid);
        } else {
            PACK_ACTIVE_PLAYERS.remove(uuid);
        }
    }

    /**
     * Checks if a player has the extended Instruments.zip resource pack active.
     */
    public static boolean isPackActive(UUID uuid) {
        return uuid != null && PACK_ACTIVE_PLAYERS.contains(uuid);
    }

    @NotNull
    public static ResolvedVoice resolveVoice(
            @NotNull Note note,
            CustomInstrument customInstrument,
            UUID playerUuid
    ) {
        return resolveVoice(note, customInstrument, playerUuid, false);
    }

    /**
     * Resolves the sound identifier and playback pitch for a note according to player pack status.
     * Handles:
     * - Extended 10-octave pitch and sound resolution when Instruments.zip is active.
     * - Instrument 4 (hat -> click) octave suffix mapping.
     * - 12-semitone octave transposition fallback for vanilla clients so notes sit strictly in [0.5, 2.0].
     * - Safe octave folding for custom instruments without extended audio samples.
     */
    @NotNull
    public static ResolvedVoice resolveVoice(
            @NotNull Note note,
            CustomInstrument customInstrument,
            UUID playerUuid,
            boolean forceTranspose
    ) {
        boolean packActive = !forceTranspose && isPackActive(playerUuid);
        int noteKey = note.getKey();
        short notePitch = note.getPitch();

        if (note.isCustomInstrument() && customInstrument != null) {
            String sound = resolveCustomSoundIdentifier(customInstrument);
            int instKey = customInstrument.getKey();
            if (instKey <= 0) {
                instKey = 45; // Default to NBS standard base key (F#4)
            }
            // Musical pitch shift: relative semitone offset from recording key
            int totalCents = (45 + (noteKey - instKey)) * 100 + notePitch;

            Integer vanillaInstId = VANILLA_SOUND_INDEX_MAP.get(sound);
            if (packActive && vanillaInstId != null) {
                String soundWithOctave = VANILLA_OCTAVE_SOUNDS[vanillaInstId][getOctaveIndex(totalCents)];
                float pitch = computePitchInOctave(totalCents);
                return new ResolvedVoice(soundWithOctave, pitch);
            }

            if (EXTENDED_CUSTOM_SOUNDS.contains(sound)) {
                if (packActive) {
                    String soundWithOctave = sound + getOctaveSuffix(totalCents);
                    float pitch = computePitchInOctave(totalCents);
                    return new ResolvedVoice(soundWithOctave, pitch);
                }
                return new ResolvedVoice(VANILLA_FALLBACK_SOUNDS[6], computeVanillaFallbackPitch(totalCents));
            }

            // Custom sound sample without Instruments.zip octave recordings:
            // Octave-fold into [3300, 5700] cents so Minecraft client's [0.5, 2.0] OpenAL clamp
            // does not destroy pitch accuracy.
            float pitch = computeVanillaFallbackPitch(totalCents);
            return new ResolvedVoice(sound, pitch);
        }

        // Vanilla instrument playback
        int instId = note.getInstrument();
        int safeInstId = (instId >= 0 && instId < VANILLA_SOUNDS.length) ? instId : 0;
        int totalCents = noteKey * 100 + notePitch;

        if (packActive) {
            String soundWithOctave = VANILLA_OCTAVE_SOUNDS[safeInstId][getOctaveIndex(totalCents)];
            float pitch = computePitchInOctave(totalCents);
            return new ResolvedVoice(soundWithOctave, pitch);
        } else {
            // Vanilla Fallback: Octave transpose by 12 semitones into Minecraft's [0.5, 2.0] playback window
            float pitch = computeVanillaFallbackPitch(totalCents);
            return new ResolvedVoice(VANILLA_FALLBACK_SOUNDS[safeInstId], pitch);
        }
    }

    /**
     * Computes playback pitch for a note within its 24-semitone octave window in Instruments.zip.
     * Octave windows (key spans centered on -15, 9, 33, 57, 81):
     * - Octave -2: totalCents < 900  -> base key -15 (-1500 cents)
     * - Octave -1: 900 <= totalCents < 3300 -> base key 9 (900 cents)
     * - Base (0):  3300 <= totalCents < 5700 -> base key 33 (3300 cents)
     * - Octave 1:  5700 <= totalCents < 8100 -> base key 57 (5700 cents)
     * - Octave 2:  totalCents >= 8100 -> base key 81 (8100 cents)
     */
    public static float computePitchInOctave(int totalCents) {
        int baseCents;
        if (totalCents < 900) {
            baseCents = -1500;
        } else if (totalCents < 3300) {
            baseCents = 900;
        } else if (totalCents < 5700) {
            baseCents = 3300;
        } else if (totalCents < 8100) {
            baseCents = 5700;
        } else {
            baseCents = 8100;
        }

        int offsetCents = totalCents - baseCents;
        float pitch = (float) Math.pow(2.0, (offsetCents - 1200.0) / 1200.0);
        return Math.max(0.5f, Math.min(2.0f, pitch));
    }

    public static float computePitchInOctave(int key, short pitchCents) {
        return computePitchInOctave(key * 100 + pitchCents);
    }

    private static int getOctaveIndex(int totalCents) {
        if (totalCents < 900) return 0;
        if (totalCents < 3300) return 1;
        if (totalCents < 5700) return 2;
        if (totalCents < 8100) return 3;
        return 4;
    }

    /**
     * Returns the Instruments.zip octave suffix for extended resource packs (_-2, _-1, "", _1, _2).
     */
    public static String getOctaveSuffix(int totalCents) {
        return OCTAVE_SUFFIXES[getOctaveIndex(totalCents)];
    }

    public static String getOctaveSuffix(int key, short pitchCents) {
        return getOctaveSuffix(key * 100 + pitchCents);
    }

    /**
     * Transposes any note by 12 semitones (1 octave) into Minecraft's native [0.5, 2.0] playback window
     * (3300 to 5700 cents). Used for vanilla fallback and unmapped custom instruments.
     */
    public static float computeVanillaFallbackPitch(int totalCents) {
        int folded = totalCents;
        while (folded < 3300) folded += 1200;
        while (folded > 5700) folded -= 1200;
        float pitch = (float) Math.pow(2.0, (folded - 4500.0) / 1200.0);
        return Math.max(0.5f, Math.min(2.0f, pitch));
    }

    public static float computeVanillaFallbackPitch(int key, short pitchCents) {
        return computeVanillaFallbackPitch(key * 100 + pitchCents);
    }

    /**
     * Resolves a custom instrument's sound identifier safely, mapping legacy sound names/files
     * and ensuring strict compliance with Minecraft Identifier path requirements ([a-z0-9/._-]).
     */
    @NotNull
    public static String resolveCustomSoundIdentifier(@NotNull CustomInstrument customInstrument) {
        return CUSTOM_SOUND_CACHE.computeIfAbsent(customInstrument, InstrumentsPack::computeCustomSoundIdentifier);
    }

    @NotNull
    private static String computeCustomSoundIdentifier(@NotNull CustomInstrument customInstrument) {
        String fileName = customInstrument.getFileName();
        String name = customInstrument.getName();

        // 1. Try mapping name or fileName via legacy sound table (including stripped trailing digits)
        if (name != null && !name.isBlank()) {
            String normalizedName = normalizeRawSoundString(name);
            if (LEGACY_SOUND_MAP.containsKey(normalizedName)) {
                return LEGACY_SOUND_MAP.get(normalizedName);
            }
            String strippedName = stripTrailingDigits(normalizedName);
            if (LEGACY_SOUND_MAP.containsKey(strippedName)) {
                return LEGACY_SOUND_MAP.get(strippedName);
            }
        }

        if (fileName != null && !fileName.isBlank()) {
            String normalizedFile = normalizeRawSoundString(fileName);
            if (LEGACY_SOUND_MAP.containsKey(normalizedFile)) {
                return LEGACY_SOUND_MAP.get(normalizedFile);
            }
            String strippedFile = stripTrailingDigits(normalizedFile);
            if (LEGACY_SOUND_MAP.containsKey(strippedFile)) {
                return LEGACY_SOUND_MAP.get(strippedFile);
            }
        }

        // 2. Check if name is already a Minecraft sound event (e.g., "block.bamboo_wood.step", "entity.wind_charge.wind_burst")
        if (name != null && !name.isBlank()) {
            String trimmedName = name.trim();
            if (isSoundEventIdentifier(trimmedName)) {
                return sanitizeIdentifier(trimmedName);
            }
        }

        // 3. Check if fileName itself is a sound event (e.g. user entered "block.bell.use" as file)
        if (fileName != null && !fileName.isBlank()) {
            String trimmedFile = stripAudioExtension(fileName.trim());
            if (isSoundEventIdentifier(trimmedFile)) {
                return sanitizeIdentifier(trimmedFile);
            }
        }

        // 4. Try converting vanilla asset file paths into standard sound events:
        // e.g. "minecraft/block/bamboo_wood/step1.ogg" -> "minecraft:block.bamboo_wood.step"
        // e.g. "minecraft/item/brush/brushing_sand1.ogg" -> "minecraft:item.brush.brushing.sand"
        if (fileName != null && !fileName.isBlank()) {
            String mappedAsset = tryMapAssetPathToSoundEvent(fileName);
            if (mappedAsset != null) {
                return mappedAsset;
            }
        }

        // 5. Fallback selection: use fileName if provided, or name
        String candidate;
        if (fileName != null && !fileName.isBlank()) {
            candidate = fileName;
        } else if (name != null && !name.isBlank()) {
            candidate = name;
        } else {
            return "minecraft:block.note_block.harp";
        }

        return sanitizeIdentifier(candidate);
    }

    private static boolean isSoundEventIdentifier(String str) {
        if (str == null || str.isBlank() || str.contains(" ")) {
            return false;
        }
        String s = str.toLowerCase(Locale.ROOT);
        if (s.endsWith(".ogg") || s.endsWith(".wav") || s.endsWith(".mp3")) {
            return false;
        }
        if (s.startsWith("minecraft:")) {
            s = s.substring("minecraft:".length());
        }
        return s.contains(".") || s.startsWith("block.") || s.startsWith("entity.") ||
                s.startsWith("item.") || s.startsWith("ambient.") || s.startsWith("music.") ||
                s.startsWith("event.") || s.startsWith("ui.") || s.startsWith("weather.");
    }

    @org.jetbrains.annotations.Nullable
    private static String tryMapAssetPathToSoundEvent(String fileName) {
        String s = fileName.trim().replace('\\', '/').toLowerCase(Locale.ROOT);
        s = stripAudioExtension(s);
        if (s.startsWith("minecraft/")) {
            s = s.substring("minecraft/".length());
        }
        if (!s.contains("/")) {
            return null;
        }
        if (s.startsWith("block/") || s.startsWith("entity/") || s.startsWith("item/") ||
                s.startsWith("ambient/") || s.startsWith("music/") || s.startsWith("weather/")) {
            String dotPath = s.replace('/', '.');
            String stripped = stripTrailingDigits(dotPath);
            return sanitizeIdentifier(stripped);
        }
        return null;
    }

    private static String stripTrailingDigits(String s) {
        if (s == null || s.isEmpty()) return s;
        int end = s.length();
        while (end > 0 && Character.isDigit(s.charAt(end - 1))) {
            end--;
        }
        if (end == 0 || end == s.length()) return s;
        return s.substring(0, end);
    }

    private static String stripAudioExtension(String s) {
        if (s == null) return "";
        int dot = s.lastIndexOf('.');
        if (dot != -1) {
            String ext = s.substring(dot).toLowerCase(Locale.ROOT);
            if (ext.equals(".ogg") || ext.equals(".wav") || ext.equals(".mp3")) {
                return s.substring(0, dot);
            }
        }
        return s;
    }

    private static String normalizeRawSoundString(String raw) {
        String s = raw.trim().replace('\\', '/').toLowerCase(Locale.ROOT);
        if (s.endsWith(".ogg") || s.endsWith(".wav") || s.endsWith(".mp3")) {
            s = s.substring(0, s.lastIndexOf('.'));
        }
        if (s.startsWith("minecraft/")) {
            s = s.substring("minecraft/".length());
        } else if (s.startsWith("minecraft:")) {
            s = s.substring("minecraft:".length());
        }
        return s;
    }

    /**
     * Sanitizes any arbitrary string into a strictly valid Minecraft Identifier ([a-z0-9_.-]+:[a-z0-9/._-]+).
     */
    @NotNull
    public static String sanitizeIdentifier(String raw) {
        if (raw == null || raw.isBlank()) {
            return "minecraft:block.note_block.harp";
        }
        String cached = SANITIZED_ID_CACHE.get(raw);
        if (cached != null) {
            return cached;
        }

        String s = raw.trim().replace('\\', '/');
        int dotIdx = s.lastIndexOf('.');
        if (dotIdx != -1) {
            String ext = s.substring(dotIdx).toLowerCase(Locale.ROOT);
            if (ext.equals(".ogg") || ext.equals(".wav") || ext.equals(".mp3")) {
                s = s.substring(0, dotIdx);
            }
        }

        String namespace = "minecraft";
        String path = s;

        int colonIdx = s.indexOf(':');
        if (colonIdx != -1) {
            namespace = s.substring(0, colonIdx);
            path = s.substring(colonIdx + 1);
        } else if (s.toLowerCase(Locale.ROOT).startsWith("minecraft/")) {
            namespace = "minecraft";
            path = s.substring("minecraft/".length());
        }

        namespace = namespace.toLowerCase(Locale.ROOT);
        path = path.toLowerCase(Locale.ROOT);

        // Sanitize namespace ([a-z0-9_.-])
        StringBuilder cleanNs = new StringBuilder();
        for (int i = 0; i < namespace.length(); i++) {
            char c = namespace.charAt(i);
            if (c == '_' || c == '-' || c == '.' || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                cleanNs.append(c);
            }
        }
        if (cleanNs.isEmpty()) {
            cleanNs.append("minecraft");
        }

        // Sanitize path ([a-z0-9/._-]) and collapse consecutive/leading underscores
        StringBuilder cleanPath = new StringBuilder(path.length());
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (c == '-' || c == '.' || c == '/' || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                cleanPath.append(c);
            } else if (c == '_' || Character.isWhitespace(c) || c == '!' || c == '@' || c == '#' || c == '$' || c == '%' ||
                    c == '^' || c == '&' || c == '*' || c == '(' || c == ')' || c == '[' || c == ']' || c == '+') {
                if (!cleanPath.isEmpty() && cleanPath.charAt(cleanPath.length() - 1) != '_') {
                    cleanPath.append('_');
                }
            }
        }

        if (cleanPath.isEmpty()) {
            if (SANITIZED_ID_CACHE.size() < MAX_SANITIZED_ID_CACHE) {
                SANITIZED_ID_CACHE.put(raw, "minecraft:block.note_block.harp");
            }
            return "minecraft:block.note_block.harp";
        }

        String result = cleanNs.append(':').append(cleanPath).toString();
        if (SANITIZED_ID_CACHE.size() < MAX_SANITIZED_ID_CACHE) {
            SANITIZED_ID_CACHE.put(raw, result);
        }
        return result;
    }

    public static String getVanillaSoundName(int instrumentId) {
        if (instrumentId >= 0 && instrumentId < VANILLA_SOUNDS.length) {
            return VANILLA_SOUNDS[instrumentId];
        }
        return VANILLA_SOUNDS[0]; // Default to harp
    }

    /**
     * Resolves the pool base key (the sound event identifier before any {@code .v<slot>} suffix)
     * and playback pitch for a GMUS instrument note.
     */
    @NotNull
    public static ResolvedGmusVoice resolveGmusVoice(
            @NotNull GmusInstrument inst,
            int noteKey,
            int notePitchCents,
            int velocity,
            @NotNull GmusArticulation articulation,
            int voicePoolSlot,
            @Nullable UUID playerUuid,
            boolean forceTranspose
    ) {
        boolean packActive = !forceTranspose && isPackActive(playerUuid);
        int relCents = (noteKey - inst.baseKey()) * 100 + notePitchCents + inst.tuningCents();

        // Unpitched percussion / SFX
        if (inst.isUnpitched()) {
            String base = packActive ? sanitizeIdentifier(inst.soundId()) : inferVanillaFallback(inst);
            String timbre;
            if (packActive && articulation == GmusArticulation.STACCATO && inst.hasStaccatoVariant()) {
                timbre = ".stac";
            } else if (packActive && inst.hasVelocityLayers()) {
                timbre = resolveTimbreSuffix(inst, velocity, articulation);
            } else {
                timbre = "";
            }
            String poolBase = base + timbre;
            boolean usedPool = packActive && inst.hasVoicePool() && voicePoolSlot >= 0;
            String finalSound = usedPool ? (poolBase + ".v" + voicePoolSlot) : poolBase;
            float pitch = clampPitch((float) Math.pow(2.0, relCents / 1200.0));
            String releaseSound = (packActive && inst.hasReleaseSample()) ? (base + ".rel") : null;
            return new ResolvedGmusVoice(finalSound, poolBase, pitch, releaseSound, pitch, usedPool);
        }

        // Vanilla fallback when resource pack is not active
        if (!packActive) {
            String fallback = inferVanillaFallback(inst);
            float foldedPitch = computeFoldedRelativePitch(relCents);
            return new ResolvedGmusVoice(fallback, fallback, foldedPitch, null, 1.0f, false);
        }

        String base = sanitizeIdentifier(inst.soundId());
        if (articulation == GmusArticulation.SUSTAIN && inst.hasSustainVariant() && !base.endsWith("_sus")) {
            base = base + "_sus";
        }
        String timbre;
        if (articulation == GmusArticulation.STACCATO && inst.hasStaccatoVariant()) {
            timbre = ".stac";
        } else if (inst.hasVelocityLayers()) {
            timbre = resolveTimbreSuffix(inst, velocity, articulation);
        } else {
            timbre = "";
        }

        String poolBase;
        float pitch;
        if (inst.hasHalfOctaveZones()) {
            int zoneIdx = findNearestHalfOctaveZone(relCents);
            int zoneCents = HALF_OCTAVE_ZONE_SEMITONES[zoneIdx] * 100;
            pitch = clampPitch((float) Math.pow(2.0, (relCents - zoneCents) / 1200.0));
            poolBase = base + timbre + HALF_OCTAVE_ZONE_SUFFIXES[zoneIdx];
        } else if (inst.hasExtendedOctaves()) {
            int totalCents = 4500 + relCents;
            String octSuffix = getOctaveSuffix(totalCents);
            String effectiveBase = ("minecraft:block.note_block.hat".equals(base) && !octSuffix.isEmpty())
                    ? "minecraft:block.note_block.click"
                    : base;
            pitch = computePitchInOctave(totalCents);
            poolBase = effectiveBase + timbre + octSuffix;
        } else {
            pitch = computeFoldedRelativePitch(relCents);
            poolBase = base + timbre;
        }

        boolean usedPool = inst.hasVoicePool() && voicePoolSlot >= 0;
        String finalSound = usedPool ? (poolBase + ".v" + voicePoolSlot) : poolBase;
        String releaseSound = inst.hasReleaseSample() ? (base + ".rel") : null;
        float releasePitch = releaseSound != null ? computeFoldedRelativePitch(relCents) : 1.0f;

        return new ResolvedGmusVoice(finalSound, poolBase, pitch, releaseSound, releasePitch, usedPool);
    }

    private static String resolveTimbreSuffix(GmusInstrument inst, int velocity, GmusArticulation articulation) {
        if (articulation == GmusArticulation.SOFT
                || (articulation == GmusArticulation.NORMAL && velocity <= inst.softVelThreshold())) {
            return ".soft";
        }
        if (articulation == GmusArticulation.HARD
                || (articulation == GmusArticulation.NORMAL && velocity >= inst.hardVelThreshold())) {
            return ".hard";
        }
        return "";
    }

    private static int findNearestHalfOctaveZone(int relCents) {
        int bestIdx = 5; // .p0
        int bestDist = Integer.MAX_VALUE;
        for (int i = 0; i < HALF_OCTAVE_ZONE_SEMITONES.length; i++) {
            int dist = Math.abs(relCents - HALF_OCTAVE_ZONE_SEMITONES[i] * 100);
            if (dist < bestDist) {
                bestDist = dist;
                bestIdx = i;
            }
        }
        return bestIdx;
    }

    private static float computeFoldedRelativePitch(int relCents) {
        int folded = relCents;
        while (folded < -1200) folded += 1200;
        while (folded > 1200) folded -= 1200;
        return clampPitch((float) Math.pow(2.0, folded / 1200.0));
    }

    private static float clampPitch(float pitch) {
        return Math.max(0.5f, Math.min(2.0f, pitch));
    }

    @NotNull
    public static String inferVanillaFallback(@NotNull GmusInstrument inst) {
        if (!inst.fallbackSoundId().isBlank()) {
            return sanitizeIdentifier(inst.fallbackSoundId());
        }
        String raw = sanitizeIdentifier(inst.soundId());
        Integer vanillaIdx = VANILLA_SOUND_INDEX_MAP.get(raw);
        if (vanillaIdx != null) {
            return VANILLA_FALLBACK_SOUNDS[vanillaIdx];
        }
        // Preserve standard vanilla Minecraft SFX (entity.*, item.*, ambient.*, ui.*, weather.*, non-noteblock block.*)
        // when fallbackSoundId is omitted so packless clients still hear the real vanilla sound.
        if (raw.startsWith("minecraft:")
                && !raw.startsWith("minecraft:gmus.")
                && !raw.startsWith("minecraft:teto.")
                && !raw.startsWith("minecraft:block.note_block.")
                && (raw.startsWith("minecraft:block.")
                    || raw.startsWith("minecraft:entity.")
                    || raw.startsWith("minecraft:item.")
                    || raw.startsWith("minecraft:ambient.")
                    || raw.startsWith("minecraft:ui.")
                    || raw.startsWith("minecraft:weather.")
                    || raw.startsWith("minecraft:music."))) {
            return raw;
        }
        String lower = raw.toLowerCase(Locale.ROOT);
        if (lower.contains("trumpet_oxidized")) return VANILLA_FALLBACK_SOUNDS[19];
        if (lower.contains("trumpet_weathered")) return VANILLA_FALLBACK_SOUNDS[18];
        if (lower.contains("trumpet")) return VANILLA_FALLBACK_SOUNDS[16];
        if (lower.contains("iron_xylophone")) return VANILLA_SOUNDS[10];
        if (lower.contains("xylophone")) return VANILLA_SOUNDS[9];
        if (lower.contains("cow_bell")) return VANILLA_SOUNDS[11];
        if (lower.contains("bell")) return VANILLA_SOUNDS[7];
        if (lower.contains("chime")) return VANILLA_SOUNDS[8];
        if (lower.contains("didgeridoo")) return VANILLA_SOUNDS[12];
        if (lower.contains("pling")) return VANILLA_SOUNDS[15];
        if (lower.contains("banjo")) return VANILLA_SOUNDS[14];
        if (lower.contains("guitar")) return VANILLA_SOUNDS[5];
        if (lower.contains("flute") || lower.contains("strings") || lower.contains("pad") || lower.contains("teto")) {
            return VANILLA_SOUNDS[6];
        }
        if (lower.contains("bit") || lower.contains("saw") || lower.contains("synth")) return VANILLA_SOUNDS[13];
        if (lower.contains("kick") || lower.contains("basedrum") || lower.contains("bd")) return VANILLA_SOUNDS[2];
        if (lower.contains("snare") || lower.contains("clap")) return VANILLA_SOUNDS[3];
        if (lower.contains("hat") || lower.contains("crash") || lower.contains("ride") || lower.contains("cymbal")) {
            return VANILLA_SOUNDS[4];
        }
        if (lower.contains("sub") || lower.contains("bass")) return VANILLA_SOUNDS[1];
        if (lower.contains("harp") || lower.contains("piano")) return VANILLA_SOUNDS[0];

        return switch (inst.role()) {
            case BASS -> VANILLA_SOUNDS[1];
            case DRUM -> VANILLA_SOUNDS[2];
            case VOCAL, PAD -> VANILLA_SOUNDS[6];
            case SFX -> VANILLA_SOUNDS[15];
            case MELODY, HARMONY -> VANILLA_SOUNDS[0];
        };
    }
}
