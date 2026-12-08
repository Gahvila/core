package net.gahvila.gahvilacore.pets;

import net.gahvila.gahvilacore.pets.impostor.ImpostorWorldView;

import java.util.ArrayList;
import java.util.List;

/**
 * Per-pet delayed sound scheduler for multi-layered vanilla audio sequences.
 */
public final class PetSoundScheduler {

    private static final int MAX_QUEUED = 36;

    private static final class ScheduledSound {
        int ticksRemaining;
        final String soundKey;
        final float volume;
        final float pitch;
        final double yOffset;

        ScheduledSound(int ticksRemaining, String soundKey, float volume, float pitch, double yOffset) {
            this.ticksRemaining = ticksRemaining;
            this.soundKey = soundKey;
            this.volume = volume;
            this.pitch = pitch;
            this.yOffset = yOffset;
        }
    }

    private final List<ScheduledSound> queue = new ArrayList<>();

    public void emit(
            ImpostorWorldView world,
            String soundKey,
            double x,
            double y,
            double z,
            float scale,
            float volume,
            float pitch,
            double yOffset
    ) {
        if (world == null || soundKey == null || soundKey.isBlank()) {
            return;
        }
        world.playSound(soundKey, x, y + yOffset * scale, z, volume, pitch);
    }

    public void schedule(int delayTicks, String soundKey, float volume, float pitch, double yOffset) {
        if (soundKey == null || soundKey.isBlank()) {
            return;
        }
        if (queue.size() >= MAX_QUEUED) {
            queue.remove(0);
        }
        queue.add(new ScheduledSound(Math.max(0, delayTicks), soundKey, volume, pitch, yOffset));
    }

    public void tick(ImpostorWorldView world, double x, double y, double z, float scale) {
        if (queue.isEmpty() || world == null) {
            return;
        }
        for (int i = queue.size() - 1; i >= 0; i--) {
            ScheduledSound s = queue.get(i);
            if (--s.ticksRemaining <= 0) {
                world.playSound(s.soundKey, x, y + s.yOffset * scale, z, s.volume, s.pitch);
                queue.remove(i);
            }
        }
    }

    public void clear() {
        queue.clear();
    }
}
