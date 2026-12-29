package io.github.albertzweistein2.lfmouse;

import java.util.*;

/** Simulates circles under a synthetic ceiling: does the tracking stay in place? Prints the drift in pixels. */
public class SyntheticCeiling {
    public static void main(String[] a) {
        int from = a.length > 0 ? Integer.parseInt(a[0]) : 0, to = a.length > 0 ? from + 1 : 6; // optional: run a single mode
        for (int mode = from; mode < to; mode++) for (int v0 = 1; v0 < 3; v0++) {
            double keep = 1.5; boolean gy = v0 > 0;
            Random q = new Random(5); double[][] w = new double[25][3];
            for (double[] k : w) { k[0] = q.nextDouble() * .4; k[1] = (q.nextDouble() - .5) * .8; k[2] = q.nextDouble() * 6.28; }
            Flow f = new Flow(120, 160); f.keepShift = keep; f.joint = v0 == 2; if (keep == 0) f.keepTurn = 0;
            double lastX = 0, lastY = 0, x = 0, y = 0, R = 4, wx = 0, wy = 0, pa = 0, ex = 0, ey = 0; StringBuilder s = new StringBuilder();
            for (int i = 0; i <= 360; i++) {
                double t = 2 * Math.PI * i / 60, X = R * Math.cos(t) - R, Y = R * Math.sin(t), rot = mode == 1 || mode >= 3 ? 0.06 * Math.sin(t) : 0;
                float[] g = new float[120 * 160]; double c = Math.cos(rot), n = Math.sin(rot);
                for (int v = 0; v < 160; v++) for (int u = 0; u < 120; u++) {
                    double U = u - 59.5, V = v - 79.5, sx = c * U + n * V - X, sy = -n * U + c * V - Y, b = 80;
                    // mode 2: the lamp hangs lower and moves 1.5 times as fast
                    double lx = mode == 2 ? c * U + n * V - 1.5 * X : sx, ly = mode == 2 ? -n * U + c * V - 1.5 * Y : sy;
                    for (double[] k : w) b += 0.8 * Math.sin(k[0] * sx + k[1] * sy + k[2]);
                    b += 60 / (1 + Math.exp((Math.hypot(lx - 25, ly + 20) - 14) / 1.5));
                    if (mode >= 3) { // beams along y, 7 % closer, with little structure on and between them
                        double tl = mode == 4 ? 0.15 : 0, bx = (c * U + n * V - 1.07 * X) * Math.cos(tl) + (-n * U + c * V - 1.07 * Y) * Math.sin(tl);
                        double m1 = ((bx % 30) + 30) % 30; b = 80; for (double[] k : w) b += (mode == 5 ? 0.4 : 0.12) * Math.sin(k[0] * sx + k[1] * sy + k[2]);
                        b -= 25 / (1 + Math.exp((Math.abs(m1 - 15) - 5) / 0.8));
                    }
                    g[v * 120 + u] = (float) (b + 0.4 * q.nextGaussian());
                }
                // like the real app: tell the tracker the change of speed measured by the accelerometer, with some noise
                double mid = (rot + pa) / 2, stepX = Math.cos(mid) * (X - wx) - Math.sin(mid) * (Y - wy), stepY = Math.sin(mid) * (X - wx) + Math.cos(mid) * (Y - wy);
                f.pushX = stepX - lastX + 0.01 * q.nextGaussian(); f.pushY = stepY - lastY + 0.01 * q.nextGaussian(); lastX = stepX; lastY = stepY;
                f.update(g, gy ? rot - pa : Double.NaN); x += f.dx; y += f.dy;
                double m = (rot + pa) / 2; ex += Math.cos(m) * (X - wx) - Math.sin(m) * (Y - wy); ey += Math.sin(m) * (X - wx) + Math.cos(m) * (Y - wy); wx = X; wy = Y; pa = rot;
                if (i > 0 && i % 120 == 0) s.append(String.format(Locale.ROOT, " %.2f,%.2f", x - ex, y - ey));
            }
            System.out.printf(Locale.ROOT, "%-16s joint %b: drift after every 2 rounds%s | references %d%n", new String[] { "circle", "circle+turning", "low lamp", "beams", "beams, slanted", "beams+structure" }[mode], v0 == 2, s, f.renewed);
        }
    }
}
