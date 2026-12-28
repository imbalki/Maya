package app.maya;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Maya's look for one chat screen, built from MayaLook's palette without touching Ui's shared Buddy palette.
 * Passing null to the shared builders keeps Buddy's old look for the bubble and every other screen.
 */
final class MayaChatStyle {
    final MayaLook.Style look;
    final MayaLook.Palette p;
    final boolean dark;
    final int bg, card, card2, text, text2, muted, accent, onAccent, accentText, ok, err, errSoft, accentSoft,
            line, outline, userBubble, userText, code, codeText;

    private MayaChatStyle(MayaLook.Style style) {
        look = style;
        p = style.p;
        dark = style.dark;
        bg = p.bg;
        card = p.card;
        card2 = p.chip;
        text = p.ink;
        text2 = p.sub;
        muted = p.mute;
        accent = p.gold;
        onAccent = p.onGold;
        accentText = p.blue;
        ok = p.green;
        err = p.red;
        errSoft = p.redBg;
        accentSoft = p.goldBg;
        line = p.line;
        outline = p.line2;
        userBubble = p.goldBg;
        userText = p.ink;
        code = p.darkBand;
        codeText = 0xFFF4EFE6;
    }

    static MayaChatStyle from(MayaLook.Style style) {
        return new MayaChatStyle(style);
    }

    static MayaChatStyle of(Context c) {
        return new MayaChatStyle(MayaLook.style(c));
    }

    // ------------------------------------------------------------------ type and text

    Typeface sans(Context c, int weight) {
        return MayaLook.typeface(c, false, weight);
    }

    Typeface headingTypeface(Context c, int weight) {
        return MayaLook.typeface(c, true, weight);
    }

    void size(TextView v, Context c, float baseSp) {
        float px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, baseSp, c.getResources().getDisplayMetrics());
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX, MayaLook.chosenTextSizePx(px, baseSp, look.scale,
                c.getResources().getDisplayMetrics().density));
    }

    TextView text(Context c, String s, float sp, int weight, int color) {
        return MayaLook.text(c, look, s, sp, weight, color);
    }

    TextView secondary(Context c, String s, float sp) {
        return MayaLook.text(c, look, s, sp, 400, text2);
    }

    TextView heading(Context c, String s, float sp) {
        return MayaLook.heading(c, look, s, sp);
    }

    /** A text field keeping Maya's type, scale and ink colours. */
    void field(TextView v, Context c, float sp, int weight, int color, int hint) {
        size(v, c, sp);
        v.setTypeface(sans(c, weight));
        v.setTextColor(color);
        v.setHintTextColor(hint);
    }

    // ------------------------------------------------------------------ shapes

    private static float px(Context c, float dp) {
        return dp * c.getResources().getDisplayMetrics().density;
    }

    GradientDrawable rounded(Context c, int color, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(px(c, radiusDp));
        return d;
    }

    GradientDrawable outlined(Context c, int fill, float radiusDp, int stroke, float strokeDp) {
        GradientDrawable d = rounded(c, fill, radiusDp);
        if (strokeDp > 0) d.setStroke(Math.max(1, Math.round(px(c, strokeDp))), stroke);
        return d;
    }

    GradientDrawable corners(Context c, int fill, float tl, float tr, float br, float bl) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        float[] r = {px(c, tl), px(c, tl), px(c, tr), px(c, tr), px(c, br), px(c, br), px(c, bl), px(c, bl)};
        d.setCornerRadii(r);
        return d;
    }

    GradientDrawable cornersOutlined(Context c, int fill, float tl, float tr, float br, float bl,
                                     int stroke, float strokeDp) {
        GradientDrawable d = corners(c, fill, tl, tr, br, bl);
        d.setStroke(Math.max(1, Math.round(px(c, strokeDp))), stroke);
        return d;
    }

    GradientDrawable oval(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        return d;
    }

    // ------------------------------------------------------------------ buttons and icons

    Button mainButton(Context c, String label) {
        return styledButton(c, label, accent, onAccent, 54, 27, 0, 0);
    }

    Button outlinedButton(Context c, String label, int color) {
        return styledButton(c, label, card, color, 54, 27, outline, 1.5f);
    }

    Button outlinedButton(Context c, String label) {
        return outlinedButton(c, label, text);
    }

    Button quietButton(Context c, String label) {
        return styledButton(c, label, 0x00000000, accentText, 48, 24, 0, 0);
    }

    /** A soft pill like Stop or Next in the working strip: 48 high, rounded 24, its own ink and tint. */
    Button pillButton(Context c, String label, int ink, int fill) {
        Button b = styledButton(c, label, fill, ink, 48, 24, 0, 0);
        b.setPaddingRelative(MayaLook.dp(c, 16), 0, MayaLook.dp(c, 16), 0);
        return b;
    }

    /** A full-width answer choice in a question card: outlined, left aligned and wrapping at large text. */
    Button optionButton(Context c, String label) {
        Button b = outlinedButton(c, label, text);
        b.setSingleLine(false);
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        return b;
    }

    Button button(Context c, String label, boolean primary) {
        return primary ? mainButton(c, label) : outlinedButton(c, label);
    }

    /** A white card with a thin line, radius 22, for an approval, question or notice in the chat. */
    LinearLayout card(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(outlined(c, card, 22, line, 1));
        l.setPaddingRelative(MayaLook.dp(c, 16), MayaLook.dp(c, 14), MayaLook.dp(c, 16), MayaLook.dp(c, 14));
        return l;
    }

    private Button styledButton(Context c, String label, int fill, int ink, int minHeightDp,
                                float radiusDp, int stroke, float strokeDp) {
        Button b = new Button(c);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(ink);
        size(b, c, 16f);
        b.setTypeface(sans(c, 600));
        b.setPaddingRelative(MayaLook.dp(c, 16), MayaLook.dp(c, 8), MayaLook.dp(c, 16), MayaLook.dp(c, 8));
        int minH = MayaLook.dp(c, minHeightDp);
        b.setMinHeight(minH);
        b.setMinimumHeight(minH);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setStateListAnimator(null);
        b.setBackground(stroke > 0 ? outlined(c, fill, radiusDp, stroke, strokeDp) : rounded(c, fill, radiusDp));
        return b;
    }

    ImageButton iconButton(Context c, int icon, String description, int tint) {
        return Ui.iconButton(c, icon, description, tint);
    }

    ImageButton iconButton(Context c, int icon, String description) {
        return iconButton(c, icon, description, muted);
    }

    // ------------------------------------------------------------------ chat bars and chips

    LinearLayout chip(Context c, String s) {
        LinearLayout l = MayaLook.row(c, 0);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPaddingRelative(MayaLook.dp(c, 10), MayaLook.dp(c, 4), MayaLook.dp(c, 6), MayaLook.dp(c, 4));
        l.setBackground(outlined(c, card, 14, line, 1));
        TextView t = MayaLook.text(c, look, s, 13f, 500, text2);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        l.addView(t, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        ImageView i = Ui.icon(c, R.drawable.ms_expand_more, muted, 16);
        l.addView(i);
        return l;
    }

    LinearLayout linuxChip(Context c) {
        LinearLayout l = MayaLook.row(c, 0);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPaddingRelative(MayaLook.dp(c, 6), MayaLook.dp(c, 3), MayaLook.dp(c, 8), MayaLook.dp(c, 3));
        l.addView(Ui.icon(c, R.drawable.ms_terminal, muted, 14));
        TextView t = MayaLook.text(c, look, c.getString(R.string.chat_linux_tools), 12f, 500, muted);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setPaddingRelative(MayaLook.dp(c, 4), 0, 0, 0);
        l.addView(t);
        return l;
    }

    void paintLinuxChip(Context c, LinearLayout chip, boolean on) {
        int color = on ? accentText : muted;
        ((ImageView) chip.getChildAt(0)).setImageTintList(ColorStateList.valueOf(color));
        ((TextView) chip.getChildAt(1)).setTextColor(color);
        chip.setBackground(outlined(c, on ? accentSoft : card, 14, on ? 0 : line, 1));
        chip.setSelected(on);
    }

    LinearLayout approvalsLine(Context c) {
        LinearLayout l = MayaLook.row(c, 0);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPaddingRelative(MayaLook.dp(c, 16), MayaLook.dp(c, 6), MayaLook.dp(c, 12), MayaLook.dp(c, 6));
        l.addView(Ui.icon(c, R.drawable.ms_shield_person, muted, 15));
        TextView t = MayaLook.text(c, look, "", 13f, 400, muted);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setPaddingRelative(MayaLook.dp(c, 8), 0, MayaLook.dp(c, 4), 0);
        l.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        l.addView(Ui.icon(c, R.drawable.ms_expand_more, muted, 16));
        return l;
    }

    void paintApprovals(Context c, LinearLayout line, String choice) {
        boolean own = choice != null && !choice.isEmpty();
        int color = own ? accentText : muted;
        ((ImageView) line.getChildAt(0)).setImageTintList(ColorStateList.valueOf(color));
        TextView t = (TextView) line.getChildAt(1);
        t.setText(c.getString(R.string.chat_approvals) + " \u00b7 " + Ui.approvalsName(c,
                choice == null ? "" : choice));
        t.setTextColor(color);
        t.setTypeface(sans(c, own ? 600 : 400));
        ((ImageView) line.getChildAt(2)).setImageTintList(ColorStateList.valueOf(color));
        line.setBackgroundColor(own ? accentSoft : 0x00000000);
    }

    Drawable selectable(Context c, boolean borderless) {
        Drawable d = c.getDrawable(Ui.ripple(c, borderless));
        return d == null ? null : d.mutate();
    }

    // ------------------------------------------------------------------ bubbles

    /** The person's message: right, soft gold bubble, corners 20/20/6/20; quotes stay in their box on top. */
    View userBubble(Context c, String text, int maxWidth, Runnable then,
                    java.util.function.Consumer<TextView> links) {
        String[] q = Ui.splitQuote(text);
        TextView tv = text(c, q != null ? q[1] : text, 17f, 400, userText);
        tv.setText(Ui.markdown(q != null ? q[1] : text, then));
        links.accept(tv);
        MathRender.track(tv);
        if (q == null) {
            if (maxWidth > 0) tv.setMaxWidth(maxWidth);
            tv.setBackground(corners(c, userBubble, 20, 20, 6, 20));
            tv.setPaddingRelative(MayaLook.dp(c, 14), MayaLook.dp(c, 10), MayaLook.dp(c, 14), MayaLook.dp(c, 10));
            return tv;
        }
        LinearLayout b = Ui.column(c);
        b.setBackground(corners(c, userBubble, 20, 20, 6, 20));
        b.setPaddingRelative(MayaLook.dp(c, 8), MayaLook.dp(c, 8), MayaLook.dp(c, 8), MayaLook.dp(c, 10));
        TextView qt = quoteLine(c, b, q[0]);
        if (maxWidth > 0) {
            qt.setMaxWidth(maxWidth - MayaLook.dp(c, 40));
            tv.setMaxWidth(maxWidth - MayaLook.dp(c, 16));
        }
        tv.setPaddingRelative(MayaLook.dp(c, 6), MayaLook.dp(c, 8), MayaLook.dp(c, 6), 0);
        if (!q[1].isEmpty()) b.addView(tv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        b.setLongClickable(true);
        return b;
    }

    private TextView quoteLine(Context c, LinearLayout parent, String q) {
        LinearLayout box = Ui.row(c);
        box.setBackground(rounded(c, card2, 10));
        View bar = new View(c);
        bar.setBackground(rounded(c, accent, 2));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(MayaLook.dp(c, 3), LinearLayout.LayoutParams.MATCH_PARENT);
        bp.setMargins(MayaLook.dp(c, 6), MayaLook.dp(c, 6), 0, MayaLook.dp(c, 6));
        box.addView(bar, bp);
        TextView t = text(c, q, 14f, 400, muted);
        t.setMaxLines(4);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setPaddingRelative(MayaLook.dp(c, 8), MayaLook.dp(c, 6), MayaLook.dp(c, 10), MayaLook.dp(c, 6));
        boolean inRow = parent.getOrientation() == LinearLayout.HORIZONTAL;
        box.addView(t, inRow ? new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1)
                : new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        parent.addView(box, inRow ? new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1)
                : new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return t;
    }
}
