package app.maya;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.text.Layout;
import android.text.TextUtils;
import android.util.TypedValue;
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
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setGravity(Gravity.CENTER);
        t.setPaddingRelative(MayaLook.dp(c, 10), MayaLook.dp(c, 4), MayaLook.dp(c, 10), MayaLook.dp(c, 4));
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
        private boolean reserveMore;
        private TextView questionText;
        private View questionBox;
        private View firstAnswerHost;
        private float questionNormalSp;
        private float questionCompactSp;
        private int qPadStart, qPadTop, qPadEnd, qPadBottom;
        private int qMarginTop, qMarginBottom;
        private boolean questionShrunk;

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
                    restoreQuestionStyle();
                    reserveMore = false;
                    int most = Shell.this.cap == null ? -1 : Shell.this.cap.getAsInt();
                    int boundH = most;
                    if (most == 0) {
                        h = MeasureSpec.makeMeasureSpec(0, MeasureSpec.EXACTLY);
                        boundH = 0;
                    } else if (most > 0) {
                        int size = MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED ? most
                                : Math.min(most, MeasureSpec.getSize(h));
                        h = MeasureSpec.makeMeasureSpec(Math.max(1, size), MeasureSpec.AT_MOST);
                        boundH = Math.max(1, size);
                    } else if (MeasureSpec.getMode(h) != MeasureSpec.UNSPECIFIED) {
                        boundH = MeasureSpec.getSize(h);
                    }
                    super.onMeasure(w, h);
                    int contentH = body.getMeasuredHeight();
                    int moreH = more.getMeasuredHeight();
                    int availWindow = boundH > 0 ? boundH : scroll.getMeasuredHeight();
                    boolean willScroll = !dockedBelow && availWindow > 0 && contentH > availWindow;
                    int winH = willScroll ? CardLayout.scrollWindow(availWindow, contentH, moreH) : availWindow;

                    if (!dockedBelow && availWindow > 0 && shrinkQuestionIfNeeded(winH)) {
                        forcePath(body, this);
                        super.onMeasure(w, h);
                        contentH = body.getMeasuredHeight();
                        willScroll = availWindow > 0 && contentH > availWindow;
                        winH = willScroll ? CardLayout.scrollWindow(availWindow, contentH, moreH) : availWindow;
                    }

                    int reserved = CardLayout.moreBelowHeight(willScroll, moreH, availWindow);
                    if (reserved > 0) {
                        reserveMore = true;
                        int innerW = Math.max(0, getMeasuredWidth() - getPaddingLeft() - getPaddingRight());
                        int scrollH = Math.max(1, availWindow - reserved);
                        scroll.measure(
                                MeasureSpec.makeMeasureSpec(innerW, MeasureSpec.EXACTLY),
                                MeasureSpec.makeMeasureSpec(scrollH, MeasureSpec.EXACTLY));
                        more.measure(
                                MeasureSpec.makeMeasureSpec(innerW, MeasureSpec.EXACTLY),
                                MeasureSpec.makeMeasureSpec(reserved, MeasureSpec.EXACTLY));
                        setMeasuredDimension(getMeasuredWidth(),
                                scrollH + reserved + getPaddingTop() + getPaddingBottom());
                    }
                    syncMeasured();
                }

                @Override
                protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
                    super.onLayout(changed, left, top, right, bottom);
                    if (reserveMore) {
                        int pl = getPaddingLeft();
                        int pt = getPaddingTop();
                        int pr = getPaddingRight();
                        int pb = getPaddingBottom();
                        int w = right - left - pl - pr;
                        int h = bottom - top - pt - pb;
                        int moreH = Math.min(h, more.getMeasuredHeight());
                        int scrollH = Math.max(0, h - moreH);
                        scroll.layout(pl, pt, pl + w, pt + scrollH);
                        more.layout(pl, pt + scrollH, pl + w, pt + scrollH + moreH);
                    }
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

        /**
         * Registers a question card's question text and first answer-row host so tight screens (landscape at large
         * font) can shrink the question and still show at least the first row of answers without scrolling. Pass null
         * for approval cards or while typing a custom answer.
         */
        void setQuestionParts(TextView text, View box, View firstAnswers, float normalSp, float compactSp) {
            restoreQuestionStyle();
            this.questionText = text;
            this.questionBox = box;
            this.firstAnswerHost = firstAnswers;
            this.questionNormalSp = normalSp;
            this.questionCompactSp = compactSp;
            if (text != null) {
                qPadStart = text.getPaddingStart();
                qPadTop = text.getPaddingTop();
                qPadEnd = text.getPaddingEnd();
                qPadBottom = text.getPaddingBottom();
            }
            if (box != null && box.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams mp = (ViewGroup.MarginLayoutParams) box.getLayoutParams();
                qMarginTop = mp.topMargin;
                qMarginBottom = mp.bottomMargin;
            } else {
                qMarginTop = 0;
                qMarginBottom = 0;
            }
        }

        private void restoreQuestionStyle() {
            if (!questionShrunk || questionText == null) return;
            questionShrunk = false;
            questionText.setTextSize(TypedValue.COMPLEX_UNIT_SP, questionNormalSp);
            questionText.setPaddingRelative(qPadStart, qPadTop, qPadEnd, qPadBottom);
            questionText.setMaxLines(Integer.MAX_VALUE);
            questionText.setEllipsize(null);
            if (questionBox != null && questionBox.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams mp = (ViewGroup.MarginLayoutParams) questionBox.getLayoutParams();
                mp.topMargin = qMarginTop;
                mp.bottomMargin = qMarginBottom;
            }
        }

        private boolean shrinkQuestionIfNeeded(int visibleWindow) {
            if (questionText == null || questionBox == null || firstAnswerHost == null
                    || firstAnswerHost.getVisibility() != View.VISIBLE || visibleWindow <= 0) {
                return false;
            }
            int firstRowH = firstAnswerRowHeight(firstAnswerHost);
            if (firstRowH <= 0) return false;
            int aboveQ = heightBefore(questionBox);
            int qBoxH = measuredWithMargins(questionBox);
            if (aboveQ + qBoxH + firstRowH <= visibleWindow) return false;

            Context c = view.getContext();
            int compactPad = MayaLook.dp(c, 4);
            int compactMargin = MayaLook.dp(c, 4);
            questionText.setTextSize(TypedValue.COMPLEX_UNIT_SP, questionCompactSp);
            questionText.setPaddingRelative(qPadStart, compactPad, qPadEnd, compactPad);
            if (questionBox != questionText && questionBox.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams mp = (ViewGroup.MarginLayoutParams) questionBox.getLayoutParams();
                mp.topMargin = Math.min(qMarginTop, compactMargin);
                mp.bottomMargin = Math.min(qMarginBottom, compactMargin);
            }
            int lineH = Math.max(1, questionText.getLineHeight());
            int qChrome = compactPad * 2 + (questionBox != questionText
                    ? questionBox.getPaddingTop() + questionBox.getPaddingBottom()
                    + Math.min(qMarginTop, compactMargin) + Math.min(qMarginBottom, compactMargin) : 0);
            int minQ = lineH + qChrome;
            int qCap = CardLayout.questionMaxHeight(visibleWindow, aboveQ, firstRowH, minQ);
            int maxLines = CardLayout.questionMaxLines(qCap, qChrome, lineH);
            questionText.setMaxLines(maxLines);
            questionText.setEllipsize(TextUtils.TruncateAt.END);
            questionShrunk = true;
            return true;
        }

        /** Minimum inner height needed to show the label, a 1-line shrunk question, the first answer row, and More below. */
        int minFirstRowCardHeight() {
            if (dockedBelow || questionText == null || questionBox == null
                    || firstAnswerHost == null || firstAnswerHost.getVisibility() != View.VISIBLE) {
                return 0;
            }
            int firstRowH = firstAnswerRowHeight(firstAnswerHost);
            if (firstRowH <= 0) return 0;
            int aboveQ = heightBefore(questionBox);
            Context c = view.getContext();
            int compactPad = MayaLook.dp(c, 4);
            int compactMargin = questionBox != questionText ? Math.min(qMarginTop, MayaLook.dp(c, 4))
                    + Math.min(qMarginBottom, MayaLook.dp(c, 4)) : 0;
            float scale = questionNormalSp > 0f ? Math.min(1f, questionCompactSp / questionNormalSp) : 1f;
            int minLine = Math.max(1, Math.round(questionText.getLineHeight() * scale));
            int minQ = minLine + compactPad * 2 + compactMargin;
            int moreH = Math.max(more.getHeight(), more.getMeasuredHeight());
            return aboveQ + minQ + firstRowH + moreH;
        }

        private int heightBefore(View target) {
            int sum = body.getPaddingTop();
            for (int i = 0; i < body.getChildCount(); i++) {
                View ch = body.getChildAt(i);
                if (ch == target) break;
                if (ch.getVisibility() == View.GONE) continue;
                sum += measuredWithMargins(ch);
            }
            return sum;
        }

        private static int measuredWithMargins(View v) {
            int h = v.getMeasuredHeight();
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            if (lp instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams mp = (ViewGroup.MarginLayoutParams) lp;
                h += mp.topMargin + mp.bottomMargin;
            }
            return h;
        }

        private static int firstAnswerRowHeight(View host) {
            if (host instanceof ViewGroup) {
                ViewGroup vg = (ViewGroup) host;
                for (int i = 0; i < vg.getChildCount(); i++) {
                    View ch = vg.getChildAt(i);
                    if (ch.getVisibility() == View.GONE) continue;
                    return measuredWithMargins(ch) + host.getPaddingTop() + host.getPaddingBottom();
                }
                return 0;
            }
            return measuredWithMargins(host);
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
        private final List<View> headerViews = new ArrayList<>();
        private final Map<View, LayoutParams> savedParams = new HashMap<>();
        private View cardHost;
        private Supplier<Shell> shellSupplier;
        private int cardInnerCap = -1;
        private View dockedInputHost;
        private android.widget.EditText dockedInput;
        private View dockedButtons;
        private int dockedInputMax = -1;
        private View composerHost;
        private android.widget.EditText composerInput;
        private int composerMaxLines = -1;
        private boolean composerBounded;

        Panel(Context c, IntSupplier fallbackHeight) {
            super(c);
            this.fallbackHeight = fallbackHeight;
            setOrientation(VERTICAL);
        }

        /** Registers top header views (e.g. app bar + divider) that may fold cleanly when a landscape keyboard leaves no room. */
        void setHeader(View... views) {
            headerViews.clear();
            if (views != null) {
                for (View v : views) if (v != null) headerViews.add(v);
            }
        }

        /** Registers the chat composer and its EditText so landscape keyboard layout never pushes typing or Send off screen. */
        void setComposer(View host, android.widget.EditText input) {
            this.composerHost = host;
            this.composerInput = input;
            this.composerMaxLines = input != null ? input.getMaxLines() : -1;
            this.composerBounded = false;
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
            for (View hv : headerViews) restoreOwnParams(hv);
            for (StateEntry e : stateEntries) restoreOwnParams(e.view);
            restoreOwnParams(cardHost);
            if (composerBounded && composerInput != null) {
                composerBounded = false;
                if (composerMaxLines > 0) composerInput.setMaxLines(composerMaxLines);
                else composerInput.setMaxHeight(Integer.MAX_VALUE);
                forcePath(composerInput, this);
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
                    if (over > 0) {
                        for (StateEntry e : stateEntries) {
                            if (e.view.getVisibility() == GONE || over <= 0) continue;
                            LayoutParams lp = (LayoutParams) e.view.getLayoutParams();
                            int taken = e.view.getMeasuredHeight() + (lp == null ? 0 : lp.topMargin + lp.bottomMargin);
                            if (taken <= 0) continue;
                            collapseChild(e.view);
                            over -= taken;
                            changed = true;
                        }
                    }
                    if (changed) {
                        super.onMeasure(w, h);
                        over = over(availH);
                    }
                    if (CardLayout.shouldCollapseHeader(availH, availH + over) && !headerViews.isEmpty()) {
                        for (View hv : headerViews) collapseChild(hv);
                        super.onMeasure(w, h);
                        over = over(availH);
                    }
                    if (over > 0 && composerHost != null && composerInput != null
                            && composerHost.getVisibility() == VISIBLE) {
                        LayoutParams clp = (LayoutParams) composerHost.getLayoutParams();
                        int cm = clp == null ? 0 : clp.topMargin + clp.bottomMargin;
                        int composerChrome = Math.max(0, composerHost.getMeasuredHeight() - composerInput.getMeasuredHeight()) + cm;
                        int minIn = Math.max(MayaLook.dp(getContext(), 44),
                                composerInput.getLineHeight() + composerInput.getCompoundPaddingTop() + composerInput.getCompoundPaddingBottom());
                        int innerAvail = Math.max(1, availH - getPaddingTop() - getPaddingBottom());
                        int maxIn = CardLayout.composerInputMaxHeight(innerAvail, composerChrome, minIn);
                        if (composerInput.getMeasuredHeight() > maxIn) {
                            composerInput.setMaxHeight(maxIn);
                            composerBounded = true;
                            forcePath(composerInput, this);
                            super.onMeasure(w, h);
                        }
                    }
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

            // Measure composer unconstrained by children above it so LinearLayout's totalLength never starves it.
            if (composerHost != null && composerHost.getVisibility() == VISIBLE) {
                measureChildWithMargins(composerHost, w, 0, MeasureSpec.makeMeasureSpec(availH, MeasureSpec.AT_MOST), 0);
            }
            int taken = measureTakenFixed();
            LayoutParams cardLp = (LayoutParams) cardHost.getLayoutParams();
            int cardMargins = cardLp == null ? 0 : cardLp.topMargin + cardLp.bottomMargin;
            int room = CardLayout.cardRoom(availH, getPaddingTop() + getPaddingBottom(), taken, cardMargins);
            int cardChrome = verticalChromeBetween(shell.view, cardHost);
            boolean docked = dockedInputHost != null && dockedInputHost.getVisibility() == VISIBLE
                    && dockedInput != null && dockedButtons != null;
            int dockedH = 0;
            boolean headerCollapsed = false;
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
                if (!headerViews.isEmpty()
                        && CardLayout.shouldCollapseHeaderForDockedInput(room, cardChrome, minInputH, rowH, inputChrome)) {
                    for (View hv : headerViews) collapseChild(hv);
                    headerCollapsed = true;
                    taken = measureTakenFixed();
                    room = CardLayout.cardRoom(availH, getPaddingTop() + getPaddingBottom(), taken, cardMargins);
                }
                int maxInputH = CardLayout.inputMaxHeight(room, cardChrome, rowH, inputChrome, minInputH);
                if (maxInputH != dockedInputMax) {
                    dockedInputMax = maxInputH;
                    dockedInput.setMaxHeight(maxInputH);
                    forcePath(dockedInput, this);
                    super.onMeasure(w, h);
                }
                dockedH = dockedInputHost.getMeasuredHeight() + hostMargins;
            } else {
                int innerAvail = Math.max(1, availH - getPaddingTop() - getPaddingBottom());
                int minCardH = shell.minFirstRowCardHeight();
                boolean composerTyping = composerHost != null && composerHost.getVisibility() == VISIBLE
                        && composerInput != null && composerInput.hasFocus();
                if (!headerViews.isEmpty()
                        && (CardLayout.shouldCollapseHeader(innerAvail, taken + cardMargins + cardChrome)
                        || CardLayout.shouldCollapseHeaderForCard(room, cardChrome, minCardH)
                        || (composerTyping && CardLayout.shouldCollapseCardForComposer(
                                room, cardChrome, MayaLook.dp(getContext(), 36))))) {
                    for (View hv : headerViews) collapseChild(hv);
                    headerCollapsed = true;
                    taken = measureTakenFixed();
                    room = CardLayout.cardRoom(availH, getPaddingTop() + getPaddingBottom(), taken, cardMargins);
                }
                if (composerTyping && CardLayout.shouldCollapseCardForComposer(
                        room, cardChrome, MayaLook.dp(getContext(), 36))) {
                    collapseChild(cardHost);
                    for (StateEntry e : stateEntries) collapseChild(e.view);
                    super.onMeasure(w, h);
                    if (over(availH) > 0) {
                        LayoutParams clp = (LayoutParams) composerHost.getLayoutParams();
                        int cm = clp == null ? 0 : clp.topMargin + clp.bottomMargin;
                        int composerChrome = Math.max(0, composerHost.getMeasuredHeight() - composerInput.getMeasuredHeight()) + cm;
                        int minIn = Math.max(MayaLook.dp(getContext(), 44),
                                composerInput.getLineHeight() + composerInput.getCompoundPaddingTop() + composerInput.getCompoundPaddingBottom());
                        int maxIn = CardLayout.composerInputMaxHeight(innerAvail, composerChrome, minIn);
                        if (composerInput.getMeasuredHeight() > maxIn) {
                            composerInput.setMaxHeight(maxIn);
                            composerBounded = true;
                            forcePath(composerInput, this);
                            super.onMeasure(w, h);
                        }
                    }
                    return;
                }
            }
            int initialCap = CardLayout.cardCap(room, stateTotal, availH);
            if (docked) initialCap = CardLayout.dockedCardFloor(room, initialCap, cardChrome, dockedH);
            int cardNatural = cardChrome + shell.body.getMeasuredHeight() + dockedH;
            int sRoom = CardLayout.stateRoom(room, cardNatural, initialCap);
            int[] caps = CardLayout.stateCaps(naturalH, margins, sRoom, shrink);
            int keptState = 0;
            boolean changed = headerCollapsed;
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

        private void restoreOwnParams(View v) {
            if (v == null) return;
            LayoutParams own = ownParams(v);
            LayoutParams lp = (LayoutParams) v.getLayoutParams();
            if (lp != null && own != null
                    && (lp.height != own.height || lp.topMargin != own.topMargin || lp.bottomMargin != own.bottomMargin)) {
                lp.height = own.height;
                lp.topMargin = own.topMargin;
                lp.bottomMargin = own.bottomMargin;
                forcePath(v, this);
            }
        }

        private void collapseChild(View v) {
            if (v == null || v.getVisibility() == GONE) return;
            ownParams(v);
            LayoutParams lp = (LayoutParams) v.getLayoutParams();
            if (lp == null) return;
            lp.height = 0;
            lp.topMargin = 0;
            lp.bottomMargin = 0;
            forcePath(v, this);
        }

        private int measureTakenFixed() {
            int taken = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (child == cardHost || child.getVisibility() == GONE || isStateView(child)) continue;
                LayoutParams lp = (LayoutParams) child.getLayoutParams();
                if (lp != null && lp.weight > 0f) continue;
                if (lp != null && lp.height == 0) continue;
                taken += child.getMeasuredHeight() + (lp == null ? 0 : lp.topMargin + lp.bottomMargin);
            }
            return taken;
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
                if (p != null && (p.weight > 0f || p.height == 0)) continue;
                used += v.getMeasuredHeight() + (p == null ? 0 : p.topMargin + p.bottomMargin);
            }
            return used - availH;
        }
    }
}
