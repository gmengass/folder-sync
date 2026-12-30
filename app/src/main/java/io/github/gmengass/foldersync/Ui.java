package io.github.gmengass.foldersync;

import android.app.Activity;
import android.content.res.TypedArray;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Small helpers for building screens in code. */
final class Ui {
    private Ui() {}

    static int dp(Activity a, int value) {
        return Math.round(value * a.getResources().getDisplayMetrics().density);
    }

    /** A scrolling column that fills the screen. */
    static LinearLayout page(Activity a) {
        LinearLayout column = new LinearLayout(a);
        column.setOrientation(LinearLayout.VERTICAL);
        int p = dp(a, 16);
        column.setPadding(p, p, p, p);
        ScrollView scroll = new ScrollView(a);
        scroll.addView(column);
        a.setContentView(scroll);
        return column;
    }

    static LinearLayout card(Activity a, LinearLayout parent) {
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        int p = dp(a, 16);
        card.setPadding(p, p, p, p);
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(a, 16));
        shape.setColor((color(a, android.R.attr.textColorPrimary) & 0x00FFFFFF) | 0x12000000);
        card.setBackground(shape);
        add(a, parent, card, 12);
        return card;
    }

    static TextView title(Activity a, LinearLayout parent, String text) {
        TextView v = body(a, parent, text, 0);
        v.setTextSize(18);
        v.setTypeface(v.getTypeface(), Typeface.BOLD);
        v.setTextColor(color(a, android.R.attr.textColorPrimary));
        return v;
    }

    static TextView body(Activity a, LinearLayout parent, String text, int topMargin) {
        TextView v = new TextView(a);
        v.setText(text);
        v.setTextSize(15);
        v.setTextColor(color(a, android.R.attr.textColorSecondary));
        add(a, parent, v, topMargin);
        return v;
    }

    static Button button(Activity a, LinearLayout parent, String text, View.OnClickListener onClick) {
        Button b = new Button(a);
        b.setText(text);
        b.setAllCaps(false);
        b.setMinHeight(dp(a, 48));
        b.setOnClickListener(onClick);
        add(a, parent, b, 12);
        return b;
    }

    static void add(Activity a, LinearLayout parent, View v, int topMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(a, topMargin);
        parent.addView(v, lp);
    }

    private static int color(Activity a, int attribute) {
        TypedArray t = a.obtainStyledAttributes(new int[] {attribute});
        try {
            return t.getColor(0, 0xFF808080);
        } finally {
            t.recycle();
        }
    }
}
