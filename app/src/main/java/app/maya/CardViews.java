package app.maya;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/**
 * Shared Android view helpers for approval/question cards in both Bubble and ChatActivity:
 * packing adjacent short choices two in a row, measuring option sizes, and showing a visible
 * "More below" sign whenever choices or the whole card are cut below the fold.
 */
final class CardViews {
    private CardViews() {
    }

    /** Visible "More below" cue shown under any scrolling choices or whole-card scroller when cut. */
    static TextView moreBelowView(Context c, MayaChatStyle st) {
        TextView t = st.text(c, c.getString(R.string.card_more_below), 12f, 600, st.accentText);
        t.setGravity(Gravity.CENTER);
        t.setPaddingRelative(MayaLook.dp(c, 10), MayaLook.dp(c, 4), MayaLook.dp(c, 10), MayaLook.dp(c, 4));
        t.setBackground(st.rounded(c, Theme.withAlpha(st.accent, 0x18), 10));
        t.setVisibility(View.GONE);
        return t;
    }

    /** Natural height of the "More below" sign (including any vertical margin), in pixels. */
    static int measureMoreHeight(TextView more, int width, int extraMargin) {
        int h = more.getMeasuredHeight();
        if (h <= 0) {
            more.measure(
                    View.MeasureSpec.makeMeasureSpec(Math.max(1, width), View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            h = more.getMeasuredHeight();
        }
        return Math.max(1, h) + Math.max(0, extraMargin);
    }

    /**
     * Measures each choice button's single-column height (including {@code vertMargin}) and its natural
     * single-line width so {@link CardLayout#plan} can decide whether adjacent short choices fit two in a row.
     * Returns {@code {singleHeights, naturalWidths}}.
     */
    static int[][] measureOptions(List<Button> buttons, int rowWidth, int vertMargin) {
        int n = buttons == null ? 0 : buttons.size();
        int[] heights = new int[n];
        int[] widths = new int[n];
        int any = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        int fullW = View.MeasureSpec.makeMeasureSpec(Math.max(1, rowWidth), View.MeasureSpec.EXACTLY);
        for (int i = 0; i < n; i++) {
            Button b = buttons.get(i);
            b.measure(any, any);
            widths[i] = b.getMeasuredWidth();
            b.measure(fullW, any);
            heights[i] = b.getMeasuredHeight() + Math.max(0, vertMargin);
        }
        return new int[][]{heights, widths};
    }

    /** Compact key identifying a row grouping, so repacking only runs when the layout changes. */
    static String rowsKey(int[][] rows) {
        if (rows == null) return "single";
        StringBuilder sb = new StringBuilder();
        for (int r = 0; r < rows.length; r++) {
            if (r > 0) sb.append('|');
            for (int c = 0; c < rows[r].length; c++) {
                if (c > 0) sb.append(',');
                sb.append(rows[r][c]);
            }
        }
        return sb.toString();
    }

    /**
     * Places {@code buttons} into {@code container} either one per row ({@code rows == null}) or
     * according to {@code rows} (1 or 2 choice indices per row). Existing click listeners are preserved.
     */
    static void packOptionRows(Context c, LinearLayout container, List<Button> buttons, int[][] rows,
                               int gap, int vertMargin, boolean marginOnBottom) {
        for (int i = 0; i < buttons.size(); i++) {
            Button b = buttons.get(i);
            if (b.getParent() instanceof ViewGroup) ((ViewGroup) b.getParent()).removeView(b);
        }
        container.removeAllViews();
        container.setOrientation(LinearLayout.VERTICAL);
        if (rows == null) {
            for (int i = 0; i < buttons.size(); i++) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                if (marginOnBottom) lp.bottomMargin = vertMargin;
                else lp.topMargin = vertMargin;
                container.addView(buttons.get(i), lp);
            }
            return;
        }
        for (int[] row : rows) {
            if (row.length == 1) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                if (marginOnBottom) lp.bottomMargin = vertMargin;
                else lp.topMargin = vertMargin;
                container.addView(buttons.get(row[0]), lp);
            } else if (row.length >= 2) {
                LinearLayout line = new LinearLayout(c);
                line.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams left = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
                line.addView(buttons.get(row[0]), left);
                LinearLayout.LayoutParams right = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
                right.setMarginStart(gap);
                line.addView(buttons.get(row[1]), right);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                if (marginOnBottom) rlp.bottomMargin = vertMargin;
                else rlp.topMargin = vertMargin;
                container.addView(line, rlp);
            }
        }
    }

    /** Connects a "More below" sign to its ScrollView: tap scrolls down, scroll updates visibility. */
    static void wireScrollMore(ScrollView scroller, TextView sign) {
        sign.setOnClickListener(v -> {
            int step = Math.max(MayaLook.dp(v.getContext(), 120), scroller.getHeight() * 2 / 3);
            scroller.smoothScrollBy(0, step);
        });
        scroller.setOnScrollChangeListener((v, x, y, ox, oy) -> {
            if (sign.getVisibility() != View.GONE) {
                int want = scroller.canScrollVertically(1) ? View.VISIBLE : View.INVISIBLE;
                if (sign.getVisibility() != want) sign.setVisibility(want);
            }
        });
    }

    /** Sets the "More below" sign visible while the scroller has more content below, invisible at bottom, gone when inactive. */
    static void syncMoreSign(ScrollView scroller, TextView sign, boolean active) {
        if (!active) {
            if (sign.getVisibility() != View.GONE) sign.setVisibility(View.GONE);
            return;
        }
        int want = scroller.canScrollVertically(1) ? View.VISIBLE : View.INVISIBLE;
        if (sign.getVisibility() != want) sign.setVisibility(want);
    }
}
