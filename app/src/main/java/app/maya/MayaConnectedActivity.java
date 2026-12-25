package app.maya;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Maya's Connected apps screen ({@code Connected} from the approved designs, piece N12).
 * Shows real state for MCP tool servers, phone tools, screen access ("See and tap") and GitHub.
 * Uses FLAG_SECURE and full-window agent protection (decor + body + buttons); never displays,
 * logs, announces or saves a key, token or secret-bearing address.
 */
public class MayaConnectedActivity extends Activity {
    private static final String KEY_SCROLL_Y = "maya_conn_scroll_y";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final MayaToolsLogic.ServerCoordinator SERVER_OPS =
            new MayaToolsLogic.ServerCoordinator();
    private static final MayaToolsLogic.ResultSlot<FeedbackEvent> FEEDBACK_SLOT =
            new MayaToolsLogic.ResultSlot<>();
    private static final MayaToolsLogic.DialogOpState DIALOG_OP = new MayaToolsLogic.DialogOpState();

    private static final class FeedbackEvent {
        final String message;
        final boolean error;
        final boolean showBanner;

        FeedbackEvent(String message, boolean error, boolean showBanner) {
            this.message = message;
            this.error = error;
            this.showBanner = showBanner;
        }
    }

    private final Runnable githubListener = this::onGitHubChanged;
    private final MayaToolsLogic.Callback<FeedbackEvent> feedbackListener = this::onBackgroundFeedback;

    private Boolean linuxInstalled = null;
    private boolean started = false;
    private boolean ownsGitHubListener = false;
    private int epoch = 0;
    private int dialogGen = 0;
    private int scrollY = 0;
    private AlertDialog activeDialog = null;
    private MayaToolsLogic.DialogOpState.Kind dialogOpKind = MayaToolsLogic.DialogOpState.Kind.NONE;
    private String dialogOpSubjectId = "";
    private Button dialogPrimaryBtn = null;
    private TextView dialogStatusView = null;
    private LinearLayout dialogToolsHolder = null;
    private String feedback = "";
    private boolean feedbackError = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            scrollY = Math.max(0, savedInstanceState.getInt(KEY_SCROLL_Y, 0));
        }
        MayaLook.secureScreen(this, false, true);
        render();
    }

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        final int runEpoch = ++epoch;
        FEEDBACK_SLOT.attach(feedbackListener);
        checkWorkspaceAndGitHub(runEpoch);
        restoreDialogAfterStart();
        render();
        applyDialogSnapshot();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Set GitHub's single static listener in onResume (and release in onPause) so opening
        // GitHubActivity does not have Connected's later onStop overwrite GitHubActivity's listener.
        GitHub.setListener(githubListener);
        ownsGitHubListener = true;
        render();
    }

    @Override
    protected void onPause() {
        // Note: GitHub.listener is private with no clearListener(Runnable) method in GitHub.java;
        // guarding with ownsGitHubListener ensures we release only what this lifecycle acquired.
        if (ownsGitHubListener) {
            ownsGitHubListener = false;
            GitHub.setListener(null);
        }
        super.onPause();
    }

    @Override
    protected void onStop() {
        started = false;
        epoch++;
        FEEDBACK_SLOT.detach(feedbackListener);
        super.onStop();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        captureScroll();
        outState.putInt(KEY_SCROLL_Y, scrollY);
    }

    @Override
    protected void onDestroy() {
        dismissActiveDialog();
        super.onDestroy();
    }

    private void onGitHubChanged() {
        if (!started || isFinishing() || isDestroyed()) return;
        render();
    }

    private void onBackgroundFeedback(FeedbackEvent ev) {
        if (ev != null) {
            MayaToolsLogic.BannerState next = MayaToolsLogic.BannerState.apply(
                    new MayaToolsLogic.BannerState(feedback, feedbackError),
                    ev.message, ev.error, ev.showBanner);
            setFeedback(next.message, next.error);
        }
        applyDialogSnapshot();
        if (isFinishing() || isDestroyed()) return;
        if (started) render();
    }

    private static void postFeedback(String message, boolean error, boolean showBanner) {
        MAIN.post(() -> FEEDBACK_SLOT.complete(new FeedbackEvent(message, error, showBanner)));
    }

    private void checkWorkspaceAndGitHub(final int runEpoch) {
        final Context app = getApplicationContext();
        new Thread(() -> {
            boolean installed;
            try {
                installed = Linux.installed(app);
            } catch (Exception e) {
                installed = false;
            }
            final boolean result = installed;
            runOnUiThread(() -> {
                if (!started || runEpoch != epoch || isFinishing() || isDestroyed()) return;
                linuxInstalled = result;
                if (result && GitHub.step == GitHub.Step.IDLE) {
                    GitHub.refresh(app);
                }
                render();
            });
        }, "maya-conn-state").start();
    }

    private void render() {
        captureScroll();
        MayaLook.secureScreen(this, false, true);
        MayaLook.Style s = MayaLook.style(this);
        MayaLook.apply(this);

        LinearLayout content = MayaLook.column(this, 16);
        int padH = MayaLook.dp(this, 20);
        content.setPadding(padH, MayaLook.dp(this, 28), padH, MayaLook.dp(this, 24));

        content.addView(MayaLook.topBar(this, s, getString(R.string.maya_conn_title),
                getString(R.string.maya_tools_back), v -> finish()));

        if (!feedback.isEmpty()) {
            content.addView(feedbackBanner(s, feedback, feedbackError));
        }

        // ---- MCP servers
        content.addView(MayaLook.sectionTitle(this, s, getString(R.string.maya_conn_section_mcp)));
        content.addView(MayaLook.secondary(this, s, getString(R.string.maya_conn_mcp_intro), 17f));

        List<McpServers.S> servers;
        synchronized (McpServers.class) {
            servers = new ArrayList<>(McpServers.all());
        }
        if (servers.isEmpty()) {
            LinearLayout empty = MayaLook.card(this, s, 0);
            empty.setPadding(MayaLook.dp(this, 16), MayaLook.dp(this, 14),
                    MayaLook.dp(this, 16), MayaLook.dp(this, 14));
            empty.addView(MayaLook.text(this, s, getString(R.string.maya_conn_mcp_empty),
                    17f, 500, s.p.ink), matchWrap());
            content.addView(empty);
        } else {
            LinearLayout listCard = MayaLook.listCard(this, s);
            for (int i = 0; i < servers.size(); i++) {
                if (i > 0) listCard.addView(MayaLook.divider(this, s));
                listCard.addView(buildServerRow(s, servers.get(i)), matchWrap());
            }
            content.addView(listCard);
        }

        // Warning kept in full (Connected.dc.html + Buddy mcp_note).
        content.addView(warningCard(s));

        // Add & Import buttons (export intentionally omitted to avoid copying URLs with tokens).
        LinearLayout mcpActions = MayaLook.column(this, 10);
        mcpActions.addView(MayaLook.secondaryButton(this, s, getString(R.string.maya_conn_add_server),
                "plus", v -> openEditorDialog(null)), matchWrap());
        mcpActions.addView(MayaLook.quietButton(this, s, getString(R.string.maya_conn_import_list),
                v -> openImportDialog()), matchWrap());
        content.addView(mcpActions);

        // ---- Connected rows driven by real capability checks.
        List<MayaToolsLogic.ConnectedRow> rows = MayaToolsLogic.connectedRows(
                canOpenActivity(new Intent(this, MayaPhoneToolsActivity.class)),
                canOpenActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)),
                canOpenActivity(new Intent(this, GitHubActivity.class)));

        if (rows.contains(MayaToolsLogic.ConnectedRow.PHONE_TOOLS)
                || rows.contains(MayaToolsLogic.ConnectedRow.SEE_AND_TAP)) {
            content.addView(MayaLook.sectionTitle(this, s, getString(R.string.maya_conn_section_phone)));
            LinearLayout phoneCard = MayaLook.listCard(this, s);

            if (rows.contains(MayaToolsLogic.ConnectedRow.PHONE_TOOLS)) {
                MayaToolsLogic.ToolCounts counts = MayaToolsLogic.countTools(
                        ToolSwitch.GROUPS, tool -> ToolSwitch.on(this, tool));
                String sub = formatToolsShort(counts);
                phoneCard.addView(MayaLook.listRow(this, s, "hand", s.p.blueBg, s.p.blue,
                        getString(R.string.maya_conn_phone_tools_title), sub, true,
                        v -> startActivity(new Intent(this, MayaPhoneToolsActivity.class))), matchWrap());
            }

            if (rows.contains(MayaToolsLogic.ConnectedRow.PHONE_TOOLS)
                    && rows.contains(MayaToolsLogic.ConnectedRow.SEE_AND_TAP)) {
                phoneCard.addView(MayaLook.divider(this, s));
            }

            if (rows.contains(MayaToolsLogic.ConnectedRow.SEE_AND_TAP)) {
                Boolean enabled = readAccessibilityEnabled();
                MayaToolsLogic.AccessibilityState aState = MayaToolsLogic.accessibilityState(enabled);
                String stateLabel = accessibilityLabel(aState);
                phoneCard.addView(buildSeeAndTapRow(s, aState, stateLabel), matchWrap());
            }
            content.addView(phoneCard);
        }

        // ---- Code (GitHub)
        if (rows.contains(MayaToolsLogic.ConnectedRow.GITHUB)) {
            content.addView(MayaLook.sectionTitle(this, s, getString(R.string.maya_conn_section_code)));
            LinearLayout codeCard = MayaLook.listCard(this, s);
            codeCard.addView(buildGitHubRow(s), matchWrap());
            content.addView(codeCard);
        }

        View root = protectView(MayaLook.screen(this, s, content, null));
        setContentView(root);
        restoreScroll(root);
    }

    private View buildServerRow(MayaLook.Style s, final McpServers.S server) {
        boolean checking = SERVER_OPS.isTesting(server.id);
        int count = server.tools == null ? -1 : server.tools.length();
        MayaToolsLogic.ServerSubtitleSpec spec = MayaToolsLogic.serverSubtitleSpec(
                server.url, server.on, count, checking, SERVER_OPS.isCheckFailed(server.id),
                getString(R.string.maya_conn_server_host_hidden));
        String sub = formatServerSubtitle(spec);

        LinearLayout outer = MayaLook.row(this, 10);
        outer.setGravity(Gravity.CENTER_VERTICAL);
        outer.setMinimumHeight(MayaLook.dp(this, 60));

        LinearLayout infoTap = MayaLook.row(this, 12);
        infoTap.setGravity(Gravity.CENTER_VERTICAL);
        infoTap.setMinimumHeight(MayaLook.dp(this, 56));
        infoTap.addView(MayaLook.iconTile(this, "plug", 44,
                server.on ? s.p.blueBg : s.p.chip, server.on ? s.p.blue : s.p.sub));
        LinearLayout texts = MayaLook.column(this, 2);
        texts.addView(MayaLook.text(this, s, server.id, 17f, 600,
                server.on ? s.p.ink : s.p.sub), matchWrap());
        texts.addView(MayaLook.secondary(this, s, sub), matchWrap());
        infoTap.addView(texts, weightWrap());
        infoTap.setClickable(true);
        infoTap.setFocusable(true);
        infoTap.setContentDescription(server.id + ", " + sub);
        infoTap.setOnClickListener(v -> openServerDialog(server));
        outer.addView(infoTap, weightWrap());

        MayaLook.SwitchView sw = new MayaLook.SwitchView(this, s.p.green, s.p.off, server.on,
                getString(R.string.maya_conn_server_switch_desc, server.id),
                on -> toggleServer(server, on));
        outer.addView(sw, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return outer;
    }

    private View buildSeeAndTapRow(MayaLook.Style s, MayaToolsLogic.AccessibilityState state, String label) {
        LinearLayout row = MayaLook.row(this, 14);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(MayaLook.dp(this, 60));
        row.addView(MayaLook.iconTile(this, "hand", 44, s.p.blueBg, s.p.blue));
        LinearLayout texts = MayaLook.column(this, 2);
        texts.addView(MayaLook.text(this, s, getString(R.string.maya_conn_see_and_tap_title),
                17f, 600, s.p.ink), matchWrap());
        texts.addView(MayaLook.secondary(this, s, label), matchWrap());
        row.addView(texts, weightWrap());
        row.addView(pill(s, label, state == MayaToolsLogic.AccessibilityState.ON));
        row.setClickable(true);
        row.setFocusable(true);
        row.setContentDescription(getString(R.string.maya_conn_see_and_tap_title) + ", " + label);
        row.setOnClickListener(v -> Ui.openAccessibilitySettings(this));
        return row;
    }

    private View buildGitHubRow(MayaLook.Style s) {
        String stepName = GitHub.step == null ? "IDLE" : GitHub.step.name();
        String login = GitHub.login;
        MayaToolsLogic.GitHubState gState = MayaToolsLogic.githubState(linuxInstalled, stepName, login);
        String summary = githubSummaryText(gState, login);
        String btnLabel = githubActionLabel(MayaToolsLogic.githubActionKey(gState));

        View.OnClickListener open = v -> startActivity(new Intent(this, GitHubActivity.class));
        boolean stackButton = MayaLook.effectiveScale(this, s) > 1.25f;

        LinearLayout info = MayaLook.row(this, 14);
        info.setGravity(Gravity.CENTER_VERTICAL);
        info.setMinimumHeight(MayaLook.dp(this, 60));
        info.addView(MayaLook.iconTile(this, "term", 44, s.p.blueBg, s.p.blue));
        LinearLayout texts = MayaLook.column(this, 2);
        texts.addView(MayaLook.text(this, s, getString(R.string.maya_conn_github_title),
                17f, 600, s.p.ink), matchWrap());
        texts.addView(MayaLook.secondary(this, s, summary), matchWrap());
        info.addView(texts, weightWrap());

        Button action = MayaLook.secondaryButton(this, s, btnLabel, open);
        action.setMinHeight(MayaLook.dp(this, 48));
        action.setMinimumHeight(MayaLook.dp(this, 48));

        if (stackButton) {
            LinearLayout stack = MayaLook.column(this, 10);
            stack.addView(info, matchWrap());
            stack.addView(action, matchWrap());
            return stack;
        }
        action.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        info.addView(action);
        return info;
    }

    private View warningCard(MayaLook.Style s) {
        LinearLayout card = MayaLook.row(this, 12);
        card.setGravity(Gravity.TOP);
        card.setPadding(MayaLook.dp(this, 16), MayaLook.dp(this, 16),
                MayaLook.dp(this, 16), MayaLook.dp(this, 16));
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setColor(s.p.goldBg);
        bg.setCornerRadius(MayaLook.dp(this, 20));
        card.setBackground(bg);

        card.addView(MayaLook.iconView(this, "warn", 24, s.p.ink));
        LinearLayout texts = MayaLook.column(this, 4);
        TextView title = MayaLook.text(this, s, getString(R.string.maya_conn_warn_title),
                18f, 700, s.p.ink);
        title.setAccessibilityHeading(true);
        texts.addView(title, matchWrap());
        texts.addView(MayaLook.text(this, s, getString(R.string.maya_conn_warn_body),
                16f, 400, s.p.sub), matchWrap());
        card.addView(texts, weightWrap());
        card.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        return card;
    }

    private View feedbackBanner(MayaLook.Style s, String msg, boolean error) {
        LinearLayout card = MayaLook.card(this, s, 4);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setColor(error ? s.p.redBg : s.p.greenBg);
        bg.setCornerRadius(MayaLook.dp(this, 20));
        card.setBackground(bg);
        card.addView(MayaLook.text(this, s, msg, 16f, 600, error ? s.p.red : s.p.green), matchWrap());
        card.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        return card;
    }

    private TextView pill(MayaLook.Style s, String label, boolean positive) {
        TextView tv = MayaLook.text(this, s, label, 16f, 600, positive ? s.p.green : s.p.sub);
        tv.setGravity(Gravity.CENTER);
        tv.setMinHeight(MayaLook.dp(this, 30));
        tv.setPadding(MayaLook.dp(this, 12), MayaLook.dp(this, 2),
                MayaLook.dp(this, 12), MayaLook.dp(this, 2));
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setColor(positive ? s.p.greenBg : s.p.chip);
        bg.setCornerRadius(MayaLook.dp(this, 15));
        tv.setBackground(bg);
        return tv;
    }

    // ------------------------------------------------------------------ Server store adapter (single queue)

    private static MayaToolsLogic.ServerStore mcpStore(final Context app) {
        return new MayaToolsLogic.ServerStore() {
            @Override
            public Object find(String id) {
                return McpServers.find(id);
            }

            @Override
            public boolean isFree(String id) {
                return McpServers.free(id);
            }

            @Override
            public boolean editChangesUrlOrKey(String id, Object expectedInstance, String url, String newKey) {
                synchronized (McpServers.class) {
                    McpServers.S s = McpServers.find(id);
                    if (s == null || s != expectedInstance) return true;
                    return MayaToolsLogic.editChangesUrlOrKey(s.url, url, newKey);
                }
            }

            @Override
            public void saveToggle(String id, Object expectedInstance, boolean on) throws Exception {
                synchronized (McpServers.class) {
                    McpServers.S s = McpServers.find(id);
                    if (s == null || s != expectedInstance) {
                        throw new IllegalStateException("Server removed");
                    }
                    boolean oldOn = s.on;
                    s.on = on;
                    try {
                        McpServers.save(app, s, null);
                    } catch (Exception e) {
                        s.on = oldOn;
                        throw e;
                    }
                }
            }

            @Override
            public void saveTools(String id, Object expectedInstance, Object tools) throws Exception {
                synchronized (McpServers.class) {
                    McpServers.S s = McpServers.find(id);
                    if (s == null || s != expectedInstance) {
                        throw new IllegalStateException("Server removed");
                    }
                    JSONArray oldTools = s.tools;
                    s.tools = (JSONArray) tools;
                    try {
                        McpServers.save(app, s, null);
                    } catch (Exception e) {
                        s.tools = oldTools;
                        throw e;
                    }
                }
            }

            @Override
            public void saveEdit(String id, Object expectedInstance, String url, Object tools,
                                 String newKey) throws Exception {
                synchronized (McpServers.class) {
                    McpServers.S s = McpServers.find(id);
                    if (s == null || s != expectedInstance) {
                        throw new IllegalStateException("Server removed");
                    }
                    String oldUrl = s.url;
                    JSONArray oldTools = s.tools;
                    s.url = url;
                    s.tools = (JSONArray) tools;
                    try {
                        McpServers.save(app, s, newKey);
                    } catch (Exception e) {
                        s.url = oldUrl;
                        s.tools = oldTools;
                        throw e;
                    }
                }
            }

            @Override
            public void saveAdd(String id, String url, Object tools, String newKey) throws Exception {
                synchronized (McpServers.class) {
                    McpServers.S target = new McpServers.S(id);
                    target.url = url;
                    target.tools = (JSONArray) tools;
                    try {
                        McpServers.save(app, target, newKey);
                    } catch (Exception e) {
                        if (McpServers.find(id) == target) {
                            McpServers.all().remove(target);
                        }
                        throw e;
                    }
                }
            }

            @Override
            public void remove(String id, Object expectedInstance) throws Exception {
                synchronized (McpServers.class) {
                    if (McpServers.find(id) != expectedInstance) return;
                    McpServers.removeChecked(app, id);
                }
            }
        };
    }

    // ------------------------------------------------------------------ Server actions

    private void toggleServer(final McpServers.S server, final boolean on) {
        final Context app = getApplicationContext();
        FEEDBACK_SLOT.beginWork();
        SERVER_OPS.toggle(mcpStore(app), server.id, server, on, res -> {
            if (res.status == MayaToolsLogic.ServerOpStatus.ERROR) {
                postFeedback(saveErrorMessage(app, res.error), true, true);
            } else {
                postFeedback("", false, true);
            }
        });
    }

    private void openServerDialog(final McpServers.S server) {
        dismissActiveDialog();
        final int myDialogGen = ++dialogGen;
        dialogOpKind = MayaToolsLogic.DialogOpState.Kind.TEST;
        dialogOpSubjectId = server.id == null ? "" : server.id;
        MayaLook.Style s = MayaLook.style(this);
        ScrollView sv = new ScrollView(this);
        LinearLayout body = MayaLook.column(this, 12);
        int pad = MayaLook.dp(this, 20);
        body.setPadding(pad, pad, pad, pad);
        body.setBackgroundColor(s.p.bg);

        String host = MayaToolsLogic.safeHostLabel(server.url,
                getString(R.string.maya_conn_server_host_hidden));
        boolean hasKey = Secrets.has(this, McpServers.secretName(server.id));
        body.addView(MayaLook.heading(this, s, server.id, 22f));
        body.addView(MayaLook.secondary(this, s, host + " · "
                + getString(hasKey ? R.string.maya_conn_server_key_saved
                : R.string.maya_conn_server_key_none)), matchWrap());

        body.addView(MayaLook.switchRow(this, s,
                getString(R.string.maya_conn_server_use),
                getString(R.string.maya_conn_server_use_sub),
                server.on, on -> toggleServer(server, on)), matchWrap());

        final TextView status = MayaLook.secondary(this, s, "");
        if (SERVER_OPS.isTesting(server.id)) {
            status.setVisibility(View.VISIBLE);
            status.setText(R.string.maya_conn_server_testing);
        } else {
            status.setVisibility(View.GONE);
        }
        body.addView(status, matchWrap());

        final LinearLayout toolsHolder = MayaLook.column(this, 8);
        populateServerTools(s, toolsHolder, server.tools);

        final Button testBtn = MayaLook.secondaryButton(this, s,
                getString(R.string.maya_conn_server_test), "refresh", null);
        testBtn.setEnabled(!SERVER_OPS.isTesting(server.id));
        body.addView(testBtn, matchWrap());
        bindDialogWidgets(testBtn, status, toolsHolder);

        body.addView(MayaLook.secondaryButton(this, s, getString(R.string.maya_conn_server_edit),
                v -> {
                    dismissActiveDialog();
                    openEditorDialog(server);
                }), matchWrap());

        body.addView(MayaLook.dangerButton(this, s, getString(R.string.maya_tools_remove),
                v -> confirmRemoveServer(server)), matchWrap());

        body.addView(MayaLook.sectionTitle(this, s, getString(R.string.maya_conn_server_tools_heading)));
        body.addView(toolsHolder, matchWrap());

        sv.addView(body);
        final AlertDialog dialog = MayaDialog.builder(this, s)
                .setView(sv)
                .setNegativeButton(getString(R.string.maya_tools_close), null)
                .create();
        testBtn.setOnClickListener(v -> runServerTest(server, dialog, myDialogGen, testBtn, status, toolsHolder));
        showProtectedDialog(dialog, sv);
    }

    private void populateServerTools(MayaLook.Style s, LinearLayout into, JSONArray tools) {
        into.removeAllViews();
        if (tools == null || tools.length() == 0) {
            into.addView(MayaLook.secondary(this, s, getString(R.string.maya_conn_server_no_tools)));
            return;
        }
        LinearLayout card = MayaLook.card(this, s, 8);
        for (int i = 0; i < tools.length(); i++) {
            JSONObject t = tools.optJSONObject(i);
            if (t == null) continue;
            if (i > 0) card.addView(MayaLook.divider(this, s));
            String name = t.optString("name", "");
            if (name.isEmpty()) name = t.optString("sig", "");
            card.addView(MayaLook.text(this, s, MayaToolsLogic.safeServerToolName(name),
                    16f, 600, s.p.ink), matchWrap());
            String desc = MayaToolsLogic.safeServerToolDesc(t.optString("description", ""));
            if (!desc.isEmpty()) {
                card.addView(MayaLook.secondary(this, s, desc), matchWrap());
            }
        }
        into.addView(card, matchWrap());
    }

    private void runServerTest(final McpServers.S server, final AlertDialog dialog,
                               final int myDialogGen, final Button testBtn,
                               final TextView status, final LinearLayout toolsHolder) {
        final Context app = getApplicationContext();
        final int startVersion = SERVER_OPS.currentVersion(server.id);
        final String snapshotUrl;
        synchronized (McpServers.class) {
            snapshotUrl = server.url;
        }
        SERVER_OPS.markTesting(server.id, true);
        SERVER_OPS.markCheckFailed(server.id, false);
        FEEDBACK_SLOT.beginWork();
        final int opId = DIALOG_OP.start(MayaToolsLogic.DialogOpState.Kind.TEST, server.id,
                getString(R.string.maya_conn_server_testing));
        applyDialogSnapshot();
        render();

        new Thread(() -> {
            String usedKey = null;
            JSONArray found = null;
            String discoverErr = null;
            try {
                usedKey = Secrets.get(app, McpServers.secretName(server.id));
                found = McpServers.discover(snapshotUrl, McpServers.header(usedKey));
            } catch (Exception e) {
                found = null;
                String raw = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                discoverErr = MayaToolsLogic.redactSecrets(raw, usedKey, snapshotUrl);
            }

            if (found == null) {
                final String err = discoverErr;
                SERVER_OPS.markTesting(server.id, false);
                SERVER_OPS.markCheckFailed(server.id, true);
                String failText = app.getString(R.string.maya_conn_server_test_failed, err == null ? "" : err);
                DIALOG_OP.fail(opId, failText);
                postFeedback(failText, true, true);
                MAIN.post(this::applyDialogSnapshot);
                return;
            }

            final JSONArray list = found;
            final String keyForRedact = usedKey;
            SERVER_OPS.commitTools(mcpStore(app), server.id, server, startVersion,
                    list, list.length(), keyForRedact, snapshotUrl, res -> {
                        SERVER_OPS.markTesting(server.id, false);
                        if (res.succeeded()) {
                            SERVER_OPS.markCheckFailed(server.id, false);
                            String okText = list.length() == 0
                                    ? app.getString(R.string.maya_conn_server_test_none)
                                    : list.length() == 1
                                    ? app.getString(R.string.maya_conn_server_test_one)
                                    : app.getString(R.string.maya_conn_server_test_ok, list.length());
                            DIALOG_OP.succeed(opId, okText, false);
                            postFeedback("", false, true);
                        } else if (res.status == MayaToolsLogic.ServerOpStatus.ERROR) {
                            SERVER_OPS.markCheckFailed(server.id, true);
                            String failText = saveErrorMessage(app, res.error);
                            DIALOG_OP.fail(opId, failText);
                            postFeedback(failText, true, true);
                        } else {
                            String stale = app.getString(R.string.maya_conn_server_stale);
                            DIALOG_OP.fail(opId, stale);
                            postFeedback(stale, true, true);
                        }
                        MAIN.post(() -> {
                            if (res.succeeded() && dialogToolsHolder != null
                                    && myDialogGen == dialogGen && activeDialog == dialog) {
                                populateServerTools(MayaLook.style(this), dialogToolsHolder, list);
                            }
                            applyDialogSnapshot();
                        });
                    });
        }, "maya-mcp-test").start();
    }

    private void confirmRemoveServer(final McpServers.S server) {
        dismissActiveDialog();
        MayaLook.Style s = MayaLook.style(this);
        AlertDialog dialog = MayaDialog.builder(this, s)
                .setTitle(getString(R.string.maya_conn_server_remove_title, server.id))
                .setMessage(getString(R.string.maya_conn_server_remove_body))
                .setNegativeButton(getString(R.string.maya_tools_cancel), null)
                .setPositiveButton(getString(R.string.maya_tools_remove), (d, w) -> {
                    final Context app = getApplicationContext();
                    FEEDBACK_SLOT.beginWork();
                    SERVER_OPS.remove(mcpStore(app), server.id, server, res -> {
                        if (res.succeeded()) {
                            DIALOG_OP.clear();
                            postFeedback(app.getString(R.string.maya_conn_server_removed, server.id), false, true);
                        } else if (res.status == MayaToolsLogic.ServerOpStatus.ERROR) {
                            postFeedback(saveErrorMessage(app, res.error), true, true);
                        } else {
                            postFeedback("", false, true);
                        }
                    });
                })
                .create();
        showProtectedDialog(dialog, null);
    }

    private void openEditorDialog(final McpServers.S existing) {
        dismissActiveDialog();
        dialogGen++;
        final boolean adding = existing == null;
        dialogOpKind = MayaToolsLogic.DialogOpState.Kind.EDIT;
        dialogOpSubjectId = adding || existing.id == null ? "" : existing.id;
        MayaLook.Style s = MayaLook.style(this);

        ScrollView sv = new ScrollView(this);
        LinearLayout body = MayaLook.column(this, 10);
        int pad = MayaLook.dp(this, 20);
        body.setPadding(pad, pad, pad, pad);
        body.setBackgroundColor(s.p.bg);

        body.addView(MayaLook.heading(this, s, adding
                ? getString(R.string.maya_conn_add_title)
                : getString(R.string.maya_conn_edit_title, existing.id), 22f));

        final EditText nameInput = plainInput(s, getString(R.string.maya_conn_name_hint), false, false);
        if (adding) body.addView(nameInput, matchWrap());

        boolean canPrefill = !adding && MayaToolsLogic.canPrefillAddress(existing.url);
        final EditText urlInput = plainInput(s,
                adding ? getString(R.string.maya_conn_url_hint)
                        : getString(R.string.maya_conn_url_keep_hint),
                false, true);
        if (canPrefill) {
            urlInput.setText(existing.url);
        } else if (!adding) {
            // Never put an address that may contain a key or token back into an input field.
            body.addView(MayaLook.secondary(this, s, getString(R.string.maya_conn_url_hidden_note)));
        }
        body.addView(urlInput, matchWrap());

        boolean hasKey = !adding && Secrets.has(this, McpServers.secretName(existing.id));
        final EditText keyInput = plainInput(s,
                getString(hasKey ? R.string.maya_conn_key_keep_hint : R.string.maya_conn_key_hint),
                true, false);
        body.addView(keyInput, matchWrap());
        body.addView(MayaLook.secondary(this, s, getString(R.string.maya_conn_key_note)));

        final TextView status = MayaLook.secondary(this, s, "");
        status.setVisibility(View.GONE);
        body.addView(status, matchWrap());

        final Button saveBtn = MayaLook.mainButton(this, s, getString(R.string.maya_conn_check_and_save), null);
        body.addView(saveBtn, matchWrap());
        bindDialogWidgets(saveBtn, status, null);

        sv.addView(body);
        final AlertDialog dialog = MayaDialog.builder(this, s)
                .setView(sv)
                .setNegativeButton(getString(R.string.maya_tools_cancel), null)
                .create();

        saveBtn.setOnClickListener(v -> {
            final String id = adding ? McpServers.slug(nameInput.getText().toString()) : existing.id;
            if (adding && id.isEmpty()) {
                status.setVisibility(View.VISIBLE);
                status.setTextColor(s.p.red);
                status.setText(R.string.maya_conn_need_name);
                return;
            }
            if (adding && !McpServers.free(id)) {
                status.setVisibility(View.VISIBLE);
                status.setTextColor(s.p.red);
                status.setText(R.string.maya_conn_name_taken);
                return;
            }
            String enteredUrl = urlInput.getText().toString().trim();
            final String address = (!adding && enteredUrl.isEmpty()) ? existing.url : enteredUrl;
            if (!McpServers.addressOk(address)) {
                status.setVisibility(View.VISIBLE);
                status.setTextColor(s.p.red);
                status.setText(R.string.maya_conn_bad_url);
                return;
            }
            final String enteredKey = keyInput.getText().toString().trim();
            final Context app = getApplicationContext();
            final int startVersion = SERVER_OPS.currentVersion(id);
            FEEDBACK_SLOT.beginWork();
            dialogOpSubjectId = id == null ? "" : id;
            final int opId = DIALOG_OP.start(MayaToolsLogic.DialogOpState.Kind.EDIT, id,
                    getString(R.string.maya_conn_server_testing));
            applyDialogSnapshot();

            new Thread(() -> {
                String useKey = null;
                JSONArray found = null;
                String discoverErr = null;
                try {
                    useKey = !enteredKey.isEmpty() ? enteredKey
                            : adding ? null : Secrets.get(app, McpServers.secretName(existing.id));
                    found = McpServers.discover(address, McpServers.header(useKey));
                } catch (Exception e) {
                    found = null;
                    String raw = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    discoverErr = MayaToolsLogic.redactSecrets(raw, useKey, address);
                }

                if (found == null) {
                    final String err = discoverErr;
                    String failText = app.getString(R.string.maya_conn_server_test_failed,
                            err == null ? "" : err);
                    DIALOG_OP.fail(opId, failText);
                    postFeedback("", false, true);
                    MAIN.post(this::applyDialogSnapshot);
                    return;
                }

                final JSONArray list = found;
                final String newKey = enteredKey.isEmpty() ? null : enteredKey;
                final String usedKey = useKey;
                MayaToolsLogic.Callback<MayaToolsLogic.ServerOpResult> done = res -> {
                    if (res.succeeded()) {
                        SERVER_OPS.markCheckFailed(id, false);
                        String msg = list.length() == 1
                                ? app.getString(R.string.maya_conn_saved_one, id)
                                : app.getString(R.string.maya_conn_saved, id, list.length());
                        DIALOG_OP.succeed(opId, msg, true);
                        postFeedback(msg, false, true);
                    } else if (res.status == MayaToolsLogic.ServerOpStatus.DROPPED_NAME_TAKEN) {
                        String msg = app.getString(R.string.maya_conn_name_taken);
                        DIALOG_OP.fail(opId, msg);
                        postFeedback(msg, true, true);
                    } else if (res.status == MayaToolsLogic.ServerOpStatus.DROPPED_STALE) {
                        String msg = app.getString(R.string.maya_conn_server_stale);
                        DIALOG_OP.fail(opId, msg);
                        postFeedback(msg, true, true);
                    } else {
                        String msg = saveErrorMessage(app, res.error);
                        DIALOG_OP.fail(opId, msg);
                        postFeedback(msg, true, true);
                    }
                    MAIN.post(this::applyDialogSnapshot);
                };
                if (adding) {
                    SERVER_OPS.commitAdd(mcpStore(app), id, startVersion, address, list,
                            list.length(), newKey, done);
                } else {
                    SERVER_OPS.commitEdit(mcpStore(app), id, existing, startVersion, address, list,
                            list.length(), newKey, usedKey, done);
                }
            }, "maya-mcp-save").start();
        });
        showProtectedDialog(dialog, sv);
    }

    private void openImportDialog() {
        dismissActiveDialog();
        dialogGen++;
        dialogOpKind = MayaToolsLogic.DialogOpState.Kind.IMPORT;
        dialogOpSubjectId = "";
        MayaLook.Style s = MayaLook.style(this);

        ScrollView sv = new ScrollView(this);
        LinearLayout body = MayaLook.column(this, 10);
        int pad = MayaLook.dp(this, 20);
        body.setPadding(pad, pad, pad, pad);
        body.setBackgroundColor(s.p.bg);

        body.addView(MayaLook.heading(this, s, getString(R.string.maya_conn_import_title), 22f));
        body.addView(MayaLook.secondary(this, s, getString(R.string.maya_conn_import_body)));

        final EditText box = new EditText(this);
        box.setHint(getString(R.string.maya_conn_import_hint));
        box.setHintTextColor(s.p.sub);
        box.setTextColor(s.p.ink);
        applyFieldTextSize(box, s);
        Ui.caret(box);
        box.setMinLines(5);
        box.setGravity(Gravity.TOP | Gravity.START);
        box.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        box.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        box.setSaveEnabled(false);
        box.setPadding(MayaLook.dp(this, 12), MayaLook.dp(this, 12),
                MayaLook.dp(this, 12), MayaLook.dp(this, 12));
        GradientDrawable boxBg = new GradientDrawable();
        boxBg.setShape(GradientDrawable.RECTANGLE);
        boxBg.setColor(s.p.card);
        boxBg.setCornerRadius(MayaLook.dp(this, 14));
        boxBg.setStroke(Math.max(1, MayaLook.dp(this, 1)), s.p.line2);
        box.setBackground(boxBg);
        body.addView(box, matchWrap());

        final TextView status = MayaLook.secondary(this, s, "");
        status.setVisibility(View.GONE);
        body.addView(status, matchWrap());

        final Button goBtn = MayaLook.mainButton(this, s, getString(R.string.maya_conn_import_go), null);
        body.addView(goBtn, matchWrap());
        bindDialogWidgets(goBtn, status, null);

        sv.addView(body);
        final AlertDialog dialog = MayaDialog.builder(this, s)
                .setView(sv)
                .setNegativeButton(getString(R.string.maya_tools_cancel), null)
                .create();

        goBtn.setOnClickListener(v -> {
            final String json = box.getText().toString().trim();
            if (json.isEmpty()) {
                status.setVisibility(View.VISIBLE);
                status.setTextColor(s.p.red);
                status.setText(R.string.maya_conn_import_empty);
                return;
            }
            final Context app = getApplicationContext();
            FEEDBACK_SLOT.beginWork();
            final int opId = DIALOG_OP.start(MayaToolsLogic.DialogOpState.Kind.IMPORT, "",
                    getString(R.string.maya_tools_checking));
            applyDialogSnapshot();
            SERVER_OPS.submit(() -> {
                MayaToolsLogic.ImportReport report = null;
                List<ImportedServer> imported = new ArrayList<>();
                Map<String, Integer> startedVersions = null;
                boolean failed = false;
                try {
                    Set<String> before = new HashSet<>();
                    List<String> addedIds = new ArrayList<>();
                    synchronized (McpServers.class) {
                        for (McpServers.S existing : McpServers.all()) before.add(existing.id);
                        report = McpServers.importedNamed(app, json);
                        for (McpServers.S now : McpServers.all()) {
                            if (!before.contains(now.id)) {
                                addedIds.add(now.id);
                                imported.add(new ImportedServer(now, now.url,
                                        now.tools == null || now.tools.length() == 0));
                            }
                        }
                    }
                    startedVersions = SERVER_OPS.recordImported(addedIds);
                } catch (Exception e) {
                    // Never echo anything from the pasted text or exception message on import failure.
                    failed = true;
                }

                if (failed || report == null) {
                    String failText = app.getString(MayaToolsLogic.importErrorRes(null));
                    DIALOG_OP.fail(opId, failText);
                    postFeedback(failText, true, true);
                    MAIN.post(this::applyDialogSnapshot);
                    return;
                }

                final MayaToolsLogic.ImportReport res = report;
                String banner;
                boolean error;
                if (res.restoreFailed) {
                    banner = app.getString(R.string.maya_conn_import_restore_failed);
                    error = true;
                } else if (res.isPartial()) {
                    banner = app.getString(R.string.maya_conn_import_partial,
                            MayaToolsLogic.joinNames(res.added), MayaToolsLogic.joinNames(res.notAdded));
                    error = true;
                } else if (!res.added.isEmpty()) {
                    banner = app.getString(R.string.maya_conn_imported, res.added.size(), res.skipped);
                    error = false;
                } else {
                    banner = app.getString(R.string.maya_conn_imported_none, res.skipped);
                    error = false;
                }
                DIALOG_OP.succeed(opId, banner, true);
                postFeedback(banner, error, true);
                MAIN.post(this::applyDialogSnapshot);
                if (!res.added.isEmpty()) {
                    discoverImportedOnQueue(app, imported, startedVersions);
                }
            });
        });
        showProtectedDialog(dialog, sv);
    }

    private static final class ImportedServer {
        final McpServers.S instance;
        final String url;
        final boolean needsDiscover;

        ImportedServer(McpServers.S instance, String url, boolean needsDiscover) {
            this.instance = instance;
            this.url = url;
            this.needsDiscover = needsDiscover;
        }
    }

    /**
     * Discovers tools for newly imported servers off-queue and commits each result through the
     * single SERVER_OPS queue with version checks, so a removed or edited server is never
     * resurrected or overwritten.
     */
    private static void discoverImportedOnQueue(final Context app, final List<ImportedServer> imported,
                                                final Map<String, Integer> startedVersions) {
        if (imported == null || imported.isEmpty() || startedVersions == null) return;
        for (final ImportedServer item : imported) {
            if (!item.needsDiscover) continue;
            final String id = item.instance.id;
            final Integer verObj = startedVersions.get(id);
            if (verObj == null) continue;
            final int startVersion = verObj;
            SERVER_OPS.markTesting(id, true);
            FEEDBACK_SLOT.beginWork();
            new Thread(() -> {
                String usedKey = null;
                JSONArray found = null;
                try {
                    usedKey = Secrets.get(app, McpServers.secretName(id));
                    found = McpServers.discover(item.url, McpServers.header(usedKey));
                } catch (Exception ignored) {
                    found = null;
                }
                if (found == null) {
                    SERVER_OPS.markTesting(id, false);
                    SERVER_OPS.markCheckFailed(id, true);
                    postFeedback(app.getString(R.string.maya_conn_import_check_failed, id), true, true);
                    return;
                }
                final JSONArray tools = found;
                final String keyForRedact = usedKey;
                SERVER_OPS.commitTools(mcpStore(app), id, item.instance, startVersion,
                        tools, tools.length(), keyForRedact, item.url, r -> {
                            SERVER_OPS.markTesting(id, false);
                            if (r.succeeded()) {
                                SERVER_OPS.markCheckFailed(id, false);
                                postFeedback("", false, true);
                            } else {
                                SERVER_OPS.markCheckFailed(id, true);
                                String msg = r.status == MayaToolsLogic.ServerOpStatus.ERROR
                                        ? saveErrorMessage(app, r.error)
                                        : app.getString(R.string.maya_conn_import_check_failed, id);
                                postFeedback(msg, true, true);
                            }
                        });
            }, "maya-mcp-fill").start();
        }
    }

    // ------------------------------------------------------------------ Helpers

    private void applyFieldTextSize(EditText et, MayaLook.Style s) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float platformSpPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16f, dm);
        et.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                MayaLook.chosenTextSizePx(platformSpPx, 16f, s.scale, dm.density));
    }

    private EditText plainInput(MayaLook.Style s, String hint, boolean secret, boolean isUrl) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setHintTextColor(s.p.sub);
        et.setTextColor(s.p.ink);
        applyFieldTextSize(et, s);
        Ui.caret(et);
        et.setSingleLine(true);
        et.setMinHeight(MayaLook.dp(this, 48));
        et.setSaveEnabled(false);
        if (secret) {
            et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            et.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        } else if (isUrl) {
            et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI
                    | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            et.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        } else {
            et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        }
        et.setPadding(MayaLook.dp(this, 12), MayaLook.dp(this, 10),
                MayaLook.dp(this, 12), MayaLook.dp(this, 10));
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setColor(s.p.card);
        bg.setCornerRadius(MayaLook.dp(this, 14));
        bg.setStroke(Math.max(1, MayaLook.dp(this, 1)), s.p.line2);
        et.setBackground(bg);
        return et;
    }

    private boolean canOpenActivity(Intent intent) {
        try {
            PackageManager pm = getPackageManager();
            return pm != null && intent.resolveActivity(pm) != null;
        } catch (Exception e) {
            return false;
        }
    }

    private Boolean readAccessibilityEnabled() {
        try {
            return SetupState.accessibilityEnabled(this);
        } catch (Exception e) {
            return null;
        }
    }

    private String formatToolsShort(MayaToolsLogic.ToolCounts counts) {
        MayaToolsLogic.SummaryKey key = MayaToolsLogic.toolsSummaryKey(true, counts);
        if (key == MayaToolsLogic.SummaryKey.UNKNOWN) return getString(R.string.maya_tools_unknown);
        if (key == MayaToolsLogic.SummaryKey.EMPTY) return getString(R.string.maya_pt_summary_none);
        return getString(R.string.maya_pt_group_on, counts.on, counts.total);
    }

    private String accessibilityLabel(MayaToolsLogic.AccessibilityState state) {
        if (state == MayaToolsLogic.AccessibilityState.ON) return getString(R.string.maya_tools_on);
        if (state == MayaToolsLogic.AccessibilityState.OFF) return getString(R.string.maya_tools_off);
        return getString(R.string.maya_tools_unknown);
    }

    private String githubSummaryText(MayaToolsLogic.GitHubState state, String login) {
        switch (state) {
            case NEEDS_WORKSPACE: return getString(R.string.maya_conn_github_needs_workspace);
            case SIGNING_IN: return getString(R.string.maya_conn_github_signing_in);
            case ERROR: return getString(R.string.maya_conn_github_failed);
            case NOT_CONNECTED: return getString(R.string.maya_conn_github_not_connected);
            case CONNECTED: {
                String clean = MayaToolsLogic.sanitizeHandle(login);
                return clean.isEmpty() ? getString(R.string.maya_conn_github_title)
                        : getString(R.string.maya_conn_github_connected, clean);
            }
            default: return getString(R.string.maya_tools_checking);
        }
    }

    private String githubActionLabel(MayaToolsLogic.GitHubActionKey key) {
        switch (key) {
            case MANAGE: return getString(R.string.maya_conn_github_manage);
            case TRY_AGAIN: return getString(R.string.maya_tools_try_again);
            case CONNECT: return getString(R.string.maya_conn_github_connect);
            default: return getString(R.string.maya_tools_open);
        }
    }

    private String formatServerSubtitle(MayaToolsLogic.ServerSubtitleSpec spec) {
        switch (spec.key) {
            case CHECKING: return getString(R.string.maya_conn_server_checking, spec.host);
            case OFF_ONE: return getString(R.string.maya_conn_server_off_one_tool, spec.host);
            case OFF_MANY: return getString(R.string.maya_conn_server_off_tools, spec.host, spec.toolCount);
            case OFF_NONE: return getString(R.string.maya_conn_server_off_no_tools, spec.host);
            case ON_UNKNOWN: return getString(R.string.maya_conn_server_on_unknown, spec.host);
            case ON_NONE: return getString(R.string.maya_conn_server_on_no_tools, spec.host);
            case ON_CHECK_FAILED: return getString(R.string.maya_conn_server_on_check_failed, spec.host);
            case ON_ONE: return getString(R.string.maya_conn_server_on_one_tool, spec.host);
            default: return getString(R.string.maya_conn_server_on_tools, spec.host, spec.toolCount);
        }
    }

    // ------------------------------------------------------------------ Full-window dialog protection (N12)

    /**
     * Marks a view (and descendants via Guard#offLimits ancestor walk) as off-limits to Maya's
     * own agent without affecting TalkBack semantics, wrapping any existing AccessibilityDelegate.
     * Follows the same approach as N13's shared helper while staying inside N12's own files.
     */
    static <T extends View> T protectView(T view) {
        if (view == null) return null;
        final View.AccessibilityDelegate prev = view.getAccessibilityDelegate();
        if (prev == null) {
            return Ui.protect(view);
        }
        view.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void sendAccessibilityEvent(View host, int eventType) {
                prev.sendAccessibilityEvent(host, eventType);
            }

            @Override
            public void sendAccessibilityEventUnchecked(View host, AccessibilityEvent event) {
                prev.sendAccessibilityEventUnchecked(host, event);
            }

            @Override
            public boolean dispatchPopulateAccessibilityEvent(View host, AccessibilityEvent event) {
                return prev.dispatchPopulateAccessibilityEvent(host, event);
            }

            @Override
            public void onPopulateAccessibilityEvent(View host, AccessibilityEvent event) {
                prev.onPopulateAccessibilityEvent(host, event);
            }

            @Override
            public void onInitializeAccessibilityEvent(View host, AccessibilityEvent event) {
                prev.onInitializeAccessibilityEvent(host, event);
            }

            @Override
            public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                prev.onInitializeAccessibilityNodeInfo(host, info);
                info.getExtras().putBoolean(Ui.PROTECTED, true);
            }

            @Override
            public void addExtraDataToAccessibilityNodeInfo(View host, AccessibilityNodeInfo info,
                                                            String extraDataKey, Bundle arguments) {
                prev.addExtraDataToAccessibilityNodeInfo(host, info, extraDataKey, arguments);
            }

            @Override
            public boolean onRequestSendAccessibilityEvent(ViewGroup host, View child,
                                                           AccessibilityEvent event) {
                return prev.onRequestSendAccessibilityEvent(host, child, event);
            }

            @Override
            public AccessibilityNodeProvider getAccessibilityNodeProvider(View host) {
                return prev.getAccessibilityNodeProvider(host);
            }

            @Override
            public boolean performAccessibilityAction(View host, int action, Bundle args) {
                return prev.performAccessibilityAction(host, action, args);
            }
        });
        return view;
    }

    /** Protects an AlertDialog's decor root, body view, and all three action buttons. */
    static void protectDialog(AlertDialog dialog, View body) {
        if (body != null) protectView(body);
        if (dialog == null) return;
        Window w = dialog.getWindow();
        if (w != null && w.getDecorView() != null) {
            protectView(w.getDecorView());
        }
        protectView(dialog.getButton(AlertDialog.BUTTON_POSITIVE));
        protectView(dialog.getButton(AlertDialog.BUTTON_NEGATIVE));
        protectView(dialog.getButton(AlertDialog.BUTTON_NEUTRAL));
    }

    /** Shows an AlertDialog protected as a whole window (with optional FLAG_SECURE). */
    static void showDialogProtected(AlertDialog dialog, View body, boolean secureWindow) {
        if (dialog == null) return;
        if (body != null) protectView(body);
        if (secureWindow) {
            Window w = dialog.getWindow();
            if (w != null) w.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
        final MayaLook.Style style = MayaLook.style(dialog.getContext());
        dialog.setOnShowListener(d -> {
            MayaDialog.apply(dialog, style);
            protectDialog(dialog, body);
        });
        dialog.show();
        MayaDialog.apply(dialog, style);
        if (secureWindow) {
            Window w = dialog.getWindow();
            if (w != null) w.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
        protectDialog(dialog, body);
    }

    private void showProtectedDialog(AlertDialog dialog, View body) {
        activeDialog = dialog;
        dialog.setOnDismissListener(d -> {
            if (activeDialog == dialog) {
                activeDialog = null;
                dialogGen++;
                dialogOpKind = MayaToolsLogic.DialogOpState.Kind.NONE;
                dialogOpSubjectId = "";
                dialogPrimaryBtn = null;
                dialogStatusView = null;
                dialogToolsHolder = null;
                MayaToolsLogic.DialogOpState.Snapshot snap = DIALOG_OP.snapshot();
                if (snap.isFinished()) DIALOG_OP.clear();
            }
        });
        showDialogProtected(dialog, body, true);
        applyDialogSnapshot();
    }

    private void dismissActiveDialog() {
        dialogGen++;
        AlertDialog d = activeDialog;
        activeDialog = null;
        dialogOpKind = MayaToolsLogic.DialogOpState.Kind.NONE;
        dialogOpSubjectId = "";
        dialogPrimaryBtn = null;
        dialogStatusView = null;
        dialogToolsHolder = null;
        if (d != null) {
            try {
                d.dismiss();
            } catch (Exception ignored) {
            }
        }
    }

    private void bindDialogWidgets(Button primary, TextView status, LinearLayout tools) {
        dialogPrimaryBtn = primary;
        dialogStatusView = status;
        dialogToolsHolder = tools;
    }

    private void restoreDialogAfterStart() {
        MayaToolsLogic.DialogOpState.Snapshot snap = DIALOG_OP.snapshot();
        if (snap.isIdle()) return;
        if (activeDialog != null) {
            applyDialogSnapshot();
            return;
        }
        boolean reopen = snap.isRunning()
                || (snap.phase == MayaToolsLogic.DialogOpState.Phase.SUCCESS && !snap.dismissOnSuccess)
                || snap.phase == MayaToolsLogic.DialogOpState.Phase.FAILURE;
        if (!reopen) return;
        if (snap.kind == MayaToolsLogic.DialogOpState.Kind.TEST
                || snap.kind == MayaToolsLogic.DialogOpState.Kind.EDIT) {
            McpServers.S s = McpServers.find(snap.subjectId);
            if (s != null) {
                if (snap.kind == MayaToolsLogic.DialogOpState.Kind.TEST) openServerDialog(s);
                else openEditorDialog(s);
            }
        } else if (snap.kind == MayaToolsLogic.DialogOpState.Kind.IMPORT) {
            openImportDialog();
        }
    }

    private void applyDialogSnapshot() {
        MayaToolsLogic.DialogOpState.Snapshot snap = DIALOG_OP.snapshot();
        if (snap.isIdle()) return;
        boolean matchesDialog = snap.belongsTo(dialogOpKind, dialogOpSubjectId);
        if (snap.phase == MayaToolsLogic.DialogOpState.Phase.SUCCESS && snap.dismissOnSuccess) {
            if (matchesDialog) {
                if (activeDialog != null) dismissActiveDialog();
                DIALOG_OP.clear();
            } else if (activeDialog == null) {
                DIALOG_OP.clear();
            }
            return;
        }
        if (!matchesDialog) return;
        if (dialogStatusView != null) {
            dialogStatusView.setVisibility(View.VISIBLE);
            dialogStatusView.setText(snap.statusText);
            try {
                MayaLook.Style s = MayaLook.style(this);
                if (snap.phase == MayaToolsLogic.DialogOpState.Phase.FAILURE) {
                    dialogStatusView.setTextColor(s.p.red);
                } else if (snap.phase == MayaToolsLogic.DialogOpState.Phase.SUCCESS) {
                    dialogStatusView.setTextColor(s.p.green);
                } else {
                    dialogStatusView.setTextColor(s.p.sub);
                }
            } catch (Exception ignored) {
            }
        }
        if (dialogPrimaryBtn != null) dialogPrimaryBtn.setEnabled(snap.primaryEnabled);
    }

    private static String saveErrorMessage(Context app, String error) {
        if (error != null && error.contains("putting the previous state back also failed")) {
            return app.getString(R.string.maya_conn_save_restore_failed);
        }
        return app.getString(R.string.maya_conn_server_save_failed, error == null ? "" : error);
    }

    private void setFeedback(String msg, boolean error) {
        feedback = msg == null ? "" : msg;
        feedbackError = error;
    }

    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private static LinearLayout.LayoutParams weightWrap() {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
    }

    private void captureScroll() {
        View decor = getWindow() == null ? null : getWindow().getDecorView();
        ScrollView sv = findFirstScroll(decor);
        if (sv != null) scrollY = sv.getScrollY();
    }

    private void restoreScroll(View root) {
        final int y = scrollY;
        if (y <= 0) return;
        final ScrollView sv = findFirstScroll(root);
        if (sv != null) sv.post(() -> sv.scrollTo(0, y));
    }

    private static ScrollView findFirstScroll(View v) {
        if (v instanceof ScrollView) return (ScrollView) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                ScrollView found = findFirstScroll(g.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }
}
