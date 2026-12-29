package io.github.albertzweistein2.lfmouse;

/**
 * Combines camera, gyroscope and accelerometer. Times in ms on the common Android clock, distances in pixels at an
 * image width of 240 pixels.
 */
final class Fusion {
    // from mid-exposure to the matching gyroscope sample; measured on the device
    // norm: maps other ceiling heights to the reference height, see Calibration
    double norm = 1;
    double lag = 0, focal = 252, soft = 0.3, scale = 102, accShift = -4, blend = 0.4, smooth = 14, slow = 10;
    // against jitter after stopping: extra smoothing at low speed (ms) and slack that swallows tiny reversals
    double calm = 30, play = 0.015;
    private double fx, fy;
    // Rest lock: only real motion in the image opens it, vibrations (typing on the table) do not.
    double open = 0.1, close = 0.04, holdTime = 0.6;
    // Untouched on the table (gyroscope unrest in rad/s below touch) the coarser threshold applies.
    double openIdle = 0.3, touch = 0.005;
    double closeIdle = 0.12;
    private double unrest;
    // If gyroscope and accelerometer both report rest, the image must not move anything (light from a TV!).
    // Measured (rad/s, m/s²): lying 0.002/0.011, moving almost always above 0.014/0.07.
    double sleepGyro = 0.009, sleepAcc = 0.05;
    private double shake, meanX, meanY, meanZ, lastShake = -1;
    boolean asleep;
    // Image errors: a step that neither speed nor acceleration can explain is replaced by the expected one.
    double leap = 0.6;
    int leaps;
    private double stepX, stepY, jolt;
    private int doubted;
    double rawX, rawY; // distance before the rest lock, only for analysis
    // pointer acceleration: precise when slow (fine), far (wide) from speed fast (pixels/s)
    double fine = 0.5, wide = 1.25, fast = 25;
    // The wobble guard is strongest at rest and relaxes once the phone is really being moved.
    double softMoving = 0.05, softFrom = 5, softTo = 14;
    // Lifting to reposition, like a real mouse: upward speed in m/s. Measured: sliding up to 0.022, lifting from 0.04.
    double liftSpeed = 0.035, liftMax = 900, settle = 120;
    boolean liftDetect = true;
    int endReason; double liftTime;
    private double lowest, settledSince = -1;
    private double leanX, leanY, gRef = 9.81, upSpeed, liftSince, calmSince = -1, landed = -1, lastA = -1, gyroRate;
    private boolean leanInit;
    boolean lifted;
    double curX, curY; // pointer distance after acceleration
    private double outSpeed;
    static final double HORIZON = 140, DEAD = 0.15 * Math.PI / 180;
    static final int GN = 1024, AN = 256;

    private final double[] gt = new double[GN], gx = new double[GN], gy = new double[GN];
    private long gc;
    private double ax, ay, lastRx, lastRy, lastG = -1, tiltRate;
    private final double[] at = new double[AN], aax = new double[AN], aay = new double[AN];
    private long ac;
    private double g0x, g0y;
    private boolean gInit;
    private double prevTx, prevTy, lastFrame = -1, velX, velY, holdX, holdY, slowSince = -1;
    private boolean havePrev;
    double x, y, outX, outY; // measured and predicted position
    boolean still = true, paused;

    // Compensates slight turning of the hand (circles). Turning further than turnLimit degrees is intentional:
    // then the new heading applies immediately, as it does after every short rest.
    double turnTime = 2000, turnLimit = 10;
    private double heading;
    private boolean turned;

    void gyro(double rx, double ry, double rz, double t) {
        tiltRate = Math.hypot(rx, ry); gyroRate = Math.sqrt(rx * rx + ry * ry + rz * rz);
        if (lastG >= 0) unrest += (1 - Math.exp(-Math.max(0, t - lastG) / 150)) * (gyroRate * gyroRate - unrest);
        double sx = tiltRate > DEAD ? rx : 0, sy = tiltRate > DEAD ? ry : 0, dt = lastG < 0 ? 0 : (t - lastG) / 1000;
        if (lastG >= 0 && dt <= 0) return;
        if (dt < 0.2) { ax += (sx + lastRx) / 2 * dt; ay += (sy + lastRy) / 2 * dt; }
        if (dt < 0.2) {
            leanX += rx * dt; leanY += ry * dt;
            if (turnTime > 0) {
                heading += Math.abs(rz) > DEAD ? rz * dt : 0;
                double degrees = Math.toDegrees(Math.abs(heading));
                if (degrees > turnLimit) turned = true; else if (degrees < 1) turned = false;
                heading *= Math.exp(-dt * 1000 / (turned || lifted ? 80 : still ? 300 : turnTime));
            } else heading = 0;
        }
        lastRx = sx; lastRy = sy; lastG = t;
        int i = (int) (gc++ % GN);
        gt[i] = t; gx[i] = ax; gy[i] = ay;
    }

    void acc(double x, double y, double z, double t) {
        if (lastShake < 0) { meanX = x; meanY = y; meanZ = z; }
        double sq = (x - meanX) * (x - meanX) + (y - meanY) * (y - meanY) + (z - meanZ) * (z - meanZ);
        shake += (1 - Math.exp(-Math.max(0, t - lastShake) / 120)) * (sq - shake); lastShake = t;
        meanX += 0.02 * (x - meanX); meanY += 0.02 * (y - meanY); meanZ += 0.02 * (z - meanZ);
        asleep = sleepGyro > 0 && Math.sqrt(unrest) < sleepGyro && Math.sqrt(shake) < sleepAcc;
        double ex = Math.atan2(y, z), ey = Math.atan2(-x, z);
        if (!leanInit) { leanX = ex; leanY = ey; leanInit = true; }
        leanX += 0.003 * (ex - leanX); leanY += 0.003 * (ey - leanY); // gyroscope for fast changes, gravity for the long term
        double up = z * Math.cos(leanX) * Math.cos(leanY) - x * Math.sin(leanY) + y * Math.sin(leanX);
        double da = lastA < 0 ? 0 : Math.max(0, Math.min(0.05, (t - lastA) / 1000));
        lastA = t;
        if (gyroRate < 0.009) gRef += 0.01 * (up - gRef);
        upSpeed = (upSpeed + (up - gRef) * da) * Math.exp(-da / 0.35);
        if (!lifted && liftDetect && upSpeed > liftSpeed) { lifted = true; liftSince = t; calmSince = landed = settledSince = -1; lowest = 0; }
        else if (lifted && t - liftSince > 60) {
            if (landed < 0 && up - gRef > 4) landed = t; // touchdown shock
            if (gyroRate > 0.05) calmSince = -1; else if (calmSince < 0) calmSince = t;
            // gentle touchdown: first the phone sinks, then the sinking ends
            lowest = Math.min(lowest, upSpeed);
            if (lowest < -0.02 && upSpeed > lowest * 0.4 && Math.abs(up - gRef) < 0.6) { if (settledSince < 0) settledSince = t; } else settledSince = -1;
            endReason = landed > 0 && t - landed > 80 ? 1 : calmSince > 0 && t - calmSince > 60 ? 2 : settle > 0 && settledSince > 0 && t - settledSince > settle ? 3 : t - liftSince > liftMax ? 4 : 0;
            if (endReason > 0 || !liftDetect) { lifted = false; upSpeed = 0; liftTime = t - liftSince; }
        }
        double hit = Math.abs(Math.sqrt(x * x + y * y + z * z) - 9.81) + Math.hypot(x + 9.81 * ay - g0x, y - 9.81 * ax - g0y);
        jolt = Math.max(hit, jolt * Math.exp(-da / 0.04)); // strongest acceleration of the last 40 ms or so
        double lx = x + 9.81 * ay, ly = y - 9.81 * ax; // remove the share of gravity caused by tilt
        if (!gInit) { g0x = lx; g0y = ly; gInit = true; }
        double k = still || paused ? 0.05 : 0.0015;
        g0x += k * (lx - g0x); g0y += k * (ly - g0y);
        boolean use = tiltRate < 0.05;
        int i = (int) (ac++ % AN);
        double qx = use ? lx - g0x : 0, qy = use ? ly - g0y : 0, ch = Math.cos(heading), sh = Math.sin(heading);
        at[i] = t - accShift; aax[i] = ch * qx - sh * qy; aay[i] = sh * qx + ch * qy;
    }

    private void tilt(double t, double[] o) {
        if (gc == 0) { o[0] = o[1] = 0; return; }
        long i = gc - 1, min = Math.max(0, gc - GN);
        while (i > min && gt[(int) (i % GN)] > t) i--;
        int p = (int) (i % GN), q = (int) ((i + 1) % GN);
        if (i + 1 >= gc || t <= gt[p]) { o[0] = gx[p]; o[1] = gy[p]; return; }
        double k = (t - gt[p]) / (gt[q] - gt[p]);
        o[0] = gx[p] + k * (gx[q] - gx[p]); o[1] = gy[p] + k * (gy[q] - gy[p]);
    }

    private final double[] sum = new double[2];
    private void integral(double from, double to) {
        sum[0] = sum[1] = 0;
        for (long i = Math.max(1, ac - AN + 1); i < ac; i++) {
            int p = (int) (i % AN), o = (int) ((i - 1) % AN);
            if (at[p] <= from || at[p] > to) continue;
            double dt = Math.min(0.03, (at[p] - at[o]) / 1000);
            sum[0] += aax[p] * dt * scale; sum[1] += aay[p] * dt * scale;
        }
    }

    /** New camera image: shift and capture time; now = arrival time. */
    void frame(double dx, double dy, double tc, double now, boolean ok) {
        double[] a = new double[2];
        tilt(tc - lag, a);
        double tx = havePrev ? focal * (a[1] - prevTy) : 0, ty = havePrev ? -focal * (a[0] - prevTx) : 0;
        prevTx = a[0]; prevTy = a[1]; havePrev = true;
        double u = ok ? (dx - tx) * norm : 0, v = ok ? (dy - ty) * norm : 0, n = Math.hypot(u, v), speedNow = Math.hypot(velX, velY),
            part0 = Math.max(0, Math.min(1, (speedNow - softFrom) / (softTo - softFrom))), c = (soft + (softMoving - soft) * part0) * Math.hypot(tx, ty) * norm, k = n > c ? (n - c) / n : 0;
        u *= k; v *= k;
        double ch = Math.cos(heading), sh = Math.sin(heading), ur = ch * u - sh * v;
        v = sh * u + ch * v; u = ur;
        double h = lastFrame < 0 ? 0 : (tc - lastFrame) / 1000;
        if (leap > 0 && h > 0 && h < 0.1) {
            double allowed = leap + 2.5 * 129 * jolt * h * h + 0.4 * Math.hypot(tx, ty) * norm;
            if (Math.hypot(u - stepX, v - stepY) > allowed && doubted < 3) { doubted++; leaps++; u = stepX * 0.8; v = stepY * 0.8; }
            else doubted = 0;
        }
        stepX = 0.5 * (stepX + u); stepY = 0.5 * (stepY + v);
        double keep = Math.exp(-Math.min(0.2, Math.max(0, h)) / (still ? holdTime : 0.15));
        if (!lifted) { rawX += u; rawY += v; }
        holdX = holdX * keep + u; holdY = holdY * keep + v;
        double moved = Math.hypot(holdX, holdY);
        boolean quiet = Math.sqrt(unrest) < touch;
        if (still) {
            double open = quiet ? openIdle : this.open;
            if (moved > open) { // start without a jump: only the distance beyond the threshold counts
                double part = (moved - open) / moved;
                still = false; slowSince = -1; u = holdX * part; v = holdY * part;
            }
        } else if (moved > (quiet ? closeIdle : close)) slowSince = -1;
        else if (slowSince < 0) slowSince = now;
        else if (now - slowSince > 120) { still = true; holdX = holdY = 0; }
        if (lifted || asleep) { still = true; holdX = holdY = 0; }
        if (still || paused) { velX = velY = 0; lastFrame = tc; return; }
        x += u; y += v;
        if (h > 0 && h < 0.3) {
            integral((lastFrame + tc) / 2, tc); double mx = sum[0], my = sum[1];
            integral(lastFrame, tc); double px = velX + sum[0], py = velY + sum[1];
            velX = px + blend * (u / h + mx - px); velY = py + blend * (v / h + my - py);
        }
        lastFrame = tc;
    }

    /** Button press: pressing nudges the phone, so hold the pointer unless it is already moving. */
    void press() {
        if (outSpeed > 10) return;
        still = true; holdX = holdY = velX = velY = 0;
        x = fx = outX; y = fy = outY;
    }

    /** Predicted position for now; dt in ms since the last output. */
    void output(double now, double dt) {
        double lx = 0, ly = 0;
        if (!still && !paused && lastFrame >= 0) {
            double H = Math.max(0, Math.min(HORIZON, now - lastFrame));
            for (int i = 0; i < 6; i++) { integral(lastFrame, lastFrame + H * (i + 0.5) / 6); lx += (velX + sum[0]) * H / 6000; ly += (velY + sum[1]) * H / 6000; }
        }
        double speed = velX * velX + velY * velY, trust = speed / (speed + slow * slow); // very slow: do not predict
        lx *= trust; ly *= trust;
        double k = 1 - Math.exp(-dt / (smooth + calm * (1 - trust)));
        fx += k * (x + lx - fx); fy += k * (y + ly - fy);
        double ex = fx - outX, ey = fy - outY, e = Math.hypot(ex, ey);
        double sx = e > play ? ex * (e - play) / e : 0, sy = e > play ? ey * (e - play) / e : 0;
        outX += sx; outY += sy;
        if (dt <= 0) return;
        outSpeed += (1 - Math.exp(-dt / 50)) * (Math.hypot(sx, sy) / dt * 1000 - outSpeed);
        double q = Math.min(1, outSpeed / fast), gain = fine + (wide - fine) * q * q * (3 - 2 * q);
        curX += sx * gain; curY += sy * gain;
    }
}
