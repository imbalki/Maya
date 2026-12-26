package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Plain app and site names, and one human sentence for each phone-tool step. */
public class PlainWordsTest {
    @Test
    public void packagesBecomeAppNamesButSitesStaySites() {
        assertTrue(PlainWords.isPackage("com.whatsapp"));
        assertTrue(PlainWords.isPackage("in.amazon.mShop.android.shopping"));
        assertFalse(PlainWords.isPackage("apple.com"));
        assertFalse(PlainWords.isPackage(null));
        assertEquals("WhatsApp", PlainWords.appName("com.whatsapp"));
        assertEquals("Gmail", PlainWords.appName("com.google.android.gm"));
        assertEquals("Sample", PlainWords.appName("com.example.sample"));
        assertEquals("apple.com", PlainWords.appName("apple.com"));
    }

    @Test
    public void installedNameIsPreferredAndLookupFailureFallsBack() {
        PlainWords.installed = pkg -> "Installed sample";
        try {
            assertEquals("Installed sample", PlainWords.appName("com.example.sample"));
        } finally {
            PlainWords.installed = null;
        }
        assertEquals("Opening WhatsApp", PlainWords.appNames("Opening com.whatsapp"));
        assertEquals("Open WhatsApp", PlainWords.appNames("Open WhatsApp (com.whatsapp)"));
    }

    @Test
    public void linksBecomeOnlyTheirSite() {
        assertEquals("apple.com", PlainWords.site("https://www.apple.com/in/iphone"));
        assertEquals("example.org", PlainWords.site("mobile.example.org/path"));
        assertEquals("example.net", PlainWords.site("example.net/path"));
        assertEquals("not a link", PlainWords.site("not a link"));
        assertEquals("Open apple.com and WhatsApp",
                PlainWords.line("Open https://www.apple.com/in and com.whatsapp"));
    }

    @Test
    public void corePhoneStepsKeepTheirMeaning() {
        PlainWords.Sentence looked = PlainWords.step("mcp__phone__read_screen", "Reading", "");
        assertEquals(PlainWords.Say.LOOKED, looked.say);

        PlainWords.Sentence tapped = PlainWords.step("tap", "Tapping", "Tapped “Send”");
        assertEquals(PlainWords.Say.TAPPED, tapped.say);
        assertEquals("Send", tapped.arg);

        PlainWords.Sentence typed = PlainWords.step("type_text", "Typing “hello”", "");
        assertEquals(PlainWords.Say.TYPED, typed.say);
        assertEquals("hello", typed.arg);

        assertEquals("up", PlainWords.step("scroll", "Scrolling up", "").arg);
        assertEquals("down", PlainWords.step("scroll", "Scrolling down", "").arg);

        PlainWords.Sentence opened = PlainWords.step("open_app", "Opening app",
                "Opened WhatsApp (com.whatsapp).");
        assertEquals(PlainWords.Say.OPENED_APP, opened.say);
        assertEquals("WhatsApp", opened.arg);
    }

    @Test
    public void failuresAndCardsUseSafePlainSentences() {
        assertEquals(PlainWords.Say.APP_MISSING,
                PlainWords.step("open_app", "Opening app", "No installed app matches").say);
        assertEquals(PlainWords.Say.TYPED_NOTHING,
                PlainWords.step("type_text", "Typing “hello”", "NOTHING CHANGED").say);
        assertEquals(PlainWords.Say.OWN_SCREEN,
                PlainWords.step("tap", "Tapping", "BLOCKED by Maya: own screens").say);
        assertEquals(PlainWords.Say.APPROVED,
                PlainWords.step("confirm", "✓ Approved", "").say);
        PlainWords.Sentence auto = PlainWords.step("confirm", "No question needed: open Camera", "");
        assertEquals(PlainWords.Say.NO_QUESTION, auto.say);
        assertEquals("No question needed", auto.english());
        assertEquals(PlainWords.Say.NO_QUESTION,
                PlainWords.step("confirm", "✓ Approved", ApprovalRules.CONFIRM_AUTO).say);
        assertEquals(PlainWords.Say.DENIED,
                PlainWords.step("confirm", "✗ Denied", "").say);
    }

    @Test
    public void webAndUnknownStepsRemainReadable() {
        PlainWords.Sentence search = PlainWords.step("WebSearch", "WebSearch: sample words", "");
        assertEquals(PlainWords.Say.WEB_SEARCH, search.say);
        assertEquals("sample words", search.arg);

        PlainWords.Sentence other = PlainWords.step("future_tool", "Opening com.whatsapp", "");
        assertEquals(PlainWords.Say.HAPPENED, other.say);
        assertEquals("Opening WhatsApp", other.arg);
    }
}
