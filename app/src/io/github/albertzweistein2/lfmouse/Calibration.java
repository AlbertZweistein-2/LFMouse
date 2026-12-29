package io.github.albertzweistein2.lfmouse;

import java.util.ArrayList;
import java.util.List;

/**
 * Adapts the app to phone, case and ceiling height. Rocking the phone yields the tilt compensation (gyroscope vs.
 * image), sliding it yields the scale (accelerometer vs. image).
 */
final class Calibration {
    private final List<double[]> flow = new ArrayList<>(), gyro = new ArrayList<>(), acc = new ArrayList<>();
    private final List<double[]> tilt = new ArrayList<>(), path = new ArrayList<>();
    static final double REFERENCE = 129; // pixels per metre in the setup Fusion was tuned for
    double focal, lag, tiltFit, scale, spread;
    int windows;
    boolean heightKnown;
    enum Problem { NONE, DATA, NO_ROCK, WEAK_ROCK, UNCLEAR, REST }
    Problem problem = Problem.NONE;

    void frame(double tc, double dx, double dy) { flow.add(new double[] { tc, dx, dy }); }
    void gyro(double t, double x, double y) { gyro.add(new double[] { t, x, y }); }
    void acc(double t, double x, double y) { acc.add(new double[] { t, x, y }); }

    private static double at(List<double[]> l, double t, int k) {
        int a = 0, b = l.size() - 1;
        if (t <= l.get(0)[0]) return l.get(0)[k];
        if (t >= l.get(b)[0]) return l.get(b)[k];
        while (b - a > 1) { int m = (a + b) >> 1; if (l.get(m)[0] <= t) a = m; else b = m; }
        double[] p = l.get(a), q = l.get(b);
        return p[k] + (t - p[0]) / (q[0] - p[0]) * (q[k] - p[k]);
    }

    /** Times: rest [r0, r1], sliding [s0, s1], rocking [w0, w1]. */
    boolean solve(double r0, double r1, double s0, double s1, double w0, double w1) {
        problem = Problem.NONE;
        if (flow.size() < 300 || gyro.size() < 1000 || acc.size() < 1000) return fail(Problem.DATA);
        double x = 0, y = 0;
        tilt.add(new double[] { gyro.get(0)[0], 0, 0 });
        for (int i = 1; i < gyro.size(); i++) {
            double[] p = gyro.get(i - 1), q = gyro.get(i); double d = (q[0] - p[0]) / 1000;
            x += (p[1] + q[1]) / 2 * d; y += (p[2] + q[2]) / 2 * d;
            tilt.add(new double[] { q[0], x, y });
        }
        // rocking: shift = focal length * tilt angle, search the best time offset
        double best = 2, turned = 0;
        for (int l = -60; l <= 80; l += 2) {
            double xx = 0, c = 0, tot = 0, px = Double.NaN, py = 0;
            for (double[] f : flow) {
                if (f[0] < w0 + 500 || f[0] > w1 - 500) continue;
                double tx = at(tilt, f[0] - l, 1), ty = at(tilt, f[0] - l, 2);
                if (!Double.isNaN(px)) { double a = tx - px, b = ty - py; xx += a * a + b * b; c += f[1] * b - f[2] * a; tot += f[1] * f[1] + f[2] * f[2]; }
                px = tx; py = ty;
            }
            if (xx == 0 || tot == 0) return fail(Problem.NO_ROCK);
            double rest = 1 - c * c / (xx * tot);
            if (rest < best) { best = rest; focal = c / xx; lag = l; turned = Math.sqrt(xx); }
        }
        tiltFit = 1 - best;
        if (turned * 57.3 < 1) return fail(Problem.WEAK_ROCK);
        if (tiltFit < 0.8 || focal < 80 || focal > 900) return fail(Problem.UNCLEAR);
        // sliding: accelerometer vs. curvature of the path
        x = y = 0; double ox = at(tilt, flow.get(0)[0] - lag, 1), oy = at(tilt, flow.get(0)[0] - lag, 2);
        for (double[] f : flow) {
            double tx = at(tilt, f[0] - lag, 1), ty = at(tilt, f[0] - lag, 2);
            x += f[1] - focal * (ty - oy); y += f[2] + focal * (tx - ox); ox = tx; oy = ty;
            path.add(new double[] { f[0], x, y });
        }
        double gx = 0, gy = 0, zx = at(tilt, (r0 + r1) / 2, 1), zy = at(tilt, (r0 + r1) / 2, 2); int n = 0;
        for (double[] a : acc) if (a[0] > r0 + 500 && a[0] < r1 - 300) { gx += a[1]; gy += a[2]; n++; }
        if (n < 50) return fail(Problem.REST);
        gx /= n; gy /= n;
        // scale per time window and axis; only windows where camera and sensor clearly agree count
        final double h = 150;
        List<double[]> a = new ArrayList<>();
        for (double[] v : acc) a.add(new double[] { v[0], v[1] - gx + 9.81 * (at(tilt, v[0], 2) - zy), v[2] - gy - 9.81 * (at(tilt, v[0], 1) - zx) });
        List<double[]> good = new ArrayList<>();
        for (double t0 = s0 + 500; t0 + 2000 < s1 - 300; t0 += 500) for (int k = 1; k <= 2; k++) {
            int m = 0, first = 0; double sa = 0, sc = 0, aa = 0, cc = 0, ac = 0;
            for (double t = t0; t < t0 + 2000; t += 20) {
                double sum = 0, w = 0;
                while (first < a.size() && a.get(first)[0] < t - h) first++;
                for (int i = first; i < a.size() && a.get(i)[0] < t + h; i++) { double q = 1 - Math.abs(a.get(i)[0] - t) / h; sum += q * a.get(i)[k]; w += q; }
                if (w == 0) continue;
                double u = sum / w, c = (at(path, t + h, k) - 2 * at(path, t, k) + at(path, t - h, k)) * 1e6 / (h * h);
                sa += u; sc += c; aa += u * u; cc += c * c; ac += u * c; m++;
            }
            if (m < 50) continue;
            aa -= sa * sa / m; cc -= sc * sc / m; ac -= sa * sc / m;
            double r = ac / Math.sqrt(aa * cc + 1e-12);
            if (r > 0.96 && Math.sqrt(aa / m) > 0.25) good.add(new double[] { ac / aa, r });
        }
        good.sort((u, v) -> Double.compare(u[0], v[0]));
        windows = good.size();
        if (windows >= 4) { scale = good.get(windows / 2)[0]; spread = good.get(windows * 3 / 4)[0] / good.get(windows / 4)[0]; }
        heightKnown = windows >= 4 && spread < 1.35 && scale > 30 && scale < 500;
        return true;
    }

    private boolean fail(Problem s) { problem = s; return false; }
}
