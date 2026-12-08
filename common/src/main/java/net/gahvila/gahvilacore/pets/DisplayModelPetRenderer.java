package net.gahvila.gahvilacore.pets;

import net.gahvila.gahvilacore.pets.impostor.ImpostorDisplayRig;
import net.gahvila.gahvilacore.pets.impostor.ImpostorPacketBackend;
import net.gahvila.gahvilacore.pets.impostor.ImpostorViewer;
import net.gahvila.gahvilacore.pets.impostor.ImpostorWorldView;
import net.kyori.adventure.text.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Native 3D multi-part {@code BlockDisplay} {@link PetRenderer} supporting smooth client-side
 * quaternion slerp interpolation, shared viewer broadcasts, and automatic viewer lifecycle sync.
 */
public final class DisplayModelPetRenderer implements PetRenderer {

    private static final Component SPACE_TEXT = Component.text(" ");

    private final PetVisualSpec.DisplayModelVisualSpec spec;
    private final ImpostorPacketBackend backend;
    private final List<PetVisualSpec.DisplayPart> parts;

    private final int anchorEntityId;
    private final UUID anchorUuid;
    private final int[] partEntityIds;
    private final UUID[] partUuids;
    private final Object passengersPacket;
    private final Object destroyPacket;

    private final Set<UUID> activeViewers = ConcurrentHashMap.newKeySet();
    private final float[][] prevPartQuats;

    private long serverTick = 0L;
    private int activeAnchorInterpTicks = -1;

    public DisplayModelPetRenderer(PetVisualSpec.DisplayModelVisualSpec spec, ImpostorPacketBackend backend) {
        this.spec = spec;
        this.backend = backend;
        this.parts = spec.parts();
        int n = parts.size();

        this.anchorEntityId = backend.allocateEntityId();
        this.anchorUuid = UUID.randomUUID();
        this.partEntityIds = new int[n];
        this.partUuids = new UUID[n];
        this.prevPartQuats = new float[n][4];

        int[] passengerIds = new int[n];
        int[] allIds = new int[n + 1];
        allIds[0] = anchorEntityId;
        for (int i = 0; i < n; i++) {
            int id = backend.allocateEntityId();
            partEntityIds[i] = id;
            partUuids[i] = UUID.randomUUID();
            passengerIds[i] = id;
            allIds[i + 1] = id;
            PetVisualSpec.DisplayPart part = parts.get(i);
            prevPartQuats[i][0] = part.qx();
            prevPartQuats[i][1] = part.qy();
            prevPartQuats[i][2] = part.qz();
            prevPartQuats[i][3] = part.qw();
        }
        this.passengersPacket = backend.createSetPassengersPacket(anchorEntityId, passengerIds);
        this.destroyPacket = backend.createDestroyEntitiesPacket(allIds);
    }

    @Override
    public void syncAndRender(
            ImpostorWorldView world,
            double x,
            double y,
            double z,
            float yawDeg,
            PetAnimationState state,
            float animTimeSec,
            boolean teleported
    ) {
        serverTick++;
        if (world == null) {
            return;
        }

        int interval;
        int baseInterp;
        float bsx = 1.0f;
        float bsy = 1.0f;
        float bsz = 1.0f;
        float bounceY = 0.0f;
        float localRotX = 0.0f;
        float localRotZ = 0.0f;

        switch (state) {
            case WALK, SLIDE, JUMP -> {
                localRotX = (float) (animTimeSec * 2.0 * Math.PI);
                interval = 1;
                baseInterp = 1;
            }
            case IDLE_LONG -> {
                float p = animTimeSec * 4.5f;
                localRotZ = 0.16f * (float) Math.sin(p);
                bounceY = Math.max(0.0f, (float) Math.sin(2.0 * p)) * 0.07f;
                bsy = 1.0f - 0.045f * Math.max(0.0f, -(float) Math.sin(2.0 * p));
                bsx = 1.0f / (float) Math.sqrt(bsy);
                bsz = bsx;
                interval = 2;
                baseInterp = 2;
            }
            case SLEEP, NAP -> {
                float p = animTimeSec * 1.8f;
                bsy = 0.84f + 0.025f * (float) Math.sin(p);
                bsx = (float) Math.sqrt(1.0 / bsy);
                bsz = bsx;
                localRotX = -0.22f;
                interval = 4;
                baseInterp = 4;
            }
            case EMOTE -> {
                float beatRad = animTimeSec * (float) (2.0 * Math.PI);
                float pulse = Math.max(0.0f, (float) Math.sin(beatRad));
                float squash = Math.max(0.0f, -(float) Math.sin(beatRad));
                localRotZ = 0.16f * (float) Math.sin(beatRad * 0.5f);
                localRotX = -0.06f * pulse;
                bounceY = pulse * 0.09f;
                bsy = 1.0f + 0.055f * pulse - 0.075f * squash;
                bsx = 1.0f / (float) Math.sqrt(bsy);
                bsz = bsx;
                interval = 2;
                baseInterp = 2;
            }
            default -> { // IDLE
                float p = animTimeSec * 4.5f;
                bsy = 1.0f + 0.032f * (float) Math.sin(p);
                bsx = 1.0f / (float) Math.sqrt(bsy);
                bsz = bsx;
                localRotX = -0.04f * (float) Math.sin(p);
                interval = 2;
                baseInterp = 2;
            }
        }

        float scale = spec.scale();
        float radius = spec.radius();
        float pivotY = radius * bsy * scale + bounceY * scale;

        float[] qYaw = quatY((float) Math.toRadians(yawDeg));
        float[] qBody = qYaw;
        if (Math.abs(localRotZ) > 1e-5f) {
            qBody = mulQuat(qBody, quatZ(localRotZ));
        }
        if (Math.abs(localRotX) > 1e-5f) {
            qBody = mulQuat(qBody, quatX(localRotX));
        }

        int n = parts.size();
        float[] txArr = new float[n];
        float[] tyArr = new float[n];
        float[] tzArr = new float[n];
        float[] sxArr = new float[n];
        float[] syArr = new float[n];
        float[] szArr = new float[n];
        float[] qxArr = new float[n];
        float[] qyArr = new float[n];
        float[] qzArr = new float[n];
        float[] qwArr = new float[n];

        for (int i = 0; i < n; i++) {
            PetVisualSpec.DisplayPart part = parts.get(i);
            boolean textQuad = part.isTextQuad();
            boolean squashed = textQuad && (Math.abs(bsx - 1.0f) > 1e-4f
                    || Math.abs(bsy - 1.0f) > 1e-4f
                    || Math.abs(bsz - 1.0f) > 1e-4f);

            float qLx = part.qx();
            float qLy = part.qy();
            float qLz = part.qz();
            float qLw = part.qw();
            float quadW = part.sx() * scale;
            float quadH = part.sy() * scale;

            if (squashed) {
                float[] baseR = rotateVec(qLx, qLy, qLz, qLw, 1.0f, 0.0f, 0.0f);
                float[] baseU = rotateVec(qLx, qLy, qLz, qLw, 0.0f, 1.0f, 0.0f);
                double srx = baseR[0] * bsx;
                double sry = baseR[1] * bsy;
                double srz = baseR[2] * bsz;
                double sux = baseU[0] * bsx;
                double suy = baseU[1] * bsy;
                double suz = baseU[2] * bsz;
                double scaleW = Math.sqrt(srx * srx + sry * sry + srz * srz);
                double scaleH = Math.sqrt(sux * sux + suy * suy + suz * suz);
                if (scaleW > 1e-5 && scaleH > 1e-5) {
                    double rx = srx / scaleW;
                    double ry = sry / scaleW;
                    double rz = srz / scaleW;
                    double tx = sux / scaleH;
                    double ty = suy / scaleH;
                    double tz = suz / scaleH;
                    double nx = ry * tz - rz * ty;
                    double ny = rz * tx - rx * tz;
                    double nz = rx * ty - ry * tx;
                    double nLen = Math.sqrt(nx * nx + ny * ny + nz * nz);
                    if (nLen > 1e-5) {
                        nx /= nLen;
                        ny /= nLen;
                        nz /= nLen;
                        double ux = ny * rz - nz * ry;
                        double uy = nz * rx - nx * rz;
                        double uz = nx * ry - ny * rx;
                        double uLen = Math.sqrt(ux * ux + uy * uy + uz * uz);
                        ux /= uLen;
                        uy /= uLen;
                        uz /= uLen;
                        float[] qSquashed = basisToQuat(rx, ry, rz, ux, uy, uz, nx, ny, nz);
                        qLx = qSquashed[0];
                        qLy = qSquashed[1];
                        qLz = qSquashed[2];
                        qLw = qSquashed[3];
                        quadW = part.sx() * (float) scaleW * scale;
                        quadH = part.sy() * (float) scaleH * scale;
                    }
                }
            } else if (textQuad) {
                quadW = part.sx() * bsx * scale;
                quadH = part.sy() * bsy * scale;
            }

            float[] qFinal = mulQuatPart(qBody, qLx, qLy, qLz, qLw);
            normalizeInPlace(qFinal);
            // Enforce quaternion double-cover sign continuity so client slerp never takes a 360° long arc
            float[] prev = prevPartQuats[i];
            float dot = prev[0] * qFinal[0] + prev[1] * qFinal[1] + prev[2] * qFinal[2] + prev[3] * qFinal[3];
            if (dot < 0.0f) {
                qFinal[0] = -qFinal[0];
                qFinal[1] = -qFinal[1];
                qFinal[2] = -qFinal[2];
                qFinal[3] = -qFinal[3];
            }
            prev[0] = qFinal[0];
            prev[1] = qFinal[1];
            prev[2] = qFinal[2];
            prev[3] = qFinal[3];

            float[] rotC = rotateVec(qBody, part.cx() * bsx * scale, part.cy() * bsy * scale, part.cz() * bsz * scale);
            if (textQuad) {
                // Offset TextDisplay origin so the single-space background rectangle centers on rotC
                float[] off = rotateVec(qFinal, -0.1f * quadW, -0.5f * quadH, 0.0f);
                txArr[i] = rotC[0] + off[0];
                tyArr[i] = pivotY + rotC[1] + off[1];
                tzArr[i] = rotC[2] + off[2];
                sxArr[i] = 8.0f * quadW;
                syArr[i] = 4.0f * quadH;
                szArr[i] = 1.0f;
            } else {
                float sfX = part.sx() * bsx * scale;
                float sfY = part.sy() * bsy * scale;
                float sfZ = part.sz() * bsz * scale;
                float[] halfOff = rotateVec(qFinal, 0.5f * sfX, 0.5f * sfY, 0.5f * sfZ);
                txArr[i] = rotC[0] - halfOff[0];
                tyArr[i] = pivotY + rotC[1] - halfOff[1];
                tzArr[i] = rotC[2] - halfOff[2];
                sxArr[i] = sfX;
                syArr[i] = sfY;
                szArr[i] = sfZ;
            }
            qxArr[i] = qFinal[0];
            qyArr[i] = qFinal[1];
            qzArr[i] = qFinal[2];
            qwArr[i] = qFinal[3];
        }

        // Sync viewer enter/leave set
        double viewDistSq = spec.viewDistance() * spec.viewDistance();
        Set<UUID> shouldSee = ConcurrentHashMap.newKeySet();
        for (ImpostorViewer v : world.getViewers()) {
            if (v == null || !v.online()) continue;
            double dx = v.x() - x;
            double dy = v.y() - y;
            double dz = v.z() - z;
            if (dx * dx + dy * dy + dz * dz <= viewDistSq) {
                shouldSee.add(v.uuid());
            }
        }

        for (UUID existing : activeViewers) {
            if (!shouldSee.contains(existing)) {
                activeViewers.remove(existing);
                backend.sendSingle(existing, destroyPacket);
            }
        }

        List<UUID> existingToUpdate = new ArrayList<>(shouldSee.size());
        float viewRange = (float) Math.max(0.5, spec.viewDistance() / 64.0);
        for (UUID vid : shouldSee) {
            if (activeViewers.add(vid)) {
                spawnFor(vid, x, y, z, interval, viewRange, txArr, tyArr, tzArr, sxArr, syArr, szArr, qxArr, qyArr, qzArr, qwArr);
            } else {
                existingToUpdate.add(vid);
            }
        }

        if (existingToUpdate.isEmpty()) {
            return;
        }

        int effInterp = teleported ? 0 : baseInterp;
        if (!teleported && (serverTick % interval) != 0 && activeAnchorInterpTicks == effInterp) {
            return;
        }

        List<Object> batch = new ArrayList<>(n + 3);
        if (activeAnchorInterpTicks != effInterp) {
            activeAnchorInterpTicks = effInterp;
            batch.add(buildAnchorMeta(effInterp, viewRange));
        }
        batch.add(backend.createTeleportPacket(anchorEntityId, x, y, z));
        for (int i = 0; i < n; i++) {
            PetVisualSpec.DisplayPart part = parts.get(i);
            batch.add(part.isTextQuad()
                    ? backend.createTextQuadUpdateMetaPacket(
                    partEntityIds[i], effInterp,
                    txArr[i], tyArr[i], tzArr[i],
                    sxArr[i], syArr[i], szArr[i],
                    qxArr[i], qyArr[i], qzArr[i], qwArr[i])
                    : backend.createBlockDisplayUpdateMetaPacket(
                    partEntityIds[i], effInterp,
                    txArr[i], tyArr[i], tzArr[i],
                    sxArr[i], syArr[i], szArr[i],
                    qxArr[i], qyArr[i], qzArr[i], qwArr[i]));
        }

        for (UUID vid : existingToUpdate) {
            backend.sendBundle(vid, batch);
        }
    }

    @Override
    public void removeViewer(UUID viewerId) {
        if (viewerId != null && activeViewers.remove(viewerId)) {
            backend.sendSingle(viewerId, destroyPacket);
        }
    }

    @Override
    public void despawnAll() {
        if (activeViewers.isEmpty()) {
            return;
        }
        for (UUID vid : activeViewers) {
            backend.sendSingle(vid, destroyPacket);
        }
        activeViewers.clear();
        activeAnchorInterpTicks = -1;
    }

    private void spawnFor(
            UUID viewerId,
            double x,
            double y,
            double z,
            int anchorInterpTicks,
            float viewRange,
            float[] tx,
            float[] ty,
            float[] tz,
            float[] sx,
            float[] sy,
            float[] sz,
            float[] qx,
            float[] qy,
            float[] qz,
            float[] qw
    ) {
        int n = parts.size();
        List<Object> spawnBatch = new ArrayList<>(2 * n + 4);
        spawnBatch.add(backend.createSpawnTextDisplayPacket(anchorEntityId, anchorUuid, x, y, z));
        spawnBatch.add(buildAnchorMeta(anchorInterpTicks, viewRange));
        for (int i = 0; i < n; i++) {
            PetVisualSpec.DisplayPart part = parts.get(i);
            int pid = partEntityIds[i];
            if (part.isTextQuad()) {
                spawnBatch.add(backend.createSpawnTextDisplayPacket(pid, partUuids[i], x, y, z));
                spawnBatch.add(backend.createTextQuadSpawnMetaPacket(
                        pid, viewRange, SPACE_TEXT,
                        tx[i], ty[i], tz[i],
                        sx[i], sy[i], sz[i],
                        qx[i], qy[i], qz[i], qw[i],
                        part.argb(), ImpostorDisplayRig.WORLD_LIGHTING
                ));
            } else {
                spawnBatch.add(backend.createSpawnBlockDisplayPacket(pid, partUuids[i], x, y, z));
                spawnBatch.add(backend.createBlockDisplaySpawnMetaPacket(
                        pid, part.blockKey(), viewRange,
                        tx[i], ty[i], tz[i],
                        sx[i], sy[i], sz[i],
                        qx[i], qy[i], qz[i], qw[i]
                ));
            }
        }
        spawnBatch.add(passengersPacket);
        backend.sendBundle(viewerId, spawnBatch);
    }

    private Object buildAnchorMeta(int posRotInterpTicks, float viewRange) {
        float shadowRadius = spec.groundShadow() ? spec.radius() * spec.scale() * 1.05f : 0.0f;
        float shadowStrength = spec.groundShadow() ? 0.55f : 0.0f;
        return backend.createAnchorMetaPacket(
                anchorEntityId, posRotInterpTicks, shadowRadius, shadowStrength, 0.0f, 0.0f, viewRange
        );
    }

    private static float[] quatX(float rad) {
        float h = 0.5f * rad;
        return new float[]{(float) Math.sin(h), 0f, 0f, (float) Math.cos(h)};
    }

    private static float[] quatY(float rad) {
        float h = 0.5f * rad;
        return new float[]{0f, (float) Math.sin(h), 0f, (float) Math.cos(h)};
    }

    private static float[] quatZ(float rad) {
        float h = 0.5f * rad;
        return new float[]{0f, 0f, (float) Math.sin(h), (float) Math.cos(h)};
    }

    private static float[] mulQuat(float[] a, float[] b) {
        return mulQuatPart(a, b[0], b[1], b[2], b[3]);
    }

    private static float[] mulQuatPart(float[] a, float bx, float by, float bz, float bw) {
        float ax = a[0], ay = a[1], az = a[2], aw = a[3];
        return new float[]{
                aw * bx + ax * bw + ay * bz - az * by,
                aw * by - ax * bz + ay * bw + az * bx,
                aw * bz + ax * by - ay * bx + az * bw,
                aw * bw - ax * bx - ay * by - az * bz
        };
    }

    private static void normalizeInPlace(float[] q) {
        float len = (float) Math.sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3]);
        if (len > 1e-6f) {
            float inv = 1.0f / len;
            q[0] *= inv;
            q[1] *= inv;
            q[2] *= inv;
            q[3] *= inv;
        }
    }

    private static float[] rotateVec(float[] q, float vx, float vy, float vz) {
        return rotateVec(q[0], q[1], q[2], q[3], vx, vy, vz);
    }

    private static float[] rotateVec(float qx, float qy, float qz, float qw, float vx, float vy, float vz) {
        float tx = 2.0f * (qy * vz - qz * vy);
        float ty = 2.0f * (qz * vx - qx * vz);
        float tz = 2.0f * (qx * vy - qy * vx);
        return new float[]{
                vx + qw * tx + (qy * tz - qz * ty),
                vy + qw * ty + (qz * tx - qx * tz),
                vz + qw * tz + (qx * ty - qy * tx)
        };
    }

    private static float[] basisToQuat(
            double m00, double m10, double m20,
            double m01, double m11, double m21,
            double m02, double m12, double m22
    ) {
        double trace = m00 + m11 + m22;
        double qw, qx, qy, qz;
        if (trace > 0.0) {
            double s = Math.sqrt(trace + 1.0) * 2.0;
            qw = 0.25 * s;
            qx = (m21 - m12) / s;
            qy = (m02 - m20) / s;
            qz = (m10 - m01) / s;
        } else if (m00 > m11 && m00 > m22) {
            double s = Math.sqrt(1.0 + m00 - m11 - m22) * 2.0;
            qw = (m21 - m12) / s;
            qx = 0.25 * s;
            qy = (m01 + m10) / s;
            qz = (m02 + m20) / s;
        } else if (m11 > m22) {
            double s = Math.sqrt(1.0 + m11 - m00 - m22) * 2.0;
            qw = (m02 - m20) / s;
            qx = (m01 + m10) / s;
            qy = 0.25 * s;
            qz = (m12 + m21) / s;
        } else {
            double s = Math.sqrt(1.0 + m22 - m00 - m11) * 2.0;
            qw = (m10 - m01) / s;
            qx = (m02 + m20) / s;
            qy = (m12 + m21) / s;
            qz = 0.25 * s;
        }
        double len = Math.sqrt(qx * qx + qy * qy + qz * qz + qw * qw);
        if (len > 1e-8) {
            qx /= len;
            qy /= len;
            qz /= len;
            qw /= len;
        }
        return new float[]{(float) qx, (float) qy, (float) qz, (float) qw};
    }
}
