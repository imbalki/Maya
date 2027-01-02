package app.maya;

import android.animation.ValueAnimator;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.os.Build;
import android.window.BackEvent;
import android.window.OnBackAnimationCallback;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import org.json.JSONArray;
import org.json.JSONObject;

/** The floating Maya bubble and its mini chat panel, drawn as an accessibility overlay. */
final class Bubble implements ChatHub.Listener {
    interface ConfirmCallback {
        /**
         * answer.text: what the user wants changed first (approved is then false), or null.
         * For a question (ask): text is the answer, and approved says it's one of the buttons (not typed).
         * answer.origin says whether this was a tap, speech, a notification, typing, or another route.
         */
        void onAnswer(CardAnswer.Answer answer);

        /** A notification rule's countdown ran out: approved without the user. */
        default void onAutoApproved() {
            onAnswer(new CardAnswer.Answer(true, null, CardAnswer.Origin.AUTOMATIC));
        }

        /** False once the caller already closed or settled this card so a late tap is ignored. */
        default boolean isOpen() {
            return true;
        }
    }


    private final MayaService svc;
    private final Context winCtx;
    private Context uiCtx;
    private final WindowManager wm;
    private final Vibrator vibrator;
    /** Maya's chat look for the floating chat (MayaChatStyle, never Buddy's shared palette). */
    private MayaChatStyle st;

    private FrameLayout root;
    private WindowManager.LayoutParams lp;
    private boolean removed;
    private final Rect appliedUsable = new Rect();
    private final Rect appliedScreen = new Rect();
    private float appliedFontScale = -1f;
    private int appliedDensityDpi = -1;
    private float appliedMayaScale = -1f;
    private int appliedOrientation = android.content.res.Configuration.ORIENTATION_UNDEFINED;
    private int pendingOrientation = android.content.res.Configuration.ORIENTATION_UNDEFINED;
    private boolean syncingConfig;
    private final Runnable configRecheck = () -> syncConfiguration(null);
    private android.view.ViewTreeObserver.OnGlobalLayoutListener fitHeightListener;
    private final android.content.ComponentCallbacks windowCallbacks = new android.content.ComponentCallbacks() {
        @Override
        public void onConfigurationChanged(android.content.res.Configuration newConfig) {
            Bubble.this.onConfigurationChanged(newConfig);
        }

        @Override
        public void onLowMemory() {
        }
    };
    private final Runnable pasteRefresh = this::updatePaste;
    private final ClipboardManager.OnPrimaryClipChangedListener clipListener = () -> {
        if (!Bubble.this.removed && Bubble.this.input != null) Bubble.this.input.post(pasteRefresh);
    };
    private final android.view.ViewTreeObserver.OnWindowFocusChangeListener windowFocusListener = has -> {
        if (has) fitKeyboard();
        refit();
        updatePaste();
    };
    private CodexLive.Ui liveUi;

    // collapsed
    private LinearLayout collapsed;
    private ImageView face;
    private TextView badge, pill;
    private ValueAnimator breathing;
    /** Birdie's starred ring over the working pose, and its endless turn (about 2.4 s a turn). */
    private ImageView starRing;
    private android.animation.ObjectAnimator ringSpin;
    /** A task is running (the working pose), and the listening pose is up (the mic hears). */
    private boolean working, listeningFace;
    /** Looks every half second whether the mic listens, so Birdie's listening pose comes and goes with it. */
    private final android.os.Handler faceWatch = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable listenCheck = new Runnable() {
        @Override
        public void run() {
            boolean l = Voice.listening() || CodexLive.listening();
            if (l != listeningFace && !faceDragging()) {
                listeningFace = l;
                showFace(l ? R.drawable.maya_birdie_listening : working ? R.drawable.maya_birdie_working_plain : restFace());
            }
            faceWatch.postDelayed(this, 500);
        }
    };
    private RingView ring;
    private boolean noteListening;
    // expanded
    private CardViews.Panel panel;
    private LinearLayout messages, confirmCard;
    private ScrollView scroll;
    /** The messages' scroll view with its "to the end" arrow over it (Ui.withJumpToEnd): what the panel shows or hides. */
    private View scrollFrame;
    /** The card's single scroller and its packed choice rows, shared with ChatActivity via CardViews. */
    private CardViews.Shell cardShell;
    private CardViews.Choices cardChoices;
    private TextView header, confirmText, confirmLabel, heardLabel;
    private LinearLayout confirmRow, countdownRow, heardRow;
    private android.widget.ProgressBar countdownBar;
    private TextView countdownText;
    /** A card's countdown (a notification rule's): runs while visible (or started on a locked screen) and pauses when hidden. */
    private final Countdown countdown = new Countdown();
    private Button confirmDeny, confirmChange, confirmApprove, confirmOwn;
    private ImageButton sendButton;
    /** The header's Open in the app and Close, and the chat heads' buttons below the panel (see placePanel). */
    private android.widget.ImageButton expandIcon, closeIcon, speakerIcon;
    private View headButtons;
    /** The card asks a question (the ask tool) rather than for approval; askOptions are its buttons. */
    private boolean asking;
    private java.util.List<String> askOptions;
    private EditText input;

    private boolean expanded, running, passThrough, showingList;
    private final CardFold cardFold = new CardFold();

    /** Safety-net cap on holding a queued card while an approved press runs (normal paths release in finally). */
    static final long PRESS_HOLD_MS = 10_000;

    /**
     * Tracks whether the floating panel was opened by a card (not by the owner) and holds a queued card while an
     * approved press card folds, returns, settles and presses (released immediately in finally when it presses,
     * stops, fails, or re-asks ahead of B; 10 s safety net so B is never lost).
     * Cancelling/timing out folds only a window opened by the card without closing the owner's open chat, typed text
     * or a next waiting card.
     */
    static final class CardFold {
        boolean expanded;
        boolean openedByCard;
        boolean openUnlockedForCard;
        String pressHoldId;
        String pressHoldKey;
        long pressHoldUntil;

        void ownerOpened() {
            expanded = true;
            openedByCard = false;
            openUnlockedForCard = false;
        }

        void cardRequestedOpen(boolean wasExpanded, boolean nowExpanded, boolean queuedForUnlock) {
            expanded = nowExpanded;
            if (!wasExpanded) {
                if (nowExpanded) {
                    openedByCard = true;
                    openUnlockedForCard = false;
                } else if (queuedForUnlock) {
                    openUnlockedForCard = true;
                }
            }
        }

        void unlocked(boolean wasExpanded, boolean nowExpanded, boolean hasPendingCard) {
            boolean forCard = openUnlockedForCard;
            openUnlockedForCard = false;
            expanded = nowExpanded;
            if (!wasExpanded && nowExpanded && forCard && hasPendingCard) openedByCard = true;
        }

        void ownerInteracted() {
            openedByCard = false;
            openUnlockedForCard = false;
        }

        void collapsed() {
            expanded = false;
            openedByCard = false;
            openUnlockedForCard = false;
        }

        void startPressHold(String cardId, String key, long nowMs) {
            pressHoldId = cardId;
            pressHoldKey = key;
            pressHoldUntil = cardId == null ? 0 : nowMs + PRESS_HOLD_MS;
        }

        boolean holdingForPress(long nowMs) {
            if (pressHoldId == null) return false;
            if (nowMs >= pressHoldUntil) {
                pressHoldId = null;
                pressHoldKey = null;
                pressHoldUntil = 0;
                return false;
            }
            return true;
        }

        /**
         * When no card is currently shown and a new card arrives: returns true to show now (no hold, or this is
         * the held card's own re-ask, which takes priority ahead of queued cards); false to queue behind the hold.
         */
        boolean showNowOrQueue(String reaskOf, long nowMs) {
            if (!holdingForPress(nowMs)) return true;
            if (reaskOf != null && reaskOf.equals(pressHoldId)) {
                pressHoldId = null;
                pressHoldKey = null;
                pressHoldUntil = 0;
                return true;
            }
            return false;
        }

        boolean releasePressHold(String cardId) {
            if (pressHoldId == null) return false;
            if (cardId != null && !cardId.equals(pressHoldId)) return false;
            pressHoldId = null;
            pressHoldKey = null;
            pressHoldUntil = 0;
            return true;
        }

        boolean releasePressHoldForKey(String key) {
            if (pressHoldId == null || key == null || !key.equals(pressHoldKey)) return false;
            pressHoldId = null;
            pressHoldKey = null;
            pressHoldUntil = 0;
            return true;
        }

        /**
         * After a card is answered:
         * - Approved press card: fold even if another card is queued (the queued card is held until the press ends).
         * - Approved non-press card (settings, copy, picture, question): fold only when no next card is shown.
         * - Denied card: fold only when opened by the card, no next card is shown, and no typed text.
         */
        boolean shouldFoldOnAnswer(boolean approved, boolean pressAfterApprove, boolean hasNextCard, boolean hasTypedText) {
            if (!expanded) return false;
            if (approved && pressAfterApprove) return true;
            if (hasNextCard) return false;
            if (approved) return true;
            return openedByCard && !hasTypedText;
        }

        /** After a card is cancelled or timed out (after showNext): fold only if the card itself opened the window. */
        boolean shouldFoldOnCancel(boolean hasNextCard, boolean hasTypedText) {
            if (!expanded || hasNextCard || hasTypedText) return false;
            return openedByCard;
        }
    }

    /** Runs UI dismissal work, guaranteeing wake (cb.onAnswer) still runs even if folding or hub.changed throws. */
    static void runThenWake(Runnable beforeWake, Runnable wake) {
        try {
            if (beforeWake != null) beforeWake.run();
        } finally {
            if (wake != null) wake.run();
        }
    }

    private final Runnable pressHoldExpire = () -> releasePressHold(null);

    private void startPressHold(String cardId, String key) {
        cardFold.startPressHold(cardId, key, SystemClock.elapsedRealtime());
        if (root != null) {
            root.removeCallbacks(pressHoldExpire);
            root.postDelayed(pressHoldExpire, PRESS_HOLD_MS);
        }
    }

    /** Called when an approved press finished, was stopped, failed, or timed out: show the next waiting card. */
    void releasePressHold(String cardId) {
        if (!cardFold.releasePressHold(cardId)) return;
        if (root != null) root.removeCallbacks(pressHoldExpire);
        showNext();
        hub.changed();
    }

    private boolean hasTypedText() {
        return input != null && !input.getText().toString().trim().isEmpty();
    }
    private int imeTop;
    private boolean imeFloating;
    private boolean keyboardWasVisible;
    private ConfirmCallback pendingConfirm;
    /** A card that waits its turn behind the one shown (another chat asked meanwhile). */
    private static final class Card {
        final String id, text, chat;
        /** For a card from outside Maya: the session's key (Background.outside) and, from a paired computer, its name. */
        String key, from;
        final java.util.List<String> options;
        final ConfirmCallback cb;
        final boolean open;
        final int countdown;
        final MayaCards.Action action;
        final String say;
        long shownAt;
        /** Not shown any more if this says so when its turn comes (see MayaCards.unless), or null. */
        java.util.function.BooleanSupplier unless;
        /** True when Approve triggers a screen press, so queued cards wait until the press finishes/re-asks/times out. */
        boolean pressAfterApprove;
        /** When non-null, this card is a re-ask of the approved card with this id (takes priority ahead of queued cards). */
        String reaskOf;
        /** Unmatched spoken words held on a question card until the owner taps Use this, Say it again, or an option. */
        String heard;
        /** Change draft, paused countdown, and announced state preserved when this card swaps back into the queue. */
        final CardQueue.SavedState saved = new CardQueue.SavedState();

        Card(String id, String text, java.util.List<String> options, String chat, ConfirmCallback cb, boolean open,
             int countdown, MayaCards.Action action, String say) {
            this.id = id;
            this.text = text;
            this.options = options;
            this.chat = chat;
            this.cb = cb;
            this.open = open;
            this.countdown = countdown;
            this.action = MayaCards.orUnclear(action);
            this.say = say;
        }
    }

    /** Cards waiting behind the shown one, oldest first: each is answered on its own, none is denied unseen. */
    private final java.util.ArrayDeque<Card> queued = new java.util.ArrayDeque<>();
    /** The shown card's label, before "1 of 3". */
    private String cardLabel = "";
    /** The card shown now (null: none). */
    private Card shownCard;
    private ChatHub hub;
    private Sessions sessions;
    private Sessions.Session viewingSes;
    private ScrollView listScroll;
    private LinearLayout sessionList;
    private final ListRefresh listRefresh = new ListRefresh();
    private final BackgroundCheck bgCheck = new BackgroundCheck();
    private final java.util.Map<String, Object[]> sessionRowCache = new java.util.HashMap<>();
    /** The chat list's kept drafts, loaded on the background thread (see checkBackground) and kept until they change. */
    private java.util.Map<String, ChatActivity.Draft> listDrafts = java.util.Collections.emptyMap();
    private final Runnable sessionListTick = () -> {
        if (!removed && expanded && showingList) renderSessionListNow(false);
    };

    /**
     * Coalesces bursts of chat updates into one list redraw, skips redrawing while hidden, and skips rebuilding
     * when what the list shows has not changed. Pure Java for JVM unit tests.
     */
    static final class ListRefresh {
        static final long THROTTLE_MS = 250L;
        private boolean scheduled;
        private long lastDrawnAt = -1L;
        private String lastKey;

        /** Returns delay in ms to post the coalesced redraw, or -1 when skipped (hidden or already queued). */
        long scheduleDelay(long nowMs, boolean visible) {
            if (!visible) return -1L;
            if (scheduled) return -1L;
            scheduled = true;
            return lastDrawnAt < 0L ? 0L : Math.max(0L, lastDrawnAt + THROTTLE_MS - nowMs);
        }

        /** Returns true only when the list should be rebuilt for key (or when forced). */
        boolean shouldDraw(String key, boolean force, long nowMs) {
            scheduled = false;
            if (!force && key != null && key.equals(lastKey)) return false;
            lastKey = key;
            lastDrawnAt = nowMs;
            return true;
        }

        void invalidate() {
            lastKey = null;
        }

        void cancel() {
            scheduled = false;
        }

        boolean isScheduled() {
            return scheduled;
        }
    }

    /**
     * Limits background checks to one in four seconds unless forced when a list opens, and numbers loads so an older
     * one finishing late is ignored. Pure Java for JVM unit tests.
     */
    static final class BackgroundCheck {
        static final long EVERY_MS = 4000L;
        private long lastStartedAt = Long.MIN_VALUE;
        private long started;
        private long applied;

        /** Returns this load's number when a check should start, or 0 when the four-second limit skips it. */
        synchronized long start(long nowMs, boolean force) {
            if (!force && lastStartedAt != Long.MIN_VALUE && nowMs - lastStartedAt < EVERY_MS) return 0L;
            lastStartedAt = nowMs;
            return ++started;
        }

        /** Returns true only when this load is not older than the last one applied. */
        synchronized boolean apply(long seq) {
            if (seq <= applied) return false;
            applied = seq;
            return true;
        }
    }

    /** True when both kept-draft maps hold the same words and attachment counts per chat. */
    static boolean sameDrafts(java.util.Map<String, ChatActivity.Draft> a, java.util.Map<String, ChatActivity.Draft> b) {
        java.util.Map<String, ChatActivity.Draft> x = a == null ? java.util.Collections.emptyMap() : a;
        java.util.Map<String, ChatActivity.Draft> y = b == null ? java.util.Collections.emptyMap() : b;
        if (x.size() != y.size()) return false;
        for (java.util.Map.Entry<String, ChatActivity.Draft> e : x.entrySet()) {
            ChatActivity.Draft d = e.getValue(), o = y.get(e.getKey());
            if (d == null ? o != null : o == null || d.files != o.files || !d.text.equals(o.text)) return false;
        }
        return true;
    }

    /** What a chat's kept draft adds to its list-row signature (empty when it has none). */
    static String draftSignature(ChatActivity.Draft d) {
        return d == null ? "" : d.text + "\u0001" + d.files;
    }

    /** Signature of one chat row in the bubble's list; row Views are reused whenever this is unchanged. */
    static String chatRowSignature(int identity, String label, boolean pinned, boolean archived, boolean hasSchedule,
                                   boolean unread, boolean running, long updated, String ago, String backend,
                                   String shownModel, String status, boolean waiting, int msgCount, String lastPreview) {
        return identity + "|" + label + "|" + pinned + archived + hasSchedule + unread + running + "|" + updated
                + "|" + ago + "|" + backend + "|" + shownModel + "|" + status + "|" + waiting + "|" + msgCount
                + "|" + lastPreview;
    }

    /** Whole-list signature from the ordered chat ids and row signatures, so unchanged bursts do no View work. */
    static String chatListKey(java.util.List<String> ids, java.util.List<String> rowSigs) {
        StringBuilder sb = new StringBuilder("chats");
        int n = Math.min(ids.size(), rowSigs.size());
        for (int i = 0; i < n; i++) {
            sb.append('\u0001').append(ids.get(i)).append('\u0002').append(rowSigs.get(i));
        }
        return sb.toString();
    }

    Bubble(MayaService svc) {
        this.svc = svc;
        this.winCtx = createOverlayWindowContext(svc);
        WindowManager w = winCtx.getSystemService(WindowManager.class);
        this.wm = w != null ? w : svc.getSystemService(WindowManager.class);
        this.vibrator = svc.getSystemService(Vibrator.class);
        this.turns = new Turns(svc, new TurnsHost());
    }

    private static Context createOverlayWindowContext(Context base) {
        try {
            android.hardware.display.DisplayManager dm = base.getSystemService(android.hardware.display.DisplayManager.class);
            android.view.Display d = dm == null ? null : dm.getDisplay(android.view.Display.DEFAULT_DISPLAY);
            if (d != null) {
                return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                        ? base.createWindowContext(d, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, null)
                        : base.createDisplayContext(d).createWindowContext(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, null);
            }
        } catch (Throwable ignored) {
        }
        return base;
    }

    // ------------------------------------------------------------- layout

    void show() {
        removed = false;
        try {
            root = new FrameLayout(svc) {
                @Override
                public boolean dispatchKeyEvent(KeyEvent e) {
                    if (expanded && (e.getKeyCode() == KeyEvent.KEYCODE_BACK || e.getKeyCode() == KeyEvent.KEYCODE_ESCAPE)) {
                        if (e.getAction() == KeyEvent.ACTION_UP) onBack();
                        return true;
                    }
                    return super.dispatchKeyEvent(e);
                }

                @Override
                public boolean dispatchTouchEvent(MotionEvent e) {
                    menuTouch(e, false);
                    boolean handled = super.dispatchTouchEvent(e);
                    menuTouch(e, true);
                    return handled;
                }

                @Override
                protected void onConfigurationChanged(android.content.res.Configuration newConfig) {
                    super.onConfigurationChanged(newConfig);
                    Bubble.this.onConfigurationChanged(newConfig);
                }

                @Override
                protected void onSizeChanged(int w, int h, int oldw, int oldh) {
                    super.onSizeChanged(w, h, oldw, oldh);
                    if (expanded && !removed && (w != oldw || h != oldh)) {
                        removeCallbacks(configRecheck);
                        post(configRecheck);
                    }
                }
            };
            refreshUiCtx(null, currentFontScale(null), currentDensityDpi(null));
            st = MayaChatStyle.of(svc);
            buildCollapsed();
            buildPanel();
            followKeyboard();
            root.getViewTreeObserver().addOnWindowFocusChangeListener(windowFocusListener);
            svc.getSystemService(ClipboardManager.class).addPrimaryClipChangedListener(clipListener);
            winCtx.registerComponentCallbacks(windowCallbacks);
            root.setOnTouchListener((v, e) -> {
                if (e.getAction() == MotionEvent.ACTION_OUTSIDE && expanded && pendingConfirm == null) {
                    // An edge swipe for Back also lands outside the panel; wait briefly so Back can cancel this.
                    root.removeCallbacks(outsideCollapse);
                    root.postDelayed(outsideCollapse, 350);
                }
                return false;
            });
            lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, 0, PixelFormat.TRANSLUCENT);
            root.addView(collapsed);
            applyCollapsedParams();
            createArcs();
            createDismissTarget();
            wm.addView(root, lp);
            snapshotAppliedConfig();
            controlStrip = new ControlStrip(svc);
            createThumb();
            hub = ChatHub.get(svc);
            radial = new RadialMenu(svc, wm);
            sessions = hub.sessions;
            hub.addListener(this);
            checkBackground(true);
            renderCurrent();
            applyEnabled();
        } catch (WindowManager.BadTokenException e) {
            cleanupFailedShow();
            throw e;
        }
    }

    void remove() {
        removed = true;
        cancelSessionListRefresh();
        try {
            winCtx.unregisterComponentCallbacks(windowCallbacks);
        } catch (Exception ignored) {
        }
        try {
            svc.getSystemService(ClipboardManager.class).removePrimaryClipChangedListener(clipListener);
        } catch (Exception ignored) {
        }
        if (liveUi != null) {
            CodexLive.removeUi(liveUi);
            liveUi = null;
        }
        if (root != null && fitHeightListener != null) {
            root.getViewTreeObserver().removeOnGlobalLayoutListener(fitHeightListener);
            fitHeightListener = null;
        }
        if (arcs != null) {
            try {
                wm.removeView(arcs);
            } catch (Exception ignored) {
            }
        }
        if (dismissWindow != null) {
            try {
                wm.removeView(dismissWindow);
            } catch (Exception ignored) {
            }
        }
        if (hub != null) hub.removeListener(this);
        if (thumbWatching != null) Browser.unwatch(thumbWatching, thumb);
        thumbWatching = null;
        backgroundPoll = null;
        if (thumbWindow != null) {
            try {
                wm.removeView(thumbWindow);
            } catch (Exception ignored) {
            }
        }
        if (breathing != null) breathing.cancel();
        if (root != null) {
            root.removeCallbacks(stripTick); // (one queued would paint the panel once more)
            root.removeCallbacks(configRecheck);
        }
        if (ringSpin != null) ringSpin.cancel();
        faceWatch.removeCallbacks(listenCheck);
        stopTalk(); // (the waves have a window of their own)
        manualMic.close(); // (the mic's recording ends with the bubble; its words stay in the box)
        if (controlStrip != null) controlStrip.hide();
        if (root != null) {
            try {
                wm.removeView(root);
            } catch (Exception ignored) {
            }
        }
    }

    /** Tears down only windows and listeners added during a failed {@link #show()} before discarding this Bubble. */
    private void cleanupFailedShow() {
        removed = true;
        cancelSessionListRefresh();
        try {
            winCtx.unregisterComponentCallbacks(windowCallbacks);
        } catch (Exception ignored) {
        }
        try {
            svc.getSystemService(ClipboardManager.class).removePrimaryClipChangedListener(clipListener);
        } catch (Exception ignored) {
        }
        if (liveUi != null) {
            CodexLive.removeUi(liveUi);
            liveUi = null;
        }
        if (input != null) input.removeCallbacks(pasteRefresh);
        if (root != null && fitHeightListener != null) {
            root.getViewTreeObserver().removeOnGlobalLayoutListener(fitHeightListener);
            fitHeightListener = null;
        }
        if (hub != null) hub.removeListener(this);
        if (controlStrip != null) controlStrip.hide();
        if (thumbWatching != null) Browser.unwatch(thumbWatching, thumb);
        thumbWatching = null;
        if (backgroundPoll != null && root != null) root.removeCallbacks(backgroundPoll);
        backgroundPoll = null;
        if (thumbWindow != null) {
            try {
                wm.removeView(thumbWindow);
            } catch (Exception ignored) {
            }
        }
        if (root != null) {
            root.getViewTreeObserver().removeOnWindowFocusChangeListener(windowFocusListener);
            root.setWindowInsetsAnimationCallback(null);
            root.setOnApplyWindowInsetsListener(null);
            root.removeCallbacks(lateFit);
            root.removeCallbacks(keyboardLate);
            root.removeCallbacks(stripTick);
            root.removeCallbacks(configRecheck);
            root.removeCallbacks(outsideCollapse);
            root.removeCallbacks(saveThumbScale);
            try {
                wm.removeView(root);
            } catch (Exception ignored) {
            }
        }
        if (dismissWindow != null) {
            try {
                wm.removeView(dismissWindow);
            } catch (Exception ignored) {
            }
        }
        if (arcs != null) {
            try {
                wm.removeView(arcs);
            } catch (Exception ignored) {
            }
        }
        if (breathing != null) breathing.cancel();
        if (ringSpin != null) ringSpin.cancel();
        faceWatch.removeCallbacks(listenCheck);
        if (face != null) {
            if (face.getDrawable() instanceof android.graphics.drawable.Animatable) {
                ((android.graphics.drawable.Animatable) face.getDrawable()).stop();
            }
            face.setImageDrawable(null);
        }
    }

    private ControlStrip controlStrip;

    private void buildCollapsed() {
        collapsed = new LinearLayout(svc);
        collapsed.setOrientation(LinearLayout.HORIZONTAL);
        collapsed.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout bubbleFrame = new FrameLayout(svc);
        face = new ImageView(svc);
        face.setScaleType(ImageView.ScaleType.FIT_CENTER);
        face.setBackground(null);
        face.setElevation(dp(5));
        showFace(R.drawable.maya_birdie_rest);
        face.setContentDescription("Maya");
        // room around the face for the working ring
        bubbleFrame.setPaddingRelative(dp(4), dp(4), dp(4), dp(4));
        bubbleFrame.setClipToPadding(false);
        bubbleFrame.setClipChildren(false);
        FrameLayout faceBox = new FrameLayout(svc);
        faceBox.setClipChildren(false);
        ring = new RingView(svc);
        ring.setVisibility(View.GONE);
        faceBox.addView(ring, new FrameLayout.LayoutParams(dp(74), dp(74), Gravity.CENTER));
        faceBox.addView(face, new FrameLayout.LayoutParams(dp(60), dp(60), Gravity.CENTER));
        // Birdie's working ring: drawn on the same square as the working pose, over it, turning while a task runs
        starRing = new ImageView(svc);
        starRing.setImageResource(R.drawable.maya_working_ring);
        starRing.setScaleType(ImageView.ScaleType.FIT_CENTER);
        starRing.setElevation(dp(6)); // over the face (elevation 5)
        starRing.setOutlineProvider(null);
        starRing.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        starRing.setClickable(false);
        starRing.setFocusable(false);
        starRing.setVisibility(View.GONE);
        faceBox.addView(starRing, new FrameLayout.LayoutParams(dp(60), dp(60), Gravity.CENTER));
        faceWatch.removeCallbacks(listenCheck);
        faceWatch.postDelayed(listenCheck, 500);
        holdRing = new HoldRing(svc);
        faceBox.addView(holdRing, new FrameLayout.LayoutParams(dp(74), dp(74), Gravity.CENTER));
        // 4. screen readers: "double-tap and hold for actions"
        face.setContentDescription(svc.getString(R.string.bubble_face_description));
        face.setLongClickable(true);
        face.setOnLongClickListener(v -> { // TalkBack's double-tap-and-hold (touches go to DragListener)
            openMenu();
            return true;
        });
        face.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.addAction(new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                        android.view.accessibility.AccessibilityNodeInfo.ACTION_LONG_CLICK, svc.getString(R.string.bubble_show_actions)));
            }
        });
        LinearLayout column = new LinearLayout(svc);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        column.setClipChildren(false);
        column.addView(faceBox, new LinearLayout.LayoutParams(dp(74), dp(74)));
        // Stop, Add instruction, Stop voice… are in the hold menu (RadialMenu), not chips under the bubble
        bubbleFrame.addView(column);

        badge = new TextView(svc);
        badge.setBackground(circle(0xFF34C17B, 0xFFFFF8F1, 2));
        badge.setVisibility(View.GONE);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(dp(14), dp(14), Gravity.TOP | Gravity.END);
        bubbleFrame.addView(badge, blp);
        collapsed.addView(bubbleFrame);

        pill = new TextView(svc);
        pill.setTextDirection(Ui.contentTextDirection(svc)); // (not the anchor's RTL layout: ".1,200 = 25 × 48" bug)
        pill.setTextColor(st.text);
        st.size(pill, uiCtx(), 13f);
        pill.setTypeface(st.sans(svc, 500));
        pill.setMaxWidth(dp(250));
        pill.setMaxLines(2); // status lines are often longer than one line
        pill.setLineSpacing(0, 1.05f);
        pill.setEllipsize(TextUtils.TruncateAt.END);
        pill.setPaddingRelative(dp(12), dp(8), dp(12), dp(8));
        pill.setBackground(rounded(st.bg, 18, st.accent, 1));
        pill.setVisibility(View.GONE);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        plp.gravity = Gravity.TOP;
        plp.topMargin = dp(22); // level with the face's centre, not the stop button below it
        plp.setMarginStart(dp(6));
        plp.setMarginEnd(dp(6));
        collapsed.addView(pill, plp);
        // the browser's thumbnail, in its own window under the pill (see updateThumb), follows the pill's size
        pill.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (b - t != ob - ot || r - l != or - ol) updateThumb();
        });
        pill.setOnClickListener(v -> { // paused, the pill is the Resume button
            if (pendingConfirm == null && hub.openPendingRunChat(svc, true)) return;
            if (svc.paused() && pendingConfirm == null) {
                svc.resume();
                CodexLive.resumedByTap();
            } else {
                selectStatusChat();
                expand();
            }
        });

        face.setOnTouchListener(new DragListener());
    }

    private void buildPanel() {
        panel = new CardViews.Panel(svc, () -> Math.max(1, usable().height() - dp(16) - root.getPaddingBottom()));
        panel.setPaddingRelative(dp(12), dp(10), dp(12), dp(12));
        panel.setBackground(rounded(st.bg, 24, st.outline, 1));
        panel.setElevation(dp(10));

        // header like the chat screen: the chat's title (tap: all chats) and agent · model, then plain icons
        LinearLayout top = new LinearLayout(svc);
        top.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = new LinearLayout(svc);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPaddingRelative(dp(4), dp(2), dp(4), dp(2));
        titles.setOnClickListener(v -> toggleSessionList());
        header = MayaLook.heading(uiCtx(), st.look, "Maya", 19f);
        header.setSingleLine(true);
        header.setEllipsize(TextUtils.TruncateAt.END);
        header.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ms_expand_more, 0);
        header.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(st.muted));
        header.setCompoundDrawablePadding(dp(2));
        titles.addView(header, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        // agent · model · effort, as a chip like the chat screen's: tap to change the model or effort. Under the title,
        // the Linux tools chip, on or off, as there
        LinearLayout chips = new LinearLayout(svc);
        chips.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout chip = st.chip(svc, "");
        subtitle = (TextView) chip.getChildAt(0);
        chip.setOnClickListener(v -> showModelPicker());
        modelChip = chip; // (it sits in the message box, by the buttons, as on the chat screen)
        LinearLayout tag = st.linuxChip(svc);
        // a tap turns them off at once, as there; turning them on is the chat screen's sheet, which says what that allows
        tag.setOnClickListener(v -> {
            Sessions.Session ses = sessions.current;
            if (ses.dev) hub.setDev(ses, false);
            else openChatSheet("linux");
        });
        tag.setVisibility(View.GONE);
        linuxTag = tag;
        LinearLayout.LayoutParams ltp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        chips.addView(tag, ltp);
        // background mode at a glance, as on the chat screen: green connected, red not; a tap connects or opens its sheet
        LinearLayout bg = new LinearLayout(svc);
        bg.setGravity(Gravity.CENTER_VERTICAL);
        bg.setPaddingRelative(dp(7), dp(3), dp(7), dp(3));
        bg.addView(Ui.dot(svc, st.muted, 7));
        LinearLayout.LayoutParams bip = new LinearLayout.LayoutParams(dp(14), dp(14));
        bip.setMarginStart(dp(4));
        bg.addView(Ui.icon(svc, R.drawable.ms_layers, st.muted, 14), bip);
        bg.setOnClickListener(v -> backgroundChipTapped());
        bg.setVisibility(View.GONE);
        bgChip = bg;
        LinearLayout.LayoutParams bcp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bcp.setMarginStart(dp(6));
        chips.addView(bg, bcp);
        LinearLayout.LayoutParams chp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        chp.topMargin = dp(3);
        titles.addView(chips, chp);
        top.addView(titles, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        // reading replies aloud, on or off, as the chat screen's speaker button; off also stops what is being read
        // (issue #97)
        speakerIcon = toolIcon(R.drawable.ms_volume_off, svc.getString(R.string.chat_read_aloud), st.muted, v -> {
            if (CodexLive.on()) {
                boolean on = !CodexLive.liveSound(svc);
                CodexLive.setLiveSound(svc, on);
                Toast.makeText(svc, on ? R.string.live_sound_on : R.string.live_sound_off, Toast.LENGTH_SHORT).show();
            } else {
                boolean on = !SpokenAsk.aloud(svc, sessions.current);
                Prefs.setSpeakReplies(svc, on);
                if (!on) {
                    if (sessions.current != null) sessions.current.spokenAsk = false;
                    Voice.stopSpeaking();
                }
                Toast.makeText(svc, on ? R.string.chat_read_aloud_on : R.string.chat_read_aloud_off, Toast.LENGTH_SHORT).show();
            }
            updateHeader();
        });
        // long-press: which voice reads (the phone's engine, ChatGPT or ElevenLabs), on the Voice settings it lives on
        speakerIcon.setOnLongClickListener(v -> {
            collapse(); // (the panel would stay over the settings)
            svc.startActivity(new android.content.Intent(svc, SetupActivity.class)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("page", "voice"));
            return true;
        });
        top.addView(speakerIcon);
        top.addView(toolIcon(R.drawable.ms_add, svc.getString(R.string.bubble_new_chat), st.muted, v -> showNewChat(false)));
        top.getChildAt(top.getChildCount() - 1).setOnLongClickListener(v -> {
            showNewChat(true);
            return true;
        });
        expandIcon = toolIcon(R.drawable.ms_open_in_full, svc.getString(R.string.bubble_open_in_app), st.muted, v -> openInApp(false));
        top.addView(expandIcon);
        closeIcon = toolIcon(R.drawable.ms_close, svc.getString(R.string.bubble_close), st.muted, v -> ownerCollapse());
        top.addView(closeIcon);
        panel.addView(top, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        View line = new View(svc);
        line.setBackgroundColor(st.line);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        llp.topMargin = dp(8);
        llp.leftMargin = llp.rightMargin = -dp(12);
        panel.addView(line, llp);
        panel.setHeader(top, line);
        // how this chat asks before the agent's actions, as on the chat screen; changed there (the user's own choice,
        // made on a sheet), so a tap opens the chat with that sheet
        approvals = st.approvalsLine(svc);
        approvals.setOnClickListener(v -> openChatSheet("approvals"));
        LinearLayout.LayoutParams apl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        apl.leftMargin = apl.rightMargin = -dp(12);
        panel.addView(approvals, apl);

        // running strip, as the chat screen's line (WorkLine): what goes on and for how long, and Stop (Stop all for a
        // team; Auto's Next when it applies); a tap opens the chat in the app, where the line shows the command or the
        // members at work
        strip = new LinearLayout(svc);
        strip.setGravity(Gravity.CENTER_VERTICAL);
        strip.setPaddingRelative(dp(12), dp(6), dp(6), dp(6));
        strip.setBackground(rounded(st.card, 12, 0, 0));
        android.widget.ProgressBar spinner = Ui.spinner(svc, 16);
        spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(st.accent));
        strip.addView(spinner);
        stripText = st.text(uiCtx(), "", 13f, 400, st.text);
        stripText.setMaxLines(2); // (the engine's progress: how far, the time left and the speed)
        stripText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        stripText.setFontFeatureSettings("tnum");
        stripText.setPaddingRelative(dp(10), 0, dp(8), 0);
        strip.addView(stripText, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        strip.setOnClickListener(v -> openInApp(false));
        // Auto: an agent waiting long for its model's answer can be skipped (WorkLine.showsNext)
        nextBtn = stripPill(svc.getString(R.string.auto_skip), st.accentText, st.accentSoft);
        nextBtn.setContentDescription(svc.getString(R.string.auto_skip_desc));
        nextBtn.setVisibility(View.GONE);
        nextBtn.setOnClickListener(v -> {
            nextBtn.setVisibility(View.GONE);
            hub.skip(sessions.current);
        });
        LinearLayout.LayoutParams nbp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34));
        nbp.setMarginEnd(dp(6));
        strip.addView(nextBtn, nbp);
        stopBtn = stripPill(svc.getString(R.string.chat_stop), st.err, st.errSoft);
        stopBtn.setOnClickListener(v -> stop());
        strip.addView(stopBtn, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)));
        strip.setVisibility(View.GONE);
        LinearLayout.LayoutParams stp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        stp.topMargin = dp(8);
        panel.addView(strip, stp);
        // while a model on this phone loads, reads or writes for this chat: the engine's card, as on the chat screen,
        // in the strip's place (its fold is the chat's, here and there)
        engineCard = new EngineUi.ChatCard(svc, this::stop, () -> {
            EngineUi.toggle(sessions.current.id);
            engineCard.fold(EngineUi.folded(sessions.current.id));
            paintStrip();
        });
        engineCard.view.setBackground(rounded(st.card, 12, 0, 0));
        engineCard.view.setVisibility(View.GONE);
        LinearLayout.LayoutParams ecp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        ecp.topMargin = dp(8);
        panel.addView(engineCard.view, ecp);

        // Tapping the conversation hides the keyboard, messages included: they take the touch themselves (a
        // listener on the scroll view only saw taps between them), so it's checked before they get it.
        scroll = new ScrollView(svc) {
            @Override
            public boolean dispatchTouchEvent(MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN && keyboardVisible()) hideKeyboard();
                return super.dispatchTouchEvent(e);
            }
        };
        messages = new LinearLayout(svc);
        messages.setOrientation(LinearLayout.VERTICAL);
        messages.setPaddingRelative(0, dp(8), 0, dp(8));
        scroll.addView(messages);
        // the user scrolled up to read: new messages don't pull the chat down meanwhile (issue #73). At the end, it
        // stays there as the chat grows, once laid out (a post before the layout fell short of a long reply)
        scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> {
            boolean was = pinned;
            pinned = y + scroll.getHeight() >= messages.getHeight() - dp(160);
            // back at the end: what piled up while the user read goes now (kept meanwhile, so the text stayed put)
            if (pinned && !was && messages.getChildCount() > Sessions.PAGE) scroll.post(this::scrollToEnd);
        });
        final int[] endSeen = new int[2]; // {children, the last one's height} at the last layout
        messages.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int n = messages.getChildCount(), last = n > 0 ? messages.getChildAt(n - 1).getHeight() : 0;
            boolean grewAtEnd = n != endSeen[0] || last != endSeen[1]; // (not a step or a card opened further up)
            endSeen[0] = n;
            endSeen[1] = last;
            if (pinned && grewAtEnd && b - t != ob - ot) scroll.scrollTo(0, b - t);
        });
        helpersList = new LinearLayout(svc);
        helpersList.setOrientation(LinearLayout.VERTICAL);
        helpersList.setBackground(st.rounded(svc, st.card, 12));
        helpersList.setPaddingRelative(dp(10), dp(4), dp(8), dp(4));
        helpersList.setVisibility(View.GONE);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(8);
        panel.addView(helpersList, hlp);
        scrollFrame = Ui.withJumpToEnd(svc, scroll, this::scrollToEnd);
        panel.addView(scrollFrame, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        listScroll = new ScrollView(svc);
        sessionList = new LinearLayout(svc);
        sessionList.setOrientation(LinearLayout.VERTICAL);
        sessionList.setPaddingRelative(0, dp(8), 0, dp(8));
        listScroll.addView(sessionList);
        listScroll.setVisibility(View.GONE);
        panel.addView(listScroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        confirmCard = new LinearLayout(svc);
        confirmCard.setOrientation(LinearLayout.VERTICAL);
        confirmCard.setPaddingRelative(dp(12), dp(10), dp(12), dp(10));
        confirmCard.setBackground(rounded(st.card, 18, Theme.withAlpha(st.accent, 0x73), 1));
        cardShell = new CardViews.Shell(uiCtx(), st, () -> panel.cardInnerCap());
        confirmCard.addView(cardShell.view, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout cardBody = cardShell.body;
        confirmLabel = new TextView(svc);
        confirmLabel.setText(R.string.card_label_approval);
        confirmLabel.setLetterSpacing(0.06f);
        st.size(confirmLabel, uiCtx(), 12f);
        confirmLabel.setTextColor(st.accentText);
        confirmLabel.setTypeface(st.sans(svc, 600));
        // a card on its own has no header with the panel's X: its own one hides the panel, the card waits in the pill
        LinearLayout labelRow = new LinearLayout(svc);
        labelRow.setGravity(Gravity.CENTER_VERTICAL);
        labelRow.addView(confirmLabel, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        cardHide = toolIcon(R.drawable.ms_close, svc.getString(R.string.bubble_close), st.muted, v -> ownerCollapse());
        cardHide.setVisibility(View.GONE);
        labelRow.addView(cardHide, new LinearLayout.LayoutParams(dp(36), dp(36)));
        cardBody.addView(labelRow, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        confirmText = new TextView(svc);
        st.field(confirmText, uiCtx(), 14f, 400, st.text, st.text2);
        confirmText.setPaddingRelative(0, dp(6), 0, dp(10));
        cardBody.addView(confirmText, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        // a question's answers, packed once on card build (two short choices side by side, order kept)
        cardChoices = new CardViews.Choices(uiCtx(), dp(6), dp(6), false);
        cardChoices.view.setVisibility(View.GONE);
        cardBody.addView(cardChoices.view, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        // unmatched spoken words on a question card: shown with Use this / Say it again while options stay
        heardRow = new LinearLayout(svc);
        heardRow.setOrientation(LinearLayout.VERTICAL);
        heardRow.setPaddingRelative(dp(10), dp(8), dp(10), dp(8));
        heardRow.setBackground(rounded(st.card2, 14, Theme.withAlpha(st.accent, 0x40), 1));
        heardLabel = new TextView(svc);
        st.field(heardLabel, uiCtx(), 14f, 400, st.text, st.text2);
        heardLabel.setPaddingRelative(0, 0, 0, dp(6));
        heardRow.addView(heardLabel, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout heardBtns = new FitRow(svc, dp(8));
        Button useHeardBtn = actionButton(svc.getString(R.string.card_use_this), st.accent);
        useHeardBtn.setTextColor(st.onAccent);
        useHeardBtn.setOnClickListener(v -> useHeard(shownCard == null ? null : shownCard.id));
        Button sayAgainBtn = actionButton(svc.getString(R.string.card_say_again), st.card);
        sayAgainBtn.setTextColor(st.text);
        sayAgainBtn.setOnClickListener(v -> sayAgain(shownCard == null ? null : shownCard.id));
        heardBtns.addView(useHeardBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        LinearLayout.LayoutParams againLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        againLp.setMarginStart(dp(8));
        heardBtns.addView(sayAgainBtn, againLp);
        heardRow.addView(heardBtns, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        heardRow.setVisibility(View.GONE);
        LinearLayout.LayoutParams heardLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        heardLp.topMargin = dp(8);
        cardBody.addView(heardRow, heardLp);
        // a notification rule's countdown: the card approves itself when it runs out; a tap stops it
        countdownRow = new LinearLayout(svc);
        countdownRow.setOrientation(LinearLayout.VERTICAL);
        countdownRow.setPaddingRelative(0, 0, 0, dp(10));
        countdownBar = new android.widget.ProgressBar(svc, null, android.R.attr.progressBarStyleHorizontal);
        countdownBar.setMax(1000);
        countdownBar.setProgressTintList(android.content.res.ColorStateList.valueOf(st.accent));
        countdownBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(st.card2));
        countdownRow.addView(countdownBar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(6)));
        countdownText = new TextView(svc);
        countdownText.setTextColor(st.muted);
        st.size(countdownText, uiCtx(), 12f);
        countdownText.setTypeface(st.sans(svc, 500));
        countdownText.setPaddingRelative(0, dp(6), 0, 0);
        countdownRow.addView(countdownText);
        countdownRow.setOnClickListener(v -> stopCountdown());
        countdownRow.setVisibility(View.GONE);
        cardBody.addView(countdownRow, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout row = new FitRow(svc, dp(8)); // (stacked when the buttons don't fit: issue #69)
        confirmRow = row;
        row.setGravity(Gravity.END);
        Button deny = actionButton(svc.getString(R.string.card_deny), st.errSoft);
        confirmDeny = deny;
        deny.setTextColor(st.err);
        deny.setOnClickListener(v -> answerConfirm(shownCard == null ? null : shownCard.id, false, CardAnswer.Origin.TAP));
        // Change: the user types or says what to change, and the agent gets that back instead of a yes/no
        Button change = actionButton(svc.getString(R.string.card_change), st.card);
        confirmChange = change;
        change.setTextColor(st.text);
        change.setOnClickListener(v -> startChange());
        Button approve = actionButton(svc.getString(R.string.card_approve), st.accent);
        confirmApprove = approve;
        approve.setTextColor(st.onAccent);
        approve.setOnClickListener(v -> answerConfirm(shownCard == null ? null : shownCard.id, true, CardAnswer.Origin.TAP));
        // the three share the card's width, as on the chat screen (right-aligned, they left a gap on the left)
        row.addView(deny, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        // a question's "Type my own answer" shares the bottom row with Skip, after it as on the chat screen, so it
        // takes no row of its own
        confirmOwn = optionButton(svc.getString(R.string.chat_type_own_answer), true, v -> startChange());
        LinearLayout.LayoutParams ownLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 2);
        ownLp.setMarginStart(dp(8));
        confirmOwn.setBackground(rounded(st.card2, 16, Theme.withAlpha(st.accent, 0x40), 1));
        confirmOwn.setVisibility(View.GONE);
        row.addView(confirmOwn, ownLp);
        LinearLayout.LayoutParams changeLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        changeLp.setMarginStart(dp(8));
        row.addView(change, changeLp);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        alp.setMarginStart(dp(8));
        row.addView(approve, alp);
        cardBody.addView(row, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        confirmCard.setVisibility(View.GONE);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.bottomMargin = dp(8);
        panel.addView(confirmCard, clp);
        // under it, as on the chat screen: what the chat's state shows over the message box (ChatCards)
        // (it scrolls: a third of the panel at most, less when the card or composer needs the room)
        stateBox = new LinearLayout(svc);
        stateBox.setOrientation(LinearLayout.VERTICAL);
        stateKey = null;
        stateScroll = new ScrollView(svc) {
            @Override
            protected void onMeasure(int w, int h) {
                if (MeasureSpec.getMode(h) == MeasureSpec.AT_MOST) {
                    h = MeasureSpec.makeMeasureSpec(Math.max(1, MeasureSpec.getSize(h) / 3), MeasureSpec.AT_MOST);
                }
                super.onMeasure(w, h);
            }
        };
        stateScroll.addView(stateBox, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));
        stateScroll.setVisibility(View.GONE);
        panel.addView(stateScroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        panel.setCard(confirmCard, () -> cardShell);
        panel.addState(stateScroll, true);
        panel.addState(helpersList, false);
        panel.addState(approvals, false);
        panel.addState(engineCard.view, false);
        panel.addState(strip, false);

        // composer: one pill with the text field, a mic and a round send button (like the chat screen)
        // the message box, as on the chat screen: the text on top, and under it a bar with attach, the model chip, paste,
        // live voice, the mic and send
        LinearLayout box = new LinearLayout(svc);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPaddingRelative(dp(4), dp(4), dp(4), dp(4));
        box.setBackground(rounded(st.card, 26, st.outline, 1));
        LinearLayout inputRow = new LinearLayout(svc);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        // attachments are picked in the app (camera, gallery, files), with this chat and draft open
        android.widget.ImageButton attach = Ui.iconButton(svc, R.drawable.ms_attach_file, svc.getString(R.string.bubble_attach), st.muted);
        attach.setOnClickListener(v -> openInApp(true));
        FrameLayout chipBox = new FrameLayout(svc);
        chipBox.addView(modelChip, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL | Gravity.START));
        LinearLayout.LayoutParams cbp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        cbp.setMarginStart(dp(2));
        cbp.setMarginEnd(dp(6));
        // While the mic is held, "‹ Slide to cancel" shows here, by the thumb
        heldBox = chipBox;
        inputRow.addView(chipBox, cbp);
        inputRow.addView(attach, new LinearLayout.LayoutParams(dp(40), dp(40))); // Right of the chip
        attachButton = attach;
        ManualMic.animateRow(inputRow); // (Send comes and goes smoothly)
        RichEditText field = new RichEditText(svc);
        st.caret(field);
        field.onImages(this::pasteImages); // from the keyboard's clipboard, say (issue #6)
        input = field;
        input.setHint(svc.getString(R.string.chat_input_hint, "Maya")); // (the chat's, once it is loaded: paintHint)
        st.field(input, uiCtx(), 15f, 400, st.text, st.text2);
        input.setMaxLines(4);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_AUTO_CORRECT);
        // (never the keyboard's own full-screen text box, which some keyboards open in landscape over the whole panel)
        input.setImeOptions(EditorInfo.IME_ACTION_SEND | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        input.setPaddingRelative(dp(12), dp(10), dp(12), dp(4));
        input.setBackground(null);
        input.setOnFocusChangeListener((v, has) -> {
            refit();
            updatePaste();
        });
        input.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) CodexLive.stopSpeech();
            if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN && !changing) cardFold.ownerInteracted();
            return false;
        });
        // a quoted reply waits above the text, in a box of its own, until sent or taken away (as on the chat screen)
        quoting = new Ui.Quoting(svc, st);
        LinearLayout.LayoutParams qbp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        qbp.setMargins(dp(8), dp(6), dp(6), 0);
        box.addView(quoting.view, qbp);
        box.addView(input, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        // Android shows no Copy/Paste menu in an overlay window: a Paste button shows while something is copied
        paste = Ui.iconButton(svc, R.drawable.ms_content_paste, svc.getString(R.string.bubble_paste), st.muted);
        paste.setOnClickListener(v -> pasteClip());
        paste.setVisibility(View.GONE);
        inputRow.addView(paste, new LinearLayout.LayoutParams(dp(40), dp(40)));
        // holding the field would select a word with handles, which misbehave over the keyboard in an overlay
        input.setLongClickable(false);
        // live voice (Codex chats, see CodexLive): shown by paintLive for the chat on screen
        live = Ui.iconButton(svc, R.drawable.ms_graphic_eq, svc.getString(R.string.live_option), st.muted);
        live.setOnClickListener(v -> startLive());
        live.setVisibility(View.GONE);
        inputRow.addView(live, new LinearLayout.LayoutParams(dp(40), dp(40)));
        // The language the mic listens for, beside it (a tap: the next one), with two or more
        langChip = st.monoText(svc, "", 10f, st.muted);
        langChip.setGravity(Gravity.CENTER);
        langChip.setPaddingRelative(dp(4), 0, dp(2), 0);
        langChip.setMinWidth(dp(40)); // (as wide as the row's other buttons, for the finger)
        langChip.setBackgroundResource(Ui.ripple(svc, true));
        langChip.setOnClickListener(v -> nextLanguage());
        LinearLayout.LayoutParams lcp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40));
        inputRow.addView(langChip, lcp);
        paintLang();
        mic = new ImageButton(svc);
        mic.setImageResource(R.drawable.ms_mic_fill); // Filled, as on WhatsApp
        mic.setContentDescription(svc.getString(R.string.bubble_talk));
        mic.setScaleType(ImageView.ScaleType.CENTER);
        mic.setOnClickListener(v -> manualMic.tap()); // By hand, like WhatsApp's (ManualMic)
        manualMic.attach(mic);
        LinearLayout.LayoutParams mcp = new LinearLayout.LayoutParams(dp(46), dp(46)); // a little bigger than Send
        mcp.setMarginEnd(dp(4));
        inputRow.addView(mic, mcp);
        mic.setBackground(ManualMic.idleCircle(st)); // idle look; micIdle() needs the current chat, which isn't loaded yet
        mic.setImageTintList(android.content.res.ColorStateList.valueOf(ManualMic.symbol(st)));
        final ImageButton send = new ImageButton(svc);
        sendButton = send;
        send.setImageResource(R.drawable.ms_arrow_upward);
        send.setContentDescription(svc.getString(R.string.bubble_send));
        send.setScaleType(ImageView.ScaleType.CENTER);
        send.setOnClickListener(v -> send());
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(46), dp(46)); // (in the mic's place, as big)
        slp.setMarginEnd(dp(4));
        inputRow.addView(send, slp);
        Runnable paintSend = () -> {
            boolean has = input.getText().toString().trim().length() > 0 && !manualMic.active(); // (recording: no Send)
            send.setBackground(circle(has ? st.accent : st.card2, 0, 0));
            send.setImageTintList(android.content.res.ColorStateList.valueOf(has ? ManualMic.symbol(st) : st.muted));
            // With nothing written, only the mic; with something, Send beside it, and the mic stays (a dictation goes
            // after the text). Recording, Send keeps its place unseen: nothing moves under the thumb
            send.setVisibility(has ? View.VISIBLE : manualMic.active() && send.getVisibility() != View.GONE ? View.INVISIBLE : View.GONE);
            if (!manualMic.active()) {
                mic.setVisibility(View.VISIBLE);
                langChip.setVisibility(Prefs.voiceLangs(svc).split(",").length > 1 ? View.VISIBLE : View.GONE);
            }
        };
        paintSend.run();
        paintSendNow = paintSend;
        composerRow = inputRow;
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence x, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence x, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(android.text.Editable e) {
                // the person's own typing (not Maya's restored draft, dictated words or dots)
                if (!settingInput && !manualMic.mayaWriting()) CodexLive.stopSpeech();
                if (!settingInput && !manualMic.mayaWriting() && !changing && !e.toString().trim().isEmpty()) cardFold.ownerInteracted();
                if (!settingInput && !inCardAnswerMode() && sessions != null && sessions.current != null) {
                    ChatActivity.saveKeptDraft(sessions.current.id, e.toString());
                }
                showUnsent(); // (another chat's box shown, or words set aside)
                paintSend.run();
            }
        });
        unsentLine = new UnsentLine(svc, st.muted, st.accentText, this::resumeUnsent, () -> {
            if (sessions.current != null) UnsentLine.drop(svc, sessions.current.id);
            showUnsent();
        });
        box.addView(unsentLine, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        box.addView(inputRow, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        panel.addView(box, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        composer = box;
        panel.setComposer(composer, input);
        voiceBar = new VoiceBar(svc, new VoiceBar.Actions() {
            @Override
            public void cancel() {
                if (manualMic.active()) manualMic.trash();
                else Voice.stopListening();
            }

            @Override
            public void send() {
                if (manualMic.active()) manualMic.send();
                else Voice.finishListening();
            }

            @Override
            public void stop() {
                if (manualMic.active()) manualMic.stop();
                else Voice.interruptListening(); // (its listener keeps the words as a draft)
            }
        }, st);
        voiceBar.setVisibility(View.GONE);
        voiceBar.useHintIn(heldBox);
        voiceBar.useComposer(box);
        // Above the composer, so while the mic is held its lock shows over it
        panel.addView(voiceBar, panel.indexOfChild(box), new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        liveBar = new VoiceBar(svc, new VoiceBar.Actions() {
            @Override
            public void cancel() {
                CodexLive.end(null);
            }

            @Override
            public void send() {
            }

            @Override
            public void stop() {
            }
        }, true, st);
        liveBar.setVisibility(View.GONE);
        panel.addView(liveBar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        if (liveUi != null) CodexLive.removeUi(liveUi);
        liveUi = new CodexLive.Ui() {
            @Override
            public void onLevel(float level) {
                if (CodexLive.on(sessions.current)) liveBar.level(level);
            }

            @Override
            public void onLine(String text) {
                if (CodexLive.on(sessions.current)) liveBar.setHeard(text);
            }

            @Override
            public void onStatus(String status) {
                if (CodexLive.on(sessions.current)) {
                    liveBar.setLiveStatus(status);
                    paintSpeakerIcon();
                } else paintLive(); // ended: the composer comes back at once
            }
        };
        CodexLive.addUi(liveUi);
    }

    private LinearLayout composer;
    private VoiceBar voiceBar;
    /** Live voice: the button in the composer, and the bar in its place during a call in the chat on screen. */
    private ImageButton live;
    private VoiceBar liveBar;
    /** A live voice call was on when the bubble last decided whether it shows. */
    private boolean liveUp;

    /** The live button for Codex chats, and the live bar instead of the composer while this chat has the call. */
    private void paintLive() {
        if (root != null && CodexLive.on() != liveUp) applyEnabled(); // a call began or ended: the bubble stays up for it (see there)
        if (liveBar == null) return;
        Sessions.Session ses = sessions.current;
        live.setVisibility(CodexLive.available(svc, ses) && !manualMic.active() ? View.VISIBLE : View.GONE); // (not while the mic records)
        boolean on = CodexLive.on(ses) && !showingList;
        boolean shown = liveBar.getVisibility() == View.VISIBLE;
        paintSpeakerIcon();
        if (on) {
            if (!shown) {
                if (voiceBar.getVisibility() == View.VISIBLE) Voice.stopListening();
                liveBar.begin(null);
                hideKeyboard();
            }
            liveBar.setLiveStatus(CodexLive.statusText());
            liveBar.since(System.currentTimeMillis() - (android.os.SystemClock.elapsedRealtime() - CodexLive.started()));
            liveBar.setVisibility(View.VISIBLE);
            voiceBar.setVisibility(View.GONE);
            composer.setVisibility(View.GONE);
        } else if (shown) {
            liveBar.setVisibility(View.GONE);
            composer.setVisibility(showingList ? View.GONE : View.VISIBLE);
        }
    }

    /** The live button: talk with this chat out loud, on its own screen (the microphone needs a visible screen). */
    private void startLive() {
        CodexLive.stopSpeech(); // starting live voice's microphone stops speech at once
        String err = CodexLive.openAndStart(svc, sessions.current);
        if (err != null) toast(err);
        else collapse();
    }

    private void showVoiceBar(boolean on) {
        if (on) voiceBar.begin(null);
        voiceBar.setVisibility(on ? View.VISIBLE : View.GONE);
        composer.setVisibility(on ? View.GONE : View.VISIBLE);
    }

    private void applyCollapsedParams() {
        Rect screen = screen();
        int[] pos = Prefs.bubblePos(svc);
        boolean right = pos[0] != 0;
        lp.width = WindowManager.LayoutParams.WRAP_CONTENT;
        lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
        // Anchor to the nearest edge so the status pill grows toward the middle of the screen.
        lp.gravity = Gravity.TOP | (right ? Gravity.END : Gravity.START);
        collapsed.setLayoutDirection(right ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        lp.x = dp(6);
        lp.y = Math.max(dp(40), Math.min(pos[1], screen.height() - dp(120)));
        lp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                | (passThrough ? WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE : 0);
    }

    /** Called when windows change; keeps the expanded panel above the on-screen keyboard. */
    /**
     * Keep the panel above the keyboard frame by frame: the window gets the keyboard's height as it
     * slides (insets animation), so the panel shrinks with it instead of jumping afterwards.
     */
    private void followKeyboard() {
        root.setWindowInsetsAnimationCallback(new android.view.WindowInsetsAnimation.Callback(
                android.view.WindowInsetsAnimation.Callback.DISPATCH_MODE_STOP) {
            @Override
            public android.view.WindowInsets onProgress(android.view.WindowInsets insets,
                                                         java.util.List<android.view.WindowInsetsAnimation> running) {
                applyIme(insets);
                return insets;
            }
        });
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            applyIme(insets);
            syncConfiguration(null);
            return insets;
        });
    }

    /** The keyboard's height as the window last reported it (0: hidden, or not reported). */
    private int insetIme;
    /**
     * How much the keyboard covered the panel when it was last up, per orientation and panel size (0: not seen yet),
     * and until when (uptimeMillis) that much room stays for a keyboard the panel just asked for (issue #7).
     */
    private final int[] lastKeyboard = new int[4];
    private long keyboardDue;
    private final Runnable keyboardLate = this::fitKeyboard;

    private int keyboardSlot() {
        Rect sc = screen();
        return (sc.width() > sc.height() ? 2 : 0) + ("compact".equals(Prefs.panelSize(svc)) ? 1 : 0);
    }

    private void applyIme(android.view.WindowInsets insets) {
        insetIme = insets.getInsets(android.view.WindowInsets.Type.ime()).bottom;
        fitKeyboard();
    }

    /**
     * Where the accessibility service sees the keyboard's top (0: no keyboard), and its bottom. Only a keyboard along
     * the bottom of the screen covers the panel: the floating bar a keyboard app shows beside a physical keyboard, or
     * a floating keyboard, sits elsewhere, and room made for it from its top squeezed the panel to nothing (issue #88).
     */
    void onKeyboardTop(int top, int bottom) {
        boolean floating = top > 0 && bottom < usable().bottom - dp(48); // (above a taskbar or a tall navigation bar: still along the bottom)
        if (floating) top = 0;
        if (top == imeTop && floating == imeFloating) return;
        int prevTop = imeTop;
        imeTop = top;
        imeFloating = floating;
        if (top == 0 && prevTop > 0) {
            keyboardDue = 0;
            root.removeCallbacks(keyboardLate);
        }
        fitKeyboard();
        // focus may still be settling (the panel just opened): check again shortly
        root.removeCallbacks(lateFit);
        if (top > 0) root.postDelayed(lateFit, 350);
    }

    private final Runnable lateFit = this::fitKeyboard;

    private int wmImeBottom() {
        if (imeFloating) return 0;
        try {
            return wm.getCurrentWindowMetrics().getWindowInsets()
                    .getInsets(android.view.WindowInsets.Type.ime()).bottom;
        } catch (Exception ignored) {
            return 0;
        }
    }

    /**
     * How many pixels of the expanded bubble's root window are covered by a bottom keyboard, or 0 when closed or
     * when the bubble window does not have focus (so another app's keyboard never shrinks Maya's panel).
     * Does not require {@code input.hasFocus()}: view focus inside the bubble may move to a header or card while the
     * keyboard is still up.
     */
    static int keyboardOverlap(int insetIme, int imeTop, int wmImeBottom,
                               int screenBottom, int rootBottom, boolean windowFocused) {
        if (!windowFocused) return 0;
        int top = imeTop > 0 ? imeTop : (wmImeBottom > 0 ? screenBottom - wmImeBottom : 0);
        int overlap = top > 0 ? Math.max(0, rootBottom - top) : 0;
        return Math.max(Math.max(0, insetIme), overlap);
    }

    /** Bottom padding for the open bubble: keyboard overlap plus a small gap, keeping at least minKeep visible. */
    static int keyboardPadding(int kb, int gap, int availHeight, int minKeep) {
        if (kb <= 0) return 0;
        int pad = kb + Math.max(0, gap);
        if (availHeight > 0) {
            int keep = Math.min(availHeight, Math.max(0, minKeep));
            if (pad > availHeight - keep) pad = Math.max(0, availHeight - keep);
        }
        return pad;
    }

    /**
     * Keep the card and composer above any bottom keyboard: pad the open panel by the keyboard's overlap with the
     * bubble window. Window insets can stay 0 on an accessibility overlay with SOFT_INPUT_ADJUST_NOTHING, so the
     * IME window bounds and WindowMetrics IME insets count too whenever the bubble window itself has focus.
     */
    private void fitKeyboard() {
        if (!expanded || passThrough) return;
        int[] loc = new int[2];
        root.getLocationOnScreen(loc);
        Rect sc = screen();
        Rect us = usable();
        int rootBottom = root.getHeight() > 0 ? loc[1] + root.getHeight() : us.bottom - dp(8);
        int wmIme = wmImeBottom();
        int kb = keyboardOverlap(insetIme, imeTop, wmIme, sc.bottom, rootBottom, root.hasWindowFocus());
        int slot = keyboardSlot();
        if (imeTop > 0 || wmIme > 0) {
            // real keyboard height is known: drop the pre-reserved timer so the bubble never jumps mid-typing
            keyboardDue = 0;
            root.removeCallbacks(keyboardLate);
        }
        if (SystemClock.uptimeMillis() < keyboardDue) kb = Math.max(kb, lastKeyboard[slot]); // still on its way
        else if (kb > 0) lastKeyboard[slot] = kb;
        // and never so much that the panel has no room left for the message box and a few lines of the chat: a
        // keyboard that reports more than it covers (a landscape tablet, issue #88) can't hide the panel then
        int availH = !cardOnly && root.getHeight() > 0 ? root.getHeight() : us.height();
        int pad = keyboardPadding(kb, dp(8), availH, dp(120));
        if (headButtons != null) headButtons.setVisibility(pad > 0 ? View.GONE : View.VISIBLE); // room for the chat
        if (root.getPaddingBottom() != pad) {
            root.setPaddingRelative(0, 0, 0, pad);
            followEnd();
        }
        syncKeyboardClosed();
    }

    private void syncKeyboardClosed() {
        boolean now = expanded && keyboardVisible();
        if (CardLayout.restoreChoicesOnKeyboardClose(keyboardWasVisible, now, changing, asking, hasTypedText())) {
            keyboardWasVisible = false;
            endChange();
            return;
        }
        keyboardWasVisible = now;
    }

    /** Maya's text field or window gained or lost focus: check the composer is above the keyboard. */
    private void refit() {
        root.removeCallbacks(lateFit);
        root.postDelayed(lateFit, 350);
    }

    private int expandedPanelWidth() {
        Rect usable = usable();
        android.graphics.Insets edges = wm.getCurrentWindowMetrics().getWindowInsets()
                .getInsets(android.view.WindowInsets.Type.systemGestures());
        boolean compact = "compact".equals(Prefs.panelSize(svc));
        int side = compact ? Math.max(Math.max(edges.left, edges.right) + dp(8), usable.width() / 8) : 0;
        return Math.max(1, usable.width() - 2 * side);
    }

    private int cardChoiceWidthGuess() {
        int panelPad = panel == null ? dp(24) : panel.getPaddingLeft() + panel.getPaddingRight();
        int cardPad = confirmCard == null ? dp(24) : confirmCard.getPaddingLeft() + confirmCard.getPaddingRight();
        return Math.max(1, expandedPanelWidth() - panelPad - cardPad);
    }

    private void applyExpandedParams() {
        // between the status bar and the navigation bar: an accessibility overlay is drawn above the navigation
        // bar, so a panel reaching into it hid Back, Home and Recents with 3-button navigation (issue #1)
        Rect usable = usable();
        // "full" goes edge to edge (Android's own Back swipe still works over it: the system takes it first);
        // "compact" keeps clear of the edges, past the system's gesture areas, for apps with their own side gestures
        // (issue #3)
        lp.width = expandedPanelWidth();
        // full height (in "compact", in portrait, that has Maya's face above the panel and two buttons below it); the
        // keyboard is made room for by padding (fitKeyboard), only when it's for Maya's own text field (not another
        // app's, e.g. while the agent types in Messenger)
        lp.height = cardOnly ? WindowManager.LayoutParams.WRAP_CONTENT : Math.max(dp(220), usable.height() - dp(8) - dp(8));
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.x = 0;
        lp.y = dp(8); // just under the status bar, so no strip of the app behind shows above the panel
        if (cardOnly) { // a card on its own sits at the bottom, where the thumb is and the keyboard comes up under it
            lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            lp.y = screen().bottom - usable.bottom + dp(8);
        }
        lp.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                | (passThrough ? WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE : 0) | dimFlags();
        lp.dimAmount = 0.45f;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) lp.setBlurBehindRadius(dp(16));
        // Maya moves the panel itself (followKeyboard), so the system must not resize the window too
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING;
    }

    /**
     * "compact" in portrait looks like a messenger's chat heads: Maya's face above the panel, Close and Open in the
     * app below it, and the screen behind dimmed. Only the look: the window stays clear of the screen edges, and a
     * touch outside it still reaches the app behind, so side gestures keep working (issue #3).
     */
    private boolean heads() {
        Rect sc = screen();
        return "compact".equals(Prefs.panelSize(svc)) && sc.height() > sc.width();
    }

    /** The open chat heads dim (and, where the phone can, blur) what's behind; never while an agent looks or acts. */
    private int dimFlags() {
        if (!expanded || passThrough || !heads()) return 0;
        int f = WindowManager.LayoutParams.FLAG_DIM_BEHIND;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && wm.isCrossWindowBlurEnabled()) {
            f |= WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
        }
        return f;
    }

    /** The screen behind is dimmed now (an agent's screenshot waits for that to go). */
    boolean dimming() {
        return (lp.flags & WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0;
    }

    /** Puts the panel in the window: on its own, or between Maya's face and the two buttons (heads()). */
    private void placePanel() {
        boolean heads = heads();
        if (panel.getParent() != null) ((android.view.ViewGroup) panel.getParent()).removeView(panel);
        root.removeAllViews();
        expandIcon.setVisibility(heads ? View.GONE : View.VISIBLE);
        closeIcon.setVisibility(heads ? View.GONE : View.VISIBLE);
        headButtons = null;
        if (!heads) {
            // Fresh params: after heads() the panel still carries the column's (height 0, weight 1).
            root.addView(panel, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            return;
        }
        LinearLayout col = new LinearLayout(svc);
        col.setOrientation(LinearLayout.VERTICAL);
        ImageView head = new ImageView(svc);
        Face.set(head, R.drawable.maya_birdie_rest);
        head.setContentDescription(svc.getString(R.string.bubble_close));
        head.setOnClickListener(v -> ownerCollapse());
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(dp(52), dp(52));
        hp.gravity = Gravity.CENTER_HORIZONTAL;
        hp.bottomMargin = dp(10);
        col.addView(head, hp);
        col.addView(panel, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        LinearLayout buttons = new LinearLayout(svc);
        buttons.addView(headButton(svc.getString(R.string.bubble_close), v -> ownerCollapse()));
        buttons.addView(new View(svc), new LinearLayout.LayoutParams(0, 1, 1));
        buttons.addView(headButton(svc.getString(R.string.bubble_open_in_app), v -> openInApp(false)));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        bp.topMargin = dp(12);
        col.addView(buttons, bp);
        headButtons = buttons;
        root.addView(col);
    }

    private Button headButton(String label, View.OnClickListener l) {
        Button b = actionButton(label, st.card2);
        b.setBackground(rounded(st.card2, 24, st.outline, 1));
        b.setPaddingRelative(dp(20), dp(10), dp(20), dp(10));
        b.setOnClickListener(l);
        return b;
    }

    /**
     * Where the system puts the panel's window differs by phone and orientation (in landscape it can start at the
     * top of the screen instead of under the status bar, leaving a gap at the bottom): once it's placed, a full-height
     * panel is made to end just above the navigation bar.
     */
    private void fitPanelHeight() {
        if (fitHeightListener != null) {
            root.getViewTreeObserver().removeOnGlobalLayoutListener(fitHeightListener);
        }
        fitHeightListener = new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                root.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                if (fitHeightListener == this) fitHeightListener = null;
                if (!expanded || cardOnly) return; // a card on its own takes the room it needs
                int[] loc = new int[2];
                root.getLocationOnScreen(loc);
                int h = Math.max(dp(220), usable().bottom - dp(8) - loc[1]);
                if (Math.abs(h - lp.height) <= 1) return;
                lp.height = h;
                try {
                    wm.updateViewLayout(root, lp);
                } catch (Exception ignored) {
                }
            }
        };
        root.getViewTreeObserver().addOnGlobalLayoutListener(fitHeightListener);
    }

    private Context uiCtx() {
        return uiCtx != null ? uiCtx : svc;
    }

    private void refreshUiCtx(android.content.res.Configuration incoming, float fs, int dpi) {
        android.content.res.Configuration base = new android.content.res.Configuration(
                incoming != null ? incoming : svc.getResources().getConfiguration());
        if (fs > 0f) base.fontScale = fs;
        if (dpi > 0) base.densityDpi = dpi;
        try {
            uiCtx = svc.createConfigurationContext(base);
        } catch (Throwable ignored) {
            uiCtx = svc;
        }
    }

    /**
     * Resolves the screen size in pixels immediately on rotation: prefers real display bounds when present, and
     * rotates them to match pendingOrientation whenever WindowMetrics/Display still report the previous axis.
     */
    static int[] resolveScreenSize(int wmW, int wmH, int realW, int realH, int pendingOrientation) {
        int w = realW > 0 && realH > 0 ? realW : wmW;
        int h = realW > 0 && realH > 0 ? realH : wmH;
        if (w <= 0 || h <= 0) return new int[]{Math.max(1, w), Math.max(1, h)};
        if (pendingOrientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE && w < h) {
            return new int[]{h, w};
        }
        if (pendingOrientation == android.content.res.Configuration.ORIENTATION_PORTRAIT && w > h) {
            return new int[]{h, w};
        }
        return new int[]{w, h};
    }

    /**
     * Resolves the usable screen rect (excluding system bars and cutout) immediately on rotation, falling back to
     * safe top/bottom bar padding until WindowMetrics flips to the new axis and delivers the new insets.
     */
    static int[] resolveUsableRect(int wmW, int wmH, int inL, int inT, int inR, int inB,
                                   int realW, int realH, int pendingOrientation, int fallbackInsetPx) {
        int[] sc = resolveScreenSize(wmW, wmH, realW, realH, pendingOrientation);
        int w = sc[0], h = sc[1];
        boolean wmMatchesAxis = wmW > 0 && wmH > 0 && (wmW > wmH) == (w > h);
        if (wmMatchesAxis) {
            int left = Math.max(0, inL);
            int top = Math.max(0, inT);
            int right = Math.max(left + 1, w - Math.max(0, inR));
            int bottom = Math.max(top + 1, h - Math.max(0, inB));
            return new int[]{left, top, right, bottom};
        }
        int pad = Math.max(0, fallbackInsetPx);
        int cap = Math.min(pad, Math.max(0, h / 4));
        int bottom = Math.max(cap + 1, h - cap);
        return new int[]{0, cap, Math.max(1, w), bottom};
    }

    /** Picks the freshest fontScale across incoming Configuration, service resources, and overlay WindowContext. */
    static float resolveFontScale(float applied, float incoming, float svcScale, float winScale) {
        if (incoming > 0f) return incoming;
        if (applied > 0f) {
            if (svcScale > 0f && Float.compare(svcScale, applied) != 0) return svcScale;
            if (winScale > 0f && Float.compare(winScale, applied) != 0) return winScale;
        }
        return svcScale > 0f ? svcScale : winScale > 0f ? winScale : 1f;
    }

    /** Picks the freshest densityDpi across incoming Configuration, service resources, and overlay WindowContext. */
    static int resolveDensityDpi(int applied, int incoming, int svcDpi, int winDpi) {
        if (incoming > 0) return incoming;
        if (applied > 0) {
            if (svcDpi > 0 && svcDpi != applied) return svcDpi;
            if (winDpi > 0 && winDpi != applied) return winDpi;
        }
        return svcDpi > 0 ? svcDpi : winDpi > 0 ? winDpi : 0;
    }

    private static int axisOrientation(Rect r) {
        if (r == null || r.width() <= 0 || r.height() <= 0) {
            return android.content.res.Configuration.ORIENTATION_UNDEFINED;
        }
        return r.width() > r.height()
                ? android.content.res.Configuration.ORIENTATION_LANDSCAPE
                : android.content.res.Configuration.ORIENTATION_PORTRAIT;
    }

    private float currentFontScale(android.content.res.Configuration incoming) {
        float inc = incoming == null ? 0f : incoming.fontScale;
        float svcFs = svc.getResources().getConfiguration().fontScale;
        float winFs = winCtx.getResources().getConfiguration().fontScale;
        return resolveFontScale(appliedFontScale, inc, svcFs, winFs);
    }

    private int currentDensityDpi(android.content.res.Configuration incoming) {
        int inc = incoming == null ? 0 : incoming.densityDpi;
        int svcDpi = svc.getResources().getConfiguration().densityDpi;
        int winDpi = winCtx.getResources().getConfiguration().densityDpi;
        return resolveDensityDpi(appliedDensityDpi, inc, svcDpi, winDpi);
    }

    private void snapshotAppliedConfig() {
        Rect us = usable();
        Rect sc = screen();
        appliedUsable.set(us);
        appliedScreen.set(sc);
        appliedOrientation = axisOrientation(sc);
        appliedFontScale = currentFontScale(null);
        appliedDensityDpi = currentDensityDpi(null);
        appliedMayaScale = MayaLook.style(svc).scale;
    }

    /** Rotation, screen size or font changed: lay out or restyle the bubble immediately for the next layout pass. */
    void onConfigurationChanged() {
        onConfigurationChanged(null);
    }

    void onConfigurationChanged(android.content.res.Configuration newConfig) {
        if (root == null || removed) return;
        syncConfiguration(newConfig);
        // Display/WindowMetrics can finish flipping axes slightly after the first callback on Android 15.
        root.removeCallbacks(configRecheck);
        root.postDelayed(configRecheck, 250);
    }

    private void syncConfiguration(android.content.res.Configuration newConfig) {
        if (root == null || removed || syncingConfig) return;
        syncingConfig = true;
        try {
            if (newConfig != null) {
                int ori = newConfig.orientation;
                if ((ori == android.content.res.Configuration.ORIENTATION_PORTRAIT
                        || ori == android.content.res.Configuration.ORIENTATION_LANDSCAPE)
                        && ori != appliedOrientation) {
                    pendingOrientation = ori;
                }
            }
            Rect real = realDisplayBounds();
            Rect wmBounds = new Rect(wm.getCurrentWindowMetrics().getBounds());
            if (pendingOrientation != android.content.res.Configuration.ORIENTATION_UNDEFINED) {
                int liveOri = axisOrientation(real != null ? real : wmBounds);
                if (liveOri == pendingOrientation) {
                    pendingOrientation = android.content.res.Configuration.ORIENTATION_UNDEFINED;
                }
            }
            Rect us = usable();
            Rect sc = screen();
            float fs = currentFontScale(newConfig);
            int dpi = currentDensityDpi(newConfig);
            float mayaScale = MayaLook.style(svc).scale;
            boolean styleChanged = themeDirty
                    || Float.compare(fs, appliedFontScale) != 0
                    || dpi != appliedDensityDpi
                    || Float.compare(mayaScale, appliedMayaScale) != 0;
            boolean windowStale = expanded && lp != null && !cardOnly
                    && (lp.width != expandedPanelWidth() || lp.height > sc.height());
            boolean boundsChanged = !us.equals(appliedUsable) || !sc.equals(appliedScreen) || windowStale;
            if (!styleChanged && !boundsChanged) return;
            appliedUsable.set(us);
            appliedScreen.set(sc);
            appliedOrientation = axisOrientation(sc);
            appliedFontScale = fs;
            appliedDensityDpi = dpi;
            appliedMayaScale = mayaScale;
            if (boundsChanged) {
                imeTop = 0;
                imeFloating = false;
                keyboardDue = 0;
                root.removeCallbacks(keyboardLate);
                if (controlStrip != null) controlStrip.onRotated();
            }
            if (styleChanged) {
                refreshUiCtx(newConfig, fs, dpi);
                restyle();
                return;
            }
            if (cardChoices != null && pendingConfirm != null && asking) {
                cardChoices.repackNow(cardChoiceWidthGuess());
            }
            if (expanded) {
                placePanel(); // compact's chat heads are for portrait only
                applyExpandedParams();
                fitKeyboard();
            } else {
                applyCollapsedParams();
            }
            try {
                wm.updateViewLayout(root, lp);
            } catch (Exception ignored) {
            }
            updateThumb();
            if (expanded) {
                fitPanelHeight();
                if (cardShell != null) {
                    cardShell.recheckCap();
                    root.post(cardShell::sync);
                }
                if (!cardShownHere()) scrollToEnd();
            }
        } finally {
            syncingConfig = false;
        }
    }

    /**
     * The status line is one chat's step or reply: a tap on it or on the face opens that chat, not the one that was
     * open last (a waiting card picks its own chat, see showCard).
     */
    private void selectStatusChat() {
        if (pendingConfirm != null || noteListening || pill.getVisibility() != View.VISIBLE) return;
        if (!input.getText().toString().trim().isEmpty()) return; // a message begun in the open chat stays with it
        Sessions.Session s;
        boolean fresh = activity != null && android.os.SystemClock.elapsedRealtime() - activityAt < ACTIVITY_MS;
        if (!svc.paused() && fresh && (controlling ? !activityBrowser : activityBrowser)) { // the line is a tool's step
            s = activityChat == null ? null : sessions.find(activityChat); // (see refreshStatus), null: not a chat's
            Sessions.Session parent = s == null || s.parent.isEmpty() ? null : sessions.find(s.parent);
            if (parent != null) s = parent; // a sub-agent works for its chat
        } else {
            s = hub.pillChat();
        }
        if (s == null || (s == sessions.current && !showingList)) return;
        showingList = false;
        if (s != sessions.current) hub.select(s);
        else renderCurrent();
    }

    void expand() {
        expand(false);
    }

    boolean showingChat(Sessions.Session ses) {
        return expanded && !showingList && viewingSes == ses;
    }

    boolean showRunChat(Sessions.Session ses) {
        if (locked || root == null || cardOnly || noteListening || talkListening) return false;
        flushCurrentDraft();
        boolean wasList = showingList;
        showingList = false;
        if (sessions.current != ses) hub.select(ses);
        if (renderedFor != ses || wasList || picking || pickingModel) renderCurrent();
        expand(true);
        scrollToEnd();
        return showingChat(ses);
    }

    private void expand(boolean runResult) {
        if (locked) { // never over the lock screen, whatever asked for it (a tap on the pill, a card): once unlocked
            openUnlocked = true;
            return;
        }
        if (expanded) return;
        Sessions.Session call = CodexLive.session(); // during a live call the bubble opens its chat (unless a chat
        if (!runResult && call != null && call != sessions.current && pendingConfirm == null) hub.select(call); // asks for an OK)
        expanded = true;
        cardFold.expanded = true;
        svc.marks().setPanelOpen(true);
        root.setVisibility(View.VISIBLE);
        badge.setVisibility(View.GONE);
        // the panel's parts as they are now (folded, they aren't painted: some read files), its line's clock too
        refreshStatus();
        if (!showingList && !inCardAnswerMode() && sessions != null && sessions.current != null) {
            restoreDraftFor(sessions.current);
        }
        if (turnsStale) syncTurns();
        if (showingList) {
            checkBackground(true);
            renderSessionListNow(false);
        }
        placePanel();
        // with Back/Home/Recents buttons the keyboard would cover them (it's layered above Maya's overlay, so
        // above the navigation bar): open it only when the text field is tapped
        boolean keyboard = !runResult && pendingConfirm == null && !sessions.current.running && !showingList && !navButtons();
        int room = keyboard ? lastKeyboard[keyboardSlot()] : 0;
        if (room > 0) {
            // room for the keyboard before it slides in, as much as it took last time: it can be slow to say where it
            // is, and the composer would sit under it until then (issue #7)
            keyboardDue = SystemClock.uptimeMillis() + 1200;
            root.setPaddingRelative(0, 0, 0, room + dp(8));
            root.removeCallbacks(keyboardLate);
            root.postDelayed(keyboardLate, 1250); // it didn't come after all: the room goes
        }
        applyExpandedParams();
        Voice.prepare(svc); // so the mic is quick
        wm.updateViewLayout(root, lp);
        fitPanelHeight();
        boolean right = Prefs.bubblePos(svc)[0] != 0;
        panel.setPivotX(headButtons != null ? lp.width / 2f : right ? lp.width : 0); // chat heads: from Maya's face
        panel.setPivotY(0);
        panel.setScaleX(0.85f);
        panel.setScaleY(0.85f);
        panel.setAlpha(0f);
        panel.animate().scaleX(1f).scaleY(1f).alpha(1f)
                .setInterpolator(new OvershootInterpolator(0.9f)).setDuration(260).start();
        followEnd(); // opened again while reading further up: it stays there (issue #146)
        root.post(this::registerBack);
        updateViewing();
        syncCountdown();
        if (keyboard) {
            input.requestFocus();
            input.postDelayed(() -> {
                InputMethodManager imm = svc.getSystemService(InputMethodManager.class);
                imm.showSoftInput(input, 0);
            }, 150);
        }
    }

    /** The owner folded or closed the floating chat by hand: speech stops, then the panel folds. */
    private void ownerCollapse() {
        if (LeaveSpeech.hush(LeaveSpeech.Why.OWNER_FOLD_BUBBLE, CodexLive.on())) CodexLive.stopSpeech();
        collapse();
    }

    void collapse() {
        if (!expanded) return;
        // The mic's bar pauses (Resume when back); other listening keeps the words as a draft
        // (paused with every word in, the listening on now is someone else's, a card's say: that too)
        boolean bar = manualMic.interrupt();
        if ((!bar || !manualMic.listensNow()) && Voice.listening()) Voice.interruptListening();
        flushCurrentDraft();
        expanded = false;
        cardFold.collapsed();
        closeMessageMenu();
        cancelSessionListRefresh();
        root.removeCallbacks(stripTick);
        svc.marks().setPanelOpen(false);
        updateViewing();
        unregisterBack();
        keyboardWasVisible = false;
        hideKeyboard();
        keyboardDue = 0;
        root.removeCallbacks(keyboardLate);
        root.removeAllViews();
        root.setPaddingRelative(0, 0, 0, 0);
        root.addView(collapsed);
        applyCollapsedParams();
        wm.updateViewLayout(root, lp);
        applyEnabled();
        popIn();
        if (themeDirty) syncConfiguration(null);
    }

    private boolean themeDirty;

    /** Appearance changed: rebuild the panel in place (preserving any open card or typed draft). */
    void applyTheme() {
        applyTheme(null);
    }

    void applyTheme(android.content.res.Configuration newConfig) {
        themeDirty = true;
        if (root != null && !removed) syncConfiguration(newConfig);
    }

    private void restyle() {
        themeDirty = false;
        st = MayaChatStyle.of(svc);
        // The mic's recording pauses (its words still coming land in the new box) and comes back in the new panel;
        // the old panel's own listening (its bar goes with it) ends; any other (a chat's, talk, a card's) goes on
        boolean mic = manualMic.interrupt();
        if (!mic && voiceBar != null && voiceBar.getVisibility() == View.VISIBLE && Voice.listening()) Voice.stopListening();
        CharSequence draft = input.getText();
        String quoted = quoting.get();
        boolean wasChanging = changing;
        cardOnly = false;
        beforeCardOnly.clear();
        manualMic.rehost(manualMic.host()); // (the old panel's box and buttons left to it)
        buildPanel();
        putInput(draft == null ? "" : draft.toString());
        quoting.set(quoted);
        if (manualMic.active()) manualMic.reshow();
        pill.setTextColor(st.text);
        st.size(pill, uiCtx(), 13f);
        pill.setTypeface(st.sans(svc, 500));
        pill.setBackground(rounded(st.bg, 18, st.accent, 1));
        if (thumb != null) thumb.restyle();
        renderedFor = null;
        sessionRowCache.clear();
        listRefresh.invalidate();
        renderCurrent();
        if (showingList && expanded) renderSessionListNow(true);
        if (pendingConfirm != null && shownCard != null) {
            changing = wasChanging;
            paintShownCard(shownCard, wasChanging);
        }
        if (expanded) {
            placePanel();
            applyExpandedParams();
            fitKeyboard();
            try {
                wm.updateViewLayout(root, lp);
            } catch (Exception ignored) {
            }
            fitPanelHeight();
            if (cardShell != null) {
                cardShell.recheckCap();
                root.post(cardShell::sync);
            }
        } else if (root != null) {
            applyCollapsedParams();
            try {
                wm.updateViewLayout(root, lp);
            } catch (Exception ignored) {
            }
        }
        updateThumb();
    }

    /** Recents or Home opened (the launcher came to the front): fold the panel back into the bubble. */
    void onLauncherShown() {
        if (expanded && pendingConfirm == null) collapse();
    }

    /** The bubble can be turned off in the app; it then only appears for approval cards. */
    void applyEnabled() {
        if (locked) manualMic.interrupt(); // the mic's recording pauses, also with a card up (the panel stays then)
        if (locked && expanded && pendingConfirm == null) collapse();
        // paused, it stays up (its pill resumes), unless the user dragged it onto ✕ during this pause (issue #72): then
        // the hidden-bubble notification has Resume and brings it back; left alone, the pause times out and the task stops
        // in any of Maya's own full screens it keeps out of the way (issue #73, "Hide while Maya is open"), including
        // the newer Maya activities. That takes away only the reasons that are about no one waiting: the bubble being
        // switched on, and an agent operating the phone. The second on purpose: Maya is in front then, its chat shows
        // each step, the "using your phone" notification keeps its Stop, and touches inside Maya never pause a task
        // anyway (MayaService.onScreenTouched), so nothing of the pause flow hangs on the bubble there; the moment
        // the agent opens another app it is back. A card or question, the open panel, a pause and listening bring or
        // keep it up in Maya as anywhere else. Not before Maya's first reply either: until then the setup card and the
        // guide tell the user to tap the bubble. During live voice it hides only while the live chat's own screen is in
        // front (that screen has End); on any other Maya screen it stays, as the way to end the call.
        liveUp = CodexLive.on();
        boolean inMaya = hidingInMaya();
        boolean liveNowShow = CodexLive.on();
        Sessions.Session liveSesShow = liveNowShow ? CodexLive.session() : null;
        boolean liveOnOwnScreen = liveNowShow && hub != null && liveSesShow != null && hub.onScreen(liveSesShow);
        // a chat's card while Maya itself lists or shows it (the Chats list's Waiting rows, its own chat's inline card,
        // Settings' waiting bar, Activity's waiting rows, or the task screen's own waiting banner): it's there, so no
        // bubble over it (issue #73). A card from outside Maya has no chat to show it in: the bubble does
        boolean fullChat = Screen.current() instanceof ChatActivity;
        boolean fullChatCardOpen = fullChat
                && WaitingScreens.fullChatCardHidesBubble(((ChatActivity) Screen.current()).hasOpenCard(),
                        pendingConfirm != null, ((ChatActivity) Screen.current()).showsChat(cardChat));
        boolean listed = waitingVisibleOnTop(cardChat);
        boolean cardListed = pendingConfirm != null && listed;
        // (the assistant asked on the lock screen: it stays up there till that listening is done, issue #160)
        boolean show = talkLocked || (!locked && !(fullChatCardOpen && !expanded)
                && (WaitingScreens.bubbleWanted(Prefs.bubbleEnabled(svc) || controlling,
                        inMaya, fullChat || listed, pendingConfirm != null, cardListed)
                || expanded
                || (liveNowShow && !liveOnOwnScreen) // live voice always lets the bubble end it
                || (svc.paused() && !hiddenInPause) || talkListening)); // (it listens: it stays till that's done)
        boolean wasHidden = root.getVisibility() != View.VISIBLE;
        root.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show && wasHidden && !expanded) popIn();
        else if (show && wasHidden) paintStrip(); // (its clock stood while hidden)
        if (!show) {
            showDismissTarget(false);
            if (locked) stopTalk(); // locked while listening: its waves stayed on screen (issue #71)
        } else if (!expanded && pendingConfirm != null) {
            refreshStatus();
        }
        updateThumb();
        refreshControlStrip();
        syncCountdown();
    }

    private boolean locked, controlling;
    /** Dragged onto ✕ while paused: it stays hidden until this pause ends (see applyEnabled). */
    private boolean hiddenInPause;

    /** True when Maya's own full screen in front keeps the bubble out of the way (unless something needs the user). */
    private boolean hidingInMaya() {
        boolean liveNow = CodexLive.on();
        Sessions.Session liveSes = liveNow ? CodexLive.session() : null;
        boolean liveOnOwnScreen = liveNow && hub != null && liveSes != null && hub.onScreen(liveSes);
        return Screen.anyOpen() && Prefs.bubbleHideInApp(svc) && Prefs.hadReply(svc) && !noteListening
                && (!liveNow || liveOnOwnScreen);
    }

    /** True when the Maya screen in front itself lists or shows the waiting card, so no bubble is needed over it. */
    private boolean waitingVisibleOnTop(Sessions.Session chat) {
        boolean mainShown = MainActivity.shown;
        android.app.Activity top = Screen.current();
        boolean chatOnScreen = (hub != null && hub.onScreen(chat))
                || (chat != null && top instanceof ChatActivity && ((ChatActivity) top).showsChat(chat));
        boolean setupShown = top instanceof SetupActivity;
        boolean activityShows = top instanceof MayaActivityActivity && ((MayaActivityActivity) top).showsWaiting();
        boolean taskShows = top instanceof MayaTaskActivity
                && WaitingScreens.taskShowsWaiting(((MayaTaskActivity) top).showsWaitingFor(chat),
                        sessions == null || waitingIn(sessions.find(((MayaTaskActivity) top).taskChatId())));
        boolean homeShown = top instanceof MayaHomeActivity;
        return WaitingScreens.listedInFront(mainShown, chatOnScreen, setupShown, activityShows, taskShows, homeShown);
    }

    /** An agent is operating the phone: show the bubble (even if hidden) in its "in control" state. */
    void setControlling(boolean on) {
        if (controlling == on) return;
        controlling = on;
        applyEnabled();
        refreshStatus();
    }

    /**
     * Paused or resumed (the hold menu, the pill, or on its own when the user took the phone): the pill and face say
     * so, and the bubble stays up while paused.
     */
    void onPauseChanged() {
        if (!svc.paused()) hiddenInPause = false; // a new pause shows it again
        applyEnabled();
        refreshStatus();
    }

    /** Hide everything on the lock screen; the service calls this on screen off / unlock. */
    void setLocked(boolean on) {
        if (locked == on) return;
        locked = on;
        applyEnabled();
        if (!on) Screen.onUnlocked();
        boolean open = openUnlocked;
        openUnlocked = false;
        if (!on && open && (pendingConfirm == null || WaitingScreens.autoExpandCard(true, hub.onScreen(cardChat),
                hidingInMaya(), waitingVisibleOnTop(cardChat), Screen.current() instanceof ChatActivity, expanded))) {
            boolean wasOpen = expanded;
            expand();
            cardFold.unlocked(wasOpen, expanded, pendingConfirm != null);
        }
    }

    /** The panel was asked for while the phone was locked (see expand). */
    private boolean openUnlocked;

    /** The screen went dark: locked, and what was being said on the lock screen (the assistant) isn't listened to on. */
    void screenOff() {
        if (talkLocked) stopTalk();
        setLocked(true);
    }

    // ------------------------------------------------- drag-down to dismiss

    // A roomy window (so the grow animation never clips) holding a circle with a drawn ✕.
    // It is added before the bubble's window, so the bubble always stays on top of it.
    private FrameLayout dismissWindow;
    private ImageView dismissCircle;
    private boolean overTarget;

    // Full-screen, untouchable layer behind the target and bubble for the Tesla-coil effect.
    private ArcView arcs;

    private void createArcs() {
        arcs = new ArcView(svc);
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.START;
        arcs.setVisibility(View.GONE);
        wm.addView(arcs, p);
    }

    private void feedArcs() {
        if (arcs == null || dismissCircle == null) return;
        arcs.setVisibility(View.VISIBLE);
        int[] t = targetCenter();
        arcs.update(lp.x + faceOffX, lp.y + lpToScreenY + faceOffY, t[0], t[1], overTarget);
    }

    /** Let the arcs die down, then hide the layer. */
    private void endArcs(boolean explode) {
        if (arcs == null) return;
        if (explode) arcs.explode();
        else arcs.stop();
        arcs.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (arcs.idle()) arcs.setVisibility(View.GONE);
                else arcs.postDelayed(this, 300);
            }
        }, 300);
    }

    /** The dismiss target drawn as an electrode: dark core and cyan rim; white-blue when Maya is on it. */
    private GradientDrawable electrode(boolean hot) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        d.setGradientRadius(dp(hot ? 34 : 32));
        d.setColors(hot ? new int[]{0xFFFFFFFF, 0xFFBDF4FF, 0xFF4F8BFF}
                : new int[]{0xFF0B1424, 0xFF13284A, 0xFF2F7DD1});
        d.setStroke(dp(hot ? 2 : 1), hot ? 0xFFE8FBFF : 0xCC7DF9FF);
        return d;
    }

    private void createDismissTarget() {
        dismissWindow = new FrameLayout(svc);
        dismissCircle = new ImageView(svc);
        dismissCircle.setImageResource(R.drawable.ic_dismiss);
        dismissCircle.setScaleType(ImageView.ScaleType.CENTER);
        dismissCircle.setBackground(electrode(false));
        dismissCircle.setElevation(dp(4));
        dismissWindow.addView(dismissCircle, new FrameLayout.LayoutParams(dp(60), dp(60), Gravity.CENTER));
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(dp(110), dp(110),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        p.y = dp(40);
        dismissWindow.setVisibility(View.GONE);
        wm.addView(dismissWindow, p);
    }

    private void showDismissTarget(boolean show) {
        if (dismissWindow == null) return;
        if (show && dismissWindow.getVisibility() == View.VISIBLE) return;
        if (show) {
            overTarget = false;
            dismissCircle.setScaleX(1f);
            dismissCircle.setScaleY(1f);
            dismissWindow.setAlpha(0f);
            dismissWindow.setVisibility(View.VISIBLE);
            dismissWindow.animate().alpha(1f).setDuration(120).start();
            dismissCircle.setBackground(electrode(false));
            dismissCircle.setColorFilter(0xFFFFFFFF);
            dismissCircle.setTranslationY(dp(70));
            dismissCircle.setScaleX(0.6f);
            dismissCircle.setScaleY(0.6f);
            dismissCircle.animate().translationY(0f).scaleX(1f).scaleY(1f)
                    .setInterpolator(new OvershootInterpolator(2.2f)).setDuration(320).start();
        } else {
            dismissWindow.animate().cancel();
            dismissCircle.animate().cancel();
            dismissWindow.setAlpha(0f);
            dismissWindow.setVisibility(View.GONE);
            dismissCircle.setTranslationY(0f);
        }
        updateThumb(); // out of the way while the bubble moves
    }

    /** Centre of the target, measured on screen (accounts for nav bar and insets). */
    private int[] targetCenter() {
        int[] loc = new int[2];
        dismissCircle.getLocationOnScreen(loc);
        return new int[]{loc[0] + dismissCircle.getWidth() / 2, loc[1] + dismissCircle.getHeight() / 2};
    }

    /** Offset from the window position (lp.x, lp.y) to the face's centre on screen, measured at drag start. */
    private int faceOffX, faceOffY, lpToScreenY;

    /** Is the bubble's top-left (x,y) near the target? Highlights it and returns true when close. */
    private boolean overDismiss(int x, int y) {
        if (dismissWindow == null || dismissWindow.getVisibility() != View.VISIBLE) return false;
        int[] t = targetCenter();
        boolean over = Math.hypot(x + faceOffX - t[0], y + lpToScreenY + faceOffY - t[1]) < dp(90);
        if (over != overTarget) {
            overTarget = over;
            dismissCircle.animate().scaleX(over ? 1.28f : 1f).scaleY(over ? 1.28f : 1f)
                    .setInterpolator(new OvershootInterpolator(3f)).setDuration(220).start();
            dismissCircle.setBackground(electrode(over));
            dismissCircle.setColorFilter(over ? 0xFF16305C : 0xFFFFFFFF); // dark ✕ on white-blue, light ✕ on the electrode
            showFace(over ? R.drawable.maya_birdie_rest : R.drawable.maya_birdie_listening);
            if (over) vibrate(15);
        }
        return over;
    }

    private void dismissToNotification() {
        if (LeaveSpeech.hush(LeaveSpeech.Why.OWNER_CLOSE_BUBBLE, CodexLive.on())) CodexLive.stopSpeech();
        vibrate(40);
        stopTalk(); // dragged away while listening: that ends it (issue #71)
        final View head = (View) face.getParent();
        // spin and shrink into the target, which pops and drops away
        head.animate().scaleX(0f).scaleY(0f).rotation(180f).alpha(0f)
                .setInterpolator(new AccelerateInterpolator(1.6f)).setDuration(240)
                .withEndAction(() -> {
                    Prefs.setBubbleEnabled(svc, false);
                    if (svc.paused()) hiddenInPause = true;
                    HiddenNotice.show(svc, svc.paused()); // (with Resume while paused: no pill shows it now)
                    applyCollapsedParams();
                    wm.updateViewLayout(root, lp);
                    applyEnabled();
                    head.setScaleX(1f);
                    head.setScaleY(1f);
                    head.setRotation(0f);
                    head.setAlpha(1f);
                    setWorking(!svc.paused() && (running || controlling), true);
                }).start();
        dismissCircle.animate().scaleX(1.45f).scaleY(1.45f).setDuration(110)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> dismissCircle.animate().scaleX(0f).scaleY(0f).translationY(dp(60))
                        .setInterpolator(new AccelerateInterpolator(1.8f)).setDuration(200)
                        .withEndAction(() -> showDismissTarget(false)).start())
                .start();
    }

    // ------------------------------------------------------------ motion

    private ValueAnimator windowAnim;

    /** Animate the bubble window to (x, y) in window coordinates. */
    private void animateWindowTo(int x, int y, long ms, android.animation.TimeInterpolator in, Runnable end) {
        if (windowAnim != null) windowAnim.cancel();
        final int x0 = lp.x, y0 = lp.y;
        windowAnim = ValueAnimator.ofFloat(0f, 1f);
        windowAnim.setDuration(ms);
        windowAnim.setInterpolator(in);
        windowAnim.addUpdateListener(a -> {
            float f = (float) a.getAnimatedValue();
            lp.x = Math.round(x0 + (x - x0) * f);
            lp.y = Math.round(y0 + (y - y0) * f);
            try {
                wm.updateViewLayout(root, lp);
            } catch (Exception ignored) {
            }
            followWaves();
        });
        windowAnim.addListener(new android.animation.AnimatorListenerAdapter() {
            boolean cancelled;

            @Override
            public void onAnimationCancel(android.animation.Animator a) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(android.animation.Animator a) {
                if (!cancelled && end != null) end.run();
            }
        });
        windowAnim.start();
    }

    /** Pop the bubble in from nothing (after unhiding, or closing the panel). */
    private void popIn() {
        View head = (View) face.getParent();
        head.setScaleX(0.2f);
        head.setScaleY(0.2f);
        head.setAlpha(0f);
        head.animate().scaleX(1f).scaleY(1f).alpha(1f).rotation(0f)
                .setInterpolator(new OvershootInterpolator(2.6f)).setDuration(380).start();
    }

    /*
     * Android 16 (targetSdk 36) delivers Back through OnBackInvokedDispatcher instead of
     * KEYCODE_BACK, so the panel registers a callback while it is open. Back first closes
     * the keyboard, then ends a "Change" answer, then collapses the panel. It never answers a
     * waiting card: like the panel's ✕, it only puts the panel away, and the card goes on
     * waiting (the bubble's label says so). Only Deny denies.
     */
    private final Runnable outsideCollapse = () -> {
        if (expanded && pendingConfirm == null) ownerCollapse();
    };
    private OnBackInvokedCallback backCallback;
    private OnBackInvokedDispatcher backDispatcher;

    private void registerBack() {
        // Android 13+ only; older versions deliver KEYCODE_BACK to dispatchKeyEvent.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return;
        if (!expanded || backDispatcher != null) return;
        if (backCallback == null) {
            backCallback = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                    ? new OnBackAnimationCallback() {
                        @Override
                        public void onBackStarted(BackEvent e) {
                            root.removeCallbacks(outsideCollapse); // it's a back gesture, not a tap outside
                        }

                        @Override
                        public void onBackInvoked() {
                            onBack();
                        }
                    }
                    : (OnBackInvokedCallback) this::onBack;
        }
        backDispatcher = root.findOnBackInvokedDispatcher();
        if (backDispatcher != null)
            // Overlay priority so Maya sees every Back (including gesture start) and closes the keyboard itself.
            backDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, backCallback);
    }

    private void unregisterBack() {
        if (backDispatcher != null) backDispatcher.unregisterOnBackInvokedCallback(backCallback);
        backDispatcher = null;
    }

    private boolean keyboardVisible() {
        if (imeTop > 0) return true;
        WindowInsets insets = root.getRootWindowInsets();
        if (insets != null && insets.isVisible(WindowInsets.Type.ime())) return true;
        return !imeFloating && wmImeBottom() > 0;
    }

    private void onBack() {
        root.removeCallbacks(outsideCollapse);
        switch (CardLayout.backAction(keyboardVisible(), messageMenu != null, changing, asking, hasTypedText())) {
            case HIDE_KEYBOARD_AND_END_CHANGE:
                keyboardWasVisible = false;
                hideKeyboard();
                endChange();
                break;
            case HIDE_KEYBOARD:
                hideKeyboard();
                break;
            case CLOSE_MENU:
                closeMessageMenu();
                break;
            case END_CHANGE:
                endChange();
                break;
            case COLLAPSE:
                ownerCollapse();
                break;
        }
    }

    private void hideKeyboard() {
        keyboardDue = 0;
        root.removeCallbacks(keyboardLate);
        InputMethodManager imm = svc.getSystemService(InputMethodManager.class);
        imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
        input.clearFocus();
    }

    /** Make the overlay invisible and untouchable while a gesture or screenshot runs. */
    void setPassThrough(boolean on) {
        if (passThrough == on) return;
        passThrough = on;
        if (controlStrip != null) controlStrip.setPassThrough(on);
        root.setAlpha(on ? 0f : 1f);
        if (on) lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        else lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        lp.flags = (lp.flags & ~(WindowManager.LayoutParams.FLAG_DIM_BEHIND | WindowManager.LayoutParams.FLAG_BLUR_BEHIND))
                | dimFlags();
        try {
            wm.updateViewLayout(root, lp);
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------ actions

    private boolean settingInput;

    /** Text Maya puts in the box (a restored draft, dictated words): not the person's own typing. */
    private void putInput(String text) {
        settingInput = true;
        try {
            input.setText(text);
        } finally {
            settingInput = false;
        }
    }

    private void send() {
        CodexLive.stopSpeech(); // sending by any route stops speech at once
        String text = input.getText().toString().trim();
        if (text.isEmpty()) return;
        if ((changing || asking) && pendingConfirm != null && cardShownHere()) { // typing while a question waits answers it
            String card = pendingCardId();
            Sessions.Session answerChat = sessions.current;
            // Clear the box before submitting: answering can fold the panel, whose draft flush must not save this
            // answer as a chat draft that comes back into the main box later.
            putInput("");
            if (LiveHold.question(pendingAction(), pendingOptions())) {
                if (!answerQuestionWords(card, text, CardAnswer.Origin.TYPED)) {
                    putInput(text); // not taken as an answer / noise: keep what they typed
                    return;
                }
            } else {
                answerChange(card, text, CardAnswer.Origin.TYPED);
            }
            if (answerChat != null) {
                ChatActivity.clearKeptDraft(answerChat.id);
                ChatActivity.flushKeptDrafts();
            }
            return;
        }
        sentAt = SystemClock.uptimeMillis(); // (its message shows, wherever the user was reading)
        Sessions.Session ses = sessions.current;
        boolean note = ses.running; // (added to its run: the chat's own line says so, the panel closes)
        // (as the chat screen sends it, with no To picks: a member's own chat tells that member, a team's its leader)
        String err = hub.sendFromUser(ses, quoting.around(text), null, null, null); // (under the quote, if there is one)
        if (err != null) {
            toast(err);
            return;
        }
        if (JobWait.keepsComposerAndCard(hub.lastNotePlace())) {
            String msg = hub.noteMessage(ses, hub.lastNotePlace());
            if (msg != null) toast(msg);
            return;
        }
        putInput("");
        ChatActivity.clearKeptDraft(ses.id);
        ChatActivity.flushKeptDrafts();
        quoting.set(null);
        if (note) {
            String msg = hub.noteMessage(ses, hub.lastNotePlace());
            if (msg != null) toast(msg);
        }
        if (pendingConfirm == null) collapse();
    }

    /** The quote waiting over the message box (Ui.Quoting); a chat switch takes it away. */
    private Ui.Quoting quoting;

    /** Quote: the reply goes over the message box, to be sent above what's typed, as on the chat screen. */
    private void quoteIntoBox(String text) {
        String q = Ui.quoteOf(text);
        if (q == null) return;
        quoting.set(q);
        input.requestFocus();
        input.setSelection(input.length());
        input.postDelayed(() -> {
            InputMethodManager imm = svc.getSystemService(InputMethodManager.class);
            imm.showSoftInput(input, 0);
        }, 150);
    }

    /** Fork from here: a new chat with this one up to m, opened in the app, as the chat screen opens it. */
    private void fork(Sessions.Session ses, Sessions.Msg m) {
        Sessions.Session f = hub.fork(ses, ses.messages.indexOf(m));
        if (f == null) return;
        toast(svc.getString(R.string.chat_forked));
        collapse();
        svc.startActivity(ChatActivity.openIntent(svc, f.id));
    }

    private ImageButton mic;
    private RadialMenu radial;
    private HoldRing holdRing;
    private boolean wasWorking;

    /** 2. A ring that fills while the bubble is held: the menu opens when it's full. */
    private final class HoldRing extends View {
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private float progress;
        private ValueAnimator anim;

        HoldRing(android.content.Context c) {
            super(c);
            p.setStyle(android.graphics.Paint.Style.STROKE);
            p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            p.setStrokeWidth(dp(4));
        }

        void begin(long ms) {
            cancel();
            anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setStartDelay(90); // a quick tap shows nothing
            anim.setDuration(ms - 90);
            anim.addUpdateListener(a -> {
                progress = (float) a.getAnimatedValue();
                invalidate();
            });
            anim.start();
        }

        void cancel() {
            if (anim != null) anim.cancel();
            progress = 0;
            invalidate();
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            if (progress <= 0) return;
            float in = dp(3);
            android.graphics.RectF r = new android.graphics.RectF(in, in, getWidth() - in, getHeight() - in);
            p.setColor(Theme.withAlpha(st.accent, 0x40));
            c.drawArc(r, 0, 360, false, p);
            p.setColor(st.accent);
            c.drawArc(r, -90, 360 * progress, false, p);
        }
    }

    /** 1. The first few times a task starts: the hold menu peeks out ("Hold me") and slides back. */
    private void maybePeek() {
        if (expanded || Prefs.menuHinted(svc) || Prefs.peekCount(svc) >= 3 || radial.isOpen() || root.getVisibility() != View.VISIBLE) return;
        Prefs.addPeek(svc);
        face.postDelayed(() -> {
            if (expanded || radial.isOpen()) return;
            int[] loc = new int[2];
            face.getLocationOnScreen(loc);
            int cx = loc[0] + face.getWidth() / 2, cy = loc[1] + face.getHeight() / 2;
            java.util.List<RadialMenu.Action> acts = new java.util.ArrayList<>();
            acts.add(new RadialMenu.Action(R.drawable.ic_stop, svc.getString(R.string.menu_peek_stop), true, () -> { }));
            acts.add(new RadialMenu.Action(R.drawable.ms_mic, svc.getString(R.string.menu_peek_add), false, () -> { }));
            acts.add(new RadialMenu.Action(R.drawable.ms_volume_off, svc.getString(R.string.menu_peek_voice), false, () -> { }));
            radial.peek(cx, cy, cx > screen().width() / 2, acts);
        }, 900);
    }

    /** 3. Tapped (not held) while it talks or works: say, a few times, that holding gives Stop. */
    private void maybeTip() {
        if (Prefs.menuHinted(svc) || Prefs.tipCount(svc) >= 3) return;
        boolean speaking = Voice.isSpeaking(), working = running || controlling;
        if (!speaking && !working) return;
        Prefs.addTip(svc);
        toast(svc.getString(speaking ? R.string.bubble_tip_stop_voice : R.string.bubble_tip_hold_menu));
    }

    /** Hold the bubble: what can be done right now, fanned out around it. */
    private void openMenu() {
        vibrate(30);
        Prefs.setMenuHinted(svc);
        java.util.List<RadialMenu.Action> acts = new java.util.ArrayList<>();
        boolean paused = svc.paused(), working = running || controlling || paused;
        if (working) acts.add(new RadialMenu.Action(R.drawable.ic_stop, svc.getString(R.string.menu_stop_task), true, () -> {
            CodexLive.stopSpeech();
            if (controlling || paused) svc.takeBackControl();
            else {
                hub.stopAll();
                toast(svc.getString(R.string.bubble_stopping));
            }
        }));
        if (paused) acts.add(new RadialMenu.Action(R.drawable.ic_play, svc.getString(HandBack.taken() ? R.string.handback_done : R.string.menu_resume), false, () -> {
            svc.resume();
            CodexLive.resumedByTap();
        }));
        else if (controlling) acts.add(new RadialMenu.Action(R.drawable.maya_ic_hand, svc.getString(R.string.handback_take), false, svc::takeControl));
        else if (working) acts.add(new RadialMenu.Action(R.drawable.ic_pause, svc.getString(R.string.menu_pause), false, svc::pause));
        if (hub.runningCount() > 0) acts.add(new RadialMenu.Action(R.drawable.ms_mic, svc.getString(R.string.menu_add_instruction), false, this::dictateNote));
        if (Voice.isSpeaking()) acts.add(new RadialMenu.Action(R.drawable.ms_volume_off, svc.getString(R.string.menu_stop_voice), false, CodexLive::stopSpeech));
        // listens with the chat closed, like Tap the bubble to talk (opening the chat first lost the mic)
        if (hub.runningCount() == 0 && !CodexLive.on()) acts.add(new RadialMenu.Action(R.drawable.ms_mic, svc.getString(R.string.bubble_talk), false, () -> talk(false)));
        // the spoken conversation (CodexLive) next to Talk's one request; ended from here too
        if (CodexLive.on()) acts.add(new RadialMenu.Action(R.drawable.ms_graphic_eq, svc.getString(R.string.menu_end_live), true, () -> {
            CodexLive.stopSpeech();
            CodexLive.end(null);
        }));
        else if (hub.runningCount() == 0 && liveReady()) acts.add(new RadialMenu.Action(R.drawable.ms_graphic_eq, svc.getString(R.string.live_option), false, this::goLive));
        acts.add(new RadialMenu.Action(R.drawable.ms_forum, svc.getString(R.string.menu_open_chat), false, this::expand));
        acts.add(new RadialMenu.Action(R.drawable.ms_close, svc.getString(R.string.menu_hide), false, this::dismissToNotification));
        int[] loc = new int[2];
        face.getLocationOnScreen(loc);
        int cx = loc[0] + face.getWidth() / 2, cy = loc[1] + face.getHeight() / 2;
        ((View) face.getParent()).animate().scaleX(1.12f).scaleY(1.12f).setDuration(160).start();
        radial.open(cx, cy, cx > screen().width() / 2, acts,
                () -> ((View) face.getParent()).animate().scaleX(1f).scaleY(1f).setDuration(160).start());
    }

    /** Starts a tapped microphone that goes on through pauses (engines that end by themselves). */
    private String listenOn(Voice.Listener l) {
        Voice.newListening();
        if (!Voice.endsByItself(svc)) return Voice.listen(svc, l);
        return new KeepHearing(new KeepHearing.Port() {
            @Override
            public String listen(Voice.Listener run) {
                return Voice.listen(svc, run);
            }

            @Override
            public void finish() {
                Voice.finishListening();
            }

            @Override
            public void log(String line) {
                android.util.Log.i("MayaMic", line + Voice.micSummary());
            }

            @Override
            public boolean interrupted() {
                return Voice.interrupted();
            }

            @Override
            public long now() {
                return SystemClock.uptimeMillis();
            }

            @Override
            public void later(Runnable r, long ms) {
                root.postDelayed(r, ms);
            }
        }, l, svc.getString(R.string.voice_didnt_catch)).start();
    }

    /** The bubble's 🎙 while a task runs: say something, it goes to the working agent (ChatHub.addNote). */
    private void dictateNote() {
        CodexLive.stopSpeech(); // the microphone is starting: stop speech at once
        if (noteListening) {
            Voice.finishListening();
            return;
        }
        final Sessions.Session ses = hub.latestRunning();
        if (ses == null) {
            toast(svc.getString(R.string.bubble_nothing_running));
            return;
        }
        if (!Voice.micAllowed(svc)) {
            toast(svc.getString(R.string.bubble_allow_mic_tap_mic));
            svc.startActivity(new android.content.Intent(svc, MayaHomeActivity.class)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("askMic", true));
            return;
        }
        String err = listenOn(new Voice.Listener() {
            @Override
            public void onPartial(String text) {
                if (!text.isEmpty()) noteStatus(svc.getString(R.string.bubble_heard, text));
            }

            @Override
            public void onFinal(String text) {
                noteDone();
                if (sessions.find(ses.id) != ses) return; // (its chat was deleted meanwhile: nothing brings it back)
                if (Voice.takeInterrupted()) { // (cut off: kept in the box, not added)
                    if (sessions.current == ses) keepInBox(text);
                    else ChatActivity.keepUnsent(ses, text);
                    return;
                }
                if (Voice.doubt() != null) { // words may be missing: kept, not added
                    if (sessions.current == ses) keepUnsure(text);
                    else ChatActivity.keepUnsent(ses, text);
                    return;
                }
                // (over by now: the words go as a message, which the chat shows; an open question takes them as its
                // answer, see ChatHub.addNote; otherwise toast matches where they went: change, waiting list, unclear, kept)
                ses.spokenAsk = true; // (said to the working agent: the latest request)
                String e = hub.addNote(ses, text);
                if (e != null) toast(e);
                else {
                    String msg = hub.noteMessage(ses, hub.lastNotePlace());
                    if (msg != null) toast(msg);
                }
            }

            @Override
            public void onEnd(String message) {
                noteDone();
                if (message != null) toast(Voice.doubt() != null ? svc.getString(R.string.maya_voice_missed_all) : message);
            }

            @Override
            public void onStatus(String status) {
                noteStatus(status == null ? svc.getString(R.string.bubble_listening_tap_done) : status);
            }
        });
        if (err != null) {
            toast(err);
            return;
        }
        noteListening = true;
        noteStatus(svc.getString(Voice.notReady() ? R.string.maya_voice_one_moment : R.string.bubble_listening_tap_done));
    }

    // ------------------------------------------------- tap to talk, with the chat closed

    private boolean talkListening;
    /**
     * Talk started on the lock screen (the assistant, with "Only when unlocked" off): locking ends talk mode (issue
     * #71), but this one began locked, so it goes on there till it ends (issue #160).
     */
    private boolean talkLocked;
    private VoiceWaves waves;
    /** The chat an assistant request went to, till its run ends (see watchAssistReply); whether that run began. */
    private Sessions.Session assistChat;
    private boolean assistRan;
    private long assistAt;

    /**
     * A request asked with the assistant (the power button) gets its reply in the panel: the reply only flashed in the
     * pill for a few seconds, and one in text alone went unseen (issue #125). Locked, its end is a notification already.
     */
    private void watchAssistReply(Sessions.Session ses) {
        assistChat = ses;
        assistRan = ses.running;
        assistAt = SystemClock.uptimeMillis();
    }

    /** On every change of the chats: the assistant's chat finished its run with a reply, so the panel opens on it. */
    private void assistReplyCheck() {
        Sessions.Session s = assistChat;
        if (s == null) return;
        if (s.running) {
            assistRan = true;
            return;
        }
        if (!assistRan && SystemClock.uptimeMillis() - assistAt < 30_000) return; // (its run hasn't begun yet)
        // an Auto chat handing the message to its next route (or waiting for one): the reply comes from that run
        if (assistRan && s.lastReply.isEmpty() && (s.autoWaitAt != 0 || !s.autoPrompt.isEmpty())
                && SystemClock.uptimeMillis() - assistAt < 30 * 60_000) return;
        assistChat = null;
        // not over a card, an open panel or the chat's own screen; nor on the lock screen
        if (!assistRan || s.lastReply.isEmpty() || locked || expanded || pendingConfirm != null || hub.onScreen(s)
                || !sessions.all.contains(s)) return;
        showingList = false;
        if (s != sessions.current) hub.select(s);
        expand();
    }

    /** Maya as the phone's assistant (AssistActivity): listen now, or show what's waiting or running. */
    void assist() {
        if (locked) { // no chat opens over the lock screen, whoever holds the phone: a card is its notification there,
            if (pendingConfirm != null) noticeWaitingCard(); // live voice waits for the unlock (goLive says so), else it
            else if (CodexLive.on()) return;                 // listens beside the bubble
            else if ("live".equals(Prefs.assistMode(svc)) && liveReady()) goLive();
            else if (!talkListening) talk(true);
            return;
        }
        if (pendingConfirm != null || hub.runningCount() > 0 || CodexLive.on()) expand();
        else if ("live".equals(Prefs.assistMode(svc)) && liveReady()) goLive();
        else if (expanded || !Prefs.bubbleEnabled(svc)) { // panel open, or the bubble switched off (dragged
            expand();                                       // onto ✕): the chat's own mic listens. (Only hidden because one of
            // Maya's screens is open, it listens beside the bubble as anywhere: talk() brings it up for that.)
            if (!Voice.listening()) toggleMic();
        } else if (!talkListening) talk(true);
    }

    /** Live voice can start: with the phone's own voice, always (see CodexLive.available). */
    private boolean liveReady() {
        return true;
    }

    /**
     * Live voice from the hold menu or the assistant, with its agent (Settings → Voice → Live voice uses), not
     * whichever chat was last open (maybe another agent, or a slow local model): its latest chat when the user chose
     * to continue, otherwise a new one. The chat opens, with its bar.
     */
    private void goLive() {
        String cannot = CodexLive.cannotStart(svc);
        if (cannot != null) { // (before a new chat is made for it)
            toast(cannot);
            return;
        }
        String agent = Prefs.liveAgent(svc);
        if (agent.isEmpty()) agent = Prefs.backend(svc);
        Sessions.Session last = null;
        if (Prefs.liveContinue(svc)) {
            for (Sessions.Session s : new java.util.ArrayList<>(sessions.all)) { // most recent first
                if (s.backend.equals(agent) && !s.archived && s.parent.isEmpty() && !s.incognito && !s.running && !s.title.startsWith("⚡ ")) {
                    last = s; // not a notification rule's chat (⚡), nor one at work
                    break;
                }
            }
        }
        if (last != null) hub.select(last);
        else hub.create(agent); // and selected
        startLive();
    }

    /**
     * Listen without opening the chat: waves under the bubble, the words beside it, sent when you pause. assist: asked
     * by the assistant (the power button), whose reply then shows in the panel.
     */
    private void talk(final boolean assist) {
        CodexLive.stopSpeech(); // the microphone is starting: stop speech at once
        if (!Voice.micAllowed(svc)) {
            toast(svc.getString(R.string.bubble_allow_mic_tap_bubble));
            svc.startActivity(new android.content.Intent(svc, MayaHomeActivity.class)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("askMic", true));
            return;
        }
        if (locked && expanded) { // (left open when the phone was locked: the bubble alone shows up there)
            collapse();
            openUnlocked = true;
        }
        final Sessions.Session origin = sessions.current; // (null: a new chat is made for it when it ends)
        final Voice.Listener talking = new Voice.Listener() {
            @Override
            public void onPartial(String text) {
                if (!text.isEmpty()) noteStatus(svc.getString(R.string.bubble_heard, text));
            }

            @Override
            public void onFinal(String text) {
                talkDone();
                Sessions.Session ses = sessions.current;
                // (another chat was opened meanwhile: the words were for the first one, and go nowhere else, not even
                // into the other's box: an incognito chat's words would end up there)
                if (origin != null && ses != origin) return;
                if (Voice.takeInterrupted()) { // (cut off: kept in the box, not sent)
                    keepInBox(text);
                    return;
                }
                if (!assist && Voice.doubt() != null) { // words may be missing: kept, not sent
                    keepUnsure(text);
                    return;
                }
                if (ses == null) {
                    ses = hub.create(Prefs.backend(svc));
                    hub.select(ses);
                }
                sentAt = SystemClock.uptimeMillis();
                SpokenAsk.heard(text);
                String e = hub.sendFromUser(ses, text, null, null, null); // (as typed: see send)
                if (e != null) {
                    toast(e);
                    keepInBox(text); // (refused: the words wait in the chat's box, as typed ones would)
                } else if (assist) watchAssistReply(ses);
            }

            @Override
            public void onEnd(String message) {
                talkDone();
                if (message != null) toast(message);
            }

            @Override
            public void onLevel(float level) {
                if (waves != null) waves.level(level);
            }

            @Override
            public void onStatus(String status) {
                if (waves != null) waves.setLive(status == null);
                noteStatus(status == null ? svc.getString(R.string.bubble_listening) : status);
            }
        };
        // (the assistant stays as before: sent when you pause)
        String err = assist ? Voice.listen(svc, talking) : listenOn(talking);
        if (err != null) {
            toast(err);
            return;
        }
        talkListening = true;
        talkLocked = locked;
        noteListening = true; // the pill shows what's heard
        applyEnabled(); // (kept out of Maya's own screens until now: it's up while it listens)
        noteStatus(svc.getString(Voice.notReady() ? R.string.maya_voice_one_moment : R.string.bubble_listening));
        showWaves(true);
    }

    /** Words that may be incomplete: into the box, opening the chat for it, and said so. */
    private void keepUnsure(String text) {
        if (!locked && !expanded) expand();
        if (input != null) keepInBox(text);
        else if (!text.trim().isEmpty()) setAside(text.trim());
        toast(svc.getString(Voice.doubtMessage(text)));
    }

    /** Words heard hands-free when the listening was cut off (the chat left, the length limit): a draft, after the box's. */
    private void keepInBox(String text) {
        if (input == null || text == null || text.trim().isEmpty()) return;
        String was = input.getText().toString().trim();
        if (SpokenAsk.matches(was) || spokenHere(was)) was = "";
        else if (!was.isEmpty() && setAside(was)) was = "";
        putInput(was.isEmpty() ? text.trim() : was + " " + text.trim());
        SpokenAsk.heard(was, input.getText().toString());
        if (was.isEmpty()) noteSpoken(input.getText().toString());
        input.setSelection(input.length());
    }

    private void talkDone() {
        talkListening = false;
        talkLocked = false;
        showWaves(false);
        noteDone();
        applyEnabled(); // (kept up only while it listened, it may go now)
    }

    /** Talk mode ends now: the bubble went away (hidden, dragged onto ✕, the screen locked) while it listened. */
    private void stopTalk() {
        if (talkListening) Voice.stopListening(); // (its listener's onEnd ends talk mode)
        if (talkListening || waves != null) talkDone();
    }

    /**
     * The waves show only while the bubble really listens: the recognizer can end without a word to its listener
     * (taken by another app, an error), and then they stayed on screen (issue #71). Checked once a second.
     */
    private final Runnable wavesWatch = new Runnable() {
        @Override
        public void run() {
            if (waves == null) return;
            if (!Voice.listening()) {
                talkDone();
                return;
            }
            root.postDelayed(this, 1000);
        }
    };

    /** The waves' own small window, centred under the bubble's face; touches go through it. */
    private void showWaves(boolean on) {
        if (!on) {
            if (waves != null) {
                waves.setVisibility(View.GONE);
                try {
                    wm.removeView(waves);
                } catch (Exception ignored) {
                }
                waves = null;
            }
            return;
        }
        showWaves(false);
        waves = new VoiceWaves(svc);
        waves.setLive(true);
        int w = dp(150), h = dp(44);
        int[] loc = new int[2];
        face.getLocationOnScreen(loc);
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(w, h,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.START;
        p.x = Math.max(0, Math.min(screen().width() - w, loc[0] + face.getWidth() / 2 - w / 2));
        p.y = loc[1] + face.getHeight() + dp(8);
        wm.addView(waves, p);
        root.removeCallbacks(wavesWatch);
        root.postDelayed(wavesWatch, 1500); // (the recognizer gets a moment to start)
    }

    /** Moves the waves along when the bubble is dragged or snaps to an edge while listening. */
    private void followWaves() {
        if (waves == null) return;
        face.postOnAnimation(() -> {
            if (waves == null) return;
            WindowManager.LayoutParams p = (WindowManager.LayoutParams) waves.getLayoutParams();
            int[] loc = new int[2];
            face.getLocationOnScreen(loc);
            p.x = Math.max(0, Math.min(screen().width() - p.width, loc[0] + face.getWidth() / 2 - p.width / 2));
            p.y = loc[1] + face.getHeight() + dp(8);
            try {
                wm.updateViewLayout(waves, p);
            } catch (Exception ignored) {
            }
        });
    }

    private void noteStatus(String s) {
        pill.setText(s);
        pill.setVisibility(View.VISIBLE);
    }

    private void noteDone() {
        noteListening = false;
        refreshStatus();
        applyEnabled(); // (dictated over one of Maya's screens: it stayed up for that)
    }

    /** Talk in the bubble: tap, speak, it sends when you stop. Tap again to send right away. */
    // ------------------------------------------------- Uthe mic by hand

    private TextView langChip;
    /** The model chip's box: while the mic is held, the red mic, the time and the slide hint show in it. */
    private FrameLayout heldBox;
    /** The composer's row of buttons (under the text), and what paints its Send. */
    private View composerRow;
    private Runnable paintSendNow;
    private View attachButton;

    private UnsentLine unsentLine;

    private void showUnsent() {
        if (unsentLine == null) return;
        unsentLine.show(sessions.current == null ? "" : UnsentLine.read(svc, sessions.current.id));
    }

    private void resumeUnsent() {
        Sessions.Session s = sessions.current;
        if (s == null || input == null) return;
        String back = UnsentLine.read(svc, s.id), now = input.getText().toString().trim();
        if (back.isEmpty()) return;
        if (now.isEmpty()) UnsentLine.drop(svc, s.id);
        else UnsentLine.keep(svc, s.id, s.incognito, now);
        putInput(back);
        input.setSelection(input.length());
        showUnsent();
    }

    private boolean spokenHere(String box) {
        return sessions.current != null && UnsentLine.wasSpoken(svc, sessions.current.id, box);
    }

    private void noteSpoken(String box) {
        Sessions.Session s = sessions.current;
        if (s != null && !box.trim().isEmpty()) UnsentLine.spoke(svc, s.id, s.incognito, box);
    }

    /** Before spoken words go into the box: typed text is set aside, earlier spoken words are replaced. */
    private boolean setAside(String text) {
        Sessions.Session s = sessions.current;
        if (s == null) return false;
        UnsentLine.keep(svc, s.id, s.incognito, text);
        showUnsent();
        return true;
    }

    private final ManualMic manualMic = new ManualMic(new ManualMic.Host() {
        @Override
        public android.content.Context context() {
            return svc;
        }

        @Override
        public String draft() {
            return input.getText().toString();
        }

        @Override
        public void setDraft(String text) {
            putInput(text);
            input.setSelection(input.length());
        }

        @Override
        public android.widget.EditText box() {
            return input;
        }

        @Override
        public boolean spokeBefore(String box) {
            return spokenHere(box);
        }

        @Override
        public void spoke(String box) {
            noteSpoken(box);
        }

        @Override
        public boolean setAside(String typed) {
            return Bubble.this.setAside(typed);
        }

        @Override
        public void send() {
            Bubble.this.send();
        }

        @Override
        public void showRecording(boolean on, boolean held) {
            if (on && voiceBar.getVisibility() != View.VISIBLE) voiceBar.begin(null);
            if (on && !held) hideKeyboard(); // held, the keyboard stays: it goes only once locked (or on a tap)
            ManualMic.composerHeld(on && held, modelChip, attachButton, langChip);
            // Codex's live button: gone at once while the mic records (no fading, no row moving), back once sent or deleted
            if (live != null) ManualMic.hideAtOnce(live, on, CodexLive.available(svc, sessions.current));
            ManualMic.squash(input, on && held);
            voiceBar.hold(on && held);
            ManualMic.place(voiceBar, composer, composerRow, on, held);
            if (on) paintSendNow.run(); // (Send beside the mic out of sight while it records)
            else {
                micIdle();
                paintSendNow.run();
            }
        }

        @Override
        public VoiceBar bar() {
            return voiceBar;
        }

        @Override
        public void toast(String s) {
            Bubble.this.toast(s);
        }

        @Override
        public boolean micReady() {
            if (Voice.micAllowed(svc)) return true;
            // only an activity can ask for the microphone permission
            Bubble.this.toast(svc.getString(R.string.bubble_allow_mic_tap_mic));
            svc.startActivity(new android.content.Intent(svc, MayaHomeActivity.class)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("askMic", true));
            collapse();
            return false;
        }
    });

    private void paintLang() {
        if (langChip == null) return;
        String[] langs = Prefs.voiceLangs(svc).split(",");
        String cur = Prefs.voiceLang(svc);
        langChip.setText(cur.split("-")[0].toUpperCase(java.util.Locale.ROOT));
        langChip.setContentDescription(svc.getString(R.string.voice_bar_language, Voice.languageName(cur)));
        langChip.setVisibility(langs.length > 1 ? View.VISIBLE : View.GONE);
        if (paintSendNow != null) paintSendNow.run(); // (with something written, Send stands there instead)
    }

    private void nextLanguage() {
        String[] langs = Prefs.voiceLangs(svc).split(",");
        String cur = Prefs.voiceLang(svc);
        int i = java.util.Arrays.asList(langs).indexOf(cur);
        String next = langs[(i + 1) % langs.length];
        Prefs.setVoiceLang(svc, next);
        paintLang();
        toast(Voice.languageName(next));
    }

    private void toggleMic() {
        CodexLive.stopSpeech(); // the mic button was tapped: stop speech at once
        if (Voice.listening()) {
            Voice.finishListening();
            return;
        }
        if (!Voice.micAllowed(svc)) {
            // only an activity can ask for the microphone permission
            toast(svc.getString(R.string.bubble_allow_mic_tap_mic));
            svc.startActivity(new android.content.Intent(svc, MayaHomeActivity.class)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("askMic", true));
            collapse();
            return;
        }
        final String before = input.getText().toString().trim();
        final Sessions.Session origin = sessions.current; // (what is said goes to the chat it was said in, or nowhere)
        hideKeyboard();
        showVoiceBar(true);
        String err = Voice.listen(svc, new Voice.Listener() {
            @Override
            public void onPartial(String text) {
                voiceBar.setHeard(text);
            }

            @Override
            public void onFinal(String text) {
                if (sessions.current != origin) { // another chat is shown now
                    micIdle();
                    return;
                }
                // the box's own words are not sent along: typed ones are set aside
                String left = before;
                if (!left.isEmpty() && (SpokenAsk.matches(left) || spokenHere(left) || setAside(left))) left = "";
                putInput(left.isEmpty() ? text : left + " " + text);
                SpokenAsk.heard(left, input.getText().toString());
                if (left.isEmpty()) noteSpoken(input.getText().toString());
                micIdle();
                if (!Voice.takeInterrupted()) send(); // Interrupted, it stays a draft
            }

            @Override
            public void onEnd(String message) {
                micIdle();
                if (message != null) toast(message);
            }

            @Override
            public void onLevel(float level) {
                voiceBar.level(level);
            }

            @Override
            public void onStatus(String status) {
                voiceBar.setState(status);
            }
        });
        if (err != null) {
            showVoiceBar(false);
            toast(err);
        }
    }

    private void micIdle() {
        if (voiceBar != null) showVoiceBar(false);
        paintLang();
        mic.setBackground(ManualMic.idleCircle()); // A circle as big as Send's, the theme's colour
        mic.setImageTintList(android.content.res.ColorStateList.valueOf(ManualMic.symbol(st)));
        paintHint();
    }

    private void stop() {
        CodexLive.stopSpeech(); // Stop stops speech at once, even with nothing running
        // (a chat with a team: its members may work while its own agent doesn't; Stop stops them too)
        if (!Team.working(hub, sessions.current)) toast(svc.getString(R.string.bubble_nothing_running_chat));
        else hub.stop(sessions.current);
    }

    private void newChat(String backend) {
        hub.create(backend, true, pickDev);
        showingList = false;
        renderCurrent();
    }

    private void deleteChat(Sessions.Session ses) {
        sessionRowCache.remove(ses.id);
        listRefresh.invalidate();
        hub.delete(ses);
        renderCurrent();
        if (showingList && expanded) renderSessionListNow(true);
    }

    /** Whether the waiting card belongs in the panel view showing right now (never over New chat, lists or another chat). */
    private boolean cardShownHere() {
        return CardLayout.cardVisibleInPanel(pendingConfirm != null,
                cardChat == null ? null : cardChat.id,
                sessions == null || sessions.current == null ? null : sessions.current.id,
                showingList);
    }

    private void syncCardVisibility() {
        if (confirmCard == null) return;
        boolean show = cardShownHere();
        if (!show && changing) {
            saveChangeForHide();
        } else if (show && !changing && shownCard != null && shownCard.saved.changeOpen) {
            restoreSavedChange(shownCard);
        }
        int want = show ? View.VISIBLE : View.GONE;
        if (confirmCard.getVisibility() != want) {
            confirmCard.setVisibility(want);
            if (show && cardShell != null) cardShell.sync();
        }
        syncCountdown();
    }

    /** The chats list or the new-chat picker is showing: no composer, like the app's Chats tab. */
    private void showListMode() {
        listScroll.setVisibility(showingList ? View.VISIBLE : View.GONE);
        scrollFrame.setVisibility(showingList ? View.GONE : View.VISIBLE);
        if (composer != null && voiceBar != null && voiceBar.getVisibility() != View.VISIBLE) {
            composer.setVisibility(showingList ? View.GONE : View.VISIBLE);
        }
        syncCardVisibility();
        paintStateBox();
        paintLive();
    }

    /** Over the message box, from the chat's state; the state it was drawn for. */
    private LinearLayout stateBox;
    private String stateKey;
    /** The state's scroll view, capped by CardViews.Panel when an open card or composer needs the room. */
    private ScrollView stateScroll;

    /** Cache key for {@link #paintStateBox()} including the chat's waiting list and paused state. */
    static String stateBoxKey(Sessions.Session ses, boolean recheck, boolean autoApplies) {
        StringBuilder key = new StringBuilder(ses.id).append('|').append(recheck).append('|').append(ses.interrupted)
                .append('|').append(ses.running).append('|').append(ses.pendingFreeCheck)
                .append('|').append(ses.pendingFreeCheckFailed).append('|').append(ses.pendingFreeCheckError)
                .append('|').append(ses.hasPendingContinuation()).append('|').append(ses.pendingSends.size())
                .append('|').append(ses.brainName()).append('|').append(ses.autoWaitAt)
                .append('|').append(ses.autoTriedAt).append('|').append(ses.autoWaitAt != 0 && autoApplies);
        for (FreeModels.SavedSend ps : ses.pendingSends) {
            key.append('|').append(ps.id).append(':').append(ps.state.wire()).append(':').append(ps.reason);
        }
        for (Schedules.Later l : ses.later) key.append('|').append(l.id).append('@').append(l.at);
        synchronized (ses.jobQueue) {
            key.append('|').append(JobWait.listKey(ses.jobQueue, ses.jobQueuePaused));
        }
        return key.toString();
    }

    /**
     * What the chat screen shows over its message box from the chat's state, in its order (ChatCards): a rule's Check
     * again, the card of a run Android cut off, Auto waiting for a free agent, the messages scheduled for later (a tap
     * opens the chat, where the whole message shows). Drawn again only when that state changes; not with the list.
     */
    private void paintStateBox() {
        if (stateBox == null) return;
        if (showingList || cardOnly) {
            stateScroll.setVisibility(View.GONE);
            return;
        }
        Sessions.Session ses = sessions.current;
        boolean recheck = Triggers.canRecheck(svc, ses);
        String key = stateBoxKey(ses, recheck, Auto.applies(svc, ses));
        if (!key.equals(stateKey)) {
            stateKey = key;
            stateBox.removeAllViews();
            if (recheck) stateBox.addView(ChatCards.recheck(svc, ses, st), ChatCards.recheckParams(svc, st));
            for (View card : new View[]{ChatCards.interrupted(svc, hub, ses, st), ChatCards.autoWait(svc, hub, ses, st)}) {
                if (card == null) continue;
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                p.bottomMargin = dp(8);
                stateBox.addView(card, p);
            }
            ChatCards.later(svc, ses, stateBox, l -> openInApp(false), st);
        }
        stateScroll.setVisibility(!showingList && !cardOnly && stateBox.getChildCount() > 0 ? View.VISIBLE : View.GONE);
    }

    /** "+": pick the agent for a new chat, as in the app's New chat sheet. */
    private boolean picking;

    /** The picker's Linux tools switch: the Settings default each time it opens. */
    private boolean pickDev;

    /** The chip: pick this chat's model and effort (the next message uses them). */
    private boolean pickingModel;

    private void showModelPicker() {
        hideKeyboard();
        boolean wasShowing = showingList;
        showingList = true;
        picking = false;
        pickingModel = true;
        if (!wasShowing) checkBackground(true);
        showListMode();
        updateViewing();
        renderSessionListNow(true);
        updateHeader();
    }

    private void closePicker() {
        pickingModel = false;
        showingList = false;
        renderCurrent();
        updateHeader();
    }

    private void renderModelPicker() {
        final Sessions.Session ses = sessions.current;
        TextView note = st.text(svc, svc.getString(R.string.bubble_model_note), 13f, 400, st.text2);
        note.setPaddingRelative(dp(8), dp(4), dp(8), dp(10));
        sessionList.addView(note);
        String[][] efforts = Models.efforts(ses);
        if (efforts != null) {
            TextView el = st.label(svc, svc.getString(R.string.bubble_effort), 13f, st.text2);
            el.setPaddingRelative(dp(8), dp(4), 0, dp(2));
            sessionList.addView(el);
            TextView es = st.text(svc, svc.getString(R.string.bubble_effort_note), 13f, 400, st.text2);
            es.setPaddingRelative(dp(8), 0, dp(8), dp(8));
            sessionList.addView(es);
            LinearLayout seg = st.segmented(svc, efforts, ses.effort, v -> {
                hub.setEffort(ses, v);
                closePicker();
            });
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            sp.leftMargin = sp.rightMargin = dp(4);
            sessionList.addView(seg, sp);
        }
        TextView ml = st.label(svc, svc.getString(R.string.bubble_model), 13f, st.text2);
        ml.setPaddingRelative(dp(8), dp(16), 0, dp(4));
        sessionList.addView(ml);
        final boolean auto = Auto.applies(svc, ses);
        if (Auto.eligible(svc, ses)) { // Auto (issue #32): its agents are ticked on the chat's own screen
            LinearLayout r = listRow();
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPaddingRelative(dp(8), dp(10), dp(8), dp(10));
            r.addView(pickerRadio(auto), new LinearLayout.LayoutParams(dp(22), dp(22)));
            LinearLayout t = new LinearLayout(svc);
            t.setOrientation(LinearLayout.VERTICAL);
            t.setPaddingRelative(dp(14), 0, 0, 0);
            LinearLayout tr = new LinearLayout(svc);
            tr.setGravity(Gravity.CENTER_VERTICAL);
            tr.addView(st.title(svc, svc.getString(R.string.auto_name), 15f));
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            tp.setMarginStart(dp(8));
            tr.addView(st.freeTag(svc), tp);
            t.addView(tr);
            t.addView(st.text(svc, svc.getString(R.string.auto_row_help), 13f, 400, st.text2));
            r.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            r.setOnClickListener(v -> {
                if (!auto) {
                    if (!Auto.anyReady(svc)) {
                        android.widget.Toast.makeText(svc, R.string.auto_none_set_up, android.widget.Toast.LENGTH_LONG).show();
                        return;
                    }
                    hub.setAuto(ses, true);
                }
                closePicker();
            });
            sessionList.addView(r, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        Models.refresh(svc, () -> { // a service's list changed meanwhile: the picker again, with it
            if (pickingModel) {
                listRefresh.invalidate();
                scheduleSessionListRefresh();
            }
        });
        java.util.List<String[]> options = Models.options(ses.backend, true);
        Ui.Rows rows = new Ui.Rows(svc, sessionList, options.size(), 0);
        for (final String[] o : options) {
            if (o[0] == null) { // a service's models
                TextView sl = st.label(svc, o[1], 13f, st.text2);
                sl.setPaddingRelative(dp(8), dp(14), 0, dp(2));
                rows.head(sl);
                continue;
            }
            boolean on = !auto && o[0].equals(ses.model);
            rows.add(Ui.modelKey(o), on, () -> {
            LinearLayout r = listRow();
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPaddingRelative(dp(8), dp(10), dp(8), dp(10));
            r.addView(pickerRadio(on), new LinearLayout.LayoutParams(dp(22), dp(22)));
            LinearLayout t = new LinearLayout(svc);
            t.setOrientation(LinearLayout.VERTICAL);
            t.setPaddingRelative(dp(14), 0, 0, 0);
            t.addView(st.title(svc, o[1], 15f));
            st.modelDetail(svc, t, ses.backend, o[0], Models.defaultHint(ses));
            r.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            r.setOnClickListener(v -> {
                if (auto || !o[0].equals(ses.model)) hub.setModel(ses, o[0]); // (picked by hand: Auto is off)
                closePicker();
            });
            return r;
            });
        }
        rows.done();
    }

    private LinearLayout listRow() {
        LinearLayout r = MayaLook.row(svc, 0);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setBackgroundResource(Ui.ripple(svc, false));
        return r;
    }

    /** A picker row's round mark, filled when it is the chat's. */
    private View pickerRadio(boolean on) {
        return st.radio(svc, on);
    }

    /** The list of agents for a new chat; with one agent set up, the chat itself (issue #106) unless the list is asked for;
     *  with several, the user's choice skips the list for the default agent (#141), the list a long press away. */
    private void showNewChat(boolean list) {
        hideKeyboard();
        String only = list ? null : SetupState.onlyReady(svc);
        if (only != null) {
            pickDev = Prefs.devMode(svc);
            picking = pickingModel = false;
            newChat(only);
            updateViewing();
            updateHeader();
            return;
        }
        if (!list && Prefs.newChatDefaultAgent(svc) && SetupState.signedIn(svc, Prefs.backend(svc))) {
            pickDev = Prefs.devMode(svc);
            picking = pickingModel = false;
            newChat(Prefs.backend(svc));
            updateViewing();
            updateHeader();
            return;
        }
        boolean wasShowing = showingList;
        showingList = true;
        pickingModel = false;
        picking = true;
        pickDev = Prefs.devMode(svc);
        if (!wasShowing) checkBackground(true);
        showListMode();
        updateViewing();
        renderSessionListNow(true);
        updateHeader();
    }

    // ------------------------------------------------------------ sessions

    private void toggleSessionList() {
        boolean wasShowing = showingList;
        showingList = !showingList || picking || pickingModel;
        picking = false;
        pickingModel = false;
        if (showingList) hideKeyboard();
        if (showingList && !wasShowing) checkBackground(true);
        showListMode();
        updateViewing();
        if (showingList) renderSessionListNow(false);
        else cancelSessionListRefresh();
        updateHeader();
    }

    private void cancelSessionListRefresh() {
        if (root != null) root.removeCallbacks(sessionListTick);
        listRefresh.cancel();
    }

    private void scheduleSessionListRefresh() {
        long delay = listRefresh.scheduleDelay(SystemClock.uptimeMillis(), expanded && showingList && !removed);
        if (delay < 0L || root == null) return;
        root.removeCallbacks(sessionListTick);
        if (delay == 0L) root.post(sessionListTick);
        else root.postDelayed(sessionListTick, delay);
    }

    private String lastMessagePreview(Sessions.Session ses) {
        if (ses.running) return "";
        for (int i = ses.messages.size() - 1; i >= 0; i--) {
            Sessions.Msg m = ses.messages.get(i);
            if ((m.kind == Kind.MAYA || m.kind == Kind.USER) && !m.preview().isEmpty()) {
                return (m.kind == Kind.USER ? "U:" : "M:") + m.preview();
            }
        }
        return "";
    }

    private void renderSessionListNow(boolean force) {
        cancelSessionListRefresh();
        if (sessionList == null) return;
        long now = SystemClock.uptimeMillis();
        if (pickingModel) {
            Sessions.Session cur = sessions.current;
            String key = "model|" + (cur == null ? "" : cur.id + "|" + cur.backend + "|" + cur.model
                    + "|" + cur.effort + "|" + cur.auto);
            if (!listRefresh.shouldDraw(key, force, now)) return;
            sessionList.removeAllViews();
            renderModelPicker();
            return;
        }
        if (picking) {
            StringBuilder kb = new StringBuilder("new|").append(pickDev).append('|').append(linuxInstalled)
                    .append('|').append(Prefs.backend(svc));
            for (Account acc : Account.ALL) kb.append('|').append(Prefs.agentState(svc, acc.agent));
            if (!listRefresh.shouldDraw(kb.toString(), force, now)) return;
            sessionList.removeAllViews();
            renderNewChat();
            return;
        }
        // the Chats tab's order: working, pinned, then recent ones (only 30 of those: there's no limit on chats). A
        // chat a card waits in that isn't listed goes on top, as the panel has no Waiting section. Drafts come from
        // the last background load so drawing never reads SharedPreferences on the main thread.
        MainActivity.ChatLists lists = new MainActivity.ChatLists(sessions, this, listDrafts);
        java.util.List<Sessions.Session> list = new java.util.ArrayList<>(lists.working);
        list.addAll(lists.pinned);
        list.addAll(lists.recent.subList(0, Math.min(30, lists.recent.size())));
        java.util.List<Sessions.Session> waiting = new java.util.ArrayList<>();
        for (Sessions.Session s : sessions.all) if (s.parent.isEmpty() && waitingIn(s) && !list.contains(s)) waiting.add(s);
        list.addAll(0, waiting);
        java.util.List<String> ids = new java.util.ArrayList<>(list.size());
        java.util.List<String> sigs = new java.util.ArrayList<>(list.size());
        for (Sessions.Session ses : list) {
            ids.add(ses.id);
            sigs.add(chatRowSignature(System.identityHashCode(ses), ses.label(), ses.pinned, ses.archived,
                    ses.schedule != null, ses.unread, ses.running, ses.updated, MainActivity.ago(ses.updated),
                    ses.backend, Models.shownModel(ses), ses.status, waitingIn(ses), ses.messages.size(),
                    lastMessagePreview(ses)) + "|" + draftSignature(listDrafts.get(ses.id)));
        }
        String key = chatListKey(ids, sigs);
        if (!listRefresh.shouldDraw(key, force, now)) return;
        java.util.Set<String> used = new java.util.HashSet<>(list.size());
        java.util.List<View> rows = new java.util.ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            Sessions.Session ses = list.get(i);
            String sig = sigs.get(i);
            used.add(ses.id);
            Object[] had = sessionRowCache.get(ses.id);
            View row;
            if (had != null && sig.equals(had[0])) {
                row = (View) had[1];
            } else {
                row = chatRow(ses);
                sessionRowCache.put(ses.id, new Object[]{sig, row});
            }
            rows.add(row);
        }
        sessionRowCache.keySet().retainAll(used);
        boolean sameOrder = sessionList.getChildCount() == rows.size();
        for (int i = 0; sameOrder && i < rows.size(); i++) {
            if (sessionList.getChildAt(i) != rows.get(i)) sameOrder = false;
        }
        if (!sameOrder) {
            sessionList.removeAllViews();
            for (View row : rows) {
                if (row.getParent() instanceof android.view.ViewGroup) {
                    ((android.view.ViewGroup) row.getParent()).removeView(row);
                }
                sessionList.addView(row, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            }
        }
    }

    /** A chat as the app's Chats tab shows it: agent tile, then the tab's own row text (MainActivity.chatColumn). */
    private View chatRow(final Sessions.Session ses) {
        LinearLayout r = listRow();
        r.setPaddingRelative(dp(8), dp(12), dp(8), dp(12));
        r.addView(st.agentTile(svc, ses.backend));
        r.addView(chatColumn(ses, listDrafts.get(ses.id)), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        r.setOnClickListener(v -> {
            hub.select(ses);
            showingList = false;
            renderCurrent();
        });
        // long-press to delete, as in the app (asked right in the row: the bubble can't show a dialog)
        r.setOnLongClickListener(v -> {
            vibrate(20);
            sessionRowCache.remove(ses.id);
            listRefresh.invalidate();
            r.removeAllViews();
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.addView(st.text(svc, svc.getString(R.string.bubble_delete_chat), 15f, 400, st.text), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            Button cancel = actionButton(svc.getString(android.R.string.cancel), st.card);
            cancel.setOnClickListener(x -> renderSessionListNow(true));
            r.addView(cancel);
            Button del = actionButton(svc.getString(R.string.bubble_delete), st.errSoft);
            del.setTextColor(st.err);
            del.setOnClickListener(x -> deleteChat(ses));
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            dlp.setMarginStart(dp(8));
            r.addView(del, dlp);
            r.setOnClickListener(null);
            r.setOnLongClickListener(null);
            return true;
        });
        return r;
    }

    /** A chat row's text in Maya's bubble palette (same order and words as the app's Chats tab). */
    private LinearLayout chatColumn(Sessions.Session ses, ChatActivity.Draft draft) {
        LinearLayout col = new LinearLayout(svc);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPaddingRelative(dp(14), 0, 0, 0);
        LinearLayout first = new LinearLayout(svc);
        first.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = Ui.single(st.title(uiCtx(), MainActivity.chatRowTitle(ses, draft), 15f));
        first.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        if (ses.pinned && !ses.archived) {
            ImageView pin = Ui.icon(svc, R.drawable.ms_push_pin, st.muted, 14);
            pin.setContentDescription(svc.getString(R.string.chat_pinned_marker));
            LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(dp(14), dp(14));
            pp.setMarginStart(dp(8));
            first.addView(pin, pp);
        }
        if (ses.schedule != null) {
            ImageView clock = Ui.icon(svc, R.drawable.ms_schedule, st.muted, 14);
            clock.setContentDescription(svc.getString(R.string.schedule_marker));
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(14), dp(14));
            cp.setMarginStart(dp(8));
            first.addView(clock, cp);
        }
        TextView time = st.monoText(uiCtx(), MainActivity.ago(ses.updated), 12f, st.muted);
        time.setPaddingRelative(dp(8), 0, 0, 0);
        first.addView(time);
        if (ses.unread) {
            View d = Ui.dot(svc, st.accent, 8);
            ((LinearLayout.LayoutParams) d.getLayoutParams()).setMarginStart(dp(6));
            first.addView(d);
        }
        col.addView(first, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        TextView meta = Ui.single(st.text(uiCtx(), "", 12f, 400, st.text2));
        android.text.SpannableStringBuilder mb = new android.text.SpannableStringBuilder(Account.nameOf(ses.backend) + " · ");
        int ms = mb.length();
        mb.append(Models.shownModel(ses).toLowerCase(Ui.locale(svc)));
        mb.setSpan(new android.text.style.TypefaceSpan(Ui.mono(svc, 400)), ms, mb.length(), 0);
        meta.setText(mb);
        meta.setPaddingRelative(0, dp(2), 0, 0);
        col.addView(meta);
        if (ses.running) {
            TextView s = Ui.single(st.monoText(uiCtx(), waitingIn(ses) ? svc.getString(R.string.main_chat_waiting)
                    : ses.status.isEmpty() ? svc.getString(R.string.main_chat_working) : ses.status, 12f, st.accentText));
            s.setPaddingRelative(0, dp(4), 0, dp(6));
            col.addView(s);
            col.addView(thinBar());
        } else {
            String last = "";
            if (MainActivity.showsKeptDraft(ses, draft)) {
                last = MainActivity.draftLine(svc, draft);
            } else {
                for (int i = ses.messages.size() - 1; i >= 0; i--) {
                    Sessions.Msg m = ses.messages.get(i);
                    if ((m.kind == Kind.MAYA || m.kind == Kind.USER) && !m.preview().isEmpty()) {
                        String preview = Ui.linkText(m.preview()).replace('\n', ' ');
                        last = m.kind == Kind.USER ? svc.getString(R.string.main_chat_last_you, preview) : preview;
                        break;
                    }
                }
            }
            if (!last.isEmpty()) {
                TextView l = st.text(uiCtx(), last, 14f, 400, st.text2);
                l.setLineSpacing(0, 1.1f);
                l.setMaxLines(2);
                l.setEllipsize(TextUtils.TruncateAt.END);
                l.setPaddingRelative(0, dp(4), 0, 0);
                col.addView(l);
            }
        }
        return col;
    }

    private View thinBar() {
        View bar = new View(svc);
        bar.setBackground(rounded(st.line, 2, 0, 0));
        bar.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(2)));
        return bar;
    }

    /** The agents for a new chat, like the app's New chat sheet (the ones not set up open their setup). */
    private void renderNewChat() {
        TextView h = st.title(svc, svc.getString(R.string.bubble_new_chat), 19f);
        h.setPaddingRelative(dp(8), dp(8), 0, dp(8));
        sessionList.addView(h);
        LinearLayout sw = st.switchRow(svc, svc.getString(R.string.chat_linux_tools),
                svc.getString(R.string.chat_linux_tools_info), pickDev, on -> pickDev = on);
        sw.setPaddingRelative(dp(8), dp(4), dp(8), dp(12));
        sessionList.addView(sw, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        final boolean hasLinux = linuxInstalled;
        final String autoAgent = hasLinux ? Auto.firstAgent(svc) : null;
        if (autoAgent != null) { // Auto (issue #32): free agents, one after the other
            LinearLayout r = listRow();
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPaddingRelative(dp(8), dp(12), dp(8), dp(12));
            r.addView(st.iconTile(svc, R.drawable.ms_auto_awesome));
            LinearLayout t = new LinearLayout(svc);
            t.setOrientation(LinearLayout.VERTICAL);
            t.setPaddingRelative(dp(14), 0, 0, 0);
            LinearLayout tr = new LinearLayout(svc);
            tr.setGravity(Gravity.CENTER_VERTICAL);
            tr.addView(st.title(svc, svc.getString(R.string.auto_name), 15f));
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            tp.setMarginStart(dp(8));
            tr.addView(st.freeTag(svc), tp);
            t.addView(tr);
            t.addView(st.text(svc, svc.getString(R.string.auto_new_chat_sub), 13f, 400, st.text2));
            r.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            r.addView(Ui.icon(svc, R.drawable.ms_chevron_right, st.muted, 22));
            r.setOnClickListener(v -> {
                picking = false;
                newChat(autoAgent);
                hub.setAuto(sessions.current, true);
            });
            sessionList.addView(r, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        String def = Prefs.backend(svc);
        for (Account acc : Account.ALL) {
            String agentState = Prefs.agentState(svc, acc.agent);
            boolean ready = hasLinux && "SIGNED_IN".equals(agentState);
            boolean inst = hasLinux && agentState != null && !"NEED_INSTALL".equals(agentState);
            LinearLayout r = listRow();
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPaddingRelative(dp(8), dp(12), dp(8), dp(12));
            if (!ready) r.setAlpha(0.45f);
            r.addView(st.agentTile(svc, acc.agent));
            LinearLayout t = new LinearLayout(svc);
            t.setOrientation(LinearLayout.VERTICAL);
            t.setPaddingRelative(dp(14), 0, 0, 0);
            LinearLayout tr = new LinearLayout(svc);
            tr.setGravity(Gravity.CENTER_VERTICAL);
            tr.addView(st.title(svc, acc.name(), 15f));
            if (acc.agent.equals(def)) {
                TextView tag = st.monoText(svc, svc.getString(R.string.bubble_agent_default), 11f, st.accentText);
                tag.setPaddingRelative(dp(6), dp(1), dp(6), dp(1));
                tag.setBackground(rounded(st.accentSoft, 6, 0, 0));
                LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                tp.setMarginStart(dp(8));
                tr.addView(tag, tp);
            }
            if (acc.freeTier()) {
                LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                tp.setMarginStart(dp(8));
                tr.addView(st.freeTag(svc), tp);
            }
            t.addView(tr);
            t.addView(st.text(svc, ready ? acc.tagline() : svc.getString(inst
                    ? R.string.bubble_agent_not_signed_in : R.string.bubble_agent_not_installed), 13f, 400, st.text2));
            r.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            r.addView(Ui.icon(svc, R.drawable.ms_chevron_right, st.muted, 22));
            r.setOnClickListener(v -> {
                picking = false;
                if (ready) {
                    newChat(acc.agent);
                } else {
                    collapse();
                    svc.startActivity(new android.content.Intent(svc, SignInActivity.class).putExtra("agent", acc.agent)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
                }
            });
            sessionList.addView(r, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
    }

    /**
     * Show the current chat's history in the panel. Another chat shows from its end; the same one drawn again (a note
     * taken back, a step that never came) keeps the place the user was reading at, as on the chat screen.
     */
    private void renderCurrent() {
        if (!showingList && sessions != null && sessions.current != null
                && pendingConfirm != null && cardChat != sessions.current && waitingIn(sessions.current)) {
            bringForwardForChat(sessions.current.id);
        }
        if (!showingList) picking = pickingModel = false;
        showListMode();
        final Sessions.Session drawn = renderedFor;
        final int y = scroll.getScrollY();
        messages.removeAllViews();
        closeMessageMenu();
        turns.clear();
        Sessions.Session before = typedIn, ses = sessions.current;
        if (before != ses) quoting.set(null); // (a quote belongs to the chat it was taken from)
        // words being dictated belong to the chat they were begun in: another chat shown ends that (the mic's own
        // recording keeps what it has in the box, see below; the panel's and talk's check their chat when they end)
        if (before != null && before != ses && manualMic.active()) manualMic.close();
        // Keep each chat's typed draft in the same store as ChatActivity (new and existing chats; incognito stays
        // in memory only; codes and passwords are never kept). Never overwrite drafts while answering a card.
        if (before != null && before != ses && !inCardAnswerMode()) {
            ChatActivity.saveKeptDraft(before.id, input.getText().toString());
            ChatActivity.flushKeptDrafts();
        }
        if ((before == null || before != ses) && !inCardAnswerMode()) {
            restoreDraftFor(ses);
        }
        renderedFor = typedIn = ses;
        removalsDrawn = ses.removals;
        emptyHint = null;
        if (ses.messages.isEmpty()) { // (the chat screen's words, Linux tools or not: see updateHeader)
            TextView hint = st.text(svc, ChatActivity.emptyHint(svc, ses), 14f, 400, st.text2);
            hint.setGravity(Gravity.CENTER);
            hint.setPaddingRelative(dp(24), dp(32), dp(24), 0);
            emptyHint = hint; // removed by the first message
            messages.addView(hint, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        // the latest ones; a long chat's earlier ones come a page at a time, as on the chat screen (another chat shows
        // from its latest page)
        if (drawn != ses) shownBack = Sessions.PAGE;
        int from = Math.max(0, ses.messages.size() - shownBack);
        View top = ChatActivity.earlierRows(svc, hub, ses, from, messages, this::showEarlier, n -> loadedEarlier(ses, n));
        earlier = from > 0 ? top : null;
        for (Sessions.Msg m : new java.util.ArrayList<>(ses.messages.subList(from, ses.messages.size()))) showMessage(m);
        syncTurns(); // (a run that is over: its turns fold)
        paintHint();
        updateViewing();
        refreshStatus();
        if (drawn != ses || pinned) scrollToEnd();
        else scroll.post(() -> scroll.scrollTo(0, y));
    }

    /** How far back the chat is shown: this many of its latest messages (more with each "Show earlier messages"). */
    private int shownBack = Sessions.PAGE;
    /** "Show earlier messages" over the chat, while there are more. */
    private View earlier;

    /** The page before the messages shown, drawn over them where the user reads, as on the chat screen. */
    private void showEarlier() {
        final int height = messages.getHeight(), y = scroll.getScrollY();
        shownBack += Sessions.PAGE;
        pinned = false; // (drawn from its end, the oldest would go again)
        renderCurrent();
        // stay on the message that was at the top: the earlier ones grow above it
        messages.post(() -> scroll.scrollTo(0, y + messages.getHeight() - height));
    }

    /** A chat's start brought back from its agent's record (n messages): drawn again from its end. */
    private void loadedEarlier(Sessions.Session ses, int n) {
        if (n == 0) Toast.makeText(svc, R.string.chat_earlier_none, Toast.LENGTH_SHORT).show();
        if (ses != renderedFor) return; // (another chat shows now: it comes when that one does)
        renderCurrent(); // (under the chats list too: the chat is as it is now when the user goes back to it)
        scrollToEnd();
    }

    private Sessions.Session renderedFor;
    /** What an empty chat says, until its first message (see renderCurrent). */
    private TextView emptyHint;
    /** The chat the message box is for. */
    private Sessions.Session typedIn;
    /** The shown chat's removals when it was drawn (Session.removals). */
    private int removalsDrawn;

    /** True while the bubble's input box is answering or changing a waiting card rather than composing a chat message. */
    private boolean inCardAnswerMode() {
        return changing || (asking && pendingConfirm != null && cardShownHere());
    }

    /** Persists the current chat's bubble draft (unless answering a card) and flushes kept drafts to storage. */
    void flushCurrentDraft() {
        if (sessions != null && sessions.current != null && input != null && !inCardAnswerMode()) {
            ChatActivity.saveKeptDraft(sessions.current.id, input.getText().toString());
        }
        ChatActivity.flushKeptDrafts();
        checkBackground(true);
    }

    /** Restores a chat's kept draft into the bubble's composer without firing user-typing side effects. */
    private void restoreDraftFor(Sessions.Session ses) {
        if (ses == null || input == null || inCardAnswerMode()) return;
        String kept = ChatActivity.cleanDraft(ChatActivity.keptDraft(ses.id));
        if (!kept.equals(input.getText().toString())) {
            putInput(kept);
            input.setSelection(kept.length());
        }
    }

    /**
     * Tell the hub which chat the open panel is showing, so its replies aren't marked unread. A chat shown starts its
     * agent if that takes a while, as the chat screen does when it opens (Account.warm: only Hermes, once a minute).
     */
    private void updateViewing() {
        Sessions.Session now = expanded && !showingList ? sessions.current : null;
        if (now == viewingSes) return;
        if (viewingSes != null) hub.setViewing(viewingSes, false);
        viewingSes = now;
        if (now == null) return;
        hub.setViewing(now, true);
        Account.HERMES.warm(svc, now.backend);
    }

    /** The bubble's speaker button matches the chat's: live voice's sound while live, else typed read-aloud. */
    private void paintSpeakerIcon() {
        if (speakerIcon == null) return;
        boolean live = CodexLive.on();
        boolean speak = live ? CodexLive.liveSound(svc) : SpokenAsk.aloud(svc, sessions.current);
        speakerIcon.setImageResource(speak ? R.drawable.ms_volume_up : R.drawable.ms_volume_off);
        speakerIcon.setImageTintList(android.content.res.ColorStateList.valueOf(speak ? st.accent : st.muted));
        speakerIcon.setContentDescription(svc.getString(live ? R.string.live_sound : R.string.chat_read_aloud));
    }

    private void updateHeader() {
        Sessions.Session ses = sessions.current;
        if (!expanded) { // painted as the panel opens (some of it reads files, Auto's routes, the rules)
            paintStrip(); // (what the engine's card kept from a run ends with it)
            return;
        }
        paintSpeakerIcon(); // (it can change on the chat screen too)
        header.setText(pickingModel ? svc.getString(R.string.bubble_model_effort_title)
                : picking ? svc.getString(R.string.bubble_new_chat)
                : showingList ? svc.getString(R.string.bubble_chats_title) : ses.label());
        subtitle.setText(Models.chip(ses));
        modelChip.setVisibility(showingList ? View.GONE : View.VISIBLE);
        renderHelpers(showingList ? null : ses);
        if (emptyHint != null && renderedFor == ses) {
            emptyHint.setText(ChatActivity.emptyHint(svc, ses));
            emptyHint.setTextColor(st.text2);
        }
        linuxTag.setVisibility(showingList ? View.GONE : View.VISIBLE);
        st.paintLinuxChip(svc, linuxTag, ses.dev);
        bgChip.setVisibility(!showingList && linuxInstalled ? View.VISIBLE : View.GONE);
        approvals.setVisibility(!showingList && hub.approvalsEditable(ses) ? View.VISIBLE : View.GONE);
        st.paintApprovals(svc, approvals, ses.approvals);
        paintBackgroundChip();
        checkBackground(false);
        paintStrip();
        paintStateBox();
        paintHint(); // (a run starting or ending, a card coming or going)
    }

    /**
     * The message box's hint as the chat screen's (ChatActivity.inputHint); while a question waits, Send answers it
     * here (see send), so the box says so.
     */
    private void paintHint() {
        if (input == null) return;
        boolean here = cardShownHere();
        boolean words = here && asking && DirectPhone.asksNewWords(svc, askOptions); // (nothing is sent by it)
        if (sendButton != null) sendButton.setContentDescription(svc.getString(words ? R.string.maya_direct_use : R.string.bubble_send));
        String hint = words ? svc.getString(R.string.maya_direct_write)
                : here && changing ? svc.getString(asking ? R.string.card_answer_hint : R.string.card_change_hint)
                : here && asking ? svc.getString(R.string.card_answer_hint)
                : ChatActivity.inputHint(svc, sessions.current);
        if (!android.text.TextUtils.equals(hint, input.getHint())) input.setHint(hint);
    }

    /**
     * The running strip, as the chat screen's line says it (WorkLine): only for this chat's own run or its team's
     * members at work (an agent driving the phone for another chat has the pill, the ring and the hold menu's Stop).
     * While a model on this phone works for the chat, the engine's card as the chat screen has it (EngineUi.ChatCard).
     * Painted again each second while the panel shows it, a few times a second while a model on this phone works.
     */
    private void paintStrip() {
        root.removeCallbacks(stripTick);
        Sessions.Session ses = sessions.current;
        Sessions.Session busy = WorkLine.busyMember(hub, ses);
        if (!expanded && EngineUi.ChatCard.reads(ses, busy)) return; // (painted as the panel opens: see expand)
        boolean working = !showingList && (ses.running || busy != null);
        nextBtn.setVisibility(WorkLine.showsNext(ses, busy) ? View.VISIBLE : View.GONE);
        // (each time, the list's too: what the card kept from a run ends with it, as on the chat screen; the line
        // stays while Next shows)
        boolean live = engineCard.paint(ses, busy, nextBtn.getVisibility() == View.VISIBLE, pendingChat() == ses);
        if (!working || cardOnly) {
            engineCard.view.setVisibility(View.GONE);
            live = false;
        }
        if (working && expanded && !live) { // (read only while the panel shows them: the engine's are from its log)
            java.util.List<Sessions.Session> crew = WorkLine.crew(hub, ses);
            String s = WorkLine.words(svc, hub, ses, WorkLine.line(svc, ses, busy), WorkLine.timed(ses, busy), crew);
            stripText.setText(s);
            strip.setContentDescription(s);
            stopBtn.setText(svc.getString(WorkLine.stopLabel(crew)));
        }
        strip.setVisibility(working && !live ? View.VISIBLE : View.GONE);
        // (from the run's start, not once the engine is busy: a model on this phone loading comes first)
        if (working && stripShows()) root.postDelayed(stripTick, Math.min(1000, WorkLine.tickMs(ses)));
    }

    /** The strip is in sight: the panel open with the chat (not the card on its own), the bubble not hidden. */
    private boolean stripShows() {
        return expanded && !cardOnly && !locked && root.getVisibility() == View.VISIBLE;
    }

    /** Open this chat in the app (with what's typed so far); attach: straight to the attachment sheet. */
    private void openInApp(boolean attach) {
        openInApp(attach, null);
    }

    /** files: attachments already in Maya's storage (pasted images), to go with the draft. */
    private void openInApp(boolean attach, java.util.ArrayList<String> files) {
        openInApp(attach, files, -1);
    }

    /** step: the message whose step opens on the whole screen there (its place in the chat), or -1. */
    private void openInApp(boolean attach, java.util.ArrayList<String> files, int step) {
        String raw = input.getText().toString();
        if (sessions != null && sessions.current != null && !inCardAnswerMode()) {
            ChatActivity.saveKeptDraft(sessions.current.id, raw);
            ChatActivity.flushKeptDrafts();
        }
        String draft = OtpCopy.isSensitiveDraft(null, raw) ? "" : quoting.around(raw); // (a quote goes along, as it would be sent)
        android.content.Intent i = ChatActivity.openIntent(svc, sessions.current.id);
        if (!draft.trim().isEmpty()) i.putExtra("draft", draft);
        if (attach) i.putExtra("attach", true);
        if (files != null) i.putStringArrayListExtra("files", files);
        if (step >= 0) i.putExtra("step", step);
        quoting.set(null);
        collapse();
        putInput("");
        svc.startActivity(i);
    }

    // ------------------------------------------------------- hub listener

    @Override
    public void onChatsChanged() {
        assistReplyCheck();
        // (or messages left the chat shown: a note taken back, a step that never came)
        if (renderedFor != sessions.current && !showingList
                || renderedFor != null && renderedFor.removals != removalsDrawn && !showingList) {
            renderCurrent();
            return;
        }
        paintLive();
        refreshStatus();
        // (a step's result, picture or cross come after its row; the turn folds once the run is over: while the
        // chats list shows too, so the chat is as it is when the user goes back to it)
        syncTurns();
        if (showingList) scheduleSessionListRefresh();
        else if (expanded && renderedFor != null) restoreUnsent(renderedFor);
        syncCountdown();
    }

    /** Notes the user added before pressing Stop go back into the message box, to send or delete. */
    private void restoreUnsent(Sessions.Session ses) {
        if (ses.running) return;
        String text = hub.takeUnsent(ses);
        if (text == null) return;
        String now = input.getText().toString();
        putInput(now.trim().isEmpty() ? text : now + "\n" + text);
        input.setSelection(input.length());
    }

    /** The chat's earlier messages changed (an edit cut them, issue #44): drawn anew on the next change, not added to. */
    void redrawLater(Sessions.Session ses) {
        if (renderedFor == ses) renderedFor = null;
    }

    @Override
    public void onMessage(Sessions.Session ses, Sessions.Msg msg) {
        if (ses == sessions.current && renderedFor == ses) showMessage(msg);
        if (msg.kind == Kind.MAYA && !(expanded && ses == sessions.current && !showingList)) vibrate(30);
    }

    /** The approval being asked right now (shown inline in the chat screen too), or null. */
    String pendingConfirmText() {
        return pendingConfirm == null ? null : confirmText.getText().toString();
    }

    /** The answers of the question being asked right now, or null when it's an approval (or nothing). */
    java.util.List<String> pendingOptions() {
        return pendingConfirm != null && asking ? askOptions : null;
    }

    /** Unmatched spoken words held on the showing question card, or null. */
    String pendingHeard() {
        return pendingConfirm != null && asking && shownCard != null ? shownCard.heard : null;
    }

    /**
     * Holds unmatched spoken words on a question card without handing them to the AI yet. Returns true when
     * newly shown (so the caller speaks it once); returns false if already holding words or card doesn't match.
     */
    boolean holdSpokenAnswer(String cardId, String words) {
        if (pendingConfirm == null || shownCard == null || pendingConfirm != shownCard.cb || !asking) return false;
        if (shownCard.action != MayaCards.Action.QUESTION || cardId == null || !cardId.equals(shownCard.id)) return false;
        if (shownCard.heard != null) return false;
        String clean = words == null ? "" : words.replaceAll("\\s+", " ").trim();
        if (clean.isEmpty()) return false;
        shownCard.heard = clean;
        paintHeard();
        hub.changed();
        return true;
    }

    /** The owner tapped "Use this": hands the held spoken words to the AI as a tapped answer. */
    boolean useHeard(String cardId) {
        if (pendingConfirm == null || shownCard == null || cardId == null || !cardId.equals(shownCard.id)) return false;
        String text = shownCard.heard;
        if (text == null) return false;
        return answerChange(cardId, text, CardAnswer.Origin.TAP);
    }

    /** The owner tapped "Say it again": clears the held words and listens again. */
    boolean sayAgain(String cardId) {
        if (pendingConfirm == null || shownCard == null || pendingConfirm != shownCard.cb) return false;
        if (cardId == null || !cardId.equals(shownCard.id) || shownCard.heard == null) return false;
        CodexLive.stopSpeech();
        shownCard.heard = null;
        paintHeard();
        hub.changed();
        if (CodexLive.on(cardChat)) {
            if (!Triggers.locked(svc) && !changing) CodexLive.listenAgainForCard(cardChat);
        } else if (!CodexLive.on() && Prefs.voiceCards(svc) && !Triggers.locked(svc) && !changing) {
            listenForCard(shownCard, 0, Hush.count());
        }
        return true;
    }

    private void paintHeard() {
        if (heardRow == null) return;
        String h = changing ? null : pendingHeard();
        if (h == null) {
            heardRow.setVisibility(View.GONE);
        } else {
            heardLabel.setText(svc.getString(R.string.card_heard, h));
            heardRow.setVisibility(View.VISIBLE);
        }
        confirmCard.requestLayout();
    }

    /** The optional short spoken line the agent gave for this card, or null. */
    String pendingSay() {
        return pendingConfirm == null || shownCard == null ? null : shownCard.say;
    }

    /** The question comes with a step the person does on the screen first. */
    boolean pendingHandsOn() {
        return pendingConfirm != null && handsOn;
    }

    /**
     * This card's question and answers are in front of the person now, in the open panel or on its chat's own screen,
     * and they aren't typing another answer. Not in the folded bubble, nor on a dark or locked screen.
     */
    boolean cardSeen(String cardId) {
        return cardId != null && cardId.equals(pendingCardId()) && !changing && !Triggers.locked(svc) && MayaService.screenOn(svc)
                && (expanded && root.getVisibility() == View.VISIBLE && confirmCard.getVisibility() == View.VISIBLE && cardShownHere()
                || cardChat != null && hub.onScreen(cardChat));
    }

    /** The identity a view or notification must present when it answers the card showing now. */
    String pendingCardId() {
        return pendingConfirm == null || shownCard == null ? null : shownCard.id;
    }

    /** What the showing card is for (message, payment, …); UNCLEAR when none is showing. */
    MayaCards.Action pendingAction() {
        return pendingConfirm == null || shownCard == null ? MayaCards.Action.UNCLEAR : shownCard.action;
    }

    /** An answer picked on the chat screen's inline question card. */
    boolean pickFromApp(String cardId, String option) {
        return pendingConfirm != null && asking && answerOption(cardId, option, CardAnswer.Origin.TAP);
    }

    /** A spoken option from live voice. */
    boolean pickFromLive(String cardId, String option) {
        return pendingConfirm != null && asking && answerOption(cardId, option, CardAnswer.Origin.SPOKEN);
    }

    /** A remote option is not a physical tap on Maya's own card. */
    boolean pickFromRemote(String cardId, String option) {
        return pendingConfirm != null && asking && answerOption(cardId, option, CardAnswer.Origin.REMOTE);
    }

    /** Answer from the chat screen's inline approval card. */
    boolean answerFromApp(String cardId, boolean approved) {
        return pendingConfirm != null && answerConfirm(cardId, approved, CardAnswer.Origin.TAP);
    }

    /** A spoken approval or refusal from live voice. */
    boolean answerFromLive(String cardId, boolean approved) {
        return pendingConfirm != null && answerConfirm(cardId, approved, CardAnswer.Origin.SPOKEN);
    }

    /** A remote approval or refusal is not a physical tap on Maya's own card. */
    boolean answerFromRemote(String cardId, boolean approved) {
        return pendingConfirm != null && answerConfirm(cardId, approved, CardAnswer.Origin.REMOTE);
    }

    /** "Change" from the chat screen's inline approval card. */
    boolean changeFromApp(String cardId, String change) {
        return pendingConfirm != null && answerChange(cardId, change, CardAnswer.Origin.TYPED);
    }

    /** A spoken answer or requested change from live voice. */
    boolean changeFromLive(String cardId, String change) {
        return pendingConfirm != null && answerChange(cardId, change, CardAnswer.Origin.SPOKEN);
    }

    /** A remote typed answer or requested change. */
    boolean changeFromRemote(String cardId, String change) {
        return pendingConfirm != null && answerChange(cardId, change, CardAnswer.Origin.REMOTE);
    }

    /** The user tapped Change: the composer (typing or the mic) now answers the card with what to change. */
    private boolean changing;

    private void startChange() {
        if (pendingConfirm == null) return;
        CodexLive.stopSpeech();
        stopCountdown();
        changing = true;
        // the answer buttons make the card too tall to leave the text field above the keyboard
        cardChoices.view.setVisibility(View.GONE);
        confirmOwn.setVisibility(View.GONE);
        if (cardShell != null) cardShell.setQuestionParts(null, null, null, 14f, 12f);
        paintHeard();
        cardShell.toTop();
        confirmCard.requestLayout();
        // a card on its own has no message box showing: the answer is typed there, so it comes back under the card
        if (cardOnly && composer != null) composer.setVisibility(View.VISIBLE);
        paintHint();
        input.requestFocus();
        input.postDelayed(() -> {
            InputMethodManager imm = svc.getSystemService(InputMethodManager.class);
            imm.showSoftInput(input, 0);
        }, 150);
    }

    private void endChange() {
        changing = false;
        if (shownCard != null) shownCard.saved.clearChange();
        if (cardOnly && composer != null && !(asking && hasTypedText())) composer.setVisibility(View.GONE);
        paintHint();
        hideKeyboard();
        if (asking) {
            cardChoices.view.setVisibility(View.VISIBLE);
            confirmOwn.setVisibility(View.VISIBLE);
            if (cardShell != null && cardChoices != null && !cardChoices.buttons().isEmpty()) {
                cardShell.setQuestionParts(confirmText, confirmText, cardChoices.view, 14f, 12f);
            }
        }
        paintHeard();
        if (cardShell != null) cardShell.toTop();
        confirmCard.requestLayout();
    }

    /** Hides Change/own-answer mode without losing typed words when the card is hidden or swapped to the queue. */
    private void saveChangeForHide() {
        if (shownCard != null) {
            String txt = input == null ? "" : input.getText().toString();
            int sel = input == null ? txt.length() : input.getSelectionEnd();
            shownCard.saved.saveChange(txt, sel);
        }
        changing = false;
        if (input != null && input.length() > 0) putInput("");
        if (cardOnly && composer != null) composer.setVisibility(View.GONE);
        paintHint();
        hideKeyboard();
        if (asking) {
            cardChoices.view.setVisibility(View.VISIBLE);
            confirmOwn.setVisibility(View.VISIBLE);
            if (cardShell != null && cardChoices != null && !cardChoices.buttons().isEmpty()) {
                cardShell.setQuestionParts(confirmText, confirmText, cardChoices.view, 14f, 12f);
            }
        }
        paintHeard();
        confirmCard.requestLayout();
    }

    /** Restores a card's saved Change/own-answer draft when that card returns to view. */
    private void restoreSavedChange(Card card) {
        if (card == null || !card.saved.changeOpen) return;
        changing = true;
        if (input != null) {
            String draft = card.saved.changeDraft == null ? "" : card.saved.changeDraft;
            putInput(draft);
            int sel = Math.max(0, Math.min(card.saved.changeSelection, input.length()));
            input.setSelection(sel);
        }
        if (asking) {
            cardChoices.view.setVisibility(View.GONE);
            confirmOwn.setVisibility(View.GONE);
        }
        if (cardOnly && composer != null) composer.setVisibility(View.VISIBLE);
        paintHint();
        paintHeard();
        confirmCard.requestLayout();
    }

    /** The showing card, only when this answer belongs to it and a physical tap is outside the double-tap guard. */
    private Card answerable(String cardId, CardAnswer.Origin origin) {
        if (pendingConfirm == null || shownCard == null || pendingConfirm != shownCard.cb) return null;
        if (!shownCard.cb.isOpen()) {
            cancelConfirm(pendingConfirm);
            return null;
        }
        return CardAnswer.accepts(shownCard.id, cardId, origin, shownCard.shownAt, SystemClock.elapsedRealtime())
                ? shownCard : null;
    }

    private boolean answerChange(String cardId, String change, CardAnswer.Origin origin) {
        Card card = answerable(cardId, origin);
        if (card == null) return false;
        if (LiveHold.question(card.action, card.options)) return answerQuestionWords(card, change, origin);
        if (card.action == MayaCards.Action.QUESTION && origin == CardAnswer.Origin.SPOKEN) return false;
        return submitChange(card, change, change, origin, false);
    }

    /** Composer and microphone words answer only the question currently showing. */
    boolean answerQuestionWords(String cardId, String words, CardAnswer.Origin origin) {
        if (!LiveHold.question(pendingAction(), pendingOptions())) return false;
        if (origin == CardAnswer.Origin.SPOKEN && (changing || Triggers.locked(svc) || !MayaService.screenOn(svc))) return false;
        Card card = answerable(cardId, origin);
        return card != null && answerQuestionWords(card, words, origin);
    }

    private boolean answerQuestionWords(Card card, String words, CardAnswer.Origin origin) {
        boolean spoken = origin == CardAnswer.Origin.SPOKEN;
        LiveHold.Reply reply = LiveHold.cardReply(card.action, card.options, words, spoken);
        switch (reply) {
            case CHOICE:
                return submitChange(card, words, LiveHold.choice(card.options, words, spoken), origin, true);
            case WORDS:
                return submitChange(card, words, words, origin, false);
            case REPLACE:
                if (origin != CardAnswer.Origin.TYPED && !spoken || cardChat == null) {
                    return submitChange(card, words, words, origin, false);
                }
                Sessions.Session chat = cardChat;
                return answerConfirm(card.id, false, origin, () -> hub.replaceQuestionJob(chat, words, spoken));
            default:
                return false;
        }
    }

    private boolean submitChange(Card card, String words, String change, CardAnswer.Origin origin, boolean choice) {
        CodexLive.stopSpeech();
        ConfirmCallback cb = card.cb;
        final CardAnswer.Answer ans = new CardAnswer.Answer(choice, change, origin);
        boolean questionWords = LiveHold.question(card.action, card.options)
                && (origin == CardAnswer.Origin.TYPED || origin == CardAnswer.Origin.SPOKEN);
        runThenWake(() -> {
            card.heard = null;
            if (cardChat != null) hub.cardAnswered(cardChat);
            pendingConfirm = null;
            endCountdown();
            endChange();
            paintHeard();
            confirmCard.setVisibility(View.GONE);
            cardOnly(false);
            // OpenCode chats show the answer on the approval step itself (it arrives after the answer)
            if (cardChat != null && !"opencode".equals(cardChat.backend)) {
                if (questionWords) hub.note(cardChat, Kind.USER, words);
                else hub.note(cardChat, Kind.STEP, svc.getString(asking ? R.string.card_note_answered : R.string.card_note_change_requested,
                        clip(DirectRules.noted(card.action, null, change), 80)));
            }
            refreshStatus();
            showNext();
            if (cardFold.shouldFoldOnAnswer(true, false, pendingConfirm != null, hasTypedText())) collapse();
            hub.changed();
        }, () -> cb.onAnswer(ans));
        return true;
    }

    /**
     * countdown: seconds after which the card approves itself unless the user stops it (0: it waits for the user);
     * key, from: see Card.
     */
    void askConfirm(String cardId, String summary, String chat, int countdown, ConfirmCallback cb, String key, String from,
                    MayaCards.Action action, java.util.function.BooleanSupplier unless) {
        askConfirm(cardId, summary, chat, countdown, cb, key, from, action, unless, null, false, null);
    }

    void askConfirm(String cardId, String summary, String chat, int countdown, ConfirmCallback cb, String key, String from,
                    MayaCards.Action action, java.util.function.BooleanSupplier unless, String say) {
        askConfirm(cardId, summary, chat, countdown, cb, key, from, action, unless, say, false, null);
    }

    void askConfirm(String cardId, String summary, String chat, int countdown, ConfirmCallback cb, String key, String from,
                    MayaCards.Action action, java.util.function.BooleanSupplier unless, String say,
                    boolean pressAfterApprove, String reaskOf) {
        askConfirm(cardId, summary, chat, countdown, cb, key, from, action, unless, say, pressAfterApprove, reaskOf, false);
    }

    void askConfirm(String cardId, String summary, String chat, int countdown, ConfirmCallback cb, String key, String from,
                    MayaCards.Action action, java.util.function.BooleanSupplier unless, String say,
                    boolean pressAfterApprove, String reaskOf, boolean noticeOnDelivery) {
        Card c = new Card(cardId, summary, null, chat, cb, true, countdown, action, say);
        c.unless = unless;
        c.pressAfterApprove = pressAfterApprove;
        c.reaskOf = reaskOf;
        showFrom(c, key, from);
        if (noticeOnDelivery && cb.isOpen()) noticeWaitingCard(c);
    }

    /** A card's label when it comes from outside Maya: from the computer it names, or from another session. */
    private String otherLabel(String label) {
        String from = shownCard == null ? null : shownCard.from;
        return from != null ? svc.getString(R.string.card_label_from, label, from.toUpperCase(java.util.Locale.ROOT))
                : svc.getString(R.string.card_label_other_session, label);
    }

    /** A card from a session (key: an outside one, or null; from: the computer that asks), unless it was just stopped. */
    private void showFrom(Card c, String key, String from) {
        c.key = key;
        c.from = from;
        if (key != null && Background.outsideStopped(key) != null) { // stopped while this card was on its way
            c.cb.onAnswer(new CardAnswer.Answer(false, null, CardAnswer.Origin.UNKNOWN));
            return;
        }
        showCard(c);
    }

    /** The user stopped this outside session: its cards, shown or queued, are answered no. */
    void denyFrom(String key) {
        for (Card c : new java.util.ArrayList<>(queued)) {
            if (!key.equals(c.key)) continue;
            queued.remove(c);
            c.cb.onAnswer(new CardAnswer.Answer(false, null, CardAnswer.Origin.UNKNOWN));
        }
        paintCardLabel();
        if (shownCard != null && key.equals(shownCard.key) && pendingConfirm == shownCard.cb) {
            ConfirmCallback cb = shownCard.cb;
            cancelConfirm(cb);
            cb.onAnswer(new CardAnswer.Answer(false, null, CardAnswer.Origin.UNKNOWN));
        }
        if (cardFold.releasePressHoldForKey(key)) {
            if (root != null) root.removeCallbacks(pressHoldExpire);
            showNext();
        }
        hub.changed();
    }

    // ------------------------------------------------------------ countdown

    /**
     * A notification rule's approval countdown: counts down while the card is visible in the bubble or the full chat
     * (or started on a locked screen for its lock-screen notification), pauses with the remaining time while hidden
     * (another chat, New chat, collapsed bubble), and resumes from that time when shown again.
     */
    static final class Countdown {
        private long lengthMs;
        private long endMs;
        private long pausedLeftMs;
        private boolean allowOnLock;

        void start(int seconds, long nowMs, boolean locked) {
            lengthMs = Math.max(1L, seconds * 1000L);
            pausedLeftMs = lengthMs;
            endMs = 0;
            allowOnLock = locked;
        }

        void restore(long lengthMs, long remainingMs) {
            this.lengthMs = Math.max(1L, lengthMs);
            this.pausedLeftMs = Math.max(1L, Math.min(this.lengthMs, remainingMs));
            this.endMs = 0;
            this.allowOnLock = false;
        }

        void stop() {
            lengthMs = 0;
            endMs = 0;
            pausedLeftMs = 0;
            allowOnLock = false;
        }

        boolean active() {
            return lengthMs > 0 && (endMs > 0 || pausedLeftMs > 0);
        }

        boolean running() {
            return endMs > 0;
        }

        long lengthMs() {
            return lengthMs;
        }

        void sync(boolean visible, boolean locked, long nowMs) {
            if (!active()) return;
            if (!locked) allowOnLock = false;
            boolean shouldRun = visible || (locked && allowOnLock);
            if (shouldRun) {
                if (endMs == 0) {
                    endMs = nowMs + Math.max(1L, pausedLeftMs);
                    pausedLeftMs = 0;
                }
            } else if (endMs > 0) {
                pausedLeftMs = Math.max(1L, endMs - nowMs);
                endMs = 0;
            }
        }

        long remainingMs(long nowMs) {
            if (!active()) return 0;
            return endMs > 0 ? Math.max(0L, endMs - nowMs) : pausedLeftMs;
        }

        long endMs(long nowMs) {
            if (!active()) return 0;
            return endMs > 0 ? endMs : nowMs + pausedLeftMs;
        }

        boolean expired(long nowMs) {
            return endMs > 0 && endMs - nowMs <= 0;
        }
    }

    private boolean countdownVisible() {
        if (pendingConfirm == null) return false;
        boolean inBubble = expanded && root != null && root.getVisibility() == View.VISIBLE
                && confirmCard != null && confirmCard.getVisibility() == View.VISIBLE && cardShownHere();
        boolean inFullChat = cardChat != null && hub != null && hub.onScreen(cardChat);
        return inBubble || inFullChat;
    }

    private void paintCountdown(long leftMs) {
        if (countdownBar == null || countdownText == null || !countdown.active()) return;
        countdownBar.setProgress((int) (1000 * leftMs / countdown.lengthMs()));
        countdownText.setText(svc.getString(R.string.card_countdown, (int) ((leftMs + 999) / 1000)));
    }

    private void syncCountdown() {
        if (root == null) return;
        if (pendingConfirm == null || !countdown.active()) {
            root.removeCallbacks(countdownTick);
            return;
        }
        long now = SystemClock.elapsedRealtime();
        boolean wasRunning = countdown.running();
        countdown.sync(countdownVisible(), locked, now);
        if (!countdown.running()) {
            root.removeCallbacks(countdownTick);
            paintCountdown(countdown.remainingMs(now));
            return;
        }
        if (countdown.expired(now)) {
            autoApprove();
            return;
        }
        paintCountdown(countdown.remainingMs(now));
        if (!wasRunning) {
            root.removeCallbacks(countdownTick);
            // a handler, not an animator: animations turned off in the phone's settings would end it at once
            root.postDelayed(countdownTick, 50);
        }
    }

    private final Runnable countdownTick = new Runnable() {
        @Override
        public void run() {
            if (pendingConfirm == null || !countdown.active()) return;
            long now = SystemClock.elapsedRealtime();
            countdown.sync(countdownVisible(), locked, now);
            if (!countdown.running()) {
                paintCountdown(countdown.remainingMs(now));
                return;
            }
            if (countdown.expired(now)) {
                autoApprove();
                return;
            }
            paintCountdown(countdown.remainingMs(now));
            // a handler, not an animator: animations turned off in the phone's settings would end it at once
            root.postDelayed(this, 50);
        }
    };

    private void startCountdown(int seconds) {
        countdown.start(seconds, SystemClock.elapsedRealtime(), locked);
        setCardLabel(svc.getString(R.string.card_label_countdown));
        countdownRow.setVisibility(View.VISIBLE);
        root.removeCallbacks(countdownTick);
        countdownTick.run();
        hub.changed(); // the chat screen's card shows it too
    }

    private void restoreCountdown(long lengthMs, long remainingMs) {
        countdown.restore(lengthMs, remainingMs);
        setCardLabel(svc.getString(R.string.card_label_countdown));
        countdownRow.setVisibility(View.VISIBLE);
        root.removeCallbacks(countdownTick);
        syncCountdown();
        hub.changed();
    }

    /** The user stopped the countdown (a tap on it, or Change): the card now waits for them like any other. */
    void stopCountdown() {
        if (!countdown.active()) return;
        CodexLive.stopSpeech();
        if (shownCard != null) shownCard.saved.markCountdownStopped();
        endCountdown();
        setCardLabel(cardChat == null ? otherLabel(svc.getString(R.string.card_label_approval))
                : svc.getString(R.string.card_label_approval));
        if (cardChat != null) hub.note(cardChat, Kind.STEP, svc.getString(R.string.card_note_countdown_stopped));
        hub.changed();
    }

    private void endCountdown() {
        countdown.stop();
        root.removeCallbacks(countdownTick);
        countdownRow.setVisibility(View.GONE);
    }

    /** When the card's countdown ends (elapsedRealtime ms) and its length, or {0, 0} without one (for the chat screen). */
    long[] countdown() {
        if (pendingConfirm == null || !countdown.active()) return new long[]{0, 0};
        return new long[]{countdown.endMs(SystemClock.elapsedRealtime()), countdown.lengthMs()};
    }

    private void autoApprove() {
        Card card = shownCard;
        MayaCards.Action action = card == null ? MayaCards.Action.UNCLEAR : card.action;
        if (!VoiceAnswers.originMayApprove(action, CardAnswer.Origin.AUTOMATIC, true)) {
            stopCountdown();
            return;
        }
        ConfirmCallback cb = pendingConfirm;
        runThenWake(() -> {
            pendingConfirm = null;
            endCountdown();
            if (changing) endChange();
            confirmCard.setVisibility(View.GONE);
            cardOnly(false);
            if (cardChat != null && !"opencode".equals(cardChat.backend)) {
                hub.note(cardChat, Kind.STEP, svc.getString(R.string.card_note_auto_approved, confirmText.getText().toString().trim()));
            }
            boolean holdForPress = card != null && card.pressAfterApprove;
            if (holdForPress) startPressHold(card.id, card.key);
            refreshStatus();
            if (!holdForPress) showNext();
            if (cardFold.shouldFoldOnAnswer(true, holdForPress, pendingConfirm != null, hasTypedText())) collapse();
            hub.changed();
        }, () -> {
            if (cb != null) cb.onAutoApproved();
        });
    }

    /**
     * The ask tool: the same card, with a button per answer and one to type an answer instead. handsOn: the user has a
     * step to do on the screen first (marks show where), so the card waits by the bubble, the question in its pill,
     * and opens when they tap it. key, from: see Card.
     */
    void askQuestion(String cardId, String question, java.util.List<String> options, String chat, boolean handsOn,
                     ConfirmCallback cb, String key, String from, MayaCards.Action action,
                     java.util.function.BooleanSupplier unless) {
        askQuestion(cardId, question, options, chat, handsOn, cb, key, from, action, unless, null);
    }

    void askQuestion(String cardId, String question, java.util.List<String> options, String chat, boolean handsOn,
                     ConfirmCallback cb, String key, String from, MayaCards.Action action,
                     java.util.function.BooleanSupplier unless, String say) {
        boolean open = !handsOn;
        Card c = new Card(cardId, question, options, chat, cb, open, 0, action, say);
        c.unless = unless;
        showFrom(c, key, from);
    }

    /** The waiting card has a step for the user to do on the screen first (see askQuestion). */
    private boolean handsOn;

    /** The Maya chat the waiting card belongs to, or null when it comes from another session (a terminal…). */
    private Sessions.Session cardChat;

    /** The chat the waiting card belongs to (null: none, or another session). */
    Sessions.Session pendingChat() {
        return pendingConfirm == null ? null : cardChat;
    }

    /** The panel shows the waiting card alone (one from another session): no chat, list, header or message box. */
    private boolean cardOnly;
    private View cardHide;
    private final java.util.Map<View, Integer> beforeCardOnly = new java.util.HashMap<>();

    private void cardOnly(boolean on) {
        if (on == cardOnly) return;
        cardOnly = on;
        if (cardHide != null) cardHide.setVisibility(on ? View.VISIBLE : View.GONE);
        for (int i = 0; i < panel.getChildCount(); i++) {
            View v = panel.getChildAt(i);
            if (v == confirmCard) continue;
            if (on) {
                beforeCardOnly.put(v, v.getVisibility());
                v.setVisibility(View.GONE);
            } else {
                Integer was = beforeCardOnly.get(v);
                if (was != null) v.setVisibility(was);
            }
        }
        if (!on) {
            beforeCardOnly.clear();
            showListMode(); // the chat or the list, as it is now
            paintStrip();
        } else root.removeCallbacks(stripTick);
        if (expanded) {
            applyExpandedParams();
            wm.updateViewLayout(root, lp);
            if (!on) fitPanelHeight();
        }
    }

    /** Shows the card, or queues it while another one waits for the user (or an approved press is finishing). */
    private void showCard(Card card) {
        if (pendingConfirm != null || !cardFold.showNowOrQueue(card.reaskOf, SystemClock.elapsedRealtime())) {
            queued.add(card);
            paintCardLabel();
            hub.changed();
            return;
        }
        if (root != null) root.removeCallbacks(pressHoldExpire);
        endCountdown();
        if (changing) endChange();
        shownCard = card;
        card.shownAt = SystemClock.elapsedRealtime();
        String text = card.text, chat = card.chat;
        java.util.List<String> options = card.options;
        boolean open = card.open;
        pendingConfirm = card.cb;
        handsOn = !open;
        cardChat = chat == null ? null : sessions.find(chat);
        if (cardChat != null && cardChat != sessions.current) { // show the chat that's asking
            sessions.select(cardChat);
            showingList = false;
        }
        // a card from another session (a terminal, Remote Control) belongs to no chat: it shows on its own, not under
        // the messages of whichever chat was open last, where it read as that chat's
        asking = options != null;
        askOptions = options;
        boolean restoreChange = card.saved.changeOpen;
        if (restoreChange) {
            changing = true;
            if (input != null) {
                String draft = card.saved.changeDraft == null ? "" : card.saved.changeDraft;
                putInput(draft);
                int sel = Math.max(0, Math.min(card.saved.changeSelection, input.length()));
                input.setSelection(sel);
            }
        }
        paintShownCard(card, restoreChange);
        refreshStatus();
        vibrate(60);
        if (!open) collapse(); // the screen stays free for the step; the pill asks
        // in the chat's own screen the card shows there, with the same buttons: no panel popping up over it (#41),
        // not over another full chat in front, and not over a Maya screen that itself shows the waiting card
        else if (WaitingScreens.autoExpandCard(true, hub.onScreen(cardChat), hidingInMaya(),
                waitingVisibleOnTop(cardChat), Screen.current() instanceof ChatActivity, expanded)) {
            boolean wasOpen = expanded;
            expand();
            cardFold.cardRequestedOpen(wasOpen, expanded, openUnlocked);
        }
        // on the lock screen the card waits out of sight (a notification says so): approving needs the phone unlocked
        applyEnabled();
        if (card.countdown > 0) {
            if (!card.saved.countdownStarted) {
                card.saved.countdownStarted = true;
                startCountdown(card.countdown);
            } else if (card.saved.hasPausedCountdown()) {
                restoreCountdown(card.saved.countdownLengthMs, card.saved.countdownRemainingMs);
            }
        }
        hub.changed();
        if (CardQueue.shouldAnnounce(card.saved)) speakCard(card);
    }

    private void paintShownCard(Card card, boolean keepChanging) {
        java.util.List<String> options = card.options;
        cardOnly(card.chat == null && card.open);
        String label = svc.getString(asking ? R.string.card_label_question : R.string.card_label_approval);
        setCardLabel(cardChat == null ? otherLabel(label) : label);
        java.util.List<Button> btns = new java.util.ArrayList<>();
        if (asking && options != null) {
            for (String o : options) {
                btns.add(optionButton(o, false, v -> answerOption(card.id, o, CardAnswer.Origin.TAP)));
            }
        }
        cardChoices.set(btns, cardChoiceWidthGuess());
        cardChoices.view.setVisibility(asking && !keepChanging ? View.VISIBLE : View.GONE);
        confirmOwn.setText(DirectPhone.asksNewWords(svc, options) ? R.string.maya_direct_write : R.string.chat_type_own_answer);
        confirmOwn.setVisibility(asking && !keepChanging ? View.VISIBLE : View.GONE);
        // a question only needs Skip in the bottom row
        confirmDeny.setText(asking ? R.string.chat_skip : R.string.card_deny);
        confirmDeny.setTextColor(asking ? st.text : st.err);
        confirmDeny.setBackground(asking ? rounded(st.card2, 16, Theme.withAlpha(st.accent, 0x40), 1)
                : rounded(st.errSoft, 16, 0, 0));
        confirmChange.setVisibility(asking ? View.GONE : View.VISIBLE);
        boolean offersApprove = !asking && VoiceAnswers.offersApprove(card.action, VoiceAnswers.Place.BUBBLE);
        confirmApprove.setVisibility(offersApprove ? View.VISIBLE : View.GONE);
        if (asking) confirmRow.setPaddingRelative(0, dp(8), 0, 0);
        else confirmRow.setPaddingRelative(0, 0, 0, 0);
        confirmText.setText(card.text);
        if (asking && !keepChanging && options != null && !options.isEmpty()) {
            cardShell.setQuestionParts(confirmText, confirmText, cardChoices.view, 14f, 12f);
        } else {
            cardShell.setQuestionParts(null, null, null, 14f, 12f);
        }
        countdownRow.setVisibility(countdown.active() ? View.VISIBLE : View.GONE);
        if (countdown.active()) paintCountdown(countdown.remainingMs(SystemClock.elapsedRealtime()));
        if (keepChanging && cardOnly && composer != null) composer.setVisibility(View.VISIBLE);
        paintHeard();
        syncCardVisibility();
        cardShell.toTop();
    }

    // ------------------------------------------------------------ cards by voice (issue #27)

    /**
     * With "Read replies aloud" on, a card is read aloud too (someone using the phone without looking at it would
     * not know the agent is waiting). With "Answer cards by voice" on as well, Maya then listens for the answer:
     * "approve" or "deny" for an approval, an option or the user's own words for a question. Not while the phone is
     * locked: there an approval takes the fingerprint.
     */
    private void speakCard(final Card card) {
        if (!SpokenAsk.aloud(svc, cardChat) || CodexLive.on()) return;
        final int hush = Hush.count(); // (a stop after this ends the read-out and listening loops)
        if (Voice.listening()) { // Not over the user's dictation; read once it's done
            final ConfirmCallback waiting = card.cb;
            root.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (pendingConfirm != waiting || Hush.stale(hush)) return; // answered by hand or person acted
                    if (Voice.listening()) root.postDelayed(this, 500);
                    else speakCard(card);
                }
            }, 500);
            return;
        }
        final boolean tapOnly = card.action == MayaCards.Action.LINUX_TOOLS;
        String said = tapOnly ? svc.getString(R.string.linux_tools_tap_only)
                : card.options == null ? svc.getString(R.string.voice_card_approval, card.text)
                : svc.getString(R.string.voice_card_question, card.text, android.text.TextUtils.join(", ", card.options));
        final boolean answer = Prefs.voiceCards(svc) && !tapOnly;
        if (answer && card.options == null) said += " " + svc.getString(R.string.voice_card_hint);
        Voice.speak(svc, said);
        if (!answer) return;
        final ConfirmCallback cb = card.cb;
        final long from = SystemClock.elapsedRealtime();
        root.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (pendingConfirm != cb || Hush.stale(hush)) return; // answered by hand or person acted meanwhile
                long waited = SystemClock.elapsedRealtime() - from;
                if ((Voice.isSpeaking() || waited < 2500) && waited < 120_000) { // until it's read out
                    root.postDelayed(this, 300);
                    return;
                }
                if (Hush.stale(hush)) return;
                listenForCard(card, 0, hush);
            }
        }, 1200);
    }

    private void listenForCard(final Card card, final int tries, final int hush) {
        final ConfirmCallback cb = card.cb;
        if (pendingConfirm != cb || Triggers.locked(svc) || changing || Hush.stale(hush)) return;
        if (Voice.listening()) { // Starting to listen would cancel the user's dictation
            root.postDelayed(() -> listenForCard(card, tries, hush), 500);
            return;
        }
        Voice.listen(svc, new Voice.Listener() {
            @Override
            public void onPartial(String text) {
            }

            @Override
            public void onFinal(String text) {
                // cut off (the panel closed, the chat left) and half heard: no answer, the card waits for one by hand
                if (Voice.takeInterrupted() || pendingConfirm != cb || Triggers.locked(svc) || Hush.stale(hush)) return;
                if (LiveHold.question(card.action, card.options)) {
                    if (AskRules.noise(text)) Voice.speak(svc, svc.getString(R.string.ask_say_or_tap));
                    else answerQuestionWords(card.id, text, CardAnswer.Origin.SPOKEN);
                    return;
                }
                VoiceAnswers.Result r = VoiceAnswers.decide(card.action, card.options, text);
                if (r == VoiceAnswers.Result.TAP_REQUIRED) {
                    Voice.speak(svc, svc.getString(R.string.maya_please_tap));
                    return;
                }
                if (r == VoiceAnswers.Result.DENY) {
                    if (card.options != null) {
                        String deny = VoiceAnswers.denyOption(card.options, text);
                        if (deny != null) {
                            answerOption(card.id, deny, CardAnswer.Origin.SPOKEN);
                            return;
                        }
                    }
                    answerConfirm(card.id, false, CardAnswer.Origin.SPOKEN); // (a question closes: a no for this time)
                    return;
                }
                if (r == VoiceAnswers.Result.PICK_THIS_TIME) {
                    String once = VoiceAnswers.thisTimeOption(card.options);
                    if (once != null) {
                        answerOption(card.id, once, CardAnswer.Origin.SPOKEN);
                        return;
                    }
                    Voice.speak(svc, svc.getString(R.string.maya_please_tap));
                    return;
                }
                if (r == VoiceAnswers.Result.APPROVE_ONCE) {
                    answerConfirm(card.id, true, CardAnswer.Origin.SPOKEN);
                    return;
                }
                if (card.options != null) { // an option only when the whole utterance is that option's words
                    String pick = VoiceAnswers.matchingOption(card.options, text);
                    if (pick != null) {
                        answerOption(card.id, pick, CardAnswer.Origin.SPOKEN);
                        return;
                    }
                    return;
                }
                if (tries < 2) { // neither, or both: asked once more, never guessed
                    Voice.speak(svc, svc.getString(R.string.voice_card_hint));
                    root.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (pendingConfirm != cb || Hush.stale(hush)) return;
                            if (Voice.isSpeaking()) root.postDelayed(this, 300);
                            else listenForCard(card, tries + 1, hush);
                        }
                    }, 1500);
                }
            }

            @Override
            public void onEnd(String message) { // silence: the card goes on waiting, as without voice
            }
        });
    }



    /** The card was answered or taken down: the next waiting one, if any, shows (a deleted chat's is denied). */
    private void showNext() {
        if (cardFold.holdingForPress(SystemClock.elapsedRealtime())) return;
        while (pendingConfirm == null && !queued.isEmpty()) {
            Card next = queued.poll();
            if (!next.cb.isOpen()) continue;
            if (next.chat != null && sessions.find(next.chat) == null || next.unless != null && next.unless.getAsBoolean())
                next.cb.onAnswer(new CardAnswer.Answer(false, null, CardAnswer.Origin.UNKNOWN));
            else showCard(next);
        }
        paintCardLabel();
        applyEnabled(); // no card left: a bubble that was up only for it goes again (answered while it was folded)
    }

    private void setCardLabel(String label) {
        cardLabel = label;
        paintCardLabel();
    }

    /** "Approval · 1 of 3" while more cards wait behind this one. */
    private void paintCardLabel() {
        confirmLabel.setText(queued.isEmpty() ? cardLabel
                : svc.getString(R.string.card_label_queue, cardLabel, queued.size() + 1));
    }

    /**
     * Every card waiting for the user, the shown one first: {chat id (null: another session), text, "ask" or "", the
     * paired computer that asks or null}.
     */
    java.util.List<String[]> openCards() {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        if (pendingConfirm == null && queued.isEmpty()) return out;
        if (pendingConfirm != null && shownCard != null) out.add(new String[]{shownCard.chat, shownCard.text, shownCard.options != null ? "ask" : "", shownCard.from});
        for (Card c : queued) out.add(new String[]{c.chat, c.text, c.options != null ? "ask" : "", c.from});
        return out;
    }

    /** A card waits for the user in this chat (shown or queued). */
    boolean waitingIn(Sessions.Session s) {
        if (s == null || (pendingConfirm == null && queued.isEmpty())) return false;
        if (pendingConfirm != null && shownCard != null && s.id.equals(shownCard.chat)) return true;
        for (Card c : queued) if (s.id.equals(c.chat)) return true;
        return false;
    }

    /** True when a card with this id is currently shown or waiting in the queue. */
    boolean hasCard(String cardId) {
        if (cardId == null || cardId.isEmpty()) return false;
        if (pendingConfirm != null && shownCard != null && cardId.equals(shownCard.id)) return true;
        for (Card c : queued) if (cardId.equals(c.id)) return true;
        return false;
    }

    /**
     * Swaps a queued card to the front while returning {@code prev} to the queue with nothing lost (id, text, choices,
     * Change draft, paused countdown). Never answers, approves, cancels, expands, or reads a card aloud twice.
     */
    private void swapToCard(Card prev, Card next, boolean selectChat) {
        CodexLive.stopSpeech();
        if (prev != null) {
            prev.saved.saveCountdown(countdown, SystemClock.elapsedRealtime());
            if (changing) saveChangeForHide();
        }
        endCountdown();
        shownCard = next;
        next.shownAt = SystemClock.elapsedRealtime();
        pendingConfirm = next.cb;
        handsOn = !next.open;
        cardChat = next.chat == null ? null : sessions.find(next.chat);
        if (selectChat && cardChat != null && cardChat != sessions.current) {
            sessions.select(cardChat);
        }
        if (selectChat) showingList = false;
        asking = next.options != null;
        askOptions = next.options;
        if (selectChat && cardChat != null) renderCurrent();
        boolean restoreChange = next.saved.changeOpen;
        changing = restoreChange;
        if (restoreChange && input != null) {
            String draft = next.saved.changeDraft == null ? "" : next.saved.changeDraft;
            putInput(draft);
            int sel = Math.max(0, Math.min(next.saved.changeSelection, input.length()));
            input.setSelection(sel);
        }
        paintShownCard(next, restoreChange);
        if (next.countdown > 0) {
            if (!next.saved.countdownStarted) {
                next.saved.countdownStarted = true;
                startCountdown(next.countdown);
            } else if (next.saved.hasPausedCountdown()) {
                restoreCountdown(next.saved.countdownLengthMs, next.saved.countdownRemainingMs);
            }
        }
        refreshStatus();
        paintCardLabel();
        applyEnabled();
        hub.changed();
        if (CardQueue.shouldAnnounce(next.saved)) speakCard(next);
    }

    /** Brings the waiting card of {@code chatId} forward when the user opens that chat in the bubble or full chat. */
    boolean bringForwardForChat(String chatId) {
        if (chatId == null) return false;
        boolean canSwap = pendingConfirm != null && shownCard != null
                && !cardFold.holdingForPress(SystemClock.elapsedRealtime());
        CardQueue.Swap<Card> swap = CardQueue.swapTo(shownCard, queued,
                c -> chatId.equals(c.chat) && (c.unless == null || !c.unless.getAsBoolean()),
                canSwap);
        if (swap.kind == CardQueue.Swap.Kind.ALREADY_SHOWN) return true;
        if (swap.kind == CardQueue.Swap.Kind.SWAPPED) {
            swapToCard(swap.previous, swap.current, false);
            return true;
        }
        return false;
    }

    /**
     * The user opened this card from "Waiting for you" / Activity / Task / All chats (chat null: from another session,
     * which has no chat; several of those are told apart by their text). If queued, swaps it forward preserving the
     * previous card's draft and paused countdown; if already shown, still switches the bubble to that card's chat.
     */
    void bringForward(String chat, String text) {
        boolean canSwap = pendingConfirm != null && shownCard != null
                && !cardFold.holdingForPress(SystemClock.elapsedRealtime());
        CardQueue.Swap<Card> swap = CardQueue.swapTo(shownCard, queued,
                c -> CardQueue.matchesChatAndText(chat, text, c.chat, c.text)
                        && (c.unless == null || !c.unless.getAsBoolean()),
                canSwap);
        if (swap.kind == CardQueue.Swap.Kind.ALREADY_SHOWN) {
            if (cardChat != null && cardChat != sessions.current) sessions.select(cardChat);
            showingList = false;
            renderCurrent();
            syncCardVisibility();
            return;
        }
        if (swap.kind == CardQueue.Swap.Kind.SWAPPED) {
            swapToCard(swap.previous, swap.current, true);
        }
    }

    /** How many cards wait for the user, the shown one included. */
    int cardCount() {
        return (pendingConfirm == null ? 0 : 1) + queued.size();
    }

    /** An approval card is waiting for the user (the agent must not tap anything meanwhile). */
    boolean confirming() {
        return pendingConfirm != null;
    }

    /** The chat panel is open (the user is talking to Maya). */
    boolean expanded() {
        return expanded;
    }

    /** Take down one card by its id (the Linux tools ask, once the person turned them on another way). */
    void cancelCardById(String cardId) {
        if (cardId == null) return;
        if (shownCard != null && cardId.equals(shownCard.id) && pendingConfirm != null) {
            cancelConfirm(pendingConfirm);
            return;
        }
        if (queued.removeIf(c -> cardId.equals(c.id))) {
            paintCardLabel();
            hub.changed();
        }
    }

    /** The agent stopped waiting for this card (timed out, stopped or stale): take it down, or out of the queue. */
    void cancelConfirm(ConfirmCallback cb) {
        if (pendingConfirm != cb) {
            queued.removeIf(c -> c.cb == cb);
            paintCardLabel();
            hub.changed();
            return;
        }
        if (shownCard != null) shownCard.heard = null;
        pendingConfirm = null;
        endCountdown();
        if (changing) endChange();
        paintHeard();
        confirmCard.setVisibility(View.GONE);
        cardOnly(false);
        refreshStatus();
        hub.changed();
        showNext();
        if (cardFold.shouldFoldOnCancel(pendingConfirm != null, hasTypedText())) collapse();
    }

    private Button optionButton(String label, boolean muted, View.OnClickListener onClick) {
        Button b = actionButton(label, muted ? st.card : st.card2);
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        b.setSingleLine(false);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setTextColor(muted ? st.muted : st.text);
        if (!muted) b.setBackground(rounded(st.card2, 16, Theme.withAlpha(st.accent, 0x40), 1));
        b.setOnClickListener(onClick);
        return b;
    }

    private boolean answerOption(String cardId, String option, CardAnswer.Origin origin) {
        Card card = answerable(cardId, origin);
        if (card == null) return false;
        if (!VoiceAnswers.optionAllowed(card.action, card.options, option, origin)) return false;
        CodexLive.stopSpeech();
        ConfirmCallback cb = card.cb;
        final CardAnswer.Answer ans = new CardAnswer.Answer(true, option, origin);
        runThenWake(() -> {
            card.heard = null;
            if (cardChat != null) hub.cardAnswered(cardChat);
            pendingConfirm = null;
            endCountdown();
            if (changing) endChange();
            paintHeard();
            confirmCard.setVisibility(View.GONE);
            cardOnly(false);
            if (cardChat != null && !"opencode".equals(cardChat.backend)) {
                hub.note(cardChat, Kind.STEP, svc.getString(R.string.card_note_answered, clip(DirectRules.noted(card.action, card.options, option), 80)));
            }
            refreshStatus();
            showNext();
            if (cardFold.shouldFoldOnAnswer(true, false, pendingConfirm != null, hasTypedText())) collapse();
            hub.changed();
        }, () -> cb.onAnswer(ans));
        return true;
    }

    /**
     * An answer from the card's notification or watch: Approve or Deny, or one of a question's options. The unique
     * card ID, not just its chat and text, must match the card showing now. Returns whether the answer was consumed.
     */
    boolean answerFromNotice(String cardId, String chat, String text, boolean approved, String option) {
        Card card = answerable(cardId, CardAnswer.Origin.NOTIFICATION);
        if (card == null || text == null || Triggers.onlyOnCard(svc, card.chat, card.action)) return false;
        if (!java.util.Objects.equals(card.chat, chat) || !card.text.equals(text)) return false;
        if (option != null) {
            if (!asking || askOptions == null || !askOptions.contains(option)) return false;
            answerOption(cardId, option, CardAnswer.Origin.NOTIFICATION);
            return true;
        }
        if (asking) return false;
        answerConfirm(cardId, approved, CardAnswer.Origin.NOTIFICATION);
        return true;
    }

    /** The screen went dark with a card waiting: it gets its notification (see Triggers.approvalShown). */
    void noticeWaitingCard() {
        if (pendingConfirm == null || shownCard == null) return;
        noticeWaitingCard(shownCard);
    }

    private void noticeWaitingCard(Card card) {
        Triggers.approvalShown(svc, card.id, card.chat, card.text, 0, card.options == null && card.open,
                card.open ? card.options : null, card.from, card.action); // (the main thread: no caller here)
    }

    private boolean answerConfirm(String cardId, boolean approved, CardAnswer.Origin origin) {
        return answerConfirm(cardId, approved, origin, null);
    }

    private boolean answerConfirm(String cardId, boolean approved, CardAnswer.Origin origin, Runnable onClose) {
        Card card = answerable(cardId, origin);
        if (card == null) return false;
        if (!VoiceAnswers.originMayApprove(card.action, origin, approved)) return false;
        CodexLive.stopSpeech();
        ConfirmCallback cb = card.cb;
        final CardAnswer.Answer ans = new CardAnswer.Answer(approved, null, origin);
        runThenWake(() -> {
            card.heard = null;
            if (cardChat != null) hub.cardAnswered(cardChat);
            pendingConfirm = null;
            endCountdown();
            if (changing) endChange();
            paintHeard();
            confirmCard.setVisibility(View.GONE);
            cardOnly(false);
            if (onClose == null && cardChat != null && !"opencode".equals(cardChat.backend)) {
                hub.note(cardChat, Kind.STEP, asking ? svc.getString(R.string.card_note_skipped)
                        : approved ? svc.getString(R.string.card_note_approved, confirmText.getText().toString().trim())
                        : svc.getString(R.string.card_note_denied));
            }
            boolean holdForPress = approved && card.pressAfterApprove;
            if (holdForPress) startPressHold(card.id, card.key);
            refreshStatus();
            if (!holdForPress) showNext();
            if (cardFold.shouldFoldOnAnswer(approved, holdForPress, pendingConfirm != null, hasTypedText())) collapse();
            hub.changed();
            if (onClose != null) onClose.run();
        }, () -> cb.onAnswer(ans));
        return true;
    }

    // ------------------------------------------------------ claude events

    void onToolActivity(String tool) {
        hub.onToolActivity();
    }

    // --------------------------------------------------------------- views

    enum Kind { USER, MAYA, STEP, ERROR, NOTE }

    /** What a tool is doing right now (see setActivity), shown in the pill for a few seconds. */
    private String activity;
    private boolean activityBrowser;
    /** The browser tab of that step (see Browser.key), for the thumbnail. */
    private String activityTab;
    /** The chat whose agent took that step (null: an agent outside Maya's chats). */
    private String activityChat;
    private long activityAt;
    private static final long ACTIVITY_MS = 8_000;
    /** Working off the screen: how long the small pill shows something new (see refreshStatus). */
    private static final long BG_PILL_MS = 4_000;
    private String bgShown;
    private long bgAt;
    private final Runnable bgHide = this::refreshStatus;
    private final Runnable activityExpired = this::refreshStatus;

    /**
     * A tool's step ("Tapping “Send”"); browserTab: the background browser's tab it's in (it isn't using the phone), or
     * null; chat: whose agent it is (null: one outside Maya's chats).
     */
    void setActivity(String text, String browserTab, String chat) {
        activity = text;
        activityChat = chat;
        activityBrowser = browserTab != null;
        activityTab = browserTab;
        activityAt = android.os.SystemClock.elapsedRealtime();
        if (browserTab != null) screenSeen.put(browserTab, activityAt);
        svc.mainHandler().removeCallbacks(activityExpired);
        svc.mainHandler().postDelayed(activityExpired, ACTIVITY_MS + 100);
        refreshStatus();
    }

    /**
     * External status (the notify tool, an install's steps): shown on the calling chat's line until its next step.
     * chat: whose agent it is (null: one outside Maya's chats, or a rule's check: the chat shown).
     */
    void setStatus(String text, String chat) {
        Sessions.Session s = chat == null ? sessions.current : sessions.find(chat);
        if (s != null && text != null && !text.isEmpty()) {
            s.status = text;
            // a sub-agent's or a team member's of the chat shown: that chat's line says it too
            if (s != sessions.current && hub.topChat(s) == sessions.current) sessions.current.status = text;
        }
        refreshStatus(); // (the chat screen's line reads it at its next tick, its list at the next change)
    }

    /** Pill, face, badge and header from the hub's state. */
    private void refreshStatus() {
        running = hub.runningCount() > 0;
        boolean working = running || controlling;
        if (working && !wasWorking) maybePeek();
        wasWorking = working;
        boolean paused = svc.paused();
        boolean fresh = activity != null && android.os.SystemClock.elapsedRealtime() - activityAt < ACTIVITY_MS;
        boolean browsing = fresh && activityBrowser && !controlling; // only the background browser: the phone is free
        // working, but not on the screen (the background browser, Linux tools, thinking): the phone is the user's, so
        // the pill says so above the status and the ring is calm; on the screen (ControlIndicator) the look stays loud
        boolean background = !paused && !controlling && (running || browsing) && pendingConfirm == null;
        // (what the chats say is read only when the pill shows it: it may read the engine's progress; working in the
        // background, only for the few seconds the pill shows, see below)
        String text = pendingConfirm == null ? (paused || controlling || browsing || background ? null : hub.pillText())
                : handsOn ? svc.getString(R.string.bubble_pill_hands_on, clip(confirmText.getText().toString(), 90))
                : svc.getString(asking ? R.string.bubble_pill_waiting_answer : R.string.bubble_pill_waiting_approval);
        // (its chat is in front: the card is there, and the label would cover what is being approved)
        if (pendingConfirm != null && !handsOn && hub.viewing(cardChat)) text = null;
        // On Maya's own screens without a waiting UI, keep only the small face reachable without a covering pill label.
        if (WaitingScreens.hideCollapsedPillInMaya(Screen.anyOpen() || Screen.current() != null,
                expanded, pendingConfirm != null, handsOn, noteListening, controlling)) {
            text = null;
        }
        if (paused && pendingConfirm == null) {
            text = HandBack.taken() ? null : svc.getString(R.string.bubble_pill_paused); // (HandBackBar says it then)
        } else if (controlling && pendingConfirm == null) {
            // the step and Stop are in the slim strip at the very top, in the status bar's band (see ControlStrip)
            text = null;
        } else if (browsing && pendingConfirm == null) {
            text = activity;
        }
        // Whose screen the picture shows. With several agents at work their steps alternate, and following the latest
        // one made the picture jump between them and close on every step that had no screen. So it stays on the
        // screen it shows (or the one the user paged to) for as long as that agent works there, and only then moves
        // on: to the latest step's screen, or the first there is.
        String want = null;
        if (!paused && pendingConfirm == null && !controlling) {
            java.util.List<String> keys = thumbKeys();
            if (thumbPick != null && !keys.contains(thumbPick)) thumbPick = null;
            if (thumbPick != null) want = thumbPick;
            else if (thumbTab != null && keys.contains(thumbTab) && screenFresh(thumbTab)) want = thumbTab;
            // the latest step's screen, unless its agent is done (its screen shows nothing any more); an agent
            // outside Maya's chats has no chat to be done
            else if (browsing && activityTab != null && (keys.contains(activityTab) || thumbName(activityTab).isEmpty())) want = activityTab;
            else { // the screen that last had a step, if one did lately: an agent that only thinks shows nothing
                long best = 0;
                for (String k : keys) {
                    Long t = screenSeen.get(k);
                    if (t != null && t > best && screenFresh(k)) {
                        best = t;
                        want = k;
                    }
                }
            }
        }
        thumbTab = want;
        if (!paused && !background && (controlling || browsing || hub.runningCount() > 0) && pendingConfirm == null && !Prefs.menuHinted(svc)) {
            text = text == null ? svc.getString(R.string.bubble_pill_hold_hint)
                    : svc.getString(R.string.bubble_pill_status_hold_hint, text);
        }
        if (!noteListening) { // while dictating a note the pill shows what's heard
            CharSequence shown = text;
            boolean small = false;
            if (background && (text != null || running)) {
                // working off the screen: the phone is the user's, so the pill is small and brief, one line for a few
                // seconds when there's something new (it stayed on the screen the whole time); the calm ring says the rest
                // (an agent outside Maya's chats in the background browser: its own step, no chat's text)
                long t = android.os.SystemClock.elapsedRealtime();
                // new is a chat starting or ending, another chat taking the latest step, or a reply: not every step
                Sessions.Session about = hub.pillChat();
                int n = hub.runningCount();
                String now = n == 0 ? text.toString() : null;
                String key = n + "|" + (about == null ? "" : about.id) + (n == 0 ? "|" + now : "");
                if (!key.equals(bgShown)) {
                    bgShown = key;
                    bgAt = t;
                }
                if (n > 0 && t - bgAt < BG_PILL_MS) now = hub.pillText(); // (the chats' words, while they show)
                small = true;
                shown = now;
                if (now == null || t - bgAt >= BG_PILL_MS) shown = null;
                else {
                    root.removeCallbacks(bgHide);
                    root.postDelayed(bgHide, BG_PILL_MS - (t - bgAt) + 50);
                }
            } else bgShown = null;
            st.size(pill, uiCtx(), small ? 11f : 13f);
            pill.setPaddingRelative(dp(small ? 9 : 12), dp(small ? 4 : 8), dp(small ? 9 : 12), dp(small ? 4 : 8));
            pill.setMaxWidth(dp(small ? 170 : 250));
            pill.setMaxLines(small ? 1 : 2);
            pill.setText(shown == null ? "" : shown);
            pill.setVisibility(shown == null ? View.GONE : View.VISIBLE);
        }
        ring.setCalm(background);
        // in control: a solid accent pill, so it's clear not to touch the phone
        pill.setTextColor(controlling ? st.onAccent : st.text);
        pill.setBackground(rounded(controlling ? st.accent : st.bg, 18, st.accent, 1));
        badge.setVisibility(!expanded && hub.anyUnread() ? View.VISIBLE : View.GONE);
        updateThumb();
        setWorking(!paused && (running || controlling || browsing));
        updateHeader();
        if (cardOnly) { // whatever the refresh showed again stays out of the way of the card on its own
            for (int i = 0; i < panel.getChildCount(); i++) {
                View v = panel.getChildAt(i);
                if (v != confirmCard && !(changing && v == composer) && v.getVisibility() != View.GONE) {
                    if (!beforeCardOnly.containsKey(v)) beforeCardOnly.put(v, v.getVisibility());
                    v.setVisibility(View.GONE);
                }
            }
        }
        if (!expanded) {
            try {
                wm.updateViewLayout(root, lp);
            } catch (Exception ignored) {
            }
        }
        refreshControlStrip();
    }

    /**
     * C7: while Maya controls the phone (on the screens where its label showed, and not while a card, pause or the
     * lock screen has its own message), the slim strip at the top replaces the long marigold pill label.
     */
    private void refreshControlStrip() {
        if (controlStrip == null) return;
        boolean fullChatInFront = Screen.current() instanceof ChatActivity;
        boolean on = controlling && pendingConfirm == null && !svc.paused() && !locked
                && root != null && !removed && (root.getVisibility() == View.VISIBLE || !fullChatInFront);
        if (!on) {
            controlStrip.hide();
            return;
        }
        boolean fresh = activity != null && android.os.SystemClock.elapsedRealtime() - activityAt < ACTIVITY_MS;
        controlStrip.show(fresh && !activityBrowser ? activity : null);
    }

    // ------------------------------------------------------ browser thumbnail

    private FrameLayout thumbWindow;
    private WindowManager.LayoutParams thumbLp;
    private BrowserThumb thumb;
    /** The tab the pill says an agent browses now, the one being watched, and the one the user swiped away (when). */
    private String thumbTab, thumbWatching;
    /**
     * Made tiny by the user (dragged off a side): the picture sits inside the pill, next to its text, until a tap on
     * it brings it back. Kept (Prefs.thumbMini), so it starts the way the user last left it.
     */
    private boolean thumbMini;

    /**
     * A window of its own (in the bubble's, the space under the face beside it would take the app's touches), added
     * after the bubble's so it's above it.
     */
    private void createThumb() {
        thumbWindow = new FrameLayout(svc);
        thumb = new BrowserThumb(svc, new BrowserThumb.Actions() {
            @Override
            public void open() {
                if (thumbTab == null) return;
                if (thumbTab.startsWith(Background.KEY)) { // a background chat's screen: its chat has the bigger picture
                    String id = thumbTab.substring(Background.KEY.length());
                    if (Background.outside(id)) { // a session outside Maya's: the Sessions tab shows it, with Stop
                        svc.startActivity(new android.content.Intent(svc, MonitorActivity.class)
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
                        return;
                    }
                    if (sessions.find(id) == null) return;
                    svc.startActivity(ChatActivity.openIntent(svc, id));
                    return;
                }
                svc.startActivity(new android.content.Intent(svc, BrowserActivity.class).putExtra("key", thumbTab)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
            }

            @Override
            public void dismiss() { // not gone: tiny, in the pill
                thumbMini = true;
                Prefs.setThumbMini(svc, true);
                updateThumb();
            }

            @Override
            public void page(int by) { // the next agent's screen, round and round
                java.util.List<String> keys = thumbKeys();
                if (keys.size() < 2) return;
                int at = keys.indexOf(thumbTab);
                thumbPick = keys.get(at < 0 ? 0 : (at + by + keys.size()) % keys.size());
                thumbTab = thumbPick;
                updateThumb();
            }

            @Override
            public void restore() {
                thumbMini = false;
                Prefs.setThumbMini(svc, false);
                updateThumb();
            }

            @Override
            public void drag(float dx, float dy) {
                if (!thumbDragging) { // taken from where it is now, wherever that was counted from
                    int[] at = new int[2];
                    thumbWindow.getLocationOnScreen(at);
                    thumbDragX = at[0];
                    thumbDragY = thumbLp.y;
                    thumbDragging = true;
                }
                thumbLp.gravity = Gravity.TOP | Gravity.START;
                thumbLp.x = Math.round(thumbDragX + dx);
                thumbLp.y = Math.round(thumbDragY + dy);
                try {
                    wm.updateViewLayout(thumbWindow, thumbLp);
                } catch (Exception ignored) {
                }
            }

            @Override
            public void drop(float dx, float dy, boolean cancelled) {
                if (!thumbDragging) return;
                thumbDragging = false;
                Rect all = wm.getCurrentWindowMetrics().getBounds();
                int x = Math.round(thumbDragX + dx), y = Math.round(thumbDragY + dy), mid = x + thumbLp.width / 2;
                if (!cancelled && (mid < all.left || mid > all.right)) { // dragged off a side: hidden for this run
                    dismiss();
                    return;
                }
                int[] home = thumbHome(thumbLp.width);
                if (home != null && Math.abs(x - home[0]) < dp(28) && Math.abs(y - home[1]) < dp(28)) {
                    thumbX = thumbY = -1; // let go at its place under the pill: it goes with the bubble again
                } else {
                    thumbX = x / (float) Math.max(1, all.width());
                    thumbY = y / (float) Math.max(1, all.height());
                }
                Prefs.setThumbPlace(svc, thumbX, thumbY);
                updateThumb();
            }

            @Override
            public void resize(int width) {
                int full = usable().width();
                if (full <= 0) return;
                float scale = Math.max(THUMB_MIN, Math.min(THUMB_MAX, width / (float) full));
                if (Math.abs(scale - thumbScale) < 0.004f) return;
                thumbScale = scale;
                placeThumb();
                root.removeCallbacks(saveThumbScale); // kept once the finger rests
                root.postDelayed(saveThumbScale, 400);
            }
        });
        thumbScale = Prefs.thumbScale(svc);
        thumbMini = Prefs.thumbMini(svc);
        float[] place = Prefs.thumbPlace(svc);
        thumbX = place[0];
        thumbY = place[1];
        thumbWindow.addView(thumb, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        thumbWindow.setVisibility(View.GONE);
        // the bubble's own flags, so its position counts from the same place (see placeThumb)
        thumbLp = new WindowManager.LayoutParams(dp(160), dp(328),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        thumbLp.gravity = Gravity.TOP | Gravity.START;
        wm.addView(thumbWindow, thumbLp);
    }

    /**
     * The live thumbnail shows while the pill says an agent browses, unless swiped away or that tab is open full screen,
     * and only while the bubble shows and stays still: it watches the tab's frames (Browser.watch, the screencast the
     * live views use) only then.
     */
    private void updateThumb() {
        if (thumbWindow == null) return;
        boolean moving = faceDragging() || (windowAnim != null && windowAnim.isRunning());
        boolean on = thumbTab != null && !thumbTab.equals(BrowserActivity.front)
                && !expanded && !locked && !moving && root.getVisibility() == View.VISIBLE
                && pill.getVisibility() == View.VISIBLE
                && (thumbTab.startsWith(Background.KEY) || Browser.available(svc));
        if (on) on = placeThumb();
        if (on) { // several agents with a screen: the picture says which one it shows, and pages through them
            java.util.List<String> keys = thumbKeys();
            int at = keys.indexOf(thumbTab);
            thumb.setPager(at + 1, at < 0 ? 0 : keys.size(), thumbName(thumbTab)); // (a screen not in the list: no pager)
        }
        if (!on || !thumbMini) pillRoom(0, false);
        thumbWindow.setVisibility(on ? View.VISIBLE : View.GONE);
        String want = on ? thumbTab : null;
        if (java.util.Objects.equals(want, thumbWatching)) return;
        if (thumbWatching != null) Browser.unwatch(thumbWatching, thumb);
        backgroundPoll = null;
        thumbWatching = want;
        if (want == null) return;
        thumb.clear();
        if (want.startsWith(Background.KEY)) watchBackground(want.substring(Background.KEY.length()));
        else Browser.watch(svc, want, thumb);
    }

    /** The poll that feeds the thumbnail a background chat's screen; another one, or null, ends it. */
    private Runnable backgroundPoll;

    private void watchBackground(final String chat) {
        backgroundPoll = new Runnable() {
            @Override
            public void run() {
                if (backgroundPoll != this) return;
                final Runnable me = this;
                new Thread(() -> {
                    byte[] jpg = Background.frame(svc, chat, 480, 70);
                    android.graphics.Bitmap b = jpg == null ? null : android.graphics.BitmapFactory.decodeByteArray(jpg, 0, jpg.length);
                    if (b != null && backgroundPoll == me) thumb.onFrame(b, b.getWidth(), b.getHeight());
                }).start();
                root.postDelayed(this, 700);
            }
        };
        root.post(backgroundPoll);
    }

    /**
     * Under the pill, on the bubble's side like the pill: about 40% of the screen's width at the page's shape, smaller
     * if it would run off the bottom. False: no room.
     */
    /** The picture's width as a share of the screen's: the user's own (Prefs.thumbScale), within these. */
    private static final float THUMB_MIN = 0.16f, THUMB_MAX = 0.62f;
    private float thumbScale = 0.4f;
    private final Runnable saveThumbScale = new Runnable() {
        @Override
        public void run() {
            Prefs.setThumbScale(svc, thumbScale);
        }
    };

    /** The user's own place for the picture (shares of the screen; x < 0: under the pill, with the bubble). */
    private float thumbX = -1, thumbY = -1;
    private boolean thumbDragging;
    private float thumbDragX, thumbDragY;

    /** Where the picture sits under the pill, as left and top from the screen's corner; null before the pill's layout. */
    private int[] thumbHome(int w) {
        if (pill.getHeight() == 0) return null;
        boolean right = (lp.gravity & Gravity.HORIZONTAL_GRAVITY_MASK) == Gravity.END;
        int fromEdge = lp.x + (right ? root.getWidth() - pill.getRight() : pill.getLeft());
        int width = wm.getCurrentWindowMetrics().getBounds().width();
        return new int[]{right ? width - fromEdge - w : fromEdge, lp.y + pill.getBottom() + dp(6)};
    }

    /** When each screen (a key as thumbTab's) last had a step: the picture stays on one only while it is in use. */
    private final java.util.Map<String, Long> screenSeen = new java.util.HashMap<>();
    private static final long SCREEN_FRESH_MS = 20_000;

    private boolean screenFresh(String key) {
        Long t = screenSeen.get(key);
        return t != null && SystemClock.elapsedRealtime() - t < SCREEN_FRESH_MS;
    }

    /** The screen the user paged the picture to (a key as thumbTab's), or null: the latest step's. */
    private String thumbPick;

    /** Every screen there is to show now: working chats' and sub-agents' hidden screens and browser tabs. */
    private java.util.List<String> thumbKeys() {
        java.util.List<Sessions.Session> l = new java.util.ArrayList<>();
        for (Sessions.Session s : sessions.all) if (s.running) l.add(s); // only these have a screen worth watching
        // a fixed order (the chat list's own changes with every message): a chat, then its sub-agents as started
        java.util.Collections.sort(l, (x, y) -> {
            int c = (x.parent.isEmpty() ? x.id : x.parent).compareTo(y.parent.isEmpty() ? y.id : y.parent);
            if (c != 0) return c;
            if (x.parent.isEmpty() != y.parent.isEmpty()) return x.parent.isEmpty() ? -1 : 1;
            return Integer.compare(x.slot, y.slot);
        });
        java.util.List<String> keys = new java.util.ArrayList<>();
        for (Sessions.Session s : l) {
            if (!s.running) continue; // a finished agent's screen rests until it closes: nothing to watch
            if (Background.displayOf(s.id) != android.view.Display.DEFAULT_DISPLAY) keys.add(Background.KEY + s.id);
            else if (Browser.running() && Browser.hasTab(Browser.key(s.id))) keys.add(Browser.key(s.id));
        }
        // sessions from outside Maya working on a hidden screen of their own (a paired computer, Termux)
        java.util.List<String> outside = Background.outsideActive();
        java.util.Collections.sort(outside); // a fixed order, as the chats': taking turns doesn't move the pager
        for (String k : outside) if (Background.outsideHidden(k)) keys.add(Background.KEY + k);
        return keys;
    }

    /** Whose screen a key is: the chat's or sub-agent's name. */
    private String thumbName(String key) {
        if (key == null) return "";
        for (Sessions.Session s : sessions.all)
            if (key.equals(Background.KEY + s.id) || key.equals(Browser.key(s.id))) return s.label();
        if (key.startsWith(Background.KEY) && Background.outside(key.substring(Background.KEY.length())))
            return Background.outsideName(svc, key.substring(Background.KEY.length()));
        return "";
    }

    private LinearLayout helpersList;
    private String helpersShown = "";

    /** A row over the chat: the chat it opens (null: none), its dot's colour, name and word; here: the chat shown. */
    private static final class HelperRow {
        final Sessions.Session opens;
        final int dot;
        final String name, word;
        final boolean here;

        HelperRow(Sessions.Session opens, int dot, String name, String word, boolean here) {
            this.opens = opens;
            this.dot = dot;
            this.name = name;
            this.word = word;
            this.here = here;
        }
    }

    /**
     * The open chat's team and sub-agents as rows above its messages (dot, name, state) in the chat screen's words: a
     * team's leader, then its members (in a member's chat too, that one marked), then the chat's sub-agents; in a
     * sub-agent's chat, whose it is. A tap opens one in the app.
     */
    private void renderHelpers(Sessions.Session ses) {
        if (helpersList == null) return;
        java.util.List<HelperRow> l = new java.util.ArrayList<>();
        if (ses != null) {
            // (as the chat screen's team bar: a member's own chat shows its team too)
            Sessions.Session owner = ses.parent.isEmpty() ? ses : ses.member.isEmpty() ? null : hub.sessions.find(ses.parent);
            Team t = owner == null ? null : owner.team;
            if (t != null) {
                l.add(new HelperRow(owner, owner.running ? st.accent : st.ok, svc.getString(R.string.team_leader),
                        TeamUi.leaderWord(svc, owner, Team.waits(hub, owner)), owner == ses));
                for (Team.Member m : t.members) {
                    Sessions.Session h = Team.session(hub, owner.id, m.id);
                    l.add(new HelperRow(h, dotOf(h), m.name, TeamUi.state(svc, h), h == ses));
                }
            }
            if (ses.parent.isEmpty()) for (Sessions.Session h : Helpers.of(hub, ses.id))
                l.add(new HelperRow(h, dotOf(h), h.title, TeamUi.helperWord(svc, h), false));
            else if (ses.member.isEmpty()) { // a sub-agent's chat: back to the chat that started it
                Sessions.Session parent = hub.sessions.find(ses.parent);
                if (parent != null) l.add(new HelperRow(parent, st.muted, svc.getString(R.string.helper_of, parent.label()), "", false));
            }
        }
        StringBuilder sig = new StringBuilder();
        for (HelperRow h : l)
            sig.append(h.opens == null ? "" : h.opens.id).append(h.dot).append(h.name).append(h.word).append(h.here).append('|');
        if (sig.toString().equals(helpersShown)) return;
        helpersShown = sig.toString();
        helpersList.removeAllViews();
        helpersList.setVisibility(l.isEmpty() ? View.GONE : View.VISIBLE);
        if (l.isEmpty()) return;
        LinearLayout rows = new LinearLayout(svc);
        rows.setOrientation(LinearLayout.VERTICAL);
        for (final HelperRow h : l) {
            LinearLayout r = new LinearLayout(svc);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPaddingRelative(dp(2), dp(7), dp(2), dp(7));
            r.addView(Ui.dot(svc, h.dot, 8));
            TextView n = Ui.single(st.text(svc, h.name, 13f, h.here ? 600 : 400, st.text));
            n.setPaddingRelative(dp(8), 0, dp(8), 0);
            r.addView(n, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            if (!h.word.isEmpty()) {
                TextView word = Ui.single(st.text(svc, h.word, 11f, 400, h.here ? st.text : st.muted));
                word.setMaxWidth(dp(150));
                r.addView(word);
            }
            boolean opens = h.opens != null && !h.here;
            View chevron = Ui.icon(svc, R.drawable.ms_chevron_right, st.muted, 16);
            if (!opens) chevron.setVisibility(View.INVISIBLE); // (the words stay in line with the others')
            r.addView(chevron);
            if (opens) r.setOnClickListener(v -> {
                svc.startActivity(ChatActivity.openIntent(svc, h.opens.id));
                collapse();
            });
            rows.addView(r, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        if (l.size() > 4) { // many: they scroll, the messages keep their room
            ScrollView down = new ScrollView(svc);
            down.setOverScrollMode(View.OVER_SCROLL_NEVER);
            down.addView(rows);
            helpersList.addView(down, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(4 * 34 + 14)));
        } else helpersList.addView(rows);
    }

    /** A sub-agent's or member's dot, as its card has it: at work, failed, stopped, or done (ready). */
    private int dotOf(Sessions.Session h) {
        if (h == null) return st.ok;
        return h.running ? st.accent : "failed".equals(h.outcome) ? st.err : "stopped".equals(h.outcome) ? st.muted : st.ok;
    }

    private int pillRoomPx;
    private boolean pillRoomRight;

    /** Room inside the pill, at one end, for the tiny picture (0: none): its text moves over. */
    private void pillRoom(int px, boolean right) {
        if (px == pillRoomPx && (px == 0 || right == pillRoomRight)) return;
        pillRoomPx = px;
        pillRoomRight = right;
        pill.setMinHeight(px > 0 ? dp(48) : 0);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(12) + (right ? 0 : px), dp(8), dp(12) + (right ? px : 0), dp(8));
    }

    private boolean placeThumb() {
        if (thumbDragging) return true; // it follows the finger meanwhile
        if (pill.getHeight() == 0) return false; // not laid out yet: its layout listener comes back here
        Rect usable = usable();
        boolean right = (lp.gravity & Gravity.HORIZONTAL_GRAVITY_MASK) == Gravity.END;
        thumb.setMini(thumbMini);
        if (thumbMini) { // tiny, inside the pill at the end the full picture hangs from
            int mh = dp(40), mw = mh * Browser.WIDTH / Browser.HEIGHT;
            pillRoom(mw + dp(6), right);
            thumbLp.width = mw;
            thumbLp.height = mh;
            thumbLp.gravity = Gravity.TOP | (right ? Gravity.END : Gravity.START);
            thumbLp.x = lp.x + (right ? root.getWidth() - pill.getRight() : pill.getLeft()) + dp(6);
            thumbLp.y = lp.y + pill.getTop() + Math.max(dp(3), (pill.getHeight() - mh) / 2);
            try {
                wm.updateViewLayout(thumbWindow, thumbLp);
            } catch (Exception ignored) {
            }
            return true;
        }
        boolean free = thumbX >= 0;
        int[] loc = new int[2];
        root.getLocationOnScreen(loc);
        int below = pill.getBottom() + dp(6);
        int room = free ? usable.height() - dp(12) : usable.bottom - loc[1] - below - dp(12);
        int w = Math.min(Math.round(usable.width() * thumbScale), room * Browser.WIDTH / Browser.HEIGHT);
        if (w < dp(56)) return false;
        int h = w * Browser.HEIGHT / Browser.WIDTH;
        thumbLp.width = w;
        thumbLp.height = h;
        if (free) { // where the user put it, kept on the screen
            Rect all = wm.getCurrentWindowMetrics().getBounds();
            thumbLp.gravity = Gravity.TOP | Gravity.START;
            thumbLp.x = Math.max(usable.left, Math.min(usable.right - w, Math.round(thumbX * all.width())));
            thumbLp.y = Math.max(0, Math.min(usable.bottom - usable.top - h, Math.round(thumbY * all.height())));
            thumb.setGripLeft(false);
        } else {
            thumb.setGripLeft(right);
            thumbLp.gravity = Gravity.TOP | (right ? Gravity.END : Gravity.START);
            // the pill's edge by the face: from the window's right edge when the bubble is on the right
            thumbLp.x = lp.x + (right ? root.getWidth() - pill.getRight() : pill.getLeft());
            thumbLp.y = lp.y + below;
        }
        try {
            wm.updateViewLayout(thumbWindow, thumbLp);
        } catch (Exception ignored) {
        }
        return true;
    }

    /** The full-screen browser came to the front or went away: no thumbnail over its own tab. */
    void onBrowserScreen() {
        updateThumb();
    }

    /** Thinking face plus a gentle pulse while Claude is working; smiling face when idle. */
    private void setWorking(boolean on) {
        setWorking(on, false);
    }

    private boolean faceDragging() {
        return dismissWindow != null && dismissWindow.getVisibility() == View.VISIBLE;
    }

    /** The drawing on the floating face now (thinking, paused, fired up…). */
    private int faceRes;

    /** Shows the drawing for this state, or the user's picture (issue #10) in every state, with its own shadow. */
    private void showFace(int res) {
        faceRes = res;
        android.graphics.drawable.Drawable own = Face.bubble(svc);
        if (own == null) face.setImageResource(res);
        else if (face.getDrawable() != own) {
            face.setImageDrawable(own);
            // an animated picture (issue #68) plays as it comes on: once, or for good (Settings)
            if (own instanceof android.graphics.drawable.Animatable) ((android.graphics.drawable.Animatable) own).start();
        }
        // Birdie is a cut-out with no outline to cast a box-shaped shadow from; a picture draws its own (Face.bubble)
        if (face.getOutlineProvider() != null) face.setOutlineProvider(null);
    }

    /** An animated picture on the bubble plays again from its start: the phone was just unlocked (issue #68). */
    void replayFace() {
        if (face.getDrawable() instanceof android.graphics.drawable.Animatable) {
            android.graphics.drawable.Animatable a = (android.graphics.drawable.Animatable) face.getDrawable();
            a.stop();
            a.start();
        }
    }

    /** Maya's look changed in Settings: the new face now, and in the chat panel's replies. */
    void applyFace() {
        setWorking(working, true); // (Birdie's starred ring, or the round one around a picture)
        replayFace(); // (a new picture, or how it plays: from its start)
        if (!expanded && !showingList) renderCurrent();
    }

    /** Birdie when no task runs: listening while the mic hears, resting otherwise. */
    private int restFace() {
        return listeningFace ? R.drawable.maya_birdie_listening : R.drawable.maya_birdie_rest;
    }

    /** The starred ring over Birdie's working pose turns on or off (smooth, endless, about 2.4 s a turn). */
    private void spinStarRing(boolean on) {
        if (starRing == null) return;
        if (on) {
            starRing.setVisibility(View.VISIBLE);
            if (ringSpin == null) {
                ringSpin = android.animation.ObjectAnimator.ofFloat(starRing, View.ROTATION, 0f, 360f);
                ringSpin.setDuration(2400);
                ringSpin.setInterpolator(new android.view.animation.LinearInterpolator());
                ringSpin.setRepeatCount(ValueAnimator.INFINITE);
                ringSpin.setRepeatMode(ValueAnimator.RESTART);
                ringSpin.start();
            }
        } else {
            if (ringSpin != null) {
                ringSpin.cancel();
                ringSpin = null;
            }
            starRing.setRotation(0f);
            starRing.setVisibility(View.GONE);
        }
    }

    private void setWorking(boolean on, boolean force) {
        working = on;
        listeningFace = Voice.listening() || CodexLive.listening();
        // Birdie gets the starred ring over the working pose; a picture picked in Settings keeps the round ring
        boolean own = Face.bubble(svc) != null;
        ring.setSpinning(on && own);
        spinStarRing(on && !own);
        // keep the fired-up / bracing face while the bubble is being dragged; an open microphone shows listening
        if (force || !faceDragging()) showFace(listeningFace ? R.drawable.maya_birdie_listening
                : on ? R.drawable.maya_birdie_working_plain : restFace());
        if (on && breathing == null) {
            breathing = ValueAnimator.ofFloat(1f, own ? 0.9f : 0.96f); // Birdie only wobbles a little
            breathing.setDuration(750);
            breathing.setRepeatMode(ValueAnimator.REVERSE);
            breathing.setRepeatCount(ValueAnimator.INFINITE);
            breathing.addUpdateListener(a -> {
                float s = (float) a.getAnimatedValue();
                face.setScaleX(s);
                face.setScaleY(s);
            });
            breathing.start();
        } else if (!on && breathing != null) {
            breathing.cancel();
            breathing = null;
            face.setScaleX(1f);
            face.setScaleY(1f);
        }
    }

    /** The shown chat's turns: steps, thinking and words, folded into one card once each run is over (see Turns). */
    private final Turns turns;
    /** Each step's row as the user left it in the panel (the chat screen keeps its own). */
    private final java.util.Map<Sessions.Msg, Integer> rowState = new java.util.WeakHashMap<>();

    /** What the turns ask of the panel: a small window over other apps, so the step's own screens open in the app. */
    private final class TurnsHost implements Turns.Host {
        private final WorkUi.Host rows = new WorkUi.Host() {
            @Override
            public void full(Sessions.Msg m) {
                openInApp(false, null, sessions.current.messages.indexOf(m)); // (that step's, not just its chat)
            }

            @Override
            public void opened(WorkUi.Row r) {
            }

            @Override
            public void livePicture(Sessions.Msg m) {
                openInApp(false);
            }

            @Override
            public void toggled() {
                pinned = false; // (the row the user touched stays where it is)
            }

            @Override
            public void liveToggle() {
                openInApp(false); // (the run's live panel is in the app)
            }

            @Override
            public boolean liveShown() {
                return false;
            }

            @Override
            public void leaving() {
                collapse(); // (the picture opens over the panel otherwise)
            }

            @Override
            public void words(TextView v, String text) {
                copyOnLongPress(v, text); // (no selection in an overlay window)
            }
        };

        @Override
        public LinearLayout messages() {
            return messages;
        }

        @Override
        public Sessions.Session ses() {
            return renderedFor != null ? renderedFor : sessions.current;
        }

        @Override
        public WorkUi.Host rows() {
            return rows;
        }

        @Override
        public Sessions.Msg found() {
            return null;
        }

        @Override
        public void longPress(View v, java.util.function.Supplier<String> text) {
            copyOnLongPress(v, text);
        }

        @Override
        public void copied() {
            toast(svc.getString(R.string.bubble_copied));
        }

        @Override
        public void oldSteps() {
            String id = ses().id;
            collapse();
            svc.startActivity(new android.content.Intent(svc, StepsActivity.class).putExtra("id", id)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        }

        @Override
        public java.util.Map<Sessions.Msg, Integer> rowState() {
            return rowState;
        }

        @Override
        public MayaChatStyle style() {
            return st;
        }
    }

    /** The shown chat's run changed while the panel was folded: its rows are synced when it opens. */
    private boolean turnsStale;

    /** The shown chat's turns as it is now: its running ones, or folded once its run is over (as in the chat screen). */
    private void syncTurns() {
        Sessions.Session ses = renderedFor;
        if (ses == null || ses != sessions.current) return;
        // (folded, a run's rows wait for the panel: each change went through all of a long run's steps, see expand)
        turnsStale = ses.running && !expanded;
        if (turnsStale) return;
        if (ses.running) turns.syncLive();
        else turns.endStreams();
        turns.syncOpen();
    }

    /**
     * A message with its files, in the order of the chat screen: the agent's steps and thinking in its turn's rows,
     * pictures under a reply, above what the user wrote. Pictures show, other files are chips that open them (a PDF
     * an agent saved to Downloads, say), and files sent to the chat's Linux tools chips that open Files where they
     * are. In a chat with a team, as there: what the leader or a member said in its
     * frame, and who in the team the user's message went to over it.
     */
    private void showMessage(Sessions.Msg m) {
        if (emptyHint != null) {
            messages.removeView(emptyHint);
            emptyHint = null;
        }
        if (m.kind == Kind.USER || m.turn) turns.endTurn();
        if (TeamUi.framed(m)) turns.gap();
        if (m.kind == Kind.STEP) { // a step or the agent's thinking: a row in its turn (one with files only isn't drawn)
            if (m.text.isEmpty() && !m.files.isEmpty()) return;
            turns.turn(m).step(m);
            followEnd();
            return;
        }
        boolean user = m.kind == Kind.USER;
        boolean sent = user && SystemClock.uptimeMillis() - sentAt < 3000; // (not a rule's or a schedule's)
        // (built in its frame, which then goes in once: the chat's oldest views go as it follows the end)
        LinearLayout frame = TeamUi.frameFor(svc, m);
        LinearLayout into = frame != null ? frame : messages;
        int head = frame != null ? frame.getChildCount() : 0;
        if (user && !m.to.isEmpty()) messages.addView(TeamUi.toLine(svc, m.to), Ui.overMessage(svc));
        if (m.scheduled) add(into, st.scheduledTag(svc), Ui.overMessage(svc)); // sent by Maya at the chat's scheduled time
        if (user && (!m.files.isEmpty() || !m.linux.isEmpty())) { // with files: over its words, at its end
            LinearLayout col = Ui.column(svc);
            col.setGravity(Gravity.END);
            final Sessions.Session ses = renderedFor;
            for (String id : m.files) {
                View av = showFile(col, id, true);
                if (m.text.isEmpty()) messageMenuOnLongPress(av, ses, m); // only files: the menu from them
            }
            for (String path : m.linux) { // a file in the chat's Linux tools: a chip that opens Files where it is
                LinearLayout.LayoutParams lp = Ui.wrap();
                lp.gravity = Gravity.END;
                lp.bottomMargin = dp(4);
                View lv = st.linuxFileChip(svc, path, folder -> openFiles(ses, folder));
                if (m.text.isEmpty() && m.files.isEmpty()) messageMenuOnLongPress(lv, ses, m);
                col.addView(lv, lp);
            }
            if (!m.text.isEmpty()) {
                LinearLayout.LayoutParams tp = Ui.wrap();
                tp.gravity = Gravity.END;
                tp.setMarginStart(dp(40));
                View tv = userBubble(m.text);
                messageMenuOnLongPress(tv, ses, m);
                col.addView(tv, tp);
            }
            if (m.edited) { // marked under it, as one without files
                LinearLayout.LayoutParams ep = Ui.wrap();
                ep.gravity = Gravity.END;
                col.addView(st.editedMark(svc), ep);
            }
            LinearLayout.LayoutParams cp = Ui.full();
            cp.topMargin = dp(10);
            messages.addView(col, cp);
        } else if (user) {
            showMessage(into, m.kind, m.text, m);
        } else {
            View v = !m.text.isEmpty() || m.files.isEmpty() ? showMessage(into, m.kind, m.text, m) : null;
            // (its words between steps fold with them, if short: not a team's framed ones)
            if (m.kind == Kind.MAYA && m.fromName.isEmpty() && v != null) turns.turn(m).said(m, v);
            if (m.kind == Kind.MAYA) for (String id : m.files) showFile(into, id, false); // pictures the reply names, under it
        }
        if (frame != null && frame.getChildCount() > head) {
            LinearLayout.LayoutParams fp = Ui.full();
            fp.topMargin = dp(12);
            messages.addView(frame, fp);
        }
        if (sent) scrollToEnd(); // what the user just sent shows, wherever they were reading
        else followEnd();
    }

    /** v into the chat, or into a team's frame as the chat screen puts it there: across it, under what's above. */
    private void add(LinearLayout into, View v, LinearLayout.LayoutParams p) {
        if (into != messages) {
            p = Ui.full();
            p.topMargin = dp(6);
        }
        into.addView(v, p);
    }

    /**
     * A message's file as the chat screen draws it (a picture, a tile if it can't be read, or a chip in the user's
     * colour), at the panel's size. user: in its message's column, else under the reply, in line with its text.
     */
    private View showFile(LinearLayout into, final String id, boolean user) {
        View v = Attachments.view(svc, id, true, 160, 220, 16, () -> openAttachment(id));
        android.view.ViewGroup.LayoutParams own = v.getLayoutParams(); // (a picture's size)
        LinearLayout.LayoutParams p = own != null ? new LinearLayout.LayoutParams(own.width, own.height) : Ui.wrap();
        if (user) {
            p.gravity = Gravity.END;
            p.bottomMargin = dp(4);
            into.addView(v, p);
            return v;
        }
        p.topMargin = dp(6);
        p.setMarginStart(dp(4)); // in line with the reply's text (no avatar since Maya 3)
        add(into, v, p);
        return v;
    }

    private void openAttachment(String id) {
        collapse();
        Attachments.open(svc, id);
    }

    /**
     * A link in a reply to a file the shown chat got (see Ui.LinkSpan): that attachment, opened as a tap on it would.
     * False: none.
     */
    boolean openFileNamed(String path) {
        String id = Attachments.named(renderedFor, path);
        if (id == null) return false;
        openAttachment(id);
        return true;
    }

    /** Files for the chat, at a folder of its Linux tools (a sent file's: where it is), as the chat screen opens it. */
    private void openFiles(Sessions.Session ses, String folder) {
        collapse();
        android.content.Intent i = new android.content.Intent(svc, FilesActivity.class)
                .putExtra(FilesActivity.EXTRA_PATH, folder).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
        if (ses != null) i.putExtra(FilesActivity.EXTRA_CHAT, ses.id);
        svc.startActivity(i);
    }

    /** A message's text as its kind draws it, added into the chat or a frame; returns its view (null: nothing drawn). */
    private View showMessage(LinearLayout into, Kind kind, String text, Sessions.Msg m) {
        if (text == null) return null;
        turns.gap();
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(10);
        View v;
        switch (kind) {
            case USER: {
                View tv = userBubble(text);
                messageMenuOnLongPress(tv, renderedFor, m);
                p.gravity = Gravity.END;
                p.setMarginStart(dp(40));
                if (m.edited) { // marked under it
                    LinearLayout col = Ui.column(svc);
                    col.setGravity(Gravity.END);
                    col.addView(tv, Ui.wrap());
                    col.addView(st.editedMark(svc), Ui.wrap());
                    v = col;
                    break;
                }
                v = tv;
                break;
            }
            case MAYA: { // Maya 3: replies read as plain text in the panel, as in the app's chat
                java.util.List<String[]> parts = Ui.tableParts(text);
                if (parts.size() == 1 && "text".equals(parts.get(0)[0])) {
                    v = replyText(text);
                } else { // a reply with tables: its text and its tables, one under the other
                    LinearLayout col = new LinearLayout(svc);
                    col.setOrientation(LinearLayout.VERTICAL);
                    for (String[] part : parts) {
                        boolean table = "table".equals(part[0]);
                        boolean quote = "quote".equals(part[0]);
                        boolean math = "math".equals(part[0]);
                        // a long press on a table or a formula copies it as written, as in the app's chat
                        View pv = table ? Ui.tableView(svc, part[1], this::collapse, cell -> {
                            Ui.linkifyForService(cell, this::collapse);
                            copyOnLongPress(cell, part[1]);
                        }, st) : quote ? Ui.quoteBox(svc, replyText(part[1]), part[1], () -> android.widget.Toast
                                .makeText(svc, R.string.chat_copied, android.widget.Toast.LENGTH_SHORT).show(), st)
                                : math ? Ui.mathBlock(svc, part[1], part[2], f -> copyOnLongPress(f, part[1]), st)
                                : replyText(part[1]);
                        // its text copies the whole reply, as one without tables does (no selection in an overlay)
                        if (!table && !math) copyOnLongPress(quote ? ((android.view.ViewGroup) pv).getChildAt(0) : pv, text);
                        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(table
                                ? LinearLayout.LayoutParams.WRAP_CONTENT : LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT);
                        if (col.getChildCount() > 0) pp.topMargin = dp(10);
                        if (table || math) pp.setMarginStart(dp(4));
                        col.addView(pv, pp);
                    }
                    v = col;
                }
                copyOnLongPress(v, text); // a long press copies the reply, as before the icons below
                // under it, as in the app's chat: copy all of it, read it aloud, quote it, fork the chat from here
                LinearLayout whole = Ui.column(svc);
                whole.addView(v, Ui.full());
                final Sessions.Session ses = renderedFor;
                whole.addView(st.replyActions(svc, text, () -> toast(svc.getString(R.string.bubble_copied)),
                        () -> quoteIntoBox(text), m != null && ses != null && ses.parent.isEmpty() ? () -> fork(ses, m) : null),
                        Ui.wrap());
                v = whole;
                p.width = LinearLayout.LayoutParams.MATCH_PARENT;
                p.topMargin = dp(14);
                break;
            }
            case NOTE: { // something that changed in the chat itself (its agent), not a step of a run
                if (m != null && m.freeLimit) {
                    v = FreeLimitCard.build(svc, hub, renderedFor, text, st);
                    p.width = LinearLayout.LayoutParams.MATCH_PARENT;
                    break;
                }
                if (m != null && m.noPictures) {
                    final Sessions.Session chat = renderedFor;
                    v = NoPicturesCard.build(svc, text, () -> {
                        if (chat == null) return;
                        svc.startActivity(ChatActivity.openIntent(svc, chat.id).putExtra("choose_model", true));
                    }, st);
                    p.width = LinearLayout.LayoutParams.MATCH_PARENT;
                    break;
                }
                if (m != null && m.modelTrouble) {
                    final Sessions.Session chat = renderedFor;
                    v = ModelTroubleCard.build(svc, text, () -> {
                        if (chat == null || hub == null) return;
                        TroubleRetry.Attempt attempt = TroubleRetry.attempt(chat, hub.busy(chat));
                        if (attempt == TroubleRetry.Attempt.MOVED_ON) {
                            toast(svc.getString(R.string.maya_model_card_moved_on));
                            return;
                        }
                        if (attempt != TroubleRetry.Attempt.SEND) return;
                        String err = hub.resume(chat);
                        if (err != null) toast(err);
                    }, () -> {
                        if (chat == null) return;
                        svc.startActivity(ChatActivity.openIntent(svc, chat.id).putExtra("choose_model", true)
                                .putExtra("retry_task", true));
                    }, st);
                    p.width = LinearLayout.LayoutParams.MATCH_PARENT;
                    break;
                }
                if (m != null && m.shopChoice != null) {
                    v = ShopChoiceCard.build(svc, hub, renderedFor, m, st, this::collapse);
                    p.width = LinearLayout.LayoutParams.MATCH_PARENT;
                    break;
                }
                TextView tv = st.text(svc, text, 12f, 400, st.muted);
                tv.setGravity(Gravity.CENTER);
                p.width = LinearLayout.LayoutParams.MATCH_PARENT;
                v = tv;
                break;
            }
            default: { // ERROR
                LinearLayout r = new LinearLayout(svc);
                r.setGravity(Gravity.TOP);
                r.addView(Ui.icon(svc, R.drawable.ms_error, st.err, 18));
                TextView tv = st.text(svc, text, 13f, 400, st.err);
                tv.setPaddingRelative(dp(8), 0, 0, 0);
                r.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
                p.width = LinearLayout.LayoutParams.MATCH_PARENT;
                v = r;
            }
        }
        if (kind != Kind.USER) copyOnLongPress(v, text); // (the user's has its menu)
        add(into, v, p);
        if (into == messages) followEnd(); // (the oldest ones go then: removed above a reader, they moved the text being read)
        if (into == messages && m != null && (m.noPictures || m.modelTrouble)) bringCardIntoView(v);
        return v;
    }

    /** Scrolls a card (and its buttons) above the keyboard once laid out, only while the chat was pinned to the end. */
    private void bringCardIntoView(final View card) {
        final Runnable bring = () -> {
            if (!pinned || card.getParent() == null || renderedFor == null) return;
            int max = Math.max(0, messages.getHeight() - scroll.getHeight());
            int want = card.getBottom() + messages.getPaddingBottom() + dp(12) - scroll.getHeight();
            scroll.scrollTo(0, Math.max(0, Math.min(max, want)));
        };
        card.post(bring);
        card.postDelayed(bring, 350);
    }

    /**
     * What the user wrote, in the chat screen's bubble (Ui.userBubble): its Markdown and formulas, a quote it starts
     * with in a box over it. As wide as the panel lets it (the panel isn't measured while folded).
     */
    private View userBubble(String text) {
        View v = st.userBubble(svc, text, 0, this::collapse, tv -> {
            st.size(tv, uiCtx(), 17f);
            Ui.linkifyForService(tv, this::collapse);
            tv.setLinkTextColor(st.accentText);
        });
        return v;
    }

    /**
     * A long press on the user's message: what the chat screen's sheet offers (ChatActivity.messageItems; Edit there
     * only), as a row under the message, since the bubble can't show a dialog. It goes on a pick or the next tap
     * elsewhere.
     */
    private void messageMenuOnLongPress(View v, final Sessions.Session ses, final Sessions.Msg m) {
        v.setOnLongClickListener(x -> {
            closeMessageMenu();
            java.util.List<Object[]> items = ChatActivity.messageItems(svc, hub, ses, m, input,
                    () -> toast(svc.getString(R.string.bubble_copied)), () -> quoteIntoBox(m.text), null,
                    () -> fork(ses, m));
            View block = v; // (under the whole message: its files, its "edited" mark)
            while (block.getParent() instanceof View && block.getParent() != messages) block = (View) block.getParent();
            if (items.isEmpty() || block.getParent() != messages) return false;
            LinearLayout row = new FitRow(svc, dp(6)); // (stacked when they don't fit)
            row.setGravity(Gravity.END);
            for (Object[] it : items) {
                Button b = smallButton(svc.getString((Integer) it[1]), y -> {
                    closeMessageMenu();
                    ((Runnable) it[2]).run();
                });
                b.setTextColor(st.text); // (as the sheet's items)
                android.graphics.drawable.Drawable icon = svc.getDrawable((Integer) it[0]).mutate();
                icon.setTint(st.text);
                icon.setBounds(0, 0, dp(16), dp(16));
                b.setCompoundDrawablesRelative(icon, null, null, null);
                b.setCompoundDrawablePadding(dp(6));
                row.addView(b);
            }
            LinearLayout.LayoutParams rp = Ui.full();
            rp.topMargin = dp(6);
            messages.addView(row, messages.indexOfChild(block) + 1, rp);
            messageMenu = row;
            return true;
        });
    }

    /** The row a long-pressed message shows (null: none), and the one a touch began outside of. */
    private View messageMenu, menuLeft;
    private float menuDownX, menuDownY;

    private void closeMessageMenu() {
        if (messageMenu != null && messageMenu.getParent() != null) ((android.view.ViewGroup) messageMenu.getParent()).removeView(messageMenu);
        messageMenu = menuLeft = null;
    }

    /** The panel's touches: a tap that began outside the message menu's row takes it away once it's done. */
    private void menuTouch(MotionEvent e, boolean done) {
        if (!done && e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            menuLeft = messageMenu != null && !touches(messageMenu, e) ? messageMenu : null;
            menuDownX = e.getRawX();
            menuDownY = e.getRawY();
        } else if (done && e.getActionMasked() == MotionEvent.ACTION_UP && menuLeft != null && menuLeft == messageMenu) {
            int slop = ViewConfiguration.get(svc).getScaledTouchSlop(); // (a scroll keeps it)
            if (Math.abs(e.getRawX() - menuDownX) < slop && Math.abs(e.getRawY() - menuDownY) < slop) closeMessageMenu();
        }
    }

    private static boolean touches(View v, MotionEvent e) {
        int[] at = new int[2];
        v.getLocationOnScreen(at);
        return e.getRawX() >= at[0] && e.getRawX() < at[0] + v.getWidth() && e.getRawY() >= at[1] && e.getRawY() < at[1] + v.getHeight();
    }

    /** A reply's text (or the text between its tables): Markdown, links tappable, a long press copies it. */
    private TextView replyText(String text) {
        TextView tv = st.text(uiCtx(), text, 15f, 400, st.text);
        CharSequence md = Ui.markdown(text, this::collapse, st); // **bold**, lists, `code`, [text](url) as a link…
        tv.setText(md);
        tv.setLineSpacing(0, 1.25f);
        tv.setPaddingRelative(dp(4), dp(2), dp(4), dp(2));
        tv.setLinkTextColor(st.accentText);
        Ui.linkifyForService(tv, this::collapse);
        MathRender.track(tv); // formulas, drawn as the engine has them (issue #110)
        copyOnLongPress(tv, Ui.linkCopy(md, 0, md.length())); // as shown, links as "text (address)"
        return tv;
    }

    private ImageButton paste;

    /** Show Paste while the field is focused and text is copied (the clipboard is only readable then). */
    private void updatePaste() {
        ClipboardManager cm = svc.getSystemService(ClipboardManager.class);
        android.content.ClipDescription d = input.hasFocus() ? cm.getPrimaryClipDescription() : null;
        boolean can = d != null && (d.hasMimeType("text/*") || d.hasMimeType("text/uri-list") || d.hasMimeType("image/*"))
                && !OtpCopy.held();
        paste.setVisibility(can ? View.VISIBLE : View.GONE);
    }

    private void pasteClip() {
        if (OtpCopy.held()) {
            toast(OtpCopy.LEAVE_IT);
            return;
        }
        ClipData clip = svc.getSystemService(ClipboardManager.class).getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) return;
        // a copied screenshot or photo is attached, not pasted as its address
        java.util.List<android.net.Uri> images = new java.util.ArrayList<>();
        for (int i = 0; i < clip.getItemCount(); i++) {
            android.net.Uri u = clip.getItemAt(i).getUri();
            if (u != null && RichEditText.isImage(svc, u, clip.getDescription())) images.add(u);
        }
        if (!images.isEmpty()) {
            pasteImages(images, () -> { });
            return;
        }
        CharSequence t = clip.getItemAt(0).coerceToText(svc);
        if (t == null || t.length() == 0) return;
        int a = Math.max(0, Math.min(input.getSelectionStart(), input.getSelectionEnd()));
        int b = Math.max(0, Math.max(input.getSelectionStart(), input.getSelectionEnd()));
        input.getText().replace(a, b, t);
        input.setSelection(a + t.length());
    }

    /**
     * Images pasted here, or picked in the keyboard's clipboard: copied into Maya's storage, then the chat opens in
     * the app with them attached and the draft kept, to check or remove them before sending (issue #6).
     */
    private void pasteImages(java.util.List<android.net.Uri> uris, Runnable done) {
        toast(uris.size() == 1 ? svc.getString(R.string.chat_adding)
                : svc.getResources().getQuantityString(R.plurals.chat_adding_files, uris.size(), uris.size()));
        new Thread(() -> {
            java.util.ArrayList<String> ids = new java.util.ArrayList<>();
            String err = null;
            for (android.net.Uri u : uris) {
                try {
                    ids.add(Attachments.importUri(svc, u));
                } catch (Exception e) {
                    err = e.getMessage();
                }
            }
            final String error = err;
            input.post(() -> {
                done.run();
                if (error != null) toast(error);
                if (!ids.isEmpty()) openInApp(false, ids);
            });
        }).start();
    }

    private void copyOnLongPress(View v, String text) {
        copyOnLongPress(v, () -> text);
    }

    private void copyOnLongPress(View v, java.util.function.Supplier<String> text) {
        v.setOnLongClickListener(x -> {
            ClipboardManager cm = svc.getSystemService(ClipboardManager.class);
            cm.setPrimaryClip(ClipData.newPlainText("Maya", text.get()));
            toast(svc.getString(R.string.bubble_copied));
            return true;
        });
    }

    /** At (about) the end of the chat, where new messages show: set as the user scrolls. */
    private boolean pinned = true;
    /** When the user last sent a message from the bubble: that one shows, wherever they were reading. */
    private long sentAt;

    /** A new message or step: the chat follows it only while the user is at its end. */
    private void followEnd() {
        if (pinned) scrollToEnd();
    }

    private void scrollToEnd() {
        pinned = true;
        // the oldest go: none is being read. "Show earlier messages" stays over the rest (and comes, to bring them back);
        // not into a turn that still changes (its steps would fold into a card no longer there)
        int keep = messages.getChildCount() > 0 && messages.getChildAt(0) == earlier ? 1 : 0;
        boolean cut = false;
        while (messages.getChildCount() > Sessions.PAGE + keep && !turns.holds(messages.getChildAt(keep))) {
            messages.removeViewAt(keep);
            cut = true;
        }
        if (cut) {
            shownBack = Sessions.PAGE;
            if (keep == 0) {
                earlier = ChatActivity.earlierRow(svc, R.string.chat_earlier);
                earlier.setOnClickListener(v -> showEarlier());
                messages.addView(earlier, 0, Ui.full());
            }
        }
        // a jump, not fullScroll's animation: its frames on the way read as "scrolled up" and unpinned the chat
        scroll.post(() -> scroll.scrollTo(0, messages.getHeight()));
    }

    private TextView subtitle, stripText;
    private View modelChip;
    /** The Linux tools chip under the title, on or off as on the chat screen. */
    private LinearLayout linuxTag;
    private LinearLayout bgChip;
    private LinearLayout approvals;
    /** -1 not asked yet, 0 not set up, 1 paired but its helper isn't running, 2 connected (as in ChatActivity). */
    private volatile int bgState = -1;
    private volatile boolean linuxInstalled;
    private volatile boolean linuxChecked;

    private void checkBackground(boolean now) {
        final long seq = bgCheck.start(SystemClock.elapsedRealtime(), now);
        if (seq == 0L) return;
        new Thread(() -> {
            boolean hasLinux = Linux.installed(svc);
            int st = !Background.setUp(svc) ? 0 : Background.alive(svc) ? 2 : 1;
            java.util.Map<String, String> texts = ChatActivity.keptDraftTexts();
            svc.runOnMain(() -> {
                if (!bgCheck.apply(seq)) return; // a newer load already landed
                boolean linuxChanged = !linuxChecked || linuxInstalled != hasLinux;
                linuxInstalled = hasLinux;
                linuxChecked = true;
                bgState = st;
                if (bgChip != null) bgChip.setVisibility(!showingList && linuxInstalled ? View.VISIBLE : View.GONE);
                paintBackgroundChip();
                java.util.Map<String, ChatActivity.Draft> drafts = ChatActivity.keptDrafts(texts);
                boolean draftsChanged = !sameDrafts(listDrafts, drafts);
                listDrafts = drafts;
                if (expanded && showingList && (draftsChanged || linuxChanged && picking)) scheduleSessionListRefresh();
            });
        }).start();
    }

    private void paintBackgroundChip() {
        if (bgChip == null) return;
        Sessions.Session ses = sessions.current;
        boolean on = ses != null && ses.background && bgState != 0;
        bgChip.getChildAt(0).setBackground(Ui.oval(bgState == 2 ? st.ok : bgState == 1 ? st.err : st.muted));
        ((ImageView) bgChip.getChildAt(1)).setImageTintList(android.content.res.ColorStateList.valueOf(on ? st.accentText : st.muted));
        bgChip.setBackground(st.rounded(svc, on ? st.accentSoft : st.card, 14));
        bgChip.setContentDescription(svc.getString(R.string.background_title) + ": " + svc.getString(
                bgState == 2 ? R.string.chat_bg_connected : bgState == 1 ? R.string.chat_bg_disconnected
                        : bgState == 0 ? R.string.chat_bg_not_set_up : R.string.chat_bg_checking));
    }

    /**
     * Opens the chat with its Background mode sheet, which connects by itself when the helper isn't running (connecting
     * may walk Settings, which can't happen under the open bubble).
     */
    private void backgroundChipTapped() {
        openBackgroundSheet();
    }

    private void openBackgroundSheet() {
        openChatSheet("background");
    }

    /**
     * The chat's own screen, with one of its sheets open (ChatActivity reads the extra): "background", "approvals",
     * "linux".
     */
    private void openChatSheet(String sheet) {
        if (sessions.current == null) return;
        svc.startActivity(ChatActivity.openIntent(svc, sessions.current.id).putExtra(sheet, true));
        collapse();
    }

    private LinearLayout strip;
    private Button nextBtn, stopBtn;
    private EngineUi.ChatCard engineCard;

    /** The chat screen's Stop and Next (WorkLine.pill), at the strip's height. */
    private Button stripPill(String s, int ink, int fill) {
        Button b = st.pillButton(svc, s, ink, fill);
        b.setMinHeight(dp(34));
        b.setMinimumHeight(dp(34));
        return b;
    }

    /** The strip's own clock while the panel shows a chat at work: its time and the engine's progress move on. */
    private final Runnable stripTick = () -> {
        if (stripShows()) paintStrip();
    };

    /** A small header icon (20dp glyph in a 36dp target), in the app's muted style. */
    private android.widget.ImageButton toolIcon(int icon, String description, int tint, View.OnClickListener l) {
        android.widget.ImageButton b = Ui.iconButton(svc, icon, description, tint);
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        b.setPaddingRelative(dp(8), dp(8), dp(8), dp(8));
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(36), dp(36)));
        b.setOnClickListener(l);
        return b;
    }

    private android.widget.ImageButton panelIcon(int icon, String description, View.OnClickListener l) {
        android.widget.ImageButton b = Ui.iconButton(svc, icon, description, st.muted);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        b.setOnClickListener(l);
        return b;
    }

    private Button smallButton(String label, View.OnClickListener l) {
        Button b = new Button(svc);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(st.muted);
        st.size(b, uiCtx(), 13f);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPaddingRelative(dp(10), dp(6), dp(10), dp(6));
        b.setBackground(rounded(st.card, 12, 0, 0));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.setMarginStart(dp(6));
        b.setLayoutParams(p);
        return b;
    }

    private Button actionButton(String label, int color) {
        Button b = new Button(svc);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(st.text);
        b.setTypeface(st.sans(svc, 600));
        st.size(b, uiCtx(), 16f);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPaddingRelative(dp(16), dp(10), dp(16), dp(10));
        b.setBackground(rounded(color, 16, 0, 0));
        return b;
    }

    private GradientDrawable rounded(int fill, int radiusDp, int stroke, int strokeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) d.setStroke(dp(strokeDp), stroke);
        return d;
    }

    private GradientDrawable circle(int fill, int stroke, int strokeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(fill);
        if (strokeDp > 0) d.setStroke(dp(strokeDp), stroke);
        return d;
    }

    @SuppressWarnings("deprecation")
    private Rect realDisplayBounds() {
        try {
            android.hardware.display.DisplayManager dm = svc.getSystemService(android.hardware.display.DisplayManager.class);
            android.view.Display d = dm == null ? null : dm.getDisplay(android.view.Display.DEFAULT_DISPLAY);
            if (d != null) {
                android.graphics.Point p = new android.graphics.Point();
                d.getRealSize(p);
                if (p.x > 0 && p.y > 0) return new Rect(0, 0, p.x, p.y);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private Rect screen() {
        Rect b = new Rect(wm.getCurrentWindowMetrics().getBounds());
        Rect real = realDisplayBounds();
        int[] sz = resolveScreenSize(b.width(), b.height(),
                real == null ? 0 : real.width(), real == null ? 0 : real.height(), pendingOrientation);
        return new Rect(0, 0, sz[0], sz[1]);
    }

    /** Navigation with Back/Home/Recents buttons (3- or 2-button), not gestures: the bar is a full button row. */
    private boolean navButtons() {
        android.graphics.Insets nav = wm.getCurrentWindowMetrics().getWindowInsets()
                .getInsetsIgnoringVisibility(android.view.WindowInsets.Type.navigationBars());
        return Math.max(nav.bottom, Math.max(nav.left, nav.right)) >= dp(40);
    }

    /** The screen without the status bar (or camera cutout) and the navigation bar, wherever they are. */
    private Rect usable() {
        android.view.WindowMetrics m = wm.getCurrentWindowMetrics();
        Rect b = new Rect(m.getBounds());
        android.graphics.Insets in = m.getWindowInsets().getInsetsIgnoringVisibility(
                android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
        Rect real = realDisplayBounds();
        int[] u = resolveUsableRect(b.width(), b.height(), in.left, in.top, in.right, in.bottom,
                real == null ? 0 : real.width(), real == null ? 0 : real.height(), pendingOrientation, dp(24));
        return new Rect(u[0], u[1], u[2], u[3]);
    }

    private int dp(int v) {
        return Math.round(v * uiCtx().getResources().getDisplayMetrics().density);
    }

    private static String clip(String s, int n) {
        s = s.replace('\n', ' ');
        return s.length() > n ? s.substring(0, n - 1) + "…" : s;
    }

    private void vibrate(long ms) {
        try {
            if (vibrator != null) vibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
        } catch (Exception ignored) {
        }
    }

    private void toast(String s) {
        Toast.makeText(svc, s, Toast.LENGTH_SHORT).show();
    }

    /** Drags the collapsed bubble; a tap without movement expands it. */
    private final class DragListener implements View.OnTouchListener {
        private final int slop = ViewConfiguration.get(svc).getScaledTouchSlop();
        private float downX, downY;
        private int startX, startY;
        private boolean dragging, menu;
        private final Runnable hold = () -> {
            holdRing.cancel();
            if (locked) return; // (up on the lock screen only while it listens, issue #160: no menu there)
            menu = true;
            openMenu();
        };

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getRawX();
                    downY = e.getRawY();
                    startX = lp.x;
                    startY = lp.y;
                    dragging = false;
                    menu = false;
                    if (radial.isOpen()) radial.close(true);
                    face.postDelayed(hold, ViewConfiguration.getLongPressTimeout());
                    holdRing.begin(ViewConfiguration.getLongPressTimeout());
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                    if (menu) { // held: slide onto an action
                        radial.hover(e.getRawX(), e.getRawY());
                        return true;
                    }
                    if (!dragging && Math.hypot(dx, dy) > slop) {
                        face.removeCallbacks(hold);
                        holdRing.cancel();
                        dragging = true;
                        // Switch to left-anchored coordinates for free dragging. On the right the bubble is laid out
                        // mirrored (face at the window's right end, the status line to its left); unmirrored, the face
                        // sits at the left end. The window is placed so the face stays under the finger: with the
                        // status line showing, it used to jump left by that line's width.
                        int[] loc = new int[2];
                        face.getLocationOnScreen(loc);
                        int[] rootLoc = new int[2];
                        root.getLocationOnScreen(rootLoc);
                        boolean mirrored = collapsed.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
                        int faceLeft = loc[0] - rootLoc[0];
                        if (mirrored) faceLeft = Math.max(0, root.getWidth() - faceLeft - face.getWidth());
                        lp.gravity = Gravity.TOP | Gravity.START;
                        collapsed.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
                        // where the face's centre is relative to the window position, in screen pixels
                        faceOffX = faceLeft + face.getWidth() / 2;
                        faceOffY = loc[1] - rootLoc[1] + face.getHeight() / 2;
                        startX = loc[0] - faceLeft;
                        lpToScreenY = rootLoc[1] - startY; // window y vs screen y (status bar, insets)
                        if (windowAnim != null) windowAnim.cancel();
                        showFace(R.drawable.maya_birdie_listening);
                        ((View) face.getParent()).animate().scaleX(1.14f).scaleY(1.14f)
                                .setInterpolator(new OvershootInterpolator(3f)).setDuration(220).start();
                    }
                    if (dragging) {
                        int x = startX + (int) dx, y = startY + (int) dy;
                        showDismissTarget(true);
                        boolean wasOver = overTarget;
                        if (overDismiss(x, y)) {
                            // elastic snap onto the target, like chat heads
                            if (!wasOver) {
                                int[] t = targetCenter();
                                animateWindowTo(t[0] - faceOffX, t[1] - faceOffY - lpToScreenY, 200,
                                        new OvershootInterpolator(2.4f), null);
                            }
                            feedArcs();
                            return true;
                        }
                        if (wasOver && windowAnim != null) windowAnim.cancel();
                        lp.x = x;
                        lp.y = y;
                        wm.updateViewLayout(root, lp);
                        followWaves();
                        feedArcs();
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    face.removeCallbacks(hold);
                    holdRing.cancel();
                    if (menu) {
                        radial.release();
                        return true;
                    }
                    if ((noteListening || talkListening) && !dragging) { // dictating: a tap ends it
                        Voice.finishListening();
                        return true;
                    }
                    if (dragging) {
                        ((View) face.getParent()).animate().scaleX(1f).scaleY(1f).setDuration(160).start();
                        if (overTarget) {
                            endArcs(true);
                            dismissToNotification();
                            return true;
                        }
                        endArcs(false);
                        showDismissTarget(false);
                        setWorking(!svc.paused() && (running || controlling), true);
                        // fling to the nearest edge with a little bounce
                        final boolean right = lp.x + faceOffX > screen().width() / 2;
                        // on the right it is mirrored again at the end: the window goes where the face will be then,
                        // whatever else (the status line) makes it wider than the face
                        int edgeX = right ? screen().width() - dp(6) - 2 * faceOffX : dp(6);
                        final int y = Math.max(dp(40), Math.min(lp.y, screen().height() - dp(160)));
                        animateWindowTo(edgeX, y, 340, new OvershootInterpolator(1.4f), () -> {
                            Prefs.saveBubblePos(svc, right ? 1 : 0, lp.y);
                            applyCollapsedParams();
                            wm.updateViewLayout(root, lp);
                            followWaves();
                            updateThumb();
                        });
                    } else {
                        maybeTip();
                        if (!cardOnly && hub.openPendingRunChat(svc, false)) return true;
                        // the user's choice: talk (listen with the chat closed, waves under the bubble, then send),
                        // the chat in the app, or the panel; a waiting card always opens the panel
                        String action = Prefs.tapAction(svc);
                        if (pendingConfirm != null) expand();
                        else if ("talk".equals(action) && hub.runningCount() == 0 && !CodexLive.on()) talk(false);
                        else {
                            selectStatusChat();
                            if ("app".equals(action)) openInApp(false);
                            else expand();
                        }
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    face.removeCallbacks(hold);
                    holdRing.cancel();
                    if (menu) return true;
                    endArcs(false);
                    showDismissTarget(false);
                    setWorking(!svc.paused() && (running || controlling), true);
                    return true;
                default:
                    return false;
            }
        }
    }
}
