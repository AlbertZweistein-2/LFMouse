package io.github.albertzweistein2.lfmouse;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Introduction on first start, later available from the settings. */
final class Tutorial extends FrameLayout {
    private static final int[] TITLE = { R.string.t_title_0, R.string.t_title_1, R.string.t_title_2, R.string.t_title_3, R.string.t_title_4, R.string.t_title_5, R.string.t_title_6, R.string.t_title_7 };
    private static final int[] TEXT = { R.string.t_text_0, R.string.t_text_1, R.string.t_text_2, R.string.t_text_3, R.string.t_text_4, R.string.t_text_5, R.string.t_text_6, R.string.t_text_7 };
    static final int PAGES = 8, CONNECT = 6, CALIBRATE = 7;
    private final MainActivity app;
    private final float dp;
    private int at;
    private final Art art;
    private final TextView title, text, back, next, extra, skip;

    Tutorial(MainActivity a) {
        super(a);
        app = a; dp = getResources().getDisplayMetrics().density;
        setBackgroundColor(Settings.BACK); setClickable(true);
        LinearLayout box = new LinearLayout(a); box.setOrientation(LinearLayout.VERTICAL); box.setPadding(px(24), px(48), px(24), px(32));
        skip = label(15, Settings.SOFT); skip.setText(R.string.skip); skip.setPadding(px(12), px(10), px(4), px(10)); skip.setOnClickListener(v -> app.finishTutorial(false));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2); p.gravity = Gravity.END; box.addView(skip, p);
        art = new Art(); box.addView(art, new LinearLayout.LayoutParams(-1, 0, 1));
        title = label(27, Settings.TEXT); title.setTypeface(Typeface.DEFAULT_BOLD); title.setPadding(0, px(14), 0, px(10)); box.addView(title);
        text = label(16, 0xFFC4CBD1); text.setLineSpacing(0, 1.2f); text.setMinLines(8); box.addView(text);
        extra = action(); box.addView(extra, new LinearLayout.LayoutParams(-1, px(52)));
        LinearLayout nav = new LinearLayout(a); back = action(); next = action();
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(0, px(52), 1), r = new LinearLayout.LayoutParams(0, px(52), 1.6f); r.leftMargin = px(10);
        nav.addView(back, l); nav.addView(next, r);
        LinearLayout.LayoutParams n = new LinearLayout.LayoutParams(-1, -2); n.topMargin = px(10); box.addView(nav, n);
        addView(box, new LayoutParams(-1, -1));
        back.setOnClickListener(v -> back()); next.setOnClickListener(v -> { if (at == PAGES - 1) app.finishTutorial(false); else show(at + 1); });
        extra.setOnClickListener(v -> { if (at == CONNECT) app.pair(); else app.finishTutorial(true); });
        show(0);
    }

    private int px(float v) { return Math.round(v * dp); }
    private TextView label(float size, int color) { TextView t = new TextView(app); t.setTextSize(size); t.setTextColor(color); return t; }
    private TextView action() { TextView t = label(17, Settings.TEXT); t.setGravity(Gravity.CENTER); return t; }
    private void paint(TextView t, int color) { android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable(); g.setColor(color); g.setCornerRadius(14 * dp); t.setBackground(g); }

    /** One page back; false on the first page. */
    boolean back() { if (at == 0) return false; show(at - 1); return true; }

    void refresh() { show(at); }

    void show(int page) {
        skip.setText(R.string.skip);
        at = page;
        title.setText(TITLE[page]); text.setText(TEXT[page]);
        back.setText(R.string.back); back.setVisibility(page == 0 ? INVISIBLE : VISIBLE); paint(back, Settings.KEY);
        next.setText(page == PAGES - 1 ? R.string.later : R.string.next);
        boolean offer = page == CONNECT || page == CALIBRATE;
        extra.setVisibility(offer ? VISIBLE : INVISIBLE); extra.setText(page == CONNECT ? R.string.t_pair : R.string.t_calibrate); paint(extra, Settings.ACCENT);
        paint(next, offer ? Settings.KEY : Settings.ACCENT);
        art.invalidate();
    }

    /** Simple drawings, all on a 200 x 150 canvas. */
    private final class Art extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Canvas c;
        Art() { super(app); p.setStrokeCap(Paint.Cap.ROUND); p.setTextAlign(Paint.Align.CENTER); }

        private void line(int color, float w, float... v) { p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(w); p.setColor(color); Path q = new Path(); q.moveTo(v[0], v[1]); for (int i = 2; i < v.length; i += 2) q.lineTo(v[i], v[i + 1]); c.drawPath(q, p); }
        private void box(int color, float x, float y, float w, float h, float r) { p.setStyle(Paint.Style.FILL); p.setColor(color); c.drawRoundRect(new RectF(x, y, x + w, y + h), r, r, p); }
        private void dot(int color, float x, float y, float r) { p.setStyle(Paint.Style.FILL); p.setColor(color); c.drawCircle(x, y, r, p); }
        private void word(String s, float x, float y, float size, int color) { p.setStyle(Paint.Style.FILL); p.setColor(color); p.setTextSize(size); c.drawText(s, x, y, p); }
        private void arrow(float x1, float y1, float x2, float y2) { line(BLUE, 3, x1, y1, x2, y2); double a = Math.atan2(y2 - y1, x2 - x1); for (int s = -1; s <= 1; s += 2) line(BLUE, 3, x2, y2, (float) (x2 - 9 * Math.cos(a + s * .55)), (float) (y2 - 9 * Math.sin(a + s * .55))); }
        private static final int BLUE = 0xFF7FA9E8, GREY = 0xFF4A535C, WARM = 0xFFFFD98A, PHONE = 0xFFDDE3E8;

        private void scene(boolean lamp) { // ceiling, table, phone from the side, field of view
            line(GREY, 4, 10, 12, 190, 12); line(GREY, 4, 20, 132, 180, 132);
            if (lamp) { line(GREY, 2, 100, 12, 100, 26); box(WARM, 84, 26, 32, 9, 4); }
            p.setStyle(Paint.Style.FILL); p.setColor(0x267FA9E8); Path q = new Path(); q.moveTo(82, 122); q.lineTo(42, 14); q.lineTo(126, 14); q.close(); c.drawPath(q, p);
            box(PHONE, 76, 122, 52, 7, 3); dot(BLUE, 82, 122, 3);
        }
        private void phone(float x, float y, float w, float h, int screen) { box(PHONE, x, y, w, h, 8); box(screen, x + 3, y + 3, w - 6, h - 6, 6); dot(PHONE, x + w / 2, y + 8, 2); }

        @Override protected void onDraw(Canvas canvas) {
            c = canvas; float s = Math.min(getWidth() / 200f, getHeight() / 165f);
            c.save(); c.translate((getWidth() - 200 * s) / 2, (getHeight() - 165 * s) / 2); c.scale(s, s);
            switch (at) {
                case 0: scene(true); arrow(136, 125, 166, 125); arrow(68, 125, 38, 125); break;
                case 1: phone(66, 6, 68, 134, 0xFF1D2227); dot(BLUE, 100, 14, 5); line(BLUE, 2, 107, 14, 140, 14); arrow(58, 74, 28, 74); arrow(142, 74, 172, 74); break;
                case 2: phone(62, 2, 76, 144, 0xFF1D2227); box(Settings.ACCENT, 69, 24, 24, 54, 4); box(GREY, 96, 24, 9, 38, 3); box(GREY, 96, 65, 9, 13, 3); box(Settings.ACCENT, 108, 24, 23, 54, 4); box(WARM, 139, 34, 4, 16, 2); box(WARM, 139, 54, 4, 16, 2); word("L", 81, 56, 14, 0xFFFFFFFF); word("R", 119, 56, 14, 0xFFFFFFFF); break;
                case 3: line(GREY, 4, 15, 132, 185, 132); box(PHONE, 24, 122, 48, 7, 3); box(0x66DDE3E8, 76, 74, 48, 7, 3); box(PHONE, 128, 122, 48, 7, 3); arrow(56, 114, 82, 88); arrow(120, 88, 146, 114); break;
                case 4: line(GREY, 4, 10, 12, 190, 12); line(GREY, 4, 20, 132, 180, 132); for (int i = 0; i < 5; i++) line(WARM, 2.5f, 82 + i * 9, 112, 58 + i * 21, 30); box(0xFFFFFFFF, 72, 118, 56, 9, 3); box(PHONE, 72, 125, 56, 4, 2); break;
                case 5: for (int i = 0; i < 2; i++) { float x = 14 + i * 98, top = i == 0 ? 20 : 62; line(GREY, 4, x, top, x + 74, top); line(GREY, 4, x + 4, 124, x + 70, 124); box(PHONE, x + 20, 115, 34, 6, 3); line(BLUE, 2, x + 62, top + 6, x + 62, 118); word(i == 0 ? "2,0 m" : "1,1 m", x + 36, (top + 124) / 2, 12, BLUE); dot(i == 0 ? Settings.ACCENT : GREY, x + 37, 144, 6); } break;
                case 6: phone(24, 30, 48, 92, 0xFF1D2227); box(PHONE, 118, 46, 66, 46, 5); box(0xFF1D2227, 122, 50, 58, 38, 3); box(PHONE, 108, 94, 86, 6, 3); for (int i = 0; i < 3; i++) dot(BLUE, 84 + i * 9, 76, 2.5f); line(BLUE, 2.5f, 140, 58, 140, 74, 144, 70, 148, 77); line(BLUE, 2.5f, 140, 58, 152, 69, 144, 70); break;
                default: scene(false); line(BLUE, 2, 158, 16, 158, 128); line(BLUE, 2, 152, 22, 158, 16, 164, 22); line(BLUE, 2, 152, 122, 158, 128, 164, 122); word("?", 174, 78, 20, BLUE); break;
            }
            for (int i = 0; i < PAGES; i++) dot(i == at ? BLUE : GREY, 100 + (i - (PAGES - 1) / 2f) * 9, 160, i == at ? 3 : 2);
            c.restore();
        }
    }
}
