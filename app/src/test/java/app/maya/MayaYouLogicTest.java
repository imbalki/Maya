package app.maya;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Pure JVM tests for piece N4: every state sentence choice, count and row list, unknown states included. */
public class MayaYouLogicTest {
    @Test
    public void readyStateChoices() {
        assertEquals(MayaYouLogic.Ready.UNKNOWN, MayaYouLogic.readyState(false, true, true));
        assertEquals(MayaYouLogic.Ready.NOT_READY, MayaYouLogic.readyState(true, false, true));
        assertEquals(MayaYouLogic.Ready.NOT_READY, MayaYouLogic.readyState(true, true, false));
        assertEquals(MayaYouLogic.Ready.READY, MayaYouLogic.readyState(true, true, true));
    }

    @Test
    public void brainStateChoices() {
        assertEquals(MayaYouLogic.Brain.UNKNOWN,
                MayaYouLogic.brain(null, true, false, false, true, false, "").kind);
        assertEquals(MayaYouLogic.Brain.NOT_SET_UP,
                MayaYouLogic.brain(false, true, false, false, true, false, "").kind);
        assertEquals(MayaYouLogic.Brain.NOT_SET_UP,
                MayaYouLogic.brain(true, true, true, false, true, false, "").kind);

        MayaYouLogic.BrainState free = MayaYouLogic.brain(true, true, false, false, true, false, "");
        assertEquals(MayaYouLogic.Brain.FREE_AI, free.kind);
        assertEquals("", free.detail);
        assertEquals(MayaYouLogic.Brain.FREE_AI,
                MayaYouLogic.brain(true, true, false, false, false, true, "Big Pickle").kind);

        MayaYouLogic.BrainState model = MayaYouLogic.brain(true, true, false, true, false, false,
                "DeepSeek V4.1 Flash");
        assertEquals(MayaYouLogic.Brain.MODEL, model.kind);
        assertEquals("DeepSeek V4.1 Flash", model.detail);
        assertEquals(MayaYouLogic.Brain.MODEL,
                MayaYouLogic.brain(true, false, false, false, true, false, "Claude Code").kind);
        assertEquals(MayaYouLogic.Brain.UNKNOWN,
                MayaYouLogic.brain(true, true, false, true, false, false, "  ").kind);
    }

    @Test
    public void languageSummaryChoices() {
        assertNull(MayaYouLogic.languageSummary(null));
        assertEquals("", MayaYouLogic.languageSummary(""));
        assertEquals("English, Hindi", MayaYouLogic.languageSummary("en-IN,hi-IN"));
        assertEquals("Tamil", MayaYouLogic.languageSummary("ta-IN"));
        assertEquals("English, Hindi", MayaYouLogic.languageSummary("en-US, hi-IN, en-IN"));
        assertEquals("xx-YY", MayaYouLogic.languageSummary("xx-YY"));
    }

    @Test
    public void savedChoicesCountPeopleAlwaysOk() {
        assertNull(MayaYouLogic.alwaysOkPeople(null));
        assertEquals(Integer.valueOf(0), MayaYouLogic.alwaysOkPeople(new ArrayList<>()));
        List<SendRules.Store.Rule> rules = Arrays.asList(
                new SendRules.Store.Rule(SendRules.Channel.CALL, SendRules.Choice.ALWAYS, "#1", "A"),
                new SendRules.Store.Rule(SendRules.Channel.SMS, SendRules.Choice.ALWAYS, "#1", "A"),
                new SendRules.Store.Rule(SendRules.Channel.WHATSAPP, SendRules.Choice.ALWAYS, "#2", "B"),
                new SendRules.Store.Rule(SendRules.Channel.MAIL, SendRules.Choice.NEVER, "#3", "C"));
        assertEquals(Integer.valueOf(2), MayaYouLogic.alwaysOkPeople(rules));
    }

    @Test
    public void extrasSummaryChoices() {
        assertEquals(Arrays.asList(MayaYouLogic.ExtraSummary.AUTOMATIC_TASKS,
                        MayaYouLogic.ExtraSummary.BUBBLE, MayaYouLogic.ExtraSummary.LOOK),
                MayaYouLogic.extrasSummary(2, true, true));
        assertEquals(Arrays.asList(MayaYouLogic.ExtraSummary.LOOK),
                MayaYouLogic.extrasSummary(0, false, true));
        assertEquals(Arrays.asList(MayaYouLogic.ExtraSummary.NONE),
                MayaYouLogic.extrasSummary(0, false, false));
        assertEquals(Arrays.asList(MayaYouLogic.ExtraSummary.UNKNOWN),
                MayaYouLogic.extrasSummary(null, true, true));
        assertEquals(Arrays.asList(MayaYouLogic.ExtraSummary.UNKNOWN),
                MayaYouLogic.extrasSummary(1, null, true));
    }

    @Test
    public void youRowsOrderAndOmissions() {
        assertEquals(Arrays.asList(MayaYouLogic.YouRow.CHECK, MayaYouLogic.YouRow.BRAIN,
                        MayaYouLogic.YouRow.HOW, MayaYouLogic.YouRow.VOICE, MayaYouLogic.YouRow.SAVED,
                        MayaYouLogic.YouRow.EXTRAS, MayaYouLogic.YouRow.SHOW_HOW,
                        MayaYouLogic.YouRow.ABOUT, MayaYouLogic.YouRow.ADVANCED),
                MayaYouLogic.youRows(true, true, true, true, true, true, true));
        assertEquals(Arrays.asList(MayaYouLogic.YouRow.CHECK, MayaYouLogic.YouRow.ADVANCED),
                MayaYouLogic.youRows(false, false, false, false, false, false, false));
    }

    @Test
    public void extraRowsShowOnlyWorkingScreens() {
        assertEquals(Arrays.asList(MayaYouLogic.ExtraRow.AUTOMATIC_TASKS, MayaYouLogic.ExtraRow.BUBBLE,
                        MayaYouLogic.ExtraRow.LOOK),
                MayaYouLogic.extraRows(MayaYouLogic.EXTRA_SCREENS));
        assertEquals(Arrays.asList(MayaYouLogic.ExtraRow.AUTOMATIC_TASKS, MayaYouLogic.ExtraRow.BUBBLE,
                        MayaYouLogic.ExtraRow.SHORTCUTS, MayaYouLogic.ExtraRow.HOME_STYLE,
                        MayaYouLogic.ExtraRow.LOOK),
                MayaYouLogic.extraRows(new MayaYouLogic.ExtraScreens(true, true, true, true, true)));
        assertTrue(MayaYouLogic.extraRows(new MayaYouLogic.ExtraScreens(false, false, false, false, false))
                .isEmpty());
    }

    @Test
    public void automaticCountsAndUnknown() {
        assertEquals(Integer.valueOf(2), MayaYouLogic.automaticOn(2, 0, 0));
        assertEquals(Integer.valueOf(0), MayaYouLogic.automaticOn(0, 0, 0));
        assertEquals(Integer.valueOf(5), MayaYouLogic.automaticOn(1, 2, 2));
        assertNull(MayaYouLogic.automaticOn(null, 1, 1));
        assertNull(MayaYouLogic.automaticOn(1, null, 1));
        assertNull(MayaYouLogic.automaticOn(1, 1, null));

        assertEquals(MayaYouLogic.Toggle.ON, MayaYouLogic.toggle(true));
        assertEquals(MayaYouLogic.Toggle.OFF, MayaYouLogic.toggle(false));
        assertEquals(MayaYouLogic.Toggle.UNKNOWN, MayaYouLogic.toggle(null));

        assertEquals(MayaYouLogic.LookMode.FOLLOW_PHONE, MayaYouLogic.lookMode(MayaSettings.MODE_PHONE));
        assertEquals(MayaYouLogic.LookMode.LIGHT, MayaYouLogic.lookMode(MayaSettings.MODE_LIGHT));
        assertEquals(MayaYouLogic.LookMode.DARK, MayaYouLogic.lookMode(MayaSettings.MODE_DARK));
        assertEquals(MayaYouLogic.LookMode.UNKNOWN, MayaYouLogic.lookMode(null));
        assertEquals(MayaYouLogic.LookMode.UNKNOWN, MayaYouLogic.lookMode("sepia"));
    }

    @Test
    public void aboutRowsAndUpdatesStates() {
        assertEquals(Arrays.asList(MayaYouLogic.AboutRow.HELP, MayaYouLogic.AboutRow.CHECK,
                        MayaYouLogic.AboutRow.REPORT, MayaYouLogic.AboutRow.PRIVACY,
                        MayaYouLogic.AboutRow.UPDATES, MayaYouLogic.AboutRow.BACKUP,
                        MayaYouLogic.AboutRow.RESTORE, MayaYouLogic.AboutRow.LICENCES),
                MayaYouLogic.aboutRows(true));
        assertEquals(Arrays.asList(MayaYouLogic.AboutRow.HELP, MayaYouLogic.AboutRow.CHECK,
                        MayaYouLogic.AboutRow.REPORT, MayaYouLogic.AboutRow.PRIVACY,
                        MayaYouLogic.AboutRow.BACKUP, MayaYouLogic.AboutRow.RESTORE,
                        MayaYouLogic.AboutRow.LICENCES),
                MayaYouLogic.aboutRows(false));

        assertEquals(MayaYouLogic.Updates.NOT_SUPPORTED, MayaYouLogic.updatesState(false, false, true, false));
        assertEquals(MayaYouLogic.Updates.CHECKING, MayaYouLogic.updatesState(true, true, null, false));
        assertEquals(MayaYouLogic.Updates.UP_TO_DATE, MayaYouLogic.updatesState(true, false, false, false));
        assertEquals(MayaYouLogic.Updates.AVAILABLE, MayaYouLogic.updatesState(true, false, true, false));
        assertEquals(MayaYouLogic.Updates.FAILED, MayaYouLogic.updatesState(true, false, null, true));
        assertEquals(MayaYouLogic.Updates.UNKNOWN, MayaYouLogic.updatesState(true, false, null, false));
    }

    @Test
    public void howMayaWorksChoices() {
        assertFalse(MayaYouLogic.voiceGuidedWorks());
        assertTrue(MayaYouLogic.modeSelectable(MayaYouLogic.Mode.AUTONOMOUS, false));
        assertFalse(MayaYouLogic.modeSelectable(MayaYouLogic.Mode.VOICE_GUIDED, false));
        assertTrue(MayaYouLogic.modeSelectable(MayaYouLogic.Mode.VOICE_GUIDED, true));
        assertFalse(MayaYouLogic.modeSelectable(null, true));
        assertEquals(Arrays.asList(MayaYouLogic.Stop.NEW_CONTACTS, MayaYouLogic.Stop.DELETING,
                        MayaYouLogic.Stop.PUBLIC_POSTS, MayaYouLogic.Stop.PAYMENT),
                MayaYouLogic.alwaysStops());
    }

    @Test
    public void reportChoices() {
        assertEquals(MayaYouLogic.ReportStatus.CHECKING, MayaYouLogic.reportStatus(false, false, false));
        assertEquals(MayaYouLogic.ReportStatus.READY, MayaYouLogic.reportStatus(true, false, true));
        assertEquals(MayaYouLogic.ReportStatus.FAILED, MayaYouLogic.reportStatus(true, true, false));
        assertEquals(MayaYouLogic.ReportStatus.UNKNOWN, MayaYouLogic.reportStatus(true, false, false));
        assertFalse(MayaYouLogic.offerEmail(null));
        assertFalse(MayaYouLogic.offerEmail(""));
        assertFalse(MayaYouLogic.offerEmail("   "));
        assertTrue(MayaYouLogic.offerEmail("set"));
        assertFalse(MayaYouLogic.canCopy(null));
        assertFalse(MayaYouLogic.canCopy("  "));
        assertTrue(MayaYouLogic.canCopy("Maya 2.9.1"));
    }

    @Test
    public void privacyRowsFixedOrder() {
        assertEquals(Arrays.asList(MayaYouLogic.PrivacyRow.AI, MayaYouLogic.PrivacyRow.SPEECH,
                        MayaYouLogic.PrivacyRow.DOWNLOADS, MayaYouLogic.PrivacyRow.MAKERS,
                        MayaYouLogic.PrivacyRow.PHONE),
                MayaYouLogic.privacyRows());
    }

    @Test
    public void stringsFileHasNoFewerChecksAndUsesMayaName() throws Exception {
        File f = new File("src/main/res/values/strings_maya_you.xml");
        if (!f.isFile()) f = new File("app/src/main/res/values/strings_maya_you.xml");
        assertTrue("strings_maya_you.xml must exist", f.isFile());
        String xml = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        assertFalse("There is no Fewer checks", xml.toLowerCase(Locale.ROOT).contains("fewer checks"));
        assertFalse("The name is written Maya, not maya", xml.contains(">maya "));
        assertTrue(xml.contains("Maya"));
    }
}
