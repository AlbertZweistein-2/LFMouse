package io.github.albertzweistein2.lfmouse;

import java.util.Arrays;

/**
 * Phone motion from the camera image: track 6x8 tiles separately (Lucas-Kanade), then robustly estimate their common
 * shift and rotation. Images are compared with a reference image that is only replaced after enough movement, so
 * errors do not add up while moving slowly or resting.
 */
final class Flow {
    static final int NX = 6, NY = 8, TILES = NX * NY;
    final int w, h;
    double keepShift = 1.5, keepTurn = 0.02; // replace the reference image after (pixels, rad); 0 = every image
    private float[] ref, refHalf;
    private double px, py, pr, vx, vy;
    int renewed;
    double doubt = 0.15; // tiles whose average mismatch is above this count much less
    boolean joint = true; // joint refinement over all tiles, see refine
    double grain = 0.8;   // share of the image noise that is removed from the measured structure
    // The expected step (last step + accelerometer) counts as much as it can be trusted (pixels)
    double trust = 0.1, model = 40; // uncertainty of the expectation; safety factor for the image
    double contrast = 1; // 1 = remove contrast changes per tile (light from TVs or lamps)
    double pushX, pushY;             // change of speed since the last image according to the sensor, set before update
    double damping = 1; // 1 = critically damped, 0 = speed follows the last step (oscillates)
    double coast = 1;   // share of the speed kept per image without confirmation by the image
    private double goalX, goalY, stepX, stepY, kxx, kxy, kyx, kyy;
    private boolean blended;
    private final double[] miss = new double[TILES], fit = new double[2];
    double dx, dy, rot, inliers = 1, texture;
    int lost, bad;

    Flow(int w, int h) { this.w = w; this.h = h; }

    private static float[] half(float[] d, int w, int h) {
        int W = w >> 1, H = h >> 1;
        float[] o = new float[W * H];
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
            int i = 2 * y * w + 2 * x;
            o[y * W + x] = (d[i] + d[i + 1] + d[i + w] + d[i + w + 1]) / 4;
        }
        return o;
    }

    /** Result: u, v, smallest eigenvalue (structure). */
    private static void track(float[] P, float[] C, int w, int h, int x0, int y0, int x1, int y1, double u, double v, double[] out) {
        double a = 0, b = 0, c = 0;
        for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) {
            int i = y * w + x;
            double gx = (P[i + 1] - P[i - 1]) / 2, gy = (P[i + w] - P[i - w]) / 2;
            a += gx * gx; b += gx * gy; c += gy * gy;
        }
        int n = (x1 - x0) * (y1 - y0);
        double eig = ((a + c) / 2 - Math.sqrt((a - c) * (a - c) / 4 + b * b)) / n, reg = n * 0.02, det = (a + reg) * (c + reg) - b * b;
        for (int it = 0; it < 5; it++) {
            double e = 0, f = 0, m = 0, sx = 0, sy = 0;
            for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) {
                double X = Math.min(w - 1.01, Math.max(0, x + u)), Y = Math.min(h - 1.01, Math.max(0, y + v));
                int X0 = (int) X, Y0 = (int) Y, j = Y0 * w + X0, i = y * w + x;
                double fx = X - X0, fy = Y - Y0;
                double r = (C[j] * (1 - fx) + C[j + 1] * fx) * (1 - fy) + (C[j + w] * (1 - fx) + C[j + w + 1] * fx) * fy - P[i];
                double gx = (P[i + 1] - P[i - 1]) / 2, gy = (P[i + w] - P[i - w]) / 2;
                m += r; sx += gx; sy += gy; e += r * gx; f += r * gy;
            }
            m /= n; e -= m * sx; f -= m * sy;
            double du = -(e * (c + reg) - f * b) / det, dv = -(f * (a + reg) - e * b) / det;
            u += du; v += dv;
            if (Math.abs(du) + Math.abs(dv) < 0.005) break;
        }
        out[0] = u; out[1] = v; out[2] = eig;
    }

    private static double median(double[] a, int n) {
        if (n == 0) return 0;
        double[] s = Arrays.copyOf(a, n);
        Arrays.sort(s);
        return s[n >> 1];
    }

    boolean update(float[] g) { return update(g, Double.NaN); }

    /** turn = image rotation since the last image according to the gyroscope (rad); NaN = estimate from the image. */
    boolean update(float[] g, double turn) {
        boolean known = !Double.isNaN(turn) && joint;
        double next = known ? pr + turn : pr;
        float[] c = half(g, w, h);
        dx = dy = rot = 0;
        if (ref == null) { renew(g, c); return true; }
        double[] X = new double[TILES], Y = new double[TILES], u = new double[TILES], v = new double[TILES], q = new double[TILES], eig = new double[TILES], e = new double[TILES], o = new double[3];
        int[] id = new int[TILES];
        int n = 0;
        for (int j = 0; j < NY; j++) for (int i = 0; i < NX; i++) {
            int x0 = Math.max(1, i * w / NX), x1 = Math.min(w - 1, (i + 1) * w / NX), y0 = Math.max(1, j * h / NY), y1 = Math.min(h - 1, (j + 1) * h / NY);
            double gu = px + vx - next * (y0 + y1 - h) / 2.0, gv = py + vy + next * (x0 + x1 - w) / 2.0;
            track(refHalf, c, w >> 1, h >> 1, Math.max(1, (x0 >> 1) - 3), Math.max(1, (y0 >> 1) - 3), Math.min((w >> 1) - 1, (x1 >> 1) + 3), Math.min((h >> 1) - 1, (y1 >> 1) + 3), gu / 2, gv / 2, o);
            track(ref, g, w, h, x0, y0, x1, y1, o[0] * 2, o[1] * 2, o);
            if (o[2] > 0.05 && Math.hypot(o[0], o[1]) < 15) {
                X[n] = (x0 + x1 - w) / 2.0; Y[n] = (y0 + y1 - h) / 2.0; u[n] = o[0]; v[n] = o[1]; double z = miss[j * NX + i] / doubt; id[n] = j * NX + i;
                q[n] = Math.min(1, o[2]) / (1 + z * z); eig[n++] = o[2];
            }
        }
        double r = known ? next : 0;
        if (known) for (int i = 0; i < n; i++) { u[i] += r * Y[i]; v[i] -= r * X[i]; } // remove the rotation first
        double mx = median(u, n), my = median(v, n);
        if (known) r = 0;
        int used = 0;
        for (int it = 0; it < 8 && n > 5; it++) {
            for (int i = 0; i < n; i++) e[i] = Math.hypot(u[i] - mx + r * Y[i], v[i] - my - r * X[i]);
            double sc = Math.max(0.08, 1.5 * median(e, n)), s = 0, sx = 0, sy = 0, su = 0, sv = 0;
            double[] W = new double[n];
            used = 0;
            for (int i = 0; i < n; i++) {
                double k = e[i] / sc;
                W[i] = q[i] / ((1 + k * k) * (1 + k * k));
                if (k < 1.5) used++;
                s += W[i]; sx += W[i] * X[i]; sy += W[i] * Y[i]; su += W[i] * u[i]; sv += W[i] * v[i];
            }
            double cx = sx / s, cy = sy / s, cu = su / s, cv = sv / s, num = 0, den = 1e-3;
            for (int i = 0; i < n; i++) {
                double A = X[i] - cx, B = Y[i] - cy;
                num += W[i] * (A * (v[i] - cv) - B * (u[i] - cu)); den += W[i] * (A * A + B * B);
            }
            r = known ? 0 : num / den; mx = cu + r * cy; my = cv - r * cx;
        }
        if (n > 5) for (int i = 0; i < n; i++) miss[id[i]] += 0.03 * (Math.min(1, e[i]) - miss[id[i]]);
        if (known) r = next;
        stepX = vx * coast + pushX; stepY = vy * coast + pushY; goalX = px + stepX; goalY = py + stepY; pushX = pushY = 0; blended = false;
        if (known && joint && n > 5) { fit[0] = mx; fit[1] = my; refine(g, r); if (Math.hypot(fit[0] - mx, fit[1] - my) < 3) { mx = fit[0]; my = fit[1]; } }
        boolean ok = n >= 8 && used >= n * 0.3 && !Double.isNaN(mx + my + r);
        if (ok) {
            // convert the pose relative to the reference into motion since the last image, seen from the current heading
            double c1 = Math.cos(r), s1 = Math.sin(r), c0 = Math.cos(pr), s0 = Math.sin(pr);
            double ex = (c1 * mx + s1 * my) - (c0 * px + s0 * py), ey = (-s1 * mx + c1 * my) - (-s0 * px + c0 * py);
            dx = c1 * ex - s1 * ey; dy = s1 * ex + c1 * ey; rot = r - pr;
            if (blended && damping > 0) {
                // correct the speed less than the position (beta = alpha^2 / (2 - alpha)), otherwise it oscillates
                double ix = mx - goalX, iy = my - goalY, a = 2 - kxx, d = 2 - kyy, nq = a * d - kxy * kyx;
                double jx = (d * ix + kxy * iy) / nq, jy = (kyx * ix + a * iy) / nq;
                double full = 1 - damping;
                vx = stepX + damping * (kxx * jx + kxy * jy) + full * ix; vy = stepY + damping * (kyx * jx + kyy * jy) + full * iy;
            } else { vx = mx - px; vy = my - py; }
            px = mx; py = my; pr = r;
        } else { lost++; vx = vy = 0; }
        texture = Math.sqrt(median(eig, n)); inliers = n == 0 ? 0 : (double) used / n; bad = TILES - used;
        if (!ok || inliers < 0.5 || Math.hypot(px, py) > keepShift || Math.abs(pr) > keepTurn) renew(g, c);
        return ok;
    }

    /**
     * Joint refinement with known rotation. A straight edge (ceiling beam) only reveals motion across it. On its own,
     * each tile guesses the rest. Here the equations of all tiles are summed before solving, so the weak structure of
     * the whole ceiling determines the motion along the beams.
     */
    private void refine(float[] g, double r) {
        double cos = Math.cos(r), sin = Math.sin(r), cx = (w - 1) / 2.0, cy = (h - 1) / 2.0;
        for (int it = 0; it < 4; it++) {
            double A = 0, B = 0, C = 0, E = 0, F = 0;
            for (int j = 0; j < NY; j++) for (int i = 0; i < NX; i++) {
                int x0 = Math.max(2, i * w / NX), x1 = Math.min(w - 2, (i + 1) * w / NX), y0 = Math.max(2, j * h / NY), y1 = Math.min(h - 2, (j + 1) * h / NY);
                double a = 0, b = 0, c = 0, e = 0, f = 0, sr = 0, sx = 0, sy = 0, rr = 0, st = 0, tt = 0, xt = 0, yt = 0, dt = 0; int n = 0;
                for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) {
                    double u = cos * (x - cx) - sin * (y - cy) + cx + fit[0], v = sin * (x - cx) + cos * (y - cy) + cy + fit[1];
                    if (u < 0 || v < 0 || u >= w - 1.01 || v >= h - 1.01) continue;
                    int U = (int) u, V = (int) v, k = V * w + U, q = y * w + x;
                    double fu = u - U, fv = v - V;
                    double d = (g[k] * (1 - fu) + g[k + 1] * fu) * (1 - fv) + (g[k + w] * (1 - fu) + g[k + w + 1] * fu) * fv - ref[q];
                    double gx = (ref[q + 1] - ref[q - 1]) / 2, gy = (ref[q + w] - ref[q - w]) / 2;
                    a += gx * gx; b += gx * gy; c += gy * gy; e += gx * d; f += gy * d; sr += d; sx += gx; sy += gy; rr += d * d; n++;
                    double p = ref[q]; st += p; tt += p * p; xt += gx * p; yt += gy * p; dt += d * p;
                }
                if (n < 100) continue;
                double m = sr / n, var = Math.max(1e-3, rr / n - m * m), z = miss[j * NX + i] / doubt;
                e -= m * sx; f -= m * sy; a -= sx * sx / n; b -= sx * sy / n; c -= sy * sy / n;
                if (contrast > 0) {
                    tt = tt - st * st / n + n; xt -= sx * st / n; yt -= sy * st / n; dt -= sr * st / n; // + n: do not overrate smooth tiles
                    double s = contrast / tt;
                    a -= s * xt * xt; b -= s * xt * yt; c -= s * yt * yt; e -= s * xt * dt; f -= s * yt * dt; var = Math.max(1e-3, var - s * dt * dt / n);
                }
                // tiles that do not follow the common motion have a large residual and count little
                double wt = trust > 0 ? 1 / ((1 + z * z) * (0.1 + var) * (1 + var) * model) : 1 / ((1 + z * z) * (0.3 + var) * (0.3 + var)), noise = grain * Math.min(var, 0.6) / 4 * n;
                A += wt * Math.max(0.3 * a, a - noise); B += wt * b; C += wt * Math.max(0.3 * c, c - noise); E += wt * e; F += wt * f;
            }
            if (trust > 0) {
                double w = 1 / (trust * trust);
                // share of the image in the result per direction: K = (M + w)^-1 M
                double q = (A + w) * (C + w) - B * B;
                kxx = ((C + w) * A - B * B) / q; kxy = w * B / q; kyx = kxy; kyy = ((A + w) * C - B * B) / q; blended = true;
                double ex = fit[0] - goalX, ey = fit[1] - goalY;
                A += w; C += w; E += w * (cos * ex + sin * ey); F += w * (-sin * ex + cos * ey);
            }
            double ridge = 1e-4 * (A + C) + 1e-9, det = (A + ridge) * (C + ridge) - B * B;
            if (det <= 0) return;
            // derivative in the rotated image: turn the step back into image direction
            double du = -(E * (C + ridge) - F * B) / det, dv = -(F * (A + ridge) - E * B) / det;
            fit[0] += cos * du - sin * dv; fit[1] += sin * du + cos * dv;
            if (Math.abs(du) + Math.abs(dv) < 0.002) return;
        }
    }

    private void renew(float[] g, float[] half) { ref = g; refHalf = half; px = py = pr = 0; renewed++; }
}
