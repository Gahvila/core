package net.gahvila.gahvilacore.database;

import java.util.UUID;

/**
 * Snapshot of all persisted player settings stored in {@code gc_players}.
 * Nullable boxed fields allow distinguishing unset values (defaults) from
 * explicit player choices
 * and allow non-overwriting bulk imports across multiple legacy data sources.
 */
public record PlayerDataRecord(
        UUID uuid,
        String username,
        String prefix,
        String prefixType,
        String prefixGradient,
        String prefixSingle,
        Boolean discordEnabled,
        Boolean tpaEnabled,
        Boolean profileSpeakerEnabled,
        Boolean packConfigured,
        Boolean packEnabled,
        Integer musicVolume,
        Boolean musicRadio,
        Boolean musicSpeaker,
        Boolean musicAuto,
        Boolean musicCrossfade,
        String musicSorting,
        String musicLyrics,
        String particle,
        String pet,
        String language,
        long firstSeen,
        long lastSeen) {

    public static PlayerDataRecord empty(UUID uuid, String username) {
        return new PlayerDataRecord(
                uuid,
                username != null ? username : "",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                0L,
                0L);
    }

    public PlayerDataRecord withPrefix(String value) {
        return new PlayerDataRecord(uuid, username, value, prefixType, prefixGradient, prefixSingle,
                discordEnabled, tpaEnabled, profileSpeakerEnabled, packConfigured, packEnabled,
                musicVolume, musicRadio, musicSpeaker, musicAuto, musicCrossfade, musicSorting,
                musicLyrics, particle, pet, language, firstSeen, lastSeen);
    }

    public PlayerDataRecord withPrefixType(String value) {
        return new PlayerDataRecord(uuid, username, prefix, value, prefixGradient, prefixSingle,
                discordEnabled, tpaEnabled, profileSpeakerEnabled, packConfigured, packEnabled,
                musicVolume, musicRadio, musicSpeaker, musicAuto, musicCrossfade, musicSorting,
                musicLyrics, particle, pet, language, firstSeen, lastSeen);
    }

    public PlayerDataRecord withPrefixGradient(String value) {
        return new PlayerDataRecord(uuid, username, prefix, prefixType, value, prefixSingle,
                discordEnabled, tpaEnabled, profileSpeakerEnabled, packConfigured, packEnabled,
                musicVolume, musicRadio, musicSpeaker, musicAuto, musicCrossfade, musicSorting,
                musicLyrics, particle, pet, language, firstSeen, lastSeen);
    }

    public PlayerDataRecord withPrefixSingle(String value) {
        return new PlayerDataRecord(uuid, username, prefix, prefixType, prefixGradient, value,
                discordEnabled, tpaEnabled, profileSpeakerEnabled, packConfigured, packEnabled,
                musicVolume, musicRadio, musicSpeaker, musicAuto, musicCrossfade, musicSorting,
                musicLyrics, particle, pet, language, firstSeen, lastSeen);
    }

    public PlayerDataRecord withDiscordEnabled(Boolean value) {
        return new PlayerDataRecord(uuid, username, prefix, prefixType, prefixGradient, prefixSingle,
                value, tpaEnabled, profileSpeakerEnabled, packConfigured, packEnabled,
                musicVolume, musicRadio, musicSpeaker, musicAuto, musicCrossfade, musicSorting,
                musicLyrics, particle, pet, language, firstSeen, lastSeen);
    }

    public PlayerDataRecord withTpaEnabled(Boolean value) {
        return new PlayerDataRecord(uuid, username, prefix, prefixType, prefixGradient, prefixSingle,
                discordEnabled, value, profileSpeakerEnabled, packConfigured, packEnabled,
                musicVolume, musicRadio, musicSpeaker, musicAuto, musicCrossfade, musicSorting,
                musicLyrics, particle, pet, language, firstSeen, lastSeen);
    }

    public PlayerDataRecord withProfileSpeakerEnabled(Boolean value) {
        return new PlayerDataRecord(uuid, username, prefix, prefixType, prefixGradient, prefixSingle,
                discordEnabled, tpaEnabled, value, packConfigured, packEnabled,
                musicVolume, musicRadio, musicSpeaker, musicAuto, musicCrossfade, musicSorting,
                musicLyrics, particle, pet, language, firstSeen, lastSeen);
    }

    public PlayerDataRecord withPackPreferences(Boolean configured, Boolean enabled) {
        return new PlayerDataRecord(uuid, username, prefix, prefixType, prefixGradient, prefixSingle,
                discordEnabled, tpaEnabled, profileSpeakerEnabled, configured, enabled,
                musicVolume, musicRadio, musicSpeaker, musicAuto, musicCrossfade, musicSorting,
                musicLyrics, particle, pet, language, firstSeen, lastSeen);
    }

    public PlayerDataRecord withMusicVolume(Integer value) {
        return new PlayerDataRecord(uuid, username, prefix, prefixType, prefixGradient, prefixSingle,
                discordEnabled, tpaEnabled, profileSpeakerEnabled, packConfigured, packEnabled,
                value, musicRadio, musicSpeaker, musicAuto, musicCrossfade, musicSorting,
                musicLyrics, particle, pet, language, firstSeen, lastSeen);
    }

    public PlayerDataRecord withMusicRadio(Boolean value) {
        return new PlayerDataRecord(uuid, username, prefix, prefixType, prefixGradient, prefixSingle,
                discordEnabled, tpaEnabled, profileSpeakerEnabled, packConfigured, packEnabled,
                musicVolume, value, musicSpeaker, musicAuto, musicCrossfade, musicSorting,
                musicLyrics, particle, pet, language, firstSeen, lastSeen);
    }

    public PlayerDataRecord withMusicSpeaker(Boolean value) {
        return new PlayerDataRecord(uuid, username, prefix, prefixType, prefixGradient, prefixSingle,
                discordEnabled, tpaEnabled, profileSpeakerEnabled, packConfigured, packEnabled,
                musicVolume, musicRadio, value, musicAuto, musicCrossfade, musicSorting,
                musicLyrics, particle, pet, language, firstSeen, lastSeen);
    }

    public PlayerDataRecord withMusicAuto(Boolean value) {
        return new PlayerDataRecord(uuid, username, prefix, prefixType, prefixGradient, prefixSingle,
                discordEnabled, tpaEnabled, profileSpeakerEnabled, packConfigured, packEnabled,
                musicVolume, musicRadio, musicSpeaker, value, musicCrossfade, musicSorting,
                musicLyrics, particle, pet, language, firstSeen, lastSeen);
    }

    public PlayerDataRecord withMusicCrossfade(Boolean value) {
        return new PlayerDataRecord(uuid, username, prefix, prefixType, prefixGradient, prefixSingle,
                discordEnabled, tpaEnabled, profileSpeakerEnabled, packConfigured, packEnabled,
                musicVolume, musicRadio, musicSpeaker, musicAuto, value, musicSorting,
                musicLyrics, particle, pet, language, firstSeen, lastSeen);
    }

    public PlayerDataRecord withMusicSorting(String value) {
        return new PlayerDataRecord(uuid, username, prefix, prefixType, prefixGradient, prefixSingle,
                discordEnabled, tpaEnabled, profileSpeakerEnabled, packConfigured, packEnabled,
                musicVolume, musicRadio, musicSpeaker, musicAuto, musicCrossfade, value,
                musicLyrics, particle, pet, language, firstSeen, lastSeen);
    }

    public PlayerDataRecord withMusicLyrics(String value) {
        return new PlayerDataRecord(uuid, username, prefix, prefixType, prefixGradient, prefixSingle,
                discordEnabled, tpaEnabled, profileSpeakerEnabled, packConfigured, packEnabled,
                musicVolume, musicRadio, musicSpeaker, musicAuto, musicCrossfade, musicSorting,
                value, particle, pet, language, firstSeen, lastSeen);
    }

    public PlayerDataRecord withParticle(String value) {
        return new PlayerDataRecord(uuid, username, prefix, prefixType, prefixGradient, prefixSingle,
                discordEnabled, tpaEnabled, profileSpeakerEnabled, packConfigured, packEnabled,
                musicVolume, musicRadio, musicSpeaker, musicAuto, musicCrossfade, musicSorting,
                musicLyrics, value, pet, language, firstSeen, lastSeen);
    }

    public PlayerDataRecord withPet(String value) {
        return new PlayerDataRecord(uuid, username, prefix, prefixType, prefixGradient, prefixSingle,
                discordEnabled, tpaEnabled, profileSpeakerEnabled, packConfigured, packEnabled,
                musicVolume, musicRadio, musicSpeaker, musicAuto, musicCrossfade, musicSorting,
                musicLyrics, particle, value, language, firstSeen, lastSeen);
    }

    public PlayerDataRecord withLanguage(String value) {
        return new PlayerDataRecord(uuid, username, prefix, prefixType, prefixGradient, prefixSingle,
                discordEnabled, tpaEnabled, profileSpeakerEnabled, packConfigured, packEnabled,
                musicVolume, musicRadio, musicSpeaker, musicAuto, musicCrossfade, musicSorting,
                musicLyrics, particle, pet, value, firstSeen, lastSeen);
    }

    public PlayerDataRecord withLoginIdentity(String effectiveUsername, long nowMs) {
        String name = (effectiveUsername != null && !effectiveUsername.isBlank()) ? effectiveUsername : username;
        long nextFirstSeen = firstSeen > 0L ? firstSeen : nowMs;
        long nextLastSeen = Math.max(lastSeen, nowMs);
        return new PlayerDataRecord(uuid, name, prefix, prefixType, prefixGradient, prefixSingle,
                discordEnabled, tpaEnabled, profileSpeakerEnabled, packConfigured, packEnabled,
                musicVolume, musicRadio, musicSpeaker, musicAuto, musicCrossfade, musicSorting,
                musicLyrics, particle, pet, language, nextFirstSeen, nextLastSeen);
    }
}
