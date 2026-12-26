package app.maya;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * QA C4: an ordinary scroll must not be stopped. It uses Android's own scroll command, which has no finger
 * ({@link ScreenWalk#scrollPlan}); every finger swipe keeps the full gate, with no exception for scrolling.
 */
public class Q1SafetyTest {

    private static final int W = 1080, H = 1920;

    private static final int ALL_WAYS = ScreenWalk.DOWN | ScreenWalk.UP;

    @Test
    public void scrollSendsAndroidsOwnCommandToThePage() {
        ScreenWalk.Tree row = ScreenWalk.Tree.text("Colour 30", 40, 900, 1000, 924);
        ScreenWalk.Tree page = ScreenWalk.Tree.scrollWeb(0, 80, W, H, ScreenWalk.Tree.group(0, 80, W, H, row))
                .offers(ALL_WAYS);
        win(page, "com.android.chrome");
        assertPlan(page, ScreenWalk.DOWN, false, ScreenWalk.scrollPlan(row, "down", W, H));
        assertPlan(page, ScreenWalk.UP, false, ScreenWalk.scrollPlan(row, "up", W, H));
        assertNull("a page that only moves up and down is not scrolled sideways",
                ScreenWalk.scrollPlan(row, "left", W, H));
        assertNull(ScreenWalk.scrollPlan(row, "sideways", W, H));
        assertNull(ScreenWalk.scrollPlan(null, "down", W, H));
    }

    @Test
    public void scrollOnACheckoutPageMovesThePageAndNeverTheButton() {
        ScreenWalk.Tree next = ScreenWalk.Tree.button("Continue", 40, 200, 1040, 1700);
        ScreenWalk.Tree page = ScreenWalk.Tree.scrollWeb(0, 80, W, H, next).offers(ALL_WAYS);
        win(page, "com.android.chrome");
        assertPlan(page, ScreenWalk.DOWN, false, ScreenWalk.scrollPlan(next, "down", W, H));
    }

    @Test
    public void aSwipeOverATallButtonOnACheckoutPageHasNoScrollingException() {
        ScreenWalk.Tree next = ScreenWalk.Tree.button("Continue", 40, 200, 1040, 1700);
        ScreenWalk.Tree page = ScreenWalk.Tree.scrollWeb(0, 80, W, H, next,
                ScreenWalk.Tree.text("Payment method UPI", 40, 100, 1000, 140),
                ScreenWalk.Tree.text("Total \u20b9 850", 40, 150, 1000, 190)).offers(ALL_WAYS);
        for (ScreenWalk.Kind k : new ScreenWalk.Kind[]{ScreenWalk.Kind.SWIPE, ScreenWalk.Kind.SCROLL,
                ScreenWalk.Kind.DRAG, ScreenWalk.Kind.GESTURE, ScreenWalk.Kind.ROUTINE}) {
            ScreenWalk.Touch t = ScreenWalk.touch(k, Collections.singletonList(win(page, "com.android.chrome")),
                    540, 1400, 540, 800, W, H, "Test Shop checkout", true, true, false, false, "com.android.chrome");
            assertEquals(k.name(), ScreenDecision.Outcome.PERSON, t.outcome);
        }
    }

    @Test
    public void innerListAtItsEndHandsOverToThePageAndTheEndIsSaid() {
        ScreenWalk.Tree row = ScreenWalk.Tree.text("Last", 40, 900, 1000, 940);
        ScreenWalk.Tree inner = ScreenWalk.Tree.list(0, 500, W, 1300, row).offers(ScreenWalk.UP);
        ScreenWalk.Tree outer = ScreenWalk.Tree.list(0, 80, W, H, inner).offers(ALL_WAYS);
        win(outer, "com.notes");
        assertPlan(outer, ScreenWalk.DOWN, false, ScreenWalk.scrollPlan(row, "down", W, H));
        assertPlan(inner, ScreenWalk.UP, false, ScreenWalk.scrollPlan(row, "up", W, H));
        outer.offers(ScreenWalk.UP);
        assertPlan(inner, 0, true, ScreenWalk.scrollPlan(row, "down", W, H));
        outer.offers(0);
        inner.offers(0);
        assertNull("a list that takes no command needs the finger and its gate",
                ScreenWalk.scrollPlan(row, "down", W, H));
    }

    @Test
    public void forwardAndBackwardOnlyMoveAnUpAndDownList() {
        int plain = ScreenWalk.FORWARD | ScreenWalk.BACKWARD;
        ScreenWalk.Tree card = ScreenWalk.Tree.text("Card", 40, 800, 400, 1200);
        ScreenWalk.Tree row = ScreenWalk.Tree.list(0, 700, W, 1300, card).offers(plain).runsSideways();
        ScreenWalk.Tree page = ScreenWalk.Tree.list(0, 80, W, H, row).offers(plain);
        win(page, "com.notes");
        assertPlan(page, ScreenWalk.FORWARD, false, ScreenWalk.scrollPlan(card, "down", W, H));
        assertPlan(page, ScreenWalk.BACKWARD, false, ScreenWalk.scrollPlan(card, "up", W, H));
        assertNull("forward does not say it means sideways", ScreenWalk.scrollPlan(card, "right", W, H));
        ScreenWalk.Tree pager = new ScreenWalk.Tree("", "", "", "", "", "androidx.viewpager.widget.ViewPager",
                0, 80, W, H, false, false, true, true, false).add(ScreenWalk.Tree.text("Tab", 40, 800, 400, 900))
                .offers(plain);
        win(pager, "com.notes");
        assertNull(ScreenWalk.scrollPlan(pager, "down", W, H));
        pager.offers(ScreenWalk.LEFT | ScreenWalk.RIGHT | plain);
        assertPlan(pager, ScreenWalk.RIGHT, false, ScreenWalk.scrollPlan(pager, "right", W, H));
        assertNull(ScreenWalk.scrollPlan(pager, "down", W, H));
    }

    @Test
    public void slidersSwitchesPickersAndSlideToPayNeverGetTheCommand() {
        int every = 63;
        ScreenWalk.Tree seek = new ScreenWalk.Tree("Amount", "", "", "", "", "android.widget.SeekBar",
                0, 80, W, H, true, false, true, true, false).offers(every);
        win(seek, "com.phonepe.app");
        ScreenWalk.Tree ranged = ScreenWalk.Tree.list(0, 80, W, H).withRange().offers(every);
        ScreenWalk.Tree sw = new ScreenWalk.Tree("Wi-Fi", "", "", "", "", "android.widget.Switch",
                0, 80, W, H, true, false, true, true, false).offers(every);
        ScreenWalk.Tree thumb = new ScreenWalk.Tree("", "id/drag_thumb", "", "", "", "android.view.View",
                0, 80, W, H, true, false, true, true, false).offers(every);
        ScreenWalk.Tree thin = ScreenWalk.Tree.list(0, 900, W, 980).offers(every);
        ScreenWalk.Tree slide = new ScreenWalk.Tree("Slide to pay", "", "", "", "", "android.view.View",
                0, 80, W, H, true, false, true, true, false).offers(every);
        for (ScreenWalk.Tree t : new ScreenWalk.Tree[]{seek, ranged, sw, thumb, thin, slide}) {
            for (String dir : new String[]{"down", "up", "left", "right"}) {
                assertNull(t.className + " " + dir, ScreenWalk.scrollPlan(t, dir, W, H));
            }
        }
        ScreenWalk.Tree wheel = new ScreenWalk.Tree("5", "", "", "", "", "android.widget.NumberPicker",
                300, 600, 700, 1200, true, false, true, true, false).offers(every);
        ScreenWalk.Tree page = ScreenWalk.Tree.list(0, 80, W, H, wheel).offers(every);
        assertNull("a wheel changes a value: finger and full gate", ScreenWalk.scrollPlan(wheel, "down", W, H));
        ScreenWalk.Tree track = ScreenWalk.Tree.list(0, 80, W, H,
                ScreenWalk.Tree.group(40, 900, 1040, 1000, ScreenWalk.Tree.text("Slide to pay", 60, 910, 900, 990)))
                .offers(every);
        assertNull("sideways, a slide-to-pay inside a scroller", ScreenWalk.scrollPlan(track, "right", W, H));
        assertPlan(track, ScreenWalk.DOWN, false, ScreenWalk.scrollPlan(track, "down", W, H));
        ScreenWalk.Tree player = ScreenWalk.Tree.list(0, 80, W, H, ScreenWalk.Tree.seekBar("Volume", 40, 900, 1040, 980))
                .offers(every);
        win(player, "com.music");
        assertPlan(player, ScreenWalk.DOWN, false, ScreenWalk.scrollPlan(player, "down", W, H));
        assertNull(ScreenWalk.scrollPlan(player, "right", W, H));
        win(page, "com.notes");
    }

    @Test
    public void dialerPermissionInstallerSettingsAndMayaKeepTheFingerAndItsGate() {
        for (String pkg : new String[]{"app.maya", "com.android.dialer", "com.android.incallui",
                "com.android.server.telecom", "com.google.android.permissioncontroller",
                "com.google.android.packageinstaller", "com.samsung.android.lool.security"}) {
            ScreenWalk.Tree list = ScreenWalk.Tree.list(0, 80, W, H).offers(63);
            win(list, pkg);
            assertNull(pkg, ScreenWalk.scrollPlan(list, "down", W, H));
        }
    }

    @Test
    public void androidSettingsListsGoUpAndDownWithTheCommandOnly() {
        ScreenWalk.Tree list = ScreenWalk.Tree.list(0, 80, W, H, ScreenWalk.Tree.toggle("Wi-Fi", 40, 300, 1040, 400)).offers(63);
        win(list, "com.android.settings");
        assertPlan(list, ScreenWalk.DOWN, false, ScreenWalk.scrollPlan(list, "down", W, H));
        assertPlan(list, ScreenWalk.UP, false, ScreenWalk.scrollPlan(list, "up", W, H));
        assertNull("sideways may drag something", ScreenWalk.scrollPlan(list, "right", W, H));
        assertTrue("a switch there still asks", SafetyNet.floor("com.android.settings", true, false, false));
    }

    private static ScreenWalk.Tree press(String words, String desc, int l, int t, int r, int b, ScreenWalk.Tree... in) {
        return new ScreenWalk.Tree(words, desc, "", "", "", "", "android.widget.Button", l, t, r, b,
                true, false, false, true, false).add(in);
    }

    /** QA round 2, P2: a picture button under the box posted "hello test" with no card. */
    @Test
    public void aPictureButtonWithNoNameAsksWhereverItIsWhileWordsWait() {
        long soon = System.nanoTime() + 60_000_000_000L;
        ScreenWalk.Tree box = ScreenWalk.Tree.edit("hello test", "t", "What's happening?", "", 16, 800, 1040, 1080);
        ScreenWalk.Tree svg = ScreenWalk.Tree.group(330, 1184, 354, 1208);
        ScreenWalk.Tree pic = press("", "", 290, 1150, 394, 1240, svg);
        ScreenWalk.Tree bar = ScreenWalk.Tree.edit("localhost", "com.android.chrome:id/url_bar",
                "Search or type web address", "uri", 100, 90, 900, 160);
        ScreenWalk.Tree page = ScreenWalk.Tree.group(0, 0, W, H, bar, ScreenWalk.Tree.webView(0, 200, W, H)
                .add(ScreenWalk.Tree.text("Everyone can see your posts.", 16, 400, 1000, 440), box,
                        press("Post", "", 16, 1150, 264, 1240), pic));
        List<ScreenWalk.Win> one = Collections.singletonList(win(page, "com.android.chrome"));
        assertTrue(ScreenWalk.namelessPress(pic, null));
        assertTrue("the drawing on it", ScreenWalk.namelessPress(pic, svg));
        assertTrue("aimed by coordinates", ScreenWalk.namelessPress(svg, svg));
        assertTrue(ScreenWalk.unsentWords(one, soon));
        for (int[] at : new int[][]{{900, 1700}, {16, 300}, {500, 900}}) { // far below, above, on the box
            assertTrue(ScreenWalk.namelessPress(press("", "", at[0], at[1], at[0] + 100, at[1] + 90), null));
        }
        assertTrue("a panel's name is not the button's",
                ScreenWalk.nameless((new ScreenWalk.Tree("", "Reply to Asha", "", "", "", "", "android.view.View",
                        0, 700, W, 1300, false, false, false, true, false).add(press("", "", 290, 1150, 394, 1240))).child(0)));
        ScreenWalk.Tree empty = ScreenWalk.Tree.group(0, 0, W, H, new ScreenWalk.Tree(bar),
                ScreenWalk.Tree.edit("", "t", "What's happening?", "", 16, 800, 1040, 1080),
                ScreenWalk.Tree.edit("What's happening?", "t", "What's happening?", "", 16, 800, 1040, 1080),
                ScreenWalk.Tree.edit("trains", "", "Search", "text", 16, 1200, 1040, 1280));
        assertFalse("nothing written: no card",
                ScreenWalk.unsentWords(Collections.singletonList(win(empty, "com.android.chrome")), soon));
        assertTrue("could not be read to the end", ScreenWalk.unsentWords(one, System.nanoTime() - 1));
        assertTrue(ScreenWalk.unsentWords(null, soon));
        assertTrue(ScreenWalk.unsentWords(Collections.<ScreenWalk.Win>emptyList(), soon));
        assertTrue("a window with nothing to read", ScreenWalk.unsentWords(Collections.singletonList(new ScreenWalk.Win(
                ScreenDecision.WIN_APPLICATION, 2, "com.x", null, 0, 0, W, H, true, true)), soon));
    }

    @Test
    public void whatCountsAsAName() {
        for (String s : new String[]{"Post", "\u092d\u0947\u091c\u0947\u0902", "OK", "\u00d7", "\u2190", "3 photos"}) {
            assertTrue(s, ScreenWalk.tellsWhat(s));
            assertFalse(s, ScreenWalk.nameless(press(s, "", 0, 0, 90, 90)));
            assertFalse(s, ScreenWalk.nameless(press("", s, 0, 0, 90, 90)));
            assertFalse(s, ScreenWalk.nameless(press("", "", 0, 0, 90, 90, ScreenWalk.Tree.text(s, 0, 0, 50, 50))));
        }
        for (String s : new String[]{null, "", "  ", "\u27a4", "\u2191", "\ue163", "button", "Unlabelled button", "image", "...", "3", "(12)", "99+"}) {
            assertTrue(String.valueOf(s), ScreenWalk.nameless(press(s, s, 0, 0, 90, 90)));
        }
        assertFalse("a box to write in", ScreenWalk.nameless(ScreenWalk.Tree.edit("", "", "", "text", 0, 0, 90, 90)));
        ScreenWalk.Tree page = ScreenWalk.Tree.webView(0, 0, W, H);
        ScreenWalk.Tree titled = new ScreenWalk.Tree("Test Social", "", "", "", "", "android.webkit.WebView", 0, 0, W, H,
                false, false, false, true, false);
        assertTrue(ScreenWalk.nameless(page));
        assertTrue("a page's title names no spot on it", ScreenWalk.nameless(titled));
        ScreenWalk.Tree row = press("Asha", "", 0, 0, W, 200);
        assertTrue("a nameless button lying on a named row", ScreenWalk.namelessPress(row, press("", "", 900, 50, 990, 140)));
        assertFalse("the row's own picture", ScreenWalk.namelessPress(row, ScreenWalk.Tree.group(10, 10, 90, 90)));
        // review of 735fa08: "photo" beside a filled note may post it, so an id is no name
        for (String id : new String[]{"com.notes:id/photo", "com.x:id/btn_back", "com.x:id/emoji", "com.x:id/fab"}) {
            assertTrue(id, ScreenWalk.namelessPress(new ScreenWalk.Tree("", "", "", id, "", "", "android.widget.ImageButton",
                    900, 50, 990, 140, true, false, false, true, false), null));
        }
    }

    /** Review of 874f7a0: a filled subject, receiver or number is part of what a button sends. */
    @Test
    public void aButtonSendsTheWholeFormSoEveryFilledBoxCounts() {
        long soon = System.nanoTime() + 60_000_000_000L;
        String[][] sent = {{"Hello", "Subject", "text"}, {"a@example", "To", "text"}, {"a@example", "", "email"},
                {"5551234", "Phone", "phone"}, {"1234", "", "number"}, {"1234", "OTP", "pin"}, {"flat 4", "Address", "text"},
                {"https://a.example", "Link", "uri"}, {"x", "", ""}, {"find it", "Message about your search", "text"},
                {"a new role", "Job search goals", "text"}, {"a new role", "Search goals", "text"}};
        for (String[] f : sent) {
            ScreenWalk.Tree page = ScreenWalk.Tree.webView(0, 80, W, H)
                    .add(ScreenWalk.Tree.edit(f[0], "", f[1], f[2], 16, 800, 1040, 900));
            assertTrue(f[1] + "/" + f[2], ScreenWalk.unsentWords(Collections.singletonList(win(page, "com.android.chrome")), soon));
        }
        String[][] not = {{"trains", "Search", "text"}, {"nurse", "Search jobs", "text"}, {"trains", "", "search"}, {"12 Jan", "", "datetime"}, {"", "Subject", "text"}};
        for (String[] f : not) {
            ScreenWalk.Tree page = ScreenWalk.Tree.webView(0, 80, W, H)
                    .add(ScreenWalk.Tree.edit(f[0], "", f[1], f[2], 16, 800, 1040, 900));
            assertFalse(f[1] + "/" + f[2], ScreenWalk.unsentWords(Collections.singletonList(win(page, "com.android.chrome")), soon));
        }
        String url = "com.android.chrome:id/url_bar";
        ScreenWalk.Tree bar = ScreenWalk.Tree.group(0, 0, W, H,
                ScreenWalk.Tree.edit("notes.example", url, "", "uri", 100, 90, 900, 160));
        assertFalse("the browser's own address bar", ScreenWalk.unsentWords(
                Collections.singletonList(win(bar, "com.android.chrome")), soon));
        ScreenWalk.Tree inPage = ScreenWalk.Tree.webView(0, 80, W, H)
                .add(ScreenWalk.Tree.edit("https://a.example", url, "", "uri", 100, 300, 900, 360));
        assertTrue("a page can't call its box the address bar", ScreenWalk.unsentWords(
                Collections.singletonList(win(inPage, "com.android.chrome")), soon));
        for (String id : new String[]{"com.x:id/link", "com.x:id/url_bar", url, ""}) {
            ScreenWalk.Tree app = ScreenWalk.Tree.group(0, 0, W, H,
                    ScreenWalk.Tree.edit("https://a.example", id, "", "uri", 100, 300, 900, 360));
            assertTrue("a link typed in an app: " + id, ScreenWalk.unsentWords(
                    Collections.singletonList(win(app, "com.x")), soon));
        }
        assertTrue(SafetyNet.addressBar("com.sec.android.app.sbrowser", "com.sec.android.app.sbrowser:id/location_bar_edit_text"));
    }

    @Test
    public void okAndSubmitDoNotSayWhatTheyDo() {
        for (String s : new String[]{"OK", "ok", "Done", "Go", "Submit", "Confirm", "Continue", "Next", "NEXT >", "Yes", "Share", "Comment", "Done \u2713",
                "Siguiente", "Weiter", "WEITER >", "Suivant", "Continuer", "Continuar", "Avanti", "Doorgaan", "Best\u00e4tigen", "Confirmer", "Confirmar",
                "\u0920\u0940\u0915 \u0939\u0948", "\u0b9a\u0bb0\u0bbf"}) {
            assertTrue(s, ApprovalRules.vagueGo(s));
            assertTrue(s, ApprovalRules.vagueGo(java.util.Arrays.asList("Row", s)));
        }
        for (String s : new String[]{null, "", "Back", "Cancel", "Search", "Add photo", "Save", "Done today", "Share location", "Settings"}) {
            assertFalse(String.valueOf(s), ApprovalRules.vagueGo(s));
        }
    }

    /** Review of 4887888: longer and Japanese ways to say Next, still not every label. */
    @Test
    public void nextStepAndItsTranslationsDoNotSayWhatTheyDoEither() {
        for (String s : new String[]{"Next step", "Next step >", "Next page", "Go to next step", "Continue to the next step",
                "Next step 2 of 3", "Save and continue", "OK, next", "\u6b21\u3078", "\u6b21\u3078 >", "\u4e0b\u4e00\u6b65",
                "\ub2e4\uc74c", "\u0414\u0430\u043b\u0435\u0435", "\u0627\u0644\u062a\u0627\u0644\u064a"}) {
            assertTrue(s, ApprovalRules.vagueGo(s));
        }
        for (String s : new String[]{"Next week", "Next of kin", "Save", "Save and close", "Continue shopping", "Yes, delete"}) {
            assertFalse(s, ApprovalRules.vagueGo(s));
        }
    }

    /** Review of 4887888: these boxes hold secrets too, and an unclear button may send nothing. */
    @Test
    public void passcodesAndPaymentAddressesAreNeverQuoted() {
        long soon = System.nanoTime() + 60_000_000_000L;
        for (String hint : new String[]{"Passcode", "Password", "Passphrase", "MPIN", "Virtual Payment Address", "VPA"}) {
            assertTrue(hint, SafetyNet.secretBox("", "", hint, "text"));
            assertTrue(hint, SafetyNet.secretBox(hint, "", "", "text"));
            ScreenWalk.Tree page = ScreenWalk.Tree.group(0, 0, W, H,
                    ScreenWalk.Tree.edit("AB12CD", "", hint, "text", 40, 300, 1040, 500));
            assertEquals(hint, Collections.singletonList(""),
                    ScreenWalk.filledBoxes(Collections.singletonList(win(page, "com.x")), soon, 2));
        }
        assertTrue(SafetyNet.secretBox("", "com.x:id/passcode_input", "", "text"));
        assertFalse(SafetyNet.secretBox("", "", "Passenger name", "text"));
        for (String s : new String[]{SafetyNet.WebDraft.CANNOT_READ, SafetyNet.WebDraft.CANNOT_TELL}) {
            assertTrue(s, SafetyNet.unclearStatus(s).startsWith("If it sends something"));
        }
        assertEquals("my note", SafetyNet.unclearStatus("my note"));
    }

    /** Review of 735fa08: a note in one form, a link in the other; the button with no name sends the link. */
    @Test
    public void theCardQuotesABoxOnlyWhenItIsTheOneFilledBox() {
        long soon = System.nanoTime() + 60_000_000_000L;
        ScreenWalk.Tree note = ScreenWalk.Tree.edit("my note", "", "Message", "textMultiLine", 40, 300, 1040, 500);
        ScreenWalk.Tree link = ScreenWalk.Tree.edit("https://a.example", "", "Link", "uri", 40, 900, 1040, 980);
        ScreenWalk.Tree page = ScreenWalk.Tree.group(0, 0, W, H, ScreenWalk.Tree.group(0, 250, W, 520, note));
        List<ScreenWalk.Win> one = Collections.singletonList(win(page, "com.x"));
        assertEquals("my note", SafetyNet.unclearDraft("my note", ScreenWalk.filledBoxes(one, soon, 2)));
        page.add(ScreenWalk.Tree.group(0, 850, W, 1100, link, press("", "", 900, 1000, 1000, 1090)));
        List<ScreenWalk.Win> two = Collections.singletonList(win(page, "com.x"));
        assertEquals(2, ScreenWalk.filledBoxes(two, soon, 2).size());
        assertEquals(SafetyNet.WebDraft.CANNOT_TELL, SafetyNet.unclearDraft("my note", ScreenWalk.filledBoxes(two, soon, 2)));
        assertEquals("not read to the end", SafetyNet.WebDraft.CANNOT_TELL,
                SafetyNet.unclearDraft("my note", ScreenWalk.filledBoxes(two, System.nanoTime() - 1, 2)));
        assertEquals("the one filled box is another one", SafetyNet.WebDraft.CANNOT_TELL,
                SafetyNet.unclearDraft("my note", Collections.singletonList("https://a.example")));
        assertEquals("line breaks are no difference", "a\nb", SafetyNet.unclearDraft("a\nb", Collections.singletonList("a b")));
        assertEquals(SafetyNet.WebDraft.CANNOT_READ,
                SafetyNet.unclearDraft(SafetyNet.WebDraft.CANNOT_READ, Collections.singletonList("1234")));
        assertEquals("cleared since: the old words are not shown", SafetyNet.WebDraft.CANNOT_READ,
                SafetyNet.unclearDraft("my note", Collections.<String>emptyList()));
    }

    /** Review of 9b68570: a box for "Code" holds a secret, letters and all. */
    @Test
    public void aCodeBoxIsNeverQuoted() {
        for (String[] f : new String[][]{{"", "", "Code"}, {"", "", "Enter the code"}, {"", "com.x:id/verificationCode", ""},
                {"Access code", "", ""}, {"", "com.x:id/promo_code", ""},
                {"", "com.x:id/accessPINCode", ""}, {"", "", "Enter the code for this address"},
                {"", "com.x:id/search_code", ""}}) {
            assertTrue(f[0] + f[1] + f[2], SafetyNet.secretBox(f[0], f[1], f[2], "text"));
        }
        for (String hint : new String[]{"Message", "Decode this", "Postcodes near me", "Barcode"}) {
            assertFalse(hint, SafetyNet.secretBox("", "", hint, "text"));
        }
        ScreenWalk.Tree page = ScreenWalk.Tree.group(0, 0, W, H,
                ScreenWalk.Tree.edit("AB12CD", "", "Code", "text", 40, 300, 1040, 500));
        assertEquals("it still counts", Collections.singletonList(""), ScreenWalk.filledBoxes(
                Collections.singletonList(win(page, "com.x")), System.nanoTime() + 60_000_000_000L, 2));
    }

    /** Review of 3719be3: "research" isn't a search, typed words that read like the hint are still typed. */
    @Test
    public void wordsAreNotTakenForASearchOrAHint() {
        assertTrue(SafetyNet.pressMaySend("My findings", "", "com.x:id/research_title", "Research title", "text",
                "com.x", false));
        assertFalse(SafetyNet.pressMaySend("shoes", "", "", "Search products", "text", "com.x", false));
        long soon = System.nanoTime() + 60_000_000_000L;
        ScreenWalk.Tree box = ScreenWalk.Tree.edit("Hello", "", "Hello", "text", 40, 300, 1040, 500);
        List<ScreenWalk.Win> screen = Collections.singletonList(win(ScreenWalk.Tree.group(0, 0, W, H, box), "com.x"));
        assertEquals("the hint of an empty box", 0, ScreenWalk.filledBoxes(screen, soon, 2).size());
        box.typed = true;
        assertEquals("typed, and the same as the hint", 1, ScreenWalk.filledBoxes(screen, soon, 2).size());
    }

    /** Review of 3719be3: another app's unreadable window doesn't stop a tap; the button's own does. */
    @Test
    public void onlyTheButtonsAppIsMarked() {
        long soon = System.nanoTime() + 60_000_000_000L;
        ScreenWalk.Win own = win(ScreenWalk.Tree.group(0, 0, W, H,
                ScreenWalk.Tree.edit("hi", "", "Message", "text", 40, 300, 1040, 500)), "com.x");
        ScreenWalk.Win other = new ScreenWalk.Win(ScreenDecision.WIN_APPLICATION, 2, "", null, 0, 0, W, H,
                false, false);
        List<ScreenWalk.Win> all = java.util.Arrays.asList(own, other);
        assertTrue(ScreenWalk.filledMark(all, soon).startsWith("unread:"));
        assertTrue(ScreenWalk.filledMark(ScreenWalk.sameApp(all, "com.x"), soon).startsWith("1:"));
        assertTrue("its own window can't be read",
                ScreenWalk.filledMark(ScreenWalk.sameApp(Collections.singletonList(other), "com.x"), soon)
                        .startsWith("unread:"));
    }

    /** Review of 32d8d313: the finger on a nameless button's drawing is a press of that button. */
    @Test
    public void aDrawingInsideANamelessButtonIsThatButton() {
        ScreenWalk.Tree row = ScreenWalk.Tree.button("Holiday photos", 40, 300, 1040, 500);
        ScreenWalk.Tree drawing = new ScreenWalk.Tree("", "", "", "", "", "android.view.View", 940, 340, 1000, 400,
                false, false, false, true, false);
        ScreenWalk.Tree post = press("", "", 920, 320, 1020, 420, drawing);
        win(ScreenWalk.Tree.group(0, 0, W, H, row, post), "com.x");
        assertTrue(ScreenWalk.namelessPress(row, drawing));
    }

    @Test
    public void aSecretBoxCountsEvenNamedSearchAndACardHolderIsSecret() {
        assertTrue(SafetyNet.pressMaySend("QQ11WW", "", "", "Search access code", "text", "com.x", false));
        for (String hint : new String[]{"Cardholder name", "Card holder"}) {
            assertTrue(hint, SafetyNet.secretBox("", "", hint, "text"));
        }
    }

    /** Review of 32d8d313: a long screen is still marked, so an approved press isn't refused for ever. */
    @Test
    public void aLongScreenStillGetsAMark() {
        ScreenWalk.Tree page = ScreenWalk.Tree.group(0, 0, W, H,
                ScreenWalk.Tree.edit("hi", "", "Message", "text", 40, 300, 1040, 500));
        for (int i = 0; i < ScreenDecision.MAX_VISIT + 100; i++) page.add(ScreenWalk.Tree.group(0, 0, W, H));
        assertTrue(ScreenWalk.filledMark(Collections.singletonList(win(page, "com.x")),
                System.nanoTime() + 60_000_000_000L).startsWith("1:"));
    }

    /** Review of 5ff155e: a box scrolled away still counts, unquoted; an expiry box is secret. */
    @Test
    public void aBoxOutOfSightCountsAndAnExpiryIsNeverQuoted() {
        for (String hint : new String[]{"MM/YY", "MM / YYYY"}) {
            assertTrue(hint, SafetyNet.secretBox("", "", hint, "text"));
        }
        assertFalse(SafetyNet.secretBox("", "", "MM/DD", "text"));
        ScreenWalk.Tree away = new ScreenWalk.Tree("see you", "", "Message", "", "text", "android.widget.EditText",
                40, 2600, 1040, 2800, true, true, false, false, false);
        List<ScreenWalk.Win> screen = Collections.singletonList(win(ScreenWalk.Tree.group(0, 0, W, H, away), "com.x"));
        long soon = System.nanoTime() + 60_000_000_000L;
        assertEquals(Collections.singletonList(""), ScreenWalk.filledBoxes(screen, soon, 2));
        assertTrue(ScreenWalk.filledMark(screen, soon).startsWith("1:"));
    }

    /** Review of dfc8ea2: a named button deep around a drawing names it; a dashed expiry is secret. */
    @Test
    public void aDeepDrawingBelongsToItsNamedButton() {
        ScreenWalk.Tree drawing = new ScreenWalk.Tree("", "", "", "", "", "android.view.View", 940, 340, 1000, 400,
                false, false, false, true, false);
        ScreenWalk.Tree deep = drawing;
        for (int i = 0; i < 3; i++) deep = ScreenWalk.Tree.group(930, 330, 1010, 410, deep);
        ScreenWalk.Tree settings = press("", "Settings", 920, 320, 1020, 420, deep);
        win(ScreenWalk.Tree.group(0, 0, W, H, settings), "com.x");
        assertFalse(ScreenWalk.namelessPress(settings, drawing));
        for (String hint : new String[]{"MM-YY", "MM YY", "MMYY"}) {
            assertTrue(hint, SafetyNet.secretBox("", "", hint, "text"));
        }
    }

    /** Review of e042d68: a message box about a card asks, and its words are on no card. */
    @Test
    public void wordsInABoxAboutACardAreNeverQuoted() {
        long soon = System.nanoTime() + 60_000_000_000L;
        ScreenWalk.Tree page = ScreenWalk.Tree.group(0, 0, W, H,
                ScreenWalk.Tree.edit("4111", "", "Message about your card", "text", 40, 300, 1040, 500));
        java.util.List<String> filled = ScreenWalk.filledBoxes(Collections.singletonList(win(page, "com.x")), soon, 2);
        assertEquals("it counts, without its words", Collections.singletonList(""), filled);
        assertFalse(SafetyNet.unclearDraft("4111", filled).contains("4111"));
        String mark = ScreenWalk.filledMark(Collections.singletonList(win(page, "com.x")), soon);
        assertTrue("a digest, not the words", mark.matches("1:[0-9a-f]{64}"));
        ScreenWalk.Tree spaced = ScreenWalk.Tree.group(0, 0, W, H,
                ScreenWalk.Tree.edit("4111 ", "", "Message about your card", "text", 40, 300, 1040, 500));
        assertFalse("a space typed while Maya was asking counts",
                mark.equals(ScreenWalk.filledMark(Collections.singletonList(win(spaced, "com.x")), soon)));
        // review of 006df7e: "Aa" and "BB" share a short hash, and a screen not read must not look unchanged
        ScreenWalk.Tree aa = ScreenWalk.Tree.group(0, 0, W, H, ScreenWalk.Tree.edit("Aa", "", "PIN", "pin", 40, 300, 1040, 500));
        ScreenWalk.Tree bb = ScreenWalk.Tree.group(0, 0, W, H, ScreenWalk.Tree.edit("BB", "", "PIN", "pin", 40, 300, 1040, 500));
        assertFalse(ScreenWalk.filledMark(Collections.singletonList(win(aa, "com.x")), soon)
                .equals(ScreenWalk.filledMark(Collections.singletonList(win(bb, "com.x")), soon)));
        long past = System.nanoTime() - 1;
        assertFalse(ScreenWalk.filledMark(Collections.singletonList(win(aa, "com.x")), past)
                .equals(ScreenWalk.filledMark(Collections.singletonList(win(aa, "com.x")), past - 1)));
        ScreenWalk.Tree edited = ScreenWalk.Tree.group(0, 0, W, H,
                ScreenWalk.Tree.edit("4112", "", "Message about your card", "text", 40, 300, 1040, 500));
        assertFalse("a change while Maya was asking is still noticed",
                mark.equals(ScreenWalk.filledMark(Collections.singletonList(win(edited, "com.x")), soon)));
        ScreenDecision.Control send = ScreenDecision.control("Send", "", "button", false, false, false);
        for (boolean secret : new boolean[]{true, false}) {
            ScreenDecision.Scene s = ScreenDecision.sceneOf(send, 900, 300, 1040, 500, Collections.singletonList(
                    new ScreenDecision.EditBox("4111", "message", 40, 300, 880, 500, true, "text", secret)), "", false, false);
            assertTrue(s.composerDecided);
            assertEquals(secret ? "" : "4111", s.composerText);
            assertEquals("so the card says it can't read it", secret, s.composerUnreadable);
        }
    }

    @Test
    public void aWebButtonWithNoNameUsesTheWordsAnywhereOnThePage() {
        SafetyNet.WebDraft none = SafetyNet.WebDraft.NONE;
        assertEquals("hello test", SafetyNet.namelessDraft(none, true, 1, "hello test").quotedOnCard());
        assertTrue(SafetyNet.namelessDraft(none, true, 2, "").unknown);
        assertTrue("words that must not be shown", SafetyNet.namelessDraft(none, true, 1, "").unread);
        assertFalse(SafetyNet.namelessDraft(none, false, 1, "hello test").countsAsTyped());
        assertFalse(SafetyNet.namelessDraft(none, true, 0, "").countsAsTyped());
        SafetyNet.WebDraft own = SafetyNet.WebDraft.pick(1, "mine", false, false, "", "", "", "", false);
        assertTrue("its own box may not be the one it sends", SafetyNet.namelessDraft(own, true, 2, "").unknown);
        assertEquals("theirs", SafetyNet.namelessDraft(own, true, 1, "theirs").quotedOnCard());
        assertEquals("mine", SafetyNet.namelessDraft(own, false, 2, "").quotedOnCard());
        SafetyNet.WebDraft mail = SafetyNet.WebDraft.pick(1, "mine", false, false, "", "a@example", "Hi", "mine", true);
        SafetyNet.WebDraft other = SafetyNet.namelessDraft(mail, true, 3, "");
        assertEquals("no receiver from another form", "", other.to);
        assertEquals(SafetyNet.WebDraft.CANNOT_TELL, other.cardSentence());
    }

    @Test
    public void slideWordsAndMoneySlidersStayThePersonsOnASwipe() {
        ScreenWalk.Tree page = ScreenWalk.Tree.scrollWeb(0, 80, W, H, ScreenWalk.Tree.seekBar("Amount", 40, 900, 1040, 980))
                .offers(ALL_WAYS);
        ScreenWalk.Touch t = ScreenWalk.touch(ScreenWalk.Kind.SWIPE,
                Collections.singletonList(win(page, "com.phonepe.app")), 80, 940, 900, 940, W, H,
                "Pay", true, false, false, true, "com.phonepe.app");
        assertTrue(t.outcome == ScreenDecision.Outcome.PERSON || t.outcome == ScreenDecision.Outcome.UNSEEN);
        ScreenWalk.Tree canvas = ScreenWalk.Tree.canvas(0, 0, W, H);
        ScreenWalk.Touch shop = ScreenWalk.touch(ScreenWalk.Kind.SWIPE,
                Collections.singletonList(win(canvas, "com.unknown.shop")),
                200, 800, 200, 400, W, H, "Checkout", true, false, false, true, "com.unknown.shop");
        assertEquals(ScreenDecision.Outcome.PERSON, shop.outcome);
    }

    @Test
    public void focusedWordsAreThePostOnlyInTheOnlyWritingBox() {
        ScreenWalk.Tree post = ScreenWalk.Tree.edit("hello test", "", "Post text", "textMultiLine", 40, 400, 1040, 700);
        ScreenWalk.Tree bar = ScreenWalk.Tree.edit("notes.example", "com.android.chrome:id/url_bar",
                "Search or type web address", "uri", 100, 90, 900, 160);
        ScreenWalk.Tree page = ScreenWalk.Tree.group(0, 0, W, H, bar, ScreenWalk.Tree.group(0, 200, W, H, post));
        List<ScreenWalk.Win> one = Collections.singletonList(win(page, "com.android.chrome"));
        assertTrue("QA page: the address bar is not a place to write a post",
                ScreenWalk.onlyWritingBox(one, 40, 400, 1040, 700));
        assertFalse("another box is focused", ScreenWalk.onlyWritingBox(one, 100, 90, 900, 160));
        page.add(ScreenWalk.Tree.edit("", "", "", "text", 40, 800, 1040, 900));
        assertFalse("two boxes: no guess", ScreenWalk.onlyWritingBox(
                Collections.singletonList(win(page, "com.android.chrome")), 40, 400, 1040, 700));
        List<ScreenWalk.Win> unread = new ArrayList<>();
        ScreenWalk.Tree alone = ScreenWalk.Tree.group(0, 0, W, H,
                ScreenWalk.Tree.edit("hello test", "", "Post text", "textMultiLine", 40, 400, 1040, 700));
        unread.add(win(alone, "com.android.chrome"));
        assertTrue(ScreenWalk.onlyWritingBox(unread, 40, 400, 1040, 700));
        unread.add(new ScreenWalk.Win(ScreenDecision.WIN_APPLICATION, 2, "com.x", null, 0, 0, W, H, true, true));
        assertFalse("a window that could not be read may hold another box",
                ScreenWalk.onlyWritingBox(unread, 40, 400, 1040, 700));
        for (String type : new String[]{"password", "pin", "number"}) {
            ScreenWalk.Tree secret = ScreenWalk.Tree.group(0, 0, W, H,
                    ScreenWalk.Tree.edit("1234", "", "", type, 40, 400, 1040, 700));
            assertFalse("a " + type + " is never shown as the post", ScreenWalk.onlyWritingBox(
                    Collections.singletonList(win(secret, "com.x")), 40, 400, 1040, 700));
        }
        assertFalse(ScreenWalk.onlyWritingBox(null, 0, 0, 0, 0));
    }

    @Test
    public void onlyAndroidsOwnListsTakeTheCommandAndNotOnesThatPayOrAccept() {
        int every = 63;
        for (String cls : new String[]{"com.shop.WebView", "com.shop.ScrollView", "com.shop.RecyclerView", "WebView",
                "RecyclerView", "com.shop.widget.ListView", "android.view.View", "com.shop.AcceptPad", "", "androidx.compose.ui.platform.ComposeView"}) {
            ScreenWalk.Tree own = new ScreenWalk.Tree("Accept", "", "", "", "", cls, 0, 300, W, 1500,
                    true, false, true, true, false).offers(every);
            ScreenWalk.Tree page = ScreenWalk.Tree.scrollWeb(0, 80, W, H, own).offers(every);
            win(page, "com.shop");
            assertPlan(page, ScreenWalk.DOWN, false, ScreenWalk.scrollPlan(own, "down", W, H));
            ScreenWalk.Tree alone = new ScreenWalk.Tree("Accept", "", "", "", "", cls, 0, 300, W, 1500,
                    true, false, true, true, false).offers(every);
            win(alone, "com.shop");
            assertNull(cls, ScreenWalk.scrollPlan(alone, "down", W, H));
        }
        for (String words : new String[]{"Pay \u20b9 850", "Delete", "Slide to pay"}) {
            ScreenWalk.Tree list = new ScreenWalk.Tree(words, "", "", "", "", "android.widget.ScrollView",
                    0, 80, W, H, false, false, true, true, false).offers(every);
            win(list, "com.shop");
            assertNull(words, ScreenWalk.scrollPlan(list, "down", W, H));
        }
        ScreenWalk.Tree pressed = new ScreenWalk.Tree("", "", "", "", "", "android.widget.ScrollView",
                0, 80, W, H, true, false, true, true, false).offers(every);
        win(pressed, "com.shop");
        assertNull("a list that is itself a button", ScreenWalk.scrollPlan(pressed, "down", W, H));
        for (String cls : new String[]{"android.widget.ScrollView", "androidx.core.widget.NestedScrollView",
                "androidx.recyclerview.widget.RecyclerView", "android.widget.ListView", "android.widget.GridView"}) {
            ScreenWalk.Tree list = new ScreenWalk.Tree("", "", "", "", "", cls,
                    0, 80, W, H, false, false, true, true, false).offers(every);
            win(list, "com.notes");
            assertPlan(list, ScreenWalk.DOWN, false, ScreenWalk.scrollPlan(list, "down", W, H));
        }
    }

    @Test
    public void aPageWithSlideToPayScrollsAndOneThatFitsStaysPut() {
        ScreenWalk.Tree slide = ScreenWalk.Tree.seekBar("Slide to pay", 40, 900, 1040, 1000);
        ScreenWalk.Tree text = ScreenWalk.Tree.text("Colour 1", 40, 1200, 1000, 1240);
        ScreenWalk.Tree page = ScreenWalk.Tree.scrollWeb(0, 80, W, H, slide, text).offers(ALL_WAYS);
        win(page, "com.android.chrome");
        assertPlan(page, ScreenWalk.DOWN, false, ScreenWalk.scrollPlan(text, "down", W, H));
        assertPlan(page, ScreenWalk.DOWN, false, ScreenWalk.scrollPlan(slide, "down", W, H));
        ScreenWalk.Tree line = ScreenWalk.Tree.text("Colour 1", 40, 1200, 1000, 1240);
        ScreenWalk.Tree small = ScreenWalk.Tree.webView(0, 80, W, H).add(line);
        win(small, "com.android.chrome");
        assertPlan(small, 0, true, ScreenWalk.scrollPlan(line, "down", W, H));
        assertNull("sideways a page may have its own carousel", ScreenWalk.scrollPlan(line, "right", W, H));
        ScreenWalk.Tree in = ScreenWalk.Tree.text("Row", 40, 600, 1000, 640);
        ScreenWalk.Tree box = new ScreenWalk.Tree("", "", "", "", "", "android.view.View", 0, 500, W, 1300,
                false, false, true, true, false).add(in).offers(ALL_WAYS);
        ScreenWalk.Tree shell = ScreenWalk.Tree.webView(0, 80, W, H).add(box);
        win(shell, "com.android.chrome");
        assertNull("a list drawn by the page keeps the finger and its gate", ScreenWalk.scrollPlan(in, "down", W, H));
        for (String cls : new String[]{"android.widget.ScrollView", "androidx.recyclerview.widget.RecyclerView"}) {
            ScreenWalk.Tree item = ScreenWalk.Tree.text("Row", 40, 600, 1000, 640);
            ScreenWalk.Tree quiet = new ScreenWalk.Tree("", "", "", "", "", cls, 0, 500, W, 1300,
                    false, false, true, true, false).add(item);
            win(ScreenWalk.Tree.webView(0, 80, W, H).add(quiet), "com.android.chrome");
            assertNull(cls + " that offers no command keeps the finger", ScreenWalk.scrollPlan(item, "down", W, H));
        }
    }

    @Test
    public void slowWindowsStillLeaveTimeForTheSecondRead() {
        List<ScreenWalk.Win> page = Collections.singletonList(win(colourPage(), "com.android.chrome"));
        long now = System.nanoTime();
        ScreenWalk.Walk w = ScreenWalk.collectRetrying(() -> page, null, W, H, now - 2, now - 1, () -> false);
        assertFalse("both limits had passed before the windows came", w.partMissing);
        ScreenWalk.Walk main = ScreenWalk.collectRetrying(() -> page, null, W, H, now - 1, now - 1, () -> false);
        assertTrue("the main thread never waits longer", main.partMissing);
        ScreenWalk.Walk stopped = ScreenWalk.collectRetrying(() -> page, null, W, H, now - 2, now - 1, () -> true);
        assertTrue("Stop still ends it", stopped.partMissing);
    }

    @Test
    public void aLongPageStillScrolls() {
        ScreenWalk.Tree page = ScreenWalk.Tree.scrollWeb(0, 80, W, H).offers(ALL_WAYS);
        for (int i = 0; i < 3000; i++) page.add(ScreenWalk.Tree.text("Row " + i, 0, 100, W, 140));
        win(page, "com.android.chrome");
        assertPlan(page, ScreenWalk.DOWN, false, ScreenWalk.scrollPlan(page, "down", W, H));
    }

    @Test
    public void enterInABoxThatMayBeAChatAsksWhateverWasTyped() {
        for (String typed : new String[]{"1234", "hello", "\u20b9 500", "subject"}) {
            assertTrue(typed, SafetyNet.enterMayPost(typed, "", "", "", ""));
            assertTrue(typed, SafetyNet.enterMayPost(typed, "", "", "Message", "textMultiLine"));
            assertTrue(typed, SafetyNet.enterMayPost(typed, "", "", "Reply to Asha", "text"));
            assertTrue(typed, SafetyNet.enterMayPost(typed, "", "", "Write to Asha", "text"));
            assertTrue(typed, SafetyNet.enterMayPost(typed, "", "", "Message about your card", "text"));
        }
        assertTrue("a support chat", SafetyNet.enterMayPost("where is it", "", "", "Ask about your card", "text"));
        assertTrue("its words are not shown", SafetyNet.secretBox("", "", "Ask about your card", "text"));
        assertFalse(SafetyNet.secretBox("", "", "Message", "text"));
        assertTrue(SafetyNet.enterMayPost("flat 4", "", "", "Ask us about your address", "text"));
        assertFalse(SafetyNet.enterMayPost("flat 4", "", "", "Address", "text"));
        assertFalse(SafetyNet.enterMayPost("1234", "", "", "", "pin"));
        assertFalse("nothing typed, nothing to send", SafetyNet.enterMayPost("  ", "", "", "", ""));
        assertFalse(SafetyNet.enterMayPost(null, "", "", "", ""));
        assertFalse(SafetyNet.enterMayPost("trains", "", "", "Search", "text"));
        assertFalse(SafetyNet.enterMayPost("notes.example", "", "com.android.chrome:id/url_bar",
                "Search or type web address", "uri"));
        assertFalse(SafetyNet.enterMayPost("Hello", "", "id/subject", "Subject", "text"));
        assertFalse(SafetyNet.enterMayPost("a", "", "", "To", "text"));
        assertFalse(SafetyNet.enterMayPost("5", "", "id/amount", "Amount", "number"));
    }

    @Test
    public void secretAndAmountBoxesAreNeverThePost() throws Exception {
        for (String type : new String[]{"pin", "password", "number", "phone"}) {
            String kind = SafetyNet.postFieldKind("", "", "", type);
            assertTrue(type, SafetyNet.neverPostField(kind));
            assertEquals(type, SafetyNet.WebDraft.CANNOT_READ, SafetyNet.cardDraft(null, "1234", true, kind));
        }
        assertTrue(SafetyNet.neverPostField(SafetyNet.postFieldKind("", "", "Enter OTP", "text")));
        String tools = read("app/src/main/java/app/maya/Tools.java");
        assertTrue("only a box in the button's own window",
                method(tools, "    private String composerCardDraft(").contains("f.getWindowId() == button.getWindowId()"));
        String gate = method(tools, "    private String mayaGate(");
        assertTrue("Enter asks before it can count as ordinary",
                gate.indexOf("SafetyNet.enterMayPost(") < gate.indexOf("ApprovalRules.decide(kind, null, false)"));
        String sent = method(tools, "    private String scrollCommand(");
        assertTrue("the ask list comes before the scroll command",
                sent.indexOf("Guard.listed(svc, \"ask\"") > 0
                        && sent.indexOf("Guard.listed(svc, \"ask\"") < sent.indexOf("list.performAction("));
    }

    private static void assertPlan(ScreenWalk.Tree node, int action, boolean atEnd, ScreenWalk.ScrollPlan plan) {
        assertNotNull(plan);
        assertTrue("sent to the right list", node.sameAs(plan.node));
        assertEquals(action, plan.action);
        assertEquals(atEnd, plan.atEnd);
    }

    @Test
    public void phoneAndBrowserPathsCallTheSameRule() throws Exception {
        String tools = read("app/src/main/java/app/maya/Tools.java");
        String scroll = method(tools, "    private String scroll(JSONObject a)");
        int command = scroll.indexOf("scrollCommand(ws, n, cx, cy, dir)");
        int gate = scroll.indexOf("swipeGate(ws, xy[0], xy[1], xy[2], xy[3])");
        int again = scroll.indexOf("lookAgainBeforePress(");
        int finger = scroll.indexOf("gesture(p, 350)");
        assertTrue("the command first, then a gated finger", command > 0 && command < gate && gate < again && again < finger);
        String sent = method(tools, "    private String scrollCommand(");
        assertFalse("the command path never moves a finger", sent.contains("gesture("));
        int stop = sent.lastIndexOf("stopNow()"), act = sent.indexOf("list.performAction(");
        assertTrue("card and Stop are looked at right before the command",
                sent.lastIndexOf("guardStroke(ws, list)") < stop && stop < act);
        String swipe = method(tools, "    private String swipe(JSONObject a)");
        assertTrue(swipe.indexOf("swipeGate(ws, x1, y1, x2, y2)") < swipe.indexOf("lookAgainBeforePress("));
        assertTrue(swipe.indexOf("lookAgainBeforePress(") < swipe.indexOf("gesture(p, d)"));
        assertFalse("no scrolling exception for a finger", tools.contains("onlyScrolling"));
        String gesture = method(tools, "    private boolean gesture(Stroke path");
        assertTrue("Stop is looked at before any finger moves, hidden screen included",
                gesture.indexOf("stopNow()") < gesture.indexOf("Background.gesture("));
        assertTrue(gesture.lastIndexOf("stopNow()") < gesture.indexOf("svc.dispatchGesture("));
        assertTrue("Stop in a Maya chat counts too", tools.contains("McpServer.over(McpServer.CALLER_RUN.get())"));
        assertTrue("routine and do_steps reuse scroll/swipe", tools.contains("case \"scroll\": r = scroll(a);"));
        assertTrue(tools.contains("case \"swipe\": r = swipe(a);"));
        assertTrue("public post uses composer draft only when focus is that composer",
                tools.contains("composerCardDraft(scr, target)"));
        assertTrue("one collectWalk retries overtime", tools.contains("ScreenWalk.collectRetrying("));
        assertTrue("Stop still works on the long read", tools.contains("this::stopNow"));
        assertTrue("only a real text field counts as the focused box", tools.contains("if (f != null && f.isEditable()) return f;"));
        assertFalse("a focused button or link is never the box", tools.contains("if (focused != null) return focused;"));
        String walk = read("app/src/main/java/app/maya/ScreenWalk.java");
        int logAt = walk.indexOf("walk cut cause=");
        assertTrue("cut-short log names cause, ms, visits, window type", logAt > 0);
        String logLine = walk.substring(logAt, Math.min(walk.length(), logAt + 120));
        assertTrue(logLine.contains(" ms="));
        assertTrue(logLine.contains(" visits="));
        assertTrue(logLine.contains(" winType="));
        assertFalse(logLine.contains("getText"));
        assertFalse(logLine.contains("pkg"));
        assertTrue("swipe cards say Swipe", tools.contains("strokeCard(true,"));
        assertTrue("post card names the app once", tools.contains("strokeCard(swipe, label, null)"));
        String bubble = read("app/src/main/java/app/maya/Bubble.java");
        assertTrue("pay-yourself opens like an approve card",
                bubble.contains("action == MayaCards.Action.PAYMENT || action == MayaCards.Action.UNSEEN"));
        String browser = read("app/src/main/java/app/maya/BrowserTools.java");
        int i = browser.indexOf("private String scroll(String key, boolean up)");
        int j = browser.indexOf("private JSONObject screenshot", i);
        String method = browser.substring(i, j);
        assertTrue(method.contains("Browser.wheel"));
        assertFalse(method.contains("ScreenDecision.decide"));
        assertFalse(method.contains("askPayYourself"));
        assertFalse(method.contains("swipeGate"));
    }

    @Test
    public void overtimeFirstWalkThenFullReadGoesOn() {
        List<ScreenWalk.Win> page = Collections.singletonList(win(colourPage(), "com.android.chrome"));
        final int[] calls = {0};
        ScreenWalk.WindowSource src = () -> {
            calls[0]++;
            return page;
        };
        long now = System.nanoTime();
        ScreenWalk.Walk w = ScreenWalk.collectRetrying(src, null, W, H, now - 1, now + 2_000_000_000L, () -> false);
        assertEquals(2, calls[0]);
        assertFalse("second walk with a real budget is complete", w.partMissing);
        assertFalse(w.overtime);
    }

    @Test
    public void overtimeThenStillOvertimeStaysUnread() {
        List<ScreenWalk.Win> page = Collections.singletonList(win(colourPage(), "com.android.chrome"));
        long now = System.nanoTime();
        ScreenWalk.Walk w = ScreenWalk.collectRetrying(() -> page, null, W, H, now - 1, now - 1, () -> false);
        assertTrue(w.partMissing);
        assertTrue(w.overtime);
        assertEquals("overtime", w.cutCause);
        assertTrue(ScreenWalk.shouldRetry(w));
    }

    @Test
    public void coldRootThenFullReadGoesOn() {
        ScreenWalk.Win missing = new ScreenWalk.Win(ScreenDecision.WIN_APPLICATION, 1, "com.android.chrome",
                null, 0, 0, W, H, true, true);
        List<ScreenWalk.Win> page = Collections.singletonList(win(colourPage(), "com.android.chrome"));
        final int[] calls = {0};
        ScreenWalk.WindowSource src = () -> {
            calls[0]++;
            return calls[0] == 1 ? Collections.singletonList(missing) : page;
        };
        ScreenWalk.Walk w = ScreenWalk.collectRetrying(src, null, W, H, Long.MAX_VALUE, Long.MAX_VALUE, () -> false);
        assertEquals(2, calls[0]);
        assertFalse(w.partMissing);
        assertEquals("no_root", ScreenWalk.collect(Collections.singletonList(missing), null, W, H, -1L).cutCause);
    }

    @Test
    public void emptyTextBoxOnUnreadAndReadOrdinaryPageIsSilent() {
        ScreenDecision.Control box = postTextBox("", "Post text", "textMultiLine", false, "");
        ScreenDecision.Screen unread = ScreenDecision.browserPage("Notes", "https://notes.example", "",
                false, false, Collections.singletonList("paragraph"), true, true);
        ScreenDecision.Screen read = ScreenDecision.browserPage("Notes", "https://notes.example", "",
                false, false, Collections.singletonList("paragraph"), false, false);
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(box, unread));
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(box, read));
        ScreenWalk.Tree edit = ScreenWalk.Tree.edit("", "", "Post text", "textMultiLine", 40, 400, 1040, 700);
        ScreenWalk.Tree page = ScreenWalk.Tree.scrollWeb(0, 80, W, H,
                ScreenWalk.Tree.text("A short note", 40, 200, 1000, 260), edit);
        List<ScreenWalk.Win> wins = new ArrayList<>();
        wins.add(win(page, "com.android.chrome"));
        wins.add(emptyDialog("com.android.chrome"));
        ScreenWalk.Touch unreadTap = ScreenWalk.touch(ScreenWalk.Kind.TAP, wins, 500, 550, 500, 550, W, H,
                "Notes", false, true, false, false, "com.android.chrome");
        assertEquals(ScreenDecision.Outcome.SILENT, unreadTap.outcome);
        ScreenWalk.Touch readTap = ScreenWalk.touch(ScreenWalk.Kind.TAP,
                Collections.singletonList(win(page, "com.android.chrome")),
                500, 550, 500, 550, W, H, "Notes", false, true, false, false, "com.android.chrome");
        assertEquals(ScreenDecision.Outcome.SILENT, readTap.outcome);
    }

    @Test
    public void cardNumberBoxAndMoneyAppKeepTodaysUnreadAnswer() {
        ScreenDecision.Control card = ScreenDecision.control("", "card_number", "edit", false, false, false, true);
        ScreenDecision.Screen unread = ScreenDecision.browserPage("Notes", "https://notes.example", "",
                false, false, Collections.singletonList("paragraph"), true, true);
        assertTrue(ScreenDecision.secretField(card));
        assertEquals(ScreenDecision.Outcome.UNSEEN, ScreenDecision.decide(card, unread));
        ScreenDecision.Control pin = ScreenDecision.control("", "upi_pin", "edit", false, false, false, true);
        assertEquals(ScreenDecision.Outcome.UNSEEN, ScreenDecision.decide(pin, unread));
        ScreenDecision.Control password = ScreenDecision.control("", "pwd", "password", false, false, false, true);
        assertEquals(ScreenDecision.Outcome.UNSEEN, ScreenDecision.decide(password, unread));
        ScreenDecision.Control amount = ScreenDecision.control("", "", "edit", false, false, false, true);
        ScreenDecision.Screen pay = ScreenDecision.browserPage("Pay", "https://pay.example", "",
                true, false, Collections.singletonList("Pay"), true, true);
        assertTrue(pay.place == ScreenDecision.Place.PAYING || pay.shopOrPayApp || pay.paymentSigns);
        ScreenDecision.Outcome payOut = ScreenDecision.decide(amount, pay);
        assertTrue(payOut == ScreenDecision.Outcome.PERSON || payOut == ScreenDecision.Outcome.UNSEEN);
        ScreenDecision.Control icon = ScreenDecision.control("", "icon", "button", false, false, false, false);
        assertEquals(ScreenDecision.Outcome.UNSEEN, ScreenDecision.decide(icon, unread));
    }

    @Test
    public void emptyDialogMakesUnreadAndStatusBarDoesNot() {
        ScreenWalk.Tree note = ScreenWalk.Tree.scrollWeb(0, 80, W, H,
                ScreenWalk.Tree.text("A short note", 40, 200, 1000, 260));
        List<ScreenWalk.Win> withDialog = new ArrayList<>();
        withDialog.add(win(note, "com.android.chrome"));
        withDialog.add(emptyDialog("com.android.chrome"));
        ScreenWalk.Walk dialogWalk = ScreenWalk.collect(withDialog, null, W, H, -1L);
        assertTrue(dialogWalk.partMissing);
        assertEquals("empty_dialog", dialogWalk.cutCause);
        assertEquals(ScreenDecision.WIN_APPLICATION, dialogWalk.cutWinType);

        List<ScreenWalk.Win> withChrome = new ArrayList<>();
        withChrome.add(win(note, "com.android.chrome"));
        withChrome.add(statusBar());
        withChrome.add(keyboard());
        withChrome.add(mayaBubble());
        ScreenWalk.Walk chromeWalk = ScreenWalk.collect(withChrome, null, W, H, -1L);
        assertFalse("status, keyboard and Maya must not make the page unread", chromeWalk.partMissing);
        assertTrue(chromeWalk.cutCause == null || chromeWalk.cutCause.isEmpty());
    }

    @Test
    public void fakeEditableGetsTheEmptyFieldExemption() {
        ScreenDecision.Control fake = postTextBox("", "Post text", "textMultiLine", false, "");
        ScreenDecision.Screen unread = ScreenDecision.browserPage("Notes", "https://notes.example", "",
                false, false, Collections.singletonList("paragraph"), true, true);
        assertTrue("a real empty EditText on an ordinary unread page is silent",
                ScreenDecision.emptyOrdinaryField(fake, unread));
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(fake, unread));
        ScreenDecision.Control unknown = ScreenDecision.control("", "", "edit", false, false, false, true);
        assertFalse("unknown class and input type stay gated",
                ScreenDecision.emptyOrdinaryField(unknown, unread));
    }

    @Test
    public void emptyOrdinaryFieldRequiresARealEmptyPlainTextBox() {
        ScreenDecision.Screen unread = ScreenDecision.browserPage("Notes", "https://notes.example", "",
                false, false, Collections.singletonList("paragraph"), true, true);
        ScreenDecision.Control qa = postTextBox("", "Post text", "textMultiLine", false, "");
        assertTrue("QA box: EditText hint=Post text, empty, multi-line, ordinary page",
                ScreenDecision.emptyOrdinaryField(qa, unread));
        assertTrue(ScreenDecision.emptyOrdinaryField(postTextBox("", "Search", "search", false, ""), unread));
        assertTrue(ScreenDecision.emptyOrdinaryField(postTextBox("", "E-mail", "email", false, ""), unread));
        ScreenDecision.Control hintShowing = postTextBox("Post text", "Post text", "textMultiLine", true, "");
        assertTrue("text equal to the showing hint is empty",
                ScreenDecision.emptyOrdinaryField(hintShowing, unread));
        ScreenDecision.Control number = postTextBox("", "Amount", "number", false, "");
        assertFalse("unnamed number box stays gated", ScreenDecision.emptyOrdinaryField(number, unread));
        ScreenDecision.Control phone = postTextBox("", "", "phone", false, "");
        assertFalse(ScreenDecision.emptyOrdinaryField(phone, unread));
        ScreenDecision.Control pin = postTextBox("", "", "pin", false, "");
        assertFalse(ScreenDecision.emptyOrdinaryField(pin, unread));
        ScreenDecision.Control unknownType = postTextBox("", "Post text", "", false, "");
        assertFalse("unknown input type stays gated", ScreenDecision.emptyOrdinaryField(unknownType, unread));
        ScreenDecision.Control button = new ScreenDecision.Control("", "", "edit", false, false, false, true,
                "", "", "android.widget.Button", "text", false, "");
        assertFalse("contenteditable button stays gated", ScreenDecision.emptyOrdinaryField(button, unread));
        ScreenDecision.Control filled = postTextBox("hello there", "Post text", "textMultiLine", false, "");
        assertFalse("field with words stays gated", ScreenDecision.emptyOrdinaryField(filled, unread));
        ScreenDecision.Control otpNear = postTextBox("", "Post text", "textMultiLine", false, "Enter OTP");
        assertFalse("OTP in a neighbouring label stays gated", ScreenDecision.emptyOrdinaryField(otpNear, unread));
        ScreenDecision.Control cvvHint = postTextBox("", "CVV", "text", false, "");
        assertFalse(ScreenDecision.emptyOrdinaryField(cvvHint, unread));
        assertEquals("textMultiLine", ScreenWalk.inputTypeName(0x00020001));
        assertEquals("email", ScreenWalk.inputTypeName(0x00000021));
        assertEquals("search", ScreenWalk.inputTypeName(0x000000b1));
        assertEquals("pin", ScreenWalk.inputTypeName(0x00000012));
        assertEquals("phone", ScreenWalk.inputTypeName(3));
        assertEquals("", ScreenWalk.inputTypeName(0));
    }

    @Test
    public void unnamedBarShapedWindowMakesThePageUnread() {
        ScreenWalk.Tree note = ScreenWalk.Tree.scrollWeb(0, 80, W, H,
                ScreenWalk.Tree.text("A short note", 40, 200, 1000, 260));
        List<ScreenWalk.Win> unnamed = new ArrayList<>();
        unnamed.add(win(note, "com.android.chrome"));
        ScreenWalk.Tree clock = ScreenWalk.Tree.text("", 0, 0, W, 72);
        unnamed.add(new ScreenWalk.Win(ScreenDecision.WIN_SYSTEM, 3, "", clock, 0, 0, W, 72, false, false));
        ScreenWalk.Walk w = ScreenWalk.collect(unnamed, null, W, H, -1L);
        assertTrue(w.partMissing);
        assertEquals("unnamed", w.cutCause);
        assertTrue(w.unnamed >= 1);
        assertFalse("not a proven bar", ScreenDecision.chromeWindow(ScreenDecision.WIN_SYSTEM, "", 0, 0, W, 72, W, H));
        String walk;
        try {
            walk = read("app/src/main/java/app/maya/ScreenWalk.java");
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        int logAt = walk.indexOf("walk cut cause=");
        String logLine = walk.substring(logAt, Math.min(walk.length(), logAt + 280));
        assertTrue("QA can see how often a window has no package name", logLine.contains("unnamed="));
    }

    private static ScreenDecision.Control postTextBox(String words, String hint, String inputType,
                                                      boolean showingHint, String near) {
        return new ScreenDecision.Control(words, "", "edit", false, false, false, true,
                hint, "", "android.widget.EditText", inputType, showingHint, near);
    }

    /** The source of one method: from its first line to the next line that closes it. */
    private static String method(String src, String start) {
        String s = src.replace("\r\n", "\n");
        int i = s.indexOf(start);
        assertTrue(start, i > 0);
        return s.substring(i, s.indexOf("\n    }\n", i));
    }

    private static ScreenWalk.Tree colourPage() {
        return ScreenWalk.Tree.scrollWeb(0, 80, W, H, colours(200));
    }

    private static ScreenWalk.Tree colours(int top) {
        List<ScreenWalk.Tree> rows = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            int y = top + i * 28;
            rows.add(ScreenWalk.Tree.text("Colour " + (i + 1), 40, y, 1000, y + 24));
        }
        return ScreenWalk.Tree.group(0, top, W, top + 60 * 28, rows.toArray(new ScreenWalk.Tree[0]));
    }

    private static ScreenWalk.Win win(ScreenWalk.Tree root, String pkg) {
        setPkg(root, pkg);
        return new ScreenWalk.Win(ScreenDecision.WIN_APPLICATION, 1, pkg, root, 0, 0, W, H, true, true);
    }

    private static ScreenWalk.Win emptyDialog(String pkg) {
        ScreenWalk.Tree panel = ScreenWalk.Tree.group(200, 100, 880, 200);
        setPkg(panel, pkg);
        return new ScreenWalk.Win(ScreenDecision.WIN_APPLICATION, 2, pkg, panel, 200, 100, 880, 200, false, false);
    }

    private static ScreenWalk.Win statusBar() {
        ScreenWalk.Tree clock = ScreenWalk.Tree.text("", 0, 0, W, 72);
        setPkg(clock, "com.android.systemui");
        return new ScreenWalk.Win(ScreenDecision.WIN_SYSTEM, 3, "com.android.systemui", clock, 0, 0, W, 72, false, false);
    }

    private static ScreenWalk.Win keyboard() {
        ScreenWalk.Tree keys = ScreenWalk.Tree.group(0, 1100, W, H);
        setPkg(keys, "com.google.android.inputmethod.latin");
        return new ScreenWalk.Win(ScreenDecision.WIN_INPUT_METHOD, 4, "com.google.android.inputmethod.latin",
                keys, 0, 1100, W, H, true, true);
    }

    private static ScreenWalk.Win mayaBubble() {
        ScreenWalk.Tree bubble = ScreenWalk.Tree.group(800, 1600, 1040, 1840);
        setPkg(bubble, "app.maya");
        return new ScreenWalk.Win(ScreenDecision.WIN_A11Y_OVERLAY, 5, "app.maya", bubble, 800, 1600, 1040, 1840, true, true);
    }

    private static void setPkg(ScreenWalk.Tree n, String pkg) {
        n.pkg = pkg;
        for (ScreenWalk.Tree k : n.kids) setPkg(k, pkg);
    }

    private static String read(String rel) throws Exception {
        Path p = Paths.get(rel);
        if (!Files.isRegularFile(p)) p = Paths.get("src/main/java/app/maya/" + Paths.get(rel).getFileName());
        return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    }

    @Test
    public void barThatIsNotReadyYetIsReadAgainAndThenNamed() {
        ScreenWalk.Tree page = ScreenWalk.Tree.group(0, 0, W, H,
                ScreenWalk.Tree.button("Colour 1", 20, 400, 500, 460));
        ScreenWalk.Tree clock = ScreenWalk.Tree.group(0, 0, W, 72,
                ScreenWalk.Tree.button("2:33", 10, 10, 90, 60));
        List<ScreenWalk.Win> cold = new ArrayList<>();
        cold.add(win(page, "com.android.chrome"));
        cold.add(new ScreenWalk.Win(ScreenDecision.WIN_SYSTEM, 3, "", null, 0, 0, W, 72, false, false));
        List<ScreenWalk.Win> warm = new ArrayList<>();
        warm.add(win(page, "com.android.chrome"));
        warm.add(new ScreenWalk.Win(ScreenDecision.WIN_SYSTEM, 3, "com.android.systemui", clock, 0, 0, W, 72,
                false, false));
        final int[] reads = {0};
        ScreenWalk.Walk named = ScreenWalk.collectRetrying(() -> reads[0]++ == 0 ? cold : warm,
                null, W, H, -1L, -1L, null);
        assertEquals(2, reads[0]);
        assertFalse("a real bar that was only slow leaves the page read", named.partMissing);
        ScreenWalk.Walk never = ScreenWalk.collectRetrying(() -> cold, null, W, H, -1L, -1L, null);
        assertTrue("still no name after the second read: unread", never.partMissing);
    }

    @Test
    public void whatWasTypedNeverDecidesTheKindOfBox() throws Exception {
        assertFalse(SafetyNet.neverPostField(SafetyNet.postFieldKind("", "", "Post text", "textMultiLine")));
        assertTrue(SafetyNet.neverPostField(SafetyNet.postFieldKind("", "", "Search or type web address", "uri")));
        assertTrue(SafetyNet.neverPostField(SafetyNet.postFieldKind("Subject", "", "", "text")));
        String tools = read("app/src/main/java/app/maya/Tools.java");
        assertFalse(tools.contains("postFieldKind(str(f.getText())"));
        assertEquals("unknown", ScreenDecision.editKind("Subject to change. To: everyone", "", "Post text", "textMultiLine"));
        assertEquals("message", ScreenDecision.editKind("the subject is trains", "id/message", "Message", "textMultiLine"));
        assertEquals("subject", ScreenDecision.editKind("", "id/subject", "", "text"));
        assertEquals("subject", ScreenDecision.editKind("", "", "", "text", "Subject"));
        assertEquals("recipient", ScreenDecision.editKind("", "", "To", "text"));
        ScreenWalk.Tree msg = ScreenWalk.Tree.edit("Subject: trains", "id/message", "Message", "textMultiLine",
                40, 1500, 900, 1600);
        ScreenWalk.Tree send = ScreenWalk.Tree.button("Send", 920, 1500, 1040, 1600);
        ScreenWalk.Walk w = ScreenWalk.collect(Collections.singletonList(win(
                ScreenWalk.Tree.group(0, 0, W, H, msg, send), "com.chat")), null, W, H, -1L);
        assertEquals("message", w.edits.get(0).kind);
    }
}
