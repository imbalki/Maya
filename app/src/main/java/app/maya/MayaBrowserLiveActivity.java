package app.maya;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Maya's browser live view screen (N13: {@code BrowserLive.dc.html} and {@code BrowserPaused.dc.html}).
 *
 * <p>Uses only Buddy's existing {@link Browser} and {@link MayaService} APIs:
 * <ul>
 *   <li>Live frames via {@link Browser#watch}/{@link Browser#unwatch}</li>
 *   <li>Pause via {@link MayaService#pauseForBrowser(String)} when the user takes over</li>
 *   <li>Resume via {@link MayaService#resume()} ONLY when the user taps Carry on</li>
 *   <li>Typing goes straight to {@link Browser#insertText(String, String)} with password input,
 *       no autofill, no saved state, no logging, no TalkBack text leak, and {@code FLAG_SECURE}</li>
 *   <li>Root and every dialog window/button are protected via {@link MayaProtectedDialog} so an
 *       agent cannot read or tap controls even when "Let agents tap Maya's screens" is enabled</li>
 *   <li>Owns {@link BrowserActivity#front} in {@code onResume}/{@code onPause} via
 *       {@link MayaBrowserLogic.FrontToken} so an older activity cannot clear a newer one</li>
 *   <li>Approval cards live in {@link Bubble}'s overlay window and remain visible above</li>
 * </ul>
 */
public class MayaBrowserLiveActivity extends Activity implements Browser.Listener {
    static final String EXTRA_KEY = "key";
    static final String EXTRA_GUIDED = "guided";

    private static final long POLL_MS = 1000L;
    private static final long MARKS_POLL_MS = 500L;
    private static final MayaBrowserLogic.FrontToken<MayaBrowserLiveActivity> FRONT_TOKEN =
            new MayaBrowserLogic.FrontToken<>();

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable stateTick = new Runnable() {
        @Override
        public void run() {
            if (!started) return;
            refreshUi();
            main.postDelayed(this, POLL_MS);
        }
    };
    private final Runnable marksTick = new Runnable() {
        @Override
        public void run() {
            if (!started) return;
            if (Browser.marks(key) == null) {
                boxes = null;
                if (frameView != null) frameView.invalidate();
                return;
            }
            Browser.later(() -> {
                JSONArray next = Browser.markBoxes(key, false);
                main.post(() -> {
                    if (!started) return;
                    boxes = next;
                    if (frameView != null) frameView.invalidate();
                });
            });
            main.postDelayed(this, MARKS_POLL_MS);
        }
    };

    private String key = Browser.USER;
    private String frontToken;
    private boolean guided;
    private boolean started;
    private boolean watching;
    private boolean fullPreview;
    private boolean typingOpen;
    private boolean downloadPromptShown;
    private MayaLook.Style style;
    private volatile JSONArray boxes;

    private ScrollView scrollView;
    private View topHeader;
    private TextView addressBar;
    private LinearLayout downloadCard;
    private LinearLayout dialogCard;
    private TextView dialogMsg;
    private FrameView frameView;
    private FrameLayout frameHolder;
    private TextView framePlaceholder;
    private LinearLayout statusCard;
    private FrameLayout statusIconHolder;
    private TextView statusTitle;
    private TextView statusBody;
    private LinearLayout extraNoticeCard;
    private TextView extraNoticeBody;
    private LinearLayout typingBar;
    private EditText typeField;
    private MayaLook.FlowLayout actionTiles;
    private Button fullTileBtn;
    private LinearLayout pinnedActions;
    private Button takeOverBtn;
    private Button carryOnBtn;
    private AlertDialog addressDialog;
    private AlertDialog downloadDialog;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window w = getWindow();
        if (w != null) {
            // Live browser pages may hold passwords, codes or sign-ins.
            w.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        key = MayaBrowserLogic.resolveKey(getIntent() == null ? null : getIntent().getStringExtra(EXTRA_KEY));
        guided = getIntent() != null && getIntent().getBooleanExtra(EXTRA_GUIDED, false);
        buildUi();
        refreshUi();
    }

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        MayaLook.Style now = MayaLook.style(this);
        if (style == null || now.dark != style.dark || !now.colour.equals(style.colour) || now.scale != style.scale) {
            buildUi();
        }
        Browser.addListener(this);
        boolean linux = Linux.installed(this);
        boolean enabled = Browser.available(this);
        boolean chromium = linux && Browser.installed(this);
        MayaBrowserLogic.EngineState engineState = currentEngineState();
        if (MayaBrowserLogic.shouldAutoStartEngine(linux, enabled, chromium, engineState)) {
            Browser.start(this);
            startWatching();
        }
        refreshUi();
        main.removeCallbacks(stateTick);
        main.postDelayed(stateTick, POLL_MS);
        main.removeCallbacks(marksTick);
        if (Browser.marks(key) != null) main.post(marksTick);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Mirror BrowserActivity: own the shared front token in onResume/onPause.
        frontToken = FRONT_TOKEN.acquire(this, key);
        BrowserActivity.front = frontToken;
        notifyBubbleScreen();
        // If browser is enabled but Chromium is missing, ask once before starting any download.
        boolean linux = Linux.installed(this);
        boolean enabled = Browser.available(this);
        boolean chromium = linux && Browser.installed(this);
        if (chromium || !enabled) {
            downloadPromptShown = false;
        } else if (!downloadPromptShown
                && MayaBrowserLogic.needsDownloadBeforeOpen(linux, false, currentEngineState())) {
            downloadPromptShown = true;
            promptFirstDownload();
        }
    }

    @Override
    protected void onPause() {
        releaseFront();
        super.onPause();
    }

    private void releaseFront() {
        String token = frontToken;
        frontToken = null;
        if (token != null && FRONT_TOKEN.release(this, token, BrowserActivity.front)) {
            BrowserActivity.front = null;
            notifyBubbleScreen();
        }
    }

    @Override
    protected void onStop() {
        started = false;
        main.removeCallbacks(stateTick);
        main.removeCallbacks(marksTick);
        Browser.removeListener(this);
        stopWatching();
        clearTypedText();
        dismissAddressDialog();
        dismissDownloadDialog();
        if (frameView != null) frameView.clearBitmap();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacks(stateTick);
        main.removeCallbacks(marksTick);
        Browser.removeListener(this);
        stopWatching();
        clearTypedText();
        dismissAddressDialog();
        dismissDownloadDialog();
        releaseFront();
        super.onDestroy();
    }

    @Override
    public void onBrowserChanged() {
        if (!started || isFinishing() || isDestroyed()) return;
        if (guided && Browser.marks(key) == null) {
            finish();
            return;
        }
        refreshUi();
        main.removeCallbacks(marksTick);
        if (Browser.marks(key) != null) main.post(marksTick);
    }

    private MayaBrowserLogic.EngineState currentEngineState() {
        return MayaBrowserLogic.engineStateFromName(Browser.state == null ? "OFF" : Browser.state.name());
    }

    private static void notifyBubbleScreen() {
        MayaService svc = MayaService.get();
        Bubble b = svc == null ? null : svc.bubble();
        if (b != null) b.onBrowserScreen();
    }

    private void startWatching() {
        if (watching || frameView == null) return;
        watching = true;
        Browser.watch(getApplicationContext(), key, frameView);
    }

    private void stopWatching() {
        if (!watching || frameView == null) return;
        watching = false;
        Browser.unwatch(key, frameView);
    }

    private void clearTypedText() {
        if (typeField != null && typeField.getText() != null && typeField.getText().length() > 0) {
            typeField.setText("");
        }
    }

    private void dismissAddressDialog() {
        AlertDialog d = addressDialog;
        addressDialog = null;
        if (d != null && d.isShowing()) d.dismiss();
    }

    private void dismissDownloadDialog() {
        AlertDialog d = downloadDialog;
        downloadDialog = null;
        if (d != null && d.isShowing()) d.dismiss();
    }

    private void promptFirstDownload() {
        dismissDownloadDialog();
        downloadDialog = MayaBrowserSettingsActivity.showFirstDownloadDialog(this, style, () -> {
            Prefs.setBrowser(this, true);
            Browser.install(this);
            refreshUi();
        }, d -> {
            if (downloadDialog == d) downloadDialog = null;
        });
    }

    // ------------------------------------------------------------------ UI construction

    private void buildUi() {
        style = MayaLook.style(this);
        MayaLook.apply(this);

        LinearLayout root = MayaLook.column(this, 0);
        root.setBackgroundColor(style.p.bg);
        root.setFitsSystemWindows(true);

        scrollView = new ScrollView(this);
        scrollView.setFillViewport(true);
        LinearLayout content = MayaLook.column(this, 10);
        int padH = MayaLook.dp(this, 16);
        content.setPadding(padH, MayaLook.dp(this, 14), padH, MayaLook.dp(this, 12));

        // Header
        LinearLayout head = MayaLook.column(this, 0);
        head.addView(MayaLook.topBar(this, style, getString(R.string.maya_browser_title),
                getString(R.string.maya_back), v -> finish()));
        head.addView(MayaLook.secondary(this, style, getString(R.string.maya_browser_live_sub)));
        topHeader = head;
        content.addView(head, matchWrap());

        // Address bar (displays URL; tap to open/search)
        addressBar = MayaLook.text(this, style, getString(R.string.maya_browser_address_empty), 16f, 500, style.p.sub);
        addressBar.setSingleLine(true);
        addressBar.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        addressBar.setMinimumHeight(MayaLook.dp(this, 48));
        addressBar.setGravity(Gravity.CENTER_VERTICAL);
        addressBar.setPadding(MayaLook.dp(this, 16), MayaLook.dp(this, 8), MayaLook.dp(this, 16), MayaLook.dp(this, 8));
        GradientDrawable addrBg = new GradientDrawable();
        addrBg.setColor(style.p.card);
        addrBg.setCornerRadius(MayaLook.dp(this, 24));
        addrBg.setStroke(Math.max(1, MayaLook.dp(this, 1.5f)), style.p.line2);
        addressBar.setBackground(addrBg);
        addressBar.setContentDescription(getString(R.string.maya_browser_address_label));
        addressBar.setClickable(true);
        addressBar.setFocusable(true);
        addressBar.setOnClickListener(v -> showAddressDialog());
        content.addView(addressBar, matchWrap());

        // Download-required card (shown when switch is ON but Chromium is not yet installed)
        downloadCard = MayaLook.card(this, style, 10);
        downloadCard.addView(MayaLook.text(this, style,
                getString(R.string.maya_browser_control_not_installed_title), 16f, 700, style.p.ink));
        downloadCard.addView(MayaLook.secondary(this, style,
                getString(R.string.maya_browser_page_not_installed)));
        downloadCard.addView(MayaLook.mainButton(this, style,
                getString(R.string.maya_browser_download_needed_btn), v -> promptFirstDownload()));
        downloadCard.setVisibility(View.GONE);
        content.addView(downloadCard, matchWrap());

        // JS dialog row (shown only when page opens alert/confirm/beforeunload)
        dialogCard = MayaLook.card(this, style, 8);
        dialogCard.addView(MayaLook.text(this, style, getString(R.string.maya_browser_dialog_title),
                16f, 700, style.p.ink));
        dialogMsg = MayaLook.secondary(this, style, "");
        dialogCard.addView(dialogMsg);
        LinearLayout dBtns = MayaLook.row(this, 10);
        Button dNo = MayaLook.secondaryButton(this, style, getString(R.string.maya_storage_cancel),
                v -> answerJsDialog(false));
        Button dYes = MayaLook.mainButton(this, style, getString(R.string.maya_storage_ok),
                v -> answerJsDialog(true));
        dBtns.addView(dNo, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        dBtns.addView(dYes, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        dialogCard.addView(dBtns);
        dialogCard.setVisibility(View.GONE);
        content.addView(dialogCard, matchWrap());

        // Live frame container (bounded height inside ScrollView so controls stay reachable)
        frameHolder = new FrameLayout(this);
        GradientDrawable fBg = new GradientDrawable();
        fBg.setColor(style.p.card);
        fBg.setCornerRadius(MayaLook.dp(this, 20));
        fBg.setStroke(Math.max(1, MayaLook.dp(this, 1)), style.p.line);
        frameHolder.setBackground(fBg);
        frameHolder.setClipToOutline(true);
        frameView = new FrameView(this);
        frameView.setContentDescription(getString(R.string.maya_browser_page_desc));
        frameHolder.addView(frameView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        framePlaceholder = MayaLook.secondary(this, style, getString(R.string.maya_browser_page_loading));
        framePlaceholder.setGravity(Gravity.CENTER);
        int phPad = MayaLook.dp(this, 24);
        framePlaceholder.setPadding(phPad, phPad, phPad, phPad);
        frameHolder.addView(framePlaceholder, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
        content.addView(frameHolder, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, computeFrameHeightPx()));

        // Secure typing bar: never saved, never logged, never exposed to TalkBack or AI
        typingBar = buildTypingBar();
        typingBar.setVisibility(typingOpen ? View.VISIBLE : View.GONE);
        content.addView(typingBar, matchWrap());

        // Control status card (always shows person is in control while paused)
        statusCard = MayaLook.card(this, style, 8);
        LinearLayout sRow = MayaLook.row(this, 12);
        sRow.setGravity(Gravity.CENTER_VERTICAL);
        statusIconHolder = MayaLook.iconTile(this, "eye", 44, style.p.blueBg, style.p.blue);
        sRow.addView(statusIconHolder);
        LinearLayout sTexts = MayaLook.column(this, 2);
        statusTitle = MayaLook.text(this, style, "", 17f, 700, style.p.ink);
        statusBody = MayaLook.secondary(this, style, "");
        sTexts.addView(statusTitle);
        sTexts.addView(statusBody);
        sRow.addView(sTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        statusCard.addView(sRow);
        content.addView(statusCard, matchWrap());

        // Secondary notice card shown IN ADDITION to the paused status card for errors/cards/marks
        extraNoticeCard = MayaLook.card(this, style, 6);
        extraNoticeCard.addView(MayaLook.text(this, style,
                getString(R.string.maya_browser_extra_heading), 16f, 700, style.p.ink));
        extraNoticeBody = MayaLook.secondary(this, style, "");
        extraNoticeCard.addView(extraNoticeBody);
        extraNoticeCard.setVisibility(View.GONE);
        content.addView(extraNoticeCard, matchWrap());

        // Action tiles: Back, Type, Full, Hide (wrap cleanly at 200% text)
        actionTiles = new MayaLook.FlowLayout(this, MayaLook.dp(this, 8));
        actionTiles.addView(tileButton(getString(R.string.maya_browser_action_back), v -> goBackInPage()));
        actionTiles.addView(tileButton(getString(R.string.maya_browser_action_type), v -> toggleTyping()));
        fullTileBtn = tileButton(getString(fullPreview
                ? R.string.maya_browser_action_normal : R.string.maya_browser_action_full), v -> toggleFull());
        actionTiles.addView(fullTileBtn);
        actionTiles.addView(tileButton(getString(R.string.maya_browser_action_hide), v -> finish()));
        content.addView(actionTiles, matchWrap());

        scrollView.addView(content, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Pinned action bar outside ScrollView so Carry on / Take over always stay visible.
        pinnedActions = MayaLook.column(this, 8);
        pinnedActions.setBackgroundColor(style.p.bg);
        pinnedActions.setPadding(padH, MayaLook.dp(this, 8), padH, MayaLook.dp(this, 12));
        pinnedActions.addView(MayaLook.divider(this, style));
        carryOnBtn = MayaLook.mainButton(this, style, getString(R.string.maya_browser_carry_on), "play",
                v -> carryOn());
        carryOnBtn.setVisibility(View.GONE);
        pinnedActions.addView(carryOnBtn, matchWrap());
        takeOverBtn = MayaLook.secondaryButton(this, style, getString(R.string.maya_browser_take_over), "hand",
                v -> takeOver());
        takeOverBtn.setVisibility(View.GONE);
        pinnedActions.addView(takeOverBtn, matchWrap());
        pinnedActions.setVisibility(View.GONE);
        root.addView(pinnedActions, matchWrap());

        // Protect the entire live screen root so agents can never read or tap Carry on or controls.
        setContentView(MayaProtectedDialog.protect(root));
    }

    private int computeFrameHeightPx() {
        Configuration cfg = getResources().getConfiguration();
        boolean landscape = cfg.orientation == Configuration.ORIENTATION_LANDSCAPE;
        int dpHeight = MayaBrowserLogic.previewHeightDp(cfg.screenHeightDp, landscape, fullPreview);
        return MayaLook.dp(this, dpHeight);
    }

    private Button tileButton(String label, View.OnClickListener l) {
        Button b = MayaLook.secondaryButton(this, style, label, l);
        b.setMinimumHeight(MayaLook.dp(this, 48));
        return b;
    }

    private LinearLayout buildTypingBar() {
        LinearLayout bar = MayaLook.column(this, 8);
        typeField = new EditText(this);
        // Password input type prevents suggestions, keyboard learning, and TalkBack character echo.
        typeField.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        typeField.setSaveEnabled(false);
        typeField.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        typeField.setSingleLine(true);
        typeField.setImeOptions(EditorInfo.IME_ACTION_SEND);
        typeField.setHint(R.string.maya_browser_type_hint);
        typeField.setHintTextColor(style.p.sub);
        typeField.setTextColor(style.p.ink);
        typeField.setTextSize(17f);
        typeField.setMinimumHeight(MayaLook.dp(this, 48));
        typeField.setPadding(MayaLook.dp(this, 14), MayaLook.dp(this, 10),
                MayaLook.dp(this, 14), MayaLook.dp(this, 10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(style.p.card);
        bg.setCornerRadius(MayaLook.dp(this, 16));
        bg.setStroke(Math.max(1, MayaLook.dp(this, 1.5f)), style.p.line2);
        typeField.setBackground(bg);
        final String staticLabel = getString(R.string.maya_browser_type_label);
        typeField.setContentDescription(staticLabel);
        typeField.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                // Never expose typed text to accessibility services or TalkBack labels,
                // and mark the node itself protected in addition to the activity root.
                info.setPassword(true);
                info.setText(null);
                info.setContentDescription(staticLabel);
                info.getExtras().putBoolean(Ui.PROTECTED, true);
            }
        });
        typeField.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN)) {
                sendTyped(false);
                return true;
            }
            return false;
        });
        bar.addView(typeField, matchWrap());

        MayaLook.FlowLayout row = new MayaLook.FlowLayout(this, MayaLook.dp(this, 8));
        row.addView(tileButton(getString(R.string.maya_browser_type_send), v -> sendTyped(false)));
        row.addView(tileButton(getString(R.string.maya_browser_type_enter), v -> sendTyped(true)));
        row.addView(tileButton(getString(R.string.maya_browser_type_backspace), v -> sendBackspace()));
        bar.addView(row, matchWrap());
        return bar;
    }

    // ------------------------------------------------------------------ UI refresh

    private void refreshUi() {
        boolean linux = Linux.installed(this);
        boolean enabled = Browser.available(this);
        boolean chromium = linux && Browser.installed(this);
        MayaBrowserLogic.EngineState engineState = currentEngineState();
        MayaService svc = MayaService.get();
        boolean paused = svc != null && svc.paused();
        boolean pausedBrowser = svc != null && svc.pausedForBrowser();
        boolean confirming = svc != null && svc.bubble() != null && svc.bubble().confirming();
        boolean hasMarks = Browser.marks(key) != null;
        boolean agentBusy = Browser.agentBusy(key);

        MayaBrowserLogic.LiveViewState view = MayaBrowserLogic.resolveLiveView(
                linux, enabled, chromium, engineState, agentBusy, paused, pausedBrowser, confirming, hasMarks);

        // Address bar
        String[] page = Browser.page(key);
        String url = MayaBrowserLogic.displayUrl(page == null ? null : page[0]);
        addressBar.setText(url.isEmpty() ? getString(R.string.maya_browser_address_empty) : url);
        addressBar.setTextColor(url.isEmpty() ? style.p.sub : style.p.ink);

        // Download card when Chromium is missing and not already installing
        downloadCard.setVisibility(view.needsDownload ? View.VISIBLE : View.GONE);

        // JS dialog
        JSONObject d = Browser.dialog(key);
        if (d != null) {
            dialogMsg.setText(d.optString("message", ""));
            dialogCard.setVisibility(View.VISIBLE);
        } else {
            dialogCard.setVisibility(View.GONE);
        }

        // Preview sizing (bounded inside ScrollView; Carry on and Take over stay pinned outside)
        topHeader.setVisibility(fullPreview ? View.GONE : View.VISIBLE);
        ViewGroup.LayoutParams lp = frameHolder.getLayoutParams();
        int desiredH = computeFrameHeightPx();
        if (lp != null && lp.height != desiredH) {
            lp.height = desiredH;
            frameHolder.setLayoutParams(lp);
        }
        statusCard.setVisibility(fullPreview && !view.showCarryOn ? View.GONE : View.VISIBLE);
        fullTileBtn.setText(getString(fullPreview
                ? R.string.maya_browser_action_normal : R.string.maya_browser_action_full));

        // Primary control status card
        updateStatusCard(view.controlState);

        // Extra notices while paused (engine errors / off / missing / card / marks)
        if (view.hasExtraNotice()) {
            extraNoticeBody.setText(buildExtraNotice(view));
            extraNoticeCard.setVisibility(View.VISIBLE);
        } else {
            extraNoticeCard.setVisibility(View.GONE);
        }

        // Pinned Carry on / Take over buttons stay visible regardless of scroll/fullPreview
        carryOnBtn.setVisibility(view.showCarryOn ? View.VISIBLE : View.GONE);
        takeOverBtn.setVisibility(view.showTakeOver ? View.VISIBLE : View.GONE);
        pinnedActions.setVisibility(view.showCarryOn || view.showTakeOver ? View.VISIBLE : View.GONE);

        // Watch live frames ONLY when Chromium is already installed (never trigger silent download)
        boolean canWatch = MayaBrowserLogic.shouldAutoStartEngine(linux, enabled, chromium, engineState);
        if (started && canWatch && !watching) startWatching();
        else if (!canWatch && watching) stopWatching();

        if (frameView != null) {
            updatePlaceholder(view.controlState, Browser.detail);
            frameView.invalidate();
        }
    }

    private String buildExtraNotice(MayaBrowserLogic.LiveViewState view) {
        StringBuilder sb = new StringBuilder();
        if (view.engineNotice != null) {
            switch (view.engineNotice) {
                case LINUX_MISSING:
                    sb.append(getString(R.string.maya_browser_status_linux_missing));
                    break;
                case OFF:
                    sb.append(getString(R.string.maya_browser_page_off));
                    break;
                case INSTALLING:
                    sb.append(getString(R.string.maya_browser_status_installing));
                    break;
                case NOT_INSTALLED:
                    sb.append(getString(R.string.maya_browser_page_not_installed));
                    break;
                case ERROR:
                default:
                    sb.append(getString(R.string.maya_browser_status_error,
                            MayaBrowserLogic.safeDetail(Browser.detail, getString(R.string.maya_storage_unknown))));
                    break;
            }
        }
        if (view.showCardNotice) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(getString(R.string.maya_browser_control_card_title))
                    .append(": ")
                    .append(getString(R.string.maya_browser_control_card_body));
        }
        if (view.showMarksNotice) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(getString(R.string.maya_browser_control_marks_title))
                    .append(": ")
                    .append(getString(R.string.maya_browser_control_marks_body));
        }
        return sb.toString();
    }

    private void updatePlaceholder(MayaBrowserLogic.ControlState cs, String detail) {
        if (framePlaceholder == null || frameView == null) return;
        if (frameView.hasBitmap()) {
            framePlaceholder.setVisibility(View.GONE);
            return;
        }
        int msgRes;
        if (MayaBrowserLogic.isPausedControl(cs)) {
            msgRes = R.string.maya_browser_page_paused;
        } else {
            switch (cs) {
                case LINUX_MISSING: msgRes = R.string.maya_browser_page_linux_missing; break;
                case OFF: msgRes = R.string.maya_browser_page_off; break;
                case INSTALLING: msgRes = R.string.maya_browser_page_installing; break;
                case NOT_INSTALLED: msgRes = R.string.maya_browser_page_not_installed; break;
                case ERROR: msgRes = R.string.maya_browser_page_error; break;
                default: msgRes = R.string.maya_browser_page_loading; break;
            }
        }
        String msg = msgRes == R.string.maya_browser_page_error
                ? getString(msgRes, MayaBrowserLogic.safeDetail(detail, getString(R.string.maya_storage_unknown)))
                : getString(msgRes);
        framePlaceholder.setText(msg);
        framePlaceholder.setVisibility(View.VISIBLE);
    }

    private void updateStatusCard(MayaBrowserLogic.ControlState cs) {
        int bg = style.p.blueBg;
        int fg = style.p.blue;
        String title;
        String body;
        switch (cs) {
            case LINUX_MISSING:
                bg = style.p.redBg; fg = style.p.red;
                title = getString(R.string.maya_browser_page_linux_missing);
                body = getString(R.string.maya_browser_status_linux_missing);
                break;
            case OFF:
                bg = style.p.chip; fg = style.p.sub;
                title = getString(R.string.maya_browser_status_off);
                body = getString(R.string.maya_browser_page_off);
                break;
            case INSTALLING:
                bg = style.p.goldBg; fg = style.p.onGold;
                title = getString(R.string.maya_browser_page_installing);
                body = getString(R.string.maya_browser_status_installing);
                break;
            case NOT_INSTALLED:
                bg = style.p.goldBg; fg = style.p.onGold;
                title = getString(R.string.maya_browser_control_not_installed_title);
                body = getString(R.string.maya_browser_control_not_installed_body);
                break;
            case STARTING:
                bg = style.p.blueBg; fg = style.p.blue;
                title = getString(R.string.maya_browser_control_starting_title);
                body = getString(R.string.maya_browser_control_starting_body);
                break;
            case ERROR:
                bg = style.p.redBg; fg = style.p.red;
                title = getString(R.string.maya_browser_status_error,
                        MayaBrowserLogic.safeDetail(Browser.detail, getString(R.string.maya_storage_unknown)));
                body = getString(R.string.maya_browser_open_settings);
                break;
            case WAITING_CARD:
                bg = style.p.goldBg; fg = style.p.onGold;
                title = getString(R.string.maya_browser_control_card_title);
                body = getString(R.string.maya_browser_control_card_body);
                break;
            case WAITING_MARKS:
                bg = style.p.goldBg; fg = style.p.onGold;
                title = getString(R.string.maya_browser_control_marks_title);
                body = getString(R.string.maya_browser_control_marks_body);
                break;
            case PAUSED_BROWSER:
                bg = style.p.goldBg; fg = style.p.onGold;
                title = getString(R.string.maya_browser_control_paused_title);
                body = getString(R.string.maya_browser_control_paused_body);
                break;
            case PAUSED_OTHER:
                bg = style.p.goldBg; fg = style.p.onGold;
                title = getString(R.string.maya_browser_control_paused_other_title);
                body = getString(R.string.maya_browser_control_paused_other_body);
                break;
            case MAYA_WORKING:
                bg = style.p.blueBg; fg = style.p.blue;
                title = getString(R.string.maya_browser_control_working_title);
                body = getString(R.string.maya_browser_control_working_body);
                break;
            case USER_IDLE:
            default:
                bg = style.p.greenBg; fg = style.p.green;
                title = getString(R.string.maya_browser_control_idle_title);
                body = getString(R.string.maya_browser_control_idle_body);
                break;
        }
        statusTitle.setText(title);
        statusBody.setText(body);
        if (statusIconHolder.getBackground() instanceof GradientDrawable) {
            ((GradientDrawable) statusIconHolder.getBackground()).setColor(bg);
        }
        if (statusIconHolder.getChildCount() > 0 && statusIconHolder.getChildAt(0) instanceof android.widget.ImageView) {
            ((android.widget.ImageView) statusIconHolder.getChildAt(0)).setImageTintList(ColorStateList.valueOf(fg));
        }
    }

    // ------------------------------------------------------------------ actions

    private void takeOver() {
        Browser.touched(key);
        MayaService svc = MayaService.get();
        if (svc != null) svc.pauseForBrowser(key);
        refreshUi();
    }

    private void carryOn() {
        MayaService svc = MayaService.get();
        if (svc != null) svc.resume();
        refreshUi();
    }

    private void goBackInPage() {
        takeOver();
        Browser.later(() -> Browser.back(key));
    }

    private void toggleTyping() {
        typingOpen = !typingOpen;
        typingBar.setVisibility(typingOpen ? View.VISIBLE : View.GONE);
        if (typingOpen) {
            typeField.requestFocus();
            typeField.postDelayed(() -> {
                if (!started || !typingOpen) return;
                if (scrollView != null && typingBar != null) {
                    scrollView.smoothScrollTo(0, typingBar.getTop());
                }
                InputMethodManager imm = getSystemService(InputMethodManager.class);
                if (imm != null) imm.showSoftInput(typeField, 0);
            }, 120L);
        } else {
            clearTypedText();
            InputMethodManager imm = getSystemService(InputMethodManager.class);
            if (imm != null) imm.hideSoftInputFromWindow(typeField.getWindowToken(), 0);
        }
    }

    private void toggleFull() {
        fullPreview = !fullPreview;
        refreshUi();
    }

    private void sendTyped(boolean pressEnter) {
        final String text = typeField.getText() == null ? "" : typeField.getText().toString();
        // Clear immediately so typed secrets never linger in the field or accessibility tree.
        typeField.setText("");
        if (text.isEmpty() && !pressEnter) return;
        takeOver();
        Browser.later(() -> {
            if (!text.isEmpty()) Browser.insertText(key, text);
            if (pressEnter) Browser.key(key, "Enter");
        });
    }

    private void sendBackspace() {
        takeOver();
        Browser.later(() -> Browser.key(key, "Backspace"));
    }

    private void answerJsDialog(boolean accept) {
        takeOver();
        Browser.later(() -> Browser.answerDialog(key, accept));
    }

    private void showAddressDialog() {
        boolean linux = Linux.installed(this);
        boolean enabled = Browser.available(this);
        if (!enabled || !linux) return;
        if (!Browser.installed(this)) {
            promptFirstDownload();
            return;
        }
        dismissAddressDialog();

        final EditText urlInput = new EditText(this);
        String[] page = Browser.page(key);
        urlInput.setText(MayaBrowserLogic.displayUrl(page == null ? null : page[0]));
        urlInput.setSelectAllOnFocus(true);
        urlInput.setHint(R.string.maya_browser_go_hint);
        urlInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        urlInput.setImeOptions(EditorInfo.IME_ACTION_GO);
        urlInput.setSaveEnabled(false);
        urlInput.setSingleLine(true);
        urlInput.setMinimumHeight(MayaLook.dp(this, 48));
        int pad = MayaLook.dp(this, 16);
        urlInput.setPadding(pad, pad, pad, pad);

        MayaLook.Style s = MayaLook.style(this);
        urlInput.setTextColor(s.p.ink);
        urlInput.setHintTextColor(s.p.sub);

        final AlertDialog dialog = MayaDialog.builder(this, s)
                .setTitle(R.string.maya_browser_go_title)
                .setView(urlInput)
                .setNegativeButton(R.string.maya_storage_cancel, null)
                .setPositiveButton(R.string.maya_browser_go, null)
                .create();
        addressDialog = dialog;
        urlInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO) {
                submitAddress(urlInput, dialog);
                return true;
            }
            return false;
        });
        dialog.setOnDismissListener(d -> {
            if (addressDialog == dialog) addressDialog = null;
        });
        // Protect dialog window root, input, and all action buttons + apply FLAG_SECURE.
        MayaProtectedDialog.show(dialog, urlInput, true, () -> {
            Button go = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (go != null) go.setOnClickListener(v -> submitAddress(urlInput, dialog));
        });
    }

    private void submitAddress(EditText input, AlertDialog dialog) {
        if (!Browser.installed(this)) {
            dialog.dismiss();
            promptFirstDownload();
            return;
        }
        String raw = input.getText() == null ? "" : input.getText().toString();
        String target = MayaBrowserLogic.normalizeUrl(raw);
        if (target.isEmpty()) {
            input.setError(getString(R.string.maya_browser_go_hint));
            return;
        }
        dialog.dismiss();
        takeOver();
        final Context app = getApplicationContext();
        Browser.later(() -> {
            if (!Browser.installed(app)) return;
            if (Browser.ensure(app, 120_000L) == null) Browser.navigate(key, target);
        });
    }

    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    // ------------------------------------------------------------------ live frame view

    private final class FrameView extends View implements Browser.Frames {
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Paint markStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint markFill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint markText = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF dst = new RectF();
        private final int slop;

        private Bitmap bitmap;
        private float downX, downY, lastX, lastY, pendingDx, pendingDy;
        private boolean dragging;
        private long lastWheel;

        FrameView(Context c) {
            super(c);
            slop = ViewConfiguration.get(c).getScaledTouchSlop();
            markStroke.setStyle(Paint.Style.STROKE);
            markStroke.setStrokeWidth(MayaLook.dp(c, 3));
            markStroke.setColor(style.p.gold);
            markFill.setColor(style.p.gold);
            markText.setColor(style.p.onGold);
            markText.setTextSize(MayaLook.dp(c, 14));
        }

        void clearBitmap() {
            bitmap = null;
            if (framePlaceholder != null) framePlaceholder.setVisibility(View.VISIBLE);
            invalidate();
        }

        boolean hasBitmap() {
            return bitmap != null && !bitmap.isRecycled();
        }

        @Override
        public void onFrame(Bitmap b, float cssWidth, float cssHeight) {
            post(() -> {
                if (!started) return;
                bitmap = b;
                if (framePlaceholder != null) framePlaceholder.setVisibility(hasBitmap() ? View.GONE : View.VISIBLE);
                invalidate();
            });
        }

        private void place() {
            float vw = getWidth(), vh = getHeight();
            if (vw <= 0 || vh <= 0) return;
            float s = Math.min(vw / Browser.WIDTH, vh / Browser.HEIGHT);
            float w = Browser.WIDTH * s, h = Browser.HEIGHT * s;
            float x = (vw - w) / 2f, y = (vh - h) / 2f;
            dst.set(x, y, x + w, y + h);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (!hasBitmap()) return;
            place();
            canvas.save();
            canvas.clipRect(0, 0, getWidth(), getHeight());
            canvas.drawBitmap(bitmap, null, dst, paint);
            drawMarks(canvas);
            canvas.restore();
        }

        private void drawMarks(Canvas canvas) {
            JSONArray m = Browser.marks(key);
            JSONArray b = boxes;
            if (m == null || b == null || dst.width() <= 0) return;
            float s = dst.width() / Browser.WIDTH;
            float pad = MayaLook.dp(getContext(), 4);
            for (int i = 0; i < m.length() && i < b.length(); i++) {
                JSONObject r = b.optJSONObject(i);
                if (r == null) continue;
                RectF box = new RectF(
                        dst.left + (float) r.optDouble("x") * s - pad,
                        dst.top + (float) r.optDouble("y") * s - pad,
                        dst.left + (float) (r.optDouble("x") + r.optDouble("w")) * s + pad,
                        dst.top + (float) (r.optDouble("y") + r.optDouble("h")) * s + pad);
                if (box.bottom < dst.top || box.top > dst.bottom) continue;
                canvas.drawRoundRect(box, MayaLook.dp(getContext(), 8), MayaLook.dp(getContext(), 8), markStroke);
                JSONObject item = m.optJSONObject(i);
                String label = item == null ? "" : item.optString("label", "");
                if (label.isEmpty()) continue;
                float tw = markText.measureText(label);
                float th = markText.getTextSize();
                float lx = Math.max(dst.left, Math.min(box.left, dst.right - tw - 2 * pad - MayaLook.dp(getContext(), 8)));
                float ly = box.top - th - 2 * pad > dst.top ? box.top - th - 2 * pad : box.bottom + pad;
                RectF pill = new RectF(lx, ly, lx + tw + 2 * pad + MayaLook.dp(getContext(), 8), ly + th + 2 * pad);
                canvas.drawRoundRect(pill, MayaLook.dp(getContext(), 6), MayaLook.dp(getContext(), 6), markFill);
                canvas.drawText(label, pill.left + pad + MayaLook.dp(getContext(), 4),
                        pill.bottom - pad - markText.descent(), markText);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (bitmap == null || bitmap.isRecycled()) return super.onTouchEvent(e);
            place();
            float s = dst.width() / Browser.WIDTH;
            if (s <= 0f) return false;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    downX = lastX = e.getX();
                    downY = lastY = e.getY();
                    dragging = false;
                    pendingDx = pendingDy = 0f;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (!dragging && Math.hypot(e.getX() - downX, e.getY() - downY) > slop) {
                        dragging = true;
                        takeOver();
                    }
                    if (dragging) {
                        pendingDy += (lastY - e.getY()) / s;
                        pendingDx += (lastX - e.getX()) / s;
                        lastX = e.getX();
                        lastY = e.getY();
                        if (System.currentTimeMillis() - lastWheel > 60L) flushWheel(e, s);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (dragging) {
                        flushWheel(e, s);
                    } else if (dst.contains(e.getX(), e.getY())) {
                        final double x = (e.getX() - dst.left) / s;
                        final double y = (e.getY() - dst.top) / s;
                        takeOver();
                        Browser.later(() -> Browser.click(key, x, y));
                        performClick();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    return true;
                default:
                    return super.onTouchEvent(e);
            }
        }

        private void flushWheel(MotionEvent e, float s) {
            lastWheel = System.currentTimeMillis();
            if (Math.abs(pendingDy) < 1f && Math.abs(pendingDx) < 1f) return;
            final double dx = pendingDx, dy = pendingDy;
            final double x = Math.max(1.0, Math.min(Browser.WIDTH - 1.0, (e.getX() - dst.left) / s));
            final double y = Math.max(1.0, Math.min(Browser.HEIGHT - 1.0, (e.getY() - dst.top) / s));
            pendingDx = pendingDy = 0f;
            Browser.later(() -> Browser.wheel(key, x, y, dx, dy));
        }

        @Override
        public boolean performClick() {
            return super.performClick();
        }
    }
}
