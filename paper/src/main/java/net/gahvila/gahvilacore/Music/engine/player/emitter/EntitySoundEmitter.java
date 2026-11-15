package net.gahvila.gahvilacore.Music.engine.player.emitter;

import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.Music.engine.audio.AudioMath;
import net.gahvila.gahvilacore.Music.engine.player.AudioListener;
import net.gahvila.gahvilacore.Music.engine.player.EntityReference;
import net.gahvila.gahvilacore.Music.engine.player.SoundCategory;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Sound emitter bound to an in-game entity reference with musical particle emissions.
 */
public class EntitySoundEmitter extends SoundEmitter {

    public final EntityReference entityReference;
    private volatile Entity cachedEntity;
    private volatile Location lastKnownLocation;
    private final AtomicBoolean isResolving = new AtomicBoolean(false);

    private static class RateLimit {
        long windowStartMs;
        int count;
    }

    private final Map<UUID, RateLimit> rateLimits = new ConcurrentHashMap<>();

    public EntitySoundEmitter(EntityReference entityReference) {
        this.entityReference = entityReference;
        initEntity();
    }

    public EntitySoundEmitter(Entity entity) {
        this(new EntityReference(entity.getEntityId(), entity.getUniqueId()));
        this.cachedEntity = entity;
        this.lastKnownLocation = entity.getLocation();
    }

    private void initEntity() {
        Player player = Bukkit.getPlayer(entityReference.uuid());
        if (player != null) {
            this.cachedEntity = player;
            this.lastKnownLocation = player.getLocation();
        } else if (Bukkit.isPrimaryThread()) {
            Entity entity = Bukkit.getEntity(entityReference.uuid());
            if (entity != null) {
                this.cachedEntity = entity;
                this.lastKnownLocation = entity.getLocation();
            }
        }
    }

    @Override
    public void playSound(
            AudioListener listener,
            String sound,
            SoundCategory category,
            float volume,
            float pitch,
            float panning
    ) {
        if (listener == null) return;
        Player listenerPlayer = Bukkit.getPlayer(listener.uuid());
        if (listenerPlayer == null || !listenerPlayer.isValid()) return;

        Entity sourceEntity = null;

        // 1. Thread-safe O(1) player lookup (covers speaker mode and online player emitters)
        Player sourcePlayer = Bukkit.getPlayer(entityReference.uuid());
        if (sourcePlayer != null && sourcePlayer.isValid()) {
            sourceEntity = sourcePlayer;
            this.cachedEntity = sourcePlayer;
        } else {
            // 2. Check cached entity
            Entity cached = this.cachedEntity;
            if (cached != null && cached.isValid()) {
                sourceEntity = cached;
            } else if (Bukkit.isPrimaryThread()) {
                // Main thread lookup is safe from AsyncCatcher
                sourceEntity = Bukkit.getEntity(entityReference.uuid());
                if (sourceEntity != null) {
                    this.cachedEntity = sourceEntity;
                }
            } else if (isResolving.compareAndSet(false, true)) {
                // Off-thread: never call Bukkit.getEntity directly; request lookup on main thread
                try {
                    Plugin plugin = GahvilaCore.getInstance();
                    if (plugin != null && plugin.isEnabled()) {
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            try {
                                Entity e = Bukkit.getEntity(entityReference.uuid());
                                if (e != null && e.isValid()) {
                                    this.cachedEntity = e;
                                    this.lastKnownLocation = e.getLocation();
                                }
                            } finally {
                                isResolving.set(false);
                            }
                        });
                    } else {
                        isResolving.set(false);
                    }
                } catch (Exception ignored) {
                    isResolving.set(false);
                }
            }
        }

        Location soundLoc;
        if (sourceEntity != null && sourceEntity.isValid()) {
            soundLoc = sourceEntity.getLocation();
            this.lastKnownLocation = soundLoc;
        } else if (this.lastKnownLocation != null) {
            soundLoc = this.lastKnownLocation;
        } else {
            soundLoc = listenerPlayer.getLocation();
        }

        // Particle rate limit: maximum 25 per second, then 1 in 5 chance
        RateLimit rl = rateLimits.computeIfAbsent(listener.uuid(), k -> new RateLimit());
        long now = System.currentTimeMillis();
        if (now - rl.windowStartMs >= 1000) {
            rl.windowStartMs = now;
            rl.count = 0;
        }

        boolean spawnParticle;
        if (rl.count < 25) {
            rl.count++;
            spawnParticle = true;
        } else {
            spawnParticle = ThreadLocalRandom.current().nextInt(5) == 0;
        }

        if (spawnParticle) {
            ThreadLocalRandom rand = ThreadLocalRandom.current();
            double spread = 0.5 + volume * 0.5;
            double height = 1.5 + pitch * 1.0;

            double px = soundLoc.getX() + (rand.nextDouble() - 0.5) * spread;
            double py = soundLoc.getY() + height;
            double pz = soundLoc.getZ() + (rand.nextDouble() - 0.5) * spread;

            listenerPlayer.spawnParticle(Particle.NOTE, px, py, pz, 1);
        }

        org.bukkit.SoundCategory bukkitCat = org.bukkit.SoundCategory.valueOf(category.name());

        Location playLoc = soundLoc;
        if (listenerPlayer.getUniqueId().equals(entityReference.uuid())) {
            Location eyeLoc = listenerPlayer.getEyeLocation();
            AudioMath.StereoOffset offset = AudioMath.computeStereoOffset(eyeLoc.getYaw(), panning);
            playLoc = eyeLoc.clone().add(offset.x(), offset.y(), offset.z());
        }

        listenerPlayer.playSound(playLoc, sound, bukkitCat, volume, pitch);
    }

    @Override
    public void stopSound(AudioListener listener, String sound, SoundCategory category) {
        if (listener == null) return;
        Player player = Bukkit.getPlayer(listener.uuid());
        if (player == null || !player.isValid()) return;

        org.bukkit.SoundCategory bukkitCategory = category != null ? org.bukkit.SoundCategory.valueOf(category.name()) : null;
        if (sound != null && !sound.isBlank()) {
            if (bukkitCategory != null) {
                player.stopSound(sound, bukkitCategory);
            } else {
                player.stopSound(sound);
            }
        } else if (bukkitCategory != null) {
            player.stopSound(bukkitCategory);
        } else {
            player.stopAllSounds();
        }
    }
}
