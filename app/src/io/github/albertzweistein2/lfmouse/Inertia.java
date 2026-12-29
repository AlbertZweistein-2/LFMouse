package io.github.albertzweistein2.lfmouse;

/** Turn, tilt and speed according to the sensors. Written by the motion thread, read by the camera thread. */
final class Inertia {
    private static final int N = 512;
    static final int TURN = 0, TILT_X = 1, TILT_Y = 2, SPEED_X = 0, SPEED_Y = 1;
    private final double[] gt = new double[N], at = new double[N];
    private final double[][] g = new double[3][N], a = new double[2][N];
    private long gc, ac;
    private double lx, ly, lz, turn, tx, ty, zeroX, zeroY, sx, sy;

    private static double calm(double v) { return Math.abs(v) < 0.0026 ? 0 : v; } // below 0.15 degrees/s counts as still

    synchronized void gyro(double x, double y, double z, double t) {
        z = calm(z);
        if (gc > 0) {
            double d = Math.min(0.05, Math.max(0, (t - gt[(int) ((gc - 1) % N)]) / 1000));
            tx += (x + lx) / 2 * d; ty += (y + ly) / 2 * d; turn += (z + lz) / 2 * d;
        }
        lx = x; ly = y; lz = z;
        int i = (int) (gc++ % N); gt[i] = t; g[TURN][i] = turn; g[TILT_X][i] = tx; g[TILT_Y][i] = ty;
    }

    synchronized void acc(double x, double y, double t) {
        x += 9.81 * ty; y -= 9.81 * tx; // share of gravity caused by tilt
        if (ac == 0) { zeroX = x; zeroY = y; }
        zeroX += 0.003 * (x - zeroX); zeroY += 0.003 * (y - zeroY);
        if (ac > 0) { double d = Math.min(0.05, Math.max(0, (t - at[(int) ((ac - 1) % N)]) / 1000)); sx += (x - zeroX) * d; sy += (y - zeroY) * d; }
        int i = (int) (ac++ % N); at[i] = t; a[SPEED_X][i] = sx; a[SPEED_Y][i] = sy;
    }

    private static double read(double[] t, double[] v, long count, double x) {
        if (count == 0) return 0;
        long i = count - 1, min = Math.max(0, count - N);
        while (i > min && t[(int) (i % N)] > x) i--;
        int p = (int) (i % N), q = (int) ((i + 1) % N);
        if (i + 1 >= count || x <= t[p]) return v[p];
        return v[p] + (x - t[p]) / (t[q] - t[p]) * (v[q] - v[p]);
    }

    synchronized double angle(int which, double t) { return read(gt, g[which], gc, t); }
    synchronized double speed(int which, double t) { return read(at, a[which], ac, t); }
}
