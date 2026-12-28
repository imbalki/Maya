package app.maya;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class MayaChatStyleTest {
    private static File repoFile(String relative) {
        File direct = new File(relative);
        if (direct.isFile()) return direct;
        return new File("app/" + relative);
    }

    private static String read(String relative) throws Exception {
        File f = repoFile(relative);
        assertTrue(relative + " not found", f.isFile());
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void lightAndDarkMayaStylesAreBothBuiltFromTheirOwnPalettes() {
        MayaLook.Palette lightPalette = MayaLook.light("Butter");
        MayaChatStyle light = MayaChatStyle.from(new MayaLook.Style(lightPalette, false,
                "Butter", MayaSettings.TEXT_STANDARD, 1f));
        MayaLook.Palette darkPalette = MayaLook.dark();
        MayaChatStyle dark = MayaChatStyle.from(new MayaLook.Style(darkPalette, true,
                MayaSettings.MODE_DARK, MayaSettings.TEXT_STANDARD, 1f));

        assertFalse(light.dark);
        assertTrue(dark.dark);
        assertEquals(lightPalette.bg, light.bg);
        assertEquals(lightPalette.card, light.card);
        assertEquals(lightPalette.ink, light.text);
        assertEquals(lightPalette.gold, light.accent);
        assertEquals(lightPalette.onGold, light.onAccent);
        assertEquals(lightPalette.blue, light.accentText);
        assertEquals(lightPalette.goldBg, light.userBubble);
        assertEquals(darkPalette.bg, dark.bg);
        assertEquals(darkPalette.card, dark.card);
        assertEquals(darkPalette.ink, dark.text);
        assertNotEquals(light.bg, dark.bg);
        assertNotEquals(light.card, dark.card);
        assertNotEquals(light.text, dark.text);
        assertNotEquals(0, light.accentText);
        assertNotEquals(0, dark.accentText);
    }

    @Test
    public void openingTheChatNeverChangesTheSharedBuddyPalette() throws Exception {
        int bg = Ui.BG, card = Ui.CARD, card2 = Ui.CARD2, text = Ui.TEXT, muted = Ui.MUTED, text2 = Ui.TEXT2,
                accent = Ui.ACCENT, ok = Ui.OK, user = Ui.USER, err = Ui.ERR, onAccent = Ui.ON_ACCENT,
                accentText = Ui.ACCENT_TEXT, nav = Ui.NAV, code = Ui.CODE, codeText = Ui.CODE_TEXT,
                line = Ui.LINE, outline = Ui.OUTLINE, accentSoft = Ui.ACCENT_SOFT, errSoft = Ui.ERR_SOFT;
        boolean dark = Ui.DARK;
        try {
            Ui.BG = 0x11111111; Ui.CARD = 0x22222222; Ui.CARD2 = 0x33333333; Ui.TEXT = 0x44444444;
            Ui.MUTED = 0x55555555; Ui.TEXT2 = 0x66666666; Ui.ACCENT = 0x77777777; Ui.OK = 0x01020304;
            Ui.USER = 0x05060708; Ui.ERR = 0x090A0B0C; Ui.ON_ACCENT = 0x0D0E0F10; Ui.ACCENT_TEXT = 0x11223344;
            Ui.NAV = 0x55667788; Ui.CODE = 0x99AABBCC; Ui.CODE_TEXT = 0xDDEEFF00; Ui.LINE = 0x12345678;
            Ui.OUTLINE = 0x23456789; Ui.ACCENT_SOFT = 0x3456789A; Ui.ERR_SOFT = 0x456789AB; Ui.DARK = false;
            MayaChatStyle.from(new MayaLook.Style(MayaLook.light("Butter"), false,
                    "Butter", MayaSettings.TEXT_STANDARD, 1f));
            MayaChatStyle.from(new MayaLook.Style(MayaLook.dark(), true,
                    MayaSettings.MODE_DARK, MayaSettings.TEXT_STANDARD, 1f));
            assertEquals(0x11111111, Ui.BG);
            assertEquals(0x22222222, Ui.CARD);
            assertEquals(0x33333333, Ui.CARD2);
            assertEquals(0x44444444, Ui.TEXT);
            assertEquals(0x55555555, Ui.MUTED);
            assertEquals(0x66666666, Ui.TEXT2);
            assertEquals(0x77777777, Ui.ACCENT);
            assertEquals(0x01020304, Ui.OK);
            assertEquals(0x05060708, Ui.USER);
            assertEquals(0x090A0B0C, Ui.ERR);
            assertEquals(0x0D0E0F10, Ui.ON_ACCENT);
            assertEquals(0x11223344, Ui.ACCENT_TEXT);
            assertEquals(0x55667788, Ui.NAV);
            assertEquals(0x99AABBCC, Ui.CODE);
            assertEquals(0xDDEEFF00, Ui.CODE_TEXT);
            assertEquals(0x12345678, Ui.LINE);
            assertEquals(0x23456789, Ui.OUTLINE);
            assertEquals(0x3456789A, Ui.ACCENT_SOFT);
            assertEquals(0x456789AB, Ui.ERR_SOFT);
            assertFalse(Ui.DARK);
        } finally {
            Ui.BG = bg; Ui.CARD = card; Ui.CARD2 = card2; Ui.TEXT = text; Ui.MUTED = muted; Ui.TEXT2 = text2;
            Ui.ACCENT = accent; Ui.OK = ok; Ui.USER = user; Ui.ERR = err; Ui.ON_ACCENT = onAccent;
            Ui.ACCENT_TEXT = accentText; Ui.NAV = nav; Ui.CODE = code; Ui.CODE_TEXT = codeText; Ui.LINE = line;
            Ui.OUTLINE = outline; Ui.ACCENT_SOFT = accentSoft; Ui.ERR_SOFT = errSoft; Ui.DARK = dark;
        }
        String chat = read("src/main/java/app/maya/ChatActivity.java");
        assertTrue("chat builds its own Maya style", chat.contains("chatStyle = MayaChatStyle.of(this)"));
        assertTrue("chat applies Maya's window bars", chat.contains("MayaLook.apply(this)"));
        assertFalse("chat never assigns the shared Ui palette", chat.contains("Ui.BG =") || chat.contains("Ui.CARD =")
                || chat.contains("Ui.TEXT =") || chat.contains("Ui.ACCENT =") || chat.contains("Ui.DARK ="));
        assertFalse("chat does not reload the shared Theme while open", chat.contains("Theme.load(") || chat.contains("Theme.changed("));
        String style = read("src/main/java/app/maya/MayaChatStyle.java");
        assertFalse("Maya chat style never writes the shared Ui palette",
                style.contains("Ui.BG =") || style.contains("Ui.CARD =") || style.contains("Ui.ACCENT =")
                        || style.contains("Ui.DARK ="));
        assertTrue("chat message box uses the approved hint", read("src/main/res/values/strings_maya_screens.xml")
                .contains("name=\"maya_chat_hint\">Message Maya<"));
        assertTrue("person's bubble uses Maya's soft gold corners", style.contains("corners(c, userBubble, 20, 20, 6, 20)"));
        assertTrue("Maya reply uses the white card with thin line and bird",
                chat.contains("chatStyle.cornersOutlined(this, chatStyle.card, 20, 20, 20, 6")
                        && chat.contains("lastMayaInTurn(m)")
                        && chat.contains("chatStyle.userBubble(this, text, maxBubble, null, this::links)"));
    }
}
