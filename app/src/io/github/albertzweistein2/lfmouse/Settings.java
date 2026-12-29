package io.github.albertzweistein2.lfmouse;

import android.app.AlertDialog;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import org.json.JSONArray;
import org.json.JSONObject;

/** Settings on top of the main view. The mouse keeps running behind it, so changes can be felt immediately. */
final class Settings extends ScrollView {
    static final int BACK = 0xFF111417, CARD = 0xFF1D2227, KEY = 0xFF2C333A, ACCENT = 0xFF3F6FB5, TEXT = 0xFFE8EAED, SOFT = 0xFF9AA3AB;
    private final MainActivity app;
    private final LinearLayout page;
    private final float dp;
    private LinearLayout card;
    private boolean advanced;

    Settings(MainActivity a) {
        super(a);
        app = a; dp = getResources().getDisplayMetrics().density;
        setBackgroundColor(BACK); setClickable(true); setVerticalScrollBarEnabled(false);
        page = new LinearLayout(a); page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(px(16), px(52), px(16), px(40));
        addView(page);
        build();
    }

    private int px(float v) { return Math.round(v * dp); }

    void build() {
        page.removeAllViews();
        LinearLayout head = new LinearLayout(app); head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text(app.getString(R.string.settings), 26, TEXT); title.setTypeface(Typeface.DEFAULT_BOLD);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        head.addView(button(app.getString(R.string.done), true, app::closeOverlay), new LinearLayout.LayoutParams(px(84), px(46)));
        page.addView(head);

        section(R.string.s_place);
        JSONArray all = app.storePlace(); int now = app.placeIndex(all);
        for (int i = 0; i < all.length(); i++) {
            JSONObject o = all.optJSONObject(i); int at = i;
            RadioButton r = new RadioButton(app);
            r.setText(app.getString(R.string.s_place_row, o.optString("name"), o.optDouble("focal", 252) * o.optDouble("norm", 1) / Calibration.REFERENCE));
            r.setTextSize(17); r.setTextColor(TEXT); r.setChecked(i == now); r.setMinHeight(px(46));
            r.setOnClickListener(v -> { app.usePlace(all, at); build(); });
            card.addView(r);
        }
        String name = all.optJSONObject(now).optString("name");
        card.addView(wide(button(app.getString(R.string.s_calibrate, name), true, () -> { app.closeOverlay(); app.calibrate(); })));
        row(button(app.getString(R.string.s_place_new), false, app::newPlace), button(app.getString(R.string.s_place_rename), false, app::renamePlace),
            all.length() > 1 ? button(app.getString(R.string.delete), false, app::deletePlace) : null);
        hint(R.string.s_place_hint);

        section(R.string.s_pointer);
        slider(20, 400, app.speed(), v -> app.getString(R.string.s_speed, v), app::setSpeed);
        slider(80, 200, app.upDown(), v -> app.getString(R.string.s_updown, v), app::setUpDown);
        toggle(R.string.s_lift, R.string.s_lift_hint, app.liftOn(), app::setLift);
        toggle(R.string.s_volume, R.string.s_volume_hint, app.volumeOn(), app::setVolume);

        section(R.string.s_scroll);
        slider(1, 5, app.scrollSpeed(), v -> app.getString(R.string.s_scroll_speed, v), app::setScrollSpeed);
        slider(1, 8, app.scrollForce(), v -> app.getString(R.string.s_scroll_force, v), app::setScrollForce);
        hint(R.string.s_scroll_force_hint);
        toggle(R.string.s_scroll_turn, R.string.s_scroll_turn_hint, app.scrollTurned(), app::setScrollTurned);
        toggle(R.string.s_scroll_glide, 0, app.scrollGlide(), app::setScrollGlide);

        section(R.string.s_light);
        View[] lights = new View[4]; int[] names = { R.string.light_name_0, R.string.light_name_1, R.string.light_name_2, R.string.light_name_3 };
        for (int i = 0; i < 4; i++) { int level = i; lights[i] = button(app.getString(names[i]), app.light() == i, () -> { app.setLight(level); build(); }); }
        row(lights);
        hint(R.string.s_light_hint);

        section(R.string.s_keys);
        for (int line = 0; line < 2; line++) {
            View[] v = new View[4];
            for (int i = 0; i < 4; i++) { int slot = line * 4 + i; v[i] = button(Keys.name(getResources(), app.slot(slot)), false, () -> app.assign(slot)); }
            row(v);
        }
        hint(R.string.s_keys_hint);

        section(R.string.s_connection);
        row(button(app.getString(R.string.bluetooth), app.bluetoothOn(), () -> { app.useBluetooth(true); build(); }), button(app.getString(R.string.cable), !app.bluetoothOn(), () -> { app.useBluetooth(false); build(); }));
        if (app.bluetoothOn()) { card.addView(wide(button(app.getString(R.string.s_pair), false, app::pair))); hint(R.string.s_pair_hint); }
        else hint(R.string.s_cable_hint);

        section(R.string.s_general);
        if (android.os.Build.VERSION.SDK_INT >= 33) card.addView(wide(button(app.getString(R.string.s_language, app.languageName()), false, app::chooseLanguage)));
        card.addView(wide(button(app.getString(R.string.s_tutorial), false, app::showTutorial)));

        TextView more = text((advanced ? "▾  " : "▸  ") + app.getString(R.string.s_advanced), 15, SOFT);
        more.setPadding(px(4), px(22), 0, px(6)); more.setOnClickListener(v -> { advanced = !advanced; build(); });
        page.addView(more);
        if (advanced) {
            startCard();
            card.addView(wide(button(app.getString(R.string.s_reset), false, () -> { app.reset(); build(); })));
            card.addView(wide(button(app.getString(R.string.s_film), false, () -> { app.closeOverlay(); app.filming(); })));
            hint(R.string.s_film_hint);
        }
    }

    // building blocks
    private TextView text(String s, float size, int color) { TextView t = new TextView(app); t.setText(s); t.setTextSize(size); t.setTextColor(color); return t; }

    private void section(int title) {
        TextView t = text(app.getString(title), 14, SOFT); t.setTypeface(Typeface.DEFAULT_BOLD); t.setPadding(px(4), px(22), 0, px(6));
        page.addView(t); startCard();
    }

    private void startCard() {
        card = new LinearLayout(app); card.setOrientation(LinearLayout.VERTICAL); card.setPadding(px(14), px(10), px(14), px(12));
        card.setBackground(round(CARD, 16)); page.addView(card, new LinearLayout.LayoutParams(-1, -2));
    }

    private GradientDrawable round(int color, float radius) { GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(radius * dp); return g; }

    private TextView button(String s, boolean strong, Runnable run) {
        TextView b = text(s, 15, TEXT); b.setGravity(Gravity.CENTER); b.setMinHeight(px(46)); b.setPadding(px(8), px(6), px(8), px(6)); b.setMaxLines(1); b.setAutoSizeTextTypeUniformWithConfiguration(10, 15, 1, android.util.TypedValue.COMPLEX_UNIT_SP); b.setBackground(round(strong ? ACCENT : KEY, 12));
        b.setOnClickListener(v -> run.run()); return b;
    }

    private View wide(View v) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, px(46)); p.topMargin = px(8); v.setLayoutParams(p); return v; }

    private void row(View... views) {
        LinearLayout r = new LinearLayout(app); int n = 0;
        for (View v : views) if (v != null) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1); if (n++ > 0) p.leftMargin = px(8); r.addView(v, p); }
        card.addView(wide(r));
    }

    private void hint(int s) { TextView t = text(app.getString(s), 13, SOFT); t.setPadding(px(2), px(8), px(2), 0); t.setLineSpacing(0, 1.15f); card.addView(t); }

    private void toggle(int label, int about, boolean on, Consumer<Boolean> set) {
        Switch s = new Switch(app); s.setText(label); s.setTextSize(16); s.setTextColor(TEXT); s.setChecked(on); s.setMinHeight(px(46));
        s.setOnCheckedChangeListener((v, b) -> set.accept(b)); card.addView(s, new LinearLayout.LayoutParams(-1, -2));
        if (about != 0) { TextView t = text(app.getString(about), 13, SOFT); t.setPadding(px(2), 0, px(60), px(6)); card.addView(t); }
    }

    private void slider(int min, int max, int value, IntFunction<String> label, IntConsumer set) {
        TextView t = text(label.apply(value), 16, TEXT); t.setPadding(px(2), px(6), 0, 0); card.addView(t);
        SeekBar b = new SeekBar(app); b.setMin(min); b.setMax(max); b.setProgress(value); b.setPadding(px(14), px(10), px(14), px(10));
        b.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int v, boolean user) { if (user) { t.setText(label.apply(v)); set.accept(v); } }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        card.addView(b, new LinearLayout.LayoutParams(-1, -2));
    }
}
