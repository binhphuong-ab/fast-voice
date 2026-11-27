package com.binhphuongab.fastvoice;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.Locale;

/** Colours and tiny view helpers shared by the recorder screen and the floating player. */
final class Ui {
    static final int BG = 0xFF15171C, SURFACE = 0xFF23262D, SURFACE_2 = 0xFF2C3038, TEXT = 0xFFE8EAED,
            MUTED = 0xFF8A9099, ACCENT = 0xFF1F6B47, ACCENT_TEXT = 0xFF5CC593, RED = 0xFFC2453A;

    private Ui() {}

    static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    static TextView text(Context c, String s, float sp, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        return t;
    }

    static GradientDrawable round(int color, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        return d;
    }

    static GradientDrawable oval(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        return d;
    }

    /** Round icon button: coloured disc with a white vector icon. */
    static ImageView iconButton(Context c, int icon, int bg, int sizeDp, int padDp) {
        ImageView b = new ImageView(c);
        b.setImageResource(icon);
        b.setImageTintList(ColorStateList.valueOf(0xFFFFFFFF));
        b.setBackground(oval(bg));
        int p = dp(c, padDp);
        b.setPadding(p, p, p, p);
        b.setClickable(true);
        b.setMinimumWidth(dp(c, sizeDp));
        b.setMinimumHeight(dp(c, sizeDp));
        return b;
    }

    static void tintSeek(SeekBar s) {
        s.setProgressTintList(ColorStateList.valueOf(ACCENT_TEXT));
        s.setThumbTintList(ColorStateList.valueOf(ACCENT_TEXT));
        s.setProgressBackgroundTintList(ColorStateList.valueOf(0xFF4A505A));
    }

    /** 75 s → "1:15", 3725 s → "1:02:05". */
    static String clock(long ms) {
        long s = Math.max(0, ms) / 1000;
        if (s >= 3600) return String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60);
        return String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    /** Big recorder timer: always mm:ss, h:mm:ss past an hour. */
    static String timer(long ms) {
        long s = Math.max(0, ms) / 1000;
        if (s >= 3600) return String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60);
        return String.format(Locale.ROOT, "%02d:%02d", s / 60, s % 60);
    }

    static String stripExt(String name) {
        int dot = name == null ? -1 : name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }
}
