package app.maya;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Bundle;
import android.provider.Settings;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

/** Maya's first-run screens, backed by Buddy's account, permission and chat setup. */
public class MayaFirstRunActivity extends Activity implements Account.Listener {
    private static final String STEP_KEY = "maya_first_step";
    private static final String DATA_KEY = MayaFirstRunDownload.MOBILE_DATA_KEY;
    private static final String STATE_STEP = "step", STATE_WORDS = "words", STATE_EN = "en", STATE_HI = "hi",
            STATE_TA = "ta", STATE_MOBILE = "mobile_data", STATE_ACCESS = "access", STATE_BATTERY = "battery",
            STATE_STYLE = "style";
    private static final int[] SUGGESTIONS = {
            R.string.maya_first_suggest_list, R.string.maya_first_suggest_message,
            R.string.maya_first_suggest_alarm, R.string.maya_first_suggest_text,
            R.string.maya_first_suggest_compare
    };

    private int step;
    private boolean english = true, hindi = true, tamil;
    private boolean mobileData;
    private boolean requestedAccess, requestedBattery;
    private String homeStyle = "talk";
    private EditText firstTask;
    private String firstWords;
    private ConnectivityManager network;
    private ConnectivityManager.NetworkCallback networkCallback;

    private SharedPreferences prefs() {
        return getSharedPreferences(MayaFirstRunDownload.PREFS, MODE_PRIVATE);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        SharedPreferences p = prefs();
        if (p.contains(STEP_KEY)) step = MayaFirstRunLogic.clamp(p.getInt(STEP_KEY, 0));
        else step = Prefs.onboardVersion(this) < 3
                ? MayaFirstRunLogic.migrate(Prefs.onboardStep(this)) : MayaFirstRunLogic.HELLO;
        if (state == null && getIntent().getBooleanExtra("again", false)) step = MayaFirstRunLogic.BRAIN;
        mobileData = p.getBoolean(DATA_KEY, false);
        homeStyle = MayaHomeLogic.readStyle(p).key;
        String langs = Prefs.voiceLangs(this);
        if (p.contains("voice_langs")) {
            english = langs.contains("en-");
            hindi = langs.contains("hi-");
            tamil = langs.contains("ta-");
        }
        if (state != null) {
            step = MayaFirstRunLogic.clamp(state.getInt(STATE_STEP, step));
            english = state.getBoolean(STATE_EN, english);
            hindi = state.getBoolean(STATE_HI, hindi);
            tamil = state.getBoolean(STATE_TA, tamil);
            firstWords = state.getString(STATE_WORDS);
            mobileData = state.getBoolean(STATE_MOBILE, mobileData);
            requestedAccess = state.getBoolean(STATE_ACCESS, requestedAccess);
            requestedBattery = state.getBoolean(STATE_BATTERY, requestedBattery);
            homeStyle = MayaFirstRunLogic.homeStyle(state.getString(STATE_STYLE, homeStyle));
        }
        Prefs.setOnboardVersion(this, 3);
        render();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        if (step == MayaFirstRunLogic.FIRST && firstTask != null)
            firstWords = firstTask.getText().toString();
        state.putInt(STATE_STEP, step);
        state.putBoolean(STATE_EN, english);
        state.putBoolean(STATE_HI, hindi);
        state.putBoolean(STATE_TA, tamil);
        state.putString(STATE_WORDS, firstWords);
        state.putBoolean(STATE_MOBILE, mobileData);
        state.putBoolean(STATE_ACCESS, requestedAccess);
        state.putBoolean(STATE_BATTERY, requestedBattery);
        state.putString(STATE_STYLE, homeStyle);
        super.onSaveInstanceState(state);
    }

    @Override protected void onResume() {
        super.onResume();
        Account.addListener(this);
        Account.of("opencode").refresh(this);
        watchNetwork();
        if (step == MayaFirstRunLogic.ACCESS && requestedAccess && SetupState.accessibilityEnabled(this)) {
            requestedAccess = false;
            go(MayaFirstRunLogic.KEEP);
        } else if (step == MayaFirstRunLogic.KEEP && requestedBattery && SetupState.batteryOk(this)) {
            requestedBattery = false;
            go(MayaFirstRunLogic.STYLE);
        } else {
            maybeInstall();
            render();
        }
    }

    @Override protected void onPause() {
        Account.removeListener(this);
        if (network != null && networkCallback != null) {
            network.unregisterNetworkCallback(networkCallback);
            networkCallback = null;
        }
        super.onPause();
    }

    @Override public void onAccountChanged() {
        runOnUiThread(() -> { if (!isFinishing()) render(); });
    }

    @Override public void onBackPressed() {
        if (step > MayaFirstRunLogic.HELLO) go(step - 1);
        else super.onBackPressed();
    }

    private void go(int next) {
        step = MayaFirstRunLogic.clamp(next);
        prefs().edit().putInt(STEP_KEY, step).apply();
        Prefs.setOnboardStep(this, step);
        maybeInstall();
        render();
    }

    private void watchNetwork() {
        network = getSystemService(ConnectivityManager.class);
        if (network == null || networkCallback != null) return;
        networkCallback = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network n) {
                runOnUiThread(() -> { maybeInstall(); render(); });
            }
            @Override public void onCapabilitiesChanged(Network n, NetworkCapabilities caps) {
                runOnUiThread(() -> { maybeInstall(); render(); });
            }
        };
        network.registerDefaultNetworkCallback(networkCallback);
    }

    private boolean wifi() {
        if (network == null) network = getSystemService(ConnectivityManager.class);
        if (network == null) return false;
        NetworkCapabilities caps = network.getNetworkCapabilities(network.getActiveNetwork());
        return caps != null && (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET));
    }

    private void maybeInstall() {
        if (!prefs().getBoolean(MayaFirstRunDownload.STARTED_FREE_KEY, false)) return;
        MayaFirstRunDownload.maybeResume(this, mobileData);
    }

    private void render() {
        if (step == MayaFirstRunLogic.FIRST && firstTask != null)
            firstWords = firstTask.getText().toString();
        MayaLook.apply(this);
        MayaLook.Style s = MayaLook.style(this);
        LinearLayout content = MayaLook.column(this, 16);
        int h = MayaLook.dp(this, 20);
        content.setPadding(h, MayaLook.dp(this, 20), h, MayaLook.dp(this, 18));
        if (step != MayaFirstRunLogic.FIRST) {
            content.addView(MayaLook.secondary(this, s, getString(R.string.maya_first_progress,
                    MayaFirstRunLogic.progress(step), 6)));
        }
        if (step == MayaFirstRunLogic.STYLE) style(content, s);
        else if (step == MayaFirstRunLogic.FIRST) first(content, s);
        else {
            String pose = step == MayaFirstRunLogic.HELLO ? MayaLook.POSE_HELLO
                    : step == MayaFirstRunLogic.BRAIN ? MayaLook.POSE_HAPPY
                    : step == MayaFirstRunLogic.DOWNLOAD ? MayaLook.POSE_CARRY
                    : step == MayaFirstRunLogic.ACCESS ? MayaLook.POSE_POINT : MayaLook.POSE_WORK;
            LinearLayout art = MayaLook.field(this, s, MayaLook.birdie(this, 156, pose));
            art.setGravity(Gravity.CENTER_HORIZONTAL);
            content.addView(art);
            switch (step) {
                case MayaFirstRunLogic.HELLO: hello(content, s); break;
                case MayaFirstRunLogic.BRAIN: brain(content, s); break;
                case MayaFirstRunLogic.DOWNLOAD: download(content, s); break;
                case MayaFirstRunLogic.ACCESS: access(content, s); break;
                case MayaFirstRunLogic.KEEP: keep(content, s); break;
                default: break;
            }
        }
        setContentView(MayaLook.screen(this, s, content, actions(s)));
    }

    private void title(LinearLayout c, MayaLook.Style s, int id, int subtitle) {
        c.addView(MayaLook.heading(this, s, getString(id), 30));
        if (subtitle != 0) c.addView(MayaLook.secondary(this, s, getString(subtitle), 18));
    }

    private void hello(LinearLayout c, MayaLook.Style s) {
        title(c, s, R.string.maya_first_hello, 0);
        language(c, s, R.string.maya_first_english, english, v -> { english = !english; render(); });
        language(c, s, R.string.maya_first_hindi, hindi, v -> { hindi = !hindi; render(); });
        language(c, s, R.string.maya_first_tamil, tamil, v -> { tamil = !tamil; render(); });
        c.addView(MayaLook.secondary(this, s, getString(R.string.maya_first_languages_note)));
    }

    private void language(LinearLayout c, MayaLook.Style s, int label, boolean on, View.OnClickListener click) {
        c.addView(MayaLook.listCard(this, s, MayaLook.listRow(this, s, on ? "check" : "", getString(label),
                on ? getString(R.string.maya_first_selected) : "", false, click)));
    }

    private void brain(LinearLayout c, MayaLook.Style s) {
        title(c, s, R.string.maya_first_brain, R.string.maya_first_brain_sub);
        c.addView(MayaLook.card(this, s, MayaLook.text(this, s,
                getString(R.string.maya_first_privacy), 17, s.p.ink)));
    }

    private void download(LinearLayout c, MayaLook.Style s) {
        title(c, s, R.string.maya_first_download, R.string.maya_first_download_sub);
        Account a = Account.of("opencode");
        String status = SetupState.installed(this, "opencode")
                ? getString(R.string.maya_first_download_ready)
                : a.step == Account.Step.ERROR ? getString(R.string.maya_first_download_error)
                : a.busy() ? getString(R.string.maya_first_download_running)
                : MayaFirstRunLogic.mayDownload(wifi(), mobileData)
                ? getString(R.string.maya_first_download_starting)
                : getString(R.string.maya_first_download_waiting);
        LinearLayout card = MayaLook.card(this, s, MayaLook.text(this, s, status, 19, 700, s.p.ink));
        if (a.step == Account.Step.ERROR) {
            card.addView(MayaLook.secondary(this, s, getString(R.string.maya_first_download_error_sub)));
            card.addView(MayaLook.secondaryButton(this, s, getString(R.string.maya_first_retry), v -> {
                MayaFirstRunDownload.start(this, a, mobileData); render();
            }));
        } else if (a.busy() && a.detail != null && !a.detail.isEmpty()) {
            card.addView(MayaLook.secondary(this, s, a.detail));
        }
        c.addView(card);
    }

    private void access(LinearLayout c, MayaLook.Style s) {
        title(c, s, R.string.maya_first_access, R.string.maya_first_access_sub);
        c.addView(MayaLook.card(this, s,
                MayaLook.text(this, s, getString(R.string.maya_first_access_steps), 18, s.p.ink)));
        if (SetupState.accessibilityEnabled(this))
            c.addView(MayaLook.secondary(this, s, getString(R.string.maya_first_access_done)));
    }

    private void keep(LinearLayout c, MayaLook.Style s) {
        title(c, s, R.string.maya_first_keep, R.string.maya_first_keep_sub);
        c.addView(MayaLook.card(this, s,
                MayaLook.text(this, s, getString(R.string.maya_first_samsung), 18, s.p.ink),
                MayaLook.secondaryButton(this, s, getString(R.string.maya_first_battery_settings),
                        v -> startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)))));
    }

    private void style(LinearLayout c, MayaLook.Style s) {
        c.addView(MayaLook.field(this, s, MayaLook.heading(this, s,
                getString(R.string.maya_first_style), 29)));
        c.addView(MayaLook.sectionTitle(this, s, getString(R.string.maya_first_home_style)));
        for (String value : new String[]{"talk", "chat", "cards"}) {
            int label = "talk".equals(value) ? R.string.maya_first_talk
                    : "chat".equals(value) ? R.string.maya_first_chat : R.string.maya_first_cards;
            c.addView(MayaLook.listCard(this, s, MayaLook.listRow(this, s,
                    value.equals(homeStyle) ? "check" : "", getString(label),
                    value.equals(homeStyle) ? getString(R.string.maya_first_selected) : "", false,
                    v -> { homeStyle = value; MayaHomeLogic.writeStyle(prefs(), value); render(); })));
        }
        c.addView(MayaLook.sectionTitle(this, s, getString(R.string.maya_first_work_style)));
        c.addView(MayaLook.listCard(this, s, MayaLook.listRow(this, s, "check",
                getString(R.string.maya_first_autonomous), getString(R.string.maya_first_autonomous_sub), false, null)));
        c.addView(MayaLook.secondary(this, s, getString(R.string.maya_first_voice_later)));
        c.addView(MayaLook.secondary(this, s, getString(R.string.maya_first_stops)));
    }

    private void first(LinearLayout c, MayaLook.Style s) {
        LinearLayout head = MayaLook.row(this, 16);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(MayaLook.birdie(this, 92, MayaLook.POSE_HAPPY));
        LinearLayout words = MayaLook.column(this, 2);
        words.addView(MayaLook.heading(this, s, getString(R.string.maya_first_ready), 29));
        words.addView(MayaLook.text(this, s, getString(R.string.maya_first_try), 19, 500, s.p.ink));
        head.addView(words, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        c.addView(MayaLook.field(this, s, head));
        String[] icons = {"play", "chat", "alarm", "grid", "cart"};
        int[] tiles = {s.p.purpleBg, s.p.greenBg, s.p.goldBg, s.p.blueBg, s.p.orangeBg};
        int[] tints = {s.p.purple, s.p.green, s.p.ink, s.p.blue, s.p.orange};
        for (int i = 0; i < SUGGESTIONS.length; i++) {
            int suggestion = SUGGESTIONS[i];
            LinearLayout card = MayaLook.listCard(this, s, MayaLook.listRow(this, s, icons[i],
                    tiles[i], tints[i], getString(suggestion), null, false,
                    v -> { if (firstTask != null) firstTask.setText(suggestion); }));
            if (i == 0) card.setBackground(MayaLook.pill(this, s.p.goldBg, s.p.ink, 22));
            c.addView(card);
        }
    }

    private View actions(MayaLook.Style s) {
        switch (step) {
            case MayaFirstRunLogic.HELLO:
                return MayaLook.actions(this, s, MayaLook.mainButton(this, s,
                        getString(R.string.maya_first_continue), v -> {
                            String langs = MayaFirstRunLogic.languages(english, hindi, tamil);
                            Prefs.setVoiceLangs(this, langs);
                            Prefs.setVoiceLang(this, langs.split(",")[0]);
                            boolean signedIn = false, hasDefaultModel = false;
                            for (Account a : Account.ALL) {
                                signedIn |= SetupState.signedIn(this, a.agent);
                                hasDefaultModel |= !Prefs.agentDefault(this, a.agent).isEmpty();
                            }
                            if (MayaFirstRunLogic.useOpencodeDefaults(signedIn, hasDefaultModel,
                                    Prefs.agents(this), Prefs.backend(this))) {
                                Prefs.setAgents(this, "opencode");
                                Prefs.setBackend(this, "opencode");
                            }
                            go(MayaFirstRunLogic.BRAIN);
                        }));
            case MayaFirstRunLogic.BRAIN:
                boolean own = !Providers.all().isEmpty(); // a key of their own
                for (Account a : Account.ALL) own |= SetupState.signedIn(this, a.agent);
                View.OnClickListener free = v -> {
                    prefs().edit().putBoolean(MayaFirstRunDownload.STARTED_FREE_KEY, true).apply();
                    go(MayaFirstRunLogic.DOWNLOAD);
                };
                View.OnClickListener onlyFree = v -> { // (after a key was picked here: free again, the key stays saved)
                    if (!Prefs.onboarded(this) && Providers.of(Prefs.agentDefault(this, "opencode")) != null) {
                        Prefs.setAgentDefault(this, "opencode", "");
                        ChatHub.get(this).changed();
                    }
                    free.onClick(v);
                };
                String startFree = getString(R.string.maya_first_start_free);
                return MayaLook.actions(this, s,
                        own ? MayaLook.mainButton(this, s, getString(R.string.maya_first_carry_on),
                                v -> {
                                    if (!useOwnKey()) return;
                                    if (Linux.installed(this)) go(MayaFirstRunLogic.ACCESS);
                                    else free.onClick(v); // (a key needs the same download)
                                }) : null,
                        own ? MayaLook.secondaryButton(this, s, startFree, onlyFree)
                                : MayaLook.mainButton(this, s, startFree, onlyFree),
                        MayaLook.quietButton(this, s, getString(R.string.maya_first_own_account), v -> {
                            prefs().edit().putBoolean(MayaFirstRunDownload.STARTED_FREE_KEY, false).apply();
                            startActivity(new Intent(this, AddConnectionActivity.class)
                                    .putExtra(AddConnectionActivity.EXTRA_TAB, AddConnectionActivity.KEYS));
                        }));
            case MayaFirstRunLogic.DOWNLOAD:
                return MayaLook.actions(this, s,
                        MayaLook.mainButton(this, s, getString(R.string.maya_first_carry_on),
                                v -> go(MayaFirstRunLogic.ACCESS)),
                        mobileData || wifi() ? null : MayaLook.quietButton(this, s,
                                getString(R.string.maya_first_mobile_data), v -> {
                                    mobileData = true;
                                    prefs().edit().putBoolean(DATA_KEY, true).apply();
                                    maybeInstall(); render();
                                }));
            case MayaFirstRunLogic.ACCESS:
                return MayaLook.actions(this, s,
                        MayaLook.mainButton(this, s, SetupState.accessibilityEnabled(this)
                                ? getString(R.string.maya_first_continue)
                                : getString(R.string.maya_first_open_settings), v -> {
                            if (SetupState.accessibilityEnabled(this)) go(MayaFirstRunLogic.KEEP);
                            else { requestedAccess = true; startActivity(SetupState.screen(this, SetupState.A11Y)); }
                        }),
                        MayaLook.quietButton(this, s, getString(R.string.maya_first_grey), v -> {
                            AlertDialog dialog = MayaDialog.builder(this, s)
                                    .setTitle(R.string.maya_first_grey_title)
                                    .setMessage(R.string.maya_first_grey_steps)
                                    .setPositiveButton(R.string.maya_first_app_info, (d, which) ->
                                            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                    Uri.parse("package:" + getPackageName()))))
                                    .setNegativeButton(R.string.maya_first_back_switch, null)
                                    .create();
                            MayaDialog.show(dialog, s);
                        }));
            case MayaFirstRunLogic.KEEP:
                return MayaLook.actions(this, s,
                        MayaLook.mainButton(this, s, getString(R.string.maya_first_allow), v -> {
                            if (SetupState.batteryOk(this)) go(MayaFirstRunLogic.STYLE);
                            else { requestedBattery = true; startActivity(SetupState.screen(this, SetupState.BATTERY)); }
                        }),
                        MayaLook.secondaryButton(this, s, getString(R.string.maya_first_not_now),
                                v -> go(MayaFirstRunLogic.STYLE)));
            case MayaFirstRunLogic.STYLE:
                return MayaLook.actions(this, s, MayaLook.mainButton(this, s,
                        getString(R.string.maya_first_done), v -> {
                            // (the guide again on a phone already set up: what it does now stays)
                            if (!Prefs.onboarded(this) && !Prefs.autonomousChosen(this)) Prefs.setAutonomousDefault(this, true);
                            go(MayaFirstRunLogic.FIRST);
                        }));
            default:
                LinearLayout bar = MayaLook.actions(this, s);
                bar.addView(MayaLook.secondary(this, s, getString(R.string.maya_first_send_note)));
                LinearLayout composer = MayaLook.row(this, 4);
                composer.setGravity(Gravity.CENTER_VERTICAL);
                composer.setBackground(MayaLook.pill(this, s.p.card, s.p.line2, 30));
                composer.setPadding(MayaLook.dp(this, 18), MayaLook.dp(this, 4),
                        MayaLook.dp(this, 4), MayaLook.dp(this, 4));
                firstTask = MayaLook.bareInput(this, s, getString(R.string.maya_first_task_hint),
                        MayaFirstRunLogic.firstTaskText(firstWords, getString(SUGGESTIONS[0])), 3);
                CodexLive.watchPersonBox(firstTask);
                composer.addView(firstTask, new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                composer.addView(MayaLook.roundIconButton(this, s, "send", getString(R.string.maya_first_send),
                        48, s.p.gold, s.p.onGold, v -> {
                            CodexLive.stopSpeech();
                            openTask(firstTask.getText().toString());
                        }));
                bar.addView(composer);
                bar.addView(MayaLook.quietButton(this, s, getString(R.string.maya_first_skip),
                        v -> finishGuide()));
                return bar;
        }
    }

    /** A key added in the guide is what new chats use, as in Buddy's guide; false: its model is being picked first. */
    private boolean useOwnKey() {
        // already set up, or "Start free" was the last choice: nothing changes
        if (Prefs.onboarded(this) || prefs().getBoolean(MayaFirstRunDownload.STARTED_FREE_KEY, false)) return true;
        for (Account a : Account.ALL) { // (OpenCode is there after "Start free" too, so it doesn't count here)
            if ("opencode".equals(a.agent) || !SetupState.signedIn(this, a.agent)) continue;
            Prefs.setBackend(this, a.agent);
            return true;
        }
        if (Providers.of(Prefs.agentDefault(this, "opencode")) != null) return true;
        for (Providers.P p : Providers.forAgent("opencode")) {
            if (p.off) continue;
            String model = p.defaultModel();
            if (model == null || model.isEmpty()) {
                startActivity(new Intent(this, ConnectionActivity.class).putExtra("id", p.id));
                return false;
            }
            Prefs.setAgentDefault(this, "opencode", Providers.ref(p, model));
            Prefs.setBackend(this, "opencode");
            ChatHub.get(this).changed();
            return true;
        }
        return true;
    }

    private void openTask(String words) {
        String text = words.trim();
        Intent chat = text.isEmpty() ? null : MayaChats.homeDraft(this);
        switch (MayaFirstRunLogic.firstTaskAction(text.isEmpty(), chat != null)) {
            case IGNORE:
                return;
            case WAIT: {
                MayaLook.Style s = MayaLook.style(this);
                AlertDialog dialog = MayaDialog.builder(this, s)
                        .setTitle(R.string.maya_first_task_wait_title)
                        .setMessage(R.string.maya_first_task_waiting)
                        .setPositiveButton(R.string.maya_first_task_wait_setup, (d, which) ->
                                startActivity(new Intent(this, AddConnectionActivity.class)
                                        .putExtra(AddConnectionActivity.EXTRA_TAB, AddConnectionActivity.FREE)))
                        .setNegativeButton(R.string.maya_first_task_wait_later, null)
                        .create();
                MayaDialog.show(dialog, s);
                maybeInstall();
                return;
            }
            default:
                MayaChats.SendResult result = MayaChats.sendRequest(this, text);
                if (!result.accepted) {
                    Toast.makeText(this, result.error.isEmpty() ? getString(R.string.maya_home_send_error)
                            : result.error, Toast.LENGTH_LONG).show();
                    return;
                }
                Prefs.setOnboarded(this, true);
                startActivity(new Intent(this, MayaHomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        .putExtra(MayaHomeActivity.EXTRA_SENT, result.chatId));
                finish();
        }
    }

    private void finishGuide() {
        Prefs.setOnboarded(this, true);
        startActivity(new Intent(this, MayaHomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP));
        finish();
    }
}
