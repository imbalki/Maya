package app.maya;

import android.view.accessibility.AccessibilityNodeInfo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

/**
 * Every approval card handles missing title, label, and app without printing "null",
 * names the app once when title matches app, and keeps ScreenSnap comparison unchanged.
 */
public class CardTextTest {

    private static String tap(String label, String app) {
        return Tools.tapCardText(label, app,
                l -> "Tap \u201c" + l + "\u201d",
                (l, a) -> "Tap \u201c" + l + "\u201d in " + a,
                () -> "Tap \u201cthis\u201d",
                a -> "Tap \u201cthis\u201d in " + a);
    }

    private static String browserTap(String label, String risky, String ids, String site) {
        String name = BrowserTools.buttonName(label, risky, ids);
        return BrowserTools.tapCardText(name, site,
                (n, s) -> "Tap \u201c" + n + "\u201d on " + s + " (background browser)",
                s -> "Tap \u201cthis\u201d in " + s,
                n -> "Tap \u201c" + n + "\u201d",
                () -> "Tap \u201cthis\u201d");
    }

    @Test
    public void sendCardOmitsMissingAppAndUsesReceiverFallback() {
        Guard.ScreenSnap withReceiver = new Guard.ScreenSnap("com.whatsapp", "Alice", "hi", "Send", false);
        assertEquals("WhatsApp\nAlice\n\u201chi\u201d",
                Tools.sendCardText("WhatsApp", withReceiver, "\u201chi\u201d"));
        assertEquals("Alice\n\u201chi\u201d",
                Tools.sendCardText(null, withReceiver, "\u201chi\u201d"));
        assertEquals("Alice\n\u201chi\u201d",
                Tools.sendCardText("   ", withReceiver, "\u201chi\u201d"));

        Guard.ScreenSnap noTitle = new Guard.ScreenSnap(null, null, null, null, null, null);
        String card = Tools.sendCardText(null, noTitle, null);
        assertFalse(card.contains("null"));
        assertEquals("Maya can't see who this goes to\nMaya can't read the text\nMaya can't tell if something is attached", card);

        String withAppNoTitle = Tools.sendCardText("Messages",
                new Guard.ScreenSnap("com.google.android.apps.messaging", null, "hi", "Tap \u201cthis\u201d", false),
                "\u201chi\u201d");
        assertEquals("Messages\nMaya can't see who this goes to\n\u201chi\u201d", withAppNoTitle);

        String nullSnap = Tools.sendCardText(null, null, null);
        assertFalse(nullSnap.contains("null"));
        assertEquals("Maya can't see who this goes to\nMaya can't read the text\nMaya can't tell if something is attached", nullSnap);
    }

    @Test
    public void sendCardShowsDuplicateAppNameOnce() {
        Guard.ScreenSnap chrome = new Guard.ScreenSnap("com.android.chrome", "Chrome", "hi", "Send", false);
        String card = Tools.sendCardText("Chrome", chrome, "\u201chi\u201d");
        assertFalse(card.contains("Chrome\nChrome"));
        assertFalse(card.contains("Chrome, Chrome"));
        assertEquals("Chrome\nMaya can't see who this goes to\n\u201chi\u201d", card);

        Guard.ScreenSnap caseMatch = new Guard.ScreenSnap("com.android.chrome", "chrome", null, "Send", false);
        assertEquals("Chrome\nMaya can't see who this goes to\nMaya can't read the text",
                Tools.sendCardText("Chrome", caseMatch, null));

        // When app is missing, title is shown once on its own line.
        assertEquals("Chrome", Tools.sendCardText(null, chrome, null).split("\n")[0]);
    }

    @Test
    public void screenSnapComparisonKeepsMissingValuesMissing() {
        Guard.ScreenSnap noTitle = new Guard.ScreenSnap("com.android.chrome", null, "hi", "Send", false);
        Guard.ScreenSnap chromeTitle = new Guard.ScreenSnap("com.android.chrome", "Chrome", "hi", "Send", false);
        Guard.ScreenSnap aliceTitle = new Guard.ScreenSnap("com.android.chrome", "Alice", "hi", "Send", false);
        Guard.ScreenSnap noApp = new Guard.ScreenSnap(null, "Chrome", "hi", "Send", false);
        Guard.ScreenSnap noButton = new Guard.ScreenSnap("com.android.chrome", "Chrome", "hi", null, false);
        assertFalse(noTitle.same(chromeTitle));
        assertFalse(chromeTitle.same(aliceTitle));
        assertFalse(chromeTitle.same(noApp));
        assertFalse(chromeTitle.same(noButton));
        assertTrue(noTitle.same(new Guard.ScreenSnap("com.android.chrome", "", "hi", "Send", false)));
    }

    @Test
    public void browserCardsHandleMissingTitleLabelAndSite() throws Exception {
        String noSite = BrowserTools.sendCardText("?",
                new Guard.ScreenSnap("?", null, "hi", "Send", null, null), "\u201chi\u201d");
        assertFalse(noSite.contains("null"));
        assertFalse(noSite.startsWith("?"));
        assertEquals("Maya can't see who this goes to\n\u201chi\u201d\nMaya can't tell if something is attached", noSite);

        String dupSite = BrowserTools.sendCardText("example.com",
                new Guard.ScreenSnap("example.com", "example.com", "hi", "Send", null, null), "\u201chi\u201d");
        assertFalse(dupSite.contains("example.com\nexample.com"));
        assertEquals("example.com\nMaya can't see who this goes to\n\u201chi\u201d\nMaya can't tell if something is attached", dupSite);

        assertEquals("Tap \u201cPay\u201d", browserTap("Pay", null, null, "?"));
        assertEquals("Tap \u201cthis\u201d in shop.example", browserTap(null, null, null, "shop.example"));
        assertEquals("Tap \u201cthis\u201d", browserTap("", " ", "", null));
        assertEquals("Tap \u201cthis\u201d", browserTap(null, null, null, "?"));

        assertEquals("Press Enter to send",
                BrowserTools.enterCardText("?", s -> "Press Enter to send on " + s + " (background browser)",
                        () -> "Press Enter to send"));

        assertEquals("Answer OK?",
                BrowserTools.dialogCardText("?", null, (s, m) -> "Answer OK on " + s + ":\n\u201c" + m + "\u201d",
                        m -> "\u201c" + m + "\u201d"));
        assertEquals("\u201cDelete item?\u201d",
                BrowserTools.dialogCardText("?", "Delete item?", (s, m) -> "Answer OK on " + s + ":\n\u201c" + m + "\u201d",
                        m -> "\u201c" + m + "\u201d"));

        JSONObject obj = new JSONObject().put("label", JSONObject.NULL).put("ids", JSONObject.NULL).put("draft", JSONObject.NULL);
        assertEquals("", BrowserTools.jsonStr(obj, "label"));
        assertEquals("", BrowserTools.jsonStr(obj, "ids"));
        assertEquals("", BrowserTools.jsonRaw(obj, "draft"));
    }

    @Test
    public void payAndDeleteCardsHandleMissingTitleLabelAndApp() {
        // Pay / Delete tap card with missing app, missing label, or both
        assertEquals("Tap \u201cPay\u201d", tap("Pay", null));
        assertEquals("Tap \u201cPay\u201d", tap("Pay", " "));
        assertEquals("Tap \u201cthis\u201d in Shop", tap(null, "Shop"));
        assertEquals("Tap \u201cthis\u201d in Shop", tap("  ", "Shop"));
        assertEquals("Tap \u201cthis\u201d", tap(null, null));

        assertEquals("Tap \u201cDelete\u201d", tap("Delete", null));
        assertEquals("Tap \u201cthis\u201d in Notes", tap(null, "Notes"));
        assertEquals("Tap \u201cthis\u201d", tap("", ""));

        // Unreadable buying screen fallback
        assertEquals("this app", Tools.unreadBuyApp(null, null));
        assertEquals("this app", Tools.unreadBuyApp(" ", ""));
        assertEquals("com.example.pay", Tools.unreadBuyApp(null, "com.example.pay"));

        // Enter key in money app / non-send field with missing app
        assertEquals("Press Enter to send",
                Tools.enterCardText(null, () -> "Press Enter to send", a -> "Press Enter to send in " + a));
        assertEquals("Press Enter to send",
                Tools.enterCardText("  ", () -> "Press Enter to send", a -> "Press Enter to send in " + a));

        // Detail wrapper leaves out blank/null draft
        assertEquals("Tap \u201cDelete\u201d",
                Tools.detailCardText(tap("Delete", null), null, d -> "\u201c" + d + "\u201d", (b, d) -> b + ":\n" + d));
        assertEquals("Tap \u201cPay\u201d:\n\u201c50\u201d",
                Tools.detailCardText(tap("Pay", null), "50", d -> "\u201c" + d + "\u201d", (b, d) -> b + ":\n" + d));
    }

    @Test
    public void settingsPictureAndVolumeCardsHandleMissingInputs() throws Exception {
        // Settings
        String noAppNoKind = Guard.securityCard(null, null);
        assertFalse(noAppNoKind.contains("null"));
        assertEquals("Change a setting for an app, I could not read its name", noAppNoKind);

        String noAppWithKind = Guard.securityCard(" ", "screen access");
        assertFalse(noAppWithKind.contains("null"));
        assertEquals("Give an app, I could not read its name screen access", noAppWithKind);

        String withAppNoKind = Guard.securityCard("Chrome", "");
        assertFalse(withAppNoKind.contains("null"));
        assertEquals("Change a setting for Chrome", withAppNoKind);

        // Picture
        assertEquals(R.string.card_keep_bank, Tools.keepWarn(null, null));
        assertEquals(R.string.card_keep_private, Tools.keepWarn(null, "com.android.systemui"));
        Tools.KeepPage pw = new Tools.KeepPage();
        pw.password = true;
        assertEquals(R.string.card_keep_password, Tools.keepWarn(pw, null));
        Tools.KeepPage otp = new Tools.KeepPage();
        otp.otpOrCard = true;
        assertEquals(R.string.card_keep_bank, Tools.keepWarn(otp, null));
        assertEquals(R.string.card_keep_otp, Tools.keepWarn(otp, "com.google.android.apps.messaging"));

        // Volume (no title/label/app in the card text; formats integer volume)
        String xml = TestFiles.read("src/main/res/values/strings.xml");
        assertTrue(xml.contains("<string name=\"tools_card_volume\">Set media volume to %1$d%%?</string>"));
        String vol = String.format(java.util.Locale.ROOT, "Set media volume to %d%%?", 40);
        assertFalse(vol.contains("null"));
        assertEquals("Set media volume to 40%?", vol);
    }

    @Test
    public void oneTimeCodeCardHandlesMissingServiceAndLabels() {
        String missingAll = OtpCopy.cardText(null);
        assertFalse(missingAll.contains("null"));
        assertEquals("Copy to the clipboard.", missingAll);

        String missingService = OtpCopy.cardText(new OtpCopy.Hit(1000L, null, null, "482917"));
        assertFalse(missingService.contains("null"));
        assertEquals("Copy to the clipboard.", missingService);

        String missingServiceWithPayment = OtpCopy.cardText(new OtpCopy.Hit(1000L, " ", "Rs 500", "482917"));
        assertFalse(missingServiceWithPayment.contains("null"));
        assertEquals("Copy to the clipboard. Payment of Rs 500.\n" + OtpRules.BANK_COPY_SCAM_WARNING, missingServiceWithPayment);

        String qNull = OtpCopy.whichQuestion(null);
        assertFalse(qNull.contains("null"));
        assertEquals("Which code should Maya copy?", qNull);

        String qMixed = OtpCopy.whichQuestion(Arrays.asList(null, " ", "AMZN"));
        assertFalse(qMixed.contains("null"));
        assertEquals("Which code should Maya copy? AMZN?", qMixed);

        assertEquals(Arrays.asList("a message, newer", "a message, older"),
                OtpCopy.optionLabels(Arrays.asList(
                        new OtpCopy.Hit(2000L, null, null, "111111"),
                        new OtpCopy.Hit(1000L, "", null, "222222"))));
        assertEquals(Collections.emptyList(), OtpCopy.optionLabels(Collections.emptyList()));
    }

    @Test
    public void underscoreOnlyButtonIdMatches41b08133AndCardCleansIt() {
        AccessibilityNodeInfo sibling = new AccessibilityNodeInfo() {
            @Override
            public CharSequence getText() {
                return "Send";
            }

            @Override
            public boolean isClickable() {
                return false;
            }
        };
        AccessibilityNodeInfo[] holder = new AccessibilityNodeInfo[1];
        AccessibilityNodeInfo parent = new AccessibilityNodeInfo() {
            @Override
            public int getChildCount() {
                return 2;
            }

            @Override
            public AccessibilityNodeInfo getChild(int index) {
                return index == 0 ? holder[0] : sibling;
            }

            @Override
            public String getViewIdResourceName() {
                return "com.example:id/send";
            }
        };
        AccessibilityNodeInfo btn = new AccessibilityNodeInfo() {
            @Override
            public boolean isClickable() {
                return true;
            }

            @Override
            public String getViewIdResourceName() {
                return "com.example:id/___";
            }

            @Override
            public AccessibilityNodeInfo getParent() {
                return parent;
            }
        };
        holder[0] = btn;
        String label = Guard.buttonLabel(btn);
        assertEquals("   ", label);
        assertEquals("Tap \u201cthis\u201d in Shop", tap(label, "Shop"));
        assertEquals("Give an app, I could not read its name screen access",
                Guard.securityCard(label, "screen access"));
    }

    @Test
    public void blankAppLabelFallsBackToPackageName() {
        assertNull(MayaService.appNameOrPkg("Chrome", null));
        assertNull(MayaService.appNameOrPkg(null, null));
        assertEquals("com.example.app", MayaService.appNameOrPkg("", "com.example.app"));
        assertEquals("com.example.app", MayaService.appNameOrPkg("   ", "com.example.app"));
        assertEquals("com.example.app", MayaService.appNameOrPkg(null, "com.example.app"));
        assertEquals("Chrome", MayaService.appNameOrPkg("Chrome", "com.android.chrome"));
    }
}
