package app.maya;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** A card about a thing with no name says where it is and what Maya does there, never what the thing may be. */
public class NamelessSpotTest {
    @Test
    public void saysWhereOnTheScreen() {
        assertEquals("the middle of the screen", NamelessSpot.words(540, 1170, 1080, 2340));
        assertEquals("the top of the screen", NamelessSpot.words(540, 400, 1080, 2340));
        assertEquals("the top left of the screen", NamelessSpot.words(0, 0, 1080, 2340));
        assertEquals("the right of the screen", NamelessSpot.words(1079, 1170, 1080, 2340));
        assertEquals("the bottom right of the screen", NamelessSpot.words(1200, 2400, 1080, 2340));
        assertEquals("the middle of the screen", NamelessSpot.words(5, 5, 0, 0));
    }

    /** A press on a video's picture has no name: in an app where people post, it still asks. */
    @Test
    public void theVideoStillAsks() {
        assertEquals(ApprovalRules.Kind.UNKNOWN, ApprovalRules.classifyUnclassified(false, "com.google.android.youtube", false,
                null, Collections.emptyList(), "", false, false, false, false, false, false));
        assertEquals(ApprovalRules.Step.ASK, ApprovalRules.decide(ApprovalRules.Kind.UNKNOWN, null, false));
    }

    @Test
    public void theCardNamesTheAction() throws Exception {
        String tools = read("src/main/java/app/maya/Tools.java"), words = read("src/main/res/values/strings_maya.xml");
        for (String s : new String[]{"maya_act_tap\">Tap<", "maya_act_hold\">Long press<", "maya_act_enter\">Press Enter at<",
                "maya_spot_in\">%1$s %2$s in %3$s. It has no name.<"}) assertTrue(s, words.contains(s));
        assertFalse(tools.contains("tools_card_tap_this") || tools.contains("tools_card_swipe_this"));
        assertFalse("no card says only this", tools.contains("? \"this\""));
        assertFalse("no exception for a video", tools.contains("plainVideo"));
    }

    static String read(String p) throws Exception {
        Path f = Paths.get(p);
        if (!Files.exists(f)) f = Paths.get("app", p);
        return new String(Files.readAllBytes(f), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
}
