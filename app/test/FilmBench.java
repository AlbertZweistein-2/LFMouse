package io.github.albertzweistein2.lfmouse;

import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;

/** Rates the tracking on an image recording made in the app. Referees: accelerometer and rest phases. */
public class FilmBench {
    static double d(String s) { return Double.parseDouble(s); }
    static double at(double[] t, double[] v, double x) { int a = 0, b = t.length - 1; if (x <= t[0]) return v[0]; if (x >= t[b]) return v[b]; while (b - a > 1) { int m = a + b >> 1; if (t[m] <= x) a = m; else b = m; } return v[a] + (x - t[a]) / (t[b] - t[a]) * (v[b] - v[a]); }
    public static void main(String[] a) throws Exception {
        List<double[]> G = new ArrayList<>(), A = new ArrayList<>();
        for (String l : Files.readAllLines(Path.of(a[1]))) { String[] p = l.split(","); if (p.length == 5 && p[0].equals("G")) G.add(new double[] { d(p[1]), d(p[2]), d(p[3]), d(p[4]) }); if (p.length == 5 && p[0].equals("A")) A.add(new double[] { d(p[1]), d(p[2]), d(p[3]), d(p[4]) }); }
        int m = G.size(); double[] gt = new double[m], tx = new double[m], ty = new double[m], tz = new double[m], gr = new double[m];
        for (int i = 0; i < m; i++) { double[] g = G.get(i); gt[i] = g[0]; gr[i] = Math.sqrt(g[1] * g[1] + g[2] * g[2] + g[3] * g[3]) * 57.3; if (i > 0) { double[] p = G.get(i - 1); double q = Math.min(.05, (g[0] - p[0]) / 1000); tx[i] = tx[i - 1] + (g[1] + p[1]) / 2 * q; ty[i] = ty[i - 1] + (g[2] + p[2]) / 2 * q; double z0 = Math.abs(g[3]) < .0026 ? 0 : g[3], z1 = Math.abs(p[3]) < .0026 ? 0 : p[3]; tz[i] = tz[i - 1] + (z0 + z1) / 2 * q; } }
        // acceleration without gravity, speed as its sum (slow zero offset removed)
        int k = A.size(); double[] at = new double[k], vx = new double[k], vy = new double[k], ax = new double[k], ay = new double[k]; double bx = A.get(0)[1], by = A.get(0)[2];
        for (int i = 0; i < k; i++) { double[] q = A.get(i); at[i] = q[0]; double lx = q[1] + 9.81 * at(gt, ty, q[0]), ly = q[2] - 9.81 * at(gt, tx, q[0]); if (i == 0) { bx = lx; by = ly; } bx += .003 * (lx - bx); by += .003 * (ly - by); ax[i] = lx - bx; ay[i] = ly - by; if (i > 0) { double w = Math.min(.05, (at[i] - at[i - 1]) / 1000); vx[i] = vx[i - 1] + ax[i] * w; vy[i] = vy[i - 1] + ay[i] * w; } }
        ByteBuffer bin; try (FileChannel c = FileChannel.open(Path.of(a[0]))) { bin = c.map(FileChannel.MapMode.READ_ONLY, 0, c.size()); } bin.order(ByteOrder.LITTLE_ENDIAN);
        int N = bin.capacity() / 38408; double[] T = new double[N]; for (int i = 0; i < N; i++) T[i] = bin.getDouble(i * 38408);
        boolean[] rest = new boolean[N]; for (int i = 0; i < N; i++) { double mx = 0; for (double t = T[i] - 150; t < T[i] + 150; t += 4) mx = Math.max(mx, at(gt, gr, t)); rest[i] = mx < 0.6; }
        double focal = 242, scale = 125;
        for (int c = 2; c < a.length; c++) {
            Flow f = new Flow(120, 160); String[] q = a[c].trim().split(" +"); boolean acc = true;
            for (int i = 0; i + 1 < q.length; i += 2) { if (q[i].equals("acc")) acc = q[i + 1].equals("1"); else if (q[i].equals("joint")) f.joint = q[i + 1].equals("1"); else Flow.class.getDeclaredField(q[i]).setDouble(f, d(q[i + 1])); }
            double[] X = new double[N], Y = new double[N]; double x = 0, y = 0, lr = 0; long ns = 0; int leaps = 0, nr = 0; double noise = 0, wander = 0; float[] g;
            double sx = 0, sy = 0;
            for (int i = 0; i < N; i++) {
                g = new float[19200]; for (int j = 0; j < 19200; j++) g[j] = (bin.getShort(i * 38408 + 8 + 2 * j) & 0xffff) / 64f;
                double r = at(gt, tz, T[i]); double h = i == 0 ? .0167 : (T[i] - T[i - 1]) / 1000;
                if (acc && i > 1) { double tm = (T[i] + T[i - 1]) / 2, tp = (T[i - 1] + T[i - 2]) / 2; f.pushX = (at(at, vx, tm) - at(at, vx, tp)) * h * scale / 2; f.pushY = (at(at, vy, tm) - at(at, vy, tp)) * h * scale / 2;
                    f.pushX += focal / 2 * (tilt(gt, ty, T, i) - tilt(gt, ty, T, i - 1)); f.pushY -= focal / 2 * (tilt(gt, tx, T, i) - tilt(gt, tx, T, i - 1)); }
                long t0 = System.nanoTime(); boolean ok = f.update(g, i == 0 ? 0 : -(r - lr)); ns += System.nanoTime() - t0; lr = r;
                double dx = 0, dy = 0; if (i > 0) { dx = f.dx * 2 - focal * (at(gt, ty, T[i]) - at(gt, ty, T[i - 1])); dy = f.dy * 2 + focal * (at(gt, tx, T[i]) - at(gt, tx, T[i - 1])); }
                x += dx; y += dy; X[i] = x; Y[i] = y;
                if (Math.hypot(dx - sx, dy - sy) > .7) leaps++; sx = .5 * (sx + dx); sy = .5 * (sy + dy);
                if (rest[i]) { noise += dx * dx + dy * dy; nr++; if (i > 12 && rest[i - 12]) wander = Math.max(wander, Math.hypot(X[i] - X[i - 12], Y[i] - Y[i - 12])); }
            }
            // swinging: range of positions 60-560 ms after each stop (sensors become quiet)
            double swing = 0; int stops = 0; double hold = -1e9;
            for (double t = T[0] + 500; t < T[N - 1] - 700; t += 10) {
                double b4 = 0, af = 0; for (double z = 10; z < 200; z += 10) b4 = Math.max(b4, Math.hypot(at(at, ax, t - z), at(at, ay, t - z))); for (double z = 60; z < 460; z += 10) af = Math.max(af, Math.hypot(at(at, ax, t + z), at(at, ay, t + z)));
                if (b4 > .5 && af < .22 && t - hold > 500) { hold = t; stops++; double x0 = 1e9, x1 = -1e9, y0 = 1e9, y1 = -1e9; for (double z = 60; z < 560; z += 16) { double u = at(T, X, t + z), v = at(T, Y, t + z); x0 = Math.min(x0, u); x1 = Math.max(x1, u); y0 = Math.min(y0, v); y1 = Math.max(y1, v); } swing += Math.hypot(x1 - x0, y1 - y0); }
            }
            if (System.getenv("CSV") != null) try (PrintWriter w = new PrintWriter(System.getenv("CSV") + c + ".csv")) {
                for (int i = 1; i < N; i++) w.printf(Locale.ROOT, "F,%.3f,%.3f,%.4f,%.4f,0,1,false%n", T[i], T[i] + 60, X[i] - X[i - 1] + focal * tilt(gt, ty, T, i), Y[i] - Y[i - 1] - focal * tilt(gt, tx, T, i));
                for (double[] z : G) w.printf(Locale.ROOT, "G,%.3f,%.6f,%.6f,%.6f%n", z[0], z[1], z[2], z[3]); for (double[] z : A) w.printf(Locale.ROOT, "A,%.3f,%.6f,%.6f,%.6f%n", z[0], z[1], z[2], z[3]); }
            StringBuilder s = new StringBuilder();
            s.append(String.format(Locale.ROOT, " swing %.2f (%d) |", swing / Math.max(1, stops), stops));
            for (int H : new int[] { 50, 100 }) for (int ax2 = 0; ax2 < 2; ax2++) { double[] P = ax2 == 0 ? X : Y, V = ax2 == 0 ? vx : vy; double aa = 0, ac = 0, cc = 0; int n = 0;
                for (double t = T[0] + 300; t < T[N - 1] - 300; t += 10) { double u = 0, w = 0; for (double z = -H; z <= H; z += 5) { double e = 1 - Math.abs(z) / H; u += e * at(at, ax2 == 0 ? ax : ay, t + z); w += e; } u /= w; double v = (at(T, P, t + H) - 2 * at(T, P, t) + at(T, P, t - H)) * 1e6 / H / H / scale; aa += u * u; ac += u * v; cc += v * v; n++; }
                s.append(String.format(Locale.ROOT, " %s%d r %.3f error %.2f", ax2 == 0 ? "across" : "along", H, ac / Math.sqrt(aa * cc), Math.sqrt((aa - 2 * ac + cc) / n))); }
            System.out.printf(Locale.ROOT, "%-46s rest step %.3f wander %.2f | jumps %d | %s | %.2f ms, references %d%n", a[c], Math.sqrt(noise / Math.max(1, nr)), wander, leaps, s, ns / 1e6 / N, f.renewed);
        }
    }
    static double tilt(double[] t, double[] v, double[] T, int i) { return at(t, v, T[i]) - at(t, v, T[i - 1]); }
}
