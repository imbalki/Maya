package app.maya;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.text.Layout;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * The one card helper for both the floating chat (Bubble) and the full chat (ChatActivity), see CardLayout:
 * - {@link Shell} is one scroller holding the whole card (label, full text, choices, buttons, in that order) with a
 *   "More below" sign over its bottom edge, shown exactly while more can be scrolled.
 * - {@link Choices} packs a card's choices into rows once, when the card is built, and again as a whole only when the
 *   card's width or the font changes, never while measuring.
 * - {@link Panel} is the chat column holding the header, state lines, shrinking message list, card and message box,
 *   keeping at least 40% of the panel for an open card by giving up the message list and state lines first.
 */
final class CardViews {
    private CardViews() {
    }

    /** The "More below ↓" sign: opaque, so it reads over the card's words; a tap scrolls down. */
    static TextView moreBelowView(Context c, MayaChatStyle st) {
        TextView t = st.text(c, c.getString(R.string.card_more_below), 12f, 600, st.accentText);
        t.setGravity(Gravity.CENTER);
        t.setPaddingRelative(MayaLook.dp(c, 10), MayaLook.dp(c, 6), MayaLook.dp(c, 10), MayaLook.dp(c, 6));
        t.setBackground(new LayerDrawable(new Drawable[]{
                st.rounded(c, st.card, 10), st.rounded(c, Theme.withAlpha(st.accent, 0x18), 10)}));
        t.setVisibility(View.INVISIBLE);
        return t;
    }

    /** Marks every view from leaf up to stopAt (exclusive) for re-measurement so no measure cache skips a child. */
    static void forcePath(View leaf, View stopAt) {
        View v = leaf;
        while (v != null && v != stopAt) {
            v.forceLayout();
            ViewParent p = v.getParent();
            v = p instanceof View ? (View) p : null;
        }
    }

    /**
     * One scroller for the whole card. Add {@link #view} where the card goes and the card's parts to {@link #body},
     * top to bottom. The scroller is as tall as the card, up to its room (the parent's measure spec, and cap when
     * given); the sign follows the real scroll range after every layout and every scroll, whatever changed.
     */
    static final class Shell {
        final FrameLayout view;
        final ScrollView scroll;
        final LinearLayout body;
        final TextView more;
        private final IntSupplier cap;
        private int measuredCap = -2;
        private boolean dockedBelow;

        Shell(Context c, MayaChatStyle st, IntSupplier cap) {
            this.cap = cap;
            body = new LinearLayout(c);
            body.setOrientation(LinearLayout.VERTICAL);
            scroll = new ScrollView(c) {
                @Override
                protected void onMeasure(int w, int h) {
                    int most = Shell.this.cap == null ? -1 : Shell.this.cap.getAsInt();
                    measuredCap = most;
                    if (most == 0) {
                        h = MeasureSpec.makeMeasureSpec(0, MeasureSpec.EXACTLY);
                    } else if (most > 0) {
                        int size = MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED ? most
                                : Math.min(most, MeasureSpec.getSize(h));
                        h = MeasureSpec.makeMeasureSpec(Math.max(1, size), MeasureSpec.AT_MOST);
                    }
                    super.onMeasure(w, h);
                }
            };
            scroll.addView(body, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT));
            more = moreBelowView(c, st);
            view = new FrameLayout(c) {
                @Override
                protected void onMeasure(int w, int h) {
                    int most = Shell.this.cap == null ? -1 : Shell.this.cap.getAsInt();
                    if (most == 0) {
                        h = MeasureSpec.makeMeasureSpec(0, MeasureSpec.EXACTLY);
                    } else if (most > 0) {
                        int size = MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED ? most
                                : Math.min(most, MeasureSpec.getSize(h));
                        h = MeasureSpec.makeMeasureSpec(Math.max(1, size), MeasureSpec.AT_MOST);
                    }
                    super.onMeasure(w, h);
                    syncMeasured();
                }

                @Override
                protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
                    super.onLayout(changed, left, top, right, bottom);
                    sync();
                }
            };
            view.addView(scroll, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT));
            view.addView(more, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
            more.setOnClickListener(v -> scroll.smoothScrollBy(0,
                    Math.max(MayaLook.dp(v.getContext(), 120), scroll.getHeight() * 2 / 3)));
            scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> sync());
            scroll.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> sync());
            body.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> sync());
        }

        int measuredCap() {
            return measuredCap;
        }

        /** Shows the sign exactly while more can be scrolled (INVISIBLE otherwise: no new layout for it). */
        void sync() {
            int window = scroll.getHeight() - scroll.getPaddingTop() - scroll.getPaddingBottom();
            updateMore(body.getHeight(), window);
        }

        /** Updates the sign from measured sizes right after measure (never GONE, so no new layout pass). */
        void syncMeasured() {
            int window = scroll.getMeasuredHeight() - scroll.getPaddingTop() - scroll.getPaddingBottom();
            updateMore(body.getMeasuredHeight(), window);
        }

        /** While a reply input box is docked below this shell, keep the More below sign off when the question strip is tiny. */
        void setDockedBelow(boolean docked) {
            if (dockedBelow == docked) return;
            dockedBelow = docked;
            sync();
        }

        private void updateMore(int content, int window) {
            int moreH = Math.max(more.getHeight(), more.getMeasuredHeight());
            boolean show = window > 0 && (!dockedBelow || window >= moreH * 2)
                    && CardLayout.moreBelow(content, window, scroll.getScrollY());
            int want = show ? View.VISIBLE : View.INVISIBLE;
            if (more.getVisibility() != want) more.setVisibility(want);
        }

        /** A new card starts at the top. */
        void toTop() {
            scroll.scrollTo(0, 0);
            sync();
        }

        /** The room given by cap changed since the last measure (a bar above or below changed): measure again. */
        void recheckCap() {
            if (cap != null && cap.getAsInt() != measuredCap) scroll.requestLayout();
        }
    }

    /**
     * A card's choices in rows: two short neighbours side by side (each fits half the width), order kept. Packed once
     * when the card is built (set) and rebuilt as a whole only when the width or the font changes (a new layout
     * width, or repackNow after a rotation or font change); never moved while measuring.
     */
    static final class Choices {
        final LinearLayout view;
        private final Context c;
        private final int gap, vert;
        private final boolean marginOnBottom;
        private final List<Button> buttons = new ArrayList<>();
        private int width = -1;
        private float font = -1f;
        private String key;

        Choices(Context c, int gap, int vert, boolean marginOnBottom) {
            this.c = c;
            this.gap = gap;
            this.vert = vert;
            this.marginOnBottom = marginOnBottom;
            view = new LinearLayout(c);
            view.setOrientation(LinearLayout.VERTICAL);
            view.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                final int w = r - l;
                if (!buttons.isEmpty() && CardLayout.repack(width, font, w, fontScale())) {
                    v.post(() -> {
                        int liveW = view.getWidth();
                        if (!buttons.isEmpty() && liveW > 0 && CardLayout.repack(width, font, liveW, fontScale())) {
                            pack(liveW);
                        }
                    });
                }
            });
        }

        /** A new card's choices, packed at once for the width the card has (or will have: widthGuess). */
        void set(List<Button> choices, int widthGuess) {
            buttons.clear();
            if (choices != null) buttons.addAll(choices);
            key = null;
            int live = view.isAttachedToWindow() ? view.getWidth() : 0;
            pack(widthGuess > 0 ? widthGuess : live);
        }

        /** The font or screen changed: the rows are packed again as a whole for the new target width. */
        void repackNow(int widthGuess) {
            key = null;
            pack(widthGuess > 0 ? widthGuess : view.getWidth());
        }

        List<Button> buttons() {
            return buttons;
        }

        private float fontScale() {
            return c.getResources().getConfiguration().fontScale;
        }

        private void pack(int w) {
            width = w;
            font = fontScale();
            int[] widths = new int[buttons.size()];
            for (int i = 0; i < widths.length; i++) widths[i] = naturalWidth(buttons.get(i));
            int[][] rows = CardLayout.pairRows(widths, Math.max(1, w), gap);
            String k = CardLayout.rowsKey(rows);
            if (k.equals(key) && view.getChildCount() == rows.length) return;
            key = k;
            build(rows);
        }

        /** A label's one-line width with its button's padding, from the text alone (the button is not measured). */
        private static int naturalWidth(Button b) {
            CharSequence t = b.getText();
            int text = (int) Math.ceil(Layout.getDesiredWidth(t == null ? "" : t, b.getPaint()));
            return Math.max(b.getMinWidth(), text + b.getCompoundPaddingLeft() + b.getCompoundPaddingRight());
        }

        private void build(int[][] rows) {
            for (Button b : buttons) {
                if (b.getParent() instanceof ViewGroup) ((ViewGroup) b.getParent()).removeView(b);
            }
            view.removeAllViews();
            for (int[] row : rows) {
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                if (marginOnBottom) rlp.bottomMargin = vert;
                else rlp.topMargin = vert;
                if (row.length == 1) {
                    view.addView(buttons.get(row[0]), rlp);
                    continue;
                }
                LinearLayout line = new LinearLayout(c);
                line.setOrientation(LinearLayout.HORIZONTAL);
                line.addView(buttons.get(row[0]), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
                LinearLayout.LayoutParams right = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
                right.setMarginStart(gap);
                line.addView(buttons.get(row[1]), right);
                view.addView(line, rlp);
            }
        }
    }

    /**
     * Shared vertical chat panel for both Bubble and ChatActivity. Gives an open card at least 40% of the panel
     * (never pushing the message box off screen) by letting the weighted chat list shrink to 0 first and shedding or
     * shrinking the state lines in priority order next.
     */
    static final class Panel extends LinearLayout {
        private static final class StateEntry {
            final View view;
            final boolean canShrink;

            StateEntry(View view, boolean canShrink) {
                this.view = view;
                this.canShrink = canShrink;
            }
        }

        private final IntSupplier fallbackHeight;
        private final List<StateEntry> stateEntries = new ArrayList<>();
        private final Map<View, LayoutParams> savedParams = new HashMap<>();
        private View cardHost;
        private Supplier<Shell> shellSupplier;
        private int cardInnerCap = -1;
        private View dockedInputHost;
        private android.widget.EditText dockedInput;
        private View dockedButtons;
        private int dockedInputMax = -1;

        Panel(Context c, IntSupplier fallbackHeight) {
            super(c);
            this.fallbackHeight = fallbackHeight;
            setOrientation(VERTICAL);
        }

        void setCard(View cardHost, Supplier<Shell> shellSupplier) {
            this.cardHost = cardHost;
            this.shellSupplier = shellSupplier;
        }

        /** Docks an answer EditText and its button row below the card's question scroller inside cardHost. */
        void setDockedInput(View host, android.widget.EditText input, View buttons) {
            this.dockedInputHost = host;
            this.dockedInput = input;
            this.dockedButtons = buttons;
            this.dockedInputMax = -1;
            Shell shell = shellSupplier == null ? null : shellSupplier.get();
            if (shell != null) shell.setDockedBelow(host != null && input != null && buttons != null);
            requestLayout();
        }

        /** Registers a state line in give-up order: earlier entries give up their room before later ones. */
        void addState(View view, boolean canShrink) {
            if (view != null) stateEntries.add(new StateEntry(view, canShrink));
        }

        int cardInnerCap() {
            return cardInnerCap;
        }

        @Override
        protected void onMeasure(int w, int h) {
            Shell shell = shellSupplier == null ? null : shellSupplier.get();
            for (StateEntry e : stateEntries) {
                LayoutParams own = ownParams(e.view);
                LayoutParams lp = (LayoutParams) e.view.getLayoutParams();
                if (lp != null && own != null
                        && (lp.height != own.height || lp.topMargin != own.topMargin || lp.bottomMargin != own.bottomMargin)) {
                    lp.height = own.height;
                    lp.topMargin = own.topMargin;
                    lp.bottomMargin = own.bottomMargin;
                    forcePath(e.view, this);
                }
            }
            if (cardInnerCap != -1) {
                cardInnerCap = -1;
                if (shell != null) forcePath(shell.scroll, this);
            }
            super.onMeasure(w, h);

            int specH = MeasureSpec.getMode(h) != MeasureSpec.UNSPECIFIED ? MeasureSpec.getSize(h) : Integer.MAX_VALUE;
            int capH = fallbackHeight != null ? fallbackHeight.getAsInt() : 0;
            int availH = Math.max(1, Math.min(specH, capH > 0 ? capH : specH));
            boolean cardShown = cardHost != null && cardHost.getVisibility() == VISIBLE
                    && shell != null && shell.view.getVisibility() == VISIBLE;
            if (!cardShown) {
                int over = over(availH);
                if (over > 0) {
                    boolean changed = false;
                    int minShrink = MayaLook.dp(getContext(), 48);
                    for (StateEntry e : stateEntries) {
                        if (!e.canShrink || e.view.getVisibility() == GONE || over <= 0) continue;
                        int cur = e.view.getMeasuredHeight();
                        int next = Math.max(Math.min(cur, minShrink), cur - over);
                        if (next < cur) {
                            ((LayoutParams) e.view.getLayoutParams()).height = next;
                            over -= (cur - next);
                            forcePath(e.view, this);
                            changed = true;
                        }
                    }
                    if (changed) super.onMeasure(w, h);
                }
                return;
            }

            int n = stateEntries.size();
            int[] naturalH = new int[n];
            int[] margins = new int[n];
            boolean[] shrink = new boolean[n];
            int stateTotal = 0;
            for (int i = 0; i < n; i++) {
                StateEntry e = stateEntries.get(i);
                shrink[i] = e.canShrink;
                if (e.view.getVisibility() == GONE) continue;
                LayoutParams own = ownParams(e.view);
                naturalH[i] = e.view.getMeasuredHeight();
                margins[i] = own == null ? 0 : own.topMargin + own.bottomMargin;
                if (naturalH[i] > 0) stateTotal += naturalH[i] + margins[i];
            }

            int taken = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (child == cardHost || child.getVisibility() == GONE || isStateView(child)) continue;
                LayoutParams lp = (LayoutParams) child.getLayoutParams();
                if (lp != null && lp.weight > 0f) continue;
                taken += child.getMeasuredHeight() + (lp == null ? 0 : lp.topMargin + lp.bottomMargin);
            }

            LayoutParams cardLp = (LayoutParams) cardHost.getLayoutParams();
            int cardMargins = cardLp == null ? 0 : cardLp.topMargin + cardLp.bottomMargin;
            int room = CardLayout.cardRoom(availH, getPaddingTop() + getPaddingBottom(), taken, cardMargins);
            int cardChrome = verticalChromeBetween(shell.view, cardHost);
            boolean docked = dockedInputHost != null && dockedInputHost.getVisibility() == VISIBLE
                    && dockedInput != null && dockedButtons != null;
            int dockedH = 0;
            if (docked) {
                ViewGroup.LayoutParams bgp = dockedButtons.getLayoutParams();
                int rowMargins = bgp instanceof MarginLayoutParams
                        ? ((MarginLayoutParams) bgp).topMargin + ((MarginLayoutParams) bgp).bottomMargin : 0;
                int rowH = dockedButtons.getMeasuredHeight() + rowMargins;
                ViewGroup.LayoutParams hgp = dockedInputHost.getLayoutParams();
                int hostMargins = hgp instanceof MarginLayoutParams
                        ? ((MarginLayoutParams) hgp).topMargin + ((MarginLayoutParams) hgp).bottomMargin : 0;
                ViewGroup.LayoutParams igp = dockedInput.getLayoutParams();
                int inputMargins = igp instanceof MarginLayoutParams
                        ? ((MarginLayoutParams) igp).topMargin + ((MarginLayoutParams) igp).bottomMargin : 0;
                int inputChrome = dockedInputHost.getPaddingTop() + dockedInputHost.getPaddingBottom()
                        + hostMargins + inputMargins;
                int minInputH = Math.max(MayaLook.dp(getContext(), 48),
                        dockedInput.getLineHeight() + dockedInput.getCompoundPaddingTop() + dockedInput.getCompoundPaddingBottom());
                int maxInputH = CardLayout.inputMaxHeight(room, cardChrome, rowH, inputChrome, minInputH);
                if (maxInputH != dockedInputMax) {
                    dockedInputMax = maxInputH;
                    dockedInput.setMaxHeight(maxInputH);
                    forcePath(dockedInput, this);
                    super.onMeasure(w, h);
                }
                dockedH = dockedInputHost.getMeasuredHeight() + hostMargins;
            }
            int initialCap = CardLayout.cardCap(room, stateTotal, availH);
            if (docked) initialCap = CardLayout.dockedCardFloor(room, initialCap, cardChrome, dockedH);
            int cardNatural = cardChrome + shell.body.getMeasuredHeight() + dockedH;
            int sRoom = CardLayout.stateRoom(room, cardNatural, initialCap);
            int[] caps = CardLayout.stateCaps(naturalH, margins, sRoom, shrink);
            int keptState = 0;
            boolean changed = false;
            for (int i = 0; i < n; i++) {
                if (caps[i] > 0) keptState += caps[i] + margins[i];
                if (caps[i] != naturalH[i]) {
                    View sv = stateEntries.get(i).view;
                    LayoutParams lp = (LayoutParams) sv.getLayoutParams();
                    if (caps[i] <= 0) {
                        lp.height = 0;
                        lp.topMargin = 0;
                        lp.bottomMargin = 0;
                    } else {
                        lp.height = caps[i];
                    }
                    forcePath(sv, this);
                    changed = true;
                }
            }
            int finalCardCap = CardLayout.cardCap(room, keptState, availH);
            if (docked) finalCardCap = CardLayout.dockedCardFloor(room, finalCardCap, cardChrome, dockedH);
            cardInnerCap = docked
                    ? CardLayout.questionCap(finalCardCap, cardChrome, dockedH)
                    : Math.max(1, finalCardCap - cardChrome);
            if (shell.measuredCap() != cardInnerCap || cardHost.getMeasuredHeight() > finalCardCap) {
                forcePath(shell.scroll, this);
                changed = true;
            }
            if (changed) super.onMeasure(w, h);
        }

        private boolean isStateView(View v) {
            for (StateEntry e : stateEntries) if (e.view == v) return true;
            return false;
        }

        private LayoutParams ownParams(View v) {
            ViewGroup.LayoutParams cur = v.getLayoutParams();
            if (!(cur instanceof LayoutParams)) return null;
            LayoutParams saved = savedParams.get(v);
            if (saved == null) {
                saved = new LayoutParams((LayoutParams) cur);
                savedParams.put(v, saved);
            }
            return saved;
        }

        private static int verticalChromeBetween(View inner, View outerInclusive) {
            int sum = 0;
            View cur = inner;
            while (cur != null && cur != outerInclusive) {
                ViewGroup.LayoutParams gp = cur.getLayoutParams();
                if (gp instanceof MarginLayoutParams) {
                    MarginLayoutParams mp = (MarginLayoutParams) gp;
                    sum += mp.topMargin + mp.bottomMargin;
                }
                ViewParent p = cur.getParent();
                if (!(p instanceof View)) break;
                View pv = (View) p;
                sum += pv.getPaddingTop() + pv.getPaddingBottom();
                cur = pv;
            }
            return sum;
        }

        private int over(int availH) {
            int used = getPaddingTop() + getPaddingBottom();
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                if (v.getVisibility() == GONE) continue;
                LayoutParams p = (LayoutParams) v.getLayoutParams();
                used += v.getMeasuredHeight() + (p == null ? 0 : p.topMargin + p.bottomMargin);
            }
            return used - availH;
        }
    }
}
