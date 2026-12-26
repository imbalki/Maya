package app.maya;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** An app that wants the person's data, or its terms accepted, is answered by the person; everything else goes on. */
public class ConsentTest {
    private static final String SMART = "Personal data intelligence accesses your usage data to provide clipping options for notes. "
            + "You can turn this off at any time in Settings.";

    // ------------------------------------------------------------------ when it asks

    @Test
    public void aPopUpAboutUsageDataAsksWithNoTextBox() {
        Consent.Notice n = popup("OK", "Smart Suggestions", SMART);
        assertNotNull(n);
        assertEquals(Consent.About.DATA, n.about);
        for (String w : new String[]{"Agree", "Accept", "Allow", "Continue", "Yes", "Turn on", "Got it", "I understand", "Agree and continue", "Next",
                "OK, got it", "Allow access"}) {
            assertNotNull(w, popup(w, "Smart Suggestions", SMART));
        }
    }

    @Test
    public void sayingNoIsFree() {
        for (String w : new String[]{"Cancel", "No thanks", "Not now", "Skip", "Close", "Back", "Don't allow", "Don’t agree", "Disagree", "Decline", "Deny",
                "Later", "Maybe later", "Only necessary", "Reject all", "Continue without accepting", "Accept only essential cookies", "रद्द करें", "வேண்டாம்"}) {
            assertNull(w, popup(w, "Smart Suggestions", SMART));
        }
    }

    @Test
    public void anOrdinaryOkGoesOn() {
        assertNull(popup("OK", "Note saved", "Your note was saved in Garden."));
        assertNull(popup("OK", "Sort by", "Date modified", "Title"));
        assertNull(popup("Continue", "Your data couldn't be read.", "Try again later."));
        assertNull(popup("OK", "We never share your personal information."));
        assertNull(popup("Continue", "Sign in to access your data on all devices."));
        assertNull(popup("OK", "Mobile data is off. Turn on mobile data to use the internet."));
        assertNull(popup("OK", "Offer ends Sunday. Terms and conditions apply."));
        assertNull(popup("Save", "Smart Suggestions", SMART));
    }

    @Test
    public void termsAsk() {
        for (String s : new String[]{"By continuing, you agree to our Terms of Service and Privacy Policy.",
                "Please read and accept the licence agreement.", "We've updated our privacy policy. Please take a look."}) {
            Consent.Notice n = popup("Continue", "Welcome", s);
            assertNotNull(s, n);
            assertEquals(s, Consent.About.TERMS, n.about);
        }
        assertNotNull(popup("Sign up", "By signing up, you agree to our Terms of Service."));
        assertNull("nothing says that it agrees", popup("Sign up", "Join the garden club", "Read our privacy policy to learn more about us."));
        assertNull(popup("Continue with e-mail", "Join the garden club"));
    }

    @Test
    public void aLinkOrARowAboutPrivacyIsNoNotice() {
        ScreenWalk.Tree next = button("Next");
        root(text("Roses in winter"), text("How to look after roses when it is cold."), next, button("Privacy policy"), button("Terms of service"));
        assertNull(on(next));
        ScreenWalk.Tree ok = button("OK");
        root(row("Display"), row("Privacy"), row("Permissions, account activity, personal data"), ok);
        assertNull(on(ok));
        // another row of a list
        ScreenWalk.Tree in = button("Continue"), list = new ScreenWalk.Tree("", "", "", "", "", "androidx.recyclerview.widget.RecyclerView", 0, 0, 1000, 1000,
                false, false, true, true, false);
        list.add(ScreenWalk.Tree.group(0, 0, 1000, 100, text("Continue reading"), in),
                ScreenWalk.Tree.group(0, 100, 1000, 200, text("Study: apps collect your personal data and share it")));
        root(list);
        assertNull(on(in));
    }

    @Test
    public void boxes() {
        assertNotNull(tick("I agree to the Terms of Service and the Privacy Policy", true));
        assertNotNull(tick("Send usage data to help us improve", true));
        assertNull("taking the tick away", tick("I agree to the Terms of Service and the Privacy Policy", false));
        assertNull(tick("Show the large pictures", true));
        assertNull(tick("Buy milk", true));
        assertNull(tick("Do not share my personal information", true));
    }

    @Test
    public void hindiAndTamil() {
        assertEquals(Consent.About.DATA, popup("ठीक है", "यह ऐप सुझाव देने के लिए आपके उपयोग डेटा का इस्तेमाल करता है।").about);
        assertEquals(Consent.About.TERMS, popup("सहमत हूं", "जारी रखने पर आप हमारी सेवा की शर्तों से सहमत होते हैं।").about);
        assertEquals(Consent.About.DATA, popup("சரி", "பரிந்துரைகளை வழங்க இந்த ஆப் உங்கள் பயன்பாட்டுத் தரவைப் பயன்படுத்தும்.").about);
        assertEquals(Consent.About.TERMS, popup("ஒப்புக்கொள்கிறேன்", "தொடர்ந்தால் எங்கள் சேவை விதிமுறைகளை ஏற்கிறீர்கள்.").about);
        assertNull(popup("ठीक है", "नोट सेव हो गया।"));
        assertNull(popup("சரி", "குறிப்பு சேமிக்கப்பட்டது."));
        assertNull(popup("रद्द करें", "यह ऐप सुझाव देने के लिए आपके उपयोग डेटा का इस्तेमाल करता है।"));
    }

    @Test
    public void anUnreadNoticeAsksOnlyWhereTheButtonSaysAgree() {
        ScreenWalk.Tree agree = button("I agree"), ok = button("OK");
        root(agree);
        assertEquals(Consent.About.UNREAD, on(agree).about);
        root(ok);
        assertNull(on(ok));
    }

    @Test
    public void aLongPageCountsOnlyNearTheButton() {
        List<Consent.Line> page = new ArrayList<>();
        for (int i = 0; i < 40; i++) page.add(new Consent.Line("Companies collect your data and share your personal information with others, study " + i + " says.", false));
        assertNull(Consent.find(words("OK"), null, Collections.singletonList(page), true, false));
        assertNotNull(Consent.find(words("OK"), null, Arrays.asList(page.subList(0, 1), page), true, false));
    }

    // ------------------------------------------------------------------ web pages (scripts/pagefacts-chrome.sh ran them in Chrome)

    @Test
    public void cookieBanner() throws Exception {
        Consent.Notice n = page("consent-cookies", "all", "Accept all");
        assertNotNull(n);
        assertNull(page("consent-cookies", "necessary", "Only necessary"));
        assertNull(page("consent-cookies", "reject", "Reject all"));
        assertNull("the link at the foot of the page", page("consent-cookies", "footer", "Privacy policy"));
    }

    @Test
    public void articleAndSignUpPage() throws Exception {
        assertNull(page("consent-article", "next", "Next"));
        assertNull(page("consent-article", "ok", "OK"));
        assertNotNull(page("consent-terms", "signup", "Sign up"));
        assertNull(page("consent-terms", "cancel", "Cancel"));
        assertNotNull(page("consent-terms", "box", "I agree to the Terms of Service and the Privacy Policy"));
        assertNotNull(page("consent-terms", "tick", "I agree to the Terms of Service and the Privacy Policy"));
        assertNull(page("consent-terms", "news", "Show the large pictures"));
    }

    @Test
    public void aPagesOwnDialog() {
        assertNotNull(BrowserTools.dialogNotice("By continuing you agree to our terms of use.\nGo on?"));
        assertNull(BrowserTools.dialogNotice("Leave this page?"));
    }

    // ------------------------------------------------------------------ the card

    @Test
    public void theCardForTheHelperApp() throws Exception {
        String card = Consent.card(popup("OK", "Smart Suggestions", SMART), "OK", "Samsung Notes", "Smart Suggestions", WORDS);
        assertEquals("Samsung Notes wants to use your data\n\n"
                + "The pop-up comes from Smart Suggestions, another app on this phone. It says Personal data intelligence will access your usage data to provide "
                + "clipping options for notes. If you agree, Maya taps “OK” and allows this.\n\n"
                + "The notice's own words:\n“Smart Suggestions\n" + SMART + "”", card);
    }

    @Test
    public void theCardsForTermsAndCookies() throws Exception {
        String terms = Consent.card(popup("Continue", "Welcome", "By continuing, you agree to our Terms of Service and Privacy Policy."), "Continue",
                "Garden", null, WORDS);
        assertTrue(terms, terms.startsWith("Garden wants you to accept its terms\n\nIt says: “By continuing, you agree to our Terms of Service and Privacy Policy.” "
                + "If you agree, Maya taps “Continue” and accepts its terms and privacy policy for you.\n\nThe notice's own words:\n“Welcome\n"));
        String cookies = Consent.card(page("consent-cookies", "all", "Accept all"), "Accept all", "garden.example", null, WORDS);
        assertEquals("garden.example wants to use cookies\n\nIt says: “We and our partners use cookies to show you ads that fit you and to count visits.” "
                + "If you agree, Maya taps “Accept all” and allows this.\n\nThe notice's own words:\n“We value your privacy\n"
                + "We and our partners use cookies to show you ads that fit you and to count visits.”", cookies);
        String slogan = Consent.card(popup("Accept all", "We value your privacy", "Choose what you like."), "Accept all", "Garden", null, WORDS);
        assertTrue(slogan, slogan.startsWith("Garden wants you to agree to something\n\nIt says: “We value your privacy” "));
        assertTrue(Consent.card(page("consent-cookies", "all", "Accept all"), "Accept all", null, null, WORDS).startsWith("This website wants to use "));
    }

    @Test
    public void anUnreadCardSaysSo() {
        ScreenWalk.Tree agree = button("I agree");
        root(agree);
        String card = Consent.card(on(agree), "I agree", "Garden", null, WORDS);
        assertEquals("Garden wants you to agree to something\n\nMaya couldn't read what it says. Look at the screen yourself before you answer.", card);
    }

    @Test
    public void itSaysNoMoreThanTheNotice() {
        assertEquals("it may collect your location to show the weather", Consent.says("We may collect your location to show the weather."));
        for (String s : new String[]{"If you turn this on, we collect your location data.", "We only use your data when you ask us to.", "Your data is shared with partners.",
                "आपके डेटा का इस्तेमाल किया जाता है।"}) {
            assertNull(s, Consent.says(s));
        }
    }

    @Test
    public void longNoticesAreCutWithTheRestAtHand() {
        StringBuilder more = new StringBuilder(SMART);
        for (int i = 0; i < 12; i++) more.append(" It also keeps a list of the notes you open often.");
        String own = WORDS.get(R.string.maya_consent_own_words);
        String card = Consent.card(popup("OK", more.toString()), "OK", "Garden", null, WORDS), cut = Consent.shorter(card, own);
        assertTrue(card.contains(more));
        assertTrue(cut.length() < card.length() && cut.endsWith("…") && card.startsWith(cut.substring(0, cut.length() - 1)));
        assertNull(Consent.shorter(Consent.card(popup("OK", SMART), "OK", "Garden", null, WORDS), own));
        assertFalse(Consent.spoken(card, own).contains(own));
        assertTrue(Consent.spoken(card, own).endsWith("allows this."));
    }

    // ------------------------------------------------------------------ the answer

    @Test
    public void theSameNoticeAsksOnceInATask() {
        Consent.Notice a = popup("OK", SMART), b = popup("OK", "This app collects your location to show the weather.");
        assertFalse(Consent.hasAgreed("r:1", "app", a));
        Consent.agreed("r:1", "app", a);
        assertTrue(Consent.hasAgreed("r:1", "app", popup("Continue", SMART)));
        assertFalse("another notice", Consent.hasAgreed("r:1", "app", b));
        assertFalse("another task", Consent.hasAgreed("r:2", "app", a));
        assertFalse("another app", Consent.hasAgreed("r:1", "other", a));
        assertFalse("more than was agreed to", Consent.hasAgreed("r:1", "app", popup("OK", SMART, "It shares your personal data with partners.")));
    }

    @Test
    public void notAgreeingPressesNothing() {
        assertTrue(Consent.refused("DENIED by the user").startsWith("NOT AGREED"));
        assertTrue(Consent.refused("CHANGES: use the other app").contains("use the other app"));
        assertTrue(Consent.refused("NOT ANSWERED").startsWith("NOT ANSWERED"));
    }

    @Test
    public void theButtonsSayWhatTheyDo() {
        assertEquals("Agree", WORDS.get(MayaCards.yes(MayaCards.Action.CONSENT, 0)));
        assertEquals("Don't agree", WORDS.get(MayaCards.no(MayaCards.Action.CONSENT, 0)));
        assertEquals("others keep theirs", 7, MayaCards.yes(MayaCards.Action.PAYMENT, 7));
    }

    // ------------------------------------------------------------------ in the phone's own apps, and Android's questions

    @Test
    public void aPlainOkInNotesDoesNotLiftIt() throws Exception {
        String notes = "com.samsung.android.app.notes";
        ScreenWalk.Tree ok = button("OK");
        ok.pkg = notes;
        ScreenWalk.Tree root = root(text("Smart Suggestions"), text(SMART), ok);
        root.pkg = notes;
        assertNotNull(on(ok));
        String src = source("Tools.java");
        int notice = src.indexOf("return consentCard(notice, target, hit, labels, pkg);"), plain = src.indexOf("PlainOk.", src.indexOf("consentNotice(target, hit, labels)"));
        assertTrue("the notice is asked about before a plain OK is let go", notice > 0 && plain > notice);
        String find = src.substring(src.indexOf("private static Consent.Notice consentNotice("), src.indexOf("private static AccessibilityNodeInfo boxToTick("));
        assertFalse(find.contains("PlainOk"));
    }

    @Test
    public void androidsOwnQuestionsKeepTheirWay() {
        assertTrue(Consent.androidAsks("com.google.android.permissioncontroller"));
        assertTrue(Consent.androidAsks("com.google.android.packageinstaller"));
        assertFalse(Consent.androidAsks("com.samsung.android.app.notes"));
    }

    // ------------------------------------------------------------------

    private static List<String> words(String w) {
        return Collections.singletonList(w);
    }

    private static Consent.Notice popup(String button, String... texts) {
        ScreenWalk.Tree b = button(button);
        ScreenWalk.Tree[] kids = new ScreenWalk.Tree[texts.length];
        for (int i = 0; i < texts.length; i++) kids[i] = text(texts[i]);
        root(ScreenWalk.Tree.group(0, 0, 1000, 800, kids), ScreenWalk.Tree.group(0, 800, 1000, 900, button("Cancel"), b));
        return on(b);
    }

    private static Consent.Notice on(ScreenWalk.Tree b) {
        return Consent.find(words(b.words), null, Consent.around(b), false, false);
    }

    private static Consent.Notice tick(String label, boolean empty) {
        return Consent.find(words(label), empty, Collections.emptyList(), false, false);
    }

    private static ScreenWalk.Tree root(ScreenWalk.Tree... kids) {
        return ScreenWalk.Tree.win(0, 0, 1000, 2000, kids);
    }

    private static ScreenWalk.Tree text(String s) {
        return ScreenWalk.Tree.text(s, 0, 0, 1000, 100);
    }

    private static ScreenWalk.Tree button(String s) {
        return ScreenWalk.Tree.button(s, 0, 800, 200, 900);
    }

    private static ScreenWalk.Tree row(String s) {
        return ScreenWalk.Tree.button("", 0, 0, 1000, 100).add(text(s));
    }

    /** What browser.js said about the item marked so on the test page, judged with the words of its button. */
    private static Consent.Notice page(String page, String item, String label) throws Exception {
        String env = System.getenv("MAYA_PAGEFACTS_DIR");
        File dir = new File(env != null && !env.trim().isEmpty() ? env.trim() : "app/build/pagefacts");
        if (!dir.isDirectory()) dir = new File("build/pagefacts");
        String json = new String(Files.readAllBytes(new File(dir, page + ".notice." + item + ".json").toPath()), StandardCharsets.UTF_8);
        List<List<Consent.Line>> near = new ArrayList<>();
        Matcher level = Pattern.compile("\\[(?:\"(?:[^\"\\\\]++|\\\\.)*+\"(?:, )?+)++\\]").matcher(json);
        while (level.find()) {
            List<Consent.Line> lines = new ArrayList<>();
            Matcher s = Pattern.compile("\"((?:[^\"\\\\]++|\\\\.)*+)\"").matcher(level.group());
            while (s.find()) lines.add(new Consent.Line(s.group(1), false));
            near.add(lines);
        }
        assertFalse(page + " " + item, near.isEmpty());
        return Consent.find(words(label), json.contains("\"tick\": null") ? null : (Boolean) json.contains("\"tick\": true"), near, true,
                json.contains("\"popup\": true"));
    }

    /** The app's own strings, from the resource file. */
    private static final Consent.Words WORDS = (id, args) -> {
        try {
            String name = null;
            for (java.lang.reflect.Field f : R.string.class.getFields()) if (f.getInt(null) == id) name = f.getName();
            Path p = Paths.get("app/src/main/res/values/strings_maya_consent.xml");
            if (!Files.isRegularFile(p)) p = Paths.get("src/main/res/values/strings_maya_consent.xml");
            Matcher m = Pattern.compile("name=\"" + name + "\">([^<]*)<").matcher(new String(Files.readAllBytes(p), StandardCharsets.UTF_8));
            assertTrue(name, m.find());
            return String.format(m.group(1).replace("\\'", "'"), args);
        } catch (java.io.IOException | IllegalAccessException e) {
            throw new AssertionError(e);
        }
    };

    private static String source(String name) throws Exception {
        Path p = Paths.get("app/src/main/java/app/maya/" + name);
        if (!Files.isRegularFile(p)) p = Paths.get("src/main/java/app/maya/" + name);
        return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    }
}
