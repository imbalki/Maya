package app.maya;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Maya's Connected apps screen ({@code Connected} from the approved designs, piece N12).
 * Shows real state for MCP tool servers, phone tools, screen access ("See and tap") and GitHub.
 * Uses FLAG_SECURE and {@link Ui#protect}; never displays, logs, announces or saves a key, token
 * or secret-bearing address.
 */
public class MayaConnectedActivity extends Activity {
    private final Set<String> testingServers = new HashSet<>();
    private final Runnable githubListener = this::onGitHubChanged;

    private Boolean linuxInstalled = null;
    private boolean started = false;
    private int epoch = 0;
    private int scrollY = 0;
    private AlertDialog activeDialog = null;
    private String feedback = "";
    private boolean feedbackError = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MayaLook.secureScreen(this, false, true);
        render();
    }

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        final int runEpoch = ++epoch;
        GitHub.setListener(githubListener);
        checkWorkspaceAndGitHub(runEpoch);
        render();
    }

    @Override
    protected void onStop() {
        started = false;
        epoch++;
        GitHub.setListener(null);
        super.onStop();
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

        List<McpServers.S> servers = new ArrayList<>(McpServers.all());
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

        // ---- Phone tools
        List<MayaToolsLogic.ConnectedRow> rows = MayaToolsLogic.connectedRows(true, true, true);
        if (rows.contains(MayaToolsLogic.ConnectedRow.PHONE_TOOLS)
                || rows.contains(MayaToolsLogic.ConnectedRow.SEE_AND_TAP)) {
            content.addView(MayaLook.sectionTitle(this, s, getString(R.string.maya_conn_section_phone)));
            LinearLayout phoneCard = MayaLook.listCard(this, s);

            if (rows.contains(MayaToolsLogic.ConnectedRow.PHONE_TOOLS)) {
                MayaToolsLogic.ToolCounts counts = MayaToolsLogic.countTools(
                        ToolSwitch.GROUPS, tool -> ToolSwitch.on(this, tool));
                String sub = MayaToolsLogic.toolsShortText(counts);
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

        View root = Ui.protect(MayaLook.screen(this, s, content, null));
        setContentView(root);
        restoreScroll(root);
    }

    private View buildServerRow(MayaLook.Style s, final McpServers.S server) {
        boolean checking = testingServers.contains(server.id);
        String host = MayaToolsLogic.safeHostLabel(server.url,
                getString(R.string.maya_conn_server_host_hidden));
        int count = server.tools == null ? -1 : server.tools.length();
        String sub = serverSubtitle(host, server.on, count, checking);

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
        String btnLabel = gState == MayaToolsLogic.GitHubState.CONNECTED
                ? getString(R.string.maya_conn_github_manage)
                : gState == MayaToolsLogic.GitHubState.ERROR
                ? getString(R.string.maya_tools_try_again)
                : gState == MayaToolsLogic.GitHubState.NOT_CONNECTED
                ? getString(R.string.maya_conn_github_connect)
                : getString(R.string.maya_tools_open);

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

    // ------------------------------------------------------------------ Server actions

    private void toggleServer(final McpServers.S server, final boolean on) {
        final Context app = getApplicationContext();
        final int runEpoch = epoch;
        new Thread(() -> {
            McpServers.setOn(app, server, on);
            runOnUiThread(() -> {
                if (!started || runEpoch != epoch || isFinishing() || isDestroyed()) return;
                render();
            });
        }, "maya-mcp-toggle").start();
    }

    private void openServerDialog(final McpServers.S server) {
        dismissActiveDialog();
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
        status.setVisibility(View.GONE);
        body.addView(status, matchWrap());

        final LinearLayout toolsHolder = MayaLook.column(this, 8);
        populateServerTools(s, toolsHolder, server.tools);

        final Button testBtn = MayaLook.secondaryButton(this, s,
                getString(R.string.maya_conn_server_test), "refresh", null);
        testBtn.setOnClickListener(v -> runServerTest(server, testBtn, status, toolsHolder));
        body.addView(testBtn, matchWrap());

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
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(Ui.protect(sv))
                .setNegativeButton(getString(R.string.maya_tools_close), null)
                .create();
        showProtectedDialog(dialog);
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
            card.addView(MayaLook.text(this, s, MayaToolsLogic.plainToolFallback(name),
                    16f, 600, s.p.ink), matchWrap());
            String desc = t.optString("description", "").trim();
            if (!desc.isEmpty()) {
                card.addView(MayaLook.secondary(this, s, desc), matchWrap());
            }
        }
        into.addView(card, matchWrap());
    }

    private void runServerTest(final McpServers.S server, final Button testBtn,
                               final TextView status, final LinearLayout toolsHolder) {
        final Context app = getApplicationContext();
        final int runEpoch = epoch;
        testingServers.add(server.id);
        testBtn.setEnabled(false);
        status.setVisibility(View.VISIBLE);
        status.setText(R.string.maya_conn_server_testing);
        render();

        new Thread(() -> {
            String usedKey = null;
            JSONArray found = null;
            String err = null;
            try {
                usedKey = Secrets.get(app, McpServers.secretName(server.id));
                found = McpServers.discover(server.url, McpServers.header(usedKey));
                server.tools = found;
                McpServers.save(app, server, null);
            } catch (Exception e) {
                String raw = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                err = MayaToolsLogic.redactSecrets(raw, usedKey, server.url);
            }
            final JSONArray list = found;
            final String safeErr = err;
            runOnUiThread(() -> {
                testingServers.remove(server.id);
                if (!started || runEpoch != epoch || isFinishing() || isDestroyed()) return;
                testBtn.setEnabled(true);
                MayaLook.Style s = MayaLook.style(this);
                if (list == null) {
                    status.setTextColor(s.p.red);
                    status.setText(getString(R.string.maya_conn_server_test_failed, safeErr));
                } else {
                    status.setTextColor(s.p.green);
                    if (list.length() == 0) status.setText(R.string.maya_conn_server_test_none);
                    else if (list.length() == 1) status.setText(R.string.maya_conn_server_test_one);
                    else status.setText(getString(R.string.maya_conn_server_test_ok, list.length()));
                    populateServerTools(s, toolsHolder, list);
                }
                render();
            });
        }, "maya-mcp-test").start();
    }

    private void confirmRemoveServer(final McpServers.S server) {
        dismissActiveDialog();
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(getString(R.string.maya_conn_server_remove_title, server.id))
                .setMessage(getString(R.string.maya_conn_server_remove_body))
                .setNegativeButton(getString(R.string.maya_tools_cancel), null)
                .setPositiveButton(getString(R.string.maya_tools_remove), (d, w) -> {
                    final Context app = getApplicationContext();
                    final int runEpoch = epoch;
                    new Thread(() -> {
                        McpServers.remove(app, server.id);
                        runOnUiThread(() -> {
                            if (!started || runEpoch != epoch || isFinishing() || isDestroyed()) return;
                            setFeedback(getString(R.string.maya_conn_server_removed, server.id), false);
                            render();
                        });
                    }, "maya-mcp-remove").start();
                })
                .create();
        showProtectedDialog(dialog);
    }

    private void openEditorDialog(final McpServers.S existing) {
        dismissActiveDialog();
        final boolean adding = existing == null;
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

        sv.addView(body);
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(Ui.protect(sv))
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
            final int runEpoch = epoch;
            saveBtn.setEnabled(false);
            status.setVisibility(View.VISIBLE);
            status.setTextColor(s.p.sub);
            status.setText(R.string.maya_conn_server_testing);

            new Thread(() -> {
                String useKey = null;
                JSONArray found = null;
                String err = null;
                try {
                    useKey = !enteredKey.isEmpty() ? enteredKey
                            : adding ? null : Secrets.get(app, McpServers.secretName(existing.id));
                    found = McpServers.discover(address, McpServers.header(useKey));
                    McpServers.S target = adding ? new McpServers.S(id) : existing;
                    target.url = address;
                    target.tools = found;
                    McpServers.save(app, target, enteredKey.isEmpty() ? null : enteredKey);
                } catch (Exception e) {
                    String raw = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    err = MayaToolsLogic.redactSecrets(raw, useKey, address);
                }
                final JSONArray list = found;
                final String safeErr = err;
                runOnUiThread(() -> {
                    if (!started || runEpoch != epoch || isFinishing() || isDestroyed()) return;
                    saveBtn.setEnabled(true);
                    if (list == null) {
                        status.setTextColor(s.p.red);
                        status.setText(getString(R.string.maya_conn_server_test_failed, safeErr));
                        return;
                    }
                    String msg = list.length() == 1
                            ? getString(R.string.maya_conn_saved_one, id)
                            : getString(R.string.maya_conn_saved, id, list.length());
                    setFeedback(msg, false);
                    dismissActiveDialog();
                    render();
                });
            }, "maya-mcp-save").start();
        });
        showProtectedDialog(dialog);
    }

    private void openImportDialog() {
        dismissActiveDialog();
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
        box.setTextSize(MayaLook.scaledSize(16f, MayaLook.effectiveScale(this, s)));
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

        sv.addView(body);
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(Ui.protect(sv))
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
            final int runEpoch = epoch;
            goBtn.setEnabled(false);
            new Thread(() -> {
                int[] counts = null;
                String err = null;
                try {
                    counts = McpServers.imported(app, json);
                } catch (Exception e) {
                    String raw = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    err = MayaToolsLogic.redactSecrets(raw, null, null);
                }
                final int[] res = counts;
                final String safeErr = err;
                runOnUiThread(() -> {
                    if (!started || runEpoch != epoch || isFinishing() || isDestroyed()) return;
                    goBtn.setEnabled(true);
                    if (res == null) {
                        status.setVisibility(View.VISIBLE);
                        status.setTextColor(s.p.red);
                        status.setText(getString(R.string.maya_conn_import_failed, safeErr));
                        return;
                    }
                    dismissActiveDialog();
                    if (res[0] > 0) {
                        setFeedback(getString(R.string.maya_conn_imported, res[0], res[1]), false);
                        render();
                        McpServers.fillIn(app, () -> runOnUiThread(() -> {
                            if (!started || runEpoch != epoch || isFinishing() || isDestroyed()) return;
                            render();
                        }));
                    } else {
                        setFeedback(getString(R.string.maya_conn_imported_none, res[1]), false);
                        render();
                    }
                });
            }, "maya-mcp-import").start();
        });
        showProtectedDialog(dialog);
    }

    // ------------------------------------------------------------------ Helpers

    private EditText plainInput(MayaLook.Style s, String hint, boolean secret, boolean isUrl) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setHintTextColor(s.p.sub);
        et.setTextColor(s.p.ink);
        et.setTextSize(MayaLook.scaledSize(16f, MayaLook.effectiveScale(this, s)));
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

    private Boolean readAccessibilityEnabled() {
        try {
            return SetupState.accessibilityEnabled(this);
        } catch (Exception e) {
            return null;
        }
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

    private String serverSubtitle(String host, boolean on, int toolCount, boolean checking) {
        MayaToolsLogic.ServerState st = MayaToolsLogic.serverState(on, toolCount, checking);
        switch (st) {
            case CHECKING: return getString(R.string.maya_conn_server_checking, host);
            case OFF:
                if (toolCount == 1) return getString(R.string.maya_conn_server_off_one_tool, host);
                if (toolCount > 1) return getString(R.string.maya_conn_server_off_tools, host, toolCount);
                return getString(R.string.maya_conn_server_off_no_tools, host);
            case ON_UNKNOWN_TOOLS: return getString(R.string.maya_conn_server_on_unknown, host);
            case ON_NO_TOOLS: return getString(R.string.maya_conn_server_on_no_tools, host);
            default:
                return toolCount == 1
                        ? getString(R.string.maya_conn_server_on_one_tool, host)
                        : getString(R.string.maya_conn_server_on_tools, host, toolCount);
        }
    }

    private void showProtectedDialog(AlertDialog dialog) {
        activeDialog = dialog;
        dialog.setOnDismissListener(d -> {
            if (activeDialog == dialog) activeDialog = null;
        });
        MayaLook.secureDialog(dialog, false, true);
        dialog.show();
    }

    private void dismissActiveDialog() {
        AlertDialog d = activeDialog;
        activeDialog = null;
        if (d != null) {
            try {
                d.dismiss();
            } catch (Exception ignored) {
            }
        }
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
