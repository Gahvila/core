package net.gahvila.gahvilacore.Profiles.Particles.Backend;

import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.Profiles.Particles.Backend.Effect.ParticleStyles;
import net.gahvila.gahvilacore.Profiles.Particles.Backend.Enum.ParticleEffect;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.cacheddata.CachedMetaData;
import net.luckperms.api.model.user.User;
import net.luckperms.api.node.NodeType;
import net.luckperms.api.node.types.MetaNode;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.scheduler.BukkitTask;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class ParticleManager {

    public static final String META_PARTICLE = "gahvila_particle";

    private final GahvilaCore plugin;
    private final Map<UUID, ParticleEffect> activeParticles = new ConcurrentHashMap<>();
    private BukkitTask tickTask;
    private int currentTick = 0;

    public ParticleManager(GahvilaCore plugin) {
        this.plugin = plugin;
    }

    public void startTask(GahvilaCore plugin) {
        if (tickTask != null && !tickTask.isCancelled()) {
            tickTask.cancel();
        }
        // Run every 1 tick (20 times a second - native Minecraft server tickrate)
        tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 1L);
    }

    public void stopTask() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        activeParticles.clear();
        ParticleStyles.clearAll();
    }

    private void tick() {
        if (plugin.getMusicSyncManager() != null) {
            plugin.getMusicSyncManager().tick();
        }

        if (activeParticles.isEmpty()) return;
        currentTick++;

        for (Map.Entry<UUID, ParticleEffect> entry : activeParticles.entrySet()) {
            UUID uuid = entry.getKey();
            ParticleEffect effect = entry.getValue();

            if (effect == null || effect == ParticleEffect.NONE) continue;

            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !player.isOnline()) {
                activeParticles.remove(uuid);
                continue;
            }

            if (player.isDead()) continue;
            if (player.getGameMode() == GameMode.SPECTATOR) continue;
            if (player.isInvisible()) continue;
            if (isVanished(player)) continue;

            try {
                effect.spawn(player, currentTick);
            } catch (Throwable t) {
                // Prevent individual particle errors from breaking the tick loop
            }
        }
    }

    private boolean isVanished(Player player) {
        if (player.hasMetadata("vanished")) {
            for (MetadataValue meta : player.getMetadata("vanished")) {
                if (meta.asBoolean()) return true;
            }
        }
        return false;
    }

    public ParticleEffect getParticle(Player player) {
        if (player == null) return ParticleEffect.NONE;

        ParticleEffect cached = activeParticles.get(player.getUniqueId());
        if (cached != null) {
            return cached;
        }

        // Load from LuckPerms meta
        String metaVal = getMetaValue(player, META_PARTICLE);
        ParticleEffect effect = ParticleEffect.fromString(metaVal);

        if (effect != ParticleEffect.NONE && !hasPermission(player, effect)) {
            effect = ParticleEffect.NONE;
        }

        activeParticles.put(player.getUniqueId(), effect);
        return effect;
    }

    public void setParticle(Player player, ParticleEffect effect) {
        if (player == null) return;
        if (effect == null) effect = ParticleEffect.NONE;

        activeParticles.put(player.getUniqueId(), effect);
        if (effect != ParticleEffect.TAIKAMATTO) {
            ParticleStyles.cleanup(player.getUniqueId());
        }
        setMeta(player, META_PARTICLE, effect == ParticleEffect.NONE ? "none" : effect.getId());
    }

    public void removeParticle(Player player) {
        setParticle(player, ParticleEffect.NONE);
    }

    public boolean hasPermission(Player player, ParticleEffect effect) {
        if (player == null || effect == null || effect == ParticleEffect.NONE) {
            return true;
        }
        return player.hasPermission(effect.getPermissionNode());
    }

    public void loadPlayer(Player player) {
        if (player == null || !player.isOnline()) return;
        getParticle(player);
    }

    public void invalidateCache(UUID uuid) {
        activeParticles.remove(uuid);
        ParticleStyles.cleanup(uuid);
    }

    // --- LuckPerms Helpers ---
    private String getMetaValue(Player player, String key) {
        try {
            LuckPerms api = LuckPermsProvider.get();
            CachedMetaData metaData = api.getPlayerAdapter(Player.class).getMetaData(player);
            return metaData.getMetaValue(key);
        } catch (Throwable t) {
            return null;
        }
    }

    private void setMeta(Player player, String key, String value) {
        try {
            LuckPerms api = LuckPermsProvider.get();
            User user = api.getPlayerAdapter(Player.class).getUser(player);
            MetaNode node = MetaNode.builder(key, value).build();
            user.data().clear(NodeType.META.predicate(mn -> mn.getMetaKey().equals(key)));
            user.data().add(node);
            api.getUserManager().saveUser(user);
        } catch (Throwable t) {
            plugin.getLogger().warning("Failed to save LuckPerms meta for " + player.getName() + ": " + t.getMessage());
        }
    }
}

