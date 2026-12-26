package app.maya;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** What the card says of a thing with no name, and the one such press that needs no card: a video's picture. */
public class NamelessSpotTest {
    private static final String TUBE = "com.google.android.youtube", OTHER = "com.example.garden";
    private static final int W = 1080, H = 2340;

    private static ScreenWalk.Tree node(String desc, String id, String cls, int l, int t, int r, int b, boolean click) {
        return new ScreenWalk.Tree("", desc, id, "", "", "", cls, l, t, r, b, click, false, false, true, false);
    }

    private static ScreenWalk.Tree picture() {
        return node("", "", "android.view.ViewGroup", 0, 100, W, 707, true);
    }

    private static ScreenWalk.Tree player(ScreenWalk.Tree... kids) {
        return node("Video player", "", "android.widget.FrameLayout", 0, 100, W, 707, false).add(kids);
    }

    private static ScreenWalk.Tree box(String words) {
        return ScreenWalk.Tree.edit(words, "", "Add a comment", "text", 40, 2100, 900, 2200);
    }

    private static List<ScreenWalk.Win> screen(String pkg, ScreenWalk.Tree... kids) {
        ScreenWalk.Tree root = ScreenWalk.Tree.win(0, 0, W, H, kids);
        pkg(root, pkg);
        return Collections.singletonList(new ScreenWalk.Win(ScreenDecision.WIN_APPLICATION, 1, pkg, root, 0, 0, W, H, true, true));
    }

    private static void pkg(ScreenWalk.Tree t, String pkg) {
        t.pkg = pkg;
        for (ScreenWalk.Tree k : t.kids) pkg(k, pkg);
    }

    private static long soon() {
        return System.nanoTime() + 5_000_000_000L;
    }

    private static String words(ScreenWalk.Tree n, List<ScreenWalk.Win> s, int x, int y) {
        return NamelessSpot.words(n, n, s, x, y, W, H, soon());
    }

    private static boolean goes(ScreenWalk.Tree n, List<ScreenWalk.Win> s) {
        return NamelessSpot.plainVideoPress(n, n, s, W, H, soon());
    }

    @Test
    public void saysWhatAndWhere() {
        ScreenWalk.Tree p = picture();
        List<ScreenWalk.Win> s = screen(TUBE, player(p));
        assertEquals("the middle of the video", words(p, s, 540, 400));
        assertEquals("the top left of the video", words(p, s, 50, 120));
        assertEquals("the bottom of the video", words(p, s, 540, 700));

        ScreenWalk.Tree small = node("", "", "android.widget.ImageView", 960, 60, 1060, 160, true);
        assertEquals("a button near the top right of the screen", words(small, screen(OTHER, small), 1010, 110));
        ScreenWalk.Tree onVideo = node("", "", "android.widget.ImageView", 960, 600, 1060, 700, true);
        assertEquals("a button near the top right of the screen", words(onVideo, screen(TUBE, player(onVideo)), 1010, 650));
        ScreenWalk.Tree photo = node("", "", "android.widget.ImageView", 0, 500, W, 1700, true);
        assertEquals("the middle of a picture", words(photo, screen(OTHER, photo), 540, 1100));
        ScreenWalk.Tree blank = node("", "", "android.view.View", 0, 0, W, H, false);
        assertEquals("a spot near the bottom of the screen", words(blank, screen(OTHER, blank), 540, 2200));
        ScreenWalk.Tree write = box("");
        assertEquals("a box to write in near the bottom of the screen", words(write, screen(OTHER, write), 540, 2150));
    }

    /** Today's question came from here: a thing with no name in an app where people also post. */
    @Test
    public void theVideosPictureGoes() {
        assertEquals(ApprovalRules.Kind.UNKNOWN, ApprovalRules.classifyUnclassified(false, TUBE, false, null,
                Collections.emptyList(), "", false, false, false, false, false, false));
        ScreenWalk.Tree p = picture();
        assertTrue(goes(p, screen(TUBE, player(p), box(""))));
        ScreenWalk.Tree withBar = picture(), bar = ScreenWalk.Tree.seekBar("", 0, 690, W, 730);
        assertTrue("known by its time bar", goes(withBar, screen(TUBE, withBar, bar)));
    }

    @Test
    public void everythingElseStillAsks() {
        ScreenWalk.Tree p = picture();
        assertFalse("words wait", goes(p, screen(TUBE, player(p), box("Lovely"))));
        for (String pkg : new String[]{OTHER, "com.instagram.android", "com.whatsapp", "com.sec.android.app.camera", "com.android.chrome"}) {
            ScreenWalk.Tree q = picture();
            assertFalse(pkg, goes(q, screen(pkg, player(q))));
        }
        ScreenWalk.Tree lone = picture();
        assertFalse("nothing says it is a video", goes(lone, screen(TUBE, lone)));
        ScreenWalk.Tree small = node("", "", "android.widget.ImageView", 960, 600, 1060, 700, true);
        assertFalse("a small button on it", goes(small, screen(TUBE, player(small))));
        for (String id : new String[]{"send_area", "comment_player", "upload_video", "shop_player", "camera_player_view"}) {
            ScreenWalk.Tree q = node("", TUBE + ":id/" + id, "android.view.ViewGroup", 0, 100, W, 707, true);
            assertFalse(id, goes(q, screen(TUBE, player(q))));
        }
        ScreenWalk.Tree named = node("Subscribe", "", "android.view.ViewGroup", 0, 100, W, 707, true);
        assertFalse("it has a name", goes(named, screen(TUBE, player(named))));
        ScreenWalk.Tree web = picture(), page = ScreenWalk.Tree.scrollWeb(0, 0, W, H, player(web));
        assertFalse("a web page", goes(web, screen(TUBE, page)));
        ScreenWalk.Tree aimed = picture(), on = node("", "", "android.view.ViewGroup", 0, 100, W, 707, true);
        assertFalse("something else lies on it", NamelessSpot.plainVideoPress(aimed, on, screen(TUBE, player(aimed, on)), W, H, soon()));

        ScreenWalk.Tree q = picture();
        List<ScreenWalk.Win> s = screen(TUBE, player(q));
        assertFalse("no time to read it", NamelessSpot.plainVideoPress(q, q, s, W, H, System.nanoTime() - 1));
        assertFalse("a window that can't be read", goes(q, Arrays.asList(s.get(0),
                new ScreenWalk.Win(ScreenDecision.WIN_APPLICATION, 2, TUBE, null, 0, 0, W, H, false, false))));
    }
}
