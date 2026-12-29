package io.github.albertzweistein2.lfmouse;

import android.content.res.Resources;

/** Assignable keys as USB HID codes. */
final class Keys {
    static final int NONE = 0, MIDDLE = 0x1000;
    static final int[] ALL = new int[2 + 10 + 26 + 12 + 4 + 16];
    /** Numpad, 4 x 4 row by row. */
    static final int[] NUMPAD = { 0x5F, 0x60, 0x61, 0x54, 0x5C, 0x5D, 0x5E, 0x55, 0x59, 0x5A, 0x5B, 0x56, 0x62, 0x63, 0x58, 0x57 };
    static {
        int n = 0;
        ALL[n++] = NONE; ALL[n++] = MIDDLE;
        for (int i = 0x1E; i <= 0x27; i++) ALL[n++] = i;
        for (int i = 0x04; i <= 0x1D; i++) ALL[n++] = i;
        for (int i = 0x3A; i <= 0x45; i++) ALL[n++] = i;
        ALL[n++] = 0x2C; ALL[n++] = 0x2B; ALL[n++] = 0x29; ALL[n++] = 0x28;
        for (int i = 0x54; i <= 0x63; i++) ALL[n++] = i;
    }

    static String name(Resources r, int k) {
        if (k == NONE) return "–";
        if (k == MIDDLE) return r.getString(R.string.key_middle);
        if (k >= 0x1E && k <= 0x27) return String.valueOf((k - 0x1E + 1) % 10);
        if (k >= 0x04 && k <= 0x1D) {
            char c = (char) ('A' + k - 4);
            if (Resources.getSystem().getConfiguration().getLocales().get(0).getLanguage().equals("de")) c = c == 'Y' ? 'Z' : c == 'Z' ? 'Y' : c; // German keyboard layout
            return String.valueOf(c);
        }
        if (k >= 0x3A && k <= 0x45) return "F" + (k - 0x39);
        switch (k) { case 0x2C: return r.getString(R.string.key_space); case 0x2B: return "Tab"; case 0x29: return "Esc"; case 0x28: return "Enter"; }
        return "Num " + numpad(k);
    }

    static String numpad(int k) {
        if (k >= 0x59 && k <= 0x62) return String.valueOf((k - 0x59 + 1) % 10);
        return new String[] { "/", "*", "-", "+", "Enter" }.length > k - 0x54 && k >= 0x54 ? new String[] { "/", "*", "-", "+", "Enter" }[k - 0x54] : ",";
    }
}
