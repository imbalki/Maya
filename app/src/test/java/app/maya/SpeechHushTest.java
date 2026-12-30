package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The stop counter: a person acting drops every reading asked for before it, on every route. */
public class SpeechHushTest {
    private static String src(String file) throws Exception {
        return TestFiles.read("src/main/java/app/maya/" + file);
    }

    private static int at(String s, String part) {
        int i = s.indexOf(part);
        assertTrue("missing: " + part, i >= 0);
        return i;
    }

    private static String method(String s, String signature) {
        int from = at(s, signature);
        int to = s.indexOf("\n    }", from);
        assertTrue("unclosed method: " + signature, to > from);
        return s.substring(from, to + 1);
    }

    private static void has(String where, String code, String part) {
        assertTrue(where + " must contain " + part, code.contains(part));
    }

    @Test
    public void theStopCounterDropsEverythingAskedForBeforeTheStop() {
        int before = Hush.count();
        int after = Hush.stop();
        assertTrue("stop goes up", after > before);
        assertTrue("a reading taken before the stop is stale", Hush.stale(before));
        assertFalse("a reading taken after the stop plays", Hush.stale(after));
        assertEquals(after, Hush.count());
        assertTrue(Hush.stale(after - 1));
        assertTrue("an old count stays stale after more stops", Hush.stale(before));
        Hush.stop();
        assertTrue("a second stop makes the first reading stale too", Hush.stale(after));
    }

    @Test
    public void stopSpeechStopsAllOutputsAndLiveVoice() throws Exception {
        String voice = src("Voice.java");
        String stop = method(voice, "static void stopSpeaking() {");
        has("Voice.stopSpeaking", stop, "Hush.stop()");
        has("Voice.stopSpeaking", stop, "silenceOutputs()");
        String quiet = method(voice, "private static void silenceOutputs() {");
        has("silenceOutputs", quiet, "CodexSpeech.stop()");
        has("silenceOutputs", quiet, "ElevenLabs.stop()");
        has("silenceOutputs", quiet, "tts.stop()");
        String codex = src("CodexLive.java");
        String stopSpeech = method(codex, "static void stopSpeech() {");
        has("CodexLive.stopSpeech", stopSpeech, "Voice.stopSpeaking()");
        has("CodexLive.stopSpeech", stopSpeech, "LiveTalk.hush()");
        has("CodexLive.stopSpeech", stopSpeech, "evaluateJavascript(\"hush(\" + busy");
        has("the stopped answer's late words", stopSpeech, "staleSaying |= busy;");
        has("the read-more rest", stopSpeech, "reading = null;");
        has("sound waits for the old audio to run out", codex, "out.muted = held || !soundOn || stale; }");
        has("late text dropped", codex, "if (staleSaying) return;");
    }

    @Test
    public void voiceSpeakCapturesTheCounterBeforeEveryPostAndEveryStart() throws Exception {
        String voice = src("Voice.java");
        String entry = voice.substring(at(voice, "static void speakFor(Context c, String chat, String text) {"),
                at(voice, "private static void speakForOnMain("));
        int take = at(entry, "final int stop = chat == null ? Hush.count() : Hush.reply(chat);");
        int post = at(entry, "ends.post(");
        assertTrue("the stop count is taken where speak is first called, before any post", take < post);
        has("worker post", entry.substring(post), "if (Hush.stale(stop)) return;");
        has("main entry", entry, "speakForOnMain(c, chat, text, stop);");

        String onMain = method(voice, "private static void speakForOnMain(");
        has("main check", onMain, "if (Hush.stale(stop)) return;");
        has("phone voice", onMain, "phoneSpeak(c, clean, stop);");
        has("ElevenLabs call", onMain, "ElevenLabs.speak(app, clean, stop, t ->");
        has("ChatGPT call", onMain, "CodexSpeech.speak(app, clean, stop, t ->");
        has("ElevenLabs fallback", onMain, "if (Hush.stale(said)) return;");
        has("ChatGPT fallback", onMain, "if (Hush.stale(said)) return;");

        String phone = method(voice, "private static void phoneSpeak(Context c, String clean, int stop) {");
        has("waiting for the engine", phone, "if (Hush.stale(stop)) return;");
        has("engine pending", phone, "waiting(clean, stop);");
        String init = method(voice, "private static void initPhoneTts(Context app, int status, boolean pinned, int gen) {");
        has("engine start: each text with its own ticket", init, "say((String) w[0], (int) w[1])");
        has("pinned engine fallback", init, "phoneSpeak(app, (String) w[0], (int) w[1])");
        assertFalse("texts of different chats are never joined", voice.contains("pending + \"\\n\""));

        String say = method(voice, "private static void say(String text, int stop) {");
        has("language wait entry", say, "if (Hush.stale(stop)) return;");
        has("language wait after thread", say, "sayPending--; // (a superseded reply was counted in too)\n                if (Hush.stale(stop)) return;");
        has("before the engine speaks", say, "if (Hush.stale(stop)) return;");
        has("before each part", say, "tts.speak(parts.get(i)");
        assertTrue("text inside the main post checks the stop counter before speaking",
                at(say, "Hush.stale(stop)") < at(say, "tts.speak(parts.get(i)"));
    }

    @Test
    public void elevenLabsAndChatGptDropReadingsStoppedWhileFetching() throws Exception {
        String el = src("ElevenLabs.java");
        String reading = method(el, "private static final class Reading {");
        has("ElevenLabs reading", reading, "final int stop;");
        String speak = method(el, "static synchronized void speak(Context c, String text, int stop, CodexSpeech.Fallback fallback) {");
        has("ElevenLabs speak", speak, "if (Hush.stale(stop)) return;");
        has("ElevenLabs queued reading", speak, "new Reading(text, fallback, generation, stop)");
        int stoppedChecks = speak.split("Hush\\.stale\\(asked\\)", -1).length - 1;
        assertTrue("ElevenLabs checks the stop counter before, after fetch and before play: " + stoppedChecks, stoppedChecks >= 5);
        String play = method(el, "private static void play(File f, int gen, int stop) throws Exception {");
        has("ElevenLabs play start", play, "if (gen != generation || Hush.stale(stop))");
        has("ElevenLabs play wait", play, "while (!over[0] && gen == generation && !Hush.stale(stop))");

        String cs = src("CodexSpeech.java");
        String line = method(cs, "private static final class Line {");
        has("ChatGPT line", line, "final int stop;");
        String speak2 = method(cs, "static void speak(Context c, String text, int stop, Fallback f) {");
        has("ChatGPT speak", speak2, "if (Hush.stale(stop)) return;");
        has("ChatGPT queued line", speak2, "queue.add(new Line(text, stop))");
        String next = method(cs, "private static void next() {");
        has("ChatGPT queue filter", next, "Hush.stale(queue.peek().stop)");
        has("ChatGPT request", next, "if (Hush.stale(stop)) return;");
        String watchdog = cs.substring(at(cs, "private static final Runnable watchdog"), at(cs, "private static long opened;"));
        has("ChatGPT watchdog", watchdog, "Hush.stale(currentStop)");
        String fail = method(cs, "private static void fail() {");
        has("ChatGPT fail", fail, "Hush.stale(currentStop)");
        has("ChatGPT fail queue", fail, "Hush.stale(line.stop)");
    }

    @Test
    public void cardReadOutAndListeningLoopsEndWhenThePersonActs() throws Exception {
        String bubble = src("Bubble.java");
        String card = method(bubble, "private void speakCard(final Card card) {");
        has("card counter", card, "final int hush = Hush.count();");
        assertTrue("card wait loop ends on a stop", card.split("Hush\\.stale\\(hush\\)", -1).length - 1 >= 3);
        String listen = method(bubble, "private void listenForCard(final Card card, final int tries, final int hush) {");
        has("card listen entry", listen, "Hush.stale(hush)");
        has("card listen final", listen, "if (Voice.takeInterrupted() || pendingConfirm != cb || Triggers.locked(svc) || Hush.stale(hush)) return;");
        has("card retry", listen, "if (pendingConfirm != cb || Hush.stale(hush)) return;");
        assertTrue("card loop passes the counter to the next listen", listen.contains("listenForCard(card, tries + 1, hush)"));
        assertTrue("card loop passes the counter into listening", card.contains("listenForCard(card, 0, hush)"));
    }

    @Test
    public void aNewerReplyDropsOnlyTheSameChatsOlderReading() throws Exception {
        int card = Hush.count();
        int other = Hush.reply("b");
        int older = Hush.reply("a");
        int newer = Hush.reply("a");
        assertTrue("older reply of the chat", Hush.stale(older));
        assertFalse(Hush.stale(newer));
        assertFalse("another chat's reading", Hush.stale(other));
        assertFalse("a card question and its listening", Hush.stale(card));
        Hush.stop(); // a card picked while a second line waits: nothing left over starts
        assertTrue(Hush.stale(newer));
        assertTrue(Hush.stale(other));
        assertTrue(Hush.stale(card));
        has("live lines waiting", method(src("CodexLive.java"), "static void stopSpeech() {"), "pending.clear()");
        has("reply speaks for its chat", src("ChatHub.java"), "Voice.speakFor(app, ses.id, spoken);");
    }

    @Test
    public void leavingOrHomeStopsPhoneAndGraceSpeechAndNotLiveVoice() throws Exception {
        String bubble = src("Bubble.java");
        String collapse = method(bubble, "void collapse() {");
        assertFalse("a fold by itself does not stop speech", collapse.contains("stopSpeech()"));
        String home = method(bubble, "void onLauncherShown() {");
        has("Home on the floating chat still folds it", home, "collapse()");
        has("owner close of the bubble stops speech", bubble, "OWNER_CLOSE_BUBBLE");
        has("owner fold of the bubble stops speech", bubble, "OWNER_FOLD_BUBBLE");

        String chat = src("ChatActivity.java");
        String leave = method(chat, "protected void onUserLeaveHint() {");
        has("leaving the full chat is the owner's act", leave, "LeaveSpeech.mayaOwnLeave()");
        has("leaving the full chat", leave, "CodexLive.stopSpeech()");
        String pause = method(chat, "protected void onPause() {");
        has("Back out of Maya is the last screen finishing", pause, "LeaveSpeech.ownerBackOut(");
        assertFalse("every pause does not stop speech",
                pause.contains("if (!isChangingConfigurations() && !CodexLive.on()) CodexLive.stopSpeech()"));

        String mayaHome = src("MayaHomeActivity.java");
        String homePause = method(mayaHome, "protected void onPause() {");
        has("Back out of Home is the last screen finishing", homePause, "LeaveSpeech.ownerBackOut(");
        assertFalse("every Home pause does not stop speech",
                homePause.contains("if (!isChangingConfigurations() && !CodexLive.on()) CodexLive.stopSpeech()"));

        String svc = src("MayaService.java");
        has("Home over the launcher uses CLOSE_SYSTEM_DIALOGS", svc, "ACTION_CLOSE_SYSTEM_DIALOGS");
        has("Home and Recents reasons", svc, "LeaveSpeech.ownerSystemLeave(");
        has("Maya's own Home does not count", svc, "LeaveSpeech.mayaNavNow()");
        has("the receiver is exported so the system can send it", svc, "RECEIVER_EXPORTED");

        String tools = src("Tools.java");
        has("Maya's Home/Back/Recents are marked", tools, "LeaveSpeech.mayaNav()");
        String live = src("CodexLive.java");
        String opens = method(live, "static void taskOpens(String chat) {");
        has("Maya opening an app is marked so speech goes on", opens, "LeaveSpeech.mayaActing()");

        String voice = src("Voice.java");
        String grace = method(voice, "private static void graceSpeak(Context c, String clean, int stop, Spoken mine) {");
        has("Grace's phone fallback dropped if already stopped", grace, "if (Hush.stale(stop)) return;");
        String stop = method(voice, "static void stopSpeaking() {");
        has("phone and Grace both stop", stop, "silenceOutputs()");
        String quiet = method(voice, "private static void silenceOutputs() {");
        has("Grace", quiet, "GraceSpeech.stop()");
        has("phone TTS", quiet, "tts.stop()");
    }

    @Test
    public void everyTalkBoxAndMicStartInTheAppStopsSpeech() throws Exception {
        String bubble = src("Bubble.java");
        String build = bubble.substring(at(bubble, "input = field;"), at(bubble, "input.addTextChangedListener("));
        assertFalse("focus Maya sets itself", build.contains("CodexLive.stopSpeech(); // focusing"));
        has("bubble box touch", build, "if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) CodexLive.stopSpeech()");
        has("bubble own typing", method(bubble, "private void send() {"), "CodexLive.stopSpeech()");
        String bubbleText = bubble.substring(at(bubble, "input.addTextChangedListener(new android.text.TextWatcher()"),
                at(bubble, "box.addView(inputRow"));
        has("bubble typing guard", bubbleText, "if (!settingInput && !manualMic.mayaWriting()) CodexLive.stopSpeech()");
        has("bubble dictate mic", method(bubble, "private void dictateNote() {"), "CodexLive.stopSpeech()");
        has("bubble talk mic", method(bubble, "private void talk(final boolean assist) {"), "CodexLive.stopSpeech()");
        has("bubble mic button", method(bubble, "private void toggleMic() {"), "CodexLive.stopSpeech()");
        has("bubble live", method(bubble, "private void startLive() {"), "CodexLive.stopSpeech()");
        has("bubble stop", method(bubble, "private void stop() {"), "CodexLive.stopSpeech()");

        String chat = src("ChatActivity.java");
        String chatBox = chat.substring(at(chat, "input = field;"), at(chat, "input.addTextChangedListener("));
        assertFalse("chat focus", chatBox.contains("setOnFocusChangeListener"));
        has("chat box touch", chatBox, "if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) CodexLive.stopSpeech()");
        String chatWatch = chat.substring(at(chat, "input.addTextChangedListener(new TextWatcher()"),
                at(chat, "paintSend();"));
        has("chat typing guard", chatWatch, "if (!puttingInput && !manualMic.mayaWriting()) CodexLive.stopSpeech()");
        has("chat send", method(chat, "private void send() {"), "CodexLive.stopSpeech()");
        has("chat spoken send", method(chat, "private void sendSpoken(Object[] snap) {"), "CodexLive.stopSpeech()");
        String askChange = method(chat, "private void askChange(LinearLayout card, LinearLayout btns, boolean answering");
        has("card change button", askChange, "CodexLive.stopSpeech()");
        assertFalse("card box focus", askChange.contains("setOnFocusChangeListener"));
        has("card box touch", askChange, "if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) CodexLive.stopSpeech()");
        has("card box typing", askChange, "CodexLive.stopSpeech(); // typing an answer to the card");
        has("chat card answer", method(chat, "private void answer(String cardId, boolean approved) {"), "CodexLive.stopSpeech()");
        String options = chat.substring(at(chat, "Button b = chatStyle.optionButton(this, o);"),
                at(chat, "final CardViews.Choices choices = new CardViews.Choices("));
        has("chat card option", options, "CodexLive.stopSpeech()");
        has("chat live mic", method(chat, "private void startLive() {"), "CodexLive.stopSpeech()");
        String edit = chat.substring(at(chat, "private void editMessage(final Sessions.Msg m, final View bubble) {"),
                at(chat, "TextView info = text(this, getString(R.string.chat_edit_info)"));
        assertFalse("edit box focus", edit.contains("setOnFocusChangeListener"));
        has("edit box touch", edit, "if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) CodexLive.stopSpeech()");
        has("edit box typing", edit, "CodexLive.stopSpeech()");
        has("edit send", chat.substring(at(chat, "no.setOnClickListener(v -> back.run());"),
                at(chat, "et.requestFocus();")), "CodexLive.stopSpeech()");

        String home = src("MayaHomeActivity.java");
        String homeBox = home.substring(at(home, "input = MayaLook.input("), at(home, "row.addView(input"));
        assertFalse("home focus", homeBox.contains("setOnFocusChangeListener"));
        has("home box touch", homeBox, "if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) CodexLive.stopSpeech()");
        String homeWatch = home.substring(at(home, "input.addTextChangedListener"), at(home, "return area;"));
        has("home box typing guard", homeWatch, "if (!changingDraft)");
        has("home own typing stops speech", homeWatch, "CodexLive.stopSpeech()");
        has("home send", method(home, "private void sendDraft() {"), "CodexLive.stopSpeech()");
        has("home tap and speak", method(home, "private void tapVoice() {"), "CodexLive.stopSpeech()");
        has("home stop", method(home, "private View runningCard("), "CodexLive.stopSpeech()");

        String mic = src("ManualMic.java");
        has("mic tap", method(mic, "void tap() {"), "CodexLive.stopSpeech()");
        has("mic start", method(mic, "private boolean start(boolean holding) {"), "CodexLive.stopSpeech()");
        has("mic resume", method(mic, "private void resume() {"), "CodexLive.stopSpeech()");
        has("mic resume queue", method(mic, "private void resumeQ() {"), "CodexLive.stopSpeech()");
        String attach = mic.substring(at(mic, "void attach(final View mic) {"));
        assertTrue("mic touch stops speech", attach.contains("CodexLive.stopSpeech()"));
        has("mic watched box", mic.substring(at(mic, "private void watchBox() {")), "CodexLive.stopSpeech()");

        String tap = src("TapToTalk.java");
        for (String sign : new String[]{"static void tap(Activity activity) {",
                "static void tap(SessionOwner owner, Context c) {",
                "static boolean start(Activity activity) {",
                "static boolean start(SessionOwner owner, Context c) {"}) {
            has("TapToTalk " + sign, method(tap, sign), "CodexLive.stopSpeech()");
        }

        String codex = src("CodexLive.java");
        has("live start", method(codex, "static String start(Context c, Sessions.Session s) {"), "stopSpeech()");
        has("live open and start", method(codex, "static String openAndStart(Context c, Sessions.Session s) {"), "stopSpeech()");
        has("live end", method(codex, "static void end(String why, String reason) {"), "stopSpeech()");
        has("live bar tap", method(codex, "static void tapped() {"), "stopSpeech()");
        has("live resume tap", method(codex, "static void resumedByTap() {"), "stopSpeech()");
        String helper = method(codex, "static void watchPersonBox(final android.widget.EditText box) {");
        assertFalse("box focus", helper.contains("setOnFocusChangeListener"));
        has("box touch", helper, "if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) stopSpeech()");
        has("box typing", helper, "stopSpeech();");

        String bar = src("HandBackBar.java");
        has("handback stop", bar, "CodexLive.stopSpeech();\n            svc.takeBackControl();");
        has("handback buttons", method(bar, "private void add("), "CodexLive.stopSpeech()");
        has("handback drag touch", bar.substring(at(bar, "private final class Drag")), "CodexLive.stopSpeech()");
        has("handback words", method(bar, "void said(HandBackWords.Said s) {"), "CodexLive.stopSpeech()");

        String cards = src("ChatCards.java");
        int before = cards.split("CodexLive\\.stopSpeech\\(\\)", -1).length - 1;
        assertTrue("every ChatCards card button stops speech: " + before, before >= 6);

        String hub = src("ChatHub.java");
        has("hub send", method(hub, "String sendFromUser("), "CodexLive.stopSpeech()");
        assertFalse("a guard's stop", method(hub, "void stop(Sessions.Session ses) {").contains("stopSpeech"));
        has("skip", method(hub, "void skip(Sessions.Session ses) {"), "CodexLive.stopSpeech()");
        has("work line stop", src("WorkLine.java"), "CodexLive.stopSpeech();\n            hub.stop(ses);");
        has("stop all", method(src("MayaChats.java"), "static int stopAll(Context context) {"), "CodexLive.stopSpeech()");
        has("chats stop", method(src("MayaChats.java"), "static boolean stop(Context context, String chatId) {"),
                "CodexLive.stopSpeech()");
        String engine = src("EngineUi.java");
        assertTrue("engine stop buttons stop speech", engine.split("CodexLive\\.stopSpeech\\(\\)", -1).length - 1 >= 2);

        for (String file : new String[]{"MayaFirstRunActivity.java", "MayaTaskActivity.java", "MayaTaskFailedActivity.java",
                "MayaTranscriptActivity.java", "WaitingActivity.java", "ShareActivity.java"}) {
            String s = src(file);
            has(file + " box", s, "CodexLive.watchPersonBox(");
            assertTrue(file + " sends stop speech", s.contains("CodexLive.stopSpeech()"));
        }

        String web = src("WebDevices.java");
        String webSend = method(web, "private static JSONObject send(Context c, String id, String text, JSONObject in,");
        has("web send stops speech", webSend, "CodexLive.stopSpeech()");
        String webAnswer = method(web, "private static JSONObject answer(JSONObject in)");
        has("web card answer stops speech", webAnswer, "CodexLive.stopSpeech()");
    }
}
