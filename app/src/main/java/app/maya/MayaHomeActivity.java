package app.maya;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** Main, with a shared composer across the Talk, Chat and Task cards styles. */
public final class MayaHomeActivity extends Screen implements Account.Listener {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int[] CARD_LABELS = {
            R.string.maya_home_message, R.string.maya_home_call, R.string.maya_home_music,
            R.string.maya_home_find_photo, R.string.maya_home_reminder, R.string.maya_home_shop
    };
    private static final int[] CARD_PROMPTS = {
            R.string.maya_home_prompt_message, R.string.maya_home_prompt_call, R.string.maya_home_prompt_music,
            R.string.maya_home_prompt_photo, R.string.maya_home_prompt_reminder, R.string.maya_home_prompt_shop
    };
    private static final String[] CARD_ICONS = {"chat", "phone", "play", "photo", "alarm", "cart"};

    private MayaHomeLogic.Style homeStyle;
    private MayaLook.Style look;
    private MayaHomeLogic.Availability availability;
    private LinearLayout body;
    private EditText input;
    private View send;
    private View composerMic;
    private FrameLayout heroMic;
    private TextView micLabel;
    private TextView unavailableMic;
    private TextView voiceFeedback;
    private View tabs;
    private AlertDialog openSheet;
    private String chatId;
    private boolean changingDraft;
    private boolean freshChat;
    /** The chat a request was just sent to (first run), so Home shows what comes of it. */
    static final String EXTRA_SENT = "maya_sent";
    /** The box's words, should Android close Maya in front; and what was left unsent (see {@link UnsentText}). */
    private static final String DRAFT = "maya_home", UNSENT = "unsent", UNSENT_SPOKEN = "unsent_spoken";
    private final UnsentText text = new UnsentText();
    private UnsentLine unsentLine;
    private View voiceStop;
    /** The microphone was tapped here; then: its listening is on. */
    private boolean armed, listening;
    /** Why spoken words were not sent, under the box till the next try or send. */
    private String voiceNote = "";
    private String lastSentId;
    /** What came of the last request sent here, for the styles that don't show the chat itself. */
    private MayaChats.Message answer;
    private TapToTalk.Snapshot speech;
    private boolean observing;
    private boolean resumed;
    private String viewingId;
    private boolean refreshQueued;
    private List<Object> scene;
    private ConnectivityManager network;
    private ConnectivityManager.NetworkCallback networkCallback;

    private final MayaChats.Listener chatsListener = this::scheduleRefresh;
    private final TapToTalk.Listener voiceListener = this::onVoiceChanged;
    private final Runnable refreshLater = () -> {
        refreshQueued = false;
        refresh();
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        TapToTalk.owner(this);
        if (state != null) {
            chatId = state.getString("chat");
            lastSentId = state.getString("last_sent");
            freshChat = state.getBoolean("fresh");
            text.kind = UnsentText.Kind.values()[state.getInt("kind", 0)];
        }
        homeStyle = readStyle();
        SharedPreferences kept = getSharedPreferences(DRAFT, MODE_PRIVATE);
        text.unsent = kept.getString(UNSENT, "");
        text.unsentSpoken = kept.getBoolean(UNSENT_SPOKEN, false);
        // Home opens empty: words kept from before (an older version's too) wait on the Unsent line
        if (state == null) {
            text.left(kept.getString(DRAFT, ""));
            kept.edit().remove(DRAFT).remove("maya_home_target").putString(UNSENT, text.unsent)
                    .putBoolean(UNSENT_SPOKEN, text.unsentSpoken).apply();
        }
        if (state == null && homeStyle == MayaHomeLogic.Style.CHAT) chooseCurrentChat();
        build(state == null ? "" : state.getString("draft", ""));
        switch (MayaFirstRunLogic.firstRunGate(Prefs.onboarded(this), new SetupState(this).count())) {
            case MARK_ONBOARDED:
                Prefs.setOnboarded(this, true);
                break;
            case OPEN:
                open(OnboardingActivity.class);
                break;
            default:
                break;
        }
        if (state == null && Prefs.onboarded(this)) handleIntent(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (Prefs.onboarded(this)) handleIntent(intent);
    }

    private void handleIntent(Intent intent) {
        String sent = intent == null ? null : intent.getStringExtra(EXTRA_SENT);
        if (sent != null) {
            lastSentId = sent;
            if (draft().isEmpty()) { // (else the chat those words are for stays shown)
                chatId = sent;
                freshChat = false;
            }
        }
        if (intent == null) return;
        if (intent.getBooleanExtra("update", false)) Updates.showSheet(this);
        if (intent.getBooleanExtra("newChat", false)) {
            freshChat = true;
            chatId = null;
            refresh();
            input.post(this::focusInput);
        }
        if (intent.getBooleanExtra("askMic", false) && !Voice.micAllowed(this)) Voice.askMic(this, 3);
        MainActivity.reopenLeftChat(this, intent);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        MayaLook.Style currentLook = MayaLook.style(this);
        if (readStyle() != homeStyle) changeStyle(readStyle());
        else if (lookChanged(currentLook)) build(draft());
        if (speech != null && MayaHomeLogic.shouldResetSettingsAction(
                Voice.micAllowed(this), speech.action == TapToTalk.Action.OPEN_APP_SETTINGS)) {
            speech = null;
            renderVoice();
        }
        Prefs.setLeftChat(this, null);
        AssistActivity.syncButtons(this);
        Account.addListener(this);
        Account.of(Prefs.backend(this)).refreshIfStale(this);
        refresh();
        maybeResumeInstall();
        syncViewing();
        if (Prefs.onboarded(this) && !(getIntent().getBooleanExtra("askMic", false) && !Voice.micAllowed(this))) {
            body.post(() -> {
                if (hasWindowFocus() && !isFinishing()) NotifyPrompt.askIfNeeded(this, NotifyPrompt.Trigger.DEFERRED_HOME);
            });
        }
    }

    private void maybeResumeInstall() {
        MayaFirstRunDownload.maybeResume(this, getSharedPreferences(MayaFirstRunDownload.PREFS, MODE_PRIVATE)
                .getBoolean(MayaFirstRunDownload.MOBILE_DATA_KEY, false));
    }

    /** Marks the chat shown in Chat style as viewed while Home is resumed, and clears it when hidden or changed. */
    private void syncViewing() {
        String want = MayaHomeLogic.viewedChat(homeStyle, chatId, resumed);
        if (Objects.equals(want, viewingId)) return;
        if (viewingId != null) MayaChats.setViewing(this, viewingId, false);
        viewingId = want;
        if (viewingId != null) MayaChats.setViewing(this, viewingId, true);
    }

    private boolean lookChanged(MayaLook.Style next) {
        return look == null || look.dark != next.dark
                || !Objects.equals(look.colour, next.colour)
                || !Objects.equals(look.textSize, next.textSize);
    }

    @Override protected void onStart() {
        super.onStart();
        observing = true;
        MayaChats.addListener(this, chatsListener);
        TapToTalk.addListener(voiceListener);
        network = getSystemService(ConnectivityManager.class);
        if (network != null) {
            networkCallback = new ConnectivityManager.NetworkCallback() {
                @Override public void onCapabilitiesChanged(Network n, NetworkCapabilities caps) { changed(); }
                @Override public void onLost(Network n) { changed(); }
                private void changed() {
                    runOnUiThread(() -> {
                        maybeResumeInstall();
                        scheduleRefresh();
                    });
                }
            };
            try {
                network.registerDefaultNetworkCallback(networkCallback);
            } catch (RuntimeException ignored) {
                networkCallback = null;
            }
        }
    }

    @Override protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (!CodexLive.on() && !LeaveSpeech.mayaOwnLeave()) CodexLive.stopSpeech();
    }

    @Override protected void onPause() {
        if (!CodexLive.on() && LeaveSpeech.ownerBackOut(isFinishing(), isTaskRoot(), isChangingConfigurations())) {
            CodexLive.stopSpeech();
        }
        keepDraft();
        resumed = false;
        syncViewing();
        Account.removeListener(this);
        super.onPause();
    }

    @Override protected void onStop() {
        observing = false;
        resumed = false;
        syncViewing();
        if (networkCallback != null && network != null) {
            try {
                network.unregisterNetworkCallback(networkCallback);
            } catch (RuntimeException ignored) { }
            networkCallback = null;
        }
        MayaChats.removeListener(this, chatsListener);
        TapToTalk.removeListener(voiceListener);
        body.removeCallbacks(refreshLater);
        refreshQueued = false;
        // Left for another app or screen (not turning, not the screen going off): the box empties
        PowerManager power = getSystemService(PowerManager.class);
        if (UnsentText.leaves(isChangingConfigurations(), power == null || power.isInteractive())) {
            armed = listening = false;
            voiceNote = "";
            replaceDraft(text.left(draft()));
            keepDraft();
            showUnsent();
            renderVoice();
        }
        super.onStop();
    }

    @Override public void onAccountChanged() { runOnUiThread(this::scheduleRefresh); }

    private void keepDraft() {
        String box = text.keep(draft());
        SharedPreferences.Editor kept = getSharedPreferences(DRAFT, MODE_PRIVATE).edit();
        if (box.isEmpty()) kept.remove(DRAFT);
        else kept.putString(DRAFT, box);
        kept.putString(UNSENT, text.unsent).putBoolean(UNSENT_SPOKEN, text.unsentSpoken).apply();
    }

    private void showUnsent() {
        if (unsentLine != null) unsentLine.show(listening ? "" : text.unsent);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("draft", draft());
        state.putInt("kind", text.kind.ordinal());
        state.putString("chat", chatId);
        state.putBoolean("fresh", freshChat);
        state.putString("last_sent", lastSentId);
    }

    @Override protected void onDestroy() {
        dismissSheet();
        super.onDestroy();
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == TapToTalk.MIC_REQUEST_CODE) {
            boolean granted = false;
            if (permissions != null && results != null) {
                int len = Math.min(permissions.length, results.length);
                for (int i = 0; i < len; i++) {
                    if (android.Manifest.permission.RECORD_AUDIO.equals(permissions[i])) {
                        granted = results[i] == PackageManager.PERMISSION_GRANTED;
                        break;
                    }
                }
            }
            TapToTalk.onMicPermissionResult(this, granted);
        }
    }

    private MayaHomeLogic.Style readStyle() {
        return MayaHomeLogic.readStyle(getSharedPreferences("maya", MODE_PRIVATE));
    }

    private void chooseCurrentChat() {
        if (chatId != null || freshChat) return;
        MayaChats.ChatSummary current = MayaChats.chat(this, MayaChats.currentChatId(this));
        if (current == null || current.messageCount == 0 || current.isPrivate || current.archived) return;
        // The public main chat list excludes helpers and members of teams.
        for (MayaChats.ChatSummary chat : MayaChats.chats(this)) {
            if (current.id.equals(chat.id)) {
                chatId = chat.id;
                return;
            }
        }
    }

    private void changeStyle(MayaHomeLogic.Style style) {
        if (style == homeStyle) return;
        String draft = draft();
        body.removeCallbacks(refreshLater);
        refreshQueued = false;
        homeStyle = style;
        if (MayaHomeLogic.shouldChooseCurrentChat(style, draft)) chooseCurrentChat();
        build(draft);
    }

    private void build(String draft) {
        look = MayaLook.style(this);
        MayaLook.apply(this);
        scene = null;
        body = MayaLook.column(this, 0);
        LinearLayout actions = MayaLook.column(this, 0);
        actions.addView(composer(draft), new LinearLayout.LayoutParams(MATCH, WRAP));
        tabs = MayaLook.tabBar(this, look, MayaLook.TAB_HOME, tab -> {
            if (MayaLook.TAB_ACTIVITY.equals(tab)) open(MayaActivityActivity.class);
            else if (MayaLook.TAB_YOU.equals(tab)) open(MayaYouActivity.class);
            else if (body.getParent() instanceof ScrollView) ((ScrollView) body.getParent()).smoothScrollTo(0, 0);
        });
        actions.addView(tabs, new LinearLayout.LayoutParams(MATCH, WRAP));
        View root = MayaLook.screen(this, look, body, actions);
        root.setFocusableInTouchMode(true);
        root.setDefaultFocusHighlightEnabled(false); // no pale focus tint on the root after coming back to Home
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            tabs.setVisibility(insets.isVisible(WindowInsets.Type.ime()) ? View.GONE : View.VISIBLE);
            return view.onApplyWindowInsets(insets);
        });
        setContentView(root);
        root.requestFocus();
        refresh();
        renderVoice();
    }

    private View composer(String draft) {
        LinearLayout area = MayaLook.column(this, 6);
        area.setPadding(dp(16), dp(6), dp(16), dp(8));
        voiceFeedback = MayaLook.secondary(this, look, "");
        voiceFeedback.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        voiceFeedback.setVisibility(View.GONE);
        area.addView(voiceFeedback);
        voiceStop = MayaLook.secondaryButton(this, look, getString(R.string.maya_home_voice_stop), v -> tapVoice());
        voiceStop.setVisibility(View.GONE);
        area.addView(voiceStop);
        unsentLine = new UnsentLine(this, look.p.ink, look.p.blue, () -> {
            stopSpeaking();
            replaceDraft(text.resume(draft()));
            keepDraft();
            showUnsent();
            focusInput();
        }, () -> {
            text.clear();
            keepDraft();
            showUnsent();
        });
        area.addView(unsentLine);
        showUnsent();
        LinearLayout row = MayaLook.row(this, 4);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(icon("plus", R.string.maya_home_add_label, look.p.ink, this::showAdd));
        input = MayaLook.input(this, look, getString(R.string.maya_home_type), draft, 3);
        input.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) CodexLive.stopSpeech();
            return false;
        });
        row.addView(input, new LinearLayout.LayoutParams(0, WRAP, 1f));
        composerMic = icon("mic", R.string.maya_home_speak, look.p.blue, this::tapVoice);
        if (homeStyle == MayaHomeLogic.Style.CHAT) row.addView(composerMic);
        send = Ui.protect(icon("send", R.string.maya_home_send, look.p.ink, this::sendDraft));
        row.addView(send);
        area.addView(row);
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable text) {
                if (!changingDraft) {
                    CodexLive.stopSpeech(); // the person's own typing (not Maya's restored draft)
                    MayaHomeActivity.this.text.kind = UnsentText.Kind.TYPED;
                    if (listening) stopSpeaking(); // typing ends the listening; nothing is sent
                }
                updateSend();
            }
        });
        return area;
    }

    private void scheduleRefresh() {
        if (!observing || refreshQueued) return;
        refreshQueued = true;
        body.postDelayed(refreshLater, 180);
    }

    private void refresh() {
        if (body == null || isFinishing() || isDestroyed()) return;
        MayaChats.Status status = MayaChats.status(this);
        MayaChats.TaskInfo task = MayaChats.runningTaskInfo(this);
        if (task != null && task.isPrivate) task = null;
        if (homeStyle == MayaHomeLogic.Style.CHAT && chatId != null) {
            MayaChats.ChatSummary chat = MayaChats.chat(this, chatId);
            if (chat == null || chat.isPrivate || chat.archived) chatId = null;
        }
        syncViewing();
        String target = shownChat();
        String failureChat = homeStyle == MayaHomeLogic.Style.CHAT ? chatId : lastSentId;
        availability = MayaHomeLogic.availability(FreeModels.hasInternet(this),
                MayaChats.homeCanSendOffline(this, target), status.agentReady, status.serviceOn,
                MayaChats.homeFreeBusy(this, failureChat));
        input.setHint(target != null ? R.string.maya_home_anything_else
                : homeStyle == MayaHomeLogic.Style.CHAT ? R.string.maya_home_message_maya : R.string.maya_home_type);
        updateSend();
        // Maya's access comes on by itself a moment after Android starts Maya (an update, a restart): seen at once
        if (availability == MayaHomeLogic.Availability.NO_ACCESS && observing && !refreshQueued) {
            refreshQueued = true;
            body.postDelayed(refreshLater, 1000);
        }

        List<MayaChats.Message> messages = homeStyle == MayaHomeLogic.Style.CHAT && chatId != null
                ? MayaChats.transcript(this, chatId) : Collections.emptyList();
        List<Object> newScene = new ArrayList<>();
        newScene.add(availability);
        newScene.add(status.waitingCardCount);
        if (task != null) Collections.addAll(newScene, task.chatId, task.title, task.state,
                task.currentStep, task.paused, task.pauseKind, task.waitingCardCount);
        answer = answer(task);
        if (answer != null) Collections.addAll(newScene, lastSentId, answer.kind, answer.text);
        int first = Math.max(0, messages.size() - 24);
        for (MayaChats.Message m : messages.subList(first, messages.size())) {
            if (showMessage(m)) Collections.addAll(newScene, m.kind, m.text, m.attachmentCount);
        }
        if (Objects.equals(scene, newScene)) return;
        scene = newScene;
        body.removeAllViews();
        heroMic = null;
        micLabel = null;
        unavailableMic = null;
        switch (homeStyle) {
            case TALK: talk(task, status.waitingCardCount); break;
            case CHAT: chat(task, status.waitingCardCount, messages.subList(first, messages.size())); break;
            case CARDS: cards(task, status.waitingCardCount); break;
        }
        renderVoice();
    }

    private void talk(MayaChats.TaskInfo task, int waiting) {
        LinearLayout hero = MayaLook.column(this, 8);
        hero.setGravity(Gravity.CENTER_HORIZONTAL);
        hero.addView(center(MayaLook.heading(this, look, getString(task != null
                ? R.string.maya_home_anything_else : R.string.maya_home_ask), 32)));
        if (availability == MayaHomeLogic.Availability.READY) {
            int size = task == null ? 228 : 170;
            if (MayaLook.effectiveScale(this, look) >= 1.6f) size = Math.min(size, 172);
            heroMic = MayaLook.microphoneButton(this, look, size, getString(R.string.maya_home_speak), v -> tapVoice());
            hero.addView(heroMic);
            micLabel = center(MayaLook.text(this, look, getString(R.string.maya_home_speak), 20, 700, look.p.onField));
            hero.addView(micLabel);
        } else {
            hero.addView(MayaLook.birdie(this, 148, MayaLook.POSE_SLEEP));
            // A local recognizer can still help someone prepare their draft during an outage.
            unavailableMic = MayaLook.fieldButton(this, look, getString(R.string.maya_home_speak), v -> tapVoice());
            hero.addView(unavailableMic);
        }
        body.addView(MayaLook.field(this, look, header(greeting(), true), notice(), runningCard(task),
                waitingButton(task, waiting), answerCard(), hero));
        LinearLayout suggestions = insetColumn();
        if (availability == MayaHomeLogic.Availability.READY) {
            suggestions.addView(MayaLook.secondary(this, look, getString(R.string.maya_home_try)));
            suggestions.addView(suggestion("play", R.string.maya_home_try_music));
            if (task == null) {
                suggestions.addView(suggestion("photo", R.string.maya_home_try_photo));
                suggestions.addView(suggestion("alarm", R.string.maya_home_try_alarm));
            }
        }
        body.addView(suggestions);
    }

    private void chat(MayaChats.TaskInfo task, int waiting, List<MayaChats.Message> messages) {
        body.addView(MayaLook.field(this, look, header(R.string.maya_home_chat_hi, true)));
        LinearLayout content = insetColumn();
        addIfPresent(content, notice());
        addIfPresent(content, runningCard(task));
        addIfPresent(content, waitingButton(task, waiting));
        if (messages.isEmpty()) content.addView(MayaLook.secondary(this, look, getString(R.string.maya_home_chat_empty)));
        for (MayaChats.Message m : messages) {
            if (!showMessage(m)) continue;
            boolean user = m.kind == MayaChats.EntryKind.USER;
            LinearLayout bubble = MayaLook.card(this, look, 4);
            if (user) bubble.setBackground(pill(look.p.goldBg, 0, 20));
            bubble.addView(MayaLook.text(this, look, getString(user ? R.string.maya_home_you : R.string.maya_home_maya),
                    14, 700, look.p.sub));
            if (!m.text.trim().isEmpty()) bubble.addView(MayaLook.text(this, look, m.text, 17, look.p.ink));
            if (m.attachmentCount > 0) bubble.addView(MayaLook.secondary(this, look, getString(R.string.maya_home_attachments)));
            LinearLayout.LayoutParams placement = new LinearLayout.LayoutParams(WRAP, WRAP);
            placement.gravity = user ? Gravity.END : Gravity.START;
            content.addView(bubble, placement);
        }
        if (chatId != null) {
            String shown = chatId;
            content.addView(MayaLook.secondaryButton(this, look, getString(R.string.maya_home_open_chat), v -> openChat(shown)));
        }
        content.addView(MayaLook.quietButton(this, look, getString(R.string.maya_home_all_chats),
                v -> open(MayaChatListActivity.class)));
        body.addView(content);
    }

    private static boolean showMessage(MayaChats.Message m) {
        return (m.kind == MayaChats.EntryKind.USER || m.kind == MayaChats.EntryKind.MAYA)
                && (!m.text.trim().isEmpty() || m.attachmentCount > 0);
    }

    private void cards(MayaChats.TaskInfo task, int waiting) {
        LinearLayout content = insetColumn();
        content.addView(header(R.string.maya_home_need, false));
        addIfPresent(content, notice());
        addIfPresent(content, runningCard(task));
        addIfPresent(content, answerCard());
        addIfPresent(content, waitingButton(task, waiting));
        // Matches kit.py kind(): msg/call green, play purple, photo teal, alarm gold/ink, shop orange.
        int[] backgrounds = {look.p.greenBg, look.p.greenBg, look.p.purpleBg,
                look.p.tealBg, look.p.goldBg, look.p.orangeBg};
        int[] foregrounds = {look.p.green, look.p.green, look.p.purple,
                look.p.teal, look.p.ink, look.p.orange};
        int columns = MayaHomeLogic.cardColumns(MayaLook.effectiveScale(this, look),
                getResources().getConfiguration().screenWidthDp);
        for (int i = 0; i < CARD_LABELS.length; i += columns) {
            LinearLayout row = MayaLook.row(this, 12);
            for (int j = i; j < i + columns; j++) {
                final int prompt = CARD_PROMPTS[j];
                View card = taskTile(CARD_ICONS[j], CARD_LABELS[j], backgrounds[j], foregrounds[j], () -> fill(prompt));
                row.addView(card, new LinearLayout.LayoutParams(0, MATCH, 1f));
            }
            content.addView(row, new LinearLayout.LayoutParams(MATCH, WRAP));
        }
        content.addView(MayaLook.card(this, look, MayaLook.listRow(this, look, "mic", look.p.micBg, look.p.micFg,
                getString(R.string.maya_home_other_app), getString(R.string.maya_home_other_app_sub), false, v -> tapVoice())));
        body.addView(content);
    }

    private View taskTile(String icon, int title, int background, int foreground, Runnable action) {
        LinearLayout tile = MayaLook.column(this, 8);
        tile.setBackground(pill(background, 0, 24));
        tile.setPadding(dp(16), dp(14), dp(16), dp(14));
        tile.setMinimumHeight(dp(100));
        tile.addView(MayaLook.iconView(this, icon, 32, foreground), new LinearLayout.LayoutParams(dp(32), dp(32)));
        tile.addView(MayaLook.text(this, look, getString(title), 21, 700, foreground));
        tile.setOnClickListener(v -> action.run());
        return tile;
    }

    private View header(int title, boolean field) {
        LinearLayout row = MayaLook.row(this, 8);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int color = field ? look.p.onField : look.p.ink;
        if (homeStyle == MayaHomeLogic.Style.CHAT) row.addView(MayaLook.birdie(this, 52, MayaLook.POSE_HELLO));
        TextView name = MayaLook.text(this, look, getString(title), field ? 23 : 28, 700, color);
        name.setAccessibilityHeading(true);
        row.addView(name, new LinearLayout.LayoutParams(0, WRAP, 1f));
        row.addView(icon("grid", R.string.maya_home_change_style, color, this::showStyles));
        return row;
    }

    private int greeting() {
        switch (MayaHomeLogic.greeting(Calendar.getInstance().get(Calendar.HOUR_OF_DAY))) {
            case MORNING: return R.string.maya_home_morning;
            case AFTERNOON: return R.string.maya_home_afternoon;
            default: return R.string.maya_home_evening;
        }
    }

    private View suggestion(String icon, int text) {
        return MayaLook.secondaryButton(this, look, getString(text), icon, v -> fill(text));
    }

    private View notice() {
        int title;
        int subtitle;
        int action;
        Runnable click;
        switch (availability) {
            case OFFLINE:
                title = R.string.maya_home_offline;
                subtitle = R.string.maya_home_offline_sub;
                action = R.string.maya_failed_try_again;
                click = this::retryNetwork;
                break;
            case FREE_BUSY:
                title = R.string.maya_home_busy;
                subtitle = R.string.maya_home_busy_sub;
                action = R.string.maya_home_choices;
                click = () -> open(MayaFreeBusyActivity.class);
                break;
            case NO_BRAIN:
                title = R.string.maya_home_no_brain;
                subtitle = R.string.maya_home_no_brain_sub;
                action = R.string.maya_home_brain_setup;
                click = () -> open(MayaBrainActivity.class);
                break;
            case NO_ACCESS:
                title = R.string.maya_home_no_access;
                subtitle = R.string.maya_home_no_access_sub;
                action = R.string.maya_home_access_setup;
                click = () -> startActivity(SetupState.screen(this, SetupState.A11Y));
                break;
            default: return null;
        }
        LinearLayout notice = MayaLook.card(this, look,
                MayaLook.heading(this, look, getString(title), 21),
                MayaLook.secondary(this, look, getString(subtitle)),
                MayaLook.mainButton(this, look, getString(action), v -> click.run()));
        notice.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        return notice;
    }

    private void retryNetwork() {
        refresh();
        if (availability != MayaHomeLogic.Availability.OFFLINE) return;
        try {
            startActivity(new Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY));
        } catch (ActivityNotFoundException e) {
            startActivity(new Intent(Settings.ACTION_WIRELESS_SETTINGS));
        }
    }

    private View runningCard(MayaChats.TaskInfo task) {
        if (task == null) return null;
        String id = task.chatId;
        String step = task.currentStep;
        if (task.paused) step = getString(R.string.maya_home_paused);
        if (task.waitingCardCount > 0) step = getString(R.string.maya_task_waiting_banner_title);
        if (step.isEmpty()) step = getString(R.string.maya_home_working);
        LinearLayout title = MayaLook.row(this, 10);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.addView(MayaLook.birdie(this, 52, MayaLook.POSE_WORK));
        LinearLayout words = MayaLook.column(this, 2);
        words.addView(MayaLook.heading(this, look, task.title, 19));
        words.addView(MayaLook.secondary(this, look, step));
        title.addView(words, new LinearLayout.LayoutParams(0, WRAP, 1f));
        LinearLayout controls = compact() ? MayaLook.column(this, 6) : MayaLook.row(this, 6);
        if (task.pauseKind != MayaChats.PauseKind.OTHER) {
            boolean resume = task.pauseKind == MayaChats.PauseKind.OWN;
            addControl(controls, Ui.protect(MayaLook.secondaryButton(this, look,
                    getString(resume ? R.string.maya_task_resume : R.string.maya_task_pause), v -> {
                        MayaChats.TaskInfo live = MayaChats.task(this, id);
                        boolean ok = live != null && live.running
                                && (resume ? MayaChats.resume(this) : MayaChats.pause(this));
                        if (!ok) toast(resume ? R.string.maya_task_resume_refused : R.string.maya_home_pause_refused);
                        refresh();
                    })));
        }
        addControl(controls, MayaLook.secondaryButton(this, look, getString(R.string.maya_home_open_task), v ->
                startActivity(new Intent(this, MayaTaskActivity.class).putExtra(MayaTaskActivity.EXTRA_CHAT_ID, id))));
        addControl(controls, Ui.protect(MayaLook.dangerButton(this, look, getString(R.string.maya_task_stop), v -> {
            CodexLive.stopSpeech();
            if (!MayaChats.stop(this, id)) toast(R.string.maya_task_stop_refused);
            refresh();
        })));
        return MayaLook.card(this, look, title, controls);
    }

    private MayaChats.Message answer(MayaChats.TaskInfo task) {
        if (homeStyle == MayaHomeLogic.Style.CHAT || lastSentId == null) return null;
        if (task != null && task.chatId.equals(lastSentId)) return null; // its card shows the step it is at
        MayaChats.ChatSummary chat = MayaChats.chat(this, lastSentId);
        if (chat == null || chat.isPrivate) return null;
        List<MayaChats.Message> all = MayaChats.transcript(this, lastSentId);
        List<MayaChats.EntryKind> kinds = new ArrayList<>();
        List<String> texts = new ArrayList<>();
        for (MayaChats.Message m : all) {
            kinds.add(m.kind);
            texts.add(m.isThought ? "" : m.text);
        }
        int at = MayaHomeLogic.answerIndex(kinds, texts, chat.running);
        return at < 0 ? null : all.get(at);
    }

    private View answerCard() {
        if (answer == null) return null;
        String id = lastSentId;
        String plain = MayaHomeLogic.plainAnswer(answer.text);
        TextView words = MayaLook.text(this, look, plain.isEmpty() ? answer.text : plain, 17, look.p.ink);
        words.setMaxLines(8);
        words.setEllipsize(android.text.TextUtils.TruncateAt.END);
        words.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        LinearLayout controls = compact() ? MayaLook.column(this, 6) : MayaLook.row(this, 6);
        addControl(controls, MayaLook.secondaryButton(this, look, getString(R.string.maya_home_open_chat), v -> openChat(id)));
        addControl(controls, MayaLook.quietButton(this, look, getString(R.string.maya_home_close), v -> {
            lastSentId = null;
            refresh();
        }));
        return MayaLook.card(this, look, MayaLook.text(this, look, getString(R.string.maya_home_maya), 14, 700, look.p.sub),
                words, controls);
    }

    private View waitingButton(MayaChats.TaskInfo task, int waiting) {
        if (!MayaHomeLogic.showWaitingRow(waiting, task == null ? 0 : task.waitingCardCount)) return null;
        return MayaLook.secondaryButton(this, look,
                getString(R.string.maya_home_waiting), v -> open(MayaActivityActivity.class));
    }

    private void showStyles() {
        AlertDialog dialog = newSheet();
        LinearLayout content = sheetContent(R.string.maya_home_change_style, dialog);
        MayaHomeLogic.Style[] styles = MayaHomeLogic.Style.values();
        for (int i = 0; i < styles.length; i++) {
            MayaHomeLogic.Style style = styles[i];
            View row = MayaLook.listRow(this, look, style == homeStyle ? "check" : "", getString(style.label),
                    style == homeStyle ? getString(R.string.maya_first_selected) : null, false, v -> {
                        MayaHomeLogic.writeStyle(getSharedPreferences("maya", MODE_PRIVATE), style.key);
                        dialog.dismiss();
                        changeStyle(style);
                    });
            row.setSelected(style == homeStyle);
            MayaLook.applyRadioChoice(row, style == homeStyle, i, 0);
            content.addView(row);
        }
        content.addView(MayaLook.divider(this, look));
        content.addView(MayaLook.listRow(this, look, "chat", getString(R.string.maya_home_all_chats),
                getString(R.string.maya_all_chats_sub), true, v -> {
                    dialog.dismiss();
                    open(MayaChatListActivity.class);
                }));
        showSheet(dialog, content);
    }

    private void showAdd() {
        AlertDialog dialog = newSheet();
        LinearLayout content = sheetContent(R.string.maya_home_add, dialog);
        String[] icons = {"camera", "photo", "file", "screen"};
        int[] labels = {R.string.maya_home_camera, R.string.maya_home_photo,
                R.string.maya_home_file, R.string.maya_home_screen};
        int columns = MayaHomeLogic.addColumns(MayaLook.effectiveScale(this, look),
                getResources().getConfiguration().screenWidthDp);
        for (int i = 0; i < labels.length; i += columns) {
            LinearLayout row = MayaLook.row(this, 6);
            for (int j = i; j < i + columns; j++) {
                final int option = j;
                LinearLayout tile = MayaLook.column(this, 5);
                tile.setGravity(Gravity.CENTER_HORIZONTAL);
                tile.setPadding(0, dp(6), 0, dp(6));
                tile.addView(MayaLook.iconTile(this, icons[j], 52, look.p.blueBg, look.p.blue));
                tile.addView(center(MayaLook.text(this, look, getString(labels[j]), 16, look.p.ink)));
                tile.setOnClickListener(v -> {
                    dialog.dismiss();
                    if (option == 3) fill(R.string.maya_home_prompt_screen);
                    else openDraftPicker(option, false);
                });
                row.addView(tile, new LinearLayout.LayoutParams(0, MATCH, 1f));
            }
            content.addView(row, new LinearLayout.LayoutParams(MATCH, WRAP));
        }
        content.addView(MayaLook.divider(this, look));
        addOption(content, dialog, "globe", R.string.maya_home_web, 0, () -> fill(R.string.maya_home_prompt_web));
        addOption(content, dialog, "hand", R.string.maya_home_do_screen, R.string.maya_home_do_screen_sub,
                () -> fill(R.string.maya_home_prompt_do_screen));
        if (MayaSettings.advanced(this)) addOption(content, dialog, "team", R.string.maya_home_team,
                R.string.maya_home_team_sub, () -> openDraftPicker(-1, true));
        addOption(content, dialog, "grid", R.string.maya_home_more_tools, 0, () -> open(MayaPhoneToolsActivity.class));
        showSheet(dialog, content);
    }

    private void addOption(LinearLayout content, AlertDialog dialog, String icon, int label, int detail, Runnable click) {
        content.addView(MayaLook.listRow(this, look, icon, getString(label), detail == 0 ? null : getString(detail),
                true, v -> { dialog.dismiss(); click.run(); }));
    }

    private AlertDialog newSheet() {
        dismissSheet();
        return MayaDialog.builder(this, look).create();
    }

    private LinearLayout sheetContent(int title, AlertDialog dialog) {
        LinearLayout content = insetColumn();
        content.setPadding(dp(20), dp(18), dp(20), dp(20));
        LinearLayout header = MayaLook.row(this, 8);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(MayaLook.heading(this, look, getString(title), 26),
                new LinearLayout.LayoutParams(0, WRAP, 1f));
        header.addView(icon("x", R.string.maya_home_close, look.p.ink, dialog::dismiss));
        content.addView(header, new LinearLayout.LayoutParams(MATCH, WRAP));
        return content;
    }

    private void showSheet(AlertDialog dialog, LinearLayout content) {
        int maxH = MayaHomeLogic.sheetMaxHeightPx(getResources().getDisplayMetrics().heightPixels);
        ScrollView scroll = new ScrollView(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int capped = maxH > 0 ? MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST) : heightSpec;
                super.onMeasure(widthSpec, capped);
            }
        };
        scroll.setClipToPadding(false);
        scroll.addView(content, new ScrollView.LayoutParams(MATCH, WRAP));
        dialog.setView(scroll, 0, 0, 0, 0);
        dialog.setOnShowListener(d -> styleSheetWindow(dialog));
        dialog.setOnDismissListener(d -> {
            if (openSheet == dialog) openSheet = null;
        });
        openSheet = dialog;
        dialog.show();
        styleSheetWindow(dialog);
    }

    private void styleSheetWindow(AlertDialog dialog) {
        Window window = dialog.getWindow();
        if (window == null) return;
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setColor(look.p.card);
        float r = dp(28);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        window.setBackgroundDrawable(bg);
        window.setGravity(Gravity.BOTTOM);
        window.setLayout(MATCH, WRAP);
        window.setDimAmount(0.45f);
    }

    private void dismissSheet() {
        if (openSheet != null) {
            AlertDialog d = openSheet;
            openSheet = null;
            if (d.isShowing()) d.dismiss();
        }
    }

    /** The chat a request goes to: the one Chat style shows; else each starts a new chat. */
    private String shownChat() {
        return homeStyle == MayaHomeLogic.Style.CHAT ? chatId : null;
    }

    private void openDraftPicker(int option, boolean team) {
        stopSpeaking();
        String target = MayaHomeLogic.attachmentTarget(shownChat(), team);
        Intent intent = MayaChats.homeDraft(this, target);
        if (intent == null) {
            toast(R.string.maya_home_no_brain);
            open(MayaBrainActivity.class);
            return;
        }
        String words = draft();
        if (!words.isEmpty()) intent.putExtra("draft", words);
        intent.putExtra(ChatActivity.EXTRA_HOME_PICK, option);
        intent.putExtra(ChatActivity.EXTRA_HOME_TEAM, team);
        startActivity(intent);
        if (MayaHomeLogic.shouldClearDraftAfterHandoff(true, words)) {
            replaceDraft("");
            updateSend();
        }
    }

    private void sendDraft() {
        CodexLive.stopSpeech();
        if (speech != null && speech.active()) return;
        refresh();
        String words = draft();
        if (!MayaHomeLogic.canSend(availability, words)) return;
        send(words);
    }

    /** Sends to the chat shown (Chat style) or starts a new one; true when taken. */
    private boolean send(String words) {
        String target = shownChat();
        MayaChats.SendResult result = target == null ? MayaChats.sendRequest(this, words)
                : MayaChats.sendMessage(this, target, words);
        if (!result.accepted) {
            Toast.makeText(this, result.error.isEmpty() ? getString(R.string.maya_home_send_error) : result.error,
                    Toast.LENGTH_LONG).show();
            return false;
        }
        lastSentId = result.chatId;
        chatId = result.chatId;
        freshChat = false;
        replaceDraft("");
        text.kind = UnsentText.Kind.TYPED;
        keepDraft();
        speech = null;
        voiceNote = "";
        hideKeyboard();
        refresh();
        renderVoice();
        return true;
    }

    private void tapVoice() {
        CodexLive.stopSpeech(); // starting the microphone: stop speech at once
        if (speech != null) {
            if (speech.action == TapToTalk.Action.OPEN_APP_SETTINGS) {
                TapToTalk.openAppSettings(this);
                speech = null;
                renderVoice();
                return;
            }
            if (speech.action == TapToTalk.Action.OPEN_LANGUAGE_SETTINGS) {
                TapToTalk.openLanguageSettings(this);
                speech = null;
                renderVoice();
                return;
            }
        }
        armed = true;
        voiceNote = "";
        hideKeyboard();
        TapToTalk.tap(this);
    }

    /** Listening ends and nothing is sent. */
    private void stopSpeaking() {
        if (!listening) return;
        armed = listening = false;
        TapToTalk.cancel(this, TapToTalk.StopReason.TYPED);
        showUnsent();
    }

    private void onVoiceChanged(TapToTalk.Snapshot snapshot) {
        speech = snapshot;
        if (armed && snapshot.active()) {
            if (!listening) { // the box starts empty; typed words wait on the Unsent line
                listening = true;
                text.speaking(draft());
                replaceDraft("");
                keepDraft();
                showUnsent();
            }
            if (!draft().equals(snapshot.words)) replaceDraft(snapshot.words);
        } else if (listening) {
            armed = listening = false;
            finishSpeaking(snapshot);
            return;
        } else if (snapshot.state != TapToTalk.State.READY) {
            armed = false; // it could not start (READY: still asking for the microphone)
        }
        renderVoice();
    }

    /** A tap or silence ended it: the new words are sent by themselves. Otherwise they stay, unsent. */
    private void finishSpeaking(TapToTalk.Snapshot snapshot) {
        String spoken = TapToTalk.takeSpoken(); // once, whatever calls back again
        String heard = spoken != null ? spoken : snapshot.words;
        replaceDraft(text.spoken(heard));
        if (!heard.isEmpty()) SpokenAsk.heard(heard);
        keepDraft();
        showUnsent();
        if (spoken != null) {
            refresh();
            if (!MayaHomeLogic.canSend(availability, spoken)) {
                Log.i("MayaMic", "not sent: no AI available");
            } else if (send(spoken)) {
                Log.i("MayaMic", "sent");
                return;
            } else {
                Log.i("MayaMic", "not sent: refused");
            }
        } else {
            Log.i("MayaMic", snapshot.doubted ? "not sent: words may be missing"
                    : heard.isEmpty() ? "not sent: nothing heard" : "not sent: listening did not finish");
        }
        if (!heard.isEmpty() && !snapshot.doubted) voiceNote = getString(R.string.maya_home_voice_not_sent);
        renderVoice();
    }

    private void renderVoice() {
        boolean active = speech != null && speech.active();
        int label = active ? R.string.maya_home_stop_listening : R.string.maya_home_speak;
        if (speech != null && speech.action == TapToTalk.Action.OPEN_APP_SETTINGS) label = R.string.maya_home_app_settings;
        if (speech != null && speech.action == TapToTalk.Action.OPEN_LANGUAGE_SETTINGS) label = R.string.maya_home_language_settings;
        composerMic.setContentDescription(getString(label));
        if (heroMic != null) heroMic.setContentDescription(getString(label));
        if (micLabel != null) micLabel.setText(label);
        if (unavailableMic != null) unavailableMic.setText(label);
        String feedback = speech == null ? "" : speech.message;
        if (!voiceNote.isEmpty()) {
            feedback = speech == null || speech.state == TapToTalk.State.READY ? voiceNote : feedback + " " + voiceNote;
        }
        CharSequence stop = getString(MayaHomeLogic.stopLabel(speech != null && speech.doubting));
        ((TextView) voiceStop).setText(stop);
        voiceStop.setContentDescription(stop);
        voiceStop.setVisibility(active ? View.VISIBLE : View.GONE);
        voiceFeedback.setText(feedback);
        voiceFeedback.setVisibility(feedback.isEmpty() ? View.GONE : View.VISIBLE);
        updateSend();
    }

    private void fill(int suggestion) {
        CodexLive.stopSpeech();
        stopSpeaking();
        String existing = draft();
        text.suggested(existing);
        replaceDraft(MayaHomeLogic.appendSuggestion(existing, getString(suggestion)));
        focusInput();
    }

    private void replaceDraft(String text) {
        changingDraft = true;
        input.setText(text);
        input.setSelection(input.length());
        changingDraft = false;
    }

    private void openChat(String id) {
        startActivity(new Intent(this, ChatActivity.class).putExtra("id", id));
    }

    private void updateSend() {
        if (send == null) return;
        boolean enabled = MayaHomeLogic.canSend(availability, draft()) && (speech == null || !speech.active());
        send.setEnabled(enabled);
        send.setAlpha(enabled ? 1f : .45f);
    }

    private String draft() { return input.getText().toString(); }

    private void focusInput() {
        input.requestFocus();
        input.setSelection(input.length());
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (imm != null) imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
    }

    private void hideKeyboard() {
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (imm != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
        input.clearFocus();
    }

    private void open(Class<?> activity) { startActivity(new Intent(this, activity)); }

    private void toast(int message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }

    private LinearLayout insetColumn() {
        LinearLayout column = MayaLook.column(this, 10);
        column.setPadding(dp(16), dp(12), dp(16), dp(12));
        return column;
    }

    private View icon(String name, int label, int tint, Runnable click) {
        return MayaLook.iconButton(this, look, name, getString(label), 48, tint, v -> click.run());
    }

    private boolean compact() {
        return MayaHomeLogic.compact(MayaLook.effectiveScale(this, look),
                getResources().getConfiguration().screenWidthDp);
    }

    private int dp(int n) { return MayaLook.dp(this, n); }

    private void addControl(LinearLayout row, View button) {
        row.addView(button, row.getOrientation() == LinearLayout.VERTICAL
                ? new LinearLayout.LayoutParams(MATCH, WRAP) : new LinearLayout.LayoutParams(0, WRAP, 1f));
    }

    private static void addIfPresent(LinearLayout column, View view) {
        if (view != null) column.addView(view);
    }

    private static TextView center(TextView text) {
        text.setGravity(Gravity.CENTER);
        return text;
    }

    private GradientDrawable pill(int fill, int stroke, int radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(fill);
        bg.setCornerRadius(dp(radius));
        if (stroke != 0) bg.setStroke(dp(1), stroke);
        return bg;
    }
}
