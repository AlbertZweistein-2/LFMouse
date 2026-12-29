package io.github.albertzweistein2.lfmouse;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.ImageFormat;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.camera2.*;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;
import android.media.Image;
import android.media.ImageReader;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;
import android.util.Range;
import android.view.KeyEvent;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import java.io.File;
import java.io.PrintWriter;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

public final class MainActivity extends Activity implements SensorEventListener, Pad.Listener {
    static final String TAG = "LFMouse";
    private static final int W = 120, H = 160;

    private Pad pad;
    private android.widget.FrameLayout root;
    private android.view.View overlay; // settings or tutorial
    private volatile Out out;
    private HandlerThread cameraThread, motionThread;
    private Handler camera, motion;
    private CameraDevice device;
    private ImageReader reader;
    private SensorManager sensors;
    private SharedPreferences prefs;
    private int rotation;
    private volatile double middle = 8; // half exposure + half readout, ms
    private volatile float gain;
    private volatile boolean precise;
    private volatile float upDown = 1.1f; // the camera measures about 10 % less distance lengthwise than across (measured at two places)
    private volatile Film film;
    private volatile Flow flow;
    private boolean running;

    private volatile Inertia inertia = new Inertia();
    private volatile double focalNow = 252, perMeter = 129;
    private double lastTurn = Double.NaN, t1, t2, tiltStepX, tiltStepY; // camera thread only

    // motion thread only
    private Fusion fusion;
    private Calibration calibration;
    private final double[] steps = new double[5];
    private double lastSend;
    private double lastOut, sentX, sentY;
    private PrintWriter record;
    private int frames, gyros;
    private double age, work, statsSince;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getPreferences(MODE_PRIVATE);
        pad = new Pad(this, this);
        pad.gain = gain = prefs.getFloat("gain", 100);
        pad.lift = prefs.getBoolean("lift", true);
        pad.light = prefs.getInt("light", 2);
        pad.panel = prefs.getInt("panel", 0);
        pad.bluetooth = prefs.getBoolean("bluetooth", false);
        for (int i = 0; i < Pad.SLOTS; i++) pad.slots[i] = prefs.getInt("slot" + i, 0x1E + i);
        placeLabel = placeName();
        upDown = prefs.getInt("upDown", 110) / 100f;
        pad.scrollStep = prefs.getInt("scrollStep", 18); pad.glide = prefs.getBoolean("glide", false);
        root = new android.widget.FrameLayout(this); root.addView(pad);
        setContentView(root);
        if (!prefs.getBoolean("tutorialDone", false)) showTutorial();
        brightness();
        getWindow().getInsetsController().hide(WindowInsets.Type.systemBars());
        getWindow().getInsetsController().setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        sensors = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
    }

    @Override protected void onStart() {
        super.onStart();
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) requestPermissions(new String[] { Manifest.permission.CAMERA }, 1);
        else begin();
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        boolean ok = r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED;
        if (code == 1) { if (ok) begin(); else pad.status(getString(R.string.no_camera_permission)); }
        if (code == 2) { if (ok) useBluetooth(true); else pad.banner(getString(R.string.no_bt_permission)); }
    }

    @Override protected void onPause() { super.onPause(); pad.releaseAll(); storePlace(); }
    @Override protected void onStop() { super.onStop(); end(); }

    @Override public void onBackPressed() {
        if (overlay instanceof Tutorial) { if (!((Tutorial) overlay).back()) finishTutorial(false); return; }
        if (overlay != null) { closeOverlay(); return; }
        if (!pad.cancelGuide()) { super.onBackPressed(); return; }
        if (running) motion.post(() -> { calibration = null; fusion.paused = false; stopRecording(); });
    }

    private void brightness() {
        WindowManager.LayoutParams a = getWindow().getAttributes();
        a.screenBrightness = new float[] { 0.01f, 0.12f, 0.45f, 1f }[pad.light];
        getWindow().setAttributes(a);
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if ((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return; // for development only
        if (i.hasExtra("open")) { int p = i.getIntExtra("page", 0); if ("tutorial".equals(i.getStringExtra("open"))) { showTutorial(); ((Tutorial) overlay).show(p); } else more(); }
        // Delayed because Android sometimes pauses the app briefly on delivery, which restarts the threads.
        if (i.getBooleanExtra("reset", false)) pad.postDelayed(this::reset, 800);
        if (i.getBooleanExtra("calibrate", false)) pad.postDelayed(pad::startGuide, 800);
        // recording during normal use, ends with "free false" or after 25 minutes
        if (i.hasExtra("free")) { boolean on = i.getBooleanExtra("free", false); pad.postDelayed(() -> { if (running) motion.post(() -> free(on)); }, 800); }
    }

    private void begin() {
        if (running) return;
        running = true;
        fusion = new Fusion(); fusion.liftDetect = pad.lift; tuned(fusion); calibration = null; precise = false; lastOut = sentX = sentY = 0; statsSince = now();
        motionThread = new HandlerThread("motion", android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY); motionThread.start(); motion = new Handler(motionThread.getLooper());
        cameraThread = new HandlerThread("camera", android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY); cameraThread.start(); camera = new Handler(cameraThread.getLooper());
        motion.post(this::connect);
        sensors.registerListener(this, sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE), 5000, 0, motion);
        sensors.registerListener(this, sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER), 5000, 0, motion);
        try { openCamera(); } catch (Exception e) { fail(e); }
    }

    private void end() {
        if (!running) return;
        running = false;
        pad.releaseAll();
        sensors.unregisterListener(this);
        motion.post(() -> { stopRecording(); if (out != null) out.close(); out = null; });
        if (device != null) device.close();
        device = null;
        cameraThread.quitSafely(); motionThread.quitSafely();
    }

    private void fail(Exception e) { Log.e(TAG, "Error", e); pad.status(getString(R.string.camera_error, e.getMessage())); }

    /** Values of the last calibration; without one, the values measured on the S24 apply. */
    private void tuned(Fusion f) {
        Fusion std = new Fusion(); f.focal = std.focal; f.lag = std.lag;
        f.focal = prefs.getFloat("focal", (float) f.focal); f.lag = prefs.getFloat("lag", (float) f.lag);
        f.norm = prefs.getFloat("norm", 1);
        focalNow = f.focal; perMeter = Calibration.REFERENCE / f.norm;
    }

    private void connect() {
        if (out != null) out.close();
        if (pad.bluetooth && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED)
            out = new Bluetooth(this, motion, prefs.getString("host", null), a -> prefs.edit().putString("host", a).apply());
        else { Link l = new Link(); l.start(); out = l; }
    }

    void useBluetooth(boolean on) {
        if (on && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] { Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE }, 2);
            return;
        }
        pad.releaseAll();
        pad.bluetooth = on; pad.invalidate();
        prefs.edit().putBoolean("bluetooth", on).apply();
        if (running) motion.post(this::connect);
        // make the phone visible the first time so the computer can find it
        if (on && prefs.getString("host", null) == null) pad.postDelayed(this::visible, 1500);
    }

    private void visible() { startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 180)); }

    /** Pair a new computer; one that is already connected stays connected. */
    void pair() {
        if (pad.bluetooth && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) visible();
        else { prefs.edit().remove("host").apply(); useBluetooth(true); }
    }

    private static double now() { return SystemClock.elapsedRealtimeNanos() / 1e6; }

    private void openCamera() throws CameraAccessException {
        CameraManager m = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
        for (String id : m.getCameraIdList()) {
            CameraCharacteristics c = m.getCameraCharacteristics(id);
            if (c.get(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_FRONT) continue;
            rotation = c.get(CameraCharacteristics.SENSOR_ORIENTATION);
            float[] mm = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS); android.util.SizeF chip = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
            // starting value for other phones; on the S24 the measured value was 7 % above the data sheet (235.7 -> 252)
            double guess = 1.07 * 320 * mm[0] / chip.getWidth();
            Log.i(TAG, "Focal length from data sheet * 1.07: " + guess);
            if (!prefs.contains("focal")) motion.post(() -> { fusion.focal = guess; focalNow = guess; });
            Range<Integer> fps = null;
            for (Range<Integer> r : c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES))
                if (fps == null || r.getUpper() > fps.getUpper() || (r.getUpper().equals(fps.getUpper()) && r.getLower() > fps.getLower())) fps = r;
            Log.i(TAG, "Camera " + id + " rotation " + rotation + " fps " + fps);
            final Range<Integer> rate = fps;
            freshFlow();
            reader = ImageReader.newInstance(640, 480, ImageFormat.YUV_420_888, 3);
            reader.setOnImageAvailableListener(r -> onImage(r), camera);
            m.openCamera(id, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice d) {
                    if (!running) { d.close(); return; }
                    device = d;
                    try { startSession(d, rate); } catch (Exception e) { fail(e); }
                }
                @Override public void onDisconnected(CameraDevice d) { d.close(); }
                @Override public void onError(CameraDevice d, int e) { d.close(); pad.status(getString(R.string.camera_error, String.valueOf(e))); }
            }, camera);
            return;
        }
        pad.status(getString(R.string.no_camera));
    }

    private void startSession(CameraDevice d, Range<Integer> fps) throws CameraAccessException {
        CaptureRequest.Builder q = d.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
        q.addTarget(reader.getSurface());
        q.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fps);
        q.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF);
        q.set(CaptureRequest.LENS_FOCUS_DISTANCE, 0.5f); // 2 m, roughly a ceiling
        q.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF);
        q.set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_FAST);
        d.createCaptureSession(new SessionConfiguration(SessionConfiguration.SESSION_REGULAR,
            Collections.singletonList(new OutputConfiguration(reader.getSurface())), camera::post, new CameraCaptureSession.StateCallback() {
                @Override public void onConfigured(CameraCaptureSession s) {
                    try {
                        s.setRepeatingRequest(q.build(), new CameraCaptureSession.CaptureCallback() {
                            @Override public void onCaptureCompleted(CameraCaptureSession x, CaptureRequest y, TotalCaptureResult r) {
                                Long e = r.get(CaptureResult.SENSOR_EXPOSURE_TIME), k = r.get(CaptureResult.SENSOR_ROLLING_SHUTTER_SKEW);
                                middle = ((e == null ? 0 : e) + (k == null ? 0 : k)) / 2e6;
                            }
                        }, camera);
                    } catch (Exception e) { if (running) fail(e); }
                }
                @Override public void onConfigureFailed(CameraCaptureSession s) { pad.status(getString(R.string.camera_error, "config")); }
            }));
    }

    private byte[] row = new byte[0];

    private void freshFlow() { Flow f = new Flow(W, H); flow = f; }

    private void onImage(ImageReader r) {
        Flow flow = this.flow;
        float[] g = new float[W * H];
        double tc;
        long t0 = System.nanoTime();
        try (Image im = r.acquireLatestImage()) {
            if (im == null) return;
            tc = im.getTimestamp() / 1e6 + middle;
            Image.Plane p = im.getPlanes()[0];
            ByteBuffer b = p.getBuffer();
            int stride = p.getRowStride();
            if (row.length < 640) row = new byte[640];
            // average 4x4 pixels and turn the image upright
            for (int y = 0; y < 480; y++) {
                b.position(y * stride); b.get(row, 0, 640);
                int cy = y >> 2;
                for (int x = 0; x < 640; x++) {
                    int cx = x >> 2, i = rotation == 270 ? (159 - cx) * W + cy : cx * W + (119 - cy);
                    g[i] += row[x] & 0xff;
                }
            }
        } catch (IllegalStateException e) { return; }
        for (int i = 0; i < g.length; i++) g[i] /= 16;
        Inertia in = inertia;
        double now = in.angle(Inertia.TURN, tc), step = -(now - lastTurn); // the image turns opposite to the phone
        lastTurn = now;
        if (t1 > 0 && t2 > 0 && tc - t2 < 100) { // expected change of speed in pixels: sliding + tilting
            double h = (tc - t1) / 1000, a = (tc + t1) / 2, b = (t1 + t2) / 2;
            double kx = in.angle(Inertia.TILT_X, tc) - in.angle(Inertia.TILT_X, t1), ky = in.angle(Inertia.TILT_Y, tc) - in.angle(Inertia.TILT_Y, t1);
            flow.pushX = (in.speed(Inertia.SPEED_X, a) - in.speed(Inertia.SPEED_X, b)) * h * perMeter / 2 + focalNow / 2 * (ky - tiltStepY);
            flow.pushY = (in.speed(Inertia.SPEED_Y, a) - in.speed(Inertia.SPEED_Y, b)) * h * perMeter / 2 - focalNow / 2 * (kx - tiltStepX);
            tiltStepX = kx; tiltStepY = ky;
        }
        t2 = t1; t1 = tc;
        Film f = film; if (f != null) f.add(tc, g);
        boolean ok = flow.update(g, step);
        double dx = flow.dx * 2, dy = flow.dy * 2, rot = flow.rot, ms = (System.nanoTime() - t0) / 1e6, tex = flow.texture;
        int bad = flow.bad, lost = flow.lost;
        motion.post(() -> onFlow(dx, dy, rot, tc, ok, ms, tex, bad, lost));
    }

    private void onFlow(double dx, double dy, double rot, double tc, boolean ok, double ms, double tex, int bad, int lost) {
        double t = now();
        fusion.frame(dx, dy, tc, t, ok);
        if (calibration != null && ok) calibration.frame(tc, dx, dy);
        frames++; age += t - tc; work += ms;
        if (record != null) record.printf(Locale.ROOT, "F,%.3f,%.3f,%.4f,%.4f,%.6f,%d,%b,%b,%.2f,%d,%.1f,%.1f%n", tc, t, dx, dy, rot, ok ? 1 : 0, fusion.still, fusion.lifted, tex, bad, middle, ms);
        if (t - statsSince > 1000) {
            double s = (t - statsSince) / 1000;
            int state = fusion.lifted ? R.string.state_lifted : fusion.asleep ? R.string.state_asleep : fusion.still ? R.string.state_still : R.string.state_moving;
            String link = out == null ? "" : getString(out.state());
            Log.i(TAG, String.format(Locale.ROOT, "%.0f fps, age %.0f ms, compute %.1f ms, gyro %.0f Hz, structure %.2f, outliers %d/48, lost %d, %s, %s%s",
                frames / s, age / frames, work / frames, gyros / s, tex, bad, lost, getString(state), link, out instanceof Bluetooth ? ((Bluetooth) out).traffic() : ""));
            pad.status(getString(R.string.status, link, placeLabel, Math.round(frames / s), getString(state)));
            frames = gyros = 0; age = work = 0; statsSince = t;
        }
    }

    @Override public void onSensorChanged(SensorEvent e) {
        double t = e.timestamp / 1e6, x = e.values[0], y = e.values[1], z = e.values[2];
        boolean isGyro = e.sensor.getType() == Sensor.TYPE_GYROSCOPE;
        if (record != null) record.printf(Locale.ROOT, "%s,%.3f,%.6f,%.6f,%.6f%n", isGyro ? "G" : "A", t, x, y, z);
        if (calibration != null) { if (isGyro) calibration.gyro(t, x, y); else calibration.acc(t, x, y); }
        if (!isGyro) { fusion.acc(x, y, z, t); inertia.acc(x, y, t); return; }
        gyros++;
        fusion.gyro(x, y, z, t);
        inertia.gyro(x, y, z, t);
        double n = now(), dt = n - lastOut;
        if (dt < 4) return;
        fusion.output(n, Math.min(50, dt));
        lastOut = n;
        if (record != null) record.printf(Locale.ROOT, "O,%.3f,%.4f,%.4f%n", n, fusion.curX, fusion.curY);
        Out o = out;
        if (o == null || !o.connected()) { sentX = fusion.curX; sentY = fusion.curY; return; }
        if (pad.bluetooth && n - lastSend < 8) return; // Bluetooth cannot take any number of reports
        double g = precise ? gain / 3 : gain, mx = (fusion.curX - sentX) * g, my = -(fusion.curY - sentY) * g * upDown;
        if (Math.hypot(mx, my) > 0.5) { o.move(mx, my); sentX = fusion.curX; sentY = fusion.curY; lastSend = n; }
    }

    @Override public void onAccuracyChanged(Sensor s, int a) { }

    /** Records motion values only, no images. */
    private void startRecording(String name) {
        stopRecording();
        try { record = new PrintWriter(new java.io.BufferedWriter(new java.io.FileWriter(new File(getFilesDir(), name)))); }
        catch (Exception e) { Log.e(TAG, "Recording", e); return; }
    }

    private void free(boolean on) {
        motion.removeCallbacks(stopLater);
        if (!on) { stopRecording(); return; }
        startRecording("session.csv");
        pad.banner(getString(R.string.s_record_run));
        pad.recording = true;
        motion.postDelayed(stopLater, 1500000); // 25 minutes at most
    }
    private final Runnable stopLater = this::stopRecording;

    private void stopRecording() {
        if (record == null) return;
        record.close(); record = null;
        Log.i(TAG, "Recording finished");
        pad.recording = false;
        pad.banner(null);
    }

    // controls
    @Override public void mark() { if (running) motion.post(() -> { if (record != null) { record.printf(Locale.ROOT, "X,%.3f%n", now()); record.flush(); } }); }
    private interface Send { void to(Out o); }
    private void send(Send s) { if (running) motion.post(() -> { if (out != null) s.to(out); }); }

    @Override public void button(int b, boolean down) {
        if (!running) return;
        motion.post(() -> {
            if (down) fusion.press();
            if (record != null) record.printf(Locale.ROOT, "B,%.3f,%d,%d%n", now(), b, down ? 1 : 0);
        });
        send(o -> o.button(b, down));
    }
    @Override public void wheel(int n) { int k = (prefs.getBoolean(scrollKey(), false) ? -n : n) * scrollForce(); send(o -> o.wheel(k)); }
    // macOS reverses the wheel only for Bluetooth, so the direction is stored per connection
    private String scrollKey() { return pad.bluetooth ? "scrollBluetooth" : "scrollCable"; }
    @Override public void key(int usage, boolean down) { send(o -> o.key(usage, down)); }
    @Override public void precise(boolean on) { if (running) motion.post(() -> { sentX = fusion.curX; sentY = fusion.curY; precise = on; }); }
    @Override public void pause(boolean on) { if (running) motion.post(() -> fusion.paused = on); }

    @Override public void setting(String name, int v) {
        SharedPreferences.Editor e = prefs.edit();
        switch (name) {
            case "gain": gain = v; e.putFloat("gain", v); break;
            case "lift": e.putBoolean("lift", v == 1); if (running) motion.post(() -> fusion.liftDetect = v == 1); break;
            case "light": e.putInt("light", v); brightness(); break;
            case "panel": e.putInt("panel", v); break;
            case "bluetooth": useBluetooth(v == 1); return;
        }
        e.apply();
    }

    // settings and tutorial are shown on top of the main view
    private void showOverlay(android.view.View v) { closeOverlay(); pad.releaseAll(); overlay = v; root.addView(v); }
    void closeOverlay() { if (overlay != null) root.removeView(overlay); overlay = null; pad.invalidate(); }
    private void refresh() { pad.invalidate(); if (overlay instanceof Settings) ((Settings) overlay).build(); if (overlay instanceof Tutorial) ((Tutorial) overlay).refresh(); }
    @Override public void more() { showOverlay(new Settings(this)); }
    void showTutorial() { showOverlay(new Tutorial(this)); }
    void finishTutorial(boolean calibrate) { prefs.edit().putBoolean("tutorialDone", true).apply(); closeOverlay(); if (calibrate) calibrate(); }
    void calibrate() { pad.startGuide(); }

    int speed() { return Math.round(gain); }
    void setSpeed(int v) { pad.gain = v; setting("gain", v); }
    int upDown() { return Math.round(upDown * 100); }
    void setUpDown(int v) { upDown = v / 100f; prefs.edit().putInt("upDown", v).apply(); }
    boolean liftOn() { return pad.lift; }
    void setLift(boolean on) { pad.lift = on; setting("lift", on ? 1 : 0); }
    boolean volumeOn() { return prefs.getBoolean("volume", true); }
    void setVolume(boolean on) { prefs.edit().putBoolean("volume", on).apply(); }
    int light() { return pad.light; }
    void setLight(int v) { pad.light = v; setting("light", v); }
    int slot(int i) { return pad.slots[i]; }
    boolean bluetoothOn() { return pad.bluetooth; }
    private static final int[] SCROLL = { 34, 24, 18, 11, 6 }; // dp per notch
    int scrollSpeed() { for (int i = 0; i < SCROLL.length; i++) if (SCROLL[i] == pad.scrollStep) return i + 1; return 3; }
    void setScrollSpeed(int v) { pad.scrollStep = SCROLL[v - 1]; prefs.edit().putInt("scrollStep", pad.scrollStep).apply(); }
    /** Some programs (WoW chat) round a single slow notch to zero, hence more than 1. */
    int scrollForce() { return prefs.getInt("scrollForce", 3); }
    void setScrollForce(int v) { prefs.edit().putInt("scrollForce", v).apply(); }
    boolean scrollTurned() { return prefs.getBoolean(scrollKey(), false); }
    void setScrollTurned(boolean on) { prefs.edit().putBoolean(scrollKey(), on).apply(); }
    boolean scrollGlide() { return pad.glide; }
    void setScrollGlide(boolean on) { pad.glide = on; prefs.edit().putBoolean("glide", on).apply(); }

    private static final String[] LANGUAGES = { "", "en", "de" };
    private String language(String tag) { return tag.isEmpty() ? getString(R.string.s_language_system) : tag.equals("de") ? "Deutsch" : "English"; }
    @android.annotation.TargetApi(33) String languageName() {
        android.os.LocaleList l = getSystemService(android.app.LocaleManager.class).getApplicationLocales();
        return language(l.isEmpty() ? "" : l.get(0).getLanguage());
    }
    @android.annotation.TargetApi(33) void chooseLanguage() {
        String[] names = new String[LANGUAGES.length]; for (int i = 0; i < names.length; i++) names[i] = language(LANGUAGES[i]);
        new AlertDialog.Builder(this).setItems(names, (d, i) -> getSystemService(android.app.LocaleManager.class).setApplicationLocales(android.os.LocaleList.forLanguageTags(LANGUAGES[i]))).show();
    }
    @Override public void onConfigurationChanged(android.content.res.Configuration c) { super.onConfigurationChanged(c); refresh(); }

    // Places: one calibration and speed per name. The active values are also stored directly in the preferences.
    private static final String[] PLACE_KEYS = { "focal", "lag", "norm", "gain" };

    private JSONArray places() {
        try { JSONArray a = new JSONArray(prefs.getString("places", "[]")); if (a.length() > 0) return a; } catch (JSONException e) { Log.w(TAG, "Places unreadable", e); }
        JSONArray a = new JSONArray(); a.put(snapshot(getString(R.string.s_place_default))); return a;
    }

    private volatile String placeLabel = "";

    private JSONObject snapshot(String name) {
        JSONObject o = new JSONObject();
        try { o.put("name", name); for (String k : PLACE_KEYS) if (prefs.contains(k)) o.put(k, prefs.getFloat(k, 0)); } catch (JSONException e) { throw new IllegalStateException(e); }
        return o;
    }

    int placeIndex(JSONArray a) { return Math.min(prefs.getInt("place", 0), a.length() - 1); }
    private String placeName() { JSONArray a = places(); return a.optJSONObject(placeIndex(a)).optString("name"); }

    /** Store the current values in the active place. */
    JSONArray storePlace() {
        JSONArray a = places(); int i = placeIndex(a);
        try { a.put(i, snapshot(a.getJSONObject(i).getString("name"))); } catch (JSONException e) { throw new IllegalStateException(e); }
        prefs.edit().putString("places", a.toString()).putInt("place", i).apply();
        return a;
    }

    void usePlace(JSONArray a, int i) {
        JSONObject o = a.optJSONObject(i);
        SharedPreferences.Editor e = prefs.edit().putString("places", a.toString()).putInt("place", i);
        for (String k : PLACE_KEYS) if (o.has(k)) e.putFloat(k, (float) o.optDouble(k)); else if (!k.equals("gain")) e.remove(k);
        e.apply();
        pad.gain = gain = prefs.getFloat("gain", 100); pad.invalidate();
        if (running) motion.post(() -> tuned(fusion));
        placeLabel = o.optString("name");
        flash(getString(R.string.s_place_now, placeLabel));
    }

    void newPlace() { askName(R.string.s_place_new, "", name -> { JSONArray a = storePlace(); a.put(snapshot(name)); usePlace(a, a.length() - 1); closeOverlay(); calibrate(); }); }
    void renamePlace() { askName(R.string.s_place_rename, placeName(), name -> { JSONArray a = storePlace(); int i = placeIndex(a); try { a.getJSONObject(i).put("name", name); } catch (JSONException e) { return; } usePlace(a, i); refresh(); }); }
    void deletePlace() {
        new AlertDialog.Builder(this).setTitle(getString(R.string.s_place_delete, placeName())).setPositiveButton(R.string.delete, (d, w) -> { JSONArray a = storePlace(); a.remove(placeIndex(a)); usePlace(a, 0); refresh(); }).setNegativeButton(R.string.cancel, null).show();
    }

    private void askName(int title, String old, java.util.function.Consumer<String> done) {
        android.widget.EditText t = new android.widget.EditText(this); t.setText(old); t.setSingleLine(); t.setHint(R.string.s_place_hint_name);
        new AlertDialog.Builder(this).setTitle(title).setView(t).setPositiveButton(R.string.ok, (d, i) -> { String s = t.getText().toString().trim(); if (!s.isEmpty()) done.accept(s); }).setNegativeButton("Abbrechen", null).show();
    }

    void filming() {
        if (!running || film != null) return;
        motion.post(() -> startRecording("images.csv"));
        film = new Film(new File(getFilesDir(), "images.bin"));
        pad.banner(getString(R.string.s_film_run));
        pad.postDelayed(() -> { Film f = film; film = null; if (f != null) f.close(); if (running) motion.post(this::stopRecording); flash(getString(R.string.s_film_done)); }, 60000);
    }

    void reset() {
        prefs.edit().remove("focal").remove("lag").remove("norm").apply();
        if (running) motion.post(() -> { Fusion f = new Fusion(); fusion.focal = f.focal; fusion.lag = f.lag; fusion.norm = 1; focalNow = f.focal; perMeter = Calibration.REFERENCE; });
        flash(getString(R.string.cal_reset_done));
    }

    private void flash(String s) { pad.banner(s); pad.postDelayed(() -> pad.banner(null), 6000); }

    void assign(int slot) {
        String[] names = new String[Keys.ALL.length];
        for (int i = 0; i < names.length; i++) names[i] = i == 0 ? getString(R.string.key_none_long) : i == 1 ? getString(R.string.key_middle_long) : Keys.name(getResources(), Keys.ALL[i]);
        new AlertDialog.Builder(this).setTitle(getString(R.string.s_key_sends, slot + 1)).setItems(names, (d, i) -> { pad.slots[slot] = Keys.ALL[i]; prefs.edit().putInt("slot" + slot, Keys.ALL[i]).apply(); refresh(); }).setNegativeButton(R.string.cancel, null).show();
    }

    @Override public void guide(int step, boolean last) {
        if (!running) return;
        motion.post(() -> {
            if (step == 1) { calibration = new Calibration(); fusion.paused = true; startRecording("calibration.csv"); }
            if (calibration == null) return;
            steps[step - 1] = now();
            if (record != null) record.printf(Locale.ROOT, "M,%.3f,%d%n", steps[step - 1], step);
            if (!last) return;
            Calibration c = calibration; calibration = null; fusion.paused = false; stopRecording();
            pad.banner(getString(R.string.cal_working));
            double[] t = steps.clone();
            new Thread(() -> {
                boolean ok = c.solve(t[0], t[1], t[1], t[3], t[3], t[4]);
                Log.i(TAG, String.format(Locale.ROOT, "Calibration %b %s focal %.0f lag %.0f fit %.3f scale %.0f windows %d spread %.2f height %b", ok, c.problem, c.focal, c.lag, c.tiltFit, c.scale, c.windows, c.spread, c.heightKnown));
                if (ok) prefs.edit().putFloat("focal", (float) c.focal).putFloat("lag", (float) c.lag).apply();
                if (ok && c.heightKnown) prefs.edit().putFloat("norm", (float) (Calibration.REFERENCE / c.scale)).apply();
                pad.banner(!ok ? getString(R.string.cal_failed, getString(problem(c.problem))) : c.heightKnown ? getString(R.string.cal_ok, c.focal / c.scale) : getString(R.string.cal_ok_tilt));
                pad.post(this::storePlace);
                if (ok && running) motion.post(() -> tuned(fusion));
                pad.postDelayed(() -> pad.banner(null), 6000);
            }).start();
        });
    }

    private static int problem(Calibration.Problem p) {
        switch (p) { case NO_ROCK: return R.string.cal_NO_ROCK; case WEAK_ROCK: return R.string.cal_WEAK_ROCK; case UNCLEAR: return R.string.cal_UNCLEAR; case REST: return R.string.cal_REST; default: return R.string.cal_DATA; }
    }

    @Override public boolean onKeyDown(int k, KeyEvent e) {
        if (!volumeOn() || (k != KeyEvent.KEYCODE_VOLUME_UP && k != KeyEvent.KEYCODE_VOLUME_DOWN)) return super.onKeyDown(k, e);
        if (e.getRepeatCount() == 0) pad.hardKey(k == KeyEvent.KEYCODE_VOLUME_UP ? 0 : 1, true);
        return true;
    }
    @Override public boolean onKeyUp(int k, KeyEvent e) {
        if (!volumeOn() || (k != KeyEvent.KEYCODE_VOLUME_UP && k != KeyEvent.KEYCODE_VOLUME_DOWN)) return super.onKeyUp(k, e);
        pad.hardKey(k == KeyEvent.KEYCODE_VOLUME_UP ? 0 : 1, false);
        return true;
    }
}
