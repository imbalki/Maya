package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

/** Live voice keeps going smoothly: screen, task-opened apps, pause, sound, one voice and spoken phone numbers. */
public class LiveVoiceSmoothTest {
    private static String source(String path) throws Exception {
        File f = new File(path);
        if (!f.isFile() && path.startsWith("app/")) f = new File(path.substring(4));
        if (!f.isFile()) f = new File("../" + path);
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void liveVoiceKeepsTheScreenOnFromStartToEndEvenWhenHeld() throws Exception {
        assertTrue(KeepAwake.holdsUnlocked(false, false, true));
        assertTrue(KeepAwake.holdsUnlocked(true, false, false));
        assertTrue(KeepAwake.holdsUnlocked(false, true, false));
        assertFalse(KeepAwake.holdsUnlocked(false, false, false));
        String keep = source("app/src/main/java/app/maya/KeepAwake.java");
        assertTrue(keep.contains("holdsUnlocked(any, Voice.listening(), CodexLive.on())"));
        assertFalse(keep.contains("!CodexLive.held()"));
        String live = source("app/src/main/java/app/maya/CodexLive.java");
        assertTrue(live.contains("Voice.screenHold(); // the screen stays on from live voice's start until it ends"));
        assertTrue(live.contains("Voice.screenHold(); // live voice ended: the screen may sleep again"));
    }

    @Test
    public void taskOpenedAppKeepsLiveVoiceOnAndTheBubbleShowsListening() throws Exception {
        assertTrue(LiveTurns.carriesOn(false, true));
        assertTrue(LiveTurns.carriesOn(true, false));
        assertFalse(LiveTurns.carriesOn(false, false));
        String live = source("app/src/main/java/app/maya/CodexLive.java");
        assertTrue(live.contains("byTask = taskLeft();"));
        assertTrue(live.contains("hold(!LiveTurns.carriesOn(false, byTask));"));
        assertTrue(live.contains("hold(!LiveTurns.carriesOn(LiveTurns.inFront(visible, focused), byTask));"));
        assertTrue("the person leaving still ends it", live.contains("if (closing && !byTask) end("));
        String bubble = source("app/src/main/java/app/maya/Bubble.java");
        assertTrue("the bubble can always end a live call", bubble.contains("liveNowShow && !liveOnOwnScreen"));
        assertTrue(bubble.contains("Voice.listening() || CodexLive.listening()"));
    }

    @Test
    public void pausedTaskKeepsLiveVoiceOnSaysOnceAndGoesOnWhenAsked() throws Exception {
        assertFalse(LiveTurns.endsCall(LiveTurns.Block.PAUSED));
        assertFalse(LiveTurns.endsCall(LiveTurns.Block.NONE));
        assertTrue(LiveTurns.endsCall(LiveTurns.Block.SCREEN));
        assertTrue(LiveTurns.endsCall(LiveTurns.Block.CALL));
        assertTrue(LiveTurns.goOn("go on"));
        assertTrue(LiveTurns.goOn("Okay, continue!"));
        assertTrue(LiveTurns.goOn("yes go on please"));
        assertTrue(LiveTurns.goOn("resume"));
        assertTrue(LiveTurns.goOn("carry on"));
        assertFalse(LiveTurns.goOn("call Ramesh"));
        assertFalse(LiveTurns.goOn("okay"));
        String live = source("app/src/main/java/app/maya/CodexLive.java");
        assertTrue(live.contains("if (b == LiveTurns.Block.PAUSED) {"));
        assertTrue(live.contains("markTaskPaused();"));
        assertTrue(live.contains("private static void markTaskPaused()"));
        assertTrue(live.contains("maya_live_task_paused"));
        assertTrue(live.contains("why.equals(app.getString(R.string.live_ended_paused))"));
        assertTrue(live.contains("if (svc != null && svc.paused())"));
        assertTrue(live.contains("LiveTurns.goOn(words)"));
        assertTrue(live.contains("if (taskPaused) resumePausedTask();"));
        String talk = source("app/src/main/java/app/maya/LiveTalk.java");
        assertTrue(talk.contains("boolean pausedTask = CodexLive.taskPaused();"));
        assertTrue(talk.contains("boolean working = (s.running || awaiting) && !pausedTask;"));
        String res = source("app/src/main/res/values/strings_maya_screens.xml");
        assertTrue(res.contains("maya_live_task_paused"));
        assertTrue(res.contains("maya_live_task_paused_status"));
    }

    @Test
    public void speakerButtonControlsLiveSoundSeparatelyAndSilencesAtOnce() throws Exception {
        String live = source("app/src/main/java/app/maya/CodexLive.java");
        assertTrue(live.contains("getBoolean(\"live_sound\", true)"));
        assertTrue(live.contains("putBoolean(\"live_sound\", on)"));
        assertTrue(live.contains("static boolean liveSound(Context c)"));
        assertTrue(live.contains("if (!on) LiveTalk.silence();"));
        String prefs = source("app/src/main/java/app/maya/Prefs.java");
        assertTrue("typed chats still start silent", prefs.contains("getBoolean(\"speak\", false)"));
        String chat = source("app/src/main/java/app/maya/ChatActivity.java");
        assertTrue(chat.contains("if (CodexLive.on()) {"));
        assertTrue(chat.contains("CodexLive.setLiveSound(this, on);"));
        assertTrue(chat.contains("boolean speak = live ? CodexLive.liveSound(this) : Prefs.speakReplies(this);"));
        String bubble = source("app/src/main/java/app/maya/Bubble.java");
        assertTrue(bubble.contains("CodexLive.setLiveSound(svc, on);"));
        assertTrue(bubble.contains("boolean speak = live ? CodexLive.liveSound(svc) : Prefs.speakReplies(svc);"));
        String talk = source("app/src/main/java/app/maya/LiveTalk.java");
        int speak = talk.indexOf("private static void speak(final Context c, String text)");
        int silent = talk.indexOf("if (!CodexLive.liveSound(c))", speak);
        int voice = talk.indexOf("Voice.speakPhone(c, text", speak);
        assertTrue("silent at once before any speech", speak >= 0 && silent > speak && voice > silent);
        int read = talk.indexOf("private static void readCard(Context c, String card)");
        int readSet = talk.indexOf("cardRead = card;", read);
        int readSilent = talk.indexOf("if (!CodexLive.liveSound(c)) return;", read);
        assertTrue("the card is still shown and waits for a tap when silent", read >= 0 && readSet > read && readSilent > readSet);
        String strings = source("app/src/main/res/values/strings.xml");
        assertTrue(strings.contains("live_sound_on") && strings.contains("live_sound_off"));
    }

    @Test
    public void oneVoiceIsChosenBeforeFirstReplyRememberedAndLanguageChangesOnlyForWholeReplies() throws Exception {
        assertEquals("en-gb-x-gba-local", Voice.rememberedVoice("com.samsung.SMT", "en-gb-x-gba-local",
                "com.samsung.SMT", Arrays.asList("en-us-x-sfg-local", "en-gb-x-gba-local")));
        assertNull(Voice.rememberedVoice("com.samsung.SMT", "en-gb-x-gba-local",
                "com.google.android.tts", Arrays.asList("en-gb-x-gba-local")));
        assertNull(Voice.rememberedVoice("com.samsung.SMT", "gone", "com.samsung.SMT", Arrays.asList("other")));
        assertTrue(Voice.shouldSwitchLanguage("La reunión empieza a las tres de la tarde en la sala grande.", "en", "es"));
        assertTrue(Voice.shouldSwitchLanguage("Esta es una frase completa en español para leerla.", "en", "es"));
        assertTrue(Voice.shouldSwitchLanguage("कृपया मुझे बताइए कि आज मौसम कैसा रहेगा।", "en", "hi"));
        assertFalse(Voice.shouldSwitchLanguage("Ramesh", "en", "hi"));
        assertFalse(Voice.shouldSwitchLanguage("Ramesh Kumar", "en", "hi"));
        assertFalse(Voice.shouldSwitchLanguage("555 010 1234", "en", "es"));
        assertFalse(Voice.shouldSwitchLanguage("Hola", "en", "es"));
        assertFalse(Voice.shouldSwitchLanguage("Sí, claro", "en", "es"));
        assertFalse(Voice.shouldSwitchLanguage("This is English", "en", "en"));
        assertFalse(Voice.shouldSwitchLanguage("Hola amigo", "en", "es"));
        String voice = source("app/src/main/java/app/maya/Voice.java");
        int init = voice.indexOf("private static void initPhoneTts");
        int choose = voice.indexOf("chooseBaseVoice(app);", init);
        int say = voice.indexOf("if (text != null) say(text);", init);
        assertTrue("voice chosen and set before the first reply", init >= 0 && choose > init && say > choose);
        assertTrue(voice.contains("tts.setVoice(pick);"));
        assertTrue(voice.contains("restoreBaseVoice();"));
        assertTrue(voice.contains("getSharedPreferences(\"voice_tts\""));
        assertTrue(voice.contains("putString(\"engine\", engine).putString(\"voice\", name)"));
        assertFalse(voice.contains("userVoice"));
    }

    @Test
    public void phoneNumbersAreNotReadWhenTheNameWasSaidOtherwiseDigitsAreSpaced() throws Exception {
        String card = Voice.speechText("Send a text to Ramesh · +91 55501 01234?");
        assertFalse(card, card.contains("55501"));
        assertFalse(card, card.contains("01234"));
        assertTrue(card, card.contains("Ramesh"));
        String calling = Voice.speechText("Calling Ramesh at +1 555 010 0123.");
        assertFalse(calling, calling.matches(".*\\d.*"));
        assertTrue(calling, calling.contains("Ramesh"));
        String lower = Voice.speechText("Calling ramesh at +1 555 010 0123.");
        assertFalse(lower, lower.matches(".*\\d.*"));
        String alone = Voice.speechText("The number is +1 555 010 0123.");
        assertTrue(alone, alone.contains("5 5 5 0 1 0 0 1 2 3"));
        assertFalse(alone, alone.contains("5550100123"));
        assertEquals("Meeting on 2026-12-27.", Voice.speechText("Meeting on 2026-12-27."));
        assertEquals("Code 123456", Voice.speechText("Code 123456"));
        String voice = source("app/src/main/java/app/maya/Voice.java");
        assertTrue(voice.contains("return speechText("));
        String live = source("app/src/main/java/app/maya/CodexLive.java");
        assertTrue(live.contains("Voice.speechText("));
    }
}
