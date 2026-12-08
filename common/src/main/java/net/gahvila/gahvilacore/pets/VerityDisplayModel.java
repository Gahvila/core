package net.gahvila.gahvilacore.pets;

import java.util.ArrayList;
import java.util.List;

/**
 * Procedurally constructs Verity's resource-pack-free 3D UV-sphere using seamless
 * {@code TextDisplay} quads: 92 sunny-yellow sphere tiles ({@code #F2CC05}) and
 * 20 crisp black smiley face decals ({@code #101014}), 112 quads total.
 */
public final class VerityDisplayModel {

    public static final float RADIUS = 0.42f;
    private static final int BODY_ARGB = 0xFFF2CC05;
    private static final int FACE_ARGB = 0xFF101014;

    private VerityDisplayModel() {}

    public static PetVisualSpec.DisplayModelVisualSpec buildVisualSpec() {
        List<PetVisualSpec.DisplayPart> parts = new ArrayList<>(112);

        float centerR = RADIUS * 0.985f;

        // 1. UV-sphere latitude bands (88 yellow quads)
        addLatBand(parts, centerR, 0.0f, 22.5f, 16);
        addLatBand(parts, centerR, 22.5f, 22.5f, 16);
        addLatBand(parts, centerR, -22.5f, 22.5f, 16);
        addLatBand(parts, centerR, 45.0f, 22.5f, 12);
        addLatBand(parts, centerR, -45.0f, 22.5f, 12);
        addLatBand(parts, centerR, 67.5f, 22.5f, 8);
        addLatBand(parts, centerR, -67.5f, 22.5f, 8);

        // 2. Top (+Y) & bottom (-Y) pole caps (4 yellow quads -> 92 body quads total)
        float poleSize = (float) (2.0 * centerR * Math.sin(Math.toRadians(12.5)) * 1.16);
        addPoleQuads(parts, centerR, 1.0f, poleSize);
        addPoleQuads(parts, centerR, -1.0f, poleSize);

        // 3. Smooth 3-layer rounded oval eyes on +Z front hemisphere (6 black quads)
        addEye(parts, -0.22f * RADIUS, 0.17f * RADIUS, RADIUS + 0.008f);
        addEye(parts, 0.22f * RADIUS, 0.17f * RADIUS, RADIUS + 0.008f);

        // 4. Continuous 12-segment curved U-smile arc (12 black quads)
        for (int i = 0; i < 12; i++) {
            float u = -1.0f + 2.0f * (i / 11.0f);
            float fx = 0.58f * RADIUS * u;
            float fy = (-0.42f + 0.30f * u * u) * RADIUS;
            float fz = surfaceZ(fx, fy);
            float w = 0.155f * RADIUS;
            float h = 0.062f * RADIUS - 0.014f * RADIUS * u * u;
            addSurfaceQuad(
                    parts, FACE_ARGB,
                    fx, fy, fz, RADIUS + 0.009f,
                    w, h,
                    0.58f, 0.60f * u, 0.0f
            );
        }

        // 5. Cheek-corner dimple caps perpendicular to smile ends (2 black quads -> 20 face quads total)
        float[] cornerSigns = {-1.02f, 1.02f};
        for (float u : cornerSigns) {
            float fx = 0.58f * RADIUS * u;
            float fy = (-0.42f + 0.30f * u * u) * RADIUS;
            float fz = surfaceZ(fx, fy);
            addSurfaceQuad(
                    parts, FACE_ARGB,
                    fx, fy, fz, RADIUS + 0.009f,
                    0.105f * RADIUS, 0.045f * RADIUS,
                    -0.60f * u, 0.58f, 0.0f
            );
        }

        return new PetVisualSpec.DisplayModelVisualSpec(parts, RADIUS, 1.0f, 40.0, true);
    }

    private static void addLatBand(
            List<PetVisualSpec.DisplayPart> out,
            float centerR,
            float latDeg,
            float dLatDeg,
            int segs
    ) {
        double lat = Math.toRadians(latDeg);
        double sinLat = Math.sin(lat);
        double cosLat = Math.cos(lat);
        double dLatRad = Math.toRadians(dLatDeg);
        double dLonRad = 2.0 * Math.PI / segs;

        double maxCosLat = Math.cos(Math.toRadians(Math.max(0.0, Math.abs(latDeg) - 0.45 * dLatDeg)));
        float w = (float) (2.0 * centerR * maxCosLat * Math.tan(0.5 * dLonRad) * 1.10);
        float h = (float) (2.0 * centerR * Math.tan(0.5 * dLatRad) * 1.10);

        for (int i = 0; i < segs; i++) {
            double lon = i * dLonRad;
            double sinLon = Math.sin(lon);
            double cosLon = Math.cos(lon);

            double nx = sinLon * cosLat;
            double ny = sinLat;
            double nz = cosLon * cosLat;

            // Longitude tangent: right = (cos(lon), 0, -sin(lon)), orthogonal to n; up = n x right
            double rx = cosLon;
            double ry = 0.0;
            double rz = -sinLon;

            double ux = ny * rz - nz * ry;
            double uy = nz * rx - nx * rz;
            double uz = nx * ry - ny * rx;

            float[] q = basisToQuat(rx, ry, rz, ux, uy, uz, nx, ny, nz);
            out.add(PetVisualSpec.DisplayPart.textQuad(
                    BODY_ARGB,
                    (float) (nx * centerR),
                    (float) (ny * centerR),
                    (float) (nz * centerR),
                    w, h,
                    q[0], q[1], q[2], q[3]
            ));
        }
    }

    private static void addPoleQuads(
            List<PetVisualSpec.DisplayPart> out,
            float centerR,
            float signY,
            float poleSize
    ) {
        double nx = 0.0;
        double ny = signY;
        double nz = 0.0;
        for (int k = 0; k < 2; k++) {
            double ang = Math.toRadians(k * 45.0);
            double rx = Math.cos(ang);
            double ry = 0.0;
            double rz = -Math.sin(ang);

            double ux = ny * rz - nz * ry;
            double uy = nz * rx - nx * rz;
            double uz = nx * ry - ny * rx;

            float[] q = basisToQuat(rx, ry, rz, ux, uy, uz, nx, ny, nz);
            float y = signY * (centerR + (k == 1 ? 0.0005f : 0.0f));
            out.add(PetVisualSpec.DisplayPart.textQuad(
                    BODY_ARGB,
                    0f, y, 0f,
                    poleSize, poleSize,
                    q[0], q[1], q[2], q[3]
            ));
        }
    }

    private static void addEye(List<PetVisualSpec.DisplayPart> out, float fx, float fy, float surfR) {
        float fz = surfaceZ(fx, fy);
        addSurfaceQuad(out, FACE_ARGB, fx, fy, fz, surfR, 0.095f * RADIUS, 0.275f * RADIUS, 1f, 0f, 0f);
        addSurfaceQuad(out, FACE_ARGB, fx, fy, fz, surfR, 0.145f * RADIUS, 0.225f * RADIUS, 1f, 0f, 0f);
        addSurfaceQuad(out, FACE_ARGB, fx, fy, fz, surfR, 0.170f * RADIUS, 0.145f * RADIUS, 1f, 0f, 0f);
    }

    private static float surfaceZ(float fx, float fy) {
        double dSq = (double) fx * fx + (double) fy * fy;
        double rSq = (double) RADIUS * RADIUS;
        return (float) Math.sqrt(Math.max(0.04 * rSq, rSq - dSq));
    }

    private static void addSurfaceQuad(
            List<PetVisualSpec.DisplayPart> out,
            int argb,
            float px,
            float py,
            float pz,
            float surfR,
            float w,
            float h,
            float tanX,
            float tanY,
            float tanZ
    ) {
        double nLen = Math.sqrt((double) px * px + (double) py * py + (double) pz * pz);
        double nx = px / nLen;
        double ny = py / nLen;
        double nz = pz / nLen;

        double dot = tanX * nx + tanY * ny + tanZ * nz;
        double rx = tanX - dot * nx;
        double ry = tanY - dot * ny;
        double rz = tanZ - dot * nz;
        double rLen = Math.sqrt(rx * rx + ry * ry + rz * rz);
        if (rLen < 1e-5) {
            rx = 1.0;
            ry = 0.0;
            rz = 0.0;
        } else {
            rx /= rLen;
            ry /= rLen;
            rz /= rLen;
        }

        double ux = ny * rz - nz * ry;
        double uy = nz * rx - nx * rz;
        double uz = nx * ry - ny * rx;

        float[] q = basisToQuat(rx, ry, rz, ux, uy, uz, nx, ny, nz);
        out.add(PetVisualSpec.DisplayPart.textQuad(
                argb,
                (float) (nx * surfR),
                (float) (ny * surfR),
                (float) (nz * surfR),
                w, h,
                q[0], q[1], q[2], q[3]
        ));
    }

    /**
     * Converts orthonormal right-handed rotation matrix columns (R, U, N) to unit quaternion [qx, qy, qz, qw].
     */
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
