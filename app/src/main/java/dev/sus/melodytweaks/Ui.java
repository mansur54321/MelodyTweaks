package dev.sus.melodytweaks;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

final class Ui {
    static final int BASE = Color.rgb(30, 30, 46);
    static final int MANTLE = Color.rgb(24, 24, 37);
    static final int SURFACE = Color.rgb(49, 50, 68);
    static final int TEXT = Color.rgb(205, 214, 244);
    static final int MUTED = Color.rgb(186, 194, 222);
    static final int ACCENT = Color.rgb(180, 190, 254);
    static final int OUTLINE = Color.rgb(147, 153, 178);
    private final Context context;
    Ui(Context context) { this.context = context; }

    int dp(int value) { return Math.round(value * context.getResources().getDisplayMetrics().density); }

    LinearLayout column() {
        LinearLayout view = new LinearLayout(context);
        view.setOrientation(LinearLayout.VERTICAL);
        view.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        return view;
    }

    TextView text(String value, int size, int color) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setLineSpacing(dp(2), 1);
        view.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        return view;
    }

    TextView title(String value, int size) {
        TextView view = text(value, size, TEXT);
        view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return view;
    }

    TextView caption(String value) { return text(value, 14, MUTED); }

    View gap(int size) {
        View view = new View(context);
        view.setLayoutParams(new LinearLayout.LayoutParams(1, dp(size)));
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return view;
    }

    LinearLayout panel() {
        LinearLayout view = column();
        view.setPadding(dp(18), dp(18), dp(18), dp(18));
        view.setBackground(shape(MANTLE, 16, 0, MANTLE));
        return view;
    }

    Button button(String label, boolean primary, View.OnClickListener listener) {
        Button button = new Button(context);
        button.setText(label);
        button.setTextSize(15);
        button.setAllCaps(false);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(dp(50));
        button.setPadding(dp(16), dp(12), dp(16), dp(12));
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}},
                new int[]{MUTED, primary ? MANTLE : TEXT}));
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, shape(primary ? ACCENT : SURFACE, 10, 3, TEXT));
        states.addState(new int[]{-android.R.attr.state_enabled}, shape(SURFACE, 10, 1, OUTLINE));
        states.addState(new int[]{}, shape(primary ? ACCENT : SURFACE, 10, primary ? 0 : 1, OUTLINE));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x337f849c), states, null));
        button.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        button.setOnClickListener(listener);
        return button;
    }

    GradientDrawable shape(int color, int radius, int stroke, int border) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        if (stroke > 0) shape.setStroke(dp(stroke), border);
        return shape;
    }
}
