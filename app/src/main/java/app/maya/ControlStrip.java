package app.maya;

import android.animation.ValueAnimator;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * C7: while Maya operates the phone, a slim strip in the status bar's own band at the very top (no taller than the
 * status bar): dark and slightly see-through, white words ("Maya is using your phone · step", one line) and Stop at
 * the right end. It is two accessibility overlays: the strip itself takes no focus and lets every touch through; the
 * Stop window is touchable and stops the task with one tap (MayaService.takeBackControl, as the notification does).
 * Neither is read by Maya's screen reading (all accessibility overlays are skipped) or taken into Maya's own
 * screenshots (MayaService.setBubblePassThrough hides it). No full-screen overlay: see ControlIndicator.
 */
final class ControlStrip {
    private static final long PERIOD_MS = 5200, REDRAW_MS = 90;

    private final MayaService svc;
    private final WindowManager wm;
    private FrameLayout stripWindow, stopWindow;
    private StripView stripView;
    private TextView label, stop;
    private boolean showing, registered, shortTitle;
    private String shownStep;
    private int height, safeLeft, safeRight, stopWidth;
    private WindowManager.LayoutParams stopLp;
    private boolean passThrough;
    private float phase;
    private long phaseAt;
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!showing || stripView == null) return;
            if (!ControlStripRules.animates(true, screenOn(), ValueAnimator.areAnimatorsEnabled(), powerSave())) {
                stopAnim();
                return;
            }
            long now = SystemClock.uptimeMillis();
            if (phaseAt == 0) phaseAt = now;
            phase = ((now - phaseAt) % PERIOD_MS) / (float) PERIOD_MS;
            stripView.setPhase(phase);
            svc.mainHandler().postDelayed(this, REDRAW_MS);
        }
    };
    private final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            updateAnim();
        }
    };

    ControlStrip(MayaService svc) {
        this.svc = svc;
        this.wm = svc.getSystemService(WindowManager.class);
    }

    /** Shows the strip with this step (null: the title alone), or updates it if already showing. Main thread. */
    void show(String step) {
        shownStep = step;
        if (!showing) add();
        showing = true;
        String text = shortTitle ? svc.getString(R.string.control_title_short)
                : ControlStripRules.text(svc.getString(R.string.control_title), step);
        if (label != null && !text.equals(label.getText().toString())) label.setText(text);
        updateAnim();
    }

    /** Takes the strip away and stops its glow. Main thread. */
    void hide() {
        if (!showing && stripWindow == null) return;
        showing = false;
        stopAnim();
        svc.mainHandler().removeCallbacks(tick);
        if (registered) {
            registered = false;
            try {
                svc.unregisterReceiver(screen);
            } catch (Exception ignored) {
            }
        }
        if (stopWindow != null) {
            try {
                wm.removeView(stopWindow);
            } catch (Exception ignored) {
            }
            stopWindow = null;
        }
        if (stripWindow != null) {
            try {
                wm.removeView(stripWindow);
            } catch (Exception ignored) {
            }
            stripWindow = null;
        }
        label = null;
        stop = null;
        stripView = null;
        stopLp = null;
    }

    /** The screen rotated: place the strip for the new width, cutout and status bar height. Main thread. */
    void onRotated() {
        if (!showing) return;
        String step = shownStep;
        hide();
        show(step);
    }

    /** While a gesture or Maya's own screenshot runs: hidden as the bubble is (see Bubble.setPassThrough). */
    void setPassThrough(boolean on) {
        passThrough = on;
        if (!showing || stripWindow == null) return;
        stripWindow.setVisibility(on ? View.INVISIBLE : View.VISIBLE);
        if (stopWindow != null) stopWindow.setVisibility(on ? View.INVISIBLE : View.VISIBLE);
        if (stopLp != null) {
            if (on) stopLp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            else stopLp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            try {
                wm.updateViewLayout(stopWindow, stopLp);
            } catch (Exception ignored) {
            }
        }
    }

    private void add() {
        WindowManager wmX = wm;
        android.view.WindowMetrics wmx = wmX.getCurrentWindowMetrics();
        int screenWidth = wmx.getBounds().width();
        WindowInsets wi = wmx.getWindowInsets();
        int status = wi.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top;
        android.graphics.Insets safe = wi.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
        int fallbackH = 0;
        if (status <= 0) {
            int id = svc.getResources().getIdentifier("status_bar_height", "dimen", "android");
            fallbackH = id > 0 ? svc.getResources().getDimensionPixelSize(id) : dp(24);
        }
        ControlStripRules.Band band = ControlStripRules.band(
                screenWidth, status, safe.top, safe.left, safe.right, fallbackH);
        height = band.height;
        int width = band.width;
        safeLeft = 0;
        safeRight = 0;
        DisplayCutout dc = wi.getDisplayCutout();
        int[][] rects = null;
        if (dc != null) {
            java.util.List<Rect> rs = dc.getBoundingRects();
            rects = new int[rs == null ? 0 : rs.size()][];
            for (int i = 0; rects != null && i < rects.length; i++) {
                Rect r = rs.get(i);
                rects[i] = r == null ? null : new int[]{r.left, r.top, r.right, r.bottom};
            }
        }
        stopWidth = dp(72);
        ControlStripRules.Place where = ControlStripRules.place(width, height,
                ControlStripRules.bandCutouts(rects, band.y, height, band.x, width),
                0, 0, stopWidth, dp(8));
        safeLeft = where.safeLeft;
        safeRight = where.safeRight;
        shortTitle = where.shortTitle;
        int textPx = (int) Math.min(sp(12f), height * 0.62f);

        stripView = new StripView(svc, height, width);
        stripWindow = new FrameLayout(svc);
        stripWindow.addView(stripView, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        label = new TextView(svc);
        label.setSingleLine(true);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        label.setTextColor(Color.WHITE);
        label.setTextSize(TypedValue.COMPLEX_UNIT_PX, textPx);
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        label.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        label.setIncludeFontPadding(false);
        label.setPaddingRelative(Math.max(0, where.labelLeft), 0, Math.max(0, width - where.labelRight), 0);
        label.setText(shortTitle ? svc.getString(R.string.control_title_short)
                : ControlStripRules.text(svc.getString(R.string.control_title), shownStep));
        stripWindow.addView(label, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        WindowManager.LayoutParams slp = new WindowManager.LayoutParams(width, height,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT);
        slp.gravity = Gravity.TOP | Gravity.START;
        slp.x = band.x;
        slp.y = band.y;
        slp.setFitInsetsTypes(0);
        slp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        try {
            wm.addView(stripWindow, slp);
        } catch (Exception e) {
            stripWindow = null;
            stripView = null;
            label = null;
            return;
        }

        stopWindow = new FrameLayout(svc);
        stop = new TextView(svc);
        stop.setText(R.string.control_stop);
        stop.setContentDescription(svc.getString(R.string.control_stop));
        stop.setTextColor(Color.WHITE);
        stop.setTextSize(TypedValue.COMPLEX_UNIT_PX, textPx);
        stop.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        stop.setGravity(Gravity.CENTER);
        stop.setIncludeFontPadding(false);
        stop.setSingleLine(true);
        stop.setClickable(true);
        stop.setFocusable(false);
        stop.setOnClickListener(v -> {
            CodexLive.stopSpeech();
            svc.takeBackControl();
        });
        android.graphics.drawable.GradientDrawable stopBg = new android.graphics.drawable.GradientDrawable();
        stopBg.setColor(svc.getColor(R.color.control_strip_stop_bg));
        stopBg.setStroke(Math.max(1, dp(1.5f)), svc.getColor(R.color.control_strip_border));
        stop.setBackground(stopBg);
        stopWindow.addView(stop, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        stopLp = new WindowManager.LayoutParams(stopWidth, height,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | (passThrough ? WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE : 0),
                PixelFormat.TRANSLUCENT);
        stopLp.gravity = Gravity.TOP | Gravity.START;
        stopLp.x = band.x + where.stopX;
        stopLp.y = band.y;
        stopLp.setFitInsetsTypes(0);
        stopLp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        try {
            wm.addView(stopWindow, stopLp);
        } catch (Exception e) {
            stopWindow = null;
            stop = null;
        }
        if (!registered) {
            registered = true;
            IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_ON);
            f.addAction(Intent.ACTION_SCREEN_OFF);
            f.addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED);
            try {
                if (Build.VERSION.SDK_INT >= 33) svc.registerReceiver(screen, f, Context.RECEIVER_NOT_EXPORTED);
                else svc.registerReceiver(screen, f);
            } catch (Exception e) {
                registered = false;
            }
        }
    }

    private void updateAnim() {
        boolean anim = showing && stripView != null
                && ControlStripRules.animates(true, screenOn(), ValueAnimator.areAnimatorsEnabled(), powerSave());
        if (anim) {
            if (phaseAt == 0) phaseAt = SystemClock.uptimeMillis();
            svc.mainHandler().removeCallbacks(tick);
            svc.mainHandler().post(tick);
        } else {
            stopAnim();
        }
    }

    private void stopAnim() {
        svc.mainHandler().removeCallbacks(tick);
        phaseAt = 0;
        if (phase != 0) {
            phase = 0;
            if (stripView != null) stripView.setPhase(0);
        }
    }

    private boolean screenOn() {
        PowerManager pm = svc.getSystemService(PowerManager.class);
        return pm == null || pm.isInteractive();
    }

    private boolean powerSave() {
        PowerManager pm = svc.getSystemService(PowerManager.class);
        return pm != null && pm.isPowerSaveMode();
    }

    private int dp(float v) {
        return Math.round(v * svc.getResources().getDisplayMetrics().density);
    }

    private float sp(float v) {
        return v * svc.getResources().getDisplayMetrics().scaledDensity;
    }

    /** Dark see-through fill and the thin neon border, with a soft glow that slowly travels along the edge. */
    private static final class StripView extends View {
        private final Paint bg = new Paint();
        private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowWide = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowNear = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private float phase;

        StripView(Context c, int h, int w) {
            super(c);
            float d = c.getResources().getDisplayMetrics().density;
            int border = c.getColor(R.color.control_strip_border);
            bg.setColor(c.getColor(R.color.control_strip_bg));
            edge.setColor(border);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(1.5f * d);
            glowWide.setColor(border);
            glowWide.setStyle(Paint.Style.STROKE);
            glowWide.setStrokeWidth(6f * d);
            glowWide.setAlpha(55);
            glowNear.setColor(border);
            glowNear.setStyle(Paint.Style.STROKE);
            glowNear.setStrokeWidth(3f * d);
            glowNear.setAlpha(140);
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            float d = getResources().getDisplayMetrics().density;
            float in = 1.5f * d;
            path.reset();
            path.addRect(in, in, Math.max(in + 1, w - in), Math.max(in + 1, h - in), Path.Direction.CW);
        }

        void setPhase(float p) {
            phase = p;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            c.drawColor(bg.getColor());
            if (path.isEmpty()) return;
            if (phase > 0f) {
                PathMeasure pm = new PathMeasure(path, false);
                float len = pm.getLength();
                if (len > 0f) {
                    float seg = Math.min(len * 0.38f, 240f * getResources().getDisplayMetrics().density);
                    float gap = Math.max(0.1f, len - seg);
                    DashPathEffect dash = new DashPathEffect(new float[]{seg, gap}, -phase * len);
                    glowWide.setPathEffect(dash);
                    glowNear.setPathEffect(dash);
                    c.drawPath(path, glowWide);
                    c.drawPath(path, glowNear);
                }
            }
            c.drawPath(path, edge);
        }
    }
}
