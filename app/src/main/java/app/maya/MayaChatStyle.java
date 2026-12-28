package app.maya;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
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

    TextView title(Context c, String s, float sp) {
        return MayaLook.text(c, look, s, sp, 600, text);
    }

    TextView label(Context c, String s, float sp, int color) {
        return MayaLook.text(c, look, s, sp, 600, color);
    }

    TextView monoText(Context c, String s, float sp, int color) {
        TextView t = MayaLook.text(c, look, s, Math.max(10f, sp), 400, color);
        t.setTypeface(Ui.mono(c, 400));
        return t;
    }

    /** A text field keeping Maya's type, scale and ink colours. */
    void field(TextView v, Context c, float sp, int weight, int color, int hint) {
        size(v, c, sp);
        v.setTypeface(sans(c, weight));
        v.setTextColor(color);
        v.setHintTextColor(hint);
    }

    /** The text cursor and selection handles in Maya's blue/gold, not the phone's own theme or Buddy's clay. */
    void caret(EditText et) {
        Context c = et.getContext();
        GradientDrawable bar = new GradientDrawable();
        bar.setColor(accentText);
        bar.setCornerRadius(MayaLook.dp(c, 1));
        bar.setSize(MayaLook.dp(c, 2), MayaLook.dp(c, 18));
        et.setTextCursorDrawable(bar);
        android.graphics.drawable.Drawable h = tinted(et.getTextSelectHandle());
        if (h != null) et.setTextSelectHandle(h);
        h = tinted(et.getTextSelectHandleLeft());
        if (h != null) et.setTextSelectHandleLeft(h);
        h = tinted(et.getTextSelectHandleRight());
        if (h != null) et.setTextSelectHandleRight(h);
        et.setHighlightColor(Theme.withAlpha(accent, 0x55));
    }

    private android.graphics.drawable.Drawable tinted(android.graphics.drawable.Drawable d) {
        if (d == null) return null;
        d = d.mutate();
        d.setTint(accentText);
        return d;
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
        // fill chip + gold outline, as the floating chat's answers: card fill vanished into the card in dark theme
        Button b = styledButton(c, label, card2, color, 48, 16, Theme.withAlpha(accent, 0x40), 1);
        b.setPaddingRelative(MayaLook.dp(c, 16), MayaLook.dp(c, 10), MayaLook.dp(c, 16), MayaLook.dp(c, 10));
        return b;
    }

    Button outlinedButton(Context c, String label) {
        return outlinedButton(c, label, text);
    }

    Button quietButton(Context c, String label) {
        return styledButton(c, label, 0x00000000, accentText, 48, 24, 0, 0);
    }

    /** Skip, Type my own, Deny, Change: same filled outline as the answers (quietButton starts transparent). */
    void paintCardChoice(Button b, int ink) {
        Context c = b.getContext();
        b.setTextColor(ink);
        b.setBackground(outlined(c, card2, 16, Theme.withAlpha(accent, 0x40), 1));
        b.setPaddingRelative(MayaLook.dp(c, 16), MayaLook.dp(c, 10), MayaLook.dp(c, 16), MayaLook.dp(c, 10));
        int minH = MayaLook.dp(c, 48);
        b.setMinHeight(minH);
        b.setMinimumHeight(minH);
    }

    /** A soft pill like Stop or Next in the working strip: 48 high, rounded 24, its own ink and tint. */
    Button pillButton(Context c, String label, int ink, int fill) {
        Button b = styledButton(c, label, fill, ink, 48, 24, 0, 0);
        b.setPaddingRelative(MayaLook.dp(c, 16), 0, MayaLook.dp(c, 16), 0);
        return b;
    }

    /** A full-width answer choice in a question card: filled chip, gold outline, left aligned, wrapping at large text. */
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

    /** A bottom sheet in Maya's palette: card surface, line handle, same drag-to-close sheet. */
    Dialog bottomSheet(Activity a, View content) {
        return Ui.bottomSheet(a, content, card, outline);
    }

    /** "Scheduled", small over a message Maya sent at the chat's time. */
    LinearLayout scheduledTag(Context c) {
        LinearLayout tag = MayaLook.row(c, 0);
        tag.setGravity(Gravity.CENTER_VERTICAL);
        tag.addView(Ui.icon(c, R.drawable.ms_schedule, muted, 14));
        TextView tt = monoText(c, c.getString(R.string.schedule_marker), 11f, muted);
        tt.setPaddingRelative(MayaLook.dp(c, 4), 0, 0, 0);
        tag.addView(tt);
        return tag;
    }

    /** "edited", small under a message the user edited. */
    TextView editedMark(Context c) {
        TextView ed = monoText(c, c.getString(R.string.chat_edited), 11f, muted);
        ed.setPaddingRelative(0, MayaLook.dp(c, 3), MayaLook.dp(c, 6), 0);
        return ed;
    }

    /** A sent message's file in Linux tools: its name and where it is, in the user's bubble colour. */
    View linuxFileChip(Context c, String path, java.util.function.Consumer<String> openFolder) {
        LinearLayout chip = MayaLook.row(c, 0);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPaddingRelative(MayaLook.dp(c, 10), MayaLook.dp(c, 8), MayaLook.dp(c, 12), MayaLook.dp(c, 8));
        chip.setBackground(corners(c, userBubble, 16, 16, 6, 16));
        chip.addView(Ui.icon(c, R.drawable.ms_terminal, text, 20));
        LinearLayout tx = MayaLook.column(c, 0);
        tx.setPaddingRelative(MayaLook.dp(c, 8), 0, 0, 0);
        TextView name = text(c, path.substring(path.lastIndexOf('/') + 1), 14f, 400, text);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setMaxWidth(MayaLook.dp(c, 220));
        tx.addView(name);
        TextView sub = text(c, c.getString(R.string.chat_attach_in_linux), 12f, 400, text2);
        sub.setSingleLine(true);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tx.addView(sub);
        chip.addView(tx);
        chip.setOnClickListener(v -> openFolder.accept(path.substring(0, Math.max(1, path.lastIndexOf('/')))));
        return chip;
    }

    /** The row under a reply: copy all, read aloud, quote and fork (Maya's muted ink). */
    LinearLayout replyActions(Context c, String text, Runnable copied, Runnable quote, Runnable fork) {
        LinearLayout acts = MayaLook.row(c, 0);
        acts.setTag("acts");
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(MayaLook.dp(c, 34), MayaLook.dp(c, 34));
        cp.setMarginStart(-MayaLook.dp(c, 5));
        acts.addView(replyAction(c, R.drawable.ms_content_copy, R.string.chat_copy_whole_reply, x -> {
            c.getSystemService(android.content.ClipboardManager.class)
                    .setPrimaryClip(android.content.ClipData.newPlainText("Maya", text));
            copied.run();
        }), cp);
        acts.addView(replyAction(c, R.drawable.ms_volume_up, R.string.chat_read_reply, x -> Voice.toggle(c, text)),
                new LinearLayout.LayoutParams(MayaLook.dp(c, 34), MayaLook.dp(c, 34)));
        if (quote != null) {
            acts.addView(replyAction(c, R.drawable.ms_format_quote, R.string.chat_quote, x -> quote.run()),
                    new LinearLayout.LayoutParams(MayaLook.dp(c, 34), MayaLook.dp(c, 34)));
        }
        if (fork != null) {
            acts.addView(replyAction(c, R.drawable.ms_call_split, R.string.chat_fork, x -> fork.run()),
                    new LinearLayout.LayoutParams(MayaLook.dp(c, 34), MayaLook.dp(c, 34)));
        }
        return acts;
    }

    private ImageButton replyAction(Context c, int icon, int label, View.OnClickListener onClick) {
        ImageButton b = new ImageButton(c);
        b.setImageResource(icon);
        b.setImageTintList(ColorStateList.valueOf(muted));
        b.setContentDescription(c.getString(label));
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        b.setPadding(MayaLook.dp(c, 9), MayaLook.dp(c, 9), MayaLook.dp(c, 9), MayaLook.dp(c, 9));
        b.setBackgroundResource(Ui.ripple(c, true));
        b.setOnClickListener(onClick);
        return b;
    }

    /** Adds a row to a sheet group, with Maya's line divider above every row but the first. */
    void addToGroup(LinearLayout group, View row) {
        addToGroup(group, row, 62);
    }

    void addToGroup(LinearLayout group, View row, int textStartDp) {
        Context c = group.getContext();
        if (group.getChildCount() > 0) {
            View divider = new View(c);
            divider.setBackgroundColor(line);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1);
            lp.setMarginStart(MayaLook.dp(c, textStartDp));
            group.addView(divider, lp);
        }
        group.addView(row, match());
    }

    /** A group of rows in a sheet, under a small label, on the page colour inside the card sheet. */
    LinearLayout sheetGroup(LinearLayout into, String label) {
        Context c = into.getContext();
        TextView t = label(c, label, 12f, text2);
        t.setPaddingRelative(MayaLook.dp(c, 4), MayaLook.dp(c, 16), MayaLook.dp(c, 4), MayaLook.dp(c, 8));
        into.addView(t, match());
        LinearLayout g = MayaLook.column(c, 0);
        g.setBackground(rounded(c, bg, 18));
        g.setClipToOutline(true);
        into.addView(g, match());
        return g;
    }

    /** Title + subtitle + switch, in Maya's colours and type scale. */
    LinearLayout switchRow(Context c, String title, String sub, boolean on, Ui.Toggle l) {
        LinearLayout r = MayaLook.row(c, 0);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPaddingRelative(MayaLook.dp(c, 14), MayaLook.dp(c, 12), MayaLook.dp(c, 14), MayaLook.dp(c, 12));
        r.setBackgroundResource(Ui.ripple(c, false));
        LinearLayout texts = MayaLook.column(c, 0);
        texts.addView(this.title(c, title, 15f), match());
        if (sub != null && !sub.isEmpty()) {
            TextView s = text(c, sub, 13f, 400, text2);
            s.setPaddingRelative(0, MayaLook.dp(c, 2), MayaLook.dp(c, 12), 0);
            texts.addView(s, match());
        }
        r.addView(texts, weight());
        final FrameLayout track = new FrameLayout(c);
        final View knob = new View(c);
        final boolean[] state = {on};
        Runnable paint = () -> {
            track.setBackground(rounded(c, state[0] ? accent : card2, 14));
            knob.setBackground(oval(state[0] ? onAccent : muted));
            FrameLayout.LayoutParams kp = new FrameLayout.LayoutParams(MayaLook.dp(c, 20), MayaLook.dp(c, 20),
                    Gravity.CENTER_VERTICAL | (state[0] ? Gravity.END : Gravity.START));
            kp.leftMargin = kp.rightMargin = MayaLook.dp(c, 4);
            knob.setLayoutParams(kp);
        };
        track.addView(knob);
        paint.run();
        r.addView(track, new LinearLayout.LayoutParams(MayaLook.dp(c, 48), MayaLook.dp(c, 28)));
        r.setOnClickListener(v -> {
            state[0] = !state[0];
            paint.run();
            l.onToggle(state[0]);
        });
        return r;
    }

    /** A 36dp tinted icon tile, on its colour's soft shade. */
    View tintTile(Context c, int res, int color) {
        FrameLayout ic = new FrameLayout(c);
        ic.setBackground(rounded(c, Theme.withAlpha(color, 0x29), 11));
        ic.addView(Ui.icon(c, res, color, 20), new FrameLayout.LayoutParams(MayaLook.dp(c, 20), MayaLook.dp(c, 20), Gravity.CENTER));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(MayaLook.dp(c, 36), MayaLook.dp(c, 36));
        p.setMarginEnd(MayaLook.dp(c, 12));
        ic.setLayoutParams(p);
        return ic;
    }

    LinearLayout iconSwitchRow(Context c, int icon, int color, String title, String sub, boolean on, Ui.Toggle l) {
        LinearLayout r = switchRow(c, title, sub, on, l);
        r.setPaddingRelative(MayaLook.dp(c, 14), MayaLook.dp(c, 12), MayaLook.dp(c, 14), MayaLook.dp(c, 12));
        r.addView(tintTile(c, icon, color), 0);
        return r;
    }

    LinearLayout iconLinkRow(Context c, int icon, int color, String title, String sub) {
        LinearLayout r = MayaLook.row(c, 0);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPaddingRelative(MayaLook.dp(c, 14), MayaLook.dp(c, 12), MayaLook.dp(c, 14), MayaLook.dp(c, 12));
        r.setBackgroundResource(Ui.ripple(c, false));
        r.addView(tintTile(c, icon, color));
        LinearLayout texts = MayaLook.column(c, 0);
        texts.addView(this.title(c, title, 15f), match());
        if (sub != null && !sub.isEmpty()) {
            TextView s = text(c, sub, 13f, 400, text2);
            s.setPaddingRelative(0, MayaLook.dp(c, 2), MayaLook.dp(c, 12), 0);
            texts.addView(s, match());
        }
        r.addView(texts, weight());
        r.addView(Ui.icon(c, R.drawable.ms_chevron_right, text2, 22));
        return r;
    }

    /** A picker row's round mark, filled when it is the chat's. */
    View radio(Context c, boolean on) {
        int chosen = dark ? accent : accentText; // in light mode gold is too pale on a white card
        FrameLayout f = new FrameLayout(c);
        f.setBackground(outlined(c, 0x00000000, 11, on ? chosen : muted, 2));
        if (on) {
            View in = new View(c);
            in.setBackground(oval(chosen));
            f.addView(in, new FrameLayout.LayoutParams(MayaLook.dp(c, 10), MayaLook.dp(c, 10), Gravity.CENTER));
        }
        f.setLayoutParams(new LinearLayout.LayoutParams(MayaLook.dp(c, 22), MayaLook.dp(c, 22)));
        return f;
    }

    /** The quiet "free · limited" tag beside an agent's name. */
    TextView freeTag(Context c) {
        TextView tag = monoText(c, c.getString(R.string.agent_tag_free), 11f, muted);
        tag.setSingleLine(true);
        tag.setMaxLines(1);
        tag.setEllipsize(null);
        tag.setPaddingRelative(MayaLook.dp(c, 6), MayaLook.dp(c, 1), MayaLook.dp(c, 6), MayaLook.dp(c, 1));
        tag.setBackground(rounded(c, card2, 6));
        return tag;
    }

    /** A 40dp agent tile in Maya's palette, with the same two-letter marks as the app's rows. */
    TextView agentTile(Context c, String backend) {
        int color = agentColor(backend);
        TextView t = text(c, "codex".equals(backend) ? "CX" : "opencode".equals(backend) ? "OC"
                : "agy".equals(backend) ? "AG" : "grok".equals(backend) ? "GK" : "copilot".equals(backend) ? "CP"
                : "pi".equals(backend) ? "PI" : "vibe".equals(backend) ? "MV" : "muse".equals(backend) ? "MU"
                : "hermes".equals(backend) ? "HE" : "CC", 13f, 700,
                "pi".equals(backend) ? p.ink : color);
        t.setGravity(Gravity.CENTER);
        t.setBackground(rounded(c, "pi".equals(backend) ? p.goldBg : Theme.withAlpha(color, 0x29), 14));
        t.setLayoutParams(new LinearLayout.LayoutParams(MayaLook.dp(c, 40), MayaLook.dp(c, 40)));
        return t;
    }

    int agentColor(String backend) {
        if ("vibe".equals(backend) || "claude".equals(backend)) return p.orange;
        if ("hermes".equals(backend) || "agy".equals(backend)) return p.purple;
        if ("muse".equals(backend) || "codex".equals(backend)) return p.blue;
        if ("grok".equals(backend)) return text2;
        if ("copilot".equals(backend)) return p.teal;
        if ("pi".equals(backend)) return p.gold;
        if ("opencode".equals(backend)) return p.green;
        return p.orange;
    }

    /** A model row's detail lines in Maya's type and muted ink. */
    void modelDetail(Context c, LinearLayout into, String backend, String id, String defaultHint) {
        TextView d = monoText(c, Models.detailLine(backend, id, defaultHint), 12f, muted);
        d.setSingleLine(true);
        d.setEllipsize(android.text.TextUtils.TruncateAt.END);
        into.addView(d);
        String marks = Models.marks(id);
        if (!marks.isEmpty()) {
            TextView m = monoText(c, marks, 12f, muted);
            m.setSingleLine(true);
            m.setEllipsize(android.text.TextUtils.TruncateAt.END);
            into.addView(m);
        }
        String price = Models.priceLineFor(backend, id);
        if (!price.isEmpty()) {
            TextView p = monoText(c, price, 12f, muted);
            p.setSingleLine(false);
            into.addView(p, match());
        }
    }

    /** A one-line choice control in Maya's palette ({value, label} rows). */
    LinearLayout segmented(Context c, String[][] options, String selected, Ui.Pick l) {
        LinearLayout box = MayaLook.row(c, 0);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPaddingRelative(MayaLook.dp(c, 3), MayaLook.dp(c, 3), MayaLook.dp(c, 3), MayaLook.dp(c, 3));
        box.setBackground(rounded(c, bg, 14));
        for (String[] o : options) {
            boolean on = o[0].equals(selected);
            TextView t = text(c, o[1], 14f, on ? 600 : 500, on ? text : text2);
            t.setGravity(Gravity.CENTER);
            int side = MayaLook.dp(c, options.length > 4 ? 4 : 10);
            t.setPaddingRelative(side, MayaLook.dp(c, 8), side, MayaLook.dp(c, 8));
            t.setMaxLines(1);
            t.setAutoSizeTextTypeUniformWithConfiguration(10, 14, 1, TypedValue.COMPLEX_UNIT_SP);
            if (on) t.setBackground(rounded(c, card2, 11));
            else t.setBackgroundResource(Ui.ripple(c, false));
            t.setOnClickListener(v -> {
                if (!on && l != null) l.onPick(o[0]);
            });
            box.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        return box;
    }

    /** A 40dp icon tile for something that isn't an agent. */
    View iconTile(Context c, int res) {
        FrameLayout ic = new FrameLayout(c);
        ic.setBackground(rounded(c, card2, 11));
        ic.addView(Ui.icon(c, res, text2, 20), new FrameLayout.LayoutParams(MayaLook.dp(c, 20), MayaLook.dp(c, 20), Gravity.CENTER));
        ic.setLayoutParams(new LinearLayout.LayoutParams(MayaLook.dp(c, 40), MayaLook.dp(c, 40)));
        return ic;
    }

    static LinearLayout.LayoutParams match() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    static LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
    }

    static LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    // ------------------------------------------------------------------ bubbles

    /** The person's message: right, soft gold bubble, corners 20/20/6/20; quotes stay in their box on top. */
    View userBubble(Context c, String text, int maxWidth, Runnable then,
                    java.util.function.Consumer<TextView> links) {
        String[] q = Ui.splitQuote(text);
        TextView tv = text(c, q != null ? q[1] : text, 17f, 400, userText);
        tv.setText(Ui.markdown(q != null ? q[1] : text, then, this));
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
