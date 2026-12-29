package app.maya;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.HashMap;
import java.util.Map;

/** "Unsent: first words..." with Continue and Clear, above a box; hidden with nothing unsent. */
final class UnsentLine extends LinearLayout {
    private final TextView words;

    UnsentLine(Context c, int textColor, int buttonColor, Runnable resume, Runnable clear) {
        super(c);
        setOrientation(VERTICAL);
        int side = dp(12);
        setPadding(side, dp(4), side, 0);
        words = new TextView(c);
        words.setTextColor(textColor);
        words.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        words.setMaxLines(2);
        words.setEllipsize(TextUtils.TruncateAt.END);
        addView(words);
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(HORIZONTAL);
        row.addView(button(R.string.maya_unsent_continue, buttonColor, resume));
        row.addView(button(R.string.maya_unsent_clear, buttonColor, clear));
        addView(row);
        setVisibility(View.GONE);
    }

    private TextView button(int label, int color, Runnable tap) {
        TextView b = new TextView(getContext());
        b.setText(label);
        b.setTextColor(color);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setGravity(Gravity.CENTER);
        b.setMinWidth(dp(72));
        b.setMinHeight(dp(48));
        b.setPadding(dp(8), 0, dp(8), 0);
        TypedValue ripple = new TypedValue();
        getContext().getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
        b.setBackgroundResource(ripple.resourceId);
        b.setOnClickListener(v -> tap.run());
        return b;
    }

    private int dp(int n) {
        return Math.round(n * getResources().getDisplayMetrics().density);
    }

    void show(String unsent) {
        boolean has = unsent != null && !unsent.trim().isEmpty();
        setVisibility(has ? View.VISIBLE : View.GONE);
        if (has) words.setText(getContext().getString(R.string.maya_unsent_line, UnsentText.firstWords(unsent)));
    }

    // ------------------------------------------------------------------ a chat's unsent text

    /** An incognito chat's stays in memory only. */
    private static final Map<String, String> PRIVATE = new HashMap<>();

    private static SharedPreferences store(Context c) {
        return c.getApplicationContext().getSharedPreferences("maya_unsent", Context.MODE_PRIVATE);
    }

    static String read(Context c, String chat) {
        String s = PRIVATE.get(chat);
        return s != null ? s : store(c).getString(chat, "");
    }

    static void keep(Context c, String chat, boolean incognito, String text) {
        if (incognito) PRIVATE.put(chat, text);
        else store(c).edit().putString(chat, text).apply();
    }

    static void drop(Context c, String chat) {
        PRIVATE.remove(chat);
        store(c).edit().remove(chat).apply();
    }
}
