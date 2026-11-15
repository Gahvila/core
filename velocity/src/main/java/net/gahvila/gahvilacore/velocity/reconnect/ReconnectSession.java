package net.gahvila.gahvilacore.velocity.reconnect;

import com.velocitypowered.api.event.Continuation;
import com.velocitypowered.api.event.player.KickedFromServerEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.scheduler.ScheduledTask;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Tracks the holding and reconnection state for a player whose backend server went down.
 */
public class ReconnectSession {

    private final UUID playerUuid;
    private final Player player;
    private final RegisteredServer targetServer;
    private final Continuation continuation;
    private final KickedFromServerEvent kickEvent;
    private final long startTime;
    private final double freezeX;
    private final double freezeY;
    private final double freezeZ;
    private final float freezeYaw;
    private final float freezePitch;

    private final AtomicInteger teleportIdGenerator = new AtomicInteger(2000);
    private final AtomicBoolean resumed = new AtomicBoolean(false);

    private volatile long lastKeepAliveId;
    private volatile ScheduledTask heartbeatTask;
    private volatile ScheduledTask pingTask;

    public ReconnectSession(
            UUID playerUuid,
            Player player,
            RegisteredServer targetServer,
            Continuation continuation,
            KickedFromServerEvent kickEvent,
            double freezeX,
            double freezeY,
            double freezeZ,
            float freezeYaw,
            float freezePitch
    ) {
        this.playerUuid = playerUuid;
        this.player = player;
        this.targetServer = targetServer;
        this.continuation = continuation;
        this.kickEvent = kickEvent;
        this.startTime = System.currentTimeMillis();
        this.freezeX = freezeX;
        this.freezeY = freezeY;
        this.freezeZ = freezeZ;
        this.freezeYaw = freezeYaw;
        this.freezePitch = freezePitch;
    }

    public UUID getPlayerUuid() {
        return playerUuid;
    }

    public Player getPlayer() {
        return player;
    }

    public RegisteredServer getTargetServer() {
        return targetServer;
    }

    public Continuation getContinuation() {
        return continuation;
    }

    public KickedFromServerEvent getKickEvent() {
        return kickEvent;
    }

    public long getStartTime() {
        return startTime;
    }

    public double getFreezeX() {
        return freezeX;
    }

    public double getFreezeY() {
        return freezeY;
    }

    public double getFreezeZ() {
        return freezeZ;
    }

    public float getFreezeYaw() {
        return freezeYaw;
    }

    public float getFreezePitch() {
        return freezePitch;
    }

    public int nextTeleportId() {
        return teleportIdGenerator.incrementAndGet();
    }

    public long getLastKeepAliveId() {
        return lastKeepAliveId;
    }

    public void setLastKeepAliveId(long lastKeepAliveId) {
        this.lastKeepAliveId = lastKeepAliveId;
    }

    public void setHeartbeatTask(ScheduledTask heartbeatTask) {
        this.heartbeatTask = heartbeatTask;
    }

    public void setPingTask(ScheduledTask pingTask) {
        this.pingTask = pingTask;
    }

    public boolean markResumed() {
        return resumed.compareAndSet(false, true);
    }

    public boolean isResumed() {
        return resumed.get();
    }

    public void cancelTasks() {
        ScheduledTask ht = this.heartbeatTask;
        if (ht != null) {
            ht.cancel();
            this.heartbeatTask = null;
        }
        ScheduledTask pt = this.pingTask;
        if (pt != null) {
            pt.cancel();
            this.pingTask = null;
        }
    }
}

