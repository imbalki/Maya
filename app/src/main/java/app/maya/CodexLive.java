package app.maya;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebView;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Live voice (any agent's chat, with Codex signed in; both builds): a two-way ChatGPT voice call through Codex's app
 * server, like {@link CodexDictation}'s, where the user talks to the chat's agent (Claude, Codex, …) out loud and hears its answers. The voice is only
 * the voice: each thing the user says goes to the chat as if typed (a new task, or a note for the one under way), so
 * the chat's agent answers and does the work with Maya's phone tools, its approval cards and Guard exactly as always;
 * what the agent says goes back to the call for the voice to say. (The voice's own hand-off tool is unreliable for short
 * commands, and it then claims things it never did, so Maya doesn't depend on it: a hand-off is taken like the rest.)
 * One call at a time: it ends with End (the chat's live bar, the bubble or the notification), when the person leaves
 * that chat, when the screen goes off or locks, on a phone call, when the task is stopped, or after a while with
 * nothing said. When the chat's task itself opens another app the call carries on. A pause keeps the call on: it says
 * once that it paused and goes on when the person says "go on" or taps the bar. Every call logs what happens to
 * ~/.maya/live.log in Maya's Linux: states only, never what was said or what a card asks.
 *
 * <p>Maya: with the phone's own voice (the default, no account; Settings, Voice) the call is the same, but its ears and
 * mouth are {@link LiveTalk} instead of the ChatGPT call.
 */
final class CodexLive {
    static final String ACTION_END = "app.maya.END_LIVE";
    /** Marks the voice's own lines in the chat (the agent's replies have none). */
    static final String VOICE_MARK = "🔊 ";
    private static final String AGENT = "[Phone agent] ";
    private static final int NOTIFICATION_ID = 8; // (7 is the control chip's: sharing it, each took the other's down)
    private static final long CONNECT_MS = 30_000, IDLE_MS = 5 * 60_000;
    /** No new words for this long after the user spoke: they're done, even if the call hasn't said so yet. */
    private static final long PAUSE_MS = LiveTurns.PAUSE_MS;
    private static final String PROMPT = "You are only the voice of Maya, an assistant that operates the user's "
            + "Android phone. You don't decide or do anything yourself: everything the user says goes to Maya's phone "
            + "agent automatically, and the agent does the work and gives the answers. So when the user asks for "
            + "something, don't answer it and never say it's done; call remain_silent, or say only a very short "
            + "acknowledgement such as \"On it\" or \"Okay\". Messages starting with " + AGENT.trim() + " are the agent "
            + "speaking to the user through you: say them to the user naturally and briefly, in the user's language, "
            + "keeping the meaning exactly; don't read out long lists, code or links, and never add anything the agent "
            + "didn't say. Don't read phone numbers aloud when the contact's name was said. When the agent waits for the user to approve something, say only the short line it gives you "
            + "and ask them to tap Approve on the screen: a spoken yes never approves one. When it asks a question, say the short line and ask them to answer out loud or on the screen. "
            + "Maya takes their spoken answer itself: never say something is approved or chosen unless a "
            + AGENT.trim() + " message says so. When a message ends with a question asking whether to read more, "
            + "ask it exactly as written; if the user says read more, yes or go on right after it, call remain_silent, "
            + "since Maya will send you the next part.";

    /** The chat screen showing the live bar. */
    interface Ui {
        void onLevel(float level);

        /** The words heard or said just now (the bar's line), or "". */
        void onLine(String text);

        /** Listening… / Thinking… / Working on it… / Speaking… (or Connecting…). */
        void onStatus(String status);
    }

    /** The screens showing a live bar (the chat screen, the bubble's panel). */
    private static final List<Ui> uis = new ArrayList<>();

    static void addUi(Ui u) {
        if (!uis.contains(u)) uis.add(u);
    }

    static void removeUi(Ui u) {
        uis.remove(u);
    }

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static Context app;
    private static Sessions.Session ses;
    private static volatile WebView web;
    private static volatile String thread;
    private static boolean connected;
    private static long started, lastActivity;
    /** Short progress lines while the agent works on a long job (plain rules). */
    private static LiveProgress progress = new LiveProgress();
    /** A long answer's remaining parts while its "read more" offer is fresh. */
    private static LiveSpeech.Reading reading;
    /** Prompt/card/utterance order for read-more and spoken card answers. */
    private static final LiveSpeech.Order order = new LiveSpeech.Order();
    /** A user utterance has begun (its prompt and card are snapshotted) and was not used yet. */
    private static boolean speechOpen;
    /** The watchdog already used a partial utterance; its late final transcript does nothing. */
    private static boolean lateTranscript;
    /** The card showing in this chat, and when it appeared and its question was spoken. */
    private static String cardSeen;
    private static long cardShownAt, cardPromptAt;
    private static boolean cardPromptPending;
    private static LiveHold.KeptWords keptWords = new LiveHold.KeptWords();
    private static String offeredCard;
    /** When the ChatGPT call was placed (its page opened): only once the chat has the focus. */
    private static long placed;
    /** The user's words not yet sent to the chat; the voice's current line. */
    private static final StringBuilder heard = new StringBuilder(), saying = new StringBuilder();
    private static long lastHeard;
    /** ChatGPT voice finished this user transcript: kept held until the pause rule sends it. */
    private static boolean heardDone;
    /** The unfinished request just sent, so the next words join it as added words. */
    private static String lastCut;
    /** What the user said last was sent (a new word starts the next utterance); a reply to it is awaited. */
    private static boolean sent, awaiting;
    /** When the current awaiting send started: its own limit, not lastActivity (which work refreshes). */
    private static long awaitingSince;
    /** stopSpeech hushed the page; the next thing asked of the voice brings sound back. */
    private static boolean hushed;
    /** The answer being said at a stop: its late words are dropped. */
    private static boolean staleSaying;
    /** The voice's audio is audible (the page measures it). */
    private static boolean audible;
    /** For the voice, waiting for the call to connect. */
    private static final List<String> pending = new ArrayList<>();
    private static BroadcastReceiver screenOff;
    /** This call hears and speaks through the phone (LiveTalk), not ChatGPT. */
    private static boolean phone;
    /** When a ChatGPT call last ended: the phone's audio stays in communication mode for a moment after it. */
    private static final long OWN_CALL_LINGERS_MS = 5_000;
    private static long ownCallEnded = -OWN_CALL_LINGERS_MS;

    private CodexLive() {
    }

    // ------------------------------------------------------------------ the chat's screen

    /** The chat screen last in front and its chat; visible: it still is. */
    private static Object screen;
    private static Sessions.Session screenChat;
    private static boolean visible;
    /** That screen also has the focus: nothing lies over it (the notification shade, a dialog, the other half of a split screen). */
    private static boolean focused;
    /** The call waits, microphone closed, until its chat is back in front. */
    private static volatile boolean held;
    /** A short focus loss (keyboard, shade, a system window or Maya's own card) waits this long before muting. */
    private static final long FOCUS_GRACE_MS = 2_000;
    private static long focusLostAt;
    /** The task is paused because the person used the phone: live voice stays on and listens for "go on". */
    private static volatile boolean taskPaused;
    /** The chat's own task opened another app over it. */
    private static boolean byTask;
    /** The app package the task opened, and the one it left when a new launch was marked. */
    private static String byTaskPkg, byTaskPrev;
    /** The chat whose task is opening an app, and when (from its tool's thread). */
    private static volatile String opensChat;
    private static volatile long opensAt;
    /** The chat to go live in once its screen shows, and when that was asked. */
    private static String startIn;
    private static long startInAt;

    static boolean held() {
        return ses != null && held;
    }

    static boolean taskPaused() {
        return ses != null && taskPaused;
    }

    /** Live voice's microphone is open now (the bubble shows its listening pose). */
    static boolean listening() {
        return ses != null && (phone && LiveTalk.listening() || HandBackEars.open());
    }

    /** Live voice has its own speaker switch, separate from reading typed chats aloud; it starts on. */
    static boolean liveSound(Context c) {
        if (c == null) return true;
        return c.getSharedPreferences("maya", Context.MODE_PRIVATE).getBoolean("live_sound", true);
    }

    static void setLiveSound(Context c, boolean on) {
        if (c == null) return;
        c.getSharedPreferences("maya", Context.MODE_PRIVATE).edit().putBoolean("live_sound", on).apply();
        if (!on) LiveTalk.silence();
        if (web != null) web.evaluateJavascript("sound(" + liveSound(c) + ")", null);
        status();
    }

    /**
     * The person acted (typed or touched a message box, sent, tapped a card button, stopped, ended,
     * or started a microphone): stop the phone voice, ElevenLabs, ChatGPT speech, live voice and
     * everything queued at once. Nothing asked for before this may start afterwards.
     */
    static void stopSpeech() {
        Voice.stopSpeaking();
        pending.clear(); // (lines still waiting for ChatGPT's voice to connect)
        if (ses == null) return;
        reading = null; // (the rest of a stopped answer is not offered again)
        if (phone) {
            LiveTalk.hush();
        } else if (web != null) {
            long now = SystemClock.elapsedRealtime();
            // an answer may be on its way: the page stays silent until that one has run out
            boolean busy = audible || saying.length() > 0 || now - toldAt < 5_000 || now - lastAudible < SPEAKING_HOLD_MS;
            hushed = true;
            staleSaying |= busy;
            saying.setLength(0);
            try {
                web.evaluateJavascript("hush(" + busy + ")", null);
            } catch (Exception ignored) {
            }
        }
    }

    /** The stop count now (speech asked for under an older count is dropped). */
    static int stopCount() {
        return Hush.count();
    }

    /**
     * A person's message box (a dialog or screen box whose text only the person writes, after any
     * initial draft is put in): touching or typing in it stops speech (not focus: Maya focuses boxes too).
     */
    static void watchPersonBox(final android.widget.EditText box) {
        box.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) stopSpeech();
            return false;
        });
        box.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
                stopSpeech();
            }
        });
    }

    /** A chat's screen is in front (main thread): its call goes on; one in another chat ends. */
    static void shown(Object owner, Sessions.Session s, boolean hasFocus) {
        screen = owner;
        screenChat = s;
        visible = true;
        focused = hasFocus;
        focusLostAt = 0;
        byTask = false;
        byTaskPkg = byTaskPrev = null;
        if (ses == null) return;
        if (ses != s) {
            log("end: another chat");
            end(app.getString(R.string.maya_live_ended_left), "other chat");
        } else if (!endIfBlocked()) {
            if (LiveTurns.carriesOn(LiveTurns.inFront(visible, focused), byTask)) {
                hold(false, "screen");
            } else if (!focused) {
                focusLostAt = SystemClock.elapsedRealtime(); // focus usually arrives right after resume
            } else {
                hold(true, "screen");
            }
        }
    }

    /** That screen got or lost the focus (main thread): a short focus loss doesn't mute or end the call. */
    static void focus(Object owner, boolean hasFocus) {
        if (screen != owner) return;
        focused = hasFocus;
        if (ses == null || endIfBlocked()) return;
        boolean canRun = LiveTurns.carriesOn(LiveTurns.inFront(visible, focused), byTask || HandBack.taken());
        if (canRun) {
            focusLostAt = 0;
            hold(false, "focus back");
        } else if (!held) {
            focusLostAt = SystemClock.elapsedRealtime();
        }
    }

    /** That screen isn't in front any more (main thread): the microphone closes at once. closing: it won't be back. */
    static void covered(Object owner, boolean closing) {
        if (screen != owner) return;
        visible = false;
        focusLostAt = 0;
        if (ses == null) return;
        if (taskLeft()) useTaskOpen(); // (the app the task opened comes to the front next)
        else if (HandBack.taken()) hold(false, "handback"); // keep byTaskPkg: the person's screen is not the task's app
        else hold(!LiveTurns.carriesOn(false, byTask), closing ? "left chat" : "covered");
        if (closing && !byTask && !HandBack.taken()) {
            log("end: left chat");
            end(app.getString(R.string.maya_live_ended_left), "left chat");
        }
    }

    /** That screen can't be seen any more (main thread): the call ends, unless the task opened another app. */
    static void gone(Object owner, boolean recreated) {
        if (screen != owner || recreated) return;
        screen = null;
        screenChat = null;
        visible = false;
        focusLostAt = 0;
        if (ses != null && !byTask && !HandBack.taken() && !taskLeft()) {
            log("end: screen gone");
            end(app.getString(R.string.maya_live_ended_left), "screen gone");
        }
    }

    /** A chat's tool is about to open another app on the phone's screen (any thread). */
    static void taskOpens(String chat) {
        LeaveSpeech.mayaActing();
        opensAt = SystemClock.elapsedRealtime();
        opensChat = chat;
    }

    /** Use the task's open marker once: the app that comes to the front next is the one it opened. */
    private static void useTaskOpen() {
        if (byTask && byTaskPkg != null) byTaskPrev = byTaskPkg;
        byTask = true;
        byTaskPkg = null;
        hold(false, "task opened app");
    }

    private static boolean taskLeft() {
        String id = opensChat;
        if (id == null) return false;
        Sessions.Session by = ChatHub.get(app).sessions.find(id);
        // (its own task, or a helper's working for it)
        if (by == null || by != ses && !ses.id.equals(by.parent)) return false;
        boolean left = LiveTurns.taskLeft(ses.running, SystemClock.elapsedRealtime() - opensAt);
        if (left) {
            opensChat = null;
            opensAt = 0;
        }
        return left;
    }

    /**
     * Polled while live voice runs: note the app Maya's task opened once, and end live voice when the person later
     * goes to Home or another app without a new open by Maya. A permission window or keyboard over that app stays.
     */
    private static boolean taskSwitchedAway() {
        if (ses == null || HandBack.taken()) return false;
        if (!visible && taskLeft()) useTaskOpen();
        if (!byTask) return false;
        MayaService svc = MayaService.get();
        String front = svc == null ? null : svc.foregroundPkg();
        if (byTaskPkg == null) {
            if (front != null && !app.getPackageName().equals(front) && !LiveTurns.overlayPackage(front)
                    && !front.equals(byTaskPrev)) {
                byTaskPkg = front;
                byTaskPrev = null;
                log("task opened another app");
            }
            return false;
        }
        if (!LiveTurns.leftOpenedApp(byTaskPkg, front)) return false;
        if (LiveTurns.taskSwitchEnds(ses.running, taskPaused, byTaskPkg, front)) return true;
        byTaskPkg = front; // the task's own tap or link opened another app: follow it
        byTaskPrev = null;
        log("task opened another app");
        return false;
    }

    /** The chat isn't in front: neither provider hears or speaks until it is again. */
    private static void hold(boolean on, String reason) {
        if (ses == null || held == on) return;
        log(on ? "waits: " + reason : "goes on: " + reason);
        lastActivity = SystemClock.elapsedRealtime();
        if (on) {
            keepHeard();
            reading = null;
            speechOpen = false;
            lateTranscript = false;
            heardDone = false;
            held = true;
            saying.setLength(0);
            audible = false;
            lastAudible = 0;
            stopCapture();
            LiveTalk.pause();
            if (web != null) web.evaluateJavascript("hold(true)", null);
            line("");
        } else {
            held = false;
            if (web != null) {
                web.evaluateJavascript("hold(false)", null);
            } else if (!phone) { // (it waited for the focus to begin)
                try {
                    openPage();
                } catch (Exception e) {
                    log("start failed: " + e.getClass().getSimpleName());
                    end(app.getString(R.string.dictation_chatgpt_start_failed, e.getMessage()), "start failed");
                    return;
                }
            }
            if (!phone) {
                List<String> waiting = new ArrayList<>(pending);
                pending.clear();
                for (String t : waiting) tell(t);
                MayaService svc = MayaService.get();
                Bubble b = svc == null ? null : svc.bubble();
                if (b != null && b.pendingChat() == ses && b.pendingConfirmText() != null) {
                    syncCardState(ses);
                    long seq = tell(AGENT + cardLine(b, app));
                    if (cardSeen != null) {
                        cardPromptAt = seq;
                        cardPromptPending = false;
                    }
                }
            }
        }
        Voice.screenHold();
        status();
    }

    /**
     * Go live in this chat on its own screen, which opens for it (from the bubble, the assistant or LiveFixActivity):
     * listening only ever starts from a visible Maya screen. Returns why it can't, or null.
     */
    static String openAndStart(Context c, Sessions.Session s) {
        stopSpeech(); // starting live voice stops speech at once
        String cannot = cannotStart(c);
        if (cannot != null) return cannot;
        startIn = s.id;
        startInAt = SystemClock.elapsedRealtime();
        try {
            c.startActivity(ChatActivity.openIntent(c, s.id));
        } catch (Exception e) {
            startIn = null;
            return c.getString(R.string.maya_live_open_chat);
        }
        return null;
    }

    /** Whether live voice was just asked for in this chat; true once. */
    static boolean startAsked(Sessions.Session s) {
        if (startIn == null || !startIn.equals(s.id)) return false;
        startIn = null;
        return SystemClock.elapsedRealtime() - startInAt < 30_000;
    }

    // ------------------------------------------------------------------ pause, screen, phone calls

    /** Why live voice can't run now (any thread). ownCall: a ChatGPT call is on, or was a moment ago. */
    private static LiveTurns.Block block(Context c, boolean ownCall) {
        android.media.AudioManager am = c.getSystemService(android.media.AudioManager.class);
        return LiveTurns.block(MayaChats.isPaused(c), Triggers.locked(c), am == null ? 0 : am.getMode(), ownCall);
    }

    /** A ChatGPT call is on, or was a moment ago: the communication mode is its own. */
    private static boolean ownCall() {
        return ses != null && !phone || SystemClock.elapsedRealtime() - ownCallEnded < OWN_CALL_LINGERS_MS;
    }

    /** A phone call (or one in another app) rings or is on; live voice's own is none. */
    static boolean phoneCall(Context c) {
        android.media.AudioManager am = c.getSystemService(android.media.AudioManager.class);
        return LiveTurns.block(false, false, am == null ? 0 : am.getMode(), ownCall()) == LiveTurns.Block.CALL;
    }

    /** Why live voice can't start now, for the person, or null. */
    static String cannotStart(Context c) {
        switch (block(c, ownCall())) {
            case PAUSED: return c.getString(R.string.maya_live_start_paused);
            case SCREEN: return c.getString(R.string.maya_live_start_locked);
            case CALL: return c.getString(R.string.maya_live_start_call);
            default: return null;
        }
    }

    /**
     * Ends the call when the screen is off or locked, or a phone call is on (main thread), checked before a task
     * pause. A paused task keeps live voice on with the microphone closed and says once that it paused.
     */
    static boolean endIfBlocked() {
        if (ses == null) return true;
        LiveTurns.Block b = block(app, ownCall());
        if (b == LiveTurns.Block.NONE) {
            if (taskPaused && !muted) clearTaskPaused();
            return false;
        }
        if (LiveTurns.endsCall(b)) {
            log("blocked: " + b);
            finish(app.getString(b == LiveTurns.Block.SCREEN ? R.string.live_ended_screen_off : R.string.maya_live_ended_call),
                    b == LiveTurns.Block.SCREEN ? "locked/screen off" : "phone call");
            return true;
        }
        if (b == LiveTurns.Block.PAUSED && chatRunning()) markTaskPaused();
        return false;
    }

    /** The person took control (MayaService.pause, main thread): the talk stays on, only for the words that hand back. */
    static void personTookControl() {
        if (ses == null || endIfBlocked()) return;
        if (taskPaused) return;
        if (!LivePause.pauseOnTakeover(chatRunning())) {
            clearPauseForRunEnd(); // the run ended just before control was taken: nothing is paused
            return;
        }
        markTaskPaused();
    }

    /** Whether this live chat's own task is still at work. */
    private static boolean chatRunning() {
        return ses != null && ses.running;
    }

    /** The task ended while the person had control: the microphone stays closed until they tap the live bar. */
    private static boolean muted;

    static void muteUntilTap() {
        if (ses == null || !taskPaused) return;
        muted = true;
        byTaskPkg = byTaskPrev = null; // (as in clearTaskPaused)
        HandBackEars.stop();
        refresh();
    }

    /** What the bar and the voice say while the task waits. */
    static String pausedText(int paused) {
        if (muted && !HandBack.taken()) return app.getString(R.string.handback_tap_to_talk);
        return app.getString(!HandBack.taken() ? paused : HandBackEars.can(app) ? R.string.handback_live : R.string.handback_title);
    }

    /** Something Maya itself asks out loud, when live voice's speaker is on. */
    static void sayToPerson(String text) {
        if (ses != null) tell(AGENT + text);
    }

    /** The voice is audible, or the person is in the middle of saying something. */
    static boolean midTurn() {
        return ses != null && (phone ? LiveTalk.speaking() || LiveTalk.hears() : audible || heard.length() > 0 && !sent);
    }

    private static void markTaskPaused() {
        if (ses == null || taskPaused) return;
        if (!LivePause.pauseOnTakeover(chatRunning())) {
            clearPauseForRunEnd(); // the run already ended: don't leave the microphone closed
            return;
        }
        taskPaused = true;
        reading = null;
        speechOpen = lateTranscript = false;
        log("task paused: live voice stays on");
        heard.setLength(0);
        heardDone = false;
        lastCut = null;
        if (app != null) {
            String msg = pausedText(R.string.maya_live_task_paused);
            if (phone) {
                LiveTalk.pauseForTask(); // close the microphone; half-heard words are dropped
                LiveTalk.say(msg);
            } else {
                pauseCloudMic();
                tell(AGENT + msg);
            }
        }
        status();
    }

    private static void clearTaskPaused() {
        if (!taskPaused) return;
        taskPaused = muted = false;
        speechOpen = lateTranscript = false;
        HandBackEars.stop();
        byTaskPkg = byTaskPrev = null; // (the person may have gone to another app: that one is the task's now)
        log("task resumed: live voice goes on");
        status();
    }

    /**
     * A run ended (done, failed or stopped) while the task was paused (or control was taken just as it ended): clear
     * the pause everywhere, remove the control bar, keep any result to be spoken, and listen again.
     */
    static void runEnded() {
        if (ses == null) return;
        if (!LivePause.clearOnRunEnd(taskPaused, muted, HandBack.taken())) return;
        clearPauseForRunEnd();
    }

    private static void clearPauseForRunEnd() {
        if (ses == null) return;
        if (!LivePause.clearOnRunEnd(taskPaused, muted, HandBack.taken())) return;
        // Read the app the task opened before clearing anything, and ask what is in front for live voice's own rule.
        String taskOpened = byTaskPkg;
        boolean openedByTask = byTask;
        String taskPrev = byTaskPrev;
        MayaService svc = MayaService.get();
        String front = svc == null ? null : svc.foregroundPkg();
        boolean mayaScreen = visible && focused
                || front != null && app != null && app.getPackageName().equals(front);
        boolean taskApp = openedByTask && taskOpened != null && front != null
                && !LiveTurns.leftOpenedApp(taskOpened, front);
        boolean listen = LivePause.listensAfterRunEnd(mayaScreen, taskApp);
        boolean otherTaskWaiting = app != null && ChatHub.get(app).runningCount() > 0;
        taskPaused = muted = false;
        HandBackEars.stop();
        if (svc != null) svc.endControlOnRunEnd(otherTaskWaiting);
        else if (LivePause.clearSharedPhonePause(otherTaskWaiting)) HandBack.set(false);
        if (phone) LiveTalk.resumeAfterTask();
        else resumeCloudMic();
        if (listen) {
            if (taskApp) {
                byTask = true;
                byTaskPkg = taskOpened;
                byTaskPrev = taskPrev;
            } else {
                byTask = false;
                byTaskPkg = byTaskPrev = null;
            }
            hold(false, "task ended");
            log("task ended: pause cleared, live voice goes on");
        } else {
            byTask = false;
            byTaskPkg = byTaskPrev = null;
            hold(true, "task ended elsewhere"); // the person went to another app: microphone closed, waiting; tapping the bar wakes it
            log("task ended: pause cleared, live voice waits (another app in front)");
        }
        status();
    }

    private static void pauseCloudMic() {
        stopCapture();
        if (web != null) web.evaluateJavascript("taskPause(true)", null);
    }

    private static void resumeCloudMic() {
        if (web != null) web.evaluateJavascript("taskPause(false)", null);
    }

    /** Only a tap on the live bar or the bubble's resume wakes a paused task and opens listening afresh. */
    static void resumedByTap() {
        if (ses == null || !taskPaused) return;
        stopSpeech(); // the person tapped: stop speech at once
        MayaService svc = MayaService.get();
        if (svc != null && svc.paused()) svc.resume();
        clearTaskPaused();
        heard.setLength(0);
        heardDone = false;
        saying.setLength(0);
        line("");
        if (phone) LiveTalk.resumeFromTap();
        else resumeCloudMic();
        status();
    }

    /** Whether a chat can go live: any agent's chat (the phone's own voice needs no account). */
    static boolean available(Context c, Sessions.Session s) {
        return s != null;
    }

    /** Live voice goes through ChatGPT: chosen in Settings, and Codex is signed in. */
    static boolean chatGpt(Context c) {
        return LiveTurns.chatGpt(Prefs.liveVoice(c), SetupState.planSignedIn(c, "codex"));
    }

    static boolean on() {
        return ses != null;
    }

    /** The chat the call is in, or null. */
    static Sessions.Session session() {
        return ses;
    }

    static boolean on(Sessions.Session s) {
        return s != null && s == ses;
    }

    static boolean connected() {
        return ses != null && connected;
    }

    /** When the call started (elapsedRealtime), for the bar's timer. */
    static long started() {
        return started;
    }

    static boolean owns(String t) {
        return t != null && t.equals(thread);
    }

    // ------------------------------------------------------------------ the log (~/.maya/live.log in Maya's Linux)

    private static final ExecutorService logger = Executors.newSingleThreadExecutor();
    private static volatile long logStart;

    private static File logFile() {
        return new File(Linux.root(app), "root/.maya/live.log");
    }

    /** One line in the call's log, any thread: what happens, never words anyone said, a card's text or an error's own. */
    static void log(String what) {
        if (app == null) return;
        final String line = String.format(java.util.Locale.ROOT, "%8.2f %s\n",
                (SystemClock.elapsedRealtime() - logStart) / 1000.0, what.replace('\n', ' '));
        logger.execute(() -> {
            try (FileOutputStream o = new FileOutputStream(logFile(), true)) {
                o.write(line.getBytes(StandardCharsets.UTF_8));
            } catch (Exception ignored) {
            }
        });
    }

    private static void logStartNew() {
        logStart = SystemClock.elapsedRealtime();
        logger.execute(() -> {
            try {
                File f = logFile();
                f.getParentFile().mkdirs();
                try (FileOutputStream o = new FileOutputStream(f, false)) {
                    o.write(("live voice call, " + new java.util.Date() + ", Maya " + BuildInfo.VERSION + "\n")
                            .getBytes(StandardCharsets.UTF_8));
                }
            } catch (Exception ignored) {
            }
        });
    }

    private static String clip(String s, int n) {
        return s.length() > n ? s.substring(0, n) + "…" : s;
    }

    // ------------------------------------------------------------------ start and end

    /** Go live in this chat (main thread). Returns an error message, or null when starting. */
    static String start(Context c, Sessions.Session s) {
        if (!available(c, s)) return c.getString(R.string.dictation_codex_sign_in);
        String missing = LiveTalk.missing(c);
        if (missing != null) return LiveFixActivity.text(c, missing);
        String cannot = cannotStart(c);
        if (cannot != null) return cannot;
        if (!visible || screenChat != s) return c.getString(R.string.maya_live_open_chat);
        if (ses != null) end(null, "restart call");
        focusLostAt = 0;
        held = !LiveTurns.inFront(visible, focused); // (from a sheet still closing: it listens once the chat has the focus)
        byTask = false;
        byTaskPkg = byTaskPrev = null;
        opensChat = null;
        opensAt = 0;
        phone = !chatGpt(c);
        Voice.stopListening();
        Voice.releaseTapAudio();
        stopSpeech(); // starting live voice's microphone: stop any speech now
        app = c.getApplicationContext();
        NotifyPrompt.markPending(app);
        SpeechPause.listen(app); // a live voice call listens the whole time: media stays paused until it ends (#56)
        logStartNew();
        log("start: chat " + s.id + (phone ? ", the phone's voice" : ", ChatGPT"));
        ses = s;
        taskPaused = muted = false;
        connected = sent = awaiting = audible = false;
        awaitingSince = 0;
        started = lastActivity = SystemClock.elapsedRealtime();
        progress = new LiveProgress();
        progress.start(started);
        reading = null;
        order.reset();
        speechOpen = lateTranscript = cardPromptPending = false;
        cardSeen = null;
        offeredCard = null;
        keptWords = new LiveHold.KeptWords();
        cardShownAt = cardPromptAt = 0;
        Voice.screenHold(); // the screen stays on from live voice's start until it ends
        heard.setLength(0);
        heardDone = false;
        lastCut = null;
        saying.setLength(0);
        pending.clear();
        try {
            if (phone) connected = LiveTalk.start(app);
            else if (!held) openPage(); // (else hold opens it once the chat has the focus)
        } catch (Exception e) {
            log("start failed: " + e.getClass().getSimpleName());
            ses = null;
            return c.getString(R.string.dictation_chatgpt_start_failed, e.getMessage());
        }
        screenOff = new BroadcastReceiver() {
            @Override
            public void onReceive(Context x, Intent i) {
                log("screen off");
                end(app.getString(R.string.live_ended_screen_off), "screen off");
            }
        };
        app.registerReceiver(screenOff, new IntentFilter(Intent.ACTION_SCREEN_OFF));
        notifyLive();
        main.postDelayed(watchdog, 250);
        ChatHub.get(app).note(s, Bubble.Kind.NOTE, app.getString(R.string.live_started, s.brainName()));
        status();
        return null;
    }

    /**
     * End the call (main thread); why: shown in the chat, or null. A pause from taking back the phone keeps live voice
     * on instead, unless the service also stopped the task.
     */
    static void end(String why) {
        end(why, null);
    }

    static void end(String why, String reason) {
        if (ses == null) return;
        stopSpeech(); // ending the call: stop voice and everything queued now
        if (app != null && why != null && why.equals(app.getString(R.string.live_ended_paused))) {
            final Sessions.Session s = ses;
            main.post(() -> {
                if (ses != s) return;
                MayaService svc = MayaService.get();
                if (svc != null && svc.paused()) {
                    markTaskPaused();
                    return;
                }
                finish(why, reason);
            });
            return;
        }
        finish(why, reason);
    }

    private static void finish(String why, String reason) {
        final Sessions.Session s = ses;
        if (s == null) return;
        log("end: " + (reason != null ? reason : (why == null ? "person" : "reason shown")));
        focusLostAt = 0;
        Voice.stopSpeaking(); // (stopSpeech was called by end(); kept explicit for entry here too)
        if (web != null) {
            try {
                web.evaluateJavascript("hush()", null);
            } catch (Exception ignored) {
            }
        }
        ses = null;
        connected = held = byTask = taskPaused = muted = false;
        awaitingSince = 0;
        progress = new LiveProgress();
        reading = null;
        order.reset();
        speechOpen = lateTranscript = cardPromptPending = false;
        cardSeen = null;
        cardShownAt = cardPromptAt = 0;
        byTaskPkg = byTaskPrev = null;
        opensChat = null;
        opensAt = 0;
        main.removeCallbacks(watchdog);
        HandBackEars.stop();
        stopCapture();
        try {
            LiveTalk.stop();
        } catch (Exception e) {
            log("end: phone voice " + e.getClass().getSimpleName());
        }
        flushJobWords(s, true, false);
        Voice.screenHold(); // live voice ended: the screen may sleep again
        if (!phone) ownCallEnded = SystemClock.elapsedRealtime();
        if (web != null) {
            final WebView w = web;
            web = null;
            try {
                w.evaluateJavascript("hangUp()", null); // stops the microphone track and closes the connection
            } catch (Exception e) {
                log("end: page " + e.getClass().getSimpleName());
            }
            main.postDelayed(() -> {
                try {
                    w.destroy();
                    log("end: page destroyed");
                } catch (Exception e) {
                    log("end: destroy " + e.getClass().getSimpleName());
                }
            }, 300);
        }
        ChatHub hub = ChatHub.get(app);
        try {
            hub.changed(); // the live bar goes now
        } catch (Exception e) {
            log("end: ui " + e.getClass().getSimpleName());
        }
        for (Ui u : new ArrayList<>(uis)) {
            try {
                u.onLine("");
                u.onStatus(null);
            } catch (Exception e) {
                log("end: bar " + e.getClass().getSimpleName());
            }
        }
        final String t = thread;
        thread = null;
        if (t != null) new Thread(() -> {
            try {
                CodexDictation.request("thread/realtime/stop", new JSONObject().put("threadId", t), 5000);
                log("end: call stopped");
            } catch (Exception e) {
                log("end: stop " + e.getClass().getSimpleName()); // the page already hung up: the call ends on ChatGPT's side anyway
            }
        }, "codex-live-stop").start();
        if (screenOff != null) {
            try {
                app.unregisterReceiver(screenOff);
            } catch (Exception ignored) {
            }
            screenOff = null;
        }
        try {
            app.getSystemService(NotificationManager.class).cancel(NOTIFICATION_ID);
        } catch (Exception ignored) {
        }
        pending.clear();
        String left = clean(heard); // said but never sent: kept in the message box
        heard.setLength(0);
        heardDone = false;
        lastCut = null;
        try {
            if (hub.sessions.find(s.id) != null) {
                if (!left.isEmpty()) keep(s, left);
                hub.note(s, Bubble.Kind.NOTE, why == null ? app.getString(R.string.live_ended) : app.getString(R.string.live_ended_why, why));
            }
        } catch (Exception e) {
            log("end: note " + e.getClass().getSimpleName());
        }
    }

    /** Sends what the user said once they paused; ends after a while with nothing said, or when it never connects. */
    private static final Runnable watchdog = new Runnable() {
        @Override
        public void run() {
            if (endIfBlocked()) return; // (both providers, a few times a second)
            if (ses != null) syncCardState(ses); // a card that shows ends the read-more offer
            if (taskSwitchedAway()) {
                log("end: task app left");
                end(app.getString(R.string.maya_live_ended_left), "task app left");
                return;
            }
            long now = SystemClock.elapsedRealtime();
            if (focusLostAt > 0 && now - focusLostAt >= FOCUS_GRACE_MS) {
                focusLostAt = 0;
                hold(true, "focus lost");
                if (ses == null) return;
            }
            if (LiveTurns.focusLate(phone, web != null, now - started, CONNECT_MS)) {
                log("end: waited for focus");
                end(app.getString(R.string.maya_live_ended_waited), "focus wait");
                return;
            }
            if (web != null && !connected && now - placed > CONNECT_MS) {
                log("end: connect wait");
                end(app.getString(R.string.dictation_chatgpt_no_connect, app.getString(R.string.dictation_stage_connecting)),
                        "connect wait");
                return;
            }
            if (!phone && !held && !sent && heard.length() > 0
                    && LiveHold.due(heard.toString(), now - lastHeard, Prefs.voicePauseMs(app))) {
                utterance(heardDone ? "turn done" : "pause");
            }
            // (sent, but no run ever began: its own start time, not lastActivity which work refreshes)
            if (LivePause.awaitingExpired(awaiting, ses.running, awaitingSince, now)) {
                clearAwaiting();
                status();
            }
            boolean speaking = phone ? LiveTalk.speaking() : audible || saying.length() > 0
                    || now - lastAudible < SPEAKING_HOLD_MS;
            boolean working = ses.running || awaiting;
            boolean listening = phone ? LiveTalk.listening() : connected && web != null;
            boolean cardWaiting = phone && LiveTalk.asking();
            // silence counts only while really listening: paused, held, speaking or working never count
            if (!LivePause.countsSilence(listening, taskPaused, held, speaking, working, cardWaiting)) lastActivity = now;
            if (now - lastActivity > (phone ? LiveTurns.IDLE_MS : IDLE_MS)) {
                log("end: idle");
                end(app.getString(phone ? R.string.maya_live_ended_idle : R.string.live_ended_idle), "idle");
                return;
            }
            if (phone) LiveTalk.tick(app, ses, awaiting);
            if (ses == null) return; // (it couldn't go on)
            if (!held && !taskPaused) {
                if (!phone && cardSeen != null && !cardSeen.equals(offeredCard)) offerKeptAnswer(cardSeen);
                if (!ChatHub.approvalOpen(ses) && (ses.running || cardSeen == null)) {
                    flushJobWords(ses, !ses.running && !awaiting, true);
                }
            }
            maybeProgress(now);
            // (ChatGPT's voice begins a moment after it was told something)
            HandBackEars.tick(app, phone ? LiveTalk.speaking() : audible || now - toldAt < 2_500);
            main.postDelayed(this, 250);
        }
    };

    private static void notifyLive() {
        ControlIndicator.channel(app);
        PendingIntent open = PendingIntent.getActivity(app, NOTIFICATION_ID, ChatActivity.openIntent(app, ses.id),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop = PendingIntent.getBroadcast(app, NOTIFICATION_ID,
                new Intent(app, HiddenNotice.class).setAction(ACTION_END),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(app, ControlIndicator.CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(app.getString(R.string.live_notification_title, ses.brainName()))
                // (the agent only, not which chat)
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, app.getString(R.string.live_end), stop).build())
                .setOngoing(true)
                .setUsesChronometer(true)
                .setWhen(System.currentTimeMillis())
                .build();
        try {
            app.getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, n);
        } catch (SecurityException ignored) { // notifications off: the chat's live bar still shows it
        }
    }

    // ------------------------------------------------------------------ status

    private static String statusText;

    /** The bar's status line now, or null when there's no call. */
    static String statusText() {
        return ses == null ? null : statusText;
    }

    /** How long Speaking… stays after the voice goes quiet (it dips between words). */
    private static final long SPEAKING_HOLD_MS = 1200;
    private static long lastAudible;

    /** The chat started or stopped working (main thread): Working on it… comes and goes with it. */
    static void refresh() {
        if (ses != null) main.post(() -> {
            if (ses != null) status();
        });
    }

    /** The bar's status from what's going on (main thread). */
    private static void status() {
        if (ses == null) {
            for (Ui u : new ArrayList<>(uis)) u.onStatus(null);
            return;
        }
        boolean speaking = phone ? LiveTalk.speaking() : audible || saying.length() > 0
                || SystemClock.elapsedRealtime() - lastAudible < SPEAKING_HOLD_MS;
        int s = !connected ? R.string.live_connecting
                : speaking ? R.string.live_status_speaking
                : heard.length() > 0 && !sent ? R.string.live_status_listening
                : LiveTalk.listening() ? R.string.live_status_listening
                : ses.running ? R.string.live_status_working
                : awaiting ? R.string.live_status_thinking
                : R.string.live_status_listening;
        String t = taskPaused ? pausedText(R.string.maya_live_task_paused_status)
                : held ? app.getString(R.string.maya_live_waits)
                : s == R.string.live_status_working && ses.status != null && !ses.status.isEmpty() ? ses.status
                : app.getString(s);
        if (!t.equals(statusText)) log("status: " + t);
        statusText = t;
        for (Ui u : new ArrayList<>(uis)) u.onStatus(t);
    }

    // ------------------------------------------------------------------ the chat's agent → the voice

    /** Something the chat's agent said (main thread): the voice says its start, and offers to read the rest. */
    static void agentSaid(Sessions.Session s, String text) {
        if (!on(s) || text == null || text.trim().isEmpty()) return;
        clearAwaiting();
        reading = null;
        lateTranscript = false;
        if (!liveSound(app)) {
            status();
            return;
        }
        List<String> parts = LiveSpeech.chunks(text);
        if (parts.isEmpty()) {
            tell(AGENT + app.getString(R.string.maya_live_answer_in_chat));
        } else if (parts.size() == 1) {
            tell(AGENT + parts.get(0));
        } else {
            LiveSpeech.Reading r = new LiveSpeech.Reading(parts, SystemClock.elapsedRealtime() + LiveSpeech.FOLLOW_UP_MS);
            long seq = tell(AGENT + parts.get(0) + " " + app.getString(R.string.maya_live_read_more_offer));
            r.promptAt = seq;
            reading = r;
        }
        status();
    }

    /** The agent waits for the user (an approval or a question; main thread): input is its confirm or ask call's. */
    static void agentWaiting(Sessions.Session s, String what, JSONObject input) {
        if (!on(s)) return;
        syncCardState(s);
        reading = null; // a card ends any read-more offer
        cardPromptPending = true;
        if (phone || held) return; // (held: hold says it once the chat is back; LiveTalk reads the card itself out once it shows)
        org.json.JSONArray o = input == null ? null : input.optJSONArray("options");
        String say = input == null ? null : input.optString("say", "");
        long seq;
        if (o != null && o.length() > 0) {
            List<String> options = new ArrayList<>();
            for (int i = 0; i < o.length(); i++) options.add(o.optString(i));
            seq = tell(AGENT + LiveCard.question(input.optString("question"), options, say, app.getString(R.string.ask_say_or_tap)));
        } else if (input != null && input.has("summary")) {
            seq = tell(AGENT + LiveCard.approval(input.optString("summary"), say,
                    LiveCard.approvalButton(inputOptions(input), app.getString(R.string.chat_approve))));
        } else {
            seq = tell(AGENT + LiveCard.approval(what, say,
                    LiveCard.approvalButton(inputOptions(input), app.getString(R.string.chat_approve))));
        }
        cardPromptAt = seq;
        if (cardSeen != null) cardPromptPending = false;
    }

    private static List<String> inputOptions(JSONObject input) {
        org.json.JSONArray o = input == null ? null : input.optJSONArray("options");
        if (o == null) return null;
        List<String> out = new ArrayList<>();
        for (int i = 0; i < o.length(); i++) out.add(o.optString(i));
        return out;
    }

    /** One short spoken line for the waiting card in b, or null when none waits. */
    static String cardLine(Bubble b, Context c) {
        if (b == null) return null;
        String ask = b.pendingConfirmText();
        if (ask == null) return null;
        if (b.pendingAction() == MayaCards.Action.LINUX_TOOLS) return c.getString(R.string.linux_tools_tap_only);
        List<String> options = b.pendingOptions();
        return questionOptions(b) != null
                ? LiveCard.question(ask, options, b.pendingSay(), c.getString(R.string.ask_say_or_tap))
                : LiveCard.approval(ask, b.pendingSay(),
                        LiveCard.approvalButton(options, c.getString(R.string.chat_approve)));
    }

    /** The phone's voice read out this card's question. */
    static void cardPromptSpoken(String card) {
        if (ses == null) return;
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            main.post(() -> cardPromptSpoken(card));
            return;
        }
        syncCardState(ses);
        if (card != null && !card.equals(cardSeen)) {
            cardSeen = card;
            cardShownAt = order.cardShown();
            reading = null;
            cardPromptPending = false;
        }
        if (card == null || card.equals(cardSeen)) {
            cardPromptAt = order.promptSpoken();
            cardPromptPending = false;
        }
    }

    /** Track the card showing for this chat: its appearance ends the read-more offer even without agentWaiting. */
    private static void syncCardState(Sessions.Session s) {
        if (s == null) return;
        MayaService svc = MayaService.get();
        Bubble b = svc == null ? null : svc.bubble();
        String id = b != null && b.pendingChat() == s ? b.pendingCardId() : null;
        if (id == null) {
            if (cardSeen != null) {
                cardSeen = null;
                cardShownAt = 0;
                cardPromptAt = 0;
                cardPromptPending = false;
            }
            return;
        }
        if (!id.equals(cardSeen)) {
            cardSeen = id;
            cardShownAt = order.cardShown();
            if (!cardPromptPending) cardPromptAt = 0;
            cardPromptPending = false;
            reading = null;
            log("a card shows: read-more offer ends");
        }
    }

    /** The agent's run ended (main thread); outcome as in Sessions.Session. */
    static void agentDone(Sessions.Session s, String outcome, boolean said) {
        if (!on(s)) return;
        log("agent done: " + outcome + (said ? "" : ", said nothing"));
        lastActivity = SystemClock.elapsedRealtime();
        progress.idle(lastActivity);
        clearAwaiting();
        if (LivePause.clearOnRunEnd(taskPaused, muted, HandBack.taken())) clearPauseForRunEnd();
        if ("stopped".equals(outcome)) tell(AGENT + "I stopped.");
        else if ("failed".equals(outcome)) tell(AGENT + "That didn't work.");
        else if (!said) tell(AGENT + "Done.");
        status();
    }

    private static void clearAwaiting() {
        awaiting = false;
        awaitingSince = 0;
    }

    /** A spoken request's send failed before its run started (e.g. the free model check): stop waiting on it. */
    static void voiceSendFailed(String chat) {
        if (ses == null || chat == null || !ses.id.equals(chat)) return;
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            main.post(() -> voiceSendFailed(chat));
            return;
        }
        if (!awaiting) return;
        clearAwaiting();
        log("voice send failed before a run started");
        status();
    }

    private static long toldAt;

    /** One short progress line while an agent works on a long job, unless paused, a card waits or someone speaks. */
    private static void maybeProgress(long now) {
        if (ses == null) return;
        if (!ses.running && !awaiting) {
            progress.idle(now);
            return;
        }
        if (!ses.running || held || taskPaused || HandBack.taken() || !liveSound(app)) return;
        if (reading != null) {
            if (reading.active(now)) return;
            reading = null;
        }
        boolean voiceBusy = midTurn() || (phone && (LiveTalk.listening() || LiveTalk.holding())) || (!phone && saying.length() > 0);
        if (voiceBusy) {
            progress.active(now); // the quiet spell starts again once speech (or the person) ends
            return;
        }
        MayaService svc = MayaService.get();
        Bubble b = svc == null ? null : svc.bubble();
        boolean card = b != null && b.pendingCardId() != null;
        List<LiveProgress.Step> steps = liveSteps(ses);
        if (!progress.due(now, ses.running, taskPaused, card, midTurn(), liveSound(app),
                LiveProgress.latestStage(steps))) return;
        String line = progress.next(steps, now);
        if (!line.isEmpty()) tell(AGENT + line);
    }

    /** The current turn's last few steps, reduced to safe everyday words for a progress line. */
    private static List<LiveProgress.Step> liveSteps(Sessions.Session s) {
        List<LiveProgress.Step> out = new ArrayList<>();
        for (int i = s.messages.size() - 1; i >= 0 && out.size() < 4; i--) {
            Sessions.Msg m = s.messages.get(i);
            if (m.kind == Bubble.Kind.USER) break;
            if (m.kind != Bubble.Kind.STEP || m.work == null) continue;
            Work w = m.work;
            String key = i + "|" + w.id + "|" + w.version + "|" + w.running + "|" + w.past + "|" + w.now;
            LiveProgress.Step step = LiveProgress.describe(key, w.kind, w.tool, w.past, w.now, w.sub,
                    w.detail("url"), w.detail("out"), w.running, w.failed);
            if (step != null) out.add(0, step);
        }
        return out;
    }

    private static long tell(String text) {
        long now = SystemClock.elapsedRealtime();
        lastActivity = now;
        long seq = 0;
        if (phone) {
            LiveTalk.say(text.startsWith(AGENT) ? text.substring(AGENT.length()) : text);
            if (liveSound(app)) {
                progress.spoke(now);
                seq = order.promptSpoken();
            }
            return seq;
        }
        if (text.startsWith(AGENT) && !liveSound(app)) return 0; // silent live voice: the answer is in the chat
        progress.spoke(now);
        seq = order.promptSpoken();
        staleSaying = hushed = false;
        // after hush: the new answer is audible, once nothing of a stopped one is still coming
        if (web != null) web.evaluateJavascript("sound(" + liveSound(app) + "); next()", null);
        final long toldSeq = seq;
        final String voiceText = text;
        if (!connected || thread == null || held) {
            log("to voice: queued");
            if (held) pending.clear(); // (only the latest is said later; all of it is in the chat)
            pending.add(voiceText);
            return toldSeq;
        }
        log("to voice");
        toldAt = lastActivity;
        final String t = thread;
        final int asked = Hush.count();
        new Thread(() -> {
            try {
                if (Hush.stale(asked)) return; // (stopped before it was handed over)
                JSONObject r = CodexDictation.request("thread/realtime/appendText", new JSONObject()
                        .put("threadId", t).put("role", "user").put("text", voiceText), 15_000);
                if (r.has("error")) throw new Exception(r.getJSONObject("error").optString("message"));
            } catch (Exception e) {
                final String msg = e.getMessage();
                log("to voice failed");
                main.post(() -> {
                    if (owns(t)) end(app.getString(R.string.dictation_chatgpt_error, msg), "voice send");
                });
            }
        }, "codex-live-text").start();
        return toldSeq;
    }

    /** The user's speech began: snapshot the prompt and card that came last before it (once per utterance). */
    private static void speechBegins() {
        if (!speechOpen) {
            order.begin();
            speechOpen = true;
        }
    }

    /** Whether this utterance may answer the card showing now (not one shown or spoken after it began). */
    private static boolean cardAllowed() {
        return order.answersCard(cardShownAt, cardPromptAt);
    }

    // ------------------------------------------------------------------ the voice → the chat

    /** From Codex's app server (its reader thread): every notification about this call's conversation. */
    static void notification(String method, JSONObject p) {
        if (!method.equals("thread/realtime/outputAudio/delta") && !method.endsWith("transcript/delta")) {
            log("server " + method); // (not what it carries: it can be what was said)
        }
        switch (method) {
            case "thread/realtime/sdp": {
                final String sdp = p.optString("sdp");
                main.post(() -> {
                    if (web != null) web.evaluateJavascript("answer(" + JSONObject.quote(sdp) + ")", null);
                });
                break;
            }
            case "thread/realtime/itemAdded": { // the voice handed something off: taken like anything said
                JSONObject item = p.optJSONObject("item");
                if (item == null || !"handoff_request".equals(item.optString("type"))) break;
                final String words = item.optString("input_transcript").trim();
                main.post(() -> {
                    if (ses == null || held || taskPaused) return;
                    if (heard.length() == 0 && !sent) heard.append(words);
                    utterance("hand-off");
                });
                break;
            }
            case "thread/realtime/transcript/delta": {
                final boolean user = !"assistant".equals(p.optString("role"));
                final String d = p.optString("delta");
                main.post(() -> {
                    if (ses == null || held || taskPaused) return;
                    long now = SystemClock.elapsedRealtime();
                    lastActivity = now;
                    if (user) {
                        if (lateTranscript) return; // late words of an utterance the watchdog already used
                        if (sent) { // a new utterance
                            sent = false;
                            heard.setLength(0);
                            heardDone = false;
                            speechOpen = false;
                        }
                        if (heardDone && heard.length() > 0 && !d.isEmpty() && !Character.isWhitespace(d.charAt(0))) {
                            heard.append(' '); // new words after the recogniser ended first join the held words
                        }
                        staleSaying = false;
                        if (hushed && web != null) { // the person speaks: the voice's answer to this is new
                            hushed = false;
                            web.evaluateJavascript("next()", null);
                        }
                        speechBegins();
                        heard.append(d);
                        heardDone = false;
                        lastHeard = now;
                    } else {
                        if (staleSaying) return;
                        saying.append(d);
                    }
                    // the voice's words are marked as in the chat: in the bar's one line they looked like the
                    // user's own, as if the speech recognition had picked up the reply (issue #65)
                    String line = clean(user ? heard : saying);
                    if (!user && !line.isEmpty()) line = VOICE_MARK + line;
                    for (Ui u : new ArrayList<>(uis)) u.onLine(line);
                    status();
                });
                break;
            }
            case "thread/realtime/transcript/done": {
                final boolean user = !"assistant".equals(p.optString("role"));
                final String text = p.optString("text").trim();
                main.post(() -> {
                    if (ses == null) return;
                    if (user) {
                        if (lateTranscript) { // the watchdog already used this utterance: its late final does nothing
                            lateTranscript = false;
                            heard.setLength(0);
                            line("");
                            status();
                            return;
                        }
                        if (!sent && !held && !taskPaused) {
                            speechBegins();
                            if (heard.length() == 0) heard.append(text);
                            if (!heardDone) lastHeard = SystemClock.elapsedRealtime();
                            heardDone = true;
                            if (shortQuestionAnswer(clean(heard))) utterance("turn done");
                        }
                        return;
                    }
                    saying.setLength(0);
                    if (staleSaying) { // (the stopped answer's own end)
                        staleSaying = false;
                        status();
                        return;
                    }
                    if (!text.isEmpty()) ChatHub.get(app).note(ses, Bubble.Kind.MAYA, VOICE_MARK + text);
                    // in the chat now: the bar's line goes, or it stayed under "Listening…" as if the user said it
                    if (heard.length() == 0 || sent) for (Ui u : new ArrayList<>(uis)) u.onLine("");
                    status();
                });
                break;
            }
            case "thread/realtime/error": {
                final String msg = p.optString("message");
                main.post(() -> {
                    if (ses != null) end(CodexDictation.voiceError(app, msg), "voice error");
                });
                break;
            }
            case "thread/realtime/closed":
                main.post(() -> {
                    if (ses != null) end(null, "call closed");
                });
                break;
        }
    }

    // ------------------------------------------------------------------ from LiveTalk (the phone's own voice)

    /** The bar's line. */
    static void line(String text) {
        for (Ui u : new ArrayList<>(uis)) u.onLine(text);
    }

    static void level(float v) {
        for (Ui u : new ArrayList<>(uis)) u.onLevel(v);
    }

    /** The words heard so far in this turn ("": none after all). */
    static void hearing(String text) {
        if (ses == null) return;
        heard.setLength(0);
        heard.append(text);
        heardDone = false;
        sent = false;
        if (text == null || text.isEmpty()) speechOpen = false;
        else speechBegins();
        lastHeard = SystemClock.elapsedRealtime();
        if (!text.isEmpty()) lastActivity = lastHeard;
        line(clean(text));
        status();
    }

    static void heardSpeech(long at) {
        if (ses == null) return;
        speechBegins();
        lastActivity = Math.max(lastActivity, at);
    }

    static void keepDuringJob(String words, long at) {
        keptWords.add(words, at > 0 ? at : SystemClock.elapsedRealtime());
    }

    private static void flushJobWords(Sessions.Session s, boolean flush, boolean mayStart) {
        long now = SystemClock.elapsedRealtime();
        String note;
        while ((note = keptWords.takeNote(now, flush)) != null) ChatHub.get(app).liveJobNote(s, note, mayStart);
    }

    static boolean offerKeptAnswer(String card) {
        Sessions.Session s = ses;
        MayaService svc = MayaService.get();
        Bubble b = svc == null ? null : svc.bubble();
        if (s == null || held || taskPaused || Triggers.locked(app) || b == null || b.pendingChat() != s
                || !card.equals(b.pendingCardId())) return false;
        offeredCard = card;
        List<String> options = questionOptions(b);
        if (options == null) return false;
        String words = b.pendingHandsOn() ? null : keptWords.takeAnswer(SystemClock.elapsedRealtime(), b.pendingAction(),
                b.pendingConfirmText(), options);
        boolean answered = words != null && b.answerQuestionWords(card, words, CardAnswer.Origin.SPOKEN);
        if (words != null && !answered) ChatHub.get(app).liveJobNote(s, words, false);
        if (s.running) flushJobWords(s, true, false);
        return answered;
    }

    /** A short complete answer to the waiting question goes at once, without the hold. */
    private static boolean shortQuestionAnswer(String words) {
        if (ses == null) return false;
        MayaService svc = MayaService.get();
        Bubble b = svc == null ? null : svc.bubble();
        if (b == null || b.pendingChat() != ses || questionOptions(b) == null) return false;
        return LiveHold.shortAnswer(words, b.pendingOptions());
    }

    /** All the person said this turn: to the chat, or the card's answer. */
    static void heardAll(String text) {
        hearing(text);
        utterance("phone");
    }

    /** Words heard but not sent (the microphone closes over them) wait in the chat's message box. */
    static void keepHeard() {
        String words = clean(heard);
        if (ses != null && !sent && !words.isEmpty()) keep(ses, words);
        heard.setLength(0);
    }

    private static void keep(Sessions.Session s, String words) {
        s.unsent = s.unsent == null || s.unsent.isEmpty() ? words : s.unsent + "\n" + words;
        ChatHub.get(app).changed();
    }

    /** A plain message about the call itself, in its chat (a note, never a work step or card). */
    static void tellInChat(String text) {
        if (ses != null) ChatHub.get(app).note(ses, Bubble.Kind.NOTE, text);
    }

    /** Speaks one short line during an active live voice call for this chat (e.g. unclear queued request). */
    static void sayShort(Sessions.Session s, String line) {
        if (s == null || ses != s || line == null || line.isEmpty()) return;
        tell(AGENT + line);
    }

    /** The live bar was tapped: resumes a paused task (both providers), or interrupts the phone's voice. */
    static void tapped() {
        if (ses == null) return;
        stopSpeech(); // the person tapped the live bar: stop what is being said now
        if (taskPaused) {
            if (!HandBack.taken()) resumedByTap(); // (control is handed back only with Done, Yes or the words)
            return;
        }
        if (held) { // a tap on the bubble or live bar listens again
            hold(false, "tap");
            return;
        }
        if (!phone) return;
        LiveTalk.tap(app, ses, awaiting);
    }

    /** The user finished saying something (main thread): it goes to the chat, as if typed. */
    private static void utterance(String why) {
        Sessions.Session s = ses;
        String words = clean(heard);
        if (s == null || held || sent || words.isEmpty() || !LiveTurns.sendsWordsWhilePaused(taskPaused)) return;
        if (endIfBlocked()) return;
        speechBegins();
        if (!order.take()) return; // one finished utterance is used once
        speechOpen = false;
        heardDone = false;
        long now = SystemClock.elapsedRealtime();
        progress.active(now);
        syncCardState(s);
        boolean cardUp = cardSeen != null;
        if (cardUp) reading = null; // a card that shows ends the read-more offer
        if (reading != null && !cardUp && LiveSpeech.wantsMore(words) && reading.active(now)
                && order.readMore(reading.promptAt)) {
            log("voice reads the next part");
            lastActivity = now;
            sent = true; // this utterance is used: a late final transcript does nothing
            lateTranscript = !phone && "pause".equals(why);
            heard.setLength(0);
            line("");
            reading.fresh(now);
            String part = reading.nextPart();
            String offer = reading.hasMore() ? " " + app.getString(R.string.maya_live_read_more_offer) : "";
            long seq = tell(AGENT + part + offer);
            if (seq > 0) reading.promptAt = seq;
            status();
            return;
        }
        reading = null; // anything else is a normal message
        if (cardUp && (phone ? LiveTalk.answerable(app, s) : ChatHub.questionOpen(s))) {
            lastActivity = SystemClock.elapsedRealtime();
            sent = true;
            heard.setLength(0);
            line("");
            if (order.answersCard(cardShownAt, 0)) answerQuestion(s, words);
            else {
                keepDuringJob(words, lastHeard);
                offerKeptAnswer(cardSeen);
            }
            status();
            return;
        }
        if (phone && LiveTalk.card(app, s) != null) { // a card came up meanwhile: only a tap answers it
            log("a card waits: the words stay in the box");
            keepHeard();
            sent = true;
            line("");
            status();
            return;
        }
        if (!cardUp && (s.running || awaiting)) {
            keepDuringJob(words, lastHeard);
            sent = true;
            heard.setLength(0);
            line("");
            status();
            return;
        }
        sent = awaiting = true;
        awaitingSince = SystemClock.elapsedRealtime();
        lastActivity = awaitingSince;
        log("to chat (" + why + ")");
        for (Ui u : new ArrayList<>(uis)) u.onLine("");
        if (!phone && cardUp && !cardAllowed()) {
            log("voice words began before the card: not an answer");
            if (s.running) ChatHub.get(app).enqueueSpokenDuringJob(s, words);
            else keep(s, words);
            sent = true;
            heard.setLength(0);
            clearAwaiting();
            status();
            return;
        }
        if (!phone && cardUp && answerCard(s, words)) {
            sent = true;
            heard.setLength(0);
            clearAwaiting();
            status();
            return;
        }
        // a new task, or a note for the one under way; cards and Guard work as always
        heard.setLength(0);
        boolean wasCut = lastCut != null && !lastCut.isEmpty();
        boolean cutNow = LiveHold.clearlyUnfinished(words);
        String err = ChatHub.get(app).sendSpokenByVoice(s, words, wasCut ? lastCut : null);
        if (err != null) {
            log("to chat failed");
            clearAwaiting();
            // (what was said isn't lost: it waits in the chat's message box, as typed words would)
            keep(s, words);
            ChatHub.get(app).note(s, Bubble.Kind.ERROR, err);
            tell(AGENT + "That didn't start: " + err);
        } else if (wasCut) {
            lastCut = cutNow ? LiveHold.join(lastCut, words) : null;
        } else if (cutNow) {
            lastCut = words;
        }
        status();
    }

    // ------------------------------------------------- answering a card out loud

    /** The owner tapped "Say it again" on a question card: restart live listening when the card can be answered. */
    static void listenAgainForCard(Sessions.Session chat) {
        if (ses == null || app == null || !phone) return;
        if (chat != null && chat != ses) return;
        if (held || taskPaused) return;
        LiveTalk.listenAgainForCard(app, ses, awaiting);
    }

    /** The answers of the question the agent asked with the ask tool, or null: every other card stays as it is. */
    static List<String> questionOptions(Bubble b) {
        if (b == null) return null;
        List<String> options = b.pendingOptions();
        return LiveHold.question(b.pendingAction(), options) ? options : null;
    }

    /** Every understandable utterance answers the question, including the user's own words. */
    private static void answerQuestion(Sessions.Session s, String words) {
        MayaService svc = MayaService.get();
        Bubble b = svc == null ? null : svc.bubble();
        String card = b == null || b.pendingChat() != s ? null : b.pendingCardId();
        List<String> options = card == null ? null : questionOptions(b);
        if (options == null) return;
        if (AskRules.noise(words)) tell(AGENT + app.getString(R.string.ask_say_or_tap));
        else if (!b.answerQuestionWords(card, words, CardAnswer.Origin.SPOKEN)) keep(s, words);
    }

    /**
     * ChatGPT's voice only: a question can be answered by speaking, but every approval card still takes a tap.
     * Returns whether the words were taken (or the user is asked to tap), so they don't go to the chat.
     */
    private static boolean answerCard(Sessions.Session s, String words) {
        MayaService svc = MayaService.get();
        Bubble b = svc == null ? null : svc.bubble();
        if (b == null || b.pendingChat() != s) return false;
        String cardId = b.pendingCardId();
        if (cardId == null) return false;
        if (questionOptions(b) != null) {
            answerQuestion(s, words);
            return true;
        }
        log("voice tap required");
        tell(AGENT + (b.pendingAction() == MayaCards.Action.LINUX_TOOLS
                ? app.getString(R.string.linux_tools_tap_only) : VoiceAnswers.TAP_PLEASE));
        return true;
    }

    private static String clean(CharSequence s) {
        return s.toString().replaceAll("\\s+", " ").trim();
    }

    // ------------------------------------------------------------------ the call (WebView)

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private static void openPage() {
        placed = SystemClock.elapsedRealtime();
        web = new WebView(app);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setMediaPlaybackRequiresUserGesture(false);
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(PermissionRequest r) {
                boolean ok = ses != null && !held && !endIfBlocked();
                log("page asks for the microphone: " + (ok ? "granted" : "denied"));
                if (ok) r.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
                else r.deny();
            }

            @Override
            public boolean onConsoleMessage(android.webkit.ConsoleMessage m) {
                log("console " + m.messageLevel() + ", line " + m.lineNumber());
                return true;
            }
        });
        final WebView mine = web;
        web.addJavascriptInterface(new Object() {
            @JavascriptInterface
            public void offer(String sdp) {
                CodexLive.log("page: offer ready");
                new Thread(() -> startCall(mine, sdp), "codex-live-call").start();
            }

            /** The page couldn't open the microphone itself: Maya records instead (see pull). */
            @JavascriptInterface
            public boolean ownMic() {
                boolean ok = web == mine && startCapture(mine);
                CodexLive.log("Maya's own recording (fallback): " + (ok ? "on" : "failed"));
                return ok;
            }

            /** The next bit of Maya's recording (16-bit mono, 16 kHz) as base64; "" when there's none yet. */
            @JavascriptInterface
            public String pull(int bytes) {
                return web == mine && !held && !taskPaused ? android.util.Base64.encodeToString(pullCapture(bytes), android.util.Base64.NO_WRAP) : "";
            }

            /** Loudness of the microphone or the voice (0..1), for the bar's waveform; voice: the voice is audible. */
            @JavascriptInterface
            public void level(float v, boolean voice) {
                main.post(() -> {
                    if (web != mine) return;
                    if (voice) lastAudible = SystemClock.elapsedRealtime();
                    if (voice != audible) {
                        audible = voice;
                        // the voice's level dips between words: Speaking… holds a moment instead of flickering
                        if (!voice) main.postDelayed(CodexLive::status, SPEAKING_HOLD_MS + 50);
                        CodexLive.log("voice " + (voice ? "audible" : "quiet"));
                        status();
                    }
                    for (Ui u : new ArrayList<>(uis)) u.onLevel(v);
                });
            }

            /** A line for the log from the page (states, events on the call's data channel). */
            @JavascriptInterface
            public void log(String what) {
                CodexLive.log("page " + clip(what, 400)); // also after End (the hang-up's own lines)
            }

            @JavascriptInterface
            public void connected() {
                main.post(() -> {
                    if (web != mine || connected) return; // reported by more than one event
                    connected = true;
                    web.evaluateJavascript("sound(" + liveSound(app) + ")", null);
                    if (taskPaused) web.evaluateJavascript("taskPause(true)", null);
                    lastActivity = SystemClock.elapsedRealtime();
                    List<String> waiting = new ArrayList<>(pending);
                    pending.clear();
                    for (String t : waiting) tell(t);
                    ChatHub.get(app).changed();
                    status();
                });
            }

            @JavascriptInterface
            public void failed(String why) {
                CodexLive.log("page failed");
                main.post(() -> {
                    if (web != mine) return;
                    if ("microphone".equals(why)) end(app.getString(Voice.micAllowed(app)
                            ? R.string.maya_live_ended_mic : R.string.maya_live_needs_mic), "page microphone");
                    else end(app.getString(R.string.dictation_chatgpt_error,
                            "the connection failed".equals(why) ? app.getString(R.string.dictation_connection_failed) : why),
                            "page failed");
                });
            }
        }, "Maya");
        web.loadDataWithBaseURL("https://maya.local/", pageWithSound(PAGE, liveSound(app)), "text/html", "utf-8", null);
    }

    /** The call page starts with live voice's stored sound setting before its track plays. */
    static String pageWithSound(String page, boolean soundOn) {
        return page.replace("__SOUND__", Boolean.toString(soundOn));
    }

    /** Codex places the call with ChatGPT on a conversation of its own; the answer comes back as a notification. */
    private static void startCall(WebView page, String sdp) {
        try {
            CodexDictation.ensureServer(app);
            String t = CodexDictation.newThread();
            if (web != page) return; // ended meanwhile
            thread = t;
            log("call: thread " + t + ", codex " + CodexDictation.serverAgent + ", maya " + BuildInfo.VERSION);
            JSONObject r = CodexDictation.request("thread/realtime/start", new JSONObject()
                    .put("threadId", t)
                    .put("transport", new JSONObject().put("type", "webrtc").put("sdp", sdp))
                    .put("version", "v3")
                    .put("outputModality", "audio")
                    .put("voice", Prefs.speechVoice(app))
                    .put("clientManagedHandoffs", true) // Codex's own turn is stopped: the chat does the work
                    .put("delegationAckFiller", false)
                    .put("prompt", PROMPT + " " + DateLine.now())
                    .put("includeStartupContext", false), 30_000);
            log("call: start " + (r.has("error") ? "refused" : "ok"));
            if (r.has("error")) throw new Exception(r.getJSONObject("error").optString("message"));
            if (!owns(t)) CodexDictation.request("thread/realtime/stop", new JSONObject().put("threadId", t), 5000); // ended meanwhile
        } catch (Exception e) {
            final String msg = e.getMessage();
            log("call failed: " + e.getClass().getSimpleName());
            main.post(() -> {
                if (web == page) end(app.getString(R.string.dictation_chatgpt_start_failed, msg)
                        + CodexDictation.about404(app, msg), "call start failed");
            });
        }
    }

    // ------------------------------------------------------------------ Maya's own recording (fallback)

    /** The recording under way: each has its own take, so a new one never keeps an old one's thread going. */
    private static final LiveMic ownMic = new LiveMic();
    private static final ArrayDeque<byte[]> chunks = new ArrayDeque<>();

    /** Echo-cancelled where the phone has it (voice-call source), so the voice doesn't hear itself. */
    private static boolean startCapture(WebView page) {
        if (held || taskPaused) return true; // (it starts once the chat is back or the task is resumed)
        if (!Voice.micAllowed(app) || block(app, true) != LiveTurns.Block.NONE) return false;
        final LiveMic.Take mine = ownMic.begin(() -> web == page && !held);
        if (mine == null) return true; // (on already, or held just now)
        int rate = 16000, ch = AudioFormat.CHANNEL_IN_MONO;
        int min = AudioRecord.getMinBufferSize(rate, ch, AudioFormat.ENCODING_PCM_16BIT);
        final AudioRecord r;
        try {
            r = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, rate, ch, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, rate));
            if (r.getState() != AudioRecord.STATE_INITIALIZED) {
                r.release();
                return captureFailed(mine);
            }
            if (android.media.audiofx.AcousticEchoCanceler.isAvailable()) {
                android.media.audiofx.AcousticEchoCanceler aec = android.media.audiofx.AcousticEchoCanceler.create(r.getAudioSessionId());
                if (aec != null) aec.setEnabled(true);
                log("fallback recording: echo canceller " + (aec != null));
            }
            if (!ownMic.goesOn(mine)) { // (held or ended while it opened)
                ownMic.done(mine);
                r.release();
                return true;
            }
            r.startRecording();
        } catch (Exception e) {
            log("fallback recording failed: " + e.getClass().getSimpleName());
            return captureFailed(mine);
        }
        synchronized (chunks) {
            chunks.clear();
        }
        new Thread(() -> {
            byte[] buf = new byte[1280]; // 40 ms
            while (ownMic.goesOn(mine)) {
                int n = r.read(buf, 0, buf.length);
                if (n < 0 || !ownMic.goesOn(mine)) break;
                if (n == 0) continue;
                synchronized (chunks) {
                    chunks.add(java.util.Arrays.copyOf(buf, n));
                    while (chunks.size() > 125) chunks.poll(); // keep 5 s at most
                }
            }
            ownMic.done(mine);
            try {
                r.stop();
            } catch (Exception ignored) {
            }
            r.release();
            log("fallback recording released");
        }, "codex-live-mic").start();
        return true;
    }

    /** It couldn't open. True if the chat was held meanwhile: it's tried again once the chat is back. */
    private static boolean captureFailed(LiveMic.Take mine) {
        boolean waits = !ownMic.goesOn(mine);
        ownMic.done(mine);
        return waits;
    }

    private static byte[] pullCapture(int max) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(max);
        synchronized (chunks) {
            while (!chunks.isEmpty() && out.size() + chunks.peek().length <= max) {
                byte[] c = chunks.poll();
                out.write(c, 0, c.length);
            }
        }
        return out.toByteArray();
    }

    private static void stopCapture() {
        ownMic.stop();
        synchronized (chunks) {
            chunks.clear();
        }
    }

    /**
     * The phone side of the call: the microphone with the WebView's own echo cancellation (it knows what it plays,
     * so the user can talk over the voice), or Maya's recording when the WebView can't open it; the voice plays aloud.
     * It logs its states and the data channel's events through Maya.log.
     */
    private static final String PAGE = "<!doctype html><html><body><audio id=out autoplay></audio><script>\n"
            + "let pc, dc, ctx, mic, timer, stats, sender, own = false, held = false, taskOff = false, soundOn = __SOUND__, stale = false, fresh = false, quietAt = 0, heard = () => 0;\n"
            + "const MIC = {audio: {echoCancellation: true, noiseSuppression: true, autoGainControl: true}};\n"
            + "const L = s => { try { Maya.log(s); } catch (e) {} };\n"
            + "function meter(stream) {\n"
            + "  const an = ctx.createAnalyser(); an.fftSize = 1024; ctx.createMediaStreamSource(stream).connect(an);\n"
            + "  const buf = new Float32Array(an.fftSize);\n"
            + "  return () => { an.getFloatTimeDomainData(buf); let m = 0; for (const v of buf) m = Math.max(m, Math.abs(v)); return m; };\n"
            + "}\n"
            + "async function ownTrack() {\n" // Maya's recording played into the call, resampled to the page's rate
            + "  own = true;\n"
            + "  if (!Maya.ownMic()) throw new Error('microphone');\n"
            + "  const ratio = 16000 / ctx.sampleRate;\n"
            + "  L('fallback: page rate ' + ctx.sampleRate);\n"
            + "  const proc = ctx.createScriptProcessor(1024, 1, 1), dest = ctx.createMediaStreamDestination();\n"
            + "  const idle = ctx.createConstantSource(); idle.offset.value = 0; idle.connect(proc); idle.start();\n"
            + "  let fifo = new Float32Array(0), pos = 0;\n"
            + "  proc.onaudioprocess = e => {\n"
            + "    const out = e.outputBuffer.getChannelData(0); out.fill(0);\n"
            + "    const bin = atob(Maya.pull(6400));\n"
            + "    if (bin.length > 1) {\n"
            + "      const add = new Float32Array(bin.length >> 1);\n"
            + "      for (let i = 0; i < add.length; i++) { let v = bin.charCodeAt(2 * i) | (bin.charCodeAt(2 * i + 1) << 8); if (v > 32767) v -= 65536; add[i] = v / 32768; }\n"
            + "      const f = new Float32Array(fifo.length + add.length); f.set(fifo); f.set(add, fifo.length); fifo = f;\n"
            + "    }\n"
            + "    const need = Math.ceil(out.length * ratio + pos) + 2;\n"
            + "    if (fifo.length < need) return;\n"
            + "    for (let i = 0; i < out.length; i++) { const x = i * ratio + pos, k = x | 0, t = x - k; out[i] = fifo[k] * (1 - t) + fifo[k + 1] * t; }\n"
            + "    const end = out.length * ratio + pos, used = Math.floor(end); pos = end - used; fifo = fifo.subarray(used);\n"
            + "    if (fifo.length > 16000) fifo = fifo.subarray(fifo.length - 4000);\n" // fell behind: stay live
            + "  };\n"
            + "  proc.connect(dest);\n"
            + "  return dest.stream;\n"
            + "}\n"
            + "async function start() {\n"
            + "  try {\n"
            + "    ctx = new AudioContext(); await ctx.resume().catch(() => {});\n"
            + "    L('audio context ' + ctx.state + ', ' + ctx.sampleRate + ' Hz');\n"
            + "    let stream;\n"
            + "    try {\n"
            + "      stream = mic = await navigator.mediaDevices.getUserMedia(MIC);\n"
            + "      const t = stream.getAudioTracks()[0];\n"
            + "      L('mic: ' + t.label + ' ' + JSON.stringify(t.getSettings ? t.getSettings() : {}));\n"
            + "      t.onended = () => L('mic track ended'); t.onmute = () => L('mic track muted'); t.onunmute = () => L('mic track unmuted');\n"
            + "    } catch (e) { L('getUserMedia failed: ' + (e && e.name) + ' ' + (e && e.message)); stream = await ownTrack(); }\n"
            + "    heard = meter(stream);\n"
            + "    if ((held || taskOff) && mic) mic.getTracks().forEach(t => t.stop());\n"
            + "    let said = () => 0, wasVoice = false;\n"
            + "    pc = new RTCPeerConnection();\n"
            + "    sender = pc.addTrack(stream.getAudioTracks()[0], stream);\n"
            + "    dc = pc.createDataChannel('oai-events');\n"
            + "    dc.onopen = () => { L('data channel open'); Maya.connected(); }; dc.onclose = () => L('data channel closed');\n"
            + "    dc.onmessage = m => { try { const j = JSON.parse(m.data), ty = j.type || '?';\n"
            + "      if (/delta|transcript\\.added|audio/.test(ty) && !/error/.test(ty)) return;\n"
            + "      L('dc ' + ty); } catch (e) { L('dc unreadable'); } };\n" // (the kind only: the rest can be what was said)
            + "    pc.ontrack = e => {\n"
            + "      L('remote track ' + e.track.kind + ', muted ' + e.track.muted);\n"
            + "      e.track.onunmute = () => L('remote track unmuted'); e.track.onmute = () => L('remote track muted');\n"
            + "      const s = e.streams[0] || new MediaStream([e.track]);\n"
            + "      const out = document.getElementById('out'); out.muted = held || !soundOn || stale; out.volume = 1; out.srcObject = s;\n"
            + "      out.onplaying = () => L('audio element playing'); out.onpause = () => L('audio element paused');\n"
            + "      out.play().then(() => L('audio element play ok')).catch(err => L('audio element play failed: ' + err));\n"
            + "      said = meter(s);\n"
            + "    };\n"
            + "    timer = setInterval(() => { const h = heard(), v = said(), voice = v > 0.02;\n"
            + "      drain(voice);\n"
            + "      Maya.level(Math.min(1, Math.max(h, v) * 3), voice); }, 70);\n"
            + "    let lastIn = 0, lastOut = 0;\n"
            + "    stats = setInterval(async () => { if (!pc) return; let a = '', b = '';\n"
            + "      (await pc.getStats()).forEach(r => { if (r.type === 'outbound-rtp' && r.kind === 'audio') a = 'sent ' + (r.bytesSent - lastOut) + ' B', lastOut = r.bytesSent;\n"
            + "        if (r.type === 'inbound-rtp' && r.kind === 'audio') b = 'got ' + (r.bytesReceived - lastIn) + ' B, level ' + (r.audioLevel || 0).toFixed(3), lastIn = r.bytesReceived; });\n"
            + "      L('rtp 10 s: ' + a + '; ' + b + '; mic peak ' + heard().toFixed(3)); }, 10000);\n"
            + "    pc.oniceconnectionstatechange = () => { L('ice ' + pc.iceConnectionState);\n"
            // some WebViews never report connectionState 'connected': the network connection or the data channel says it too
            + "      if (pc.iceConnectionState === 'connected' || pc.iceConnectionState === 'completed') Maya.connected(); };\n"
            + "    pc.onconnectionstatechange = () => {\n"
            + "      L('connection ' + pc.connectionState);\n"
            + "      if (pc.connectionState === 'connected') Maya.connected();\n"
            + "      else if (pc.connectionState === 'failed') Maya.failed('the connection failed');\n"
            + "    };\n"
            + "    await pc.setLocalDescription(await pc.createOffer());\n"
            + "    await new Promise(r => { if (pc.iceGatheringState === 'complete') r(); else { pc.onicegatheringstatechange = () => { if (pc.iceGatheringState === 'complete') r(); }; setTimeout(r, 1500); } });\n"
            + "    Maya.offer(pc.localDescription.sdp);\n"
            + "  } catch (e) { Maya.failed(String(e && e.message || e)); }\n"
            + "}\n"
            + "function answer(sdp) { L('answer received'); pc.setRemoteDescription({type: 'answer', sdp}).catch(e => Maya.failed(String(e.message || e))); }\n"
            + "function apply() { const out = document.getElementById('out'); if (out) out.muted = held || !soundOn || stale; }\n"
            + "function sound(on) { soundOn = on; apply(); }\n"
            // after a stop, something new was asked: sound returns once the stopped answer's audio has run out
            + "function next() { if (stale) { fresh = true; quietAt = 0; } else apply(); }\n"
            + "function drain(voice) { if (!stale || !fresh) return; if (voice) quietAt = 0; else if (!quietAt) quietAt = Date.now(); else if (Date.now() - quietAt >= 500) { stale = false; apply(); } }\n"
            + "function hush(busy) { if (busy) { stale = true; fresh = false; } try { if (dc && dc.readyState === 'open') dc.send(JSON.stringify({type: 'response.cancel'})); } catch (e) {} const out = document.getElementById('out'); if (out) out.muted = true; }\n"
            + "async function micOpen() {\n"
            + "  if (own) { if (!Maya.ownMic()) Maya.failed('microphone'); return; }\n"
            + "  if (!mic || !sender) return;\n" // (still starting)
            + "  try {\n"
            + "    const s = await navigator.mediaDevices.getUserMedia(MIC);\n"
            + "    if (held || taskOff || !pc) { s.getTracks().forEach(t => t.stop()); return; }\n"
            + "    mic.getTracks().forEach(t => t.stop()); mic = s;\n"
            + "    await sender.replaceTrack(s.getAudioTracks()[0]); heard = meter(s);\n"
            + "  } catch (e) { Maya.failed('microphone'); }\n"
            + "}\n"
            // the chat isn't in front (on) or is back: the microphone is let go and opened again, the voice is silent
            + "async function hold(on) {\n"
            + "  held = on;\n"
            + "  apply();\n"
            + "  if (on) { if (mic) mic.getTracks().forEach(t => t.stop()); return; }\n"
            + "  await micOpen();\n"
            + "}\n"
            + "async function taskPause(on) {\n"
            + "  taskOff = on;\n"
            + "  if (on) { if (mic) mic.getTracks().forEach(t => t.stop()); }\n"
            + "  else await micOpen();\n"
            + "}\n"
            + "function hangUp() {\n"
            + "  L('hang up');\n"
            + "  clearInterval(timer); clearInterval(stats);\n"
            + "  try { if (mic) mic.getTracks().forEach(t => t.stop()); } catch (e) {}\n"
            + "  held = true;\n" // (a microphone still opening is let go too)
            + "  try { if (pc) pc.close(); } catch (e) {}\n"
            + "  try { document.getElementById('out').srcObject = null; } catch (e) {}\n"
            + "  try { if (ctx) ctx.close(); } catch (e) {}\n"
            + "  L('hung up: microphone stopped');\n"
            + "}\n"
            + "start();\n"
            + "</script></body></html>";
}
