package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** An app is found by its everyday name only when no label matched, and only that very app. */
public class KnownAppsTest {
    @Test
    public void onlyTheNamesOnTheList() {
        assertEquals("com.samsung.android.app.notes", KnownApps.pkg("Samsung Notes"));
        assertEquals("com.samsung.android.app.notes", KnownApps.pkg(" samsung note "));
        assertEquals("com.sec.android.app.sbrowser", KnownApps.pkg("Samsung Internet"));
        assertEquals("com.samsung.android.calendar", KnownApps.pkg("Samsung Calendar"));
        assertEquals("com.sec.android.app.clockpackage", KnownApps.pkg("Samsung Clock"));
        for (String s : new String[]{"Notes", "Samsung", "Samsung Notes Pro", "Samsun Notes", "Samsung Pay", "Google Notes", "", null}) assertNull(s, KnownApps.pkg(s));
    }

    @Test
    public void labelsComeFirstAndItMustBeInstalled() throws Exception {
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        String open = tools.substring(tools.indexOf("private String openApp("));
        int labels = open.indexOf("l.equals(q) ? 3"), known = open.indexOf("if (top.size() != 1)"),
                none = open.indexOf("No installed app matches");
        assertTrue(labels > 0 && known > labels && none > known);
        assertTrue("among the apps on this phone", open.substring(known, none).contains("for (ResolveInfo ri : launchables())"));
    }

    @Test
    public void everydayNamesOpenThePhonesOwnChoice() throws Exception {
        assertEquals(KnownApps.Usual.SMS, KnownApps.usual("Messages"));
        assertEquals(KnownApps.Usual.PHONE, KnownApps.usual(" phone "));
        assertEquals(KnownApps.Usual.BROWSER, KnownApps.usual("Browser"));
        assertEquals(KnownApps.Usual.MAIL, KnownApps.usual("Email"));
        for (String s : new String[]{"Google Messages", "Gmail", "Notes", "", null}) assertNull(s, KnownApps.usual(s));
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        String open = tools.substring(tools.indexOf("private String openApp("));
        int usual = open.indexOf("KnownApps.usual("), several = open.indexOf("Several apps match");
        assertTrue("before the user is asked which", usual > 0 && several > usual);
    }
}
