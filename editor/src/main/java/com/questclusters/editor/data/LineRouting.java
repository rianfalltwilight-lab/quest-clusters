package com.questclusters.editor.data;

/**
 * Pure-geometry path builder for decorative line routing modes ({@code straight}, {@code bezier},
 * {@code orthogonal}, {@code arc}). Returns packed {@code [x0, y0, x1, y1, ...]} screen-space coordinates.
 */
public final class LineRouting {
    private LineRouting() {
    }

    /**
     * Builds the polyline vertices from {@code (x1, y1)} to {@code (x2, y2)}, trimming {@code trimStart} and
     * {@code trimEnd} pixels along the departure/arrival tangents (used when an endpoint is an anchor dot).
     */
    public static double[] buildPath(double x1, double y1, double x2, double y2, String routing,
                                     double trimStart, double trimEnd) {
        String mode = routing == null ? LinePreset.ROUTING_STRAIGHT : routing;
        double dx = x2 - x1, dy = y2 - y1;
        double chord = Math.hypot(dx, dy);
        if (chord < 1e-3) {
            return new double[]{x1, y1, x2, y2};
        }
        double[] raw = switch (mode) {
            case LinePreset.ROUTING_BEZIER -> cubicBezier(x1, y1, x2, y2, chord);
            case LinePreset.ROUTING_ORTHOGONAL -> orthogonalRounded(x1, y1, x2, y2);
            case LinePreset.ROUTING_ARC -> singleArc(x1, y1, x2, y2, chord);
            default -> new double[]{x1, y1, x2, y2};
        };
        if (trimStart <= 0D && trimEnd <= 0D) {
            return raw;
        }
        return trimEndpoints(raw, trimStart, trimEnd);
    }

    private static double[] cubicBezier(double x1, double y1, double x2, double y2, double chord) {
        double dx = x2 - x1, dy = y2 - y1;
        double cx1, cy1, cx2, cy2;
        if (Math.abs(dx) >= Math.abs(dy)) {
            cx1 = x1 + dx * 0.5D;
            cy1 = y1;
            cx2 = x2 - dx * 0.5D;
            cy2 = y2;
        } else {
            cx1 = x1;
            cy1 = y1 + dy * 0.5D;
            cx2 = x2;
            cy2 = y2 - dy * 0.5D;
        }
        int steps = Math.max(10, Math.min(28, (int) Math.round(chord / 7D)));
        double[] pts = new double[(steps + 1) * 2];
        for (int i = 0; i <= steps; i++) {
            double t = i / (double) steps;
            double u = 1D - t;
            double b0 = u * u * u;
            double b1 = 3D * u * u * t;
            double b2 = 3D * u * t * t;
            double b3 = t * t * t;
            pts[i * 2] = b0 * x1 + b1 * cx1 + b2 * cx2 + b3 * x2;
            pts[i * 2 + 1] = b0 * y1 + b1 * cy1 + b2 * cy2 + b3 * y2;
        }
        return pts;
    }

    private static double[] orthogonalRounded(double x1, double y1, double x2, double y2) {
        double dx = x2 - x1, dy = y2 - y1;
        double adx = Math.abs(dx), ady = Math.abs(dy);
        if (adx < 2D || ady < 2D) {
            return new double[]{x1, y1, x2, y2};
        }
        boolean horizFirst = adx >= ady;
        double r = Math.min(14D, Math.min(adx, ady) * 0.35D);
        if (r < 2D) {
            if (horizFirst) {
                double mx = (x1 + x2) * 0.5D;
                return new double[]{x1, y1, mx, y1, mx, y2, x2, y2};
            } else {
                double my = (y1 + y2) * 0.5D;
                return new double[]{x1, y1, x1, my, x2, my, x2, y2};
            }
        }
        int arcSteps = 5;
        // start + (arcSteps+1) first corner + (arcSteps+1) second corner + end
        double[] pts = new double[(2 + (arcSteps + 1) * 2) * 2];
        int p = 0;
        pts[p++] = x1;
        pts[p++] = y1;
        if (horizFirst) {
            double mx = (x1 + x2) * 0.5D;
            double sx = Math.signum(dx), sy = Math.signum(dy);
            // Corner 1 around (mx - sx*r, y1 + sy*r): from (mx - sx*r, y1) to (mx, y1 + sy*r)
            double c1x = mx - sx * r, c1y = y1 + sy * r;
            for (int i = 0; i <= arcSteps; i++) {
                double a = (Math.PI * 0.5D) * (i / (double) arcSteps);
                pts[p++] = c1x + sx * r * Math.sin(a);
                pts[p++] = c1y - sy * r * Math.cos(a);
            }
            // Corner 2 around (mx + sx*r, y2 - sy*r): from (mx, y2 - sy*r) to (mx + sx*r, y2)
            double c2x = mx + sx * r, c2y = y2 - sy * r;
            for (int i = 0; i <= arcSteps; i++) {
                double a = (Math.PI * 0.5D) * (i / (double) arcSteps);
                pts[p++] = c2x - sx * r * Math.cos(a);
                pts[p++] = c2y + sy * r * Math.sin(a);
            }
        } else {
            double my = (y1 + y2) * 0.5D;
            double sx = Math.signum(dx), sy = Math.signum(dy);
            // Corner 1 around (x1 + sx*r, my - sy*r): from (x1, my - sy*r) to (x1 + sx*r, my)
            double c1x = x1 + sx * r, c1y = my - sy * r;
            for (int i = 0; i <= arcSteps; i++) {
                double a = (Math.PI * 0.5D) * (i / (double) arcSteps);
                pts[p++] = c1x - sx * r * Math.cos(a);
                pts[p++] = c1y + sy * r * Math.sin(a);
            }
            // Corner 2 around (x2 - sx*r, my + sy*r): from (x2 - sx*r, my) to (x2, my + sy*r)
            double c2x = x2 - sx * r, c2y = my + sy * r;
            for (int i = 0; i <= arcSteps; i++) {
                double a = (Math.PI * 0.5D) * (i / (double) arcSteps);
                pts[p++] = c2x + sx * r * Math.sin(a);
                pts[p++] = c2y - sy * r * Math.cos(a);
            }
        }
        pts[p++] = x2;
        pts[p] = y2;
        return pts;
    }

    private static double[] singleArc(double x1, double y1, double x2, double y2, double chord) {
        double mx = (x1 + x2) * 0.5D, my = (y1 + y2) * 0.5D;
        double ux = (x2 - x1) / chord, uy = (y2 - y1) / chord;
        // Normal that prefers bowing upward (negative screen Y) for an organic arch look
        double nx = -uy, ny = ux;
        if (ny > 0.05D || (Math.abs(ny) <= 0.05D && nx < 0D)) {
            nx = -nx;
            ny = -ny;
        }
        double bow = Math.min(64D, chord * 0.24D);
        double cx = mx + nx * bow, cy = my + ny * bow;
        int steps = Math.max(10, Math.min(24, (int) Math.round(chord / 8D)));
        double[] pts = new double[(steps + 1) * 2];
        for (int i = 0; i <= steps; i++) {
            double t = i / (double) steps;
            double u = 1D - t;
            pts[i * 2] = u * u * x1 + 2D * u * t * cx + t * t * x2;
            pts[i * 2 + 1] = u * u * y1 + 2D * u * t * cy + t * t * y2;
        }
        return pts;
    }

    /** Total arc length of a packed {@code [x0, y0, ...]} polyline. */
    public static double arcLength(double[] pts) {
        double sum = 0D;
        for (int i = 2; i < pts.length; i += 2) {
            sum += Math.hypot(pts[i] - pts[i - 2], pts[i + 1] - pts[i - 1]);
        }
        return sum;
    }

    private static double[] trimEndpoints(double[] pts, double trimStart, double trimEnd) {
        int n = pts.length / 2;
        if (n < 2) return pts;
        double[] cum = new double[n];
        for (int i = 1; i < n; i++) {
            cum[i] = cum[i - 1] + Math.hypot(pts[i * 2] - pts[(i - 1) * 2], pts[i * 2 + 1] - pts[(i - 1) * 2 + 1]);
        }
        double total = cum[n - 1];
        double s0 = Math.max(0D, trimStart);
        double s1 = Math.min(total, total - Math.max(0D, trimEnd));
        if (s1 - s0 < 0.5D) {
            double mid = total * 0.5D;
            double[] p = sampleAt(pts, cum, mid);
            return new double[]{p[0], p[1], p[0], p[1]};
        }
        double[] startPt = sampleAt(pts, cum, s0);
        double[] endPt = sampleAt(pts, cum, s1);
        int firstMid = 1;
        while (firstMid < n - 1 && cum[firstMid] <= s0 + 1e-4) firstMid++;
        int lastMid = n - 2;
        while (lastMid >= firstMid && cum[lastMid] >= s1 - 1e-4) lastMid--;
        int outCount = 2 + Math.max(0, lastMid - firstMid + 1);
        double[] out = new double[outCount * 2];
        int w = 0;
        out[w++] = startPt[0];
        out[w++] = startPt[1];
        for (int i = firstMid; i <= lastMid; i++) {
            out[w++] = pts[i * 2];
            out[w++] = pts[i * 2 + 1];
        }
        out[w++] = endPt[0];
        out[w] = endPt[1];
        return out;
    }

    private static double[] sampleAt(double[] pts, double[] cum, double s) {
        int n = cum.length;
        if (s <= 0D) return new double[]{pts[0], pts[1]};
        if (s >= cum[n - 1]) return new double[]{pts[(n - 1) * 2], pts[(n - 1) * 2 + 1]};
        for (int i = 1; i < n; i++) {
            if (cum[i] >= s) {
                double seg = cum[i] - cum[i - 1];
                double f = seg < 1e-6 ? 0D : (s - cum[i - 1]) / seg;
                return new double[]{
                        pts[(i - 1) * 2] + (pts[i * 2] - pts[(i - 1) * 2]) * f,
                        pts[(i - 1) * 2 + 1] + (pts[i * 2 + 1] - pts[(i - 1) * 2 + 1]) * f
                };
            }
        }
        return new double[]{pts[(n - 1) * 2], pts[(n - 1) * 2 + 1]};
    }
}
