package app.maya;

import android.view.View;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** JVM checks for live call notes, bubble text direction and the Default model price line. */
public class SmallFixes3Test {
    private static String source(String name) throws Exception {
        File f = new File("app/src/main/java/app/maya/" + name);
        if (!f.isFile()) f = new File("src/main/java/app/maya/" + name);
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void liveCallNotesAreNotWorkSteps() throws Exception {
        String codex = source("CodexLive.java");
        assertFalse("live call notes must not count as steps or fold into a card",
                codex.contains("note(s, Bubble.Kind.STEP") || codex.contains("note(ses, Bubble.Kind.STEP"));
        assertTrue(codex.contains("Bubble.Kind.NOTE, app.getString(R.string.live_started"));
        assertTrue(codex.contains("Bubble.Kind.NOTE, why == null ? app.getString(R.string.live_ended)"));
        assertTrue(codex.contains("Bubble.Kind.NOTE, text"));
        assertTrue("an error that stopped sending still shows", codex.contains("Bubble.Kind.ERROR, err"));
    }

    @Test
    public void bubbleTextDirectionFollowsLettersThenPhoneLanguage() throws Exception {
        assertEquals(View.TEXT_DIRECTION_FIRST_STRONG_LTR, Ui.contentTextDirection(false));
        assertEquals(View.TEXT_DIRECTION_FIRST_STRONG_RTL, Ui.contentTextDirection(true));
        String bubble = source("Bubble.java");
        assertTrue(bubble.contains("pill.setTextDirection(Ui.contentTextDirection(svc))"));
    }

    @Test
    public void defaultModelRowShowsDefaultPriceAndWraps() throws Exception {
        assertTrue(source("Ui.java").contains("Models.priceLineFor(backend, id)"));
        assertTrue(source("Models.java").contains("static String priceLineFor(String backend, String id)"));
        assertTrue(source("Ui.java").contains("p.setSingleLine(false)"));
    }
}
