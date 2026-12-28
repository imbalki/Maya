package app.maya;

import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * "You're in control": the small bar while the person has the phone in the middle of a task, with the one button that
 * hands it back, and Stop. After a quiet spell it asks once whether it may go on (see {@link HandBackQuiet}); only the
 * person's tap or words ever do that. Main thread only.
 */
final class HandBackBar {
    private static final long TICK_MS = 500;

    private final MayaService svc;
    private final WindowManager wm;
    private final HandBackQuiet quiet = new HandBackQuiet();
    private LinearLayout bar;
    private WindowManager.LayoutParams at;
    private boolean on, asking, spoke;
    /** How far under the status bar the person dragged it (px), and where the keyboard begins (0: closed). */
    private int down, keyboard;

    HandBackBar(MayaService svc) {
        this.svc = svc;
        wm = svc.getSystemService(WindowManager.class);
    }

    /** The question is showing: a plain yes or no answers it. */
    boolean asking() {
        return asking && shown();
    }

    private boolean shown() {
        return on && bar != null && bar.getVisibility() == View.VISIBLE;
    }

    void show() {
        if (on) return;
        on = true;
        asking = spoke = false;
        quiet.taken(SystemClock.uptimeMillis());
        rebuild();
        svc.mainHandler().removeCallbacks(tick);
        svc.mainHandler().postDelayed(tick, TICK_MS);
    }

    void hide() {
        if (!on) return;
        on = asking = false;
        svc.mainHandler().removeCallbacks(tick);
        if (spoke) Voice.stopSpeaking();
        spoke = false;
        drop();
    }

    /** The words live voice heard (never the words themselves: only what they mean). */
    void said(HandBackWords.Said s) {
        if (!on) return;
        CodexLive.stopSpeech();
        if (s == HandBackWords.Said.CONTINUE) handBack();
        else if (s == HandBackWords.Said.STOP) svc.takeBackControl();
        else if (s == HandBackWords.Said.NOT_YET) notYet();
    }

    private void handBack() {
        if (on) svc.resume();
    }

    private void notYet() {
        if (!asking) return;
        asking = false;
        if (spoke) Voice.stopSpeaking();
        spoke = false;
        rebuild();
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!on) return;
            long now = SystemClock.uptimeMillis(), touch = svc.autoPauser().lastTouch();
            boolean locked = Triggers.locked(svc);
            Bubble b = svc.bubble();
            boolean card = b != null && b.confirming();
            visible();
            boolean due = quiet.due(now, touch, locked || card || svc.autoPauser().personOnCall());
            if (due && shown()) ask(); // (behind Maya's open panel it waits until it can be seen)
            if (quiet.giveUp(now, touch)) svc.takenTooLong();
            else svc.takenCheck();
            if (on) svc.mainHandler().postDelayed(this, TICK_MS);
        }
    };

    private void ask() {
        asking = true;
        rebuild();
        if (!shown()) {
            asking = false;
            return;
        }
        quiet.asked();
        String q = svc.getString(R.string.handback_question);
        if (CodexLive.on()) {
            CodexLive.sayToPerson(q); // (silent when live voice's speaker is off)
        } else if (SpokenAsk.aloud(svc, ChatHub.get(svc).latestRunning())) {
            spoke = true;
            Voice.speak(svc, q);
        }
    }

    // ------------------------------------------------------------------ the window

    /** Not on the lock screen, nor over Maya's own open panel or a card. */
    void visible() {
        if (bar == null) return;
        Bubble b = svc.bubble();
        boolean show = !Triggers.locked(svc) && (b == null || !b.expanded());
        if ((bar.getVisibility() == View.VISIBLE) != show) bar.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    void onKeyboardTop(int top) {
        if (keyboard == top) return;
        keyboard = top;
        place();
    }

    /** Built anew for another text, theme, text size or screen shape. */
    void rebuild() {
        drop();
        if (!on) return;
        Configuration c = svc.getResources().getConfiguration();
        boolean large = c.fontScale > 1.15f || c.screenWidthDp < 340;
        MayaChatStyle style = MayaChatStyle.of(svc);
        LinearLayout box = new LinearLayout(svc);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(16), dp(4), dp(4), dp(4));
        box.setBackground(style.outlined(svc, style.card, 28, style.line, 1));
        box.setAccessibilityPaneTitle(svc.getString(R.string.handback_title));

        TextView label = style.text(svc, svc.getString(asking ? R.string.handback_question : R.string.handback_title), 15f, 600, style.text);
        label.setGravity(Gravity.CENTER_VERTICAL);
        label.setMinHeight(dp(48));
        label.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);

        LinearLayout buttons = new LinearLayout(svc);
        buttons.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        ImageButton stop = new ImageButton(svc);
        stop.setImageResource(R.drawable.ic_stop);
        stop.setImageTintList(android.content.res.ColorStateList.valueOf(style.text));
        stop.setBackground(style.rounded(svc, style.card2, 24));
        stop.setContentDescription(svc.getString(R.string.menu_stop_task));
        stop.setOnClickListener(v -> {
            CodexLive.stopSpeech();
            svc.takeBackControl();
        });
        buttons.addView(stop, new LinearLayout.LayoutParams(dp(48), dp(48)));
        if (asking) {
            add(buttons, R.string.handback_not_yet, false, large, style, this::notYet);
            add(buttons, R.string.handback_yes, true, large, style, this::handBack);
        } else {
            add(buttons, R.string.handback_done, true, large, style, this::handBack);
        }

        boolean two = large || asking; // the question and its answers don't fit beside each other
        box.setOrientation(two ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        if (two) {
            box.addView(label, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            box.addView(buttons, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        } else {
            label.setMaxLines(2);
            label.setEllipsize(TextUtils.TruncateAt.END);
            box.addView(label, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            box.addView(buttons);
        }
        box.setOnTouchListener(new Drag());

        Rect r = screen();
        // only as large as the bar itself: every other touch goes to the app
        at = new WindowManager.LayoutParams(Math.min(r.width() - dp(16), dp(560)), WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
        at.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        at.setFitInsetsTypes(0);
        at.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        at.y = r.top + dp(4) + down;
        try {
            wm.addView(box, at);
            bar = box;
        } catch (Exception e) { // no bar: holding the bubble still offers both
            return;
        }
        box.addOnLayoutChangeListener((v, l, t, rr, b, ol, ot, or, ob) -> {
            if (b - t != ob - ot) v.post(this::place);
        });
        visible();
    }

    private void add(LinearLayout row, int text, boolean main, boolean fill, MayaChatStyle style, Runnable tap) {
        Button b = new Button(svc);
        b.setText(text);
        b.setAllCaps(false);
        style.size(b, svc, 15f);
        b.setTypeface(style.sans(svc, 600));
        b.setTextColor(main ? style.onAccent : style.text);
        b.setBackground(style.rounded(svc, main ? style.accent : style.card2, 24));
        b.setStateListAnimator(null);
        b.setMinWidth(dp(48));
        b.setMinimumWidth(dp(48));
        b.setMinHeight(dp(48));
        b.setMinimumHeight(dp(48));
        b.setPadding(dp(16), dp(6), dp(16), dp(6));
        b.setOnClickListener(v -> {
            CodexLive.stopSpeech();
            tap.run();
        });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(fill ? 0 : LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, fill ? 1 : 0);
        p.setMarginStart(dp(8));
        row.addView(b, p);
    }

    private void drop() {
        if (bar == null) return;
        try {
            wm.removeViewImmediate(bar);
        } catch (Exception ignored) {
        }
        bar = null;
    }

    /** The screen without the status bar, the camera cutout and the navigation bar. */
    private Rect screen() {
        android.view.WindowMetrics m = wm.getCurrentWindowMetrics();
        android.graphics.Insets in = m.getWindowInsets().getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
        Rect r = new Rect(m.getBounds());
        r.left += in.left;
        r.top += in.top;
        r.right -= in.right;
        r.bottom -= in.bottom;
        return r;
    }

    /** Where it was dragged to, but always under the status bar and above the keyboard. */
    private void place() {
        if (bar == null) return;
        Rect r = screen();
        int top = r.top + dp(4), bottom = (keyboard > r.top ? Math.min(keyboard, r.bottom) : r.bottom) - bar.getHeight() - dp(4);
        int y = Math.max(top, Math.min(top + down, bottom));
        if (y == at.y) return;
        at.y = y;
        try {
            wm.updateViewLayout(bar, at);
        } catch (Exception ignored) {
        }
    }

    private final class Drag implements View.OnTouchListener {
        private float from;
        private int start;

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                CodexLive.stopSpeech();
                from = e.getRawY();
                start = at.y - screen().top - dp(4);
            } else if (e.getActionMasked() == MotionEvent.ACTION_MOVE) {
                down = Math.max(0, start + Math.round(e.getRawY() - from));
                place();
            }
            return true;
        }
    }

    private int dp(int v) {
        return Ui.dp(svc, v);
    }
}
