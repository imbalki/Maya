package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.file.Files;

import org.junit.Test;

/** Screenshot keep=true saves to Pictures/Maya and this chat's files, with a share path. */
public class ScreenshotKeepTest {

    private static final String CHAT = "c1abc2";
    private static final String NAME = "Maya_20261230_120000.jpg";
    private static final String PATH = "/root/.maya/sessions/" + CHAT + "/files/" + NAME;

    @Test
    public void keepIsOffByDefaultAndNamedInTheTool() throws Exception {
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        int shot = tools.indexOf("t.put(tool(\"screenshot\"");
        assertTrue(shot >= 0);
        String spec = tools.substring(shot, tools.indexOf("t.put(tool(\"wait\"", shot));
        assertTrue(spec.contains("\"keep\""));
        assertTrue("default off: optBoolean keep is false when omitted",
                tools.contains("screenshot(a.optBoolean(\"show\"), a.optBoolean(\"keep\"))"));
        assertTrue(tools.contains("Pictures/Maya"));
        assertTrue(tools.contains("Maya_"));
        assertTrue("keep once, then pass the returned path",
                spec.contains("pass the returned path") && spec.contains("do not search the gallery"));
    }

    @Test
    public void passwordBankOtpAndUnknownAreNotKept() throws Exception {
        Guard.clearPaySeen();
        assertEquals(Tools.KeepHow.ASK, Tools.keepHow(null, false, false, false, false));
        assertEquals(Tools.KeepHow.ASK, Tools.keepHow("", false, false, false, false));
        assertTrue(Tools.keepForbidden("com.android.chrome", true));
        assertTrue(Tools.keepForbidden("com.google.android.apps.authenticator2", false));
        assertTrue(Tools.keepForbidden("com.bitwarden.app", false));
        assertTrue(Tools.keepForbidden("com.example.mybank", false));
        assertTrue(Tools.keepForbidden("com.phonepe.app", false));
        assertEquals(Tools.KeepHow.NEVER, Tools.keepHow("com.android.systemui", false, false, false, false));
        assertEquals(Tools.KeepHow.AUTO, Tools.keepHow("com.android.chrome", false, false, false, false));
        assertEquals("mail asks", Tools.KeepHow.ASK, Tools.keepHow("com.google.android.gm", false, false, false, false));
        assertEquals("messages ask", Tools.KeepHow.ASK,
                Tools.keepHow("com.google.android.apps.messaging", false, false, false, false));
        assertEquals("unknown apps ask", Tools.KeepHow.ASK, Tools.keepHow("com.axis.mobile", false, false, false, false));
        assertEquals("a capped walk asks", Tools.KeepHow.ASK,
                Tools.keepHow("com.android.chrome", false, false, true, false));
        assertEquals("unreadable asks", Tools.KeepHow.ASK,
                Tools.keepHow("com.android.chrome", false, false, false, true));
        assertEquals(Tools.KeepHow.NEVER, Tools.keepHow("com.android.chrome", false, true, false, false));
        assertEquals("maps asks", Tools.KeepHow.ASK, Tools.keepHow("com.google.android.apps.maps", false, false, false, false));
        assertEquals("YouTube asks", Tools.KeepHow.ASK, Tools.keepHow("com.google.android.youtube", false, false, false, false));
        assertEquals("gallery asks", Tools.KeepHow.ASK, Tools.keepHow("com.google.android.apps.photos", false, false, false, false));
        assertTrue(Tools.keepSecretWords("verification code"));
        assertTrue(Tools.keepSecretWords("CVV"));
        assertTrue(Tools.keepSecretWords("Your OTP is 123456"));
        assertTrue(Tools.keepSecretWords("Account number"));
        assertFalse(Tools.keepSecretWords("Add to cart"));
        assertFalse("a shop offer is not a card expiry", Tools.keepSecretWords("Offer expires tomorrow"));
        assertFalse("shop pay by UPI stays ordinary", Tools.keepSecretWords("pay by UPI"));
        assertFalse("delivery PIN code stays ordinary", Tools.keepSecretWords("PIN code"));
        assertFalse(Tools.keepSecretWords("Enter PIN code for delivery"));
        assertTrue("UPI ID with a value", Tools.keepSecretWords("UPI ID 98765@oksbi"));
        assertTrue("PIN with a value", Tools.keepSecretWords("PIN 1234"));
        assertTrue("Aadhaar with a value", Tools.keepSecretWords("Aadhaar 1234 5678 9012"));
        assertTrue("PAN with a value", Tools.keepSecretWords("PAN ABCDE1234F"));
        assertTrue("shown password with a value", Tools.keepSecretWords("Password: hunter2"));
        assertTrue("MPIN with a value", Tools.keepSecretWords("MPIN 1234"));
        assertTrue("letters only next to password", Tools.keepSecretWords("Password: abcd"));
        assertTrue("letters only next to recovery code", Tools.keepSecretWords("recovery code ABCD"));
        assertFalse("forgot password has no value", Tools.keepSecretWords("Forgot password"));
        assertEquals("a shop page with UPI and PIN code stays ordinary",
                Tools.KeepHow.AUTO, Tools.keepHow("com.android.chrome", false,
                        Tools.keepSecretWords("pay by UPI Enter PIN code for delivery"), false, false));
        assertTrue(Tools.keepAsked("save a screenshot of this page"));
        assertTrue(Tools.keepAsked("take a picture"));
        assertFalse(Tools.keepAsked("what's the price on this shop"));
        assertFalse(Tools.keepAsked(null));
        assertEquals("OTP in messages is never kept", Tools.KeepHow.NEVER,
                Tools.keepHow("com.google.android.apps.messaging", false, true, false, false));
        assertEquals("food apps that are not shops ask", Tools.KeepHow.ASK,
                Tools.keepHow("com.zomato.android", false, false, false, false));
        assertTrue(Tools.keepSecretWords("seed phrase"));
        assertTrue(Tools.keepSecretWords("recovery phrase"));
        assertTrue(Tools.keepSecretWords("backup codes"));
        assertTrue("UPI next to a name@bank address", Tools.keepSecretWords("UPI name@oksbi"));
        assertFalse("short pin: 12 needs nothing", Tools.keepSecretWords("pin: 12"));
        assertFalse(Tools.keepForbidden("com.android.chrome", false));
        assertFalse("mail is not never-keep; it asks", Tools.keepForbidden("com.google.android.gm", false));
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        String keep = tools.substring(tools.indexOf("enum KeepHow"), tools.indexOf("static String keepChatPath"));
        assertTrue("one look per picture", keep.contains("lookKeepPage") && keep.contains("walkKeep"));
        assertTrue("node cap asks, it does not keep by itself", keep.contains("capped"));
        assertTrue(keep.contains("keepAsked"));
        assertTrue("unasked keep only in a look-up on a shop or browser page",
                keep.contains("SearchWatch.isLookUp"));
        assertTrue("unasked auto keep is only shop or browser",
                keep.contains("shopOrBrowser") && !keep.contains("youtube") && !keep.contains("maps"));
        assertTrue(keep.contains("the user did not ask for a picture"));
        assertTrue(TestFiles.read("src/main/res/values/strings.xml")
                .contains("Keep a picture of this screen?"));
    }

    @Test
    public void askedKeepOnOtpBankOrPasswordShowsAWarning() throws Exception {
        Tools.KeepPage otp = new Tools.KeepPage();
        otp.otpOrCard = true;
        assertEquals(R.string.card_keep_otp, Tools.keepWarn(otp, "com.google.android.apps.messaging"));
        Tools.KeepPage pw = new Tools.KeepPage();
        pw.password = true;
        assertEquals(R.string.card_keep_password, Tools.keepWarn(pw, "com.android.chrome"));
        Tools.KeepPage bankWords = new Tools.KeepPage();
        bankWords.otpOrCard = true;
        assertEquals(R.string.card_keep_bank, Tools.keepWarn(bankWords, "com.phonepe.app"));
        assertEquals(R.string.card_keep_bank, Tools.keepWarn(new Tools.KeepPage(), "com.phonepe.app"));
        assertEquals(R.string.card_keep_otp, Tools.keepWarn(new Tools.KeepPage(),
                "com.google.android.apps.authenticator2"));
        assertEquals(R.string.card_keep_password, Tools.keepWarn(new Tools.KeepPage(), "com.bitwarden.app"));
        assertEquals(R.string.card_keep_private, Tools.keepWarn(new Tools.KeepPage(), "com.android.systemui"));
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        String note = tools.substring(tools.indexOf("private String keepNote("),
                tools.indexOf("static int keepWarn("));
        assertTrue("asked NEVER uses the warning",
                note.contains("keepAsked") && note.contains("keepWarn") && note.contains("askConfirm"));
        assertTrue("asked is the owner's own message in this job",
                note.contains("currentRequest()"));
        assertTrue("unasked private is not kept",
                note.contains("the user did not ask for a picture"));
        assertFalse(note.contains("Not kept: that screen is private"));
        assertTrue(note.contains("Android would not save"));
        String spec = tools.substring(tools.indexOf("t.put(tool(\"screenshot\""),
                tools.indexOf("t.put(tool(\"wait\""));
        assertTrue("the tool names the warning when the user asked",
                spec.contains("unless the user asked") && spec.contains("one warning first")
                        && !spec.contains("never kept"));
        String xml = TestFiles.read("src/main/res/values/strings.xml");
        assertTrue(xml.contains("This picture shows a one-time code. Anyone who can see your photos can see it."));
        assertTrue(xml.contains("This picture shows a bank or payment screen. Anyone who can see your photos can see it."));
        assertTrue(xml.contains("This picture shows a password. Anyone who can see your photos can see it."));
    }

    @Test
    public void galleryOwnPicturesStaySkippedByAttach() {
        GalleryPick.Image maya = new GalleryPick.Image(1, "Maya_20261230_120000.jpg", "Maya",
                "Pictures/Maya/", 1, "image/jpeg", "content://img/1", 100);
        assertTrue(GalleryPick.own(maya));
        assertTrue(GalleryPick.isScreenshot(new GalleryPick.Image(2, "Screenshot_1.png", "Screenshots",
                "Pictures/Screenshots/", 2, "image/png", "content://img/2", 100)));
        assertNull("latest_photo still skips Maya's own",
                GalleryPick.choose(java.util.Collections.singletonList(maya), "latest_photo",
                        null, null, false, 2, java.time.ZoneOffset.UTC));
    }

    @Test
    public void keepPathIsWhatShareAcceptsAndAnotherChatCannotUseIt() {
        assertEquals(PATH, Tools.keepChatPath(CHAT, NAME));
        assertTrue(Tools.keepBelongsToChat(CHAT, NAME));
        assertTrue(Tools.keepBelongsToChat(CHAT, PATH));
        assertFalse("another chat cannot use the path",
                Tools.keepBelongsToChat("other", PATH));
        assertFalse(Tools.keepBelongsToChat(CHAT, "/root/.maya/sessions/other/files/" + NAME));
        assertFalse(Tools.keepBelongsToChat(CHAT, "../" + NAME));
        assertNull(Tools.keepChatPath(null, NAME));
        assertNull(Tools.keepChatPath("../x", NAME));
        assertNull(Tools.keepChatPath(CHAT, "photo.jpg"));
        assertNull(Tools.keepChatPath(CHAT, "Maya_/evil.jpg"));
    }

    @Test
    public void attachTakesThisChatKeptPictureByNameOrPath() throws Exception {
        File dir = Files.createTempDirectory("maya-keep").toFile();
        File pic = new File(dir, NAME);
        Files.write(pic.toPath(), new byte[]{1, 2, 3});
        assertEquals(pic.getCanonicalFile(), GalleryAttach.keptPicture(dir, CHAT, NAME, null).getCanonicalFile());
        assertEquals(pic.getCanonicalFile(),
                GalleryAttach.keptPicture(dir, CHAT, null, PATH).getCanonicalFile());
        assertNull(GalleryAttach.keptPicture(dir, CHAT, null, "/root/.maya/sessions/other/files/" + NAME));
        assertNull("another chat cannot use this chat's path even if the file is in the folder",
                GalleryAttach.keptPicture(dir, "other", null, PATH));
        File gone = Files.createTempDirectory("maya-keep-empty").toFile();
        assertNull("name only looks in that chat's own folder",
                GalleryAttach.keptPicture(gone, "other", NAME, null));
        assertNull(GalleryAttach.keptPicture(gone, CHAT, NAME, null));
    }

    @Test
    public void screenshotAnswerPathGoesIntoShareAndAttach() throws Exception {
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        String keep = tools.substring(tools.indexOf("private String keepNote("),
                tools.indexOf("private String keepToGallery("));
        assertTrue("the chat copy uses the same path share accepts",
                keep.contains("keepChatPath") && keep.contains("keepToChat"));
        assertTrue(keep.contains("/root/.maya/sessions/") || keep.contains("keepChatPath("));
        String phone = TestFiles.read("src/main/java/app/maya/PhoneTools.java");
        String agent = phone.substring(phone.indexOf("private File agentFile("),
                phone.indexOf("private String share("));
        assertTrue("share accepts this chat's files",
                agent.contains("root/.maya/sessions/") && agent.contains("/files"));
        String attach = TestFiles.read("src/main/java/app/maya/GalleryAttach.java");
        String run = attach.substring(attach.indexOf("static String run("),
                attach.indexOf("private static List<GalleryPick.Image> gallery("));
        assertTrue("attach_picture takes a kept picture by name or path before the gallery",
                run.contains("keptPicture") && run.indexOf("keptPicture") < run.indexOf("gallery(svc"));
        assertTrue(attach.contains("\"path\""));
        assertTrue("latest still skips Maya's own",
                attach.contains("GalleryPick.own") || attach.contains("GalleryPick.choose"));
    }
}
