package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Live voice keeps going smoothly: screen, task-opened app, pause, one voice and ChatGPT sound startup. */
public class LiveVoiceSmoothTest {
    private static String source(String path) throws Exception {
        File f = new File(path);
        if (!f.isFile() && path.startsWith("app/")) f = new File(path.substring(4));
        if (!f.isFile()) f = new File("../" + path);
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    @Test
    public void liveVoiceStaysOnlyInTheAppTheTaskOpened() throws Exception {
        assertTrue(LiveTurns.leftOpenedApp("com.android.contacts", "com.google.android.apps.nexuslauncher"));
        assertTrue(LiveTurns.leftOpenedApp("com.android.contacts", "com.whatsapp"));
        assertFalse(LiveTurns.leftOpenedApp("com.android.contacts", "com.android.contacts"));
        assertFalse("a permission window over the opened app is not leaving",
                LiveTurns.leftOpenedApp("com.android.contacts", "com.google.android.permissioncontroller"));
        assertFalse("the keyboard over the opened app is not leaving",
                LiveTurns.leftOpenedApp("com.android.contacts", "com.google.android.inputmethod.latin"));
        assertFalse(LiveTurns.leftOpenedApp("com.android.contacts", null));
        assertTrue(LiveTurns.overlayPackage("com.android.permissioncontroller"));
        assertTrue(LiveTurns.overlayPackage("com.samsung.android.honeyboard"));
        assertFalse(LiveTurns.overlayPackage("com.android.contacts"));
        assertFalse("a running, unpaused task follows its own tap or link",
                LiveTurns.taskSwitchEnds(true, false, "com.samsung.android.messaging",
                        "com.google.android.apps.messaging"));
        assertFalse("Home while the task still runs is taken as the new front app",
                LiveTurns.taskSwitchEnds(true, false, "com.android.contacts",
                        "com.google.android.apps.nexuslauncher"));
        assertTrue("a paused task ends when another app or Home opens",
                LiveTurns.taskSwitchEnds(true, true, "com.samsung.android.messaging",
                        "com.google.android.apps.messaging"));
        assertTrue("a finished task ends when the person opens another app or Home",
                LiveTurns.taskSwitchEnds(false, false, "com.android.contacts",
                        "com.google.android.apps.nexuslauncher"));
        assertFalse(LiveTurns.taskSwitchEnds(true, false, "com.android.contacts", "com.android.contacts"));
        String live = source("app/src/main/java/app/maya/CodexLive.java");
        assertTrue(live.contains("private static boolean taskSwitchedAway()"));
        assertTrue(live.contains("private static void useTaskOpen()"));
        assertTrue(live.contains("LiveTurns.taskSwitchEnds(ses.running, taskPaused, byTaskPkg, front)"));
        assertTrue(live.contains("if (taskSwitchedAway()) {"));
    }

    @Test
    public void phoneCallOrLockedScreenEndsLiveVoiceBeforeTaskPause() {
        assertEquals(LiveTurns.Block.SCREEN, LiveTurns.block(true, true, 0, false));
        assertEquals(LiveTurns.Block.CALL, LiveTurns.block(true, false, 1, false));
        assertEquals(LiveTurns.Block.PAUSED, LiveTurns.block(true, false, 0, false));
        assertEquals("ChatGPT's own communication mode is not a phone call",
                LiveTurns.Block.PAUSED, LiveTurns.block(true, false, 3, true));
        assertTrue(LiveTurns.endsCall(LiveTurns.Block.SCREEN));
        assertTrue(LiveTurns.endsCall(LiveTurns.Block.CALL));
        assertFalse(LiveTurns.endsCall(LiveTurns.Block.PAUSED));
    }

    @Test
    public void pausedTaskClosesTheMicAndOnlyATapResumesIt() throws Exception {
        assertFalse(LiveTurns.listensWhilePaused(true));
        assertTrue(LiveTurns.listensWhilePaused(false));
        assertFalse(LiveTurns.sendsWordsWhilePaused(true));
        assertTrue(LiveTurns.sendsWordsWhilePaused(false));
        String live = source("app/src/main/java/app/maya/CodexLive.java");
        assertFalse("speech never resumes a paused task", live.contains("goOn("));
        assertFalse(live.contains("resumePausedTask"));
        assertTrue(live.contains("!LiveTurns.sendsWordsWhilePaused(taskPaused)"));
        assertTrue(live.contains("static void resumedByTap()"));
        assertTrue(live.contains("LiveTalk.pauseForTask();"));
        assertTrue(live.contains("LiveTalk.resumeFromTap();"));
        assertTrue(live.contains("pauseCloudMic();"));
        assertTrue(live.contains("resumeCloudMic();"));
        String talk = source("app/src/main/java/app/maya/LiveTalk.java");
        assertTrue(talk.contains("!LiveTurns.listensWhilePaused(pausedTask)"));
        assertTrue(talk.contains("static void pauseForTask()"));
        assertTrue(talk.contains("static void resumeFromTap()"));
        String bar = source("app/src/main/java/app/maya/VoiceBar.java");
        assertTrue("tapping the live bar resumes with both providers", bar.contains("boolean taps = CodexLive.on();"));
        String bubble = source("app/src/main/java/app/maya/Bubble.java");
        assertTrue(bubble.contains("CodexLive.resumedByTap();"));
    }

    @Test
    public void oneVoiceIsSelectedBeforeFirstReplyAndSavedOnlyWhenSet() throws Exception {
        assertEquals("saved", Voice.voiceChoice("com.google.android.tts", "com.google.android.tts", "saved",
                "default", java.util.Arrays.asList("saved", "other"), "default"));
        assertEquals("the engine asked for is not the actual engine", "default",
                Voice.voiceChoice("com.google.android.tts", "com.samsung.SMT", "saved", "default",
                        java.util.Arrays.asList("saved", "other"), "default"));
        assertEquals("a missing voice takes the engine default", "default",
                Voice.voiceChoice("com.google.android.tts", "com.google.android.tts", "gone", "default",
                        java.util.Arrays.asList("other"), "default"));
        assertEquals("a later default voice picked by the person wins over the remembered one", "new-default",
                Voice.voiceChoice("com.google.android.tts", "com.google.android.tts", "saved", "old-default",
                        java.util.Arrays.asList("saved", "new-default"), "new-default"));
        assertTrue(Voice.voiceSet(android.speech.tts.TextToSpeech.SUCCESS));
        assertFalse(Voice.voiceSet(android.speech.tts.TextToSpeech.ERROR));
        String voice = source("app/src/main/java/app/maya/Voice.java");
        assertTrue(voice.contains("private static String actualEngine(TextToSpeech t)"));
        assertTrue(voice.contains("voiceSet(tts.setVoice(v))"));
        assertTrue(voice.contains("putString(\"engine\", actualEngine(tts))"));
        assertTrue(voice.contains(".putString(\"default\", defName == null ? \"\" : defName)"));
        assertTrue(voice.contains("private static boolean restoreBaseVoice()"));
        assertTrue(voice.contains("return voiceSet(tts.setVoice(baseVoice));"));
        assertFalse("without a base voice, voice switching is skipped", Voice.canSwitchBaseVoice(false));
        assertTrue(Voice.canSwitchBaseVoice(true));
        assertFalse("no base voice means no language switching",
                Voice.switchForReply(false, "La reunión empieza a las tres de la tarde en la sala.", "en", "es"));
        assertTrue(Voice.switchForReply(true, "La reunión empieza a las tres de la tarde en la sala.", "en", "es"));
        assertFalse(Voice.switchForReply(true, "Hola", "en", "es"));
        assertTrue("a failed restore still speaks with the engine's voice", voice.contains("else if (switching) {"));
        assertTrue(voice.contains("restoreBaseVoice(); // back to the one chosen voice"));
        assertFalse("restore failure never returns before speak", voice.contains("if (!restoreBaseVoice())"));
        assertFalse(voice.contains("rememberedVoice"));
    }

    @Test
    public void chatGptPageStartsWithStoredSoundAndLaterUsesCurrentSetting() throws Exception {
        String template = "soundOn = __SOUND__;";
        assertEquals("soundOn = false;", CodexLive.pageWithSound(template, false));
        assertEquals("soundOn = true;", CodexLive.pageWithSound(template, true));
        String live = source("app/src/main/java/app/maya/CodexLive.java");
        assertTrue(live.contains("pageWithSound(PAGE, liveSound(app))"));
        assertTrue(live.contains("\"sound(\" + liveSound(app) + \")\""));
        assertTrue(live.contains("\"sound(\" + liveSound(c) + \")\""));
        assertFalse("no fixed mute timer or fixed false value", live.contains("sound(false)"));
        assertTrue(live.contains("taskPause(true)"));
    }

    @Test
    public void mutedLiveBarShowsVoiceOffMessageAndTurnOnButtonWithoutPushingEndOff() throws Exception {
        assertTrue(VoiceBar.showVoiceOff(true, false));
        assertFalse(VoiceBar.showVoiceOff(true, true));
        assertFalse(VoiceBar.showVoiceOff(false, false));
        assertFalse(VoiceBar.showVoiceOff(false, true));

        String strings = source("app/src/main/res/values/strings.xml");
        assertTrue(strings.contains("<string name=\"live_voice_off\">Maya\\'s voice is off</string>"));
        assertTrue(strings.contains("<string name=\"live_turn_on\">Turn on</string>"));

        String bar = source("app/src/main/java/app/maya/VoiceBar.java");
        assertTrue(bar.contains("R.string.live_voice_off"));
        assertTrue(bar.contains("R.string.live_turn_on"));
        assertTrue(bar.contains("mutedNote.setMaxLines(2)"));
        assertTrue(bar.contains("new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1)"));
        assertTrue(bar.contains("CodexLive.setLiveSound(c, true)"));
        assertTrue(bar.contains("end.setMinWidth(0)"));
        assertTrue(bar.contains("turnOnButton.setMinWidth(0)"));
        assertTrue(bar.contains("refreshSound();"));

        String chat = source("app/src/main/java/app/maya/ChatActivity.java");
        String bubble = source("app/src/main/java/app/maya/Bubble.java");
        assertTrue(chat.contains("liveBar.setLiveStatus(status);\n                paintSpeaker();"));
        assertTrue(bubble.contains("liveBar.setLiveStatus(status);\n                    paintSpeakerIcon();"));
    }
}
