package net.gahvila.gahvilacore.music.teto;

import net.gahvila.gahvilacore.music.engine.player.SoundLocation;
import net.kyori.adventure.audience.Audience;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Platform adapter implemented by Paper and Minestom to bridge player lookup,
 * online checks, and spatial range checks into the shared {@link TetoSpeechEngine}.
 */
public interface TetoPlatformAdapter {

    /**
     * Returns {@code true} while the host platform / plugin is enabled and accepting speech playback.
     */
    boolean isActive();

    /**
     * Returns the server-wide Adventure {@link Audience} for global speech calls.
     */
    Audience globalAudience();

    /**
     * Returns whether {@code audience} represents the server-wide global audience.
     */
    default boolean isGlobalAudience(Audience audience) {
        return audience == globalAudience();
    }

    /**
     * Extracts the player's {@link UUID} if {@code member} is a platform player, or {@code null} otherwise.
     */
    @Nullable
    UUID extractPlayerUuid(Audience member);

    /**
     * Returns {@code true} if {@code member} is not a player or is a currently online player.
     */
    boolean isPlayerOnline(Audience member);

    /**
     * Returns {@code true} if {@code member} is within {@code Math.sqrt(rangeSq)} blocks of {@code sourceLocation}.
     */
    boolean isWithinRange(Audience member, SoundLocation sourceLocation, double rangeSq);

    /**
     * Optional platform hook to look up an online player's {@link Audience} by UUID (used by {@code stop(UUID)}).
     */
    @Nullable
    default Audience findPlayerAudience(UUID playerUuid) {
        return null;
    }
}
