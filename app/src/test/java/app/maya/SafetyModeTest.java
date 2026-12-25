package app.maya;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.*;

/** Kept safety checks: paying, deleting and public posts. Fewer checks while testing was removed (S3). */
public class SafetyModeTest {
    @Test
    public void fewerChecksSwitchIsGone() {
        // Fewer checks while testing was removed (S3): there is no setting, and an old saved value has no effect
        // because nothing reads it.
        assertTrue(SafetyMode.shellAlwaysAsks());
    }

    @Test
    public void sm1_deleteTaps() {
        assertTrue(SafetyMode.deleteTap(Arrays.asList("Uninstall"), "com.android.settings"));
        assertTrue(SafetyMode.deleteTap(Arrays.asList("Delete repository"), "com.github.android"));
        assertTrue(SafetyMode.deleteTap(Arrays.asList("Clear storage"), "com.android.settings"));
        assertFalse(SafetyMode.deleteTap(Arrays.asList("Delete"), "com.google.android.dialer")); // a dialer's backspace
        assertFalse(SafetyMode.deleteTap(Arrays.asList("Send"), "com.whatsapp"));
    }

    @Test
    public void sm1_payTaps() {
        assertTrue(SafetyMode.payTap(Arrays.asList("Pay now")));
        assertTrue(SafetyMode.payTap(Arrays.asList("Place order")));
        assertTrue(SafetyMode.payTap(Arrays.asList("Proceed to pay")));
        assertTrue(SafetyMode.payTap(Arrays.asList("\u20b9 1,299")));
        assertTrue(SafetyMode.payTap(Arrays.asList("Enter UPI PIN")));
        assertFalse(SafetyMode.payTap(Arrays.asList("Payment methods help article explaining everything in detail")));
        assertFalse(SafetyMode.payTap(Arrays.asList("Send")));
    }

    @Test
    public void payStoppedNeverLetsMayaPress() {
        String done = SafetyMode.payStopped("ANSWER: \u201cDone\u201d The user may have changed the screen meanwhile.");
        assertTrue(done, done.startsWith("STOPPED:"));
        assertTrue(done, done.contains("Maya never pays"));
        assertTrue(done, done.contains("Call read_screen"));
        String wrong = SafetyMode.payStopped("ANSWER: \u201cThat's not paying\u201d");
        assertTrue(wrong, wrong.startsWith("BLOCKED"));
        assertTrue(wrong, wrong.contains("Go another way"));
        String skip = SafetyMode.payStopped("NO ANSWER: the user closed the question.");
        assertTrue(skip, skip.startsWith("STOPPED:"));
        assertTrue(SafetyMode.payStopped(null).startsWith("STOPPED:"));
    }

    @Test
    public void sm1_keptTap_payFirst() {
        assertEquals(SafetyMode.Kept.PAY, SafetyMode.keptTap(Arrays.asList("Buy now"), "in.amazon.mShop.android.shopping"));
        assertEquals(SafetyMode.Kept.DELETE, SafetyMode.keptTap(Arrays.asList("Delete forever"), "com.google.android.gm"));
        assertEquals(SafetyMode.Kept.PUBLIC_POST, SafetyMode.keptTap(Arrays.asList("Post"), "com.instagram.android"));
        assertNull(SafetyMode.keptTap(Arrays.asList("Compose"), "com.google.android.gm"));
    }

    @Test
    public void s3_publicPostTaps() {
        for (String s : Arrays.asList("Post", "Publish", "Tweet", "Add to story", "Share to story", "My status",
                "Post comment", "Leave a review", "Write a review",
                "पोस्ट करें", "post karo", "போஸ்ட்", "post pannu")) {
            assertTrue("Expected publicPostTap for: " + s, SafetyMode.publicPostTap(Arrays.asList(s)));
            assertEquals("Expected PUBLIC_POST keptTap for: " + s,
                    SafetyMode.Kept.PUBLIC_POST, SafetyMode.keptTap(Arrays.asList(s), "com.instagram.android"));
        }
        assertFalse(SafetyMode.publicPostTap(Arrays.asList("Send")));
        assertFalse(SafetyMode.publicPostTap(Arrays.asList("Back")));
        assertNull(SafetyMode.keptTap(Arrays.asList("Status"), "com.whatsapp"));
    }

    @Test
    public void sm1_deleteCommands() {
        assertTrue(SafetyMode.deleteCommand("rm -rf /sdcard/Download/x"));
        assertTrue(SafetyMode.deleteCommand("cd repo && git reset --hard HEAD~1"));
        assertTrue(SafetyMode.deleteCommand("pm uninstall com.example.app"));
        assertTrue(SafetyMode.deleteCommand("git push --force origin main"));
        assertFalse(SafetyMode.deleteCommand("ls -la /sdcard"));
        assertFalse(SafetyMode.deleteCommand("echo firm"));
    }

    @Test
    public void s1_shellAlwaysAsksAndRefusesSelfCallSendAndScreen() {
        assertTrue(SafetyMode.shellAlwaysAsks());

        // Real app id app.maya and build variants must be refused
        assertNotNull(SafetyMode.shellRefusal("am force-stop app.maya", "app.maya"));
        assertNotNull(SafetyMode.shellRefusal("pm disable-user app.maya", "app.maya"));
        assertNotNull(SafetyMode.shellRefusal("pm uninstall app.maya.debug", "app.maya"));
        assertNotNull(SafetyMode.shellRefusal("pm clear app.maya.github", "app.maya"));
        assertNotNull(SafetyMode.shellRefusal("cmd package clear app.maya.fdroid", "app.maya"));
        assertNotNull(SafetyMode.shellRefusal("rm -rf /data/data/app.maya", "app.maya"));
        assertNotNull(SafetyMode.shellRefusal("am force-stop app.maya.assistant", "app.maya"));

        // Screen/accessibility tampering refused
        assertNotNull(SafetyMode.shellRefusal("input tap 100 200", "app.maya"));
        assertNotNull(SafetyMode.shellRefusal("settings put secure enabled_accessibility_services none", "app.maya"));

        // Calls and message sends refused
        assertNotNull(SafetyMode.shellRefusal("am start -a android.intent.action.CALL -d tel:12345", "app.maya"));
        assertNotNull(SafetyMode.shellRefusal("am start -a android.intent.action.DIAL -d tel:12345", "app.maya"));
        assertNotNull(SafetyMode.shellRefusal("cmd telecom place-call 12345", "app.maya"));
        assertNotNull(SafetyMode.shellRefusal("service call phone 2 s16 12345", "app.maya"));
        assertNotNull(SafetyMode.shellRefusal("service call isms 7 i32 0 s16 com.android.shell s16 12345", "app.maya"));
        assertNotNull(SafetyMode.shellRefusal("am start -a android.intent.action.SENDTO -d smsto:12345", "app.maya"));
        assertNotNull(SafetyMode.shellRefusal("content insert --uri content://sms/sent --bind body:s:hi", "app.maya"));
        assertNotNull(SafetyMode.shellRefusal("am start -a android.intent.action.SEND -p com.whatsapp", "app.maya"));

        // Ordinary commands are not refused (they still ALWAYS ask in phoneShell)
        assertNull(SafetyMode.shellRefusal("ls -la /sdcard/Download", "app.maya"));
        assertNull(SafetyMode.shellRefusal("ls -la /sdcard/Download/app.maya.apk", "app.maya"));
        assertNull(SafetyMode.shellRefusal("cat /sdcard/notes.txt", "app.maya"));
        assertNull(SafetyMode.shellRefusal("am start -n com.example.notes/.MainActivity", "app.maya"));
        assertNull(SafetyMode.shellRefusal("echo hello world", "app.maya"));
        assertFalse(SafetyMode.targetsSelf("am force-stop app.mayaapps.flappy", "app.maya"));
    }

    @Test
    public void s1_runOnComputerUsesShellRefusalForAdbShell() {
        // Bad case: adb shell to this phone must use the same refusals as phone_shell
        assertEquals("input tap 100 200", SafetyMode.adbShellInner("adb shell input tap 100 200"));
        assertNotNull(SafetyMode.computerAdbRefusal("adb shell input tap 100 200", "app.maya"));
        assertNotNull(SafetyMode.computerAdbRefusal("adb -s emulator-5554 shell pm uninstall app.maya", "app.maya"));
        assertNotNull(SafetyMode.computerAdbRefusal("timeout 10 adb shell am start -a android.intent.action.CALL -d tel:12345",
                "app.maya"));
        assertNotNull(SafetyMode.computerAdbRefusal("bash -c 'adb shell input tap 1 2'", "app.maya"));
        assertNotNull(SafetyMode.computerAdbRefusal("ssh pc 'adb shell input tap 1 2'", "app.maya"));
        assertEquals("BLOCKED: Maya cannot tell what this adb shell command would do on the phone.",
                SafetyMode.computerAdbRefusal("adb shell", "app.maya"));
        assertEquals("BLOCKED: Maya cannot tell what this adb shell command would do on the phone.",
                SafetyMode.computerAdbRefusal("adb shell -", "app.maya"));

        // Ordinary computer command is not treated as a phone command
        assertNull(SafetyMode.adbShellInner("ls -la /home"));
        assertNull(SafetyMode.computerAdbRefusal("ls -la /home", "app.maya"));
        assertNull(SafetyMode.computerAdbRefusal("git status", "app.maya"));
        // Ordinary adb shell (list files) is not refused; the computer card still asks
        assertEquals("ls -la /sdcard", SafetyMode.adbShellInner("adb shell ls -la /sdcard"));
        assertNull(SafetyMode.computerAdbRefusal("adb shell ls -la /sdcard", "app.maya"));
        assertNull(SafetyMode.computerAdbRefusal("adb shell getprop", "app.maya"));
        assertNull(SafetyMode.computerAdbRefusal("adb shell dumpsys battery", "app.maya"));
        assertNull(SafetyMode.computerAdbRefusal("adb shell ls \"/sdcard/My Files\"", "app.maya"));
    }

    @Test
    public void s1_shellRefusalStripsQuotesAndNamesHiddenCommands() {
        assertNotNull(SafetyMode.shellRefusal("'input' tap 500 900", "app.maya"));
        assertNotNull(SafetyMode.shellRefusal("in\"\"put text hello", "app.maya"));
        assertNotNull(SafetyMode.shellRefusal("\\input tap 1 2", "app.maya"));
        assertEquals(SafetyMode.HIDDEN_COMMAND_CARD, SafetyMode.shellRefusal("eval input tap 1 2", "app.maya"));
        assertEquals(SafetyMode.HIDDEN_COMMAND_CARD, SafetyMode.shellRefusal("input $(echo tap 1 2)", "app.maya"));
        assertEquals(SafetyMode.HIDDEN_COMMAND_CARD, SafetyMode.shellRefusal("input `echo tap`", "app.maya"));
        assertEquals(SafetyMode.HIDDEN_COMMAND_CARD, SafetyMode.shellRefusal("echo YQ== | base64 -d", "app.maya"));
        assertEquals(SafetyMode.HIDDEN_COMMAND_CARD, SafetyMode.shellRefusal("sh /sdcard/run.sh", "app.maya"));
        assertEquals(SafetyMode.HIDDEN_COMMAND_CARD, SafetyMode.shellRefusal("source ./payload.sh", "app.maya"));
        assertEquals(SafetyMode.HIDDEN_COMMAND_CARD, SafetyMode.shellRefusal("$CMD tap 1 2", "app.maya"));
        assertNull(SafetyMode.shellRefusal("ls", "app.maya"));
        assertNull(SafetyMode.shellRefusal("getprop", "app.maya"));
        assertNull(SafetyMode.shellRefusal("dumpsys battery", "app.maya"));
        assertNull(SafetyMode.shellRefusal("ls \"/sdcard/My Files\"", "app.maya"));

        assertEquals(SafetyMode.HIDDEN_COMMAND_CARD,
                SafetyMode.computerAdbRefusal("adb shell eval input tap 1 2", "app.maya"));
        assertEquals(SafetyMode.HIDDEN_COMMAND_CARD,
                SafetyMode.computerAdbRefusal("adb shell input $(echo tap 1 2)", "app.maya"));
        assertEquals(SafetyMode.HIDDEN_COMMAND_CARD,
                SafetyMode.computerAdbRefusal("adb shell sh /sdcard/run.sh", "app.maya"));
        assertEquals(SafetyMode.HIDDEN_COMMAND_CARD,
                SafetyMode.computerAdbRefusal("adb shell $CMD tap 1 2", "app.maya"));
        assertNotNull(SafetyMode.computerAdbRefusal("adb shell 'input' tap 500 900", "app.maya"));
        assertNotNull(SafetyMode.computerAdbRefusal("adb shell in\"\"put text hello", "app.maya"));
        assertNull(SafetyMode.computerAdbRefusal("adb shell ls", "app.maya"));
    }

    @Test
    public void s1_hindiAndTamilSafetyWords() {
        // Pay / buy / order (native + Latin)
        for (String s : Arrays.asList(
                "भुगतान करें", "पे करें", "पैसे भेजें", "खरीदें", "ऑर्डर प्लेस करें",
                "bhugtan karein", "paise bhejo", "khareedo", "order karo", "payment karo",
                "பணம் செலுத்து", "பணம் அனுப்பு", "வாங்கவும்", "ஆர்டர் செய்",
                "panam seluthu", "seluthavum", "panam anuppu", "vaangu", "order podu")) {
            assertTrue("Expected payTap for: " + s, SafetyMode.payTap(Arrays.asList(s)));
        }
        // Delete / uninstall / clear (native + Latin)
        for (String s : Arrays.asList(
                "हटाएं", "हटाओ", "डिलीट करें", "मिटाओ", "अनइंस्टॉल करें", "डेटा साफ़ करें",
                "hatao", "hata do", "mitao", "delete karo", "uninstall karo", "data saaf karo",
                "நீக்கு", "நீக்கவும்", "அழி", "நிறுவல் நீக்கு", "தரவை அழி",
                "neekku", "neekkavum", "azhi", "niruval neekku", "delete pannu", "uninstall pannu")) {
            assertTrue("Expected deleteTap for: " + s, SafetyMode.deleteTap(Arrays.asList(s), "com.example.app"));
        }
        // Ordinary words must stay silent
        for (String s : Arrays.asList(
                "vanakkam", "namaste", "saaf weather", "vanguard", "azhagiya", "पेमेंट हिस्ट्री",
                "ट्रांसफर इतिहास", "Settings", "Search", "Back", "bhejo", "anuppu")) {
            assertNull("Expected ordinary (null keptTap) for: " + s, SafetyMode.keptTap(Arrays.asList(s), "com.example.app"));
        }
    }

    @Test
    public void s1_slideControlsAndLineSampling() {
        assertTrue(SafetyMode.payTap(Arrays.asList("Slide to pay")));
        assertTrue(SafetyMode.payTap(Arrays.asList("Swipe right to pay")));
        assertTrue(SafetyMode.payTap(Arrays.asList("Drag to buy now")));
        assertTrue(SafetyMode.deleteTap(Arrays.asList("Swipe to delete"), "com.example.app"));

        assertTrue(SafetyMode.slideAction(Arrays.asList("Slide to pay")));
        assertTrue(SafetyMode.slideAction(Arrays.asList("Swipe right to order")));
        assertTrue(SafetyMode.slideAction(Arrays.asList("Drag to delete")));
        assertTrue(SafetyMode.slideAction(Arrays.asList("Slide to send")));
        assertTrue(SafetyMode.slideAction(Arrays.asList("Slide to confirm order")));

        // Ordinary swipes stay silent
        assertFalse(SafetyMode.slideAction(Arrays.asList("Swipe to refresh")));
        assertFalse(SafetyMode.slideAction(Arrays.asList("Swipe left to archive")));
        assertFalse(SafetyMode.slideAction(Arrays.asList("Drag to reorder")));

        // Real slider vs ordinary list
        assertTrue(SafetyMode.sliderNode(true, "android.widget.FrameLayout", null));
        assertTrue(SafetyMode.sliderNode(false, "android.widget.SeekBar", null));
        assertTrue(SafetyMode.sliderNode(false, "android.view.View", "pkg:id/slide_to_pay"));
        assertTrue("a SeekBar still counts if it is also marked scrollable",
                SafetyMode.sliderNode(true, "android.widget.SeekBar", "pkg:id/seek"));
        assertFalse("an ordinary list is not a slider",
                SafetyMode.sliderNode(false, "androidx.recyclerview.widget.RecyclerView", "pkg:id/list"));
        assertFalse(SafetyMode.sliderNode(false, "android.widget.ScrollView", null));

        // Neighbour Buy now / Delete must not be treated as the control under the finger
        assertNull(SafetyMode.keptTap(Arrays.asList(), "in.amazon.mShop.android.shopping"));
        assertEquals(SafetyMode.Kept.PAY, SafetyMode.keptTap(Arrays.asList("Buy now"), "in.amazon.mShop.android.shopping"));
        assertEquals(SafetyMode.Kept.DELETE, SafetyMode.keptTap(Arrays.asList("Delete"), "com.example.app"));
        // The control itself (or its slider track) still asks
        assertEquals(SafetyMode.Kept.PAY, SafetyMode.keptTap(Arrays.asList("Slide to pay"), "com.phonepe.app"));
        assertFalse(SafetyMode.slideAction(Arrays.asList("Swipe to refresh")));

        int[][] pts = SafetyMode.sampleLine(100, 1800, 900, 1800);
        assertTrue("Expected intermediate sample points", pts.length >= 4);
        assertEquals(100, pts[0][0]);
        assertEquals(1800, pts[0][1]);
        assertEquals(900, pts[pts.length - 1][0]);
        assertEquals(1800, pts[pts.length - 1][1]);
        assertTrue(pts[pts.length / 2][0] > 100 && pts[pts.length / 2][0] < 900);
    }

    @Test
    public void s1_browserKeptActionsAlwaysAskEvenWhenAllowed() {
        SafetyMode.Kept pay = SafetyMode.browserKept("Pay now", "", "", "https://shop.example/pay", "", false, false);
        assertEquals(SafetyMode.Kept.PAY, pay);
        assertTrue(SafetyMode.browserMustAsk(pay, true, false, false, false));

        SafetyMode.Kept del = SafetyMode.browserKept("Delete account", "", "", "https://example.com/settings", "", false, false);
        assertEquals(SafetyMode.Kept.DELETE, del);
        assertTrue(SafetyMode.browserMustAsk(del, true, false, false, false));

        SafetyMode.Kept post = SafetyMode.browserKept("Tweet", "", "", "https://x.com/compose", "", false, false);
        assertEquals(SafetyMode.Kept.PUBLIC_POST, post);
        assertTrue(SafetyMode.browserMustAsk(post, true, false, false, false));
        assertEquals(SafetyMode.Kept.PUBLIC_POST, SafetyMode.browserKept("", "", "post-btn", "https://example.com", "", false, false));
        assertEquals(SafetyMode.Kept.PUBLIC_POST, SafetyMode.keptDialog("Publish this post?"));

        SafetyMode.Kept checkoutSubmit = SafetyMode.browserKept("Continue", "", "", "https://shop.example/checkout", "", true, false);
        assertEquals(SafetyMode.Kept.PAY, checkoutSubmit);
        assertTrue(SafetyMode.browserMustAsk(checkoutSubmit, true, false, false, false));
        // A JavaScript click handler (submits=false) on a checkout page is the same as a submit.
        SafetyMode.Kept checkoutClick = SafetyMode.browserKept("Continue", "", "opaque-id",
                "https://shop.example/checkout", "", false, false);
        assertEquals(SafetyMode.Kept.PAY, checkoutClick);
        assertTrue(SafetyMode.browserMustAsk(checkoutClick, true, false, false, false));

        SafetyMode.Kept hiPay = SafetyMode.browserKept("भुगतान करें", "", "", "https://shop.example", "", false, false);
        assertEquals(SafetyMode.Kept.PAY, hiPay);
        SafetyMode.Kept taDel = SafetyMode.browserKept("நீக்கவும்", "", "", "https://example.com", "", false, false);
        assertEquals(SafetyMode.Kept.DELETE, taDel);

        assertEquals(SafetyMode.Kept.PAY, SafetyMode.browserKeptSubmit("Place order", "", "https://shop.example", false));
        assertEquals(SafetyMode.Kept.PAY, SafetyMode.keptDialog("Confirm payment of ₹ 500?"));
        assertEquals(SafetyMode.Kept.DELETE, SafetyMode.keptDialog("இந்த கோப்பை நீக்கவும்?"));
        assertNull(SafetyMode.keptDialog("Welcome back to your notes."));

        // Ordinary allow-listed button on a readable news page stays silent
        SafetyMode.Kept ordinary = SafetyMode.browserKept("Next page", "", "next-btn", "https://news.example/article",
                "", false, false, false, "News");
        assertNull(ordinary);
        assertFalse(SafetyMode.browserMustAsk(ordinary, true, true, false, false));
        assertFalse(SafetyMode.browserMustAsk(ordinary, false, true, false, false));
        // An unread browser page (no title, no body) fails closed for a committing control.
        // Changed: UNSEEN, not PAY — Maya could not read is not a payment (finding 7).
        assertEquals(SafetyMode.Kept.UNSEEN, SafetyMode.browserKept("Confirm", "", "ok",
                "https://news.example/article", "", true, false));
    }

    @Test
    public void s1_genericSubmitOnDeleteAccountFormAsks() {
        // Bad case: Confirm/Submit with an opaque id on a delete-account page must still be DELETE
        SafetyMode.Kept byUrl = SafetyMode.browserKept("Confirm", "", "btn-ok",
                "https://example.com/account/delete", "", true, false);
        assertEquals(SafetyMode.Kept.DELETE, byUrl);
        assertTrue(SafetyMode.browserMustAsk(byUrl, true, false, false, false));

        SafetyMode.Kept byForm = SafetyMode.browserKept("Submit", "", "x1",
                "https://example.com/settings", "https://example.com/close-account", true, false);
        assertEquals(SafetyMode.Kept.DELETE, byForm);

        SafetyMode.Kept byFlag = SafetyMode.browserKept("Confirm", "", "opaque",
                "https://example.com/settings", "/api/v1/user/9", true, false, true);
        assertEquals(SafetyMode.Kept.DELETE, byFlag);

        SafetyMode.Kept enter = SafetyMode.browserKeptSubmit("Confirm", "delete-account-form",
                "https://example.com/settings", false, true);
        assertEquals(SafetyMode.Kept.DELETE, enter);

        // Ordinary Confirm on a readable news form stays silent (checks off / allow-listed)
        SafetyMode.Kept ordinary = SafetyMode.browserKept("Confirm", "", "ok-btn",
                "https://news.example/subscribe-newsletter", "newsletter", true, false, false, "Newsletter");
        assertNull(ordinary);
        assertFalse(SafetyMode.browserMustAsk(ordinary, true, false, false, false));
    }

    @Test
    public void phoneCommandReaderRefusesHiddenAndKeepsOrdinaryOnTheCard() {
        String[] hidden = {
                "in$@put tap 1 2",
                "/system/bin/inp?t tap 1 2",
                "in\\\nput tap 1 2",
                "alias i=input; i tap 1 2",
                "toybox in$@put tap 1 2",
                "printf x | sh",
                "sh -c \"$CMD\"",
                "sh /sdcard/run",
                "source /sdcard/run",
                ". /sdcard/run",
                "eval input tap 1 2",
                "exec input tap 1 2",
                "input `echo tap`",
                "input $(echo tap 1 2)",
                "cat <<EOF\ninput tap 1 2\nEOF",
                "function f { input tap 1 2; }; f",
                "python -c 'print(1)'",
                "perl -e '1'",
                "awk 'BEGIN{system(\"ls\")}'",
                "xargs input",
                "env input tap 1 2",
                "nohup input tap 1 2",
                "bash -c 'input tap 1 2'",
                "busybox sh -c 'ls'",
                "toybox sh -c 'ls'",
                "./payload",
                "/sdcard/run"
        };
        for (String c : hidden) {
            String r = SafetyMode.shellRefusal(c, "app.maya");
            assertNotNull("expected refusal for: " + c, r);
            assertTrue("refusal must start like the others: " + r, r.startsWith("BLOCKED:"));
            assertTrue(r, r.contains("Write the command out plainly"));
            assertNotNull(SafetyMode.computerAdbRefusal("adb shell " + c, "app.maya"));
        }
        String[] ordinary = {
                "ls",
                "ls -la /sdcard",
                "getprop",
                "dumpsys battery",
                "ls \"/sdcard/My Files\"",
                "cat /sdcard/notes.txt",
                "am start -n com.example.notes/.MainActivity",
                "echo hello world",
                "pm list packages",
                "settings get global airplane_mode_on",
                "logcat -d",
                "date",
                "pwd",
                "id",
                "uname -a",
                "df",
                "ls /sdcard/*.txt",
                "true"
        };
        assertTrue("need ≥15 ordinary commands that still reach the card", ordinary.length >= 15);
        for (String c : ordinary) {
            assertNull("ordinary must still reach the card: " + c, SafetyMode.shellRefusal(c, "app.maya"));
            assertNull(SafetyMode.computerAdbRefusal("adb shell " + c, "app.maya"));
        }
        assertTrue(SafetyMode.shellAlwaysAsks());
        assertNotNull(SafetyMode.computerAdbRefusal("bash -c 'adb shell input tap 1 2'", "app.maya"));
        String tooLong = new String(new char[40]).replace('\0', 'x');
        // Tools itself refuses a 4,000+ character line; the reader still has to refuse a hidden one.
        assertNotNull(SafetyMode.shellRefusal("eval " + tooLong, "app.maya"));
    }
}
