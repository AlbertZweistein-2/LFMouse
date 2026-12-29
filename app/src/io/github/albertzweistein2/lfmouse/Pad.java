package io.github.albertzweistein2.lfmouse;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import java.util.ArrayList;
import java.util.List;

/** Main view: mouse buttons on top, switches below, then free space (palm), extra keys or a numpad. */
final class Pad extends View {
    interface Listener {
        void button(int b, boolean down);
        void wheel(int n);
        void key(int usage, boolean down);
        void precise(boolean on);
        void pause(boolean on);
        void setting(String name, int value);
        void more();
        void mark();
        void guide(int step, boolean last);
    }

    static final int SLOTS = 8;
    private static final int LEFT = 0, WHEEL = 1, PRECISE = 2, RIGHT = 3, LIFT = 4, GAIN = 5, PANEL = 6, LIGHT = 7, MODE = 8, MORE = 9, EXTRA = 10;
    private static final int[] GUIDE_TITLE = { R.string.cal_title_0, R.string.cal_title_1, R.string.cal_title_2, R.string.cal_title_3, R.string.cal_title_4 };
    private static final int[] GUIDE_TEXT = { R.string.cal_text_0, R.string.cal_text_1, R.string.cal_text_2, R.string.cal_text_3, R.string.cal_text_4 };
    private static final int[] LIGHTS = { R.string.light_0, R.string.light_1, R.string.light_2, R.string.light_3 };

    private static final class Zone { final RectF r = new RectF(); int kind, code, owner = -1; long since; boolean on; }

    private final List<Zone> zones = new ArrayList<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Listener listener;
    private final float dp;
    private float wheelY;
    private final android.graphics.Bitmap brand;
    private int guide = -1;
    private String status = "", banner;
    final int[] slots = new int[SLOTS];
    float gain;
    int scrollStep = 18; // dp per notch
    boolean glide;       // keep rolling after release
    private float scrollSpeed, scrollRest;
    private long scrollTime;
    private boolean wheelMoved, wheelHeld, coasting;
    private float wheelStart;
    volatile boolean recording;
    boolean lift, bluetooth;
    int light = 2; // 0 almost off, 1 dimmed, 2 medium, 3 white and full brightness (lights up the ceiling)
    int panel; // 0 free, 1 extra keys, 2 numpad

    Pad(Context c, Listener l) { super(c); listener = l; dp = getResources().getDisplayMetrics().density; status = str(R.string.starting); brand = android.graphics.BitmapFactory.decodeResource(getResources(), R.drawable.brand); }
    private String str(int id) { return getContext().getString(id); }

    void status(String s) { post(() -> { status = s; invalidate(); }); }
    void banner(String s) { post(() -> { banner = s; invalidate(); }); }
    void startGuide() { post(() -> { releaseAll(); guide = 0; invalidate(); }); }
    boolean guiding() { return guide >= 0; }

    private void add(int kind, int code, float x, float y, float w, float h) {
        Zone z = new Zone(); z.kind = kind; z.code = code; z.r.set(x * dp, y * dp, (x + w) * dp, (y + h) * dp); zones.add(z);
    }

    /** All measures in dp. */
    void layoutZones() {
        releaseAll();
        zones.clear();
        float w = getWidth() / dp, h = getHeight() / dp, g = 8, mid = 72, side = (w - mid - 4 * g) / 2;
        add(LEFT, 0, g, 104, side, 256);
        add(WHEEL, 0, 2 * g + side, 104, mid, 188);
        add(PRECISE, 0, 2 * g + side, 300, mid, 60);
        add(RIGHT, 0, 3 * g + side + mid, 104, side, 256);
        add(LIFT, 0, g, 368, (w - 3 * g) / 2, 46);
        add(GAIN, 0, 2 * g + (w - 3 * g) / 2, 368, (w - 3 * g) / 2, 46);
        float q = (w - 5 * g) / 4;
        for (int i = 0; i < 4; i++) add(PANEL + i, 0, g + i * (q + g), 422, q, 42);
        if (panel > 0) {
            int[] codes = panel == 1 ? slots : Keys.NUMPAD;
            float cell = Math.min(76, (h - 472 - 20) / 4 - g);
            for (int i = 0; i < codes.length; i++) add(EXTRA, panel == 1 ? i : codes[i], g + i % 4 * (q + g), 474 + i / 4 * (cell + g), q, cell);
        }
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { layoutZones(); }

    private String label(Zone z) {
        switch (z.kind) {
            case LEFT: return str(R.string.left);
            case WHEEL: return str(R.string.wheel);
            case PRECISE: return str(R.string.precise);
            case RIGHT: return str(R.string.right);
            case LIFT: return str(lift ? R.string.lift_on : R.string.lift_off);
            case GAIN: return getContext().getString(R.string.speed_n, Math.round(gain));
            case PANEL: return str(panel == 0 ? R.string.panel_keys : panel == 1 ? R.string.panel_numpad : R.string.panel_close);
            case LIGHT: return str(LIGHTS[light]);
            case MODE: return str(bluetooth ? R.string.bluetooth : R.string.cable);
            case MORE: return str(R.string.settings);
            default: return panel == 1 ? Keys.name(getResources(), slots[z.code]) : Keys.numpad(z.code);
        }
    }

    @Override protected void onDraw(Canvas c) {
        boolean dark = light == 0, white = light == 3;
        c.drawColor(white ? 0xFFFFFFFF : dark ? 0xFF000000 : 0xFF111417);
        if (guide >= 0) { drawGuide(c); return; }
        int text = white ? 0xFF000000 : dark ? 0xFF4A4F55 : 0xFFE8EAED, soft = white ? 0xFF333333 : dark ? 0xFF3A3F44 : 0xFFB6BDC4;
        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.LEFT); paint.setTextSize(13 * dp); paint.setColor(soft);
        float y = 56 * dp;
        for (String s : status.split("\n")) { c.drawText(s, 12 * dp, y, paint); y += 18 * dp; }
        if (banner != null) { paint.setColor(white ? 0xFF1B6B2C : 0xFF7FD18B); c.drawText(banner, 12 * dp, y, paint); }
        paint.setTextAlign(Paint.Align.CENTER);
        if (panel == 0) { // name in the free area
            float cx = getWidth() / 2f, cy = (472 * dp + getHeight()) / 2f, w = 58 * dp, h = w * brand.getHeight() / brand.getWidth();
            paint.setAlpha(255); paint.setColor(0xFFFFFFFF); paint.setAlpha(dark ? 40 : white ? 150 : 110);
            c.drawBitmap(brand, null, new RectF(cx - w / 2, cy - h / 2 - 18 * dp, cx + w / 2, cy + h / 2 - 18 * dp), paint);
            paint.setColor(white ? 0xFF8A8F94 : dark ? 0xFF22262A : 0xFF4A535C); paint.setTextSize(18 * dp); paint.setLetterSpacing(0.12f);
            c.drawText("LFMouse", cx, cy + h / 2 + 10 * dp, paint); paint.setLetterSpacing(0);
        }
        for (Zone z : zones) {
            boolean active = z.kind != GAIN && (z.owner >= 0 || z.on);
            if ((dark || white) && !active) { paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(dp); paint.setColor(white ? 0xFF888888 : 0xFF2A2E32); }
            else paint.setColor(active ? (white ? 0xFFA9C6F0 : 0xFF3F6FB5) : z.kind == LIFT && lift ? 0xFF2B4A3A : 0xFF252B31);
            c.drawRoundRect(z.r, 12 * dp, 12 * dp, paint);
            paint.setStyle(Paint.Style.FILL);
            if (z.kind == GAIN && !dark) { paint.setColor(white ? 0xFFD5E2F5 : 0xFF33475F); c.drawRoundRect(z.r.left, z.r.top, z.r.left + Math.max(24 * dp, z.r.width() * (gain - 20) / 380), z.r.bottom, 12 * dp, 12 * dp, paint); }
            paint.setColor(text); paint.setTextSize((z.kind >= PANEL && z.kind <= MORE ? 14 : z.kind == PRECISE ? 15 : z.kind == EXTRA ? 20 : 16) * dp);
            String name = label(z); float room = z.r.width() - 10 * dp, wide = paint.measureText(name);
            if (wide > room) paint.setTextSize(paint.getTextSize() * room / wide);
            c.drawText(name, z.r.centerX(), z.r.centerY() + 6 * dp, paint);
        }
    }

    private void drawGuide(Canvas c) {
        paint.setStyle(Paint.Style.FILL); paint.setTextAlign(Paint.Align.CENTER);
        c.drawColor(0xFF111417);
        float cx = getWidth() / 2f, y = getHeight() * 0.32f;
        paint.setColor(0xFFB6BDC4); paint.setTextSize(16 * dp);
        c.drawText(guide == 0 ? str(R.string.cal_abort) : getContext().getString(R.string.cal_step, guide, GUIDE_TITLE.length - 1), cx, y - 50 * dp, paint);
        paint.setColor(0xFFFFFFFF); paint.setTextSize(36 * dp); c.drawText(str(GUIDE_TITLE[guide]), cx, y, paint);
        paint.setTextSize(18 * dp); y += 44 * dp;
        for (String s : str(GUIDE_TEXT[guide]).split("\n")) { c.drawText(s, cx, y, paint); y += 26 * dp; }
        paint.setColor(0xFF3F6FB5); float t = getHeight() - 190 * dp;
        c.drawRoundRect(24 * dp, t, getWidth() - 24 * dp, t + 100 * dp, 18 * dp, 18 * dp, paint);
        paint.setColor(0xFFFFFFFF); paint.setTextSize(24 * dp);
        c.drawText(str(guide == 0 ? R.string.start : guide == GUIDE_TITLE.length - 1 ? R.string.done : R.string.next), cx, t + 58 * dp, paint);
    }

    boolean cancelGuide() { if (guide < 0) return false; guide = -1; invalidate(); return true; }

    @Override public boolean onTouchEvent(MotionEvent e) {
        int a = e.getActionMasked(), p = e.getActionIndex();
        if (guide >= 0) {
            if (a == MotionEvent.ACTION_UP && e.getY() > getHeight() - 200 * dp) {
                performHapticFeedback(HapticFeedbackConstants.CONFIRM);
                boolean last = guide == GUIDE_TITLE.length - 1;
                listener.guide(guide + 1, last);
                guide = last ? -1 : guide + 1;
                invalidate();
            }
            return true;
        }
        if (a == MotionEvent.ACTION_CANCEL) { releaseAll(); return true; }
        if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_POINTER_DOWN) {
            if (recording && e.getY(p) < 100 * dp) { listener.mark(); performHapticFeedback(HapticFeedbackConstants.CONFIRM); }
            for (Zone z : zones) if (z.owner < 0 && z.r.contains(e.getX(p), e.getY(p))) {
                z.owner = e.getPointerId(p); z.since = SystemClock.uptimeMillis();
                if (z.kind == WHEEL) {
                    // tap = middle click, resting finger = middle button held, swipe = scroll; a tap that stops coasting is no click
                    wheelY = wheelStart = e.getY(p); wheelMoved = coasting; wheelHeld = false; if (!coasting) postDelayed(holdWheel, 330);
                    coasting = false; scrollSpeed = 0; scrollTime = e.getEventTime(); removeCallbacks(coast); }
                if (z.kind == GAIN) setGain(z, e.getX(p)); else performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                press(z, true);
                break;
            }
        } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_POINTER_UP) {
            for (Zone z : zones) if (z.owner == e.getPointerId(p)) {
                z.owner = -1; press(z, false);
                if (z.kind == WHEEL) endWheel(true);
                if (z.kind == WHEEL && glide && e.getEventTime() - scrollTime < 80 && Math.abs(scrollSpeed) > 12) { scrollRest = 0; coasting = true; post(coast); }
                if (tap(z)) return true; // the layout was rebuilt
                break;
            }
        } else if (a == MotionEvent.ACTION_MOVE) {
            for (int k = 0; k < e.getPointerCount(); k++) for (Zone z : zones) if (z.owner == e.getPointerId(k)) {
                if (z.kind == GAIN) setGain(z, e.getX(k));
                if (z.kind == WHEEL && !wheelMoved && Math.abs(e.getY(k) - wheelStart) > 8 * dp) { wheelMoved = true; removeCallbacks(holdWheel); }
                if (z.kind == WHEEL && wheelMoved && !wheelHeld) {
                    int n = (int) ((e.getY(k) - wheelY) / (scrollStep * dp));
                    if (n != 0) {
                        long dt = Math.max(8, e.getEventTime() - scrollTime); scrollTime = e.getEventTime();
                        scrollSpeed = 0.5f * scrollSpeed + 0.5f * n * 1000 / dt; // notches per second
                        wheelY += n * scrollStep * dp; listener.wheel(n); performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    }
                }
            }
        }
        invalidate();
        return true;
    }

    private final Runnable coast = new Runnable() {
        @Override public void run() {
            scrollRest += scrollSpeed * 0.016f; scrollSpeed *= 0.95f;
            int n = (int) scrollRest;
            if (n != 0) { scrollRest -= n; listener.wheel(n); }
            if (Math.abs(scrollSpeed) > 3) postDelayed(this, 16); else coasting = false;
        }
    };

    private final Runnable holdWheel = this::pressWheel;
    private void pressWheel() { wheelHeld = true; listener.button(2, true); performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); }

    private void endWheel(boolean click) {
        removeCallbacks(holdWheel);
        if (wheelHeld) listener.button(2, false);
        else if (click && !wheelMoved) { listener.button(2, true); postDelayed(() -> listener.button(2, false), 40); }
        wheelHeld = false; wheelMoved = true;
    }

    private void setGain(Zone z, float x) {
        gain = 20 + 380 * Math.max(0, Math.min(1, (x - z.r.left) / z.r.width()));
        listener.setting("gain", Math.round(gain));
    }

    private void press(Zone z, boolean on) {
        switch (z.kind) {
            case LEFT: listener.button(0, on); break;
            case RIGHT: listener.button(1, on); break;
            case PRECISE: listener.precise(on); break;
            case LIFT: listener.pause(on); break;
            case EXTRA:
                int k = panel == 1 ? slots[z.code] : z.code;
                if (k == Keys.MIDDLE) listener.button(2, on); else if (k != Keys.NONE) listener.key(k, on);
        }
    }

    /** Release of a control; true if the layout changed. */
    private boolean tap(Zone z) {
        boolean quick = SystemClock.uptimeMillis() - z.since < 300;
        switch (z.kind) {
            case LIFT: if (quick) { lift = !lift; listener.setting("lift", lift ? 1 : 0); } return false;
            case PANEL: panel = (panel + 1) % 3; listener.setting("panel", panel); layoutZones(); return true;
            case LIGHT: light = (light + 1) % 4; listener.setting("light", light); return false;
            case MODE: listener.setting("bluetooth", bluetooth ? 0 : 1); return false;
            case MORE: listener.more(); return false;
            default: return false;
        }
    }

    /** Volume keys as mouse buttons. */
    void hardKey(int b, boolean down) {
        for (Zone z : zones) if (z.kind == (b == 0 ? LEFT : RIGHT)) z.on = down;
        listener.button(b, down); invalidate();
    }

    void releaseAll() {
        removeCallbacks(coast); coasting = false; endWheel(false);
        for (Zone z : zones) {
            if (z.owner >= 0) { z.owner = -1; press(z, false); }
            if (z.on) { z.on = false; press(z, false); }
        }
        invalidate();
    }
}
