package net.gahvila.gahvilacore.Music.engine.events;

import net.gahvila.gahvilacore.Music.engine.model.Song;
import net.gahvila.gahvilacore.Music.engine.player.SongPlayer;

/**
 * Event fired by SongPlayer when musical notes or rhythmic downbeats are processed.
 */
public record MusicBeatEvent(
        SongPlayer player,
        Song song,
        long tick,
        float tempo,
        float energy,
        boolean bassKick,
        boolean highAccent,
        float averagePitch
) {}

