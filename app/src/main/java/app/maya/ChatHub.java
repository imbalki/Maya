package app.maya;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Chats shared by the app screens and the bubble. Runs on the main thread. */
final class ChatHub {
    interface Listener {
        void onChatsChanged();

        void onMessage(Sessions.Session ses, Sessions.Msg msg);
    }

    /** After this long with nothing from the agent, the run is given up on. */
    private static final long GIVE_UP_MS = 180000;
    /** A free OpenRouter model that has said nothing for this long gets the quick retry or choose-model card. */
    private static final long FREE_OPENROUTER_GIVE_UP_MS = 45_000;
    /** A model on the user's own computer can read for minutes before its first word (no GPU big enough). */
    private static final long LOCAL_GIVE_UP_MS = 15 * 60_000;
    static final String TOOL_PREFIX = "mcp__phone__";
    private static ChatHub instance;

    final Sessions sessions;
    final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Listener> listeners = new ArrayList<>();
    private final List<Sessions.Session> viewing = new ArrayList<>();
    private String flash;
    /** The chat whose reply the flash shows. */
    private Sessions.Session flashChat;
    /** Receives maya_procs / maya_recent / maya_transcript replies for the monitor screens. */
    interface MonitorListener {
        void onMonitor(JSONObject ev);
    }

    MonitorListener monitor;

    void onMonitorEvent(JSONObject ev) {
        if (monitor != null) monitor.onMonitor(ev);
    }

    /** Turn an existing Claude Code / Codex session into a Maya chat that continues it. */
    Sessions.Session adopt(String backend, String agentSessionId, String title) {
        Sessions.Session s = sessions.create(backend);
        s.wantsOwn = false; // (its agent's conversation is where it was started: the folder doesn't change under it)
        s.title = title == null ? "" : title;
        try {
            Helper.run(app, "adopt", s.id, backend, agentSessionId);
        } catch (Exception e) {
            add(s, Bubble.Kind.ERROR, e.getMessage());
        }
        add(s, Bubble.Kind.STEP, app.getString(R.string.hub_continuing, s.brainName()));
        changed();
        return s;
    }

    /** The line a scheduled run with nothing to report ends with (see Schedules.start): no notification then. */
    static final String QUIET = "[QUIET]";

    static synchronized ChatHub get(Context c) {
        if (instance == null) {
            instance = new ChatHub(c.getApplicationContext());
            instance.startUp(); // (with instance set: what it changes calls get() again, which must find this one)
        }
        return instance;
    }

    private ChatHub(Context app) {
        this.app = app;
        // (2.5.0: the team took over from sub-agents; switched off in Settings, its tools are off too)
        Prefs.carryTool(app, "delegate", "team", "team_change", "team_start");
        Prefs.carryTool(app, "subagents");
        sessions = new Sessions(app);
        // a chat still marked working when Maya starts was cut off: Android closed Maya (an update, low memory), and
        // its agent with it
        boolean permissionRevoked = RestartAutoResume.previousExitWasOneTime(app);
        long nowMs = System.currentTimeMillis();
        List<Sessions.Session> carryOn = new ArrayList<>();
        for (String id : Prefs.busyChats(app)) {
            Sessions.Session s = sessions.find(id);
            Prefs.setBusy(app, id, false);
            if (s == null) continue;
            s.interrupted = true;
            String line = permissionRevoked && RestartAutoResume.canAutoResume(true,
                    Prefs.restartAutoResumeAt(app, id), nowMs)
                    ? RestartAutoResume.carriedOnLine() : app.getString(R.string.hub_interrupted);
            sessions.add(s, Bubble.Kind.STEP, line, null);
            if (permissionRevoked && RestartAutoResume.canAutoResume(true, Prefs.restartAutoResumeAt(app, id), nowMs)) {
                Prefs.setRestartAutoResumeAt(app, id, nowMs);
                carryOn.add(s);
            }
        }
        if (!carryOn.isEmpty()) {
            main.post(() -> {
                for (Sessions.Session s : carryOn) {
                    if (sessions.find(s.id) == s && s.interrupted && !s.running) resume(s);
                }
            });
        }
    }

    /** Right after the hub is made (get): incognito chats go, and folders nobody has any more. */
    private void startUp() {
        // incognito chats don't outlive Maya: they go as any incognito chat's delete takes them, with what their agent
        // kept of them, their own folders and their attachments
        List<String> forgetting = new ArrayList<>();
        // (all of them as one group: one doesn't keep another's folder or attachments, a fork's say)
        for (Sessions.Session s : sessions.all) if (s.incognito) groupOf(s, deletingGroup);
        try {
            for (Sessions.Session s : new ArrayList<>(sessions.all)) {
                if (!s.incognito || sessions.find(s.id) == null) continue;
                forgetting.add(s.id); // its folder is the delete's to remove: it reads it first
                for (Sessions.Session h : new ArrayList<>(sessions.all)) if (h.parent.equals(s.id)) forgetting.add(h.id);
                delete(s, true, true);
            }
        } finally {
            deletingGroup.clear();
        }
        // and what an incognito chat deleted before left behind, its removal never confirmed (see PrivateLeft); not
        // the ones deleted just now, whose removal is under way
        for (PrivateLeft.Entry e : PrivateLeft.all(app)) {
            if (sessions.find(e.id) != null || forgetting.contains(e.id)) continue;
            forgetting.add(e.id);
            if (!PrivateLeft.isDone(app, e.id, "forget") && Linux.installed(app)) {
                try {
                    forget(e.id);
                } catch (Exception ignored) {
                }
            }
            if (!PrivateLeft.isDone(app, e.id, "folders")) removePrivateFolders(e.id, e.folders);
        }
        pruneLinux(forgetting);
        // sub-agents from before 2.5.0, when the team took over from them: nothing ends them any more, so they go
        // now (their reports went back long ago; Maya starts with none running)
        main.post(() -> {
            for (Sessions.Session s : new ArrayList<>(sessions.all)) if (!s.parent.isEmpty() && s.member.isEmpty()) delete(s);
        });
    }

    /**
     * Removes the folders in Maya's Linux of chats Maya no longer has (before 2.2.26 the 21st chat dropped the oldest,
     * but its folder stayed), once per version of Maya. Only when every chat was read, so one that failed to read
     * keeps its agent's session; chats being forgotten (incognito) keep theirs for their own delete, which reads it.
     */
    private void pruneLinux(List<String> forgetting) {
        if (!sessions.complete || sessions.all.isEmpty() || !Linux.installed(app)) return;
        if (Prefs.prunedFor(app) == BuildInfo.VERSION_CODE) return;
        StringBuilder ids = new StringBuilder();
        List<String> keep = new ArrayList<>(forgetting);
        for (Sessions.Session s : sessions.all) keep.add(s.id);
        for (String id : keep) {
            if (!id.matches("[0-9a-f]{12}")) return; // not one Maya made: better keep everything
            if (ids.length() > 0) ids.append(',');
            ids.append(id);
        }
        try {
            Helper.run(app, "prune", ids.toString());
            Prefs.setPrunedFor(app, BuildInfo.VERSION_CODE);
        } catch (Exception ignored) {
        }
    }

    /** A chat's name in the list; empty goes back to its first message's. */
    void rename(Sessions.Session ses, String title) {
        String t = title.trim().replace('\n', ' ');
        if (t.isEmpty()) { // as it was named: the first message the chat still has (it keeps its last 150)
            for (Sessions.Msg m : ses.messages) {
                if (m.kind != Bubble.Kind.USER) continue;
                t = Sessions.autoTitle(m.text, m.files);
                break;
            }
        }
        ses.title = t;
        sessions.save(ses);
        changed();
    }

    /** Pinned chats stay at the top of the list; pinning brings an archived chat back. */
    void setPinned(Sessions.Session ses, boolean on) {
        ses.pinned = on;
        if (on) ses.archived = false;
        if (on) ses.editCopy = false; // (taken back into use: see Session.editCopy)
        sessions.save(ses);
        changed();
    }

    /** An archived chat leaves the list, the bubble and sharing, and keeps its schedules and history. */
    void setArchived(Sessions.Session ses, boolean on) {
        if (on) giveUpWait(ses); // (Auto's wait for a free agent ends with it)
        ses.archived = on;
        if (!on) ses.editCopy = false; // (taken back into use: see Session.editCopy)
        if (on) ses.pinned = false;
        if (on && sessions.current == ses) { // the bubble shows the current chat: one that isn't archived
            for (Sessions.Session s : sessions.all) {
                if (s.archived) continue;
                sessions.select(s);
                break;
            }
        }
        sessions.save(ses);
        changed();
    }

    /** After a cut-off run or STOP_AFTER_ACTION: the agent checks what's done and goes on. */
    String resume(Sessions.Session ses) {
        if (ses == null || busy(ses)) return null; // (a double tap never sends a second time)
        if (ses.pendingFreeCheckFailed && ses.hasPendingFreeCheck()) {
            return retryPendingFreeCheck(ses);
        }
        boolean was = userSend;
        FreeModels.ContinuationRecord prevCont = sendingContinuation;
        userSend = true; // (the user's tap: in a chat set to Auto, Auto picks the route, and a limit hands it on)
        resuming = true;
        FreeModels.ContinuationRecord sessionCont = ses.hasPendingContinuation()
                ? new FreeModels.ContinuationRecord(ses.pendingContModel, ses.pendingContDone, ses.pendingContPrompt)
                : null;
        boolean useTroubleRetry = false;
        if (sessionCont == null && ses.hasRetryAfterModel()) {
            sessionCont = new FreeModels.ContinuationRecord(
                    ses.retryAfterModel, ses.retryAfterDone, ses.retryAfterPrompt);
            useTroubleRetry = true;
        }
        FreeModels.ContinuePlan plan = FreeModels.ContinuePlan.build(sessionCont, Lite.on(ses), ses.liteAsk);
        sendingContinuation = plan.continuation;
        try {
            String err = sendWithKind(FreeModels.SendGate.SenderKind.CONTINUE, ses,
                    app.getString(R.string.hub_resume_message), null, plan.prompt, false, false);
            if (err == null && useTroubleRetry) {
                ses.clearRetryAfterModel();
                sessions.save(ses);
            }
            return err;
        } finally {
            userSend = was;
            resuming = false;
            sendingContinuation = prevCont;
        }
    }

    /** While Continue sends (main thread): in a chat on Auto, the route it was on carries on when it can. */
    private boolean resuming;

    void addListener(Listener l) {
        if (!listeners.contains(l)) listeners.add(l);
    }

    void removeListener(Listener l) {
        listeners.remove(l);
    }

    /** The chat whose own screen (ChatActivity) is in front, or null. */
    private Sessions.Session onScreen;

    void setOnScreen(Sessions.Session ses, boolean on) {
        if (on) {
            onScreen = ses;
            if (pendingReturn != null && pendingReturn.chat.equals(ses.id)
                    && pendingReturn.surface == ReturnToChat.Surface.APP) pendingReturn = null;
        } else if (onScreen == ses) onScreen = null;
    }

    /**
     * This chat's own screen is in front with nothing over it (a sheet or dialog takes its window's focus, and the
     * card under it would not be seen): a card for it shows there, so the bubble's panel need not open over it.
     */
    boolean onScreen(Sessions.Session ses) {
        return ses != null && ses == onScreen;
    }

    /** This chat is the one in the full chat on screen. */
    boolean viewing(Sessions.Session ses) {
        return ses != null && viewing.contains(ses);
    }

    void setViewing(Sessions.Session ses, boolean on) {
        if (on) {
            viewing.add(ses);
            ses.unread = false;
        } else {
            viewing.remove(ses);
        }
        changed();
    }

    Sessions.Session create(String backend) {
        return create(backend, true);
    }

    /** A new chat; select: make it the one the bubble shows (a rule's chat doesn't take over the bubble). */
    Sessions.Session create(String backend, boolean select) {
        Sessions.Session s = sessions.create(backend, select);
        changed();
        return s;
    }

    /** A new chat from a New chat sheet, with Linux tools as its switch says (the others get the Settings default). */
    Sessions.Session create(String backend, boolean select, boolean dev) {
        Sessions.Session s = sessions.create(backend, select, dev);
        changed();
        return s;
    }

    void select(Sessions.Session s) {
        sessions.select(s);
        changed();
    }

    void delete(Sessions.Session s) {
        delete(s, false);
    }

    /**
     * withFolder: the chat's own folder goes too (the user's tick on the delete sheet). Without it the folder stays
     * unless it's empty, or the chat is incognito, which leaves nothing behind. Never a project folder, and never
     * one another chat works in.
     */
    void delete(Sessions.Session s, boolean withFolder) {
        delete(s, withFolder, false);
    }

    /** What the helper couldn't remove of the agents' records, from chats deleted together: shown once, as it came. */
    private final StringBuilder notForgotten = new StringBuilder();

    /**
     * Deletes a chat's folder in Linux with its agents' records of the conversation. What couldn't be removed is shown
     * as the helper wrote it down (forget-failed-<chat>, exit 3); nothing is tried again.
     */
    /** The chats whose forget runs now: one at a time for a chat (two would race on its folder). */
    private final java.util.Set<String> forgetRuns = java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    private void forget(final String id) {
        if (!forgetRuns.add(id)) return;
        try {
            forgetRun(id);
        } catch (RuntimeException e) {
            forgetRuns.remove(id);
            throw e;
        }
    }

    private void forgetRun(final String id) {
        Helper.run(app, code -> {
            forgetRuns.remove(id);
            if (code == 0) PrivateLeft.done(app, id, "forget"); // (an incognito chat's: confirmed gone)
            if (code != 3) return;
            java.io.File f = new java.io.File(Linux.root(app), "root/.maya/forget-failed-" + id);
            String said;
            try {
                said = new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8).trim();
            } catch (Exception e) { // (nothing written down: not a removal that failed)
                return;
            }
            f.delete();
            if (said.isEmpty()) return;
            if (said.length() > 2000) said = said.substring(0, 2000) + "…";
            final String text = said;
            main.post(() -> {
                boolean first = notForgotten.length() == 0;
                if (!first) notForgotten.append('\n');
                notForgotten.append(text);
                if (first) main.postDelayed(() -> { // (a chat's team members are deleted with it: one message for all)
                    android.widget.Toast.makeText(app, app.getString(R.string.delete_record_failed, notForgotten.toString()),
                            android.widget.Toast.LENGTH_LONG).show();
                    notForgotten.setLength(0);
                }, 1500);
            });
        }, "delete", id, "forget");
    }

    /**
     * forget: its agent's own records of the conversation go too (the user's choice on the delete sheet). An incognito
     * chat always forgets: its folder, with the ids its agent's records are found by, goes now, so nothing could
     * remove them later.
     */
    void delete(Sessions.Session s, boolean withFolder, boolean forget) {
        // a chat and its members and helpers go together: none of them keeps another's folder or attachments
        boolean outer = deletingGroup.isEmpty();
        if (outer) groupOf(s, deletingGroup);
        try {
            deleteOne(s, withFolder, forget);
        } finally {
            if (outer) deletingGroup.clear();
        }
    }

    /** The chats deleted together now (see delete): "another chat uses it" doesn't count them. Main thread. */
    private final java.util.Set<Sessions.Session> deletingGroup = new java.util.HashSet<>();

    /** A chat, its members and helpers, theirs, into the set. */
    private void groupOf(Sessions.Session s, java.util.Set<Sessions.Session> into) {
        if (!into.add(s)) return;
        for (Sessions.Session o : new ArrayList<>(sessions.all)) if (o.parent.equals(s.id)) groupOf(o, into);
    }

    private void deleteOne(Sessions.Session s, boolean withFolder, boolean forget) {
        // an incognito chat (or a member or helper of one) leaves nothing: what it has in Linux is listed until its
        // removal is confirmed (a backup leaves it out meanwhile, and the next start tries again), its attachments go
        Sessions.Session top = s.parent.isEmpty() ? s : sessions.find(s.parent);
        final boolean hidden = s.incognito || top != null && top.incognito;
        final boolean forgetAll = forget || hidden;
        List<String> privateFolders = new ArrayList<>();
        if (hidden) {
            // its own folder, only that: one an incognito fork still works in is handed to the fork (it goes with the
            // last of them); one a chat that isn't incognito works in stays
            if (s.ownFolder && FilePlaces.isOwnPath(s.folder)) {
                if (folderUsers(s) == 0) privateFolders.add(s.folder);
                else handFolder(s, s.folder);
            }
            // (and the one it made before it moved to a project: an incognito fork still there gets that one)
            if (FilePlaces.isOwnPath(s.madeFolder) && !s.madeFolder.equals(s.folder)) {
                if (!folderTaken(s, s.madeFolder)) privateFolders.add(s.madeFolder);
                else handFolder(s, s.madeFolder);
            }
            PrivateLeft.begin(app, s.id, privateFolders);
            dropAttachments(s);
        }
        final java.io.File own = hidden ? null : ownFolderOf(s);
        final boolean all = withFolder || s.incognito;
        final String rel = s.folder;
        savedFiles.remove(s.id);
        sendGate.deleted(s.id);
        clearGateFailures(s.id);
        FreeModels.cancelPendingCheck(s.id);
        ruleRuns.remove(s.id);
        s.clearPendingFreeCheck();
        s.clearPendingContinuation();
        FreeModels.clearChat(s.id);
        if (s.running) { // (stopped below; its end won't be heard of for a chat that's gone: over now, its screen with it)
            s.running = false;
            Prefs.setBusy(app, s.id, false);
            Background.close(app, s.id);
        }
        if (CodexLive.on(s)) CodexLive.end(null);
        StepLog.deleteChat(app, s.id);
        Routines.forget(s.id);
        LinuxFiles.cancel(s.id);
        try { // and what the Files screen was copying into the chat's own folders: they go with it
            LinuxFiles.cancelUnder(FilePlaces.chat(app, s.id));
        } catch (java.io.IOException ignored) {
        }
        // files sent to Linux tools stay if the chat says so (not an incognito one's: it leaves nothing behind)
        if (s.keepFiles && !s.incognito && s.parent.isEmpty() && Linux.installed(app)) LinuxFiles.keepAfterChat(app, s.id);
        try {
            if (forgetAll) forget(s.id);
            else Helper.run(app, "delete", s.id);
        } catch (Exception ignored) {
        }
        viewing.remove(s);
        Team.releaseApps(s.id);
        // (a team member's own folder is the user's work: it stays; one that only looked things up has a helper's)
        if (!s.parent.isEmpty() && s.dev && (s.member.isEmpty() || !s.works)) { // a helper's own folder goes with it
            final String dir = Helpers.folder(s.id);
            new Thread(() -> {
                try {
                    Linux.exec(app, "rm -rf " + dir, 30);
                } catch (Exception ignored) {
                }
            }).start();
        }
        if (s.parent.isEmpty()) { // its helpers and its team's members go with it
            for (Sessions.Session h : Helpers.of(this, s.id)) delete(h, false, forgetAll);
            for (Sessions.Session h : Team.all(this, s.id)) delete(h, false, forgetAll);
        }
        if (hidden) removePrivateFolders(s.id, privateFolders); // (after its run and its members' were stopped above)
        if (own != null) { // (after its run and its members' were stopped above: nothing writes into it any more)
            new Thread(() -> {
                if (!all) {
                    dropEmpty(own); // (only when no file is in it)
                    return;
                }
                try { // (inside Linux, as its other deletes: links in it aren't followed out of it)
                    String out = Linux.exec(app, "cd /root/.maya/work && rm -rf -- '" + rel.replace("'", "'\\''") + "'", 300);
                    if (!out.trim().endsWith("[exit 0]")) android.util.Log.w("Maya", "own folder not removed: " + out.trim());
                } catch (Exception e) {
                    android.util.Log.w("Maya", "own folder not removed: " + e.getMessage());
                }
            }, "own-folder").start();
        }
        sessions.remove(s);
        Schedules.cancelAll(app, s);
        Events.forget(app, s.id);
        McpServer.forget(s.id); // (its latest run's token, kept for Stop and the notes: one more for each chat otherwise)
        changed();
    }

    /** Sends a message. Returns an error text, or null when sent. */
    String send(final Sessions.Session ses, String text) {
        return send(ses, text, null);
    }

    /**
     * A message spoken in a live voice call: shown as the user's words, and the agent is told to begin its answer
     * with the result in one or two short sentences (so the call can read that first and offer the rest).
     */
    private static final String SPOKEN_ROOM = "\n\n(These words came through a microphone and may be someone else in the room or misheard. "
            + "If they make no sense or don't fit the job, use no tool: ask only \"Did you mean me?\" and wait for the answer.)";

    String sendSpokenByVoice(Sessions.Session ses, String text) {
        return sendSpokenByVoice(ses, text, null);
    }

    /** afterCut: the unfinished request just sent; these new words are added to it, not a new request. */
    String sendSpokenByVoice(Sessions.Session ses, String text, String afterCut) {
        clearRetryOnNewMessage(ses);
        ses.spokenAsk = true; // (spoken in live voice; set before send so a reply after the call ends still reads aloud)
        boolean was = userSend;
        userSend = true;
        String prevCaveat = spokenNote;
        spokenNote = SPOKEN_ROOM;
        try {
            switchNow(ses, false);
            boolean addition = afterCut != null && !afterCut.trim().isEmpty();
            String prompt = "[Live voice call] " + text
                    + (addition ? "\n\n(These are added words to my unfinished request \"" + afterCut.trim()
                    + "\": join them to that request; it is not a new task." : "")
                    + "\n\n(This message was spoken in a live voice call. Begin your answer with the result in one or"
                    + " two short sentences.)" + SPOKEN_ROOM;
            return sendWithKind(FreeModels.SendGate.SenderKind.USER, ses, text, null, prompt, false, false);
        } finally {
            spokenNote = prevCaveat;
            userSend = was;
        }
    }

    /** Caveat added to a running chat's spoken note only when the agent gets it, not shown in the chat. */
    private String spokenNote;
    private boolean autoLaunch;

    /** Sends a message with attachments (ids from Attachments); the helper fetches them before the agent runs. */
    String send(final Sessions.Session ses, String text, List<String> files) {
        clearRetryOnNewMessage(ses);
        boolean was = userSend;
        userSend = true; // (the user's own message: in a chat set to Auto, Auto picks where it goes)
        try {
            switchNow(ses, false); // (a pick that waited for the work to end: the user's next message is that end at the latest)
            String skill = ses.running ? null : Skills.prompt(app, ses.backend, text); // "/name …": a skill picked with /
            if (skill != null) return send(ses, text, files, skill, false, false);
            return send(ses, text, files, (String) null);
        } finally {
            userSend = was;
        }
    }

    /** A new message from the person makes any saved retry from an older model-trouble card stale at once. */
    void clearRetryOnNewMessage(Sessions.Session ses) {
        if (TroubleRetry.clearOnNewMessage(ses)) sessions.save(ses);
    }

    /** While a message of the user's own is sent (main thread): see Auto. */
    private boolean userSend;

    /**
     * A message with files in the chat's Linux tools (see LinuxFiles): the chat shows them as chips, the agent gets
     * where they are after the message (one path a line: a name can have spaces).
     */
    String send(final Sessions.Session ses, String text, List<String> files, List<String> linux) {
        clearRetryOnNewMessage(ses);
        if (linux == null || linux.isEmpty()) return send(ses, text, files);
        if (ses.running) return app.getString(R.string.hub_still_working_attachments);
        // A free-AI check is already running: queue this send whole, with the same prompt it would have had
        // (a /skill's instructions included) and its Linux paths, so replaying it is the exact same send.
        if (!replayingFromGate && sendGate.isChecking(ses.id)) {
            String skill = Skills.prompt(app, ses.backend, text);
            String forAgent = (skill != null ? skill : text.isEmpty() ? "Have a look at these files." : text)
                    + "\n\nFiles in Linux tools:\n" + android.text.TextUtils.join("\n", linux);
            sendingLinux = linux;
            boolean was = userSend;
            userSend = true;
            try {
                return send(ses, text, files, forAgent, false, false);
            } finally {
                sendingLinux = null;
                userSend = was;
            }
        }
        switchNow(ses, false);
        String skill = Skills.prompt(app, ses.backend, text);
        String forAgent = (skill != null ? skill : text.isEmpty() ? "Have a look at these files." : text)
                + "\n\nFiles in Linux tools:\n" + android.text.TextUtils.join("\n", linux);
        sendingLinux = linux; // (main thread: the message made in there takes them, before the chat hears of it)
        boolean was = userSend;
        userSend = true;
        try {
            return send(ses, text, files, forAgent, false, false);
        } finally {
            sendingLinux = null;
            userSend = was;
        }
    }

    private List<String> sendingLinux;
    private FreeModels.SendGate.SenderKind sendingKind;
    private boolean sendingQuiet;
    private boolean sendingShopLookUp;
    private String sendingShopBrowserSite;
    private boolean replayingFromGate;
    private boolean replayingBubbleShown;
    private ReturnToChat.Surface replayingReturnSurface;
    private FreeModels.SendGate.SenderKind replayingKind;
    private boolean replayingShopLookUp;
    private String replayingShopBrowserSite;
    private FreeModels.ContinuationRecord sendingContinuation;
    private FreeModels.ContinuationRecord replayingContinuation;
    /** Non-null only while {@link SendGate.Replay#prepareLaunch} is validating a saved send before persisting STARTING. */
    private FreeModels.SendGate.PreparedSend[] preparingOut;
    private final java.util.Set<String> ruleRuns = new java.util.HashSet<>();

    private String sendWithKind(FreeModels.SendGate.SenderKind kind, Sessions.Session ses, String text,
                                List<String> files, String prompt, boolean scheduled, boolean rule) {
        FreeModels.SendGate.SenderKind prev = sendingKind;
        sendingKind = kind;
        try {
            return send(ses, text, files, prompt, scheduled, rule);
        } finally {
            sendingKind = prev;
        }
    }

    /** A notification rule's run (see Triggers): the chat shows a short line, the agent gets the whole prompt. */
    String sendFromRule(Sessions.Session ses, String shown, String prompt) {
        return sendWithKind(FreeModels.SendGate.SenderKind.RULE, ses, shown, null, prompt, false, true);
    }

    /**
     * "Check again" in a rule's chat (see Triggers.recheck): the user's own run, but over other people's messages, so
     * without shell, files or web like a rule's.
     */
    String sendRecheck(Sessions.Session ses, String shown, String prompt) {
        return sendWithKind(FreeModels.SendGate.SenderKind.RECHECK, ses, shown, null, prompt, false, true);
    }

    /**
     * A scheduled task's run (see Schedules): the user's saved message, shown as theirs and marked "Scheduled", with
     * the chat's own settings (Linux tools included). The agent gets it with a line saying when and why it came.
     */
    String sendScheduled(Sessions.Session ses, String text, String prompt) {
        if (ses.running) return app.getString(R.string.schedule_skip_running);
        return sendWithKind(FreeModels.SendGate.SenderKind.SCHEDULED, ses, text, null, prompt, true, false);
    }

    /** A helper's one run (see Helpers): the chat shows its task, the agent gets it with the helper's rules. */
    String sendHelper(Sessions.Session ses, String shown, String prompt) {
        return sendWithKind(FreeModels.SendGate.SenderKind.HELPER, ses, shown, null, prompt, false, false);
    }

    /** A team's member is told something (see Team.tell): its chat shows the words, its agent gets them with who they are from. */
    String sendMember(Sessions.Session ses, String shown, List<String> files, String prompt) {
        return sendMember(ses, shown, files, prompt, null);
    }

    /** linux: files in Linux tools, chips on the member's message (the prompt has their paths). */
    String sendMember(Sessions.Session ses, String shown, List<String> files, String prompt, List<String> linux) {
        if (ses.running) return addNote(ses, shown); // (it gets it with its next step, as any chat does)
        if (linux == null || linux.isEmpty()) {
            return sendWithKind(FreeModels.SendGate.SenderKind.MEMBER, ses, shown, files, prompt, false, false);
        }
        sendingLinux = linux;
        try {
            return sendWithKind(FreeModels.SendGate.SenderKind.MEMBER, ses, shown, files, prompt, false, false);
        } finally {
            sendingLinux = null;
        }
    }

    /**
     * A message in a chat with a team, to the ones the user ticked (Team.LEADER and members' ids; none: the leader).
     * The leader gets it as any message; each member ticked gets it too, directly, and what it answers shows in the
     * chat. Without the leader the chat's own agent doesn't run: it hears of it with its next turn (Team.digest).
     */
    String sendTeam(final Sessions.Session ses, String text, List<String> files, List<String> linux, java.util.Collection<String> to) {
        clearRetryOnNewMessage(ses);
        Team t = ses.team;
        if (t == null || !ses.parent.isEmpty()) return send(ses, text, files, linux);
        List<Team.Member> members = new ArrayList<>();
        boolean leader = to == null || to.isEmpty() || to.contains(Team.LEADER);
        if (to != null) for (Team.Member m : t.members) if (to.contains(m.id)) members.add(m);
        if (members.isEmpty()) leader = true;
        StringBuilder names = new StringBuilder(leader ? app.getString(R.string.team_leader) : "");
        for (Team.Member m : members) names.append(names.length() > 0 ? ", " : "").append(m.name);
        boolean hasFiles = files != null && !files.isEmpty(), hasLinux = linux != null && !linux.isEmpty();
        if (text.isEmpty() && !hasFiles && !hasLinux) return null;
        // (the leader's agent too, when the message goes to it: it doesn't start while that agent is being updated)
        if (leader && !ses.running && AgentUpdates.updating(ses.backend))
            return app.getString(R.string.agent_being_updated, Account.nameOf(ses.backend));
        for (Team.Member m : members) { // checked before anything is sent: all of them get it, or none
            if (!SetupState.signedIn(app, m.agent)) return app.getString(R.string.team_not_signed_in, m.name, Account.nameOf(m.agent));
            if (AgentUpdates.updating(m.agent)) return app.getString(R.string.agent_being_updated, Account.nameOf(m.agent));
            Sessions.Session h = Team.session(this, ses.id, m.id);
            if (h != null && h.running && (hasFiles || hasLinux)) return app.getString(R.string.hub_still_working_attachments);
        }
        sendingTo = names.toString();
        sendingToLeader = leader;
        try {
            if (leader) {
                sendingAlso = members.isEmpty() ? null : names.substring(names.indexOf(", ") + 2);
                boolean note = ses.running;
                String err = send(ses, text, files, linux);
                if (err != null) return err;
                if (note && sendingAlso != null) { // (the leader works: the message is a note, which says it too)
                    synchronized (ses.notes) {
                        int i = ses.notes.size() - 1;
                        if (i >= 0) ses.notes.set(i, ses.notes.get(i) + "\n[This also went to " + sendingAlso
                                + " directly: what they answer shows in the chat, so don't pass it on to them.]");
                    }
                }
            } else { // only members: the chat shows the message, its own agent doesn't run
                // (the chat's folder first: the members' folders are in it, and they'd start in the shared workspace)
                settleOwn(ses, text, files);
                if (ses.archived) ses.archived = false;
                ses.carriedOn = 0; // (the user's word: the leader may carry on by itself again)
                sessions.add(ses, Bubble.Kind.USER, text, hasFiles ? new ArrayList<>(files) : null);
                Sessions.Msg um = ses.messages.get(ses.messages.size() - 1);
                um.to = sendingTo;
                um.toLeader = false;
                if (hasLinux) um.linux.addAll(linux);
                sessions.save(ses);
                for (Listener l : new ArrayList<>(listeners)) l.onMessage(ses, um);
            }
        } finally {
            sendingTo = null;
            sendingAlso = null;
        }
        StringBuilder errors = new StringBuilder();
        for (Team.Member m : members) {
            String err = Team.tell(this, ses, m, null, text, hasFiles ? new ArrayList<>(files) : null, hasLinux ? new ArrayList<>(linux) : null);
            if (err != null) errors.append(errors.length() > 0 ? "\n" : "").append(m.name).append(": ").append(err);
        }
        changed();
        // (the message is in the chat by now: what didn't reach a member is said there, not as an unsent message)
        if (errors.length() > 0) add(ses, Bubble.Kind.ERROR, errors.toString());
        return null;
    }

    /**
     * What the user writes in a chat (the chat screen, the bubble): a member's own chat gets it as a message ticked for
     * that member in the team's chat, a team's chat sends it to the ones in to (none: the leader), any other chat as it
     * is. files, linux, to: null for none. Returns an error text, or null when sent.
     */
    /** Where the latest sendFromUser/addNote on the main thread actually went (kept in box, waiting list, change…). */
    private JobWait.NotePlace lastNotePlace = JobWait.NotePlace.SENT;

    JobWait.NotePlace lastNotePlace() {
        return lastNotePlace;
    }

    String noteMessage(Sessions.Session ses, JobWait.NotePlace place) {
        return JobWait.toastFor(place,
                noteLine(ses),
                app.getString(R.string.maya_queue_added_waiting),
                app.getString(R.string.maya_queue_added_unclear),
                app.getString(R.string.maya_queue_kept_in_box));
    }

    String sendFromUser(Sessions.Session ses, String text, List<String> files, List<String> linux, java.util.Collection<String> to) {
        lastNotePlace = JobWait.NotePlace.SENT;
        if (!autoLaunch) CodexLive.stopSpeech(); // the person sent: nothing older may speak
        clearRetryOnNewMessage(ses);
        if (text != null && !text.trim().isEmpty() && (files == null || files.isEmpty())
                && (linux == null || linux.isEmpty()) && questionOpen(ses)) {
            lastNotePlace = answerQuestion(ses, text, false) ? JobWait.NotePlace.QUESTION : JobWait.NotePlace.KEPT;
            return null;
        }
        NotifyPrompt.markPending(app);
        Sessions.Session lead = ses.member.isEmpty() ? null : sessions.find(ses.parent);
        Team.Member me = lead == null || lead.team == null ? null : lead.team.byId(ses.member);
        ses.spokenAsk = SpokenAsk.matches(text); // (set before the send: the reply may come at once)
        if (lead != null) lead.spokenAsk = ses.spokenAsk;
        String err = routeFromUser(ses, lead, me, text, files, linux, to);
        if (err == null) SpokenAsk.used();
        return err;
    }

    private String routeFromUser(Sessions.Session ses, Sessions.Session lead, Team.Member me, String text,
                                 List<String> files, List<String> linux, java.util.Collection<String> to) {
        if (me != null) // (files in Linux tools: chips on the message, their paths to its agent, as sendTeam gives them)
            return Team.tell(this, lead, me, null, text, files == null ? null : new ArrayList<>(files), linux);
        if (ses.team != null && ses.parent.isEmpty()) return sendTeam(ses, text, files, linux, to);
        return send(ses, text, files, linux);
    }

    /** Turns a chat's team on, and has its agent ask the user the rest (what each member is for, the hand-off, rules). */
    String startTeam(Sessions.Session ses, Team team) {
        return startTeam(ses, team, Team.interview(team));
    }

    /** interview: what the leader asks the user once the team is on (null: nothing left to ask, it is just on). */
    String startTeam(Sessions.Session ses, Team team, String interview) {
        Team.Draft draft = ses.teamDraft; // (setTeam drops it: back on failure, with what the user had said)
        setTeam(ses, team, null);
        if (interview == null) return null;
        boolean untitled = ses.title.isEmpty();
        String err = send(ses, app.getString(Team.KICKOFF.equals(interview) ? R.string.team_started_go : R.string.team_setup_sent),
                null, interview, false, false);
        if (err != null) { // the leader couldn't ask the rest: the team isn't on (the setup starts from it next time)
            ses.team = null;
            ses.lastTeam = team;
            ses.teamDraft = draft;
            Sessions.Msg last = ses.messages.isEmpty() ? null : ses.messages.get(ses.messages.size() - 1);
            if (last != null && last.kind == Bubble.Kind.NOTE) ses.messages.remove(ses.messages.size() - 1); // ("Team on")
            sessions.save(ses);
            changed();
            return err;
        }
        // (the chat isn't named after this line: its first own message names it, as in any chat)
        if (untitled && !ses.title.isEmpty()) {
            ses.title = "";
            sessions.save(ses);
            changed();
        }
        return err;
    }

    /** Members' answers a run of the leader is told of (main thread): heard once that run has started. */
    private final List<Sessions.Msg> heardNow = new ArrayList<>();

    /**
     * A team the user set up from one they asked for in the chat: started once the leader's turn is over (it was told
     * to end it), up to half an hour; still working then, the team is on all the same and its next turn's brief says so.
     * Main thread.
     */
    void startTeamWhenFree(final Sessions.Session ses, final Team team, final String ask, final String agent, final String model) {
        final int[] waited = {0};
        main.post(new Runnable() {
            @Override
            public void run() {
                if (ses.team != null || !sessions.all.contains(ses)) return;
                if (Team.working(ChatHub.this, ses) && waited[0]++ < 1800) { // (up to half an hour: it was told to end its turn)
                    main.postDelayed(this, 1000);
                    return;
                }
                if (Team.working(ChatHub.this, ses)) {
                    setTeam(ses, team, null); // still working: on all the same, its next turn's brief says so
                    // (another agent or model for it can't be set while it works: said so)
                    // (a note comes in a tool's answer, with no brief: the kickoff names the team itself there)
                    if (ask != null && ses.running) addNote(ses, Team.KICKOFF.equals(ask)
                            ? "[The user set up the team you proposed and started it. " + Team.brief(team, ses).trim()
                            + " Carry on now with what they asked for before the setup, with the team: they won't say it again.]"
                            : ask);
                    boolean other = !agent.equals(ses.backend) || !model.equals(ses.model == null ? "" : ses.model);
                    if (other) note(ses, Bubble.Kind.NOTE, app.getString(R.string.team_started_busy_agent));
                    return;
                }
                if (!agent.equals(ses.backend)) switchAgent(ses, agent);
                if (!model.equals(ses.model == null ? "" : ses.model)) setModel(ses, model);
                String err = startTeam(ses, team, ask);
                if (err != null) note(ses, Bubble.Kind.ERROR, err);
            }
        });
    }

    /** While sendTeam sends (main thread): who the message goes to, for the message made in there. */
    private String sendingTo, sendingAlso;
    /** The message being sent is Maya's own line to the leader (Team.carryOn): a note in the chat, not the user's. */
    private boolean sendingOwn;

    /**
     * The leader carries on by itself (see Team.carryOn): the chat shows line as a note, the leader gets prompt with
     * its digest. Not when it can't start (said in the chat then, as any failed send).
     */
    void carryOn(Sessions.Session ses, String line, String prompt) {
        if (ses.running) return;
        // (a scheduled run's turn: scheduled still, with its wait for an unlock and its end told when it is over)
        boolean scheduled = ses.carryScheduled, quiet = ses.carryQuiet;
        ses.carryScheduled = false;
        boolean prevQuiet = sendingQuiet;
        sendingOwn = true;
        sendingQuiet = quiet;
        String err;
        try {
            err = sendWithKind(FreeModels.SendGate.SenderKind.CARRY_ON, ses, line, null, prompt, scheduled, false);
        } finally {
            sendingOwn = false;
            sendingQuiet = prevQuiet;
        }
        if (err != null) {
            note(ses, Bubble.Kind.ERROR, err);
            if (scheduled) KeepAwake.notifyEnded(app, ses);
        } else if (scheduled) {
            ses.quietRun = quiet;
            Schedules.carriedOn(app, ses);
        }
    }
    private boolean sendingToLeader = true;

    /**
     * A member's answer (or its error, as it came) in the team's chat: under the member's name and colour, with the
     * message it answers. Main thread.
     */
    Sessions.Msg addFrom(Sessions.Session parent, Bubble.Kind kind, String text, List<String> files, Team.Member m, String quoteFrom, String quote) {
        if (!sessions.all.contains(parent)) return null;
        sessions.add(parent, kind, text, files);
        Sessions.Msg msg = parent.messages.get(parent.messages.size() - 1);
        msg.from = m.id;
        msg.fromName = m.name;
        msg.fromOn = m.on();
        msg.color = m.color;
        msg.quoteFrom = quoteFrom == null ? "" : quoteFrom;
        msg.quote = clip(quote == null ? "" : quote, 300);
        msg.direct = msg.quoteFrom.isEmpty();
        sessions.save(parent);
        if (!viewing.contains(parent)) parent.unread = true;
        for (Listener l : new ArrayList<>(listeners)) l.onMessage(parent, msg);
        changed();
        return msg;
    }

    /**
     * Turns a chat's team on, changes it or (null) turns it off. Members that left (gone, or all of them when the
     * team is turned off) have their chats deleted; their own folders stay. A member moved to another agent or model
     * keeps its chat: the new agent is handed what was said there. Main thread.
     */
    void setTeam(Sessions.Session ses, Team team, java.util.Collection<String> gone) {
        if (!ses.parent.isEmpty()) return;
        Team before = ses.team;
        ses.team = team;
        if (team != null) ses.teamDraft = null; // (a setup that waited for it is done)
        // turned off: kept, to start from when it is turned on again. Helpers the agent added for a task don't take
        // the place of a team the user set up, nor clear it
        if (team == null && before != null && !(before.helpersOnly() && ses.lastTeam != null)) ses.lastTeam = before;
        if (team != null && !team.helpersOnly()) ses.lastTeam = null;
        boolean wasWorking = false; // a member that worked was taken out
        for (Sessions.Session h : Team.all(this, ses.id)) {
            Team.Member m = team == null ? null : team.byId(h.member);
            if (m == null || (gone != null && gone.contains(h.member))) {
                if (h.running) {
                    stop(h);
                    wasWorking = true;
                }
                delete(h);
                continue;
            }
            h.title = m.name;
            if (!h.running) {
                if (!m.agent.equals(h.backend)) switchAgent(h, m.agent); // (the new agent gets the chat so far)
                h.model = m.model;
                h.userPickedModel = m.userPickedModel && !h.model.isEmpty();
                h.userPickedModelKnown = m.userPickedModelKnown;
            }
            sessions.save(h);
        }
        if (before == null && team != null) add(ses, Bubble.Kind.NOTE, app.getString(R.string.team_note_on, app.getString(Team.structureName(team.structure)), team.names()));
        if (before != null && team == null) add(ses, Bubble.Kind.NOTE, app.getString(R.string.team_note_off));
        if (before == null && team != null) ses.teamAt = ses.messages.size(); // (a change keeps what the leader hasn't heard yet)
        sessions.save(ses);
        changed();
        // (the leader isn't waiting for that member any more: it carries on with what the others answered; with the
        // team off, a scheduled run whose end waited for the team is told now)
        if (wasWorking || (team == null && ses.carryScheduled)) Team.carryOnSoon(this, ses);
    }

    private String send(final Sessions.Session ses, String text, List<String> files, String prompt) {
        return send(ses, text, files, prompt, false);
    }

    private String send(final Sessions.Session ses, String text, List<String> files, String prompt, boolean scheduled) {
        return send(ses, text, files, prompt, scheduled, prompt != null && !scheduled);
    }

    /** rule: a notification rule's run (someone else's message): no shell, files or web. */
    private String send(final Sessions.Session ses, String text, List<String> files, String prompt, boolean scheduled,
                        boolean rule) {
        if (scheduled || rule) ses.spokenAsk = false; // (nobody said this one)
        FreeModels.SendGate.SenderKind kindNow = replayingFromGate ? replayingKind : sendingKind;
        if (TroubleRetry.clearsOnNewMessage(kindNow)) clearRetryOnNewMessage(ses);
        boolean isUserReq = (userSend || kindNow == FreeModels.SendGate.SenderKind.USER)
                && !scheduled && !rule && !sendingOwn;
        boolean shopLookUpNow = replayingFromGate ? replayingShopLookUp : sendingShopLookUp;
        String shopBrowserSiteNow = replayingFromGate ? replayingShopBrowserSite : sendingShopBrowserSite;
        if (isUserReq) {
            ses.shopBrowserOnceSite = shopBrowserSiteNow != null && !shopBrowserSiteNow.isEmpty()
                    ? shopBrowserSiteNow : null;
        }
        // an edit's copy the user writes in again is a chat like any: its folder counts as its from now on
        if (ses.editCopy) {
            ses.editCopy = false;
            sessions.save(ses);
        }
        if (!replayingFromGate && sendGate.isChecking(ses.id)) {
            boolean hasFilesNow = files != null && !files.isEmpty();
            boolean hasLinuxNow = sendingLinux != null && !sendingLinux.isEmpty();
            if (text.isEmpty() && !hasFilesNow && !hasLinuxNow) return null;
            FreeModels.SendGate.QueuedSend queued = buildQueuedSend(ses, text, files, prompt, scheduled, rule);
            sendGate.enqueue(ses.id, queued);
            return null;
        }
        if (ses.running) {
            if (replayingFromGate) {
                boolean hasFilesNow = files != null && !files.isEmpty();
                boolean hasLinuxNow = sendingLinux != null && !sendingLinux.isEmpty();
                if (replayingKind == FreeModels.SendGate.SenderKind.USER && !hasFilesNow && !hasLinuxNow
                        && !ruleRuns.contains(ses.id)) {
                    String err = replayingBubbleShown ? addNoteQuietly(ses, text) : addNote(ses, text);
                    if (preparingOut != null) {
                        preparingOut[0] = err == null ? FreeModels.SendGate.PreparedSend.accepted()
                                : FreeModels.SendGate.PreparedSend.refused(err);
                    }
                    return err;
                }
                if (replayingKind == FreeModels.SendGate.SenderKind.MEMBER && !hasFilesNow && !hasLinuxNow) {
                    return addNote(ses, text);
                }
                if (replayingKind == FreeModels.SendGate.SenderKind.SCHEDULED) {
                    return app.getString(R.string.schedule_skip_running);
                }
                if (replayingKind == FreeModels.SendGate.SenderKind.CARRY_ON) {
                    if (scheduled) KeepAwake.notifyEnded(app, ses);
                    return null;
                }
                // (the way a message takes in a busy chat: its attachments can't go with a note, so it is refused
                // and said, and it stays saved as not sent, never lost)
                if (hasFilesNow || hasLinuxNow) return app.getString(R.string.hub_still_working_attachments);
                return "Maya was busy with another message.";
            }
            if (files != null && !files.isEmpty()) return app.getString(R.string.hub_still_working_attachments);
            return addNote(ses, text);
        }
        boolean hasFiles = files != null && !files.isEmpty();
        if (text.isEmpty() && !hasFiles && sendingLinux == null) return null;
        // the phone tools live in Maya's accessibility service: without it the agent can't reach them and its run
        // ends a few seconds in, which looked like Maya's Linux had failed. Said as what it is (issue #54).
        // (before Auto picks a route: a message refused here must not move the chat to another agent)
        if (MayaService.get() == null) {
            MayaService.restoreAccess(app); // dropped by Android: back on for the next message, where Maya may
            return app.getString(SetupState.accessibilityEnabled(app) ? R.string.hub_accessibility_dead
                    : R.string.hub_accessibility_off);
        }
        // a chat set to Auto (issue #32): the user's message goes to the first free route not at its limit
        final boolean auto = userSend && !scheduled && !rule && !sendingOwn && Auto.applies(app, ses);
        final Object[] before = autoSnapshot(ses); // (Auto's move is undone when the message is refused after it)
        AutoPlan.Route route = null;
        if (auto) {
            List<AutoPlan.Route> routes = Auto.routes(app, ses);
            boolean any = false;
            for (AutoPlan.Route r : routes) any |= r.on && r.ready;
            if (!any) {
                boolean ocMissingFreshList = SetupState.signedIn(app, "opencode")
                        && !ses.autoOff.contains("opencode")
                        && (!FreeModels.catalogSnapshot(app).trusted()
                        || FreeModels.liveIds(app).isEmpty());
                if (ocMissingFreshList && !replayingFromGate) {
                    return queueThroughSendGate(ses, text, files, prompt, scheduled, rule);
                }
                return app.getString(R.string.auto_none_set_up);
            }
            java.util.Map<String, AutoPlan.Mark> marks = Auto.marks(app);
            long now = System.currentTimeMillis();
            // (Continue: the agent that was cut off carries on with its own work, unless it is out now)
            AutoPlan.Route own = resuming ? Auto.find(routes, ses.autoRoute) : null;
            route = own != null && own.on && own.ready && !AutoPlan.limited(marks.get(own.key), now) ? own
                    : AutoPlan.next(routes, marks, new java.util.HashSet<>(), now);
            if (route != null) {
                // (refused before the move, as the accessibility check above: the chat stays where it was)
                Providers.P off = Providers.of(route.model);
                if (off != null && off.off) return app.getString(R.string.hub_service_off, off.name);
                autoMove(ses, route);
            }
        }
        // the leader carrying on by itself in a chat on Auto: it stays on its agent, unless the user unticked that one
        // meanwhile; then the first ticked one that's ready takes over, handed the chat as for a message of the user's
        // (it carried on on the unticked agent before). None ready: it stays, rather than not carrying on at all
        if (sendingOwn && Auto.applies(app, ses)) {
            List<AutoPlan.Route> routes = Auto.routes(app, ses);
            AutoPlan.Route cur = Auto.find(routes, ses.autoRoute);
            if (cur != null && !cur.on) {
                AutoPlan.Route next = AutoPlan.next(routes, Auto.marks(app), new java.util.HashSet<>(), System.currentTimeMillis());
                Providers.P off = next == null ? null : Providers.of(next.model);
                if (next != null && (off == null || !off.off)) autoMove(ses, next);
            }
        }
        // the agent it goes to is being updated (from a chat or its page): nothing runs it until that's over (Auto
        // passes such an agent by; one it moved to anyway is undone)
        if (AgentUpdates.updating(ses.backend)) {
            autoRestore(ses, before);
            return app.getString(R.string.agent_being_updated, Account.nameOf(ses.backend));
        }
        Providers.P service = Providers.of(ses.model); // the chat's own pick: said, not quietly swapped for another model
        if (!auto && service != null && service.off) return app.getString(R.string.hub_service_off, service.name);
        // E2: Single gatekeeper for OpenCode (default, Auto, helpers, team, schedules, rules, retries).
        // Never treats an Auto-assigned model as the user's own explicit choice, and always names the model.
        FreeModels.Selection ocSel = "opencode".equals(ses.backend)
                ? resolveOpenCodeBeforeStart(ses, auto && route != null, route != null ? route.model : "")
                : null;
        if (ocSel != null && !ocSel.allowed()) {
            // Finding 1: when the free model list is missing or stale (never for the user's own model),
            // keep the message in the chat, check list & prices off the main thread with no throttle,
            // and send that message exactly once when the check completes.
            if (!ocSel.isUserChoice && ocSel.stopKind == FreeModels.StopKind.LIST_UNAVAILABLE && !replayingFromGate) {
                autoRestore(ses, before);
                return queueThroughSendGate(ses, text, files, prompt, scheduled, rule);
            }
            autoRestore(ses, before);
            if (!ocSel.isUserChoice && ocSel.stopKind == FreeModels.StopKind.ALL_USED_UP) {
                addFreeLimitCard(ses, freeLimitText(FreeModels.freeLimitResetAt(app), System.currentTimeMillis()));
                changed();
            }
            return ocSel.reason;
        }
        String runModel = ocSel != null ? ocSel.model : model(app, ses);
        String noModel = OpenRouterSetup.refusal(app, ses.backend, runModel);
        if (noModel != null) {
            autoRestore(ses, before);
            return noModel;
        }
        String forAgent = prompt != null ? prompt : text.isEmpty() && hasFiles ? "Have a look at what I attached." : text;
        if (auto) { // what Auto hands on if this route hits its limit (before the hand-over and the chat so far)
            giveUpWait(ses); // (a new message ends a wait: it goes now, or waits anew)
            ses.autoTried.clear();
            ses.autoGone.clear();
            ses.autoSteps = "";
            ses.autoPrompt = forAgent;
            ses.autoFiles.clear();
            if (hasFiles) ses.autoFiles.addAll(files);
        }
        if (auto && route == null) { // every free route is at its limit already: the message is in the chat, and waits
            settleOwn(ses, text, files);
            ses.interrupted = false;
            ses.archived = false;
            ses.carriedOn = 0;
            sessions.add(ses, Bubble.Kind.USER, text, hasFiles ? new ArrayList<>(files) : null);
            ses.said++;
            SpeechPause.sent(app, ses);
            Sessions.Msg um = ses.messages.get(ses.messages.size() - 1);
            if (sendingLinux != null) um.linux.addAll(sendingLinux);
            ses.autoMsgAt = ses.messages.size() - 1;
            for (Listener l : new ArrayList<>(listeners)) l.onMessage(ses, um);
            java.util.Map<String, AutoPlan.Mark> marks = Auto.marks(app);
            startWait(ses, AutoPlan.waiting(Auto.routes(app, ses), marks, System.currentTimeMillis()), marks);
            changed();
            if (preparingOut != null) preparingOut[0] = FreeModels.SendGate.PreparedSend.accepted();
            return null;
        }
        // the chat was switched to this agent: it begins anew, with the chat so far (before this message is added)
        // or it's a fork, or the user edited a message (issue #44): the agent starts fresh with the chat up to here
        final boolean lite = liteBefore(ses);
        // (lite: the leader carrying on by itself starts a conversation of its own too, so it is told the user's
        // request it carries on with; that request stays the one Continue tells again)
        if (lite && sendingOwn && !ses.liteAsk.isEmpty()) {
            forAgent += "\n\n[The user's last message to you, which the team works on:]\n\n" + ses.liteAsk;
        }
        final String ask = forAgent; // (what a lite run is for: Continue tells it again)
        final boolean fresh = ses.handover != null || ses.reseed;
        if (fresh) forAgent = (ses.handover != null ? handover(ses) : reseedText(ses)) + forAgent;
        // lite: the chat so far in words, before this message. Continue, and the leader carrying on by itself, go on with
        // the task liteAsk tells again: they get the words its run got, without that task (it isn't one of the earlier,
        // done ones). A rule's run works for someone else's message: none
        final boolean goesOn = (resuming || sendingOwn) && !ses.liteAsk.isEmpty();
        final String earlier = !lite || rule ? "" : goesOn ? ses.liteEarlier : liteHistory(ses, ses.messages.size(), null);
        // a chat with a team: its agent leads it, and hears what was said past it since its last turn
        final Team team = rule || !ses.parent.isEmpty() ? null : ses.team;
        if (team == null) forAgent = earlier + forAgent;
        else {
            forAgent = Team.brief(team, ses) + earlier + Team.digest(ses, heardNow)
                    + (sendingAlso == null ? "" : "[This message also went to " + sendingAlso + " directly: what they "
                    + "answer shows in the chat, so don't pass it on to them.]\n\n") + forAgent;
        }
        // a new chat gets a folder of its own with its first message, named after it: until now every chat without a
        // project worked in the one shared workspace, where one chat's files got in another's way
        if (!rule) settleOwn(ses, text, files);
        MayaService svc = MayaService.get();
        // only the user's own message lifts a Stop: a queued rule run must not undo it
        if (svc != null && prompt == null) svc.allowControl();
        if (!sendingOwn) ses.carriedOn = 0; // (the user's word: the leader may carry on by itself again)
        final int[] run = {-1}; // this run's id, once it has started
        final String filesArg = hasFiles ? android.text.TextUtils.join(",", files) : "";
        final String dev = rule ? "rule" : devArg(ses);
        final FreeModels.ContinuationRecord sendCont = replayingFromGate ? replayingContinuation : sendingContinuation;
        final FreeModels.ContinuationRecord sessionCont = ses.hasPendingContinuation()
                ? new FreeModels.ContinuationRecord(ses.pendingContModel, ses.pendingContDone, ses.pendingContPrompt)
                : null;
        final FreeModels.ContinuePlan.LaunchPrompt launchPrompt =
                FreeModels.ContinuePlan.applyAtLaunch(sendCont, sessionCont, resuming, forAgent);
        FreeModels.ContinuationRecord previous = sendCont != null && sendCont.present() ? sendCont : sessionCont;
        boolean continuedRun = previous != null && previous.doneSummary.startsWith(ENDED_RUN);
        final String rawRequest = continuedRun && (resuming || HandBackWords.said(text, false) == HandBackWords.Said.CONTINUE)
                ? previous.originalPrompt : ask;
        forAgent = continuedRun
                ? endedRunPrompt(previous, resuming, forAgent) : launchPrompt.prompt;
        final boolean consumeSessionCont = launchPrompt.consumeSessionContinuation;
        final String finalForAgent = SearchWatch.withPostalPinHint(ses.search, text, forAgent);
        final String finalRunModel = runModel;
        final FreeModels.Selection finalOcSel = ocSel;
        final String finalText = text;
        final List<String> finalFiles = files == null ? null : new ArrayList<>(files);
        final List<String> finalSendingLinux = sendingLinux == null ? null : new ArrayList<>(sendingLinux);
        final boolean finalSendingOwn = sendingOwn;
        final ReturnToChat.Surface returnSurface = isUserReq ? returnSurface(ses) : null;
        final boolean finalResuming = resuming;
        final boolean finalShopLookUp = shopLookUpNow;
        final String finalSendingTo = sendingTo;
        final boolean finalBubbleShown = replayingBubbleShown;
        final List<Sessions.Msg> heardSnapshot = new ArrayList<>(heardNow);
        heardNow.clear();
        final FreeModels.AutoRollback rollback = new FreeModels.AutoRollback(before, autoSnapshot(ses));
        final java.util.function.Supplier<String> launchAction = () -> {
            try {
                // a rule's run works for someone else's message: no shell, files or web, even with Linux tools on
                Helper.runFor(app, ses.id, code -> main.postDelayed(() -> helperGone(ses, run[0], code), HELPER_GONE_MS),
                        "ask", ses.id, ses.backend, dev, finalForAgent,
                        finalRunModel, filesArg, ses.effort, fresh ? "fresh" : "",
                        lite ? "lite" : "", ses.folder, ses.incognito ? "incognito" : "", "",
                        rule ? "" : pageReads(ses, !finalBubbleShown && !finalSendingOwn && !finalText.isEmpty()
                                ? finalText : lastUserPrompt(ses), finalShopLookUp));
            } catch (Exception e) {
                autoRestore(ses, rollback); // (refused: the chat stays on the agent it was on, unless changed since)
                return e.getMessage();
            }
            rollback.finish();
            // Only consume a saved continuation AFTER the new run has started (and only if it matches or was used).
            if (consumeSessionCont) ses.clearPendingContinuation();
            // (the person's own sends this chat still holds stay: each leaves the saved list only when its own send
            // has been accepted, which the gate does. A new message never clears or silently sends them.)
            if ("opencode".equals(ses.backend) && finalOcSel != null) {
                String swapNote = FreeModels.takeModelSwapNotice(ses, finalOcSel);
                if (swapNote != null) add(ses, Bubble.Kind.NOTE, swapNote);
                java.util.Set<String> tried = new java.util.HashSet<>();
                tried.add(finalRunModel);
                FreeModels.recordRun(ses.id, new FreeModels.RunState(finalRunModel, finalOcSel.isUserChoice,
                        rawRequest, filesArg, dev, ses.effort, lite, ses.folder, ses.incognito, tried, 0));
            } else {
                FreeModels.clearChat(ses.id);
            }
            if (!lite) {
                ses.liteAsk = "";
                ses.liteEarlier = "";
            } else if (!finalResuming && !finalSendingOwn) { // (Continue's own text says the task, from this)
                ses.liteAsk = ask;
                ses.liteEarlier = earlier;
            }
            for (Sessions.Msg m : heardSnapshot) m.heard = true; // (the leader has them now)
            ses.interrupted = false;
            // the user writing in an archived chat brings it back (not a sub-agent's: its parent's chat lists it)
            if (!scheduled && !rule && !finalSendingOwn && ses.parent.isEmpty()) ses.archived = false;
            if (!finalBubbleShown) {
                sessions.add(ses, finalSendingOwn ? Bubble.Kind.NOTE : Bubble.Kind.USER, finalText,
                        hasFiles ? new ArrayList<>(finalFiles) : null);
                if (!finalSendingOwn) ses.said++; // (a message that starts its agent's run: a helper's turn, see Helpers; not a note or a member's message)
                if (!scheduled && !rule && !finalSendingOwn) SpeechPause.sent(app, ses);
                Sessions.Msg um = ses.messages.get(ses.messages.size() - 1);
                if (auto) ses.autoMsgAt = ses.messages.size() - 1;
                if (finalSendingOwn) um.turn = true;
                if (team != null) {
                    if (!finalSendingOwn) um.to = finalSendingTo != null ? finalSendingTo : app.getString(R.string.team_leader);
                    ses.teamAt = ses.messages.size(); // the leader has had word of everything up to here
                    sessions.save(ses);
                }
                if (finalSendingLinux != null) {
                    um.linux.addAll(finalSendingLinux);
                    // (a chat that starts with only a file is named after it, as one that starts with an attachment is)
                    if (ses.title.isEmpty()) ses.title = Sessions.autoTitle(finalSendingLinux.get(0).substring(finalSendingLinux.get(0).lastIndexOf('/') + 1), null);
                    sessions.save(ses);
                }
                if (scheduled && !finalSendingOwn) {
                    um.scheduled = true;
                    sessions.save(ses);
                }
                if (rule) { // (its line holds someone else's message: a lite chat's history leaves it out)
                    um.rule = true;
                    sessions.save(ses);
                }
                for (Listener l : new ArrayList<>(listeners)) l.onMessage(ses, um);
            } else {
                // Replaying a queued USER/CONTINUE whose bubble was already shown during the check.
                if (auto) {
                    for (int i = ses.messages.size() - 1; i >= 0; i--) {
                        if (ses.messages.get(i).kind == Bubble.Kind.USER) {
                            ses.autoMsgAt = i;
                            break;
                        }
                    }
                }
                if (team != null) {
                    ses.teamAt = ses.messages.size();
                    sessions.save(ses);
                }
            }
            ses.shopLookUpRun = finalShopLookUp;
            if (isUserReq) {
                MayaService phone = MayaService.get();
                ses.returnToChat = returnSurface == null || phone == null ? null : new ReturnToChat.Run(ses.id,
                        returnSurface, rawRequest, SystemClock.uptimeMillis(), phone.lastOtherAppElapsed(), HandBack.takeovers());
            }
            startRun(ses);
            if (rule) ruleRuns.add(ses.id);
            else ruleRuns.remove(ses.id);
            ses.autoRun = auto;
            if (auto) sessions.save(ses);
            ses.scheduledRun = scheduled;
            ses.status = app.getString(R.string.hub_got_it);
            changed();
            run[0] = ses.runId;
            watch(ses);
            return null;
        };
        if (preparingOut != null) {
            preparingOut[0] = FreeModels.SendGate.PreparedSend.launch(launchAction, () -> autoRestore(ses, rollback));
            return null;
        }
        return launchAction.get();
    }

    /** The working line shows a wait. Only a timeout belongs in the conversation. */
    private void watch(final Sessions.Session ses) {
        final int id = ses.runId;
        Providers.P lp = Providers.of(Models.effective(ses));
        final boolean local = lp != null && lp.local(), onPhone = lp != null && OnPhone.ID.equals(lp.id);
        final long giveUp = local ? LOCAL_GIVE_UP_MS : isFreeOpenRouterModel(ses) ? FREE_OPENROUTER_GIVE_UP_MS : GIVE_UP_MS;
        main.postDelayed(new Runnable() {
            boolean again; // a check after the first: only an engine stuck on a request ends the run then

            @Override
            public void run() {
                if (!ses.running || id != ses.runId) return;
                // a model on this phone counts as answering while its engine moves (a slow phone's CPU reads a long
                // request for many minutes: the Nord CE4 Lite was given up on at 15 while still reading)
                long now = SystemClock.elapsedRealtime();
                long last = onPhone ? Math.max(ses.lastEventAt, OnPhone.movedAt(app)) : ses.lastEventAt;
                MayaService svc = MayaService.get();
                boolean held = MayaService.cardWaiting(ses.id) || TakeOver.active(ses.id) || (svc != null && svc.paused());
                long quiet = WaitTimes.CARDS.working(ses.id, last, now);
                // (later on, a quiet engine with no request is the agent waiting: on a card the user hasn't answered,
                // a long tool; that isn't a model that stopped answering)
                if (!held && !Relay.waiting(ses.id) && quiet >= giveUp - 100 && (!again || !onPhone || OnPhone.busy())) {
                    giveUp(ses, app.getString(R.string.hub_no_answer));
                } else {
                    if (onPhone) again = true;
                    long nextWait = held ? 10_000L : Math.max(onPhone ? 60_000L : 5_000L, giveUp - quiet);
                    main.postDelayed(this, nextWait);
                }
            }
        }, giveUp);
    }

    void relaySlow(String chat, String token, boolean answering) {
        main.post(() -> {
            Sessions.Session ses = sessions.find(chat);
            if (ses == null || !ses.running || ses.outcome != null || !McpServer.takesEvent(chat, token)
                    || !Relay.waiting(chat)) return;
            String line = answering ? "The AI service is slow, and I’m waiting for the rest of its answer."
                    : "The AI service is slow, and I’m trying again.";
            add(ses, Bubble.Kind.NOTE, line);
            CodexLive.agentSaid(ses, line);
            changed();
        });
    }

    void relayFailed(String chat, String token, String why) {
        // Give the agent its terminal error and time to exit itself. Some clients instead keep trying.
        final long failedAt = SystemClock.elapsedRealtime();
        main.postDelayed(() -> {
            Sessions.Session ses = sessions.find(chat);
            if (ses == null || !ses.running || "stopped".equals(ses.outcome)
                    || !McpServer.takesEvent(chat, token) || !why.equals(Relay.failure(chat))) return;
            if (RelayStep.producedAfterFailure(failedAt, ses.lastEventAt)) {
                Relay.clearFailure(chat, token, why); // the model was still answering: never mark it failed as quiet
                return;
            }
            giveUp(ses, why);
        }, 3_000);
    }

    /**
     * The agent stopped answering: its run is stopped (the helper, still there, would refuse the chat's next message as
     * busy), and ends as failed, with why. When the stop doesn't end it, it ends here.
     */
    private void giveUp(Sessions.Session ses, String why) {
        final int id = ses.runId;
        ses.gaveUp = why;
        try {
            final String tag = McpServer.stopTag(ses.id); // (working run and a grant that is only pending)
            Helper.run(app, code -> main.postDelayed(() -> {
                if (!ses.running || ses.runId != id) return;
                // (the user's Stop came meanwhile: its own give-up ends the run)
                if (ses.gaveUp == null && "stopped".equals(ses.outcome)) return;
                // (its stop was reported, with why, but the run's end never came: ended without saying it again)
                failRun(ses, ses.gaveUp != null ? why : null);
            }, HELPER_GONE_MS), "stop", ses.id, tag);
        } catch (Exception e) {
            failRun(ses, why);
        }
    }

    /** After the helper process of a run ended, its last events get this long to arrive. */
    private static final long HELPER_GONE_MS = 5000;
    /** After Stop, a run has this long to say it ended (the helper kills what is left of it after 5 s). */
    private static final long STOP_GIVE_UP_MS = 20000;

    /**
     * The helper that ran this chat's agent is gone. It says maya_done however it ends, except when it is killed
     * outright (Android freeing memory, Maya's Linux crashing): then the chat stayed "working" for good, and a chat
     * waiting for it as its sub-agent with it. The run ends here, as failed.
     */
    private void helperGone(Sessions.Session ses, int runId, int code) {
        if (!ses.running || ses.runId != runId) return;
        // the chat's earlier run is still going (this helper only said so): that run's own end ends the chat's work,
        // and until then Stop must still reach it. An answer helper that hits BUSY still owes the wrap-up.
        if (code == Helper.BUSY) {
            SearchWatch w = ses.search;
            if (ses.answerTurn && w != null) {
                if (SearchWatch.canRetryAnswerTurn(ses.answerRetries)) {
                    // the previous helper was still exiting when the answer turn started: retry once
                    ses.answerRetries++;
                    main.postDelayed(() -> {
                        if (!ses.running || ses.runId != runId) return;
                        ses.running = false;
                        ses.status = "";
                        w.retryAnswerTurn();
                        if (!answerTurn(ses)) {
                            if (w.needsWrap()) wrapUpFinds(ses);
                            else { runEnded(ses); jobEnded(ses, false); }
                        }
                        changed();
                    }, 1500);
                    return;
                }
                // still busy after the one retry: end the run and show the best facts found (never loop)
                ses.running = false;
                ses.status = "";
                ses.answerTurn = false;
                if (w.needsWrap()) wrapUpFinds(ses);
                else { runEnded(ses); jobEnded(ses, false); }
                changed();
                return;
            }
            if (w != null && w.needsWrap()) failRun(ses, app.getString(R.string.hub_helper_gone));
            return;
        }
        // with how it ended, for a report: 137 is a kill from outside (Android ending an app's child processes)
        // 137: killed from outside, which on a phone is Android ending an app's child processes when there are too
        // many (confirmed on a Pixel 10 Pro with sub-agents, issue #50): say what lets them run
        String why = app.getString(R.string.hub_helper_gone) + (code > 0 ? " (exit " + code + ")" : "")
                + (code == 137 ? "\n\n" + app.getString(R.string.hub_helper_killed) : "");
        // what the dead helper left running (its shell and the agent, without the proot they ran under) is ended:
        // it would spin at full CPU for good, and its pid file would have the chat's next message refused as busy.
        // The chat stays working until that is done: a message sent meanwhile would start a run the reap then ends
        try {
            Helper.run(app, reaped -> main.post(() -> {
                if (ses.running && ses.runId == runId) failRun(ses, why);
            }), "reap", ses.id, McpServer.runTag(ses.id));
        } catch (Exception e) {
            failRun(ses, why);
        }
    }

    /** The run is over without the helper's maya_done: ended here as failed, with why and the agent's last error. */
    private void failRun(Sessions.Session ses, String why) {
        SearchWatch w = ses.search;
        if (w != null && Relay.failure(ses.id) == null && (w.needsWrap() || w.hasAppFallback())) {
            foldThought(ses);
            ses.running = false;
            ses.status = "";
            if (!sessions.all.contains(ses)) return; // deleted meanwhile: a message would bring the chat back
            if (!answerTurn(ses)) wrapUpFinds(ses);
            changed();
            return;
        }
        foldThought(ses); // (the run is over: so is its thinking)
        ses.running = false;
        ses.status = "";
        if (!sessions.all.contains(ses)) return; // deleted meanwhile: a message would bring the chat back
        if (why != null) { // (null: why was said already)
            String err = lastError(ses);
            String raw = why + (err.isEmpty() ? "" : "\n\n" + ses.brainName() + ": " + err);
            addOwnError(ses, why, raw, true); // Maya's own sentence shown; engine's words go to runErrors only
        }
        if (ses.outcome == null) ses.outcome = "failed";
        boolean handed = autoEnd(ses);
        if (!handed && "failed".equals(ses.outcome) && "opencode".equals(ses.backend) && Relay.failure(ses.id) == null) {
            handed = handleFreeFailure(ses);
        }
        runEnded(ses, handed);
        jobEnded(ses, handed);
        if (!ses.member.isEmpty()) Team.reported(this, ses);
        changed();
    }

    private static long read(JSONObject modelUsage) {
        return modelUsage.optLong("inputTokens") + modelUsage.optLong("cacheReadInputTokens");
    }

    /** The end of what the agent wrote to stderr this run (maya-run keeps it), or "": a hung agent often says why there. */
    private String lastError(Sessions.Session ses) {
        java.io.File f = new java.io.File(Linux.root(app), "root/.maya/sessions/" + ses.id + "/last-error.log");
        try (java.io.RandomAccessFile r = new java.io.RandomAccessFile(f, "r")) {
            long n = Math.min(r.length(), 4000);
            byte[] b = new byte[(int) n];
            r.seek(r.length() - n);
            r.readFully(b);
            return new String(b, java.nio.charset.StandardCharsets.UTF_8).trim();
        } catch (Exception e) {
            return "";
        }
    }

    /** Change a chat's model; the next message uses it, and the conversation continues. */
    void setModel(Sessions.Session ses, String model) {
        leaveAuto(ses); // (a model picked by hand: the chat isn't on Auto any more)
        ses.model = model == null ? "" : model.trim();
        ses.userPickedModel = !ses.model.isEmpty();
        ses.userPickedModelKnown = true;
        ses.lastModelSwapKey = "";
        // (no line in the chat: it showed up as "1 tool call", and the chip in the message box says the model and effort)
        sessions.save(ses);
        changed();
    }

    /**
     * Another agent takes this chat over from the next message on. It has no part in what the first one did, so it
     * starts a conversation of its own and is given the chat so far as text (see handover): what was said, not the
     * steps, files and tool results the other agent had in mind. The model and effort go back to the new agent's
     * defaults, as their names differ per agent.
     */
    void switchAgent(Sessions.Session ses, String backend) {
        // (not a sub-agent's chat; a team's member may move to another agent, see setTeam)
        // (nor while a send of this chat is still waiting on a check: it would be sent on another agent than it was
        //  made for, and its files and prompt were built for this one)
        if (busy(ses) || backend == null || backend.equals(ses.backend) || (!ses.parent.isEmpty() && ses.member.isEmpty())) return;
        leaveAuto(ses); // (an agent picked by hand, or the team's: the chat isn't on Auto any more)
        if (backend.equals(ses.handover)) { // straight back, before the other agent answered: as if never switched
            ses.backend = backend; // its own conversation is still there, with its steps and files
            ses.model = ses.handoverModel;
            ses.userPickedModel = ses.handoverUserPickedModel && !ses.model.isEmpty();
            ses.userPickedModelKnown = ses.handoverUserPickedModelKnown;
            ses.lastModelSwapKey = "";
            ses.effort = ses.handoverEffort;
            ses.actualModel = ses.handoverActual;
            ses.ctxUsed = ses.handoverCtxUsed;
            ses.ctxWindow = ses.handoverCtxWindow;
            ses.cut = ses.handoverCut;
            ses.handover = null;
            java.util.Set<String> switched = new java.util.HashSet<>();
            for (Account acc : Account.ALL) switched.add(app.getString(R.string.hub_agent_switched, acc.name()));
            for (int i = ses.messages.size() - 1; i >= 0 && ses.messages.get(i).kind == Bubble.Kind.NOTE; i--) {
                // the lines that said it was switched (a file sent to Linux tools meanwhile keeps its line)
                if (switched.contains(ses.messages.get(i).text)) ses.messages.remove(i);
            }
            sessions.save(ses);
            changed();
            return;
        }
        if (ses.handover == null) {
            ses.handover = ses.backend;
            ses.handoverModel = ses.model;
            ses.handoverUserPickedModel = ses.userPickedModel;
            ses.handoverUserPickedModelKnown = ses.userPickedModelKnown;
            ses.handoverEffort = ses.effort;
            ses.handoverActual = ses.actualModel;
            ses.handoverCtxUsed = ses.ctxUsed;
            ses.handoverCtxWindow = ses.ctxWindow;
            ses.handoverCut = ses.cut;
        }
        ses.backend = backend;
        ses.model = "";
        ses.userPickedModel = false;
        ses.userPickedModelKnown = true;
        ses.lastModelSwapKey = "";
        ses.effort = "";
        ses.actualModel = "";
        ses.ctxUsed = 0;
        ses.ctxWindow = 0;
        ses.cut = false;
        ses.interrupted = false;
        add(ses, Bubble.Kind.NOTE, app.getString(R.string.hub_agent_switched, Account.nameOf(backend)));
        sessions.save(ses);
        changed();
    }

    /** The chat may have started or ended while the agent picker was open. */
    void pickAgent(Sessions.Session ses, String backend) {
        if (Team.working(this, ses)) switchLater(ses, backend, null);
        else {
            switchLater(ses, ses.backend, null); // replace a waiting pick
            switchAgent(ses, backend);
        }
    }

    /**
     * The user picked another agent (or model, null: none picked) for this chat while it or its team worked: a run
     * isn't cut short for it, so the pick waits and takes effect when the work is done (see switchSoon), or with the
     * user's next message at the latest. Picking what the chat has now takes a waiting pick back.
     */
    void switchLater(Sessions.Session ses, String backend, String model) {
        if (backend == null || !ses.parent.isEmpty()) return;
        String has = ses.model == null ? "" : ses.model;
        boolean same = backend.equals(ses.backend) && (model == null || model.equals(has));
        dropLaterNotes(ses);
        ses.nextAgent = same ? "" : backend;
        ses.nextModel = same ? null : model;
        if (!same) {
            add(ses, Bubble.Kind.NOTE, backend.equals(ses.backend) ? app.getString(R.string.hub_model_later)
                    : app.getString(R.string.hub_agent_later, Account.nameOf(backend)));
        }
        sessions.save(ses);
        changed();
    }

    /** The lines that said a pick waits: gone once it took effect, was replaced or was taken back. */
    private void dropLaterNotes(Sessions.Session ses) {
        java.util.Set<String> later = new java.util.HashSet<>();
        later.add(app.getString(R.string.hub_model_later));
        for (Account acc : Account.ALL) later.add(app.getString(R.string.hub_agent_later, acc.name()));
        synchronized (ses.messages) {
            for (int i = ses.messages.size() - 1; i >= 0; i--) {
                Sessions.Msg m = ses.messages.get(i);
                if (m.kind == Bubble.Kind.NOTE && later.contains(m.text)) ses.messages.remove(i);
            }
        }
    }

    /**
     * The waiting pick takes effect now, unless the chat still works. wait: nor while its team has more to come (the
     * leader carries on by itself then, and the work isn't done); the user's own message doesn't wait for that.
     */
    void switchNow(Sessions.Session ses, boolean wait) {
        // (nor while a send of this chat is still waiting on a check: it goes to the agent it was made for)
        if (ses.nextAgent.isEmpty() || busy(ses) || !sessions.all.contains(ses)) return;
        if (wait && (Team.working(this, ses) || Team.moreToCome(this, ses)
                || ses.carrySoonUntil > android.os.SystemClock.elapsedRealtime())) return;
        String agent = ses.nextAgent, model = ses.nextModel;
        ses.nextAgent = "";
        ses.nextModel = null;
        dropLaterNotes(ses);
        if (!agent.equals(ses.backend)) switchAgent(ses, agent);
        if (model != null && !model.equals(ses.model == null ? "" : ses.model)) setModel(ses, model);
        sessions.save(ses);
        changed();
    }

    /** A run ended: the pick that waited on its chat (a member's: on its leader's) takes effect if the work is done. */
    private void switchSoon(Sessions.Session ended) {
        final Sessions.Session ses = ended.member.isEmpty() ? ended : sessions.find(ended.parent);
        if (ses == null || ses.nextAgent.isEmpty()) return;
        // (after the leader had its chance to carry on with its members' answers, see Team.carryOnSoon)
        main.postDelayed(() -> switchNow(ses, true), 2500);
    }

    // ------------------------------------------------------------------ Auto

    /** Auto on or off for this chat (issue #32): on, its messages go to the free routes, from the next one on. */
    void setAuto(Sessions.Session ses, boolean on) {
        if (!on) {
            leaveAuto(ses);
        } else {
            ses.auto = true;
            sessions.save(ses);
        }
        changed();
    }

    /** One of Auto's rows ticked or unticked in this chat. */
    void setAutoRoute(Sessions.Session ses, String group, boolean on) {
        if (on) ses.autoOff.remove(group);
        else ses.autoOff.add(group);
        sessions.save(ses);
        changed();
    }

    /** Auto's rows in a new order (every chat's): the chips and message boxes name the new first agent. */
    void setAutoOrder(List<String> order) {
        Auto.setOrder(app, order);
        changed();
    }

    /** The chat leaves Auto: the user picked a model or agent by hand. It stays on the route it had. */
    private void leaveAuto(Sessions.Session ses) {
        if (!ses.auto) return;
        giveUpWait(ses);
        ses.auto = false;
        ses.autoRoute = "";
        ses.autoPrompt = ses.autoSteps = "";
        ses.autoFiles.clear();
        ses.autoTried.clear();
        sessions.save(ses);
    }

    /**
     * Auto moves the chat to a route by itself: another model of the same agent keeps its conversation; another agent
     * starts its own, handed the chat so far (as at a switch, but with no line in the chat: Auto's note says it). What
     * the chat allowed and its approvals choice stay as they are.
     */
    /** What autoMove changes. */
    private static Object[] autoSnapshot(Sessions.Session s) {
        return new Object[]{s.backend, s.model, s.effort, s.actualModel, s.ctxUsed, s.ctxWindow, s.cut, s.handover,
                s.handoverModel, s.handoverEffort, s.handoverActual, s.handoverCtxUsed, s.handoverCtxWindow,
                s.handoverCut, s.autoRoute, s.userPickedModel, s.handoverUserPickedModel,
                s.userPickedModelKnown, s.handoverUserPickedModelKnown, s.lastModelSwapKey};
    }

    /** Puts back what autoMove changed when an abort occurs before launch, unless the person changed the AI since. */
    private void autoRestore(Sessions.Session s, FreeModels.AutoRollback rollback) {
        if (rollback == null || !rollback.shouldRestore(autoSnapshot(s))) return;
        rollback.finish();
        applyAutoSnapshot(s, rollback.before());
        if (!deletingGroup.contains(s) && sessions.all.contains(s)) sessions.save(s);
    }

    /** Puts back what autoMove changed (a message refused after the move). */
    private void autoRestore(Sessions.Session s, Object[] v) {
        if (v[0].equals(s.backend) && v[1].equals(s.model) && v[14].equals(s.autoRoute)
                && v[15].equals(s.userPickedModel) && v[16].equals(s.handoverUserPickedModel)
                && v[17].equals(s.userPickedModelKnown) && v[18].equals(s.handoverUserPickedModelKnown)
                && v[19].equals(s.lastModelSwapKey)) return; // (no move)
        applyAutoSnapshot(s, v);
        sessions.save(s);
    }

    private void applyAutoSnapshot(Sessions.Session s, Object[] v) {
        s.backend = (String) v[0];
        s.model = (String) v[1];
        s.effort = (String) v[2];
        s.actualModel = (String) v[3];
        s.ctxUsed = (Long) v[4];
        s.ctxWindow = (Long) v[5];
        s.cut = (Boolean) v[6];
        s.handover = (String) v[7];
        s.handoverModel = (String) v[8];
        s.handoverEffort = (String) v[9];
        s.handoverActual = (String) v[10];
        s.handoverCtxUsed = (Long) v[11];
        s.handoverCtxWindow = (Long) v[12];
        s.handoverCut = (Boolean) v[13];
        s.autoRoute = (String) v[14];
        s.userPickedModel = (Boolean) v[15];
        s.handoverUserPickedModel = (Boolean) v[16];
        s.userPickedModelKnown = (Boolean) v[17];
        s.handoverUserPickedModelKnown = (Boolean) v[18];
        s.lastModelSwapKey = (String) v[19];
    }

    private void autoMove(Sessions.Session ses, AutoPlan.Route r) {
        if (!r.agent.equals(ses.backend)) {
            // (back to the agent the chat had before, which never answered since: it is handed the chat anew too)
            if (ses.handover == null || ses.handover.equals(r.agent)) {
                ses.handover = ses.backend;
                ses.handoverModel = ses.model;
                ses.handoverUserPickedModel = ses.userPickedModel;
                ses.handoverUserPickedModelKnown = ses.userPickedModelKnown;
                ses.handoverEffort = ses.effort;
                ses.handoverActual = ses.actualModel;
                ses.handoverCtxUsed = ses.ctxUsed;
                ses.handoverCtxWindow = ses.ctxWindow;
                ses.handoverCut = ses.cut;
            }
            ses.backend = r.agent;
            ses.effort = "";
            ses.actualModel = "";
            ses.ctxUsed = 0;
            ses.ctxWindow = 0;
            ses.cut = false;
        }
        if (!r.model.equals(ses.model)) ses.actualModel = "";
        ses.model = r.model;
        // Auto's chosen model is NEVER a user-picked model (Finding 2).
        ses.userPickedModel = false;
        ses.userPickedModelKnown = true;
        ses.lastModelSwapKey = "";
        ses.autoRoute = r.key;
        sessions.save(ses);
    }

    /** A wait for a free route ends (a new message, a model picked by hand, the chat archived or Stop waiting). */
    private void endWait(Sessions.Session ses) {
        if (ses.autoWaitAt == 0) return;
        ses.autoWaitAt = ses.autoTriedAt = 0;
        Auto.cancel(app, ses.id);
        // the message Auto carried won't go on: what was allowed without asking for it ends here (as a run's end does)
        // (not while a send of this chat is still waiting on a check: that send is about to run with these)
        if (!busy(ses) && ses.schedule == null) ses.allowed.clear();
        sessions.save(ses);
    }

    /**
     * Auto's wait for a free route ends and the message it carried won't go on (see endWait's callers that say so):
     * that job is over, not finished, for the saved list too (see JobWait). Not an end while a send still waits.
     */
    private void giveUpWait(Sessions.Session ses) {
        boolean was = ses.autoWaitAt != 0;
        endWait(ses);
        if (was && !busy(ses)) listJobEnded(ses, false);
    }

    /**
     * The message Auto handed on can't go on (the chat left Auto or was archived, or the next agent couldn't
     * start): the task ends here, which the run that hit the limit didn't say. What was allowed without asking ends,
     * and someone who isn't looking is told, as at any run's end.
     */
    private void autoGaveUp(Sessions.Session ses, boolean tell) {
        // (not while a send of this chat is still waiting on a check: it hasn't had its chance yet)
        if (busy(ses)) return;
        listJobEnded(ses, false); // (the job it carried ends here, not finished)
        if (ses.schedule == null) ses.allowed.clear();
        if (!tell) return;
        CodexLive.agentDone(ses, ses.outcome, !ses.lastReply.isEmpty());
        boolean away = Triggers.locked(app) || (ses.background && !viewing.contains(ses));
        if ((ses.awake || away) && ses.parent.isEmpty()) KeepAwake.notifyEnded(app, ses);
    }

    /** Stop waiting, under the chat: the message stays as it is, unsent. */
    void stopWaiting(Sessions.Session ses) {
        if (ses.autoWaitAt == 0) return;
        giveUpWait(ses);
        add(ses, Bubble.Kind.NOTE, app.getString(R.string.auto_stopped_waiting));
        changed();
    }

    /** Every free route is at its limit: the chat says when the first is back, and waits for it (an alarm). */
    private void startWait(Sessions.Session ses, AutoPlan.Outcome o, java.util.Map<String, AutoPlan.Mark> marks) {
        long now = System.currentTimeMillis();
        AutoPlan.Mark back = o.back == null ? null : marks.get(o.back.key);
        String note = o.busy ? app.getString(R.string.auto_note_all_busy) // (it tries again in a minute)
                : back == null ? app.getString(R.string.auto_note_all_out_hourly)
                : app.getString(o.hourly ? R.string.auto_note_all_out_mixed : R.string.auto_note_all_out, o.back.name,
                Auto.about(back.until - now));
        if (o.busy) add(ses, Bubble.Kind.NOTE, note);
        else addFreeLimitCard(ses, freeLimitText(back != null && back.timed ? back.until : 0L, now));
        // nobody looking (as at a run's end): the wait is told, or the task looked like it was still going or done
        if ((ses.awake || Triggers.locked(app) || !viewing.contains(ses)) && ses.parent.isEmpty()) KeepAwake.notifyWaiting(app, ses, note);
        ses.autoTried.clear(); // (a new round when it wakes: each route once again)
        ses.autoWaitAt = o.wakeAt;
        ses.autoTriedAt = 0;
        sessions.save(ses);
        Auto.arm(app, ses);
    }

    /**
     * The run of a chat set to Auto is over (main thread, before runEnded): when it ended on a limit, the route is
     * marked and the message goes on to the next route, or waits; true then (the run's end isn't the task's). Not after
     * Stop. A try while waiting: its errors are shown now if it failed for another reason, which ends the wait.
     */
    private boolean autoEnd(Sessions.Session ses) {
        if (!ses.autoRun) return false;
        boolean hold = ses.autoHold, skipped = ses.autoSkip;
        ses.autoRun = ses.autoHold = ses.autoSkip = false;
        List<String> held = new ArrayList<>(ses.heldErrors);
        ses.heldErrors.clear();
        List<AutoPlan.Route> routes = Auto.routes(app, ses);
        AutoPlan.Route failed = Auto.find(routes, ses.autoRoute);
        // (an archived chat isn't handed on, nor waits: its run ends as any run does, its error shown)
        boolean on = sessions.all.contains(ses) && Auto.applies(app, ses) && !ses.archived;
        Limits.Limit limit = !on ? null : skipped ? (failed == null ? null : Limits.Limit.busy())
                : "failed".equals(ses.outcome) ? Auto.limitOf(ses, failed, ses.runErrors) : null;
        if (limit == null) {
            for (String e : held) {
                if ("failed".equals(ses.outcome)) runEndCause.putIfAbsent(ses.id, app.getString(errorMessage(PlainError.kind(e))));
                else showPlainError(ses, e, false);
            }
            if (hold || !"failed".equals(ses.outcome)) endWait(ses); // (it worked, or failed for another reason)
            return false;
        }
        // a model that isn't available isn't a limit: a try's errors are shown too, in plain words
        if (limit.unavailable) for (String e : held) showPlainError(ses, e, false);
        long now = System.currentTimeMillis();
        int steps = ses.runSteps;
        String done = stepText(ses);
        if (!done.isEmpty()) ses.autoSteps = clipStart(ses.autoSteps + "[" + failed.name + "]\n" + done + "\n", STEPS_MAX);
        java.util.Map<String, AutoPlan.Mark> marks = Auto.marks(app);
        AutoPlan.Outcome o = AutoPlan.afterLimit(routes, marks, ses.autoTried, failed, limit, now);
        // no ticked agent's model is there: no wait brings one back. The run ends with the agent's own error (it waited,
        // tried hourly and added the same errors each time)
        if (limit.unavailable && failed != null) ses.autoGone.add(failed.key);
        if (limit.unavailable && o.kind == AutoPlan.Outcome.WAIT) {
            boolean others = false;
            for (AutoPlan.Route r : routes) others |= r.on && r.ready && !ses.autoGone.contains(r.key);
            if (!others) {
                for (String k : ses.autoGone) marks.remove(k); // (the next message tries them again)
                Auto.saveMarks(app, routes, marks);
                endWait(ses);
                return false;
            }
        }
        Auto.saveMarks(app, routes, marks);
        if (o.kind == AutoPlan.Outcome.SWITCH) {
            if (skipped) {
                add(ses, Bubble.Kind.NOTE, steps > 0 ? app.getString(R.string.auto_note_skipped_after, failed.name, o.to.name)
                        : app.getString(R.string.auto_note_skipped, failed.name, o.to.name));
            } else if (limit.unavailable) { // (also on a try while waiting: its error is in the chat)
                add(ses, Bubble.Kind.NOTE, app.getString(R.string.auto_note_unavailable, failed.name, o.to.name));
            } else if (!hold) {
                add(ses, Bubble.Kind.NOTE, limit.busy ? (steps > 0
                        ? MayaApp.plural(R.plurals.auto_note_busy_after, steps, failed.name, steps, o.to.name)
                        : app.getString(R.string.auto_note_busy, failed.name, o.to.name))
                        : steps > 0
                        ? MayaApp.plural(R.plurals.auto_note_after, steps, failed.name, steps, o.to.name)
                        : limit.timed ? app.getString(R.string.auto_note_before, failed.name, Auto.about(limit.until - now), o.to.name)
                        : app.getString(R.string.auto_note_before_no_time, failed.name, o.to.name));
            }
            final int runId = ses.runId;
            main.post(() -> {
                if (ses.runId == runId) autoResend(ses, o.to, hold);
            });
        } else if (hold) { // still none back: the wait goes on, its card says when Auto last tried (nothing in the chat)
            ses.autoTried.clear();
            ses.autoWaitAt = o.wakeAt;
            ses.autoTriedAt = now;
            Auto.arm(app, ses);
        } else {
            startWait(ses, o, marks);
        }
        sessions.save(ses);
        return true;
    }

    /** At most this much of the steps done for a message is handed on (its end: where the work stands). */
    private static final int STEPS_MAX = 16_000;

    /** The start of s cut so that it fits in max UTF-8 bytes. */
    private static String clipStart(String s, int max) {
        String t = tail(s, max);
        return t.length() < s.length() ? "…" + t : t;
    }

    /** This run's steps and words, in order, each phone action with the first line of what it returned. */
    private String stepText(Sessions.Session ses) {
        List<String[]> out = StepLog.steps(ses.id);
        boolean[] used = new boolean[out.size()];
        StringBuilder b = new StringBuilder();
        for (String l : ses.runLog) {
            String line = l;
            if (l.startsWith("Step: ")) {
                String label = l.substring(6);
                for (int i = 0; i < out.size(); i++) {
                    if (used[i] || !out.get(i)[0].equals(label)) continue;
                    used[i] = true;
                    if (!out.get(i)[1].isEmpty()) line = l + " → " + out.get(i)[1];
                    break;
                }
            }
            b.append("- ").append(line.replace('\n', ' ')).append('\n');
        }
        return b.toString();
    }

    /** The message Auto carries goes to the route r now (no second bubble). hold: a try while waiting. */
    private void autoResend(Sessions.Session ses, AutoPlan.Route r, boolean hold) {
        // (a run of the chat's own: a message of the user's ended the hand-over already; or the chat is deleted)
        // (nor while a send of this chat is still waiting on a check: it goes first, in its own order)
        if (busy(ses) || !sessions.all.contains(ses)) return;
        if (!Auto.applies(app, ses) || ses.archived || ses.autoPrompt.isEmpty()) {
            if (hold) giveUpWait(ses);
            else autoGaveUp(ses, false); // (the user did this, and is looking)
            changed();
            return;
        }
        String from = ses.handover != null ? Account.nameOf(ses.handover) : null;
        AutoPlan.Route was = Auto.find(Auto.routes(app, ses), ses.autoRoute);
        boolean same = was != null && was.key.equals(r.key); // (the same route again, after a wait)
        // (back on the agent the chat was handed to, which never answered: the chat came from the one before it)
        String fromName = was != null && !(was.agent.equals(r.agent) && from != null) ? was.name
                : from != null ? from : ses.brainName();
        autoMove(ses, r);
        liteBefore(ses);
        boolean fresh = ses.handover != null || ses.reseed;
        String err = null;
        if (MayaService.get() == null) err = app.getString(SetupState.accessibilityEnabled(app) ? R.string.hub_accessibility_dead
                : R.string.hub_accessibility_off);
        if (err == null) err = autoLaunch(ses, autoText(ses, fromName, fresh, same), fresh, hold);
        if (err == null) return;
        if (hold) { // (Maya can't run it now: the wait goes on, and tries again soon)
            ses.autoWaitAt = System.currentTimeMillis() + AUTO_RETRY_MS;
            sessions.save(ses);
            Auto.arm(app, ses);
            return;
        }
        add(ses, Bubble.Kind.ERROR, err);
        autoGaveUp(ses, true);
        changed();
    }

    /** A wait's try that couldn't start, or one under way, has Auto try again after this long (its alarm). */
    private static final long AUTO_RETRY_MS = 15 * 60_000L;

    /** Starts the chat's agent on Auto's text, as a message does, without a bubble of the user's. Null when it went. */
    private String autoLaunch(final Sessions.Session ses, String forAgent, boolean fresh, boolean hold) {
        if (AgentUpdates.updating(ses.backend)) return app.getString(R.string.agent_being_updated, Account.nameOf(ses.backend));
        FreeModels.Selection ocSel = "opencode".equals(ses.backend)
                ? resolveOpenCodeBeforeStart(ses, true, ses.model) : null;
        if (ocSel != null && !ocSel.allowed()) return ocSel.reason;
        String runModel = ocSel != null ? ocSel.model : model(app, ses);
        String noModel = OpenRouterSetup.refusal(app, ses.backend, runModel);
        if (noModel != null) return noModel;
        final int[] run = {-1};
        String filesArg = android.text.TextUtils.join(",", ses.autoFiles);
        String dev = devArg(ses);
        boolean lite = Lite.on(ses);
        try {
            Helper.runFor(app, ses.id, code -> main.postDelayed(() -> helperGone(ses, run[0], code), HELPER_GONE_MS),
                    "ask", ses.id, ses.backend, dev, forAgent, runModel,
                    filesArg, ses.effort, fresh ? "fresh" : "",
                    lite ? "lite" : "", ses.folder, ses.incognito ? "incognito" : "", "",
                    pageReads(ses, lastUserPrompt(ses)));
        } catch (Exception e) {
            return e.getMessage();
        }
        if ("opencode".equals(ses.backend) && ocSel != null) {
            java.util.Set<String> tried = new java.util.HashSet<>();
            tried.add(runModel);
            FreeModels.recordRun(ses.id, new FreeModels.RunState(runModel, ocSel.isUserChoice,
                    ses.autoPrompt, filesArg, dev, ses.effort, lite, ses.folder, ses.incognito, tried, 0));
        }
        ses.liteAsk = lite ? ses.autoPrompt : ""; // (the user's message Auto carries: see liteBefore)
        ses.liteEarlier = lite ? liteHistory(ses, autoAt(ses), null) : ""; // (the words autoText gave with it)
        clearRetryOnNewMessage(ses); // (the carried message moved the chat on)
        ses.interrupted = false;
        startRun(ses);
        ses.autoRun = true;
        ses.autoHold = hold;
        run[0] = ses.runId;
        ses.status = app.getString(R.string.hub_got_it);
        if (hold) { // (the wait's alarm is set again for while it tries: if Android closes Maya now, it tries again)
            ses.autoWaitAt = System.currentTimeMillis() + AUTO_RETRY_MS;
            Auto.arm(app, ses);
        }
        sessions.save(ses);
        changed();
        watch(ses);
        return null;
    }

    /** Where the message Auto carries is in the chat (its size when it isn't known). */
    private static int autoAt(Sessions.Session ses) {
        return ses.autoMsgAt >= 0 && ses.autoMsgAt < ses.messages.size()
                && ses.messages.get(ses.autoMsgAt).kind == Bubble.Kind.USER ? ses.autoMsgAt : ses.messages.size();
    }

    /**
     * What the next route is given: the user's message, and when it is another agent (or one that starts anew), the
     * chat before that message; when steps were done for it, those steps and their outcomes, and to carry on.
     */
    private String autoText(Sessions.Session ses, String from, boolean fresh, boolean same) {
        int at = autoAt(ses);
        boolean steps = !ses.autoSteps.isEmpty();
        StringBuilder b = new StringBuilder();
        // lite: a conversation of its own, with the chat before the message in words (see liteBefore)
        if (Lite.on(ses)) b.append(liteHistory(ses, at, null));
        if (fresh && ses.handover == null) { // (a fork or an edited message, still on its own agent: no other one to name)
            String[] t = transcript(ses, at);
            if (!t[0].isEmpty()) {
                b.append("[This chat starts from an earlier conversation: the user forked it here, edited their message, ")
                        .append("or gave the chat another project folder. Below is the conversation before the user's latest message")
                        .append(t[1].isEmpty() ? "" : " (its earlier part is left out)")
                        .append(", oldest first. It is context: what was asked and answered. You don't have the steps, files ")
                        .append("or tool results from then, so look again at anything you need (read the screen, open the ")
                        .append("file) rather than assuming.]\n\n").append(t[0]).append("[End of the earlier conversation.]\n\n");
            }
        }
        if (fresh && ses.handover != null) {
            String[] t = transcript(ses, at);
            b.append("[This chat was with another agent (").append(from).append(") until now. The user set the chat to ")
                    .append("Auto (free agents, one after the other), and Maya moved it to you because that agent hit its ")
                    .append("usage limit.");
            if (!t[0].isEmpty()) {
                b.append(" Below is the conversation before the user's latest message").append(t[1].isEmpty() ? "" : " (its earlier part is left out)")
                        .append(", oldest first. It is context: what was asked and answered. You don't have that agent's ")
                        .append("files or tool results, so look again at anything you need (read the screen, open the ")
                        .append("file) rather than assuming.]\n\n").append(t[0]).append("[End of the earlier conversation.]\n\n");
            } else {
                b.append("]\n\n");
            }
            b.append(steps ? "[The user's message, which the other agent started on:]\n\n" : "[The user's message to you now:]\n\n");
        } else if (same) { // (after a wait: the same agent and model, back from its limit)
            b.append(steps ? "(From Maya, not the user) Your usage limit stopped you in the middle of this task, and "
                    + "you're back now. The user's message was:\n\n"
                    : "(From Maya, not the user) Your usage limit stopped you before you answered this message, and "
                    + "you're back now. The user's message again:\n\n");
        } else {
            b.append(steps ? "(From Maya, not the user) The model you were on hit its usage limit in the middle of this "
                    + "task, and you go on with another model now. The user's message was:\n\n"
                    : "(From Maya, not the user) The model you were on hit its usage limit before it answered, and you go "
                    + "on with another model now. The user's message again:\n\n");
        }
        b.append(ses.autoPrompt);
        if (steps) {
            b.append("\n\n[What was done for it before the limit, step by step, with what each step returned:]\n")
                    .append(ses.autoSteps)
                    .append("[Carry on from where it stopped: check the screen first, and don't redo what was done, such as ")
                    .append("sending a message again.]");
        }
        return b.toString();
    }

    /**
     * A chat's wait for a free route is up (its alarm, main thread): the first route back gets the message, its errors
     * held back. When Maya can't run it now (another chat works, no service, no internet), it tries again soon.
     */
    void autoWake(String chat) {
        Sessions.Session ses = sessions.find(chat);
        if (ses == null || ses.autoWaitAt == 0) return;
        if (!Auto.applies(app, ses) || ses.archived) {
            giveUpWait(ses);
            changed();
            return;
        }
        long now = System.currentTimeMillis();
        MayaService svc = MayaService.get();
        // (the chat works meanwhile: a scheduled run, Auto's own try, or a note sent as a message; again once it's done)
        // (or a send of this chat is still waiting on a check: that one goes first)
        if (busy(ses) || svc == null || Schedules.busy(this, svc)) {
            ses.autoWaitAt = now + 5 * 60_000L;
            sessions.save(ses);
            Auto.arm(app, ses);
            return;
        }
        List<AutoPlan.Route> routes = Auto.routes(app, ses);
        AutoPlan.Route r = AutoPlan.next(routes, Auto.marks(app), ses.autoTried, now);
        if (r == null) { // (none back yet, a clock moved): again when the first one is due
            ses.autoWaitAt = AutoPlan.waiting(routes, Auto.marks(app), now).wakeAt;
            sessions.save(ses);
            Auto.arm(app, ses);
            return;
        }
        ses.autoTriedAt = now;
        autoResend(ses, r, true);
    }

    /**
     * The most of a chat's text a new agent is handed, in UTF-8 bytes: the end of it, where the work stands. The
     * message goes to the agent as one argument, which Linux caps at 128 KB, and it shares that with the user's
     * own message and, for some agents, Maya's instructions.
     */
    private static final int HANDOVER_MAX = 60_000;

    /** The end of s that fits in max UTF-8 bytes, cut between characters. */
    private static String tail(String s, int max) {
        int bytes = 0, i = s.length();
        while (i > 0) {
            int cp = s.codePointBefore(i);
            int n = cp < 0x80 ? 1 : cp < 0x800 ? 2 : cp < 0x10000 ? 3 : 4;
            if (bytes + n > max) break;
            bytes += n;
            i -= Character.charCount(cp);
        }
        return s.substring(i);
    }

    /** Who said what in the chat so far, oldest first, its end within HANDOVER_MAX; {text, "cut" or ""}. */
    private static String[] transcript(Sessions.Session ses) {
        return transcript(ses, ses.messages.size());
    }

    /** As above, up to the message at end (left out, with what follows it). */
    private static String[] transcript(Sessions.Session ses, int upTo) {
        // lite (a small model): never this; its every run gets the chat's words from liteHistory (see liteBefore)
        if (Lite.on(ses)) return new String[]{"", ""};
        StringBuilder b = new StringBuilder();
        List<Sessions.Msg> msgs = new ArrayList<>(ses.messages);
        for (Sessions.Msg m : msgs.subList(0, Math.max(0, Math.min(upTo, msgs.size())))) {
            if (m.kind != Bubble.Kind.USER && m.kind != Bubble.Kind.MAYA) continue;
            if (m.text == null || m.text.trim().isEmpty()) continue;
            // (in a chat with a team: who a message went to, and which member said what)
            b.append(m.kind == Bubble.Kind.USER ? (m.to.isEmpty() || m.toLeader && !m.to.contains(",") ? "User: " : "User (to " + m.to + "): ")
                    : m.from.isEmpty() ? "Assistant: " : m.fromName + " (team member): ").append(m.text.trim()).append("\n\n");
        }
        String all = b.toString(), end = tail(all, HANDOVER_MAX);
        return new String[]{end, end.length() < all.length() ? "cut" : ""};
    }

    /**
     * Lite: the chat before the message at upTo, in words only (see LiteHistory), for its run, a conversation of its
     * own (see liteBefore); skip: messages left out (a late note, which is the run's own message). A message the user
     * added while the agent worked (its "Added while working" line follows it) is part of the exchange it came in. In a
     * chat with a team, what the leader hasn't heard yet stays out: it is in the leader's digest (Team.digest). A
     * notification rule's line (someone else's message) stays out, what its run answered stays; Continue's message
     * isn't a new task: what came after it belongs to the task it carried on.
     */
    private String liteHistory(Sessions.Session ses, int upTo, java.util.Set<Sessions.Msg> skip) {
        boolean leader = ses.team != null && ses.parent.isEmpty();
        String[] noted = app.getString(R.string.hub_note_added, "\u0000").split("\u0000", -1);
        String resumed = app.getString(R.string.hub_resume_message).trim();
        List<Sessions.Msg> msgs = new ArrayList<>(ses.messages);
        List<LiteHistory.Item> items = new ArrayList<>();
        int end = Math.max(0, Math.min(upTo, msgs.size()));
        for (int i = 0; i < end; i++) {
            Sessions.Msg m = msgs.get(i);
            if (skip != null && skip.contains(m)) continue;
            if (m.thought != null) continue; // (its thinking: never in what an agent gets, nor a step that cuts an answer)
            LiteHistory.Kind k = LiteHistory.Kind.OTHER;
            String who = "";
            String text = m.text == null ? "" : m.text.trim();
            if (m.kind == Bubble.Kind.USER) {
                if (leader && !m.toLeader && i >= ses.teamAt) continue;
                boolean note = i + 1 < msgs.size() && noteLine(msgs.get(i + 1), noted); // (its line may be past upTo)
                // a rule's run: its line holds someone else's message (and older ones, from before the mark, start
                // with the rule's bell or Check again's arrows); Continue: the task it carried on goes on
                if (m.rule || text.startsWith("\uD83D\uDD14 ") || text.startsWith("\uD83D\uDD04 ")) k = LiteHistory.Kind.RULE;
                else if (!note && text.equals(resumed)) k = LiteHistory.Kind.OTHER;
                else k = note ? LiteHistory.Kind.NOTE : LiteHistory.Kind.USER;
                who = m.to.isEmpty() || m.toLeader && !m.to.contains(",") ? "" : m.to;
            } else if (m.kind == Bubble.Kind.MAYA && !m.from.isEmpty()) {
                if (leader && !m.heard) continue;
                k = LiteHistory.Kind.MEMBER;
                who = m.fromName;
            } else if (m.kind == Bubble.Kind.MAYA) {
                k = LiteHistory.Kind.AGENT;
            } else if (m.kind == Bubble.Kind.STEP && !noteLine(m, noted) || m.kind == Bubble.Kind.ERROR && m.cut) {
                // (Maya's line for a note isn't a step; an error that ended the run cut off what the agent was
                // saying, as a step does; any other error, such as a message that couldn't go, leaves the answer be)
                k = LiteHistory.Kind.STEP;
            }
            StringBuilder files = new StringBuilder();
            if (k != LiteHistory.Kind.OTHER && k != LiteHistory.Kind.STEP && k != LiteHistory.Kind.RULE) {
                for (String f : m.files) files.append(files.length() > 0 ? ", " : "").append(Attachments.name(f));
                for (String f : m.linux) files.append(files.length() > 0 ? ", " : "").append(f);
            }
            items.add(new LiteHistory.Item(k, who, k == LiteHistory.Kind.STEP || k == LiteHistory.Kind.RULE ? "" : m.text,
                    files.toString()));
        }
        return LiteHistory.of(items);
    }

    /** Maya's "Added while working" line after a note of the user's (noted: that line's text around the name). */
    private static boolean noteLine(Sessions.Msg m, String[] noted) {
        return noted.length == 2 && m.kind == Bubble.Kind.STEP && m.text != null && m.text.startsWith(noted[0])
                && m.text.endsWith(noted[1]);
    }

    /** A fork's chat so far, or the chat before an edited message, for its agent that starts anew (issue #44). */
    private static String reseedText(Sessions.Session ses) {
        String[] t = transcript(ses);
        if (t[0].isEmpty()) return "";
        return "[This chat starts from an earlier conversation: the user forked it here, edited their message and "
                + "is asking again from this point, or gave the chat another project folder. Below is the conversation so far" + (t[1].isEmpty() ? "" : " (its "
                + "earlier part is left out)") + ", oldest first. It is context: what was asked and answered. You don't "
                + "have the steps, files or tool results from then, so look again at anything you need (read the "
                + "screen, open the file) rather than assuming. Don't redo actions it reports as done.]\n\n" + t[0]
                + "[End of the earlier conversation. The user's message to you now:]\n\n";
    }

    /**
     * Fork from here (issue #44): a new chat with this one's messages up to and including index, the same agent,
     * model and Linux tools, and nothing approved or pending. Null when it can't be made.
     */
    Sessions.Session fork(Sessions.Session ses, int index) {
        // (not while a send of this chat is still waiting on a check: the copy would show a message that was never
        //  sent, with nothing of it to send)
        if (busy(ses) || !ses.parent.isEmpty() || index < 0 || index >= ses.messages.size()) return null;
        Sessions.Session f = sessions.copy(ses, index + 1, app.getString(R.string.chat_fork_title, ses.label()));
        if (f == null) return null;
        sessions.add(f, Bubble.Kind.NOTE, app.getString(R.string.chat_forked_from, ses.label()), null);
        sessions.select(f);
        changed();
        return f;
    }

    /**
     * The user edited their message at index (issue #44): it and everything after it go, and the edited text is sent
     * from there, to an agent that starts fresh with the chat before it. The chat as it was is kept, archived, as
     * "… (before edit)". Returns an error to show, or null.
     */
    String edit(Sessions.Session ses, int index, String text) {
        ses.spokenAsk = false; // (an edited message is typed)
        // (members too: an answer of one that ends later would land in the chat cut short)
        // (nor while a send of this chat is still waiting on a check: asking again would cut the chat under it)
        if (busy(ses) || Team.working(this, ses)) return app.getString(R.string.chat_edit_running);
        if (!ses.parent.isEmpty() || index < 0 || index >= ses.messages.size()
                || !ses.messages.get(index).editable() || text.trim().isEmpty()) {
            return app.getString(R.string.chat_edit_failed); // (the message isn't there any more): said, not dropped
        }
        Sessions.Session before = sessions.copy(ses, ses.messages.size(),
                app.getString(R.string.chat_before_edit_title, ses.label()));
        if (before == null) return app.getString(R.string.chat_edit_failed);
        before.archived = true;
        before.editCopy = true;
        sessions.save(before);
        java.util.List<String> files = new ArrayList<>(ses.messages.get(index).files);
        java.util.List<Sessions.Msg> cut = new ArrayList<>(ses.messages.subList(index, ses.messages.size()));
        boolean wasReseed = ses.reseed, wasInterrupted = ses.interrupted;
        String wasHandover = ses.handover;
        while (ses.messages.size() > index) ses.messages.remove(ses.messages.size() - 1);
        MayaService svc = MayaService.get();
        if (svc != null && svc.bubble() != null) svc.bubble().redrawLater(ses); // the bubble's panel shows it whole again
        String wasTitle = ses.title;
        // the first message edited: a chat named after it (not by the user) is named after the new one
        if (index == 0 && ses.title.equals(Sessions.autoTitle(cut.get(0).text, cut.get(0).files))) ses.title = "";
        ses.reseed = true;
        ses.handover = null;
        ses.interrupted = false;
        sessions.save(ses);
        String err = send(ses, text.trim(), files.isEmpty() ? null : files);
        if (err != null && !ses.running) { // it didn't go: the chat as it was, and no copy of it in Archived
            while (ses.messages.size() > index) ses.messages.remove(ses.messages.size() - 1);
            ses.messages.addAll(cut);
            ses.reseed = wasReseed;
            ses.title = wasTitle;
            ses.handover = wasHandover;
            ses.interrupted = wasInterrupted;
            sessions.save(ses);
            sessions.remove(before);
        } else if (err == null) {
            for (int i = ses.messages.size() - 1; i >= 0; i--) {
                Sessions.Msg m = ses.messages.get(i);
                if (m.kind != Bubble.Kind.USER) continue;
                m.edited = true;
                break;
            }
            sessions.save(ses);
        }
        changed();
        return err;
    }

    /** The chat so far, for the agent that takes it over: who said what, oldest first, marked as context. */
    private static String handover(Sessions.Session ses) {
        String[] t = transcript(ses);
        if (t[0].isEmpty()) return "";
        String all = t[0];
        boolean cutOff = !t[1].isEmpty();
        return "[This chat was with another agent (" + Account.nameOf(ses.handover) + ") until now, and the user switched it to you. "
                + "Below is the conversation so far" + (cutOff ? " (its earlier part is left out)" : "") + ", oldest "
                + "first. It is context: what was asked and answered. You don't have that agent's steps, files or tool "
                + "results, so look again at anything you need (read the screen, open the file) rather than assuming. "
                + "Don't redo actions it reports as done.]\n\n" + all + "[End of the earlier conversation. The user's "
                + "message to you now:]\n\n";
    }

    /** Change a chat's effort ("" = the agent's default); the next message uses it. */
    void setEffort(Sessions.Session ses, String effort) {
        ses.effort = effort == null ? "" : effort;
        // (no line in the chat: it showed up as "1 tool call", and the chip in the message box says the model and effort)
        sessions.save(ses);
        changed();
    }

    /** Chats where the AI asked for Linux tools before a job, until the person answers or turns them on. */
    private final java.util.Map<String, String> linuxAsked = new java.util.HashMap<>();
    /** Message index when request_linux_tools was called, so carryOnLinux includes every pending request & promised step. */
    private final java.util.Map<String, Integer> linuxAskedAt = new java.util.HashMap<>();
    /** Optional promised step text passed to request_linux_tools. */
    private final java.util.Map<String, String> linuxAskedPromised = new java.util.HashMap<>();
    /** Chats whose turn ended after the person turned Linux tools on for an asked job: one carry-on message is owed. */
    private final java.util.Set<String> linuxCarry = new java.util.HashSet<>();

    /** The agent asked for Linux tools before starting a job (see Tools.requestLinuxTools): show the Turn on card. */
    void linuxToolsAsked(Sessions.Session ses, String cardId) {
        linuxToolsAsked(ses, cardId, null);
    }

    void linuxToolsAsked(Sessions.Session ses, String cardId, String promised) {
        synchronized (linuxAsked) {
            linuxAsked.put(ses.id, cardId);
            linuxAskedAt.put(ses.id, ses.messages.size());
            if (promised != null && !promised.trim().isEmpty()) linuxAskedPromised.put(ses.id, promised.trim());
            else linuxAskedPromised.remove(ses.id);
        }
    }

    /** The person said Not now (or closed the card): no waiting job any more. */
    void linuxToolsDeclined(Sessions.Session ses) {
        synchronized (linuxAsked) {
            linuxAsked.remove(ses.id);
            linuxAskedAt.remove(ses.id);
            linuxAskedPromised.remove(ses.id);
        }
        synchronized (linuxCarry) {
            linuxCarry.remove(ses.id);
        }
    }

    /** Turn a chat's Linux tools on or off; the next message uses them (a running one keeps what it started with). */
    void setDev(Sessions.Session ses, boolean on) {
        boolean was = ses.dev, wasRunning = ses.running;
        ses.dev = on;
        sessions.save(ses);
        String cardId;
        synchronized (linuxAsked) {
            cardId = linuxAsked.remove(ses.id);
        }
        if (was != on && LinuxToolsAsk.shouldCarryOn(cardId != null, was, on)) {
            MayaService svc = MayaService.get();
            if (cardId != null && svc != null && svc.bubble() != null) svc.bubble().cancelCardById(cardId);
            if (LinuxToolsAsk.sendNow(wasRunning)) {
                carryOnLinux(ses);
            } else {
                synchronized (linuxCarry) {
                    linuxCarry.add(ses.id); // (the running turn ends first, then Maya's own carry-on message goes)
                }
            }
        } else if (!on) {
            synchronized (linuxAsked) {
                linuxAskedAt.remove(ses.id);
                linuxAskedPromised.remove(ses.id);
            }
            synchronized (linuxCarry) {
                linuxCarry.remove(ses.id);
            }
        }
        if (was != on && wasRunning && ses.parent.isEmpty()) { // say when the change begins while a task runs
            add(ses, Bubble.Kind.NOTE, app.getString(on ? R.string.chat_linux_tools_on_next
                    : R.string.chat_linux_tools_off_next));
        }
        changed();
    }

    /** Maya sends the AI one message of its own so the waiting job goes on now that Linux tools are on. */
    private void carryOnLinux(Sessions.Session ses) {
        if (ses.running || !ses.dev) return;
        Integer askedAt;
        String promised;
        synchronized (linuxAsked) {
            askedAt = linuxAskedAt.remove(ses.id);
            promised = linuxAskedPromised.remove(ses.id);
        }
        java.util.List<LinuxToolsAsk.Entry> entries = new java.util.ArrayList<>(ses.messages.size());
        for (Sessions.Msg m : ses.messages) {
            boolean doneStep = m.kind == Bubble.Kind.STEP && !m.notDone && m.thought == null
                    && m.work != null && !m.work.failed && !m.work.draft;
            String tool = m.work != null ? m.work.tool : "";
            entries.add(new LinuxToolsAsk.Entry(
                    m.kind == Bubble.Kind.USER,
                    m.kind == Bubble.Kind.MAYA,
                    m.turn,
                    doneStep,
                    tool,
                    m.text));
        }
        String prompt = LinuxToolsAsk.buildCarryOnPrompt(entries,
                askedAt == null ? ses.messages.size() : askedAt, promised);
        carryOn(ses, app.getString(R.string.chat_linux_tools_carry), prompt);
    }

    /**
     * Set or remove (null) a chat's scheduled task, and its alarm with it. Removing it also ends the "Allowed without
     * asking" apps kept for it (a running chat keeps them until its run ends, as any chat).
     */
    void setSchedule(Sessions.Session ses, Schedules.Plan plan) {
        ses.schedule = plan;
        // (not while a send of this chat is still waiting on a check: it is about to run with what it was allowed)
        if (plan == null && !busy(ses)) ses.allowed.clear();
        sessions.save(ses);
        Schedules.set(app, ses);
        changed();
    }

    /** Long-task mode for a chat: the screen stays on while it works (see KeepAwake); a running one gets it at once. */
    String setIncognito(Sessions.Session ses, boolean on) {
        // (not while a send of this chat is still waiting on a check: an incognito chat keeps nothing of it, so that
        //  send would be lost if Maya were closed before it went)
        if (busy(ses)) return app.getString(R.string.maya_chat_busy_change);
        // the chat and its team's members and helpers alike: they work for it, and keep what it keeps (a member made
        // later takes it from the chat, see Team)
        java.util.Set<Sessions.Session> all = new java.util.HashSet<>();
        groupOf(ses, all);
        for (Sessions.Session h : all) {
            h.incognito = on;
            if (on) StepLog.deleteChat(app, h.id); // (what was kept of its steps goes, and a run under way keeps no more)
            sessions.save(h);
        }
        changed();
        return null;
    }

    /** Chat options → Tools: this chat's own on or off for a tool (null: as in Settings again). */
    void setTool(Sessions.Session ses, String tool, Boolean on) {
        if (on == null) ses.tools.remove(tool);
        else ses.tools.put(tool, on);
        sessions.save(ses);
        changed();
    }

    /** Chat options → Tools → Same as Settings. */
    void clearTools(Sessions.Session ses) {
        ses.tools.clear();
        sessions.save(ses);
        changed();
    }

    /** Lite mode (see Lite): the user's pick for this chat, from its next message on. */
    void setLite(Sessions.Session ses, boolean on) {
        ses.lite = on;
        sessions.save(ses);
        changed();
    }

    /** Can this chat's missing start be looked up? Claude Code and Codex keep a record Maya can read. */
    static boolean canRestore(Sessions.Session ses) {
        return ses.cut && ("claude".equals(ses.backend) || "codex".equals(ses.backend));
    }

    /**
     * A chat that lost its start to the old 150-message limit gets it back from its agent's own record of the
     * conversation (Claude Code's or Codex's session file in Maya's Linux): what the user and the agent said before
     * the first message Maya still has. The tool steps of that part aren't rebuilt, only the words. done gets how
     * many messages came back (0: none found), on the main thread.
     */
    void restoreEarlier(final Sessions.Session ses, final java.util.function.IntConsumer done) {
        final boolean codex = "codex".equals(ses.backend);
        final List<String> have = new ArrayList<>(); // Maya's first messages with words, as "U…" or "B…"
        for (Sessions.Msg m : ses.messages) {
            if (m.kind != Bubble.Kind.USER && m.kind != Bubble.Kind.MAYA || m.text.trim().length() < 8) continue;
            have.add((m.kind == Bubble.Kind.USER ? "U" : "B") + key(m.text));
            if (have.size() >= 8) break;
        }
        new Thread(() -> {
            final List<Sessions.Msg> early = new ArrayList<>();
            try {
                String dir = "$HOME/.maya/sessions/" + ses.id;
                String words = codex
                        ? "select(.type==\"response_item\" and .payload.type==\"message\" and (.payload.role==\"user\" or "
                        + ".payload.role==\"assistant\")) | {role:.payload.role, text:([.payload.content[]? | .text // empty] | join(\"\\n\"))}"
                        : "select(.type==\"user\" or .type==\"assistant\") | {role:.message.role, text:(if (.message.content|type)==\"string\" "
                        + "then .message.content else ([.message.content[]? | select(.type==\"text\") | .text] | join(\"\\n\")) end)}";
                String find = codex
                        ? "id=$(cat " + dir + "/codex-thread 2>/dev/null); f=$(find $HOME/.codex/sessions -name \"*$id.jsonl\" 2>/dev/null | head -1); "
                        : "id=$(cat " + dir + "/claude-session 2>/dev/null); f=$(ls $HOME/.claude/projects/*/$id.jsonl 2>/dev/null | head -1); ";
                Linux.exec(app, find + "[ -n \"$id\" ] && [ -f \"$f\" ] && jq -c '" + words
                        + " | select(.text != \"\" and (.text|startswith(\"<\")|not))' \"$f\" 2>/dev/null"
                        + " | jq -cs 'map(.text |= .[0:8000])' > " + dir + "/history.json", 180);
                java.io.File f = new java.io.File(Linux.root(app), "root/.maya/sessions/" + ses.id + "/history.json");
                byte[] b = java.nio.file.Files.readAllBytes(f.toPath());
                f.delete();
                JSONArray all = new JSONArray(new String(b, java.nio.charset.StandardCharsets.UTF_8));
                List<String> keys = new ArrayList<>();
                for (int i = 0; i < all.length(); i++) {
                    JSONObject o = all.getJSONObject(i);
                    keys.add(("user".equals(o.optString("role")) ? "U" : "B") + key(o.optString("text")));
                }
                // where Maya's part begins in the record: its first message with words (or, if that one reads
                // differently there, the next ones, minus those before them)
                int from = -1;
                for (int j = 0; j < have.size() && from < 0; j++) {
                    int i = keys.indexOf(have.get(j));
                    if (i >= 0) from = Math.max(0, i - j);
                }
                for (int i = 0; i < from; i++) {
                    JSONObject o = all.getJSONObject(i);
                    early.add(new Sessions.Msg("user".equals(o.optString("role")) ? Bubble.Kind.USER : Bubble.Kind.MAYA,
                            o.optString("text")));
                }
            } catch (Exception ignored) { // no record any more, or one that can't be read: nothing comes back
            }
            main.post(() -> {
                if (sessions.find(ses.id) == null) return;
                int room = Math.max(0, Sessions.MAX_MESSAGES - ses.messages.size());
                List<Sessions.Msg> add = early.size() > room ? early.subList(early.size() - room, early.size()) : early;
                ses.messages.addAll(0, add);
                ses.cut = false;
                sessions.save(ses);
                changed();
                done.accept(add.size());
            });
        }).start();
    }

    /** A message's words for comparing Maya's copy with the agent's record: the start, spaces evened out. */
    private static String key(String text) {
        String t = text.trim().replaceAll("\\s+", " ");
        return t.length() > 160 ? t.substring(0, 160) : t;
    }

    /** Background mode for a chat; switched off, its display goes (with what's on it). */
    void setBackground(Sessions.Session ses, boolean on) {
        ses.background = on;
        sessions.save(ses);
        if (!on) Background.close(MayaApp.context(), ses.id);
        changed();
    }

    /** Whether this chat's phone commands ask first (issue #101), whatever Settings says for the others. */
    void setShellAsk(Sessions.Session ses, boolean on) {
        ses.shellAsk = on ? "ask" : "never";
        sessions.save(ses);
        changed();
    }

    void setAwake(Sessions.Session ses, boolean on) {
        ses.awake = on;
        sessions.save(ses);
        changed();
    }

    /**
     * The chat's project folder ("" = the workspace itself): its agent starts there from the next message. The
     * agent's own conversation was begun in the folder the chat had, and agents keep them by folder each in its own
     * way (Pi and Claude Code file them under the folder's name). So, the same for all of them and as after a fork, a
     * chat that has messages starts its agent anew there, with the chat so far as text. Null when done, else why not.
     */
    String setFolder(Sessions.Session ses, String folder) {
        String f = folder == null ? "" : folder;
        if (!f.isEmpty() && !FilePlaces.validProject(f)) return app.getString(R.string.files_outside);
        if (f.equals(ses.folder) && !(f.isEmpty() && ses.wantsOwn)) return null;
        // (nor while a send of this chat is still waiting on a check: its prompt and files were made for this folder)
        if (busy(ses)) return app.getString(R.string.chat_folder_busy);
        leaveOwn(ses);
        ses.folder = f;
        ses.ownFolder = ses.wantsOwn = false; // the user's choice: a project, or the whole workspace
        if (!ses.messages.isEmpty()) ses.reseed = true;
        sessions.save(ses);
        changed();
        return null;
    }

    /**
     * A new chat's own folder is settled with the first message that starts a run in it, or goes to its team's
     * members: named after that message, and from then on the chat's.
     */
    private void settleOwn(Sessions.Session ses, String text, List<String> files) {
        if (!ses.wantsOwn || !ses.parent.isEmpty()) return;
        ses.wantsOwn = false;
        // (no run yet: a note in the chat before it, of a team set up, another agent chosen or a file sent to its
        // Linux tools, doesn't make it an old chat)
        if (ses.folder.isEmpty() && ses.said == 0) {
            ses.folder = ses.madeFolder = FilePlaces.ownName(ses.title.isEmpty() ? Sessions.autoTitle(text, files) : ses.title, ses.id);
            ses.ownFolder = true;
        }
        sessions.save(ses);
    }

    /** The chat goes back to a folder of its own (chat options): made now when it has messages, else with its first. */
    String setOwnFolder(Sessions.Session ses) {
        if (ses.ownFolder || (ses.wantsOwn && ses.folder.isEmpty())) return null;
        // (nor while a send of this chat is still waiting on a check: its prompt and files were made for this folder)
        if (busy(ses)) return app.getString(R.string.chat_folder_busy);
        if (ses.messages.isEmpty()) {
            ses.folder = "";
            ses.wantsOwn = true;
        } else {
            if (!FilePlaces.isOwnPath(ses.madeFolder)) ses.madeFolder = FilePlaces.ownName(ses.label(), ses.id);
            ses.folder = ses.madeFolder; // (the one it had before, with what it left there)
            ses.ownFolder = true;
            ses.wantsOwn = false;
            ses.reseed = true;
        }
        sessions.save(ses);
        changed();
        return null;
    }

    /** How many other chats work in this folder or inside it (a chat's own team members don't count). */
    int folderUsers(Sessions.Session ses) {
        int n = 0;
        for (Sessions.Session o : sessions.all) {
            // (the copy Maya keeps of a chat before a message was edited doesn't hold it: it would keep the folder
            // for good, also an incognito chat's. A chat the user archived does: it comes back with its next message)
            if (o == ses || o.parent.equals(ses.id) || o.folder.isEmpty() || o.editCopy || deletingGroup.contains(o)) continue;
            if (o.folder.equals(ses.folder) || o.folder.startsWith(ses.folder + "/")) n++;
        }
        return n;
    }

    /** The chat's own folder, when it has one that is only its own (what deleting the chat may take along), else null. */
    java.io.File ownFolderOf(Sessions.Session ses) {
        if (!ses.ownFolder || !FilePlaces.isOwnPath(ses.folder) || folderUsers(ses) > 0) return null;
        try {
            java.io.File f = FilePlaces.project(app, ses.folder);
            return f.isDirectory() ? f : null;
        } catch (java.io.IOException e) {
            return null;
        }
    }

    /**
     * An incognito chat's own folder, which it leaves while incognito forks of it still work there: the first of them
     * owns it from now on (Backup leaves it out by that, and it goes with that chat). Not when a chat that isn't
     * incognito works there too: then it is that one's work as well, and stays. A chat never gains a folder it didn't
     * have from its own or from one of these.
     */
    private void handFolder(Sessions.Session s, String rel) {
        Sessions.Session heir = null;
        for (Sessions.Session o : sessions.all) {
            if (o == s || o.parent.equals(s.id) || o.editCopy || deletingGroup.contains(o)) continue;
            if (!o.folder.equals(rel) && !o.folder.startsWith(rel + "/")) continue;
            if (!o.incognito) return;
            if (heir == null && o.folder.equals(rel)) heir = o;
        }
        if (heir == null) return;
        heir.ownFolder = true; // (it works in it: its own folder now, gone with it)
        if (heir.madeFolder.isEmpty()) heir.madeFolder = rel; // (one it made itself before stays its own too)
        sessions.save(heir);
    }

    /** Does another chat work in this folder (or in one inside it)? */
    private boolean folderTaken(Sessions.Session ses, String rel) {
        for (Sessions.Session o : sessions.all) {
            if (o == ses || o.parent.equals(ses.id) || o.folder.isEmpty() || o.editCopy || deletingGroup.contains(o)) continue;
            if (o.folder.equals(rel) || o.folder.startsWith(rel + "/")) return true;
        }
        return false;
    }

    /**
     * An incognito chat's own folders, removed in Linux (links in them aren't followed out); confirmed to PrivateLeft
     * once all of them are gone.
     */
    private void removePrivateFolders(final String id, final List<String> folders) {
        new Thread(() -> {
            boolean ok = true;
            for (String rel : folders) {
                if (!FilePlaces.isOwnPath(rel)) continue;
                try {
                    String out = Linux.exec(app, "cd /root/.maya/work && rm -rf -- '" + rel.replace("'", "'\\''") + "'", 300);
                    if (!out.trim().endsWith("[exit 0]")) {
                        ok = false;
                        android.util.Log.w("Maya", "own folder not removed: " + out.trim());
                    }
                } catch (Exception e) {
                    ok = false;
                    android.util.Log.w("Maya", "own folder not removed: " + e.getMessage());
                }
            }
            if (ok) PrivateLeft.done(app, id, "folders");
        }, "private-folders").start();
    }

    /** An incognito chat's attachments, unless another chat (a fork's) has them too. */
    private void dropAttachments(Sessions.Session s) {
        java.util.Set<String> mine = new java.util.HashSet<>();
        for (Sessions.Msg m : new ArrayList<>(s.messages)) mine.addAll(m.files);
        if (mine.isEmpty()) return;
        for (Sessions.Session o : sessions.all) {
            if (o == s || deletingGroup.contains(o)) continue; // (its team's leader copies members' files: same group)
            for (Sessions.Msg m : new ArrayList<>(o.messages)) mine.removeAll(m.files);
        }
        java.io.File dir = Attachments.dir(app);
        for (String id : mine) {
            if (id.contains("/") || id.contains("..")) continue;
            //noinspection ResultOfMethodCallIgnored
            new java.io.File(dir, id).delete();
        }
    }

    /** The chat moves out of its own folder: an empty one isn't left behind. */
    private void leaveOwn(Sessions.Session ses) {
        java.io.File own = ownFolderOf(ses);
        if (own != null) dropEmpty(own);
    }

    /** Removes a folder that holds no file (empty folders in it go along: a team's, say); true when it is gone. */
    static boolean dropEmpty(java.io.File dir) {
        java.io.File[] kids = dir.listFiles();
        if (kids == null) return false;
        for (java.io.File k : kids) {
            // (a link is a file here, wherever it points: it isn't followed)
            if (java.nio.file.Files.isSymbolicLink(k.toPath()) || !k.isDirectory() || !dropEmpty(k)) return false;
        }
        return dir.delete();
    }

    /**
     * A folder of the workspace was renamed on the Files screen: the chats whose project it was, or was in, follow it
     * (not a working one: its agent is in the folder under its old name, and makes it again).
     */
    void folderRenamed(String from, String to) {
        for (Sessions.Session s : new ArrayList<>(sessions.all)) {
            if (s.madeFolder.equals(from) || s.madeFolder.startsWith(from + "/")) { // (where "its own folder" leads back to)
                String made = to + s.madeFolder.substring(from.length());
                s.madeFolder = FilePlaces.isOwnPath(made) ? made : "";
                sessions.save(s);
            }
            if (s.running || (!s.folder.equals(from) && !s.folder.startsWith(from + "/"))) continue;
            s.folder = to + s.folder.substring(from.length());
            s.ownFolder = s.ownFolder && FilePlaces.isOwnPath(s.folder); // (moved out of chats/: a plain project now)
            if (!s.messages.isEmpty()) s.reseed = true;
            sessions.save(s);
        }
        changed();
    }

    void setKeepFiles(Sessions.Session ses, boolean on) {
        ses.keepFiles = on;
        sessions.save(ses);
        changed();
    }

    /**
     * Add or take away an app from a chat's "Allowed without asking" (until its run ends, see Guard.runRule; with a
     * schedule, kept for its scheduled runs).
     */
    void setAllowed(Sessions.Session ses, String pkg, boolean on) {
        if (on) ses.allowed.add(pkg);
        else ses.allowed.remove(pkg);
        if (ses.schedule != null) sessions.save(ses);
        changed();
    }

    /**
     * The calling chat's approvals choice (any thread, see Session.approvals): "", "routine" or "strict". Always ""
     * for a session outside Maya's chats and for a sub-agent, which only looks things up.
     */
    String approvalsFor(String chat) {
        Sessions.Session s = byId(chat);
        if (s != null && !s.parent.isEmpty()) { // a working member or sub-agent: its chat's "Always ask" holds for it too
            Sessions.Session p = s.works ? byId(s.parent) : null;
            return p != null && "strict".equals(p.approvals) ? "strict" : "";
        }
        return s != null ? s.approvals : "";
    }

    /** The chat with this id, for a tool's thread (a copy of the list: it changes on the main thread); or null. */
    private Sessions.Session byId(String chat) {
        if (chat == null) return null;
        for (Sessions.Session s : new ArrayList<>(sessions.all)) if (s.id.equals(chat)) return s;
        return null;
    }

    void noteRealPhoneUse(String chat) {
        Sessions.Session s = byId(chat);
        if (runLive(s, chat, McpServer.CALLER_RUN.get())) s.realPhoneAt = SystemClock.elapsedRealtime();
    }

    /** The calling chat's agent acted in this app (any thread): kept with the chat (see Session.apps), saved when new. */
    void appUsed(String chat, String pkg) {
        final Sessions.Session s = byId(chat);
        if (s == null || pkg == null || !s.apps.add(pkg)) return;
        main.post(() -> {
            if (sessions.all.contains(s)) sessions.save(s);
        });
    }

    /** The line under a chat's header applies to it: not a sub-agent's chat, nor a notification rule's. */
    boolean approvalsEditable(Sessions.Session ses) {
        return ses != null && ses.parent.isEmpty() && !Triggers.ruleChat(app, ses.id);
    }

    void setApprovals(Sessions.Session ses, String choice) {
        // what the old choice approved and the agent hasn't used yet doesn't carry over into the new one
        if (!choice.equals(ses.approvals)) Guard.forget(ses.id);
        ses.approvals = choice;
        sessions.save(ses);
        changed();
    }

    /** The calling chat's "Allowed without asking" apps (any thread); empty for a session outside Maya's chats. */
    java.util.Set<String> allowedFor(String chat) {
        Sessions.Session s = byId(chat);
        if (s == null) return java.util.Collections.emptySet();
        synchronized (s.allowed) {
            return new java.util.HashSet<>(s.allowed);
        }
    }

    /**
     * Whether the agent behind a phone tool call has Linux tools (any thread): its chat's own, or for the user's own
     * sessions outside Maya's chats (no chat), the Settings default.
     */
    boolean devFor(String chat) {
        if (chat == null) return Prefs.devMode(app);
        for (Sessions.Session s : new ArrayList<>(sessions.all)) if (s.id.equals(chat)) return s.dev;
        return false;
    }

    /** Stop every chat that is working (the bubble's stop button). */
    void stopAll() {
        for (Sessions.Session s : new java.util.ArrayList<>(sessions.all)) {
            s.shopBrowserOnceSite = null;
            s.shopLookUpRun = false;
            SearchWatch sw = s.search;
            if (sw != null) sw.clearFailedShops();
            if (!s.running) continue;
            if (!s.member.isEmpty()) { // (its team's leader doesn't carry on by itself after it: until the user writes)
                Sessions.Session lead = sessions.find(s.parent);
                if (lead != null) lead.carriedOn = Team.MAX_CARRY_ON;
            }
            stop(s);
        }
    }

    /**
     * The user skips an agent that is slow to answer in a chat set to Auto: its run stops and the message goes on to
     * the next route with the steps done so far, as when the agent is overloaded (the route isn't marked: it's tried
     * again for the next message).
     */
    void skip(Sessions.Session ses) {
        if (!ses.running || !ses.autoRun || ses.team != null) return;
        ses.autoSkip = true;
        CodexLive.stopSpeech(); // (the person's Skip)
        stop(ses);
    }

    /** A stop by the person silences speech where it is tapped. */
    void stop(Sessions.Session ses) {
        Guard.screenTaken();
        if (ses.returnToChat != null) ses.returnToChat.ownerStopped = true;
        SearchWatch sw = ses.search;
        if (sw != null) sw.userStopped(); // (no answer turn after the person's Stop)
        stopRun(ses);
    }

    void stopAtLimit(Sessions.Session ses) {
        Guard.screenTaken();
        if (ses.search != null) ses.search.userStopped();
        stopRun(ses);
    }

    private void stopRun(Sessions.Session ses) {
        ses.shopBrowserOnceSite = null;
        ses.shopLookUpRun = false;
        synchronized (ses.jobQueue) { // Stop always pauses the waiting list, even if a run just ended
            if (JobWait.hasActive(ses.jobQueue)) ses.jobQueuePaused = true;
        }
        sessions.save(ses);
        if (ses.parent.isEmpty()) { // a stopped task's helpers stop with it, and its team's members
            Helpers.stop(this, ses.id);
            Team.stop(this, ses.id);
            // (and its leader doesn't carry on by itself, also when it wasn't working: until the user writes again)
            if (ses.team != null) ses.carriedOn = Team.MAX_CARRY_ON;
        }
        if (sendGate.stop(ses.id)) {
            FreeModels.cancelPendingCheck(ses.id);
            if (!ses.running) listJobEnded(ses, false); // (a list item stopped before it could start)
            return;
        }
        if (!ses.running) return;
        MayaService svc = MayaService.get();
        if (svc != null) svc.stopPaused();
        try {
            Helper.run(app, "stop", ses.id, McpServer.stopTag(ses.id)); // (working run and a grant that is only pending)
            if (Relay.stop(ses.id) && !ses.autoSkip) {
                rememberEndedRun(ses, "The user pressed Stop while waiting for a slow AI service.");
            }
            // set now: the run's own maya_done can arrive before maya_stopped, and must not send the notes
            ses.outcome = "stopped";
            ses.gaveUp = null; // (the user's Stop, also when Maya was stopping it already: see giveUp)
            ses.status = app.getString(R.string.hub_stopping);
            // a run that can no longer speak (see maya-run's end_run) never says it has ended: the stop that killed
            // it is its end, and the chat doesn't stay on "Stopping" (issue #53)
            final int id = ses.runId;
            main.postDelayed(() -> {
                if (!ses.running || ses.runId != id) return;
                ses.running = false;
                ses.status = "";
                if (!sessions.all.contains(ses)) return; // deleted meanwhile: a line would bring the chat back
                // (stopped: Auto's try lets its held errors go; after Skip it hands the message on, the notes with it)
                boolean handed = autoEnd(ses);
                runEnded(ses, handed);
                jobEnded(ses, handed);
                if (!ses.member.isEmpty()) Team.reported(this, ses); // (its team's leader isn't waiting for it any more)
                changed();
            }, STOP_GIVE_UP_MS);
        } catch (Exception e) {
            add(ses, Bubble.Kind.ERROR, e.getMessage());
        }
        changed();
    }

    void note(Sessions.Session ses, Bubble.Kind kind, String text) {
        add(ses, kind, text);
        changed();
    }

    /** Called for any phone-tool use; keeps running chats from timing out. */
    void onToolActivity() {
        for (Sessions.Session s : sessions.all) if (s.running) s.lastEventAt = SystemClock.elapsedRealtime();
    }

    /** The latest OpenCode chat on a model on this phone (lite): what the warm-up copies its model and settings from. */
    Sessions.Session warmTemplate() {
        Sessions.Session any = null; // (one on Qwen4 first: its effort is the first line of the prompt the warm-up reads)
        synchronized (sessions) {
            for (Sessions.Session s : sessions.all) {
                if (!Lite.on(s)) continue;
                String ref = Models.effective(s);
                Providers.P p = Providers.of(ref);
                if (p == null || !OnPhone.ID.equals(p.id)) continue;
                if (MayaEngine.ID.equals(Providers.model(ref))) return s;
                if (any == null) any = s;
            }
        }
        return any;
    }

    void onEvent(JSONObject ev) {
        Sessions.Session ses = sessions.find(ev.optString("maya_session", null));
        if (ses == null) return; // unknown chat (deleted, or started outside Maya)
        String type = ev.optString("type");
        if (RunToken.dropStoppedEvent(ses.outcome, type)) return;
        long before = ses.streamAt; // (its thinking began after the event before, or the message that started the run)
        ses.lastEventAt = SystemClock.elapsedRealtime();
        ses.streamAt = ses.lastEventAt;
        if (!ses.running && (("system".equals(type) && !"model".equals(ev.optString("subtype"))) || "assistant".equals(type))) {
            startRun(ses);
            before = ses.streamAt;
        }
        // thinking of the chat's own agent only: a Claude Code sub-agent's (parent_tool_use_id) would mix into it
        final boolean own = ev.isNull("parent_tool_use_id");
        switch (type) {
            case "stream_event": { // a piece of a thinking block as it comes (see maya-run): its step grows live
                JSONObject e = ev.optJSONObject("event"), d = e == null ? null : e.optJSONObject("delta");
                if (own && ses.running && d != null && "thinking_delta".equals(d.optString("type"))) think(ses, d.optString("thinking"), false, before);
                if (d != null && "text_delta".equals(d.optString("type"))) {
                    ses.textAt = ses.lastEventAt;
                    if (own && ses.running) liveReply(ses, d.optString("text"));
                }
                break;
            }
            case "system":
                if ("model".equals(ev.optString("subtype"))) { // Codex, after its turn (see maya-run)
                    String m = ev.optString("model", "");
                    if (!m.isEmpty() && !m.equals(ses.actualModel)) {
                        ses.actualModel = m;
                        sessions.save(ses);
                        changed();
                    }
                } else if ("status".equals(ev.optString("subtype"))) { // Claude Code: compacting the conversation
                    if ("compacting".equals(ev.optString("status"))) ses.status = app.getString(R.string.hub_compacting);
                } else if ("compact_boundary".equals(ev.optString("subtype"))) {
                    JSONObject cm = ev.optJSONObject("compact_metadata");
                    if (cm != null && cm.optLong("post_tokens") > 0) {
                        ses.ctxUsed = cm.optLong("post_tokens");
                        add(ses, Bubble.Kind.STEP, app.getString(R.string.hub_compacted,
                                Models.tokens(cm.optLong("pre_tokens")), Models.tokens(ses.ctxUsed)));
                    }
                } else if ("init".equals(ev.optString("subtype"))) {
                    thinkingStatus(ses);
                    // the model really in use (Claude Code says it here), shown when the chat is on "Default"
                    String m = ev.optString("model", "");
                    if (!m.isEmpty() && !m.equals(ses.actualModel)) {
                        ses.actualModel = m;
                        sessions.save(ses);
                    }
                }
                break;
            case "assistant": {
                JSONObject msg = ev.optJSONObject("message");
                JSONObject u = msg == null ? null : msg.optJSONObject("usage");
                // Claude Code: what this request sent and got is how full the context is now (not a subagent's)
                if (u != null && ev.isNull("parent_tool_use_id")) {
                    long used = u.optLong("input_tokens") + u.optLong("cache_creation_input_tokens")
                            + u.optLong("cache_read_input_tokens") + u.optLong("output_tokens");
                    if (used > 0) ses.ctxUsed = used;
                }
                JSONArray content = msg == null ? null : msg.optJSONArray("content");
                if (content == null) break;
                for (int i = 0; i < content.length(); i++) {
                    JSONObject c = content.optJSONObject(i);
                    if (c == null) continue;
                    if ("thinking".equals(c.optString("type"))) { // whole (one kept to itself comes empty: nothing)
                        if (own) think(ses, c.optString("thinking"), true, before);
                    } else if ("text".equals(c.optString("type"))) {
                        // its own words or step after its thinking: that thinking is over (Maya's own lines and the
                        // user's notes don't end it: a block still coming would be split in two)
                        if (own) {
                            foldThought(ses);
                            if (!c.optString("text").trim().isEmpty()) ownStepsOver(ses); // (it speaks: it has had their results)
                        }
                        String t = c.optString("text").trim();
                        if (t.contains(QUIET)) { // the agent's "no news": show its one short line (or the fallback)
                            ses.quietSaid = true;
                            t = QuietCheck.shown(t, ses.oneTimeCheck);
                        }
                        if (!t.isEmpty()) {
                            dropLiveReply(ses);
                            if (!commandRuns(ses)) ses.cmd = null; // it speaks again: the command it ran before is behind it
                            String saved = add(ses, Bubble.Kind.MAYA, t, replyFiles(ses, t));
                            if (!saved.isEmpty()) {
                                if (ses.autoRun) ses.runLog.add("Said: " + saved);
                                ses.lastReply = saved;
                                ses.gotText = true;
                                if (ses.running) ses.status = ""; // (an answer replaced the short starting line)
                                SearchWatch sw = ses.search;
                                String spoken = sw != null ? sw.spokenShopAnswer(saved) : saved;
                                CodexLive.agentSaid(ses, spoken); // a live voice call in this chat tells the user
                            }
                        }
                    } else if ("tool_use".equals(c.optString("type"))) {
                        if (own) foldThought(ses);
                        // a step that isn't the phone's (a Linux command, a file edit): the screen is the user's again
                        String tn = c.optString("name");
                        ses.phoneStep = tn.startsWith(TOOL_PREFIX);
                        if (tn.startsWith(TOOL_PREFIX)) ses.phoneToolAt = SystemClock.elapsedRealtime();
                        else if (!BOOKKEEPING.contains(tn)) ses.otherToolAt = SystemClock.elapsedRealtime();
                        ses.reseed = false; // its agent got the conversation and is at work on it
                        String step = describeTool(c.optString("name"), c.optJSONObject("input"));
                        // (every agent's shell step comes here as Bash: see maya-run's stream_<agent>)
                        JSONObject tin = c.optJSONObject("input");
                        noteSearchTool(ses, tn, tin, c.optString("id"));
                        if ("Bash".equals(tn) && tin != null && !tin.optString("command").trim().isEmpty()) {
                            ses.cmd = tin.optString("command");
                            ses.cmdAt = SystemClock.elapsedRealtime();
                        } else if (step != null && !commandRuns(ses)) {
                            ses.cmd = null;
                        }
                        String full = step == null ? null : describeTool(c.optString("name"), c.optJSONObject("input"), true);
                        // Finding 4: record EVERY tool call for OpenCode BEFORE display deduplication or BOOKKEEPING skip
                        // (team, team_change, sub-agents, unknown tools).
                        if ("opencode".equals(ses.backend)) {
                            FreeModels.recordToolCall(ses.id, tn, full != null ? full : tn);
                        }
                        boolean teamStep = tn.equals(TOOL_PREFIX + "team") || tn.equals(TOOL_PREFIX + "team_change");
                        if (full != null && teamStep && ses.stepsShown.remove(full)) {
                            // (Maya showed it when the call came in: not twice)
                            for (Work w : ses.open) if (w.id.isEmpty() && tn.endsWith(w.tool)) w.id = c.optString("id");
                        } else if (step != null) {
                            if (teamStep) ses.stepsReported.add(full); // (its call comes in after: not shown again then)
                            if (!BOOKKEEPING.contains(tn)) { // a step of the task, for Auto's hand-over (issue #32)
                                ses.runSteps++;
                                if (ses.autoRun) ses.runLog.add("Step: " + full);
                            }
                            Work w = Work.of(tn, tin, c.optString("id"));
                            Work shown = typed(ses, w, full);
                            if (shown != null) w = shown;
                            else addStep(ses, full, w);
                            if (tn.startsWith(TOOL_PREFIX)) {
                                failedBefore(ses, full); // (it failed before it was reported)
                                if (w != null && !w.met) seenBefore(ses, w);
                            }
                            ses.status = w == null ? step : w.now;
                            String n = c.optString("name");
                            if (n.equals(TOOL_PREFIX + "confirm") || n.equals(TOOL_PREFIX + "ask")) CodexLive.agentWaiting(ses, step, c.optJSONObject("input"));
                        }
                    }
                }
                break;
            }
            case "user": { // Claude Code: what its steps came to
                JSONObject msg = ev.optJSONObject("message");
                JSONArray content = msg == null ? null : msg.optJSONArray("content");
                JSONObject more = ev.optJSONObject("tool_use_result");
                // (a sub-agent's: its results say nothing of the agent's own message, whose step may still be written)
                boolean sub = !ev.isNull("parent_tool_use_id") && !ev.optString("parent_tool_use_id").isEmpty();
                for (int i = 0; content != null && i < content.length(); i++) {
                    JSONObject c = content.optJSONObject(i);
                    if (c == null || !"tool_result".equals(c.optString("type"))) continue;
                    if (!sub) dropDrafts(ses, c.optString("tool_use_id"));
                    result(ses, c.optString("tool_use_id"), said(c.opt("content")), c.optBoolean("is_error"), -1,
                            more == null ? "" : Work.patch(more.optJSONArray("structuredPatch")), false);
                }
                break;
            }
            case "maya_typing": // a file or a command as the model writes it (see maya-run's typed)
                if (ses.running) typing(ses, ev.optString("id"), ev.optString("name"), ev.optString("json"));
                break;
            case "maya_result": // the other agents' (see maya-run's WORK)
                if (!ev.optBoolean("live") && !ev.optString("id").isEmpty()) dropDrafts(ses, ev.optString("id"));
                result(ses, ev.optString("id"), ev.optBoolean("background") ? app.getString(R.string.work_background) : ev.optString("text"),
                        ev.optBoolean("failed"), ev.optLong("ms", -1),
                        ev.optString("diff"), ev.optBoolean("live"));
                break;
            case "result": {
                foldThought(ses); // (the run's end: its thinking is over, answer or not)
                // Claude Code: the context size it works with for the chat's model (its own idea of an unknown one)
                JSONObject mu = ev.optJSONObject("modelUsage");
                if (mu != null) {
                    JSONObject m = mu.optJSONObject(ses.actualModel);
                    if (m == null) { // otherwise the one that did most of the reading (a helper model reads little)
                        for (java.util.Iterator<String> it = mu.keys(); it.hasNext(); ) {
                            JSONObject o = mu.optJSONObject(it.next());
                            if (o != null && (m == null || read(o) > read(m))) m = o;
                        }
                    }
                    if (m != null && m.optLong("contextWindow") > 0) ses.ctxWindow = m.optLong("contextWindow");
                    sessions.save(ses);
                }
                boolean error = ev.optBoolean("is_error") || !"success".equals(ev.optString("subtype", "success"));
                String r = ev.optString("result", "").trim();
                SearchWatch sw = ses.search;
                if (error && sw != null && sw.halting()) break;
                if (error && ses.outcome == null) ses.outcome = "failed";
                if (error) {
                    if (Relay.failure(ses.id) != null) break;
                    String said;
                    if (r.isEmpty()) {
                        String ownText = app.getString(R.string.hub_agent_stopped, ses.brainName());
                        said = addOwnError(ses, ownText, ownText, true);
                    } else {
                        said = addRawError(ses, r, true); // raw engine error: plain sentence in chat and voice
                    }
                    if (said != null) CodexLive.agentSaid(ses, said);
                } else if (r.contains(QUIET)) {
                    ses.quietSaid = true;
                    r = QuietCheck.shown(r, ses.oneTimeCheck);
                    if (!ses.gotText && !r.isEmpty()) {
                        String saved = add(ses, Bubble.Kind.MAYA, r, replyFiles(ses, r));
                        if (!saved.isEmpty()) {
                            ses.lastReply = saved;
                            ses.gotText = true;
                        }
                    }
                } else if (!ses.gotText && !r.isEmpty()) {
                    dropLiveReply(ses);
                    String saved = add(ses, Bubble.Kind.MAYA, r, replyFiles(ses, r));
                    if (!saved.isEmpty()) {
                        ses.lastReply = saved;
                        String spoken = sw != null ? sw.spokenShopAnswer(saved) : saved;
                        CodexLive.agentSaid(ses, spoken);
                    }
                }
                break;
            }
            case "maya_pictures": { // Codex: pictures its image tool made, which the reply may not name
                // a reply this turn already showed a picture, often a copy saved in the project: not the same one twice
                boolean shown = false;
                for (int i = ses.messages.size() - 1; i >= 0 && !shown; i--) {
                    Sessions.Msg m = ses.messages.get(i);
                    if (m.kind == Bubble.Kind.USER || m.turn) break;
                    if (m.kind != Bubble.Kind.MAYA) continue;
                    for (String f : m.files) if (Attachments.isImage(f)) shown = true; // (a saved PDF's chip isn't one)
                }
                if (shown) break;
                JSONArray paths = ev.optJSONArray("paths");
                List<String> files = new ArrayList<>();
                for (int i = 0; paths != null && i < paths.length(); i++) {
                    String file = picture(paths.optString(i));
                    if (file != null) files.add(file);
                }
                if (!files.isEmpty()) add(ses, Bubble.Kind.MAYA, "", files);
                break;
            }
            case "maya_error": {
                // the helper's own word on a run whose agent said nothing: not after the run said why itself
                if ("stopped".equals(ses.outcome) || ev.optBoolean("quiet") && ses.outcome != null) break;
                SearchWatch sw = ses.search;
                if (sw != null && sw.halting()) break;
                if (ses.outcome == null) ses.outcome = "failed";
                if (Relay.failure(ses.id) != null) break;
                String text = ev.optString("text", app.getString(R.string.hub_something_wrong));
                String said;
                if (PlainError.isRawError("maya_error", true, ev.optBoolean("raw"))) {
                    said = addRawError(ses, text, true); // engine's raw words: plain sentence in chat and voice
                } else {
                    said = addOwnError(ses, text, text, true); // Maya's own sentence: shown word for word
                }
                if (said != null) CodexLive.agentSaid(ses, said);
                break;
            }
            case "maya_stopped":
                // (Maya stopped it: the agent had stopped answering, see giveUp; not when the user's Stop came too)
                if (ses.gaveUp != null && !"stopped".equals(ses.outcome)) {
                    String why = ses.gaveUp, err = lastError(ses);
                    String raw = why + (err.isEmpty() ? "" : "\n\n" + ses.brainName() + ": " + err);
                    addOwnError(ses, why, raw, true); // why alone in chat; engine's words in runErrors only
                    ses.outcome = "failed";
                    ses.gaveUp = null;
                    break;
                }
                ses.outcome = "stopped";
                break;
            case "rate_limit_event": { // Claude Code, Codex: how much of the plan's 5-hour and weekly limits is used
                String warning = Usage.onEvent(app, ses.backend, ev);
                if (warning != null) add(ses, Bubble.Kind.STEP, warning);
                break;
            }
            case "maya_context": // Codex, after its turn (see maya-run): how full the context is, and its size
                if (ev.optLong("used") > 0) ses.ctxUsed = ev.optLong("used");
                if (ev.optLong("window") > 0) ses.ctxWindow = ev.optLong("window");
                sessions.save(ses);
                break;
            case "maya_action": // Finding 4: opaque OpenCode tool (e.g. execute) kept as an action marker without UI clutter
                if ("opencode".equals(ses.backend)) {
                    String tool = ev.optString("tool", "execute");
                    FreeModels.recordToolCall(ses.id, tool, "Ran " + tool + " tool");
                }
                break;
            case "maya_step": // a line from the helper under the steps (Antigravity: a refused step)
                foldThought(ses);
                add(ses, Bubble.Kind.STEP, ev.optString("text"));
                break;
            case "maya_done":
                foldThought(ses);
                if (ses.running) {
                    ses.running = false;
                    ses.status = "";
                    if (ses.outcome == null && (ses.gaveUp != null || Relay.failure(ses.id) != null)) ses.outcome = "failed";
                    List<String> left0 = savedFiles.remove(ses.id); // saved, but no reply came to show them under
                    if (left0 != null && !left0.isEmpty()) add(ses, Bubble.Kind.MAYA, "", left0);
                    if (Relay.failure(ses.id) == null && answerTurn(ses)) break;
                    SearchWatch sw = ses.search;
                    if (Relay.failure(ses.id) == null && sw != null && sw.needsWrap()) {
                        wrapUpFinds(ses);
                        break;
                    }
                    if (ses.answerTurn && !ses.gotText && ses.outcome == null) { // the chat's usual "no answer" line
                        ses.outcome = "failed";
                        String none = app.getString(R.string.hub_agent_stopped, ses.brainName());
                        addOwnError(ses, none, none, true);
                    }
                    boolean handed = autoEnd(ses);
                    if (!handed && "failed".equals(ses.outcome) && "opencode".equals(ses.backend) && Relay.failure(ses.id) == null) {
                        handed = handleFreeFailure(ses);
                    }
                    runEnded(ses, handed);
                    if (!ses.member.isEmpty()) Team.reported(this, ses); // a team's member: its answer, in the team's chat
                    if (!ses.lastReply.isEmpty()) {
                        Prefs.setHadReply(app);
                        if (ses.parent.isEmpty()) flash(ses, ses.lastReply);
                    }
                    jobEnded(ses, handed);
                }
                break;
            default:
                break;
        }
        changed();
    }

    // ---------------------------------------------------------------- state

    int runningCount() {
        return sessions.runningCount();
    }

    /**
     * One meaning of busy (E2 review-final finding 1): a chat is busy while its agent runs, or while a free-AI
     * check is going on for a send that waits. Everything that owns a job, and everything that must not happen
     * while a send is waiting, asks this and not {@code ses.running}.
     */
    boolean busy(Sessions.Session ses) {
        return ses != null && FreeModels.Busy.isBusy(ses.running, sendGate.isChecking(ses.id));
    }

    /** True while a free-AI check is going on for a send of this chat that waits. */
    boolean checking(Sessions.Session ses) {
        return ses != null && sendGate.isChecking(ses.id);
    }

    /**
     * What the owner of a job of this kind in this chat hears now: still going (its run, or a check for a send that
     * waits), really over, or never begun because its check failed or its send was refused. Never "done" for that.
     */
    FreeModels.Busy.End jobEnd(Sessions.Session ses, FreeModels.SendGate.SenderKind kind) {
        if (ses == null) return FreeModels.Busy.End.OVER;
        return FreeModels.Busy.end(busy(ses), hasGateFailure(ses.id, kind));
    }

    /** The one step from a check to running, or to failed: nothing is told to anyone while it is under way. */
    private final FreeModels.Busy.Step gateStep = new FreeModels.Busy.Step();

    /** Why a waiting send of this chat that was not the person's own could not go; its owner reports it as failed. */
    private final java.util.Map<String, String> gateFailures = new java.util.HashMap<>();

    private static String gateFailureKey(String chatId, FreeModels.SendGate.SenderKind kind) {
        return chatId + "|" + kind;
    }

    /** True when a send of this kind in this chat failed before it began. */
    boolean hasGateFailure(String chatId, FreeModels.SendGate.SenderKind kind) {
        return chatId != null && kind != null && gateFailures.containsKey(gateFailureKey(chatId, kind));
    }

    /** Why it failed, taken once (its owner reports it as failed, never as done). */
    String takeGateFailure(String chatId, FreeModels.SendGate.SenderKind kind) {
        return chatId == null || kind == null ? null : gateFailures.remove(gateFailureKey(chatId, kind));
    }

    /** What this chat's owners are no longer waiting for (a new check, or the chat going). */
    private void clearGateFailures(String chatId) {
        if (chatId == null) return;
        for (java.util.Iterator<String> it = gateFailures.keySet().iterator(); it.hasNext(); ) {
            if (it.next().startsWith(chatId + "|")) it.remove();
        }
    }

    /**
     * For the smart reviewer, from the chat that's working (call on the main thread): {agent backend, the
     * user's latest request, the agent's latest note}, or null when no chat is running (an outside agent).
     */
    String[] reviewContext() {
        Sessions.Session latest = latestRunning();
        if (latest == null) return null;
        String request = "", note = "";
        for (int i = latest.messages.size() - 1; i >= 0; i--) {
            Sessions.Msg m = latest.messages.get(i);
            if (note.isEmpty() && (m.kind == Bubble.Kind.MAYA || m.kind == Bubble.Kind.STEP)) note = m.text;
            if (m.kind == Bubble.Kind.USER) {
                request = m.text;
                break;
            }
        }
        if (!latest.lastReply.isEmpty() && note.isEmpty()) note = latest.lastReply;
        return new String[]{latest.backend, request, note};
    }

    /**
     * Maya (SendRules): the user's own words for a chat's work now, its latest request and any notes added while it
     * works (up to three messages, oldest first), or null when the chat isn't known. Main thread.
     */
    String userWords(String chat) {
        Sessions.Session s = chat == null ? null : sessions.find(chat);
        if (s != null && !s.parent.isEmpty() && s.member.isEmpty()) { // a sub-agent works on its leader's request
            Sessions.Session p = sessions.find(s.parent);
            if (p != null) s = p;
        }
        if (s == null) return null;
        java.util.LinkedList<String> words = new java.util.LinkedList<>();
        for (int i = s.messages.size() - 1; i >= 0 && words.size() < 3; i--) {
            Sessions.Msg m = s.messages.get(i);
            if (m.kind == Bubble.Kind.USER) words.addFirst(m.text);
            else if (m.kind == Bubble.Kind.MAYA && !words.isEmpty()) break; // an answer before: an earlier task
        }
        return words.isEmpty() ? null : android.text.TextUtils.join(SendRules.NEXT_MESSAGE, words);
    }

    /**
     * The owner's latest message in the calling chat (a sub-agent uses its leader's). For a tool thread: judged
     * anew on each request, so "ok, buy it" after a look-up is not still a look-up.
     */
    String currentRequest() {
        String chat = McpServer.CALLER_CHAT.get();
        Sessions.Session s = byId(chat);
        if (s != null && !s.parent.isEmpty() && s.member.isEmpty()) {
            Sessions.Session p = byId(s.parent);
            if (p != null) s = p;
        }
        if (s == null) return "";
        String prompt = lastUserPrompt(s);
        String notes;
        synchronized (s.notes) {
            notes = s.notes.isEmpty() ? "" : android.text.TextUtils.join("\n", s.notes);
        }
        return SearchWatch.withNotes(prompt, notes);
    }

    /** True when the calling chat's active run was started from a shop-choice button (marks it a look-up by kind). */
    boolean currentShopLookUp() {
        String chat = McpServer.CALLER_CHAT.get();
        Sessions.Session s = byId(chat);
        if (s != null && !s.parent.isEmpty() && s.member.isEmpty()) {
            Sessions.Session p = byId(s.parent);
            if (p != null) s = p;
        }
        SearchWatch w = s == null ? null : s.search;
        return w != null && w.shopLookUpKind();
    }

    /**
     * {the words of this task the user wrote themselves, which of theirs was the last}: none that the agent scheduled
     * for itself or that came with someone else's message. Nulls when there is no such chat.
     */
    String[] ownWords(String chat) {
        return ownWords(chat == null ? null : sessions.find(chat));
    }

    /**
     * As above, for this chat. While a job of its saved list runs, its words are only that item's and the answers given
     * on question cards during it (see JobWait): never an earlier job's, also when that one ended without an answer.
     */
    static String[] ownWords(Sessions.Session s) {
        if (s == null) return new String[]{null, null};
        java.util.LinkedList<String> words = new java.util.LinkedList<>();
        boolean earlier = false;
        int count = 0;
        long last = 0;
        for (int i = s.messages.size() - 1; i >= 0; i--) {
            Sessions.Msg m = s.messages.get(i);
            if (m.kind == Bubble.Kind.MAYA && !words.isEmpty()) earlier = true;
            if (m.kind != Bubble.Kind.USER || m.rule || m.text == null) continue;
            if (m.scheduled && (s.schedule == null || s.schedule.text == null || !m.text.trim().equals(s.schedule.text.trim()))) continue;
            if (count++ == 0) last = m.madeAt;
            if (!earlier && words.size() < 3) words.addFirst(m.text);
        }
        String item;
        synchronized (s.jobQueue) {
            item = JobWait.ownWords(s.jobQueue);
        }
        String own = item != null ? item : words.isEmpty() ? null : String.join("\n", words);
        return new String[]{own, count + ":" + last};
    }

    /** Whether this chat uses the saved waiting list (never for helpers, team members, rule runs or scheduled runs). */
    private boolean canJobQueue(Sessions.Session ses) {
        return ses != null && ses.parent.isEmpty() && ses.member.isEmpty()
                && !ses.scheduledRun && !ruleRuns.contains(ses.id);
    }

    /**
     * Something the user says while the chat works (typed or dictated): clear changes go to the running job as today;
     * clear new requests and unclear ones go to the saved per-chat waiting list (written to disk before shown).
     */
    String addNote(Sessions.Session ses, String text) {
        text = text == null ? "" : text.trim();
        if (text.isEmpty()) {
            lastNotePlace = JobWait.NotePlace.KEPT;
            return null;
        }
        if (sessions.find(ses.id) != ses) {
            lastNotePlace = JobWait.NotePlace.KEPT;
            return null; // (deleted meanwhile: a message would bring it back)
        }
        if (!ses.running) {
            String err = send(ses, text, null);
            lastNotePlace = err == null ? JobWait.NotePlace.SENT : JobWait.NotePlace.KEPT;
            // (refused, its agent being updated say: the words wait in the chat's message box, kept as its draft)
            if (err != null) {
                ChatActivity.keepUnsent(ses, text);
                changed();
            }
            return err;
        }
        boolean spoken = spokenNote != null || ses.spokenAsk;
        boolean list = canJobQueue(ses);
        boolean approval = approvalOpen(ses);
        JobWait.Route route = JobWait.route(text, questionOpen(ses), approval, list);
        switch (route) {
            case IGNORE: // one- or two-word background chatter while the job runs: never a job or a change
                lastNotePlace = JobWait.NotePlace.IGNORED;
                return null;
            case QUESTION: // the agent's question waits: the words are its answer, never a request for the list
                boolean answered = answerQuestion(ses, text, spoken);
                lastNotePlace = JobWait.notePlace(route, text, approval, answered);
                if (!answered) {
                    ChatActivity.keepUnsent(ses, text); // (the card went meanwhile: the words wait in the box)
                    changed();
                }
                return null;
            case KEEP: // "yes", "no", "stop" while an approval card waits: an answer to it (a tap), never a request
                lastNotePlace = JobWait.notePlace(route, text, approval, false);
                ChatActivity.keepUnsent(ses, text);
                changed();
                return null;
            case LIST:
                lastNotePlace = JobWait.notePlace(route, text, approval, false);
                enqueueJobWait(ses, text, spoken, JobWait.kindFor(text, approval));
                return null;
            default:
                if (JobWait.cardCorrection(text, approval)) {
                    boolean changedCard = answerApprovalChange(ses, text, spoken);
                    lastNotePlace = changedCard ? JobWait.NotePlace.CARD_CHANGED : JobWait.NotePlace.KEPT;
                    if (!changedCard) ChatActivity.keepUnsent(ses, text);
                    changed();
                    return null;
                }
                lastNotePlace = JobWait.notePlace(route, text, approval, false);
                return addChangeNote(ses, text);
        }
    }

    /** A correction while an approval/answer card waits closes that card with CHANGES (never leaves it open). */
    private static boolean answerApprovalChange(Sessions.Session ses, String text, boolean spoken) {
        MayaService svc = MayaService.get();
        Bubble b = svc == null ? null : svc.bubble();
        String card = b == null || b.pendingChat() != ses ? null : b.pendingCardId();
        if (card == null) return false;
        return spoken ? b.changeFromLive(card, text) : b.changeFromApp(card, text);
    }

    /** An approval card (not a question) of this chat is open now. Main thread. */
    static boolean approvalOpen(Sessions.Session ses) {
        MayaService svc = MayaService.get();
        Bubble b = svc == null ? null : svc.bubble();
        return b != null && ses != null && b.pendingChat() == ses && b.pendingCardId() != null && !questionOpen(ses);
    }

    /** The agent's question card of this chat is open now (an approval card is no question). Main thread. */
    static boolean questionOpen(Sessions.Session ses) {
        MayaService svc = MayaService.get();
        Bubble b = svc == null ? null : svc.bubble();
        return b != null && ses != null && b.pendingChat() == ses && b.pendingCardId() != null
                && LiveHold.question(b.pendingAction(), b.pendingOptions());
    }

    /** Typed or spoken words answer the open question of this chat. */
    private static boolean answerQuestion(Sessions.Session ses, String text, boolean spoken) {
        MayaService svc = MayaService.get();
        Bubble b = svc == null ? null : svc.bubble();
        String card = b == null || b.pendingChat() != ses ? null : b.pendingCardId();
        if (card == null) return false;
        return b.answerQuestionWords(card, text, spoken ? CardAnswer.Origin.SPOKEN : CardAnswer.Origin.TYPED);
    }

    /** Earlier words that didn't fit a question go to the job as a note, outside the card-answer path. */
    void liveJobNote(Sessions.Session ses, String text, boolean mayStart) {
        if (sessions.find(ses.id) != ses) return;
        if (approvalOpen(ses)) {
            if (JobWait.cardCorrection(text, true) && answerApprovalChange(ses, text, true)) return;
            ChatActivity.keepUnsent(ses, text);
            changed();
            return;
        }
        if (ses.running && !questionOpen(ses) && JobWait.isScrap(text)) return; // background scraps are ignored
        if (ses.running && canJobQueue(ses) && !questionOpen(ses)) {
            enqueueSpokenDuringJob(ses, text); // (a change to this job, or a new one for the waiting list)
        } else if (ses.running) {
            String prev = spokenNote;
            spokenNote = SPOKEN_ROOM;
            try {
                addChangeNote(ses, text);
            } finally {
                spokenNote = prev;
            }
        } else if (!mayStart || MayaService.cardWaiting(ses.id) || sendSpokenByVoice(ses, text) != null) {
            ChatActivity.keepUnsent(ses, text);
            changed();
        }
    }

    private final java.util.Map<Sessions.Session, Runnable> questionReplacements = new java.util.HashMap<>();

    /** Stop this job only for an explicit replacement. Start it once the old run actually ends. */
    void replaceQuestionJob(Sessions.Session ses, String text, boolean spoken) {
        Runnable next = () -> {
            if (sessions.find(ses.id) != ses) return;
            String error = MayaService.cardWaiting(ses.id) ? "" : spoken ? sendSpokenByVoice(ses, text)
                    : sendFromUser(ses, text, null, null, null);
            if (error != null) {
                ChatActivity.keepUnsent(ses, text);
                changed();
            }
        };
        if (ses.running) {
            questionReplacements.put(ses, next);
            stop(ses);
        } else {
            main.post(next);
        }
    }

    /** Spoken words during a live voice job that were not an answer to a card: routed through the saved waiting list. */
    void enqueueSpokenDuringJob(Sessions.Session ses, String text) {
        if (ses == null || sessions.find(ses.id) != ses) return;
        text = text == null ? "" : text.trim();
        if (text.isEmpty()) return;
        if (!ses.running || !canJobQueue(ses)) {
            ChatActivity.keepUnsent(ses, text);
            changed();
            return;
        }
        boolean approval = approvalOpen(ses);
        switch (JobWait.route(text, questionOpen(ses), approval, true)) {
            case IGNORE: // (a one- or two-word background scrap: ignored)
                return;
            case QUESTION: // (live voice found these words began before the question: no answer, and no request)
            case KEEP: // (a plain "yes" or "no" while an approval card waits: never a request)
                ChatActivity.keepUnsent(ses, text);
                changed();
                return;
            case CHANGE: {
                String prev = spokenNote;
                spokenNote = SPOKEN_ROOM;
                try {
                    addChangeNote(ses, text);
                } finally {
                    spokenNote = prev;
                }
                return;
            }
            default:
                enqueueJobWait(ses, text, true, JobWait.kindFor(text, approval));
        }
    }

    private void enqueueJobWait(Sessions.Session ses, String text, boolean spoken, JobWait.Kind kind) {
        final JobWait.Item item;
        synchronized (ses.jobQueue) {
            item = JobWait.add(ses.jobQueue, text, System.currentTimeMillis(), spoken, kind);
            if (item != null) item.persisted = ses.incognito; // non-incognito items are shown only after disk write confirms
        }
        if (item == null) { // (nothing of the owner's own once Maya's added lines are cut: kept whole, in the box)
            ChatActivity.keepUnsent(ses, text);
            changed();
            return;
        }
        if (ses.incognito) {
            changed();
            if (item.state == JobWait.State.UNCLEAR && item.spoken) speakUnclearPrompt(ses);
            return;
        }
        sessions.saveThen(ses, ok -> main.post(() -> {
            if (sessions.find(ses.id) != ses) return;
            if (ok) {
                synchronized (ses.jobQueue) {
                    item.persisted = true;
                }
                changed();
                if (item.state == JobWait.State.UNCLEAR && item.spoken) speakUnclearPrompt(ses);
            } else {
                synchronized (ses.jobQueue) {
                    ses.jobQueue.remove(item);
                }
                ChatActivity.keepUnsent(ses, item.text);
                add(ses, Bubble.Kind.ERROR, app.getString(R.string.maya_queue_save_failed));
                changed();
            }
        }));
    }

    private void speakUnclearPrompt(Sessions.Session ses) {
        String prompt = app.getString(R.string.maya_queue_spoken_ask);
        if (CodexLive.session() == ses) CodexLive.sayShort(ses, prompt);
        else Voice.speak(app, prompt);
    }

    /** Passes a clear change directly to the currently running job (adds USER bubble + noteLine). Main thread. */
    private String addChangeNote(Sessions.Session ses, String text) {
        ses.carriedOn = 0; // (the user's word, while it works: its leader may carry on by itself again)
        SearchWatch sw = ses.search;
        if (sw != null) sw.userSaid(text);
        // writing to the agent while paused in the browser's live view: the user is done there
        MayaService svc = MayaService.get();
        if (svc != null && svc.pausedForBrowser()) svc.resume();
        add(ses, Bubble.Kind.USER, text);
        Sessions.Msg note = ses.messages.get(ses.messages.size() - 1);
        synchronized (ses.jobQueue) { // (the owner's own request for a running list item's job: its own words too)
            JobWait.ownerChanged(ses.jobQueue, text);
        }
        synchronized (ses.notes) {
            ses.notes.add(spokenNote == null ? text : text + spokenNote);
            ses.noteMsgs.add(note);
        }
        add(ses, Bubble.Kind.STEP, noteLine(ses));
        note.noteLine = ses.messages.get(ses.messages.size() - 1);
        changed();
        return null;
    }

    /** Owner tapped "Change this job" on an UNCLEAR item. Returns a short notice if the job already ended. */
    String jobQueueChooseChange(Sessions.Session ses, String itemId) {
        if (ses == null || sessions.find(ses.id) != ses) return null;
        boolean stillRunning = ses.running && !"stopped".equals(ses.outcome);
        JobWait.Item it;
        synchronized (ses.jobQueue) {
            it = JobWait.chooseChange(ses.jobQueue, itemId, stillRunning);
        }
        if (it == null) return null;
        sessions.save(ses);
        if (it.state == JobWait.State.WAITING) { // (the tap crossed its job's end: as "Do it")
            changed();
            String err = ownerStartItem(ses, it.id);
            if (err != null) return err;
            return it.state == JobWait.State.WAITING ? app.getString(R.string.maya_queue_change_ended) : null;
        }
        addChangeNote(ses, it.text);
        return null;
    }

    /** Owner tapped "Do it after" on an UNCLEAR item. */
    void jobQueueChooseAfter(Sessions.Session ses, String itemId) {
        if (ses == null || sessions.find(ses.id) != ses) return;
        boolean shouldStart;
        synchronized (ses.jobQueue) {
            if (!JobWait.chooseAfter(ses.jobQueue, itemId)) return;
            shouldStart = !ses.running && !ses.jobQueuePaused && !"stopped".equals(ses.outcome);
        }
        sessions.save(ses);
        changed();
        if (shouldStart) scheduleNextQueuedJob(ses);
    }

    /** Owner tapped Remove on a waiting, unclear, or not-finished item. */
    void jobQueueRemove(Sessions.Session ses, String itemId) {
        if (ses == null || sessions.find(ses.id) != ses) return;
        synchronized (ses.jobQueue) {
            if (!JobWait.remove(ses.jobQueue, itemId)) return;
            if (!JobWait.hasActive(ses.jobQueue)) ses.jobQueuePaused = false;
        }
        sessions.save(ses);
        changed();
    }

    /** Owner tapped Continue: the first waiting item starts as its own job, whatever the last job's outcome. */
    String jobQueueContinue(Sessions.Session ses) {
        return ownerStartItem(ses, null);
    }

    /** Owner tapped "Do it" on an unclear item whose job ended: it starts now, or waits for the job running now. */
    String jobQueueDoIt(Sessions.Session ses, String itemId) {
        if (ses == null || sessions.find(ses.id) != ses) return null;
        synchronized (ses.jobQueue) {
            if (JobWait.chooseDoIt(ses.jobQueue, itemId) == null) return null;
        }
        sessions.save(ses);
        changed();
        return ownerStartItem(ses, itemId);
    }

    /**
     * The owner's tap starts a list item (itemId; null: the first waiting one, which is Continue and lifts the pause),
     * whatever the last job's outcome. Not while a job runs: it waits for that job's end then.
     */
    private String ownerStartItem(Sessions.Session ses, String itemId) {
        if (ses == null || sessions.find(ses.id) != ses || busy(ses)) return null;
        giveUpWait(ses); // (a wait for a free AI ends with the owner's tap, as with a message of theirs)
        JobWait.Item next;
        synchronized (ses.jobQueue) {
            next = JobWait.ownerStart(ses.jobQueue, itemId, ses.running);
            if (next != null && itemId == null) ses.jobQueuePaused = false;
        }
        return next == null ? null : launchItem(ses, next);
    }

    /**
     * The one place every end of a chat's job comes to (done, wrap-up, error, limit, Stop and its give-up): what the
     * user added that the agent never got is settled first, then the saved list (see JobWait's table). handed: Auto
     * handed the message to another AI or waits for one, which is not an end. Never during answerTurn. Main thread.
     */
    private void jobEnded(Sessions.Session ses, boolean handed) {
        settleNotes(ses, handed);
        if (!handed) listJobEnded(ses, ses.outcome == null);
        Runnable replacement = !handed ? questionReplacements.remove(ses) : null;
        if (replacement != null) main.post(replacement);
    }

    /** The saved list at a job's end (JobWait.jobEnded); normal: it finished, or its finds were wrapped up. */
    private void listJobEnded(Sessions.Session ses, boolean normal) {
        if (ses == null || sessions.find(ses.id) != ses) return;
        boolean shouldStart;
        synchronized (ses.jobQueue) {
            if (ses.jobQueue.isEmpty()) return; // (a chat without a list: nothing changes)
            ses.jobQueuePaused = JobWait.jobEnded(ses.jobQueue, ses.jobQueuePaused, normal);
            shouldStart = JobWait.startsByItself(ses.jobQueue, ses.jobQueuePaused, normal);
        }
        sessions.save(ses);
        changed();
        if (shouldStart) scheduleNextQueuedJob(ses);
    }

    private void scheduleNextQueuedJob(Sessions.Session ses) {
        main.post(() -> launchNextQueuedJob(ses));
    }

    /** After a normal end: the first waiting item starts by itself (never after Stop, nor while paused). */
    private String launchNextQueuedJob(Sessions.Session ses) {
        if (ses == null || sessions.find(ses.id) != ses) return null;
        if (ses.running || "stopped".equals(ses.outcome) || ses.jobQueuePaused) return null;
        JobWait.Item next;
        synchronized (ses.jobQueue) {
            next = JobWait.startNextWaiting(ses.jobQueue, ses.jobQueuePaused, "stopped".equals(ses.outcome), ses.running);
        }
        if (next == null) return null;
        Hush.keepReading(ses.id);
        boolean was = autoLaunch;
        autoLaunch = true;
        try {
            return launchItem(ses, next);
        } finally {
            autoLaunch = was;
        }
    }

    /** Sends a claimed (RUNNING) list item as the owner's message; when it can't start, it is not finished. */
    private String launchItem(Sessions.Session ses, JobWait.Item next) {
        // Mark RUNNING on disk BEFORE launching so a crash never repeats it automatically
        sessions.save(ses);
        String err = next.spoken ? sendSpokenItem(ses, next.text) : sendFromUser(ses, next.text, null, null, null);
        if (err != null) {
            synchronized (ses.jobQueue) {
                next.state = JobWait.State.NOT_FINISHED;
                ses.jobQueuePaused = true;
            }
            sessions.save(ses);
            changed();
            return err;
        }
        changed();
        return null;
    }

    /** A spoken list item starts as the owner's message, and its agent gets the "came through a microphone" note. */
    private String sendSpokenItem(Sessions.Session ses, String text) {
        if (!autoLaunch) CodexLive.stopSpeech();
        clearRetryOnNewMessage(ses);
        ses.spokenAsk = true; // (said, not typed; set before the send: the reply may come at once)
        boolean was = userSend;
        userSend = true;
        try {
            switchNow(ses, false);
            return sendWithKind(FreeModels.SendGate.SenderKind.USER, ses, text, null, text + SPOKEN_ROOM, false, false);
        } finally {
            userSend = was;
        }
    }

    /** Queues a note whose USER bubble was already displayed while waiting on SendGate. */
    private String addNoteQuietly(Sessions.Session ses, String text) {
        text = text == null ? "" : text.trim();
        if (text.isEmpty() || !ses.running) return null;
        ses.carriedOn = 0;
        SearchWatch sw = ses.search;
        if (sw != null) sw.userSaid(text);
        Sessions.Msg note = null;
        for (int i = ses.messages.size() - 1; i >= 0; i--) {
            if (ses.messages.get(i).kind == Bubble.Kind.USER) {
                note = ses.messages.get(i);
                break;
            }
        }
        synchronized (ses.notes) {
            ses.notes.add(spokenNote == null ? text : text + spokenNote);
            if (note != null) ses.noteMsgs.add(note);
        }
        add(ses, Bubble.Kind.STEP, noteLine(ses));
        if (note != null) note.noteLine = ses.messages.get(ses.messages.size() - 1);
        changed();
        return null;
    }

    /** The chat's line under a note added while it works ("Added while working: …"); the bubble says it too. */
    String noteLine(Sessions.Session ses) {
        return app.getString(R.string.hub_note_added, ses.brainName());
    }

    /** A message the user added while the agent works, which the agent hasn't had yet (see takeBack). Main thread. */
    boolean notePending(Sessions.Session ses, Sessions.Msg m) {
        if (m.noteLine == null || !ses.running) return false;
        synchronized (ses.notes) {
            return indexOf(ses.noteMsgs, m) >= 0;
        }
    }

    /** Where this very message is in the list (not one equal to it), or -1. */
    private static int indexOf(List<Sessions.Msg> l, Sessions.Msg m) {
        for (int i = 0; i < l.size(); i++) if (l.get(i) == m) return i;
        return -1;
    }

    /**
     * Takes back a message the user added while the agent works (issues #135, #153): it and its line leave the chat,
     * and the agent never gets it. False when it is too late: the agent has it already. Main thread.
     */
    boolean takeBack(Sessions.Session ses, Sessions.Msg m) {
        if (m.noteLine == null) return false;
        synchronized (ses.notes) {
            int i = indexOf(ses.noteMsgs, m); // (by the message itself: on its way or passed on, it's too late)
            if (!ses.running || i < 0) return false;
            ses.notes.remove(i);
            ses.noteMsgs.remove(i);
        }
        ses.messages.remove(m.noteLine);
        ses.messages.remove(m);
        m.noteLine = null;
        ses.removals++;
        sessions.save(ses);
        changed();
        return true;
    }

    /**
     * The model to run. OpenCode's own default free model can take over 30 seconds to answer, so without
     * connected providers Maya uses Big Pickle, which answers in seconds.
     */
    /** The helper's mode for a chat's run: "1" with Linux tools, "0" without. */
    private static String devArg(Sessions.Session ses) {
        return ses.dev ? "1" : "0";
    }

    private static String model(Context app, Sessions.Session ses) {
        if (!"opencode".equals(ses.backend)) return Models.effective(ses);
        FreeModels.Selection sel = FreeModels.resolveForRun(app, ses);
        return sel.allowed() ? sel.model : "";
    }

    /** Single gatekeeper check right before any OpenCode start (default, Auto, helpers, team, schedules, rules, retries). */
    private FreeModels.Selection resolveOpenCodeBeforeStart(Sessions.Session ses, boolean isAutoRoute,
                                                            String routeModel) {
        if (isAutoRoute && routeModel != null && routeModel.startsWith("opencode/")) {
            return FreeModels.resolveAutoFreeRoute(app, routeModel);
        }
        if (Auto.applies(app, ses)) {
            return FreeModels.resolveAutoFreeRoute(app, "");
        }
        return FreeModels.resolveForRun(app, ses);
    }

    private void startFreeCheckRefresh(FreeModels.SendGate.RefreshDone onDone) {
        FreeModels.refreshAllForCheck(app,
                (liveOk, catOk) -> main.post(() -> onDone.done(liveOk, catOk)));
    }

    /** Replaces {@code s.pendingSends} and keeps retry card flags in sync (does not save by itself). */
    private static void applyPendingSends(Sessions.Session s, List<FreeModels.SavedSend> sends) {
        s.pendingSends.clear();
        if (sends != null) s.pendingSends.addAll(sends);
        s.pendingFreeCheckFailed = FreeModels.SavedSend.hasRetryable(s.pendingSends);
        s.pendingFreeCheckError = FreeModels.SavedSend.firstRetryReason(s.pendingSends);
    }

    private static List<String> sendIdsOf(List<FreeModels.SavedSend> sends) {
        List<String> ids = new ArrayList<>();
        if (sends == null) return ids;
        for (FreeModels.SavedSend s : sends) {
            if (s != null && s.id != null && !s.id.isEmpty()) ids.add(s.id);
        }
        return ids;
    }

    private final FreeModels.SendGate sendGate = new FreeModels.SendGate(
            new FreeModels.SendGate.Store() {
                @Override
                public boolean chatExists(String chatId) {
                    return sessions.find(chatId) != null;
                }

                @Override
                public String backendOf(String chatId) {
                    Sessions.Session s = sessions.find(chatId);
                    return s == null ? "" : s.backend;
                }

                @Override
                public List<FreeModels.SavedSend> savedSends(String chatId) {
                    Sessions.Session s = sessions.find(chatId);
                    return s == null ? new ArrayList<FreeModels.SavedSend>() : new ArrayList<>(s.pendingSends);
                }

                @Override
                public void saveSends(String chatId, List<FreeModels.SavedSend> sends) {
                    Sessions.Session s = sessions.find(chatId);
                    if (s == null) return;
                    applyPendingSends(s, sends);
                    sessions.save(s);
                }
            },
            (chatId, token, onDone) -> startFreeCheckRefresh(onDone),
            new FreeModels.SendGate.Scheduler() {
                @Override
                public Object schedule(long delayMs, Runnable task) {
                    main.postDelayed(task, delayMs);
                    return task;
                }

                @Override
                public void cancel(Object handle) {
                    if (handle instanceof Runnable) main.removeCallbacks((Runnable) handle);
                }
            },
            new FreeModels.SendGate.Replay() {
                @Override
                public FreeModels.Selection resolveNow(String chatId) {
                    Sessions.Session s = sessions.find(chatId);
                    if (s == null) {
                        return new FreeModels.Selection(null, false, false, false,
                                FreeModels.StopKind.NO_APPROVED_MODEL, "Chat not found.");
                    }
                    return resolveOpenCodeBeforeStart(s, false, "");
                }

                @Override
                public void onChecking(String chatId, String status) {
                    Sessions.Session s = sessions.find(chatId);
                    if (s == null) return;
                    clearGateFailures(chatId); // (a new check: what failed before it is over)
                    s.pendingFreeCheck = true;
                    s.outcome = null;
                    s.status = status;
                    add(s, Bubble.Kind.NOTE, status);
                    changed();
                }

                @Override
                public void onCheckSettled(String chatId) {
                    // Nothing is told here: the send that starts, or the failure below, is the one step from
                    // checking to running or to failed, so no listener ever hears a chat that is neither.
                    Sessions.Session s = sessions.find(chatId);
                    if (s == null) return;
                    s.pendingFreeCheck = false;
                    if (!s.running) s.status = "";
                    gateStep.begin();
                }

                @Override
                public void onDrainEnd(String chatId) {
                    gateStep.end();
                    changed(); // (the step is over: its run has started, or its failure is in the chat)
                }

                @Override
                public void onQueuedUserBubbleAndSave(String chatId, FreeModels.SendGate.QueuedSend item,
                                                      List<FreeModels.SavedSend> sends) {
                    Sessions.Session s = sessions.find(chatId);
                    if (s == null || item == null) return;
                    boolean hasFiles = !item.files.isEmpty();
                    boolean hasLinux = !item.linux.isEmpty();
                    settleOwn(s, item.text, item.files);
                    if (s.parent.isEmpty()) s.archived = false;
                    s.interrupted = false;
                    Sessions.Msg um = new Sessions.Msg(Bubble.Kind.USER, item.text,
                            hasFiles ? new ArrayList<>(item.files) : null);
                    if (item.sendingTo != null) {
                        um.to = item.sendingTo;
                        um.toLeader = item.sendingToLeader;
                    }
                    if (hasLinux) um.linux.addAll(item.linux);
                    s.said++;
                    SpeechPause.sent(app, s);
                    // Update pendingSends BEFORE sessions.add so bubble + saved send hit disk in ONE save.
                    // Observe completion asynchronously (no new waiting step) so a failed save warns the person.
                    applyPendingSends(s, sends);
                    final String savedId = item.id;
                    final List<String> savedIds = sendIdsOf(sends);
                    sessions.add(s, um, ok -> {
                        if (Boolean.TRUE.equals(ok)) {
                            main.post(() -> sendGate.onSaveSucceeded(chatId, savedIds));
                        } else {
                            main.post(() -> sendGate.onSaveFailed(chatId, savedId));
                        }
                    });
                    for (Listener l : new ArrayList<>(listeners)) l.onMessage(s, um);
                    changed();
                }

                @Override
                public void saveSendsAndWait(String chatId, List<FreeModels.SavedSend> sends,
                                             java.util.function.Consumer<Boolean> onDone) {
                    Sessions.Session s = sessions.find(chatId);
                    if (s == null) {
                        if (onDone != null) onDone.accept(false);
                        return;
                    }
                    applyPendingSends(s, sends);
                    final List<String> savedIds = sendIdsOf(sends);
                    sessions.saveThen(s, ok -> {
                        main.post(() -> {
                            if (Boolean.TRUE.equals(ok)) sendGate.onSaveSucceeded(chatId, savedIds);
                            if (onDone != null) onDone.accept(ok);
                        });
                    });
                }

                @Override
                public FreeModels.SendGate.PreparedSend prepareLaunch(String chatId, FreeModels.SendGate.QueuedSend item) {
                    Sessions.Session s = sessions.find(chatId);
                    if (s == null) return FreeModels.SendGate.PreparedSend.refused("Chat not found.");
                    boolean prevReplay = replayingFromGate;
                    boolean prevShown = replayingBubbleShown;
                    ReturnToChat.Surface prevReturnSurface = replayingReturnSurface;
                    FreeModels.SendGate.SenderKind prevKind = replayingKind;
                    boolean prevUserSend = userSend;
                    boolean prevResuming = resuming;
                    boolean prevOwn = sendingOwn;
                    boolean prevQuiet = sendingQuiet;
                    List<String> prevLinux = sendingLinux;
                    String prevTo = sendingTo;
                    String prevAlso = sendingAlso;
                    boolean prevToLeader = sendingToLeader;
                    FreeModels.ContinuationRecord prevRepCont = replayingContinuation;
                    boolean prevRepShopLookUp = replayingShopLookUp;
                    String prevRepShopBrowser = replayingShopBrowserSite;
                    FreeModels.SendGate.PreparedSend[] prevOut = preparingOut;
                    FreeModels.SendGate.PreparedSend[] out = {null};
                    replayingFromGate = true;
                    replayingBubbleShown = item.bubbleAlreadyShown;
                    replayingReturnSurface = item.returnSurface;
                    replayingKind = item.kind;
                    userSend = item.isUserSend();
                    resuming = item.resuming;
                    sendingOwn = item.sendingOwn;
                    sendingQuiet = item.quiet;
                    sendingLinux = item.linux.isEmpty() ? null : new ArrayList<>(item.linux);
                    sendingTo = item.sendingTo;
                    sendingAlso = item.sendingAlso;
                    sendingToLeader = item.sendingToLeader;
                    replayingContinuation = item.continuation;
                    replayingShopLookUp = item.shopLookUp;
                    replayingShopBrowserSite = item.shopBrowserSite;
                    preparingOut = out;
                    try {
                        String err;
                        if (item.kind == FreeModels.SendGate.SenderKind.LATE_NOTE) {
                            sendNoteAsMessage(s, item.text);
                            return FreeModels.SendGate.PreparedSend.accepted();
                        }
                        if (item.kind == FreeModels.SendGate.SenderKind.USER
                                && !item.linux.isEmpty() && item.prompt == null) {
                            err = send(s, item.text, item.files, item.linux);
                        } else {
                            err = send(s, item.text, item.files, item.prompt, item.scheduled, item.rule);
                        }
                        if (out[0] != null) return out[0];
                        return err == null ? FreeModels.SendGate.PreparedSend.accepted()
                                : FreeModels.SendGate.PreparedSend.refused(err);
                    } finally {
                        replayingFromGate = prevReplay;
                        replayingBubbleShown = prevShown;
                        replayingReturnSurface = prevReturnSurface;
                        replayingKind = prevKind;
                        userSend = prevUserSend;
                        resuming = prevResuming;
                        sendingOwn = prevOwn;
                        sendingQuiet = prevQuiet;
                        sendingLinux = prevLinux;
                        sendingTo = prevTo;
                        sendingAlso = prevAlso;
                        sendingToLeader = prevToLeader;
                        replayingContinuation = prevRepCont;
                        replayingShopLookUp = prevRepShopLookUp;
                        replayingShopBrowserSite = prevRepShopBrowser;
                        preparingOut = prevOut;
                    }
                }

                @Override
                public String replayOne(String chatId, FreeModels.SendGate.QueuedSend item) {
                    Sessions.Session s = sessions.find(chatId);
                    if (s == null) return "Chat not found.";
                    boolean prevReplay = replayingFromGate;
                    boolean prevShown = replayingBubbleShown;
                    FreeModels.SendGate.SenderKind prevKind = replayingKind;
                    boolean prevUserSend = userSend;
                    boolean prevResuming = resuming;
                    boolean prevOwn = sendingOwn;
                    boolean prevQuiet = sendingQuiet;
                    List<String> prevLinux = sendingLinux;
                    String prevTo = sendingTo;
                    String prevAlso = sendingAlso;
                    boolean prevToLeader = sendingToLeader;
                    boolean prevRepShopLookUp = replayingShopLookUp;
                    String prevRepShopBrowser = replayingShopBrowserSite;
                    replayingFromGate = true;
                    replayingBubbleShown = item.bubbleAlreadyShown;
                    replayingKind = item.kind;
                    userSend = item.isUserSend();
                    resuming = item.resuming;
                    sendingOwn = item.sendingOwn;
                    sendingQuiet = item.quiet;
                    sendingLinux = item.linux.isEmpty() ? null : new ArrayList<>(item.linux);
                    sendingTo = item.sendingTo;
                    sendingAlso = item.sendingAlso;
                    sendingToLeader = item.sendingToLeader;
                    replayingShopLookUp = item.shopLookUp;
                    replayingShopBrowserSite = item.shopBrowserSite;
                    try {
                        if (item.kind == FreeModels.SendGate.SenderKind.LATE_NOTE) {
                            sendNoteAsMessage(s, item.text);
                            return null;
                        }
                        if (item.kind == FreeModels.SendGate.SenderKind.USER
                                && !item.linux.isEmpty() && item.prompt == null) {
                            return send(s, item.text, item.files, item.linux);
                        }
                        String err = send(s, item.text, item.files, item.prompt, item.scheduled, item.rule);
                        if (err == null && item.kind == FreeModels.SendGate.SenderKind.CARRY_ON && item.scheduled) {
                            s.quietRun = item.quiet;
                            Schedules.carriedOn(app, s);
                        }
                        return err;
                    } finally {
                        replayingFromGate = prevReplay;
                        replayingBubbleShown = prevShown;
                        replayingKind = prevKind;
                        userSend = prevUserSend;
                        resuming = prevResuming;
                        sendingOwn = prevOwn;
                        sendingQuiet = prevQuiet;
                        sendingLinux = prevLinux;
                        sendingTo = prevTo;
                        sendingAlso = prevAlso;
                        sendingToLeader = prevToLeader;
                        replayingShopLookUp = prevRepShopLookUp;
                        replayingShopBrowserSite = prevRepShopBrowser;
                    }
                }

                @Override
                public void onUserFailed(String chatId, FreeModels.SendGate.QueuedSend item,
                                         String error, boolean offerRetry) {
                    Sessions.Session s = sessions.find(chatId);
                    if (s == null) return;
                    if (!s.running) s.outcome = "failed";
                    if (!s.running) listJobEnded(s, false); // (a list item that could not start)
                    s.interrupted = offerRetry;
                    String why = error == null ? FreeModels.MSG_CHECK_FAILED : error;
                    // (one line for the failure, however many sends waited on it; the card follows the saved list)
                    Sessions.Msg last = s.messages.isEmpty() ? null : s.messages.get(s.messages.size() - 1);
                    if (last == null || last.kind != Bubble.Kind.NOTE || !why.equals(last.text)) {
                        add(s, Bubble.Kind.NOTE, why);
                    }
                    sessions.save(s);
                    changed();
                    CodexLive.voiceSendFailed(chatId);
                }

                @Override
                public String unavailableReason(String chatId) {
                    return Models.opencodeUpdating()
                            ? app.getString(R.string.maya_opencode_updating)
                            : FreeModels.MSG_CHECK_FAILED;
                }

                @Override
                public void onSavedReasonChanged(String chatId) {
                    changed();
                }

                @Override
                public void onNonUserFailed(String chatId, FreeModels.SendGate.QueuedSend item, String error) {
                    Sessions.Session s = sessions.find(chatId);
                    if (s == null) return;
                    String why = error == null ? FreeModels.MSG_CHECK_FAILED : error;
                    // (its owner must hear that it failed, never that it is done: see Triggers and Schedules)
                    gateFailures.put(gateFailureKey(chatId, item.kind), why);
                    add(s, Bubble.Kind.ERROR, why);
                    if (item.kind == FreeModels.SendGate.SenderKind.CARRY_ON && item.scheduled) {
                        KeepAwake.notifyEnded(app, s);
                    }
                    changed();
                }
            }
    );

    private FreeModels.SendGate.QueuedSend buildQueuedSend(Sessions.Session ses, String text,
                                                           List<String> files, String prompt,
                                                           boolean scheduled, boolean rule) {
        FreeModels.SendGate.SenderKind kind = sendingKind;
        if (kind == null) {
            if (rule) kind = FreeModels.SendGate.SenderKind.RULE;
            else if (scheduled) kind = FreeModels.SendGate.SenderKind.SCHEDULED;
            else if (sendingOwn) kind = FreeModels.SendGate.SenderKind.CARRY_ON;
            else if (resuming) kind = FreeModels.SendGate.SenderKind.CONTINUE;
            else kind = FreeModels.SendGate.SenderKind.USER;
        }
        FreeModels.SendGate.QueuedSend queued = new FreeModels.SendGate.QueuedSend(FreeModels.newSendId(), kind, text, prompt, files, sendingLinux,
                scheduled, rule, sendingOwn, resuming, sendingQuiet,
                sendingTo, sendingAlso, sendingToLeader, false, sendingContinuation,
                sendingShopLookUp, sendingShopBrowserSite);
        if (queued.isPersonSend()) queued.returnSurface = returnSurface(ses);
        return queued;
    }

    /**
     * Finding 1 (E2 review-3): puts the send through {@link #sendGate} instead of a copied send
     * path. Checking is its own state (never {@code ses.running}).
     */
    private String queueThroughSendGate(Sessions.Session ses, String text, List<String> files,
                                        String prompt, boolean scheduled, boolean rule) {
        FreeModels.SendGate.QueuedSend q = buildQueuedSend(ses, text, files, prompt, scheduled, rule);
        sendGate.beginCheck(ses.id, q);
        return null;
    }

    /** "Try again": the check is repeated for ONLY the NOT_SENT sends in order, with no second bubble. */
    String retryPendingFreeCheck(Sessions.Session ses) {
        if (ses == null || !ses.hasPendingFreeCheck()) return "Nothing to retry.";
        if (busy(ses)) return null; // (its run, or a check already going on: the card isn't shown then)
        if (MayaService.get() == null) {
            MayaService.restoreAccess(app);
            return app.getString(SetupState.accessibilityEnabled(app) ? R.string.hub_accessibility_dead
                    : R.string.hub_accessibility_off);
        }
        sendGate.retry(ses.id);
        return null;
    }

    /** "Send again" on one UNCERTAIN entry: checks and sends ONLY that entry. */
    String sendUncertainAgain(Sessions.Session ses, String sendId) {
        if (ses == null || sendId == null || sendId.isEmpty()) return "Nothing to retry.";
        if (busy(ses)) return null;
        if (MayaService.get() == null) {
            MayaService.restoreAccess(app);
            return app.getString(SetupState.accessibilityEnabled(app) ? R.string.hub_accessibility_dead
                    : R.string.hub_accessibility_off);
        }
        sendGate.retryUncertain(ses.id, sendId);
        return null;
    }

    /**
     * "Don't send" on one UNCERTAIN entry: removes only that entry from the saved list; its bubble stays in the chat.
     * When the declined entry is a saved Continue, also clears the chat's pending continuation so "Maya stopped so
     * nothing is done twice" does not come up for work that may already have been done.
     */
    void dontSendUncertain(Sessions.Session ses, String sendId) {
        if (ses == null || sendId == null || sendId.isEmpty()) return;
        FreeModels.SavedSend.DeclineResult res = FreeModels.SavedSend.declineUncertain(ses.pendingSends, sendId);
        if (!res.removed) return;
        applyPendingSends(ses, res.kept);
        if (res.clearPendingContinuation) {
            ses.clearPendingContinuation();
            FreeModels.takeContinuationPrompt(ses.id, "");
        }
        if (!ses.pendingFreeCheckFailed && !ses.hasPendingContinuation() && !ses.running) {
            ses.interrupted = false;
        }
        sessions.save(ses);
        changed();
    }

    /** Handles a failed non-Auto OpenCode run according to FreeModels' failure table. Main thread. */
    private boolean handleFreeFailure(Sessions.Session ses) {
        FreeModels.RunState state = FreeModels.runState(ses.id);
        if (state == null) return false;
        StringBuilder errs = new StringBuilder();
        for (String e : ses.runErrors) {
            if (e == null || e.trim().isEmpty()) continue;
            if (errs.length() > 0) errs.append('\n');
            errs.append(e.trim());
        }
        if (errs.length() == 0) errs.append(lastError(ses));
        FreeModels.FailureDecision d = FreeModels.handleRunFailure(app, ses.id, errs.toString());
        if (d == null) return false;
        switch (d.action) {
            case STOP_AFTER_ACTION:
                ses.pendingContModel = state.model == null ? "" : state.model;
                ses.pendingContDone = FreeModels.actionSummary(ses.id);
                ses.pendingContPrompt = state.prompt == null ? "" : state.prompt;
                ses.interrupted = true;
                add(ses, Bubble.Kind.NOTE, d.message);
                sessions.save(ses);
                return false;
            case SHOW_NO_INTERNET:
            case ASK_DATA_RETENTION:
                add(ses, Bubble.Kind.NOTE, d.message);
                return false;
            case OFFER_LATER_OR_ACCOUNT:
                if (d.kind == FreeModels.FailureKind.USED_UP) {
                    rememberTroubleRetry(ses, state.model, state);
                    FreeModels.clearChat(ses.id);
                    addModelTroubleNote(ses, app.getString(R.string.maya_model_free_limit));
                } else {
                    add(ses, Bubble.Kind.NOTE, d.message);
                }
                return false;
            case SWITCH_FREE: {
                if (d.nextModel == null || d.nextModel.isEmpty()) return false;
                // Re-check the single gatekeeper right before launching the retry.
                if (!FreeModels.isFreeModelAllowed(app, d.nextModel)) {
                    add(ses, Bubble.Kind.NOTE, FreeModels.MSG_CHECK_FAILED);
                    return false;
                }
                add(ses, Bubble.Kind.NOTE, d.message);
                java.util.Set<String> tried = new java.util.HashSet<>(state.tried);
                tried.add(d.nextModel);
                FreeModels.recordRun(ses.id, new FreeModels.RunState(d.nextModel, false,
                        state.prompt, state.filesArg, state.devArg, state.effort, state.lite,
                        state.folder, state.incognito, tried, state.switchesDone + 1));
                final int[] run = {-1};
                try {
                    Helper.runFor(app, ses.id, code -> main.postDelayed(() -> helperGone(ses, run[0], code), HELPER_GONE_MS),
                            "ask", ses.id, ses.backend, state.devArg, state.prompt, d.nextModel,
                            state.filesArg, state.effort, "", state.lite ? "lite" : "",
                            state.folder, state.incognito ? "incognito" : "", "", pageReads(ses, lastUserPrompt(ses)));
                } catch (Exception e) {
                    add(ses, Bubble.Kind.ERROR, e.getMessage());
                    return false;
                }
                startRun(ses);
                run[0] = ses.runId;
                ses.status = app.getString(R.string.hub_got_it);
                sessions.save(ses);
                watch(ses);
                return true;
            }
            default:
                if (d.kind == FreeModels.FailureKind.USED_UP && "opencode".equals(ses.backend)) {
                    long now = System.currentTimeMillis();
                    if (FreeModels.isOpenCodeFreeLimitFailure(state.model, errs.toString(),
                            FreeModels.liveEntries(app), now)) {
                        rememberTroubleRetry(ses, state.model, state);
                        if (!d.markLimited) {
                            Limits.Limit lim = Limits.of("opencode", errs.toString(), now);
                            FreeModels.markLimited(state.model, lim != null && lim.timed ? lim.until : 0L, now);
                        }
                        FreeModels.clearChat(ses.id);
                        addModelTroubleNote(ses, app.getString(R.string.maya_model_free_limit));
                    }
                }
                return false;
        }
    }

    /**
     * Lite (a small model, see Lite): every run is an OpenCode conversation of its own (maya-run), given its message
     * and the chat before it in words only (liteHistory): what the user said and what the agent answered, never the
     * earlier tasks' steps, screens and tool results (an on-phone model given those tapped their old element ids, and
     * lost its request when OpenCode summed them up). Before a run: in lite, the agent starts with the core tools
     * again; a chat that was in lite and isn't any more starts its agent anew with the chat so far, since its own
     * conversation holds only the last message. Main thread. Is this run in lite?
     */
    private static boolean liteBefore(Sessions.Session ses) {
        boolean lite = Lite.on(ses);
        if (lite) ses.liteGroups.clear();
        else if (!ses.liteAsk.isEmpty() && "opencode".equals(ses.backend)) ses.reseed = true;
        return lite;
    }

    /** A note that arrived too late for the run: becomes the next message (already shown in the chat). */
    private void sendNoteAsMessage(Sessions.Session ses, String text) {
        clearRetryOnNewMessage(ses); // (the person's newer words move the chat on)
        if (AgentUpdates.updating(ses.backend)) { // (its agent is being updated: the words wait in the message box)
            ses.unsent = ses.unsent == null ? text : ses.unsent + "\n" + text;
            add(ses, Bubble.Kind.STEP, app.getString(R.string.agent_being_updated, Account.nameOf(ses.backend)));
            return;
        }
        final int[] run = {-1}; // this run's id, once it has started (as in send)
        boolean team = ses.team != null && ses.parent.isEmpty();
        String earlier = "";
        if (Lite.on(ses)) { // (a conversation of its own too, with the chat in words: see liteBefore)
            ses.liteGroups.clear();
            // without the notes themselves, which this run is for: the answer that followed them was to the task
            // before them (from the end back to the last message of the user's that isn't one of them)
            java.util.Set<Sessions.Msg> notes = new java.util.HashSet<>();
            List<Sessions.Msg> msgs = new ArrayList<>(ses.messages);
            String[] noted = app.getString(R.string.hub_note_added, "\u0000").split("\u0000", -1);
            for (int i = msgs.size() - 1; i >= 0; i--) {
                Sessions.Msg m = msgs.get(i);
                if (m.kind != Bubble.Kind.USER) continue;
                String t = m.text == null ? "" : m.text.trim();
                // (a note has Maya's "Added while working" line after it: a short message of the user's that the
                // notes happen to contain isn't one)
                if (t.isEmpty() || !text.contains(t) || !(i + 1 < msgs.size() && noteLine(msgs.get(i + 1), noted))) break;
                notes.add(m);
            }
            earlier = liteHistory(ses, msgs.size(), notes);
        }
        FreeModels.Selection noteSel = "opencode".equals(ses.backend)
                ? resolveOpenCodeBeforeStart(ses, false, "") : null;
        if (noteSel != null && !noteSel.allowed()) {
            // Keep late note instead of losing it when the free-AI list is missing/old (Can wait #1).
            if (!noteSel.isUserChoice && noteSel.stopKind == FreeModels.StopKind.LIST_UNAVAILABLE
                    && !replayingFromGate) {
                heardNow.clear();
                FreeModels.SendGate.QueuedSend late = new FreeModels.SendGate.QueuedSend(
                        FreeModels.SendGate.SenderKind.LATE_NOTE, text, null, null, null,
                        false, false, false, false, false, null, null, true, true);
                if (sendGate.isChecking(ses.id)) sendGate.enqueue(ses.id, late);
                else sendGate.beginCheck(ses.id, late);
                return;
            }
            heardNow.clear();
            if (!noteSel.isUserChoice && noteSel.stopKind == FreeModels.StopKind.ALL_USED_UP) {
                addFreeLimitCard(ses, freeLimitText(FreeModels.freeLimitResetAt(app), System.currentTimeMillis()));
                changed();
            } else {
                add(ses, Bubble.Kind.ERROR, noteSel.reason);
            }
            return;
        }
        String noteModel = noteSel != null ? noteSel.model : model(app, ses);
        String noteNoModel = OpenRouterSetup.refusal(app, ses.backend, noteModel);
        if (noteNoModel != null) {
            heardNow.clear();
            add(ses, Bubble.Kind.ERROR, noteNoModel);
            return;
        }
        String noteRaw = "(Added while you were working; if it asks something, answer it:) " + text;
        String notePrompt = (team ? Team.brief(ses.team, ses) + earlier + Team.digest(ses, heardNow) : earlier)
                + noteRaw;
        FreeModels.ContinuationRecord noteCont = ses.hasPendingContinuation()
                ? new FreeModels.ContinuationRecord(ses.pendingContModel, ses.pendingContDone, ses.pendingContPrompt)
                : null;
        FreeModels.ContinuePlan.LaunchPrompt noteLp =
                FreeModels.ContinuePlan.applyAtLaunch(null, noteCont, false, notePrompt);
        notePrompt = noteLp.prompt;
        String noteDev = devArg(ses);
        boolean noteLite = Lite.on(ses);
        try {
            Helper.runFor(app, ses.id, code -> main.postDelayed(() -> helperGone(ses, run[0], code), HELPER_GONE_MS),
                    "ask", ses.id, ses.backend, noteDev, notePrompt, noteModel, "", ses.effort,
                    "", noteLite ? "lite" : "", ses.folder, ses.incognito ? "incognito" : "", // (in its project folder, as its other runs)
                    "", pageReads(ses, lastUserPrompt(ses)));
        } catch (Exception e) {
            heardNow.clear();
            add(ses, Bubble.Kind.ERROR, e.getMessage());
            return;
        }
        if (noteLp.consumeSessionContinuation) ses.clearPendingContinuation();
        if ("opencode".equals(ses.backend) && noteSel != null) {
            String swapNote = FreeModels.takeModelSwapNotice(ses, noteSel);
            if (swapNote != null) add(ses, Bubble.Kind.NOTE, swapNote);
            java.util.Set<String> tried = new java.util.HashSet<>();
            tried.add(noteModel);
            FreeModels.recordRun(ses.id, new FreeModels.RunState(noteModel, noteSel.isUserChoice,
                    noteRaw, "", noteDev, ses.effort, noteLite, ses.folder, ses.incognito, tried, 0));
        }
        for (Sessions.Msg m : heardNow) m.heard = true;
        heardNow.clear();
        if (Lite.on(ses) && !team) { // (Continue tells this run's message again, with the words it was given; a
            // leader's stays the user's message the team works on, which it is told when it carries on)
            ses.liteAsk = "(Added while you were working; if it asks something, answer it:) " + text;
            ses.liteEarlier = earlier;
        }
        if (team) {
            ses.teamAt = ses.messages.size(); // (the leader has had word of everything up to here)
            sessions.save(ses); // (so a restart doesn't tell it again)
        }
        if (!ses.member.isEmpty()) { // a member's late note is what this run answers
            int at = ses.messages.size() - 1;
            while (at > 0 && ses.messages.get(at).kind != Bubble.Kind.USER) at--; // (the note's own message)
            ses.toldAt = Math.max(0, at);
            boolean lead = text.startsWith("[From the leader]");
            ses.toldBy = lead ? app.getString(R.string.team_leader) : "";
            ses.told = lead ? text.substring(text.indexOf('\n') + 1) : text;
        }
        startRun(ses);
        run[0] = ses.runId;
        ses.status = app.getString(R.string.hub_got_it);
        changed();
        watch(ses); // (an agent that stops answering is given up on, as in send)
    }

    /** The user dismissed the offer to continue a cut-off run, or STOP_AFTER_ACTION. Refused while any saved send is unsent, uncertain or starting. */
    void dismissInterrupted(Sessions.Session ses) {
        if (!FreeModels.CardState.canDismiss(ses.pendingSends)) {
            changed();
            return;
        }
        ses.interrupted = false;
        ses.clearPendingContinuation();
        FreeModels.cancelPendingCheck(ses.id);
        FreeModels.clearChat(ses.id);
        sessions.save(ses);
        changed();
    }

    /** Notes the user added before stopping this chat, for its message box; taken once (null when none). */
    String takeUnsent(Sessions.Session ses) {
        String text = ses.unsent;
        ses.unsent = null;
        return text;
    }

    /** The newest working chat, or null. */
    /** The working chat with the latest step: one the user talks to, not a sub-agent (those work for their parent). */
    Sessions.Session latestRunning() {
        Sessions.Session latest = null;
        for (Sessions.Session s : sessions.all)
            if (s.running && s.parent.isEmpty() && (latest == null || s.lastEventAt > latest.lastEventAt)) latest = s;
        return latest;
    }

    /**
     * Notes for the agent that's working, to attach to a phone tool's result (any thread). Taken once: null
     * when there are none.
     */
    /**
     * chat: the calling chat, whose notes these are. A session outside Maya's chats (null: a terminal, a paired
     * computer) never gets any chat's: what the user added is for the chat it was written in.
     */
    /** Whether takeNotes(chat) would hand something over. */
    boolean hasNotes(String chat) {
        if (chat == null) return false;
        for (Sessions.Session s : new ArrayList<>(sessions.all)) {
            if (!s.running || (chat != null ? !s.id.equals(chat) : !s.parent.isEmpty())) continue;
            synchronized (s.notes) {
                if (!s.notes.isEmpty()) return true;
            }
        }
        return false;
    }

    String takeNotes(String chat) {
        if (chat == null) return null;
        for (Sessions.Session s : new ArrayList<>(sessions.all)) {
            if (!s.running || "stopped".equals(s.outcome)) continue; // (stopped: they go back into the message box)
            // (a sub-agent's phone step must not take what the user told its parent, which waits in delegate)
            if (chat != null ? !s.id.equals(chat) : !s.parent.isEmpty()) continue;
            String joined;
            synchronized (s.notes) {
                if (s.notes.isEmpty()) continue;
                joined = android.text.TextUtils.join("\n", s.notes);
                s.notes.clear();
                s.noteMsgs.clear();
            }
            main.post(() -> {
                if (sessions.find(s.id) != s) return; // (deleted meanwhile: a line would bring it back)
                add(s, Bubble.Kind.STEP, app.getString(R.string.hub_note_passed));
                changed();
            });
            return joined;
        }
        return null;
    }

    /**
     * The run is over, however it ended (its maya_done, a failure, Stop's give-up): what the user added that the
     * agent never got is settled here, once. Some on their way to Claude Code's hook come back first (a late answer
     * from the hook is refused, see notesHanded). Stopped: back into the message box. Handed on by Auto: with the
     * message to the next agent. Otherwise sent as the next message; if a new run has started meanwhile, they wait
     * for its next step instead. Main thread.
     */
    private void settleNotes(Sessions.Session ses, boolean handed) {
        String left;
        List<Sessions.Msg> msgs;
        synchronized (ses.notes) {
            restoreHand(ses);
            left = ses.notes.isEmpty() ? null : android.text.TextUtils.join("\n", ses.notes)
                    .replace(SPOKEN_ROOM, "").trim();
            if (left != null && left.isEmpty()) left = null;
            msgs = new ArrayList<>(ses.noteMsgs);
            final List<String> texts = new ArrayList<>(ses.notes);
            ses.notes.clear();
            ses.noteMsgs.clear();
            if (left == null) return;
            if (!handed && !"stopped".equals(ses.outcome)) {
                final String msg = left;
                main.post(() -> {
                    if (sessions.find(ses.id) != ses) return; // (deleted meanwhile: nothing starts its agent again)
                    if ("stopped".equals(ses.outcome)) return;
                    if (!ses.running) {
                        sendNoteAsMessage(ses, msg);
                        return;
                    }
                    synchronized (ses.notes) { // (a new run began meanwhile: they wait for its next step)
                        ses.notes.addAll(0, texts);
                        ses.noteMsgs.addAll(0, msgs);
                    }
                });
                return;
            }
        }
        if (handed) { // Auto hands the message on: the next agent gets them with it
            ses.autoPrompt += "\n\n(The user added this while the other agent was working; if it asks something, answer it:) " + left;
            sessions.save(ses);
        } else { // Stop means stop: no new run; the notes go back into the chat's message box
            ses.unsent = ses.unsent == null ? left : ses.unsent + "\n" + left;
            add(ses, Bubble.Kind.STEP, app.getString(R.string.hub_note_not_sent));
        }
    }

    /** How long Claude Code's hook has to say it handed the notes over before they come back (ms). */
    private static final long HAND_MS = 20_000;

    /** A web search or page fetch/opening step of an agent: this request's search watch sees it. */
    private static void noteSearchTool(Sessions.Session ses, String tool, JSONObject in, String id) {
        SearchWatch w = ses == null ? null : ses.search;
        if (w == null || tool == null) return;
        String name = tool.startsWith(TOOL_PREFIX) ? tool.substring(TOOL_PREFIX.length()) : tool;
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        boolean search = "websearch".equals(lower) || "web_search".equals(lower) || "webfetch".equals(lower)
                || "web_fetch".equals(lower) || ShopPage.TOOL.equals(lower) || ShopPage.SHOW_PRICES_TOOL.equals(lower)
                || "browser_open".equals(lower) || "browser_read".equals(lower) || "open_url".equals(lower);
        if (!search) return;
        w.sawSearch();
        if ("websearch".equals(lower) || "web_search".equals(lower) || "webfetch".equals(lower) || "web_fetch".equals(lower)) {
            String url = in == null ? "" : in.optString("url", in.optString("uri", ""));
            String q = in == null ? "" : in.optString("query", in.optString("q", in.optString("search", url)));
            w.noteWebLookUp(q);
        }
        if ("webfetch".equals(lower) || "web_fetch".equals(lower) || ShopPage.TOOL.equals(lower)) {
            String url = in == null ? "" : in.optString("url", in.optString("uri", ""));
            w.pageReading(id, url); // (counted when it has brought something: see result)
            return;
        }
        if (in == null || !("open_url".equals(lower) || "browser_open".equals(lower))) return;
        String url = in.optString("url", in.optString("uri", ""));
        if (!url.isEmpty()) w.sawUrl(url);
    }

    /** A successful read of the screen or the browser page on a shop that was opened. */
    private static boolean screenReadTool(String tool) {
        if (tool == null) return false;
        String n = tool.startsWith(TOOL_PREFIX) ? tool.substring(TOOL_PREFIX.length()) : tool;
        return "read_screen".equals(n) || "browser_read".equals(n) || "screen_text".equals(n);
    }

    /** True when this Maya chat's run has ended or been stopped (any thread). False for outside sessions (chat == null). */
    boolean isRunStopped(String chat) {
        return isRunStopped(chat, null);
    }

    boolean isRunStopped(String chat, String run) {
        if (chat == null) return false;
        return !runLive(byId(chat), chat, run);
    }

    /** True when this MCP call's run is still the chat's active, non-stopped run (any thread). */
    static boolean runLive(Sessions.Session s, String chat, String run) {
        if (s == null || !s.running || "stopped".equals(s.outcome)) return false;
        return !McpServer.over(run) && (run == null || McpServer.takesEvent(chat, run));
    }

    /** Snapshots the chat's SearchWatch once, only while this MCP call's run is still live (not stopped/over/replaced). */
    static SearchWatch activeSearch(Sessions.Session s, String chat, String run) {
        return runLive(s, chat, run) ? s.search : null;
    }

    /**
     * Whether this chat's active job is known to be a shopping or price look-up ({@code true}), known to be another
     * kind of job ({@code false}), or unknown ({@code null}, e.g. outside caller or no active search watch).
     */
    Boolean shoppingLookUpState(String chat) {
        if (chat == null || chat.isEmpty()) return null;
        SearchWatch w = activeSearch(byId(chat), chat, McpServer.CALLER_RUN.get());
        if (w == null) return null;
        return w.shopping() || w.usedShopTools();
    }

    /** Whether takeSearchReminder(chat) would hand one over now (any thread). */
    boolean hasSearchReminder(String chat) {
        Sessions.Session s = byId(chat);
        SearchWatch w = s == null ? null : s.search;
        if (s == null || !s.running || w == null) return false;
        long now = SystemClock.elapsedRealtime();
        synchronized (s.notes) {
            return s.handId == null && (w.due(now) || w.nearLimitDue(now, from -> WaitTimes.CARDS.working(chat, from, now)));
        }
    }

    /** In a shop look-up with 2+ shops read, returns a short refusal for browsing a shop already read, else null. */
    String alreadyReadShopReply(String chat, String urlOrSite) {
        SearchWatch w = activeSearch(byId(chat), chat, McpServer.CALLER_RUN.get());
        return w == null ? null : w.alreadyReadShopReply(urlOrSite);
    }

    /**
     * Refuses {@code open_url} on the phone screen only for a shop site already tried with {@code read_shop_page}
     * in this job, unless the user's own words/notes or a tapped answer allow it.
     */
    String priceLookUpUrlBlock(String chat, String url, boolean onHiddenDisplay, boolean runAllowed) {
        Sessions.Session s = byId(chat);
        SearchWatch w = activeSearch(s, chat, McpServer.CALLER_RUN.get());
        if (w == null) return null;
        String site = url == null ? "" : SearchWatch.site(url);
        boolean shopOnce = s != null && s.shopBrowserOnceSite != null && !s.shopBrowserOnceSite.isEmpty()
                && !site.isEmpty() && site.equals(s.shopBrowserOnceSite);
        return w.openUrlScreenBlock(url, ownUserRequest(s), onHiddenDisplay, runAllowed, shopOnce);
    }

    /**
     * Refuses {@code open_app} on the phone screen only for an app matching a tried shop's site stem, or a browser
     * when at least one shop page has been read and nothing else than the shop look-up was asked.
     */
    String priceLookUpAppBlock(String chat, String query, String pkg, String label, boolean isBrowser,
                               boolean onHiddenDisplay, boolean runAllowed) {
        Sessions.Session s = byId(chat);
        SearchWatch w = activeSearch(s, chat, McpServer.CALLER_RUN.get());
        if (w == null) return null;
        String shopOnceSite = s != null ? s.shopBrowserOnceSite : null;
        return w.openAppScreenBlock(query, pkg, label, isBrowser, ownUserRequest(s), onHiddenDisplay, runAllowed, shopOnceSite);
    }

    /** User's own request and typed notes for this run - never incoming-message (rule) or page text. */
    private String ownUserRequest(Sessions.Session s) {
        return ownUserRequest(s, this::byId, ruleRuns::contains);
    }

    /** User's own typed or spoken request for this run, for checks like cancelling only what they asked to cancel. */
    String ownRequest(Sessions.Session s) {
        return ownUserRequest(s);
    }

    /**
     * Pure helper for {@link #ownUserRequest(Sessions.Session)}: resolves normal, spoken, user-written routine,
     * child/helper, and team member chats while returning "" for notification-rule runs and agent-scheduled runs.
     */
    static String ownUserRequest(Sessions.Session s,
                                 java.util.function.Function<String, Sessions.Session> lookup,
                                 java.util.function.Predicate<String> isRuleRun) {
        if (s == null) return "";
        Sessions.Session target = s;
        if (!s.parent.isEmpty() && s.member.isEmpty()) {
            Sessions.Session p = lookup == null ? null : lookup.apply(s.parent);
            if (p != null) target = p;
        }
        String own = ownUserRequestOf(target, isRuleRun);
        if (own.isEmpty() && !s.parent.isEmpty() && !s.member.isEmpty()) {
            Sessions.Session p = lookup == null ? null : lookup.apply(s.parent);
            if (p != null) own = ownUserRequestOf(p, isRuleRun);
        }
        return own;
    }

    private static String ownUserRequestOf(Sessions.Session s, java.util.function.Predicate<String> isRuleRun) {
        if (s == null || (isRuleRun != null && isRuleRun.test(s.id))) return "";
        String[] ow = ownWords(s);
        String prompt = ow != null && ow[0] != null ? ow[0] : "";
        String notes;
        synchronized (s.notes) {
            notes = s.notes.isEmpty() ? "" : String.join("\n", s.notes);
        }
        return SearchWatch.withNotes(prompt, notes);
    }

    /** In a shop look-up with 2+ shops read, answers a search-engine read without fetching, else null. */
    String searchEngineReadReply(String chat, String url) {
        SearchWatch w = activeSearch(byId(chat), chat, McpServer.CALLER_RUN.get());
        return w == null ? null : w.searchEngineReadReply(url);
    }

    /** True when this chat's active run is a shop look-up. */
    boolean isShopLookUp(String chat) {
        SearchWatch w = activeSearch(byId(chat), chat, McpServer.CALLER_RUN.get());
        return w != null && (w.shopping() || w.usedShopTools());
    }

    /** The chat's request asks for everything (false when it isn't known). */
    boolean wantsAllResults(String chat) {
        Sessions.Session s = byId(chat);
        SearchWatch w = s == null ? null : s.search;
        return w != null && w.wantsAll();
    }

    /** The chat's request asks to compare (false when it isn't known). */
    boolean askedToCompare(String chat) {
        Sessions.Session s = byId(chat);
        SearchWatch w = s == null ? null : s.search;
        return w != null && w.comparing();
    }

    /** The person's answer to a question card: "Keep looking" there counts too, and a list item's job keeps it. */
    void askAnswered(String chat, String answer) {
        Sessions.Session s = byId(chat);
        SearchWatch w = s == null ? null : s.search;
        if (w != null && answer != null) {
            String a = answer.trim();
            if (a.startsWith("Nothing was asked:") || a.startsWith("NO ANSWER: Refused:")
                    || a.startsWith("NO ANSWER: Not for a sub-agent")) {
                // not a user answer and not a user skip
            } else if (a.startsWith("NO ANSWER")) w.userSkipped();
            else if (!a.isEmpty() && !a.startsWith("Refused:") && !a.startsWith("You already asked")
                    && !a.startsWith("NOT ANSWERED") && !a.startsWith("Give 2 to 4 options")) {
                w.userAnswered(a);
            }
        }
        if (s != null) {
            synchronized (s.jobQueue) {
                JobWait.cardAnswered(s.jobQueue, answer);
            }
        }
    }

    /** One shop/look-up search reminder for this request, appended to a phone tool's answer (any thread). */
    String takeSearchReminder(String chat) {
        Sessions.Session s = byId(chat);
        SearchWatch w = s == null ? null : s.search;
        if (s == null || !s.running || w == null) return null;
        long now = SystemClock.elapsedRealtime();
        synchronized (s.notes) {
            if (s.handId != null) return null; // (a hand-over under way will say it, or give it back)
            String r = w.reminder(now);
            if (r != null) {
                w.reminderDelivered();
                w.handed(now);
                return r;
            }
            return w.takeNearLimitNotice(now, from -> WaitTimes.CARDS.working(chat, from, now));
        }
    }

    void notePhonePricePage(String chat, boolean opening, String requested, boolean opened,
                            String actual, String pageText) {
        SearchWatch w = activeSearch(byId(chat), chat, McpServer.CALLER_RUN.get());
        if (w == null) return;
        if (opening) w.phoneOpen(requested, opened);
        if (pageText != null) w.phonePageRead(actual, pageText);
    }

    /** First shop page with a price: the agent says that result now. Null when this screen is not that page. */
    String takeFirstShop(String chat, String screen) {
        return firstShopForRun(byId(chat), chat, McpServer.CALLER_RUN.get(), screen);
    }

    static String firstShopForRun(Sessions.Session s, String chat, String run, String screen) {
        SearchWatch w = activeSearch(s, chat, run);
        if (w == null || screen == null) return null;
        w.screenRead();
        return w.firstShopLine(screen);
    }

    /** Records a {@code read_shop_page} result (success or failure) on this chat's search watch (any thread). */
    void noteShopPage(String chat, ShopPage.Result res) {
        recordShopPageForRun(byId(chat), chat, McpServer.CALLER_RUN.get(), res);
    }

    /** Returns a one-line refusal if this shop already answered with an empty or robot page in this job, else null. */
    String blockedShopReply(String chat, String url) {
        SearchWatch w = activeSearch(byId(chat), chat, McpServer.CALLER_RUN.get());
        return w == null ? null : w.blockedShopReply(url);
    }

    static void recordShopPageForRun(Sessions.Session s, String chat, String run, ShopPage.Result res) {
        SearchWatch w = activeSearch(s, chat, run);
        if (w != null && res != null) w.recordShopPage(res);
    }

    /** Enforces at most three short question cards in one shopping job (hands-on steps are not counted). */
    String claimPreSearchAsk(String chat, boolean handsOn) {
        SearchWatch w = activeSearch(byId(chat), chat, McpServer.CALLER_RUN.get());
        return w == null ? null : w.claimPreSearchAsk(handsOn);
    }

    /** Gives the AI the ask-storage instruction once before the first shop search or page read when storage is missing. */
    String takeStorageHint(String chat) {
        SearchWatch w = activeSearch(byId(chat), chat, McpServer.CALLER_RUN.get());
        return w == null ? null : w.takeStorageHint();
    }

    /** Handles variant-aware {@code show_prices(items, choice, other_variants)} (any thread). */
    String showPrices(String chat, JSONArray items, String choice, JSONArray otherVariants) {
        return showPricesForRun(byId(chat), chat, McpServer.CALLER_RUN.get(), items, choice, otherVariants,
                null, null, ShopPage.SEARCH_PAGE_NOTE);
    }

    String showPrices(String chat, JSONArray items, String choice, JSONArray otherVariants,
                      ShopPage.ProductChecker checker, java.util.function.BooleanSupplier stopped,
                      String searchPageNote) {
        return showPricesForRun(byId(chat), chat, McpServer.CALLER_RUN.get(), items, choice, otherVariants,
                checker, stopped, searchPageNote);
    }

    static String showPricesForRun(Sessions.Session s, String chat, String run, JSONArray items) {
        SearchWatch w = activeSearch(s, chat, run);
        if (w == null) return "Refused: no active job in this chat.";
        return w.showPrices(items);
    }

    static String showPricesForRun(Sessions.Session s, String chat, String run, JSONArray items,
                                   String choice, JSONArray otherVariants) {
        return showPricesForRun(s, chat, run, items, choice, otherVariants, null, null, ShopPage.SEARCH_PAGE_NOTE);
    }

    static String showPricesForRun(Sessions.Session s, String chat, String run, JSONArray items,
                                   String choice, JSONArray otherVariants,
                                   ShopPage.ProductChecker checker, java.util.function.BooleanSupplier stopped,
                                   String searchPageNote) {
        SearchWatch w = activeSearch(s, chat, run);
        if (w == null) {
            if (s != null && s.search != null && !s.search.isUserStopped() && s.search.halting()) {
                s.search.recordProposedItems(items);
            }
            return "Refused: no active job in this chat.";
        }
        return w.showPrices(items, choice, otherVariants, checker, stopped, searchPageNote);
    }

    /** Consumes the one-shop, one-job browser allow granted when the user tapped "Check <shop> in the browser". */
    synchronized boolean consumeShopBrowserAllow(String chat, String site) {
        Sessions.Session s = byId(chat);
        if (!runLive(s, chat, McpServer.CALLER_RUN.get())) return false;
        if (site == null || site.isEmpty() || !site.equals(s.shopBrowserOnceSite)) return false;
        s.shopBrowserOnceSite = null;
        return true;
    }

    /** Elapsed time (elapsedRealtime) when the current request started in this chat, or 0 if not running. */
    long requestStartElapsed(String chat) {
        Sessions.Session s = byId(chat);
        return s != null && s.running ? s.runFrom : 0L;
    }

    /** App package in front when the current request started in this chat, or null. */
    String requestStartApp(String chat) {
        Sessions.Session s = byId(chat);
        return s != null && s.running ? s.runStartApp : null;
    }

    /** Marks {@code pkg} as an app Maya itself opened during this job so it never counts as the user's app. */
    void noteMayaOpenedApp(String chat, String pkg) {
        if (pkg == null || pkg.isEmpty() || app.getPackageName().equals(pkg)) return;
        Sessions.Session s = byId(chat);
        if (s != null && s.running) {
            s.mayaOpenedApps.add(pkg);
            if (s.returnToChat != null) s.returnToChat.appUsed = pkg;
        }
    }

    /** Marks {@code pkg} on running real-screen chats when Maya's own leave brings another app to front. */
    void noteMayaOpenedAppOnScreen(String pkg) {
        if (pkg == null || pkg.isEmpty() || app.getPackageName().equals(pkg)) return;
        for (Sessions.Session s : sessions.all) {
            if (s.running && !s.background && !Background.on(app, s.id)) s.mayaOpenedApps.add(pkg);
        }
    }

    /** True when Maya itself opened {@code pkg} during this job. */
    boolean mayaOpenedApp(String chat, String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        Sessions.Session s = byId(chat);
        return s != null && s.running && s.mayaOpenedApps.contains(pkg);
    }

    /**
     * Sends a persistent shop-choice row's sentence as the user's own new message in {@code ses}, marked by kind as a
     * shopping look-up. Each button is one-shot (cannot be pressed twice); "Check <shop> in the browser" grants browser
     * permission for that shop in that one job (including across SendGate replay).
     */
    String sendShopChoice(Sessions.Session ses, Sessions.Msg msg, boolean checkInBrowser) {
        if (ses == null || msg == null || msg.shopChoice == null) return null;
        if (busy(ses)) return app.getString(R.string.maya_chat_busy_change);
        ShopPage.ChoiceRow row = msg.shopChoice;
        if (checkInBrowser ? !row.claimCheck() : !row.claimOther()) return null;
        String sentence = checkInBrowser ? row.checkLabel() : ShopPage.ChoiceRow.TRY_ANOTHER;
        String prevAllow = ses.shopBrowserOnceSite;
        if (checkInBrowser) ses.shopBrowserOnceSite = row.site;
        boolean prevLookUp = sendingShopLookUp;
        String prevSite = sendingShopBrowserSite;
        sendingShopLookUp = true;
        sendingShopBrowserSite = checkInBrowser ? row.site : null;
        String err;
        try {
            err = sendFromUser(ses, sentence, null, null, null);
        } finally {
            sendingShopLookUp = prevLookUp;
            sendingShopBrowserSite = prevSite;
        }
        if (err != null) {
            if (checkInBrowser) {
                row.unclaimCheck();
                ses.shopBrowserOnceSite = prevAllow;
            } else {
                row.unclaimOther();
            }
            return err;
        }
        sessions.save(ses);
        changed();
        return null;
    }

    /** First priced shop page from {@code read_shop_page}: say that result now, once. */
    String takeFirstShopPage(String chat, ShopPage.Result res) {
        return firstShopPageForRun(byId(chat), chat, McpServer.CALLER_RUN.get(), res);
    }

    static String firstShopPageForRun(Sessions.Session s, String chat, String run, ShopPage.Result res) {
        SearchWatch w = activeSearch(s, chat, run);
        if (w == null || res == null || !res.ok) return null;
        return w.firstShopLine(res.text);
    }

    /**
     * The user's notes (and, when due, the one search reminder) for Claude Code's or OpenCode's step hook:
     * "id\ntext", or "" when there are none, the run was stopped, or some are on their way already. They stay Maya's
     * (handId) until the hook says it handed them over (notesHanded); else they come back after HAND_MS or at the
     * run's end. Any thread.
     */
    String handNotes(String chat) {
        Sessions.Session s = byId(chat);
        if (s == null || !s.running || "stopped".equals(s.outcome)) return "";
        String id, text;
        synchronized (s.notes) {
            if (s.handId != null) return "";
            boolean has = !s.notes.isEmpty();
            SearchWatch w = s.search;
            String reminder = w == null ? null : w.reminder(SystemClock.elapsedRealtime());
            if (!has && reminder == null) return "";
            byte[] b = new byte[12];
            new java.security.SecureRandom().nextBytes(b);
            StringBuilder h = new StringBuilder();
            for (byte x : b) h.append(String.format("%02x", x));
            id = h.toString();
            s.handId = id;
            s.handNotes = new ArrayList<>(s.notes);
            s.handMsgs = new ArrayList<>(s.noteMsgs);
            s.handHadReminder = reminder != null;
            String joined = android.text.TextUtils.join("\n", s.notes);
            text = has ? Tools.noteText(Untrusted.updateMark(chat), joined) : "";
            if (reminder != null) text = text.isEmpty() ? reminder : text + "\n\n" + reminder;
            s.notes.clear();
            s.noteMsgs.clear();
        }
        main.postDelayed(() -> {
            synchronized (s.notes) {
                if (id.equals(s.handId)) restoreHand(s);
            }
        }, HAND_MS);
        return id + "\n" + text;
    }

    /**
     * The hook takes the notes it was given (handNotes), before it hands them over: true while they are still its to
     * hand (the same id, not given back, the run not stopped), and again for the same id after that, so a repeat of
     * the request changes nothing. False and the hook says nothing: they came back to the chat. Any thread.
     */
    boolean notesHanded(String chat, String id) {
        Sessions.Session s = byId(chat);
        if (s == null || id == null || id.isEmpty()) return false;
        final boolean passed;
        synchronized (s.notes) {
            if (id.equals(s.handedId)) return true;
            if (!id.equals(s.handId) || !s.running || "stopped".equals(s.outcome)) return false;
            passed = s.handNotes != null && !s.handNotes.isEmpty();
            SearchWatch w = s.search;
            if (s.handHadReminder && w != null) {
                w.handed(SystemClock.elapsedRealtime());
                w.reminderDelivered();
            }
            s.handedId = id;
            s.handId = null;
            s.handNotes = null;
            s.handMsgs = null;
            s.handHadReminder = false;
        }
        if (passed) main.post(() -> {
            if (sessions.find(s.id) != s) return; // (deleted meanwhile: a line would bring it back)
            add(s, Bubble.Kind.STEP, app.getString(R.string.hub_note_passed));
            changed();
        });
        return true;
    }

    /** Notes on their way that never arrived go back to the front of the chat's notes. Holding s.notes. */
    private static void restoreHand(Sessions.Session s) {
        if (s.handId == null) return;
        s.notes.addAll(0, s.handNotes);
        s.noteMsgs.addAll(0, s.handMsgs);
        s.handId = null;
        s.handNotes = null;
        s.handMsgs = null;
        s.handHadReminder = false;
    }

    /**
     * Text for the bubble's status pill, or null for none: what the chat screen's line says for the chat it is about
     * (without the clock: the pill isn't painted each second), and how many chats work when more than one does.
     */
    String pillText() {
        if (runningCount() == 0) return flash;
        Sessions.Session chat = pillChat(), busy = chat == null ? null : WorkLine.busyMember(this, chat);
        String st;
        if (chat != null && (chat.running || busy != null)) { // (when the chat screen shows its line)
            st = WorkLine.words(app, this, chat, WorkLine.line(app, chat, busy), false, WorkLine.crew(this, chat));
        } else { // a sub-agent at work for a chat that isn't: its own step
            Sessions.Session latest = latestWorking();
            st = latest == null || latest.status.isEmpty() ? app.getString(R.string.chat_working) : latest.status;
        }
        int n = runningChats();
        return n > 1 ? app.getResources().getQuantityString(R.plurals.hub_pill_chats, n, n, st) : st;
    }

    /** How many of the user's chats work: one with its sub-agents or its team's members at work counts once. */
    private int runningChats() {
        java.util.Set<Sessions.Session> chats = new java.util.HashSet<>();
        for (Sessions.Session s : sessions.all) if (s.running) chats.add(topChat(s));
        return chats.size();
    }

    /** The chat the user talks to that s works for: s itself, or the one up from a sub-agent or a team's member. */
    Sessions.Session topChat(Sessions.Session s) {
        for (int i = 0; !s.parent.isEmpty() && i < 8; i++) {
            Sessions.Session p = sessions.find(s.parent);
            if (p == null) break;
            s = p;
        }
        return s;
    }

    /**
     * The chat the pill's text is about (see pillText), or null: the working chat with the latest step (a sub-agent's
     * step: the chat it works for), else the one whose reply shows.
     */
    Sessions.Session pillChat() {
        Sessions.Session latest = latestWorking();
        if (latest == null) return flash != null && sessions.all.contains(flashChat) ? flashChat : null;
        Sessions.Session parent = latest.parent.isEmpty() ? null : sessions.find(latest.parent);
        return parent != null ? parent : latest;
    }

    /** The working chat or sub-agent with the latest step: the one whose status the pill shows. */
    private Sessions.Session latestWorking() {
        Sessions.Session latest = null;
        for (Sessions.Session s : sessions.all)
            if (s.running && (latest == null || s.lastEventAt > latest.lastEventAt)) latest = s;
        return latest;
    }

    boolean anyUnread() {
        return sessions.anyUnread();
    }

    private void flash(Sessions.Session ses, String reply) {
        flashChat = ses;
        final String text = Ui.linkText(reply).replace('\n', ' ');
        flash = text.length() > 60 ? text.substring(0, 59) + "…" : text;
        final String mine = flash;
        main.postDelayed(() -> {
            if (mine.equals(flash)) {
                flash = null;
                flashChat = null;
                changed();
            }
        }, 8000);
    }

    /** After its run a background chat's screen stays this long (for a follow-up, or Show on my screen), then closes. */
    private static final long BACKGROUND_RELEASE_MS = 60_000;

    private ReturnToChat.Run pendingReturn;

    private ReturnToChat.Surface returnSurface(Sessions.Session ses) {
        if (replayingFromGate && replayingReturnSurface != null) return replayingReturnSurface;
        MayaService svc = MayaService.get();
        Bubble bubble = svc == null ? null : svc.bubble();
        return ReturnToChat.surface(bubble != null && bubble.showingChat(ses), viewing(ses),
                Screen.current() instanceof MayaHomeActivity);
    }

    ReturnToChat.Run returnRun(String chat, String token) {
        Sessions.Session ses = byId(chat);
        return runLive(ses, chat, token) ? ses.returnToChat : null;
    }

    /** A touch on Maya's own card is an answer to Maya, not the owner using the phone: the job may still return. */
    void cardAnswered(Sessions.Session ses) {
        ReturnToChat.Run run = ses.returnToChat;
        if (run != null) run.actionAt = SystemClock.uptimeMillis();
    }

    private void returnAfterRun(Sessions.Session ses) {
        ReturnToChat.Run run = ses.returnToChat;
        ses.returnToChat = null;
        MayaService svc = MayaService.get();
        if (run == null || svc == null) return;
        AutoPause pause = svc.autoPauser();
        if (sessions.find(run.chat) != ses) return;
        Bubble bubble = svc.bubble();
        if (run.surface == ReturnToChat.Surface.PANEL ? bubble != null && bubble.showingChat(ses) : onScreen(ses)) return;
        pendingReturn = run;
        String front = svc.frontAppPkg();
        boolean otherApp = run.appUsed != null && front != null && !LeaveSpeech.systemBox(front)
                && (front.equals(run.appUsed) || front.equals(ses.runStartApp) || ses.mayaOpenedApps.contains(front));
        boolean otherJob = Background.outsideWorkingOnRealScreen() || sessions.all.stream().anyMatch(s ->
                s != ses && s.running && !Background.on(app, s.id)
                        && s.realPhoneAt > 0 && s.realPhoneAt >= s.otherToolAt);
        ReturnToChat.Run destination = ReturnToChat.automatic(run, otherApp, run.hidden || ses.background, run.ownerStopped,
                HandBack.taken() || svc.paused() || svc.controlRevoked() != null || run.takeovers != HandBack.takeovers(),
                pause.lastReturnTouch() >= run.actionAt || svc.lastOtherAppElapsed() > run.ownerSwitch,
                pause.personOnCall(), Triggers.locked(app), otherJob,
                run.openOnly || (front != null && front.equals(run.ownerStepApp)));
        if (destination != null) openRunChat(svc, destination, false);
    }

    boolean openPendingRunChat(MayaService svc, boolean fromPill) {
        ReturnToChat.Run run = pendingReturn;
        if (run == null) return false;
        Sessions.Session target = sessions.find(run.chat);
        if (fromPill && (target == null || pillChat() != target)) return false;
        if (target == null) pendingReturn = null;
        else openRunChat(svc, run, true);
        return true;
    }

    private void openRunChat(MayaService svc, ReturnToChat.Run run, boolean ownerTap) {
        Sessions.Session ses = sessions.find(run.chat);
        if (ses == null || Triggers.locked(app) || !ownerTap && HandBack.taken()) return;
        Bubble bubble = svc.bubble();
        if (!ownerTap && bubble != null && bubble.confirming()) return;
        if (run.surface == ReturnToChat.Surface.PANEL) {
            if (bubble != null && bubble.showRunChat(ses) && pendingReturn == run) pendingReturn = null;
            return;
        }
        // Give Back the app in front now, including when another Maya chat was already open in its own task.
        android.content.Intent intent = new android.content.Intent(svc, ChatActivity.class).putExtra("id", run.chat).addFlags(
                android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_MULTIPLE_TASK
                        | android.content.Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS);
        try {
            HandBack.act();
            if (ownerTap || !HandBack.taken()) svc.startActivity(intent);
        } catch (RuntimeException ignored) {
            // Keep the one-tap destination if Android refused to bring the chat forward.
        }
    }

    private void startRun(Sessions.Session ses) {
        startRun(ses, null);
    }

    private void startRun(Sessions.Session ses, SearchWatch keepSearch) {
        foldThought(ses); // (one an earlier run left open, which never said it ended)
        dropLiveReply(ses);
        GraceRules.Job.clear();
        ses.running = true;
        ses.stepsShown.clear();
        ses.stepsReported.clear();
        ses.phoneToolAt = 0; // (what its earlier run did says nothing about this one)
        ses.realPhoneAt = 0;
        ses.cmd = null;
        ses.streamAt = ses.runFrom = SystemClock.elapsedRealtime();
        if (keepSearch == null) {
            ses.mayaOpenedApps.clear();
            MayaService svc = MayaService.get();
            String front = svc != null ? svc.frontAppPkg() : null;
            if (front == null && onScreen(ses)) front = app.getPackageName();
            ses.runStartApp = front;
        }
        ses.open.clear();
        ses.seenSoon.clear();
        ses.phoneStep = false;
        ses.autoSkip = false;
        ses.failedSoon.clear();
        ses.otherToolAt = 0;
        ses.outcome = null;
        runEndCause.remove(ses.id);
        ses.gotText = false;
        ses.lastReply = "";
        ses.lastEventAt = SystemClock.elapsedRealtime();
        ses.runId++;
        ses.gaveUp = null;
        ses.autoRun = ses.autoHold = false; // (set by Auto's own sends, after this)
        ses.runSteps = 0;
        ses.status = app.getString(R.string.hub_got_it); // shown at once, no AI call; replaced by first step or answer
        ses.runLog.clear();
        ses.runErrors.clear();
        ses.heldErrors.clear();
        ses.runStartedAt = System.currentTimeMillis();
        ses.handHadReminder = false;
        SearchWatch watch = keepSearch != null ? keepSearch
                : (ses.parent.isEmpty() && ses.member.isEmpty()
                        ? new SearchWatch(lastUserPrompt(ses), ses.runFrom, ses.shopLookUpRun,
                                ses.search, SystemClock::elapsedRealtime)
                        : null);
        ses.search = watch;
        Tools.runStarted(ses.id);
        StepLog.runStarted(app, ses);
        Prefs.setBusy(app, ses.id, true);
        ses.textAt = 0;
        ses.answerTurn = false;
        if (keepSearch == null) ses.answerRetries = 0;
        if (keepSearch == null && watch != null) watchSearch(ses, ses.runId);
    }

    /** How often a watched look-up is checked: by the clock, so it also comes while a page read hangs. */
    private static final long SEARCH_TICK_MS = 5_000;
    /** A reply that was still being written this long ago isn't cut into. */
    private static final long WRITING_MS = 10_000;

    private void watchSearch(Sessions.Session ses, int runId) {
        main.postDelayed(() -> {
            SearchWatch w = ses.search;
            if (!ses.running || ses.runId != runId || w == null || ses.outcome != null) return;
            // A team's, routine's or schedule's run goes its own way.
            if (ses.team != null || ses.schedule != null || ses.scheduledRun || ruleRuns.contains(ses.id)) return;
            MayaService svc = MayaService.get();
            long now = SystemClock.elapsedRealtime();
            boolean held = MayaService.cardWaiting(ses.id) || TakeOver.active(ses.id) || svc != null && svc.paused()
                    || ses.textAt > 0 && now - ses.textAt < WRITING_MS;
            Providers.P lp = Providers.of(Models.effective(ses));
            boolean onPhone = lp != null && OnPhone.ID.equals(lp.id);
            boolean writingPrices = w.waitingToAttachPrices()
                    && (ses.liveMsg != null || ses.textAt > 0 && ses.textAt >= w.priceListReadyAt());
            if (w.readyPricesSilent(held, writingPrices, ses.lastEventAt, from -> WaitTimes.CARDS.working(ses.id, from, now))) {
                String list = w.postReadyPrices();
                if (list != null) {
                    showUnattachedPrices(ses, w, list);
                    haltForAnswer(ses);
                    return;
                }
            }
            if (Lite.on(ses)) {
                watchSearch(ses, runId);
                return; // Lite has no separate answer turn.
            }
            boolean timeUp = !held && !writingPrices && w.wrapUpDue(now, from -> WaitTimes.CARDS.working(ses.id, from, now));
            boolean silent = !Relay.waiting(ses.id) && SearchWatch.shouldSilenceWrap(held || writingPrices, onPhone, w, now, ses.lastEventAt,
                    from -> WaitTimes.CARDS.working(ses.id, from, now));
            if (silent) w.markAiSilent();
            if (timeUp || silent) haltForAnswer(ses);
            else watchSearch(ses, runId);
        }, SEARCH_TICK_MS);
    }

    /** Ends the run without a word of it in the chat; its end starts the answer turn (see answerTurn). */
    private void haltForAnswer(Sessions.Session ses) {
        ses.search.halt();
        try {
            Helper.run(app, "stop", ses.id, McpServer.stopTag(ses.id));
        } catch (Exception ignored) {
            // the helper may already be gone; the answer or the finds so far still follow
        }
        ses.outcome = "stopped";
        ses.status = app.getString(R.string.hub_answering_now);
        final int id = ses.runId;
        main.postDelayed(() -> { // (a run that can no longer say it ended, see stop)
            if (!ses.running || ses.runId != id) return;
            ses.running = false;
            ses.status = "";
            if (!sessions.all.contains(ses)) return;
            if (!answerTurn(ses)) {
                SearchWatch w = ses.search;
                if (w != null && w.needsWrap()) wrapUpFinds(ses);
                else {
                    runEnded(ses);
                    jobEnded(ses, false);
                }
            }
            changed();
        }, HALT_MS);
        changed();
    }

    private static final long HALT_MS = 15_000;

    /**
     * The halted run has ended: one more turn in the same session, without tools, answers from what was found. False
     * when this run wasn't halted, or nothing is to follow: it then ends as any run does.
     */
    private boolean answerTurn(Sessions.Session ses) {
        SearchWatch watch = ses.search;
        if (watch == null || !watch.halting()) return false;
        if (watch.hasAppFallback()) return false;
        if (AgentUpdates.updating(ses.backend)) return false;
        FreeModels.Selection sel = "opencode".equals(ses.backend) ? resolveOpenCodeBeforeStart(ses, false, "") : null;
        if (sel != null && !sel.allowed()) return false;
        String runModel = sel != null ? sel.model : model(app, ses);
        if (OpenRouterSetup.refusal(app, ses.backend, runModel) != null) return false;
        ses.outcome = null; // (the halt was Maya's: no "Stopped")
        if (!watch.takeAnswerTurn()) return false;
        ses.autoRun = ses.autoHold = false;
        ses.heldErrors.clear();
        ses.runErrors.clear();
        final long from = ses.runFrom;
        runEnded(ses, true); // (not the request's end: nothing is told)
        final List<String> notes;
        final List<Sessions.Msg> heard;
        synchronized (ses.notes) {
            restoreHand(ses);
            notes = new ArrayList<>(ses.notes);
            heard = new ArrayList<>(ses.noteMsgs);
            ses.notes.clear();
            ses.noteMsgs.clear();
        }
        final int[] run = {-1};
        try {
            Helper.runFor(app, ses.id, code -> main.postDelayed(() -> helperGone(ses, run[0], code), HELPER_GONE_MS),
                    "ask", ses.id, ses.backend, devArg(ses),
                    SearchWatch.answerPrompt(android.text.TextUtils.join("\n", notes).replace(SPOKEN_ROOM, "")), runModel,
                    "", ses.effort, "", "", ses.folder, ses.incognito ? "incognito" : "", "answer");
        } catch (Exception e) {
            synchronized (ses.notes) {
                ses.notes.addAll(0, notes);
                ses.noteMsgs.addAll(0, heard);
            }
            return false;
        }
        for (Sessions.Msg m : heard) m.heard = true;
        startRun(ses, watch); // wrap stays due until this turn gives text or wrapUpFinds closes it
        run[0] = ses.runId;
        ses.answerTurn = true;
        Tools.answering(ses.id);
        // one request to the user: its time runs on from the start, and only the end says how long it took
        ses.runFrom = from;
        for (Sessions.Msg m : ses.messages) if (m.madeAt >= from && m.kind == Bubble.Kind.STEP) m.ranMs = 0;
        add(ses, Bubble.Kind.STEP, app.getString(R.string.hub_answering_now));
        ses.status = app.getString(R.string.hub_answering_now);
        sessions.save(ses);
        watch(ses);
        return true;
    }

    /** The answer turn could not start: the owner still gets what was found so far, not a helper-gone fail. */
    private void wrapUpFinds(Sessions.Session ses) {
        SearchWatch w = ses.search;
        if (w != null && w.isUserStopped()) return;
        boolean pricesPosted = w != null && w.postedReadyPrices();
        String appReply = !pricesPosted && w != null && (w.shopping() || w.usedShopTools())
                ? w.buildAppFallbackReply(app.getString(R.string.shop_from_search_not_checked)) : null;
        if (w != null) {
            w.takeAnswerTurn();
            w.answered();
        }
        ses.outcome = null;
        ses.running = false;
        ses.status = "";
        if (!pricesPosted) add(ses, Bubble.Kind.MAYA, appReply != null ? appReply
                : w != null ? w.plainFallback() : SearchWatch.WRAP_UP);
        runEnded(ses);
        jobEnded(ses, false); // (an end like any: the saved list goes on from here too)
        if (!ses.member.isEmpty()) Team.reported(this, ses);
        changed();
    }

    private void showUnattachedPrices(Sessions.Session ses, SearchWatch watch, String text) {
        sessions.add(ses, Bubble.Kind.MAYA, text, null);
        ses.lastReply = text;
        ses.gotText = true;
        Sessions.Msg message = ses.messages.get(ses.messages.size() - 1);
        for (Listener listener : new ArrayList<>(listeners)) listener.onMessage(ses, message);
        String spoken = watch.spokenShopAnswer(text);
        if (SpokenAsk.aloud(app, ses) && !CodexLive.on()) Voice.speakFor(app, ses.id, spoken);
        CodexLive.agentSaid(ses, spoken);
        changed();
    }

    /**
     * A chat's run is over (finished, stopped or failed): what was allowed without asking ends with it, and in
     * long-task mode or a scheduled task's run (nobody may be watching) a notification says how it went.
     */
    private void runEnded(Sessions.Session ses) {
        runEnded(ses, false);
    }

    /**
     * handed: Auto hands the message to another route (or waits for one) because this one hit its limit: the run's
     * end isn't the task's, so what was allowed without asking stays, and nothing says it ended.
     */
    private void runEnded(Sessions.Session ses, boolean handed) {
        String relayFailure = Relay.failure(ses.id);
        Relay.end(ses.id);
        List<Work> stillOpen = new ArrayList<>(ses.open);
        dropLiveReply(ses);
        ruleRuns.remove(ses.id);
        Prefs.setBusy(app, ses.id, false);
        stepsOver(ses, "stopped".equals(ses.outcome) || "failed".equals(ses.outcome));
        Sessions.Msg lastStep = null;
        // its last step says how long the run took and how it ended, for the card its steps fold into
        for (int i = ses.messages.size() - 1; i >= 0; i--) {
            Sessions.Msg m = ses.messages.get(i);
            if (m.madeAt < ses.runFrom) break;
            if (m.kind != Bubble.Kind.STEP) continue;
            lastStep = m;
            m.ranMs = Math.max(1, WaitTimes.CARDS.working(ses.id, ses.runFrom, SystemClock.elapsedRealtime()));
            m.ranEnd = handed || ses.outcome == null ? "" : ses.outcome;
            sessions.save(ses);
            break;
        }
        if (lastStep == null && "stopped".equals(ses.outcome)) add(ses, Bubble.Kind.NOTE, app.getString(R.string.hub_stopped));
        SpeechPause.runEnded();
        StepLog.runEnded(app, ses);
        Team.releaseApps(ses.id);
        if (!ses.parent.isEmpty() && ses.member.isEmpty()) { // a sub-agent has one run: its screen closes at once
            Background.close(app, ses.id);
        } else if (ses.background) { // (a team's member is told more later, as a chat is)
            Background.rest(app, ses.id); // its apps aren't "on screen" between runs
            // and a minute later, unless the chat works again, its screen goes and its apps with it: an app left
            // there isn't on the user's screen either, and the chat kept showing it as if it still worked there
            final int run = ses.runId;
            main.postDelayed(() -> {
                if (!ses.running && ses.runId == run) {
                    Background.close(app, ses.id);
                    changed();
                }
            }, BACKGROUND_RELEASE_MS);
        }
        if (ses.schedule == null && !handed) ses.allowed.clear(); // a scheduled chat keeps them for its next scheduled run
        if (!handed) ses.shopBrowserOnceSite = null;
        if (!handed) ses.shopLookUpRun = false;
        // a team's leader ended its turn while members' answers to it came in: it carries on (see Team.carryOn)
        if (ses.team != null && ses.parent.isEmpty()) Team.carryOnSoon(this, ses);
        SearchWatch w = ses.search;
        if (!handed && !"stopped".equals(ses.outcome) && w != null && ses.parent.isEmpty()) {
            String unattached = w.consumeSilentEndReply(ses.gotText, ses.outcome);
            if (unattached != null) showUnattachedPrices(ses, w, unattached);
            for (ShopPage.ChoiceRow row : w.takeFailedShops()) {
                Sessions.Msg cm = new Sessions.Msg(Bubble.Kind.NOTE, row.label());
                cm.shopChoice = row;
                sessions.add(ses, cm);
                for (Listener l : new ArrayList<>(listeners)) l.onMessage(ses, cm);
            }
        }
        boolean narrated = !handed && narrateEndedRun(ses, relayFailure, stillOpen);
        if (narrated && lastStep != null && !"failed".equals(lastStep.ranEnd)) {
            lastStep.ranEnd = "failed";
            sessions.save(ses);
        }
        if (!handed) {
            returnAfterRun(ses);
            ses.runStartApp = null;
            ses.mayaOpenedApps.clear();
        }
        if (!handed) CodexLive.agentDone(ses, narrated ? null : ses.outcome, narrated || !ses.lastReply.isEmpty());
        if (!handed) switchSoon(ses);
        // a repeating quiet scheduled run that found nothing new ends without a notification (a failed one, or a
        // one-time check, always says so)
        boolean quiet = QuietCheck.staysQuiet(ses.quietRun, ses.quietSaid, ses.outcome == null, ses.oneTimeCheck);
        // nobody is looking: the phone is locked, or the chat worked in the background and isn't the one on screen.
        // Then its end is a notification too, as for a long task's or a scheduled one's
        boolean away = Triggers.locked(app) || (ses.background && !viewing.contains(ses));
        // (a helper's end is its parent's business: no notification)
        // (a scheduled turn of a team's leader whose team isn't done: its end is told when the team is, see Team.carryOn)
        boolean teamGoesOn = ses.scheduledRun && ses.parent.isEmpty() && Team.moreToCome(this, ses);
        ses.carryScheduled = teamGoesOn;
        ses.carryQuiet = teamGoesOn && ses.quietRun;
        ses.carryQuietSaid = teamGoesOn && quiet; // (a quiet run that said "no news": its end isn't told later either)
        if ((ses.awake || ses.scheduledRun || away) && !quiet && ses.parent.isEmpty() && !teamGoesOn && !handed) KeepAwake.notifyEnded(app, ses);
        ses.scheduledRun = false;
        ses.quietRun = false;
        ses.quietSaid = false;
        ses.oneTimeCheck = false;
        boolean linuxGo;
        synchronized (linuxCarry) {
            linuxGo = linuxCarry.remove(ses.id);
        }
        // the person turned Linux tools on while this turn ran: after it ended cleanly, Maya's own message carries
        // the waiting job on (once; not after Stop or a failure)
        if (linuxGo && !handed && LinuxToolsAsk.sendAfterRun(ses.outcome) && ses.parent.isEmpty()) carryOnLinux(ses);
    }

    void add(Sessions.Session ses, Bubble.Kind kind, String text) {
        add(ses, kind, text, null);
    }

    /**
     * The agent's thinking (see maya-run): whole, a block of it; else a piece of the block coming now, which its whole
     * block replaces if one comes after (Claude Code, Copilot and Pi send both). It goes into the chat's thinking step,
     * made at its first words, which grows while the agent thinks; the next step or answer folds it (see foldThought).
     * since: the agent's event before this one, when its thinking began. Only a step: never the reply, never spoken,
     * never a notification's text, and no agent gets it back.
     */
    private void think(Sessions.Session ses, String text, boolean whole, long since) {
        if (text == null || text.isEmpty()) return;
        Sessions.Msg m = ses.thought;
        boolean made = m == null;
        if (made) {
            if (text.trim().isEmpty()) return; // (a block kept to itself comes empty: no step for it)
            m = new Sessions.Msg(Bubble.Kind.STEP, "");
            m.thought = "";
            m.thinking = true;
            long now = SystemClock.elapsedRealtime();
            m.thoughtFrom = since > 0 && since <= now ? since : now;
        }
        SearchWatch sw = ses.search;
        if (whole) {
            if (ses.thoughtFilter != null) ses.thoughtFilter.reset();
            String clean = sw != null ? sw.scrubExchange(text.trim()) : text.trim();
            if (!clean.isEmpty()) m.thoughtWhole = m.thoughtWhole.isEmpty() ? clean : m.thoughtWhole + "\n\n" + clean;
            m.thoughtLive = "";
        } else {
            ShopPage.ExchangeGuard guard = sw != null ? sw.exchangeGuard() : ShopPage.ExchangeGuard.INACTIVE;
            if (ses.thoughtFilter == null) ses.thoughtFilter = new ShopPage.LiveFilter();
            m.thoughtLive = ses.thoughtFilter.append(text, guard);
        }
        String live = m.thoughtLive.trim();
        m.thought = m.thoughtWhole.isEmpty() ? live : live.isEmpty() ? m.thoughtWhole : m.thoughtWhole + "\n\n" + live;
        m.thoughtMs = SystemClock.elapsedRealtime() - m.thoughtFrom;
        thinkingStatus(ses);
        if (!made) return; // (the chat and the bubble draw it again from the message on the change that follows)
        if (m.thought.isEmpty()) return;
        ses.thought = m;
        sessions.add(ses, m);
        for (Listener l : new ArrayList<>(listeners)) l.onMessage(ses, m);
    }

    /** The model is thinking, but keep the immediate "Got it" line until a real step or answer replaces it. */
    private void thinkingStatus(Sessions.Session ses) {
        if (!app.getString(R.string.hub_got_it).equals(ses.status)) ses.status = app.getString(R.string.hub_thinking);
    }

    /** The agent's thinking is over (a step or its answer came, or the run ended): its step folds to one line. */
    private void foldThought(Sessions.Session ses) {
        Sessions.Msg m = ses.thought;
        if (m == null) return;
        ses.thought = null;
        m.thinking = false;
        if (ses.thoughtFilter != null) {
            SearchWatch sw = ses.search;
            ShopPage.ExchangeGuard guard = sw != null ? sw.exchangeGuard() : ShopPage.ExchangeGuard.INACTIVE;
            String flushed = ses.thoughtFilter.finish(guard);
            ses.thoughtFilter.reset();
            if (!flushed.isEmpty()) {
                m.thought = m.thoughtWhole.isEmpty() ? flushed : m.thoughtWhole + "\n\n" + flushed;
            }
        }
        m.thoughtLive = "";
        sessions.save(ses);
    }

    /**
     * An engine's raw error: plain sentence in the chat (and live voice), raw text in runErrors and the private log
     * only. The error row is marked cut so what the agent said just before it isn't taken as an answer.
     */
    private String addRawError(Sessions.Session ses, String text, boolean cut) {
        if (OpenRouterModels.isNoPictureError(text)) {
            // plain message with a button to pick another model, not the raw engine error
            int n = ses.messages.size();
            String shown = app.getString(R.string.maya_model_cannot_see_pictures);
            add(ses, Bubble.Kind.NOTE, shown);
            if (ses.messages.size() <= n) return shown;
            Sessions.Msg card = ses.messages.get(ses.messages.size() - 1);
            if (card.kind == Bubble.Kind.NOTE) {
                card.noPictures = true;
                sessions.save(ses);
            }
            return shown;
        }
        if (isFreeOpenRouterModel(ses) && OpenRouterModels.isProviderOrTimeoutError(text)) {
            // quick plain message with Try again / Choose another model; never auto-switch to a paid model
            FreeModels.RunState state = FreeModels.runState(ses.id);
            String failedModel = state != null && !state.model.isEmpty() ? state.model : Models.effective(ses);
            rememberTroubleRetry(ses, failedModel, state);
            String shown = app.getString(R.string.maya_model_provider_failed);
            addModelTroubleNote(ses, shown);
            return shown;
        }
        if ("opencode".equals(ses.backend) && !ses.autoRun) {
            FreeModels.RunState state = FreeModels.runState(ses.id);
            String failedModel = state != null && !state.model.isEmpty() ? state.model : Models.effective(ses);
            long now = System.currentTimeMillis();
            if (FreeModels.isOpenCodeFreeLimitFailure(failedModel, text, FreeModels.liveEntries(app), now)) {
                // plain card with Try again / Choose another model / Add a provider; never auto-switch to a paid model
                rememberTroubleRetry(ses, failedModel, state);
                Limits.Limit lim = Limits.of("opencode", text, now);
                FreeModels.markLimited(failedModel, lim != null && lim.timed ? lim.until : 0L, now);
                FreeModels.clearChat(ses.id); // handled here: no raw error and no silent switch
                String shown = app.getString(R.string.maya_model_free_limit);
                addModelTroubleNote(ses, shown);
                return shown;
            }
        }
        String raw = text == null ? "" : text;
        if (recordRunError(ses, raw)) return null; // (held back while Auto tries: see add)
        if (cut) {
            runEndCause.putIfAbsent(ses.id, app.getString(errorMessage(PlainError.kind(raw))));
            return null;
        }
        return showPlainError(ses, raw, cut);
    }

    /** Maya's own error sentence: shown word for word; rawForErrors keeps the engine's words for Auto/FreeModels. */
    private String addOwnError(Sessions.Session ses, String shown, String rawForErrors, boolean cut) {
        if (recordRunError(ses, rawForErrors)) return null;
        String text = shown == null ? app.getString(R.string.hub_something_wrong) : shown;
        if (cut) {
            runEndCause.putIfAbsent(ses.id, text);
            return null;
        }
        showErrorText(ses, text, cut);
        return text;
    }

    private static final String ENDED_RUN = "[Previous Maya run] ";
    private final java.util.Map<String, String> runEndCause = new java.util.HashMap<>();

    private static String endedRunPrompt(FreeModels.ContinuationRecord earlier, boolean resume, String request) {
        return earlier.doneSummary + "\n\nThe unfinished request was:\n" + earlier.originalPrompt
                + "\n\nIf the user asks why it stopped, answer that question. If asked to continue, check the steps "
                + "already taken and finish the remaining work without repeating actions.\n\n"
                + (resume ? "The user asked you to go on." : request);
    }

    private void rememberEndedRun(Sessions.Session ses, String reason) {
        if (ses.hasPendingContinuation() || !ses.parent.isEmpty()) return;
        FreeModels.RunState run = FreeModels.runState(ses.id);
        String prompt = run != null && !run.prompt.trim().isEmpty() ? run.prompt : lastUserPrompt(ses);
        if (prompt.isEmpty()) return;
        ses.pendingContModel = Models.effective(ses);
        ses.pendingContPrompt = prompt;
        String steps = clipStart(stepText(ses), STEPS_MAX);
        ses.pendingContDone = ENDED_RUN + reason
                + (steps.isEmpty() ? "\nNo steps were recorded." : "\nCheck this activity before continuing:\n" + steps);
        sessions.save(ses);
    }

    private boolean narrateEndedRun(Sessions.Session ses, String relayFailure, List<Work> stillOpen) {
        String cause = runEndCause.remove(ses.id);
        if ("stopped".equals(ses.outcome)) return false;
        if (ses.outcome == null && (ses.gotText || !ses.lastReply.isEmpty() || ses.quietSaid)) return false;
        if (ses.outcome != null && !"failed".equals(ses.outcome)) return false;
        int completed = 0;
        String latest = "";
        for (int i = ses.messages.size() - 1; i >= 0; i--) {
            Sessions.Msg msg = ses.messages.get(i);
            if (msg.madeAt < ses.runFrom) break;
            if (msg.modelTrouble || msg.freeLimit) return false; // the limit or provider card already spoke for this run
            Work w = msg.work;
            if (w == null || w.running || w.failed || w.draft || stillOpen.contains(w)) continue;
            completed++;
            if (latest.isEmpty()) {
                LiveProgress.Step step = LiveProgress.describe(w.id, w.kind, w.tool, w.past, w.now, w.sub,
                        w.detail("url"), w.detail("out"), false, false);
                if (step != null) latest = step.past.toLowerCase(java.util.Locale.ROOT);
                else if ("read_screen".equals(w.tool)) latest = "read the screen";
                else if ("screenshot".equals(w.tool)) latest = "took a screenshot";
            }
        }
        ses.outcome = "failed";
        String reason = relayFailure != null ? relayFailure : ses.gaveUp != null ? ses.gaveUp : cause;
        if (reason == null) reason = "The agent ended without an answer.";
        rememberEndedRun(ses, reason);
        String done = completed == 0 ? "I couldn’t finish any steps" : !latest.isEmpty() && completed == 1
                ? "I " + latest : "I finished " + completed + (completed == 1 ? " step" : " steps");
        String why = RelayStep.NO_START.equals(relayFailure) ? "the AI service sent nothing after three tries"
                : relayFailure != null || ses.gaveUp != null ? "the AI service went quiet"
                : failureClause(cause);
        String line = done + ", and " + why + " before I could finish your request, so say “go on” to continue.";
        showErrorText(ses, line, true);
        CodexLive.agentSaid(ses, line);
        return true;
    }

    private String failureClause(String cause) {
        if (cause == null) return "the run ended early";
        if (cause.equals(app.getString(R.string.maya_error_no_internet))) return "the internet connection failed";
        if (cause.equals(app.getString(R.string.maya_error_sign_in))) return "the AI service asked you to sign in again";
        if (cause.equals(app.getString(R.string.maya_error_limit))) return "the AI service reached a limit";
        if (cause.equals(app.getString(R.string.maya_error_tool_refused))) return "a tool was refused";
        if (cause.startsWith(app.getString(R.string.hub_helper_gone))) return "the process running the AI stopped";
        if (cause.equals(app.getString(R.string.maya_error_generic))) return "the run ended early";
        String first = cause.split("[.!?](?:\\s|$)", 2)[0].trim();
        return first.isEmpty() ? "the run ended early" : first.replaceFirst("^The ", "the ").replaceFirst("^This ", "this ");
    }

    /** Keeps the raw engine error for Auto and FreeModels (limits and the like), unchanged. True when held back. */
    private boolean recordRunError(Sessions.Session ses, String raw) {
        if (!(ses.autoRun || "opencode".equals(ses.backend))) return false;
        ses.runErrors.add(raw);
        if (ses.autoRun && ses.autoHold) {
            ses.heldErrors.add(raw);
            return true;
        }
        return false;
    }

    /** Shows one plain sentence for a raw run error; the raw text stays in the log and runErrors only. */
    private String showPlainError(Sessions.Session ses, String raw, boolean cut) {
        String shown = app.getString(errorMessage(PlainError.kind(raw)));
        showErrorText(ses, shown, cut);
        return shown;
    }

    /** Adds the one error row (deduplicated in a run) and marks the run cut when asked. */
    private void showErrorText(Sessions.Session ses, String shown, boolean cut) {
        Sessions.Msg last = ses.messages.isEmpty() ? null : ses.messages.get(ses.messages.size() - 1);
        if (last != null && last.kind == Bubble.Kind.ERROR && last.madeAt >= ses.runFrom && shown.equals(last.text))
            return; // (the same failure said twice: result and helper's last words)
        int n = ses.messages.size();
        add(ses, Bubble.Kind.ERROR, shown, null, false);
        if (!cut || ses.messages.size() <= n) return;
        Sessions.Msg m = ses.messages.get(ses.messages.size() - 1);
        if (m.kind != Bubble.Kind.ERROR) return;
        m.cut = true;
        sessions.save(ses);
    }

    private static int errorMessage(PlainError.Kind kind) {
        switch (kind) {
            case TOOL_REFUSED: return R.string.maya_error_tool_refused;
            case NO_INTERNET: return R.string.maya_error_no_internet;
            case SIGN_IN: return R.string.maya_error_sign_in;
            case LIMIT: return R.string.maya_error_limit;
            default: return R.string.maya_error_generic;
        }
    }

    /** A step of the agent's, with what is known of it (see Work); null: its line alone. */
    private void addStep(Sessions.Session ses, String text, Work w) {
        Sessions.Msg m = new Sessions.Msg(Bubble.Kind.STEP, text);
        m.work = w;
        if (w != null) {
            ses.open.add(w);
            // the details of a long run's earlier steps are in their files; an incognito chat's go (a few are enough)
            ses.recent.add(w);
            while (ses.recent.size() > KEEP_DETAILS) ses.recent.remove(0).drop();
        }
        sessions.add(ses, m);
        for (Listener l : new ArrayList<>(listeners)) l.onMessage(ses, m);
    }

    /** How many of a chat's latest steps keep their details in memory. */
    private static final int KEEP_DETAILS = 40;

    /**
     * A step's result came: the model has written all of its message, so a step still being written in it never came
     * whole (its stream was cut and asked again, under another id). It goes, with its line: left open, it said "Writing
     * a.txt" all run, kept the waiting line away, and ended as "Not finished" in a run that went well.
     */
    private void dropDrafts(Sessions.Session ses, String id) {
        boolean any = false;
        for (Work d : new ArrayList<>(ses.open)) {
            if (!d.draft || d.id.equals(id)) continue;
            d.running = false; // (ended: what still looks at it, a step on the whole screen, stops)
            ses.open.remove(d);
            ses.recent.remove(d);
            ses.typing.remove(d.id);
            for (int i = ses.messages.size() - 1; i >= 0; i--) {
                if (ses.messages.get(i).work != d) continue;
                ses.messages.remove(i);
                any = true;
                break;
            }
        }
        if (!any) return;
        ses.removals++;
        sessions.saveSoon(ses);
        changed();
    }

    /** What a step came to, or (live) its output so far. */
    private void result(Sessions.Session ses, String id, String text, boolean failed, long ms, String diff, boolean live) {
        if (id.isEmpty()) return;
        boolean shopNotRead = !live && text != null && text.trim().startsWith("Could not be read");
        boolean stepFailed = failed || shopNotRead;
        SearchWatch sw = ses.search;
        if (!live && sw != null) {
            sw.pageResult(id, stepFailed);
            if (!stepFailed) {
                for (Work w : ses.open) {
                    if (!id.equals(w.id)) continue;
                    if (screenReadTool(w.tool)) sw.screenRead();
                    String low = w.tool == null ? "" : w.tool.toLowerCase(java.util.Locale.ROOT);
                    if ("websearch".equals(low) || "web_search".equals(low) || "web-search".equals(low)) {
                        sw.recordSearchUrls(text);
                    }
                    if (low.contains("search") || low.contains("fetch") || low.contains("browse") || low.contains("open_url")) {
                        sw.noteFactText(low, text);
                    }
                    break;
                }
            }
        }
        for (Work w : new ArrayList<>(ses.open)) {
            if (!id.equals(w.id)) continue;
            if (live) {
                w.soFar(text);
                return;
            }
            w.done(text, ShopPage.TOOL.equals(w.tool) ? stepFailed : failed, ms, diff);
            ses.open.remove(w);
            StepLog.keep(ses, w);
            if ("Bash".equals(w.tool)) { // (another may still run beside it)
                ses.cmd = null;
                for (Work o : ses.open) if ("Bash".equals(o.tool) && !o.draft && o.has("cmd")) {
                    ses.cmd = o.detail("cmd");
                    ses.cmdAt = o.from;
                }
            }
            if (ses.open.isEmpty() && ses.running) thinkingStatus(ses); // (its model has the result now)
            else if (!ses.open.isEmpty()) ses.status = ses.open.get(ses.open.size() - 1).now;
            sessions.saveSoon(ses);
            return;
        }
        for (Work w : ses.recent) { // (it was taken for over before its result came)
            if (!id.equals(w.id) || live || w.from < ses.runFrom) continue; // (an earlier run's can have the same id: Codex)
            w.done(text, failed, ms, diff);
            StepLog.keep(ses, w);
            sessions.saveSoon(ses);
            return;
        }
    }

    /** A shell command of its agent's is under way. */
    private static boolean commandRuns(Sessions.Session ses) {
        for (Work w : ses.open) if ("Bash".equals(w.tool) && !w.draft && w.running) return true;
        return false;
    }

    /** The most of a step's input that is followed while it is written (a longer one shows as far as that). */
    private static final int MAX_TYPING = 200_000;

    /** A step's input while the model still writes it: its file grows in the chat from the first line on. */
    private void typing(Sessions.Session ses, String id, String name, String json) {
        if (id.isEmpty()) return;
        Work w = null;
        for (Work x : ses.recent) if (id.equals(x.id) && x.from >= ses.runFrom) w = x;
        if (w != null && !w.draft) return; // (the rest of one that has come whole already)
        // (many unfinished at once: the ones that aren't a step on view go, never one the chat follows now)
        if (ses.typing.size() > 16 && !ses.typing.containsKey(id)) {
            java.util.Set<String> shown = new java.util.HashSet<>();
            for (Work d : ses.open) if (d.draft) shown.add(d.id);
            ses.typing.keySet().retainAll(shown);
        }
        StringBuilder b = ses.typing.computeIfAbsent(id, k -> new StringBuilder());
        if (b.length() > MAX_TYPING) return;
        b.append(json);
        if (w != null) {
            if (w.draft && w.typed(b.toString())) ses.status = w.now;
            return;
        }
        w = Work.draft(name, id);
        if (w.typed(b.toString())) {
            foldThought(ses);
            addStep(ses, w.now, w);
            ses.status = w.now;
        } else if ("Bash".equals(name)) {
            foldThought(ses);
            ses.status = app.getString(R.string.work_writing_command);
        }
    }

    /** The step it wrote comes whole: the one the chat shows already becomes it. Null when there is none. */
    private Work typed(Sessions.Session ses, Work w, String full) {
        if (w == null || ses.typing.remove(w.id) == null) return null;
        for (Work d : ses.open) {
            if (!d.draft || !d.id.equals(w.id)) continue;
            d.whole(w);
            for (int i = ses.messages.size() - 1; i >= 0; i--) {
                Sessions.Msg m = ses.messages.get(i);
                if (m.work != d) continue;
                m.text = full;
                break;
            }
            sessions.saveSoon(ses);
            return d;
        }
        return null;
    }

    /** The run ended: steps whose end nobody told are over. cut: it was stopped or failed. */
    private void stepsOver(Sessions.Session ses, boolean cut) {
        ses.typing.clear();
        if (ses.open.isEmpty()) return;
        for (Work w : ses.open) {
            w.over(cut);
            StepLog.keep(ses, w);
        }
        ses.open.clear();
        sessions.save(ses);
    }

    /** The agent went on: the steps Maya showed itself are over (the agent's own are once their results come). */
    private void ownStepsOver(Sessions.Session ses) {
        for (Work w : new ArrayList<>(ses.open)) {
            if (!w.id.isEmpty()) continue;
            w.over(false);
            ses.open.remove(w);
            StepLog.keep(ses, w);
            sessions.saveSoon(ses);
        }
    }

    /** A tool result's text: Claude Code gives a string, or blocks of which some have text. */
    private static String said(Object content) {
        if (content instanceof String) return (String) content;
        StringBuilder b = new StringBuilder();
        JSONArray a = content instanceof JSONArray ? (JSONArray) content : new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && "text".equals(o.optString("type"))) b.append(b.length() > 0 ? "\n" : "").append(o.optString("text"));
        }
        return b.toString();
    }

    /**
     * A call of one of Maya's tools, as Maya saw it: what it touched, by its text, and the picture of the screen or the
     * page after it, which comes a moment later. The agent's step it belongs to is found once, when the call ends.
     */
    static final class Seen {
        final String tool;
        final long at = SystemClock.elapsedRealtime();
        /** What it touched; null when that isn't known. */
        volatile String touched;
        private Work work;
        private String picture = "", app = "", url = "";

        Seen(String tool) {
            this.tool = tool;
        }

        private void on(Work w) {
            work = w;
            w.met = true;
            if (touched != null) w.touched(touched);
            if (!picture.isEmpty()) w.picture(picture, app, url);
        }
    }

    /**
     * A call has ended (main thread): it is the first step of that tool its agent has begun and that no call was found
     * for yet; or else the next one the agent reports (some report a call once it's done).
     */
    void stepSeen(String chat, Seen seen) {
        Sessions.Session s = sessions.find(chat);
        if (s == null) return;
        for (Work w : s.open) {
            if (w.met || w.draft || !seen.tool.equals(w.tool)) continue;
            seen.on(w);
            if (seen.touched != null) changed();
            return;
        }
        if (s.running && seen.at >= s.runFrom) s.seenSoon.add(seen);
    }

    /** The picture of a call's end (main thread). */
    void stepPicture(String chat, Seen seen, String path, String app, String url) {
        seen.picture = path;
        seen.app = app;
        seen.url = url;
        Sessions.Session s = sessions.find(chat);
        if (s == null || seen.work == null || s.incognito) return;
        SearchWatch sw = s.search;
        if (sw != null && url != null && !url.isEmpty()) {
            sw.sawSearch();
            sw.sawUrl(url);
        }
        seen.work.picture(path, app, url);
        if (!s.open.contains(seen.work)) StepLog.keep(s, seen.work); // (its page's address came after it was written)
        sessions.saveSoon(s);
        changed();
    }

    private static void seenBefore(Sessions.Session s, Work w) {
        s.seenSoon.removeIf(x -> SystemClock.elapsedRealtime() - x.at > FAILED_SOON_MS);
        for (Seen x : s.seenSoon) {
            if (!x.tool.equals(w.tool)) continue;
            s.seenSoon.remove(x);
            x.on(w);
            return;
        }
    }

    /** Keeps the task the person gave (and what was done) so Try again or a new model sends it once. */
    private void rememberTroubleRetry(Sessions.Session ses, String failedModel, FreeModels.RunState state) {
        String prompt = state != null && state.prompt != null && !state.prompt.trim().isEmpty()
                ? state.prompt : lastUserPrompt(ses);
        String done = state != null && FreeModels.hadAction(ses.id) ? FreeModels.actionSummary(ses.id) : "";
        if (!prompt.isEmpty() || !done.isEmpty()) ses.setRetryAfterModel(failedModel, done, prompt);
        else ses.clearRetryAfterModel();
    }

    /** The person's last message in this chat, for a retry when the failed run has no saved prompt. */
    /** maya-run's page reads argument: the limit of a watched look-up, with s when it is shopping, else "". */
    private static String pageReads(Sessions.Session ses, String request) {
        return pageReads(ses, request, false);
    }

    private static String pageReads(Sessions.Session ses, String request, boolean shopLookUp) {
        if (!ses.parent.isEmpty() || !ses.member.isEmpty()) return "";
        if (shopLookUp) return SearchWatch.PAGE_READS + "s";
        int n = SearchWatch.pageReads(request);
        if (n <= 0) return "";
        return SearchWatch.shoppingLookUp(request) ? n + "s" : String.valueOf(n);
    }

    private static String lastUserPrompt(Sessions.Session ses) {
        for (int i = ses.messages.size() - 1; i >= 0; i--) {
            Sessions.Msg m = ses.messages.get(i);
            if (m.kind == Bubble.Kind.USER && m.text != null && !m.text.trim().isEmpty()) return m.text.trim();
        }
        return "";
    }

    /** A plain model-trouble card note (Try again / Choose another model / Add a provider), saved. */
    private void addModelTroubleNote(Sessions.Session ses, String text) {
        Sessions.Msg last = ses.messages.isEmpty() ? null : ses.messages.get(ses.messages.size() - 1);
        if (last != null && last.kind == Bubble.Kind.NOTE && last.modelTrouble && text.equals(last.text)) return;
        int n = ses.messages.size();
        add(ses, Bubble.Kind.NOTE, text);
        if (ses.messages.size() <= n) return;
        Sessions.Msg card = ses.messages.get(ses.messages.size() - 1);
        if (card.kind == Bubble.Kind.NOTE) {
            card.modelTrouble = true;
            sessions.save(ses);
        }
    }

    /** Is this chat's model a free model on an OpenRouter service? */
    private boolean isFreeOpenRouterModel(Sessions.Session ses) {
        if (ses == null) return false;
        String ref = Models.effective(ses);
        Providers.P p = Providers.of(ref);
        if (p == null || !p.openRouter()) return false;
        String m = Providers.model(ref);
        return OpenRouterModels.isFreeModel(m, p.modelInfo(m));
    }

    /** Text for the free-limit card: clear that the free limit is used up, with when it resets if known. */
    private String freeLimitText(long resetAt, long now) {
        String s = app.getString(R.string.maya_free_limit_used_up);
        s += " " + (resetAt > now
                ? app.getString(R.string.maya_free_limit_resets, Auto.about(resetAt - now))
                : app.getString(R.string.maya_free_limit_reset_unknown));
        return s;
    }

    /** A note in the chat with the Add a connection button and any local model buttons (FreeLimitCard). */
    private void addFreeLimitCard(Sessions.Session ses, String text) {
        if (FreeModels.hasActiveFreeLimitCard(ses.messages)) return; // (one card per limit until Maya answers)
        Sessions.Msg m = new Sessions.Msg(Bubble.Kind.NOTE, text);
        m.freeLimit = true;
        sessions.add(ses, m);
        for (Listener l : new ArrayList<>(listeners)) l.onMessage(ses, m);
    }

    /** Updates the in-flight live reply draft incrementally; when the job has an exchange X, emits only finished sentences. */
    private void liveReply(Sessions.Session ses, String delta) {
        if (ses == null || delta == null || delta.isEmpty()) return;
        if (ses.liveFilter == null) ses.liveFilter = new ShopPage.LiveFilter();
        SearchWatch sw = ses.search;
        ShopPage.ExchangeGuard guard = sw != null ? sw.exchangeGuard() : ShopPage.ExchangeGuard.INACTIVE;
        String shown = ses.liveFilter.append(delta, guard);
        if (ses.liveMsg == null) {
            if (shown.trim().isEmpty()) return;
            Sessions.Msg m = new Sessions.Msg(Bubble.Kind.MAYA, shown);
            ses.liveMsg = m;
            ses.messages.add(m);
            for (Listener l : new ArrayList<>(listeners)) l.onMessage(ses, m);
        } else if (!shown.equals(ses.liveMsg.text)) {
            ses.liveMsg.text = shown;
            ses.removals++;
        }
    }

    /** Drops any transient live reply draft before the final cleaned/saved message is added or when a run ends. */
    private void dropLiveReply(Sessions.Session ses) {
        if (ses == null) return;
        if (ses.liveFilter != null) ses.liveFilter.reset();
        if (ses.liveMsg == null) return;
        if (ses.messages.remove(ses.liveMsg)) ses.removals++;
        ses.liveMsg = null;
    }

    private String add(Sessions.Session ses, Bubble.Kind kind, String text, List<String> files) {
        return add(ses, kind, text, files, true);
    }

    private String add(Sessions.Session ses, Bubble.Kind kind, String text, List<String> files, boolean recordError) {
        if (text == null) return "";
        if (kind == Bubble.Kind.ERROR && recordError && (ses.autoRun || "opencode".equals(ses.backend))) {
            ses.runErrors.add(text); // (what Auto or FreeModels reads for a limit/busy/gone error)
            if (ses.autoRun && ses.autoHold) { // a try while Auto waits: shown only once it is known not to be the limit again
                ses.heldErrors.add(text);
                return "";
            }
        }
        // the agent a chat was switched to has answered: the conversation is its own from here on
        if (kind == Bubble.Kind.MAYA && ses.handover != null) ses.handover = null;
        SearchWatch sw = ses.search;
        if (kind == Bubble.Kind.MAYA) {
            ses.reseed = false; // (a fork's agent has the conversation now too)
            if (sw != null) {
                text = sw.formatShopAnswer(text);
                sw.answered(text);
            }
        }
        sessions.add(ses, kind, text, files);
        if (ses.team != null && ses.parent.isEmpty() && (kind == Bubble.Kind.USER || kind == Bubble.Kind.MAYA)) {
            Sessions.Msg made = ses.messages.get(ses.messages.size() - 1);
            if (kind == Bubble.Kind.USER) { // (a message added while the chat works: who it went to)
                made.to = sendingTo != null ? sendingTo : app.getString(R.string.team_leader);
                made.toLeader = sendingTo == null || sendingToLeader;
            } else { // the leader's words; the first after a message of the user's come with that message, as a member's do
                made.fromName = app.getString(R.string.team_leader);
                made.fromOn = Account.nameOf(ses.backend) + (ses.model == null || ses.model.isEmpty() ? "" : " · " + Models.label(ses.backend, ses.model));
                for (int i = ses.messages.size() - 2; i >= 0; i--) {
                    Sessions.Msg x = ses.messages.get(i);
                    if ((x.kind == Bubble.Kind.MAYA && x.from.isEmpty()) || x.turn) break; // (a turn it began itself answers no message)
                    if (x.kind == Bubble.Kind.USER && x.toLeader) {
                        made.quote = clip(x.label(), 300);
                        break;
                    }
                }
            }
            sessions.save(ses);
        }
        if (kind == Bubble.Kind.MAYA && !viewing.contains(ses) && ses.parent.isEmpty()) ses.unread = true;
        // not during a live voice call: the voice tells the user itself (nor a helper's report, which is for its parent)
        if (kind == Bubble.Kind.MAYA && !text.isEmpty() && SpokenAsk.aloud(app, ses) && !CodexLive.on() && ses.parent.isEmpty()) {
            String spoken = sw != null ? sw.spokenShopAnswer(text) : text;
            Voice.speakFor(app, ses.id, spoken); // (a newer reply of this chat drops what is still queued from the old one)
        }
        Sessions.Msg m = ses.messages.get(ses.messages.size() - 1);
        for (Listener l : new ArrayList<>(listeners)) l.onMessage(ses, m);
        return text;
    }

    /** Files a chat's agent saved to Downloads (save_to_downloads), as attachments: its next reply shows them. */
    private final java.util.Map<String, List<String>> savedFiles = new java.util.concurrent.ConcurrentHashMap<>();

    /** An agent saved a file to Downloads in this chat (any thread): it comes as a chip under the chat's next reply. */
    void fileSaved(String chat, String attachment) {
        savedFiles.computeIfAbsent(chat, k -> java.util.Collections.synchronizedList(new ArrayList<>())).add(attachment);
    }

    /** What a reply shows under it: the pictures it names, and the files saved to Downloads since the last reply. */
    private List<String> replyFiles(Sessions.Session ses, String text) {
        List<String> out = pictures(text);
        List<String> saved = savedFiles.remove(ses.id);
        if (saved == null) return out;
        // (the same file has a new id each copy: by its name, and by its bytes under another name)
        return ReplyFiles.merge(out, saved, id -> stem(Attachments.name(id)), id -> Attachments.fingerprint(app, id));
    }

    /** "chart.png" → "chart": a photo saved as a copy becomes .jpg, so names are compared without it. */
    private static String stem(String name) {
        return name.replaceAll("\\.[A-Za-z0-9]{1,5}$", "").toLowerCase(java.util.Locale.ROOT);
    }

    /** A picture's path in Maya's Linux, as agents write it: /root/.maya/work/chart.png, ~/out/photo.jpg. */
    private static final java.util.regex.Pattern PICTURE = java.util.regex.Pattern.compile(
            "(?<![\\w/.~-])(~|/(?:root|tmp|home|srv|opt|var|mnt|media))(/[^\\s`'\"()\\[\\]<>|*]+?\\.(?i:png|jpe?g|webp|gif))(?![\\w/])");

    /**
     * Pictures a reply names in Maya's Linux (a chart the agent drew, a photo it edited), copied to the attachments so
     * the chat shows them under it; at most 4. Only files inside Maya's Linux, never through a link out of it.
     */
    private List<String> pictures(String text) {
        List<String> out = new ArrayList<>();
        java.util.regex.Matcher m = PICTURE.matcher(text);
        if (!m.find() || !Linux.installed(app)) return out;
        java.util.Set<String> seen = new java.util.HashSet<>();
        do {
            String path = ("~".equals(m.group(1)) ? "/root" : m.group(1)) + m.group(2);
            if (!seen.add(path)) continue;
            String file = picture(path);
            if (file != null) out.add(file);
        } while (m.find());
        return out;
    }

    /** A picture inside Maya's Linux, never through a link out of it, copied to the attachments; null if it can't be. */
    private String picture(String path) {
        try {
            if (!Linux.installed(app)) return null;
            java.io.File root = Linux.root(app).getCanonicalFile(), f = new java.io.File(root, path).getCanonicalFile();
            if (!f.getPath().startsWith(root.getPath() + "/") || !f.isFile() || f.length() > Attachments.MAX_BYTES) return null;
            android.graphics.BitmapFactory.Options b = new android.graphics.BitmapFactory.Options();
            b.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeFile(f.getPath(), b);
            return b.outWidth > 0 ? Attachments.importFile(app, f) : null;
        } catch (Exception ignored) { // not there (yet), or unreadable: the path stays in the text
            return null;
        }
    }

    private boolean wasRunning;
    private long lastRunEndedAt;

    /**
     * An agent's own bookkeeping between phone steps (loading a tool, its to-do list): not work elsewhere, so it doesn't
     * end "Using your phone". Every other step that isn't a phone tool does (a Linux command, a file, another server).
     */
    private static final java.util.Set<String> BOOKKEEPING = new java.util.HashSet<>(java.util.Arrays.asList(
            "ToolSearch", "TodoWrite", "TodoRead", "EnterPlanMode", "ExitPlanMode", "update_plan", "todowrite", "todoread",
            "Task", "Agent", "TaskOutput")); // (a sub-agent may be the one using the phone next)

    /**
     * Every running chat's agent went on to a Linux or file step after since (elapsedRealtime): none of them is using
     * the phone now. False with none running.
     */
    boolean allMovedOn(long since) {
        boolean any = false;
        for (Sessions.Session s : new ArrayList<>(sessions.all)) {
            // only the chats that used the real screen in this run (a background chat works on a screen of its own)
            if (!s.running || s.phoneToolAt == 0 || Background.on(app, s.id)) continue;
            if (s.otherToolAt <= since || s.otherToolAt <= s.phoneToolAt) return false;
            any = true;
        }
        return any;
    }

    /** When the last running chat finished (elapsedRealtime). */
    long lastRunEndedAt() {
        return lastRunEndedAt;
    }

    void changed() {
        // (the one step from a check to running, or to failed: nobody is told a chat that is neither; told once, at
        // the end of the step)
        if (gateStep.quiet()) return;
        CodexLive.refresh(); // a live call's status follows the chat (Working on it…)
        boolean now = runningCount() > 0;
        if (wasRunning && !now) {
            lastRunEndedAt = SystemClock.elapsedRealtime();
            MayaService svc = MayaService.get();
            if (svc != null) svc.onRunsEnded();
        }
        wasRunning = now;
        MayaService svc = MayaService.get();
        if (svc != null) {
            svc.autoPauser().watchReturn(sessions.all.stream().anyMatch(s -> s.running && s.returnToChat != null));
            svc.keepAwake().update(); // a long-task chat started, ended or changed its switch
        }
        for (Listener l : new ArrayList<>(listeners)) l.onChatsChanged();
    }

    /**
     * A team call came in from a chat's agent: its step shows now (main thread). Some agents (OpenCode) report a tool
     * only once it has ended, so "Telling Auditor" came after the Auditor had answered (issue #94).
     */
    /** How long a failed call's step may come after it (an agent that reports a call once it's done). */
    private static final long FAILED_SOON_MS = 30_000;

    /**
     * A phone action of the chat failed or was refused (main thread; t0: when the call came in). Its step is marked as
     * not done: the one the agent reported just before the call (Claude Code says it first), or else the next one with
     * its text, which comes soon (OpenCode says it once it's done).
     */
    void stepFailed(String chat, String tool, JSONObject in, long t0, String reason) {
        Sessions.Session s = chat == null ? null : sessions.find(chat);
        if (s == null) return;
        String label = describeTool(TOOL_PREFIX + tool, in, true);
        if (label == null) return;
        for (int i = s.messages.size() - 1; i >= 0; i--) {
            Sessions.Msg m = s.messages.get(i);
            if (m.kind == Bubble.Kind.USER) break;
            if (m.kind != Bubble.Kind.STEP || m.notDone || !label.equals(m.text)) continue;
            if (m.madeAt < t0 - 2000) break; // (an earlier call's step with the same text: this one comes later)
            m.notDone = true;
            if (m.work != null) m.work.refused(reason);
            sessions.save(s);
            changed();
            return;
        }
        s.failedSoon.add(new Object[]{label, SystemClock.elapsedRealtime(), reason});
    }

    /** A step just added: was its call one that failed already (see stepFailed)? */
    private void failedBefore(Sessions.Session s, String label) {
        long now = SystemClock.elapsedRealtime();
        for (java.util.Iterator<Object[]> it = s.failedSoon.iterator(); it.hasNext(); ) {
            Object[] f = it.next();
            if (now - (Long) f[1] > FAILED_SOON_MS) {
                it.remove();
                continue;
            }
            if (!label.equals(f[0])) continue;
            it.remove();
            Sessions.Msg m = s.messages.isEmpty() ? null : s.messages.get(s.messages.size() - 1);
            if (m != null && m.kind == Bubble.Kind.STEP && label.equals(m.text)) {
                m.notDone = true;
                if (m.work != null) m.work.refused((String) f[2]);
                sessions.save(s);
            }
            return;
        }
    }

    void ownStep(String chat, String tool, JSONObject in) {
        Sessions.Session s = chat == null ? null : sessions.find(chat);
        if (s == null || !s.running) return;
        String full = describeTool(TOOL_PREFIX + tool, in, true);
        if (full == null) return;
        if (s.stepsReported.remove(full)) return; // (the agent said it already)
        if ("opencode".equals(s.backend)) FreeModels.recordToolCall(s.id, TOOL_PREFIX + tool, full);
        addStep(s, full, Work.of(TOOL_PREFIX + tool, in, ""));
        s.status = describeTool(TOOL_PREFIX + tool, in);
        s.stepsShown.add(full);
        changed();
    }

    static String describeTool(String name, JSONObject in) {
        return describeTool(name, in, false);
    }

    /**
     * full: for the chat, where a step is shown whole: what the agent types, sends, asks or gets approved, and the
     * commands and scripts it runs (the user reads there what was done in their name). The short form is for the
     * status line and the steps list.
     */
    static String describeTool(String name, JSONObject in, boolean full) {
        if (in == null) in = new JSONObject();
        String n = name.startsWith(TOOL_PREFIX) ? name.substring(TOOL_PREFIX.length()) : name;
        switch (n) {
            case "read_screen": return MayaApp.str(R.string.hub_tool_read_screen);
            case "screenshot": return MayaApp.str(R.string.hub_tool_screenshot);
            case "tap": return in.has("element") ? MayaApp.str(R.string.hub_tool_tap_element, in.optInt("element"))
                    : MayaApp.str(R.string.hub_tool_tap_point, in.optInt("x"), in.optInt("y"));
            case "long_press": return MayaApp.str(R.string.hub_tool_long_press);
            case "type_text": return MayaApp.str(R.string.hub_tool_type, said(full, in.optString("text"), 40));
            case "scroll": {
                String d = in.optString("direction"); // the tool's enum values get whole translated lines
                switch (d) {
                    case "up": return MayaApp.str(R.string.hub_tool_scroll_up);
                    case "down": return MayaApp.str(R.string.hub_tool_scroll_down);
                    case "left": return MayaApp.str(R.string.hub_tool_scroll_left);
                    case "right": return MayaApp.str(R.string.hub_tool_scroll_right);
                    default: return MayaApp.str(R.string.hub_tool_scroll, d);
                }
            }
            case "swipe": return MayaApp.str(R.string.hub_tool_swipe);
            case "press": {
                String b = in.optString("button"); // as for scroll
                switch (b) {
                    case "back": return MayaApp.str(R.string.hub_tool_press_back);
                    case "home": return MayaApp.str(R.string.hub_tool_press_home);
                    case "recents": return MayaApp.str(R.string.hub_tool_press_recents);
                    case "notifications": return MayaApp.str(R.string.hub_tool_press_notifications);
                    case "quick_settings": return MayaApp.str(R.string.hub_tool_press_quick_settings);
                    default: return MayaApp.str(R.string.hub_tool_press, b);
                }
            }
            case "open_app": return MayaApp.str(R.string.hub_tool_open_app, in.optString("app"));
            case "list_apps": return MayaApp.str(R.string.hub_tool_list_apps);
            case "open_url": {
                String url = in.optString("url");
                String mail = MailFlow.stepLabel(url);
                return mail != null ? mail : MayaApp.str(R.string.hub_tool_open_url, said(full, url, 40));
            }
            case "phone_shell": return MayaApp.str(R.string.hub_tool_phone_shell, said(full, in.optString("command"), 60));
            case "wait":
            case "ToolSearch":
            case "TodoWrite":
                return null;
            case "confirm": {
                // OpenCode reports a step only once it's done, so its approval step carries the answer (_answer)
                String ans = in.optString("_answer", "");
                if (ans.startsWith("APPROVED")) return MayaApp.str(R.string.hub_tool_approved, said(full, in.optString("summary"), 80));
                if (ans.startsWith("CHANGES")) {
                    int a = ans.indexOf('“'), b = ans.lastIndexOf('”');
                    return a >= 0 && b > a ? MayaApp.str(R.string.hub_tool_change_requested_text, said(full, ans.substring(a + 1, b), 80))
                            : MayaApp.str(R.string.hub_tool_change_requested);
                }
                if (ans.startsWith("DENIED")) return MayaApp.str(R.string.hub_tool_denied);
                return MayaApp.str(R.string.hub_tool_asking_approval);
            }
            case "ask": {
                String ans = in.optString("_answer", ""); // OpenCode, as for confirm
                if (ans.startsWith("ANSWER")) {
                    int a = ans.indexOf('“'), b = ans.lastIndexOf('”');
                    return a >= 0 && b > a ? MayaApp.str(R.string.hub_tool_answered_text, said(full, ans.substring(a + 1, b), 80))
                            : MayaApp.str(R.string.hub_tool_answered);
                }
                if (ans.startsWith("NO ANSWER") && !ans.startsWith("NO ANSWER: Refused:")
                        && !ans.startsWith("NO ANSWER: Not for a sub-agent"))
                    return MayaApp.str(R.string.hub_tool_question_skipped);
                return MayaApp.str(R.string.hub_tool_asking, said(full, in.optString("question"), 80));
            }
            case "point_out": {
                JSONArray marks = in.optJSONArray("marks");
                StringBuilder labels = new StringBuilder();
                for (int i = 0; marks != null && i < marks.length(); i++) {
                    JSONObject m = marks.optJSONObject(i);
                    String l = m == null ? "" : m.optString("label", "").trim();
                    if (!l.isEmpty()) labels.append(labels.length() > 0 ? ", " : "").append(l);
                }
                return labels.length() > 0 ? MayaApp.str(R.string.hub_tool_point_out, said(full, labels.toString(), 60))
                        : MayaApp.str(R.string.hub_tool_point_out_any);
            }
            case "update_maya": return MayaApp.str(in.optBoolean("install") ? R.string.hub_tool_update_download : R.string.hub_tool_update_check);
            case "notify": return in.optString("text");
            case "delegate": {
                StringBuilder names = new StringBuilder();
                org.json.JSONArray ts = in.optJSONArray("tasks");
                for (int i = 0; ts != null && i < ts.length(); i++) {
                    JSONObject t = ts.optJSONObject(i);
                    String nm = t == null ? ts.optString(i) : t.optString("name", t.optString("task"));
                    names.append(names.length() == 0 ? "" : ", ").append(clip(nm, 28));
                }
                return MayaApp.str(R.string.hub_tool_delegate, names.toString());
            }
            case "subagents": return MayaApp.str(R.string.hub_tool_helpers);
            case "team": {
                org.json.JSONArray to = in.optJSONArray("to");
                StringBuilder who = new StringBuilder(to == null ? in.optString("to") : "");
                for (int i = 0; to != null && i < to.length(); i++) who.append(i > 0 ? ", " : "").append(to.optString(i));
                String names = who.toString();
                return in.optString("message").isEmpty() || names.isEmpty() ? MayaApp.str(R.string.hub_tool_team_wait)
                        : MayaApp.str(R.string.hub_tool_team, names);
            }
            case "team_change": return MayaApp.str(R.string.hub_tool_team_change);
            case "team_start": return MayaApp.str(R.string.hub_tool_team_start);
            case "schedule_message": return MayaApp.str(R.string.hub_tool_schedule_message, said(full, in.optString("message"), 40));
            case "add_notification_rule": return MayaApp.str(R.string.hub_tool_add_rule, in.optString("app"));
            case "list_scheduled": return MayaApp.str(R.string.hub_tool_list_scheduled);
            case "cancel_scheduled": return MayaApp.str(R.string.hub_tool_cancel_scheduled);
            case "reply_notification": return MayaApp.str(R.string.hub_tool_reply_notification, said(full, in.optString("text"), 40));
            case "browser_open": return MayaApp.str(R.string.hub_tool_browser_open, said(full, in.optString("url"), 40));
            case "browser_read": return MayaApp.str(R.string.hub_tool_browser_read);
            case "browser_click": return MayaApp.str(R.string.hub_tool_browser_click, in.optInt("ref"));
            case "browser_type": return MayaApp.str(R.string.hub_tool_browser_type, said(full, in.optString("text"), 40));
            case "browser_scroll": return MayaApp.str(R.string.hub_tool_browser_scroll);
            case "browser_screenshot": return MayaApp.str(R.string.hub_tool_browser_screenshot);
            case "browser_back": return MayaApp.str(R.string.hub_tool_browser_back);
            case "browser_tabs": return MayaApp.str(R.string.hub_tool_browser_tabs);
            case "clipboard_read": return MayaApp.str(R.string.hub_tool_clipboard_read);
            case "clipboard_write": return MayaApp.str(R.string.hub_tool_clipboard_write);
            case "set_alarm": return MayaApp.str(R.string.hub_tool_set_alarm, in.optString("time"));
            case "set_timer": return MayaApp.str(R.string.hub_tool_set_timer);
            case "share": return MayaApp.str(in.optString("note_app").isEmpty() ? R.string.hub_tool_share : R.string.maya_tool_new_note);
            case DirectPhone.TEXT: return MayaApp.str(R.string.maya_tool_send_text); // (who and what: on the card only)
            case DirectPhone.CALL: return MayaApp.str(R.string.maya_tool_call_contact);
            case DirectPhone.SEARCH: return MayaApp.str(R.string.maya_tool_contacts_search);
            case DirectPhone.OPEN_CHAT: return MayaApp.str(R.string.maya_tool_open_chat);
            case QuickNotes.NAME: return MayaApp.str(R.string.maya_tool_save_note);
            case GalleryAttach.NAME: return MayaApp.str(R.string.maya_tool_attach_picture);
            case "save_to_downloads": return MayaApp.str(R.string.hub_tool_save_downloads, said(full, in.optString("path").replaceAll(".*/", ""), 40));
            case "device_status": return MayaApp.str(R.string.hub_tool_device_status);
            case "take_photo": return MayaApp.str(R.string.hub_tool_take_photo);
            case "location": return MayaApp.str(R.string.hub_tool_location);
            case "notifications": return MayaApp.str(R.string.hub_tool_notifications);
            case "media": return MayaApp.str(R.string.hub_tool_media);
            case "calendar_events": return MayaApp.str(R.string.hub_tool_calendar_events);
            case "call_log": return MayaApp.str(R.string.hub_tool_call_log);
            case "sms_list": return MayaApp.str(R.string.hub_tool_sms_list);
            case OtpCopy.NAME: return MayaApp.str(R.string.hub_tool_copy_code);
            case "add_calendar_event": return MayaApp.str(R.string.hub_tool_add_event, said(full, in.optString("title"), 40));
            case "wait_for": return MayaApp.str(R.string.hub_tool_wait_for);
            case "do_steps": {
                JSONArray st = in.optJSONArray("steps");
                return MayaApp.str(R.string.hub_tool_do_steps, st == null ? 0 : st.length());
            }
            case "run_on_computer": return MayaApp.str(R.string.hub_tool_computer, in.optString("computer"),
                    said(full, in.optString("command"), 60));
            case "routine":
                return "run".equals(in.optString("action")) ? MayaApp.str(R.string.hub_tool_routine_run, said(full, in.optString("name"), 40))
                        : "save".equals(in.optString("action")) ? MayaApp.str(R.string.hub_tool_routine_save, said(full, in.optString("name"), 40))
                        : MayaApp.str(R.string.hub_tool_routine);
            case "collect": return MayaApp.str(R.string.hub_tool_collect);
            case "find": // (its text can come a moment after the call itself: no “” meanwhile)
                return in.optString("text").trim().isEmpty() ? MayaApp.str(R.string.hub_tool_read_screen)
                        : MayaApp.str(R.string.hub_tool_find, said(full, in.optString("text"), 40));
            case "Grep":
            case "Glob": return in.optString("pattern").trim().isEmpty() ? MayaApp.str(R.string.hub_tool_other, n)
                    : MayaApp.str(R.string.hub_tool_find, said(full, in.optString("pattern"), 40));
            case "WebSearch":
            case "websearch":
            case "web_search":
            case "web-search": return MayaApp.str(R.string.hub_tool_web_search, said(full, in.optString("query"), 40));
            case ShopPage.SHOW_PRICES_TOOL:
                return MayaApp.str(R.string.tool_show_prices);
            case ShopPage.TOOL:
            case "WebFetch":
            case "webfetch":
            case "web_fetch":
            case "web-fetch":
            case "fetch": return MayaApp.str(R.string.hub_tool_web_fetch, said(full, in.optString("url"), 40));
            case "Bash": return in.has("command") ? MayaApp.str(R.string.hub_tool_command, said(full, in.optString("command"), 40))
                    : MayaApp.str(R.string.hub_tool_command_any);
            case "Edit":
            case "Write": return in.has("file_path") ? MayaApp.str(R.string.hub_tool_edit, said(full, in.optString("file_path").replaceAll(".*/", ""), 40))
                    : MayaApp.str(R.string.hub_tool_edit_any);
            case "Read": return MayaApp.str(R.string.hub_tool_read_file, said(full, in.optString("file_path").replaceAll(".*/", ""), 40));
            default: {
                // a tool of one of the user's own MCP servers: which server, which tool, and what was sent to it
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("^mcp__([A-Za-z0-9_-]+?)__(.+)$").matcher(n);
                if (!m.find()) return MayaApp.str(R.string.hub_tool_other, n);
                return MayaApp.str(R.string.hub_tool_other, m.group(1) + " · " + m.group(2))
                        + (in.length() == 0 ? "" : " " + said(full, in.toString(), 60));
            }
        }
    }

    /** A step's text (a message, a command, an address): whole for the chat, else clipped to n. */
    private static String said(boolean full, String s, int n) {
        return full ? s.trim() : clip(s, n);
    }

    static String clip(String s, int n) {
        s = s.replace('\n', ' ');
        return s.length() > n ? s.substring(0, n - 1) + "…" : s;
    }
}
