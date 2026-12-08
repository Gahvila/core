package net.gahvila.gahvilacore.pets;

import net.gahvila.gahvilacore.pets.impostor.ImpostorViewer;
import net.gahvila.gahvilacore.pets.impostor.ImpostorWorldView;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Stateful per-player live companion pet instance updated at 20 Hz (1 tick = 0.05s)
 * with committed 3D A* pathfinding, direct line-of-sight shortcuts, parabolic hops,
 * snow sliding, distance-synced rolling, and layered spatial footsteps &amp; ambient audio.
 */
public final class PetInstance {

    private static final double DT_SEC = 0.05;
    private static final double EARSHOT_RADIUS = 16.0;
    private static final int ASTAR_MAX_EXPANSIONS = 720;
    private static final double BALL_GRAVITY = 22.0;
    private static final double BALL_RADIUS = 0.42;
    private static final double BALL_COLLISION_HALF = 0.36;
    private static final double BALL_COLLISION_HEIGHT = 0.78;
    private static final double PLAYER_COLLISION_RADIUS = 0.34;
    private static final double KICK_HIT_RADIUS = 0.62;
    private static final double KICK_MAX_REACH = 4.0;

    private final UUID ownerId;
    private final PetDefinition definition;
    private final PetRenderer renderer;
    private final PetSoundScheduler soundScheduler = new PetSoundScheduler();

    private @Nullable String worldKey;
    private boolean initialized = false;
    private double x;
    private double y;
    private double z;
    private float yawDeg;

    private PetAnimationState state = PetAnimationState.IDLE;
    private float animTimeSec = 0f;
    private double rollPhase = 0.0;
    private boolean moving = false;
    private int idleTicks = 0;

    // Rolling-ball physics state (used when profile.syncWalkAnimToDistance() is true)
    private double velX = 0.0;
    private double velY = 0.0;
    private double velZ = 0.0;
    private boolean ballGrounded = true;
    private double ballRollHeadingX = 0.0;
    private double ballRollHeadingZ = 1.0;
    private double rollAngularSpeed = 0.0;
    private double rollSoundDistAccum = 0.0;
    private int ballTurnHopTicksLeft = 0;
    private int ballTurnHopTicksTotal = 0;
    private double ballTurnHopBaseY = 0.0;
    private double ballTurnHopHeight = 0.28;
    private float ballTurnHopStartYaw = 0f;
    private float ballTurnHopDeltaYaw = 0f;
    private double ballTurnHopStartRoll = 0.0;
    private double ballTurnHopDeltaRoll = 0.0;
    private int ballTurnHopCooldown = 0;
    private int ballKickCoastTicks = 0;
    private int ballCollisionSoundCooldown = 0;
    private final Map<UUID, double[]> prevViewerPos = new HashMap<>();

    // Owner trail direction (immune to camera rotation when player stands still)
    private double lastOwnerSampleX;
    private double lastOwnerSampleZ;
    private double ownerMoveDirX = 0.0;
    private double ownerMoveDirZ = 1.0;

    // Committed goal & A* navigation state
    private boolean hasCommittedGoal = false;
    private double committedGoalX;
    private double committedGoalY;
    private double committedGoalZ;
    private double lastGoalOwnerX;
    private double lastGoalOwnerY;
    private double lastGoalOwnerZ;

    private final Deque<PetPathfinder.Waypoint> waypoints = new ArrayDeque<>();
    private int repathCooldownTicks = 0;
    private int unreachableTicks = 0;
    private double stuckCheckX;
    private double stuckCheckY;
    private double stuckCheckZ;
    private int stuckCheckTicks = 0;

    // Parabolic hop state
    private int hopTicksTotal = 0;
    private int hopTicksLeft = 0;
    private double hopStartX;
    private double hopStartY;
    private double hopStartZ;
    private double hopEndX;
    private double hopEndY;
    private double hopEndZ;
    private double hopArcHeight = 0.38;
    private double walkerVelY = 0.0;
    private boolean wasInWater = false;
    private double speakerBeatPhase = 0.0;
    private int speakerHopCooldown = 0;
    private @Nullable PetSpeakerCue activeSpeakerCue = null;

    // Audio cadence timers
    private int footstepTick = 0;
    private int slideLoopTick = 0;
    private int swimSoundTick = 0;
    private int sleepSnoreTicksLeft = 120;
    private int candleAmbientTicksLeft = 140;
    private long lastIdleChirpMs = 0L;
    private long lastYawnMs = 0L;

    public PetInstance(UUID ownerId, PetDefinition definition, PetRenderer renderer) {
        this.ownerId = ownerId;
        this.definition = definition;
        this.renderer = renderer;
    }

    public PetDefinition getDefinition() {
        return definition;
    }

    boolean isRollingBallReady() {
        return initialized && worldKey != null && definition.behaviorProfile().syncWalkAnimToDistance();
    }

    boolean reactsToSpeaker() {
        return definition.visualSpec() instanceof PetVisualSpec.DisplayModelVisualSpec
                || definition.visualSpec() instanceof PetVisualSpec.PlayerNpcVisualSpec;
    }

    @Nullable String getWorldKey() {
        return worldKey;
    }

    double getX() {
        return x;
    }

    double getY() {
        return y;
    }

    double getZ() {
        return z;
    }

    public void tick(PetOwnerSnapshot owner, ImpostorWorldView world) {
        tick(owner, world, null);
    }

    public void tick(PetOwnerSnapshot owner, ImpostorWorldView world, @Nullable PetSpeakerCue speakerCue) {
        PetBehaviorProfile profile = definition.behaviorProfile();
        PetSoundProfile sounds = definition.soundProfile();
        float scale = resolveScale();
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        boolean teleported = false;
        this.activeSpeakerCue = reactsToSpeaker() ? speakerCue : null;
        if (speakerHopCooldown > 0) {
            speakerHopCooldown--;
        }
        if (this.activeSpeakerCue != null) {
            double beatsPerSec = Math.max(0.85, Math.min(1.65, this.activeSpeakerCue.tempo() / 12.0));
            speakerBeatPhase += beatsPerSec * DT_SEC;
        }

        updateOwnerMovementTrail(owner);

        if (!initialized || worldKey == null || !worldKey.equals(owner.worldKey())) {
            if (worldKey != null && !worldKey.equals(owner.worldKey())) {
                renderer.despawnAll();
            }
            snapNearOwner(owner, world, profile);
            initialized = true;
            worldKey = owner.worldKey();
            teleported = true;
        } else {
            double distToOwner = Math.hypot(owner.x() - x, owner.z() - z);
            double verticalGap = Math.abs(owner.y() - y);
            double effTeleportDist = ballKickCoastTicks > 0
                    ? Math.max(profile.teleportDist(), 36.0)
                    : profile.teleportDist();
            double effVerticalGap = ballKickCoastTicks > 0
                    ? 18.0
                    : Math.max(9.0, profile.teleportDist() * 0.65);
            if (distToOwner > effTeleportDist
                    || verticalGap > effVerticalGap
                    || unreachableTicks > 100) {
                snapNearOwner(owner, world, profile);
                teleported = true;
            }
        }

        double prevX = this.x;
        double prevZ = this.z;

        if (teleported) {
            clearNavigation();
            clearHop();
            soundScheduler.clear();
            this.state = PetAnimationState.IDLE;
            this.animTimeSec = 0f;
            resetBallPhysics();
            this.moving = false;
            this.idleTicks = 0;
        } else {
            stepBehavior(owner, world, profile, sounds, scale, rng);
        }

        boolean listenerNearby = hasNearbyListener(world, EARSHOT_RADIUS);
        if (listenerNearby) {
            if (--candleAmbientTicksLeft <= 0) {
                candleAmbientTicksLeft = rng.nextInt(150, 245);
                sounds.playCandleAmbient(world, soundScheduler, x, y, z, scale, rng);
            }
            soundScheduler.tick(world, x, y, z, scale);
        } else {
            soundScheduler.clear();
        }

        if (state == PetAnimationState.EMOTE && activeSpeakerCue != null) {
            animTimeSec = (float) speakerBeatPhase;
        } else if (profile.syncWalkAnimToDistance()
                && (state == PetAnimationState.WALK || state == PetAnimationState.SLIDE || state == PetAnimationState.JUMP)
                && profile.rollCycleMeters() > 0.1) {
            if (owner.flying()) {
                double distMoved = Math.hypot(x - prevX, z - prevZ);
                rollPhase = (rollPhase + distMoved / profile.rollCycleMeters()) % 1.0;
            }
            animTimeSec = (float) rollPhase;
        } else {
            animTimeSec += (float) DT_SEC;
        }

        renderer.syncAndRender(world, x, y, z, yawDeg, state, animTimeSec, teleported);
    }

    public void removeViewer(UUID viewerId) {
        if (viewerId != null) {
            prevViewerPos.remove(viewerId);
        }
        renderer.removeViewer(viewerId);
    }

    public void despawn() {
        clearNavigation();
        clearHop();
        resetBallPhysics();
        wasInWater = false;
        swimSoundTick = 0;
        speakerBeatPhase = 0.0;
        speakerHopCooldown = 0;
        activeSpeakerCue = null;
        prevViewerPos.clear();
        soundScheduler.clear();
        renderer.despawnAll();
        initialized = false;
    }

    public boolean tryKick(
            ImpostorWorldView world,
            UUID kickerId,
            double eyeX,
            double eyeY,
            double eyeZ,
            double dirX,
            double dirY,
            double dirZ,
            boolean sprinting
    ) {
        if (!isRollingBallReady()) {
            return false;
        }
        double dLen = Math.sqrt(dirX * dirX + dirY * dirY + dirZ * dirZ);
        if (dLen < 1e-6) {
            return false;
        }
        dirX /= dLen;
        dirY /= dLen;
        dirZ /= dLen;

        // 3D ray-sphere test against Verity's body center (x, y + BALL_RADIUS, z)
        double ox = eyeX - this.x;
        double oy = eyeY - (this.y + BALL_RADIUS);
        double oz = eyeZ - this.z;
        double b = ox * dirX + oy * dirY + oz * dirZ;
        double c = ox * ox + oy * oy + oz * oz - KICK_HIT_RADIUS * KICK_HIT_RADIUS;
        double disc = b * b - c;
        if (disc < 0.0) {
            return false;
        }
        double sqrtDisc = Math.sqrt(disc);
        double tHit = -b - sqrtDisc;
        if (tHit < 0.0) {
            if (-b + sqrtDisc < 0.0) {
                return false;
            }
            tHit = 0.0;
        }
        if (tHit > KICK_MAX_REACH) {
            return false;
        }

        double hx = dirX;
        double hz = dirZ;
        double hLen = Math.hypot(hx, hz);
        if (hLen < 0.08) {
            hx = this.x - eyeX;
            hz = this.z - eyeZ;
            hLen = Math.hypot(hx, hz);
        }
        if (hLen < 1e-4) {
            hx = ballRollHeadingX;
            hz = ballRollHeadingZ;
        } else {
            hx /= hLen;
            hz /= hLen;
        }

        double horizKick = sprinting ? 13.5 : 10.2;
        double loftY = Math.max(2.4, Math.min(8.8, 3.8 + dirY * 6.8));

        velX = hx * horizKick;
        velZ = hz * horizKick;
        velY = loftY;
        ballGrounded = false;
        ballTurnHopTicksLeft = 0;
        moving = false;
        clearNavigation();
        idleTicks = 0;
        ballKickCoastTicks = 55;
        ballCollisionSoundCooldown = 4;

        ballRollHeadingX = hx;
        ballRollHeadingZ = hz;
        yawDeg = (float) Math.toDegrees(Math.atan2(hx, hz));
        double cycle = Math.max(0.5, definition.behaviorProfile().rollCycleMeters());
        rollAngularSpeed = horizKick / cycle;
        setState(PetAnimationState.WALK);

        if (world != null && hasNearbyListener(world, EARSHOT_RADIUS)) {
            definition.soundProfile().playKick(world, soundScheduler, x, y, z, resolveScale(), ThreadLocalRandom.current());
        }
        return true;
    }

    private void updateOwnerMovementTrail(PetOwnerSnapshot owner) {
        if (!initialized) {
            lastOwnerSampleX = owner.x();
            lastOwnerSampleZ = owner.z();
            double rad = Math.toRadians(owner.yawDeg());
            ownerMoveDirX = -Math.sin(rad);
            ownerMoveDirZ = Math.cos(rad);
            return;
        }
        double dx = owner.x() - lastOwnerSampleX;
        double dz = owner.z() - lastOwnerSampleZ;
        double moved = Math.hypot(dx, dz);
        if (moved > 0.15) {
            ownerMoveDirX = dx / moved;
            ownerMoveDirZ = dz / moved;
            lastOwnerSampleX = owner.x();
            lastOwnerSampleZ = owner.z();
        }
    }

    private void stepBehavior(
            PetOwnerSnapshot owner,
            ImpostorWorldView world,
            PetBehaviorProfile profile,
            PetSoundProfile sounds,
            float scale,
            ThreadLocalRandom rng
    ) {
        if (hopTicksLeft > 0) {
            stepParabolicHop(world, sounds, scale, rng);
            return;
        }

        if (repathCooldownTicks > 0) {
            repathCooldownTicks--;
        }

        double dxOwner = owner.x() - x;
        double dzOwner = owner.z() - z;
        double distOwnerHoriz = Math.hypot(dxOwner, dzOwner);
        double dyOwner = Math.abs(owner.y() - y);
        double distOwner3D = Math.hypot(distOwnerHoriz, dyOwner);

        if (owner.flying()) {
            clearNavigation();
            stepFlyingFollow(owner, profile, distOwnerHoriz);
            return;
        }

        if (profile.syncWalkAnimToDistance()) {
            stepRollingBallBehavior(
                    owner, world, profile, sounds, scale,
                    dxOwner, dzOwner, distOwnerHoriz, dyOwner, distOwner3D, rng
            );
            return;
        }

        if (stepWalkerGravity(owner, world, profile, sounds, scale, dxOwner, dzOwner, distOwnerHoriz, rng)) {
            return;
        }

        boolean shouldMove = moving
                ? (distOwner3D > profile.followStopDist() && (!hasCommittedGoal
                || Math.hypot(committedGoalX - x, committedGoalZ - z) > 0.45
                || Math.abs(committedGoalY - y) > 0.90))
                : (distOwnerHoriz > profile.followStartDist() || dyOwner > 1.65);

        if (!shouldMove) {
            stepIdleOrRest(owner, world, profile, sounds, scale, dxOwner, dzOwner, distOwnerHoriz, rng);
            return;
        }

        boolean wakingFromRest = !moving && (state == PetAnimationState.NAP || state == PetAnimationState.SLEEP);
        if (wakingFromRest && hasNearbyListener(world, EARSHOT_RADIUS)) {
            sounds.playWake(world, soundScheduler, x, y, z, scale, rng);
        }

        boolean justStarted = !moving;
        moving = true;
        idleTicks = 0;

        // Only refresh committed goal when just starting OR when owner's actual position moved > 2.1m
        double ownerMovedFromGoalSq = distSq(owner.x(), owner.y(), owner.z(), lastGoalOwnerX, lastGoalOwnerY, lastGoalOwnerZ);
        if (!hasCommittedGoal || justStarted || (repathCooldownTicks <= 0 && ownerMovedFromGoalSq > 2.1 * 2.1)) {
            PetPathfinder.Waypoint target = resolveFollowTarget(owner, world, profile);
            committedGoalX = target.x();
            committedGoalY = target.y();
            committedGoalZ = target.z();
            lastGoalOwnerX = owner.x();
            lastGoalOwnerY = owner.y();
            lastGoalOwnerZ = owner.z();
            hasCommittedGoal = true;

            if (PetPathfinder.hasFlatOrGentleLineOfSight(world, x, y, z, committedGoalX, committedGoalY, committedGoalZ)) {
                waypoints.clear();
                repathCooldownTicks = 12;
            } else {
                computeAndQueuePath(world, target);
            }
        }

        // Periodic stuck detector
        if (++stuckCheckTicks >= 25) {
            double progressSq = distSq(x, y, z, stuckCheckX, stuckCheckY, stuckCheckZ);
            stuckCheckX = x;
            stuckCheckY = y;
            stuckCheckZ = z;
            stuckCheckTicks = 0;
            if (progressSq < 0.40 * 0.40) {
                PetPathfinder.Waypoint freshGoal = resolveFollowTarget(owner, world, profile);
                committedGoalX = freshGoal.x();
                committedGoalY = freshGoal.y();
                committedGoalZ = freshGoal.z();
                computeAndQueuePath(world, freshGoal);
                unreachableTicks += 25;
            } else {
                unreachableTicks = 0;
            }
        }

        // Advance waypoints cleanly without popping ledge step-up targets early
        while (!waypoints.isEmpty()) {
            PetPathfinder.Waypoint wp = waypoints.peekFirst();
            double wpDistSq = (wp.x() - x) * (wp.x() - x) + (wp.z() - z) * (wp.z() - z);
            double thresh = waypoints.size() > 1 ? 0.42 : 0.55;
            if (wpDistSq <= thresh * thresh && Math.abs(y - wp.y()) <= 0.45) {
                waypoints.pollFirst();
            } else {
                break;
            }
        }

        double distGoal = Math.hypot(committedGoalX - x, committedGoalZ - z);
        if (waypoints.isEmpty() && repathCooldownTicks <= 0
                && (distGoal > 0.65 || Math.abs(committedGoalY - y) > 0.55)
                && !PetPathfinder.hasFlatOrGentleLineOfSight(world, x, y, z, committedGoalX, committedGoalY, committedGoalZ)) {
            computeAndQueuePath(world, new PetPathfinder.Waypoint(committedGoalX, committedGoalY, committedGoalZ));
        }

        PetPathfinder.Waypoint stepTarget = !waypoints.isEmpty()
                ? waypoints.peekFirst()
                : new PetPathfinder.Waypoint(committedGoalX, committedGoalY, committedGoalZ);

        double dx = stepTarget.x() - x;
        double dz = stepTarget.z() - z;
        double dist = Math.hypot(dx, dz);
        if (dist < 1e-4) {
            return;
        }

        boolean sprinting = distOwner3D > 5.0;
        double baseSpeed = sprinting
                ? profile.sprintSpeed()
                : profile.walkSpeed() + (profile.sprintSpeed() - profile.walkSpeed())
                * Math.max(0.0, Math.min(1.0, (distOwnerHoriz - 2.6) / 2.6));

        int bxCur = (int) Math.floor(x);
        int byCur = (int) Math.floor(y + 0.05);
        int bzCur = (int) Math.floor(z);
        boolean inWater = isPositionInWater(world, x, y, z);
        boolean onSnow = !inWater && world.isSnowyOrIcy(bxCur, byCur, bzCur);

        double dyGoal = stepTarget.y() - y;
        boolean canSlide = !inWater && profile.allowBalloonNap() && onSnow && !sprinting && dyGoal <= 0.10 && distOwnerHoriz > 2.4;
        boolean sliding = !inWater && profile.allowBalloonNap()
                && ((state == PetAnimationState.SLIDE) ? (onSnow && dyGoal <= 0.15) : (canSlide && dist > 1.6));

        double speed = sliding ? Math.min(profile.sprintSpeed(), baseSpeed * 1.28) : baseSpeed;
        if (inWater) {
            speed *= 0.75;
        }
        double stepDist = Math.min(dist, speed * DT_SEC);
        double dirX = dx / dist;
        double dirZ = dz / dist;

        double halfW = Math.max(0.16, Math.min(0.26, 0.28 * scale));
        double bodyH = Math.max(0.82, Math.min(1.10, 1.80 * scale));
        double candX = x + dirX * stepDist;
        double candZ = z + dirZ * stepDist;
        double nextY = PetPathfinder.findWalkableSurfaceAt(world, (int) Math.floor(candX), y, (int) Math.floor(candZ));

        // Corner/axis fallback so grazing a wall pixel does NOT discard a valid committed A* waypoint
        if (Double.isNaN(nextY)) {
            double yX = PetPathfinder.findWalkableSurfaceAt(world, (int) Math.floor(candX), y, (int) Math.floor(z));
            double yZ = PetPathfinder.findWalkableSurfaceAt(world, (int) Math.floor(x), y, (int) Math.floor(candZ));
            if (!Double.isNaN(yX)) {
                candZ = z;
                nextY = yX;
                dirX = Math.signum(dx);
                dirZ = 0.0;
            } else if (!Double.isNaN(yZ)) {
                candX = x;
                nextY = yZ;
                dirX = 0.0;
                dirZ = Math.signum(dz);
            } else {
                double wpY = PetPathfinder.findWalkableSurfaceAt(
                        world, (int) Math.floor(stepTarget.x()), y, (int) Math.floor(stepTarget.z()));
                if (dist <= 1.55 && !Double.isNaN(wpY) && Math.abs(wpY - y) <= 1.28) {
                    startParabolicHop(world, sounds, scale, stepTarget.x(), wpY, stepTarget.z(),
                            wpY >= y ? 0.34 : 0.05, rng);
                    return;
                }
                if (repathCooldownTicks <= 0) {
                    computeAndQueuePath(world, new PetPathfinder.Waypoint(committedGoalX, committedGoalY, committedGoalZ));
                    unreachableTicks += 6;
                } else {
                    unreachableTicks += 3;
                }
                return;
            }
        }

        float targetYaw = (float) Math.toDegrees(Math.atan2(dirX, dirZ));
        yawDeg = approachAngle(yawDeg, targetYaw, sliding ? 14.0f : 22.0f);

        double dy = nextY - y;
        if (dy > 0.62 || dy < -0.62) {
            double targetLandX;
            double targetLandZ;
            if (dist <= 1.55 && Math.abs(stepTarget.y() - nextY) <= 0.35) {
                targetLandX = stepTarget.x();
                targetLandZ = stepTarget.z();
            } else {
                targetLandX = Math.floor(candX) + 0.5;
                targetLandZ = Math.floor(candZ) + 0.5;
            }
            double targetLandY = PetPathfinder.findWalkableSurfaceAt(
                    world, (int) Math.floor(targetLandX), y, (int) Math.floor(targetLandZ));
            if (Double.isNaN(targetLandY) || Math.abs(targetLandY - y) > 1.28) {
                targetLandX = candX;
                targetLandY = nextY;
                targetLandZ = candZ;
            }
            startParabolicHop(world, sounds, scale, targetLandX, targetLandY, targetLandZ,
                    dy > 0 ? 0.34 : 0.05, rng);
            return;
        }

        if (!inWater && profile.allowBalloonNap() && !sliding && !sprinting && dist > 1.5
                && Math.abs(dy) < 0.20 && rng.nextInt(185) == 0) {
            double hx = x + dirX * 0.80;
            double hz = z + dirZ * 0.80;
            double hy = PetPathfinder.findWalkableSurfaceAt(world, (int) Math.floor(hx), y, (int) Math.floor(hz));
            if (!Double.isNaN(hy) && Math.abs(hy - y) <= 0.55) {
                startParabolicHop(world, sounds, scale, hx, hy, hz, 0.36, rng);
                return;
            }
        }

        double clipBaseY = Math.max(y, nextY) + 0.03;
        double reqDx = candX - x;
        double reqDz = candZ - z;
        double actDx = world.clipMovementX(x - halfW, clipBaseY, z - halfW, x + halfW, clipBaseY + bodyH, z + halfW, reqDx);
        double movedX = x + actDx;
        double actDz = world.clipMovementZ(movedX - halfW, clipBaseY, z - halfW, movedX + halfW, clipBaseY + bodyH, z + halfW, reqDz);
        double movedZ = z + actDz;
        double actualMoved = Math.hypot(actDx, actDz);

        if (actualMoved < stepDist * 0.25 && stepDist > 0.02) {
            double wpY = PetPathfinder.findWalkableSurfaceAt(
                    world, (int) Math.floor(stepTarget.x()), y, (int) Math.floor(stepTarget.z()));
            if (dist <= 1.55 && !Double.isNaN(wpY) && wpY - y > 0.55 && wpY - y <= 1.28) {
                startParabolicHop(world, sounds, scale, stepTarget.x(), wpY, stepTarget.z(), 0.34, rng);
                return;
            }
            if (repathCooldownTicks <= 0) {
                computeAndQueuePath(world, new PetPathfinder.Waypoint(committedGoalX, committedGoalY, committedGoalZ));
                unreachableTicks += 5;
            }
            return;
        }

        double finalY = PetPathfinder.findWalkableSurfaceAt(world, (int) Math.floor(movedX), y, (int) Math.floor(movedZ));
        if (Double.isNaN(finalY)) {
            finalY = nextY;
        }
        double fdy = finalY - y;
        double smoothedY = Math.abs(fdy) < 0.04
                ? finalY
                : y + Math.copySign(Math.min(Math.abs(fdy), 0.32), fdy);
        this.x = movedX;
        this.y = smoothedY;
        this.z = movedZ;

        if (sliding) {
            boolean enteredSlide = this.state != PetAnimationState.SLIDE;
            setState(PetAnimationState.SLIDE);
            if (enteredSlide && hasNearbyListener(world, EARSHOT_RADIUS)) {
                sounds.playSlideStart(world, soundScheduler, x, y, z, scale, rng);
            }
            if (++slideLoopTick >= 6) {
                slideLoopTick = 0;
                if (hasNearbyListener(world, EARSHOT_RADIUS)) {
                    sounds.playSlideLoop(world, soundScheduler, x, y, z, scale, rng);
                }
            }
        } else {
            setState(PetAnimationState.WALK);
            if (inWater || isPositionInWater(world, x, y, z)) {
                if (++swimSoundTick >= 9) {
                    swimSoundTick = 0;
                    if (hasNearbyListener(world, EARSHOT_RADIUS)) {
                        world.playSound("minecraft:entity.generic.swim", x, y, z, 0.20f, 1.05f + rng.nextFloat() * 0.20f);
                    }
                }
            } else {
                int stepCadence = sprinting ? 5 : 7;
                if (++footstepTick >= stepCadence) {
                    footstepTick = 0;
                    if (hasNearbyListener(world, EARSHOT_RADIUS)) {
                        sounds.playFootstep(world, soundScheduler, x, y, z, scale, onSnow, rng);
                    }
                }
            }
        }
    }

    private void stepIdleOrRest(
            PetOwnerSnapshot owner,
            ImpostorWorldView world,
            PetBehaviorProfile profile,
            PetSoundProfile sounds,
            float scale,
            double dxOwner,
            double dzOwner,
            double distOwnerHoriz,
            ThreadLocalRandom rng
    ) {
        if (moving) {
            moving = false;
            clearNavigation();
            unreachableTicks = 0;
            footstepTick = 0;
            slideLoopTick = 0;
            if (profile.allowBalloonNap()) {
                yawDeg = PetPathfinder.chooseTailSafeYaw(world, x, y, z, yawDeg);
            }
        }
        settleOnGround(world, profile);

        if (isPositionInWater(world, x, y, z)) {
            idleTicks = 0;
            if (activeSpeakerCue != null) {
                double sdx = activeSpeakerCue.speakerX() - x;
                double sdz = activeSpeakerCue.speakerZ() - z;
                if (sdx * sdx + sdz * sdz > 0.12) {
                    float speakerYaw = (float) Math.toDegrees(Math.atan2(sdx, sdz));
                    yawDeg = approachAngle(yawDeg, speakerYaw, 14.0f);
                }
                setState(PetAnimationState.EMOTE);
                return;
            }
            setState(PetAnimationState.IDLE);
            if (!profile.syncWalkAnimToDistance() && distOwnerHoriz > 0.35) {
                float lookYaw = (float) Math.toDegrees(Math.atan2(dxOwner, dzOwner));
                yawDeg = approachAngle(yawDeg, lookYaw, 8.0f);
            }
            return;
        }

        if (activeSpeakerCue != null) {
            idleTicks = 0;
            double sdx = activeSpeakerCue.speakerX() - x;
            double sdz = activeSpeakerCue.speakerZ() - z;
            if (sdx * sdx + sdz * sdz > 0.12) {
                float speakerYaw = (float) Math.toDegrees(Math.atan2(sdx, sdz));
                yawDeg = approachAngle(yawDeg, speakerYaw, 14.0f);
            }
            setState(PetAnimationState.EMOTE);
            if (!profile.syncWalkAnimToDistance()
                    && speakerHopCooldown <= 0
                    && activeSpeakerCue.bassKick()
                    && activeSpeakerCue.energy() >= 0.55) {
                startParabolicHop(world, sounds, scale, x, y, z, 0.34, rng);
                speakerHopCooldown = 34;
            }
            return;
        }

        idleTicks++;
        if (idleTicks >= profile.sleepAfterTicks()) {
            if (state != PetAnimationState.SLEEP) {
                boolean wasNapping = (state == PetAnimationState.NAP);
                if (profile.allowBalloonNap()) {
                    yawDeg = PetPathfinder.chooseTailSafeYaw(world, x, y, z, yawDeg);
                }
                setState(PetAnimationState.SLEEP);
                if (!wasNapping && hasNearbyListener(world, EARSHOT_RADIUS)) {
                    sounds.playEnterSleep(world, soundScheduler, x, y, z, scale, rng);
                }
                sleepSnoreTicksLeft = rng.nextInt(105, 175);
            } else if (--sleepSnoreTicksLeft <= 0) {
                sleepSnoreTicksLeft = rng.nextInt(105, 175);
                if (hasNearbyListener(world, EARSHOT_RADIUS)) {
                    sounds.playSnoreOrPurr(world, soundScheduler, x, y, z, scale, rng);
                }
            }
            return;
        }

        if (idleTicks >= profile.napAfterTicks()) {
            if (state != PetAnimationState.NAP && state != PetAnimationState.SLEEP) {
                if (profile.allowBalloonNap()) {
                    yawDeg = PetPathfinder.chooseTailSafeYaw(world, x, y, z, yawDeg);
                }
                boolean balloon = profile.allowBalloonNap()
                        && PetPathfinder.hasBalloonHeadroom(world, x, y, z)
                        && rng.nextDouble() < 0.45;
                setState(balloon ? PetAnimationState.NAP : PetAnimationState.SLEEP);
                if (hasNearbyListener(world, EARSHOT_RADIUS)) {
                    if (balloon) {
                        sounds.playEnterNap(world, soundScheduler, x, y, z, scale, rng);
                    } else {
                        sounds.playEnterSleep(world, soundScheduler, x, y, z, scale, rng);
                    }
                }
                sleepSnoreTicksLeft = rng.nextInt(105, 175);
            } else if (--sleepSnoreTicksLeft <= 0) {
                sleepSnoreTicksLeft = rng.nextInt(105, 175);
                if (hasNearbyListener(world, EARSHOT_RADIUS)) {
                    sounds.playSnoreOrPurr(world, soundScheduler, x, y, z, scale, rng);
                }
            }
            return;
        }

        if (idleTicks == profile.napAfterTicks() - 35 && hasNearbyListener(world, EARSHOT_RADIUS)) {
            long now = System.currentTimeMillis();
            if ((now - lastYawnMs) > 20_000L) {
                lastYawnMs = now;
                sounds.playYawn(world, soundScheduler, x, y, z, scale, rng);
            }
        }

        if (idleTicks >= profile.idleLongAfterTicks() && ((idleTicks / 80) % 2 == 1)) {
            boolean enteredLong = state != PetAnimationState.IDLE_LONG;
            setState(PetAnimationState.IDLE_LONG);
            if (enteredLong && rng.nextDouble() < 0.35 && hasNearbyListener(world, EARSHOT_RADIUS)) {
                long now = System.currentTimeMillis();
                if ((now - lastIdleChirpMs) > 16_000L) {
                    lastIdleChirpMs = now;
                    sounds.playIdleChirp(world, soundScheduler, x, y, z, scale, rng);
                }
            }
        } else {
            setState(PetAnimationState.IDLE);
        }

        if (!profile.syncWalkAnimToDistance() && distOwnerHoriz > 0.35) {
            float lookYaw = (float) Math.toDegrees(Math.atan2(dxOwner, dzOwner));
            yawDeg = approachAngle(yawDeg, lookYaw, 8.0f);
        }
    }

    private void stepFlyingFollow(
            PetOwnerSnapshot owner,
            PetBehaviorProfile profile,
            double distOwnerHoriz
    ) {
        this.walkerVelY = 0.0;
        double targetX = computeTrailOffsetX(owner, profile);
        double targetZ = computeTrailOffsetZ(owner, profile);
        double dxTarget = targetX - x;
        double dzTarget = targetZ - z;
        double distTarget = Math.hypot(dxTarget, dzTarget);
        double targetY = owner.y() + 0.35;
        double dy = targetY - y;
        y += Math.max(-0.4, Math.min(0.4, dy * 0.25));

        boolean shouldMove = moving
                ? (distOwnerHoriz > profile.followStopDist() && distTarget > 0.45)
                : (distOwnerHoriz > profile.followStartDist());

        if (!shouldMove && Math.abs(dy) < 0.25) {
            moving = false;
            resetBallPhysics();
            idleTicks++;
            setState(PetAnimationState.IDLE);
            double dxOwner = owner.x() - x;
            double dzOwner = owner.z() - z;
            if (Math.hypot(dxOwner, dzOwner) > 0.35) {
                float lookYaw = (float) Math.toDegrees(Math.atan2(dxOwner, dzOwner));
                yawDeg = approachAngle(yawDeg, lookYaw, 10.0f);
            }
            return;
        }

        moving = true;
        idleTicks = 0;
        unreachableTicks = 0;
        if (distTarget > 0.15) {
            double speed = Math.max(profile.walkSpeed(), Math.min(profile.sprintSpeed() * 1.4, distTarget * 2.5));
            double step = Math.min(distTarget, speed * DT_SEC);
            double ux = dxTarget / distTarget;
            double uz = dzTarget / distTarget;
            x += ux * step;
            z += uz * step;
            float moveYaw = (float) Math.toDegrees(Math.atan2(ux, uz));
            yawDeg = approachAngle(yawDeg, moveYaw, 20.0f);
        }
        setState(PetAnimationState.WALK);
    }

    private void computeAndQueuePath(ImpostorWorldView world, PetPathfinder.Waypoint goal) {
        List<PetPathfinder.Waypoint> path = PetPathfinder.findPathAStar(
                world, x, y, z, goal.x(), goal.y(), goal.z(), 0.75, ASTAR_MAX_EXPANSIONS
        );
        waypoints.clear();
        if (path != null && !path.isEmpty()) {
            // Skip redundant leading waypoint that sits almost on top of the pet
            int startIdx = 0;
            if (path.size() > 1) {
                PetPathfinder.Waypoint first = path.get(0);
                if (Math.hypot(first.x() - x, first.z() - z) < 0.42 && Math.abs(first.y() - y) <= 0.45) {
                    startIdx = 1;
                }
            }
            for (int i = startIdx; i < path.size(); i++) {
                waypoints.add(path.get(i));
            }
            repathCooldownTicks = 12;
        } else {
            repathCooldownTicks = 12;
            double distGoal = Math.hypot(goal.x() - x, goal.z() - z);
            if (distGoal > 1.45) {
                unreachableTicks += 8;
            }
        }
    }

    private PetPathfinder.Waypoint resolveFollowTarget(
            PetOwnerSnapshot owner,
            ImpostorWorldView world,
            PetBehaviorProfile profile
    ) {
        double ownerSurfY = PetPathfinder.snapToFloor(world, owner.x(), owner.y(), owner.z());
        double prefX = computeTrailOffsetX(owner, profile);
        double prefZ = computeTrailOffsetZ(owner, profile);
        double prefY = PetPathfinder.findWalkableSurfaceAt(world, (int) Math.floor(prefX), ownerSurfY, (int) Math.floor(prefZ));
        if (!Double.isNaN(prefY)
                && Math.abs(prefY - ownerSurfY) <= 1.25
                && PetPathfinder.hasFlatOrGentleLineOfSight(world, owner.x(), ownerSurfY, owner.z(), prefX, prefY, prefZ)) {
            return new PetPathfinder.Waypoint(prefX, prefY, prefZ);
        }

        double trailAngle = Math.atan2(ownerMoveDirZ, ownerMoveDirX);
        double[] radii = {1.4, 2.0};
        for (double r : radii) {
            for (int degOff = 180; degOff > -180; degOff -= 45) {
                double ang = trailAngle + Math.toRadians(degOff);
                double cx = owner.x() + Math.cos(ang) * r;
                double cz = owner.z() + Math.sin(ang) * r;
                double cy = PetPathfinder.findWalkableSurfaceAt(world, (int) Math.floor(cx), ownerSurfY, (int) Math.floor(cz));
                if (!Double.isNaN(cy)
                        && Math.abs(cy - ownerSurfY) <= 1.25
                        && PetPathfinder.hasFlatOrGentleLineOfSight(world, owner.x(), ownerSurfY, owner.z(), cx, cy, cz)) {
                    return new PetPathfinder.Waypoint(cx, cy, cz);
                }
            }
        }

        if (!Double.isNaN(prefY) && Math.abs(prefY - ownerSurfY) <= 1.50) {
            return new PetPathfinder.Waypoint(prefX, prefY, prefZ);
        }
        for (double r : radii) {
            for (int degOff = 180; degOff > -180; degOff -= 45) {
                double ang = trailAngle + Math.toRadians(degOff);
                double cx = owner.x() + Math.cos(ang) * r;
                double cz = owner.z() + Math.sin(ang) * r;
                double cy = PetPathfinder.findWalkableSurfaceAt(world, (int) Math.floor(cx), ownerSurfY, (int) Math.floor(cz));
                if (!Double.isNaN(cy) && Math.abs(cy - ownerSurfY) <= 1.50) {
                    return new PetPathfinder.Waypoint(cx, cy, cz);
                }
            }
        }

        return new PetPathfinder.Waypoint(owner.x(), ownerSurfY, owner.z());
    }

    private void startParabolicHop(
            ImpostorWorldView world,
            PetSoundProfile sounds,
            float scale,
            double endX,
            double endY,
            double endZ,
            double arcHeight,
            ThreadLocalRandom rng
    ) {
        this.hopStartX = this.x;
        this.hopStartY = this.y;
        this.hopStartZ = this.z;
        this.hopEndX = endX;
        this.hopEndY = endY;
        this.hopEndZ = endZ;
        this.hopArcHeight = arcHeight;
        this.hopTicksTotal = endY >= this.y ? 6 : 5;
        this.hopTicksLeft = this.hopTicksTotal;
        this.walkerVelY = 0.0;
        double dx = endX - this.x;
        double dz = endZ - this.z;
        if (dx * dx + dz * dz > 1e-4) {
            this.yawDeg = (float) Math.toDegrees(Math.atan2(dx, dz));
        }
        setState(PetAnimationState.JUMP);
        if (endY > this.hopStartY + 0.15 && hasNearbyListener(world, EARSHOT_RADIUS)) {
            sounds.playJump(world, soundScheduler, x, y, z, scale, rng);
        }
    }

    private void stepParabolicHop(
            ImpostorWorldView world,
            PetSoundProfile sounds,
            float scale,
            ThreadLocalRandom rng
    ) {
        hopTicksLeft--;
        double t = 1.0 - (hopTicksLeft / (double) Math.max(1, hopTicksTotal));
        double nx = hopStartX + (hopEndX - hopStartX) * t;
        double nz = hopStartZ + (hopEndZ - hopStartZ) * t;
        double baseY = hopStartY + (hopEndY - hopStartY) * t;
        double arc = hopArcHeight * 4.0 * t * (1.0 - t);
        this.x = nx;
        this.y = baseY + arc;
        this.z = nz;

        if (hopTicksLeft <= 0) {
            this.x = hopEndX;
            this.y = hopEndY;
            this.z = hopEndZ;
            setState(PetAnimationState.WALK);
            boolean onSnow = world.isSnowyOrIcy((int) Math.floor(x), (int) Math.floor(y + 0.05), (int) Math.floor(z));
            if (hasNearbyListener(world, EARSHOT_RADIUS)) {
                sounds.playLand(world, soundScheduler, x, y, z, scale, onSnow, rng);
            }
        }
    }

    private void settleOnGround(ImpostorWorldView world, PetBehaviorProfile profile) {
        if (hopTicksLeft > 0) {
            return;
        }
        int bx = (int) Math.floor(x);
        int bz = (int) Math.floor(z);
        if (!world.isChunkLoaded(bx, bz)) {
            return;
        }
        double groundY = PetPathfinder.findWalkableSurfaceAt(world, bx, y, bz);
        if (Double.isNaN(groundY)) {
            return;
        }
        double dy = groundY - y;
        if (dy > 0.0 && dy <= profile.maxStepUp()) {
            y = y + Math.min(dy, 0.25);
        } else if (dy < 0.0 && dy >= -profile.maxDropDown()) {
            y = Math.max(groundY, y - 0.35);
        }
    }

    private boolean stepWalkerGravity(
            PetOwnerSnapshot owner,
            ImpostorWorldView world,
            PetBehaviorProfile profile,
            PetSoundProfile sounds,
            float scale,
            double dxOwner,
            double dzOwner,
            double distOwnerHoriz,
            ThreadLocalRandom rng
    ) {
        double halfW = Math.max(0.16, Math.min(0.26, 0.28 * scale));
        double bodyH = Math.max(0.82, Math.min(1.10, 1.80 * scale));
        boolean inWater = isPositionInWater(world, x, y, z);
        if (inWater) {
            if (!wasInWater && walkerVelY < -2.0 && hasNearbyListener(world, EARSHOT_RADIUS)) {
                world.playSound("minecraft:entity.generic.splash", x, y, z, 0.35f, 1.15f);
            }
            wasInWater = true;
            double waterSurfY = PetPathfinder.findWaterSurfaceY(world, (int) Math.floor(x), y, (int) Math.floor(z));
            if (!Double.isNaN(waterSurfY)) {
                if (y < waterSurfY - 0.16) {
                    walkerVelY = Math.min(3.8, Math.max(0.8, walkerVelY * 0.55 + 1.6));
                    double actDy = world.clipMovementY(
                            x - halfW, y, z - halfW, x + halfW, y + bodyH, z + halfW, walkerVelY * DT_SEC
                    );
                    this.y = Math.min(waterSurfY, this.y + actDy);
                    if (distOwnerHoriz > profile.followStopDist() && distOwnerHoriz > 1e-4) {
                        double drift = Math.min(distOwnerHoriz - profile.followStopDist(), 2.2 * DT_SEC);
                        double ux = dxOwner / distOwnerHoriz;
                        double uz = dzOwner / distOwnerHoriz;
                        double clipBaseY = this.y + 0.03;
                        this.x += world.clipMovementX(
                                x - halfW, clipBaseY, z - halfW, x + halfW, clipBaseY + bodyH, z + halfW, ux * drift
                        );
                        this.z += world.clipMovementZ(
                                x - halfW, clipBaseY, z - halfW, x + halfW, clipBaseY + bodyH, z + halfW, uz * drift
                        );
                    }
                    if (distOwnerHoriz > 0.35) {
                        float lookYaw = (float) Math.toDegrees(Math.atan2(dxOwner, dzOwner));
                        yawDeg = approachAngle(yawDeg, lookYaw, 14.0f);
                    }
                    setState(PetAnimationState.WALK);
                    unreachableTicks = 0;
                    idleTicks = 0;
                    return true;
                }
                if (Math.abs(waterSurfY - y) <= 0.25) {
                    this.y += (waterSurfY - y) * 0.45;
                }
                walkerVelY = 0.0;
                return false;
            }
        } else {
            wasInWater = false;
        }

        double probeDrop = world.clipMovementY(
                x - halfW, y, z - halfW, x + halfW, y + bodyH, z + halfW, -0.08
        );
        if (walkerVelY >= 0.0 && probeDrop >= -0.07) {
            walkerVelY = 0.0;
            return false;
        }
        if (walkerVelY == 0.0) {
            double belowSurf = PetPathfinder.findWalkableSurfaceAt(world, (int) Math.floor(x), y, (int) Math.floor(z));
            if (!Double.isNaN(belowSurf) && (y - belowSurf) <= 0.55) {
                return false;
            }
        }

        walkerVelY = Math.max(-32.0, walkerVelY - 26.0 * DT_SEC);
        double reqDy = walkerVelY * DT_SEC;
        double actDy = world.clipMovementY(
                x - halfW, y, z - halfW, x + halfW, y + bodyH, z + halfW, reqDy
        );
        this.y += actDy;

        if (distOwnerHoriz > profile.followStopDist() && distOwnerHoriz > 1e-4) {
            double drift = Math.min(distOwnerHoriz - profile.followStopDist(), 2.2 * DT_SEC);
            double ux = dxOwner / distOwnerHoriz;
            double uz = dzOwner / distOwnerHoriz;
            double clipBaseY = this.y + 0.03;
            double driftX = world.clipMovementX(
                    x - halfW, clipBaseY, z - halfW, x + halfW, clipBaseY + bodyH, z + halfW, ux * drift
            );
            this.x += driftX;
            double driftZ = world.clipMovementZ(
                    x - halfW, clipBaseY, z - halfW, x + halfW, clipBaseY + bodyH, z + halfW, uz * drift
            );
            this.z += driftZ;
        }
        if (distOwnerHoriz > 0.35) {
            float lookYaw = (float) Math.toDegrees(Math.atan2(dxOwner, dzOwner));
            yawDeg = approachAngle(yawDeg, lookYaw, 14.0f);
        }

        if (Math.abs(actDy - reqDy) > 1e-4) {
            walkerVelY = 0.0;
            double landSurf = PetPathfinder.findWalkableSurfaceAt(world, (int) Math.floor(x), y, (int) Math.floor(z));
            if (!Double.isNaN(landSurf) && Math.abs(landSurf - y) <= 0.15) {
                this.y = landSurf;
            }
            clearNavigation();
            setState(PetAnimationState.IDLE);
            boolean onSnow = world.isSnowyOrIcy((int) Math.floor(x), (int) Math.floor(y + 0.05), (int) Math.floor(z));
            if (hasNearbyListener(world, EARSHOT_RADIUS)) {
                sounds.playLand(world, soundScheduler, x, y, z, scale, onSnow, rng);
            }
            return true;
        }

        setState(PetAnimationState.JUMP);
        unreachableTicks = 0;
        idleTicks = 0;
        return true;
    }

    private static boolean isPositionInWater(ImpostorWorldView world, double px, double py, double pz) {
        int bx = (int) Math.floor(px);
        int bz = (int) Math.floor(pz);
        return world.isWater(bx, (int) Math.floor(py + 0.05), bz)
                || world.isWater(bx, (int) Math.floor(py + 0.30), bz);
    }

    private void snapNearOwner(PetOwnerSnapshot owner, ImpostorWorldView world, PetBehaviorProfile profile) {
        if (owner.flying()) {
            this.x = computeTrailOffsetX(owner, profile);
            this.y = owner.y();
            this.z = computeTrailOffsetZ(owner, profile);
        } else {
            PetPathfinder.Waypoint safe = resolveFollowTarget(owner, world, profile);
            this.x = safe.x();
            this.y = safe.y();
            this.z = safe.z();
        }
        this.stuckCheckX = this.x;
        this.stuckCheckY = this.y;
        this.stuckCheckZ = this.z;
        this.stuckCheckTicks = 0;
        this.unreachableTicks = 0;
        this.hasCommittedGoal = false;
        this.yawDeg = (float) Math.toDegrees(Math.atan2(ownerMoveDirX, ownerMoveDirZ));
        resetBallPhysics();
    }

    private void stepRollingBallBehavior(
            PetOwnerSnapshot owner,
            ImpostorWorldView world,
            PetBehaviorProfile profile,
            PetSoundProfile sounds,
            float scale,
            double dxOwner,
            double dzOwner,
            double distOwnerHoriz,
            double dyOwner,
            double distOwner3D,
            ThreadLocalRandom rng
    ) {
        if (ballKickCoastTicks > 0) {
            ballKickCoastTicks--;
        }
        if (ballCollisionSoundCooldown > 0) {
            ballCollisionSoundCooldown--;
        }

        int bxCur = (int) Math.floor(x);
        int byCur = (int) Math.floor(y + 0.05);
        int bzCur = (int) Math.floor(z);
        boolean inWater = isPositionInWater(world, x, y, z);
        double waterSurfY = inWater ? PetPathfinder.findWaterSurfaceY(world, bxCur, y, bzCur) : Double.NaN;
        boolean onSnow = !inWater && world.isSnowyOrIcy(bxCur, byCur, bzCur);

        resolvePlayerBallCollisions(world, sounds, scale, onSnow, rng);

        boolean shouldDrive = ballKickCoastTicks <= 0 && (moving
                ? (distOwner3D > profile.followStopDist() && (!hasCommittedGoal
                || Math.hypot(committedGoalX - x, committedGoalZ - z) > 0.35
                || Math.abs(committedGoalY - y) > 0.90))
                : (distOwnerHoriz > profile.followStartDist() || dyOwner > 1.65));

        if (ballTurnHopTicksLeft > 0) {
            if (shouldDrive) {
                ballTurnHopTicksLeft = 0;
                if (this.y > ballTurnHopBaseY + 0.05) {
                    ballGrounded = false;
                    velY = 0.0;
                }
            } else {
                ballTurnHopTicksLeft--;
                double t = 1.0 - (ballTurnHopTicksLeft / (double) Math.max(1, ballTurnHopTicksTotal));
                double ease = t * t * (3.0 - 2.0 * t);
                this.yawDeg = ballTurnHopStartYaw + (float) (ballTurnHopDeltaYaw * ease);
                this.rollPhase = (ballTurnHopStartRoll + ballTurnHopDeltaRoll * ease + 1.0) % 1.0;
                double arc = ballTurnHopHeight * 4.0 * t * (1.0 - t);
                this.y = ballTurnHopBaseY + arc;
                setState(PetAnimationState.WALK);
                animTimeSec = (float) rollPhase;
                if (ballTurnHopTicksLeft <= 0) {
                    this.y = ballTurnHopBaseY;
                    this.yawDeg = ballTurnHopStartYaw + ballTurnHopDeltaYaw;
                    this.rollPhase = 0.0;
                    animTimeSec = 0f;
                    double rad = Math.toRadians(this.yawDeg);
                    ballRollHeadingX = Math.sin(rad);
                    ballRollHeadingZ = Math.cos(rad);
                    ballTurnHopCooldown = 10;
                    if (hasNearbyListener(world, EARSHOT_RADIUS)) {
                        sounds.playLand(world, soundScheduler, x, y, z, scale, onSnow, rng);
                    }
                }
                return;
            }
        }

        if (shouldDrive) {
            boolean wakingFromRest = !moving && (state == PetAnimationState.NAP || state == PetAnimationState.SLEEP);
            if (wakingFromRest && hasNearbyListener(world, EARSHOT_RADIUS)) {
                sounds.playWake(world, soundScheduler, x, y, z, scale, rng);
            }

            boolean justStarted = !moving;
            moving = true;
            idleTicks = 0;

            double ownerMovedFromGoalSq = distSq(owner.x(), owner.y(), owner.z(), lastGoalOwnerX, lastGoalOwnerY, lastGoalOwnerZ);
            if (!hasCommittedGoal || justStarted || (repathCooldownTicks <= 0 && ownerMovedFromGoalSq > 2.1 * 2.1)) {
                PetPathfinder.Waypoint target = resolveFollowTarget(owner, world, profile);
                committedGoalX = target.x();
                committedGoalY = target.y();
                committedGoalZ = target.z();
                lastGoalOwnerX = owner.x();
                lastGoalOwnerY = owner.y();
                lastGoalOwnerZ = owner.z();
                hasCommittedGoal = true;

                if (PetPathfinder.hasFlatOrGentleLineOfSight(world, x, y, z, committedGoalX, committedGoalY, committedGoalZ)) {
                    waypoints.clear();
                    repathCooldownTicks = 12;
                } else {
                    computeAndQueuePath(world, target);
                }
            }

            if (++stuckCheckTicks >= 25) {
                double progressSq = distSq(x, y, z, stuckCheckX, stuckCheckY, stuckCheckZ);
                stuckCheckX = x;
                stuckCheckY = y;
                stuckCheckZ = z;
                stuckCheckTicks = 0;
                if (progressSq < 0.35 * 0.35) {
                    PetPathfinder.Waypoint freshGoal = resolveFollowTarget(owner, world, profile);
                    committedGoalX = freshGoal.x();
                    committedGoalY = freshGoal.y();
                    committedGoalZ = freshGoal.z();
                    computeAndQueuePath(world, freshGoal);
                    unreachableTicks += 25;
                }
            }

            while (!waypoints.isEmpty()) {
                PetPathfinder.Waypoint wp = waypoints.peekFirst();
                double wpDistSq = (wp.x() - x) * (wp.x() - x) + (wp.z() - z) * (wp.z() - z);
                double thresh = waypoints.size() > 1 ? 0.55 : 0.65;
                if (wpDistSq <= thresh * thresh && Math.abs(y - wp.y()) <= 1.20) {
                    waypoints.pollFirst();
                } else {
                    break;
                }
            }

            double distGoal = Math.hypot(committedGoalX - x, committedGoalZ - z);
            if (waypoints.isEmpty() && distGoal > 1.35 && repathCooldownTicks <= 0
                    && !PetPathfinder.hasFlatOrGentleLineOfSight(world, x, y, z, committedGoalX, committedGoalY, committedGoalZ)) {
                computeAndQueuePath(world, new PetPathfinder.Waypoint(committedGoalX, committedGoalY, committedGoalZ));
            }

            PetPathfinder.Waypoint stepTarget = !waypoints.isEmpty()
                    ? waypoints.peekFirst()
                    : new PetPathfinder.Waypoint(committedGoalX, committedGoalY, committedGoalZ);

            double dx = stepTarget.x() - x;
            double dz = stepTarget.z() - z;
            double dist = Math.hypot(dx, dz);
            if (dist > 1e-4) {
                double dirX = dx / dist;
                double dirZ = dz / dist;

                boolean sprinting = distOwner3D > 5.0;
                double maxSpeed = sprinting
                        ? profile.sprintSpeed()
                        : profile.walkSpeed() + (profile.sprintSpeed() - profile.walkSpeed())
                        * Math.max(0.0, Math.min(1.0, (distOwnerHoriz - 2.4) / 2.6));

                double targetSpeed;
                if (waypoints.isEmpty()) {
                    double brakeDecel = onSnow ? 3.4 : 4.4;
                    double arriveSpeed = Math.sqrt(Math.max(0.0, 2.0 * brakeDecel * Math.max(0.0, distGoal - 0.10)));
                    targetSpeed = Math.min(maxSpeed, arriveSpeed);
                } else {
                    targetSpeed = maxSpeed;
                    double curSpeed = Math.hypot(velX, velZ);
                    if (curSpeed > 1.2) {
                        double cosTurn = (velX * dirX + velZ * dirZ) / curSpeed;
                        targetSpeed *= 0.62 + 0.38 * Math.max(0.0, cosTurn);
                    }
                }

                double desVx = dirX * targetSpeed * (inWater ? 0.78 : 1.0);
                double desVz = dirZ * targetSpeed * (inWater ? 0.78 : 1.0);
                double maxAccel = inWater ? 6.5 : (!ballGrounded ? 3.2 : (onSnow ? 8.2 : 10.5));
                double maxDv = maxAccel * DT_SEC;
                double dvx = desVx - velX;
                double dvz = desVz - velZ;
                double dv = Math.hypot(dvx, dvz);
                if (dv <= maxDv) {
                    velX = desVx;
                    velZ = desVz;
                } else {
                    velX += (dvx / dv) * maxDv;
                    velZ += (dvz / dv) * maxDv;
                }
            }
        } else {
            if (moving) {
                moving = false;
                clearNavigation();
                unreachableTicks = 0;
                footstepTick = 0;
                slideLoopTick = 0;
            }
            if (ballGrounded) {
                double spd = Math.hypot(velX, velZ);
                double remForwardDist = (rollPhase > 0.02) ? (1.0 - rollPhase) * profile.rollCycleMeters() : 0.0;
                boolean usedPhaseBrake = false;
                if (spd > 0.12 && spd < 3.0 && remForwardDist > 0.04 && profile.rollCycleMeters() > 0.1) {
                    double neededDecel = (spd * spd) / (2.0 * remForwardDist);
                    double minDecel = onSnow ? 1.2 : 1.8;
                    double maxDecel = onSnow ? 4.2 : 6.2;
                    if (neededDecel >= minDecel && neededDecel <= maxDecel) {
                        double newSpd = Math.max(0.0, spd - neededDecel * DT_SEC);
                        if (newSpd <= 0.0) {
                            velX = 0.0;
                            velZ = 0.0;
                        } else {
                            double scaleDown = newSpd / spd;
                            velX *= scaleDown;
                            velZ *= scaleDown;
                        }
                        usedPhaseBrake = true;
                    }
                }
                if (!usedPhaseBrake) {
                    double damp = inWater ? 0.88 : (onSnow ? 0.93 : 0.85);
                    velX *= damp;
                    velZ *= damp;
                    spd = Math.hypot(velX, velZ);
                    double drag = inWater ? 0.045 : (onSnow ? 0.025 : 0.055);
                    if (spd <= drag) {
                        velX = 0.0;
                        velZ = 0.0;
                    } else {
                        double scaleDown = (spd - drag) / spd;
                        velX *= scaleDown;
                        velZ *= scaleDown;
                    }
                }
            } else {
                velX *= inWater ? 0.94 : 0.98;
                velZ *= inWater ? 0.94 : 0.98;
            }
        }

        if (inWater && !Double.isNaN(waterSurfY)) {
            double floatY = waterSurfY + 0.05;
            if (Math.abs(floatY - y) > 0.05 || Math.abs(velY) > 0.12) {
                ballGrounded = false;
            }
        }

        double horizSpeed = Math.hypot(velX, velZ);
        if (horizSpeed > 0.08 || !ballGrounded) {
            double prevBallX = this.x;
            double prevBallZ = this.z;

            if (horizSpeed > 0.15) {
                ballRollHeadingX = velX / horizSpeed;
                ballRollHeadingZ = velZ / horizSpeed;
                float moveYaw = (float) Math.toDegrees(Math.atan2(ballRollHeadingX, ballRollHeadingZ));
                yawDeg = approachAngle(yawDeg, moveYaw, 34.0f);
            }

            moveBallWithExactCollisions(world, profile, sounds, scale, onSnow, shouldDrive, rng);

            double distMoved = Math.hypot(x - prevBallX, z - prevBallZ);
            if (profile.rollCycleMeters() > 0.1) {
                if (ballGrounded) {
                    double dRev = distMoved / profile.rollCycleMeters();
                    rollPhase = (rollPhase + dRev) % 1.0;
                    rollAngularSpeed = dRev / DT_SEC;
                    rollSoundDistAccum += distMoved;
                    if (rollSoundDistAccum >= 1.15 && horizSpeed > 0.95) {
                        rollSoundDistAccum = 0.0;
                        if (hasNearbyListener(world, EARSHOT_RADIUS)) {
                            if (inWater) {
                                world.playSound("minecraft:entity.generic.swim", x, y, z, 0.22f, 1.05f + rng.nextFloat() * 0.20f);
                            } else {
                                sounds.playFootstep(world, soundScheduler, x, y, z, scale, onSnow, rng);
                            }
                        }
                    }
                } else {
                    rollPhase = (rollPhase + rollAngularSpeed * DT_SEC) % 1.0;
                    rollAngularSpeed *= 0.985;
                }
            }

            ballTurnHopCooldown = 4;
            setState(PetAnimationState.WALK);
            animTimeSec = (float) rollPhase;
            return;
        }

        // Completely slowed down: hold pose briefly then hop upright (and turn toward owner) if still tilted
        velX = 0.0;
        velY = 0.0;
        velZ = 0.0;
        rollAngularSpeed = 0.0;
        rollSoundDistAccum = 0.0;
        settleOnGround(world, profile);

        double rollErr = (rollPhase <= 0.5) ? -rollPhase : (1.0 - rollPhase);
        if (activeSpeakerCue != null) {
            if (Math.abs(rollErr) > 0.02) {
                rollPhase = (rollPhase + Math.copySign(Math.min(Math.abs(rollErr), 0.06), rollErr) + 1.0) % 1.0;
            } else {
                rollPhase = 0.0;
            }
            double sdx = activeSpeakerCue.speakerX() - x;
            double sdz = activeSpeakerCue.speakerZ() - z;
            if (sdx * sdx + sdz * sdz > 0.12) {
                float speakerYaw = (float) Math.toDegrees(Math.atan2(sdx, sdz));
                yawDeg = approachAngle(yawDeg, speakerYaw, 14.0f);
            }
            if (!inWater && ballGrounded && speakerHopCooldown <= 0
                    && activeSpeakerCue.bassKick() && activeSpeakerCue.energy() >= 0.55) {
                velY = 2.4 + Math.min(1.2, activeSpeakerCue.energy() * 1.4);
                ballGrounded = false;
                speakerHopCooldown = 30;
                if (hasNearbyListener(world, EARSHOT_RADIUS)) {
                    sounds.playJump(world, soundScheduler, x, y, z, scale, rng);
                }
            }
            idleTicks = 0;
            setState(PetAnimationState.EMOTE);
            return;
        }
        if (inWater) {
            if (Math.abs(rollErr) > 0.02) {
                rollPhase = (rollPhase + Math.copySign(Math.min(Math.abs(rollErr), 0.06), rollErr) + 1.0) % 1.0;
            } else {
                rollPhase = 0.0;
            }
            if (distOwnerHoriz > 0.35) {
                float lookYaw = (float) Math.toDegrees(Math.atan2(dxOwner, dzOwner));
                yawDeg = approachAngle(yawDeg, lookYaw, 8.0f);
            }
            stepIdleOrRest(owner, world, profile, sounds, scale, dxOwner, dzOwner, distOwnerHoriz, rng);
            return;
        }
        boolean needsUpright = Math.abs(rollErr) > 0.035;
        if (!needsUpright) {
            rollPhase = 0.0;
        }

        if (ballTurnHopCooldown > 0) {
            ballTurnHopCooldown--;
        }
        if (needsUpright && ballTurnHopCooldown > 0) {
            setState(PetAnimationState.WALK);
            animTimeSec = (float) rollPhase;
            return;
        }

        if (ballTurnHopCooldown <= 0) {
            float deltaYaw = (distOwnerHoriz > 0.35)
                    ? wrapAngleDiff(yawDeg, (float) Math.toDegrees(Math.atan2(dxOwner, dzOwner)))
                    : 0f;
            boolean awake = state != PetAnimationState.SLEEP
                    && state != PetAnimationState.NAP
                    && idleTicks < profile.napAfterTicks();
            boolean needsTurn = awake && distOwnerHoriz > 0.35 && Math.abs(deltaYaw) >= 32.0f;
            if (needsUpright || needsTurn) {
                double turnFrac = Math.min(1.0, Math.abs(deltaYaw) / 180.0);
                double rollFrac = Math.min(1.0, Math.abs(rollErr) / 0.5);
                double effort = Math.max(turnFrac, rollFrac);
                ballTurnHopTicksTotal = effort > 0.58 ? 8 : 6;
                ballTurnHopTicksLeft = ballTurnHopTicksTotal;
                ballTurnHopBaseY = this.y;
                ballTurnHopHeight = 0.25 + 0.17 * effort;
                ballTurnHopStartYaw = this.yawDeg;
                ballTurnHopDeltaYaw = (needsTurn || needsUpright) ? deltaYaw : 0f;
                ballTurnHopStartRoll = this.rollPhase;
                ballTurnHopDeltaRoll = needsUpright ? rollErr : 0.0;
                setState(PetAnimationState.WALK);
                animTimeSec = (float) rollPhase;
                if (hasNearbyListener(world, EARSHOT_RADIUS)) {
                    sounds.playJump(world, soundScheduler, x, y, z, scale, rng);
                }
                return;
            }
        }

        stepIdleOrRest(owner, world, profile, sounds, scale, dxOwner, dzOwner, distOwnerHoriz, rng);
    }

    private void moveBallWithExactCollisions(
            ImpostorWorldView world,
            PetBehaviorProfile profile,
            PetSoundProfile sounds,
            float scale,
            boolean onSnow,
            boolean shouldDrive,
            ThreadLocalRandom rng
    ) {
        final double r = BALL_COLLISION_HALF;
        final double h = BALL_COLLISION_HEIGHT;
        double stepMax = Math.max(Math.hypot(velX, velZ), Math.abs(velY)) * DT_SEC;
        int substeps = Math.max(1, Math.min(6, (int) Math.ceil(stepMax / 0.22)));
        double subDt = DT_SEC / substeps;
        boolean hitWall = false;

        for (int s = 0; s < substeps; s++) {
            // 1. Vertical motion + water buoyancy + floor/ceiling AABB collision
            boolean subInWater = isPositionInWater(world, x, y, z);
            double subWaterSurfY = subInWater ? PetPathfinder.findWaterSurfaceY(world, (int) Math.floor(x), y, (int) Math.floor(z)) : Double.NaN;
            if (subInWater && !Double.isNaN(subWaterSurfY)) {
                if (!wasInWater && velY < -2.2 && hasNearbyListener(world, EARSHOT_RADIUS)) {
                    world.playSound("minecraft:entity.generic.splash", x, y, z, 0.38f, 1.10f);
                    velY *= 0.55;
                }
                wasInWater = true;
                double floatY = subWaterSurfY + 0.05;
                double submerge = floatY - y;
                velY += (submerge * 28.0 - velY * 5.5) * subDt;
                velY = Math.max(-14.0, Math.min(9.0, velY));
                double reqDy = velY * subDt;
                double actualDy = world.clipMovementY(x - r, y, z - r, x + r, y + h, z + r, reqDy);
                this.y += actualDy;
                if (Math.abs(actualDy - reqDy) > 1e-5) {
                    velY = reqDy < 0.0 ? 0.0 : -Math.abs(velY) * 0.45;
                }
                ballGrounded = Math.abs(floatY - y) < 0.25 && Math.abs(velY) < 1.8;
            } else {
                wasInWater = false;
                if (!ballGrounded) {
                    velY -= BALL_GRAVITY * subDt;
                } else {
                    velY = Math.min(velY, -0.4);
                }
                double reqDy = velY * subDt;
                double actualDy = world.clipMovementY(x - r, y, z - r, x + r, y + h, z + r, reqDy);
                this.y += actualDy;
                if (Math.abs(actualDy - reqDy) > 1e-5) {
                    if (reqDy < 0.0) {
                        double impact = -velY;
                        double restitution = ballKickCoastTicks > 0 ? 0.56 : 0.44;
                        if (!ballGrounded && impact > 2.2) {
                            velY = Math.min(6.2, impact * restitution);
                            ballGrounded = false;
                            if (impact > 3.0 && ballCollisionSoundCooldown <= 0 && hasNearbyListener(world, EARSHOT_RADIUS)) {
                                sounds.playLand(world, soundScheduler, x, y, z, scale, onSnow, rng);
                                ballCollisionSoundCooldown = 3;
                            }
                        } else {
                            if (!ballGrounded && impact > 1.6 && ballCollisionSoundCooldown <= 0 && hasNearbyListener(world, EARSHOT_RADIUS)) {
                                sounds.playLand(world, soundScheduler, x, y, z, scale, onSnow, rng);
                                ballCollisionSoundCooldown = 3;
                            }
                            velY = 0.0;
                            ballGrounded = true;
                        }
                    } else if (reqDy > 0.0) {
                        velY = -Math.abs(velY) * 0.45;
                        if (ballCollisionSoundCooldown <= 0 && hasNearbyListener(world, EARSHOT_RADIUS)) {
                            sounds.playLand(world, soundScheduler, x, y, z, scale, onSnow, rng);
                            ballCollisionSoundCooldown = 3;
                        }
                    }
                } else if (reqDy < 0.0) {
                    ballGrounded = false;
                }
            }

            // 2. Horizontal X motion + step-up / wall deflection
            double reqDx = velX * subDt;
            if (Math.abs(reqDx) > 1e-6) {
                if (stepHorizontalAxis(true, reqDx, r, h, world, profile, sounds, scale, onSnow, shouldDrive, rng)) {
                    hitWall = true;
                }
            }

            // 3. Horizontal Z motion + step-up / wall deflection
            double reqDz = velZ * subDt;
            if (Math.abs(reqDz) > 1e-6) {
                if (stepHorizontalAxis(false, reqDz, r, h, world, profile, sounds, scale, onSnow, shouldDrive, rng)) {
                    hitWall = true;
                }
            }
        }

        if (hitWall) {
            if (shouldDrive) {
                if (repathCooldownTicks <= 0) {
                    computeAndQueuePath(world, new PetPathfinder.Waypoint(committedGoalX, committedGoalY, committedGoalZ));
                    unreachableTicks += 5;
                } else {
                    unreachableTicks += 4;
                }
            }
        } else {
            unreachableTicks = 0;
        }
    }

    private boolean stepHorizontalAxis(
            boolean xAxis,
            double reqDelta,
            double r,
            double h,
            ImpostorWorldView world,
            PetBehaviorProfile profile,
            PetSoundProfile sounds,
            float scale,
            boolean onSnow,
            boolean shouldDrive,
            ThreadLocalRandom rng
    ) {
        double actualDelta = clipHoriz(xAxis, world, x, y + 0.01, z, r, h, reqDelta);
        if (Math.abs(actualDelta - reqDelta) <= 1e-5) {
            if (xAxis) {
                this.x += actualDelta;
            } else {
                this.z += actualDelta;
            }
            return false;
        }

        // Smooth low-step roll-up (slabs, stairs, snow layers, carpets, dirt path)
        if (ballGrounded || velY <= 0.5) {
            double liftY = world.clipMovementY(x - r, y, z - r, x + r, y + h, z + r, 0.56);
            if (liftY > 0.02) {
                double steppedDelta = clipHoriz(xAxis, world, x, y + liftY + 0.01, z, r, h, reqDelta);
                if (Math.abs(steppedDelta) > Math.abs(actualDelta) + 1e-4) {
                    double nx = xAxis ? (x + steppedDelta) : x;
                    double nz = xAxis ? z : (z + steppedDelta);
                    double dropY = world.clipMovementY(nx - r, y + liftY, nz - r, nx + r, y + liftY + h, nz + r, -liftY);
                    this.x = nx;
                    this.z = nz;
                    this.y += liftY + dropY;
                    if (xAxis) {
                        velX *= 0.97;
                    } else {
                        velZ *= 0.97;
                    }
                    return false;
                }
            }
        }

        // AI follow bounce-launch over ~1-block ledges topped with snow
        if (shouldDrive && ballGrounded) {
            double ledgeMax = Math.max(profile.maxStepUp(), 1.30);
            double liftY = world.clipMovementY(x - r, y, z - r, x + r, y + h, z + r, ledgeMax);
            if (liftY > 0.56) {
                double steppedDelta = clipHoriz(xAxis, world, x, y + liftY + 0.01, z, r, h, reqDelta);
                if (Math.abs(steppedDelta) > Math.abs(actualDelta) + 1e-4) {
                    double nx = xAxis ? (x + steppedDelta) : x;
                    double nz = xAxis ? z : (z + steppedDelta);
                    double dropY = world.clipMovementY(nx - r, y + liftY, nz - r, nx + r, y + liftY + h, nz + r, -liftY);
                    double actualStepY = liftY + dropY;
                    if (actualStepY > 0.50 && actualStepY <= ledgeMax) {
                        if (xAxis) {
                            this.x += actualDelta;
                        } else {
                            this.z += actualDelta;
                        }
                        velY = Math.sqrt(2.0 * BALL_GRAVITY * (actualStepY + 0.34));
                        double curSpd = Math.hypot(velX, velZ);
                        if (curSpd < 2.8) {
                            velX = ballRollHeadingX * 2.8;
                            velZ = ballRollHeadingZ * 2.8;
                        }
                        ballGrounded = false;
                        if (hasNearbyListener(world, EARSHOT_RADIUS)) {
                            sounds.playJump(world, soundScheduler, x, y, z, scale, rng);
                        }
                        return false;
                    }
                }
            }
        }

        // Solid wall / fence / glass pane bounce
        if (xAxis) {
            this.x += actualDelta;
        } else {
            this.z += actualDelta;
        }
        double wallBounce = (!ballGrounded || ballKickCoastTicks > 0) ? 0.60 : 0.40;
        double imp;
        if (xAxis) {
            imp = Math.abs(velX);
            velX = -velX * wallBounce;
            velZ *= 0.90;
        } else {
            imp = Math.abs(velZ);
            velZ = -velZ * wallBounce;
            velX *= 0.90;
        }
        if (imp > 1.6 && ballCollisionSoundCooldown <= 0 && hasNearbyListener(world, EARSHOT_RADIUS)) {
            sounds.playLand(world, soundScheduler, x, y, z, scale, onSnow, rng);
            ballCollisionSoundCooldown = 3;
        }
        return true;
    }

    private static double clipHoriz(
            boolean xAxis,
            ImpostorWorldView world,
            double cx,
            double baseY,
            double cz,
            double r,
            double h,
            double reqDelta
    ) {
        return xAxis
                ? world.clipMovementX(cx - r, baseY, cz - r, cx + r, baseY + h, cz + r, reqDelta)
                : world.clipMovementZ(cx - r, baseY, cz - r, cx + r, baseY + h, cz + r, reqDelta);
    }

    private void resolvePlayerBallCollisions(
            ImpostorWorldView world,
            PetSoundProfile sounds,
            float scale,
            boolean onSnow,
            ThreadLocalRandom rng
    ) {
        Set<UUID> seen = null;
        double minDist = BALL_RADIUS + PLAYER_COLLISION_RADIUS;

        for (ImpostorViewer v : world.getViewers()) {
            if (v == null || !v.online()) continue;
            UUID vid = v.uuid();
            if (seen == null) {
                seen = new HashSet<>();
            }
            seen.add(vid);

            double[] prev = prevViewerPos.get(vid);
            double pvx = 0.0;
            double pvz = 0.0;
            if (prev != null) {
                pvx = (v.x() - prev[0]) / DT_SEC;
                pvz = (v.z() - prev[2]) / DT_SEC;
                double ps = Math.hypot(pvx, pvz);
                if (ps > 12.0) {
                    double clamp = 12.0 / ps;
                    pvx *= clamp;
                    pvz *= clamp;
                }
                prev[0] = v.x();
                prev[1] = v.y();
                prev[2] = v.z();
            } else {
                prevViewerPos.put(vid, new double[]{v.x(), v.y(), v.z()});
            }

            if (!(y < v.y() + 1.85 && y + 2.0 * BALL_RADIUS > v.y() - 0.12)) {
                continue;
            }
            double dx = this.x - v.x();
            double dz = this.z - v.z();
            double dist = Math.hypot(dx, dz);
            if (dist >= minDist) {
                continue;
            }

            double nx;
            double nz;
            if (dist > 1e-4) {
                nx = dx / dist;
                nz = dz / dist;
            } else {
                nx = ballRollHeadingX;
                nz = ballRollHeadingZ;
            }

            double pushAmt = minDist - dist;
            double reqPx = nx * pushAmt;
            double reqPz = nz * pushAmt;
            this.x += world.clipMovementX(x - BALL_COLLISION_HALF, y + 0.01, z - BALL_COLLISION_HALF,
                    x + BALL_COLLISION_HALF, y + BALL_COLLISION_HEIGHT, z + BALL_COLLISION_HALF, reqPx);
            this.z += world.clipMovementZ(x - BALL_COLLISION_HALF, y + 0.01, z - BALL_COLLISION_HALF,
                    x + BALL_COLLISION_HALF, y + BALL_COLLISION_HEIGHT, z + BALL_COLLISION_HALF, reqPz);

            double pSpeed = Math.hypot(pvx, pvz);
            double rvn = (velX - pvx) * nx + (velZ - pvz) * nz;
            if (pSpeed > 0.65) {
                double dirPx = nx * 0.60 + (pvx / pSpeed) * 0.40;
                double dirPz = nz * 0.60 + (pvz / pSpeed) * 0.40;
                double dLen = Math.hypot(dirPx, dirPz);
                if (dLen > 1e-4) {
                    dirPx /= dLen;
                    dirPz /= dLen;
                } else {
                    dirPx = nx;
                    dirPz = nz;
                }
                double kickSpd = Math.min(10.5, Math.max(4.6, pSpeed * 1.55));
                velX = dirPx * kickSpd;
                velZ = dirPz * kickSpd;
                if (ballGrounded && pSpeed > 2.2) {
                    velY = Math.min(3.4, 1.1 + pSpeed * 0.35);
                    ballGrounded = false;
                }
                ballKickCoastTicks = Math.max(ballKickCoastTicks, pSpeed > 4.6 ? 34 : 22);
                ballTurnHopTicksLeft = 0;
                moving = false;
                clearNavigation();
                idleTicks = 0;
                rollAngularSpeed = kickSpd / Math.max(0.5, definition.behaviorProfile().rollCycleMeters());
                if (ballCollisionSoundCooldown <= 0 && hasNearbyListener(world, EARSHOT_RADIUS)) {
                    if (pSpeed > 4.2) {
                        sounds.playKick(world, soundScheduler, x, y, z, scale, rng);
                    } else {
                        sounds.playLand(world, soundScheduler, x, y, z, scale, onSnow, rng);
                    }
                    ballCollisionSoundCooldown = 4;
                }
            } else if (rvn < -0.35) {
                double imp = -(1.0 + 0.58) * rvn;
                velX += nx * imp;
                velZ += nz * imp;
                if (Math.abs(rvn) > 1.2 && ballCollisionSoundCooldown <= 0 && hasNearbyListener(world, EARSHOT_RADIUS)) {
                    sounds.playLand(world, soundScheduler, x, y, z, scale, onSnow, rng);
                    ballCollisionSoundCooldown = 5;
                }
            } else if (dist < 0.62) {
                velX += nx * 1.6;
                velZ += nz * 1.6;
                ballKickCoastTicks = Math.max(ballKickCoastTicks, 10);
            }
        }

        if (seen == null) {
            prevViewerPos.clear();
        } else {
            Iterator<UUID> it = prevViewerPos.keySet().iterator();
            while (it.hasNext()) {
                if (!seen.contains(it.next())) {
                    it.remove();
                }
            }
        }
    }

    static void resolveBallToBallCollision(PetInstance a, PetInstance b, ImpostorWorldView world) {
        if (!a.isRollingBallReady() || !b.isRollingBallReady()) {
            return;
        }
        double minDist = 2.0 * BALL_RADIUS;
        if (Math.abs(a.y - b.y) >= minDist) {
            return;
        }
        double dx = b.x - a.x;
        double dz = b.z - a.z;
        double dist = Math.hypot(dx, dz);
        if (dist >= minDist) {
            return;
        }
        double nx = dist > 1e-4 ? dx / dist : 1.0;
        double nz = dist > 1e-4 ? dz / dist : 0.0;
        double push = 0.5 * (minDist - dist);
        a.x += world.clipMovementX(a.x - BALL_COLLISION_HALF, a.y + 0.01, a.z - BALL_COLLISION_HALF,
                a.x + BALL_COLLISION_HALF, a.y + BALL_COLLISION_HEIGHT, a.z + BALL_COLLISION_HALF, -nx * push);
        a.z += world.clipMovementZ(a.x - BALL_COLLISION_HALF, a.y + 0.01, a.z - BALL_COLLISION_HALF,
                a.x + BALL_COLLISION_HALF, a.y + BALL_COLLISION_HEIGHT, a.z + BALL_COLLISION_HALF, -nz * push);
        b.x += world.clipMovementX(b.x - BALL_COLLISION_HALF, b.y + 0.01, b.z - BALL_COLLISION_HALF,
                b.x + BALL_COLLISION_HALF, b.y + BALL_COLLISION_HEIGHT, b.z + BALL_COLLISION_HALF, nx * push);
        b.z += world.clipMovementZ(b.x - BALL_COLLISION_HALF, b.y + 0.01, b.z - BALL_COLLISION_HALF,
                b.x + BALL_COLLISION_HALF, b.y + BALL_COLLISION_HEIGHT, b.z + BALL_COLLISION_HALF, nz * push);

        double rvx = b.velX - a.velX;
        double rvz = b.velZ - a.velZ;
        double rvn = rvx * nx + rvz * nz;
        if (rvn < 0.0) {
            double imp = -(1.0 + 0.72) * 0.5 * rvn;
            a.velX -= nx * imp;
            a.velZ -= nz * imp;
            b.velX += nx * imp;
            b.velZ += nz * imp;
            if (Math.abs(rvn) > 1.5) {
                a.ballKickCoastTicks = Math.max(a.ballKickCoastTicks, 18);
                b.ballKickCoastTicks = Math.max(b.ballKickCoastTicks, 18);
                if (a.ballCollisionSoundCooldown <= 0 && a.hasNearbyListener(world, EARSHOT_RADIUS)) {
                    boolean snow = world.isSnowyOrIcy((int) Math.floor(a.x), (int) Math.floor(a.y + 0.05), (int) Math.floor(a.z));
                    a.definition.soundProfile().playLand(world, a.soundScheduler, a.x, a.y, a.z, a.resolveScale(), snow, ThreadLocalRandom.current());
                    a.ballCollisionSoundCooldown = 4;
                    b.ballCollisionSoundCooldown = 4;
                }
            }
        }
    }

    private void resetBallPhysics() {
        walkerVelY = 0.0;
        velX = 0.0;
        velY = 0.0;
        velZ = 0.0;
        ballGrounded = true;
        rollPhase = 0.0;
        rollAngularSpeed = 0.0;
        rollSoundDistAccum = 0.0;
        ballTurnHopTicksLeft = 0;
        ballTurnHopTicksTotal = 0;
        ballTurnHopStartRoll = 0.0;
        ballTurnHopDeltaRoll = 0.0;
        ballTurnHopCooldown = 0;
        ballKickCoastTicks = 0;
        ballCollisionSoundCooldown = 0;
        wasInWater = false;
        swimSoundTick = 0;
        double rad = Math.toRadians(yawDeg);
        ballRollHeadingX = Math.sin(rad);
        ballRollHeadingZ = Math.cos(rad);
    }

    private void clearNavigation() {
        waypoints.clear();
        repathCooldownTicks = 0;
        hasCommittedGoal = false;
    }

    private void clearHop() {
        hopTicksLeft = 0;
        hopTicksTotal = 0;
        walkerVelY = 0.0;
    }

    private void setState(PetAnimationState next) {
        if (this.state != next) {
            this.state = next;
            if (!(definition.behaviorProfile().syncWalkAnimToDistance()
                    && (next == PetAnimationState.WALK || next == PetAnimationState.SLIDE || next == PetAnimationState.JUMP))) {
                this.animTimeSec = 0f;
            }
        }
    }

    private float resolveScale() {
        if (definition.visualSpec() instanceof PetVisualSpec.ImpostorVisualSpec spec) {
            return spec.renderConfig().getScale();
        }
        if (definition.visualSpec() instanceof PetVisualSpec.DisplayModelVisualSpec spec) {
            return spec.scale();
        }
        if (definition.visualSpec() instanceof PetVisualSpec.PlayerNpcVisualSpec spec) {
            return spec.scale();
        }
        return 1.0f;
    }

    private boolean hasNearbyListener(ImpostorWorldView world, double radius) {
        double rSq = radius * radius;
        for (ImpostorViewer v : world.getViewers()) {
            if (!v.online()) continue;
            if (distSq(v.x(), v.y(), v.z(), x, y, z) <= rSq) {
                return true;
            }
        }
        return false;
    }

    private double computeTrailOffsetX(PetOwnerSnapshot owner, PetBehaviorProfile profile) {
        double rightX = -ownerMoveDirZ;
        return owner.x() - ownerMoveDirX * 1.15 + rightX * profile.sideOffset();
    }

    private double computeTrailOffsetZ(PetOwnerSnapshot owner, PetBehaviorProfile profile) {
        double rightZ = ownerMoveDirX;
        return owner.z() - ownerMoveDirZ * 1.15 + rightZ * profile.sideOffset();
    }

    private static float approachAngle(float currentDeg, float targetDeg, float maxStepDeg) {
        float diff = wrapAngleDiff(currentDeg, targetDeg);
        if (Math.abs(diff) <= maxStepDeg) {
            return targetDeg;
        }
        return currentDeg + Math.copySign(maxStepDeg, diff);
    }

    private static float wrapAngleDiff(float fromDeg, float toDeg) {
        float diff = (toDeg - fromDeg) % 360.0f;
        if (diff > 180.0f) diff -= 360.0f;
        if (diff < -180.0f) diff += 360.0f;
        return diff;
    }

    private static double distSq(double x0, double y0, double z0, double x1, double y1, double z1) {
        double dx = x0 - x1;
        double dy = y0 - y1;
        double dz = z0 - z1;
        return dx * dx + dy * dy + dz * dz;
    }
}
